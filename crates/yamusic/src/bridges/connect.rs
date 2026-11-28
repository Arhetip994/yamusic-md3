use std::pin::Pin;

use cxx_qt::{CxxQtType, Threading};
use cxx_qt_lib::QString;

use crate::connect::{manager, start_server};
use crate::context::ctx;

#[cxx_qt::bridge]
pub mod qobject {
    unsafe extern "C++" {
        include!("cxx-qt-lib/qstring.h");
        type QString = cxx_qt_lib::QString;
    }

    unsafe extern "RustQt" {
        #[qobject]
        #[qproperty(QString, qr_code_svg, cxx_name = "qrCodeSvg", READ, NOTIFY = qr_code_changed)]
        #[qproperty(QString, local_ip, cxx_name = "localIp", READ, NOTIFY = qr_code_changed)]
        #[qproperty(i32, server_port, cxx_name = "serverPort", READ, CONSTANT)]
        #[qproperty(bool, connected, READ, NOTIFY = connected_changed)]
        #[qproperty(QString, connected_device, cxx_name = "connectedDevice", READ, NOTIFY = connected_changed)]
        type Connect = super::ConnectRust;

        #[qinvokable]
        fn disconnect(self: Pin<&mut Connect>);

        #[qinvokable]
        #[cxx_name = "refreshQr"]
        fn refresh_qr(self: Pin<&mut Connect>);

        #[qsignal]
        #[cxx_name = "qrCodeChanged"]
        fn qr_code_changed(self: Pin<&mut Connect>);

        #[qsignal]
        #[cxx_name = "connectedChanged"]
        fn connected_changed(self: Pin<&mut Connect>);
    }

    impl cxx_qt::Threading for Connect {}
    impl cxx_qt::Initialize for Connect {}
}

pub struct ConnectRust {
    qr_code_svg: QString,
    local_ip: QString,
    server_port: i32,
    connected: bool,
    connected_device: QString,
}

impl Default for ConnectRust {
    fn default() -> Self {
        let mgr = manager();
        let qr = mgr.qr_svg.lock().map(|g| g.clone()).unwrap_or_default();
        Self {
            qr_code_svg: QString::from(&qr),
            local_ip: QString::from(&mgr.local_ip),
            server_port: mgr.port as i32,
            connected: false,
            connected_device: QString::default(),
        }
    }
}

impl qobject::Connect {
    fn disconnect(mut self: Pin<&mut Self>) {
        manager().set_connected(None);
        self.as_mut().rust_mut().connected = false;
        self.as_mut().rust_mut().connected_device = QString::default();
        self.as_mut().connected_changed();
    }

    fn refresh_qr(mut self: Pin<&mut Self>) {
        let mgr = manager();
        mgr.update_qr_svg();
        let qr = mgr.qr_svg.lock().map(|g| g.clone()).unwrap_or_default();
        self.as_mut().rust_mut().qr_code_svg = QString::from(&qr);
        self.as_mut().qr_code_changed();
    }

    fn sync_state(mut self: Pin<&mut Self>) {
        let mgr = manager();
        let dev = mgr.connected_device_name();
        let is_conn = dev.is_some();
        let dev_qstr = dev.map(|s| QString::from(&s)).unwrap_or_default();

        if self.connected != is_conn || self.connected_device != dev_qstr {
            self.as_mut().rust_mut().connected = is_conn;
            self.as_mut().rust_mut().connected_device = dev_qstr;
            self.as_mut().connected_changed();
        }
    }
}

impl cxx_qt::Initialize for qobject::Connect {
    fn initialize(self: Pin<&mut Self>) {
        start_server();

        // Периодическая проверка статуса подключения
        let thread = self.qt_thread();
        ctx().rt.spawn(async move {
            loop {
                tokio::time::sleep(std::time::Duration::from_millis(500)).await;
                if thread.queue(|conn| conn.sync_state()).is_err() {
                    break;
                }
            }
        });
    }
}
