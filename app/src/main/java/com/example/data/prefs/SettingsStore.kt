package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uaoDataStore by preferencesDataStore(name = "uao_preferences")

data class UaoPreferences(
    val darkTheme: Boolean = true,
    val lowRamMode: Boolean = true,
    val defaultTargetLufs: Float = -14.0f,
    val defaultCeilingDbtp: Float = -1.0f,
    val autoCleanTempOnExit: Boolean = true
)

class SettingsStore(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val LOW_RAM_MODE = booleanPreferencesKey("low_ram_mode")
        val DEFAULT_TARGET_LUFS = floatPreferencesKey("default_target_lufs")
        val DEFAULT_CEILING_DBTP = floatPreferencesKey("default_ceiling_dbtp")
        val AUTO_CLEAN_TEMP = booleanPreferencesKey("auto_clean_temp")
    }

    val preferencesFlow: Flow<UaoPreferences> = context.uaoDataStore.data.map { prefs ->
        UaoPreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            lowRamMode = prefs[Keys.LOW_RAM_MODE] ?: true,
            defaultTargetLufs = prefs[Keys.DEFAULT_TARGET_LUFS] ?: -14.0f,
            defaultCeilingDbtp = prefs[Keys.DEFAULT_CEILING_DBTP] ?: -1.0f,
            autoCleanTempOnExit = prefs[Keys.AUTO_CLEAN_TEMP] ?: true
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.uaoDataStore.edit { it[Keys.DARK_THEME] = enabled }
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
}
