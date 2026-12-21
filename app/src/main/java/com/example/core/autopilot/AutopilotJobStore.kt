package com.example.core.autopilot

import android.os.StatFs
import com.example.core.ai.ModelOrchestrator
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AutopilotCheckpoint(
    val jobId: String,
    val trackId: Long,
    val trackName: String,
    val goalId: String,
    val automationLevel: AutomationLevel,
    val currentWavPath: String,
    val completedStepNames: List<String>,
    val status: String, // "PAUSED", "RUNNING", "CANCELED"
    val updatedAt: Long = System.currentTimeMillis()
)

data class StorageHeadroomCheck(
    val ok: Boolean,
    val freeMb: Long,
    val requiredMb: Long,
    val message: String
)

/**
 * Crash-safe checkpoint store + resource/storage/RAM guard for Autopilot V5.0.
 * - Uses atomic temp->rename writes in UAO-DATA/TEMP/autopilot_checkpoint.json
 * - Checks free filesystem headroom via StatFs before launching multi-stage DSP
 * - Releases any resident ML runtime via ModelOrchestrator.unloadCurrent()
 */
object AutopilotJobStore {

    private const val CHECKPOINT_FILE = "autopilot_checkpoint.json"
    const val MIN_REQUIRED_MB = 32L

    fun saveCheckpoint(tempDir: File, checkpoint: AutopilotCheckpoint) {
        tempDir.mkdirs()
        val obj = JSONObject().apply {
            put("jobId", checkpoint.jobId)
            put("trackId", checkpoint.trackId)
            put("trackName", checkpoint.trackName)
            put("goalId", checkpoint.goalId)
            put("automationLevel", checkpoint.automationLevel.name)
            put("currentWavPath", checkpoint.currentWavPath)
            put("completedStepNames", JSONArray(checkpoint.completedStepNames))
            put("status", checkpoint.status)
            put("updatedAt", checkpoint.updatedAt)
        }
        val tmp = File(tempDir, "$CHECKPOINT_FILE.tmp")
        val target = File(tempDir, CHECKPOINT_FILE)
        tmp.writeText(obj.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(obj.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun loadCheckpoint(tempDir: File): AutopilotCheckpoint? {
        val file = File(tempDir, CHECKPOINT_FILE)
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val stepsArr = obj.optJSONArray("completedStepNames") ?: JSONArray()
            val completed = buildList {
                for (i in 0 until stepsArr.length()) add(stepsArr.getString(i))
            }
            val levelName = obj.optString("automationLevel", AutomationLevel.AUTO_INTELLIGENT.name)
            val level = AutomationLevel.entries.firstOrNull { it.name == levelName } ?: AutomationLevel.AUTO_INTELLIGENT
            AutopilotCheckpoint(
                jobId = obj.getString("jobId"),
                trackId = obj.getLong("trackId"),
                trackName = obj.optString("trackName"),
                goalId = obj.optString("goalId", AutopilotGoal.STREAMING_RELEASE.id),
                automationLevel = level,
                currentWavPath = obj.optString("currentWavPath"),
                completedStepNames = completed,
                status = obj.optString("status", "PAUSED"),
                updatedAt = obj.optLong("updatedAt", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clearCheckpoint(tempDir: File) {
        val file = File(tempDir, CHECKPOINT_FILE)
        if (file.exists()) file.delete()
        val tmp = File(tempDir, "$CHECKPOINT_FILE.tmp")
        if (tmp.exists()) tmp.delete()
    }

    fun checkAvailableStorageMb(dir: File, requiredMb: Long = MIN_REQUIRED_MB): StorageHeadroomCheck {
        return try {
            dir.mkdirs()
            val stat = StatFs(dir.absolutePath)
            val availableBytes = if (stat.totalBytes > 0L) {
                stat.availableBytes
            } else {
                // Robolectric ShadowStatFs defaults to 0/0 unless explicitly registered; query JVM usableSpace.
                dir.usableSpace
            }
            val freeMb = availableBytes / (1024L * 1024L)
            if (freeMb < requiredMb) {
                StorageHeadroomCheck(
                    ok = false,
                    freeMb = freeMb,
                    requiredMb = requiredMb,
                    message = "Insufficient storage space: ${freeMb} MB free (minimum ${requiredMb} MB required for non-destructive temp buffers)."
                )
            } else {
                StorageHeadroomCheck(
                    ok = true,
                    freeMb = freeMb,
                    requiredMb = requiredMb,
                    message = "Storage headroom OK (${freeMb} MB free)."
                )
            }
        } catch (e: Exception) {
            val freeMb = dir.usableSpace / (1024L * 1024L)
            StorageHeadroomCheck(
                ok = freeMb >= requiredMb || dir.totalSpace == 0L,
                freeMb = freeMb,
                requiredMb = requiredMb,
                message = "Storage headroom check via File.usableSpace (${freeMb} MB free)."
            )
        }
    }

    fun acquireSingleHeavyEngineLock() {
        ModelOrchestrator.unloadCurrent()
    }

    fun validateCheckpointResumeWav(tempDir: File, dataRoot: File, wavPath: String): Boolean {
        if (wavPath.isBlank()) return false
        val f = File(wavPath)
        return try {
            f.exists() && f.length() > 44L && (f.canonicalPath.startsWith(dataRoot.canonicalPath) || f.canonicalPath.startsWith(tempDir.canonicalPath))
        } catch (_: Exception) {
            false
        }
    }
}
