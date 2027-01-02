package com.example.core.models

enum class ModuleType(
    val id: String,
    val number: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val isNonDestructive: Boolean = true,
    val optionalToolNote: String? = null
) {
    ANALYZE("analyze", "01", "Analyze", "Analyze", "LUFS, True Peak, RMS, LRA, clipping & spectrum"),
    CLEANING("cleaning", "02", "Cleaning", "Clean", "Silence detect, HPF, DC fix, click repair & gate"),
    MASTER("master", "03", "Master V9", "Master", "Clean-room UAO-V9 chain with post-render verify"),
    ENHANCE("enhance", "04", "Enhance", "Enhance", "Clarity, presence, warmth & stereo width"),
    COMPARE("compare", "05", "Compare A/B", "Compare", "Dual metrics delta, spectrum overlay & A/B player"),
    METADATA("metadata", "06", "Metadata", "Tags", "RIFF INFO tags, Photo Picker artwork & JSON sidecar"),
    FINGERPRINT("fingerprint", "07", "Fingerprint", "Print", "Local acoustic constellation signature (offline)", optionalToolNote = "fpcalc optional"),
    WATERMARK("watermark", "08", "Watermark", "Mark", "Local spread-spectrum echo mark embed & detect", optionalToolNote = "audiowmark optional"),
    EXPORT("export", "09", "Export / Convert", "Export", "WAV 16/24, FLAC, MP3, Opus & AAC M4A with verification", optionalToolNote = "OGG Vorbis optional"),
    BATCH("batch", "10", "Batch Queue", "Batch", "Sequential queue with isolated error handling"),
    PRESETS("presets", "11", "Presets", "Presets", "Custom profiles with JSON import & export"),
    REPORTS("reports", "12", "Reports", "History", "Operation history, before/after metrics & JSON"),
    AUDIO_EDITOR("audio_editor", "13", "Audio Editor", "Editor", "Non-destructive waveform, trim, split, fade, reverse & undo"),
    VOCAL_STUDIO("vocal_studio", "14", "Vocal Studio", "Vocal", "Vocal chain: HPF, de-hum, de-ess, comp, echo & double-track"),
    SAMPLE_STUDIO("sample_studio", "15", "Sample Studio", "Sample", "Transients, BPM detect, slice, reverse, pitch & loop export"),
    FX_RACK("fx_rack", "16", "FX Library", "FX", "Modular EQ, filters, comp, saturation, width & echo rack"),
    AI_CREATIVE("ai_creative", "17", "Scripts & Lyrics", "AI Write", "Offline workflow scripts & lyrics (Smart Engine / opt-in AI)"),
    MODEL_MANAGER("model_manager", "18", "Model Manager", "Models", "LiteRT-LM, Demucs, MIDI catalog, RAM check & SHA-256 verify", optionalToolNote = "External runtimes optional"),
    SOUNDCLOUD("soundcloud", "19", "SoundCloud", "Cloud", "Official links, playlists & saved references (no bypass)"),
    HELP_ABOUT("help_about", "20", "Wiki & About", "Help", "User guide, searchable Wiki, licenses & MFTH Studio identity"),
    MIDI_STUDIO("midi_studio", "21", "MIDI Studio", "MIDI", "Piano roll, .mid export/import, key estimate & WAV synth"),
    PROJECT_MANAGER("project_manager", "22", "Projects", "Projects", "Session manager with version snapshots, restore & JSON export"),
    LIVE_CONSOLE("live_console", "23", "LIVE Console", "LIVE", "Real-time PCM DSP chain (Gain/EQ/Comp/Sat/Limiter) & presets"),
    VISUALIZER_STUDIO("visualizer", "24", "Visualizer Studio", "Visuals", "Spectrum, Oscilloscope, Vectorscope, Peak/RMS & Corr meters"),
    COVER_STUDIO("cover_studio", "25", "Cover Studio", "Covers", "Photo Picker crop/zoom, typography overlay & PNG export"),
    QUICK_ACTIONS("quick_actions", "26", "Quick Actions", "Actions", "Lanceur intelligent, favoris, workflows Léa & presets rapides");
}

enum class LibrarySort(val label: String) {
    DATE_DESC("Newest"),
    NAME_ASC("Name A–Z"),
    DURATION_DESC("Duration"),
    SIZE_DESC("Size")
}

