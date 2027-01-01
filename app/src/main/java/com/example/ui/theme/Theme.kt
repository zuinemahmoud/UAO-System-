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
 * Centralized 22-theme catalog for UAO System with WCAG AA/AAA contrast design tokens.
 * Includes 7 dedicated monochrome themes (dark, OLED, carbon, slate, warm, light paper & high-contrast ink).
 * Backwards-compatible with legacy boolean `darkTheme`.
 */
enum class UaoThemeId(
    val label: String,
    val isDark: Boolean,
    val subtitle: String = "",
    val isMonochrome: Boolean = false,
    val isHighContrast: Boolean = false
) {
    DARK_STUDIO("Dark Studio", true, "Obsidienne & cyan studio"),
    LIGHT_STUDIO("Light Studio", false, "Clair net & haute lisibilité"),
    MIDNIGHT("Midnight", true, "Bleu nuit OLED profond"),
    PROFESSIONAL("Professional", true, "Graphite broadcast & or"),
    AMBER_ANALOG("Amber Analog", true, "Console chaude & VU ambre"),
    EMERALD_BROADCAST("Emerald Broadcast", true, "Ardoise & phosphore émeraude"),
    NEON_SYNTH("Neon Synth", true, "Indigo nocturne & magenta"),
    NORDIC_FROST("Nordic Frost", false, "Givre boréal & bleu glacier"),
    SOLAR_SAND("Solar Sand", false, "Sable doux & terre cuite"),
    ROSE_QUARTZ("Rose Quartz", false, "Albâtre clair & rose baie"),
    CRIMSON_MASTER("Crimson Master", true, "Charbon mat & rubis master"),
    OCEAN_DEPTH("Ocean Depth", true, "Pétrole abyssal & écume"),
    FOREST_TAPE("Forest Tape", true, "Pin sombre & sauge analogique"),
    COBALT_MIX("Cobalt Mix", true, "Bleu cobalt studio & ambre net"),
    TERRACOTTA_CLAY("Terracotta Clay", false, "Argile claire & ardoise chaude"),
    MONOCHROME_PRO("Monochrome Pro", true, "Noir studio & argent pur", isMonochrome = true),
    MONOCHROME_LIGHT("Monochrome Paper", false, "Papier clair & encre noire", isMonochrome = true),
    MONOCHROME_OLED("Monochrome OLED", true, "Noir absolu & blanc pur", isMonochrome = true, isHighContrast = true),
    MONOCHROME_CARBON("Monochrome Carbon", true, "Carbone mat & titane pur", isMonochrome = true),
    MONOCHROME_SLATE("Monochrome Slate", true, "Acier froid & platine", isMonochrome = true),
    MONOCHROME_SEPIA("Monochrome Warm", true, "Charbon doux & ivoire chaud", isMonochrome = true),
    MONOCHROME_INK_LIGHT("Monochrome Ink", false, "Craie nette & contraste AAA", isMonochrome = true, isHighContrast = true),
    HIGH_CONTRAST_AMBER("Ultra Amber OLED", true, "Noir pur & ambre AAA haute visibilité", isHighContrast = true),
    HIGH_CONTRAST_EMERALD("Ultra Emerald OLED", true, "Noir pur & vert studio AAA", isHighContrast = true),
    HIGH_CONTRAST_CYAN("Ultra Cyan OLED", true, "Noir pur & cyan laser AAA", isHighContrast = true),
    HIGH_CONTRAST_WHITE("Ultra Clair AAA", false, "Blanc net & bleu-noir maximal", isHighContrast = true),
    DEEP_NAVY_GOLD("Navy Gold", true, "Bleu marine profond & or vif", isHighContrast = true),
    GRAPHITE_LIME("Graphite Lime", true, "Graphite mat & citron électrique", isHighContrast = true),
    ORANGE_BAO("UAO Orange", true, "Obsidienne, orange néon & or chaleureux"),
    CYBER_SYNTH("Cyberpunk 2099", true, "Noir profond, cyan néon & magenta électrique", isHighContrast = true),
    ROYAL_AMETHYST("Royal Amethyst", true, "Velours pourpre impérial & or royal"),
    VINTAGE_TUBE("Vintage Tube 1974", true, "Acajou fumé, cuivre chaud & cathode ambre"),
    MATCHA_ZEN("Matcha Zen", false, "Thé vert matcha, bambou & ivoire"),
    SAKURA_BLOSSOM("Sakura Blossom", false, "Pétales de cerisier, nacre & ardoise douce");

    companion object {
        fun fromId(raw: String?, fallbackDark: Boolean = true): UaoThemeId =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: if (fallbackDark) DARK_STUDIO else LIGHT_STUDIO
    }
}

@Immutable
data class UaoTopBarButtonAccents(
    val output: Color,
    val workflow: Color,
    val floatingPlayer: Color,
    val voiceMic: Color,
    val smartPopup: Color,
    val quickAccess: Color,
    val aiLauncher: Color,
    val settings: Color
)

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
    val error: Color,
    val topBarAccents: UaoTopBarButtonAccents = UaoTopBarButtonAccents(
        output = TopAccentOutputDark,
        workflow = TopAccentWorkflowDark,
        floatingPlayer = TopAccentPlayerDark,
        voiceMic = TopAccentVoiceDark,
        smartPopup = TopAccentPopupDark,
        quickAccess = TopAccentQuickDark,
        aiLauncher = TopAccentAiDark,
        settings = TopAccentSettingsDark
    )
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

