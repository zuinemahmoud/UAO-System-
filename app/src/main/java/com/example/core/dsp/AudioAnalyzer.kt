package com.example.core.dsp

import com.example.core.audio.AudioContainerInfo
import com.example.core.audio.WavCodec
import com.example.core.models.AnalysisResult
import com.example.core.models.SilenceRegion
import com.example.core.security.PathSecurity
import java.io.File
import kotlin.math.*

/**
 * Module 1 — ANALYZE
 * Real streaming pure-Kotlin DSP analyzer implementing:
 * - ITU-R BS.1770-4 K-weighted Integrated LUFS (with -70 LUFS abs & -10 LU rel gating)
 * - Momentary max (400 ms), Short-term max (3 s) & EBU Tech 3342 LRA (-20 LU rel gate, P10–P95)
 * - 4x oversampled True Peak (64-tap / 16-tap-per-phase polyphase windowed-sinc FIR) in dBTP
 * - Sample Peak dBFS, RMS dBFS, Crest Factor, DC offset, Stereo correlation & L/R balance dB
 * - Clipping sample/event detection, Silence region detection
 * - 10-band octave FFT spectrum (31.5 Hz – 16 kHz) & 96-bin waveform preview
 * - Streaming SHA-256 integrity hash
 */
object AudioAnalyzer {

    private const val FFT_SIZE = 1024
    private const val WAVEFORM_BINS = 96
    private const val CLIP_THRESHOLD = 0.9990 // ~ -0.0087 dBFS
    private const val TP_TAPS = 16
    private const val TP_OVERSAMPLE = 4

    // ITU-R BS.1770-4 style 4x polyphase Blackman-Harris windowed-sinc FIR (phases 1/4, 2/4, 3/4)
    private val TP_POLYPHASE_COEFFS: Array<DoubleArray> = Array(TP_OVERSAMPLE - 1) { pIdx ->
        val frac = (pIdx + 1).toDouble() / TP_OVERSAMPLE.toDouble()
        val fc = 0.48 // flat passband well past fs/4 with minimal ripple
        val coeffs = DoubleArray(TP_TAPS)
        val center = TP_TAPS / 2 - 1
        val halfSpan = TP_TAPS * 0.5
        var sum = 0.0
        for (t in 0 until TP_TAPS) {
            val x = (t - center) - frac
            val sinc = if (abs(x) < 1e-12) 2.0 * fc else sin(2.0 * PI * fc * x) / (PI * x)
            val u = ((x + halfSpan) / TP_TAPS.toDouble()).coerceIn(0.0, 1.0)
            val blackmanHarris = 0.35875 -
                0.48829 * cos(2.0 * PI * u) +
                0.14128 * cos(4.0 * PI * u) -
                0.01168 * cos(6.0 * PI * u)
            val c = sinc * blackmanHarris
            coeffs[t] = c
            sum += c
        }
        val invSum = if (abs(sum) > 1e-12) 1.0 / sum else 1.0
        for (t in 0 until TP_TAPS) coeffs[t] *= invSum
        coeffs
    }

