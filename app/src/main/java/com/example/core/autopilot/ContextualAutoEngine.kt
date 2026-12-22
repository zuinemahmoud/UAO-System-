package com.example.core.autopilot

import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioComparator
import com.example.core.models.*
import com.example.core.security.PathSecurity
import java.io.File
import kotlin.math.abs

data class ContextualAutoSuggestion(
    val module: ModuleType,
    val title: String,
    val rationale: String,
    val shouldProcess: Boolean,
    val cleanParams: CleanParams? = null,
    val enhanceParams: EnhanceParams? = null,
    val masterParams: MasterParams? = null,
    val exportParams: ExportParams? = null,
    val metadataDraft: MetadataDraft? = null,
    val watermarkStrength: WatermarkStrength? = null
)

data class AlbumTrackPlanItem(
    val track: AudioTrackItem,
    val isCleanNoOp: Boolean,
    val needsCleaning: Boolean,
    val needsMaster: Boolean,
    val summary: String,
    val analysis: AnalysisResult
)

data class AlbumBatchAutoPlan(
    val targetAlbumLufs: Float,
    val trackCount: Int,
    val skippedCleanCount: Int,
    val items: List<AlbumTrackPlanItem>,
    val summary: String
)

/**
 * V5.0 Contextual Auto Engine covering all 12 core workflow modules independently:
 * Analyze, Cleaning, Enhance, Master, Compare, Metadata, Cover Studio,
 * Fingerprint, Watermark, Convert/Export, and Album-aware Batch.
 *
 * Strictly enforces independent behavior: e.g., Convert Auto never runs Clean/Master.
 */
object ContextualAutoEngine {

    fun suggestForAnalyze(track: AudioTrackItem, analysis: AnalysisResult): ContextualAutoSuggestion {
        val diag = AutopilotDecisionEngine.diagnose(analysis, track)
        val summary = if (diag.isCleanBalanced) {
            "Clean & balanced (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP). Valid no-op recommended."
        } else {
            "${diag.detectedDefects.size} finding(s): ${diag.detectedDefects.joinToString("; ").ifBlank { diag.tonalSummary }}"
        }
        return ContextualAutoSuggestion(
            module = ModuleType.ANALYZE,
            title = if (diag.isCleanBalanced) "Auto Analyze: Track Clean (No DSP Needed)" else "Auto Analyze: Targeted Action Proposed",
            rationale = summary,
            shouldProcess = !diag.isCleanBalanced
        )
    }

    fun suggestForCleaning(track: AudioTrackItem, analysis: AnalysisResult): ContextualAutoSuggestion {
        val diag = AutopilotDecisionEngine.diagnose(analysis, track, AutopilotGoal.CLEAN_AUDIBLE_ONLY)
        if (!diag.needsCleaning) {
            return ContextualAutoSuggestion(
                module = ModuleType.CLEANING,
                title = "Auto Cleaning: No Defect Found (Skip Recommended)",
                rationale = "No DC offset, clipping, sub-rumble, or hum detected. Leaving audio untouched preserves highs and transients.",
                shouldProcess = false,
                cleanParams = null
            )
        }
        val params = CleanParams(
            removeDcOffset = diag.hasDcOffset,
            highPassEnabled = diag.hasSubRumbleOrHum || diag.hasDcOffset,
            highPassHz = if (diag.hasSubRumbleOrHum) 30f else 24f,
            deHumEnabled = track.displayName.contains("hum", true),
            deHumHz = 50,
            deClipEnabled = diag.hasClipping,
            clickRepairEnabled = diag.hasClicksOrNoise,
            clickSensitivity = 0.60f,
            noiseGateEnabled = false,
            trimEdges = false
        )
        return ContextualAutoSuggestion(
            module = ModuleType.CLEANING,
            title = "Auto Cleaning: Safe Defect-Only Preset Applied",
            rationale = "Enabled only needed repairs: ${diag.detectedDefects.joinToString("; ")}",
            shouldProcess = true,
            cleanParams = params
        )
    }

