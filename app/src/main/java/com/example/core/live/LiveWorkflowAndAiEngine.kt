package com.example.core.live

import androidx.core.util.AtomicFile
import com.example.core.autopilot.LeaCalculationMetric
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.autopilot.LeaWorkflowStep
import com.example.core.models.CleanParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.security.PathSecurity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Severity level for real-time telemetry-driven Live AI reactions.
 */
enum class LiveAiReactionLevel {
    IDLE,
    NOMINAL,
    ATTENTION,
    CRITICAL
}

/**
 * Real-time AI reaction snapshot computed strictly from measured live PCM / FFT / DSP telemetry.
 * Zero simulated or hardcoded mock strings: every metric reflects the live audio buffers.
 */
data class LiveAiReactionSnapshot(
    val level: LiveAiReactionLevel,
    val badge: String,
    val headline: String,
    val detail: String,
    val recommendedAction: String? = null,
    val peakDbfs: Float = -96f,
    val rmsDbfs: Float = -96f,
    val crestDb: Float = 0f,
    val correlation: Float = 1f,
    val grDb: Float = 0f,
    val energyLevel: Float = 0f,
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val highEnergy: Float = 0f,
    val optionalQuickFixLabel: String? = null,
    val optionalQuickFix: ((LiveDspParams) -> LiveDspParams)? = null
)

/**
 * Real deterministic audio-intelligence reaction engine for Live Mode and the Square Live Floating Button.
 */
object LiveAiReactionEngine {

    private fun linToDbfs(lin: Float): Float {
        val safe = max(1e-5f, lin)
        return (20.0 * log10(safe.toDouble())).toFloat().coerceIn(-96f, 6f)
    }

    private fun fmt(v: Float, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", v)

    fun evaluate(
        status: LivePlaybackStatus,
        telemetry: LiveAudioTelemetry,
        params: LiveDspParams,
        fftBands: FloatArray? = null,
        systemCapturing: Boolean = false
    ): LiveAiReactionSnapshot {
        val active = status.isPlaying || systemCapturing
        val peakLin = max(telemetry.peakL, telemetry.peakR)
        val rmsLin = max(telemetry.rmsL, telemetry.rmsR)
        val peakDb = linToDbfs(peakLin)
        val rmsDb = linToDbfs(rmsLin)
        val crestDb = if (rmsDb > -60f) (peakDb - rmsDb).coerceIn(0f, 36f) else 0f
        val grDb = min(telemetry.compGrDb, telemetry.limiterGrDb)
        val corr = telemetry.correlation.coerceIn(-1f, 1f)
        val sens = params.aiReactionSensitivity.coerceIn(0.5f, 2.0f)

        // Real spectral balance from FFT analyzer when available
        var bass = 0f
        var mid = 0f
        var high = 0f
        if (fftBands != null && fftBands.size >= 6) {
            val third = fftBands.size / 3
            for (i in 0 until third) bass += fftBands[i]
            for (i in third until third * 2) mid += fftBands[i]
            for (i in third * 2 until fftBands.size) high += fftBands[i]
            bass /= third.coerceAtLeast(1)
            mid /= third.coerceAtLeast(1)
            high /= (fftBands.size - third * 2).coerceAtLeast(1)
        }
        val energy = ((rmsDb + 54f) / 48f).coerceIn(0f, 1f)

        if (!active || status.isPaused) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.IDLE,
                badge = if (status.isPaused) "PAUS" else "IDLE",
                headline = if (status.isPaused) "Lecture en pause" else "En attente du signal LIVE",
                detail = if (status.isPaused) {
                    "Cible ${fmt(params.targetLufs)} LUFS · Limiteur ${fmt(params.limiterCeilingDb)} dB"
                } else {
                    "Lancez une piste ou la capture système pour l'analyse IA temps réel."
                },
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = 0f,
                bassEnergy = 0f,
                midEnergy = 0f,
                highEnergy = 0f
            )
        }

