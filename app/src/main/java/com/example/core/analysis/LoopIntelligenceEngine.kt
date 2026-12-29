package com.example.core.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class RhythmAnalysis(
    val estimatedBpm: Double?,
    val estimatedMeasures: Int?,
    val transientRegularity: Double, // 0..1
    val confidence: Double           // 0..1
)

data class TonalAnalysis(
    val estimatedKey: String?,
    val chromaStability: Double,     // 0..1
    val dominantFreqHz: Double?
)

data class LoopAnalysis(
    val durationSec: Double,
    val sampleRate: Int,
    val boundaryJumpAmplitude: Double, // |last - first| in normalized [-1, 1]
    val clickRiskDetected: Boolean,
    val rmsDb: Double,
    val peakDb: Double,
    val crestFactorDb: Double,
    val dcOffset: Double,
    val silenceEdgeRatio: Double,      // 0..1 fraction of silence at head/tail
    val energyDeltaStartEndDb: Double,
    val seamlessScore: Double          // 0..1
)

data class ScoreBreakdown(
    val rhythm: Int,          // /25
    val seamContinuity: Int,  // /20
    val transients: Int,      // /15
    val level: Int,           // /15
    val cleanliness: Int,     // /15
    val tonalCoherence: Int   // /10
) {
    val total: Int get() = (rhythm + seamContinuity + transients + level + cleanliness + tonalCoherence).coerceIn(0, 100)
}

data class MusicIntelligenceReport(
    val loopAnalysis: LoopAnalysis,
    val rhythmAnalysis: RhythmAnalysis,
    val tonalAnalysis: TonalAnalysis,
    val breakdown: ScoreBreakdown,
    val totalScore: Int,
    val recommendations: List<String>,
    val engineNote: String = "Analyse PCM locale pure Kotlin (Essentia non intégré — licence AGPL-3.0/commerciale à valider)."
)

/**
 * MFTH Loop Intelligence Engine (Phase 5).
 * Computes real, explainable loop continuity, transient regularity, tonal stability, and cleanliness
 * directly from normalized mono PCM samples in [-1.0, 1.0].
 */
