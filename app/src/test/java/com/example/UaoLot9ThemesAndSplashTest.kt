package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.UaoThemeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * LOT 9 — Verification suite for the 34 UaoThemeId themes, logo identity (« uao » pentagram),
 * and Android 12+ SplashScreen theme configuration.
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot9ThemesAndSplashTest {

    @Test
    fun allUaoThemesResolveCorrectlyAndHaveLabels() {
        assertEquals(34, UaoThemeId.entries.size)
        UaoThemeId.entries.forEach { themeId ->
            assertNotNull(themeId.label)
            assertTrue(themeId.label.isNotBlank())
            val resolved = UaoThemeId.fromId(themeId.name, themeId.isDark)
            assertEquals(themeId, resolved)
        }
    }

    @Test
    fun orangeBaoThemePresentsUaoIdentity() {
        val orangeBao = UaoThemeId.ORANGE_BAO
        assertEquals("UAO Orange", orangeBao.label)
        assertTrue(orangeBao.isDark)
    }

    @Test
    fun splashScreenAndThemeValuesExistInResources() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val themeResId = context.resources.getIdentifier("Theme.App.Starting", "style", context.packageName)
        assertTrue("Theme.App.Starting must be defined in themes.xml", themeResId != 0)

        val colorResId = context.resources.getIdentifier("studio_obsidian", "color", context.packageName)
        assertTrue("studio_obsidian color must be defined in colors.xml", colorResId != 0)
    }
}
