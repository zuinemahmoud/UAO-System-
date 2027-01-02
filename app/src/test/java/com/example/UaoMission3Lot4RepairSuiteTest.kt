package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioRepairSuite
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.ArtifactType
import com.example.core.dsp.PhaseStereoParams
import com.example.core.dsp.RepairPreset
import com.example.core.dsp.TransientShaperParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * MISSION 3 — LOT 4 Verification Suite:
 * 1. Upgraded spectralDeNoiseWav (75% sqrt-Hann WOLA, stereo-linked, exact frame count, SNR gain)
 * 2. Upgraded loadSpectrogramTile (log-frequency rows + stereo peak-max catches out-of-phase tones)
 * 3. Upgraded detectArtifacts (real STFT SpectralProminenceEngine resonance findings)
 * 4. AudioRepairSuite.repairDropoutsWav (short micro-gap bridged smoothly via Hermite)
 * 5. AudioRepairSuite.fixPhaseAndBassMonoWav (polarity flip + bass mono-maker sub-bass correlation -> ~1.0)
 * 6. AudioRepairSuite.shapeTransientsWav (attack boost on percussive spike)
 * 7. AudioRepairSuite.computeDeltaAndLoudnessMatch + presets + repair plan assistant
 */
class UaoMission3Lot4RepairSuiteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writeStereoWav(
        file: File,
        sampleRate: Int,
        frames: Int,
        generator: (Int) -> Pair<Double, Double>
    ) {
        WavCodec.StreamingWavWriter(file, sampleRate, 2, 24).use { writer ->
            val buf = DoubleArray(frames * 2)
            for (f in 0 until frames) {
                val (l, r) = generator(f)
                buf[f * 2] = l.coerceIn(-1.0, 1.0)
                buf[f * 2 + 1] = r.coerceIn(-1.0, 1.0)
            }
            writer.writeInterleaved(buf, frames)
        }
    }

    private fun readChannel(file: File, chIndex: Int): DoubleArray {
        val h = WavCodec.readHeader(file)
        val out = DoubleArray(h.totalFrames.toInt())
        var idx = 0
        val channels = h.channels
        WavCodec.streamFrames(file, chunkFrames = 4096) { _, buf, frames, _ ->
            val c = chIndex.coerceIn(0, channels - 1)
            for (f in 0 until frames) {
                if (idx < out.size) out[idx++] = buf[f * channels + c]
            }
            true
        }
        return out
    }

    private fun rmsDb(samples: DoubleArray, start: Int, end: Int): Double {
        val s = start.coerceIn(0, samples.size)
        val e = end.coerceIn(s + 1, samples.size)
        var sq = 0.0
        for (i in s until e) sq += samples[i] * samples[i]
        return 20.0 * log10(max(sqrt(sq / (e - s)), 1e-12))
    }

    @Test
    fun `spectralDeNoise WOLA 75 percent preserves exact frame count, links stereo, and reduces noise`() {
        val sr = 48000
        val frames = 50000 // non-multiple of hop/chunk to test exact tail flush
        val rng = Random(123L)
        val src = File(tempFolder.root, "dn_src.wav")
        val dst = File(tempFolder.root, "dn_dst.wav")

        writeStereoWav(src, sr, frames) { f ->
            val nL = (rng.nextDouble() * 2.0 - 1.0) * 0.06
            val nR = (rng.nextDouble() * 2.0 - 1.0) * 0.06
            val tone = if (f >= 18000) 0.35 * sin(2.0 * PI * 440.0 * f / sr) else 0.0
            (tone + nL) to (tone + nR)
        }

        val stats = AudioRestorationEngine.spectralDeNoiseWav(
            src, dst, strength = 0.85, overSubtraction = 2.0, spectralFloor = 0.06,
            noiseStartMs = 0L, noiseEndMs = 300L
        )
        val hOut = WavCodec.readHeader(dst)
        val noiseBefore = rmsDb(readChannel(src, 0), 2000, 14000)
        val noiseAfter = rmsDb(readChannel(dst, 0), 2000, 14000)
        val toneBefore = rmsDb(readChannel(src, 0), 25000, 45000)
        val toneAfter = rmsDb(readChannel(dst, 0), 25000, 45000)

        println(
            "LOT4_T1 deNoise: frames=${hOut.totalFrames}/$frames noise=${"%.2f".format(noiseBefore)}->${"%.2f".format(noiseAfter)}dB " +
                "tone=${"%.2f".format(toneBefore)}->${"%.2f".format(toneAfter)}dB snrGain=${"%.2f".format(stats.snrEstimateGainDb)}dB"
        )

        assertEquals("Exact frame count must be preserved", frames.toLong(), hOut.totalFrames)
        assertTrue("Noise segment must drop > 8 dB (was ${noiseAfter - noiseBefore})", noiseAfter < noiseBefore - 8.0)
        assertTrue("Musical 440 Hz segment must stay intact (delta=${toneAfter - toneBefore})", abs(toneAfter - toneBefore) < 2.0)
    }

    @Test
    fun `loadSpectrogramTile uses log frequency rows and detects out-of-phase stereo resonance`() {
        val sr = 48000
        val src = File(tempFolder.root, "spec_oop.wav")
        // Out-of-phase 400 Hz tone (+1 / -1) -> would vanish in mono downmix, must appear strong in stereo peak-max!
        writeStereoWav(src, sr, sr) { f ->
            val v = 0.5 * sin(2.0 * PI * 400.0 * f / sr)
            v to -v
        }
        val tile = AudioRestorationEngine.loadSpectrogramTile(src, 100L, 900L, maxCols = 32, freqRows = 48)
        // Find max row at middle column
        val col = 16
        var bestRow = 0
        var bestVal = -1f
        for (r in 0 until tile.rows) {
            val v = tile.magnitudes[col * tile.rows + r]
            if (v > bestVal) { bestVal = v; bestRow = r }
        }
        val expectedRow = (48.0 * log10(400.0 / 20.0) / log10(24000.0 / 20.0)).toInt()
        println("LOT4_T2 specTile: bestRow=$bestRow expectedLogRow~$expectedRow bestVal=${"%.3f".format(bestVal)}")

        assertTrue("Out-of-phase 400 Hz must be clearly visible on spectrogram (val=$bestVal)", bestVal > 0.65f)
        assertTrue("Peak row must match logarithmic frequency scale (got $bestRow vs ~$expectedRow)", abs(bestRow - expectedRow) <= 3)
    }

    @Test
    fun `repairDropouts bridges short micro-gap cleanly without altering normal audio`() {
        val sr = 48000
        val src = File(tempFolder.root, "drop_in.wav")
        val dst = File(tempFolder.root, "drop_out.wav")
        val gapStart = 12000
        val gapEnd = 12080 // 80 samples ≈ 1.67 ms dropout

        writeStereoWav(src, sr, sr) { f ->
            val v = if (f in gapStart until gapEnd) 0.0 else 0.35 * sin(2.0 * PI * 220.0 * f / sr)
            v to v
        }
        val stats = AudioRepairSuite.repairDropoutsWav(src, dst, maxGapMs = 5.0)
        val outL = readChannel(dst, 0)
        val gapRms = rmsDb(outL, gapStart, gapEnd)

        println("LOT4_T3 dropout: detected=${stats.dropoutsDetected} repaired=${stats.samplesRepaired} gapRms=${"%.2f".format(gapRms)}dB")

        assertEquals("Should detect exactly 1 dropout", 1, stats.dropoutsDetected)
        assertEquals("Should repair all 80 gap samples", 80, stats.samplesRepaired)
        assertTrue("Repaired micro-gap must be non-silent (was $gapRms dB)", gapRms > -24.0)
    }

    @Test
    fun `fixPhaseAndBassMono flips inverted polarity and mono-izes wide sub-bass`() {
        val sr = 48000
        val wideIn = File(tempFolder.root, "phase_wide_in.wav")
        val wideOut = File(tempFolder.root, "phase_wide_out.wav")
        val invIn = File(tempFolder.root, "phase_inv_in.wav")
        val invOut = File(tempFolder.root, "phase_inv_out.wav")

        // Realistic wide sub-bass (mono 70 Hz mid + wide 70 Hz side) + stereo highs
        writeStereoWav(wideIn, sr, sr) { f ->
            val midSub = 0.30 * sin(2.0 * PI * 70.0 * f / sr)
            val sideSub = 0.25 * cos(2.0 * PI * 70.0 * f / sr)
            val hiL = 0.15 * sin(2.0 * PI * 2000.0 * f / sr)
            val hiR = 0.15 * sin(2.0 * PI * 2300.0 * f / sr)
            (midSub + sideSub + hiL) to (midSub - sideSub + hiR)
        }
        val wideStats = AudioRepairSuite.fixPhaseAndBassMonoWav(
            wideIn, wideOut,
            PhaseStereoParams(invertRight = false, bassMonoEnabled = true, bassMonoCutoffHz = 130.0, stereoWidth = 1.0)
        )

        // Pure polarity-inverted signal -> invertRight flips correlation -1.0 -> +1.0
        writeStereoWav(invIn, sr, sr) { f ->
            val v = 0.40 * sin(2.0 * PI * 70.0 * f / sr)
            v to -v
        }
        val invStats = AudioRepairSuite.fixPhaseAndBassMonoWav(
            invIn, invOut,
            PhaseStereoParams(invertRight = true, bassMonoEnabled = false)
        )

        println(
            "LOT4_T4 phase: wideLowCorr=${"%.3f".format(wideStats.lowBandCorrelationBefore)}->${"%.3f".format(wideStats.lowBandCorrelationAfter)} " +
                "lowSideRed=${"%.2f".format(wideStats.lowBandSideReductionDb)}dB " +
                "invCorr=${"%.3f".format(invStats.correlationBefore)}->${"%.3f".format(invStats.correlationAfter)}"
        )

        assertTrue("Wide sub-bass side energy must drop > 12 dB (was ${wideStats.lowBandSideReductionDb} dB)", wideStats.lowBandSideReductionDb < -12.0)
        assertTrue("Wide sub-bass after bass mono-maker must be strongly mono (${wideStats.lowBandCorrelationAfter})", wideStats.lowBandCorrelationAfter > 0.85)
        assertTrue("Polarity flip must restore correlation from -1.0 to +1.0 (was ${invStats.correlationAfter})", invStats.correlationAfter > 0.99)
    }

    @Test
    fun `shapeTransients boosts attack on sharp burst and delta-match reports exact alignment`() {
        val sr = 48000
        val src = File(tempFolder.root, "trans_in.wav")
        val dst = File(tempFolder.root, "trans_out.wav")
        val delta = File(tempFolder.root, "trans_delta.wav")

        writeStereoWav(src, sr, sr) { f ->
            val v = if (f in 12000 until 13200) 0.35 * sin(2.0 * PI * 600.0 * f / sr) else 0.05 * sin(2.0 * PI * 220.0 * f / sr)
            v to v
        }
        val tStats = AudioRepairSuite.shapeTransientsWav(src, dst, TransientShaperParams(attackDb = 6.0, sustainDb = 0.0))
        val burstBefore = rmsDb(readChannel(src, 0), 12000, 12480) // first 10 ms attack
        val burstAfter = rmsDb(readChannel(dst, 0), 12000, 12480)
        val match = AudioRepairSuite.computeDeltaAndLoudnessMatch(src, dst, delta)

        println(
            "LOT4_T5 trans+delta: atkBefore=${"%.2f".format(burstBefore)}dB atkAfter=${"%.2f".format(burstAfter)}dB " +
                "peakAtkGain=${"%.2f".format(tStats.peakAttackGainDb)}dB matchGain=${"%.2f".format(match.matchGainDbForWet)}dB deltaRms=${"%.2f".format(match.deltaRmsDbfs)}dB"
        )

        assertTrue("Attack boost must raise first 10 ms of transient ($burstBefore -> $burstAfter)", burstAfter > burstBefore + 1.5)
        assertEquals("Delta file length must match aligned frame count", sr.toLong(), match.frameCountAligned)
        assertTrue("Delta RMS must reflect real modification (was ${match.deltaRmsDbfs} dB)", match.deltaRmsDbfs > -40.0)
    }

    @Test
    fun `detectArtifacts uses real SpectralProminenceEngine and repair plan covers all presets`() {
        val sr = 48000
        val rng = Random(42L)
        val src = File(tempFolder.root, "art_prom.wav")
        writeStereoWav(src, sr, sr * 2) { f ->
            val n = (rng.nextDouble() * 2.0 - 1.0) * 0.03
            val ring = 0.22 * sin(2.0 * PI * 3000.0 * f / sr)
            (n + ring) to (n + ring)
        }
        val analysis = AudioAnalyzer.analyzeWav(src)
        val findings = AudioRestorationEngine.detectArtifacts(src, analysis)
        val plan = AudioRepairSuite.buildRepairPlan(findings, stereoCorrelation = 0.1)

        println("LOT4_T6 artifacts+plan: findings=${findings.map { "${it.type}@${it.freqLowHz}-${it.freqHighHz}Hz" }} planSteps=${plan.map { it.id }}")

        assertTrue("Real STFT prominence must detect 3 kHz resonance", findings.any {
            it.type == ArtifactType.METALLIC_RINGING && 3000 in it.freqLowHz..it.freqHighHz
        })
        assertTrue("Plan must include prominence and phase_mono recommendations", plan.any { it.id == "prominence" } && plan.any { it.id == "phase_mono" })
        assertEquals("All 5 curated repair presets must be available", 5, RepairPreset.entries.size)
        RepairPreset.entries.forEach { preset ->
            val cfg = AudioRepairSuite.presetConfig(preset)
            assertEquals(preset, cfg.preset)
        }
    }
}
