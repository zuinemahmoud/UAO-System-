package com.example.core.cover

import com.example.core.storage.UaoStorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class CoverPatternType(val label: String) {
    GRADIENT_MESH("Dégradé"),
    VINYL_RINGS("Vinyle"),
    WAVEFORM_LINES("Onde"),
    GEOMETRIC_GRID("Grille"),
    DIAGONAL_STRIPES("Rayures"),
    RADIAL_BURST("Radial")
}

enum class CoverFolderKind(val prefKey: String) {
    BACKGROUNDS("saf_backgrounds_uri"),
    STICKERS("saf_stickers_uri")
}

data class CoverPalette(
    val id: String,
    val label: String,
    val primaryArgb: Int,
    val secondaryArgb: Int,
    val accentArgb: Int,
    val textArgb: Int
)

data class CoverStickerLayer(
    val id: String,
    val label: String,
    val uriString: String,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scale: Float = 0.35f,
    val rotationDeg: Float = 0f,
    val alpha: Float = 1f
)

data class CoverProjectState(
    val projectName: String = "Cover_Studio",
    val title: String = "My Track",
    val artist: String = "",
    val subtitle: String = "",
    val signature: String = "",
    val backgroundUri: String = "",
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val patternType: CoverPatternType = CoverPatternType.GRADIENT_MESH,
    val primaryColorArgb: Int = 0xFF0F172A.toInt(),
    val secondaryColorArgb: Int = 0xFF1E293B.toInt(),
    val accentColorArgb: Int = 0xFF38BDF8.toInt(),
    val textColorArgb: Int = 0xFFF8FAFC.toInt(),
    val patternOpacity: Float = 0.65f,
    val patternScale: Float = 1f,
    val patternRotationDeg: Float = 0f,
    val patternTileCount: Int = 6,
    val patternOffsetX: Float = 0f,
    val patternOffsetY: Float = 0f,
    val stickers: List<CoverStickerLayer> = emptyList()
)

class CoverUndoStack(private val maxHistory: Int = 30) {
    private val undoDeque = ArrayDeque<CoverProjectState>()
    private val redoDeque = ArrayDeque<CoverProjectState>()

    val canUndo: Boolean get() = undoDeque.isNotEmpty()
    val canRedo: Boolean get() = redoDeque.isNotEmpty()

    fun pushState(state: CoverProjectState) {
        if (undoDeque.size >= maxHistory) undoDeque.removeFirst()
        undoDeque.addLast(state)
        redoDeque.clear()
    }

    fun undo(current: CoverProjectState): CoverProjectState {
        if (undoDeque.isEmpty()) return current
        redoDeque.addLast(current)
        return undoDeque.removeLast()
    }

    fun redo(current: CoverProjectState): CoverProjectState {
        if (redoDeque.isEmpty()) return current
        undoDeque.addLast(current)
        return redoDeque.removeLast()
    }
}

object CoverProjectStore {

    val curatedPalettes: List<CoverPalette> = listOf(
        CoverPalette("midnight", "Minuit", 0xFF0F172A.toInt(), 0xFF1E293B.toInt(), 0xFF38BDF8.toInt(), 0xFFF8FAFC.toInt()),
        CoverPalette("ember", "Braise", 0xFF1C0F13.toInt(), 0xFF451A1C.toInt(), 0xFFFB923C.toInt(), 0xFFFFF7ED.toInt()),
        CoverPalette("forest", "Forêt", 0xFF0B1F17.toInt(), 0xFF14532D.toInt(), 0xFF4ADE80.toInt(), 0xFFF0FDF4.toInt()),
        CoverPalette("violet", "Studio", 0xFF1E1033.toInt(), 0xFF3B1D60.toInt(), 0xFFC084FC.toInt(), 0xFFFAF5FF.toInt()),
        CoverPalette("ivory", "Ivoire", 0xFFF5F5F4.toInt(), 0xFFE7E5E4.toInt(), 0xFF0F172A.toInt(), 0xFF1C1917.toInt()),
        CoverPalette("cobalt", "Cobalt", 0xFF0A1628.toInt(), 0xFF16325C.toInt(), 0xFF60A5FA.toInt(), 0xFFF0F9FF.toInt()),
        CoverPalette("terracotta", "Terre", 0xFF23130E.toInt(), 0xFF5A2A1C.toInt(), 0xFFF59E0B.toInt(), 0xFFFFFBEB.toInt()),
        CoverPalette("neon_dusk", "Néon", 0xFF0C0A18.toInt(), 0xFF2B144A.toInt(), 0xFF22D3EE.toInt(), 0xFFECFEFF.toInt()),
        CoverPalette("mono_carbon", "Carbone", 0xFF09090B.toInt(), 0xFF27272A.toInt(), 0xFFE4E4E7.toInt(), 0xFFFAFAFA.toInt()),
        CoverPalette("gold_noir", "Or Noir", 0xFF111214.toInt(), 0xFF26231C.toInt(), 0xFFEAB308.toInt(), 0xFFFEFCE8.toInt())
    )

