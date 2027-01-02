package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uaoDataStore by preferencesDataStore(name = "uao_preferences")

enum class UiExperienceMode(val label: String) {
    NORMAL("Normal"),
    EXPERT("Expert");

    companion object {
        fun fromId(raw: String?): UiExperienceMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NORMAL
    }
}

enum class AppExperienceTier(val label: String, val shortLabel: String) {
    SIMPLE("Mode Simple (IA Guidée)", "Mode Simple"),
    EXPERT("Mode Expert (Studio)", "Mode Expert");

    companion object {
        fun fromId(raw: String?): AppExperienceTier =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SIMPLE
    }
}

/**
 * Interactive quick-access options unlocked in the main interface when Simple IA mode is selected.
 */
enum class SimpleAiQuickOption(val label: String, val subtitle: String) {
    AUTO_HQ("Auto HQ", "Master normes -14 LUFS"),
    VOICE_AI("Voix IA", "Commandes STT / TTS"),
    LIBRARY_OUTPUT("Bibliothèque & Output", "Dernier export & pistes"),
    AI_MODELS("Centre IA & LLM", "OmniInfer / APIs / GGUF"),
    QUICK_EXPORT("Export rapide", "WAV / FLAC / MP3 / OPUS"),
    STUDIO_TOOLS("Modules & Réglages", "26 outils & Thèmes");

    companion object {
        const val DEFAULT_CSV = "AUTO_HQ,VOICE_AI,LIBRARY_OUTPUT,AI_MODELS"

        fun parseSet(csv: String?): Set<SimpleAiQuickOption> {
            val raw = csv?.trim().orEmpty()
            if (raw.isEmpty()) return defaultSet()
            if (raw == "NONE") return emptySet()
            return raw.split(',')
                .mapNotNull { token -> entries.firstOrNull { it.name.equals(token.trim(), ignoreCase = true) } }
                .toSet()
        }

        fun serialize(options: Set<SimpleAiQuickOption>): String =
            if (options.isEmpty()) "NONE"
            else entries.filter { it in options }.joinToString(",") { it.name }

        fun defaultSet(): Set<SimpleAiQuickOption> = setOf(AUTO_HQ, VOICE_AI, LIBRARY_OUTPUT, AI_MODELS)
    }
}

