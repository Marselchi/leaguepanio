package com.lolremote.ui.runes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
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
import com.lolremote.data.protocol.PerkInfoDto
import com.lolremote.data.protocol.PerkStyleDto
import com.lolremote.data.protocol.PerksMetadataDto
import com.lolremote.data.protocol.RunePageDto
import com.lolremote.data.storage.LocalRunePreset
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold
import kotlinx.coroutines.launch

private data class RuneDraftBaseline(
    val name: String,
    val primaryStyleId: Int,
    val subStyleId: Int,
    val selectedPerkIds: List<Int>
)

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
        val rawStyles = ddStyles.takeIf { it.size >= 5 }
            ?: perksMetadata?.styles?.takeIf { it.isNotEmpty() }
            ?: ddStyles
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

    val activePage = runePages.firstOrNull { it.id == currentRunePageId }
        ?: runePages.firstOrNull { it.isActive }
        ?: runePages.firstOrNull()

    var resetNonce by remember { mutableIntStateOf(0) }
    val activeKey = remember(activePage?.id, activePage?.name, activePage?.primaryStyleId, activePage?.subStyleId, activePage?.selectedPerkIds, styles.size, resetNonce) {
        listOf(
            activePage?.id,
            activePage?.name,
            activePage?.primaryStyleId,
            activePage?.subStyleId,
            activePage?.selectedPerkIds,
            styles.size,
            resetNonce
        )
    }

    var editorName by remember(activeKey) {
        mutableStateOf(activePage?.name?.takeIf { activePage.isEditable } ?: "Мобильная страница")
    }
    var primaryStyleId by remember(activeKey) {
        mutableIntStateOf(
            activePage?.primaryStyleId?.takeIf { id -> styles.any { it.id == id } }
                ?: styles.firstOrNull()?.id
                ?: 8000
        )
    }
    var subStyleId by remember(activeKey) {
        mutableIntStateOf(
            activePage?.subStyleId?.takeIf { id -> id != primaryStyleId && styles.any { it.id == id } }
                ?: styles.firstOrNull { it.id != primaryStyleId }?.id
                ?: 8200
        )
    }

    val primaryStyle = styles.firstOrNull { it.id == primaryStyleId }
    val subStyle = styles.firstOrNull { it.id == subStyleId }

    var primarySlots by remember(primaryStyle, activeKey) {
        mutableStateOf(defaultPrimarySlots(primaryStyle, activePage))
    }
    var secondaryPicks by remember(subStyle, activeKey) {
        mutableStateOf(defaultSecondaryPicks(subStyle, activePage))
    }
    var shardSelections by remember(primaryStyle, activeKey) {
        mutableStateOf(defaultShards(primaryStyle, activePage))
    }

    val baseline = remember(activeKey) {
        val initPrimaryStyle = styles.firstOrNull { it.id == primaryStyleId }
        val initSubStyle = styles.firstOrNull { it.id == subStyleId }
        RuneDraftBaseline(
            name = (activePage?.name?.takeIf { activePage.isEditable } ?: "Мобильная страница").trim(),
            primaryStyleId = primaryStyleId,
            subStyleId = subStyleId,
            selectedPerkIds = defaultPrimarySlots(initPrimaryStyle, activePage) +
                defaultSecondaryPicks(initSubStyle, activePage).map { it.perkId } +
                defaultShards(initPrimaryStyle, activePage)
        )
    }

    val assembledIds = primarySlots + secondaryPicks.map { it.perkId } + shardSelections
    val canApply = primarySlots.size == 4 &&
        primarySlots.all { it > 0 } &&
        secondaryPicks.size == 2 &&
        shardSelections.size == 3 &&
        shardSelections.all { it > 0 }
    val hasUnsavedChanges = remember(editorName, primaryStyleId, subStyleId, assembledIds, baseline, styles.size) {
        styles.isNotEmpty() && (
            editorName.trim() != baseline.name ||
                primaryStyleId != baseline.primaryStyleId ||
                subStyleId != baseline.subStyleId ||
                assembledIds != baseline.selectedPerkIds
            )
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val coroutineScope = rememberCoroutineScope()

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
        },
        bottomBar = {
            if (selectedTab == 1 && styles.isNotEmpty()) {
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface,
                    border = if (hasUnsavedChanges) {
                        BorderStroke(1.dp, HextechGold.copy(alpha = 0.7f))
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimatedVisibility(visible = hasUnsavedChanges) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = HextechGold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Есть несохранённые изменения — примените страницу",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = HextechGold
                                    )
                                }
                                TextButton(
                                    onClick = { resetNonce++ },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Сбросить",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Сброс", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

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
                                Text("В пресет")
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
                                Text(if (hasUnsavedChanges) "Сохранить" else "Применить")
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
                    text = { Text(if (hasUnsavedChanges) "Редактор *" else "Редактор") }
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
                            val isActive = if (currentRunePageId != null) {
                                page.id == currentRunePageId
                            } else {
                                page.isActive
                            }
                            val keystoneId = page.selectedPerkIds.firstOrNull() ?: 0
                            val keystoneInfo = perksMap[keystoneId]
                            val styleInfo = ddStylesById[page.primaryStyleId]
                            val badgeText = when {
                                page.isEditable -> "Своя страница"
                                page.id < 0 || page.name.contains("рекоменд", ignoreCase = true) ||
                                    page.name.contains("recommended", ignoreCase = true) ->
                                    "Рекомендованная страница"
                                else -> "Пресет Riot"
                            }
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
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    AsyncImage(
                                        model = (keystoneInfo?.iconPath ?: styleInfo?.iconPath)?.let {
                                            ddragon.perkIconUrl(it)
                                        },
                                        contentDescription = page.name,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = page.name,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = badgeText,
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
                                            text = "ID: ${preset.primaryStyleId} / ${preset.subStyleId}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        OutlinedButton(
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
                            text = "Подключитесь к ПК или интернету для загрузки актуальных рун.",
                            modifier = Modifier.padding(24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = editorName,
                                onValueChange = { editorName = it },
                                label = { Text("Название страницы") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EditorPagePill(
                                    title = "1. Основной путь",
                                    subtitle = primaryStyle?.name ?: "",
                                    iconUrl = primaryStyle?.iconPath?.let { ddragon.perkIconUrl(it) },
                                    selected = pagerState.currentPage == 0,
                                    accentColor = HextechGold,
                                    onClick = {
                                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                EditorPagePill(
                                    title = "2. Доп. и осколки",
                                    subtitle = subStyle?.name ?: "",
                                    iconUrl = subStyle?.iconPath?.let { ddragon.perkIconUrl(it) },
                                    selected = pagerState.currentPage == 1,
                                    accentColor = ArcaneBlue,
                                    onClick = {
                                        coroutineScope.launch { pagerState.animateScrollToPage(1) }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f)
                        ) { pageIndex ->
                            if (pageIndex == 0) {
                                // Page 1: Primary Path (PC left column)
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Text(
                                        text = "Основной путь",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = HextechGold
                                    )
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

                                    if (primaryStyle != null) {
                                        Card(
                                            colors = CardDefaults.cardColors(
                                                containerColor = MaterialTheme.colorScheme.surface
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(14.dp)
                                            ) {
                                                primaryStyle.slots.take(4).forEachIndexed { rowIdx, slot ->
                                                    val selectedId = primarySlots.getOrNull(rowIdx) ?: 0
                                                    PerkRow(
                                                        title = if (rowIdx == 0) "Ключевая руна" else "Строка $rowIdx",
                                                        perkIds = slot.perks,
                                                        selectedIds = setOf(selectedId),
                                                        perksMap = perksMap,
                                                        ddragon = ddragon,
                                                        isKeystone = rowIdx == 0,
                                                        onPick = { perkId ->
                                                            primarySlots = primarySlots.toMutableList().apply {
                                                                while (size < 4) add(0)
                                                                this[rowIdx] = perkId
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                }
                            } else {
                                // Page 2: Secondary Path + Stat Shards (PC right column)
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Text(
                                        text = "Дополнительный путь",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = ArcaneBlue
                                    )
                                    StyleSelectorRow(
                                        styles = styles.filter { it.id != primaryStyleId },
                                        selectedId = subStyleId,
                                        ddragon = ddragon,
                                        onSelect = { subStyleId = it }
                                    )

                                    if (subStyle != null) {
                                        Card(
                                            colors = CardDefaults.cardColors(
                                                containerColor = MaterialTheme.colorScheme.surface
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                subStyle.slots.drop(1).take(3).forEachIndexed { rowIdx, slot ->
                                                    PerkRow(
                                                        title = "Доп. строка ${rowIdx + 1}",
                                                        perkIds = slot.perks,
                                                        selectedIds = secondaryPicks.map { it.perkId }.toSet(),
                                                        perksMap = perksMap,
                                                        ddragon = ddragon,
                                                        isKeystone = false,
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
                                        }
                                    }

                                    if (primaryStyle != null && primaryStyle.statShardRows.isNotEmpty()) {
                                        Text(
                                            text = "Осколки характеристик",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Card(
                                            colors = CardDefaults.cardColors(
                                                containerColor = MaterialTheme.colorScheme.surface
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                primaryStyle.statShardRows.forEachIndexed { rowIdx, shardRow ->
                                                    val selectedShard = shardSelections.getOrNull(rowIdx) ?: 0
                                                    PerkRow(
                                                        title = "Осколок ${rowIdx + 1}",
                                                        perkIds = shardRow,
                                                        selectedIds = setOf(selectedShard),
                                                        perksMap = perksMap,
                                                        ddragon = ddragon,
                                                        isKeystone = false,
                                                        compactSize = true,
                                                        onPick = { shardId ->
                                                            shardSelections = shardSelections.toMutableList().apply {
                                                                while (size < 3) add(0)
                                                                this[rowIdx] = shardId
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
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
private fun EditorPagePill(
    title: String,
    subtitle: String,
    iconUrl: String?,
    selected: Boolean,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) accentColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AsyncImage(
                model = iconUrl,
                contentDescription = subtitle,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        styles.forEach { style ->
            val selected = style.id == selectedId
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (selected) HextechGold.copy(alpha = 0.14f)
                        else MaterialTheme.colorScheme.surface
                    )
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) HextechGold else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelect(style.id) }
                    .padding(vertical = 8.dp, horizontal = 4.dp)
            ) {
                AsyncImage(
                    model = ddragon.perkIconUrl(style.iconPath),
                    contentDescription = style.name,
                    modifier = Modifier
                        .size(28.dp)
                        .alpha(if (selected) 1f else 0.55f)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = style.name,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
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
    isKeystone: Boolean = false,
    compactSize: Boolean = false,
    onPick: (Int) -> Unit
) {
    val iconSize = when {
        isKeystone -> 54.dp
        compactSize -> 38.dp
        else -> 46.dp
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                            .size(iconSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .alpha(if (selected) 1f else 0.42f)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) HextechGold else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = info?.name ?: "#$id",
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
