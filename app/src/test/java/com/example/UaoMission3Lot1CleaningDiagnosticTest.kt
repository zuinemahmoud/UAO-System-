package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.FftProcessor
import com.example.core.dsp.VocalRestoreParams
import com.example.core.dsp.ArtifactType
import com.example.core.dsp.SpectralRepairAction
import com.example.core.dsp.SpectralRepairRegion
import com.example.core.models.CleanParams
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
 * MISSION 3 — LOT 1: Diagnostic du Cleaning.
 * Reproduces real defects in the existing Cleaning & Restoration engines using
 * deterministic synthetic signals BEFORE modifying any production DSP code.
 * Prints measured numbers to stdout so every diagnostic claim is evidence-based.
 */
class UaoMission3Lot1CleaningDiagnosticTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sr = 48000

    private fun writeWav(name: String, channels: Int, frames: Int, sampleRate: Int = sr, gen: (f: Int, c: Int) -> Double): File {
        val file = tempFolder.newFile(name)
        WavCodec.StreamingWavWriter(file, sampleRate, channels, bitsPerSample = 24, dither = false).use { writer ->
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

    /** Paul Kellet pink noise filter normalized to target RMS. */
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

    /** Measures narrowband power (dBFS) around [targetHz] using a 4096-pt Hann FFT averaged over steady-state region. */
    private fun measureToneDb(samples: DoubleArray, targetHz: Double, startFrame: Int = sr / 4, endFrame: Int = samples.size - sr / 4): Double {
        val n = 4096
        val binHz = sr.toDouble() / n.toDouble()
        val kTarget = (targetHz / binHz).toInt().coerceIn(1, n / 2 - 2)
        var powerSum = 0.0
        var count = 0
        var pos = startFrame
        while (pos + n <= endFrame) {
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
        if (count == 0) return -96.0
        return 10.0 * log10((powerSum / count).coerceAtLeast(1e-14))
    }

    /** Measures average spectral power (dBFS) in [lowHz, highHz] excluding [excludeLowHz, excludeHighHz]. */
    private fun measureBandRmsDb(samples: DoubleArray, lowHz: Double, highHz: Double, excludeLowHz: Double = -1.0, excludeHighHz: Double = -1.0): Double {
        val n = 4096
        val binHz = sr.toDouble() / n.toDouble()
        val start = sr / 4
        val end = samples.size - sr / 4
        var powerSum = 0.0
        var binTotal = 0
        var pos = start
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
        if (binTotal == 0) return -96.0
        return 10.0 * log10((powerSum / binTotal).coerceAtLeast(1e-14))
    }

    private fun rms(samples: DoubleArray, start: Int = 0, end: Int = samples.size): Double {
        var s = 0.0
        val n = (end - start).coerceAtLeast(1)
        for (i in start until end) s += samples[i] * samples[i]
        return sqrt(s / n)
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
    fun diag01_spectralProminence_pinkPlus3kHz() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 101, targetRms = FftProcessor.dbToLinear(-24.0))
        val localPinkDb = measureBandRmsDb(pink, 2500.0, 3500.0)
        // Inject a 3000 Hz tone +12 dB above local pink density (approx bin bandwidth correction uses calibrated single-bin)
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 12.0)
        val input = writeWav("d01_in.wav", 1, frames) { f, _ ->
            (pink[f] + toneAmp * sin(2.0 * PI * 3000.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val output = tempFolder.newFile("d01_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.65, thresholdDb = 6.0)
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val toneBefore = measureToneDb(inData, 3000.0)
        val toneAfter = measureToneDb(outData, 3000.0)
        val restBefore = measureBandRmsDb(inData, 200.0, 12000.0, 2700.0, 3300.0)
        val restAfter = measureBandRmsDb(outData, 200.0, 12000.0, 2700.0, 3300.0)
        println(
            "DIAG01 pink+3kHz(+12dB): localPink=${"%.2f".format(localPinkDb)}dB " +
                "stats(peakHz=${stats.peakFrequencyHz}, maxEx=${"%.2f".format(stats.maxExcessDb)}dB, avgAtt=${"%.2f".format(stats.avgAttenuationDb)}dB) " +
                "tone=${"%.2f".format(toneBefore)}->${"%.2f".format(toneAfter)}dB (delta=${"%.2f".format(toneAfter - toneBefore)}dB) " +
                "rest=${"%.2f".format(restBefore)}->${"%.2f".format(restAfter)}dB (delta=${"%.2f".format(restAfter - restBefore)}dB)"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag02_spectralProminence_pinkNoiseOnly() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 202, targetRms = FftProcessor.dbToLinear(-24.0))
        val input = writeWav("d02_in.wav", 1, frames) { f, _ -> pink[f] }
        val output = tempFolder.newFile("d02_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.65, thresholdDb = 6.0)
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val errDb = diffRmsDb(inData, outData)
        println(
            "DIAG02 pinkOnly: stats(peakHz=${stats.peakFrequencyHz}, maxEx=${"%.2f".format(stats.maxExcessDb)}dB, " +
                "avgAtt=${"%.2f".format(stats.avgAttenuationDb)}dB) diffRms=${"%.2f".format(errDb)}dBFS"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag03_spectralProminence_harmonicMelody() {
        val frames = sr * 2 // 4 notes of 0.5 s each
        val notes = doubleArrayOf(220.0, 261.63, 329.63, 440.0)
        val input = writeWav("d03_in.wav", 1, frames) { f, _ ->
            val noteIdx = (f / (sr / 2)).coerceIn(0, notes.lastIndex)
            val freq = notes[noteIdx]
            var s = 0.0
            for (h in 1..6) {
                s += (0.20 / h) * sin(2.0 * PI * freq * h * f / sr)
            }
            s.coerceIn(-0.99, 0.99)
        }
        val output = tempFolder.newFile("d03_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.65, thresholdDb = 6.0)
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val rmsBefore = FftProcessor.linearToDb(rms(inData))
        val rmsAfter = FftProcessor.linearToDb(rms(outData))
        val errDb = diffRmsDb(inData, outData)
        println(
            "DIAG03 harmonicMelody: stats(peakHz=${stats.peakFrequencyHz}, maxEx=${"%.2f".format(stats.maxExcessDb)}dB, " +
                "avgAtt=${"%.2f".format(stats.avgAttenuationDb)}dB) rms=${"%.2f".format(rmsBefore)}->${"%.2f".format(rmsAfter)}dB " +
                "(delta=${"%.2f".format(rmsAfter - rmsBefore)}dB) diffRms=${"%.2f".format(errDb)}dBFS"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag04_spectralProminence_outOfPhaseStereoResonance() {
        val frames = sr * 2
        val pinkL = generatePinkNoise(frames, seed = 401, targetRms = FftProcessor.dbToLinear(-26.0))
        val pinkR = generatePinkNoise(frames, seed = 402, targetRms = FftProcessor.dbToLinear(-26.0))
        val localPinkDb = measureBandRmsDb(pinkL, 2500.0, 3500.0)
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 15.0)
        val input = writeWav("d04_in.wav", 2, frames) { f, c ->
            val tone = toneAmp * sin(2.0 * PI * 3000.0 * f / sr)
            if (c == 0) (pinkL[f] + tone).coerceIn(-0.99, 0.99)
            else (pinkR[f] - tone).coerceIn(-0.99, 0.99) // 180 deg out of phase!
        }
        val output = tempFolder.newFile("d04_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.65, thresholdDb = 6.0)
        val inL = readAllChannels(input)[0]
        val outL = readAllChannels(output)[0]
        val toneBefore = measureToneDb(inL, 3000.0)
        val toneAfter = measureToneDb(outL, 3000.0)
        println(
            "DIAG04 outOfPhaseStereo3kHz(+15dB): stats(peakHz=${stats.peakFrequencyHz}, maxEx=${"%.2f".format(stats.maxExcessDb)}dB, " +
                "avgAtt=${"%.2f".format(stats.avgAttenuationDb)}dB) L_3kHz=${"%.2f".format(toneBefore)}->${"%.2f".format(toneAfter)}dB " +
                "(delta=${"%.2f".format(toneAfter - toneBefore)}dB)"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag05_spectralProminence_lowFreq120Hz() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 501, targetRms = FftProcessor.dbToLinear(-26.0))
        val localPinkDb = measureBandRmsDb(pink, 80.0, 200.0)
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 14.0)
        val input = writeWav("d05_in.wav", 1, frames) { f, _ ->
            (pink[f] + toneAmp * sin(2.0 * PI * 120.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val output = tempFolder.newFile("d05_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.65, thresholdDb = 6.0)
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val toneBefore = measureToneDb(inData, 120.0)
        val toneAfter = measureToneDb(outData, 120.0)
        println(
            "DIAG05 lowFreq120Hz(+14dB): binHz=${sr / 1024.0} stats(peakHz=${stats.peakFrequencyHz}, errHz=${stats.peakFrequencyHz - 120}, " +
                "maxEx=${"%.2f".format(stats.maxExcessDb)}dB) 120Hz=${"%.2f".format(toneBefore)}->${"%.2f".format(toneAfter)}dB " +
                "(delta=${"%.2f".format(toneAfter - toneBefore)}dB)"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag06_spectralProminence_hannScaleBias_and_tailFlush() {
        // Pure sine at exact 1024-pt bin 21 (984.375 Hz), amp 0.5 -> exact -6.02 dBFS
        val binFreq = 21.0 * sr / 1024.0
        val framesNonMultiple = 48000 // 93 * 512 + 384 -> triggers unwindowed tail flush!
        val input = writeWav("d06_in.wav", 1, framesNonMultiple) { f, _ ->
            0.5 * sin(2.0 * PI * binFreq * f / sr)
        }
        val output = tempFolder.newFile("d06_out.wav")
        val stats = AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.15, thresholdDb = 16.0)
        val inData = readAllChannels(input)[0]
        val outData = readAllChannels(output)[0]
        val safeEnd = minOf(inData.size, outData.size)
        val bodyErrDb = diffRmsDb(inData.copyOfRange(512, safeEnd - 1024), outData.copyOfRange(512, safeEnd - 1024))
        val tailErrDb = diffRmsDb(inData.copyOfRange(safeEnd - 384, safeEnd), outData.copyOfRange(safeEnd - 384, safeEnd))

        // Compare FftProcessor.magnitudeSpectrum vs calibratedMagnitudeSpectrum
        val frame = DoubleArray(1024) { 0.5 * sin(2.0 * PI * binFreq * it / sr) }
        val uncalDb = FftProcessor.linearToDb(FftProcessor.magnitudeSpectrum(frame)[21])
        val calDb = FftProcessor.linearToDb(FftProcessor.calibratedMagnitudeSpectrum(frame)[21])

        // Also check frame count when multiple of 512
        val inMult = writeWav("d06_mult.wav", 1, 512 * 32) { f, _ -> 0.5 * sin(2.0 * PI * binFreq * f / sr) }
        val outMult = tempFolder.newFile("d06_mult_out.wav")
        AudioRestorationEngine.cleanSpectralProminenceWav(inMult, outMult, strength = 0.15, thresholdDb = 16.0)
        val hInM = WavCodec.readHeader(inMult)
        val hOutM = WavCodec.readHeader(outMult)

        println(
            "DIAG06 hannBias+tailFlush: true=-6.02dBFS uncalMag=${"%.2f".format(uncalDb)}dBFS calMag=${"%.2f".format(calDb)}dBFS " +
                "nonMultFrames(in=${inData.size}, out=${outData.size}, diff=${outData.size - inData.size}) " +
                "bodyDiff=${"%.2f".format(bodyErrDb)}dBFS tailDiff=${"%.2f".format(tailErrDb)}dBFS " +
                "multFrames(in=${hInM.totalFrames}, out=${hOutM.totalFrames}, diff=${hOutM.totalFrames - hInM.totalFrames}) " +
                "statsMaxEx=${"%.2f".format(stats.maxExcessDb)}dB"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag07_spectralProminence_unlinkedStereoImage() {
        val frames = sr * 2
        val pink = generatePinkNoise(frames, seed = 701, targetRms = FftProcessor.dbToLinear(-18.0))
        val localPinkDb = measureBandRmsDb(pink, 2500.0, 3500.0)
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 18.0) // loud enough to pass -60 dBFS threshold!
        val input = writeWav("d07_in.wav", 2, frames) { f, c ->
            if (c == 0) (pink[f] + toneAmp * sin(2.0 * PI * 3000.0 * f / sr)).coerceIn(-0.99, 0.99)
            else pink[f] // R has NO tone!
        }
        val output = tempFolder.newFile("d07_out.wav")
        AudioRestorationEngine.cleanSpectralProminenceWav(input, output, strength = 0.85, thresholdDb = 5.0)
        val inCh = readAllChannels(input)
        val outCh = readAllChannels(output)
        val lDelta = measureToneDb(outCh[0], 3000.0) - measureToneDb(inCh[0], 3000.0)
        val rDelta = measureToneDb(outCh[1], 3000.0) - measureToneDb(inCh[1], 3000.0)
        println(
            "DIAG07 unlinkedStereo: L_3kHz_before=${"%.2f".format(measureToneDb(inCh[0], 3000.0))}dB " +
                "L_3kHz_delta=${"%.2f".format(lDelta)}dB R_3kHz_delta=${"%.2f".format(rDelta)}dB " +
                "(L-R shift=${"%.2f".format(lDelta - rDelta)}dB)"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag08_audioCleaner_dcOrder_trimBySingleClick_deHum3rdHarmonic() {
        // (a) DC offset + asymmetric clipping (positive side hits 0.99, negative stays -0.69)
        val frames = sr
        val dcIn = writeWav("d08_dc.wav", 1, frames) { f, _ ->
            (0.15 + 0.88 * sin(2.0 * PI * 440.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val dcOut = tempFolder.newFile("d08_dc_out.wav")
        val dcStats = AudioCleaner.cleanWav(
            dcIn, dcOut,
            CleanParams(removeDcOffset = true, deClipEnabled = true, clickRepairEnabled = false, highPassEnabled = false)
        )
        println("DIAG08a dcBeforeDeClip: dcRemoved=${"%.4f".format(dcStats.dcRemovedLinear)} deClippedSamples=${dcStats.deClippedSamples} (DC subtracted only in final pass after De-Clip)")

        // (b) 0.5 s silence with ONE single-sample spike at 0.1 s, then 0.5 s 440 Hz tone
        val trimIn = writeWav("d08_trim.wav", 1, frames) { f, _ ->
            when {
                f == sr / 10 -> 0.9 // single click inside leading silence!
                f >= sr / 2 -> 0.5 * sin(2.0 * PI * 440.0 * f / sr)
                else -> 0.0
            }
        }
        val trimOut = tempFolder.newFile("d08_trim_out.wav")
        val trimStats = AudioCleaner.cleanWav(
            trimIn, trimOut,
            CleanParams(trimEdges = true, clickRepairEnabled = true, removeDcOffset = false, highPassEnabled = false, silenceDetectThresholdDb = -48f)
        )
        println("DIAG08b clickBlocksTrim: framesTrimmedStart=${trimStats.framesTrimmedStart} (expected ~${sr / 2 - sr / 40}=${sr / 2 - sr / 40} if click ignored/repaired before trim)")

        // (c) 50 Hz hum with 100 Hz (2nd) and 150 Hz (3rd) harmonics
        val humIn = writeWav("d08_hum.wav", 1, frames) { f, _ ->
            0.2 * sin(2.0 * PI * 50.0 * f / sr) +
                0.2 * sin(2.0 * PI * 100.0 * f / sr) +
                0.2 * sin(2.0 * PI * 150.0 * f / sr)
        }
        val humOut = tempFolder.newFile("d08_hum_out.wav")
        AudioCleaner.cleanWav(
            humIn, humOut,
            CleanParams(deHumEnabled = true, deHumHz = 50, removeDcOffset = false, highPassEnabled = false, clickRepairEnabled = false)
        )
        val hIn = readAllChannels(humIn)[0]
        val hOut = readAllChannels(humOut)[0]
        println(
            "DIAG08c audioCleanerDeHum: 50Hz=${"%.2f".format(measureToneDb(hOut, 50.0) - measureToneDb(hIn, 50.0))}dB " +
                "100Hz=${"%.2f".format(measureToneDb(hOut, 100.0) - measureToneDb(hIn, 100.0))}dB " +
                "150Hz=${"%.2f".format(measureToneDb(hOut, 150.0) - measureToneDb(hIn, 150.0))}dB"
        )
        assertTrue(dcOut.exists() && trimOut.exists() && humOut.exists())
    }

    @Test
    fun diag09_trueDeClip_globalAttenuation_longPlateauDome_earlyThdOnly() {
        val frames = sr * 2
        // (a) Clean -6 dBFS sine with ONE single sample at frame 50000 set to 0.995
        val oneClipIn = writeWav("d09_one.wav", 1, frames) { f, _ ->
            if (f == 50000) 0.995 else 0.5 * sin(2.0 * PI * 440.0 * f / sr)
        }
        val oneClipOut = tempFolder.newFile("d09_one_out.wav")
        val st1 = AudioRestorationEngine.trueDeClipWav(oneClipIn, oneClipOut, clipThreshold = 0.985, strength = 0.85)
        val in1 = readAllChannels(oneClipIn)[0]
        val out1 = readAllChannels(oneClipOut)[0]
        val cleanRegionDeltaDb = FftProcessor.linearToDb(rms(out1, 1000, 20000)) - FftProcessor.linearToDb(rms(in1, 1000, 20000))
        println(
            "DIAG09a singleMildClip: runs=${st1.clippedRunsDetected} headroomScale=${"%.3f".format(st1.headroomScaleApplied)} " +
                "cleanRegionDelta=${"%.2f".format(cleanRegionDeltaDb)}dB thdBefore=${"%.3f".format(st1.thdBeforePercent)}% thdAfter=${"%.3f".format(st1.thdAfterPercent)}%"
        )

        // (b) Long flat plateau of 120 samples (> 96)
        val longIn = writeWav("d09_long.wav", 1, 4096) { f, _ ->
            if (f in 1000..1119) 0.99 else 0.2 * sin(2.0 * PI * 440.0 * f / sr)
        }
        val longOut = tempFolder.newFile("d09_long_out.wav")
        val st2 = AudioRestorationEngine.trueDeClipWav(longIn, longOut, clipThreshold = 0.985, strength = 1.0)
        val out2 = readAllChannels(longOut)[0]
        val midPlateau = out2[1060]
        val edgePlateau = out2[1000]
        println(
            "DIAG09b longPlateau(120): unreconstructableLongRuns=${st2.unreconstructableLongRuns} " +
                "edgeScaled=${"%.4f".format(edgePlateau)} midScaled=${"%.4f".format(midPlateau)} " +
                "syntheticDomeRatio=${"%.4f".format(midPlateau / edgePlateau.coerceAtLeast(1e-6))}"
        )
        assertTrue(oneClipOut.exists() && longOut.exists())
    }

    @Test
    fun diag10_deClick_multiSampleClick() {
        val frames = sr
        val input = writeWav("d10_in.wav", 1, frames) { f, _ ->
            when {
                f in 10000..10002 -> 0.95 // 3-sample click
                f == 20000 -> 0.95 // 1-sample click
                else -> 0.1 * sin(2.0 * PI * 440.0 * f / sr)
            }
        }
        val output = tempFolder.newFile("d10_out.wav")
        val stats = AudioRestorationEngine.deClickAndDeCrackleWav(input, output, clickSensitivity = 0.85, crackleSensitivity = 0.35)
        val out = readAllChannels(output)[0]
        println(
            "DIAG10 deClick: clicksRepaired=${stats.clicksRepaired} crackles=${stats.cracklesRepaired} " +
                "outAt10001(3-sample)=${"%.3f".format(out[10001])} outAt20000(1-sample)=${"%.3f".format(out[20000])}"
        )
        assertTrue(output.exists())
    }

    @Test
    fun diag11_deHumDeHiss_stereoCrosstalk_and_vocalRestoreCounters() {
        val frames = sr
        // L: quiet steady 10 kHz hiss (-34 dBFS = 0.02); R: loud 10 kHz burst (-6 dBFS = 0.5)
        val inStereo = writeWav("d11_hiss_st.wav", 2, frames) { f, c ->
            if (c == 0) 0.02 * sin(2.0 * PI * 10000.0 * f / sr)
            else 0.5 * sin(2.0 * PI * 10000.0 * f / sr)
        }
        val inMonoL = writeWav("d11_hiss_mono.wav", 1, frames) { f, _ ->
            0.02 * sin(2.0 * PI * 10000.0 * f / sr)
        }
        val outStereo = tempFolder.newFile("d11_hiss_st_out.wav")
        val outMonoL = tempFolder.newFile("d11_hiss_mono_out.wav")
        AudioRestorationEngine.deHumAndDeHissWav(inStereo, outStereo, deHumEnabled = false, deHissEnabled = true, hissCutDb = 9.0)
        AudioRestorationEngine.deHumAndDeHissWav(inMonoL, outMonoL, deHumEnabled = false, deHissEnabled = true, hissCutDb = 9.0)
        val stLDelta = measureToneDb(readAllChannels(outStereo)[0], 10000.0) - measureToneDb(readAllChannels(inStereo)[0], 10000.0)
        val monoLDelta = measureToneDb(readAllChannels(outMonoL)[0], 10000.0) - measureToneDb(readAllChannels(inMonoL)[0], 10000.0)

        // VocalRestore fake counter: single 40 ms 80 Hz burst
        val vocIn = writeWav("d11_voc.wav", 1, sr) { f, _ ->
            if (f in 10000..11920) 0.6 * sin(2.0 * PI * 80.0 * f / sr) else 0.0
        }
        val vocOut = tempFolder.newFile("d11_voc_out.wav")
        val vStats = AudioRestorationEngine.vocalRestoreWav(
            vocIn, vocOut,
            VocalRestoreParams(dePlosiveEnabled = true, deBreathEnabled = false, vocalDeClickEnabled = false, deEssEnabled = false, vocalDeNoiseEnabled = false),
            tempFolder.newFolder("voc_tmp")
        )
        println(
            "DIAG11 deHiss+vocal: stereoL_delta=${"%.2f".format(stLDelta)}dB vs monoL_delta=${"%.2f".format(monoLDelta)}dB " +
                "singlePlosiveBurst_reportedCount=${vStats.plosivesTamed}"
        )
        assertTrue(outStereo.exists() && vocOut.exists())
    }

    @Test
    fun diag12_spectralRepair_lengthTruncation_and_detectArtifactsOctaveBlindness() {
        // (a) Spectral repair on exact multiple of 512 frames
        val frames = 512 * 16 // 8192 frames
        val inSr = writeWav("d12_sr.wav", 1, frames) { f, _ -> 0.3 * sin(2.0 * PI * 1000.0 * f / sr) }
        val outSr = tempFolder.newFile("d12_sr_out.wav")
        AudioRestorationEngine.applySpectralRepairRegions(
            inSr, outSr,
            listOf(SpectralRepairRegion(startMs = 20L, endMs = 100L, freqLowHz = 800.0, freqHighHz = 1200.0, action = SpectralRepairAction.ATTENUATE, attenuationDb = 12.0))
        )
        val inFrames = WavCodec.readHeader(inSr).totalFrames
        val outFrames = WavCodec.readHeader(outSr).totalFrames

        // (b) detectArtifacts on pink noise + 3 kHz (+12 dB narrowband)
        val f2 = sr * 2
        val pink = generatePinkNoise(f2, seed = 1201, targetRms = FftProcessor.dbToLinear(-24.0))
        val localPinkDb = measureBandRmsDb(pink, 2500.0, 3500.0)
        val toneAmp = FftProcessor.dbToLinear(localPinkDb + 12.0)
        val inDet = writeWav("d12_det.wav", 1, f2) { f, _ ->
            (pink[f] + toneAmp * sin(2.0 * PI * 3000.0 * f / sr)).coerceIn(-0.99, 0.99)
        }
        val analysis = AudioAnalyzer.analyzeWav(inDet)
        val findings = AudioRestorationEngine.detectArtifacts(inDet, analysis)
        val ring = findings.firstOrNull { it.type == ArtifactType.METALLIC_RINGING }
        val active = analysis.spectrumBandsDb.filter { it > -65.0 }
        val octExcess = if (active.size >= 4) (analysis.spectrumBandsDb.maxOrNull() ?: -96.0) - active.average() else 0.0
        println(
            "DIAG12 spectralRepair+detect: repairFrames(in=$inFrames, out=$outFrames, diff=${outFrames - inFrames}) " +
                "detectRingFound=${ring != null} octaveExcess=${"%.2f".format(octExcess)}dB findings=${findings.map { it.type.name }}"
        )
        assertTrue(outSr.exists())
    }
}
