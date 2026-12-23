package com.example

import com.example.core.security.PathSecurity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Forensic P0 tests for [PathSecurity]:
 * 1. atomicCreateNew refuses existing targets without touching them.
 * 2. Simulated move failure triggers backup-and-restore leaving the original intact.
 * 3. Pre-commit validator failure or missing/empty temp leaves original intact (zero partial files).
 * 4. tempFile resolving to finalTarget is rejected without deleting or modifying the file.
 * 5. Path traversal and symbolic links (file, parent directory, dangling symlink) are blocked.
 * 6. Existing target SHA-256 is identically preserved after any failure.
 * 7. Controlled checkpoint replacement succeeds atomically with zero residual staging/backup files.
 */
class UaoPathSecurityP0Test {

    private lateinit var sandboxRoot: File
    private lateinit var tempDir: File
    private lateinit var targetDir: File
    private lateinit var outsideDir: File

    @Before
    fun setUp() {
        sandboxRoot = Files.createTempDirectory("uao_p0_pathsec_").toFile()
        tempDir = File(sandboxRoot, "temp").apply { mkdirs() }
        targetDir = File(sandboxRoot, "out").apply { mkdirs() }
        outsideDir = Files.createTempDirectory("uao_p0_outside_").toFile()
    }

    @After
    fun tearDown() {
        sandboxRoot.deleteRecursively()
        outsideDir.deleteRecursively()
    }

    @Test
    fun atomicCreateNewNeverOverwritesExistingTarget() {
        val existing = File(targetDir, "master.flac")
        existing.writeText("ORIGINAL_MASTER_BYTES_V1", Charsets.UTF_8)
        val shaBefore = PathSecurity.sha256(existing)

        val candidate = File(tempDir, "new_master.flac")
        candidate.writeText("NEW_BYTES_SHOULD_NOT_OVERWRITE", Charsets.UTF_8)

        assertThrows(IOException::class.java) {
            PathSecurity.atomicCreateNew(candidate, existing, sandboxRoot)
        }

        assertTrue(existing.exists())
        assertEquals(shaBefore, PathSecurity.sha256(existing))
        assertEquals("ORIGINAL_MASTER_BYTES_V1", existing.readText(Charsets.UTF_8))
    }

    @Test
    fun simulatedAtomicMoveAndPromotionFailureRestoresPreviousFileIntact() {
        val existing = File(targetDir, "checkpoint.json")
        existing.writeText("""{"step":1,"status":"VALID_PRIOR"}""", Charsets.UTF_8)
        val shaBefore = PathSecurity.sha256(existing)

        val incoming = File(tempDir, "checkpoint.json.tmp")
        incoming.writeText("""{"step":2,"status":"INCOMING_NEW"}""", Charsets.UTF_8)

        // Allow moving existing -> backup, then fail promotion staging -> finalTarget to test rollback
        val failingPromoteMover = PathSecurity.AtomicMover { src, dst, _ ->
            if (dst.name.contains(".uao_bak.")) {
                src.renameTo(dst)
            } else if (src.name.contains(".uao_staging.")) {
                throw IOException("Simulated disk error during staging promotion")
            } else {
                false // force fallback path from initial AtomicMove attempt
            }
        }

        assertThrows(IOException::class.java) {
            PathSecurity.atomicCommitForTest(
                tempFile = incoming,
                finalTarget = existing,
                rootGuard = sandboxRoot,
                mode = PathSecurity.CommitMode.REPLACE_CONTROLLED_FILE,
                mover = failingPromoteMover
            )
        }

        // Prior valid checkpoint must be restored byte-for-byte!
        assertTrue("Original target must remain present after failed promotion", existing.exists())
        assertEquals(shaBefore, PathSecurity.sha256(existing))
        assertEquals("""{"step":1,"status":"VALID_PRIOR"}""", existing.readText(Charsets.UTF_8))
        val leftoverHidden = targetDir.listFiles { _, name ->
            name.contains(".uao_staging.") || name.contains(".uao_bak.")
        }
        assertTrue("No orphan staging/backup files should remain", leftoverHidden.isNullOrEmpty())
    }

    @Test
    fun validationFailureOrEmptyTempNeverDeletesExistingTargetAndLeavesNoPartialNewFile() {
        val existing = File(targetDir, "audio_target.wav")
        existing.writeText("PRIOR_AUDIO_CONTENT", Charsets.UTF_8)
        val shaBefore = PathSecurity.sha256(existing)

        val corruptedTemp = File(tempDir, "corrupted.wav")
        corruptedTemp.writeText("TRUNCATED_PARTIAL", Charsets.UTF_8)

        assertThrows(IOException::class.java) {
            PathSecurity.atomicReplaceControlled(corruptedTemp, existing, sandboxRoot) {
                throw IOException("Corrupt output header rejected before commit")
            }
        }
        assertEquals(shaBefore, PathSecurity.sha256(existing))

        // Also test empty temp on brand new target -> never leaves 0-byte final file
        val emptyTemp = File(tempDir, "empty.wav").apply { createNewFile() }
        val newTarget = File(targetDir, "never_created.wav")
        assertThrows(IOException::class.java) {
            PathSecurity.atomicCreateNew(emptyTemp, newTarget, sandboxRoot)
        }
        assertFalse("Empty temp must never create partial target file", newTarget.exists())
    }

