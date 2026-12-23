package com.example.core.mastering

import android.content.Context
import androidx.core.content.edit
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.BiquadFilter
import com.example.core.dsp.SampleStudioEngine
import com.example.core.live.LiveDspParams
import com.example.core.models.CleanParams
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

            // Stage 1: Offline specialized engines (de-clip, denoise, de-click, pitch harmonizer)
            val preNodes = validNodes.filter { it.effectId in setOf("clipping_correction", "denoise", "de_click") }
            if (preNodes.isNotEmpty() && !isCancelled()) {
                val outClean = File.createTempFile("v10_clean_", ".wav", tempDir)
                intermediates.add(outClean)
                val denoiseNode = preNodes.firstOrNull { it.effectId == "denoise" }
                val hasDeclip = preNodes.any { it.effectId == "clipping_correction" }
                val hasDeclick = preNodes.any { it.effectId == "de_click" }
                AudioCleaner.cleanWav(
                    currentFile,
                    outClean,
                    CleanParams(
                        removeDcOffset = true,
                        deClipEnabled = hasDeclip,
                        clickRepairEnabled = hasDeclick,
                        noiseGateEnabled = denoiseNode != null,
                        noiseGateThresholdDb = (denoiseNode?.params?.get("thresholdDb") ?: -48.0).toFloat()
                    )
                )
                currentFile = outClean
                applied.addAll(preNodes.map { it.effectId })
            }

            // Stage 2: Streaming block-based inline DSP chain (single pass!)
            val inlineNodes = validNodes.filter {
                it.effectId !in setOf("clipping_correction", "denoise", "de_click", "musical_harmonizer", "loudness_optimization", "streaming_delivery", "album_loudness_matching")
            }
            if (inlineNodes.isNotEmpty() && !isCancelled()) {
                val outInline = File.createTempFile("v10_inline_", ".wav", tempDir)
                intermediates.add(outInline)
                processInlineBlockChain(currentFile, outInline, inlineNodes, isCancelled)
                currentFile = outInline
                applied.addAll(inlineNodes.map { it.effectId })
            }

            // Stage 3: Musical Harmonizer (distinct pitch-shifting voice mixed with dry)
            val harmNode = validNodes.firstOrNull { it.effectId == "musical_harmonizer" }
            if (harmNode != null && !isCancelled()) {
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

            // Stage 4: Final BS.1770-4 loudness optimization / streaming delivery
            val normNode = validNodes.lastOrNull { it.effectId in setOf("loudness_optimization", "streaming_delivery") }
            if (normNode != null && !isCancelled()) {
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

            // Final copy to target (atomic write into new destination)
            if (currentFile.canonicalPath == inputWav.canonicalPath) {
                inputWav.copyTo(outputWav, overwrite = true)
            } else {
                currentFile.copyTo(outputWav, overwrite = true)
            }

            val postCheck = AudioAnalyzer.analyzeWav(outputWav)
            val liveOk = isChainLiveCompatible(nodes)
            return V10RenderSummary(
                outputFile = outputWav,
                appliedNodeIds = applied,
                skippedNodeIds = skippedIds,
                liveCompatible = liveOk,
                previewModeUsed = if (maxSecondsPreview != null) "FAST_PREVIEW_${maxSecondsPreview}S" else if (liveOk) "FULL_LIVE_COMPATIBLE" else "FULL_OFFLINE_BLOCK",
                peakAfterDbfs = postCheck.samplePeakDbfs,
                lufsAfterEstimate = postCheck.lufsIntegrated
            )
        } finally {
            intermediates.forEach { if (it.exists()) it.delete() }
        }
    }

    private fun copyFirstFrames(src: File, dst: File, maxFrames: Long) {
        val h = WavCodec.readHeader(src)
        WavCodec.StreamingWavWriter(dst, h.sampleRate, h.channels, 16).use { writer ->
            WavCodec.streamFrames(src, BLOCK_FRAMES) { _, interleaved, framesRead, framesOffset ->
                val remaining = maxFrames - framesOffset
                if (remaining <= 0L) return@streamFrames false
                val take = minOf(remaining, framesRead.toLong()).toInt()
                writer.writeInterleaved(interleaved, take)
                framesOffset + take < maxFrames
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

    private fun mixTwoWavs(dryFile: File, wetFile: File, outFile: File, wetMix: Double) {
        val h = WavCodec.readHeader(dryFile)
        val ch = h.channels
        val wetChunks = mutableListOf<DoubleArray>()
        WavCodec.streamFrames(wetFile, BLOCK_FRAMES) { _, wetBuf, framesRead, _ ->
            wetChunks.add(wetBuf.copyOf(framesRead * ch))
            true
        }
        var chunkIdx = 0
        WavCodec.StreamingWavWriter(outFile, h.sampleRate, ch, 16).use { w ->
            WavCodec.streamFrames(dryFile, BLOCK_FRAMES) { _, dryBuf, nA, _ ->
                val wb = wetChunks.getOrNull(chunkIdx++)
                for (i in 0 until nA * ch) {
                    val vb = if (wb != null && i < wb.size) wb[i] else 0.0
                    dryBuf[i] = (dryBuf[i] * (1.0 - wetMix) + vb * wetMix).coerceIn(-1.0, 1.0)
                }
                w.writeInterleaved(dryBuf, nA)
                true
            }
        }
    }

    private fun applyGainAndCeiling(src: File, dst: File, gainDb: Double, ceilingDb: Double, isCancelled: () -> Boolean) {
        val gLin = dbToLin(gainDb)
        val ceil = dbToLin(ceilingDb)
        val h = WavCodec.readHeader(src)
        val ch = h.channels
        val rel = exp(-1.0 / (0.06 * h.sampleRate))
        var limEnv = 1.0
        val outBits = if (h.bitsPerSample >= 24) 24 else 16
        WavCodec.StreamingWavWriter(dst, h.sampleRate, ch, outBits).use { writer ->
            WavCodec.streamFrames(src, BLOCK_FRAMES) { _, buf, frames, _ ->
                if (isCancelled()) return@streamFrames false
                for (f in 0 until frames) {
                    val i = f * ch
                    val gl = buf[i] * gLin
                    val gr = if (ch >= 2) buf[i + 1] * gLin else gl
                    val peak = max(abs(gl), abs(gr))
                    val target = if (peak > ceil && peak > 1e-6) ceil / peak else 1.0
                    limEnv = if (target < limEnv) target else rel * limEnv + (1.0 - rel) * target
                    buf[i] = (gl * limEnv).coerceIn(-1.0, 1.0)
                    if (ch >= 2) buf[i + 1] = (gr * limEnv).coerceIn(-1.0, 1.0)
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
