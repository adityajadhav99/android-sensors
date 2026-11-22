package com.pixel7.sensors.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Pixel 7 6.3" OLED true-black cockpit palette with consistent axis color semantics.
 */
object CockpitColors {
    val OledBlack = Color(0xFF000000)
    val SurfaceDark = Color(0xFF0A0E14)
    val CardSurface = Color(0xFF10161F)
    val CardBorder = Color(0xFF1E2836)
    val TrackMuted = Color(0xFF1B2430)

    val TextPrimary = Color(0xFFF0F6FC)
    val TextSecondary = Color(0xFF8B949E)

    // Unified 3-axis color semantics across every instrument and oscilloscope
    val AxisX = Color(0xFFFF5252) // Coral Red   (+X Right / Power & Vol buttons)
    val AxisY = Color(0xFF00E676) // Emerald     (+Y Top / Front camera)
    val AxisZ = Color(0xFF40C4FF) // Cyan Blue   (+Z Out of OLED screen)

    val Amber = Color(0xFFFFB300) // Heading reticle, primary speed, active tab
    val SignalRed = Color(0xFFFF3D00) // North pointer & calibration interference
    val WarningOrange = Color(0xFFFF6D00)
    val SuccessGreen = Color(0xFF00E676)
    val SkyBlue = Color(0xFF15549C)
    val GroundBrown = Color(0xFF5D3A21)
}

private val CockpitDarkScheme = darkColorScheme(
    primary = CockpitColors.Amber,
    onPrimary = CockpitColors.OledBlack,
    secondary = CockpitColors.AxisZ,
    onSecondary = CockpitColors.OledBlack,
    tertiary = CockpitColors.AxisY,
    background = CockpitColors.OledBlack,
    onBackground = CockpitColors.TextPrimary,
    surface = CockpitColors.SurfaceDark,
    onSurface = CockpitColors.TextPrimary,
    surfaceVariant = CockpitColors.CardSurface,
    onSurfaceVariant = CockpitColors.TextSecondary,
    outline = CockpitColors.CardBorder,
    error = CockpitColors.SignalRed,
)

object CockpitTextStyles {
    val TabularHero = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        fontFeatureSettings = "tnum",
        color = CockpitColors.TextPrimary,
    )

    val TabularLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        fontFeatureSettings = "tnum",
        color = CockpitColors.TextPrimary,
    )

    val TabularMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        fontFeatureSettings = "tnum",
        color = CockpitColors.TextPrimary,
    )

    val TabularSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        fontFeatureSettings = "tnum",
        color = CockpitColors.TextSecondary,
    )

    val LabelMicro = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
        color = CockpitColors.TextSecondary,
    )
}

@Composable
fun Pixel7CockpitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CockpitDarkScheme,
        typography = Typography(),
        content = content,
    )
}
