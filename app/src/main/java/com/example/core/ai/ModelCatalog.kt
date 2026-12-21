package com.example.core.ai

import com.example.core.security.PathSecurity
import java.io.File

enum class ModelCategory(val label: String) {
    LLM("Local LLM"),
    STEM("Stem Separation"),
    MIDI("Audio-to-MIDI")
}

enum class RamCompatibility(val label: String) {
    RECOMMENDED("4 GB Ready"),
    CAUTION("4 GB Caution"),
    HIGH_RAM("6–8 GB+ Recommended")
}

enum class OperatingProfile(val label: String, val note: String) {
    FAST("FAST", "Lowest RAM footprint, quantized 1B/small model"),
    BALANCED("BALANCED", "Best speed/quality compromise for 4 GB devices"),
    ADVANCED("ADVANCED", "Higher precision, longer processing time"),
    CUSTOM("CUSTOM", "Manual user selection")
}

data class LocalModelSpec(
    val id: String,
    val name: String,
    val developer: String,
    val family: String,
    val category: ModelCategory,
    val sizeMb: Int,
    val ramEstimateMb: Int,
    val quantization: String,
    val license: String,
    val sourceUrl: String,
    val compatibility: RamCompatibility,
    val tasks: String,
    val runtimeStatus: String
)

/**
 * Honest evaluation catalog comparing LiteRT-LM LLMs, Demucs stem engines,
 * and Spotify Basic Pitch / YourMT3 audio-to-MIDI engines for Galaxy A05s (Android 15, 4 GB RAM).
 * Large model binaries are NOT bundled inside the APK.
 */
object ModelCatalog {
    val entries: List<LocalModelSpec> = listOf(
        // Local LLMs (LiteRT-LM)
        LocalModelSpec(
            "gemma3_1b_q4", "Gemma 3 1B (INT4)", "Google", "Gemma 3 / LiteRT-LM",
            ModelCategory.LLM, 530, 1100, "INT4 (.task)", "Gemma Terms",
            "https://github.com/google-ai-edge/LiteRT-LM", RamCompatibility.RECOMMENDED,
            "Instructions, preset advice, scripts & lyrics (FR/EN)", "External runtime required (not bundled)"
        ),
        LocalModelSpec(
            "gemma3n_e2b", "Gemma 3n E2B", "Google", "Gemma 3n / LiteRT-LM",
            ModelCategory.LLM, 1600, 2200, "INT4", "Gemma Terms",
            "https://github.com/google-ai-edge/LiteRT-LM", RamCompatibility.CAUTION,
            "Richer reasoning, multilingual", "Unload before stems · External runtime"
        ),
        LocalModelSpec(
            "llama32_1b_q4", "Llama 3.2 1B (INT4)", "Meta", "Llama 3.2",
            ModelCategory.LLM, 680, 1300, "INT4", "Llama 3.2 Community",
            "https://github.com/google-ai-edge/LiteRT-LM", RamCompatibility.RECOMMENDED,
            "Lightweight text orchestration & summaries", "External runtime required (not bundled)"
        ),
        LocalModelSpec(
            "qwen25_15b_q4", "Qwen 2.5 1.5B (INT4)", "Alibaba", "Qwen 2.5",
            ModelCategory.LLM, 950, 1750, "INT4", "Apache 2.0",
            "https://github.com/google-ai-edge/LiteRT-LM", RamCompatibility.CAUTION,
            "Strong French/English/Arabic & JSON scripts", "External runtime required (not bundled)"
        ),
        LocalModelSpec(
            "phi35_mini_q4", "Phi-3.5 Mini (INT4)", "Microsoft", "Phi-3.5",
            ModelCategory.LLM, 2100, 2900, "INT4", "MIT",
            "https://github.com/google-ai-edge/LiteRT-LM", RamCompatibility.HIGH_RAM,
            "Deep script synthesis", "Too heavy for 4 GB Galaxy A05s"
        ),
        // Stem Separation comparison
        LocalModelSpec(
            "demucs_onnx", "Demucs ONNX (htdemucs)", "HRSadeghi / Meta", "ONNX Runtime",
            ModelCategory.STEM, 320, 1600, "FP32 / INT8 ONNX", "MIT",
            "https://github.com/HRSadeghi/demucs-onnx", RamCompatibility.CAUTION,
            "Vocals / Drums / Bass / Other (preferred for Android RAM)", "Recommended candidate · Not bundled"
        ),
        LocalModelSpec(
            "demucs_android", "Demucs Android (PyTorch Mobile)", "jPaauwe / Meta", "LibTorch",
            ModelCategory.STEM, 420, 2100, "FP32", "MIT",
            "https://github.com/jPaauwe/demucs-android", RamCompatibility.HIGH_RAM,
            "Vocals / Drums / Bass / Other", "Heavier runtime overhead vs ONNX"
        ),
        // Audio-to-MIDI comparison
        LocalModelSpec(
            "basic_pitch", "Spotify Basic Pitch", "Spotify", "ONNX / TFLite",
            ModelCategory.MIDI, 18, 350, "FP16 / FP32", "Apache 2.0",
            "https://github.com/spotify/basic-pitch", RamCompatibility.RECOMMENDED,
            "Fast polyphonic note + pitch-bend transcription", "Recommended candidate · Not bundled"
        ),
        LocalModelSpec(
            "your_mt3", "YourMT3 Multi-Instrument", "mimbres / Google", "PyTorch / ONNX",
            ModelCategory.MIDI, 190, 1900, "FP32", "MIT / Apache",
            "https://github.com/mimbres/YourMT3", RamCompatibility.HIGH_RAM,
            "Multi-instrument transcription", "High RAM cost on 4 GB phones"
        )
    )

    fun filterByCategory(category: ModelCategory?): List<LocalModelSpec> =
        if (category == null) entries else entries.filter { it.category == category }

    fun verifyImportedModelSha256(file: File, expectedHex: String? = null): Pair<String, Boolean> {
        val actual = PathSecurity.sha256(file)
        val ok = expectedHex.isNullOrBlank() || actual.equals(expectedHex.trim(), ignoreCase = true)
        return actual to ok
    }
}