data class UaoPreferences(
    val darkTheme: Boolean = true,
    val themeId: String = "DARK_STUDIO",
    val uiExperienceMode: String = "NORMAL",
    val appExperienceTier: String = "SIMPLE",
    val lowRamMode: Boolean = true,
    val ecoPowerMode: Boolean = false,
    val performanceMode: String = "AUTO",
    val dspPerformanceProfile: String = "BALANCED",
    val manualChunkFrames: Int = 0,
    val manualParallelWorkers: Int = 0,
    val manualMaxRamMb: Int = 0,
    val unloadIdleModels: Boolean = true,
    val defaultTargetLufs: Float = -14.0f,
    val defaultCeilingDbtp: Float = -1.0f,
    val autoCleanTempOnExit: Boolean = true,
    val playerMode: String = "MINI_BAR",
    val playerVolume: Float = 1.0f,
    val playerQueueJson: String = "[]",
    val playerQueueIndex: Int = -1,
    val playerRepeatMode: String = "OFF",
    val playerShuffle: Boolean = false,
    val setupCompleted: Boolean = false,
    val setupUserName: String = "",
    val setupStudio: String = "",
    val setupRightsOwner: String = "",
    val setupCopyright: String = "",
    val setupCountry: String = "",
    val setupYear: String = "",
    val setupLanguage: String = "fr",
    // Extended Studio / Library / Floating / Export / Playback preferences
    val defaultLibraryDisplayStyle: String = "DETAILS",
    val floatingMenuEnabled: Boolean = true,
    val floatingPlayerDefaultVisible: Boolean = false,
    val compactUiDensity: Boolean = false,
    val showTelemetryBadges: Boolean = true,
    val defaultExportFormat: String = "WAV_24",
    val defaultExportBitDepth: Int = 24,
    val defaultExportSampleRate: Int = 48000,
    val defaultDitherEnabled: Boolean = true,
    val defaultMonoMakerHz: Float = 110f,
    val defaultLoudnessMatchAb: Boolean = true,
    val defaultPlaybackSpeed: Float = 1.0f,
    val playerAutoPlayNext: Boolean = true,
    // New Unified Player & Smart Floating Button preferences
    val fullscreenPlayerMode: String = "COVER",
    val miniPlayerStyle: String = "AUTO", // BAR, BUTTON, AUTO
    val floatingButtonX: Float = 0.96f,
    val floatingButtonY: Float = 0.72f,
    val floatingOverlayEnabled: Boolean = false,
    val lastTrackId: Long = -1L,
    val lastPositionMs: Int = 0,
    val animatedIconsEnabled: Boolean = true,
    val variedIconColors: Boolean = true,
    val uiFontScale: Float = 1.0f,
    val simpleAiOptionsCsv: String = SimpleAiQuickOption.DEFAULT_CSV,
    val simpleShowBottomBar: Boolean = true,
    // Dedicated Square Live Mode Floating Button (toggleable ON/OFF)
    val liveFloatingButtonEnabled: Boolean = false,
    val liveFloatingButtonX: Float = 0.04f,
    val liveFloatingButtonY: Float = 0.56f
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val THEME_ID = stringPreferencesKey("theme_id")
        val UI_EXPERIENCE_MODE = stringPreferencesKey("ui_experience_mode")
        val APP_EXPERIENCE_TIER = stringPreferencesKey("app_experience_tier")
        val LOW_RAM_MODE = booleanPreferencesKey("low_ram_mode")
        val ECO_POWER_MODE = booleanPreferencesKey("eco_power_mode")
        val PERFORMANCE_MODE = stringPreferencesKey("performance_mode")
        val DSP_PERFORMANCE_PROFILE = stringPreferencesKey("dsp_performance_profile")
        val MANUAL_CHUNK_FRAMES = intPreferencesKey("manual_chunk_frames")
        val MANUAL_PARALLEL_WORKERS = intPreferencesKey("manual_parallel_workers")
        val MANUAL_MAX_RAM_MB = intPreferencesKey("manual_max_ram_mb")
        val UNLOAD_IDLE_MODELS = booleanPreferencesKey("unload_idle_models")
        val DEFAULT_TARGET_LUFS = floatPreferencesKey("default_target_lufs")
        val DEFAULT_CEILING_DBTP = floatPreferencesKey("default_ceiling_dbtp")
        val AUTO_CLEAN_TEMP = booleanPreferencesKey("auto_clean_temp")
        val PLAYER_MODE = stringPreferencesKey("player_mode")
        val PLAYER_VOLUME = floatPreferencesKey("player_volume")
        val PLAYER_QUEUE_JSON = stringPreferencesKey("player_queue_json")
        val PLAYER_QUEUE_INDEX = intPreferencesKey("player_queue_index")
        val PLAYER_REPEAT_MODE = stringPreferencesKey("player_repeat_mode")
        val PLAYER_SHUFFLE = booleanPreferencesKey("player_shuffle")
        val SETUP_COMPLETED = booleanPreferencesKey("setup_completed")
        val SETUP_USER_NAME = stringPreferencesKey("setup_user_name")
        val SETUP_STUDIO = stringPreferencesKey("setup_studio")
        val SETUP_RIGHTS_OWNER = stringPreferencesKey("setup_rights_owner")
        val SETUP_COPYRIGHT = stringPreferencesKey("setup_copyright")
        val SETUP_COUNTRY = stringPreferencesKey("setup_country")
        val SETUP_YEAR = stringPreferencesKey("setup_year")
        val SETUP_LANGUAGE = stringPreferencesKey("setup_language")

        val DEFAULT_LIBRARY_DISPLAY_STYLE = stringPreferencesKey("default_library_display_style")
        val FLOATING_MENU_ENABLED = booleanPreferencesKey("floating_menu_enabled")
        val FLOATING_PLAYER_DEFAULT_VISIBLE = booleanPreferencesKey("floating_player_default_visible")
        val COMPACT_UI_DENSITY = booleanPreferencesKey("compact_ui_density")
        val SHOW_TELEMETRY_BADGES = booleanPreferencesKey("show_telemetry_badges")
        val DEFAULT_EXPORT_FORMAT = stringPreferencesKey("default_export_format")
        val DEFAULT_EXPORT_BIT_DEPTH = intPreferencesKey("default_export_bit_depth")
        val DEFAULT_EXPORT_SAMPLE_RATE = intPreferencesKey("default_export_sample_rate")
        val DEFAULT_DITHER_ENABLED = booleanPreferencesKey("default_dither_enabled")
        val DEFAULT_MONO_MAKER_HZ = floatPreferencesKey("default_mono_maker_hz")
        val DEFAULT_LOUDNESS_MATCH_AB = booleanPreferencesKey("default_loudness_match_ab")
        val DEFAULT_PLAYBACK_SPEED = floatPreferencesKey("default_playback_speed")
        val PLAYER_AUTO_PLAY_NEXT = booleanPreferencesKey("player_auto_play_next")
        val FULLSCREEN_PLAYER_MODE = stringPreferencesKey("fullscreen_player_mode")
        val MINI_PLAYER_STYLE = stringPreferencesKey("mini_player_style")
        val FLOATING_BTN_X = floatPreferencesKey("floating_btn_x")
        val FLOATING_BTN_Y = floatPreferencesKey("floating_btn_y")
        val FLOATING_OVERLAY_ENABLED = booleanPreferencesKey("floating_overlay_enabled")
        val LAST_TRACK_ID = longPreferencesKey("last_track_id")
        val LAST_POSITION_MS = intPreferencesKey("last_position_ms")
        val ANIMATED_ICONS_ENABLED = booleanPreferencesKey("animated_icons_enabled")
        val VARIED_ICON_COLORS = booleanPreferencesKey("varied_icon_colors")
        val UI_FONT_SCALE = floatPreferencesKey("ui_font_scale")
        val SIMPLE_AI_OPTIONS_CSV = stringPreferencesKey("simple_ai_options_csv")
        val SIMPLE_SHOW_BOTTOM_BAR = booleanPreferencesKey("simple_show_bottom_bar")
        val LIVE_FLOATING_BTN_ENABLED = booleanPreferencesKey("live_floating_btn_enabled")
        val LIVE_FLOATING_BTN_X = floatPreferencesKey("live_floating_btn_x")
        val LIVE_FLOATING_BTN_Y = floatPreferencesKey("live_floating_btn_y")
    }

    val preferencesFlow: Flow<UaoPreferences> = context.uaoDataStore.data.map { prefs ->
        val legacyDark = prefs[Keys.DARK_THEME] ?: true
        val resolvedTheme = prefs[Keys.THEME_ID] ?: if (legacyDark) "DARK_STUDIO" else "LIGHT_STUDIO"
        UaoPreferences(
            darkTheme = legacyDark,
            themeId = resolvedTheme,
            uiExperienceMode = prefs[Keys.UI_EXPERIENCE_MODE] ?: "NORMAL",
            appExperienceTier = prefs[Keys.APP_EXPERIENCE_TIER] ?: "SIMPLE",
            lowRamMode = prefs[Keys.LOW_RAM_MODE] ?: false,
            ecoPowerMode = prefs[Keys.ECO_POWER_MODE] ?: false,
            performanceMode = prefs[Keys.PERFORMANCE_MODE] ?: "AUTO",
            dspPerformanceProfile = prefs[Keys.DSP_PERFORMANCE_PROFILE] ?: "BALANCED",
            manualChunkFrames = prefs[Keys.MANUAL_CHUNK_FRAMES] ?: 0,
            manualParallelWorkers = prefs[Keys.MANUAL_PARALLEL_WORKERS] ?: 0,
            manualMaxRamMb = prefs[Keys.MANUAL_MAX_RAM_MB] ?: 0,
            unloadIdleModels = prefs[Keys.UNLOAD_IDLE_MODELS] ?: true,
            defaultTargetLufs = prefs[Keys.DEFAULT_TARGET_LUFS] ?: -14.0f,
            defaultCeilingDbtp = prefs[Keys.DEFAULT_CEILING_DBTP] ?: -1.0f,
            autoCleanTempOnExit = prefs[Keys.AUTO_CLEAN_TEMP] ?: true,
            playerMode = prefs[Keys.PLAYER_MODE] ?: "MINI_BAR",
            playerVolume = prefs[Keys.PLAYER_VOLUME] ?: 1.0f,
            playerQueueJson = prefs[Keys.PLAYER_QUEUE_JSON] ?: "[]",
            playerQueueIndex = prefs[Keys.PLAYER_QUEUE_INDEX] ?: -1,
            playerRepeatMode = prefs[Keys.PLAYER_REPEAT_MODE] ?: "OFF",
            playerShuffle = prefs[Keys.PLAYER_SHUFFLE] ?: false,
            setupCompleted = prefs[Keys.SETUP_COMPLETED] ?: false,
            setupUserName = prefs[Keys.SETUP_USER_NAME] ?: "",
            setupStudio = prefs[Keys.SETUP_STUDIO] ?: "",
            setupRightsOwner = prefs[Keys.SETUP_RIGHTS_OWNER] ?: "",
            setupCopyright = prefs[Keys.SETUP_COPYRIGHT] ?: "",
            setupCountry = prefs[Keys.SETUP_COUNTRY] ?: "",
            setupYear = prefs[Keys.SETUP_YEAR] ?: "",
            setupLanguage = prefs[Keys.SETUP_LANGUAGE] ?: "fr",
            defaultLibraryDisplayStyle = prefs[Keys.DEFAULT_LIBRARY_DISPLAY_STYLE] ?: "DETAILS",
            floatingMenuEnabled = prefs[Keys.FLOATING_MENU_ENABLED] ?: true,
            floatingPlayerDefaultVisible = prefs[Keys.FLOATING_PLAYER_DEFAULT_VISIBLE] ?: false,
            compactUiDensity = prefs[Keys.COMPACT_UI_DENSITY] ?: false,
            showTelemetryBadges = prefs[Keys.SHOW_TELEMETRY_BADGES] ?: true,
            defaultExportFormat = prefs[Keys.DEFAULT_EXPORT_FORMAT] ?: "WAV_24",
            defaultExportBitDepth = prefs[Keys.DEFAULT_EXPORT_BIT_DEPTH] ?: 24,
            defaultExportSampleRate = prefs[Keys.DEFAULT_EXPORT_SAMPLE_RATE] ?: 48000,
            defaultDitherEnabled = prefs[Keys.DEFAULT_DITHER_ENABLED] ?: true,
            defaultMonoMakerHz = prefs[Keys.DEFAULT_MONO_MAKER_HZ] ?: 110f,
            defaultLoudnessMatchAb = prefs[Keys.DEFAULT_LOUDNESS_MATCH_AB] ?: true,
            defaultPlaybackSpeed = prefs[Keys.DEFAULT_PLAYBACK_SPEED] ?: 1.0f,
            playerAutoPlayNext = prefs[Keys.PLAYER_AUTO_PLAY_NEXT] ?: true,
            fullscreenPlayerMode = prefs[Keys.FULLSCREEN_PLAYER_MODE]
                ?: com.example.core.models.FullscreenPlayerMode.fromId(prefs[Keys.PLAYER_MODE]).name,
            miniPlayerStyle = prefs[Keys.MINI_PLAYER_STYLE]
                ?: com.example.core.models.MiniPlayerStyle.AUTO.name,
            floatingButtonX = (prefs[Keys.FLOATING_BTN_X] ?: 0.96f).coerceIn(0f, 1f),
            floatingButtonY = (prefs[Keys.FLOATING_BTN_Y] ?: 0.72f).coerceIn(0.08f, 0.92f),
            floatingOverlayEnabled = prefs[Keys.FLOATING_OVERLAY_ENABLED] ?: false,
            lastTrackId = prefs[Keys.LAST_TRACK_ID] ?: -1L,
            lastPositionMs = (prefs[Keys.LAST_POSITION_MS] ?: 0).coerceAtLeast(0),
            animatedIconsEnabled = prefs[Keys.ANIMATED_ICONS_ENABLED] ?: true,
            variedIconColors = prefs[Keys.VARIED_ICON_COLORS] ?: true,
            uiFontScale = (prefs[Keys.UI_FONT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.35f),
            simpleAiOptionsCsv = prefs[Keys.SIMPLE_AI_OPTIONS_CSV] ?: SimpleAiQuickOption.DEFAULT_CSV,
            simpleShowBottomBar = prefs[Keys.SIMPLE_SHOW_BOTTOM_BAR] ?: true,
            liveFloatingButtonEnabled = prefs[Keys.LIVE_FLOATING_BTN_ENABLED] ?: false,
            liveFloatingButtonX = (prefs[Keys.LIVE_FLOATING_BTN_X] ?: 0.04f).coerceIn(0f, 1f),
            liveFloatingButtonY = (prefs[Keys.LIVE_FLOATING_BTN_Y] ?: 0.56f).coerceIn(0.08f, 0.90f)
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.uaoDataStore.edit {
            it[Keys.DARK_THEME] = enabled
            it[Keys.THEME_ID] = if (enabled) "DARK_STUDIO" else "LIGHT_STUDIO"
        }
    }

    suspend fun setThemeId(themeId: String, isDark: Boolean) {
        context.uaoDataStore.edit {
            it[Keys.THEME_ID] = themeId
            it[Keys.DARK_THEME] = isDark
        }
    }

    suspend fun setUiExperienceMode(mode: UiExperienceMode) {
        context.uaoDataStore.edit {
            it[Keys.UI_EXPERIENCE_MODE] = mode.name
        }
    }

    suspend fun setAppExperienceTier(tier: AppExperienceTier) {
        context.uaoDataStore.edit {
            it[Keys.APP_EXPERIENCE_TIER] = tier.name
        }
    }

    suspend fun setSimpleAiOptions(options: Set<SimpleAiQuickOption>, showBottomBar: Boolean = true) {
        context.uaoDataStore.edit {
            it[Keys.SIMPLE_AI_OPTIONS_CSV] = SimpleAiQuickOption.serialize(options)
            it[Keys.SIMPLE_SHOW_BOTTOM_BAR] = showBottomBar
        }
    }

    suspend fun setLowRamMode(enabled: Boolean) {
        context.uaoDataStore.edit {
            it[Keys.LOW_RAM_MODE] = enabled
            if (enabled) it[Keys.PERFORMANCE_MODE] = "ECONOMY"
        }
    }

    suspend fun setEcoPowerMode(enabled: Boolean) {
        context.uaoDataStore.edit {
            it[Keys.ECO_POWER_MODE] = enabled
            if (enabled) {
                it[Keys.LOW_RAM_MODE] = true
                it[Keys.PERFORMANCE_MODE] = "ECONOMY"
            }
        }
    }

    suspend fun setDspPerformanceProfile(profileId: String) {
        context.uaoDataStore.edit {
            it[Keys.DSP_PERFORMANCE_PROFILE] = profileId.trim().uppercase().ifBlank { "BALANCED" }
        }
    }

    suspend fun setPerformanceSettings(
        modeName: String,
        manualChunkFrames: Int = 0,
        manualParallelWorkers: Int = 0,
        manualMaxRamMb: Int = 0,
        unloadIdleModels: Boolean = true,
        dspProfileName: String? = null
    ) {
        context.uaoDataStore.edit {
            it[Keys.PERFORMANCE_MODE] = modeName
            if (!dspProfileName.isNullOrBlank()) {
                it[Keys.DSP_PERFORMANCE_PROFILE] = dspProfileName.trim().uppercase()
            }
            it[Keys.MANUAL_CHUNK_FRAMES] = manualChunkFrames.coerceAtLeast(0)
            it[Keys.MANUAL_PARALLEL_WORKERS] = manualParallelWorkers.coerceAtLeast(0)
            it[Keys.MANUAL_MAX_RAM_MB] = manualMaxRamMb.coerceAtLeast(0)
            it[Keys.UNLOAD_IDLE_MODELS] = unloadIdleModels
            it[Keys.LOW_RAM_MODE] = modeName.equals("ECONOMY", ignoreCase = true) || modeName.equals("ECO_2GB", ignoreCase = true)
        }
    }

    suspend fun setDefaultTargetLufs(value: Float) {
        context.uaoDataStore.edit { it[Keys.DEFAULT_TARGET_LUFS] = value.coerceIn(-24f, -6f) }
    }

    suspend fun setDefaultCeilingDbtp(value: Float) {
        context.uaoDataStore.edit { it[Keys.DEFAULT_CEILING_DBTP] = value.coerceIn(-3f, -0.1f) }
    }

    suspend fun setAutoCleanTempOnExit(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.AUTO_CLEAN_TEMP] = enabled }
    }

    suspend fun setPlayerMode(modeName: String) {
        context.uaoDataStore.edit { it[Keys.PLAYER_MODE] = modeName }
    }

    suspend fun setFullscreenPlayerMode(modeName: String) {
        context.uaoDataStore.edit {
            it[Keys.FULLSCREEN_PLAYER_MODE] = modeName
            it[Keys.PLAYER_MODE] = when (modeName.uppercase()) {
                "LIST" -> "EXPANDED_SHEET"
                "DETAIL" -> "EXPANDED_SHEET"
                else -> "LARGE_COVER"
            }
        }
    }

    suspend fun setMiniPlayerStyle(styleName: String) {
        context.uaoDataStore.edit { it[Keys.MINI_PLAYER_STYLE] = styleName }
    }

    suspend fun saveFloatingButtonPosition(normX: Float, normY: Float) {
        context.uaoDataStore.edit {
            it[Keys.FLOATING_BTN_X] = normX.coerceIn(0f, 1f)
            it[Keys.FLOATING_BTN_Y] = normY.coerceIn(0.08f, 0.92f)
        }
    }

    suspend fun setFloatingOverlayEnabled(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.FLOATING_OVERLAY_ENABLED] = enabled }
    }

    suspend fun setLiveFloatingButtonEnabled(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.LIVE_FLOATING_BTN_ENABLED] = enabled }
    }

    suspend fun saveLiveFloatingButtonPosition(normX: Float, normY: Float) {
        context.uaoDataStore.edit {
            it[Keys.LIVE_FLOATING_BTN_X] = normX.coerceIn(0f, 1f)
            it[Keys.LIVE_FLOATING_BTN_Y] = normY.coerceIn(0.08f, 0.90f)
        }
    }

    suspend fun saveLastPlayback(trackId: Long, positionMs: Int) {
        context.uaoDataStore.edit {
            it[Keys.LAST_TRACK_ID] = trackId
            it[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0)
        }
    }

    suspend fun setAnimatedIconsEnabled(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.ANIMATED_ICONS_ENABLED] = enabled }
    }

    suspend fun setVariedIconColors(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.VARIED_ICON_COLORS] = enabled }
    }

    suspend fun setUiFontScale(scale: Float) {
        context.uaoDataStore.edit { it[Keys.UI_FONT_SCALE] = scale.coerceIn(0.85f, 1.35f) }
    }

    suspend fun setPlayerVolume(volume: Float) {
        context.uaoDataStore.edit { it[Keys.PLAYER_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun setDefaultLibraryDisplayStyle(styleName: String) {
        context.uaoDataStore.edit { it[Keys.DEFAULT_LIBRARY_DISPLAY_STYLE] = styleName }
    }

    suspend fun setExtendedOptions(
        defaultLibraryDisplayStyle: String,
        floatingMenuEnabled: Boolean,
        floatingPlayerDefaultVisible: Boolean,
        compactUiDensity: Boolean,
        showTelemetryBadges: Boolean,
        defaultExportFormat: String,
        defaultExportBitDepth: Int,
        defaultExportSampleRate: Int,
        defaultDitherEnabled: Boolean,
        defaultMonoMakerHz: Float,
        defaultLoudnessMatchAb: Boolean,
        defaultPlaybackSpeed: Float,
        playerAutoPlayNext: Boolean
    ) {
        context.uaoDataStore.edit {
            it[Keys.DEFAULT_LIBRARY_DISPLAY_STYLE] = defaultLibraryDisplayStyle
            it[Keys.FLOATING_MENU_ENABLED] = floatingMenuEnabled
            it[Keys.FLOATING_PLAYER_DEFAULT_VISIBLE] = floatingPlayerDefaultVisible
            it[Keys.COMPACT_UI_DENSITY] = compactUiDensity
            it[Keys.SHOW_TELEMETRY_BADGES] = showTelemetryBadges
            it[Keys.DEFAULT_EXPORT_FORMAT] = defaultExportFormat
            it[Keys.DEFAULT_EXPORT_BIT_DEPTH] = if (defaultExportBitDepth == 16) 16 else 24
            it[Keys.DEFAULT_EXPORT_SAMPLE_RATE] = defaultExportSampleRate.coerceIn(44100, 96000)
            it[Keys.DEFAULT_DITHER_ENABLED] = defaultDitherEnabled
            it[Keys.DEFAULT_MONO_MAKER_HZ] = defaultMonoMakerHz.coerceIn(20f, 200f)
            it[Keys.DEFAULT_LOUDNESS_MATCH_AB] = defaultLoudnessMatchAb
            it[Keys.DEFAULT_PLAYBACK_SPEED] = defaultPlaybackSpeed.coerceIn(0.5f, 2.0f)
            it[Keys.PLAYER_AUTO_PLAY_NEXT] = playerAutoPlayNext
        }
    }

    suspend fun savePlayerQueue(
        queueTrackIds: List<Long>,
        currentIndex: Int,
        repeatMode: String,
        shuffleEnabled: Boolean
    ) {
        val arr = org.json.JSONArray()
        queueTrackIds.forEach { arr.put(it) }
        context.uaoDataStore.edit {
            it[Keys.PLAYER_QUEUE_JSON] = arr.toString()
            it[Keys.PLAYER_QUEUE_INDEX] = currentIndex
            it[Keys.PLAYER_REPEAT_MODE] = repeatMode
            it[Keys.PLAYER_SHUFFLE] = shuffleEnabled
        }
    }

    suspend fun resetUnifiedDefaults() {
        context.uaoDataStore.edit {
            it[Keys.THEME_ID] = "DARK_STUDIO"
            it[Keys.DARK_THEME] = true
            it[Keys.UI_EXPERIENCE_MODE] = "NORMAL"
            it[Keys.APP_EXPERIENCE_TIER] = "SIMPLE"
            it[Keys.PERFORMANCE_MODE] = "AUTO"
            it[Keys.DSP_PERFORMANCE_PROFILE] = "BALANCED"
            it[Keys.LOW_RAM_MODE] = false
            it[Keys.ECO_POWER_MODE] = false
            it[Keys.MANUAL_CHUNK_FRAMES] = 0
            it[Keys.MANUAL_PARALLEL_WORKERS] = 0
            it[Keys.MANUAL_MAX_RAM_MB] = 0
            it[Keys.UNLOAD_IDLE_MODELS] = true
            it[Keys.DEFAULT_TARGET_LUFS] = -14.0f
            it[Keys.DEFAULT_CEILING_DBTP] = -1.0f
            it[Keys.AUTO_CLEAN_TEMP] = true
            it[Keys.PLAYER_MODE] = "MINI_BAR"
            it[Keys.PLAYER_VOLUME] = 1.0f
            it[Keys.DEFAULT_LIBRARY_DISPLAY_STYLE] = "DETAILS"
            it[Keys.FLOATING_MENU_ENABLED] = true
            it[Keys.FLOATING_PLAYER_DEFAULT_VISIBLE] = false
            it[Keys.COMPACT_UI_DENSITY] = false
            it[Keys.SHOW_TELEMETRY_BADGES] = true
            it[Keys.DEFAULT_EXPORT_FORMAT] = "WAV_24"
            it[Keys.DEFAULT_EXPORT_BIT_DEPTH] = 24
            it[Keys.DEFAULT_EXPORT_SAMPLE_RATE] = 48000
            it[Keys.DEFAULT_DITHER_ENABLED] = true
            it[Keys.DEFAULT_MONO_MAKER_HZ] = 110f
            it[Keys.DEFAULT_LOUDNESS_MATCH_AB] = true
            it[Keys.DEFAULT_PLAYBACK_SPEED] = 1.0f
            it[Keys.PLAYER_AUTO_PLAY_NEXT] = true
            it[Keys.ANIMATED_ICONS_ENABLED] = true
            it[Keys.VARIED_ICON_COLORS] = true
            it[Keys.UI_FONT_SCALE] = 1.0f
        }
    }

    suspend fun saveSetupConfig(
        userName: String,
        studio: String,
        rightsOwner: String,
        copyright: String,
        country: String,
        year: String,
        language: String
    ) {
        context.uaoDataStore.edit { prefs ->
            prefs[Keys.SETUP_COMPLETED] = true
            prefs[Keys.SETUP_USER_NAME] = userName.trim()
            prefs[Keys.SETUP_STUDIO] = studio.trim()
            prefs[Keys.SETUP_RIGHTS_OWNER] = rightsOwner.trim()
            prefs[Keys.SETUP_COPYRIGHT] = copyright.trim()
            prefs[Keys.SETUP_COUNTRY] = country.trim()
            prefs[Keys.SETUP_YEAR] = year.trim()
            prefs[Keys.SETUP_LANGUAGE] = language.trim().ifBlank { "fr" }
        }
    }

    suspend fun markSetupCompleted() {
        context.uaoDataStore.edit { prefs ->
            prefs[Keys.SETUP_COMPLETED] = true
        }
    }
}
