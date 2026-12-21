package com.example.core.qa

import com.example.core.audio.WavCodec
import com.example.core.security.PathSecurity
import java.io.File

/**
 * Post-processing Quality Control module (Master Spec section 21).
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

object AudioQualityVerifier {

    fun verifyWavOutput(
        sourceFile: File,
        sourceSha256Before: String,
        outputFile: File,
        expectedChannels: Int? = null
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
}
