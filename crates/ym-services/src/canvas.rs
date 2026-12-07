//! Поиск и кэширование Canvas-видео (видеошотов) для треков на ПК:
//! 1) Яндекс Музыка (`track.background_video_uri`)
//! 2) Spotify Canvas (`sp_dc` + `open.spotify.com/api/token` с TOTP + Pathfinder `searchTracks` + `canvaz-cache`)
//! Скачивает `.mp4` в фоновый LRU-кэш (до 25 файлов) для плавного воспроизведения без буферизации.
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, Weak};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use hmac::{Hmac, Mac};
use regex::Regex;
use sha1::Sha1;
use sha2::{Digest, Sha256};
use tokio::runtime::Handle;
use tokio::sync::{Mutex as AsyncMutex, broadcast};
use ym_api::items::TrackItem;
use ym_platform::{SettingKey, SettingsStore};

use crate::lock;

const WEB_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const DEFAULT_TOTP_SECRET: &str = ",7/*F(\"rLJ2oxaKL^f+E1xvP@N";
const DEFAULT_TOTP_VERSION: u32 = 61;
const SEARCH_TRACKS_HASH: &str = "b02683192a98dde7966b5e6655a79eeb62713eab703eda9902c932818dd52751";
const MAX_CACHED_VIDEOS: usize = 25;

type HmacSha1 = Hmac<Sha1>;

#[derive(Clone, Debug)]
pub enum CanvasEvent {
    Resolved { track_id: String, uri: String },
    PrefsChanged,
}

struct State {
    prefs: HashMap<String, bool>,
    resolved: HashMap<String, String>,
    in_flight: HashSet<String>,
    caching_urls: HashSet<String>,
    spotify_token: String,
    spotify_token_expires_ms: i64,
    totp_secret: String,
    totp_version: u32,
}

pub struct CanvasService {
    rt: Handle,
    http: reqwest::Client,
    settings: Arc<SettingsStore>,
    cache_dir: PathBuf,
    prefs_file: PathBuf,
    token_mutex: AsyncMutex<()>,
    state: Mutex<State>,
    events: broadcast::Sender<CanvasEvent>,
    me: Weak<CanvasService>,
}

impl CanvasService {
    pub fn new(rt: Handle, settings: Arc<SettingsStore>) -> Arc<Self> {
        let http = reqwest::Client::builder()
            .user_agent(WEB_UA)
            .timeout(Duration::from_secs(15))
            .gzip(true)
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());
        let cache_dir = ym_platform::dirs::cache_subdir("canvas");
        let prefs_file = ym_platform::dirs::app_data_dir().join("canvas_prefs.json");
        let prefs = std::fs::read_to_string(&prefs_file)
            .ok()
            .and_then(|s| serde_json::from_str::<HashMap<String, bool>>(&s).ok())
            .unwrap_or_default();