        if (params.bypass || !params.liveEnabled) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.NOMINAL,
                badge = "DRY",
                headline = "Bypass sec actif (signal brut)",
                detail = "Peak ${fmt(peakDb)} dBFS · RMS ${fmt(rmsDb)} dBFS · Corr ${fmt(corr, 2)}",
                recommendedAction = "Réactiver le traitement WET pour comparer la chaîne.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Activer WET",
                optionalQuickFix = { it.copy(bypass = false, liveEnabled = true) }
            )
        }

        // Priority 1: Severe limiting / clipping risk
        val limCritThresh = (-6.0f / sens).coerceIn(-10f, -2.5f)
        if (telemetry.limiterGrDb <= limCritThresh || peakDb >= -0.05f) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.CRITICAL,
                badge = "CLIP",
                headline = "Limiteur très sollicité",
                detail = "GR Limiteur ${fmt(telemetry.limiterGrDb)} dB · Peak ${fmt(peakDb)} dBFS",
                recommendedAction = "Réduire Output de 2.0 dB pour préserver la dynamique.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Output −2 dB",
                optionalQuickFix = { it.copy(outputGainDb = (it.outputGainDb - 2f).coerceIn(-24f, 6f)) }
            )
        }

        // Priority 2: Audio underruns (Galaxy A05s protection)
        if (status.underrunCount > 0 || status.bufferLoadPct > 85f) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.ATTENTION,
                badge = "BUF!",
                headline = "Charge audio élevée",
                detail = "Buffer ${fmt(status.bufferLoadPct, 0)}% · Underruns : ${status.underrunCount}",
                recommendedAction = "Simplifier la saturation ou couper le lissage FFT.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Alléger DSP",
                optionalQuickFix = { it.copy(saturationDrive = 0f, fftSmoothing = 0.78f) }
            )
        }

        // Priority 3: Phase cancellation warning
        val corrWarn = (0.15f * sens).coerceIn(0.0f, 0.35f)
        if (rmsDb > -48f && corr < corrWarn && !params.monoFoldDown) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.ATTENTION,
                badge = "Φ!",
                headline = "Corrélation stéréo basse",
                detail = "Phase ${fmt(corr, 2)} · Risque d'annulation en mono",
                recommendedAction = "Réduire la largeur stéréo ou vérifier en mode Mono.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Largeur 0.85",
                optionalQuickFix = { it.copy(stereoWidth = it.stereoWidth.coerceAtMost(0.85f)) }
            )
        }

        // Priority 4: Over-compression / tight crest factor
        val compWarnThresh = (-4.5f / sens).coerceIn(-8f, -2f)
        if (telemetry.compGrDb <= compWarnThresh) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.ATTENTION,
                badge = "${fmt(grDb, 0)}dB",
                headline = "Compression dense active",
                detail = "Comp GR ${fmt(telemetry.compGrDb)} dB · Crest ${fmt(crestDb)} dB",
                recommendedAction = "Relever le seuil compresseur de +3 dB pour plus de respiration.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Seuil +3 dB",
                optionalQuickFix = { it.copy(compThresholdDb = (it.compThresholdDb + 3f).coerceIn(-36f, 0f)) }
            )
        }

        // Priority 5: Sub/bass rumble dominance from real FFT
        if (rmsDb > -45f && bass > 0.62f && (bass - mid) > (0.24f / sens) && params.highPassHz < 45f) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.ATTENTION,
                badge = "SUB",
                headline = "Graves dominants détectés",
                detail = "Bas ${(bass * 100).toInt()}% vs Médiums ${(mid * 100).toInt()}% · RMS ${fmt(rmsDb)} dBFS",
                recommendedAction = "Activer un passe-haut à 65 Hz pour libérer de la marge.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "HPF 65 Hz",
                optionalQuickFix = { it.copy(highPassHz = 65f) }
            )
        }

        // Priority 6: Harsh highs from real FFT
        if (rmsDb > -45f && high > 0.58f && (high - mid) > (0.22f / sens) && params.highEqDb > 1.5f) {
            return LiveAiReactionSnapshot(
                level = LiveAiReactionLevel.ATTENTION,
                badge = "AIR!",
                headline = "Aigus marqués / brillance élevée",
                detail = "Aigus ${(high * 100).toInt()}% · High EQ +${fmt(params.highEqDb)} dB",
                recommendedAction = "Adoucir le shelf aigu de 1.5 dB.",
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                crestDb = crestDb,
                correlation = corr,
                grDb = grDb,
                energyLevel = energy,
                bassEnergy = bass,
                midEnergy = mid,
                highEnergy = high,
                optionalQuickFixLabel = "Aigus −1.5 dB",
                optionalQuickFix = { it.copy(highEqDb = (it.highEqDb - 1.5f).coerceIn(-12f, 12f)) }
            )
        }

        // Nominal balanced state
        val rmsDelta = rmsDb - params.targetLufs
        val levelNote = when {
            rmsDb < -52f -> "Signal faible / intro calme"
            rmsDelta > 4.5f -> "Niveau soutenu (+${fmt(rmsDelta)} dB vs cible)"
            rmsDelta < -7.0f -> "Bonne marge (${fmt(rmsDelta)} dB vs cible)"
            else -> "Équilibre dynamique nominal"
        }
        return LiveAiReactionSnapshot(
            level = LiveAiReactionLevel.NOMINAL,
            badge = if (params.monoFoldDown) "MONO" else "OK",
            headline = levelNote,
            detail = "Peak ${fmt(peakDb)} dBFS · RMS ${fmt(rmsDb)} dBFS · Crest ${fmt(crestDb)} dB · Corr ${fmt(corr, 2)}",
            peakDbfs = peakDb,
            rmsDbfs = rmsDb,
            crestDb = crestDb,
            correlation = corr,
            grDb = grDb,
            energyLevel = energy,
            bassEnergy = bass,
            midEnergy = mid,
            highEnergy = high
        )
    }
}

