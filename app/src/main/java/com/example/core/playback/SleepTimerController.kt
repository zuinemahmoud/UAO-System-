package com.example.core.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SleepTimerOption(val labelKey: String, val durationMs: Long?) {
    OFF("sleep_off", null),
    MIN_5("sleep_5m", 5 * 60_000L),
    MIN_15("sleep_15m", 15 * 60_000L),
    MIN_30("sleep_30m", 30 * 60_000L),
    MIN_45("sleep_45m", 45 * 60_000L),
    MIN_60("sleep_60m", 60 * 60_000L),
    END_OF_TRACK("sleep_end_of_track", -1L)
}

data class SleepTimerState(
    val option: SleepTimerOption = SleepTimerOption.OFF,
    val remainingMs: Long = 0L,
    val stopAtEndOfTrack: Boolean = false
) {
    val isActive: Boolean get() = option != SleepTimerOption.OFF
}

/**
 * Lightweight sleep timer wired to the single [AbAudioPlayer] instance.
 * Supports fixed durations and end-of-track stop.
 */
class SleepTimerController(
    private val scope: CoroutineScope,
    private val onExpire: () -> Unit
) {
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var timerJob: Job? = null

    fun setOption(option: SleepTimerOption) {
        timerJob?.cancel()
        timerJob = null
        when {
            option == SleepTimerOption.OFF -> {
                _state.value = SleepTimerState()
            }
            option == SleepTimerOption.END_OF_TRACK -> {
                _state.value = SleepTimerState(
                    option = option,
                    remainingMs = 0L,
                    stopAtEndOfTrack = true
                )
            }
            else -> {
                val totalMs = (option.durationMs ?: 0L).coerceAtLeast(1000L)
                val endAt = System.currentTimeMillis() + totalMs
                _state.value = SleepTimerState(option = option, remainingMs = totalMs, stopAtEndOfTrack = false)
                timerJob = scope.launch {
                    while (true) {
                        val rem = (endAt - System.currentTimeMillis()).coerceAtLeast(0L)
                        _state.value = _state.value.copy(remainingMs = rem)
                        if (rem <= 0L) {
                            _state.value = SleepTimerState()
                            onExpire()
                            break
                        }
                        delay(1000L)
                    }
                }
            }
        }
    }

    /**
     * Called when a track completes naturally.
     * Returns `true` if the sleep timer intercepted completion and stopped playback.
     */
    fun consumeEndOfTrackIfArmed(): Boolean {
        if (!_state.value.stopAtEndOfTrack) return false
        _state.value = SleepTimerState()
        onExpire()
        return true
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        _state.value = SleepTimerState()
    }
}