// 5. Warm espresso analog console with glowing VU amber
private val AmberAnalogColorScheme = darkColorScheme(
    primary = Color(0xFFF59E0B),
    onPrimary = Color(0xFF271500),
    primaryContainer = Color(0xFF422806),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = Color(0xFFEA8A5E),
    onSecondary = Color(0xFF2C1004),
    secondaryContainer = Color(0xFF3E1F12),
    onSecondaryContainer = Color(0xFFFFD8C4),
    tertiary = Color(0xFF86EFAC),
    onTertiary = Color(0xFF052E16),
    tertiaryContainer = Color(0xFF103620),
    onTertiaryContainer = Color(0xFFDCFCE7),
    background = Color(0xFF120E0B),
    onBackground = Color(0xFFF5ECE3),
    surface = Color(0xFF1C1612),
    onSurface = Color(0xFFF5ECE3),
    surfaceVariant = Color(0xFF282019),
    onSurfaceVariant = Color(0xFFC2B2A2),
    surfaceContainerLowest = Color(0xFF120E0B),
    surfaceContainerLow = Color(0xFF1C1612),
    surfaceContainer = Color(0xFF282019),
    surfaceContainerHigh = Color(0xFF342A21),
    surfaceContainerHighest = Color(0xFF413429),
    outline = Color(0xFF5A4839),
    outlineVariant = Color(0xFF392D23),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0909),
    errorContainer = Color(0xFF451414),
    onErrorContainer = Color(0xFFFECACA)
)

// 6. Slate broadcast rack with emerald phosphor meters
private val EmeraldBroadcastColorScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF093A2E),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF082040),
    secondaryContainer = Color(0xFF122C4D),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF2A1900),
    tertiaryContainer = Color(0xFF3E2908),
    onTertiaryContainer = Color(0xFFFEF3C7),
    background = Color(0xFF07110F),
    onBackground = Color(0xFFE7F5F0),
    surface = Color(0xFF0F1D1A),
    onSurface = Color(0xFFE7F5F0),
    surfaceVariant = Color(0xFF182A26),
    onSurfaceVariant = Color(0xFF9FBAB2),
    surfaceContainerLowest = Color(0xFF07110F),
    surfaceContainerLow = Color(0xFF0F1D1A),
    surfaceContainer = Color(0xFF182A26),
    surfaceContainerHigh = Color(0xFF223732),
    surfaceContainerHighest = Color(0xFF2C453F),
    outline = Color(0xFF35544C),
    outlineVariant = Color(0xFF20342F),
    error = Color(0xFFFB7185),
    onError = Color(0xFF3F0712),
    errorContainer = Color(0xFF46131D),
    onErrorContainer = Color(0xFFFFE4E6)
)

// 7. Nocturnal indigo synthwave rack with electric magenta & cyan
private val NeonSynthColorScheme = darkColorScheme(
    primary = Color(0xFFF472B6),
    onPrimary = Color(0xFF360622),
    primaryContainer = Color(0xFF4A1233),
    onPrimaryContainer = Color(0xFFFCE7F3),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF042235),
    secondaryContainer = Color(0xFF0E2F4A),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFC084FC),
    onTertiary = Color(0xFF260947),
    tertiaryContainer = Color(0xFF351659),
    onTertiaryContainer = Color(0xFFF3E8FF),
    background = Color(0xFF0C0818),
    onBackground = Color(0xFFF1ECFA),
    surface = Color(0xFF151028),
    onSurface = Color(0xFFF1ECFA),
    surfaceVariant = Color(0xFF20183A),
    onSurfaceVariant = Color(0xFFB7ACD4),
    surfaceContainerLowest = Color(0xFF0C0818),
    surfaceContainerLow = Color(0xFF151028),
    surfaceContainer = Color(0xFF20183A),
    surfaceContainerHigh = Color(0xFF2B214C),
    surfaceContainerHighest = Color(0xFF372B5E),
    outline = Color(0xFF4A3B7A),
    outlineVariant = Color(0xFF2C224A),
    error = Color(0xFFFB7185),
    onError = Color(0xFF400612),
    errorContainer = Color(0xFF4A1220),
    onErrorContainer = Color(0xFFFFE4E6)
)

// 8. Crisp icy light palette — Nordic Frost
private val NordicFrostColorScheme = lightColorScheme(
    primary = Color(0xFF0369A1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = Color(0xFF4338CA),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E7FF),
    onTertiaryContainer = Color(0xFF312E81),
    background = Color(0xFFF2F7FB),
    onBackground = Color(0xFF0F1E2E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1E2E),
    surfaceVariant = Color(0xFFE4EEF6),
    onSurfaceVariant = Color(0xFF475B6F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7FAFD),
    surfaceContainer = Color(0xFFEAF2F8),
    surfaceContainerHigh = Color(0xFFDCE8F2),
    surfaceContainerHighest = Color(0xFFCEDEEB),
    outline = Color(0xFFAEC3D4),
    outlineVariant = Color(0xFFD2E0EC),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337)
)

// 9. Warm parchment light palette — Solar Sand
private val SolarSandColorScheme = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF78350F),
    secondary = Color(0xFF9A3412),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDD5),
    onSecondaryContainer = Color(0xFF7C2D12),
    tertiary = Color(0xFF0F766E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCCFBF1),
    onTertiaryContainer = Color(0xFF115E59),
    background = Color(0xFFFAF5EC),
    onBackground = Color(0xFF281F14),
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF281F14),
    surfaceVariant = Color(0xFFF0E6D6),
    onSurfaceVariant = Color(0xFF625442),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFFCF7EE),
    surfaceContainer = Color(0xFFF3EADC),
    surfaceContainerHigh = Color(0xFFEAE0CE),
    surfaceContainerHighest = Color(0xFFDFD2BC),
    outline = Color(0xFFC2B299),
    outlineVariant = Color(0xFFE2D6C2),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

