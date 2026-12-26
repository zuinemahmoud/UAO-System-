package com.example

import com.example.core.library.TrackEditBadge
import com.example.core.library.TrackEditionInspector
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.data.db.OperationReportEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase7LibraryAndSinglePlayerTest {

    private fun sampleTrack(
        id: Long,
        name: String,
        path: String,
        isProcessed: Boolean,
        folderCategory: String,
        sha256: String = "abc123def456",
        parentId: Long? = null
    ) = AudioTrackItem(
        id = id,
        displayName = name,
        filePath = path,
        sourceUri = "file://$path",
        format = "flac",
        codec = "flac",
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        durationMs = 120_000L,
        sizeBytes = 12_000_000L,
        sha256 = sha256,
        importedAt = 1000L,
        isProcessed = isProcessed,
        parentTrackId = parentId,
        folderCategory = folderCategory,
        artist = if (parentId == null) "Test Artist" else "",
        album = if (parentId == null) "Test Album" else "",
        genre = if (parentId == null) "Electronic" else ""
    )

    @Test
    fun trackEditionInspectorSurfacesVerifiedFingerprintAndHistoryEntries() {
        val original = sampleTrack(
            id = 1L,
            name = "song.flac",
            path = "/tmp/music/song.flac",
            isProcessed = false,
            folderCategory = "MUSIC"
        )
        val mastered = sampleTrack(
            id = 2L,
            name = "song_master.flac",
            path = "/tmp/output/song_master.flac",
            isProcessed = true,
            folderCategory = "OUTPUT",
            sha256 = "deadbeef0123456789",
            parentId = 1L
        )
        val reports = listOf(
            OperationReportEntity(
                id = 10L,
                moduleId = ModuleType.MASTER.id,
                moduleTitle = "Mastering",
                inputName = "song.flac",
                inputPath = original.filePath,
                outputName = "song_master.flac",
                outputPath = mastered.filePath,
                status = "SUCCESS",
                summary = "-14.0 LUFS · SHA-256 vérifié",
                parametersJson = "{}",
                metricsBeforeJson = "{}",
                metricsAfterJson = "{}",
                fullReportJson = "{}",
                reportFilePath = "",
                errorMessage = "",
                timestamp = 2000L
            ),
            OperationReportEntity(
                id = 11L,
                moduleId = ModuleType.FINGERPRINT.id,
                moduleTitle = "Fingerprint",
                inputName = "song_master.flac",
                inputPath = mastered.filePath,
                outputName = "",
                outputPath = "",
                status = "SUCCESS",
                summary = "Empreinte Chromaprint calculée",
                parametersJson = "{}",
                metricsBeforeJson = "{}",
                metricsAfterJson = "{}",
                fullReportJson = "{}",
                reportFilePath = "",
                errorMessage = "",
                timestamp = 3000L
            )
        )

        val map = TrackEditionInspector.inspectAll(listOf(original, mastered), reports)
        val origInfo = map.getValue(1L)
        val outInfo = map.getValue(2L)

        assertTrue(origInfo.isOriginal)
        assertFalse(origInfo.isOutput)
        assertFalse(TrackEditBadge.VERIFIED in origInfo.badges)
        assertEquals(1, origInfo.editHistoryCount)

        assertTrue(outInfo.isOutput)
        assertTrue(TrackEditBadge.MASTERED in outInfo.badges)
        assertTrue(TrackEditBadge.FINGERPRINTED in outInfo.badges)
        assertTrue(TrackEditBadge.VERIFIED in outInfo.badges)
        assertEquals("song.flac", outInfo.parentTrackName)
        assertTrue(outInfo.inheritedTagsFromParent)
        assertEquals("Test Artist", outInfo.effectiveArtist)
        assertEquals(2, outInfo.editHistoryCount)
        assertEquals(2, outInfo.historyEntries.size)
        assertTrue(outInfo.historyEntries.first().startsWith("Fingerprint"))
    }

    @Test
    fun noUncheckedDuplicateAbAudioPlayerExistsInDialogs() {
        val vlc = File("src/main/java/com/example/ui/dialogs/VlcPlayerDialog.kt")
        val hybrid = File("src/main/java/com/example/ui/dialogs/HybridWorkflowDialog.kt")
        assertTrue("Expected VlcPlayerDialog.kt at ${vlc.absolutePath}", vlc.exists())
        assertTrue("Expected HybridWorkflowDialog.kt at ${hybrid.absolutePath}", hybrid.exists())

        val vlcSrc = vlc.readText()
        assertTrue(vlcSrc.contains("UaoApplication"))
        assertTrue(vlcSrc.contains("ownsPlayer"))

        val hybridSrc = hybrid.readText()
        assertTrue(hybridSrc.contains("UaoApplication"))
        assertTrue(hybridSrc.contains("ownsFallbackPlayer"))
    }
}
