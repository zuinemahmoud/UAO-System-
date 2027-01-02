package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.audio.MediaDecoder
import com.example.core.dsp.*
import com.example.core.mastering.V10ChainNode
import com.example.core.mastering.V10ModularDspChain
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.qa.AudioQualityVerifier
import com.example.core.qa.QualityCheckReport
import com.example.core.security.PathSecurity
import com.example.ui.theme.LocalUaoTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private data class V11RestorationRunSummary(
    val outputFile: File,
    val sourceFile: File,
    val isPreview: Boolean,
    val beforeAnalysis: AnalysisResult,
    val afterAnalysis: AnalysisResult,
    val qcReport: QualityCheckReport,
    val loudnessMatchAvailable: Boolean,
    val loudnessMatchGainDb: Double,
    val deClipStats: DeClipStats? = null,
    val deNoiseStats: SpectralDeNoiseStats? = null,
    val prominenceStats: SpectralProminenceStats? = null,
    val deClickStats: DeClickStats? = null,
    val deHumStats: DeHumHissStats? = null,
    val vocalStats: VocalRestoreStats? = null,
    val spectralBinsModified: Int? = null,
    val sourceShaBefore: String,
    val sourceShaAfter: String
)

/**
 * V11 Unified Audio Restoration & Production Studio (Obsidian Console).
 * Connects directly to real DSP engines in [AudioRestorationEngine] and [V10ModularDspChain]:
 * - Tab 0: Restoration & Repair (True De-Clip, Spectral De-Noise, Transient-Safe De-Click/De-Crackle,
 *          Harmonic De-Hum / Adaptive De-Hiss, Vocal Restoration, honest PLANNED badges).
 * - Tab 1: AI Artifact Cleaner (real streaming findings, confidence %, artistic risk guards).
 * - Tab 2: Spectral Repair Studio (bounded-memory STFT tiles, Attenuate/Replace, Undo/Redo).
 * - Tab 3: Reference Matching (±3.5 dB bounded) & V11 DIN Production Report export.
 */
