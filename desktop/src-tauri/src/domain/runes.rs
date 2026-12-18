use crate::lcu::models::{LcuPerkInfo, LcuPerkStyle, LcuRunePage};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RunePageDto {
    pub id: i64,
    pub name: String,
    pub primary_style_id: i64,
    pub sub_style_id: i64,
    pub selected_perk_ids: Vec<i64>,
    pub is_editable: bool,
    pub is_active: bool,
    pub is_valid: bool,
}

impl From<&LcuRunePage> for RunePageDto {
    fn from(p: &LcuRunePage) -> Self {
        Self {
            id: p.id,
            name: p.name.clone(),
            primary_style_id: p.primary_style_id,
            sub_style_id: p.sub_style_id,
            selected_perk_ids: p.selected_perk_ids.clone(),
            is_editable: p.is_editable && !p.is_temporary,
            is_active: p.current,
            is_valid: p.is_valid,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PerkSlotDto {
    #[serde(rename = "type")]
    pub slot_type: String,
    pub perks: Vec<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PerkStyleDto {
    pub id: i64,
    pub name: String,
    pub icon_path: String,
    pub slots: Vec<PerkSlotDto>,
    pub stat_shard_rows: Vec<Vec<i64>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PerkInfoDto {
    pub id: i64,
    pub name: String,
    pub short_desc: String,
    pub icon_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PerksMetadataDto {
    pub patch_version: String,
    pub styles: Vec<PerkStyleDto>,
    pub perks: Vec<PerkInfoDto>,
}

pub fn build_perks_metadata(
    patch_version: String,
    styles: &[LcuPerkStyle],
    perks: &[LcuPerkInfo],
) -> PerksMetadataDto {
    let style_dtos = styles
        .iter()
        .map(|s| {
            let mut normal_slots = Vec::new();
            let mut stat_shard_rows = Vec::new();
            for slot in &s.slots {
                if slot.slot_type == "kStatMod" {
                    stat_shard_rows.push(slot.perks.clone());
                } else {
                    normal_slots.push(PerkSlotDto {
                        slot_type: slot.slot_type.clone(),
                        perks: slot.perks.clone(),
                    });
                }
            }
            PerkStyleDto {
                id: s.id,
                name: s.name.clone(),
                icon_path: s.icon_path.clone(),
                slots: normal_slots,
                stat_shard_rows,
            }
        })
        .collect();

    let perk_dtos = perks
        .iter()
        .map(|p| PerkInfoDto {
            id: p.id,
            name: p.name.clone(),
            short_desc: p.short_desc.clone(),
            icon_path: p.icon_path.clone(),
        })
        .collect();

    PerksMetadataDto {
        patch_version,
        styles: style_dtos,
        perks: perk_dtos,
    }
}

/// Validate the 9 selected perk IDs and style trees against live LCU styles when available.
pub fn validate_rune_selection(
    primary_style_id: i64,
    sub_style_id: i64,
    selected_perk_ids: &[i64],
    metadata: Option<&PerksMetadataDto>,
) -> Result<(), String> {
    if selected_perk_ids.len() != 9 {
        return Err(format!(
            "selectedPerkIds must contain exactly 9 IDs, got {}",
            selected_perk_ids.len()
        ));
    }

    if primary_style_id <= 0 || sub_style_id <= 0 || primary_style_id == sub_style_id {
        return Err("Primary and secondary rune styles must be distinct valid trees".to_string());
    }

    if selected_perk_ids.iter().any(|&id| id <= 0) {
        return Err("All 9 perk and stat shard IDs must be positive integers".to_string());
    }

    let Some(meta) = metadata else {
        return Ok(());
    };
    if meta.styles.is_empty() {
        return Ok(());
    }

    let primary = meta
        .styles
        .iter()
        .find(|s| s.id == primary_style_id)
        .ok_or_else(|| format!("Unknown primaryStyleId {primary_style_id}"))?;
    let sub = meta
        .styles
        .iter()
        .find(|s| s.id == sub_style_id)
        .ok_or_else(|| format!("Unknown subStyleId {sub_style_id}"))?;

    if primary.slots.len() >= 4 {
        for i in 0..4 {
            if !primary.slots[i].perks.contains(&selected_perk_ids[i]) {
                return Err(format!(
                    "Primary perk {} does not belong to slot {} of style {}",
                    selected_perk_ids[i], i, primary_style_id
                ));
            }
        }
    }

    // Secondary perks (indices 4, 5) must come from 2 different minor slots (slots 1..=3) of subStyleId
    if sub.slots.len() >= 4 {
        let mut matched_rows = HashSet::new();
        for &sec_id in &selected_perk_ids[4..6] {
            let row_idx = (1..=3)
                .find(|&r| sub.slots[r].perks.contains(&sec_id))
                .ok_or_else(|| {
                    format!("Secondary perk {sec_id} does not belong to style {sub_style_id}")
                })?;
            matched_rows.insert(row_idx);
        }
        if matched_rows.len() != 2 {
            return Err("Secondary runes must come from two different minor rows".to_string());
        }
    }

    if primary.stat_shard_rows.len() == 3 {
        for row_idx in 0..3 {
            let shard_id = selected_perk_ids[6 + row_idx];
            if !primary.stat_shard_rows[row_idx].contains(&shard_id) {
                return Err(format!(
                    "Stat shard {shard_id} is not valid in shard row {row_idx}"
                ));
            }
        }
    }

    Ok(())
}

/// Choose which editable rune page ID to delete before recreating (never deleting Riot preset pages).
pub fn choose_page_to_delete(
    pages: &[LcuRunePage],
    target_page_id: Option<i64>,
    owned_page_count: u32,
    can_add_custom_page: bool,
) -> Result<Option<i64>, String> {
    if let Some(target_id) = target_page_id {
        let target = pages
            .iter()
            .find(|p| p.id == target_id)
            .ok_or_else(|| format!("Target rune page {target_id} was not found"))?;
        if !target.is_editable || target.is_temporary {
            return Err(
                "Cannot overwrite a Riot preset or temporary rune page".to_string(),
            );
        }
        return Ok(Some(target_id));
    }

    let editable_count = pages
        .iter()
        .filter(|p| p.is_editable && !p.is_temporary)
        .count() as u32;
    if can_add_custom_page && editable_count < owned_page_count {
        return Ok(None);
    }

    // Slots full: recycle an existing editable page (never a preset!)
    if let Some(editable) = pages.iter().find(|p| p.is_editable && !p.is_temporary) {
        return Ok(Some(editable.id));
    }

    if can_add_custom_page {
        Ok(None)
    } else {
        Err("No editable rune page slots available to recycle".to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lcu::models::LcuPerkSlot;

    fn mock_metadata() -> PerksMetadataDto {
        let styles = vec![
            LcuPerkStyle {
                id: 8000,
                name: "Precision".into(),
                icon_path: "".into(),
                slots: vec![
                    LcuPerkSlot { slot_type: "kKeyStone".into(), perks: vec![8005, 8008] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![9111] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![9104] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![8014] },
                    LcuPerkSlot { slot_type: "kStatMod".into(), perks: vec![5005, 5008] },
                    LcuPerkSlot { slot_type: "kStatMod".into(), perks: vec![5008, 5010] },
                    LcuPerkSlot { slot_type: "kStatMod".into(), perks: vec![5001, 5011] },
                ],
            },
            LcuPerkStyle {
                id: 8200,
                name: "Sorcery".into(),
                icon_path: "".into(),
                slots: vec![
                    LcuPerkSlot { slot_type: "kKeyStone".into(), perks: vec![8214] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![8226, 8224] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![8210] },
                    LcuPerkSlot { slot_type: "kMixedRegularSplashable".into(), perks: vec![8237] },
                ],
            },
        ];
        build_perks_metadata("16.24.1".into(), &styles, &[])
    }

    #[test]
    fn validates_9_perks_and_stat_shards() {
        let meta = mock_metadata();
        let valid = [8005, 9111, 9104, 8014, 8226, 8210, 5005, 5008, 5001];
        assert!(validate_rune_selection(8000, 8200, &valid, Some(&meta)).is_ok());

        // Same secondary row fails
        let bad_sec = [8005, 9111, 9104, 8014, 8226, 8224, 5005, 5008, 5001];
        assert!(validate_rune_selection(8000, 8200, &bad_sec, Some(&meta)).is_err());

        // Wrong count fails
        assert!(validate_rune_selection(8000, 8200, &valid[..8], Some(&meta)).is_err());
    }

    #[test]
    fn never_deletes_preset_page() {
        let pages = vec![
            LcuRunePage { id: 1, is_editable: false, ..Default::default() },
            LcuRunePage { id: 2, is_editable: true, ..Default::default() },
        ];
        assert!(choose_page_to_delete(&pages, Some(1), 2, false).is_err());
        assert_eq!(choose_page_to_delete(&pages, Some(2), 2, false).unwrap(), Some(2));
        assert_eq!(choose_page_to_delete(&pages, None, 1, false).unwrap(), Some(2));
    }
}
