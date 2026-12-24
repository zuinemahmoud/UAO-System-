package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.dsp.*
import com.example.core.mastering.V10ChainNode
import com.example.core.mastering.V10ModularDspChain
import com.example.core.mastering.V10ProcessingCatalog
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Random
import kotlin.math.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV11RestorationAndStudioTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        workDir = File(context.cacheDir, "v11_restore_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun calibratedFftThdAndSnrHelpersAreMetrologyAccurate() {
        val sr = 44100
        val n = 1024
        val bin = 23 // ~990.53 Hz exact bin center
        val freq = bin.toDouble() * sr / n
        val amp = 0.5
        val frame = DoubleArray(n) { i -> amp * sin(2.0 * PI * freq * i / sr) }

        val mag = FftProcessor.calibratedMagnitudeSpectrum(frame)
        assertEquals("Calibrated Hann FFT peak must match sine amplitude", amp, mag[bin], 0.015)

        val thd = FftProcessor.computeThdPercent(frame, sr, freq)
        assertTrue("Pure sine THD must be near 0%, got $thd%", thd < 0.15)

        val snr = FftProcessor.computeSnrDb(0.5, 0.05)
        assertEquals(20.0, snr, 0.05)
    }

    @Test
    fun trueDeClipReconstructsClippedSineReducesThdAndPreservesSourceSha() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "clipped_sine.wav")
        val dst = File(workDir, "declipped_sine.wav")
        val freq = 220.0

        writeMonoAsStereoWav(src, sr, frames) { i ->
            (1.55 * sin(2.0 * PI * freq * i / sr)).coerceIn(-1.0, 1.0)
        }
        val origSha = PathSecurity.sha256(src)

        val stats = AudioRestorationEngine.trueDeClipWav(src, dst, clipThreshold = 0.99, strength = 0.90)
        assertTrue(dst.exists() && dst.length() > 1000L)
        assertEquals("Original source SHA-256 must stay unchanged", origSha, PathSecurity.sha256(src))
        assertTrue("Must detect clipped runs", stats.clippedRunsDetected > 0)
        assertTrue("Must reconstruct clipped samples via Hermite spline", stats.clippedSamplesReconstructed > 0)
        assertTrue("Headroom scaling must pull peak safely below -1.0 dBFS, got ${stats.peakAfterDbfs}", stats.peakAfterDbfs < -1.0)
        assertTrue(
            "True De-Clip must lower THD (${stats.thdBeforePercent}% -> ${stats.thdAfterPercent}%)",
            stats.thdAfterPercent < stats.thdBeforePercent
        )
    }

    @Test
    fun spectralDeNoiseReducesNoiseFloorAndReportsPositiveSnrGain() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "noisy_tone.wav")
        val dst = File(workDir, "denoised_tone.wav")
        val rng = Random(42L)

        // First 0.6s pure white noise, next 1.4s 440 Hz tone + noise
        writeMonoAsStereoWav(src, sr, frames) { i ->
            val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.08
            val tone = if (i > (sr * 0.6).toInt()) 0.35 * sin(2.0 * PI * 440.0 * i / sr) else 0.0
            (tone + noise).coerceIn(-0.98, 0.98)
        }
        val origNoiseRms = computeRangeRms(src, 1024, sr / 2)

        val stats = AudioRestorationEngine.spectralDeNoiseWav(src, dst, strength = 0.75, overSubtraction = 1.8, spectralFloor = 0.06)
        assertTrue(dst.exists() && dst.length() > 1000L)
        assertTrue("STFT frames must be processed", stats.framesProcessed > 10)
        assertTrue("Estimated SNR gain should be positive", stats.snrEstimateGainDb > 0.5)

        val outNoiseRms = computeRangeRms(dst, 1024, sr / 2)
        assertTrue("Quiet noise segment RMS must drop ($origNoiseRms -> $outNoiseRms)", outNoiseRms < origNoiseRms * 0.65)
    }

    @Test
    fun deClickRepairsImpulsesAndProtectsSustainedPercussiveTransient() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "clicks_and_transient.wav")
        val dst = File(workDir, "declicked.wav")
        val clickPositions = setOf(10000, 20000, 4096, 4095) // includes chunk edge!
        val burstStart = 30000
        val burstEnd = 30500

        writeMonoAsStereoWav(src, sr, frames) { i ->
            val base = 0.08 * sin(2.0 * PI * 330.0 * i / sr)
            when {
                i in clickPositions -> if (i % 2 == 0) 0.94 else -0.94
                i in burstStart until burstEnd -> 0.55 * sin(2.0 * PI * 180.0 * (i - burstStart) / sr)
                else -> base
            }
        }
        val burstRmsBefore = computeRangeRms(src, burstStart, burstEnd)

        val stats = AudioRestorationEngine.deClickAndDeCrackleWav(src, dst, clickSensitivity = 0.80, crackleSensitivity = 0.3, protectTransients = true)
        assertTrue("Must repair isolated impulse clicks (incl. chunk boundary), repaired=${stats.clicksRepaired}", stats.clicksRepaired >= 2)

        val burstRmsAfter = computeRangeRms(dst, burstStart, burstEnd)
        assertTrue("Sustained percussive transient must be preserved ($burstRmsBefore -> $burstRmsAfter)", burstRmsAfter > burstRmsBefore * 0.85)
    }

    @Test
    fun deHumAttenuates50HzAnd100HzWhilePreserving440HzProgram() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "hum50_mix.wav")
        val dst = File(workDir, "dehummed.wav")

        writeMonoAsStereoWav(src, sr, frames) { i ->
            0.30 * sin(2.0 * PI * 440.0 * i / sr) +
                0.22 * sin(2.0 * PI * 50.0 * i / sr) +
                0.14 * sin(2.0 * PI * 100.0 * i / sr)
        }

        val stats = AudioRestorationEngine.deHumAndDeHissWav(src, dst, baseHumHz = 50.0, deHumEnabled = true, harmonics = 5, deHissEnabled = false)
        assertEquals(50.0, stats.baseHumHz, 0.1)
        assertEquals(5, stats.harmonicsNotched)

        val before50 = goertzelMag(src, 50.0, sr / 2, sr)
        val after50 = goertzelMag(dst, 50.0, sr / 2, sr)
        val before440 = goertzelMag(src, 440.0, sr / 2, sr)
        val after440 = goertzelMag(dst, 440.0, sr / 2, sr)

        assertTrue("50 Hz hum must be strongly attenuated ($before50 -> $after50)", after50 < before50 * 0.25)
        assertTrue("440 Hz musical tone must stay preserved ($before440 -> $after440)", after440 > before440 * 0.85)
    }

    @Test
    fun vocalRestoreAndArtifactDetectionWorkEndToEnd() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "vocal_diag.wav")
        val dst = File(workDir, "vocal_out.wav")
        writeMonoAsStereoWav(src, sr, frames) { i ->
            val raw = 0.02 + (if (i == 12000) 0.90 else 0.35 * sin(2.0 * PI * 50.0 * i / sr) + 0.35 * sin(2.0 * PI * 1000.0 * i / sr))
            raw.coerceIn(-1.0, 1.0)
        }
        val origSha = PathSecurity.sha256(src)
        val analysis = AudioAnalyzer.analyzeWav(src)
        val found = AudioRestorationEngine.detectArtifacts(src, analysis)
        assertTrue("DC rumble should be flagged", found.any { it.type == ArtifactType.SUB_RUMBLE })
        assertTrue("Impulse click should be flagged", found.any { it.type == ArtifactType.IMPULSE_CLICK })

        AudioRestorationEngine.vocalRestoreWav(src, dst, VocalRestoreParams(vocalDeNoiseEnabled = false, deBreathEnabled = true), workDir)
        assertTrue(dst.exists() && dst.length() > 1000L)
        assertEquals(origSha, PathSecurity.sha256(src))
    }

    @Test
    fun spectralTileIsBoundedAndSpectralRepairAttenuatesTargetBand() {
        val sr = 44100
        val frames = sr * 2
        val src = File(workDir, "tone_2k.wav")
        val dst = File(workDir, "tone_2k_repaired.wav")
        writeMonoAsStereoWav(src, sr, frames) { i ->
            0.35 * sin(2.0 * PI * 2000.0 * i / sr) + 0.25 * sin(2.0 * PI * 440.0 * i / sr)
        }

        val tile = AudioRestorationEngine.loadSpectrogramTile(src, 0L, 1500L, maxCols = 64, freqRows = 32)
        assertEquals(64, tile.cols)
        assertEquals(32, tile.rows)
        assertEquals(64 * 32, tile.magnitudes.size)

        val binsMod = AudioRestorationEngine.applySpectralRepairRegions(
            src,
            dst,
            listOf(
                SpectralRepairRegion(
                    startMs = 400L,
                    endMs = 1500L,
                    freqLowHz = 1750.0,
                    freqHighHz = 2250.0,
                    action = SpectralRepairAction.ATTENUATE,
                    attenuationDb = 24.0
                )
            )
        )
        assertTrue("Must modify spectral bins", binsMod > 0)
        val before2k = goertzelMag(src, 2000.0, (sr * 0.8).toInt(), sr)
        val after2k = goertzelMag(dst, 2000.0, (sr * 0.8).toInt(), sr)
        assertTrue("2 kHz inside repair box must be attenuated ($before2k -> $after2k)", after2k < before2k * 0.35)
    }

    @Test
    fun referenceMatchCapsDeltasToConservative3_5Db() {
        val sr = 44100
        val srcA = File(workDir, "ref_a.wav")
        val srcB = File(workDir, "ref_b.wav")
        writeMonoAsStereoWav(srcA, sr, sr) { i -> 0.40 * sin(2.0 * PI * 100.0 * i / sr) }
        writeMonoAsStereoWav(srcB, sr, sr) { i -> 0.40 * sin(2.0 * PI * 8000.0 * i / sr) }
        val aa = AudioAnalyzer.analyzeWav(srcA)
        val ab = AudioAnalyzer.analyzeWav(srcB)
        val match = AudioRestorationEngine.computeReferenceMatch(aa, ab)
        assertTrue(match.lowDeltaDb in -3.5..3.5)
        assertTrue(match.lowMidDeltaDb in -3.5..3.5)
        assertTrue(match.presenceDeltaDb in -3.5..3.5)
        assertTrue(match.highDeltaDb in -3.5..3.5)
    }

    @Test
    fun previewAndRenderUseIdenticalDspAndLoudnessMatchWorks() {
        val sr = 44100
        val src = File(workDir, "parity_src.wav")
        writeMonoAsStereoWav(src, sr, sr * 2) { i ->
            0.35 * sin(2.0 * PI * 440.0 * i / sr) + 0.15 * sin(2.0 * PI * 1200.0 * i / sr)
        }
        val nodes = listOf(
            V10ChainNode("n1", "warmth", params = mapOf("gainDb" to 2.5)),
            V10ChainNode("n2", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 60.0))
        )
        val prevOut = File(workDir, "parity_prev.wav")
        val fullOut = File(workDir, "parity_full.wav")
        val prevSummary = V10ModularDspChain.renderRepresentativePreviewWav(src, prevOut, nodes, workDir, startMs = 0L, durationMs = 2000L)
        val fullSummary = V10ModularDspChain.renderChainWav(src, fullOut, nodes, workDir)

        assertEquals(fullSummary.appliedNodeIds, prevSummary.appliedNodeIds)
        assertEquals(fullSummary.lufsAfterEstimate, prevSummary.lufsAfterEstimate, 0.3)

        val quietOut = File(workDir, "quiet_copy.wav")
        writeMonoAsStereoWav(quietOut, sr, sr * 2) { i ->
            0.5 * (0.35 * sin(2.0 * PI * 440.0 * i / sr) + 0.15 * sin(2.0 * PI * 1200.0 * i / sr))
        }
        val (lmOk, lmDb) = V10ModularDspChain.computeLoudnessMatchGainDb(src, quietOut)
        assertTrue(lmOk)
        assertEquals(6.0, lmDb, 0.4)
    }

    @Test
    fun p0SafetyRejectsTruncatedExportsInPlaceOverwriteAndCleansCancelledTemps() {
        val sr = 44100
        val shortWav = File(workDir, "truncated_1s.wav")
        writeMonoAsStereoWav(shortWav, sr, sr) { i -> 0.3 * sin(2.0 * PI * 440.0 * i / sr) }

        val shortSha = PathSecurity.sha256(shortWav)
        val qcTrunc = AudioQualityVerifier.verifyWavOutput(shortWav, shortSha, shortWav, expectedDurationMs = 5000L)
        assertFalse("Truncated export MUST FAIL QC", qcTrunc.passed)

        val qcOk = AudioQualityVerifier.verifyWavOutput(shortWav, shortSha, shortWav, expectedDurationMs = 1000L)
        assertTrue("Matching duration WAV should PASS QC", qcOk.passed)

        // In-place overwrite must throw
        try {
            AudioRestorationEngine.trueDeClipWav(shortWav, shortWav)
            fail("Expected IllegalArgumentException for in-place overwrite")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Catalog honesty: spectral_repair, spectral_denoise, de_reverb, and distortion_reduction are IMPLEMENTED (classical non-neural DSP)
        assertEquals("IMPLEMENTED", V10ProcessingCatalog.specById("spectral_repair")?.status?.name)
        assertEquals("IMPLEMENTED", V10ProcessingCatalog.specById("de_reverb")?.status?.name)
        assertEquals("IMPLEMENTED", V10ProcessingCatalog.specById("distortion_reduction")?.status?.name)
        assertEquals("IMPLEMENTED", V10ProcessingCatalog.specById("spectral_denoise")?.status?.name)

        // Verify real classical De-Reverb & Distortion Reduction produce non-empty outputs without touching source
        val deReverbOut = File(workDir, "dereverb_out.wav")
        val drStats = AudioRestorationEngine.deReverbWav(shortWav, deReverbOut, strength = 0.55, decayMs = 350.0)
        assertTrue(deReverbOut.exists() && deReverbOut.length() > 44L)
        assertTrue(drStats.framesProcessed > 0)
        assertEquals(shortSha, PathSecurity.sha256(shortWav))

        val distOut = File(workDir, "distred_out.wav")
        val distStats = AudioRestorationEngine.reduceDistortionWav(shortWav, distOut, strength = 0.50, kneeThreshold = 0.60)
        assertTrue(distOut.exists() && distOut.length() > 44L)
        assertTrue(distStats.headroomScaleApplied in 0.5..1.0)
        assertEquals(shortSha, PathSecurity.sha256(shortWav))

        // Cancellation throws InterruptedException cleanly
        val cancelOut = File(workDir, "cancelled.wav")
        try {
            V10ModularDspChain.renderChainWav(
                shortWav,
                cancelOut,
                listOf(V10ChainNode("c1", "warmth", params = mapOf("gainDb" to 1.0))),
                workDir,
                isCancelled = { true }
            )
            fail("Expected InterruptedException when cancelled")
        } catch (_: InterruptedException) {
            assertFalse("Cancelled output must not be committed", cancelOut.exists())
        }
    }

    private fun writeMonoAsStereoWav(file: File, sr: Int, frames: Int, gen: (Int) -> Double) {
        WavCodec.StreamingWavWriter(file, sr, 2, 16).use { w ->
            val buf = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val s = gen(i).coerceIn(-1.0, 1.0)
                buf[i * 2] = s
                buf[i * 2 + 1] = s
            }
            w.writeInterleaved(buf, frames)
        }
    }

    private fun computeRangeRms(file: File, startFrame: Int, endFrame: Int): Double {
        var sumSq = 0.0
        var count = 0
        WavCodec.streamFrames(file, 2048) { _, buf, frames, offset ->
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf in startFrame until endFrame) {
                    val s = buf[f * 2]
                    sumSq += s * s
                    count++
                }
            }
            offset + frames < endFrame
        }
        return if (count > 0) sqrt(sumSq / count) else 0.0
    }

    private fun goertzelMag(file: File, targetHz: Double, startFrame: Int, sr: Int): Double {
        val n = 4096
        val samples = DoubleArray(n)
        var filled = 0
        WavCodec.streamFrames(file, 2048) { _, buf, frames, offset ->
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf >= startFrame && filled < n) {
                    samples[filled++] = buf[f * 2]
                }
            }
            filled < n
        }
        val k = (0.5 + (n * targetHz) / sr).toInt()
        val w = (2.0 * PI * k) / n
        val coeff = 2.0 * cos(w)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (i in 0 until filled) {
            val s = samples[i] + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
        return sqrt(max(0.0, power)) / (filled / 2.0).coerceAtLeast(1.0)
    }
}
