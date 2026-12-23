package com.example.core.intelligence

import com.example.core.audio.MediaDecoder
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.models.AnalysisResult
import com.example.core.security.PathSecurity
import java.io.File
import kotlin.math.abs

enum class QcCheckStatus(val label: String) {
    PASS("PASS"),
    WARNING("WARNING"),
    FAIL("FAIL"),
    UNAVAILABLE("UNAVAILABLE")
}

data class QcCheckItem(
    val id: String,
    val title: String,
    val status: QcCheckStatus,
    val detail: String
)

data class QualityControlVerdict(
    val passed: Boolean,
    val overallStatus: QcCheckStatus,
    val checks: List<QcCheckItem>,
    val outputSha256: String,
    val comparisonDelta: ComparisonDelta?,
    val summary: String,
    val checkedAtMs: Long = System.currentTimeMillis()
)

data class QualityControlRequest(
    val exportedFile: File,
    val beforeAnalysis: AnalysisResult?,
    val afterAnalysis: AnalysisResult?,
    val expectedFormat: String? = null,
    val expectedSampleRate: Int? = null,
    val expectedBitDepth: Int? = null,
    val expectedChannels: Int? = null,
    val targetLufs: Double? = null,
    val lufsToleranceLu: Double = 2.0,
    val maxTruePeakDbtp: Double = -0.2,
    val requireMetadataFields: Boolean = false,
    val expectedTitle: String? = null,
    val expectedArtist: String? = null,
    val fingerprintValid: Boolean? = null,
    val watermarkRequested: Boolean = false,
    val watermarkVerified: Boolean? = null
)

/**
 * V8 Independent Quality Control Engine.
 * Strictly decoupled from DSP processing — verifies every artifact objectively and
 * marks unexecuted checks as UNAVAILABLE (never fakes PASS).
 */
object QualityControlEngine {

