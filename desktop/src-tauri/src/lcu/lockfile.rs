use notify::{Config as NotifyConfig, Event, RecommendedWatcher, RecursiveMode, Watcher};
use serde::Deserialize;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;
use tokio::sync::{mpsc, watch};
use zeroize::{Zeroize, ZeroizeOnDrop};

#[derive(Clone, PartialEq, Eq, Zeroize, ZeroizeOnDrop)]
pub struct LcuCredentials {
    pub process_name: String,
    pub pid: u32,
    pub port: u16,
    pub password: String,
    pub protocol: String,
}

impl std::fmt::Debug for LcuCredentials {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LcuCredentials")
            .field("process_name", &self.process_name)
            .field("pid", &self.pid)
            .field("port", &self.port)
            .field("password", &"[REDACTED]")
            .field("protocol", &self.protocol)
            .finish()
    }
}

#[derive(Debug, Deserialize)]
struct RiotClientInstalls {
    #[serde(default)]
    associated_client: HashMap<String, String>,
}

#[derive(Debug, Deserialize)]
struct ProductSettingsYaml {
    product_install_full_path: Option<String>,
}

/// Parse colon-delimited lockfile content: `ProcessName:PID:Port:Password:Protocol`.
pub fn parse_lockfile_content(raw: &str) -> Result<LcuCredentials, String> {
    let trimmed = raw.trim();
    let parts: Vec<&str> = trimmed.split(':').collect();
    if parts.len() != 5 {
        return Err(format!(
            "Invalid lockfile format: expected 5 colon-separated fields, got {}",
            parts.len()
        ));
    }

    let pid = parts[1]
        .parse::<u32>()
        .map_err(|e| format!("Invalid PID in lockfile: {e}"))?;
    let port = parts[2]
        .parse::<u16>()
        .map_err(|e| format!("Invalid port in lockfile: {e}"))?;

    if parts[3].is_empty() {
        return Err("Empty password in lockfile".to_string());
    }

    Ok(LcuCredentials {
        process_name: parts[0].to_string(),
        pid,
        port,
        password: parts[3].to_string(),
        protocol: parts[4].to_string(),
    })
}

pub fn parse_product_settings_yaml(raw: &str) -> Option<PathBuf> {
    let parsed: ProductSettingsYaml = serde_yaml::from_str(raw).ok()?;
    let install_path = parsed.product_install_full_path?;
    let trimmed = install_path.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some(PathBuf::from(trimmed).join("lockfile"))
}

pub fn parse_riot_client_installs_json(raw: &str) -> Vec<PathBuf> {
    let Ok(parsed) = serde_json::from_str::<RiotClientInstalls>(raw) else {
        return Vec::new();
    };
    let mut results = Vec::new();
    for client_exe in parsed.associated_client.keys() {
        let p = Path::new(client_exe);
        if p.file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|n| n.eq_ignore_ascii_case("LeagueClient.exe") || n.contains("League"))
        {
            if let Some(dir) = p.parent() {
                results.push(dir.join("lockfile"));
            }
        }
    }
    results
}

/// Normalize a user-provided League directory or lockfile path into a `lockfile` path.
pub fn normalize_lockfile_path(user_path: &str) -> Option<PathBuf> {
    let trimmed = user_path.trim().trim_matches(|c| c == '"' || c == '\'').trim();
    if trimmed.is_empty() {
        return None;
    }
    let p = PathBuf::from(trimmed);
    if p.file_name()
        .and_then(|n| n.to_str())
        .is_some_and(|n| n.eq_ignore_ascii_case("lockfile"))
    {
        Some(p)
    } else {
        Some(p.join("lockfile"))
    }
}

/// Build prioritized candidate lockfile paths strictly via disk metadata & common install locations.
pub fn candidate_lockfile_paths(user_league_path: Option<&str>) -> Vec<PathBuf> {
    let mut candidates = Vec::new();

    if let Some(custom) = user_league_path.and_then(normalize_lockfile_path) {
        candidates.push(custom);
    }

    if let Ok(program_data) = std::env::var("PROGRAMDATA") {
        let base = PathBuf::from(program_data).join("Riot Games");

        let product_yaml = base
            .join("Metadata")
            .join("league_of_legends.live")
            .join("league_of_legends.live.product_settings.yaml");
        if let Ok(raw) = fs::read_to_string(&product_yaml) {
            if let Some(lockfile_path) = parse_product_settings_yaml(&raw) {
                candidates.push(lockfile_path);
            }
        }

        let installs_json = base.join("RiotClientInstalls.json");
        if let Ok(raw) = fs::read_to_string(&installs_json) {
            candidates.extend(parse_riot_client_installs_json(&raw));
        }
    }

    #[cfg(target_os = "windows")]
    {
        candidates.push(PathBuf::from(r"C:\Riot Games\League of Legends\lockfile"));
        candidates.push(PathBuf::from(r"D:\Riot Games\League of Legends\lockfile"));
        candidates.push(PathBuf::from(r"E:\Riot Games\League of Legends\lockfile"));
    }

    #[cfg(target_os = "macos")]
    {
        candidates.push(PathBuf::from(
            "/Applications/League of Legends.app/Contents/LoL/lockfile",
        ));
    }

    let mut deduped = Vec::new();
    for path in candidates {
        if !deduped.contains(&path) {
            deduped.push(path);
        }
    }
    deduped
}

