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

data class UaoPreferences(
    val darkTheme: Boolean = true,
    val themeId: String = "DARK_STUDIO",
    val uiExperienceMode: String = "NORMAL",
    val lowRamMode: Boolean = true,
    val defaultTargetLufs: Float = -14.0f,
    val defaultCeilingDbtp: Float = -1.0f,
    val autoCleanTempOnExit: Boolean = true,
    val setupCompleted: Boolean = false,
    val setupUserName: String = "",
    val setupStudio: String = "",
    val setupRightsOwner: String = "",
    val setupCopyright: String = "",
    val setupCountry: String = "",
    val setupYear: String = "",
    val setupLanguage: String = "fr"
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val THEME_ID = stringPreferencesKey("theme_id")
        val UI_EXPERIENCE_MODE = stringPreferencesKey("ui_experience_mode")
        val LOW_RAM_MODE = booleanPreferencesKey("low_ram_mode")
        val DEFAULT_TARGET_LUFS = floatPreferencesKey("default_target_lufs")
        val DEFAULT_CEILING_DBTP = floatPreferencesKey("default_ceiling_dbtp")
        val AUTO_CLEAN_TEMP = booleanPreferencesKey("auto_clean_temp")
        val SETUP_COMPLETED = booleanPreferencesKey("setup_completed")
        val SETUP_USER_NAME = stringPreferencesKey("setup_user_name")
        val SETUP_STUDIO = stringPreferencesKey("setup_studio")
        val SETUP_RIGHTS_OWNER = stringPreferencesKey("setup_rights_owner")
        val SETUP_COPYRIGHT = stringPreferencesKey("setup_copyright")
        val SETUP_COUNTRY = stringPreferencesKey("setup_country")
        val SETUP_YEAR = stringPreferencesKey("setup_year")
        val SETUP_LANGUAGE = stringPreferencesKey("setup_language")
    }

    val preferencesFlow: Flow<UaoPreferences> = context.uaoDataStore.data.map { prefs ->
        val legacyDark = prefs[Keys.DARK_THEME] ?: true
        val resolvedTheme = prefs[Keys.THEME_ID] ?: if (legacyDark) "DARK_STUDIO" else "LIGHT_STUDIO"
        UaoPreferences(
            darkTheme = legacyDark,
            themeId = resolvedTheme,
            uiExperienceMode = prefs[Keys.UI_EXPERIENCE_MODE] ?: "NORMAL",
            lowRamMode = prefs[Keys.LOW_RAM_MODE] ?: true,
            defaultTargetLufs = prefs[Keys.DEFAULT_TARGET_LUFS] ?: -14.0f,
            defaultCeilingDbtp = prefs[Keys.DEFAULT_CEILING_DBTP] ?: -1.0f,
            autoCleanTempOnExit = prefs[Keys.AUTO_CLEAN_TEMP] ?: true,
            setupCompleted = prefs[Keys.SETUP_COMPLETED] ?: false,
            setupUserName = prefs[Keys.SETUP_USER_NAME] ?: "",
            setupStudio = prefs[Keys.SETUP_STUDIO] ?: "",
            setupRightsOwner = prefs[Keys.SETUP_RIGHTS_OWNER] ?: "",
            setupCopyright = prefs[Keys.SETUP_COPYRIGHT] ?: "",
            setupCountry = prefs[Keys.SETUP_COUNTRY] ?: "",
            setupYear = prefs[Keys.SETUP_YEAR] ?: "",
            setupLanguage = prefs[Keys.SETUP_LANGUAGE] ?: "fr"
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

    suspend fun setLowRamMode(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.LOW_RAM_MODE] = enabled }
    }

    suspend fun setDefaultTargetLufs(value: Float) {
        context.uaoDataStore.edit { it[Keys.DEFAULT_TARGET_LUFS] = value.coerceIn(-24f, -6f) }
    }

    suspend fun setDefaultCeilingDbtp(value: Float) {
        context.uaoDataStore.edit { it[Keys.DEFAULT_CEILING_DBTP] = value.coerceIn(-3f, -0.1f) }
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
}
