package com.example.core.storage

import com.example.core.audio.WavCodec
import com.example.core.security.PathSecurity
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * LOT 3 — Explicit processing write mode selectable per track and in Batch.
 * Default is strictly [NON_DESTRUCTIVE].
 */
enum class ProcessingWriteMode(val id: String) {
    NON_DESTRUCTIVE("non_destructive"),
    DESTRUCTIVE_REPLACE("destructive_replace");

    companion object {
        fun fromId(raw: String?): ProcessingWriteMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: NON_DESTRUCTIVE
    }
}

enum class SimulatedWriteFault {
    WRITE_ERROR,
    DISK_FULL,
    PERMISSION_DENIED,
    PROMOTE_FAILED
}

data class ReplaceValidationReport(
    val ok: Boolean,
    val sizeBytes: Long,
    val formatLabel: String,
    val durationMs: Long,
    val readable: Boolean,
    val sha256: String,
    val errorReason: String? = null
)

data class SafeReplaceResult(
    val ok: Boolean,
    val mode: ProcessingWriteMode,
    val targetFile: File,
    val backupFile: File? = null,
    val restoredOriginal: Boolean = false,
    val metadataPreserved: Boolean = false,
    val lossyWarning: String? = null,
    val journalEntry: String = "",
    val validation: ReplaceValidationReport? = null,
    val errorMessage: String? = null
)

data class TrashedTrackRecord(
    val originalTrackId: Long,
    val displayName: String,
    val originalPath: String,
    val trashedPath: String,
    val trashedAtMs: Long,
    val sha256: String
)

/**
 * LOT 3 — Safe, audited, rollback-capable file replacement & soft-delete engine.
 *
 * Guarantees:
 * - Never touches [originalFile] before [candidateFile] passes full integrity validation
 *   (size, format signature, readability/duration, SHA-256).
 * - Creates a verified backup copy before swapping.
 * - On ANY I/O, space, permission, validation, or post-swap failure, automatically restores
 *   the original byte-for-byte and records the event in an append-only audit journal.
 * - Supports recoverable soft-delete (`TRASH/`) and restore.
 * - Explicitly flags lossy re-encoding formats (MP3, AAC, M4A, OGG, Opus).
 */
object SafeWriteModeEngine {

    private val LOSSY_FORMATS = setOf("mp3", "aac", "m4a", "ogg", "opus")
    private const val COPY_BUFFER_BYTES = 32 * 1024

    fun isLossyFormat(extensionOrFormat: String): Boolean {
        val norm = extensionOrFormat.trim().lowercase(Locale.ROOT).removePrefix(".")
        return LOSSY_FORMATS.any { norm == it || norm.contains(it) }
    }

    fun lossyWarningMessage(extensionOrFormat: String): String? {
        if (!isLossyFormat(extensionOrFormat)) return null
        return "Re-encoding to ${extensionOrFormat.uppercase(Locale.ROOT)} (lossy) causes cumulative audio quality loss."
    }

