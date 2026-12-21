package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.data.prefs.UiExperienceMode

/**
 * Provides the active [UiExperienceMode] (`NORMAL` / `EXPERT`) consistently across all
 * studio screens WITHOUT deleting or resetting any underlying settings or data.
 */
val LocalExperienceMode = staticCompositionLocalOf { UiExperienceMode.NORMAL }

@Composable
fun isExpertExperience(): Boolean = LocalExperienceMode.current == UiExperienceMode.EXPERT
