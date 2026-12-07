// Canvas — мост QML для поиска, кэширования и переключения видеошотов (Canvas).
use std::pin::Pin;

use cxx_qt::{CxxQtType, Threading};
use cxx_qt_lib::QString;
use ym_api::items::TrackItem;
use ym_platform::SettingKey;
use ym_services::CanvasEvent;

use super::{Delivery, forward_events, track_from_map};
use crate::context::ctx;
use crate::qt::QVariantMap;

#[cxx_qt::bridge]
pub mod qobject {
    unsafe extern "C++" {
        include!("cxx-qt-lib/qstring.h");
        type QString = cxx_qt_lib::QString;
        include!("cxx-qt-lib/qmap.h");
        type QMap_QString_QVariant = cxx_qt_lib::QMap<cxx_qt_lib::QMapPair_QString_QVariant>;
    }

    unsafe extern "RustQt" {
        #[qobject]
        #[qproperty(QString, track_id, cxx_name = "trackId", READ, NOTIFY = changed)]
        #[qproperty(QString, uri, READ, NOTIFY = changed)]
        #[qproperty(bool, enabled, READ, NOTIFY = changed)]
        type Canvas = super::CanvasRust;

        #[qsignal]
        fn changed(self: Pin<&mut Canvas>);

        #[qinvokable]
        fn resolve(self: Pin<&mut Canvas>, track: &QMap_QString_QVariant);

        #[qinvokable]
        #[cxx_name = "isEnabled"]
        fn is_enabled(self: &Canvas, track_id: &QString) -> bool;

        #[qinvokable]
        #[cxx_name = "setEnabled"]
        fn set_enabled(self: Pin<&mut Canvas>, track_id: &QString, enabled: bool);

        #[qinvokable]
        fn toggle(self: Pin<&mut Canvas>);

        #[qinvokable]
        #[cxx_name = "clearCache"]
        fn clear_cache(self: Pin<&mut Canvas>);
    }

    impl cxx_qt::Threading for Canvas {}
    impl cxx_qt::Initialize for Canvas {}
}

#[derive(Default)]
pub struct CanvasRust {
    track_id: QString,
    uri: QString,
    enabled: bool,
    last_track: Option<TrackItem>,
}

impl qobject::Canvas {
    fn resolve(mut self: Pin<&mut Self>, track: &QVariantMap) {
        let Some(item) = track_from_map(track) else {
            let mut this = self.as_mut().rust_mut();
            if !this.track_id.is_empty() || !this.uri.is_empty() || this.enabled {
                this.track_id = QString::default();
                this.uri = QString::default();
                this.enabled = false;
                this.last_track = None;
                self.changed();
            }
            return;
        };

        let track_id = item.track_id.clone();
        let canvas = &ctx().services.canvas;
        let cached = canvas.cached_uri(&track_id).unwrap_or_default();
        let enabled = canvas.is_enabled(&track_id);

        let next_id = QString::from(track_id.as_str());
        let next_uri = QString::from(cached.as_str());
        let same_state = self.track_id == next_id && self.uri == next_uri && self.enabled == enabled;

        {
            let mut this = self.as_mut().rust_mut();
            this.track_id = next_id;
            this.uri = next_uri;
            this.enabled = enabled;
            this.last_track = Some(item.clone());
        }
        if !same_state {
            self.as_mut().changed();
        }
        canvas.resolve(item);
    }

    fn is_enabled(&self, track_id: &QString) -> bool {
        ctx().services.canvas.is_enabled(&track_id.to_string())
    }

    fn set_enabled(mut self: Pin<&mut Self>, track_id: &QString, enabled: bool) {
        let id = track_id.to_string();
        ctx().services.canvas.set_enabled(&id, enabled);
        if self.track_id == *track_id && self.enabled != enabled {
            self.as_mut().rust_mut().enabled = enabled;
            self.changed();
        }
    }

    fn toggle(self: Pin<&mut Self>) {
        let track_id = self.track_id.clone();
        if track_id.is_empty() {
            return;
        }
        let next = !self.enabled;
        self.set_enabled(&track_id, next);
    }

    fn clear_cache(mut self: Pin<&mut Self>) {
        ctx().services.canvas.clear_cache();
        let last = {
            let mut this = self.as_mut().rust_mut();
            this.uri = QString::default();
            this.last_track.clone()
        };
        self.as_mut().changed();
        if let Some(track) = last {
            ctx().services.canvas.resolve(track);
        }
    }

    fn on_event(mut self: Pin<&mut Self>, delivery: Delivery<CanvasEvent>) {
        match delivery {
            Delivery::Event(CanvasEvent::Resolved { track_id, uri }) => {
                if self.track_id.to_string() == track_id {
                    let next_uri = QString::from(uri.as_str());
                    if self.uri != next_uri {
                        self.as_mut().rust_mut().uri = next_uri;
                        self.changed();
                    }
                }
            }
            Delivery::Event(CanvasEvent::PrefsChanged) | Delivery::Lagged => {
                let id = self.track_id.to_string();
                let canvas = &ctx().services.canvas;
                let enabled = canvas.is_enabled(&id);
                let uri = canvas.cached_uri(&id).map(|u| QString::from(u.as_str())).unwrap_or_else(|| self.uri.clone());
                if self.enabled != enabled || self.uri != uri {
                    let mut this = self.as_mut().rust_mut();
                    this.enabled = enabled;
                    this.uri = uri;
                    self.changed();
                }
            }
        }
    }

    fn on_setting(self: Pin<&mut Self>, delivery: Delivery<SettingKey>) {
        let changed_sp_dc = match delivery {
            Delivery::Event(key) => key == SettingKey::SpotifySpDc,
            Delivery::Lagged => true,
        };
        if changed_sp_dc {
            self.clear_cache();
        }
    }
}

impl cxx_qt::Initialize for qobject::Canvas {
    fn initialize(self: Pin<&mut Self>) {
        let canvas_events = ctx().services.canvas.subscribe();
        let settings_events = ctx().services.settings.subscribe();
        forward_events(self.qt_thread(), canvas_events, Self::on_event);
        forward_events(self.qt_thread(), settings_events, Self::on_setting);
    }
}
