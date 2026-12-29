package com.example.core.metadata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.core.models.AudioTrackItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Disk & memory cache for real track artwork extracted off the main thread.
 * Supports:
 * 1) Sidecar cover images next to the audio file (cover/folder/album art or `<basename>.png/.jpg`).
 * 2) Embedded cover art via Android [MediaMetadataRetriever.getEmbeddedPicture].
 * Returns `null` when no real image exists (UI falls back to a deterministic gradient placeholder).
 */
object TrackArtworkCache {

    private const val CACHE_DIR_NAME = "uao_artwork_cache"
    private const val MAX_ARTWORK_BYTES = 8 * 1024 * 1024 // 8 MB safety cap for 2 GB RAM devices

    private val pathCache = LruCache<String, String>(256)
    private val missingCache = LruCache<String, Boolean>(512)
    private val tintCache = LruCache<String, Int>(128)
    private val bitmapCache = LruCache<String, Bitmap>(8)

    private fun cacheKey(audioPath: String, fileLength: Long, lastModified: Long): String {
        val raw = "$audioPath|$fileLength|$lastModified"
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(raw.toByteArray(Charsets.UTF_8))
        return buildString(24) {
            for (i in 0 until 12) append("%02x".format(bytes[i]))
        }
    }

    fun clearMemoryCaches() {
        pathCache.evictAll()
        missingCache.evictAll()
        tintCache.evictAll()
        bitmapCache.evictAll()
    }

    private fun findSidecarCover(audioFile: File): File? {
        val parent = audioFile.parentFile ?: return null
        val baseName = audioFile.nameWithoutExtension
        val candidates = listOf(
            "$baseName.png", "$baseName.jpg", "$baseName.jpeg", "$baseName.webp",
            "cover.png", "cover.jpg", "cover.jpeg",
            "folder.png", "folder.jpg", "albumart.jpg"
        )
        for (name in candidates) {
            val f = File(parent, name)
            if (f.exists() && f.isFile && f.length() in 64L..MAX_ARTWORK_BYTES.toLong()) {
                return f
            }
        }
        return null
    }

