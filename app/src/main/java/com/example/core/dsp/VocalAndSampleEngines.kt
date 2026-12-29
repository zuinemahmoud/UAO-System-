package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.math.PI

enum class VocalPreset(
    val label: String,
    val hpfHz: Float,
    val deHum50: Boolean,
    val deEssAmount: Float,
    val warmthDb: Float,
    val presenceDb: Float,
    val compRatio: Float,
    val gateThresholdDb: Float,
    val echoMix: Float,
    val reverbMix: Float,
    val doubleTrackWidth: Float
) {
    PODCAST_CLEAN("Podcast Clean", 85f, true, 0.35f, 0.5f, 2.0f, 3.0f, -48f, 0.0f, 0.0f, 0.0f),
    PODCAST_WARM("Podcast Warm", 75f, true, 0.30f, 1.8f, 1.6f, 2.8f, -50f, 0.0f, 0.0f, 0.0f),
    BROADCAST_SPOKEN("Broadcast Spoken", 90f, true, 0.42f, 1.2f, 2.6f, 3.6f, -46f, 0.0f, 0.0f, 0.0f),
    LEAD_VOCAL("Lead Vocal", 90f, false, 0.40f, 0.8f, 2.4f, 3.2f, -52f, 0.14f, 0.12f, 0.18f),
    RAP_CRISP("Rap Crisp", 95f, false, 0.45f, 0.3f, 2.8f, 3.8f, -50f, 0.08f, 0.08f, 0.12f),
    TRAP_ADLIB_BRIGHT("Trap Ad-Lib Bright", 130f, false, 0.50f, -0.4f, 3.2f, 4.2f, -48f, 0.24f, 0.26f, 0.34f),
    WARM_ACOUSTIC("Warm Acoustic", 70f, false, 0.20f, 1.4f, 1.2f, 2.0f, -55f, 0.16f, 0.18f, 0.10f),
    BALLAD_AIR("Ballad Air", 78f, false, 0.25f, 1.0f, 2.2f, 2.4f, -56f, 0.14f, 0.28f, 0.22f),
    DRY_RESTORE("Dry Restore", 80f, true, 0.30f, 0.0f, 0.8f, 1.8f, -46f, 0.0f, 0.0f, 0.0f);

    fun toVocalParams(delayMs: Float = 115f, normalizeToMinus1Db: Boolean = true): VocalParams = VocalParams(
        presetName = label,
        hpfHz = hpfHz,
        deHum50 = deHum50,
        deEssAmount = deEssAmount,
        warmthDb = warmthDb,
        presenceDb = presenceDb,
        compRatio = compRatio,
        gateThresholdDb = gateThresholdDb,
        echoMix = echoMix,
        delayMs = delayMs,
        reverbMix = reverbMix,
        doubleTrackWidth = doubleTrackWidth,
        normalizeToMinus1Db = normalizeToMinus1Db
    )
}

data class VocalParams(
    val presetName: String = VocalPreset.LEAD_VOCAL.label,
    val hpfHz: Float = 90f,
    val deHum50: Boolean = false,
    val deEssAmount: Float = 0.40f,
    val warmthDb: Float = 0.8f,
    val presenceDb: Float = 2.4f,
    val compRatio: Float = 3.2f,
    val gateThresholdDb: Float = -52f,
    val echoMix: Float = 0.14f,
    val delayMs: Float = 115f,
    val reverbMix: Float = 0.12f,
    val doubleTrackWidth: Float = 0.18f,
    val normalizeToMinus1Db: Boolean = true
)

/**
 * Pure-Kotlin non-destructive Vocal Studio processor.
 * Runs HPF -> optional 50 Hz notch -> Warmth/Presence EQ -> true band-pass dynamic De-Esser
 * -> soft gate -> vocal comp -> slap delay -> lightweight 4-comb diffuse reverb ->
 * optional Haas double-track spread. Guarantees temp cleanup even on cancellation.
 */
object VocalStudioEngine {

