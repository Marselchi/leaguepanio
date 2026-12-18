use crate::domain::state::{now_epoch_ms, ActionError, AppBridge, ApplyRunePageInput, ServerEvent};
use crate::lan::auth::{AuthManager, PairAttemptError};
use crate::lan::tls::{build_axum_rustls_config, LanTlsIdentity};
use axum::extract::rejection::JsonRejection;
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{ConnectInfo, FromRequest, Request, State};
use axum::http::{header, StatusCode};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use axum_server::Handle;
use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tower_http::limit::RequestBodyLimitLayer;
use tower_http::trace::TraceLayer;

#[derive(Clone)]
pub struct LanServerState {
    pub server_id: String,
    pub server_name: String,
    pub bridge: Arc<AppBridge>,
    pub auth: Arc<AuthManager>,
    pub on_connections_changed: Arc<dyn Fn() + Send + Sync>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct OkResponse {
    ok: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ApplyRunesResponse {
    ok: bool,
    page_id: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ErrorResponse {
    ok: bool,
    code: String,
    message: String,
}

fn error_response(status: StatusCode, code: &str, message: impl Into<String>) -> Response {
    (
        status,
        Json(ErrorResponse {
            ok: false,
            code: code.to_string(),
            message: message.into(),
        }),
    )
        .into_response()
}

fn action_error_response(err: ActionError) -> Response {
    let status = StatusCode::from_u16(err.status).unwrap_or(StatusCode::INTERNAL_SERVER_ERROR);
    error_response(status, err.code, err.message)
}

async fn require_bearer_auth(
    State(state): State<LanServerState>,
    mut req: Request,
    next: Next,
) -> Response {
    let Some(auth_header) = req
        .headers()
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
    else {
        return error_response(
            StatusCode::UNAUTHORIZED,
            "UNAUTHORIZED",
            "Missing Authorization Bearer token",
        );
    };

    let Some(token) = auth_header.strip_prefix("Bearer ") else {
        return error_response(
            StatusCode::UNAUTHORIZED,
            "UNAUTHORIZED",
            "Authorization header must use Bearer scheme",
        );
    };

    let Some(device_id) = state.auth.authenticate_bearer(token.trim()).await else {
        return error_response(
            StatusCode::UNAUTHORIZED,
            "UNAUTHORIZED",
            "Invalid or revoked authentication token",
        );
    };

    req.extensions_mut().insert(device_id);
    next.run(req).await
}

struct ApiJson<T>(T);

impl<S, T> FromRequest<S> for ApiJson<T>
where
    Json<T>: FromRequest<S, Rejection = JsonRejection>,
    S: Send + Sync,
{
    type Rejection = Response;

    async fn from_request(req: Request, state: &S) -> Result<Self, Self::Rejection> {
        match Json::<T>::from_request(req, state).await {
            Ok(Json(value)) => Ok(Self(value)),
            Err(rej) => Err(error_response(
                StatusCode::BAD_REQUEST,
                "INVALID_REQUEST",
                rej.body_text(),
            )),
        }
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PairRequest {
    pairing_code: String,
    #[serde(default)]
    device_name: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct PairResponse {
    device_id: String,
    auth_token: String,
    server_name: String,
    server_id: String,
}

async fn handle_pair(
    State(state): State<LanServerState>,
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    ApiJson(body): ApiJson<PairRequest>,
) -> Response {
    match state
        .auth
        .complete_pairing(addr.ip(), &body.pairing_code, &body.device_name)
        .await
    {
        Ok((record, auth_token)) => {
            (state.on_connections_changed)();
            (
                StatusCode::OK,
                Json(PairResponse {
                    device_id: record.device_id,
                    auth_token,
                    server_name: state.server_name.clone(),
                    server_id: state.server_id.clone(),
                }),
            )
                .into_response()
        }
        Err(PairAttemptError::RateLimited) => error_response(
            StatusCode::TOO_MANY_REQUESTS,
            "RATE_LIMITED",
            "Too many pairing attempts; wait 60 seconds and try again",
        ),
        Err(PairAttemptError::InvalidOrExpired) => error_response(
            StatusCode::UNAUTHORIZED,
            "PAIRING_INVALID",
            "Pairing code is invalid, expired, or already used",
        ),
        Err(PairAttemptError::Storage(msg)) => error_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            "INTERNAL_ERROR",
            msg,
        ),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct HealthResponse {
    server_id: String,
    server_name: String,
    lcu_connected: bool,
    gameflow_phase: String,
    server_time_ms: i64,
}

async fn handle_health(State(state): State<LanServerState>) -> impl IntoResponse {
    let snap = state.bridge.snapshot().await;
    Json(HealthResponse {
        server_id: state.server_id.clone(),
        server_name: state.server_name.clone(),
        lcu_connected: snap.lcu_connected,
        gameflow_phase: snap.gameflow_phase,
        server_time_ms: now_epoch_ms(),
    })
}

async fn handle_perks_metadata(State(state): State<LanServerState>) -> impl IntoResponse {
    Json(state.bridge.perks_metadata().await)
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ReadyCheckReq {
    decision: String,
}

async fn handle_ready_check(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<ReadyCheckReq>,
) -> Response {
    match state.bridge.action_ready_check(&body.decision).await {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct HoverReq {
    champion_id: i64,
}

async fn handle_hover(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<HoverReq>,
) -> Response {
    match state.bridge.action_hover(body.champion_id).await {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct LockReq {
    champion_id: i64,
    action_type: String,
}

async fn handle_lock(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<LockReq>,
) -> Response {
    match state
        .bridge
        .action_lock(body.champion_id, &body.action_type)
        .await
    {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SpellsReq {
    spell1_id: i64,
    spell2_id: i64,
}

async fn handle_spells(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<SpellsReq>,
) -> Response {
    match state
        .bridge
        .action_spells(body.spell1_id, body.spell2_id)
        .await
    {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SwapReq {
    kind: String,
    id: i64,
    decision: String,
}

async fn handle_swap(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<SwapReq>,
) -> Response {
    match state
        .bridge
        .action_swap(&body.kind, body.id, &body.decision)
        .await
    {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct BenchSwapReq {
    champion_id: i64,
}

async fn handle_bench_swap(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<BenchSwapReq>,
) -> Response {
    match state.bridge.action_bench_swap(body.champion_id).await {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

async fn handle_reroll(State(state): State<LanServerState>) -> Response {
    match state.bridge.action_reroll().await {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SelectRunePageReq {
    page_id: i64,
}

async fn handle_select_rune_page(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<SelectRunePageReq>,
) -> Response {
    match state.bridge.action_select_rune_page(body.page_id).await {
        Ok(()) => (StatusCode::OK, Json(OkResponse { ok: true })).into_response(),
        Err(err) => action_error_response(err),
    }
}

async fn handle_apply_rune_page(
    State(state): State<LanServerState>,
    ApiJson(body): ApiJson<ApplyRunePageInput>,
) -> Response {
    match state.bridge.action_apply_rune_page(body).await {
        Ok(page_id) => (
            StatusCode::OK,
            Json(ApplyRunesResponse { ok: true, page_id }),
        )
            .into_response(),
        Err(err) => action_error_response(err),
    }
}

async fn handle_ws_upgrade(
    State(state): State<LanServerState>,
    axum::Extension(device_id): axum::Extension<String>,
    ws: WebSocketUpgrade,
) -> Response {
    ws.on_upgrade(move |socket| serve_ws_client(socket, state, device_id))
}

async fn serve_ws_client(mut socket: WebSocket, state: LanServerState, device_id: String) {
    let Some(mut revoker_rx) = state.auth.register_ws_connection(&device_id).await else {
        let _ = socket.send(Message::Close(None)).await;
        return;
    };
    (state.on_connections_changed)();

    let (mut sink, mut stream) = socket.split();

    // Subscribe BEFORE reading initial snapshot so no broadcast events are missed
    let mut events_rx = state.bridge.events_tx.subscribe();

    // Send initial STATE_SNAPSHOT immediately on connect
    let snap = state.bridge.snapshot().await;
    if let Ok(payload) = serde_json::to_value(snap) {
        let initial = ServerEvent {
            event_type: "STATE_SNAPSHOT".to_string(),
            server_time_ms: now_epoch_ms(),
            payload,
        };
        if let Ok(txt) = serde_json::to_string(&initial) {
            if sink.send(Message::Text(txt.into())).await.is_err() {
                drop(revoker_rx);
                state.auth.cleanup_closed_ws().await;
                (state.on_connections_changed)();
                return;
            }
        }
    }

    let mut heartbeat_tick = tokio::time::interval(Duration::from_secs(5));
    heartbeat_tick.tick().await;
    let mut last_ping_sent = Instant::now() - Duration::from_secs(10);
    let mut awaiting_pong_since: Option<Instant> = None;

    loop {
        tokio::select! {
            res = revoker_rx.changed() => {
                if res.is_err() || *revoker_rx.borrow() {
                    let _ = sink.send(Message::Close(None)).await;
                    break;
                }
            }
            ev_res = events_rx.recv() => {
                match ev_res {
                    Ok(ev) => {
                        if let Ok(txt) = serde_json::to_string(&ev) {
                            if sink.send(Message::Text(txt.into())).await.is_err() {
                                break;
                            }
                        }
                    }
                    Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => {
                        let snap = state.bridge.snapshot().await;
                        if let Ok(payload) = serde_json::to_value(snap) {
                            let resync = ServerEvent {
                                event_type: "STATE_SNAPSHOT".to_string(),
                                server_time_ms: now_epoch_ms(),
                                payload,
                            };
                            if let Ok(txt) = serde_json::to_string(&resync) {
                                if sink.send(Message::Text(txt.into())).await.is_err() {
                                    break;
                                }
                            }
                        }
                    }
                    Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
                }
            }
            _ = heartbeat_tick.tick() => {
                if let Some(sent_at) = awaiting_pong_since {
                    if sent_at.elapsed() >= Duration::from_secs(15) {
                        let _ = sink.send(Message::Close(None)).await;
                        break;
                    }
                }
                if last_ping_sent.elapsed() >= Duration::from_secs(10) {
                    let ping_evt = ServerEvent {
                        event_type: "PING".to_string(),
                        server_time_ms: now_epoch_ms(),
                        payload: Value::Null,
                    };
                    if let Ok(txt) = serde_json::to_string(&ping_evt) {
                        if sink.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                        last_ping_sent = Instant::now();
                        if awaiting_pong_since.is_none() {
                            awaiting_pong_since = Some(last_ping_sent);
                        }
                    }
                }
            }
            msg_opt = stream.next() => {
                match msg_opt {
                    Some(Ok(Message::Text(text))) => {
                        if let Ok(val) = serde_json::from_str::<Value>(&text) {
                            match val.get("type").and_then(|v| v.as_str()) {
                                Some("PONG") => {
                                    awaiting_pong_since = None;
                                }
                                Some("PING") => {
                                    awaiting_pong_since = None;
                                    let pong = ServerEvent {
                                        event_type: "PONG".to_string(),
                                        server_time_ms: now_epoch_ms(),
                                        payload: Value::Null,
                                    };
                                    if let Ok(txt) = serde_json::to_string(&pong) {
                                        if sink.send(Message::Text(txt.into())).await.is_err() {
                                            break;
                                        }
                                    }
                                }
                                _ => {}
                            }
                        }
                    }
                    Some(Ok(Message::Pong(_))) => {
                        awaiting_pong_since = None;
                    }
                    Some(Ok(Message::Ping(p))) => {
                        awaiting_pong_since = None;
                        if sink.send(Message::Pong(p)).await.is_err() {
                            break;
                        }
                    }
                    Some(Ok(Message::Close(_))) | None | Some(Err(_)) => break,
                    _ => {}
                }
            }
        }
    }

    drop(revoker_rx);
    state.auth.cleanup_closed_ws().await;
    (state.on_connections_changed)();
}

pub fn build_router(state: LanServerState) -> Router {
    let protected = Router::new()
        .route("/api/v1/health", get(handle_health))
        .route("/api/v1/metadata/perks", get(handle_perks_metadata))
        .route("/api/v1/actions/ready-check", post(handle_ready_check))
        .route("/api/v1/actions/champ-select/hover", post(handle_hover))
        .route("/api/v1/actions/champ-select/lock", post(handle_lock))
        .route("/api/v1/actions/champ-select/spells", post(handle_spells))
        .route("/api/v1/actions/champ-select/swap", post(handle_swap))
        .route(
            "/api/v1/actions/champ-select/bench-swap",
            post(handle_bench_swap),
        )
        .route("/api/v1/actions/champ-select/reroll", post(handle_reroll))
        .route("/api/v1/actions/runes/select", put(handle_select_rune_page))
        .route("/api/v1/actions/runes/apply", post(handle_apply_rune_page))
        .route("/api/v1/ws", get(handle_ws_upgrade))
        .layer(middleware::from_fn_with_state(
            state.clone(),
            require_bearer_auth,
        ));

    Router::new()
        .route("/api/v1/pair", post(handle_pair))
        .merge(protected)
        .layer(RequestBodyLimitLayer::new(1024 * 64))
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}

pub async fn start_lan_server(
    port: u16,
    tls: &LanTlsIdentity,
    state: LanServerState,
) -> Result<(Handle, tokio::task::JoinHandle<()>), String> {
    let rustls_config = build_axum_rustls_config(tls).await?;
    let router = build_router(state);
    let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), port);
    let listener = std::net::TcpListener::bind(addr)
        .map_err(|e| format!("Failed to bind LAN port {port}: {e}"))?;
    listener
        .set_nonblocking(true)
        .map_err(|e| format!("Failed to configure non-blocking listener: {e}"))?;

    let handle = Handle::new();
    let server_handle = handle.clone();

    let join = tokio::spawn(async move {
        if let Err(e) = axum_server::from_tcp_rustls(listener, rustls_config)
            .handle(server_handle)
            .serve(router.into_make_service_with_connect_info::<SocketAddr>())
            .await
        {
            log::error!("LAN HTTPS/WSS server exited with error: {e}");
        }
    });

    Ok((handle, join))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::AppPaths;
    use axum::body::Body;
    use axum::http::Request as HttpRequest;
    use std::fs;
    use tower::ServiceExt;
    use uuid::Uuid;

    #[tokio::test]
    async fn unauthenticated_requests_return_401_and_in_game_returns_409() {
        let dir = std::env::temp_dir().join(format!("lolremote-srv-test-{}", Uuid::new_v4()));
        let paths = AppPaths::from_data_dir(dir.clone()).unwrap();
        let auth = AuthManager::new(paths).unwrap();
        let bridge = AppBridge::new(true);
        bridge.sync_from_mock().await;

        let state = LanServerState {
            server_id: "srv-1".into(),
            server_name: "TEST-PC".into(),
            bridge: bridge.clone(),
            auth: auth.clone(),
            on_connections_changed: Arc::new(|| {}),
        };
        let app = build_router(state);

        // Unauthorized without token
        let resp = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .uri("/api/v1/health")
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp.status(), StatusCode::UNAUTHORIZED);

        // Pair via auth manager directly to get a valid token
        let session = auth
            .start_pairing("srv-1", "127.0.0.1", 38443, "ABCD")
            .await;
        let (_rec, token) = auth
            .complete_pairing(
                IpAddr::V4(Ipv4Addr::LOCALHOST),
                &session.payload.code,
                "Pixel 9",
            )
            .await
            .unwrap();

        // Health with valid Bearer token succeeds
        let resp_ok = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .uri("/api/v1/health")
                    .header(header::AUTHORIZATION, format!("Bearer {token}"))
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp_ok.status(), StatusCode::OK);

        // Move mock to InProgress -> action endpoints return 409 Conflict
        bridge.mock_advance_phase("InProgress").await.unwrap();
        let resp_409 = app
            .oneshot(
                HttpRequest::builder()
                    .method("POST")
                    .uri("/api/v1/actions/champ-select/hover")
                    .header(header::AUTHORIZATION, format!("Bearer {token}"))
                    .header(header::CONTENT_TYPE, "application/json")
                    .body(Body::from(r#"{"championId":157}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(resp_409.status(), StatusCode::CONFLICT);

        let _ = fs::remove_dir_all(dir);
    }
}
