package com.example.core.ai

import com.example.core.security.PathSecurity
import java.io.File

enum class ModelCategory(val label: String) {
    LLM("Local LLM"),
    AUDIO_ANALYSIS("Audio Analysis"),
    SPEECH_RECOGNITION("Speech / STT"),
    STEM("Stem Separation"),
    MIDI("Audio-to-MIDI"),
    VOCAL_PROCESSING("Vocal Processing"),
    RESTORATION("Audio Restoration"),
    MUSIC_ASSISTANCE("Music Assistance")
}

enum class RamCompatibility(val label: String) {
    RECOMMENDED("Candidate (verify on device)"),
    CAUTION("Tight on 4 GB RAM"),
    DEFERRED("Deferred / Not selectable")
}

enum class OperatingProfile(val label: String, val note: String) {
    FAST("FAST", "Lowest memory footprint; unload idle models aggressively"),
    BALANCED("BALANCED", "Single active AI engine at a time; safe margins for 4 GB RAM"),
    ADVANCED("ADVANCED", "Higher precision where memory permits; longer processing time"),
    CUSTOM("CUSTOM", "Manual user selection within strict < 900 MiB LLM cap")
}

enum class ModelInstallState(val label: String) {
    AVAILABLE("Available"),
    DOWNLOADING("Downloading"),
    PAUSED("Paused"),
    DOWNLOADED("Downloaded"),
    VERIFIED("Verified"),
    INSTALLED("Installed"),
    RUNNING("Running"),
    UNAVAILABLE("Unavailable"),
    INCOMPATIBLE("Incompatible"),
    FAILED("Failed")
}

data class LocalModelSpec(
    val id: String,
    val name: String,
    val developer: String,
    val family: String,
    val category: ModelCategory,
    val sizeMb: Int,                // Approximate download file size (MiB)
    val ramLoadEstimateMb: Int,     // Estimated RAM during model load
    val ramInferenceEstimateMb: Int,// Estimated peak RAM during inference
    val tempStorageMb: Int,         // Temporary disk space needed during download/verify
    val quantization: String,
    val license: String,
    val sourceUrl: String,
    val downloadUrl: String = "",
    val pinnedRevision: String = "",
    val expectedSha256: String = "",
    val fileName: String = "",
    val compatibility: RamCompatibility,
    val tasks: String,
    val runtimeStatus: String,
    val selectable: Boolean = true,
    val bundledAssetName: String = "",
    val version: String = "1.0",
    val runtimeName: String = "LiteRT",
    val compatibleFormats: String = "WAV, FLAC, MP3, M4A, OGG",
    val supportedAbis: String = "arm64-v8a, armeabi-v7a, x86_64",
    val isCustom: Boolean = false,
    val sourceType: String = "OFFICIAL"
)

data class ModelValidationResult(
    val valid: Boolean,
    val actualSizeBytes: Long,
    val actualSha256: String,
    val error: String? = null
)

/**
 * Strict, honest model catalog enforcing:
 * - Hard LLM file size limit: strictly < 900 MiB (943,718,400 bytes).
 * - Models exceeding the limit (gemma3n_e2b, qwen25_15b_q4, phi35_mini_q4) are EXCLUDED.
 * - File size, load RAM, inference RAM, and temp disk space are reported separately.
 * - No model is claimed Galaxy A05s-verified without real physical device measurement.
 */
object ModelCatalog {

    private const val PREFS_CUSTOM_MODELS = "uao_v7_custom_models"
    private const val KEY_CUSTOM_MODELS_JSON = "custom_models_json"

    const val MAX_LLM_MIB: Int = 900
    const val MAX_LLM_BYTES: Long = 900L * 1024L * 1024L // 943,718,400 bytes strict upper bound

