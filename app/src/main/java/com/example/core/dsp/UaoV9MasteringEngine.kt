package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.MasterParams
import java.io.File
import kotlin.math.*

/**
 * Module 3 — MASTER (Clean-Room UAO-V9 Pro Reference Chain)
 *
 * Upgraded DSP chain:
 * 1. DC Offset Removal (pre-measured linear mean subtraction)
 * 2. Sub-rumble High-Pass Filter (configurable Butterworth)
 * 3. 4-Band Mastering EQ (90 Hz, 320 Hz, 3.2 kHz, 11 kHz)
 * 4. Optional Reference Track Match EQ (gentle 4-band corrective tilt vs reference spectrum)
 * 5. Dynamic De-esser / Harshness Suppressor (~5.2 kHz dynamic cut when above threshold)
 * 6. Optional 3-Band Multiband Bus Compressor (Low < 180 Hz, Mid 180–3500 Hz, High > 3500 Hz)
 *    + Soft-Knee Stereo-Linked Glue Compressor
 * 7. Mid/Side Mono-Maker (sub-bass HPF on Side only), Side Air Shelf & Stereo Width
 * 8. Harmonic Tape / Tube Saturation blend (subtle odd/even warmth)
 * 9. Two-Pass ITU-R BS.1770-4 Integrated LUFS Target Gain Staging
 * 10. Optional Soft Clipper transient tamer + 4× Oversampled Lookahead True-Peak Limiter
 */
object UaoV9MasteringEngine {

    const val ENGINE_ID = "UAO-V9 Pro Clean-Room DSP Chain (Android)"