    fun processWav(
        inputWav: File,
        outputWav: File,
        params: VocalParams,
        isCancelled: () -> Boolean = { false }
    ) {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate.toDouble()
        val ch = header.channels
        val bitDepth = header.bitsPerSample.coerceIn(16, 24)

        val srInt = header.sampleRate
        val hpf = Array(ch) { BiquadFilter.highPass(srInt, params.hpfHz.toDouble().coerceIn(40.0, 200.0), 0.707) }
        val notch = Array(ch) { BiquadFilter.notch(srInt, 50.0, 12.0) }
        val warmth = Array(ch) { BiquadFilter.peakingEq(srInt, 220.0, 1.0, params.warmthDb.toDouble()) }
        val presence = Array(ch) { BiquadFilter.peakingEq(srInt, 3600.0, 1.2, params.presenceDb.toDouble()) }
        val sibBp = Array(ch) { BiquadFilter.bandPass(srInt, 6800.0, 2.2) }

        val delaySamples = (sr * (params.delayMs.coerceIn(40f, 450f) / 1000.0)).toInt().coerceAtLeast(256)
        val delayBuf = Array(ch) { FloatArray(delaySamples) }
        var delayIdx = 0

        // Lightweight 4-comb Schroeder diffuse tail (total ~150 KB RAM, zero GC)
        val combLengths = intArrayOf(
            (sr * 0.0297).toInt().coerceAtLeast(64),
            (sr * 0.0371).toInt().coerceAtLeast(64),
            (sr * 0.0411).toInt().coerceAtLeast(64),
            (sr * 0.0437).toInt().coerceAtLeast(64)
        )
        val combBufs = Array(4) { i -> FloatArray(combLengths[i]) }
        val combIdx = IntArray(4)
        val combFeedback = 0.72f
        val verbMix = params.reverbMix.toDouble().coerceIn(0.0, 0.5)

        val doubleSamples = (sr * 0.017).toInt().coerceAtLeast(64)
        val doubleBuf = FloatArray(doubleSamples)
        var doubleIdx = 0

        val gateLin = 10.0.pow(params.gateThresholdDb.toDouble().coerceIn(-75.0, -24.0) / 20.0)
        val compThr = 10.0.pow(-18.0 / 20.0)
        val env = DoubleArray(ch)
        val sibEnv = DoubleArray(ch)

        val targetOut = if (params.normalizeToMinus1Db) File(outputWav.parentFile, "${outputWav.name}.tmp_raw") else outputWav

        try {
            WavCodec.StreamingWavWriter(targetOut, header.sampleRate, ch, bitDepth).use { writer ->
                val buf = DoubleArray(1024 * ch)
                WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Vocal processing canceled")
                    for (f in 0 until framesRead) {
                        var midSample = 0.0
                        val base = f * ch
                        for (c in 0 until ch) {
                            var s = hpf[c].process(data[base + c])
                            if (params.deHum50) s = notch[c].process(s)
                            s = warmth[c].process(s)
                            s = presence[c].process(s)

                            // Band-pass dynamic sibilance attenuation (6.8 kHz)
                            val sib = abs(sibBp[c].process(s))
                            sibEnv[c] = sibEnv[c] * 0.94 + sib * 0.06
                            if (params.deEssAmount > 0.02f && sibEnv[c] > 0.06) {
                                val cut = (1.0 - (params.deEssAmount * (sibEnv[c] - 0.06) * 3.5)).coerceIn(0.42, 1.0)
                                s *= cut
                            }

                            // Soft envelope breath gate + compression
                            val mag = abs(s)
                            val coeff = if (mag > env[c]) 0.08 else 0.004
                            env[c] += (mag - env[c]) * coeff
                            if (env[c] < gateLin) {
                                val ratio = (env[c] / gateLin).coerceIn(0.0, 1.0)
                                s *= (ratio * ratio)
                            }
                            if (env[c] > compThr) {
                                val over = env[c] / compThr
                                val gainRed = over.pow(-(1.0 - 1.0 / params.compRatio.toDouble().coerceAtLeast(1.0)))
                                s *= gainRed
                            }

                            // Slap echo
                            val delayed = delayBuf[c][delayIdx].toDouble()
                            delayBuf[c][delayIdx] = (s + delayed * 0.25).toFloat()
                            s += delayed * params.echoMix.toDouble().coerceIn(0.0, 0.45)

                            buf[base + c] = s
                            midSample += s
                        }

                        // Lightweight diffuse room tail
                        val monoIn = (midSample / ch).toFloat()
                        if (verbMix > 0.005) {
                            var verbSum = 0.0
                            for (i in 0 until 4) {
                                val idx = combIdx[i]
                                val y = combBufs[i][idx]
                                combBufs[i][idx] = monoIn * 0.25f + y * combFeedback
                                combIdx[i] = (idx + 1) % combLengths[i]
                                verbSum += y
                            }
                            val wet = verbSum * 0.35 * verbMix
                            for (c in 0 until ch) {
                                buf[base + c] += wet
                            }
                        }

                        // Haas double-track spread for stereo outputs
                        if (ch == 2 && params.doubleTrackWidth > 0.01f) {
                            val dbl = doubleBuf[doubleIdx].toDouble()
                            doubleBuf[doubleIdx] = (midSample * 0.5).toFloat()
                            buf[base] = (buf[base] + dbl * params.doubleTrackWidth * 0.5).coerceIn(-1.0, 1.0)
                            buf[base + 1] = (buf[base + 1] - dbl * params.doubleTrackWidth * 0.5).coerceIn(-1.0, 1.0)
                            doubleIdx = (doubleIdx + 1) % doubleSamples
                        }
                        for (c in 0 until ch) {
                            buf[base + c] = tanh(buf[base + c] * 1.05).coerceIn(-0.98, 0.98)
                        }
                        delayIdx = (delayIdx + 1) % delaySamples
                    }
                    writer.writeInterleaved(buf, framesRead)
                    true
                }
            }
            if (params.normalizeToMinus1Db && targetOut != outputWav) {
                AudioEditorEngine.applyOperation(targetOut, outputWav, EditorOpType.NORMALIZE, 0f, 1f, isCancelled = isCancelled)
            }
        } finally {
            if (targetOut != outputWav && targetOut.exists()) {
                targetOut.delete()
            }
        }
    }
}

