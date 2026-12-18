package com.lolremote.ui.spells

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lolremote.data.assets.DataDragonRepository
import com.lolremote.data.assets.SummonerSpellSummary
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.HextechGold

private const val SMITE_ID = 11

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummonerSpellSheet(
    spell1Id: Int,
    spell2Id: Int,
    smiteLocked: Boolean,
    isAram: Boolean,
    spells: List<SummonerSpellSummary>,
    ddragon: DataDragonRepository,
    onSelectSpells: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var activeSlot by remember { mutableIntStateOf(0) } // 0 = D, 1 = F
    val validSpells = remember(spells, isAram) {
        spells.filter { DataDragonRepository.isStandardPickableSpell(it.keyString, isAram) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Заклинания призывателя",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = HextechGold
            )

            if (smiteLocked) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Text(
                        text = "Кара (Smite) закреплена за вашей ролью лесника в режиме выбора.",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SpellSlotButton(
                    label = "Слот D",
                    spellId = spell1Id,
                    selected = activeSlot == 0,
                    ddragon = ddragon,
                    onClick = { activeSlot = 0 },
                    modifier = Modifier.weight(1f)
                )
                SpellSlotButton(
                    label = "Слот F",
                    spellId = spell2Id,
                    selected = activeSlot == 1,
                    ddragon = ddragon,
                    onClick = { activeSlot = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.heightIn(max = 280.dp)
            ) {
                items(validSpells, key = { it.id }) { spell ->
                    val replacingSmiteBlocked = smiteLocked &&
                        ((activeSlot == 0 && spell1Id == SMITE_ID && spell.id != SMITE_ID && spell2Id != SMITE_ID) ||
                            (activeSlot == 1 && spell2Id == SMITE_ID && spell.id != SMITE_ID && spell1Id != SMITE_ID))
                    val isSelected = (activeSlot == 0 && spell.id == spell1Id) ||
                        (activeSlot == 1 && spell.id == spell2Id)

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .alpha(if (replacingSmiteBlocked) 0.4f else 1f)
                            .clickable(enabled = !replacingSmiteBlocked) {
                                val (next1, next2) = if (activeSlot == 0) {
                                    if (spell.id == spell2Id) spell2Id to spell1Id else spell.id to spell2Id
                                } else {
                                    if (spell.id == spell1Id) spell2Id to spell1Id else spell1Id to spell.id
                                }
                                onSelectSpells(next1, next2)
                                onDismiss()
                            }
                            .padding(6.dp)
                    ) {
                        AsyncImage(
                            model = ddragon.spellIconUrl(spell.id),
                            contentDescription = spell.name,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) HextechGold else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(8.dp)
                                )
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = spell.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpellSlotButton(
    label: String,
    spellId: Int,
    selected: Boolean,
    ddragon: DataDragonRepository,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = androidx.compose.foundation.BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) ArcaneBlue else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AsyncImage(
                model = ddragon.spellIconUrl(spellId),
                contentDescription = label,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(6.dp))
            )
            Text(label, fontWeight = FontWeight.SemiBold)
        }
    }
}
