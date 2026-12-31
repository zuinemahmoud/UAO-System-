package com.example.core.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bounded-memory high-resolution audio waveform snapshot.
 * Holds real per-bin peak amplitudes [0..1] and optional real RMS amplitudes [0..1].
 * [rms] is intentionally null when only peak data is available (never fabricated).
 */
data class HighResWaveformData(
    val peaks: FloatArray,
    val rms: FloatArray? = null,
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val totalFrames: Long = 0L,
    val durationMs: Long = 0L
) {
    val binCount: Int get() = peaks.size

    fun peakInRange(startFrac: Float, endFrac: Float): Float {
        if (peaks.isEmpty()) return 0f
        val range = binRange(startFrac, endFrac)
        var maxPeak = 0f
        for (i in range) {
            if (peaks[i] > maxPeak) maxPeak = peaks[i]
        }
        return maxPeak.coerceIn(0f, 1f)
    }

    fun peakDbInRange(startFrac: Float, endFrac: Float): Double? {
        if (peaks.isEmpty()) return null
        val p = peakInRange(startFrac, endFrac)
        return amplitudeToDb(p)
    }

    fun rmsDbInRange(startFrac: Float, endFrac: Float): Double? {
        val r = rms ?: return null
        if (r.isEmpty()) return null
        val range = binRange(startFrac, endFrac)
        var sumSq = 0.0
        var count = 0
        for (i in range) {
            val v = r[i].toDouble()
            sumSq += v * v
            count++
        }
        if (count == 0) return null
        return amplitudeToDb(sqrt(sumSq / count).toFloat())
    }

    fun clipBinCountInRange(
        startFrac: Float,
        endFrac: Float,
        threshold: Float = CLIP_THRESHOLD
    ): Int {
        if (peaks.isEmpty()) return 0
        val range = binRange(startFrac, endFrac)
        var count = 0
        for (i in range) {
            if (peaks[i] >= threshold) count++
        }
        return count
    }

    private fun binRange(startFrac: Float, endFrac: Float): IntRange {
        val last = peaks.lastIndex
        val s = (startFrac.coerceIn(0f, 1f) * last).toInt().coerceIn(0, last)
        val e = (endFrac.coerceIn(0f, 1f) * last).toInt().coerceIn(s, last)
        return s..e
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HighResWaveformData) return false
        return sampleRate == other.sampleRate &&
            channels == other.channels &&
            totalFrames == other.totalFrames &&
            durationMs == other.durationMs &&
            peaks.contentEquals(other.peaks) &&
            (rms === other.rms || (rms != null && other.rms != null && rms.contentEquals(other.rms)))
    }

    override fun hashCode(): Int {
        var result = peaks.contentHashCode()
        result = 31 * result + (rms?.contentHashCode() ?: 0)
        result = 31 * result + sampleRate
        result = 31 * result + channels
        result = 31 * result + totalFrames.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }

    companion object {
        const val CLIP_THRESHOLD = 0.985f

        /** Wraps legacy peak-only data without fabricating RMS values. */
        fun fromPeaksOnly(peaks: List<Float>, durationMs: Long = 0L): HighResWaveformData {
            val arr = FloatArray(peaks.size) { idx -> peaks[idx].coerceIn(0f, 1f) }
            return HighResWaveformData(
                peaks = arr,
                rms = null,
                durationMs = durationMs.coerceAtLeast(0L)
            )
        }

        fun amplitudeToDb(amplitude: Float): Double {
            val clamped = amplitude.coerceIn(0f, 1f)
            if (clamped <= 1e-5f) return -96.0
            return (20.0 * log10(clamped.toDouble())).coerceAtLeast(-96.0)
        }
    }
}

/**
 * Visible horizontal viewport within the full audio track [0f..1f].
 */
