package com.airforce.boost.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airforce.boost.model.ExecutionMode
import com.airforce.boost.model.GameTarget
import com.airforce.boost.model.LogLevel
import com.airforce.boost.ui.AirForceViewModel
import com.airforce.boost.ui.components.AdbConnectionPanel
import com.airforce.boost.ui.components.ModuleToggleRow
import com.airforce.boost.ui.components.SectionHeader
import com.airforce.boost.ui.components.TacticalCard
import com.airforce.boost.ui.theme.AirForceColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsLogsScreen(viewModel: AirForceViewModel) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val privilege by viewModel.privilegeState.collectAsStateWithLifecycle()
    val adbState by viewModel.adbState.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    var customPkgInput by remember(config.targetPackage) { mutableStateOf(config.targetPackage) }

    DisposableEffect(Unit) {
        viewModel.startAdbMdns()
        onDispose { viewModel.stopAdbMdns() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "CONFIG & LOGS",
                    style = MaterialTheme.typography.headlineMedium,
                    color = AirForceColors.TextPrimary
                )
                Text(
                    text = "Game Profile, Execution Backend & Command Console",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AirForceColors.TextSecondary
                )
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Target Game Package",
                    subtitle = "Choose BGMI Air, BGMI India, or enter any package name"
                )
                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GameTarget.PRESETS.forEach { preset ->
                        FilterChip(
                            selected = config.targetPackage == preset.packageName,
                            onClick = {
                                viewModel.updateConfig {
                                    it.copy(
                                        targetPackage = preset.packageName,
                                        targetActivity = preset.launchActivity ?: it.targetActivity
                                    )
                                }
                            },
                            label = { Text(preset.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AirForceColors.AfterburnerCyan.copy(alpha = 0.2f),
                                selectedLabelColor = AirForceColors.AfterburnerCyan
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customPkgInput,
                        onValueChange = { customPkgInput = it },
                        label = { Text("Package ID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            if (customPkgInput.isNotBlank()) {
                                viewModel.updateConfig { it.copy(targetPackage = customPkgInput.trim()) }
                            }
                        }
                    ) {
                        Text("Apply")
                    }
                }
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Performance Tuning",
                    subtitle = "Downscale, FPS Cap, Refresh Rate & Cool-Down Behavior"
                )
                Spacer(modifier = Modifier.height(8.dp))

                Text("Resolution Downscale", style = MaterialTheme.typography.labelMedium, color = AirForceColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.55f, 0.65f, 0.75f, 0.85f, 1.0f).forEach { scale ->
                        FilterChip(
                            selected = config.downscaleFactor == scale,
                            onClick = { viewModel.updateConfig { it.copy(downscaleFactor = scale) } },
                            label = { Text("${scale}x") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text("Game Mode FPS & Refresh Rate", style = MaterialTheme.typography.labelMedium, color = AirForceColors.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(45, 60, 90).forEach { fps ->
                        FilterChip(
                            selected = config.targetFps == fps,
                            onClick = { viewModel.updateConfig { it.copy(targetFps = fps) } },
                            label = { Text("$fps FPS") }
                        )
                    }
                    listOf(60f, 90f, 120f).forEach { hz ->
                        FilterChip(
                            selected = config.refreshRateHz == hz,
                            onClick = { viewModel.updateConfig { it.copy(refreshRateHz = hz) } },
                            label = { Text("${hz.toInt()}Hz") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                ModuleToggleRow(
                    title = "Root Kernel VM Tweaks (Opt-in)",
                    subtitle = "Sets min_free_kbytes & swappiness only when active backend is Root (restored on Cool-Down)",
                    checked = config.rootVmTweaks,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(rootVmTweaks = checked) }
                    }
                )
                ModuleToggleRow(
                    title = "Cool-Down Battery Saver",
                    subtitle = "Enables low_power=1 on Boost OFF to rapidly cool CPU/GPU",
                    checked = config.coolDownBatterySaver,
                    onCheckedChange = { checked ->
                        viewModel.updateConfig { it.copy(coolDownBatterySaver = checked) }
                    }
                )
            }
        }

        item {
            TacticalCard(borderColor = AirForceColors.AfterburnerCyan.copy(alpha = 0.45f)) {
                SectionHeader(
                    title = "In-App Wireless ADB Connection",
                    subtitle = "Pair via Wireless Debugging 6-digit code or connect directly via Host:Port (UID 2000)"
                )
                Spacer(modifier = Modifier.height(10.dp))
                AdbConnectionPanel(
                    adbState = adbState,
                    onStartMdns = viewModel::startAdbMdns,
                    onStopMdns = viewModel::stopAdbMdns,
                    onPairAndConnect = viewModel::pairAndConnectAdb,
                    onConnectDirect = viewModel::connectAdbDirect,
                    onAutoConnect = viewModel::autoConnectAdb,
                    onDisconnect = viewModel::disconnectAdb
                )
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Privilege Execution Backend",
                    subtitle = "Auto prefers Direct ADB -> Shizuku -> Root -> Local. Selecting a specific mode fails loudly if unavailable."
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExecutionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = privilege.preferredMode == mode,
                            onClick = { viewModel.setExecutionMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionHeader(
                    title = "Execution Console (${logs.size})",
                    subtitle = "Real-time shell output"
                )
                OutlinedButton(
                    onClick = viewModel::clearLogs,
                    border = BorderStroke(1.dp, AirForceColors.HairlineBorder)
                ) {
                    Text("Clear")
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                TacticalCard {
                    Text(
                        text = "No commands executed yet. Tap BOOST ON or Refresh Telemetry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AirForceColors.TextMuted
                    )
                }
            }
        } else {
            items(logs.take(60), key = { it.id }) { entry ->
                val color = when (entry.level) {
                    LogLevel.SUCCESS -> AirForceColors.TacticalEmerald
                    LogLevel.WARN -> AirForceColors.AmberAlert
                    LogLevel.ERROR -> AirForceColors.ThermalCrimson
                    LogLevel.INFO -> AirForceColors.TextSecondary
                }
                Text(
                    text = "[${entry.timestamp}][${entry.tag}] ${entry.message}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = color,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
    }
}
