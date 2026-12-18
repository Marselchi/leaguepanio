use crate::domain::champ_select::{
    normalize_champ_select_with_context, normalize_spell_selection, resolve_local_player_action,
    validate_lock_action, ChampSelectDto, QueueMeta,
};
use crate::domain::runes::{
    build_perks_metadata, choose_page_to_delete, validate_rune_selection, PerksMetadataDto,
    RunePageDto,
};
use crate::lcu::http::{LcuHttpClient, LcuHttpError};
use crate::lcu::lockfile::LcuCredentials;
use crate::lcu::models::{LcuChampSelectSession, LcuReadyCheck, LcuRunePage};
use crate::lcu::ws::{run_lcu_ws_session, LcuWsEvent};
use crate::mock::MockLcuState;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::{broadcast, mpsc, watch, Mutex, RwLock};

pub fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Pre-Game Safety Gate: strictly lock all write actions during loading, active match, or reconnect.
pub fn is_write_locked(gameflow_phase: &str) -> bool {
    matches!(
        gameflow_phase,
        "Loading" | "GameStart" | "InProgress" | "Reconnect"
    )
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadyCheckDto {
    pub state: String,
    pub player_response: String,
    pub timer_seconds: f64,
    pub time_remaining_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StateSnapshotDto {
    pub lcu_connected: bool,
    pub gameflow_phase: String,
    pub ready_check: Option<ReadyCheckDto>,
    pub champ_select: Option<ChampSelectDto>,
    pub rune_pages: Vec<RunePageDto>,
    pub current_rune_page_id: Option<i64>,
    pub owned_page_count: u32,
    pub max_rune_page_count: u32,
    pub pickable_champion_ids: Vec<i64>,
    pub bannable_champion_ids: Vec<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RunesUpdateDto {
    pub rune_pages: Vec<RunePageDto>,
    pub current_rune_page_id: Option<i64>,
    pub owned_page_count: u32,
    pub max_rune_page_count: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ServerEvent {
    #[serde(rename = "type")]
    pub event_type: String,
    pub server_time_ms: i64,
    pub payload: Value,
}

#[derive(Debug, Clone)]
pub struct ActionError {
    pub status: u16,
    pub code: &'static str,
    pub message: String,
}

impl ActionError {
    pub fn bad_request(code: &'static str, message: impl Into<String>) -> Self {
        Self {
            status: 400,
            code,
            message: message.into(),
        }
    }

    pub fn conflict(code: &'static str, message: impl Into<String>) -> Self {
        Self {
            status: 409,
            code,
            message: message.into(),
        }
    }

    pub fn disconnected() -> Self {
        Self {
            status: 503,
            code: "LCU_DISCONNECTED",
            message: "League Client is not running or LCU connection is unavailable".to_string(),
        }
    }

    pub fn from_lcu(err: LcuHttpError) -> Self {
        match err {
            LcuHttpError::Transport(e) => Self {
                status: 503,
                code: "LCU_DISCONNECTED",
                message: format!("Failed to reach League Client: {e}"),
            },
            LcuHttpError::Decode(e) => Self {
                status: 502,
                code: "LCU_ERROR",
                message: format!("Unexpected League Client response: {e}"),
            },
            LcuHttpError::Status { status, body } => Self {
                status: 502,
                code: "LCU_ERROR",
                message: format!("League Client rejected request ({status}): {body}"),
            },
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApplyRunePageInput {
    pub target_page_id: Option<i64>,
    pub name: String,
    pub primary_style_id: i64,
    pub sub_style_id: i64,
    pub selected_perk_ids: Vec<i64>,
}

#[derive(Debug, Default)]
pub struct InternalState {
    pub lcu_connected: bool,
    pub gameflow_phase: String,
    pub gameflow_queue: Option<QueueMeta>,
    pub ready_check: Option<LcuReadyCheck>,
    pub ready_check_observed_at: Option<Instant>,
    pub ready_check_prev_timer: Option<f64>,
    pub ready_check_is_elapsed: bool,
    pub ready_check_total_secs: f64,
    pub champ_select_raw: Option<LcuChampSelectSession>,
    pub champ_select_observed_at: Option<Instant>,
    pub champ_select_phase_end_ms: i64,
    pub rune_pages_raw: Vec<LcuRunePage>,
    pub current_rune_page_id: Option<i64>,
    pub owned_page_count: u32,
    pub can_add_custom_page: bool,
    pub max_rune_page_count: u32,
    pub pickable_champion_ids: Vec<i64>,
    pub bannable_champion_ids: Vec<i64>,
    pub subset_champion_ids: Vec<i64>,
    pub perks_metadata: PerksMetadataDto,
}

impl InternalState {
    pub fn set_ready_check(&mut self, rc_opt: Option<LcuReadyCheck>, is_mock: bool) {
        let now = Instant::now();
        match rc_opt {
            None => {
                self.ready_check = None;
                self.ready_check_observed_at = None;
                self.ready_check_prev_timer = None;
                self.ready_check_is_elapsed = false;
                self.ready_check_total_secs = 12.0;
            }
            Some(rc) => {
                if is_mock {
                    self.ready_check_is_elapsed = false;
                    self.ready_check_total_secs = rc.timer.max(12.0);
                } else if let Some(prev) = self.ready_check_prev_timer {
                    if rc.timer > prev + 0.05 {
                        self.ready_check_is_elapsed = true;
                    } else if rc.timer < prev - 0.05 {
                        self.ready_check_is_elapsed = false;
                    }
                    if self.ready_check_total_secs < 12.0 {
                        self.ready_check_total_secs = 12.0;
                    }
                } else {
                    // Live LCU ReadyCheck starts at 0.0 and counts UP to 12.0s.
                    self.ready_check_is_elapsed = rc.timer <= 3.5;
                    self.ready_check_total_secs = if self.ready_check_is_elapsed {
                        12.0
                    } else {
                        rc.timer.max(12.0)
                    };
                }
                self.ready_check_prev_timer = Some(rc.timer);
                self.ready_check = Some(rc);
                self.ready_check_observed_at = Some(now);
            }
        }
    }

    pub fn to_ready_check_dto(&self) -> Option<ReadyCheckDto> {
        let rc = self.ready_check.as_ref()?;
        let total_secs = self.ready_check_total_secs.max(12.0);
        let base_remaining_secs = if self.ready_check_is_elapsed {
            (total_secs - rc.timer).max(0.0)
        } else {
            rc.timer.max(0.0)
        };
        let total_ms = (base_remaining_secs * 1000.0).round() as i64;
        let elapsed = self
            .ready_check_observed_at
            .map(|t| t.elapsed().as_millis() as i64)
            .unwrap_or(0);
        let remaining = (total_ms - elapsed).max(0);
        Some(ReadyCheckDto {
            state: rc.state.clone(),
            player_response: rc.player_response.clone(),
            timer_seconds: total_secs,
            time_remaining_ms: remaining,
        })
    }

    pub fn to_champ_select_dto(&self) -> Option<ChampSelectDto> {
        let raw = self.champ_select_raw.as_ref()?;
        let elapsed = self
            .champ_select_observed_at
            .map(|t| t.elapsed().as_millis() as i64)
            .unwrap_or(0);
        let mut adjusted = raw.clone();
        if adjusted.timer.adjusted_time_left_in_phase > 0 {
            adjusted.timer.adjusted_time_left_in_phase =
                (adjusted.timer.adjusted_time_left_in_phase - elapsed).max(0);
        }
        let mut dto = normalize_champ_select_with_context(
            &adjusted,
            now_epoch_ms(),
            self.gameflow_queue.as_ref(),
            &self.subset_champion_ids,
        );
        if self.champ_select_phase_end_ms > 0 {
            dto.phase_end_time_ms = self.champ_select_phase_end_ms;
        }
        Some(dto)
    }

    pub fn to_snapshot_dto(&self) -> StateSnapshotDto {
        StateSnapshotDto {
            lcu_connected: self.lcu_connected,
            gameflow_phase: if self.gameflow_phase.is_empty() {
                "None".to_string()
            } else {
                self.gameflow_phase.clone()
            },
            ready_check: self.to_ready_check_dto(),
            champ_select: self.to_champ_select_dto(),
            rune_pages: self.rune_pages_raw.iter().map(RunePageDto::from).collect(),
            current_rune_page_id: self.current_rune_page_id,
            owned_page_count: self.owned_page_count,
            max_rune_page_count: if self.max_rune_page_count == 0 {
                20
            } else {
                self.max_rune_page_count
            },
            pickable_champion_ids: self.pickable_champion_ids.clone(),
            bannable_champion_ids: self.bannable_champion_ids.clone(),
        }
    }
}

pub struct AppBridge {
    pub state: Arc<RwLock<InternalState>>,
    pub http_client: Arc<RwLock<Option<LcuHttpClient>>>,
    pub mock_state: Option<Arc<Mutex<MockLcuState>>>,
    pub events_tx: broadcast::Sender<ServerEvent>,
}

impl AppBridge {
    pub fn new(mock_mode: bool) -> Arc<Self> {
        let (events_tx, _) = broadcast::channel(128);
        let mock_state = if mock_mode {
            Some(Arc::new(Mutex::new(MockLcuState::new())))
        } else {
            None
        };

        let bridge = Arc::new(Self {
            state: Arc::new(RwLock::new(InternalState {
                gameflow_phase: "None".to_string(),
                max_rune_page_count: 20,
                ..Default::default()
            })),
            http_client: Arc::new(RwLock::new(None)),
            mock_state,
            events_tx,
        });

        bridge
    }

    pub fn is_mock_mode(&self) -> bool {
        self.mock_state.is_some()
    }

    pub async fn snapshot(&self) -> StateSnapshotDto {
        self.state.read().await.to_snapshot_dto()
    }

    pub async fn perks_metadata(&self) -> PerksMetadataDto {
        self.state.read().await.perks_metadata.clone()
    }

    pub fn emit_event(&self, event_type: &str, payload: Value) {
        let _ = self.events_tx.send(ServerEvent {
            event_type: event_type.to_string(),
            server_time_ms: now_epoch_ms(),
            payload,
        });
    }

    pub async fn broadcast_snapshot(&self) {
        let snap = self.snapshot().await;
        if let Ok(val) = serde_json::to_value(snap) {
            self.emit_event("STATE_SNAPSHOT", val);
        }
    }

    async fn check_write_allowed(&self) -> Result<Option<LcuHttpClient>, ActionError> {
        let st = self.state.read().await;
        if !st.lcu_connected {
            return Err(ActionError::disconnected());
        }
        if is_write_locked(&st.gameflow_phase) {
            return Err(ActionError::conflict(
                "IN_GAME_LOCKED",
                format!(
                    "Actions are disabled during phase '{}'",
                    st.gameflow_phase
                ),
            ));
        }
        drop(st);

        if self.mock_state.is_some() {
            return Ok(None);
        }

        let client = self
            .http_client
            .read()
            .await
            .clone()
            .ok_or_else(ActionError::disconnected)?;
        Ok(Some(client))
    }

    pub async fn action_ready_check(&self, decision: &str) -> Result<(), ActionError> {
        let client_opt = self.check_write_allowed().await?;

        {
            let st = self.state.read().await;
            let in_ready_check = st.gameflow_phase == "ReadyCheck"
                || st
                    .ready_check
                    .as_ref()
                    .is_some_and(|rc| rc.state == "InProgress");
            if !in_ready_check {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not currently in ReadyCheck phase",
                ));
            }
            if let Some(rc) = &st.ready_check {
                if rc.player_response != "None" && !rc.player_response.is_empty() {
                    return Err(ActionError::conflict(
                        "NOT_YOUR_TURN",
                        "Ready check response already submitted",
                    ));
                }
            }
        }

        let accept = match decision {
            "accept" => true,
            "decline" => false,
            _ => {
                return Err(ActionError::bad_request(
                    "INVALID_REQUEST",
                    "decision must be 'accept' or 'decline'",
                ))
            }
        };

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_ready_check(accept);
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        if accept {
            client.ready_check_accept().await.map_err(ActionError::from_lcu)
        } else {
            client
                .ready_check_decline()
                .await
                .map_err(ActionError::from_lcu)
        }
    }

    pub async fn action_hover(&self, champion_id: i64) -> Result<(), ActionError> {
        if champion_id <= 0 {
            return Err(ActionError::bad_request(
                "INVALID_ACTION",
                "championId must be positive",
            ));
        }

        let client_opt = self.check_write_allowed().await?;
        let action_id = {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not currently in ChampSelect",
                ));
            }
            let session = st.champ_select_raw.as_ref().ok_or_else(|| {
                ActionError::conflict("NOT_YOUR_TURN", "No active champ select session")
            })?;
            let action = resolve_local_player_action(session).ok_or_else(|| {
                ActionError::conflict("NOT_YOUR_TURN", "No pending action for local player")
            })?;
            action.action_id
        };

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_hover(action_id, champion_id)?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        client
            .patch_champ_select_action(action_id, champion_id, false)
            .await
            .map_err(ActionError::from_lcu)
    }

    pub async fn action_lock(
        &self,
        champion_id: i64,
        action_type: &str,
    ) -> Result<(), ActionError> {
        if action_type != "ban" && action_type != "pick" {
            return Err(ActionError::bad_request(
                "INVALID_REQUEST",
                "actionType must be 'ban' or 'pick'",
            ));
        }

        let client_opt = self.check_write_allowed().await?;
        let action_id = {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not currently in ChampSelect",
                ));
            }
            let session = st.champ_select_raw.as_ref().ok_or_else(|| {
                ActionError::conflict("NOT_YOUR_TURN", "No active champ select session")
            })?;
            validate_lock_action(session, champion_id, action_type).map_err(|(code, msg)| {
                if code == "NOT_YOUR_TURN" {
                    ActionError::conflict(code, msg)
                } else {
                    ActionError::bad_request(code, msg)
                }
            })?
        };

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_lock(action_id, champion_id)?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        client
            .patch_champ_select_action(action_id, champion_id, true)
            .await
            .map_err(ActionError::from_lcu)
    }

    pub async fn action_spells(&self, spell1_id: i64, spell2_id: i64) -> Result<(), ActionError> {
        let client_opt = self.check_write_allowed().await?;

        let (final1, final2) = {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Summoner spells can only be changed in ChampSelect",
                ));
            }
            let cs = st.to_champ_select_dto().ok_or_else(|| {
                ActionError::conflict("NOT_YOUR_TURN", "No active champ select session")
            })?;
            let sel = cs.my_selection.unwrap_or(crate::domain::champ_select::MySelectionDto {
                spell1_id: 4,
                spell2_id: 14,
                champion_id: 0,
                smite_locked: false,
            });
            normalize_spell_selection(
                sel.spell1_id,
                sel.spell2_id,
                spell1_id,
                spell2_id,
                sel.smite_locked,
            )
            .map_err(|(code, msg)| ActionError::bad_request(code, msg))?
        };

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_spells(final1, final2);
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        client
            .patch_my_selection_spells(final1, final2)
            .await
            .map_err(ActionError::from_lcu)
    }

    pub async fn action_swap(
        &self,
        kind: &str,
        id: i64,
        decision: &str,
    ) -> Result<(), ActionError> {
        let client_opt = self.check_write_allowed().await?;
        let action = match decision {
            "accept" => "accept",
            "decline" => "decline",
            "request" => "request",
            "cancel" => "cancel",
            _ => {
                return Err(ActionError::bad_request(
                    "INVALID_REQUEST",
                    "decision must be 'accept', 'decline', 'request', or 'cancel'",
                ))
            }
        };

        if kind != "pickOrder" && kind != "trade" {
            return Err(ActionError::bad_request(
                "INVALID_REQUEST",
                "kind must be 'pickOrder' or 'trade'",
            ));
        }

        {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Swaps are only available in ChampSelect",
                ));
            }
        }

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_swap(kind, id, action)?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        if kind == "pickOrder" {
            client
                .respond_pick_order_swap(id, action)
                .await
                .map_err(ActionError::from_lcu)
        } else {
            client
                .respond_trade(id, action)
                .await
                .map_err(ActionError::from_lcu)
        }
    }

    pub async fn action_bench_swap(&self, champion_id: i64) -> Result<(), ActionError> {
        if champion_id <= 0 {
            return Err(ActionError::bad_request(
                "INVALID_ACTION",
                "championId must be positive",
            ));
        }

        let client_opt = self.check_write_allowed().await?;
        {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not in ChampSelect",
                ));
            }
            let Some(cs) = &st.champ_select_raw else {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not in ChampSelect",
                ));
            };
            if !cs.bench_enabled && st.subset_champion_ids.is_empty() {
                return Err(ActionError::bad_request(
                    "INVALID_ACTION",
                    "ARAM bench is not enabled in this mode",
                ));
            }
        }

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_bench_swap(champion_id)?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let fallback_action_id = {
            let st = self.state.read().await;
            st.champ_select_raw
                .as_ref()
                .and_then(resolve_local_player_action)
                .filter(|a| !a.completed)
                .map(|a| a.action_id)
        };

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        match client.bench_swap(champion_id).await {
            Ok(()) => Ok(()),
            Err(err) => {
                if let Some(action_id) = fallback_action_id {
                    if client
                        .patch_champ_select_action(action_id, champion_id, true)
                        .await
                        .is_ok()
                    {
                        return Ok(());
                    }
                }
                Err(ActionError::from_lcu(err))
            }
        }
    }

    pub async fn action_reroll(&self) -> Result<(), ActionError> {
        let client_opt = self.check_write_allowed().await?;
        {
            let st = self.state.read().await;
            if st.gameflow_phase != "ChampSelect" {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not in ChampSelect",
                ));
            }
            let Some(cs) = &st.champ_select_raw else {
                return Err(ActionError::conflict(
                    "NOT_YOUR_TURN",
                    "Not in ChampSelect",
                ));
            };
            if cs.rerolls_remaining <= 0 {
                return Err(ActionError::bad_request(
                    "INVALID_ACTION",
                    "No rerolls remaining",
                ));
            }
        }

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_reroll()?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        client
            .reroll_champion()
            .await
            .map_err(ActionError::from_lcu)
    }

    pub async fn action_select_rune_page(&self, page_id: i64) -> Result<(), ActionError> {
        let client_opt = self.check_write_allowed().await?;

        if let Some(mock) = &self.mock_state {
            let mut m = mock.lock().await;
            m.handle_select_rune_page(page_id)?;
            drop(m);
            self.sync_from_mock().await;
            return Ok(());
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;
        client
            .select_rune_page(page_id)
            .await
            .map_err(ActionError::from_lcu)?;

        let update = {
            let mut st = self.state.write().await;
            st.current_rune_page_id = Some(page_id);
            for p in &mut st.rune_pages_raw {
                let active = p.id == page_id;
                p.current = active;
                p.is_active = active;
            }
            RunesUpdateDto {
                rune_pages: st.rune_pages_raw.iter().map(RunePageDto::from).collect(),
                current_rune_page_id: st.current_rune_page_id,
                owned_page_count: st.owned_page_count,
                max_rune_page_count: st.max_rune_page_count,
            }
        };
        if let Ok(val) = serde_json::to_value(update) {
            self.emit_event("RUNES_UPDATE", val);
        }
        Ok(())
    }

    pub async fn action_apply_rune_page(
        &self,
        input: ApplyRunePageInput,
    ) -> Result<i64, ActionError> {
        let client_opt = self.check_write_allowed().await?;

        {
            let st = self.state.read().await;
            let meta_opt = if st.perks_metadata.styles.is_empty() {
                None
            } else {
                Some(st.perks_metadata.clone())
            };

            validate_rune_selection(
                input.primary_style_id,
                input.sub_style_id,
                &input.selected_perk_ids,
                meta_opt.as_ref(),
            )
            .map_err(|msg| ActionError::bad_request("INVALID_RUNES", msg))?;
        }

        if let Some(mock) = &self.mock_state {
            let page_to_delete = {
                let st = self.state.read().await;
                choose_page_to_delete(
                    &st.rune_pages_raw,
                    input.target_page_id,
                    st.owned_page_count,
                    st.can_add_custom_page,
                )
                .map_err(|msg| ActionError::bad_request("INVALID_RUNES", msg))?
            };
            let mut m = mock.lock().await;
            let new_id = m.handle_apply_rune_page(
                page_to_delete,
                &input.name,
                input.primary_style_id,
                input.sub_style_id,
                &input.selected_perk_ids,
            );
            drop(m);
            self.sync_from_mock().await;
            return Ok(new_id);
        }

        let client = client_opt.ok_or_else(ActionError::disconnected)?;

        // Refresh live pages & inventory BEFORE choosing editable page to delete
        if let Ok(inv) = client.get_perks_inventory().await {
            let mut st = self.state.write().await;
            st.owned_page_count = inv.owned_page_count;
            st.can_add_custom_page = inv.can_add_custom_page;
        }
        if let Ok(pages) = client.get_rune_pages().await {
            let mut st = self.state.write().await;
            st.rune_pages_raw = pages;
        }

        let page_to_delete = {
            let st = self.state.read().await;
            choose_page_to_delete(
                &st.rune_pages_raw,
                input.target_page_id,
                st.owned_page_count,
                st.can_add_custom_page,
            )
            .map_err(|msg| ActionError::bad_request("INVALID_RUNES", msg))?
        };

        if let Some(del_id) = page_to_delete {
            client
                .delete_rune_page(del_id)
                .await
                .map_err(ActionError::from_lcu)?;
        }

        let create_res = client
            .create_rune_page(
                &input.name,
                input.primary_style_id,
                input.sub_style_id,
                &input.selected_perk_ids,
                true,
            )
            .await;

        let created = match create_res {
            Ok(page) => page,
            Err(err) => {
                // Resync pages & inventory so state reflects the deletion even if create failed
                if let Ok(inv) = client.get_perks_inventory().await {
                    let mut st = self.state.write().await;
                    st.owned_page_count = inv.owned_page_count;
                    st.can_add_custom_page = inv.can_add_custom_page;
                }
                if let Ok(pages) = client.get_rune_pages().await {
                    let mut st = self.state.write().await;
                    st.current_rune_page_id = pages
                        .iter()
                        .find(|p| p.is_active || p.current)
                        .map(|p| p.id);
                    st.rune_pages_raw = pages;
                    let update = RunesUpdateDto {
                        rune_pages: st.rune_pages_raw.iter().map(RunePageDto::from).collect(),
                        current_rune_page_id: st.current_rune_page_id,
                        owned_page_count: st.owned_page_count,
                        max_rune_page_count: st.max_rune_page_count,
                    };
                    drop(st);
                    if let Ok(val) = serde_json::to_value(update) {
                        self.emit_event("RUNES_UPDATE", val);
                    }
                }
                return Err(ActionError::from_lcu(err));
            }
        };

        if let Ok(inv) = client.get_perks_inventory().await {
            let mut st = self.state.write().await;
            st.owned_page_count = inv.owned_page_count;
            st.can_add_custom_page = inv.can_add_custom_page;
        }
        if let Ok(pages) = client.get_rune_pages().await {
            let mut st = self.state.write().await;
            st.rune_pages_raw = pages;
            st.current_rune_page_id = Some(created.id);
            let update = RunesUpdateDto {
                rune_pages: st.rune_pages_raw.iter().map(RunePageDto::from).collect(),
                current_rune_page_id: st.current_rune_page_id,
                owned_page_count: st.owned_page_count,
                max_rune_page_count: st.max_rune_page_count,
            };
            drop(st);
            if let Ok(val) = serde_json::to_value(update) {
                self.emit_event("RUNES_UPDATE", val);
            }
        }

        Ok(created.id)
    }

    pub async fn sync_from_mock(&self) {
        let Some(mock) = &self.mock_state else {
            return;
        };
        let m = mock.lock().await;
        let now = now_epoch_ms();
        let now_inst = Instant::now();
        let mut st = self.state.write().await;
        st.lcu_connected = true;
        st.gameflow_phase = m.gameflow_phase.clone();
        st.gameflow_queue = m.gameflow_queue.clone();
        st.set_ready_check(m.ready_check.clone(), true);
        st.champ_select_phase_end_ms = m
            .champ_select
            .as_ref()
            .map(|cs| now + cs.timer.adjusted_time_left_in_phase.max(0))
            .unwrap_or(0);
        st.champ_select_raw = m.champ_select.clone();
        st.champ_select_observed_at = Some(now_inst);
        st.rune_pages_raw = m.rune_pages.clone();
        st.current_rune_page_id = m.current_rune_page_id;
        st.owned_page_count = 5;
        st.can_add_custom_page = true;
        st.max_rune_page_count = 20;
        st.pickable_champion_ids = m.pickable_champion_ids.clone();
        st.bannable_champion_ids = m.bannable_champion_ids.clone();
        st.subset_champion_ids = m.subset_champion_ids.clone();
        st.perks_metadata = m.perks_metadata.clone();
        drop(m);
        drop(st);
        self.broadcast_snapshot().await;
    }

    pub async fn mock_advance_phase(&self, phase: &str) -> Result<(), String> {
        let Some(mock) = &self.mock_state else {
            return Err("Not running in --mock-lcu mode".to_string());
        };
        {
            let mut m = mock.lock().await;
            m.set_phase(phase)?;
        }
        self.sync_from_mock().await;
        Ok(())
    }
}

