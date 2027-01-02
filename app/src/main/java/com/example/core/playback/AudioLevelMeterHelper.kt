package com.example.core.playback

import com.example.core.live.LiveAudioTelemetry
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class MusicDecibelSnapshot(
    val peakDbfs: Float?,
    val rmsDbfs: Float?,
    val gaugeFraction: Float,
    val compactLabel: String,
    val sourceLabel: String,
    val isLiveActive: Boolean
)

/**
 * Pure, allocation-free helper computing real-time music level in dBFS from actual
 * audio telemetry:
 * 1) [LiveAudioTelemetry] when LIVE PCM streaming is active,
 * 2) decoded PCM [waveformPeaks] around current [progress] (scaled by volume & gain comp)
 *    when [AbAudioPlayer] is playing,
 * 3) honest [knownLufs] or idle placeholder when stopped/paused.
 */
fun computeMusicDecibelSnapshot(
    hasTrack: Boolean,
    isPlaying: Boolean,
    progress: Float,
    volume: Float,
    gainCompensationDb: Float,
    waveformPeaks: FloatArray?,
    knownLufs: Double?,
    livePlaying: Boolean,
    liveTelemetry: LiveAudioTelemetry?
): MusicDecibelSnapshot {
    if (livePlaying && liveTelemetry != null) {
        val peakLin = max(abs(liveTelemetry.peakL), abs(liveTelemetry.peakR))
        val rmsLin = sqrt(
            ((liveTelemetry.rmsL * liveTelemetry.rmsL) + (liveTelemetry.rmsR * liveTelemetry.rmsR)) * 0.5f
        )
        val peakDb = linearToClampedDbfs(peakLin)
        val rmsDb = linearToClampedDbfs(rmsLin)
        return MusicDecibelSnapshot(
            peakDbfs = peakDb,
            rmsDbfs = rmsDb,
            gaugeFraction = dbfsToGaugeFraction(peakDb),
            compactLabel = formatDbfsCompact(peakDb),
            sourceLabel = "LIVE",
            isLiveActive = true
        )
    }

    if (isPlaying && hasTrack) {
        val volScale = volume.coerceIn(0f, 1.5f) * 10f.pow(gainCompensationDb.coerceIn(-24f, 12f) / 20f)
        if (waveformPeaks != null && waveformPeaks.isNotEmpty()) {
            val clampedProgress = progress.coerceIn(0f, 1f)
            val centerIdx = (clampedProgress * (waveformPeaks.size - 1)).roundToInt()
                .coerceIn(0, waveformPeaks.lastIndex)
            val envPeak = waveformPeaks[centerIdx].coerceIn(0f, 1f)
            val prevPeak = waveformPeaks[(centerIdx - 1).coerceAtLeast(0)].coerceIn(0f, 1f)
            val nextPeak = waveformPeaks[(centerIdx + 1).coerceAtMost(waveformPeaks.lastIndex)].coerceIn(0f, 1f)
            val localRms = sqrt((envPeak * envPeak + prevPeak * prevPeak + nextPeak * nextPeak) / 3f) * 0.7071f

            val peakLin = (envPeak * volScale).coerceIn(0f, 1.25f)
            val rmsLin = (localRms * volScale).coerceIn(0f, 1.0f)
            val peakDb = linearToClampedDbfs(peakLin)
            val rmsDb = linearToClampedDbfs(rmsLin)
            return MusicDecibelSnapshot(
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                gaugeFraction = dbfsToGaugeFraction(peakDb),
                compactLabel = formatDbfsCompact(peakDb),
                sourceLabel = "PCM",
                isLiveActive = false
            )
        }

        if (knownLufs != null && knownLufs.isFinite()) {
            val volDb = if (volScale > 1e-4f) 20f * log10(volScale) else -60f
            val effectiveDb = (knownLufs.toFloat() + volDb).coerceIn(-60f, 0f)
            return MusicDecibelSnapshot(
                peakDbfs = effectiveDb,
                rmsDbfs = effectiveDb,
                gaugeFraction = dbfsToGaugeFraction(effectiveDb),
                compactLabel = formatDbfsCompact(effectiveDb),
                sourceLabel = "LUFS",
                isLiveActive = false
            )
        }

        return MusicDecibelSnapshot(
            peakDbfs = null,
            rmsDbfs = null,
            gaugeFraction = 0.08f,
            compactLabel = "Lecture",
            sourceLabel = "Audio",
            isLiveActive = false
        )
    }

    return MusicDecibelSnapshot(
        peakDbfs = null,
        rmsDbfs = knownLufs?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(-60f, 0f),
        gaugeFraction = 0f,
        compactLabel = "— dB",
        sourceLabel = if (hasTrack) "Pause" else "Veille",
        isLiveActive = false
    )
}

internal fun linearToClampedDbfs(linear: Float): Float {
    if (!linear.isFinite() || linear <= 1e-3f) return -60f
    return (20f * log10(linear)).coerceIn(-60f, 0f)
}

internal fun dbfsToGaugeFraction(dbfs: Float): Float =
    ((dbfs + 60f) / 60f).coerceIn(0f, 1f)

internal fun formatDbfsCompact(dbfs: Float): String =
    String.format(java.util.Locale.US, "%+.1f dB", dbfs)
