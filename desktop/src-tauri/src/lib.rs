pub mod config;
pub mod domain;
pub mod lan;
pub mod lcu;
pub mod mock;

use crate::config::{
    load_or_create_identity, save_identity, AppIdentity, AppPaths, PairedDeviceView,
};
use crate::domain::state::{spawn_lcu_bridge, AppBridge};
use crate::lan::auth::{ActivePairingSession, AuthManager};
use crate::lan::mdns::MdnsBroadcaster;
use crate::lan::server::{start_lan_server, LanServerState};
use crate::lan::tls::{load_or_create_tls_identity, primary_lan_ipv4, LanTlsIdentity};
use crate::lcu::lockfile::{spawn_lockfile_watcher, LcuCredentials};
use axum_server::Handle as AxumHandle;
use serde::Serialize;
use std::sync::{Arc, Mutex};
use tauri::image::Image;
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, Runtime, State, WindowEvent};
use tauri_plugin_autostart::ManagerExt as AutostartExt;
use tokio::sync::{watch, Mutex as AsyncMutex};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum TrayColor {
    Gray,
    Green,
    Blue,
}

struct RuntimeHandles {
    server_handle: Option<AxumHandle>,
    server_task: Option<tokio::task::JoinHandle<()>>,
    mdns: Option<MdnsBroadcaster>,
}

struct DesktopAppState {
    paths: AppPaths,
    identity: Arc<AsyncMutex<AppIdentity>>,
    tls: LanTlsIdentity,
    bridge: Arc<AppBridge>,
    auth: Arc<AuthManager>,
    user_path_tx: watch::Sender<Option<String>>,
    runtime: Arc<AsyncMutex<RuntimeHandles>>,
    tray_icon: Mutex<Option<TrayIcon>>,
    autostart_item: Mutex<Option<CheckMenuItem<tauri::Wry>>>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct DashboardStateDto {
    server_id: String,
    server_name: String,
    lan_ip: String,
    lan_port: u16,
    cert_fingerprint: String,
    cert_fingerprint_short: String,
    lcu_connected: bool,
    gameflow_phase: String,
    mdns_active: bool,
    mdns_status: String,
    league_path: Option<String>,
    mock_mode: bool,
    autostart_enabled: bool,
    connected_phones_count: usize,
    paired_devices: Vec<PairedDeviceView>,
}

fn make_tray_rgba_icon(color: TrayColor) -> Image<'static> {
    let base = tauri::include_image!("icons/32x32.png");
    let size = 32usize;
    let mut rgba = if base.width() == 32 && base.height() == 32 {
        base.rgba().to_vec()
    } else {
        vec![0u8; size * size * 4]
    };

    let (r, g, b) = match color {
        TrayColor::Gray => (123u8, 135u8, 148u8),
        TrayColor::Green => (34u8, 197u8, 94u8),
        TrayColor::Blue => (59u8, 130u8, 246u8),
    };

    // Draw a crisp status badge in the bottom-right corner over the Lux portrait icon
    let cx = 25.0f32;
    let cy = 25.0f32;
    let outer = 6.2f32;
    let inner = 4.4f32;

    for y in 0..size {
        for x in 0..size {
            let d = ((x as f32 - cx).powi(2) + (y as f32 - cy).powi(2)).sqrt();
            let idx = (y * size + x) * 4;
            if d <= outer {
                if d >= inner {
                    rgba[idx] = 11;
                    rgba[idx + 1] = 17;
                    rgba[idx + 2] = 32;
                    rgba[idx + 3] = 255;
                } else {
                    rgba[idx] = r;
                    rgba[idx + 1] = g;
                    rgba[idx + 2] = b;
                    rgba[idx + 3] = 255;
                }
            }
        }
    }
    Image::new_owned(rgba, size as u32, size as u32)
}