    fun suggestForEnhance(track: AudioTrackItem, analysis: AnalysisResult): ContextualAutoSuggestion {
        val diag = AutopilotDecisionEngine.diagnose(analysis, track)
        if (!diag.needsEnhance) {
            val reason = if (diag.hasClipping || diag.isOverCompressed) {
                "Input is hot/clipped — Enhance skipped to prevent saturation distortion."
            } else {
                "Spectral balance is already even (${diag.tonalSummary})."
            }
            return ContextualAutoSuggestion(
                module = ModuleType.ENHANCE,
                title = "Auto Enhance: Balanced (Skip Recommended)",
                rationale = reason,
                shouldProcess = false
            )
        }
        val bands = analysis.spectrumBandsDb
        val isBoomy = bands.size >= 6 && bands.subList(1, 4).average() > bands[5] + 6.5
        val params = EnhanceParams(
            profileName = if (diag.signalProfile.contains("Voice")) "Voice / Podcast" else "Balanced",
            warmthDb = if (isBoomy) -1.2f else 0.4f,
            presenceDb = if (diag.signalProfile.contains("Voice")) 1.5f else 0.9f,
            clarityDb = 1.4f,
            exciterAmount = 0.10f,
            transientPunch = 0.10f,
            stereoWidth = if (diag.hasNegativePhase) 0.95f else 1.04f,
            targetRmsDbfs = -16.0f,
            limiterCeilingDb = -1.2f
        )
        return ContextualAutoSuggestion(
            module = ModuleType.ENHANCE,
            title = "Auto Enhance: Corrective Spectral Polish Applied",
            rationale = "Gentle EQ balance for ${diag.tonalSummary} without aggressive harmonic drive.",
            shouldProcess = true,
            enhanceParams = params
        )
    }

    fun suggestForMastering(track: AudioTrackItem, analysis: AnalysisResult, target: MasteringPlatformTarget = MasteringPlatformTarget.SPOTIFY): ContextualAutoSuggestion {
        val diag = AutopilotDecisionEngine.diagnose(analysis, track)
        if (diag.isAlreadyMastered && abs(analysis.lufsIntegrated - target.targetLufs) <= 2.5) {
            return ContextualAutoSuggestion(
                module = ModuleType.MASTER,
                title = "Auto Master: Already Mastered (Skip Recommended)",
                rationale = "Already within ${target.label} range (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP). Skipping avoids double compression.",
                shouldProcess = false
            )
        }
        val safeMode = diag.hasClipping || diag.isOverCompressed
        val params = MasterParams(
            presetName = if (safeMode) "Auto Safe Ceiling" else "Auto ${target.label}",
            targetLufs = target.targetLufs,
            ceilingDbtp = target.ceilingDbtp,
            highPassHz = if (diag.hasSubRumbleOrHum) 28f else 22f,
            lowShelfDb = 0f,
            lowMidDipDb = if (diag.isTonallyImbalanced) -0.5f else 0f,
            presenceDb = if (target == MasteringPlatformTarget.PODCAST) 0.8f else 0.3f,
            airShelfDb = if (safeMode) 0f else 0.5f,
            sideAirDb = 0f,
            monoMakerHz = if (diag.hasNegativePhase) 130f else 90f,
            deEsserAmount = if (safeMode) 0f else 0.15f,
            multibandEnabled = !safeMode,
            saturationDrive = 0f,
            softClipEnabled = !safeMode,
            compThresholdDb = if (safeMode) -12f else -16f,
            compRatio = if (safeMode) 1.3f else 2.0f,
            stereoWidth = if (diag.hasNegativePhase) 0.92f else 1.0f,
            outputBitDepth = if (analysis.bitDepth <= 16) 16 else 24,
            useMfthReferenceChain = safeMode
        )
        return ContextualAutoSuggestion(
            module = ModuleType.MASTER,
            title = "Auto Master: Safe ${target.label} Setup Applied",
            rationale = "Target ${"%.1f".format(target.targetLufs)} LUFS / ${"%.1f".format(target.ceilingDbtp)} dBTP ceiling, zero added saturation.",
            shouldProcess = true,
            masterParams = params
        )
    }

