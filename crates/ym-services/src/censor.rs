//! Загрузка и разбор общей базы F_ckCensor для замены недоступных аудиотреков.
use std::cmp::Ordering;
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering as AtomicOrdering};
use std::sync::Arc;
use std::time::Duration;

use serde_json::Value;
use sha2::{Digest, Sha256};
use tokio::io::AsyncWriteExt;
use tokio::runtime::Handle;
use tokio::sync::{Notify, RwLock};

const LIST_URL: &str =
    "https://raw.githubusercontent.com/fcensor-data/FkCensorData/main/list_v2.json";
const INITIAL_LOAD_TIMEOUT: Duration = Duration::from_secs(3);
const REFRESH_INTERVAL: Duration = Duration::from_secs(10 * 60);
const RETRY_INTERVAL: Duration = Duration::from_secs(30);
const COMPAT_VERSION: &str = "2.0.0";

pub struct CensorDatabase {
    http: reqwest::Client,
    replacements: RwLock<HashMap<String, String>>,
    initial_attempt_done: AtomicBool,
    initial_attempt_finished: Notify,
}

impl CensorDatabase {
    pub fn new(rt: &Handle) -> Arc<Self> {
        let http = reqwest::Client::builder()
            .user_agent(concat!("YaMusic/", env!("CARGO_PKG_VERSION")))
            .timeout(Duration::from_secs(15))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());
        let database = Arc::new(Self {
            http,
            replacements: RwLock::new(HashMap::new()),
            initial_attempt_done: AtomicBool::new(false),
            initial_attempt_finished: Notify::new(),
        });
        let refresh = database.clone();
        rt.spawn(async move {
            loop {
                let result = refresh.fetch().await;
                if !refresh
                    .initial_attempt_done
                    .swap(true, AtomicOrdering::Release)
                {
                    refresh.initial_attempt_finished.notify_waiters();
                }
                let delay = match result {
                    Ok(count) => {
                        tracing::info!(count, "база F_ckCensor обновлена");
                        REFRESH_INTERVAL
                    }
                    Err(error) => {
                        tracing::warn!(%error, "не удалось обновить базу F_ckCensor");
                        RETRY_INTERVAL
                    }
                };
                tokio::time::sleep(delay).await;
            }
        });
        database
    }

    /// Версия записи входит в URL и тем самым в ключ кэша.
    pub async fn replacement_url(&self, track_id: &str) -> Option<String> {
        if !self.initial_attempt_done.load(AtomicOrdering::Acquire) {
            let notified = self.initial_attempt_finished.notified();
            if !self.initial_attempt_done.load(AtomicOrdering::Acquire) {
                let _ = tokio::time::timeout(INITIAL_LOAD_TIMEOUT, notified).await;
            }
        }
        let replacements = self.replacements.read().await;
        track_id_candidates(track_id).find_map(|candidate| replacements.get(candidate).cloned())
    }

    pub async fn cached_audio(&self, url: &str) -> anyhow::Result<String> {
        let dir = ym_platform::dirs::cache_subdir("replacements");
        let path = cache_audio(&self.http, &dir, url).await?;
        Ok(path.to_string_lossy().into_owned())
    }

    async fn fetch(&self) -> anyhow::Result<usize> {
        let json = self
            .http
            .get(LIST_URL)
            .send()
            .await?
            .error_for_status()?
            .json::<Value>()
            .await?;
        if !json.get("sources").is_some_and(Value::is_array) {
            anyhow::bail!("в ответе нет массива sources");
        }
        let replacements = parse_list_v2(&json);
        let count = replacements.len();
        *self.replacements.write().await = replacements;
        Ok(count)
    }
}

fn parse_list_v2(json: &Value) -> HashMap<String, String> {
    let Some(sources) = json.get("sources").and_then(Value::as_array) else {
        return HashMap::new();
    };

    // Upstream ставит хранилища более поздних источников раньше, а внутри
    // каждого хранилища сначала учитывает явные записи tracks, затем trackIds.
    let mut replacements = HashMap::new();
    for source in sources
        .iter()
        .rev()
        .filter(|source| source_supported(source))
    {
        let Some(storages) = source.get("tracksStorages").and_then(Value::as_array) else {
            continue;
        };
        for storage in storages {
            let template = storage.get("urlTemplate").and_then(Value::as_str);
            if let Some(tracks) = storage.get("tracks").and_then(Value::as_object) {
                for (track_id, value) in tracks {
                    if replacements.contains_key(track_id) {
                        continue;
                    }
                    let is_object = value.is_object();
                    let raw = if is_object {
                        value.get("url").unwrap_or(&Value::Null)
                    } else {
                        value
                    };
                    let Some(raw) = expand_storage_url(raw, template) else {
                        continue;
                    };
                    let with_version = if is_object {
                        append_version(raw, value.get("v"))
                    } else {
                        raw
                    };
                    if let Some(url) = normalize_http_url(&with_version) {
                        replacements.insert(track_id.clone(), url);
                    }
                }
            }

            let (Some(template), Some(track_ids)) =
                (template, storage.get("trackIds").and_then(Value::as_array))
            else {
                continue;
            };
            for item in track_ids {
                let Some(id) = item
                    .get("id")
                    .unwrap_or(item)
                    .as_str()
                    .map(str::to_owned)
                    .or_else(|| {
                        item.get("id")
                            .unwrap_or(item)
                            .as_number()
                            .map(ToString::to_string)
                    })
                else {
                    continue;
                };
                if replacements.contains_key(&id) {
                    continue;
                }
                let raw = template.replacen("%%", &id, 1);
                let with_version = append_version(raw, item.get("v"));
                if let Some(url) = normalize_http_url(&with_version) {
                    replacements.insert(id, url);
                }
            }
        }
    }
    replacements
}

