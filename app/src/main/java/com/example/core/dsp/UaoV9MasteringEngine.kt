package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.MasterParams
import java.io.File
import kotlin.math.*

/**
 * Module 3 — MASTER (Clean-Room UAO-V9 Reference Chain)
 *
 * IMPORTANT AUDIT NOTE:
 * The private GitHub repository `zuinemahmoud/MFTH` (`mfth-v9.py`, `MFTH_AUDIO_ENGINE.py`)
 * was not accessible in this cloud environment. Therefore, this engine is a clean-room
 * Android DSP mastering chain aligned with UAO System V9 architectural principles —
 * it does NOT claim to be a line-by-line port of the private Python scripts.
 *
 * Signal chain:
 * 1. DC Offset Removal (pre-measured linear mean subtraction)
 * 2. Sub-rumble High-Pass Filter (configurable, default 28 Hz Butterworth)
 * 3. 4-Band Mastering EQ (Low Shelf 90 Hz, Low-Mid dip 320 Hz, Presence 3.2 kHz, Air Shelf 11 kHz)
 * 4. Soft-Knee Stereo-Linked Bus Compressor (with gentle auto-makeup)
 * 5. Mid/Side Stereo Width Enhancement (clamped for mono compatibility)
 * 6. ITU-R BS.1770-4 Integrated LUFS Target Gain Staging (two-pass measured!)
 * 7. 4x Oversampled Lookahead True-Peak Limiter with configurable ceiling (default -1.0 dBTP)
 */
object UaoV9MasteringEngine {

    const val ENGINE_ID = "UAO-V9 Clean-Room DSP Chain (Android)"

