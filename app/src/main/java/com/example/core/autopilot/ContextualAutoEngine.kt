package com.example.core.autopilot

import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.cover.CoverPatternType
import com.example.core.cover.CoverProjectStore
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioComparator
import com.example.core.dsp.SampleAnalysis
import com.example.core.dsp.VocalParams
import com.example.core.dsp.VocalPreset
import com.example.core.live.LiveDspParams
import com.example.core.midi.HarmonicAnalysis
import com.example.core.midi.MidiEngine
import com.example.core.midi.MidiGenRole
import com.example.core.midi.MidiScaleType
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
    val watermarkStrength: WatermarkStrength? = null,
    val vocalParams: VocalParams? = null,
    val liveParams: LiveDspParams? = null,
    val recommendedFxModules: List<ModuleType> = emptyList(),
    val editorSuggestedRange: Pair<Float, Float>? = null,
    val editorSuggestedGainDb: Float? = null,
    val sampleSuggestedCrossfadeMs: Int? = null,
    val midiSuggestedBpm: Int? = null,
    val midiSuggestedRoot: Int? = null,
    val midiSuggestedScale: MidiScaleType? = null,
    val midiSuggestedRole: MidiGenRole? = null,
    val coverSuggestedPattern: CoverPatternType? = null,
    val coverSuggestedPaletteId: String? = null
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
            trimEdges = false,
            spectralProminenceEnabled = diag.hasSpectralProminence,
            spectralProminenceStrength = if (diag.hasSpectralProminence) 0.68f else 0.65f,
            spectralProminenceThresholdDb = 6.0f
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
            exciterAmount = if (diag.hasSpectralProminence) 0.0f else 0.10f,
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

    fun suggestForAudioEditor(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val durationMs = (track?.durationMs ?: 0L).coerceAtLeast(1L)
        val silences = analysis?.silenceRegions.orEmpty()
        val leadingEnd = silences.firstOrNull { it.startMs <= 250L }?.endMs ?: 0L
        val trailingStart = silences.lastOrNull { it.endMs >= durationMs - 300L }?.startMs ?: durationMs
        var startFrac = (leadingEnd.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.25f)
        var endFrac = (trailingStart.toFloat() / durationMs.toFloat()).coerceIn(0.75f, 1f)
        if (endFrac - startFrac < 0.1f) {
            startFrac = 0f
            endFrac = 1f
        }
        val gainDb = when {
            analysis == null -> 0f
            analysis.samplePeakDbfs < -4.0 && analysis.lufsIntegrated < -20.0 ->
                ((-1.5 - analysis.samplePeakDbfs).toFloat()).coerceIn(0f, 6f)
            analysis.samplePeakDbfs > -0.3 -> -1.5f
            else -> 0f
        }
        val trimmed = startFrac > 0.01f || endFrac < 0.99f
        val rationale = when {
            analysis == null -> "Lancez d'abord Analyse (01) pour détecter les silences d'entrée/sortie. Sélection 0–100% et fondu doux 350 ms proposés."
            trimmed -> "Silences détectés aux bords : sélection calée sur ${(startFrac * 100).toInt()}%–${(endFrac * 100).toInt()}%, gain ${if (gainDb >= 0) "+" else ""}${"%.1f".format(gainDb)} dB, fondu 350 ms."
            gainDb != 0f -> "Bords propres : ajustement headroom proposé (${if (gainDb >= 0) "+" else ""}${"%.1f".format(gainDb)} dB) sans découpe."
            else -> "Durée et bords déjà propres (${silences.size} silence(s) mineurs) : copie non destructive prête pour fade ou normalisation."
        }
        return ContextualAutoSuggestion(
            module = ModuleType.AUDIO_EDITOR,
            title = if (trimmed || gainDb != 0f) "Auto Éditeur : Sélection & Gain Optimisés" else "Auto Éditeur : Bords Propres",
            rationale = rationale,
            shouldProcess = trimmed || gainDb != 0f,
            editorSuggestedRange = startFrac to endFrac,
            editorSuggestedGainDb = gainDb
        )
    }

    fun suggestForVocal(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val nameLower = track?.displayName?.lowercase().orEmpty()
        val isPodcast = "podcast" in nameLower || "voice" in nameLower || "voix" in nameLower || "talk" in nameLower
        val bands = analysis?.spectrumBandsDb.orEmpty()
        val subDb = bands.getOrNull(0) ?: -34.0
        val warmDb = bands.getOrNull(2) ?: -26.0
        val presenceBandDb = bands.getOrNull(6) ?: -26.0
        val sibDb = bands.getOrNull(7) ?: -28.0
        val lra = analysis?.loudnessRangeLu ?: 7.5
        val basePreset = if (isPodcast) VocalPreset.PODCAST_CLEAN else VocalPreset.LEAD_VOCAL

        val hpfHz = when {
            subDb > -24.0 -> 105f
            isPodcast -> 88f
            else -> 82f
        }
        val deEss = when {
            sibDb > presenceBandDb + 1.5 -> 0.52f
            sibDb > -24.0 -> 0.42f
            else -> 0.28f
        }
        val warmth = if (warmDb > -18.0) -0.8f else if (warmDb < -34.0) 1.6f else basePreset.warmthDb
        val presence = if (presenceBandDb < -30.0) 2.6f else basePreset.presenceDb
        val compRatio = if (lra > 9.5) 3.8f else if (lra < 4.5) 2.1f else basePreset.compRatio
        val deHum = "hum" in nameLower || subDb > -22.0
        val params = VocalParams(
            presetName = "IA · ${basePreset.label}",
            hpfHz = hpfHz,
            deHum50 = deHum,
            deEssAmount = deEss,
            warmthDb = warmth,
            presenceDb = presence,
            compRatio = compRatio,
            gateThresholdDb = if (isPodcast) -46f else -52f,
            echoMix = if (isPodcast) 0f else 0.12f,
            delayMs = 110f,
            reverbMix = if (isPodcast) 0f else 0.10f,
            doubleTrackWidth = if (isPodcast) 0f else 0.14f,
            normalizeToMinus1Db = true
        )
        return ContextualAutoSuggestion(
            module = ModuleType.VOCAL_STUDIO,
            title = "Config Vocale IA : ${if (isPodcast) "Voix Parlée / Podcast" else "Chant Clair & Présent"}",
            rationale = "HPF ${hpfHz.toInt()} Hz${if (deHum) " + De-Hum 50Hz" else ""}, De-Esser ${(deEss * 100).toInt()}%, Chaleur ${"%.1f".format(warmth)} dB, Présence ${"%.1f".format(presence)} dB, Comp ${"%.1f".format(compRatio)}:1.",
            shouldProcess = true,
            vocalParams = params
        )
    }

    fun suggestForSample(
        track: AudioTrackItem?,
        sampleAnalysis: SampleAnalysis?,
        analysis: AnalysisResult?
    ): ContextualAutoSuggestion {
        val bpm = (sampleAnalysis?.estimatedBpm ?: 0.0).toFloat()
        val transientCount = sampleAnalysis?.transientPositionsFraction?.size ?: 0
        val crossfadeMs = when {
            bpm >= 135f -> 45
            bpm in 90f..134f -> 75
            transientCount > 16 -> 50
            else -> 110
        }
        val headroomMsg = if ((analysis?.samplePeakDbfs ?: -1.0) > -0.3) {
            "Crête proche de 0 dBFS : export boucle recommandé avec marge."
        } else {
            "Headroom sain pour export boucle ou pitch-shift."
        }
        val summary = buildString {
            if (bpm > 0f) append("Tempo mesuré ${"%.1f".format(bpm)} BPM ($transientCount transitoire(s)). ")
            else append("Lancez 'Detect BPM & Transients' pour mesurer les attaques. ")
            append("Crossfade boucle optimal : $crossfadeMs ms. $headroomMsg")
        }
        return ContextualAutoSuggestion(
            module = ModuleType.SAMPLE_STUDIO,
            title = "Auto Sample : Boucle $crossfadeMs ms",
            rationale = summary,
            shouldProcess = true,
            sampleSuggestedCrossfadeMs = crossfadeMs
        )
    }

    fun suggestFxChain(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val modules = mutableListOf<ModuleType>()
        if (analysis == null) {
            modules += listOf(ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE)
            return ContextualAutoSuggestion(
                module = ModuleType.FX_RACK,
                title = "Chaîne FX Standard : Analyse → Clean → Enhance → Master",
                rationale = "Aucune mesure active : commencez par Analyse (01) pour cibler les modules FX utiles sans traitement superflu.",
                shouldProcess = true,
                recommendedFxModules = modules
            )
        }
        val diag = AutopilotDecisionEngine.diagnose(analysis, track)
        if (diag.needsCleaning) modules += ModuleType.CLEANING
        if (diag.signalProfile.contains("Voice", ignoreCase = true)) modules += ModuleType.VOCAL_STUDIO
        if (diag.needsEnhance) modules += ModuleType.ENHANCE
        if (diag.needsMastering) modules += ModuleType.MASTER
        if (modules.isEmpty()) modules += listOf(ModuleType.COMPARE, ModuleType.EXPORT)
        return ContextualAutoSuggestion(
            module = ModuleType.FX_RACK,
            title = "Chaîne FX Recommandée (${modules.size} module(s))",
            rationale = "Ordre DSP calculé d'après l'analyse : ${modules.joinToString(" → ") { it.title }}.",
            shouldProcess = diag.needsCleaning || diag.needsEnhance || diag.needsMastering,
            recommendedFxModules = modules
        )
    }

    fun suggestForMidi(
        track: AudioTrackItem?,
        harmonicAnalysis: HarmonicAnalysis?,
        analysis: AnalysisResult?
    ): ContextualAutoSuggestion {
        val root = harmonicAnalysis?.let {
            MidiEngine.NOTE_NAMES.indexOf(it.estimatedKey).takeIf { idx -> idx >= 0 }
        } ?: 0
        val scale = when {
            harmonicAnalysis?.mode?.equals("Major", true) == true -> MidiScaleType.MAJOR
            track?.displayName?.contains("dark", true) == true -> MidiScaleType.PHRYGIAN
            else -> MidiScaleType.MINOR
        }
        val lra = analysis?.loudnessRangeLu ?: 7.0
        val role = when {
            (analysis?.spectrumBandsDb?.getOrNull(1) ?: -30.0) > -20.0 -> MidiGenRole.MELODY
            lra < 5.0 -> MidiGenRole.ARPEGGIO
            else -> MidiGenRole.CHORDS
        }
        val bpm = when {
            track?.displayName?.contains("140") == true -> 140
            track?.displayName?.contains("128") == true -> 128
            lra < 5.5 -> 126
            else -> 118
        }
        val noteName = MidiEngine.NOTE_NAMES.getOrElse(root) { "C" }
        return ContextualAutoSuggestion(
            module = ModuleType.MIDI_STUDIO,
            title = "Auto Harmonie MIDI : $noteName ${scale.label} · ${role.label}",
            rationale = "Tonique $noteName (${scale.label}), rôle ${role.label}, tempo suggéré $bpm BPM. Utilisez Basic Pitch pour transcrire la piste active.",
            shouldProcess = true,
            midiSuggestedBpm = bpm,
            midiSuggestedRoot = root,
            midiSuggestedScale = scale,
            midiSuggestedRole = role
        )
    }

    fun suggestForLive(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val bands = analysis?.spectrumBandsDb.orEmpty()
        val low = bands.getOrNull(1) ?: -26.0
        val mid = bands.getOrNull(4) ?: -24.0
        val high = bands.getOrNull(7) ?: -28.0
        val lra = analysis?.loudnessRangeLu ?: 8.0
        val corr = analysis?.stereoCorrelation ?: 0.85

        val lowDb = when {
            low > -18.0 -> -2.0f
            low < -34.0 -> 1.5f
            else -> 0.5f
        }
        val midDb = if (mid > -19.0) -1.5f else 0.3f
        val highDb = when {
            high < -34.0 -> 2.0f
            high > -18.0 -> -1.0f
            else -> 0.8f
        }
        val compThresh = if (lra > 10.0) -18f else -14f
        val compRatio = if (lra > 10.0) 2.8f else 2.0f
        val params = LiveDspParams(
            liveEnabled = true,
            bypass = false,
            monoFoldDown = corr < 0.05,
            inputGainDb = if ((analysis?.lufsIntegrated ?: -14.0) < -20.0) 3.0f else 0f,
            lowEqDb = lowDb,
            midEqDb = midDb,
            highEqDb = highDb,
            compThresholdDb = compThresh,
            compRatio = compRatio,
            saturationDrive = 0.10f,
            limiterCeilingDb = -0.8f,
            outputGainDb = 0f
        )
        return ContextualAutoSuggestion(
            module = ModuleType.LIVE_CONSOLE,
            title = "Preset LIVE IA : Équilibre Direct (-0.8 dBTP)",
            rationale = "EQ (${"%.1f".format(lowDb)} / ${"%.1f".format(midDb)} / ${"%.1f".format(highDb)} dB), Comp ${"%.1f".format(compRatio)}:1 à ${compThresh.toInt()} dB, plafond -0.8 dBTP sans écrêtage.",
            shouldProcess = true,
            liveParams = params
        )
    }

    fun suggestForVisualizer(
        track: AudioTrackItem?,
        peakL: Float,
        peakR: Float,
        correlation: Float,
        analysis: AnalysisResult?
    ): ContextualAutoSuggestion {
        val hotPeak = maxOf(peakL, peakR) > 0.94f || (analysis?.truePeakDbtp ?: -2.0) > -0.3
        val lowCorr = correlation < 0.15f || (analysis?.stereoCorrelation ?: 1.0) < 0.15
        val verdict = buildString {
            if (hotPeak) append("Attention : crête élevée (> -0.5 dBFS), réduisez le gain de sortie ou activez le limiteur. ")
            if (lowCorr) append("Phase stéréo étroite ou négative (${"%.2f".format(correlation)}) : vérifiez le Mono-Maker. ")
            if (!hotPeak && !lowCorr) append("Spectre et corrélation stéréo (${"%.2f".format(correlation)}) sains pour l'écoute casque et enceintes.")
        }
        return ContextualAutoSuggestion(
            module = ModuleType.VISUALIZER_STUDIO,
            title = if (hotPeak || lowCorr) "Diagnostic Visuel : Ajustement Conseillé" else "Diagnostic Visuel : Signal Sain",
            rationale = verdict.trim(),
            shouldProcess = hotPeak || lowCorr
        )
    }

    fun suggestForCoverStyle(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val name = track?.displayName?.lowercase().orEmpty()
        val lufs = analysis?.lufsIntegrated ?: -14.0
        val (pattern, paletteId, label) = when {
            "electro" in name || "club" in name || lufs > -11.0 ->
                Triple(CoverPatternType.RADIAL_BURST, "violet", "Studio Violet · Radial dynamique")
            "acoustic" in name || "jazz" in name || "warm" in name || "vocal" in name ->
                Triple(CoverPatternType.VINYL_RINGS, "ember", "Braise Chaude · Anneaux Vinyle")
            "ambient" in name || "nature" in name || "chill" in name ->
                Triple(CoverPatternType.WAVEFORM_LINES, "forest", "Forêt · Lignes d'onde organiques")
            "minimal" in name || "piano" in name || "classic" in name ->
                Triple(CoverPatternType.GEOMETRIC_GRID, "ivory", "Ivoire Épuré · Grille géométrique")
            else ->
                Triple(CoverPatternType.GRADIENT_MESH, "midnight", "Minuit · Dégradé Studio contraste élevé")
        }
        val pal = CoverProjectStore.curatedPalettes.firstOrNull { it.id == paletteId }
        return ContextualAutoSuggestion(
            module = ModuleType.COVER_STUDIO,
            title = "Direction Artistique IA : $label",
            rationale = "Motif '${pattern.label}' et palette '${pal?.label ?: paletteId}' choisis selon le titre et l'énergie audio (${"%.1f".format(lufs)} LUFS).",
            shouldProcess = true,
            coverSuggestedPattern = pattern,
            coverSuggestedPaletteId = paletteId
        )
    }

    fun suggestForProjectRelease(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val clipOk = (analysis?.clippingSamples ?: 0L) == 0L
        val tpOk = (analysis?.truePeakDbtp ?: -1.0) <= -0.8
        val lufsOk = (analysis?.lufsIntegrated ?: -14.0) in -17.0..-11.0
        val checklist = buildList {
            add(if (analysis != null) "✓ Mesure DSP effectuée" else "○ Lancer Analyse (01)")
            add(if (clipOk) "✓ 0 écrêtage" else "○ Corriger clipping dans Cleaning (02)")
            add(if (tpOk) "✓ True Peak ≤ -0.8 dBTP" else "○ Limiter True Peak dans Master V9 (03)")
            add(if (lufsOk) "✓ Loudness streaming cohérent" else "○ Ajuster LUFS cible (-14 / -16 LUFS)")
            add(if (!track?.artist.isNullOrBlank()) "✓ Artiste renseigné" else "○ Compléter Métadonnées (06) & Cover (25)")
        }
        return ContextualAutoSuggestion(
            module = ModuleType.PROJECT_MANAGER,
            title = if (clipOk && tpOk && lufsOk && analysis != null) "Projet Prêt pour Snapshot Final" else "Checklist Pré-Sortie IA",
            rationale = checklist.joinToString(" · "),
            shouldProcess = true
        )
    }

    fun suggestForSoundCloud(track: AudioTrackItem?, analysis: AnalysisResult?): ContextualAutoSuggestion {
        val lufs = analysis?.lufsIntegrated
        val tp = analysis?.truePeakDbtp
        val needsMaster = lufs == null || tp == null || tp > -1.0 || lufs < -16.5 || lufs > -10.5
        val rationale = if (lufs == null || tp == null) {
            "Cible recommandée pour SoundCloud : -14.0 LUFS, True Peak ≤ -1.0 dBTP, export WAV 24-bit ou AAC haute qualité. Analysez d'abord votre piste."
        } else if (needsMaster) {
            "Mesure actuelle : ${"%.1f".format(lufs)} LUFS / ${"%.2f".format(tp)} dBTP. Un passage par Master V9 (cible Spotify/SoundCloud -14 LUFS, -1.0 dBTP) évitera la re-compression plateforme."
        } else {
            "Conforme SoundCloud (${"%.1f".format(lufs)} LUFS, ${"%.2f".format(tp)} dBTP) : exportez en WAV 24-bit / FLAC et joignez votre Cover 1080px."
        }
        return ContextualAutoSuggestion(
            module = ModuleType.SOUNDCLOUD,
            title = if (needsMaster) "Préparation SoundCloud : Master Recommandé" else "Prêt pour Diffusion SoundCloud",
            rationale = rationale,
            shouldProcess = needsMaster
        )
    }
}
