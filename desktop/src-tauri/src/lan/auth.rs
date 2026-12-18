use crate::config::{
    hash_token_sha256, load_paired_devices, save_paired_devices, AppPaths, PairedDeviceRecord,
    PairedDeviceView,
};
use crate::domain::state::now_epoch_ms;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, VecDeque};
use std::net::IpAddr;
use std::sync::Arc;
use tokio::sync::{watch, Mutex};
use uuid::Uuid;

pub const PAIRING_TTL_MS: i64 = 120_000;
const RATE_LIMIT_WINDOW_MS: i64 = 60_000;
const RATE_LIMIT_MAX_ATTEMPTS: usize = 5;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QrPairingPayload {
    pub v: u8,
    pub server_id: String,
    pub ip: String,
    pub port: u16,
    pub fp: String,
    pub code: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActivePairingSession {
    pub payload: QrPairingPayload,
    pub expires_at_ms: i64,
}

#[derive(Debug)]
struct PendingCode {
    code: String,
    expires_at_ms: i64,
}

#[derive(Debug, PartialEq, Eq)]
pub enum PairAttemptError {
    RateLimited,
    InvalidOrExpired,
    Storage(String),
}

pub struct AuthManager {
    paths: AppPaths,
    pending_code: Mutex<Option<PendingCode>>,
    devices: Mutex<Vec<PairedDeviceRecord>>,
    rate_limits: Mutex<HashMap<IpAddr, VecDeque<i64>>>,
    /// Per-device revocation signal: sending `true` closes all active WebSockets for that deviceId.
    active_ws_revokers: Mutex<HashMap<String, Vec<watch::Sender<bool>>>>,
}

impl AuthManager {
    pub fn new(paths: AppPaths) -> Result<Arc<Self>, String> {
        let devices = load_paired_devices(&paths)?;
        Ok(Arc::new(Self {
            paths,
            pending_code: Mutex::new(None),
            devices: Mutex::new(devices),
            rate_limits: Mutex::new(HashMap::new()),
            active_ws_revokers: Mutex::new(HashMap::new()),
        }))
    }

    fn random_token_base64url() -> String {
        let mut bytes = [0u8; 32];
        rand::rng().fill_bytes(&mut bytes);
        URL_SAFE_NO_PAD.encode(bytes)
    }

    pub async fn start_pairing(
        &self,
        server_id: &str,
        ip: &str,
        port: u16,
        fingerprint: &str,
    ) -> ActivePairingSession {
        let code = Self::random_token_base64url();
        let expires_at_ms = now_epoch_ms() + PAIRING_TTL_MS;

        {
            let mut guard = self.pending_code.lock().await;
            *guard = Some(PendingCode {
                code: code.clone(),
                expires_at_ms,
            });
        }

        ActivePairingSession {
            payload: QrPairingPayload {
                v: 1,
                server_id: server_id.to_string(),
                ip: ip.to_string(),
                port,
                fp: fingerprint.to_string(),
                code,
            },
            expires_at_ms,
        }
    }

    pub async fn complete_pairing(
        &self,
        client_ip: IpAddr,
        pairing_code: &str,
        device_name: &str,
    ) -> Result<(PairedDeviceRecord, String), PairAttemptError> {
        let now = now_epoch_ms();

        // Enforce 5 attempts/min per IP and evict stale IP entries
        {
            let mut limits = self.rate_limits.lock().await;
            limits.retain(|_, q| {
                while let Some(&oldest) = q.front() {
                    if now - oldest > RATE_LIMIT_WINDOW_MS {
                        q.pop_front();
                    } else {
                        break;
                    }
                }
                !q.is_empty()
            });
            let entry = limits.entry(client_ip).or_default();
            if entry.len() >= RATE_LIMIT_MAX_ATTEMPTS {
                return Err(PairAttemptError::RateLimited);
            }
            entry.push_back(now);
        }

        // Validate and consume single-use code
        {
            let mut pending = self.pending_code.lock().await;
            let Some(ref active) = *pending else {
                return Err(PairAttemptError::InvalidOrExpired);
            };
            if now > active.expires_at_ms || active.code != pairing_code.trim() {
                if now > active.expires_at_ms {
                    *pending = None;
                }
                return Err(PairAttemptError::InvalidOrExpired);
            }
            *pending = None;
        }

        let auth_token = Self::random_token_base64url();
        let clean_name = device_name.trim();
        let record = PairedDeviceRecord {
            device_id: Uuid::new_v4().to_string(),
            device_name: if clean_name.is_empty() {
                "Android Device".to_string()
            } else {
                clean_name.chars().take(64).collect()
            },
            token_hash_sha256: hash_token_sha256(&auth_token),
            created_at_ms: now,
            last_seen_ms: now,
        };

        let mut devices = self.devices.lock().await;
        devices.push(record.clone());
        save_paired_devices(&self.paths, &devices).map_err(PairAttemptError::Storage)?;

        Ok((record, auth_token))
    }

    pub async fn authenticate_bearer(&self, bearer_token: &str) -> Option<String> {
        let token_hash = hash_token_sha256(bearer_token);
        let now = now_epoch_ms();
        let mut devices = self.devices.lock().await;
        if let Some(dev) = devices
            .iter_mut()
            .find(|d| d.token_hash_sha256 == token_hash)
        {
            dev.last_seen_ms = now;
            return Some(dev.device_id.clone());
        }
        None
    }

    pub async fn register_ws_connection(&self, device_id: &str) -> Option<watch::Receiver<bool>> {
        let devices = self.devices.lock().await;
        if !devices.iter().any(|d| d.device_id == device_id) {
            return None;
        }
        let (tx, rx) = watch::channel(false);
        let mut map = self.active_ws_revokers.lock().await;
        let list = map.entry(device_id.to_string()).or_default();
        list.retain(|sender| !sender.is_closed());
        list.push(tx);
        Some(rx)
    }

    pub async fn cleanup_closed_ws(&self) {
        let mut map = self.active_ws_revokers.lock().await;
        map.retain(|_, list| {
            list.retain(|sender| !sender.is_closed());
            !list.is_empty()
        });
    }

    pub async fn connected_device_count(&self) -> usize {
        self.cleanup_closed_ws().await;
        self.active_ws_revokers.lock().await.len()
    }

    pub async fn list_devices(&self) -> Vec<PairedDeviceView> {
        self.cleanup_closed_ws().await;
        let active_map = self.active_ws_revokers.lock().await;
        let devices = self.devices.lock().await;
        devices
            .iter()
            .map(|d| PairedDeviceView {
                device_id: d.device_id.clone(),
                device_name: d.device_name.clone(),
                created_at_ms: d.created_at_ms,
                last_seen_ms: d.last_seen_ms,
                is_connected: active_map.contains_key(&d.device_id),
            })
            .collect()
    }

    pub async fn revoke_device(&self, device_id: &str) -> Result<bool, String> {
        let removed = {
            let mut devices = self.devices.lock().await;
            let prev_len = devices.len();
            devices.retain(|d| d.device_id != device_id);
            let changed = devices.len() != prev_len;
            if changed {
                save_paired_devices(&self.paths, &devices)?;
            }
            changed
        };

        if let Some(senders) = self.active_ws_revokers.lock().await.remove(device_id) {
            for tx in senders {
                let _ = tx.send(true);
            }
        }

        Ok(removed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    use std::net::Ipv4Addr;

    #[tokio::test]
    async fn pairing_is_single_use_rate_limited_and_revocable() {
        let dir = std::env::temp_dir().join(format!("lolremote-auth-test-{}", Uuid::new_v4()));
        let paths = AppPaths::from_data_dir(dir.clone()).unwrap();
        let auth = AuthManager::new(paths).unwrap();
        let ip = IpAddr::V4(Ipv4Addr::new(192, 168, 1, 50));

        let session = auth
            .start_pairing("srv-1", "192.168.1.42", 38443, "ABCD")
            .await;

        let (rec, token) = auth
            .complete_pairing(ip, &session.payload.code, "Pixel 9")
            .await
            .expect("first pairing succeeds");

        assert!(auth.authenticate_bearer(&token).await.is_some());

        // Single-use: second attempt with same code fails
        assert_eq!(
            auth.complete_pairing(ip, &session.payload.code, "Pixel 9")
                .await
                .unwrap_err(),
            PairAttemptError::InvalidOrExpired
        );

        // Revoke closes WS and invalidates token
        let mut rx = auth.register_ws_connection(&rec.device_id).await.unwrap();
        assert!(auth.revoke_device(&rec.device_id).await.unwrap());
        assert!(*rx.borrow_and_update());
        assert!(auth.authenticate_bearer(&token).await.is_none());

        // Rate limiting: 3 more failed attempts hit 5 total in 60s -> 6th is RateLimited
        for _ in 0..3 {
            let _ = auth.complete_pairing(ip, "bad", "Phone").await;
        }
        assert_eq!(
            auth.complete_pairing(ip, "bad", "Phone").await.unwrap_err(),
            PairAttemptError::RateLimited
        );

        let _ = fs::remove_dir_all(dir);
    }
}
