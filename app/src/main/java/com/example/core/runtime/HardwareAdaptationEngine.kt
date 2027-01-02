package com.example.core.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.core.ai.LocalModelSpec
import com.example.core.ai.RamCompatibility
import java.io.File
import java.util.Locale

enum class PerformanceMode(val label: String) {
    AUTO("Auto (Adaptatif)"),
    ECO_2GB("Éco (2–3 Go)"),
    BALANCED_4GB("Équilibré (4–6 Go)"),
    PERFORMANCE_8GB("Performance (8–12 Go)"),
    ULTRA_16GB_PLUS("Ultra (16+ Go)")
}

enum class DspPerformanceProfile(val id: String, val label: String) {
    FAST("FAST", "Fast"),
    BALANCED("BALANCED", "Balanced"),
    QUALITY("QUALITY", "Quality"),
    CUSTOM("CUSTOM", "Custom");

    companion object {
        fun fromId(raw: String?): DspPerformanceProfile =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

enum class RamTier(val label: String) {
    TIER_2GB("2–3 Go RAM"),
    TIER_4GB("4–6 Go RAM"),
    TIER_8GB("8–11 Go RAM"),
    TIER_12GB("12–15 Go RAM"),
    TIER_16GB_PLUS("16+ Go RAM")
}

enum class ModelCompatibilityTier {
    RECOMMENDED,
    TIGHT_WARNING,
    INSUFFICIENT_RAM,
    ABI_INCOMPATIBLE,
    RUNTIME_MISSING
}

data class ModelRamAssessment(
    val statusBadge: String,
    val legacyCompatibility: RamCompatibility,
    val warningMessage: String?,
    val canDownload: Boolean,
    val canLoadSafely: Boolean,
    val tier: ModelCompatibilityTier,
    val lighterAlternativeId: String? = null,
    val isCompatible: Boolean = tier != ModelCompatibilityTier.ABI_INCOMPATIBLE && tier != ModelCompatibilityTier.RUNTIME_MISSING,
    val isRecommended: Boolean = tier == ModelCompatibilityTier.RECOMMENDED,
    val isTemporarilyDiscouraged: Boolean = tier == ModelCompatibilityTier.TIGHT_WARNING || tier == ModelCompatibilityTier.INSUFFICIENT_RAM,
    val canInstall: Boolean = canDownload
)

data class AdaptiveDspConfig(
    val chunkFrames: Int,
    val parallelWorkers: Int,
    val maxModelPeakRamMb: Long,
    val defaultLlmContextTokens: Int,
    val allowGpuOffload: Boolean,
    val unloadIdleModels: Boolean
)

data class DynamicHardwareProfile(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int,
    val primaryAbi: String,
    val ramTier: RamTier,
    val recommendedMode: PerformanceMode,
    val maxModelSizeBytes: Long,
    val maxConcurrentThreads: Int,
    val allowGpuOffload: Boolean,
    val lowMemory: Boolean = false
)

object HardwareAdaptationEngine {

    private fun tierForRam(totalRamMb: Long): RamTier = when {
        totalRamMb <= 3072L -> RamTier.TIER_2GB
        totalRamMb <= 6144L -> RamTier.TIER_4GB
        totalRamMb <= 11264L -> RamTier.TIER_8GB
        totalRamMb <= 15360L -> RamTier.TIER_12GB
        else -> RamTier.TIER_16GB_PLUS
    }

    private fun modeForRam(totalRamMb: Long): PerformanceMode = when {
        totalRamMb <= 3072L -> PerformanceMode.ECO_2GB
        totalRamMb <= 6144L -> PerformanceMode.BALANCED_4GB
        totalRamMb <= 14336L -> PerformanceMode.PERFORMANCE_8GB
        else -> PerformanceMode.ULTRA_16GB_PLUS
    }

    fun detect(context: Context, modelsDir: File? = null): DynamicHardwareProfile =
        assessDevice(context)

    fun assessDevice(context: Context): DynamicHardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)

        val totalRamMb = if (mi.totalMem > 0) mi.totalMem / (1024 * 1024) else 4096L
        val availRamMb = if (mi.availMem > 0) mi.availMem / (1024 * 1024) else 1024L
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val mode = modeForRam(totalRamMb)

        val maxModelSize = when (mode) {
            PerformanceMode.ECO_2GB -> 1024L * 1024L * 1024L
            PerformanceMode.BALANCED_4GB -> 2048L * 1024L * 1024L
            PerformanceMode.PERFORMANCE_8GB -> 6000L * 1024L * 1024L
            PerformanceMode.ULTRA_16GB_PLUS -> 32000L * 1024L * 1024L
            PerformanceMode.AUTO -> (totalRamMb * 50L / 100L) * 1024L * 1024L
        }

        val threads = when (mode) {
            PerformanceMode.ECO_2GB -> 2
            PerformanceMode.BALANCED_4GB -> 4.coerceAtMost(cores)
            PerformanceMode.PERFORMANCE_8GB -> 6.coerceAtMost(cores)
            PerformanceMode.ULTRA_16GB_PLUS -> (cores - 1).coerceIn(4, 16)
            PerformanceMode.AUTO -> (cores / 2).coerceIn(2, 8)
        }

        val gpu = totalRamMb >= 4096L && "arm64" in abi

        return DynamicHardwareProfile(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            cpuCores = cores,
            primaryAbi = abi,
            ramTier = tierForRam(totalRamMb),
            recommendedMode = mode,
            maxModelSizeBytes = maxModelSize,
            maxConcurrentThreads = threads,
            allowGpuOffload = gpu,
            lowMemory = mi.lowMemory
        )
    }

