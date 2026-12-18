package com.lolremote.ui.lobby

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.lolremote.data.protocol.ReadyCheckDto
import com.lolremote.data.protocol.StateSnapshotDto
import com.lolremote.ui.readycheck.ReadyCheckCard
import com.lolremote.ui.theme.ArcaneBlue
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold

@Composable
fun LobbyScreen(
    serverName: String,
    connectionState: ConnectionState,
    snapshot: StateSnapshotDto?,
    queueWatchEnabled: Boolean,
    lastError: String?,
    onToggleQueueWatch: (Boolean) -> Unit,
    onAcceptReadyCheck: () -> Unit,
    onDeclineReadyCheck: () -> Unit,
    onReconnect: () -> Unit,
    onOpenRunes: () -> Unit,
    onOpenPairing: () -> Unit
) {
    val phase = snapshot?.gameflowPhase ?: "None"
    val lcuConnected = snapshot?.lcuConnected == true
    val isReadyCheckActive = phase == "ReadyCheck" ||
        snapshot?.readyCheck?.state.equals("InProgress", ignoreCase = true)

    val phaseTitle = when {
        connectionState != ConnectionState.Connected -> when (connectionState) {
            ConnectionState.SearchingLan -> "Поиск ПК по Wi-Fi..."
            ConnectionState.Connecting -> "Подключение к $serverName..."
            is ConnectionState.Disconnected -> "Отключено: ${connectionState.reason}"
            ConnectionState.Unpaired -> "Не привязан"
            ConnectionState.Connected -> ""
        }
        !lcuConnected -> "Ожидание клиента League"
        isReadyCheckActive -> "Матч найден — подтвердите готовность!"
        phase == "Matchmaking" -> "В очереди — ожидание матча..."
        phase == "Lobby" -> "В лобби"
        phase == "InProgress" || phase == "Loading" || phase == "GameStart" -> "Игра идёт (только просмотр)"
        else -> "Клиент League подключён ($phase)"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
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
                    text = if (connectionState == ConnectionState.Connected) "LAN подключено" else "Офлайн",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (connectionState == ConnectionState.Connected) EmeraldGreen else MaterialTheme.colorScheme.error
                )
            }
            IconButton(onClick = onOpenPairing) {
                Icon(Icons.Default.Settings, contentDescription = "Настройки сервера")
            }
        }

        if (isReadyCheckActive) {
            val activeReadyCheck = snapshot?.readyCheck ?: ReadyCheckDto(
                state = "InProgress",
                playerResponse = "None",
                timerSeconds = 12.0,
                timeRemainingMs = 12_000L
            )
            ReadyCheckCard(
                readyCheck = activeReadyCheck,
                lastError = lastError,
                onAccept = onAcceptReadyCheck,
                onDecline = onDeclineReadyCheck
            )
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
                        "Включите «Показывать уведомления», чтобы получать сигнал о найденном матче даже при выключенном экране."
                    } else if (phase == "InProgress" || phase == "Loading") {
                        "Дистанционные действия заблокированы во время игры."
                    } else {
                        "Все действия выполняются только по вашему нажатию — без автопринятия и автопика."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (connectionState is ConnectionState.Disconnected) {
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = onReconnect) {
                        Text("Переподключить")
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
                            text = "Показывать уведомления",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Держит подключение в фоне и оповещает о найденном матче",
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
            Text("Руны и пресеты на телефоне")
        }
    }
}