/**
 * Persistent workflow created directly from the Live Console or Square Live Floating Button.
 * Can be re-applied to Live DSP immediately OR converted into a full [LeaWorkflowPlan]
 * executing in Master / Cleaning / Export modules.
 */
data class LiveCustomWorkflow(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val category: String = "Live",
    val targetModule: ModuleType = ModuleType.LIVE_CONSOLE,
    val sourceTrackName: String = "",
    val presetId: String = "builtin_flat",
    val lastTelemetrySummary: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val params: LiveDspParams = LiveDspParams()
) {
    /**
     * Converts this saved Live workflow into a real executable [LeaWorkflowPlan] so it
     * integrates seamlessly with UAO's existing Workflow engine (`applyLeaWorkflow`).
     */
    fun toLeaWorkflowPlan(): LeaWorkflowPlan {
        val steps = buildList {
            add(
                LeaWorkflowStep(
                    order = 1,
                    title = "Chaîne LIVE (${name})",
                    module = ModuleType.LIVE_CONSOLE,
                    detail = buildSummaryLine(),
                    estimatedSeconds = 2
                )
            )
            if (params.highPassHz >= 20f) {
                add(
                    LeaWorkflowStep(
                        order = 2,
                        title = "Coupe-bas / Nettoyage",
                        module = ModuleType.CLEANING,
                        detail = "HPF ${params.highPassHz.toInt()} Hz dérivé du mode LIVE",
                        estimatedSeconds = 6
                    )
                )
            }
            add(
                LeaWorkflowStep(
                    order = size + 1,
                    title = "Mastering cible ${String.format(Locale.US, "%.1f", params.targetLufs)} LUFS",
                    module = ModuleType.MASTER,
                    detail = "Limiteur ${String.format(Locale.US, "%.1f", params.limiterCeilingDb)} dB · Largeur ${String.format(Locale.US, "%.2f", params.stereoWidth)}x",
                    estimatedSeconds = 12
                )
            )
            if (targetModule == ModuleType.EXPORT) {
                add(
                    LeaWorkflowStep(
                        order = size + 1,
                        title = "Export vérifié",
                        module = ModuleType.EXPORT,
                        detail = "Copie finale non destructive",
                        estimatedSeconds = 8
                    )
                )
            }
        }

        val masterParams = MasterParams(
            presetName = "Live · $name",
            targetLufs = params.targetLufs.coerceIn(-24f, -6f),
            ceilingDbtp = params.limiterCeilingDb.coerceIn(-6f, -0.1f),
            highPassHz = params.highPassHz.coerceIn(0f, 180f),
            lowShelfDb = params.lowEqDb.coerceIn(-6f, 6f),
            presenceDb = params.midEqDb.coerceIn(-6f, 6f),
            airShelfDb = params.highEqDb.coerceIn(-6f, 6f),
            compThresholdDb = params.compThresholdDb.coerceIn(-36f, -2f),
            compRatio = params.compRatio.coerceIn(1f, 8f),
            stereoWidth = params.stereoWidth.coerceIn(0f, 1.8f),
            saturationDrive = (params.saturationDrive * 0.5f).coerceIn(0f, 0.5f)
        )

        val cleanParams = CleanParams(
            highPassEnabled = params.highPassHz >= 20f,
            highPassHz = params.highPassHz.coerceIn(20f, 200f)
        )

        val calcs = listOf(
            LeaCalculationMetric(
                label = "EQ LIVE (Low / Mid / High)",
                formula = "120 Hz / 1.2 kHz / 6 kHz",
                value = "${signed(params.lowEqDb)} / ${signed(params.midEqDb)} / ${signed(params.highEqDb)} dB",
                impact = "Courbe transférée depuis la console LIVE"
            ),
            LeaCalculationMetric(
                label = "Dynamique & Saturation",
                formula = "Comp ${String.format(Locale.US, "%.1f", params.compThresholdDb)} dB · ${String.format(Locale.US, "%.1f", params.compRatio)}:1",
                value = "Sat ${(params.saturationDrive * 100).toInt()} % · Lim ${String.format(Locale.US, "%.1f", params.limiterCeilingDb)} dB",
                impact = "Protection contre l'écrêtage en direct et au rendu"
            ),
            LeaCalculationMetric(
                label = "Image stéréo & cible",
                formula = "M/S ${String.format(Locale.US, "%.2f", params.stereoWidth)}x",
                value = "${String.format(Locale.US, "%.1f", params.targetLufs)} LUFS",
                impact = if (params.monoFoldDown) "Vérification mono activée" else "Écoute stéréo"
            )
        )

        return LeaWorkflowPlan(
            id = "live_wf_$id",
            title = name,
            category = category,
            summary = description.ifBlank { buildSummaryLine() },
            rationale = lastTelemetrySummary.ifBlank { "Workflow capturé directement depuis les réglages réels du mode LIVE." },
            targetModule = targetModule,
            targetLufs = params.targetLufs,
            ceilingDbtp = params.limiterCeilingDb,
            calculations = calcs,
            steps = steps,
            recommendedMasterParams = masterParams,
            recommendedCleanParams = if (params.highPassHz >= 20f) cleanParams else null,
            confidence = 0.94f,
            safetyNote = "Original préservé · créé depuis le mode LIVE"
        )
    }

    fun buildSummaryLine(): String = buildString {
        if (params.highPassHz >= 20f) append("HPF ${params.highPassHz.toInt()}Hz · ")
        append("EQ ${signed(params.lowEqDb)}/${signed(params.midEqDb)}/${signed(params.highEqDb)}dB · ")
        append("Comp ${String.format(Locale.US, "%.1f", params.compRatio)}:1 · ")
        append("Lim ${String.format(Locale.US, "%.1f", params.limiterCeilingDb)}dB")
    }

    private fun signed(v: Float): String =
        if (v >= 0f) "+${String.format(Locale.US, "%.1f", v)}" else String.format(Locale.US, "%.1f", v)
}

