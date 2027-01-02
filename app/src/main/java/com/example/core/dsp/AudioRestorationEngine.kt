package com.example.core.dsp

import com.example.core.audio.WavCodec
import com.example.core.models.AnalysisResult
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class DeClipStats(
    val clippedRunsDetected: Int,
    val clippedSamplesReconstructed: Int,
    val unreconstructableLongRuns: Int,
    val headroomScaleApplied: Double,
    val peakBeforeDbfs: Double,
    val peakAfterDbfs: Double,
    val thdBeforePercent: Double,
    val thdAfterPercent: Double,
    val honestLimitNote: String
)

data class SpectralDeNoiseStats(
    val estimatedNoiseFloorDbfs: Double,
    val framesProcessed: Int,
    val overSubtraction: Double,
    val spectralFloor: Double,
    val snrEstimateGainDb: Double
)

data class SpectralProminenceStats(
    val peakFrequencyHz: Int,
    val maxExcessDb: Double,
    val avgAttenuationDb: Double,
    val framesProcessed: Int,
    val resonances: List<SpectralResonance> = emptyList(),
    val fftSizeUsed: Int = 2048,
    val overlapRatio: Double = 0.75,
    val activeFramesAnalyzed: Int = 0,
    val outputFrames: Long = 0L,
    val honestNote: String = ""
)

data class DeClickStats(
    val clicksRepaired: Int,
    val cracklesRepaired: Int,
    val transientsProtected: Int
)

data class DeHumHissStats(
    val baseHumHz: Double,
    val harmonicsNotched: Int,
    val hissReductionApplied: Boolean
)

data class DeReverbStats(
    val framesProcessed: Int,
    val avgGainReductionDb: Double,
    val decayMs: Double,
    val strength: Double,
    val honestLimitNote: String
)

data class DistortionReductionStats(
    val kinksSoftened: Int,
    val peakBeforeDbfs: Double,
    val peakAfterDbfs: Double,
    val thdBeforePercent: Double,
    val thdAfterPercent: Double,
    val headroomScaleApplied: Double,
    val honestLimitNote: String
)

data class VocalRestoreParams(
    val dePlosiveEnabled: Boolean = true,
    val dePlosiveHz: Double = 95.0,
    val deBreathEnabled: Boolean = false,
    val deBreathAttenuationDb: Double = 8.0,
    val vocalDeClickEnabled: Boolean = true,
    val deEssEnabled: Boolean = true,
    val deEssFreqHz: Double = 6800.0,
    val deEssAmount: Double = 0.42,
    val vocalDeNoiseEnabled: Boolean = false,
    val deNoiseStrength: Double = 0.45,
    val clarityLiftDb: Double = 1.5,
    val warmthBodyDb: Double = 0.6
)

data class VocalRestoreStats(
    val plosivesTamed: Int,
    val breathsAttenuated: Int,
    val clicksRepaired: Int,
    val deNoiseApplied: Boolean
)

enum class ArtifactType(val label: String) {
    DIGITAL_CLIPPING("Digital Clipping"),
    IMPULSE_CLICK("Impulse Click / Pop"),
    HIGH_FREQ_HISS("Continuous High-Freq Hiss"),
    MAINS_HUM("Mains Hum (50/60 Hz)"),
    METALLIC_RINGING("Metallic / Narrow Resonance"),
    SUB_RUMBLE("Sub-Sonic Rumble / DC"),
    DROPOUT_DISCONTINUITY("Abnormal Dropout / Transition")
}

data class ArtifactFinding(
    val id: String,
    val type: ArtifactType,
    val startMs: Long,
    val endMs: Long,
    val freqLowHz: Int,
    val freqHighHz: Int,
    val severity: String,
    val confidencePercent: Int,
    val artisticRiskNote: String,
    val proposedAction: String,
    val canAutoRepair: Boolean
)

enum class SpectralRepairAction(val label: String) {
    ATTENUATE("Attenuate"),
    REPLACE_NEIGHBORS("Replace (Neighbor Blend)")
}

data class SpectralRepairRegion(
    val id: String = "sr_${System.nanoTime()}",
    val startMs: Long,
    val endMs: Long,
    val freqLowHz: Double,
    val freqHighHz: Double,
    val action: SpectralRepairAction = SpectralRepairAction.ATTENUATE,
    val attenuationDb: Double = 12.0
)

/**
 * Memory-bounded spectrogram tile for the Galaxy A05s Spectral Repair Studio.
 * Contains ONLY the requested time window — never the whole audio file in RAM.
 */
data class SpectrogramTile(
    val startMs: Long,
    val endMs: Long,
    val sampleRate: Int,
    val minFreqHz: Double,
    val maxFreqHz: Double,
    val cols: Int,
    val rows: Int,
    /** Normalized energy [0f..1f], row-major [col * rows + row] (low freq -> high freq). */
    val magnitudes: FloatArray
)

data class ReferenceMatchSuggestion(
    val lowDeltaDb: Double,
    val lowMidDeltaDb: Double,
    val presenceDeltaDb: Double,
    val highDeltaDb: Double,
    val loudnessDeltaLu: Double,
    val crestDeltaDb: Double,
    val stereoCorrDelta: Double,
    val recommendedNodes: List<String>,
    val explanation: String
)

/**
 * V11 Authoritative Audio Restoration & Repair Engine.
 * Zero fake gain-only "de-clip" or gate-disguised "de-noise":
 * - True cubic Hermite plateau reconstruction De-Clip (with headroom scaling & THD telemetry)
 * - True STFT 1024-pt Hann Overlap-Add Spectral De-Noise (strictly distinct from Noise Gate)
 * - Cross-chunk Transient-Safe De-Click & De-Crackle (protects percussive attacks)
 * - Harmonic De-Hum (50/60 Hz harmonics 1..5) + Adaptive High-Freq De-Hiss
 * - Dedicated Vocal Restoration pipeline (De-Plosive, De-Breath, De-Click, De-Ess, De-Noise, Clarity)
 * - AI Artifact Cleaner diagnostics (with artistic-content safety guards)
 * - Bounded-memory STFT Spectrogram Tiles & surgical Spectral Repair
 * - Bounded Reference Matching analysis
 */
object AudioRestorationEngine {

    private const val STFT_SIZE = 1024
    private const val STFT_HOP = 512 // 50% overlap -> exact COLA with periodic Hann window
    private const val MAX_RECONSTRUCT_RUN = 96
    private const val DEFAULT_CLIP_THRESHOLD = 0.992

    // -------------------------------------------------------------------------
    // A. TRUE DE-CLIP RECONSTRUCTION (Cubic Hermite Spline over Clipped Plateaus)
    // -------------------------------------------------------------------------

    fun trueDeClipWav(
        inputWav: File,
        outputWav: File,
        clipThreshold: Double = DEFAULT_CLIP_THRESHOLD,
        strength: Double = 0.85,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): DeClipStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val thr = clipThreshold.coerceIn(0.85, 0.9999)
        val blend = strength.coerceIn(0.1, 1.0)

        // First quick pass: measure global max, locate first clipped run for accurate THD telemetry,
        // and simulate Hermite crests to compute ONLY the headroom actually required!
        var peakBefore = 0.0
        var totalRuns = 0
        var totalLongRuns = 0
        var firstClipFrame = -1L
        val runOpen = BooleanArray(ch)
        val runLen = IntArray(ch)
        var maxEstReconstructedPeak = 0.0

        val scanOverlap = MAX_RECONSTRUCT_RUN + 8
        val scanCore = 4096
        val scanWork = Array(ch) { DoubleArray(scanCore + scanOverlap * 2) }
        val scanCarry = Array(ch) { DoubleArray(scanOverlap) }
        var scanCarryCount = 0

        WavCodec.streamFrames(inputWav, chunkFrames = scanCore) { _, buf, frames, offset ->
            if (isCancelled()) throw InterruptedException("De-Clip cancelled")
            for (f in 0 until frames) {
                for (c in 0 until ch) {
                    val s = buf[f * ch + c]
                    val a = abs(s)
                    if (a > peakBefore) peakBefore = a
                    if (a >= thr) {
                        if (firstClipFrame < 0L) firstClipFrame = offset + f
                        if (!runOpen[c]) {
                            runOpen[c] = true
                            runLen[c] = 1
                        } else {
                            runLen[c]++
                        }
                    } else if (runOpen[c]) {
                        totalRuns++
                        if (runLen[c] > MAX_RECONSTRUCT_RUN) totalLongRuns++
                        runOpen[c] = false
                        runLen[c] = 0
                    }
                }
            }
            val len = scanCarryCount + frames
            for (c in 0 until ch) {
                for (i in 0 until scanCarryCount) scanWork[c][i] = scanCarry[c][i]
                for (i in 0 until frames) scanWork[c][scanCarryCount + i] = buf[i * ch + c]
                reconstructChannelDeClip(scanWork[c], len, thr, blend)
                for (i in 0 until (len - scanOverlap).coerceAtLeast(0)) {
                    val a = abs(scanWork[c][i])
                    if (a > maxEstReconstructedPeak) maxEstReconstructedPeak = a
                }
            }
            val keep = minOf(scanOverlap, len)
            for (c in 0 until ch) System.arraycopy(scanWork[c], len - keep, scanCarry[c], 0, keep)
            scanCarryCount = keep
            true
        }
        for (c in 0 until ch) {
            if (runOpen[c]) {
                totalRuns++
                if (runLen[c] > MAX_RECONSTRUCT_RUN) totalLongRuns++
            }
            for (i in 0 until scanCarryCount) {
                val a = abs(scanCarry[c][i])
                if (a > maxEstReconstructedPeak) maxEstReconstructedPeak = a
            }
        }

