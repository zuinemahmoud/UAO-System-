package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.CleanParams
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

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
 * Module 2 — CLEANING (Mission 3 LOT 3 — Hardened Reference Chain Order)
 * Non-destructive streaming cleaner running in 64-bit IEEE double precision
 * with continuous filter and envelope states across frame blocks.
 *
 * Reference chain order:
 * 1. DC Offset Removal (auto-measured when caller passes 0.0) — runs BEFORE clip/click/STFT
 *    detectors when any multi-pass restoration stage is active so asymmetry never skews detection.
 * 2. True De-Clip reconstruction — Hermite spline on clipped runs with adaptive headroom (only
 *    scaling when reconstructed crests genuinely exceed full scale; zero fake dome on long runs).
 * 3. Transient-Safe De-Click / De-Crackle — repairs 1..8-sample isolated impulses with stereo-linked
 *    transient protection before STFT passes smear them.
 * 4. Harmonic De-Hum (50/60 Hz × 5 harmonics, high-Q notch) — removes fundamental + 2nd–5th harmonics.
 * 5. Spectral Prominence Cleaning (Mission 3 LOT 2, sqrt-Hann 75% WOLA, robust median envelope).
 * 6. Optional Robust Edge Silence Trim — computed on the cleaned signal via a 10 ms RMS window
 *    (immune to stray 1-sample clicks) with 25 ms pre-roll / 50 ms post-roll.
 * 7. Sub-Rumble High-Pass Filter (Butterworth) & Soft Stereo-Linked Noise Gate / Expander
 *    (40 ms hold + 3 dB hysteresis to avoid chatter).
 * 8. Safety Clamp & TPDF Dither — dither applied STRICTLY at the very end when reducing to 16-bit.
 *
 * When all processing toggles are disabled and no bit-depth reduction is requested, performs a
 * bit-perfect passthrough copy (identical audio & SHA-256).
 */
object AudioCleaner {

    private const val HUM_HARMONICS = 5
    private const val HUM_NOTCH_Q = 14.0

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
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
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

        val tempDir = outputWav.parentFile ?: inputWav.parentFile
        val effectiveDc = if (params.removeDcOffset) {
            if (preMeasuredDc != 0.0 && preMeasuredDc.isFinite()) {
                preMeasuredDc
            } else {
                measureMeanDcOffset(inputWav, ch, safeChunk, isCancelled)
            }
        } else 0.0

        val hasMultiPassStage = params.deClipEnabled || params.clickRepairEnabled || params.spectralProminenceEnabled
        val applyDcUpfront = params.removeDcOffset && hasMultiPassStage && abs(effectiveDc) > 1e-6

        var clicksRepaired = 0
        var deClippedSamples = 0
        var prominenceApplied = false
        var prominenceReductionDb = 0.0
        var prominencePeakHz = 0
        var startFrame = 0L
        var endFrame = totalFrames

        val humFreq = if (params.deHumHz == 60) 60.0 else 50.0
        val applyHumInline = params.deHumEnabled && !hasMultiPassStage
        val applyHumMultiPass = params.deHumEnabled && hasMultiPassStage

        val totalPasses = 1 +
            (if (applyDcUpfront) 1 else 0) +
            (if (params.deClipEnabled) 1 else 0) +
            (if (params.clickRepairEnabled) 1 else 0) +
            (if (applyHumMultiPass) 1 else 0) +
            (if (params.spectralProminenceEnabled) 1 else 0)
        var passIndex = 0
        var workingInput = inputWav
        val ownedTemps = mutableListOf<File>()

