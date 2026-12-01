package com.airforce.boost.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AirForceColors {
    val ObsidianBg = Color(0xFF07090E)
    val PanelSurface = Color(0xFF0F141E)
    val PanelElevated = Color(0xFF161D2B)
    val HairlineBorder = Color(0xFF232E42)
    val AfterburnerCyan = Color(0xFF00E5FF)
    val TacticalEmerald = Color(0xFF00E676)
    val AmberAlert = Color(0xFFFFB300)
    val ThermalCrimson = Color(0xFFFF3D57)
    val TextPrimary = Color(0xFFF0F4FC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val AirForceDarkScheme = darkColorScheme(
    primary = AirForceColors.AfterburnerCyan,
    onPrimary = AirForceColors.ObsidianBg,
    primaryContainer = Color(0xFF003640),
    onPrimaryContainer = AirForceColors.AfterburnerCyan,
    secondary = AirForceColors.TacticalEmerald,
    onSecondary = AirForceColors.ObsidianBg,
    secondaryContainer = Color(0xFF00391D),
    onSecondaryContainer = AirForceColors.TacticalEmerald,
    tertiary = AirForceColors.AmberAlert,
    error = AirForceColors.ThermalCrimson,
    background = AirForceColors.ObsidianBg,
    onBackground = AirForceColors.TextPrimary,
    surface = AirForceColors.PanelSurface,
    onSurface = AirForceColors.TextPrimary,
    surfaceVariant = AirForceColors.PanelElevated,
    onSurfaceVariant = AirForceColors.TextSecondary,
    outline = AirForceColors.HairlineBorder
)

private val AirForceTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        letterSpacing = 0.5.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        letterSpacing = 0.4.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = 0.2.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp
    )
)

@Composable
fun AirForceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AirForceDarkScheme,
        typography = AirForceTypography,
        content = content
    )
}
