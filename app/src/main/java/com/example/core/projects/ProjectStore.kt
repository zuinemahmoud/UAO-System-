package com.example.core.projects

import androidx.core.util.AtomicFile
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class ProjectSnapshot(
    val version: Int,
    val label: String,
    val createdAt: Long,
    val linkedTrackName: String,
    val notes: String,
    val masteringStyle: String,
    val targetLufs: Float,
    val bpm: Int
)

data class UaoProject(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val artist: String = "",
    val linkedTrackPath: String = "",
    val linkedTrackName: String = "",
    val notes: String = "",
    val masteringStyle: String = "UNIVERSAL",
    val targetLufs: Float = -14.0f,
    val bpm: Int = 120,
    val updatedAt: Long = System.currentTimeMillis(),
    val snapshots: List<ProjectSnapshot> = emptyList(),
    val exportNames: List<String> = emptyList()
)

sealed class ProjectLoadResult {
    data object Empty : ProjectLoadResult()
    data class Loaded(val projects: List<UaoProject>) : ProjectLoadResult()
    data class Corrupted(val reason: String, val backupFile: File?) : ProjectLoadResult()
}

/**
 * Local transactional JSON-backed Music Project Manager with non-destructive version snapshots.
 * Uses AndroidX [AtomicFile] exclusively — never falls back to overwriting a valid target file directly,
 * and NEVER silently treats corrupted JSON as an empty library.
 */
object ProjectStore {

    private const val FILE_NAME = "uao_projects.json"

