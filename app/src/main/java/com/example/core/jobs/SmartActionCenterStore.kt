package com.example.core.jobs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SmartActionVisualState(val label: String) {
    NEUTRAL("Aucun changement en attente"),
    PENDING_CHANGES("Modifications prêtes à appliquer"),
    RUNNING("Traitement en cours"),
    RESULT_READY("Résultat prêt"),
    ERROR("Erreur de traitement")
}

data class PendingParamDiff(
    val key: String,
    val label: String,
    val previousValue: String,
    val nextValue: String
)

data class SmartActionEntry(
    val fileId: String,
    val fileName: String,
    val moduleId: String,
    val moduleLabel: String,
    val visualState: SmartActionVisualState,
    val diffs: List<PendingParamDiff>,
    val resultSummary: String? = null,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val compositeKey: String get() = "$fileId::$moduleId"
    val hasPendingChanges: Boolean get() = visualState == SmartActionVisualState.PENDING_CHANGES && diffs.isNotEmpty()
}

/**
 * SmartActionCenterStore strictly separates pending parameter edits (not yet rendered)
 * from applied DSP executions, isolated per (fileId, moduleId) so switching tracks never mixes state.
 */
object SmartActionCenterStore {

    private val lock = Any()
    private val _entries = MutableStateFlow<Map<String, SmartActionEntry>>(emptyMap())
    val entries: StateFlow<Map<String, SmartActionEntry>> = _entries.asStateFlow()

    fun stagePendingChanges(
        fileId: String,
        fileName: String,
        moduleId: String,
        moduleLabel: String,
        diffs: List<PendingParamDiff>
    ) {
        val key = "$fileId::$moduleId"
        synchronized(lock) {
            val next = _entries.value.toMutableMap()
            if (diffs.isEmpty()) {
                next.remove(key)
            } else {
                next[key] = SmartActionEntry(
                    fileId = fileId,
                    fileName = fileName,
                    moduleId = moduleId,
                    moduleLabel = moduleLabel,
                    visualState = SmartActionVisualState.PENDING_CHANGES,
                    diffs = diffs
                )
            }
            _entries.value = next
        }
    }

    fun markRunning(fileId: String, moduleId: String) {
        updateState(fileId, moduleId, SmartActionVisualState.RUNNING, resultSummary = null, errorMessage = null)
    }

    fun markResultReady(fileId: String, moduleId: String, resultSummary: String) {
        updateState(fileId, moduleId, SmartActionVisualState.RESULT_READY, resultSummary = resultSummary, errorMessage = null)
    }

    fun markError(fileId: String, moduleId: String, errorMessage: String) {
        updateState(fileId, moduleId, SmartActionVisualState.ERROR, resultSummary = null, errorMessage = errorMessage)
    }

    fun discardPending(fileId: String, moduleId: String) {
        synchronized(lock) {
            val next = _entries.value.toMutableMap()
            next.remove("$fileId::$moduleId")
            _entries.value = next
        }
    }

    fun pendingCount(fileId: String? = null): Int = _entries.value.values.count {
        it.hasPendingChanges && (fileId == null || it.fileId == fileId)
    }

    fun entriesForFile(fileId: String): List<SmartActionEntry> =
        _entries.value.values.filter { it.fileId == fileId }.sortedByDescending { it.updatedAtMs }

    fun allEntries(): List<SmartActionEntry> =
        _entries.value.values.sortedByDescending { it.updatedAtMs }

    fun resetForTest() {
        synchronized(lock) {
            _entries.value = emptyMap()
        }
    }

    private fun updateState(
        fileId: String,
        moduleId: String,
        state: SmartActionVisualState,
        resultSummary: String?,
        errorMessage: String?
    ) {
        val key = "$fileId::$moduleId"
        synchronized(lock) {
            val existing = _entries.value[key] ?: return
            val next = _entries.value.toMutableMap()
            next[key] = existing.copy(
                visualState = state,
                resultSummary = resultSummary,
                errorMessage = errorMessage,
                updatedAtMs = System.currentTimeMillis()
            )
            _entries.value = next
        }
    }
}
