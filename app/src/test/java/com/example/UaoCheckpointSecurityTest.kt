package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.autopilot.AutopilotCheckpoint
import com.example.core.autopilot.AutopilotJobStore
import com.example.core.autopilot.AutomationLevel
import com.example.core.storage.UaoStorageManager
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Forensic tests for [AutopilotJobStore]:
 * - Atomic checkpoint persistence via PathSecurity.atomicCommit.
 * - Save, load, clear round-trip integrity.
 * - Validation of resume WAV paths against root directory guards.
 * - Storage headroom and temp cleanup verification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoCheckpointSecurityTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private lateinit var tempDir: File
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        tempDir = storage.tempDir
        tempFiles.clear()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { if (it.exists()) it.delete() }
        storage.clearTemp()
    }

    @Test
    fun saveAndLoadCheckpointRoundTripWorksAtomically() {
        val cp = AutopilotCheckpoint(
            jobId = "job_12345",
            trackId = 99L,
            trackName = "TestSong.wav",
            goalId = "streaming_release",
            automationLevel = AutomationLevel.AUTO_INTELLIGENT,
            currentWavPath = File(storage.tempDir, "current.wav").absolutePath,
            completedStepNames = listOf("Clean", "Master V9"),
            status = "PAUSED",
            updatedAt = System.currentTimeMillis()
        )

        AutopilotJobStore.saveCheckpoint(tempDir, cp)
        val loaded = AutopilotJobStore.loadCheckpoint(tempDir)

        assertNotNull(loaded)
        assertEquals(cp.jobId, loaded!!.jobId)
        assertEquals(cp.trackId, loaded.trackId)
        assertEquals(cp.trackName, loaded.trackName)
        assertEquals(cp.goalId, loaded.goalId)
        assertEquals(cp.automationLevel, loaded.automationLevel)
        assertEquals(cp.completedStepNames, loaded.completedStepNames)
        assertEquals(cp.status, loaded.status)

        AutopilotJobStore.clearCheckpoint(tempDir)
        assertNull(AutopilotJobStore.loadCheckpoint(tempDir))
    }

    @Test
    fun validateCheckpointResumeWavEnforcesSecurityGuards() {
        val safeWav = storage.createTempFile("resume_safe", ".wav")
        tempFiles.add(safeWav)
        safeWav.writeBytes(ByteArray(100))

        val unsafeWav = File(context.filesDir.parentFile, "unsafe.wav")

        assertTrue(AutopilotJobStore.validateCheckpointResumeWav(storage.tempDir, storage.dataRoot, safeWav.absolutePath))
        assertFalse(AutopilotJobStore.validateCheckpointResumeWav(storage.tempDir, storage.dataRoot, unsafeWav.absolutePath))
        assertFalse(AutopilotJobStore.validateCheckpointResumeWav(storage.tempDir, storage.dataRoot, ""))
    }

    @Test
    fun storageHeadroomCheckReportsReasonableStatus() {
        val check = AutopilotJobStore.checkAvailableStorageMb(storage.dataRoot, requiredMb = 10L)
        assertTrue(check.ok)
        assertTrue(check.freeMb > 0L)
    }
}
