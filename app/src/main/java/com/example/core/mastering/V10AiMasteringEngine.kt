package com.example.core.mastering

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.intelligence.AnomalySeverity
import com.example.core.intelligence.AudioIntelligenceEngine
import com.example.core.intelligence.AudioIntelligenceReport
import com.example.core.intelligence.QualityControlEngine
import com.example.core.intelligence.QualityControlRequest
import com.example.core.intelligence.QualityControlVerdict
import com.example.core.models.AnalysisResult
import java.io.File
import kotlin.math.abs

data class V10TreatmentDecision(
    val issueCode: String,
    val evidence: String,
    val node: V10ChainNode,
    val reason: String,
    val expectedResult: String,
    val risks: String,
    val confidencePercent: Int,
    val acceptedByUser: Boolean = true
)

data class V10TreatmentPlan(
    val mode: V10Mode,
    val targetProfile: V10ProcessingPreset,
    val noTreatmentNeeded: Boolean,
    val noTreatmentReason: String,
    val decisions: List<V10TreatmentDecision>,
    val rejectedUnsafeCount: Int,
    val requiredQcTests: List<String>,
    val limitations: List<String>,
    val intelligenceReport: AudioIntelligenceReport
)

data class V10ExecutionResult(
    val plan: V10TreatmentPlan,
    val sourceFile: File,
    val outputFile: File?,
    val renderSummary: V10RenderSummary?,
    val beforeAnalysis: AnalysisResult,
    val afterAnalysis: AnalysisResult?,
    val qcVerdict: QualityControlVerdict?,
    val explanationLines: List<String>
)

/**
 * Undo/Redo stack holder for safe modular chain editing.
 */
class V10ChainHistory(initial: List<V10ChainNode>) {
    private val undoStack = ArrayDeque<List<V10ChainNode>>()
    private val redoStack = ArrayDeque<List<V10ChainNode>>()
    var current: List<V10ChainNode> = initial
        private set

    fun push(next: List<V10ChainNode>) {
        if (next == current) return
        undoStack.addLast(current)
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        current = next
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): List<V10ChainNode> {
        if (undoStack.isEmpty()) return current
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    fun redo(): List<V10ChainNode> {
        if (redoStack.isEmpty()) return current
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }
}

/**
 * V10 AI Mastering Decision Engine & Execution Pipeline.
 * - Uses REAL Audio Intelligence measurements (never invents metrics or claims to "listen").
 * - Can explicitly decide NO_TREATMENT_NEEDED when audio is already healthy and on target.
 * - Strictly validates & clamps every node (including AI-suggested nodes) before DSP runs.
 * - Preserves originals, re-analyzes rendered output, and runs independent V8 Quality Control.
 */
object V10AiMasteringEngine {

