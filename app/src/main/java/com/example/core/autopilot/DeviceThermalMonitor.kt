package com.example.core.autopilot

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ThermalSnapshot(
    val statusCode: Int = 0,
    val label: String = "Nominal",
    val shouldThrottle: Boolean = false,
    val coolDownRecommended: Boolean = false,
    val apiSupported: Boolean = false
)

/**
 * Android API 29+ Thermal Status Guard using [PowerManager.OnThermalStatusChangedListener].
 * Protects Samsung Galaxy A05s / mid-range SoCs during heavy DSP / stem / export jobs
 * by automatically forcing compact chunk buffers (`lowRamMode = true`) when thermal pressure rises.
 */
object DeviceThermalMonitor {

    private val _snapshotFlow = MutableStateFlow(ThermalSnapshot())
    val snapshotFlow: StateFlow<ThermalSnapshot> = _snapshotFlow.asStateFlow()

    @Volatile
    private var registered = false

    fun refresh(context: Context): ThermalSnapshot {
        val snap = queryThermalSnapshot(context)
        _snapshotFlow.value = snap
        return snap
    }

    fun startMonitoring(context: Context) {
        refresh(context)
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            pm.addThermalStatusListener(context.applicationContext.mainExecutor) { status ->
                _snapshotFlow.value = mapStatus(status, apiSupported = true)
            }
            registered = true
        } catch (_: Throwable) {
            // Safe fallback if test harness doesn't provide ThermalStatusListener
        }
    }

    private fun queryThermalSnapshot(context: Context): ThermalSnapshot {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return ThermalSnapshot(apiSupported = false, label = "Legacy API (<29)")
        }
        return try {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return ThermalSnapshot(apiSupported = false)
            mapStatus(pm.currentThermalStatus, apiSupported = true)
        } catch (_: Throwable) {
            ThermalSnapshot(apiSupported = false)
        }
    }

    fun mapStatus(status: Int, apiSupported: Boolean = true): ThermalSnapshot {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> when (status) {
                PowerManager.THERMAL_STATUS_NONE -> ThermalSnapshot(status, "Nominal", false, false, apiSupported)
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalSnapshot(status, "Light Warmth", false, false, apiSupported)
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalSnapshot(status, "Moderate", true, false, apiSupported)
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalSnapshot(status, "Severe (Throttling)", true, true, apiSupported)
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalSnapshot(status, "Critical (Low-Power DSP)", true, true, apiSupported)
                else -> ThermalSnapshot(status, "Status $status", status >= 2, status >= 3, apiSupported)
            }
            else -> ThermalSnapshot(apiSupported = false)
        }
    }
}