enum class LibraryViewMode(val label: String) {
    LIST("Liste"),
    GRID("Grille"),
    ALBUMS("Albums"),
    ARTISTS("Artistes"),
    FOLDERS("Dossiers"),
    PLAYLISTS("Playlists"),
    RECENTLY_ADDED("Récents"),
    FAVORITES("Favoris"),
    HISTORY("Historique"),
    UNSORTED("Non classés")
}

enum class LibraryDisplayStyle(val label: String) {
    DETAILS("Détails"),
    COVER("Cover"),
    LIST("Liste");

    companion object {
        fun fromId(raw: String?): LibraryDisplayStyle =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DETAILS
    }
}

enum class FullscreenPlayerMode(val label: String) {
    COVER("Pochette"),
    LIST("Liste"),
    DETAIL("Détail");

    companion object {
        /**
         * Parses stored fullscreen player mode, migrating legacy [PlayerPresentationMode] IDs seamlessly.
         */
        fun fromId(raw: String?): FullscreenPlayerMode = when (raw?.trim()?.uppercase()) {
            "LIST", "EXPANDED_SHEET" -> LIST
            "DETAIL" -> DETAIL
            "COVER", "LARGE_COVER" -> COVER
            else -> COVER
        }
    }
}

enum class MiniPlayerStyle(val label: String) {
    BAR("Barre"),
    BUTTON("Bouton"),
    AUTO("Automatique");

    companion object {
        fun fromId(raw: String?): MiniPlayerStyle = when (raw?.trim()?.uppercase()) {
            "BAR", "MINI_BAR", "COMPACT_MINI" -> BAR
            "BUTTON", "FLOATING_BUTTON" -> BUTTON
            "AUTO", "AUTO_STUDIO_BUTTON" -> AUTO
            else -> AUTO
        }
    }
}

enum class PlayerPresentationMode(val label: String) {
    MINI_BAR("Mini barre"),
    EXPANDED_SHEET("Liste"),
    LARGE_COVER("Pochette"),
    COMPACT_MINI("Bouton flottant"),
    LIBRARY_INTEGRATED("Automatique");

    companion object {
        fun fromId(raw: String?): PlayerPresentationMode = when (raw?.trim()?.uppercase()) {
            "MINI_BAR", "BAR" -> MINI_BAR
            "EXPANDED_SHEET", "LIST" -> EXPANDED_SHEET
            "LARGE_COVER", "COVER" -> LARGE_COVER
            "COMPACT_MINI", "BUTTON", "FLOATING_BUTTON" -> COMPACT_MINI
            "LIBRARY_INTEGRATED", "AUTO" -> LIBRARY_INTEGRATED
            else -> MINI_BAR
        }
    }
}

data class AudioTrackItem(
    val id: Long = 0,
    val displayName: String,
    val filePath: String,
    val sourceUri: String = "",
    val format: String,
    val codec: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val folderCategory: String = "MUSIC", // MUSIC, OUTPUT, REFERENCES
    val isProcessed: Boolean = false,
    val parentTrackId: Long? = null,
    val importedAt: Long = System.currentTimeMillis(),
    val lastLufs: Double? = null,
    val lastTruePeakDb: Double? = null,
    val lastClippingCount: Long? = null,
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val isFavorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val playCount: Int = 0
) {
    val file: java.io.File get() = java.io.File(filePath)
    val fileExtension: String get() = format
    val watermarkVerified: Boolean get() = isProcessed
}

data class SilenceRegion(
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long
)

data class AnalysisResult(
    val fileName: String,
    val filePath: String,
    val format: String,
    val codec: String,
    val containerDetails: String,
    val durationMs: Long,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val bitrateKbps: Int,
    val sizeBytes: Long,
    val samplePeakDbfs: Double,
    val truePeakDbtp: Double,
    val rmsDbfs: Double,
    val lufsIntegrated: Double,
    val lufsShortTermMax: Double,
    val loudnessRangeLu: Double,
    val crestFactorDb: Double,
    val dcOffsetDb: Double,
    val dcOffsetLinear: Double,
    val stereoCorrelation: Double,
    val clippingSamples: Long,
    val clippingEvents: Int,
    val silenceRegions: List<SilenceRegion>,
    val totalSilenceMs: Long,
    val spectrumBandsDb: List<Double>, // 10 octave bands: 31Hz..16kHz
    val waveformPeaks: List<Float>,    // 96 normalized peaks for display
    val sha256: String,
    val issues: List<String>,
    val analyzedAt: Long = System.currentTimeMillis(),
    val isLossyDecoded: Boolean = false,
    val lufsMomentaryMax: Double = lufsIntegrated,
    val stereoBalanceDb: Double = 0.0
)

