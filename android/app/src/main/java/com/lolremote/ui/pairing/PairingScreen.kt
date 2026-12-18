package com.lolremote.ui.pairing

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lolremote.data.network.ConnectionState
import com.lolremote.data.storage.PairedServerConfig
import com.lolremote.ui.theme.EmeraldGreen
import com.lolremote.ui.theme.HextechGold

@Composable
fun PairingScreen(
    pairedServer: PairedServerConfig?,
    connectionState: ConnectionState,
    pairingStatus: String?,
    busy: Boolean,
    onScanQr: (String) -> Unit,
    onManualPair: (String, String, String, String) -> Unit,
    onReconnect: () -> Unit,
    onUnpair: () -> Unit,
    onBackToLobby: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var showScanner by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("38443") }
    var fp by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var jsonPaste by remember { mutableStateOf("") }
    var scannerError by remember { mutableStateOf<String?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scannerError = null
            showScanner = true
        } else {
            scannerError = "Разрешите доступ к камере для сканирования QR-кода"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "LoL LAN Компаньон",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = HextechGold
        )
        Text(
            text = "Подключитесь к ПК по домашнему Wi-Fi для управления лобби и выбором чемпиона.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (pairedServer != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Привязанный ПК: ${pairedServer.serverName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Адрес: ${pairedServer.lastIp}:${pairedServer.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Статус: ${
                            when (connectionState) {
                                ConnectionState.Connected -> "Подключено"
                                ConnectionState.Connecting -> "Подключение..."
                                ConnectionState.SearchingLan -> "Поиск ПК в сети (mDNS)..."
                                is ConnectionState.Disconnected -> "Отключено (${connectionState.reason})"
                                ConnectionState.Unpaired -> "Не привязан"
                            }
                        }",
                        color = if (connectionState == ConnectionState.Connected) {
                            EmeraldGreen
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onReconnect, modifier = Modifier.weight(1f)) {
                            Text("Переподключить")
                        }
                        OutlinedButton(onClick = onUnpair, modifier = Modifier.weight(1f)) {
                            Text("Отвязать")
                        }
                    }
                    if (onBackToLobby != null) {
                        TextButton(
                            onClick = onBackToLobby,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Перейти в лобби")
                        }
                    }
                }
            }
        }

        Button(
            onClick = {
                scannerError = null
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    showScanner = true
                } else {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text("Сканировать QR-код ПК", fontWeight = FontWeight.SemiBold)
        }

        val message = pairingStatus ?: scannerError
        if (message != null) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    text = message,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        TextButton(onClick = { showManual = !showManual }) {
            Text(if (showManual) "Скрыть ручной ввод" else "Ввести данные вручную")
        }

        if (showManual) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = jsonPaste,
                        onValueChange = { jsonPaste = it },
                        label = { Text("Или вставьте JSON из QR целиком") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (jsonPaste.isNotBlank()) {
                        OutlinedButton(
                            onClick = { onScanQr(jsonPaste) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Подключиться по JSON")
                        }
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { ip = it },
                        label = { Text("IP адрес ПК (например, 192.168.1.42)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text("Порт") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fp,
                        onValueChange = { fp = it },
                        label = { Text("Отпечаток TLS (64 hex-символа)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text("Одноразовый код") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onManualPair(ip, port, fp, code) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Привязать вручную")
                    }
                }
            }
        }
    }

    if (showScanner) {
        QrScannerDialog(
            onQrScanned = { raw ->
                showScanner = false
                onScanQr(raw)
            },
            onError = { err ->
                showScanner = false
                scannerError = err
            },
            onDismiss = { showScanner = false }
        )
    }
}