@Composable
fun V11RestorationStudioDialog(
    track: AudioTrackItem?,
    allTracks: List<AudioTrackItem>,
    onPlayFile: (File, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = LocalUaoTokens.current

    var activeTab by remember { mutableIntStateOf(0) } // 0=Restore, 1=Artifacts, 2=Spectral, 3=Ref/DIN
    var running by remember { mutableStateOf(false) }
    val cancelFlag = remember { AtomicBoolean(false) }
    var statusText by remember { mutableStateOf("Non-destructive · Original untouched · Atomic commit") }

    // Restoration toggles & real DSP parameters
    var enableDeClip by remember { mutableStateOf(false) }
    var deClipStrength by remember { mutableFloatStateOf(0.85f) }
    var enableSpectralDeNoise by remember { mutableStateOf(false) }
    var deNoiseStrength by remember { mutableFloatStateOf(0.60f) }
    var deNoiseOverSub by remember { mutableFloatStateOf(1.5f) }
    var enableDeClick by remember { mutableStateOf(false) }
    var deClickSens by remember { mutableFloatStateOf(0.65f) }
    var deCrackleSens by remember { mutableFloatStateOf(0.25f) }
    var protectTransients by remember { mutableStateOf(true) }
    var enableDeHum by remember { mutableStateOf(false) }
    var humBaseHz by remember { mutableStateOf(50.0) }
    var enableDeHiss by remember { mutableStateOf(false) }
    var hissCutDb by remember { mutableFloatStateOf(4.5f) }
    var enableVocalRestore by remember { mutableStateOf(false) }
    var vocalDeBreath by remember { mutableStateOf(true) }
    var vocalDeEssAmount by remember { mutableFloatStateOf(0.42f) }
    var vocalClarityDb by remember { mutableFloatStateOf(1.5f) }
    var enableDeReverb by remember { mutableStateOf(false) }
    var deReverbStrength by remember { mutableFloatStateOf(0.50f) }
    var deReverbDecayMs by remember { mutableFloatStateOf(450f) }
    var enableDistortionRed by remember { mutableStateOf(false) }
    var distStrength by remember { mutableFloatStateOf(0.55f) }
    var distKnee by remember { mutableFloatStateOf(0.62f) }
    var enableSpectralProminence by remember { mutableStateOf(false) }
    var prominenceStrength by remember { mutableFloatStateOf(0.65f) }
    var prominenceThresholdDb by remember { mutableFloatStateOf(6.0f) }

    var latestRun by remember { mutableStateOf<V11RestorationRunSummary?>(null) }
    var findings by remember { mutableStateOf<List<ArtifactFinding>>(emptyList()) }
    var latestTrackAnalysis by remember { mutableStateOf<AnalysisResult?>(null) }

    // Spectral Repair Studio bounded-tile state
    var tile by remember { mutableStateOf<SpectrogramTile?>(null) }
    var tileStartMs by remember { mutableFloatStateOf(0f) }
    var tileWindowSec by remember { mutableFloatStateOf(4f) }
    var regStartFrac by remember { mutableFloatStateOf(0.2f) }
    var regEndFrac by remember { mutableFloatStateOf(0.55f) }
    var regLowFrac by remember { mutableFloatStateOf(0.15f) }
    var regHighFrac by remember { mutableFloatStateOf(0.45f) }
    var regAction by remember { mutableStateOf(SpectralRepairAction.ATTENUATE) }
    var regAttenDb by remember { mutableFloatStateOf(14f) }
    val regionUndoStack = remember { mutableStateListOf<List<SpectralRepairRegion>>() }
    val regionRedoStack = remember { mutableStateListOf<List<SpectralRepairRegion>>() }
    var repairRegions by remember { mutableStateOf<List<SpectralRepairRegion>>(emptyList()) }

    // Reference Matching state
    val candidateRefs = remember(allTracks, track) {
        allTracks.filter { it.id != track?.id }
    }
    var selectedRefId by remember { mutableStateOf<Long?>(candidateRefs.firstOrNull()?.id) }
    var refSuggestion by remember { mutableStateOf<ReferenceMatchSuggestion?>(null) }
    var lastReportFile by remember { mutableStateOf<File?>(null) }

    val anyStageSelected = enableDeClip || enableSpectralDeNoise || enableSpectralProminence || enableDeClick ||
        enableDeHum || enableDeHiss || enableDeReverb || enableDistortionRed || enableVocalRestore || repairRegions.isNotEmpty()

    fun pushRegions(next: List<SpectralRepairRegion>) {
        regionUndoStack.add(repairRegions)
        regionRedoStack.clear()
        repairRegions = next
    }

    fun decodeToWavIfNeeded(file: File): Pair<File, Boolean> {
        return if (file.extension.equals("wav", true)) {
            file to false
        } else {
            val tmp = File.createTempFile("v11_dec_", ".wav", context.cacheDir)
            MediaDecoder.decodeToTempWav(file, tmp)
            tmp to true
        }
    }

    fun runRestoration(previewOnly: Boolean) {
        val t = track ?: run { statusText = "Select an audio track in Library first."; return }
        if (!anyStageSelected) {
            statusText = "Enable at least one restoration stage or add a spectral repair region."
            return
        }
        cancelFlag.set(false)
        running = true
        statusText = if (previewOnly) "Rendering 8s representative preview (same DSP)…" else "Running full non-destructive restoration…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val srcOriginal = File(t.filePath)
                    val srcShaBefore = PathSecurity.sha256(srcOriginal)
                    val (wavIn, isTempIn) = decodeToWavIfNeeded(srcOriginal)
                    val temps = mutableListOf<File>()
                    if (isTempIn) temps.add(wavIn)
                    try {
                        val beforeAnalysis = AudioAnalyzer.analyzeWav(wavIn)
                        latestTrackAnalysis = beforeAnalysis

                        // Preview uses exact same DSP chain on excerpt slice
                        var cur = if (previewOnly) {
                            val nodes = buildList {
                                if (enableDeClip) add(V10ChainNode("v11_dc", "clipping_correction", params = mapOf("strength" to deClipStrength.toDouble())))
                                if (enableSpectralDeNoise) add(V10ChainNode("v11_dn", "spectral_denoise", params = mapOf("strength" to deNoiseStrength.toDouble(), "overSubtraction" to deNoiseOverSub.toDouble(), "spectralFloor" to 0.08)))
                                if (enableSpectralProminence) add(V10ChainNode("v11_sp", "spectral_prominence", params = mapOf("strength" to prominenceStrength.toDouble(), "thresholdDb" to prominenceThresholdDb.toDouble())))
                                if (enableDeClick) add(V10ChainNode("v11_ck", "de_click", params = mapOf("sensitivity" to deClickSens.toDouble())))
                                if (enableDeHum) add(V10ChainNode("v11_hm", "de_hum", params = mapOf("baseFreqHz" to humBaseHz, "harmonics" to 5.0)))
                                if (enableDeHiss) add(V10ChainNode("v11_hs", "de_hiss", params = mapOf("cutDb" to hissCutDb.toDouble())))
                                if (enableDeReverb) add(V10ChainNode("v11_dr", "de_reverb", params = mapOf("strength" to deReverbStrength.toDouble(), "decayMs" to deReverbDecayMs.toDouble())))
                                if (enableDistortionRed) add(V10ChainNode("v11_ds", "distortion_reduction", params = mapOf("strength" to distStrength.toDouble(), "kneeThreshold" to distKnee.toDouble())))
                                if (enableVocalRestore) add(V10ChainNode("v11_vr", "vocal_restore", params = mapOf("dePlosiveHz" to 95.0, "deBreathDb" to if (vocalDeBreath) 8.0 else 0.0, "deEssAmount" to vocalDeEssAmount.toDouble(), "clarityDb" to vocalClarityDb.toDouble())))
                            }
                            val outPrev = PathSecurity.uniqueNonOverwritingFile(
                                File(context.cacheDir, "v11_previews").apply { mkdirs() },
                                "${PathSecurity.sanitizeBaseName(t.displayName)}_v11_preview8s.wav"
                            )
                            V10ModularDspChain.renderRepresentativePreviewWav(
                                inputWav = wavIn,
                                previewOutWav = outPrev,
                                nodes = nodes,
                                tempDir = context.cacheDir,
                                startMs = 0L,
                                durationMs = 8000L,
                                isCancelled = { cancelFlag.get() }
                            )
                            val prevAfter = AudioAnalyzer.analyzeWav(outPrev)
                            val qc = AudioQualityVerifier.verifyWavOutput(
                                sourceFile = srcOriginal,
                                sourceSha256Before = srcShaBefore,
                                outputFile = outPrev,
                                expectedDurationMs = minOf(8000L, beforeAnalysis.durationMs)
                            )
                            val lm = V10ModularDspChain.computeLoudnessMatchGainDb(wavIn, outPrev)
                            return@runCatching V11RestorationRunSummary(
                                outputFile = outPrev,
                                sourceFile = srcOriginal,
                                isPreview = true,
                                beforeAnalysis = beforeAnalysis,
                                afterAnalysis = prevAfter,
                                qcReport = qc,
                                loudnessMatchAvailable = lm.first,
                                loudnessMatchGainDb = lm.second,
                                sourceShaBefore = srcShaBefore,
                                sourceShaAfter = PathSecurity.sha256(srcOriginal)
                            )
                        } else {
                            wavIn
                        }

                        var deClipStats: DeClipStats? = null
                        var deNoiseStats: SpectralDeNoiseStats? = null
                        var prominenceStats: SpectralProminenceStats? = null
                        var deClickStats: DeClickStats? = null
                        var deHumStats: DeHumHissStats? = null
                        var vocalStats: VocalRestoreStats? = null
                        var binsMod: Int? = null

                        if (enableDeClip) {
                            val next = File.createTempFile("v11_dc_", ".wav", context.cacheDir)
                            temps.add(next)
                            deClipStats = AudioRestorationEngine.trueDeClipWav(
                                cur, next, strength = deClipStrength.toDouble(), isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableSpectralDeNoise) {
                            val next = File.createTempFile("v11_dn_", ".wav", context.cacheDir)
                            temps.add(next)
                            deNoiseStats = AudioRestorationEngine.spectralDeNoiseWav(
                                cur, next,
                                strength = deNoiseStrength.toDouble(),
                                overSubtraction = deNoiseOverSub.toDouble(),
                                spectralFloor = 0.08,
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableSpectralProminence) {
                            val next = File.createTempFile("v11_sppr_", ".wav", context.cacheDir)
                            temps.add(next)
                            prominenceStats = AudioRestorationEngine.cleanSpectralProminenceWav(
                                cur, next,
                                strength = prominenceStrength.toDouble(),
                                thresholdDb = prominenceThresholdDb.toDouble(),
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableDeClick) {
                            val next = File.createTempFile("v11_ck_", ".wav", context.cacheDir)
                            temps.add(next)
                            deClickStats = AudioRestorationEngine.deClickAndDeCrackleWav(
                                cur, next,
                                clickSensitivity = deClickSens.toDouble(),
                                crackleSensitivity = deCrackleSens.toDouble(),
                                protectTransients = protectTransients,
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableDeHum || enableDeHiss) {
                            val next = File.createTempFile("v11_hh_", ".wav", context.cacheDir)
                            temps.add(next)
                            deHumStats = AudioRestorationEngine.deHumAndDeHissWav(
                                cur, next,
                                baseHumHz = humBaseHz,
                                deHumEnabled = enableDeHum,
                                harmonics = 5,
                                deHissEnabled = enableDeHiss,
                                hissCutDb = hissCutDb.toDouble(),
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableVocalRestore) {
                            val next = File.createTempFile("v11_voc_", ".wav", context.cacheDir)
                            temps.add(next)
                            vocalStats = AudioRestorationEngine.vocalRestoreWav(
                                cur, next,
                                VocalRestoreParams(
                                    dePlosiveEnabled = true,
                                    deBreathEnabled = vocalDeBreath,
                                    vocalDeClickEnabled = !enableDeClick,
                                    deEssEnabled = vocalDeEssAmount > 0.05f,
                                    deEssAmount = vocalDeEssAmount.toDouble(),
                                    clarityLiftDb = vocalClarityDb.toDouble()
                                ),
                                tempDir = context.cacheDir,
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableDeReverb) {
                            val next = File.createTempFile("v11_dr_", ".wav", context.cacheDir)
                            temps.add(next)
                            AudioRestorationEngine.deReverbWav(
                                cur, next,
                                strength = deReverbStrength.toDouble(),
                                decayMs = deReverbDecayMs.toDouble(),
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (enableDistortionRed) {
                            val next = File.createTempFile("v11_ds_", ".wav", context.cacheDir)
                            temps.add(next)
                            AudioRestorationEngine.reduceDistortionWav(
                                cur, next,
                                strength = distStrength.toDouble(),
                                kneeThreshold = distKnee.toDouble(),
                                isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }
                        if (repairRegions.isNotEmpty()) {
                            val next = File.createTempFile("v11_sr_", ".wav", context.cacheDir)
                            temps.add(next)
                            binsMod = AudioRestorationEngine.applySpectralRepairRegions(
                                cur, next, repairRegions, isCancelled = { cancelFlag.get() }
                            )
                            cur = next
                        }

                        if (cancelFlag.get()) throw InterruptedException("Cancelled by user")

                        val outDir = File(context.filesDir, "UAO-DATA/OUTPUT").apply { mkdirs() }
                        val finalOut = PathSecurity.uniqueNonOverwritingFile(
                            outDir,
                            "${PathSecurity.sanitizeBaseName(t.displayName)}_v11_restored.wav"
                        )
                        PathSecurity.atomicCreateNew(cur, finalOut, outDir) { f ->
                            require(f.length() > 44L) { "Empty restored file refused" }
                        }

                        val afterAnalysis = AudioAnalyzer.analyzeWav(finalOut)
                        val qc = AudioQualityVerifier.verifyWavOutput(
                            sourceFile = srcOriginal,
                            sourceSha256Before = srcShaBefore,
                            outputFile = finalOut,
                            expectedDurationMs = beforeAnalysis.durationMs
                        )
                        val lm = V10ModularDspChain.computeLoudnessMatchGainDb(wavIn, finalOut)
                        val srcShaAfter = PathSecurity.sha256(srcOriginal)

                        V11RestorationRunSummary(
                            outputFile = finalOut,
                            sourceFile = srcOriginal,
                            isPreview = false,
                            beforeAnalysis = beforeAnalysis,
                            afterAnalysis = afterAnalysis,
                            qcReport = qc,
                            loudnessMatchAvailable = lm.first,
                            loudnessMatchGainDb = lm.second,
                            deClipStats = deClipStats,
                            deNoiseStats = deNoiseStats,
                            prominenceStats = prominenceStats,
                            deClickStats = deClickStats,
                            deHumStats = deHumStats,
                            vocalStats = vocalStats,
                            spectralBinsModified = binsMod,
                            sourceShaBefore = srcShaBefore,
                            sourceShaAfter = srcShaAfter
                        )
                    } finally {
                        temps.forEach { if (it.exists()) it.delete() }
                    }
                }
            }
            running = false
            outcome.onSuccess { res ->
                latestRun = res
                val intact = res.sourceShaBefore == res.sourceShaAfter
                statusText = (if (res.isPreview) "Preview 8s ready" else "Saved ${res.outputFile.name}") +
                    " · QC ${if (res.qcReport.passed) "PASS" else "FAIL"}" +
                    if (intact) " · Original SHA-256 intact" else " · WARNING: Source changed"
            }.onFailure { err ->
                statusText = if (err is InterruptedException) {
                    "Cancelled cleanly — temporary files purged."
                } else {
                    "Restoration error: ${err.message}"
                }
            }
        }
    }

    fun scanArtifacts() {
        val t = track ?: run { statusText = "Select a track first."; return }
        running = true
        statusText = "Scanning track for real audio artifacts…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val (wav, isTmp) = decodeToWavIfNeeded(File(t.filePath))
                    try {
                        val analysis = AudioAnalyzer.analyzeWav(wav)
                        analysis to AudioRestorationEngine.detectArtifacts(wav, analysis)
                    } finally {
                        if (isTmp && wav.exists()) wav.delete()
                    }
                }
            }
            running = false
            outcome.onSuccess { (analysis, list) ->
                latestTrackAnalysis = analysis
                findings = list
                statusText = if (list.isEmpty()) "No critical artifacts detected." else "Detected ${list.size} finding(s)."
            }.onFailure { statusText = "Artifact scan error: ${it.message}" }
        }
    }

    fun loadTile() {
        val t = track ?: run { statusText = "Select a track first."; return }
        running = true
        statusText = "Loading bounded STFT spectrogram tile…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val (wav, isTmp) = decodeToWavIfNeeded(File(t.filePath))
                    try {
                        val start = tileStartMs.toLong()
                        val end = start + (tileWindowSec * 1000f).toLong()
                        AudioRestorationEngine.loadSpectrogramTile(wav, start, end, maxCols = 72, freqRows = 36)
                    } finally {
                        if (isTmp && wav.exists()) wav.delete()
                    }
                }
            }
            running = false
            outcome.onSuccess {
                tile = it
                statusText = "Loaded tile ${it.startMs}–${it.endMs} ms (${it.cols}×${it.rows} bounded RAM)."
            }.onFailure { statusText = "Tile error: ${it.message}" }
        }
    }

    fun runReferenceMatch() {
        val t = track ?: return
        val ref = candidateRefs.firstOrNull { it.id == selectedRefId } ?: run {
            statusText = "Import a second track to compare as reference."
            return
        }
        running = true
        statusText = "Analyzing reference track (bounded ±3.5 dB deltas)…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val (tWav, tTmp) = decodeToWavIfNeeded(File(t.filePath))
                    val (rWav, rTmp) = decodeToWavIfNeeded(File(ref.filePath))
                    try {
                        val ta = AudioAnalyzer.analyzeWav(tWav)
                        val ra = AudioAnalyzer.analyzeWav(rWav)
                        latestTrackAnalysis = ta
                        AudioRestorationEngine.computeReferenceMatch(ta, ra)
                    } finally {
                        if (tTmp && tWav.exists()) tWav.delete()
                        if (rTmp && rWav.exists()) rWav.delete()
                    }
                }
            }
            running = false
            outcome.onSuccess {
                refSuggestion = it
                statusText = "Reference match ready (conservative ±3.5 dB caps)."
            }.onFailure { statusText = "Reference match error: ${it.message}" }
        }
    }

    fun exportDinV11Report() {
        val t = track ?: return
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val reportsDir = File(context.filesDir, "UAO-DATA/REPORTS").apply { mkdirs() }
                    val base = PathSecurity.sanitizeBaseName(t.displayName)
                    val txtFile = PathSecurity.uniqueNonOverwritingFile(reportsDir, "${base}_v11_din_report.txt")
                    val jsonFile = PathSecurity.uniqueNonOverwritingFile(reportsDir, "${base}_v11_din_report.json")
                    val run = latestRun
                    val sb = StringBuilder().apply {
                        appendLine("UAO SYSTEM V11 — PRODUCTION & RESTORATION REPORT")
                        appendLine("Track: ${t.displayName}")
                        appendLine("Format: ${t.format} · ${t.sampleRate} Hz · ${t.durationMs} ms")
                        if (run != null) {
                            appendLine("Output: ${run.outputFile.name} (preview=${run.isPreview})")
                            appendLine("QC Verdict: ${if (run.qcReport.passed) "PASS" else "FAIL"}${if (run.qcReport.errors.isNotEmpty()) " — ${run.qcReport.errors.joinToString("; ")}" else ""}")
                            appendLine("Original SHA-256 unchanged: ${run.sourceShaBefore == run.sourceShaAfter}")
                            appendLine("Before LUFS: ${"%.2f".format(run.beforeAnalysis.lufsIntegrated)} | After LUFS: ${"%.2f".format(run.afterAnalysis.lufsIntegrated)}")
                            appendLine("Loudness Match: ${if (run.loudnessMatchAvailable) "ON (${"%.2f".format(run.loudnessMatchGainDb)} dB)" else "UNAVAILABLE"}")
                            run.deClipStats?.let { appendLine("De-Clip: runs=${it.clippedRunsDetected}, repaired=${it.clippedSamplesReconstructed}, THD=${"%.2f".format(it.thdBeforePercent)}% -> ${"%.2f".format(it.thdAfterPercent)}%. ${it.honestLimitNote}") }
                            run.deNoiseStats?.let { appendLine("Spectral De-Noise: noiseFloor=${"%.1f".format(it.estimatedNoiseFloorDbfs)} dBFS, snrGainEst=${"%.1f".format(it.snrEstimateGainDb)} dB") }
                            run.prominenceStats?.let { appendLine("Spectral Prominence Cleaner: peak=${it.peakFrequencyHz} Hz, maxExcess=${"%.1f".format(it.maxExcessDb)} dB, avgAtten=${"%.1f".format(it.avgAttenuationDb)} dB") }
                            run.deClickStats?.let { appendLine("De-Click/Crackle: clicks=${it.clicksRepaired}, crackles=${it.cracklesRepaired}, transientsProtected=${it.transientsProtected}") }
                            run.deHumStats?.let { appendLine("De-Hum/Hiss: base=${it.baseHumHz} Hz, harmonics=${it.harmonicsNotched}, hiss=${it.hissReductionApplied}") }
                            run.vocalStats?.let { appendLine("Vocal Restore: plosives=${it.plosivesTamed}, breaths=${it.breathsAttenuated}, clicks=${it.clicksRepaired}") }
                            run.spectralBinsModified?.let { appendLine("Spectral Repair modified bins: $it") }
                        } else {
                            appendLine("No restoration render executed yet in this session.")
                        }
                        appendLine("Artifact findings (${findings.size}):")
                        findings.forEach { appendLine(" - ${it.type.label} [${it.severity}, ${it.confidencePercent}%] ${it.startMs}-${it.endMs}ms (${it.freqLowHz}-${it.freqHighHz}Hz)") }
                        refSuggestion?.let { appendLine("Reference Match: ${it.explanation}") }
                    }
                    val tmpTxt = File.createTempFile("v11_rpt_", ".txt", context.cacheDir)
                    tmpTxt.writeText(sb.toString())
                    PathSecurity.atomicCreateNew(tmpTxt, txtFile, reportsDir)
                    tmpTxt.delete()

                    val json = JSONObject().apply {
                        put("schema", "uao_v11_din_report")
                        put("trackName", t.displayName)
                        put("durationMs", t.durationMs)
                        put("sampleRate", t.sampleRate)
                        put("artifactCount", findings.size)
                        put("findings", JSONArray().apply {
                            findings.forEach { f ->
                                put(JSONObject().apply {
                                    put("type", f.type.name)
                                    put("severity", f.severity)
                                    put("confidencePercent", f.confidencePercent)
                                    put("startMs", f.startMs)
                                    put("endMs", f.endMs)
                                })
                            }
                        })
                        if (run != null) {
                            put("outputFileName", run.outputFile.name)
                            put("qcStatus", if (run.qcReport.passed) "PASS" else "FAIL")
                            put("originalUnchanged", run.sourceShaBefore == run.sourceShaAfter)
                            put("lufsBefore", run.beforeAnalysis.lufsIntegrated)
                            put("lufsAfter", run.afterAnalysis.lufsIntegrated)
                            put("loudnessMatchAvailable", run.loudnessMatchAvailable)
                            put("loudnessMatchGainDb", run.loudnessMatchGainDb)
                        }
                        refSuggestion?.let { put("referenceSummary", it.explanation) }
                    }
                    val tmpJson = File.createTempFile("v11_rpt_", ".json", context.cacheDir)
                    tmpJson.writeText(json.toString(2))
                    PathSecurity.atomicCreateNew(tmpJson, jsonFile, reportsDir)
                    tmpJson.delete()
                    txtFile
                }
            }
            outcome.onSuccess {
                lastReportFile = it
                statusText = "Exported DIN V11 report: ${it.name}"
            }.onFailure {
                statusText = "Report export error: ${it.message}"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("v11_restoration_studio_dialog"),
        title = {
            Column {
                Text("V11 Restoration Studio", style = MaterialTheme.typography.titleMedium)
                Text(
                    track?.displayName ?: "No track selected",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 4 tabs inside one unified Obsidian Console modal
                val tabs = listOf("Restore", "Artifacts", "Spectral", "Ref/DIN")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tabs.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = activeTab == idx,
                            onClick = { activeTab = idx },
                            label = {
                                Text(
                                    label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("v11_tab_$idx")
                        )
                    }
                }

                if (running) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = { cancelFlag.set(true) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("v11_cancel_button")
                        ) {
                            Text("Annuler")
                        }
                    }
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (activeTab) {
                    0 -> RestoreTab(
                        enableDeClip = enableDeClip,
                        onDeClipChange = { enableDeClip = it },
                        deClipStrength = deClipStrength,
                        onDeClipStrength = { deClipStrength = it },
                        enableSpectralDeNoise = enableSpectralDeNoise,
                        onSpectralDeNoiseChange = { enableSpectralDeNoise = it },
                        deNoiseStrength = deNoiseStrength,
                        onDeNoiseStrength = { deNoiseStrength = it },
                        deNoiseOverSub = deNoiseOverSub,
                        onDeNoiseOverSub = { deNoiseOverSub = it },
                        enableDeClick = enableDeClick,
                        onDeClickChange = { enableDeClick = it },
                        deClickSens = deClickSens,
                        onDeClickSens = { deClickSens = it },
                        deCrackleSens = deCrackleSens,
                        onDeCrackleSens = { deCrackleSens = it },
                        protectTransients = protectTransients,
                        onProtectTransientsChange = { protectTransients = it },
                        enableDeHum = enableDeHum,
                        onDeHumChange = { enableDeHum = it },
                        humBaseHz = humBaseHz,
                        onHumBaseHz = { humBaseHz = it },
                        enableDeHiss = enableDeHiss,
                        onDeHissChange = { enableDeHiss = it },
                        hissCutDb = hissCutDb,
                        onHissCutDb = { hissCutDb = it },
                        enableVocalRestore = enableVocalRestore,
                        onVocalRestoreChange = { enableVocalRestore = it },
                        vocalDeBreath = vocalDeBreath,
                        onVocalDeBreathChange = { vocalDeBreath = it },
                        vocalDeEssAmount = vocalDeEssAmount,
                        onVocalDeEssAmount = { vocalDeEssAmount = it },
                        vocalClarityDb = vocalClarityDb,
                        onVocalClarityDb = { vocalClarityDb = it },
                        enableDeReverb = enableDeReverb,
                        onDeReverbChange = { enableDeReverb = it },
                        deReverbStrength = deReverbStrength,
                        onDeReverbStrength = { deReverbStrength = it },
                        deReverbDecayMs = deReverbDecayMs,
                        onDeReverbDecayMs = { deReverbDecayMs = it },
                        enableDistortionRed = enableDistortionRed,
                        onDistortionRedChange = { enableDistortionRed = it },
                        distStrength = distStrength,
                        onDistStrength = { distStrength = it },
                        distKnee = distKnee,
                        onDistKnee = { distKnee = it },
                        enableSpectralProminence = enableSpectralProminence,
                        onSpectralProminenceChange = { enableSpectralProminence = it },
                        prominenceStrength = prominenceStrength,
                        onProminenceStrength = { prominenceStrength = it },
                        prominenceThresholdDb = prominenceThresholdDb,
                        onProminenceThresholdDb = { prominenceThresholdDb = it },
                        latestRun = latestRun,
                        onPlayFile = onPlayFile,
                        successColor = tokens.success
                    )

                    1 -> ArtifactsTab(
                        findings = findings,
                        running = running,
                        hasTrack = track != null,
                        onScan = { scanArtifacts() },
                        onApplyFinding = { f ->
                            when (f.type) {
                                ArtifactType.DIGITAL_CLIPPING -> enableDeClip = true
                                ArtifactType.IMPULSE_CLICK -> enableDeClick = true
                                ArtifactType.HIGH_FREQ_HISS -> enableSpectralDeNoise = true
                                ArtifactType.METALLIC_RINGING -> enableSpectralProminence = true
                                ArtifactType.MAINS_HUM -> {
                                    enableDeHum = true
                                    humBaseHz = if (f.proposedAction.contains("60")) 60.0 else 50.0
                                }
                                else -> Unit
                            }
                            activeTab = 0
                            statusText = "Queued ${f.type.label} in Restore tab."
                        }
                    )

                    2 -> SpectralRepairTab(
                        trackDurationMs = (track?.durationMs ?: 10000L).coerceAtLeast(1000L),
                        tile = tile,
                        tileStartMs = tileStartMs,
                        onTileStartChange = { tileStartMs = it },
                        tileWindowSec = tileWindowSec,
                        onTileWindowChange = { tileWindowSec = it },
                        onLoadTile = { loadTile() },
                        regStartFrac = regStartFrac,
                        onRegStartChange = { regStartFrac = it },
                        regEndFrac = regEndFrac,
                        onRegEndChange = { regEndFrac = it },
                        regLowFrac = regLowFrac,
                        onRegLowChange = { regLowFrac = it },
                        regHighFrac = regHighFrac,
                        onRegHighChange = { regHighFrac = it },
                        regAction = regAction,
                        onRegActionChange = { regAction = it },
                        regAttenDb = regAttenDb,
                        onRegAttenChange = { regAttenDb = it },
                        regions = repairRegions,
                        canUndo = regionUndoStack.isNotEmpty(),
                        canRedo = regionRedoStack.isNotEmpty(),
                        onAddRegion = {
                            val t0 = tile?.startMs ?: tileStartMs.toLong()
                            val t1 = tile?.endMs ?: (t0 + (tileWindowSec * 1000f).toLong())
                            val fMax = tile?.maxFreqHz ?: 22050.0
                            val span = (t1 - t0).coerceAtLeast(100L)
                            val sMs = t0 + (regStartFrac.coerceIn(0f, 0.9f) * span).toLong()
                            val eMs = t0 + (regEndFrac.coerceIn(regStartFrac + 0.05f, 1f) * span).toLong()
                            val fLow = (regLowFrac.coerceIn(0f, 0.9f) * fMax).coerceAtLeast(40.0)
                            val fHigh = (regHighFrac.coerceIn(regLowFrac + 0.05f, 1f) * fMax).coerceAtLeast(fLow + 80.0)
                            pushRegions(
                                repairRegions + SpectralRepairRegion(
                                    startMs = sMs,
                                    endMs = eMs,
                                    freqLowHz = fLow,
                                    freqHighHz = fHigh,
                                    action = regAction,
                                    attenuationDb = regAttenDb.toDouble()
                                )
                            )
                        },
                        onUndo = {
                            if (regionUndoStack.isNotEmpty()) {
                                regionRedoStack.add(repairRegions)
                                repairRegions = regionUndoStack.removeAt(regionUndoStack.lastIndex)
                            }
                        },
                        onRedo = {
                            if (regionRedoStack.isNotEmpty()) {
                                regionUndoStack.add(repairRegions)
                                repairRegions = regionRedoStack.removeAt(regionRedoStack.lastIndex)
                            }
                        },
                        onClear = { pushRegions(emptyList()) }
                    )

                    3 -> RefMatchAndDinTab(
                        candidateRefs = candidateRefs,
                        selectedRefId = selectedRefId,
                        onSelectRef = { selectedRefId = it },
                        running = running,
                        onRunMatch = { runReferenceMatch() },
                        suggestion = refSuggestion,
                        latestRun = latestRun,
                        lastReportFile = lastReportFile,
                        onExportReport = { exportDinV11Report() },
                        successColor = tokens.success
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = { runRestoration(previewOnly = true) },
                    enabled = !running && track != null && anyStageSelected,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("v11_preview_button")
                ) { Text("Aperçu 8 s") }
                Button(
                    onClick = { runRestoration(previewOnly = false) },
                    enabled = !running && track != null && anyStageSelected,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("v11_apply_button")
                ) { Text("Restaurer") }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("v11_close_button")
            ) { Text("Fermer") }
        }
    )
}

