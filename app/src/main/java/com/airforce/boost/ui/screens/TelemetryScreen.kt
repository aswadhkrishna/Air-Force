package com.airforce.boost.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airforce.boost.engine.TelemetryThresholds
import com.airforce.boost.model.FindingSeverity
import com.airforce.boost.ui.AirForceViewModel
import com.airforce.boost.ui.components.MetricTile
import com.airforce.boost.ui.components.OperationStatusBanner
import com.airforce.boost.ui.components.ProbeErrorsCard
import com.airforce.boost.ui.components.SectionHeader
import com.airforce.boost.ui.components.StatusPill
import com.airforce.boost.ui.components.TacticalCard
import com.airforce.boost.ui.theme.AirForceColors

@Composable
fun TelemetryScreen(viewModel: AirForceViewModel) {
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val history by viewModel.sessionHistory.collectAsStateWithLifecycle()
    val isWatching by viewModel.isWatching.collectAsStateWithLifecycle()
    val report by viewModel.diagnosticReport.collectAsStateWithLifecycle()
    val operationStatus by viewModel.operationStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.toggleDiagnosticWatch()
    }

    val thermalColor = when {
        telemetry.thermalLevel >= 3 -> AirForceColors.ThermalCrimson
        telemetry.thermalLevel == 2 -> AirForceColors.AmberAlert
        telemetry.thermalLevel in 0..1 -> AirForceColors.TacticalEmerald
        else -> AirForceColors.TextSecondary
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
                Column {
                    Text(
                        text = "TELEMETRY",
                        style = MaterialTheme.typography.headlineMedium,
                        color = AirForceColors.TextPrimary
                    )
                    Text(
                        text = "Live BGMI-Diag & Boost Stats • ${telemetry.timestamp}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AirForceColors.TextSecondary
                    )
                }
                StatusPill(
                    label = if (isWatching) "LIVE (${history.size})" else "LVL ${if (telemetry.thermalLevel >= 0) telemetry.thermalLevel else "?"}",
                    color = if (isWatching) AirForceColors.AfterburnerCyan else thermalColor
                )
            }
        }

        item {
            TacticalCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (isWatching) {
                                viewModel.toggleDiagnosticWatch()
                            } else if (
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.toggleDiagnosticWatch()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isWatching) AirForceColors.ThermalCrimson else AirForceColors.AfterburnerCyan,
                            contentColor = AirForceColors.ObsidianBg
                        )
                    ) {
                        Icon(
                            imageVector = if (isWatching) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isWatching) "STOP & ANALYZE" else "START 5s WATCH", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = viewModel::refreshTelemetry,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextPrimary)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Snapshot", modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = viewModel::resetJankCounter,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextSecondary)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reset UI Jank")
                    }

                    OutlinedButton(
                        onClick = viewModel::generateReport,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.AfterburnerCyan)
                    ) {
                        Icon(Icons.Rounded.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Root-Cause Report")
                    }
                }
            }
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

        if (telemetry.probeErrors.isNotEmpty()) {
            item {
                ProbeErrorsCard(
                    title = "Telemetry Probe Errors (${telemetry.probeErrors.size})",
                    errors = telemetry.probeErrors
                )
            }
        }

        if (report != null) {
            val activeReport = report!!
            item {
                TacticalCard(
                    borderColor = AirForceColors.AfterburnerCyan.copy(alpha = 0.6f),
                    containerColor = AirForceColors.PanelElevated
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader(
                            title = "Root Cause Analysis",
                            subtitle = "Evaluated ${activeReport.totalSnapshots} snapshot(s)"
                        )
                        OutlinedButton(onClick = viewModel::dismissReport) {
                            Text("Close")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    activeReport.findings.forEach { finding ->
                        val color = when (finding.severity) {
                            FindingSeverity.CRITICAL -> AirForceColors.ThermalCrimson
                            FindingSeverity.WARNING -> AirForceColors.AmberAlert
                            FindingSeverity.INFO -> AirForceColors.TacticalEmerald
                        }
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            Text(
                                text = "[${finding.category}] ${finding.summary}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = color
                            )
                            Text(
                                text = "Fix: ${finding.recommendation}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AirForceColors.TextSecondary
                            )
                        }
                        HorizontalDivider(color = AirForceColors.HairlineBorder)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Thermal Status",
                    value = telemetry.thermalLabel,
                    accent = thermalColor,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Battery",
                    value = buildString {
                        append(if (telemetry.batteryLevel >= 0) "${telemetry.batteryLevel}%" else "--%")
                        telemetry.batteryTempC?.let { append(" (${it}°C)") }
                    },
                    accent = AirForceColors.AfterburnerCyan,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "CPU Temp",
                    value = telemetry.cpuTempC?.let { "${it}°C" } ?: "N/A",
                    accent = when {
                        (telemetry.cpuTempC ?: 0f) > TelemetryThresholds.CPU_HIGH_TEMP_C -> AirForceColors.ThermalCrimson
                        (telemetry.cpuTempC ?: 0f) > TelemetryThresholds.CPU_WARM_TEMP_C -> AirForceColors.AmberAlert
                        else -> AirForceColors.TacticalEmerald
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Skin Temp",
                    value = telemetry.skinTempC?.let { "${it}°C" } ?: "N/A",
                    accent = if ((telemetry.skinTempC ?: 0f) > TelemetryThresholds.SKIN_HIGH_TEMP_C) AirForceColors.AmberAlert else AirForceColors.AfterburnerCyan,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Ping",
                    value = telemetry.pingMs?.let { "${it} ms" } ?: "N/A",
                    accent = if ((telemetry.pingMs ?: 0f) > TelemetryThresholds.HIGH_PING_MS) AirForceColors.AmberAlert else AirForceColors.TacticalEmerald,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "CPU Throttle",
                    value = if (telemetry.cpuThrottled) "THROTTLED" else "NOMINAL",
                    accent = if (telemetry.cpuThrottled) AirForceColors.ThermalCrimson else AirForceColors.TacticalEmerald,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "GPU Load",
                    value = telemetry.gpuLoad,
                    accent = AirForceColors.AfterburnerCyan,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "UI-thread frames (not game FPS)",
                    value = telemetry.jankyFrames?.toString() ?: "N/A",
                    accent = if ((telemetry.jankyFrames ?: 0) > TelemetryThresholds.HIGH_UI_JANK_FRAMES) AirForceColors.AmberAlert else AirForceColors.TacticalEmerald,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            TacticalCard {
                SectionHeader(title = "Audio, Game Mode & Memory")
                Spacer(modifier = Modifier.height(8.dp))
                TelemetryLine("Headset", telemetry.btDeviceLabel)
                TelemetryLine("Audio Output", telemetry.audioOutput)
                TelemetryLine("Game Mode", telemetry.gameMode)
                TelemetryLine(
                    "RAM / BGMI PSS",
                    "${if (telemetry.freeRamMb >= 0) "${telemetry.freeRamMb} MB free" else "N/A"} | PSS: ${telemetry.gamePssKb?.let { "${it} KB" } ?: "N/A"}"
                )
                TelemetryLine(
                    "UI-thread frames (not game FPS)",
                    "Total: ${telemetry.totalFrames ?: "N/A"} | Slow UI: ${telemetry.slowUiFrames ?: "N/A"} | Bitmaps: ${telemetry.slowBitmaps ?: "N/A"}"
                )
                if (telemetry.cpuFreqsKhz.isNotEmpty()) {
                    TelemetryLine(
                        "CPU Clocks (MHz)",
                        telemetry.cpuFreqsKhz.joinToString(", ") { "${it / 1000}" }
                    )
                }
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Background CPU Hogs (>5%)",
                    subtitle = "Processes competing with BGMI for CPU cycles"
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (telemetry.topCpuHogs.isEmpty()) {
                    Text(
                        text = "No background CPU hogs >5% detected.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AirForceColors.TacticalEmerald
                    )
                } else {
                    telemetry.topCpuHogs.forEach { hog ->
                        Text(
                            text = "-> ${hog.name} (${hog.cpuPercent}%)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = AirForceColors.AmberAlert
                        )
                    }
                }
                if (telemetry.activeWakelocks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Active Partial Wakelocks:",
                        style = MaterialTheme.typography.labelMedium,
                        color = AirForceColors.TextMuted
                    )
                    telemetry.activeWakelocks.forEach { wl ->
                        Text(
                            text = wl,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = AirForceColors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = AirForceColors.TextMuted
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = AirForceColors.TextPrimary
        )
    }
}
