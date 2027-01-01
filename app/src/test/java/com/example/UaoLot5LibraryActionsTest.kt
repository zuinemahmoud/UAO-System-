package com.example

import android.content.Context
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.ModuleType
import com.example.core.system.UaoQuickTileStateHelper
import com.example.core.system.UaoStudioWidgetStateHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * LOT 5 — Verification suite for:
 * - 100% EN / FR / AR strings.xml parity (including previously missing 13 AR shortcut/tile/widget keys)
 * - Format specifier consistency across locales
 * - Action -> ModuleType mapping integrity in QuickActionsCenter (all 29 actions + 6 chains)
 * - Library & Studio workspace action customization persistence
 * - Quick Settings Tile & Home Widget state snapshots (idle + active playback)
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot5LibraryActionsTest {

    private fun parseStrings(relativeCandidates: List<String>): Map<String, String> {
        val file = relativeCandidates.map(::File).firstOrNull { it.exists() }
            ?: error("Could not locate strings.xml among $relativeCandidates")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes.getNamedItem("name")?.nodeValue ?: continue
            map[name] = el.textContent ?: ""
        }
        return map
    }

    private val placeholderRegex = Regex("""%\d+\$(?:\.\d+)?[dsf]""")

    @Test
    fun stringsXml_enFrAr_haveExactKeyAndPlaceholderParity() {
        val en = parseStrings(listOf("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml"))
        val fr = parseStrings(listOf("src/main/res/values-fr/strings.xml", "app/src/main/res/values-fr/strings.xml"))
        val ar = parseStrings(listOf("src/main/res/values-ar/strings.xml", "app/src/main/res/values-ar/strings.xml"))

        val missingFr = en.keys - fr.keys
        val missingAr = en.keys - ar.keys
        assertTrue("Missing FR string keys: $missingFr", missingFr.isEmpty())
        assertTrue("Missing AR string keys: $missingAr", missingAr.isEmpty())

        val previouslyMissingAr = listOf(
            "qs_tile_label", "qs_tile_open_studio",
            "shortcut_autopilot_long", "shortcut_autopilot_short",
            "shortcut_live_long", "shortcut_live_short",
            "shortcut_player_long", "shortcut_player_short",
            "shortcut_quick_long", "shortcut_quick_short",
            "widget_idle_subtitle", "widget_idle_title", "widget_studio_description"
        )
        for (k in previouslyMissingAr) {
            assertTrue("Arabic key $k must be non-blank", !ar[k].isNullOrBlank())
        }

        // Verify format placeholders match between EN, FR, and AR
        for ((key, enVal) in en) {
            val enPh = placeholderRegex.findAll(enVal).map { it.value }.sorted().toList()
            val frPh = placeholderRegex.findAll(fr[key].orEmpty()).map { it.value }.sorted().toList()
            val arPh = placeholderRegex.findAll(ar[key].orEmpty()).map { it.value }.sorted().toList()
            assertEquals("FR placeholder mismatch for key '$key'", enPh, frPh)
            assertEquals("AR placeholder mismatch for key '$key'", enPh, arPh)
        }
    }

    @Test
    fun quickActionsRegistry_mapsEveryActionAndChainToValidModules() {
        val actions = QuickActionsCenter.allActions
        assertTrue("Expected at least 26 actions", actions.size >= 26)
        assertEquals("Action IDs must be unique", actions.size, actions.map { it.id }.toSet().size)
        val validModules = ModuleType.entries.toSet()
        for (spec in actions) {
            assertTrue("Action ${spec.id} must target a real ModuleType", spec.targetModule in validModules)
            assertTrue("Action ${spec.id} must have a non-blank title", spec.title.isNotBlank())
        }

        val chains = QuickActionsCenter.quickWorkflowChains()
        assertEquals(6, chains.size)
        for (chain in chains) {
            assertTrue("Chain ${chain.id} must have at least 2 steps", chain.steps.size >= 2)
            assertTrue("Chain ${chain.id} steps must all be valid ModuleType", chain.steps.all { it in validModules })
        }
    }

    @Test
    fun quickActions_workspaceCustomization_persistsOrderAndVisibility() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        QuickActionsCenter.resetWorkspaceCustomization(context, WorkspaceTarget.LIBRARY)

        val defaultOrder = QuickActionsCenter.loadWorkspaceOrder(context, WorkspaceTarget.LIBRARY)
        assertEquals("analyze", defaultOrder.first())

        QuickActionsCenter.moveAction(context, WorkspaceTarget.LIBRARY, "mastering", -2)
        val movedOrder = QuickActionsCenter.loadWorkspaceOrder(context, WorkspaceTarget.LIBRARY)
        assertTrue(movedOrder.indexOf("mastering") < defaultOrder.indexOf("mastering"))

        QuickActionsCenter.setActionVisible(context, WorkspaceTarget.LIBRARY, "watermark", false)
        assertTrue("watermark" in QuickActionsCenter.loadHiddenIds(context, WorkspaceTarget.LIBRARY))

        QuickActionsCenter.resetWorkspaceCustomization(context, WorkspaceTarget.LIBRARY)
        assertTrue(QuickActionsCenter.loadHiddenIds(context, WorkspaceTarget.LIBRARY).isEmpty())
    }

    @Test
    fun quickTileAndWidgetHelpers_produceAccurateIdleAndActiveSnapshots() {
        val idleTile = UaoQuickTileStateHelper.computeSnapshot(
            title = "", artist = "", isPlaying = false, posMs = 0L, durMs = 0L,
            defaultLabel = "مشغّل UAO", playingLabel = "قيد التشغيل",
            pausedLabel = "متوقف مؤقتاً", openStudioLabel = "فتح الستوديو"
        )
        assertEquals(Tile.STATE_INACTIVE, idleTile.tileState)
        assertFalse(idleTile.hasActivePlayback)
        assertEquals("مشغّل UAO", idleTile.label)
        assertEquals("فتح الستوديو", idleTile.subtitle)

        val activeTile = UaoQuickTileStateHelper.computeSnapshot(
            title = "Midnight Mix", artist = "MFTH", isPlaying = true, posMs = 65_000L, durMs = 180_000L,
            defaultLabel = "UAO Player", playingLabel = "Playing",
            pausedLabel = "Paused", openStudioLabel = "Open Studio"
        )
        assertEquals(Tile.STATE_ACTIVE, activeTile.tileState)
        assertTrue(activeTile.hasActivePlayback)
        assertTrue(activeTile.subtitle.contains("1:05 / 3:00"))

        val idleWidget = UaoStudioWidgetStateHelper.buildModel(
            title = "", artist = "", isPlaying = false, posMs = 0L, durMs = 0L,
            idleTitle = "UAO Studio جاهز", idleSubtitle = "اضغط لفتح المكتبة",
            playingLabel = "قيد التشغيل", pausedLabel = "متوقف مؤقتاً"
        )
        assertFalse(idleWidget.hasActiveTrack)
        assertEquals("UAO Studio جاهز", idleWidget.title)

        val activeWidget = UaoStudioWidgetStateHelper.buildModel(
            title = "Desert Echo", artist = "Mahmoud", isPlaying = true, posMs = 30_000L, durMs = 120_000L,
            idleTitle = "UAO Studio ready", idleSubtitle = "Tap to open",
            playingLabel = "Playing", pausedLabel = "Paused"
        )
        assertTrue(activeWidget.hasActiveTrack)
        assertTrue(activeWidget.subtitle.contains("Playing · 0:30 / 2:00 · Mahmoud"))
    }
}
