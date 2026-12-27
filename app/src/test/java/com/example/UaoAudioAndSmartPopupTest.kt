package com.example

import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState
import com.example.core.playback.UaoPlaybackService
import com.example.ui.ActiveJobState
import com.example.ui.components.SmartContextActionId
import com.example.ui.components.SmartContextAdvisor
import com.example.ui.components.SmartTone
import com.example.ui.theme.UaoThemeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UaoAudioAndSmartPopupTest {

    private fun sampleTrack(path: String = "/tmp/test.wav") = AudioTrackItem(
        id = 1L,
        displayName = "Test Song",
        filePath = path,
        format = "WAV",
        codec = "PCM",
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        durationMs = 180_000L,
        sizeBytes = 20_000_000L,
        sha256 = "abc123"
    )

    private fun sampleAnalysis(
        lufs: Double = -14.2,
        truePeak: Double = -1.2,
        clipping: Long = 0L,
        path: String = "/tmp/test.wav",
        sha: String = "abc123"
    ) = AnalysisResult(
        fileName = "test.wav",
        filePath = path,
        format = "WAV",
        codec = "PCM",
        containerDetails = "PCM 24-bit",
        durationMs = 180_000L,
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 20_000_000L,
        samplePeakDbfs = truePeak,
        truePeakDbtp = truePeak,
        rmsDbfs = -16.0,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 2.0,
        loudnessRangeLu = 6.5,
        crestFactorDb = 11.0,
        dcOffsetDb = -72.0,
        dcOffsetLinear = 0.0002,
        stereoCorrelation = 0.65,
        clippingSamples = clipping,
        clippingEvents = if (clipping > 0) 2 else 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 },
        waveformPeaks = List(96) { 0.4f },
        sha256 = sha,
        issues = emptyList()
    )

    @Test
    fun computeLinearVolumeNeverBoostsQuietAudioDuringDucking() {
        val quietNormal = AbAudioPlayer.computeLinearVolume(gainDb = 0f, userVolume = 0.10f, isDucked = false)
        val quietDucked = AbAudioPlayer.computeLinearVolume(gainDb = 0f, userVolume = 0.10f, isDucked = true)
        assertEquals(0.10f, quietNormal, 0.001f)
        assertEquals(0.025f, quietDucked, 0.001f)
        assertTrue("Ducked quiet audio must always be strictly quieter", quietDucked < quietNormal)

        val loudDucked = AbAudioPlayer.computeLinearVolume(gainDb = -6f, userVolume = 1.0f, isDucked = true)
        assertTrue(loudDucked in 0.10f..0.15f)
        assertEquals(0f, AbAudioPlayer.computeLinearVolume(gainDb = 0f, userVolume = 0f, isDucked = true), 0.0001f)
        assertEquals(1f, AbAudioPlayer.computeLinearVolume(gainDb = 0f, userVolume = 2.0f, isDucked = false), 0.0001f)
    }

    @Test
    fun compatibilityDecodeEligibilityChecksRealFileAndExtension() {
        val wavFile = File.createTempFile("uao_compat_", ".wav")
        val txtFile = File.createTempFile("uao_compat_", ".txt")
        try {
            assertTrue(AbAudioPlayer.shouldAttemptCompatibilityDecode(wavFile))
            assertFalse(AbAudioPlayer.shouldAttemptCompatibilityDecode(txtFile))
            assertFalse(AbAudioPlayer.shouldAttemptCompatibilityDecode(File("/nonexistent/missing.flac")))
        } finally {
            wavFile.delete()
            txtFile.delete()
        }
    }

    @Test
    fun playbackStateDefaultsAndServiceNullContextSafety() {
        val st = PlaybackState()
        assertFalse(st.isPreparing)
        assertFalse(st.usingCompatibilityDecode)
        UaoPlaybackService.syncPlayback(
            context = null,
            title = "Safe",
            isPlaying = false,
            isPaused = false,
            positionMs = 0L,
            durationMs = 0L,
            isLiveEngine = false
        )
    }

    @Test
    fun smartContextAdvisorPrioritizesPlaybackErrorAndActiveJob() {
        val errSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = ModuleType.MASTER,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(),
            playback = PlaybackState(error = "Format error"),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.ERROR, errSnap.tone)
        assertEquals(SmartContextActionId.RETRY_PLAYBACK, errSnap.actions.first().id)

        val jobSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = ModuleType.CLEANING,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(),
            playback = PlaybackState(),
            activeJob = ActiveJobState(running = true, moduleTitle = "Cleaning", stage = "De-clip", progress = 0.45f),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.INFO, jobSnap.tone)
        assertEquals(SmartContextActionId.CANCEL_JOB, jobSnap.actions.first().id)
    }

    @Test
    fun smartContextAdvisorDiagnosesClippingHighPeakLowLufsAndNominal() {
        val clipSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = ModuleType.ANALYZE,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(clipping = 42L),
            playback = PlaybackState(usingCompatibilityDecode = true),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.MONOCHROME_OLED,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.WARNING, clipSnap.tone)
        assertEquals(SmartContextActionId.AUTO_CLEAN, clipSnap.actions.first().id)
        assertTrue(clipSnap.details.any { it.contains("compatibilité", ignoreCase = true) })

        val peakSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = null,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(truePeak = -0.2),
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.WARNING, peakSnap.tone)
        assertEquals(SmartContextActionId.AUTO_MASTER, peakSnap.actions.first().id)

        val quietSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = null,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(lufs = -24.5),
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.INFO, quietSnap.tone)
        assertEquals(SmartContextActionId.AUTO_MASTER, quietSnap.actions.first().id)

        val okSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = null,
            activeTrack = sampleTrack(),
            analysis = sampleAnalysis(lufs = -14.0, truePeak = -1.2, clipping = 0L),
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.NOMINAL, okSnap.tone)
        assertEquals(SmartContextActionId.EXPORT, okSnap.actions.first().id)
    }

    @Test
    fun smartContextAdvisorPromptsAnalysisWhenMissingOrAutopilotWhenNoTrack() {
        val noTrackSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = null,
            activeTrack = null,
            analysis = null,
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO
        )
        assertEquals(SmartTone.INFO, noTrackSnap.tone)
        assertEquals(SmartContextActionId.AUTOPILOT_DIN, noTrackSnap.actions.first().id)

        val noAnalysisSnap = SmartContextAdvisor.buildSnapshot(
            activeModule = null,
            activeTrack = sampleTrack(),
            analysis = null,
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertEquals(SmartTone.WARNING, noAnalysisSnap.tone)
        assertEquals(SmartContextActionId.ANALYZE, noAnalysisSnap.actions.first().id)
    }
}
