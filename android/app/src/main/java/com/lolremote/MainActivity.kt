package com.lolremote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.lolremote.ui.MainViewModel
import com.lolremote.ui.champselect.ChampSelectScreen
import com.lolremote.ui.lobby.LobbyScreen
import com.lolremote.ui.navigation.ChampSelectRoute
import com.lolremote.ui.navigation.LobbyRoute
import com.lolremote.ui.navigation.PairingRoute
import com.lolremote.ui.navigation.RunesRoute
import com.lolremote.ui.pairing.PairingScreen
import com.lolremote.ui.runes.RunesScreen
import com.lolremote.ui.theme.LoLRemoteTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            LoLRemoteTheme {
                LoLRemoteRoot()
            }
        }
    }
}

@Composable
private fun LoLRemoteRoot(viewModel: MainViewModel = hiltViewModel()) {
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val pairedServer by viewModel.pairedServer.collectAsStateWithLifecycle()
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val perksMetadata by viewModel.perksMetadata.collectAsStateWithLifecycle()
    val clockOffsetMs by viewModel.clockOffsetMs.collectAsStateWithLifecycle()
    val lastError by viewModel.lastError.collectAsStateWithLifecycle()
    val pairingStatus by viewModel.pairingStatus.collectAsStateWithLifecycle()
    val busy by viewModel.actionInFlight.collectAsStateWithLifecycle()
    val queueWatchEnabled by viewModel.queueWatchEnabled.collectAsStateWithLifecycle()
    val champions by viewModel.champions.collectAsStateWithLifecycle()
    val spells by viewModel.spells.collectAsStateWithLifecycle()
    val localPresets by viewModel.localPresets.collectAsStateWithLifecycle()

    val backStack = rememberNavBackStack(
        if (pairedServer == null) PairingRoute else LobbyRoute
    )

    // Automatically route based on pairing & gameflow transitions while preserving RunesRoute
    LaunchedEffect(pairedServer, snapshot?.gameflowPhase, snapshot?.readyCheck?.state) {
        val currentTop = backStack.lastOrNull()
        if (pairedServer == null) {
            if (currentTop != PairingRoute) {
                backStack.clear()
                backStack.add(PairingRoute)
            }
            return@LaunchedEffect
        }

        val phase = snapshot?.gameflowPhase
        val isReadyCheck = phase == "ReadyCheck" ||
            snapshot?.readyCheck?.state.equals("InProgress", ignoreCase = true)

        if (isReadyCheck) {
            if (currentTop != LobbyRoute) {
                backStack.clear()
                backStack.add(LobbyRoute)
            }
        } else if (phase == "ChampSelect" && snapshot?.champSelect != null) {
            if (currentTop != ChampSelectRoute && currentTop != RunesRoute) {
                backStack.clear()
                backStack.add(LobbyRoute)
                backStack.add(ChampSelectRoute)
            }
        } else if (currentTop == PairingRoute) {
            backStack.clear()
            backStack.add(LobbyRoute)
        } else if (currentTop == ChampSelectRoute && phase != "ChampSelect") {
            backStack.clear()
            backStack.add(LobbyRoute)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = backStack,
            onBack = {
                if (backStack.size > 1) {
                    backStack.removeLastOrNull()
                }
            },
            entryProvider = entryProvider<NavKey> {
                entry<PairingRoute> {
                    PairingScreen(
                        pairedServer = pairedServer,
                        connectionState = connectionState,
                        pairingStatus = pairingStatus,
                        busy = busy,
                        onScanQr = viewModel::pairFromQrJson,
                        onManualPair = viewModel::pairManual,
                        onReconnect = viewModel::reconnectNow,
                        onUnpair = viewModel::unpair,
                        onBackToLobby = if (pairedServer != null) {
                            {
                                backStack.clear()
                                backStack.add(LobbyRoute)
                            }
                        } else null
                    )
                }

                entry<LobbyRoute> {
                    LobbyScreen(
                        serverName = pairedServer?.serverName ?: "ПК",
                        connectionState = connectionState,
                        snapshot = snapshot,
                        queueWatchEnabled = queueWatchEnabled,
                        lastError = lastError,
                        onToggleQueueWatch = viewModel::setQueueWatchEnabled,
                        onAcceptReadyCheck = { viewModel.sendReadyCheck("accept") },
                        onDeclineReadyCheck = { viewModel.sendReadyCheck("decline") },
                        onReconnect = viewModel::reconnectNow,
                        onOpenRunes = { backStack.add(RunesRoute) },
                        onOpenPairing = { backStack.add(PairingRoute) }
                    )
                }

                entry<ChampSelectRoute> {
                    val cs = snapshot?.champSelect
                    if (cs != null) {
                        ChampSelectScreen(
                            champSelect = cs,
                            champions = champions,
                            spells = spells,
                            pickableIds = snapshot?.pickableChampionIds.orEmpty(),
                            bannableIds = snapshot?.bannableChampionIds.orEmpty(),
                            runePages = snapshot?.runePages.orEmpty(),
                            currentRunePageId = snapshot?.currentRunePageId,
                            clockOffsetMs = clockOffsetMs,
                            ddragon = viewModel.ddragon,
                            lastError = lastError,
                            busy = busy,
                            onHoverChampion = viewModel::hoverChampion,
                            onLockChampion = viewModel::lockChampion,
                            onUpdateSpells = viewModel::updateSummonerSpells,
                            onRespondSwap = viewModel::respondSwap,
                            onBenchSwap = viewModel::benchSwap,
                            onReroll = viewModel::rerollChampion,
                            onOpenRunes = { backStack.add(RunesRoute) },
                            onDismissError = viewModel::clearError
                        )
                    } else {
                        LobbyScreen(
                            serverName = pairedServer?.serverName ?: "ПК",
                            connectionState = connectionState,
                            snapshot = snapshot,
                            queueWatchEnabled = queueWatchEnabled,
                            lastError = lastError,
                            onToggleQueueWatch = viewModel::setQueueWatchEnabled,
                            onAcceptReadyCheck = { viewModel.sendReadyCheck("accept") },
                            onDeclineReadyCheck = { viewModel.sendReadyCheck("decline") },
                            onReconnect = viewModel::reconnectNow,
                            onOpenRunes = { backStack.add(RunesRoute) },
                            onOpenPairing = { backStack.add(PairingRoute) }
                        )
                    }
                }

                entry<RunesRoute> {
                    RunesScreen(
                        runePages = snapshot?.runePages.orEmpty(),
                        currentRunePageId = snapshot?.currentRunePageId,
                        perksMetadata = perksMetadata,
                        localPresets = localPresets,
                        ddragon = viewModel.ddragon,
                        lastError = lastError,
                        busy = busy,
                        onSelectClientPage = viewModel::selectRunePage,
                        onApplyRunePage = viewModel::applyRunePage,
                        onSaveLocalPreset = viewModel::saveLocalPreset,
                        onDeleteLocalPreset = viewModel::deleteLocalPreset,
                        onDismissError = viewModel::clearError,
                        onBack = { backStack.removeLastOrNull() }
                    )
                }
            }
        )
    }
}
