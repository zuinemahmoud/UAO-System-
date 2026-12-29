package com.example.core.storage

import android.content.Context
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiGlobalConfig
import com.example.core.ai.AiPreferredMode
import com.example.core.models.ArtistProfile
import com.example.core.models.ExportFormat
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.LibraryDisplayStyle
import com.example.core.models.MiniPlayerStyle
import com.example.core.models.PlayerPresentationMode
import com.example.core.runtime.PerformanceMode
import com.example.core.runtime.UaoErrorLogStore
import com.example.data.UaoRepository
import com.example.data.db.PresetEntity
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.UaoPreferences
import com.example.data.prefs.UiExperienceMode
import com.example.ui.theme.UaoThemeId
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

data class PortablePresetRecord(
    val name: String,
    val moduleId: String,
    val description: String,
    val parametersJson: String
)

data class PortableProfileBundle(
    val schemaVersion: Int,
    val appOrigin: String,
    val exportedAt: Long,
    val preferencesJson: JSONObject,
    val artistProfiles: List<ArtistProfile>,
    val customPresets: List<PortablePresetRecord>,
    val aiProvidersJson: JSONObject?,
    val aiGlobalConfig: AiGlobalConfig?
)

/**
 * Cross-app MFTH portable JSON profile serializer & validator.
 * Strictly excludes all Keystore secrets, API keys, and watermark secrets.
 */
object PortableProfileManager {

    const val CURRENT_SCHEMA_VERSION = 1
    const val APP_ORIGIN = "UAO-System"

    fun exportJson(
        context: Context,
        prefs: UaoPreferences,
        artistProfiles: List<ArtistProfile>,
        allPresets: List<PresetEntity>
    ): String {
        val aiProvidersObj = runCatching {
            JSONObject(AIProviderManager.exportProvidersConfigJsonWithoutSecrets(context))
        }.getOrNull()
        val globalAi = AIProviderManager.getGlobalConfig(context)

        val prefsObj = JSONObject().apply {
            put("themeId", prefs.themeId)
            put("darkTheme", prefs.darkTheme)
            put("appExperienceTier", prefs.appExperienceTier)
            put("uiExperienceMode", prefs.uiExperienceMode)
            put("ecoPowerMode", prefs.ecoPowerMode)
            put("performanceMode", prefs.performanceMode)
            put("manualChunkFrames", prefs.manualChunkFrames)
            put("manualParallelWorkers", prefs.manualParallelWorkers)
            put("manualMaxRamMb", prefs.manualMaxRamMb)
            put("unloadIdleModels", prefs.unloadIdleModels)
            put("defaultTargetLufs", prefs.defaultTargetLufs.toDouble())
            put("defaultCeilingDbtp", prefs.defaultCeilingDbtp.toDouble())
            put("autoCleanTempOnExit", prefs.autoCleanTempOnExit)
            put("defaultLibraryDisplayStyle", prefs.defaultLibraryDisplayStyle)
            put("floatingMenuEnabled", prefs.floatingMenuEnabled)
            put("floatingPlayerDefaultVisible", prefs.floatingPlayerDefaultVisible)
            put("compactUiDensity", prefs.compactUiDensity)
            put("showTelemetryBadges", prefs.showTelemetryBadges)
            put("defaultExportFormat", prefs.defaultExportFormat)
            put("defaultExportBitDepth", prefs.defaultExportBitDepth)
            put("defaultExportSampleRate", prefs.defaultExportSampleRate)
            put("defaultDitherEnabled", prefs.defaultDitherEnabled)
            put("defaultMonoMakerHz", prefs.defaultMonoMakerHz.toDouble())
            put("defaultLoudnessMatchAb", prefs.defaultLoudnessMatchAb)
            put("defaultPlaybackSpeed", prefs.defaultPlaybackSpeed.toDouble())
            put("playerAutoPlayNext", prefs.playerAutoPlayNext)
            put("playerMode", prefs.playerMode)
            put("fullscreenPlayerMode", prefs.fullscreenPlayerMode)
            put("miniPlayerStyle", prefs.miniPlayerStyle)
            put("playerVolume", prefs.playerVolume.toDouble())
            put("animatedIconsEnabled", prefs.animatedIconsEnabled)
            put("variedIconColors", prefs.variedIconColors)
            put("uiFontScale", prefs.uiFontScale.toDouble())
            put("setupCompleted", prefs.setupCompleted)
            put("setupUserName", prefs.setupUserName)
            put("setupStudio", prefs.setupStudio)
            put("setupRightsOwner", prefs.setupRightsOwner)
            put("setupCopyright", prefs.setupCopyright)
            put("setupCountry", prefs.setupCountry)
            put("setupYear", prefs.setupYear)
            put("setupLanguage", prefs.setupLanguage)
        }

        val profilesArr = JSONArray()
        artistProfiles.filter { !it.isReferencePreset }.forEach { p ->
            profilesArr.put(JSONObject().apply {
                put("profileName", p.profileName)
                put("artistName", p.artistName)
                put("stageName", p.stageName)
                put("legalName", p.legalName)
                put("studio", p.studio)
                put("label", p.label)
                put("copyright", p.copyright)
                put("rightsOwner", p.rightsOwner)
                put("country", p.country)
                put("city", p.city)
                put("year", p.year)
                put("primaryGenre", p.primaryGenre)
                put("secondaryGenres", p.secondaryGenres)
                put("defaultAlbum", p.defaultAlbum)
                put("composer", p.composer)
                put("producer", p.producer)
                put("masteringEngineer", p.masteringEngineer)
                put("comment", p.comment)
                put("signature", p.signature)
                put("language", p.language)
                put("isDefault", p.isDefault)
            })
        }

        val presetsArr = JSONArray()
        allPresets.filter { !it.isBuiltIn }.forEach { pr ->
            presetsArr.put(JSONObject().apply {
                put("name", pr.name)
                put("moduleId", pr.moduleId)
                put("description", pr.description)
                put("parametersJson", pr.parametersJson)
            })
        }

        val aiGlobalObj = JSONObject().apply {
            put("strictOfflineMode", globalAi.strictOfflineMode)
            put("useLoadedLocalGgufFirst", globalAi.useLoadedLocalGgufFirst)
            put("globalSystemPrompt", globalAi.globalSystemPrompt)
            put("defaultTemperature", globalAi.defaultTemperature.toDouble())
            put("defaultMaxTokens", globalAi.defaultMaxTokens)
            put("defaultTimeoutMs", globalAi.defaultTimeoutMs)
            put("privateLmPreferredPort", globalAi.privateLmPreferredPort)
            put("preferredMode", globalAi.preferredMode)
            put("allowCrossModeFallback", globalAi.allowCrossModeFallback)
        }

        val root = JSONObject().apply {
            put("schemaVersion", CURRENT_SCHEMA_VERSION)
            put("appOrigin", APP_ORIGIN)
            put("mfthPortableProfile", true)
            put("secretsIncluded", false)
            put("exportedAt", System.currentTimeMillis())
            put("preferences", prefsObj)
            put("artistProfiles", profilesArr)
            put("customPresets", presetsArr)
            if (aiProvidersObj != null) put("aiProvidersConfig", aiProvidersObj)
            put("aiGlobalConfig", aiGlobalObj)
        }
        return root.toString(2)
    }

