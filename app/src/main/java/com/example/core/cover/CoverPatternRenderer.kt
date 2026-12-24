package com.example.core.cover

import android.graphics.*
import com.example.core.models.AudioTrackItem
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

object CoverPatternRenderer {

    fun generateCoherentRandom(current: CoverProjectState): CoverProjectState {
        val rng = Random(System.currentTimeMillis())
        val pal = CoverProjectStore.curatedPalettes.random(rng)
        val pat = CoverPatternType.entries.random(rng)
        return current.copy(
            patternType = pat,
            primaryColorArgb = pal.primaryArgb,
            secondaryColorArgb = pal.secondaryArgb,
            accentColorArgb = pal.accentArgb,
            textColorArgb = pal.textArgb,
            patternOpacity = 0.4f + rng.nextFloat() * 0.5f,
            patternScale = 0.7f + rng.nextFloat() * 1.1f,
            patternRotationDeg = (rng.nextFloat() * 90f) - 45f,
            patternTileCount = rng.nextInt(3, 12),
            patternOffsetX = 0f,
            patternOffsetY = 0f
        )
    }

    fun suggestSmartCover(
        current: CoverProjectState,
        track: AudioTrackItem?,
        safBackgrounds: List<CoverSafAssetEntry>,
        safStickers: List<CoverSafAssetEntry>
    ): CoverProjectState {
        val genre = track?.genre.orEmpty().lowercase()
        val pal = when {
            "electro" in genre || "techno" in genre -> CoverProjectStore.curatedPalettes[0]
            "rock" in genre || "metal" in genre || "hip" in genre -> CoverProjectStore.curatedPalettes[1]
            "acoustic" in genre || "jazz" in genre -> CoverProjectStore.curatedPalettes[2]
            else -> CoverProjectStore.curatedPalettes[3]
        }
        val pat = when {
            "vinyl" in genre || "classic" in genre -> CoverPatternType.VINYL_RINGS
            "electro" in genre -> CoverPatternType.WAVEFORM_LINES
            else -> CoverPatternType.RADIAL_BURST
        }
        val bg = safBackgrounds.firstOrNull()?.uriString ?: current.backgroundUri
        return current.copy(
            backgroundUri = bg,
            patternType = pat,
            primaryColorArgb = pal.primaryArgb,
            secondaryColorArgb = pal.secondaryArgb,
            accentColorArgb = pal.accentArgb,
            textColorArgb = pal.textArgb,
            patternOpacity = 0.72f
        )
    }

    fun renderFullProject(
        state: CoverProjectState,
        sizePx: Int,
        sourceBitmap: Bitmap?,
        stickerBitmaps: Map<String, Bitmap>
    ): Bitmap {
        val safeSize = sizePx.coerceIn(64, 2048)
        val out = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Base gradient background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, safeSize.toFloat(), safeSize.toFloat(),
                state.primaryColorArgb, state.secondaryColorArgb,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, safeSize.toFloat(), safeSize.toFloat(), bgPaint)

        // Optional source image
        if (sourceBitmap != null && !sourceBitmap.isRecycled) {
            val srcW = sourceBitmap.width.toFloat().coerceAtLeast(1f)
            val srcH = sourceBitmap.height.toFloat().coerceAtLeast(1f)
            val baseScale = maxOf(safeSize / srcW, safeSize / srcH) * state.zoom.coerceIn(0.2f, 5f)
            val dx = (safeSize - srcW * baseScale) / 2f + state.panX * safeSize
            val dy = (safeSize - srcH * baseScale) / 2f + state.panY * safeSize
            val m = Matrix().apply {
                postScale(baseScale, baseScale)
                postTranslate(dx, dy)
            }
            canvas.drawBitmap(sourceBitmap, m, Paint(Paint.FILTER_BITMAP_FLAG))
        }

