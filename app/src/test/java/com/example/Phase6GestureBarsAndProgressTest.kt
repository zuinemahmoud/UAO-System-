package com.example

import com.example.core.models.AppWorkspaceMode
import com.example.core.models.ModuleType
import com.example.data.prefs.AppExperienceTier
import com.example.ui.ActiveJobState
import com.example.ui.components.GestureNavigationHelper
import com.example.ui.components.ProgressTelemetryHelper
import com.example.ui.components.TopBarSwipeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase6GestureBarsAndProgressTest {

    @Test
    fun etaEstimationRejectsEarlyOrInvalidInputsAndComputesLinearRemaining() {
        assertNull(ProgressTelemetryHelper.estimateRemainingMs(0L, 5000L, 0.5f))
        assertNull(ProgressTelemetryHelper.estimateRemainingMs(1000L, 1500L, 0.5f))
        assertNull(ProgressTelemetryHelper.estimateRemainingMs(1000L, 10_000L, 0.01f))
        assertNull(ProgressTelemetryHelper.estimateRemainingMs(1000L, 10_000L, 1.0f))

        // 10s elapsed at 25% -> total 40s -> remaining 30s
        val remaining = ProgressTelemetryHelper.estimateRemainingMs(1000L, 11_000L, 0.25f)
        assertEquals(30_000L, remaining)
    }

    @Test
    fun durationStepAndRamFormattingMatchFrenchCompactStyle() {
        assertEquals("12 s", ProgressTelemetryHelper.formatDurationShort(12_000L))
        assertEquals("1 min 05 s", ProgressTelemetryHelper.formatDurationShort(65_000L))
        assertEquals("1 h 02 min", ProgressTelemetryHelper.formatDurationShort(3_720_000L))

        assertNull(ProgressTelemetryHelper.formatStepLabel(1, 0))
        assertEquals("Étape 3/9", ProgressTelemetryHelper.formatStepLabel(3, 9))
        assertEquals("Étape 9/9", ProgressTelemetryHelper.formatStepLabel(15, 9))

        assertEquals("768 Mo", ProgressTelemetryHelper.formatRamMb(768L))
        assertEquals("4,0 Go", ProgressTelemetryHelper.formatRamMb(4096L))
    }

    @Test
    fun bottomBarSwipeMovesSafelyAcrossTabs() {
        assertEquals(1, GestureNavigationHelper.nextTabIndex(0, 5, -120f, 80f))
        assertEquals(0, GestureNavigationHelper.nextTabIndex(1, 5, 120f, 80f))
        assertEquals(0, GestureNavigationHelper.nextTabIndex(0, 5, 200f, 80f))
        assertEquals(4, GestureNavigationHelper.nextTabIndex(4, 5, -200f, 80f))
        assertEquals(2, GestureNavigationHelper.nextTabIndex(2, 5, -30f, 80f))
    }

    @Test
    fun topBarSwipeResolvesModeAndWorkspaceTransitions() {
        assertEquals(
            TopBarSwipeAction.SWITCH_TO_EXPERT,
            GestureNavigationHelper.resolveTopBarSwipe(AppExperienceTier.SIMPLE, AppWorkspaceMode.LISTEN_LIBRARY, -100f, 60f)
        )
        assertEquals(
            TopBarSwipeAction.SWITCH_TO_STUDIO,
            GestureNavigationHelper.resolveTopBarSwipe(AppExperienceTier.EXPERT, AppWorkspaceMode.LISTEN_LIBRARY, -100f, 60f)
        )
        assertEquals(
            TopBarSwipeAction.SWITCH_TO_LIBRARY,
            GestureNavigationHelper.resolveTopBarSwipe(AppExperienceTier.EXPERT, AppWorkspaceMode.STUDIO_EDITING, 100f, 60f)
        )
        assertEquals(
            TopBarSwipeAction.SWITCH_TO_SIMPLE,
            GestureNavigationHelper.resolveTopBarSwipe(AppExperienceTier.EXPERT, AppWorkspaceMode.LISTEN_LIBRARY, 100f, 60f)
        )
        assertEquals(
            TopBarSwipeAction.NONE,
            GestureNavigationHelper.resolveTopBarSwipe(AppExperienceTier.EXPERT, AppWorkspaceMode.STUDIO_EDITING, -20f, 60f)
        )
        assertTrue(GestureNavigationHelper.shouldOpenAssistantOnSwipeDown(90f, 60f))
        assertFalse(GestureNavigationHelper.shouldOpenAssistantOnSwipeDown(20f, 60f))
    }

    @Test
    fun activeJobStateDefaultsRemainBackwardCompatible() {
        val job = ActiveJobState(running = true, moduleTitle = "DIN V7 (Automatique)", stage = "Analyse", progress = 0.2f)
        assertEquals(0L, job.startedAtMs)
        assertEquals(0, job.stepIndex)
        assertEquals(0, job.totalSteps)
        assertFalse(job.pausable)
        assertFalse(job.paused)
        assertEquals(ModuleType.REPORTS, job.resolvedModule())
    }
}
