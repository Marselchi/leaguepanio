package com.lolremote.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lolremote.data.assets.ChampionSummary
import com.lolremote.data.assets.DataDragonRepository
import com.lolremote.data.assets.SummonerSpellSummary
import com.lolremote.data.network.ConnectionManager
import com.lolremote.data.network.ConnectionState
import com.lolremote.data.protocol.ApplyRunePageRequest
import com.lolremote.data.protocol.PerksMetadataDto
import com.lolremote.data.protocol.QrPairingPayload
import com.lolremote.data.protocol.StateSnapshotDto
import com.lolremote.data.storage.LocalRunePreset
import com.lolremote.data.storage.PairedServerConfig
import com.lolremote.data.storage.RunePresetStore
import com.lolremote.service.CompanionForegroundService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val connectionManager: ConnectionManager,
    val ddragon: DataDragonRepository,
    private val runePresetStore: RunePresetStore,
    private val json: Json
) : ViewModel() {

    val connectionState: StateFlow<ConnectionState> = connectionManager.connectionState
    val pairedServer: StateFlow<PairedServerConfig?> = connectionManager.pairedServer
    val snapshot: StateFlow<StateSnapshotDto?> = connectionManager.snapshot
    val perksMetadata: StateFlow<PerksMetadataDto?> = connectionManager.perksMetadata
    val clockOffsetMs: StateFlow<Long> = connectionManager.clockOffsetMs
    val lastError: StateFlow<String?> = connectionManager.lastError

    val champions: StateFlow<List<ChampionSummary>> = ddragon.champions
    val spells: StateFlow<List<SummonerSpellSummary>> = ddragon.spells
    val patchVersion: StateFlow<String> = ddragon.patchVersion

    val localPresets: StateFlow<List<LocalRunePreset>> = runePresetStore.presetsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _queueWatchEnabled = MutableStateFlow(false)
    val queueWatchEnabled: StateFlow<Boolean> = _queueWatchEnabled.asStateFlow()

    private val _pairingStatus = MutableStateFlow<String?>(null)
    val pairingStatus: StateFlow<String?> = _pairingStatus.asStateFlow()

    private val _actionInFlight = MutableStateFlow(false)
    val actionInFlight: StateFlow<Boolean> = _actionInFlight.asStateFlow()

    init {
        viewModelScope.launch {
            ddragon.loadAndRefresh()
        }
    }

    fun clearError() {
        connectionManager.clearError()
        _pairingStatus.value = null
    }

    fun setQueueWatchEnabled(enabled: Boolean) {
        _queueWatchEnabled.value = enabled
        if (enabled) {
            CompanionForegroundService.start(appContext)
        } else {
            CompanionForegroundService.stop(appContext)
        }
    }

    fun pairFromQrJson(rawQr: String) {
        val parsed = runCatching {
            json.decodeFromString<QrPairingPayload>(rawQr.trim())
        }.getOrElse {
            _pairingStatus.value = "Invalid QR code format"
            return
        }
        pair(parsed)
    }

    fun pairManual(ip: String, portStr: String, fp: String, code: String) {
        val port = portStr.toIntOrNull()
        if (ip.isBlank() || port == null || port !in 1024..65535 || fp.isBlank() || code.isBlank()) {
            _pairingStatus.value = "Please enter valid IP, Port, Fingerprint, and Pairing Code"
            return
        }
        pair(
            QrPairingPayload(
                v = 1,
                serverId = "",
                ip = ip.trim(),
                port = port,
                fp = fp.trim().uppercase(),
                code = code.trim()
            )
        )
    }

    private fun pair(payload: QrPairingPayload) {
        viewModelScope.launch {
            _actionInFlight.value = true
            _pairingStatus.value = "Pairing with PC..."
            val result = connectionManager.pairWithPayload(payload)
            _actionInFlight.value = false
            result.onSuccess {
                _pairingStatus.value = null
            }.onFailure { err ->
                _pairingStatus.value = err.message ?: "Pairing failed"
            }
        }
    }

    fun reconnectNow() = connectionManager.reconnectNow()

    fun unpair() {
        viewModelScope.launch {
            setQueueWatchEnabled(false)
            connectionManager.unpair()
        }
    }

    fun sendReadyCheck(decision: String) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.sendReadyCheck(decision)
            _actionInFlight.value = false
        }
    }

    fun hoverChampion(championId: Int) {
        viewModelScope.launch {
            connectionManager.hoverChampion(championId)
        }
    }

    fun lockChampion(championId: Int, actionType: String) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.lockChampion(championId, actionType)
            _actionInFlight.value = false
        }
    }

    fun updateSummonerSpells(spell1Id: Int, spell2Id: Int) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.updateSummonerSpells(spell1Id, spell2Id)
            _actionInFlight.value = false
        }
    }

    fun respondSwap(kind: String, id: Long, decision: String) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.respondSwap(kind, id, decision)
            _actionInFlight.value = false
        }
    }

    fun benchSwap(championId: Int) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.benchSwap(championId)
            _actionInFlight.value = false
        }
    }

    fun selectRunePage(pageId: Long) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.selectRunePage(pageId)
            _actionInFlight.value = false
        }
    }

    fun applyRunePage(
        targetPageId: Long?,
        name: String,
        primaryStyleId: Int,
        subStyleId: Int,
        selectedPerkIds: List<Int>
    ) {
        viewModelScope.launch {
            _actionInFlight.value = true
            connectionManager.applyRunePage(
                ApplyRunePageRequest(
                    targetPageId = targetPageId,
                    name = name.ifBlank { "Mobile Page" },
                    primaryStyleId = primaryStyleId,
                    subStyleId = subStyleId,
                    selectedPerkIds = selectedPerkIds
                )
            )
            _actionInFlight.value = false
        }
    }

    fun saveLocalPreset(
        name: String,
        primaryStyleId: Int,
        subStyleId: Int,
        selectedPerkIds: List<Int>
    ) {
        viewModelScope.launch {
            runePresetStore.savePreset(
                LocalRunePreset(
                    id = UUID.randomUUID().toString(),
                    name = name.ifBlank { "Saved Preset" },
                    primaryStyleId = primaryStyleId,
                    subStyleId = subStyleId,
                    selectedPerkIds = selectedPerkIds,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteLocalPreset(id: String) {
        viewModelScope.launch {
            runePresetStore.deletePreset(id)
        }
    }
}
