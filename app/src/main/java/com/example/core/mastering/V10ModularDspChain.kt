package com.example.core.mastering

import android.content.Context
import androidx.core.content.edit
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.BiquadFilter
import com.example.core.dsp.SampleStudioEngine
import com.example.core.dsp.VocalRestoreParams
import com.example.core.live.LiveDspParams
import com.example.core.models.CleanParams
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

data class V10RenderSummary(
    val outputFile: File,
    val appliedNodeIds: List<String>,
    val skippedNodeIds: List<String>,
    val liveCompatible: Boolean,
    val previewModeUsed: String,
    val peakAfterDbfs: Double,
    val lufsAfterEstimate: Double
)

/**
 * Bounded-memory, block-based V10 Modular DSP Engine & Preset Manager.
 * - Executes real DSP for every IMPLEMENTED effect in V10ProcessingCatalog.
 * - Processes WAV files in 4096-frame blocks (safe for Galaxy A05s / 4 GB RAM).
 * - Never overwrites the input source file.
 * - Bridges live-compatible nodes directly into [LiveDspParams] for zero-allocation real-time playback.
 */
object V10ModularDspChain {

    private const val PREFS_PRESETS = "uao_v10_presets"
    private const val KEY_PRESETS_JSON = "user_presets_json"
    private const val BLOCK_FRAMES = 4096

    /** True if every active node in the chain can run inside the real-time zero-alloc [LiveDspChain]. */
    fun isChainLiveCompatible(nodes: List<V10ChainNode>): Boolean {
        return nodes.filter { it.enabled && !it.bypassed }.all { node ->
            V10ProcessingCatalog.specById(node.effectId)?.supportsLivePreview == true
        }
    }

    /** Projects supported active nodes directly onto [LiveDspParams] for real-time listening. */
    fun toLiveDspParams(nodes: List<V10ChainNode>, bypassAll: Boolean = false): LiveDspParams {
        var lowDb = 0.0
        var midDb = 0.0
        var highDb = 0.0
        var compThresh = -14.0
        var compRatio = 1.0
        var satDrive = 0.0
        var ceilingDb = -0.5
        var outGainDb = 0.0
        var mono = false

        nodes.filter { it.enabled && !it.bypassed }.forEach { raw ->
            val n = V10ProcessingCatalog.validateAndClampNode(raw) ?: return@forEach
            val w = n.dryWet
            when (n.effectId) {
                "spectral_balance" -> {
                    lowDb += (n.params["lowDb"] ?: 0.0) * w
                    midDb += (n.params["midDb"] ?: 0.0) * w
                    highDb += (n.params["highDb"] ?: 0.0) * w
                }
                "warmth" -> lowDb += (n.params["gainDb"] ?: 0.0) * w
                "brightness", "air" -> highDb += (n.params["gainDb"] ?: 0.0) * w
                "presence" -> midDb += (n.params["gainDb"] ?: 0.0) * w
                "clarity_enhancer" -> {
                    val amt = (n.params["amount"] ?: 0.35) * w
                    lowDb -= amt * 2.0
                    midDb += amt * 2.5
                    highDb += amt * 2.0
                }
                "mud_reduction" -> lowDb -= (n.params["cutDb"] ?: 0.0) * w
                "harshness_reduction", "resonance_control" -> midDb -= (n.params["cutDb"] ?: 0.0) * 0.6 * w
                "compressor" -> {
                    compThresh = n.params["thresholdDb"] ?: -16.0
                    compRatio = max(compRatio, n.params["ratio"] ?: 2.0)
                    outGainDb += (n.params["makeupDb"] ?: 0.0) * w
                }
                "tape_saturation", "soft_clipper" -> {
                    satDrive = max(satDrive, (n.params["drive"] ?: 0.0) * w)
                    n.params["ceilingDb"]?.let { ceilingDb = minOf(ceilingDb, it) }
                }
                "limiter" -> {
                    outGainDb += (n.params["gainDb"] ?: 0.0) * w
                    ceilingDb = minOf(ceilingDb, n.params["ceilingDb"] ?: -1.0)
                }
                "stereo_width" -> if ((n.params["width"] ?: 1.0) <= 0.05) mono = true
            }
        }
        return LiveDspParams(
            liveEnabled = true,
            bypass = bypassAll,
            monoFoldDown = mono,
            lowEqDb = lowDb.toFloat().coerceIn(-12f, 12f),
            midEqDb = midDb.toFloat().coerceIn(-12f, 12f),
            highEqDb = highDb.toFloat().coerceIn(-12f, 12f),
            compThresholdDb = compThresh.toFloat().coerceIn(-36f, 0f),
            compRatio = compRatio.toFloat().coerceIn(1f, 10f),
            saturationDrive = satDrive.toFloat().coerceIn(0f, 1f),
            limiterCeilingDb = ceilingDb.toFloat().coerceIn(-6f, 0f),
            outputGainDb = outGainDb.toFloat().coerceIn(-24f, 6f)
        )
    }