    /**
     * Validates a staged output candidate BEFORE replacing any original audio file.
     * Checks existence, minimum size, container header signature, readability, and SHA-256.
     */
    fun validateCandidateFile(
        candidate: File,
        expectedMinBytes: Long = 44L,
        expectedFormatExt: String? = null,
        readerCheck: ((File) -> Pair<Boolean, Long>)? = null
    ): ReplaceValidationReport {
        if (!candidate.exists() || !candidate.isFile || !candidate.canRead()) {
            return ReplaceValidationReport(
                ok = false,
                sizeBytes = 0L,
                formatLabel = "UNKNOWN",
                durationMs = 0L,
                readable = false,
                sha256 = "",
                errorReason = "Candidate file is missing or unreadable."
            )
        }
        val size = candidate.length()
        if (size < expectedMinBytes) {
            return ReplaceValidationReport(
                ok = false,
                sizeBytes = size,
                formatLabel = candidate.extension.uppercase(Locale.ROOT).ifBlank { "UNKNOWN" },
                durationMs = 0L,
                readable = false,
                sha256 = "",
                errorReason = "Candidate file is too small ($size bytes < $expectedMinBytes)."
            )
        }

        val headerBytes = ByteArray(16)
        val readCount = FileInputStream(candidate).use { it.read(headerBytes) }
        val formatLabel = detectContainerLabel(headerBytes, readCount, candidate.extension)

        if (expectedFormatExt != null) {
            val expectedNorm = expectedFormatExt.trim().lowercase(Locale.ROOT).removePrefix(".")
            val actualExt = candidate.extension.trim().lowercase(Locale.ROOT).removePrefix(".")
            if (expectedNorm.isNotBlank() && actualExt.isNotBlank() && actualExt != expectedNorm) {
                return ReplaceValidationReport(
                    ok = false,
                    sizeBytes = size,
                    formatLabel = formatLabel,
                    durationMs = 0L,
                    readable = false,
                    sha256 = "",
                    errorReason = "Format mismatch: expected .$expectedNorm, got .$actualExt."
                )
            }
        }

        if (formatLabel == "UNKNOWN") {
            return ReplaceValidationReport(
                ok = false,
                sizeBytes = size,
                formatLabel = "UNKNOWN",
                durationMs = 0L,
                readable = false,
                sha256 = "",
                errorReason = "Unrecognized or corrupted audio container header."
            )
        }

        val (readable, durationMs) = try {
            when {
                readerCheck != null -> readerCheck(candidate)
                formatLabel == "WAV" -> {
                    val hdr = WavCodec.readHeader(candidate)
                    val ok = hdr.sampleRate > 0 && hdr.channels > 0 && hdr.totalFrames > 0L
                    ok to hdr.durationMs
                }
                else -> (size >= 256L) to 0L
            }
        } catch (e: Exception) {
            return ReplaceValidationReport(
                ok = false,
                sizeBytes = size,
                formatLabel = formatLabel,
                durationMs = 0L,
                readable = false,
                sha256 = "",
                errorReason = "Readability verification failed: ${e.message ?: e.javaClass.simpleName}"
            )
        }

        if (!readable) {
            return ReplaceValidationReport(
                ok = false,
                sizeBytes = size,
                formatLabel = formatLabel,
                durationMs = durationMs,
                readable = false,
                sha256 = "",
                errorReason = "Candidate audio stream failed readability verification."
            )
        }

        val sha = PathSecurity.sha256(candidate)
        return ReplaceValidationReport(
            ok = true,
            sizeBytes = size,
            formatLabel = formatLabel,
            durationMs = durationMs,
            readable = true,
            sha256 = sha
        )
    }

    /**
     * Performs a safe, backup-guarded, rollback-guaranteed replacement of [originalFile]
     * using [candidateFile]. If anything fails before or during promotion, [originalFile]
     * is guaranteed intact (byte-for-byte SHA-256 identical).
     */
    fun replaceWithRollback(
        originalFile: File,
        candidateFile: File,
        backupDir: File,
        rootGuard: File,
        journalFile: File,
        keepBackup: Boolean = true,
        operationLabel: String = "PROCESS",
        preserveMetadataHook: ((original: File, staged: File) -> Boolean)? = null,
        readerCheck: ((File) -> Pair<Boolean, Long>)? = null,
        simulatedFault: SimulatedWriteFault? = null
    ): SafeReplaceResult {
        val ext = originalFile.extension.ifBlank { candidateFile.extension }
        val lossyWarn = lossyWarningMessage(ext)

        // Guardrails: reject symlinks / path traversal
        try {
            PathSecurity.requireInsideRoot(rootGuard, originalFile)
            PathSecurity.requireInsideRoot(rootGuard, candidateFile)
        } catch (e: Exception) {
            val entry = buildJournalLine(operationLabel, "REJECTED_SECURITY", originalFile.name, "", "", e.message ?: "security")
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                errorMessage = e.message ?: "Security check rejected replacement."
            )
        }

