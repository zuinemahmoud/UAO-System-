package com.example.core.projects

import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

/**
 * Local JSON-backed Music Project Manager with non-destructive version snapshots.
 * Stores all projects atomically inside UAO-DATA/PROJECTS/.
 */
object ProjectStore {

    private const val FILE_NAME = "uao_projects.json"

    fun loadAll(projectsDir: File): List<UaoProject> {
        val file = File(projectsDir, FILE_NAME)
        if (!file.exists() || file.length() == 0L) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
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
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(projectsDir: File, projects: List<UaoProject>) {
        projectsDir.mkdirs()
        val arr = JSONArray().apply {
            projects.forEach { p -> put(toJsonObject(p)) }
        }
        val tmp = File(projectsDir, "$FILE_NAME.tmp")
        val target = File(projectsDir, FILE_NAME)
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(arr.toString(2), Charsets.UTF_8)
            tmp.delete()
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
        val tmp = File(projectsDir, "${out.name}.tmp")
        tmp.writeText(toJsonObject(project).toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(out)) {
            out.writeText(toJsonObject(project).toString(2), Charsets.UTF_8)
            tmp.delete()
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