async fn build_dashboard_dto<R: Runtime>(
    app: &AppHandle<R>,
    state: &DesktopAppState,
) -> DashboardStateDto {
    let id = state.identity.lock().await.clone();
    let snap = state.bridge.snapshot().await;
    let paired_devices = state.auth.list_devices().await;
    let connected_phones_count = paired_devices.iter().filter(|d| d.is_connected).count();
    let (mdns_active, mdns_status) = {
        let rt = state.runtime.lock().await;
        match &rt.mdns {
            Some(m) => (m.active, m.status_message.clone()),
            None => (false, "mDNS not started".to_string()),
        }
    };
    let autostart_enabled = app.autolaunch().is_enabled().unwrap_or(false);
    let fp_short = state
        .tls
        .fingerprint_sha256
        .chars()
        .take(12)
        .collect::<String>();

    DashboardStateDto {
        server_id: id.server_id,
        server_name: id.server_name,
        lan_ip: primary_lan_ipv4(),
        lan_port: id.lan_port,
        cert_fingerprint: state.tls.fingerprint_sha256.clone(),
        cert_fingerprint_short: fp_short,
        lcu_connected: snap.lcu_connected,
        gameflow_phase: snap.gameflow_phase,
        mdns_active,
        mdns_status,
        league_path: id.league_path,
        mock_mode: state.bridge.is_mock_mode(),
        autostart_enabled,
        connected_phones_count,
        paired_devices,
    }
}

fn schedule_ui_and_tray_refresh(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let Some(state) = app.try_state::<Arc<DesktopAppState>>() else {
            return;
        };
        let dto = build_dashboard_dto(&app, state.inner()).await;
        let color = if dto.connected_phones_count > 0 {
            TrayColor::Blue
        } else if dto.lcu_connected {
            TrayColor::Green
        } else {
            TrayColor::Gray
        };

        if let Ok(guard) = state.tray_icon.lock() {
            if let Some(tray) = guard.as_ref() {
                let _ = tray.set_icon(Some(make_tray_rgba_icon(color)));
                let tooltip = if dto.connected_phones_count > 0 {
                    format!(
                        "LoL LAN Компаньон — Телефон подключён ({})",
                        dto.gameflow_phase
                    )
                } else if dto.lcu_connected {
                    format!(
                        "LoL LAN Компаньон — Клиент League подключён ({})",
                        dto.gameflow_phase
                    )
                } else {
                    "LoL LAN Компаньон — Ожидание клиента League".to_string()
                };
                let _ = tray.set_tooltip(Some(tooltip));
            }
        }

        let _ = app.emit("desktop-state-updated", &dto);
    });
}

fn show_main_window<R: Runtime>(app: &AppHandle<R>) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

async fn restart_lan_services(
    app: AppHandle,
    state: Arc<DesktopAppState>,
) -> Result<(), String> {
    let identity = state.identity.lock().await.clone();
    let on_change_app = app.clone();
    let on_connections_changed: Arc<dyn Fn() + Send + Sync> = Arc::new(move || {
        schedule_ui_and_tray_refresh(on_change_app.clone());
    });

    let server_state = LanServerState {
        server_id: identity.server_id.clone(),
        server_name: identity.server_name.clone(),
        bridge: state.bridge.clone(),
        auth: state.auth.clone(),
        on_connections_changed,
    };

    {
        let mut rt = state.runtime.lock().await;
        if let Some(old_handle) = rt.server_handle.take() {
            old_handle.shutdown();
        }
        if let Some(old_task) = rt.server_task.take() {
            let _ = old_task.await;
        }
        if let Some(mut old_mdns) = rt.mdns.take() {
            old_mdns.stop();
        }

        let (handle, task) = start_lan_server(identity.lan_port, &state.tls, server_state).await?;
        let mdns = MdnsBroadcaster::start(
            &identity.server_id,
            &identity.server_name,
            identity.lan_port,
        );
        rt.server_handle = Some(handle);
        rt.server_task = Some(task);
        rt.mdns = Some(mdns);
    }

    schedule_ui_and_tray_refresh(app);
    Ok(())
}

#[tauri::command]
async fn get_dashboard_state(
    app: AppHandle,
    state: State<'_, Arc<DesktopAppState>>,
) -> Result<DashboardStateDto, String> {
    Ok(build_dashboard_dto(&app, state.inner()).await)
}

#[tauri::command]
async fn generate_pairing_qr(
    state: State<'_, Arc<DesktopAppState>>,
) -> Result<ActivePairingSession, String> {
    let id = state.identity.lock().await.clone();
    let ip = primary_lan_ipv4();
    let session = state
        .auth
        .start_pairing(
            &id.server_id,
            &ip,
            id.lan_port,
            &state.tls.fingerprint_sha256,
        )
        .await;
    Ok(session)
}

#[tauri::command]
async fn revoke_device(
    app: AppHandle,
    state: State<'_, Arc<DesktopAppState>>,
    device_id: String,
) -> Result<bool, String> {
    let removed = state.auth.revoke_device(&device_id).await?;
    schedule_ui_and_tray_refresh(app);
    Ok(removed)
}