/**
 * AtomicFile-backed store for user workflows created from Live Mode.
 * Emits updates via [workflows] so Live Console, Quick Actions, and Floating menus stay in sync.
 */
object LiveWorkflowStore {
    private const val FILE_NAME = "uao_live_workflows.json"

    private val _workflows = MutableStateFlow<List<LiveCustomWorkflow>>(emptyList())
    val workflows: StateFlow<List<LiveCustomWorkflow>> = _workflows.asStateFlow()

    fun load(dir: File): List<LiveCustomWorkflow> {
        val target = File(dir, FILE_NAME)
        if (!target.exists()) {
            _workflows.value = emptyList()
            return emptyList()
        }
        return runCatching {
            val raw = String(AtomicFile(target).readFully(), Charsets.UTF_8)
            val parsed = parseJson(raw)
            _workflows.value = parsed
            parsed
        }.getOrElse {
            _workflows.value
        }
    }

    fun saveAll(dir: File, items: List<LiveCustomWorkflow>) {
        dir.mkdirs()
        val target = File(dir, FILE_NAME)
        val payload = exportJson(items).toByteArray(Charsets.UTF_8)
        val atomic = AtomicFile(target)
        val fos = atomic.startWrite()
        try {
            fos.write(payload)
            fos.flush()
            runCatching { fos.fd.sync() }
            atomic.finishWrite(fos)
            _workflows.value = items
        } catch (e: Exception) {
            atomic.failWrite(fos)
            throw e
        }
    }

    fun addOrUpdate(dir: File, workflow: LiveCustomWorkflow): List<LiveCustomWorkflow> {
        val current = if (_workflows.value.isEmpty() && File(dir, FILE_NAME).exists()) load(dir) else _workflows.value
        val next = (listOf(workflow) + current.filterNot { it.id == workflow.id }).take(40)
        saveAll(dir, next)
        return next
    }

    fun delete(dir: File, id: String): List<LiveCustomWorkflow> {
        val current = if (_workflows.value.isEmpty() && File(dir, FILE_NAME).exists()) load(dir) else _workflows.value
        val next = current.filterNot { it.id == id }
        saveAll(dir, next)
        return next
    }

