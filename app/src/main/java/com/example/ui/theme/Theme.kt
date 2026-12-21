package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Centralized 4-theme catalog for UAO System with WCAG AA contrast design tokens.
 * Backwards-compatible with legacy boolean `darkTheme`.
 */
enum class UaoThemeId(val label: String, val isDark: Boolean) {
    DARK_STUDIO("Dark Studio", true),
    LIGHT_STUDIO("Light Studio", false),
    MIDNIGHT("Midnight", true),
    PROFESSIONAL("Professional", true);

    companion object {
        fun fromId(raw: String?, fallbackDark: Boolean = true): UaoThemeId =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: if (fallbackDark) DARK_STUDIO else LIGHT_STUDIO
    }
}

@Immutable
data class UaoDesignTokens(
    val background: Color,
    val surface: Color,
    val primary: Color,
    val secondary: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color,
    val success: Color,
    val warning: Color,
    val error: Color
)

val LocalUaoTokens = staticCompositionLocalOf {
    UaoDesignTokens(
        background = StudioObsidian,
        surface = StudioRack,
        primary = SignalTeal,
        secondary = PeakAmber,
        accent = RefCobalt,
        textPrimary = TextPrimaryDark,
        textSecondary = TextSecondaryDark,
        border = StudioOutline,
        success = NominalGreen,
        warning = PeakAmber,
        error = ClipRed
    )
}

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

// Deep OLED-friendly blue-black Midnight Console palette (WCAG AA compliant contrast)
private val MidnightColorScheme = darkColorScheme(
    primary = Color(0xFF7DD3FC),
    onPrimary = Color(0xFF042033),
    primaryContainer = Color(0xFF0B2942),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF1F1147),
    secondaryContainer = Color(0xFF281D4E),
    onSecondaryContainer = Color(0xFFDDD6FE),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF04291E),
    tertiaryContainer = Color(0xFF0A3326),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = Color(0xFF040711),
    onBackground = Color(0xFFE6EDF8),
    surface = Color(0xFF0B1120),
    onSurface = Color(0xFFE6EDF8),
    surfaceVariant = Color(0xFF131C31),
    onSurfaceVariant = Color(0xFF9EB0CC),
    surfaceContainerLowest = Color(0xFF040711),
    surfaceContainerLow = Color(0xFF0B1120),
    surfaceContainer = Color(0xFF131C31),
    surfaceContainerHigh = Color(0xFF1B2742),
    surfaceContainerHighest = Color(0xFF243354),
    outline = Color(0xFF2B3C61),
    outlineVariant = Color(0xFF1D2944),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF3F1317),
    onErrorContainer = Color(0xFFFECACA)
)

// Neutral Broadcast Graphite Professional palette (low eye fatigue, neutral gray for mixing)
private val ProfessionalColorScheme = darkColorScheme(
    primary = Color(0xFFE5A93C),
    onPrimary = Color(0xFF261900),
    primaryContainer = Color(0xFF3B2D14),
    onPrimaryContainer = Color(0xFFFDE6B8),
    secondary = Color(0xFF56C2C6),
    onSecondary = Color(0xFF042728),
    secondaryContainer = Color(0xFF133638),
    onSecondaryContainer = Color(0xFFBCEFF0),
    tertiary = Color(0xFF93C5FD),
    onTertiary = Color(0xFF0C2240),
    tertiaryContainer = Color(0xFF1A2F4A),
    onTertiaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF141414),
    onBackground = Color(0xFFECECEC),
    surface = Color(0xFF1E1E1E),
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF272727),
    onSurfaceVariant = Color(0xFFACACAC),
    surfaceContainerLowest = Color(0xFF141414),
    surfaceContainerLow = Color(0xFF1E1E1E),
    surfaceContainer = Color(0xFF272727),
    surfaceContainerHigh = Color(0xFF303030),
    surfaceContainerHighest = Color(0xFF3A3A3A),
    outline = Color(0xFF454545),
    outlineVariant = Color(0xFF323232),
    error = Color(0xFFEF4444),
    onError = Color.White,
    errorContainer = Color(0xFF3B1214),
    onErrorContainer = Color(0xFFFECACA)
)

fun colorSchemeForTheme(themeId: UaoThemeId): ColorScheme = when (themeId) {
    UaoThemeId.DARK_STUDIO -> DarkStudioColorScheme
    UaoThemeId.LIGHT_STUDIO -> LightStudioColorScheme
    UaoThemeId.MIDNIGHT -> MidnightColorScheme
    UaoThemeId.PROFESSIONAL -> ProfessionalColorScheme
}

fun tokensForTheme(themeId: UaoThemeId): UaoDesignTokens {
    val cs = colorSchemeForTheme(themeId)
    return UaoDesignTokens(
        background = cs.background,
        surface = cs.surface,
        primary = cs.primary,
        secondary = cs.secondary,
        accent = cs.tertiary,
        textPrimary = cs.onSurface,
        textSecondary = cs.onSurfaceVariant,
        border = cs.outline,
        success = if (themeId.isDark) NominalGreen else Color(0xFF15803D),
        warning = if (themeId.isDark) PeakAmber else PeakAmberLight,
        error = cs.error
    )
}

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
    themeId: UaoThemeId = if (darkTheme) UaoThemeId.DARK_STUDIO else UaoThemeId.LIGHT_STUDIO,
    content: @Composable () -> Unit
) {
    val scheme = colorSchemeForTheme(themeId)
    val tokens = tokensForTheme(themeId)
    CompositionLocalProvider(LocalUaoTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = UaoTypography,
            shapes = UaoShapes,
            content = content
        )
    }
}
