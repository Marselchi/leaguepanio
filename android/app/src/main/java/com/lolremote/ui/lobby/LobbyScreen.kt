package com.lolremote.ui.lobby

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lolremote.data.network.ConnectionState
import com.lolremote.data.protocol.StateSnapshotDto
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold

@Composable
fun LobbyScreen(
    serverName: String,
    connectionState: ConnectionState,
    snapshot: StateSnapshotDto?,
    queueWatchEnabled: Boolean,
    onToggleQueueWatch: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    onOpenRunes: () -> Unit,
    onOpenPairing: () -> Unit
) {
    val phase = snapshot?.gameflowPhase ?: "None"
    val lcuConnected = snapshot?.lcuConnected == true

    val phaseTitle = when {
        connectionState != ConnectionState.Connected -> when (connectionState) {
            ConnectionState.SearchingLan -> "Searching for PC on Wi-Fi..."
            ConnectionState.Connecting -> "Connecting to $serverName..."
            is ConnectionState.Disconnected -> "Disconnected: ${connectionState.reason}"
            ConnectionState.Unpaired -> "Not Paired"
            ConnectionState.Connected -> ""
        }
        !lcuConnected -> "Waiting for League Client"
        phase == "Matchmaking" -> "In Queue — Listening for Match..."
        phase == "Lobby" -> "In Lobby"
        phase == "InProgress" || phase == "Loading" || phase == "GameStart" -> "Match In Progress (Read-Only)"
        else -> "League Client Connected ($phase)"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = serverName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = HextechGold
                )
                Text(
                    text = if (connectionState == ConnectionState.Connected) "LAN Connected" else "Offline",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (connectionState == ConnectionState.Connected) EmeraldGreen else MaterialTheme.colorScheme.error
                )
            }
            IconButton(onClick = onOpenPairing) {
                Icon(Icons.Default.Settings, contentDescription = "Server Settings")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = phaseTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (phase == "Matchmaking") {
                        "Keep Active Queue Watch on to receive a full-screen ReadyCheck alert even when your screen is locked."
                    } else if (phase == "InProgress" || phase == "Loading") {
                        "Remote pre-game write actions are locked while in game."
                    } else {
                        "All actions require an explicit tap — no automatic queue accept or auto-pick."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (connectionState is ConnectionState.Disconnected) {
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = onReconnect) {
                        Text("Reconnect Now")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = ArcaneBlue
                    )
                    Column {
                        Text(
                            text = "Active Queue Watch",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Keeps WebSocket alive in background & alerts on match pop",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = queueWatchEnabled,
                    onCheckedChange = onToggleQueueWatch
                )
            }
        }

        OutlinedButton(
            onClick = onOpenRunes,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Manage Runes & Phone Presets")
        }
    }
}
