package com.example.core.ai

import android.content.Context
import com.example.core.audio.MediaDecoder
import com.example.core.dsp.AudioAnalyzer
import com.example.core.mastering.EffectParamSpec
import com.example.core.mastering.EngineSupportStatus
import com.example.core.mastering.V10AiMasteringEngine
import com.example.core.mastering.V10ChainNode
import com.example.core.mastering.V10Mode
import com.example.core.mastering.V10ModularDspChain
import com.example.core.mastering.V10ProcessingCatalog
import com.example.core.models.AnalysisResult
import com.example.core.models.CompareResult
import com.example.core.qa.AudioQualityVerifier
import com.example.core.qa.QualityCheckReport
import com.example.core.security.PathSecurity
import java.io.File
import java.util.Locale
import java.util.UUID

enum class AiRecommendationStatus {
    PENDING,
    APPLIED,
    IGNORED,
    UNSUPPORTED,
    FAILED
}

enum class AiParseStatus {
    STRUCTURED_JSON_OK,
    PARTIAL_WITH_UNSUPPORTED,
    INVALID_FALLBACK_TEXT,
    EMPTY_OR_MALFORMED
}

data class V10AiRecommendedAction(
    val id: String,
    val issueIdentified: String,
    val explanation: String,
    val recommendedCorrection: String,
    val requestedOperation: String,
    val engineId: String?,
    val engineDisplayName: String,
    val params: Map<String, Double>,
    val paramSpecs: List<EffectParamSpec>,
    val expectedResult: String,
    val confidencePercent: Int,
    val executable: Boolean,
    val unsupportedReason: String? = null,
    val selected: Boolean = executable,
    val status: AiRecommendationStatus = if (executable) AiRecommendationStatus.PENDING else AiRecommendationStatus.UNSUPPORTED,
    val wasClamped: Boolean = false,
    val clampingNotes: List<String> = emptyList()
) {
    fun toValidatedChainNode(): V10ChainNode? {
        if (!executable || engineId.isNullOrBlank()) return null
        return V10ProcessingCatalog.validateAndClampNode(
            V10ChainNode(
                nodeId = "ai_rec_${id}",
                effectId = engineId,
                enabled = true,
                bypassed = false,
                params = params
            )
        )
    }

    fun formatParamsSummary(): String {
        if (params.isEmpty()) return "Aucun paramètre réglable"
        return paramSpecs.joinToString(" · ") { spec ->
            val v = params[spec.key] ?: spec.defaultValue
            val unitSuffix = if (spec.unit.isNotBlank()) " ${spec.unit}" else ""
            "${spec.label}: ${String.format(Locale.US, "%.2f", v)}$unitSuffix [${spec.min}..${spec.max}]"
        }
    }
}

data class AiStructuredAnalysis(
    val providerId: String,
    val providerName: String,
    val modelUsed: String,
    val summaryText: String,
    val recommendations: List<V10AiRecommendedAction>,
    val parseStatus: AiParseStatus,
    val warnings: List<String> = emptyList(),
    val rawResponseExcerpt: String = ""
) {
    val executableCount: Int get() = recommendations.count { it.executable }
    val unsupportedCount: Int get() = recommendations.count { !it.executable }
    val selectedExecutableCount: Int
        get() = recommendations.count { it.executable && it.selected && it.status != AiRecommendationStatus.IGNORED }
    val appliedCount: Int get() = recommendations.count { it.status == AiRecommendationStatus.APPLIED }
    val ignoredCount: Int get() = recommendations.count { it.status == AiRecommendationStatus.IGNORED }
}

data class AiAudioExecutionResult(
    val sessionId: String,
    val sourceFile: File,
    val sourceSha256Before: String,
    val outputFile: File?,
    val beforeMetrics: AnalysisResult,
    val afterMetrics: AnalysisResult?,
    val comparison: CompareResult?,
    val qaReport: QualityCheckReport?,
    val appliedActionIds: List<String>,
    val skippedUnsupportedIds: List<String>,
    val succeeded: Boolean,
    val errorMessage: String? = null,
    val finalReportText: String
)

object AiAudioActionBridge {
    private val ALLOWLISTED_CATALOG_IDS: List<String> by lazy {
        V10ProcessingCatalog.allEffects
            .filter { it.status == EngineSupportStatus.IMPLEMENTED || it.status == EngineSupportStatus.PARTIAL }
            .map { it.id }
    }

