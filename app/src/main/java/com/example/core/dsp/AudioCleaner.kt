package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.CleanParams
import java.io.File
import kotlin.math.abs

data class CleanStats(
    val dcRemovedLinear: Double,
    val clicksRepaired: Int,
    val deClippedSamples: Int,
    val deHumApplied: Boolean,
    val framesTrimmedStart: Long,
    val framesTrimmedEnd: Long,
    val gatedFrames: Long
)

/**
 * Module 2 — CLEANING (Upgraded)
 * Non-destructive streaming cleaner:
 * - DC offset removal
 * - Sub-rumble high-pass filter
 * - 50/60 Hz mains De-Hum notch + 2nd harmonic notch
 * - De-Clip soft peak reconstruction
 * - Impulse click/pop repair
 * - Soft noise gate / expander
 * - Optional leading/trailing silence trim
 */
object AudioCleaner {

    fun cleanWav(
        inputWav: File,
        outputWav: File,
        params: CleanParams,
        preMeasuredDc: Double = 0.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): CleanStats {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        var startFrame = 0L
        var endFrame = totalFrames
        if (params.trimEdges) {
            val thresh = FftProcessor.dbToLinear(params.silenceDetectThresholdDb.toDouble())
            var foundStart = false
            var lastActiveFrame = 0L
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, frames, offset ->
                if (isCancelled()) throw InterruptedException("Cleaning canceled")
                for (f in 0 until frames) {
                    var peak = 0.0
                    for (c in 0 until ch) {
                        val a = abs(data[f * ch + c] - if (params.removeDcOffset) preMeasuredDc else 0.0)
                        if (a > peak) peak = a
                    }
                    if (peak > thresh) {
                        if (!foundStart) {
                            startFrame = (offset + f - (sr / 40)).coerceAtLeast(0L)
                            foundStart = true
                        }
                        lastActiveFrame = offset + f
                    }
                }
                true
            }
            if (foundStart) {
                endFrame = (lastActiveFrame + (sr / 20)).coerceAtMost(totalFrames)
            }
        }

        val hpf = Array(ch) {
            if (params.highPassEnabled) BiquadFilter.highPass(sr, params.highPassHz.toDouble())
            else BiquadFilter.identity()
        }
        val humFreq = if (params.deHumHz == 60) 60.0 else 50.0
        val hum1 = Array(ch) { if (params.deHumEnabled) BiquadFilter.notch(sr, humFreq, 12.0) else BiquadFilter.identity() }
        val hum2 = Array(ch) { if (params.deHumEnabled) BiquadFilter.notch(sr, humFreq * 2.0, 12.0) else BiquadFilter.identity() }

        val clickThreshold = (1.15 - params.clickSensitivity.coerceIn(0.1f, 0.98f) * 0.85)
        val gateThresholdLin = FftProcessor.dbToLinear(params.noiseGateThresholdDb.toDouble())
        var gateGain = 1.0
        val gateAttackCoeff = kotlin.math.exp(-1.0 / (sr * 0.005))
        val gateReleaseCoeff = kotlin.math.exp(-1.0 / (sr * 0.080))

        val prev = DoubleArray(ch)
        var clicksRepaired = 0
        var deClippedSamples = 0
        var gatedFrames = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, interleaved, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Cleaning canceled")

                val outBuf = DoubleArray(framesRead * ch)
                var outCount = 0

                for (f in 0 until framesRead) {
                    val globalFrame = framesOffset + f
                    if (globalFrame < startFrame || globalFrame >= endFrame) continue

                    var framePeak = 0.0
                    for (c in 0 until ch) {
                        var s = interleaved[f * ch + c]
                        if (params.removeDcOffset) s -= preMeasuredDc
                        if (params.highPassEnabled) s = hpf[c].process(s)
                        if (params.deHumEnabled) {
                            s = hum1[c].process(s)
                            s = hum2[c].process(s)
                        }

                        // Soft de-clip headroom restoration for flat-topped clipped samples
                        if (params.deClipEnabled && abs(s) >= 0.985) {
                            s *= 0.86
                            deClippedSamples++
                        }

                        if (params.clickRepairEnabled && f >= 2 && f < framesRead - 1) {
                            val nextSample = interleaved[(f + 1) * ch + c] - if (params.removeDcOffset) preMeasuredDc else 0.0
                            val dPrev = abs(s - prev[c])
                            val dNext = abs(nextSample - s)
                            val neighborDiff = abs(nextSample - prev[c])
                            if (dPrev > clickThreshold && dNext > clickThreshold && neighborDiff < clickThreshold * 0.65) {
                                s = 0.5 * (prev[c] + nextSample)
                                clicksRepaired++
                            }
                        }

                        prev[c] = s
                        val a = abs(s)
                        if (a > framePeak) framePeak = a
                        outBuf[outCount * ch + c] = s
                    }

                    if (params.noiseGateEnabled) {
                        val targetGain = if (framePeak >= gateThresholdLin) 1.0 else 0.125
                        val coeff = if (targetGain > gateGain) gateAttackCoeff else gateReleaseCoeff
                        gateGain = coeff * gateGain + (1.0 - coeff) * targetGain
                        if (gateGain < 0.95) gatedFrames++
                        for (c in 0 until ch) outBuf[outCount * ch + c] *= gateGain
                    }

                    for (c in 0 until ch) outBuf[outCount * ch + c] = outBuf[outCount * ch + c].coerceIn(-1.0, 1.0)
                    outCount++
                }

                if (outCount > 0) writer.writeInterleaved(outBuf, outCount)
                onProgress((framesOffset + framesRead).toFloat() / totalFrames.toFloat())
                true
            }
        }

        return CleanStats(
            dcRemovedLinear = if (params.removeDcOffset) preMeasuredDc else 0.0,
            clicksRepaired = clicksRepaired,
            deClippedSamples = deClippedSamples,
            deHumApplied = params.deHumEnabled,
            framesTrimmedStart = startFrame,
            framesTrimmedEnd = (totalFrames - endFrame).coerceAtLeast(0L),
            gatedFrames = gatedFrames
        )
    }
}
