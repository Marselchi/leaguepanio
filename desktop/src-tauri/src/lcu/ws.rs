use crate::lcu::http::{build_basic_auth_header, build_loopback_tls_config};
use crate::lcu::lockfile::LcuCredentials;
use crate::lcu::models::{LcuChampSelectSession, LcuReadyCheck, LcuRunePage};
use futures_util::{SinkExt, StreamExt};
use serde::Deserialize;
use serde_json::Value;
use std::sync::Arc;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::header::AUTHORIZATION;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::{connect_async_tls_with_config, Connector};

pub const LCU_WAMP_SUBSCRIPTIONS: &[&str] = &[
    "OnJsonApiEvent_lol-gameflow_v1_gameflow-phase",
    "OnJsonApiEvent_lol-matchmaking_v1_ready-check",
    "OnJsonApiEvent_lol-champ-select_v1_session",
    "OnJsonApiEvent_lol-champ-select_v1_pickable-champion-ids",
    "OnJsonApiEvent_lol-lobby-team-builder_champ-select_v1_subset-champion-list",
    "OnJsonApiEvent_lol-champ-select_v1_subset-champion-list",
    "OnJsonApiEvent_lol-perks_v1_pages",
    "OnJsonApiEvent_lol-perks_v1_currentpage",
];

#[derive(Debug, Clone)]
pub enum LcuWsEvent {
    GameflowPhase(String),
    ReadyCheck(Option<LcuReadyCheck>),
    ChampSelectSession(Option<LcuChampSelectSession>),
    PickableChampions(Vec<i64>),
    SubsetChampions(Vec<i64>),
    RunePages(Vec<LcuRunePage>),
    CurrentRunePage(Option<LcuRunePage>),
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct WampPayload {
    #[serde(default)]
    event_type: String,
    #[serde(default)]
    data: Value,
}

pub fn parse_wamp_event_frame(raw: &str) -> Option<LcuWsEvent> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }

    let arr: Vec<Value> = serde_json::from_str(trimmed).ok()?;
    if arr.len() < 3 || arr[0].as_i64() != Some(8) {
        return None;
    }

    let topic = arr[1].as_str()?;
    let payload: WampPayload = serde_json::from_value(arr[2].clone()).ok()?;
    let is_delete = payload.event_type.eq_ignore_ascii_case("Delete");

    match topic {
        "OnJsonApiEvent_lol-gameflow_v1_gameflow-phase" => {
            let phase = payload.data.as_str().unwrap_or("None").to_string();
            Some(LcuWsEvent::GameflowPhase(phase))
        }
        "OnJsonApiEvent_lol-matchmaking_v1_ready-check" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::ReadyCheck(None))
            } else {
                serde_json::from_value::<LcuReadyCheck>(payload.data)
                    .ok()
                    .map(|rc| LcuWsEvent::ReadyCheck(Some(rc)))
            }
        }
        "OnJsonApiEvent_lol-champ-select_v1_session" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::ChampSelectSession(None))
            } else {
                serde_json::from_value::<LcuChampSelectSession>(payload.data)
                    .ok()
                    .map(|cs| LcuWsEvent::ChampSelectSession(Some(cs)))
            }
        }
        "OnJsonApiEvent_lol-champ-select_v1_pickable-champion-ids" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::PickableChampions(Vec::new()))
            } else {
                serde_json::from_value::<Vec<i64>>(payload.data)
                    .ok()
                    .map(LcuWsEvent::PickableChampions)
            }
        }
        "OnJsonApiEvent_lol-lobby-team-builder_champ-select_v1_subset-champion-list"
        | "OnJsonApiEvent_lol-champ-select_v1_subset-champion-list" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::SubsetChampions(Vec::new()))
            } else {
                serde_json::from_value::<Vec<i64>>(payload.data)
                    .ok()
                    .map(LcuWsEvent::SubsetChampions)
            }
        }
        "OnJsonApiEvent_lol-perks_v1_pages" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::RunePages(Vec::new()))
            } else {
                serde_json::from_value::<Vec<LcuRunePage>>(payload.data)
                    .ok()
                    .map(LcuWsEvent::RunePages)
            }
        }
        "OnJsonApiEvent_lol-perks_v1_currentpage" => {
            if is_delete || payload.data.is_null() {
                Some(LcuWsEvent::CurrentRunePage(None))
            } else {
                serde_json::from_value::<LcuRunePage>(payload.data)
                    .ok()
                    .map(|p| LcuWsEvent::CurrentRunePage(Some(p)))
            }
        }
        _ => None,
    }
}