// 10. Soft blush alabaster light palette — Rose Quartz
private val RoseQuartzColorScheme = lightColorScheme(
    primary = Color(0xFFBE185D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFCE7F3),
    onPrimaryContainer = Color(0xFF831843),
    secondary = Color(0xFF6D28D9),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF4C1D95),
    tertiary = Color(0xFF0E7490),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCFFAFE),
    onTertiaryContainer = Color(0xFF164E63),
    background = Color(0xFFFBF4F7),
    onBackground = Color(0xFF291420),
    surface = Color(0xFFFFFAFC),
    onSurface = Color(0xFF291420),
    surfaceVariant = Color(0xFFF2E4EB),
    onSurfaceVariant = Color(0xFF644957),
    surfaceContainerLowest = Color(0xFFFFFAFC),
    surfaceContainerLow = Color(0xFFFDF5F9),
    surfaceContainer = Color(0xFFF4E7EE),
    surfaceContainerHigh = Color(0xFFEBDAE3),
    surfaceContainerHighest = Color(0xFFE0CBD6),
    outline = Color(0xFFC7AAB8),
    outlineVariant = Color(0xFFE5D2DC),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

// 11. Matte charcoal mastering desk with ruby crimson & brass
private val CrimsonMasterColorScheme = darkColorScheme(
    primary = Color(0xFFFB7185),
    onPrimary = Color(0xFF3E0713),
    primaryContainer = Color(0xFF4F1320),
    onPrimaryContainer = Color(0xFFFFE4E6),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF2B1A00),
    secondaryContainer = Color(0xFF3D2806),
    onSecondaryContainer = Color(0xFFFEF3C7),
    tertiary = Color(0xFF93C5FD),
    onTertiary = Color(0xFF092140),
    tertiaryContainer = Color(0xFF162F4E),
    onTertiaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF100C0D),
    onBackground = Color(0xFFF6ECED),
    surface = Color(0xFF1A1315),
    onSurface = Color(0xFFF6ECED),
    surfaceVariant = Color(0xFF261C1F),
    onSurfaceVariant = Color(0xFFC2AFB4),
    surfaceContainerLowest = Color(0xFF100C0D),
    surfaceContainerLow = Color(0xFF1A1315),
    surfaceContainer = Color(0xFF261C1F),
    surfaceContainerHigh = Color(0xFF33262A),
    surfaceContainerHighest = Color(0xFF403035),
    outline = Color(0xFF564047),
    outlineVariant = Color(0xFF38282D),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3A0404),
    errorContainer = Color(0xFF4A1010),
    onErrorContainer = Color(0xFFFFD6D6)
)

// 12. Abyssal petrol blue-green — Ocean Depth
private val OceanDepthColorScheme = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF022830),
    primaryContainer = Color(0xFF083944),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF032A26),
    secondaryContainer = Color(0xFF0B3B35),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFF818CF8),
    onTertiary = Color(0xFF13164A),
    tertiaryContainer = Color(0xFF1F235E),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF041016),
    onBackground = Color(0xFFE4F4F7),
    surface = Color(0xFF0A1B24),
    onSurface = Color(0xFFE4F4F7),
    surfaceVariant = Color(0xFF122834),
    onSurfaceVariant = Color(0xFF94B5C2),
    surfaceContainerLowest = Color(0xFF041016),
    surfaceContainerLow = Color(0xFF0A1B24),
    surfaceContainer = Color(0xFF122834),
    surfaceContainerHigh = Color(0xFF1B3645),
    surfaceContainerHighest = Color(0xFF244456),
    outline = Color(0xFF2D5368),
    outlineVariant = Color(0xFF193240),
    error = Color(0xFFF87171),
    onError = Color(0xFF3D0909),
    errorContainer = Color(0xFF441414),
    onErrorContainer = Color(0xFFFECACA)
)

// 13. Deep pine studio rack with sage green & ochre tape
private val ForestTapeColorScheme = darkColorScheme(
    primary = Color(0xFF86EFAC),
    onPrimary = Color(0xFF052B14),
    primaryContainer = Color(0xFF113C22),
    onPrimaryContainer = Color(0xFFDCFCE7),
    secondary = Color(0xFFEAB308),
    onSecondary = Color(0xFF261C00),
    secondaryContainer = Color(0xFF3A2B04),
    onSecondaryContainer = Color(0xFFFEF9C3),
    tertiary = Color(0xFF67E8F9),
    onTertiary = Color(0xFF042A32),
    tertiaryContainer = Color(0xFF0E3A44),
    onTertiaryContainer = Color(0xFFCFFAFE),
    background = Color(0xFF0A110C),
    onBackground = Color(0xFFE9F3EC),
    surface = Color(0xFF121C15),
    onSurface = Color(0xFFE9F3EC),
    surfaceVariant = Color(0xFF1C2920),
    onSurfaceVariant = Color(0xFFA2B8A8),
    surfaceContainerLowest = Color(0xFF0A110C),
    surfaceContainerLow = Color(0xFF121C15),
    surfaceContainer = Color(0xFF1C2920),
    surfaceContainerHigh = Color(0xFF26362B),
    surfaceContainerHighest = Color(0xFF314437),
    outline = Color(0xFF3E5645),
    outlineVariant = Color(0xFF25352A),
    error = Color(0xFFFB7185),
    onError = Color(0xFF3F0712),
    errorContainer = Color(0xFF47121E),
    onErrorContainer = Color(0xFFFFE4E6)
)

// 14. Pure high-contrast Monochrome Pro
private val MonochromeProColorScheme = darkColorScheme(
    primary = Color(0xFFF1F5F9),
    onPrimary = Color(0xFF09090B),
    primaryContainer = Color(0xFF27272A),
    onPrimaryContainer = Color(0xFFF8FAFC),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF09090B),
    secondaryContainer = Color(0xFF222226),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFFD4D4D8),
    onTertiary = Color(0xFF09090B),
    tertiaryContainer = Color(0xFF303036),
    onTertiaryContainer = Color(0xFFF4F4F5),
    background = Color(0xFF09090B),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF121215),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF1E1E22),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF09090B),
    surfaceContainerLow = Color(0xFF121215),
    surfaceContainer = Color(0xFF1E1E22),
    surfaceContainerHigh = Color(0xFF28282E),
    surfaceContainerHighest = Color(0xFF34343B),
    outline = Color(0xFF45454E),
    outlineVariant = Color(0xFF2B2B32),
    error = Color(0xFFF87171),
    onError = Color(0xFF3A0606),
    errorContainer = Color(0xFF431313),
    onErrorContainer = Color(0xFFFECACA)
)

