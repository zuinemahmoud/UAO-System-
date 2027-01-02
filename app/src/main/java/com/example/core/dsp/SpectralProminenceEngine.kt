package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Detected narrowband spectral resonance / prominence finding with full metrology.
 */
data class SpectralResonance(
    val id: String,
    val frequencyHz: Double,
    val widthHz: Double,
    val prominenceDb: Double,
    val persistenceMs: Long,
    val presenceRatio: Double,
    val confidence: Float,
    val isHarmonicSeriesCandidate: Boolean = false,
    val enabled: Boolean = true,
    val maxCutOverrideDb: Double? = null
)

/**
 * User-configurable parameters for the Mission 3 LOT 2 Spectral Prominence Engine.
 */
data class SpectralProminenceConfig(
    /** Sensitivity / amount [0.0..1.0]. 0.0 guarantees bit-transparent output (< -90 dBFS diff). */
    val strength: Double = 0.65,
    /** Base prominence threshold above local robust envelope (dB). */
    val thresholdDb: Double = 6.0,
    /** Maximum attenuation cap per resonance (dB). */
    val maxDepthDb: Double = 14.0,
    /** Finesse / sharpness [0.0..1.0]. Higher = narrower Q notches & narrower smoothing. */
    val sharpness: Double = 0.65,
    /** Processing frequency range (Hz). */
    val minFreqHz: Double = 35.0,
    val maxFreqHz: Double = 18500.0,
    /** Dynamic attack time (ms). */
    val attackMs: Double = 12.0,
    /** Dynamic release time (ms). */
    val releaseMs: Double = 110.0,
    /** Dry/wet mix [0.0..1.0], time-aligned with exact WOLA latency compensation. */
    val dryWet: Double = 1.0,
    /** Fraction-of-octave half-width for the robust median envelope (e.g. 0.5 = ±0.5 oct). */
    val smoothOctaves: Double = 0.5,
    /** Absolute silence gate (dBFS) excluding quiet gaps from persistence statistics. */
    val silenceGateDbfs: Double = -58.0,
    /** Minimum active-frame presence ratio [0..1] for a peak to be considered persistent. */
    val minPresenceRatio: Double = 0.35,
    /** Optional per-resonance overrides keyed by resonance ID (enabled + optional custom depth). */
    val resonanceOverrides: Map<String, Pair<Boolean, Double?>> = emptyMap(),
    /** Optional resonance ID to audition in bandpass solo (null = normal repair output). */
    val soloResonanceId: String? = null,
    /** When true, only detects and returns metrology without rewriting/attenuating audio. */
    val detectOnly: Boolean = false
)

/**
 * Result of spectral prominence detection (without altering audio).
 */
data class SpectralProminenceDetectionResult(
    val resonances: List<SpectralResonance>,
    val peakFrequencyHz: Int,
    val maxExcessDb: Double,
    val fftSize: Int,
    val hopSize: Int,
    val overlapRatio: Double,
    val activeFramesAnalyzed: Int,
    val totalFramesAnalyzed: Int,
    val sampleRate: Int
)

/**
 * Mission 3 LOT 2 — High-precision Spectral Prominence & Resonance Engine.
 *
 * Key properties:
 * - Periodic sqrt-Hann analysis + synthesis WOLA with 75% overlap (exact COLA = 2.0 -> scale 0.5).
 * - Adaptive FFT size: 2048 at <= 48 kHz (~23.4 Hz bin spacing @ 48 kHz), 4096 at > 48 kHz.
 * - Calibrated dBFS magnitude scaling (2.0 / sum(window)) eliminating the -6.02 dB Hann bias.
 * - Exact zero-delay frame-aligned output: output frame count == input frame count for ALL lengths.
 * - Robust median local envelope computed in log-frequency (fraction-of-octave) excluding a
 *   guard band around each bin, eliminating pink-noise slope bias and self-lifting peaks.
 * - Temporal persistence & silence gating + broadband spectral-flux transient protection.
 * - Harmonic-series awareness to avoid falsely attenuating musical melodies and balanced chords.
 * - Stereo-linked detection & gain application (zero L/R image shift, detects out-of-phase resonances).
 * - Separate attack/release times, dB-domain frequency smoothing, dry/wet alignment, per-resonance
 *   toggle/override/solo support, bounded RAM footprint for Galaxy A05s (4 GB).
 */
object SpectralProminenceEngine {

    private const val MIN_LOW_FREQ_SIDE_BINS = 2
    private const val MAX_MEDIAN_SAMPLES = 48
    private const val GUARD_MIN_BINS = 2

    fun chooseFftSize(sampleRate: Int): Int = if (sampleRate > 48_000) 4096 else 2048

