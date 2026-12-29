package com.example

import com.example.core.dsp.MfthReferenceChain
import com.example.core.jobs.PendingParamDiff
import com.example.core.jobs.SmartActionCenterStore
import com.example.core.jobs.SmartActionVisualState
import com.example.core.models.MasterIntensity
import com.example.core.models.ModuleType
import com.example.core.models.UaoMasterStyle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UaoPhase1CoreWorkflowTest {

    @Before
    fun setUp() {
        SmartActionCenterStore.resetForTest()
    }

    @After
    fun tearDown() {
        SmartActionCenterStore.resetForTest()
    }

    @Test
    fun smartActionCenterStoreTransitionsAccuratelyWithoutPrematureReady() {
        SmartActionCenterStore.stagePendingChanges(
            fileId = "42",
            fileName = "demo_mix.wav",
            moduleId = ModuleType.MASTER.id,
            moduleLabel = ModuleType.MASTER.title,
            diffs = listOf(PendingParamDiff("targetLufs", "Target LUFS", "-14.0", "-13.0"))
        )
        assertEquals(1, SmartActionCenterStore.pendingCount("42"))
        val staged = SmartActionCenterStore.entriesForFile("42").single()
        assertEquals(SmartActionVisualState.PENDING_CHANGES, staged.visualState)

        SmartActionCenterStore.markRunning("42", ModuleType.MASTER.id)
        val running = SmartActionCenterStore.entriesForFile("42").single()
        assertEquals(SmartActionVisualState.RUNNING, running.visualState)
        assertEquals(0, SmartActionCenterStore.pendingCount("42"))

        SmartActionCenterStore.markResultReady("42", ModuleType.MASTER.id, "Master V9 OK (-13.0 LUFS)")
        val ready = SmartActionCenterStore.entriesForFile("42").single()
        assertEquals(SmartActionVisualState.RESULT_READY, ready.visualState)
        assertEquals("Master V9 OK (-13.0 LUFS)", ready.resultSummary)
    }

    @Test
    fun smartActionCenterStoreTracksFailureCleanlyPerModule() {
        SmartActionCenterStore.stagePendingChanges(
            fileId = "7",
            fileName = "vocal.wav",
            moduleId = ModuleType.CLEANING.id,
            moduleLabel = ModuleType.CLEANING.title,
            diffs = listOf(PendingParamDiff("deClip", "De-Clip", "false", "true"))
        )
        SmartActionCenterStore.markRunning("7", ModuleType.CLEANING.id)
        SmartActionCenterStore.markError("7", ModuleType.CLEANING.id, "Fichier source manquant")

        val failed = SmartActionCenterStore.entriesForFile("7").single()
        assertEquals(SmartActionVisualState.ERROR, failed.visualState)
        assertEquals("Fichier source manquant", failed.errorMessage)
    }

    @Test
    fun masterStylesResolveConsistentlyAndNeverMutateMfthChain() {
        UaoMasterStyle.entries.forEach { style ->
            val params = style.toMasterParams(MasterIntensity.NORMAL.factor, 24)
            assertFalse("UaoMasterStyle must never turn on useMfthReferenceChain", params.useMfthReferenceChain)
            val resolved = UaoMasterStyle.entries.firstOrNull {
                params.presetName.contains(it.label, ignoreCase = true)
            }
            assertEquals(style, resolved)
        }
        assertEquals(-13.0, MfthReferenceChain.TARGET_LUFS, 0.001)
        assertEquals(-1.15, MfthReferenceChain.TRUE_PEAK_DBTP, 0.001)
        assertEquals(24.0, MfthReferenceChain.HIGHPASS_HZ, 0.001)
    }
}
