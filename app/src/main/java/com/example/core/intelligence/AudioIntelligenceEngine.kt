package com.example.core.intelligence

import com.example.core.fingerprint.AudioFingerprintProfile
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.models.AnalysisResult
import kotlin.math.abs

enum class AnomalySeverity(val rank: Int, val label: String) {
    INFO(0, "Info"),
    LOW(1, "Low"),
    MEDIUM(2, "Medium"),
    HIGH(3, "High"),
    CRITICAL(4, "Critical")
}

data class AudioAnomaly(
    val code: String,
    val title: String,
    val severity: AnomalySeverity,
    val measuredEvidence: String,
    val probableImpact: String,
    val possibleFixes: List<String>,
    val recommendedParameters: Map<String, String>,
    val rationale: String
)

data class SignalMeasurements(
    val lufsIntegrated: Double,
    val lufsShortTermMax: Double,
    val loudnessRangeLu: Double,
    val samplePeakDbfs: Double,
    val truePeakDbtp: Double,
    val rmsDbfs: Double,
    val crestFactorDb: Double,
    val dcOffsetLinear: Double,
    val clippingSamples: Long,
    val clippingEvents: Int,
    val stereoCorrelation: Double,
    val totalSilenceMs: Long,
    val spectrumBandsDb: List<Double>,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val durationMs: Long
)

data class SignalEstimations(
    val tonalTiltLowToHighDb: Double,
    val lowEndEnergyExcessDb: Double,
    val harshPresenceExcessDb: Double,
    val noiseFloorEstimateDbfs: Double,
    val dynamicDensityLabel: String,
    val stereoWidthRisk: String,
    val bpmEstimate: Double?,
    val musicalKeyEstimate: String?,
    val spectralProminenceExcessDb: Double = 0.0,
    val spectralProminenceBandLabel: String = "",
    val subBassRumbleExcessDb: Double = 0.0,
    val midrangeBoxinessExcessDb: Double = 0.0,
    val highAirDeficitDb: Double = 0.0,
    val recommendedHpfHz: Float = 28f,
    val recommendedLowMidDipDb: Float = 0f,
    val recommendedAirBoostDb: Float = 0f,
    val estimationDisclaimer: String = "Estimations derived strictly from numeric FFT/loudness metrics — not human listening."
)

data class AudioIntelligenceReport(
    val trackName: String,
    val sourceSha256: String,
    val measurements: SignalMeasurements,
    val estimations: SignalEstimations,
    val aiInterpretation: String?,
    val aiInterpretationSource: String,
    val anomalies: List<AudioAnomaly>,
    val overallHealthScore: Int,
    val confidencePercent: Int,
    val limitations: List<String>,
    val fingerprintCode: String? = null,
    val metadataSummary: String? = null,
    val analyzedAtMs: Long = System.currentTimeMillis()
)

/**
 * V8 Central Audio Intelligence Engine.
 * Strict separation of responsibilities:
 * - [SignalMeasurements]: real numeric DSP measurements only.
 * - [SignalEstimations]: deterministic derived indicators clearly flagged as estimates.
 * - [aiInterpretation]: optional reasoning from Multi-AI (never claims to have heard the audio).
 */
object AudioIntelligenceEngine {

