package com.example.core.metadata

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import com.example.core.analysis.FindingStatus
import com.example.core.security.PathSecurity
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

data class ArtworkValidationResult(
    val validImage: Boolean,
    val format: String, // "PNG", "JPEG", "UNKNOWN"
    val mimeType: String,
    val widthPx: Int,
    val heightPx: Int,
    val sizeBytes: Long,
    val isSquare: Boolean,
    val meetsReleaseResolution: Boolean, // >= 1000x1000
    val sha256: String,
    val status: FindingStatus,
    val notes: String
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("valid_image", validImage)
        put("format", format)
        put("mime_type", mimeType)
        put("width_px", widthPx)
        put("height_px", heightPx)
        put("size_bytes", sizeBytes)
        put("is_square", isSquare)
        put("meets_release_resolution", meetsReleaseResolution)
        put("sha256", sha256)
        put("status", status.badge)
        put("notes", notes)
    }
}

/**
 * V7 Artwork Manager & Release Cover Prep.
 * Validates real PNG/JPEG dimensions without blind extension trust,
 * creates crisp 1080x1080 studio PNG artwork locally, and embeds into FLAC/MP3 non-destructively.
 */
object ArtworkManager {

    const val MIN_RELEASE_DIMENSION_PX = 1000

    fun validateImageBytes(bytes: ByteArray): ArtworkValidationResult {
        if (bytes.size < 24) {
            return ArtworkValidationResult(
                validImage = false,
                format = "UNKNOWN",
                mimeType = "application/octet-stream",
                widthPx = 0,
                heightPx = 0,
                sizeBytes = bytes.size.toLong(),
                isSquare = false,
                meetsReleaseResolution = false,
                sha256 = PathSecurity.sha256(bytes),
                status = FindingStatus.ECHEC,
                notes = "Image buffer too small (${bytes.size} bytes)."
            )
        }

        val sha = PathSecurity.sha256(bytes)
        // PNG header: 89 50 4E 47 0D 0A 1A 0A + IHDR (12..24)
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[12] == 'I'.code.toByte() && bytes[13] == 'H'.code.toByte() &&
            bytes[14] == 'D'.code.toByte() && bytes[15] == 'R'.code.toByte()
        ) {
            val bb = ByteBuffer.wrap(bytes, 16, 8).order(ByteOrder.BIG_ENDIAN)
            val w = bb.int
            val h = bb.int
            val valid = w > 0 && h > 0
            val square = w == h
            val meetsRes = w >= MIN_RELEASE_DIMENSION_PX && h >= MIN_RELEASE_DIMENSION_PX
            return ArtworkValidationResult(
                validImage = valid,
                format = "PNG",
                mimeType = "image/png",
                widthPx = w,
                heightPx = h,
                sizeBytes = bytes.size.toLong(),
                isSquare = square,
                meetsReleaseResolution = meetsRes,
                sha256 = sha,
                status = if (valid && meetsRes) FindingStatus.VERIFIE else if (valid) FindingStatus.DETECTE else FindingStatus.ECHEC,
                notes = if (meetsRes) "PNG ${w}x${h} verified for release distribution." else "PNG ${w}x${h} valid (< ${MIN_RELEASE_DIMENSION_PX}px recommended)."
            )
        }