    const val BASIC_PITCH_REPO = "litert-community/Basic-Pitch-LiteRT"
    const val BASIC_PITCH_REVISION = "9301df7cfd61fd8220f4ee2d2d9b74d3b7e14e06"
    const val BASIC_PITCH_SHA256 = "90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a"
    const val BASIC_PITCH_FILE = "basicpitch.tflite"
    const val BASIC_PITCH_DOWNLOAD_URL =
        "https://huggingface.co/$BASIC_PITCH_REPO/resolve/$BASIC_PITCH_REVISION/$BASIC_PITCH_FILE"

    /**
     * Selectable catalog entries only. Oversized LLMs (> 900 MiB) are intentionally excluded.
     * Heavy stem engines (Demucs) are deferred to roadmap per Directive V2.
     */
    val entries: List<LocalModelSpec> = listOf(
        // Audio-to-MIDI (LiteRT verified pinned revision)
        LocalModelSpec(
            id = "basic_pitch_litert",
            name = "Spotify Basic Pitch (LiteRT)",
            developer = "Spotify / LiteRT Community",
            family = "Basic Pitch CQT",
            category = ModelCategory.MIDI,
            sizeMb = 1, // ~0.9 MiB actual tflite model
            ramLoadEstimateMb = 90,
            ramInferenceEstimateMb = 260,
            tempStorageMb = 16,
            quantization = "FP32/FP16 (.tflite)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/$BASIC_PITCH_REPO",
            downloadUrl = BASIC_PITCH_DOWNLOAD_URL,
            pinnedRevision = BASIC_PITCH_REVISION,
            expectedSha256 = BASIC_PITCH_SHA256,
            fileName = BASIC_PITCH_FILE,
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Polyphonic audio-to-MIDI (22.05 kHz mono 2s windows, onset + note + contour)",
            runtimeStatus = "Bundled offline in APK assets · SHA-256 verified · LiteRT CPU/GPU",
            selectable = true,
            bundledAssetName = BASIC_PITCH_FILE,
            version = "rev-${BASIC_PITCH_REVISION.take(8)}",
            runtimeName = "LiteRT 2.4.2",
            compatibleFormats = "WAV, FLAC, MP3, M4A, OGG",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "BUNDLED_ASSET"
        ),
        // Local LLMs strictly < 900 MiB file size are DEFERRED (selectable = false) until LiteRT-LM runtime
        // is genuinely integrated, sources verified, and RAM measured on Galaxy A05s (4 GB RAM).
        LocalModelSpec(
            id = "gemma3_1b_q4",
            name = "Gemma 3 1B (INT4 — Deferred)",
            developer = "Google",
            family = "Gemma 3 / LiteRT-LM",
            category = ModelCategory.LLM,
            sizeMb = 530, // file size only; peak inference RAM far exceeds file size
            ramLoadEstimateMb = 900,
            ramInferenceEstimateMb = 1450,
            tempStorageMb = 650,
            quantization = "INT4 (.task)",
            license = "Gemma Terms",
            sourceUrl = "https://github.com/google-ai-edge/LiteRT-LM",
            fileName = "gemma3-1b-it-int4.task",
            compatibility = RamCompatibility.DEFERRED,
            tasks = "Deferred — optional text/lyrics/scripts (never required for DSP or MIDI)",
            runtimeStatus = "DEFERRED · LiteRT-LM runtime NOT integrated · Not tested on Galaxy A05s 4 GB RAM",
            selectable = false,
            version = "1.0-deferred",
            runtimeName = "LiteRT-LM (not integrated)",
            compatibleFormats = "Text"
        ),
        LocalModelSpec(
            id = "llama32_1b_q4",
            name = "Llama 3.2 1B (INT4 — Deferred)",
            developer = "Meta",
            family = "Llama 3.2 / LiteRT-LM",
            category = ModelCategory.LLM,
            sizeMb = 680,
            ramLoadEstimateMb = 1100,
            ramInferenceEstimateMb = 1700,
            tempStorageMb = 820,
            quantization = "INT4",
            license = "Llama 3.2 Community",
            sourceUrl = "https://github.com/google-ai-edge/LiteRT-LM",
            fileName = "llama32-1b-int4.task",
            compatibility = RamCompatibility.DEFERRED,
            tasks = "Deferred — optional lightweight text summaries & scripts",
            runtimeStatus = "DEFERRED · LiteRT-LM runtime NOT integrated · Not tested on Galaxy A05s 4 GB RAM",
            selectable = false,
            version = "3.2-deferred",
            runtimeName = "LiteRT-LM (not integrated)",
            compatibleFormats = "Text"
        )
    )