pub fn spawn_lcu_bridge(
    bridge: Arc<AppBridge>,
    mut creds_rx: watch::Receiver<Option<LcuCredentials>>,
    on_state_changed: Arc<dyn Fn() + Send + Sync>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        if bridge.is_mock_mode() {
            bridge.sync_from_mock().await;
            on_state_changed();
            return;
        }

        loop {
            let creds = creds_rx.borrow().clone();
            if let Some(c) = creds {
                match LcuHttpClient::from_credentials(&c) {
                    Ok(client) => {
                        {
                            *bridge.http_client.write().await = Some(client.clone());
                        }
                        if !hydrate_snapshot(&bridge, &client).await {
                            on_state_changed();
                            tokio::select! {
                                _ = creds_rx.changed() => {}
                                _ = tokio::time::sleep(Duration::from_secs(2)) => {}
                            }
                            continue;
                        }
                        on_state_changed();

                        let (ev_tx, mut ev_rx) = mpsc::channel::<LcuWsEvent>(64);
                        let ws_creds = c.clone();
                        let ws_handle = tokio::spawn(async move {
                            let _ = run_lcu_ws_session(&ws_creds, ev_tx).await;
                        });

                        loop {
                            tokio::select! {
                                maybe_ev = ev_rx.recv() => {
                                    match maybe_ev {
                                        Some(ev) => {
                                            handle_lcu_ws_event(&bridge, &client, ev).await;
                                            on_state_changed();
                                        }
                                        None => break,
                                    }
                                }
                                Ok(()) = creds_rx.changed() => {
                                    let latest = creds_rx.borrow().clone();
                                    if latest.as_ref() != Some(&c) {
                                        break;
                                    }
                                }
                                _ = tokio::time::sleep(Duration::from_secs(1)) => {
                                    if ws_handle.is_finished() {
                                        break;
                                    }
                                }
                            }
                        }

                        ws_handle.abort();
                        {
                            let mut st = bridge.state.write().await;
                            if st.lcu_connected {
                                st.lcu_connected = false;
                                st.gameflow_phase = "None".to_string();
                                st.ready_check = None;
                                st.champ_select_raw = None;
                                drop(st);
                                bridge.broadcast_snapshot().await;
                                on_state_changed();
                            }
                        }
                    }
                    Err(e) => {
                        log::error!("Failed to initialize LCU HTTP client: {e}");
                    }
                }
            } else {
                let mut st = bridge.state.write().await;
                if st.lcu_connected {
                    st.lcu_connected = false;
                    st.gameflow_phase = "None".to_string();
                    st.ready_check = None;
                    st.champ_select_raw = None;
                    drop(st);
                    *bridge.http_client.write().await = None;
                    bridge.broadcast_snapshot().await;
                    on_state_changed();
                }
            }

            tokio::select! {
                _ = creds_rx.changed() => {}
                _ = tokio::time::sleep(Duration::from_secs(2)) => {}
            }
        }
    })
}