        // JPEG header: FF D8 ... SOF0 (FFC0) / SOF2 (FFC2)
        if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            var pos = 2
            var w = 0
            var h = 0
            while (pos + 4 < bytes.size) {
                if ((bytes[pos].toInt() and 0xFF) != 0xFF) break
                while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
                if (pos >= bytes.size) break
                val marker = bytes[pos].toInt() and 0xFF
                pos++
                if (marker == 0xD9 || marker == 0xDA) break
                if (pos + 2 > bytes.size) break
                val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                if (marker in listOf(0xC0, 0xC1, 0xC2, 0xC3) && pos + 7 < bytes.size) {
                    h = ((bytes[pos + 3].toInt() and 0xFF) shl 8) or (bytes[pos + 4].toInt() and 0xFF)
                    w = ((bytes[pos + 5].toInt() and 0xFF) shl 8) or (bytes[pos + 6].toInt() and 0xFF)
                    break
                }
                if (segLen < 2) break
                pos += segLen
            }
            val valid = w > 0 && h > 0
            val meetsRes = w >= MIN_RELEASE_DIMENSION_PX && h >= MIN_RELEASE_DIMENSION_PX
            return ArtworkValidationResult(
                validImage = valid,
                format = "JPEG",
                mimeType = "image/jpeg",
                widthPx = w,
                heightPx = h,
                sizeBytes = bytes.size.toLong(),
                isSquare = w > 0 && w == h,
                meetsReleaseResolution = meetsRes,
                sha256 = sha,
                status = if (valid && meetsRes) FindingStatus.VERIFIE else if (valid) FindingStatus.DETECTE else FindingStatus.ECHEC,
                notes = if (valid) "JPEG ${w}x${h} verified." else "JPEG SOF dimensions unreadable."
            )
        }

        return ArtworkValidationResult(
            validImage = false,
            format = "UNKNOWN",
            mimeType = "application/octet-stream",
            widthPx = 0,
            heightPx = 0,
            sizeBytes = bytes.size.toLong(),
            isSquare = false,
            meetsReleaseResolution = false,
            sha256 = sha,
            status = FindingStatus.ECHEC,
            notes = "Unsupported or corrupted image signature."
        )
    }

    fun validateImageFile(file: File): ArtworkValidationResult {
        if (!file.exists() || !file.isFile) {
            return ArtworkValidationResult(
                false, "UNKNOWN", "application/octet-stream", 0, 0, 0L,
                false, false, "", FindingStatus.NON_DISPONIBLE, "Image file missing."
            )
        }
        return validateImageBytes(file.readBytes())
    }

    /**
     * Generates a clean square PNG cover locally (1080x1080 default for release readiness).
     * Uses Android Canvas when available and falls back to pure-Kotlin PNG writer in headless test environments.
     */
    fun generateStudioCoverPng(
        targetFile: File,
        title: String,
        artist: String,
        subtitle: String = "UAO V7 MASTER",
        dimensionPx: Int = 1080
    ): ArtworkValidationResult {
        val safeDim = dimensionPx.coerceIn(256, 2048)
        targetFile.parentFile?.mkdirs()

        var wroteViaBitmap = false
        if (!Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            try {
                val bmp = Bitmap.createBitmap(safeDim, safeDim, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bmp)
                    val bgPaint = Paint().apply {
                        shader = LinearGradient(
                            0f, 0f, safeDim.toFloat(), safeDim.toFloat(),
                            intArrayOf(Color.rgb(16, 24, 42), Color.rgb(34, 62, 114), Color.rgb(14, 116, 144)),
                            null, Shader.TileMode.CLAMP
                        )
                    }
                    canvas.drawRect(0f, 0f, safeDim.toFloat(), safeDim.toFloat(), bgPaint)

                    val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(60, 255, 255, 255)
                        style = Paint.Style.STROKE
                        strokeWidth = safeDim * 0.01f
                    }
                    canvas.drawCircle(safeDim * 0.5f, safeDim * 0.44f, safeDim * 0.28f, accentPaint)

                    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = safeDim * 0.075f
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    }
                    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(190, 225, 255)
                        textSize = safeDim * 0.045f
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    }
                    canvas.drawText(title.ifBlank { "Untitled Master" }.take(28), safeDim * 0.08f, safeDim * 0.72f, titlePaint)
                    canvas.drawText(artist.ifBlank { "UAO Studio" }.take(32), safeDim * 0.08f, safeDim * 0.80f, subPaint)
                    canvas.drawText(subtitle.take(36), safeDim * 0.08f, safeDim * 0.88f, subPaint)

                    FileOutputStream(targetFile).use { fos ->
                        wroteViaBitmap = bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                        fos.flush()
                    }
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            } catch (_: Throwable) {
                wroteViaBitmap = false
            }
        }

        if (!wroteViaBitmap || !targetFile.exists() || targetFile.length() < 64L) {
            writeMinimalValidGradientPng(targetFile, safeDim, safeDim)
        }
        return validateImageFile(targetFile)
    }

    fun embedCoverNonDestructively(
        sourceAudio: File,
        targetAudio: File,
        imageFile: File,
        record: AudioMetadataRecord
    ): MetadataWriteVerificationResult {
        val check = validateImageFile(imageFile)
        require(check.validImage) { "Invalid cover image: ${check.notes}" }
        val art = EmbeddedArtworkData(
            mimeType = check.mimeType,
            imageBytes = imageFile.readBytes(),
            description = "Front Cover (${check.widthPx}x${check.heightPx})"
        )
        return AudioMetadataEngine.writeMetadataCopy(
            sourceFile = sourceAudio,
            targetFile = targetAudio,
            record = record,
            artwork = art,
            preserveUnknownTags = true
        )
    }

    private fun writeMinimalValidGradientPng(target: File, width: Int, height: Int) {
        val rowStride = 1 + width * 3
        val raw = ByteArray(rowStride * height)
        for (y in 0 until height) {
            val base = y * rowStride
            raw[base] = 0 // Filter None
            val r = (18 + (y * 36) / height).toByte()
            val g = (30 + (y * 92) / height).toByte()
            val b = (68 + (y * 120) / height).toByte()
            var p = base + 1
            for (x in 0 until width) {
                raw[p++] = r
                raw[p++] = g
                raw[p++] = b
            }
        }
        val deflater = Deflater(Deflater.BEST_SPEED)
        deflater.setInput(raw)
        deflater.finish()
        val idatOut = ByteArrayOutputStream()
        val tmpBuf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(tmpBuf)
            if (n <= 0) break
            idatOut.write(tmpBuf, 0, n)
        }
        deflater.end()

        fun chunk(type: String, payload: ByteArray, dst: ByteArrayOutputStream) {
            val bb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size)
            dst.write(bb.array())
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            dst.write(typeBytes)
            dst.write(payload)
            val crc = CRC32()
            crc.update(typeBytes)
            crc.update(payload)
            val crcBb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.value.toInt())
            dst.write(crcBb.array())
        }

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(width)
            putInt(height)
            put(8) // bit depth
            put(2) // RGB truecolor
            put(0) // compression
            put(0) // filter
            put(0) // interlace
        }.array()
        chunk("IHDR", ihdr, out)
        chunk("IDAT", idatOut.toByteArray(), out)
        chunk("IEND", ByteArray(0), out)
        target.writeBytes(out.toByteArray())
    }
}