data class SampleAnalysis(
    val estimatedBpm: Double,
    val transientPositionsFraction: List<Float>,
    val durationMs: Long
)

/**
 * Pure-Kotlin Sample Studio utilities: transient detection, BPM estimate,
 * constant-RAM streamed pitch-shift resampling, and seamless loop crossfade export.
 */
object SampleStudioEngine {

    fun analyzeSample(wavFile: File): SampleAnalysis {
        if (!wavFile.exists() || wavFile.length() <= 44L) return SampleAnalysis(0.0, emptyList(), 0L)
        val header = WavCodec.readHeader(wavFile)
        val hop = max(256, header.sampleRate / 100) // ~10ms hop
        val energies = mutableListOf<Double>()
        var acc = 0.0
        var count = 0
        WavCodec.streamFrames(wavFile, chunkFrames = 1024) { h, data, framesRead, _ ->
            val ch = h.channels
            for (f in 0 until framesRead) {
                var s = 0.0
                for (c in 0 until ch) s += abs(data[f * ch + c])
                acc += s / ch
                count++
                if (count >= hop) {
                    energies.add(acc / count)
                    acc = 0.0
                    count = 0
                }
            }
            true
        }
        if (energies.size < 8) return SampleAnalysis(0.0, emptyList(), header.durationMs)
        val mean = energies.average().coerceAtLeast(1e-5)
        val transients = mutableListOf<Int>()
        var lastIdx = -12
        for (i in 1 until energies.size - 1) {
            val delta = energies[i] - energies[i - 1]
            if (delta > mean * 0.65 && energies[i] >= energies[i + 1] && (i - lastIdx) >= 12) {
                transients.add(i)
                lastIdx = i
            }
        }
        val fracs = transients.take(32).map { (it.toFloat() / energies.size.toFloat()).coerceIn(0f, 1f) }
        val bpm = if (transients.size >= 3) {
            val intervals = transients.zipWithNext { a, b -> (b - a) * (hop.toDouble() / header.sampleRate) }
                .filter { it in 0.25..1.5 }
            if (intervals.isNotEmpty()) {
                var est = 60.0 / intervals.average()
                while (est < 75.0) est *= 2.0
                while (est > 175.0) est /= 2.0
                est
            } else 0.0
        } else 0.0
        return SampleAnalysis(bpm, fracs, header.durationMs)
    }

