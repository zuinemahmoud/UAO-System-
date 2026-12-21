package com.example

import com.example.core.ai.BasicPitchEngine
import com.example.core.ai.SmartAutoEngine
import com.example.core.ai.SmartAutoPriority
import com.example.core.audio.WavCodec
import com.example.core.live.LiveDspChain
import com.example.core.live.LiveDspParams
import com.example.core.live.LiveFftAnalyzer
import com.example.core.live.LivePreset
import com.example.core.live.LivePresetLoadResult
import com.example.core.live.LivePresetManager
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.projects.ProjectLoadResult
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import com.example.ui.screens.computeSafeSampleSize
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * UAO V4.3 verification suite — Unified Playback, Audio Quality & Production Stability.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV43StabilityTest {

    private fun writeSineWav(file: File, sr: Int, ch: Int, sec: Double, freq: Double, amp: Double = 0.5) {
        val frames = (sr * sec).toLong()
        val buf = DoubleArray(1024 * ch)
        WavCodec.StreamingWavWriter(file, sr, ch, 16).use { w ->
            var off = 0L
            while (off < frames) {
                val take = minOf(1024L, frames - off).toInt()
                for (f in 0 until take) {
                    val v = amp * sin(2.0 * PI * freq * ((off + f).toDouble() / sr))
                    for (c in 0 until ch) buf[f * ch + c] = v
                }
                w.writeInterleaved(buf, take)
                off += take
            }
        }
    }

    private fun rms(samples: FloatArray, start: Int = 0, end: Int = samples.size): Double {
        var sumSq = 0.0
        var n = 0
        for (i in start until end) {
            sumSq += samples[i].toDouble() * samples[i].toDouble()
            n++
        }
        return sqrt(sumSq / n.coerceAtLeast(1))
    }

    // ────────────────────────── P0: .corrupt.bak Deduplication ──────────────────────────

    @Test
    fun projectStoreDeduplicatesCorruptBackupAcrossRepeatedCalls() {
        val dir = createTempDirectory("uao_v43_proj_dedup").toFile()
        try {
            val file = File(dir, "uao_projects.json")
            file.writeText("{corrupt_json_payload")

            repeat(3) {
                assertTrue(ProjectStore.loadAllDetailed(dir) is ProjectLoadResult.Corrupted)
            }
            repeat(2) {
                assertThrows(IllegalStateException::class.java) {
                    ProjectStore.saveAll(dir, listOf(UaoProject(title = "Blocked")))
                }
            }

            val backups = dir.listFiles { f -> f.name.contains(".corrupt.bak") }?.toList().orEmpty()
            assertEquals("Identical corrupt payload must create exactly 1 .corrupt.bak, got ${backups.map { it.name }}", 1, backups.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun livePresetManagerDetectsCorruptionDeduplicatesBackupAndBlocksBlindOverwrite() {
        val dir = createTempDirectory("uao_v43_preset_corrupt").toFile()
        try {
            val file = File(dir, "uao_live_presets.json")
            file.writeText("[broken_presets_json")

            val res1 = LivePresetManager.loadAllDetailed(dir)
            val res2 = LivePresetManager.loadAllDetailed(dir)
            assertTrue(res1 is LivePresetLoadResult.Corrupted)
            assertTrue(res2 is LivePresetLoadResult.Corrupted)

            val backups = dir.listFiles { f -> f.name.contains(".corrupt.bak") }?.toList().orEmpty()
            assertEquals("Expected exactly 1 deduplicated backup, got ${backups.map { it.name }}", 1, backups.size)
            assertEquals("[broken_presets_json", backups.first().readText())

            // Blind overwrite must fail
            assertThrows(IllegalStateException::class.java) {
                LivePresetManager.saveCustom(dir, LivePresetManager.BUILT_IN_PRESETS + LivePreset(name = "Blocked"))
            }

            // Explicit opt-in recovery succeeds
            val recovered = LivePreset(name = "Recovered Preset", params = LiveDspParams(lowEqDb = 2.5f))
            LivePresetManager.saveCustom(dir, LivePresetManager.BUILT_IN_PRESETS + recovered, allowOverwriteCorrupt = true)
            val after = LivePresetManager.loadAllDetailed(dir)
            assertTrue(after is LivePresetLoadResult.Loaded)
            assertTrue((after as LivePresetLoadResult.Loaded).presets.any { it.name == "Recovered Preset" })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P0: BasicPitch 4th-Order Butterworth Anti-Aliasing ──────────────────────────

    @Test
    fun basicPitchDecodePreservesPassbandAndRejectsStopband() {
        val dir = createTempDirectory("uao_v43_bp_aa").toFile()
        try {
            fun measureDecodedRms(freqHz: Double): Double {
                val wav = File(dir, "sine_${freqHz.toInt()}.wav")
                writeSineWav(wav, sr = 48000, ch = 1, sec = 0.25, freq = freqHz, amp = 0.6)
                val decoded = BasicPitchEngine.decodeWavToMono22k(wav)
                assertTrue("Decoded samples for $freqHz Hz must be finite", decoded.all { it.isFinite() })
                // Skip initial filter transient (~20 ms)
                val skip = (22050 * 0.02).toInt().coerceAtMost(decoded.size / 4)
                return rms(decoded, skip, decoded.size)
            }

            val r440 = measureDecodedRms(440.0)
            val r4k = measureDecodedRms(4000.0)
            val r7k = measureDecodedRms(7000.0)
            val r14k = measureDecodedRms(14000.0)
            val r18k = measureDecodedRms(18000.0)

            assertTrue("440 Hz passband must remain strong ($r440)", r440 > 0.35)
            assertTrue("4 kHz passband must remain strong ($r4k)", r4k > 0.32)
            assertTrue("7 kHz passband must remain strong ($r7k)", r7k > 0.28)
            assertTrue("14 kHz stopband must be strongly attenuated vs 440 Hz (14k=$r14k, 440=$r440)", r14k < r440 * 0.25)
            assertTrue("18 kHz stopband must be heavily attenuated vs 440 Hz (18k=$r18k, 440=$r440)", r18k < r440 * 0.10)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P0: Cover Studio Safe Downsampling ──────────────────────────

    @Test
    fun coverStudioComputeSafeSampleSizePreventsOversizedDecodes() {
        assertEquals(1, computeSafeSampleSize(1000, 1000, maxDimensionPx = 1600))
        assertEquals(1, computeSafeSampleSize(1600, 1200, maxDimensionPx = 1600))
        assertEquals(2, computeSafeSampleSize(4000, 3000, maxDimensionPx = 1600))
        assertEquals(4, computeSafeSampleSize(8000, 6000, maxDimensionPx = 1600))
        assertEquals(1, computeSafeSampleSize(0, 0, maxDimensionPx = 1600))
    }

    // ────────────────────────── P1: LiveDspChain V4.3 ──────────────────────────

    @Test
    fun liveDspChainFlatEqMatchesReferenceAndBoostCutsWork() {
        val sr = 44100
        val frames = 8192
        val chain = LiveDspChain(sr)

        fun runSine(freqHz: Double, amp: Double, params: LiveDspParams): FloatArray {
            chain.reset()
            chain.updateParams(params)
            val buf = FloatArray(frames * 2) { i ->
                (amp * sin(2.0 * PI * freqHz * (i / 2) / sr)).toFloat()
            }
            chain.processInterleaved(buf, frames, channels = 2, publishTelemetry = false)
            return buf
        }

        val inputRms = 0.2 / sqrt(2.0)
        val flatOut = runSine(1000.0, 0.2, LiveDspParams(compRatio = 1.0f, limiterCeilingDb = 0f))
        val flatRms = rms(flatOut, flatOut.size / 2, flatOut.size)
        assertEquals("Flat RBJ EQ must preserve 1 kHz sine RMS within 1%", inputRms, flatRms, inputRms * 0.01)

        val boostOut = runSine(1200.0, 0.15, LiveDspParams(midEqDb = 6f, compRatio = 1.0f, limiterCeilingDb = 0f))
        val cutOut = runSine(1200.0, 0.15, LiveDspParams(midEqDb = -6f, compRatio = 1.0f, limiterCeilingDb = 0f))
        val boostRms = rms(boostOut, boostOut.size / 2, boostOut.size)
        val cutRms = rms(cutOut, cutOut.size / 2, cutOut.size)
        assertTrue("Mid EQ +6 dB must boost 1.2 kHz clearly above -6 dB (boost=$boostRms, cut=$cutRms)", boostRms > cutRms * 2.5)
    }

    @Test
    fun liveDspChainLimiterIsAfterOutputGainAndSupportsMonoFoldDown() {
        val sr = 44100
        val frames = 4096
        val ceilingDb = -1.5f
        val ceilingLin = 10.0.pow(ceilingDb / 20.0).toFloat()

        val chain = LiveDspChain(sr)
        chain.updateParams(
            LiveDspParams(
                inputGainDb = 0f,
                outputGainDb = 6f,
                compRatio = 1.0f,
                limiterCeilingDb = ceilingDb,
                monoFoldDown = true
            )
        )
        // Opposite-ish L/R content to verify mono fold-down produces identical L == R
        val buf = FloatArray(frames * 2) { i ->
            val f = i / 2
            val isRight = (i % 2) == 1
            (if (isRight) 0.25 * sin(2.0 * PI * 660.0 * f / sr) else 0.9 * sin(2.0 * PI * 440.0 * f / sr)).toFloat()
        }
        chain.processInterleaved(buf, frames, channels = 2, publishTelemetry = true)

        assertTrue("Output must stay strictly finite", buf.all { it.isFinite() })
        val tailStart = frames * 2 / 2
        var maxTailPeak = 0f
        for (i in tailStart until buf.size step 2) {
            val l = buf[i]
            val r = buf[i + 1]
            assertEquals("monoFoldDown must make L == R", l, r, 1e-5f)
            maxTailPeak = maxOf(maxTailPeak, abs(l), abs(r))
        }
        assertTrue(
            "Limiter AFTER +6 dB output gain must hold ceiling (peak=$maxTailPeak, ceiling=$ceilingLin)",
            maxTailPeak <= ceilingLin + 0.02f
        )
    }

    @Test
    fun liveDspChainDoubleBuffersTelemetryWithoutAllocatingAndFeedsFftRing() {
        val chain = LiveDspChain(44100)
        chain.updateParams(LiveDspParams(liveEnabled = true))
        val buf = FloatArray(1024 * 2) { i ->
            (0.4 * sin(2.0 * PI * 1000.0 * (i / 2) / 44100.0)).toFloat()
        }

        chain.processInterleaved(buf, 1024, channels = 2, publishTelemetry = true)
        val t1 = chain.latestTelemetry
        val seq1 = t1.sequence
        assertTrue(t1.sampleCount > 0)

        chain.processInterleaved(buf, 1024, channels = 2, publishTelemetry = true)
        val t2 = chain.latestTelemetry
        val seq2 = t2.sequence

        chain.processInterleaved(buf, 1024, channels = 2, publishTelemetry = true)
        val t3 = chain.latestTelemetry
        val seq3 = t3.sequence

        assertNotSame("Double-buffer must alternate slots", t1, t2)
        assertSame("Third telemetry publish must reuse slot 0 (zero heap alloc)", t1, t3)
        assertTrue("Sequence must increase monotonically ($seq1 -> $seq2 -> $seq3)", seq1 < seq2 && seq2 < seq3)

        val fftWin = FloatArray(1024)
        val copied = chain.copyRecentFftWindowInto(fftWin)
        assertEquals(1024, copied)
        assertTrue("FFT ring window must contain signal energy", rms(fftWin) > 0.2)

        chain.reset()
        val afterReset = FloatArray(1024)
        chain.copyRecentFftWindowInto(afterReset)
        assertEquals(0.0, rms(afterReset), 1e-6)
    }

    // ────────────────────────── P1: LiveFftAnalyzer ──────────────────────────

    @Test
    fun liveFftAnalyzerDetects1kHzPeakAndDecaysPeakHoldOnSilence() {
        val sr = 44100
        val analyzer = LiveFftAnalyzer(fftSize = 1024, bandCount = 24)
        val sine = FloatArray(1024) { i -> (0.7 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat() }

        repeat(4) { analyzer.analyze(sine, sr, smoothing = 0.4f) }

        val peakBand = analyzer.bandsNormalized.indices.maxByOrNull { analyzer.bandsNormalized[it] } ?: -1
        assertTrue("1 kHz sine should peak in middle-low log band (got $peakBand)", peakBand in 10..15)
        val peakVal = analyzer.peakHoldNormalized[peakBand]
        assertTrue("Peak band magnitude should be strong (got $peakVal)", peakVal > 0.7f)

        val silence = FloatArray(1024)
        analyzer.analyze(silence, sr, smoothing = 0.5f, peakDecay = 0.05f)
        val decayedVal = analyzer.peakHoldNormalized[peakBand]
        assertTrue("Peak hold must decay monotonically on silence ($decayedVal < $peakVal)", decayedVal < peakVal)
    }

    // ────────────────────────── P2: SmartAutoEngine Conflict Resolution ──────────────────────────

    @Test
    fun smartAutoEnginePrioritizesClippingAndNeverRecommendsWarmPresetWhenClipping() {
        val conflictAnalysis = AnalysisResult(
            fileName = "hot_quiet.wav",
            filePath = "/tmp/hot_quiet.wav",
            format = "WAV",
            codec = "PCM_S16LE",
            containerDetails = "PCM 16-bit",
            durationMs = 12_000L,
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            bitrateKbps = 1411,
            sizeBytes = 2_000_000L,
            samplePeakDbfs = 0.0,
            truePeakDbtp = 0.5,
            rmsDbfs = -25.0,
            lufsIntegrated = -23.0,
            lufsShortTermMax = -19.0,
            loudnessRangeLu = 12.0,
            crestFactorDb = 23.0,
            dcOffsetDb = -80.0,
            dcOffsetLinear = 0.0001,
            stereoCorrelation = 0.65,
            clippingSamples = 42L,
            clippingEvents = 5,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = listOf(-28.0, -24.0, -20.0, -18.0, -17.0, -17.0, -18.0, -20.0, -24.0, -28.0),
            waveformPeaks = emptyList(),
            sha256 = "def456",
            issues = emptyList()
        )
        val track = AudioTrackItem(
            id = 2L,
            displayName = "Hot Quiet Track",
            filePath = "/tmp/hot_quiet.wav",
            format = "WAV",
            codec = "PCM_S16LE",
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            durationMs = 12_000L,
            sizeBytes = 2_000_000L,
            sha256 = "def456"
        )

        val rec = SmartAutoEngine.analyzeAndRecommend(conflictAnalysis, track)
        assertEquals("Must pick safe flat preset when clipping occurs", "builtin_flat", rec.suggestedPresetId)
        assertNotEquals("Must NEVER suggest saturation-heavy warm preset when clipping", "builtin_warm_master", rec.suggestedPresetId)
        assertEquals("CRITICAL clipping action must rank first", SmartAutoPriority.CRITICAL, rec.rankedActions.first().priority)
        assertEquals("Music / Program", rec.signalProfile)

        // Compare confidence against non-conflicting clean track (same duration/spectrum/channels)
        val cleanAnalysis = conflictAnalysis.copy(truePeakDbtp = -1.2, clippingSamples = 0L, clippingEvents = 0, lufsIntegrated = -14.2)
        val cleanRec = SmartAutoEngine.analyzeAndRecommend(cleanAnalysis, track)
        assertTrue(
            "Conflicting peaks + low loudness should lower confidence (${rec.confidencePercent} < ${cleanRec.confidencePercent})",
            rec.confidencePercent < cleanRec.confidencePercent
        )

        // Mono speech-like track should detect Voice / Broadcast
        val voiceAnalysis = cleanAnalysis.copy(channels = 1, lufsIntegrated = -22.5, loudnessRangeLu = 5.5, crestFactorDb = 13.0)
        val voiceRec = SmartAutoEngine.analyzeAndRecommend(voiceAnalysis, track)
        assertEquals("Voice / Broadcast", voiceRec.signalProfile)
        assertEquals("builtin_podcast", voiceRec.suggestedPresetId)
    }
}