object LoopIntelligenceEngine {

    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun analyzeMonoPcm(samples: FloatArray, sampleRate: Int): MusicIntelligenceReport {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val n = samples.size
        if (n < 64) {
            val emptyLoop = LoopAnalysis(0.0, sampleRate, 0.0, false, -96.0, -96.0, 0.0, 0.0, 1.0, 0.0, 0.0)
            val emptyRhythm = RhythmAnalysis(null, null, 0.0, 0.0)
            val emptyTonal = TonalAnalysis(null, 0.0, null)
            val bd = ScoreBreakdown(0, 0, 0, 0, 0, 0)
            return MusicIntelligenceReport(emptyLoop, emptyRhythm, emptyTonal, bd, 0, listOf("Fichier trop court pour une analyse de boucle fiable."))
        }

        val durationSec = n.toDouble() / sampleRate.toDouble()
        var sum = 0.0
        var sumSq = 0.0
        var peak = 0.0
        var clippedCount = 0
        for (i in 0 until n) {
            val v = samples[i].toDouble().coerceIn(-1.5, 1.5)
            sum += v
            sumSq += v * v
            val av = abs(v)
            if (av > peak) peak = av
            if (av >= 0.999) clippedCount++
        }
        val dcOffset = sum / n
        val rms = sqrt(sumSq / n)
        val rmsDb = if (rms > 1e-6) 20.0 * log10(rms) else -96.0
        val peakDb = if (peak > 1e-6) 20.0 * log10(peak) else -96.0
        val crestDb = (peakDb - rmsDb).coerceAtLeast(0.0)

        // Start vs end seam discontinuity
        val edgeJump = abs(samples[n - 1].toDouble() - samples[0].toDouble())
        val slopeStart = if (n > 2) abs(samples[1].toDouble() - samples[0].toDouble()) else 0.0
        val slopeEnd = if (n > 2) abs(samples[n - 1].toDouble() - samples[n - 2].toDouble()) else 0.0
        val clickRisk = edgeJump > 0.12 || abs(slopeEnd - slopeStart) > 0.18

        // Start/end RMS delta (50 ms windows)
        val win = min(n / 4, max(32, (sampleRate * 0.05).toInt()))
        val startRms = windowRms(samples, 0, win)
        val endRms = windowRms(samples, n - win, win)
        val energyDeltaDb = abs(toDb(startRms) - toDb(endRms)).coerceAtMost(48.0)

        // Leading/trailing silence ratio
        val silenceThresh = 0.0025
        var headSil = 0
        while (headSil < n && abs(samples[headSil]) < silenceThresh) headSil++
        var tailSil = 0
        while (tailSil < n - headSil && abs(samples[n - 1 - tailSil]) < silenceThresh) tailSil++
        val silenceEdgeRatio = (headSil + tailSil).toDouble() / n.toDouble()

        val seamlessScore = (1.0 - (edgeJump / 0.5).coerceIn(0.0, 0.65) - (energyDeltaDb / 40.0).coerceIn(0.0, 0.35))
            .coerceIn(0.0, 1.0)

        val loop = LoopAnalysis(
            durationSec = durationSec,
            sampleRate = sampleRate,
            boundaryJumpAmplitude = edgeJump,
            clickRiskDetected = clickRisk,
            rmsDb = rmsDb,
            peakDb = peakDb,
            crestFactorDb = crestDb,
            dcOffset = dcOffset,
            silenceEdgeRatio = silenceEdgeRatio,
            energyDeltaStartEndDb = energyDeltaDb,
            seamlessScore = seamlessScore
        )

        val rhythm = estimateRhythm(samples, sampleRate, durationSec)
        val tonal = estimateTonalStability(samples, sampleRate)

        // Explainable scoring: Rythme 25, Raccord 20, Transitoires 15, Niveau 15, Propreté 15, Cohérence tonale 10
        val rhythmPts = (rhythm.confidence * 25.0).roundToInt().coerceIn(0, 25)
        val seamPts = (seamlessScore * 20.0 - if (clickRisk) 5.0 else 0.0).roundToInt().coerceIn(0, 20)
        val transientPts = (rhythm.transientRegularity * 15.0).roundToInt().coerceIn(0, 15)
        val levelPts = when {
            rmsDb in -22.0..-8.0 && peakDb <= -0.5 -> 15
            rmsDb in -28.0..-6.0 && peakDb <= 0.0 -> 11
            rmsDb > -40.0 -> 7
            else -> 2
        }
        val clipRatio = clippedCount.toDouble() / n.toDouble()
        val cleanlinessPenalty = (clipRatio * 400.0 + abs(dcOffset) * 80.0 + silenceEdgeRatio * 12.0).coerceIn(0.0, 15.0)
        val cleanlinessPts = (15.0 - cleanlinessPenalty).roundToInt().coerceIn(0, 15)
        val tonalPts = (tonal.chromaStability * 10.0).roundToInt().coerceIn(0, 10)

        val breakdown = ScoreBreakdown(
            rhythm = rhythmPts,
            seamContinuity = seamPts,
            transients = transientPts,
            level = levelPts,
            cleanliness = cleanlinessPts,
            tonalCoherence = tonalPts
        )

        val recommendations = buildList {
            if (clickRisk) add("Raccord de boucle à risque de clic (saut = ${"%.3f".format(edgeJump)}) : appliquer un micro-fondu croisé 2–10 ms.")
            if (silenceEdgeRatio > 0.08) add("Silences détectés aux extrémités (${(silenceEdgeRatio * 100).roundToInt()} %) : rogner pour un calage rythmique propre.")
            if (clipRatio > 0.001) add("Écrêtage détecté (${(clipRatio * 100).let { "%.2f".format(it) }} %) : lancer le module De-clip/Cleaning.")
            if (abs(dcOffset) > 0.01) add("Décalage DC mesuré (${"%.4f".format(dcOffset)}) : appliquer un filtre passe-haut DC.")
            if (peakDb > -0.3) add("Crête très élevée (${"%.1f".format(peakDb)} dBFS) : prévoir une marge True-Peak de -1.0 dBTP.")
            if (isEmpty()) add("Boucle cohérente et exploitable dans un projet DAW/MFTH.")
        }

        return MusicIntelligenceReport(
            loopAnalysis = loop,
            rhythmAnalysis = rhythm,
            tonalAnalysis = tonal,
            breakdown = breakdown,
            totalScore = breakdown.total,
            recommendations = recommendations
        )
    }