// 15. Light E-Ink Paper Monochrome
private val MonochromeLightColorScheme = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF09090B),
    secondary = Color(0xFF52525B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF4F4F5),
    onSecondaryContainer = Color(0xFF27272A),
    tertiary = Color(0xFF3F3F46),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECECEE),
    onTertiaryContainer = Color(0xFF18181B),
    background = Color(0xFFF7F7F5),
    onBackground = Color(0xFF141416),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141416),
    surfaceVariant = Color(0xFFEEEEEC),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBFBFA),
    surfaceContainer = Color(0xFFF2F2F0),
    surfaceContainerHigh = Color(0xFFEAEAE7),
    surfaceContainerHighest = Color(0xFFE0E0DC),
    outline = Color(0xFFA1A1AA),
    outlineVariant = Color(0xFFD4D4D8),
    error = Color(0xFF991B1B),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

// 16. Pure OLED Black Monochrome
private val MonochromeOledColorScheme = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF1C1C1E),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFAEAEB2),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF161618),
    onSecondaryContainer = Color(0xFFE5E5EA),
    tertiary = Color(0xFFD1D1D6),
    onTertiary = Color(0xFF000000),
    tertiaryContainer = Color(0xFF242426),
    onTertiaryContainer = Color(0xFFF2F2F7),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF080808),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF141414),
    onSurfaceVariant = Color(0xFFA0A0A5),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1D1D1F),
    surfaceContainerHighest = Color(0xFF2A2A2C),
    outline = Color(0xFF3E3E42),
    outlineVariant = Color(0xFF232325),
    error = Color(0xFFE5E5E5),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF3A1A1A),
    onErrorContainer = Color(0xFFFFD1D1)
)

// 17. Cool Steel Slate Monochrome
private val MonochromeSlateColorScheme = darkColorScheme(
    primary = Color(0xFFE2E8F0),
    onPrimary = Color(0xFF0F172A),
    primaryContainer = Color(0xFF253142),
    onPrimaryContainer = Color(0xFFF1F5F9),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF1E293B),
    onSecondaryContainer = Color(0xFFCBD5E1),
    tertiary = Color(0xFFCBD5E1),
    onTertiary = Color(0xFF0F172A),
    tertiaryContainer = Color(0xFF2C3A4F),
    onTertiaryContainer = Color(0xFFE2E8F0),
    background = Color(0xFF0D1117),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF212832),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF0D1117),
    surfaceContainerLow = Color(0xFF161B22),
    surfaceContainer = Color(0xFF1E2530),
    surfaceContainerHigh = Color(0xFF28313F),
    surfaceContainerHighest = Color(0xFF334155),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF2B3544),
    error = Color(0xFFF87171),
    onError = Color(0xFF3F0707),
    errorContainer = Color(0xFF46191D),
    onErrorContainer = Color(0xFFFECACA)
)

// 18. Warm Smoked Charcoal & Bone Monochrome
private val MonochromeSepiaColorScheme = darkColorScheme(
    primary = Color(0xFFEAE6DF),
    onPrimary = Color(0xFF1A1816),
    primaryContainer = Color(0xFF302C28),
    onPrimaryContainer = Color(0xFFF5F2EC),
    secondary = Color(0xFFB3ACA3),
    onSecondary = Color(0xFF1A1816),
    secondaryContainer = Color(0xFF292522),
    onSecondaryContainer = Color(0xFFE2DDD5),
    tertiary = Color(0xFFD1CBC2),
    onTertiary = Color(0xFF1A1816),
    tertiaryContainer = Color(0xFF3A3530),
    onTertiaryContainer = Color(0xFFF2EFEA),
    background = Color(0xFF131110),
    onBackground = Color(0xFFF2EFEA),
    surface = Color(0xFF1B1917),
    onSurface = Color(0xFFF2EFEA),
    surfaceVariant = Color(0xFF272421),
    onSurfaceVariant = Color(0xFFB0A89F),
    surfaceContainerLowest = Color(0xFF131110),
    surfaceContainerLow = Color(0xFF1B1917),
    surfaceContainer = Color(0xFF24211E),
    surfaceContainerHigh = Color(0xFF302C28),
    surfaceContainerHighest = Color(0xFF3D3833),
    outline = Color(0xFF534C45),
    outlineVariant = Color(0xFF35302B),
    error = Color(0xFFE58A8A),
    onError = Color(0xFF2B0A0A),
    errorContainer = Color(0xFF451C1C),
    onErrorContainer = Color(0xFFFDDCDC)
)

// 19. Ultra-high-contrast Ink on Chalk Light Monochrome (WCAG AAA)
private val MonochromeInkLightColorScheme = lightColorScheme(
    primary = Color(0xFF000000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCDCDC),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFF383838),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAEAEA),
    onSecondaryContainer = Color(0xFF111111),
    tertiary = Color(0xFF555555),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE2E2E2),
    onTertiaryContainer = Color(0xFF000000),
    background = Color(0xFFFCFCFC),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFEBEBEB),
    onSurfaceVariant = Color(0xFF333333),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F8F8),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE4E4E4),
    surfaceContainerHighest = Color(0xFFD6D6D6),
    outline = Color(0xFF5A5A5A),
    outlineVariant = Color(0xFFBDBDBD),
    error = Color(0xFF8B0000),
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E5),
    onErrorContainer = Color(0xFF5C0000)
)

