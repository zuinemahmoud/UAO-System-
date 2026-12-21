package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.audio.MediaDecoder
import com.example.core.dsp.AudioComparator
import com.example.core.models.*
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.security.PathSecurity
import com.example.data.UaoRepository
import com.example.data.db.OperationReportEntity
import com.example.data.db.PresetEntity
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.UaoPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class ActiveJobState(
    val running: Boolean = false,
    val moduleTitle: String = "",
    val stage: String = "",
    val progress: Float = 0f
)

data class UaoUiState(
    val selectedTrackId: Long? = null,
    val compareTrackAId: Long? = null,
    val compareTrackBId: Long? = null,
    val selectedMultiIds: Set<Long> = emptySet(),
    val searchQuery: String = "",
    val formatFilter: String = "ALL",
    val sortMode: LibrarySort = LibrarySort.DATE_DESC,
    val latestAnalysis: AnalysisResult? = null,
    val latestOutcome: ProcessOutcome? = null,
    val compareResult: CompareResult? = null,
    val latestFingerprint: FingerprintResult? = null,
    val latestFingerprintFile: String? = null,
    val latestWatermark: WatermarkResult? = null,
    val metadataDraft: MetadataDraft = MetadataDraft(),
    val cleanParams: CleanParams = CleanParams(),
    val masterParams: MasterParams = MasterParams(),
    val enhanceParams: EnhanceParams = EnhanceParams(),
    val exportParams: ExportParams = ExportParams(),
    val batchQueue: List<BatchQueueItem> = emptyList(),
    val batchModule: ModuleType = ModuleType.MASTER,
    val activeJob: ActiveJobState = ActiveJobState(),
    val pendingPlan: ProcessingPlan? = null,
    val storageUsage: Map<String, Long> = emptyMap(),
    val engineAvailability: EngineAvailability = EngineAvailability(),
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

class UaoViewModel(
    val repository: UaoRepository,
    private val settingsStore: SettingsStore,
    private val audioPlayer: AbAudioPlayer
) : ViewModel() {

    private val _uiState = MutableStateFlow(UaoUiState())
    val uiState: StateFlow<UaoUiState> = _uiState.asStateFlow()

    val tracks: StateFlow<List<AudioTrackItem>> = repository.tracksFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reports: StateFlow<List<OperationReportEntity>> = repository.reportsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val presets: StateFlow<List<PresetEntity>> = repository.presetsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<UaoPreferences> = settingsStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UaoPreferences())

    val playbackState: StateFlow<PlaybackState> = audioPlayer.state

    private var currentJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)
    private var pendingAction: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            repository.seedDefaultPresetsIfEmpty()
            refreshStorageUsage()
        }
        // Poll playback position gently while playing
        viewModelScope.launch {
            while (isActive) {
                if (audioPlayer.state.value.isPlaying) {
                    audioPlayer.refreshPosition()
                }
                delay(200)
            }
        }
    }

    fun selectedTrack(): AudioTrackItem? {
        val id = _uiState.value.selectedTrackId
        val list = tracks.value
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun selectTrack(track: AudioTrackItem) {
        _uiState.update {
            it.copy(
                selectedTrackId = track.id,
                compareTrackAId = it.compareTrackAId ?: track.id,
                latestAnalysis = if (it.latestAnalysis?.filePath == track.filePath) it.latestAnalysis else null,
                latestOutcome = null
            )
        }
        loadMetadataDraftFor(track)
    }

    private fun loadMetadataDraftFor(track: AudioTrackItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val info = MediaDecoder.probe(File(track.filePath))
            val wavMeta = try {
                val f = File(track.filePath)
                if (com.example.core.audio.WavCodec.isWavFile(f)) com.example.core.audio.WavCodec.readHeader(f).metadata else emptyMap()
            } catch (_: Exception) {
                emptyMap()
            }
            _uiState.update {
                it.copy(
                    metadataDraft = MetadataDraft(
                        title = wavMeta["title"] ?: info.title.ifBlank { PathSecurity.sanitizeBaseName(track.displayName) },
                        artist = wavMeta["artist"] ?: info.artist,
                        album = wavMeta["album"] ?: info.album,
                        genre = wavMeta["genre"] ?: info.genre,
                        year = wavMeta["year"] ?: info.year,
                        trackNumber = wavMeta["trackNumber"] ?: "",
                        comment = wavMeta["comment"] ?: ""
                    )
                )
            }
        }
    }

    fun updateSearch(q: String) = _uiState.update { it.copy(searchQuery = q) }
    fun updateFormatFilter(fmt: String) = _uiState.update { it.copy(formatFilter = fmt) }
    fun updateSort(sort: LibrarySort) = _uiState.update { it.copy(sortMode = sort) }

    fun toggleMultiSelect(id: Long) = _uiState.update {
        val next = it.selectedMultiIds.toMutableSet()
        if (!next.add(id)) next.remove(id)
        it.copy(selectedMultiIds = next)
    }

    fun clearMultiSelect() = _uiState.update { it.copy(selectedMultiIds = emptySet()) }

    fun updateCleanParams(params: CleanParams) = _uiState.update { it.copy(cleanParams = params) }
    fun updateMasterParams(params: MasterParams) = _uiState.update { it.copy(masterParams = params) }
    fun updateEnhanceParams(params: EnhanceParams) = _uiState.update { it.copy(enhanceParams = params) }
    fun updateExportParams(params: ExportParams) = _uiState.update { it.copy(exportParams = params) }
    fun updateMetadataDraft(draft: MetadataDraft) = _uiState.update { it.copy(metadataDraft = draft) }
    fun setBatchModule(module: ModuleType) = _uiState.update { it.copy(batchModule = module) }
    fun setCompareA(id: Long) = _uiState.update { it.copy(compareTrackAId = id) }
    fun setCompareB(id: Long) = _uiState.update { it.copy(compareTrackBId = id) }

    fun consumeMessage() = _uiState.update { it.copy(snackbarMessage = null, errorMessage = null) }

    fun requestConfirmationPlan(plan: ProcessingPlan, onConfirm: () -> Unit) {
        pendingAction = onConfirm
        _uiState.update { it.copy(pendingPlan = plan) }
    }

    fun dismissPendingPlan() {
        pendingAction = null
        _uiState.update { it.copy(pendingPlan = null) }
    }

    fun confirmPendingPlan() {
        val action = pendingAction
        pendingAction = null
        _uiState.update { it.copy(pendingPlan = null) }
        action?.invoke()
    }

    fun cancelActiveJob() {
        cancelFlag.set(true)
        currentJob?.cancel()
        _uiState.update {
            it.copy(
                activeJob = ActiveJobState(),
                snackbarMessage = "Operation canceled — original file untouched."
            )
        }
    }

    private fun runManagedJob(title: String, block: suspend () -> Unit) {
        if (_uiState.value.activeJob.running) {
            _uiState.update { it.copy(errorMessage = "Another audio job is currently running.") }
            return
        }
        cancelFlag.set(false)
        _uiState.update {
            it.copy(
                activeJob = ActiveJobState(running = true, moduleTitle = title, stage = "Initializing…", progress = 0.02f),
                errorMessage = null
            )
        }
        currentJob = viewModelScope.launch {
            try {
                block()
            } catch (_: CancellationException) {
                _uiState.update { it.copy(snackbarMessage = "$title canceled cleanly.") }
            } catch (_: InterruptedException) {
                _uiState.update { it.copy(snackbarMessage = "$title canceled cleanly.") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "${title} failed: ${e.message ?: "Unknown error"}") }
            } finally {
                _uiState.update { it.copy(activeJob = ActiveJobState()) }
                refreshStorageUsage()
            }
        }
    }

    private fun setProgress(p: Float, stage: String) {
        _uiState.update { it.copy(activeJob = it.activeJob.copy(progress = p.coerceIn(0f, 1f), stage = stage)) }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        runManagedJob("Import Audio") {
            var last: AudioTrackItem? = null
            uris.forEachIndexed { idx, uri ->
                setProgress((idx + 0.3f) / uris.size, "Importing ${idx + 1}/${uris.size}…")
                last = repository.importAudioFromUri(uri)
            }
            last?.let { selectTrack(it) }
            _uiState.update { it.copy(snackbarMessage = "Imported ${uris.size} file(s) to UAO-DATA/MUSIC/") }
        }
    }

    fun generateSyntheticSignal(type: SyntheticSignalType) {
        runManagedJob("Generate Test Signal") {
            setProgress(0.35f, "Synthesizing ${type.label}…")
            val item = repository.generateSyntheticSignal(type)
            selectTrack(item)
            _uiState.update { it.copy(snackbarMessage = "Created ${item.displayName}") }
        }
    }

    fun analyzeSelected(trackOverride: AudioTrackItem? = null) {
        val track = trackOverride ?: selectedTrack() ?: run {
            _uiState.update { it.copy(errorMessage = "Select or import an audio file first.") }
            return
        }
        runManagedJob("01 · Analyze") {
            setProgress(0.05f, "Scanning ${track.displayName}…")
            val result = repository.analyzeTrack(
                track = track,
                silenceThresholdDb = _uiState.value.cleanParams.silenceDetectThresholdDb.toDouble(),
                silenceMinMs = _uiState.value.cleanParams.silenceMinDurationMs,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p -> setProgress(p, "Analyzing PCM & BS.1770 loudness…") }
            )
            _uiState.update {
                it.copy(
                    selectedTrackId = track.id,
                    latestAnalysis = result,
                    snackbarMessage = "Analysis saved — LUFS ${"%.1f".format(result.lufsIntegrated)}, Peak ${"%.1f".format(result.samplePeakDbfs)} dBFS"
                )
            }
        }
    }

    fun planCleaning(track: AudioTrackItem): ProcessingPlan {
        val p = _uiState.value.cleanParams
        val steps = buildList {
            if (p.removeDcOffset) add("Measure & subtract DC offset")
            if (p.highPassEnabled) add("Apply high-pass filter at ${p.highPassHz.toInt()} Hz")
            if (p.clickRepairEnabled) add("Detect & interpolate impulse clicks (sensitivity ${(p.clickSensitivity * 100).toInt()}%)")
            if (p.noiseGateEnabled) add("Apply soft noise gate (${p.noiseGateThresholdDb.toInt()} dB)")
            if (p.trimEdges) add("Trim leading/trailing silence (< ${p.silenceDetectThresholdDb.toInt()} dB)")
            add("Atomic write + full post-render DSP re-analysis")
        }
        return ProcessingPlan(
            module = ModuleType.CLEANING,
            title = "Confirm Cleaning Plan",
            inputName = track.displayName,
            inputSha256 = track.sha256,
            outputDirectory = "UAO-DATA/OUTPUT/",
            outputFileName = "${PathSecurity.sanitizeBaseName(track.displayName)}_cleaned.wav",
            steps = steps
        )
    }

    fun runCleaning(track: AudioTrackItem) {
        val params = _uiState.value.cleanParams
        runManagedJob("02 · Cleaning") {
            val outcome = repository.runCleaning(
                track = track,
                params = params,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, s -> setProgress(p, s) }
            )
            _uiState.update {
                it.copy(
                    latestOutcome = outcome,
                    latestAnalysis = outcome.afterAnalysis,
                    snackbarMessage = outcome.summary
                )
            }
        }
    }

    fun planMastering(track: AudioTrackItem): ProcessingPlan {
        val p = _uiState.value.masterParams
        return ProcessingPlan(
            module = ModuleType.MASTER,
            title = "Confirm UAO-V9 Mastering Plan",
            inputName = track.displayName,
            inputSha256 = track.sha256,
            outputDirectory = "UAO-DATA/OUTPUT/",
            outputFileName = "${PathSecurity.sanitizeBaseName(track.displayName)}_master_uaov9.wav",
            steps = listOf(
                "DC offset removal & ${p.highPassHz.toInt()} Hz Butterworth HPF",
                "4-band EQ (Low ${fmtSigned(p.lowShelfDb)} dB, Low-Mid ${fmtSigned(p.lowMidDipDb)} dB, Presence ${fmtSigned(p.presenceDb)} dB, Air ${fmtSigned(p.airShelfDb)} dB)",
                "Soft-knee stereo-linked compressor (${p.compThresholdDb.toInt()} dB, ${"%.1f".format(p.compRatio)}:1)",
                "Mid/Side stereo width ${(p.stereoWidth * 100).toInt()}%",
                "Two-pass BS.1770-4 gain staging → ${"%.1f".format(p.targetLufs)} LUFS",
                "4× oversampled true-peak limiter ceiling ${"%.1f".format(p.ceilingDbtp)} dBTP (${p.outputBitDepth}-bit WAV)",
                "Atomic commit + real post-render measurement verification"
            ),
            warnings = listOf(
                "Clean-room UAO-V9 Android DSP chain (private MFTH V9 scripts were not accessible in this environment)."
            )
        )
    }

    fun runMastering(track: AudioTrackItem) {
        val params = _uiState.value.masterParams
        runManagedJob("03 · Master V9") {
            val outcome = repository.runMastering(
                track = track,
                params = params,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, s -> setProgress(p, s) }
            )
            _uiState.update {
                it.copy(
                    latestOutcome = outcome,
                    latestAnalysis = outcome.afterAnalysis,
                    compareTrackAId = track.id,
                    snackbarMessage = outcome.summary
                )
            }
        }
    }

    fun planEnhance(track: AudioTrackItem): ProcessingPlan {
        val p = _uiState.value.enhanceParams
        return ProcessingPlan(
            module = ModuleType.ENHANCE,
            title = "Confirm Enhance Plan",
            inputName = track.displayName,
            inputSha256 = track.sha256,
            outputDirectory = "UAO-DATA/OUTPUT/",
            outputFileName = "${PathSecurity.sanitizeBaseName(track.displayName)}_enhanced.wav",
            steps = listOf(
                "Warmth bell 210 Hz (${fmtSigned(p.warmthDb)} dB)",
                "Presence bell 3.4 kHz (${fmtSigned(p.presenceDb)} dB)",
                "Clarity shelf 8.5 kHz (${fmtSigned(p.clarityDb)} dB)",
                "Gentle RMS leveling toward ${"%.1f".format(p.targetRmsDbfs)} dBFS (±6 dB clamp)",
                "Stereo width ${(p.stereoWidth * 100).toInt()}% & soft ceiling ${"%.1f".format(p.limiterCeilingDb)} dB"
            )
        )
    }

    fun runEnhance(track: AudioTrackItem) {
        val params = _uiState.value.enhanceParams
        runManagedJob("04 · Enhance") {
            val outcome = repository.runEnhance(
                track = track,
                params = params,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, s -> setProgress(p, s) }
            )
            _uiState.update {
                it.copy(
                    latestOutcome = outcome,
                    latestAnalysis = outcome.afterAnalysis,
                    snackbarMessage = outcome.summary
                )
            }
        }
    }

    fun runCompare() {
        val list = tracks.value
        val trackA = list.firstOrNull { it.id == _uiState.value.compareTrackAId } ?: list.firstOrNull()
        val trackB = list.firstOrNull { it.id == _uiState.value.compareTrackBId } ?: list.getOrNull(1)
        if (trackA == null || trackB == null) {
            _uiState.update { it.copy(errorMessage = "Select two audio files (A and B) to compare.") }
            return
        }
        runManagedJob("05 · Compare A/B") {
            setProgress(0.15f, "Analyzing File A…")
            val resA = repository.analyzeTrack(trackA, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
            setProgress(0.58f, "Analyzing File B…")
            val resB = repository.analyzeTrack(trackB, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
            val cmp = AudioComparator.compare(resA, resB)
            repository.persistReport(
                ModuleType.COMPARE, trackA.displayName, trackA.filePath, trackB.displayName, trackB.filePath,
                "SUCCESS", "A/B ΔLUFS ${fmtSigned(cmp.lufsDelta)} · ΔTruePeak ${fmtSigned(cmp.truePeakDelta)} dBTP · ΔRMS ${fmtSigned(cmp.rmsDelta)} dB",
                JSONObject().apply { put("trackA", trackA.displayName); put("trackB", trackB.displayName) },
                resA, resB
            )
            _uiState.update { it.copy(compareResult = cmp, snackbarMessage = "Comparison ready (non-destructive).") }
        }
    }

    fun saveMetadataCopy(track: AudioTrackItem) {
        val draft = _uiState.value.metadataDraft
        runManagedJob("06 · Metadata") {
            setProgress(0.4f, "Writing non-destructive tagged copy…")
            val (_, msg) = repository.writeMetadataCopy(track, draft)
            _uiState.update { it.copy(snackbarMessage = msg) }
        }
    }

    fun runFingerprint(track: AudioTrackItem) {
        runManagedJob("07 · Fingerprint") {
            setProgress(0.35f, "Computing local FFT constellation signature…")
            val (fp, jsonFile) = repository.generateFingerprint(track, isCancelled = { cancelFlag.get() })
            _uiState.update {
                it.copy(
                    latestFingerprint = fp,
                    latestFingerprintFile = jsonFile.absolutePath,
                    snackbarMessage = "Local fingerprint saved (${fp.compactCode}). Zero data uploaded."
                )
            }
        }
    }

    fun runWatermarkEmbed(track: AudioTrackItem, payload: String, strengthDb: Double) {
        runManagedJob("08 · Watermark Embed") {
            val res = repository.embedWatermark(track, payload, strengthDb, { cancelFlag.get() }) { p ->
                setProgress(p, "Embedding spread-spectrum watermark…")
            }
            _uiState.update { it.copy(latestWatermark = res, snackbarMessage = "Embedded watermark into ${res.fileName}") }
        }
    }

    fun runWatermarkDetect(track: AudioTrackItem, payload: String) {
        runManagedJob("08 · Watermark Detect") {
            setProgress(0.4f, "Correlating watermark signature…")
            val res = repository.detectWatermark(track, payload, { cancelFlag.get() })
            _uiState.update {
                it.copy(
                    latestWatermark = res,
                    snackbarMessage = if (res.detected) "Watermark MATCHED!" else "No match detected."
                )
            }
        }
    }

    fun runExport(track: AudioTrackItem) {
        val params = _uiState.value.exportParams
        if (!params.format.supportedNatively) {
            _uiState.update { it.copy(errorMessage = "${params.format.label} is not bundled yet (${params.format.note}).") }
            return
        }
        runManagedJob("09 · Export") {
            val (item, verifyMsg) = repository.exportAudio(track, params, { cancelFlag.get() }) { p ->
                setProgress(p, "Converting & verifying ${params.format.label}…")
            }
            _uiState.update { it.copy(snackbarMessage = "${item.displayName}: $verifyMsg") }
        }
    }

    fun buildBatchQueueFromSelection() {
        val ids = _uiState.value.selectedMultiIds
        val list = if (ids.isNotEmpty()) tracks.value.filter { it.id in ids } else tracks.value
        _uiState.update {
            it.copy(
                batchQueue = list.map { t -> BatchQueueItem(trackId = t.id, displayName = t.displayName) },
                snackbarMessage = "Queued ${list.size} track(s) for ${_uiState.value.batchModule.title}"
            )
        }
    }

    fun runBatchQueue() {
        val queue = _uiState.value.batchQueue
        if (queue.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Queue is empty. Add tracks first.") }
            return
        }
        val module = _uiState.value.batchModule
        runManagedJob("10 · Batch (${module.title})") {
            var ok = 0
            var failed = 0
            val mutable = queue.toMutableList()
            for (i in mutable.indices) {
                if (cancelFlag.get()) {
                    mutable[i] = mutable[i].copy(status = BatchItemStatus.CANCELED, message = "Canceled")
                    _uiState.update { it.copy(batchQueue = mutable.toList()) }
                    continue
                }
                val item = mutable[i]
                val track = tracks.value.firstOrNull { it.id == item.trackId }
                if (track == null) {
                    failed++
                    mutable[i] = item.copy(status = BatchItemStatus.FAILED, message = "File missing")
                    _uiState.update { it.copy(batchQueue = mutable.toList()) }
                    continue
                }
                mutable[i] = item.copy(status = BatchItemStatus.RUNNING, progress = 0.1f, message = "Processing…")
                _uiState.update { it.copy(batchQueue = mutable.toList()) }
                setProgress(i.toFloat() / mutable.size, "Track ${i + 1}/${mutable.size}: ${track.displayName}")
                try {
                    val outMsg: String
                    var outPath: String? = null
                    when (module) {
                        ModuleType.ANALYZE -> {
                            val r = repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() })
                            outMsg = "LUFS ${"%.1f".format(r.lufsIntegrated)} · Peak ${"%.1f".format(r.samplePeakDbfs)} dB"
                        }
                        ModuleType.CLEANING -> {
                            val r = repository.runCleaning(track, _uiState.value.cleanParams, preferences.value.lowRamMode, { cancelFlag.get() }) { _, _ -> }
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.MASTER -> {
                            val r = repository.runMastering(track, _uiState.value.masterParams, preferences.value.lowRamMode, { cancelFlag.get() }) { _, _ -> }
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.ENHANCE -> {
                            val r = repository.runEnhance(track, _uiState.value.enhanceParams, preferences.value.lowRamMode, { cancelFlag.get() }) { _, _ -> }
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.EXPORT -> {
                            val (exp, msg) = repository.exportAudio(track, _uiState.value.exportParams, { cancelFlag.get() }) { _ -> }
                            outMsg = msg; outPath = exp.filePath
                        }
                        else -> {
                            val r = repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() })
                            outMsg = "Analyzed · LUFS ${"%.1f".format(r.lufsIntegrated)}"
                        }
                    }
                    ok++
                    mutable[i] = item.copy(status = BatchItemStatus.COMPLETED, progress = 1f, outputPath = outPath, message = outMsg)
                } catch (e: Exception) {
                    failed++
                    mutable[i] = item.copy(status = BatchItemStatus.FAILED, progress = 0f, message = e.message ?: "Error")
                }
                _uiState.update { it.copy(batchQueue = mutable.toList()) }
            }
            repository.persistReport(
                ModuleType.BATCH, "${mutable.size} track(s)", "", "", "",
                if (failed == 0) "SUCCESS" else "ERROR",
                "Batch completed: $ok succeeded, $failed failed (isolated errors).",
                JSONObject().apply { put("module", module.id); put("total", mutable.size); put("succeeded", ok); put("failed", failed) },
                null, null
            )
            _uiState.update { it.copy(snackbarMessage = "Batch finished: $ok OK, $failed failed.") }
        }
    }

    fun applyPreset(preset: PresetEntity) {
        try {
            val j = JSONObject(preset.parametersJson)
            when (preset.moduleId) {
                ModuleType.MASTER.id -> {
                    val p = MasterParams(
                        presetName = preset.name,
                        targetLufs = j.optDouble("targetLufs", -14.0).toFloat(),
                        ceilingDbtp = j.optDouble("ceilingDbtp", -1.0).toFloat(),
                        highPassHz = j.optDouble("highPassHz", 28.0).toFloat(),
                        lowShelfDb = j.optDouble("lowShelfDb", 0.8).toFloat(),
                        lowMidDipDb = j.optDouble("lowMidDipDb", -0.7).toFloat(),
                        presenceDb = j.optDouble("presenceDb", 0.9).toFloat(),
                        airShelfDb = j.optDouble("airShelfDb", 1.1).toFloat(),
                        compThresholdDb = j.optDouble("compThresholdDb", -16.0).toFloat(),
                        compRatio = j.optDouble("compRatio", 2.5).toFloat(),
                        stereoWidth = j.optDouble("stereoWidth", 1.08).toFloat()
                    )
                    _uiState.update { it.copy(masterParams = p, snackbarMessage = "Applied preset: ${preset.name}") }
                }
                ModuleType.CLEANING.id -> {
                    val p = CleanParams(
                        removeDcOffset = j.optBoolean("removeDcOffset", true),
                        highPassEnabled = j.optBoolean("highPassEnabled", true),
                        highPassHz = j.optDouble("highPassHz", 35.0).toFloat(),
                        clickRepairEnabled = j.optBoolean("clickRepairEnabled", true),
                        clickSensitivity = j.optDouble("clickSensitivity", 0.65).toFloat(),
                        noiseGateEnabled = j.optBoolean("noiseGateEnabled", false)
                    )
                    _uiState.update { it.copy(cleanParams = p, snackbarMessage = "Applied preset: ${preset.name}") }
                }
                ModuleType.EXPORT.id -> {
                    val fmtName = j.optString("format", ExportFormat.WAV_24.name)
                    val fmt = ExportFormat.entries.firstOrNull { it.name == fmtName } ?: ExportFormat.WAV_24
                    val p = ExportParams(
                        format = fmt,
                        sampleRate = j.optInt("sampleRate", 48000),
                        channels = j.optInt("channels", 2)
                    )
                    _uiState.update { it.copy(exportParams = p, snackbarMessage = "Applied preset: ${preset.name}") }
                }
                else -> _uiState.update { it.copy(snackbarMessage = "Preset selected: ${preset.name}") }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(errorMessage = "Invalid preset JSON: ${e.message}") }
        }
    }

    fun saveCurrentMasterAsPreset(name: String) {
        val p = _uiState.value.masterParams
        val json = JSONObject().apply {
            put("targetLufs", p.targetLufs); put("ceilingDbtp", p.ceilingDbtp)
            put("highPassHz", p.highPassHz); put("lowShelfDb", p.lowShelfDb)
            put("lowMidDipDb", p.lowMidDipDb); put("presenceDb", p.presenceDb)
            put("airShelfDb", p.airShelfDb); put("compThresholdDb", p.compThresholdDb)
            put("compRatio", p.compRatio); put("stereoWidth", p.stereoWidth)
        }.toString()
        viewModelScope.launch {
            repository.saveCustomPreset(name, ModuleType.MASTER.id, "Custom mastering profile", json)
            _uiState.update { it.copy(snackbarMessage = "Saved preset \"$name\"") }
        }
    }

    fun deletePreset(id: Long) = viewModelScope.launch { repository.deleteCustomPreset(id) }

    fun exportAllPresetsJson(): String = UaoJsonReportBuilder.presetExportJson(presets.value)

    fun importPresetsFromUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val count = repository.importPresetsJson(text)
                _uiState.update { it.copy(snackbarMessage = "Imported $count preset(s).") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Preset import failed: ${e.message}") }
            }
        }
    }

    fun exportPresetsToUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = exportAllPresetsJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                _uiState.update { it.copy(snackbarMessage = "Exported presets JSON.") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Preset export failed: ${e.message}") }
            }
        }
    }

    fun deleteTrack(track: AudioTrackItem) = viewModelScope.launch {
        if (audioPlayer.state.value.activePath == track.filePath) audioPlayer.stop()
        repository.deleteTrack(track)
        refreshStorageUsage()
        _uiState.update { it.copy(snackbarMessage = "Removed ${track.displayName}") }
    }

    fun deleteReport(id: Long) = viewModelScope.launch { repository.deleteReport(id) }

    fun clearTempStorage() = viewModelScope.launch(Dispatchers.IO) {
        val bytes = repository.storage.clearTemp()
        refreshStorageUsage()
        _uiState.update { it.copy(snackbarMessage = "Cleared ${bytes / 1024} KB from UAO-DATA/TEMP/") }
    }

    fun toggleDarkTheme() = viewModelScope.launch {
        settingsStore.setDarkTheme(!preferences.value.darkTheme)
    }

    fun setLowRamMode(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setLowRamMode(enabled)
    }

    fun refreshStorageUsage() {
        _uiState.update { it.copy(storageUsage = repository.storage.storageUsageBytes()) }
    }

    fun playFile(path: String, label: String, slot: String = "A") {
        audioPlayer.play(path, label, slot, seekToMs = 0)
    }

    fun switchAb(pathA: String, labelA: String, pathB: String, labelB: String) {
        audioPlayer.switchAb(pathA, labelA, pathB, labelB)
    }

    fun togglePause() = audioPlayer.togglePause()
    fun seekPlayback(ms: Int) = audioPlayer.seekTo(ms)
    fun stopPlayback() = audioPlayer.stop()

    override fun onCleared() {
        super.onCleared()
        audioPlayer.stop()
    }

    private fun fmtSigned(v: Float): String = if (v >= 0f) "+${"%.1f".format(v)}" else "%.1f".format(v)
    private fun fmtSigned(v: Double): String = if (v >= 0.0) "+${"%.1f".format(v)}" else "%.1f".format(v)

    class Factory(
        private val repository: UaoRepository,
        private val settingsStore: SettingsStore,
        private val audioPlayer: AbAudioPlayer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return UaoViewModel(repository, settingsStore, audioPlayer) as T
        }
    }
}
