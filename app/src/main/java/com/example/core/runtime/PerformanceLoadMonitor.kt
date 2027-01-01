package com.example.core.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.example.core.live.LiveAudioPlayer
import com.example.core.live.LivePlaybackStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class PerfHealthLevel(val label: String) {
    NOMINAL("Optimal"),
    ELEVATED("Élevé"),
    CRITICAL("Critique")
}

data class PerformanceLoadSnapshot(
    val cpuLoadPct: Float = 0f,
    val cpuCores: Int = 4,
    val audioBufferLoadPct: Float = 0f,
    val audioBufferFrames: Int = 0,
    val estimatedLatencyMs: Double = 0.0,
    val dspBlockTimeMs: Double = 0.0,
    val sampleRate: Int = 44100,
    val underrunCount: Int = 0,
    val writeErrors: Int = 0,
    val isAudioStreaming: Boolean = false,
    val streamingMode: String = "Veille",
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 4096L,
    val ramAvailMb: Long = 4096L,
    val ramUsedPct: Float = 0f,
    val heapUsedMb: Long = 0L,
    val heapMaxMb: Long = 256L,
    val isLowMemory: Boolean = false,
    val is4GbClassDevice: Boolean = true,
    val healthLevel: PerfHealthLevel = PerfHealthLevel.NOMINAL,
    val sampledAtMs: Long = 0L
)

/**
 * Pure helper computing app process CPU load percentage across all logical cores.
 */
fun computeProcessCpuLoadPct(
    deltaCpuMs: Long,
    deltaWallMs: Long,
    cpuCores: Int
): Float {
    if (deltaCpuMs <= 0L || deltaWallMs <= 0L || cpuCores <= 0) return 0f
    val pct = (deltaCpuMs.toFloat() / (deltaWallMs.toFloat() * cpuCores.toFloat())) * 100f
    return pct.coerceIn(0f, 100f)
}

/**
 * Pure classifier calibrated for 4 GB RAM Android devices (Galaxy A05s / mid-range tier).
 */
fun classifyPerfHealth(
    cpuLoadPct: Float,
    bufferLoadPct: Float,
    ramUsedPct: Float,
    underruns: Int,
    lowMemory: Boolean
): PerfHealthLevel = when {
    lowMemory || cpuLoadPct >= 85f || bufferLoadPct >= 85f || ramUsedPct >= 88f -> PerfHealthLevel.CRITICAL
    cpuLoadPct >= 60f || bufferLoadPct >= 60f || ramUsedPct >= 75f || underruns > 0 -> PerfHealthLevel.ELEVATED
    else -> PerfHealthLevel.NOMINAL
}

fun formatMbAsGb(mb: Long): String {
    val gb = mb.coerceAtLeast(0L) / 1024.0
    return String.format(Locale.FRANCE, "%.1f", gb)
}

/**
 * Real-time zero-permission performance sampler for the header monitor widget.
 * Reads genuine Android process CPU time, ActivityManager memory info, ART heap,
 * and live DSP audio buffer metrics from [LiveAudioPlayer].
 */
object PerformanceLoadMonitor {

    private val lock = Any()
    private var lastCpuMs: Long = -1L
    private var lastWallMs: Long = -1L

    private val _snapshot = MutableStateFlow(PerformanceLoadSnapshot())
    val snapshot: StateFlow<PerformanceLoadSnapshot> = _snapshot.asStateFlow()

    fun sampleOnce(
        context: Context,
        liveStatus: LivePlaybackStatus = LiveAudioPlayer.status.value,
        forceRefresh: Boolean = false
    ): PerformanceLoadSnapshot {
        val nowWallMs = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
        synchronized(lock) {
            if (!forceRefresh && lastWallMs >= 0L && (nowWallMs - lastWallMs) in 0L until 750L) {
                return _snapshot.value
            }
        }
        val nowCpuMs = runCatching { Process.getElapsedCpuTime() }.getOrDefault(0L)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val cpuLoadPct = synchronized(lock) {
            val prevCpu = lastCpuMs
            val prevWall = lastWallMs
            lastCpuMs = nowCpuMs
            lastWallMs = nowWallMs
            val deltaWall = (nowWallMs - prevWall).coerceAtLeast(0L)
            if (prevCpu >= 0L && prevWall >= 0L && deltaWall in 1L..15_000L) {
                computeProcessCpuLoadPct(
                    deltaCpuMs = (nowCpuMs - prevCpu).coerceAtLeast(0L),
                    deltaWallMs = deltaWall,
                    cpuCores = cores
                )
            } else if (deltaWall > 15_000L) {
                0f
            } else {
                _snapshot.value.cpuLoadPct
            }
        }

        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(mi) }

        val hasOsMemInfo = mi.totalMem > 0L
        val totalRamMb = if (hasOsMemInfo) mi.totalMem / (1024L * 1024L) else 4096L
        val availRamMb = if (hasOsMemInfo) {
            mi.availMem.coerceIn(0L, mi.totalMem) / (1024L * 1024L)
        } else {
            totalRamMb
        }
        val usedRamMb = (totalRamMb - availRamMb).coerceAtLeast(0L)
        val ramUsedPct = if (hasOsMemInfo && totalRamMb > 0L) {
            ((usedRamMb.toFloat() / totalRamMb.toFloat()) * 100f).coerceIn(0f, 100f)
        } else {
            0f
        }

        val rt = Runtime.getRuntime()
        val heapUsedMb = ((rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)) / (1024L * 1024L)
        val heapMaxMb = (rt.maxMemory().coerceAtLeast(1L)) / (1024L * 1024L)

        val streaming = liveStatus.isPlaying && !liveStatus.isPaused
        val bufLoad = if (streaming) liveStatus.bufferLoadPct.coerceIn(0f, 150f) else 0f
        val health = classifyPerfHealth(
            cpuLoadPct = cpuLoadPct,
            bufferLoadPct = bufLoad,
            ramUsedPct = ramUsedPct,
            underruns = liveStatus.underrunCount,
            lowMemory = mi.lowMemory
        )

        val snap = PerformanceLoadSnapshot(
            cpuLoadPct = cpuLoadPct,
            cpuCores = cores,
            audioBufferLoadPct = bufLoad,
            audioBufferFrames = liveStatus.bufferSizeFrames,
            estimatedLatencyMs = liveStatus.estimatedLatencyMs,
            dspBlockTimeMs = if (streaming) liveStatus.dspBlockTimeMs else 0.0,
            sampleRate = liveStatus.sampleRate,
            underrunCount = liveStatus.underrunCount,
            writeErrors = liveStatus.writeErrors,
            isAudioStreaming = streaming,
            streamingMode = if (streaming) liveStatus.streamingMode else "Veille",
            ramUsedMb = usedRamMb,
            ramTotalMb = totalRamMb,
            ramAvailMb = availRamMb,
            ramUsedPct = ramUsedPct,
            heapUsedMb = heapUsedMb,
            heapMaxMb = heapMaxMb,
            isLowMemory = mi.lowMemory,
            is4GbClassDevice = totalRamMb <= 5120L,
            healthLevel = health,
            sampledAtMs = System.currentTimeMillis()
        )
        _snapshot.value = snap
        return snap
    }

    internal fun resetBaselineForTest() {
        synchronized(lock) {
            lastCpuMs = -1L
            lastWallMs = -1L
        }
    }
}
