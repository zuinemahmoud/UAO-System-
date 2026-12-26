package com.example.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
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

    val appContext: Context get() = context.applicationContext
    val dataRoot: File = File(context.filesDir, "UAO-DATA")
    val musicDir: File = File(dataRoot, "MUSIC")
    val outputDir: File = File(dataRoot, "OUTPUT")
    val referencesDir: File = File(dataRoot, "REFERENCES")
    val reportsDir: File = File(dataRoot, "REPORTS")
    val projectsDir: File = File(dataRoot, "PROJECTS")
    val modelsDir: File = File(dataRoot, "MODELS")
    val tempDir: File = File(dataRoot, "TEMP")

    init {
        ensureDirectories()
    }

    fun ensureDirectories() {
        listOf(dataRoot, musicDir, outputDir, referencesDir, reportsDir, projectsDir, modelsDir, tempDir).forEach { dir ->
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
        PathSecurity.atomicCreateNew(tempFile, finalFile, dataRoot)
        return finalFile to finalFile.name
    }

    fun resolveTreeDisplayName(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            var display: String? = null
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) display = c.getString(0)
            }
            display?.takeIf { it.isNotBlank() } ?: docId.substringAfterLast(':').ifBlank { "Dossier audio" }
        } catch (_: Exception) {
            treeUri.lastPathSegment?.substringAfterLast(':') ?: "Dossier audio"
        }
    }

    /**
     * Lists audio document URIs inside a user-authorized SAF tree URI without broad storage permissions.
     * Bounded to depth 4 and max 500 audio files for predictable memory usage on 4 GB RAM devices.
     */
    fun listAudioDocumentUris(treeUri: Uri, maxDepth: Int = 4, maxFiles: Int = 500): List<Uri> {
        val results = mutableListOf<Uri>()
        val audioExts = setOf("wav", "mp3", "flac", "m4a", "aac", "ogg", "opus", "aiff", "aif")
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        fun walk(parentDocId: String, depth: Int) {
            if (depth > maxDepth || results.size >= maxFiles) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && results.size < maxFiles) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: ""
                        val mime = cursor.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(docId, depth + 1)
                        } else {
                            val ext = name.substringAfterLast('.', "").lowercase()
                            if (mime.startsWith("audio/") || ext in audioExts) {
                                results.add(DocumentsContract.buildDocumentUriUsingTree(treeUri, docId))
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip unreadable subfolder cleanly without aborting whole scan
            }
        }

        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        walk(rootDocId, 0)
        return results
    }

    fun createTempFile(prefix: String, extension: String = "wav"): File {
        ensureDirectories()
        val cleanExt = extension.trimStart('.').ifBlank { "tmp" }
        val name = PathSecurity.sanitizeFileName("${prefix}_${System.nanoTime()}.$cleanExt")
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
        PathSecurity.atomicCreateNew(tempFile, targetFile, dataRoot)
        applyOwnerOnlyPermissions(targetFile, isDir = false)
        return targetFile
    }

    fun writeTextReportFile(prefix: String, content: String): File {
        ensureDirectories()
        val fileName = PathSecurity.sanitizeFileName("${prefix}_${System.currentTimeMillis()}.txt")
        val tempFile = createTempFile("report_txt", "txt")
        val targetFile = PathSecurity.uniqueNonOverwritingFile(reportsDir, fileName)
        tempFile.writeText(content, Charsets.UTF_8)
        PathSecurity.atomicCreateNew(tempFile, targetFile, dataRoot)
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

    /**
     * Purges orphaned temporary files strictly inside [tempDir] older than [maxAgeMs].
     * Never touches MUSIC/, OUTPUT/, REFERENCES/, REPORTS/, PROJECTS/, or MODELS/.
     */
    fun cleanupStaleTempFiles(maxAgeMs: Long = 24L * 60L * 60L * 1000L): Int {
        if (!tempDir.exists()) return 0
        val now = System.currentTimeMillis()
        var deleted = 0
        tempDir.listFiles()?.forEach { file ->
            if (file.isFile && (maxAgeMs <= 0L || (now - file.lastModified()) >= maxAgeMs)) {
                if (file.delete()) deleted++
            }
        }
        return deleted
    }

    /**
     * Removes partial AI model downloads and interrupted SAF model import staging files.
     */
    fun cleanupAiTempArtifacts(maxAgeMs: Long = 0L): Int {
        val now = System.currentTimeMillis()
        var deleted = 0
        listOf(tempDir, modelsDir).forEach { dir ->
            if (!dir.exists()) return@forEach
            dir.listFiles()?.forEach { file ->
                val isAiTemp = file.isFile && (
                    file.name.startsWith("uao_import_") ||
                        file.name.endsWith(".download.part") ||
                        file.name.endsWith(".download.json") ||
                        (dir == modelsDir && file.name.endsWith(".part"))
                    )
                if (isAiTemp && (maxAgeMs <= 0L || (now - file.lastModified()) >= maxAgeMs)) {
                    if (file.delete()) deleted++
                }
            }
        }
        return deleted
    }

    fun storageUsageBytes(): Map<String, Long> = mapOf(
        "MUSIC" to dirSize(musicDir),
        "OUTPUT" to dirSize(outputDir),
        "REFERENCES" to dirSize(referencesDir),
        "REPORTS" to dirSize(reportsDir),
        "PROJECTS" to dirSize(projectsDir),
        "MODELS" to dirSize(modelsDir),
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
