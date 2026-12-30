package com.example.core.intelligence

import com.example.core.models.AudioTrackItem
import java.util.Locale

enum class TrackHealthLevel(val label: String) {
    OPTIMAL("Sain"),
    CAUTION("À optimiser"),
    CRITICAL("Critique"),
    UNANALYZED("À analyser")
}

data class PlatformCompatibility(
    val id: String,
    val label: String,
    val shortLabel: String,
    val targetLufs: Double,
    val maxTruePeakDb: Double,
    val status: TrackHealthLevel,
    val note: String
)

data class TrackHealthSummary(
    val level: TrackHealthLevel,
    val score: Int?, // null when unanalyzed (zero fabricated score)
    val headline: String,
    val actionHint: String,
    val platforms: List<PlatformCompatibility>
)

/**
 * Pure, honest Track Health & Global Platform Compatibility evaluator.
 * Uses strictly measured values stored on [AudioTrackItem] (zero fake metrics).
 */
object TrackHealthBadgeEngine {

    private data class PlatformSpec(
        val id: String,
        val label: String,
        val shortLabel: String,
        val targetLufs: Double,
        val toleranceLu: Double,
        val maxTpDb: Double
    )

    private val globalPlatforms = listOf(
        PlatformSpec("spotify", "Spotify", "Spotify", targetLufs = -14.0, toleranceLu = 2.0, maxTpDb = -1.0),
        PlatformSpec("apple", "Apple Music", "Apple", targetLufs = -16.0, toleranceLu = 2.2, maxTpDb = -1.0),
        PlatformSpec("youtube", "YouTube", "YouTube", targetLufs = -14.0, toleranceLu = 2.2, maxTpDb = -1.0),
        PlatformSpec("soundcloud", "SoundCloud", "SC", targetLufs = -14.0, toleranceLu = 2.5, maxTpDb = -1.0),
        PlatformSpec("club", "Club / DJ", "Club", targetLufs = -9.0, toleranceLu = 2.5, maxTpDb = -0.3),
        PlatformSpec("broadcast", "Radio / Podcast", "Radio", targetLufs = -16.0, toleranceLu = 2.2, maxTpDb = -1.5)
    )

    fun evaluate(track: AudioTrackItem): TrackHealthSummary {
        val lufs = track.lastLufs
        val tp = track.lastTruePeakDb
        val clips = track.lastClippingCount ?: 0L

        if (lufs == null && tp == null) {
            return TrackHealthSummary(
                level = TrackHealthLevel.UNANALYZED,
                score = null,
                headline = "Non analysé",
                actionHint = "Lancez « Analyser » pour calculer la santé et la compatibilité plateformes.",
                platforms = globalPlatforms.map { spec ->
                    PlatformCompatibility(
                        id = spec.id,
                        label = spec.label,
                        shortLabel = spec.shortLabel,
                        targetLufs = spec.targetLufs,
                        maxTruePeakDb = spec.maxTpDb,
                        status = TrackHealthLevel.UNANALYZED,
                        note = "Cible ${"%.0f".format(Locale.US, spec.targetLufs)} LUFS / ${"%.1f".format(Locale.US, spec.maxTpDb)} dBTP"
                    )
                }
            )
        }

        val platformResults = globalPlatforms.map { spec ->
            val tpOver = tp != null && tp > spec.maxTpDb + 0.15
            val tpSevere = tp != null && tp > 0.0
            val lufsDelta = lufs?.let { kotlin.math.abs(it - spec.targetLufs) } ?: 0.0
            val status = when {
                tpSevere || clips > 25L -> TrackHealthLevel.CRITICAL
                tpOver || clips > 0L || (lufs != null && lufsDelta > spec.toleranceLu) -> TrackHealthLevel.CAUTION
                else -> TrackHealthLevel.OPTIMAL
            }
            val note = when {
                tpSevere -> "True Peak ${"%.1f".format(Locale.US, tp ?: 0.0)} dBTP (écrêtage)"
                clips > 0L -> "$clips échantillon(s) clippé(s)"
                tpOver -> "TP ${"%.1f".format(Locale.US, tp ?: 0.0)} > ${"%.1f".format(Locale.US, spec.maxTpDb)} dBTP"
                lufs != null && lufs < spec.targetLufs - spec.toleranceLu ->
                    "Trop faible (${"%.1f".format(Locale.US, lufs)} vs ${"%.0f".format(Locale.US, spec.targetLufs)})"
                lufs != null && lufs > spec.targetLufs + spec.toleranceLu ->
                    "Trop fort (${"%.1f".format(Locale.US, lufs)} vs ${"%.0f".format(Locale.US, spec.targetLufs)})"
                else -> "Compatible (${lufs?.let { "%.1f".format(Locale.US, it) } ?: "—"} LUFS)"
            }
            PlatformCompatibility(
                id = spec.id,
                label = spec.label,
                shortLabel = spec.shortLabel,
                targetLufs = spec.targetLufs,
                maxTruePeakDb = spec.maxTpDb,
                status = status,
                note = note
            )
        }

        var score = 100
        if (tp != null && tp > 0.0) score -= 35
        else if (tp != null && tp > -0.8) score -= 14
        if (clips > 50L) score -= 30
        else if (clips > 0L) score -= 12
        if (lufs != null) {
            val deltaStreaming = kotlin.math.abs(lufs - (-14.0))
            if (deltaStreaming > 6.0) score -= 22
            else if (deltaStreaming > 2.5) score -= 10
        }
        if (track.sampleRate in 1..40000) score -= 10
        val finalScore = score.coerceIn(0, 100)

        val level = when {
            finalScore >= 82 && (tp == null || tp <= -0.3) && clips == 0L -> TrackHealthLevel.OPTIMAL
            finalScore < 55 || (tp != null && tp > 0.0) || clips > 25L -> TrackHealthLevel.CRITICAL
            else -> TrackHealthLevel.CAUTION
        }

        val compatibleCount = platformResults.count { it.status == TrackHealthLevel.OPTIMAL }
        val headline = when (level) {
            TrackHealthLevel.OPTIMAL -> "Sain · $finalScore/100 ($compatibleCount/6 plateformes)"
            TrackHealthLevel.CAUTION -> "À optimiser · $finalScore/100 ($compatibleCount/6 OK)"
            TrackHealthLevel.CRITICAL -> "Critique · $finalScore/100"
            TrackHealthLevel.UNANALYZED -> "Non analysé"
        }

        val actionHint = when {
            tp != null && tp > 0.0 -> "True Peak au-dessus de 0 dBTP — lancer Master V9 (plafond -1.0 dBTP)."
            clips > 0L -> "$clips clip(s) détecté(s) — lancer Cleaning (De-Clip) avant export."
            lufs != null && lufs < -18.5 -> "Volume bas (${"%.1f".format(Locale.US, lufs)} LUFS) — normalisation Master conseillée."
            lufs != null && lufs > -9.0 -> "Volume très dense (${"%.1f".format(Locale.US, lufs)} LUFS) — dynamique réduite pour streaming."
            compatibleCount >= 4 -> "Prêt pour publication sur les plateformes majeures."
            else -> "Ajustez LUFS / True Peak selon votre plateforme cible."
        }

        return TrackHealthSummary(
            level = level,
            score = finalScore,
            headline = headline,
            actionHint = actionHint,
            platforms = platformResults
        )
    }
}
