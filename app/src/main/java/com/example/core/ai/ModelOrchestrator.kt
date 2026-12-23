package com.example.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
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
 * Coordinates local AI model lifecycle on memory-constrained devices (Galaxy A05s — 4 GB RAM):
 * - Single-engine lock (Mutex) so two heavy engines never execute concurrently.
 * - Real Android ActivityManager.MemoryInfo check with safety headroom.
 * - On-demand verified HTTP download (strict < 900 MiB LLM cap, StatFs disk check,
 *   cancel support, atomic finalize, SHA-256 verification before install).
 * - Explicit unload/release and delete support.
 */
object ModelOrchestrator {

    private const val SAFETY_HEADROOM_MB = 350L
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
     * Strict disk-space check: unknown or zero free space (<= 0 MB) is NEVER treated as sufficient.
     */
    fun checkDiskSpaceForInstall(spec: LocalModelSpec, freeMb: Long): Pair<Boolean, String?> {
        val neededDiskMb = maxOf(spec.sizeMb.toLong() * 2L, spec.tempStorageMb.toLong(), 16L)
        if (freeMb <= 0L) {
            return false to "Available storage could not be verified (${freeMb} MB). Installation refused safely."
        }
        if (freeMb < neededDiskMb) {
            return false to "Insufficient storage (${freeMb} MB free, need ~${neededDiskMb} MB incl. temp buffer)."
        }
        return true to null
    }

    fun canLoadModel(spec: LocalModelSpec, availableRamMb: Long, lowMemory: Boolean = false): Pair<Boolean, String?> {
        if (!ModelCatalog.isSpecSelectable(spec)) {
            return false to "Model is deferred or excluded by strict < ${ModelCatalog.MAX_LLM_MIB} MiB policy"
        }
        if (lowMemory) {
            return false to "System reports low memory; close other apps before running ${spec.name}"
        }
        if (availableRamMb > 0L) {
            val required = spec.ramInferenceEstimateMb.toLong() + SAFETY_HEADROOM_MB
            if (availableRamMb < required) {
                return false to "Insufficient free RAM (${availableRamMb} MB free, ~${required} MB recommended incl. safety margin)"
            }
        }
        return true to null
    }

