package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiUiState
import com.example.core.ai.UaoAiService
import com.example.core.analysis.ForensicAudioReport
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.autopilot.*
import com.example.core.dsp.AudioComparator
import com.example.core.external.AcoustIDClient
import com.example.core.external.MetadataMergePlanner
import com.example.core.external.MusicBrainzClient
import com.example.core.external.SafeMergePlan
import com.example.core.library.LibraryHealthSummary
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.metadata.TrackArtworkCache
import com.example.core.models.*
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState
import com.example.core.playback.RepeatMode
import com.example.core.playback.SleepTimerController
import com.example.core.playback.SleepTimerOption
import com.example.core.playback.SleepTimerState
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.core.playback.UaoPlaybackService
import com.example.core.playback.UnifiedPlayerState
import com.example.core.playback.WaveformCache
import com.example.core.reports.AudioAuditReportGenerator
import com.example.core.reports.AuditExportBundle
import com.example.core.reports.ComprehensiveAuditReport
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.runtime.DspPerformanceProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.security.PathSecurity
import com.example.core.storage.PortableProfileManager
import com.example.core.watermark.WatermarkEngine
import com.example.core.watermark.WatermarkProtectionOutcome
import com.example.core.watermark.WatermarkProtectionSpec
import com.example.data.UaoRepository
import com.example.data.db.FingerprintHistoryEntity
import com.example.data.db.OperationReportEntity
import com.example.data.db.PlaylistEntity
import com.example.data.db.PresetEntity
import com.example.data.db.V7AuditReportEntity
import com.example.data.db.WatchedFolderEntity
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
    val progress: Float = 0f,
    val moduleType: ModuleType? = null,
    val startedAtMs: Long = 0L,
    val fileLabel: String = "",
    val engineName: String = ""
) {
    /**
     * Infers the owning module from explicit [moduleType] or [moduleTitle] so the
     * floating smart menu can jump directly to the module running the active job.
     */
    fun resolvedModule(): ModuleType? {
        moduleType?.let { return it }
        val t = moduleTitle.lowercase()
        return when {
            t.isBlank() -> null
            "analyz" in t || "analys" in t -> ModuleType.ANALYZE
            "clean" in t || "restor" in t || "nettoy" in t -> ModuleType.CLEANING
            "master" in t || "mfth" in t || "v9" in t || "v10" in t -> ModuleType.MASTER
            "enhanc" in t -> ModuleType.ENHANCE
            "compar" in t -> ModuleType.COMPARE
            "meta" in t || "tag" in t -> ModuleType.METADATA
            "finger" in t || "chroma" in t -> ModuleType.FINGERPRINT
            "water" in t || "marq" in t -> ModuleType.WATERMARK
            "export" in t || "convert" in t || "flac" in t || "mp3" in t || "opus" in t -> ModuleType.EXPORT
            "batch" in t || "lot" in t || "album" in t -> ModuleType.BATCH
            "vocal" in t || "stem" in t -> ModuleType.VOCAL_STUDIO
            "sample" in t -> ModuleType.SAMPLE_STUDIO
            "midi" in t -> ModuleType.MIDI_STUDIO
            "fx" in t -> ModuleType.FX_RACK
            "live" in t -> ModuleType.LIVE_CONSOLE
            "model" in t || "llm" in t -> ModuleType.MODEL_MANAGER
            "cover" in t || "pochette" in t -> ModuleType.COVER_STUDIO
            "report" in t || "din" in t || "audit" in t -> ModuleType.REPORTS
            else -> null
        }
    }
}

