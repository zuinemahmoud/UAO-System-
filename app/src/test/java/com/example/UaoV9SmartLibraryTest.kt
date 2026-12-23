package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.library.QuickActionsCenter
import com.example.core.library.TrackIntelTab
import com.example.core.library.TrackIntelligenceBuilder
import com.example.core.models.AudioTrackItem
import com.example.core.models.SyntheticSignalType
import com.example.core.playback.PlayerGestureConfig
import com.example.core.playback.RepeatMode
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV9SmartLibraryTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v9_smart_player", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v9_quick_actions", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v9_lib_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun queueRepeatShuffleSpeedFavoritesResumeHistoryAndGesturesWork() {
        val state = SmartQueueState(listOf(10L, 20L, 30L), currentIndex = 2, repeatMode = RepeatMode.OFF)
        assertEquals(-1, SmartPlaybackQueue.nextIndex(state))
        assertEquals(0, SmartPlaybackQueue.nextIndex(state.copy(repeatMode = RepeatMode.ALL)))
        assertEquals(2, SmartPlaybackQueue.nextIndex(state.copy(repeatMode = RepeatMode.ONE)))
        assertEquals(1, SmartPlaybackQueue.previousIndex(state))
        assertEquals(2, SmartPlaybackQueue.previousIndex(state.copy(currentIndex = 0, repeatMode = RepeatMode.ALL)))

        assertEquals(1.25f, SmartPlaybackQueue.cyclePlaybackSpeed(1.0f), 0.001f)
        assertEquals(0.75f, SmartPlaybackQueue.cyclePlaybackSpeed(2.0f), 0.001f)
        assertTrue(SmartPlaybackQueue.isExtensionSupported("flac"))
        assertFalse(SmartPlaybackQueue.isExtensionSupported("xyz"))

        SmartPlaybackQueue.toggleFavorite(context, 42L)
        assertTrue(42L in SmartPlaybackQueue.loadFavorites(context))
        SmartPlaybackQueue.saveResumePosition(context, 42L, 12345)
        assertEquals(12345, SmartPlaybackQueue.loadResumePosition(context, 42L))
        SmartPlaybackQueue.recordPlayback(context, 42L, "song.wav")
        assertEquals("song.wav", SmartPlaybackQueue.loadPlaybackHistory(context).first().displayName)

        SmartPlaybackQueue.saveGestureConfig(context, PlayerGestureConfig(swipeUpForNowPlaying = false))
        assertFalse(SmartPlaybackQueue.loadGestureConfig(context).swipeUpForNowPlaying)
    }

    @Test
    fun trackIntelligenceBuildsAll9TabsWithoutFabricatingMissingValues() {
        val wav = File(workDir, "untagged.wav")
        WavCodec.generateSyntheticWav(wav, SyntheticSignalType.DYNAMIC_CHORD, durationSeconds = 2.0)
        val item = AudioTrackItem(
            id = 1L,
            displayName = "untagged.wav",
            filePath = wav.absolutePath,
            format = "WAV",
            codec = "PCM",
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            durationMs = 2000L,
            sizeBytes = wav.length(),
            sha256 = "b".repeat(64)
        )
        val sheet = TrackIntelligenceBuilder.build(context, item, analysis = null)
        assertEquals(9, sheet.tabs.size)
        TrackIntelTab.entries.forEach { tab ->
            assertTrue("Tab $tab should be present", sheet.tabs.containsKey(tab))
        }
        val ids = sheet.tabs[TrackIntelTab.IDENTIFIERS].orEmpty().associateBy { it.key }
        assertEquals(TrackIntelligenceBuilder.UNKNOWN, ids["ISRC"]?.value)
        assertEquals(TrackIntelligenceBuilder.NOT_MEASURED, ids["Chromaprint"]?.value)
    }

    @Test
    fun quickActionsCenterChecksCompatibilityFavoritesAndRecommendations() {
        assertEquals(17, QuickActionsCenter.allActions.size)
        val mp3Track = AudioTrackItem(
            id = 2L,
            displayName = "song.mp3",
            filePath = "/tmp/song.mp3",
            format = "MP3",
            codec = "MP3",
            sampleRate = 44100,
            bitDepth = 0,
            channels = 2,
            durationMs = 5000L,
            sizeBytes = 50000L,
            sha256 = "c".repeat(64)
        )
        val wmSpec = QuickActionsCenter.allActions.first { it.id == "watermark" }
        assertFalse("MP3 should not pretend direct BPSK WAV/FLAC watermark compatibility", QuickActionsCenter.isCompatible(wmSpec, mp3Track))

        QuickActionsCenter.toggleFavorite(context, "analyze")
        val recs = QuickActionsCenter.recommendActionsForTrack(mp3Track, intelligence = null)
        assertTrue(recs.any { it.actionId == "analyze" })
    }
}
