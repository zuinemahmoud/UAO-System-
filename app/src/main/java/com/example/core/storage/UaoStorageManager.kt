package com.example.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.core.security.PathSecurity
import java.io.File

/**
 * Android-adapted layout matching UAO System specification:
 * filesDir/UAO-DATA/
 *   - MUSIC/       (imported originals, read-only intent)
 *   - OUTPUT/      (processed exports, never overwriting originals)
 *   - REFERENCES/  (reference stems & fingerprints)
 *   - REPORTS/     (local JSON reports)
 *   - TEMP/        (transient buffers, safely purged)
 *
 * Requires zero dangerous storage permissions (uses app sandbox + Android SAF).
 */
class UaoStorageManager(private val context: Context) {

    val dataRoot: File = File(context.filesDir, "UAO-DATA")
    val musicDir: File = File(dataRoot, "MUSIC")
    val outputDir: File = File(dataRoot, "OUTPUT")
    val referencesDir: File = File(dataRoot, "REFERENCES")
    val reportsDir: File = File(dataRoot, "REPORTS")
    val tempDir: File = File(dataRoot, "TEMP")

    init {
        ensureDirectories()
    }

    fun ensureDirectories() {
        listOf(dataRoot, musicDir, outputDir, referencesDir, reportsDir, tempDir).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
            applyOwnerOnlyPermissions(dir, isDir = true)
        }
    }

    private fun applyOwnerOnlyPermissions(file: File, isDir: Boolean) {
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        file.setExecutable(false, false)
        if (isDir) {
            file.setExecutable(true, true)
        }
    }

    fun resolveDisplayName(uri: Uri): String {
        var name: String? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx)
                }
            }
        } catch (_: Exception) {
        }
        val raw = name ?: uri.lastPathSegment ?: "imported_audio.wav"
        return PathSecurity.sanitizeFileName(raw, "imported_audio.wav")
    }

    /**
     * Copies an audio file picked via SAF into UAO-DATA/MUSIC/ via atomic temp write.
     * Never modifies the user's original source URI.
     */
    fun importFromUri(uri: Uri): Pair<File, String> {
        ensureDirectories()
        val displayName = resolveDisplayName(uri)
        val tempFile = PathSecurity.uniqueNonOverwritingFile(tempDir, "import_${System.currentTimeMillis()}_$displayName")
        val finalFile = PathSecurity.uniqueNonOverwritingFile(musicDir, displayName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            tempFile.outputStream().buffered(32 * 1024).use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
                output.flush()
            }
        } ?: throw IllegalStateException("Unable to open selected audio stream")
        PathSecurity.atomicCommit(tempFile, finalFile, dataRoot)
        return finalFile to finalFile.name
    }

    fun createTempFile(prefix: String, extension: String = "wav"): File {
        ensureDirectories()
        val name = PathSecurity.sanitizeFileName("${prefix}_${System.nanoTime()}.$extension")
        return PathSecurity.resolveSafeChild(tempDir, name)
    }

    fun createUniqueOutputFile(desiredName: String): File {
        ensureDirectories()
        return PathSecurity.uniqueNonOverwritingFile(outputDir, desiredName)
    }

    fun createUniqueMusicFile(desiredName: String): File {
        ensureDirectories()
        return PathSecurity.uniqueNonOverwritingFile(musicDir, desiredName)
    }

    fun writeJsonReportFile(prefix: String, json: String): File {
        ensureDirectories()
        val fileName = PathSecurity.sanitizeFileName("${prefix}_${System.currentTimeMillis()}.json")
        val tempFile = createTempFile("report_tmp", "json")
        val targetFile = PathSecurity.uniqueNonOverwritingFile(reportsDir, fileName)
        tempFile.writeText(json, Charsets.UTF_8)
        PathSecurity.atomicCommit(tempFile, targetFile, dataRoot)
        applyOwnerOnlyPermissions(targetFile, isDir = false)
        return targetFile
    }

    fun clearTemp(): Long {
        var reclaimed = 0L
        tempDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                reclaimed += file.length()
                file.delete()
            }
        }
        return reclaimed
    }

    fun storageUsageBytes(): Map<String, Long> = mapOf(
        "MUSIC" to dirSize(musicDir),
        "OUTPUT" to dirSize(outputDir),
        "REFERENCES" to dirSize(referencesDir),
        "REPORTS" to dirSize(reportsDir),
        "TEMP" to dirSize(tempDir)
    )

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun exportToSafUri(sourceFile: File, destinationUri: Uri) {
        PathSecurity.requireInsideRoot(dataRoot, sourceFile)
        context.contentResolver.openOutputStream(destinationUri)?.use { output ->
            sourceFile.inputStream().buffered(32 * 1024).use { input ->
                input.copyTo(output, bufferSize = 32 * 1024)
                output.flush()
            }
        } ?: throw IllegalStateException("Cannot open destination URI for writing")
    }

    fun buildShareIntent(file: File, mimeType: String): Intent {
        PathSecurity.requireInsideRoot(dataRoot, file)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