    fun resolveDspConfig(
        profile: DynamicHardwareProfile,
        performanceMode: PerformanceMode = PerformanceMode.AUTO
    ): AdaptiveDspConfig {
        val effective = if (performanceMode == PerformanceMode.AUTO) profile.recommendedMode else performanceMode
        val dynamicPeakMb = (profile.availableRamMb * 75L / 100L).coerceAtLeast(384L)
        return when (effective) {
            PerformanceMode.ECO_2GB -> AdaptiveDspConfig(
                chunkFrames = 512,
                parallelWorkers = 1,
                maxModelPeakRamMb = dynamicPeakMb.coerceAtMost((profile.totalRamMb * 55L / 100L).coerceAtLeast(512L)),
                defaultLlmContextTokens = 512,
                allowGpuOffload = false,
                unloadIdleModels = true
            )
            PerformanceMode.BALANCED_4GB -> AdaptiveDspConfig(
                chunkFrames = 1024,
                parallelWorkers = 2,
                maxModelPeakRamMb = dynamicPeakMb.coerceAtMost((profile.totalRamMb * 65L / 100L).coerceAtLeast(1024L)),
                defaultLlmContextTokens = 1024,
                allowGpuOffload = profile.allowGpuOffload,
                unloadIdleModels = true
            )
            PerformanceMode.PERFORMANCE_8GB -> AdaptiveDspConfig(
                chunkFrames = 2048,
                parallelWorkers = 4.coerceAtMost(profile.cpuCores),
                maxModelPeakRamMb = dynamicPeakMb.coerceAtMost((profile.totalRamMb * 70L / 100L).coerceAtLeast(2048L)),
                defaultLlmContextTokens = 2048,
                allowGpuOffload = profile.allowGpuOffload,
                unloadIdleModels = false
            )
            PerformanceMode.ULTRA_16GB_PLUS -> AdaptiveDspConfig(
                chunkFrames = 4096,
                parallelWorkers = (profile.cpuCores - 1).coerceIn(4, 12),
                maxModelPeakRamMb = dynamicPeakMb.coerceAtMost((profile.totalRamMb * 75L / 100L).coerceAtLeast(4096L)),
                defaultLlmContextTokens = 4096,
                allowGpuOffload = profile.allowGpuOffload,
                unloadIdleModels = false
            )
            PerformanceMode.AUTO -> resolveDspConfig(profile, profile.recommendedMode)
        }
    }

    fun resolveChunkFrames(
        profile: DynamicHardwareProfile,
        performanceMode: PerformanceMode = PerformanceMode.AUTO,
        dspProfile: DspPerformanceProfile = DspPerformanceProfile.BALANCED,
        manualChunkFrames: Int = 0,
        lowRamMode: Boolean = false
    ): Int {
        val base = resolveDspConfig(profile, performanceMode).chunkFrames
        val resolved = when (dspProfile) {
            DspPerformanceProfile.FAST -> 512
            DspPerformanceProfile.BALANCED -> {
                if (lowRamMode || profile.lowMemory) base.coerceAtMost(1024) else base
            }
            DspPerformanceProfile.QUALITY -> {
                when {
                    profile.lowMemory -> 2048
                    profile.totalRamMb <= 3072L -> 2048
                    else -> 4096
                }
            }
            DspPerformanceProfile.CUSTOM -> {
                val chosen = if (manualChunkFrames > 0) manualChunkFrames.coerceIn(256, 4096) else base
                if (profile.lowMemory) chosen.coerceAtMost(2048) else chosen
            }
        }
        return resolved.coerceIn(256, 4096)
    }