async fn hydrate_snapshot(bridge: &Arc<AppBridge>, client: &LcuHttpClient) -> bool {
    let Ok(phase) = client.get_gameflow_phase().await else {
        let mut st = bridge.state.write().await;
        if st.lcu_connected {
            st.lcu_connected = false;
            st.gameflow_phase = "None".to_string();
            st.ready_check = None;
            st.champ_select_raw = None;
            drop(st);
            bridge.broadcast_snapshot().await;
        }
        return false;
    };
    let gf_session = client.get_gameflow_session().await.ok();
    let ready_check = client.get_ready_check().await.ok();
    let champ_select = if phase == "ChampSelect" {
        client.get_champ_select_session().await.ok()
    } else {
        None
    };
    let pickable = if phase == "ChampSelect" {
        client.get_pickable_champion_ids().await.unwrap_or_default()
    } else {
        Vec::new()
    };
    let bannable = if phase == "ChampSelect" {
        client.get_bannable_champion_ids().await.unwrap_or_default()
    } else {
        Vec::new()
    };
    let subset = if phase == "ChampSelect" {
        client.get_subset_champion_list().await.unwrap_or_default()
    } else {
        Vec::new()
    };
    let raw_pages = client.get_rune_pages().await.unwrap_or_default();
    let current_page_obj = client.get_current_rune_page().await.ok();
    let (rune_pages, current_page) = merge_rune_pages_with_current(raw_pages, current_page_obj);
    let inv = client.get_perks_inventory().await.ok();
    let styles = client.get_perk_styles().await.unwrap_or_default();
    let perks = client.get_perks().await.unwrap_or_default();

    let now = now_epoch_ms();
    let now_inst = Instant::now();
    let mut st = bridge.state.write().await;
    st.lcu_connected = true;
    st.gameflow_phase = phase;
    st.gameflow_queue = gf_session.map(|g| QueueMeta {
        queue_id: g.game_data.queue.id,
        game_mode: g.game_data.queue.game_mode,
        queue_name: g.game_data.queue.name,
    });
    st.set_ready_check(ready_check, false);
    st.champ_select_phase_end_ms = champ_select
        .as_ref()
        .map(|cs| now + cs.timer.adjusted_time_left_in_phase.max(0))
        .unwrap_or(0);
    st.champ_select_raw = champ_select;
    st.champ_select_observed_at = Some(now_inst);
    st.rune_pages_raw = rune_pages;
    st.current_rune_page_id = current_page;
    if let Some(i) = inv {
        st.owned_page_count = i.owned_page_count;
        st.can_add_custom_page = i.can_add_custom_page;
    }
    st.pickable_champion_ids = pickable;
    st.bannable_champion_ids = bannable;
    st.subset_champion_ids = subset;
    if !styles.is_empty() {
        st.perks_metadata = build_perks_metadata("live".to_string(), &styles, &perks);
    }
    drop(st);

    bridge.broadcast_snapshot().await;
    true
}

