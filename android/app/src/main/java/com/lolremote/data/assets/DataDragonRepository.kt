package com.lolremote.data.assets

import android.content.Context
import com.lolremote.data.protocol.PerkInfoDto
import com.lolremote.data.protocol.PerkSlotDto
import com.lolremote.data.protocol.PerkStyleDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class ChampionSummary(
    val id: Int,
    val keyString: String,
    val name: String,
    val nameEn: String = "",
    val title: String,
    val tags: List<String> = emptyList(),
    val lanes: Set<String> = emptySet(),
    val imageFull: String
)

@Serializable
data class SummonerSpellSummary(
    val id: Int,
    val keyString: String,
    val name: String,
    val description: String,
    val modes: List<String> = emptyList(),
    val imageFull: String
)

@Serializable
private data class DdragonChampionResponse(
    val data: Map<String, DdragonChampionEntry> = emptyMap()
)

@Serializable
private data class DdragonChampionEntry(
    val id: String,
    val key: String,
    val name: String,
    val title: String = "",
    val tags: List<String> = emptyList(),
    val image: DdragonImage = DdragonImage()
)

@Serializable
private data class DdragonSummonerResponse(
    val data: Map<String, DdragonSummonerEntry> = emptyMap()
)

@Serializable
private data class DdragonSummonerEntry(
    val id: String,
    val key: String,
    val name: String,
    val description: String = "",
    val modes: List<String> = emptyList(),
    val image: DdragonImage = DdragonImage()
)

@Serializable
private data class DdragonImage(
    val full: String = ""
)

@Serializable
private data class DdragonRuneStyle(
    val id: Int,
    val key: String = "",
    val icon: String = "",
    val name: String = "",
    val slots: List<DdragonRuneSlot> = emptyList()
)

@Serializable
private data class DdragonRuneSlot(
    val runes: List<DdragonRuneEntry> = emptyList()
)

@Serializable
private data class DdragonRuneEntry(
    val id: Int,
    val key: String = "",
    val icon: String = "",
    val name: String = ""
)

@Serializable
private data class CdragonPerkEntry(
    val id: Int,
    val name: String = "",
    val iconPath: String = ""
)

@Serializable
private data class MerakiRatesResponse(
    val data: Map<String, Map<String, MerakiRoleRate>> = emptyMap()
)

@Serializable
private data class MerakiRoleRate(
    val playRate: Double = 0.0
)

