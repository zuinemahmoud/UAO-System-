package com.example.core.qa

import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.security.PathSecurity
import org.json.JSONObject
import java.io.File

/**
 * Post-processing Quality Control module (Master Spec section 21 & V4.4 Rule D).
 * Verifies output existence, non-empty size, container readability, duration,
 * channels, and confirms the original source file remains byte-identical (SHA-256).
 */
data class QualityCheckReport(
    val passed: Boolean,
    val outputExists: Boolean,
    val outputSizeBytes: Long,
    val outputReadable: Boolean,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val outputSha256: String,
    val sourceIntegrityOk: Boolean,
    val sourceSha256After: String,
    val errors: List<String>,
    val warnings: List<String>
)

/**
 * Detailed post-encode/decode verification report (V4.4 Rule D).
 * Measures the REAL encoded file (decoded back when lossy) rather than trusting limiter targets.
 */
data class ExportVerificationReport(
    val passed: Boolean,
    val format: String,
    val codec: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val bitrateKbps: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val lufsIntegrated: Double,
    val lufsShortTermMax: Double,
    val loudnessRangeLu: Double,
    val samplePeakDbfs: Double,
    val truePeakDbtp: Double,
    val rmsDbfs: Double,
    val clippingSamples: Long,
    val stereoCorrelation: Double,
    val outputSha256: String,
    val sourceIntegrityOk: Boolean,
    val errors: List<String>,
    val warnings: List<String>
) {
    fun formatSummary(): String {
        val status = if (passed) "PASS" else "FAIL"
        val bits = if (bitDepth > 0) "${bitDepth}b" else "Non disponible"
        val br = if (bitrateKbps > 0) "${bitrateKbps} kbps" else "Non disponible"
        val warnSuffix = if (warnings.isNotEmpty()) " · ${warnings.size} warning(s)" else ""
        return "[$status] $format/$codec · ${sampleRate} Hz · $bits · $br · " +
            "${"%.1f".format(lufsIntegrated)} LUFS · TP ${"%.2f".format(truePeakDbtp)} dBTP · " +
            "Clip $clippingSamples · Corr ${"%.2f".format(stereoCorrelation)}$warnSuffix"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("passed", passed)
        put("format", format)
        put("codec", codec)
        put("sampleRate", sampleRate)
        put("bitDepth", bitDepth)
        put("channels", channels)
        put("bitrateKbps", bitrateKbps)
        put("durationMs", durationMs)
        put("fileSizeBytes", fileSizeBytes)
        put("lufsIntegrated", lufsIntegrated)
        put("lufsShortTermMax", lufsShortTermMax)
        put("loudnessRangeLu", loudnessRangeLu)
        put("samplePeakDbfs", samplePeakDbfs)
        put("truePeakDbtp", truePeakDbtp)
        put("rmsDbfs", rmsDbfs)
        put("clippingSamples", clippingSamples)
        put("stereoCorrelation", stereoCorrelation)
        put("outputSha256", outputSha256)
        put("sourceIntegrityOk", sourceIntegrityOk)
        put("warnings", warnings.joinToString(" | "))
        put("errors", errors.joinToString(" | "))
    }
}

object AudioQualityVerifier {

    fun verifyWavOutput(
        sourceFile: File,
        sourceSha256Before: String,
        outputFile: File,
        expectedChannels: Int? = null,
        expectedDurationMs: Long? = null
    ): QualityCheckReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val sourceShaAfter = if (sourceFile.exists() && sourceFile.isFile) {
            PathSecurity.sha256(sourceFile)
        } else ""
        val sourceIntegrityOk = sourceSha256Before.isNotBlank() && sourceShaAfter == sourceSha256Before
        if (!sourceIntegrityOk) {
            errors.add("Original source file SHA-256 mismatch or missing after processing")
        }