    private fun projectsDir(storage: UaoStorageManager): File {
        val dir = File(storage.projectsDir, "covers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun saveProject(storage: UaoStorageManager, state: CoverProjectState): File {
        val safeName = state.projectName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "cover_project" }
        val file = File(projectsDir(storage), "${safeName}.json")
        val json = JSONObject().apply {
            put("projectName", state.projectName)
            put("title", state.title)
            put("artist", state.artist)
            put("subtitle", state.subtitle)
            put("signature", state.signature)
            put("backgroundUri", state.backgroundUri)
            put("zoom", state.zoom.toDouble())
            put("panX", state.panX.toDouble())
            put("panY", state.panY.toDouble())
            put("patternType", state.patternType.name)
            put("primaryColorArgb", state.primaryColorArgb)
            put("secondaryColorArgb", state.secondaryColorArgb)
            put("accentColorArgb", state.accentColorArgb)
            put("textColorArgb", state.textColorArgb)
            put("patternOpacity", state.patternOpacity.toDouble())
            put("patternScale", state.patternScale.toDouble())
            put("patternRotationDeg", state.patternRotationDeg.toDouble())
            put("patternTileCount", state.patternTileCount)
            put("patternOffsetX", state.patternOffsetX.toDouble())
            put("patternOffsetY", state.patternOffsetY.toDouble())
            val stArr = JSONArray()
            state.stickers.forEach { st ->
                stArr.put(
                    JSONObject().apply {
                        put("id", st.id)
                        put("label", st.label)
                        put("uriString", st.uriString)
                        put("offsetX", st.offsetX.toDouble())
                        put("offsetY", st.offsetY.toDouble())
                        put("scale", st.scale.toDouble())
                        put("rotationDeg", st.rotationDeg.toDouble())
                        put("alpha", st.alpha.toDouble())
                    }
                )
            }
            put("stickers", stArr)
        }
        file.writeText(json.toString(2))
        return file
    }

    fun listProjects(storage: UaoStorageManager): List<Pair<File, CoverProjectState>> {
        val dir = projectsDir(storage)
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("json", true) } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { file ->
            runCatching {
                val o = JSONObject(file.readText())
                val stArr = o.optJSONArray("stickers") ?: JSONArray()
                val stickers = buildList {
                    for (i in 0 until stArr.length()) {
                        val s = stArr.optJSONObject(i) ?: continue
                        add(
                            CoverStickerLayer(
                                id = s.optString("id", "st_$i"),
                                label = s.optString("label", "Sticker"),
                                uriString = s.optString("uriString", ""),
                                offsetX = s.optDouble("offsetX", 0.0).toFloat(),
                                offsetY = s.optDouble("offsetY", 0.0).toFloat(),
                                scale = s.optDouble("scale", 0.35).toFloat(),
                                rotationDeg = s.optDouble("rotationDeg", 0.0).toFloat(),
                                alpha = s.optDouble("alpha", 1.0).toFloat()
                            )
                        )
                    }
                }
                val patName = o.optString("patternType", CoverPatternType.GRADIENT_MESH.name)
                val pat = CoverPatternType.entries.firstOrNull { it.name == patName } ?: CoverPatternType.GRADIENT_MESH
                file to CoverProjectState(
                    projectName = o.optString("projectName", file.nameWithoutExtension),
                    title = o.optString("title", "My Track"),
                    artist = o.optString("artist", ""),
                    subtitle = o.optString("subtitle", ""),
                    signature = o.optString("signature", ""),
                    backgroundUri = o.optString("backgroundUri", ""),
                    zoom = o.optDouble("zoom", 1.0).toFloat(),
                    panX = o.optDouble("panX", 0.0).toFloat(),
                    panY = o.optDouble("panY", 0.0).toFloat(),
                    patternType = pat,
                    primaryColorArgb = o.optInt("primaryColorArgb", 0xFF0F172A.toInt()),
                    secondaryColorArgb = o.optInt("secondaryColorArgb", 0xFF1E293B.toInt()),
                    accentColorArgb = o.optInt("accentColorArgb", 0xFF38BDF8.toInt()),
                    textColorArgb = o.optInt("textColorArgb", 0xFFF8FAFC.toInt()),
                    patternOpacity = o.optDouble("patternOpacity", 0.65).toFloat(),
                    patternScale = o.optDouble("patternScale", 1.0).toFloat(),
                    patternRotationDeg = o.optDouble("patternRotationDeg", 0.0).toFloat(),
                    patternTileCount = o.optInt("patternTileCount", 6),
                    patternOffsetX = o.optDouble("patternOffsetX", 0.0).toFloat(),
                    patternOffsetY = o.optDouble("patternOffsetY", 0.0).toFloat(),
                    stickers = stickers
                )
            }.getOrNull()
        }
    }
}
