package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.ModuleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase2QuickActionsInterconnectTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        QuickActionsCenter.clearHistory(context)
    }

    @Test
    fun quickActionsCenterCoversAll26ModuleTypesWithUniqueIdsAndOrders() {
        val allIds = QuickActionsCenter.allActions.map { it.id }
        assertEquals("Quick action IDs must be unique", allIds.size, allIds.toSet().size)

        val coveredModules = QuickActionsCenter.allActions.map { it.targetModule }.toSet()
        assertEquals(
            "Every ModuleType (26/26) must be accessible from QuickActionsCenter",
            ModuleType.entries.toSet(),
            coveredModules
        )

        val libOrder = QuickActionsCenter.loadWorkspaceOrder(context, WorkspaceTarget.LIBRARY)
        val studioOrder = QuickActionsCenter.loadWorkspaceOrder(context, WorkspaceTarget.STUDIO)
        assertTrue(libOrder.containsAll(allIds))
        assertTrue(studioOrder.containsAll(allIds))
    }

    @Test
    fun quickWorkflowChainsAreNonEmptyValidAndIncludeAutoHq() {
        val chains = QuickActionsCenter.quickWorkflowChains()
        assertTrue("Expected at least 5 curated multi-module chains", chains.size >= 5)
        assertTrue("Expected at least one 1-tap Auto-HQ chain", chains.any { it.runsAutoHq })
        chains.forEach { chain ->
            assertTrue("Chain ${chain.id} must have >= 2 module steps", chain.steps.size >= 2)
        }
    }

    @Test
    fun quickActionHistoryRecordsAndClearsCleanly() {
        val spec = QuickActionsCenter.allActions.first { it.id == "enhance_clarity" }
        QuickActionsCenter.recordUsage(context, spec, "TrackTest.wav")
        val recorded = QuickActionsCenter.loadHistory(context)
        assertEquals(1, recorded.size)
        assertEquals("enhance_clarity", recorded.first().actionId)

        QuickActionsCenter.clearHistory(context)
        assertTrue(QuickActionsCenter.loadHistory(context).isEmpty())
    }
}
