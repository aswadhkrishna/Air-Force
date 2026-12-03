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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.airforce.boost.model.AdbConnectionState
import com.airforce.boost.shell.AdbEndpointFormState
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
    var hostManualOverride by rememberSaveable { mutableStateOf(false) }
    var lastSyncedHost by rememberSaveable { mutableStateOf("") }
    var pairingPortInput by rememberSaveable { mutableStateOf("") }
    var pairingPortManualOverride by rememberSaveable { mutableStateOf(false) }
    var lastSyncedPairingPort by rememberSaveable { mutableStateOf<Int?>(null) }
    var pairingCodeInput by rememberSaveable { mutableStateOf("") }
    var connectPortInput by rememberSaveable { mutableStateOf("") }
    var connectPortManualOverride by rememberSaveable { mutableStateOf(false) }
    var lastSyncedConnectPort by rememberSaveable { mutableStateOf<Int?>(null) }

    var hostFocused by remember { mutableStateOf(false) }
    var pairingPortFocused by remember { mutableStateOf(false) }
    var connectPortFocused by remember { mutableStateOf(false) }
    var settingsLaunchError by remember { mutableStateOf<String?>(null) }

    fun currentFormState() = AdbEndpointFormState(
        hostInput = hostInput,
        hostManualOverride = hostManualOverride,
        pairingPortInput = pairingPortInput,
        pairingPortManualOverride = pairingPortManualOverride,
        pairingCodeInput = pairingCodeInput,
        connectPortInput = connectPortInput,
        connectPortManualOverride = connectPortManualOverride,
        lastSyncedHost = lastSyncedHost,
        lastSyncedPairingPort = lastSyncedPairingPort,
        lastSyncedConnectPort = lastSyncedConnectPort
    )

    fun applyFormState(next: AdbEndpointFormState) {
        hostInput = next.hostInput
        hostManualOverride = next.hostManualOverride
        lastSyncedHost = next.lastSyncedHost
        pairingPortInput = next.pairingPortInput
        pairingPortManualOverride = next.pairingPortManualOverride
        lastSyncedPairingPort = next.lastSyncedPairingPort
        pairingCodeInput = next.pairingCodeInput
        connectPortInput = next.connectPortInput
        connectPortManualOverride = next.connectPortManualOverride
        lastSyncedConnectPort = next.lastSyncedConnectPort
    }

    LaunchedEffect(
        adbState.discoveredHost,
        adbState.discoveredPairingPort,
        adbState.discoveredConnectPort,
        adbState.isScanningMdns,
        hostFocused,
        pairingPortFocused,
        connectPortFocused
    ) {
        applyFormState(
            currentFormState().syncWithDiscovery(
                adbState = adbState,
                hostFocused = hostFocused,
                pairingPortFocused = pairingPortFocused,
                connectPortFocused = connectPortFocused
            )
        )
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
                val transportHint = if (adbState.discoveredConnectTransport.isNotEmpty()) " (${adbState.discoveredConnectTransport})" else ""
                Text(
                    text = "Pairing Port: ${adbState.discoveredPairingPort?.toString() ?: "--"}  |  Connect Port: ${adbState.discoveredConnectPort?.toString() ?: "--"}$transportHint",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = AirForceColors.TextSecondary
                )
                if (adbState.isPaired) {
                    Text(
                        text = "Pairing Confirmed: ${adbState.pairedEndpoint.ifEmpty { "Device trusts Air-Force key" }}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = AirForceColors.TacticalEmerald
                    )
                }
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
            onValueChange = { applyFormState(currentFormState().withHostChanged(it)) },
            label = { Text("Device IP / Host") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { hostFocused = it.isFocused }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = pairingPortInput,
                onValueChange = { applyFormState(currentFormState().withPairingPortChanged(it)) },
                label = { Text("Pairing Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { pairingPortFocused = it.isFocused }
            )
            OutlinedTextField(
                value = pairingCodeInput,
                onValueChange = { applyFormState(currentFormState().withPairingCodeChanged(it)) },
                label = { Text("6-Digit Code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }

        Button(
            onClick = {
                val explicitConnectPort = if (connectPortManualOverride) connectPortInput else ""
                onPairAndConnect(hostInput, pairingPortInput, pairingCodeInput, explicitConnectPort)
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
                onValueChange = { applyFormState(currentFormState().withConnectPortChanged(it)) },
                label = { Text("Port or IP:Port (e.g. 5555)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { connectPortFocused = it.isFocused }
            )
            OutlinedButton(
                onClick = { onConnectDirect(hostInput, connectPortInput) },
                enabled = !isBusy,
                border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan)
            ) {
                Text("Connect")
            }
        }

        val discoveredConnect = adbState.discoveredConnectPort
        if (discoveredConnect != null && connectPortManualOverride && connectPortInput != discoveredConnect.toString()) {
            OutlinedButton(
                onClick = { applyFormState(currentFormState().applyDiscoveredConnectPort(discoveredConnect)) },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan.copy(alpha = 0.5f))
            ) {
                Text("Use live mDNS port ($discoveredConnect)")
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