        // Capture a 2048-frame diagnostic window centered around the first clipped run (instead of always frame 0!)
        val diagSize = minOf(2048, totalFrames.toInt().coerceAtLeast(64))
        val diagStart = if (firstClipFrame >= 0L) {
            (firstClipFrame - diagSize / 2).coerceIn(0L, (totalFrames - diagSize).coerceAtLeast(0L))
        } else 0L
        val diagBefore = DoubleArray(diagSize)
        var diagFill = 0
        WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, offset ->
            if (diagFill >= diagSize) return@streamFrames false
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf >= diagStart && diagFill < diagSize) {
                    diagBefore[diagFill++] = buf[f * ch]
                }
            }
            true
        }

        // Estimate dominant fundamental frequency in diagBefore (for honest THD telemetry centered on firstClipFrame)
        val thdWinLen = minOf(1024, diagBefore.size)
        val thdOffset = ((diagBefore.size - thdWinLen) / 2).coerceAtLeast(0)
        val diagBeforeCenter = diagBefore.copyOfRange(thdOffset, thdOffset + thdWinLen)
        val fundHz = estimateDominantFreq(diagBeforeCenter, sr)
        val thdBefore = if (fundHz > 20.0 && diagBeforeCenter.size >= 1024) {
            FftProcessor.computeThdPercent(diagBeforeCenter, sr, fundHz)
        } else 0.0

        // Adaptive headroom scaling: ONLY attenuates when reconstructed crests genuinely exceed 0.999 full scale!
        // When heavy clipping IS reconstructed above full scale, pull peak safely below -1.0 dBFS (0.88 = -1.11 dBFS).
        val headroomScale = if (totalRuns > 0 && maxEstReconstructedPeak > 0.999) {
            (0.88 / maxEstReconstructedPeak).coerceIn(0.55, 0.90)
        } else 1.0
        var reconstructedSamples = 0
        var peakAfter = 0.0
        val diagAfter = DoubleArray(diagSize)
        var diagAfterFill = 0
        var emittedTotal = 0L

        // Streaming overlapped window: process chunks with carry-over tail so clipped runs across chunk edges reconstruct cleanly
        val overlap = MAX_RECONSTRUCT_RUN + 8
        val chunkCore = 4096
        val workBuf = Array(ch) { DoubleArray(chunkCore + overlap * 2) }
        val carryIn = Array(ch) { DoubleArray(overlap) }
        var carryCount = 0

        // First write to raw un-scaled? Actually we know headroomScale up front so single streaming pass!
        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val outInterleaved = DoubleArray((chunkCore + overlap) * ch)

            WavCodec.streamFrames(inputWav, chunkFrames = chunkCore) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("De-Clip cancelled")
                val totalLen = carryCount + frames
                for (c in 0 until ch) {
                    for (i in 0 until carryCount) workBuf[c][i] = carryIn[c][i]
                    for (i in 0 until frames) workBuf[c][carryCount + i] = buf[i * ch + c]
                    reconstructedSamples += reconstructChannelDeClip(
                        workBuf[c], totalLen, thr, blend
                    )
                }

                // Emit everything except the last `overlap` samples (which carry into next chunk)
                val isLastChunk = (offset + frames) >= totalFrames
                val emitFrames = if (isLastChunk) totalLen else (totalLen - overlap).coerceAtLeast(0)
                if (emitFrames > 0) {
                    for (f in 0 until emitFrames) {
                        for (c in 0 until ch) {
                            val v = (workBuf[c][f] * headroomScale).coerceIn(-0.999, 0.999)
                            outInterleaved[f * ch + c] = v
                            val av = abs(v)
                            if (av > peakAfter) peakAfter = av
                        }
                        val gf = emittedTotal + f
                        if (gf >= diagStart && diagAfterFill < diagAfter.size) {
                            diagAfter[diagAfterFill++] = outInterleaved[f * ch]
                        }
                    }
                    writer.writeInterleaved(outInterleaved, emitFrames)
                    emittedTotal += emitFrames
                }

                if (!isLastChunk) {
                    val keep = minOf(overlap, totalLen)
                    val startKeep = totalLen - keep
                    for (c in 0 until ch) {
                        System.arraycopy(workBuf[c], startKeep, carryIn[c], 0, keep)
                    }
                    carryCount = keep
                } else {
                    carryCount = 0
                }
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
        }

        val diagAfterCenter = diagAfter.copyOfRange(thdOffset, thdOffset + thdWinLen)
        val thdAfter = if (fundHz > 20.0 && diagAfterCenter.size >= 1024) {
            FftProcessor.computeThdPercent(diagAfterCenter, sr, fundHz)
        } else 0.0

        val note = when {
            totalRuns == 0 -> "No clipped plateaus detected above ${"%.3f".format(thr)} — signal preserved cleanly."
            totalLongRuns > 0 -> "$totalLongRuns severely flattened plateau(s) (> $MAX_RECONSTRUCT_RUN samples) capped conservatively; complete recovery of sustained hard-clip is mathematically impossible."
            else -> "Cubic Hermite spline reconstructed $reconstructedSamples clipped sample(s) across $totalRuns plateau(s) with headroom scaling (${"%.2f".format(headroomScale)}x)."
        }

        return DeClipStats(
            clippedRunsDetected = totalRuns,
            clippedSamplesReconstructed = reconstructedSamples,
            unreconstructableLongRuns = totalLongRuns,
            headroomScaleApplied = headroomScale,
            peakBeforeDbfs = FftProcessor.linearToDb(peakBefore),
            peakAfterDbfs = FftProcessor.linearToDb(peakAfter),
            thdBeforePercent = thdBefore,
            thdAfterPercent = thdAfter,
            honestLimitNote = note
        )
    }

    /**
     * Reconstructs flat-topped clipped runs inside [samples][0..length-1] using cubic Hermite interpolation
     * guided by exact pre-run and post-run slopes (derivative matching).
     */
    internal fun reconstructChannelDeClip(
        samples: DoubleArray,
        length: Int,
        threshold: Double,
        strength: Double
    ): Int {
        var repaired = 0
        var i = 0
        while (i < length) {
            if (abs(samples[i]) >= threshold) {
                val sign = if (samples[i] >= 0.0) 1.0 else -1.0
                val start = i
                while (i < length && abs(samples[i]) >= threshold && (samples[i] * sign >= 0.0)) {
                    i++
                }
                val end = i - 1
                val runLen = end - start + 1
                if (start >= 2 && end <= length - 3) {
                    val leftIdx = start - 1
                    val rightIdx = end + 1
                    val y0 = samples[leftIdx]
                    val y1 = samples[rightIdx]
                    // Estimate incoming and outgoing slopes from unclipped neighbors
                    val m0 = (samples[leftIdx] - samples[leftIdx - 1]).coerceIn(-0.45, 0.45)
                    val m1 = (samples[rightIdx + 1] - samples[rightIdx]).coerceIn(-0.45, 0.45)
                    val span = (rightIdx - leftIdx).toDouble()

                    if (runLen <= MAX_RECONSTRUCT_RUN) {
                        for (k in start..end) {
                            val t = (k - leftIdx).toDouble() / span
                            val t2 = t * t
                            val t3 = t2 * t
                            // Cubic Hermite basis functions
                            val h00 = 2.0 * t3 - 3.0 * t2 + 1.0
                            val h10 = t3 - 2.0 * t2 + t
                            val h01 = -2.0 * t3 + 3.0 * t2
                            val h11 = t3 - t2
                            var est = h00 * y0 + h10 * (m0 * span) + h01 * y1 + h11 * (m1 * span)
                            // Allow genuine sinusoidal crest recovery up to 1.62x clip threshold without re-flattening
                            val maxAllowed = threshold * 1.62
                            est = est.coerceIn(-maxAllowed, maxAllowed)
                            // Ensure reconstructed crest follows the clipped sign polarity
                            if (sign > 0 && est < samples[k] * 0.99) est = max(est, samples[k])
                            if (sign < 0 && est > samples[k] * 0.99) est = min(est, samples[k])
                            samples[k] = samples[k] * (1.0 - strength) + est * strength
                            repaired++
                        }
                    } else {
                        // Long sustained plateau (> MAX_RECONSTRUCT_RUN): honestly leave flat content un-invented.
                        // Never fabricate synthetic sine domes; caller reports unreconstructableLongRuns cleanly.
                    }
                }
            } else {
                i++
            }
        }
        return repaired
    }

    // -------------------------------------------------------------------------
    // B. TRUE SPECTRAL DE-NOISE (STFT 2048-pt sqrt-Hann 75% WOLA, stereo-linked)
    // -------------------------------------------------------------------------

    fun spectralDeNoiseWav(
        inputWav: File,
        outputWav: File,
        strength: Double = 0.65,
        overSubtraction: Double = 1.6,
        spectralFloor: Double = 0.08,
        noiseStartMs: Long? = null,
        noiseEndMs: Long? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): SpectralDeNoiseStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val fftSize = if (sr > 48000) 4096 else 2048
        val hop = fftSize / 4 // 75% overlap WOLA
        val half = fftSize / 2
        val bins = half + 1
        val periodicHann = DoubleArray(fftSize) { i -> 0.5 * (1.0 - cos(2.0 * PI * i / fftSize)) }
        val sqrtHann = DoubleArray(fftSize) { i -> sqrt(periodicHann[i].coerceAtLeast(0.0)) }
        val winSum = periodicHann.sum().coerceAtLeast(1.0)
        val calScale = 2.0 / winSum // exact dBFS amplitude calibration
        val olaNorm = 1.0 / 2.0     // 75% overlap sqrt-Hann^2 sums to 2.0

        val alpha = (overSubtraction * strength.coerceIn(0.1, 1.0)).coerceIn(0.4, 3.2)
        val beta = spectralFloor.coerceIn(0.02, 0.45)

        // Pass 1: Estimate stationary noise spectrum per frequency bin from quietest frames (or user selection)
        val noiseProfile = estimateNoiseProfileWola(inputWav, sr, ch, fftSize, sqrtHann, noiseStartMs, noiseEndMs, isCancelled)
        val avgNoiseMag = noiseProfile.average().coerceAtLeast(1e-8)
        val estNoiseDb = FftProcessor.linearToDb(avgNoiseMag * calScale)

        // Pass 2: Stereo-linked 75% sqrt-Hann WOLA with exact frame count preservation
        val real = Array(ch) { DoubleArray(fftSize) }
        val imag = Array(ch) { DoubleArray(fftSize) }
        val magLink = DoubleArray(bins)
        val gain = DoubleArray(bins)
        val smoothGain = DoubleArray(bins)
        val prevGain = DoubleArray(bins) { 1.0 }

        val inRing = Array(ch) { DoubleArray(fftSize) }
        val olaOut = Array(ch) { DoubleArray(fftSize) }
        val inHop = Array(ch) { DoubleArray(hop) }
        val outChunk = DoubleArray(hop * ch)
        val latencyFrames = (fftSize - hop).toLong()
        var hopFill = 0
        var hopIndex = 0L
        var emittedFrames = 0L
        var framesProcessed = 0
        var totalGainSum = 0.0
        var totalGainCount = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val processHop = {
                for (c in 0 until ch) {
                    System.arraycopy(inRing[c], hop, inRing[c], 0, fftSize - hop)
                    System.arraycopy(inHop[c], 0, inRing[c], fftSize - hop, hop)
                    for (i in 0 until fftSize) {
                        real[c][i] = inRing[c][i] * sqrtHann[i]
                        imag[c][i] = 0.0
                    }
                    FftProcessor.fft(real[c], imag[c])
                }
                // Stereo-linked bin magnitude (max |L|, |R|) preserves stereo image & catches out-of-phase noise
                for (k in 0 until bins) {
                    var m = 0.0
                    for (c in 0 until ch) {
                        val mc = hypot(real[c][k], imag[c][k])
                        if (mc > m) m = mc
                    }
                    magLink[k] = m
                    val nMag = noiseProfile[k]
                    gain[k] = if (m > 1e-12) ((m - alpha * nMag) / m).coerceIn(beta, 1.0) else beta
                }
                // 3-bin frequency smoothing + asymmetric attack/release temporal smoothing (anti musical-noise)
                for (k in 0 until bins) {
                    val gL = gain[(k - 1).coerceAtLeast(0)]
                    val gC = gain[k]
                    val gR = gain[(k + 1).coerceAtMost(bins - 1)]
                    val fSmooth = 0.2 * gL + 0.6 * gC + 0.2 * gR
                    val coeff = if (fSmooth > prevGain[k]) 0.35 else 0.72 // faster open on transients
                    val tSmooth = coeff * prevGain[k] + (1.0 - coeff) * fSmooth
                    prevGain[k] = tSmooth
                    smoothGain[k] = tSmooth
                    totalGainSum += tSmooth
                    totalGainCount++
                }
                for (c in 0 until ch) {
                    for (k in 0 until bins) {
                        val g = smoothGain[k]
                        real[c][k] *= g
                        imag[c][k] *= g
                        if (k in 1 until half) {
                            val mirror = fftSize - k
                            real[c][mirror] *= g
                            imag[c][mirror] *= g
                        }
                    }
                    FftProcessor.ifft(real[c], imag[c])
                    for (i in 0 until fftSize) {
                        olaOut[c][i] += real[c][i] * sqrtHann[i] * olaNorm
                    }
                    for (i in 0 until hop) {
                        outChunk[i * ch + c] = olaOut[c][i].coerceIn(-1.0, 1.0)
                    }
                    System.arraycopy(olaOut[c], hop, olaOut[c], 0, fftSize - hop)
                    for (i in (fftSize - hop) until fftSize) olaOut[c][i] = 0.0
                }
                val hopStart = hopIndex * hop
                var emitCount = 0
                for (i in 0 until hop) {
                    val gp = hopStart + i
                    if (gp >= latencyFrames && emittedFrames < totalFrames) {
                        if (emitCount != i) {
                            for (c in 0 until ch) outChunk[emitCount * ch + c] = outChunk[i * ch + c]
                        }
                        emitCount++
                        emittedFrames++
                    }
                }
                if (emitCount > 0) writer.writeInterleaved(outChunk, emitCount)
                hopIndex++
                framesProcessed++
            }

            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Spectral De-Noise cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == hop) {
                        processHop()
                        hopFill = 0
                    }
                }
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
            // Exact zero-padded tail flush (zero truncation, zero unwindowed jump)
            var guard = 0
            while (emittedFrames < totalFrames && guard < 16) {
                for (c in 0 until ch) {
                    for (i in hopFill until hop) inHop[c][i] = 0.0
                }
                processHop()
                hopFill = 0
                guard++
            }
        }

        val meanGain = if (totalGainCount > 0) (totalGainSum / totalGainCount).coerceIn(beta, 1.0) else 1.0
        val snrGainEstDb = (-20.0 * log10(meanGain)).coerceIn(0.0, 24.0)

        return SpectralDeNoiseStats(
            estimatedNoiseFloorDbfs = estNoiseDb,
            framesProcessed = framesProcessed,
            overSubtraction = alpha,
            spectralFloor = beta,
            snrEstimateGainDb = snrGainEstDb
        )
    }

    private fun estimateNoiseProfileWola(
        wavFile: File,
        sr: Int,
        ch: Int,
        fftSize: Int,
        window: DoubleArray,
        noiseStartMs: Long?,
        noiseEndMs: Long?,
        isCancelled: () -> Boolean
    ): DoubleArray {
        val bins = fftSize / 2 + 1
        val real = DoubleArray(fftSize)
        val imag = DoubleArray(fftSize)
        val frameMags = ArrayList<Pair<Double, DoubleArray>>(64)
        val startFrame = noiseStartMs?.let { (it * sr) / 1000L } ?: 0L
        val endFrame = noiseEndMs?.let { (it * sr) / 1000L } ?: Long.MAX_VALUE
        val stride = (fftSize * 2).toLong()
        var nextCapture = startFrame
        val ring = Array(ch) { DoubleArray(fftSize) }
        var ringFill = 0

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, buf, frames, offset ->
            if (isCancelled()) throw InterruptedException("Noise profile scan cancelled")
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf < startFrame || gf > endFrame) continue
                if (ringFill > 0 || gf >= nextCapture) {
                    for (c in 0 until ch) ring[c][ringFill] = buf[f * ch + c]
                    ringFill++
                    if (ringFill == fftSize) {
                        val mag = DoubleArray(bins)
                        var energy = 0.0
                        for (c in 0 until ch) {
                            for (i in 0 until fftSize) {
                                real[i] = ring[c][i] * window[i]
                                imag[i] = 0.0
                            }
                            FftProcessor.fft(real, imag)
                            for (k in 0 until bins) {
                                val mc = hypot(real[k], imag[k])
                                if (mc > mag[k]) mag[k] = mc
                            }
                        }
                        for (k in 0 until bins) energy += mag[k] * mag[k]
                        frameMags.add(energy to mag)
                        ringFill = 0
                        nextCapture = gf + stride
                        if (frameMags.size >= 96) return@streamFrames false
                    }
                }
            }
            true
        }
        val profile = DoubleArray(bins)
        if (frameMags.isEmpty()) return profile
        val selected = if (noiseStartMs != null && noiseEndMs != null) {
            frameMags
        } else {
            frameMags.sortedBy { it.first }.take((frameMags.size / 4).coerceAtLeast(1))
        }
        for (k in 0 until bins) {
            val vals = DoubleArray(selected.size) { selected[it].second[k] }.sortedArray()
            profile[k] = vals[vals.size / 2] // robust median noise spectrum
        }
        return profile
    }

    // -------------------------------------------------------------------------
    // B2. SPECTRAL PROMINENCE & RESONANCE CLEANER (Mission 3 LOT 2 — 75% WOLA)
    // -------------------------------------------------------------------------

    fun cleanSpectralProminenceWav(
        inputWav: File,
        outputWav: File,
        strength: Double = 0.65,
        thresholdDb: Double = 6.0,
        maxDepthDb: Double = 14.0,
        sharpness: Double = 0.65,
        minFreqHz: Double = 35.0,
        maxFreqHz: Double = 18500.0,
        attackMs: Double = 12.0,
        releaseMs: Double = 110.0,
        dryWet: Double = 1.0,
        smoothOctaves: Double = 0.5,
        resonanceOverrides: Map<String, Pair<Boolean, Double?>> = emptyMap(),
        soloResonanceId: String? = null,
        detectOnly: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): SpectralProminenceStats = SpectralProminenceEngine.processWav(
        inputWav = inputWav,
        outputWav = outputWav,
        config = SpectralProminenceConfig(
            strength = strength,
            thresholdDb = thresholdDb,
            maxDepthDb = maxDepthDb,
            sharpness = sharpness,
            minFreqHz = minFreqHz,
            maxFreqHz = maxFreqHz,
            attackMs = attackMs,
            releaseMs = releaseMs,
            dryWet = dryWet,
            smoothOctaves = smoothOctaves,
            resonanceOverrides = resonanceOverrides,
            soloResonanceId = soloResonanceId,
            detectOnly = detectOnly
        ),
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    // -------------------------------------------------------------------------
    // C. TRANSIENT-SAFE DE-CLICK & DE-CRACKLE (Cross-chunk buffer!)
    // -------------------------------------------------------------------------

    fun deClickAndDeCrackleWav(
        inputWav: File,
        outputWav: File,
        clickSensitivity: Double = 0.65,
        crackleSensitivity: Double = 0.35,
        protectTransients: Boolean = true,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): DeClickStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        val clickThr = (1.05 - clickSensitivity.coerceIn(0.05, 0.98) * 0.78).coerceIn(0.18, 0.95)
        val crackleThr = (0.55 - crackleSensitivity.coerceIn(0.0, 0.98) * 0.40).coerceIn(0.10, 0.55)

        val overlap = 24
        val core = 4096
        val maxClickWidth = 8
        val work = Array(ch) { DoubleArray(core + overlap * 2) }
        val carry = Array(ch) { DoubleArray(overlap) }
        var carryCount = 0

        var clicks = 0
        var crackles = 0
        var protectedCount = 0

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val outBuf = DoubleArray((core + overlap) * ch)
            WavCodec.streamFrames(inputWav, chunkFrames = core) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("De-Click cancelled")
                val len = carryCount + frames
                for (c in 0 until ch) {
                    for (i in 0 until carryCount) work[c][i] = carry[c][i]
                    for (i in 0 until frames) work[c][carryCount + i] = buf[i * ch + c]
                }

                // Multi-sample (1..8) + single-sample click repair with stereo-linked transient protection
                var i = 4
                val limit = (len - maxClickWidth - 3).coerceAtLeast(4)
                while (i < limit) {
                    var anyJump = false
                    var jumpChannelPeak = 0.0
                    for (c in 0 until ch) {
                        val d = abs(work[c][i] - work[c][i - 1])
                        if (d > clickThr) {
                            anyJump = true
                            if (d > jumpChannelPeak) jumpChannelPeak = d
                        }
                    }
                    if (anyJump) {
                        // Search 1..maxClickWidth samples ahead for return to pre-click trajectory
                        var matchedEnd = -1
                        for (width in 1..maxClickWidth) {
                            val j = i + width
                            if (j + 1 >= len) break
                            var allReturned = true
                            var anyChannelClick = false
                            for (c in 0 until ch) {
                                val w = work[c]
                                val dIn = abs(w[i] - w[i - 1])
                                if (dIn > clickThr) {
                                    anyChannelClick = true
                                    val dOut = abs(w[j] - w[j - 1])
                                    val span = abs(w[j] - w[i - 1])
                                    // For 1-sample spike, match tight Catmull-Rom criterion; for 2..8, verify clean return & drop back down
                                    val ok = if (width == 1) {
                                        dOut > clickThr && span < min(dIn, dOut) * 0.60
                                    } else {
                                        dOut > clickThr * 0.70 && span < min(dIn, dOut) * 0.65
                                    }
                                    if (!ok) allReturned = false
                                }
                            }
                            if (anyChannelClick && allReturned) {
                                matchedEnd = j - 1
                                break
                            }
                        }

                        if (matchedEnd >= i) {
                            // Stereo-linked transient check strictly BEFORE i and AFTER matchedEnd
                            // (so the click's own plateau samples never fool the transient protector!)
                            var maxBeforeRms = 0.0
                            var maxAfterRms = 0.0
                            for (c in 0 until ch) {
                                val w = work[c]
                                val bRms = sqrt((w[i - 4] * w[i - 4] + w[i - 3] * w[i - 3] + w[i - 2] * w[i - 2] + w[i - 1] * w[i - 1]) * 0.25)
                                val aStart = (matchedEnd + 1).coerceAtMost(len - 1)
                                val aEnd = (matchedEnd + 4).coerceAtMost(len - 1)
                                var aSq = 0.0
                                var aCnt = 0
                                for (a in aStart..aEnd) { aSq += w[a] * w[a]; aCnt++ }
                                val aRms = if (aCnt > 0) sqrt(aSq / aCnt) else 0.0
                                if (bRms > maxBeforeRms) maxBeforeRms = bRms
                                if (aRms > maxAfterRms) maxAfterRms = aRms
                            }
                            val sustainedJump = protectTransients && (maxAfterRms > maxBeforeRms * 2.2 + 0.08)
                            if (sustainedJump) {
                                protectedCount++
                            } else {
                                val width = matchedEnd - i + 1
                                for (c in 0 until ch) {
                                    val w = work[c]
                                    if (abs(w[i] - w[i - 1]) > clickThr) {
                                        val leftIdx = i - 1
                                        val rightIdx = matchedEnd + 1
                                        if (width == 1) {
                                            val est = (-w[i - 2] + 9.0 * w[leftIdx] + 9.0 * w[rightIdx] - w[i + 2]) / 16.0
                                            w[i] = est.coerceIn(-1.0, 1.0)
                                        } else {
                                            val y0 = w[leftIdx]
                                            val y1 = w[rightIdx]
                                            val m0 = (w[leftIdx] - w[leftIdx - 1]).coerceIn(-0.35, 0.35)
                                            val m1 = (w[rightIdx + 1] - w[rightIdx]).coerceIn(-0.35, 0.35)
                                            val span = (rightIdx - leftIdx).toDouble()
                                            for (k in i..matchedEnd) {
                                                val t = (k - leftIdx).toDouble() / span
                                                val t2 = t * t
                                                val t3 = t2 * t
                                                val est = (2.0 * t3 - 3.0 * t2 + 1.0) * y0 +
                                                    (t3 - 2.0 * t2 + t) * (m0 * span) +
                                                    (-2.0 * t3 + 3.0 * t2) * y1 +
                                                    (t3 - t2) * (m1 * span)
                                                w[k] = est.coerceIn(-1.0, 1.0)
                                            }
                                        }
                                    }
                                }
                                clicks++
                            }
                            i = matchedEnd + 1
                            continue
                        }
                    }

                    // Secondary crackle pass for subtle 1-sample ticks
                    if (crackleSensitivity > 0.05) {
                        for (c in 0 until ch) {
                            val w = work[c]
                            val s = w[i]; val p1 = w[i - 1]; val n1 = w[i + 1]
                            val dPrev = abs(s - p1); val dNext = abs(n1 - s); val neighborDiff = abs(n1 - p1)
                            if (dPrev > crackleThr && dNext > crackleThr && neighborDiff < crackleThr * 0.50) {
                                val bRms = sqrt((w[i - 4] * w[i - 4] + w[i - 3] * w[i - 3] + w[i - 2] * w[i - 2] + p1 * p1) * 0.25)
                                val aRms = sqrt((n1 * n1 + w[i + 2] * w[i + 2] + w[i + 3] * w[i + 3] + w[i + 4] * w[i + 4]) * 0.25)
                                if (protectTransients && aRms > bRms * 2.2 + 0.08) protectedCount++
                                else {
                                    w[i] = 0.5 * (p1 + n1)
                                    crackles++
                                }
                            }
                        }
                    }
                    i++
                }

                val isLast = (offset + frames) >= totalFrames
                val emit = if (isLast) len else (len - overlap).coerceAtLeast(0)
                if (emit > 0) {
                    for (f in 0 until emit) {
                        for (c in 0 until ch) outBuf[f * ch + c] = work[c][f].coerceIn(-1.0, 1.0)
                    }
                    writer.writeInterleaved(outBuf, emit)
                }
                if (!isLast) {
                    val keep = minOf(overlap, len)
                    for (c in 0 until ch) System.arraycopy(work[c], len - keep, carry[c], 0, keep)
                    carryCount = keep
                } else {
                    carryCount = 0
                }
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
        }
        return DeClickStats(clicks, crackles, protectedCount)
    }

    // -------------------------------------------------------------------------
    // D. HARMONIC DE-HUM (50/60 Hz x 1..5) + ADAPTIVE DE-HISS
    // -------------------------------------------------------------------------

    fun deHumAndDeHissWav(
        inputWav: File,
        outputWav: File,
        baseHumHz: Double = 50.0,
        deHumEnabled: Boolean = true,
        harmonics: Int = 5,
        deHissEnabled: Boolean = false,
        hissCutDb: Double = 4.5,
        isCancelled: () -> Boolean = { false }
    ): DeHumHissStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val numH = harmonics.coerceIn(1, 6)
        val base = if (baseHumHz >= 55.0) 60.0 else 50.0

        val notches = if (deHumEnabled) {
            Array(ch) {
                Array(numH) { h ->
                    val freq = base * (h + 1)
                    if (freq < sr * 0.45) BiquadFilter.notch(sr, freq, 14.0) else BiquadFilter.identity()
                }
            }
        } else emptyArray()

        // Adaptive HF hiss tamer: gently pulls down > 5 kHz only when high-band energy is quiet continuous hiss
        val hfSplit = Array(ch) { BiquadFilter.highPass(sr, 5200.0, 0.707) }
        val hissCutMax = 1.0 - FftProcessor.dbToLinear(-hissCutDb.coerceIn(0.5, 12.0))
        val rel = exp(-1.0 / (0.045 * sr))
        var hfEnv = 0.0

        val hiScratch = DoubleArray(ch)
        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("De-Hum/De-Hiss cancelled")
                for (f in 0 until frames) {
                    var hfPeak = 0.0
                    for (c in 0 until ch) {
                        var s = buf[f * ch + c]
                        if (deHumEnabled) {
                            for (h in 0 until numH) s = notches[c][h].process(s)
                        }
                        buf[f * ch + c] = s
                        if (deHissEnabled) {
                            val hi = hfSplit[c].process(s)
                            hiScratch[c] = hi
                            hfPeak = max(hfPeak, abs(hi))
                        }
                    }
                    // Stereo-linked envelope updated ONCE per frame so L & R receive identical gain (zero crosstalk/shift)
                    val hissFactor = if (deHissEnabled) {
                        hfEnv = if (hfPeak > hfEnv) hfPeak else rel * hfEnv + (1.0 - rel) * hfPeak
                        if (hfEnv < 0.04) hissCutMax else (hissCutMax * (0.04 / hfEnv)).coerceIn(0.0, hissCutMax)
                    } else 0.0
                    for (c in 0 until ch) {
                        var s = buf[f * ch + c]
                        if (deHissEnabled) s -= hiScratch[c] * hissFactor
                        buf[f * ch + c] = s.coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(buf, frames)
                true
            }
        }
        return DeHumHissStats(baseHumHz = base, harmonicsNotched = if (deHumEnabled) numH else 0, hissReductionApplied = deHissEnabled)
    }

    // -------------------------------------------------------------------------
    // E. DEDICATED VOCAL RESTORATION PIPELINE (Preserves Natural Breaths)
    // -------------------------------------------------------------------------

    fun vocalRestoreWav(
        inputWav: File,
        outputWav: File,
        params: VocalRestoreParams,
        tempDir: File,
        isCancelled: () -> Boolean = { false }
    ): VocalRestoreStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        tempDir.mkdirs()
        val temps = mutableListOf<File>()
        var current = inputWav
        var clicks = 0
        var plosives = 0
        var breaths = 0
        try {
            if (params.vocalDeClickEnabled) {
                val tmp = File.createTempFile("v11_voc_click_", ".wav", tempDir)
                temps.add(tmp)
                clicks = deClickAndDeCrackleWav(current, tmp, clickSensitivity = 0.60, crackleSensitivity = 0.25, protectTransients = true, isCancelled = isCancelled).clicksRepaired
                current = tmp
            }
            if (params.vocalDeNoiseEnabled) {
                val tmp = File.createTempFile("v11_voc_dn_", ".wav", tempDir)
                temps.add(tmp)
                spectralDeNoiseWav(current, tmp, strength = params.deNoiseStrength.coerceIn(0.15, 0.8), overSubtraction = 1.2, spectralFloor = 0.14, isCancelled = isCancelled)
                current = tmp
            }

            val h = WavCodec.readHeader(current)
            val sr = h.sampleRate
            val ch = h.channels.coerceIn(1, 2)
            val subLp = Array(ch) { BiquadFilter.lowPass(sr, params.dePlosiveHz.coerceIn(60.0, 140.0), 0.707) }
            val warmth = Array(ch) { BiquadFilter.peakingEq(sr, 220.0, 1.0, params.warmthBodyDb.coerceIn(-4.0, 4.0)) }
            val clarity = Array(ch) { BiquadFilter.peakingEq(sr, 3300.0, 1.1, params.clarityLiftDb.coerceIn(-3.0, 5.0)) }
            val sibBp = Array(ch) { BiquadFilter.bandPass(sr, params.deEssFreqHz.coerceIn(4500.0, 9500.0), 2.1) }
            val breathBp = Array(ch) { BiquadFilter.bandPass(sr, 2400.0, 0.9) }

            val breathMinGain = FftProcessor.dbToLinear(-params.deBreathAttenuationDb.coerceIn(2.0, 14.0))
            var subEnv = 0.0
            var sibEnv = 0.0
            var bodyEnv = 0.0
            var breathEnv = 0.0
            val atk = exp(-1.0 / (0.004 * sr))
            val rel = exp(-1.0 / (0.065 * sr))

            var inPlosiveEvent = false
            var inBreathEvent = false
            val subScratch = DoubleArray(ch)
            val sibScratch = DoubleArray(ch)
            val breathScratch = DoubleArray(ch)

            WavCodec.StreamingWavWriter(outputWav, sr, ch, h.bitsPerSample.coerceIn(16, 24)).use { writer ->
                WavCodec.streamFrames(current, chunkFrames = 2048) { _, buf, frames, _ ->
                    if (isCancelled()) throw InterruptedException("Vocal Restore cancelled")
                    for (f in 0 until frames) {
                        var subPeak = 0.0
                        var sibPeak = 0.0
                        var bodyPeak = 0.0
                        var breathPeak = 0.0

                        // Pass A: analyze all channels & compute stereo-linked peaks per frame
                        for (c in 0 until ch) {
                            var s = buf[f * ch + c]
                            if (params.dePlosiveEnabled) {
                                val sub = subLp[c].process(s)
                                subScratch[c] = sub
                                subPeak = max(subPeak, abs(sub))
                            }
                            s = warmth[c].process(s)
                            s = clarity[c].process(s)
                            buf[f * ch + c] = s
                            bodyPeak = max(bodyPeak, abs(s))
                            if (params.deEssEnabled && params.deEssAmount > 0.02) {
                                val sib = sibBp[c].process(s)
                                sibScratch[c] = sib
                                sibPeak = max(sibPeak, abs(sib))
                            }
                            if (params.deBreathEnabled) {
                                val br = breathBp[c].process(s)
                                breathScratch[c] = br
                                breathPeak = max(breathPeak, abs(br))
                            }
                        }

                        // Pass B: update stereo-linked envelopes ONCE per frame + true event counters (hysteresis)
                        val plosiveCut = if (params.dePlosiveEnabled) {
                            subEnv = if (subPeak > subEnv) atk * subEnv + (1.0 - atk) * subPeak else rel * subEnv + (1.0 - rel) * subPeak
                            if (subEnv > 0.22) {
                                if (!inPlosiveEvent) { plosives++; inPlosiveEvent = true }
                                ((subEnv - 0.22) * 2.2).coerceIn(0.0, 0.72)
                            } else {
                                if (subEnv < 0.16) inPlosiveEvent = false
                                0.0
                            }
                        } else 0.0

                        val essDuck = if (params.deEssEnabled && params.deEssAmount > 0.02) {
                            sibEnv = if (sibPeak > sibEnv) sibPeak else rel * sibEnv + (1.0 - rel) * sibPeak
                            if (sibEnv > 0.055) ((sibEnv - 0.055) * 4.2 * params.deEssAmount).coerceIn(0.0, 0.75) else 0.0
                        } else 0.0

                        val breathGain = if (params.deBreathEnabled) {
                            breathEnv = if (breathPeak > breathEnv) breathPeak else rel * breathEnv + (1.0 - rel) * breathPeak
                            bodyEnv = if (bodyPeak > bodyEnv) bodyPeak else rel * bodyEnv + (1.0 - rel) * bodyPeak
                            if (bodyEnv in 0.004..0.075 && breathEnv > bodyEnv * 0.55) {
                                if (!inBreathEvent) { breaths++; inBreathEvent = true }
                                (0.5 + 0.5 * breathMinGain)
                            } else {
                                if (breathEnv < bodyEnv * 0.42 || bodyEnv > 0.09) inBreathEvent = false
                                1.0
                            }
                        } else 1.0

                        // Pass C: apply identical linked correction to all channels
                        for (c in 0 until ch) {
                            var s = buf[f * ch + c]
                            if (plosiveCut > 0.0) s -= subScratch[c] * plosiveCut
                            if (essDuck > 0.0) s -= sibScratch[c] * essDuck
                            if (breathGain < 1.0) s *= breathGain
                            buf[f * ch + c] = s.coerceIn(-1.0, 1.0)
                        }
                    }
                    writer.writeInterleaved(buf, frames)
                    true
                }
            }
            return VocalRestoreStats(plosives, breaths, clicks, params.vocalDeNoiseEnabled)
        } finally {
            temps.forEach { if (it.exists()) it.delete() }
        }
    }

    // -------------------------------------------------------------------------
    // F. AI ARTIFACT CLEANER DIAGNOSTIC (Artistic-Safe Detection)
    // -------------------------------------------------------------------------

    fun detectArtifacts(
        wavFile: File,
        analysis: AnalysisResult
    ): List<ArtifactFinding> {
        val findings = mutableListOf<ArtifactFinding>()
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)

        if (analysis.clippingSamples > 0L) {
            findings.add(
                ArtifactFinding(
                    id = "art_clip",
                    type = ArtifactType.DIGITAL_CLIPPING,
                    startMs = 0L,
                    endMs = analysis.durationMs,
                    freqLowHz = 20,
                    freqHighHz = sr / 2,
                    severity = if (analysis.clippingSamples > 200) "HIGH" else "MEDIUM",
                    confidencePercent = 96,
                    artisticRiskNote = "Verify whether clipping is an intentional hard-clip aesthetic before repairing.",
                    proposedAction = "Run True De-Clip (Cubic Hermite plateau reconstruction)",
                    canAutoRepair = true
                )
            )
        }
        if (abs(analysis.dcOffsetLinear) >= 0.005) {
            findings.add(
                ArtifactFinding(
                    id = "art_dc",
                    type = ArtifactType.SUB_RUMBLE,
                    startMs = 0L,
                    endMs = analysis.durationMs,
                    freqLowHz = 0,
                    freqHighHz = 25,
                    severity = "MEDIUM",
                    confidencePercent = 95,
                    artisticRiskNote = "Zero musical loss expected from DC removal / 22 Hz HPF.",
                    proposedAction = "Remove DC offset & apply 22 Hz high-pass",
                    canAutoRepair = true
                )
            )
        }

        // Streaming scan for impulse clicks, dropouts, and narrow metallic ringing
        var impulseCount = 0
        var firstImpulseMs = -1L
        var dropoutCount = 0
        var firstDropoutMs = -1L
        var humEnergy50 = 0.0
        var humEnergy60 = 0.0
        var refBassEnergy = 0.0
        var highHissFrames = 0
        var totalFramesScanned = 0

        val n50 = BiquadFilter.bandPass(sr, 50.0, 12.0)
        val n60 = BiquadFilter.bandPass(sr, 60.0, 12.0)
        val refBp = BiquadFilter.bandPass(sr, 85.0, 4.0)
        val hissHp = BiquadFilter.highPass(sr, 7000.0, 0.707)

        var prev = 0.0
        var prev2 = 0.0
        var prevAbsAvg = 0.0

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, buf, frames, offset ->
            var frameHissSq = 0.0
            var frameTotSq = 0.0
            for (f in 0 until frames) {
                val s = if (ch >= 2) 0.5 * (buf[f * ch] + buf[f * ch + 1]) else buf[f * ch]
                val b50 = n50.process(s); humEnergy50 += b50 * b50
                val b60 = n60.process(s); humEnergy60 += b60 * b60
                val br = refBp.process(s); refBassEnergy += br * br
                val hh = hissHp.process(s); frameHissSq += hh * hh
                frameTotSq += s * s

                val d1 = abs(prev - prev2)
                val d2 = abs(s - prev)
                val span = abs(s - prev2)
                if (d1 > 0.35 && d2 > 0.35 && span < min(d1, d2) * 0.55) {
                    impulseCount++
                    if (firstImpulseMs < 0L) firstImpulseMs = ((offset + f) * 1000L) / sr
                }
                val a = abs(s)
                if (prevAbsAvg > 0.12 && a < 0.0005 && abs(prev) > 0.10) {
                    dropoutCount++
                    if (firstDropoutMs < 0L) firstDropoutMs = ((offset + f) * 1000L) / sr
                }
                prevAbsAvg = prevAbsAvg * 0.99 + a * 0.01
                prev2 = prev; prev = s
            }
            if (frameTotSq > 1e-6 && frameTotSq < 0.015 * frames && frameHissSq > frameTotSq * 0.45) {
                highHissFrames++
            }
            totalFramesScanned++
            true
        }

        if (impulseCount >= 1) {
            findings.add(
                ArtifactFinding(
                    id = "art_click",
                    type = ArtifactType.IMPULSE_CLICK,
                    startMs = firstImpulseMs.coerceAtLeast(0L),
                    endMs = analysis.durationMs,
                    freqLowHz = 1000,
                    freqHighHz = sr / 2,
                    severity = if (impulseCount > 10) "HIGH" else "MEDIUM",
                    confidencePercent = 86,
                    artisticRiskNote = "Transient-protection enabled so snare/hi-hat hits stay intact.",
                    proposedAction = "Run Transient-Safe De-Click ($impulseCount spike(s) flagged)",
                    canAutoRepair = true
                )
            )
        }
        if (dropoutCount >= 1) {
            findings.add(
                ArtifactFinding(
                    id = "art_drop",
                    type = ArtifactType.DROPOUT_DISCONTINUITY,
                    startMs = firstDropoutMs.coerceAtLeast(0L),
                    endMs = (firstDropoutMs + 250L).coerceAtMost(analysis.durationMs),
                    freqLowHz = 20,
                    freqHighHz = sr / 2,
                    severity = "MEDIUM",
                    confidencePercent = 72,
                    artisticRiskNote = "May be an intentional stutter/gate edit — manual review recommended.",
                    proposedAction = "Inspect waveform or apply Spectral Repair around ${firstDropoutMs} ms",
                    canAutoRepair = false
                )
            )
        }
        if (humEnergy50 > refBassEnergy * 3.5 && humEnergy50 > 0.5) {
            findings.add(
                ArtifactFinding(
                    id = "art_hum50",
                    type = ArtifactType.MAINS_HUM,
                    startMs = 0L,
                    endMs = analysis.durationMs,
                    freqLowHz = 45,
                    freqHighHz = 260,
                    severity = "MEDIUM",
                    confidencePercent = 84,
                    artisticRiskNote = "Narrow high-Q notches leave musical bass fundamentals mostly unaffected.",
                    proposedAction = "Run Harmonic De-Hum (50 Hz × 5 harmonics)",
                    canAutoRepair = true
                )
            )
        } else if (humEnergy60 > refBassEnergy * 3.5 && humEnergy60 > 0.5) {
            findings.add(
                ArtifactFinding(
                    id = "art_hum60",
                    type = ArtifactType.MAINS_HUM,
                    startMs = 0L,
                    endMs = analysis.durationMs,
                    freqLowHz = 55,
                    freqHighHz = 310,
                    severity = "MEDIUM",
                    confidencePercent = 84,
                    artisticRiskNote = "Narrow high-Q notches leave musical bass fundamentals mostly unaffected.",
                    proposedAction = "Run Harmonic De-Hum (60 Hz × 5 harmonics)",
                    canAutoRepair = true
                )
            )
        }
        if (totalFramesScanned > 0 && highHissFrames > totalFramesScanned / 5) {
            findings.add(
                ArtifactFinding(
                    id = "art_hiss",
                    type = ArtifactType.HIGH_FREQ_HISS,
                    startMs = 0L,
                    endMs = analysis.durationMs,
                    freqLowHz = 5000,
                    freqHighHz = sr / 2,
                    severity = "MEDIUM",
                    confidencePercent = 78,
                    artisticRiskNote = "Check acoustic cymbals/air shimmer on A/B loudness-matched compare.",
                    proposedAction = "Apply Spectral De-Noise or Adaptive De-Hiss",
                    canAutoRepair = true
                )
            )
        }
        // Real STFT spectral prominence check (Mission 3 LOT 2/4 — replaces coarse 10-band octave check!)
        runCatching {
            val promAnalysis = SpectralProminenceEngine.analyzeWav(
                wavFile,
                config = SpectralProminenceConfig(thresholdDb = 6.0)
            )
            promAnalysis.resonances.take(4).forEachIndexed { idx, res ->
                val halfW = (res.widthHz * 0.5).coerceAtLeast(30.0)
                findings.add(
                    ArtifactFinding(
                        id = "art_ring_${idx}_${res.frequencyHz.toInt()}",
                        type = ArtifactType.METALLIC_RINGING,
                        startMs = 0L,
                        endMs = analysis.durationMs,
                        freqLowHz = (res.frequencyHz - halfW).toInt().coerceAtLeast(20),
                        freqHighHz = (res.frequencyHz + halfW).toInt().coerceAtMost(sr / 2),
                        severity = if (res.prominenceDb > 12.0) "HIGH" else "MEDIUM",
                        confidencePercent = (res.confidence * 100.0).toInt().coerceIn(40, 99),
                        artisticRiskNote = "Persistance ${res.persistenceMs} ms — vérifier à l'écoute A/B iso-niveau si la note est voulue.",
                        proposedAction = "Anti-Prominence Spectrale (STFT) @ ${res.frequencyHz.toInt()} Hz (+${"%.1f".format(res.prominenceDb)} dB)",
                        canAutoRepair = res.confidence >= 0.55
                    )
                )
            }
        }
        return findings
    }

    // -------------------------------------------------------------------------
    // G. BOUNDED-CACHE SPECTROGRAM TILES & SURGICAL SPECTRAL REPAIR
    // -------------------------------------------------------------------------

    fun loadSpectrogramTile(
        wavFile: File,
        startMs: Long,
        endMs: Long,
        maxCols: Int = 96,
        freqRows: Int = 48
    ): SpectrogramTile {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val durMs = header.durationMs.coerceAtLeast(1L)
        val sMs = startMs.coerceIn(0L, (durMs - 1L).coerceAtLeast(0L))
        val eMs = endMs.coerceIn(sMs + 10L, durMs)
        val startFrame = (sMs * sr) / 1000L
        val endFrame = ((eMs * sr) / 1000L).coerceAtMost(header.totalFrames)
        val winFrames = (endFrame - startFrame).coerceAtLeast(STFT_SIZE.toLong())

        val cols = maxCols.coerceIn(16, 128)
        val rows = freqRows.coerceIn(16, 64)
        val step = (winFrames / cols.toLong()).coerceAtLeast(1L)
        val data = FloatArray(cols * rows)

        val minHz = 20.0
        val maxHz = (sr * 0.5).coerceAtLeast(minHz + 10.0)
        val logRatio = maxHz / minHz
        val binHz = sr.toDouble() / STFT_SIZE.toDouble()

        val ring = Array(ch) { DoubleArray(STFT_SIZE) }
        var ringFill = 0
        var colIdx = 0
        var nextCapture = startFrame

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, buf, frames, offset ->
            if (colIdx >= cols || offset > endFrame + STFT_SIZE) return@streamFrames false
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf < startFrame) continue
                if (ringFill > 0 || gf >= nextCapture) {
                    for (c in 0 until ch) ring[c][ringFill] = buf[f * ch + c]
                    ringFill++
                    if (ringFill == STFT_SIZE) {
                        // Stereo peak-max preserves out-of-phase resonances on the spectrogram
                        val mag = FftProcessor.calibratedMagnitudeSpectrum(ring[0])
                        if (ch > 1) {
                            val magR = FftProcessor.calibratedMagnitudeSpectrum(ring[1])
                            for (k in mag.indices) if (magR[k] > mag[k]) mag[k] = magR[k]
                        }
                        // Logarithmic frequency rows (20 Hz .. Nyquist) matching human pitch perception
                        for (r in 0 until rows) {
                            val f0 = minHz * Math.pow(logRatio, r.toDouble() / rows)
                            val f1 = minHz * Math.pow(logRatio, (r + 1).toDouble() / rows)
                            val k0 = (f0 / binHz).toInt().coerceIn(0, mag.lastIndex)
                            val k1 = (f1 / binHz).toInt().coerceIn(k0, mag.lastIndex)
                            var p = 0.0
                            for (k in k0..k1) p = max(p, mag[k])
                            val db = FftProcessor.linearToDb(p, -84.0)
                            data[colIdx * rows + r] = ((db + 84.0) / 84.0).toFloat().coerceIn(0f, 1f)
                        }
                        colIdx++
                        ringFill = 0
                        nextCapture = gf + step
                        if (colIdx >= cols) return@streamFrames false
                    }
                }
            }
            true
        }
        return SpectrogramTile(
            startMs = sMs,
            endMs = eMs,
            sampleRate = sr,
            minFreqHz = minHz,
            maxFreqHz = maxHz,
            cols = cols,
            rows = rows,
            magnitudes = data
        )
    }

    /**
     * Surgical block-streamed STFT Spectral Repair for selected time-frequency boxes.
     * Supports ATTENUATE and REPLACE_NEIGHBORS with smooth cosine edge crossfades.
     */
    fun applySpectralRepairRegions(
        inputWav: File,
        outputWav: File,
        regions: List<SpectralRepairRegion>,
        isCancelled: () -> Boolean = { false }
    ): Int {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        if (regions.isEmpty()) {
            WavCodec.copyWavBitPerfect(inputWav, outputWav)
            return 0
        }

        val half = STFT_SIZE / 2
        val binHz = sr.toDouble() / STFT_SIZE.toDouble()
        val window = periodicHann(STFT_SIZE)
        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val inRing = Array(ch) { DoubleArray(STFT_SIZE) }
        val olaOut = Array(ch) { DoubleArray(STFT_SIZE) }
        val inHop = Array(ch) { DoubleArray(STFT_HOP) }
        val outChunk = DoubleArray(STFT_HOP * ch)

        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        var hopFill = 0
        var hopIndex = 0L
        var emittedFrames = 0L
        val latencyFrames = STFT_HOP.toLong()
        var modifiedBinsTotal = 0

        // Clean exact-length 50% periodic-Hann OLA loop (zero truncation, zero unwindowed tail!)
        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val flushAndWrite = {
                val centerMs = (hopIndex * STFT_HOP * 1000L) / sr
                val activeRegions = regions.filter { centerMs in it.startMs..it.endMs }
                for (c in 0 until ch) {
                    System.arraycopy(inRing[c], STFT_HOP, inRing[c], 0, STFT_HOP)
                    System.arraycopy(inHop[c], 0, inRing[c], STFT_HOP, STFT_HOP)
                    for (i in 0 until STFT_SIZE) {
                        real[i] = inRing[c][i] * window[i]
                        imag[i] = 0.0
                    }
                    FftProcessor.fft(real, imag)
                    if (activeRegions.isNotEmpty()) {
                        for (reg in activeRegions) {
                            val kLow = (reg.freqLowHz / binHz).toInt().coerceIn(1, half - 1)
                            val kHigh = (reg.freqHighHz / binHz).toInt().coerceIn(kLow, half - 1)
                            val dur = (reg.endMs - reg.startMs).coerceAtLeast(1L).toDouble()
                            val pos = ((centerMs - reg.startMs).toDouble() / dur).coerceIn(0.0, 1.0)
                            val tFade = when {
                                pos < 0.15 -> pos / 0.15
                                pos > 0.85 -> (1.0 - pos) / 0.15
                                else -> 1.0
                            }
                            val targetGain = FftProcessor.dbToLinear(-reg.attenuationDb.coerceIn(0.0, 48.0))
                            val g = 1.0 - (1.0 - targetGain) * tFade
                            val refLow = hypot(real[(kLow - 1).coerceAtLeast(0)], imag[(kLow - 1).coerceAtLeast(0)])
                            val refHigh = hypot(real[(kHigh + 1).coerceAtMost(half)], imag[(kHigh + 1).coerceAtMost(half)])
                            val neighborMag = 0.5 * (refLow + refHigh)
                            for (k in kLow..kHigh) {
                                val mirror = STFT_SIZE - k
                                when (reg.action) {
                                    SpectralRepairAction.ATTENUATE -> {
                                        real[k] *= g; imag[k] *= g
                                        real[mirror] *= g; imag[mirror] *= g
                                    }
                                    SpectralRepairAction.REPLACE_NEIGHBORS -> {
                                        val mag = hypot(real[k], imag[k])
                                        if (mag > 1e-10) {
                                            val targetM = mag * (1.0 - tFade) + neighborMag * tFade
                                            val scale = (targetM / mag).coerceIn(0.02, 2.0)
                                            real[k] *= scale; imag[k] *= scale
                                            real[mirror] *= scale; imag[mirror] *= scale
                                        }
                                    }
                                }
                                modifiedBinsTotal++
                            }
                        }
                    }
                    FftProcessor.ifft(real, imag)
                    for (i in 0 until STFT_HOP) {
                        outChunk[i * ch + c] = (olaOut[c][i] + real[i]).coerceIn(-1.0, 1.0)
                    }
                    for (i in 0 until STFT_HOP) olaOut[c][i] = real[STFT_HOP + i]
                }
                val hopStart = hopIndex * STFT_HOP
                var emitCount = 0
                for (i in 0 until STFT_HOP) {
                    val gp = hopStart + i
                    if (gp >= latencyFrames && emittedFrames < totalFrames) {
                        if (emitCount != i) {
                            for (c in 0 until ch) outChunk[emitCount * ch + c] = outChunk[i * ch + c]
                        }
                        emitCount++
                        emittedFrames++
                    }
                }
                if (emitCount > 0) writer.writeInterleaved(outChunk, emitCount)
                hopIndex++
            }
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("Spectral Repair cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == STFT_HOP) {
                        flushAndWrite()
                        hopFill = 0
                    }
                }
                true
            }
            var guard = 0
            while (emittedFrames < totalFrames && guard < 6) {
                for (c in 0 until ch) {
                    for (i in hopFill until STFT_HOP) inHop[c][i] = 0.0
                }
                flushAndWrite()
                hopFill = 0
                guard++
            }
        }
        return modifiedBinsTotal
    }

    // -------------------------------------------------------------------------
    // H. BOUNDED REFERENCE MATCHING (Never blindly copies parameters)
    // -------------------------------------------------------------------------

    fun computeReferenceMatch(
        track: AnalysisResult,
        reference: AnalysisResult
    ): ReferenceMatchSuggestion {
        val tb = if (track.spectrumBandsDb.size == 10) track.spectrumBandsDb else List(10) { -30.0 }
        val rb = if (reference.spectrumBandsDb.size == 10) reference.spectrumBandsDb else List(10) { -30.0 }
        fun avg(list: List<Double>, indices: IntRange): Double = indices.map { list[it] }.average()

        // Cap every tonal recommendation conservatively to ±3.5 dB to avoid unnatural blind cloning
        val lowDelta = (avg(rb, 0..2) - avg(tb, 0..2)).coerceIn(-3.5, 3.5)
        val lowMidDelta = (avg(rb, 3..4) - avg(tb, 3..4)).coerceIn(-3.5, 3.5)
        val presenceDelta = (avg(rb, 5..7) - avg(tb, 5..7)).coerceIn(-3.5, 3.5)
        val highDelta = (avg(rb, 8..9) - avg(tb, 8..9)).coerceIn(-3.5, 3.5)
        val lufsDelta = (reference.lufsIntegrated - track.lufsIntegrated).coerceIn(-12.0, 12.0)
        val crestDelta = (reference.crestFactorDb - track.crestFactorDb).coerceIn(-8.0, 8.0)
        val corrDelta = (reference.stereoCorrelation - track.stereoCorrelation).coerceIn(-1.0, 1.0)

        val nodes = buildList {
            if (abs(lowDelta) >= 0.8 || abs(lowMidDelta) >= 0.8 || abs(highDelta) >= 0.8) add("spectral_balance")
            if (abs(presenceDelta) >= 0.8) add("presence")
            if (crestDelta < -2.0 && track.crestFactorDb > 10.0) add("compressor")
            if (corrDelta > 0.25 && track.stereoCorrelation < 0.5) add("mono_compatibility")
            if (abs(lufsDelta) >= 1.0) add("loudness_optimization")
        }
        val summary = "Reference '${reference.fileName}': ΔLow=${"%.1f".format(lowDelta)} dB, ΔLowMid=${"%.1f".format(lowMidDelta)} dB, ΔPresence=${"%.1f".format(presenceDelta)} dB, ΔHigh=${"%.1f".format(highDelta)} dB, ΔLUFS=${"%.1f".format(lufsDelta)} LU. Conservative ±3.5 dB caps applied."
        return ReferenceMatchSuggestion(
            lowDeltaDb = lowDelta,
            lowMidDeltaDb = lowMidDelta,
            presenceDeltaDb = presenceDelta,
            highDeltaDb = highDelta,
            loudnessDeltaLu = lufsDelta,
            crestDeltaDb = crestDelta,
            stereoCorrDelta = corrDelta,
            recommendedNodes = nodes,
            explanation = summary
        )
    }

    // -------------------------------------------------------------------------
    // I. CLASSICAL STFT DE-REVERB (Late-Reverb Tail Suppression, non-neural)
    // -------------------------------------------------------------------------

    fun deReverbWav(
        inputWav: File,
        outputWav: File,
        strength: Double = 0.50,
        decayMs: Double = 450.0,
        spectralFloor: Double = 0.14,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): DeReverbStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val half = STFT_SIZE / 2
        val bins = half + 1
        val window = periodicHann(STFT_SIZE)

        val alpha = strength.coerceIn(0.05, 1.0)
        val decaySec = (decayMs.coerceIn(120.0, 1500.0)) / 1000.0
        val hopSec = STFT_HOP.toDouble() / sr.toDouble()
        val tailDecayCoeff = exp(-hopSec / decaySec).coerceIn(0.55, 0.995)
        val beta = spectralFloor.coerceIn(0.05, 0.60)

        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val magBuf = DoubleArray(bins)
        val gain = DoubleArray(bins)
        val smoothGain = DoubleArray(bins)
        val lateTailEst = Array(ch) { DoubleArray(bins) }
        val prevMag = Array(ch) { DoubleArray(bins) }
        val prevGain = Array(ch) { DoubleArray(bins) { 1.0 } }

        val inRing = Array(ch) { DoubleArray(STFT_SIZE) }
        val olaOut = Array(ch) { DoubleArray(STFT_SIZE) }
        val inHop = Array(ch) { DoubleArray(STFT_HOP) }
        val outChunk = DoubleArray(STFT_HOP * ch)
        var hopFill = 0
        var framesProcessed = 0
        var gainSum = 0.0
        var gainCount = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("De-Reverb cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == STFT_HOP) {
                        for (c in 0 until ch) {
                            System.arraycopy(inRing[c], STFT_HOP, inRing[c], 0, STFT_HOP)
                            System.arraycopy(inHop[c], 0, inRing[c], STFT_HOP, STFT_HOP)
                            for (i in 0 until STFT_SIZE) {
                                real[i] = inRing[c][i] * window[i]
                                imag[i] = 0.0
                            }
                            FftProcessor.fft(real, imag)

                            // Dual-timescale per-bin decaying late-reverb tail model (protects rising onsets)
                            for (k in 0 until bins) {
                                val mag = hypot(real[k], imag[k])
                                magBuf[k] = mag
                                val pMag = prevMag[c][k]
                                val isOnset = mag > pMag * 1.25
                                val decayedPrev = lateTailEst[c][k] * tailDecayCoeff
                                val tail = if (isOnset) decayedPrev else max(decayedPrev, pMag * tailDecayCoeff)
                                lateTailEst[c][k] = tail
                                prevMag[c][k] = mag

                                val rawG = if (mag > 1e-10) {
                                    ((mag - alpha * tail * 0.85) / mag).coerceIn(beta, 1.0)
                                } else {
                                    beta
                                }
                                // Keep sharp transients intact
                                gain[k] = if (isOnset) max(rawG, 0.82) else rawG
                            }

                            // 3-bin frequency smoothing + temporal smoothing to prevent musical artifacts
                            for (k in 0 until bins) {
                                val gL = gain[(k - 1).coerceAtLeast(0)]
                                val gC = gain[k]
                                val gR = gain[(k + 1).coerceAtMost(bins - 1)]
                                val fSmooth = 0.2 * gL + 0.6 * gC + 0.2 * gR
                                val tSmooth = 0.50 * prevGain[c][k] + 0.50 * fSmooth
                                prevGain[c][k] = tSmooth
                                smoothGain[k] = tSmooth
                                gainSum += tSmooth
                                gainCount++
                            }

                            for (k in 0 until bins) {
                                val g = smoothGain[k]
                                real[k] *= g
                                imag[k] *= g
                                if (k in 1 until half) {
                                    val m = STFT_SIZE - k
                                    real[m] *= g
                                    imag[m] *= g
                                }
                            }
                            FftProcessor.ifft(real, imag)

                            for (i in 0 until STFT_HOP) {
                                outChunk[i * ch + c] = (olaOut[c][i] + real[i]).coerceIn(-1.0, 1.0)
                            }
                            System.arraycopy(olaOut[c], STFT_HOP, olaOut[c], 0, STFT_HOP)
                            for (i in 0 until STFT_HOP) olaOut[c][i] = real[STFT_HOP + i]
                        }
                        if (framesProcessed > 0) {
                            writer.writeInterleaved(outChunk, STFT_HOP)
                        }
                        framesProcessed++
                        hopFill = 0
                    }
                }
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
            if (hopFill > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until hopFill) outChunk[i * ch + c] = (olaOut[c][i] + inHop[c][i] * 0.5).coerceIn(-1.0, 1.0)
                }
                writer.writeInterleaved(outChunk, hopFill)
            } else if (framesProcessed > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until STFT_HOP) outChunk[i * ch + c] = olaOut[c][i].coerceIn(-1.0, 1.0)
                }
                writer.writeInterleaved(outChunk, STFT_HOP)
            }
        }

        val meanGain = if (gainCount > 0) (gainSum / gainCount).coerceIn(beta, 1.0) else 1.0
        val avgGrDb = (-20.0 * log10(meanGain)).coerceIn(0.0, 24.0)
        return DeReverbStats(
            framesProcessed = framesProcessed,
            avgGainReductionDb = avgGrDb,
            decayMs = decayMs.coerceIn(120.0, 1500.0),
            strength = alpha,
            honestLimitNote = "Classical STFT late-reverb tail suppression (non-neural): reduces wet tail buildup while protecting transients; does not replace multi-channel WPE or neural dereverberation."
        )
    }

    // -------------------------------------------------------------------------
    // J. CLASSICAL NONLINEAR DISTORTION REDUCTION (Non-neural mild recovery)
    // -------------------------------------------------------------------------

    fun reduceDistortionWav(
        inputWav: File,
        outputWav: File,
        strength: Double = 0.55,
        kneeThreshold: Double = 0.62,
        fizzReduction: Double = 0.35,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): DistortionReductionStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        val alpha = strength.coerceIn(0.05, 1.0)
        val knee = kneeThreshold.coerceIn(0.35, 0.95)
        val fizzAmt = fizzReduction.coerceIn(0.0, 1.0)

        var peakBefore = 0.0
        val diagBefore = DoubleArray(minOf(2048, totalFrames.toInt().coerceAtLeast(64)))
        var diagBeforeFill = 0
        WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, _ ->
            if (isCancelled()) throw InterruptedException("Distortion Reduction cancelled")
            for (f in 0 until frames) {
                if (diagBeforeFill < diagBefore.size) diagBefore[diagBeforeFill++] = buf[f * ch]
                for (c in 0 until ch) {
                    val a = abs(buf[f * ch + c])
                    if (a > peakBefore) peakBefore = a
                }
            }
            true
        }

        val fundHz = estimateDominantFreq(diagBefore, sr)
        val thdBefore = if (fundHz > 20.0 && diagBefore.size >= 1024) {
            FftProcessor.computeThdPercent(diagBefore.copyOf(1024), sr, fundHz)
        } else 0.0

        // Conservative headroom scaling avoids re-clipping when gently expanding compressed crests
        val headroomScale = (0.94 / max(0.94, 1.0 + alpha * 0.22 * (1.0 - knee))).coerceIn(0.76, 0.96)
        val fizzLp = Array(ch) { BiquadFilter.highPass(sr, 4500.0, 0.707) }
        val slewThreshold = (0.48 - alpha * 0.22).coerceIn(0.18, 0.50)

        var kinksSoftened = 0
        var peakAfter = 0.0
        val diagAfter = DoubleArray(diagBefore.size)
        var diagAfterFill = 0
        val prevSample = DoubleArray(ch)
        val prev2Sample = DoubleArray(ch)

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val outBuf = DoubleArray(4096 * ch)
            WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Distortion Reduction cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) {
                        var s = buf[f * ch + c]
                        val a = abs(s)

                        // 1) Gentle inverse soft-saturation expansion above knee
                        if (a > knee) {
                            val sign = if (s >= 0.0) 1.0 else -1.0
                            val excess = (a - knee) / (1.0 - knee).coerceAtLeast(0.05)
                            val expanded = knee + (1.0 - knee) * (excess + alpha * 0.34 * excess * excess).coerceAtMost(1.32)
                            s = sign * expanded
                        }

                        // 2) Adaptive second-difference kink softener (reduces sharp odd-harmonic buzz)
                        val d2 = s - 2.0 * prevSample[c] + prev2Sample[c]
                        if (abs(d2) > slewThreshold) {
                            val smoothTarget = 0.5 * (prevSample[c] + s)
                            val blend = (alpha * 0.38).coerceIn(0.05, 0.40)
                            s = s * (1.0 - blend) + smoothTarget * blend
                            kinksSoftened++
                        }

                        // 3) Dynamic high-frequency harmonic fizz damper
                        if (fizzAmt > 0.02) {
                            val hi = fizzLp[c].process(s)
                            val kinkFactor = (abs(d2) / 0.35).coerceIn(0.0, 1.0)
                            s -= hi * fizzAmt * (0.18 + 0.52 * kinkFactor)
                        }

                        prev2Sample[c] = prevSample[c]
                        prevSample[c] = s
                        val outV = (s * headroomScale).coerceIn(-0.999, 0.999)
                        outBuf[f * ch + c] = outV
                        val oa = abs(outV)
                        if (oa > peakAfter) peakAfter = oa
                        if (c == 0 && diagAfterFill < diagAfter.size) diagAfter[diagAfterFill++] = outV
                    }
                }
                writer.writeInterleaved(outBuf, frames)
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
        }

        val thdAfter = if (fundHz > 20.0 && diagAfter.size >= 1024) {
            FftProcessor.computeThdPercent(diagAfter.copyOf(1024), sr, fundHz)
        } else 0.0

        return DistortionReductionStats(
            kinksSoftened = kinksSoftened,
            peakBeforeDbfs = FftProcessor.linearToDb(peakBefore),
            peakAfterDbfs = FftProcessor.linearToDb(peakAfter),
            thdBeforePercent = thdBefore,
            thdAfterPercent = thdAfter,
            headroomScaleApplied = headroomScale,
            honestLimitNote = "Classical non-neural mild distortion reducer: softens soft-saturation knees, sharp waveform kinks, and upper harmonic fizz; cannot fully restore heavily destroyed hard-fuzz recordings."
        )
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun periodicHann(size: Int): DoubleArray = DoubleArray(size) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / size.toDouble()))
    }

    private fun estimateDominantFreq(samples: DoubleArray, sr: Int): Double {
        if (samples.size < 1024) return 0.0
        val mag = FftProcessor.calibratedMagnitudeSpectrum(samples.copyOf(1024))
        var maxIdx = 1
        var maxVal = 0.0
        for (k in 2 until mag.size / 2) {
            if (mag[k] > maxVal) {
                maxVal = mag[k]
                maxIdx = k
            }
        }
        return if (maxVal > 1e-4) maxIdx.toDouble() * sr.toDouble() / 1024.0 else 0.0
    }
}
