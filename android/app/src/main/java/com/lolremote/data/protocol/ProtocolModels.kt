package com.lolremote.data.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class QrPairingPayload(
    val v: Int = 1,
    val serverId: String,
    val ip: String,
    val port: Int,
    val fp: String,
    val code: String
)

@Serializable
data class PairRequest(
    val pairingCode: String,
    val deviceName: String
)

@Serializable
data class PairResponse(
    val deviceId: String,
    val authToken: String,
    val serverName: String,
    val serverId: String
)

@Serializable
data class HealthResponse(
    val serverId: String,
    val serverName: String,
    val lcuConnected: Boolean,
    val gameflowPhase: String,
    val serverTimeMs: Long
)

@Serializable
data class ActionOkResponse(
    val ok: Boolean,
    val code: String? = null,
    val message: String? = null,
    val pageId: Long? = null
)

@Serializable
data class ReadyCheckActionRequest(val decision: String)

@Serializable
data class HoverActionRequest(val championId: Int)

@Serializable
data class LockActionRequest(val championId: Int, val actionType: String)

@Serializable
data class SpellsActionRequest(val spell1Id: Int, val spell2Id: Int)

@Serializable
data class SwapActionRequest(val kind: String, val id: Long, val decision: String)

@Serializable
data class BenchSwapActionRequest(val championId: Int)

@Serializable
data class SelectRunePageRequest(val pageId: Long)

@Serializable
data class ApplyRunePageRequest(
    val targetPageId: Long?,
    val name: String,
    val primaryStyleId: Int,
    val subStyleId: Int,
    val selectedPerkIds: List<Int>
)

@Serializable
data class ServerEventEnvelope(
    val type: String,
    val serverTimeMs: Long = 0L,
    val payload: JsonElement? = null
)

@Serializable
data class ReadyCheckDto(
    val state: String = "",
    val playerResponse: String = "None",
    val timerSeconds: Double = 12.0,
    val timeRemainingMs: Long = 0L
)

@Serializable
data class LocalPlayerActionDto(
    val actionId: Long,
    @SerialName("type") val type: String,
    val isInProgress: Boolean = false,
    val completed: Boolean = false,
    val championId: Int = 0
)

@Serializable
data class TeamMemberDto(
    val cellId: Long,
    val displayName: String,
    val assignedPosition: String = "",
    val championId: Int = 0,
    val championPickIntent: Int = 0,
    val spell1Id: Int = 0,
    val spell2Id: Int = 0,
    val isLocalPlayer: Boolean = false
)

@Serializable
data class MySelectionDto(
    val spell1Id: Int = 4,
    val spell2Id: Int = 14,
    val championId: Int = 0,
    val smiteLocked: Boolean = false
)

@Serializable
data class IncomingSwapDto(
    val kind: String,
    val id: Long,
    val requesterLabel: String,
    val championId: Int? = null,
    val state: String = ""
)

@Serializable
data class AvailableSwapDto(
    val kind: String,
    val id: Long,
    val cellId: Long,
    val targetLabel: String = "",
    val state: String = ""
)

@Serializable
data class ChampSelectDto(
    val phaseName: String = "",
    val phaseEndTimeMs: Long = 0L,
    val benchEnabled: Boolean = false,
    val benchChampionIds: List<Int> = emptyList(),
    val personalCards: List<Int> = emptyList(),
    val isAram: Boolean = false,
    val isMayhem: Boolean = false,
    val runesEnabled: Boolean = true,
    val rerollsRemaining: Int = 0,
    val gameMode: String = "",
    val queueName: String = "",
    val localPlayerCellId: Long = -1L,
    val localPlayerAction: LocalPlayerActionDto? = null,
    val myTeam: List<TeamMemberDto> = emptyList(),
    val theirTeam: List<TeamMemberDto> = emptyList(),
    val myTeamBans: List<Int> = emptyList(),
    val theirTeamBans: List<Int> = emptyList(),
    val mySelection: MySelectionDto? = null,
    val incomingSwap: IncomingSwapDto? = null,
    val availableSwaps: List<AvailableSwapDto> = emptyList(),
    val allowDuplicatePicks: Boolean = false
)

@Serializable
data class RunePageDto(
    val id: Long,
    val name: String,
    val primaryStyleId: Int,
    val subStyleId: Int,
    val selectedPerkIds: List<Int>,
    val isEditable: Boolean,
    val isActive: Boolean,
    val isValid: Boolean
)

@Serializable
data class StateSnapshotDto(
    val lcuConnected: Boolean = false,
    val gameflowPhase: String = "None",
    val readyCheck: ReadyCheckDto? = null,
    val champSelect: ChampSelectDto? = null,
    val runePages: List<RunePageDto> = emptyList(),
    val currentRunePageId: Long? = null,
    val ownedPageCount: Int = 0,
    val maxRunePageCount: Int = 20,
    val pickableChampionIds: List<Int> = emptyList(),
    val bannableChampionIds: List<Int> = emptyList()
)

@Serializable
data class RunesUpdateDto(
    val runePages: List<RunePageDto> = emptyList(),
    val currentRunePageId: Long? = null,
    val ownedPageCount: Int = 0,
    val maxRunePageCount: Int = 20
)

@Serializable
data class PerkSlotDto(
    @SerialName("type") val type: String = "",
    val perks: List<Int> = emptyList()
)

@Serializable
data class PerkStyleDto(
    val id: Int,
    val name: String,
    val iconPath: String = "",
    val slots: List<PerkSlotDto> = emptyList(),
    val statShardRows: List<List<Int>> = emptyList()
)

@Serializable
data class PerkInfoDto(
    val id: Int,
    val name: String,
    val shortDesc: String = "",
    val iconPath: String = ""
)

@Serializable
data class PerksMetadataDto(
    val patchVersion: String = "",
    val styles: List<PerkStyleDto> = emptyList(),
    val perks: List<PerkInfoDto> = emptyList()
)
