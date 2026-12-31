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
    val framesProcessed: Int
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

        // First quick pass: measure global max & collect small sample for THD diagnostic + count clipped runs
        var peakBefore = 0.0
        var totalRuns = 0
        var totalLongRuns = 0
        val diagBefore = DoubleArray(minOf(2048, totalFrames.toInt().coerceAtLeast(64)))
        var diagFill = 0
        val runOpen = BooleanArray(ch)
        val runLen = IntArray(ch)

        WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, _ ->
            if (isCancelled()) throw InterruptedException("De-Clip cancelled")
            for (f in 0 until frames) {
                if (diagFill < diagBefore.size) {
                    diagBefore[diagFill++] = buf[f * ch]
                }
                for (c in 0 until ch) {
                    val s = buf[f * ch + c]
                    val a = abs(s)
                    if (a > peakBefore) peakBefore = a
                    if (a >= thr) {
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
            true
        }
        for (c in 0 until ch) {
            if (runOpen[c]) {
                totalRuns++
                if (runLen[c] > MAX_RECONSTRUCT_RUN) totalLongRuns++
            }
        }

        // Estimate dominant fundamental frequency in diagBefore (for honest THD telemetry)
        val fundHz = estimateDominantFreq(diagBefore, sr)
        val thdBefore = if (fundHz > 20.0 && diagBefore.size >= 1024) {
            FftProcessor.computeThdPercent(diagBefore.copyOf(1024), sr, fundHz)
        } else 0.0

        // Headroom scaling so reconstructed curved peaks never re-clip against ±0.999 full scale
        val maxEstCrest = thr * 1.62
        val headroomScale = if (totalRuns > 0) (0.88 / maxEstCrest).coerceIn(0.50, 0.78) else 1.0
        var reconstructedSamples = 0
        var peakAfter = 0.0
        val diagAfter = DoubleArray(diagBefore.size)
        var diagAfterFill = 0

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
                        if (diagAfterFill < diagAfter.size) {
                            diagAfter[diagAfterFill++] = outInterleaved[f * ch]
                        }
                    }
                    writer.writeInterleaved(outInterleaved, emitFrames)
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

        val thdAfter = if (fundHz > 20.0 && diagAfter.size >= 1024) {
            FftProcessor.computeThdPercent(diagAfter.copyOf(1024), sr, fundHz)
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
                        // Long sustained plateau: smooth quadratic dome cap without promising full recovery
                        for (k in start..end) {
                            val t = (k - start).toDouble() / runLen.toDouble()
                            val arch = sin(PI * t) * 0.06 * sign * strength
                            samples[k] += arch
                        }
                    }
                }
            } else {
                i++
            }
        }
        return repaired
    }

    // -------------------------------------------------------------------------
    // B. TRUE SPECTRAL DE-NOISE (STFT 1024-pt Hann 50% OLA + Noise Profile)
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
        val half = STFT_SIZE / 2
        val bins = half + 1
        val window = periodicHann(STFT_SIZE)

        val alpha = (overSubtraction * strength.coerceIn(0.1, 1.0)).coerceIn(0.4, 3.2)
        val beta = spectralFloor.coerceIn(0.02, 0.45)

        // Pass 1: Estimate stationary noise spectrum per frequency bin from quietest frames (or user selection)
        val noiseProfile = estimateNoiseProfile(inputWav, sr, ch, window, noiseStartMs, noiseEndMs, isCancelled)
        val avgNoiseMag = noiseProfile.average().coerceAtLeast(1e-8)
        val estNoiseDb = FftProcessor.linearToDb(avgNoiseMag * (2.0 / STFT_SIZE))

        // Pass 2: Streaming 50% overlap-add STFT spectral attenuation with frequency smoothing (reduces musical noise)
        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val gain = DoubleArray(bins)
        val smoothGain = DoubleArray(bins)
        val prevGain = Array(ch) { DoubleArray(bins) { 1.0 } }

        val inRing = Array(ch) { DoubleArray(STFT_SIZE) }
        val olaOut = Array(ch) { DoubleArray(STFT_SIZE) }
        val inBuffer = Array(ch) { DoubleArray(STFT_HOP) }
        var hopFill = 0
        var framesProcessed = 0
        var totalGainSum = 0.0
        var totalGainCount = 0L

        val outChunk = DoubleArray(STFT_HOP * ch)

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Spectral De-Noise cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inBuffer[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == STFT_HOP) {
                        for (c in 0 until ch) {
                            // Shift input ring left by STFT_HOP and append new hop
                            System.arraycopy(inRing[c], STFT_HOP, inRing[c], 0, STFT_HOP)
                            System.arraycopy(inBuffer[c], 0, inRing[c], STFT_HOP, STFT_HOP)

                            for (i in 0 until STFT_SIZE) {
                                real[i] = inRing[c][i] * window[i]
                                imag[i] = 0.0
                            }
                            FftProcessor.fft(real, imag)

                            // Compute per-bin Wiener / spectral subtraction gain
                            for (k in 0 until bins) {
                                val mag = hypot(real[k], imag[k])
                                val nMag = noiseProfile[k]
                                val rawG = if (mag > 1e-12) {
                                    ((mag - alpha * nMag) / mag).coerceIn(beta, 1.0)
                                } else beta
                                gain[k] = rawG
                            }

                            // 3-bin frequency smoothing + temporal attack/release smoothing (anti musical-noise)
                            for (k in 0 until bins) {
                                val gL = gain[(k - 1).coerceAtLeast(0)]
                                val gC = gain[k]
                                val gR = gain[(k + 1).coerceAtMost(bins - 1)]
                                val freqSmoothed = 0.2 * gL + 0.6 * gC + 0.2 * gR
                                val tSmoothed = 0.55 * prevGain[c][k] + 0.45 * freqSmoothed
                                prevGain[c][k] = tSmoothed
                                smoothGain[k] = tSmoothed
                                totalGainSum += tSmoothed
                                totalGainCount++
                            }

                            // Apply real gain symmetrically preserving exact original phase!
                            for (k in 0 until bins) {
                                val g = smoothGain[k]
                                real[k] *= g
                                imag[k] *= g
                                if (k in 1 until half) {
                                    val mirror = STFT_SIZE - k
                                    real[mirror] *= g
                                    imag[mirror] *= g
                                }
                            }
                            FftProcessor.ifft(real, imag)

                            // 50% OLA with periodic Hann (sum of overlapping Hann^2/Hann = 1.0 with analysis Hann only!)
                            for (i in 0 until STFT_HOP) {
                                outChunk[i * ch + c] = (olaOut[c][i] + real[i]).coerceIn(-1.0, 1.0)
                            }
                            System.arraycopy(olaOut[c], STFT_HOP, olaOut[c], 0, STFT_HOP)
                            for (i in 0 until STFT_HOP) {
                                olaOut[c][i] = real[STFT_HOP + i]
                            }
                        }
                        if (framesProcessed > 0) {
                            // Skip first half-window warm-up latency so duration stays aligned
                            writer.writeInterleaved(outChunk, STFT_HOP)
                        }
                        framesProcessed++
                        hopFill = 0
                    }
                }
                onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                true
            }
            // Flush final partial/tail overlap so duration matches input
            if (hopFill > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until hopFill) {
                        outChunk[i * ch + c] = (olaOut[c][i] + inBuffer[c][i] * 0.5).coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(outChunk, hopFill)
            } else if (framesProcessed > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until STFT_HOP) {
                        outChunk[i * ch + c] = olaOut[c][i].coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(outChunk, STFT_HOP)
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

    private fun estimateNoiseProfile(
        wavFile: File,
        sr: Int,
        ch: Int,
        window: DoubleArray,
        noiseStartMs: Long?,
        noiseEndMs: Long?,
        isCancelled: () -> Boolean
    ): DoubleArray {
        val bins = STFT_SIZE / 2 + 1
        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val frameMags = ArrayList<Pair<Double, DoubleArray>>(64)
        val startFrame = noiseStartMs?.let { (it * sr) / 1000L } ?: 0L
        val endFrame = noiseEndMs?.let { (it * sr) / 1000L } ?: Long.MAX_VALUE
        val stride = 4096L
        var nextCapture = startFrame
        val ring = DoubleArray(STFT_SIZE)
        var fill = 0

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, buf, frames, offset ->
            if (isCancelled()) throw InterruptedException("Noise profile cancelled")
            if (offset > endFrame && frameMags.isNotEmpty()) return@streamFrames false
            for (f in 0 until frames) {
                val g = offset + f
                if (g < startFrame || g > endFrame) continue
                if (fill > 0 || g >= nextCapture) {
                    var mono = 0.0
                    for (c in 0 until ch) mono += buf[f * ch + c]
                    ring[fill++] = mono / ch.toDouble()
                    if (fill == STFT_SIZE) {
                        var energy = 0.0
                        for (i in 0 until STFT_SIZE) {
                            val v = ring[i] * window[i]
                            real[i] = v
                            imag[i] = 0.0
                            energy += v * v
                        }
                        FftProcessor.fft(real, imag)
                        val m = DoubleArray(bins)
                        for (k in 0 until bins) m[k] = hypot(real[k], imag[k])
                        if (frameMags.size < 64) {
                            frameMags.add(energy to m)
                        }
                        fill = 0
                        nextCapture = g + stride
                    }
                }
            }
            true
        }

        if (frameMags.isEmpty()) return DoubleArray(bins) { 1e-6 }
        // Take the quietest 25% frames (or all frames if explicit noise region was provided)
        val selected = if (noiseStartMs != null && noiseEndMs != null) {
            frameMags
        } else {
            val sorted = frameMags.sortedBy { it.first }
            sorted.take(maxOf(1, sorted.size / 4))
        }
        val profile = DoubleArray(bins)
        selected.forEach { (_, m) ->
            for (k in 0 until bins) profile[k] += m[k]
        }
        val inv = 1.0 / selected.size.toDouble()
        for (k in 0 until bins) profile[k] = (profile[k] * inv).coerceAtLeast(1e-7)
        return profile
    }

    // -------------------------------------------------------------------------
    // B2. SPECTRAL PROMINENCE & RESONANCE CLEANER (STFT 1024-pt Hann 50% OLA)
    // -------------------------------------------------------------------------

    fun cleanSpectralProminenceWav(
        inputWav: File,
        outputWav: File,
        strength: Double = 0.65,
        thresholdDb: Double = 6.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): SpectralProminenceStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val half = STFT_SIZE / 2
        val bins = half + 1
        val window = periodicHann(STFT_SIZE)
        val alpha = strength.coerceIn(0.15, 1.0)
        val thresh = thresholdDb.coerceIn(2.5, 16.0)
        val binHz = sr.toDouble() / STFT_SIZE.toDouble()

        // Pass 1: Accumulate long-term power spectrum (sampled densely on short files, bounded stride on long files)
        val powerSum = DoubleArray(bins)
        var statFrames = 0
        val ringEst = DoubleArray(STFT_SIZE)
        var estFill = 0
        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val targetWindows = 256L
        val strideFrames = maxOf(STFT_HOP.toLong(), totalFrames / targetWindows)
        var nextCaptureFrame = 0L

        WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
            if (isCancelled()) throw InterruptedException("Spectral Prominence cancelled")
            for (f in 0 until frames) {
                val g = offset + f
                if (estFill > 0 || g >= nextCaptureFrame) {
                    var mono = 0.0
                    for (c in 0 until ch) mono += buf[f * ch + c]
                    ringEst[estFill++] = mono / ch.toDouble()
                    if (estFill == STFT_SIZE) {
                        for (i in 0 until STFT_SIZE) {
                            real[i] = ringEst[i] * window[i]
                            imag[i] = 0.0
                        }
                        FftProcessor.fft(real, imag)
                        for (k in 0 until bins) {
                            val p = real[k] * real[k] + imag[k] * imag[k]
                            powerSum[k] += p
                        }
                        statFrames++
                        estFill = 0
                        nextCaptureFrame = g + strideFrames
                    }
                }
            }
            onProgress((((offset + frames).toFloat() / totalFrames.toFloat()) * 0.25f).coerceIn(0f, 0.25f))
            true
        }

        // Normalize power identically to Pass 2 magnitude (mag * 2 / N)^2 so Pass 1 & Pass 2 share the exact dBFS scale
        val normFactor = if (statFrames > 0) {
            4.0 / (statFrames.toDouble() * STFT_SIZE.toDouble() * STFT_SIZE.toDouble())
        } else 1.0
        val binDb = DoubleArray(bins) { k ->
            val p = powerSum[k] * normFactor
            if (p > 1e-14) (10.0 * log10(p)).coerceIn(-96.0, 0.0) else -96.0
        }

        // Measure both 10-band per-bin average density (white-noise normalized) and total octave energy (pink/musical normalized)
        val bandPowerSums = DoubleArray(10)
        val bandCounts = IntArray(10)
        for (k in 1 until bins - 1) {
            val idx = FftProcessor.bandIndexForFrequency(k * binHz)
            if (idx in 0 until 10) {
                bandPowerSums[idx] += powerSum[k] * normFactor
                bandCounts[idx]++
            }
        }
        val bandDb = DoubleArray(10) { b ->
            val p = if (bandCounts[b] > 0) bandPowerSums[b] / bandCounts[b].toDouble() else 0.0
            if (p > 1e-14) (10.0 * log10(p)).coerceIn(-96.0, 0.0) else -96.0
        }
        val bandEnergyDb = DoubleArray(10) { b ->
            val p = if (bandCounts[b] > 0) bandPowerSums[b] else 0.0
            if (p > 1e-14) (10.0 * log10(p)).coerceIn(-96.0, 0.0) else -96.0
        }
        val activeDensityBands = bandDb.filter { it > -75.0 }
        val activeEnergyBands = bandEnergyDb.filter { it > -68.0 }
        val meanActiveDb = when {
            activeDensityBands.size >= 4 -> activeDensityBands.average()
            else -> binDb.filter { it > -75.0 }.ifEmpty { listOf(-60.0) }.average()
        }
        val meanActiveEnergyDb = when {
            activeEnergyBands.size >= 4 -> activeEnergyBands.average()
            else -> binDb.filter { it > -68.0 }.ifEmpty { listOf(-60.0) }.average()
        }

        val minAudibleBin = maxOf(1, (40.0 / binHz).toInt())
        val maxAudibleBin = minOf(bins - 1, (18500.0 / binHz).toInt())
        val staticGainRaw = DoubleArray(bins) { 1.0 }
        val maxCutDb = 4.5 + alpha * 14.5
        val slope = 0.50 + alpha * 0.50
        var maxExcessDb = 0.0
        var peakFreqHz = 0

        for (k in minAudibleBin..maxAudibleBin) {
            // Wide local neighbor envelope excluding immediate +/- 3 bins (~130 Hz) so narrow resonances stand out
            var neighSum = 0.0
            var neighCnt = 0
            val lo = maxOf(minAudibleBin, k - 22)
            val hi = minOf(maxAudibleBin, k + 22)
            for (n in lo..hi) {
                if (abs(n - k) >= 4) {
                    neighSum += binDb[n]
                    neighCnt++
                }
            }
            val rawLocalEnvelopeDb = if (neighCnt > 0) neighSum / neighCnt.toDouble() else meanActiveEnergyDb
            val hasBroadbandBed = rawLocalEnvelopeDb > -58.0
            val localExcess = if (hasBroadbandBed) {
                val localFloor = max(rawLocalEnvelopeDb, meanActiveDb - 4.0)
                (binDb[k] - localFloor).coerceAtLeast(0.0)
            } else {
                // Sparse tonal/harmonic spectrum: compare against active octave-energy reference to preserve balanced chords
                (binDb[k] - (meanActiveEnergyDb + 2.0)).coerceAtLeast(0.0)
            }

            val bandIdx = FftProcessor.bandIndexForFrequency(k * binHz)
            val octaveExcess = if (bandIdx in 0..9 && activeEnergyBands.size >= 4) {
                val densityEx = (bandDb[bandIdx] - meanActiveDb).coerceAtLeast(0.0)
                val energyEx = (bandEnergyDb[bandIdx] - meanActiveEnergyDb).coerceAtLeast(0.0)
                min(densityEx, energyEx)
            } else 0.0

            val toneProminentAboveMix = binDb[k] > meanActiveEnergyDb + 2.0 || hasBroadbandBed
            val effectiveExcess = if (!toneProminentAboveMix) {
                0.0
            } else {
                max(localExcess, if (binDb[k] > bandEnergyDb.getOrElse(bandIdx) { -96.0 } - 8.0) octaveExcess else 0.0)
            }
            if (effectiveExcess > maxExcessDb && binDb[k] > -62.0) {
                maxExcessDb = effectiveExcess
                peakFreqHz = (k * binHz).toInt()
            }
            if (effectiveExcess > thresh && binDb[k] > -65.0) {
                val over = effectiveExcess - thresh
                val cutDb = (over * slope).coerceIn(0.0, maxCutDb)
                staticGainRaw[k] = FftProcessor.dbToLinear(-cutDb)
            }
        }

        // Smooth static gain curve across +/- 2 bins to avoid sharp notch ringing
        val staticGain = DoubleArray(bins) { k ->
            val g2L = staticGainRaw[(k - 2).coerceAtLeast(0)]
            val g1L = staticGainRaw[(k - 1).coerceAtLeast(0)]
            val g0 = staticGainRaw[k]
            val g1R = staticGainRaw[(k + 1).coerceAtMost(bins - 1)]
            val g2R = staticGainRaw[(k + 2).coerceAtMost(bins - 1)]
            (0.10 * g2L + 0.20 * g1L + 0.40 * g0 + 0.20 * g1R + 0.10 * g2R).coerceIn(0.08, 1.0)
        }

        // Pass 2: 50% Hann OLA STFT combining static track contour + gentle dynamic resonance suppression
        val frameDb = DoubleArray(bins)
        val gain = DoubleArray(bins)
        val smoothGain = DoubleArray(bins)
        val prevGain = Array(ch) { DoubleArray(bins) { 1.0 } }
        val inRing = Array(ch) { DoubleArray(STFT_SIZE) }
        val olaOut = Array(ch) { DoubleArray(STFT_SIZE) }
        val inBuffer = Array(ch) { DoubleArray(STFT_HOP) }
        var hopFill = 0
        var framesProcessed = 0
        var activeGainSum = 0.0
        var activeGainCount = 0L
        val minTotalGain = FftProcessor.dbToLinear(-18.0)
        val dynThresh = thresh + 3.5
        val dynMaxCut = 3.0 + alpha * 7.5
        val outChunk = DoubleArray(STFT_HOP * ch)

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Spectral Prominence cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inBuffer[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == STFT_HOP) {
                        for (c in 0 until ch) {
                            System.arraycopy(inRing[c], STFT_HOP, inRing[c], 0, STFT_HOP)
                            System.arraycopy(inBuffer[c], 0, inRing[c], STFT_HOP, STFT_HOP)
                            for (i in 0 until STFT_SIZE) {
                                real[i] = inRing[c][i] * window[i]
                                imag[i] = 0.0
                            }
                            FftProcessor.fft(real, imag)

                            for (k in 0 until bins) {
                                val mag = hypot(real[k], imag[k])
                                frameDb[k] = FftProcessor.linearToDb(mag * (2.0 / STFT_SIZE))
                            }

                            for (k in 0 until bins) {
                                val sG = staticGain[k]
                                var dG = 1.0
                                if (k in minAudibleBin..maxAudibleBin && frameDb[k] > -60.0 && frameDb[k] > meanActiveEnergyDb + thresh) {
                                    var lSum = 0.0
                                    var lCnt = 0
                                    val lo = maxOf(minAudibleBin, k - 12)
                                    val hi = minOf(maxAudibleBin, k + 12)
                                    for (n in lo..hi) {
                                        if (abs(n - k) >= 3) {
                                            lSum += frameDb[n]
                                            lCnt++
                                        }
                                    }
                                    val rawLocalAvg = if (lCnt > 0) lSum / lCnt.toDouble() else frameDb[k]
                                    val dynRef = if (rawLocalAvg > -58.0) {
                                        max(rawLocalAvg, meanActiveDb - 4.0)
                                    } else {
                                        meanActiveEnergyDb + 2.0
                                    }
                                    val dynEx = (frameDb[k] - dynRef) - dynThresh
                                    if (dynEx > 0.0) {
                                        val dynCut = (dynEx * (0.25 + 0.40 * alpha)).coerceIn(0.0, dynMaxCut)
                                        dG = FftProcessor.dbToLinear(-dynCut)
                                    }
                                }
                                gain[k] = (sG * dG).coerceIn(minTotalGain, 1.0)
                            }

                            for (k in 0 until bins) {
                                val gL = gain[(k - 1).coerceAtLeast(0)]
                                val gC = gain[k]
                                val gR = gain[(k + 1).coerceAtMost(bins - 1)]
                                val freqSmoothed = 0.2 * gL + 0.6 * gC + 0.2 * gR
                                val tSmoothed = 0.55 * prevGain[c][k] + 0.45 * freqSmoothed
                                prevGain[c][k] = tSmoothed
                                smoothGain[k] = tSmoothed
                                if (k in minAudibleBin..maxAudibleBin && tSmoothed < 0.985) {
                                    activeGainSum += tSmoothed
                                    activeGainCount++
                                }
                            }

                            for (k in 0 until bins) {
                                val g = smoothGain[k]
                                real[k] *= g
                                imag[k] *= g
                                if (k in 1 until half) {
                                    val mirror = STFT_SIZE - k
                                    real[mirror] *= g
                                    imag[mirror] *= g
                                }
                            }
                            FftProcessor.ifft(real, imag)

                            for (i in 0 until STFT_HOP) {
                                outChunk[i * ch + c] = (olaOut[c][i] + real[i]).coerceIn(-1.0, 1.0)
                            }
                            System.arraycopy(olaOut[c], STFT_HOP, olaOut[c], 0, STFT_HOP)
                            for (i in 0 until STFT_HOP) {
                                olaOut[c][i] = real[STFT_HOP + i]
                            }
                        }
                        if (framesProcessed > 0) {
                            writer.writeInterleaved(outChunk, STFT_HOP)
                        }
                        framesProcessed++
                        hopFill = 0
                    }
                }
                val p = 0.25f + (((offset + frames).toFloat() / totalFrames.toFloat()) * 0.75f)
                onProgress(p.coerceIn(0.25f, 1f))
                true
            }
            if (hopFill > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until hopFill) {
                        outChunk[i * ch + c] = (olaOut[c][i] + inBuffer[c][i] * 0.5).coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(outChunk, hopFill)
            } else if (framesProcessed > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until STFT_HOP) {
                        outChunk[i * ch + c] = olaOut[c][i].coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(outChunk, STFT_HOP)
            }
        }

        val meanGain = if (activeGainCount > 0) (activeGainSum / activeGainCount).coerceIn(minTotalGain, 1.0) else 1.0
        val avgAttenDb = (-20.0 * log10(meanGain)).coerceIn(0.0, 24.0)
        return SpectralProminenceStats(
            peakFrequencyHz = peakFreqHz,
            maxExcessDb = maxExcessDb,
            avgAttenuationDb = avgAttenDb,
            framesProcessed = framesProcessed
        )
    }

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

        val overlap = 16
        val core = 4096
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

                    val w = work[c]
                    for (i in 4 until (len - 4)) {
                        val s = w[i]
                        val p1 = w[i - 1]; val n1 = w[i + 1]
                        val dPrev = abs(s - p1)
                        val dNext = abs(n1 - s)
                        val neighborDiff = abs(n1 - p1)

                        // Compute local RMS before & after to distinguish sharp sustained drum attack vs isolated 1-sample spike
                        val beforeRms = sqrt((w[i - 4] * w[i - 4] + w[i - 3] * w[i - 3] + w[i - 2] * w[i - 2] + p1 * p1) * 0.25)
                        val afterRms = sqrt((n1 * n1 + w[i + 2] * w[i + 2] + w[i + 3] * w[i + 3] + w[i + 4] * w[i + 4]) * 0.25)
                        val sustainedJump = protectTransients && (afterRms > beforeRms * 2.2 + 0.08)

                        // Isolated single-sample spike returns right back to neighbor trajectory!
                        val returnsToLine = neighborDiff < min(dPrev, dNext) * 0.60
                        if (dPrev > clickThr && dNext > clickThr && returnsToLine) {
                            if (sustainedJump) {
                                protectedCount++
                            } else {
                                // Smooth cubic neighbor estimate (Catmull-Rom midpoint)
                                val est = (-w[i - 2] + 9.0 * p1 + 9.0 * n1 - w[i + 2]) / 16.0
                                w[i] = est.coerceIn(-1.0, 1.0)
                                clicks++
                            }
                        } else if (crackleSensitivity > 0.05 && dPrev > crackleThr && dNext > crackleThr && neighborDiff < crackleThr * 0.50) {
                            if (sustainedJump) {
                                protectedCount++
                            } else {
                                w[i] = 0.5 * (p1 + n1)
                                crackles++
                            }
                        }
                    }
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
                        if (deHissEnabled) {
                            val hi = hfSplit[c].process(s)
                            hfPeak = max(hfPeak, abs(hi))
                            hfEnv = if (hfPeak > hfEnv) hfPeak else rel * hfEnv + (1.0 - rel) * hfPeak
                            // Attenuate quiet steady hiss (< -28 dBFS) without dulling loud cymbals/air
                            val hissFactor = if (hfEnv < 0.04) hissCutMax else (hissCutMax * (0.04 / hfEnv)).coerceIn(0.0, hissCutMax)
                            s -= hi * hissFactor
                        }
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

            WavCodec.StreamingWavWriter(outputWav, sr, ch, h.bitsPerSample.coerceIn(16, 24)).use { writer ->
                WavCodec.streamFrames(current, chunkFrames = 2048) { _, buf, frames, _ ->
                    if (isCancelled()) throw InterruptedException("Vocal Restore cancelled")
                    for (f in 0 until frames) {
                        var subPeak = 0.0
                        var sibPeak = 0.0
                        var bodyPeak = 0.0
                        var breathPeak = 0.0
                        for (c in 0 until ch) {
                            var s = buf[f * ch + c]
                            // Dynamic De-Plosive: only cuts sudden low < 95 Hz bursts ("p"/"b")
                            if (params.dePlosiveEnabled) {
                                val sub = subLp[c].process(s)
                                subPeak = max(subPeak, abs(sub))
                                subEnv = if (subPeak > subEnv) atk * subEnv + (1.0 - atk) * subPeak else rel * subEnv + (1.0 - rel) * subPeak
                                if (subEnv > 0.22) {
                                    val cut = ((subEnv - 0.22) * 2.2).coerceIn(0.0, 0.72)
                                    s -= sub * cut
                                    if (f % 64 == 0) plosives++
                                }
                            }
                            s = warmth[c].process(s)
                            s = clarity[c].process(s)
                            bodyPeak = max(bodyPeak, abs(s))

                            // Advanced band-split dynamic De-Ess
                            if (params.deEssEnabled && params.deEssAmount > 0.02) {
                                val sib = sibBp[c].process(s)
                                sibPeak = max(sibPeak, abs(sib))
                                sibEnv = if (sibPeak > sibEnv) sibPeak else rel * sibEnv + (1.0 - rel) * sibPeak
                                if (sibEnv > 0.055) {
                                    val duck = ((sibEnv - 0.055) * 4.2 * params.deEssAmount).coerceIn(0.0, 0.75)
                                    s -= sib * duck
                                }
                            }

                            // Natural De-Breath: gently dips unvoiced mid-high breath noise between phrases, never hard-muting!
                            if (params.deBreathEnabled) {
                                val br = breathBp[c].process(s)
                                breathPeak = max(breathPeak, abs(br))
                                breathEnv = if (breathPeak > breathEnv) breathPeak else rel * breathEnv + (1.0 - rel) * breathPeak
                                bodyEnv = if (bodyPeak > bodyEnv) bodyPeak else rel * bodyEnv + (1.0 - rel) * bodyPeak
                                if (bodyEnv in 0.004..0.075 && breathEnv > bodyEnv * 0.55) {
                                    s *= (0.5 + 0.5 * breathMinGain)
                                    if (f % 128 == 0) breaths++
                                }
                            }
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
        // Spectral prominence / metallic resonance check from 10-band octave spectrum
        if (analysis.spectrumBandsDb.size == 10) {
            val active = analysis.spectrumBandsDb.filter { it > -65.0 }
            if (active.size >= 4) {
                val avg = active.average()
                val peakIdx = analysis.spectrumBandsDb.indices.maxByOrNull { analysis.spectrumBandsDb[it] } ?: -1
                val excess = if (peakIdx in 0..9) analysis.spectrumBandsDb[peakIdx] - avg else 0.0
                if (peakIdx in 1..8 && excess > 11.5) {
                    val centerHz = FftProcessor.OCTAVE_CENTERS_HZ[peakIdx].toInt()
                    findings.add(
                        ArtifactFinding(
                            id = "art_ring",
                            type = ArtifactType.METALLIC_RINGING,
                            startMs = 0L,
                            endMs = analysis.durationMs,
                            freqLowHz = (centerHz * 0.7).toInt(),
                            freqHighHz = (centerHz * 1.4).toInt(),
                            severity = if (excess > 14.0) "HIGH" else "MEDIUM",
                            confidencePercent = if (excess > 14.0) 84 else 74,
                            artisticRiskNote = "Strong pure-tone synths or solo instruments can raise one octave band — preview A/B if intentional.",
                            proposedAction = "Run Anti-Prominence Spectrale (STFT) around $centerHz Hz (+${"%.1f".format(excess)} dB)",
                            canAutoRepair = true
                        )
                    )
                }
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

        val ring = DoubleArray(STFT_SIZE)
        var ringFill = 0
        var colIdx = 0
        var nextCapture = startFrame

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, buf, frames, offset ->
            if (colIdx >= cols || offset > endFrame + STFT_SIZE) return@streamFrames false
            for (f in 0 until frames) {
                val gf = offset + f
                if (gf < startFrame) continue
                if (ringFill > 0 || gf >= nextCapture) {
                    var m = 0.0
                    for (c in 0 until ch) m += buf[f * ch + c]
                    ring[ringFill++] = m / ch.toDouble()
                    if (ringFill == STFT_SIZE) {
                        val mag = FftProcessor.calibratedMagnitudeSpectrum(ring)
                        for (r in 0 until rows) {
                            val k0 = ((r.toDouble() / rows) * mag.size).toInt().coerceIn(0, mag.lastIndex)
                            val k1 = (((r + 1).toDouble() / rows) * mag.size).toInt().coerceIn(k0, mag.lastIndex)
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
            minFreqHz = 20.0,
            maxFreqHz = sr * 0.5,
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
        val bins = half + 1
        val binHz = sr.toDouble() / STFT_SIZE.toDouble()
        val window = periodicHann(STFT_SIZE)
        val real = DoubleArray(STFT_SIZE)
        val imag = DoubleArray(STFT_SIZE)
        val inRing = Array(ch) { DoubleArray(STFT_SIZE) }
        val olaOut = Array(ch) { DoubleArray(STFT_SIZE) }
        val inHop = Array(ch) { DoubleArray(STFT_HOP) }
        val outChunk = DoubleArray(STFT_HOP * ch)

        var hopFill = 0
        var hopIndex = 0L
        var modifiedBinsTotal = 0

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("Spectral Repair cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == STFT_HOP) {
                        val centerMs = ((hopIndex * STFT_HOP + half) * 1000L) / sr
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
                                    // Smooth edge crossfade (first/last 15% of time region)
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
                            System.arraycopy(olaOut[c], STFT_HOP, olaOut[c], 0, STFT_HOP)
                            for (i in 0 until STFT_HOP) olaOut[c][i] = real[STFT_HOP + i]
                        }
                        if (hopIndex > 0L) writer.writeInterleaved(outChunk, STFT_HOP)
                        hopIndex++
                        hopFill = 0
                    }
                }
                true
            }
            if (hopFill > 0) {
                for (c in 0 until ch) {
                    for (i in 0 until hopFill) outChunk[i * ch + c] = (olaOut[c][i] + inHop[c][i] * 0.5).coerceIn(-1.0, 1.0)
                }
                writer.writeInterleaved(outChunk, hopFill)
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