    fun analyzeWav(
        wavFile: File,
        originalFile: File = wavFile,
        containerInfo: AudioContainerInfo? = null,
        silenceThresholdDb: Double = -48.0,
        silenceMinDurationMs: Int = 350,
        isLossyDecoded: Boolean = false,
        chunkFrames: Int = 2048,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): AnalysisResult {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        var samplePeak = 0.0
        var truePeak = 0.0
        var sumSq = 0.0
        var sampleCountTotal = 0L
        var sumSamples = 0.0
        var clippingSamples = 0L
        var clippingEvents = 0
        val inClip = BooleanArray(ch)

        // Stereo correlation accumulators
        var sumLR = 0.0
        var sumL2 = 0.0
        var sumR2 = 0.0

        // 4x polyphase windowed-sinc FIR true-peak history ring buffer per channel
        val tpHist = Array(ch) { DoubleArray(TP_TAPS) }
        var tpWritePos = 0

        // K-weighting filters per channel
        val kw1 = Array(ch) { BiquadFilter.kWeightStage1(sr) }
        val kw2 = Array(ch) { BiquadFilter.kWeightStage2(sr) }

        // 100 ms gating blocks for ITU-R BS.1770-4
        val blockFrames = (sr * 0.1).toInt().coerceAtLeast(160)
        var blockEnergy = 0.0
        var blockFill = 0
        val blockEnergies = ArrayList<Double>(256)

        // Silence detection
        val silenceThresholdLin = FftProcessor.dbToLinear(silenceThresholdDb)
        val silenceMinFrames = (sr.toLong() * silenceMinDurationMs.toLong()) / 1000L
        var silenceStartFrame = -1L
        val silenceRegions = mutableListOf<SilenceRegion>()

        // Waveform preview (96 bins)
        val waveformPeaks = FloatArray(WAVEFORM_BINS)
        val framesPerBin = (totalFrames.toDouble() / WAVEFORM_BINS.toDouble()).coerceAtLeast(1.0)

        // FFT spectrum accumulation (max ~48 evenly spaced frames for low RAM & fast CPU)
        val fftFrame = DoubleArray(FFT_SIZE)
        var fftFill = 0
        var fftFrameCount = 0
        val fftStride = maxOf(1L, totalFrames / 40L)
        var nextFftFrame = 0L
        val bandPowerSums = DoubleArray(10)
        val bandCounts = IntArray(10)
        for (k in 1 until FFT_SIZE / 2) {
            val freq = k.toDouble() * sr.toDouble() / FFT_SIZE.toDouble()
            val b = FftProcessor.bandIndexForFrequency(freq)
            if (b in 0..9) bandCounts[b]++
        }

        WavCodec.streamFrames(wavFile, chunkFrames = chunkFrames) { _, interleaved, framesRead, framesOffset ->
            if (isCancelled()) throw InterruptedException("Analysis canceled")

            for (f in 0 until framesRead) {
                val frameIndex = framesOffset + f
                var frameMaxAbs = 0.0
                var kWeightedFrameSq = 0.0
                var monoSum = 0.0

                for (c in 0 until ch) {
                    val s = interleaved[f * ch + c]
                    val absS = abs(s)
                    if (absS > samplePeak) samplePeak = absS
                    if (absS > frameMaxAbs) frameMaxAbs = absS
                    sumSq += s * s
                    sumSamples += s
                    sampleCountTotal++
                    monoSum += s

                    if (absS >= CLIP_THRESHOLD) {
                        clippingSamples++
                        if (!inClip[c]) {
                            clippingEvents++
                            inClip[c] = true
                        }
                    } else {
                        inClip[c] = false
                    }

                    // 4x oversampled polyphase windowed-sinc FIR True Peak
                    val hist = tpHist[c]
                    hist[tpWritePos] = s
                    if (frameIndex >= TP_TAPS - 1) {
                        for (pIdx in 0 until TP_OVERSAMPLE - 1) {
                            val coeffs = TP_POLYPHASE_COEFFS[pIdx]
                            var acc = 0.0
                            var idx = (tpWritePos + 1) % TP_TAPS
                            for (t in 0 until TP_TAPS) {
                                acc += hist[idx] * coeffs[t]
                                idx++
                                if (idx == TP_TAPS) idx = 0
                            }
                            val a = abs(acc)
                            if (a > truePeak) truePeak = a
                        }
                    }

                    // ITU-R BS.1770-4 K-weighting
                    val kw = kw2[c].process(kw1[c].process(s))
                    kWeightedFrameSq += kw * kw
                }
                tpWritePos = (tpWritePos + 1) % TP_TAPS

                if (ch >= 2) {
                    val l = interleaved[f * ch]
                    val r = interleaved[f * ch + 1]
                    sumLR += l * r
                    sumL2 += l * l
                    sumR2 += r * r
                }

                // Waveform bin
                val bin = (frameIndex.toDouble() / framesPerBin).toInt().coerceIn(0, WAVEFORM_BINS - 1)
                if (frameMaxAbs > waveformPeaks[bin]) waveformPeaks[bin] = frameMaxAbs.toFloat()

                // Silence tracking
                if (frameMaxAbs <= silenceThresholdLin) {
                    if (silenceStartFrame < 0L) silenceStartFrame = frameIndex
                } else {
                    if (silenceStartFrame >= 0L) {
                        val len = frameIndex - silenceStartFrame
                        if (len >= silenceMinFrames) {
                            val startMs = (silenceStartFrame * 1000L) / sr
                            val endMs = (frameIndex * 1000L) / sr
                            silenceRegions.add(SilenceRegion(startMs, endMs, endMs - startMs))
                        }
                        silenceStartFrame = -1L
                    }
                }

                // Loudness 100 ms energy block
                blockEnergy += kWeightedFrameSq
                blockFill++
                if (blockFill >= blockFrames) {
                    blockEnergies.add(blockEnergy / blockFill.toDouble())
                    blockEnergy = 0.0
                    blockFill = 0
                }

                // Periodic FFT frame
                val mono = monoSum / ch.toDouble()
                if (fftFill > 0) {
                    fftFrame[fftFill++] = mono
                    if (fftFill >= FFT_SIZE) {
                        accumulateFft(fftFrame, sr, bandPowerSums)
                        fftFrameCount++
                        fftFill = 0
                        nextFftFrame = frameIndex + fftStride
                    }
                } else if (frameIndex >= nextFftFrame) {
                    fftFrame[0] = mono
                    fftFill = 1
                }
            }
            onProgress((framesOffset + framesRead).toFloat() / totalFrames.toFloat())
            true
        }

        // Flush tail silence
        if (silenceStartFrame >= 0L) {
            val len = header.totalFrames - silenceStartFrame
            if (len >= silenceMinFrames) {
                val startMs = (silenceStartFrame * 1000L) / sr
                val endMs = (header.totalFrames * 1000L) / sr
                silenceRegions.add(SilenceRegion(startMs, endMs, endMs - startMs))
            }
        }
        // Flush tail loudness block if significant
        if (blockFill >= blockFrames / 2) {
            blockEnergies.add(blockEnergy / blockFill.toDouble())
        }

        val rmsLinear = if (sampleCountTotal > 0) sqrt(sumSq / sampleCountTotal.toDouble()) else 0.0
        val dcLinear = if (sampleCountTotal > 0) sumSamples / sampleCountTotal.toDouble() else 0.0
        val samplePeakDb = FftProcessor.linearToDb(samplePeak)
        val truePeakDb = FftProcessor.linearToDb(truePeak.coerceAtLeast(samplePeak))
        val rmsDb = FftProcessor.linearToDb(rmsLinear)
        val dcDb = FftProcessor.linearToDb(abs(dcLinear))
        val crestDb = (samplePeakDb - rmsDb).coerceAtLeast(0.0)

        val stereoCorrelation = if (ch >= 2 && sumL2 > 1e-12 && sumR2 > 1e-12) {
            (sumLR / sqrt(sumL2 * sumR2)).coerceIn(-1.0, 1.0)
        } else 1.0
        val stereoBalanceDb = if (ch >= 2 && (sumL2 > 1e-12 || sumR2 > 1e-12)) {
            (10.0 * log10((sumR2.coerceAtLeast(1e-12)) / (sumL2.coerceAtLeast(1e-12)))).coerceIn(-60.0, 60.0)
        } else 0.0

        // ITU-R BS.1770-4 gated loudness over 400 ms sliding windows (step 100 ms)
        val lufsStats = computeLufs(blockEnergies)
        val spectrumBandsDb = FftProcessor.computeOctaveBandsDb(bandPowerSums, bandCounts, fftFrameCount)

        // Normalize waveform peak slightly for visual clarity while preserving relative shape
        val maxBin = waveformPeaks.maxOrNull()?.takeIf { it > 0.001f } ?: 1f
        val normWave = waveformPeaks.map { (it / maxBin).coerceIn(0f, 1f) }

        val sha256 = PathSecurity.sha256(originalFile)
        val totalSilenceMs = silenceRegions.sumOf { it.durationMs }

        val issues = mutableListOf<String>()
        if (clippingSamples > 0) issues.add("Clipping detected: $clippingSamples samples ($clippingEvents events)")
        if (truePeakDb > -0.3) issues.add("True Peak hot (${formatDb(truePeakDb)} dBTP): inter-sample distortion risk")
        if (abs(dcLinear) > 0.005) issues.add("DC offset present (${formatDb(dcDb)} dBFS)")
        if (lufsStats.integrated > -9.0) issues.add("Very loud master (${formatDb(lufsStats.integrated)} LUFS): low headroom")
        if (lufsStats.integrated < -24.0 && rmsDb > -70.0) issues.add("Quiet program level (${formatDb(lufsStats.integrated)} LUFS)")
        if (stereoCorrelation < 0.0) issues.add("Negative stereo phase correlation (${"%.2f".format(stereoCorrelation)})")
        if (silenceRegions.isNotEmpty()) issues.add("${silenceRegions.size} silence region(s) totaling ${totalSilenceMs} ms")
        if (fftFrameCount > 0 && spectrumBandsDb.size == 10) {
            val activeBands = spectrumBandsDb.filter { it > -65.0 }
            if (activeBands.size >= 4) {
                val avgDb = activeBands.average()
                val maxIdx = spectrumBandsDb.indices.maxByOrNull { spectrumBandsDb[it] } ?: -1
                if (maxIdx >= 0 && spectrumBandsDb[maxIdx] - avgDb > 12.0) {
                    val bandLabels = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
                    issues.add("Spectral prominence around ${bandLabels[maxIdx]} (+${"%.1f".format(spectrumBandsDb[maxIdx] - avgDb)} dB vs mean)")
                }
            }
        }
        if (issues.isEmpty()) issues.add("Nominal technical profile — no critical defects detected")

        val formatName = containerInfo?.format ?: "WAV"
        val codecName = containerInfo?.codec ?: if (header.audioFormat == 3) "IEEE Float ${header.bitsPerSample}-bit" else "PCM ${header.bitsPerSample}-bit"
        val bitrate = containerInfo?.bitrateKbps?.takeIf { it > 0 } ?: header.bitrateKbps

        return AnalysisResult(
            fileName = originalFile.name,
            filePath = originalFile.absolutePath,
            format = formatName,
            codec = codecName,
            containerDetails = if (isLossyDecoded) "Decoded to temp PCM via MediaCodec for DSP" else "Direct RIFF/WAVE PCM stream",
            durationMs = header.durationMs,
            sampleRate = sr,
            bitDepth = containerInfo?.bitDepth ?: header.bitsPerSample,
            channels = ch,
            bitrateKbps = bitrate,
            sizeBytes = originalFile.length(),
            samplePeakDbfs = samplePeakDb,
            truePeakDbtp = truePeakDb,
            rmsDbfs = rmsDb,
            lufsIntegrated = lufsStats.integrated,
            lufsShortTermMax = lufsStats.shortTermMax,
            loudnessRangeLu = lufsStats.lra,
            crestFactorDb = crestDb,
            dcOffsetDb = dcDb,
            dcOffsetLinear = dcLinear,
            stereoCorrelation = stereoCorrelation,
            clippingSamples = clippingSamples,
            clippingEvents = clippingEvents,
            silenceRegions = silenceRegions.take(24),
            totalSilenceMs = totalSilenceMs,
            spectrumBandsDb = spectrumBandsDb,
            waveformPeaks = normWave,
            sha256 = sha256,
            issues = issues,
            isLossyDecoded = isLossyDecoded,
            lufsMomentaryMax = lufsStats.momentaryMax,
            stereoBalanceDb = stereoBalanceDb
        )
    }

