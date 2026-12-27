package com.example

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.metadata.TrackArtworkCache
import com.example.core.models.AudioTrackItem
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.MiniPlayerStyle
import com.example.core.models.PlayerPresentationMode
import com.example.core.models.SyntheticSignalType
import com.example.core.playback.FloatingOverlayService
import com.example.core.playback.PlaybackState
import com.example.core.playback.RepeatMode
import com.example.core.playback.SleepTimerController
import com.example.core.playback.SleepTimerOption
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.core.playback.UnifiedPlayerState
import com.example.core.playback.WaveformCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoUnifiedPlayerAndFloatingTest {

    private fun sampleTrack(
        id: Long,
        title: String = "Track $id",
        artist: String = "Artist $id",
        album: String = "Album $id",
        durationMs: Long = 180_000L,
        path: String = "/tmp/track_$id.wav"
    ) = AudioTrackItem(
        id = id,
        displayName = title,
        filePath = path,
        format = "WAV",
        codec = "PCM",
        sampleRate = 48_000,
        channels = 2,
        bitDepth = 24,
        durationMs = durationMs,
        sizeBytes = 1024_000L,
        sha256 = "abc$id",
        artist = artist,
        album = album
    )

    @Test
    fun `fullscreen mode and mini player style migrate legacy preferences cleanly`() {
        assertEquals(FullscreenPlayerMode.LIST, FullscreenPlayerMode.fromId("EXPANDED_SHEET"))
        assertEquals(FullscreenPlayerMode.COVER, FullscreenPlayerMode.fromId("LARGE_COVER"))
        assertEquals(FullscreenPlayerMode.DETAIL, FullscreenPlayerMode.fromId("detail"))
        assertEquals(FullscreenPlayerMode.COVER, FullscreenPlayerMode.fromId("UNKNOWN_LEGACY"))
        assertEquals(FullscreenPlayerMode.COVER, FullscreenPlayerMode.fromId(null))

        assertEquals(MiniPlayerStyle.BAR, MiniPlayerStyle.fromId("MINI_BAR"))
        assertEquals(MiniPlayerStyle.BAR, MiniPlayerStyle.fromId("COMPACT_MINI"))
        assertEquals(MiniPlayerStyle.BUTTON, MiniPlayerStyle.fromId("FLOATING_BUTTON"))
        assertEquals(MiniPlayerStyle.AUTO, MiniPlayerStyle.fromId("AUTO_STUDIO_BUTTON"))
        assertEquals(MiniPlayerStyle.AUTO, MiniPlayerStyle.fromId(null))

        assertEquals(PlayerPresentationMode.LARGE_COVER, PlayerPresentationMode.fromId("COVER"))
        assertEquals(PlayerPresentationMode.EXPANDED_SHEET, PlayerPresentationMode.fromId("LIST"))
        assertEquals(PlayerPresentationMode.COMPACT_MINI, PlayerPresentationMode.fromId("BUTTON"))
        assertEquals(PlayerPresentationMode.LIBRARY_INTEGRATED, PlayerPresentationMode.fromId("AUTO"))
    }

    @Test
    fun `unified player state handles missing artist missing artwork very long title and 1000-track queue`() {
        val longTitle = "Very Long Studio Recording Title ".repeat(12).trim()
        val tracks = (1L..1000L).map { idx ->
            sampleTrack(
                id = idx,
                title = if (idx == 1L) longTitle else "Track $idx",
                artist = if (idx == 1L) "" else "Artist $idx",
                durationMs = 60_000L
            )
        }
        val tracksById = tracks.associateBy { it.id }
        val state = UnifiedPlayerState(
            playback = PlaybackState(
                activePath = tracks.first().filePath,
                activeLabel = longTitle,
                isPlaying = true,
                positionMs = 15_000,
                durationMs = 60_000,
                playbackSpeed = 1.25f,
                activeTrackId = 1L,
                activeArtist = "",
                artworkPath = null
            ),
            activeTrack = tracks.first(),
            queueTrackIds = tracks.map { it.id },
            queueCurrentIndex = 0,
            repeatMode = RepeatMode.ALL,
            shuffleEnabled = false,
            volume = 0.8f
        )

        assertTrue(state.hasActiveTrack)
        assertTrue(state.isPlaying)
        assertEquals(longTitle, state.displayTitle)
        assertEquals("", state.displayArtist)
        assertNull(state.artworkPath)
        assertEquals(0.25f, state.progress, 0.001f)
        // 45s left on track 1 + 999 * 60s = 59,985,000 ms
        assertEquals(59_985_000L, state.remainingQueueDurationMs(tracksById))
    }

    @Test
    fun `queue shuffle repeat speed cycling and navigation work as expected`() {
        val base = SmartQueueState(
            queueTrackIds = listOf(1L, 2L, 3L, 4L, 5L),
            currentIndex = 0,
            repeatMode = RepeatMode.OFF,
            shuffleEnabled = false,
            playbackSpeed = 1.0f
        )
        assertEquals(1, SmartPlaybackQueue.nextIndex(base))
        assertEquals(0, SmartPlaybackQueue.previousIndex(base))

        val repeatAll = base.copy(currentIndex = 4, repeatMode = RepeatMode.ALL)
        assertEquals(0, SmartPlaybackQueue.nextIndex(repeatAll))
        assertEquals(4, SmartPlaybackQueue.previousIndex(base.copy(repeatMode = RepeatMode.ALL)))

        val repeatOne = base.copy(currentIndex = 2, repeatMode = RepeatMode.ONE)
        assertEquals(RepeatMode.OFF, SmartPlaybackQueue.cycleRepeatMode(repeatOne.repeatMode))
        assertEquals(RepeatMode.ALL, SmartPlaybackQueue.cycleRepeatMode(RepeatMode.OFF))
        assertEquals(RepeatMode.ONE, SmartPlaybackQueue.cycleRepeatMode(RepeatMode.ALL))

        val speed1 = SmartPlaybackQueue.cyclePlaybackSpeed(1.0f)
        assertTrue(speed1 != 1.0f)

        val shuffledNext = SmartPlaybackQueue.nextIndex(base.copy(shuffleEnabled = true))
        assertNotNull(shuffledNext)
        assertTrue(shuffledNext in 0..4)
    }

    @Test
    fun `sleep timer supports end of track interception and cancel`() {
        var expiredCount = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val timer = SleepTimerController(scope) { expiredCount++ }

        assertFalse(timer.consumeEndOfTrackIfArmed())
        timer.setOption(SleepTimerOption.END_OF_TRACK)
        assertTrue(timer.state.value.isActive)
        assertTrue(timer.state.value.stopAtEndOfTrack)

        assertTrue(timer.consumeEndOfTrackIfArmed())
        assertEquals(1, expiredCount)
        assertFalse(timer.state.value.isActive)
        assertFalse(timer.consumeEndOfTrackIfArmed())

        timer.setOption(SleepTimerOption.MIN_15)
        assertTrue(timer.state.value.isActive)
        timer.cancel()
        assertFalse(timer.state.value.isActive)
    }

    @Test
    fun `waveform cache returns null on missing or non-wav and extracts real peaks from wav`() = runBlocking {
        WaveformCache.clear()
        assertNull(WaveformCache.loadPeaks("/does/not/exist.wav"))

        val fakeMp3 = File.createTempFile("uao_fake_", ".mp3")
        fakeMp3.writeBytes(ByteArray(256) { 0x11 })
        try {
            assertNull(WaveformCache.loadPeaks(fakeMp3.absolutePath))
        } finally {
            fakeMp3.delete()
        }

        val wav = File.createTempFile("uao_wave_", ".wav")
        try {
            WavCodec.generateSyntheticWav(wav, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 0.5)
            val peaks = WaveformCache.loadPeaks(wav.absolutePath, barCount = 32)
            assertNotNull(peaks)
            assertEquals(32, peaks!!.size)
            assertTrue(peaks.any { it > 0.05f })
            assertTrue(peaks.all { it in 0f..1f })
            assertNotNull(WaveformCache.getCached(wav.absolutePath, barCount = 32))
        } finally {
            wav.delete()
        }
    }

    @Test
    fun `artwork cache resolves sidecar cover returns null when missing and guards contrast`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TrackArtworkCache.clearMemoryCaches()

        assertNull(TrackArtworkCache.resolveArtworkPath(context, "/nonexistent/song.wav"))

        val dir = File(context.cacheDir, "art_test_${System.currentTimeMillis()}").apply { mkdirs() }
        val audioFile = File(dir, "demo.wav").apply { writeBytes(ByteArray(64)) }
        val coverFile = File(dir, "cover.png").apply { writeBytes(ByteArray(128) { 0x7F }) }
        try {
            val resolved = TrackArtworkCache.resolveArtworkPath(context, audioFile.absolutePath)
            assertEquals(coverFile.absolutePath, resolved)
        } finally {
            dir.deleteRecursively()
        }

        val darkSurface = Color(0xFF101318)
        val safeTint = TrackArtworkCache.safeBackdropColor(0xFFFFFFFF.toInt(), darkSurface, strength = 0.30f)
        assertTrue(abs(safeTint.luminance() - darkSurface.luminance()) <= 0.221f)
        assertEquals(darkSurface, TrackArtworkCache.safeBackdropColor(null, darkSurface))
    }

    @Test
    fun `floating overlay service degrades safely when permission is denied`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val allowed = Settings.canDrawOverlays(context)
        if (!allowed) {
            assertFalse(FloatingOverlayService.canDrawOverlays(context))
            assertFalse(FloatingOverlayService.start(context))
        }
    }

    @Test
    fun `help screen contains no firebase reference and localized player strings exist in en fr ar`() {
        val root = File("src/main")
        val baseDir = if (root.exists()) root else File("app/src/main")
        val helpFile = File(baseDir, "java/com/example/ui/screens/HelpWikiAboutScreen.kt")
        assertTrue("HelpWikiAboutScreen.kt must exist", helpFile.exists())
        val helpText = helpFile.readText().lowercase()
        assertFalse("HelpWikiAboutScreen must not mention Firebase", helpText.contains("firebase"))

        val enXml = File(baseDir, "res/values/strings.xml").readText()
        val frXml = File(baseDir, "res/values-fr/strings.xml").readText()
        val arXml = File(baseDir, "res/values-ar/strings.xml").readText()
        val requiredKeys = listOf(
            "player_mode_cover",
            "player_mode_list",
            "player_mode_detail",
            "player_detail_not_analyzed",
            "player_detail_analyze_now",
            "player_queue_save_playlist",
            "player_queue_undo",
            "player_queue_play_next",
            "player_queue_add",
            "player_sleep_timer",
            "player_mini_style_bar",
            "player_mini_style_button",
            "player_mini_style_auto",
            "floating_overlay_dialog_title",
            "floating_overlay_denied"
        )
        for (key in requiredKeys) {
            val token = "name=\"$key\""
            assertTrue("EN missing $key", enXml.contains(token))
            assertTrue("FR missing $key", frXml.contains(token))
            assertTrue("AR missing $key", arXml.contains(token))
        }
    }
}