    fun inspect(req: QualityControlRequest): QualityControlVerdict {
        val checks = mutableListOf<QcCheckItem>()
        val file = req.exportedFile

        // 1. File integrity & SHA-256
        val fileExists = file.exists() && file.isFile && file.length() > 44L
        val sha = if (fileExists) PathSecurity.sha256(file) else ""
        checks.add(
            QcCheckItem(
                id = "file_integrity",
                title = "Exported File Integrity",
                status = if (fileExists && sha.isNotBlank()) QcCheckStatus.PASS else QcCheckStatus.FAIL,
                detail = if (fileExists) "${file.name} (${file.length()} bytes, SHA-256=${sha.take(12)}…)" else "File missing or empty"
            )
        )

        // 2. Container / Format / Sample Rate / Bit Depth / Channels
        val container = if (fileExists) MediaDecoder.probeOrNull(file) else null
        if (container == null) {
            checks.add(
                QcCheckItem("container_specs", "Format / SR / Bit Depth / Channels", QcCheckStatus.FAIL, "Unable to parse exported container header")
            )
        } else {
            val mismatches = mutableListOf<String>()
            req.expectedFormat?.let { if (!container.format.contains(it, ignoreCase = true)) mismatches.add("format=${container.format}!=expected($it)") }
            req.expectedSampleRate?.let { if (container.sampleRate > 0 && container.sampleRate != it) mismatches.add("sr=${container.sampleRate}!=$it") }
            req.expectedBitDepth?.let { if (container.hasKnownBitDepth && container.bitDepth != it) mismatches.add("bits=${container.bitDepth}!=$it") }
            req.expectedChannels?.let { if (container.channels > 0 && container.channels != it) mismatches.add("ch=${container.channels}!=$it") }
            checks.add(
                QcCheckItem(
                    id = "container_specs",
                    title = "Format / SR / Bit Depth / Channels",
                    status = if (mismatches.isEmpty()) QcCheckStatus.PASS else QcCheckStatus.FAIL,
                    detail = if (mismatches.isEmpty()) {
                        "${container.format} · ${container.sampleRate} Hz · ${container.displayBitDepth()} · ${container.displayChannels()}"
                    } else mismatches.joinToString("; ")
                )
            )
        }

        // 3. Clipping & True Peak check
        val after = req.afterAnalysis
        if (after == null) {
            checks.add(QcCheckItem("clipping_tp", "Clipping & True Peak", QcCheckStatus.UNAVAILABLE, "Post-process analysis unavailable"))
        } else {
            val clipOk = after.clippingSamples == 0L
            val tpOk = after.truePeakDbtp <= req.maxTruePeakDbtp
            checks.add(
                QcCheckItem(
                    id = "clipping_tp",
                    title = "Clipping & True Peak",
                    status = when {
                        clipOk && tpOk -> QcCheckStatus.PASS
                        after.clippingSamples > 50 || after.truePeakDbtp > 0.2 -> QcCheckStatus.FAIL
                        else -> QcCheckStatus.WARNING
                    },
                    detail = "Clipping=${after.clippingSamples} samples, True Peak=${"%.2f".format(after.truePeakDbtp)} dBTP (ceiling=${"%.2f".format(req.maxTruePeakDbtp)})"
                )
            )
        }

        // 4. Loudness target adherence
        if (req.targetLufs == null) {
            checks.add(QcCheckItem("loudness_target", "Loudness Target Adherence", QcCheckStatus.UNAVAILABLE, "No loudness target specified"))
        } else if (after == null) {
            checks.add(QcCheckItem("loudness_target", "Loudness Target Adherence", QcCheckStatus.UNAVAILABLE, "Post-process analysis unavailable"))
        } else {
            val err = abs(after.lufsIntegrated - req.targetLufs)
            checks.add(
                QcCheckItem(
                    id = "loudness_target",
                    title = "Loudness Target Adherence",
                    status = when {
                        err <= req.lufsToleranceLu -> QcCheckStatus.PASS
                        err <= req.lufsToleranceLu * 2.0 -> QcCheckStatus.WARNING
                        else -> QcCheckStatus.FAIL
                    },
                    detail = "Measured=${"%.1f".format(after.lufsIntegrated)} LUFS vs target=${"%.1f".format(req.targetLufs)} LUFS (Δ=${"%.1f".format(err)} LU)"
                )
            )
        }

        // 5. Metadata verification
        if (!fileExists) {
            checks.add(QcCheckItem("metadata", "Expected Metadata", QcCheckStatus.FAIL, "File missing"))
        } else {
            val inv = try { AudioMetadataEngine.inspectFile(file) } catch (_: Exception) { null }
            if (inv == null) {
                checks.add(QcCheckItem("metadata", "Expected Metadata", QcCheckStatus.UNAVAILABLE, "Metadata parser unavailable for file"))
            } else {
                val missing = mutableListOf<String>()
                if (!req.expectedTitle.isNullOrBlank() && inv.normalized.title.isBlank()) missing.add("title")
                if (!req.expectedArtist.isNullOrBlank() && inv.normalized.artist.isBlank()) missing.add("artist")
                if (req.requireMetadataFields && inv.normalized.title.isBlank()) missing.add("title")
                checks.add(
                    QcCheckItem(
                        id = "metadata",
                        title = "Expected Metadata",
                        status = when {
                            missing.isEmpty() -> QcCheckStatus.PASS
                            req.requireMetadataFields -> QcCheckStatus.WARNING
                            else -> QcCheckStatus.WARNING
                        },
                        detail = if (missing.isEmpty()) "Metadata OK (title='${inv.normalized.title}', artist='${inv.normalized.artist}')"
                        else "Missing metadata field(s): ${missing.joinToString(", ")}"
                    )
                )
            }
        }

        // 6. Fingerprint validity
        checks.add(
            when (req.fingerprintValid) {
                null -> QcCheckItem("fingerprint", "Fingerprint Identity Verification", QcCheckStatus.UNAVAILABLE, "Not executed in this pass")
                true -> QcCheckItem("fingerprint", "Fingerprint Identity Verification", QcCheckStatus.PASS, "Post-processing acoustic identity confirmed")
                false -> QcCheckItem("fingerprint", "Fingerprint Identity Verification", QcCheckStatus.WARNING, "Acoustic fingerprint drift detected")
            }
        )

        // 7. Watermark check (when requested)
        checks.add(
            when {
                !req.watermarkRequested -> QcCheckItem("watermark", "Watermark Verification", QcCheckStatus.UNAVAILABLE, "Watermark not requested")
                req.watermarkVerified == true -> QcCheckItem("watermark", "Watermark Verification", QcCheckStatus.PASS, "Embedded watermark detected & verified")
                req.watermarkVerified == false -> QcCheckItem("watermark", "Watermark Verification", QcCheckStatus.FAIL, "Requested watermark failed post-embed detection")
                else -> QcCheckItem("watermark", "Watermark Verification", QcCheckStatus.UNAVAILABLE, "Watermark check not executed")
            }
        )

        // 8. Before / After comparison & degradation guard
        val delta = if (req.beforeAnalysis != null && after != null) {
            AdvancedAudioComparisonEngine.comparePair(req.beforeAnalysis, after, ComparisonMode.ORIGINAL_VS_PROCESSED)
        } else null
        checks.add(
            if (delta == null) {
                QcCheckItem("degradation_guard", "Before/After Degradation Check", QcCheckStatus.UNAVAILABLE, "Before/after pair unavailable")
            } else if (delta.degradationsDetected.isEmpty()) {
                QcCheckItem("degradation_guard", "Before/After Degradation Check", QcCheckStatus.PASS, "No regressions introduced")
            } else {
                QcCheckItem("degradation_guard", "Before/After Degradation Check", QcCheckStatus.WARNING, delta.degradationsDetected.joinToString("; "))
            }
        )

        val hasFail = checks.any { it.status == QcCheckStatus.FAIL }
        val hasWarn = checks.any { it.status == QcCheckStatus.WARNING }
        val overall = when {
            hasFail -> QcCheckStatus.FAIL
            hasWarn -> QcCheckStatus.WARNING
            else -> QcCheckStatus.PASS
        }
        val passCount = checks.count { it.status == QcCheckStatus.PASS }
        val summary = "QC ${overall.label}: $passCount/${checks.size} PASS, ${checks.count { it.status == QcCheckStatus.WARNING }} WARN, ${checks.count { it.status == QcCheckStatus.FAIL }} FAIL, ${checks.count { it.status == QcCheckStatus.UNAVAILABLE }} UNAVAILABLE."

        return QualityControlVerdict(
            passed = !hasFail,
            overallStatus = overall,
            checks = checks,
            outputSha256 = sha,
            comparisonDelta = delta,
            summary = summary
        )
    }
}
