//! Ссылки на треки для плеера (Player._resolve): tracks_file_info(track_id, quality); если качество не hq и запрос
//! упал — повтор с "hq". Нет клиента → Err("Войдите в аккаунт, чтобы слушать музыку").
use std::sync::Arc;

use futures::future::BoxFuture;
use futures::FutureExt;
use ym_api::models::{DownloadInfo, Track};
use ym_api::{ApiError, SearchType, YmClient};
use ym_player::{Quality, StreamInfo, StreamResolver};

use crate::auth::AuthService;
use crate::censor::CensorDatabase;
use ym_platform::{SettingKey, SettingsStore};

pub const NOT_SIGNED_IN: &str = "Войдите в аккаунт, чтобы слушать музыку";

pub struct ApiResolver {
    auth: Arc<AuthService>,
    settings: Arc<SettingsStore>,
    censor: Arc<CensorDatabase>,
}

impl ApiResolver {
    pub fn new(
        auth: Arc<AuthService>,
        settings: Arc<SettingsStore>,
        censor: Arc<CensorDatabase>,
    ) -> Arc<Self> {
        Arc::new(Self {
            auth,
            settings,
            censor,
        })
    }
}

fn stream_info(info: DownloadInfo) -> Result<StreamInfo, String> {
    let url = info
        .best_url()
        .filter(|u| !u.is_empty())
        .ok_or("нет ссылки на файл")?
        .to_owned();
    Ok(StreamInfo {
        url,
        codec: info.codec,
        bitrate: info.bitrate,
    })
}

fn replacement_stream(url: String) -> StreamInfo {
    StreamInfo {
        url,
        codec: "mp3".to_owned(),
        bitrate: None,
    }
}

async fn file_info(client: &YmClient, id: &str, quality: &str) -> Result<DownloadInfo, ApiError> {
    match client.tracks_file_info(id, quality).await {
        Err(_) if quality != "hq" => client.tracks_file_info(id, "hq").await,
        result => result,
    }
}

fn same_recording(original: &Track, candidate: &Track) -> bool {
    let (Some(a), Some(b)) = (&original.artists, &candidate.artists) else {
        return false;
    };
    candidate.available == Some(true)
        && candidate.id.is_some()
        && candidate.id != original.id
        && original.title.is_some()
        && candidate.title == original.title
        && candidate.version == original.version
        && original.duration_ms.is_some_and(|ms| ms > 0)
        && candidate.duration_ms == original.duration_ms
        && !a.is_empty()
        && a.len() == b.len()
        && a.iter().zip(b).all(|(x, y)| x.id.is_some() && x.id == y.id)
}

async fn search_reissue(client: &YmClient, original: &Track) -> Option<String> {
    let artist = original.artists.as_ref()?.first()?.name.as_deref()?;
    let query = format!("{artist} {}", original.title.as_deref()?);
    let search = client
        .search(&query, SearchType::Track, true, 0)
        .await
        .ok()?;
    let candidate = search
        .tracks
        .as_ref()?
        .items()
        .iter()
        .find(|t| same_recording(original, t))?;
    Some(candidate.id.as_ref()?.to_string())
}

async fn album_reissue(client: &YmClient, original: &Track) -> Option<String> {
    let id = original.albums.as_ref()?.first()?.id.as_ref()?;
    let album = client.albums_with_tracks(id.as_str()).await.ok()?;
    for edition in album.duplicates.as_ref()?.iter().take(3) {
        let Ok(other) = client.albums_with_tracks(edition.id.as_str()).await else {
            continue;
        };
        if let Some(track) = other.all_tracks().find(|t| same_recording(original, t)) {
            return Some(track.id.as_ref()?.to_string());
        };
    }
    None
}

async fn reissue(client: &YmClient, track_id: &str, quality: &str) -> Option<StreamInfo> {
    let id = track_id.split(':').next()?;
    let tracks = client.tracks(&[id.to_owned()]).await.ok()?;
    let original = tracks.first()?;
    let alternate = match search_reissue(client, original).await {
        Some(id) => id,
        None => album_reissue(client, original).await?,
    };
    let stream = stream_info(file_info(client, &alternate, quality).await.ok()?).ok()?;
    tracing::info!(track_id, alternate, "найдено доступное переиздание");
    Some(stream)
}

impl StreamResolver for ApiResolver {
    fn resolve(
        &self,
        track_id: String,
        quality: Quality,
    ) -> BoxFuture<'static, Result<StreamInfo, String>> {
        let client = self.auth.client();
        let use_censor = self.settings.get_bool(SettingKey::CensorEnabled);
        let censor = self.censor.clone();
        async move {
            if use_censor {
                if let Some(url) = censor.replacement_url(&track_id).await {
                    match censor.cached_audio(&url).await {
                        Ok(path) => return Ok(replacement_stream(path)),
                        Err(error)
                            if error
                                .downcast_ref::<reqwest::Error>()
                                .and_then(|e| e.status())
                                .is_some_and(|s| matches!(s.as_u16(), 403 | 404 | 410)) => {}
                        Err(_) => return Ok(replacement_stream(url)),
                    }
                }
            }
            let client = client.ok_or_else(|| NOT_SIGNED_IN.to_owned())?;
            let quality = quality.api_value();
            let error = match file_info(&client, &track_id, quality).await {
                Ok(info) => match stream_info(info) {
                    Ok(stream) => return Ok(stream),
                    Err(message) => message,
                },
                Err(e) => {
                    // YmClient объединяет 401 и 403 в Unauthorized.
                    if !matches!(e.status(), Some(401 | 403 | 404)) {
                        return Err(e.to_string());
                    }
                    e.to_string()
                }
            };
            if use_censor {
                if let Some(mut stream) = reissue(&client, &track_id, quality).await {
                    if let Ok(path) = censor.cached_audio(&stream.url).await {
                        stream.url = path;
                    }
                    return Ok(stream);
                }
            }
            Err(error)
        }
        .boxed()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_reissue_but_rejects_other_recordings() {
        let original: Track = serde_json::from_value(serde_json::json!({
            "id": 126519789, "title": "BABY SKUFF", "artists": [{"id": 17528482}],
            "available": false, "durationMs": 111420
        }))
        .unwrap();
        let mut other = original.clone();
        other.available = Some(true);
        assert!(!same_recording(&original, &other));
        other.id = Some("132599818".into());
        assert!(same_recording(&original, &other));
        other.version = Some("Live".into());
        assert!(!same_recording(&original, &other));
        other.version = None;
        other.artists.as_mut().unwrap()[0].id = Some("42".into());
        assert!(!same_recording(&original, &other));
    }
}
