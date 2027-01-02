package com.example.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.ModelCompatibilityTier
import com.example.core.runtime.PerformanceMode
import com.example.core.security.PathSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class DeviceMemorySnapshot(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val lowMemory: Boolean
)

data class ModelRuntimeEntry(
    val modelId: String,
    val state: ModelInstallState = ModelInstallState.AVAILABLE,
    val progress: Float = 0f,
    val installedPath: String? = null,
    val verifiedSha256: String? = null,
    val fileSizeBytes: Long = 0L,
    val message: String? = null
)

data class DownloadOutcome(
    val success: Boolean,
    val file: File? = null,
    val sha256: String? = null,
    val error: String? = null
)

/**
 * Coordinates local AI model lifecycle dynamically across Android devices (2 GB to 32+ GB RAM):
 * - Single-engine lock (Mutex) to prevent unmanaged peak-RAM spikes during simultaneous heavy loads.
 * - Real Android ActivityManager.MemoryInfo & StatFs checks via [HardwareAdaptationEngine].
 * - Zero arbitrary file-size cap (900 MiB cap removed); allows resume/cancel + SHA-256 verification.
 * - Explicit unload/release and delete support.
 */
object ModelOrchestrator {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    private val engineMutex = Mutex()
    private val _activeEngineId = MutableStateFlow<String?>(null)
    val activeEngineId: StateFlow<String?> = _activeEngineId.asStateFlow()

    private val _profile = MutableStateFlow(OperatingProfile.BALANCED)
    val profile: StateFlow<OperatingProfile> = _profile.asStateFlow()

    private val _states = MutableStateFlow<Map<String, ModelRuntimeEntry>>(emptyMap())
    val states: StateFlow<Map<String, ModelRuntimeEntry>> = _states.asStateFlow()

    private val resourceReleasers = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()

    fun registerReleaser(modelId: String, releaser: () -> Unit) {
        resourceReleasers[modelId] = releaser
    }

    fun unregisterReleaser(modelId: String) {
        resourceReleasers.remove(modelId)
    }

    fun setProfile(next: OperatingProfile) {
        _profile.value = next
    }

    fun getState(modelId: String): ModelRuntimeEntry =
        _states.value[modelId] ?: ModelRuntimeEntry(modelId = modelId)

    private fun updateState(modelId: String, transform: (ModelRuntimeEntry) -> ModelRuntimeEntry) {
        val current = _states.value.toMutableMap()
        val existing = current[modelId] ?: ModelRuntimeEntry(modelId = modelId)
        current[modelId] = transform(existing)
        _states.value = current
    }

