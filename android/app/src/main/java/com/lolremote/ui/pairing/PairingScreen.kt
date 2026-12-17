package com.lolremote.ui.pairing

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
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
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
    var showManual by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("38443") }
    var fp by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var scannerError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "LoL LAN Companion",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = HextechGold
        )
        Text(
            text = "Connect to your PC over local Wi-Fi for remote pre-game lobby actions.",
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
                        text = "Paired PC: ${pairedServer.serverName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Address: ${pairedServer.lastIp}:${pairedServer.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Status: ${
                            when (connectionState) {
                                ConnectionState.Connected -> "Connected"
                                ConnectionState.Connecting -> "Connecting..."
                                ConnectionState.SearchingLan -> "Searching LAN (mDNS)..."
                                is ConnectionState.Disconnected -> "Disconnected (${connectionState.reason})"
                                ConnectionState.Unpaired -> "Unpaired"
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
                            Text("Reconnect Now")
                        }
                        OutlinedButton(onClick = onUnpair, modifier = Modifier.weight(1f)) {
                            Text("Unpair")
                        }
                    }
                    if (onBackToLobby != null) {
                        TextButton(
                            onClick = onBackToLobby,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Go to Lobby")
                        }
                    }
                }
            }
        }

        Button(
            onClick = {
                scannerError = null
                val options = GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .enableAutoZoom()
                    .build()
                val scanner = GmsBarcodeScanning.getClient(context, options)
                scanner.startScan()
                    .addOnSuccessListener { barcode ->
                        val raw = barcode.rawValue
                        if (!raw.isNullOrBlank()) {
                            onScanQr(raw)
                        } else {
                            scannerError = "QR code had no readable payload"
                        }
                    }
                    .addOnFailureListener { err ->
                        scannerError = err.message ?: "QR scanner unavailable"
                    }
            },
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text("Scan Desktop QR Code", fontWeight = FontWeight.SemiBold)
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
            Text(if (showManual) "Hide Manual Entry" else "Enter Connection Details Manually")
        }

        if (showManual) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { ip = it },
                        label = { Text("Desktop LAN IP (e.g. 192.168.1.42)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fp,
                        onValueChange = { fp = it },
                        label = { Text("TLS Fingerprint (64 hex chars)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text("One-Time Pairing Code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onManualPair(ip, port, fp, code) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Pair Manually")
                    }
                }
            }
        }
    }
}