    fun suggestForCompare(compare: CompareResult): ContextualAutoSuggestion {
        val a = compare.trackA
        val b = compare.trackB
        val simPct = (AudioComparator.spectrumSimilarity(a.spectrumBandsDb, b.spectrumBandsDb) * 100).toInt()
        val winner = when {
            b.clippingSamples < a.clippingSamples && b.truePeakDbtp <= -0.5 -> "B is cleaner (fewer clipped samples, safe True Peak)"
            b.clippingSamples > a.clippingSamples + 4 -> "A is safer (B introduced ${b.clippingSamples - a.clippingSamples} clipped samples)"
            b.truePeakDbtp > -0.1 && a.truePeakDbtp <= -0.5 -> "A has safer headroom (B True Peak ${"%.2f".format(b.truePeakDbtp)} dBTP)"
            abs(b.lufsIntegrated - (-14.0)) < abs(a.lufsIntegrated - (-14.0)) && b.crestFactorDb >= 5.5 ->
                "B aligns closer to -14 LUFS while preserving dynamics (spectral match $simPct%)"
            else -> "A and B show ${"%.1f".format(compare.lufsDelta)} LU difference (spectral match $simPct%); audition with Loudness Match ON."
        }
        return ContextualAutoSuggestion(
            module = ModuleType.COMPARE,
            title = "Auto Compare Verdict",
            rationale = winner,
            shouldProcess = true
        )
    }

