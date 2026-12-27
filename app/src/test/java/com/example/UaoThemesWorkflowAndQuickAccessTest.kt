package com.example

import androidx.compose.ui.graphics.Color
import com.example.core.models.ModuleType
import com.example.data.prefs.UaoPreferences
import com.example.ui.components.moduleAccentColors
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme
import com.example.ui.theme.tokensForTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoThemesWorkflowAndQuickAccessTest {

    @Test
    fun allNineteenThemesIncludingSixMonochromeAreValidAndDistinct() {
        val themes = UaoThemeId.entries
        assertEquals(19, themes.size)

        val monoThemes = themes.filter { it.isMonochrome }
        assertEquals(6, monoThemes.size)
        assertTrue(monoThemes.any { it.isDark })
        assertTrue(monoThemes.any { !it.isDark })

        val seenBackgrounds = mutableSetOf<Color>()
        themes.forEach { tid ->
            assertEquals(tid, UaoThemeId.fromId(tid.name, fallbackDark = !tid.isDark))
            val cs = colorSchemeForTheme(tid)
            val tok = tokensForTheme(tid)
            assertNotEquals("background vs text must differ for $tid", cs.background, cs.onBackground)
            assertNotEquals("surface vs text must differ for $tid", cs.surface, cs.onSurface)
            assertNotEquals("primary vs onPrimary must differ for $tid", cs.primary, cs.onPrimary)
            assertEquals(cs.primary, tok.primary)
            seenBackgrounds.add(cs.background)
        }
        assertTrue("Expected distinct backgrounds across theme catalog", seenBackgrounds.size >= 15)
    }

    @Test
    fun monochromeThemesUseNeutralLowSaturationAccents() {
        UaoThemeId.entries.filter { it.isMonochrome }.forEach { tid ->
            val cs = colorSchemeForTheme(tid)
            val spread = maxOf(cs.primary.red, cs.primary.green, cs.primary.blue) -
                minOf(cs.primary.red, cs.primary.green, cs.primary.blue)
            assertTrue("Monochrome theme $tid primary must remain neutral (spread=$spread)", spread <= 0.10f)
        }
    }

    @Test
    fun moduleAccentColorsVaryOnColorThemesAndStayNeutralOnMonochrome() {
        val darkContents = ModuleType.entries.map {
            moduleAccentColors(it, UaoThemeId.DARK_STUDIO, variedColors = true).content
        }.toSet()
        assertTrue("Expected rich varied module colors on color themes, got ${darkContents.size}", darkContents.size >= 10)

        val lightContents = ModuleType.entries.map {
            moduleAccentColors(it, UaoThemeId.LIGHT_STUDIO, variedColors = true).content
        }.toSet()
        assertTrue("Expected rich varied module colors on light themes, got ${lightContents.size}", lightContents.size >= 10)

        // Uniform mode disables color variation
        val uniformContents = ModuleType.entries.map {
            moduleAccentColors(it, UaoThemeId.DARK_STUDIO, variedColors = false).content
        }.toSet()
        assertEquals(1, uniformContents.size)

        // Monochrome themes remain low-saturation even when variedIconColors = true
        ModuleType.entries.forEach { mod ->
            val c = moduleAccentColors(mod, UaoThemeId.MONOCHROME_OLED, variedColors = true).content
            val spread = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
            assertTrue("Monochrome module icon $mod must stay neutral (spread=$spread)", spread <= 0.08f)
        }
    }

    @Test
    fun defaultPreferencesEnableAnimatedAndVariedIcons() {
        val prefs = UaoPreferences()
        assertTrue(prefs.animatedIconsEnabled)
        assertTrue(prefs.variedIconColors)
    }
}
