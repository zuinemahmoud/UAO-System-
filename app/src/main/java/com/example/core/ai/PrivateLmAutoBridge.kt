package com.example.core.ai

import android.content.Context
import com.example.core.runtime.UaoErrorLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PrivateLmConnectionState(val label: String) {
    IDLE("En veille"),
    SCANNING("Recherche…"),
    CONNECTED("Connecté"),
    WAITING("Serveur arrêté"),
    ERROR("Erreur réseau")
}

data class PrivateLmBridgeStatus(
    val state: PrivateLmConnectionState = PrivateLmConnectionState.IDLE,
    val port: Int? = null,
    val endpointUrl: String = "",
    val activeModel: String = "",
    val discoveredModels: List<String> = emptyList(),
    val latencyMs: Long = 0L,
    val autoConnectEnabled: Boolean = true,
    val lastCheckedMs: Long = 0L,
    val diagnosticMessage: String = "En attente de PrivateLM sur 127.0.0.1 (ports 8080/11434/8081/1234/5000)."
) {
    val isConnected: Boolean get() = state == PrivateLmConnectionState.CONNECTED && port != null
}

/**
 * Official integrated loopback gateway & auto-connector for PrivateLM / llama.cpp / Ollama.
 * - Probes only local loopback ports (127.0.0.1); zero external cloud calls.
 * - When PrivateLM starts on-device, automatically registers and activates the official
 *   gateway profile via [AIProviderManager.upsertPrivateLmProvider] without manual setup.
 * - Uses [network_security_config.xml] loopback cleartext permission so Android 9+ never blocks it.
 */
object PrivateLmAutoBridge {

    private const val PREFS_BRIDGE = "uao_privatelm_bridge"
    private const val KEY_AUTO_CONNECT = "auto_connect_enabled"

    private val _status = MutableStateFlow(PrivateLmBridgeStatus())
    val status: StateFlow<PrivateLmBridgeStatus> = _status.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeMutex = Mutex()
    private var monitorJob: Job? = null