data class CleanParams(
    val removeDcOffset: Boolean = true,
    val highPassEnabled: Boolean = true,
    val highPassHz: Float = 32f,
    val deHumEnabled: Boolean = false,
    val deHumHz: Int = 50, // 50 Hz EU or 60 Hz US
    val deClipEnabled: Boolean = false,
    val clickRepairEnabled: Boolean = true,
    val clickSensitivity: Float = 0.65f,
    val noiseGateEnabled: Boolean = false,
    val noiseGateThresholdDb: Float = -52f,
    val silenceDetectThresholdDb: Float = -48f,
    val silenceMinDurationMs: Int = 350,
    val trimEdges: Boolean = false,
    val spectralProminenceEnabled: Boolean = false,
    val spectralProminenceStrength: Float = 0.65f,
    val spectralProminenceThresholdDb: Float = 6.0f
)

/**
 * Distinct Cleaning intensity profiles (LOT 1).
 * Preserves legacy quick-profile IDs ("gentle", "voice", "repair", "prominence", "studio") alongside these.
 */
enum class CleanProfile(val id: String, val label: String) {
    LIGHT("light", "Clean Light"),
    BALANCED("balanced", "Clean Balanced"),
    DEEP("deep", "Clean Deep"),
    CUSTOM("custom", "Clean Custom")
}

enum class PlatformCategory(val label: String) {
    ALL("Tout"),
    STREAMING("Streaming"),
    SOCIAL_PODCAST("Social & Podcast"),
    DJ_CLUB("DJ & Club"),
    BROADCAST("TV & Cinéma")
}

