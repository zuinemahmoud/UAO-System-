package com.example.core.architecture

import com.example.core.models.AnalysisResult
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.ExportParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.qa.QualityCheckReport
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Base contract for every modular UAO audio/intelligence capability.
 * Keeps UI layers decoupled from concrete DSP, codec, or runtime implementations.
 */
interface UaoModule {
    val moduleId: String
    val moduleType: ModuleType
    val displayName: String
    val requiresNetwork: Boolean get() = false
    fun isAvailable(): Boolean = true
}

/**
 * Sealed execution result returned by local audio processing modules and services.
 * Originals are never overwritten; outputs always carry QA & SHA-256 verification metadata.
 */
sealed interface AudioProcessingResult<out T> {
    data class Success<T>(
        val data: T,
        val outputFile: File? = null,
        val qualityReport: QualityCheckReport? = null,
        val durationMs: Long = 0L
    ) : AudioProcessingResult<T>

    data class NoOp(val reason: String) : AudioProcessingResult<Nothing>
    data class Cancelled(val stage: String) : AudioProcessingResult<Nothing>
    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : AudioProcessingResult<Nothing>
}

sealed interface ProcessingServiceState {
    data object Idle : ProcessingServiceState
    data class Running(
        val operationLabel: String,
        val moduleType: ModuleType,
        val progress: Float,
        val stage: String
    ) : ProcessingServiceState
    data class Completed(
        val operationLabel: String,
        val outputFile: File?,
        val qaPassed: Boolean?
    ) : ProcessingServiceState
    data class Cancelled(val operationLabel: String) : ProcessingServiceState
    data class Failed(val operationLabel: String, val errorMessage: String) : ProcessingServiceState
}

interface AudioAnalysisModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.ANALYZE
    fun analyze(
        inputFile: File,
        tempDir: File,
        chunkFrames: Int = 2048,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): AnalysisResult
}

interface AudioCleaningModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.CLEANING
    fun clean(
        inputWav: File,
        outputWav: File,
        params: CleanParams,
        preMeasuredDc: Double = 0.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    )
}

interface AudioMasteringModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.MASTER
    fun master(
        inputWav: File,
        tempMidWav: File,
        outputWav: File,
        params: MasterParams,
        preMeasuredDc: Double = 0.0,
        preMeasuredSpectrumDb: List<Double>? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    )
}

interface AudioEnhancingModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.ENHANCE
    fun enhance(
        inputWav: File,
        outputWav: File,
        params: EnhanceParams,
        preMeasuredRmsDb: Double,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    )
}

interface AudioExportModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.EXPORT
    fun export(
        inputWav: File,
        outputFile: File,
        tempWavForLossy: File?,
        params: ExportParams,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): String
}

interface QualityVerificationModule : UaoModule {
    override val moduleType: ModuleType get() = ModuleType.REPORTS
    fun verifyWav(
        sourceFile: File,
        sourceSha256Before: String,
        outputFile: File,
        expectedChannels: Int? = null,
        expectedDurationMs: Long? = null
    ): QualityCheckReport
}

/**
 * Typed registry holding all local module contracts available to the processing service.
 */
data class UaoModuleRegistry(
    val analyzer: AudioAnalysisModule,
    val cleaner: AudioCleaningModule,
    val mastering: AudioMasteringModule,
    val enhancer: AudioEnhancingModule,
    val exporter: AudioExportModule,
    val verifier: QualityVerificationModule
) {
    fun listModules(): List<UaoModule> = listOf(
        analyzer, cleaner, mastering, enhancer, exporter, verifier
    )
}

/**
 * Service boundary separating Compose UI / ViewModel from local offline audio processing.
 */
interface LocalAudioProcessingService {
    val state: StateFlow<ProcessingServiceState>
    val registry: UaoModuleRegistry

    fun cancelActiveOperation()

    suspend fun analyzeAudio(
        sourceFile: File,
        chunkFrames: Int = 2048
    ): AudioProcessingResult<AnalysisResult>

    suspend fun cleanAudio(
        sourceFile: File,
        params: CleanParams,
        outputFileName: String? = null
    ): AudioProcessingResult<File>

    suspend fun masterAudio(
        sourceFile: File,
        params: MasterParams,
        outputFileName: String? = null
    ): AudioProcessingResult<File>

    suspend fun enhanceAudio(
        sourceFile: File,
        params: EnhanceParams,
        outputFileName: String? = null
    ): AudioProcessingResult<File>

    suspend fun exportAudio(
        sourceFile: File,
        params: ExportParams,
        outputFileName: String? = null
    ): AudioProcessingResult<String>
}
