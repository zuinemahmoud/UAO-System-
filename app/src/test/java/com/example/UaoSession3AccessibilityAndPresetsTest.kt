package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.WavCodec
import com.example.core.dsp.VocalPreset
import com.example.core.dsp.VocalStudioEngine
import com.example.core.playback.AbAudioPlayer
import com.example.core.storage.PortableProfileManager
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.UaoPreferences
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme
import com.example.ui.theme.tokensForTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSession3AccessibilityAndPresetsTest {

    private lateinit var context: Context
    private lateinit var db: UaoDatabase
    private lateinit var storage: UaoStorageManager
    private lateinit var repository: UaoRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
        db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = UaoStorageManager(context)
        repository = UaoRepository(db, storage)
    }

    @After
    fun tearDown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        db.close()
    }

    @Test
    fun `theme catalog has 34 unique accessible themes including 7 monochrome and high-contrast themes`() {
        assertEquals(34, UaoThemeId.entries.size)
        assertEquals(34, UaoThemeId.entries.map { it.label }.distinct().size)
        val mono = UaoThemeId.entries.filter { it.isMonochrome }
        assertEquals(7, mono.size)
        val highContrast = UaoThemeId.entries.filter { it.isHighContrast }
        assertTrue("Expected at least 8 high-contrast themes", highContrast.size >= 8)
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.COBALT_MIX))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.TERRACOTTA_CLAY))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.MONOCHROME_CARBON))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.HIGH_CONTRAST_AMBER))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.ORANGE_BAO))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.CYBER_SYNTH))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.ROYAL_AMETHYST))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.VINTAGE_TUBE))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.MATCHA_ZEN))
        assertTrue(UaoThemeId.entries.contains(UaoThemeId.SAKURA_BLOSSOM))

        UaoThemeId.entries.forEach { theme ->
            val cs = colorSchemeForTheme(theme)
            val tok = tokensForTheme(theme)
            assertNotEquals("background and onSurface must differ for $theme", cs.background, cs.onSurface)
            assertNotEquals("surface and onSurface must differ for $theme", cs.surface, cs.onSurface)
            assertNotEquals("primary and background must differ for $theme", cs.primary, cs.background)
            assertNotEquals("tokens textPrimary and background must differ for $theme", tok.textPrimary, tok.background)
        }
    }

    @Test
    fun `uiFontScale clamps safely, resets to 1f, and roundtrips in PortableProfileManager`() = runBlocking {
        val store = SettingsStore(context)
        store.setUiFontScale(2.5f)
        assertEquals(1.35f, store.preferencesFlow.first().uiFontScale, 0.001f)

        store.setUiFontScale(0.4f)
        assertEquals(0.85f, store.preferencesFlow.first().uiFontScale, 0.001f)

        store.setUiFontScale(1.15f)
        val prefs = store.preferencesFlow.first()
        assertEquals(1.15f, prefs.uiFontScale, 0.001f)

        val exportedJson = PortableProfileManager.exportJson(
            context = context,
            prefs = prefs.copy(themeId = UaoThemeId.MONOCHROME_CARBON.name, darkTheme = true),
            artistProfiles = emptyList(),
            allPresets = emptyList()
        )

        store.resetUnifiedDefaults()
        val resetPrefs = store.preferencesFlow.first()
        assertEquals(1.0f, resetPrefs.uiFontScale, 0.001f)
        assertEquals(UaoThemeId.DARK_STUDIO.name, resetPrefs.themeId)

        val importResult = PortableProfileManager.importProfile(context, exportedJson, store, repository)
        assertTrue("Portable import should succeed: ${importResult.exceptionOrNull()}", importResult.isSuccess)

        val restored = store.preferencesFlow.first()
        assertEquals(1.15f, restored.uiFontScale, 0.001f)
        assertEquals(UaoThemeId.MONOCHROME_CARBON.name, restored.themeId)
    }

    @Test
    fun `expanded 9 VocalPreset chains have distinct labels and process synthetic WAV cleanly`() {
        assertEquals(9, VocalPreset.entries.size)
        assertEquals(9, VocalPreset.entries.map { it.label }.distinct().size)
        assertTrue(VocalPreset.entries.contains(VocalPreset.PODCAST_WARM))
        assertTrue(VocalPreset.entries.contains(VocalPreset.TRAP_ADLIB_BRIGHT))
        assertTrue(VocalPreset.entries.contains(VocalPreset.BALLAD_AIR))
        assertTrue(VocalPreset.entries.contains(VocalPreset.BROADCAST_SPOKEN))

        val sr = 44100
        val frames = sr / 4
        val inWav = File.createTempFile("uao_voc_in_", ".wav", context.cacheDir)
        val outWav = File.createTempFile("uao_voc_out_", ".wav", context.cacheDir)
        try {
            val samples = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val v = 0.25 * sin(2.0 * PI * 440.0 * i / sr)
                samples[i * 2] = v
                samples[i * 2 + 1] = v
            }
            WavCodec.StreamingWavWriter(inWav, sr, 2, 16).use { w ->
                w.writeInterleaved(samples, frames)
            }
            val params = VocalPreset.TRAP_ADLIB_BRIGHT.toVocalParams()
            VocalStudioEngine.processWav(inWav, outWav, params)
            assertTrue("Vocal output WAV must exist and be non-empty", outWav.exists() && outWav.length() > 44L)
            val hdr = WavCodec.readHeader(outWav)
            assertEquals(sr, hdr.sampleRate)
            assertEquals(2, hdr.channels)
        } finally {
            inWav.delete()
            outWav.delete()
        }
    }

    @Test
    fun `AbAudioPlayer clamps playbackSpeed and computes safe ducked volume`() {
        val player = AbAudioPlayer(null)
        player.setPlaybackSpeed(0.1f)
        assertEquals(0.5f, player.state.value.playbackSpeed, 0.001f)
        player.setPlaybackSpeed(4.0f)
        assertEquals(2.0f, player.state.value.playbackSpeed, 0.001f)

        val normal = AbAudioPlayer.computeLinearVolume(gainDb = -6f, userVolume = 0.5f, isDucked = false)
        val ducked = AbAudioPlayer.computeLinearVolume(gainDb = -6f, userVolume = 0.5f, isDucked = true)
        assertTrue("Ducked volume ($ducked) must stay <= normal ($normal)", ducked <= normal && ducked > 0f)
    }
}
