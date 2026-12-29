package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.SoftSynth
import com.example.core.cover.CoverProjectStore
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class UaoSession5PresetsAndScreensTest {

    private lateinit var context: Context
    private lateinit var db: UaoDatabase
    private lateinit var repository: UaoRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = UaoRepository(db, UaoStorageManager(context))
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
        db.close()
    }

    @Test
    fun `CoverProjectStore exposes 10 unique curated studio palettes`() {
        val palettes = CoverProjectStore.curatedPalettes
        assertEquals(10, palettes.size)
        assertEquals(palettes.size, palettes.map { it.id }.distinct().size)
        assertEquals(palettes.size, palettes.map { it.label }.distinct().size)

        val ids = palettes.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("cobalt", "terracotta", "neon_dusk", "mono_carbon", "gold_noir")))
    }

    @Test
    fun `SoftSynth exposes 18 unique built-in presets including new studio timbres`() {
        val presets = SoftSynth.BUILT_IN_PRESETS
        assertEquals(18, presets.size)
        assertEquals(presets.size, presets.map { it.id }.distinct().size)
        assertEquals(presets.size, presets.map { it.name }.distinct().size)

        val ids = presets.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("organ_tone", "fm_glass", "warm_analog_bass")))
    }

    @Test
    fun `UaoRepository seeds new Session 5 Master and Cleaning presets idempotently`() = runBlocking {
        val insertedFirst = repository.ensureCuratedPresetsSeeded()
        assertTrue("Expected at least 23 curated presets, got $insertedFirst", insertedFirst >= 23)

        val all = repository.presetsFlow.first()
        assertTrue(all.any { it.name == "Vinyl Warm Analog (-13 LUFS)" })
        assertTrue(all.any { it.name == "Lo-Fi Chill Tape (-15 LUFS)" })
        assertTrue(all.any { it.name == "De-Hum US 60 Hz + Clarity" })

        val insertedSecond = repository.ensureCuratedPresetsSeeded()
        assertEquals(0, insertedSecond)
    }

    @Test
    fun `UaoErrorLogStore logs Session 5 screen categories and redacts credentials`() {
        UaoErrorLogStore.log(context, "PROJECTS", "Export failed with Bearer secret_token_abc123")
        UaoErrorLogStore.log(context, "MIDI_STUDIO", "Synth render failed sk-proj-9876543210")
        UaoErrorLogStore.log(context, "SOUNDCLOUD", "Open link failed AIzaSyFakeKeyValue123456")

        val entries = UaoErrorLogStore.readEntries(context)
        assertEquals(3, entries.size)
        assertTrue(entries.any { it.category == "PROJECTS" })
        assertTrue(entries.any { it.category == "MIDI_STUDIO" })
        assertTrue(entries.any { it.category == "SOUNDCLOUD" })

        val report = UaoErrorLogStore.exportReport(context)
        assertTrue(report.contains("PROJECTS"))
        assertTrue(report.contains("MIDI_STUDIO"))
        assertTrue(report.contains("SOUNDCLOUD"))
        assertFalse("Bearer token must be redacted", report.contains("secret_token_abc123"))
        assertFalse("sk- token must be redacted", report.contains("sk-proj-9876543210"))
        assertFalse("AIza token must be redacted", report.contains("AIzaSyFakeKeyValue123456"))
    }
}
