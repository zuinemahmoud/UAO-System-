package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.FftProcessor
import com.example.core.dsp.SpectralProminenceConfig
import com.example.core.dsp.SpectralProminenceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * MISSION 3 — LOT 2: Strict numerical verification for SpectralProminenceEngine.
 */
class UaoMission3Lot2SpectralProminenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sr = 48000

    private fun writeWav(name: String, channels: Int, frames: Int, gen: (f: Int, c: Int) -> Double): File {
        val file = tempFolder.newFile(name)
        WavCodec.StreamingWavWriter(file, sr, channels, bitsPerSample = 24, dither = false).use { writer ->
            val chunk = 2048
            val buf = DoubleArray(chunk * channels)
            var off = 0
            while (off < frames) {
                val n = minOf(chunk, frames - off)
                for (i in 0 until n) {
                    val gf = off + i
                    for (c in 0 until channels) {
                        buf[i * channels + c] = gen(gf, c)
                    }
                }
                writer.writeInterleaved(buf, n)
                off += n
            }
        }
        return file
    }

    private fun readAllChannels(wav: File): Array<DoubleArray> {
        val h = WavCodec.readHeader(wav)
        val out = Array(h.channels) { DoubleArray(h.totalFrames.toInt()) }
        WavCodec.streamFrames(wav, chunkFrames = 4096) { _, buf, frames, offset ->
            for (f in 0 until frames) {
                val gf = (offset + f).toInt()
                if (gf < out[0].size) {
                    for (c in 0 until h.channels) {
                        out[c][gf] = buf[f * h.channels + c]
                    }
                }
            }
            true
        }
        return out
    }

    private fun generatePinkNoise(frames: Int, seed: Int, targetRms: Double): DoubleArray {
        val rng = Random(seed)
        val out = DoubleArray(frames)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
        var sumSq = 0.0
        for (i in 0 until frames) {
            val w = rng.nextDouble(-1.0, 1.0)
            b0 = 0.99886 * b0 + w * 0.0555179
            b1 = 0.99332 * b1 + w * 0.0750759
            b2 = 0.96900 * b2 + w * 0.1538520
            b3 = 0.86650 * b3 + w * 0.3104856
            b4 = 0.55000 * b4 + w * 0.5329522
            b5 = -0.7616 * b5 - w * 0.0168980
            val p = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362
            b6 = w * 0.115926
            out[i] = p
            sumSq += p * p
        }
        val rms = sqrt(sumSq / frames.coerceAtLeast(1)).coerceAtLeast(1e-12)
        val scale = targetRms / rms
        for (i in 0 until frames) out[i] *= scale
        return out
    }

    private fun measureToneDb(samples: DoubleArray, targetHz: Double): Double {
        val n = 4096
        val binHz = sr.toDouble() / n.toDouble()
        val kTarget = (targetHz / binHz).toInt().coerceIn(1, n / 2 - 2)
        var powerSum = 0.0
        var count = 0
        var pos = sr / 4
        val end = samples.size - sr / 4
        while (pos + n <= end) {
            val frame = DoubleArray(n) { samples[pos + it] }
            val mag = FftProcessor.calibratedMagnitudeSpectrum(frame)
            var peak = 0.0
            for (k in (kTarget - 1).coerceAtLeast(1)..(kTarget + 1).coerceAtMost(mag.lastIndex)) {
                if (mag[k] > peak) peak = mag[k]
            }
            powerSum += peak * peak
            count++
            pos += n / 2
        }
        return if (count == 0) -96.0 else 10.0 * log10((powerSum / count).coerceAtLeast(1e-14))
    }

    private fun measureBandRmsDb(samples: DoubleArray, lowHz: Double, highHz: Double, excludeLowHz: Double = -1.0, excludeHighHz: Double = -1.0): Double {
        val n = 4096
        val binHz = sr.toDouble() / n.toDouble()
        var powerSum = 0.0
        var binTotal = 0
        var pos = sr / 4
        val end = samples.size - sr / 4
        while (pos + n <= end) {
            val frame = DoubleArray(n) { samples[pos + it] }
            val mag = FftProcessor.calibratedMagnitudeSpectrum(frame)
            for (k in 1 until mag.size) {
                val f = k * binHz
                if (f in lowHz..highHz && !(excludeLowHz > 0 && f in excludeLowHz..excludeHighHz)) {
                    powerSum += mag[k] * mag[k]
                    binTotal++
                }
            }
            pos += n / 2
        }
        return if (binTotal == 0) -96.0 else 10.0 * log10((powerSum / binTotal).coerceAtLeast(1e-14))
    }

    private fun rmsDb(samples: DoubleArray): Double {
        var s = 0.0
        for (v in samples) s += v * v
        return FftProcessor.linearToDb(sqrt(s / samples.size.coerceAtLeast(1)), -140.0)
    }

    private fun diffRmsDb(a: DoubleArray, b: DoubleArray): Double {
        val n = minOf(a.size, b.size)
        var s = 0.0
        for (i in 0 until n) {
            val d = a[i] - b[i]
            s += d * d
        }
        return FftProcessor.linearToDb(sqrt(s / n.coerceAtLeast(1)), -140.0)
    }

    @Test
    fun pinkPlus3kHz12dB_detectedAndAttenuatedAtLeast6dB_restUnderHalfDb() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 101, targetRms = FftProcessor.dbToLinear(-20.0))
        val localPinkDb = measureBandRmsDb(pink, 2500.0, 3500.0)
        // +12 dB above local pink density
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 12.0)
        val input = writeWav("l2_pink3k_in.wav", 1, frames) { f, _ ->
            (pink[f] + toneAmp * sin(2.0 * PI * 3000.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val output = tempFolder.newFile("l2_pink3k_out.wav")
        val stats = SpectralProminenceEngine.processWav(
            inputWav = input,
            outputWav = output,
            config = SpectralProminenceConfig(strength = 0.65, thresholdDb = 6.0, maxDepthDb = 14.0)
        )
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val toneDelta = measureToneDb(outData, 3000.0) - measureToneDb(inData, 3000.0)
        val restDelta = abs(measureBandRmsDb(outData, 200.0, 12000.0, 2700.0, 3300.0) - measureBandRmsDb(inData, 200.0, 12000.0, 2700.0, 3300.0))

        println(
            "LOT2_T1 pink+3kHz(+12dB): peakHz=${stats.peakFrequencyHz} maxEx=${"%.2f".format(stats.maxExcessDb)}dB " +
                "resonances=${stats.resonances.map { "${it.frequencyHz.toInt()}Hz(${"%.1f".format(it.prominenceDb)}dB,c=${"%.2f".format(it.confidence)})" }} " +
                "toneDelta=${"%.2f".format(toneDelta)}dB restDelta=${"%.3f".format(restDelta)}dB frames=${stats.outputFrames}/$frames"
        )
        assertEquals(frames.toLong(), WavCodec.readHeader(output).totalFrames)
        assertTrue("Expected 3 kHz resonance detected near 3000 Hz, got ${stats.peakFrequencyHz}", abs(stats.peakFrequencyHz - 3000) <= 40)
        assertTrue("Expected >= 6 dB attenuation at 3 kHz, got ${"%.2f".format(toneDelta)} dB", toneDelta <= -6.0)
        assertTrue("Expected rest of spectrum delta < 0.5 dB, got ${"%.3f".format(restDelta)} dB", restDelta < 0.5)
    }

    @Test
    fun pinkNoiseOnly_zeroFalsePositives() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 202, targetRms = FftProcessor.dbToLinear(-20.0))
        val input = writeWav("l2_pink_in.wav", 1, frames) { f, _ -> pink[f] }
        val output = tempFolder.newFile("l2_pink_out.wav")
        val stats = SpectralProminenceEngine.processWav(
            inputWav = input,
            outputWav = output,
            config = SpectralProminenceConfig(strength = 0.65, thresholdDb = 6.0)
        )
        val errDb = diffRmsDb(readAllChannels(input)[0], readAllChannels(output)[0])
        println("LOT2_T2 pinkOnly: resonances=${stats.resonances.size} maxEx=${"%.2f".format(stats.maxExcessDb)}dB diffRms=${"%.2f".format(errDb)}dBFS")
        assertEquals("Pink noise must produce 0 false positive resonances", 0, stats.resonances.size)
        assertTrue("Pink noise diff must be tiny (< -40 dBFS), got $errDb", errDb < -40.0)
    }

    @Test
    fun harmonicMelody_attenuationUnder1dB() {
        val frames = sr * 2 // 4 notes x 0.5 s each
        val notes = doubleArrayOf(220.0, 261.63, 329.63, 440.0)
        val input = writeWav("l2_melody_in.wav", 1, frames) { f, _ ->
            val freq = notes[(f / (sr / 2)).coerceIn(0, notes.lastIndex)]
            var s = 0.0
            for (h in 1..6) s += (0.20 / h) * sin(2.0 * PI * freq * h * f / sr)
            s.coerceIn(-0.99, 0.99)
        }
        val output = tempFolder.newFile("l2_melody_out.wav")
        val stats = SpectralProminenceEngine.processWav(
            inputWav = input,
            outputWav = output,
            config = SpectralProminenceConfig(strength = 0.65, thresholdDb = 6.0)
        )
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val rmsDelta = abs(rmsDb(outData) - rmsDb(inData))
        println(
            "LOT2_T3 harmonicMelody: resonances=${stats.resonances.map { "${it.frequencyHz.toInt()}Hz(${"%.1f".format(it.prominenceDb)}dB)" }} " +
                "rmsDelta=${"%.3f".format(rmsDelta)}dB"
        )
        assertTrue("Harmonic melody RMS delta must be < 1.0 dB, got $rmsDelta dB", rmsDelta < 1.0)
    }

    @Test
    fun zeroStrength_and_zeroMix_diffBelowMinus90dBFS() {
        val frames = 48000 // non-multiple of 512!
        val input = writeWav("l2_zero_in.wav", 2, frames) { f, c ->
            (if (c == 0) 0.4 else -0.3) * sin(2.0 * PI * 987.6 * f / sr)
        }
        val outZeroStr = tempFolder.newFile("l2_zero_str.wav")
        val outZeroMix = tempFolder.newFile("l2_zero_mix.wav")
        AudioRestorationEngine.cleanSpectralProminenceWav(input, outZeroStr, strength = 0.0, thresholdDb = 6.0)
        AudioRestorationEngine.cleanSpectralProminenceWav(input, outZeroMix, strength = 0.8, thresholdDb = 6.0, dryWet = 0.0)
        val inCh = readAllChannels(input)
        val diffStr = diffRmsDb(inCh[0], readAllChannels(outZeroStr)[0])
        val diffMix = diffRmsDb(inCh[0], readAllChannels(outZeroMix)[0])
        println("LOT2_T4 zeroBypass: strength0_diff=${"%.2f".format(diffStr)}dBFS dryWet0_diff=${"%.2f".format(diffMix)}dBFS")
        assertTrue("strength=0 diff must be < -90 dBFS, got $diffStr", diffStr < -90.0)
        assertTrue("dryWet=0 diff must be < -90 dBFS, got $diffMix", diffMix < -90.0)
        assertEquals(frames.toLong(), WavCodec.readHeader(outZeroStr).totalFrames)
        assertEquals(frames.toLong(), WavCodec.readHeader(outZeroMix).totalFrames)
    }

    @Test
    fun outOfPhaseStereo_and_lowFreq120Hz_and_overrides() {
        val frames = sr * 2
        val pinkL = generatePinkNoise(frames, seed = 401, targetRms = FftProcessor.dbToLinear(-22.0))
        val pinkR = generatePinkNoise(frames, seed = 402, targetRms = FftProcessor.dbToLinear(-22.0))
        val toneAmp3k = FftProcessor.dbToLinear(measureBandRmsDb(pinkL, 2500.0, 3500.0) + 14.0)
        val inOop = writeWav("l2_oop_in.wav", 2, frames) { f, c ->
            val t = toneAmp3k * sin(2.0 * PI * 3000.0 * f / sr)
            if (c == 0) (pinkL[f] + t).coerceIn(-0.99, 0.99) else (pinkR[f] - t).coerceIn(-0.99, 0.99)
        }
        val outOop = tempFolder.newFile("l2_oop_out.wav")
        val stOop = SpectralProminenceEngine.processWav(inOop, outOop, SpectralProminenceConfig(strength = 0.75, thresholdDb = 6.0))
        val lDelta = measureToneDb(readAllChannels(outOop)[0], 3000.0) - measureToneDb(readAllChannels(inOop)[0], 3000.0)
        val rDelta = measureToneDb(readAllChannels(outOop)[1], 3000.0) - measureToneDb(readAllChannels(inOop)[1], 3000.0)
        println("LOT2_T5a outOfPhase: peakHz=${stOop.peakFrequencyHz} L_delta=${"%.2f".format(lDelta)}dB R_delta=${"%.2f".format(rDelta)}dB")
        assertTrue("Out-of-phase 3 kHz must be detected & cut >= 6 dB on L", lDelta <= -6.0)
        assertTrue("Out-of-phase 3 kHz must be cut symmetrically on R", abs(lDelta - rDelta) < 0.8)

        // Low-frequency 120 Hz accuracy (parabolic sub-bin interpolation)
        val toneAmp120 = FftProcessor.dbToLinear(measureBandRmsDb(pinkL, 80.0, 200.0) + 14.0)
        val in120 = writeWav("l2_120_in.wav", 1, frames) { f, _ ->
            (pinkL[f] + toneAmp120 * sin(2.0 * PI * 120.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val det120 = SpectralProminenceEngine.analyzeWav(in120, SpectralProminenceConfig(thresholdDb = 6.0))
        println("LOT2_T5b lowFreq120: peakHz=${det120.peakFrequencyHz} err=${det120.peakFrequencyHz - 120}Hz")
        assertTrue("120 Hz peak should be within ±8 Hz, got ${det120.peakFrequencyHz}", abs(det120.peakFrequencyHz - 120) <= 8)

        // Disable resonance override leaves signal essentially unchanged
        val firstId = stOop.resonances.first().id
        val outDisabled = tempFolder.newFile("l2_disabled.wav")
        SpectralProminenceEngine.processWav(
            inOop, outDisabled,
            SpectralProminenceConfig(strength = 0.75, thresholdDb = 6.0, resonanceOverrides = mapOf(firstId to (false to null)))
        )
        val disDelta = abs(measureToneDb(readAllChannels(outDisabled)[0], 3000.0) - measureToneDb(readAllChannels(inOop)[0], 3000.0))
        assertTrue("Disabling detected resonance should leave 3 kHz untouched, got delta=$disDelta", disDelta < 0.5)
    }

    @Test
    fun stereoLink_pannedResonance_identicalChannelAttenuation() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 701, targetRms = FftProcessor.dbToLinear(-20.0))
        val toneAmp = FftProcessor.dbToLinear(measureBandRmsDb(pink, 2500.0, 3500.0) + 15.0)
        val input = writeWav("l2_stlink_in.wav", 2, frames) { f, c ->
            // L has tone + pink; R has pure pink -> stereo-linked cut must cut both identically!
            if (c == 0) (pink[f] + toneAmp * sin(2.0 * PI * 3000.0 * f / sr)).coerceIn(-0.99, 0.99)
            else pink[f]
        }
        val output = tempFolder.newFile("l2_stlink_out.wav")
        SpectralProminenceEngine.processWav(input, output, SpectralProminenceConfig(strength = 0.80, thresholdDb = 6.0))
        val inCh = readAllChannels(input)
        val outCh = readAllChannels(output)
        val lDelta = measureToneDb(outCh[0], 3000.0) - measureToneDb(inCh[0], 3000.0)
        val rDelta = measureToneDb(outCh[1], 3000.0) - measureToneDb(inCh[1], 3000.0)
        println("LOT2_T6 stereoLink: L_delta=${"%.2f".format(lDelta)}dB R_delta=${"%.2f".format(rDelta)}dB")
        assertTrue("L 3 kHz tone must be attenuated >= 6 dB, got $lDelta", lDelta <= -6.0)
        assertTrue("R 3 kHz band must track L (stereo-linked), got R_delta=$rDelta", rDelta <= -4.0)
    }
}
