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
 * - Short-term max LUFS (3 s sliding) & Loudness Range (LRA, 10th-95th percentile)
 * - 4x oversampled True Peak (Catmull-Rom cubic interpolation) in dBTP
 * - Sample Peak dBFS, RMS dBFS, Crest Factor, DC offset, Stereo phase correlation
 * - Clipping sample/event detection, Silence region detection
 * - 10-band octave FFT spectrum (31.5 Hz – 16 kHz) & 96-bin waveform preview
 * - Streaming SHA-256 integrity hash
 */
object AudioAnalyzer {

    private const val FFT_SIZE = 1024
    private const val WAVEFORM_BINS = 96
    private const val CLIP_THRESHOLD = 0.9990 // ~ -0.0087 dBFS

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

        // Catmull-Rom 4x true-peak history per channel (up to 8 channels)
        val h0 = DoubleArray(ch)
        val h1 = DoubleArray(ch)
        val h2 = DoubleArray(ch)
        val h3 = DoubleArray(ch)

        val kw1 = Array(ch) { BiquadFilter.kWeightStage1(sr) }
        val kw2 = Array(ch) { BiquadFilter.kWeightStage2(sr) }
        val chWeights = DoubleArray(ch) { c -> WindowedSincResampler.bs1770ChannelWeight(c, ch) }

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

        // FFT spectrum accumulation (adaptive coverage up to ~96 evenly spaced frames)
        val fftFrame = DoubleArray(FFT_SIZE)
        var fftFill = 0
        var fftFrameCount = 0
        val targetFftFrames = if (chunkFrames >= 2048) 96L else 48L
        val fftStride = maxOf(1L, totalFrames / targetFftFrames)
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

                    // 4x oversampled Catmull-Rom True Peak
                    h0[c] = h1[c]; h1[c] = h2[c]; h2[c] = h3[c]; h3[c] = s
                    val p0 = h0[c]; val p1 = h1[c]; val p2 = h2[c]; val p3 = h3[c]
                    if (abs(p1) > truePeak) truePeak = abs(p1)
                    if (frameIndex >= 3) {
                        for (sub in 1..3) {
                            val t = sub * 0.25
                            val t2 = t * t
                            val t3 = t2 * t
                            val interp = 0.5 * (
                                (2.0 * p1) +
                                    (-p0 + p2) * t +
                                    (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2 +
                                    (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3
                                )
                            val a = abs(interp)
                            if (a > truePeak) truePeak = a
                        }
                    }

                    val kw = kw2[c].process(kw1[c].process(s))
                    kWeightedFrameSq += chWeights[c] * kw * kw
                }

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
            isLossyDecoded = isLossyDecoded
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
        val shortTermMax: Double,
        val lra: Double
    )

    private fun computeLufs(blocks100ms: List<Double>): LufsStats {
        if (blocks100ms.isEmpty()) return LufsStats(-70.0, -70.0, 0.0)

        // Momentary 400 ms blocks (4 x 100 ms)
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

        // Absolute gate: -70 LUFS
        val absGated = momentaryEnergies.filter { toLufs(it) >= -70.0 }
        if (absGated.isEmpty()) return LufsStats(-70.0, -70.0, 0.0)

        val absMeanLufs = toLufs(absGated.average())
        val relThreshold = absMeanLufs - 10.0
        val relGated = absGated.filter { toLufs(it) >= relThreshold }
        val integrated = if (relGated.isNotEmpty()) toLufs(relGated.average()) else absMeanLufs

        // Short-term 3 s blocks (30 x 100 ms)
        val shortTermLufs = if (blocks100ms.size >= 30) {
            val list = ArrayList<Double>(blocks100ms.size - 29)
            for (i in 0..blocks100ms.size - 30) {
                var sum = 0.0
                for (j in 0 until 30) sum += blocks100ms[i + j]
                list.add(toLufs(sum / 30.0))
            }
            list
        } else {
            momentaryEnergies.map { toLufs(it) }
        }
        val shortTermMax = shortTermLufs.maxOrNull() ?: integrated

        // Loudness Range per EBU Tech 3342 (-70 LUFS abs gate + -20 LU relative gate)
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
        val lraAbsGated = shortTermEnergies.filter { toLufs(it) >= -70.0 }
        val lraCandidates = if (lraAbsGated.isNotEmpty()) {
            val relGateLufs = toLufs(lraAbsGated.average()) - 20.0
            lraAbsGated.map { toLufs(it) }.filter { it >= relGateLufs }.sorted()
        } else {
            emptyList()
        }
        val lra = if (lraCandidates.size >= 2) {
            val p10 = lraCandidates[((lraCandidates.size - 1) * 0.10).roundToInt().coerceIn(0, lraCandidates.lastIndex)]
            val p95 = lraCandidates[((lraCandidates.size - 1) * 0.95).roundToInt().coerceIn(0, lraCandidates.lastIndex)]
            (p95 - p10).coerceAtLeast(0.0)
        } else {
            0.0
        }

        return LufsStats(
            integrated = integrated.coerceIn(-70.0, 0.0),
            shortTermMax = shortTermMax.coerceIn(-70.0, 0.0),
            lra = lra.coerceIn(0.0, 40.0)
        )
    }

    private fun formatDb(db: Double): String = "%.1f".format(db)
}
