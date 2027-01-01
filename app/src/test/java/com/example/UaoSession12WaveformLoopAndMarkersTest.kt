package com.example

import com.example.core.dsp.AudioEditorEngine
import com.example.core.dsp.EditorOpType
import com.example.core.dsp.EditorProjectSnapshot
import com.example.core.dsp.EditorStepRecord
import com.example.core.dsp.LabeledWaveformMarker
import com.example.core.playback.computeRegionLoopSeekMs
import com.example.ui.components.WaveformCompareMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSession12WaveformLoopAndMarkersTest {

    @Test
    fun computeRegionLoopSeekMs_respectsEnabledAndBounds() {
        // Disabled -> never wraps
        assertNull(computeRegionLoopSeekMs(5000, 10000, 1000, 4000, enabled = false))
        // Missing bounds -> never wraps
        assertNull(computeRegionLoopSeekMs(5000, 10000, null, 4000, enabled = true))
        assertNull(computeRegionLoopSeekMs(5000, 10000, 1000, null, enabled = true))
        // Tiny span (< 100 ms) -> never wraps
        assertNull(computeRegionLoopSeekMs(1050, 10000, 1000, 1080, enabled = true))
        // Before end -> no jump
        assertNull(computeRegionLoopSeekMs(3999, 10000, 1000, 4000, enabled = true))
        // At or after end -> wraps to start
        assertEquals(1000, computeRegionLoopSeekMs(4000, 10000, 1000, 4000, enabled = true))
        assertEquals(1000, computeRegionLoopSeekMs(4350, 10000, 1000, 4000, enabled = true))
        // Clamped against durationMs
        assertEquals(2000, computeRegionLoopSeekMs(8000, 8000, 2000, 12000, enabled = true))
    }

    @Test
    fun exportAndImportProjectJson_roundTripsV2LabeledMarkersAndHistory() {
        val snapshot = EditorProjectSnapshot(
            trackName = "morocco_demo.wav",
            startFraction = 0.12f,
            endFraction = 0.84f,
            markers = listOf(0.10f, 0.45f, 0.78f),
            history = listOf(
                EditorStepRecord(
                    op = EditorOpType.TRIM,
                    startFraction = 0.12f,
                    endFraction = 0.84f,
                    paramDb = 1.5f,
                    fadeMs = 350,
                    timestamp = 1700000000000L
                )
            ),
            labeledMarkers = listOf(
                LabeledWaveformMarker(0.45f, "Refrain", 1700000000002L),
                LabeledWaveformMarker(0.10f, "Intro", 1700000000001L),
                LabeledWaveformMarker(0.78f, "Outro", 1700000000003L)
            )
        )

        val json = AudioEditorEngine.exportProjectJson(snapshot)
        assertTrue(json.contains("uao_editor_project_v1"))
        assertTrue(json.contains("labeledMarkers"))

        val restored = AudioEditorEngine.importProjectJson(json)
        assertNotNull(restored)
        restored!!
        assertEquals("morocco_demo.wav", restored.trackName)
        assertEquals(0.12f, restored.startFraction, 0.001f)
        assertEquals(0.84f, restored.endFraction, 0.001f)
        assertEquals(3, restored.labeledMarkers.size)
        // Sorted by fraction
        assertEquals("Intro", restored.labeledMarkers[0].label)
        assertEquals("Refrain", restored.labeledMarkers[1].label)
        assertEquals("Outro", restored.labeledMarkers[2].label)
        assertEquals(1, restored.history.size)
        assertEquals(EditorOpType.TRIM, restored.history[0].op)
    }

    @Test
    fun importProjectJson_supportsLegacyV1FloatMarkersAndRejectsMalformedJson() {
        val legacyV1 = """
            {
              "trackName": "legacy_track.wav",
              "startFraction": 0.2,
              "endFraction": 0.9,
              "markers": [0.5, 0.1],
              "history": []
            }
        """.trimIndent()

        val parsed = AudioEditorEngine.importProjectJson(legacyV1)
        assertNotNull(parsed)
        parsed!!
        assertEquals("legacy_track.wav", parsed.trackName)
        assertEquals(2, parsed.labeledMarkers.size)
        assertEquals(0.1f, parsed.labeledMarkers[0].fraction, 0.001f)
        assertEquals("Marqueur 1", parsed.labeledMarkers[0].label)
        assertEquals(0.5f, parsed.labeledMarkers[1].fraction, 0.001f)
        assertEquals("Marqueur 2", parsed.labeledMarkers[1].label)

        // Malformed JSON returns null safely
        assertNull(AudioEditorEngine.importProjectJson("{ not valid json"))
        assertNull(AudioEditorEngine.importProjectJson(""))
    }

    @Test
    fun waveformCompareMode_exposesExpectedModes() {
        val entries = WaveformCompareMode.entries
        assertEquals(3, entries.size)
        assertTrue(entries.contains(WaveformCompareMode.A_ONLY))
        assertTrue(entries.contains(WaveformCompareMode.B_ONLY))
        assertTrue(entries.contains(WaveformCompareMode.OVERLAY))
    }

    @Test
    fun editorOpType_labelsAreInFrench() {
        val labels = EditorOpType.entries.map { it.label }
        assertTrue(labels.any { it.contains("Couper") })
        assertTrue(labels.any { it.contains("Normaliser") })
        assertTrue(labels.any { it.contains("Fondu") })
        assertTrue(labels.any { it.contains("Inverser") })
    }
}
