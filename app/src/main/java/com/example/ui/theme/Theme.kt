package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkStudioColorScheme = darkColorScheme(
    primary = SignalTeal,
    onPrimary = Color(0xFF042623),
    primaryContainer = SignalTealContainer,
    onPrimaryContainer = SignalTealOnContainer,
    secondary = PeakAmber,
    onSecondary = Color(0xFF281900),
    secondaryContainer = PeakAmberContainer,
    onSecondaryContainer = PeakAmberOnContainer,
    tertiary = RefCobalt,
    onTertiary = Color(0xFF08203E),
    tertiaryContainer = RefCobaltContainer,
    onTertiaryContainer = RefCobaltOnContainer,
    background = StudioObsidian,
    onBackground = TextPrimaryDark,
    surface = StudioRack,
    onSurface = TextPrimaryDark,
    surfaceVariant = StudioMeterWell,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioRack,
    surfaceContainer = StudioMeterWell,
    surfaceContainerHigh = StudioElevated,
    surfaceContainerHighest = Color(0xFF293441),
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle,
    error = ClipRed,
    onError = Color(0xFFFFFFFF),
    errorContainer = ClipRedContainer,
    onErrorContainer = Color(0xFFFECACA)
)

private val LightStudioColorScheme = lightColorScheme(
    primary = SignalTealLight,
    onPrimary = Color.White,
    primaryContainer = SignalTealLightContainer,
    onPrimaryContainer = SignalTealLightOnContainer,
    secondary = PeakAmberLight,
    onSecondary = Color.White,
    secondaryContainer = PeakAmberLightContainer,
    onSecondaryContainer = PeakAmberLightOnContainer,
    tertiary = RefCobaltLight,
    onTertiary = Color.White,
    tertiaryContainer = RefCobaltLightContainer,
    onTertiaryContainer = RefCobaltLightOnContainer,
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightMeterWell,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = LightMeterWell,
    surfaceContainerHigh = LightElevated,
    surfaceContainerHighest = Color(0xFFCED7E2),
    outline = LightOutline,
    outlineVariant = Color(0xFFDDE4EC),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val UaoShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun UaoSystemTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkStudioColorScheme else LightStudioColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = UaoTypography,
        shapes = UaoShapes,
        content = content
    )
}