enum class MasteringPlatformTarget(
    val label: String,
    val targetLufs: Float,
    val ceilingDbtp: Float,
    val category: PlatformCategory = PlatformCategory.STREAMING,
    val shortCode: String = label,
    val recommendedLraMin: Float = 5.0f,
    val recommendedLraMax: Float = 12.0f,
    val region: String = "Monde",
    val codecNote: String = "",
    val normalizationRule: String = ""
) {
    SPOTIFY(
        label = "Spotify",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Spotify",
        recommendedLraMin = 6.0f,
        recommendedLraMax = 12.0f,
        region = "Monde",
        codecNote = "Ogg Vorbis / AAC 320 kbps · ReplayGain LUFS",
        normalizationRule = "Atténue les titres > -14 LUFS ; limiteur transparent si relevé"
    ),
    SPOTIFY_LOUD(
        label = "Spotify Loud",
        targetLufs = -11.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Sp. Loud",
        recommendedLraMin = 4.5f,
        recommendedLraMax = 9.0f,
        region = "Monde",
        codecNote = "Profil Fort · Ogg Vorbis 320k / Lossless",
        normalizationRule = "Mode fort à -11 LUFS avec marge crête -1.0 dBTP"
    ),
    APPLE_MUSIC(
        label = "Apple Music",
        targetLufs = -16.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Apple",
        recommendedLraMin = 7.0f,
        recommendedLraMax = 14.0f,
        region = "Monde",
        codecNote = "AAC 256 kbps / ALAC Hi-Res 24-bit · Sound Check",
        normalizationRule = "Sound Check cale à -16 LUFS ; exige -1.0 dBTP anti-saturation encodeur"
    ),
    YOUTUBE(
        label = "YouTube",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "YouTube",
        recommendedLraMin = 6.0f,
        recommendedLraMax = 12.0f,
        region = "Monde",
        codecNote = "Opus 160 kbps / AAC 128 kbps · Stats for Nerds",
        normalizationRule = "Réduit automatiquement au-dessus de -14 LUFS ; jamais amplifié"
    ),
    TIDAL(
        label = "Tidal HiFi",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Tidal",
        recommendedLraMin = 7.0f,
        recommendedLraMax = 15.0f,
        region = "Monde",
        codecNote = "FLAC 24-bit / 192 kHz Max · Normalisation Album",
        normalizationRule = "Cible -14 LUFS en préservant la cohérence dynamique d'album"
    ),
    DEEZER(
        label = "Deezer HiFi",
        targetLufs = -15.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Deezer",
        recommendedLraMin = 6.5f,
        recommendedLraMax = 13.0f,
        region = "Europe / Monde",
        codecNote = "FLAC 16-bit 44.1 kHz / MP3 320 kbps",
        normalizationRule = "Normalisation à -15 LUFS avec réserve -1.0 dBTP recommandée"
    ),
    AMAZON_MUSIC(
        label = "Amazon Music",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Amazon",
        recommendedLraMin = 6.0f,
        recommendedLraMax = 12.0f,
        region = "Monde",
        codecNote = "FLAC Ultra HD / Opus · -14 LUFS (HD -2.0 dBTP conseillé)",
        normalizationRule = "Normalise à -14 LUFS ; protège les transitoires rapides"
    ),
    SOUNDCLOUD(
        label = "SoundCloud",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "SoundCloud",
        recommendedLraMin = 5.5f,
        recommendedLraMax = 11.0f,
        region = "Monde",
        codecNote = "AAC 256 kbps / Opus 64 kbps · Pas de normalisation stricte",
        normalizationRule = "Lecture brute sans baisse auto : garder -1.0 dBTP contre clipping Opus"
    ),
    BANDCAMP(
        label = "Bandcamp",
        targetLufs = -13.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Bandcamp",
        recommendedLraMin = 6.5f,
        recommendedLraMax = 14.0f,
        region = "Monde",
        codecNote = "WAV / FLAC / ALAC Lossless + MP3 320 kbps",
        normalizationRule = "Zéro normalisation appliquée : fidélité exacte au master fourni"
    ),
    ANGHAMI(
        label = "Anghami",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.STREAMING,
        shortCode = "Anghami",
        recommendedLraMin = 5.5f,
        recommendedLraMax = 11.0f,
        region = "MENA / Monde",
        codecNote = "AAC / MP3 320 kbps / Dolby · Streaming MENA",
        normalizationRule = "Cible -14 LUFS et plafond -1.0 dBTP pour écoute mobile & Hi-Fi"
    ),
    TIKTOK_REELS(
        label = "TikTok / Reels",
        targetLufs = -14.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.SOCIAL_PODCAST,
        shortCode = "TikTok",
        recommendedLraMin = 4.0f,
        recommendedLraMax = 8.0f,
        region = "Monde",
        codecNote = "AAC 128–192 kbps · Compression sociale haut-parleur mobile",
        normalizationRule = "Densité médium maîtrisée ; éviter sub < 35 Hz qui pompe sur smartphone"
    ),
    PODCAST(
        label = "Podcast AES",
        targetLufs = -16.0f,
        ceilingDbtp = -1.5f,
        category = PlatformCategory.SOCIAL_PODCAST,
        shortCode = "Podcast",
        recommendedLraMin = 4.0f,
        recommendedLraMax = 9.0f,
        region = "Monde (AES TD1008)",
        codecNote = "MP3 / AAC Stéréo (-16 LUFS) ou Mono (-19 LUFS)",
        normalizationRule = "Standard AES TD1008 : voix claire stable et réserve stricte -1.5 dBTP"
    ),
    CLUB_CD(
        label = "Club / CD",
        targetLufs = -10.5f,
        ceilingDbtp = -0.8f,
        category = PlatformCategory.DJ_CLUB,
        shortCode = "Club / CD",
        recommendedLraMin = 4.0f,
        recommendedLraMax = 8.5f,
        region = "Monde (Red Book / Club)",
        codecNote = "WAV / AIFF / FLAC 16–24 bit 44.1–48 kHz",
        normalizationRule = "Impact club soutenu ; vérifier corrélation stéréo > +0.4 pour sono mono"
    ),
    BEATPORT_DJ(
        label = "Beatport / DJ",
        targetLufs = -8.5f,
        ceilingDbtp = -0.5f,
        category = PlatformCategory.DJ_CLUB,
        shortCode = "Beatport",
        recommendedLraMin = 3.5f,
        recommendedLraMax = 7.0f,
        region = "Monde (DJ)",
        codecNote = "WAV / AIFF / FLAC Lossless · Systèmes Club & Festival",
        normalizationRule = "Énergie DJ maximale sans écrêtage ; mono-maker grave < 110 Hz conseillé"
    ),
    RADIO_FM(
        label = "Radio FM / DAB+",
        targetLufs = -18.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.BROADCAST,
        shortCode = "Radio FM",
        recommendedLraMin = 5.5f,
        recommendedLraMax = 11.0f,
        region = "Monde",
        codecNote = "PCM Broadcast avant processeur antenne (Optimod / Omnia)",
        normalizationRule = "Réserve de dynamique propre évitant le pompage du limiteur FM"
    ),
    EBU_BROADCAST(
        label = "EBU R128 TV",
        targetLufs = -23.0f,
        ceilingDbtp = -1.0f,
        category = PlatformCategory.BROADCAST,
        shortCode = "EBU R128",
        recommendedLraMin = 6.0f,
        recommendedLraMax = 15.0f,
        region = "Europe / International",
        codecNote = "Norme TV Europe EBU R128 · Tolérance ±0.5 LU",
        normalizationRule = "Exige -23.0 LUFS intégrés et plafond strict <= -1.0 dBTP"
    ),
    ATSC_TV(
        label = "ATSC A/85 US",
        targetLufs = -24.0f,
        ceilingDbtp = -2.0f,
        category = PlatformCategory.BROADCAST,
        shortCode = "ATSC A/85",
        recommendedLraMin = 6.0f,
        recommendedLraMax = 14.0f,
        region = "USA / Amérique du Nord",
        codecNote = "CALM Act Broadcast · Dialogue-gated -24.0 LKFS",
        normalizationRule = "Cible US TV -24 LKFS avec True Peak strict <= -2.0 dBTP"
    ),
    NETFLIX_CINEMA(
        label = "Netflix / Cinéma",
        targetLufs = -27.0f,
        ceilingDbtp = -2.0f,
        category = PlatformCategory.BROADCAST,
        shortCode = "Netflix",
        recommendedLraMin = 8.0f,
        recommendedLraMax = 18.0f,
        region = "Monde (Dolby / OTT)",
        codecNote = "Dolby Digital Plus / Atmos · Dialogue-gated -27.0 LKFS",
        normalizationRule = "Grande dynamique cinéma ; plafond obligatoire <= -2.0 dBTP"
    )
}