    fun validateAndParse(jsonText: String): Result<PortableProfileBundle> {
        if (jsonText.isBlank()) {
            return Result.failure(IllegalArgumentException("Fichier JSON vide."))
        }
        return try {
            val root = JSONObject(jsonText)
            val schemaVersion = root.optInt("schemaVersion", -1)
            if (schemaVersion < 1) {
                return Result.failure(IllegalArgumentException("Schéma invalide ou version manquante (schemaVersion)."))
            }
            val hasPrefs = root.has("preferences")
            val isMarked = root.optBoolean("mfthPortableProfile", false) ||
                root.optString("appOrigin").isNotBlank()
            if (!hasPrefs && !isMarked) {
                return Result.failure(IllegalArgumentException("Ce fichier n'est pas un profil portable MFTH/UAO valide."))
            }
            val prefsObj = root.optJSONObject("preferences") ?: JSONObject()

            val profiles = buildList {
                val arr = root.optJSONArray("artistProfiles") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("profileName").trim()
                    if (name.isEmpty()) continue
                    add(
                        ArtistProfile(
                            profileName = name,
                            artistName = o.optString("artistName").trim(),
                            stageName = o.optString("stageName").trim(),
                            legalName = o.optString("legalName").trim(),
                            studio = o.optString("studio").trim(),
                            label = o.optString("label").trim(),
                            copyright = o.optString("copyright").trim(),
                            rightsOwner = o.optString("rightsOwner").trim(),
                            country = o.optString("country").trim(),
                            city = o.optString("city").trim(),
                            year = o.optString("year").trim(),
                            primaryGenre = o.optString("primaryGenre").trim(),
                            secondaryGenres = o.optString("secondaryGenres").trim(),
                            defaultAlbum = o.optString("defaultAlbum").trim(),
                            composer = o.optString("composer").trim(),
                            producer = o.optString("producer").trim(),
                            masteringEngineer = o.optString("masteringEngineer").trim(),
                            comment = o.optString("comment").trim(),
                            signature = o.optString("signature").trim(),
                            language = o.optString("language", "fr").trim().ifBlank { "fr" },
                            isDefault = o.optBoolean("isDefault", false),
                            isReferencePreset = false
                        )
                    )
                }
            }

            val presets = buildList {
                val arr = root.optJSONArray("customPresets") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    val moduleId = o.optString("moduleId").trim()
                    val params = o.optString("parametersJson").trim()
                    if (name.isNotEmpty() && moduleId.isNotEmpty() && params.isNotEmpty()) {
                        add(
                            PortablePresetRecord(
                                name = name,
                                moduleId = moduleId,
                                description = o.optString("description").trim(),
                                parametersJson = params
                            )
                        )
                    }
                }
            }