data class WaveformViewport(
    val startFrac: Float = 0f,
    val endFrac: Float = 1f
) {
    val span: Float get() = (endFrac - startFrac).coerceIn(MIN_SPAN, 1f)
    val zoomFactor: Float get() = (1f / span).coerceIn(1f, MAX_ZOOM)

    fun normalized(minSpan: Float = MIN_SPAN): WaveformViewport {
        val clampedSpan = (endFrac - startFrac).coerceIn(minSpan.coerceIn(0.01f, 1f), 1f)
        val s = startFrac.coerceIn(0f, 1f - clampedSpan)
        return WaveformViewport(s, s + clampedSpan)
    }

    /**
     * Zooms in (factor > 1) or out (factor < 1) while keeping [anchorFrac] visually anchored.
     */
    fun zoomAround(
        anchorFrac: Float,
        factor: Float,
        minSpan: Float = MIN_SPAN
    ): WaveformViewport {
        val safeFactor = if (factor.isFinite() && factor > 0.05f) factor else 1f
        val cur = normalized(minSpan)
        val anchor = anchorFrac.coerceIn(0f, 1f)
        val relAnchor = ((anchor - cur.startFrac) / cur.span).coerceIn(0f, 1f)
        val newSpan = (cur.span / safeFactor).coerceIn(minSpan.coerceIn(0.01f, 1f), 1f)
        val newStart = (anchor - relAnchor * newSpan).coerceIn(0f, 1f - newSpan)
        return WaveformViewport(newStart, newStart + newSpan)
    }

    /** Shifts the viewport horizontally by [deltaFrac] while clamping inside [0f..1f]. */
    fun panByFraction(deltaFrac: Float): WaveformViewport {
        val cur = normalized()
        val s = (cur.startFrac + deltaFrac).coerceIn(0f, 1f - cur.span)
        return WaveformViewport(s, s + cur.span)
    }

    /** Fits the viewport around [rangeStart..rangeEnd] with optional relative padding. */
    fun fitToRange(
        rangeStart: Float,
        rangeEnd: Float,
        paddingFraction: Float = 0.08f,
        minSpan: Float = MIN_SPAN
    ): WaveformViewport {
        val lo = minOf(rangeStart, rangeEnd).coerceIn(0f, 1f)
        val hi = maxOf(rangeStart, rangeEnd).coerceIn(lo, 1f)
        val rawSpan = (hi - lo).coerceAtLeast(minSpan * 0.5f)
        val pad = rawSpan * paddingFraction.coerceIn(0f, 0.4f)
        val targetSpan = (rawSpan + pad * 2f).coerceIn(minSpan.coerceIn(0.01f, 1f), 1f)
        val center = (lo + hi) * 0.5f
        val s = (center - targetSpan * 0.5f).coerceIn(0f, 1f - targetSpan)
        return WaveformViewport(s, s + targetSpan)
    }

    fun toScreenX(frac: Float, widthPx: Float): Float {
        if (widthPx <= 0f) return 0f
        return ((frac - startFrac) / span) * widthPx
    }

    fun fromScreenX(xPx: Float, widthPx: Float): Float {
        if (widthPx <= 0f) return startFrac
        return (startFrac + (xPx / widthPx).coerceIn(0f, 1f) * span).coerceIn(0f, 1f)
    }

    companion object {
        const val MAX_ZOOM = 32f
        const val MIN_SPAN = 1f / MAX_ZOOM
        val FULL = WaveformViewport(0f, 1f)
    }
}

/**
 * Selected region within the full audio track [0f..1f].
 */
data class WaveformRegion(
    val startFrac: Float = 0f,
    val endFrac: Float = 1f
) {
    val span: Float get() = (endFrac - startFrac).coerceIn(0f, 1f)
    val isFullTrack: Boolean get() = startFrac <= 0.002f && endFrac >= 0.998f

    fun durationMs(totalDurationMs: Long): Long =
        (span * totalDurationMs.coerceAtLeast(0L)).toLong()

    fun clamped(minSpan: Float = 0.005f): WaveformRegion {
        val safeMin = minSpan.coerceIn(0.001f, 0.5f)
        var s = minOf(startFrac, endFrac).coerceIn(0f, 1f - safeMin)
        var e = maxOf(startFrac, endFrac).coerceIn(s + safeMin, 1f)
        if (e - s < safeMin) {
            e = (s + safeMin).coerceAtMost(1f)
            s = (e - safeMin).coerceAtLeast(0f)
        }
        return WaveformRegion(s, e)
    }

    companion object {
        val FULL = WaveformRegion(0f, 1f)
    }
}

/**
 * Formats a timestamp in milliseconds for the waveform timeline ruler and readouts.
 * Example: 83420ms -> "1:23.4" (or "1:23" when [showTenths] is false).
 */