/**
 * 10 documented, editable quick mastering references (LOT 2),
 * strictly separate from the 8 protected [UaoMasterStyle] profiles and MfthReferenceChain.
 * Each reference adapts subtly to source track measurements when [analysis] is provided.
 */
enum class MasteringQuickReference(
    val id: String,
    val label: String,
    val targetLufs: Float,
    val ceilingDbtp: Float,
    val targetLraLu: Float,
    val baseHpfHz: Float,
    val baseLowShelfDb: Float,
    val baseLowMidDipDb: Float,
    val basePresenceDb: Float,
    val baseAirShelfDb: Float,
    val baseCompRatio: Float,
    val baseStereoWidth: Float
) {
    STREAMING_BALANCED("streaming_balanced", "Streaming Balanced", -14.0f, -1.0f, 9.0f, 28f, 0.5f, -0.5f, 0.6f, 0.9f, 2.2f, 1.06f),
    DYNAMIC_MASTER("dynamic_master", "Dynamic Master", -16.0f, -1.0f, 12.0f, 24f, 0.2f, -0.2f, 0.4f, 0.6f, 1.6f, 1.04f),
    HIGH_ENERGY("high_energy", "High Energy", -9.5f, -0.8f, 6.0f, 32f, 1.4f, -1.0f, 1.2f, 1.3f, 3.2f, 1.12f),
    DEEP_HOUSE("deep_house", "Deep House", -10.5f, -0.8f, 7.0f, 30f, 1.6f, -0.8f, 0.7f, 1.0f, 2.6f, 1.14f),
    ELECTRONIC("electronic", "Electronic", -10.0f, -0.8f, 6.5f, 30f, 1.2f, -0.9f, 1.0f, 1.4f, 2.8f, 1.16f),
    LOUNGE("lounge", "Lounge", -14.5f, -1.0f, 10.5f, 26f, 0.6f, -0.4f, 0.5f, 0.8f, 1.9f, 1.12f),
    CHILLOUT("chillout", "Chillout", -15.5f, -1.0f, 11.5f, 24f, 0.7f, -0.3f, 0.3f, 1.0f, 1.7f, 1.15f),
    UK_GARAGE("uk_garage", "UK Garage", -10.5f, -0.9f, 7.5f, 32f, 1.5f, -1.1f, 1.1f, 1.2f, 2.9f, 1.10f),
    CLUB_MASTER("club_master", "Club Master", -8.5f, -0.6f, 5.5f, 34f, 1.7f, -1.2f, 1.2f, 1.4f, 3.4f, 1.10f),
    CUSTOM_REFERENCE("custom_reference", "Custom Reference", -14.0f, -1.0f, 9.0f, 28f, 0.0f, 0.0f, 0.0f, 0.0f, 2.0f, 1.00f);

    fun toAdaptiveMasterParams(
        analysis: AnalysisResult?,
        current: MasterParams,
        outputBitDepth: Int = current.outputBitDepth
    ): MasterParams {
        if (this == CUSTOM_REFERENCE) {
            return current.copy(
                presetName = "Ref · $label",
                useMfthReferenceChain = false
            )
        }
        val bands = analysis?.spectrumBandsDb.orEmpty()
        val subExcess = if (bands.size == 10 && bands[0] > -22.0) 6f else 0f
        val mudExcess = if (bands.size == 10 && bands[3] > bands[5] + 4.0) -0.8f else 0f
        val dullDeficit = if (bands.size == 10 && bands[9] < bands[5] - 12.0) 0.7f else 0f
        val dynamicTrack = (analysis?.crestFactorDb ?: 12.0) > 15.0
        val compAdj = if (dynamicTrack) 0.3f else 0f
        return current.copy(
            presetName = "Ref · $label",
            targetLufs = targetLufs,
            ceilingDbtp = ceilingDbtp,
            highPassHz = (baseHpfHz + subExcess).coerceIn(20f, 80f),
            lowShelfDb = baseLowShelfDb.coerceIn(-4f, 4f),
            lowMidDipDb = (baseLowMidDipDb + mudExcess).coerceIn(-4f, 4f),
            presenceDb = basePresenceDb.coerceIn(-4f, 4f),
            airShelfDb = (baseAirShelfDb + dullDeficit).coerceIn(-4f, 4f),
            compRatio = (baseCompRatio + compAdj).coerceIn(1.2f, 4.5f),
            stereoWidth = baseStereoWidth.coerceIn(0.8f, 1.4f),
            outputBitDepth = outputBitDepth,
            useMfthReferenceChain = false
        )
    }
}