@Singleton
class DataDragonRepository @Inject constructor(
    private val context: Context,
    private val json: Json
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val cacheDir = File(context.filesDir, "ddragon").apply { mkdirs() }
    private val versionFile = File(cacheDir, "version.txt")
    private val localeMarkerFile = File(cacheDir, "locale_v2.txt")
    private val champRuFile = File(cacheDir, "champion_ru.json")
    private val champEnFile = File(cacheDir, "champion_en.json")
    private val spellRuFile = File(cacheDir, "summoner_ru.json")
    private val runesRuFile = File(cacheDir, "runes_ru.json")
    private val cdPerksRuFile = File(cacheDir, "cd_perks_ru.json")
    private val ratesFile = File(cacheDir, "champion_rates.json")

    private val _patchVersion = MutableStateFlow("16.24.1")
    val patchVersion: StateFlow<String> = _patchVersion.asStateFlow()

    private val _champions = MutableStateFlow<List<ChampionSummary>>(emptyList())
    val champions: StateFlow<List<ChampionSummary>> = _champions.asStateFlow()

    private val _spells = MutableStateFlow<List<SummonerSpellSummary>>(defaultSpellsFallback())
    val spells: StateFlow<List<SummonerSpellSummary>> = _spells.asStateFlow()

    private val _runeStyles = MutableStateFlow<List<PerkStyleDto>>(emptyList())
    val runeStyles: StateFlow<List<PerkStyleDto>> = _runeStyles.asStateFlow()

    private val _perksInfo = MutableStateFlow<Map<Int, PerkInfoDto>>(defaultStatShardsFallback())
    val perksInfo: StateFlow<Map<Int, PerkInfoDto>> = _perksInfo.asStateFlow()

    suspend fun loadAndRefresh() = withContext(Dispatchers.IO) {
        loadFromDisk()

        try {
            val versionsRaw = fetchUrl("https://ddragon.leagueoflegends.com/api/versions.json") ?: return@withContext
            val versions = json.decodeFromString<List<String>>(versionsRaw)
            val latest = versions.firstOrNull { it.isNotBlank() } ?: return@withContext

            val markerOk = localeMarkerFile.exists() && localeMarkerFile.readText().trim() == CACHE_LOCALE_MARKER
            val cacheComplete = markerOk &&
                _patchVersion.value == latest &&
                champRuFile.exists() &&
                champEnFile.exists() &&
                spellRuFile.exists() &&
                runesRuFile.exists()

            if (!cacheComplete) {
                val champRuRaw = fetchUrl("https://ddragon.leagueoflegends.com/cdn/$latest/data/ru_RU/champion.json")
                val champEnRaw = fetchUrl("https://ddragon.leagueoflegends.com/cdn/$latest/data/en_US/champion.json")
                val spellRuRaw = fetchUrl("https://ddragon.leagueoflegends.com/cdn/$latest/data/ru_RU/summoner.json")
                val runesRuRaw = fetchUrl("https://ddragon.leagueoflegends.com/cdn/$latest/data/ru_RU/runesReforged.json")
                if (champRuRaw != null && spellRuRaw != null) {
                    versionFile.writeText(latest)
                    localeMarkerFile.writeText(CACHE_LOCALE_MARKER)
                    champRuFile.writeText(champRuRaw)
                    if (champEnRaw != null) champEnFile.writeText(champEnRaw)
                    spellRuFile.writeText(spellRuRaw)
                    if (runesRuRaw != null) runesRuFile.writeText(runesRuRaw)
                    _patchVersion.value = latest
                }
            }

            if (!cdPerksRuFile.exists() || !markerOk) {
                val cdPerksRaw = fetchUrl(
                    "https://raw.communitydragon.org/latest/plugins/rcp-be-lol-game-data/global/ru_ru/v1/perks.json"
                )
                if (cdPerksRaw != null) {
                    cdPerksRuFile.writeText(cdPerksRaw)
                }
            }

            if (!ratesFile.exists() || System.currentTimeMillis() - ratesFile.lastModified() > RATES_TTL_MS) {
                val ratesRaw = fetchUrl(
                    "https://cdn.merakianalytics.com/riot/lol/resources/latest/en-US/championrates.json"
                )
                if (ratesRaw != null) {
                    ratesFile.writeText(ratesRaw)
                }
            }

            loadFromDisk()
        } catch (_: Exception) {
            // Keep existing disk cache when offline
        }
    }

    private fun loadFromDisk() {
        try {
            if (versionFile.exists()) {
                val v = versionFile.readText().trim()
                if (v.isNotBlank()) _patchVersion.value = v
            }
            if (champRuFile.exists() && spellRuFile.exists()) {
                parseChampionsAndSpells(
                    champRuRaw = champRuFile.readText(),
                    champEnRaw = if (champEnFile.exists()) champEnFile.readText() else null,
                    spellRuRaw = spellRuFile.readText(),
                    ratesRaw = if (ratesFile.exists()) ratesFile.readText() else null
                )
            }
            parseRunesAndPerks(
                runesRuRaw = if (runesRuFile.exists()) runesRuFile.readText() else null,
                cdPerksRaw = if (cdPerksRuFile.exists()) cdPerksRuFile.readText() else null
            )
        } catch (_: Exception) {
            // Ignore malformed cache
        }
    }

    private fun parseChampionsAndSpells(
        champRuRaw: String,
        champEnRaw: String?,
        spellRuRaw: String,
        ratesRaw: String?
    ) {
        val champRuResp = json.decodeFromString<DdragonChampionResponse>(champRuRaw)
        val enNamesByKey = try {
            if (champEnRaw != null) {
                json.decodeFromString<DdragonChampionResponse>(champEnRaw).data.values
                    .associate { it.key to it.name }
            } else {
                emptyMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }

        val lanesByChampId = parseLaneRates(ratesRaw)

        _champions.value = champRuResp.data.values
            .mapNotNull { entry ->
                val idNum = entry.key.toIntOrNull() ?: return@mapNotNull null
                val lanes = lanesByChampId[idNum] ?: fallbackLanesFromTags(entry.tags)
                ChampionSummary(
                    id = idNum,
                    keyString = entry.id,
                    name = entry.name,
                    nameEn = enNamesByKey[entry.key] ?: entry.id,
                    title = entry.title,
                    tags = entry.tags,
                    lanes = lanes,
                    imageFull = entry.image.full.ifBlank { "${entry.id}.png" }
                )
            }
            .sortedBy { it.name }

        val spellResp = json.decodeFromString<DdragonSummonerResponse>(spellRuRaw)
        _spells.value = spellResp.data.values
            .mapNotNull { entry ->
                val idNum = entry.key.toIntOrNull() ?: return@mapNotNull null
                SummonerSpellSummary(
                    id = idNum,
                    keyString = entry.id,
                    name = entry.name,
                    description = entry.description,
                    modes = entry.modes,
                    imageFull = entry.image.full.ifBlank { "${entry.id}.png" }
                )
            }
            .sortedBy { it.name }
    }

    private fun parseLaneRates(ratesRaw: String?): Map<Int, Set<String>> {
        if (ratesRaw.isNullOrBlank()) return emptyMap()
        return try {
            val parsed = json.decodeFromString<MerakiRatesResponse>(ratesRaw)
            parsed.data.entries.mapNotNull { (idStr, roleMap) ->
                val id = idStr.toIntOrNull() ?: return@mapNotNull null
                val maxRate = roleMap.values.maxOfOrNull { it.playRate } ?: 0.0
                if (maxRate <= 0.0) return@mapNotNull id to emptySet()
                val threshold = maxRate * 0.15
                val lanes = roleMap.entries
                    .filter { (_, rate) -> rate.playRate > 0.0 && rate.playRate >= threshold }
                    .map { (role, _) -> role.uppercase() }
                    .toSet()
                id to lanes
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun parseRunesAndPerks(runesRuRaw: String?, cdPerksRaw: String?) {
        val mergedPerks = defaultStatShardsFallback().toMutableMap()
        val parsedStyles = mutableListOf<PerkStyleDto>()

        if (!runesRuRaw.isNullOrBlank()) {
            try {
                val styles = json.decodeFromString<List<DdragonRuneStyle>>(runesRuRaw)
                val shardRows = defaultStatShardRows()
                styles.forEach { style ->
                    val slotDtos = style.slots.mapIndexed { idx, slot ->
                        PerkSlotDto(
                            type = if (idx == 0) "kKeyStone" else "kMixedRegularSplashable",
                            perks = slot.runes.map { it.id }
                        )
                    }
                    parsedStyles.add(
                        PerkStyleDto(
                            id = style.id,
                            name = style.name,
                            iconPath = style.icon,
                            slots = slotDtos,
                            statShardRows = shardRows
                        )
                    )
                    style.slots.forEach { slot ->
                        slot.runes.forEach { rune ->
                            mergedPerks[rune.id] = PerkInfoDto(
                                id = rune.id,
                                name = rune.name,
                                iconPath = rune.icon
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // Ignore malformed runesReforged cache
            }
        }

        if (!cdPerksRaw.isNullOrBlank()) {
            try {
                val cdPerks = json.decodeFromString<List<CdragonPerkEntry>>(cdPerksRaw)
                cdPerks.forEach { entry ->
                    if (entry.name.isNotBlank()) {
                        val existing = mergedPerks[entry.id]
                        // Prefer verified Data Dragon icon path when already present from runesReforged/fallback
                        val preferredIcon = existing?.iconPath?.takeIf { it.isNotBlank() } ?: entry.iconPath
                        mergedPerks[entry.id] = PerkInfoDto(
                            id = entry.id,
                            name = entry.name,
                            iconPath = preferredIcon
                        )
                    }
                }
            } catch (_: Exception) {
                // Ignore malformed CommunityDragon perks cache
            }
        }

        _runeStyles.value = parsedStyles
        _perksInfo.value = mergedPerks
    }

    private fun fetchUrl(url: String): String? {
        val req = Request.Builder().url(url).get().build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else null
        }
    }

    fun championIconUrl(championId: Int): String? {
        val champ = _champions.value.firstOrNull { it.id == championId } ?: return null
        return "https://ddragon.leagueoflegends.com/cdn/${_patchVersion.value}/img/champion/${champ.imageFull}"
    }

    fun spellIconUrl(spellId: Int): String? {
        val spell = _spells.value.firstOrNull { it.id == spellId } ?: return null
        return "https://ddragon.leagueoflegends.com/cdn/${_patchVersion.value}/img/spell/${spell.imageFull}"
    }

    fun perkIconUrl(lcuIconPath: String): String? {
        if (lcuIconPath.isBlank()) return null
        if (lcuIconPath.startsWith("https://") || lcuIconPath.startsWith("http://")) {
            return lcuIconPath
        }
        if (lcuIconPath.startsWith("/lol-game-data/assets/v1/")) {
            val normalized = lcuIconPath
                .removePrefix("/lol-game-data/assets/v1/")
                .removePrefix("/")
                .lowercase()
            return "https://raw.communitydragon.org/latest/plugins/rcp-be-lol-game-data/global/default/v1/$normalized"
        }
        val normalized = lcuIconPath.removePrefix("/")
        return "https://ddragon.leagueoflegends.com/cdn/img/$normalized"
    }

    companion object {
        private const val CACHE_LOCALE_MARKER = "ru_RU-v2"
        private const val RATES_TTL_MS = 24L * 60L * 60L * 1000L

        private val SUPPORTED_SPELL_KEYS = setOf(
            "SummonerFlash",
            "SummonerDot",
            "SummonerTeleport",
            "SummonerSmite",
            "SummonerHeal",
            "SummonerBarrier",
            "SummonerExhaust",
            "SummonerBoost",
            "SummonerHaste",
            "SummonerSnowball"
        )

        fun isStandardPickableSpell(keyString: String, isAram: Boolean): Boolean {
            if (keyString !in SUPPORTED_SPELL_KEYS) return false
            if (!isAram && keyString == "SummonerSnowball") return false
            return true
        }

        private fun fallbackLanesFromTags(tags: List<String>): Set<String> {
            val out = mutableSetOf<String>()
            if ("Fighter" in tags || "Tank" in tags) out += "TOP"
            if ("Assassin" in tags || "Fighter" in tags) out += "JUNGLE"
            if ("Mage" in tags || "Assassin" in tags) out += "MIDDLE"
            if ("Marksman" in tags) out += "BOTTOM"
            if ("Support" in tags) out += "UTILITY"
            return out
        }

        fun defaultStatShardRows(): List<List<Int>> = listOf(
            listOf(5008, 5005, 5007),
            listOf(5008, 5010, 5001),
            listOf(5011, 5013, 5001)
        )

        private fun defaultStatShardsFallback(): Map<Int, PerkInfoDto> = mapOf(
            5005 to PerkInfoDto(5005, "Скорость атаки", "perk-images/StatMods/StatModsAttackSpeedIcon.png"),
            5008 to PerkInfoDto(5008, "Адаптивная сила", "perk-images/StatMods/StatModsAdaptiveForceIcon.png"),
            5007 to PerkInfoDto(5007, "Ускорение умений", "perk-images/StatMods/StatModsCDRScalingIcon.png"),
            5010 to PerkInfoDto(5010, "Скорость передвижения", "perk-images/StatMods/StatModsMovementSpeedIcon.png"),
            5011 to PerkInfoDto(5011, "Здоровье", "perk-images/StatMods/StatModsHealthPlusIcon.png"),
            5001 to PerkInfoDto(5001, "Растущее здоровье", "perk-images/StatMods/StatModsHealthScalingIcon.png"),
            5013 to PerkInfoDto(5013, "Стойкость и сопротивление замедлению", "perk-images/StatMods/StatModsTenacityIcon.png")
        )

        private fun defaultSpellsFallback(): List<SummonerSpellSummary> = listOf(
            SummonerSpellSummary(4, "SummonerFlash", "Скачок", "Мгновенно переносит чемпиона на небольшое расстояние.", listOf("CLASSIC", "ARAM"), "SummonerFlash.png"),
            SummonerSpellSummary(14, "SummonerDot", "Воспламенение", "Поджигает вражеского чемпиона и наносит чистый урон.", listOf("CLASSIC", "ARAM"), "SummonerDot.png"),
            SummonerSpellSummary(12, "SummonerTeleport", "Телепорт", "Переносит чемпиона к союзному объекту.", listOf("CLASSIC"), "SummonerTeleport.png"),
            SummonerSpellSummary(11, "SummonerSmite", "Кара", "Наносит чистый урон монстрам.", listOf("CLASSIC"), "SummonerSmite.png"),
            SummonerSpellSummary(7, "SummonerHeal", "Исцеление", "Восстанавливает здоровье и ускоряет.", listOf("CLASSIC", "ARAM"), "SummonerHeal.png"),
            SummonerSpellSummary(21, "SummonerBarrier", "Барьер", "Временно укрывает чемпиона щитом.", listOf("CLASSIC", "ARAM"), "SummonerBarrier.png"),
            SummonerSpellSummary(3, "SummonerExhaust", "Изнурение", "Замедляет цель и снижает её урон.", listOf("CLASSIC", "ARAM"), "SummonerExhaust.png"),
            SummonerSpellSummary(1, "SummonerBoost", "Очищение", "Снимает эффекты контроля и ослабления.", listOf("CLASSIC", "ARAM"), "SummonerBoost.png"),
            SummonerSpellSummary(6, "SummonerHaste", "Призрак", "Увеличивает скорость передвижения.", listOf("CLASSIC", "ARAM"), "SummonerHaste.png"),
            SummonerSpellSummary(32, "SummonerSnowball", "Метка", "Бросает снежок в режиме ARAM.", listOf("ARAM"), "SummonerSnowball.png")
        )
    }
}
