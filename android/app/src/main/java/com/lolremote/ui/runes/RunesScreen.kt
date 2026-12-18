package com.lolremote.ui.runes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lolremote.data.assets.DataDragonRepository
import com.lolremote.data.protocol.PerkInfoDto
import com.lolremote.data.protocol.PerkStyleDto
import com.lolremote.data.protocol.PerksMetadataDto
import com.lolremote.data.protocol.RunePageDto
import com.lolremote.data.storage.LocalRunePreset
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunesScreen(
    runePages: List<RunePageDto>,
    currentRunePageId: Long?,
    perksMetadata: PerksMetadataDto?,
    localPresets: List<LocalRunePreset>,
    ddragon: DataDragonRepository,
    lastError: String?,
    busy: Boolean,
    onSelectClientPage: (Long) -> Unit,
    onApplyRunePage: (Long?, String, Int, Int, List<Int>) -> Unit,
    onSaveLocalPreset: (String, Int, Int, List<Int>) -> Unit,
    onDeleteLocalPreset: (String) -> Unit,
    onDismissError: () -> Unit,
    onBack: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val ddStyles by ddragon.runeStyles.collectAsState()
    val ddPerks by ddragon.perksInfo.collectAsState()

    val ddStylesById = remember(ddStyles) { ddStyles.associateBy { it.id } }
    val styles = remember(perksMetadata, ddStyles) {
        val rawStyles = perksMetadata?.styles?.takeIf { it.isNotEmpty() } ?: ddStyles
        rawStyles.map { style ->
            val ddStyle = ddStylesById[style.id]
            style.copy(
                name = ddStyle?.name?.takeIf { it.isNotBlank() } ?: style.name,
                iconPath = ddStyle?.iconPath?.takeIf { it.isNotBlank() } ?: style.iconPath,
                statShardRows = style.statShardRows.ifEmpty { DataDragonRepository.defaultStatShardRows() }
            )
        }
    }
    val perksMap = remember(perksMetadata, ddPerks) {
        buildMap {
            putAll(ddPerks)
            perksMetadata?.perks?.forEach { lcuPerk ->
                val dd = ddPerks[lcuPerk.id]
                put(
                    lcuPerk.id,
                    PerkInfoDto(
                        id = lcuPerk.id,
                        name = dd?.name?.takeIf { it.isNotBlank() } ?: lcuPerk.name,
                        iconPath = dd?.iconPath?.takeIf { it.isNotBlank() } ?: lcuPerk.iconPath
                    )
                )
            }
        }
    }

    // Editor state initialized from active page or first available styles
    val activePage = runePages.firstOrNull { it.id == currentRunePageId } ?: runePages.firstOrNull()
    var editorName by remember(activePage?.id) {
        mutableStateOf(activePage?.name?.takeIf { activePage.isEditable } ?: "Mobile Page")
    }
    var primaryStyleId by remember(styles, activePage?.id) {
        mutableIntStateOf(
            activePage?.primaryStyleId?.takeIf { id -> styles.any { it.id == id } }
                ?: styles.firstOrNull()?.id
                ?: 8000
        )
    }
    var subStyleId by remember(styles, activePage?.id) {
        mutableIntStateOf(
            activePage?.subStyleId?.takeIf { id -> id != primaryStyleId && styles.any { it.id == id } }
                ?: styles.firstOrNull { it.id != primaryStyleId }?.id
                ?: 8200
        )
    }

    val primaryStyle = styles.firstOrNull { it.id == primaryStyleId }
    val subStyle = styles.firstOrNull { it.id == subStyleId }

    var primarySlots by remember(primaryStyle, activePage?.id) {
        mutableStateOf(defaultPrimarySlots(primaryStyle, activePage))
    }
    var secondaryPicks by remember(subStyle, activePage?.id) {
        mutableStateOf(defaultSecondaryPicks(subStyle, activePage))
    }
    var shardSelections by remember(primaryStyle, activePage?.id) {
        mutableStateOf(defaultShards(primaryStyle, activePage))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Руны и осколки", color = HextechGold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Страницы клиента") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Редактор") }
                )
            }

            if (lastError != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable { onDismissError() }
                ) {
                    Text(
                        text = lastError,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            text = "Страницы клиента League",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (runePages.isEmpty()) {
                        item {
                            Text(
                                text = "Подключитесь к клиенту League для загрузки страниц рун.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(runePages, key = { it.id }) { page ->
                            val isActive = page.id == currentRunePageId || page.isActive
                            Surface(
                                onClick = { onSelectClientPage(page.id) },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = if (isActive) 2.dp else 1.dp,
                                    color = if (isActive) EmeraldGreen else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = page.name,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (page.isEditable) "Своя страница" else "Пресет Riot (только чтение)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isActive) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = "Активна",
                                            tint = EmeraldGreen
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Сохранённые пресеты на телефоне",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (localPresets.isEmpty()) {
                        item {
                            Text(
                                text = "Сохраняйте свои сборки на вкладке «Редактор» для быстрого применения.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(localPresets, key = { it.id }) { preset ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(preset.name, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "9 рун сохранено локально",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                onApplyRunePage(
                                                    null,
                                                    preset.name,
                                                    preset.primaryStyleId,
                                                    preset.subStyleId,
                                                    preset.selectedPerkIds
                                                )
                                            }
                                        ) {
                                            Text("Применить")
                                        }
                                        IconButton(onClick = { onDeleteLocalPreset(preset.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Удалить")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (styles.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Подключитесь к ПК с открытым клиентом League для загрузки актуальных рун и осколков.",
                            modifier = Modifier.padding(24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val assembledIds = primarySlots +
                        secondaryPicks.map { it.perkId } +
                        shardSelections
                    val canApply = primarySlots.size == 4 &&
                        primarySlots.all { it > 0 } &&
                        secondaryPicks.size == 2 &&
                        shardSelections.size == 3 &&
                        shardSelections.all { it > 0 }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item {
                            OutlinedTextField(
                                value = editorName,
                                onValueChange = { editorName = it },
                                label = { Text("Название страницы рун") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        item {
                            Text("Основной путь", fontWeight = FontWeight.Bold, color = HextechGold)
                            Spacer(Modifier.height(6.dp))
                            StyleSelectorRow(
                                styles = styles,
                                selectedId = primaryStyleId,
                                ddragon = ddragon,
                                onSelect = { newId ->
                                    primaryStyleId = newId
                                    if (subStyleId == newId) {
                                        subStyleId = styles.firstOrNull { it.id != newId }?.id ?: subStyleId
                                    }
                                }
                            )
                        }

                        if (primaryStyle != null) {
                            items(primaryStyle.slots.take(4).withIndex().toList()) { (rowIdx, slot) ->
                                val selectedId = primarySlots.getOrNull(rowIdx) ?: 0
                                PerkRow(
                                    title = if (rowIdx == 0) "Ключевая руна" else "Основная строка $rowIdx",
                                    perkIds = slot.perks,
                                    selectedIds = setOf(selectedId),
                                    perksMap = perksMap,
                                    ddragon = ddragon,
                                    onPick = { perkId ->
                                        primarySlots = primarySlots.toMutableList().apply {
                                            while (size < 4) add(0)
                                            this[rowIdx] = perkId
                                        }
                                    }
                                )
                            }
                        }

                        item {
                            HorizontalDivider()
                            Spacer(Modifier.height(6.dp))
                            Text("Дополнительный путь", fontWeight = FontWeight.Bold, color = ArcaneBlue)
                            Spacer(Modifier.height(6.dp))
                            StyleSelectorRow(
                                styles = styles.filter { it.id != primaryStyleId },
                                selectedId = subStyleId,
                                ddragon = ddragon,
                                onSelect = { subStyleId = it }
                            )
                        }

                        if (subStyle != null) {
                            items(subStyle.slots.drop(1).take(3).withIndex().toList()) { (rowIdx, slot) ->
                                PerkRow(
                                    title = "Доп. строка ${rowIdx + 1}",
                                    perkIds = slot.perks,
                                    selectedIds = secondaryPicks.map { it.perkId }.toSet(),
                                    perksMap = perksMap,
                                    ddragon = ddragon,
                                    onPick = { perkId ->
                                        secondaryPicks = updateSecondarySelection(
                                            secondaryPicks,
                                            rowIdx,
                                            perkId
                                        )
                                    }
                                )
                            }
                        }

                        if (primaryStyle != null && primaryStyle.statShardRows.isNotEmpty()) {
                            item {
                                HorizontalDivider()
                                Spacer(Modifier.height(6.dp))
                                Text("Осколки характеристик", fontWeight = FontWeight.Bold)
                            }
                            items(primaryStyle.statShardRows.withIndex().toList()) { (rowIdx, shardRow) ->
                                val selectedShard = shardSelections.getOrNull(rowIdx) ?: 0
                                PerkRow(
                                    title = "Осколок ${rowIdx + 1}",
                                    perkIds = shardRow,
                                    selectedIds = setOf(selectedShard),
                                    perksMap = perksMap,
                                    ddragon = ddragon,
                                    onPick = { shardId ->
                                        shardSelections = shardSelections.toMutableList().apply {
                                            while (size < 3) add(0)
                                            this[rowIdx] = shardId
                                        }
                                    }
                                )
                            }
                        }

                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    enabled = canApply,
                                    onClick = {
                                        onSaveLocalPreset(
                                            editorName,
                                            primaryStyleId,
                                            subStyleId,
                                            assembledIds
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Сохранить пресет")
                                }
                                Button(
                                    enabled = canApply && !busy,
                                    onClick = {
                                        val editableTarget = activePage?.takeIf { it.isEditable }?.id
                                        onApplyRunePage(
                                            editableTarget,
                                            editorName,
                                            primaryStyleId,
                                            subStyleId,
                                            assembledIds
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Применить")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleSelectorRow(
    styles: List<PerkStyleDto>,
    selectedId: Int,
    ddragon: DataDragonRepository,
    onSelect: (Int) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(styles, key = { it.id }) { style ->
            val selected = style.id == selectedId
            FilterChip(
                selected = selected,
                onClick = { onSelect(style.id) },
                leadingIcon = {
                    AsyncImage(
                        model = ddragon.perkIconUrl(style.iconPath),
                        contentDescription = style.name,
                        modifier = Modifier.size(20.dp)
                    )
                },
                label = { Text(style.name, maxLines = 1) }
            )
        }
    }
}

@Composable
private fun PerkRow(
    title: String,
    perkIds: List<Int>,
    selectedIds: Set<Int>,
    perksMap: Map<Int, PerkInfoDto>,
    ddragon: DataDragonRepository,
    onPick: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            perkIds.forEach { id ->
                val info = perksMap[id]
                val selected = id in selectedIds
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onPick(id) }
                        .padding(4.dp)
                ) {
                    AsyncImage(
                        model = info?.iconPath?.let { ddragon.perkIconUrl(it) },
                        contentDescription = info?.name ?: id.toString(),
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .alpha(if (selected) 1f else 0.45f)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) HextechGold else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = info?.name ?: "#$id",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun defaultPrimarySlots(style: PerkStyleDto?, page: RunePageDto?): List<Int> {
    if (style == null) return listOf(0, 0, 0, 0)
    val fromPage = page?.takeIf { it.primaryStyleId == style.id && it.selectedPerkIds.size >= 4 }
        ?.selectedPerkIds?.take(4)
    if (fromPage != null) return fromPage
    return style.slots.take(4).map { it.perks.firstOrNull() ?: 0 }
}

private fun defaultSecondaryPicks(style: PerkStyleDto?, page: RunePageDto?): List<SecondaryRunePick> {
    if (style == null) return emptyList()
    val minorSlots = style.slots.drop(1).take(3)
    if (page != null && page.subStyleId == style.id && page.selectedPerkIds.size >= 6) {
        val picked = page.selectedPerkIds.subList(4, 6).mapNotNull { pid ->
            val rIdx = minorSlots.indexOfFirst { pid in it.perks }
            if (rIdx >= 0) SecondaryRunePick(rIdx, pid) else null
        }
        if (picked.size == 2) return picked
    }
    return listOfNotNull(
        minorSlots.getOrNull(0)?.perks?.firstOrNull()?.let { SecondaryRunePick(0, it) },
        minorSlots.getOrNull(1)?.perks?.firstOrNull()?.let { SecondaryRunePick(1, it) }
    )
}

private fun defaultShards(style: PerkStyleDto?, page: RunePageDto?): List<Int> {
    if (style == null || style.statShardRows.size < 3) return listOf(0, 0, 0)
    if (page != null && page.selectedPerkIds.size == 9) {
        val pageShards = page.selectedPerkIds.subList(6, 9)
        val valid = (0..2).all { idx -> pageShards[idx] in style.statShardRows[idx] }
        if (valid) return pageShards
    }
    return style.statShardRows.take(3).map { it.firstOrNull() ?: 0 }
}