data class MasterParams(
    val presetName: String = "UAO-V9 Balanced",
    val targetLufs: Float = -14.0f,
    val ceilingDbtp: Float = -1.0f,
    val highPassHz: Float = 28f,
    val lowShelfDb: Float = 0.8f,
    val lowMidDipDb: Float = -0.7f,
    val presenceDb: Float = 0.9f,
    val airShelfDb: Float = 1.1f,
    val sideAirDb: Float = 0.5f,
    val monoMakerHz: Float = 110f,
    val deEsserAmount: Float = 0.25f,
    val multibandEnabled: Boolean = true,
    val saturationDrive: Float = 0.14f,
    val softClipEnabled: Boolean = true,
    val compThresholdDb: Float = -16f,
    val compRatio: Float = 2.5f,
    val stereoWidth: Float = 1.08f, // 1.0 = neutral
    val matchReferenceTrackId: Long? = null,
    val matchReferenceName: String? = null,
    val matchReferenceSpectrumDb: List<Double>? = null,
    val matchStrength: Float = 0.5f,
    val outputBitDepth: Int = 24,
    val useMfthReferenceChain: Boolean = false
)

enum class EnhanceProfile(
    val label: String,
    val warmthDb: Float,
    val presenceDb: Float,
    val clarityDb: Float,
    val exciter: Float,
    val transientPunch: Float,
    val stereoWidth: Float
) {
    BALANCED("Balanced", 0.8f, 1.0f, 1.2f, 0.18f, 0.15f, 1.06f),
    VOICE("Voice / Podcast", -0.4f, 1.8f, 1.0f, 0.12f, 0.10f, 1.0f),
    ACOUSTIC("Acoustic", 0.6f, 0.8f, 1.5f, 0.16f, 0.20f, 1.08f),
    URBAN("Rap / Urban", 1.5f, 1.1f, 1.3f, 0.22f, 0.28f, 1.10f),
    ELECTRONIC("Electronic", 1.0f, 0.9f, 1.8f, 0.28f, 0.30f, 1.15f),
    CINEMATIC("Cinematic", 0.5f, 0.6f, 1.4f, 0.14f, 0.12f, 1.18f),
    LOFI_TAPE("Lo-Fi Tape", 1.6f, 0.4f, -0.8f, 0.26f, 0.08f, 0.98f),
    AFROBEAT("Afrobeat", 1.3f, 1.0f, 1.5f, 0.22f, 0.26f, 1.12f),
    CLASSICAL("Classical", 0.3f, 0.5f, 0.9f, 0.06f, 0.05f, 1.10f),
    ROCK_PUNCH("Rock Punch", 0.9f, 1.4f, 1.3f, 0.24f, 0.25f, 1.08f)
}

