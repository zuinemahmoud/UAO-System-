package com.example.core.autopilot

import com.example.core.models.EngineAvailability
import com.example.core.models.ExportFormat

enum class ToolRiskLevel { LOW, MEDIUM, HIGH }

data class RegisteredAudioTool(
    val id: String,
    val name: String,
    val version: String,
    val category: String,
    val supportedFormats: List<String>,
    val estimatedRamMb: Int,
    val cpuSpeedClass: String,
    val offlineCapable: Boolean,
    val dependencies: List<String>,
    val license: String,
    val supportsCancel: Boolean,
    val supportsResume: Boolean,
    val riskLevel: ToolRiskLevel,
    val available: Boolean,
    val unavailableReason: String? = null
)

/**
 * Central Tool Registry / Audio Capability Manager for UAO V5.0 Autopilot.
 * Declares every DSP, codec, metadata, QA, and optional external engine honestly
 * so the orchestrator never schedules unavailable codecs (FLAC/MP3/OGG/Opus)
 * or unbundled runtimes (FFmpeg/LiteRT-LM/AcoustID).
 */
object AudioToolRegistry {

    fun allTools(availability: EngineAvailability = EngineAvailability()): List<RegisteredAudioTool> = listOf(
        RegisteredAudioTool(
            id = "uao_analyzer_bs1770",
            name = "UAO AudioAnalyzer (BS.1770-4 / 4x TP / FFT-1024)",
            version = "4.4",
            category = "ANALYSIS",
            supportedFormats = listOf("WAV", "AIFF", "MP3_DEC", "AAC_DEC", "FLAC_DEC", "OGG_DEC"),
            estimatedRamMb = 12,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("Pure-Kotlin", "Android MediaCodec"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_smart_auto",
            name = "SmartAutoEngine (Rule & Conflict Resolver)",
            version = "5.0",
            category = "DECISION",
            supportedFormats = listOf("ANALYSIS_METRICS"),
            estimatedRamMb = 2,
            cpuSpeedClass = "INSTANT",
            offlineCapable = true,
            dependencies = emptyList(),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = false,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = true
        ),
        RegisteredAudioTool(
            id = "uao_cleaner",
            name = "AudioCleaner (DC, HPF, De-Hum, De-Clip, Click, Gate, Trim)",
            version = "4.4",
            category = "CLEANING",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 16,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("WavCodec"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.MEDIUM,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_enhancer",
            name = "AudioEnhancer (Warmth, Presence, Clarity, Width)",
            version = "4.4",
            category = "ENHANCE",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 18,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("WavCodec", "BiquadFilter"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.MEDIUM,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_master_v9",
            name = "UaoV9MasteringEngine (10-Stage DSP + 4x TP Limiter)",
            version = "9.0",
            category = "MASTER",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 28,
            cpuSpeedClass = "MEDIUM",
            offlineCapable = true,
            dependencies = listOf("WavCodec", "BiquadFilter", "FftProcessor"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.MEDIUM,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "mfth_reference_chain",
            name = "MFTH Studio Protected Chain (HPF 24Hz / Soft Comp / -13 LUFS)",
            version = "1.0",
            category = "MASTER",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 20,
            cpuSpeedClass = "MEDIUM",
            offlineCapable = true,
            dependencies = listOf("WavCodec", "BiquadFilter"),
            license = "MFTH Studio Reference Spec",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_comparator",
            name = "AudioComparator (A/B/C Loudness-Matched Delta)",
            version = "4.4",
            category = "COMPARE",
            supportedFormats = listOf("ANALYSIS_METRICS"),
            estimatedRamMb = 4,
            cpuSpeedClass = "INSTANT",
            offlineCapable = true,
            dependencies = emptyList(),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = false,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = true
        ),
        RegisteredAudioTool(
            id = "uao_metadata_riff",
            name = "MetadataEditor (WAV RIFF LIST/INFO + JSON Sidecar)",
            version = "4.4",
            category = "METADATA",
            supportedFormats = listOf("WAV", "JSON_SIDECAR"),
            estimatedRamMb = 6,
            cpuSpeedClass = "INSTANT",
            offlineCapable = true,
            dependencies = listOf("WavCodec"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = false,
            supportsResume = true,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.riffMetadataWriter
        ),
        RegisteredAudioTool(
            id = "uao_cover_studio",
            name = "CoverStudio Renderer (1080px Square PNG + EXIF Safe)",
            version = "4.3",
            category = "COVER",
            supportedFormats = listOf("PNG"),
            estimatedRamMb = 24,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("Android Bitmap/Canvas"),
            license = "Android Platform SDK",
            supportsCancel = false,
            supportsResume = true,
            riskLevel = ToolRiskLevel.LOW,
            available = true
        ),
        RegisteredAudioTool(
            id = "uao_fingerprinter_fft",
            name = "AudioFingerprinter (Offline FFT Constellation + SHA-256)",
            version = "4.4",
            category = "FINGERPRINT",
            supportedFormats = listOf("WAV", "DECODED_PCM"),
            estimatedRamMb = 14,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("FftProcessor"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_watermarker_bpsk",
            name = "AudioWatermarker (Meta + Audible + BPSK 16.2 kHz)",
            version = "4.4",
            category = "WATERMARK",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 16,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("WavCodec"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.MEDIUM,
            available = availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_converter_wav_aac",
            name = "AudioConverter (WAV 16/24 + FLAC + MP3 + Opus + MediaCodec AAC)",
            version = "5.1",
            category = "CONVERT_EXPORT",
            supportedFormats = listOf("WAV_16", "WAV_24", "FLAC", "AAC_M4A", "MP3", "OPUS"),
            estimatedRamMb = 28,
            cpuSpeedClass = "MEDIUM",
            offlineCapable = true,
            dependencies = listOf("WavCodec", "FlacEncoder", "Jump3r 1.0.5", "Concentus 1.0.2", "Android MediaCodec"),
            license = "Internal + LGPL/BSD-3 Pure-JVM",
            supportsCancel = true,
            supportsResume = true,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.pureKotlinDsp && availability.androidMediaCodec
        ),
        RegisteredAudioTool(
            id = "uao_qa_verifier",
            name = "AudioQualityVerifier + QualityGuardian",
            version = "5.1",
            category = "QA",
            supportedFormats = listOf("WAV", "FLAC", "AAC_M4A", "MP3", "OPUS"),
            estimatedRamMb = 14,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("AudioAnalyzer", "MediaDecoder"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = true
        ),
        RegisteredAudioTool(
            id = "codec_flac_optional",
            name = "FLAC Lossless Encoder (RFC 9639 Pure-Kotlin)",
            version = "1.0",
            category = "CONVERT_EXPORT",
            supportedFormats = listOf("FLAC"),
            estimatedRamMb = 8,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("FlacEncoder (Pure-Kotlin RFC 9639)"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.flacBundled && availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "codec_mp3_optional",
            name = "MP3 Encoder (Jump3r LAME Pure-Java)",
            version = "1.0.5",
            category = "CONVERT_EXPORT",
            supportedFormats = listOf("MP3"),
            estimatedRamMb = 10,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("de.sciss:jump3r:1.0.5"),
            license = "LGPL-2.0",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.mp3Bundled && availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "codec_ogg_opus_optional",
            name = "Opus Encoder (Concentus OggOpus)",
            version = "1.0.2",
            category = "CONVERT_EXPORT",
            supportedFormats = listOf("OPUS"),
            estimatedRamMb = 10,
            cpuSpeedClass = "FAST",
            offlineCapable = true,
            dependencies = listOf("io.github.jaredmdobson:concentus:1.0.2"),
            license = "BSD-3-Clause (Opus)",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.opusBundled && availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "uao_stem_separator_4",
            name = "StemSeparatorEngine (HPSS + M/S + Band Masking 4-Stem)",
            version = "1.0",
            category = "STEMS",
            supportedFormats = listOf("WAV"),
            estimatedRamMb = 24,
            cpuSpeedClass = "MEDIUM",
            offlineCapable = true,
            dependencies = listOf("FftProcessor", "WavCodec"),
            license = "Internal MFTH/UAO Clean-Room",
            supportsCancel = true,
            supportsResume = false,
            riskLevel = ToolRiskLevel.MEDIUM,
            available = availability.stemSeparatorBundled && availability.pureKotlinDsp
        ),
        RegisteredAudioTool(
            id = "external_ffmpeg",
            name = "FFmpeg / FFprobe CLI",
            version = "not-bundled",
            category = "EXTERNAL",
            supportedFormats = emptyList(),
            estimatedRamMb = 0,
            cpuSpeedClass = "N/A",
            offlineCapable = true,
            dependencies = listOf("FFmpeg static/shared binary"),
            license = "LGPL/GPL (not bundled)",
            supportsCancel = false,
            supportsResume = false,
            riskLevel = ToolRiskLevel.HIGH,
            available = availability.ffmpegBundled,
            unavailableReason = "FFmpeg binary is not bundled in this APK."
        ),
        RegisteredAudioTool(
            id = "runtime_litert_lm",
            name = "LiteRT-LM On-Device LLM Runtime",
            version = "not-bundled",
            category = "AI_LOCAL",
            supportedFormats = listOf("LITERTLM"),
            estimatedRamMb = 0,
            cpuSpeedClass = "N/A",
            offlineCapable = true,
            dependencies = listOf("LiteRT-LM AAR (.task format)"),
            license = "Apache-2.0 (runtime absent)",
            supportsCancel = false,
            supportsResume = false,
            riskLevel = ToolRiskLevel.HIGH,
            available = false,
            unavailableReason = "LiteRT-LM (.task) runtime non inclus ; UAO utilise llama.cpp (GGUF) et son Intelligence Native."
        ),
        RegisteredAudioTool(
            id = "lookup_acoustid",
            name = "AcoustID / MusicBrainz Lookup",
            version = "offline-only",
            category = "FINGERPRINT",
            supportedFormats = listOf("FINGERPRINT"),
            estimatedRamMb = 0,
            cpuSpeedClass = "N/A",
            offlineCapable = false,
            dependencies = listOf("fpcalc", "AcoustID API Key", "Network"),
            license = "Web API",
            supportsCancel = false,
            supportsResume = false,
            riskLevel = ToolRiskLevel.LOW,
            available = availability.fpcalcBundled,
            unavailableReason = "Offline-first build without bundled fpcalc binary or AcoustID lookup key."
        )
    )

    fun isExportFormatAvailable(format: ExportFormat, availability: EngineAvailability = EngineAvailability()): Boolean {
        if (!format.supportedNatively) return false
        return when (format) {
            ExportFormat.WAV_16, ExportFormat.WAV_24, ExportFormat.WAV_32F -> availability.pureKotlinDsp
            ExportFormat.FLAC -> availability.pureKotlinDsp && availability.flacBundled
            ExportFormat.AAC_M4A -> availability.pureKotlinDsp && availability.androidMediaCodec
            ExportFormat.MP3 -> availability.pureKotlinDsp && availability.mp3Bundled
            ExportFormat.OPUS -> availability.pureKotlinDsp && availability.opusBundled
            ExportFormat.OGG_VORBIS -> false
        }
    }

    fun getTool(id: String, availability: EngineAvailability = EngineAvailability()): RegisteredAudioTool? =
        allTools(availability).firstOrNull { it.id == id }
}
