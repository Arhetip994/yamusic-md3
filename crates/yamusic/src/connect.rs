//! YaMusic Connect — сервер синхронизации и удалённого управления между ПК и телефоном.
//! Протокол:
//! - HTTP/SSE на порту 43825
//! - UDP broadcast discovery на порту 43825
//! - QR-код: yamusic://connect?host=<ip>&port=43825&name=<name>&id=<id>

use std::net::{IpAddr, SocketAddr};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use qrcode::QrCode;
use qrcode::render::svg;
use serde::{Deserialize, Serialize};
use serde_json::json;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream, UdpSocket};
use tokio::sync::broadcast;
use ym_api::items::{PlayContext, TrackItem};

use crate::context::ctx;

pub const CONNECT_PORT: u16 = 43825;

/// Снимок трека для Connect-протокола.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ConnectTrack {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub album: String,
    #[serde(rename = "coverUri")]
    pub cover_uri: String,
    #[serde(rename = "durationMs")]
    pub duration_ms: i64,
}

/// Снимок состояния плеера для Connect-протокола.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ConnectState {
    pub track: Option<ConnectTrack>,
    #[serde(rename = "isPlaying")]
    pub is_playing: Boolean,
    #[serde(rename = "isBuffering")]
    pub is_buffering: bool,
    #[serde(rename = "positionMs")]
    pub position_ms: i64,
    #[serde(rename = "durationMs")]
    pub duration_ms: i64,
    pub volume: f64,
    pub shuffle: bool,
    pub repeat: String,
    pub source: String,
}

type Boolean = bool;

/// Команда от мобильного приложения.
#[derive(Clone, Debug, Deserialize)]
pub struct ConnectCommand {
    pub action: String,
    #[serde(default)]
    pub device: Option<String>,
    #[serde(rename = "positionMs")]
    pub position_ms: Option<i64>,
    pub volume: Option<f64>,
    pub track: Option<ConnectTrack>,
    #[serde(rename = "isPlaying")]
    pub is_playing: Option<bool>,
}

pub struct ConnectManager {
    pub local_ip: String,
    pub port: u16,
    pub device_id: String,
    pub computer_name: String,
    pub connected_device: Arc<Mutex<Option<String>>>,
    pub qr_svg: Arc<Mutex<String>>,
    pub is_running: AtomicBool,
    pub state_updates: broadcast::Sender<String>,
}

static MANAGER: std::sync::OnceLock<Arc<ConnectManager>> = std::sync::OnceLock::new();

pub fn manager() -> &'static Arc<ConnectManager> {
    MANAGER.get_or_init(|| {
        let ip = get_local_ip().map(|i| i.to_string()).unwrap_or_else(|| "127.0.0.1".into());
        let device_id = uuid::Uuid::new_v4().to_string();
        let computer_name = std::env::var("HOSTNAME")
            .or_else(|_| std::env::var("COMPUTERNAME"))
            .unwrap_or_else(|_| "Компьютер".into());

        let (tx, _) = broadcast::channel(64);
        let mgr = Arc::new(ConnectManager {
            local_ip: ip.clone(),
            port: CONNECT_PORT,
            device_id: device_id.clone(),
            computer_name: computer_name.clone(),
            connected_device: Arc::new(Mutex::new(None)),
            qr_svg: Arc::new(Mutex::new(String::new())),
            is_running: AtomicBool::new(false),
            state_updates: tx,
        });

        mgr.update_qr_svg();
        mgr
    })
}

impl ConnectManager {
    pub fn update_qr_svg(&self) {
        let uri = format!(
            "yamusic://connect?host={}&port={}&name={}&id={}",
            self.local_ip,
            self.port,
            urlencoding(&self.computer_name),
            self.device_id
        );
        if let Ok(code) = QrCode::new(uri.as_bytes()) {
            let svg = code
                .render::<svg::Color>()
                .min_dimensions(200, 200)
                .quiet_zone(false)
                .build();
            let data_url = format!("data:image/svg+xml;utf8,{}", svg);
            if let Ok(mut g) = self.qr_svg.lock() {
                *g = data_url;
            }
        }
    }

