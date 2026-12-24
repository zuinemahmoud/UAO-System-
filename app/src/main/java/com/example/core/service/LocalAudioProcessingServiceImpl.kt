package com.example.core.service

import com.example.core.architecture.*
import com.example.core.audio.MediaDecoder
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.AudioConverter
import com.example.core.dsp.AudioEnhancer
import com.example.core.dsp.UaoV9MasteringEngine
import com.example.core.models.*
import com.example.core.qa.AudioQualityVerifier
import com.example.core.qa.QualityCheckReport
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Default offline-first module adapters wrapping UAO's verified on-device DSP engines.
 */
object DefaultUaoModules {

    fun createRegistry(): UaoModuleRegistry = UaoModuleRegistry(
        analyzer = object : AudioAnalysisModule {
            override val moduleId = "uao.dsp.analyzer"
            override val displayName = "UAO Audio Analyzer"
            override fun analyze(
                inputFile: File,
                tempDir: File,
                chunkFrames: Int,
                isCancelled: () -> Boolean,
                onProgress: (Float) -> Unit
            ): AnalysisResult {
                val wav = MediaDecoder.ensureWavInput(inputFile, tempDir, isCancelled)
                val decoded = wav.absolutePath != inputFile.absolutePath
                return try {
                    AudioAnalyzer.analyzeWav(
                        wavFile = wav,
                        originalFile = inputFile,
                        isLossyDecoded = decoded,
                        chunkFrames = chunkFrames,
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                } finally {
                    if (decoded) wav.delete()
                }
            }
        },
        cleaner = object : AudioCleaningModule {
            override val moduleId = "uao.dsp.cleaner"
            override val displayName = "UAO Streaming Cleaner"
            override fun clean(
                inputWav: File,
                outputWav: File,
                params: CleanParams,
                preMeasuredDc: Double,
                isCancelled: () -> Boolean,
                onProgress: (Float) -> Unit
            ) {
                AudioCleaner.cleanWav(
                    inputWav = inputWav,
                    outputWav = outputWav,
                    params = params,
                    preMeasuredDc = preMeasuredDc,
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
            }
        },
        mastering = object : AudioMasteringModule {
            override val moduleId = "uao.dsp.mastering.v9"
            override val displayName = UaoV9MasteringEngine.ENGINE_ID
            override fun master(
                inputWav: File,
                tempMidWav: File,
                outputWav: File,
                params: MasterParams,
                preMeasuredDc: Double,
                preMeasuredSpectrumDb: List<Double>?,
                isCancelled: () -> Boolean,
                onProgress: (Float, String) -> Unit
            ) {
                UaoV9MasteringEngine.masterWav(
                    inputWav = inputWav,
                    tempMidWav = tempMidWav,
                    outputWav = outputWav,
                    params = params,
                    preMeasuredDc = preMeasuredDc,
                    preMeasuredSpectrumDb = preMeasuredSpectrumDb,
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
            }
        },
        enhancer = object : AudioEnhancingModule {
            override val moduleId = "uao.dsp.enhancer"
            override val displayName = "UAO Audio Enhancer"
            override fun enhance(
                inputWav: File,
                outputWav: File,
                params: EnhanceParams,
                preMeasuredRmsDb: Double,
                isCancelled: () -> Boolean,
                onProgress: (Float) -> Unit
            ) {
                AudioEnhancer.enhanceWav(
                    inputWav = inputWav,
                    outputWav = outputWav,
                    params = params,
                    preMeasuredRmsDb = preMeasuredRmsDb,
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
            }
        },
        exporter = object : AudioExportModule {
            override val moduleId = "uao.codec.exporter"
            override val displayName = "UAO HQ Exporter"
            override fun export(
                inputWav: File,
                outputFile: File,
                tempWavForLossy: File?,
                params: ExportParams,
                isCancelled: () -> Boolean,
                onProgress: (Float) -> Unit
            ): String = AudioConverter.convertWav(
                inputWav = inputWav,
                outputFile = outputFile,
                tempWavForAac = tempWavForLossy,
                params = params,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
        },
        verifier = object : QualityVerificationModule {
            override val moduleId = "uao.qa.verifier"
            override val displayName = "UAO SHA-256 Quality Verifier"
            override fun verifyWav(
                sourceFile: File,
                sourceSha256Before: String,
                outputFile: File,
                expectedChannels: Int?,
                expectedDurationMs: Long?
            ): QualityCheckReport = AudioQualityVerifier.verifyWavOutput(
                sourceFile = sourceFile,
                sourceSha256Before = sourceSha256Before,
                outputFile = outputFile,
                expectedChannels = expectedChannels,
                expectedDurationMs = expectedDurationMs
            )
        }
    )
}

/**
 * Local offline audio processing service enforcing:
 * - Single active DSP job via [Mutex] (low-RAM safe)
 * - Atomic temporary file staging & commit (originals never overwritten)
 * - Post-render SHA-256 & container QA verification
 * - Observable [ProcessingServiceState] for Jetpack Compose UI
 */
class DefaultLocalAudioProcessingService(
    private val storage: UaoStorageManager,
    override val registry: UaoModuleRegistry = DefaultUaoModules.createRegistry()
) : LocalAudioProcessingService {

    private val executionMutex = Mutex()
    private val cancelFlag = AtomicBoolean(false)
    private val _state = MutableStateFlow<ProcessingServiceState>(ProcessingServiceState.Idle)
    override val state: StateFlow<ProcessingServiceState> = _state.asStateFlow()

    override fun cancelActiveOperation() {
        cancelFlag.set(true)
    }

    override suspend fun analyzeAudio(
        sourceFile: File,
        chunkFrames: Int
    ): AudioProcessingResult<AnalysisResult> = runGuarded(
        label = "Analyse audio",
        moduleType = ModuleType.ANALYZE
    ) { startMs ->
        val result = registry.analyzer.analyze(
            inputFile = sourceFile,
            tempDir = storage.tempDir,
            chunkFrames = chunkFrames,
            isCancelled = { cancelFlag.get() },
            onProgress = { p ->
                _state.value = ProcessingServiceState.Running(
                    operationLabel = "Analyse audio",
                    moduleType = ModuleType.ANALYZE,
                    progress = p,
                    stage = "Mesure DSP"
                )
            }
        )
        _state.value = ProcessingServiceState.Completed("Analyse audio", sourceFile, true)
        AudioProcessingResult.Success(
            data = result,
            outputFile = null,
            qualityReport = null,
            durationMs = System.currentTimeMillis() - startMs
        )
    }

    override suspend fun cleanAudio(
        sourceFile: File,
        params: CleanParams,
        outputFileName: String?
    ): AudioProcessingResult<File> = runGuarded(
        label = "Nettoyage audio",
        moduleType = ModuleType.CLEANING
    ) { startMs ->
        val shaBefore = PathSecurity.sha256(sourceFile)
        val wavInput = MediaDecoder.ensureWavInput(sourceFile, storage.tempDir) { cancelFlag.get() }
        val isTempInput = wavInput.absolutePath != sourceFile.absolutePath
        val tempOut = storage.createTempFile("clean_stage", "wav")
        val targetName = outputFileName
            ?: "${PathSecurity.sanitizeBaseName(sourceFile.nameWithoutExtension)}_clean.wav"
        val finalOut = storage.createUniqueOutputFile(targetName)
        try {
            val metrics = AudioAnalyzer.analyzeWav(wavInput, sourceFile) { }
            registry.cleaner.clean(
                inputWav = wavInput,
                outputWav = tempOut,
                params = params,
                preMeasuredDc = metrics.dcOffsetLinear,
                isCancelled = { cancelFlag.get() },
                onProgress = { p ->
                    _state.value = ProcessingServiceState.Running("Nettoyage audio", ModuleType.CLEANING, p, "Traitement")
                }
            )
            PathSecurity.atomicCommit(tempOut, finalOut, storage.dataRoot)
            val qa = registry.verifier.verifyWav(
                sourceFile = sourceFile,
                sourceSha256Before = shaBefore,
                outputFile = finalOut,
                expectedChannels = metrics.channels
            )
            _state.value = ProcessingServiceState.Completed("Nettoyage audio", finalOut, qa.passed)
            AudioProcessingResult.Success(
                data = finalOut,
                outputFile = finalOut,
                qualityReport = qa,
                durationMs = System.currentTimeMillis() - startMs
            )
        } finally {
            tempOut.delete()
            if (isTempInput) wavInput.delete()
        }
    }

    override suspend fun masterAudio(
        sourceFile: File,
        params: MasterParams,
        outputFileName: String?
    ): AudioProcessingResult<File> = runGuarded(
        label = "Mastering audio",
        moduleType = ModuleType.MASTER
    ) { startMs ->
        val shaBefore = PathSecurity.sha256(sourceFile)
        val wavInput = MediaDecoder.ensureWavInput(sourceFile, storage.tempDir) { cancelFlag.get() }
        val isTempInput = wavInput.absolutePath != sourceFile.absolutePath
        val tempMid = storage.createTempFile("master_mid", "wav")
        val tempOut = storage.createTempFile("master_stage", "wav")
        val targetName = outputFileName
            ?: "${PathSecurity.sanitizeBaseName(sourceFile.nameWithoutExtension)}_master.wav"
        val finalOut = storage.createUniqueOutputFile(targetName)
        try {
            val metrics = AudioAnalyzer.analyzeWav(wavInput, sourceFile) { }
            registry.mastering.master(
                inputWav = wavInput,
                tempMidWav = tempMid,
                outputWav = tempOut,
                params = params,
                preMeasuredDc = metrics.dcOffsetLinear,
                preMeasuredSpectrumDb = metrics.spectrumBandsDb,
                isCancelled = { cancelFlag.get() },
                onProgress = { p, stage ->
                    _state.value = ProcessingServiceState.Running("Mastering audio", ModuleType.MASTER, p, stage)
                }
            )
            PathSecurity.atomicCommit(tempOut, finalOut, storage.dataRoot)
            val qa = registry.verifier.verifyWav(
                sourceFile = sourceFile,
                sourceSha256Before = shaBefore,
                outputFile = finalOut,
                expectedChannels = metrics.channels,
                expectedDurationMs = metrics.durationMs
            )
            _state.value = ProcessingServiceState.Completed("Mastering audio", finalOut, qa.passed)
            AudioProcessingResult.Success(
                data = finalOut,
                outputFile = finalOut,
                qualityReport = qa,
                durationMs = System.currentTimeMillis() - startMs
            )
        } finally {
            tempMid.delete()
            tempOut.delete()
            if (isTempInput) wavInput.delete()
        }
    }

    override suspend fun enhanceAudio(
        sourceFile: File,
        params: EnhanceParams,
        outputFileName: String?
    ): AudioProcessingResult<File> = runGuarded(
        label = "Amélioration audio",
        moduleType = ModuleType.ENHANCE
    ) { startMs ->
        val shaBefore = PathSecurity.sha256(sourceFile)
        val wavInput = MediaDecoder.ensureWavInput(sourceFile, storage.tempDir) { cancelFlag.get() }
        val isTempInput = wavInput.absolutePath != sourceFile.absolutePath
        val tempOut = storage.createTempFile("enhance_stage", "wav")
        val targetName = outputFileName
            ?: "${PathSecurity.sanitizeBaseName(sourceFile.nameWithoutExtension)}_enhanced.wav"
        val finalOut = storage.createUniqueOutputFile(targetName)
        try {
            val metrics = AudioAnalyzer.analyzeWav(wavInput, sourceFile) { }
            registry.enhancer.enhance(
                inputWav = wavInput,
                outputWav = tempOut,
                params = params,
                preMeasuredRmsDb = metrics.rmsDbfs,
                isCancelled = { cancelFlag.get() },
                onProgress = { p ->
                    _state.value = ProcessingServiceState.Running("Amélioration audio", ModuleType.ENHANCE, p, "Traitement")
                }
            )
            PathSecurity.atomicCommit(tempOut, finalOut, storage.dataRoot)
            val qa = registry.verifier.verifyWav(
                sourceFile = sourceFile,
                sourceSha256Before = shaBefore,
                outputFile = finalOut,
                expectedChannels = metrics.channels,
                expectedDurationMs = metrics.durationMs
            )
            _state.value = ProcessingServiceState.Completed("Amélioration audio", finalOut, qa.passed)
            AudioProcessingResult.Success(
                data = finalOut,
                outputFile = finalOut,
                qualityReport = qa,
                durationMs = System.currentTimeMillis() - startMs
            )
        } finally {
            tempOut.delete()
            if (isTempInput) wavInput.delete()
        }
    }

    override suspend fun exportAudio(
        sourceFile: File,
        params: ExportParams,
        outputFileName: String?
    ): AudioProcessingResult<String> = runGuarded(
        label = "Export audio",
        moduleType = ModuleType.EXPORT
    ) { startMs ->
        val wavInput = MediaDecoder.ensureWavInput(sourceFile, storage.tempDir) { cancelFlag.get() }
        val isTempInput = wavInput.absolutePath != sourceFile.absolutePath
        val tempLossyWav = storage.createTempFile("export_mid", "wav")
        val tempStage = storage.createTempFile("export_stage", params.format.extension)
        val targetName = outputFileName
            ?: "${PathSecurity.sanitizeBaseName(sourceFile.nameWithoutExtension)}.${params.format.extension}"
        val finalOut = storage.createUniqueOutputFile(targetName)
        try {
            val summary = registry.exporter.export(
                inputWav = wavInput,
                outputFile = tempStage,
                tempWavForLossy = tempLossyWav,
                params = params,
                isCancelled = { cancelFlag.get() },
                onProgress = { p ->
                    _state.value = ProcessingServiceState.Running("Export audio", ModuleType.EXPORT, p, params.format.label)
                }
            )
            PathSecurity.atomicCommit(tempStage, finalOut, storage.dataRoot)
            _state.value = ProcessingServiceState.Completed("Export audio", finalOut, null)
            AudioProcessingResult.Success(
                data = summary,
                outputFile = finalOut,
                durationMs = System.currentTimeMillis() - startMs
            )
        } finally {
            tempLossyWav.delete()
            tempStage.delete()
            if (isTempInput) wavInput.delete()
        }
    }

    private suspend fun <T> runGuarded(
        label: String,
        moduleType: ModuleType,
        block: suspend (startMs: Long) -> AudioProcessingResult<T>
    ): AudioProcessingResult<T> = executionMutex.withLock {
        withContext(Dispatchers.IO) {
            cancelFlag.set(false)
            val startMs = System.currentTimeMillis()
            _state.value = ProcessingServiceState.Running(
                operationLabel = label,
                moduleType = moduleType,
                progress = 0f,
                stage = "Initialisation"
            )
            try {
                block(startMs)
            } catch (e: CancellationException) {
                _state.value = ProcessingServiceState.Cancelled(label)
                AudioProcessingResult.Cancelled(stage = label)
            } catch (e: InterruptedException) {
                _state.value = ProcessingServiceState.Cancelled(label)
                AudioProcessingResult.Cancelled(stage = label)
            } catch (e: Exception) {
                val msg = e.message ?: "Erreur lors de $label"
                _state.value = ProcessingServiceState.Failed(label, msg)
                AudioProcessingResult.Failure(message = msg, cause = e)
            }
        }
    }
}
