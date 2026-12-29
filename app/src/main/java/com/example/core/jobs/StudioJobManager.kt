package com.example.core.jobs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class StudioJobType(val label: String) {
    ANALYSE("Analyse audio"),
    CLEANING("Cleaning"),
    RESTAURATION("Restauration"),
    MASTERING("Mastering"),
    EXPORT("Export"),
    MODEL_DOWNLOAD("Téléchargement modèle"),
    MODEL_LOAD("Chargement modèle IA"),
    VOICE_PROCESSING("Assistant vocal")
}

enum class StudioJobStatus(val label: String) {
    QUEUED("En attente"),
    RUNNING("En cours"),
    PAUSED("En pause"),
    COMPLETED("Terminé"),
    CANCELLED("Annulé"),
    FAILED("Échec")
}

/**
 * Represents a single studio task with strictly truthful progress.
 * [progressFraction] is null when progress is indeterminate (never fabricated).
 */
data class StudioJob(
    val id: String,
    val type: StudioJobType,
    val title: String,
    val fileLabel: String = "",
    val engineName: String = "",
    val status: StudioJobStatus = StudioJobStatus.QUEUED,
    val stepLabel: String = "Initialisation",
    val progressFraction: Float? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = startedAtMs,
    val finishedAtMs: Long? = null,
    val errorMessage: String? = null,
    val cancellable: Boolean = true,
    val pausable: Boolean = false
) {
    val isActive: Boolean
        get() = status == StudioJobStatus.QUEUED || status == StudioJobStatus.RUNNING || status == StudioJobStatus.PAUSED

    val elapsedMs: Long
        get() = (finishedAtMs ?: updatedAtMs).minus(startedAtMs).coerceAtLeast(0L)
}

/**
 * Central thread-safe registry for all UAO studio tasks (Phases 8 & 10).
 * Keeps active tasks and bounded execution history without fabricating progress percentages.
 */
object StudioJobManager {

    private const val MAX_HISTORY = 50
    private val lock = Any()
    private val cancelHooks = ConcurrentHashMap<String, () -> Unit>()
    private val pauseHooks = ConcurrentHashMap<String, () -> Unit>()
    private val resumeHooks = ConcurrentHashMap<String, () -> Unit>()
    private val retryHooks = ConcurrentHashMap<String, () -> Unit>()

    private val _jobs = MutableStateFlow<List<StudioJob>>(emptyList())
    val jobs: StateFlow<List<StudioJob>> = _jobs.asStateFlow()

    fun enqueue(
        type: StudioJobType,
        title: String,
        fileLabel: String = "",
        engineName: String = "",
        stepLabel: String = "Préparation",
        initialProgress: Float? = null,
        onCancel: (() -> Unit)? = null,
        onPause: (() -> Unit)? = null,
        onResume: (() -> Unit)? = null,
        onRetry: (() -> Unit)? = null,
        id: String = "job_${UUID.randomUUID().toString().take(8)}"
    ): StudioJob {
        val now = System.currentTimeMillis()
        val job = StudioJob(
            id = id,
            type = type,
            title = title,
            fileLabel = fileLabel,
            engineName = engineName,
            status = StudioJobStatus.RUNNING,
            stepLabel = stepLabel,
            progressFraction = initialProgress?.coerceIn(0f, 1f),
            startedAtMs = now,
            updatedAtMs = now,
            cancellable = onCancel != null,
            pausable = onPause != null
        )
        if (onCancel != null) cancelHooks[id] = onCancel
        if (onPause != null) pauseHooks[id] = onPause
        if (onResume != null) resumeHooks[id] = onResume
        if (onRetry != null) retryHooks[id] = onRetry
        synchronized(lock) {
            _jobs.value = (listOf(job) + _jobs.value.filterNot { it.id == id }).take(MAX_HISTORY)
        }
        return job
    }