    fun resolveEffectiveConfig(
        profile: DynamicHardwareProfile,
        performanceMode: PerformanceMode = PerformanceMode.AUTO,
        dspProfile: DspPerformanceProfile = DspPerformanceProfile.BALANCED,
        manualChunkFrames: Int = 0,
        manualParallelWorkers: Int = 0,
        manualMaxRamMb: Int = 0,
        unloadIdleModels: Boolean? = null,
        lowRamMode: Boolean = false
    ): AdaptiveDspConfig {
        val base = resolveDspConfig(profile, performanceMode)
        val chunk = resolveChunkFrames(profile, performanceMode, dspProfile, manualChunkFrames, lowRamMode)
        val workers = when (dspProfile) {
            DspPerformanceProfile.FAST -> 1
            DspPerformanceProfile.BALANCED -> if (lowRamMode || profile.lowMemory) 1 else base.parallelWorkers
            DspPerformanceProfile.QUALITY -> when {
                profile.lowMemory -> 1
                profile.totalRamMb <= 3072L -> 2
                else -> base.parallelWorkers.coerceAtLeast(2).coerceAtMost(profile.cpuCores)
            }
            DspPerformanceProfile.CUSTOM -> {
                if (manualParallelWorkers > 0) manualParallelWorkers.coerceIn(1, profile.cpuCores.coerceAtLeast(1))
                else base.parallelWorkers
            }
        }
        val safeRamCapMb = (profile.totalRamMb * 75L / 100L).coerceAtLeast(512L)
        val maxRamMb = if (manualMaxRamMb > 0) {
            manualMaxRamMb.toLong().coerceIn(256L, safeRamCapMb)
        } else {
            base.maxModelPeakRamMb
        }
        val unload = unloadIdleModels ?: (base.unloadIdleModels || lowRamMode || profile.lowMemory || dspProfile == DspPerformanceProfile.FAST)
        return base.copy(
            chunkFrames = chunk,
            parallelWorkers = workers,
            maxModelPeakRamMb = maxRamMb,
            unloadIdleModels = unload
        )
    }