        val exists = outputFile.exists() && outputFile.isFile
        val size = if (exists) outputFile.length() else 0L
        if (!exists) {
            errors.add("Output file does not exist: ${outputFile.name}")
        } else if (size <= 44L) {
            errors.add("Output WAV file is empty or truncated ($size bytes)")
        }

        var readable = false
        var durationMs = 0L
        var sampleRate = 0
        var channels = 0
        if (exists && size > 44L) {
            try {
                val header = WavCodec.readHeader(outputFile)
                sampleRate = header.sampleRate
                channels = header.channels
                durationMs = header.durationMs
                readable = sampleRate > 0 && channels > 0 && header.totalFrames > 0L
                if (!readable) {
                    errors.add("Output WAV header contains invalid audio dimensions")
                }
                if (expectedChannels != null && channels != expectedChannels) {
                    warnings.add("Channel count changed: expected $expectedChannels, got $channels")
                }
                if (durationMs <= 0L) {
                    errors.add("Output duration is zero")
                }
                if (expectedDurationMs != null && expectedDurationMs > 200L) {
                    val delta = expectedDurationMs - durationMs
                    if (delta > maxOf(500L, expectedDurationMs / 10L)) {
                        errors.add("Output appears truncated: ${durationMs} ms vs expected ${expectedDurationMs} ms")
                    }
                }
            } catch (e: Exception) {
                errors.add("Output WAV is not readable: ${e.message ?: "invalid header"}")
            }
        }

        val outSha = if (exists && size > 0L) PathSecurity.sha256(outputFile) else ""
        if (exists && size > 0L && outSha.isEmpty()) {
            errors.add("Failed to compute SHA-256 for output file")
        }