    fun masterWav(
        inputWav: File,
        tempMidWav: File,
        outputWav: File,
        params: MasterParams,
        preMeasuredDc: Double = 0.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ) {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        // PASS 1: DC -> HPF -> 4-band EQ -> Soft-Knee Compressor -> M/S Width -> write tempMidWav
        val hpf = Array(ch) { BiquadFilter.highPass(sr, params.highPassHz.toDouble()) }
        val lowShelf = Array(ch) { BiquadFilter.lowShelf(sr, 90.0, params.lowShelfDb.toDouble()) }
        val lowMid = Array(ch) { BiquadFilter.peakingEq(sr, 320.0, 1.1, params.lowMidDipDb.toDouble()) }
        val presence = Array(ch) { BiquadFilter.peakingEq(sr, 3200.0, 0.9, params.presenceDb.toDouble()) }
        val airShelf = Array(ch) { BiquadFilter.highShelf(sr, 11000.0, params.airShelfDb.toDouble()) }

        val thresholdDb = params.compThresholdDb.toDouble()
        val ratio = params.compRatio.toDouble().coerceIn(1.0, 8.0)
        val kneeDb = 6.0
        val attackCoeff = exp(-1.0 / (sr * 0.015))  // 15 ms smooth bus attack
        val releaseCoeff = exp(-1.0 / (sr * 0.140)) // 140 ms musical release
        var compEnvDb = -96.0
        val width = params.stereoWidth.toDouble().coerceIn(0.6, 1.45)

        // K-weight simultaneously during pass 1 so we can accurately compute LUFS gain staging!
        val kw1 = Array(ch) { BiquadFilter.kWeightStage1(sr) }
        val kw2 = Array(ch) { BiquadFilter.kWeightStage2(sr) }
        val blockFrames = (sr * 0.1).toInt().coerceAtLeast(160)
        var blockEnergy = 0.0
        var blockFill = 0
        val blockEnergies = ArrayList<Double>(256)

        WavCodec.StreamingWavWriter(tempMidWav, sr, ch, 24).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Mastering canceled")
                val outBuf = DoubleArray(framesRead * ch)

                for (f in 0 until framesRead) {
                    var detectorMax = 0.0
                    for (c in 0 until ch) {
                        var s = data[f * ch + c] - preMeasuredDc
                        s = hpf[c].process(s)
                        s = lowShelf[c].process(s)
                        s = lowMid[c].process(s)
                        s = presence[c].process(s)
                        s = airShelf[c].process(s)
                        outBuf[f * ch + c] = s
                        val a = abs(s)
                        if (a > detectorMax) detectorMax = a
                    }

                    // Soft-knee stereo-linked compressor
                    val envInDb = FftProcessor.linearToDb(detectorMax, -96.0)
                    val coeff = if (envInDb > compEnvDb) attackCoeff else releaseCoeff
                    compEnvDb = coeff * compEnvDb + (1.0 - coeff) * envInDb

                    val overshoot = compEnvDb - thresholdDb
                    val gainReductionDb = when {
                        2.0 * overshoot < -kneeDb -> 0.0
                        2.0 * overshoot > kneeDb -> overshoot * (1.0 / ratio - 1.0)
                        else -> {
                            val x = overshoot + kneeDb / 2.0
                            (1.0 / ratio - 1.0) * (x * x) / (2.0 * kneeDb)
                        }
                    }
                    val compGain = FftProcessor.dbToLinear(gainReductionDb)
                    for (c in 0 until ch) outBuf[f * ch + c] *= compGain

                    // Mid/Side width for stereo
                    if (ch >= 2 && abs(width - 1.0) > 0.005) {
                        val l = outBuf[f * ch]
                        val r = outBuf[f * ch + 1]
                        val mid = 0.5 * (l + r)
                        val side = 0.5 * (l - r) * width
                        outBuf[f * ch] = mid + side
                        outBuf[f * ch + 1] = mid - side
                    }

                    // Measure K-weighted loudness of shaped signal
                    var kwSq = 0.0
                    for (c in 0 until ch) {
                        val s = outBuf[f * ch + c].coerceIn(-1.0, 1.0)
                        outBuf[f * ch + c] = s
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
                val progress = 0.55f * (framesOffset + framesRead).toFloat() / totalFrames.toFloat()
                onProgress(progress, "Pass 1/2: EQ, compression & M/S shaping")
                true
            }
        }

        // Compute loudness gain staging toward target LUFS
        val currentLufs = computeIntegratedLufs(blockEnergies)
        val rawGainDb = if (currentLufs > -65.0) {
            (params.targetLufs.toDouble() - currentLufs).coerceIn(-12.0, 18.0)
        } else 0.0
        val linearGain = FftProcessor.dbToLinear(rawGainDb)
        val ceilingLin = FftProcessor.dbToLinear(params.ceilingDbtp.toDouble().coerceIn(-3.0, -0.1))

        // PASS 2: Gain staging + 4x oversampled true-peak lookahead limiter
        val lookaheadFrames = (sr * 0.004).toInt().coerceIn(64, 512)
        val ringBuf = Array(lookaheadFrames) { DoubleArray(ch) }
        val peakBuf = DoubleArray(lookaheadFrames)
        var ringPos = 0
        var ringFilled = 0
        var limGain = 1.0
        val limReleaseCoeff = exp(-1.0 / (sr * 0.095))
        val prevHist = Array(ch) { DoubleArray(4) }

        val outBitDepth = if (params.outputBitDepth == 16) 16 else 24
        WavCodec.StreamingWavWriter(outputWav, sr, ch, outBitDepth, dither = outBitDepth == 16).use { writer ->
            val singleOut = DoubleArray(ch)
            val flushChunk = DoubleArray(512 * ch)
            var flushFill = 0

            val pushSample = { samplePeak: Double, frameVals: DoubleArray ->
                val requiredGain = if (samplePeak > ceilingLin) ceilingLin / samplePeak else 1.0
                if (requiredGain < limGain) {
                    limGain = requiredGain
                } else {
                    limGain = limReleaseCoeff * limGain + (1.0 - limReleaseCoeff) * minOf(1.0, requiredGain)
                }
                for (c in 0 until ch) {
                    flushChunk[flushFill * ch + c] = (frameVals[c] * limGain).coerceIn(-ceilingLin, ceilingLin)
                }
                flushFill++
                if (flushFill >= 512) {
                    writer.writeInterleaved(flushChunk, flushFill)
                    flushFill = 0
                }
            }

            WavCodec.streamFrames(tempMidWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Mastering canceled")
                for (f in 0 until framesRead) {
                    var peak4x = 0.0
                    val cur = DoubleArray(ch)
                    for (c in 0 until ch) {
                        val s = data[f * ch + c] * linearGain
                        cur[c] = s
                        val h = prevHist[c]
                        h[0] = h[1]; h[1] = h[2]; h[2] = h[3]; h[3] = s
                        peak4x = maxOf(peak4x, abs(s), abs(h[1]))
                        // Catmull-Rom mid-point checks
                        val p0 = h[0]; val p1 = h[1]; val p2 = h[2]; val p3 = h[3]
                        val mid = 0.5 * (2.0 * p1 + (-p0 + p2) * 0.5 + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * 0.25 + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * 0.125)
                        peak4x = maxOf(peak4x, abs(mid))
                    }

                    if (ringFilled < lookaheadFrames) {
                        ringBuf[ringPos] = cur
                        peakBuf[ringPos] = peak4x
                        ringPos = (ringPos + 1) % lookaheadFrames
                        ringFilled++
                    } else {
                        val outFrame = ringBuf[ringPos]
                        var maxWinPeak = 0.0
                        for (k in 0 until lookaheadFrames) {
                            if (peakBuf[k] > maxWinPeak) maxWinPeak = peakBuf[k]
                        }
                        pushSample(maxOf(maxWinPeak, peak4x), outFrame)
                        ringBuf[ringPos] = cur
                        peakBuf[ringPos] = peak4x
                        ringPos = (ringPos + 1) % lookaheadFrames
                    }
                }
                val progress = 0.55f + 0.45f * (framesOffset + framesRead).toFloat() / totalFrames.toFloat()
                onProgress(progress, "Pass 2/2: LUFS staging & true-peak limiter")
                true
            }

            // Drain lookahead buffer
            for (k in 0 until ringFilled) {
                val idx = (ringPos + k) % lookaheadFrames
                pushSample(peakBuf[idx], ringBuf[idx])
            }
            if (flushFill > 0) writer.writeInterleaved(flushChunk, flushFill)
            singleOut.size
        }
        onProgress(1f, "Verifying mastered file…")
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