    fun exportJson(items: List<LiveCustomWorkflow>): String {
        val arr = JSONArray()
        for (wf in items) {
            arr.put(JSONObject().apply {
                put("id", wf.id)
                put("name", wf.name)
                put("description", wf.description)
                put("category", wf.category)
                put("targetModule", wf.targetModule.name)
                put("sourceTrackName", wf.sourceTrackName)
                put("presetId", wf.presetId)
                put("lastTelemetrySummary", wf.lastTelemetrySummary)
                put("createdAt", wf.createdAt)
                put("params", JSONObject().apply {
                    put("liveEnabled", wf.params.liveEnabled)
                    put("bypass", wf.params.bypass)
                    put("monoFoldDown", wf.params.monoFoldDown)
                    put("inputGainDb", wf.params.inputGainDb.toDouble())
                    put("lowEqDb", wf.params.lowEqDb.toDouble())
                    put("midEqDb", wf.params.midEqDb.toDouble())
                    put("highEqDb", wf.params.highEqDb.toDouble())
                    put("compThresholdDb", wf.params.compThresholdDb.toDouble())
                    put("compRatio", wf.params.compRatio.toDouble())
                    put("saturationDrive", wf.params.saturationDrive.toDouble())
                    put("limiterCeilingDb", wf.params.limiterCeilingDb.toDouble())
                    put("outputGainDb", wf.params.outputGainDb.toDouble())
                    put("highPassHz", wf.params.highPassHz.toDouble())
                    put("stereoWidth", wf.params.stereoWidth.toDouble())
                    put("targetLufs", wf.params.targetLufs.toDouble())
                    put("aiReactionSensitivity", wf.params.aiReactionSensitivity.toDouble())
                    put("fftSmoothing", wf.params.fftSmoothing.toDouble())
                })
            })
        }
        return arr.toString(2)
    }

    fun parseJson(raw: String): List<LiveCustomWorkflow> {
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pr = o.optJSONObject("params") ?: JSONObject()
                val modName = o.optString("targetModule", ModuleType.LIVE_CONSOLE.name)
                val targetMod = runCatching { ModuleType.valueOf(modName) }.getOrDefault(ModuleType.LIVE_CONSOLE)
                add(
                    LiveCustomWorkflow(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = PathSecurity.sanitizeBaseName(o.optString("name", "Workflow Live")).ifBlank { "Workflow Live" },
                        description = o.optString("description", ""),
                        category = o.optString("category", "Live"),
                        targetModule = targetMod,
                        sourceTrackName = o.optString("sourceTrackName", ""),
                        presetId = o.optString("presetId", "builtin_flat"),
                        lastTelemetrySummary = o.optString("lastTelemetrySummary", ""),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        params = LiveDspParams(
                            liveEnabled = pr.optBoolean("liveEnabled", true),
                            bypass = pr.optBoolean("bypass", false),
                            monoFoldDown = pr.optBoolean("monoFoldDown", false),
                            inputGainDb = pr.optDouble("inputGainDb", 0.0).toFloat(),
                            lowEqDb = pr.optDouble("lowEqDb", 0.0).toFloat(),
                            midEqDb = pr.optDouble("midEqDb", 0.0).toFloat(),
                            highEqDb = pr.optDouble("highEqDb", 0.0).toFloat(),
                            compThresholdDb = pr.optDouble("compThresholdDb", -14.0).toFloat(),
                            compRatio = pr.optDouble("compRatio", 2.0).toFloat(),
                            saturationDrive = pr.optDouble("saturationDrive", 0.0).toFloat(),
                            limiterCeilingDb = pr.optDouble("limiterCeilingDb", -0.5).toFloat(),
                            outputGainDb = pr.optDouble("outputGainDb", 0.0).toFloat(),
                            highPassHz = pr.optDouble("highPassHz", 0.0).toFloat().coerceIn(0f, 250f),
                            stereoWidth = pr.optDouble("stereoWidth", 1.0).toFloat().coerceIn(0f, 2.0f),
                            targetLufs = pr.optDouble("targetLufs", -14.0).toFloat().coerceIn(-24f, -6f),
                            aiReactionSensitivity = pr.optDouble("aiReactionSensitivity", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                            fftSmoothing = pr.optDouble("fftSmoothing", 0.65).toFloat().coerceIn(0.2f, 0.92f)
                        )
                    )
                )
            }
        }
    }
}
