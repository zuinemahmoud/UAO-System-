package com.example.core.ai

import android.content.Context
import com.example.core.runtime.DynamicHardwareProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.ModelRamAssessment
import com.example.core.runtime.PerformanceMode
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
    RECOMMENDED("Recommandé pour cet appareil"),
    CAUTION("Marge RAM serrée (précaution)"),
    DEFERRED("Non recommandé / Runtime requis")
}

enum class OperatingProfile(val label: String, val note: String) {
    FAST("ECONOMY", "Lowest memory footprint; 512-frame chunks and aggressive model unloading"),
    BALANCED("BALANCED", "Adaptive buffers & single active AI engine mutex scaled to live RAM"),
    ADVANCED("PERFORMANCE", "High-throughput parallel DSP & larger RAM cache on capable devices"),
    CUSTOM("MANUAL", "Manual user buffers, parallelism & RAM budget with safety guards")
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
    val sourceType: String = "OFFICIAL",
    val architecture: String = family,
    val recommendedRamMb: Int = ((ramInferenceEstimateMb * 14) / 10).coerceAtLeast(ramInferenceEstimateMb)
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
    val explanation: String,
    val assessment: ModelRamAssessment? = null
)

/**
 * Hardware-adaptive model catalog spanning devices from 2 GB RAM up to 32+ GB RAM:
 * - Zero artificial file-size caps (models > 900 MiB are enabled when device RAM & disk permit).
 * - Reports file size, load RAM, peak inference RAM, recommended device RAM, quantization, and ABIs.
 * - Evaluates real compatibility dynamically via [HardwareAdaptationEngine] with lighter alternatives.
 */
object ModelCatalog {

    private const val PREFS_CUSTOM_MODELS = "uao_v7_custom_models"
    private const val KEY_CUSTOM_MODELS_JSON = "custom_models_json"

    const val BASIC_PITCH_REPO = "litert-community/Basic-Pitch-LiteRT"
    const val BASIC_PITCH_REVISION = "9301df7cfd61fd8220f4ee2d2d9b74d3b7e14e06"
    const val BASIC_PITCH_SHA256 = "90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a"
    const val BASIC_PITCH_FILE = "basicpitch.tflite"
    const val BASIC_PITCH_DOWNLOAD_URL =
        "https://huggingface.co/$BASIC_PITCH_REPO/resolve/$BASIC_PITCH_REVISION/$BASIC_PITCH_FILE"

    private val basicPitchSpec = LocalModelSpec(
        id = "basic_pitch_litert",
        name = "Spotify Basic Pitch (LiteRT)",
        developer = "Spotify / LiteRT Community",
        family = "Basic Pitch CQT",
        category = ModelCategory.MIDI,
        sizeMb = 1,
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
        runtimeStatus = "Intégré hors ligne dans l'APK · SHA-256 vérifié · LiteRT CPU/GPU",
        selectable = true,
        bundledAssetName = BASIC_PITCH_FILE,
        version = "rev-${BASIC_PITCH_REVISION.take(8)}",
        runtimeName = "LiteRT 2.4.2",
        compatibleFormats = "WAV, FLAC, MP3, M4A, OGG",
        supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
        sourceType = "BUNDLED_ASSET",
        architecture = "CQT CNN (TFLite)",
        recommendedRamMb = 1500
    )