data class EnhanceParams(
    val profileName: String = "Balanced",
    val warmthDb: Float = 0.8f,
    val clarityDb: Float = 1.2f,
    val presenceDb: Float = 1.0f,
    val exciterAmount: Float = 0.18f,
    val transientPunch: Float = 0.15f,
    val stereoWidth: Float = 1.06f,
    val targetRmsDbfs: Float = -16.0f,
    val limiterCeilingDb: Float = -1.0f
)

/**
 * Four real export quality tiers mapped to genuine codec parameters (V4.4 Rule C).
 * Lossless PCM never promises higher audio resolution from compression.
 */
enum class ExportQualityLevel(
    val label: String,
    val aacBitrateKbps: Int,
    val wavBitDepthHint: Int,
    val note: String
) {
    NORMAL("Normal", 128, 16, "128 kbps (AAC/MP3/Opus) · WAV/FLAC 16-bit"),
    HIGH("High", 192, 16, "192 kbps (AAC/MP3/Opus) · WAV/FLAC 16-bit"),
    VERY_HIGH("Very High", 256, 24, "256 kbps AAC/MP3 · 192k Opus · WAV/FLAC 24-bit"),
    MAXIMUM("Maximum", 320, 24, "320 kbps AAC/MP3 · 256k Opus · WAV/FLAC 24-bit")
}

enum class ExportFormat(
    val label: String,
    val extension: String,
    val supportedNatively: Boolean,
    val lossless: Boolean,
    val note: String
) {
    WAV_16("WAV 16-bit PCM", "wav", true, true, "Lossless PCM (universal, source rate preserved)"),
    WAV_24("WAV 24-bit PCM", "wav", true, true, "Lossless studio PCM (source rate preserved)"),
    FLAC("FLAC (Lossless)", "flac", true, true, "Embedded RFC 9639 pure-Kotlin lossless encoder (16/24-bit)"),
    AAC_M4A("AAC (.m4a)", "m4a", true, false, "Android MediaCodec AAC-LC (lossy)"),
    MP3("MP3 (LAME)", "mp3", true, false, "Embedded Jump3r pure-Java MP3 encoder (96–320 kbps)"),
    OPUS("Opus (.opus)", "opus", true, false, "Embedded Concentus OggOpus encoder (48 kHz)"),
    OGG_VORBIS("OGG Vorbis (optional)", "ogg", false, false, "Requires libvorbis BSD-3 native module (not bundled)")
}

data class ExportParams(
    val format: ExportFormat = ExportFormat.WAV_24,
    val qualityLevel: ExportQualityLevel = ExportQualityLevel.VERY_HIGH,
    val preserveSourceSampleRate: Boolean = true,
    val sampleRate: Int = 44100,
    val channels: Int = 2, // 1 = mono, 2 = stereo
    val bitrateKbps: Int = 256, // AAC real target bitrate
    val dither: Boolean = true, // Applied strictly when reducing bit depth to 16-bit PCM
    val verifyAfterExport: Boolean = true
)

data class MetadataDraft(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val year: String = "",
    val trackNumber: String = "",
    val comment: String = "",
    val artworkUri: String = ""
)

