package com.example.core.cover

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.example.core.storage.UaoStorageManager
import java.io.File
import java.io.FileOutputStream

data class CoverSafAssetEntry(
    val uriString: String,
    val displayName: String
)

object CoverSafAssetCache {

    private const val PREFS = "uao_cover_saf_folders"

    fun saveFolderUri(context: Context, kind: CoverFolderKind, treeUri: Uri) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(kind.prefKey, treeUri.toString())
            .apply()
    }

    fun listAssetsInFolder(context: Context, kind: CoverFolderKind): List<CoverSafAssetEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(kind.prefKey, null) ?: return emptyList()
        val treeUri = runCatching { Uri.parse(raw) }.getOrNull() ?: return emptyList()
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val result = mutableListOf<CoverSafAssetEntry>()
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val mime = cursor.getString(mimeIdx).orEmpty()
                    if (!mime.startsWith("image/")) continue
                    val childId = cursor.getString(idIdx)
                    val childName = cursor.getString(nameIdx).orEmpty().ifBlank { "Image" }
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    result += CoverSafAssetEntry(uriString = childUri.toString(), displayName = childName)
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    fun loadThumbnail(
        context: Context,
        storage: UaoStorageManager,
        uriString: String,
        maxPx: Int = 256
    ): Bitmap? {
        val cacheDir = File(storage.tempDir, "cover_thumbs").apply { mkdirs() }
        val key = uriString.hashCode().toUInt().toString(16)
        val cacheFile = File(cacheDir, "th_${key}.png")
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            return runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        return runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (maxOf(w, h) / 2 >= maxPx) {
                sample *= 2
                w /= 2
                h /= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            FileOutputStream(cacheFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
            bmp
        }.getOrNull()
    }

    fun decodeSampledBitmapAlpha(
        context: Context,
        uri: Uri,
        maxPx: Int = 512
    ): Bitmap? {
        return runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (maxOf(w, h) / 2 >= maxPx) {
                sample *= 2
                w /= 2
                h /= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }
}