        return QualityCheckReport(
            passed = errors.isEmpty(),
            outputExists = exists,
            outputSizeBytes = size,
            outputReadable = readable,
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = channels,
            outputSha256 = outSha,
            sourceIntegrityOk = sourceIntegrityOk,
            sourceSha256After = sourceShaAfter,
            errors = errors,
            warnings = warnings
        )
    }

    /**
     * Post-encode/decode verification (V4.4 Rule D):
     * - For WAV outputs, measures directly via [AudioAnalyzer.analyzeWav].
     * - For lossy outputs (e.g. AAC .m4a), decodes to [tempDecodeWav] first to detect real
     *   codec-induced clipping and inter-sample true-peak overshoots.
     */
    fun verifyExportPostDecode(
        sourceFile: File,
        sourceSha256Before: String,
        outputFile: File,
        tempDecodeWav: File? = null,
        expectedDurationMs: Long? = null
    ): ExportVerificationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val srcShaAfter = try {
            if (sourceFile.exists() && sourceFile.isFile) PathSecurity.sha256(sourceFile) else ""
        } catch (_: Throwable) { "" }
        val srcOk = sourceSha256Before.isNotBlank() && srcShaAfter == sourceSha256Before
        if (!srcOk) errors.add("Original source SHA-256 missing, changed, or unreadable after export")

        fun failedReport(): ExportVerificationReport = ExportVerificationReport(
            passed = false, format = "?", codec = "?", sampleRate = 0, bitDepth = 0,
            channels = 0, bitrateKbps = 0, durationMs = 0L, fileSizeBytes = if (outputFile.exists()) outputFile.length() else 0L,
            lufsIntegrated = -99.0, lufsShortTermMax = -99.0, loudnessRangeLu = 0.0,
            samplePeakDbfs = -99.0, truePeakDbtp = -99.0, rmsDbfs = -99.0,
            clippingSamples = 0L, stereoCorrelation = 0.0, outputSha256 = "",
            sourceIntegrityOk = srcOk, errors = errors.toList(), warnings = warnings.toList()
        )

        val exists = outputFile.exists() && outputFile.isFile && outputFile.length() > 0L
        if (!exists) {
            errors.add("Exported file is missing or empty")
            return failedReport()
        }

        val probe = try {
            MediaDecoder.probe(outputFile)
        } catch (t: Throwable) {
            errors.add("Container probe failed: ${t.message ?: t.javaClass.simpleName}")
            return failedReport()
        }

        val outSha = try {
            PathSecurity.sha256(outputFile)
        } catch (t: Throwable) {
            errors.add("Output SHA-256 calculation failed: ${t.message ?: t.javaClass.simpleName}")
            ""
        }
        if (outSha.isBlank()) {
            errors.add("Output SHA-256 is empty")
            return failedReport()
        }

        val isWav = WavCodec.isWavFile(outputFile)
        val decodedFile = if (isWav) {
            outputFile
        } else {
            val tmp = tempDecodeWav
            if (tmp == null) {
                errors.add("Temporary decode WAV buffer is required for post-decode verification of ${probe.format}")
                return failedReport()
            }
            try {
                MediaDecoder.decodeToTempWav(outputFile, tmp) { false }
            } catch (t: Throwable) {
                errors.add("Post-export decode failed for ${outputFile.name}: ${t.message ?: t.javaClass.simpleName}")
                return failedReport()
            }
            tmp
        }

        val analysis = try {
            AudioAnalyzer.analyzeWav(
                wavFile = decodedFile,
                originalFile = outputFile,
                containerInfo = probe,
                isLossyDecoded = !isWav
            )
        } catch (t: Throwable) {
            errors.add("Post-decode audio analysis failed: ${t.message ?: t.javaClass.simpleName}")
            return failedReport()
        }

        if (analysis.clippingSamples > 0L) {
            warnings.add("Post-encode clipping detected: ${analysis.clippingSamples} clipped sample(s)")
        }
        if (analysis.truePeakDbtp > -0.1) {
            warnings.add("Inter-sample True Peak overshoot: ${"%.2f".format(analysis.truePeakDbtp)} dBTP (> -0.1 dBTP)")
        }
        if (probe.channels >= 2 && analysis.stereoCorrelation < 0.0) {
            warnings.add("Negative stereo phase correlation (${"%.2f".format(analysis.stereoCorrelation)})")
        }
        if (probe.sampleRate <= 0) {
            errors.add("Exported sample rate is invalid (${probe.sampleRate})")
        }
        if (probe.channels <= 0) {
            errors.add("Exported channel count is invalid (${probe.channels})")
        }
        if (probe.durationMs <= 0L) {
            errors.add("Exported duration is zero")
        }
        if (expectedDurationMs != null && expectedDurationMs > 200L) {
            val delta = expectedDurationMs - probe.durationMs
            if (delta > maxOf(500L, expectedDurationMs / 10L)) {
                errors.add("Exported file appears truncated: ${probe.durationMs} ms vs expected ${expectedDurationMs} ms")
            }
        }

        return ExportVerificationReport(
            passed = errors.isEmpty(),
            format = probe.format,
            codec = probe.codec,
            sampleRate = probe.sampleRate,
            bitDepth = probe.bitDepth,
            channels = probe.channels,
            bitrateKbps = probe.bitrateKbps,
            durationMs = probe.durationMs,
            fileSizeBytes = outputFile.length(),
            lufsIntegrated = analysis.lufsIntegrated,
            lufsShortTermMax = analysis.lufsShortTermMax,
            loudnessRangeLu = analysis.loudnessRangeLu,
            samplePeakDbfs = analysis.samplePeakDbfs,
            truePeakDbtp = analysis.truePeakDbtp,
            rmsDbfs = analysis.rmsDbfs,
            clippingSamples = analysis.clippingSamples,
            stereoCorrelation = analysis.stereoCorrelation,
            outputSha256 = outSha,
            sourceIntegrityOk = srcOk,
            errors = errors,
            warnings = warnings
        )
    }

    fun quarantineOrDeleteFailedExport(file: File): Boolean {
        return try {
            if (file.exists()) file.delete() else true
        } catch (_: Throwable) {
            false
        }
    }
}
