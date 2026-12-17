use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs;
use std::path::{Path, PathBuf};
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppIdentity {
    pub server_id: String,
    pub server_name: String,
    pub lan_port: u16,
    pub league_path: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairedDeviceRecord {
    pub device_id: String,
    pub device_name: String,
    pub token_hash_sha256: String,
    pub created_at_ms: i64,
    pub last_seen_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairedDeviceView {
    pub device_id: String,
    pub device_name: String,
    pub created_at_ms: i64,
    pub last_seen_ms: i64,
    pub is_connected: bool,
}

#[derive(Debug, Clone)]
pub struct AppPaths {
    pub data_dir: PathBuf,
    pub identity_file: PathBuf,
    pub devices_file: PathBuf,
    pub cert_file: PathBuf,
    pub key_file: PathBuf,
}

impl AppPaths {
    pub fn from_data_dir(data_dir: PathBuf) -> std::io::Result<Self> {
        fs::create_dir_all(&data_dir)?;
        Ok(Self {
            identity_file: data_dir.join("identity.json"),
            devices_file: data_dir.join("paired_devices.json"),
            cert_file: data_dir.join("tls_cert.pem"),
            key_file: data_dir.join("tls_key.pem"),
            data_dir,
        })
    }
}

pub fn load_or_create_identity(paths: &AppPaths) -> Result<AppIdentity, String> {
    if paths.identity_file.exists() {
        let raw = fs::read_to_string(&paths.identity_file)
            .map_err(|e| format!("Failed to read identity.json: {e}"))?;
        let parsed: AppIdentity = serde_json::from_str(&raw)
            .map_err(|e| format!("Failed to parse identity.json: {e}"))?;
        return Ok(parsed);
    }

    let server_name = std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "LoL-Desktop".to_string());

    let identity = AppIdentity {
        server_id: Uuid::new_v4().to_string(),
        server_name,
        lan_port: 38443,
        league_path: None,
    };

    save_identity(paths, &identity)?;
    Ok(identity)
}

pub fn save_identity(paths: &AppPaths, identity: &AppIdentity) -> Result<(), String> {
    let json = serde_json::to_string_pretty(identity)
        .map_err(|e| format!("Failed to serialize identity: {e}"))?;
    write_private_file(&paths.identity_file, json.as_bytes())
}

pub fn load_paired_devices(paths: &AppPaths) -> Result<Vec<PairedDeviceRecord>, String> {
    if !paths.devices_file.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(&paths.devices_file)
        .map_err(|e| format!("Failed to read paired_devices.json: {e}"))?;
    serde_json::from_str(&raw).map_err(|e| format!("Failed to parse paired_devices.json: {e}"))
}

pub fn save_paired_devices(
    paths: &AppPaths,
    devices: &[PairedDeviceRecord],
) -> Result<(), String> {
    let json = serde_json::to_string_pretty(devices)
        .map_err(|e| format!("Failed to serialize paired devices: {e}"))?;
    write_private_file(&paths.devices_file, json.as_bytes())
}

pub fn write_private_file(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create parent dir: {e}"))?;
    }
    fs::write(path, bytes).map_err(|e| format!("Failed to write {}: {e}", path.display()))?;

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let perms = fs::Permissions::from_mode(0o600);
        let _ = fs::set_permissions(path, perms);
    }

    Ok(())
}

pub fn hash_token_sha256(token: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(token.as_bytes());
    hex::encode_upper(hasher.finalize())
}
