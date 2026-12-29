package com.example

import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.library.QuickActionsCenter
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.CleanParams
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.storage.UaoStorageManager
import com.example.core.system.UaoLaunchRouter
import com.example.core.system.UaoLaunchTarget
import com.example.core.system.UaoQuickTileStateHelper
import com.example.core.system.UaoStudioWidgetProvider
import com.example.core.system.UaoStudioWidgetStateHelper
import com.example.data.UaoRepository
import com.example.data.db.PresetEntity
import com.example.data.db.UaoDatabase
import com.example.ui.ActiveJobState
import com.example.ui.components.SmartContextActionId
import com.example.ui.components.SmartContextAdvisor
import com.example.ui.screens.computePresetParamDiffs
import com.example.ui.theme.UaoThemeId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSystemIntegrationPresetsQuickActionsTest {

    private lateinit var context: Context
    private lateinit var db: UaoDatabase
    private lateinit var storage: UaoStorageManager
    private lateinit var repository: UaoRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = UaoStorageManager(context)
        repository = UaoRepository(db, storage)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `UaoLaunchRouter resolves shortcuts widget tile targets and XML resources exist`() {
        assertNull(UaoLaunchRouter.resolveTarget(null))
        assertEquals(
            UaoLaunchTarget.PLAYER,
            UaoLaunchRouter.resolveTarget(UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.PLAYER))
        )
        assertEquals(
            UaoLaunchTarget.AUTOPILOT,
            UaoLaunchRouter.resolveTarget(UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.AUTOPILOT))
        )
        assertEquals(
            UaoLaunchTarget.LIVE_CONSOLE,
            UaoLaunchRouter.resolveTarget(UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.LIVE_CONSOLE))
        )
        assertEquals(
            UaoLaunchTarget.QUICK_ACTIONS,
            UaoLaunchRouter.resolveTarget(UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.QUICK_ACTIONS))
        )
        assertEquals(
            UaoLaunchTarget.QUICK_ACTIONS,
            UaoLaunchRouter.resolveTarget(Intent(UaoLaunchRouter.ACTION_SHORTCUT))
        )

        val shortcutsXml = File("app/src/main/res/xml/shortcuts.xml")
            .takeIf { it.exists() } ?: File("src/main/res/xml/shortcuts.xml")
        assertTrue("shortcuts.xml must exist", shortcutsXml.exists())
        val xmlText = shortcutsXml.readText()
        assertTrue(xmlText.contains("com.aistudio.uaosystem.kqzmbx"))
        assertTrue(xmlText.contains("com.example.MainActivity"))
        assertTrue(xmlText.contains("shortcut_quick_actions"))

        val widgetLayout = File("app/src/main/res/layout/widget_uao_studio.xml")
            .takeIf { it.exists() } ?: File("src/main/res/layout/widget_uao_studio.xml")
        assertTrue("widget_uao_studio.xml must exist", widgetLayout.exists())
    }

    @Test
    fun `QuickTile and StudioWidget helpers and RemoteViews render idle and playing states safely`() {
        val idleTile = UaoQuickTileStateHelper.computeSnapshot(
            title = "",
            artist = "",
            isPlaying = false,
            posMs = 0L,
            durMs = 0L,
            defaultLabel = "UAO Lecteur",
            playingLabel = "En lecture",
            pausedLabel = "En pause",
            openStudioLabel = "Ouvrir Studio"
        )
        assertEquals(Tile.STATE_INACTIVE, idleTile.tileState)
        assertFalse(idleTile.hasActivePlayback)
        assertEquals("UAO Lecteur", idleTile.label)

        val playingTile = UaoQuickTileStateHelper.computeSnapshot(
            title = "Midnight Echo",
            artist = "MFTH",
            isPlaying = true,
            posMs = 15_000L,
            durMs = 180_000L,
            defaultLabel = "UAO Lecteur",
            playingLabel = "En lecture",
            pausedLabel = "En pause",
            openStudioLabel = "Ouvrir Studio"
        )
        assertEquals(Tile.STATE_ACTIVE, playingTile.tileState)
        assertTrue(playingTile.hasActivePlayback)
        assertEquals("Midnight Echo", playingTile.label)
        assertTrue(playingTile.subtitle.contains("En lecture"))

        val idleWidget = UaoStudioWidgetStateHelper.buildModel(
            title = "",
            artist = "",
            isPlaying = false,
            posMs = 0L,
            durMs = 0L,
            idleTitle = "UAO Studio prêt",
            idleSubtitle = "Appuyez pour ouvrir la bibliothèque",
            playingLabel = "En lecture",
            pausedLabel = "En pause"
        )
        assertFalse(idleWidget.hasActiveTrack)
        assertEquals("UAO Studio prêt", idleWidget.title)

        val rv = UaoStudioWidgetProvider.buildRemoteViews(context)
        assertNotNull(rv)
    }

    @Test
    fun `curated presets seed idempotently duplicate cleanly and compute A B diffs`() = runBlocking {
        // Pre-seed one legacy custom preset to ensure upgrade path still adds curated presets
        repository.saveCustomPreset("Mon Mix Perso", ModuleType.MASTER.id, "Perso", """{"targetLufs":-13.0}""")

        val insertedFirst = repository.ensureCuratedPresetsSeeded()
        assertTrue("Expected curated presets to be inserted on existing DB", insertedFirst >= 20)
        val afterFirst = repository.presetsFlow.first()
        assertTrue(afterFirst.any { it.name.contains("Vocals Crisp Modern") })
        assertTrue(afterFirst.any { it.name.contains("EDM Festival Punch") })
        assertTrue(afterFirst.any { it.name.contains("De-Sibilance + Warm Clean") })
        assertTrue(afterFirst.any { it.name.contains("Studio Archival WAV 24-bit / 96 kHz") })

        // Calling again must insert 0 duplicates
        val insertedSecond = repository.ensureCuratedPresetsSeeded()
        assertEquals(0, insertedSecond)

        // Duplicating creates unique "(Copie)" then "(Copie 2)"
        val sample = afterFirst.first { it.name.contains("Vocals Crisp Modern") }
        val copy1 = repository.duplicatePreset(sample)
        val copy2 = repository.duplicatePreset(sample)
        assertTrue(copy1.name.endsWith("(Copie)"))
        assertTrue(copy2.name.endsWith("(Copie 2)"))
        assertFalse(copy1.isBuiltIn)

        // Importing duplicate JSON entries must not duplicate existing presets
        val dupJson = JSONObject().put(
            "presets",
            JSONArray().put(
                JSONObject()
                    .put("name", sample.name)
                    .put("module_id", sample.moduleId)
                    .put("description", sample.description)
                    .put("parameters_json", sample.parametersJson)
            )
        ).toString()
        assertEquals(0, repository.importPresetsJson(dupJson))

        // A/B Parameter Diffs highlight differences against current params
        val masterDiffs = computePresetParamDiffs(
            preset = afterFirst.first { it.name.contains("EDM Festival Punch") },
            currentMaster = MasterParams(targetLufs = -14.0f, compRatio = 2.5f)
        )
        assertTrue(masterDiffs.any { it.label == "Cible LUFS" && it.changed && it.presetValue.contains("-9.5") })

        val cleanDiffs = computePresetParamDiffs(
            preset = afterFirst.first { it.name.contains("De-Hum EU 50 Hz") },
            currentClean = CleanParams(deHumEnabled = false)
        )
        assertTrue(cleanDiffs.any { it.label == "De-Hum" && it.changed && it.presetValue == "50 Hz" })

        val exportDiffs = computePresetParamDiffs(
            preset = PresetEntity(
                name = "Test FLAC",
                moduleId = ModuleType.EXPORT.id,
                description = "",
                parametersJson = """{"format":"FLAC","sampleRate":48000,"channels":2}""",
                isBuiltIn = false,
                updatedAt = 0L
            ),
            currentExport = ExportParams(format = ExportFormat.WAV_24, sampleRate = 44100, channels = 2)
        )
        assertTrue(exportDiffs.any { it.label == "Format" && it.changed })
        assertTrue(exportDiffs.any { it.label == "Fréquence" && it.changed })
    }

    @Test
    fun `QuickActionsCenter and SmartContextAdvisor produce telemetry and module aware recommendations`() {
        val track = AudioTrackItem(
            id = 77L,
            displayName = "Vocal Take.wav",
            filePath = "/tmp/vocal_take.wav",
            format = "wav",
            codec = "pcm_s24le",
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            durationMs = 45_000L,
            sizeBytes = 5_000_000L,
            sha256 = "abc123",
            artist = ""
        )
        val clippedAnalysis = AnalysisResult(
            fileName = "Vocal Take.wav",
            filePath = "/tmp/vocal_take.wav",
            format = "wav",
            codec = "pcm_s24le",
            containerDetails = "PCM",
            durationMs = 45_000L,
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 2304,
            sizeBytes = 5_000_000L,
            samplePeakDbfs = 0.0,
            truePeakDbtp = 0.3,
            rmsDbfs = -15.0,
            lufsIntegrated = -18.5,
            lufsShortTermMax = -13.0,
            loudnessRangeLu = 5.5,
            crestFactorDb = 11.0,
            dcOffsetDb = -70.0,
            dcOffsetLinear = 0.0,
            stereoCorrelation = 0.9,
            clippingSamples = 18L,
            clippingEvents = 4,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = List(10) { -18.0 },
            waveformPeaks = List(96) { 0.5f },
            sha256 = "abc123",
            issues = listOf("Clipping")
        )

        val unanalyzedRecs = QuickActionsCenter.recommendActionsFromAnalysis(track, null)
        assertEquals("analyze", unanalyzedRecs.first().actionId)
        assertEquals(29, QuickActionsCenter.allActions.size)
        assertTrue(QuickActionsCenter.allActions.map { it.targetModule }.toSet().containsAll(ModuleType.entries))

        val clippedRecs = QuickActionsCenter.recommendActionsFromAnalysis(track, clippedAnalysis, ModuleType.VOCAL_STUDIO)
        assertTrue(clippedRecs.any { it.actionId == "clean_restore" })
        assertTrue(clippedRecs.any { it.actionId == "mastering" })
        assertTrue(clippedRecs.any { it.actionId == "metadata" })

        val masterPopup = SmartContextAdvisor.buildSnapshot(
            activeModule = ModuleType.MASTER,
            activeTrack = track,
            analysis = clippedAnalysis,
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertTrue(masterPopup.actions.any { it.id == SmartContextActionId.PRESETS })
        assertTrue(masterPopup.actions.any { it.id == SmartContextActionId.COMPARE_AB })

        val vocalPopup = SmartContextAdvisor.buildSnapshot(
            activeModule = ModuleType.VOCAL_STUDIO,
            activeTrack = track,
            analysis = clippedAnalysis.copy(clippingSamples = 0L, truePeakDbtp = -1.2, lufsIntegrated = -14.2),
            playback = PlaybackState(),
            activeJob = ActiveJobState(),
            selectedTheme = UaoThemeId.DARK_STUDIO,
            fileExistsOverride = true
        )
        assertTrue(vocalPopup.actions.any { it.id == SmartContextActionId.AUDIO_EDITOR })
    }
}