async fn handle_lcu_ws_event(
    bridge: &Arc<AppBridge>,
    client: &LcuHttpClient,
    ev: LcuWsEvent,
) {
    match ev {
        LcuWsEvent::GameflowPhase(new_phase) => {
            let mut entered_champ_select = false;
            let mut needs_perks_meta = false;
            {
                let mut st = bridge.state.write().await;
                let prev = st.gameflow_phase.clone();
                st.gameflow_phase = new_phase.clone();
                if new_phase != "ReadyCheck" {
                    st.set_ready_check(None, false);
                }
                if new_phase != "ChampSelect" {
                    st.champ_select_raw = None;
                    st.champ_select_phase_end_ms = 0;
                    st.pickable_champion_ids.clear();
                    st.bannable_champion_ids.clear();
                    st.subset_champion_ids.clear();
                } else if prev != "ChampSelect" {
                    entered_champ_select = true;
                }
                if st.perks_metadata.styles.is_empty() {
                    needs_perks_meta = true;
                }
            }
            if needs_perks_meta {
                let styles = client.get_perk_styles().await.unwrap_or_default();
                let perks = client.get_perks().await.unwrap_or_default();
                if !styles.is_empty() {
                    let mut st = bridge.state.write().await;
                    st.perks_metadata = build_perks_metadata("live".to_string(), &styles, &perks);
                }
            }
            if new_phase == "ReadyCheck" {
                if let Ok(rc) = client.get_ready_check().await {
                    let mut st = bridge.state.write().await;
                    st.set_ready_check(Some(rc), false);
                }
            }
            if entered_champ_select {
                let gf_session = client.get_gameflow_session().await.ok();
                let pickable = client.get_pickable_champion_ids().await.unwrap_or_default();
                let bannable = client.get_bannable_champion_ids().await.unwrap_or_default();
                let subset = client.get_subset_champion_list().await.unwrap_or_default();
                let sess = client.get_champ_select_session().await.ok();
                let raw_pages = client.get_rune_pages().await.ok();
                let current_page_obj = client.get_current_rune_page().await.ok();
                let now = now_epoch_ms();
                let mut st = bridge.state.write().await;
                if let Some(gf) = gf_session {
                    st.gameflow_queue = Some(QueueMeta {
                        queue_id: gf.game_data.queue.id,
                        game_mode: gf.game_data.queue.game_mode,
                        queue_name: gf.game_data.queue.name,
                    });
                }
                st.pickable_champion_ids = pickable;
                st.bannable_champion_ids = bannable;
                st.subset_champion_ids = subset;
                if let Some(pages) = raw_pages {
                    let (merged, current_id) =
                        merge_rune_pages_with_current(pages, current_page_obj);
                    st.rune_pages_raw = merged;
                    st.current_rune_page_id = current_id.or(st.current_rune_page_id);
                } else if let Some(curr) = current_page_obj {
                    let existing = std::mem::take(&mut st.rune_pages_raw);
                    let (merged, current_id) = merge_rune_pages_with_current(existing, Some(curr));
                    st.rune_pages_raw = merged;
                    st.current_rune_page_id = current_id;
                }
                if let Some(s) = sess {
                    st.champ_select_phase_end_ms =
                        now + s.timer.adjusted_time_left_in_phase.max(0);
                    st.champ_select_raw = Some(s);
                    st.champ_select_observed_at = Some(Instant::now());
                }
            }
            bridge.broadcast_snapshot().await;
        }
        LcuWsEvent::ReadyCheck(rc_opt) => {
            let (dto_opt, phase_promoted) = {
                let mut st = bridge.state.write().await;
                let was_ready_check = st.gameflow_phase == "ReadyCheck";
                let promoted = if !was_ready_check
                    && rc_opt
                        .as_ref()
                        .is_some_and(|rc| rc.state.eq_ignore_ascii_case("InProgress"))
                {
                    st.gameflow_phase = "ReadyCheck".to_string();
                    true
                } else {
                    false
                };
                st.set_ready_check(rc_opt, false);
                (st.to_ready_check_dto(), promoted)
            };
            if phase_promoted {
                bridge.broadcast_snapshot().await;
            }
            if let Ok(val) = serde_json::to_value(dto_opt) {
                bridge.emit_event("READY_CHECK_UPDATE", val);
            }
        }
        LcuWsEvent::ChampSelectSession(sess_opt) => {
            let (should_fetch_pickable, should_fetch_subset) = {
                let st = bridge.state.read().await;
                (
                    sess_opt
                        .as_ref()
                        .is_some_and(|s| st.pickable_champion_ids.is_empty() || s.bench_enabled),
                    sess_opt
                        .as_ref()
                        .is_some_and(|s| s.bench_enabled || s.allow_subset_champion_picks),
                )
            };
            let refreshed_pickable = if should_fetch_pickable {
                client.get_pickable_champion_ids().await.ok()
            } else {
                None
            };
            let refreshed_subset = if should_fetch_subset {
                client.get_subset_champion_list().await.ok()
            } else {
                None
            };

            let now = now_epoch_ms();
            let (dto_opt, list_changed) = {
                let mut st = bridge.state.write().await;
                let mut changed = false;
                if let Some(p) = refreshed_pickable {
                    if p != st.pickable_champion_ids {
                        st.pickable_champion_ids = p;
                        changed = true;
                    }
                }
                if let Some(sub) = refreshed_subset {
                    if sub != st.subset_champion_ids {
                        st.subset_champion_ids = sub;
                        changed = true;
                    }
                }
                st.champ_select_phase_end_ms = sess_opt
                    .as_ref()
                    .map(|s| now + s.timer.adjusted_time_left_in_phase.max(0))
                    .unwrap_or(0);
                st.champ_select_raw = sess_opt;
                st.champ_select_observed_at = Some(Instant::now());
                (st.to_champ_select_dto(), changed)
            };
            if list_changed {
                bridge.broadcast_snapshot().await;
            }
            if let Ok(val) = serde_json::to_value(dto_opt) {
                bridge.emit_event("CHAMP_SELECT_UPDATE", val);
            }
        }
        LcuWsEvent::PickableChampions(ids) => {
            {
                let mut st = bridge.state.write().await;
                st.pickable_champion_ids = ids;
            }
            bridge.broadcast_snapshot().await;
        }
        LcuWsEvent::SubsetChampions(ids) => {
            {
                let mut st = bridge.state.write().await;
                st.subset_champion_ids = ids;
            }
            bridge.broadcast_snapshot().await;
        }
        LcuWsEvent::RunePages(pages) => {
            let update = {
                let mut st = bridge.state.write().await;
                let prev_current_obj = st
                    .current_rune_page_id
                    .and_then(|cid| st.rune_pages_raw.iter().find(|p| p.id == cid).cloned())
                    .filter(|p| p.is_temporary || p.id <= 0);
                let (merged, current_id) = merge_rune_pages_with_current(pages, prev_current_obj);
                st.rune_pages_raw = merged;
                if current_id.is_some() {
                    st.current_rune_page_id = current_id;
                }
                RunesUpdateDto {
                    rune_pages: st.rune_pages_raw.iter().map(RunePageDto::from).collect(),
                    current_rune_page_id: st.current_rune_page_id,
                    owned_page_count: st.owned_page_count,
                    max_rune_page_count: st.max_rune_page_count,
                }
            };
            if let Ok(val) = serde_json::to_value(update) {
                bridge.emit_event("RUNES_UPDATE", val);
            }
        }
        LcuWsEvent::CurrentRunePage(page_opt) => {
            let update = {
                let mut st = bridge.state.write().await;
                let existing = std::mem::take(&mut st.rune_pages_raw);
                let (merged, current_id) = merge_rune_pages_with_current(existing, page_opt);
                st.rune_pages_raw = merged;
                st.current_rune_page_id = current_id;
                RunesUpdateDto {
                    rune_pages: st.rune_pages_raw.iter().map(RunePageDto::from).collect(),
                    current_rune_page_id: st.current_rune_page_id,
                    owned_page_count: st.owned_page_count,
                    max_rune_page_count: st.max_rune_page_count,
                }
            };
            if let Ok(val) = serde_json::to_value(update) {
                bridge.emit_event("RUNES_UPDATE", val);
            }
        }
    }
}