#[tauri::command]
async fn update_settings(
    app: AppHandle,
    state: State<'_, Arc<DesktopAppState>>,
    league_path: Option<String>,
    lan_port: u16,
) -> Result<DashboardStateDto, String> {
    if lan_port < 1024 {
        return Err("Порт LAN должен быть от 1024 до 65535".to_string());
    }

    let cleaned_path = league_path.and_then(|p| {
        let t = p.trim().to_string();
        if t.is_empty() {
            None
        } else {
            Some(t)
        }
    });

    let (prev_port, prev_path, port_changed) = {
        let mut id = state.identity.lock().await;
        let prev_port = id.lan_port;
        let prev_path = id.league_path.clone();
        let changed = id.lan_port != lan_port;
        id.league_path = cleaned_path.clone();
        id.lan_port = lan_port;
        (prev_port, prev_path, changed)
    };

    if port_changed {
        if let Err(err) = restart_lan_services(app.clone(), state.inner().clone()).await {
            {
                let mut id = state.identity.lock().await;
                id.lan_port = prev_port;
                id.league_path = prev_path;
            }
            let _ = restart_lan_services(app.clone(), state.inner().clone()).await;
            return Err(err);
        }
    }

    {
        let id = state.identity.lock().await;
        save_identity(&state.paths, &id)?;
    }

    let _ = state.user_path_tx.send(cleaned_path);

    if !port_changed {
        schedule_ui_and_tray_refresh(app.clone());
    }

    Ok(build_dashboard_dto(&app, state.inner()).await)
}

#[tauri::command]
async fn set_autostart(
    app: AppHandle,
    state: State<'_, Arc<DesktopAppState>>,
    enabled: bool,
) -> Result<bool, String> {
    if enabled {
        app.autolaunch()
            .enable()
            .map_err(|e| format!("Failed to enable autostart: {e}"))?;
    } else {
        app.autolaunch()
            .disable()
            .map_err(|e| format!("Failed to disable autostart: {e}"))?;
    }
    let current = app.autolaunch().is_enabled().unwrap_or(enabled);
    if let Ok(guard) = state.autostart_item.lock() {
        if let Some(item) = guard.as_ref() {
            let _ = item.set_checked(current);
        }
    }
    schedule_ui_and_tray_refresh(app);
    Ok(current)
}

#[tauri::command]
async fn mock_set_phase(
    app: AppHandle,
    state: State<'_, Arc<DesktopAppState>>,
    phase: String,
) -> Result<DashboardStateDto, String> {
    state.bridge.mock_advance_phase(&phase).await?;
    let dto = build_dashboard_dto(&app, state.inner()).await;
    schedule_ui_and_tray_refresh(app);
    Ok(dto)
}

