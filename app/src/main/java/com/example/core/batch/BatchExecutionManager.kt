package com.example.core.batch

import com.example.core.models.BatchItemStatus
import com.example.core.models.BatchQueueItem
import com.example.core.models.ModuleType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BatchCheckpoint(
    val module: ModuleType,
    val items: List<BatchQueueItem>,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Atomic, crash-safe JSON checkpoint store for sequential multi-track batch queues.
 * Enables safe resume/recovery after pause or OS process death without re-processing completed items.
 */
object BatchExecutionManager {

    private const val FILE_NAME = "batch_checkpoint.json"

    fun saveCheckpoint(dir: File, module: ModuleType, items: List<BatchQueueItem>) {
        dir.mkdirs()
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("trackId", item.trackId)
                put("displayName", item.displayName)
                put("status", item.status.name)
                put("progress", item.progress.toDouble())
                put("outputPath", item.outputPath ?: "")
                put("message", item.message)
            })
        }
        val root = JSONObject().apply {
            put("module", module.name)
            put("updatedAt", System.currentTimeMillis())
            put("items", arr)
        }
        val tmp = File(dir, "$FILE_NAME.tmp")
        val target = File(dir, FILE_NAME)
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun loadCheckpoint(dir: File): BatchCheckpoint? {
        val file = File(dir, FILE_NAME)
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val moduleName = root.optString("module", ModuleType.MASTER.name)
            val module = ModuleType.entries.firstOrNull { it.name == moduleName } ?: ModuleType.MASTER
            val arr = root.getJSONArray("items")
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val stName = obj.optString("status", BatchItemStatus.PENDING.name)
                    val st = BatchItemStatus.entries.firstOrNull { it.name == stName } ?: BatchItemStatus.PENDING
                    add(
                        BatchQueueItem(
                            trackId = obj.getLong("trackId"),
                            displayName = obj.optString("displayName"),
                            status = st,
                            progress = obj.optDouble("progress", 0.0).toFloat(),
                            outputPath = obj.optString("outputPath").takeIf { it.isNotBlank() },
                            message = obj.optString("message")
                        )
                    )
                }
            }
            BatchCheckpoint(module, items, root.optLong("updatedAt", 0L))
        } catch (_: Exception) {
            null
        }
    }

    fun clearCheckpoint(dir: File) {
        val file = File(dir, FILE_NAME)
        if (file.exists()) file.delete()
    }
}