data class UaoUiState(
    val selectedTrackId: Long? = null,
    val compareTrackAId: Long? = null,
    val compareTrackBId: Long? = null,
    val compareTrackCId: Long? = null,
    val loudnessMatchAb: Boolean = true,
    val selectedMultiIds: Set<Long> = emptySet(),
    val searchQuery: String = "",
    val formatFilter: String = "ALL",
    val folderFilter: String = "ALL",
    val sortMode: LibrarySort = LibrarySort.DATE_DESC,
    val latestAnalysis: AnalysisResult? = null,
    val latestOutcome: ProcessOutcome? = null,
    val compareResult: CompareResult? = null,
    val latestFingerprint: FingerprintResult? = null,
    val latestFingerprintFile: String? = null,
    val latestWatermark: WatermarkResult? = null,
    val watermarkStrength: WatermarkStrength = WatermarkStrength.STANDARD,
    val metadataDraft: MetadataDraft = MetadataDraft(),
    val cleanParams: CleanParams = CleanParams(),
    val masterParams: MasterParams = MasterParams(),
    val enhanceParams: EnhanceParams = EnhanceParams(),
    val exportParams: ExportParams = ExportParams(),
    val pipelineConfig: PipelineConfig = PipelineConfig(),
    val batchQueue: List<BatchQueueItem> = emptyList(),
    val batchModule: ModuleType = ModuleType.MASTER,
    val batchPaused: Boolean = false,
    val activeJob: ActiveJobState = ActiveJobState(),
    val pendingPlan: ProcessingPlan? = null,
    val activePlaylistId: Long? = null,
    val activePlaylistTrackIds: Set<Long> = emptySet(),
    val healthSummary: LibraryHealthSummary? = null,
    val storageUsage: Map<String, Long> = emptyMap(),
    val engineAvailability: EngineAvailability = EngineAvailability(),
    val autopilotPrefs: AutopilotPreferences = AutopilotPreferences(),
    val autopilotSteps: List<AutopilotPlanStep> = emptyList(),
    val autopilotControl: PauseControlState = PauseControlState.RUNNING,
    val resumableCheckpoint: AutopilotCheckpoint? = null,
    val latestDinResult: AutopilotExecutionResult? = null,
    val dinHistory: List<DinReport> = emptyList(),
    val companionHistory: List<CompanionResponse> = emptyList(),
    val contextualAutoBanner: ContextualAutoSuggestion? = null,
    val albumAutoPlan: AlbumBatchAutoPlan? = null,
    val thermalSnapshot: ThermalSnapshot = ThermalSnapshot(),
    val backgroundWorkStatus: String = "",
    val backgroundWorkRunning: Boolean = false,
    // --- V7 Mission State ---
    val dinControlMode: DinControlMode = DinControlMode.AUTOMATIQUE,
    val dinCommandText: String = DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE,
    val dinEnableMultiAi: Boolean = true,
    val dinEnableExternalLookup: Boolean = false,
    val dinEnableWatermark: Boolean = false,
    val dinEnableStemsAudit: Boolean = false,
    val dinWorkflowResult: DinWorkflowResult? = null,
    val comprehensiveAuditReport: ComprehensiveAuditReport? = null,
    val comprehensiveAuditBundle: AuditExportBundle? = null,
    val resumableV7Checkpoint: ProcessingCheckpoint? = null,
    val latestForensicReport: ForensicAudioReport? = null,
    val latestExternalMergePlan: SafeMergePlan? = null,
    val externalLookupDiagnostic: String? = null,
    val latestWatermarkOutcome: WatermarkProtectionOutcome? = null,
    val canUndoAiAction: Boolean = false,
    val lastAppliedAiSummary: String? = null,
    // --- Mission 3 Unified Library / Player / Queue State ---
    val libraryViewMode: LibraryViewMode = LibraryViewMode.LIST,
    val libraryDisplayStyle: LibraryDisplayStyle = LibraryDisplayStyle.DETAILS,
    val activePlaylistOrderedIds: List<Long> = emptyList(),
    val queueTrackIds: List<Long> = emptyList(),
    val queueCurrentIndex: Int = -1,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
    // --- LOT 3: Write Mode (Non-destructive default / opt-in Destructive replace) & Recoverable Trash ---
    val processingWriteMode: com.example.core.storage.ProcessingWriteMode = com.example.core.storage.ProcessingWriteMode.NON_DESTRUCTIVE,
    val keepOriginalBackup: Boolean = true,
    val batchWriteMode: com.example.core.storage.ProcessingWriteMode = com.example.core.storage.ProcessingWriteMode.NON_DESTRUCTIVE,
    val lastTrashedTrack: Pair<AudioTrackItem, com.example.core.storage.TrashedTrackRecord>? = null,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

data class AiActionUndoSnapshot(
    val cleanParams: CleanParams,
    val masterParams: MasterParams,
    val enhanceParams: EnhanceParams,
    val summary: String
)

class UaoViewModel(
    val repository: UaoRepository,
    private val settingsStore: SettingsStore,
    private val audioPlayer: AbAudioPlayer
) : ViewModel() {

    private val _uiState = MutableStateFlow(UaoUiState())
    val uiState: StateFlow<UaoUiState> = _uiState.asStateFlow()

    private val _aiState = MutableStateFlow<AiUiState>(AiUiState.Idle)
    val aiState: StateFlow<AiUiState> = _aiState.asStateFlow()

    val tracks: StateFlow<List<AudioTrackItem>> = repository.tracksFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reports: StateFlow<List<OperationReportEntity>> = repository.reportsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val presets: StateFlow<List<PresetEntity>> = repository.presetsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistEntity>> = repository.playlistsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val watchedFolders: StateFlow<List<WatchedFolderEntity>> = repository.watchedFoldersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artistProfiles: StateFlow<List<ArtistProfile>> = repository.artistProfilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val v7AuditReports: StateFlow<List<V7AuditReportEntity>> = repository.v7AuditReportsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val v7FingerprintHistory: StateFlow<List<FingerprintHistoryEntity>> = repository.fingerprintHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<UaoPreferences> = settingsStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UaoPreferences())

    val playbackState: StateFlow<PlaybackState> = audioPlayer.state

    private val sleepTimerController = SleepTimerController(viewModelScope) {
        audioPlayer.pauseIfPlaying()
        _uiState.update { it.copy(snackbarMessage = "Minuteur de sommeil atteint : lecture mise en pause.") }
    }
    val sleepTimerState: StateFlow<SleepTimerState> = sleepTimerController.state

    private data class RemovedQueueSnapshot(
        val trackId: Long,
        val index: Int,
        val previousCurrentIndex: Int,
        val title: String
    )
    private var lastRemovedQueueItem: RemovedQueueSnapshot? = null
    private val _queueUndoTitle = MutableStateFlow<String?>(null)
    private val _activeWaveformPeaks = MutableStateFlow<FloatArray?>(null)

    private var positionPollerJob: Job? = null
    private var metadataJob: Job? = null
    private var lastSavedPosMs: Int = -1
    private var lastSavedTrackId: Long = -1L

    val unifiedPlayerState: StateFlow<UnifiedPlayerState> = combine(
        audioPlayer.state,
        _uiState,
        tracks,
        preferences,
        combine(sleepTimerState, _queueUndoTitle, _activeWaveformPeaks) { timer, undoTitle, peaks ->
            Triple(timer, undoTitle, peaks)
        }
    ) { pb, ui, allTracks, prefs, extra ->
        val (timer, undoTitle, peaks) = extra
        val activeId = pb.activeTrackId ?: ui.queueTrackIds.getOrNull(ui.queueCurrentIndex) ?: ui.selectedTrackId
        val activeTrack = allTracks.firstOrNull { it.id == activeId }
            ?: pb.activePath?.let { p -> allTracks.firstOrNull { it.filePath == p } }
        UnifiedPlayerState(
            playback = pb,
            activeTrack = activeTrack,
            queueTrackIds = ui.queueTrackIds,
            queueCurrentIndex = ui.queueCurrentIndex,
            repeatMode = ui.repeatMode,
            shuffleEnabled = ui.shuffleEnabled,
            volume = prefs.playerVolume,
            fullscreenMode = FullscreenPlayerMode.fromId(prefs.fullscreenPlayerMode),
            miniPlayerStyle = MiniPlayerStyle.fromId(prefs.miniPlayerStyle),
            sleepTimer = timer,
            canUndoQueueRemoval = undoTitle != null,
            lastRemovedTrackTitle = undoTitle,
            waveformPeaks = peaks
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UnifiedPlayerState())

    private var currentJob: Job? = null
    private var aiJob: Job? = null
    private var playlistTracksJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)
    private val batchPausedFlag = AtomicBoolean(false)
    private var pendingAction: (() -> Unit)? = null
    private var aiActionUndoSnapshot: AiActionUndoSnapshot? = null

    init {
        audioPlayer.onTrackCompleted = { handlePlaybackCompleted() }
        UaoPlaybackService.onNextCallback = { skipNextInQueue() }
        UaoPlaybackService.onPrevCallback = { skipPreviousInQueue() }
        UaoPlaybackService.onTogglePauseCallback = { togglePause() }
        UaoPlaybackService.onSeekCallback = { ms -> seekPlayback(ms) }
        UaoPlaybackService.onStopCallback = { stopPlayback() }
        viewModelScope.launch {
            val restored = repository.loadPersistedBatchQueue()
            if (restored != null && _uiState.value.batchQueue.isEmpty()) {
                _uiState.update { it.copy(batchModule = restored.first, batchQueue = restored.second) }
            }
        }

        // Single centralized position poller + periodic resume saver (no per-dialog polling loops)
        positionPollerJob = viewModelScope.launch {
            audioPlayer.state.map { it.isPlaying to it.activePath }.distinctUntilChanged().collectLatest { (playing, path) ->
                if (playing && !path.isNullOrBlank()) {
                    var tick = 0
                    while (currentCoroutineContext().isActive) {
                        audioPlayer.refreshPosition()
                        tick++
                        if (tick % 10 == 0) {
                            persistCurrentResumePosition()
                        }
                        delay(250L)
                    }
                } else {
                    persistCurrentResumePosition()
                }
            }
        }

        // Resolve real cached artwork & waveform off the main thread whenever active path changes
        viewModelScope.launch {
            audioPlayer.state.map { it.activePath }.distinctUntilChanged().collect { path ->
                metadataJob?.cancel()
                if (path.isNullOrBlank()) {
                    _activeWaveformPeaks.value = null
                    return@collect
                }
                metadataJob = viewModelScope.launch {
                    val matched = tracks.value.firstOrNull { it.filePath == path }
                    val artDeferred = async {
                        TrackArtworkCache.resolveArtworkPath(repository.storage.appContext, path)
                    }
                    val waveDeferred = async {
                        WaveformCache.loadPeaks(path, barCount = 72)
                    }
                    val resolvedArt = artDeferred.await()
                    val resolvedWave = waveDeferred.await()
                    if (audioPlayer.state.value.activePath == path) {
                        _activeWaveformPeaks.value = resolvedWave
                        audioPlayer.updateActiveMetadata(
                            artist = matched?.artist.orEmpty(),
                            album = matched?.album.orEmpty(),
                            artworkPath = resolvedArt
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            val savedPrefs = runCatching { settingsStore.preferencesFlow.first() }.getOrNull()
            if (savedPrefs != null) {
                audioPlayer.setVolume(savedPrefs.playerVolume)
                audioPlayer.setPlaybackSpeed(savedPrefs.defaultPlaybackSpeed)
                val restoredQueue = runCatching {
                    val arr = org.json.JSONArray(savedPrefs.playerQueueJson)
                    buildList { for (i in 0 until arr.length()) add(arr.getLong(i)) }
                }.getOrDefault(emptyList())
                val restoredRepeat = RepeatMode.entries.firstOrNull {
                    it.name.equals(savedPrefs.playerRepeatMode, ignoreCase = true)
                } ?: RepeatMode.OFF
                val restoredStyle = LibraryDisplayStyle.fromId(savedPrefs.defaultLibraryDisplayStyle)
                val restoredExportFormat = ExportFormat.entries.firstOrNull {
                    it.name.equals(savedPrefs.defaultExportFormat, ignoreCase = true)
                } ?: ExportFormat.WAV_24
                _uiState.update {
                    it.copy(
                        libraryDisplayStyle = restoredStyle,
                        loudnessMatchAb = savedPrefs.defaultLoudnessMatchAb,
                        masterParams = it.masterParams.copy(
                            targetLufs = savedPrefs.defaultTargetLufs,
                            ceilingDbtp = savedPrefs.defaultCeilingDbtp,
                            monoMakerHz = savedPrefs.defaultMonoMakerHz,
                            outputBitDepth = savedPrefs.defaultExportBitDepth
                        ),
                        exportParams = it.exportParams.copy(
                            format = restoredExportFormat,
                            sampleRate = savedPrefs.defaultExportSampleRate,
                            dither = savedPrefs.defaultDitherEnabled
                        ),
                        queueTrackIds = restoredQueue,
                        queueCurrentIndex = savedPrefs.playerQueueIndex.coerceIn(-1, (restoredQueue.size - 1).coerceAtLeast(-1)),
                        repeatMode = restoredRepeat,
                        shuffleEnabled = savedPrefs.playerShuffle
                    )
                }
            }
            repository.seedDefaultPresetsIfEmpty()
            repository.seedDefaultArtistProfilesIfEmpty()
            if (savedPrefs?.autoCleanTempOnExit != false) {
                withContext(Dispatchers.IO) {
                    repository.storage.purgeStaleTempFiles()
                }
            }
            com.example.core.batch.BatchExecutionManager.loadCheckpoint(repository.storage.tempDir)?.let { cp ->
                if (cp.items.any { it.status == BatchItemStatus.PENDING || it.status == BatchItemStatus.RUNNING }) {
                    _uiState.update { it.copy(batchModule = cp.module, batchQueue = cp.items) }
                }
            }
            AutopilotJobStore.loadCheckpoint(repository.storage.tempDir)?.let { apCp ->
                _uiState.update { it.copy(resumableCheckpoint = apCp) }
            }
            ProcessingCheckpointStore.load(repository.storage.tempDir)?.let { v7Cp ->
                _uiState.update { it.copy(resumableV7Checkpoint = v7Cp) }
            }
            refreshStorageUsage()
        }
        viewModelScope.launch {
            DeviceThermalMonitor.snapshotFlow.collect { snap ->
                _uiState.update { it.copy(thermalSnapshot = snap) }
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
            val info = try {
                MediaDecoder.probe(File(track.filePath))
            } catch (_: Exception) {
                null
            }
            val wavMeta = try {
                val f = File(track.filePath)
                if (com.example.core.audio.WavCodec.isWavFile(f)) com.example.core.audio.WavCodec.readHeader(f).metadata else emptyMap()
            } catch (_: Exception) {
                emptyMap()
            }
            _uiState.update {
                it.copy(
                    metadataDraft = MetadataDraft(
                        title = wavMeta["title"] ?: info?.title?.ifBlank { PathSecurity.sanitizeBaseName(track.displayName) } ?: PathSecurity.sanitizeBaseName(track.displayName),
                        artist = wavMeta["artist"] ?: info?.artist.orEmpty(),
                        album = wavMeta["album"] ?: info?.album.orEmpty(),
                        genre = wavMeta["genre"] ?: info?.genre.orEmpty(),
                        year = wavMeta["year"] ?: info?.year.orEmpty(),
                        trackNumber = wavMeta["trackNumber"] ?: "",
                        comment = wavMeta["comment"] ?: ""
                    )
                )
            }
        }
    }

    fun updateSearch(q: String) = _uiState.update { it.copy(searchQuery = q) }
    fun updateFormatFilter(fmt: String) = _uiState.update { it.copy(formatFilter = fmt) }
    fun updateFolderFilter(folder: String) = _uiState.update { it.copy(folderFilter = folder) }
    fun updateSort(sort: LibrarySort) = _uiState.update { it.copy(sortMode = sort) }
    fun setLibraryViewMode(mode: LibraryViewMode) {
        val syncedStyle = when (mode) {
            LibraryViewMode.GRID -> LibraryDisplayStyle.COVER
            LibraryViewMode.LIST -> LibraryDisplayStyle.LIST
            else -> _uiState.value.libraryDisplayStyle
        }
        _uiState.update { it.copy(libraryViewMode = mode, libraryDisplayStyle = syncedStyle) }
    }

    fun setLibraryDisplayStyle(style: LibraryDisplayStyle) {
        _uiState.update { state ->
            val updatedMode = when (state.libraryViewMode) {
                LibraryViewMode.GRID, LibraryViewMode.PLAYLISTS -> if (style == LibraryDisplayStyle.COVER) LibraryViewMode.GRID else LibraryViewMode.LIST
                else -> state.libraryViewMode
            }
            state.copy(libraryDisplayStyle = style, libraryViewMode = updatedMode)
        }
        viewModelScope.launch {
            settingsStore.setDefaultLibraryDisplayStyle(style.name)
        }
    }

    fun toggleTrackFavorite(track: AudioTrackItem) = viewModelScope.launch {
        val next = !track.isFavorite
        repository.toggleTrackFavorite(track.id, next)
        SmartPlaybackQueue.toggleFavorite(repository.storage.appContext, track.id)
    }

    fun toggleMultiSelect(id: Long) = _uiState.update {
        val next = it.selectedMultiIds.toMutableSet()
        if (!next.add(id)) next.remove(id)
        it.copy(selectedMultiIds = next)
    }

    fun clearMultiSelect() = _uiState.update { it.copy(selectedMultiIds = emptySet()) }

    fun selectAllTracks() = _uiState.update {
        it.copy(selectedMultiIds = tracks.value.map { t -> t.id }.toSet())
    }

    fun invertMultiSelect(candidateIds: Set<Long>? = null) = _uiState.update { current ->
        val pool = candidateIds ?: tracks.value.map { it.id }.toSet()
        val next = pool.filter { it !in current.selectedMultiIds }.toSet()
        current.copy(selectedMultiIds = next)
    }

    fun selectTracksByAlbum(album: String) = _uiState.update {
        val target = album.trim()
        it.copy(selectedMultiIds = tracks.value.filter { t -> t.album.equals(target, ignoreCase = true) }.map { t -> t.id }.toSet())
    }

    fun selectTracksByArtist(artist: String) = _uiState.update {
        val target = artist.trim()
        it.copy(selectedMultiIds = tracks.value.filter { t -> t.artist.equals(target, ignoreCase = true) }.map { t -> t.id }.toSet())
    }

    fun selectTracksByFolder(category: String) = _uiState.update {
        val target = category.trim()
        it.copy(selectedMultiIds = tracks.value.filter { t -> t.folderCategory.equals(target, ignoreCase = true) }.map { t -> t.id }.toSet())
    }

    fun selectTracksByPlaylist(playlistTrackIds: Set<Long>) = _uiState.update {
        it.copy(selectedMultiIds = tracks.value.filter { t -> t.id in playlistTrackIds }.map { t -> t.id }.toSet())
    }

    fun toggleBatchPause() {
        val next = !batchPausedFlag.get()
        batchPausedFlag.set(next)
        _uiState.update { it.copy(batchPaused = next) }
    }

    fun retryFailedBatchItems() {
        val updated = _uiState.value.batchQueue.map { item ->
            if (item.status == BatchItemStatus.FAILED || item.status == BatchItemStatus.CANCELED) {
                item.copy(status = BatchItemStatus.PENDING, progress = 0f, message = "")
            } else item
        }
        val module = _uiState.value.batchModule
        _uiState.update { it.copy(batchQueue = updated, batchPaused = false) }
        batchPausedFlag.set(false)
        viewModelScope.launch { repository.persistBatchQueue(module, updated) }
    }

    private fun activeTrackForStaging(): AudioTrackItem? =
        _uiState.value.selectedTrackId?.let { id -> tracks.value.firstOrNull { it.id == id } } ?: tracks.value.firstOrNull()

    private fun stageCleanDiffsIfChanged(prev: CleanParams, params: CleanParams) {
        val tr = activeTrackForStaging() ?: return
        if (prev == params) return
        val diffs = buildList {
            if (prev.deClipEnabled != params.deClipEnabled) add(com.example.core.jobs.PendingParamDiff("deClip", "De-Clip", "${prev.deClipEnabled}", "${params.deClipEnabled}"))
            if (prev.deHumEnabled != params.deHumEnabled || prev.deHumHz != params.deHumHz) add(com.example.core.jobs.PendingParamDiff("deHum", "De-Hum", "${if (prev.deHumEnabled) "${prev.deHumHz}Hz" else "OFF"}", "${if (params.deHumEnabled) "${params.deHumHz}Hz" else "OFF"}"))
            if (prev.highPassEnabled != params.highPassEnabled || prev.highPassHz != params.highPassHz) add(com.example.core.jobs.PendingParamDiff("hpf", "HPF", "${if (prev.highPassEnabled) "${prev.highPassHz.toInt()} Hz" else "OFF"}", "${if (params.highPassEnabled) "${params.highPassHz.toInt()} Hz" else "OFF"}"))
            if (prev.clickRepairEnabled != params.clickRepairEnabled || prev.clickSensitivity != params.clickSensitivity) add(com.example.core.jobs.PendingParamDiff("click", "Réparation clics", "${if (prev.clickRepairEnabled) "${(prev.clickSensitivity * 100).toInt()}%" else "OFF"}", "${if (params.clickRepairEnabled) "${(params.clickSensitivity * 100).toInt()}%" else "OFF"}"))
            if (prev.noiseGateEnabled != params.noiseGateEnabled || prev.noiseGateThresholdDb != params.noiseGateThresholdDb) add(com.example.core.jobs.PendingParamDiff("gate", "Noise Gate", "${if (prev.noiseGateEnabled) "${prev.noiseGateThresholdDb.toInt()} dB" else "OFF"}", "${if (params.noiseGateEnabled) "${params.noiseGateThresholdDb.toInt()} dB" else "OFF"}"))
            if (prev.removeDcOffset != params.removeDcOffset) add(com.example.core.jobs.PendingParamDiff("dc", "DC Offset", "${prev.removeDcOffset}", "${params.removeDcOffset}"))
            if (prev.trimEdges != params.trimEdges) add(com.example.core.jobs.PendingParamDiff("trim", "Trim Silences", "${prev.trimEdges}", "${params.trimEdges}"))
            if (prev.spectralProminenceEnabled != params.spectralProminenceEnabled || prev.spectralProminenceStrength != params.spectralProminenceStrength || prev.spectralProminenceThresholdDb != params.spectralProminenceThresholdDb) {
                add(
                    com.example.core.jobs.PendingParamDiff(
                        "prominence",
                        "Anti-Prominence",
                        if (prev.spectralProminenceEnabled) "${(prev.spectralProminenceStrength * 100).toInt()}% (+${"%.1f".format(prev.spectralProminenceThresholdDb)} dB)" else "OFF",
                        if (params.spectralProminenceEnabled) "${(params.spectralProminenceStrength * 100).toInt()}% (+${"%.1f".format(params.spectralProminenceThresholdDb)} dB)" else "OFF"
                    )
                )
            }
        }.ifEmpty {
            listOf(com.example.core.jobs.PendingParamDiff("clean_cfg", "Paramètres Cleaning", "Précédent", "Modifié"))
        }
        com.example.core.jobs.SmartActionCenterStore.stagePendingChanges(
            fileId = tr.id.toString(),
            fileName = tr.displayName,
            moduleId = ModuleType.CLEANING.id,
            moduleLabel = "Cleaning",
            diffs = diffs
        )
    }

    private fun stageMasterDiffsIfChanged(prev: MasterParams, params: MasterParams) {
        val tr = activeTrackForStaging() ?: return
        if (prev == params) return
        val diffs = buildList {
            if (prev.targetLufs != params.targetLufs) add(com.example.core.jobs.PendingParamDiff("lufs", "LUFS cible", "${prev.targetLufs}", "${params.targetLufs}"))
            if (prev.ceilingDbtp != params.ceilingDbtp) add(com.example.core.jobs.PendingParamDiff("ceiling", "Plafond True Peak", "${prev.ceilingDbtp} dBTP", "${params.ceilingDbtp} dBTP"))
            if (prev.compRatio != params.compRatio) add(com.example.core.jobs.PendingParamDiff("ratio", "Ratio comp.", "${prev.compRatio}:1", "${params.compRatio}:1"))
            if (prev.stereoWidth != params.stereoWidth) add(com.example.core.jobs.PendingParamDiff("width", "Largeur stéréo", "${(prev.stereoWidth * 100).toInt()}%", "${(params.stereoWidth * 100).toInt()}%"))
        }.ifEmpty {
            listOf(com.example.core.jobs.PendingParamDiff("master_cfg", "Paramètres Mastering", prev.presetName, params.presetName))
        }
        com.example.core.jobs.SmartActionCenterStore.stagePendingChanges(
            fileId = tr.id.toString(),
            fileName = tr.displayName,
            moduleId = ModuleType.MASTER.id,
            moduleLabel = "Mastering",
            diffs = diffs
        )
    }

    private fun stageEnhanceDiffsIfChanged(prev: EnhanceParams, params: EnhanceParams) {
        val tr = activeTrackForStaging() ?: return
        if (prev == params) return
        val diffs = buildList {
            if (prev.warmthDb != params.warmthDb) add(com.example.core.jobs.PendingParamDiff("warmth", "Chaleur", "${prev.warmthDb} dB", "${params.warmthDb} dB"))
            if (prev.clarityDb != params.clarityDb) add(com.example.core.jobs.PendingParamDiff("clarity", "Clarté", "${prev.clarityDb} dB", "${params.clarityDb} dB"))
            if (prev.presenceDb != params.presenceDb) add(com.example.core.jobs.PendingParamDiff("presence", "Présence", "${prev.presenceDb} dB", "${params.presenceDb} dB"))
            if (prev.stereoWidth != params.stereoWidth) add(com.example.core.jobs.PendingParamDiff("width", "Largeur stéréo", "${(prev.stereoWidth * 100).toInt()}%", "${(params.stereoWidth * 100).toInt()}%"))
        }.ifEmpty {
            listOf(com.example.core.jobs.PendingParamDiff("enhance_cfg", "Paramètres Enhance", prev.profileName, params.profileName))
        }
        com.example.core.jobs.SmartActionCenterStore.stagePendingChanges(
            fileId = tr.id.toString(),
            fileName = tr.displayName,
            moduleId = ModuleType.ENHANCE.id,
            moduleLabel = "Enhance",
            diffs = diffs
        )
    }

    fun updateCleanParams(params: CleanParams) {
        val prev = _uiState.value.cleanParams
        _uiState.update { it.copy(cleanParams = params) }
        stageCleanDiffsIfChanged(prev, params)
    }

    fun updateMasterParams(params: MasterParams) {
        val prev = _uiState.value.masterParams
        _uiState.update { it.copy(masterParams = params) }
        stageMasterDiffsIfChanged(prev, params)
    }

    fun updateEnhanceParams(params: EnhanceParams) {
        val prev = _uiState.value.enhanceParams
        _uiState.update { it.copy(enhanceParams = params) }
        stageEnhanceDiffsIfChanged(prev, params)
    }
    fun updateExportParams(params: ExportParams) = _uiState.update { it.copy(exportParams = params) }
    fun updateMetadataDraft(draft: MetadataDraft) = _uiState.update { it.copy(metadataDraft = draft) }
    fun updatePipelineConfig(config: PipelineConfig) = _uiState.update { it.copy(pipelineConfig = config) }
    fun updateWatermarkStrength(strength: WatermarkStrength) = _uiState.update { it.copy(watermarkStrength = strength) }
    fun setBatchModule(module: ModuleType) = _uiState.update { it.copy(batchModule = module) }
    fun setCompareA(id: Long) = _uiState.update { it.copy(compareTrackAId = id) }
    fun setCompareB(id: Long) = _uiState.update { it.copy(compareTrackBId = id) }
    fun setCompareC(id: Long?) = _uiState.update { it.copy(compareTrackCId = id) }
    fun toggleLoudnessMatchAb() = _uiState.update { it.copy(loudnessMatchAb = !it.loudnessMatchAb) }

    fun applyEnhanceProfile(profile: EnhanceProfile) {
        val prev = _uiState.value.enhanceParams
        val next = prev.copy(
            profileName = profile.label,
            warmthDb = profile.warmthDb,
            presenceDb = profile.presenceDb,
            clarityDb = profile.clarityDb,
            exciterAmount = profile.exciter,
            transientPunch = profile.transientPunch,
            stereoWidth = profile.stereoWidth
        )
        _uiState.update { it.copy(enhanceParams = next) }
        stageEnhanceDiffsIfChanged(prev, next)
    }

    fun applyPlatformTarget(target: MasteringPlatformTarget) {
        val prev = _uiState.value.masterParams
        val next = prev.copy(
            presetName = "Target · ${target.label}",
            targetLufs = target.targetLufs,
            ceilingDbtp = target.ceilingDbtp
        )
        _uiState.update { it.copy(masterParams = next) }
        stageMasterDiffsIfChanged(prev, next)
    }

    fun loadMasterMatchReference(track: AudioTrackItem?) {
        if (track == null) {
            _uiState.update {
                it.copy(
                    masterParams = it.masterParams.copy(
                        matchReferenceTrackId = null,
                        matchReferenceName = null,
                        matchReferenceSpectrumDb = null
                    )
                )
            }
            return
        }
        runManagedJob("Load Match EQ Reference") {
            setProgress(0.25f, "Analyzing reference spectrum…")
            val refAnalysis = repository.analyzeTrack(
                track = track,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                saveReport = false,
                chunkFramesOverride = resolvedChunkFrames()
            )
            _uiState.update {
                it.copy(
                    masterParams = it.masterParams.copy(
                        matchReferenceTrackId = track.id,
                        matchReferenceName = track.displayName,
                        matchReferenceSpectrumDb = refAnalysis.spectrumBandsDb
                    ),
                    snackbarMessage = "Match EQ reference loaded: ${track.displayName}"
                )
            }
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(snackbarMessage = null, errorMessage = null) }

    // --- UAO Smart Intelligence & Optional External AI Assistant (metrics/metadata text only, never audio binaries) ---
    fun clearAiState() {
        aiJob?.cancel()
        _aiState.value = AiUiState.Idle
    }

    fun askModuleAi(module: ModuleType, question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        aiJob?.cancel()
        val s = _uiState.value
        val activeTrack = selectedTrack()
        val batchSummary = if (s.batchQueue.isEmpty()) "File d'attente vide" else
            "${s.batchQueue.size} piste(s), module=${s.batchModule.title}, OK=${s.batchQueue.count { it.status == BatchItemStatus.COMPLETED }}, KO=${s.batchQueue.count { it.status == BatchItemStatus.FAILED }}"
        val prompt = UaoAiService.buildModulePrompt(
            module = module,
            track = activeTrack,
            analysis = s.latestAnalysis,
            compare = s.compareResult,
            fingerprint = s.latestFingerprint,
            watermark = s.latestWatermark,
            metadata = s.metadataDraft,
            batchSummary = batchSummary,
            userQuestion = trimmed
        )
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            try {
                val (finalText, usedProviderId) = UaoAiService.streamAdviceRouted(
                    context = repository.storage.appContext,
                    prompt = prompt
                ) { partial ->
                    _aiState.value = AiUiState.Streaming(partial, module.id)
                }
                val actions = UaoAiService.evaluateSmartActions(
                    context = repository.storage.appContext,
                    analysis = s.latestAnalysis,
                    goalPrompt = trimmed,
                    externalResponseText = finalText,
                    providerLabel = usedProviderId
                )
                _aiState.value = AiUiState.Success(
                    text = finalText,
                    moduleId = module.id,
                    recommendedActions = actions,
                    providerLabel = usedProviderId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiState.value = AiUiState.Error(
                    message = e.message ?: "Impossible de contacter l'assistant.",
                    moduleId = module.id
                )
            }
        }
    }

    fun suggestAiMasterSetup(goalPrompt: String) {
        val trimmed = goalPrompt.trim().ifBlank { "Équilibre streaming propre et dynamique" }
        aiJob?.cancel()
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            try {
                val (rationale, suggested) = UaoAiService.suggestMasteringParams(
                    context = repository.storage.appContext,
                    goalPrompt = trimmed,
                    baseParams = _uiState.value.masterParams,
                    analysis = _uiState.value.latestAnalysis
                )
                val actions = UaoAiService.evaluateSmartActions(
                    context = repository.storage.appContext,
                    analysis = _uiState.value.latestAnalysis,
                    goalPrompt = trimmed,
                    externalResponseText = null,
                    providerLabel = "UAO Smart Intelligence (Hors ligne)"
                )
                com.example.core.ai.AiUsageTracker.record(
                    repository.storage.appContext,
                    com.example.core.ai.AiProviderId.UAO_SMART_INTELLIGENCE.id,
                    trimmed.length,
                    rationale.length
                )
                _aiState.value = AiUiState.Success(
                    text = rationale,
                    moduleId = ModuleType.MASTER.id,
                    suggestedMaster = suggested,
                    recommendedActions = actions
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiState.value = AiUiState.Error(
                    message = e.message ?: "Suggestion Mastering IA indisponible.",
                    moduleId = ModuleType.MASTER.id
                )
            }
        }
    }

    fun applyAiSuggestedMaster() {
        val ok = _aiState.value as? AiUiState.Success ?: return
        val suggested = ok.suggestedMaster ?: return
        val cur = _uiState.value
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = "Mastering preset ${suggested.presetName}"
        )
        _uiState.update {
            it.copy(
                masterParams = suggested,
                canUndoAiAction = true,
                lastAppliedAiSummary = "Réglage IA appliqué : ${suggested.presetName}",
                snackbarMessage = "Réglage IA appliqué : ${suggested.presetName}"
            )
        }
    }

    fun suggestAiCleanSetup(
        goalPrompt: String,
        targetModuleId: String = ModuleType.CLEANING.id
    ) {
        val trimmed = goalPrompt.trim().ifBlank { "Nettoyage doux et non destructif adapté aux mesures" }
        aiJob?.cancel()
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            try {
                var analysisForSuggestion = _uiState.value.latestAnalysis
                if (analysisForSuggestion == null) {
                    val tr = selectedTrack()
                    if (tr != null && File(tr.filePath).exists()) {
                        val measured = try {
                            repository.analyzeTrack(
                                track = tr,
                                silenceThresholdDb = _uiState.value.cleanParams.silenceDetectThresholdDb.toDouble(),
                                silenceMinMs = _uiState.value.cleanParams.silenceMinDurationMs,
                                lowRamMode = preferences.value.lowRamMode,
                                isCancelled = { false },
                                saveReport = false,
                                chunkFramesOverride = resolvedChunkFrames()
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            null
                        }
                        if (measured != null) {
                            analysisForSuggestion = measured
                            _uiState.update { it.copy(latestAnalysis = measured) }
                        }
                    }
                }
                val (rationale, suggested) = UaoAiService.suggestCleanParams(
                    context = repository.storage.appContext,
                    goalPrompt = trimmed,
                    baseParams = _uiState.value.cleanParams,
                    analysis = analysisForSuggestion
                )
                val actions = UaoAiService.evaluateSmartActions(
                    context = repository.storage.appContext,
                    analysis = analysisForSuggestion,
                    goalPrompt = trimmed,
                    externalResponseText = null,
                    providerLabel = "UAO Smart Intelligence (Hors ligne)"
                ).sortedBy { if (it.targetEngine == com.example.core.ai.UaoTargetEngine.CLEANING_ENGINE) 0 else 1 }
                com.example.core.ai.AiUsageTracker.record(
                    repository.storage.appContext,
                    com.example.core.ai.AiProviderId.UAO_SMART_INTELLIGENCE.id,
                    trimmed.length,
                    rationale.length
                )
                _aiState.value = AiUiState.Success(
                    text = rationale,
                    moduleId = targetModuleId,
                    suggestedClean = suggested,
                    recommendedActions = actions
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiState.value = AiUiState.Error(
                    message = e.message ?: "Suggestion Cleaning IA indisponible.",
                    moduleId = targetModuleId
                )
            }
        }
    }

    fun applyAiSuggestedClean() {
        val ok = _aiState.value as? AiUiState.Success ?: return
        val suggested = ok.suggestedClean ?: return
        val cur = _uiState.value
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = "Réglages Cleaning IA"
        )
        _uiState.update {
            it.copy(
                cleanParams = suggested,
                canUndoAiAction = true,
                lastAppliedAiSummary = "Réglages Cleaning IA appliqués",
                snackbarMessage = "Réglages Cleaning IA appliqués (vérifiez Calculs ou lancez Cleaning)"
            )
        }
        stageCleanDiffsIfChanged(cur.cleanParams, suggested)
    }

    fun applyCleaningProfilePreset(profileId: String) {
        val cur = _uiState.value
        val (label, nextParams) = UaoAiService.buildCleanProfile(
            profileId = profileId,
            baseParams = cur.cleanParams,
            analysis = cur.latestAnalysis
        )
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = label
        )
        _uiState.update {
            it.copy(
                cleanParams = nextParams,
                canUndoAiAction = true,
                lastAppliedAiSummary = "$label appliqué",
                snackbarMessage = "$label appliqué — vérifiez puis lancez Cleaning."
            )
        }
        stageCleanDiffsIfChanged(cur.cleanParams, nextParams)
    }

    fun updateRecommendedActionParam(
        actionId: String,
        paramKey: String,
        newValue: Float? = null,
        newBool: Boolean? = null
    ) {
        val cur = _aiState.value as? AiUiState.Success ?: return
        val updatedActions = cur.recommendedActions.map { act ->
            if (act.id != actionId) act
            else act.copy(
                parameters = act.parameters.map { p ->
                    if (p.key != paramKey) p
                    else if (p.isBoolean && newBool != null) {
                        p.copy(boolValue = newBool, value = if (newBool) 1f else 0f)
                    } else if (newValue != null) {
                        p.copy(value = newValue.coerceIn(p.minValue, p.maxValue))
                    } else p
                }
            )
        }
        _aiState.value = cur.copy(recommendedActions = updatedActions)
    }

    fun previewRecommendedAction(action: com.example.core.ai.AiRecommendedAction) {
        val track = selectedTrack()
        val cur = _uiState.value
        val patch = com.example.core.ai.AiActionBridge.toEnginePatch(
            action = action,
            baseClean = cur.cleanParams,
            baseMaster = cur.masterParams,
            baseEnhance = cur.enhanceParams
        )
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = patch.summary
        )
        _uiState.update {
            it.copy(
                cleanParams = patch.updatedClean ?: it.cleanParams,
                masterParams = patch.updatedMaster ?: it.masterParams,
                enhanceParams = patch.updatedEnhance ?: it.enhanceParams,
                canUndoAiAction = true,
                lastAppliedAiSummary = "Aperçu prêt : ${patch.summary}"
            )
        }
        if (track == null) {
            _uiState.update { it.copy(snackbarMessage = "Paramètres appliqués pour ${action.targetEngine.label}. Sélectionnez une piste pour exécuter.") }
            return
        }
        when (patch.targetModule) {
            ModuleType.CLEANING -> requestConfirmationPlan(planCleaning(track)) { runCleaning(track) }
            ModuleType.MASTER -> requestConfirmationPlan(planMastering(track)) { runMastering(track) }
            ModuleType.ENHANCE -> requestConfirmationPlan(planEnhance(track)) { runEnhance(track) }
            ModuleType.EXPORT -> _uiState.update { it.copy(snackbarMessage = "Ouvrez Export pour exécuter la conversion.") }
            else -> Unit
        }
    }

    fun applyRecommendedAction(
        action: com.example.core.ai.AiRecommendedAction,
        executeImmediately: Boolean = true
    ) {
        val cur = _uiState.value
        val patch = com.example.core.ai.AiActionBridge.toEnginePatch(
            action = action,
            baseClean = cur.cleanParams,
            baseMaster = cur.masterParams,
            baseEnhance = cur.enhanceParams
        )
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = patch.summary
        )
        com.example.core.ai.AiActionBridge.recordUserFeedback(repository.storage.appContext, action, 1.0)
        _uiState.update {
            it.copy(
                cleanParams = patch.updatedClean ?: it.cleanParams,
                masterParams = patch.updatedMaster ?: it.masterParams,
                enhanceParams = patch.updatedEnhance ?: it.enhanceParams,
                canUndoAiAction = true,
                lastAppliedAiSummary = patch.summary,
                snackbarMessage = if (executeImmediately) {
                    "Action appliquée et lancée : ${patch.summary}"
                } else {
                    "Action préparée : ${patch.summary} (ouvrez Calculs ou Workflow pour lancer)"
                }
            )
        }
        patch.updatedClean?.let { stageCleanDiffsIfChanged(cur.cleanParams, it) }
        patch.updatedMaster?.let { stageMasterDiffsIfChanged(cur.masterParams, it) }
        patch.updatedEnhance?.let { stageEnhanceDiffsIfChanged(cur.enhanceParams, it) }
        val track = selectedTrack()
        if (executeImmediately && track != null) {
            when (patch.targetModule) {
                ModuleType.CLEANING -> runCleaning(track)
                ModuleType.MASTER -> runMastering(track)
                ModuleType.ENHANCE -> runEnhance(track)
                ModuleType.EXPORT -> runExport(track)
                else -> Unit
            }
        }
    }

    fun applyAllRecommendedActions(actions: List<com.example.core.ai.AiRecommendedAction>) {
        if (actions.isEmpty()) return
        val cur = _uiState.value
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = cur.cleanParams,
            masterParams = cur.masterParams,
            enhanceParams = cur.enhanceParams,
            summary = "${actions.size} actions"
        )
        var c = cur.cleanParams
        var m = cur.masterParams
        var e = cur.enhanceParams
        actions.forEach { act ->
            val p = com.example.core.ai.AiActionBridge.toEnginePatch(act, c, m, e)
            if (p.updatedClean != null) c = p.updatedClean
            if (p.updatedMaster != null) m = p.updatedMaster
            if (p.updatedEnhance != null) e = p.updatedEnhance
            com.example.core.ai.AiActionBridge.recordUserFeedback(repository.storage.appContext, act, 1.0)
        }
        _uiState.update {
            it.copy(
                cleanParams = c,
                masterParams = m,
                enhanceParams = e,
                canUndoAiAction = true,
                lastAppliedAiSummary = "${actions.size} action(s) IA appliquée(s) aux moteurs UAO",
                snackbarMessage = "${actions.size} action(s) appliquée(s) — vérifiez Calculs ou Workflow."
            )
        }
        stageCleanDiffsIfChanged(cur.cleanParams, c)
        stageMasterDiffsIfChanged(cur.masterParams, m)
        stageEnhanceDiffsIfChanged(cur.enhanceParams, e)
    }

    fun undoLastAiAction() {
        val snap = aiActionUndoSnapshot ?: return
        _uiState.update {
            it.copy(
                cleanParams = snap.cleanParams,
                masterParams = snap.masterParams,
                enhanceParams = snap.enhanceParams,
                canUndoAiAction = false,
                lastAppliedAiSummary = null,
                snackbarMessage = "Action IA annulée : paramètres précédents restaurés."
            )
        }
        aiActionUndoSnapshot = null
    }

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
        val now = System.currentTimeMillis()
        val activeFileLabel = tracks.value.firstOrNull { it.id == _uiState.value.selectedTrackId }?.displayName.orEmpty()
        _uiState.update {
            it.copy(
                activeJob = ActiveJobState(
                    running = true,
                    moduleTitle = title,
                    stage = "Initialisation…",
                    progress = 0.02f,
                    startedAtMs = now,
                    fileLabel = activeFileLabel
                ),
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
                onProgress = { p -> setProgress(p, "Analyzing PCM & BS.1770 loudness…") },
                chunkFramesOverride = resolvedChunkFrames()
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
            if (p.deHumEnabled) add("Apply ${p.deHumHz} Hz De-Hum notch + 2nd harmonic")
            if (p.deClipEnabled) add("Soft De-Clip headroom recovery on flat-topped peaks")
            if (p.clickRepairEnabled) add("Detect & interpolate impulse clicks (sensitivity ${(p.clickSensitivity * 100).toInt()}%)")
            if (p.noiseGateEnabled) add("Apply soft noise gate (${p.noiseGateThresholdDb.toInt()} dB)")
            if (p.trimEdges) add("Trim leading/trailing silence (< ${p.silenceDetectThresholdDb.toInt()} dB)")
            if (p.spectralProminenceEnabled) add("Attenuate narrowband spectral prominence via 1024-pt STFT (${(p.spectralProminenceStrength * 100).toInt()}%, threshold +${"%.1f".format(p.spectralProminenceThresholdDb)} dB)")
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
            com.example.core.jobs.SmartActionCenterStore.markRunning(track.id.toString(), ModuleType.CLEANING.id)
            try {
                val outcome = repository.runCleaning(
                    track = track,
                    params = params,
                    lowRamMode = preferences.value.lowRamMode,
                    isCancelled = { cancelFlag.get() },
                    onProgress = { p, s -> setProgress(p, s) },
                    chunkFramesOverride = resolvedChunkFrames()
                )
                com.example.core.jobs.SmartActionCenterStore.markResultReady(
                    track.id.toString(),
                    ModuleType.CLEANING.id,
                    outcome.summary
                )
                var summary = outcome.summary
                if (_uiState.value.processingWriteMode == com.example.core.storage.ProcessingWriteMode.DESTRUCTIVE_REPLACE) {
                    val rep = repository.applySafeDestructiveReplace(
                        track = track,
                        outputFile = File(outcome.outputPath),
                        keepBackup = _uiState.value.keepOriginalBackup,
                        operationLabel = "CLEAN"
                    )
                    summary = if (rep.ok) {
                        "$summary · Original remplacé${if (rep.backupFile != null) " (backup)" else ""}"
                    } else {
                        "$summary · Rollback sûr : ${rep.errorMessage ?: "original intact"}"
                    }
                }
                _uiState.update {
                    it.copy(
                        latestOutcome = outcome,
                        latestAnalysis = outcome.afterAnalysis,
                        snackbarMessage = summary
                    )
                }
            } catch (e: Exception) {
                com.example.core.jobs.SmartActionCenterStore.markError(
                    track.id.toString(),
                    ModuleType.CLEANING.id,
                    e.message ?: "Échec Cleaning"
                )
                throw e
            }
        }
    }

    fun planMastering(track: AudioTrackItem): ProcessingPlan {
        val p = _uiState.value.masterParams
        if (p.useMfthReferenceChain) {
            return ProcessingPlan(
                module = ModuleType.MASTER,
                title = "Confirm MFTH Studio Protected Plan",
                inputName = track.displayName,
                inputSha256 = track.sha256,
                outputDirectory = "UAO-DATA/OUTPUT/",
                outputFileName = "${PathSecurity.sanitizeBaseName(track.displayName)}_master_mfth.wav",
                steps = listOf(
                    "High-pass filter at 24 Hz (Butterworth)",
                    "Transparent stereo-linked compressor (threshold=0.85, ratio=1.15, attack=25 ms, release=180 ms)",
                    "Two-pass BS.1770-4 linear loudness normalization (I=-13 LUFS, TP=-1.15 dBTP, LRA=11)",
                    "Zero extra EQ, saturation, exciter, widening, multiband, or soft-clipper",
                    "Post-render AudioQualityVerifier + source SHA-256 check (${p.outputBitDepth}-bit WAV)"
                )
            )
        }
        return ProcessingPlan(
            module = ModuleType.MASTER,
            title = "Confirm UAO-V9 Mastering Plan",
            inputName = track.displayName,
            inputSha256 = track.sha256,
            outputDirectory = "UAO-DATA/OUTPUT/",
            outputFileName = "${PathSecurity.sanitizeBaseName(track.displayName)}_master_uaov9.wav",
            steps = buildList {
                add("DC offset removal & ${p.highPassHz.toInt()} Hz Butterworth HPF")
                add("4-band EQ (Low ${fmtSigned(p.lowShelfDb)}, Low-Mid ${fmtSigned(p.lowMidDipDb)}, Presence ${fmtSigned(p.presenceDb)}, Air ${fmtSigned(p.airShelfDb)} dB)")
                if (!p.matchReferenceName.isNullOrBlank()) add("Match EQ vs ${p.matchReferenceName} (${(p.matchStrength * 100).toInt()}%)")
                if (p.deEsserAmount > 0.02f) add("Dynamic De-Esser (${(p.deEsserAmount * 100).toInt()}%)")
                if (p.multibandEnabled) add("3-band Multiband Compressor (180 Hz / 3.5 kHz)")
                add("Glue compressor (${p.compThresholdDb.toInt()} dB, ${"%.1f".format(p.compRatio)}:1)")
                add("M/S width ${(p.stereoWidth * 100).toInt()}% · Mono-Maker ${p.monoMakerHz.toInt()} Hz · Side Air ${fmtSigned(p.sideAirDb)} dB")
                if (p.saturationDrive > 0.01f) add("Tape harmonic saturation (${(p.saturationDrive * 100).toInt()}%)")
                add("Two-pass BS.1770-4 gain staging → ${"%.1f".format(p.targetLufs)} LUFS")
                add("${if (p.softClipEnabled) "Soft clipper + " else ""}4× oversampled true-peak limiter (${"%.1f".format(p.ceilingDbtp)} dBTP, ${p.outputBitDepth}-bit WAV)")
                add("Post-render AudioQualityVerifier + source SHA-256 check")
            },
            warnings = listOf(
                "Clean-room UAO-V9 Pro Android DSP chain (optional MFTH Studio Protected Chain available in Mode selector)."
            )
        )
    }

    fun runMastering(track: AudioTrackItem) {
        val params = _uiState.value.masterParams
        runManagedJob("03 · Master V9") {
            com.example.core.jobs.SmartActionCenterStore.markRunning(track.id.toString(), ModuleType.MASTER.id)
            try {
                val outcome = repository.runMastering(
                    track = track,
                    params = params,
                    lowRamMode = preferences.value.lowRamMode,
                    isCancelled = { cancelFlag.get() },
                    onProgress = { p, s -> setProgress(p, s) },
                    chunkFramesOverride = resolvedChunkFrames()
                )
                com.example.core.jobs.SmartActionCenterStore.markResultReady(
                    track.id.toString(),
                    ModuleType.MASTER.id,
                    outcome.summary
                )
                var summary = outcome.summary
                if (_uiState.value.processingWriteMode == com.example.core.storage.ProcessingWriteMode.DESTRUCTIVE_REPLACE) {
                    val rep = repository.applySafeDestructiveReplace(
                        track = track,
                        outputFile = File(outcome.outputPath),
                        keepBackup = _uiState.value.keepOriginalBackup,
                        operationLabel = "MASTER"
                    )
                    summary = if (rep.ok) {
                        "$summary · Original remplacé${if (rep.backupFile != null) " (backup)" else ""}"
                    } else {
                        "$summary · Rollback sûr : ${rep.errorMessage ?: "original intact"}"
                    }
                }
                _uiState.update {
                    it.copy(
                        latestOutcome = outcome,
                        latestAnalysis = outcome.afterAnalysis,
                        compareTrackAId = track.id,
                        snackbarMessage = summary
                    )
                }
            } catch (e: Exception) {
                com.example.core.jobs.SmartActionCenterStore.markError(
                    track.id.toString(),
                    ModuleType.MASTER.id,
                    e.message ?: "Échec Mastering"
                )
                throw e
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
            com.example.core.jobs.SmartActionCenterStore.markRunning(track.id.toString(), ModuleType.ENHANCE.id)
            try {
                val outcome = repository.runEnhance(
                    track = track,
                    params = params,
                    lowRamMode = preferences.value.lowRamMode,
                    isCancelled = { cancelFlag.get() },
                    onProgress = { p, s -> setProgress(p, s) },
                    chunkFramesOverride = resolvedChunkFrames()
                )
                com.example.core.jobs.SmartActionCenterStore.markResultReady(
                    track.id.toString(),
                    ModuleType.ENHANCE.id,
                    outcome.summary
                )
                _uiState.update {
                    it.copy(
                        latestOutcome = outcome,
                        latestAnalysis = outcome.afterAnalysis,
                        snackbarMessage = outcome.summary
                    )
                }
            } catch (e: Exception) {
                com.example.core.jobs.SmartActionCenterStore.markError(
                    track.id.toString(),
                    ModuleType.ENHANCE.id,
                    e.message ?: "Échec Enhance"
                )
                throw e
            }
        }
    }

    /**
     * Executes one or more staged Workflow entries sequentially inside a single managed job,
     * reporting truthful per-step progress and accurate completion/error state back to SmartActionCenterStore.
     */
    fun executeWorkflowEntries(entries: List<com.example.core.jobs.SmartActionEntry>) {
        if (entries.isEmpty()) return
        runManagedJob("Workflow · ${entries.size} tâche(s)") {
            val allTracks = tracks.value
            val lowRam = preferences.value.lowRamMode
            val chunkFrames = resolvedChunkFrames()
            val studioJob = com.example.core.jobs.StudioJobManager.enqueue(
                type = when (entries.first().moduleId) {
                    ModuleType.MASTER.id -> com.example.core.jobs.StudioJobType.MASTERING
                    ModuleType.CLEANING.id -> com.example.core.jobs.StudioJobType.CLEANING
                    ModuleType.EXPORT.id -> com.example.core.jobs.StudioJobType.EXPORT
                    else -> com.example.core.jobs.StudioJobType.CLEANING
                },
                title = if (entries.size == 1) entries.first().fileName else "${entries.size} opérations Workflow",
                fileLabel = entries.first().fileName,
                engineName = "UAO Workflow Orchestrator",
                initialProgress = 0f,
                onCancel = { cancelActiveJob() }
            )
            var completed = 0
            try {
                entries.forEachIndexed { idx, entry ->
                    if (cancelFlag.get()) throw CancellationException("Workflow annulé")
                    val tr = allTracks.firstOrNull { it.id.toString() == entry.fileId }
                        ?: selectedTrack()
                    if (tr == null) {
                        com.example.core.jobs.SmartActionCenterStore.markError(
                            entry.fileId,
                            entry.moduleId,
                            "Piste introuvable pour ${entry.fileName}"
                        )
                        return@forEachIndexed
                    }
                    com.example.core.jobs.SmartActionCenterStore.markRunning(entry.fileId, entry.moduleId)
                    val baseProg = idx.toFloat() / entries.size.toFloat()
                    val slice = 1f / entries.size.toFloat()
                    setProgress(baseProg, "Workflow (${idx + 1}/${entries.size}) : ${entry.moduleLabel}")
                    com.example.core.jobs.StudioJobManager.updateProgress(
                        studioJob.id,
                        stepLabel = "${entry.moduleLabel} · ${tr.displayName}",
                        progressFraction = baseProg
                    )
                    try {
                        when (entry.moduleId) {
                            ModuleType.MASTER.id -> {
                                val out = repository.runMastering(
                                    track = tr,
                                    params = _uiState.value.masterParams,
                                    lowRamMode = lowRam,
                                    isCancelled = { cancelFlag.get() },
                                    onProgress = { p, s ->
                                        val g = (baseProg + p * slice).coerceIn(0f, 1f)
                                        setProgress(g, s)
                                        com.example.core.jobs.StudioJobManager.updateProgress(studioJob.id, s, g)
                                    },
                                    chunkFramesOverride = chunkFrames
                                )
                                com.example.core.jobs.SmartActionCenterStore.markResultReady(entry.fileId, entry.moduleId, out.summary)
                                _uiState.update { it.copy(latestOutcome = out, latestAnalysis = out.afterAnalysis, compareTrackAId = tr.id) }
                            }
                            ModuleType.ENHANCE.id -> {
                                val out = repository.runEnhance(
                                    track = tr,
                                    params = _uiState.value.enhanceParams,
                                    lowRamMode = lowRam,
                                    isCancelled = { cancelFlag.get() },
                                    onProgress = { p, s ->
                                        val g = (baseProg + p * slice).coerceIn(0f, 1f)
                                        setProgress(g, s)
                                        com.example.core.jobs.StudioJobManager.updateProgress(studioJob.id, s, g)
                                    },
                                    chunkFramesOverride = chunkFrames
                                )
                                com.example.core.jobs.SmartActionCenterStore.markResultReady(entry.fileId, entry.moduleId, out.summary)
                                _uiState.update { it.copy(latestOutcome = out, latestAnalysis = out.afterAnalysis) }
                            }
                            ModuleType.ANALYZE.id -> {
                                val res = repository.analyzeTrack(
                                    track = tr,
                                    lowRamMode = lowRam,
                                    isCancelled = { cancelFlag.get() },
                                    onProgress = { p ->
                                        val g = (baseProg + p * slice).coerceIn(0f, 1f)
                                        setProgress(g, "Analyse ${tr.displayName}")
                                        com.example.core.jobs.StudioJobManager.updateProgress(studioJob.id, "Analyse", g)
                                    },
                                    chunkFramesOverride = chunkFrames
                                )
                                com.example.core.jobs.SmartActionCenterStore.markResultReady(
                                    entry.fileId,
                                    entry.moduleId,
                                    "LUFS ${"%.1f".format(res.lufsIntegrated)} · TP ${"%.2f".format(res.truePeakDbtp)} dBTP"
                                )
                                _uiState.update { it.copy(latestAnalysis = res) }
                            }
                            ModuleType.EXPORT.id -> {
                                val (exported, verifyMsg) = repository.exportAudio(
                                    tr,
                                    _uiState.value.exportParams,
                                    { cancelFlag.get() }
                                ) { p ->
                                    val g = (baseProg + p * slice).coerceIn(0f, 1f)
                                    setProgress(g, "Export ${exportedNameHint(tr)}")
                                    com.example.core.jobs.StudioJobManager.updateProgress(studioJob.id, "Export", g)
                                }
                                com.example.core.jobs.SmartActionCenterStore.markResultReady(entry.fileId, entry.moduleId, "${exported.displayName} : $verifyMsg")
                            }
                            else -> {
                                val out = repository.runCleaning(
                                    track = tr,
                                    params = _uiState.value.cleanParams,
                                    lowRamMode = lowRam,
                                    isCancelled = { cancelFlag.get() },
                                    onProgress = { p, s ->
                                        val g = (baseProg + p * slice).coerceIn(0f, 1f)
                                        setProgress(g, s)
                                        com.example.core.jobs.StudioJobManager.updateProgress(studioJob.id, s, g)
                                    },
                                    chunkFramesOverride = chunkFrames
                                )
                                com.example.core.jobs.SmartActionCenterStore.markResultReady(entry.fileId, entry.moduleId, out.summary)
                                _uiState.update { it.copy(latestOutcome = out, latestAnalysis = out.afterAnalysis) }
                            }
                        }
                        completed++
                    } catch (stepErr: Exception) {
                        com.example.core.jobs.SmartActionCenterStore.markError(
                            entry.fileId,
                            entry.moduleId,
                            stepErr.message ?: "Erreur pendant ${entry.moduleLabel}"
                        )
                        if (stepErr is CancellationException) throw stepErr
                    }
                }
                com.example.core.jobs.StudioJobManager.complete(studioJob.id, "$completed/${entries.size} tâche(s) terminée(s)")
                _uiState.update { it.copy(snackbarMessage = "Workflow terminé : $completed/${entries.size} étape(s) réussie(s).") }
            } catch (e: Exception) {
                com.example.core.jobs.StudioJobManager.fail(studioJob.id, e.message ?: "Workflow interrompu")
                throw e
            }
        }
    }

    private fun exportedNameHint(track: AudioTrackItem): String = track.displayName

    fun runCompare() {
        val list = tracks.value
        val trackA = list.firstOrNull { it.id == _uiState.value.compareTrackAId } ?: list.firstOrNull()
        val trackB = list.firstOrNull { it.id == _uiState.value.compareTrackBId } ?: list.getOrNull(1)
        val trackC = _uiState.value.compareTrackCId?.let { cid -> list.firstOrNull { it.id == cid } }
        if (trackA == null || trackB == null) {
            _uiState.update { it.copy(errorMessage = "Select at least two audio files (A and B) to compare.") }
            return
        }
        runManagedJob("05 · Compare A/B${if (trackC != null) "/C" else ""}") {
            val chunkFrames = resolvedChunkFrames()
            setProgress(0.12f, "Analyzing File A…")
            val resA = repository.analyzeTrack(trackA, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false, chunkFramesOverride = chunkFrames)
            setProgress(0.45f, "Analyzing File B…")
            val resB = repository.analyzeTrack(trackB, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false, chunkFramesOverride = chunkFrames)
            val resC = if (trackC != null) {
                setProgress(0.75f, "Analyzing File C…")
                repository.analyzeTrack(trackC, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false, chunkFramesOverride = chunkFrames)
            } else null
            val cmp = AudioComparator.compare(resA, resB, resC)
            repository.persistReport(
                ModuleType.COMPARE, trackA.displayName, trackA.filePath, trackB.displayName, trackB.filePath,
                "SUCCESS", "A/B${if (resC != null) "/C" else ""} ΔLUFS ${fmtSigned(cmp.lufsDelta)} · ΔTruePeak ${fmtSigned(cmp.truePeakDelta)} dBTP · ΔRMS ${fmtSigned(cmp.rmsDelta)} dB",
                JSONObject().apply {
                    put("trackA", trackA.displayName); put("trackB", trackB.displayName)
                    if (trackC != null) put("trackC", trackC.displayName)
                },
                resA, resB
            )
            _uiState.update { it.copy(compareResult = cmp, snackbarMessage = "Comparison ready (non-destructive).") }
        }
    }

    fun runPipeline(track: AudioTrackItem) {
        val s = _uiState.value
        runManagedJob("10 · Full Pipeline") {
            val outcome = repository.runPipeline(
                track = track,
                config = s.pipelineConfig,
                cleanParams = s.cleanParams,
                enhanceParams = s.enhanceParams,
                masterParams = s.masterParams,
                watermarkStrength = s.watermarkStrength,
                exportParams = s.exportParams,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, stage -> setProgress(p, stage) },
                chunkFramesOverride = resolvedChunkFrames()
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
        runWatermarkEmbedLayer(track, WatermarkLayer.C_DIGITAL, payload, strengthDb)
    }

    fun runWatermarkDetect(track: AudioTrackItem, payload: String) {
        runWatermarkDetectLayer(track, WatermarkLayer.C_DIGITAL, payload)
    }

    fun runWatermarkEmbedLayer(track: AudioTrackItem, layer: WatermarkLayer, payload: String, strengthDb: Double) {
        runManagedJob("08 · Watermark (${layer.shortLabel})") {
            val res = when (layer) {
                WatermarkLayer.A_METADATA -> {
                    setProgress(0.45f, "Writing RIFF INFO tag copy…")
                    repository.embedMetadataWatermark(track, payload)
                }
                WatermarkLayer.B_AUDIBLE -> {
                    setProgress(0.45f, "Rendering subtle -24 dB tail ID cue…")
                    repository.embedAudibleWatermarkCue(track, payload) { cancelFlag.get() }
                }
                WatermarkLayer.C_DIGITAL -> {
                    repository.embedWatermark(track, payload, strengthDb, { cancelFlag.get() }) { p ->
                        setProgress(p, "Embedding spread-spectrum watermark…")
                    }
                }
            }
            _uiState.update { it.copy(latestWatermark = res, snackbarMessage = "Embedded ${layer.shortLabel} into ${res.fileName}") }
        }
    }

    fun runWatermarkDetectLayer(track: AudioTrackItem, layer: WatermarkLayer, payload: String) {
        runManagedJob("08 · Watermark Detect (${layer.shortLabel})") {
            setProgress(0.4f, "Checking ${layer.label}…")
            val res = when (layer) {
                WatermarkLayer.A_METADATA -> repository.detectMetadataWatermark(track, payload)
                WatermarkLayer.B_AUDIBLE -> WatermarkResult(
                    mode = "DETECT · LAYER B",
                    fileName = track.displayName,
                    payload = payload,
                    detected = false,
                    confidence = 0.0,
                    strengthDb = -24.0,
                    details = "Audible cue is verified by listening near the end of the track."
                )
                WatermarkLayer.C_DIGITAL -> repository.detectWatermark(track, payload, { cancelFlag.get() })
            }
            _uiState.update {
                it.copy(
                    latestWatermark = res,
                    snackbarMessage = if (res.detected) "Watermark MATCHED!" else "No match detected."
                )
            }
        }
    }

    fun runExport(track: AudioTrackItem, safTreeUri: Uri? = null) {
        val params = _uiState.value.exportParams
        if (!params.format.supportedNatively) {
            _uiState.update { it.copy(errorMessage = "${params.format.label} is not bundled yet (${params.format.note}).") }
            return
        }
        runManagedJob("09 · Export") {
            val (item, verifyMsg) = repository.exportAudio(track, params, { cancelFlag.get() }) { p ->
                setProgress(p, "Converting & verifying ${params.format.label}…")
            }
            if (safTreeUri != null) {
                setProgress(0.92f, "Copie vers le dossier choisi…")
                val safRes = com.example.core.storage.SafExportManager.copyFileToTree(
                    context = repository.storage.appContext,
                    sourceFile = File(item.filePath),
                    treeUri = safTreeUri,
                    desiredFileName = item.displayName
                )
                _uiState.update {
                    it.copy(
                        snackbarMessage = if (safRes.ok) {
                            "${item.displayName}: ${safRes.message}"
                        } else {
                            "${item.displayName}: $verifyMsg (SAF: ${safRes.message})"
                        }
                    )
                }
            } else {
                _uiState.update { it.copy(snackbarMessage = "${item.displayName}: $verifyMsg") }
            }
        }
    }

    fun exportAndCopyToSaf(
        track: AudioTrackItem,
        params: ExportParams,
        treeUri: Uri,
        desiredFileName: String
    ) {
        if (!params.format.supportedNatively) {
            _uiState.update { it.copy(errorMessage = "${params.format.label} n'est pas encore intégré (${params.format.note}).") }
            return
        }
        runManagedJob("Export SAF · ${params.format.label}") {
            val (item, verifyMsg) = repository.exportAudio(track, params, { cancelFlag.get() }) { p ->
                setProgress(p * 0.85f, "Conversion ${params.format.label}…")
            }
            setProgress(0.9f, "Copie vers le dossier choisi…")
            val safRes = com.example.core.storage.SafExportManager.copyFileToTree(
                context = repository.storage.appContext,
                sourceFile = File(item.filePath),
                treeUri = treeUri,
                desiredFileName = desiredFileName.ifBlank { item.displayName }
            )
            refreshStorageUsage()
            _uiState.update {
                it.copy(
                    snackbarMessage = if (safRes.ok) safRes.message else "$verifyMsg — ${safRes.message}"
                )
            }
        }
    }

    fun quickExportTrack(track: AudioTrackItem?, format: ExportFormat = ExportFormat.WAV_24) {
        val target = track ?: _uiState.value.selectedTrackId?.let { id -> tracks.value.firstOrNull { it.id == id } }
        if (target == null) {
            _uiState.update { it.copy(errorMessage = "Sélectionnez ou importez d'abord une piste à exporter.") }
            return
        }
        if (!format.supportedNatively) {
            _uiState.update { it.copy(errorMessage = "${format.label} n'est pas disponible nativement (${format.note}).") }
            return
        }
        val base = _uiState.value.exportParams
        val params = base.copy(
            format = format,
            qualityLevel = ExportQualityLevel.MAXIMUM,
            verifyAfterExport = true
        )
        runManagedJob("Export rapide · ${format.label}") {
            val studioJob = com.example.core.jobs.StudioJobManager.enqueue(
                type = com.example.core.jobs.StudioJobType.EXPORT,
                title = target.displayName,
                fileLabel = target.displayName,
                engineName = format.label,
                stepLabel = "Conversion ${format.label}…",
                initialProgress = 0f,
                onCancel = { cancelActiveJob() }
            )
            try {
                val (item, verifyMsg) = repository.exportAudio(target, params, { cancelFlag.get() }) { p ->
                    setProgress(p, "Export rapide ${format.label}…")
                    com.example.core.jobs.StudioJobManager.updateProgress(
                        studioJob.id,
                        stepLabel = "Export ${format.label}…",
                        progressFraction = p
                    )
                }
                com.example.core.jobs.StudioJobManager.complete(studioJob.id, "Export vérifié : ${item.displayName}")
                refreshStorageUsage()
                _uiState.update {
                    it.copy(
                        exportParams = params,
                        snackbarMessage = "Exporté (${format.label}) : ${item.displayName} — $verifyMsg"
                    )
                }
            } catch (e: Exception) {
                com.example.core.jobs.StudioJobManager.fail(studioJob.id, e.message ?: "Échec export rapide")
                throw e
            }
        }
    }

    fun buildBatchQueueFromSelection() {
        val ids = _uiState.value.selectedMultiIds
        val list = if (ids.isNotEmpty()) tracks.value.filter { it.id in ids } else tracks.value
        val items = list.map { t -> BatchQueueItem(trackId = t.id, displayName = t.displayName) }
        val module = _uiState.value.batchModule
        _uiState.update {
            it.copy(
                batchQueue = items,
                batchPaused = false,
                snackbarMessage = "Queued ${list.size} track(s) for ${module.title}"
            )
        }
        batchPausedFlag.set(false)
        viewModelScope.launch { repository.persistBatchQueue(module, items) }
    }

    fun runBatchQueue(safTreeUri: Uri? = null) {
        val queue = _uiState.value.batchQueue
        if (queue.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Queue is empty. Add tracks first.") }
            return
        }
        val module = _uiState.value.batchModule
        batchPausedFlag.set(false)
        _uiState.update { it.copy(batchPaused = false) }
        runManagedJob("10 · Batch (${module.title})") {
            var ok = 0
            var failed = 0
            var safCopied = 0
            val mutable = queue.toMutableList()
            for (i in mutable.indices) {
                while (batchPausedFlag.get() && !cancelFlag.get()) {
                    delay(180L)
                }
                if (cancelFlag.get()) {
                    if (mutable[i].status != BatchItemStatus.COMPLETED) {
                        mutable[i] = mutable[i].copy(status = BatchItemStatus.CANCELED, message = "Canceled")
                        _uiState.update { it.copy(batchQueue = mutable.toList()) }
                        repository.persistBatchQueue(module, mutable)
                    }
                    continue
                }
                if (mutable[i].status == BatchItemStatus.COMPLETED) {
                    ok++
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
                    val chunkFrames = resolvedChunkFrames()
                    when (module) {
                        ModuleType.ANALYZE -> {
                            val r = repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, chunkFramesOverride = chunkFrames)
                            outMsg = "LUFS ${"%.1f".format(r.lufsIntegrated)} · Peak ${"%.1f".format(r.samplePeakDbfs)} dB"
                        }
                        ModuleType.CLEANING -> {
                            val r = repository.runCleaning(track, _uiState.value.cleanParams, preferences.value.lowRamMode, { cancelFlag.get() }, { _, _ -> }, chunkFramesOverride = chunkFrames)
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.MASTER -> {
                            val r = repository.runMastering(track, _uiState.value.masterParams, preferences.value.lowRamMode, { cancelFlag.get() }, { _, _ -> }, chunkFramesOverride = chunkFrames)
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.ENHANCE -> {
                            val r = repository.runEnhance(track, _uiState.value.enhanceParams, preferences.value.lowRamMode, { cancelFlag.get() }, { _, _ -> }, chunkFramesOverride = chunkFrames)
                            outMsg = r.summary; outPath = r.outputPath
                        }
                        ModuleType.EXPORT -> {
                            val (exp, msg) = repository.exportAudio(track, _uiState.value.exportParams, { cancelFlag.get() }) { _ -> }
                            outMsg = msg; outPath = exp.filePath
                        }
                        else -> {
                            val r = repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, chunkFramesOverride = chunkFrames)
                            outMsg = "Analyzed · LUFS ${"%.1f".format(r.lufsIntegrated)}"
                        }
                    }
                    var finalMsg = outMsg
                    if (_uiState.value.batchWriteMode == com.example.core.storage.ProcessingWriteMode.DESTRUCTIVE_REPLACE &&
                        !outPath.isNullOrBlank() &&
                        module in setOf(ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE)
                    ) {
                        val rep = repository.applySafeDestructiveReplace(
                            track = track,
                            outputFile = File(outPath),
                            keepBackup = _uiState.value.keepOriginalBackup,
                            operationLabel = "BATCH_${module.name}"
                        )
                        finalMsg = if (rep.ok) "$finalMsg · Remplacé" else "$finalMsg · Rollback (${rep.errorMessage ?: "intact"})"
                    }
                    if (safTreeUri != null && !outPath.isNullOrBlank()) {
                        val outFile = File(outPath)
                        if (outFile.exists()) {
                            val safRes = com.example.core.storage.SafExportManager.copyFileToTree(
                                context = repository.storage.appContext,
                                sourceFile = outFile,
                                treeUri = safTreeUri,
                                desiredFileName = outFile.name
                            )
                            if (safRes.ok) {
                                safCopied++
                                finalMsg = "$finalMsg · SAF OK"
                            } else {
                                finalMsg = "$finalMsg · SAF: ${safRes.message}"
                            }
                        }
                    }
                    ok++
                    mutable[i] = item.copy(status = BatchItemStatus.COMPLETED, progress = 1f, outputPath = outPath, message = finalMsg)
                } catch (e: Exception) {
                    failed++
                    mutable[i] = item.copy(status = BatchItemStatus.FAILED, progress = 0f, message = e.message ?: "Error")
                }
                _uiState.update { it.copy(batchQueue = mutable.toList()) }
                repository.persistBatchQueue(module, mutable)
                com.example.core.batch.BatchExecutionManager.saveCheckpoint(repository.storage.tempDir, module, mutable)
            }
            if (!cancelFlag.get() && failed == 0) {
                repository.clearPersistedBatchQueue()
                com.example.core.batch.BatchExecutionManager.clearCheckpoint(repository.storage.tempDir)
            }
            batchPausedFlag.set(false)
            _uiState.update { it.copy(batchPaused = false) }
            repository.persistReport(
                ModuleType.BATCH, "${mutable.size} track(s)", "", "", "",
                if (failed == 0) "SUCCESS" else "ERROR",
                "Batch completed: $ok succeeded, $failed failed (isolated errors).",
                JSONObject().apply { put("module", module.id); put("total", mutable.size); put("succeeded", ok); put("failed", failed) },
                null, null
            )
            val safSuffix = if (safTreeUri != null) ", $safCopied copié(s) en SAF" else ""
            _uiState.update { it.copy(snackbarMessage = "Batch finished: $ok OK, $failed failed$safSuffix.") }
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
                        stereoWidth = j.optDouble("stereoWidth", 1.08).toFloat(),
                        sideAirDb = j.optDouble("sideAirDb", 0.5).toFloat(),
                        monoMakerHz = j.optDouble("monoMakerHz", 110.0).toFloat(),
                        deEsserAmount = j.optDouble("deEsserAmount", 0.25).toFloat(),
                        multibandEnabled = j.optBoolean("multibandEnabled", true),
                        saturationDrive = j.optDouble("saturationDrive", 0.14).toFloat(),
                        softClipEnabled = j.optBoolean("softClipEnabled", true)
                    )
                    _uiState.update { it.copy(masterParams = p, snackbarMessage = "Applied preset: ${preset.name}") }
                }
                ModuleType.CLEANING.id -> {
                    val curClean = _uiState.value.cleanParams
                    val p = CleanParams(
                        removeDcOffset = j.optBoolean("removeDcOffset", true),
                        highPassEnabled = j.optBoolean("highPassEnabled", true),
                        highPassHz = j.optDouble("highPassHz", 35.0).toFloat(),
                        deHumEnabled = j.optBoolean("deHumEnabled", false),
                        deHumHz = j.optInt("deHumHz", 50),
                        deClipEnabled = j.optBoolean("deClipEnabled", false),
                        clickRepairEnabled = j.optBoolean("clickRepairEnabled", true),
                        clickSensitivity = j.optDouble("clickSensitivity", 0.65).toFloat(),
                        noiseGateEnabled = j.optBoolean("noiseGateEnabled", false),
                        spectralProminenceEnabled = j.optBoolean("spectralProminenceEnabled", false),
                        spectralProminenceStrength = j.optDouble("spectralProminenceStrength", 0.65).toFloat().coerceIn(0.15f, 1.0f),
                        spectralProminenceThresholdDb = j.optDouble("spectralProminenceThresholdDb", 6.0).toFloat().coerceIn(2.5f, 14.0f)
                    )
                    _uiState.update { it.copy(cleanParams = p, snackbarMessage = "Applied preset: ${preset.name}") }
                    stageCleanDiffsIfChanged(curClean, p)
                }
                ModuleType.EXPORT.id -> {
                    val fmtName = j.optString("format", ExportFormat.WAV_24.name)
                    val fmt = ExportFormat.entries.firstOrNull { it.name == fmtName } ?: ExportFormat.WAV_24
                    val p = ExportParams(
                        format = fmt,
                        sampleRate = j.optInt("sampleRate", 48000),
                        channels = j.optInt("channels", 2),
                        dither = j.optBoolean("dither", true),
                        bitrateKbps = j.optInt("bitrateKbps", 256).coerceIn(64, 320)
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
            put("sideAirDb", p.sideAirDb); put("monoMakerHz", p.monoMakerHz)
            put("deEsserAmount", p.deEsserAmount); put("multibandEnabled", p.multibandEnabled)
            put("saturationDrive", p.saturationDrive); put("softClipEnabled", p.softClipEnabled)
        }.toString()
        viewModelScope.launch {
            repository.saveCustomPreset(name, ModuleType.MASTER.id, "Custom mastering profile", json)
            _uiState.update { it.copy(snackbarMessage = "Saved preset \"$name\"") }
        }
    }

    fun deletePreset(id: Long) = viewModelScope.launch { repository.deleteCustomPreset(id) }

    fun duplicatePreset(preset: PresetEntity) = viewModelScope.launch {
        val copy = repository.duplicatePreset(preset)
        _uiState.update { it.copy(snackbarMessage = "Preset dupliqué : ${copy.name}") }
    }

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

    fun setProcessingWriteMode(mode: com.example.core.storage.ProcessingWriteMode) {
        _uiState.update { it.copy(processingWriteMode = mode) }
    }

    fun setBatchWriteMode(mode: com.example.core.storage.ProcessingWriteMode) {
        _uiState.update { it.copy(batchWriteMode = mode) }
    }

    fun setKeepOriginalBackup(keep: Boolean) {
        _uiState.update { it.copy(keepOriginalBackup = keep) }
    }

    fun deleteTrack(track: AudioTrackItem) = viewModelScope.launch {
        if (audioPlayer.state.value.activePath == track.filePath) audioPlayer.stop()
        val trashed = repository.moveTrackToTrash(track)
        refreshStorageUsage()
        _uiState.update {
            it.copy(
                lastTrashedTrack = trashed?.let { rec -> track to rec },
                snackbarMessage = if (trashed != null) "Déplacé dans la corbeille : ${track.displayName}" else "Removed ${track.displayName}"
            )
        }
    }

    fun restoreLastDeletedTrack() = viewModelScope.launch {
        val pair = _uiState.value.lastTrashedTrack ?: return@launch
        val ok = repository.restoreTrashedTrack(pair.first, pair.second)
        refreshStorageUsage()
        _uiState.update {
            it.copy(
                lastTrashedTrack = if (ok) null else it.lastTrashedTrack,
                snackbarMessage = if (ok) "Restauré : ${pair.first.displayName}" else "Impossible de restaurer ${pair.first.displayName}"
            )
        }
    }

    fun deleteReport(id: Long) = viewModelScope.launch { repository.deleteReport(id) }

    fun clearTempStorage() = viewModelScope.launch(Dispatchers.IO) {
        val bytes = repository.storage.clearTemp()
        refreshStorageUsage()
        _uiState.update { it.copy(snackbarMessage = "Cleared ${bytes / 1024} KB from UAO-DATA/TEMP/") }
    }

    // --- Phase 2 & Mission 3: Playlists, Album Export, Watched SAF Folders & Library Diagnostics ---
    fun createPlaylist(name: String) = viewModelScope.launch {
        repository.createPlaylist(name)
        _uiState.update { it.copy(snackbarMessage = "Playlist \"$name\" créée") }
    }

    fun renamePlaylist(playlistId: Long, newName: String, description: String = "") = viewModelScope.launch {
        repository.renamePlaylist(playlistId, newName, description)
        _uiState.update { it.copy(snackbarMessage = "Playlist renommée en \"$newName\"") }
    }

    fun duplicatePlaylist(playlistId: Long) = viewModelScope.launch {
        repository.duplicatePlaylist(playlistId)
        _uiState.update { it.copy(snackbarMessage = "Playlist dupliquée") }
    }

    fun updatePlaylistCover(playlistId: Long, coverUri: String) = viewModelScope.launch {
        repository.updatePlaylistCover(playlistId, coverUri)
        _uiState.update { it.copy(snackbarMessage = "Pochette de playlist mise à jour") }
    }

    fun deletePlaylist(playlistId: Long) = viewModelScope.launch {
        repository.deletePlaylist(playlistId)
        if (_uiState.value.activePlaylistId == playlistId) {
            selectPlaylistFilter(null)
        }
    }

    fun selectPlaylistFilter(playlistId: Long?) {
        playlistTracksJob?.cancel()
        if (playlistId == null) {
            _uiState.update {
                it.copy(
                    activePlaylistId = null,
                    activePlaylistTrackIds = emptySet(),
                    activePlaylistOrderedIds = emptyList()
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                activePlaylistId = playlistId,
                activePlaylistTrackIds = emptySet(),
                activePlaylistOrderedIds = emptyList()
            )
        }
        playlistTracksJob = viewModelScope.launch {
            repository.observePlaylistTrackIds(playlistId).collect { ids ->
                _uiState.update {
                    it.copy(
                        activePlaylistTrackIds = ids.toSet(),
                        activePlaylistOrderedIds = ids
                    )
                }
            }
        }
    }

    fun addTrackToPlaylist(playlistId: Long, trackId: Long, playlistName: String) = viewModelScope.launch {
        repository.addTrackToPlaylist(playlistId, trackId)
        _uiState.update { it.copy(snackbarMessage = "Piste ajoutée à \"$playlistName\"") }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) = viewModelScope.launch {
        repository.removeTrackFromPlaylist(playlistId, trackId)
        _uiState.update { it.copy(snackbarMessage = "Piste retirée de la playlist") }
    }

    fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) = viewModelScope.launch {
        repository.movePlaylistTrack(playlistId, fromIndex, toIndex)
    }

    fun createPlaylistFromAlbum(albumName: String, albumTracks: List<AudioTrackItem>) = viewModelScope.launch {
        if (albumTracks.isEmpty()) return@launch
        repository.createPlaylistFromAlbum(albumName, albumTracks.map { it.id })
        _uiState.update { it.copy(snackbarMessage = "Playlist créée depuis l'album \"$albumName\"") }
    }

    suspend fun previewPlaylistAsAlbum(
        playlistId: Long,
        albumName: String
    ): UaoRepository.PlaylistAlbumExportPreview = repository.previewPlaylistAsAlbum(playlistId, albumName)

    fun exportPlaylistAsAlbum(
        playlistId: Long,
        albumName: String,
        artistName: String = "",
        coverPathOrUri: String = ""
    ) {
        runManagedJob("Export Playlist → Album") {
            setProgress(0.35f, "Copie non destructive vers Albums/$albumName…")
            val (items, dir) = repository.exportPlaylistAsAlbum(playlistId, albumName, artistName, coverPathOrUri)
            refreshStorageUsage()
            _uiState.update {
                it.copy(snackbarMessage = "Album exporté (${items.size} pistes) → ${dir.name} (originaux conservés)")
            }
        }
    }

    fun addWatchedFolderAndScan(context: Context, treeUri: Uri) {
        try {
            val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: Exception) {
            // Some providers may ignore persistable permissions; still allow current-session scan
        }
        runManagedJob("Scan SAF Folder") {
            val displayName = repository.storage.resolveTreeDisplayName(treeUri)
            val id = repository.registerWatchedFolder(treeUri.toString(), displayName)
            val existingUris = tracks.value.map { it.sourceUri }.filter { it.isNotBlank() }.toSet()
            val count = repository.importAudioFromTree(
                treeUri = treeUri,
                existingSourceUris = existingUris,
                isCancelled = { cancelFlag.get() },
                onProgress = { done, total ->
                    setProgress(if (total > 0) done.toFloat() / total else 0.5f, "Scanning $displayName ($done/$total)…")
                }
            )
            if (id > 0L) repository.markWatchedFolderScanned(id)
            refreshStorageUsage()
            _uiState.update { it.copy(snackbarMessage = "Scanned \"$displayName\": $count new audio file(s)") }
        }
    }

    fun rescanWatchedFolder(folder: WatchedFolderEntity) {
        val treeUri = folder.treeUri.toUri()
        runManagedJob("Rescan ${folder.displayName}") {
            val existingUris = tracks.value.map { it.sourceUri }.filter { it.isNotBlank() }.toSet()
            val count = repository.importAudioFromTree(
                treeUri = treeUri,
                existingSourceUris = existingUris,
                isCancelled = { cancelFlag.get() },
                onProgress = { done, total ->
                    setProgress(if (total > 0) done.toFloat() / total else 0.5f, "Rescanning ${folder.displayName} ($done/$total)…")
                }
            )
            repository.markWatchedFolderScanned(folder.id)
            refreshStorageUsage()
            _uiState.update { it.copy(snackbarMessage = "Rescanned \"${folder.displayName}\": $count new file(s)") }
        }
    }

    fun removeWatchedFolder(id: Long) = viewModelScope.launch {
        repository.removeWatchedFolder(id)
        _uiState.update { it.copy(snackbarMessage = "Watched folder removed (audio files untouched)") }
    }

    fun runLibraryHealthScan() = viewModelScope.launch {
        val summary = repository.runLibraryHealthScan(tracks.value)
        _uiState.update { it.copy(healthSummary = summary) }
    }

    fun clearHealthSummary() = _uiState.update { it.copy(healthSummary = null) }

    // --- Phase 3: Artist Profiles, Quick Tag & Setup Assistant ---
    fun saveArtistProfile(profile: ArtistProfile) = viewModelScope.launch {
        repository.saveArtistProfile(profile)
        _uiState.update { it.copy(snackbarMessage = "Profile \"${profile.profileName.ifBlank { "Untitled" }}\" saved") }
    }

    fun duplicateArtistProfile(profile: ArtistProfile) = viewModelScope.launch {
        repository.duplicateArtistProfile(profile)
        _uiState.update { it.copy(snackbarMessage = "Duplicated \"${profile.profileName}\"") }
    }

    fun setDefaultArtistProfile(id: Long?) = viewModelScope.launch {
        repository.setDefaultArtistProfile(id)
        val msg = if (id == null) "Default Quick Tag profile cleared" else "Default Quick Tag profile updated"
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun deleteArtistProfile(id: Long) = viewModelScope.launch {
        repository.deleteArtistProfile(id)
        _uiState.update { it.copy(snackbarMessage = "Profile deleted (audio files untouched)") }
    }

    suspend fun previewQuickTag(
        tracks: List<AudioTrackItem>,
        profile: ArtistProfile,
        overwriteExisting: Boolean
    ): List<QuickTagPreviewItem> = repository.previewQuickTag(tracks, profile, overwriteExisting)

    fun applyQuickTag(
        tracks: List<AudioTrackItem>,
        profile: ArtistProfile,
        overwriteExisting: Boolean
    ) {
        if (tracks.isEmpty()) return
        runManagedJob("Quick Tag") {
            setProgress(0.3f, "Writing tags to new copies (${profile.profileName})…")
            val count = repository.applyQuickTag(tracks, profile, overwriteExisting)
            refreshStorageUsage()
            _uiState.update {
                it.copy(
                    selectedMultiIds = emptySet(),
                    snackbarMessage = "Quick Tag complete: $count copy/sidecar file(s) written (originals untouched)"
                )
            }
        }
    }

    fun markFirstUseCompleted() = viewModelScope.launch {
        settingsStore.markSetupCompleted()
    }

    fun saveSetupConfig(
        userName: String,
        studio: String,
        rightsOwner: String,
        copyright: String,
        country: String,
        year: String,
        language: String,
        alsoCreateProfile: Boolean
    ) = viewModelScope.launch {
        settingsStore.saveSetupConfig(userName, studio, rightsOwner, copyright, country, year, language)
        if (alsoCreateProfile && (userName.isNotBlank() || studio.isNotBlank())) {
            val profileLabel = studio.trim().ifBlank { userName.trim() }
            repository.saveArtistProfile(
                ArtistProfile(
                    profileName = profileLabel,
                    artistName = userName.trim(),
                    stageName = userName.trim(),
                    studio = studio.trim(),
                    rightsOwner = rightsOwner.trim(),
                    copyright = copyright.trim(),
                    country = country.trim(),
                    year = year.trim(),
                    language = language.trim().ifBlank { "fr" },
                    isDefault = false,
                    isReferencePreset = false
                )
            )
        }
        _uiState.update { it.copy(snackbarMessage = "Setup saved locally") }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun toggleDarkTheme() = viewModelScope.launch {
        settingsStore.setDarkTheme(!preferences.value.darkTheme)
    }

    fun setThemeId(themeId: com.example.ui.theme.UaoThemeId) = viewModelScope.launch {
        settingsStore.setThemeId(themeId.name, themeId.isDark)
    }

    fun setUiExperienceMode(mode: com.example.data.prefs.UiExperienceMode) = viewModelScope.launch {
        settingsStore.setUiExperienceMode(mode)
    }

    fun setAppExperienceTier(tier: com.example.data.prefs.AppExperienceTier) = viewModelScope.launch {
        settingsStore.setAppExperienceTier(tier)
    }

    fun setSimpleAiOptions(
        options: Set<com.example.data.prefs.SimpleAiQuickOption>,
        showBottomBar: Boolean = true
    ) = viewModelScope.launch {
        settingsStore.setSimpleAiOptions(options, showBottomBar)
    }

    fun setAnimatedIconsEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setAnimatedIconsEnabled(enabled)
    }

    fun setVariedIconColors(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setVariedIconColors(enabled)
    }

    fun setUiFontScale(scale: Float) = viewModelScope.launch {
        settingsStore.setUiFontScale(scale)
    }

    fun executeSimpleModeWorkflow(
        track: AudioTrackItem,
        proposal: SimpleModeProposal,
        onFinished: (ProcessOutcome) -> Unit = {}
    ) {
        runManagedJob("Mode Simple · IA Studio") {
            val outcome = repository.runPipeline(
                track = track,
                config = proposal.pipelineConfig,
                cleanParams = proposal.cleanParams,
                enhanceParams = proposal.enhanceParams,
                masterParams = proposal.masterParams,
                watermarkStrength = proposal.watermarkStrength,
                exportParams = proposal.exportParams,
                lowRamMode = preferences.value.lowRamMode,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, stage -> setProgress(p, stage) },
                chunkFramesOverride = resolvedChunkFrames()
            )
            refreshStorageUsage()
            _uiState.update {
                it.copy(
                    cleanParams = proposal.cleanParams,
                    enhanceParams = proposal.enhanceParams,
                    masterParams = proposal.masterParams,
                    exportParams = proposal.exportParams,
                    pipelineConfig = proposal.pipelineConfig,
                    latestOutcome = outcome,
                    latestAnalysis = outcome.afterAnalysis,
                    compareTrackAId = track.id,
                    snackbarMessage = outcome.summary
                )
            }
            onFinished(outcome)
        }
    }

    /**
     * One-tap Automatic High-Quality transformation for Simple Mode:
     * Analyzes real audio metrics, runs full non-destructive cleaning + enhance + mastering
     * to international loudness/true-peak standards, and writes a verified export copy.
     */
    fun runAutoInternationalQuality(
        track: AudioTrackItem,
        goalTarget: SimpleGoalTarget = SimpleGoalTarget.STREAMING,
        exportFormat: ExportFormat = ExportFormat.WAV_24,
        onFinished: (ProcessOutcome) -> Unit = {}
    ) {
        if (!exportFormat.supportedNatively) {
            _uiState.update { it.copy(errorMessage = "${exportFormat.label} n'est pas disponible nativement (${exportFormat.note}).") }
            return
        }
        runManagedJob("Auto HQ · ${goalTarget.label}") {
            val studioJob = com.example.core.jobs.StudioJobManager.enqueue(
                type = com.example.core.jobs.StudioJobType.MASTERING,
                title = track.displayName,
                fileLabel = track.displayName,
                engineName = "UAO Auto HQ",
                stepLabel = "1/4 · Analyse audio réelle…",
                initialProgress = 0.05f,
                onCancel = { cancelActiveJob() }
            )
            try {
                val chunkFrames = resolvedChunkFrames()
                setProgress(0.08f, "Analyse audio réelle (BS.1770-4)…")
                val measured = repository.analyzeTrack(
                    track = track,
                    lowRamMode = preferences.value.lowRamMode,
                    isCancelled = { cancelFlag.get() },
                    onProgress = { p ->
                        val scaled = (p * 0.25f).coerceIn(0f, 0.25f)
                        setProgress(scaled, "Analyse audio…")
                        com.example.core.jobs.StudioJobManager.updateProgress(
                            studioJob.id,
                            stepLabel = "Analyse BS.1770-4 / crêtes…",
                            progressFraction = scaled
                        )
                    },
                    chunkFramesOverride = chunkFrames
                )
                val proposal = SimpleModeEngine.buildAutoInternationalProposal(
                    track = track,
                    analysis = measured,
                    goalTarget = goalTarget,
                    exportFormat = exportFormat
                )
                val outcome = repository.runPipeline(
                    track = track,
                    config = proposal.pipelineConfig,
                    cleanParams = proposal.cleanParams,
                    enhanceParams = proposal.enhanceParams,
                    masterParams = proposal.masterParams,
                    watermarkStrength = proposal.watermarkStrength,
                    exportParams = proposal.exportParams,
                    lowRamMode = preferences.value.lowRamMode,
                    isCancelled = { cancelFlag.get() },
                    onProgress = { p, stage ->
                        val scaled = (0.25f + p * 0.75f).coerceIn(0.25f, 1f)
                        setProgress(scaled, stage)
                        com.example.core.jobs.StudioJobManager.updateProgress(
                            studioJob.id,
                            stepLabel = stage,
                            progressFraction = scaled
                        )
                    },
                    chunkFramesOverride = chunkFrames
                )
                com.example.core.jobs.StudioJobManager.complete(studioJob.id, "Master HQ terminé : ${outcome.outputName}")
                refreshStorageUsage()
                _uiState.update {
                    it.copy(
                        cleanParams = proposal.cleanParams,
                        enhanceParams = proposal.enhanceParams,
                        masterParams = proposal.masterParams,
                        exportParams = proposal.exportParams,
                        pipelineConfig = proposal.pipelineConfig,
                        latestOutcome = outcome,
                        latestAnalysis = outcome.afterAnalysis,
                        compareTrackAId = track.id,
                        snackbarMessage = "Auto HQ terminé (${goalTarget.label}) : ${outcome.outputName}"
                    )
                }
                onFinished(outcome)
            } catch (e: Exception) {
                com.example.core.jobs.StudioJobManager.fail(studioJob.id, e.message ?: "Échec Auto HQ")
                throw e
            }
        }
    }

    private fun resolvedChunkFrames(): Int {
        val prefs = preferences.value
        val hw = HardwareAdaptationEngine.assessDevice(repository.storage.appContext)
        val perf = PerformanceMode.entries.firstOrNull {
            it.name.equals(prefs.performanceMode, ignoreCase = true)
        } ?: PerformanceMode.AUTO
        val dspProf = DspPerformanceProfile.fromId(prefs.dspPerformanceProfile)
        return HardwareAdaptationEngine.resolveChunkFrames(
            profile = hw,
            performanceMode = perf,
            dspProfile = dspProf,
            manualChunkFrames = prefs.manualChunkFrames,
            lowRamMode = prefs.lowRamMode
        )
    }

    fun setDspPerformanceProfile(profile: DspPerformanceProfile) = viewModelScope.launch {
        settingsStore.setDspPerformanceProfile(profile.id)
    }

    fun setLowRamMode(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setLowRamMode(enabled)
    }

    fun setEcoPowerMode(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setEcoPowerMode(enabled)
        _uiState.update {
            it.copy(
                snackbarMessage = if (enabled) {
                    "Mode Éco Énergie activé (animations réduites, profil basse RAM)."
                } else {
                    "Mode Éco Énergie désactivé."
                }
            )
        }
    }

    fun exportPortableProfileJson(context: Context): String =
        PortableProfileManager.exportJson(
            context = context,
            prefs = preferences.value,
            artistProfiles = artistProfiles.value,
            allPresets = presets.value
        )

    fun importPortableProfileJson(context: Context, rawJson: String) = viewModelScope.launch {
        val result = withContext(Dispatchers.IO) {
            PortableProfileManager.importProfile(context, rawJson, settingsStore, repository)
        }
        result.onSuccess { msg ->
            _uiState.update { it.copy(snackbarMessage = msg) }
        }.onFailure { err ->
            _uiState.update {
                it.copy(errorMessage = err.message ?: "Échec d'import du profil portable JSON.")
            }
        }
    }

    fun setPlayerMode(mode: PlayerPresentationMode) = viewModelScope.launch {
        settingsStore.setPlayerMode(mode.name)
    }

    fun setFullscreenPlayerMode(mode: FullscreenPlayerMode) = viewModelScope.launch {
        settingsStore.setFullscreenPlayerMode(mode.name)
    }

    fun setMiniPlayerStyle(style: MiniPlayerStyle) = viewModelScope.launch {
        settingsStore.setMiniPlayerStyle(style.name)
    }

    fun saveFloatingButtonPosition(normX: Float, normY: Float) = viewModelScope.launch {
        settingsStore.saveFloatingButtonPosition(normX, normY)
    }

    fun setFloatingOverlayEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setFloatingOverlayEnabled(enabled)
    }

    fun setLiveFloatingButtonEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setLiveFloatingButtonEnabled(enabled)
    }

    fun saveLiveFloatingButtonPosition(normX: Float, normY: Float) = viewModelScope.launch {
        settingsStore.saveLiveFloatingButtonPosition(normX, normY)
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerController.setOption(option)
        val msg = when (option) {
            SleepTimerOption.OFF -> "Minuteur de sommeil désactivé."
            SleepTimerOption.END_OF_TRACK -> "Arrêt programmé à la fin du morceau."
            else -> "Minuteur de sommeil activé."
        }
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        audioPlayer.setVolume(clamped)
        viewModelScope.launch {
            settingsStore.setPlayerVolume(clamped)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        audioPlayer.setPlaybackSpeed(speed)
    }

    fun skipByDelta(deltaMs: Int) {
        audioPlayer.seekByDelta(deltaMs)
    }

    fun saveUnifiedOptions(
        themeId: com.example.ui.theme.UaoThemeId,
        experienceMode: com.example.data.prefs.UiExperienceMode,
        performanceMode: com.example.core.runtime.PerformanceMode,
        manualChunkFrames: Int,
        manualParallelWorkers: Int,
        manualMaxRamMb: Int,
        unloadIdleModels: Boolean,
        targetLufs: Float,
        ceilingDbtp: Float,
        autoCleanTempOnExit: Boolean,
        playerMode: PlayerPresentationMode,
        playerVolume: Float
    ) = viewModelScope.launch {
        settingsStore.setThemeId(themeId.name, themeId.isDark)
        settingsStore.setUiExperienceMode(experienceMode)
        settingsStore.setPerformanceSettings(
            modeName = performanceMode.name,
            manualChunkFrames = manualChunkFrames,
            manualParallelWorkers = manualParallelWorkers,
            manualMaxRamMb = manualMaxRamMb,
            unloadIdleModels = unloadIdleModels
        )
        settingsStore.setDefaultTargetLufs(targetLufs)
        settingsStore.setDefaultCeilingDbtp(ceilingDbtp)
        settingsStore.setAutoCleanTempOnExit(autoCleanTempOnExit)
        settingsStore.setPlayerMode(playerMode.name)
        settingsStore.setPlayerVolume(playerVolume)
        audioPlayer.setVolume(playerVolume)
        _uiState.update { it.copy(snackbarMessage = "Options enregistrées et appliquées.") }
    }

    fun saveExtendedOptions(
        defaultLibraryDisplayStyle: LibraryDisplayStyle,
        floatingMenuEnabled: Boolean,
        floatingPlayerDefaultVisible: Boolean,
        compactUiDensity: Boolean,
        showTelemetryBadges: Boolean,
        defaultExportFormat: ExportFormat,
        defaultExportBitDepth: Int,
        defaultExportSampleRate: Int,
        defaultDitherEnabled: Boolean,
        defaultMonoMakerHz: Float,
        defaultLoudnessMatchAb: Boolean,
        defaultPlaybackSpeed: Float,
        playerAutoPlayNext: Boolean
    ) = viewModelScope.launch {
        settingsStore.setExtendedOptions(
            defaultLibraryDisplayStyle = defaultLibraryDisplayStyle.name,
            floatingMenuEnabled = floatingMenuEnabled,
            floatingPlayerDefaultVisible = floatingPlayerDefaultVisible,
            compactUiDensity = compactUiDensity,
            showTelemetryBadges = showTelemetryBadges,
            defaultExportFormat = defaultExportFormat.name,
            defaultExportBitDepth = defaultExportBitDepth,
            defaultExportSampleRate = defaultExportSampleRate,
            defaultDitherEnabled = defaultDitherEnabled,
            defaultMonoMakerHz = defaultMonoMakerHz,
            defaultLoudnessMatchAb = defaultLoudnessMatchAb,
            defaultPlaybackSpeed = defaultPlaybackSpeed,
            playerAutoPlayNext = playerAutoPlayNext
        )
        audioPlayer.setPlaybackSpeed(defaultPlaybackSpeed)
        _uiState.update {
            it.copy(
                libraryDisplayStyle = defaultLibraryDisplayStyle,
                loudnessMatchAb = defaultLoudnessMatchAb,
                masterParams = it.masterParams.copy(
                    monoMakerHz = defaultMonoMakerHz,
                    outputBitDepth = defaultExportBitDepth
                ),
                exportParams = it.exportParams.copy(
                    format = defaultExportFormat,
                    sampleRate = defaultExportSampleRate,
                    dither = defaultDitherEnabled
                )
            )
        }
    }

    fun resetUnifiedOptionsToDefaults() = viewModelScope.launch {
        settingsStore.resetUnifiedDefaults()
        audioPlayer.setVolume(1.0f)
        audioPlayer.setPlaybackSpeed(1.0f)
        _uiState.update {
            it.copy(
                libraryDisplayStyle = LibraryDisplayStyle.DETAILS,
                loudnessMatchAb = true,
                snackbarMessage = "Options réinitialisées aux valeurs par défaut."
            )
        }
    }

    fun resetFloatingButtonPosition() = viewModelScope.launch {
        settingsStore.saveFloatingButtonPosition(0.96f, 0.72f)
        _uiState.update {
            it.copy(snackbarMessage = "Position du bouton flottant réinitialisée.")
        }
    }

    fun clearPlaybackCompatCache() = viewModelScope.launch(Dispatchers.IO) {
        val dir = File(repository.storage.appContext.cacheDir, "uao_playback_cache")
        var reclaimed = 0L
        if (dir.exists()) {
            dir.listFiles()?.forEach { f ->
                if (f.isFile) {
                    reclaimed += f.length()
                    f.delete()
                }
            }
        }
        _uiState.update {
            it.copy(snackbarMessage = "Cache lecture 16-bit purgé (${reclaimed / 1024} Ko libérés).")
        }
    }

    fun refreshStorageUsage() {
        _uiState.update { it.copy(storageUsage = repository.storage.storageUsageBytes()) }
    }

    private fun persistQueueSnapshot(state: UaoUiState = _uiState.value) {
        viewModelScope.launch {
            settingsStore.savePlayerQueue(
                queueTrackIds = state.queueTrackIds,
                currentIndex = state.queueCurrentIndex,
                repeatMode = state.repeatMode.name,
                shuffleEnabled = state.shuffleEnabled
            )
        }
    }

    private fun persistCurrentResumePosition() {
        val pb = audioPlayer.state.value
        val trackId = pb.activeTrackId ?: return
        val pos = pb.positionMs.coerceAtLeast(0)
        if (trackId == lastSavedTrackId && kotlin.math.abs(pos - lastSavedPosMs) < 2000) return
        lastSavedTrackId = trackId
        lastSavedPosMs = pos
        viewModelScope.launch {
            SmartPlaybackQueue.saveResumePosition(repository.storage.appContext, trackId, pos)
            settingsStore.saveLastPlayback(trackId, pos)
        }
    }

    fun playTrackWithQueue(
        track: AudioTrackItem,
        customQueueIds: List<Long>? = null,
        resumeIfSaved: Boolean = false
    ) {
        val all = tracks.value
        val nextQueue = when {
            !customQueueIds.isNullOrEmpty() -> customQueueIds
            _uiState.value.queueTrackIds.contains(track.id) -> _uiState.value.queueTrackIds
            all.isNotEmpty() -> all.map { it.id }
            else -> listOf(track.id)
        }
        val idx = nextQueue.indexOf(track.id).coerceAtLeast(0)
        val savedPos = if (resumeIfSaved) {
            SmartPlaybackQueue.loadResumePosition(repository.storage.appContext, track.id)
        } else 0
        _uiState.update {
            it.copy(
                selectedTrackId = track.id,
                queueTrackIds = nextQueue,
                queueCurrentIndex = idx
            )
        }
        persistQueueSnapshot()
        audioPlayer.play(
            filePath = track.filePath,
            label = track.displayName,
            slot = "A",
            seekToMs = savedPos,
            gainDb = 0f,
            trackId = track.id,
            artist = track.artist,
            album = track.album,
            artworkPath = null
        )
        viewModelScope.launch {
            settingsStore.saveLastPlayback(track.id, savedPos)
            repository.recordTrackPlayed(track.id)
            SmartPlaybackQueue.recordPlayback(repository.storage.appContext, track.id, track.displayName)
        }
    }

    fun resumeLastTrack() {
        viewModelScope.launch {
            val prefs = preferences.value
            val targetId = prefs.lastTrackId.takeIf { it > 0L }
                ?: _uiState.value.queueTrackIds.getOrNull(_uiState.value.queueCurrentIndex)
                ?: tracks.value.firstOrNull()?.id
                ?: return@launch
            val track = tracks.value.firstOrNull { it.id == targetId } ?: return@launch
            val resumeMs = if (prefs.lastTrackId == targetId) prefs.lastPositionMs
            else SmartPlaybackQueue.loadResumePosition(repository.storage.appContext, targetId)
            playTrackWithQueue(track, resumeIfSaved = resumeMs <= 0)
            if (resumeMs > 1000) audioPlayer.seekTo(resumeMs)
        }
    }

    fun playNextInQueue(track: AudioTrackItem) {
        val cur = _uiState.value.queueTrackIds.toMutableList()
        val curIdx = _uiState.value.queueCurrentIndex
        val existingIdx = cur.indexOf(track.id)
        if (existingIdx == curIdx && existingIdx >= 0) {
            _uiState.update { it.copy(snackbarMessage = "Déjà en cours de lecture : ${track.displayName}") }
            return
        }
        var adjustedCurrent = curIdx
        if (existingIdx >= 0) {
            cur.removeAt(existingIdx)
            if (existingIdx < adjustedCurrent) adjustedCurrent--
        }
        val insertAt = if (cur.isEmpty()) 0 else (adjustedCurrent + 1).coerceIn(0, cur.size)
        cur.add(insertAt, track.id)
        if (adjustedCurrent < 0) adjustedCurrent = 0
        _uiState.update {
            it.copy(
                queueTrackIds = cur,
                queueCurrentIndex = adjustedCurrent,
                snackbarMessage = "Lire ensuite : ${track.displayName}"
            )
        }
        persistQueueSnapshot()
    }

    fun addToQueue(track: AudioTrackItem) {
        val cur = _uiState.value.queueTrackIds.toMutableList()
        if (cur.contains(track.id)) {
            _uiState.update { it.copy(snackbarMessage = "Déjà dans la file : ${track.displayName}") }
            return
        }
        cur.add(track.id)
        val curIdx = if (_uiState.value.queueCurrentIndex < 0) 0 else _uiState.value.queueCurrentIndex
        _uiState.update {
            it.copy(
                queueTrackIds = cur,
                queueCurrentIndex = curIdx,
                snackbarMessage = "Ajouté à la file : ${track.displayName}"
            )
        }
        persistQueueSnapshot()
    }

    fun playQueueIndex(index: Int) {
        val q = _uiState.value.queueTrackIds
        val id = q.getOrNull(index) ?: return
        val track = tracks.value.firstOrNull { it.id == id } ?: return
        _uiState.update { it.copy(selectedTrackId = track.id, queueCurrentIndex = index) }
        persistQueueSnapshot()
        audioPlayer.play(
            filePath = track.filePath,
            label = track.displayName,
            slot = "A",
            seekToMs = 0,
            gainDb = 0f,
            trackId = track.id,
            artist = track.artist,
            album = track.album,
            artworkPath = null
        )
        viewModelScope.launch {
            settingsStore.saveLastPlayback(track.id, 0)
            repository.recordTrackPlayed(track.id)
            SmartPlaybackQueue.recordPlayback(repository.storage.appContext, track.id, track.displayName)
        }
    }

    fun skipNextInQueue() {
        val s = _uiState.value
        if (s.queueTrackIds.isEmpty()) return
        val nextIdx = SmartPlaybackQueue.nextIndex(
            SmartQueueState(
                queueTrackIds = s.queueTrackIds,
                currentIndex = s.queueCurrentIndex,
                repeatMode = s.repeatMode,
                shuffleEnabled = s.shuffleEnabled
            )
        )
        if (nextIdx >= 0) {
            playQueueIndex(nextIdx)
        } else {
            audioPlayer.stop()
        }
    }

    fun skipPreviousInQueue() {
        val s = _uiState.value
        if (s.queueTrackIds.isEmpty()) return
        // If more than 3 seconds into the track, restart current track like standard players
        if (audioPlayer.currentPositionMs() > 3000) {
            audioPlayer.seekTo(0)
            return
        }
        val prevIdx = SmartPlaybackQueue.previousIndex(
            SmartQueueState(
                queueTrackIds = s.queueTrackIds,
                currentIndex = s.queueCurrentIndex,
                repeatMode = s.repeatMode,
                shuffleEnabled = s.shuffleEnabled
            )
        )
        if (prevIdx >= 0) {
            playQueueIndex(prevIdx)
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val cur = _uiState.value.queueTrackIds.toMutableList()
        if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return
        val activeId = cur.getOrNull(_uiState.value.queueCurrentIndex)
        val moved = cur.removeAt(fromIndex)
        cur.add(toIndex, moved)
        val nextIdx = activeId?.let { cur.indexOf(it) } ?: _uiState.value.queueCurrentIndex
        _uiState.update { it.copy(queueTrackIds = cur, queueCurrentIndex = nextIdx) }
        persistQueueSnapshot()
    }

    fun removeFromQueue(index: Int) {
        val cur = _uiState.value.queueTrackIds.toMutableList()
        if (index !in cur.indices) return
        val removedId = cur.removeAt(index)
        val removedTitle = tracks.value.firstOrNull { it.id == removedId }?.displayName ?: "#$removedId"
        val curIdx = _uiState.value.queueCurrentIndex
        lastRemovedQueueItem = RemovedQueueSnapshot(removedId, index, curIdx, removedTitle)
        _queueUndoTitle.value = removedTitle
        val nextIdx = when {
            cur.isEmpty() -> -1
            index < curIdx -> curIdx - 1
            index == curIdx -> curIdx.coerceAtMost(cur.lastIndex)
            else -> curIdx
        }
        _uiState.update { it.copy(queueTrackIds = cur, queueCurrentIndex = nextIdx) }
        persistQueueSnapshot()
    }

    fun undoLastQueueRemove() {
        val snap = lastRemovedQueueItem ?: return
        lastRemovedQueueItem = null
        _queueUndoTitle.value = null
        val cur = _uiState.value.queueTrackIds.toMutableList()
        val insertAt = snap.index.coerceIn(0, cur.size)
        cur.add(insertAt, snap.trackId)
        val nextIdx = snap.previousCurrentIndex.coerceIn(-1, cur.lastIndex)
        _uiState.update { it.copy(queueTrackIds = cur, queueCurrentIndex = nextIdx) }
        persistQueueSnapshot()
    }

    fun dismissQueueUndoBanner() {
        lastRemovedQueueItem = null
        _queueUndoTitle.value = null
    }

    fun saveQueueAsPlaylist(name: String) = viewModelScope.launch {
        val cleanName = name.trim().ifBlank { "File d'attente" }
        val ids = _uiState.value.queueTrackIds
        if (ids.isEmpty()) return@launch
        val playlistId = repository.createPlaylist(cleanName)
        ids.forEach { tid -> repository.addTrackToPlaylist(playlistId, tid) }
        _uiState.update { it.copy(snackbarMessage = "Playlist créée : $cleanName (${ids.size} pistes)") }
    }

    fun toggleQueueShuffle() {
        _uiState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
        persistQueueSnapshot()
    }

    fun cycleQueueRepeatMode() {
        val next = SmartPlaybackQueue.cycleRepeatMode(_uiState.value.repeatMode)
        _uiState.update { it.copy(repeatMode = next) }
        audioPlayer.setLooping(next == RepeatMode.ONE)
        persistQueueSnapshot()
    }

    private fun handlePlaybackCompleted() {
        if (sleepTimerController.consumeEndOfTrackIfArmed()) {
            return
        }
        val s = _uiState.value
        if (s.repeatMode == RepeatMode.ONE) {
            val activeIdx = s.queueCurrentIndex
            if (activeIdx >= 0) playQueueIndex(activeIdx)
            return
        }
        if (preferences.value.playerAutoPlayNext && s.queueTrackIds.isNotEmpty()) {
            skipNextInQueue()
        }
    }

    fun playFile(path: String, label: String, slot: String = "A", gainDb: Float = 0f) {
        val matched = tracks.value.firstOrNull { it.filePath == path }
        if (matched != null && slot == "A") {
            playTrackWithQueue(matched)
        } else {
            audioPlayer.play(path, label, slot, seekToMs = 0, gainDb = gainDb)
        }
    }

    fun switchCompareSlot(slot: String, track: AudioTrackItem) {
        val cmp = _uiState.value.compareResult
        val gainDb = if (_uiState.value.loudnessMatchAb && cmp != null) {
            val gains = AudioComparator.loudnessMatchGainsDb(
                listOf(cmp.trackA.lufsIntegrated, cmp.trackB.lufsIntegrated, cmp.trackC?.lufsIntegrated)
            )
            when (slot) {
                "A" -> gains.getOrElse(0) { 0f }
                "B" -> gains.getOrElse(1) { 0f }
                "C" -> gains.getOrElse(2) { 0f }
                else -> 0f
            }
        } else 0f
        audioPlayer.switchSlot(slot, track.filePath, track.displayName, gainDb)
    }

    fun switchAb(pathA: String, labelA: String, pathB: String, labelB: String) {
        audioPlayer.switchAb(pathA, labelA, pathB, labelB)
    }

    fun toggleLoopPlayback() = cycleQueueRepeatMode()
    fun cyclePlaybackSpeed() = audioPlayer.cycleSpeed()
    fun togglePause() = audioPlayer.togglePause()
    fun seekPlayback(ms: Int) = audioPlayer.seekTo(ms)
    fun stopPlayback() = audioPlayer.stop()
    fun retryPlayback() = audioPlayer.retryLastPlay()

    fun setRegionLoop(startMs: Int?, endMs: Int?, enabled: Boolean) {
        audioPlayer.setRegionLoop(startMs, endMs, enabled)
    }

    fun clearRegionLoop() {
        audioPlayer.clearRegionLoop()
    }

    fun playRegion(
        path: String,
        label: String,
        startMs: Int,
        endMs: Int,
        loopEnabled: Boolean,
        slot: String = "A",
        trackId: Long? = null
    ) {
        val safeStart = startMs.coerceAtLeast(0)
        val safeEnd = endMs.coerceAtLeast(safeStart)
        val cur = audioPlayer.state.value
        val samePath = cur.activePath == path && cur.activeSlot == slot
        if (samePath && cur.durationMs > 0) {
            audioPlayer.setRegionLoop(safeStart, safeEnd, loopEnabled)
            audioPlayer.seekTo(safeStart)
            if (!cur.isPlaying) {
                audioPlayer.togglePause()
            }
        } else {
            audioPlayer.play(
                filePath = path,
                label = label,
                slot = slot,
                seekToMs = safeStart,
                trackId = trackId
            )
            audioPlayer.setRegionLoop(safeStart, safeEnd, loopEnabled)
        }
    }

    fun indexOutputFile(file: File, parentTrackId: Long?) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.registerOutputFile(file, parentTrackId)
                refreshStorageUsage()
            } catch (_: Exception) {
            }
        }
    }

    // --- V5.0 Intelligent Audio Autopilot, Contextual Auto & AI Companion ---
    private var autopilotControlRef = PauseControlState.RUNNING

    fun updateAutopilotPrefs(prefs: AutopilotPreferences) {
        _uiState.update { it.copy(autopilotPrefs = prefs) }
    }

    fun pauseAutopilot() {
        autopilotControlRef = PauseControlState.PAUSED
        _uiState.update { it.copy(autopilotControl = PauseControlState.PAUSED, snackbarMessage = "Pause requested — saving checkpoint after current stage…") }
    }

    fun cancelAutopilot() {
        autopilotControlRef = PauseControlState.CANCELED
        cancelActiveJob()
        _uiState.update { it.copy(autopilotControl = PauseControlState.CANCELED) }
    }

    fun resumeAutopilot() {
        val cp = _uiState.value.resumableCheckpoint ?: AutopilotJobStore.loadCheckpoint(repository.storage.tempDir)
        if (cp == null) {
            _uiState.update { it.copy(errorMessage = "No interrupted Autopilot checkpoint found.") }
            return
        }
        val track = tracks.value.firstOrNull { it.id == cp.trackId } ?: selectedTrack()
        if (track == null) {
            _uiState.update { it.copy(errorMessage = "Original track for checkpoint (${cp.trackName}) is missing from Library.") }
            return
        }
        val goal = AutopilotGoal.entries.firstOrNull { it.id == cp.goalId } ?: _uiState.value.autopilotPrefs.goal
        val prefs = _uiState.value.autopilotPrefs.copy(level = cp.automationLevel, goal = goal)
        runAutopilot(track, overridePrefs = prefs, resumeCheckpoint = cp)
    }

    fun runAutopilot(
        track: AudioTrackItem,
        overridePrefs: AutopilotPreferences? = null,
        resumeCheckpoint: AutopilotCheckpoint? = null,
        albumTargetLufs: Float? = null
    ) {
        val prefs = overridePrefs ?: _uiState.value.autopilotPrefs
        autopilotControlRef = PauseControlState.RUNNING
        _uiState.update {
            it.copy(
                autopilotPrefs = prefs,
                autopilotControl = PauseControlState.RUNNING,
                autopilotSteps = emptyList()
            )
        }
        runManagedJob("UAO Autopilot V5 (${prefs.goal.label})") {
            val result = AutopilotOrchestrator.runTrackAutopilot(
                repository = repository,
                track = track,
                prefs = prefs,
                allTracks = tracks.value,
                existingMetadata = _uiState.value.metadataDraft,
                hasExistingCover = _uiState.value.metadataDraft.artworkUri.isNotBlank(),
                availability = _uiState.value.engineAvailability,
                lowRamMode = preferences.value.lowRamMode,
                albumTargetLufs = albumTargetLufs,
                resumeCheckpoint = resumeCheckpoint,
                controlState = {
                    if (cancelFlag.get()) PauseControlState.CANCELED else autopilotControlRef
                },
                onStepUpdate = { steps, progress, stage ->
                    setProgress(progress, stage)
                    _uiState.update { st -> st.copy(autopilotSteps = steps) }
                }
            )
            val updatedCheckpoint = AutopilotJobStore.loadCheckpoint(repository.storage.tempDir)
            _uiState.update {
                it.copy(
                    latestDinResult = result,
                    dinHistory = (listOf(result.din) + it.dinHistory).take(25),
                    autopilotSteps = result.plan.steps,
                    resumableCheckpoint = updatedCheckpoint,
                    latestAnalysis = result.din.afterMetrics ?: result.din.beforeMetrics,
                    snackbarMessage = when (result.din.finalStatus) {
                        "COMPLETED_NO_OP" -> "Autopilot: Track clean — no processing needed (source preserved)."
                        "PAUSED" -> "Autopilot paused safely with checkpoint."
                        "NEEDS_VALIDATION" -> "Autopilot finished with validation warning — check DIN."
                        else -> "Autopilot ${result.din.finalStatus}: DIN ready."
                    }
                )
            }
        }
    }

    private var activeWorkId: java.util.UUID? = null
    private var bgWorkObserverJob: Job? = null

    fun scheduleBackgroundAutopilot(context: Context, track: AudioTrackItem) {
        val prefs = _uiState.value.autopilotPrefs
        val workId = UaoBackgroundWorkScheduler.enqueueAutopilot(context, track.id, prefs)
        activeWorkId = workId
        bgWorkObserverJob?.cancel()
        _uiState.update {
            it.copy(
                backgroundWorkRunning = true,
                backgroundWorkStatus = "Queued in WorkManager for ${track.displayName}…",
                snackbarMessage = "Background Autopilot scheduled (${track.displayName})"
            )
        }
        bgWorkObserverJob = viewModelScope.launch {
            UaoBackgroundWorkScheduler.observeWork(context, workId).collect { info ->
                if (info == null) return@collect
                when (info.state) {
                    androidx.work.WorkInfo.State.ENQUEUED -> _uiState.update {
                        it.copy(backgroundWorkRunning = true, backgroundWorkStatus = "Queued (WorkManager dataSync)")
                    }
                    androidx.work.WorkInfo.State.RUNNING -> {
                        val pct = info.progress.getInt(AutopilotWorker.KEY_PROGRESS, 0)
                        val stage = info.progress.getString(AutopilotWorker.KEY_STAGE).orEmpty()
                        _uiState.update {
                            it.copy(
                                backgroundWorkRunning = true,
                                backgroundWorkStatus = "Running $pct% · $stage"
                            )
                        }
                    }
                    androidx.work.WorkInfo.State.SUCCEEDED -> {
                        val status = info.outputData.getString(AutopilotWorker.KEY_FINAL_STATUS) ?: "COMPLETED"
                        val dinId = info.outputData.getString(AutopilotWorker.KEY_DIN_ID) ?: ""
                        _uiState.update {
                            it.copy(
                                backgroundWorkRunning = false,
                                backgroundWorkStatus = "Completed ($status · $dinId)",
                                snackbarMessage = "Background Autopilot $status ($dinId)"
                            )
                        }
                        refreshStorageUsage()
                    }
                    androidx.work.WorkInfo.State.FAILED,
                    androidx.work.WorkInfo.State.CANCELLED -> {
                        val err = info.outputData.getString(AutopilotWorker.KEY_ERROR).orEmpty()
                        _uiState.update {
                            it.copy(
                                backgroundWorkRunning = false,
                                backgroundWorkStatus = "${info.state.name}${if (err.isNotBlank()) ": $err" else ""}"
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    fun cancelBackgroundAutopilot(context: Context) {
        val id = activeWorkId ?: return
        UaoBackgroundWorkScheduler.cancelWork(context, id)
        _uiState.update {
            it.copy(backgroundWorkRunning = false, backgroundWorkStatus = "Canceled")
        }
    }

    fun askCompanion(query: String) {
        if (query.isBlank()) return
        val cp = _uiState.value.resumableCheckpoint ?: AutopilotJobStore.loadCheckpoint(repository.storage.tempDir)
        val resp = UaoAiCompanionEngine.parseAndRespond(
            rawQuery = query,
            activeTrack = selectedTrack(),
            latestDin = _uiState.value.latestDinResult?.din,
            hasResumableCheckpoint = cp != null
        )
        _uiState.update {
            it.copy(
                companionHistory = (it.companionHistory + resp).takeLast(12),
                resumableCheckpoint = cp
            )
        }
    }

    fun applyCompanionCommand(
        command: CompanionCommand,
        onNavigateCompare: () -> Unit = {}
    ) {
        val track = selectedTrack()
        when {
            command.resumeJob -> resumeAutopilot()
            command.openCompare -> {
                val outTrack = _uiState.value.latestDinResult?.finalOutputTrack
                if (track != null && outTrack != null) {
                    _uiState.update { it.copy(compareTrackAId = track.id, compareTrackBId = outTrack.id, loudnessMatchAb = true) }
                }
                onNavigateCompare()
            }
            command.runAlbumBatch -> runAlbumBatchAuto()
            command.autopilotPrefs != null -> {
                if (track == null) {
                    _uiState.update { it.copy(errorMessage = "Select or import an audio track in Library first.") }
                } else {
                    runAutopilot(track, overridePrefs = command.autopilotPrefs)
                }
            }
        }
    }

    /**
     * Applies a workflow calculated by Léa (100% offline, non-destructive).
     * Injects calculated DSP parameters into UI state and returns the target module to open.
     */
    fun applyLeaWorkflow(
        plan: LeaWorkflowPlan,
        onNavigateModule: (ModuleType) -> Unit = {}
    ) {
        val prev = _uiState.value
        aiActionUndoSnapshot = AiActionUndoSnapshot(
            cleanParams = prev.cleanParams,
            masterParams = prev.masterParams,
            enhanceParams = prev.enhanceParams,
            summary = "Workflow Léa · ${plan.title}"
        )
        _uiState.update { state ->
            state.copy(
                masterParams = plan.recommendedMasterParams ?: state.masterParams,
                cleanParams = plan.recommendedCleanParams ?: state.cleanParams,
                enhanceParams = plan.recommendedEnhanceParams ?: state.enhanceParams,
                exportParams = plan.recommendedExportParams ?: state.exportParams,
                canUndoAiAction = true,
                lastAppliedAiSummary = "Léa · ${plan.title} appliqué (${plan.summary})",
                snackbarMessage = "Workflow Léa appliqué : ${plan.title} (Annuler disponible)"
            )
        }
        onNavigateModule(plan.targetModule)
    }

    fun clearContextualAutoBanner() = _uiState.update { it.copy(contextualAutoBanner = null) }

    fun runContextualAutoForModule(module: ModuleType, track: AudioTrackItem?) {
        if (module == ModuleType.BATCH) {
            runAlbumBatchAuto()
            return
        }
        if (module == ModuleType.COMPARE) {
            val cmp = _uiState.value.compareResult
            if (cmp != null) {
                val s = ContextualAutoEngine.suggestForCompare(cmp)
                _uiState.update { it.copy(contextualAutoBanner = s, snackbarMessage = s.rationale) }
            } else {
                runCompare()
            }
            return
        }
        if (track == null) {
            _uiState.update { it.copy(errorMessage = "Select or import a track first.") }
            return
        }
        runManagedJob("Auto · ${module.shortTitle}") {
            setProgress(0.2f, "Analyzing ${track.displayName} for ${module.shortTitle}…")
            val cachedAnalysis = _uiState.value.latestAnalysis
            val analysis = if (cachedAnalysis != null && cachedAnalysis.filePath == track.filePath) {
                cachedAnalysis
            } else {
                repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false, chunkFramesOverride = resolvedChunkFrames())
            }
            val defaultProfile = artistProfiles.value.firstOrNull { it.isDefault } ?: artistProfiles.value.firstOrNull()
            val suggestion = when (module) {
                ModuleType.ANALYZE -> ContextualAutoEngine.suggestForAnalyze(track, analysis)
                ModuleType.CLEANING -> ContextualAutoEngine.suggestForCleaning(track, analysis)
                ModuleType.ENHANCE -> ContextualAutoEngine.suggestForEnhance(track, analysis)
                ModuleType.MASTER -> ContextualAutoEngine.suggestForMastering(track, analysis)
                ModuleType.METADATA -> ContextualAutoEngine.suggestForMetadata(track, _uiState.value.metadataDraft, defaultProfile)
                ModuleType.WATERMARK -> ContextualAutoEngine.suggestForWatermark(analysis, _uiState.value.exportParams.format)
                ModuleType.EXPORT -> ContextualAutoEngine.suggestForConvertOrExport(track)
                ModuleType.FINGERPRINT -> {
                    val (fp, fpFile) = repository.generateFingerprint(track, isCancelled = { cancelFlag.get() })
                    val dupes = tracks.value.filter { it.id != track.id && it.sha256 == track.sha256 }
                    _uiState.update { it.copy(latestFingerprint = fp, latestFingerprintFile = fpFile.absolutePath) }
                    ContextualAutoSuggestion(
                        module = ModuleType.FINGERPRINT,
                        title = "Auto Fingerprint Complete (${fp.compactCode})",
                        rationale = if (dupes.isEmpty()) "Signature saved (${fp.peakCount} peaks); no SHA-256 duplicates in library."
                        else "Duplicate(s) detected: ${dupes.joinToString { d -> d.displayName }}",
                        shouldProcess = true
                    )
                }
                else -> ContextualAutoEngine.suggestForAnalyze(track, analysis)
            }
            _uiState.update { state ->
                state.copy(
                    latestAnalysis = analysis,
                    contextualAutoBanner = suggestion,
                    cleanParams = suggestion.cleanParams ?: state.cleanParams,
                    enhanceParams = suggestion.enhanceParams ?: state.enhanceParams,
                    masterParams = suggestion.masterParams ?: state.masterParams,
                    exportParams = suggestion.exportParams ?: state.exportParams,
                    metadataDraft = suggestion.metadataDraft ?: state.metadataDraft,
                    watermarkStrength = suggestion.watermarkStrength ?: state.watermarkStrength,
                    snackbarMessage = suggestion.title
                )
            }
        }
    }

    fun runAlbumBatchAuto() {
        val ids = _uiState.value.selectedMultiIds
        val targetTracks = if (ids.isNotEmpty()) tracks.value.filter { it.id in ids } else tracks.value
        if (targetTracks.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Import or select tracks in Library first.") }
            return
        }
        runManagedJob("Album Batch Auto") {
            setProgress(0.15f, "Scanning ${targetTracks.size} track(s) for album coherence…")
            val plan = withContext(Dispatchers.IO) {
                ContextualAutoEngine.planAlbumBatchAuto(targetTracks)
            }
            val queue = plan.items.map { item ->
                BatchQueueItem(
                    trackId = item.track.id,
                    displayName = item.track.displayName,
                    status = if (item.isCleanNoOp) BatchItemStatus.COMPLETED else BatchItemStatus.PENDING,
                    progress = if (item.isCleanNoOp) 1f else 0f,
                    message = item.summary
                )
            }.toMutableList()
            _uiState.update {
                it.copy(
                    albumAutoPlan = plan,
                    batchQueue = queue.toList(),
                    snackbarMessage = plan.summary
                )
            }
            var ok = 0
            var failed = 0
            for (i in queue.indices) {
                if (cancelFlag.get()) break
                val itemPlan = plan.items[i]
                if (itemPlan.isCleanNoOp) continue
                queue[i] = queue[i].copy(status = BatchItemStatus.RUNNING, progress = 0.2f, message = "Autopilot executing…")
                _uiState.update { it.copy(batchQueue = queue.toList()) }
                setProgress(0.25f + (i.toFloat() / queue.size.coerceAtLeast(1)) * 0.7f, "Album track ${i + 1}/${queue.size}: ${itemPlan.track.displayName}")
                try {
                    val res = AutopilotOrchestrator.runTrackAutopilot(
                        repository = repository,
                        track = itemPlan.track,
                        prefs = _uiState.value.autopilotPrefs.copy(goal = AutopilotGoal.ALBUM_PREPARE),
                        allTracks = tracks.value,
                        availability = _uiState.value.engineAvailability,
                        lowRamMode = preferences.value.lowRamMode,
                        albumTargetLufs = plan.targetAlbumLufs,
                        controlState = { if (cancelFlag.get()) PauseControlState.CANCELED else PauseControlState.RUNNING }
                    )
                    val isFail = res.din.finalStatus == "FAILED"
                    if (isFail) failed++ else ok++
                    queue[i] = queue[i].copy(
                        status = when {
                            isFail -> BatchItemStatus.FAILED
                            res.din.finalStatus == "CANCELED" -> BatchItemStatus.CANCELED
                            else -> BatchItemStatus.COMPLETED
                        },
                        progress = 1f,
                        outputPath = res.finalOutputTrack?.filePath,
                        message = "DIN ${res.din.finalStatus} (${res.din.executedSteps.size} ran, ${res.din.skippedSteps.size} skipped)"
                    )
                    _uiState.update { it.copy(batchQueue = queue.toList(), latestDinResult = res) }
                } catch (ce: CancellationException) {
                    queue[i] = queue[i].copy(status = BatchItemStatus.CANCELED, message = "Annulé")
                    _uiState.update { it.copy(batchQueue = queue.toList()) }
                    throw ce
                } catch (e: Exception) {
                    failed++
                    queue[i] = queue[i].copy(
                        status = BatchItemStatus.FAILED,
                        progress = 1f,
                        message = "Erreur: ${e.message ?: "inconnue"}"
                    )
                    _uiState.update { it.copy(batchQueue = queue.toList()) }
                }
            }
            val summary = buildString {
                append("Album Auto terminé : $ok OK")
                if (failed > 0) append(", $failed échec(s)")
                if (plan.skippedCleanCount > 0) append(", ${plan.skippedCleanCount} propre(s) ignorée(s)")
            }
            _uiState.update { it.copy(snackbarMessage = summary) }
        }
    }

    // --- V7 DIN / Multi-IA / Forensic / External Lookup / Keystore Watermark ---
    fun setDinV7Mode(mode: DinControlMode) = _uiState.update { it.copy(dinControlMode = mode) }

    fun updateDinV7Options(
        commandText: String = _uiState.value.dinCommandText,
        enableMultiAi: Boolean = _uiState.value.dinEnableMultiAi,
        enableExternalLookup: Boolean = _uiState.value.dinEnableExternalLookup,
        enableWatermark: Boolean = _uiState.value.dinEnableWatermark,
        enableStemsAudit: Boolean = _uiState.value.dinEnableStemsAudit
    ) {
        _uiState.update {
            it.copy(
                dinCommandText = commandText,
                dinEnableMultiAi = enableMultiAi,
                dinEnableExternalLookup = enableExternalLookup,
                dinEnableWatermark = enableWatermark,
                dinEnableStemsAudit = enableStemsAudit
            )
        }
    }

    fun runDinV7Command(
        track: AudioTrackItem,
        approvedAssisted: Boolean = false,
        resumeCp: ProcessingCheckpoint? = null
    ) {
        val state = _uiState.value
        val appCtx = repository.storage.appContext
        val preferMfth = state.masterParams.useMfthReferenceChain
        val metaRecord = AudioMetadataRecord.fromDraft(state.metadataDraft)
        val req = DinWorkflowRequest(
            sourceFile = File(track.filePath),
            commandText = state.dinCommandText.ifBlank { DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE },
            mode = resumeCp?.mode ?: state.dinControlMode,
            goal = state.autopilotPrefs.goal,
            preferMfthReference = preferMfth,
            metadataOverride = metaRecord,
            enableMultiAiPlanning = state.dinEnableMultiAi,
            enableExternalLookup = state.dinEnableExternalLookup,
            enableMetadataWrite = true,
            enableWatermark = state.dinEnableWatermark,
            watermarkStrengthDb = state.watermarkStrength.gainDb,
            enableStemsAndInteropAudit = state.dinEnableStemsAudit
        )
        autopilotControlRef = PauseControlState.RUNNING
        runManagedJob("DIN V7 (${req.mode.label})") {
            val result = DINWorkflowEngine.runWorkflow(
                context = appCtx,
                storage = repository.storage,
                request = req,
                resumeCheckpoint = resumeCp,
                planApprovedInAssistedMode = approvedAssisted,
                controlState = {
                    if (cancelFlag.get()) PauseControlState.CANCELED else autopilotControlRef
                },
                onProgress = { prog ->
                    setProgress(prog.progress, "${prog.stage.label}: ${prog.message}")
                }
            )
            val persistWarnings = mutableListOf<String>()
            result.canonicalMasterFile?.takeIf { it.exists() }?.let { masterFile ->
                try {
                    repository.registerOutputFile(masterFile, track.id)
                } catch (e: Exception) {
                    persistWarnings.add("index master: ${e.message ?: "erreur"}")
                }
            }
            (result.fingerprintAfter ?: result.fingerprintBefore)?.let { fp ->
                try {
                    repository.saveV7FingerprintHistory(fp)
                } catch (e: Exception) {
                    persistWarnings.add("historique empreinte: ${e.message ?: "erreur"}")
                }
            }
            val auditReport = AudioAuditReportGenerator.buildComprehensiveReport(appCtx, result)
            val bundle = withContext(Dispatchers.IO) {
                AudioAuditReportGenerator.exportAllFormats(auditReport, repository.storage)
            }
            try {
                repository.saveV7AuditReport(
                    report = auditReport,
                    jobId = result.jobId,
                    bundle = bundle,
                    canonicalMasterPath = result.canonicalMasterFile?.absolutePath.orEmpty(),
                    canonicalMasterSha256 = result.canonicalMasterSha256
                )
            } catch (e: Exception) {
                persistWarnings.add("audit DB: ${e.message ?: "erreur"}")
            }
            val nextCp = ProcessingCheckpointStore.load(repository.storage.tempDir)
            val warnSuffix = if (persistWarnings.isNotEmpty()) " (⚠ ${persistWarnings.joinToString(", ")})" else ""
            _uiState.update {
                it.copy(
                    dinWorkflowResult = result,
                    comprehensiveAuditReport = auditReport,
                    comprehensiveAuditBundle = bundle,
                    resumableV7Checkpoint = nextCp,
                    latestForensicReport = result.forensicReport,
                    latestExternalMergePlan = result.mergePlan ?: it.latestExternalMergePlan,
                    latestWatermarkOutcome = result.watermarkOutcome ?: it.latestWatermarkOutcome,
                    latestAnalysis = result.masteringResult?.afterMetrics ?: result.forensicReport.baseAnalysis,
                    snackbarMessage = when (result.finalStatus) {
                        "PAUSED_AWAITING_APPROVAL" -> "DIN V7 Assisté: plan prêt — approuvez pour écrire le Master FLAC 24b/48kHz."
                        "PAUSED" -> "DIN V7 mis en pause avec checkpoint atomique."
                        "COMPLETED" -> "DIN V7 terminé · Audit 20 sections prêt (${result.canonicalMasterFile?.name ?: "OK"})$warnSuffix"
                        else -> "DIN V7 terminé (${result.finalStatus})$warnSuffix"
                    }
                )
            }
        }
    }

    fun approveAndResumeDinV7() {
        val cp = _uiState.value.resumableV7Checkpoint
            ?: ProcessingCheckpointStore.load(repository.storage.tempDir)
        if (cp == null) {
            _uiState.update { it.copy(errorMessage = "Aucun checkpoint DIN V7 disponible.") }
            return
        }
        val track = tracks.value.firstOrNull { it.filePath == cp.sourceFilePath }
            ?: selectedTrack()
            ?: run {
                _uiState.update { it.copy(errorMessage = "Fichier source introuvable pour reprise DIN V7.") }
                return
            }
        runDinV7Command(track = track, approvedAssisted = true, resumeCp = cp)
    }

    fun lookupExternalMetadataV7(track: AudioTrackItem) {
        val appCtx = repository.storage.appContext
        val draft = _uiState.value.metadataDraft
        val consent = AIProviderManager.getConsentState(appCtx)
        if (!consent.allowMusicBrainzLookup && !consent.allowAcoustIdLookup) {
            _uiState.update {
                it.copy(
                    externalLookupDiagnostic = "Recherche externe bloquée : activez le consentement MusicBrainz ou AcoustID dans AI Provider & Keystore Vault.",
                    errorMessage = "Consentement requis dans AI Provider & Keystore Vault pour interroger MusicBrainz / AcoustID."
                )
            }
            return
        }
        runManagedJob("06 · Identification MusicBrainz / AcoustID") {
            setProgress(0.3f, "Consultation open metadata…")
            val queryTitle = draft.title.ifBlank { PathSecurity.sanitizeBaseName(track.displayName) }
            val queryArtist = draft.artist
            val queryAlbum = draft.album
            val mbResult = if (consent.allowMusicBrainzLookup) {
                MusicBrainzClient.searchRecordings(
                    context = appCtx,
                    title = queryTitle,
                    artist = queryArtist,
                    album = queryAlbum
                )
            } else null

            val firstMatch = mbResult?.matches?.firstOrNull()
            val mergePlan = firstMatch?.let {
                MetadataMergePlanner.planSafeMerge(
                    local = AudioMetadataRecord.fromDraft(draft),
                    external = it,
                    overwriteConfirmedLocalFields = false
                )
            }
            val diag = mbResult?.diagnosticMessage ?: "MusicBrainz désactivé par consentement."
            _uiState.update {
                it.copy(
                    latestExternalMergePlan = mergePlan,
                    externalLookupDiagnostic = diag,
                    snackbarMessage = if (firstMatch != null) {
                        "Correspondance trouvée: ${firstMatch.title} — ${firstMatch.artist} (${mergePlan?.diffs?.size ?: 0} champ(s) proposé(s))"
                    } else diag
                )
            }
        }
    }

    fun applySafeMergedTagsV7(track: AudioTrackItem) {
        val plan = _uiState.value.latestExternalMergePlan
        val record = plan?.proposedRecord ?: AudioMetadataRecord.fromDraft(_uiState.value.metadataDraft)
        runManagedJob("06 · Écriture métadonnées multi-conteneurs") {
            val src = File(track.filePath)
            val ext = src.extension.ifBlank { "wav" }.lowercase()
            val base = PathSecurity.sanitizeBaseName(track.displayName)
            val outFile = repository.storage.createUniqueOutputFile("${base}_tagged_v7.$ext")
            setProgress(0.5f, "Écriture atomique & relecture de vérification…")
            val verification = withContext(Dispatchers.IO) {
                AudioMetadataEngine.writeMetadataCopy(src, outFile, record)
            }
            val indexed = repository.registerOutputFile(verification.outputFile, track.id)
            _uiState.update {
                it.copy(
                    metadataDraft = verification.readBackInventory.normalized.toDraft(),
                    snackbarMessage = "Copie taggée & relue: ${indexed.displayName} (vérifié=${verification.verified})"
                )
            }
        }
    }

    fun embedAndVerifyWatermarkV7(
        track: AudioTrackItem,
        ownerLabel: String,
        strengthDb: Double,
        runRobustness: Boolean = false
    ) {
        val appCtx = repository.storage.appContext
        runManagedJob("08 · Watermark Keystore V7") {
            setProgress(0.25f, "Préparation & scellement Keystore HMAC…")
            val src = File(track.filePath)
            val base = PathSecurity.sanitizeBaseName(track.displayName)
            val outWav = repository.storage.createUniqueOutputFile("${base}_wm_v7.wav")
            val outcome = withContext(Dispatchers.IO) {
                val decWav = if (WavCodec.isWavFile(src)) src
                else repository.storage.createTempFile("wm7_in", "wav").also { tmp ->
                    MediaDecoder.decodeToTempWav(src, tmp) { cancelFlag.get() }
                }
                try {
                    val protId = WatermarkEngine.buildProtectionId(ownerLabel, track.sha256)
                    WatermarkEngine.embedAndVerifyWav(
                        context = appCtx,
                        sourceWav = decWav,
                        outputWav = outWav,
                        spec = WatermarkProtectionSpec(
                            protectionId = protId,
                            ownerLabel = ownerLabel.ifBlank { "MFTH Studio" },
                            mfthProfileId = "MFTH-STUDIO",
                            trackIdentifier = track.sha256.take(16),
                            strengthDb = strengthDb
                        ),
                        tempDir = repository.storage.tempDir,
                        runRobustnessSuite = runRobustness,
                        isCancelled = { cancelFlag.get() }
                    )
                } finally {
                    if (decWav.canonicalPath != src.canonicalPath && decWav.exists()) decWav.delete()
                }
            }
            repository.registerOutputFile(outcome.outputWav, track.id)
            _uiState.update {
                it.copy(
                    latestWatermarkOutcome = outcome,
                    latestWatermark = outcome.detectResult,
                    snackbarMessage = outcome.auditMessage
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cancelFlag.set(true)
        currentJob?.cancel()
        aiJob?.cancel()
        positionPollerJob?.cancel()
        metadataJob?.cancel()
        audioPlayer.stop()
        if (preferences.value.autoCleanTempOnExit) {
            runCatching { repository.storage.clearTemp() }
        }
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