    pub fn current_state(&self) -> ConnectState {
        let snap = ctx().services.player.snapshot();
        let track = snap.track.as_ref().map(|t| ConnectTrack {
            id: t.track_id.clone(),
            title: t.title.clone(),
            artists: t.artists.clone(),
            album: t.album.clone(),
            cover_uri: t.cover.clone(),
            duration_ms: t.duration_ms,
        });

        ConnectState {
            track,
            is_playing: snap.playing,
            is_buffering: snap.buffering,
            position_ms: snap.position_ms,
            duration_ms: snap.duration_ms,
            volume: snap.volume,
            shuffle: snap.shuffle,
            repeat: snap.repeat.as_str().to_string(),
            source: snap.source().to_string(),
        }
    }

    pub fn set_connected(&self, device_name: Option<String>) {
        if let Ok(mut lock) = self.connected_device.lock() {
            *lock = device_name;
        }
    }

    pub fn connected_device_name(&self) -> Option<String> {
        self.connected_device.lock().ok().and_then(|g| g.clone())
    }
}

pub fn get_local_ip() -> Option<IpAddr> {
    // 1. Приоритет физическим сетевым интерфейсам в LAN (en*, eth*, wl*), исключая tun, tap, docker, wg
    #[cfg(target_os = "linux")]
    if let Ok(entries) = std::fs::read_dir("/sys/class/net") {
        let mut candidates = Vec::new();
        for entry in entries.flatten() {
            let ifname = entry.file_name().to_string_lossy().to_string();
            if ifname.starts_with("lo")
                || ifname.starts_with("tun")
                || ifname.starts_with("tap")
                || ifname.starts_with("docker")
                || ifname.starts_with("wg")
            {
                continue;
            }
            if let Some(ip) = get_interface_ipv4(&ifname) {
                let priority = if ifname.starts_with("en") || ifname.starts_with("eth") || ifname.starts_with("wl") {
                    10
                } else {
                    1
                };
                candidates.push((priority, ip));
            }
        }
        candidates.sort_by(|a, b| b.0.cmp(&a.0));
        if let Some((_, ip)) = candidates.first() {
            return Some(*ip);
        }
    }

    // 2. Фаллбек: подключение к публичному сокету
    let socket = std::net::UdpSocket::bind("0.0.0.0:0").ok()?;
    socket.connect("8.8.8.8:80").ok()?;
    Some(socket.local_addr().ok()?.ip())
}

#[cfg(target_os = "linux")]
fn get_interface_ipv4(ifname: &str) -> Option<IpAddr> {
    use std::os::unix::io::AsRawFd;
    let socket = std::net::UdpSocket::bind("0.0.0.0:0").ok()?;
    let fd = socket.as_raw_fd();

    #[repr(C)]
    struct Ifreq {
        ifr_name: [u8; 16],
        ifr_addr: libc::sockaddr_in,
    }

    let mut ifr: Ifreq = unsafe { std::mem::zeroed() };
    let bytes = ifname.as_bytes();
    let len = bytes.len().min(15);
    ifr.ifr_name[..len].copy_from_slice(&bytes[..len]);

    const SIOCGIFADDR: libc::c_ulong = 0x8915;
    let res = unsafe { libc::ioctl(fd, SIOCGIFADDR, &mut ifr) };
    if res == 0 && ifr.ifr_addr.sin_family == libc::AF_INET as u16 {
        let s_addr = ifr.ifr_addr.sin_addr.s_addr;
        let ip_bytes = s_addr.to_ne_bytes();
        let ip = std::net::Ipv4Addr::new(ip_bytes[0], ip_bytes[1], ip_bytes[2], ip_bytes[3]);
        if !ip.is_loopback() && !ip.is_unspecified() {
            return Some(IpAddr::V4(ip));
        }
    }
    None
}

