use crate::lan::tls::primary_lan_ipv4;
use mdns_sd::{ServiceDaemon, ServiceInfo};
use std::collections::HashMap;

pub struct MdnsBroadcaster {
    daemon: Option<ServiceDaemon>,
    fullname: Option<String>,
    pub active: bool,
    pub status_message: String,
}

impl MdnsBroadcaster {
    pub fn start(server_id: &str, server_name: &str, port: u16) -> Self {
        let daemon = match ServiceDaemon::new() {
            Ok(d) => d,
            Err(e) => {
                log::warn!("mDNS daemon failed to start: {e}");
                return Self {
                    daemon: None,
                    fullname: None,
                    active: false,
                    status_message: format!("mDNS unavailable: {e}"),
                };
            }
        };

        let safe_host: String = server_name
            .chars()
            .filter(|c| c.is_ascii_alphanumeric() || *c == '-')
            .collect();
        let host_label = if safe_host.is_empty() {
            "lolremote".to_string()
        } else {
            safe_host
        };
        let host_name = format!("{host_label}.local.");
        let instance_name = format!("lolremote-{}", &server_id[..8.min(server_id.len())]);
        let ip = primary_lan_ipv4();

        let mut props = HashMap::new();
        props.insert("serverId".to_string(), server_id.to_string());
        props.insert("v".to_string(), "1".to_string());

        let service_info = match ServiceInfo::new(
            "_lolremote._tcp.local.",
            &instance_name,
            &host_name,
            ip.as_str(),
            port,
            props,
        ) {
            Ok(info) => info.enable_addr_auto(),
            Err(e) => {
                log::warn!("Failed to create mDNS ServiceInfo: {e}");
                return Self {
                    daemon: Some(daemon),
                    fullname: None,
                    active: false,
                    status_message: format!("mDNS config error: {e}"),
                };
            }
        };

        let fullname = service_info.get_fullname().to_string();
        match daemon.register(service_info) {
            Ok(()) => Self {
                daemon: Some(daemon),
                fullname: Some(fullname),
                active: true,
                status_message: "Broadcasting _lolremote._tcp.local.".to_string(),
            },
            Err(e) => {
                log::warn!("Failed to register mDNS service: {e}");
                Self {
                    daemon: Some(daemon),
                    fullname: None,
                    active: false,
                    status_message: format!("mDNS registration failed: {e}"),
                }
            }
        }
    }

    pub fn stop(&mut self) {
        if let (Some(daemon), Some(fullname)) = (&self.daemon, &self.fullname) {
            let _ = daemon.unregister(fullname);
        }
        if let Some(daemon) = self.daemon.take() {
            let _ = daemon.shutdown();
        }
        self.active = false;
    }
}

impl Drop for MdnsBroadcaster {
    fn drop(&mut self) {
        self.stop();
    }
}