    /**
     * Renders an ordered modular chain non-destructively from [inputWav] to [outputWav].
     * Strictly refuses overwriting [inputWav] in place.
     */
    fun renderChainWav(
        inputWav: File,
        outputWav: File,
        nodes: List<V10ChainNode>,
        tempDir: File,
        maxSecondsPreview: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): V10RenderSummary {
        require(inputWav.exists()) { "Input WAV does not exist: ${inputWav.absolutePath}" }
        require(inputWav.canonicalPath != outputWav.canonicalPath) {
            "Refusing to overwrite original input file in place."
        }
        outputWav.parentFile?.mkdirs()

        val validNodes = nodes.filter { it.enabled && !it.bypassed }
            .mapNotNull { V10ProcessingCatalog.validateAndClampNode(it) }
        val skippedIds = nodes.filter { it.enabled && !it.bypassed }
            .map { it.effectId }
            .filter { id -> validNodes.none { it.effectId == id } }

        val applied = mutableListOf<String>()
        var currentFile = inputWav
        val intermediates = mutableListOf<File>()

        try {
            // Optional fast preview trim for heavy offline chains
            val header = WavCodec.readHeader(inputWav)
            val maxFrames = maxSecondsPreview?.let { (it.toLong() * header.sampleRate).coerceAtLeast(header.sampleRate.toLong()) }
            if (maxFrames != null && header.totalFrames > maxFrames) {
                val trimmed = File.createTempFile("v10_prev_", ".wav", tempDir)
                intermediates.add(trimmed)
                copyFirstFrames(inputWav, trimmed, maxFrames)
                currentFile = trimmed
            }

            // Stage 1: Real V11 Restoration & Repair engines (executed strictly before tonal/mastering!)
            val preEffects = setOf("clipping_correction", "spectral_denoise", "spectral_prominence", "denoise", "de_click", "de_crackle", "de_hum", "de_hiss", "de_reverb", "distortion_reduction", "vocal_restore")
            val preNodes = validNodes.filter { it.effectId in preEffects }
            for (node in preNodes) {
                if (isCancelled()) throw InterruptedException("Render cancelled")
                when (node.effectId) {
                    "clipping_correction" -> {
                        val out = File.createTempFile("v11_declip_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.trueDeClipWav(
                            currentFile, out,
                            clipThreshold = 0.988,
                            strength = node.params["strength"] ?: 0.85,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "spectral_denoise" -> {
                        val out = File.createTempFile("v11_spdn_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.spectralDeNoiseWav(
                            currentFile, out,
                            strength = node.params["strength"] ?: 0.65,
                            overSubtraction = node.params["overSubtraction"] ?: 1.6,
                            spectralFloor = node.params["spectralFloor"] ?: 0.08,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "spectral_prominence" -> {
                        val out = File.createTempFile("v11_sppr_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.cleanSpectralProminenceWav(
                            currentFile, out,
                            strength = node.params["strength"] ?: 0.65,
                            thresholdDb = node.params["thresholdDb"] ?: 6.0,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "denoise" -> {
                        val out = File.createTempFile("v11_gate_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioCleaner.cleanWav(
                            currentFile, out,
                            CleanParams(
                                removeDcOffset = true,
                                deClipEnabled = false,
                                clickRepairEnabled = false,
                                noiseGateEnabled = true,
                                noiseGateThresholdDb = (node.params["thresholdDb"] ?: -48.0).toFloat()
                            ),
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "de_click", "de_crackle" -> {
                        val out = File.createTempFile("v11_click_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.deClickAndDeCrackleWav(
                            currentFile, out,
                            clickSensitivity = if (node.effectId == "de_click") node.params["sensitivity"] ?: 0.65 else 0.0,
                            crackleSensitivity = if (node.effectId == "de_crackle") node.params["sensitivity"] ?: 0.35 else 0.0,
                            protectTransients = true,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "de_hum", "de_hiss" -> {
                        val out = File.createTempFile("v11_humhiss_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.deHumAndDeHissWav(
                            currentFile, out,
                            baseHumHz = node.params["baseFreqHz"] ?: 50.0,
                            deHumEnabled = node.effectId == "de_hum",
                            harmonics = (node.params["harmonics"] ?: 5.0).toInt(),
                            deHissEnabled = node.effectId == "de_hiss",
                            hissCutDb = node.params["cutDb"] ?: 4.5,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "vocal_restore" -> {
                        val out = File.createTempFile("v11_vocal_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.vocalRestoreWav(
                            currentFile, out,
                            VocalRestoreParams(
                                dePlosiveEnabled = true,
                                dePlosiveHz = node.params["dePlosiveHz"] ?: 95.0,
                                deBreathEnabled = (node.params["deBreathDb"] ?: 6.0) > 0.2,
                                deBreathAttenuationDb = node.params["deBreathDb"] ?: 6.0,
                                vocalDeClickEnabled = true,
                                deEssEnabled = (node.params["deEssAmount"] ?: 0.42) > 0.05,
                                deEssAmount = node.params["deEssAmount"] ?: 0.42,
                                clarityLiftDb = node.params["clarityDb"] ?: 1.5
                            ),
                            tempDir = tempDir,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "de_reverb" -> {
                        val out = File.createTempFile("v11_dereverb_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.deReverbWav(
                            currentFile, out,
                            strength = node.params["strength"] ?: 0.50,
                            decayMs = node.params["decayMs"] ?: 450.0,
                            spectralFloor = node.params["spectralFloor"] ?: 0.14,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                    "distortion_reduction" -> {
                        val out = File.createTempFile("v11_distred_", ".wav", tempDir)
                        intermediates.add(out)
                        AudioRestorationEngine.reduceDistortionWav(
                            currentFile, out,
                            strength = node.params["strength"] ?: 0.55,
                            kneeThreshold = node.params["kneeThreshold"] ?: 0.62,
                            fizzReduction = node.params["fizzReduction"] ?: 0.35,
                            isCancelled = isCancelled
                        )
                        currentFile = out
                        applied.add(node.effectId)
                    }
                }
            }

            // Stage 2: Streaming block-based inline DSP chain (respects exact user node order!)
            val nonInlineEffects = preEffects + setOf("musical_harmonizer", "loudness_optimization", "streaming_delivery", "album_loudness_matching", "spectral_repair")
            val inlineNodes = validNodes.filter { it.effectId !in nonInlineEffects }
            if (inlineNodes.isNotEmpty()) {
                if (isCancelled()) throw InterruptedException("Render cancelled")
                val outInline = File.createTempFile("v10_inline_", ".wav", tempDir)
                intermediates.add(outInline)
                processInlineBlockChain(currentFile, outInline, inlineNodes, isCancelled)
                currentFile = outInline
                applied.addAll(inlineNodes.map { it.effectId })
            }

            // Stage 3: Musical Harmonizer (distinct pitch-shifting voice mixed with dry via O(1) RAM stream!)
            val harmNode = validNodes.firstOrNull { it.effectId == "musical_harmonizer" }
            if (harmNode != null) {
                if (isCancelled()) throw InterruptedException("Render cancelled")
                val semitones = (harmNode.params["semitones"] ?: 7.0).toFloat()
                val shifted = File.createTempFile("v10_harm_", ".wav", tempDir)
                val mixed = File.createTempFile("v10_hmix_", ".wav", tempDir)
                intermediates.add(shifted)
                intermediates.add(mixed)
                SampleStudioEngine.pitchShiftWav(currentFile, shifted, semitones)
                mixTwoWavs(currentFile, shifted, mixed, harmNode.dryWet.coerceIn(0.0, 1.0))
                currentFile = mixed
                applied.add("musical_harmonizer")
            }

            // Stage 4: Final BS.1770-4 loudness optimization / streaming delivery with 4x oversampled True-Peak ceiling
            val normNode = validNodes.lastOrNull { it.effectId in setOf("loudness_optimization", "streaming_delivery") }
            if (normNode != null) {
                if (isCancelled()) throw InterruptedException("Render cancelled")
                val targetLufs = normNode.params["targetLufs"] ?: -14.0
                val ceilDb = normNode.params["truePeakDbtp"] ?: -1.0
                val measured = AudioAnalyzer.analyzeWav(currentFile)
                val neededGainDb = if (measured.lufsIntegrated > -65.0) {
                    (targetLufs - measured.lufsIntegrated).coerceIn(-18.0, 18.0)
                } else 0.0
                val outNorm = File.createTempFile("v10_norm_", ".wav", tempDir)
                intermediates.add(outNorm)
                applyGainAndCeiling(currentFile, outNorm, neededGainDb, ceilDb, isCancelled)
                currentFile = outNorm
                applied.add(normNode.effectId)
            }

            if (isCancelled()) throw InterruptedException("Render cancelled")

            // P0 Atomic commit: stage to temp file if currentFile is still the source original, never overwrite in place!
            val stagedFinal = if (currentFile.canonicalPath == inputWav.canonicalPath) {
                val copyTmp = File.createTempFile("v11_passthrough_", ".wav", tempDir)
                intermediates.add(copyTmp)
                WavCodec.copyWavBitPerfect(inputWav, copyTmp)
                copyTmp
            } else {
                currentFile
            }

            val rootGuard = outputWav.parentFile ?: tempDir
            if (outputWav.exists()) {
                PathSecurity.atomicReplaceControlled(stagedFinal, outputWav, rootGuard) { f ->
                    require(f.length() > 44L) { "Refusing empty render commit" }
                }
            } else {
                PathSecurity.atomicCreateNew(stagedFinal, outputWav, rootGuard) { f ->
                    require(f.length() > 44L) { "Refusing empty render commit" }
                }
            }

            val postCheck = AudioAnalyzer.analyzeWav(outputWav)
            val liveOk = isChainLiveCompatible(nodes)
            return V10RenderSummary(
                outputFile = outputWav,
                appliedNodeIds = applied,
                skippedNodeIds = skippedIds,
                liveCompatible = liveOk,
                previewModeUsed = if (maxSecondsPreview != null) "EXCERPT_SAME_DSP_${maxSecondsPreview}S" else if (liveOk) "FULL_LIVE_COMPATIBLE" else "FULL_OFFLINE_BLOCK",
                peakAfterDbfs = postCheck.samplePeakDbfs,
                lufsAfterEstimate = postCheck.lufsIntegrated
            )
        } finally {
            intermediates.forEach { if (it.exists()) it.delete() }
        }
    }

    /**
     * Unified Preview Engine (V11 P0 fix): runs the EXACT SAME [renderChainWav] DSP chain and
     * parameters on a representative excerpt `[startMs .. startMs + durationMs]` so Preview and
     * Render match faithfully instead of diverging through a simplified 3-band approximation.
     */
    fun renderRepresentativePreviewWav(
        inputWav: File,
        previewOutWav: File,
        nodes: List<V10ChainNode>,
        tempDir: File,
        startMs: Long = 0L,
        durationMs: Long = 8000L,
        isCancelled: () -> Boolean = { false }
    ): V10RenderSummary {
        val header = WavCodec.readHeader(inputWav)
        val startFrame = ((startMs.coerceAtLeast(0L) * header.sampleRate) / 1000L).coerceIn(0L, header.totalFrames.coerceAtLeast(1L) - 1L)
        val countFrames = ((durationMs.coerceAtLeast(500L) * header.sampleRate) / 1000L).coerceAtMost((header.totalFrames - startFrame).coerceAtLeast(1L))
        val excerpt = File.createTempFile("v11_excerpt_", ".wav", tempDir)
        return try {
            copyFrameSlice(inputWav, excerpt, startFrame, countFrames)
            renderChainWav(excerpt, previewOutWav, nodes, tempDir, maxSecondsPreview = null, isCancelled = isCancelled)
        } finally {
            if (excerpt.exists()) excerpt.delete()
        }
    }

    /**
     * Real measured BS.1770-4 Loudness Matching gain compensation (dB) so A/B comparison
     * never mistakes louder audio for better quality. Returns Pair(available, gainDb).
     */
    fun computeLoudnessMatchGainDb(originalWav: File, processedWav: File): Pair<Boolean, Double> {
        return try {
            val a = AudioAnalyzer.analyzeWav(originalWav)
            val b = AudioAnalyzer.analyzeWav(processedWav)
            if (a.lufsIntegrated <= -65.0 || b.lufsIntegrated <= -65.0) {
                false to 0.0
            } else {
                val delta = (a.lufsIntegrated - b.lufsIntegrated).coerceIn(-18.0, 18.0)
                true to delta
            }
        } catch (_: Exception) {
            false to 0.0
        }
    }

    private fun copyFirstFrames(src: File, dst: File, maxFrames: Long) {
        copyFrameSlice(src, dst, 0L, maxFrames)
    }

    private fun copyFrameSlice(src: File, dst: File, startFrame: Long, countFrames: Long) {
        val h = WavCodec.readHeader(src)
        val endFrame = (startFrame + countFrames).coerceAtMost(h.totalFrames)
        WavCodec.StreamingWavWriter(dst, h.sampleRate, h.channels, h.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(src, BLOCK_FRAMES) { _, interleaved, framesRead, framesOffset ->
                val chunkEnd = framesOffset + framesRead
                if (chunkEnd <= startFrame) return@streamFrames true
                if (framesOffset >= endFrame) return@streamFrames false
                val from = (startFrame - framesOffset).coerceAtLeast(0L).toInt()
                val to = (endFrame - framesOffset).coerceAtMost(framesRead.toLong()).toInt()
                val take = to - from
                if (take > 0) {
                    val ch = h.channels
                    val slice = if (from == 0 && take == framesRead) interleaved else interleaved.copyOfRange(from * ch, to * ch)
                    writer.writeInterleaved(slice, take)
                }
                chunkEnd < endFrame
            }
        }
    }

    private fun processInlineBlockChain(
        src: File,
        dst: File,
        nodes: List<V10ChainNode>,
        isCancelled: () -> Boolean
    ) {
        val h = WavCodec.readHeader(src)
        val ch = h.channels.coerceIn(1, 2)
        val sr = h.sampleRate
        val runners = nodes.map { createNodeRunner(it, sr) }
        val outBits = if (h.bitsPerSample >= 24) 24 else 16
        WavCodec.StreamingWavWriter(dst, sr, ch, outBits).use { writer ->
            WavCodec.streamFrames(src, BLOCK_FRAMES) { _, buf, frames, _ ->
                if (isCancelled()) return@streamFrames false
                for (f in 0 until frames) {
                    val i = f * ch
                    var l = buf[i]
                    var r = if (ch >= 2) buf[i + 1] else l
                    for (runner in runners) {
                        val res = runner.process(l, r)
                        l = res.first
                        r = res.second
                    }
                    buf[i] = if (l.isFinite()) l.coerceIn(-1.0, 1.0) else 0.0
                    if (ch >= 2) buf[i + 1] = if (r.isFinite()) r.coerceIn(-1.0, 1.0) else 0.0
                }
                writer.writeInterleaved(buf, frames)
                true
            }
        }
    }

    private fun interface StereoRunner {
        fun process(l: Double, r: Double): Pair<Double, Double>
    }

    private fun createNodeRunner(node: V10ChainNode, sr: Int): StereoRunner {
        val wet = node.dryWet.coerceIn(0.0, 1.0)
        val p = node.params
        val msMode = node.channelMode == ChannelProcessMode.MID_SIDE

        fun wrapDryWet(inner: StereoRunner): StereoRunner = StereoRunner { l, r ->
            val (wl, wr) = inner.process(l, r)
            if (wet >= 0.999) wl to wr else (l * (1.0 - wet) + wl * wet) to (r * (1.0 - wet) + wr * wet)
        }

        val core: StereoRunner = when (node.effectId) {
            "parametric_eq" -> {
                val fL = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 1000.0, p["q"] ?: 1.0, p["gainDb"] ?: 0.0)
                val fR = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 1000.0, p["q"] ?: 1.0, p["gainDb"] ?: 0.0)
                if (msMode) {
                    StereoRunner { l, r ->
                        val mid = fL.process(0.5 * (l + r))
                        val side = fR.process(0.5 * (l - r))
                        (mid + side) to (mid - side)
                    }
                } else StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "dynamic_eq" -> {
                val freq = p["freqHz"] ?: 3200.0
                val q = p["q"] ?: 1.8
                val threshDb = p["thresholdDb"] ?: -18.0
                val maxCut = p["maxCutDb"] ?: 4.0
                val bpL = BiquadFilter.bandPass(sr, freq, q)
                val bpR = BiquadFilter.bandPass(sr, freq, q)
                var env = 0.0
                val rel = exp(-1.0 / (0.08 * sr))
                StereoRunner { l, r ->
                    val bL = bpL.process(l)
                    val bR = bpR.process(r)
                    val det = max(abs(bL), abs(bR))
                    env = if (det > env) det else rel * env + (1.0 - rel) * det
                    val db = if (env > 1e-6) 20.0 * log10(env) else -96.0
                    val over = (db - threshDb).coerceAtLeast(0.0)
                    val cutDb = minOf(maxCut, over * 0.6)
                    val subLin = 1.0 - dbToLin(-cutDb)
                    (l - bL * subLin) to (r - bR * subLin)
                }
            }
            "clarity_enhancer" -> {
                val amt = p["amount"] ?: 0.35
                val cutL = BiquadFilter.peakingEq(sr, 240.0, 1.4, -2.5 * amt)
                val cutR = BiquadFilter.peakingEq(sr, 240.0, 1.4, -2.5 * amt)
                val liftL = BiquadFilter.peakingEq(sr, 2800.0, 1.1, 3.0 * amt)
                val liftR = BiquadFilter.peakingEq(sr, 2800.0, 1.1, 3.0 * amt)
                StereoRunner { l, r -> liftL.process(cutL.process(l)) to liftR.process(cutR.process(r)) }
            }
            "spectral_balance" -> {
                val lowL = BiquadFilter.lowShelf(sr, 120.0, p["lowDb"] ?: 0.0)
                val lowR = BiquadFilter.lowShelf(sr, 120.0, p["lowDb"] ?: 0.0)
                val midL = BiquadFilter.peakingEq(sr, 1200.0, 0.85, p["midDb"] ?: 0.0)
                val midR = BiquadFilter.peakingEq(sr, 1200.0, 0.85, p["midDb"] ?: 0.0)
                val hiL = BiquadFilter.highShelf(sr, 6000.0, p["highDb"] ?: 0.0)
                val hiR = BiquadFilter.highShelf(sr, 6000.0, p["highDb"] ?: 0.0)
                if (msMode) {
                    StereoRunner { l, r ->
                        val mid = hiL.process(midL.process(lowL.process(0.5 * (l + r))))
                        val side = hiR.process(midR.process(lowR.process(0.5 * (l - r))))
                        (mid + side) to (mid - side)
                    }
                } else StereoRunner { l, r ->
                    hiL.process(midL.process(lowL.process(l))) to hiR.process(midR.process(lowR.process(r)))
                }
            }
            "warmth" -> {
                val fL = BiquadFilter.lowShelf(sr, 160.0, p["gainDb"] ?: 1.5)
                val fR = BiquadFilter.lowShelf(sr, 160.0, p["gainDb"] ?: 1.5)
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "brightness" -> {
                val fL = BiquadFilter.highShelf(sr, 5500.0, p["gainDb"] ?: 1.0)
                val fR = BiquadFilter.highShelf(sr, 5500.0, p["gainDb"] ?: 1.0)
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "presence" -> {
                val fL = BiquadFilter.peakingEq(sr, 3200.0, p["q"] ?: 1.2, p["gainDb"] ?: 1.5)
                val fR = BiquadFilter.peakingEq(sr, 3200.0, p["q"] ?: 1.2, p["gainDb"] ?: 1.5)
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "air" -> {
                val fL = BiquadFilter.highShelf(sr, 11000.0, p["gainDb"] ?: 1.5)
                val fR = BiquadFilter.highShelf(sr, 11000.0, p["gainDb"] ?: 1.5)
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "mud_reduction" -> {
                val fL = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 260.0, p["q"] ?: 1.6, -(p["cutDb"] ?: 2.5))
                val fR = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 260.0, p["q"] ?: 1.6, -(p["cutDb"] ?: 2.5))
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "harshness_reduction", "resonance_control" -> {
                val fL = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 3800.0, p["q"] ?: 2.2, -(p["cutDb"] ?: 2.0))
                val fR = BiquadFilter.peakingEq(sr, p["freqHz"] ?: 3800.0, p["q"] ?: 2.2, -(p["cutDb"] ?: 2.0))
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            "compressor", "crest_factor_control" -> {
                val isCrest = node.effectId == "crest_factor_control"
                val thresh = if (isCrest) -14.0 else p["thresholdDb"] ?: -16.0
                val ratio = if (isCrest) 2.2 else p["ratio"] ?: 2.5
                val atk = exp(-1.0 / ((if (isCrest) 10.0 else p["attackMs"] ?: 15.0) * 0.001 * sr))
                val rel = exp(-1.0 / ((if (isCrest) 120.0 else p["releaseMs"] ?: 140.0) * 0.001 * sr))
                val knee = p["kneeDb"] ?: 6.0
                val halfK = knee * 0.5
                val slope = 1.0 - 1.0 / ratio.coerceAtLeast(1.0)
                val makeup = dbToLin(p["makeupDb"] ?: 0.0)
                var envDb = -96.0
                StereoRunner { l, r ->
                    val det = max(abs(l), abs(r))
                    val db = if (det > 1e-6) 20.0 * log10(det) else -96.0
                    envDb = if (db > envDb) atk * envDb + (1.0 - atk) * db else rel * envDb + (1.0 - rel) * db
                    val over = envDb - thresh
                    val grDb = when {
                        knee <= 0.01 && over > 0.0 -> -over * slope
                        over <= -halfK -> 0.0
                        over >= halfK -> -over * slope
                        else -> { val x = over + halfK; -slope * x * x / (2.0 * knee) }
                    }
                    val g = dbToLin(grDb) * makeup
                    (l * g) to (r * g)
                }
            }
            "multiband_compressor" -> {
                val lpL = BiquadFilter.lowPass(sr, 200.0); val lpR = BiquadFilter.lowPass(sr, 200.0)
                val hpL = BiquadFilter.highPass(sr, 3500.0); val hpR = BiquadFilter.highPass(sr, 3500.0)
                val ratio = p["ratio"] ?: 2.2
                val slope = 1.0 - 1.0 / ratio.coerceAtLeast(1.0)
                val tLow = p["lowThreshDb"] ?: -18.0
                val tMid = p["midThreshDb"] ?: -16.0
                val tHi = p["highThreshDb"] ?: -18.0
                val atk = exp(-1.0 / (0.012 * sr)); val rel = exp(-1.0 / (0.14 * sr))
                var eL = -96.0; var eM = -96.0; var eH = -96.0
                fun envStep(prev: Double, x: Double): Double {
                    val d = if (x > 1e-6) 20.0 * log10(x) else -96.0
                    return if (d > prev) atk * prev + (1.0 - atk) * d else rel * prev + (1.0 - rel) * d
                }
                StereoRunner { l, r ->
                    val loL = lpL.process(l); val loR = lpR.process(r)
                    val hiL = hpL.process(l); val hiR = hpR.process(r)
                    val miL = l - loL - hiL; val miR = r - loR - hiR
                    eL = envStep(eL, max(abs(loL), abs(loR)))
                    eM = envStep(eM, max(abs(miL), abs(miR)))
                    eH = envStep(eH, max(abs(hiL), abs(hiR)))
                    val gL = dbToLin(-max(0.0, eL - tLow) * slope)
                    val gM = dbToLin(-max(0.0, eM - tMid) * slope)
                    val gH = dbToLin(-max(0.0, eH - tHi) * slope)
                    (loL * gL + miL * gM + hiL * gH) to (loR * gL + miR * gM + hiR * gH)
                }
            }
            "expander" -> {
                val thresh = p["thresholdDb"] ?: -36.0
                val ratio = p["ratio"] ?: 1.8
                val maxRed = -(p["rangeDb"] ?: 8.0)
                val atk = exp(-1.0 / (0.005 * sr)); val rel = exp(-1.0 / (0.12 * sr))
                var envDb = -96.0
                StereoRunner { l, r ->
                    val det = max(abs(l), abs(r))
                    val db = if (det > 1e-6) 20.0 * log10(det) else -96.0
                    envDb = if (db > envDb) atk * envDb + (1.0 - atk) * db else rel * envDb + (1.0 - rel) * db
                    val under = (thresh - envDb).coerceAtLeast(0.0)
                    val grDb = (-under * (ratio - 1.0)).coerceAtLeast(maxRed)
                    val g = dbToLin(grDb)
                    (l * g) to (r * g)
                }
            }
            "transient_shaper", "punch_enhancer" -> {
                val isPunch = node.effectId == "punch_enhancer"
                val atkAmt = if (isPunch) (p["amount"] ?: 0.35) * 0.8 else p["attack"] ?: 0.25
                val susAmt = if (isPunch) -0.1 * (p["amount"] ?: 0.35) else p["sustain"] ?: 0.0
                val fastC = exp(-1.0 / (0.002 * sr)); val slowC = exp(-1.0 / (0.045 * sr))
                var fast = 0.0; var slow = 0.0
                StereoRunner { l, r ->
                    val det = max(abs(l), abs(r))
                    fast = fastC * fast + (1.0 - fastC) * det
                    slow = slowC * slow + (1.0 - slowC) * det
                    val diff = (fast - slow) / (slow + 1e-4)
                    val mod = (if (diff > 0) 1.0 + diff * atkAmt else 1.0 + diff * susAmt).coerceIn(0.4, 2.0)
                    (l * mod) to (r * mod)
                }
            }
            "soft_clipper" -> {
                val k = 1.0 + (p["drive"] ?: 0.2) * 3.5
                val norm = tanh(k)
                val ceil = dbToLin(p["ceilingDb"] ?: -0.5)
                StereoRunner { l, r ->
                    ((tanh(l * k) / norm) * ceil) to ((tanh(r * k) / norm) * ceil)
                }
            }
            "limiter" -> {
                val inGain = dbToLin(p["gainDb"] ?: 0.0)
                val ceil = dbToLin(p["ceilingDb"] ?: -1.0)
                val rel = exp(-1.0 / ((p["releaseMs"] ?: 60.0) * 0.001 * sr))
                var limEnv = 1.0
                StereoRunner { l, r ->
                    val gl = l * inGain; val gr = r * inGain
                    val peak = max(abs(gl), abs(gr))
                    val target = if (peak > ceil && peak > 1e-6) ceil / peak else 1.0
                    limEnv = if (target < limEnv) target else rel * limEnv + (1.0 - rel) * target
                    (gl * limEnv) to (gr * limEnv)
                }
            }
            "stereo_width" -> {
                val width = p["width"] ?: 1.0
                StereoRunner { l, r ->
                    val mid = 0.5 * (l + r); val side = 0.5 * (l - r) * width
                    (mid + side) to (mid - side)
                }
            }
            "mid_side_eq" -> {
                val mg = dbToLin(p["midGainDb"] ?: 0.0)
                val sg = dbToLin(p["sideGainDb"] ?: 0.0)
                StereoRunner { l, r ->
                    val mid = 0.5 * (l + r) * mg; val side = 0.5 * (l - r) * sg
                    (mid + side) to (mid - side)
                }
            }
            "phase_correction" -> {
                val invertR = (p["invertRight"] ?: 0.0) >= 0.5
                val tameSide = (p["narrowSide"] ?: 0.0).coerceIn(0.0, 1.0)
                StereoRunner { l, r ->
                    val rr = if (invertR) -r else r
                    val mid = 0.5 * (l + rr); val side = 0.5 * (l - rr) * (1.0 - 0.8 * tameSide)
                    (mid + side) to (mid - side)
                }
            }
            "mono_compatibility" -> {
                val xover = p["crossoverHz"] ?: 120.0
                val lpL = BiquadFilter.lowPass(sr, xover); val lpR = BiquadFilter.lowPass(sr, xover)
                StereoRunner { l, r ->
                    val loL = lpL.process(l); val loR = lpR.process(r)
                    val loMono = 0.5 * (loL + loR)
                    (loMono + (l - loL)) to (loMono + (r - loR))
                }
            }
            "stereo_balance" -> {
                val bal = (p["balance"] ?: 0.0).coerceIn(-1.0, 1.0)
                val gL = if (bal > 0) 1.0 - bal else 1.0
                val gR = if (bal < 0) 1.0 + bal else 1.0
                StereoRunner { l, r -> (l * gL) to (r * gR) }
            }
            "spatial_enhancement" -> {
                val amt = p["amount"] ?: 0.25
                val hpSide = BiquadFilter.highPass(sr, 2500.0)
                StereoRunner { l, r ->
                    val mid = 0.5 * (l + r)
                    val side = 0.5 * (l - r)
                    val enhancedSide = side + hpSide.process(side) * amt * 0.65
                    (mid + enhancedSide) to (mid - enhancedSide)
                }
            }
            "harmonic_exciter" -> {
                val hpL = BiquadFilter.highPass(sr, p["freqHz"] ?: 3500.0)
                val hpR = BiquadFilter.highPass(sr, p["freqHz"] ?: 3500.0)
                val amt = p["amount"] ?: 0.25
                StereoRunner { l, r ->
                    val hL = hpL.process(l); val hR = hpR.process(r)
                    (l + tanh(hL * 3.0) * amt * 0.35) to (r + tanh(hR * 3.0) * amt * 0.35)
                }
            }
            "tape_saturation" -> {
                val k = 1.0 + (p["drive"] ?: 0.25) * 3.0
                val norm = tanh(k)
                val lpL = BiquadFilter.lowPass(sr, 14500.0)
                val lpR = BiquadFilter.lowPass(sr, 14500.0)
                StereoRunner { l, r -> lpL.process(tanh(l * k) / norm) to lpR.process(tanh(r * k) / norm) }
            }
            "tube_coloration" -> {
                val drive = (p["drive"] ?: 0.25) * 1.4
                val dcL = BiquadFilter.highPass(sr, 18.0); val dcR = BiquadFilter.highPass(sr, 18.0)
                StereoRunner { l, r ->
                    val tl = tanh((l + 0.18 * drive * l * l) * (1.0 + drive))
                    val tr = tanh((r + 0.18 * drive * r * r) * (1.0 + drive))
                    dcL.process(tl) to dcR.process(tr)
                }
            }
            "bass_enhancement" -> {
                val lpL = BiquadFilter.lowPass(sr, 120.0); val lpR = BiquadFilter.lowPass(sr, 120.0)
                val amt = p["amount"] ?: 0.3
                StereoRunner { l, r ->
                    val bL = lpL.process(l); val bR = lpR.process(r)
                    (l + tanh(bL * 2.5) * amt * 0.4) to (r + tanh(bR * 2.5) * amt * 0.4)
                }
            }
            "de_hum" -> {
                val base = p["baseFreqHz"] ?: 50.0
                val n1L = BiquadFilter.notch(sr, base, 14.0); val n1R = BiquadFilter.notch(sr, base, 14.0)
                val n2L = BiquadFilter.notch(sr, base * 2.0, 14.0); val n2R = BiquadFilter.notch(sr, base * 2.0, 14.0)
                StereoRunner { l, r -> n2L.process(n1L.process(l)) to n2R.process(n1R.process(r)) }
            }
            "de_ess" -> {
                val freq = p["freqHz"] ?: 6800.0
                val amt = p["amount"] ?: 0.4
                val bpL = BiquadFilter.bandPass(sr, freq, 2.0); val bpR = BiquadFilter.bandPass(sr, freq, 2.0)
                val rel = exp(-1.0 / (0.04 * sr))
                var env = 0.0
                StereoRunner { l, r ->
                    val sL = bpL.process(l); val sR = bpR.process(r)
                    val det = max(abs(sL), abs(sR))
                    env = if (det > env) det else rel * env + (1.0 - rel) * det
                    val over = (env - 0.06).coerceAtLeast(0.0)
                    val duck = (over * 4.5 * amt).coerceIn(0.0, 0.75)
                    (l - sL * duck) to (r - sR * duck)
                }
            }
            "silence_management" -> {
                val hpf = p["hpfHz"] ?: 22.0
                val fL = BiquadFilter.highPass(sr, hpf, 0.707); val fR = BiquadFilter.highPass(sr, hpf, 0.707)
                StereoRunner { l, r -> fL.process(l) to fR.process(r) }
            }
            else -> StereoRunner { l, r -> l to r }
        }
        return wrapDryWet(core)
    }

    /**
     * Constant-RAM O(1) dual-stream mixer (fixes Galaxy A05s OOM on long files).
     * Reads [dryFile] and [wetFile] lockstep in 4096-frame blocks without loading PCM in heap.
     */
    private fun mixTwoWavs(dryFile: File, wetFile: File, outFile: File, wetMix: Double) {
        val hDry = WavCodec.readHeader(dryFile)
        val hWet = WavCodec.readHeader(wetFile)
        val ch = hDry.channels.coerceIn(1, 2)
        val wetAlign = hWet.blockAlign.coerceAtLeast(1)
        val wetBps = hWet.bitsPerSample
        val wetBytes = ByteArray(BLOCK_FRAMES * wetAlign)

        RandomAccessFile(wetFile, "r").use { rafWet ->
            rafWet.seek(hWet.dataOffset)
            var wetRemainingBytes = hWet.dataSize
            WavCodec.StreamingWavWriter(outFile, hDry.sampleRate, ch, hDry.bitsPerSample.coerceIn(16, 24)).use { w ->
                WavCodec.streamFrames(dryFile, BLOCK_FRAMES) { _, dryBuf, nA, _ ->
                    val wantBytes = minOf(wetRemainingBytes, (nA * wetAlign).toLong()).toInt()
                    val gotBytes = if (wantBytes > 0) rafWet.read(wetBytes, 0, wantBytes).coerceAtLeast(0) else 0
                    wetRemainingBytes = (wetRemainingBytes - gotBytes).coerceAtLeast(0L)
                    val gotFrames = gotBytes / wetAlign

                    for (f in 0 until nA) {
                        for (c in 0 until ch) {
                            val idx = f * ch + c
                            val ws = if (f < gotFrames) {
                                val wc = minOf(c, hWet.channels - 1)
                                decodePcmSample(wetBytes, f * wetAlign + wc * (wetBps / 8), wetBps, hWet.audioFormat)
                            } else 0.0
                            dryBuf[idx] = (dryBuf[idx] * (1.0 - wetMix) + ws * wetMix).coerceIn(-1.0, 1.0)
                        }
                    }
                    w.writeInterleaved(dryBuf, nA)
                    true
                }
            }
        }
    }

    private fun decodePcmSample(bytes: ByteArray, off: Int, bps: Int, fmt: Int): Double {
        if (off < 0 || off + (bps / 8) > bytes.size) return 0.0
        return when (bps) {
            8 -> ((bytes[off].toInt() and 0xFF) - 128) / 128.0
            16 -> {
                val v = ((bytes[off].toInt() and 0xFF) or (bytes[off + 1].toInt() shl 8)).toShort().toInt()
                v / 32768.0
            }
            24 -> {
                var v = (bytes[off].toInt() and 0xFF) or
                    ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                    (bytes[off + 2].toInt() shl 16)
                if ((v and 0x800000) != 0) v = v or -0x1000000
                v / 8388608.0
            }
            32 -> {
                val bits = (bytes[off].toInt() and 0xFF) or
                    ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[off + 3].toInt() and 0xFF) shl 24)
                if (fmt == 3) Float.fromBits(bits).toDouble() else bits / 2147483648.0
            }
            else -> 0.0
        }
    }

    /**
     * Gain stage with 4x oversampled Catmull-Rom True-Peak envelope ceiling protection.
     */
    private fun applyGainAndCeiling(src: File, dst: File, gainDb: Double, ceilingDb: Double, isCancelled: () -> Boolean) {
        val gLin = dbToLin(gainDb)
        val ceil = dbToLin(ceilingDb)
        val h = WavCodec.readHeader(src)
        val ch = h.channels.coerceIn(1, 2)
        val rel = exp(-1.0 / (0.06 * h.sampleRate))
        var limEnv = 1.0
        val p0 = DoubleArray(ch); val p1 = DoubleArray(ch); val p2 = DoubleArray(ch); val p3 = DoubleArray(ch)
        val outBits = if (h.bitsPerSample >= 24) 24 else 16
        WavCodec.StreamingWavWriter(dst, h.sampleRate, ch, outBits).use { writer ->
            WavCodec.streamFrames(src, BLOCK_FRAMES) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("Limiter cancelled")
                for (f in 0 until frames) {
                    val i = f * ch
                    var tpPeak = 0.0
                    for (c in 0 until ch) {
                        val s = buf[i + c] * gLin
                        p0[c] = p1[c]; p1[c] = p2[c]; p2[c] = p3[c]; p3[c] = s
                        val curAbs = abs(s)
                        if (curAbs > tpPeak) tpPeak = curAbs
                        // 4x oversampled inter-sample Catmull-Rom probe
                        for (sub in 1..3) {
                            val t = sub * 0.25
                            val t2 = t * t; val t3 = t2 * t
                            val ip = 0.5 * (
                                (2.0 * p1[c]) +
                                    (-p0[c] + p2[c]) * t +
                                    (2.0 * p0[c] - 5.0 * p1[c] + 4.0 * p2[c] - p3[c]) * t2 +
                                    (-p0[c] + 3.0 * p1[c] - 3.0 * p2[c] + p3[c]) * t3
                                )
                            val a = abs(ip)
                            if (a > tpPeak) tpPeak = a
                        }
                    }
                    val target = if (tpPeak > ceil && tpPeak > 1e-6) (ceil / tpPeak).coerceAtMost(1.0) else 1.0
                    limEnv = if (target < limEnv) target else rel * limEnv + (1.0 - rel) * target
                    for (c in 0 until ch) {
                        buf[i + c] = (buf[i + c] * gLin * limEnv).coerceIn(-ceil, ceil)
                    }
                }
                writer.writeInterleaved(buf, frames)
                true
            }
        }
    }

    // --- Preset Persistence & JSON Import/Export ---
    fun loadAllPresets(context: Context): List<V10ProcessingPreset> {
        return V10ProcessingCatalog.builtInPresets() + loadUserPresets(context)
    }

    fun loadUserPresets(context: Context): List<V10ProcessingPreset> {
        val raw = context.getSharedPreferences(PREFS_PRESETS, Context.MODE_PRIVATE).getString(KEY_PRESETS_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(V10ProcessingPreset.fromJsonObject(it)) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveUserPreset(context: Context, preset: V10ProcessingPreset) {
        val sanitized = preset.copy(
            isBuiltIn = false,
            nodes = preset.nodes.mapNotNull { V10ProcessingCatalog.validateAndClampNode(it) }
        )
        val cur = loadUserPresets(context).filterNot { it.id == sanitized.id } + sanitized
        val arr = JSONArray().apply { cur.forEach { put(it.toJsonObject()) } }
        context.getSharedPreferences(PREFS_PRESETS, Context.MODE_PRIVATE).edit { putString(KEY_PRESETS_JSON, arr.toString()) }
    }

    fun exportPresetJson(preset: V10ProcessingPreset): String = preset.toJsonObject().toString(2)

    fun importPresetJson(json: String): V10ProcessingPreset? = runCatching {
        val parsed = V10ProcessingPreset.fromJsonObject(JSONObject(json))
        parsed.copy(
            isBuiltIn = false,
            nodes = parsed.nodes.mapNotNull { V10ProcessingCatalog.validateAndClampNode(it) }
        )
    }.getOrNull()

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)
}