        Arc::new_cyclic(|me| Self {
            rt,
            http,
            settings,
            cache_dir,
            prefs_file,
            token_mutex: AsyncMutex::new(()),
            state: Mutex::new(State {
                prefs,
                resolved: HashMap::new(),
                in_flight: HashSet::new(),
                caching_urls: HashSet::new(),
                spotify_token: String::new(),
                spotify_token_expires_ms: 0,
                totp_secret: DEFAULT_TOTP_SECRET.to_owned(),
                totp_version: DEFAULT_TOTP_VERSION,
            }),
            events: broadcast::channel(64).0,
            me: me.clone(),
        })
    }

    pub fn subscribe(&self) -> broadcast::Receiver<CanvasEvent> {
        self.events.subscribe()
    }

    pub fn is_enabled(&self, track_id: &str) -> bool {
        if track_id.is_empty() {
            return false;
        }
        lock(&self.state).prefs.get(track_id).copied().unwrap_or(false)
    }

    pub fn set_enabled(&self, track_id: &str, enabled: bool) {
        if track_id.is_empty() {
            return;
        }
        let snapshot = {
            let mut st = lock(&self.state);
            st.prefs.insert(track_id.to_owned(), enabled);
            serde_json::to_string(&st.prefs).ok()
        };
        let _ = self.events.send(CanvasEvent::PrefsChanged);
        if let Some(json) = snapshot {
            let file = self.prefs_file.clone();
            self.rt.spawn(async move {
                if let Some(parent) = file.parent() {
                    let _ = tokio::fs::create_dir_all(parent).await;
                }
                let _ = tokio::fs::write(&file, json).await;
            });
        }
    }

    pub fn clear_cache(&self) {
        let mut st = lock(&self.state);
        st.resolved.clear();
        st.in_flight.clear();
        st.spotify_token.clear();
        st.spotify_token_expires_ms = 0;
    }

    pub fn cached_uri(&self, track_id: &str) -> Option<String> {
        if track_id.is_empty() {
            return None;
        }
        let mut st = lock(&self.state);
        let uri = st.resolved.get(track_id)?.clone();
        if let Some(path) = uri.strip_prefix("file://")
            && !Path::new(path).exists()
        {
            st.resolved.remove(track_id);
            return None;
        }
        Some(uri)
    }

    pub fn resolve(&self, track: TrackItem) {
        let track_id = track.track_id.clone();
        if track_id.is_empty() {
            return;
        }
        if let Some(uri) = self.cached_uri(&track_id) {
            let _ = self.events.send(CanvasEvent::Resolved { track_id, uri });
            return;
        }
        {
            let mut st = lock(&self.state);
            if !st.in_flight.insert(track_id.clone()) {
                return;
            }
        }
        let Some(me) = self.me.upgrade() else { return };
        self.rt.spawn(async move {
            let remote = if !track.background_video_uri.is_empty() {
                track.background_video_uri.clone()
            } else {
                me.fetch_from_spotify(&track).await
            };
            let uri = if remote.is_empty() {
                lock(&me.state).resolved.insert(track_id.clone(), String::new());
                String::new()
            } else if let Some(local) = me.existing_cache_file(&remote) {
                lock(&me.state).resolved.insert(track_id.clone(), local.clone());
                local
            } else {
                lock(&me.state).resolved.insert(track_id.clone(), remote.clone());
                me.spawn_cache_download(track_id.clone(), remote.clone());
                remote
            };
            lock(&me.state).in_flight.remove(&track_id);
            let _ = me.events.send(CanvasEvent::Resolved { track_id, uri });
        });
    }

    fn cache_target_path(&self, remote_url: &str) -> PathBuf {
        let mut hasher = Sha256::new();
        hasher.update(remote_url.as_bytes());
        let hex_hash = hex::encode(hasher.finalize());
        let key = &hex_hash[..24.min(hex_hash.len())];
        self.cache_dir.join(format!("{key}.mp4"))
    }

    fn existing_cache_file(&self, remote_url: &str) -> Option<String> {
        let path = self.cache_target_path(remote_url);
        let meta = std::fs::metadata(&path).ok()?;
        if meta.len() > 1024 {
            Some(format!("file://{}", path.to_string_lossy()))
        } else {
            None
        }
    }

    fn spawn_cache_download(self: &Arc<Self>, track_id: String, remote_url: String) {
        {
            let mut st = lock(&self.state);
            if !st.caching_urls.insert(remote_url.clone()) {
                return;
            }
        }
        let me = Arc::clone(self);
        self.rt.spawn(async move {
            if let Some(local) = me.download_to_cache(&remote_url).await {
                lock(&me.state).resolved.insert(track_id.clone(), local.clone());
                let _ = me.events.send(CanvasEvent::Resolved { track_id, uri: local });
            }
            lock(&me.state).caching_urls.remove(&remote_url);
        });
    }

    async fn download_to_cache(&self, remote_url: &str) -> Option<String> {
        let _ = tokio::fs::create_dir_all(&self.cache_dir).await;
        let target = self.cache_target_path(remote_url);
        let tmp = target.with_extension("tmp");
        let resp = self.http.get(remote_url).send().await.ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let bytes = resp.bytes().await.ok()?;
        if bytes.len() <= 1024 {
            return None;
        }
        tokio::fs::write(&tmp, &bytes).await.ok()?;
        tokio::fs::rename(&tmp, &target).await.ok()?;
        let cache_dir = self.cache_dir.clone();
        let _ = tokio::task::spawn_blocking(move || trim_lru_cache(&cache_dir)).await;
        Some(format!("file://{}", target.to_string_lossy()))
    }

    async fn fetch_from_spotify(&self, track: &TrackItem) -> String {
        let sp_dc = normalize_sp_dc(&self.settings.get_str(SettingKey::SpotifySpDc));
        if sp_dc.is_empty() {
            return String::new();
        }
        let artist = track
            .artist_refs
            .first()
            .map(|a| a.name.as_str())
            .unwrap_or_else(|| track.artists.split(',').next().unwrap_or_default().trim());
        let query = format!("{} {}", track.title.trim(), artist.trim()).trim().to_owned();
        if query.is_empty() {
            return String::new();
        }
        let Some(token) = self.ensure_spotify_token(&sp_dc).await else {
            return String::new();
        };
        let Some(spotify_id) = self.search_spotify_track_id(&token, &query).await else {
            return String::new();
        };
        self.fetch_spotify_canvaz(&token, &format!("spotify:track:{spotify_id}"))
            .await
            .unwrap_or_default()
    }

    async fn ensure_spotify_token(&self, sp_dc: &str) -> Option<String> {
        let _guard = self.token_mutex.lock().await;
        let now_ms = now_millis();
        {
            let st = lock(&self.state);
            if !st.spotify_token.is_empty() && now_ms < st.spotify_token_expires_ms - 30_000 {
                return Some(st.spotify_token.clone());
            }
        }
        let server_s = self.fetch_spotify_server_time().await.unwrap_or(now_ms / 1000);
        let (secret, ver) = {
            let st = lock(&self.state);
            (st.totp_secret.clone(), st.totp_version)
        };
        if let Some((tok, exp)) = self.request_spotify_token(sp_dc, &secret, ver, now_ms, server_s).await {
            let mut st = lock(&self.state);
            st.spotify_token = tok.clone();
            st.spotify_token_expires_ms = exp;
            return Some(tok);
        }
        // Если старая версия TOTP устарела — пробуем вытянуть свежую прямо с open.spotify.com
        if let Some((new_secret, new_ver)) = self.refresh_totp_secret().await {
            {
                let mut st = lock(&self.state);
                st.totp_secret = new_secret.clone();
                st.totp_version = new_ver;
            }
            if let Some((tok, exp)) = self
                .request_spotify_token(sp_dc, &new_secret, new_ver, now_millis(), server_s)
                .await
            {
                let mut st = lock(&self.state);
                st.spotify_token = tok.clone();
                st.spotify_token_expires_ms = exp;
                return Some(tok);
            }
        }
        None
    }

    async fn fetch_spotify_server_time(&self) -> Option<i64> {
        let resp = self.http.get("https://open.spotify.com/api/server-time").send().await.ok()?;
        let val: serde_json::Value = resp.json().await.ok()?;
        val.get("serverTime").and_then(|v| v.as_i64())
    }

    async fn request_spotify_token(
        &self,
        sp_dc: &str,
        secret: &str,
        version: u32,
        now_ms: i64,
        server_s: i64,
    ) -> Option<(String, i64)> {
        let totp = spotify_totp(secret, now_ms)?;
        let totp_server = spotify_totp(secret, server_s * 1000)?;
        let url = format!(
            "https://open.spotify.com/api/token?reason=init&productType=web-player&totp={totp}&totpServer={totp_server}&totpVer={version}"
        );
        let resp = self
            .http
            .get(url)
            .header("Cookie", format!("sp_dc={sp_dc}"))
            .send()
            .await
            .ok()?;
        if !resp.status().is_success() {
            tracing::warn!("Spotify api/token HTTP {}", resp.status());
            return None;
        }
        let val: serde_json::Value = resp.json().await.ok()?;
        let tok = val.get("accessToken").and_then(|v| v.as_str()).unwrap_or_default().to_owned();
        if tok.is_empty() {
            return None;
        }
        let exp = val
            .get("accessTokenExpirationTimestampMs")
            .and_then(|v| v.as_i64())
            .unwrap_or(now_ms + 300_000);
        Some((tok, exp))
    }

    async fn refresh_totp_secret(&self) -> Option<(String, u32)> {
        let html = self.http.get("https://open.spotify.com/").send().await.ok()?.text().await.ok()?;
        let re_script = Regex::new(r#"<script id="__CDN_FILE_URLS__"[^>]*>([^<]+)</script>"#).ok()?;
        let b64 = re_script.captures(&html)?.get(1)?.as_str().trim();
        let decoded = base64::engine::general_purpose::STANDARD.decode(b64).ok()?;
        let map: serde_json::Map<String, serde_json::Value> = serde_json::from_slice(&decoded).ok()?;
        let js_url = map
            .iter()
            .find(|(k, _)| k.ends_with(".js") && k.contains("web-player.") && !k.contains("vendor") && !k.contains("mobile"))
            .and_then(|(_, v)| v.as_str())?;
        let js = self.http.get(js_url).send().await.ok()?.text().await.ok()?;
        let re_secret = Regex::new(r#"secret:'([^']+)',version:(\d+)"#).ok()?;
        let caps = re_secret.captures(&js)?;
        let secret = caps.get(1)?.as_str().to_owned();
        let ver = caps.get(2)?.as_str().parse::<u32>().ok()?;
        Some((secret, ver))
    }

    async fn search_spotify_track_id(&self, token: &str, query: &str) -> Option<String> {
        let body = serde_json::json!({
            "variables": {
                "searchTerm": query,
                "offset": 0,
                "limit": 1,
                "numberOfTopResults": 1,
                "includeAudiobooks": false,
                "includeArtistHasConcertsField": false,
                "includePreReleases": false,
                "includeLocalConcertsField": false,
                "includeAuthors": false
            },
            "operationName": "searchTracks",
            "extensions": {
                "persistedQuery": {
                    "version": 1,
                    "sha256Hash": SEARCH_TRACKS_HASH
                }
            }
        });
        let resp = self
            .http
            .post("https://api-partner.spotify.com/pathfinder/v2/query")
            .header("Authorization", format!("Bearer {token}"))
            .header("app-platform", "WebPlayer")
            .json(&body)
            .send()
            .await
            .ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let text = resp.text().await.ok()?;
        let re = Regex::new(r"spotify:track:([A-Za-z0-9]{22})").ok()?;
        re.captures(&text).and_then(|c| c.get(1)).map(|m| m.as_str().to_owned())
    }

    async fn fetch_spotify_canvaz(&self, token: &str, track_uri: &str) -> Option<String> {
        let uri_bytes = track_uri.as_bytes();
        let mut inner = Vec::with_capacity(uri_bytes.len() + 2);
        inner.push(0x0A);
        inner.push(uri_bytes.len() as u8);
        inner.extend_from_slice(uri_bytes);
        let mut payload = Vec::with_capacity(inner.len() + 2);
        payload.push(0x0A);
        payload.push(inner.len() as u8);
        payload.extend_from_slice(&inner);

        let resp = self
            .http
            .post("https://spclient.wg.spotify.com/canvaz-cache/v0/canvases")
            .header("Authorization", format!("Bearer {token}"))
            .header("Accept", "application/x-protobuf")
            .header("Content-Type", "application/x-protobuf")
            .body(payload)
            .send()
            .await
            .ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let bytes = resp.bytes().await.ok()?;
        let text: String = bytes.iter().map(|&b| b as char).collect();
        let re = Regex::new(r#"https://[^\s"'\x00-\x1F]+\.mp4"#).ok()?;
        re.find(&text).map(|m| m.as_str().to_owned())
    }
}

pub fn normalize_sp_dc(raw: &str) -> String {
    let trimmed = raw.trim();
    let no_prefix = trimmed.strip_prefix("sp_dc=").unwrap_or(trimmed);
    no_prefix.split(';').next().unwrap_or_default().trim().to_owned()
}

fn now_millis() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn spotify_totp(secret: &str, timestamp_ms: i64) -> Option<String> {
    let mut joined = String::new();
    for (i, unit) in secret.encode_utf16().enumerate() {
        let v = (unit as usize) ^ ((i % 33) + 9);
        joined.push_str(&v.to_string());
    }
    let counter = (timestamp_ms.max(0) as u64) / 1000 / 30;
    let mut mac = HmacSha1::new_from_slice(joined.as_bytes()).ok()?;
    mac.update(&counter.to_be_bytes());
    let h = mac.finalize().into_bytes();
    let off = (h[19] & 0x0F) as usize;
    let code = (((h[off] & 0x7F) as u32) << 24)
        | ((h[off + 1] as u32) << 16)
        | ((h[off + 2] as u32) << 8)
        | (h[off + 3] as u32);
    Some(format!("{:06}", code % 1_000_000))
}

fn trim_lru_cache(dir: &Path) {
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    let mut files: Vec<(SystemTime, PathBuf)> = entries
        .flatten()
        .filter_map(|e| {
            let p = e.path();
            if p.extension().is_some_and(|ext| ext == "mp4") {
                let mtime = e.metadata().ok()?.modified().ok().unwrap_or(UNIX_EPOCH);
                Some((mtime, p))
            } else {
                None
            }
        })
        .collect();
    files.sort_by(|a, b| b.0.cmp(&a.0));
    for (_, path) in files.into_iter().skip(MAX_CACHED_VIDEOS) {
        let _ = std::fs::remove_file(path);
    }
}