    private fun accumulateFft(frame: DoubleArray, sampleRate: Int, bandPowerSums: DoubleArray) {
        val mag = FftProcessor.magnitudeSpectrum(frame)
        val n = frame.size
        for (k in 1 until mag.size) {
            val freq = k.toDouble() * sampleRate.toDouble() / n.toDouble()
            val band = FftProcessor.bandIndexForFrequency(freq)
            if (band in 0..9) {
                bandPowerSums[band] += mag[k] * mag[k]
            }
        }
    }

    private data class LufsStats(
        val integrated: Double,
        val momentaryMax: Double,
        val shortTermMax: Double,
        val lra: Double
    )

    private fun computeLufs(blocks100ms: List<Double>): LufsStats {
        if (blocks100ms.isEmpty()) return LufsStats(-70.0, -70.0, -70.0, 0.0)

        // Momentary 400 ms blocks (4 x 100 ms, step 100 ms)
        val momentaryEnergies = if (blocks100ms.size >= 4) {
            val list = ArrayList<Double>(blocks100ms.size - 3)
            for (i in 0..blocks100ms.size - 4) {
                list.add((blocks100ms[i] + blocks100ms[i + 1] + blocks100ms[i + 2] + blocks100ms[i + 3]) / 4.0)
            }
            list
        } else {
            listOf(blocks100ms.average())
        }

        val toLufs = { e: Double -> if (e > 1e-12) -0.691 + 10.0 * log10(e) else -70.0 }
        val momentaryMax = momentaryEnergies.maxOrNull()?.let(toLufs) ?: -70.0

        // Absolute gate: -70 LUFS (BS.1770-4 / EBU R128)
        val absGated = momentaryEnergies.filter { toLufs(it) >= -70.0 }
        if (absGated.isEmpty()) return LufsStats(-70.0, -70.0, -70.0, 0.0)

        val absMeanLufs = toLufs(absGated.average())
        val relThreshold = absMeanLufs - 10.0
        val relGated = absGated.filter { toLufs(it) >= relThreshold }
        val integrated = if (relGated.isNotEmpty()) toLufs(relGated.average()) else absMeanLufs

        // Short-term 3 s blocks (30 x 100 ms, step 100 ms)
        val shortTermEnergies = if (blocks100ms.size >= 30) {
            val list = ArrayList<Double>(blocks100ms.size - 29)
            for (i in 0..blocks100ms.size - 30) {
                var sum = 0.0
                for (j in 0 until 30) sum += blocks100ms[i + j]
                list.add(sum / 30.0)
            }
            list
        } else {
            momentaryEnergies
        }
        val shortTermMax = shortTermEnergies.maxOrNull()?.let(toLufs) ?: integrated

        // EBU Tech 3342 Loudness Range (LRA):
        // 1) Absolute gate -70 LUFS on 3 s short-term energies
        // 2) Relative gate -20 LU below ungated (abs-gated) average power
        // 3) Difference between interpolated 95th and 10th percentiles
        val stAbsGated = shortTermEnergies.filter { toLufs(it) >= -70.0 }
        val lra = if (stAbsGated.size >= 2) {
            val stMeanPowerLufs = toLufs(stAbsGated.average())
            val lraRelThreshold = stMeanPowerLufs - 20.0
            val lraRelGated = stAbsGated.map(toLufs).filter { it >= lraRelThreshold }.sorted()
            if (lraRelGated.size >= 2) {
                val p10 = percentileLinear(lraRelGated, 0.10)
                val p95 = percentileLinear(lraRelGated, 0.95)
                (p95 - p10).coerceAtLeast(0.0)
            } else 0.0
        } else 0.0

        return LufsStats(
            integrated = integrated.coerceIn(-70.0, 0.0),
            momentaryMax = momentaryMax.coerceIn(-70.0, 0.0),
            shortTermMax = shortTermMax.coerceIn(-70.0, 0.0),
            lra = lra.coerceIn(0.0, 40.0)
        )
    }

    private fun percentileLinear(sorted: List<Double>, fraction: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val pos = fraction.coerceIn(0.0, 1.0) * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = (lo + 1).coerceAtMost(sorted.lastIndex)
        val w = pos - lo
        return sorted[lo] * (1.0 - w) + sorted[hi] * w
    }

    private fun formatDb(db: Double): String = "%.1f".format(db)
}