            val aiProvidersJson = root.optJSONObject("aiProvidersConfig")
            val aiGlobal = root.optJSONObject("aiGlobalConfig")?.let { g ->
                AiGlobalConfig(
                    strictOfflineMode = g.optBoolean("strictOfflineMode", false),
                    useLoadedLocalGgufFirst = g.optBoolean("useLoadedLocalGgufFirst", true),
                    globalSystemPrompt = g.optString("globalSystemPrompt").ifBlank { AiGlobalConfig().globalSystemPrompt },
                    defaultTemperature = g.optDouble("defaultTemperature", 0.25).toFloat().coerceIn(0f, 1.5f),
                    defaultMaxTokens = g.optInt("defaultMaxTokens", 1024).coerceIn(128, 8192),
                    defaultTimeoutMs = g.optLong("defaultTimeoutMs", 20_000L).coerceIn(2_000L, 60_000L),
                    privateLmPreferredPort = g.optInt("privateLmPreferredPort", 8080).coerceIn(1, 65535),
                    preferredMode = AiPreferredMode.fromId(g.optString("preferredMode")).id,
                    allowCrossModeFallback = g.optBoolean("allowCrossModeFallback", true)
                )
            }

            Result.success(
                PortableProfileBundle(
                    schemaVersion = schemaVersion,
                    appOrigin = root.optString("appOrigin", APP_ORIGIN).ifBlank { APP_ORIGIN },
                    exportedAt = root.optLong("exportedAt", 0L),
                    preferencesJson = prefsObj,
                    artistProfiles = profiles,
                    customPresets = presets,
                    aiProvidersJson = aiProvidersJson,
                    aiGlobalConfig = aiGlobal
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("JSON corrompu : ${e.message ?: "format inconnu"}"))
        }
    }

    suspend fun importProfile(
        context: Context,
        jsonText: String,
        settingsStore: SettingsStore,
        repository: UaoRepository
    ): Result<String> {
        val parsed = validateAndParse(jsonText)
        val bundle = parsed.getOrElse { err ->
            UaoErrorLogStore.log(context, "PORTABLE_PROFILE", "Import JSON refusé : ${err.message}", err)
            return Result.failure(err)
        }

        val p = bundle.preferencesJson
        if (p.length() > 0) {
            val themeId = UaoThemeId.fromId(
                p.optString("themeId", "DARK_STUDIO"),
                p.optBoolean("darkTheme", true)
            )
            settingsStore.setThemeId(themeId.name, themeId.isDark)
            settingsStore.setAppExperienceTier(AppExperienceTier.fromId(p.optString("appExperienceTier", "SIMPLE")))
            settingsStore.setUiExperienceMode(UiExperienceMode.fromId(p.optString("uiExperienceMode", "NORMAL")))
            val perfMode = PerformanceMode.entries.firstOrNull {
                it.name.equals(p.optString("performanceMode"), ignoreCase = true)
            } ?: PerformanceMode.AUTO
            settingsStore.setPerformanceSettings(
                modeName = perfMode.name,
                manualChunkFrames = p.optInt("manualChunkFrames", 0).coerceAtLeast(0),
                manualParallelWorkers = p.optInt("manualParallelWorkers", 0).coerceIn(0, 8),
                manualMaxRamMb = p.optInt("manualMaxRamMb", 0).coerceAtLeast(0),
                unloadIdleModels = p.optBoolean("unloadIdleModels", true)
            )
            settingsStore.setEcoPowerMode(p.optBoolean("ecoPowerMode", false))
            settingsStore.setDefaultTargetLufs(p.optDouble("defaultTargetLufs", -14.0).toFloat())
            settingsStore.setDefaultCeilingDbtp(p.optDouble("defaultCeilingDbtp", -1.0).toFloat())
            settingsStore.setAutoCleanTempOnExit(p.optBoolean("autoCleanTempOnExit", true))
            settingsStore.setPlayerMode(PlayerPresentationMode.fromId(p.optString("playerMode", "MINI_BAR")).name)
            settingsStore.setFullscreenPlayerMode(FullscreenPlayerMode.fromId(p.optString("fullscreenPlayerMode", "COVER")).name)
            settingsStore.setMiniPlayerStyle(MiniPlayerStyle.fromId(p.optString("miniPlayerStyle", "AUTO")).name)
            settingsStore.setPlayerVolume(p.optDouble("playerVolume", 1.0).toFloat())
            settingsStore.setAnimatedIconsEnabled(p.optBoolean("animatedIconsEnabled", true))
            settingsStore.setVariedIconColors(p.optBoolean("variedIconColors", true))
            settingsStore.setUiFontScale(p.optDouble("uiFontScale", 1.0).toFloat().coerceIn(0.85f, 1.35f))

            val exportFormat = ExportFormat.entries.firstOrNull {
                it.name.equals(p.optString("defaultExportFormat"), ignoreCase = true)
            } ?: ExportFormat.WAV_24
            settingsStore.setExtendedOptions(
                defaultLibraryDisplayStyle = LibraryDisplayStyle.fromId(p.optString("defaultLibraryDisplayStyle", "DETAILS")).name,
                floatingMenuEnabled = p.optBoolean("floatingMenuEnabled", true),
                floatingPlayerDefaultVisible = p.optBoolean("floatingPlayerDefaultVisible", false),
                compactUiDensity = p.optBoolean("compactUiDensity", false),
                showTelemetryBadges = p.optBoolean("showTelemetryBadges", true),
                defaultExportFormat = exportFormat.name,
                defaultExportBitDepth = p.optInt("defaultExportBitDepth", 24),
                defaultExportSampleRate = p.optInt("defaultExportSampleRate", 48000),
                defaultDitherEnabled = p.optBoolean("defaultDitherEnabled", true),
                defaultMonoMakerHz = p.optDouble("defaultMonoMakerHz", 110.0).toFloat(),
                defaultLoudnessMatchAb = p.optBoolean("defaultLoudnessMatchAb", true),
                defaultPlaybackSpeed = p.optDouble("defaultPlaybackSpeed", 1.0).toFloat(),
                playerAutoPlayNext = p.optBoolean("playerAutoPlayNext", true)
            )
            if (p.optBoolean("setupCompleted", false)) {
                settingsStore.saveSetupConfig(
                    userName = p.optString("setupUserName"),
                    studio = p.optString("setupStudio"),
                    rightsOwner = p.optString("setupRightsOwner"),
                    copyright = p.optString("setupCopyright"),
                    country = p.optString("setupCountry"),
                    year = p.optString("setupYear"),
                    language = p.optString("setupLanguage", "fr")
                )
            }
        }

        val existingProfileNames = repository.artistProfilesFlow.first().map { it.profileName.lowercase() }.toMutableSet()
        var importedProfiles = 0
        bundle.artistProfiles.forEach { profile ->
            if (existingProfileNames.add(profile.profileName.lowercase())) {
                repository.saveArtistProfile(profile)
                importedProfiles++
            }
        }

        val existingPresetKeys = repository.presetsFlow.first().map { "${it.moduleId}:${it.name.lowercase()}" }.toMutableSet()
        var importedPresets = 0
        bundle.customPresets.forEach { preset ->
            val key = "${preset.moduleId}:${preset.name.lowercase()}"
            if (existingPresetKeys.add(key)) {
                repository.saveCustomPreset(preset.name, preset.moduleId, preset.description, preset.parametersJson)
                importedPresets++
            }
        }

        var importedProviders = 0
        bundle.aiProvidersJson?.let { aiJson ->
            val (count, err) = AIProviderManager.importProvidersConfigJson(context, aiJson.toString())
            importedProviders = count
            if (err != null) {
                UaoErrorLogStore.log(context, "PORTABLE_PROFILE", "Import config IA partiel : $err")
            }
        }
        bundle.aiGlobalConfig?.let { AIProviderManager.setGlobalConfig(context, it) }

        return Result.success(
            "Profil portable importé (${bundle.appOrigin}) : réglages appliqués, $importedProfiles profil(s) artiste, $importedPresets preset(s), $importedProviders config(s) IA (sans clés)."
        )
    }
}
