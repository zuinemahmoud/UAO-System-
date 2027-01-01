package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.live.LivePlaybackStatus
import com.example.core.live.computeAudioBufferLoadPct
import com.example.core.runtime.PerfHealthLevel
import com.example.core.runtime.PerformanceLoadMonitor
import com.example.core.runtime.classifyPerfHealth
import com.example.core.runtime.computeProcessCpuLoadPct
import com.example.core.runtime.formatMbAsGb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PerformanceHeaderMonitorTest {

    @Test
    fun computeAudioBufferLoadPct_calculatesAndClampsAccurately() {
        // 1024 frames @ 44100 Hz = ~23.22 ms budget
        val budgetNs = ((1024.0 / 44100.0) * 1_000_000_000.0).toLong()
        assertEquals(50f, computeAudioBufferLoadPct(budgetNs / 2L, 1024, 44100), 0.5f)
        assertEquals(100f, computeAudioBufferLoadPct(budgetNs, 1024, 44100), 0.5f)
        // Overload clamped at 150%
        assertEquals(150f, computeAudioBufferLoadPct(budgetNs * 3L, 1024, 44100), 0.01f)
        // Invalid inputs -> 0%
        assertEquals(0f, computeAudioBufferLoadPct(0L, 1024, 44100), 0.01f)
        assertEquals(0f, computeAudioBufferLoadPct(1000L, 0, 44100), 0.01f)
        assertEquals(0f, computeAudioBufferLoadPct(1000L, 1024, 0), 0.01f)
    }

    @Test
    fun computeProcessCpuLoadPct_scalesByCoreCountAndClamps() {
        // 4 cores, 1000 ms wall -> 4000 ms total CPU capacity. 1000 ms CPU = 25%
        assertEquals(25f, computeProcessCpuLoadPct(1000L, 1000L, 4), 0.01f)
        // Saturated 8-core device -> clamped to 100%
        assertEquals(100f, computeProcessCpuLoadPct(9500L, 1000L, 8), 0.01f)
        // Invalid inputs -> 0%
        assertEquals(0f, computeProcessCpuLoadPct(-5L, 1000L, 4), 0.01f)
        assertEquals(0f, computeProcessCpuLoadPct(100L, 0L, 4), 0.01f)
        assertEquals(0f, computeProcessCpuLoadPct(100L, 1000L, 0), 0.01f)
    }

    @Test
    fun classifyPerfHealth_applies4GbThresholdsAndUnderruns() {
        assertEquals(
            PerfHealthLevel.NOMINAL,
            classifyPerfHealth(cpuLoadPct = 20f, bufferLoadPct = 18f, ramUsedPct = 58f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.ELEVATED,
            classifyPerfHealth(cpuLoadPct = 65f, bufferLoadPct = 20f, ramUsedPct = 55f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.ELEVATED,
            classifyPerfHealth(cpuLoadPct = 20f, bufferLoadPct = 20f, ramUsedPct = 78f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.ELEVATED,
            classifyPerfHealth(cpuLoadPct = 15f, bufferLoadPct = 12f, ramUsedPct = 50f, underruns = 2, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.CRITICAL,
            classifyPerfHealth(cpuLoadPct = 88f, bufferLoadPct = 20f, ramUsedPct = 55f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.CRITICAL,
            classifyPerfHealth(cpuLoadPct = 20f, bufferLoadPct = 90f, ramUsedPct = 55f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.CRITICAL,
            classifyPerfHealth(cpuLoadPct = 20f, bufferLoadPct = 20f, ramUsedPct = 91f, underruns = 0, lowMemory = false)
        )
        assertEquals(
            PerfHealthLevel.CRITICAL,
            classifyPerfHealth(cpuLoadPct = 10f, bufferLoadPct = 5f, ramUsedPct = 40f, underruns = 0, lowMemory = true)
        )
    }

    @Test
    fun sampleOnce_propagatesLiveAudioBufferMetricsAndIdleReset() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PerformanceLoadMonitor.resetBaselineForTest()

        val activeStatus = LivePlaybackStatus(
            isPlaying = true,
            isPaused = false,
            activeTrackName = "test.wav",
            sampleRate = 48000,
            bufferSizeFrames = 2048,
            estimatedLatencyMs = 42.6,
            bufferLoadPct = 34.5f,
            dspBlockTimeMs = 7.3,
            underrunCount = 1,
            writeErrors = 0,
            streamingMode = "WAV-Direct"
        )
        val snapActive = PerformanceLoadMonitor.sampleOnce(context, activeStatus, forceRefresh = true)
        assertTrue(snapActive.isAudioStreaming)
        assertEquals(34.5f, snapActive.audioBufferLoadPct, 0.01f)
        assertEquals(2048, snapActive.audioBufferFrames)
        assertEquals(48000, snapActive.sampleRate)
        assertEquals(1, snapActive.underrunCount)
        assertEquals("WAV-Direct", snapActive.streamingMode)
        assertEquals(PerfHealthLevel.ELEVATED, snapActive.healthLevel)

        val idleStatus = activeStatus.copy(isPlaying = false, isPaused = false, bufferLoadPct = 0f, underrunCount = 0)
        val snapIdle = PerformanceLoadMonitor.sampleOnce(context, idleStatus, forceRefresh = true)
        assertFalse(snapIdle.isAudioStreaming)
        assertEquals(0f, snapIdle.audioBufferLoadPct, 0.01f)
        assertEquals("Veille", snapIdle.streamingMode)
        assertEquals("4,0", formatMbAsGb(4096L))
    }
}