    fun buildDeterministicFallbackAnalysis(
        analysis: AnalysisResult,
        targetReleaseFormat: String = "Streaming (-14 LUFS)",
        providerLabel: String = "Autopilot DSP Local"
    ): AiStructuredAnalysis {
        val builtIn = V10ProcessingCatalog.builtInPresets()
        val preset = builtIn.firstOrNull() ?: builtIn.first()
        val plan = V10AiMasteringEngine.buildPlan(analysis, preset, V10Mode.ASSISTED)
        val actions = plan.decisions.mapIndexed { idx, d ->
            val spec = V10ProcessingCatalog.specById(d.node.effectId)
            V10AiRecommendedAction(
                id = "det_${idx + 1}",
                issueIdentified = d.issueCode.replace('_', ' '),
                explanation = "${d.evidence} — ${d.reason}",
                recommendedCorrection = spec?.name ?: d.node.effectId,
                requestedOperation = d.node.effectId,
                engineId = d.node.effectId,
                engineDisplayName = spec?.name ?: d.node.effectId,
                params = d.node.params,
                paramSpecs = spec?.params ?: emptyList(),
                expectedResult = d.expectedResult,
                confidencePercent = d.confidencePercent,
                executable = spec != null && spec.id in ALLOWLISTED_CATALOG_IDS,
                unsupportedReason = if (spec == null) "Moteur absent" else null
            )
        }
        return AiStructuredAnalysis(
            providerId = "local_dsp_autopilot",
            providerName = providerLabel,
            modelUsed = "V10AiMasteringEngine",
            summaryText = "Analyse locale DSP : ${actions.size} action(s) préparée(s) pour $targetReleaseFormat.",
            recommendations = actions,
            parseStatus = AiParseStatus.STRUCTURED_JSON_OK
        )
    }

    fun renderPreviewRecommendation(
        sourceFile: File,
        action: V10AiRecommendedAction,
        tempDir: File,
        startMs: Long = 0L,
        durationMs: Long = 8000L
    ): File {
        val node = action.toValidatedChainNode()
            ?: throw IllegalStateException("Recommandation non exécutable")
        tempDir.mkdirs()
        val wavSource = MediaDecoder.ensureWavInput(sourceFile, tempDir)
        val previewOut = File(tempDir, "preview_${System.currentTimeMillis()}.wav")
        V10ModularDspChain.renderRepresentativePreviewWav(wavSource, previewOut, listOf(node), tempDir, startMs, durationMs)
        return previewOut
    }

    fun executeRecommendations(
        context: Context,
        sourceFile: File,
        actions: List<V10AiRecommendedAction>,
        outputDir: File = File(context.filesDir, "UAO-DATA/OUTPUT"),
        tempDir: File = File(context.cacheDir, "uao_ai_tmp"),
        beforeMetricsOverride: AnalysisResult? = null
    ): AiAudioExecutionResult {
        outputDir.mkdirs()
        tempDir.mkdirs()
        val sessionId = UUID.randomUUID().toString().take(8)
        val shaBefore = PathSecurity.sha256(sourceFile)
        val wavSource = MediaDecoder.ensureWavInput(sourceFile, tempDir)
        val beforeMetrics = beforeMetricsOverride ?: AudioAnalyzer.analyzeWav(wavSource, sourceFile)

        val executablePairs = actions.filter { it.executable && it.selected }.mapNotNull { act -> act.toValidatedChainNode()?.let { act to it } }
        val outFileName = "${sourceFile.nameWithoutExtension}_master_$sessionId.wav"
        val outputFile = File(outputDir, outFileName)
        val nodes = executablePairs.map { it.second }

        val renderSummary = V10ModularDspChain.renderChainWav(wavSource, outputFile, nodes, tempDir)
        val finalMetrics = AudioAnalyzer.analyzeWav(outputFile, outputFile)
        val qa = AudioQualityVerifier.verifyWavOutput(sourceFile, shaBefore, outputFile, beforeMetrics.channels, beforeMetrics.durationMs)

        return AiAudioExecutionResult(
            sessionId = sessionId,
            sourceFile = sourceFile,
            sourceSha256Before = shaBefore,
            outputFile = outputFile,
            beforeMetrics = beforeMetrics,
            afterMetrics = finalMetrics,
            comparison = null,
            qaReport = qa,
            appliedActionIds = executablePairs.map { it.first.id },
            skippedUnsupportedIds = actions.filter { !it.executable }.map { it.id },
            succeeded = qa.passed,
            finalReportText = "Traitement UAO exécuté avec succès."
        )
    }
}