    fun analyzeWav(
        inputWav: File,
        config: SpectralProminenceConfig = SpectralProminenceConfig(),
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): SpectralProminenceDetectionResult {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val n = chooseFftSize(sr)
        val hop = n / 4 // 75% overlap
        val win = sqrtPeriodicHann(n)
        val winSum = win.sum().coerceAtLeast(1e-12)
        return detectInternal(inputWav, sr, ch, header.totalFrames.coerceAtLeast(1L), n, hop, win, winSum, config, isCancelled, onProgress).first
    }

    fun processWav(
        inputWav: File,
        outputWav: File,
        config: SpectralProminenceConfig = SpectralProminenceConfig(),
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): SpectralProminenceStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val outBits = header.bitsPerSample.coerceIn(16, 24)
        val alpha = config.strength.coerceIn(0.0, 1.0)
        val wetMix = config.dryWet.coerceIn(0.0, 1.0)

        // Exact transparent bypass when strength == 0 or dryWet == 0 and not auditioning solo
        if (!config.detectOnly && config.soloResonanceId == null && (alpha <= 1e-6 || wetMix <= 1e-6)) {
            WavCodec.copyWavBitPerfect(inputWav, outputWav, isCancelled = isCancelled, onProgress = { onProgress(it) })
            return SpectralProminenceStats(
                peakFrequencyHz = 0,
                maxExcessDb = 0.0,
                avgAttenuationDb = 0.0,
                framesProcessed = 0,
                resonances = emptyList(),
                fftSizeUsed = chooseFftSize(sr),
                overlapRatio = 0.75,
                activeFramesAnalyzed = 0,
                outputFrames = totalFrames,
                honestNote = "Bypass transparent (force ou mix à 0 %)."
            )
        }

        val n = chooseFftSize(sr)
        val hop = n / 4 // 75% overlap
        val half = n / 2
        val bins = half + 1
        val binHz = sr.toDouble() / n.toDouble()
        val win = sqrtPeriodicHann(n)
        val winSum = win.sum().coerceAtLeast(1e-12)
        val magScale = 2.0 / winSum

        // Pass 1: Robust STFT detection (silence-gated, transient-gated, stereo-linked, median envelope)
        val (detection, binStaticCutDb) = detectInternal(
            inputWav = inputWav,
            sr = sr,
            ch = ch,
            totalFrames = totalFrames,
            n = n,
            hop = hop,
            win = win,
            winSum = winSum,
            config = config,
            isCancelled = isCancelled,
            onProgress = { p -> onProgress(p * 0.35f) }
        )

        if (config.detectOnly) {
            WavCodec.copyWavBitPerfect(inputWav, outputWav, isCancelled = isCancelled)
            return SpectralProminenceStats(
                peakFrequencyHz = detection.peakFrequencyHz,
                maxExcessDb = detection.maxExcessDb,
                avgAttenuationDb = 0.0,
                framesProcessed = detection.totalFramesAnalyzed,
                resonances = detection.resonances,
                fftSizeUsed = n,
                overlapRatio = 0.75,
                activeFramesAnalyzed = detection.activeFramesAnalyzed,
                outputFrames = totalFrames,
                honestNote = "Analyse seule (${detection.resonances.size} résonance(s) détectée(s))."
            )
        }

        // Apply user resonance overrides (disable / custom max depth / solo)
        val soloTarget = config.soloResonanceId?.let { id -> detection.resonances.firstOrNull { it.id == id } }
        val activeCutDb = DoubleArray(bins)
        val maxDepthCap = config.maxDepthDb.coerceIn(0.0, 24.0)
        val baseThresh = config.thresholdDb.coerceIn(2.0, 24.0)

