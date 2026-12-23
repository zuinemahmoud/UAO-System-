package com.example.core.autopilot

import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ProcessingCheckpoint(
    val jobId: String,
    val commandText: String,
    val mode: DinControlMode,
    val goalId: String,
    val sourceFilePath: String,
    val sourceSha256: String,
    val workingAudioPath: String,
    val canonicalMasterPath: String?,
    val completedStages: List<String>,
    val stageNotes: Map<String, String>,
    val status: String, // "RUNNING", "PAUSED", "PAUSED_AWAITING_APPROVAL", "CANCELED", "COMPLETED", "FAILED"
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("jobId", jobId)
        put("commandText", commandText)
        put("mode", mode.name)
        put("goalId", goalId)
        put("sourceFilePath", sourceFilePath)
        put("sourceSha256", sourceSha256)
        put("workingAudioPath", workingAudioPath)
        put("canonicalMasterPath", canonicalMasterPath ?: JSONObject.NULL)
        put("completedStages", JSONArray(completedStages))
        put("stageNotes", JSONObject(stageNotes))
        put("status", status)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJsonObject(o: JSONObject): ProcessingCheckpoint {
            val stagesArr = o.optJSONArray("completedStages") ?: JSONArray()
            val stages = buildList {
                for (i in 0 until stagesArr.length()) add(stagesArr.getString(i))
            }
            val notesObj = o.optJSONObject("stageNotes")
            val notes = linkedMapOf<String, String>()
            if (notesObj != null) {
                val keys = notesObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    notes[k] = notesObj.optString(k)
                }
            }
            val modeName = o.optString("mode", DinControlMode.AUTOMATIQUE.name)
            val mode = DinControlMode.entries.firstOrNull { it.name == modeName } ?: DinControlMode.AUTOMATIQUE
            val masterPath = if (o.isNull("canonicalMasterPath")) null
            else o.optString("canonicalMasterPath").takeIf { it.isNotBlank() }

            return ProcessingCheckpoint(
                jobId = o.getString("jobId"),
                commandText = o.optString("commandText", DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE),
                mode = mode,
                goalId = o.optString("goalId", AutopilotGoal.STREAMING_RELEASE.id),
                sourceFilePath = o.getString("sourceFilePath"),
                sourceSha256 = o.getString("sourceSha256"),
                workingAudioPath = o.optString("workingAudioPath"),
                canonicalMasterPath = masterPath,
                completedStages = stages,
                stageNotes = notes,
                status = o.optString("status", "PAUSED"),
                updatedAt = o.optLong("updatedAt", 0L)
            )
        }
    }
}

/**
 * V7 Crash-safe atomic checkpoint persistence (`uao_v7_din_checkpoint.json`).
 * Writes to temp file + fsync-safe rename via [PathSecurity.atomicCommit].
 */
object ProcessingCheckpointStore {

    private const val FILE_NAME = "uao_v7_din_checkpoint.json"

    fun save(tempDir: File, checkpoint: ProcessingCheckpoint): File {
        tempDir.mkdirs()
        val tmp = File(tempDir, "$FILE_NAME.tmp.${System.nanoTime()}")
        val target = File(tempDir, FILE_NAME)
        tmp.writeText(checkpoint.toJsonObject().toString(2), Charsets.UTF_8)
        PathSecurity.commitCheckpoint(tmp, target, tempDir)
        return target
    }

    fun load(tempDir: File): ProcessingCheckpoint? {
        val f = File(tempDir, FILE_NAME)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            ProcessingCheckpoint.fromJsonObject(JSONObject(f.readText(Charsets.UTF_8)))
        } catch (_: Exception) {
            null
        }
    }

    fun validateIntegrityForResume(checkpoint: ProcessingCheckpoint, dataRoot: File, tempDir: File): Boolean {
        val src = File(checkpoint.sourceFilePath)
        if (!src.exists() || !src.isFile) return false
        val actualSha = PathSecurity.sha256(src)
        if (actualSha.isBlank() || actualSha != checkpoint.sourceSha256) return false

        val working = File(checkpoint.workingAudioPath)
        if (!working.exists() || working.length() <= 44L) return false
        return try {
            val wCan = working.canonicalPath
            val rootCan = dataRoot.canonicalPath
            val tmpCan = tempDir.canonicalPath
            wCan.startsWith(rootCan) || wCan.startsWith(tmpCan) || wCan == src.canonicalPath
        } catch (_: Exception) {
            false
        }
    }

    fun clear(tempDir: File) {
        File(tempDir, FILE_NAME).let { if (it.exists()) it.delete() }
        tempDir.listFiles { _, name -> name.startsWith("$FILE_NAME.tmp") }?.forEach { it.delete() }
    }
}
