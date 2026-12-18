package com.lolremote.ui.champselect

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lolremote.data.assets.ChampionSummary
import com.lolremote.data.assets.DataDragonRepository
import com.lolremote.data.protocol.AvailableSwapDto
import com.lolremote.data.protocol.ChampSelectDto
import com.lolremote.data.protocol.RunePageDto
import com.lolremote.data.protocol.TeamMemberDto
import com.lolremote.ui.spells.SummonerSpellSheet
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.CrimsonRed
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.max

private enum class ChampFilter(val label: String, val lane: String?) {
    ALL("Все", null),
    OWNED("Доступные", null),
    TOP("Топ", "TOP"),
    JUNGLE("Лес", "JUNGLE"),
    MIDDLE("Мид", "MIDDLE"),
    BOTTOM("Бот", "BOTTOM"),
    SUPPORT("Поддержка", "UTILITY")
}

@Composable
fun ChampSelectScreen(
    champSelect: ChampSelectDto,
    champions: List<ChampionSummary>,
    spells: List<com.lolremote.data.assets.SummonerSpellSummary>,
    pickableIds: List<Int>,
    bannableIds: List<Int>,
    runePages: List<RunePageDto>,
    currentRunePageId: Long?,
    clockOffsetMs: Long,
    ddragon: DataDragonRepository,
    lastError: String?,
    busy: Boolean,
    onHoverChampion: (Int) -> Unit,
    onLockChampion: (Int, String) -> Unit,
    onUpdateSpells: (Int, Int) -> Unit,
    onRespondSwap: (String, Long, String) -> Unit,
    onBenchSwap: (Int) -> Unit,
    onReroll: () -> Unit = {},
    onOpenRunes: () -> Unit,
    onDismissError: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(ChampFilter.ALL) }
    var draftBoardExpanded by remember { mutableStateOf(true) }
    var showSpellSheet by remember { mutableStateOf(false) }

    val localAction = champSelect.localPlayerAction
    val isMyTurn = localAction != null && localAction.isInProgress && !localAction.completed
    val isBanTurn = localAction?.type.equals("ban", ignoreCase = true) && isMyTurn

    var selectedChampId by remember(localAction?.actionId, localAction?.championId) {
        mutableIntStateOf(localAction?.championId ?: 0)
    }

    // Haptic buzz when turn starts
    LaunchedEffect(localAction?.actionId, isMyTurn) {
        if (isMyTurn) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    // Live countdown synced via serverTimeMs offset
    var remainingMs by remember(champSelect.phaseEndTimeMs) {
        mutableLongStateOf(
            max(0L, champSelect.phaseEndTimeMs - (System.currentTimeMillis() + clockOffsetMs))
        )
    }
    LaunchedEffect(champSelect.phaseEndTimeMs, clockOffsetMs) {
        while (true) {
            val serverNow = System.currentTimeMillis() + clockOffsetMs
            remainingMs = max(0L, champSelect.phaseEndTimeMs - serverNow)
            if (remainingMs == 0L) break
            delay(250L)
        }
    }

    val unavailableIds = remember(champSelect) {
        if (champSelect.allowDuplicatePicks) {
            emptySet()
        } else {
            buildSet {
                addAll(champSelect.myTeamBans.filter { it > 0 })
                addAll(champSelect.theirTeamBans.filter { it > 0 })
                champSelect.myTeam.forEach { if (it.championId > 0) add(it.championId) }
                champSelect.theirTeam.forEach { if (it.championId > 0) add(it.championId) }
            }
        }
    }

    val pickableSet = remember(pickableIds) { pickableIds.toSet() }
    val bannableSet = remember(bannableIds) { bannableIds.toSet() }

    val filteredChamps = remember(champions, searchQuery, activeFilter, isBanTurn, pickableSet, bannableSet) {
        val allowedSet = if (isBanTurn) bannableSet else pickableSet
        val q = searchQuery.trim()
        champions.filter { champ ->
            val matchesSearch = q.isBlank() ||
                champ.name.contains(q, ignoreCase = true) ||
                champ.nameEn.contains(q, ignoreCase = true) ||
                champ.keyString.contains(q, ignoreCase = true)
            val matchesOwned = when {
                activeFilter == ChampFilter.ALL -> !isBanTurn || bannableSet.isEmpty() || champ.id in bannableSet
                activeFilter == ChampFilter.OWNED -> pickableSet.isEmpty() || champ.id in pickableSet
                allowedSet.isNotEmpty() -> champ.id in allowedSet
                else -> true
            }
            val matchesLane = activeFilter.lane == null || activeFilter.lane in champ.lanes
            matchesSearch && matchesOwned && matchesLane
        }
    }

    val selectedChamp = champions.firstOrNull { it.id == selectedChampId }
    val champById = remember(champions) { champions.associateBy { it.id } }
    val activeRunePage = runePages.firstOrNull { it.id == currentRunePageId }
        ?: runePages.firstOrNull { it.isActive }
    val mySpells = champSelect.mySelection
    val isAramMode = champSelect.isAram || champSelect.benchEnabled
    val isMayhem = champSelect.isMayhem
    val runesEnabled = champSelect.runesEnabled && !isMayhem
    val myMember = champSelect.myTeam.firstOrNull { it.isLocalPlayer }
    val myChampionId = (myMember?.championId ?: 0).takeIf { it > 0 }
        ?: (myMember?.championPickIntent ?: 0).takeIf { it > 0 }
        ?: (mySpells?.championId ?: 0)
    val myChampion = champById[myChampionId]
    val aramPersonalCards = remember(
        champSelect.personalCards,
        pickableIds,
        champSelect.benchChampionIds,
        isAramMode
    ) {
        if (!isAramMode) emptyList()
        else if (champSelect.personalCards.isNotEmpty()) {
            champSelect.personalCards.filter { it > 0 && it !in champSelect.benchChampionIds }
        } else {
            val cards = pickableIds.filter {
                it > 0 && it !in champSelect.benchChampionIds
            }
            if (cards.size in 1..10) cards else emptyList()
        }
    }
    var swapPickerTarget by remember {
        mutableStateOf<Pair<TeamMemberDto, List<AvailableSwapDto>>?>(null)
    }

    Scaffold(
        bottomBar = {
            Surface(tonalElevation = 6.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isAramMode && isMyTurn && selectedChamp != null) {
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLockChampion(
                                    selectedChamp.id,
                                    if (isBanTurn) "ban" else "pick"
                                )
                            },
                            enabled = !busy && selectedChamp.id !in unavailableIds,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isBanTurn) CrimsonRed else EmeraldGreen,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = if (isBanTurn) {
                                    "ЗАБАНИТЬ: ${selectedChamp.name.uppercase()}"
                                } else {
                                    "ПОДТВЕРДИТЬ: ${selectedChamp.name.uppercase()}"
                                },
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { showSpellSheet = true },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AsyncImage(
                                    model = ddragon.spellIconUrl(mySpells?.spell1Id ?: 4),
                                    contentDescription = "Spell D",
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                                AsyncImage(
                                    model = ddragon.spellIconUrl(mySpells?.spell2Id ?: 14),
                                    contentDescription = "Spell F",
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                                Text("Заклинания", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (runesEnabled) {
                            Surface(
                                onClick = onOpenRunes,
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = activeRunePage?.name ?: "Руны",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = "Изм.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = HextechGold
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "Без рун • Mayhem",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Phase & Countdown Header
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isMyTurn) ArcaneBlue.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (isMyTurn) 1.5.dp else 1.dp,
                    color = if (isMyTurn) ArcaneBlue else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = when {
                                isMayhem -> "ARAM: БЕЗУМИЕ"
                                isAramMode -> "ARAM"
                                isMyTurn -> if (isBanTurn) "ВАШ ХОД: БАН" else "ВАШ ХОД: ВЫБОР"
                                else -> when (champSelect.phaseName) {
                                    "PLANNING" -> "ПЛАНИРОВАНИЕ"
                                    "BAN_PICK" -> "БАНЫ И ПИКИ"
                                    "FINALIZATION" -> "ПОДГОТОВКА"
                                    "GAME_STARTING" -> "ЗАПУСК ИГРЫ"
                                    else -> champSelect.phaseName.ifBlank { "ВЫБОР ЧЕМПИОНА" }
                                }
                            },
                            fontWeight = FontWeight.Bold,
                            color = if (isMyTurn || isAramMode) HextechGold else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (champSelect.queueName.isNotBlank()) {
                                "${champSelect.queueName} • ${champSelect.phaseName}"
                            } else {
                                "Фаза: ${champSelect.phaseName}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${ceil(remainingMs / 1000.0).toInt()}с",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (remainingMs <= 7000L) CrimsonRed else HextechGold
                    )
                }
            }

            if (lastError != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.clickable { onDismissError() }
                ) {
                    Text(
                        text = lastError,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            // Incoming Trade / Pick-Order Swap Banner
            champSelect.incomingSwap?.let { swap ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val offerChampId = swap.championId ?: 0
                        if (offerChampId > 0) {
                            AsyncImage(
                                model = ddragon.championIconUrl(offerChampId),
                                contentDescription = champById[offerChampId]?.name,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(1.dp, HextechGold, RoundedCornerShape(6.dp))
                            )
                        }
                        val offerChampName = if (offerChampId > 0) {
                            champById[offerChampId]?.name?.let { " ($it)" }.orEmpty()
                        } else {
                            ""
                        }
                        Text(
                            text = "${swap.requesterLabel} предлагает ${
                                if (swap.kind == "pickOrder") "обмен очередью пика"
                                else "обмен чемпионами$offerChampName"
                            }",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { onRespondSwap(swap.kind, swap.id, "accept") },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Принять", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = { onRespondSwap(swap.kind, swap.id, "decline") },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Отклонить", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // Bans Bar
            if (champSelect.myTeamBans.isNotEmpty() || champSelect.theirTeamBans.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    BansRow("Баны союзников", champSelect.myTeamBans, ddragon)
                    BansRow("Баны врагов", champSelect.theirTeamBans, ddragon)
                }
            }

            // Collapsible 5v5 Draft Board (Strictly Anonymized Ally 1..5 / Enemy 1..5)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { draftBoardExpanded = !draftBoardExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Команды (${champSelect.myTeam.size} на ${champSelect.theirTeam.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = if (draftBoardExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null
                        )
                    }
                    if (draftBoardExpanded) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TeamColumn(
                                members = champSelect.myTeam,
                                champById = champById,
                                ddragon = ddragon,
                                availableSwaps = champSelect.availableSwaps,
                                busy = busy,
                                onOpenSwapChooser = { member, swaps ->
                                    swapPickerTarget = member to swaps
                                },
                                onRespondSwap = onRespondSwap,
                                modifier = Modifier.weight(1f)
                            )
                            TeamColumn(
                                members = champSelect.theirTeam,
                                champById = champById,
                                ddragon = ddragon,
                                availableSwaps = emptyList(),
                                busy = busy,
                                onOpenSwapChooser = null,
                                onRespondSwap = null,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (isAramMode) {
                // ARAM Hero Card (My Champion + Reroll button)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, HextechGold.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AsyncImage(
                            model = if (myChampionId > 0) ddragon.championIconUrl(myChampionId) else null,
                            contentDescription = myChampion?.name,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.5.dp, HextechGold, RoundedCornerShape(8.dp))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ваш чемпион",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = myChampion?.name ?: if (myChampionId > 0) "#$myChampionId" else "Загрузка...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isMayhem) {
                                Text(
                                    text = "Режим с аугментами (без рун)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ArcaneBlue
                                )
                            }
                        }
                        if (champSelect.rerollsRemaining > 0) {
                            FilledTonalButton(
                                enabled = !busy,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onReroll()
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Casino,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Реролл (${champSelect.rerollsRemaining})")
                            }
                        }
                    }
                }

                if (aramPersonalCards.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ArcaneBlue.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Ваши карты (${aramPersonalCards.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = ArcaneBlue
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(aramPersonalCards, key = { it }) { cardId ->
                                    val cardChamp = champById[cardId]
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .width(66.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = !busy) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onBenchSwap(cardId)
                                            }
                                            .padding(2.dp)
                                    ) {
                                        AsyncImage(
                                            model = ddragon.championIconUrl(cardId),
                                            contentDescription = cardChamp?.name ?: "Card $cardId",
                                            modifier = Modifier
                                                .size(54.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(1.5.dp, ArcaneBlue, RoundedCornerShape(8.dp))
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = cardChamp?.name ?: "#$cardId",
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

                // ARAM Bench Grid
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Скамейка запасных ARAM (${champSelect.benchChampionIds.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = HextechGold
                        )
                        if (champSelect.benchChampionIds.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Скамейка пока пуста — доступные для замены чемпионы появятся здесь после реролла или обмена.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(4),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(champSelect.benchChampionIds, key = { it }) { champId ->
                                    val benchChamp = champById[champId]
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = !busy) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onBenchSwap(champId)
                                            }
                                            .padding(4.dp)
                                    ) {
                                        AsyncImage(
                                            model = ddragon.championIconUrl(champId),
                                            contentDescription = benchChamp?.name ?: "Bench $champId",
                                            modifier = Modifier
                                                .size(58.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(1.5.dp, HextechGold, RoundedCornerShape(8.dp))
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = benchChamp?.name ?: "#$champId",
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
            } else {
                // Search & Filter Chips (Summoner's Rift / Draft)
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Поиск чемпиона...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ChampFilter.entries) { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = { Text(filter.label) }
                        )
                    }
                }

                // Champion Grid
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(filteredChamps, key = { it.id }) { champ ->
                        val notPickableHere = !isBanTurn && pickableSet.isNotEmpty() && champ.id !in pickableSet
                        val isUnavailable = champ.id in unavailableIds || notPickableHere
                        val isSelected = champ.id == selectedChampId
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .alpha(if (isUnavailable) 0.35f else 1f)
                                .clickable(enabled = !isUnavailable) {
                                    selectedChampId = champ.id
                                    onHoverChampion(champ.id)
                                }
                                .padding(2.dp)
                        ) {
                            AsyncImage(
                                model = ddragon.championIconUrl(champ.id),
                                contentDescription = champ.name,
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = if (isSelected) HextechGold else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                            )
                            Text(
                                text = champ.name,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSpellSheet) {
        SummonerSpellSheet(
            spell1Id = mySpells?.spell1Id ?: 4,
            spell2Id = mySpells?.spell2Id ?: 14,
            smiteLocked = mySpells?.smiteLocked == true,
            isAram = isAramMode,
            spells = spells,
            ddragon = ddragon,
            onSelectSpells = onUpdateSpells,
            onDismiss = { showSpellSheet = false }
        )
    }

    swapPickerTarget?.let { (ally, allySwaps) ->
        val allyChampId = if (ally.championId > 0) ally.championId else ally.championPickIntent
        val allyChampName = if (allyChampId > 0) champById[allyChampId]?.name else null
        val tradeSwap = allySwaps.firstOrNull { it.kind == "trade" }
        val orderSwap = allySwaps.firstOrNull { it.kind == "pickOrder" }
        AlertDialog(
            onDismissRequest = { swapPickerTarget = null },
            title = {
                Text(
                    text = if (allyChampName != null) {
                        "Обмен: ${ally.displayName} ($allyChampName)"
                    } else {
                        "Обмен: ${ally.displayName}"
                    },
                    color = HextechGold,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        enabled = !busy && tradeSwap != null,
                        onClick = {
                            if (tradeSwap != null) {
                                onRespondSwap("trade", tradeSwap.id, "request")
                                swapPickerTarget = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Text(
                                text = "Обмен персонажами",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (tradeSwap != null) {
                                    "Поменяться выбранным чемпионом"
                                } else {
                                    "Доступно после выбора чемпионов"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedButton(
                        enabled = !busy && orderSwap != null,
                        onClick = {
                            if (orderSwap != null) {
                                onRespondSwap("pickOrder", orderSwap.id, "request")
                                swapPickerTarget = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Text(
                                text = "Обмен позицией (очередь пика)",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (orderSwap != null) {
                                    "Поменяться очередью выбора"
                                } else {
                                    "Недоступно в этом режиме или фазе"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { swapPickerTarget = null }) {
                    Text("Закрыть")
                }
            }
        )
    }
}

@Composable
private fun BansRow(
    label: String,
    banIds: List<Int>,
    ddragon: DataDragonRepository
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            banIds.filter { it > 0 }.take(5).forEach { id ->
                AsyncImage(
                    model = ddragon.championIconUrl(id),
                    contentDescription = "Ban $id",
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, CrimsonRed.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                )
            }
        }
    }
}

@Composable
private fun TeamColumn(
    members: List<TeamMemberDto>,
    champById: Map<Int, ChampionSummary>,
    ddragon: DataDragonRepository,
    availableSwaps: List<AvailableSwapDto>,
    busy: Boolean,
    onOpenSwapChooser: ((TeamMemberDto, List<AvailableSwapDto>) -> Unit)?,
    onRespondSwap: ((String, Long, String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val swapsByCell = remember(availableSwaps) {
        availableSwaps.groupBy { it.cellId }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        members.forEach { m ->
            val champId = if (m.championId > 0) m.championId else m.championPickIntent
            val champName = if (champId > 0) champById[champId]?.name else null
            val cellSwaps = if (m.isLocalPlayer) emptyList() else swapsByCell[m.cellId].orEmpty()
            val sentSwap = cellSwaps.firstOrNull { it.state.equals("SENT", ignoreCase = true) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (m.isLocalPlayer) ArcaneBlue.copy(alpha = 0.18f)
                        else Color.Transparent
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                AsyncImage(
                    model = if (champId > 0) ddragon.championIconUrl(champId) else null,
                    contentDescription = champName ?: m.displayName,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (champName != null) champName else m.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (m.isLocalPlayer || champName != null) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildList {
                        if (champName != null) add(m.displayName)
                        if (m.assignedPosition.isNotBlank()) add(m.assignedPosition.uppercase())
                    }.joinToString(" • ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (cellSwaps.isNotEmpty() && onRespondSwap != null) {
                    val isSent = sentSwap != null
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isSent) MaterialTheme.colorScheme.surfaceVariant else ArcaneBlue.copy(alpha = 0.22f),
                        border = BorderStroke(
                            1.dp,
                            if (isSent) MaterialTheme.colorScheme.outlineVariant else ArcaneBlue
                        ),
                        modifier = Modifier.clickable(enabled = !busy) {
                            if (sentSwap != null) {
                                onRespondSwap(sentSwap.kind, sentSwap.id, "cancel")
                            } else {
                                onOpenSwapChooser?.invoke(m, cellSwaps)
                            }
                        }
                    ) {
                        Text(
                            text = if (isSent) "Отм." else "Обмен",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSent) MaterialTheme.colorScheme.onSurfaceVariant else ArcaneBlue,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