    // 10-band octave reference indices in AnalysisResult.spectrumBandsDb:
    // 0=31Hz, 1=62Hz, 2=125Hz, 3=250Hz, 4=500Hz, 5=1kHz, 6=2kHz, 7=4kHz, 8=8kHz, 9=16kHz
    fun analyze(
        analysis: AnalysisResult,
        metadata: AudioMetadataRecord? = null,
        fingerprint: AudioFingerprintProfile? = null,
        detectedBpm: Double? = null,
        detectedKey: String? = null,
        aiInterpretation: String? = null,
        aiProviderLabel: String = "unavailable_offline_numeric_only"
    ): AudioIntelligenceReport {
        val m = SignalMeasurements(
            lufsIntegrated = analysis.lufsIntegrated,
            lufsShortTermMax = analysis.lufsShortTermMax,
            loudnessRangeLu = analysis.loudnessRangeLu,
            samplePeakDbfs = analysis.samplePeakDbfs,
            truePeakDbtp = analysis.truePeakDbtp,
            rmsDbfs = analysis.rmsDbfs,
            crestFactorDb = analysis.crestFactorDb,
            dcOffsetLinear = analysis.dcOffsetLinear,
            clippingSamples = analysis.clippingSamples,
            clippingEvents = analysis.clippingEvents,
            stereoCorrelation = analysis.stereoCorrelation,
            totalSilenceMs = analysis.totalSilenceMs,
            spectrumBandsDb = analysis.spectrumBandsDb,
            sampleRate = analysis.sampleRate,
            bitDepth = analysis.bitDepth,
            channels = analysis.channels,
            durationMs = analysis.durationMs
        )

        val bands = if (analysis.spectrumBandsDb.size >= 10) analysis.spectrumBandsDb else List(10) { -30.0 }
        val lowAvg = (bands[0] + bands[1] + bands[2]) / 3.0
        val midAvg = (bands[3] + bands[4] + bands[5]) / 3.0
        val presenceAvg = (bands[6] + bands[7]) / 2.0
        val highAvg = (bands[8] + bands[9]) / 2.0

        val lowExcess = lowAvg - midAvg
        val harshExcess = presenceAvg - midAvg
        val tilt = highAvg - lowAvg
        val noiseFloorEst = computeNoiseFloorEstimate(analysis)

        val subRumbleExcess = if (bands.size >= 4) (bands[0] - maxOf(bands[1], midAvg)).coerceAtLeast(0.0) else 0.0
        val boxinessExcess = if (bands.size >= 6) (((bands[3] + bands[4]) / 2.0) - maxOf(bands[2], bands[5])).coerceAtLeast(0.0) else 0.0
        val airDeficit = if (bands.size >= 10) (midAvg - highAvg - 6.5).coerceAtLeast(0.0) else 0.0

        val recHpf = when {
            subRumbleExcess > 7.0 -> 40f
            subRumbleExcess > 4.0 -> 34f
            abs(analysis.dcOffsetLinear) > 0.005 -> 28f
            else -> 24f
        }
        val recLowMidDip = if (boxinessExcess > 3.0) {
            (-(boxinessExcess * 0.38f).toFloat()).coerceIn(-2.5f, -0.8f)
        } else 0f
        val recAirBoost = if (airDeficit > 4.0 && analysis.crestFactorDb > 6.5) {
            ((airDeficit * 0.32f).toFloat()).coerceIn(0.6f, 2.0f)
        } else 0f

        val dynamicLabel = when {
            analysis.crestFactorDb < 6.0 || analysis.loudnessRangeLu < 3.0 -> "HEAVILY_COMPRESSED"
            analysis.crestFactorDb < 9.5 -> "MODERN_LOUD"
            analysis.crestFactorDb <= 16.0 -> "BALANCED_DYNAMIC"
            else -> "VERY_DYNAMIC"
        }

        val stereoRisk = when {
            analysis.channels < 2 -> "MONO"
            analysis.stereoCorrelation < -0.1 -> "PHASE_CANCELLATION_RISK"
            analysis.stereoCorrelation < 0.25 -> "WIDE_CHECK_MONO"
            analysis.stereoCorrelation > 0.95 -> "NEAR_MONO"
            else -> "HEALTHY_STEREO"
        }

        val bpmVal = detectedBpm ?: metadata?.bpm?.toDoubleOrNull()
        val keyVal = detectedKey ?: metadata?.musicalKey?.takeIf { it.isNotBlank() }

        val activeBands = bands.filter { it > -65.0 }
        val bandLabels = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
        val (promExcess, promBandLabel) = if (activeBands.size >= 4) {
            val maxIdx = bands.indices.maxByOrNull { bands[it] } ?: 5
            ((bands[maxIdx] - activeBands.average()).coerceAtLeast(0.0)) to bandLabels[maxIdx]
        } else 0.0 to ""

        val est = SignalEstimations(
            tonalTiltLowToHighDb = tilt,
            lowEndEnergyExcessDb = lowExcess,
            harshPresenceExcessDb = harshExcess,
            noiseFloorEstimateDbfs = noiseFloorEst,
            dynamicDensityLabel = dynamicLabel,
            stereoWidthRisk = stereoRisk,
            bpmEstimate = bpmVal,
            musicalKeyEstimate = keyVal,
            spectralProminenceExcessDb = promExcess,
            spectralProminenceBandLabel = promBandLabel,
            subBassRumbleExcessDb = subRumbleExcess,
            midrangeBoxinessExcessDb = boxinessExcess,
            highAirDeficitDb = airDeficit,
            recommendedHpfHz = recHpf,
            recommendedLowMidDipDb = recLowMidDip,
            recommendedAirBoostDb = recAirBoost
        )

        val anomalies = detectAnomalies(m, est)
        val penalty = anomalies.sumOf {
            when (it.severity) {
                AnomalySeverity.CRITICAL -> 28
                AnomalySeverity.HIGH -> 18
                AnomalySeverity.MEDIUM -> 10
                AnomalySeverity.LOW -> 4
                AnomalySeverity.INFO -> 0
            }
        }
        val healthScore = (100 - penalty).coerceIn(0, 100)

        val limitations = buildList {
            add("Numeric DSP telemetry only: engine does not perform perceptual human listening.")
            if (analysis.isLossyDecoded) add("Source is lossy-decoded; original pre-codec peaks and noise floor cannot be reconstructed.")
            if (analysis.durationMs < 5000L) add("Short duration (< 5 s) reduces integrated LUFS and LRA statistical confidence.")
            if (bpmVal == null) add("BPM not measured or tagged in this pass.")
            if (keyVal == null) add("Musical key not measured or tagged in this pass.")
            if (aiInterpretation.isNullOrBlank()) add("No external AI interpretation attached; conclusions come purely from deterministic rules.")
        }

        val confidence = when {
            analysis.durationMs < 1500L -> 55
            analysis.durationMs < 5000L -> 72
            analysis.isLossyDecoded -> 82
            else -> 92
        }

        val metaSummary = metadata?.let {
            "title='${it.title}', artist='${it.artist}', album='${it.album}', isrc='${it.isrc}'"
        }

        return AudioIntelligenceReport(
            trackName = analysis.fileName,
            sourceSha256 = analysis.sha256,
            measurements = m,
            estimations = est,
            aiInterpretation = aiInterpretation?.takeIf { it.isNotBlank() },
            aiInterpretationSource = if (aiInterpretation.isNullOrBlank()) "offline_deterministic" else aiProviderLabel,
            anomalies = anomalies.sortedByDescending { it.severity.rank },
            overallHealthScore = healthScore,
            confidencePercent = confidence,
            limitations = limitations,
            fingerprintCode = fingerprint?.compactCode,
            metadataSummary = metaSummary
        )
    }

