package com.lolremote.data.assets

import android.content.Context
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
    val title: String,
    val tags: List<String> = emptyList(),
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
    private val champFile = File(cacheDir, "champion.json")
    private val spellFile = File(cacheDir, "summoner.json")

    private val _patchVersion = MutableStateFlow("16.24.1")
    val patchVersion: StateFlow<String> = _patchVersion.asStateFlow()

    private val _champions = MutableStateFlow<List<ChampionSummary>>(emptyList())
    val champions: StateFlow<List<ChampionSummary>> = _champions.asStateFlow()

    private val _spells = MutableStateFlow<List<SummonerSpellSummary>>(defaultSpellsFallback())
    val spells: StateFlow<List<SummonerSpellSummary>> = _spells.asStateFlow()

    suspend fun loadAndRefresh() = withContext(Dispatchers.IO) {
        loadFromDisk()
        try {
            val versionsJson = fetchUrl("https://ddragon.leagueoflegends.com/api/versions.json")
                ?: return@withContext
            val versions = json.decodeFromString<List<String>>(versionsJson)
            val latest = versions.firstOrNull() ?: return@withContext

            if (_patchVersion.value != latest || !champFile.exists() || !spellFile.exists()) {
                val champRaw = fetchUrl(
                    "https://ddragon.leagueoflegends.com/cdn/$latest/data/en_US/champion.json"
                )
                val spellRaw = fetchUrl(
                    "https://ddragon.leagueoflegends.com/cdn/$latest/data/en_US/summoner.json"
                )
                if (champRaw != null && spellRaw != null) {
                    versionFile.writeText(latest)
                    champFile.writeText(champRaw)
                    spellFile.writeText(spellRaw)
                    _patchVersion.value = latest
                    parseAndPublish(champRaw, spellRaw)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun loadFromDisk() {
        if (versionFile.exists()) {
            _patchVersion.value = versionFile.readText().trim().ifBlank { _patchVersion.value }
        }
        if (champFile.exists() && spellFile.exists()) {
            try {
                parseAndPublish(champFile.readText(), spellFile.readText())
            } catch (_: Exception) {
            }
        }
    }

    private fun parseAndPublish(champRaw: String, spellRaw: String) {
        val champResp = json.decodeFromString<DdragonChampionResponse>(champRaw)
        _champions.value = champResp.data.values
            .mapNotNull { entry ->
                val idNum = entry.key.toIntOrNull() ?: return@mapNotNull null
                ChampionSummary(
                    id = idNum,
                    keyString = entry.id,
                    name = entry.name,
                    title = entry.title,
                    tags = entry.tags,
                    imageFull = entry.image.full.ifBlank { "${entry.id}.png" }
                )
            }
            .sortedBy { it.name }

        val spellResp = json.decodeFromString<DdragonSummonerResponse>(spellRaw)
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
        val normalized = lcuIconPath
            .removePrefix("/lol-game-data/assets/v1/")
            .removePrefix("/")
        return "https://ddragon.leagueoflegends.com/cdn/img/$normalized"
    }

    companion object {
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

        private fun defaultSpellsFallback(): List<SummonerSpellSummary> = listOf(
            SummonerSpellSummary(4, "SummonerFlash", "Flash", "Teleport a short distance.", listOf("CLASSIC", "ARAM"), "SummonerFlash.png"),
            SummonerSpellSummary(14, "SummonerDot", "Ignite", "Ignite target enemy champion.", listOf("CLASSIC", "ARAM"), "SummonerDot.png"),
            SummonerSpellSummary(12, "SummonerTeleport", "Teleport", "Teleport to allied unit.", listOf("CLASSIC"), "SummonerTeleport.png"),
            SummonerSpellSummary(11, "SummonerSmite", "Smite", "Deal true damage to monsters.", listOf("CLASSIC"), "SummonerSmite.png"),
            SummonerSpellSummary(7, "SummonerHeal", "Heal", "Restore health and grant speed.", listOf("CLASSIC", "ARAM"), "SummonerHeal.png"),
            SummonerSpellSummary(21, "SummonerBarrier", "Barrier", "Shield your champion.", listOf("CLASSIC", "ARAM"), "SummonerBarrier.png"),
            SummonerSpellSummary(3, "SummonerExhaust", "Exhaust", "Slow and reduce enemy damage.", listOf("CLASSIC", "ARAM"), "SummonerExhaust.png"),
            SummonerSpellSummary(1, "SummonerBoost", "Cleanse", "Remove disables and debuffs.", listOf("CLASSIC", "ARAM"), "SummonerBoost.png"),
            SummonerSpellSummary(6, "SummonerHaste", "Ghost", "Gain movement speed.", listOf("CLASSIC", "ARAM"), "SummonerHaste.png"),
            SummonerSpellSummary(32, "SummonerSnowball", "Mark", "Throw a snowball in ARAM.", listOf("ARAM"), "SummonerSnowball.png")
        )
    }
}