// 20. Cobalt Mix (Dark Cobalt & Crisp Amber)
private val CobaltMixColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF061B3A),
    primaryContainer = Color(0xFF172F54),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF2B1C00),
    secondaryContainer = Color(0xFF3E2B07),
    onSecondaryContainer = Color(0xFFFEF3C7),
    tertiary = Color(0xFF2DD4BF),
    onTertiary = Color(0xFF042622),
    tertiaryContainer = Color(0xFF0F3B36),
    onTertiaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF070C18),
    onBackground = Color(0xFFEBF2FF),
    surface = Color(0xFF0E1627),
    onSurface = Color(0xFFEBF2FF),
    surfaceVariant = Color(0xFF162138),
    onSurfaceVariant = Color(0xFF9FB4D6),
    surfaceContainerLowest = Color(0xFF070C18),
    surfaceContainerLow = Color(0xFF0E1627),
    surfaceContainer = Color(0xFF162138),
    surfaceContainerHigh = Color(0xFF1E2C49),
    surfaceContainerHighest = Color(0xFF293A5E),
    outline = Color(0xFF384D76),
    outlineVariant = Color(0xFF22304D),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF47151A),
    onErrorContainer = Color(0xFFFECACA)
)

// 21. Terracotta Clay (Light Warm Clay & Slate)
private val TerracottaClayColorScheme = lightColorScheme(
    primary = Color(0xFFB43E1A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFADBD1),
    onPrimaryContainer = Color(0xFF3E1205),
    secondary = Color(0xFF1F5C5B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2EBE9),
    onSecondaryContainer = Color(0xFF092524),
    tertiary = Color(0xFF9A5B04),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBE6C2),
    onTertiaryContainer = Color(0xFF341D00),
    background = Color(0xFFFDF7F4),
    onBackground = Color(0xFF1F1612),
    surface = Color(0xFFFFFBF9),
    onSurface = Color(0xFF1F1612),
    surfaceVariant = Color(0xFFF3E6E0),
    onSurfaceVariant = Color(0xFF5D4C44),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAF1EC),
    surfaceContainer = Color(0xFFF3E6E0),
    surfaceContainerHigh = Color(0xFFEAD9D1),
    surfaceContainerHighest = Color(0xFFDFC9BE),
    outline = Color(0xFF8C756A),
    outlineVariant = Color(0xFFD9C5BC),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

// 22. Matte Carbon & Pure Titanium Monochrome
private val MonochromeCarbonColorScheme = darkColorScheme(
    primary = Color(0xFFE8E8E8),
    onPrimary = Color(0xFF121214),
    primaryContainer = Color(0xFF2C2C31),
    onPrimaryContainer = Color(0xFFFAFAFA),
    secondary = Color(0xFFA6A6AE),
    onSecondary = Color(0xFF121214),
    secondaryContainer = Color(0xFF232327),
    onSecondaryContainer = Color(0xFFE4E4E8),
    tertiary = Color(0xFFCCCCCC),
    onTertiary = Color(0xFF121214),
    tertiaryContainer = Color(0xFF323238),
    onTertiaryContainer = Color(0xFFF4F4F6),
    background = Color(0xFF101012),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF18181B),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF232328),
    onSurfaceVariant = Color(0xFFA8A8B2),
    surfaceContainerLowest = Color(0xFF101012),
    surfaceContainerLow = Color(0xFF18181B),
    surfaceContainer = Color(0xFF202024),
    surfaceContainerHigh = Color(0xFF2B2B30),
    surfaceContainerHighest = Color(0xFF37373E),
    outline = Color(0xFF52525B),
    outlineVariant = Color(0xFF2E2E34),
    error = Color(0xFFEEEEEE),
    onError = Color(0xFF121214),
    errorContainer = Color(0xFF3F1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

private val HighContrastAmberColorScheme = darkColorScheme(
    primary = Color(0xFFFFCA28),
    onPrimary = Color(0xFF1A1200),
    primaryContainer = Color(0xFF3D2E00),
    onPrimaryContainer = Color(0xFFFFE58A),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF00210D),
    secondaryContainer = Color(0xFF0D3820),
    onSecondaryContainer = Color(0xFFBBF7D0),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF001C3D),
    tertiaryContainer = Color(0xFF102A4D),
    onTertiaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF0A0A0C),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF18181D),
    onSurfaceVariant = Color(0xFFE4E4E7),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0E0E12),
    surfaceContainer = Color(0xFF15151B),
    surfaceContainerHigh = Color(0xFF1F1F26),
    surfaceContainerHighest = Color(0xFF2B2B34),
    outline = Color(0xFFFFD54F),
    outlineVariant = Color(0xFF454552),
    error = Color(0xFFFF5252),
    onError = Color(0xFF1E0000),
    errorContainer = Color(0xFF4C1111),
    onErrorContainer = Color(0xFFFFCDD2)
)

private val HighContrastEmeraldColorScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF002116),
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF241800),
    secondaryContainer = Color(0xFF3B2800),
    onSecondaryContainer = Color(0xFFFDE68A),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF001F30),
    tertiaryContainer = Color(0xFF0C344D),
    onTertiaryContainer = Color(0xFFBAE6FD),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF070C0A),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF121D19),
    onSurfaceVariant = Color(0xFFD1FAE5),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A1411),
    surfaceContainer = Color(0xFF101E19),
    surfaceContainerHigh = Color(0xFF172B24),
    surfaceContainerHighest = Color(0xFF203830),
    outline = Color(0xFF34D399),
    outlineVariant = Color(0xFF2D4C41),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF210000),
    errorContainer = Color(0xFF4D1414),
    onErrorContainer = Color(0xFFFECACA)
)