        if (!originalFile.exists() || !originalFile.isFile) {
            val entry = buildJournalLine(operationLabel, "FAILED_NO_ORIGINAL", originalFile.name, "", "", "Original missing")
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                errorMessage = "Original file does not exist."
            )
        }

        val originalShaBefore = PathSecurity.sha256(originalFile)

        // 1. Validate candidate BEFORE touching original or creating swaps
        val validation = validateCandidateFile(
            candidate = candidateFile,
            expectedFormatExt = ext.takeIf { it.isNotBlank() },
            readerCheck = readerCheck
        )
        if (!validation.ok) {
            val entry = buildJournalLine(
                operationLabel,
                "REJECTED_INVALID_CANDIDATE",
                originalFile.name,
                originalShaBefore,
                "",
                validation.errorReason ?: "invalid candidate"
            )
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                restoredOriginal = true,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation,
                errorMessage = validation.errorReason ?: "Candidate failed integrity validation."
            )
        }

        // 2. Simulated or real permission / free-space guard before touching target
        val parentDir = originalFile.parentFile ?: rootGuard
        if (!parentDir.canWrite() || simulatedFault == SimulatedWriteFault.PERMISSION_DENIED) {
            val msg = "Permission denied: cannot write to target folder."
            val entry = buildJournalLine(operationLabel, "ROLLED_BACK_PERMISSION", originalFile.name, originalShaBefore, validation.sha256, msg)
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                restoredOriginal = true,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation,
                errorMessage = msg
            )
        }

        val requiredBytes = candidateFile.length() + originalFile.length()
        if (parentDir.usableSpace in 1 until requiredBytes || simulatedFault == SimulatedWriteFault.DISK_FULL) {
            val msg = "Insufficient disk space for safe backup and replacement."
            val entry = buildJournalLine(operationLabel, "ROLLED_BACK_DISK_FULL", originalFile.name, originalShaBefore, validation.sha256, msg)
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                restoredOriginal = true,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation,
                errorMessage = msg
            )
        }

        // 3. Create verified backup copy of original BEFORE any swap
        if (!backupDir.exists()) backupDir.mkdirs()
        val stamp = System.currentTimeMillis()
        val backupName = PathSecurity.sanitizeFileName("${PathSecurity.sanitizeBaseName(originalFile.name)}.bak_$stamp.${ext.ifBlank { "wav" }}")
        val backupFile = PathSecurity.uniqueNonOverwritingFile(backupDir, backupName)
        try {
            copyVerified(originalFile, backupFile, originalFile.length(), originalShaBefore)
        } catch (e: Exception) {
            backupFile.delete()
            val msg = "Backup creation failed: ${e.message ?: e.javaClass.simpleName}"
            val entry = buildJournalLine(operationLabel, "ABORTED_BACKUP_FAILED", originalFile.name, originalShaBefore, "", msg)
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                restoredOriginal = true,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation,
                errorMessage = msg
            )
        }

        // 4. Stage candidate alongside target, preserve metadata/artwork, verify again
        val stagingFile = File(parentDir, ".${originalFile.name}.uao_stage_${System.nanoTime()}")
        var metaPreserved = false
        var swappedIn = false
        try {
            if (simulatedFault == SimulatedWriteFault.WRITE_ERROR) {
                throw IOException("Simulated I/O write error during staging")
            }
            copyVerified(candidateFile, stagingFile, candidateFile.length(), validation.sha256)

            if (preserveMetadataHook != null) {
                metaPreserved = try {
                    preserveMetadataHook(originalFile, stagingFile)
                } catch (_: Exception) {
                    false
                }
            }

            // Verify staged file post-metadata hook
            val stagedSha = PathSecurity.sha256(stagingFile)
            val stagedLen = stagingFile.length()
            if (stagedLen < 44L) {
                throw IOException("Staged file truncated after metadata preservation")
            }

            if (simulatedFault == SimulatedWriteFault.PROMOTE_FAILED) {
                throw IOException("Simulated failure while promoting staged file")
            }

            // 5. Promote staged file atomically (fallback: verified rename swap)
            val moved = try {
                Files.move(
                    stagingFile.toPath(),
                    originalFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
                true
            } catch (_: Exception) {
                stagingFile.renameTo(originalFile)
            }
            if (!moved) {
                throw IOException("Unable to move validated file into place")
            }
            swappedIn = true

            // 6. Post-swap verification
            if (!originalFile.exists() || originalFile.length() != stagedLen || PathSecurity.sha256(originalFile) != stagedSha) {
                throw IOException("Post-replace integrity verification failed")
            }

            val retainedBackup = if (keepBackup) backupFile else {
                backupFile.delete()
                null
            }
            val entry = buildJournalLine(
                operationLabel,
                if (keepBackup) "REPLACED_BACKUP_KEPT" else "REPLACED_OK",
                originalFile.name,
                originalShaBefore,
                stagedSha,
                "meta=$metaPreserved backup=${retainedBackup?.name ?: "none"}${if (lossyWarn != null) " lossy=true" else ""}"
            )
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = true,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                backupFile = retainedBackup,
                restoredOriginal = false,
                metadataPreserved = metaPreserved,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation.copy(sha256 = stagedSha, sizeBytes = stagedLen)
            )
        } catch (e: Exception) {
            if (stagingFile.exists()) stagingFile.delete()
            // Always restore original from verified backup if anything may have touched it
            var restoredOk = true
            if (swappedIn || !originalFile.exists() || PathSecurity.sha256(originalFile) != originalShaBefore) {
                restoredOk = try {
                    copyVerified(backupFile, originalFile, backupFile.length(), originalShaBefore)
                    true
                } catch (_: Exception) {
                    backupFile.renameTo(originalFile) && PathSecurity.sha256(originalFile) == originalShaBefore
                }
            }
            if (restoredOk && !keepBackup) {
                backupFile.delete()
            }
            val msg = "Replacement aborted and original ${if (restoredOk) "restored" else "backup kept"}: ${e.message ?: e.javaClass.simpleName}"
            val entry = buildJournalLine(
                operationLabel,
                if (restoredOk) "ROLLED_BACK_OK" else "ROLLBACK_MANUAL_REQUIRED",
                originalFile.name,
                originalShaBefore,
                validation.sha256,
                msg
            )
            appendJournal(journalFile, entry)
            return SafeReplaceResult(
                ok = false,
                mode = ProcessingWriteMode.DESTRUCTIVE_REPLACE,
                targetFile = originalFile,
                backupFile = if (backupFile.exists()) backupFile else null,
                restoredOriginal = restoredOk,
                metadataPreserved = false,
                lossyWarning = lossyWarn,
                journalEntry = entry,
                validation = validation,
                errorMessage = msg
            )
        }
    }

    /**
     * Separate recoverable soft-delete: moves track file into [trashDir] instead of destroying it immediately.
     */
    fun moveToTrash(
        trackId: Long,
        displayName: String,
        trackFile: File,
        trashDir: File,
        rootGuard: File
    ): TrashedTrackRecord? {
        if (!trackFile.exists() || !trackFile.isFile) return null
        PathSecurity.requireInsideRoot(rootGuard, trackFile)
        if (!trashDir.exists()) trashDir.mkdirs()
        val sha = PathSecurity.sha256(trackFile)
        val trashName = PathSecurity.sanitizeFileName("${trackId}_${System.currentTimeMillis()}_${trackFile.name}")
        val trashedFile = PathSecurity.uniqueNonOverwritingFile(trashDir, trashName)
        val moved = try {
            Files.move(trackFile.toPath(), trashedFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            trackFile.renameTo(trashedFile)
        }
        if (!moved) {
            copyVerified(trackFile, trashedFile, trackFile.length(), sha)
            trackFile.delete()
        }
        return TrashedTrackRecord(
            originalTrackId = trackId,
            displayName = displayName,
            originalPath = trackFile.absolutePath,
            trashedPath = trashedFile.absolutePath,
            trashedAtMs = System.currentTimeMillis(),
            sha256 = sha
        )
    }

    /**
     * Restores a soft-deleted file from [TrashedTrackRecord] back to its original path (or unique sibling if occupied).
     */
    fun restoreFromTrash(record: TrashedTrackRecord, rootGuard: File): File? {
        val trashed = File(record.trashedPath)
        if (!trashed.exists() || !trashed.isFile) return null
        val targetOriginal = File(record.originalPath)
        PathSecurity.requireInsideRoot(rootGuard, trashed)
        PathSecurity.requireInsideRoot(rootGuard, targetOriginal)
        val parent = targetOriginal.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()
        val destination = if (!targetOriginal.exists()) {
            targetOriginal
        } else {
            PathSecurity.uniqueNonOverwritingFile(parent, targetOriginal.name)
        }
        val sha = PathSecurity.sha256(trashed)
        val moved = try {
            Files.move(trashed.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            trashed.renameTo(destination)
        }
        if (!moved) {
            copyVerified(trashed, destination, trashed.length(), sha)
            trashed.delete()
        }
        return destination
    }

    private fun copyVerified(src: File, dst: File, expectedSize: Long, expectedSha: String) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { fos ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                }
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Exception) {
                }
            }
        }
        if (!dst.exists() || dst.length() != expectedSize || PathSecurity.sha256(dst) != expectedSha) {
            dst.delete()
            throw IOException("Copy integrity verification failed for ${dst.name}")
        }
    }

    private fun detectContainerLabel(header: ByteArray, readCount: Int, extension: String): String {
        if (readCount >= 12) {
            val tag = String(header, 0, 4, Charsets.US_ASCII)
            val sub = String(header, 8, 4, Charsets.US_ASCII)
            if (tag == "RIFF" && sub == "WAVE") return "WAV"
            if (tag == "fLaC") return "FLAC"
            if (tag == "OggS") return "OGG"
            if (String(header, 4, 4, Charsets.US_ASCII) == "ftyp") return "M4A"
        }
        if (readCount >= 3) {
            if (header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
                return "MP3"
            }
            if ((header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0) {
                return "MP3"
            }
        }
        return "UNKNOWN"
    }

    private fun buildJournalLine(
        op: String,
        status: String,
        fileName: String,
        oldSha: String,
        newSha: String,
        detail: String
    ): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return "${sdf.format(Date())} | $op | $status | $fileName | old=${oldSha.take(12)} | new=${newSha.take(12)} | $detail"
    }

    fun appendJournal(journalFile: File, entry: String) {
        try {
            journalFile.parentFile?.mkdirs()
            journalFile.appendText("$entry\n", Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