        // Procedural pattern overlay
        val patPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = state.accentColorArgb
            alpha = (state.patternOpacity.coerceIn(0f, 1f) * 255).toInt()
            style = Paint.Style.STROKE
            strokeWidth = (safeSize * 0.008f).coerceAtLeast(2f)
        }
        canvas.save()
        canvas.translate(
            safeSize / 2f + state.patternOffsetX * safeSize,
            safeSize / 2f + state.patternOffsetY * safeSize
        )
        canvas.rotate(state.patternRotationDeg)
        val s = state.patternScale.coerceIn(0.3f, 3f)
        canvas.scale(s, s)
        val count = state.patternTileCount.coerceIn(2, 20)
        val half = safeSize / 2f

        when (state.patternType) {
            CoverPatternType.GRADIENT_MESH -> {
                patPaint.style = Paint.Style.FILL
                patPaint.alpha = (state.patternOpacity.coerceIn(0f, 1f) * 80).toInt()
                canvas.drawCircle(-half * 0.4f, -half * 0.3f, half * 0.65f, patPaint)
                canvas.drawCircle(half * 0.45f, half * 0.35f, half * 0.5f, patPaint)
            }
            CoverPatternType.VINYL_RINGS -> {
                for (i in 1..count) {
                    canvas.drawCircle(0f, 0f, half * (i.toFloat() / count), patPaint)
                }
            }
            CoverPatternType.WAVEFORM_LINES -> {
                val path = Path()
                val step = (safeSize.toFloat() / (count * 4))
                for (row in 0 until count) {
                    val yBase = -half + (row + 0.5f) * (safeSize.toFloat() / count)
                    path.reset()
                    var x = -half
                    var idx = 0
                    while (x <= half) {
                        val y = yBase + sin((idx + row) * 0.7f) * (half * 0.08f)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        x += step
                        idx++
                    }
                    canvas.drawPath(path, patPaint)
                }
            }
            CoverPatternType.GEOMETRIC_GRID -> {
                val step = safeSize.toFloat() / count
                for (i in 0..count) {
                    val p = -half + i * step
                    canvas.drawLine(p, -half, p, half, patPaint)
                    canvas.drawLine(-half, p, half, p, patPaint)
                }
            }
            CoverPatternType.DIAGONAL_STRIPES -> {
                val step = safeSize.toFloat() / count
                for (i in -count..count) {
                    val x = i * step
                    canvas.drawLine(x - half, -half, x + half, half, patPaint)
                }
            }
            CoverPatternType.RADIAL_BURST -> {
                for (i in 0 until count * 2) {
                    val angle = (i * Math.PI) / count
                    canvas.drawLine(
                        0f, 0f,
                        (cos(angle) * half * 1.4f).toFloat(),
                        (sin(angle) * half * 1.4f).toFloat(),
                        patPaint
                    )
                }
            }
        }
        canvas.restore()

        // Sticker layers
        state.stickers.forEach { st ->
            val bmp = stickerBitmaps[st.id] ?: stickerBitmaps[st.uriString]
            if (bmp != null && !bmp.isRecycled) {
                val targetDim = min(safeSize, safeSize) * st.scale.coerceIn(0.05f, 1.5f)
                val sc = targetDim / maxOf(bmp.width, bmp.height).coerceAtLeast(1)
                canvas.save()
                canvas.translate(
                    safeSize / 2f + st.offsetX * safeSize,
                    safeSize / 2f + st.offsetY * safeSize
                )
                canvas.rotate(st.rotationDeg)
                canvas.scale(sc, sc)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (st.alpha.coerceIn(0f, 1f) * 255).toInt()
                }
                canvas.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, paint)
                canvas.restore()
            }
        }

        // Bottom scrim + typography
        val scrimPaint = Paint().apply {
            shader = LinearGradient(
                0f, safeSize * 0.55f, 0f, safeSize.toFloat(),
                Color.TRANSPARENT, Color.argb(175, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, safeSize * 0.55f, safeSize.toFloat(), safeSize.toFloat(), scrimPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = state.textColorArgb
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = safeSize * 0.082f
        }
        val pad = safeSize * 0.07f
        canvas.drawText(state.title.ifBlank { "UAO" }.take(28), pad, safeSize - pad * 1.9f, textPaint)

        if (state.artist.isNotBlank()) {
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textPaint.textSize = safeSize * 0.048f
            textPaint.alpha = 225
            canvas.drawText(state.artist.take(32), pad, safeSize - pad * 1.1f, textPaint)
        }
        if (state.subtitle.isNotBlank() || state.signature.isNotBlank()) {
            textPaint.textSize = safeSize * 0.032f
            textPaint.alpha = 185
            val sub = listOf(state.subtitle, state.signature).filter { it.isNotBlank() }.joinToString(" · ")
            canvas.drawText(sub.take(40), pad, safeSize - pad * 0.5f, textPaint)
        }
        return out
    }
}
