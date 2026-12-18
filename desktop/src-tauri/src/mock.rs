use crate::domain::champ_select::QueueMeta;
use crate::domain::runes::{build_perks_metadata, PerksMetadataDto};
use crate::domain::state::ActionError;
use crate::lcu::models::{
    LcuAction, LcuBans, LcuChampSelectSession, LcuChampSelectTimer, LcuPerkInfo, LcuPerkSlot,
    LcuPerkStyle, LcuReadyCheck, LcuRunePage, LcuSwap, LcuTeamMember,
};

#[derive(Debug, Clone)]
pub struct MockLcuState {
    pub gameflow_phase: String,
    pub gameflow_queue: Option<QueueMeta>,
    pub ready_check: Option<LcuReadyCheck>,
    pub champ_select: Option<LcuChampSelectSession>,
    pub rune_pages: Vec<LcuRunePage>,
    pub current_rune_page_id: Option<i64>,
    pub pickable_champion_ids: Vec<i64>,
    pub bannable_champion_ids: Vec<i64>,
    pub subset_champion_ids: Vec<i64>,
    pub perks_metadata: PerksMetadataDto,
    next_page_id: i64,
}

impl MockLcuState {
    pub fn new() -> Self {
        let styles = vec![
            LcuPerkStyle {
                id: 8000,
                name: "Precision".into(),
                icon_path: "/lol-game-data/assets/v1/perk-images/Styles/7201_Precision.png".into(),
                slots: vec![
                    LcuPerkSlot {
                        slot_type: "kKeyStone".into(),
                        perks: vec![8005, 8008, 8021, 8010],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![9101, 9111, 8009],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![9104, 9105, 9103],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![8014, 8017, 8299],
                    },
                    LcuPerkSlot {
                        slot_type: "kStatMod".into(),
                        perks: vec![5008, 5005, 5007],
                    },
                    LcuPerkSlot {
                        slot_type: "kStatMod".into(),
                        perks: vec![5008, 5010, 5001],
                    },
                    LcuPerkSlot {
                        slot_type: "kStatMod".into(),
                        perks: vec![5011, 5013, 5001],
                    },
                ],
            },
            LcuPerkStyle {
                id: 8200,
                name: "Sorcery".into(),
                icon_path: "/lol-game-data/assets/v1/perk-images/Styles/7202_Sorcery.png".into(),
                slots: vec![
                    LcuPerkSlot {
                        slot_type: "kKeyStone".into(),
                        perks: vec![8214, 8229, 8230],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![8224, 8226, 8275],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![8210, 8234, 8233],
                    },
                    LcuPerkSlot {
                        slot_type: "kMixedRegularSplashable".into(),
                        perks: vec![8237, 8232, 8236],
                    },
                ],
            },
        ];

        let perks = vec![
            LcuPerkInfo { id: 8005, name: "Решительное наступление".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/PressTheAttack/PressTheAttack.png".into() },
            LcuPerkInfo { id: 8008, name: "Смертельный темп".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/LethalTempo/LethalTempoTemp.png".into() },
            LcuPerkInfo { id: 8021, name: "Искусное лавирование".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/FleetFootwork/FleetFootwork.png".into() },
            LcuPerkInfo { id: 8010, name: "Завоеватель".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/Conqueror/Conqueror.png".into() },
            LcuPerkInfo { id: 9101, name: "Поглощение жизни".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/AbsorbLife/AbsorbLife.png".into() },
            LcuPerkInfo { id: 9111, name: "Триумф".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/Triumph.png".into() },
            LcuPerkInfo { id: 8009, name: "Присутствие духа".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/PresenceOfMind/PresenceOfMind.png".into() },
            LcuPerkInfo { id: 9104, name: "Легенда: рвение".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/LegendAlacrity/LegendAlacrity.png".into() },
            LcuPerkInfo { id: 9105, name: "Легенда: ускорение".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/LegendHaste/LegendHaste.png".into() },
            LcuPerkInfo { id: 9103, name: "Легенда: родословная".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/LegendBloodline/LegendBloodline.png".into() },
            LcuPerkInfo { id: 8014, name: "Удар милосердия".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/CoupDeGrace/CoupDeGrace.png".into() },
            LcuPerkInfo { id: 8017, name: "Реванш".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Precision/CutDown/CutDown.png".into() },
            LcuPerkInfo { id: 8299, name: "Последний рубеж".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/LastStand/LastStand.png".into() },
            LcuPerkInfo { id: 8214, name: "Призыв Пушинки".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/SummonAery/SummonAery.png".into() },
            LcuPerkInfo { id: 8229, name: "Магическая комета".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/ArcaneComet/ArcaneComet.png".into() },
            LcuPerkInfo { id: 8230, name: "Фазовый рывок".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/PhaseRush/PhaseRush.png".into() },
            LcuPerkInfo { id: 8224, name: "Сфера уничтожения".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/NullifyingOrb/Pokeshield.png".into() },
            LcuPerkInfo { id: 8226, name: "Поток маны".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/ManaflowBand/ManaflowBand.png".into() },
            LcuPerkInfo { id: 8275, name: "Сияющий плащ".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/NimbusCloak/6361.png".into() },
            LcuPerkInfo { id: 8210, name: "Превосходство".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/Transcendence/Transcendence.png".into() },
            LcuPerkInfo { id: 8234, name: "Быстрота".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/Celerity/CelerityTemp.png".into() },
            LcuPerkInfo { id: 8233, name: "Абсолютная концентрация".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/AbsoluteFocus/AbsoluteFocus.png".into() },
            LcuPerkInfo { id: 8237, name: "Ожог".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/Scorch/Scorch.png".into() },
            LcuPerkInfo { id: 8232, name: "Хождение по воде".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/Waterwalking/Waterwalking.png".into() },
            LcuPerkInfo { id: 8236, name: "Надвигающаяся буря".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/Styles/Sorcery/GatheringStorm/GatheringStorm.png".into() },
            LcuPerkInfo { id: 5005, name: "Скорость атаки".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsAttackSpeedIcon.png".into() },
            LcuPerkInfo { id: 5007, name: "Ускорение умений".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsCDRScalingIcon.png".into() },
            LcuPerkInfo { id: 5008, name: "Адаптивная сила".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsAdaptiveForceIcon.png".into() },
            LcuPerkInfo { id: 5010, name: "Скорость передвижения".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsMovementSpeedIcon.png".into() },
            LcuPerkInfo { id: 5011, name: "Здоровье".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsHealthScalingIcon.png".into() },
            LcuPerkInfo { id: 5013, name: "Стойкость".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsTenacityIcon.png".into() },
            LcuPerkInfo { id: 5001, name: "Масштабирование от здоровья".into(), short_desc: "".into(), icon_path: "/lol-game-data/assets/v1/perk-images/StatMods/StatModsHealthPlusIcon.png".into() },
        ];

        let perks_metadata = build_perks_metadata("mock".into(), &styles, &perks);

        let initial_pages = vec![
            LcuRunePage {
                id: 1001,
                name: "Mock Editable Page".into(),
                primary_style_id: 8000,
                sub_style_id: 8200,
                selected_perk_ids: vec![8005, 9111, 9104, 8014, 8226, 8210, 5005, 5008, 5001],
                is_editable: true,
                is_active: true,
                is_valid: true,
                is_temporary: false,
                current: true,
            },
            LcuRunePage {
                id: 9001,
                name: "Precision: The Colossus (Preset)".into(),
                primary_style_id: 8000,
                sub_style_id: 8200,
                selected_perk_ids: vec![8010, 9111, 9104, 8014, 8226, 8210, 5005, 5008, 5001],
                is_editable: false,
                is_active: true,
                is_valid: true,
                is_temporary: false,
                current: false,
            },
            LcuRunePage {
                id: -101,
                name: "Рекомендованная: Ясуо".into(),
                primary_style_id: 8000,
                sub_style_id: 8200,
                selected_perk_ids: vec![8008, 9111, 9104, 8299, 8226, 8210, 5005, 5008, 5001],
                is_editable: false,
                is_active: true,
                is_valid: true,
                is_temporary: true,
                current: false,
            },
        ];

        Self {
            gameflow_phase: "Lobby".to_string(),
            gameflow_queue: None,
            ready_check: None,
            champ_select: None,
            rune_pages: initial_pages,
            current_rune_page_id: Some(1001),
            pickable_champion_ids: vec![1, 22, 64, 81, 86, 103, 157, 222, 238, 412, 777],
            bannable_champion_ids: vec![1, 22, 64, 81, 86, 103, 105, 122, 157, 222, 238, 412, 777],
            subset_champion_ids: Vec::new(),
            perks_metadata,
            next_page_id: 1002,
        }
    }

    pub fn set_phase(&mut self, phase: &str) -> Result<(), String> {
        match phase {
            "Lobby" | "Matchmaking" => {
                self.gameflow_phase = phase.to_string();
                self.ready_check = None;
                self.champ_select = None;
            }
            "ReadyCheck" => {
                self.gameflow_phase = "ReadyCheck".to_string();
                self.ready_check = Some(LcuReadyCheck {
                    state: "InProgress".to_string(),
                    player_response: "None".to_string(),
                    timer: 12.0,
                    dodge_warning: "None".to_string(),
                });
                self.champ_select = None;
            }
            "ChampSelectPlanning" | "ChampSelect" => {
                self.enter_champ_select("PLANNING");
            }
            "ChampSelectBan" => {
                self.enter_champ_select("BAN_PICK_BAN");
            }
            "ChampSelectPick" => {
                self.enter_champ_select("BAN_PICK_PICK");
            }
            "ChampSelectFinalization" => {
                self.gameflow_queue = Some(QueueMeta {
                    queue_id: 420,
                    game_mode: "CLASSIC".to_string(),
                    queue_name: "Ranked Solo/Duo".to_string(),
                });
                self.enter_champ_select("FINALIZATION");
            }
            "ChampSelectAram" => {
                self.gameflow_queue = Some(QueueMeta {
                    queue_id: 450,
                    game_mode: "ARAM".to_string(),
                    queue_name: "ARAM".to_string(),
                });
                self.enter_champ_select("ARAM");
            }
            "ChampSelectMayhem" => {
                self.gameflow_queue = Some(QueueMeta {
                    queue_id: 2400,
                    game_mode: "KIWI".to_string(),
                    queue_name: "ARAM: Mayhem".to_string(),
                });
                self.enter_champ_select("MAYHEM");
            }
            "InProgress" | "Loading" => {
                self.gameflow_phase = phase.to_string();
                self.ready_check = None;
            }
            _ => return Err(format!("Unknown mock phase '{phase}'")),
        }
        Ok(())
    }

    fn enter_champ_select(&mut self, mode: &str) {
        self.gameflow_phase = "ChampSelect".to_string();
        self.ready_check = None;

        let is_aram_mode = matches!(mode, "ARAM" | "MAYHEM");
        let (phase_label, ban_in_progress, ban_done, pick_in_progress, pick_done) = match mode {
            "PLANNING" => ("PLANNING", false, false, false, false),
            "BAN_PICK_BAN" => ("BAN_PICK", true, false, false, false),
            "BAN_PICK_PICK" => ("BAN_PICK", false, true, true, false),
            "FINALIZATION" | "ARAM" | "MAYHEM" => ("FINALIZATION", false, true, false, true),
            _ => ("BAN_PICK", true, false, false, false),
        };

        let sample_trades = if matches!(mode, "FINALIZATION" | "ARAM" | "MAYHEM") {
            vec![LcuSwap {
                id: 77,
                cell_id: 0,
                state: "AVAILABLE".to_string(),
            }]
        } else {
            vec![]
        };

        self.subset_champion_ids = if is_aram_mode {
            vec![157, 103]
        } else {
            Vec::new()
        };

        self.champ_select = Some(LcuChampSelectSession {
            local_player_cell_id: 2,
            actions: if is_aram_mode {
                vec![]
            } else {
                vec![
                    vec![LcuAction {
                        id: 101,
                        actor_cell_id: 2,
                        champion_id: if ban_done { 105 } else { 0 },
                        completed: ban_done,
                        is_ally_action: true,
                        is_in_progress: ban_in_progress,
                        pick_turn: 1,
                        action_type: "ban".to_string(),
                    }],
                    vec![LcuAction {
                        id: 201,
                        actor_cell_id: 2,
                        champion_id: if pick_done { 157 } else { 0 },
                        completed: pick_done,
                        is_ally_action: true,
                        is_in_progress: pick_in_progress,
                        pick_turn: 2,
                        action_type: "pick".to_string(),
                    }],
                ]
            },
            bans: LcuBans {
                my_team_bans: if is_aram_mode || !ban_done { vec![] } else { vec![105] },
                their_team_bans: if is_aram_mode { vec![] } else { vec![122] },
                num_bans: if is_aram_mode { 0 } else { 10 },
            },
            bench_enabled: is_aram_mode,
            bench_champions: vec![],
            bench_champion_ids: if is_aram_mode {
                vec![22, 81, 412, 222]
            } else {
                vec![]
            },
            my_team: vec![
                LcuTeamMember {
                    cell_id: 0,
                    champion_id: 86,
                    assigned_position: if is_aram_mode { String::new() } else { "top".to_string() },
                    spell1_id: 4,
                    spell2_id: if is_aram_mode { 32 } else { 12 },
                    team: 1,
                    ..Default::default()
                },
                LcuTeamMember {
                    cell_id: 1,
                    champion_id: 64,
                    assigned_position: if is_aram_mode { String::new() } else { "jungle".to_string() },
                    spell1_id: 4,
                    spell2_id: if is_aram_mode { 32 } else { 11 },
                    team: 1,
                    ..Default::default()
                },
                LcuTeamMember {
                    cell_id: 2,
                    champion_id: if pick_done { 157 } else { 0 },
                    assigned_position: if is_aram_mode { String::new() } else { "middle".to_string() },
                    spell1_id: 4,
                    spell2_id: if is_aram_mode { 32 } else { 14 },
                    team: 1,
                    ..Default::default()
                },
            ],
            their_team: vec![LcuTeamMember {
                cell_id: 5,
                champion_id: 238,
                team: 2,
                ..Default::default()
            }],
            timer: LcuChampSelectTimer {
                adjusted_time_left_in_phase: 28_000,
                internal_now_in_epoch_ms: 0,
                is_infinite: false,
                phase: phase_label.to_string(),
                total_time_in_phase: 30_000,
            },
            pick_order_swaps: if is_aram_mode {
                vec![]
            } else {
                vec![
                    LcuSwap {
                        id: 55,
                        cell_id: 0,
                        state: "RECEIVED".to_string(),
                    },
                    LcuSwap {
                        id: 56,
                        cell_id: 1,
                        state: "AVAILABLE".to_string(),
                    },
                ]
            },
            trades: sample_trades,
            allow_duplicate_picks: false,
            allow_subset_champion_picks: is_aram_mode,
            allow_rerolling: is_aram_mode,
            rerolls_remaining: if is_aram_mode { 2 } else { 0 },
            is_custom_game: false,
            ..Default::default()
        });
    }

    pub fn handle_ready_check(&mut self, accept: bool) {
        if let Some(rc) = &mut self.ready_check {
            rc.player_response = if accept {
                "Accepted".to_string()
            } else {
                "Declined".to_string()
            };
        }
        if accept {
            self.enter_champ_select("BAN_PICK_BAN");
        } else {
            self.gameflow_phase = "Lobby".to_string();
            self.ready_check = None;
        }
    }

    pub fn handle_hover(&mut self, action_id: i64, champion_id: i64) -> Result<(), ActionError> {
        let Some(sess) = &mut self.champ_select else {
            return Err(ActionError::conflict("NOT_YOUR_TURN", "No active session"));
        };
        let mut is_pick = false;
        for row in &mut sess.actions {
            for a in row {
                if a.id == action_id {
                    a.champion_id = champion_id;
                    is_pick = a.action_type.eq_ignore_ascii_case("pick");
                }
            }
        }
        if is_pick {
            if let Some(me) = sess
                .my_team
                .iter_mut()
                .find(|m| m.cell_id == sess.local_player_cell_id)
            {
                me.champion_pick_intent = champion_id;
            }
        }
        Ok(())
    }

    pub fn handle_lock(&mut self, action_id: i64, champion_id: i64) -> Result<(), ActionError> {
        let Some(sess) = &mut self.champ_select else {
            return Err(ActionError::conflict("NOT_YOUR_TURN", "No active session"));
        };
        let mut locked_type = String::new();
        for row in &mut sess.actions {
            for a in row {
                if a.id == action_id {
                    a.champion_id = champion_id;
                    a.completed = true;
                    a.is_in_progress = false;
                    locked_type = a.action_type.clone();
                }
            }
        }

        if locked_type == "ban" {
            sess.bans.my_team_bans.push(champion_id);
            for row in &mut sess.actions {
                for a in row {
                    if a.actor_cell_id == sess.local_player_cell_id && a.action_type == "pick" {
                        a.is_in_progress = true;
                    }
                }
            }
            sess.timer.phase = "BAN_PICK".to_string();
            sess.timer.adjusted_time_left_in_phase = 28_000;
        } else if locked_type == "pick" {
            if let Some(me) = sess
                .my_team
                .iter_mut()
                .find(|m| m.cell_id == sess.local_player_cell_id)
            {
                me.champion_id = champion_id;
            }
            sess.timer.phase = "FINALIZATION".to_string();
            sess.timer.adjusted_time_left_in_phase = 20_000;
        }
        Ok(())
    }

    pub fn handle_spells(&mut self, spell1_id: i64, spell2_id: i64) {
        if let Some(sess) = &mut self.champ_select {
            if let Some(me) = sess
                .my_team
                .iter_mut()
                .find(|m| m.cell_id == sess.local_player_cell_id)
            {
                me.spell1_id = spell1_id;
                me.spell2_id = spell2_id;
            }
        }
    }

    pub fn handle_swap(&mut self, kind: &str, id: i64, action: &str) -> Result<(), ActionError> {
        let Some(sess) = &mut self.champ_select else {
            return Err(ActionError::conflict("NOT_YOUR_TURN", "No active session"));
        };
        let list = if kind == "pickOrder" {
            &mut sess.pick_order_swaps
        } else {
            &mut sess.trades
        };
        if let Some(item) = list.iter_mut().find(|s| s.id == id) {
            item.state = match action {
                "accept" => "ACCEPTED",
                "decline" => "DECLINED",
                "request" => "SENT",
                "cancel" => "AVAILABLE",
                _ => "AVAILABLE",
            }
            .to_string();
            Ok(())
        } else {
            Err(ActionError::bad_request("INVALID_ACTION", "Swap not found"))
        }
    }

    pub fn handle_bench_swap(&mut self, champion_id: i64) -> Result<(), ActionError> {
        let Some(sess) = &mut self.champ_select else {
            return Err(ActionError::conflict("NOT_YOUR_TURN", "No active session"));
        };
        if !sess.bench_enabled {
            return Err(ActionError::bad_request(
                "INVALID_ACTION",
                "ARAM bench is not enabled",
            ));
        }
        if !sess
            .bench_champions
            .iter()
            .any(|b| b.champion_id == champion_id)
            && !sess.bench_champion_ids.contains(&champion_id)
            && !self.subset_champion_ids.contains(&champion_id)
        {
            return Err(ActionError::bad_request(
                "INVALID_ACTION",
                "Champion is not available on the ARAM bench or cards",
            ));
        }
        if let Some(me) = sess
            .my_team
            .iter_mut()
            .find(|m| m.cell_id == sess.local_player_cell_id)
        {
            let prev = me.champion_id;
            me.champion_id = champion_id;
            sess.bench_champions
                .retain(|b| b.champion_id != champion_id);
            sess.bench_champion_ids.retain(|&id| id != champion_id);
            if prev > 0 {
                sess.bench_champion_ids.push(prev);
            }
        }
        Ok(())
    }

    pub fn handle_reroll(&mut self) -> Result<(), ActionError> {
        let pickable = self.pickable_champion_ids.clone();
        let Some(sess) = &mut self.champ_select else {
            return Err(ActionError::conflict("NOT_YOUR_TURN", "No active session"));
        };
        if sess.rerolls_remaining <= 0 {
            return Err(ActionError::bad_request(
                "INVALID_ACTION",
                "No rerolls remaining",
            ));
        }
        sess.rerolls_remaining -= 1;
        if let Some(me) = sess
            .my_team
            .iter_mut()
            .find(|m| m.cell_id == sess.local_player_cell_id)
        {
            let prev = me.champion_id;
            if let Some(&next_champ) = pickable
                .iter()
                .find(|&&id| id != prev && !sess.bench_champion_ids.contains(&id))
            {
                me.champion_id = next_champ;
            }
            if prev > 0 && !sess.bench_champion_ids.contains(&prev) {
                sess.bench_champion_ids.push(prev);
            }
        }
        Ok(())
    }

    pub fn handle_select_rune_page(&mut self, page_id: i64) -> Result<(), ActionError> {
        if !self.rune_pages.iter().any(|p| p.id == page_id) {
            return Err(ActionError::bad_request(
                "INVALID_RUNES",
                "Rune page not found",
            ));
        }
        for p in &mut self.rune_pages {
            let active = p.id == page_id;
            p.is_active = active;
            p.current = active;
        }
        self.current_rune_page_id = Some(page_id);
        Ok(())
    }

    pub fn handle_apply_rune_page(
        &mut self,
        delete_id: Option<i64>,
        name: &str,
        primary_style_id: i64,
        sub_style_id: i64,
        selected_perk_ids: &[i64],
    ) -> i64 {
        if let Some(id) = delete_id {
            self.rune_pages.retain(|p| p.id != id);
        }
        for p in &mut self.rune_pages {
            p.is_active = false;
            p.current = false;
        }
        let new_id = self.next_page_id;
        self.next_page_id += 1;
        self.rune_pages.push(LcuRunePage {
            id: new_id,
            name: name.to_string(),
            primary_style_id,
            sub_style_id,
            selected_perk_ids: selected_perk_ids.to_vec(),
            is_editable: true,
            is_active: true,
            is_valid: true,
            is_temporary: false,
            current: true,
        });
        self.current_rune_page_id = Some(new_id);
        new_id
    }
}