fn urlencoding(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || b == b'-' || b == b'_' || b == b'.' || b == b'~' {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{:02X}", b));
        }
    }
    out
}

/// Запустить фоновые службы Connect (HTTP сервер и UDP discovery).
pub fn start_server() {
    let mgr = manager();
    if mgr.is_running.swap(true, Ordering::SeqCst) {
        return;
    }

    // UDP Discovery Responder
    ctx().rt.spawn(async move {
        let addr = SocketAddr::from(([0, 0, 0, 0], CONNECT_PORT));
        let socket = match UdpSocket::bind(addr).await {
            Ok(s) => s,
            Err(e) => {
                tracing::warn!("Не удалось открыть UDP сокет Connect {}: {}", addr, e);
                return;
            }
        };

        let mut buf = [0u8; 1024];
        loop {
            match socket.recv_from(&mut buf).await {
                Ok((len, peer)) => {
                    let msg = String::from_utf8_lossy(&buf[..len]);
                    if msg.contains("YAMUSIC_DISCOVERY_PING") {
                        let resp = json!({
                            "service": "yamusic_connect",
                            "name": manager().computer_name,
                            "port": CONNECT_PORT,
                            "id": manager().device_id,
                            "version": "0.3.0",
                        })
                        .to_string();
                        let _ = socket.send_to(resp.as_bytes(), peer).await;
                    }
                }
                Err(e) => {
                    tracing::debug!("Ошибка UDP discovery: {}", e);
                    break;
                }
            }
        }
    });

    // Фоновая рассылка обновлений состояния
    ctx().rt.spawn(async move {
        let mut sub = ctx().services.player.subscribe();
        let mut last_pos = 0i64;
        let mut last_playing = false;

        loop {
            tokio::select! {
                evt = sub.events.recv() => {
                    if evt.is_err() { break; }
                    let state = manager().current_state();
                    if let Ok(json_str) = serde_json::to_string(&state) {
                        let _ = manager().state_updates.send(json_str);
                    }
                }
                _ = tokio::time::sleep(Duration::from_millis(500)) => {
                    let snap = ctx().services.player.snapshot();
                    if snap.playing || snap.playing != last_playing || (snap.position_ms - last_pos).abs() > 1000 {
                        last_pos = snap.position_ms;
                        last_playing = snap.playing;
                        let state = manager().current_state();
                        if let Ok(json_str) = serde_json::to_string(&state) {
                            let _ = manager().state_updates.send(json_str);
                        }
                    }
                }
            }
        }
    });

    // TCP/HTTP сервер
    ctx().rt.spawn(async move {
        let addr = SocketAddr::from(([0, 0, 0, 0], CONNECT_PORT));
        let listener = match TcpListener::bind(addr).await {
            Ok(l) => l,
            Err(e) => {
                tracing::warn!("Не удалось запустить HTTP сервер Connect {}: {}", addr, e);
                return;
            }
        };

        tracing::info!("YaMusic Connect запущен на http://{}:{}", manager().local_ip, CONNECT_PORT);

        loop {
            match listener.accept().await {
                Ok((stream, _)) => {
                    tokio::spawn(handle_connection(stream));
                }
                Err(e) => {
                    tracing::debug!("Ошибка accept: {}", e);
                }
            }
        }
    });
}

