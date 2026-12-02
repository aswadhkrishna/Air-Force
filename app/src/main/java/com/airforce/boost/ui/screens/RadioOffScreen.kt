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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airforce.boost.model.BtConnectionDetection
import com.airforce.boost.ui.AirForceViewModel
import com.airforce.boost.ui.components.MetricTile
import com.airforce.boost.ui.components.OperationStatusBanner
import com.airforce.boost.ui.components.ProbeErrorsCard
import com.airforce.boost.ui.components.SectionHeader
import com.airforce.boost.ui.components.StatusPill
import com.airforce.boost.ui.components.TacticalCard
import com.airforce.boost.ui.theme.AirForceColors

@Composable
fun RadioOffScreen(viewModel: AirForceViewModel) {
    val radioOffActive by viewModel.radioOffActive.collectAsStateWithLifecycle()
    val radioStatus by viewModel.radioStatus.collectAsStateWithLifecycle()
    val operationStatus by viewModel.operationStatus.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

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
                        text = "RADIO-OFF",
                        style = MaterialTheme.typography.headlineMedium,
                        color = AirForceColors.TextPrimary
                    )
                    Text(
                        text = "Clean Signal Gaming Mode for Mobile Data",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AirForceColors.TextSecondary
                    )
                }
                StatusPill(
                    label = if (radioOffActive) "CLEAN SIGNAL" else "NORMAL RADIO",
                    color = if (radioOffActive) AirForceColors.TacticalEmerald else AirForceColors.TextMuted
                )
            }
        }

        item {
            TacticalCard(
                borderColor = if (radioOffActive) AirForceColors.TacticalEmerald.copy(alpha = 0.6f)
                else AirForceColors.HairlineBorder
            ) {
                SectionHeader(
                    title = "Radio Noise Elimination",
                    subtitle = "Keeps Mobile Data ON while shutting down WiFi, NFC, GPS polling, and idle Bluetooth."
                )
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = viewModel::activateRadioOff,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AirForceColors.AfterburnerCyan,
                            contentColor = AirForceColors.ObsidianBg
                        )
                    ) {
                        Icon(Icons.Rounded.AirplanemodeActive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("RADIO-OFF ON", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = viewModel::restoreRadioOff,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextPrimary)
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("RESTORE ALL", fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = viewModel::refreshRadioStatus,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextSecondary)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh Live Radio Status")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    label = "Mobile Data",
                    value = if (radioStatus.mobileDataOn) "ON" else "OFF",
                    accent = if (radioStatus.mobileDataOn) AirForceColors.TacticalEmerald else AirForceColors.ThermalCrimson,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "WiFi Radio",
                    value = if (radioStatus.wifiOn) "ON" else "OFF",
                    accent = if (!radioStatus.wifiOn) AirForceColors.AfterburnerCyan else AirForceColors.AmberAlert,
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
                    label = "Bluetooth",
                    value = if (radioStatus.bluetoothOn) "ON" else "OFF",
                    accent = if (radioStatus.btConnected) AirForceColors.TacticalEmerald else AirForceColors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "GPS / Location",
                    value = if (radioStatus.locationOn) "ON" else "OFF",
                    accent = if (!radioStatus.locationOn) AirForceColors.AfterburnerCyan else AirForceColors.AmberAlert,
                    modifier = Modifier.weight(1f)
                )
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

        if (radioStatus.probeErrors.isNotEmpty()) {
            item {
                ProbeErrorsCard(
                    title = "Radio Probe Errors",
                    errors = radioStatus.probeErrors
                )
            }
        }

        item {
            TacticalCard {
                SectionHeader(
                    title = "Smart Bluetooth Coexistence",
                    subtitle = "Auto-detects connected A2DP / HFP gaming headsets before toggling Bluetooth"
                )
                Spacer(modifier = Modifier.height(10.dp))
                RadioRuleRow("Mobile Data", "Kept ON if already enabled (skipped when originally OFF)")
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                RadioRuleRow("WiFi Background Scan", "Disabled to reduce 2.4GHz/5GHz antenna contention")
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                RadioRuleRow(
                    "Bluetooth Headset",
                    when (radioStatus.btDetection) {
                        BtConnectionDetection.CONNECTED ->
                            "Connected (${radioStatus.btDeviceName ?: "Audio Device"}) — kept ON, BLE scan killed"
                        BtConnectionDetection.DISCONNECTED ->
                            if (radioStatus.bluetoothOn) "Clearly disconnected — auto-disabled when RadioOff activates"
                            else "Already OFF"
                        BtConnectionDetection.UNCERTAIN ->
                            "Connection state uncertain — Bluetooth left untouched for safety"
                    }
                )
                HorizontalDivider(color = AirForceColors.HairlineBorder)
                RadioRuleRow("NFC & GPS", "Disables NFC and location background scanning")
            }
        }
    }
}

@Composable
private fun RadioRuleRow(title: String, detail: String) {
    Column(modifier = Modifier.fillMaxWidth().let { it }) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = AirForceColors.TextPrimary
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = AirForceColors.TextSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}
