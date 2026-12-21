package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.models.AudioTrackItem
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Cover Studio (V4.3 hardened for 4 GB RAM devices):
 * - Zero-permission Android Photo Picker import
 * - Safe 2-pass Bitmap decoding (`inJustDecodeBounds` + power-of-2 `inSampleSize`, max 1600 px)
 * - Built-in Android SDK API-24 EXIF orientation handling (90°/180°/270°/flip)
 * - Proper Bitmap recycling on replace & dispose (prevents OOM & native leaks)
 * - Off-UI-thread preview rendering with synchronized snapshot lock for export
 * - Crop/Zoom + Pan X/Y + auto-shrink typography + atomic PNG export to UAO-DATA/OUTPUT/
 */
@Composable
fun CoverStudioScreen(
    track: AudioTrackItem?,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    defaultProfile: com.example.core.models.ArtistProfile? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmapLock = remember { Any() }

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var title by remember(track?.id) { mutableStateOf(track?.displayName?.substringBeforeLast('.') ?: "My Track") }
    var artist by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    var signature by remember { mutableStateOf("UAO System") }
    var zoom by remember { mutableFloatStateOf(1.0f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var lastExported by remember { mutableStateOf<File?>(null) }
    var exporting by remember { mutableStateOf(false) }

    // Recycle all owned bitmaps when leaving screen
    DisposableEffect(Unit) {
        onDispose {
            synchronized(bitmapLock) {
                sourceBitmap?.takeIf { !it.isRecycled }?.recycle()
                sourceBitmap = null
                previewBitmap?.takeIf { !it.isRecycled }?.recycle()
                previewBitmap = null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                decodeSafeSampledExifBitmap(context, uri, maxDimensionPx = 1600)
            }
            if (bmp != null) {
                synchronized(bitmapLock) {
                    val old = sourceBitmap
                    sourceBitmap = bmp
                    if (old != null && old !== bmp && !old.isRecycled) old.recycle()
                }
                panX = 0f
                panY = 0f
                onMessage("Artwork loaded safely (${bmp.width}×${bmp.height})")
            } else {
                onMessage("Could not decode selected image")
            }
        }
    }

    // Off-UI-thread preview rendering with old bitmap recycling
    LaunchedEffect(sourceBitmap, title, artist, subtitle, signature, zoom, panX, panY) {
        val next = withContext(Dispatchers.Default) {
            synchronized(bitmapLock) {
                val src = sourceBitmap?.takeIf { !it.isRecycled }
                renderCoverBitmap(src, 512, title, artist, subtitle, signature, zoom, panX, panY)
            }
        }
        val old = previewBitmap
        previewBitmap = next
        if (old != null && old !== next && !old.isRecycled) old.recycle()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "25 · Cover Studio",
            subtitle = "SAFE EXIF IMPORT · CROP/PAN · AUTO-FIT TYPOGRAPHY · PNG EXPORT",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                val bmp = previewBitmap?.takeIf { !it.isRecycled }
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Cover art preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.weight(1f).testTag("cover_pick_image_button")
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Artwork")
                    }
                    Button(
                        onClick = {
                            if (exporting) return@Button
                            exporting = true
                            scope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        val hiRes = synchronized(bitmapLock) {
                                            val src = sourceBitmap?.takeIf { !it.isRecycled }
                                            renderCoverBitmap(src, 1080, title, artist, subtitle, signature, zoom, panX, panY)
                                        }
                                        val out = storage.createUniqueOutputFile("cover_${PathSecurity.sanitizeBaseName(title)}.png")
                                        val tmp = storage.createTempFile("cover_tmp", "png")
                                        try {
                                            FileOutputStream(tmp).use { fos ->
                                                hiRes.compress(Bitmap.CompressFormat.PNG, 95, fos)
                                                fos.flush()
                                            }
                                            PathSecurity.atomicCommit(tmp, out, storage.dataRoot)
                                            out
                                        } finally {
                                            tmp.delete()
                                            if (!hiRes.isRecycled) hiRes.recycle()
                                        }
                                    }
                                    lastExported = saved
                                    onMessage("Exported cover PNG → ${saved.name}")
                                } catch (e: Exception) {
                                    onMessage("Cover export failed: ${e.message ?: "Error"}")
                                } finally {
                                    exporting = false
                                }
                            }
                        },
                        enabled = !exporting,
                        modifier = Modifier.weight(1f).testTag("cover_export_png_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (exporting) "Exporting…" else "Export 1080px")
                    }
                }
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Cover Studio",
                    onRunAuto = {
                        val (t, a, s) = com.example.core.autopilot.ContextualAutoEngine.suggestCoverFields(
                            track, title, artist, defaultProfile
                        )
                        title = t
                        artist = a
                        subtitle = s
                        onMessage("Auto typography proposed (existing artwork preserved untouched)")
                    }
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zoom / Crop: ${"%.2f".format(zoom)}×", style = MaterialTheme.typography.labelSmall)
                    Slider(value = zoom, onValueChange = { zoom = it }, valueRange = 1.0f..2.5f)
                    if (sourceBitmap != null && zoom > 1.01f) {
                        Text("Pan X / Y", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Slider(value = panX, onValueChange = { panX = it }, valueRange = -1f..1f, modifier = Modifier.weight(1f))
                            Slider(value = panY, onValueChange = { panY = it }, valueRange = -1f..1f, modifier = Modifier.weight(1f))
                        }
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = artist, onValueChange = { artist = it }, label = { Text("Artist") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = subtitle, onValueChange = { subtitle = it }, label = { Text("Subtitle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = signature, onValueChange = { signature = it }, label = { Text("Signature / Footer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
            lastExported?.let { f ->
                item {
                    Text("Saved: UAO-DATA/OUTPUT/${f.name}", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                }
            }
        }
    }
}

/**
 * Pure helper exposed for unit/Robolectric testing: computes power-of-2 `inSampleSize`
 * so the decoded bitmap never blows up RAM on 4 GB devices.
 */
internal fun computeSafeSampleSize(srcWidth: Int, srcHeight: Int, maxDimensionPx: Int): Int {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
    var sample = 1
    var w = srcWidth
    var h = srcHeight
    while (maxOf(w, h) / 2 >= maxDimensionPx) {
        sample *= 2
        w /= 2
        h /= 2
    }
    return sample
}

private fun decodeSafeSampledExifBitmap(context: Context, uri: Uri, maxDimensionPx: Int): Bitmap? {
    return try {
        val resolver = context.contentResolver
        // Pass 1: read dimensions only (zero pixel allocation)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Pass 2: read EXIF orientation using built-in API 24 ExifInterface
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        // Pass 3: decode downsampled bitmap safely
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeSafeSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        applyExifOrientation(raw, orientation)
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    return try {
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        rotated
    } catch (_: OutOfMemoryError) {
        bitmap
    }
}

internal fun renderCoverBitmap(
    source: Bitmap?,
    sizePx: Int,
    title: String,
    artist: String,
    subtitle: String,
    signature: String,
    zoom: Float,
    panX: Float = 0f,
    panY: Float = 0f
): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    if (source != null && !source.isRecycled) {
        val minSide = minOf(source.width, source.height).toFloat()
        val cropSide = (minSide / zoom.coerceIn(1f, 3f)).toInt().coerceAtLeast(1)
        val maxLeft = (source.width - cropSide).coerceAtLeast(0)
        val maxTop = (source.height - cropSide).coerceAtLeast(0)
        val left = (maxLeft * ((panX.coerceIn(-1f, 1f) + 1f) * 0.5f)).toInt().coerceIn(0, maxLeft)
        val top = (maxTop * ((panY.coerceIn(-1f, 1f) + 1f) * 0.5f)).toInt().coerceIn(0, maxTop)
        val srcRect = Rect(left, top, left + cropSide, top + cropSide)
        val dstRect = Rect(0, 0, sizePx, sizePx)
        canvas.drawBitmap(source, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, sizePx.toFloat(), sizePx.toFloat(),
                intArrayOf(Color.rgb(11, 14, 17), Color.rgb(15, 65, 68), Color.rgb(20, 43, 71)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bgPaint)
    }

    val scrim = Paint().apply {
        shader = LinearGradient(
            0f, sizePx * 0.45f, 0f, sizePx.toFloat(),
            Color.TRANSPARENT,
            Color.argb(215, 0, 0, 0),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, sizePx * 0.45f, sizePx.toFloat(), sizePx.toFloat(), scrim)

    val pad = sizePx * 0.08f
    val maxTextWidth = sizePx - pad * 2f

    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sizePx * 0.085f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 220, 232, 240)
        textSize = sizePx * 0.045f
    }
    val sigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 45, 212, 191)
        textSize = sizePx * 0.032f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun fitTextSize(paint: Paint, text: String, baseSize: Float, minSize: Float) {
        paint.textSize = baseSize
        while (paint.textSize > minSize && paint.measureText(text) > maxTextWidth) {
            paint.textSize -= baseSize * 0.08f
        }
    }

    var y = sizePx - pad
    if (signature.isNotBlank()) {
        fitTextSize(sigPaint, signature, sizePx * 0.032f, sizePx * 0.020f)
        canvas.drawText(signature, pad, y, sigPaint)
        y -= sizePx * 0.06f
    }
    if (subtitle.isNotBlank()) {
        fitTextSize(subPaint, subtitle, sizePx * 0.045f, sizePx * 0.026f)
        canvas.drawText(subtitle, pad, y, subPaint)
        y -= sizePx * 0.065f
    }
    if (artist.isNotBlank()) {
        fitTextSize(subPaint, artist, sizePx * 0.048f, sizePx * 0.028f)
        canvas.drawText(artist, pad, y, subPaint)
        y -= sizePx * 0.085f
    }
    if (title.isNotBlank()) {
        fitTextSize(titlePaint, title, sizePx * 0.085f, sizePx * 0.038f)
        canvas.drawText(title, pad, y, titlePaint)
    }
    return bmp
}
