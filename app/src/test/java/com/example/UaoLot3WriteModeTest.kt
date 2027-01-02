package com.example

import com.example.core.audio.WavCodec
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import com.example.core.storage.ProcessingWriteMode
import com.example.core.storage.SafeWriteModeEngine
import com.example.core.storage.SimulatedWriteFault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * LOT 3 — Verification suite for Non-destructive default mode, opt-in Destructive replace
 * with pre-swap integrity validation, simulated fault rollback (write / disk full / permission /
 * promote failure), audit journal, lossy re-encoding warning, metadata preservation hook,
 * and recoverable Trash / Restore.
 */
class UaoLot3WriteModeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun setupDirs(): Triple<File, File, File> {
        val root = tempFolder.newFolder("uao_root")
        val music = File(root, "MUSIC").apply { mkdirs() }
        val backups = File(root, "BACKUPS").apply { mkdirs() }
        val reports = File(root, "REPORTS").apply { mkdirs() }
        return Triple(root, music, backups).also { reports.mkdirs() }
    }

    @Test
    fun defaultWriteMode_isNonDestructive() {
        assertEquals(ProcessingWriteMode.NON_DESTRUCTIVE, ProcessingWriteMode.fromId(null))
        assertEquals(ProcessingWriteMode.NON_DESTRUCTIVE, ProcessingWriteMode.fromId("unknown"))
        assertEquals(ProcessingWriteMode.DESTRUCTIVE_REPLACE, ProcessingWriteMode.fromId("destructive_replace"))
    }

    @Test
    fun lossyFormats_emitExplicitQualityWarning_whileLosslessDoNot() {
        assertTrue(SafeWriteModeEngine.isLossyFormat("mp3"))
        assertTrue(SafeWriteModeEngine.isLossyFormat("AAC"))
        assertTrue(SafeWriteModeEngine.isLossyFormat(".m4a"))
        assertTrue(SafeWriteModeEngine.isLossyFormat("opus"))
        assertTrue(SafeWriteModeEngine.isLossyFormat("ogg"))
        assertNotNull(SafeWriteModeEngine.lossyWarningMessage("MP3"))
        assertNotNull(SafeWriteModeEngine.lossyWarningMessage("aac"))

        assertFalse(SafeWriteModeEngine.isLossyFormat("wav"))
        assertFalse(SafeWriteModeEngine.isLossyFormat("flac"))
        assertNull(SafeWriteModeEngine.lossyWarningMessage("wav"))
        assertNull(SafeWriteModeEngine.lossyWarningMessage("flac"))
    }

    @Test
    fun simulatedFaults_writeDiskFullPermissionPromote_leaveOriginalByteIdentical() {
        val (root, music, backups) = setupDirs()
        val journal = File(root, "REPORTS/journal.log")

        for (fault in SimulatedWriteFault.entries) {
            val original = File(music, "orig_${fault.name}.wav")
            val candidate = File(root, "cand_${fault.name}.wav")
            WavCodec.generateSyntheticWav(original, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 0.5, bitsPerSample = 16)
            WavCodec.generateSyntheticWav(candidate, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 0.6, bitsPerSample = 16)
            val originalSha = PathSecurity.sha256(original)

            val res = SafeWriteModeEngine.replaceWithRollback(
                originalFile = original,
                candidateFile = candidate,
                backupDir = backups,
                rootGuard = root,
                journalFile = journal,
                keepBackup = true,
                operationLabel = "TEST_${fault.name}",
                simulatedFault = fault
            )

            assertFalse("Fault $fault must abort replacement", res.ok)
            assertTrue("Fault $fault must keep/restore original", res.restoredOriginal)
            assertEquals("Fault $fault must leave original SHA-256 unchanged", originalSha, PathSecurity.sha256(original))
        }
        assertTrue("Journal must record every aborted fault", journal.exists())
        val logText = journal.readText()
        assertTrue("Expected ROLLED_BACK_PERMISSION in journal:\n$logText", logText.contains("ROLLED_BACK_PERMISSION"))
        assertTrue("Expected ROLLED_BACK_DISK_FULL in journal:\n$logText", logText.contains("ROLLED_BACK_DISK_FULL"))
        assertTrue("Expected ROLLED_BACK_OK in journal:\n$logText", logText.contains("ROLLED_BACK_OK"))
    }

    @Test
    fun corruptCandidate_rejectedBeforeTouchingOriginal() {
        val (root, music, backups) = setupDirs()
        val journal = File(root, "REPORTS/journal.log")
        val original = File(music, "safe.wav")
        val corrupt = File(root, "corrupt.wav")
        WavCodec.generateSyntheticWav(original, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 0.5, bitsPerSample = 24)
        corrupt.writeBytes("NOT_A_VALID_WAV_HEADER_012345678901234567890123456789012345".toByteArray())
        val originalSha = PathSecurity.sha256(original)

        val res = SafeWriteModeEngine.replaceWithRollback(
            originalFile = original,
            candidateFile = corrupt,
            backupDir = backups,
            rootGuard = root,
            journalFile = journal
        )
        assertFalse(res.ok)
        assertEquals(originalSha, PathSecurity.sha256(original))
        assertTrue(journal.readText().contains("REJECTED_INVALID_CANDIDATE"))
        assertEquals("No backup should be needed when candidate is rejected upfront", 0, backups.listFiles()?.size ?: 0)
    }

    @Test
    fun validReplacement_replacesOriginal_keepsBackup_preservesMetadata_andLogsJournal() {
        val (root, music, backups) = setupDirs()
        val journal = File(root, "REPORTS/journal.log")
        val original = File(music, "song.wav")
        val candidate = File(root, "song_master.wav")
        WavCodec.generateSyntheticWav(original, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 0.5, bitsPerSample = 24)
        WavCodec.generateSyntheticWav(candidate, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 0.7, bitsPerSample = 24)
        val originalSha = PathSecurity.sha256(original)
        val candidateSha = PathSecurity.sha256(candidate)

        var metadataHookCalled = false
        val res = SafeWriteModeEngine.replaceWithRollback(
            originalFile = original,
            candidateFile = candidate,
            backupDir = backups,
            rootGuard = root,
            journalFile = journal,
            keepBackup = true,
            operationLabel = "MASTER",
            preserveMetadataHook = { orig, staged ->
                metadataHookCalled = orig.exists() && staged.exists()
                true
            }
        )

        assertTrue("Expected ok=true, got error=${res.errorMessage} journal=${res.journalEntry}", res.ok)
        assertTrue(metadataHookCalled)
        assertTrue(res.metadataPreserved)
        assertEquals(candidateSha, PathSecurity.sha256(original))
        assertNotNull(res.backupFile)
        assertEquals(originalSha, PathSecurity.sha256(res.backupFile!!))
        assertTrue(journal.readText().contains("REPLACED_BACKUP_KEPT"))
    }

    @Test
    fun validReplacement_withoutKeepBackup_deletesTempBackupAfterValidation() {
        val (root, music, backups) = setupDirs()
        val journal = File(root, "REPORTS/journal.log")
        val original = File(music, "track.wav")
        val candidate = File(root, "track_clean.wav")
        WavCodec.generateSyntheticWav(original, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 0.4, bitsPerSample = 16)
        WavCodec.generateSyntheticWav(candidate, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 0.4, bitsPerSample = 16)

        val res = SafeWriteModeEngine.replaceWithRollback(
            originalFile = original,
            candidateFile = candidate,
            backupDir = backups,
            rootGuard = root,
            journalFile = journal,
            keepBackup = false,
            operationLabel = "CLEAN"
        )
        assertTrue("Expected ok=true, got error=${res.errorMessage} journal=${res.journalEntry}", res.ok)
        assertNull(res.backupFile)
        assertEquals(0, backups.listFiles()?.size ?: 0)
        assertTrue(journal.readText().contains("REPLACED_OK"))
    }

    @Test
    fun softDeleteAndRestore_preservesAudioByteForByte() {
        val (root, music, _) = setupDirs()
        val trash = File(root, "TRASH").apply { mkdirs() }
        val trackFile = File(music, "keep_me.wav")
        WavCodec.generateSyntheticWav(trackFile, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 0.5, bitsPerSample = 24)
        val originalSha = PathSecurity.sha256(trackFile)

        val trashed = SafeWriteModeEngine.moveToTrash(42L, "keep_me.wav", trackFile, trash, root)
        assertNotNull(trashed)
        assertFalse("Original path should be empty after soft delete", trackFile.exists())
        assertTrue("Trashed file must exist", File(trashed!!.trashedPath).exists())

        val restored = SafeWriteModeEngine.restoreFromTrash(trashed, root)
        assertNotNull(restored)
        assertTrue(restored!!.exists())
        assertEquals(originalSha, PathSecurity.sha256(restored))
        assertFalse("Trash copy should be removed after restore", File(trashed.trashedPath).exists())
    }
}