    fun assessModel(
        spec: LocalModelSpec,
        profile: DynamicHardwareProfile,
        catalogCandidates: List<LocalModelSpec> = emptyList(),
        performanceMode: PerformanceMode = PerformanceMode.AUTO,
        manualMaxRamMb: Int = 0
    ): ModelRamAssessment {
        if (!spec.selectable) {
            return ModelRamAssessment(
                statusBadge = "Runtime requis",
                legacyCompatibility = RamCompatibility.DEFERRED,
                warningMessage = "Runtime requis (${spec.runtimeName}) non disponible sur cet appareil.",
                canDownload = false,
                canLoadSafely = false,
                tier = ModelCompatibilityTier.RUNTIME_MISSING
            )
        }

        val supportedAbis = spec.supportedAbis.lowercase()
        val abiOk = supportedAbis.isBlank() || supportedAbis.contains("all") ||
            supportedAbis.contains(profile.primaryAbi.lowercase()) ||
            (profile.primaryAbi.contains("arm64") && supportedAbis.contains("arm64"))
        if (!abiOk) {
            return ModelRamAssessment(
                statusBadge = "ABI incompatible",
                legacyCompatibility = RamCompatibility.DEFERRED,
                warningMessage = "Architecture ${profile.primaryAbi} non prise en charge (requis : ${spec.supportedAbis}).",
                canDownload = false,
                canLoadSafely = false,
                tier = ModelCompatibilityTier.ABI_INCOMPATIBLE
            )
        }

        val cfg = resolveDspConfig(profile, performanceMode)
        val effectiveLimitMb = if (manualMaxRamMb > 0) manualMaxRamMb.toLong() else cfg.maxModelPeakRamMb
        val peakMb = spec.ramInferenceEstimateMb.toLong().coerceAtLeast(spec.ramLoadEstimateMb.toLong())
        val minReserveMb = maxOf(128L, profile.totalRamMb / 20L)
        val usableAvailableMb = (profile.availableRamMb - minReserveMb).coerceAtLeast(0L)
        val maxTotalShareMb = profile.totalRamMb * 75L / 100L

        return when {
            profile.lowMemory -> ModelRamAssessment(
                statusBadge = "RAM critique",
                legacyCompatibility = RamCompatibility.DEFERRED,
                warningMessage = "Le système signale une pression mémoire critique. Fermez d'autres apps avant de charger ${spec.name}.",
                canDownload = true,
                canLoadSafely = false,
                tier = ModelCompatibilityTier.INSUFFICIENT_RAM
            )
            peakMb <= effectiveLimitMb && peakMb <= usableAvailableMb -> ModelRamAssessment(
                statusBadge = "Recommandé (${profile.ramTier.label})",
                legacyCompatibility = RamCompatibility.RECOMMENDED,
                warningMessage = null,
                canDownload = true,
                canLoadSafely = true,
                tier = ModelCompatibilityTier.RECOMMENDED
            )
            peakMb <= usableAvailableMb && peakMb <= maxTotalShareMb -> ModelRamAssessment(
                statusBadge = "Marge RAM serrée",
                legacyCompatibility = RamCompatibility.CAUTION,
                warningMessage = "Pic estimé ~${peakMb} Mo pour ${profile.availableRamMb} Mo libres (réserve sécurité ${minReserveMb} Mo). Le chargement reste possible avec prudence.",
                canDownload = true,
                canLoadSafely = true,
                tier = ModelCompatibilityTier.TIGHT_WARNING
            )
            else -> {
                val alt = catalogCandidates
                    .filter { it.selectable && it.id != spec.id && it.ramInferenceEstimateMb < spec.ramInferenceEstimateMb }
                    .minByOrNull { kotlin.math.abs(it.ramInferenceEstimateMb - effectiveLimitMb.toInt()) }
                val altHint = alt?.let { " Alternative plus légère : ${it.name}." } ?: ""
                val reason = if (peakMb > usableAvailableMb) {
                    "Pic estimé ~${peakMb} Mo dépasse la RAM libre utile (${usableAvailableMb} Mo après réserve de ${minReserveMb} Mo sur ${profile.availableRamMb} Mo libres)."
                } else {
                    "Pic estimé ~${peakMb} Mo dépasse la capacité utile de cet appareil (${profile.totalRamMb} Mo)."
                }
                ModelRamAssessment(
                    statusBadge = "RAM insuffisante",
                    legacyCompatibility = RamCompatibility.DEFERRED,
                    warningMessage = "$reason$altHint Téléchargement autorisé pour archivage ou usage ultérieur.",
                    canDownload = true,
                    canLoadSafely = false,
                    tier = ModelCompatibilityTier.INSUFFICIENT_RAM,
                    lighterAlternativeId = alt?.id
                )
            }
        }
    }

    fun profileForSimulatedRam(
        totalRamMb: Long,
        availableRamMb: Long,
        lowMemory: Boolean = false
    ): DynamicHardwareProfile {
        val safeTotal = totalRamMb.coerceAtLeast(512L)
        val safeAvail = availableRamMb.coerceIn(0L, safeTotal)
        val mode = modeForRam(safeTotal)
        return DynamicHardwareProfile(
            totalRamMb = safeTotal,
            availableRamMb = safeAvail,
            cpuCores = if (safeTotal >= 8192L) 8 else if (safeTotal >= 4096L) 6 else 4,
            primaryAbi = "arm64-v8a",
            ramTier = tierForRam(safeTotal),
            recommendedMode = mode,
            maxModelSizeBytes = (safeTotal * 70L / 100L) * 1024L * 1024L,
            maxConcurrentThreads = if (safeTotal >= 8192L) 6 else if (safeTotal >= 4096L) 4 else 2,
            allowGpuOffload = safeTotal >= 4096L,
            lowMemory = lowMemory
        )
    }

    fun getStorageSummary(context: Context): String {
        val dir = context.filesDir
        val stat = StatFs(dir.path)
        val availableBytes = stat.availableBlocksLong * stat.blockSizeLong
        val totalBytes = stat.blockCountLong * stat.blockSizeLong
        val freeMb = availableBytes / (1024 * 1024)
        val totalMb = totalBytes / (1024 * 1024)
        return String.format(Locale.US, "%d Mo libres sur %d Mo", freeMb, totalMb)
    }
}
