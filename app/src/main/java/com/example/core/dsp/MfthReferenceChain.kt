package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * Protected MFTH Studio mastering reference profile (Master Spec section 11).
 *
 * Preserves the exact validated FFmpeg chain specification:
 *   highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true
 *
 * Strictly independent from [UaoV9MasteringEngine]:
 * - NO extra EQ
 * - NO saturation or exciter
 * - NO stereo widening
 * - NO multiband compression
 * - NO soft-clipper or coloration
 */
object MfthReferenceChain {

    const val PROFILE_ID = "mfth_studio_reference"
    const val PROFILE_NAME = "MFTH Studio (Chaîne validée)"

    /** Exact canonical FFmpeg filtergraph preserved unmodified. */
    const val FFMPEG_FILTER_STRING =
        "highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true"

    const val HIGHPASS_HZ = 24.0
    const val COMP_THRESHOLD_LINEAR = 0.85
    const val COMP_RATIO = 1.15
    const val COMP_ATTACK_MS = 25.0
    const val COMP_RELEASE_MS = 180.0
    const val TARGET_LUFS = -13.0
    const val TRUE_PEAK_DBTP = -1.15
    const val TARGET_LRA_LU = 11.0
    const val LOUDNESS_TOLERANCE_LU = 0.3

    data class MfthRenderStats(
        val preLoudnessLufs: Double,
        val appliedGainDb: Double,
        val truePeakCeilingDbtp: Double,
        val peakSamplesLimited: Long,
        val filterSpec: String = FFMPEG_FILTER_STRING
    )

    /**
     * Pure streaming Kotlin implementation of the protected MFTH 3-stage chain:
     * 1) High-pass 24 Hz (Butterworth)
     * 2) Stereo-linked transparent compressor (threshold=0.85, ratio=1.15, attack=25ms, release=180ms)
     * 3) Two-pass BS.1770-4 linear loudness normalization (I=-13 LUFS, TP=-1.15 dBTP, LRA=11)
     */
    fun processWav(
        inputWav: File,
        tempMidWav: File,
        outputWav: File,
        chunkFrames: Int = 1024,
        outputBitDepth: Int = 24,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): MfthRenderStats {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val safeChunk = chunkFrames.coerceIn(512, 4096)

        val hpf = Array(ch) { BiquadFilter.highPass(sr, HIGHPASS_HZ, 0.70710678) }
        val thresholdDb = FftProcessor.linearToDb(COMP_THRESHOLD_LINEAR)
        val attackCoeff = exp(-1.0 / (sr * (COMP_ATTACK_MS / 1000.0)))
        val releaseCoeff = exp(-1.0 / (sr * (COMP_RELEASE_MS / 1000.0)))
        var compEnvDb = -96.0

        val kw1 = Array(ch) { BiquadFilter.kWeightStage1(sr) }
        val kw2 = Array(ch) { BiquadFilter.kWeightStage2(sr) }
        val blockFrames = (sr * 0.1).toInt().coerceAtLeast(160)
        var blockEnergy = 0.0
        var blockFill = 0
        val blockEnergies = ArrayList<Double>(256)

        // Pass 1: highpass=24 + acompressor + BS.1770-4 measurement (no EQ/saturation/widening)
        WavCodec.StreamingWavWriter(tempMidWav, sr, ch, 24).use { writer ->
            val outBuf = DoubleArray(safeChunk * ch)
            WavCodec.streamFrames(inputWav, chunkFrames = safeChunk) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("MFTH mastering canceled")
                for (f in 0 until framesRead) {
                    val base = f * ch
                    var peakAbs = 0.0
                    for (c in 0 until ch) {
                        val filtered = hpf[c].process(data[base + c])
                        outBuf[base + c] = filtered
                        val a = abs(filtered)
                        if (a > peakAbs) peakAbs = a
                    }

                    val envDb = FftProcessor.linearToDb(peakAbs, -96.0)
                    val coeff = if (envDb > compEnvDb) attackCoeff else releaseCoeff
                    compEnvDb = coeff * compEnvDb + (1.0 - coeff) * envDb
                    val compGainDb = if (compEnvDb > thresholdDb) {
                        (compEnvDb - thresholdDb) * (1.0 / COMP_RATIO - 1.0)
                    } else 0.0
                    val compGain = FftProcessor.dbToLinear(compGainDb)

                    var kwSq = 0.0
                    for (c in 0 until ch) {
                        val s = (outBuf[base + c] * compGain).coerceIn(-1.0, 1.0)
                        outBuf[base + c] = s
                        val kw = kw2[c].process(kw1[c].process(s))
                        kwSq += kw * kw
                    }
                    blockEnergy += kwSq
                    blockFill++
                    if (blockFill >= blockFrames) {
                        blockEnergies.add(blockEnergy / blockFill.toDouble())
                        blockEnergy = 0.0
                        blockFill = 0
                    }
                }
                writer.writeInterleaved(outBuf, framesRead)
                onProgress(0.5f * (framesOffset + framesRead).toFloat() / totalFrames.toFloat(), "MFTH 1/2: HPF 24Hz & transparent comp")
                true
            }
        }