    private fun computeNoiseFloorEstimate(analysis: AnalysisResult): Double {
        if (analysis.waveformPeaks.isEmpty()) return (analysis.rmsDbfs - 30.0).coerceAtLeast(-96.0)
        val sorted = analysis.waveformPeaks.filter { it > 0f }.sorted()
        if (sorted.isEmpty()) return -96.0
        val p10 = sorted[(sorted.size * 0.10).toInt().coerceIn(0, sorted.lastIndex)]
        return if (p10 <= 1e-6f) -96.0 else (20.0 * kotlin.math.log10(p10.toDouble())).coerceIn(-96.0, 0.0)
    }

    private fun detectAnomalies(m: SignalMeasurements, est: SignalEstimations): List<AudioAnomaly> {
        val list = mutableListOf<AudioAnomaly>()

        // 1. Clipping & True Peak overshoot
        if (m.clippingSamples > 0 || m.truePeakDbtp > -0.1) {
            val sev = if (m.clippingSamples > 250 || m.truePeakDbtp > 0.3) AnomalySeverity.CRITICAL else AnomalySeverity.HIGH
            list.add(
                AudioAnomaly(
                    code = "CLIPPING_OR_TP_OVERSHOOT",
                    title = "Digital Clipping / True Peak Overshoot",
                    severity = sev,
                    measuredEvidence = "Clipping=${m.clippingSamples} samples (${m.clippingEvents} events), True Peak=${"%.2f".format(m.truePeakDbtp)} dBTP",
                    probableImpact = "Audible crackle, distortion on DACs, and inter-sample overs during lossy transcoding.",
                    possibleFixes = listOf("Run de-clipping pass", "Lower peak ceiling to -1.0 dBTP", "Apply True-Peak limiting"),
                    recommendedParameters = mapOf("deClipEnabled" to "true", "ceilingDbtp" to "-1.0"),
                    rationale = "Restores headroom and prevents encoder distortion."
                )
            )
        }

        // 2. DC Offset
        if (abs(m.dcOffsetLinear) >= 0.005) {
            list.add(
                AudioAnomaly(
                    code = "DC_OFFSET",
                    title = "Significant DC Offset",
                    severity = if (abs(m.dcOffsetLinear) >= 0.02) AnomalySeverity.HIGH else AnomalySeverity.MEDIUM,
                    measuredEvidence = "DC offset=${"%.4f".format(m.dcOffsetLinear)}",
                    probableImpact = "Asymmetric headroom loss and clicks at edit/fade boundaries.",
                    possibleFixes = listOf("Remove DC offset", "Apply gentle 25–30 Hz high-pass filter"),
                    recommendedParameters = mapOf("removeDcOffset" to "true", "highPassHz" to "28"),
                    rationale = "Centers the waveform symmetrically around zero."
                )
            )
        }

        // 3. Too Quiet / Low Loudness
        if (m.lufsIntegrated < -22.0 && m.rmsDbfs < -24.0) {
            list.add(
                AudioAnomaly(
                    code = "LOW_LOUDNESS",
                    title = "Significantly Quiet Signal",
                    severity = if (m.lufsIntegrated < -30.0) AnomalySeverity.HIGH else AnomalySeverity.MEDIUM,
                    measuredEvidence = "LUFS=${"%.1f".format(m.lufsIntegrated)}, RMS=${"%.1f".format(m.rmsDbfs)} dBFS",
                    probableImpact = "Low playback level compared to standard streaming/broadcast targets; may boost noise perception.",
                    possibleFixes = listOf("Apply clean gain staging toward target LUFS", "Verify noise floor before lifting"),
                    recommendedParameters = mapOf("targetLufs" to "-14.0", "ceilingDbtp" to "-1.0"),
                    rationale = "Controlled gain staging raises loudness safely without unnecessary crushing."
                )
            )
        }

        // 4. Over-compressed / Crushed Dynamics
        if (m.crestFactorDb < 6.0 || (m.durationMs >= 8000L && m.loudnessRangeLu < 2.8)) {
            list.add(
                AudioAnomaly(
                    code = "OVER_COMPRESSED",
                    title = "Heavily Compressed / Low Dynamics",
                    severity = AnomalySeverity.HIGH,
                    measuredEvidence = "Crest factor=${"%.1f".format(m.crestFactorDb)} dB, LRA=${"%.1f".format(m.loudnessRangeLu)} LU",
                    probableImpact = "Listener fatigue, flat transients, reduced punch and spatial depth.",
                    possibleFixes = listOf("Avoid adding bus compression", "Preserve existing transients", "Consider lowering target LUFS"),
                    recommendedParameters = mapOf("compRatio" to "1.0", "multibandEnabled" to "false"),
                    rationale = "More compression would worsen transient loss without improving quality."
                )
            )
        }

        // 5. Phase / Stereo Cancellation
        if (m.channels >= 2 && m.stereoCorrelation < 0.0) {
            list.add(
                AudioAnomaly(
                    code = "PHASE_PROBLEM",
                    title = "Negative Stereo Phase Correlation",
                    severity = if (m.stereoCorrelation < -0.35) AnomalySeverity.CRITICAL else AnomalySeverity.HIGH,
                    measuredEvidence = "Stereo correlation=${"%.2f".format(m.stereoCorrelation)}",
                    probableImpact = "Severe cancellation / hollow thin sound when summed to mono (phones, clubs, broadcast).",
                    possibleFixes = listOf("Do NOT widen stereo", "Narrow width to 0.75–0.90", "Apply mono-maker below 120–160 Hz"),
                    recommendedParameters = mapOf("stereoWidth" to "0.85", "monoMakerHz" to "140"),
                    rationale = "Reduces out-of-phase side energy and anchors low frequencies in mono."
                )
            )
        }

        // 6. Excessive Low-End
        if (est.lowEndEnergyExcessDb > 9.0) {
            list.add(
                AudioAnomaly(
                    code = "EXCESS_BASS",
                    title = "Excessive Low-Frequency Buildup",
                    severity = if (est.lowEndEnergyExcessDb > 14.0) AnomalySeverity.HIGH else AnomalySeverity.MEDIUM,
                    measuredEvidence = "Low-vs-Mid delta=${"%.1f".format(est.lowEndEnergyExcessDb)} dB",
                    probableImpact = "Muddy mix, triggers premature limiter pumping, wastes headroom.",
                    possibleFixes = listOf("Apply gentle HPF 32–40 Hz", "Cut low shelf slightly (-1.5 to -3.0 dB)"),
                    recommendedParameters = mapOf("highPassHz" to "36", "lowShelfDb" to "-2.0", "lowMidDipDb" to "-1.2"),
                    rationale = "Frees headroom and improves midrange clarity."
                )
            )
        }

        // 7. Harsh Upper-Mids / Highs
        if (est.harshPresenceExcessDb > 6.5) {
            list.add(
                AudioAnomaly(
                    code = "HARSH_HIGHS",
                    title = "Aggressive Presence / High-Mid Peak",
                    severity = AnomalySeverity.MEDIUM,
                    measuredEvidence = "Presence-vs-Mid delta=${"%.1f".format(est.harshPresenceExcessDb)} dB",
                    probableImpact = "Sibilance, ear fatigue on headphones and small speakers.",
                    possibleFixes = listOf("Apply gentle de-esser", "Attenuate 2–4 kHz presence slightly"),
                    recommendedParameters = mapOf("deEsserAmount" to "0.45", "presenceDb" to "-1.5"),
                    rationale = "Tames piercing peaks without dulling air."
                )
            )
        }

        // 8. Elevated Noise Floor (estimate)
        if (est.noiseFloorEstimateDbfs > -42.0 && m.rmsDbfs > -35.0) {
            list.add(
                AudioAnomaly(
                    code = "ELEVATED_NOISE_FLOOR",
                    title = "Elevated Background Noise Floor (Estimate)",
                    severity = AnomalySeverity.MEDIUM,
                    measuredEvidence = "10th-percentile peak floor≈${"%.1f".format(est.noiseFloorEstimateDbfs)} dBFS",
                    probableImpact = "Hiss, hum, or room noise noticeable in quiet passages or after loudness normalization.",
                    possibleFixes = listOf("Enable gentle noise gate", "Enable de-hum notch if 50/60 Hz hum present"),
                    recommendedParameters = mapOf("noiseGateEnabled" to "true", "noiseGateThresholdDb" to "-48", "deHumEnabled" to "true"),
                    rationale = "Suppresses idle background noise cautiously without choking musical tails."
                )
            )
        }

        // 8b. Spectral Prominence / Narrowband Resonance Spike
        if (est.spectralProminenceExcessDb > 8.5) {
            val sev = if (est.spectralProminenceExcessDb > 12.0) AnomalySeverity.HIGH else AnomalySeverity.MEDIUM
            val strength = (0.55 + (est.spectralProminenceExcessDb - 8.5) * 0.04).coerceIn(0.55, 0.90)
            list.add(
                AudioAnomaly(
                    code = "SPECTRAL_PROMINENCE",
                    title = "Spectral Prominence / Resonance (${est.spectralProminenceBandLabel})",
                    severity = sev,
                    measuredEvidence = "${est.spectralProminenceBandLabel} exceeds mean spectrum by +${"%.1f".format(est.spectralProminenceExcessDb)} dB",
                    probableImpact = "Piercing narrowband resonance, honky mids, or harsh coloration that limits clean loudness.",
                    possibleFixes = listOf("Enable STFT Spectral Prominence Cleaner", "Gentle adaptive resonance attenuation"),
                    recommendedParameters = mapOf(
                        "spectralProminenceEnabled" to "true",
                        "spectralProminenceStrength" to "%.2f".format(strength),
                        "spectralProminenceThresholdDb" to "5.5"
                    ),
                    rationale = "Smooths excessive spectral spikes toward the surrounding envelope while leaving balanced frequencies intact."
                )
            )
        }

        // 8c. Infrasonic Sub-Bass Rumble (< 40 Hz mud)
        if (est.subBassRumbleExcessDb > 6.0) {
            val hpfCutoff = est.recommendedHpfHz.toInt()
            list.add(
                AudioAnomaly(
                    code = "INFRASONIC_SUB_RUMBLE",
                    title = "Infrasonic Sub-Bass Rumble (< 40 Hz)",
                    severity = if (est.subBassRumbleExcessDb > 10.0) AnomalySeverity.HIGH else AnomalySeverity.MEDIUM,
                    measuredEvidence = "31.5 Hz sub energy exceeds adjacent bass by +${"%.1f".format(est.subBassRumbleExcessDb)} dB",
                    probableImpact = "Wastes amplifier power and triggers premature limiter compression without audible musical benefit.",
                    possibleFixes = listOf("Apply precision high-pass filter at $hpfCutoff Hz", "Clean sub-bass rumble in Cleaning module"),
                    recommendedParameters = mapOf("highPassEnabled" to "true", "highPassHz" to "$hpfCutoff"),
                    rationale = "Removes inaudible infrasonic mud to maximize clean loudness and dynamic punch."
                )
            )
        }

        // 8d. Midrange Boxiness / Mud (250–500 Hz buildup)
        if (est.midrangeBoxinessExcessDb > 4.0) {
            list.add(
                AudioAnomaly(
                    code = "MIDRANGE_BOXINESS",
                    title = "Midrange Boxiness / Mud Buildup (250–500 Hz)",
                    severity = AnomalySeverity.MEDIUM,
                    measuredEvidence = "Low-mids (250–500 Hz) exceed adjacent octave reference by +${"%.1f".format(est.midrangeBoxinessExcessDb)} dB",
                    probableImpact = "Hollow, congested or boxy acoustic timbre masking vocal clarity and instrument definition.",
                    possibleFixes = listOf("Apply targeted low-mid notch at 320 Hz (${"%.1f".format(est.recommendedLowMidDipDb)} dB)", "Subtle multiband decompression"),
                    recommendedParameters = mapOf("lowMidDipDb" to "%.1f".format(est.recommendedLowMidDipDb)),
                    rationale = "De-congests critical speech and instrument body frequencies to restore clarity."
                )
            )
        }

        // 8e. Dull Spectral Rolloff / Air Deficit (> 8 kHz)
        if (est.highAirDeficitDb > 5.5 && m.crestFactorDb > 6.0) {
            list.add(
                AudioAnomaly(
                    code = "DULL_SPECTRAL_ROLLOFF",
                    title = "Dull Spectral Rolloff / High Air Deficit",
                    severity = AnomalySeverity.LOW,
                    measuredEvidence = "Highs (> 8 kHz) are -${"%.1f".format(est.highAirDeficitDb)} dB below balanced master target",
                    probableImpact = "Veiled, dark or muffled acoustic presence lacking modern broadcast sheen.",
                    possibleFixes = listOf("Apply subtle air shelf +${"%.1f".format(est.recommendedAirBoostDb)} dB @ 16 kHz", "Subtle harmonic exciter polish"),
                    recommendedParameters = mapOf("airShelfDb" to "%.1f".format(est.recommendedAirBoostDb)),
                    rationale = "Gently opens the acoustic air band without exaggerating harsh presence or sibilance."
                )
            )
        }

        // 9. Long Silence
        if (m.durationMs > 3000L && m.totalSilenceMs > m.durationMs * 0.25) {
            list.add(
                AudioAnomaly(
                    code = "EXCESS_SILENCE",
                    title = "Long Silence Segments Detected",
                    severity = AnomalySeverity.LOW,
                    measuredEvidence = "Silence=${m.totalSilenceMs} ms / ${m.durationMs} ms",
                    probableImpact = "Awkward gaps or un-trimmed intros/outros.",
                    possibleFixes = listOf("Review start/end trim", "Keep artistic pauses intentionally"),
                    recommendedParameters = mapOf("trimEdges" to "true"),
                    rationale = "Suggests checking edges without silently cutting musical pauses."
                )
            )
        }

        if (list.isEmpty()) {
            list.add(
                AudioAnomaly(
                    code = "CLEAN_SIGNAL",
                    title = "Balanced Signal — No Critical Defects",
                    severity = AnomalySeverity.INFO,
                    measuredEvidence = "LUFS=${"%.1f".format(m.lufsIntegrated)}, TP=${"%.2f".format(m.truePeakDbtp)} dBTP, Crest=${"%.1f".format(m.crestFactorDb)} dB",
                    probableImpact = "Signal is technically clean; heavy processing is unnecessary.",
                    possibleFixes = listOf("Preserve original dynamics", "Optional subtle mastering to target LUFS only"),
                    recommendedParameters = emptyMap(),
                    rationale = "Avoid unnecessary processing when measurements are healthy."
                )
            )
        }
        return list
    }
}