async fn handle_connection(mut stream: TcpStream) {
    let mut buf = Vec::with_capacity(4096);
    let mut temp = [0u8; 2048];
    let mut header_end = None;
    let mut content_length: usize = 0;

    // Читаем заголовки с таймаутом 5 секунд
    let read_result = tokio::time::timeout(Duration::from_secs(5), async {
        loop {
            let n = match stream.read(&mut temp).await {
                Ok(n) if n > 0 => n,
                _ => return false,
            };
            buf.extend_from_slice(&temp[..n]);

            if let Some(pos) = find_header_end(&buf) {
                header_end = Some(pos);
                let headers_str = String::from_utf8_lossy(&buf[..pos]);
                for line in headers_str.lines() {
                    let lower = line.to_ascii_lowercase();
                    if lower.starts_with("content-length:") {
                        if let Some(val) = line.split(':').nth(1) {
                            content_length = val.trim().parse::<usize>().unwrap_or(0);
                        }
                    }
                }
                break;
            }

            if buf.len() > 65536 {
                return false;
            }
        }

        let header_pos = match header_end {
            Some(pos) => pos,
            None => return false,
        };

        // Дочитываем тело согласно Content-Length
        let needed_total = header_pos + content_length;
        while buf.len() < needed_total {
            let n = match stream.read(&mut temp).await {
                Ok(n) if n > 0 => n,
                _ => break,
            };
            buf.extend_from_slice(&temp[..n]);
        }

        true
    })
    .await;

    if read_result.is_err() || read_result == Ok(false) {
        return;
    }

    let header_pos = match header_end {
        Some(pos) => pos,
        None => return,
    };

    let headers_str = String::from_utf8_lossy(&buf[..header_pos]);
    let mut lines = headers_str.lines();
    let first_line = lines.next().unwrap_or("");
    let mut parts = first_line.split_whitespace();
    let method = parts.next().unwrap_or("");
    let path = parts.next().unwrap_or("");

    let needed_total = header_pos + content_length;
    let body_bytes = if buf.len() >= header_pos {
        &buf[header_pos..buf.len().min(needed_total)]
    } else {
        &[]
    };

    // CORS preflight
    if method == "OPTIONS" {
        let resp = "HTTP/1.1 204 No Content\r\n\
                    Access-Control-Allow-Origin: *\r\n\
                    Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n\
                    Access-Control-Allow-Headers: *\r\n\
                    Connection: close\r\n\r\n";
        let _ = stream.write_all(resp.as_bytes()).await;
        let _ = stream.flush().await;
        let _ = stream.shutdown().await;
        return;
    }

    if path.starts_with("/api/connect/info") {
        let body = json!({
            "name": manager().computer_name,
            "version": "0.3.0",
            "deviceId": manager().device_id,
            "connected": manager().connected_device_name().is_some(),
            "connectedDevice": manager().connected_device_name(),
        })
        .to_string();

        let resp = format!(
            "HTTP/1.1 200 OK\r\n\
             Content-Type: application/json; charset=utf-8\r\n\
             Access-Control-Allow-Origin: *\r\n\
             Content-Length: {}\r\n\
             Connection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let _ = stream.write_all(resp.as_bytes()).await;
        let _ = stream.flush().await;
        let _ = stream.shutdown().await;
    } else if path.starts_with("/api/connect/state") {
        let state = manager().current_state();
        let body = serde_json::to_string(&state).unwrap_or_else(|_| "{}".into());
        let resp = format!(
            "HTTP/1.1 200 OK\r\n\
             Content-Type: application/json; charset=utf-8\r\n\
             Access-Control-Allow-Origin: *\r\n\
             Content-Length: {}\r\n\
             Connection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let _ = stream.write_all(resp.as_bytes()).await;
        let _ = stream.flush().await;
        let _ = stream.shutdown().await;
    } else if path.starts_with("/api/connect/events") {
        // SSE (Server-Sent Events)
        let header = "HTTP/1.1 200 OK\r\n\
                      Content-Type: text/event-stream\r\n\
                      Cache-Control: no-cache\r\n\
                      Connection: keep-alive\r\n\
                      Access-Control-Allow-Origin: *\r\n\r\n";
        if stream.write_all(header.as_bytes()).await.is_err() {
            return;
        }
        let _ = stream.flush().await;

        // Отправляем начальное состояние сразу
        let initial_state = serde_json::to_string(&manager().current_state()).unwrap_or_default();
        let msg = format!("data: {}\n\n", initial_state);
        if stream.write_all(msg.as_bytes()).await.is_err() {
            return;
        }
        let _ = stream.flush().await;

        let mut rx = manager().state_updates.subscribe();
        loop {
            match rx.recv().await {
                Ok(data) => {
                    let msg = format!("data: {}\n\n", data);
                    if stream.write_all(msg.as_bytes()).await.is_err() {
                        break;
                    }
                    if stream.flush().await.is_err() {
                        break;
                    }
                }
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                Err(_) => break,
            }
        }
    } else if path.starts_with("/api/connect/command") && method == "POST" {
        let body_str = String::from_utf8_lossy(body_bytes);
        tracing::info!("Connect command received: {}", body_str);
        if let Ok(cmd) = serde_json::from_str::<ConnectCommand>(&body_str) {
            execute_command(cmd).await;
        } else {
            tracing::warn!("Failed to parse Connect command: {}", body_str);
        }

        let resp_body = json!({"ok": true}).to_string();
        let resp = format!(
            "HTTP/1.1 200 OK\r\n\
             Content-Type: application/json; charset=utf-8\r\n\
             Access-Control-Allow-Origin: *\r\n\
             Content-Length: {}\r\n\
             Connection: close\r\n\r\n{}",
            resp_body.len(),
            resp_body
        );
        let _ = stream.write_all(resp.as_bytes()).await;
        let _ = stream.flush().await;
        let _ = stream.shutdown().await;
    } else {
        let resp = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        let _ = stream.write_all(resp.as_bytes()).await;
        let _ = stream.flush().await;
        let _ = stream.shutdown().await;
    }
}

fn find_header_end(buf: &[u8]) -> Option<usize> {
    for i in 0..buf.len().saturating_sub(3) {
        if &buf[i..i + 4] == b"\r\n\r\n" {
            return Some(i + 4);
        }
    }
    for i in 0..buf.len().saturating_sub(1) {
        if &buf[i..i + 2] == b"\n\n" {
            return Some(i + 2);
        }
    }
    None
}

async fn execute_command(cmd: ConnectCommand) {
    let player = &ctx().services.player;
    if let Some(dev) = cmd.device {
        manager().set_connected(Some(dev));
    }

    match cmd.action.as_str() {
        "play" => player.play(),
        "pause" => player.pause(),
        "toggle" => player.toggle_play(),
        "next" => player.next(),
        "prev" => player.previous(),
        "seek" => {
            if let Some(ms) = cmd.position_ms {
                player.seek_ms(ms);
            }
        }
        "volume" => {
            if let Some(vol) = cmd.volume {
                player.set_volume(vol.clamp(0.0, 1.0));
            }
        }
        "disconnect" => {
            manager().set_connected(None);
        }
        "transfer" => {
            if let Some(track) = cmd.track {
                let clean_cover = if track.cover_uri.starts_with("https://https://") {
                    track.cover_uri.replacen("https://https://", "https://", 1)
                } else if !track.cover_uri.is_empty() && !track.cover_uri.starts_with("http") {
                    format!("https://{}", track.cover_uri)
                } else {
                    track.cover_uri
                };
                let track_item = TrackItem {
                    track_id: track.id,
                    album_id: String::new(),
                    title: track.title,
                    version: String::new(),
                    artists: track.artists,
                    artist_refs: Vec::new(),
                    album: track.album,
                    cover: clean_cover,
                    duration_ms: track.duration_ms,
                    explicit: false,
                    available: true,
                    background_video_uri: String::new(),
                };
                let pos = cmd.position_ms.unwrap_or(0);
                tracing::info!("Transferring playback to desktop: {} at {}ms", track_item.title, pos);
                player.play_items_at(
                    vec![track_item],
                    0,
                    PlayContext::new("connect", "phone"),
                    None,
                    pos,
                );
                if cmd.is_playing == Some(false) {
                    player.pause();
                }
            }
        }
        _ => {}
    }

    // Немедленно рассылаем обновлённое состояние
    if let Ok(json_str) = serde_json::to_string(&manager().current_state()) {
        let _ = manager().state_updates.send(json_str);
    }
}
