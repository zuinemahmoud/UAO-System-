package com.example.core.autopilot

import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.models.ExportQualityLevel

enum class CompanionIntent {
    PREPARE_SPOTIFY,
    GENTLE_MASTER,
    CLEAN_AUDIBLE_ONLY,
    CONVERT_BIT_PERFECT_WAV,
    PREPARE_ALBUM,
    EXPLAIN_SKIPPED_CLEAN,
    COMPARE_ORIGINAL,
    RESUME_INTERRUPTED,
    LIST_CAPABILITIES
}

data class CompanionCommand(
    val intent: CompanionIntent,
    val label: String,
    val autopilotPrefs: AutopilotPreferences? = null,
    val openCompare: Boolean = false,
    val resumeJob: Boolean = false,
    val runAlbumBatch: Boolean = false
)

data class CompanionResponse(
    val userPrompt: String,
    val intent: CompanionIntent,
    val replyText: String,
    val command: CompanionCommand? = null,
    val usedCloudAi: Boolean = false
)

/**
 * UAO AI Companion (V5.0):
 * Structured FR/EN command parser and diagnostic explainer.
 * - Operates 100% deterministically on-device (never pretends LiteRT-LM is present).
 * - Never invents DSP parameters directly: maps intents strictly to validated [AutopilotPreferences]
 *   governed by [AutopilotDecisionEngine] and [QualityGuardian].
 */
object UaoAiCompanionEngine {

    fun parseAndRespond(
        rawQuery: String,
        activeTrack: AudioTrackItem? = null,
        latestDin: DinReport? = null,
        hasResumableCheckpoint: Boolean = false
    ): CompanionResponse {
        val q = rawQuery.trim()
        val norm = q.lowercase()
            .replace('é', 'e').replace('è', 'e').replace('ê', 'e')
            .replace('à', 'a').replace('ç', 'c').replace('ù', 'u')

        return when {
            containsAny(norm, "pourquoi", "why", "ignore", "skip", "pas nettoy", "not clean") -> {
                val cleanSkip = latestDin?.skippedSteps?.firstOrNull { it.stepName.contains("Clean", true) }
                val msg = when {
                    cleanSkip != null ->
                        "Cleaning was intentionally skipped on \"${latestDin.sourceFileName}\": ${cleanSkip.reason}"
                    latestDin != null && latestDin.initialDiagnosis.isCleanBalanced ->
                        "\"${latestDin.sourceFileName}\" is already clean and balanced (${"%.1f".format(latestDin.beforeMetrics.lufsIntegrated)} LUFS, 0 clipping, negligible DC). Skipping Clean protects high frequencies and transients."
                    else ->
                        "UAO Autopilot only enables Cleaning when measurable defects exist (DC offset, clipping, sub-rumble, or hum). Clean tracks are left untouched so sound quality is never degraded."
                }
                CompanionResponse(q, CompanionIntent.EXPLAIN_SKIPPED_CLEAN, msg)
            }

            containsAny(norm, "reprend", "resume", "interromp", "checkpoint", "pause") -> {
                val msg = if (hasResumableCheckpoint) {
                    "Found a valid interrupted Autopilot checkpoint in UAO-DATA/TEMP/. Tap Resume to continue safely from the last verified step."
                } else {
                    "No interrupted Autopilot checkpoint is currently pending in UAO-DATA/TEMP/."
                }
                CompanionResponse(
                    q, CompanionIntent.RESUME_INTERRUPTED, msg,
                    command = if (hasResumableCheckpoint) {
                        CompanionCommand(CompanionIntent.RESUME_INTERRUPTED, "Resume Interrupted Job", resumeJob = true)
                    } else null
                )
            }

            containsAny(norm, "compar", "original", "avant", "before", "a/b") -> {
                CompanionResponse(
                    q,
                    CompanionIntent.COMPARE_ORIGINAL,
                    "Ready to open Compare A/B with Loudness-Matched Listening enabled so you can judge the processed version fairly against the untouched original.",
                    command = CompanionCommand(CompanionIntent.COMPARE_ORIGINAL, "Open Compare A/B", openCompare = true)
                )
            }

            containsAny(norm, "album", "batch", "lot", "playlist", "coherent") -> {
                val prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.ALBUM_PREPARE
                )
                CompanionResponse(
                    q,
                    CompanionIntent.PREPARE_ALBUM,
                    "Prepared Album Coherence plan: measures every selected track, computes a balanced median LUFS target, skips tracks that are already clean, and fixes only tracks needing cleanup or level alignment.",
                    command = CompanionCommand(CompanionIntent.PREPARE_ALBUM, "Run Album Auto", autopilotPrefs = prefs, runAlbumBatch = true)
                )
            }

            containsAny(norm, "convert", "wav", "sans modifier", "without modify", "bit-perfect", "bit perfect", "toucher") -> {
                val prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.CONVERT_BIT_PERFECT_WAV,
                    targetExportFormat = ExportFormat.WAV_24,
                    targetExportQuality = ExportQualityLevel.MAXIMUM,
                    preserveSourceSampleRate = true,
                    includeWatermark = false
                )
                CompanionResponse(
                    q,
                    CompanionIntent.CONVERT_BIT_PERFECT_WAV,
                    "Prepared Bit-Perfect WAV plan: skips Clean, Enhance, and Master completely, preserves source sample rate, and verifies output integrity.",
                    command = CompanionCommand(CompanionIntent.CONVERT_BIT_PERFECT_WAV, "Export Bit-Perfect WAV", autopilotPrefs = prefs)
                )
            }

