package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.models.AnalysisResult
import com.example.core.models.MasterParams
import com.example.core.models.MasteringQuickReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * LOT 2 verification suite — ITU-R BS.1770-4, EBU R128, EBU Tech 3342 LRA,
 * 4x polyphase windowed-sinc FIR True Peak, stereo L/R balance, and
 * 10 adaptive Quick Mastering References.
 */
class UaoLot2AnalysisMasteringTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    private fun writeWav(
        name: String,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int = 24,
        samples: DoubleArray
    ): File {
        val file = tempFolder.newFile(name)
        val totalFrames = samples.size / channels
        WavCodec.StreamingWavWriter(file, sampleRate, channels, bitsPerSample).use { writer ->
            val chunk = 4096
            val buf = DoubleArray(chunk * channels)
            var frame = 0
            while (frame < totalFrames) {
                val count = minOf(chunk, totalFrames - frame)
                System.arraycopy(samples, frame * channels, buf, 0, count * channels)
                writer.writeInterleaved(buf, count)
                frame += count
            }
        }
        return file
    }

    @Test
    fun bs1770_stereo1kHzMinus23DbfsPeak_measuresMinus23LufsWithin01() {
        val sr = 48000
        val ch = 2
        val seconds = 3
        val frames = sr * seconds
        val amp = dbToLin(-23.0)
        val samples = DoubleArray(frames * ch)
        for (i in 0 until frames) {
            val s = amp * sin(2.0 * PI * 1000.0 * i / sr)
            samples[i * ch] = s
            samples[i * ch + 1] = s
        }
        val wav = writeWav("sine_1k_m23.wav", sr, ch, 24, samples)
        val result = AudioAnalyzer.analyzeWav(wav)

        assertEquals(
            "1 kHz stereo in-phase sine at -23 dBFS peak must measure -23.0 LUFS ±0.1 (got ${result.lufsIntegrated})",
            -23.0,
            result.lufsIntegrated,
            0.1
        )
        assertEquals(-23.0, result.samplePeakDbfs, 0.05)
        assertEquals(0.0, result.stereoBalanceDb, 0.05)
        assertEquals(1.0, result.stereoCorrelation, 0.001)
    }

    @Test
    fun truePeak4x_fsOver4Phase45Minus6Dbfs_sampleMinus9TruePeakMinus6() {
        val sr = 48000
        val ch = 2
        val frames = sr * 2
        val amp = dbToLin(-6.0)
        val fadeFrames = (sr * 0.05).toInt()
        val samples = DoubleArray(frames * ch)
        for (i in 0 until frames) {
            val env = when {
                i < fadeFrames -> i.toDouble() / fadeFrames
                i >= frames - fadeFrames -> (frames - 1 - i).toDouble() / fadeFrames
                else -> 1.0
            }
            // fs/4 at 45° phase: sample values land at ±amp * sin(45°) = -9.01 dBFS, true analog crest is -6.00 dBTP
            val phase = (PI / 2.0) * i + (PI / 4.0)
            val s = amp * env * sin(phase)
            samples[i * ch] = s
            samples[i * ch + 1] = s
        }
        val wav = writeWav("fs4_phase45_m6.wav", sr, ch, 24, samples)
        val result = AudioAnalyzer.analyzeWav(wav)

        assertEquals(
            "fs/4 45° sine sample peak should be ≈ -9.01 dBFS (got ${result.samplePeakDbfs})",
            -9.01,
            result.samplePeakDbfs,
            0.15
        )
        assertEquals(
            "fs/4 45° sine 4× True Peak must be ≈ -6.00 dBTP (got ${result.truePeakDbtp})",
            -6.00,
            result.truePeakDbtp,
            0.15
        )
        assertTrue(
            "True Peak (${result.truePeakDbtp}) must significantly exceed Sample Peak (${result.samplePeakDbfs})",
            result.truePeakDbtp - result.samplePeakDbfs > 2.6
        )
    }

    @Test
    fun ebuTech3342_lraUsesMinus20LuRelativeGate() {
        val sr = 48000
        val ch = 2
        val totalFrames = sr * 12
        val samples = DoubleArray(totalFrames * ch)
        val ampLoud = dbToLin(-14.0)
        val ampMid = dbToLin(-24.0)
        val ampQuiet = dbToLin(-42.0)
        for (i in 0 until totalFrames) {
            val sec = i / sr
            val amp = when {
                sec < 5 -> ampLoud
                sec < 10 -> ampMid
                else -> ampQuiet
            }
            val s = amp * sin(2.0 * PI * 1000.0 * i / sr)
            samples[i * ch] = s
            samples[i * ch + 1] = s
        }
        val wav = writeWav("lra_gate_test.wav", sr, ch, 24, samples)
        val result = AudioAnalyzer.analyzeWav(wav)

        // Quiet -42 dBFS tail is well below -20 LU relative to the integrated/ST average power, so LRA ≈ 10 LU (not ~28 LU)
        assertTrue(
            "EBU Tech 3342 LRA should gate out -42 LUFS tail and stay near 10 LU (got ${result.loudnessRangeLu})",
            result.loudnessRangeLu in 8.0..12.5
        )
    }

    @Test
    fun momentaryMax400msExceedsShortTermMax3sOnBriefBurst() {
        val sr = 48000
        val ch = 2
        val totalFrames = sr * 6
        val samples = DoubleArray(totalFrames * ch)
        val quietAmp = dbToLin(-30.0)
        val burstAmp = dbToLin(-6.0)
        val burstStart = sr * 2
        val burstEnd = burstStart + (sr * 0.6).toInt()
        for (i in 0 until totalFrames) {
            val amp = if (i in burstStart until burstEnd) burstAmp else quietAmp
            val s = amp * sin(2.0 * PI * 1000.0 * i / sr)
            samples[i * ch] = s
            samples[i * ch + 1] = s
        }
        val wav = writeWav("momentary_vs_short_term.wav", sr, ch, 24, samples)
        val result = AudioAnalyzer.analyzeWav(wav)

        assertTrue(
            "Momentary max (${result.lufsMomentaryMax}) must exceed Short-term max (${result.lufsShortTermMax}) on 600 ms burst",
            result.lufsMomentaryMax > result.lufsShortTermMax + 4.0
        )
        assertEquals(-6.0, result.lufsMomentaryMax, 0.4)
    }

    @Test
    fun stereoBalanceDb_reportsLeftAndRightOffsetAccurately() {
        val sr = 48000
        val ch = 2
        val frames = sr * 2
        val leftHeavy = DoubleArray(frames * ch)
        val ampL = dbToLin(-6.0)
        val ampR = dbToLin(-12.0)
        for (i in 0 until frames) {
            val wave = sin(2.0 * PI * 1000.0 * i / sr)
            leftHeavy[i * ch] = ampL * wave
            leftHeavy[i * ch + 1] = ampR * wave
        }
        val wavL = writeWav("balance_left_6db.wav", sr, ch, 24, leftHeavy)
        val resL = AudioAnalyzer.analyzeWav(wavL)
        // stereoBalanceDb = 10*log10(R^2 / L^2): L louder by 6 dB => -6.0 dB
        assertEquals(-6.0, resL.stereoBalanceDb, 0.2)

        val rightHeavy = DoubleArray(frames * ch)
        for (i in 0 until frames) {
            val wave = sin(2.0 * PI * 1000.0 * i / sr)
            rightHeavy[i * ch] = ampR * wave
            rightHeavy[i * ch + 1] = ampL * wave
        }
        val wavR = writeWav("balance_right_6db.wav", sr, ch, 24, rightHeavy)
        val resR = AudioAnalyzer.analyzeWav(wavR)
        assertEquals(6.0, resR.stereoBalanceDb, 0.2)
    }

    @Test
    fun quickMasteringReferences_tenDistinctAdaptiveAndCustomPreservesParams() {
        val refs = MasteringQuickReference.entries
        assertEquals(10, refs.size)
        val expectedIds = setOf(
            "streaming_balanced", "dynamic_master", "high_energy", "deep_house", "electronic",
            "lounge", "chillout", "uk_garage", "club_master", "custom_reference"
        )
        assertEquals(expectedIds, refs.map { it.id }.toSet())

        val base = MasterParams(
            targetLufs = -12.3f,
            ceilingDbtp = -0.9f,
            highPassHz = 42f,
            lowShelfDb = 1.7f,
            lowMidDipDb = -1.3f,
            presenceDb = 0.8f,
            airShelfDb = 1.4f,
            compRatio = 2.9f,
            stereoWidth = 1.13f,
            outputBitDepth = 24
        )
        val neutralAnalysis = AnalysisResult(
            fileName = "neutral.wav", filePath = "/tmp/neutral.wav", format = "WAV", codec = "PCM 24-bit",
            containerDetails = "", durationMs = 3000, sampleRate = 48000, bitDepth = 24, channels = 2,
            bitrateKbps = 2304, sizeBytes = 1000, samplePeakDbfs = -6.0, truePeakDbtp = -5.8, rmsDbfs = -16.0,
            lufsIntegrated = -16.0, lufsShortTermMax = -15.0, loudnessRangeLu = 8.0, crestFactorDb = 10.0,
            dcOffsetDb = -90.0, dcOffsetLinear = 0.0, stereoCorrelation = 0.8, clippingSamples = 0, clippingEvents = 0,
            silenceRegions = emptyList(), totalSilenceMs = 0,
            spectrumBandsDb = listOf(-30.0, -24.0, -22.0, -22.0, -20.0, -20.0, -22.0, -23.0, -25.0, -27.0),
            waveformPeaks = emptyList(), sha256 = "0", issues = emptyList()
        )
        val problematicAnalysis = neutralAnalysis.copy(
            crestFactorDb = 18.0,
            // sub excess (band 0 > -22), mud excess (band 3 > band 5 + 4), dull top (band 9 < band 5 - 12)
            spectrumBandsDb = listOf(-18.0, -20.0, -18.0, -14.0, -19.0, -20.0, -22.0, -24.0, -28.0, -36.0)
        )

        val neutralStreaming = MasteringQuickReference.STREAMING_BALANCED.toAdaptiveMasterParams(neutralAnalysis, base, 24)
        val adaptedStreaming = MasteringQuickReference.STREAMING_BALANCED.toAdaptiveMasterParams(problematicAnalysis, base, 24)
        assertTrue("Sub excess should raise HPF", adaptedStreaming.highPassHz > neutralStreaming.highPassHz)
        assertTrue("Mud excess should deepen low-mid dip", adaptedStreaming.lowMidDipDb < neutralStreaming.lowMidDipDb)
        assertTrue("Dull top should boost air shelf", adaptedStreaming.airShelfDb > neutralStreaming.airShelfDb)
        assertTrue("High crest factor should raise comp ratio", adaptedStreaming.compRatio > neutralStreaming.compRatio)
        assertTrue("Quick ref must not flip MFTH chain on", !adaptedStreaming.useMfthReferenceChain)

        // All 9 non-custom references produce distinct loudness/EQ/width profiles
        val signatures = refs.filter { it != MasteringQuickReference.CUSTOM_REFERENCE }.map {
            val p = it.toAdaptiveMasterParams(neutralAnalysis, base, 24)
            "${p.targetLufs}_${p.highPassHz}_${p.lowShelfDb}_${p.airShelfDb}_${p.stereoWidth}"
        }.toSet()
        assertEquals(9, signatures.size)

        // Custom reference preserves user's editable DSP parameters
        val custom = MasteringQuickReference.CUSTOM_REFERENCE.toAdaptiveMasterParams(problematicAnalysis, base, 16)
        assertEquals(base.targetLufs, custom.targetLufs, 0.001f)
        assertEquals(base.highPassHz, custom.highPassHz, 0.001f)
        assertEquals(base.lowShelfDb, custom.lowShelfDb, 0.001f)
        assertEquals(base.lowMidDipDb, custom.lowMidDipDb, 0.001f)
        assertEquals(base.airShelfDb, custom.airShelfDb, 0.001f)
        assertEquals(base.compRatio, custom.compRatio, 0.001f)
        assertEquals(base.stereoWidth, custom.stereoWidth, 0.001f)
        assertEquals("Ref · Custom Reference", custom.presetName)
    }

    @Test
    fun bs1770_kWeight_highPassEffectStillAccurateOn20HzSub() {
        val sr = 48000
        val ch = 2
        val frames = sr * 2
        val amp = dbToLin(-10.0)
        val samples = DoubleArray(frames * ch)
        for (i in 0 until frames) {
            val s = amp * sin(2.0 * PI * 30.0 * i / sr)
            samples[i * ch] = s
            samples[i * ch + 1] = s
        }
        val wav = writeWav("sub_30hz.wav", sr, ch, 24, samples)
        val result = AudioAnalyzer.analyzeWav(wav)
        // BS.1770 K-weighting stage 2 (RLB high-pass) attenuates 30 Hz noticeably below 1 kHz level
        assertTrue(
            "30 Hz sine at -10 dBFS should read significantly quieter than -10 LUFS due to K-weighting (got ${result.lufsIntegrated})",
            result.lufsIntegrated < -18.0
        )
        assertTrue(abs(result.samplePeakDbfs - (-10.0)) < 0.1)
    }
}
