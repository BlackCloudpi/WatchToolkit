package com.watchtoolkit.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

object ToolkitPalette {
    val OledBlack = Color(0xFF000000)
    val Surface = Color(0xFF16191E)
    val SurfaceHigh = Color(0xFF20252D)
    val SurfaceLow = Color(0xFF0D0F12)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFC4C9D4)
    val Outline = Color(0xFF565E6B)
    val OutlineSubtle = Color(0xFF2A303B)

    // Tool-specific deliberate accents (all verified >= 4.5:1 on OledBlack and Surface, and #000000 on accent).
    val CompassAccent = Color(0xFF22D3EE)
    val BubbleAccent = Color(0xFF4ADE80)
    val LuxAccent = Color(0xFFFBBF24)
    val SoundAccent = Color(0xFF2DD4BF)
    val HearingAccent = Color(0xFF38BDF8)
    val DiceAccent = Color(0xFFA78BFA)
    val CoinAccent = Color(0xFFFB923C)
    val CounterAccent = Color(0xFF38BDF8)
    val SosAccent = Color(0xFFF87171)

    // Sound Meter zone colors (verified WCAG AA >= 7.5:1 on #000000).
    val ZoneQuiet = Color(0xFF4ADE80)
    val ZoneModerate = Color(0xFFFACC15)
    val ZoneLoud = Color(0xFFFB923C)
    val ZoneHarmful = Color(0xFFF87171)

    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
}

private val ToolkitColorScheme = ColorScheme(
    primary = ToolkitPalette.CounterAccent,
    primaryDim = Color(0xFF0284C7),
    primaryContainer = Color(0xFF082F49),
    onPrimary = ToolkitPalette.OledBlack,
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = ToolkitPalette.CompassAccent,
    secondaryDim = Color(0xFF0891B2),
    secondaryContainer = Color(0xFF083344),
    onSecondary = ToolkitPalette.OledBlack,
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = ToolkitPalette.BubbleAccent,
    tertiaryDim = Color(0xFF16A34A),
    tertiaryContainer = Color(0xFF052E16),
    onTertiary = ToolkitPalette.OledBlack,
    onTertiaryContainer = Color(0xFFDCFCE7),
    surfaceContainerLow = ToolkitPalette.SurfaceLow,
    surfaceContainer = ToolkitPalette.Surface,
    surfaceContainerHigh = ToolkitPalette.SurfaceHigh,
    onSurface = ToolkitPalette.TextPrimary,
    onSurfaceVariant = ToolkitPalette.TextSecondary,
    outline = ToolkitPalette.Outline,
    outlineVariant = ToolkitPalette.OutlineSubtle,
    background = ToolkitPalette.OledBlack,
    onBackground = ToolkitPalette.TextPrimary,
    error = ToolkitPalette.Error,
    errorDim = Color(0xFFDC2626),
    errorContainer = Color(0xFF450A0A),
    onError = ToolkitPalette.OledBlack,
    onErrorContainer = Color(0xFFFEE2E2)
)

fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun WatchToolkitTheme(
    isAmbient: Boolean = false,
    content: @Composable () -> Unit
) {
    val activeColors = if (isAmbient) {
        ToolkitColorScheme.copy(
            primary = Color.White,
            secondary = Color.White,
            tertiary = Color.White,
            surfaceContainer = Color.Black,
            surfaceContainerHigh = Color.Black,
            surfaceContainerLow = Color.Black,
            onSurfaceVariant = Color(0xFFCCCCCC),
            outline = Color.White
        )
    } else {
        ToolkitColorScheme
    }

    MaterialTheme(
        colorScheme = activeColors,
        content = content
    )
}
