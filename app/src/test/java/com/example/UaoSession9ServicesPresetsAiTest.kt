package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiSystemPromptPresets
import com.example.core.library.QuickActionsCenter
import com.example.core.models.ModuleType
import com.example.core.storage.UaoStorageManager
import com.example.core.system.UaoQuickTileStateHelper
import com.example.core.system.UaoStudioWidgetStateHelper
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSession9ServicesPresetsAiTest {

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
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `QuickTile and StudioWidget display formatted time progress accurately`() {
        assertEquals("0:00", UaoQuickTileStateHelper.formatTimeMs(-500L))
        assertEquals("1:05", UaoQuickTileStateHelper.formatTimeMs(65_000L))
        assertEquals("12:30", UaoQuickTileStateHelper.formatTimeMs(750_000L))

        val tile = UaoQuickTileStateHelper.computeSnapshot(
            title = "Marrakech Groove",
            artist = "MFTH Studio",
            isPlaying = true,
            posMs = 72_000L,
            durMs = 225_000L,
            defaultLabel = "UAO Lecteur",
            playingLabel = "En lecture",
            pausedLabel = "En pause",
            openStudioLabel = "Ouvrir Studio"
        )
        assertEquals("En lecture · 1:12 / 3:45", tile.subtitle)

        val clampedTile = UaoQuickTileStateHelper.computeSnapshot(
            title = "Marrakech Groove",
            artist = "",
            isPlaying = false,
            posMs = 500_000L,
            durMs = 180_000L,
            defaultLabel = "UAO Lecteur",
            playingLabel = "En lecture",
            pausedLabel = "En pause",
            openStudioLabel = "Ouvrir Studio"
        )
        assertEquals("En pause · 3:00 / 3:00", clampedTile.subtitle)

        val widget = UaoStudioWidgetStateHelper.buildModel(
            title = "Casablanca Nights",
            artist = "Mahmoud Zuine",
            isPlaying = true,
            posMs = 45_000L,
            durMs = 200_000L,
            idleTitle = "UAO Studio prêt",
            idleSubtitle = "Appuyez pour ouvrir la bibliothèque",
            playingLabel = "En lecture",
            pausedLabel = "En pause"
        )
        assertEquals("En lecture · 0:45 / 3:20 · Mahmoud Zuine", widget.subtitle)
    }

    @Test
    fun `AiSystemPromptPresets has unique ids including spectrum and album release presets`() {
        val entries = AiSystemPromptPresets.entries
        assertTrue(entries.size >= 6)
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertTrue(entries.any { it.id == "mix_spectrum" && it.prompt.contains("10 octaves") })
        assertTrue(entries.any { it.id == "album_release" && it.prompt.contains("LUFS") })
    }

    @Test
    fun `QuickActionsCenter workflow chains include unique podcast voice chain`() {
        val chains = QuickActionsCenter.quickWorkflowChains()
        assertTrue(chains.size >= 6)
        assertEquals(chains.size, chains.map { it.id }.distinct().size)
        val podcast = chains.first { it.id == "chain_podcast_voice" }
        assertEquals(
            listOf(ModuleType.CLEANING, ModuleType.VOCAL_STUDIO, ModuleType.MASTER, ModuleType.EXPORT),
            podcast.steps
        )
    }

    @Test
    fun `UaoRepository seeds Session 9 curated presets with explicit export bitrateKbps idempotently`() = runBlocking {
        val firstSeed = repository.ensureCuratedPresetsSeeded()
        assertTrue("Expected at least 26 curated presets, got $firstSeed", firstSeed >= 26)
        assertEquals(0, repository.ensureCuratedPresetsSeeded())

        val presets = repository.presetsFlow.first()
        assertTrue(presets.any { it.name == "Acoustic / Jazz Natural (-15.5 LUFS)" })
        assertTrue(presets.any { it.name == "R&B / Soul Silky (-12.5 LUFS)" })

        val mp3192 = presets.first { it.name == "Radio / Podcast MP3 192 kbps" }
        assertEquals(192, JSONObject(mp3192.parametersJson).getInt("bitrateKbps"))

        val mp3320 = presets.first { it.name == "MP3 320 kbps Universal" }
        assertEquals(320, JSONObject(mp3320.parametersJson).getInt("bitrateKbps"))

        val aac256 = presets.first { it.name == "Streaming & Réseaux AAC 256k" }
        assertEquals(256, JSONObject(aac256.parametersJson).getInt("bitrateKbps"))
    }
}