    private fun estimateRhythm(samples: FloatArray, sampleRate: Int, durationSec: Double): RhythmAnalysis {
        // Compute envelope energy at ~100 Hz hop
        val hop = max(64, sampleRate / 100)
        val frames = samples.size / hop
        if (frames < 16) return RhythmAnalysis(null, null, 0.5, 0.3)

        val env = DoubleArray(frames)
        for (f in 0 until frames) {
            var e = 0.0
            val start = f * hop
            for (i in start until min(samples.size, start + hop)) {
                e += samples[i] * samples[i]
            }
            env[f] = sqrt(e / hop)
        }
        val flux = DoubleArray(frames)
        for (f in 1 until frames) {
            flux[f] = max(0.0, env[f] - env[f - 1])
        }
        val meanFlux = flux.average()
        val stdFlux = sqrt(flux.map { (it - meanFlux) * (it - meanFlux) }.average())
        val regularity = if (stdFlux < 1e-5) 0.75 else {
            val peakFrames = flux.count { it > meanFlux + stdFlux * 1.2 }
            val density = peakFrames.toDouble() / durationSec.coerceAtLeast(0.5)
            // Healthy beat/transient density between 0.5 and 8 Hz
            if (density in 0.5..8.0) 0.9 else (1.0 - abs(density - 3.0) / 10.0).coerceIn(0.25, 0.85)
        }

        // Autocorrelation BPM search (70–170 BPM)
        val envRate = sampleRate.toDouble() / hop.toDouble()
        val minLag = (envRate * 60.0 / 170.0).roundToInt().coerceAtLeast(2)
        val maxLag = (envRate * 60.0 / 70.0).roundToInt().coerceAtMost(frames / 2)
        if (maxLag <= minLag) {
            return RhythmAnalysis(null, null, regularity, regularity * 0.6)
        }
        var bestLag = minLag
        var bestCorr = -1.0
        var zeroCorr = 0.0
        for (i in 0 until frames) zeroCorr += flux[i] * flux[i]
        for (lag in minLag..maxLag) {
            var c = 0.0
            for (i in 0 until frames - lag) c += flux[i] * flux[i + lag]
            if (c > bestCorr) {
                bestCorr = c
                bestLag = lag
            }
        }
        val normCorr = if (zeroCorr > 1e-9) (bestCorr / zeroCorr).coerceIn(0.0, 1.0) else 0.0
        val bpm = if (normCorr > 0.12) (60.0 * envRate / bestLag.toDouble()) else null
        val measures = bpm?.let { max(1, ((durationSec * it) / 240.0).roundToInt()) }
        val conf = ((normCorr * 0.6) + (regularity * 0.4)).coerceIn(0.2, 1.0)
        return RhythmAnalysis(bpm, measures, regularity, conf)
    }

    private fun estimateTonalStability(samples: FloatArray, sampleRate: Int): TonalAnalysis {
        // Lightweight DFT pitch-class probe over 3 segments to measure tonal consistency
        val segLen = min(2048, samples.size / 3).coerceAtLeast(64)
        val candidateFreqs = doubleArrayOf(
            110.0, 116.54, 123.47, 130.81, 138.59, 146.83, 155.56, 164.81,
            174.61, 185.0, 196.0, 207.65, 220.0, 246.94, 261.63, 293.66, 329.63, 392.0, 440.0
        )
        val offsets = if (samples.size >= segLen * 3) {
            intArrayOf(0, (samples.size - segLen) / 2, samples.size - segLen)
        } else intArrayOf(0)

        val peakNotes = mutableListOf<String>()
        var globalBestMag = 0.0
        var globalBestFreq: Double? = null

        for (off in offsets) {
            var bestMag = 0.0
            var bestFreq = 0.0
            for (f in candidateFreqs) {
                if (f >= sampleRate * 0.45) continue
                val mag = goertzelMagnitude(samples, off, segLen, sampleRate, f)
                if (mag > bestMag) {
                    bestMag = mag
                    bestFreq = f
                }
            }
            if (bestMag > 1e-4) {
                val midi = (69.0 + 12.0 * ln(bestFreq / 440.0) / ln(2.0)).roundToInt()
                peakNotes += NOTE_NAMES[((midi % 12) + 12) % 12]
                if (bestMag > globalBestMag) {
                    globalBestMag = bestMag
                    globalBestFreq = bestFreq
                }
            }
        }
        val dominant = peakNotes.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val stability = if (peakNotes.isEmpty() || dominant == null) 0.5 else dominant.value.toDouble() / peakNotes.size.toDouble()
        return TonalAnalysis(
            estimatedKey = dominant?.key,
            chromaStability = stability.coerceIn(0.2, 1.0),
            dominantFreqHz = globalBestFreq
        )
    }

    private fun goertzelMagnitude(samples: FloatArray, offset: Int, len: Int, sampleRate: Int, freq: Double): Double {
        val omega = 2.0 * PI * freq / sampleRate.toDouble()
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (i in 0 until len) {
            val w = 0.5 * (1.0 - cos(2.0 * PI * i / (len - 1).coerceAtLeast(1)))
            val s = samples[offset + i] * w + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
        return sqrt(max(0.0, power)) / len
    }

    private fun windowRms(samples: FloatArray, offset: Int, len: Int): Double {
        var s = 0.0
        val end = min(samples.size, offset + len)
        val count = max(1, end - offset)
        for (i in offset until end) {
            val v = samples[i].toDouble()
            s += v * v
        }
        return sqrt(s / count)
    }

    private fun toDb(lin: Double): Double = if (lin > 1e-6) 20.0 * log10(lin) else -96.0
}
