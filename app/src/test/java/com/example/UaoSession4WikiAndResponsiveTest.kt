package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.SecureKeyVault
import com.example.core.dsp.AudioComparator
import com.example.core.live.LivePreset
import com.example.core.live.LivePresetManager
import com.example.core.runtime.UaoErrorLogStore
import com.example.ui.screens.UAO_WIKI_ENTRIES
import com.example.ui.screens.buildWikiAssistantPrompt
import com.example.ui.screens.findMatchingWikiEntries
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSession4WikiAndResponsiveTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
        UaoErrorLogStore.clear(context)
    }

    @After
    fun tearDown() {
        UaoErrorLogStore.clear(context)
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun `updated wiki documents 22 themes, vocal presets, TalkBack tablette, and portable profile without firebase`() {
        assertTrue("Expected at least 32 enriched wiki entries", UAO_WIKI_ENTRIES.size >= 32)
        UAO_WIKI_ENTRIES.forEach { entry ->
            assertFalse("Firebase forbidden in topic ${entry.topic}", entry.topic.contains("firebase", true))
            assertFalse("Firebase forbidden in beginner ${entry.topic}", entry.beginner.contains("firebase", true))
            assertFalse("Firebase forbidden in technical ${entry.topic}", entry.technical.contains("firebase", true))
        }

        val themeMatches = findMatchingWikiEntries("taille de texte Monochrome Carbon")
        assertTrue(themeMatches.any { it.topic.contains("22 Thèmes") })

        val vocalMatches = findMatchingWikiEntries("Coach Voix IA presets vocaux")
        assertTrue(vocalMatches.any { it.topic.contains("Vocal Studio") })

        val a11yMatches = findMatchingWikiEntries("TalkBack tablette paysage")
        assertTrue(a11yMatches.any { it.topic.contains("Accessibilité TalkBack") })

        val portableMatches = findMatchingWikiEntries("profil portable journal diagnostic")
        assertTrue(portableMatches.any { it.topic.contains("Profil Portable MFTH") })

        val prompt = buildWikiAssistantPrompt("Comment activer la taille de texte ?", themeMatches)
        assertTrue(prompt.contains("22 Thèmes"))
        assertTrue(prompt.contains("Comment activer la taille de texte ?"))
    }

    @Test
    fun `AudioComparator handles empty, single, identical, and clamped LUFS and spectrum edge cases`() {
        assertEquals(emptyList<Float>(), AudioComparator.loudnessMatchGainsDb(emptyList()))
        assertEquals(listOf(0f), AudioComparator.loudnessMatchGainsDb(listOf(-14.0)))
        assertEquals(listOf(0f, 0f), AudioComparator.loudnessMatchGainsDb(listOf(-14.0, null)))
        assertEquals(listOf(0f, 0f), AudioComparator.loudnessMatchGainsDb(listOf(-14.0, -90.0)))
        assertEquals(listOf(0f, 0f), AudioComparator.loudnessMatchGainsDb(listOf(-14.0, Double.NaN)))

        val gains = AudioComparator.loudnessMatchGainsDb(listOf(-14.0, -10.0, -35.0))
        assertEquals(3, gains.size)
        assertEquals(-18.0f, gains[0], 0.001f)
        assertEquals(-18.0f, gains[1], 0.001f)
        assertEquals(0.0f, gains[2], 0.001f)

        assertEquals(0.0, AudioComparator.spectrumSimilarity(emptyList(), listOf(-20.0)), 0.001)
        val bands = listOf(-22.0, -24.0, -26.0, -28.0)
        assertEquals(1.0, AudioComparator.spectrumSimilarity(bands, bands), 0.001)
        val tilted = listOf(-10.0, -20.0, -35.0, -45.0)
        val sim = AudioComparator.spectrumSimilarity(bands, tilted)
        assertTrue("Similarity $sim must stay in [0.0, 1.0]", sim in 0.0..1.0)
    }

    @Test
    fun `UaoErrorLogStore logs visual module categories safely and redacts tokens`() {
        UaoErrorLogStore.log(context, "VISUALIZER", "Waveform extract failed on non-wav")
        UaoErrorLogStore.log(context, "WIKI_AI", "Timeout key sk-secret-1234567890abcd")
        UaoErrorLogStore.log(context, "COVER_STUDIO", "Export PNG aborted")

        val entries = UaoErrorLogStore.readEntries(context)
        assertEquals(3, entries.size)
        assertTrue(entries.any { it.category == "VISUALIZER" })
        assertTrue(entries.any { it.category == "WIKI_AI" })
        assertTrue(entries.any { it.category == "COVER_STUDIO" })

        val report = UaoErrorLogStore.exportReport(context)
        assertTrue(report.contains("VISUALIZER"))
        assertTrue(report.contains("COVER_STUDIO"))
        assertFalse("Secret sk- token must be redacted", report.contains("sk-secret-1234567890abcd"))
    }

    @Test
    fun `LivePresetManager built-ins have unique IDs and duplicate generates fresh copy`() {
        val builtIns = LivePresetManager.BUILT_IN_PRESETS
        assertTrue(builtIns.size >= 12)
        assertEquals(builtIns.size, builtIns.map { it.id }.distinct().size)

        val base = LivePreset(id = "custom_1", name = "Mon Son Live", isFavorite = true)
        val copy = LivePresetManager.duplicate(base)
        assertNotEquals(base.id, copy.id)
        assertTrue(copy.name.contains("Mon Son Live"))
        assertFalse("Duplicated copy clears favorite star initially", copy.isFavorite)
        assertEquals(base.params, copy.params)
    }
}