    fun isAutoConnectEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_BRIDGE, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CONNECT, true)

    fun setAutoConnectEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_BRIDGE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CONNECT, enabled)
            .apply()
        _status.value = _status.value.copy(autoConnectEnabled = enabled)
        if (enabled) {
            startAutoMonitor(context)
        } else {
            stopAutoMonitor()
            _status.value = _status.value.copy(
                state = PrivateLmConnectionState.IDLE,
                diagnosticMessage = "Auto-connexion désactivée (utilisez « Reconnecter » pour tester)."
            )
        }
    }

    /**
     * Ordered unique candidate ports, putting the user's preferred port first.
     */
    fun candidatePorts(preferredPort: Int): List<Int> {
        val safePref = preferredPort.takeIf { it in 1..65535 } ?: LanServerPreset.PRIVATELM.defaultPort
        return buildList {
            add(safePref)
            LanServerPreset.privateLmCandidatePorts.forEach { p ->
                if (p != safePref) add(p)
            }
        }
    }

    /**
     * Builds a clear, user-friendly explanation of Android permissions & loopback authority.
     */
    fun explainNetworkAuthority(hasInternetPerm: Boolean, hasNetworkStatePerm: Boolean): String {
        val parts = buildList {
            add(if (hasInternetPerm) "INTERNET : OK" else "INTERNET : absent")
            add(if (hasNetworkStatePerm) "ACCESS_NETWORK_STATE : OK" else "ACCESS_NETWORK_STATE : absent")
            add("Loopback HTTP (127.0.0.1 / localhost) : autorisé via network_security_config")
        }
        return parts.joinToString(" · ")
    }

    /**
     * Computes adaptive polling delay to minimize battery/CPU consumption on 4GB RAM devices.
     */
    internal fun computeNextPollDelayMs(
        connected: Boolean,
        consecutiveMisses: Int,
        ecoPowerMode: Boolean
    ): Long = when {
        connected -> if (ecoPowerMode) 40_000L else 25_000L
        ecoPowerMode -> when {
            consecutiveMisses <= 1 -> 25_000L
            consecutiveMisses == 2 -> 40_000L
            else -> 60_000L
        }
        else -> when {
            consecutiveMisses <= 1 -> 12_000L
            consecutiveMisses == 2 -> 20_000L
            consecutiveMisses == 3 -> 35_000L
            else -> 45_000L
        }
    }

    fun startAutoMonitor(context: Context, ecoPowerMode: Boolean = false) {
        val appCtx = context.applicationContext
        val enabled = isAutoConnectEnabled(appCtx)
        _status.value = _status.value.copy(autoConnectEnabled = enabled)
        if (!enabled) return
        if (monitorJob?.isActive == true) return

        monitorJob = scope.launch {
            var consecutiveMisses = 0
            while (isActive) {
                if (!isAutoConnectEnabled(appCtx)) break
                val connected = probeAndConnectNow(appCtx, autoActivateProvider = true).isConnected
                consecutiveMisses = if (connected) 0 else (consecutiveMisses + 1).coerceAtMost(10)
                delay(computeNextPollDelayMs(connected, consecutiveMisses, ecoPowerMode))
            }
        }
    }

    fun stopAutoMonitor() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun selectActiveModel(context: Context, modelName: String) {
        val current = _status.value
        val clean = modelName.trim()
        if (clean.isBlank() || current.port == null) return
        runCatching {
            AIProviderManager.upsertPrivateLmProvider(
                context = context.applicationContext,
                port = current.port,
                modelName = clean,
                setAsDefault = true
            )
            _status.value = current.copy(
                activeModel = clean,
                diagnosticMessage = "PrivateLM connecté sur 127.0.0.1:${current.port} · modèle $clean actif."
            )
        }.onFailure { err ->
            UaoErrorLogStore.log(context, "PRIVATELM_BRIDGE", "Changement modèle impossible : ${err.message}", err)
        }
    }

    suspend fun probeAndConnectNow(
        context: Context,
        autoActivateProvider: Boolean = true
    ): PrivateLmBridgeStatus = probeMutex.withLock {
        val appCtx = context.applicationContext
        val autoEnabled = isAutoConnectEnabled(appCtx)
        val previous = _status.value
        val global = runCatching { AIProviderManager.getGlobalConfig(appCtx) }.getOrDefault(AiGlobalConfig())
        val ports = candidatePorts(global.privateLmPreferredPort)

        _status.value = previous.copy(
            state = if (previous.isConnected) previous.state else PrivateLmConnectionState.SCANNING,
            autoConnectEnabled = autoEnabled
        )

        return try {
            val report = MultiAiHttpClient.probePrivateLmPorts(ports = ports)
            val now = System.currentTimeMillis()
            val active = report.activePorts.firstOrNull()
            if (active != null) {
                val chosenModel = active.models.firstOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: previous.activeModel.takeIf { it.isNotBlank() }
                    ?: LanServerPreset.PRIVATELM.defaultModel
                val connectionChanged = !previous.isConnected ||
                    previous.port != active.port ||
                    previous.activeModel != chosenModel
                if (autoActivateProvider && connectionChanged) {
                    AIProviderManager.upsertPrivateLmProvider(
                        context = appCtx,
                        port = active.port,
                        modelName = chosenModel,
                        setAsDefault = true
                    )
                }
                val connectedStatus = PrivateLmBridgeStatus(
                    state = PrivateLmConnectionState.CONNECTED,
                    port = active.port,
                    endpointUrl = active.endpointUrl,
                    activeModel = chosenModel,
                    discoveredModels = report.discoveredModels.ifEmpty { listOf(chosenModel) },
                    latencyMs = active.latencyMs,
                    autoConnectEnabled = autoEnabled,
                    lastCheckedMs = now,
                    diagnosticMessage = "Passerelle PrivateLM connectée automatiquement (127.0.0.1:${active.port} · ${active.latencyMs} ms)."
                )
                _status.value = connectedStatus
                connectedStatus
            } else {
                val waitingStatus = PrivateLmBridgeStatus(
                    state = PrivateLmConnectionState.WAITING,
                    port = null,
                    endpointUrl = LanServerPreset.buildEndpoint("127.0.0.1", global.privateLmPreferredPort, "/v1/chat/completions"),
                    activeModel = "",
                    discoveredModels = emptyList(),
                    latencyMs = 0L,
                    autoConnectEnabled = autoEnabled,
                    lastCheckedMs = now,
                    diagnosticMessage = "Aucun serveur PrivateLM détecté (${ports.joinToString("/")}). Démarrez PrivateLM : UAO s'y connectera automatiquement."
                )
                _status.value = waitingStatus
                waitingStatus
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UaoErrorLogStore.log(appCtx, "PRIVATELM_BRIDGE", "Échec sonde PrivateLM : ${e.message}", e)
            val errStatus = previous.copy(
                state = PrivateLmConnectionState.ERROR,
                autoConnectEnabled = autoEnabled,
                lastCheckedMs = System.currentTimeMillis(),
                diagnosticMessage = friendlyNetworkErrorMessage(e)
            )
            _status.value = errStatus
            errStatus
        }
    }

    fun friendlyNetworkErrorMessage(error: Throwable): String {
        val msg = error.message.orEmpty()
        return when {
            msg.contains("CLEARTEXT", ignoreCase = true) ->
                "Connexion HTTP locale bloquée par Android. Vérifiez network_security_config (autorisation 127.0.0.1)."
            msg.contains("INTERNET", ignoreCase = true) || error is SecurityException ->
                "Autorisation réseau Android refusée (INTERNET / ACCESS_NETWORK_STATE)."
            msg.contains("ECONNREFUSED", ignoreCase = true) ->
                "Port fermé : PrivateLM ne semble pas encore démarré sur cet appareil."
            msg.contains("timeout", ignoreCase = true) ->
                "Délai dépassé : serveur local occupé ou trop lent."
            else -> "Réseau local indisponible : ${msg.ifBlank { error.javaClass.simpleName }}"
        }
    }
}