data class FingerprintResult(
    val trackName: String,
    val algorithm: String,
    val signatureHex: String,
    val compactCode: String,
    val peakCount: Int,
    val durationMs: Long,
    val sampleRate: Int,
    val sha256: String,
    val externalFpcalcAvailable: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

enum class WatermarkStrength(val label: String, val gainDb: Double, val description: String) {
    DISCREET("Discret", -32.0, "Quasi inaudible, master acoustique"),
    STANDARD("Standard", -26.0, "Bon équilibre transparence / détection"),
    ROBUST("Robuste", -19.0, "Résistance accrue à la compression AAC")
}

enum class WatermarkLayer(val shortLabel: String, val label: String, val description: String) {
    A_METADATA("A · Meta", "A · Metadata Tag", "Non-audible RIFF INFO copyright/owner tag written to a new WAV copy."),
    B_AUDIBLE("B · Audible", "B · Audible ID Cue", "Subtle -24 dB tail sine chime cue on a new WAV copy (for demo/approval stems)."),
    C_DIGITAL("C · Digital", "C · Digital BPSK", "Phase-invariant I/Q 16.2 kHz spread-spectrum watermark embed & detect.")
}

data class WatermarkResult(
    val mode: String, // "EMBED" or "DETECT"
    val fileName: String,
    val payload: String,
    val detected: Boolean,
    val confidence: Double,
    val strengthDb: Double,
    val outputPath: String? = null,
    val outputSha256: String? = null,
    val externalAudiowmarkAvailable: Boolean = false,
    val details: String
)

data class CompareResult(
    val trackA: AnalysisResult,
    val trackB: AnalysisResult,
    val trackC: AnalysisResult? = null,
    val lufsDelta: Double,
    val peakDelta: Double,
    val truePeakDelta: Double,
    val rmsDelta: Double,
    val lraDelta: Double,
    val crestDelta: Double,
    val durationDeltaMs: Long,
    val clippingDelta: Long,
    val dcDeltaDb: Double
)

data class PipelineConfig(
    val enableCleaning: Boolean = true,
    val enableEnhance: Boolean = false,
    val enableMaster: Boolean = true,
    val enableWatermark: Boolean = false,
    val watermarkPayload: String = "UAO-MASTER",
    val enableExport: Boolean = true
)

data class ProcessingPlan(
    val module: ModuleType,
    val title: String,
    val inputName: String,
    val inputSha256: String,
    val outputDirectory: String,
    val outputFileName: String,
    val steps: List<String>,
    val warnings: List<String> = emptyList()
)

enum class BatchItemStatus {
    PENDING, RUNNING, COMPLETED, FAILED, CANCELED
}

data class BatchQueueItem(
    val trackId: Long,
    val displayName: String,
    val status: BatchItemStatus = BatchItemStatus.PENDING,
    val progress: Float = 0f,
    val outputPath: String? = null,
    val message: String = ""
)

data class EngineAvailability(
    val pureKotlinDsp: Boolean = true,
    val androidMediaCodec: Boolean = true,
    val riffMetadataWriter: Boolean = true,
    val smartIntelligenceNative: Boolean = true,
    val ffmpegBundled: Boolean = false,
    val fpcalcBundled: Boolean = false,
    val audiowmarkBundled: Boolean = false,
    val pythonRuntimeBundled: Boolean = false,
    val flacBundled: Boolean = true,
    val mp3Bundled: Boolean = true,
    val opusBundled: Boolean = true,
    val stemSeparatorBundled: Boolean = true,
    val workManagerAvailable: Boolean = true
)

enum class SyntheticSignalType(val label: String, val description: String) {
    CALIBRATION_SINE("1 kHz Sine (-12 dBFS)", "Clean stereo reference tone for LUFS/RMS validation"),
    DYNAMIC_CHORD("Dynamic Studio Loop", "Harmonic chord + transients + quiet tails for Mastering A/B"),
    CLIPPED_MASTER("Clipped & DC Test", "Hot signal with DC offset, clicks & clipping for Cleaning"),
    PINK_NOISE("Pink Noise (-18 dBFS)", "Broadband spectrum reference for EQ & Compare")
}

data class ProcessOutcome(
    val outputPath: String,
    val outputName: String,
    val beforeAnalysis: AnalysisResult,
    val afterAnalysis: AnalysisResult,
    val reportId: Long,
    val summary: String,
    val jsonReport: String
)

/**
 * Resolves the most recently worked/exported track (Output).
 * Prioritizes an exact match with the active session's [latestOutcomePath],
 * then falls back to the newest track marked as processed or located in the OUTPUT folder.
 */
fun resolveLatestOutputTrack(
    tracks: List<AudioTrackItem>,
    latestOutcomePath: String?
): AudioTrackItem? {
    if (!latestOutcomePath.isNullOrBlank()) {
        tracks.firstOrNull { it.filePath == latestOutcomePath }?.let { return it }
    }
    return tracks
        .filter { it.isProcessed || it.folderCategory.equals("OUTPUT", ignoreCase = true) }
        .maxWithOrNull(compareBy<AudioTrackItem> { it.importedAt }.thenBy { it.id })
}

