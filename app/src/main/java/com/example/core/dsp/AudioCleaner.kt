package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.CleanParams
import java.io.File
import kotlin.math.abs
import kotlin.math.exp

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
    val spectralProminencePeakHz: Int = 0,
    val outputBitDepth: Int = 24,
    val ditherApplied: Boolean = false,
    val bypassedBitPerfect: Boolean = false
)

/**
 * Module 2 — CLEANING (LOT 1 Hardened)
 * Non-destructive streaming cleaner running in 64-bit IEEE double precision (exceeds 32-bit float)
 * with continuous filter and envelope states across frame blocks.
 *
 * Justified chain order:
 * 1. True De-Clip reconstruction — rebuilds flat-topped peaks before any filtering/ringing alters peak shape.
 * 2. Transient-Safe De-Click / De-Crackle — removes isolated impulses before STFT passes smear them.
 * 3. Spectral Prominence Cleaning (STFT) — attenuates narrowband resonances on clean time-domain signal.
 * 4. Optional Edge Silence Trim — computes trim bounds with 25 ms pre-roll / 50 ms post-roll.
 * 5. DC Offset Removal (auto-measured when caller passes 0.0) — centers waveform before IIR/gate detectors.
 * 6. Sub-Rumble High-Pass Filter (Butterworth) — removes inaudible DC/sub-bass robbing headroom.
 * 7. Mains De-Hum Notch (50/60 Hz + 2nd harmonic) — surgical narrow notch on mains interference.
 * 8. Soft Noise Gate / Expander — last DSP stage so DC/rumble/hum never trigger false gate openings.
 * 9. Safety Clamp & TPDF Dither — dither is applied STRICTLY at the very end when reducing bit depth to 16-bit.
 *
 * When all processing toggles are disabled and no bit-depth reduction is requested, performs a
 * bit-perfect passthrough copy (identical audio & SHA-256).
 */
object AudioCleaner {

    fun isBypass(params: CleanParams): Boolean =
        !params.removeDcOffset &&
            !params.highPassEnabled &&
            !params.deHumEnabled &&
            !params.deClipEnabled &&
            !params.clickRepairEnabled &&
            !params.noiseGateEnabled &&
            !params.trimEdges &&
            !params.spectralProminenceEnabled

    fun cleanWav(
        inputWav: File,
        outputWav: File,
        params: CleanParams,
        preMeasuredDc: Double = 0.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): CleanStats = cleanWavWithOptions(
        inputWav = inputWav,
        outputWav = outputWav,
        params = params,
        preMeasuredDc = preMeasuredDc,
        outputBitDepth = null,
        chunkFrames = 2048,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    fun cleanWavWithOptions(
        inputWav: File,
        outputWav: File,
        params: CleanParams,
        preMeasuredDc: Double = 0.0,
        outputBitDepth: Int? = null,
        chunkFrames: Int = 2048,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): CleanStats {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val safeChunk = chunkFrames.coerceIn(256, 65536)
        val targetBits = (outputBitDepth ?: header.bitsPerSample).coerceIn(16, 24)
        val needsBitReduction = (targetBits == 16) && (header.bitsPerSample > 16 || header.audioFormat == 3)
        val sameDepthPassthrough = outputBitDepth == null || targetBits == header.bitsPerSample

        // Bit-perfect bypass when every cleaning stage is disabled and bit depth is unchanged
        if (isBypass(params) && sameDepthPassthrough) {
            WavCodec.copyWavBitPerfect(
                inputWav = inputWav,
                outputWav = outputWav,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            return CleanStats(
                dcRemovedLinear = 0.0,
                clicksRepaired = 0,
                deClippedSamples = 0,
                deHumApplied = false,
                framesTrimmedStart = 0L,
                framesTrimmedEnd = 0L,
                gatedFrames = 0L,
                outputBitDepth = header.bitsPerSample,
                ditherApplied = false,
                bypassedBitPerfect = true
            )
        }

        // Resolve DC offset automatically when removeDcOffset is enabled and caller passed 0.0
        val effectiveDc = if (params.removeDcOffset) {
            if (preMeasuredDc != 0.0 && preMeasuredDc.isFinite()) {
                preMeasuredDc
            } else {
                measureMeanDcOffset(inputWav, ch, safeChunk, isCancelled)
            }
        } else 0.0

        var startFrame = 0L
        var endFrame = totalFrames
        if (params.trimEdges) {
            val thresh = FftProcessor.dbToLinear(params.silenceDetectThresholdDb.toDouble())
            var foundStart = false
            var lastActiveFrame = 0L
            WavCodec.streamFrames(inputWav, chunkFrames = safeChunk) { _, data, frames, offset ->
                if (isCancelled()) throw InterruptedException("Cleaning canceled")
                for (f in 0 until frames) {
                    var peak = 0.0
                    for (c in 0 until ch) {
                        val a = abs(data[f * ch + c] - effectiveDc)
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

        val gateThresholdLin = FftProcessor.dbToLinear(params.noiseGateThresholdDb.toDouble())
        var gateGain = 1.0
        val gateAttackCoeff = exp(-1.0 / (sr * 0.005))
        val gateReleaseCoeff = exp(-1.0 / (sr * 0.080))

        var clicksRepaired = 0
        var deClippedSamples = 0
        var gatedFrames = 0L
        var prominenceApplied = false
        var prominenceReductionDb = 0.0
        var prominencePeakHz = 0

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
            WavCodec.StreamingWavWriter(
                targetFile = outputWav,
                sampleRate = sr,
                channels = ch,
                bitsPerSample = targetBits,
                dither = needsBitReduction
            ).use { writer ->
                WavCodec.streamFrames(workingInput, chunkFrames = safeChunk) { _, interleaved, framesRead, framesOffset ->
                    if (isCancelled()) throw InterruptedException("Cleaning canceled")

                    val outBuf = DoubleArray(framesRead * ch)
                    var outCount = 0

                    for (f in 0 until framesRead) {
                        val globalFrame = framesOffset + f
                        if (globalFrame < startFrame || globalFrame >= endFrame) continue

                        var framePeak = 0.0
                        for (c in 0 until ch) {
                            var s = interleaved[f * ch + c]
                            if (params.removeDcOffset) s -= effectiveDc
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

        return CleanStats(
            dcRemovedLinear = if (params.removeDcOffset) effectiveDc else 0.0,
            clicksRepaired = clicksRepaired,
            deClippedSamples = deClippedSamples,
            deHumApplied = params.deHumEnabled,
            framesTrimmedStart = startFrame,
            framesTrimmedEnd = (totalFrames - endFrame).coerceAtLeast(0L),
            gatedFrames = gatedFrames,
            spectralProminenceApplied = prominenceApplied,
            spectralProminenceReductionDb = prominenceReductionDb,
            spectralProminencePeakHz = prominencePeakHz,
            outputBitDepth = targetBits,
            ditherApplied = needsBitReduction,
            bypassedBitPerfect = false
        )
    }

    private fun measureMeanDcOffset(
        wavFile: File,
        channels: Int,
        chunkFrames: Int,
        isCancelled: () -> Boolean
    ): Double {
        var sum = 0.0
        var count = 0L
        WavCodec.streamFrames(wavFile, chunkFrames = chunkFrames) { _, data, frames, _ ->
            if (isCancelled()) throw InterruptedException("Cleaning canceled")
            val n = frames * channels
            for (i in 0 until n) sum += data[i]
            count += n
            true
        }
        return if (count > 0L) sum / count.toDouble() else 0.0
    }
}