    fun readDeviceMemory(context: Context): DeviceMemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return DeviceMemorySnapshot(0L, 0L, false)
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return DeviceMemorySnapshot(
            totalRamMb = info.totalMem / (1024L * 1024L),
            availableRamMb = info.availMem / (1024L * 1024L),
            lowMemory = info.lowMemory
        )
    }

    fun availableDiskMb(dir: File): Long {
        return try {
            dir.mkdirs()
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Real storage-space check before download/install (unknown/0 MB safely refused).
     */
    fun checkDiskSpaceForInstall(spec: LocalModelSpec, freeMb: Long): Pair<Boolean, String?> {
        val neededDiskMb = maxOf(spec.sizeMb.toLong() + 64L, spec.tempStorageMb.toLong(), 16L)
        if (freeMb <= 0L) {
            return false to "Espace disque disponible non vérifiable ($freeMb Mo). Installation refusée par sécurité."
        }
        if (freeMb < neededDiskMb) {
            return false to "Stockage insuffisant ($freeMb Mo libres, ~${neededDiskMb} Mo requis avec tampon)."
        }
        return true to null
    }

    fun canLoadModel(
        spec: LocalModelSpec,
        availableRamMb: Long,
        lowMemory: Boolean = false,
        totalRamMb: Long = maxOf(availableRamMb * 2L, 4096L),
        allowTightOverride: Boolean = true,
        allowUserOverride: Boolean = false
    ): Pair<Boolean, String?> {
        if (!ModelCatalog.isSpecSelectable(spec)) {
            return false to "Le runtime requis (${spec.runtimeName}) n'est pas disponible pour ${spec.name}."
        }
        if (lowMemory && !allowUserOverride) {
            return false to "Le système signale un manque critique de RAM ; libérez de la mémoire avant de charger ${spec.name}."
        }
        if (availableRamMb <= 0L && !allowUserOverride) {
            return false to "RAM disponible insuffisante ($availableRamMb Mo) pour charger ${spec.name}."
        }
        val simProfile = HardwareAdaptationEngine.profileForSimulatedRam(
            totalRamMb = totalRamMb.coerceAtLeast(availableRamMb),
            availableRamMb = availableRamMb,
            lowMemory = lowMemory
        )
        val assessment = HardwareAdaptationEngine.assessModel(spec, simProfile, ModelCatalog.v12Catalog)
        return when (assessment.tier) {
            ModelCompatibilityTier.RECOMMENDED -> true to null
            ModelCompatibilityTier.TIGHT_WARNING -> {
                if ((allowTightOverride && assessment.canLoadSafely) || allowUserOverride) true to assessment.warningMessage
                else false to assessment.warningMessage
            }
            ModelCompatibilityTier.INSUFFICIENT_RAM -> {
                if (allowUserOverride) true to assessment.warningMessage
                else false to assessment.warningMessage
            }
            ModelCompatibilityTier.ABI_INCOMPATIBLE,
            ModelCompatibilityTier.RUNTIME_MISSING -> false to assessment.warningMessage
        }
    }

    fun refreshInstalledStates(modelsDir: File, customModels: List<LocalModelSpec> = emptyList()) {
        (ModelCatalog.entries + customModels).distinctBy { it.id }.forEach { spec ->
            val file = resolveModelFile(modelsDir, spec)
            if (file.exists() && file.length() > 0L) {
                val valid = ModelCatalog.validateModelFileForInstall(file, spec.category, spec.expectedSha256)
                if (valid.valid) {
                    updateState(spec.id) {
                        it.copy(
                            state = ModelInstallState.INSTALLED,
                            progress = 1f,
                            installedPath = file.absolutePath,
                            verifiedSha256 = valid.actualSha256,
                            fileSizeBytes = valid.actualSizeBytes,
                            message = "Prêt (${valid.actualSizeBytes / 1024} Ko vérifiés)"
                        )
                    }
                } else {
                    updateState(spec.id) {
                        it.copy(
                            state = ModelInstallState.FAILED,
                            progress = 0f,
                            installedPath = file.absolutePath,
                            fileSizeBytes = file.length(),
                            message = valid.error ?: "Échec de vérification SHA-256"
                        )
                    }
                }
            } else {
                updateState(spec.id) {
                    val state = if (!ModelCatalog.isSpecSelectable(spec) || (spec.downloadUrl.isBlank() && spec.bundledAssetName.isBlank())) {
                        ModelInstallState.UNAVAILABLE
                    } else {
                        ModelInstallState.AVAILABLE
                    }
                    it.copy(
                        state = state,
                        progress = 0f,
                        installedPath = null,
                        verifiedSha256 = null,
                        fileSizeBytes = 0L,
                        message = if (state == ModelInstallState.UNAVAILABLE) spec.runtimeStatus else "Disponible au téléchargement"
                    )
                }
            }
        }
    }

    fun ensureBundledAssetsInstalled(
        context: Context,
        modelsDir: File,
        tempDir: File? = null
    ): List<String> {
        val installedIds = mutableListOf<String>()
        for (spec in ModelCatalog.selectableEntries) {
            if (spec.bundledAssetName.isBlank()) continue
            val file = ensureBundledModelInstalled(context, spec, modelsDir, tempDir)
            if (file != null) installedIds.add(spec.id)
        }
        refreshInstalledStates(modelsDir)
        return installedIds
    }

    fun ensureBundledBasicPitchInstalled(context: Context, modelsDir: File, tempDir: File? = null): File? {
        val spec = ModelCatalog.findById("basic_pitch_litert") ?: return null
        val file = ensureBundledModelInstalled(context, spec, modelsDir, tempDir)
        refreshInstalledStates(modelsDir)
        return file
    }

    fun ensureBundledModelInstalled(
        context: Context,
        spec: LocalModelSpec,
        modelsDir: File,
        tempDir: File? = null
    ): File? {
        if (!ModelCatalog.isSpecSelectable(spec) || spec.bundledAssetName.isBlank()) return null
        val targetFile = resolveModelFile(modelsDir, spec)
        if (targetFile.exists() && targetFile.length() > 0L) {
            val existingCheck = ModelCatalog.validateModelFileForInstall(targetFile, spec.category, spec.expectedSha256)
            if (existingCheck.valid) return targetFile
        }
        modelsDir.mkdirs()
        val scratchDir = (tempDir ?: modelsDir).apply { mkdirs() }
        val tmpFile = PathSecurity.resolveSafeChild(scratchDir, "${spec.id}_asset_${System.nanoTime()}.part")
        return try {
            context.assets.open(spec.bundledAssetName).use { input ->
                tmpFile.outputStream().buffered(32 * 1024).use { out ->
                    input.copyTo(out)
                    out.flush()
                }
            }
            val check = ModelCatalog.validateModelFileForInstall(tmpFile, spec.category, spec.expectedSha256)
            if (!check.valid) {
                tmpFile.delete()
                updateState(spec.id) {
                    it.copy(
                        state = ModelInstallState.FAILED,
                        progress = 0f,
                        message = check.error ?: "Asset integrity check failed"
                    )
                }
                return null
            }
            PathSecurity.atomicCommit(tmpFile, targetFile, modelsDir.parentFile ?: modelsDir)
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.INSTALLED,
                    progress = 1f,
                    installedPath = targetFile.absolutePath,
                    verifiedSha256 = check.actualSha256,
                    fileSizeBytes = check.actualSizeBytes,
                    message = "Prêt (${check.actualSizeBytes / 1024} Ko vérifiés)"
                )
            }
            targetFile
        } catch (e: Exception) {
            if (tmpFile.exists()) tmpFile.delete()
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.FAILED,
                    progress = 0f,
                    message = "Impossible d'extraire '${spec.bundledAssetName}' : ${e.message}"
                )
            }
            null
        }
    }

    fun resolveModelFile(modelsDir: File, spec: LocalModelSpec): File {
        val safeName = PathSecurity.sanitizeFileName(spec.fileName.ifBlank { "${spec.id}.bin" })
        return PathSecurity.resolveSafeChild(modelsDir, safeName)
    }

    suspend fun <T> withSingleEngine(modelId: String, block: suspend () -> T): T {
        return engineMutex.withLock {
            _activeEngineId.value = modelId
            updateState(modelId) { it.copy(state = ModelInstallState.RUNNING, message = "Exécution en cours…") }
            try {
                block()
            } finally {
                unloadCurrent(modelId)
            }
        }
    }

    fun unloadCurrent(modelId: String? = null) {
        val target = modelId ?: _activeEngineId.value ?: return
        val releaser = resourceReleasers.remove(target)
        if (releaser != null) {
            runCatching { releaser() }
        }
        if (_activeEngineId.value == target) {
            _activeEngineId.value = null
        }
        updateState(target) {
            val restored = if (it.installedPath != null) ModelInstallState.INSTALLED else ModelInstallState.AVAILABLE
            it.copy(state = restored, message = if (releaser != null) "Déchargé (ressources libérées)" else "Déchargé")
        }
    }

    private const val PREFS_ORCH = "uao_v7_model_orchestrator"
    private const val KEY_MAX_MEMORY_MB = "max_memory_limit_mb"

    /**
     * Dynamically scales RAM budget from the device's real memory (2 GB -> 32+ GB) when no
     * manual user override is saved. Never enforces an arbitrary 3584 MB ceiling.
     */
    fun getMaxMemoryLimitMb(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_ORCH, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_MAX_MEMORY_MB)) {
            return prefs.getInt(KEY_MAX_MEMORY_MB, 1200).coerceAtLeast(256)
        }
        val profile = HardwareAdaptationEngine.detect(context)
        val cfg = HardwareAdaptationEngine.resolveDspConfig(profile, PerformanceMode.AUTO)
        return cfg.maxModelPeakRamMb.toInt().coerceAtLeast(256)
    }

    fun setMaxMemoryLimitMb(context: Context, limitMb: Int) {
        context.getSharedPreferences(PREFS_ORCH, Context.MODE_PRIVATE)
            .edit().putInt(KEY_MAX_MEMORY_MB, limitMb.coerceAtLeast(256)).apply()
    }

    fun clearManualMemoryLimit(context: Context) {
        context.getSharedPreferences(PREFS_ORCH, Context.MODE_PRIVATE)
            .edit().remove(KEY_MAX_MEMORY_MB).apply()
    }

    private fun partFileFor(tempDir: File, spec: LocalModelSpec): File =
        PathSecurity.resolveSafeChild(tempDir, "${PathSecurity.sanitizeBaseName(spec.id)}.download.part")

    private fun manifestFileFor(tempDir: File, spec: LocalModelSpec): File =
        PathSecurity.resolveSafeChild(tempDir, "${PathSecurity.sanitizeBaseName(spec.id)}.download.json")

    fun cleanupUnusedTempDownloads(tempDir: File, maxAgeMs: Long = 0L): Int {
        if (!tempDir.exists()) return 0
        val now = System.currentTimeMillis()
        var deleted = 0
        tempDir.listFiles()?.forEach { f ->
            val isModelTemp = f.name.endsWith(".part") || f.name.endsWith(".download.json")
            if (isModelTemp && f.isFile && (maxAgeMs <= 0L || (now - f.lastModified()) >= maxAgeMs)) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }

    fun importModelFile(
        sourceFile: File,
        spec: LocalModelSpec,
        modelsDir: File,
        tempDir: File
    ): DownloadOutcome {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return DownloadOutcome(false, error = "Le fichier importé n'existe pas.")
        }
        val validation = ModelCatalog.validateModelFileForInstall(sourceFile, spec.category, spec.expectedSha256)
        if (!validation.valid) {
            updateState(spec.id) { it.copy(state = ModelInstallState.FAILED, message = validation.error) }
            return DownloadOutcome(false, error = validation.error ?: "Validation échouée")
        }
        modelsDir.mkdirs()
        tempDir.mkdirs()
        val tmp = PathSecurity.resolveSafeChild(tempDir, "${spec.id}_import_${System.nanoTime()}.part")
        val target = resolveModelFile(modelsDir, spec)
        return try {
            sourceFile.inputStream().use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
            PathSecurity.atomicCommit(tmp, target, modelsDir.parentFile ?: modelsDir)
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.INSTALLED,
                    progress = 1f,
                    installedPath = target.absolutePath,
                    verifiedSha256 = validation.actualSha256,
                    fileSizeBytes = validation.actualSizeBytes,
                    message = "Importé & SHA-256 vérifié (${validation.actualSizeBytes / 1024} Ko)"
                )
            }
            DownloadOutcome(true, file = target, sha256 = validation.actualSha256)
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            DownloadOutcome(false, error = e.message ?: "Échec d'importation")
        }
    }

    fun testModelRuntime(spec: LocalModelSpec, modelsDir: File): Pair<Boolean, String> {
        val file = resolveModelFile(modelsDir, spec)
        if (!file.exists() || file.length() <= 0L) {
            return false to "Fichier du modèle non installé."
        }
        val check = ModelCatalog.validateModelFileForInstall(file, spec.category, spec.expectedSha256)
        if (!check.valid) return false to (check.error ?: "Échec d'intégrité")
        return if (spec.id == "basic_pitch_litert") {
            true to "Artefact Basic Pitch LiteRT vérifié (${check.actualSizeBytes / 1024} Ko, SHA-256 OK, prêt pour l'inférence)."
        } else {
            true to "Fichier modèle vérifié sur disque (${check.actualSizeBytes / 1024} Ko, SHA-256 OK)."
        }
    }

    /**
     * Downloads a model on demand into [modelsDir], enforcing real disk availability,
     * HTTP Range resume, cooperative pause/cancel, and SHA-256 verification before install.
     * No artificial file-size limit is applied.
     */
    suspend fun downloadModel(
        spec: LocalModelSpec,
        modelsDir: File,
        tempDir: File,
        cancelFlag: AtomicBoolean,
        pauseFlag: AtomicBoolean = AtomicBoolean(false),
        allowHttpForLocalTests: Boolean = false,
        freeSpaceMbOverride: Long? = null
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        if (!ModelCatalog.isSpecSelectable(spec)) {
            val msg = "Runtime indisponible pour ce modèle (${spec.runtimeName})"
            updateState(spec.id) { it.copy(state = ModelInstallState.INCOMPATIBLE, message = msg) }
            return@withContext DownloadOutcome(false, error = msg)
        }
        val schemeOk = spec.downloadUrl.startsWith("https://") ||
            (allowHttpForLocalTests && (
                spec.downloadUrl.startsWith("http://127.0.0.1") ||
                    spec.downloadUrl.startsWith("http://localhost")
                ))
        if (spec.downloadUrl.isBlank() || !schemeOk) {
            val msg = "Aucune URL HTTPS configurée pour ${spec.name}"
            updateState(spec.id) { it.copy(state = ModelInstallState.UNAVAILABLE, message = msg) }
            return@withContext DownloadOutcome(false, error = msg)
        }

        val freeMb = freeSpaceMbOverride ?: availableDiskMb(modelsDir)
        val (diskOk, diskMsg) = checkDiskSpaceForInstall(spec, freeMb)
        if (!diskOk) {
            val msg = diskMsg ?: "Stockage insuffisant"
            updateState(spec.id) { it.copy(state = ModelInstallState.FAILED, message = msg) }
            return@withContext DownloadOutcome(false, error = msg)
        }

        modelsDir.mkdirs()
        tempDir.mkdirs()
        val tmpFile = partFileFor(tempDir, spec)
        val manifestFile = manifestFileFor(tempDir, spec)
        val targetFile = resolveModelFile(modelsDir, spec)
        var existingBytes = if (tmpFile.exists()) tmpFile.length() else 0L
        var conn: HttpURLConnection? = null

        try {
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.DOWNLOADING,
                    progress = 0f,
                    fileSizeBytes = existingBytes,
                    message = if (existingBytes > 0L) "Reprise depuis ${existingBytes / 1024} Ko…" else "Connexion…"
                )
            }
            conn = (URL(spec.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "UAO-System-Android/1.0")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            val code = conn.responseCode
            val resumed = existingBytes > 0L && code == HttpURLConnection.HTTP_PARTIAL
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code lors du téléchargement de ${spec.name}")
            }
            if (!resumed && existingBytes > 0L) {
                existingBytes = 0L
            }
            val serverLen = conn.contentLengthLong
            val totalExpected = if (serverLen > 0L) existingBytes + serverLen else -1L
            if (totalExpected > 0L && freeSpaceMbOverride == null) {
                val expectedMb = totalExpected / (1024L * 1024L)
                val currentFree = availableDiskMb(modelsDir)
                if (currentFree > 0L && expectedMb + 32L > currentFree) {
                    throw IllegalStateException("Espace disque insuffisant pour la taille réelle du serveur (${expectedMb} Mo vs ${currentFree} Mo libres)")
                }
            }

            conn.inputStream.use { input ->
                java.io.FileOutputStream(tmpFile, resumed).buffered(32 * 1024).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = existingBytes
                    while (true) {
                        if (cancelFlag.get()) {
                            throw InterruptedException("CANCELLED")
                        }
                        if (pauseFlag.get()) {
                            out.flush()
                            manifestFile.writeText(
                                org.json.JSONObject()
                                    .put("modelId", spec.id)
                                    .put("url", spec.downloadUrl)
                                    .put("bytesDownloaded", downloaded)
                                    .put("totalBytes", totalExpected)
                                    .toString()
                            )
                            val prog = if (totalExpected > 0L) (downloaded.toFloat() / totalExpected.toFloat()).coerceIn(0f, 0.99f) else 0f
                            updateState(spec.id) {
                                it.copy(
                                    state = ModelInstallState.PAUSED,
                                    progress = prog,
                                    fileSizeBytes = downloaded,
                                    message = "En pause à ${downloaded / 1024} Ko (reprise possible)"
                                )
                            }
                            return@withContext DownloadOutcome(false, error = "Paused")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        out.write(buf, 0, n)
                        val prog = if (totalExpected > 0L) (downloaded.toFloat() / totalExpected.toFloat()).coerceIn(0f, 0.99f) else 0f
                        updateState(spec.id) {
                            it.copy(
                                state = ModelInstallState.DOWNLOADING,
                                progress = prog,
                                fileSizeBytes = downloaded,
                                message = "Téléchargement ${downloaded / 1024} Ko…"
                            )
                        }
                    }
                    out.flush()
                }
            }

            updateState(spec.id) { it.copy(state = ModelInstallState.DOWNLOADED, progress = 0.99f, message = "Vérification SHA-256…") }
            val validation = ModelCatalog.validateModelFileForInstall(tmpFile, spec.category, spec.expectedSha256)
            if (!validation.valid) {
                throw IllegalStateException(validation.error ?: "Échec de vérification du modèle")
            }

            PathSecurity.atomicCommit(tmpFile, targetFile, modelsDir.parentFile ?: modelsDir)
            if (manifestFile.exists()) manifestFile.delete()
            val shaLabel = if (spec.expectedSha256.isNotBlank()) {
                "SHA-256 officiel vérifié"
            } else {
                "SHA-256 local calculé (non épinglé)"
            }
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.INSTALLED,
                    progress = 1f,
                    installedPath = targetFile.absolutePath,
                    verifiedSha256 = validation.actualSha256,
                    fileSizeBytes = validation.actualSizeBytes,
                    message = "Installé · $shaLabel (${validation.actualSizeBytes / 1024} Ko)"
                )
            }
            DownloadOutcome(true, file = targetFile, sha256 = validation.actualSha256)
        } catch (e: InterruptedException) {
            if (tmpFile.exists()) tmpFile.delete()
            if (manifestFile.exists()) manifestFile.delete()
            updateState(spec.id) { it.copy(state = ModelInstallState.AVAILABLE, progress = 0f, message = "Annulé") }
            DownloadOutcome(false, error = "Cancelled")
        } catch (e: Exception) {
            val msg = e.message ?: "Échec du téléchargement"
            val fatalError = msg.contains("SHA-256 mismatch", ignoreCase = true) ||
                msg.contains("HTTP 404", ignoreCase = true) ||
                msg.contains("HTTP 410", ignoreCase = true) ||
                msg.contains("HTTP 416", ignoreCase = true) ||
                msg.contains("empty", ignoreCase = true)
            val partialBytes = if (tmpFile.exists()) tmpFile.length() else 0L
            if (!fatalError && partialBytes > 0L) {
                runCatching {
                    manifestFile.writeText(
                        org.json.JSONObject()
                            .put("modelId", spec.id)
                            .put("url", spec.downloadUrl)
                            .put("bytesDownloaded", partialBytes)
                            .toString()
                    )
                }
                updateState(spec.id) {
                    it.copy(
                        state = ModelInstallState.PAUSED,
                        fileSizeBytes = partialBytes,
                        message = "$msg · ${partialBytes / 1024} Ko conservés (reprise possible)"
                    )
                }
            } else {
                if (tmpFile.exists()) tmpFile.delete()
                if (manifestFile.exists()) manifestFile.delete()
                updateState(spec.id) { it.copy(state = ModelInstallState.FAILED, progress = 0f, message = msg) }
            }
            DownloadOutcome(false, error = msg)
        } finally {
            conn?.disconnect()
        }
    }

    fun deleteModel(spec: LocalModelSpec, modelsDir: File): Boolean {
        val file = resolveModelFile(modelsDir, spec)
        val ok = !file.exists() || file.delete()
        if (ok) {
            unloadCurrent(spec.id)
            updateState(spec.id) {
                it.copy(
                    state = if (spec.downloadUrl.isBlank() && spec.bundledAssetName.isBlank()) ModelInstallState.UNAVAILABLE else ModelInstallState.AVAILABLE,
                    progress = 0f,
                    installedPath = null,
                    verifiedSha256 = null,
                    fileSizeBytes = 0L,
                    message = "Supprimé"
                )
            }
        }
        return ok
    }
}
