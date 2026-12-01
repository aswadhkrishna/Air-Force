package com.airforce.boost.ui.components

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.airforce.boost.model.AdbConnectionState
import com.airforce.boost.ui.theme.AirForceColors

@Composable
fun AdbConnectDialog(
    adbState: AdbConnectionState,
    onDismiss: () -> Unit,
    onStartMdns: () -> Unit,
    onStopMdns: () -> Unit,
    onPairAndConnect: (host: String, pairingPort: String, pairingCode: String, connectPort: String) -> Unit,
    onConnectDirect: (host: String, port: String) -> Unit,
    onAutoConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    DisposableEffect(Unit) {
        onStartMdns()
        onDispose { onStopMdns() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(18.dp),
            color = AirForceColors.PanelSurface,
            border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(
                        title = "In-App Wireless ADB",
                        subtitle = "Direct on-device ADB (UID 2000) without Shizuku"
                    )
                }

                AdbConnectionPanel(
                    adbState = adbState,
                    onStartMdns = onStartMdns,
                    onStopMdns = onStopMdns,
                    onPairAndConnect = onPairAndConnect,
                    onConnectDirect = onConnectDirect,
                    onAutoConnect = onAutoConnect,
                    onDisconnect = onDisconnect
                )

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, AirForceColors.HairlineBorder)
                ) {
                    Text("Close")
                }
            }
        }
    }
}