            containsAny(norm, "nettoi", "clean", "bruit", "click", "clip", "defaut", "audible") -> {
                val prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.CLEAN_AUDIBLE_ONLY,
                    targetExportFormat = ExportFormat.WAV_24,
                    preserveSourceSampleRate = true
                )
                CompanionResponse(
                    q,
                    CompanionIntent.CLEAN_AUDIBLE_ONLY,
                    "Prepared Audible-Defect-Only Clean plan: scans for DC offset, sub-rumble, hum, or clipping first. If the track is already clean, it performs a safe no-op.",
                    command = CompanionCommand(CompanionIntent.CLEAN_AUDIBLE_ONLY, "Run Defect-Only Clean", autopilotPrefs = prefs)
                )
            }

            containsAny(norm, "doux", "gentl", "leger", "transparent", "dynamique", "dynamic", "soft", "without crush") -> {
                val prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.GENTLE_MASTER,
                    targetExportFormat = ExportFormat.WAV_24,
                    preserveSourceSampleRate = true
                )
                CompanionResponse(
                    q,
                    CompanionIntent.GENTLE_MASTER,
                    "Prepared Gentle Master plan using the transparent MFTH Studio / zero-saturation chain (-14.5 LUFS ceiling guard) with Quality Guardian protection.",
                    command = CompanionCommand(CompanionIntent.GENTLE_MASTER, "Run Gentle Master", autopilotPrefs = prefs)
                )
            }

            containsAny(norm, "spotify", "stream", "youtube", "apple", "release", "pret", "ready", "master") -> {
                val prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.STREAMING_RELEASE,
                    targetExportFormat = ExportFormat.WAV_24,
                    preserveSourceSampleRate = true
                )
                val targetName = activeTrack?.displayName ?: "active track"
                CompanionResponse(
                    q,
                    CompanionIntent.PREPARE_SPOTIFY,
                    "Prepared Streaming Release (-14 LUFS / -1.0 dBTP) Autopilot plan for $targetName. Already-clean or already-mastered steps will be skipped automatically with explanations in the DIN.",
                    command = CompanionCommand(CompanionIntent.PREPARE_SPOTIFY, "Run Streaming Autopilot", autopilotPrefs = prefs)
                )
            }

            else -> {
                CompanionResponse(
                    q,
                    CompanionIntent.LIST_CAPABILITIES,
                    "Offline Companion ready (deterministic DSP planner — LiteRT-LM is not bundled). Try: \"Prepare this track for Spotify\", \"Master gently\", \"Clean audible defects only\", \"Convert to WAV without altering sound\", \"Prepare the album\", \"Why was cleaning skipped?\", \"Compare with original\", or \"Resume interrupted job\"."
                )
            }
        }
    }

    private fun containsAny(text: String, vararg tokens: String): Boolean =
        tokens.any { text.contains(it) }
}
