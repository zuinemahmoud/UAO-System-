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
    val gatedFrames: Long,
    val spectralProminenceApplied: Boolean = false,
    val spectralProminenceReductionDb: Double = 0.0,
    val spectralProminencePeakHz: Int = 0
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

        var clicksRepaired = 0
        var deClippedSamples = 0
        var gatedFrames = 0L
        var prominenceApplied = false
        var prominenceReductionDb = 0.0
        var prominencePeakHz = 0

        // For true de-clip reconstruction, transient-safe cross-chunk de-click, or STFT spectral prominence cleaning,
        // run dedicated streaming restoration passes first so ZERO step discontinuities are created.
        var workingInput = inputWav
        val ownedTemps = mutableListOf<File>()
        val totalPasses = 1 +
            (if (params.deClipEnabled) 1 else 0) +
            (if (params.clickRepairEnabled) 1 else 0) +
            (if (params.spectralProminenceEnabled) 1 else 0)
        var passIndex = 0
        try {
            if (params.deClipEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpDeclip = File.createTempFile("uao_true_declip_", ".wav", outputWav.parentFile ?: inputWav.parentFile)
                ownedTemps.add(tmpDeclip)
                val stats = AudioRestorationEngine.trueDeClipWav(
                    inputWav = workingInput,
                    outputWav = tmpDeclip,
                    clipThreshold = 0.985,
                    strength = 0.85,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress((baseStart + p * baseSpan).coerceIn(0f, 1f)) }
                )
                deClippedSamples = stats.clippedSamplesReconstructed
                workingInput = tmpDeclip
                passIndex++
            }
            if (params.clickRepairEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpClick = File.createTempFile("uao_safe_declick_", ".wav", outputWav.parentFile ?: inputWav.parentFile)
                ownedTemps.add(tmpClick)
                val cStats = AudioRestorationEngine.deClickAndDeCrackleWav(
                    inputWav = workingInput,
                    outputWav = tmpClick,
                    clickSensitivity = params.clickSensitivity.toDouble().coerceIn(0.1, 0.98),
                    crackleSensitivity = 0.0,
                    protectTransients = true,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress((baseStart + p * baseSpan).coerceIn(0f, 1f)) }
                )
                clicksRepaired = cStats.clicksRepaired
                workingInput = tmpClick
                passIndex++
            }
            if (params.spectralProminenceEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpProm = File.createTempFile("uao_spec_prom_", ".wav", outputWav.parentFile ?: inputWav.parentFile)
                ownedTemps.add(tmpProm)
                val pStats = AudioRestorationEngine.cleanSpectralProminenceWav(
                    inputWav = workingInput,
                    outputWav = tmpProm,
                    strength = params.spectralProminenceStrength.toDouble().coerceIn(0.15, 1.0),
                    thresholdDb = params.spectralProminenceThresholdDb.toDouble().coerceIn(2.5, 16.0),
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress((baseStart + p * baseSpan).coerceIn(0f, 1f)) }
                )
                prominenceApplied = true
                prominenceReductionDb = pStats.avgAttenuationDb
                prominencePeakHz = pStats.peakFrequencyHz
                workingInput = tmpProm
                passIndex++
            }

            val finalStart = passIndex.toFloat() / totalPasses
            val finalSpan = 1f / totalPasses
            WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
                WavCodec.streamFrames(workingInput, chunkFrames = 2048) { _, interleaved, framesRead, framesOffset ->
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
                    val passProgress = ((framesOffset + framesRead).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                    onProgress((finalStart + passProgress * finalSpan).coerceIn(0f, 1f))
                    true
                }
            }
        } finally {
            ownedTemps.forEach { if (it.exists()) it.delete() }
        }

        // Preserve unused variable warning suppression check
        @Suppress("UNUSED_VARIABLE") val unusedLegacy = clickThreshold

        return CleanStats(
            dcRemovedLinear = if (params.removeDcOffset) preMeasuredDc else 0.0,
            clicksRepaired = clicksRepaired,
            deClippedSamples = deClippedSamples,
            deHumApplied = params.deHumEnabled,
            framesTrimmedStart = startFrame,
            framesTrimmedEnd = (totalFrames - endFrame).coerceAtLeast(0L),
            gatedFrames = gatedFrames,
            spectralProminenceApplied = prominenceApplied,
            spectralProminenceReductionDb = prominenceReductionDb,
            spectralProminencePeakHz = prominencePeakHz
        )
    }
}
