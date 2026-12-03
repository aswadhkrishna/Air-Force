package com.airforce.boost.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airforce.boost.engine.TelemetryThresholds
import com.airforce.boost.ui.AirForceViewModel
import com.airforce.boost.ui.components.AdbConnectDialog
import com.airforce.boost.ui.components.MetricTile
import com.airforce.boost.ui.components.ModuleToggleRow
import com.airforce.boost.ui.components.OperationStatusBanner
import com.airforce.boost.ui.components.PrivilegeBanner
import com.airforce.boost.ui.components.SectionHeader
import com.airforce.boost.ui.components.StatusPill
import com.airforce.boost.ui.components.TacticalCard
import com.airforce.boost.ui.theme.AirForceColors

@Composable
fun CommandScreen(viewModel: AirForceViewModel) {
    val privilege by viewModel.privilegeState.collectAsStateWithLifecycle()
    val adbState by viewModel.adbState.collectAsStateWithLifecycle()
    val operationStatus by viewModel.operationStatus.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val boostActive by viewModel.boostActive.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    var showAdbDialog by rememberSaveable { mutableStateOf(false) }

    if (showAdbDialog) {
        AdbConnectDialog(
            adbState = adbState,
            onDismiss = { showAdbDialog = false },
            onStartMdns = viewModel::startAdbMdns,
            onStopMdns = viewModel::stopAdbMdns,
            onPairAndConnect = viewModel::pairAndConnectAdb,
            onConnectDirect = viewModel::connectAdbDirect,
            onAutoConnect = viewModel::autoConnectAdb,
            onDisconnect = viewModel::disconnectAdb
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.FlightTakeoff,
                        contentDescription = null,
                        tint = AirForceColors.AfterburnerCyan,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "AIR-FORCE",
                            style = MaterialTheme.typography.headlineMedium,
                            color = AirForceColors.TextPrimary
                        )
                        Text(
                            text = "BGMI Thermal & Latency Flight Deck",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AirForceColors.TextSecondary
                        )
                    }
                }
                StatusPill(
                    label = if (boostActive) "BOOST ON" else "STANDBY",
                    color = if (boostActive) AirForceColors.TacticalEmerald else AirForceColors.TextMuted
                )
            }
        }

        item {
            PrivilegeBanner(
                privilegeState = privilege,
                onOpenAdbConnect = { showAdbDialog = true },
                onRequestShizuku = viewModel::requestShizukuPermission,
                onRefresh = viewModel::refreshPrivileges
            )
        }

        if (operationStatus != null) {
            val status = operationStatus!!
            item {
                OperationStatusBanner(
                    status = status,
                    onDismiss = viewModel::dismissOperationStatus
                )
            }
        }

        item {
            TacticalCard(
                borderColor = if (boostActive) AirForceColors.TacticalEmerald.copy(alpha = 0.6f)
                else AirForceColors.AfterburnerCyan.copy(alpha = 0.4f)
            ) {
                SectionHeader(
                    title = "Flight Command Deck",
                    subtitle = "Target: ${config.targetPackage} • ${config.downscaleFactor}x @ ${config.targetFps} FPS"
                )
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { viewModel.activateBoost(launchGame = false) },
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AirForceColors.AfterburnerCyan,
                            contentColor = AirForceColors.ObsidianBg
                        )
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = AirForceColors.ObsidianBg
                            )
                        } else {
                            Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("BOOST ON", fontWeight = FontWeight.Bold)
                        }
                    }

                    Button(
                        onClick = { viewModel.activateBoost(launchGame = true) },
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AirForceColors.TacticalEmerald,
                            contentColor = AirForceColors.ObsidianBg
                        )
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("BOOST & PLAY", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = viewModel::deactivateBoost,
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AirForceColors.AmberAlert.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = AirForceColors.AmberAlert
                    )
                ) {
                    Icon(Icons.Rounded.AcUnit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("COOL-DOWN & RESTORE (BOOST OFF)", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "CPU Temp",
                    value = telemetry.cpuTempC?.let { "${it}°C" } ?: "--°C",
                    accent = when {
                        (telemetry.cpuTempC ?: 0f) >= TelemetryThresholds.CPU_HIGH_TEMP_C -> AirForceColors.ThermalCrimson
                        (telemetry.cpuTempC ?: 0f) >= TelemetryThresholds.CPU_WARM_TEMP_C -> AirForceColors.AmberAlert
                        else -> AirForceColors.TacticalEmerald
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Skin Temp",
                    value = telemetry.skinTempC?.let { "${it}°C" } ?: "--°C",
                    accent = when {
                        (telemetry.skinTempC ?: 0f) >= TelemetryThresholds.SKIN_HIGH_TEMP_C -> AirForceColors.ThermalCrimson
                        (telemetry.skinTempC ?: 0f) >= TelemetryThresholds.SKIN_WARM_TEMP_C -> AirForceColors.AmberAlert
                        else -> AirForceColors.AfterburnerCyan
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Free RAM",
                    value = if (telemetry.freeRamMb >= 0) "${telemetry.freeRamMb} MB" else "-- MB",
                    accent = AirForceColors.AfterburnerCyan,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Boost Sub-Modules",
                    subtitle = "Toggle individual optimizations from the BGMI Boost Suite"
                )
                Spacer(modifier = Modifier.height(8.dp))

                ModuleToggleRow(
                    title = "60Hz Display Lock",
                    subtitle = "Eliminates judder & prevents thermal ramp",
                    checked = config.lockRefreshRate,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(lockRefreshRate = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Game Mode Downscale (${config.downscaleFactor}x)",
                    subtitle = "Sets cmd game custom mode & ${config.targetFps} FPS cap",
                    checked = config.gameModeDownscale,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(gameModeDownscale = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Zero-Latency Touch & 0x Animations",
                    subtitle = "Tap threshold 0, touch blocking 0, window/anim scale 0.0",
                    checked = config.zeroLatencyTouch,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(zeroLatencyTouch = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Low-Latency WiFi Scan & Power Save",
                    subtitle = "Disables WiFi background scanning & WiFi power save",
                    checked = config.networkDnsFix,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(networkDnsFix = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Cloudflare 1.1.1.1 Private DNS (Opt-in)",
                    subtitle = "Sets Private DNS to one.one.one.one during Boost (restored on Cool-Down)",
                    checked = config.cloudflarePrivateDns,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(cloudflarePrivateDns = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "DND Heads-Up Blocker",
                    subtitle = "Stops WhatsApp & call popups over gameplay",
                    checked = config.blockHeadsUp,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(blockHeadsUp = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Freeze CPU Hogs (Opt-in)",
                    subtitle = "Kills GMS workers, Google App & background social apps",
                    checked = config.freezeCpuHogs,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(freezeCpuHogs = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Audio HAL Robotic Sound Fix",
                    subtitle = "Disables UI click, DTMF & touch vibration overhead",
                    checked = config.audioHalFix,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(audioHalFix = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Doze & Standby Active Lock",
                    subtitle = "Whitelists BGMI from Doze and locks Active standby bucket",
                    checked = config.dozeWhitelist,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(dozeWhitelist = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Auto RadioOff on Boost (Opt-in)",
                    subtitle = "Kills NFC/GPS/BLE scan interference (keeps WiFi ON for Wireless ADB)",
                    checked = config.autoRadioOffOnBoost,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(autoRadioOffOnBoost = checked) }
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "RAM Trim & Network Unrestrict",
                    subtitle = "Trims 512MB app caches & disables restricted networking",
                    checked = config.ramCleanup,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(ramCleanup = checked) }
                    }
                )
            }
        }
    }
}