    /**
     * Resolves or extracts a cached image file path for [audioPath].
     * Always executes I/O safely off the caller thread.
     */
    suspend fun resolveArtworkPath(context: Context, audioPath: String?): String? = withContext(Dispatchers.IO) {
        if (audioPath.isNullOrBlank()) return@withContext null
        val audioFile = File(audioPath)
        if (!audioFile.exists() || !audioFile.isFile) return@withContext null

        val key = cacheKey(audioFile.absolutePath, audioFile.length(), audioFile.lastModified())
        pathCache.get(key)?.let { cached ->
            if (File(cached).exists()) return@withContext cached
            pathCache.remove(key)
        }
        if (missingCache.get(key) == true) return@withContext null

        // 1) Sidecar cover file right next to the audio file
        findSidecarCover(audioFile)?.let { sidecar ->
            pathCache.put(key, sidecar.absolutePath)
            return@withContext sidecar.absolutePath
        }

        // 2) Already-extracted disk cache file
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val cachedFile = File(cacheDir, "$key.img")
        if (cachedFile.exists() && cachedFile.length() > 64L) {
            pathCache.put(key, cachedFile.absolutePath)
            return@withContext cachedFile.absolutePath
        }

        // 3) Embedded picture via MediaMetadataRetriever
        val extracted = runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(audioFile.absolutePath)
                mmr.embeddedPicture
            } finally {
                runCatching { mmr.release() }
            }
        }.getOrNull()

        if (extracted != null && extracted.size in 64..MAX_ARTWORK_BYTES) {
            val written = runCatching {
                val tmp = File(cacheDir, "$key.tmp")
                tmp.writeBytes(extracted)
                if (tmp.renameTo(cachedFile)) cachedFile else tmp.copyTo(cachedFile, overwrite = true).also { tmp.delete() }
            }.getOrNull()
            if (written != null && written.exists()) {
                pathCache.put(key, written.absolutePath)
                return@withContext written.absolutePath
            }
        }

        missingCache.put(key, true)
        null
    }

    /**
     * Loads a bounded downsampled [Bitmap] suitable for MediaSession / Notification largeIcon.
     */
    fun loadNotificationBitmap(artworkPath: String?, maxDimPx: Int = 384): Bitmap? {
        if (artworkPath.isNullOrBlank()) return null
        val file = File(artworkPath)
        if (!file.exists() || !file.isFile) return null
        val memKey = "$artworkPath@$maxDimPx"
        bitmapCache.get(memKey)?.let { if (!it.isRecycled) return it }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcMax = maxOf(bounds.outWidth, bounds.outHeight)
            if (srcMax <= 0) return null
            var sampleSize = 1
            while (srcMax / sampleSize > maxDimPx) sampleSize *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            bitmapCache.put(memKey, bmp)
            bmp
        }.getOrNull()
    }

    /**
     * Extracts a subtle dominant tint ARGB int from an artwork file, cached in memory.
     */
    suspend fun extractDominantTint(artworkPath: String?): Int? = withContext(Dispatchers.IO) {
        if (artworkPath.isNullOrBlank()) return@withContext null
        tintCache.get(artworkPath)?.let { return@withContext it }

        val bmp = loadNotificationBitmap(artworkPath, maxDimPx = 48) ?: return@withContext null
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L
        val stepX = (bmp.width / 8).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        for (y in 0 until bmp.height step stepY) {
            for (x in 0 until bmp.width step stepX) {
                val px = bmp.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                rSum += r
                gSum += g
                bSum += b
                count++
            }
        }
        if (count == 0L) return@withContext null
        val argb = (0xFF shl 24) or
            (((rSum / count).toInt() and 0xFF) shl 16) or
            (((gSum / count).toInt() and 0xFF) shl 8) or
            ((bSum / count).toInt() and 0xFF)
        tintCache.put(artworkPath, argb)
        argb
    }

    /**
     * Blends the extracted tint with the current surface background so foreground text keeps WCAG AA contrast.
     */
    fun safeBackdropColor(tintArgb: Int?, surfaceColor: Color, strength: Float = 0.24f): Color {
        if (tintArgb == null) return surfaceColor
        val tint = Color(tintArgb)
        val s = strength.coerceIn(0f, 0.35f)
        val blended = Color(
            red = surfaceColor.red * (1f - s) + tint.red * s,
            green = surfaceColor.green * (1f - s) + tint.green * s,
            blue = surfaceColor.blue * (1f - s) + tint.blue * s,
            alpha = 1f
        )
        // Guard against extreme luminance flip hurting contrast against theme onSurface
        val lumDiff = abs(blended.luminance() - surfaceColor.luminance())
        return if (lumDiff > 0.22f) surfaceColor else blended
    }

    fun placeholderColors(seedText: String): Pair<Color, Color> {
        val palettes = listOf(
            Color(0xFF1E3A8A) to Color(0xFF0EA5E9),
            Color(0xFF4C1D95) to Color(0xFFEC4899),
            Color(0xFF064E3B) to Color(0xFF10B981),
            Color(0xFF7C2D12) to Color(0xFFF59E0B),
            Color(0xFF831843) to Color(0xFFF43F5E),
            Color(0xFF0F172A) to Color(0xFF38BDF8),
            Color(0xFF312E81) to Color(0xFF8B5CF6),
            Color(0xFF134E4A) to Color(0xFF14B8A6)
        )
        val seed = seedText.ifBlank { "UAO" }.hashCode()
        return palettes[abs(seed) % palettes.size]
    }
}

/**
 * Reusable Coil-backed artwork thumbnail with bounded decoding, memory/disk caching,
 * and deterministic gradient fallback when a track has no embedded/sidecar cover.
 */
@Composable
fun TrackArtworkImage(
    audioPath: String?,
    fallbackSeed: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    artworkPathOverride: String? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    iconSize: Dp = 24.dp,
    targetSizePx: Int = 256
) {
    val context = LocalContext.current
    var resolvedPath by remember(audioPath, artworkPathOverride) {
        mutableStateOf(artworkPathOverride)
    }

    LaunchedEffect(audioPath, artworkPathOverride) {
        resolvedPath = if (!artworkPathOverride.isNullOrBlank() && File(artworkPathOverride).exists()) {
            artworkPathOverride
        } else {
            TrackArtworkCache.resolveArtworkPath(context, audioPath)
        }
    }

    val (c1, c2) = remember(fallbackSeed) { TrackArtworkCache.placeholderColors(fallbackSeed) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(c1, c2))),
        contentAlignment = Alignment.Center
    ) {
        val modelPath = resolvedPath
        if (!modelPath.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(File(modelPath))
                    .size(targetSizePx.coerceIn(64, 1024))
                    .crossfade(180)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = contentDescription,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
fun TrackArtworkImage(
    track: AudioTrackItem?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    artworkPathOverride: String? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    iconSize: Dp = 24.dp,
    targetSizePx: Int = 256
) {
    TrackArtworkImage(
        audioPath = track?.filePath,
        fallbackSeed = track?.album?.ifBlank { track.artist.ifBlank { track.displayName } } ?: "UAO",
        contentDescription = contentDescription,
        modifier = modifier,
        artworkPathOverride = artworkPathOverride,
        shape = shape,
        iconSize = iconSize,
        targetSizePx = targetSizePx
    )
}
