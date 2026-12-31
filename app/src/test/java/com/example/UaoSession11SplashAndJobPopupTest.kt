package com.example

import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobStatus
import com.example.core.jobs.StudioJobType
import com.example.core.models.ModuleType
import com.example.ui.ActiveJobState
import com.example.ui.components.JobPopupMode
import com.example.ui.components.JobPopupPhase
import com.example.ui.components.StartupTiming
import com.example.ui.components.estimateRemainingMs
import com.example.ui.components.formatElapsedDuration
import com.example.ui.components.mergeJobPopupSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoSession11SplashAndJobPopupTest {

    @Test
    fun formatElapsedDurationHandlesSecondsMinutesHoursAndNegatives() {
        assertEquals("00:00", formatElapsedDuration(-500L))
        assertEquals("00:07", formatElapsedDuration(7_400L))
        assertEquals("01:25", formatElapsedDuration(85_000L))
        assertEquals("1:02:03", formatElapsedDuration(3_723_000L))
    }

    @Test
    fun estimateRemainingMsStaysTruthful() {
        assertNull(estimateRemainingMs(5_000L, null))
        assertNull(estimateRemainingMs(5_000L, 0.03f))
        assertNull(estimateRemainingMs(900L, 0.4f))
        assertNull(estimateRemainingMs(10_000L, 0.995f))

        val eta = estimateRemainingMs(elapsedMs = 4_000L, progressFraction = 0.25f)
        assertNotNull(eta)
        assertEquals(12_000L, eta)
    }

    @Test
    fun mergeJobPopupSnapshotReturnsNullWhenIdle() {
        val snap = mergeJobPopupSnapshot(
            activeJob = ActiveJobState(running = false),
            studioJobs = emptyList(),
            nowMs = 10_000L
        )
        assertNull(snap)
    }

    @Test
    fun mergeJobPopupSnapshotMergesActiveVmAndStudioJobs() {
        val vmJob = ActiveJobState(
            running = true,
            moduleTitle = "Mastering V10",
            stage = "Pass 1/2",
            progress = 0.4f,
            moduleType = ModuleType.MASTER,
            startedAtMs = 1_000L,
            fileLabel = "demo_mix.wav"
        )
        val studio1 = StudioJob(
            id = "j1",
            type = StudioJobType.MASTERING,
            title = "Mastering Studio",
            fileLabel = "demo_mix_24bit.wav",
            engineName = "UAO V10",
            status = StudioJobStatus.RUNNING,
            stepLabel = "Limiter True-Peak",
            progressFraction = 0.62f,
            startedAtMs = 1_200L
        )
        val studio2 = StudioJob(
            id = "j2",
            type = StudioJobType.EXPORT,
            title = "Export FLAC",
            status = StudioJobStatus.QUEUED,
            stepLabel = "En attente"
        )

        val snap = mergeJobPopupSnapshot(vmJob, listOf(studio1, studio2), nowMs = 5_000L)
        assertNotNull(snap)
        assertEquals(JobPopupPhase.RUNNING, snap!!.phase)
        assertEquals("Mastering V10", snap.title)
        assertEquals("Limiter True-Peak", snap.stage)
        assertEquals("demo_mix_24bit.wav", snap.fileLabel)
        assertEquals("UAO V10", snap.engineName)
        assertEquals(0.62f, snap.progressFraction!!, 0.001f)
        assertEquals(ModuleType.MASTER, snap.targetModule)
        assertEquals(1, snap.extraActiveCount)
    }

    @Test
    fun jobPopupExposesAllThreeModesAndStartupTimingIsStable() {
        assertEquals(
            listOf(JobPopupMode.BUTTON, JobPopupMode.COMPACT, JobPopupMode.EXPANDED),
            JobPopupMode.entries
        )
        assertTrue(StartupTiming.splashDurationMs(false) >= StartupTiming.splashDurationMs(true))
    }
}