    @Test
    fun selfCommitWhereTempEqualsTargetIsRejectedWithoutDeletion() {
        val file = File(targetDir, "master.wav")
        file.writeText("DO_NOT_DELETE_ME", Charsets.UTF_8)
        val shaBefore = PathSecurity.sha256(file)

        val viaDotDot = File(targetDir, "../out/master.wav")
        assertThrows(SecurityException::class.java) {
            PathSecurity.atomicCommit(viaDotDot, file, sandboxRoot)
        }

        assertTrue("Target must NEVER be deleted when temp == finalTarget", file.exists())
        assertEquals(shaBefore, PathSecurity.sha256(file))
    }

    @Test
    fun pathTraversalAndSymlinkEscapesAreBlocked() {
        val validTemp = File(tempDir, "good.wav").apply { writeText("VALID_DATA", Charsets.UTF_8) }
        val traversalTarget = File(targetDir, "../../outside_escape.wav")

        assertThrows(SecurityException::class.java) {
            PathSecurity.atomicCreateNew(validTemp, traversalTarget, sandboxRoot)
        }

        // Symlink target pointing outside rootGuard
        val outsideTarget = File(outsideDir, "secret_outside.txt").apply { writeText("OUTSIDE") }
        val symlinkInTargetDir = File(targetDir, "symlink_out.txt")
        Files.createSymbolicLink(symlinkInTargetDir.toPath(), outsideTarget.toPath())

        assertThrows(SecurityException::class.java) {
            PathSecurity.atomicCommit(validTemp, symlinkInTargetDir, sandboxRoot)
        }
        assertEquals("OUTSIDE", outsideTarget.readText())

        // Dangling symlink target inside targetDir
        val danglingLink = File(targetDir, "dangling.txt")
        Files.createSymbolicLink(danglingLink.toPath(), File(outsideDir, "does_not_exist.txt").toPath())
        assertThrows(SecurityException::class.java) {
            PathSecurity.atomicCreateNew(validTemp, danglingLink, sandboxRoot)
        }

        // Symlinked temp file pointing outside sandbox
        val symlinkTemp = File(tempDir, "symlink_temp.wav")
        Files.createSymbolicLink(symlinkTemp.toPath(), outsideTarget.toPath())
        val safeTarget = File(targetDir, "safe_out.wav")
        assertThrows(SecurityException::class.java) {
            PathSecurity.atomicCreateNew(symlinkTemp, safeTarget, sandboxRoot)
        }
        assertFalse(safeTarget.exists())
    }

    @Test
    fun controlledCheckpointReplacementAndFallbackCopyWorkCleanly() {
        val cpTarget = File(tempDir, "uao_checkpoint.json")
        cpTarget.writeText("""{"seq":1}""", Charsets.UTF_8)

        val cpTmp = File(tempDir, "uao_checkpoint.json.tmp")
        cpTmp.writeText("""{"seq":2,"ok":true}""", Charsets.UTF_8)

        // Force fallback path by refusing OS atomic move on first try, allowing staging/backup moves
        val forceFallbackMover = PathSecurity.AtomicMover { src, dst, _ ->
            if (src.name == cpTmp.name && dst.name == cpTarget.name) {
                false // simulate EXDEV / AtomicMoveNotSupportedException
            } else {
                src.renameTo(dst)
            }
        }

        PathSecurity.atomicCommitForTest(
            tempFile = cpTmp,
            finalTarget = cpTarget,
            rootGuard = sandboxRoot,
            mode = PathSecurity.CommitMode.REPLACE_CONTROLLED_FILE,
            mover = forceFallbackMover
        )

        assertTrue(cpTarget.exists())
        assertEquals("""{"seq":2,"ok":true}""", cpTarget.readText(Charsets.UTF_8))
        val residual = tempDir.listFiles { _, name ->
            name.contains(".uao_staging.") || name.contains(".uao_bak.")
        }
        assertTrue("No staging or backup artifacts left behind", residual.isNullOrEmpty())

        // Also verify public commitCheckpoint API end-to-end
        val cpTmp2 = File(tempDir, "uao_checkpoint.json.tmp2")
        cpTmp2.writeText("""{"seq":3,"verified":true}""", Charsets.UTF_8)
        PathSecurity.commitCheckpoint(cpTmp2, cpTarget, tempDir)
        assertEquals("""{"seq":3,"verified":true}""", cpTarget.readText(Charsets.UTF_8))
    }
}