@Composable
fun AdbConnectionPanel(
    adbState: AdbConnectionState,
    onStartMdns: () -> Unit,
    onStopMdns: () -> Unit,
    onPairAndConnect: (host: String, pairingPort: String, pairingCode: String, connectPort: String) -> Unit,
    onConnectDirect: (host: String, port: String) -> Unit,
    onAutoConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    var hostInput by rememberSaveable { mutableStateOf("127.0.0.1") }
    var hostTouched by rememberSaveable { mutableStateOf(false) }
    var pairingPortInput by rememberSaveable { mutableStateOf("") }
    var pairingPortTouched by rememberSaveable { mutableStateOf(false) }
    var pairingCodeInput by rememberSaveable { mutableStateOf("") }
    var connectPortInput by rememberSaveable { mutableStateOf("") }
    var connectPortTouched by rememberSaveable { mutableStateOf(false) }
    var settingsLaunchError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(adbState.discoveredHost) {
        if (!hostTouched && adbState.discoveredHost.isNotEmpty()) {
            hostInput = adbState.discoveredHost
        }
    }
    LaunchedEffect(adbState.discoveredPairingPort) {
        val port = adbState.discoveredPairingPort
        if (!pairingPortTouched && port != null) {
            pairingPortInput = port.toString()
        }
    }
    LaunchedEffect(adbState.discoveredConnectPort) {
        val port = adbState.discoveredConnectPort
        if (!connectPortTouched && port != null) {
            connectPortInput = port.toString()
        }
    }

    val isBusy = adbState.isPairing || adbState.isConnecting
    val pillColor = when {
        adbState.isConnected -> AirForceColors.TacticalEmerald
        adbState.lastError != null -> AirForceColors.ThermalCrimson
        isBusy -> AirForceColors.AfterburnerCyan
        else -> AirForceColors.AmberAlert
    }
    val pillLabel = when {
        adbState.isPairing -> "PAIRING..."
        adbState.isConnecting -> "CONNECTING..."
        adbState.isConnected -> "CONNECTED (UID ${adbState.shellUid})"
        else -> "DISCONNECTED"
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(label = pillLabel, color = pillColor)
            OutlinedButton(
                onClick = { if (adbState.isScanningMdns) onStopMdns() else onStartMdns() },
                border = BorderStroke(1.dp, AirForceColors.HairlineBorder)
            ) {
                Text(if (adbState.isScanningMdns) "Stop mDNS" else "Scan mDNS")
            }
        }

        Text(
            text = adbState.statusMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = AirForceColors.TextPrimary
        )

        val activeError = settingsLaunchError ?: adbState.lastError
        if (!activeError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = AirForceColors.ThermalCrimson.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, AirForceColors.ThermalCrimson.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "ERROR: $activeError",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = AirForceColors.ThermalCrimson,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = AirForceColors.PanelElevated,
            border = BorderStroke(1.dp, AirForceColors.HairlineBorder)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "mDNS DISCOVERY ${if (adbState.isScanningMdns) "(ACTIVE)" else "(PAUSED)"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = AirForceColors.AfterburnerCyan
                )
                Text(
                    text = "Host: ${adbState.discoveredHost.ifEmpty { "Waiting for Wireless Debugging..." }}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = AirForceColors.TextSecondary
                )
                Text(
                    text = "Pairing Port: ${adbState.discoveredPairingPort?.toString() ?: "--"}  |  Connect Port: ${adbState.discoveredConnectPort?.toString() ?: "--"}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = AirForceColors.TextSecondary
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    settingsLaunchError = null
                    val wirelessIntent = Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        context.startActivity(wirelessIntent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(devIntent)
                        }.onFailure { err ->
                            settingsLaunchError =
                                "Could not open Developer Options (${err.javaClass.simpleName}: ${err.message}). Enable Developer Options in Android Settings -> About Phone."
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan.copy(alpha = 0.6f))
            ) {
                Text("Wireless Debug")
            }

            Button(
                onClick = onAutoConnect,
                enabled = !isBusy,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AirForceColors.TacticalEmerald,
                    contentColor = AirForceColors.ObsidianBg
                )
            ) {
                if (adbState.isConnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AirForceColors.ObsidianBg)
                } else {
                    Text("Auto-Connect", fontWeight = FontWeight.Bold)
                }
            }
        }

        HorizontalDivider(color = AirForceColors.HairlineBorder)

        Text(
            text = "FIRST-TIME PAIRING (ANDROID 11+ WIRELESS DEBUGGING)",
            style = MaterialTheme.typography.labelMedium,
            color = AirForceColors.TextMuted
        )
        Text(
            text = "Open Wireless Debugging in split-screen, tap 'Pair device with pairing code', and enter the Port & 6-digit Code below:",
            style = MaterialTheme.typography.bodySmall,
            color = AirForceColors.TextSecondary
        )

        OutlinedTextField(
            value = hostInput,
            onValueChange = {
                hostTouched = true
                hostInput = it
            },
            label = { Text("Device IP / Host") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = pairingPortInput,
                onValueChange = {
                    pairingPortTouched = true
                    pairingPortInput = it.filter { ch -> ch.isDigit() }
                },
                label = { Text("Pairing Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = pairingCodeInput,
                onValueChange = { pairingCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                label = { Text("6-Digit Code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }

        Button(
            onClick = {
                onPairAndConnect(hostInput, pairingPortInput, pairingCodeInput, connectPortInput)
            },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = AirForceColors.AfterburnerCyan,
                contentColor = AirForceColors.ObsidianBg
            )
        ) {
            if (adbState.isPairing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AirForceColors.ObsidianBg)
                Spacer(modifier = Modifier.width(8.dp))
                Text("PAIRING...", fontWeight = FontWeight.Bold)
            } else {
                Text("PAIR & CONNECT", fontWeight = FontWeight.Bold)
            }
        }

        HorizontalDivider(color = AirForceColors.HairlineBorder)

        Text(
            text = "DIRECT PORT CONNECT (ALREADY PAIRED OR TCP 5555)",
            style = MaterialTheme.typography.labelMedium,
            color = AirForceColors.TextMuted
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = connectPortInput,
                onValueChange = {
                    connectPortTouched = true
                    connectPortInput = it.filter { ch -> ch.isDigit() }
                },
                label = { Text("Connect Port (e.g. 5555)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { onConnectDirect(hostInput, connectPortInput) },
                enabled = !isBusy,
                border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan)
            ) {
                Text("Connect")
            }
        }

        if (adbState.isConnected) {
            OutlinedButton(
                onClick = onDisconnect,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, AirForceColors.ThermalCrimson.copy(alpha = 0.7f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.ThermalCrimson)
            ) {
                Text("Disconnect ADB (${adbState.connectedHost}:${adbState.connectedPort})")
            }
        }
    }
}