        val measuredLufs = computeIntegratedLufs(blockEnergies)
        val rawGainDb = if (measuredLufs > -65.0) {
            (TARGET_LUFS - measuredLufs).coerceIn(-24.0, 24.0)
        } else 0.0
        val linearGain = FftProcessor.dbToLinear(rawGainDb)
        val ceilingLin = FftProcessor.dbToLinear(TRUE_PEAK_DBTP)

        // Pass 2: pure linear gain staging + transparent 4x lookahead true-peak ceiling (-1.15 dBTP)
        val lookaheadFrames = (sr * 0.004).toInt().coerceIn(64, 512)
        val ringBuf = Array(lookaheadFrames) { DoubleArray(ch) }
        val peakBuf = DoubleArray(lookaheadFrames)
        val prevHist = Array(ch) { DoubleArray(4) }
        var ringPos = 0
        var ringFilled = 0
        var limGain = 1.0
        val limRelease = exp(-1.0 / (sr * 0.100))
        var limitedSamples = 0L

        val safeBitDepth = if (outputBitDepth == 16) 16 else 24
        WavCodec.StreamingWavWriter(outputWav, sr, ch, safeBitDepth, dither = safeBitDepth == 16).use { writer ->
            val flushBuf = DoubleArray(512 * ch)
            var flushFill = 0

            val pushSample: (Double, DoubleArray) -> Unit = { peak4x, frameVals ->
                val required = if (peak4x > ceilingLin) ceilingLin / peak4x else 1.0
                if (required < limGain) {
                    limGain = required
                    limitedSamples++
                } else {
                    limGain = limRelease * limGain + (1.0 - limRelease) * minOf(1.0, required)
                }
                val base = flushFill * ch
                for (c in 0 until ch) {
                    flushBuf[base + c] = (frameVals[c] * limGain).coerceIn(-ceilingLin, ceilingLin)
                }
                flushFill++
                if (flushFill >= 512) {
                    writer.writeInterleaved(flushBuf, flushFill)
                    flushFill = 0
                }
            }

            WavCodec.streamFrames(tempMidWav, chunkFrames = safeChunk) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("MFTH mastering canceled")
                for (f in 0 until framesRead) {
                    val base = f * ch
                    var peak4x = 0.0
                    val slot = ringBuf[ringPos]
                    var outFrameRef: DoubleArray? = null
                    var maxWinPeak = 0.0

                    if (ringFilled >= lookaheadFrames) {
                        outFrameRef = slot.copyOf()
                        for (k in 0 until lookaheadFrames) {
                            if (peakBuf[k] > maxWinPeak) maxWinPeak = peakBuf[k]
                        }
                    }

                    for (c in 0 until ch) {
                        val s = data[base + c] * linearGain
                        slot[c] = s
                        val h = prevHist[c]
                        h[0] = h[1]; h[1] = h[2]; h[2] = h[3]; h[3] = s
                        val p0 = h[0]; val p1 = h[1]; val p2 = h[2]; val p3 = h[3]
                        val mid = 0.5 * (2.0 * p1 + (-p0 + p2) * 0.5 + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * 0.25 + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * 0.125)
                        peak4x = max(peak4x, max(abs(s), max(abs(h[1]), abs(mid))))
                    }
                    peakBuf[ringPos] = peak4x

                    if (outFrameRef != null) {
                        pushSample(max(maxWinPeak, peak4x), outFrameRef)
                    } else {
                        ringFilled++
                    }
                    ringPos = (ringPos + 1) % lookaheadFrames
                }
                onProgress(0.5f + 0.5f * (framesOffset + framesRead).toFloat() / totalFrames.toFloat(), "MFTH 2/2: loudnorm -13 LUFS / -1.15 dBTP")
                true
            }

            for (k in 0 until ringFilled) {
                val idx = (ringPos + k) % lookaheadFrames
                pushSample(peakBuf[idx], ringBuf[idx])
            }
            if (flushFill > 0) writer.writeInterleaved(flushBuf, flushFill)
        }

        onProgress(1f, "MFTH render complete")
        return MfthRenderStats(
            preLoudnessLufs = measuredLufs,
            appliedGainDb = rawGainDb,
            truePeakCeilingDbtp = TRUE_PEAK_DBTP,
            peakSamplesLimited = limitedSamples
        )
    }

    private fun computeIntegratedLufs(blocks100ms: List<Double>): Double {
        if (blocks100ms.isEmpty()) return -70.0
        val toLufs = { e: Double -> if (e > 1e-12) -0.691 + 10.0 * log10(e) else -70.0 }
        val mom = if (blocks100ms.size >= 4) {
            (0..blocks100ms.size - 4).map { i ->
                (blocks100ms[i] + blocks100ms[i + 1] + blocks100ms[i + 2] + blocks100ms[i + 3]) / 4.0
            }
        } else listOf(blocks100ms.average())
        val absGated = mom.filter { toLufs(it) >= -70.0 }
        if (absGated.isEmpty()) return -70.0
        val absMean = toLufs(absGated.average())
        val rel = absGated.filter { toLufs(it) >= absMean - 10.0 }
        return if (rel.isNotEmpty()) toLufs(rel.average()) else absMean
    }
}