fun formatWaveformTimestamp(ms: Long, showTenths: Boolean = true): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val tenths = ((safe % 1000L) / 100L).toInt()
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L && showTenths -> String.format(Locale.US, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
        hours > 0L -> String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        showTenths -> String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
        else -> String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Computes evenly spaced human-friendly tick positions (as track fractions [0f..1f])
 * for the active [viewport] and [totalDurationMs].
 */
fun computeRulerTickFractions(
    viewport: WaveformViewport,
    totalDurationMs: Long,
    targetTicks: Int = 6
): List<Float> {
    val vp = viewport.normalized()
    if (totalDurationMs <= 0L) {
        val count = targetTicks.coerceIn(2, 10)
        return List(count) { i -> vp.startFrac + vp.span * (i.toFloat() / (count - 1).toFloat()) }
    }
    val visibleMs = (vp.span * totalDurationMs).coerceAtLeast(50f)
    val roughStepMs = visibleMs / targetTicks.coerceIn(2, 10).toFloat()
    val candidates = longArrayOf(
        100L, 200L, 250L, 500L,
        1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 30_000L,
        60_000L, 120_000L, 300_000L, 600_000L
    )
    val stepMs = candidates.firstOrNull { it >= roughStepMs } ?: candidates.last()
    val startMs = vp.startFrac * totalDurationMs
    val endMs = vp.endFrac * totalDurationMs
    val firstTickMs = (ceil(startMs / stepMs) * stepMs).toLong()
    val lastTickMs = (floor(endMs / stepMs) * stepMs).toLong()

    val result = mutableListOf<Float>()
    var t = firstTickMs
    var safety = 0
    while (t <= lastTickMs && safety < 32) {
        val frac = (t.toFloat() / totalDurationMs.toFloat()).coerceIn(vp.startFrac, vp.endFrac)
        result.add(frac)
        t += stepMs
        safety++
    }
    return result
}

/**
 * Single-pass streaming high-resolution Peak + RMS extractor for WAV files.
 * Keeps memory strictly bounded regardless of track length and caches recent files.
 */
object HighResWaveformExtractor {
    private const val MAX_CACHE_ENTRIES = 12
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, HighResWaveformData>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HighResWaveformData>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private fun cacheKey(file: File, bins: Int): String =
        "${file.absolutePath}|${file.length()}|${file.lastModified()}|$bins"

    fun clearCache() {
        synchronized(cacheLock) {
            cache.clear()
        }
    }

    suspend fun extractFromWavAsync(
        wavFile: File,
        bins: Int = 1024
    ): HighResWaveformData = withContext(Dispatchers.IO) {
        extractFromWav(wavFile, bins)
    }

    fun extractFromWav(
        wavFile: File,
        bins: Int = 1024
    ): HighResWaveformData {
        val safeBins = bins.coerceIn(64, 2048)
        if (!wavFile.exists() || !wavFile.isFile || wavFile.length() <= 44L) {
            return HighResWaveformData(FloatArray(0), null)
        }
        val key = cacheKey(wavFile, safeBins)
        synchronized(cacheLock) {
            cache[key]?.let { return it }
        }

        val header = WavCodec.readHeader(wavFile)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val sampleRate = header.sampleRate.coerceAtLeast(1)
        val durationMs = ((totalFrames * 1000L) / sampleRate).coerceAtLeast(0L)
        val framesPerBin = max(1.0, totalFrames.toDouble() / safeBins.toDouble())

        val peaks = FloatArray(safeBins)
        val sumSq = DoubleArray(safeBins)
        val counts = IntArray(safeBins)

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { h, data, framesRead, frameOffset ->
            val ch = h.channels.coerceAtLeast(1)
            for (f in 0 until framesRead) {
                val idx = ((frameOffset + f).toDouble() / framesPerBin).toInt().coerceIn(0, safeBins - 1)
                var maxAbs = 0.0
                var frameEnergy = 0.0
                val base = f * ch
                for (c in 0 until ch) {
                    val sample = data[base + c]
                    val a = abs(sample)
                    if (a > maxAbs) maxAbs = a
                    frameEnergy += sample * sample
                }
                val peakFloat = maxAbs.toFloat().coerceIn(0f, 1f)
                if (peakFloat > peaks[idx]) peaks[idx] = peakFloat
                sumSq[idx] += frameEnergy / ch.toDouble()
                counts[idx]++
            }
            true
        }

        val rms = FloatArray(safeBins) { i ->
            val n = counts[i]
            if (n > 0) sqrt(sumSq[i] / n.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
        }

        val result = HighResWaveformData(
            peaks = peaks,
            rms = rms,
            sampleRate = sampleRate,
            channels = header.channels,
            totalFrames = totalFrames,
            durationMs = durationMs
        )
        synchronized(cacheLock) {
            cache[key] = result
        }
        return result
    }
}
