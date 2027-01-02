package com.example.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import com.example.core.runtime.UaoErrorLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class SafExportDestination(
    val treeUri: Uri,
    val displayName: String
)

data class SafExportResult(
    val ok: Boolean,
    val outputUri: Uri? = null,
    val fileName: String = "",
    val folderName: String = "",
    val bytesWritten: Long = 0L,
    val message: String = ""
)

/**
 * Zero-permission Storage Access Framework (SAF) folder export manager.
 * Allows users to export library outputs, originals, or converted masters straight into any
 * phone folder picked via [androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree].
 * Strictly avoids MANAGE_EXTERNAL_STORAGE.
 */
object SafExportManager {

    private const val PREFS = "uao_saf_export"
    private const val KEY_TREE_URI = "default_export_tree_uri"
    private const val KEY_TREE_LABEL = "default_export_tree_label"

    fun loadDefaultDestination(context: Context): SafExportDestination? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() } ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val label = prefs.getString(KEY_TREE_LABEL, null)?.takeIf { it.isNotBlank() }
            ?: resolveFolderDisplayName(context, uri)
        return SafExportDestination(treeUri = uri, displayName = label)
    }

    fun saveDefaultDestination(context: Context, treeUri: Uri): SafExportDestination {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val label = resolveFolderDisplayName(context, treeUri)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_TREE_URI, treeUri.toString())
            putString(KEY_TREE_LABEL, label)
        }
        return SafExportDestination(treeUri = treeUri, displayName = label)
    }

    fun clearDefaultDestination(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            remove(KEY_TREE_URI)
            remove(KEY_TREE_LABEL)
        }
    }

    fun resolveFolderDisplayName(context: Context, treeUri: Uri): String {
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (!treeId.isNullOrBlank()) {
            val docUri = runCatching { DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId) }.getOrNull()
            if (docUri != null) {
                val queriedName = runCatching {
                    context.contentResolver.query(
                        docUri,
                        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()
                if (!queriedName.isNullOrBlank()) return queriedName
            }
            return treeId.substringAfter(':').ifBlank { treeId }
        }
        return treeUri.lastPathSegment?.substringAfter(':').orEmpty().ifBlank { "Dossier choisi" }
    }

    fun mimeTypeForExtension(extension: String): String = when (extension.trim().lowercase(Locale.ROOT).removePrefix(".")) {
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a", "mp4", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "mid", "midi" -> "audio/midi"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "json" -> "application/json"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    /**
     * Produces a filesystem-safe filename preserving the extension and avoiding illegal characters.
     */
    fun sanitizeFileName(rawName: String, fallbackExt: String = "wav"): String {
        val cleaned = rawName.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.')
            .take(96)
        if (cleaned.isBlank()) return "uao_export.${fallbackExt.lowercase(Locale.ROOT).removePrefix(".")}"
        val ext = fallbackExt.trim().lowercase(Locale.ROOT).removePrefix(".")
        return if (ext.isNotBlank() && !cleaned.lowercase(Locale.ROOT).endsWith(".$ext")) {
            "$cleaned.$ext"
        } else {
            cleaned
        }
    }

    fun uniqueNameAgainst(existingNames: Set<String>, desiredName: String): String {
        val lowerSet = existingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        if (desiredName.lowercase(Locale.ROOT) !in lowerSet) return desiredName
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var counter = 2
        while (counter < 500) {
            val candidate = "$base ($counter)$ext"
            if (candidate.lowercase(Locale.ROOT) !in lowerSet) return candidate
            counter++
        }
        return "${base}_${System.currentTimeMillis()}$ext"
    }

    suspend fun copyFileToTree(
        context: Context,
        sourceFile: File,
        treeUri: Uri,
        desiredFileName: String = sourceFile.name
    ): SafExportResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || !sourceFile.canRead()) {
            return@withContext SafExportResult(
                ok = false,
                message = "Fichier source introuvable ou illisible : ${sourceFile.name}"
            )
        }
        val folderName = resolveFolderDisplayName(context, treeUri)
        val ext = sourceFile.extension.ifBlank { desiredFileName.substringAfterLast('.', "wav") }
        val safeName = sanitizeFileName(desiredFileName, ext)
        val mime = mimeTypeForExtension(ext)

        return@withContext try {
            val resolver = context.contentResolver
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return@withContext SafExportResult(
                    ok = false,
                    folderName = folderName,
                    message = "Accès au dossier refusé. Sélectionnez à nouveau le dossier."
                )
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

            val existingNames = runCatching {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
                val names = mutableSetOf<String>()
                resolver.query(
                    childrenUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.takeIf { it.isNotBlank() }?.let(names::add)
                    }
                }
                names
            }.getOrDefault(emptySet())
            val finalName = uniqueNameAgainst(existingNames, safeName)

            val createdUri = runCatching {
                DocumentsContract.createDocument(resolver, parentDocUri, mime, finalName)
            }.getOrNull()
                ?: return@withContext SafExportResult(
                    ok = false,
                    folderName = folderName,
                    message = "Impossible de créer le fichier dans « $folderName ». Vérifiez que le dossier est accessible en écriture."
                )

            var totalBytes = 0L
            val out = resolver.openOutputStream(createdUri)
                ?: return@withContext SafExportResult(
                    ok = false,
                    folderName = folderName,
                    message = "Flux d'écriture indisponible pour « $folderName »."
                )
            out.use { outputStream ->
                sourceFile.inputStream().use { inputStream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = inputStream.read(buffer)
                        if (read <= 0) break
                        outputStream.write(buffer, 0, read)
                        totalBytes += read
                    }
                    outputStream.flush()
                }
            }
            if (totalBytes <= 0L) {
                runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
                return@withContext SafExportResult(
                    ok = false,
                    folderName = folderName,
                    message = "Export vide détecté — opération annulée."
                )
            }
            val actualName = runCatching {
                resolver.query(
                    createdUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: finalName
            SafExportResult(
                ok = true,
                outputUri = createdUri,
                fileName = actualName,
                folderName = folderName,
                bytesWritten = totalBytes,
                message = "Exporté vers « $folderName / $actualName »"
            )
        } catch (e: Exception) {
            UaoErrorLogStore.log(context, "SAF_EXPORT", "Échec export SAF vers $folderName : ${e.message}", e)
            SafExportResult(
                ok = false,
                folderName = folderName,
                message = "Erreur export : ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }
}