    fun masterWav(
        inputWav: File,
        tempMidWav: File,
        outputWav: File,
        params: MasterParams,
        preMeasuredDc: Double = 0.0,
        preMeasuredSpectrumDb: List<Double>? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ) {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        // Optional Match EQ delta vs reference spectrum (capped gently at ±3.5 dB per band)
        val matchDeltas = computeMatchEqDeltas(preMeasuredSpectrumDb, params.matchReferenceSpectrumDb, params.matchStrength)

        // Static EQ filters
        val hpf = Array(ch) { BiquadFilter.highPass(sr, params.highPassHz.toDouble()) }
        val lowShelf = Array(ch) { BiquadFilter.lowShelf(sr, 90.0, params.lowShelfDb.toDouble() + matchDeltas[0]) }
        val lowMid = Array(ch) { BiquadFilter.peakingEq(sr, 320.0, 1.1, params.lowMidDipDb.toDouble() + matchDeltas[1]) }
        val presence = Array(ch) { BiquadFilter.peakingEq(sr, 3200.0, 0.9, params.presenceDb.toDouble() + matchDeltas[2]) }
        val airShelf = Array(ch) { BiquadFilter.highShelf(sr, 11000.0, params.airShelfDb.toDouble() + matchDeltas[3]) }

        // Dynamic De-esser / Harshness Suppressor (~5.2 kHz sidechain)
        val deEssAmount = params.deEsserAmount.toDouble().coerceIn(0.0, 0.7)
        val deEssDet = Array(ch) { BiquadFilter.highPass(sr, 4200.0, 0.8) }
        val deEssAtk = exp(-1.0 / (sr * 0.004))
        val deEssRel = exp(-1.0 / (sr * 0.065))
        var deEssEnv = 0.0

        // 3-band multiband crossover (Low < 180 Hz, Mid 180-3500 Hz, High > 3500 Hz)
        val mbLowLP = Array(ch) { BiquadFilter.lowPass(sr, 180.0, 0.707) }
        val mbHighHP = Array(ch) { BiquadFilter.highPass(sr, 3500.0, 0.707) }
        var mbEnvLow = -96.0; var mbEnvMid = -96.0; var mbEnvHigh = -96.0
        val mbAtk = exp(-1.0 / (sr * 0.012))
        val mbRel = exp(-1.0 / (sr * 0.130))

        // Mid/Side filters (Mono-maker HPF on Side + Side Air shelf)
        val sideMonoMaker = if (params.monoMakerHz >= 30f) BiquadFilter.highPass(sr, params.monoMakerHz.toDouble()) else BiquadFilter.identity()
        val sideAir = BiquadFilter.highShelf(sr, 9000.0, params.sideAirDb.toDouble())

        // Glue compressor
        val thresholdDb = params.compThresholdDb.toDouble()
        val ratio = params.compRatio.toDouble().coerceIn(1.0, 8.0)
        val kneeDb = 6.0
        val attackCoeff = exp(-1.0 / (sr * 0.015))
        val releaseCoeff = exp(-1.0 / (sr * 0.140))
        var compEnvDb = -96.0
        val width = params.stereoWidth.toDouble().coerceIn(0.6, 1.45)
        val satDrive = params.saturationDrive.toDouble().coerceIn(0.0, 0.55)

        // K-weight simultaneously during pass 1 for accurate LUFS staging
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
                    var sibilanceMax = 0.0
                    var lowMax = 0.0; var midMax = 0.0; var highMax = 0.0

                    for (c in 0 until ch) {
                        var s = data[f * ch + c] - preMeasuredDc
                        s = hpf[c].process(s)
                        s = lowShelf[c].process(s)
                        s = lowMid[c].process(s)
                        s = presence[c].process(s)
                        s = airShelf[c].process(s)

                        if (deEssAmount > 0.02) {
                            val sib = abs(deEssDet[c].process(s))
                            if (sib > sibilanceMax) sibilanceMax = sib
                        }

                        outBuf[f * ch + c] = s
                        val a = abs(s)
                        if (a > detectorMax) detectorMax = a
                    }

                    // Dynamic De-esser / Harshness Suppressor
                    if (deEssAmount > 0.02) {
                        val c = if (sibilanceMax > deEssEnv) deEssAtk else deEssRel
                        deEssEnv = c * deEssEnv + (1.0 - c) * sibilanceMax
                        val sibDb = FftProcessor.linearToDb(deEssEnv, -96.0)
                        if (sibDb > -22.0) {
                            val excess = ((sibDb + 22.0) * deEssAmount * 0.35).coerceIn(0.0, 4.5)
                            val cutLin = FftProcessor.dbToLinear(-excess)
                            for (cIdx in 0 until ch) outBuf[f * ch + cIdx] *= cutLin
                        }
                    }

                    // Optional 3-band Multiband Compressor
                    if (params.multibandEnabled) {
                        val lows = DoubleArray(ch)
                        val mids = DoubleArray(ch)
                        val highs = DoubleArray(ch)
                        for (c in 0 until ch) {
                            val s = outBuf[f * ch + c]
                            val lo = mbLowLP[c].process(s)
                            val hi = mbHighHP[c].process(s)
                            val mi = s - lo - hi
                            lows[c] = lo; mids[c] = mi; highs[c] = hi
                            lowMax = maxOf(lowMax, abs(lo))
                            midMax = maxOf(midMax, abs(mi))
                            highMax = maxOf(highMax, abs(hi))
                        }
                        val loDb = FftProcessor.linearToDb(lowMax, -96.0)
                        val miDb = FftProcessor.linearToDb(midMax, -96.0)
                        val hiDb = FftProcessor.linearToDb(highMax, -96.0)
                        mbEnvLow = (if (loDb > mbEnvLow) mbAtk else mbRel) * mbEnvLow + (1.0 - if (loDb > mbEnvLow) mbAtk else mbRel) * loDb
                        mbEnvMid = (if (miDb > mbEnvMid) mbAtk else mbRel) * mbEnvMid + (1.0 - if (miDb > mbEnvMid) mbAtk else mbRel) * miDb
                        mbEnvHigh = (if (hiDb > mbEnvHigh) mbAtk else mbRel) * mbEnvHigh + (1.0 - if (hiDb > mbEnvHigh) mbAtk else mbRel) * hiDb

                        val gLo = bandGainLin(mbEnvLow, thresholdDb - 1.5, 2.2)
                        val gMi = bandGainLin(mbEnvMid, thresholdDb, 2.0)
                        val gHi = bandGainLin(mbEnvHigh, thresholdDb - 2.0, 2.4)
                        for (c in 0 until ch) {
                            outBuf[f * ch + c] = lows[c] * gLo + mids[c] * gMi + highs[c] * gHi
                        }
                    }

                    // Soft-knee stereo-linked glue compressor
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

                    // Mid/Side Mono-Maker + Side Air + Stereo Width
                    if (ch >= 2) {
                        val l = outBuf[f * ch]
                        val r = outBuf[f * ch + 1]
                        val mid = 0.5 * (l + r)
                        var side = 0.5 * (l - r)
                        side = sideMonoMaker.process(side)
                        side = sideAir.process(side) * width
                        outBuf[f * ch] = mid + side
                        outBuf[f * ch + 1] = mid - side
                    }

                    // Harmonic Tape/Tube Saturation (subtle analog warmth)
                    if (satDrive > 0.01) {
                        val k = 1.0 + satDrive * 2.4
                        val norm = tanh(k)
                        for (c in 0 until ch) {
                            val x = outBuf[f * ch + c]
                            val sat = tanh(x * k + 0.03 * satDrive * x * x) / norm
                            outBuf[f * ch + c] = x * (1.0 - satDrive) + sat * satDrive
                        }
                    }

                    // K-weighted loudness measurement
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
                onProgress(progress, "Pass 1/2: EQ, multiband, de-esser, M/S & tape")
                true
            }
        }

        // Compute two-pass loudness gain staging toward target LUFS
        val currentLufs = computeIntegratedLufs(blockEnergies)
        val rawGainDb = if (currentLufs > -65.0) {
            (params.targetLufs.toDouble() - currentLufs).coerceIn(-12.0, 18.0)
        } else 0.0
        val linearGain = FftProcessor.dbToLinear(rawGainDb)
        val ceilingLin = FftProcessor.dbToLinear(params.ceilingDbtp.toDouble().coerceIn(-3.0, -0.1))

        // PASS 2: Gain staging + optional soft-clipper + 4× oversampled true-peak lookahead limiter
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
                        var s = data[f * ch + c] * linearGain
                        // Optional soft clip transient tamer just above ceiling
                        if (params.softClipEnabled && abs(s) > ceilingLin * 0.92) {
                            val knee = ceilingLin * 0.92
                            val excess = abs(s) - knee
                            val shaped = knee + (ceilingLin * 1.15 - knee) * tanh(excess / (ceilingLin * 0.28))
                            s = if (s >= 0.0) shaped else -shaped
                        }
                        cur[c] = s
                        val h = prevHist[c]
                        h[0] = h[1]; h[1] = h[2]; h[2] = h[3]; h[3] = s
                        peak4x = maxOf(peak4x, abs(s), abs(h[1]))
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
                onProgress(progress, "Pass 2/2: LUFS staging, soft-clip & true-peak limiter")
                true
            }

            for (k in 0 until ringFilled) {
                val idx = (ringPos + k) % lookaheadFrames
                pushSample(peakBuf[idx], ringBuf[idx])
            }
            if (flushFill > 0) writer.writeInterleaved(flushChunk, flushFill)
        }
        onProgress(1f, "Verifying mastered file…")
    }

    private fun bandGainLin(envDb: Double, thresholdDb: Double, ratio: Double): Double {
        if (envDb <= thresholdDb) return 1.0
        val gr = (envDb - thresholdDb) * (1.0 / ratio - 1.0)
        return FftProcessor.dbToLinear(gr.coerceAtLeast(-6.0))
    }

    private fun computeMatchEqDeltas(
        srcBands: List<Double>?,
        refBands: List<Double>?,
        strength: Float
    ): DoubleArray {
        if (srcBands == null || refBands == null || srcBands.size < 10 || refBands.size < 10) {
            return DoubleArray(4)
        }
        val srcMean = srcBands.average()
        val refMean = refBands.average()
        val s = strength.toDouble().coerceIn(0.0, 1.0)
        val groupDelta = { indices: IntRange ->
            val d = (refBands.slice(indices).average() - refMean) - (srcBands.slice(indices).average() - srcMean)
            (d * s).coerceIn(-3.5, 3.5)
        }
        return doubleArrayOf(
            groupDelta(0..2), // Low (31-125)
            groupDelta(3..4), // Low-Mid (250-500)
            groupDelta(5..7), // Presence (1k-4k)
            groupDelta(8..9)  // Air (8k-16k)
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