fn expand_storage_url(raw: &Value, template: Option<&str>) -> Option<String> {
    match raw {
        Value::Number(_) => template.map(|template| template.replacen("%%", &raw.to_string(), 1)),
        Value::String(value) if !value.contains("://") => {
            template.map(|template| template.replacen("%%", value, 1))
        }
        Value::String(value) => Some(value.clone()),
        _ => None,
    }
}

fn append_version(mut url: String, version: Option<&Value>) -> String {
    let Some(version) = version.filter(|value| !value.is_null()) else {
        return url;
    };
    let value = match version {
        Value::String(value) if value.is_empty() => return url,
        Value::String(value) => value.clone(),
        other => other.to_string(),
    };
    if let Ok(mut parsed) = reqwest::Url::parse(&url) {
        parsed.query_pairs_mut().append_pair("v", &value);
        url = parsed.into();
    }
    url
}

fn normalize_http_url(raw: &str) -> Option<String> {
    let raw = if raw.contains("://") {
        raw.to_owned()
    } else {
        format!("https://{raw}")
    };
    let url = reqwest::Url::parse(&raw).ok()?;
    matches!(url.scheme(), "http" | "https").then(|| url.into())
}

fn track_id_candidates(track_id: &str) -> impl Iterator<Item = &str> {
    let bare_id = track_id.split(':').next().unwrap_or(track_id);
    [track_id, bare_id]
        .into_iter()
        .filter(move |candidate| !candidate.is_empty())
}

fn source_supported(source: &Value) -> bool {
    let Some(versions) = source.get("supportedVersions") else {
        return true;
    };
    match versions {
        Value::Array(constraints) => constraints
            .iter()
            .all(|constraint| version_satisfies(COMPAT_VERSION, &constraint.to_string())),
        Value::String(constraints) => constraints
            .split('&')
            .all(|constraint| version_satisfies(COMPAT_VERSION, constraint)),
        other => version_satisfies(COMPAT_VERSION, &other.to_string()),
    }
}

fn version_satisfies(actual: &str, constraint: &str) -> bool {
    let constraint = constraint.trim();
    let (operator, version) = [">=", "<=", "!=", ">", "<", "=", "^", "~"]
        .into_iter()
        .find(|operator| constraint.starts_with(operator))
        .map(|operator| (operator, &constraint[operator.len()..]))
        .unwrap_or((">=", constraint));
    let version = version.trim();
    let Some(actual) = parse_version(actual) else {
        return false;
    };
    // Как upstream: некорректное ограничение трактуется как >= 0.0.0.
    let version = parse_version(version).unwrap_or_else(|| vec![0, 0, 0]);
    let ordering = compare_versions(&actual, &version);
    match operator {
        ">" => ordering == Ordering::Greater,
        ">=" => ordering != Ordering::Less,
        "<" => ordering == Ordering::Less,
        "<=" => ordering != Ordering::Greater,
        "=" => ordering == Ordering::Equal,
        "!=" => ordering != Ordering::Equal,
        "^" | "~" => {
            if ordering == Ordering::Less {
                return false;
            }
            let (major, minor, patch) = (
                version[0],
                *version.get(1).unwrap_or(&0),
                *version.get(2).unwrap_or(&0),
            );
            let upper = if operator == "^" {
                if major > 0 || version.len() == 1 {
                    vec![major.saturating_add(1), 0, 0]
                } else if minor > 0 || version.len() == 2 {
                    vec![0, minor.saturating_add(1), 0]
                } else {
                    vec![0, 0, patch.saturating_add(1)]
                }
            } else if version.len() == 1 {
                vec![major.saturating_add(1), 0, 0]
            } else {
                vec![major, minor.saturating_add(1), 0]
            };
            compare_versions(&actual, &upper) == Ordering::Less
        }
        _ => false,
    }
}

fn parse_version(version: &str) -> Option<Vec<u64>> {
    let parts: Vec<_> = version.split('.').collect();
    if parts.is_empty() || parts.iter().any(|part| part.is_empty()) {
        return None;
    }
    parts.into_iter().map(|part| part.parse().ok()).collect()
}

fn compare_versions(left: &[u64], right: &[u64]) -> Ordering {
    (0..left.len().max(right.len()))
        .map(|index| {
            left.get(index)
                .copied()
                .unwrap_or(0)
                .cmp(&right.get(index).copied().unwrap_or(0))
        })
        .find(|ordering| *ordering != Ordering::Equal)
        .unwrap_or(Ordering::Equal)
}