private val HighContrastCyanColorScheme = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF001F24),
    primaryContainer = Color(0xFF083A47),
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF00210D),
    secondaryContainer = Color(0xFF0D3820),
    onSecondaryContainer = Color(0xFFBBF7D0),
    tertiary = Color(0xFFE879F9),
    onTertiary = Color(0xFF2E0038),
    tertiaryContainer = Color(0xFF4A1054),
    onTertiaryContainer = Color(0xFFF5D0FE),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF060A0F),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF101923),
    onSurfaceVariant = Color(0xFFE0F2FE),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0B121B),
    surfaceContainer = Color(0xFF121C29),
    surfaceContainerHigh = Color(0xFF1A2838),
    surfaceContainerHighest = Color(0xFF24354A),
    outline = Color(0xFF22D3EE),
    outlineVariant = Color(0xFF2C4359),
    error = Color(0xFFFF5E5E),
    onError = Color(0xFF1F0000),
    errorContainer = Color(0xFF4D1212),
    onErrorContainer = Color(0xFFFECACA)
)

private val HighContrastWhiteColorScheme = lightColorScheme(
    primary = Color(0xFF003B73),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E8FF),
    onPrimaryContainer = Color(0xFF001B38),
    secondary = Color(0xFF046C4E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF022C22),
    tertiary = Color(0xFF9A3412),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFEDD5),
    onTertiaryContainer = Color(0xFF431407),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFCFDFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFEBF0F7),
    onSurfaceVariant = Color(0xFF1E293B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F7FB),
    surfaceContainer = Color(0xFFEAF0F7),
    surfaceContainerHigh = Color(0xFFDDE6F2),
    surfaceContainerHighest = Color(0xFFCBD7E8),
    outline = Color(0xFF0F172A),
    outlineVariant = Color(0xFF64748B),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF450A0A)
)

private val DeepNavyGoldColorScheme = darkColorScheme(
    primary = Color(0xFFFACC15),
    onPrimary = Color(0xFF1C1600),
    primaryContainer = Color(0xFF423600),
    onPrimaryContainer = Color(0xFFFEF08A),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF0B3B35),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = Color(0xFF93C5FD),
    onTertiary = Color(0xFF001D40),
    tertiaryContainer = Color(0xFF15345C),
    onTertiaryContainer = Color(0xFFDBEAFE),
    background = Color(0xFF050B18),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF0A1428),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF14223F),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = Color(0xFF040812),
    surfaceContainerLow = Color(0xFF0D1930),
    surfaceContainer = Color(0xFF132240),
    surfaceContainerHigh = Color(0xFF1C2F54),
    surfaceContainerHighest = Color(0xFF263E6C),
    outline = Color(0xFFEAB308),
    outlineVariant = Color(0xFF334B7A),
    error = Color(0xFFF87171),
    onError = Color(0xFF2B0000),
    errorContainer = Color(0xFF4F1414),
    onErrorContainer = Color(0xFFFECACA)
)

private val GraphiteLimeColorScheme = darkColorScheme(
    primary = Color(0xFFA3E635),
    onPrimary = Color(0xFF152400),
    primaryContainer = Color(0xFF2F4A05),
    onPrimaryContainer = Color(0xFFD9F99D),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF001E30),
    secondaryContainer = Color(0xFF0B354D),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFFFB923C),
    onTertiary = Color(0xFF291200),
    tertiaryContainer = Color(0xFF4D2404),
    onTertiaryContainer = Color(0xFFFED7AA),
    background = Color(0xFF0D0F12),
    onBackground = Color(0xFFF9FAFB),
    surface = Color(0xFF14181D),
    onSurface = Color(0xFFF9FAFB),
    surfaceVariant = Color(0xFF1F252D),
    onSurfaceVariant = Color(0xFFD1D5DB),
    surfaceContainerLowest = Color(0xFF090B0E),
    surfaceContainerLow = Color(0xFF171C22),
    surfaceContainer = Color(0xFF1E242C),
    surfaceContainerHigh = Color(0xFF272F39),
    surfaceContainerHighest = Color(0xFF323C49),
    outline = Color(0xFFA3E635),
    outlineVariant = Color(0xFF3E4A59),
    error = Color(0xFFFB7185),
    onError = Color(0xFF290009),
    errorContainer = Color(0xFF4C111E),
    onErrorContainer = Color(0xFFFFE4E6)
)

private val OrangeBaoColorScheme = darkColorScheme(
    primary = Color(0xFFFF7A00),
    onPrimary = Color(0xFF261000),
    primaryContainer = Color(0xFF451E00),
    onPrimaryContainer = Color(0xFFFFDBC2),
    secondary = Color(0xFFFFB74D),
    onSecondary = Color(0xFF2B1700),
    secondaryContainer = Color(0xFF422800),
    onSecondaryContainer = Color(0xFFFFE0B2),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF001F30),
    tertiaryContainer = Color(0xFF0C354D),
    onTertiaryContainer = Color(0xFFBAE6FD),
    background = Color(0xFF0B1013),
    onBackground = Color(0xFFFBF4EE),
    surface = Color(0xFF14191E),
    onSurface = Color(0xFFFBF4EE),
    surfaceVariant = Color(0xFF1E252C),
    onSurfaceVariant = Color(0xFFD6C8BC),
    surfaceContainerLowest = Color(0xFF070B0E),
    surfaceContainerLow = Color(0xFF10151A),
    surfaceContainer = Color(0xFF171E24),
    surfaceContainerHigh = Color(0xFF202830),
    surfaceContainerHighest = Color(0xFF2A343E),
    outline = Color(0xFFFF8A1E),
    outlineVariant = Color(0xFF423226),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF4C1111),
    onErrorContainer = Color(0xFFFFD1D1)
)