    /** Returns only models strictly passing policy (LLM < 900 MiB & selectable == true). */
    val selectableEntries: List<LocalModelSpec>
        get() = entries.filter { isSpecSelectable(it) }

    fun isLlmSizeAllowed(sizeBytes: Long): Boolean = sizeBytes in 1L until MAX_LLM_BYTES

    fun isLlmSizeMbAllowed(sizeMb: Int): Boolean = sizeMb in 1 until MAX_LLM_MIB

    fun isSpecSelectable(spec: LocalModelSpec): Boolean {
        if (!spec.selectable) return false
        if (spec.category == ModelCategory.LLM && !isLlmSizeMbAllowed(spec.sizeMb)) return false
        return true
    }

    fun filterByCategory(category: ModelCategory?): List<LocalModelSpec> =
        selectableEntries.filter { category == null || it.category == category }

    fun findById(id: String): LocalModelSpec? = selectableEntries.firstOrNull { it.id == id }

    fun loadCustomModels(context: android.content.Context): List<LocalModelSpec> {
        val raw = context.getSharedPreferences(PREFS_CUSTOM_MODELS, android.content.Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_MODELS_JSON, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = ModelCategory.entries.firstOrNull { it.name == o.optString("category") }
                        ?: ModelCategory.AUDIO_ANALYSIS
                    val sizeMb = o.optInt("sizeMb", 1).coerceAtLeast(1)
                    if (cat == ModelCategory.LLM && !isLlmSizeMbAllowed(sizeMb)) continue
                    add(
                        LocalModelSpec(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            developer = o.optString("developer", "Custom"),
                            family = o.optString("family", "Custom Model"),
                            category = cat,
                            sizeMb = sizeMb,
                            ramLoadEstimateMb = o.optInt("ramLoadEstimateMb", sizeMb),
                            ramInferenceEstimateMb = o.optInt("ramInferenceEstimateMb", sizeMb * 2),
                            tempStorageMb = o.optInt("tempStorageMb", sizeMb * 2),
                            quantization = o.optString("quantization", "Custom"),
                            license = o.optString("license", "User-provided"),
                            sourceUrl = o.optString("sourceUrl"),
                            downloadUrl = o.optString("downloadUrl"),
                            expectedSha256 = o.optString("expectedSha256"),
                            fileName = o.optString("fileName"),
                            compatibility = if (sizeMb > 450) RamCompatibility.CAUTION else RamCompatibility.RECOMMENDED,
                            tasks = o.optString("tasks", "User-registered model"),
                            runtimeStatus = o.optString("runtimeStatus", "Custom user model (verify SHA-256 & RAM on device)"),
                            selectable = true,
                            version = o.optString("version", "custom"),
                            runtimeName = o.optString("runtimeName", "LiteRT / Custom"),
                            compatibleFormats = o.optString("compatibleFormats", "WAV, FLAC"),
                            supportedAbis = o.optString("supportedAbis", "arm64-v8a"),
                            isCustom = true,
                            sourceType = o.optString("sourceType", "CUSTOM_URL")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadAllEntries(context: android.content.Context): List<LocalModelSpec> =
        entries + loadCustomModels(context)

    fun registerCustomModel(context: android.content.Context, spec: LocalModelSpec): Pair<Boolean, String?> {
        if (spec.id.isBlank() || spec.name.isBlank()) return false to "Model ID and name are required."
        if (spec.downloadUrl.isNotBlank() && !spec.downloadUrl.startsWith("https://")) {
            return false to "Custom model download URL must use HTTPS."
        }
        if (spec.category == ModelCategory.LLM && !isLlmSizeMbAllowed(spec.sizeMb)) {
            return false to "Custom LLM exceeds strict < $MAX_LLM_MIB MiB limit."
        }
        val safeSpec = spec.copy(isCustom = true, fileName = PathSecurity.sanitizeFileName(spec.fileName.ifBlank { "${spec.id}.tflite" }))
        val current = loadCustomModels(context).filterNot { it.id == safeSpec.id } + safeSpec
        saveCustomModels(context, current)
        return true to null
    }

    fun removeCustomModel(context: android.content.Context, modelId: String): Boolean {
        val current = loadCustomModels(context)
        val updated = current.filterNot { it.id == modelId }
        if (updated.size == current.size) return false
        saveCustomModels(context, updated)
        return true
    }

    private fun saveCustomModels(context: android.content.Context, list: List<LocalModelSpec>) {
        val arr = org.json.JSONArray()
        list.forEach { m ->
            arr.put(org.json.JSONObject().apply {
                put("id", m.id)
                put("name", m.name)
                put("developer", m.developer)
                put("family", m.family)
                put("category", m.category.name)
                put("sizeMb", m.sizeMb)
                put("ramLoadEstimateMb", m.ramLoadEstimateMb)
                put("ramInferenceEstimateMb", m.ramInferenceEstimateMb)
                put("tempStorageMb", m.tempStorageMb)
                put("quantization", m.quantization)
                put("license", m.license)
                put("sourceUrl", m.sourceUrl)
                put("downloadUrl", m.downloadUrl)
                put("expectedSha256", m.expectedSha256)
                put("fileName", m.fileName)
                put("tasks", m.tasks)
                put("runtimeStatus", m.runtimeStatus)
                put("version", m.version)
                put("runtimeName", m.runtimeName)
                put("compatibleFormats", m.compatibleFormats)
                put("supportedAbis", m.supportedAbis)
                put("sourceType", m.sourceType)
            })
        }
        context.getSharedPreferences(PREFS_CUSTOM_MODELS, android.content.Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM_MODELS_JSON, arr.toString()).apply()
    }

    /**
     * Validates a real downloaded or SAF-imported model file before installation or execution.
     * Rejects empty files, LLM files >= 900 MiB, and SHA-256 mismatches.
     */
    fun validateModelFileForInstall(
        file: File,
        category: ModelCategory,
        expectedSha256: String? = null
    ): ModelValidationResult {
        if (!file.exists() || !file.isFile) {
            return ModelValidationResult(false, 0L, "", "Model file does not exist")
        }
        val size = file.length()
        if (size <= 0L) {
            return ModelValidationResult(false, size, "", "Model file is empty")
        }
        if (category == ModelCategory.LLM && !isLlmSizeAllowed(size)) {
            val mib = size / (1024.0 * 1024.0)
            return ModelValidationResult(
                valid = false,
                actualSizeBytes = size,
                actualSha256 = "",
                error = "LLM file size (${"%.1f".format(mib)} MiB) exceeds strict $MAX_LLM_MIB MiB limit"
            )
        }
        val actualHash = PathSecurity.sha256(file)
        val expected = expectedSha256?.trim().orEmpty()
        if (expected.isNotEmpty() && !actualHash.equals(expected, ignoreCase = true)) {
            return ModelValidationResult(
                valid = false,
                actualSizeBytes = size,
                actualSha256 = actualHash,
                error = "SHA-256 mismatch (expected ${expected.take(12)}…, got ${actualHash.take(12)}…)"
            )
        }
        return ModelValidationResult(true, size, actualHash, null)
    }

    fun verifyImportedModelSha256(file: File, expectedHex: String? = null): Pair<String, Boolean> {
        val result = validateModelFileForInstall(file, ModelCategory.MIDI, expectedHex)
        return result.actualSha256 to result.valid
    }
}
