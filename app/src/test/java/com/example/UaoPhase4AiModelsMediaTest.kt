package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiPreferredMode
import com.example.core.ai.FreeQuotaAiCatalog
import com.example.core.ai.ModelCatalog
import com.example.core.ai.ScriptValidator
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.cover.CoverProjectState
import com.example.core.cover.CoverUndoStack
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.streaming.SoundCloudAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase4AiModelsMediaTest {

    private fun sampleTrack(): AudioTrackItem = AudioTrackItem(
        id = 404L,
        displayName = "Casablanca_Sunset.wav",
        filePath = "/tmp/Casablanca_Sunset.wav",
        format = "WAV",
        codec = "PCM_24",
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        durationMs = 200_000L,
        sizeBytes = 57_600_000L,
        sha256 = "phase4hash",
        artist = "MFTH Studio"
    )

    private fun sampleAnalysis(): AnalysisResult = AnalysisResult(
        fileName = "Casablanca_Sunset.wav",
        filePath = "/tmp/Casablanca_Sunset.wav",
        format = "WAV",
        codec = "PCM_24",
        containerDetails = "RIFF WAV",
        durationMs = 200_000L,
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 57_600_000L,
        samplePeakDbfs = -0.9,
        truePeakDbtp = -0.85,
        rmsDbfs = -15.2,
        lufsIntegrated = -14.1,
        lufsShortTermMax = -12.0,
        loudnessRangeLu = 7.4,
        crestFactorDb = 10.5,
        dcOffsetDb = -62.0,
        dcOffsetLinear = 0.001,
        stereoCorrelation = 0.79,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -22.0 },
        waveformPeaks = List(64) { 0.45f },
        sha256 = "phase4hash",
        issues = emptyList()
    )

    @Test
    fun hybridAiRoutingModesAndFreeCatalogRemainValidWithoutForcedSecrets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cfg = AIProviderManager.getGlobalConfig(context)
        val offline = cfg.copy(strictOfflineMode = true, preferredMode = AiPreferredMode.OFFLINE_ONLY.id)
        AIProviderManager.setGlobalConfig(context, offline)
        val reloaded = AIProviderManager.getGlobalConfig(context)
        assertTrue(reloaded.strictOfflineMode)
        assertEquals(AiPreferredMode.OFFLINE_ONLY, reloaded.resolvedPreferredMode())

        val exportedJson = AIProviderManager.exportProvidersConfigJsonWithoutSecrets(context)
        assertFalse(exportedJson.contains("AIza"))
        assertTrue(FreeQuotaAiCatalog.entries.isNotEmpty())
        assertTrue(ScriptValidator.validate(ScriptValidator.TEMPLATES.first().second).valid)
    }

    @Test
    fun modelCatalogAndCoverUndoStackAndSoundCloudComplianceBehaveDeterministically() {
        assertTrue(ModelCatalog.selectableEntries.isNotEmpty())

        val stack = CoverUndoStack()
        val initial = CoverProjectState(title = "Original", artist = "MFTH Studio")
        stack.pushState(initial)
        val modified = initial.copy(title = "Edited")
        assertTrue(stack.canUndo)
        val undone = stack.undo(modified)
        assertNotNull(undone)
        assertEquals("Original", undone.title)

        assertTrue(SoundCloudAdapter.isValidPlatformUrl("https://soundcloud.com/mfth-studio/track"))
        assertFalse(SoundCloudAdapter.isValidPlatformUrl("http://evil.example.com/bad"))

        val scSug = ContextualAutoEngine.suggestForSoundCloud(sampleTrack(), sampleAnalysis())
        val covSug = ContextualAutoEngine.suggestForCoverStyle(sampleTrack(), sampleAnalysis())
        assertTrue(scSug.title.isNotBlank())
        assertTrue(covSug.title.isNotBlank())
    }
}