private val CyberSynthColorScheme = darkColorScheme(
    primary = Color(0xFF00F0FF),
    onPrimary = Color(0xFF002024),
    primaryContainer = Color(0xFF00444D),
    onPrimaryContainer = Color(0xFFA6FAFF),
    secondary = Color(0xFFFF007F),
    onSecondary = Color(0xFF2C0014),
    secondaryContainer = Color(0xFF4D0025),
    onSecondaryContainer = Color(0xFFFFB3D9),
    tertiary = Color(0xFFFFD700),
    onTertiary = Color(0xFF2B2200),
    tertiaryContainer = Color(0xFF4D3D00),
    onTertiaryContainer = Color(0xFFFFF099),
    background = Color(0xFF050508),
    onBackground = Color(0xFFF2F4FA),
    surface = Color(0xFF0C0C14),
    onSurface = Color(0xFFF2F4FA),
    surfaceVariant = Color(0xFF161622),
    onSurfaceVariant = Color(0xFFC0C4D8),
    surfaceContainerLowest = Color(0xFF020204),
    surfaceContainerLow = Color(0xFF08080E),
    surfaceContainer = Color(0xFF10101A),
    surfaceContainerHigh = Color(0xFF181826),
    surfaceContainerHighest = Color(0xFF222234),
    outline = Color(0xFF00F0FF),
    outlineVariant = Color(0xFF32324D),
    error = Color(0xFFFF3366),
    onError = Color(0xFF2E000A),
    errorContainer = Color(0xFF520014),
    onErrorContainer = Color(0xFFFFB3C2)
)

private val RoyalAmethystColorScheme = darkColorScheme(
    primary = Color(0xFFC084FC),
    onPrimary = Color(0xFF240645),
    primaryContainer = Color(0xFF3F1668),
    onPrimaryContainer = Color(0xFFF3E8FF),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF261900),
    secondaryContainer = Color(0xFF3E2805),
    onSecondaryContainer = Color(0xFFFEF3C7),
    tertiary = Color(0xFFF472B6),
    onTertiary = Color(0xFF330520),
    tertiaryContainer = Color(0xFF4D1236),
    onTertiaryContainer = Color(0xFFFCE7F3),
    background = Color(0xFF0C0714),
    onBackground = Color(0xFFF5EDFA),
    surface = Color(0xFF140D20),
    onSurface = Color(0xFFF5EDFA),
    surfaceVariant = Color(0xFF1E1430),
    onSurfaceVariant = Color(0xFFC8B8D8),
    surfaceContainerLowest = Color(0xFF07040C),
    surfaceContainerLow = Color(0xFF100A1A),
    surfaceContainer = Color(0xFF1A1228),
    surfaceContainerHigh = Color(0xFF251A38),
    surfaceContainerHighest = Color(0xFF312448),
    outline = Color(0xFFA855F7),
    outlineVariant = Color(0xFF3D2A54),
    error = Color(0xFFFB7185),
    onError = Color(0xFF3E0613),
    errorContainer = Color(0xFF4A1220),
    onErrorContainer = Color(0xFFFFE4E6)
)

private val VintageTubeColorScheme = darkColorScheme(
    primary = Color(0xFFF59E0B),
    onPrimary = Color(0xFF281600),
    primaryContainer = Color(0xFF422705),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = Color(0xFFD97706),
    onSecondary = Color(0xFF2B1200),
    secondaryContainer = Color(0xFF452003),
    onSecondaryContainer = Color(0xFFFFDDBA),
    tertiary = Color(0xFF65A30D),
    onTertiary = Color(0xFF142400),
    tertiaryContainer = Color(0xFF264003),
    onTertiaryContainer = Color(0xFFD9F99D),
    background = Color(0xFF110D0A),
    onBackground = Color(0xFFF7EFE8),
    surface = Color(0xFF1A1410),
    onSurface = Color(0xFFF7EFE8),
    surfaceVariant = Color(0xFF261D17),
    onSurfaceVariant = Color(0xFFC7B7AB),
    surfaceContainerLowest = Color(0xFF0B0806),
    surfaceContainerLow = Color(0xFF15100D),
    surfaceContainer = Color(0xFF201813),
    surfaceContainerHigh = Color(0xFF2C221B),
    surfaceContainerHighest = Color(0xFF392C23),
    outline = Color(0xFFB45309),
    outlineVariant = Color(0xFF47362B),
    error = Color(0xFFEF4444),
    onError = Color.White,
    errorContainer = Color(0xFF451314),
    onErrorContainer = Color(0xFFFFD1D1)
)

private val MatchaZenColorScheme = lightColorScheme(
    primary = Color(0xFF2E6F40),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3DC),
    onPrimaryContainer = Color(0xFF082E12),
    secondary = Color(0xFF52796F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1E5E1),
    onSecondaryContainer = Color(0xFF143029),
    tertiary = Color(0xFF9A6B2F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFDE8CC),
    onTertiaryContainer = Color(0xFF3B2404),
    background = Color(0xFFF8F9F5),
    onBackground = Color(0xFF19201A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF19201A),
    surfaceVariant = Color(0xFFE8ECE4),
    onSurfaceVariant = Color(0xFF48564B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F6F1),
    surfaceContainer = Color(0xFFECF0E9),
    surfaceContainerHigh = Color(0xFFE2E7DE),
    surfaceContainerHighest = Color(0xFFD6DCD1),
    outline = Color(0xFF7A8E7E),
    outlineVariant = Color(0xFFCAD4CB),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val SakuraBlossomColorScheme = lightColorScheme(
    primary = Color(0xFFB03A6E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD8E6),
    onPrimaryContainer = Color(0xFF3E0020),
    secondary = Color(0xFF735678),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1DDF6),
    onSecondaryContainer = Color(0xFF2C1431),
    tertiary = Color(0xFF3E697C),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCCE8F8),
    onTertiaryContainer = Color(0xFF001F2B),
    background = Color(0xFFFCF7F9),
    onBackground = Color(0xFF23181D),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF23181D),
    surfaceVariant = Color(0xFFF4E4EB),
    onSurfaceVariant = Color(0xFF59454E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBF2F6),
    surfaceContainer = Color(0xFFF5E9EF),
    surfaceContainerHigh = Color(0xFFECDEE5),
    surfaceContainerHighest = Color(0xFFDFCFD7),
    outline = Color(0xFF9E7C8B),
    outlineVariant = Color(0xFFE0C8D3),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