    val v12Catalog: List<LocalModelSpec> = listOf(
        basicPitchSpec,

        // Ultra-compact LLMs (compatible dès 2 Go RAM)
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
            quantization = "Q4_K_M (GGUF)",
            license = "Meta Research",
            sourceUrl = "https://huggingface.co/facebook/MobileLLM-125M",
            downloadUrl = "https://huggingface.co/facebook/MobileLLM-125M/resolve/main/mobilellm-125m-q4_k_m.gguf",
            fileName = "mobilellm-125m-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Routage d'intention rapide, tags audio, commandes courtes",
            runtimeStatus = "Ultra-léger (dès 2 Go RAM) · llama.cpp GGUF",
            selectable = true,
            version = "1.0-125M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Transformer MobileLLM",
            recommendedRamMb = 1536
        ),
        LocalModelSpec(
            id = "smollm2_135m_q4",
            name = "SmolLM2 135M (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama",
            category = ModelCategory.LLM,
            sizeMb = 95,
            ramLoadEstimateMb = 140,
            ramInferenceEstimateMb = 260,
            tempStorageMb = 130,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct-GGUF/resolve/main/smollm2-135m-instruct-q4_k_m.gguf",
            fileName = "smollm2-135m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Analyse de métriques audio, tags, résumés courts, suggestions rapides",
            runtimeStatus = "Ultra-léger (dès 2 Go RAM) · llama.cpp GGUF",
            selectable = true,
            version = "2.0-135M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama-3 Compact",
            recommendedRamMb = 2048
        ),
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
            quantization = "Q4_K_M (GGUF)",
            license = "Sample Code License",
            sourceUrl = "https://huggingface.co/apple/OpenELM-270M-Instruct",
            downloadUrl = "https://huggingface.co/apple/OpenELM-270M-Instruct/resolve/main/openelm-270m-instruct-q4_k_m.gguf",
            fileName = "openelm-270m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Transformation de texte, tags de morceaux, notes rapides",
            runtimeStatus = "Compatible 2–4+ Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "1.0-270M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "OpenELM Non-Uniform",
            recommendedRamMb = 2048
        ),
        LocalModelSpec(
            id = "smollm2_360m_q4",
            name = "SmolLM2 360M (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama",
            category = ModelCategory.LLM,
            sizeMb = 230,
            ramLoadEstimateMb = 310,
            ramInferenceEstimateMb = 480,
            tempStorageMb = 290,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/main/smollm2-360m-instruct-q4_k_m.gguf",
            fileName = "smollm2-360m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Rédaction, explication DSP, analyse de structure musicale",
            runtimeStatus = "Bon compromis vitesse/qualité (3–4+ Go RAM) · llama.cpp GGUF",
            selectable = true,
            version = "2.0-360M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama-3 Compact",
            recommendedRamMb = 3072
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
            quantization = "Q4_K_M (GGUF)",
            license = "Meta Research",
            sourceUrl = "https://huggingface.co/facebook/MobileLLM-350M",
            downloadUrl = "https://huggingface.co/facebook/MobileLLM-350M/resolve/main/mobilellm-350m-q4_k_m.gguf",
            fileName = "mobilellm-350m-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Réponses assistant local, génération de métadonnées audio",
            runtimeStatus = "Adapté dès 3 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "1.0-350M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Transformer MobileLLM",
            recommendedRamMb = 3072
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
            quantization = "Q4_K_M (GGUF)",
            license = "Sample Code License",
            sourceUrl = "https://huggingface.co/apple/OpenELM-450M-Instruct",
            downloadUrl = "https://huggingface.co/apple/OpenELM-450M-Instruct/resolve/main/openelm-450m-instruct-q4_k_m.gguf",
            fileName = "openelm-450m-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Raisonnement texte structuré, expansion de prompts, notes audio",
            runtimeStatus = "Adapté dès 4 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "1.0-450M",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "OpenELM",
            recommendedRamMb = 3584
        ),
        LocalModelSpec(
            id = "qwen25_05b_q4",
            name = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
            developer = "Qwen / Alibaba",
            family = "Qwen 2.5",
            category = ModelCategory.LLM,
            sizeMb = 398,
            ramLoadEstimateMb = 480,
            ramInferenceEstimateMb = 720,
            tempStorageMb = 490,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Multilingue FR/EN/AR, préréglages DSP, paroles et critique rapide",
            runtimeStatus = "Adapté 4+ Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "2.5-0.5B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Qwen2 Transformer",
            recommendedRamMb = 4096
        ),
        LocalModelSpec(
            id = "tinyllama_11b_q4",
            name = "TinyLlama 1.1B Chat (Q4_K_M)",
            developer = "TinyLlama Team",
            family = "Llama",
            category = ModelCategory.LLM,
            sizeMb = 640,
            ramLoadEstimateMb = 820,
            ramInferenceEstimateMb = 1350,
            tempStorageMb = 790,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF",
            downloadUrl = "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            fileName = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Écriture musicale, rimes, conseils studio",
            runtimeStatus = "Recommandé ≥ 6 Go RAM (utilisable sur 4 Go avec marge serrée)",
            selectable = true,
            version = "1.0-1.1B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama Transformer",
            recommendedRamMb = 6144
        ),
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
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/ibm-granite/granite-3.0-1b-instruct",
            downloadUrl = "https://huggingface.co/ibm-granite/granite-3.0-1b-instruct/resolve/main/granite-3.0-1b-instruct-q4_k_m.gguf",
            fileName = "granite-3.0-1b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Workflows structurés JSON, explications DSP, génération de préréglages",
            runtimeStatus = "Recommandé ≥ 6 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "3.0-1B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Granite Transformer",
            recommendedRamMb = 6144
        ),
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
            quantization = "Q4_K_M (GGUF)",
            license = "Llama 3.2 Community",
            sourceUrl = "https://huggingface.co/hugging-quants/Llama-3.2-1B-Instruct-Q4_K_M-GGUF",
            downloadUrl = "https://huggingface.co/hugging-quants/Llama-3.2-1B-Instruct-Q4_K_M-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Critique musicale avancée, raisonnement EQ/compression, paroles",
            runtimeStatus = "Recommandé ≥ 6 Go RAM (4 Go possible en mode Économique)",
            selectable = true,
            version = "3.2-1B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, armeabi-v7a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama 3.2 GQA",
            recommendedRamMb = 6144
        ),

        // Large / Mid-Range+ LLMs (> 900 MiB — débloqués dynamiquement pour appareils 6–32+ Go RAM)
        LocalModelSpec(
            id = "qwen25_15b_q4",
            name = "Qwen 2.5 1.5B Instruct (Q4_K_M)",
            developer = "Qwen / Alibaba",
            family = "Qwen 2.5",
            category = ModelCategory.LLM,
            sizeMb = 980,
            ramLoadEstimateMb = 1200,
            ramInferenceEstimateMb = 1850,
            tempStorageMb = 1250,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Théorie musicale avancée, critique de mixage, scripts complets",
            runtimeStatus = "Recommandé ≥ 6–8 Go RAM (adaptatif) · llama.cpp GGUF",
            selectable = true,
            version = "2.5-1.5B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Qwen2 Transformer",
            recommendedRamMb = 6144
        ),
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
            quantization = "Q4_K_M (GGUF)",
            license = "Stability AI License",
            sourceUrl = "https://huggingface.co/stabilityai/stablelm-2-1_6b-chat",
            downloadUrl = "https://huggingface.co/stabilityai/stablelm-2-1_6b-chat/resolve/main/stablelm-2-1_6b-chat-q4_k_m.gguf",
            fileName = "stablelm-2-1_6b-chat-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Création lyrique étendue, exploration stylistique, notes de production",
            runtimeStatus = "Recommandé ≥ 6–8 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "2.0-1.6B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "StableLM2",
            recommendedRamMb = 8192
        ),
        LocalModelSpec(
            id = "smollm2_17b_q4",
            name = "SmolLM2 1.7B Instruct (Q4_K_M)",
            developer = "HuggingFaceTB",
            family = "SmolLM2 / Llama",
            category = ModelCategory.LLM,
            sizeMb = 1050,
            ramLoadEstimateMb = 1350,
            ramInferenceEstimateMb = 2100,
            tempStorageMb = 1400,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/main/smollm2-1.7b-instruct-q4_k_m.gguf",
            fileName = "smollm2-1.7b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Analyse musicale approfondie, chaînes de mastering, écriture complète",
            runtimeStatus = "Recommandé ≥ 6–8 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "2.0-1.7B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama-3 Compact",
            recommendedRamMb = 8192
        ),
        LocalModelSpec(
            id = "gemma2_2b_q4",
            name = "Gemma 2 2B Instruct (Q4_K_M)",
            developer = "Google (Open Weights)",
            family = "Gemma 2",
            category = ModelCategory.LLM,
            sizeMb = 1600,
            ramLoadEstimateMb = 2100,
            ramInferenceEstimateMb = 2900,
            tempStorageMb = 2100,
            quantization = "Q4_K_M (GGUF)",
            license = "Gemma Terms of Use",
            sourceUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF",
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            fileName = "gemma-2-2b-it-Q4_K_M.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Raisonnement audio haute fidélité, plans multi-étapes",
            runtimeStatus = "Recommandé ≥ 8–12 Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "2.0-2B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Gemma2 Transformer",
            recommendedRamMb = 8192
        ),
        LocalModelSpec(
            id = "qwen25_3b_q4",
            name = "Qwen 2.5 3B Instruct (Q4_K_M)",
            developer = "Qwen / Alibaba",
            family = "Qwen 2.5",
            category = ModelCategory.LLM,
            sizeMb = 1930,
            ramLoadEstimateMb = 2400,
            ramInferenceEstimateMb = 3400,
            tempStorageMb = 2400,
            quantization = "Q4_K_M (GGUF)",
            license = "Apache 2.0",
            sourceUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Mastering expert multilingue, rédaction structurée, orchestration complexe",
            runtimeStatus = "Recommandé ≥ 8–16+ Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "2.5-3B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Qwen2 3B Transformer",
            recommendedRamMb = 12288
        ),
        LocalModelSpec(
            id = "llama32_3b_q4",
            name = "Llama 3.2 3B Instruct (Q4_K_M)",
            developer = "Meta",
            family = "Llama 3.2",
            category = ModelCategory.LLM,
            sizeMb = 2020,
            ramLoadEstimateMb = 2500,
            ramInferenceEstimateMb = 3650,
            tempStorageMb = 2500,
            quantization = "Q4_K_M (GGUF)",
            license = "Llama 3.2 Community",
            sourceUrl = "https://huggingface.co/meta-llama/Llama-3.2-3B-Instruct",
            downloadUrl = "https://huggingface.co/meta-llama/Llama-3.2-3B-Instruct/resolve/main/llama-3.2-3b-instruct-q4_k_m.gguf",
            fileName = "llama-3.2-3b-instruct-q4_k_m.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Assistant studio haute capacité pour appareils 12–32+ Go RAM",
            runtimeStatus = "Recommandé ≥ 12–16+ Go RAM · llama.cpp GGUF",
            selectable = true,
            version = "3.2-3B",
            runtimeName = "llama.cpp (GGUF Android)",
            compatibleFormats = "GGUF v2/v3",
            supportedAbis = "arm64-v8a, x86_64",
            sourceType = "OFFICIAL_GGUF",
            architecture = "Llama 3.2 3B",
            recommendedRamMb = 12288
        )
    )

    val entries: List<LocalModelSpec> = v12Catalog

    fun assessHardwareSafety(
        spec: LocalModelSpec,
        profile: DynamicHardwareProfile,
        performanceMode: PerformanceMode = PerformanceMode.AUTO,
        manualMaxRamMb: Int = 0
    ): HardwareSafetyVerdict {
        val assessment = HardwareAdaptationEngine.assessModel(
            spec = spec,
            profile = profile,
            catalogCandidates = v12Catalog,
            performanceMode = performanceMode,
            manualMaxRamMb = manualMaxRamMb
        )
        val explanation = assessment.warningMessage
            ?: "Compatible avec votre appareil (${profile.totalRamMb} Mo total, ${profile.availableRamMb} Mo libres). Charge ~${spec.ramLoadEstimateMb} Mo, pic ~${spec.ramInferenceEstimateMb} Mo."
        return HardwareSafetyVerdict(
            status = assessment.legacyCompatibility,
            tag = assessment.statusBadge,
            explanation = explanation,
            assessment = assessment
        )
    }

    fun assessHardwareSafety(spec: LocalModelSpec, availableRamMb: Long = 1800L, totalRamMb: Long = 4096L): HardwareSafetyVerdict {
        val sim = HardwareAdaptationEngine.profileForSimulatedRam(
            totalRamMb = totalRamMb.coerceAtLeast(availableRamMb),
            availableRamMb = availableRamMb
        )
        return assessHardwareSafety(spec, sim)
    }

    val selectableEntries: List<LocalModelSpec>
        get() = entries.filter { isSpecSelectable(it) }

    fun isSpecSelectable(spec: LocalModelSpec): Boolean = spec.selectable

    fun filterByCategory(category: ModelCategory?): List<LocalModelSpec> =
        selectableEntries.filter { category == null || it.category == category }

    fun findById(id: String): LocalModelSpec? = entries.firstOrNull { it.id == id }

    fun findV12ModelById(id: String): LocalModelSpec? = v12Catalog.firstOrNull { it.id == id }

    fun loadCustomModels(context: Context): List<LocalModelSpec> {
        val raw = context.getSharedPreferences(PREFS_CUSTOM_MODELS, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_MODELS_JSON, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = ModelCategory.entries.firstOrNull { it.name == o.optString("category") }
                        ?: ModelCategory.AUDIO_ANALYSIS
                    val sizeMb = o.optInt("sizeMb", 1).coerceAtLeast(1)
                    val defaultLoad = if (cat == ModelCategory.LLM) maxOf(sizeMb + 80, 160) else maxOf(sizeMb + 64, 128)
                    val defaultInf = if (cat == ModelCategory.LLM) maxOf((sizeMb * 115) / 100 + 140, 280) else maxOf((sizeMb * 3) / 2, 220)
                    val ramLoad = o.optInt("ramLoadEstimateMb", defaultLoad)
                    val ramInf = o.optInt("ramInferenceEstimateMb", defaultInf)
                    add(
                        LocalModelSpec(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            developer = o.optString("developer", "Custom"),
                            family = o.optString("family", "Custom Model"),
                            category = cat,
                            sizeMb = sizeMb,
                            ramLoadEstimateMb = ramLoad,
                            ramInferenceEstimateMb = ramInf,
                            tempStorageMb = o.optInt("tempStorageMb", sizeMb + 64),
                            quantization = o.optString("quantization", "Custom"),
                            license = o.optString("license", "User-provided"),
                            sourceUrl = o.optString("sourceUrl"),
                            downloadUrl = o.optString("downloadUrl"),
                            expectedSha256 = o.optString("expectedSha256"),
                            fileName = o.optString("fileName"),
                            compatibility = RamCompatibility.RECOMMENDED,
                            tasks = o.optString("tasks", "User-registered model"),
                            runtimeStatus = o.optString("runtimeStatus", "Modèle personnalisé (mmap & vérifié)"),
                            selectable = true,
                            version = o.optString("version", "custom"),
                            runtimeName = o.optString("runtimeName", if (cat == ModelCategory.LLM) "llama.cpp (GGUF)" else "LiteRT / Custom"),
                            compatibleFormats = o.optString("compatibleFormats", "GGUF, TFLite, ONNX, JSON"),
                            supportedAbis = o.optString("supportedAbis", "arm64-v8a, armeabi-v7a, x86_64"),
                            isCustom = true,
                            sourceType = o.optString("sourceType", "CUSTOM_URL"),
                            architecture = o.optString("architecture", o.optString("family", "Custom")),
                            recommendedRamMb = o.optInt("recommendedRamMb", (ramInf * 12) / 10)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadAllEntries(context: Context): List<LocalModelSpec> =
        entries + loadCustomModels(context)

    fun registerCustomModel(context: Context, spec: LocalModelSpec): Pair<Boolean, String?> {
        if (spec.id.isBlank() || spec.name.isBlank()) return false to "Model ID and name are required."
        if (spec.downloadUrl.isNotBlank() && !spec.downloadUrl.startsWith("https://") && !AIRouter.isLocalEndpoint(spec.downloadUrl)) {
            return false to "Custom model download URL must use HTTPS."
        }
        val safeSpec = spec.copy(
            isCustom = true,
            fileName = PathSecurity.sanitizeFileName(spec.fileName.ifBlank { "${spec.id}.bin" })
        )
        val current = loadCustomModels(context).filterNot { it.id == safeSpec.id || (safeSpec.fileName.isNotBlank() && it.fileName == safeSpec.fileName) } + safeSpec
        saveCustomModels(context, current)
        return true to null
    }

    /**
     * Scans [modelsDir] for any valid model files not yet present in catalog or custom registry
     * and automatically registers them so imported or copied models are always immediately usable.
     */
    fun discoverOrphanedModelFiles(context: Context, modelsDir: File): List<LocalModelSpec> {
        if (!modelsDir.exists() || !modelsDir.isDirectory) return loadCustomModels(context)
        val knownFiles = (entries.map { it.fileName } + loadCustomModels(context).map { it.fileName })
            .filter { it.isNotBlank() }
            .toMutableSet()
        val modelExts = setOf("gguf", "tflite", "litertlm", "task", "onnx", "bin")
        modelsDir.listFiles()?.forEach { f ->
            if (!f.isFile || f.length() <= 32L || f.name.startsWith(".")) return@forEach
            val ext = f.extension.lowercase()
            if (ext !in modelExts || f.name in knownFiles) return@forEach
            val ggufMeta = if (ext == "gguf" || ext == "bin") LocalLlmRuntimeEngine.parseGgufHeader(f) else null
            val isGguf = ggufMeta?.isValidGguf == true || ext == "gguf"
            val sizeMb = (f.length() / (1024L * 1024L)).toInt().coerceAtLeast(1)
            val ramLoad = if (isGguf) maxOf(sizeMb + 80, 160) else maxOf(sizeMb + 64, 128)
            val ramInf = if (isGguf) maxOf((sizeMb * 115) / 100 + 140, 280) else maxOf((sizeMb * 3) / 2, 220)
            val spec = LocalModelSpec(
                id = "local_${PathSecurity.sanitizeBaseName(f.nameWithoutExtension).lowercase()}_${f.length() % 100000}",
                name = ggufMeta?.modelName?.takeIf { it.isNotBlank() } ?: f.nameWithoutExtension,
                developer = "Importé (Stockage local)",
                family = ggufMeta?.architecture ?: ext.uppercase(),
                category = if (isGguf) ModelCategory.LLM else ModelCategory.AUDIO_ANALYSIS,
                sizeMb = sizeMb,
                ramLoadEstimateMb = ramLoad,
                ramInferenceEstimateMb = ramInf,
                tempStorageMb = sizeMb,
                quantization = ggufMeta?.quantization ?: ext.uppercase(),
                license = "User provided",
                sourceUrl = "Local Storage",
                fileName = f.name,
                expectedSha256 = "",
                compatibility = RamCompatibility.RECOMMENDED,
                tasks = if (isGguf) "Modèle GGUF local prêt pour llama.cpp" else "Modèle local ($ext)",
                runtimeStatus = "Détecté localement · Prêt",
                selectable = true,
                runtimeName = if (isGguf) "llama.cpp (GGUF)" else "LiteRT / Local",
                compatibleFormats = if (isGguf) "GGUF" else ext.uppercase(),
                isCustom = true,
                sourceType = "LOCAL_DISCOVERY",
                architecture = ggufMeta?.architecture ?: ext.uppercase(),
                recommendedRamMb = (ramInf * 12) / 10
            )
            registerCustomModel(context, spec)
            knownFiles.add(f.name)
        }
        return loadCustomModels(context)
    }

    fun removeCustomModel(context: Context, modelId: String): Boolean {
        val current = loadCustomModels(context)
        val updated = current.filterNot { it.id == modelId }
        if (updated.size == current.size) return false
        saveCustomModels(context, updated)
        return true
    }

    private fun saveCustomModels(context: Context, list: List<LocalModelSpec>) {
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
                put("architecture", m.architecture)
                put("recommendedRamMb", m.recommendedRamMb)
            })
        }
        context.getSharedPreferences(PREFS_CUSTOM_MODELS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM_MODELS_JSON, arr.toString()).apply()
    }

    /**
     * Validates a real downloaded or SAF-imported model file before installation or execution.
     * Enforces real file non-emptiness and optional SHA-256 verification without arbitrary file-size caps.
     */
    fun validateModelFileForInstall(
        file: File,
        @Suppress("UNUSED_PARAMETER") category: ModelCategory,
        expectedSha256: String? = null
    ): ModelValidationResult {
        if (!file.exists() || !file.isFile) {
            return ModelValidationResult(false, 0L, "", "Model file does not exist")
        }
        val size = file.length()
        if (size <= 0L) {
            return ModelValidationResult(false, size, "", "Model file is empty")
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
