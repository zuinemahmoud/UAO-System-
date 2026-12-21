package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.EnhanceParams
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Module 4 — ENHANCE
 * Restrained tonal clarity, presence, warmth, gentle RMS leveling, and soft limiting.
 */
object AudioEnhancer {

    fun enhanceWav(
        inputWav: File,
        outputWav: File,
        params: EnhanceParams,
        preMeasuredRmsDb: Double,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ) {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        val warmth = Array(ch) { BiquadFilter.peakingEq(sr, 210.0, 0.8, params.warmthDb.toDouble()) }
        val presence = Array(ch) { BiquadFilter.peakingEq(sr, 3400.0, 1.0, params.presenceDb.toDouble()) }
        val clarity = Array(ch) { BiquadFilter.highShelf(sr, 8500.0, params.clarityDb.toDouble()) }

        // Restrained leveling gain (±6 dB max to avoid over-processing)
        val levelGainDb = if (preMeasuredRmsDb > -60.0) {
            (params.targetRmsDbfs.toDouble() - preMeasuredRmsDb).coerceIn(-6.0, 6.0)
        } else 0.0
        val levelGain = FftProcessor.dbToLinear(levelGainDb)
        val width = params.stereoWidth.toDouble().coerceIn(0.7, 1.35)
        val ceiling = FftProcessor.dbToLinear(params.limiterCeilingDb.toDouble().coerceIn(-3.0, -0.1))

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Enhance canceled")
                val outBuf = DoubleArray(framesRead * ch)

                for (f in 0 until framesRead) {
                    for (c in 0 until ch) {
                        var s = data[f * ch + c]
                        s = warmth[c].process(s)
                        s = presence[c].process(s)
                        s = clarity[c].process(s)
                        outBuf[f * ch + c] = s * levelGain
                    }
                    if (ch >= 2 && abs(width - 1.0) > 0.005) {
                        val l = outBuf[f * ch]
                        val r = outBuf[f * ch + 1]
                        val mid = 0.5 * (l + r)
                        val side = 0.5 * (l - r) * width
                        outBuf[f * ch] = mid + side
                        outBuf[f * ch + 1] = mid - side
                    }
                    for (c in 0 until ch) {
                        // Gentle tanh soft-clipper inside ceiling
                        val x = outBuf[f * ch + c] / ceiling
                        outBuf[f * ch + c] = (kotlin.math.tanh(x * 0.95) / 0.95).coerceIn(-1.0, 1.0) * ceiling
                    }
                }
                writer.writeInterleaved(outBuf, framesRead)
                onProgress((framesOffset + framesRead).toFloat() / totalFrames.toFloat())
                true
            }
        }
    }
}
