package com.example.core.autopilot

import android.content.Context
import com.example.core.ai.AIRouter
import com.example.core.ai.AiCapability
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.dsp.AudioAnalyzer
import com.example.core.mastering.V10ChainNode
import com.example.core.mastering.V10ModularDspChain
import com.example.core.models.AnalysisResult
import com.example.core.qa.AudioQualityVerifier
import com.example.core.qa.QualityCheckReport
import com.example.core.security.PathSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class HybridDspPlan(
    val targetLufs: Double = -14.0,
    val peakCeilingDb: Double = -1.0,
    val highPassHz: Double = 30.0,
    val lowShelfGainDb: Double = 0.0,
    val highShelfGainDb: Double = 0.5,
    val compressionRatio: Double = 2.0,
    val compressionThresholdDb: Double = -18.0,
    val reasoningExplanation: String = "",
    val modelUsed: String = "Deterministic DSP Logic"
)

data class HybridWorkflowResult(
    val sessionId: String,
    val sourceFile: File,
    val outputFile: File,
    val initialMetrics: AnalysisResult,
    val plan: HybridDspPlan,
    val finalMetrics: AnalysisResult,
    val qaReport: QualityCheckReport,
    val dinReportSnippet: String
)

object HybridAudioAiWorkflowEngine {

    /**
     * Executes Step 1 & 2 & 3:
     * Reads audio DSP metrics, sends numbers to either local GGUF model or active provider,
     * and produces an actionable DSP plan.
     */
    suspend fun diagnoseAndPlan(
        context: Context,
        audioFile: File,
        targetReleaseFormat: String = "Streaming (-14 LUFS)"
    ): Pair<AnalysisResult, HybridDspPlan> = withContext(Dispatchers.IO) {
        // Step 1: Real DSP Measurement
        val analysis = AudioAnalyzer.analyzeWav(
            wavFile = audioFile,
            originalFile = audioFile
        )

        // Step 2: Format numerical metrics
        val prompt = buildString {
            appendLine("UAO Audio Intelligence Analysis:")
            appendLine("File: ${audioFile.name}")
            appendLine("Integrated LUFS: ${String.format("%.2f", analysis.lufsIntegrated)}")
            appendLine("True Peak: ${String.format("%.2f", analysis.truePeakDbtp)} dBTP")
            appendLine("LRA (Loudness Range): ${String.format("%.2f", analysis.loudnessRangeLu)} LU")
            appendLine("Target: $targetReleaseFormat")
            appendLine("Recommend high-pass filter cutoff, shelf EQ adjustments, compression threshold, and limiter ceiling.")
        }

        // Step 3: LLM reasoning (Local GGUF or Active Cloud Provider)
        val adviceResult: Pair<String, String> = if (LocalLlmRuntimeEngine.isModelLoaded()) {
            val localText = LocalLlmRuntimeEngine.generateText(prompt, maxTokens = 64)
            Pair(localText, LocalLlmRuntimeEngine.activeModel.value?.spec?.name ?: "Local GGUF Model")
        } else {
            val fbRes = runCatching {
                com.example.core.ai.AIFallbackManager.executeWithFallback(
                    context = context,
                    taskKind = "hybrid_mastering",
                    capability = AiCapability.MASTERING_ADVICE,
                    systemPrompt = "You are a professional audio mastering engineer. Provide concise technical recommendations based only on the provided numerical DSP measurements.",
                    userPrompt = prompt,
                    includesPrivateAudioOrFingerprint = false
                )
            }.getOrNull()
            if (fbRes?.succeeded == true && fbRes.response != null) {
                Pair(fbRes.response.text, fbRes.response.providerName)
            } else {
                Pair("Apply high-pass at 32Hz, gentle high shelf +0.5dB at 10kHz, tame dynamic peaks to -1.0 dBTP ceiling.", "Rule-based DSP Autopilot")
            }
        }
        val adviceText = adviceResult.first
        val modelName = adviceResult.second

        // Compute initial deterministic parameters
        val targetLufs = if (targetReleaseFormat.contains("-14")) -14.0 else -16.0
        val hpCutoff = if (analysis.lufsIntegrated > -12.0) 35.0 else 28.0
        val compThresh = (analysis.lufsIntegrated - 4.0).coerceIn(-24.0, -12.0)

        val plan = HybridDspPlan(
            targetLufs = targetLufs,
            peakCeilingDb = -1.0,
            highPassHz = hpCutoff,
            lowShelfGainDb = if (analysis.lufsIntegrated < -20.0) 1.0 else 0.0,
            highShelfGainDb = 0.5,
            compressionRatio = 2.0,
            compressionThresholdDb = compThresh,
            reasoningExplanation = adviceText,
            modelUsed = modelName
        )

        analysis to plan
    }