    /**
     * Constant-RAM (~64 KB) streamed linear-interpolation pitch shift via RandomAccessFile windowing.
     * Safe for arbitrarily long audio files on 4 GB RAM devices.
     */
    fun pitchShiftWav(
        inputWav: File,
        outputWav: File,
        semitones: Float,
        isCancelled: () -> Boolean = { false }
    ) {
        val header = WavCodec.readHeader(inputWav)
        val ch = header.channels
        val sr = header.sampleRate
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val ratio = 2.0.pow(semitones.coerceIn(-12f, 12f) / 12.0)
        val outFrames = max(1L, (totalFrames / ratio).toLong())

        val winSize = 4096
        val rawBuf = ByteArray(winSize * header.blockAlign)
        val winBuf = DoubleArray(winSize * ch)
        var winStart = -1L
        var winCount = 0

        RandomAccessFile(inputWav, "r").use { raf ->
            WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
                val outBuf = DoubleArray(1024 * ch)
                var outPos = 0L
                while (outPos < outFrames) {
                    if (isCancelled()) throw InterruptedException("Pitch shift canceled")
                    val take = min(1024L, outFrames - outPos).toInt()
                    for (f in 0 until take) {
                        val srcPos = (outPos + f) * ratio
                        val i0 = srcPos.toLong().coerceIn(0L, totalFrames - 1L)
                        val i1 = min(totalFrames - 1L, i0 + 1L)
                        val frac = srcPos - i0

                        if (winStart < 0L || i0 < winStart || i1 >= winStart + winCount) {
                            winStart = i0
                            winCount = AudioEditorEngine.decodeFrameChunk(raf, header, winStart, winSize, rawBuf, winBuf)
                        }
                        val idx0 = (i0 - winStart).toInt().coerceIn(0, max(0, winCount - 1))
                        val idx1 = (i1 - winStart).toInt().coerceIn(0, max(0, winCount - 1))
                        for (c in 0 until ch) {
                            val v = winBuf[idx0 * ch + c] * (1.0 - frac) + winBuf[idx1 * ch + c] * frac
                            outBuf[f * ch + c] = v.coerceIn(-1.0, 1.0)
                        }
                    }
                    writer.writeInterleaved(outBuf, take)
                    outPos += take
                }
            }
        }
    }

    /**
     * Exports a seamless loop WAV using an equal-power tail-to-head crossfade over [crossfadeMs].
     */
    fun exportLoopWithCrossfade(
        inputWav: File,
        outputWav: File,
        crossfadeMs: Int = 80,
        isCancelled: () -> Boolean = { false }
    ): Long {
        val h = WavCodec.readHeader(inputWav)
        val ch = h.channels
        val sr = h.sampleRate
        val fadeFrames = ((sr.toLong() * crossfadeMs.coerceIn(10, 1000)) / 1000L)
            .coerceAtMost(h.totalFrames / 3L)
            .coerceAtLeast(1L)
        val loopFrames = h.totalFrames - fadeFrames
        val chunk = 1024
        val rawA = ByteArray(chunk * h.blockAlign)
        val rawB = ByteArray(chunk * h.blockAlign)
        val bufA = DoubleArray(chunk * ch)
        val bufB = DoubleArray(chunk * ch)
        val out = DoubleArray(chunk * ch)
        var written = 0L

        RandomAccessFile(inputWav, "r").use { raf ->
            WavCodec.StreamingWavWriter(outputWav, sr, ch, h.bitsPerSample.coerceIn(16, 24)).use { writer ->
                var pos = 0L
                while (pos < loopFrames) {
                    if (isCancelled()) throw InterruptedException("Loop export canceled")
                    val take = min(chunk.toLong(), loopFrames - pos).toInt()
                    val got = AudioEditorEngine.decodeFrameChunk(raf, h, pos, take, rawA, bufA)
                    if (got <= 0) break
                    if (pos < fadeFrames) {
                        val blendCount = min(got.toLong(), fadeFrames - pos).toInt()
                        AudioEditorEngine.decodeFrameChunk(raf, h, loopFrames + pos, blendCount, rawB, bufB)
                        for (f in 0 until blendCount) {
                            val t = (pos + f).toDouble() / fadeFrames.toDouble()
                            val gHead = sin(t * PI * 0.5)
                            val gTail = cos(t * PI * 0.5)
                            for (c in 0 until ch) {
                                out[f * ch + c] = (bufA[f * ch + c] * gHead + bufB[f * ch + c] * gTail).coerceIn(-1.0, 1.0)
                            }
                        }
                        for (f in blendCount until got) {
                            for (c in 0 until ch) out[f * ch + c] = bufA[f * ch + c]
                        }
                    } else {
                        System.arraycopy(bufA, 0, out, 0, got * ch)
                    }
                    writer.writeInterleaved(out, got)
                    pos += got
                    written += got
                }
            }
        }
        return written
    }
}
