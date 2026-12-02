package com.airforce.boost.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airforce.boost.model.DirtyRestoreState
import com.airforce.boost.model.ExecutionBackend
import com.airforce.boost.model.OperationStatus
import com.airforce.boost.model.PrivilegeState
import com.airforce.boost.ui.theme.AirForceColors

@Composable
fun TacticalCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AirForceColors.HairlineBorder,
    containerColor: Color = AirForceColors.PanelSurface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = AirForceColors.AfterburnerCyan
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = AirForceColors.TextSecondary
            )
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
        }
    }
}

@Composable
fun PrivilegeBanner(
    privilegeState: PrivilegeState,
    onOpenAdbConnect: () -> Unit,
    onRequestShizuku: () -> Unit,
    onRefresh: () -> Unit
) {
    val backend = privilegeState.activeBackend
    val accent = when (backend) {
        ExecutionBackend.ADB, ExecutionBackend.SHIZUKU, ExecutionBackend.ROOT -> AirForceColors.TacticalEmerald
        ExecutionBackend.LOCAL -> AirForceColors.AmberAlert
    }

    val statusText = when {
        backend == ExecutionBackend.ADB ->
            "DIRECT ADB ACTIVE • UID ${privilegeState.adbUid} (${privilegeState.adbEndpoint})"
        backend == ExecutionBackend.SHIZUKU ->
            "SHIZUKU ACTIVE • UID ${privilegeState.shizukuUid} (ADB-LEVEL)"
        backend == ExecutionBackend.ROOT ->
            "ROOT ACTIVE • UID 0 (FULL KERNEL)"
        privilegeState.shizukuRunning && !privilegeState.shizukuPermissionGranted ->
            "SHIZUKU RUNNING — GRANT PERMISSION OR CONNECT ADB"
        else ->
            "LOCAL SHELL ONLY — CONNECT WIRELESS ADB FOR FULL BOOST"
    }

    TacticalCard(
        borderColor = accent.copy(alpha = 0.45f),
        containerColor = AirForceColors.PanelElevated
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                StatusPill(label = backend.label.uppercase(), color = accent)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AirForceColors.TextPrimary,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenAdbConnect,
                    border = BorderStroke(
                        1.dp,
                        if (privilegeState.adbConnected) AirForceColors.TacticalEmerald
                        else AirForceColors.AfterburnerCyan
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (privilegeState.adbConnected) AirForceColors.TacticalEmerald
                        else AirForceColors.AfterburnerCyan
                    )
                ) {
                    Text(if (privilegeState.adbConnected) "ADB Connected" else "Connect ADB")
                }

                if (privilegeState.shizukuRunning && !privilegeState.shizukuPermissionGranted) {
                    OutlinedButton(
                        onClick = onRequestShizuku,
                        border = BorderStroke(1.dp, AirForceColors.AfterburnerCyan),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.AfterburnerCyan)
                    ) {
                        Text("Grant Shizuku")
                    }
                } else {
                    OutlinedButton(
                        onClick = onRefresh,
                        border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextSecondary)
                    ) {
                        Text("Scan")
                    }
                }
            }
        }
    }
}

@Composable
fun OperationStatusBanner(
    status: OperationStatus,
    onDismiss: () -> Unit
) {
    val accent = when {
        status.isError -> AirForceColors.ThermalCrimson
        status.isPartial -> AirForceColors.AmberAlert
        else -> AirForceColors.TacticalEmerald
    }
    TacticalCard(
        borderColor = accent.copy(alpha = 0.65f),
        containerColor = accent.copy(alpha = 0.08f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "[${status.timestamp}] ${status.title}",
                style = MaterialTheme.typography.titleMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onDismiss,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)
            ) {
                Text("Dismiss")
            }
        }
        if (status.details.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = status.details,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = AirForceColors.TextPrimary
            )
        }
    }
}

@Composable
fun DirtyRestoreBanner(
    state: DirtyRestoreState,
    isBusy: Boolean,
    onRestoreNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeLabels = listOfNotNull(
        if (state.boostDirty) "Boost" else null,
        if (state.radioOffDirty) "RadioOff" else null
    ).joinToString(" & ")

    TacticalCard(
        modifier = modifier,
        borderColor = AirForceColors.AmberAlert.copy(alpha = 0.75f),
        containerColor = AirForceColors.AmberAlert.copy(alpha = 0.12f)
    ) {
        Text(
            text = "UNRESTORED SESSION DETECTED ($activeLabels)",
            style = MaterialTheme.typography.titleMedium,
            color = AirForceColors.AmberAlert,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Previous $activeLabels tweaks were left active on this device. Restore saved original settings now.",
            style = MaterialTheme.typography.bodyMedium,
            color = AirForceColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRestoreNow,
                enabled = !isBusy,
                border = BorderStroke(1.dp, AirForceColors.AmberAlert),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.AmberAlert)
            ) {
                Text("Restore now", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isBusy,
                border = BorderStroke(1.dp, AirForceColors.HairlineBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AirForceColors.TextSecondary)
            ) {
                Text("Dismiss")
            }
        }
    }
}

@Composable
fun ProbeErrorsCard(
    title: String,
    errors: List<String>
) {
    if (errors.isEmpty()) return
    TacticalCard(
        borderColor = AirForceColors.ThermalCrimson.copy(alpha = 0.55f),
        containerColor = AirForceColors.ThermalCrimson.copy(alpha = 0.08f)
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = AirForceColors.ThermalCrimson,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        errors.forEach { err ->
            Text(
                text = "• $err",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = AirForceColors.TextPrimary,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

@Composable
fun ModuleToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = AirForceColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = AirForceColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AirForceColors.ObsidianBg,
                checkedTrackColor = AirForceColors.AfterburnerCyan,
                uncheckedThumbColor = AirForceColors.TextSecondary,
                uncheckedTrackColor = AirForceColors.PanelElevated
            )
        )
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    accent: Color = AirForceColors.AfterburnerCyan,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = AirForceColors.PanelElevated,
        border = BorderStroke(1.dp, AirForceColors.HairlineBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = AirForceColors.TextMuted
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = accent
            )
        }
    }
}
