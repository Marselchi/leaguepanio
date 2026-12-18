use crate::lcu::models::{LcuAction, LcuChampSelectSession};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

pub const SUMMONER_SMITE_ID: i64 = 11;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalPlayerActionDto {
    pub action_id: i64,
    #[serde(rename = "type")]
    pub action_type: String,
    pub is_in_progress: bool,
    pub completed: bool,
    pub champion_id: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TeamMemberDto {
    pub cell_id: i64,
    pub display_name: String,
    pub assigned_position: String,
    pub champion_id: i64,
    pub champion_pick_intent: i64,
    pub spell1_id: i64,
    pub spell2_id: i64,
    pub is_local_player: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MySelectionDto {
    pub spell1_id: i64,
    pub spell2_id: i64,
    pub champion_id: i64,
    pub smite_locked: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IncomingSwapDto {
    pub kind: String,
    pub id: i64,
    pub requester_label: String,
    pub champion_id: Option<i64>,
    pub state: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AvailableSwapDto {
    pub kind: String,
    pub id: i64,
    pub cell_id: i64,
    pub target_label: String,
    pub state: String,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Default)]
pub struct QueueMeta {
    pub queue_id: i64,
    pub game_mode: String,
    pub queue_name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChampSelectDto {
    pub phase_name: String,
    pub phase_end_time_ms: i64,
    pub bench_enabled: bool,
    pub bench_champion_ids: Vec<i64>,
    #[serde(default)]
    pub personal_cards: Vec<i64>,
    #[serde(default)]
    pub is_aram: bool,
    #[serde(default)]
    pub is_mayhem: bool,
    #[serde(default = "default_true")]
    pub runes_enabled: bool,
    #[serde(default)]
    pub rerolls_remaining: i32,
    #[serde(default)]
    pub game_mode: String,
    #[serde(default)]
    pub queue_name: String,
    pub local_player_cell_id: i64,
    pub local_player_action: Option<LocalPlayerActionDto>,
    pub my_team: Vec<TeamMemberDto>,
    pub their_team: Vec<TeamMemberDto>,
    pub my_team_bans: Vec<i64>,
    pub their_team_bans: Vec<i64>,
    pub my_selection: Option<MySelectionDto>,
    pub incoming_swap: Option<IncomingSwapDto>,
    #[serde(default)]
    pub available_swaps: Vec<AvailableSwapDto>,
    pub allow_duplicate_picks: bool,
}

/// Flatten 2D LCU `actions` and resolve the local player's current relevant action.
pub fn resolve_local_player_action(session: &LcuChampSelectSession) -> Option<LocalPlayerActionDto> {
    let flat: Vec<&LcuAction> = session.actions.iter().flatten().collect();

    // 1. Prefer an action currently in progress for the local player.
    if let Some(active) = flat.iter().find(|a| {
        a.actor_cell_id == session.local_player_cell_id && !a.completed && a.is_in_progress
    }) {
        return Some(to_action_dto(active));
    }

    // 2. Otherwise (e.g. Planning phase), fall back to the local player's uncompleted pick action so hovering works.
    flat.iter()
        .find(|a| {
            a.actor_cell_id == session.local_player_cell_id
                && !a.completed
                && a.action_type.eq_ignore_ascii_case("pick")
        })
        .or_else(|| {
            flat.iter()
                .find(|a| a.actor_cell_id == session.local_player_cell_id && !a.completed)
        })
        .map(|a| to_action_dto(a))
}

fn to_action_dto(a: &LcuAction) -> LocalPlayerActionDto {
    LocalPlayerActionDto {
        action_id: a.id,
        action_type: a.action_type.clone(),
        is_in_progress: a.is_in_progress,
        completed: a.completed,
        champion_id: a.champion_id,
    }
}

pub fn normalize_champ_select(
    session: &LcuChampSelectSession,
    now_ms: i64,
) -> ChampSelectDto {
    normalize_champ_select_with_context(session, now_ms, None, &[])
}

pub fn normalize_champ_select_with_queue(
    session: &LcuChampSelectSession,
    now_ms: i64,
    queue: Option<&QueueMeta>,
) -> ChampSelectDto {
    normalize_champ_select_with_context(session, now_ms, queue, &[])
}

pub fn normalize_champ_select_with_context(
    session: &LcuChampSelectSession,
    now_ms: i64,
    queue: Option<&QueueMeta>,
    subset_ids: &[i64],
) -> ChampSelectDto {
    let local_player_action = resolve_local_player_action(session);

    let my_team: Vec<TeamMemberDto> = session
        .my_team
        .iter()
        .enumerate()
        .map(|(idx, m)| TeamMemberDto {
            cell_id: m.cell_id,
            display_name: format!("Ally {}", idx + 1),
            assigned_position: m.assigned_position.clone(),
            champion_id: m.champion_id,
            champion_pick_intent: m.champion_pick_intent,
            spell1_id: m.spell1_id,
            spell2_id: m.spell2_id,
            is_local_player: m.cell_id == session.local_player_cell_id,
        })
        .collect();

    let their_team: Vec<TeamMemberDto> = session
        .their_team
        .iter()
        .enumerate()
        .map(|(idx, m)| TeamMemberDto {
            cell_id: m.cell_id,
            display_name: format!("Enemy {}", idx + 1),
            assigned_position: m.assigned_position.clone(),
            champion_id: m.champion_id,
            champion_pick_intent: m.champion_pick_intent,
            spell1_id: m.spell1_id,
            spell2_id: m.spell2_id,
            is_local_player: false,
        })
        .collect();

    let my_selection = my_team
        .iter()
        .find(|m| m.is_local_player)
        .map(|m| MySelectionDto {
            spell1_id: m.spell1_id,
            spell2_id: m.spell2_id,
            champion_id: m.champion_id,
            smite_locked: !session.is_custom_game
                && m.assigned_position.eq_ignore_ascii_case("jungle")
                && (m.spell1_id == SUMMONER_SMITE_ID || m.spell2_id == SUMMONER_SMITE_ID),
        });

    let incoming_swap = resolve_incoming_swap(session, &my_team);
    let available_swaps = collect_available_swaps(session, &my_team);

    let mut bench_champion_ids: Vec<i64> = session
        .bench_champions
        .iter()
        .map(|b| b.champion_id)
        .filter(|&id| id > 0)
        .collect();
    if bench_champion_ids.is_empty() && !session.bench_champion_ids.is_empty() {
        bench_champion_ids = session
            .bench_champion_ids
            .iter()
            .copied()
            .filter(|&id| id > 0)
            .collect();
    }

    let phase_end_time_ms = if session.timer.adjusted_time_left_in_phase > 0 {
        now_ms + session.timer.adjusted_time_left_in_phase
    } else {
        now_ms
    };

    let game_mode = queue.map(|q| q.game_mode.clone()).unwrap_or_default();
    let queue_name = queue.map(|q| q.queue_name.clone()).unwrap_or_default();
    let queue_id = queue.map(|q| q.queue_id).unwrap_or(0);
    let queue_name_lower = queue_name.to_lowercase();

    let is_mayhem = game_mode.eq_ignore_ascii_case("KIWI")
        || queue_id == 2400
        || queue_name_lower.contains("mayhem")
        || queue_name_lower.contains("безум");
    let is_aram = session.bench_enabled
        || is_mayhem
        || game_mode.eq_ignore_ascii_case("ARAM")
        || matches!(queue_id, 450 | 2400 | 3270);
    let runes_enabled = !is_mayhem && !game_mode.eq_ignore_ascii_case("CHERRY");
    let rerolls_remaining = if session.allow_rerolling || session.bench_enabled {
        session.rerolls_remaining.max(0)
    } else {
        0
    };

    let personal_cards = collect_personal_aram_cards(
        session,
        subset_ids,
        &bench_champion_ids,
        is_aram,
    );

    ChampSelectDto {
        phase_name: session.timer.phase.clone(),
        phase_end_time_ms,
        bench_enabled: session.bench_enabled,
        bench_champion_ids,
        personal_cards,
        is_aram,
        is_mayhem,
        runes_enabled,
        rerolls_remaining,
        game_mode,
        queue_name,
        local_player_cell_id: session.local_player_cell_id,
        local_player_action,
        my_team,
        their_team,
        my_team_bans: session.bans.my_team_bans.clone(),
        their_team_bans: session.bans.their_team_bans.clone(),
        my_selection,
        incoming_swap,
        available_swaps,
        allow_duplicate_picks: session.allow_duplicate_picks,
    }
}

fn extract_champ_ids_from_value(val: &serde_json::Value, out: &mut Vec<i64>) {
    let Some(arr) = val.as_array() else {
        return;
    };
    for item in arr {
        if let Some(id) = item.as_i64().filter(|&id| id > 0) {
            if !out.contains(&id) {
                out.push(id);
            }
        } else if let Some(id) = item
            .get("championId")
            .and_then(|v| v.as_i64())
            .filter(|&id| id > 0)
        {
            if !out.contains(&id) {
                out.push(id);
            }
        }
    }
}

fn collect_personal_aram_cards(
    session: &LcuChampSelectSession,
    subset_ids: &[i64],
    bench_ids: &[i64],
    is_aram: bool,
) -> Vec<i64> {
    if !is_aram {
        return Vec::new();
    }
    let mut cards = Vec::new();
    for &id in subset_ids {
        if id > 0 && !cards.contains(&id) {
            cards.push(id);
        }
    }

    for (k, v) in &session.extra {
        let lower = k.to_lowercase();
        if lower.contains("card") || lower.contains("subset") || lower.contains("choice") {
            extract_champ_ids_from_value(v, &mut cards);
        }
    }
    if let Some(me) = session
        .my_team
        .iter()
        .find(|m| m.cell_id == session.local_player_cell_id)
    {
        for (k, v) in &me.extra {
            let lower = k.to_lowercase();
            if lower.contains("card") || lower.contains("subset") || lower.contains("choice") {
                extract_champ_ids_from_value(v, &mut cards);
            }
        }
    }

    cards.retain(|id| !bench_ids.contains(id));
    cards
}

fn collect_available_swaps(
    session: &LcuChampSelectSession,
    my_team: &[TeamMemberDto],
) -> Vec<AvailableSwapDto> {
    let mut out = Vec::new();
    for swap in &session.pick_order_swaps {
        if swap.cell_id == session.local_player_cell_id {
            continue;
        }
        if swap.state.eq_ignore_ascii_case("AVAILABLE") || swap.state.eq_ignore_ascii_case("SENT")
        {
            let label = my_team
                .iter()
                .find(|m| m.cell_id == swap.cell_id)
                .map(|m| m.display_name.clone())
                .unwrap_or_else(|| "Teammate".to_string());
            out.push(AvailableSwapDto {
                kind: "pickOrder".to_string(),
                id: swap.id,
                cell_id: swap.cell_id,
                target_label: label,
                state: swap.state.clone(),
            });
        }
    }
    for trade in &session.trades {
        if trade.cell_id == session.local_player_cell_id {
            continue;
        }
        if trade.state.eq_ignore_ascii_case("AVAILABLE")
            || trade.state.eq_ignore_ascii_case("SENT")
        {
            let label = my_team
                .iter()
                .find(|m| m.cell_id == trade.cell_id)
                .map(|m| m.display_name.clone())
                .unwrap_or_else(|| "Teammate".to_string());
            out.push(AvailableSwapDto {
                kind: "trade".to_string(),
                id: trade.id,
                cell_id: trade.cell_id,
                target_label: label,
                state: trade.state.clone(),
            });
        }
    }
    out
}

fn resolve_incoming_swap(
    session: &LcuChampSelectSession,
    my_team: &[TeamMemberDto],
) -> Option<IncomingSwapDto> {
    if let Some(swap) = session
        .pick_order_swaps
        .iter()
        .find(|s| s.state.eq_ignore_ascii_case("RECEIVED"))
    {
        let label = my_team
            .iter()
            .find(|m| m.cell_id == swap.cell_id)
            .map(|m| m.display_name.clone())
            .unwrap_or_else(|| "Teammate".to_string());
        return Some(IncomingSwapDto {
            kind: "pickOrder".to_string(),
            id: swap.id,
            requester_label: label,
            champion_id: None,
            state: swap.state.clone(),
        });
    }

    if let Some(trade) = session
        .trades
        .iter()
        .find(|t| t.state.eq_ignore_ascii_case("RECEIVED"))
    {
        let member = my_team.iter().find(|m| m.cell_id == trade.cell_id);
        return Some(IncomingSwapDto {
            kind: "trade".to_string(),
            id: trade.id,
            requester_label: member
                .map(|m| m.display_name.clone())
                .unwrap_or_else(|| "Teammate".to_string()),
            champion_id: member.map(|m| m.champion_id).filter(|&id| id > 0),
            state: trade.state.clone(),
        });
    }

    None
}

pub fn validate_lock_action(
    session: &LcuChampSelectSession,
    champion_id: i64,
    requested_type: &str,
) -> Result<i64, (&'static str, String)> {
    if champion_id <= 0 {
        return Err(("INVALID_ACTION", "Champion ID must be positive".to_string()));
    }

    let flat: Vec<&LcuAction> = session.actions.iter().flatten().collect();
    let action = flat
        .iter()
        .find(|a| {
            a.actor_cell_id == session.local_player_cell_id
                && !a.completed
                && a.is_in_progress
                && a.action_type.eq_ignore_ascii_case(requested_type)
        })
        .copied()
        .or_else(|| {
            flat.into_iter().find(|a| {
                a.actor_cell_id == session.local_player_cell_id
                    && !a.completed
                    && a.is_in_progress
            })
        })
        .ok_or((
            "NOT_YOUR_TURN",
            "It is not currently your turn to lock in".to_string(),
        ))?;

    if !action.action_type.eq_ignore_ascii_case(requested_type) {
        return Err((
            "NOT_YOUR_TURN",
            format!(
                "Current turn is '{}', cannot lock '{}'",
                action.action_type, requested_type
            ),
        ));
    }

    if requested_type.eq_ignore_ascii_case("ban") {
        // Simultaneous bans allow both teams to ban the same champion; block duplicate ally bans.
        if session.bans.my_team_bans.contains(&champion_id) {
            return Err((
                "INVALID_ACTION",
                "Champion is already banned by your team".to_string(),
            ));
        }
    } else if !session.allow_duplicate_picks {
        let mut unavailable: HashSet<i64> = HashSet::new();
        for b in &session.bans.my_team_bans {
            if *b > 0 {
                unavailable.insert(*b);
            }
        }
        for b in &session.bans.their_team_bans {
            if *b > 0 {
                unavailable.insert(*b);
            }
        }
        for row in &session.actions {
            for a in row {
                if a.completed
                    && a.champion_id > 0
                    && a.id != action.id
                    && a.action_type.eq_ignore_ascii_case("pick")
                {
                    unavailable.insert(a.champion_id);
                }
            }
        }
        if unavailable.contains(&champion_id) {
            return Err((
                "INVALID_ACTION",
                "Champion is already banned or picked".to_string(),
            ));
        }
    }

    Ok(action.id)
}

pub fn normalize_spell_selection(
    current_spell1: i64,
    current_spell2: i64,
    new_spell1: i64,
    new_spell2: i64,
    smite_locked: bool,
) -> Result<(i64, i64), (&'static str, String)> {
    if new_spell1 <= 0 || new_spell2 <= 0 {
        return Err((
            "INVALID_ACTION",
            "Summoner spell IDs must be positive".to_string(),
        ));
    }

    let (final1, final2) = if new_spell1 == new_spell2 {
        // User selected the spell already in the other slot: swap automatically
        if new_spell1 == current_spell1 {
            (current_spell2, current_spell1)
        } else {
            (current_spell2, current_spell1)
        }
    } else {
        (new_spell1, new_spell2)
    };

    if smite_locked && final1 != SUMMONER_SMITE_ID && final2 != SUMMONER_SMITE_ID {
        return Err((
            "INVALID_ACTION",
            "Smite cannot be removed while assigned Jungle in Draft/Ranked".to_string(),
        ));
    }

    Ok((final1, final2))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lcu::models::{LcuBans, LcuChampSelectTimer, LcuTeamMember};

    fn sample_session() -> LcuChampSelectSession {
        LcuChampSelectSession {
            local_player_cell_id: 2,
            actions: vec![
                vec![LcuAction {
                    id: 1,
                    actor_cell_id: 0,
                    champion_id: 122,
                    completed: true,
                    is_ally_action: true,
                    is_in_progress: false,
                    pick_turn: 1,
                    action_type: "ban".to_string(),
                }],
                vec![LcuAction {
                    id: 7,
                    actor_cell_id: 2,
                    champion_id: 0,
                    completed: false,
                    is_ally_action: true,
                    is_in_progress: true,
                    pick_turn: 2,
                    action_type: "pick".to_string(),
                }],
            ],
            bans: LcuBans {
                my_team_bans: vec![122],
                their_team_bans: vec![105],
                num_bans: 10,
            },
            my_team: vec![LcuTeamMember {
                cell_id: 2,
                assigned_position: "jungle".to_string(),
                spell1_id: 4,
                spell2_id: SUMMONER_SMITE_ID,
                ..Default::default()
            }],
            timer: LcuChampSelectTimer {
                adjusted_time_left_in_phase: 20_000,
                phase: "BAN_PICK".to_string(),
                ..Default::default()
            },
            ..Default::default()
        }
    }

    #[test]
    fn resolves_active_action_and_anonymizes_team() {
        let sess = sample_session();
        let dto = normalize_champ_select(&sess, 1_700_000_000_000);
        assert_eq!(dto.local_player_action.as_ref().unwrap().action_id, 7);
        assert_eq!(dto.my_team[0].display_name, "Ally 1");
        assert!(dto.my_selection.as_ref().unwrap().smite_locked);
    }

    #[test]
    fn rejects_already_banned_champion_on_lock() {
        let sess = sample_session();
        let err = validate_lock_action(&sess, 122, "pick").unwrap_err();
        assert_eq!(err.0, "INVALID_ACTION");
    }

    #[test]
    fn swaps_duplicate_spell_and_enforces_smite() {
        assert_eq!(
            normalize_spell_selection(4, 14, 14, 14, false).unwrap(),
            (14, 4)
        );
        assert!(normalize_spell_selection(4, 11, 4, 14, true).is_err());
        assert_eq!(
            normalize_spell_selection(4, 11, 11, 4, true).unwrap(),
            (11, 4)
        );
    }

    #[test]
    fn normalizes_aram_and_mayhem_with_trades() {
        let mut sess = sample_session();
        sess.actions.clear();
        sess.bench_enabled = true;
        sess.allow_rerolling = true;
        sess.rerolls_remaining = 2;
        sess.bench_champion_ids = vec![22, 81];
        sess.trades = vec![crate::lcu::models::LcuSwap {
            id: 77,
            cell_id: 0,
            state: "AVAILABLE".to_string(),
        }];
        sess.my_team.insert(
            0,
            LcuTeamMember {
                cell_id: 0,
                champion_id: 86,
                ..Default::default()
            },
        );

        let regular_aram = QueueMeta {
            queue_id: 450,
            game_mode: "ARAM".to_string(),
            queue_name: "ARAM".to_string(),
        };
        let dto_reg = normalize_champ_select_with_queue(&sess, 1_700_000_000_000, Some(&regular_aram));
        assert!(dto_reg.is_aram);
        assert!(!dto_reg.is_mayhem);
        assert!(dto_reg.runes_enabled);
        assert_eq!(dto_reg.rerolls_remaining, 2);
        assert_eq!(dto_reg.available_swaps.len(), 1);
        assert_eq!(dto_reg.available_swaps[0].kind, "trade");

        let mayhem = QueueMeta {
            queue_id: 2400,
            game_mode: "KIWI".to_string(),
            queue_name: "ARAM: Mayhem".to_string(),
        };
        let dto_mayhem = normalize_champ_select_with_queue(&sess, 1_700_000_000_000, Some(&mayhem));
        assert!(dto_mayhem.is_aram);
        assert!(dto_mayhem.is_mayhem);
        assert!(!dto_mayhem.runes_enabled);
    }
}