        for (res in detection.resonances) {
            val ov = config.resonanceOverrides[res.id]
            val enabled = ov?.first ?: res.enabled
            if (!enabled) continue
            val depthCap = (ov?.second ?: maxDepthCap).coerceIn(0.0, 24.0)
            val centerBin = (res.frequencyHz / binHz).roundToInt().coerceIn(1, half - 1)
            val halfWidthBins = maxOf(
                1,
                ((res.widthHz * 0.5) / binHz).roundToInt() + ((1.0 - config.sharpness.coerceIn(0.0, 1.0)) * 2.0).roundToInt()
            )
            // Gaussian bell attenuation in dB domain centered on the detected resonance.
            // Soft-knee proportional cut pulls persistent spikes down toward the local envelope.
            val sigma = maxOf(1.0, halfWidthBins.toDouble() * 0.85)
            val kneeRatio = ((res.prominenceDb - baseThresh * 0.75) / (baseThresh * 0.75).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
            val proportionalCut = res.prominenceDb * (0.35 + 0.65 * alpha) * kneeRatio
            val targetCut = min(depthCap, max(binStaticCutDb[centerBin], proportionalCut))
            val k0 = (centerBin - halfWidthBins * 2).coerceAtLeast(1)
            val k1 = (centerBin + halfWidthBins * 2).coerceAtMost(half - 1)
            for (k in k0..k1) {
                val dist = (k - centerBin).toDouble()
                val shape = exp(-0.5 * (dist / sigma) * (dist / sigma))
                val cDb = (targetCut * shape).coerceIn(0.0, depthCap)
                if (cDb > activeCutDb[k]) activeCutDb[k] = cDb
            }
        }

        // Dynamic fallback curve only for persistent high-confidence bins (not transient/harmonic melody)
        val minBin = maxOf(1, (config.minFreqHz.coerceIn(20.0, 1000.0) / binHz).toInt())
        val maxBin = minOf(half - 1, (config.maxFreqHz.coerceIn(2000.0, sr * 0.49) / binHz).toInt())
        // Subtle dB smoothing preserves target notch depth at the exact resonance bin
        val sideWeight = ((1.0 - config.sharpness.coerceIn(0.0, 1.0)) * 0.30).coerceIn(0.04, 0.22)
        val centerWeight = 1.0 - 2.0 * sideWeight

        // Precompute attack/release smoothing coefficients in hop domain
        val hopSec = hop.toDouble() / sr.toDouble()
        val atkCoeff = exp(-hopSec / (config.attackMs.coerceIn(1.0, 200.0) / 1000.0))
        val relCoeff = exp(-hopSec / (config.releaseMs.coerceIn(10.0, 1000.0) / 1000.0))

        // Solo bandpass mask if user auditions one specific resonance
        val soloMask = soloTarget?.let { target ->
            DoubleArray(bins) { k ->
                val f = k * binHz
                val bw = max(target.widthHz * 1.4, binHz * 2.5)
                val d = abs(f - target.frequencyHz)
                if (d <= bw * 0.5) 1.0 else if (d <= bw) 0.5 * (1.0 + cos(PI * (d - bw * 0.5) / (bw * 0.5))) else 0.0
            }
        }

        // Pass 2: Stereo-linked 75% overlap sqrt-Hann WOLA with exact length preservation
        val realCh = Array(ch) { DoubleArray(n) }
        val imagCh = Array(ch) { DoubleArray(n) }
        val inRing = Array(ch) { DoubleArray(n) }
        val dryRing = Array(ch) { DoubleArray(n) }
        val olaOut = Array(ch) { DoubleArray(n) }
        val inHop = Array(ch) { DoubleArray(hop) }
        val linkedDb = DoubleArray(bins)
        val rawCutDb = DoubleArray(bins)
        val smoothCutDb = DoubleArray(bins)
        val envCutDb = DoubleArray(bins)
        val medianScratch = DoubleArray(MAX_MEDIAN_SAMPLES)
        val prevMag = DoubleArray(bins)
        var prevFrameReady = false
        val outChunk = DoubleArray(hop * ch)

        val silenceLin = FftProcessor.dbToLinear(config.silenceGateDbfs.coerceIn(-90.0, -30.0))
        var hopFill = 0
        var hopIndex = 0L
        var emittedFrames = 0L
        val latencyFrames = (n - hop).toLong()
        var activeCutSumDb = 0.0
        var activeCutCount = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, ch, outBits, dither = false).use { writer ->
            val processHop = {
                var frameRmsSq = 0.0
                for (c in 0 until ch) {
                    System.arraycopy(inRing[c], hop, inRing[c], 0, n - hop)
                    System.arraycopy(inHop[c], 0, inRing[c], n - hop, hop)
                    System.arraycopy(dryRing[c], hop, dryRing[c], 0, n - hop)
                    System.arraycopy(inHop[c], 0, dryRing[c], n - hop, hop)

                    val r = realCh[c]
                    val im = imagCh[c]
                    for (i in 0 until n) {
                        val s = inRing[c][i]
                        frameRmsSq += s * s
                        r[i] = s * win[i]
                        im[i] = 0.0
                    }
                    FftProcessor.fft(r, im)
                }
                val frameRms = sqrt(frameRmsSq / (n.toDouble() * ch.toDouble()))

                // Stereo-linked power magnitude (max across channels preserves out-of-phase & panned resonances)
                var totalMag = 0.0
                var flux = 0.0
                for (k in 0 until bins) {
                    var maxM = 0.0
                    for (c in 0 until ch) {
                        val m = hypot(realCh[c][k], imagCh[c][k]) * magScale
                        if (m > maxM) maxM = m
                    }
                    linkedDb[k] = FftProcessor.linearToDb(maxM, -120.0)
                    totalMag += maxM
                    if (prevFrameReady) {
                        val diff = maxM - prevMag[k]
                        if (diff > 0.0) flux += diff
                    }
                    prevMag[k] = maxM
                }
                val normFlux = if (totalMag > 1e-9) flux / totalMag else 0.0
                val isTransient = prevFrameReady && normFlux > 0.32
                prevFrameReady = true

                if (soloMask != null) {
                    // Solo audition: isolate only the selected resonance band
                    for (c in 0 until ch) {
                        val r = realCh[c]
                        val im = imagCh[c]
                        for (k in 0 until bins) {
                            val g = soloMask[k]
                            r[k] *= g
                            im[k] *= g
                            if (k in 1 until half) {
                                val m = n - k
                                r[m] *= g
                                im[m] *= g
                            }
                        }
                        FftProcessor.ifft(r, im)
                        for (i in 0 until n) olaOut[c][i] += r[i] * win[i] * 0.5
                    }
                } else {
                    // Compute per-bin target attenuation (dB) combining persistent resonance contour + safe dynamic cap
                    val slope = 0.45 + 0.55 * alpha
                    for (k in 0 until bins) {
                        var cut = activeCutDb[k]
                        if (cut > 0.0 && frameRms > silenceLin && !isTransient && k in minBin..maxBin) {
                            // Modulate resonance cut dynamically with instantaneous excess so silent bins aren't over-cut
                            val envDb = robustLocalEnvelopeDb(linkedDb, k, minBin, maxBin, binHz, config.smoothOctaves, config.sharpness, medianScratch)
                            if (envDb.isFinite()) {
                                val instEx = (linkedDb[k] - envDb).coerceAtLeast(0.0)
                                val effThr = frequencyThresholdDb(k * binHz, baseThresh)
                                if (instEx > effThr * 0.6) {
                                    val dynCut = (instEx * (0.35 + 0.65 * alpha)).coerceIn(0.0, maxDepthCap)
                                    cut = max(cut * 0.88, dynCut).coerceAtMost(cut)
                                } else {
                                    cut *= 0.25
                                }
                            }
                        } else if (isTransient) {
                            // Protect sharp drum/pluck transients from dulling
                            cut *= 0.15
                        }
                        rawCutDb[k] = cut
                    }

                    // Subtle 3-tap dB-domain frequency smoothing (preserves center notch depth)
                    for (k in 0 until bins) {
                        val cL = rawCutDb[(k - 1).coerceAtLeast(0)]
                        val c0 = rawCutDb[k]
                        val cR = rawCutDb[(k + 1).coerceAtMost(bins - 1)]
                        val freqSmooth = sideWeight * cL + centerWeight * c0 + sideWeight * cR
                        // Separate attack / release in dB domain
                        val prev = envCutDb[k]
                        val next = if (freqSmooth > prev) {
                            atkCoeff * prev + (1.0 - atkCoeff) * freqSmooth
                        } else {
                            relCoeff * prev + (1.0 - relCoeff) * freqSmooth
                        }
                        envCutDb[k] = next
                        smoothCutDb[k] = next
                        if (k in minBin..maxBin && next > 0.2) {
                            activeCutSumDb += next
                            activeCutCount++
                        }
                    }

                    // Apply identical stereo-linked gain to all channels (zero L/R image shift)
                    for (c in 0 until ch) {
                        val r = realCh[c]
                        val im = imagCh[c]
                        for (k in 0 until bins) {
                            val cDb = smoothCutDb[k]
                            if (cDb > 1e-4) {
                                val g = FftProcessor.dbToLinear(-cDb)
                                r[k] *= g
                                im[k] *= g
                                if (k in 1 until half) {
                                    val m = n - k
                                    r[m] *= g
                                    im[m] *= g
                                }
                            }
                        }
                        FftProcessor.ifft(r, im)
                        for (i in 0 until n) olaOut[c][i] += r[i] * win[i] * 0.5
                    }
                }

                // Emit aligned hop strictly within [latencyFrames, latencyFrames + totalFrames)
                val hopStart = hopIndex * hop
                var emitCount = 0
                for (i in 0 until hop) {
                    val globalPos = hopStart + i
                    if (globalPos >= latencyFrames && emittedFrames < totalFrames) {
                        for (c in 0 until ch) {
                            val wet = olaOut[c][i]
                            val dry = inRing[c][i] // aligned exact dry sample at frame `globalPos - latencyFrames`!
                            val mixed = if (soloMask != null) wet else dry * (1.0 - wetMix) + wet * wetMix
                            outChunk[emitCount * ch + c] = mixed.coerceIn(-1.0, 1.0)
                        }
                        emitCount++
                        emittedFrames++
                    }
                }
                if (emitCount > 0) {
                    writer.writeInterleaved(outChunk, emitCount)
                }

                // Shift OLA buffer left by hop and clear tail
                for (c in 0 until ch) {
                    System.arraycopy(olaOut[c], hop, olaOut[c], 0, n - hop)
                    java.util.Arrays.fill(olaOut[c], n - hop, n, 0.0)
                }
                hopIndex++
            }

            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Spectral Prominence cancelled")
                for (f in 0 until frames) {
                    for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                    hopFill++
                    if (hopFill == hop) {
                        processHop()
                        hopFill = 0
                    }
                }
                onProgress((0.35f + ((offset + frames).toFloat() / totalFrames.toFloat()) * 0.60f).coerceIn(0.35f, 0.95f))
                true
            }