fun colorSchemeForTheme(themeId: UaoThemeId): ColorScheme = when (themeId) {
    UaoThemeId.DARK_STUDIO -> DarkStudioColorScheme
    UaoThemeId.LIGHT_STUDIO -> LightStudioColorScheme
    UaoThemeId.MIDNIGHT -> MidnightColorScheme
    UaoThemeId.PROFESSIONAL -> ProfessionalColorScheme
    UaoThemeId.AMBER_ANALOG -> AmberAnalogColorScheme
    UaoThemeId.EMERALD_BROADCAST -> EmeraldBroadcastColorScheme
    UaoThemeId.NEON_SYNTH -> NeonSynthColorScheme
    UaoThemeId.NORDIC_FROST -> NordicFrostColorScheme
    UaoThemeId.SOLAR_SAND -> SolarSandColorScheme
    UaoThemeId.ROSE_QUARTZ -> RoseQuartzColorScheme
    UaoThemeId.CRIMSON_MASTER -> CrimsonMasterColorScheme
    UaoThemeId.OCEAN_DEPTH -> OceanDepthColorScheme
    UaoThemeId.FOREST_TAPE -> ForestTapeColorScheme
    UaoThemeId.COBALT_MIX -> CobaltMixColorScheme
    UaoThemeId.TERRACOTTA_CLAY -> TerracottaClayColorScheme
    UaoThemeId.MONOCHROME_PRO -> MonochromeProColorScheme
    UaoThemeId.MONOCHROME_LIGHT -> MonochromeLightColorScheme
    UaoThemeId.MONOCHROME_OLED -> MonochromeOledColorScheme
    UaoThemeId.MONOCHROME_CARBON -> MonochromeCarbonColorScheme
    UaoThemeId.MONOCHROME_SLATE -> MonochromeSlateColorScheme
    UaoThemeId.MONOCHROME_SEPIA -> MonochromeSepiaColorScheme
    UaoThemeId.MONOCHROME_INK_LIGHT -> MonochromeInkLightColorScheme
    UaoThemeId.HIGH_CONTRAST_AMBER -> HighContrastAmberColorScheme
    UaoThemeId.HIGH_CONTRAST_EMERALD -> HighContrastEmeraldColorScheme
    UaoThemeId.HIGH_CONTRAST_CYAN -> HighContrastCyanColorScheme
    UaoThemeId.HIGH_CONTRAST_WHITE -> HighContrastWhiteColorScheme
    UaoThemeId.DEEP_NAVY_GOLD -> DeepNavyGoldColorScheme
    UaoThemeId.GRAPHITE_LIME -> GraphiteLimeColorScheme
    UaoThemeId.ORANGE_BAO -> OrangeBaoColorScheme
    UaoThemeId.CYBER_SYNTH -> CyberSynthColorScheme
    UaoThemeId.ROYAL_AMETHYST -> RoyalAmethystColorScheme
    UaoThemeId.VINTAGE_TUBE -> VintageTubeColorScheme
    UaoThemeId.MATCHA_ZEN -> MatchaZenColorScheme
    UaoThemeId.SAKURA_BLOSSOM -> SakuraBlossomColorScheme
}

fun tokensForTheme(themeId: UaoThemeId): UaoDesignTokens {
    val cs = colorSchemeForTheme(themeId)
    val mono = themeId.isMonochrome
    val topAccents = when {
        mono && themeId.isDark -> UaoTopBarButtonAccents(
            output = Color(0xFFF5F5F5),
            workflow = Color(0xFFD6D6D6),
            floatingPlayer = Color(0xFFE5E5E5),
            voiceMic = Color(0xFFFAFAFA),
            smartPopup = Color(0xFFA3A3A3),
            quickAccess = Color(0xFFDBDBDB),
            aiLauncher = Color(0xFFEDEDED),
            settings = Color(0xFFB8B8B8)
        )
        mono -> UaoTopBarButtonAccents(
            output = Color(0xFF171717),
            workflow = Color(0xFF404040),
            floatingPlayer = Color(0xFF262626),
            voiceMic = Color(0xFF0A0A0A),
            smartPopup = Color(0xFF525252),
            quickAccess = Color(0xFF2E2E2E),
            aiLauncher = Color(0xFF1F1F1F),
            settings = Color(0xFF383838)
        )
        themeId.isDark -> UaoTopBarButtonAccents(
            output = TopAccentOutputDark,
            workflow = TopAccentWorkflowDark,
            floatingPlayer = TopAccentPlayerDark,
            voiceMic = TopAccentVoiceDark,
            smartPopup = TopAccentPopupDark,
            quickAccess = TopAccentQuickDark,
            aiLauncher = TopAccentAiDark,
            settings = TopAccentSettingsDark
        )
        else -> UaoTopBarButtonAccents(
            output = TopAccentOutputLight,
            workflow = TopAccentWorkflowLight,
            floatingPlayer = TopAccentPlayerLight,
            voiceMic = TopAccentVoiceLight,
            smartPopup = TopAccentPopupLight,
            quickAccess = TopAccentQuickLight,
            aiLauncher = TopAccentAiLight,
            settings = TopAccentSettingsLight
        )
    }
    return UaoDesignTokens(
        background = cs.background,
        surface = cs.surface,
        primary = cs.primary,
        secondary = cs.secondary,
        accent = cs.tertiary,
        textPrimary = cs.onSurface,
        textSecondary = cs.onSurfaceVariant,
        border = cs.outline,
        success = when {
            mono && themeId.isDark -> Color(0xFFE4E4E7)
            mono -> Color(0xFF27272A)
            themeId.isDark -> NominalGreen
            else -> Color(0xFF15803D)
        },
        warning = when {
            mono && themeId.isDark -> Color(0xFFA1A1AA)
            mono -> Color(0xFF52525B)
            themeId.isDark -> PeakAmber
            else -> PeakAmberLight
        },
        error = cs.error,
        topBarAccents = topAccents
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
