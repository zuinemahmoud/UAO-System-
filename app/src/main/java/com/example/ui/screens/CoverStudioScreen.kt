package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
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
 * Cover Studio (Phase 1):
 * - Zero-permission Android Photo Picker import
 * - Live crop/zoom preview
 * - Title / Artist / Subtitle / Signature overlay
 * - High-resolution square PNG export to UAO-DATA/OUTPUT/ (originals untouched!)
 */
@Composable
fun CoverStudioScreen(
    track: AudioTrackItem?,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var title by remember(track?.id) { mutableStateOf(track?.displayName?.substringBeforeLast('.') ?: "My Track") }
    var artist by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    var signature by remember { mutableStateOf("UAO System") }
    var zoom by remember { mutableFloatStateOf(1.0f) }
    var lastExported by remember { mutableStateOf<File?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (bmp != null) {
                sourceBitmap = bmp
                onMessage("Artwork loaded (${bmp.width}×${bmp.height})")
            } else {
                onMessage("Could not decode selected image")
            }
        }
    }

    val previewBitmap = remember(sourceBitmap, title, artist, subtitle, signature, zoom) {
        renderCoverBitmap(sourceBitmap, 512, title, artist, subtitle, signature, zoom)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "25 · Cover Studio",
            subtitle = "ZERO-PERMISSION PHOTO PICKER · CROP · TYPOGRAPHY · PNG EXPORT",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Image(
                    bitmap = previewBitmap.asImageBitmap(),
                    contentDescription = "Cover art preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                )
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
                            scope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        val hiRes = renderCoverBitmap(sourceBitmap, 1080, title, artist, subtitle, signature, zoom)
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
                                            hiRes.recycle()
                                        }
                                    }
                                    lastExported = saved
                                    onMessage("Exported cover PNG → ${saved.name}")
                                } catch (e: Exception) {
                                    onMessage("Cover export failed: ${e.message ?: "Error"}")
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("cover_export_png_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export 1080px")
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zoom / Crop: ${"%.2f".format(zoom)}×", style = MaterialTheme.typography.labelSmall)
                    Slider(value = zoom, onValueChange = { zoom = it }, valueRange = 1.0f..2.2f)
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

private fun renderCoverBitmap(
    source: Bitmap?,
    sizePx: Int,
    title: String,
    artist: String,
    subtitle: String,
    signature: String,
    zoom: Float
): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    if (source != null) {
        val minSide = minOf(source.width, source.height).toFloat()
        val cropSide = (minSide / zoom.coerceIn(1f, 3f)).toInt().coerceAtLeast(1)
        val left = ((source.width - cropSide) / 2).coerceAtLeast(0)
        val top = ((source.height - cropSide) / 2).coerceAtLeast(0)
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

    // Subtle bottom readability scrim
    val scrim = Paint().apply {
        shader = LinearGradient(
            0f, sizePx * 0.45f, 0f, sizePx.toFloat(),
            Color.TRANSPARENT,
            Color.argb(210, 0, 0, 0),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, sizePx * 0.45f, sizePx.toFloat(), sizePx.toFloat(), scrim)

    val pad = sizePx * 0.08f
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
        color = Color.argb(190, 45, 212, 191)
        textSize = sizePx * 0.032f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    var y = sizePx - pad
    if (signature.isNotBlank()) {
        canvas.drawText(signature.take(40), pad, y, sigPaint)
        y -= sizePx * 0.06f
    }
    if (subtitle.isNotBlank()) {
        canvas.drawText(subtitle.take(44), pad, y, subPaint)
        y -= sizePx * 0.065f
    }
    if (artist.isNotBlank()) {
        canvas.drawText(artist.take(36), pad, y, subPaint)
        y -= sizePx * 0.085f
    }
    if (title.isNotBlank()) {
        canvas.drawText(title.take(28), pad, y, titlePaint)
    }
    return bmp
}