    fun suggestForMetadata(track: AudioTrackItem, current: MetadataDraft, defaultProfile: ArtistProfile?): ContextualAutoSuggestion {
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val cleanBase = base
            .replace(Regex("_(cleaned|master_uaov9|master_mfth|enhanced|tagged|watermarked|autopilot.*)", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .trim()
        val proposed = current.copy(
            title = current.title.ifBlank { cleanBase.ifBlank { track.displayName } },
            artist = current.artist.ifBlank { defaultProfile?.artistName?.ifBlank { defaultProfile.stageName } ?: "" },
            album = current.album.ifBlank { "" },
            genre = current.genre.ifBlank { defaultProfile?.primaryGenre ?: "" },
            year = current.year.ifBlank { defaultProfile?.year ?: "" },
            comment = current.comment.ifBlank { "UAO System Audio Archive" }
        )
        return ContextualAutoSuggestion(
            module = ModuleType.METADATA,
            title = "Auto Metadata: Clean Tags Proposed (Non-Destructive)",
            rationale = "Filled only blank fields from sanitized filename & default Artist Profile; confirmed tags kept intact.",
            shouldProcess = true,
            metadataDraft = proposed
        )
    }

    fun suggestCoverFields(track: AudioTrackItem?, currentTitle: String, currentArtist: String, defaultProfile: ArtistProfile?): Triple<String, String, String> {
        val rawTitle = currentTitle.ifBlank {
            track?.displayName?.substringBeforeLast('.')
                ?.replace(Regex("_(cleaned|master_uaov9|master_mfth|enhanced|tagged|watermarked|autopilot.*)", RegexOption.IGNORE_CASE), "")
                ?.replace('_', ' ')
                ?.trim()
                ?: "Untitled Release"
        }
        val artist = currentArtist.ifBlank {
            defaultProfile?.stageName?.ifBlank { defaultProfile.artistName } ?: "MFTH Studio"
        }
        val subtitle = track?.let { "${it.sampleRate / 1000} kHz · ${it.bitDepth}-bit Master" } ?: "High-Resolution Audio"
        return Triple(rawTitle, artist, subtitle)
    }

    fun suggestForWatermark(analysis: AnalysisResult?, targetFormat: ExportFormat = ExportFormat.WAV_24): ContextualAutoSuggestion {
        val strength = when {
            targetFormat == ExportFormat.AAC_M4A -> WatermarkStrength.ROBUST
            analysis != null && analysis.lufsIntegrated < -18.0 -> WatermarkStrength.DISCREET
            else -> WatermarkStrength.STANDARD
        }
        return ContextualAutoSuggestion(
            module = ModuleType.WATERMARK,
            title = "Auto Watermark: ${strength.label} Profile Selected",
            rationale = if (targetFormat == ExportFormat.AAC_M4A) {
                "Selected Robust (-19 dB) for lossy AAC resilience + mandatory post-embed verification."
            } else {
                "Selected ${strength.label} (${strength.gainDb.toInt()} dB) for transparent WAV protection + verification."
            },
            shouldProcess = true,
            watermarkStrength = strength
        )
    }

    /**
     * Independent Export/Convert Auto: preserves source sample rate & chooses bit-perfect WAV or verified AAC
     * WITHOUT triggering Cleaning or Mastering.
     */
    fun suggestForConvertOrExport(track: AudioTrackItem, preferCompactLossy: Boolean = false): ContextualAutoSuggestion {
        val format = when {
            preferCompactLossy -> ExportFormat.AAC_M4A
            track.bitDepth <= 16 && track.format.equals("WAV", true) -> ExportFormat.WAV_16
            else -> ExportFormat.WAV_24
        }
        val quality = if (format == ExportFormat.WAV_16) ExportQualityLevel.HIGH else ExportQualityLevel.MAXIMUM
        val params = ExportParams(
            format = format,
            qualityLevel = quality,
            preserveSourceSampleRate = true,
            sampleRate = if (track.sampleRate > 0) track.sampleRate else 44100,
            channels = track.channels.coerceIn(1, 2),
            bitrateKbps = quality.aacBitrateKbps,
            dither = format == ExportFormat.WAV_16 && track.bitDepth > 16,
            verifyAfterExport = true
        )
        return ContextualAutoSuggestion(
            module = ModuleType.EXPORT,
            title = "Auto Export/Convert: ${format.label} (Source Rate Preserved)",
            rationale = "Preserves ${params.sampleRate} Hz without unnecessary DSP or upsampling; bit-perfect WAV passthrough when unchanged.",
            shouldProcess = true,
            exportParams = params
        )
    }

    /**
     * Album-aware Batch Auto: analyzes all selected tracks, chooses an album-consistent LUFS target
     * (without pushing already-clean tracks into redundant DSP), and returns per-track execution directives.
     */
    fun planAlbumBatchAuto(tracks: List<AudioTrackItem>): AlbumBatchAutoPlan {
        if (tracks.isEmpty()) {
            return AlbumBatchAutoPlan(
                targetAlbumLufs = -14.0f,
                trackCount = 0,
                skippedCleanCount = 0,
                items = emptyList(),
                summary = "No tracks selected for Album Auto."
            )
        }
        val analyzedPairs = tracks.mapNotNull { t ->
            val f = File(t.filePath)
            if (!f.exists() || !WavCodec.isWavFile(f)) return@mapNotNull null
            try {
                val info = MediaDecoder.probe(f)
                val analysis = AudioAnalyzer.analyzeWav(f, f, info, -48.0, 350, false, 1024)
                t to analysis
            } catch (_: Exception) {
                null
            }
        }
        if (analyzedPairs.isEmpty()) {
            return AlbumBatchAutoPlan(
                targetAlbumLufs = -14.0f,
                trackCount = tracks.size,
                skippedCleanCount = 0,
                items = emptyList(),
                summary = "Album analysis requires readable WAV tracks in queue."
            )
        }

        val sortedLufs = analyzedPairs.map { it.second.lufsIntegrated }.sorted()
        val medianLufs = sortedLufs[sortedLufs.size / 2]
        val albumTarget = medianLufs.coerceIn(-16.0, -13.0).toFloat()

        val items = analyzedPairs.map { (track, analysis) ->
            val diag = AutopilotDecisionEngine.diagnose(analysis, track, AutopilotGoal.ALBUM_PREPARE)
            val nearAlbumTarget = abs(analysis.lufsIntegrated - albumTarget) <= 1.8 && analysis.truePeakDbtp <= -0.35
            val needsMaster = diag.needsMastering && !nearAlbumTarget
            val isNoOp = !diag.needsCleaning && !needsMaster
            val msg = when {
                isNoOp -> "SKIPPED (Clean & coherent @ ${"%.1f".format(analysis.lufsIntegrated)} LUFS)"
                diag.needsCleaning && needsMaster -> "Clean defects + Master toward ${"%.1f".format(albumTarget)} LUFS"
                diag.needsCleaning -> "Clean audible defects only (keep level)"
                else -> "Album level match -> ${"%.1f".format(albumTarget)} LUFS"
            }
            AlbumTrackPlanItem(
                track = track,
                isCleanNoOp = isNoOp,
                needsCleaning = diag.needsCleaning,
                needsMaster = needsMaster,
                summary = msg,
                analysis = analysis
            )
        }
        val skipped = items.count { it.isCleanNoOp }
        return AlbumBatchAutoPlan(
            targetAlbumLufs = albumTarget,
            trackCount = items.size,
            skippedCleanCount = skipped,
            items = items,
            summary = "Album Auto: ${items.size} track(s), target ${"%.1f".format(albumTarget)} LUFS · $skipped clean track(s) preserved untouched."
        )
    }
}
