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
import com.example.core.models.*
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState
import com.example.core.playback.RepeatMode
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.core.playback.UaoPlaybackService
import com.example.core.reports.AudioAuditReportGenerator
import com.example.core.reports.AuditExportBundle
import com.example.core.reports.ComprehensiveAuditReport
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.security.PathSecurity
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
    val stepIndex: Int = 0,
    val totalSteps: Int = 0,
    val pausable: Boolean = false,
    val paused: Boolean = false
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
    val activeJob: ActiveJobState = ActiveJobState(),
    val activeWorkflowSession: UnifiedWorkflowSession? = null,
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

    private var currentJob: Job? = null
    private var aiJob: Job? = null
    private var playlistTracksJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)
    private var pendingAction: (() -> Unit)? = null
    private var aiActionUndoSnapshot: AiActionUndoSnapshot? = null

    init {
        audioPlayer.onTrackCompleted = { handlePlaybackCompleted() }
        UaoPlaybackService.onNextCallback = { skipNextInQueue() }
        UaoPlaybackService.onPrevCallback = { skipPreviousInQueue() }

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

    fun updateCleanParams(params: CleanParams) = _uiState.update { it.copy(cleanParams = params) }
    fun updateMasterParams(params: MasterParams) = _uiState.update { it.copy(masterParams = params) }
    fun updateEnhanceParams(params: EnhanceParams) = _uiState.update { it.copy(enhanceParams = params) }
    fun updateExportParams(params: ExportParams) = _uiState.update { it.copy(exportParams = params) }
    fun updateMetadataDraft(draft: MetadataDraft) = _uiState.update { it.copy(metadataDraft = draft) }
    fun updatePipelineConfig(config: PipelineConfig) = _uiState.update { it.copy(pipelineConfig = config) }
    fun updateWatermarkStrength(strength: WatermarkStrength) = _uiState.update { it.copy(watermarkStrength = strength) }
    fun setBatchModule(module: ModuleType) = _uiState.update { it.copy(batchModule = module) }
    fun setCompareA(id: Long) = _uiState.update { it.copy(compareTrackAId = id) }
    fun setCompareB(id: Long) = _uiState.update { it.copy(compareTrackBId = id) }
    fun setCompareC(id: Long?) = _uiState.update { it.copy(compareTrackCId = id) }
    fun toggleLoudnessMatchAb() = _uiState.update { it.copy(loudnessMatchAb = !it.loudnessMatchAb) }

    fun applyEnhanceProfile(profile: EnhanceProfile) = _uiState.update {
        it.copy(
            enhanceParams = it.enhanceParams.copy(
                profileName = profile.label,
                warmthDb = profile.warmthDb,
                presenceDb = profile.presenceDb,
                clarityDb = profile.clarityDb,
                exciterAmount = profile.exciter,
                transientPunch = profile.transientPunch,
                stereoWidth = profile.stereoWidth
            )
        )
    }

    fun applyPlatformTarget(target: MasteringPlatformTarget) = _uiState.update {
        it.copy(
            masterParams = it.masterParams.copy(
                presetName = "Target · ${target.label}",
                targetLufs = target.targetLufs,
                ceilingDbtp = target.ceilingDbtp
            )
        )
    }

    fun applyCustomPlatformTarget(label: String, targetLufs: Float, ceilingDbtp: Float) = _uiState.update {
        it.copy(
            masterParams = it.masterParams.copy(
                presetName = "Cible · $label",
                targetLufs = targetLufs,
                ceilingDbtp = ceilingDbtp
            ),
            snackbarMessage = "Cible Mastering appliquée : $label ($targetLufs LUFS / $ceilingDbtp dBTP)"
        )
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
                saveReport = false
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
                snackbarMessage = "Action appliquée : ${patch.summary}"
            )
        }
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
                snackbarMessage = "${actions.size} action(s) appliquée(s) — lancez Master/Clean ou Prévisualiser."
            )
        }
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

    fun pauseOrResumeActiveJob() {
        val job = _uiState.value.activeJob
        if (!job.running || !job.pausable) return
        if (job.paused) {
            autopilotControlRef = PauseControlState.RUNNING
            _uiState.update {
                it.copy(
                    autopilotControl = PauseControlState.RUNNING,
                    activeJob = it.activeJob.copy(paused = false),
                    snackbarMessage = "Reprise du traitement…"
                )
            }
        } else {
            pauseAutopilot()
        }
    }

    private fun runManagedJob(
        title: String,
        pausable: Boolean = false,
        totalSteps: Int = 0,
        block: suspend () -> Unit
    ) {
        if (_uiState.value.activeJob.running) {
            _uiState.update { it.copy(errorMessage = "Another audio job is currently running.") }
            return
        }
        cancelFlag.set(false)
        val started = System.currentTimeMillis()
        val thermal = runCatching { DeviceThermalMonitor.refresh(repository.storage.appContext) }.getOrNull()
        _uiState.update {
            it.copy(
                activeJob = ActiveJobState(
                    running = true,
                    moduleTitle = title,
                    stage = "Initializing…",
                    progress = 0.02f,
                    startedAtMs = started,
                    stepIndex = if (totalSteps > 0) 1 else 0,
                    totalSteps = totalSteps,
                    pausable = pausable,
                    paused = false
                ),
                thermalSnapshot = thermal ?: it.thermalSnapshot,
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

    private fun setProgress(
        p: Float,
        stage: String,
        stepIndex: Int? = null,
        totalSteps: Int? = null
    ) {
        _uiState.update {
            it.copy(
                activeJob = it.activeJob.copy(
                    progress = p.coerceIn(0f, 1f),
                    stage = stage,
                    stepIndex = stepIndex ?: it.activeJob.stepIndex,
                    totalSteps = totalSteps ?: it.activeJob.totalSteps
                )
            )
        }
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
                    latestForensicReport = null,
                    snackbarMessage = "Analysis saved — LUFS ${"%.1f".format(result.lufsIntegrated)}, Peak ${"%.1f".format(result.samplePeakDbfs)} dBFS"
                )
            }
        }
    }

    fun runForensicAnalysis(trackOverride: AudioTrackItem? = null) {
        val track = trackOverride ?: selectedTrack() ?: run {
            _uiState.update { it.copy(errorMessage = "Sélectionnez un fichier audio pour le scan forensique.") }
            return
        }
        runManagedJob("Scan Forensique · ${track.displayName}") {
            setProgress(0.2f, "Inspection conteneur & bruit / 50-60 Hz…")
            val report = withContext(Dispatchers.IO) {
                com.example.core.analysis.AudioAnalysisEngine.analyzeFile(
                    sourceFile = File(track.filePath),
                    tempDir = repository.storage.tempDir,
                    isCancelled = { cancelFlag.get() }
                )
            }
            _uiState.update {
                it.copy(
                    selectedTrackId = track.id,
                    latestAnalysis = report.baseAnalysis,
                    latestForensicReport = report,
                    snackbarMessage = "Scan forensique terminé · Bruit ${"%.1f".format(report.metrics.noiseFloorDbfs)} dBFS"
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
        val trackC = _uiState.value.compareTrackCId?.let { cid -> list.firstOrNull { it.id == cid } }
        if (trackA == null || trackB == null) {
            _uiState.update { it.copy(errorMessage = "Select at least two audio files (A and B) to compare.") }
            return
        }
        runManagedJob("05 · Compare A/B${if (trackC != null) "/C" else ""}") {
            setProgress(0.12f, "Analyzing File A…")
            val resA = repository.analyzeTrack(trackA, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
            setProgress(0.45f, "Analyzing File B…")
            val resB = repository.analyzeTrack(trackB, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
            val resC = if (trackC != null) {
                setProgress(0.75f, "Analyzing File C…")
                repository.analyzeTrack(trackC, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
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
                onProgress = { p, stage -> setProgress(p, stage) }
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
                com.example.core.batch.BatchExecutionManager.saveCheckpoint(repository.storage.tempDir, module, mutable)
            }
            if (!cancelFlag.get() && failed == 0) {
                com.example.core.batch.BatchExecutionManager.clearCheckpoint(repository.storage.tempDir)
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
                    val p = CleanParams(
                        removeDcOffset = j.optBoolean("removeDcOffset", true),
                        highPassEnabled = j.optBoolean("highPassEnabled", true),
                        highPassHz = j.optDouble("highPassHz", 35.0).toFloat(),
                        deHumEnabled = j.optBoolean("deHumEnabled", false),
                        deHumHz = j.optInt("deHumHz", 50),
                        deClipEnabled = j.optBoolean("deClipEnabled", false),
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

    fun duplicatePreset(preset: com.example.data.db.PresetEntity) {
        viewModelScope.launch {
            repository.saveCustomPreset(
                name = "${preset.name} (Copie)",
                moduleId = preset.moduleId,
                description = preset.description,
                json = preset.parametersJson
            )
            _uiState.update { it.copy(snackbarMessage = "Preset dupliqué : ${preset.name}") }
        }
    }

    fun applyCuratedTemplate(tpl: com.example.core.models.CuratedPresetTemplate) {
        applyPreset(
            com.example.data.db.PresetEntity(
                id = 0L,
                name = tpl.name,
                moduleId = tpl.module.id,
                description = tpl.description,
                parametersJson = tpl.parametersJson,
                isBuiltIn = true,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun cloneCuratedTemplateToCustom(tpl: com.example.core.models.CuratedPresetTemplate) {
        viewModelScope.launch {
            repository.saveCustomPreset(
                name = tpl.name,
                moduleId = tpl.module.id,
                description = tpl.description,
                json = tpl.parametersJson
            )
            _uiState.update { it.copy(snackbarMessage = "Modèle ajouté aux presets : ${tpl.name}") }
        }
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
                onProgress = { p, stage -> setProgress(p, stage) }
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

    fun setLowRamMode(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setLowRamMode(enabled)
    }

    fun setPlayerMode(mode: PlayerPresentationMode) = viewModelScope.launch {
        settingsStore.setPlayerMode(mode.name)
    }

    fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        audioPlayer.setVolume(clamped)
        viewModelScope.launch {
            settingsStore.setPlayerVolume(clamped)
        }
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

    fun playTrackWithQueue(track: AudioTrackItem, customQueueIds: List<Long>? = null) {
        val all = tracks.value
        val nextQueue = when {
            !customQueueIds.isNullOrEmpty() -> customQueueIds
            _uiState.value.queueTrackIds.contains(track.id) -> _uiState.value.queueTrackIds
            all.isNotEmpty() -> all.map { it.id }
            else -> listOf(track.id)
        }
        val idx = nextQueue.indexOf(track.id).coerceAtLeast(0)
        _uiState.update {
            it.copy(
                selectedTrackId = track.id,
                queueTrackIds = nextQueue,
                queueCurrentIndex = idx
            )
        }
        persistQueueSnapshot()
        audioPlayer.play(track.filePath, track.displayName, "A", seekToMs = 0, gainDb = 0f)
        viewModelScope.launch {
            repository.recordTrackPlayed(track.id)
            SmartPlaybackQueue.recordPlayback(repository.storage.appContext, track.id, track.displayName)
        }
    }

    fun playQueueIndex(index: Int) {
        val q = _uiState.value.queueTrackIds
        val id = q.getOrNull(index) ?: return
        val track = tracks.value.firstOrNull { it.id == id } ?: return
        _uiState.update { it.copy(selectedTrackId = track.id, queueCurrentIndex = index) }
        persistQueueSnapshot()
        audioPlayer.play(track.filePath, track.displayName, "A", seekToMs = 0, gainDb = 0f)
        viewModelScope.launch {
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
        cur.removeAt(index)
        val curIdx = _uiState.value.queueCurrentIndex
        val nextIdx = when {
            cur.isEmpty() -> -1
            index < curIdx -> curIdx - 1
            index == curIdx -> curIdx.coerceAtMost(cur.lastIndex)
            else -> curIdx
        }
        _uiState.update { it.copy(queueTrackIds = cur, queueCurrentIndex = nextIdx) }
        persistQueueSnapshot()
    }

    fun toggleQueueShuffle() {
        _uiState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
        persistQueueSnapshot()
    }

    fun cycleQueueRepeatMode() {
        val next = SmartPlaybackQueue.cycleRepeatMode(_uiState.value.repeatMode)
        _uiState.update { it.copy(repeatMode = next) }
        if (next == RepeatMode.ONE != audioPlayer.state.value.isLooping) {
            audioPlayer.toggleLoop()
        }
        persistQueueSnapshot()
    }

    private fun handlePlaybackCompleted() {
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
        _uiState.update {
            it.copy(
                autopilotControl = PauseControlState.PAUSED,
                activeJob = it.activeJob.copy(paused = true),
                snackbarMessage = "Pause requested — saving checkpoint after current stage…"
            )
        }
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
        runManagedJob("UAO Autopilot V5 (${prefs.goal.label})", pausable = true) {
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
                    val done = steps.count {
                        it.status == AutopilotStepStatus.COMPLETED || it.status == AutopilotStepStatus.SKIPPED
                    }
                    val total = steps.size
                    setProgress(
                        progress,
                        stage,
                        stepIndex = if (total > 0) (done + 1).coerceAtMost(total) else 0,
                        totalSteps = total
                    )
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
        _uiState.update { state ->
            state.copy(
                masterParams = plan.recommendedMasterParams ?: state.masterParams,
                cleanParams = plan.recommendedCleanParams ?: state.cleanParams,
                enhanceParams = plan.recommendedEnhanceParams ?: state.enhanceParams,
                exportParams = plan.recommendedExportParams ?: state.exportParams,
                lastAppliedAiSummary = "Léa · ${plan.title} appliqué (${plan.summary})",
                snackbarMessage = "Workflow Léa appliqué : ${plan.title} (original préservé)"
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
            val analysis = if (_uiState.value.latestAnalysis?.filePath == track.filePath) {
                _uiState.value.latestAnalysis!!
            } else {
                repository.analyzeTrack(track, lowRamMode = preferences.value.lowRamMode, isCancelled = { cancelFlag.get() }, saveReport = false)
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
            for (i in queue.indices) {
                if (cancelFlag.get()) break
                val itemPlan = plan.items[i]
                if (itemPlan.isCleanNoOp) continue
                queue[i] = queue[i].copy(status = BatchItemStatus.RUNNING, progress = 0.2f, message = "Autopilot executing…")
                _uiState.update { it.copy(batchQueue = queue.toList()) }
                setProgress(0.25f + (i.toFloat() / queue.size.coerceAtLeast(1)) * 0.7f, "Album track ${i + 1}/${queue.size}: ${itemPlan.track.displayName}")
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
                ok++
                queue[i] = queue[i].copy(
                    status = BatchItemStatus.COMPLETED,
                    progress = 1f,
                    outputPath = res.finalOutputTrack?.filePath,
                    message = "DIN ${res.din.finalStatus} (${res.din.executedSteps.size} ran, ${res.din.skippedSteps.size} skipped)"
                )
                _uiState.update { it.copy(batchQueue = queue.toList(), latestDinResult = res) }
            }
            _uiState.update { it.copy(snackbarMessage = "Album Auto done: $ok processed, ${plan.skippedCleanCount} clean track(s) skipped.") }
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
        runManagedJob(
            title = "DIN V7 (${req.mode.label})",
            pausable = true,
            totalSteps = DinWorkflowStage.entries.size
        ) {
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
                    setProgress(
                        prog.progress,
                        "${prog.stage.label}: ${prog.message}",
                        stepIndex = prog.stage.ordinal + 1,
                        totalSteps = DinWorkflowStage.entries.size
                    )
                }
            )
            result.canonicalMasterFile?.takeIf { it.exists() }?.let { masterFile ->
                try {
                    repository.registerOutputFile(masterFile, track.id)
                } catch (_: Exception) {
                }
            }
            (result.fingerprintAfter ?: result.fingerprintBefore)?.let { fp ->
                try {
                    repository.saveV7FingerprintHistory(fp)
                } catch (_: Exception) {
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
            } catch (_: Exception) {
            }
            val nextCp = ProcessingCheckpointStore.load(repository.storage.tempDir)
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
                        "COMPLETED" -> "DIN V7 terminé · Audit 20 sections prêt (${result.canonicalMasterFile?.name ?: "OK"})."
                        else -> "DIN V7 terminé (${result.finalStatus})."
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