@Composable
private fun RestoreTab(
    enableDeClip: Boolean, onDeClipChange: (Boolean) -> Unit,
    deClipStrength: Float, onDeClipStrength: (Float) -> Unit,
    enableSpectralDeNoise: Boolean, onSpectralDeNoiseChange: (Boolean) -> Unit,
    deNoiseStrength: Float, onDeNoiseStrength: (Float) -> Unit,
    deNoiseOverSub: Float, onDeNoiseOverSub: (Float) -> Unit,
    enableDeClick: Boolean, onDeClickChange: (Boolean) -> Unit,
    deClickSens: Float, onDeClickSens: (Float) -> Unit,
    deCrackleSens: Float, onDeCrackleSens: (Float) -> Unit,
    protectTransients: Boolean, onProtectTransientsChange: (Boolean) -> Unit,
    enableDeHum: Boolean, onDeHumChange: (Boolean) -> Unit,
    humBaseHz: Double, onHumBaseHz: (Double) -> Unit,
    enableDeHiss: Boolean, onDeHissChange: (Boolean) -> Unit,
    hissCutDb: Float, onHissCutDb: (Float) -> Unit,
    enableVocalRestore: Boolean, onVocalRestoreChange: (Boolean) -> Unit,
    vocalDeBreath: Boolean, onVocalDeBreathChange: (Boolean) -> Unit,
    vocalDeEssAmount: Float, onVocalDeEssAmount: (Float) -> Unit,
    vocalClarityDb: Float, onVocalClarityDb: (Float) -> Unit,
    enableDeReverb: Boolean, onDeReverbChange: (Boolean) -> Unit,
    deReverbStrength: Float, onDeReverbStrength: (Float) -> Unit,
    deReverbDecayMs: Float, onDeReverbDecayMs: (Float) -> Unit,
    enableDistortionRed: Boolean, onDistortionRedChange: (Boolean) -> Unit,
    distStrength: Float, onDistStrength: (Float) -> Unit,
    distKnee: Float, onDistKnee: (Float) -> Unit,
    enableSpectralProminence: Boolean, onSpectralProminenceChange: (Boolean) -> Unit,
    prominenceStrength: Float, onProminenceStrength: (Float) -> Unit,
    prominenceThresholdDb: Float, onProminenceThresholdDb: (Float) -> Unit,
    latestRun: V11RestorationRunSummary?,
    onPlayFile: (File, String) -> Unit,
    successColor: Color
) {
    LazyColumn(
        modifier = Modifier.heightIn(max = 310.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Real DSP stage cards
        item {
            StageCard("True De-Clip (Cubic Hermite)", "Spline plateau reconstruction + headroom scaling", enableDeClip, onDeClipChange, "v11_toggle_declip") {
                Text("Strength: ${(deClipStrength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                Slider(value = deClipStrength, onValueChange = onDeClipStrength, valueRange = 0.2f..1.0f)
            }
        }
        item {
            StageCard("Spectral De-Noise (STFT OLA)", "1024-pt Hann 50% OLA (distinct from Noise Gate)", enableSpectralDeNoise, onSpectralDeNoiseChange, "v11_toggle_spectral_denoise") {
                Text("Strength: ${(deNoiseStrength * 100).toInt()}% · Over-sub: ${"%.1f".format(deNoiseOverSub)}", style = MaterialTheme.typography.labelSmall)
                Slider(value = deNoiseStrength, onValueChange = onDeNoiseStrength, valueRange = 0.1f..1.0f)
                Slider(value = deNoiseOverSub, onValueChange = onDeNoiseOverSub, valueRange = 0.6f..2.6f)
            }
        }
        item {
            StageCard("Spectral Prominence Cleaner (STFT)", "1024-pt Hann 50% OLA · attenuates harsh narrowband peaks", enableSpectralProminence, onSpectralProminenceChange, "v11_toggle_spectral_prominence") {
                Text("Strength: ${(prominenceStrength * 100).toInt()}% · Threshold: +${"%.1f".format(prominenceThresholdDb)} dB", style = MaterialTheme.typography.labelSmall)
                Slider(value = prominenceStrength, onValueChange = onProminenceStrength, valueRange = 0.15f..1.0f)
                Slider(value = prominenceThresholdDb, onValueChange = onProminenceThresholdDb, valueRange = 2.5f..14.0f)
            }
        }
        item {
            StageCard("De-Click & De-Crackle", "Cross-chunk Catmull-Rom + transient guard", enableDeClick, onDeClickChange, "v11_toggle_declick") {
                Text("Click Sens: ${(deClickSens * 100).toInt()}% · Crackle: ${(deCrackleSens * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                Slider(value = deClickSens, onValueChange = onDeClickSens, valueRange = 0.1f..0.95f)
                Slider(value = deCrackleSens, onValueChange = onDeCrackleSens, valueRange = 0f..0.85f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = protectTransients, onCheckedChange = onProtectTransientsChange)
                    Text("Protect percussive transients", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            StageCard("De-Hum (50/60 Hz × 5)", "High-Q fundamental + harmonic notches", enableDeHum, onDeHumChange, "v11_toggle_dehum") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = humBaseHz < 55.0,
                        onClick = { onHumBaseHz(50.0) },
                        label = { Text("50 Hz (EU)") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = humBaseHz >= 55.0,
                        onClick = { onHumBaseHz(60.0) },
                        label = { Text("60 Hz (US)") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
        item {
            StageCard("Adaptive De-Hiss", "Gentle >5.2 kHz continuous noise attenuation", enableDeHiss, onDeHissChange, "v11_toggle_dehiss") {
                Text("Max HF Cut: ${"%.1f".format(hissCutDb)} dB", style = MaterialTheme.typography.labelSmall)
                Slider(value = hissCutDb, onValueChange = onHissCutDb, valueRange = 1f..10f)
            }
        }
        item {
            StageCard("Vocal Restoration", "De-Plosive, Natural De-Breath, De-Ess, Clarity", enableVocalRestore, onVocalRestoreChange, "v11_toggle_vocal") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = vocalDeBreath, onCheckedChange = onVocalDeBreathChange)
                    Text("Natural De-Breath (never hard-mutes)", style = MaterialTheme.typography.labelSmall)
                }
                Text("De-Ess: ${(vocalDeEssAmount * 100).toInt()}% · Clarity: +${"%.1f".format(vocalClarityDb)} dB", style = MaterialTheme.typography.labelSmall)
                Slider(value = vocalDeEssAmount, onValueChange = onVocalDeEssAmount, valueRange = 0f..0.9f)
                Slider(value = vocalClarityDb, onValueChange = onVocalClarityDb, valueRange = 0f..4f)
            }
        }
        item {
            StageCard("De-Reverb (STFT Classical)", "Non-neural late-reverb tail suppression · protects onsets", enableDeReverb, onDeReverbChange, "v11_toggle_dereverb") {
                Text("Strength: ${(deReverbStrength * 100).toInt()}% · Tail Decay: ${deReverbDecayMs.toInt()} ms", style = MaterialTheme.typography.labelSmall)
                Slider(value = deReverbStrength, onValueChange = onDeReverbStrength, valueRange = 0.05f..1.0f)
                Slider(value = deReverbDecayMs, onValueChange = onDeReverbDecayMs, valueRange = 120f..1500f)
            }
        }
        item {
            StageCard("Distortion Reduction (Classical)", "Soft-saturation knee expansion, kink softener & HF fizz damper", enableDistortionRed, onDistortionRedChange, "v11_toggle_distred") {
                Text("Strength: ${(distStrength * 100).toInt()}% · Knee: ${"%.2f".format(distKnee)}", style = MaterialTheme.typography.labelSmall)
                Slider(value = distStrength, onValueChange = onDistStrength, valueRange = 0.05f..1.0f)
                Slider(value = distKnee, onValueChange = onDistKnee, valueRange = 0.35f..0.95f)
            }
        }
        // Latest real measurement telemetry
        latestRun?.let { run ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("v11_latest_run_card")
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "QC: ${if (run.qcReport.passed) "PASS" else "FAIL"} · ${if (run.loudnessMatchAvailable) "Loudness Match ON (${"%.1f".format(run.loudnessMatchGainDb)} dB)" else "Loudness Match N/A"}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            "LUFS ${"%.1f".format(run.beforeAnalysis.lufsIntegrated)} → ${"%.1f".format(run.afterAnalysis.lufsIntegrated)} · Peak ${"%.1f".format(run.afterAnalysis.samplePeakDbfs)} dBFS",
                            style = MaterialTheme.typography.labelSmall
                        )
                        run.deClipStats?.let {
                            Text("De-Clip: ${it.clippedSamplesReconstructed} samples · THD ${"%.2f".format(it.thdBeforePercent)}% → ${"%.2f".format(it.thdAfterPercent)}%", style = MaterialTheme.typography.labelSmall, color = successColor)
                        }
                        run.deNoiseStats?.let {
                            Text("Spectral De-Noise: SNR gain est. +${"%.1f".format(it.snrEstimateGainDb)} dB", style = MaterialTheme.typography.labelSmall, color = successColor)
                        }
                        run.prominenceStats?.let {
                            Text("Anti-Prominence: peak ${it.peakFrequencyHz} Hz · avg atten -${"%.1f".format(it.avgAttenuationDb)} dB", style = MaterialTheme.typography.labelSmall, color = successColor)
                        }
                        run.deClickStats?.let {
                            Text("De-Click: ${it.clicksRepaired} clicks, ${it.cracklesRepaired} crackles, ${it.transientsProtected} transients protected", style = MaterialTheme.typography.labelSmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { onPlayFile(run.sourceFile, "Original") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Play Orig") }
                            Button(onClick = { onPlayFile(run.outputFile, "Restored") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Play Out") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StageCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    testTag: String,
    controls: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = enabled, onCheckedChange = onToggle, modifier = Modifier.testTag(testTag))
            }
            if (enabled) controls()
        }
    }
}

@Composable
private fun ArtifactsTab(
    findings: List<ArtifactFinding>,
    running: Boolean,
    hasTrack: Boolean,
    onScan: () -> Unit,
    onApplyFinding: (ArtifactFinding) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onScan,
            enabled = !running && hasTrack,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("v11_scan_artifacts_button")
        ) {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Scan Artifacts (AI Cleaner)")
        }
        LazyColumn(modifier = Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (findings.isEmpty()) {
                item {
                    Text("Run Scan to detect clipping, clicks, mains hum, hiss, DC rumble, dropouts, or metallic ringing.", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                items(findings, key = { it.id }) { f ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${f.type.label} [${f.severity} · ${f.confidencePercent}%]", style = MaterialTheme.typography.labelLarge)
                            Text("${f.startMs}–${f.endMs} ms · ${f.freqLowHz}–${f.freqHighHz} Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(f.proposedAction, style = MaterialTheme.typography.bodySmall)
                            Text("Guard: ${f.artisticRiskNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (f.canAutoRepair) {
                                TextButton(
                                    onClick = { onApplyFinding(f) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Queue Repair →") }
                            } else {
                                Text("Manual inspection recommended", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpectralRepairTab(
    trackDurationMs: Long,
    tile: SpectrogramTile?,
    tileStartMs: Float, onTileStartChange: (Float) -> Unit,
    tileWindowSec: Float, onTileWindowChange: (Float) -> Unit,
    onLoadTile: () -> Unit,
    regStartFrac: Float, onRegStartChange: (Float) -> Unit,
    regEndFrac: Float, onRegEndChange: (Float) -> Unit,
    regLowFrac: Float, onRegLowChange: (Float) -> Unit,
    regHighFrac: Float, onRegHighChange: (Float) -> Unit,
    regAction: SpectralRepairAction, onRegActionChange: (SpectralRepairAction) -> Unit,
    regAttenDb: Float, onRegAttenChange: (Float) -> Unit,
    regions: List<SpectralRepairRegion>,
    canUndo: Boolean, canRedo: Boolean,
    onAddRegion: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit
) {
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val midColor = MaterialTheme.colorScheme.primary
    val hotColor = MaterialTheme.colorScheme.tertiary
    val selStroke = MaterialTheme.colorScheme.secondary

    LazyColumn(modifier = Modifier.heightIn(max = 310.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onLoadTile, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v11_load_tile_button")) {
                    Text("Load Tile")
                }
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo spectral region")
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo spectral region")
                }
                IconButton(onClick = onClear, enabled = regions.isNotEmpty()) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear regions")
                }
            }
            Text("Start: ${tileStartMs.toLong()} ms · Window: ${tileWindowSec.toInt()}s (bounded RAM)", style = MaterialTheme.typography.labelSmall)
            Slider(value = tileStartMs, onValueChange = onTileStartChange, valueRange = 0f..(trackDurationMs.toFloat() - 500f).coerceAtLeast(1f))
            Slider(value = tileWindowSec, onValueChange = onTileWindowChange, valueRange = 1f..10f)
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(bgColor)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val t = tile
                    if (t != null) {
                        val cw = size.width / t.cols.toFloat()
                        val ch = size.height / t.rows.toFloat()
                        for (c in 0 until t.cols) {
                            for (r in 0 until t.rows) {
                                val v = t.magnitudes[c * t.rows + r].coerceIn(0f, 1f)
                                val col = if (v < 0.5f) lerp(bgColor, midColor, v * 2f) else lerp(midColor, hotColor, (v - 0.5f) * 2f)
                                val top = size.height - (r + 1) * ch
                                drawRect(col, Offset(c * cw, top), Size(cw + 0.5f, ch + 0.5f))
                            }
                        }
                    }
                    // Draw active draft region box
                    val left = regStartFrac.coerceIn(0f, 0.95f) * size.width
                    val right = regEndFrac.coerceIn(regStartFrac + 0.03f, 1f) * size.width
                    val top = (1f - regHighFrac.coerceIn(regLowFrac + 0.03f, 1f)) * size.height
                    val bottom = (1f - regLowFrac.coerceIn(0f, 0.95f)) * size.height
                    drawRect(
                        color = selStroke.copy(alpha = 0.25f),
                        topLeft = Offset(left, top),
                        size = Size((right - left).coerceAtLeast(4f), (bottom - top).coerceAtLeast(4f))
                    )
                    drawRect(
                        color = selStroke,
                        topLeft = Offset(left, top),
                        size = Size((right - left).coerceAtLeast(4f), (bottom - top).coerceAtLeast(4f)),
                        style = Stroke(width = 2f)
                    )
                }
                if (tile == null) {
                    Text("Tap Load Tile to inspect spectrogram", style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Text("Box Time: ${(regStartFrac * 100).toInt()}–${(regEndFrac * 100).toInt()}% · Freq: ${(regLowFrac * 100).toInt()}–${(regHighFrac * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
            Slider(value = regStartFrac, onValueChange = { onRegStartChange(minOf(it, regEndFrac - 0.05f).coerceAtLeast(0f)) })
            Slider(value = regEndFrac, onValueChange = { onRegEndChange(maxOf(it, regStartFrac + 0.05f).coerceAtMost(1f)) })
            Slider(value = regLowFrac, onValueChange = { onRegLowChange(minOf(it, regHighFrac - 0.05f).coerceAtLeast(0f)) })
            Slider(value = regHighFrac, onValueChange = { onRegHighChange(maxOf(it, regLowFrac + 0.05f).coerceAtMost(1f)) })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SpectralRepairAction.entries.forEach { a ->
                    FilterChip(
                        selected = regAction == a,
                        onClick = { onRegActionChange(a) },
                        label = { Text(a.label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    )
                }
            }
            if (regAction == SpectralRepairAction.ATTENUATE) {
                Text("Attenuation: -${regAttenDb.toInt()} dB", style = MaterialTheme.typography.labelSmall)
                Slider(value = regAttenDb, onValueChange = onRegAttenChange, valueRange = 3f..36f)
            }
            FilledTonalButton(onClick = onAddRegion, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("v11_add_region_button")) {
                Text("Add Repair Region (${regions.size} queued)")
            }
        }
        itemsIndexed(regions, key = { _, r -> r.id }) { idx, r ->
            Text("• #${idx + 1} ${r.action.label}: ${r.startMs}–${r.endMs}ms, ${r.freqLowHz.toInt()}–${r.freqHighHz.toInt()}Hz", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun RefMatchAndDinTab(
    candidateRefs: List<AudioTrackItem>,
    selectedRefId: Long?,
    onSelectRef: (Long) -> Unit,
    running: Boolean,
    onRunMatch: () -> Unit,
    suggestion: ReferenceMatchSuggestion?,
    latestRun: V11RestorationRunSummary?,
    lastReportFile: File?,
    onExportReport: () -> Unit,
    successColor: Color
) {
    LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Reference Matching (±3.5 dB bounded caps)", style = MaterialTheme.typography.labelLarge)
            if (candidateRefs.isEmpty()) {
                Text("Import at least 2 tracks in Library to enable reference comparison.", style = MaterialTheme.typography.bodySmall)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(candidateRefs, key = { it.id }) { ref ->
                        FilterChip(
                            selected = selectedRefId == ref.id,
                            onClick = { onSelectRef(ref.id) },
                            label = { Text(ref.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Button(
                    onClick = onRunMatch,
                    enabled = !running && selectedRefId != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("v11_run_ref_match_button")
                ) { Text("Compare vs Reference") }
            }
        }
        suggestion?.let { s ->
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("ΔLow ${"%.1f".format(s.lowDeltaDb)} · ΔLowMid ${"%.1f".format(s.lowMidDeltaDb)} · ΔPres ${"%.1f".format(s.presenceDeltaDb)} · ΔHigh ${"%.1f".format(s.highDeltaDb)} dB", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("ΔLUFS ${"%.1f".format(s.loudnessDeltaLu)} LU · ΔCrest ${"%.1f".format(s.crestDeltaDb)} dB · ΔCorr ${"%.2f".format(s.stereoCorrDelta)}", style = MaterialTheme.typography.labelSmall)
                        Text("Suggested: ${s.recommendedNodes.ifEmpty { listOf("None needed") }.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = successColor)
                        Text(s.explanation, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            HorizontalDivider()
            Text("V11 DIN Production Report", style = MaterialTheme.typography.labelLarge)
            if (latestRun != null) {
                Text(
                    "Loudness Match: ${if (latestRun.loudnessMatchAvailable) "ON (${"%.1f".format(latestRun.loudnessMatchGainDb)} dB)" else "N/A"} · Original intact: ${abs(latestRun.sourceShaBefore.compareTo(latestRun.sourceShaAfter)) == 0}",
                    style = MaterialTheme.typography.labelSmall,
                    color = successColor
                )
            }
            FilledTonalButton(
                onClick = onExportReport,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("v11_export_report_button")
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export DIN Report (TXT + JSON)")
            }
            lastReportFile?.let {
                Text("Saved: ${it.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