        try {
            // 1. Pre-DC removal (only when multi-pass restoration stages follow, so DC never skews clip/click detectors).
            // Uses a 6 Hz 1-pole DC blocker so exact digital silence stays 0.0 (never injecting negative DC into intros/outros).
            if (applyDcUpfront) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpDc = File.createTempFile("uao_pre_dc_", ".wav", tempDir)
                ownedTemps.add(tmpDc)
                val dcBuf = DoubleArray(safeChunk * ch)
                val dcR = (1.0 - (2.0 * kotlin.math.PI * 6.0) / sr.toDouble()).coerceIn(0.990, 0.9998)
                val prevX = DoubleArray(ch)
                val prevY = DoubleArray(ch)
                WavCodec.StreamingWavWriter(tmpDc, sr, ch, header.bitsPerSample.coerceIn(16, 24), dither = false).use { w ->
                    WavCodec.streamFrames(workingInput, chunkFrames = safeChunk) { _, data, frames, offset ->
                        if (isCancelled()) throw InterruptedException("Cleaning canceled")
                        for (f in 0 until frames) {
                            for (c in 0 until ch) {
                                val x = data[f * ch + c]
                                val y = x - prevX[c] + dcR * prevY[c]
                                prevX[c] = x
                                prevY[c] = y
                                dcBuf[f * ch + c] = y.coerceIn(-1.0, 1.0)
                            }
                        }
                        w.writeInterleaved(dcBuf, frames)
                        val pp = ((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                        onProgress((baseStart + pp * baseSpan).coerceIn(0f, 1f))
                        true
                    }
                }
                workingInput = tmpDc
                passIndex++
            }

            // 2. True De-Clip (adaptive headroom, zero fake dome)
            if (params.deClipEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpDeclip = File.createTempFile("uao_true_declip_", ".wav", tempDir)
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

            // 3. Transient-Safe De-Click (1..8 samples + stereo-linked transient protection)
            if (params.clickRepairEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpClick = File.createTempFile("uao_safe_declick_", ".wav", tempDir)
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

            // 4. Harmonic De-Hum (50/60 Hz × 5 harmonics) before spectral prominence when multi-pass
            if (applyHumMultiPass) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpHum = File.createTempFile("uao_dehum_", ".wav", tempDir)
                ownedTemps.add(tmpHum)
                AudioRestorationEngine.deHumAndDeHissWav(
                    inputWav = workingInput,
                    outputWav = tmpHum,
                    baseHumHz = humFreq,
                    deHumEnabled = true,
                    harmonics = HUM_HARMONICS,
                    deHissEnabled = false,
                    isCancelled = isCancelled
                )
                onProgress((baseStart + baseSpan).coerceIn(0f, 1f))
                workingInput = tmpHum
                passIndex++
            }

            // 5. Spectral Prominence (Mission 3 LOT 2 — 75% sqrt-Hann WOLA)
            if (params.spectralProminenceEnabled) {
                val baseStart = passIndex.toFloat() / totalPasses
                val baseSpan = 1f / totalPasses
                val tmpProm = File.createTempFile("uao_spec_prom_", ".wav", tempDir)
                ownedTemps.add(tmpProm)
                val pStats = AudioRestorationEngine.cleanSpectralProminenceWav(
                    inputWav = workingInput,
                    outputWav = tmpProm,
                    strength = params.spectralProminenceStrength.toDouble().coerceIn(0.0, 1.0),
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

            // 6. Robust edge silence trim computed on the CLEANED waveform via 10 ms RMS window
            // (so stray impulse clicks cannot block leading/trailing trim!)
            val workingFrames = WavCodec.readHeader(workingInput).totalFrames.coerceAtLeast(1L)
            endFrame = workingFrames
            if (params.trimEdges) {
                val threshLin = FftProcessor.dbToLinear(params.silenceDetectThresholdDb.toDouble())
                val rmsWinFrames = (sr / 100).coerceAtLeast(64) // 10 ms RMS window
                var winSq = 0.0
                var winCount = 0
                var winStart = 0L
                var foundStart = false
                var lastActiveEnd = 0L
                val dcSub = if (params.removeDcOffset && !applyDcUpfront) effectiveDc else 0.0

                WavCodec.streamFrames(workingInput, chunkFrames = safeChunk) { _, data, frames, offset ->
                    if (isCancelled()) throw InterruptedException("Cleaning canceled")
                    for (f in 0 until frames) {
                        var frameSq = 0.0
                        for (c in 0 until ch) {
                            val s = data[f * ch + c] - dcSub
                            frameSq += s * s
                        }
                        if (winCount == 0) winStart = offset + f
                        winSq += frameSq / ch.toDouble()
                        winCount++
                        if (winCount >= rmsWinFrames) {
                            val winRms = sqrt(winSq / winCount.toDouble())
                            if (winRms > threshLin) {
                                if (!foundStart) {
                                    startFrame = (winStart - (sr / 40)).coerceAtLeast(0L)
                                    foundStart = true
                                }
                                lastActiveEnd = offset + f
                            }
                            winSq = 0.0
                            winCount = 0
                        }
                    }
                    true
                }
                if (winCount > 0) {
                    val winRms = sqrt(winSq / winCount.toDouble())
                    if (winRms > threshLin) {
                        if (!foundStart) {
                            startFrame = (winStart - (sr / 40)).coerceAtLeast(0L)
                            foundStart = true
                        }
                        lastActiveEnd = workingFrames
                    }
                }
                if (foundStart) {
                    endFrame = (lastActiveEnd + (sr / 20)).coerceAtMost(workingFrames)
                }
            }

            // 7 & 8. Final pass: inline DC (if not applied upfront), HPF, inline 5-harmonic De-Hum,
            // stereo-linked Soft Noise Gate (hold + hysteresis), safety clamp & final TPDF dither.
            val hpf = Array(ch) {
                if (params.highPassEnabled) BiquadFilter.highPass(sr, params.highPassHz.toDouble())
                else BiquadFilter.identity()
            }
            val humNotches = if (applyHumInline) {
                Array(ch) {
                    Array(HUM_HARMONICS) { h ->
                        val f = humFreq * (h + 1)
                        if (f < sr * 0.45) BiquadFilter.notch(sr, f, HUM_NOTCH_Q) else BiquadFilter.identity()
                    }
                }
            } else emptyArray()

            val gateOpenLin = FftProcessor.dbToLinear(params.noiseGateThresholdDb.toDouble())
            val gateCloseLin = FftProcessor.dbToLinear((params.noiseGateThresholdDb - 3.0).toDouble()) // 3 dB hysteresis
            val gateHoldFrames = (sr * 0.040).toInt().coerceAtLeast(1) // 40 ms hold
            var holdCounter = 0
            var gateOpen = true
            var gateGain = 1.0
            val gateAttackCoeff = exp(-1.0 / (sr * 0.005))
            val gateReleaseCoeff = exp(-1.0 / (sr * 0.080))
            var gatedFrames = 0L

            val finalDcSub = if (params.removeDcOffset && !applyDcUpfront) effectiveDc else 0.0
            val finalStart = passIndex.toFloat() / totalPasses
            val finalSpan = 1f / totalPasses
            val outBuf = DoubleArray(safeChunk * ch) // pre-allocated outside streaming loop

            WavCodec.StreamingWavWriter(
                targetFile = outputWav,
                sampleRate = sr,
                channels = ch,
                bitsPerSample = targetBits,
                dither = needsBitReduction
            ).use { writer ->
                WavCodec.streamFrames(workingInput, chunkFrames = safeChunk) { _, interleaved, framesRead, framesOffset ->
                    if (isCancelled()) throw InterruptedException("Cleaning canceled")
                    var outCount = 0

                    for (f in 0 until framesRead) {
                        val globalFrame = framesOffset + f
                        if (globalFrame < startFrame || globalFrame >= endFrame) continue

                        var framePeak = 0.0
                        for (c in 0 until ch) {
                            var s = interleaved[f * ch + c]
                            if (finalDcSub != 0.0) s -= finalDcSub
                            if (params.highPassEnabled) s = hpf[c].process(s)
                            if (applyHumInline) {
                                val notchesC = humNotches[c]
                                for (h in 0 until HUM_HARMONICS) s = notchesC[h].process(s)
                            }
                            val a = abs(s)
                            if (a > framePeak) framePeak = a
                            outBuf[outCount * ch + c] = s
                        }

                        if (params.noiseGateEnabled) {
                            if (framePeak >= gateOpenLin) {
                                gateOpen = true
                                holdCounter = gateHoldFrames
                            } else if (framePeak < gateCloseLin) {
                                if (holdCounter > 0) holdCounter-- else gateOpen = false
                            }
                            val targetGain = if (gateOpen) 1.0 else 0.125
                            val coeff = if (targetGain > gateGain) gateAttackCoeff else gateReleaseCoeff
                            gateGain = coeff * gateGain + (1.0 - coeff) * targetGain
                            if (gateGain < 0.95) gatedFrames++
                            for (c in 0 until ch) outBuf[outCount * ch + c] *= gateGain
                        }

                        for (c in 0 until ch) outBuf[outCount * ch + c] = outBuf[outCount * ch + c].coerceIn(-1.0, 1.0)
                        outCount++
                    }

                    if (outCount > 0) writer.writeInterleaved(outBuf, outCount)
                    val passProgress = ((framesOffset + framesRead).toFloat() / workingFrames.toFloat()).coerceIn(0f, 1f)
                    onProgress((finalStart + passProgress * finalSpan).coerceIn(0f, 1f))
                    true
                }
            }

            return CleanStats(
                dcRemovedLinear = if (params.removeDcOffset) effectiveDc else 0.0,
                clicksRepaired = clicksRepaired,
                deClippedSamples = deClippedSamples,
                deHumApplied = params.deHumEnabled,
                framesTrimmedStart = startFrame,
                framesTrimmedEnd = (workingFrames - endFrame).coerceAtLeast(0L),
                gatedFrames = gatedFrames,
                spectralProminenceApplied = prominenceApplied,
                spectralProminenceReductionDb = prominenceReductionDb,
                spectralProminencePeakHz = prominencePeakHz,
                outputBitDepth = targetBits,
                ditherApplied = needsBitReduction,
                bypassedBitPerfect = false
            )
        } finally {
            ownedTemps.forEach { if (it.exists()) it.delete() }
        }
    }

    private fun measureMeanDcOffset(
        wavFile: File,
        channels: Int,
        chunkFrames: Int,
        isCancelled: () -> Boolean
    ): Double {
        var activeSum = 0.0
        var activeCount = 0L
        var allSum = 0.0
        var allCount = 0L
        WavCodec.streamFrames(wavFile, chunkFrames = chunkFrames) { _, data, frames, _ ->
            if (isCancelled()) throw InterruptedException("Cleaning canceled")
            val n = frames * channels
            for (i in 0 until n) {
                val v = data[i]
                allSum += v
                allCount++
                if (abs(v) > 1e-6) {
                    activeSum += v
                    activeCount++
                }
            }
            true
        }
        return when {
            activeCount > 0L -> activeSum / activeCount.toDouble()
            allCount > 0L -> allSum / allCount.toDouble()
            else -> 0.0
        }
    }
}