            // Flush trailing zeros until exact totalFrames are emitted (zero truncation, zero unwindowed tail!)
            var guardHops = 0
            val maxFlushHops = (n / hop) + 4
            while (emittedFrames < totalFrames && guardHops < maxFlushHops) {
                if (isCancelled()) throw InterruptedException("Spectral Prominence cancelled")
                for (c in 0 until ch) {
                    for (i in hopFill until hop) inHop[c][i] = 0.0
                }
                processHop()
                hopFill = 0
                guardHops++
            }
        }

        onProgress(1f)
        val avgAttDb = if (activeCutCount > 0L) (activeCutSumDb / activeCutCount.toDouble()).coerceIn(0.0, 24.0) else 0.0
        val note = when {
            soloTarget != null -> "Écoute solo de la résonance ${soloTarget.frequencyHz.roundToInt()} Hz."
            detection.resonances.isEmpty() -> "Aucune résonance fixe persistante détectée — signal préservé."
            else -> "${detection.resonances.size} résonance(s) fixe(s) détectée(s) (STFT $n-pt, recouvrement 75%, enveloppe médiane log)."
        }

        return SpectralProminenceStats(
            peakFrequencyHz = detection.peakFrequencyHz,
            maxExcessDb = detection.maxExcessDb,
            avgAttenuationDb = avgAttDb,
            framesProcessed = hopIndex.toInt(),
            resonances = detection.resonances,
            fftSizeUsed = n,
            overlapRatio = 0.75,
            activeFramesAnalyzed = detection.activeFramesAnalyzed,
            outputFrames = emittedFrames,
            honestNote = note
        )
    }

    private fun detectInternal(
        inputWav: File,
        sr: Int,
        ch: Int,
        totalFrames: Long,
        n: Int,
        hop: Int,
        win: DoubleArray,
        winSum: Double,
        config: SpectralProminenceConfig,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Pair<SpectralProminenceDetectionResult, DoubleArray> {
        val half = n / 2
        val bins = half + 1
        val binHz = sr.toDouble() / n.toDouble()
        val magScale = 2.0 / winSum
        val minBin = maxOf(1, (config.minFreqHz.coerceIn(20.0, 1000.0) / binHz).toInt())
        val maxBin = minOf(half - 1, (config.maxFreqHz.coerceIn(2000.0, sr * 0.49) / binHz).toInt())
        val baseThresh = config.thresholdDb.coerceIn(2.0, 24.0)
        val silenceLin = FftProcessor.dbToLinear(config.silenceGateDbfs.coerceIn(-90.0, -30.0))

        // Accumulate per-bin statistics strictly over non-silent, non-transient frames
        val excessCount = IntArray(bins)
        val excessSumDb = DoubleArray(bins)
        val excessMaxDb = DoubleArray(bins)
        val binPowerSum = DoubleArray(bins)
        val binLogPowerFrames = IntArray(bins)
        var activeFrames = 0
        var totalHops = 0

        val inRing = Array(ch) { DoubleArray(n) }
        val inHop = Array(ch) { DoubleArray(hop) }
        val real = DoubleArray(n)
        val imag = DoubleArray(n)
        val linkedMag = DoubleArray(bins)
        val linkedDb = DoubleArray(bins)
        val prevMag = DoubleArray(bins)
        val medianScratch = DoubleArray(MAX_MEDIAN_SAMPLES)
        var prevReady = false
        var hopFill = 0

        // Sample densely for short files, stride-bound long files only to keep Galaxy A05s analysis responsive
        val maxAnalysisHops = 600
        val hopMs = (hop * 1000.0) / sr.toDouble()

        WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, buf, frames, offset ->
            if (isCancelled()) throw InterruptedException("Spectral Prominence analysis cancelled")
            for (f in 0 until frames) {
                for (c in 0 until ch) inHop[c][hopFill] = buf[f * ch + c]
                hopFill++
                if (hopFill == hop) {
                    var frameRmsSq = 0.0
                    for (c in 0 until ch) {
                        System.arraycopy(inRing[c], hop, inRing[c], 0, n - hop)
                        System.arraycopy(inHop[c], 0, inRing[c], n - hop, hop)
                        for (i in 0 until n) {
                            val s = inRing[c][i]
                            frameRmsSq += s * s
                        }
                    }
                    totalHops++
                    val stride = maxOf(1, (totalFrames / (hop.toLong() * maxAnalysisHops)).toInt())
                    if ((totalHops - 1) % stride == 0) {
                        val frameRms = sqrt(frameRmsSq / (n.toDouble() * ch.toDouble()))
                        if (frameRms > silenceLin) {
                            java.util.Arrays.fill(linkedMag, 0.0)
                            for (c in 0 until ch) {
                                for (i in 0 until n) {
                                    real[i] = inRing[c][i] * win[i]
                                    imag[i] = 0.0
                                }
                                FftProcessor.fft(real, imag)
                                for (k in 0 until bins) {
                                    val m = hypot(real[k], imag[k]) * magScale
                                    if (m > linkedMag[k]) linkedMag[k] = m
                                }
                            }
                            var totalMag = 0.0
                            var flux = 0.0
                            for (k in 0 until bins) {
                                val m = linkedMag[k]
                                linkedDb[k] = FftProcessor.linearToDb(m, -120.0)
                                totalMag += m
                                if (prevReady) {
                                    val d = m - prevMag[k]
                                    if (d > 0.0) flux += d
                                }
                                prevMag[k] = m
                            }
                            val normFlux = if (totalMag > 1e-9) flux / totalMag else 0.0
                            val isTransient = prevReady && normFlux > 0.32
                            prevReady = true

                            if (!isTransient) {
                                activeFrames++
                                for (k in minBin..maxBin) {
                                    binPowerSum[k] += linkedMag[k] * linkedMag[k]
                                    binLogPowerFrames[k]++
                                    val db = linkedDb[k]
                                    if (db < -78.0) continue
                                    val envDb = robustLocalEnvelopeDb(linkedDb, k, minBin, maxBin, binHz, config.smoothOctaves, config.sharpness, medianScratch)
                                    if (!envDb.isFinite()) continue
                                    val ex = db - envDb
                                    val effThr = frequencyThresholdDb(k * binHz, baseThresh)
                                    if (ex > effThr) {
                                        excessCount[k]++
                                        excessSumDb[k] += ex
                                        if (ex > excessMaxDb[k]) excessMaxDb[k] = ex
                                    }
                                }
                            }
                        }
                    }
                    hopFill = 0
                }
            }
            onProgress(((offset + frames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
            true
        }

        val longTermDb = DoubleArray(bins) { k ->
            if (binLogPowerFrames[k] > 0) {
                val p = binPowerSum[k] / binLogPowerFrames[k].toDouble()
                if (p > 1e-14) 10.0 * log10(p) else -120.0
            } else -120.0
        }

        val binStaticCutDb = DoubleArray(bins)
        val rawPeaks = mutableListOf<SpectralResonance>()
        var globalMaxExcessDb = 0.0
        var globalPeakHz = 0

        if (activeFrames >= 3) {
            val minPresence = config.minPresenceRatio.coerceIn(0.15, 0.90)
            // Compute long-term prominence curve on stereo-linked power spectrum
            val ltPromDb = DoubleArray(bins)
            for (k in minBin..maxBin) {
                val envDb = robustLocalEnvelopeDb(longTermDb, k, minBin, maxBin, binHz, config.smoothOctaves, config.sharpness, medianScratch)
                if (envDb.isFinite() && longTermDb[k] > -75.0) {
                    ltPromDb[k] = (longTermDb[k] - envDb).coerceAtLeast(0.0)
                }
            }

            // All prominent local maxima (even shorter-lived notes) provide harmonic context for chord/melody detection
            val harmonicContextBins = mutableListOf<Int>()
            for (k in (minBin + 1) until maxBin) {
                val p = ltPromDb[k]
                val effThr = frequencyThresholdDb(k * binHz, baseThresh)
                if (p > effThr && p >= ltPromDb[k - 1] && p >= ltPromDb[k + 1] && longTermDb[k] > -65.0) {
                    harmonicContextBins.add(k)
                }
            }

            // Detect distinct persistent local-maxima resonance peaks
            val candidateBins = harmonicContextBins.filter { k ->
                excessCount[k].toDouble() / activeFrames.toDouble() >= minPresence
            }

            for (k in candidateBins) {
                val prom = ltPromDb[k]
                val effThr = frequencyThresholdDb(k * binHz, baseThresh)
                val presence = excessCount[k].toDouble() / activeFrames.toDouble()

                // Parabolic interpolation in dB domain for sub-bin frequency accuracy!
                val a = longTermDb[k - 1]
                val b = longTermDb[k]
                val c = longTermDb[k + 1]
                val denom = a - 2.0 * b + c
                val delta = if (abs(denom) > 1e-6) (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5) else 0.0
                val exactFreqHz = ((k + delta) * binHz).coerceIn(config.minFreqHz, config.maxFreqHz)

                // Estimate -3 dB peak width (Hz)
                var leftK = k
                while (leftK > minBin && longTermDb[leftK] > b - 3.5) leftK--
                var rightK = k
                while (rightK < maxBin && longTermDb[rightK] > b - 3.5) rightK++
                val widthHz = ((rightK - leftK).coerceAtLeast(1) * binHz)

                // Harmonic series check: balanced octave/integer partials (or 1/h decaying musical harmonics)
                // protect musical chords & melodies while STILL catching an overwhelmingly louder outlier resonance!
                val partnerDbs = harmonicContextBins.filter { pk ->
                    if (abs(pk - k) < 2) false
                    else {
                        val f = pk * binHz
                        val ratio = if (f > exactFreqHz) f / exactFreqHz else exactFreqHz / f
                        val ni = ratio.roundToInt()
                        ni in 2..8 && abs(ratio - ni) / ni < 0.055
                    }
                }.map { longTermDb[it] }.sorted()

                val isBalancedHarmonic = if (partnerDbs.size >= 2) {
                    val partnerMax = partnerDbs[partnerDbs.lastIndex]
                    // Musical chord / natural 1/h harmonic series: this peak is NOT an extreme outlier (> 10 dB above strongest harmonic partner)
                    b <= partnerMax + 10.0 && partnerDbs.any { abs(it - b) <= 18.0 }
                } else false

                val suppressDueToHarmony = isBalancedHarmonic
                val rawConfidence = (
                    0.45 * ((prom - effThr) / 10.0).coerceIn(0.0, 1.0) +
                        0.45 * ((presence - minPresence) / (1.0 - minPresence).coerceAtLeast(0.1)).coerceIn(0.0, 1.0) +
                        0.10 * (if (widthHz < exactFreqHz * 0.25) 1.0 else 0.4)
                    ).toFloat().coerceIn(0f, 1f)

                if (prom > globalMaxExcessDb && !suppressDueToHarmony) {
                    globalMaxExcessDb = prom
                    globalPeakHz = exactFreqHz.roundToInt()
                }

                if (!suppressDueToHarmony) {
                    val persistStride = maxOf(1, (totalFrames / (hop.toLong() * maxAnalysisHops)).toInt())
                    val persistMs = (excessCount[k].toLong() * persistStride * hopMs).roundToLong()
                    val res = SpectralResonance(
                        id = "res_${exactFreqHz.roundToInt()}hz",
                        frequencyHz = exactFreqHz,
                        widthHz = widthHz,
                        prominenceDb = prom,
                        persistenceMs = persistMs,
                        presenceRatio = presence,
                        confidence = if (isBalancedHarmonic) rawConfidence * 0.55f else rawConfidence,
                        isHarmonicSeriesCandidate = isBalancedHarmonic,
                        enabled = true
                    )
                    rawPeaks.add(res)
                    val cut = (prom * (0.45 + 0.55 * config.strength.coerceIn(0.0, 1.0))).coerceIn(0.0, config.maxDepthDb.coerceIn(0.0, 24.0))
                    binStaticCutDb[k] = cut
                }
            }
        }

        // Merge peaks closer than 1/12 octave (keep strongest) and sort by prominence descending
        val merged = mutableListOf<SpectralResonance>()
        for (cand in rawPeaks.sortedByDescending { it.prominenceDb }) {
            val overlaps = merged.any { existing ->
                val ratio = max(cand.frequencyHz, existing.frequencyHz) / min(cand.frequencyHz, existing.frequencyHz).coerceAtLeast(1.0)
                ratio < 1.06
            }
            if (!overlaps) merged.add(cand)
        }

        val det = SpectralProminenceDetectionResult(
            resonances = merged.take(16),
            peakFrequencyHz = globalPeakHz,
            maxExcessDb = globalMaxExcessDb,
            fftSize = n,
            hopSize = hop,
            overlapRatio = 0.75,
            activeFramesAnalyzed = activeFrames,
            totalFramesAnalyzed = totalHops,
            sampleRate = sr
        )
        return det to binStaticCutDb
    }

    /**
     * Frequency-dependent prominence threshold:
     * slightly stricter (< 120 Hz) to spare musical bass fundamentals & room warmth,
     * nominal in mids (120 Hz – 8 kHz), slightly relaxed (> 10 kHz) for air/cymbals.
     */
    private fun frequencyThresholdDb(freqHz: Double, baseThresholdDb: Double): Double = when {
        freqHz < 80.0 -> baseThresholdDb + 3.0
        freqHz < 120.0 -> baseThresholdDb + 1.5
        freqHz > 10_000.0 -> baseThresholdDb + 1.5
        else -> baseThresholdDb
    }

    /**
     * Computes a robust local spectral envelope around bin [k] using the median of left and right
     * fraction-of-octave bands (excluding a guard band around [k]).
     * Returning Double.NaN when either side lacks support prevents false positives at pink-noise edges.
     */
    private fun robustLocalEnvelopeDb(
        dbSpectrum: DoubleArray,
        k: Int,
        minBin: Int,
        maxBin: Int,
        binHz: Double,
        smoothOctaves: Double,
        sharpness: Double,
        scratch: DoubleArray
    ): Double {
        val freq = k * binHz
        val octFactor = Math.pow(2.0, smoothOctaves.coerceIn(0.25, 1.0))
        val guardBins = maxOf(GUARD_MIN_BINS, (3.0 - sharpness.coerceIn(0.0, 1.0) * 1.5).roundToInt())
        val lowEnd = k - guardBins
        val highStart = k + guardBins
        val lowStart = maxOf(minBin, min(lowEnd - 3, ((freq / octFactor) / binHz).toInt()))
        val highEnd = minOf(maxBin, max(highStart + 3, ((freq * octFactor) / binHz).toInt()))

        val leftSpan = (lowEnd - lowStart + 1).coerceAtLeast(0)
        val rightSpan = (highEnd - highStart + 1).coerceAtLeast(0)
        if (leftSpan < MIN_LOW_FREQ_SIDE_BINS && k <= minBin + MIN_LOW_FREQ_SIDE_BINS) {
            return Double.NaN
        }
        if (rightSpan < MIN_LOW_FREQ_SIDE_BINS && k >= maxBin - MIN_LOW_FREQ_SIDE_BINS) {
            return Double.NaN
        }

        // Balance samples equally from left & right bands so pink-noise -3 dB/oct slope cancels out!
        val perSideTarget = (MAX_MEDIAN_SAMPLES / 2)
        var leftCount = 0
        var leftMedian = Double.NaN
        if (leftSpan >= 2) {
            val step = maxOf(1, leftSpan / perSideTarget)
            var idx = lowStart
            while (idx <= lowEnd && leftCount < perSideTarget) {
                scratch[leftCount++] = dbSpectrum[idx]
                idx += step
            }
            if (leftCount > 0) {
                leftMedian = medianInPlace(scratch, 0, leftCount)
            }
        }

        var rightCount = 0
        var rightMedian = Double.NaN
        if (rightSpan >= 2) {
            val step = maxOf(1, rightSpan / perSideTarget)
            var idx = highStart
            while (idx <= highEnd && rightCount < perSideTarget) {
                scratch[perSideTarget + rightCount] = dbSpectrum[idx]
                rightCount++
                idx += step
            }
            if (rightCount > 0) {
                rightMedian = medianInPlace(scratch, perSideTarget, rightCount)
            }
        }

        return when {
            leftMedian.isFinite() && rightMedian.isFinite() -> {
                // Using the higher of (average, slightly-weighted max) rejects monotonic slopes while spotting narrow peaks cleanly
                val avgSide = 0.5 * (leftMedian + rightMedian)
                val maxSide = max(leftMedian, rightMedian)
                if (abs(leftMedian - rightMedian) > 4.0) 0.3 * avgSide + 0.7 * maxSide else avgSide
            }
            leftMedian.isFinite() -> leftMedian
            rightMedian.isFinite() -> rightMedian
            else -> Double.NaN
        }
    }

    private fun medianInPlace(arr: DoubleArray, start: Int, count: Int): Double {
        if (count <= 0) return Double.NaN
        if (count == 1) return arr[start]
        java.util.Arrays.sort(arr, start, start + count)
        val mid = start + count / 2
        return if (count % 2 == 1) arr[mid] else 0.5 * (arr[mid - 1] + arr[mid])
    }

    private fun sqrtPeriodicHann(size: Int): DoubleArray = DoubleArray(size) { i ->
        val h = 0.5 * (1.0 - cos(2.0 * PI * i.toDouble() / size.toDouble()))
        sqrt(h.coerceAtLeast(0.0))
    }

    private fun Double.roundToLong(): Long = kotlin.math.round(this).toLong()
}