    /**
     * Builds a structured, evidence-backed treatment plan from actual signal measurements.
     * Any external AI JSON overrides must pass through [sanitizeAiSuggestedNodes] first.
     */
    fun buildPlan(
        analysis: AnalysisResult,
        targetProfile: V10ProcessingPreset,
        mode: V10Mode,
        extraAiNodes: List<V10ChainNode>? = null
    ): V10TreatmentPlan {
        val intel = AudioIntelligenceEngine.analyze(analysis)
        val anomalyCodes = intel.anomalies.map { it.code }.toSet()
        val decisions = mutableListOf<V10TreatmentDecision>()
        var rejectedUnsafe = 0

        // Check if file is already clean, balanced, dynamic, phase-safe, and within target window
        val lufsDelta = targetProfile.targetLufs - analysis.lufsIntegrated
        val alreadyOnTarget = analysis.lufsIntegrated > -60.0 &&
            abs(lufsDelta) <= 1.2 &&
            analysis.truePeakDbtp <= targetProfile.targetTruePeakDbtp + 0.1 &&
            intel.anomalies.none { it.severity != AnomalySeverity.INFO }

        if (extraAiNodes != null) {
            extraAiNodes.forEach { raw ->
                val safe = V10ProcessingCatalog.validateAndClampNode(raw)
                if (safe == null) {
                    rejectedUnsafe++
                } else {
                    decisions.add(
                        V10TreatmentDecision(
                            issueCode = "AI_PROPOSED_${safe.effectId.uppercase()}",
                            evidence = "AI recommendation validated & clamped against DSP spec bounds",
                            node = safe,
                            reason = "Proposed by AI assistant using numeric telemetry only.",
                            expectedResult = "Targeted refinement aligned with ${targetProfile.name}.",
                            risks = "Over-processing if pushed beyond conservative bounds; review A/B.",
                            confidencePercent = intel.confidencePercent.coerceAtMost(85)
                        )
                    )
                }
            }
        } else if (!alreadyOnTarget) {
            // Deterministic evidence-driven adaptive chain
            if ("DC_OFFSET" in anomalyCodes) {
                V10ProcessingCatalog.createDefaultNode("silence_management")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "DC_OFFSET",
                            "DC offset ${"%.4f".format(analysis.dcOffsetLinear)}",
                            n.copy(params = mapOf("hpfHz" to 22.0)),
                            "Remove DC bias and sub-sonic rumble before dynamics.",
                            "Centered waveform and recovered headroom.",
                            "Minimal sub-22 Hz attenuation.",
                            94
                        )
                    )
                }
            }
            if ("CLIPPING_OR_TP_OVERSHOOT" in anomalyCodes || analysis.clippingSamples > 0) {
                V10ProcessingCatalog.createDefaultNode("clipping_correction")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "CLIPPING_DETECTED",
                            "Clipped samples=${analysis.clippingSamples}, TP=${"%.2f".format(analysis.truePeakDbtp)} dBTP",
                            n.copy(params = mapOf("strength" to 0.7)),
                            "Repair flat-topped peaks prior to tonal & loudness stages.",
                            "Lower harmonic harshness on peaks.",
                            "Cannot reconstruct completely destroyed sustained clips.",
                            80
                        )
                    )
                }
            }
            if ("ELEVATED_NOISE_FLOOR" in anomalyCodes) {
                V10ProcessingCatalog.createDefaultNode("denoise")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "ELEVATED_NOISE_FLOOR",
                            "Estimated noise floor ${"%.1f".format(intel.estimations.noiseFloorEstimateDbfs)} dBFS",
                            n.copy(params = mapOf("thresholdDb" to -46.0)),
                            "Apply gentle downward noise gating during quiet passages.",
                            "Cleaner silent tails without audible pumping.",
                            "Too aggressive a threshold can chop soft reverb tails.",
                            76
                        )
                    )
                }
            }
            if ("EXCESS_BASS" in anomalyCodes) {
                V10ProcessingCatalog.createDefaultNode("mud_reduction")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "EXCESS_BASS",
                            "Low-band tilt exceeds balanced target",
                            n.copy(params = mapOf("freqHz" to 240.0, "cutDb" to 2.5, "q" to 1.4)),
                            "Declutter low-mid energy so mids/vocals breathe.",
                            "Tighter, cleaner low end.",
                            "Excessive cut can sound thin on small speakers.",
                            82
                        )
                    )
                }
            }
            if ("HARSH_HIGHS" in anomalyCodes) {
                V10ProcessingCatalog.createDefaultNode("harshness_reduction")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "HARSH_HIGHS",
                            "Upper-mid energy elevated",
                            n.copy(params = mapOf("freqHz" to 3800.0, "cutDb" to 2.2, "q" to 2.0)),
                            "Reduce listener fatigue without dulling top-end air.",
                            "Smoother vocal & cymbal presence.",
                            "Over-cutting reduces transient bite.",
                            80
                        )
                    )
                }
            }
            if ("PHASE_PROBLEM" in anomalyCodes) {
                V10ProcessingCatalog.createDefaultNode("mono_compatibility")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "PHASE_PROBLEM",
                            "Stereo correlation ${"%.2f".format(analysis.stereoCorrelation)}",
                            n.copy(params = mapOf("crossoverHz" to 130.0)),
                            "Anchor low frequencies to mono to prevent cancellation.",
                            "Stronger center image & mono translation.",
                            "Sub-130 Hz stereo width intentionally narrowed.",
                            88
                        )
                    )
                }
            }
            // Only apply compression if NOT already over-compressed!
            if ("OVER_COMPRESSED" !in anomalyCodes && analysis.crestFactorDb > 12.0 && analysis.lufsIntegrated > -55.0) {
                V10ProcessingCatalog.createDefaultNode("compressor")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "DYNAMIC_GLUE",
                            "Crest factor ${"%.1f".format(analysis.crestFactorDb)} dB (ample headroom)",
                            n.copy(params = mapOf("thresholdDb" to -16.0, "ratio" to 2.0, "attackMs" to 20.0, "releaseMs" to 160.0, "kneeDb" to 6.0, "makeupDb" to 0.5)),
                            "Gentle glue compression before final loudness stage.",
                            "More cohesive dynamics without crushing transients.",
                            "Monitor punch via before/after loudness-matched A/B.",
                            84
                        )
                    )
                }
            }
            // Final loudness + TP safety when signal is not pure silence
            if (analysis.lufsIntegrated > -60.0 && (abs(lufsDelta) > 1.2 || analysis.truePeakDbtp > targetProfile.targetTruePeakDbtp)) {
                V10ProcessingCatalog.createDefaultNode("loudness_optimization")?.let { n ->
                    decisions.add(
                        V10TreatmentDecision(
                            "LOUDNESS_TARGET",
                            "Measured ${"%.1f".format(analysis.lufsIntegrated)} LUFS vs target ${"%.1f".format(targetProfile.targetLufs)} LUFS",
                            n.copy(params = mapOf("targetLufs" to targetProfile.targetLufs, "truePeakDbtp" to targetProfile.targetTruePeakDbtp)),
                            "Calibrate integrated loudness & protect True Peak ceiling.",
                            "Consistent delivery level aligned with ${targetProfile.name}.",
                            "Extreme upward gain raises noise floor; capped automatically.",
                            90
                        )
                    )
                }
            }
        }

        val noTreatment = decisions.isEmpty() && extraAiNodes == null
        val noReason = if (noTreatment) {
            if (analysis.lufsIntegrated <= -60.0) {
                "File appears silent (${"%.1f".format(analysis.lufsIntegrated)} LUFS). Processing skipped to avoid boosting noise."
            } else {
                "Signal already meets ${targetProfile.name} targets (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP, no detected anomalies)."
            }
        } else ""

        return V10TreatmentPlan(
            mode = mode,
            targetProfile = targetProfile,
            noTreatmentNeeded = noTreatment,
            noTreatmentReason = noReason,
            decisions = decisions,
            rejectedUnsafeCount = rejectedUnsafe,
            requiredQcTests = listOf(
                "File Integrity & SHA-256",
                "BS.1770-4 Integrated LUFS vs target",
                "4x Oversampled True Peak <= ceiling",
                "Digital Clipping Count",
                "Stereo Correlation & Phase",
                "Before/After Loudness-Matched Delta"
            ),
            limitations = listOf(
                "Decisions are derived from numeric DSP measurements — no subjective audio listening claimed.",
                "Heavy offline engines run sequentially in 4096-frame blocks for 4 GB RAM safety."
            ),
            intelligenceReport = intel
        )
    }

    /** Sanitizes arbitrary AI-proposed nodes strictly against [V10ProcessingCatalog]. */
    fun sanitizeAiSuggestedNodes(rawNodes: List<V10ChainNode>): Pair<List<V10ChainNode>, Int> {
        val valid = mutableListOf<V10ChainNode>()
        var rejected = 0
        rawNodes.forEach { n ->
            val safe = V10ProcessingCatalog.validateAndClampNode(n)
            if (safe != null) valid.add(safe) else rejected++
        }
        return valid to rejected
    }

    /**
     * Executes an approved chain non-destructively, re-analyzes output, and runs independent V8 QC.
     */
    fun executePlan(
        inputWav: File,
        outputDir: File,
        plan: V10TreatmentPlan,
        tempDir: File,
        overrideNodes: List<V10ChainNode>? = null,
        maxSecondsPreview: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): V10ExecutionResult {
        val before = AudioAnalyzer.analyzeWav(inputWav)
        val activeNodes = (overrideNodes ?: plan.decisions.filter { it.acceptedByUser }.map { it.node })
            .mapNotNull { V10ProcessingCatalog.validateAndClampNode(it) }

        if (activeNodes.isEmpty()) {
            return V10ExecutionResult(
                plan = plan,
                sourceFile = inputWav,
                outputFile = null,
                renderSummary = null,
                beforeAnalysis = before,
                afterAnalysis = null,
                qcVerdict = null,
                explanationLines = listOf(
                    plan.noTreatmentReason.ifBlank { "No processing nodes selected; original file preserved untouched." }
                )
            )
        }

        outputDir.mkdirs()
        val outFile = File(outputDir, "${inputWav.nameWithoutExtension}_v10_${System.currentTimeMillis()}.wav")
        val render = V10ModularDspChain.renderChainWav(
            inputWav = inputWav,
            outputWav = outFile,
            nodes = activeNodes,
            tempDir = tempDir,
            maxSecondsPreview = maxSecondsPreview,
            isCancelled = isCancelled
        )
        val after = AudioAnalyzer.analyzeWav(outFile)
        val qc = QualityControlEngine.inspect(
            QualityControlRequest(
                exportedFile = outFile,
                beforeAnalysis = before,
                afterAnalysis = after,
                expectedFormat = "WAV",
                expectedSampleRate = before.sampleRate,
                targetLufs = plan.targetProfile.targetLufs,
                lufsToleranceLu = 2.5,
                maxTruePeakDbtp = plan.targetProfile.targetTruePeakDbtp + 0.3
            )
        )
        val explanations = buildList {
            add("Mode: ${plan.mode.label} · Profile: ${plan.targetProfile.name} (${render.previewModeUsed})")
            add("Source preserved intact (${inputWav.name}); derived copy written to ${outFile.name}.")
            add("Applied nodes (${render.appliedNodeIds.size}): ${render.appliedNodeIds.joinToString(", ")}")
            if (render.skippedNodeIds.isNotEmpty()) {
                add("Skipped unsupported/planned nodes: ${render.skippedNodeIds.joinToString(", ")}")
            }
            add("LUFS: ${"%.2f".format(before.lufsIntegrated)} -> ${"%.2f".format(after.lufsIntegrated)} (Target ${"%.1f".format(plan.targetProfile.targetLufs)})")
            add("True Peak: ${"%.2f".format(before.truePeakDbtp)} -> ${"%.2f".format(after.truePeakDbtp)} dBTP")
            add("QC Verdict: ${qc.overallStatus.label} — ${qc.summary}")
            add("Note: Higher loudness is NOT equated with higher audio quality.")
        }
        return V10ExecutionResult(
            plan = plan,
            sourceFile = inputWav,
            outputFile = outFile,
            renderSummary = render,
            beforeAnalysis = before,
            afterAnalysis = after,
            qcVerdict = qc,
            explanationLines = explanations
        )
    }
}