#[allow(deprecated)]
pub fn run() {
    let _ = rustls::crypto::ring::default_provider().install_default();

    let mock_mode = std::env::args().any(|a| a == "--mock-lcu")
        || std::env::var("LOL_MOCK_LCU").is_ok_and(|v| v == "1" || v.eq_ignore_ascii_case("true"));

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            show_main_window(app);
        }))
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            None,
        ))
        .plugin(tauri_plugin_store::Builder::default().build())
        .plugin(tauri_plugin_dialog::init())
        .plugin(
            tauri_plugin_log::Builder::default()
                .level(log::LevelFilter::Info)
                .build(),
        )
        .setup(move |app| {
            let data_dir = app
                .path()
                .app_data_dir()
                .map_err(|e| format!("Failed to resolve app data dir: {e}"))?;
            let paths = AppPaths::from_data_dir(data_dir)?;
            let identity = load_or_create_identity(&paths)?;
            let tls = load_or_create_tls_identity(&paths)?;
            let auth = AuthManager::new(paths.clone())?;
            let bridge = AppBridge::new(mock_mode);

            let (user_path_tx, user_path_rx) = watch::channel(identity.league_path.clone());
            let (creds_tx, creds_rx) = watch::channel::<Option<LcuCredentials>>(None);

            let desktop_state = Arc::new(DesktopAppState {
                paths,
                identity: Arc::new(AsyncMutex::new(identity.clone())),
                tls,
                bridge: bridge.clone(),
                auth,
                user_path_tx,
                runtime: Arc::new(AsyncMutex::new(RuntimeHandles {
                    server_handle: None,
                    server_task: None,
                    mdns: None,
                })),
                tray_icon: Mutex::new(None),
                autostart_item: Mutex::new(None),
            });

            // Build system tray
            let open_item = MenuItem::with_id(app, "open", "Открыть окно", true, None::<&str>)?;
            let qr_item =
                MenuItem::with_id(app, "show_qr", "Показать QR-код", true, None::<&str>)?;
            let autostart_enabled = app.autolaunch().is_enabled().unwrap_or(false);
            let autostart_item = CheckMenuItem::with_id(
                app,
                "autostart",
                "Запускать с Windows",
                true,
                autostart_enabled,
                None::<&str>,
            )?;
            let quit_item = MenuItem::with_id(app, "quit", "Выход", true, None::<&str>)?;
            let sep1 = PredefinedMenuItem::separator(app)?;
            let sep2 = PredefinedMenuItem::separator(app)?;

            let tray_menu = Menu::with_items(
                app,
                &[
                    &open_item,
                    &qr_item,
                    &sep1,
                    &autostart_item,
                    &sep2,
                    &quit_item,
                ],
            )?;

            if let Ok(mut guard) = desktop_state.autostart_item.lock() {
                *guard = Some(autostart_item.clone());
            }

            let tray = TrayIconBuilder::with_id("main-tray")
                .icon(make_tray_rgba_icon(if mock_mode {
                    TrayColor::Green
                } else {
                    TrayColor::Gray
                }))
                .tooltip("LoL LAN Компаньон — Запуск...")
                .menu(&tray_menu)
                .show_menu_on_left_click(false)
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_main_window(tray.app_handle());
                    }
                })
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open" => show_main_window(app),
                    "show_qr" => {
                        show_main_window(app);
                        let _ = app.emit("open-qr-pairing", ());
                    }
                    "autostart" => {
                        let currently = app.autolaunch().is_enabled().unwrap_or(false);
                        if currently {
                            let _ = app.autolaunch().disable();
                        } else {
                            let _ = app.autolaunch().enable();
                        }
                        let now_enabled = app.autolaunch().is_enabled().unwrap_or(!currently);
                        if let Some(st) = app.try_state::<Arc<DesktopAppState>>() {
                            if let Ok(guard) = st.autostart_item.lock() {
                                if let Some(item) = guard.as_ref() {
                                    let _ = item.set_checked(now_enabled);
                                }
                            }
                        }
                        schedule_ui_and_tray_refresh(app.clone());
                    }
                    "quit" => {
                        if let Some(st) = app.try_state::<Arc<DesktopAppState>>() {
                            let st_clone = st.inner().clone();
                            tauri::async_runtime::block_on(async move {
                                let mut rt = st_clone.runtime.lock().await;
                                if let Some(h) = rt.server_handle.take() {
                                    h.shutdown();
                                }
                                if let Some(mut m) = rt.mdns.take() {
                                    m.stop();
                                }
                            });
                        }
                        app.exit(0);
                    }
                    _ => {}
                })
                .build(app)?;

            if let Ok(mut guard) = desktop_state.tray_icon.lock() {
                *guard = Some(tray);
            }

            app.manage(desktop_state.clone());

            // Spawn lockfile watcher + LCU bridge + LAN server on Tauri's Tokio runtime
            let app_handle = app.handle().clone();
            let state_for_boot = desktop_state.clone();
            tauri::async_runtime::spawn(async move {
                if !state_for_boot.bridge.is_mock_mode() {
                    let _watcher = spawn_lockfile_watcher(user_path_rx, creds_tx);
                }

                let refresh_app = app_handle.clone();
                let on_lcu_change: Arc<dyn Fn() + Send + Sync> = Arc::new(move || {
                    schedule_ui_and_tray_refresh(refresh_app.clone());
                });
                let _bridge_task = spawn_lcu_bridge(bridge, creds_rx, on_lcu_change);

                if let Err(e) = restart_lan_services(app_handle.clone(), state_for_boot).await {
                    log::error!("Failed to start LAN server: {e}");
                }
            });

            Ok(())
        })
        .on_window_event(|window, event| match event {
            WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                let _ = window.hide();
            }
            WindowEvent::Resized(_) => {
                if window.is_minimized().unwrap_or(false) {
                    let _ = window.hide();
                }
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            get_dashboard_state,
            generate_pairing_qr,
            revoke_device,
            update_settings,
            set_autostart,
            mock_set_phase,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