pub fn read_active_lockfile(user_league_path: Option<&str>) -> Option<(PathBuf, LcuCredentials)> {
    for candidate in candidate_lockfile_paths(user_league_path) {
        if let Ok(raw) = fs::read_to_string(&candidate) {
            if let Ok(creds) = parse_lockfile_content(&raw) {
                return Some((candidate, creds));
            }
        }
    }
    None
}

/// Spawn a background task watching disk lockfile changes via `notify` (v9) with a 3-second fallback poll.
pub fn spawn_lockfile_watcher(
    mut user_path_rx: watch::Receiver<Option<String>>,
    creds_tx: watch::Sender<Option<LcuCredentials>>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        let (fs_tx, mut fs_rx) = mpsc::channel::<()>(16);

        let mut watcher = RecommendedWatcher::new(
            move |res: notify::Result<Event>| {
                if let Ok(event) = res {
                    let touches_lockfile = event.paths.iter().any(|p| {
                        p.file_name()
                            .and_then(|n| n.to_str())
                            .is_some_and(|n| n.eq_ignore_ascii_case("lockfile"))
                    });
                    if touches_lockfile || event.paths.is_empty() {
                        let _ = fs_tx.try_send(());
                    }
                }
            },
            NotifyConfig::default(),
        )
        .ok();

        let mut watched_dirs: Vec<PathBuf> = Vec::new();
        let sync_watches =
            |watcher: &mut Option<RecommendedWatcher>,
             watched: &mut Vec<PathBuf>,
             user_path: Option<&str>| {
                let Some(w) = watcher.as_mut() else {
                    return;
                };
                let desired: Vec<PathBuf> = candidate_lockfile_paths(user_path)
                    .into_iter()
                    .filter_map(|p| p.parent().map(|d| d.to_path_buf()))
                    .filter(|d| d.exists())
                    .collect();
                for old in watched.iter() {
                    if !desired.contains(old) {
                        let _ = w.unwatch(old);
                    }
                }
                for dir in &desired {
                    if !watched.contains(dir) {
                        let _ = w.watch(dir, RecursiveMode::NonRecursive);
                    }
                }
                *watched = desired;
            };

        let mut current_user_path = user_path_rx.borrow().clone();
        sync_watches(&mut watcher, &mut watched_dirs, current_user_path.as_deref());

        let mut last_creds: Option<LcuCredentials> = None;
        let mut poll_interval = tokio::time::interval(Duration::from_secs(3));

        loop {
            sync_watches(&mut watcher, &mut watched_dirs, current_user_path.as_deref());
            let new_creds = read_active_lockfile(current_user_path.as_deref()).map(|(_, c)| c);
            if new_creds != last_creds {
                last_creds = new_creds.clone();
                let _ = creds_tx.send(new_creds);
            }

            tokio::select! {
                _ = poll_interval.tick() => {}
                Some(()) = fs_rx.recv() => {
                    // Short debounce for atomic writes by LeagueClient
                    tokio::time::sleep(Duration::from_millis(120)).await;
                }
                Ok(()) = user_path_rx.changed() => {
                    current_user_path = user_path_rx.borrow().clone();
                    sync_watches(&mut watcher, &mut watched_dirs, current_user_path.as_deref());
                }
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_valid_lockfile() {
        let raw = "LeagueClient:12345:54321:super_secret_pw:https";
        let creds = parse_lockfile_content(raw).expect("valid lockfile");
        assert_eq!(creds.process_name, "LeagueClient");
        assert_eq!(creds.pid, 12345);
        assert_eq!(creds.port, 54321);
        assert_eq!(creds.password, "super_secret_pw");
        assert_eq!(creds.protocol, "https");
    }

    #[test]
    fn rejects_malformed_lockfile() {
        assert!(parse_lockfile_content("LeagueClient:123").is_err());
        assert!(parse_lockfile_content("LeagueClient:abc:54321:pw:https").is_err());
        assert!(parse_lockfile_content("LeagueClient:123:54321::https").is_err());
    }

    #[test]
    fn parses_product_settings_yaml() {
        let yaml = r#"
product_install_full_path: "D:/Games/Riot Games/League of Legends"
"#;
        let path = parse_product_settings_yaml(yaml).expect("should parse yaml");
        assert_eq!(
            path,
            PathBuf::from("D:/Games/Riot Games/League of Legends").join("lockfile")
        );
    }

    #[test]
    fn parses_riot_client_installs() {
        let json = r#"{
            "associated_client": {
                "C:\\Riot Games\\League of Legends\\LeagueClient.exe": "1234"
            }
        }"#;
        let paths = parse_riot_client_installs_json(json);
        assert_eq!(paths.len(), 1);
    }
}