    fun updateProgress(
        jobId: String,
        stepLabel: String? = null,
        progressFraction: Float? = null,
        engineName: String? = null
    ) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId && j.isActive) {
                    j.copy(
                        stepLabel = stepLabel ?: j.stepLabel,
                        progressFraction = progressFraction?.coerceIn(0f, 1f),
                        engineName = engineName ?: j.engineName,
                        updatedAtMs = now
                    )
                } else j
            }
        }
    }

    fun complete(jobId: String, summaryStep: String = "Terminé") {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId) {
                    j.copy(
                        status = StudioJobStatus.COMPLETED,
                        stepLabel = summaryStep,
                        progressFraction = 1f,
                        updatedAtMs = now,
                        finishedAtMs = now,
                        errorMessage = null
                    )
                } else j
            }
        }
        cleanupHooks(jobId, keepRetry = false)
    }

    fun fail(jobId: String, error: String) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId) {
                    j.copy(
                        status = StudioJobStatus.FAILED,
                        stepLabel = "Échec",
                        updatedAtMs = now,
                        finishedAtMs = now,
                        errorMessage = error.ifBlank { "Erreur inconnue" }
                    )
                } else j
            }
        }
        cleanupHooks(jobId, keepRetry = true)
    }

    fun cancel(jobId: String): Boolean {
        val hook = cancelHooks[jobId]
        val now = System.currentTimeMillis()
        var found = false
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId && j.isActive) {
                    found = true
                    j.copy(
                        status = StudioJobStatus.CANCELLED,
                        stepLabel = "Annulé par l'utilisateur",
                        updatedAtMs = now,
                        finishedAtMs = now
                    )
                } else j
            }
        }
        if (found) {
            runCatching { hook?.invoke() }
            cleanupHooks(jobId, keepRetry = true)
        }
        return found
    }

    fun pause(jobId: String): Boolean {
        val hook = pauseHooks[jobId] ?: return false
        val now = System.currentTimeMillis()
        var updated = false
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId && j.status == StudioJobStatus.RUNNING) {
                    updated = true
                    j.copy(status = StudioJobStatus.PAUSED, stepLabel = "En pause", updatedAtMs = now)
                } else j
            }
        }
        if (updated) runCatching { hook.invoke() }
        return updated
    }

    fun resume(jobId: String): Boolean {
        val hook = resumeHooks[jobId] ?: return false
        val now = System.currentTimeMillis()
        var updated = false
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId && j.status == StudioJobStatus.PAUSED) {
                    updated = true
                    j.copy(status = StudioJobStatus.RUNNING, stepLabel = "Reprise", updatedAtMs = now)
                } else j
            }
        }
        if (updated) runCatching { hook.invoke() }
        return updated
    }

    fun retry(jobId: String): Boolean {
        val hook = retryHooks[jobId] ?: return false
        val now = System.currentTimeMillis()
        var reset = false
        synchronized(lock) {
            _jobs.value = _jobs.value.map { j ->
                if (j.id == jobId && (j.status == StudioJobStatus.FAILED || j.status == StudioJobStatus.CANCELLED)) {
                    reset = true
                    j.copy(
                        status = StudioJobStatus.RUNNING,
                        stepLabel = "Nouvelle tentative",
                        progressFraction = null,
                        startedAtMs = now,
                        updatedAtMs = now,
                        finishedAtMs = null,
                        errorMessage = null
                    )
                } else j
            }
        }
        if (reset) runCatching { hook.invoke() }
        return reset
    }

    fun activeJobs(): List<StudioJob> = _jobs.value.filter { it.isActive }

    fun clearHistory() {
        synchronized(lock) {
            val active = _jobs.value.filter { it.isActive }
            val activeIds = active.mapTo(mutableSetOf()) { it.id }
            retryHooks.keys.retainAll(activeIds)
            _jobs.value = active
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            _jobs.value = emptyList()
            cancelHooks.clear()
            pauseHooks.clear()
            resumeHooks.clear()
            retryHooks.clear()
        }
    }

    private fun cleanupHooks(jobId: String, keepRetry: Boolean) {
        cancelHooks.remove(jobId)
        pauseHooks.remove(jobId)
        resumeHooks.remove(jobId)
        if (!keepRetry) retryHooks.remove(jobId)
    }
}