    /**
     * Refreshes local install status from [modelsDir] without triggering any network access.
     */
    fun refreshInstalledStates(modelsDir: File) {
        ModelCatalog.entries.forEach { spec ->
            if (!ModelCatalog.isSpecSelectable(spec)) {
                updateState(spec.id) {
                    it.copy(
                        state = ModelInstallState.UNAVAILABLE,
                        progress = 0f,
                        message = spec.runtimeStatus
                    )
                }
                return@forEach
            }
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
                            message = "Ready (${valid.actualSizeBytes / 1024} KB verified)"
                        )
                    }
                } else {
                    updateState(spec.id) {
                        it.copy(
                            state = ModelInstallState.FAILED,
                            progress = 0f,
                            installedPath = file.absolutePath,
                            fileSizeBytes = file.length(),
                            message = valid.error ?: "Integrity check failed"
                        )
                    }
                }
            } else {
                updateState(spec.id) {
                    val state = if (spec.downloadUrl.isBlank()) ModelInstallState.UNAVAILABLE else ModelInstallState.AVAILABLE
                    it.copy(
                        state = state,
                        progress = 0f,
                        installedPath = null,
                        verifiedSha256 = null,
                        fileSizeBytes = 0L,
                        message = if (spec.downloadUrl.isBlank()) "Deferred — runtime not integrated" else "Not downloaded"
                    )
                }
            }
        }
    }

    /**
     * Extracts all offline-bundled model assets (such as `basicpitch.tflite`) into [modelsDir]
     * if missing or failing SHA-256 verification, using atomic write-then-move.
     * Never hits network and never alters LLMs (which remain deferred).
     */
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
                    message = "Ready (${check.actualSizeBytes / 1024} KB verified)"
                )
            }
            targetFile
        } catch (e: Exception) {
            if (tmpFile.exists()) tmpFile.delete()
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.FAILED,
                    progress = 0f,
                    message = "Failed to extract asset '${spec.bundledAssetName}': ${e.message}"
                )
            }
            null
        }
    }

    fun resolveModelFile(modelsDir: File, spec: LocalModelSpec): File {
        val safeName = PathSecurity.sanitizeFileName(spec.fileName.ifBlank { "${spec.id}.bin" })
        return PathSecurity.resolveSafeChild(modelsDir, safeName)
    }

    /**
     * Acquires the single-engine mutex so only one AI engine executes at a time on 4 GB RAM.
     */
    suspend fun <T> withSingleEngine(modelId: String, block: suspend () -> T): T {
        return engineMutex.withLock {
            _activeEngineId.value = modelId
            updateState(modelId) { it.copy(state = ModelInstallState.RUNNING, message = "Running inference…") }
            try {
                block()
            } finally {
                unloadCurrent(modelId)
            }
        }
    }

    /**
     * Actually invokes any registered resource releaser callback before resetting state.
     */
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
            it.copy(state = restored, message = if (releaser != null) "Unloaded (resources released)" else "Unloaded")
        }
    }

    private const val PREFS_ORCH = "uao_v7_model_orchestrator"
    private const val KEY_MAX_MEMORY_MB = "max_memory_limit_mb"

    fun getMaxMemoryLimitMb(context: Context): Int =
        context.getSharedPreferences(PREFS_ORCH, Context.MODE_PRIVATE)
            .getInt(KEY_MAX_MEMORY_MB, 1200)
            .coerceIn(256, 3584)

    fun setMaxMemoryLimitMb(context: Context, limitMb: Int) {
        context.getSharedPreferences(PREFS_ORCH, Context.MODE_PRIVATE)
            .edit().putInt(KEY_MAX_MEMORY_MB, limitMb.coerceIn(256, 3584)).apply()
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
            return DownloadOutcome(false, error = "Imported model file does not exist")
        }
        val validation = ModelCatalog.validateModelFileForInstall(sourceFile, spec.category, spec.expectedSha256)
        if (!validation.valid) {
            updateState(spec.id) { it.copy(state = ModelInstallState.FAILED, message = validation.error) }
            return DownloadOutcome(false, error = validation.error ?: "Model validation failed")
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
                    message = "Imported & SHA-256 verified (${validation.actualSizeBytes / 1024} KB)"
                )
            }
            DownloadOutcome(true, file = target, sha256 = validation.actualSha256)
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            DownloadOutcome(false, error = e.message ?: "Import failed")
        }
    }

    fun testModelRuntime(spec: LocalModelSpec, modelsDir: File): Pair<Boolean, String> {
        val file = resolveModelFile(modelsDir, spec)
        if (!file.exists() || file.length() <= 0L) {
            return false to "Model file not installed."
        }
        val check = ModelCatalog.validateModelFileForInstall(file, spec.category, spec.expectedSha256)
        if (!check.valid) return false to (check.error ?: "Integrity check failed")
        return if (spec.id == "basic_pitch_litert") {
            true to "Basic Pitch LiteRT artifact verified (${check.actualSizeBytes / 1024} KB, SHA-256 OK, ready for LiteRT inference)."
        } else {
            true to "Model file verified on disk (${check.actualSizeBytes / 1024} KB, SHA-256 OK)."
        }
    }

    /**
     * Downloads a model on demand into [modelsDir], enforcing:
     * - selectable & LLM < 900 MiB policy
     * - strict free disk check (0 / unknown refused)
     * - true HTTP Range pause/resume persisted via `.part` + manifest JSON
     * - cooperative pause vs cancel
     * - SHA-256 verification before atomic move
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
            val msg = "Model excluded/deferred by policy"
            updateState(spec.id) { it.copy(state = ModelInstallState.INCOMPATIBLE, message = msg) }
            return@withContext DownloadOutcome(false, error = msg)
        }
        val schemeOk = spec.downloadUrl.startsWith("https://") ||
            (allowHttpForLocalTests && (
                spec.downloadUrl.startsWith("http://127.0.0.1") ||
                    spec.downloadUrl.startsWith("http://localhost")
                ))
        if (spec.downloadUrl.isBlank() || !schemeOk) {
            val msg = "No verified HTTPS download URL configured for ${spec.name}"
            updateState(spec.id) { it.copy(state = ModelInstallState.UNAVAILABLE, message = msg) }
            return@withContext DownloadOutcome(false, error = msg)
        }

        val freeMb = freeSpaceMbOverride ?: availableDiskMb(modelsDir)
        val (diskOk, diskMsg) = checkDiskSpaceForInstall(spec, freeMb)
        if (!diskOk) {
            val msg = diskMsg ?: "Insufficient storage"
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
                    message = if (existingBytes > 0L) "Resuming from ${existingBytes / 1024} KB…" else "Connecting…"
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
                throw IllegalStateException("HTTP $code downloading ${spec.name}")
            }
            if (!resumed && existingBytes > 0L) {
                // Server ignored Range header (returned 200 full body) -> restart cleanly
                existingBytes = 0L
            }
            val serverLen = conn.contentLengthLong
            val totalExpected = if (serverLen > 0L) existingBytes + serverLen else -1L
            if (spec.category == ModelCategory.LLM && totalExpected >= ModelCatalog.MAX_LLM_BYTES) {
                throw IllegalStateException("Server file exceeds strict ${ModelCatalog.MAX_LLM_MIB} MiB LLM cap")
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
                                    message = "Paused at ${downloaded / 1024} KB (resumable)"
                                )
                            }
                            return@withContext DownloadOutcome(false, error = "Paused")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (spec.category == ModelCategory.LLM && downloaded >= ModelCatalog.MAX_LLM_BYTES) {
                            throw IllegalStateException("Stream exceeded strict ${ModelCatalog.MAX_LLM_MIB} MiB LLM cap")
                        }
                        out.write(buf, 0, n)
                        val prog = if (totalExpected > 0L) (downloaded.toFloat() / totalExpected.toFloat()).coerceIn(0f, 0.99f) else 0f
                        updateState(spec.id) {
                            it.copy(
                                state = ModelInstallState.DOWNLOADING,
                                progress = prog,
                                fileSizeBytes = downloaded,
                                message = "Downloading ${downloaded / 1024} KB…"
                            )
                        }
                    }
                    out.flush()
                }
            }

            updateState(spec.id) { it.copy(state = ModelInstallState.DOWNLOADED, progress = 0.99f, message = "Verifying SHA-256…") }
            val validation = ModelCatalog.validateModelFileForInstall(tmpFile, spec.category, spec.expectedSha256)
            if (!validation.valid) {
                throw IllegalStateException(validation.error ?: "Model verification failed")
            }

            PathSecurity.atomicCommit(tmpFile, targetFile, modelsDir.parentFile ?: modelsDir)
            if (manifestFile.exists()) manifestFile.delete()
            updateState(spec.id) {
                it.copy(
                    state = ModelInstallState.INSTALLED,
                    progress = 1f,
                    installedPath = targetFile.absolutePath,
                    verifiedSha256 = validation.actualSha256,
                    fileSizeBytes = validation.actualSizeBytes,
                    message = "Installed & SHA-256 verified"
                )
            }
            DownloadOutcome(true, file = targetFile, sha256 = validation.actualSha256)
        } catch (e: InterruptedException) {
            if (tmpFile.exists()) tmpFile.delete()
            if (manifestFile.exists()) manifestFile.delete()
            updateState(spec.id) { it.copy(state = ModelInstallState.AVAILABLE, progress = 0f, message = "Cancelled") }
            DownloadOutcome(false, error = "Cancelled")
        } catch (e: Exception) {
            val msg = e.message ?: "Download failed"
            if (tmpFile.exists()) tmpFile.delete()
            if (manifestFile.exists()) manifestFile.delete()
            updateState(spec.id) { it.copy(state = ModelInstallState.FAILED, progress = 0f, message = msg) }
            DownloadOutcome(false, error = msg)
        } finally {
            conn?.disconnect()
        }
    }

    /** Deletes an installed model cleanly and resets its state. */
    fun deleteModel(spec: LocalModelSpec, modelsDir: File): Boolean {
        val file = resolveModelFile(modelsDir, spec)
        val ok = !file.exists() || file.delete()
        if (ok) {
            unloadCurrent(spec.id)
            updateState(spec.id) {
                it.copy(
                    state = if (spec.downloadUrl.isBlank()) ModelInstallState.UNAVAILABLE else ModelInstallState.AVAILABLE,
                    progress = 0f,
                    installedPath = null,
                    verifiedSha256 = null,
                    fileSizeBytes = 0L,
                    message = "Deleted"
                )
            }
        }
        return ok
    }
}