pub async fn run_lcu_ws_session(
    creds: &LcuCredentials,
    event_tx: mpsc::Sender<LcuWsEvent>,
) -> Result<(), String> {
    let url = format!("wss://127.0.0.1:{}/", creds.port);
    let mut request = url
        .into_client_request()
        .map_err(|e| format!("Invalid LCU WS URL: {e}"))?;

    let auth_val = build_basic_auth_header(&creds.password)
        .parse()
        .map_err(|e| format!("Invalid Basic auth header: {e}"))?;
    request.headers_mut().insert(AUTHORIZATION, auth_val);

    let connector = Connector::Rustls(Arc::new(build_loopback_tls_config()));
    let (ws_stream, _) =
        connect_async_tls_with_config(request, None, false, Some(connector))
            .await
            .map_err(|e| format!("LCU WS connect failed: {e}"))?;

    let (mut write, mut read) = ws_stream.split();

    for topic in LCU_WAMP_SUBSCRIPTIONS {
        let frame = serde_json::json!([5, topic]).to_string();
        write
            .send(Message::Text(frame.into()))
            .await
            .map_err(|e| format!("Failed to subscribe to {topic}: {e}"))?;
    }

    while let Some(msg) = read.next().await {
        match msg {
            Ok(Message::Text(text)) => {
                if let Some(ev) = parse_wamp_event_frame(&text) {
                    if event_tx.send(ev).await.is_err() {
                        break;
                    }
                }
            }
            Ok(Message::Ping(payload)) => {
                let _ = write.send(Message::Pong(payload)).await;
            }
            Ok(Message::Close(_)) => break,
            Err(e) => return Err(format!("LCU WS read error: {e}")),
            _ => {}
        }
    }

    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_gameflow_wamp_frame() {
        let raw = r#"[8,"OnJsonApiEvent_lol-gameflow_v1_gameflow-phase",{"data":"ChampSelect","eventType":"Update","uri":"/lol-gameflow/v1/gameflow-phase"}]"#;
        let ev = parse_wamp_event_frame(raw).expect("should parse gameflow event");
        match ev {
            LcuWsEvent::GameflowPhase(phase) => assert_eq!(phase, "ChampSelect"),
            _ => panic!("unexpected variant"),
        }
    }

    #[test]
    fn parses_ready_check_wamp_delete() {
        let raw = r#"[8,"OnJsonApiEvent_lol-matchmaking_v1_ready-check",{"data":null,"eventType":"Delete","uri":"/lol-matchmaking/v1/ready-check"}]"#;
        let ev = parse_wamp_event_frame(raw).expect("should parse delete event");
        match ev {
            LcuWsEvent::ReadyCheck(None) => {}
            _ => panic!("expected ReadyCheck(None)"),
        }
    }

    #[test]
    fn parses_champ_select_wamp_session() {
        let raw = r#"[8,"OnJsonApiEvent_lol-champ-select_v1_session",{"data":{"localPlayerCellId":1,"benchEnabled":true,"benchChampions":[{"championId":81,"isPriority":false}],"actions":[[{"id":10,"actorCellId":1,"championId":0,"completed":false,"isInProgress":true,"type":"pick"}]],"myTeam":[{"cellId":1,"championId":0,"spell1Id":4,"spell2Id":14,"assignedPosition":"middle"}],"theirTeam":[],"bans":{"myTeamBans":[122],"theirTeamBans":[]},"timer":{"adjustedTimeLeftInPhase":25000,"internalNowInEpochMs":1797529440000,"phase":"BAN_PICK"}},"eventType":"Update","uri":"/lol-champ-select/v1/session"}]"#;
        let ev = parse_wamp_event_frame(raw).expect("should parse champ select");
        match ev {
            LcuWsEvent::ChampSelectSession(Some(sess)) => {
                assert_eq!(sess.local_player_cell_id, 1);
                assert!(sess.bench_enabled);
                assert_eq!(sess.actions[0][0].id, 10);
            }
            _ => panic!("expected ChampSelectSession"),
        }
    }
}
