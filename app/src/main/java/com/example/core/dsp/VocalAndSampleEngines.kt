package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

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
    val doubleTrackWidth: Float
) {
    PODCAST_CLEAN("Podcast Clean", 85f, true, 0.35f, 0.5f, 2.0f, 3.0f, -48f, 0.0f, 0.0f),
    LEAD_VOCAL("Lead Vocal", 90f, false, 0.40f, 0.8f, 2.4f, 3.2f, -52f, 0.14f, 0.18f),
    RAP_CRISP("Rap Crisp", 95f, false, 0.45f, 0.3f, 2.8f, 3.8f, -50f, 0.08f, 0.12f),
    WARM_ACOUSTIC("Warm Acoustic", 70f, false, 0.20f, 1.4f, 1.2f, 2.0f, -55f, 0.18f, 0.10f),
    DRY_RESTORE("Dry Restore", 80f, true, 0.30f, 0.0f, 0.8f, 1.8f, -46f, 0.0f, 0.0f)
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
    val doubleTrackWidth: Float = 0.18f,
    val normalizeToMinus1Db: Boolean = true
)

/**
 * Pure-Kotlin non-destructive Vocal Studio processor.
 * Runs HPF -> optional 50 Hz notch -> Warmth/Presence EQ -> simple dynamic De-Esser
 * -> soft gate -> vocal comp -> subtle slap echo -> optional double-track micro-spread.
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
        val sibBp = Array(ch) { BiquadFilter.peakingEq(srInt, 6800.0, 2.0, 6.0) }

        val delaySamples = (sr * 0.115).toInt().coerceAtLeast(256)
        val delayBuf = Array(ch) { FloatArray(delaySamples) }
        var delayIdx = 0
        val doubleSamples = (sr * 0.017).toInt().coerceAtLeast(64)
        val doubleBuf = FloatArray(doubleSamples)
        var doubleIdx = 0

        val gateLin = 10.0.pow(params.gateThresholdDb.toDouble().coerceIn(-75.0, -24.0) / 20.0)
        val compThr = 10.0.pow(-18.0 / 20.0)
        val env = DoubleArray(ch)
        val sibEnv = DoubleArray(ch)

        val targetOut = if (params.normalizeToMinus1Db) File(outputWav.parentFile, "${outputWav.name}.tmp_raw") else outputWav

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

                        // Simple dynamic sibilance attenuation
                        val sib = abs(sibBp[c].process(s) - s)
                        sibEnv[c] = sibEnv[c] * 0.96 + sib * 0.04
                        if (params.deEssAmount > 0.02f && sibEnv[c] > 0.08) {
                            val cut = (1.0 - (params.deEssAmount * (sibEnv[c] - 0.08) * 3.0)).coerceIn(0.45, 1.0)
                            s *= cut
                        }

                        // Soft envelope & breath gate + compression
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

                        // Subtle slap echo
                        val delayed = delayBuf[c][delayIdx].toDouble()
                        delayBuf[c][delayIdx] = (s + delayed * 0.25).toFloat()
                        s += delayed * params.echoMix.toDouble().coerceIn(0.0, 0.45)

                        buf[base + c] = s
                        midSample += s
                    }
                    // Subtle Haas double-track spread for stereo outputs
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
            targetOut.delete()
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
 * pitch-shift resampling, and loop crossfade smoothing.
 */
object SampleStudioEngine {

    fun analyzeSample(wavFile: File): SampleAnalysis {
        if (!wavFile.exists() || wavFile.length() <= 44L) return SampleAnalysis(0.0, emptyList(), 0L)
        val header = WavCodec.readHeader(wavFile)
        val total = header.totalFrames.coerceAtLeast(1L)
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
     * Simple linear-interpolation pitch shift (also scales tempo naturally, classic sampler behavior).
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
        val maxFrames = min(header.totalFrames, 2_400_000L).toInt()
        val src = FloatArray(maxFrames * ch)
        var readFrames = 0
        WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, _ ->
            if (isCancelled()) throw InterruptedException("Pitch shift canceled")
            val take = min(framesRead, maxFrames - readFrames)
            if (take <= 0) return@streamFrames false
            val n = take * ch
            for (i in 0 until n) src[readFrames * ch + i] = data[i].toFloat()
            readFrames += take
            readFrames < maxFrames
        }
        val ratio = 2.0.pow(semitones.coerceIn(-12f, 12f) / 12.0)
        val outFrames = max(1, (readFrames / ratio).toInt())
        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val buf = DoubleArray(1024 * ch)
            var outPos = 0
            while (outPos < outFrames) {
                if (isCancelled()) throw InterruptedException("Pitch shift canceled")
                val take = min(1024, outFrames - outPos)
                for (f in 0 until take) {
                    val srcPos = (outPos + f) * ratio
                    val i0 = srcPos.toInt().coerceIn(0, max(0, readFrames - 1))
                    val i1 = (i0 + 1).coerceIn(0, max(0, readFrames - 1))
                    val frac = srcPos - i0
                    for (c in 0 until ch) {
                        val v = src[i0 * ch + c] * (1.0 - frac) + src[i1 * ch + c] * frac
                        buf[f * ch + c] = v.coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(buf, take)
                outPos += take
            }
        }
    }
}