fn merge_rune_pages_with_current(
    mut pages: Vec<LcuRunePage>,
    current: Option<LcuRunePage>,
) -> (Vec<LcuRunePage>, Option<i64>) {
    if let Some(ref curr) = current {
        if let Some(existing) = pages.iter_mut().find(|p| p.id == curr.id) {
            *existing = curr.clone();
        } else if !curr.name.is_empty() || !curr.selected_perk_ids.is_empty() {
            pages.insert(0, curr.clone());
        }
    }

    let current_id = current
        .as_ref()
        .map(|c| c.id)
        .or_else(|| pages.iter().find(|p| p.current).map(|p| p.id));

    for p in &mut pages {
        let active = Some(p.id) == current_id;
        p.current = active;
        p.is_active = active;
    }

    (pages, current_id)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn safety_gate_locks_during_game_phases() {
        assert!(!is_write_locked("None"));
        assert!(!is_write_locked("Lobby"));
        assert!(!is_write_locked("Matchmaking"));
        assert!(!is_write_locked("ReadyCheck"));
        assert!(!is_write_locked("ChampSelect"));
        assert!(is_write_locked("GameStart"));
        assert!(is_write_locked("Loading"));
        assert!(is_write_locked("InProgress"));
        assert!(is_write_locked("Reconnect"));
    }

    #[tokio::test]
    async fn mock_bridge_enforces_in_progress_409() {
        let bridge = AppBridge::new(true);
        bridge.sync_from_mock().await;
        bridge.mock_advance_phase("InProgress").await.unwrap();

        let err = bridge.action_hover(157).await.unwrap_err();
        assert_eq!(err.status, 409);
        assert_eq!(err.code, "IN_GAME_LOCKED");

        let err2 = bridge.action_ready_check("accept").await.unwrap_err();
        assert_eq!(err2.status, 409);
        assert_eq!(err2.code, "IN_GAME_LOCKED");
    }

    #[test]
    fn merges_recommended_current_page_and_resets_active_flags() {
        let pages = vec![
            LcuRunePage {
                id: 10,
                name: "Custom 1".into(),
                is_editable: true,
                is_active: true,
                current: true,
                ..Default::default()
            },
            LcuRunePage {
                id: 50,
                name: "Preset".into(),
                is_editable: false,
                is_active: true,
                current: false,
                ..Default::default()
            },
        ];
        let recommended = LcuRunePage {
            id: -1,
            name: "Рекомендованная".into(),
            is_editable: false,
            is_temporary: true,
            current: true,
            selected_perk_ids: vec![8005],
            ..Default::default()
        };

        let (merged, curr_id) = merge_rune_pages_with_current(pages, Some(recommended));
        assert_eq!(curr_id, Some(-1));
        assert_eq!(merged.len(), 3);
        assert_eq!(merged[0].id, -1);
        assert!(merged[0].current && merged[0].is_active);
        assert!(!merged[1].current && !merged[1].is_active);
        assert!(!merged[2].current && !merged[2].is_active);
    }

    #[test]
    fn converts_live_lcu_elapsed_ready_check_timer_to_countdown() {
        let mut st = InternalState::default();
        st.set_ready_check(
            Some(LcuReadyCheck {
                state: "InProgress".into(),
                player_response: "None".into(),
                timer: 1.0,
                dodge_warning: "None".into(),
            }),
            false,
        );
        let d1 = st.to_ready_check_dto().unwrap();
        assert!((10_500..=11_100).contains(&d1.time_remaining_ms));

        st.set_ready_check(
            Some(LcuReadyCheck {
                state: "InProgress".into(),
                player_response: "None".into(),
                timer: 4.0,
                dodge_warning: "None".into(),
            }),
            false,
        );
        let d2 = st.to_ready_check_dto().unwrap();
        assert!((7_500..=8_100).contains(&d2.time_remaining_ms));
    }
}