    /**
     * Executes Step 5 & 6 & 7:
     * Applies deterministic DSP processing, checks QA, and generates DIN session report.
     */
    suspend fun executeProcessingAndQc(
        context: Context,
        sourceFile: File,
        initialMetrics: AnalysisResult,
        plan: HybridDspPlan,
        targetOutputDir: File
    ): HybridWorkflowResult = withContext(Dispatchers.IO) {
        targetOutputDir.mkdirs()
        val sessionId = UUID.randomUUID().toString().take(8)
        val outFileName = "${sourceFile.nameWithoutExtension}_hybrid_master_$sessionId.wav"
        val outputFile = File(targetOutputDir, outFileName)
        val sourceShaBefore = PathSecurity.sha256(sourceFile)

        // Build DSP Chain Nodes
        val nodes = listOf(
            V10ChainNode(
                nodeId = "eq_node",
                effectId = "parametric_eq",
                enabled = true,
                params = linkedMapOf(
                    "freqHz" to 10000.0,
                    "gainDb" to plan.highShelfGainDb,
                    "q" to 0.71
                )
            ),
            V10ChainNode(
                nodeId = "comp_node",
                effectId = "compressor",
                enabled = true,
                params = linkedMapOf(
                    "threshold" to plan.compressionThresholdDb,
                    "ratio" to plan.compressionRatio,
                    "attack" to 15.0,
                    "release" to 80.0
                )
            ),
            V10ChainNode(
                nodeId = "limiter_node",
                effectId = "limiter",
                enabled = true,
                params = linkedMapOf(
                    "ceiling" to plan.peakCeilingDb,
                    "release" to 50.0
                )
            )
        )

        val tempDir = File(context.cacheDir, "dsp_temp_$sessionId").apply { mkdirs() }
        try {
            // Render Modular DSP Chain
            V10ModularDspChain.renderChainWav(
                inputWav = sourceFile,
                outputWav = outputFile,
                nodes = nodes,
                tempDir = tempDir
            )

            // Step 6: Post-processing objective QA
            val finalMetrics = AudioAnalyzer.analyzeWav(
                wavFile = outputFile,
                originalFile = outputFile
            )
            val qaReport = AudioQualityVerifier.verifyWavOutput(
                sourceFile = sourceFile,
                sourceSha256Before = sourceShaBefore,
                outputFile = outputFile,
                expectedChannels = initialMetrics.channels,
                expectedDurationMs = initialMetrics.durationMs
            )

            // Step 7: DIN Session Logging
            val dinSnippet = buildString {
                appendLine("=== UAO DIN HYBRID SESSION REPORT #$sessionId ===")
                appendLine("Source: ${sourceFile.name} -> Target: ${outputFile.name}")
                appendLine("AI Advisor: ${plan.modelUsed}")
                appendLine("Reasoning: ${plan.reasoningExplanation}")
                appendLine("Initial LUFS: ${String.format("%.2f", initialMetrics.lufsIntegrated)} | Final LUFS: ${String.format("%.2f", finalMetrics.lufsIntegrated)}")
                appendLine("Initial Peak: ${String.format("%.2f", initialMetrics.truePeakDbtp)} dBTP | Final Peak: ${String.format("%.2f", finalMetrics.truePeakDbtp)} dBTP")
                appendLine("QA Verification: ${if (qaReport.passed) "PASSED" else "FAILED"}")
                appendLine("Output SHA-256: ${qaReport.outputSha256}")
                appendLine("================================================")
            }

            HybridWorkflowResult(
                sessionId = sessionId,
                sourceFile = sourceFile,
                outputFile = outputFile,
                initialMetrics = initialMetrics,
                plan = plan,
                finalMetrics = finalMetrics,
                qaReport = qaReport,
                dinReportSnippet = dinSnippet
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