async fn cache_audio(
    http: &reqwest::Client,
    dir: &std::path::Path,
    url: &str,
) -> anyhow::Result<std::path::PathBuf> {
    const LIMIT: u64 = 64 * 1024 * 1024;
    let path = dir.join(format!("{:x}.audio", Sha256::digest(url)));
    if path.is_file() {
        return Ok(path);
    }
    let mut response = http.get(url).send().await?.error_for_status()?;
    anyhow::ensure!(
        response.status() == reqwest::StatusCode::OK,
        "неполный ответ"
    );
    let expected = response.content_length();
    anyhow::ensure!(expected.is_none_or(|n| n <= LIMIT), "слишком большой файл");
    let (file, temp) = tempfile::NamedTempFile::new_in(dir)?.into_parts();
    let mut file = tokio::fs::File::from_std(file);
    let mut size = 0;
    while let Some(chunk) = response.chunk().await? {
        size += chunk.len() as u64;
        anyhow::ensure!(size <= LIMIT, "слишком большой файл");
        file.write_all(&chunk).await?;
    }
    anyhow::ensure!(
        size > 0 && expected.is_none_or(|n| n == size),
        "неполный файл"
    );
    file.flush().await?;
    drop(file);
    temp.persist(&path)?;

    let mut entries = tokio::fs::read_dir(dir).await?;
    let mut old = Vec::new();
    while let Some(entry) = entries.next_entry().await? {
        let other = entry.path();
        if other != path && other.extension().is_some_and(|ext| ext == "audio") {
            if let Ok(meta) = entry.metadata().await {
                old.push((meta.modified().ok(), other, meta.len()));
            }
        }
    }
    old.sort_unstable();
    for (_, other, len) in old.into_iter().rev() {
        size += len;
        if size > 128 * 1024 * 1024 {
            let _ = tokio::fs::remove_file(other).await;
        }
    }
    Ok(path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn replacement_reopens_without_server() {
        use tokio::io::AsyncReadExt;
        let dir = tempfile::tempdir().unwrap();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}/track?v=1", listener.local_addr().unwrap());
        let server = tokio::spawn(async move {
            let (mut socket, _) = listener.accept().await.unwrap();
            let mut buffer = [0; 4096];
            let _ = socket.read(&mut buffer).await.unwrap();
            socket
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nID3abc")
                .await
                .unwrap();
        });
        let http = reqwest::Client::builder().no_proxy().build().unwrap();
        let first = cache_audio(&http, dir.path(), &url).await.unwrap();
        server.await.unwrap();
        let second = cache_audio(&http, dir.path(), &url).await.unwrap();
        assert_eq!(first, second);
        assert_eq!(std::fs::read(second).unwrap(), b"ID3abc");
        assert!(cache_audio(&http, dir.path(), &url.replace("v=1", "v=2"))
            .await
            .is_err());
    }

    #[test]
    fn parses_storage_urls_and_preserves_upstream_priorities() {
        let json = serde_json::json!({
            "sources": [
                { "tracksStorages": [{ "urlTemplate": "old.example/%%", "trackIds": [1, 2, 7] }] },
                { "tracksStorages": [{
                    "urlTemplate": "new.example/%%",
                    "tracks": { "7": { "url": "https://cdn.example/song", "v": "a b" } },
                    "trackIds": [{ "id": 1, "durationMs": 123 }, 3, 7]
                }] }
            ]
        });
        let tracks = parse_list_v2(&json);
        assert_eq!(tracks.get("1").unwrap(), "https://new.example/1");
        assert_eq!(tracks.get("2").unwrap(), "https://old.example/2");
        assert_eq!(tracks.get("3").unwrap(), "https://new.example/3");
        assert_eq!(tracks.get("7").unwrap(), "https://cdn.example/song?v=a+b");
    }

    #[test]
    fn ignores_unsupported_sources_and_invalid_urls() {
        let json = serde_json::json!({
            "sources": [
                { "supportedVersions": ">2.0.0", "tracksStorages": [{ "urlTemplate": "no.example/%%", "trackIds": [1] }] },
                { "tracksStorages": [{ "tracks": { "2": { "url": "file:///tmp/song" } }, "trackIds": [2] }] }
            ]
        });
        assert!(parse_list_v2(&json).is_empty());
        assert!(version_satisfies("2.0.0", "^2.0"));
        assert!(!version_satisfies("2.0.0", "~1.9"));
        assert!(version_satisfies("2.0.0", ">=2.0.0"));
        assert!(!version_satisfies("2.0.0", ">=2.1.0"));
    }

    #[test]
    fn supports_compound_yandex_track_ids() {
        let mut replacements = HashMap::new();
        replacements.insert("123".to_owned(), "https://cdn.example/123".to_owned());

        let candidates: Vec<_> = track_id_candidates("123:456").collect();
        assert_eq!(candidates, ["123:456", "123"]);
        assert_eq!(
            candidates.iter().find_map(|id| replacements.get(*id)),
            Some(&"https://cdn.example/123".to_owned())
        );
    }
}