    /**
     * Reads UTF-8 text via [AtomicFile], automatically recovering from backup if an earlier write crashed.
     */
    internal fun readAtomicText(target: File): String? {
        val atomic = AtomicFile(target)
        val backup = File("${target.absolutePath}.bak")
        if (!target.exists() && !backup.exists()) return null
        return try {
            val bytes = atomic.readFully()
            if (bytes.isEmpty()) null else String(bytes, Charsets.UTF_8)
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Writes bytes transactionally via [AtomicFile].
     * On any exception during [writer], calls [AtomicFile.failWrite] so the previous valid file
     * stays untouched (and never silently writes directly over the target).
     */
    internal fun writeAtomic(target: File, writer: (java.io.FileOutputStream) -> Unit) {
        target.parentFile?.mkdirs()
        val atomic = AtomicFile(target)
        val fos = atomic.startWrite()
        try {
            writer(fos)
            fos.flush()
            try {
                fos.fd.sync()
            } catch (_: Exception) {
                // Best-effort fsync (may throw on virtual test filesystems)
            }
            atomic.finishWrite(fos)
        } catch (e: Exception) {
            atomic.failWrite(fos)
            throw e
        }
    }

    fun loadAllDetailed(projectsDir: File): ProjectLoadResult {
        val target = File(projectsDir, FILE_NAME)
        val backup = File("${target.absolutePath}.bak")
        if (!target.exists() && !backup.exists()) return ProjectLoadResult.Empty
        val text = try {
            val bytes = AtomicFile(target).readFully()
            if (bytes.isEmpty()) {
                return ProjectLoadResult.Corrupted(
                    reason = "Projects file is empty (0 bytes)",
                    backupFile = preserveCorruptCopy(target)
                )
            }
            String(bytes, Charsets.UTF_8)
        } catch (e: IOException) {
            return ProjectLoadResult.Corrupted(
                reason = "Read error: ${e.message ?: "IO failure"}",
                backupFile = preserveCorruptCopy(target)
            )
        }

        return try {
            val arr = JSONArray(text)
            val parsed = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val snapsArr = o.optJSONArray("snapshots") ?: JSONArray()
                    val snaps = buildList {
                        for (j in 0 until snapsArr.length()) {
                            val s = snapsArr.getJSONObject(j)
                            add(
                                ProjectSnapshot(
                                    version = s.optInt("version", j + 1),
                                    label = s.optString("label", "v${j + 1}"),
                                    createdAt = s.optLong("createdAt", 0L),
                                    linkedTrackName = s.optString("linkedTrackName", ""),
                                    notes = s.optString("notes", ""),
                                    masteringStyle = s.optString("masteringStyle", "UNIVERSAL"),
                                    targetLufs = s.optDouble("targetLufs", -14.0).toFloat(),
                                    bpm = s.optInt("bpm", 120)
                                )
                            )
                        }
                    }
                    val exArr = o.optJSONArray("exportNames") ?: JSONArray()
                    val exports = buildList {
                        for (k in 0 until exArr.length()) add(exArr.optString(k))
                    }
                    add(
                        UaoProject(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title", "Untitled Project"),
                            artist = o.optString("artist", ""),
                            linkedTrackPath = o.optString("linkedTrackPath", ""),
                            linkedTrackName = o.optString("linkedTrackName", ""),
                            notes = o.optString("notes", ""),
                            masteringStyle = o.optString("masteringStyle", "UNIVERSAL"),
                            targetLufs = o.optDouble("targetLufs", -14.0).toFloat(),
                            bpm = o.optInt("bpm", 120),
                            updatedAt = o.optLong("updatedAt", 0L),
                            snapshots = snaps,
                            exportNames = exports
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
            ProjectLoadResult.Loaded(parsed)
        } catch (e: Exception) {
            ProjectLoadResult.Corrupted(
                reason = "Corrupted JSON: ${e.message ?: "Parse error"}",
                backupFile = preserveCorruptCopy(target)
            )
        }
    }

    private fun preserveCorruptCopy(target: File): File? {
        if (!target.exists() || target.length() <= 0L) return null
        return try {
            val dir = target.parentFile ?: return null
            val targetHash = PathSecurity.sha256(target)
            // Avoid duplicating identical .corrupt.bak files on repeated reads/saves
            val existing = dir.listFiles { f ->
                f.isFile && f.name.startsWith("${FILE_NAME}.") && f.name.endsWith(".corrupt.bak")
            }?.firstOrNull { f ->
                f.length() == target.length() && runCatching { PathSecurity.sha256(f) == targetHash }.getOrDefault(false)
            }
            if (existing != null) return existing
            val bak = PathSecurity.uniqueNonOverwritingFile(
                dir,
                "${FILE_NAME}.${System.currentTimeMillis()}.corrupt.bak"
            )
            target.copyTo(bak, overwrite = false)
            bak
        } catch (_: Exception) {
            null
        }
    }

    fun loadAll(projectsDir: File): List<UaoProject> = when (val res = loadAllDetailed(projectsDir)) {
        is ProjectLoadResult.Loaded -> res.projects
        is ProjectLoadResult.Empty -> emptyList()
        is ProjectLoadResult.Corrupted -> emptyList()
    }

    fun saveAll(projectsDir: File, projects: List<UaoProject>, allowOverwriteCorrupt: Boolean = false) {
        val target = File(projectsDir, FILE_NAME)
        if (!allowOverwriteCorrupt && target.exists()) {
            val status = loadAllDetailed(projectsDir)
            if (status is ProjectLoadResult.Corrupted) {
                throw IllegalStateException(
                    "Refusing to overwrite corrupted projects file (${status.reason}). " +
                        "Recovery backup saved to: ${status.backupFile?.name ?: "none"}"
                )
            }
        }
        val arr = JSONArray().apply {
            projects.forEach { p -> put(toJsonObject(p)) }
        }
        val payload = arr.toString(2).toByteArray(Charsets.UTF_8)
        writeAtomic(target) { fos ->
            fos.write(payload)
        }
    }

    fun createSnapshot(project: UaoProject, label: String = ""): UaoProject {
        val nextVer = (project.snapshots.maxOfOrNull { it.version } ?: 0) + 1
        val snap = ProjectSnapshot(
            version = nextVer,
            label = label.trim().ifBlank { "v$nextVer" },
            createdAt = System.currentTimeMillis(),
            linkedTrackName = project.linkedTrackName,
            notes = project.notes,
            masteringStyle = project.masteringStyle,
            targetLufs = project.targetLufs,
            bpm = project.bpm
        )
        return project.copy(
            updatedAt = System.currentTimeMillis(),
            snapshots = project.snapshots + snap
        )
    }

    fun restoreSnapshot(project: UaoProject, version: Int): UaoProject {
        val snap = project.snapshots.firstOrNull { it.version == version } ?: return project
        return project.copy(
            notes = snap.notes,
            masteringStyle = snap.masteringStyle,
            targetLufs = snap.targetLufs,
            bpm = snap.bpm,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun duplicate(project: UaoProject): UaoProject = project.copy(
        id = UUID.randomUUID().toString(),
        title = "${project.title} (Copy)",
        updatedAt = System.currentTimeMillis()
    )

    fun exportSingleProjectJson(projectsDir: File, project: UaoProject): File {
        projectsDir.mkdirs()
        val safeName = PathSecurity.sanitizeBaseName(project.title)
        val out = PathSecurity.uniqueNonOverwritingFile(projectsDir, "project_${safeName}.json")
        val payload = toJsonObject(project).toString(2).toByteArray(Charsets.UTF_8)
        writeAtomic(out) { fos ->
            fos.write(payload)
        }
        return out
    }

    private fun toJsonObject(p: UaoProject): JSONObject {
        val snapsArr = JSONArray().apply {
            p.snapshots.forEach { s ->
                put(JSONObject().apply {
                    put("version", s.version)
                    put("label", s.label)
                    put("createdAt", s.createdAt)
                    put("linkedTrackName", s.linkedTrackName)
                    put("notes", s.notes)
                    put("masteringStyle", s.masteringStyle)
                    put("targetLufs", s.targetLufs.toDouble())
                    put("bpm", s.bpm)
                })
            }
        }
        val exArr = JSONArray().apply { p.exportNames.forEach { put(it) } }
        return JSONObject().apply {
            put("schema", "uao_project_v1")
            put("id", p.id)
            put("title", p.title)
            put("artist", p.artist)
            put("linkedTrackPath", p.linkedTrackPath)
            put("linkedTrackName", p.linkedTrackName)
            put("notes", p.notes)
            put("masteringStyle", p.masteringStyle)
            put("targetLufs", p.targetLufs.toDouble())
            put("bpm", p.bpm)
            put("updatedAt", p.updatedAt)
            put("snapshots", snapsArr)
            put("exportNames", exArr)
        }
    }
}
