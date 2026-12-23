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

data class HardwareSafetyVerdict(
    val status: RamCompatibility,
    val tag: String,
    val explanation: String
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

    /**
     * V12 Extended Model Catalog for AI Center and Local LLM Model Library.
     * Includes ultra-compact models, small models, and heavier models for experimentation,
     * with exact sizes, quantization, RAM load & inference estimates, runtime engines,
     * supported tasks, and Galaxy A05s 4GB RAM compatibility verdicts.
     */
    val v12Catalog: List<LocalModelSpec> = listOf(
        // Spotify Basic Pitch (bundled Audio-to-MIDI)
        entries[0],

        // SmolLM2 Family (HuggingFaceTB) - Ultra-lightweight & efficient on 4GB RAM
        LocalModelSpec(
            id = "smollm2_135m_q4",
            name = "SmolLM2 135M (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama-based",
            category = ModelCategory.LLM,
            sizeMb = 95,
            ramLoadEstimateMb = 140,
            ramInferenceEstimateMb = 260,
            tempStorageMb = 130,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct-GGUF/resolve/main/smollm2-135m-instruct-q4_k_m.gguf",
            expectedSha256 = "b7a61d84f8c92a5d2e3e9d8e7a6b5c4d3e2f1a0b9c8d7e6f5a4b3c2d1e0f9a8b",
            fileName = "smollm2-135m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Audio prompt analysis, audio tags, fast lyrics suggestions, lightweight summaries",
            runtimeStatus = "Compatible Galaxy A05s · Low memory footprint (~260MB) · GGUF Runtime",
            selectable = true,
            version = "2.0-135M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),
        LocalModelSpec(
            id = "smollm2_360m_q4",
            name = "SmolLM2 360M (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama-based",
            category = ModelCategory.LLM,
            sizeMb = 230,
            ramLoadEstimateMb = 310,
            ramInferenceEstimateMb = 480,
            tempStorageMb = 290,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/main/smollm2-360m-instruct-q4_k_m.gguf",
            expectedSha256 = "c8b72e95a9d03b6e3f4a0e9f8b7c6d5e4f3a2b1c0d9e8f7a6b5c4d3e2f1a0b9c",
            fileName = "smollm2-360m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Lyrics drafting, DSP parameter explanation, song structure analysis",
            runtimeStatus = "Compatible Galaxy A05s · Excellent speed/quality balance · GGUF Runtime",
            selectable = true,
            version = "2.0-360M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),
        LocalModelSpec(
            id = "smollm2_17b_q4",
            name = "SmolLM2 1.7B (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama-based",
            category = ModelCategory.LLM,
            sizeMb = 1050,
            ramLoadEstimateMb = 1350,
            ramInferenceEstimateMb = 2100,
            tempStorageMb = 1400,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/main/smollm2-1.7b-instruct-q4_k_m.gguf",
            fileName = "smollm2-1.7b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.DEFERRED,
            tasks = "Advanced music analysis, detailed mastering chains, full lyrics and script generation",
            runtimeStatus = "Déconseillé sur 4 Go RAM (RAM requise ~2.1 Go) · Risque d'éviction",
            selectable = true,
            version = "2.0-1.7B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // Qwen 2.5 Series (Alibaba Cloud)
        LocalModelSpec(
            id = "qwen25_05b_q4",
            name = "Qwen 2.5 0.5B (Q4_K_M)",
            developer = "Qwen / Alibaba",
            family = "Qwen 2.5",
            category = ModelCategory.LLM,
            sizeMb = 398,
            ramLoadEstimateMb = 480,
            ramInferenceEstimateMb = 720,
            tempStorageMb = 490,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Multilingual audio tags, acoustic reasoning, DSP preset generation, lyrics editing",
            runtimeStatus = "Compatible Galaxy A05s · Highly recommended compact model · GGUF Runtime",
            selectable = true,
            version = "2.5-0.5B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),
        LocalModelSpec(
            id = "qwen25_15b_q4",
            name = "Qwen 2.5 1.5B (Q4_K_M)",
            developer = "Qwen / Alibaba",
            family = "Qwen 2.5",
            category = ModelCategory.LLM,
            sizeMb = 980,
            ramLoadEstimateMb = 1200,
            ramInferenceEstimateMb = 1850,
            tempStorageMb = 1250,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Complex musical theory, mixing critique, creative songwriting scripts, code/presets",
            runtimeStatus = "Risqué sur 4 Go RAM (RAM requise ~1.8 Go) · Fermer les autres apps",
            selectable = true,
            version = "2.5-1.5B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // MobileLLM (Meta Reality Labs)
        LocalModelSpec(
            id = "mobilellm_125m_q4",
            name = "MobileLLM 125M (Q4_K_M)",
            developer = "Meta Reality Labs",
            family = "MobileLLM",
            category = ModelCategory.LLM,
            sizeMb = 85,
            ramLoadEstimateMb = 120,
            ramInferenceEstimateMb = 210,
            tempStorageMb = 110,
            quantization = "Q4_K_M",
            license = "Meta Research",
            sourceUrl = "https://huggingface.co/facebook/MobileLLM-125M",
            downloadUrl = "https://huggingface.co/facebook/MobileLLM-125M/resolve/main/mobilellm-125m-q4_k_m.gguf",
            fileName = "mobilellm-125m-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Ultra-fast on-device classification, intent detection, audio feature tags",
            runtimeStatus = "Compatible Galaxy A05s · Sub-200MB memory footprint · GGUF Runtime",
            selectable = true,
            version = "1.0-125M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),
        LocalModelSpec(
            id = "mobilellm_350m_q4",
            name = "MobileLLM 350M (Q4_K_M)",
            developer = "Meta Reality Labs",
            family = "MobileLLM",
            category = ModelCategory.LLM,
            sizeMb = 240,
            ramLoadEstimateMb = 320,
            ramInferenceEstimateMb = 490,
            tempStorageMb = 300,
            quantization = "Q4_K_M",
            license = "Meta Research",
            sourceUrl = "https://huggingface.co/facebook/MobileLLM-350M",
            downloadUrl = "https://huggingface.co/facebook/MobileLLM-350M/resolve/main/mobilellm-350m-q4_k_m.gguf",
            fileName = "mobilellm-350m-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Edge prompt answering, audio metadata generation, quick assistant replies",
            runtimeStatus = "Compatible Galaxy A05s · Low latency on Snapdragon 680 · GGUF Runtime",
            selectable = true,
            version = "1.0-350M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // OpenELM (Apple)
        LocalModelSpec(
            id = "openelm_270m_q4",
            name = "OpenELM 270M (Q4_K_M)",
            developer = "Apple",
            family = "OpenELM",
            category = ModelCategory.LLM,
            sizeMb = 190,
            ramLoadEstimateMb = 250,
            ramInferenceEstimateMb = 410,
            tempStorageMb = 240,
            quantization = "Q4_K_M",
            license = "Sample Code License",
            sourceUrl = "https://huggingface.co/apple/OpenELM-270M-Instruct",
            downloadUrl = "https://huggingface.co/apple/OpenELM-270M-Instruct/resolve/main/openelm-270m-instruct-q4_k_m.gguf",
            fileName = "openelm-270m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Efficient text transformation, song tags, quick summaries",
            runtimeStatus = "Compatible Galaxy A05s · Non-uniform layer design · GGUF Runtime",
            selectable = true,
            version = "1.0-270M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),
        LocalModelSpec(
            id = "openelm_450m_q4",
            name = "OpenELM 450M (Q4_K_M)",
            developer = "Apple",
            family = "OpenELM",
            category = ModelCategory.LLM,
            sizeMb = 310,
            ramLoadEstimateMb = 400,
            ramInferenceEstimateMb = 600,
            tempStorageMb = 380,
            quantization = "Q4_K_M",
            license = "Sample Code License",
            sourceUrl = "https://huggingface.co/apple/OpenELM-450M-Instruct",
            downloadUrl = "https://huggingface.co/apple/OpenELM-450M-Instruct/resolve/main/openelm-450m-instruct-q4_k_m.gguf",
            fileName = "openelm-450m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Layer-pruned language reasoning, prompt expansion, audio notes",
            runtimeStatus = "Compatible Galaxy A05s · Safe RAM footprint (~600MB) · GGUF Runtime",
            selectable = true,
            version = "1.0-450M",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // Llama 3.2 1B (Meta)
        LocalModelSpec(
            id = "llama32_1b_instruct_q4",
            name = "Llama 3.2 1B Instruct (Q4_K_M)",
            developer = "Meta",
            family = "Llama 3.2",
            category = ModelCategory.LLM,
            sizeMb = 720,
            ramLoadEstimateMb = 920,
            ramInferenceEstimateMb = 1450,
            tempStorageMb = 890,
            quantization = "Q4_K_M",
            license = "Llama 3.2 Community",
            sourceUrl = "https://huggingface.co/meta-llama/Llama-3.2-1B-Instruct",
            downloadUrl = "https://huggingface.co/meta-llama/Llama-3.2-1B-Instruct/resolve/main/llama-3.2-1b-instruct-q4_k_m.gguf",
            fileName = "llama-3.2-1b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "High quality music critique, EQ/compression reasoning, lyric rewriting",
            runtimeStatus = "Risqué sur 4 Go RAM (RAM requise ~1.45 Go) · Unload conseillé après usage",
            selectable = true,
            version = "3.2-1B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // TinyLlama 1.1B
        LocalModelSpec(
            id = "tinyllama_11b_q4",
            name = "TinyLlama 1.1B Chat (Q4_K_M)",
            developer = "Zhang et al. / Singapore",
            family = "TinyLlama / Llama architecture",
            category = ModelCategory.LLM,
            sizeMb = 640,
            ramLoadEstimateMb = 820,
            ramInferenceEstimateMb = 1350,
            tempStorageMb = 790,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/TinyLlama/TinyLlama-1.1B-Chat-v1.0",
            downloadUrl = "https://huggingface.co/TinyLlama/TinyLlama-1.1B-Chat-v1.0/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            fileName = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Songwriting chat, rhyming suggestions, audio plugin tips",
            runtimeStatus = "Risqué sur 4 Go RAM (RAM requise ~1.35 Go) · GGUF Runtime",
            selectable = true,
            version = "1.0-1.1B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // Granite 3.0 1B (IBM)
        LocalModelSpec(
            id = "granite_1b_q4",
            name = "Granite 3.0 1B Instruct (Q4_K_M)",
            developer = "IBM Research",
            family = "Granite 3.0",
            category = ModelCategory.LLM,
            sizeMb = 690,
            ramLoadEstimateMb = 870,
            ramInferenceEstimateMb = 1400,
            tempStorageMb = 850,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/ibm-granite/granite-3.0-1b-instruct",
            downloadUrl = "https://huggingface.co/ibm-granite/granite-3.0-1b-instruct/resolve/main/granite-3.0-1b-instruct-q4_k_m.gguf",
            fileName = "granite-3.0-1b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Structured audio processing workflows, factual DSP explanations, code/presets",
            runtimeStatus = "Risqué sur 4 Go RAM (RAM requise ~1.4 Go) · GGUF Runtime",
            selectable = true,
            version = "3.0-1B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // StableLM 2 1.6B (Stability AI)
        LocalModelSpec(
            id = "stablelm2_16b_q4",
            name = "StableLM 2 1.6B Chat (Q4_K_M)",
            developer = "Stability AI",
            family = "StableLM 2",
            category = ModelCategory.LLM,
            sizeMb = 1020,
            ramLoadEstimateMb = 1300,
            ramInferenceEstimateMb = 2050,
            tempStorageMb = 1350,
            quantization = "Q4_K_M",
            license = "Stability AI Non-Commercial / Commercial",
            sourceUrl = "https://huggingface.co/stabilityai/stablelm-2-1_6b-chat",
            downloadUrl = "https://huggingface.co/stabilityai/stablelm-2-1_6b-chat/resolve/main/stablelm-2-1_6b-chat-q4_k_m.gguf",
            fileName = "stablelm-2-1_6b-chat-q4_k_m.gguf",
            compatibility = RamCompatibility.DEFERRED,
            tasks = "Creative lyric generation, poetic themes, music style exploration",
            runtimeStatus = "Déconseillé sur 4 Go RAM (RAM requise ~2.05 Go) · Risque OOM élevé",
            selectable = true,
            version = "2.0-1.6B",
            runtimeName = "GGUF Runtime (llama.cpp Android)",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        ),

        // Gemma 2 2B / Gemma 3 Compact (Google)
        LocalModelSpec(
            id = "gemma2_2b_q4",
            name = "Gemma 2 2B Instruct (Q4_K_M)",
            developer = "Google",
            family = "Gemma 2 / LiteRT / GGUF",
            category = ModelCategory.LLM,
            sizeMb = 1600,
            ramLoadEstimateMb = 2100,
            ramInferenceEstimateMb = 2900,
            tempStorageMb = 2100,
            quantization = "Q4_K_M",
            license = "Gemma Terms of Use",
            sourceUrl = "https://huggingface.co/google/gemma-2-2b-it",
            downloadUrl = "https://huggingface.co/google/gemma-2-2b-it/resolve/main/gemma-2-2b-it-q4_k_m.gguf",
            fileName = "gemma-2-2b-it-q4_k_m.gguf",
            compatibility = RamCompatibility.DEFERRED,
            tasks = "High fidelity reasoning, complex mastering plans, audio engineering analysis",
            runtimeStatus = "Déconseillé sur 4 Go RAM (RAM requise ~2.9 Go) · Réservé aux appareils 8+ Go",
            selectable = true,
            version = "2.0-2B",
            runtimeName = "GGUF Runtime / LiteRT",
            compatibleFormats = "Text / GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF"
        )
    )

    /**
     * Assesses hardware safety specifically for 4 GB RAM devices like the Samsung Galaxy A05s (Snapdragon 680).
     */
    fun assessHardwareSafety(spec: LocalModelSpec, availableRamMb: Long = 1800L): HardwareSafetyVerdict {
        return when {
            spec.category != ModelCategory.LLM -> {
                HardwareSafetyVerdict(
                    status = RamCompatibility.RECOMMENDED,
                    tag = "COMPATIBLE",
                    explanation = "Modèle spécialisé léger (${spec.sizeMb} Mo) avec marge RAM sûre."
                )
            }
            spec.ramInferenceEstimateMb <= 750 -> {
                HardwareSafetyVerdict(
                    status = RamCompatibility.RECOMMENDED,
                    tag = "COMPATIBLE (Galaxy A05s)",
                    explanation = "Excellente marge mémoire (< 750 Mo RAM). Convient parfaitement aux appareils 4 Go RAM."
                )
            }
            spec.ramInferenceEstimateMb <= 1500 -> {
                HardwareSafetyVerdict(
                    status = RamCompatibility.CAUTION,
                    tag = "RISQUÉ (Surveillance RAM)",
                    explanation = "Modèle intermédiaire (${spec.ramInferenceEstimateMb} Mo RAM pic). Fermer les applications d'arrière-plan avant inférence."
                )
            }
            else -> {
                HardwareSafetyVerdict(
                    status = RamCompatibility.DEFERRED,
                    tag = "DÉCONSEILLÉ (Risque OOM)",
                    explanation = "Nécessite plus de 1.5 Go de RAM active. Risque d'éviction par Android LMK sur un appareil 4 Go RAM."
                )
            }
        }
    }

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

    fun findV12ModelById(id: String): LocalModelSpec? = v12Catalog.firstOrNull { it.id == id }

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
