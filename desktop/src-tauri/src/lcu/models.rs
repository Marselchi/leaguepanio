use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuQueue {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub game_mode: String,
    #[serde(default)]
    pub name: String,
    #[serde(rename = "type", default)]
    pub queue_type: String,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuGameData {
    #[serde(default)]
    pub queue: LcuQueue,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuGameflowSession {
    #[serde(default)]
    pub phase: String,
    #[serde(default)]
    pub game_data: LcuGameData,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuReadyCheck {
    #[serde(default)]
    pub state: String,
    #[serde(default)]
    pub player_response: String,
    #[serde(default)]
    pub timer: f64,
    #[serde(default)]
    pub dodge_warning: String,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuChampSelectSession {
    #[serde(default)]
    pub actions: Vec<Vec<LcuAction>>,
    #[serde(default)]
    pub bans: LcuBans,
    #[serde(default)]
    pub bench_enabled: bool,
    #[serde(default)]
    pub bench_champions: Vec<LcuBenchChampion>,
    #[serde(default)]
    pub bench_champion_ids: Vec<i64>,
    #[serde(default)]
    pub local_player_cell_id: i64,
    #[serde(default)]
    pub my_team: Vec<LcuTeamMember>,
    #[serde(default)]
    pub their_team: Vec<LcuTeamMember>,
    #[serde(default)]
    pub timer: LcuChampSelectTimer,
    #[serde(default)]
    pub pick_order_swaps: Vec<LcuSwap>,
    #[serde(default)]
    pub trades: Vec<LcuSwap>,
    #[serde(default)]
    pub allow_duplicate_picks: bool,
    #[serde(default)]
    pub allow_subset_champion_picks: bool,
    #[serde(default)]
    pub allow_rerolling: bool,
    #[serde(default)]
    pub rerolls_remaining: i32,
    #[serde(default)]
    pub is_custom_game: bool,
    #[serde(flatten, default)]
    pub extra: HashMap<String, Value>,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuAction {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub actor_cell_id: i64,
    #[serde(default)]
    pub champion_id: i64,
    #[serde(default)]
    pub completed: bool,
    #[serde(default)]
    pub is_ally_action: bool,
    #[serde(default)]
    pub is_in_progress: bool,
    #[serde(default)]
    pub pick_turn: i32,
    #[serde(rename = "type", default)]
    pub action_type: String,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuBans {
    #[serde(default)]
    pub my_team_bans: Vec<i64>,
    #[serde(default)]
    pub their_team_bans: Vec<i64>,
    #[serde(default)]
    pub num_bans: i32,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuBenchChampion {
    #[serde(default)]
    pub champion_id: i64,
    #[serde(default)]
    pub is_priority: bool,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuTeamMember {
    #[serde(default)]
    pub cell_id: i64,
    #[serde(default)]
    pub champion_id: i64,
    #[serde(default)]
    pub champion_pick_intent: i64,
    #[serde(default)]
    pub assigned_position: String,
    #[serde(default)]
    pub spell1_id: i64,
    #[serde(default)]
    pub spell2_id: i64,
    #[serde(default)]
    pub team: i32,
    #[serde(flatten, default)]
    pub extra: HashMap<String, Value>,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuChampSelectTimer {
    #[serde(default)]
    pub adjusted_time_left_in_phase: i64,
    #[serde(default)]
    pub internal_now_in_epoch_ms: i64,
    #[serde(default)]
    pub is_infinite: bool,
    #[serde(default)]
    pub phase: String,
    #[serde(default)]
    pub total_time_in_phase: i64,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuSwap {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub cell_id: i64,
    #[serde(default)]
    pub state: String,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuRunePage {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub primary_style_id: i64,
    #[serde(default)]
    pub sub_style_id: i64,
    #[serde(default)]
    pub selected_perk_ids: Vec<i64>,
    #[serde(default)]
    pub is_editable: bool,
    #[serde(default)]
    pub is_active: bool,
    #[serde(default)]
    pub is_valid: bool,
    #[serde(default)]
    pub is_temporary: bool,
    #[serde(default)]
    pub current: bool,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuPerksInventory {
    #[serde(default)]
    pub owned_page_count: u32,
    #[serde(default = "default_true")]
    pub can_add_custom_page: bool,
    #[serde(default)]
    pub custom_page_count: Option<u32>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuPerkStyle {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub icon_path: String,
    #[serde(default)]
    pub slots: Vec<LcuPerkSlot>,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuPerkSlot {
    #[serde(rename = "type", default)]
    pub slot_type: String,
    #[serde(default)]
    pub perks: Vec<i64>,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LcuPerkInfo {
    #[serde(default)]
    pub id: i64,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub short_desc: String,
    #[serde(default)]
    pub icon_path: String,
}
