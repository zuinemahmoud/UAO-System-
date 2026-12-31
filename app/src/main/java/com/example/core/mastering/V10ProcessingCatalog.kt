package com.example.core.mastering

import org.json.JSONArray
import org.json.JSONObject

enum class V10Mode(val label: String, val subtitle: String) {
    AI_MASTERING("AI Mastering", "Auto diagnosis, adaptive chain, render & objective QC"),
    ASSISTED("Assisted", "AI recommends nodes; you approve, reject or edit every step"),
    MANUAL("Manual", "Full modular control, live preview & custom chains")
}

enum class EffectCategory(val label: String) {
    TONAL("Tonal / Clarity"),
    DYNAMICS("Dynamics"),
    STEREO("Stereo"),
    HARMONIC("Harmonic"),
    RESTORATION("Restoration"),
    MASTERING("Mastering")
}

enum class EngineSupportStatus(val label: String) {
    IMPLEMENTED("IMPLEMENTED"),
    PARTIAL("PARTIAL"),
    PLANNED("PLANNED"),
    UNAVAILABLE("UNAVAILABLE")
}

enum class ChannelProcessMode(val label: String) {
    STEREO("Stereo"),
    MID_SIDE("Mid / Side")
}

data class EffectParamSpec(
    val key: String,
    val label: String,
    val min: Double,
    val max: Double,
    val defaultValue: Double,
    val unit: String = "",
    val step: Double = 0.1
)

data class V10EffectSpec(
    val id: String,
    val name: String,
    val category: EffectCategory,
    val status: EngineSupportStatus,
    val backingEngine: String,
    val supportsLivePreview: Boolean,
    val supportsMidSide: Boolean,
    val description: String,
    val params: List<EffectParamSpec>,
    val note: String = ""
)

data class V10ChainNode(
    val nodeId: String,
    val effectId: String,
    val enabled: Boolean = true,
    val bypassed: Boolean = false,
    val channelMode: ChannelProcessMode = ChannelProcessMode.STEREO,
    val dryWet: Double = 1.0,
    val params: Map<String, Double> = emptyMap()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("nodeId", nodeId)
        put("effectId", effectId)
        put("enabled", enabled)
        put("bypassed", bypassed)
        put("channelMode", channelMode.name)
        put("dryWet", dryWet)
        put("params", JSONObject().apply {
            params.forEach { (k, v) -> if (v.isFinite()) put(k, v) }
        })
    }

    companion object {
        fun fromJsonObject(o: JSONObject): V10ChainNode {
            val pObj = o.optJSONObject("params")
            val pMap = linkedMapOf<String, Double>()
            if (pObj != null) {
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = pObj.optDouble(k, Double.NaN)
                    if (v.isFinite()) pMap[k] = v
                }
            }
            val mode = runCatching { ChannelProcessMode.valueOf(o.optString("channelMode", "STEREO")) }
                .getOrDefault(ChannelProcessMode.STEREO)
            return V10ChainNode(
                nodeId = o.optString("nodeId", "node_${System.nanoTime()}"),
                effectId = o.optString("effectId"),
                enabled = o.optBoolean("enabled", true),
                bypassed = o.optBoolean("bypassed", false),
                channelMode = mode,
                dryWet = o.optDouble("dryWet", 1.0).coerceIn(0.0, 1.0),
                params = pMap
            )
        }
    }
}

data class V10ProcessingPreset(
    val id: String,
    val name: String,
    val description: String,
    val targetLufs: Double,
    val targetTruePeakDbtp: Double,
    val isBuiltIn: Boolean,
    val origin: String = "built-in", // built-in | ai-generated | user
    val nodes: List<V10ChainNode>
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("description", description)
        put("targetLufs", targetLufs)
        put("targetTruePeakDbtp", targetTruePeakDbtp)
        put("isBuiltIn", isBuiltIn)
        put("origin", origin)
        put("nodes", JSONArray().apply { nodes.forEach { put(it.toJsonObject()) } })
    }

    companion object {
        fun fromJsonObject(o: JSONObject): V10ProcessingPreset {
            val arr = o.optJSONArray("nodes") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(V10ChainNode.fromJsonObject(it)) }
                }
            }
            return V10ProcessingPreset(
                id = o.optString("id", "preset_${System.currentTimeMillis()}"),
                name = o.optString("name", "Custom Preset"),
                description = o.optString("description", ""),
                targetLufs = o.optDouble("targetLufs", -14.0).coerceIn(-24.0, -6.0),
                targetTruePeakDbtp = o.optDouble("targetTruePeakDbtp", -1.0).coerceIn(-6.0, -0.1),
                isBuiltIn = false,
                origin = o.optString("origin", "user"),
                nodes = list
            )
        }
    }
}

/**
 * Authoritative V10 Processing Library Catalog.
 * Every IMPLEMENTED/PARTIAL control maps directly to real DSP code in UAO.
 * Missing/unsupported engines are explicitly flagged PLANNED or UNAVAILABLE — zero fake sliders.
 */
object V10ProcessingCatalog {

    val allEffects: List<V10EffectSpec> = listOf(
        // --- TONAL / CLARITY ---
        V10EffectSpec(
            id = "parametric_eq",
            name = "Parametric EQ",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (RBJ peaking)",
            supportsLivePreview = true,
            supportsMidSide = true,
            description = "Surgical peaking bell equalizer with stereo or Mid/Side routing.",
            params = listOf(
                EffectParamSpec("freqHz", "Frequency", 40.0, 16000.0, 1000.0, "Hz", 10.0),
                EffectParamSpec("gainDb", "Gain", -12.0, 12.0, 0.0, "dB", 0.25),
                EffectParamSpec("q", "Bandwidth (Q)", 0.3, 10.0, 1.0, "Q", 0.1)
            )
        ),
        V10EffectSpec(
            id = "dynamic_eq",
            name = "Dynamic EQ",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain + BiquadFilter",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Envelope-triggered dynamic attenuation/boost around a target band.",
            params = listOf(
                EffectParamSpec("freqHz", "Target Freq", 80.0, 12000.0, 3200.0, "Hz", 20.0),
                EffectParamSpec("q", "Q", 0.5, 8.0, 1.8, "Q", 0.1),
                EffectParamSpec("thresholdDb", "Threshold", -40.0, -3.0, -18.0, "dB", 0.5),
                EffectParamSpec("maxCutDb", "Max Attenuation", 0.0, 12.0, 4.0, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "clarity_enhancer",
            name = "Clarity Enhancement",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (2.8 kHz presence + 240 Hz mud trim)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Balanced presence lift paired with subtle lower-mid decluttering.",
            params = listOf(
                EffectParamSpec("amount", "Amount", 0.0, 1.0, 0.35, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "spectral_balance",
            name = "Spectral Balance (3-Band)",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "LiveDspChain / BiquadFilter 3-band",
            supportsLivePreview = true,
            supportsMidSide = true,
            description = "Low shelf (120 Hz), mid bell (1.2 kHz), and high shelf (6 kHz).",
            params = listOf(
                EffectParamSpec("lowDb", "Low (120 Hz)", -12.0, 12.0, 0.0, "dB", 0.25),
                EffectParamSpec("midDb", "Mid (1.2 kHz)", -12.0, 12.0, 0.0, "dB", 0.25),
                EffectParamSpec("highDb", "High (6 kHz)", -12.0, 12.0, 0.0, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "warmth",
            name = "Warmth",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (160 Hz low shelf)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Smooth low-mid body shelf at 160 Hz.",
            params = listOf(
                EffectParamSpec("gainDb", "Warmth", -6.0, 8.0, 1.5, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "brightness",
            name = "Brightness",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (5.5 kHz high shelf)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "High-frequency sheen centered at 5.5 kHz.",
            params = listOf(
                EffectParamSpec("gainDb", "Brightness", -6.0, 8.0, 1.0, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "presence",
            name = "Presence",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (3.2 kHz peaking)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Vocal & lead definition boost/cut around 3.2 kHz.",
            params = listOf(
                EffectParamSpec("gainDb", "Presence", -8.0, 8.0, 1.5, "dB", 0.25),
                EffectParamSpec("q", "Q", 0.5, 4.0, 1.2, "Q", 0.1)
            )
        ),
        V10EffectSpec(
            id = "air",
            name = "Air Shelf",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (11 kHz high shelf)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Open top-end shimmer above 11 kHz.",
            params = listOf(
                EffectParamSpec("gainDb", "Air", -4.0, 8.0, 1.5, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "mud_reduction",
            name = "Mud Reduction",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (250 Hz peaking cut)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Reduces low-mid boxiness/buildup (180–400 Hz).",
            params = listOf(
                EffectParamSpec("freqHz", "Center Freq", 160.0, 420.0, 260.0, "Hz", 10.0),
                EffectParamSpec("cutDb", "Cut", 0.0, 8.0, 2.5, "dB", 0.25),
                EffectParamSpec("q", "Q", 0.7, 4.0, 1.6, "Q", 0.1)
            )
        ),
        V10EffectSpec(
            id = "harshness_reduction",
            name = "Harshness Reduction",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (3.8 kHz peaking cut)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Tames abrasive upper-mid fatigue (2.5–6 kHz).",
            params = listOf(
                EffectParamSpec("freqHz", "Center Freq", 2400.0, 6500.0, 3800.0, "Hz", 50.0),
                EffectParamSpec("cutDb", "Cut", 0.0, 8.0, 2.0, "dB", 0.25),
                EffectParamSpec("q", "Q", 0.8, 6.0, 2.2, "Q", 0.1)
            )
        ),
        V10EffectSpec(
            id = "resonance_control",
            name = "Resonance Notch",
            category = EffectCategory.TONAL,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "BiquadFilter (high-Q notch/peaking)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Narrow high-Q attenuation to suppress tonal ringing.",
            params = listOf(
                EffectParamSpec("freqHz", "Resonance Freq", 60.0, 14000.0, 800.0, "Hz", 10.0),
                EffectParamSpec("cutDb", "Cut", 0.0, 12.0, 4.0, "dB", 0.25),
                EffectParamSpec("q", "Q", 3.0, 14.0, 6.0, "Q", 0.5)
            )
        ),

        // --- DYNAMICS ---
        V10EffectSpec(
            id = "compressor",
            name = "Compressor (Soft-Knee)",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "LiveDspChain / V10ModularDspChain",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Stereo-linked soft-knee dynamics compressor with makeup gain.",
            params = listOf(
                EffectParamSpec("thresholdDb", "Threshold", -40.0, 0.0, -16.0, "dB", 0.5),
                EffectParamSpec("ratio", "Ratio", 1.0, 12.0, 2.5, ":1", 0.25),
                EffectParamSpec("attackMs", "Attack", 1.0, 120.0, 15.0, "ms", 1.0),
                EffectParamSpec("releaseMs", "Release", 20.0, 800.0, 140.0, "ms", 10.0),
                EffectParamSpec("kneeDb", "Knee", 0.0, 12.0, 6.0, "dB", 0.5),
                EffectParamSpec("makeupDb", "Makeup Gain", 0.0, 12.0, 0.0, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "multiband_compressor",
            name = "Multiband Compressor (3-Band)",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (200 Hz / 3.5 kHz split)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Independent Low, Mid, and High band compression with balanced summing.",
            params = listOf(
                EffectParamSpec("lowThreshDb", "Low Threshold", -36.0, -3.0, -18.0, "dB", 0.5),
                EffectParamSpec("midThreshDb", "Mid Threshold", -36.0, -3.0, -16.0, "dB", 0.5),
                EffectParamSpec("highThreshDb", "High Threshold", -36.0, -3.0, -18.0, "dB", 0.5),
                EffectParamSpec("ratio", "Ratio", 1.0, 8.0, 2.2, ":1", 0.2)
            )
        ),
        V10EffectSpec(
            id = "expander",
            name = "Expander",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Downward expander gently increasing dynamic range & reducing low noise.",
            params = listOf(
                EffectParamSpec("thresholdDb", "Threshold", -60.0, -12.0, -36.0, "dB", 1.0),
                EffectParamSpec("ratio", "Ratio", 1.0, 4.0, 1.8, ":1", 0.1),
                EffectParamSpec("rangeDb", "Max Reduction", 0.0, 18.0, 8.0, "dB", 0.5)
            )
        ),
        V10EffectSpec(
            id = "transient_shaper",
            name = "Transient Shaper",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (fast/slow envelope diff)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Shapes attack snap and sustain body independently of threshold.",
            params = listOf(
                EffectParamSpec("attack", "Attack", -1.0, 1.0, 0.25, "", 0.05),
                EffectParamSpec("sustain", "Sustain", -1.0, 1.0, 0.0, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "punch_enhancer",
            name = "Punch Enhancement",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (low-mid transient lift)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Adds rhythmic kick/snare impact with gentle crest preservation.",
            params = listOf(
                EffectParamSpec("amount", "Punch", 0.0, 1.0, 0.35, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "soft_clipper",
            name = "Soft Clipper",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (tanh waveshaper)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Tames stray peaks transparently before final limiting.",
            params = listOf(
                EffectParamSpec("drive", "Drive", 0.0, 1.0, 0.2, "", 0.05),
                EffectParamSpec("ceilingDb", "Ceiling", -6.0, -0.1, -0.5, "dB", 0.1)
            )
        ),
        V10EffectSpec(
            id = "limiter",
            name = "Peak Limiter",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "LiveDspChain / V10ModularDspChain",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Strict brickwall ceiling limiter protecting against digital overs.",
            params = listOf(
                EffectParamSpec("gainDb", "Input Drive", -6.0, 12.0, 0.0, "dB", 0.25),
                EffectParamSpec("ceilingDb", "Ceiling", -6.0, -0.1, -1.0, "dBTP", 0.1),
                EffectParamSpec("releaseMs", "Release", 15.0, 400.0, 60.0, "ms", 5.0)
            )
        ),
        V10EffectSpec(
            id = "clipping_correction",
            name = "True De-Clip (Cubic Hermite)",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.trueDeClipWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Detects flat-topped clipped runs and reconstructs curved peaks via cubic Hermite splines with headroom scaling.",
            params = listOf(
                EffectParamSpec("strength", "Repair Strength", 0.1, 1.0, 0.85, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "crest_factor_control",
            name = "Crest Factor Control",
            category = EffectCategory.DYNAMICS,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (adaptive comp + ceiling)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Balances peak-to-RMS ratio gently toward musical targets.",
            params = listOf(
                EffectParamSpec("targetCrestDb", "Target Crest", 6.0, 18.0, 11.0, "dB", 0.5)
            )
        ),

        // --- STEREO ---
        V10EffectSpec(
            id = "stereo_width",
            name = "Stereo Width",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (Mid/Side matrix)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Adjusts stereo image width from mono (0.0) to wide (1.8).",
            params = listOf(
                EffectParamSpec("width", "Width", 0.0, 1.8, 1.0, "x", 0.05)
            )
        ),
        V10EffectSpec(
            id = "mid_side_eq",
            name = "Mid/Side Gain & Balance",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (M/S encode-decode)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Independent Mid and Side level shaping.",
            params = listOf(
                EffectParamSpec("midGainDb", "Mid Gain", -6.0, 6.0, 0.0, "dB", 0.25),
                EffectParamSpec("sideGainDb", "Side Gain", -12.0, 6.0, 0.0, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "phase_correction",
            name = "Phase Correction",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (Right polarity / delay)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Polarity invert option & micro sample alignment for phase issues.",
            params = listOf(
                EffectParamSpec("invertRight", "Invert Right (0/1)", 0.0, 1.0, 0.0, "", 1.0),
                EffectParamSpec("narrowSide", "Side Tame", 0.0, 1.0, 0.0, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "mono_compatibility",
            name = "Mono Bass Anchor",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (LR HPF/LPF bass fold)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Centers sub/low frequencies to mono below crossover for club & phone translation.",
            params = listOf(
                EffectParamSpec("crossoverHz", "Crossover", 60.0, 260.0, 120.0, "Hz", 10.0)
            )
        ),
        V10EffectSpec(
            id = "stereo_balance",
            name = "Stereo L/R Balance",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Corrects left/right loudness offset cleanly.",
            params = listOf(
                EffectParamSpec("balance", "Balance (-L / +R)", -1.0, 1.0, 0.0, "", 0.02)
            )
        ),
        V10EffectSpec(
            id = "spatial_enhancement",
            name = "Spatial Enhancement",
            category = EffectCategory.STEREO,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (HF Side shelf)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Gentle air-band Side lift keeping bass firmly anchored.",
            params = listOf(
                EffectParamSpec("amount", "Space", 0.0, 1.0, 0.25, "", 0.05)
            )
        ),

        // --- HARMONIC PROCESSING ---
        V10EffectSpec(
            id = "harmonic_exciter",
            name = "Harmonic Exciter",
            category = EffectCategory.HARMONIC,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (HPF + odd/even harmonics)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Synthesizes high-frequency harmonic sparkle (NOT musical pitch harmonization).",
            params = listOf(
                EffectParamSpec("freqHz", "Crossover Freq", 1500.0, 8000.0, 3500.0, "Hz", 100.0),
                EffectParamSpec("amount", "Amount", 0.0, 1.0, 0.25, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "tape_saturation",
            name = "Tape Saturation",
            category = EffectCategory.HARMONIC,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "LiveDspChain / V10ModularDspChain (tanh + HF soften)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Symmetric analog tape-style soft compression & gentle HF rounding.",
            params = listOf(
                EffectParamSpec("drive", "Drive", 0.0, 1.0, 0.25, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "tube_coloration",
            name = "Tube Coloration",
            category = EffectCategory.HARMONIC,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (asymmetric soft curve + DC block)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Subtle even-harmonic warmth with automatic DC blocking.",
            params = listOf(
                EffectParamSpec("drive", "Drive", 0.0, 1.0, 0.25, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "bass_enhancement",
            name = "Bass Harmonic Enhancement",
            category = EffectCategory.HARMONIC,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (LPF 120 Hz harmonic synth)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Adds upper-bass harmonics so low end translates on small phone speakers.",
            params = listOf(
                EffectParamSpec("amount", "Amount", 0.0, 1.0, 0.3, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "musical_harmonizer",
            name = "Musical Harmonizer (Pitch-Shift)",
            category = EffectCategory.HARMONIC,
            status = EngineSupportStatus.PARTIAL,
            backingEngine = "SampleStudioEngine.pitchShiftWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "True pitch-shifted harmony voice blended with dry signal (distinct from harmonic excitation).",
            params = listOf(
                EffectParamSpec("semitones", "Interval", -12.0, 12.0, 7.0, "st", 1.0)
            ),
            note = "Offline render only (phase-vocoder/resampling CPU load). Not real-time on Galaxy A05s."
        ),

        // --- RESTORATION (V11 Honest Separation) ---
        V10EffectSpec(
            id = "spectral_denoise",
            name = "Spectral De-Noise (STFT OLA)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.spectralDeNoiseWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "True 1024-pt Hann overlap-add spectral subtraction with noise profile & anti-musical-noise smoothing (distinct from Noise Gate).",
            params = listOf(
                EffectParamSpec("strength", "Strength", 0.1, 1.0, 0.65, "", 0.05),
                EffectParamSpec("overSubtraction", "Over-Subtraction", 0.8, 2.8, 1.6, "x", 0.1),
                EffectParamSpec("spectralFloor", "Spectral Floor", 0.02, 0.35, 0.08, "", 0.02)
            )
        ),
        V10EffectSpec(
            id = "spectral_prominence",
            name = "Spectral Prominence Cleaner (STFT)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.cleanSpectralProminenceWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "1024-pt Hann 50% OLA spectral envelope flattener removing harsh narrowband resonances & whistling peaks.",
            params = listOf(
                EffectParamSpec("strength", "Strength", 0.15, 1.0, 0.65, "", 0.05),
                EffectParamSpec("thresholdDb", "Prominence Threshold", 2.5, 16.0, 6.0, "dB", 0.5)
            )
        ),
        V10EffectSpec(
            id = "denoise",
            name = "Noise Gate (Time-Domain)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioCleaner.cleanWav (downward gate)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Time-domain downward noise gate for quiet pauses (NOT spectral denoising).",
            params = listOf(
                EffectParamSpec("thresholdDb", "Threshold", -70.0, -25.0, -48.0, "dB", 1.0)
            )
        ),
        V10EffectSpec(
            id = "de_click",
            name = "De-Click (Transient-Safe)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.deClickAndDeCrackleWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Cross-chunk impulse repair with percussive transient protection.",
            params = listOf(
                EffectParamSpec("sensitivity", "Sensitivity", 0.1, 0.98, 0.65, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "de_crackle",
            name = "De-Crackle",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.deClickAndDeCrackleWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Suppresses fine continuous vinyl/digital crackle while guarding attacks.",
            params = listOf(
                EffectParamSpec("sensitivity", "Sensitivity", 0.05, 0.95, 0.35, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "de_hum",
            name = "De-Hum (50/60 Hz × 5 Harmonics)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.deHumAndDeHissWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Cascaded narrow notch filters removing mains hum and harmonics 1..5.",
            params = listOf(
                EffectParamSpec("baseFreqHz", "Mains Freq (50/60)", 50.0, 60.0, 50.0, "Hz", 10.0),
                EffectParamSpec("harmonics", "Harmonics", 1.0, 6.0, 5.0, "", 1.0)
            )
        ),
        V10EffectSpec(
            id = "de_hiss",
            name = "Adaptive De-Hiss",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.deHumAndDeHissWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Gentle HF attenuation (> 5.2 kHz) triggered only on steady quiet hiss.",
            params = listOf(
                EffectParamSpec("cutDb", "Hiss Cut", 0.5, 12.0, 4.5, "dB", 0.5)
            )
        ),
        V10EffectSpec(
            id = "de_ess",
            name = "De-Ess",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (band-split sibilance duck)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Reduces harsh sibilance around 5.5–9 kHz dynamically.",
            params = listOf(
                EffectParamSpec("freqHz", "Sibilance Freq", 4500.0, 9500.0, 6800.0, "Hz", 100.0),
                EffectParamSpec("amount", "Reduction", 0.0, 1.0, 0.4, "", 0.05)
            )
        ),
        V10EffectSpec(
            id = "vocal_restore",
            name = "Vocal Restoration Suite",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.vocalRestoreWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Dynamic De-Plosive, natural De-Breath, Vocal De-Click, De-Ess & Clarity lift.",
            params = listOf(
                EffectParamSpec("dePlosiveHz", "De-Plosive Hz", 60.0, 140.0, 95.0, "Hz", 5.0),
                EffectParamSpec("deBreathDb", "De-Breath Atten", 0.0, 12.0, 6.0, "dB", 0.5),
                EffectParamSpec("deEssAmount", "De-Ess", 0.0, 1.0, 0.42, "", 0.05),
                EffectParamSpec("clarityDb", "Clarity", -2.0, 4.0, 1.5, "dB", 0.25)
            )
        ),
        V10EffectSpec(
            id = "silence_management",
            name = "Silence / DC Repair",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain (DC HPF 20 Hz)",
            supportsLivePreview = true,
            supportsMidSide = false,
            description = "Removes DC offset & sub-sonic rumble cleanly.",
            params = listOf(
                EffectParamSpec("hpfHz", "Sub-cut HPF", 15.0, 45.0, 22.0, "Hz", 1.0)
            )
        ),
        V10EffectSpec(
            id = "spectral_repair",
            name = "Spectral Inpainting Repair",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.applySpectralRepairRegions",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "STFT time-frequency surgical attenuate / neighbor-replace repair.",
            params = listOf(
                EffectParamSpec("attenuationDb", "Attenuation", 3.0, 36.0, 12.0, "dB", 1.0)
            ),
            note = "Interactive box selection available in V11 Spectral Repair Studio."
        ),
        V10EffectSpec(
            id = "de_reverb",
            name = "De-Reverb (STFT Tail Suppression)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.deReverbWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Classical STFT late-reverb tail suppression preserving sharp onsets.",
            params = listOf(
                EffectParamSpec("strength", "Strength", 0.05, 1.0, 0.50, "", 0.05),
                EffectParamSpec("decayMs", "Tail Decay", 120.0, 1500.0, 450.0, "ms", 10.0),
                EffectParamSpec("spectralFloor", "Spectral Floor", 0.05, 0.60, 0.14, "", 0.02)
            ),
            note = "Classical non-neural STFT dereverberation (not WPE/neural separation)."
        ),
        V10EffectSpec(
            id = "distortion_reduction",
            name = "Distortion Reduction (Classical)",
            category = EffectCategory.RESTORATION,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AudioRestorationEngine.reduceDistortionWav",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Mild soft-saturation knee expansion, waveform kink softening, and HF fizz damping.",
            params = listOf(
                EffectParamSpec("strength", "Strength", 0.05, 1.0, 0.55, "", 0.05),
                EffectParamSpec("kneeThreshold", "Knee", 0.35, 0.95, 0.62, "", 0.02),
                EffectParamSpec("fizzReduction", "Fizz Damper", 0.0, 1.0, 0.35, "", 0.05)
            ),
            note = "Classical mild distortion reducer; complements True De-Clip without claiming recovery of destroyed hard-fuzz."
        ),

        // --- MASTERING ---
        V10EffectSpec(
            id = "loudness_optimization",
            name = "Loudness Optimization (BS.1770-4)",
            category = EffectCategory.MASTERING,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "UaoV9MasteringEngine / 2-pass normalize + limiter",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Calibrates integrated loudness toward streaming/club target with TP safety.",
            params = listOf(
                EffectParamSpec("targetLufs", "Target LUFS", -24.0, -7.0, -14.0, "LUFS", 0.5),
                EffectParamSpec("truePeakDbtp", "True Peak Ceiling", -3.0, -0.1, -1.0, "dBTP", 0.1)
            )
        ),
        V10EffectSpec(
            id = "album_loudness_matching",
            name = "Album Loudness Matching",
            category = EffectCategory.MASTERING,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "AlbumIntelligenceEngine (V8)",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Cohesive album-wide LUFS spread suggestions (capped ±3 dB).",
            params = emptyList(),
            note = "Run across multiple tracks from Album Intelligence / Batch."
        ),
        V10EffectSpec(
            id = "streaming_delivery",
            name = "Streaming Delivery Target",
            category = EffectCategory.MASTERING,
            status = EngineSupportStatus.IMPLEMENTED,
            backingEngine = "V10ModularDspChain + QualityControlEngine",
            supportsLivePreview = false,
            supportsMidSide = false,
            description = "Enforces -14 LUFS / -1.0 dBTP streaming readiness with final QC gate.",
            params = listOf(
                EffectParamSpec("targetLufs", "Target LUFS", -18.0, -10.0, -14.0, "LUFS", 0.5),
                EffectParamSpec("truePeakDbtp", "Ceiling", -2.0, -0.5, -1.0, "dBTP", 0.1)
            )
        )
    )

    fun specById(id: String): V10EffectSpec? = allEffects.firstOrNull { it.id == id }

    fun createDefaultNode(effectId: String): V10ChainNode? {
        val spec = specById(effectId) ?: return null
        if (spec.status == EngineSupportStatus.PLANNED || spec.status == EngineSupportStatus.UNAVAILABLE) return null
        return V10ChainNode(
            nodeId = "${effectId}_${System.nanoTime()}",
            effectId = effectId,
            enabled = true,
            bypassed = false,
            dryWet = 1.0,
            params = spec.params.associate { it.key to it.defaultValue }
        )
    }

    /**
     * Hard safety gate: validates and clamps every AI-generated or imported chain node.
     * Rejects unknown, PLANNED, or UNAVAILABLE engines; removes unknown keys; replaces NaN/Inf.
     */
    fun validateAndClampNode(node: V10ChainNode): V10ChainNode? {
        val spec = specById(node.effectId) ?: return null
        if (spec.status == EngineSupportStatus.PLANNED || spec.status == EngineSupportStatus.UNAVAILABLE) return null
        val clampedParams = linkedMapOf<String, Double>()
        spec.params.forEach { pSpec ->
            val raw = node.params[pSpec.key]
            val safe = if (raw == null || !raw.isFinite()) pSpec.defaultValue else raw.coerceIn(pSpec.min, pSpec.max)
            clampedParams[pSpec.key] = safe
        }
        val mode = if (spec.supportsMidSide) node.channelMode else ChannelProcessMode.STEREO
        val safeWet = if (node.dryWet.isFinite()) node.dryWet.coerceIn(0.0, 1.0) else 1.0
        return node.copy(
            channelMode = mode,
            dryWet = safeWet,
            params = clampedParams
        )
    }

    fun builtInPresets(): List<V10ProcessingPreset> = listOf(
        V10ProcessingPreset(
            id = "universal",
            name = "Universal",
            description = "Balanced transparent mastering suitable for most genres.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("u_1", "silence_management", params = mapOf("hpfHz" to 22.0)),
                V10ChainNode("u_2", "mud_reduction", params = mapOf("freqHz" to 250.0, "cutDb" to 1.5, "q" to 1.5)),
                V10ChainNode("u_3", "compressor", params = mapOf("thresholdDb" to -16.0, "ratio" to 2.0, "attackMs" to 20.0, "releaseMs" to 160.0, "kneeDb" to 6.0, "makeupDb" to 1.0)),
                V10ChainNode("u_4", "mono_compatibility", params = mapOf("crossoverHz" to 100.0)),
                V10ChainNode("u_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 60.0))
            )
        ),
        V10ProcessingPreset(
            id = "clean_transparent",
            name = "Clean & Transparent",
            description = "Minimal coloration preserving natural dynamics.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("ct_1", "silence_management", params = mapOf("hpfHz" to 20.0)),
                V10ChainNode("ct_2", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 70.0))
            )
        ),
        V10ProcessingPreset(
            id = "warm_analog",
            name = "Warm & Analog",
            description = "Gentle low-mid warmth, tape saturation & silky top end.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("wa_1", "warmth", params = mapOf("gainDb" to 1.75)),
                V10ChainNode("wa_2", "tape_saturation", params = mapOf("drive" to 0.30), dryWet = 0.65),
                V10ChainNode("wa_3", "tube_coloration", params = mapOf("drive" to 0.20), dryWet = 0.5),
                V10ChainNode("wa_4", "air", params = mapOf("gainDb" to 1.25)),
                V10ChainNode("wa_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 65.0))
            )
        ),
        V10ProcessingPreset(
            id = "punch_energy",
            name = "Punch & Energy",
            description = "Transient snap, controlled low end & soft-clip peak polish.",
            targetLufs = -12.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("pe_1", "transient_shaper", params = mapOf("attack" to 0.35, "sustain" to -0.1)),
                V10ChainNode("pe_2", "punch_enhancer", params = mapOf("amount" to 0.4)),
                V10ChainNode("pe_3", "multiband_compressor", params = mapOf("lowThreshDb" to -18.0, "midThreshDb" to -15.0, "highThreshDb" to -18.0, "ratio" to 2.5)),
                V10ChainNode("pe_4", "soft_clipper", params = mapOf("drive" to 0.25, "ceilingDb" to -0.5)),
                V10ChainNode("pe_5", "limiter", params = mapOf("gainDb" to 1.0, "ceilingDb" to -1.0, "releaseMs" to 45.0))
            )
        ),
        V10ProcessingPreset(
            id = "deep_house",
            name = "Deep House",
            description = "Tight mono sub, warm analog body, subtle width above mids.",
            targetLufs = -10.5,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("dh_1", "mono_compatibility", params = mapOf("crossoverHz" to 130.0)),
                V10ChainNode("dh_2", "bass_enhancement", params = mapOf("amount" to 0.35)),
                V10ChainNode("dh_3", "tape_saturation", params = mapOf("drive" to 0.25), dryWet = 0.6),
                V10ChainNode("dh_4", "spatial_enhancement", params = mapOf("amount" to 0.3)),
                V10ChainNode("dh_5", "limiter", params = mapOf("gainDb" to 1.0, "ceilingDb" to -1.0, "releaseMs" to 50.0))
            )
        ),
        V10ProcessingPreset(
            id = "electronic_club",
            name = "Electronic / Club",
            description = "Solid club translation with multiband control and mono sub.",
            targetLufs = -9.5,
            targetTruePeakDbtp = -0.8,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("ec_1", "silence_management", params = mapOf("hpfHz" to 28.0)),
                V10ChainNode("ec_2", "mono_compatibility", params = mapOf("crossoverHz" to 140.0)),
                V10ChainNode("ec_3", "multiband_compressor", params = mapOf("lowThreshDb" to -16.0, "midThreshDb" to -14.0, "highThreshDb" to -16.0, "ratio" to 2.8)),
                V10ChainNode("ec_4", "harmonic_exciter", params = mapOf("freqHz" to 4000.0, "amount" to 0.25)),
                V10ChainNode("ec_5", "soft_clipper", params = mapOf("drive" to 0.3, "ceilingDb" to -0.4)),
                V10ChainNode("ec_6", "limiter", params = mapOf("gainDb" to 1.5, "ceilingDb" to -0.8, "releaseMs" to 40.0))
            )
        ),
        V10ProcessingPreset(
            id = "vocal_clarity",
            name = "Vocal Clarity",
            description = "Decluttered low-mids, natural presence lift & gentle de-essing.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("vc_1", "mud_reduction", params = mapOf("freqHz" to 260.0, "cutDb" to 2.5, "q" to 1.6)),
                V10ChainNode("vc_2", "presence", params = mapOf("gainDb" to 2.0, "q" to 1.2)),
                V10ChainNode("vc_3", "de_ess", params = mapOf("freqHz" to 6800.0, "amount" to 0.45)),
                V10ChainNode("vc_4", "compressor", params = mapOf("thresholdDb" to -18.0, "ratio" to 2.4, "attackMs" to 12.0, "releaseMs" to 120.0, "kneeDb" to 6.0, "makeupDb" to 1.5)),
                V10ChainNode("vc_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 60.0))
            )
        ),
        V10ProcessingPreset(
            id = "cinematic",
            name = "Cinematic",
            description = "Wide dynamic range preservation with gentle air and spatial depth.",
            targetLufs = -18.0,
            targetTruePeakDbtp = -1.5,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("cin_1", "silence_management", params = mapOf("hpfHz" to 18.0)),
                V10ChainNode("cin_2", "air", params = mapOf("gainDb" to 1.0)),
                V10ChainNode("cin_3", "spatial_enhancement", params = mapOf("amount" to 0.35)),
                V10ChainNode("cin_4", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.5, "releaseMs" to 90.0))
            )
        ),
        V10ProcessingPreset(
            id = "streaming_optimized",
            name = "Streaming Optimized",
            description = "Strict -14 LUFS / -1.0 dBTP ready for streaming normalization.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("st_1", "silence_management", params = mapOf("hpfHz" to 22.0)),
                V10ChainNode("st_2", "spectral_balance", params = mapOf("lowDb" to 0.5, "midDb" to 0.0, "highDb" to 0.5)),
                V10ChainNode("st_3", "compressor", params = mapOf("thresholdDb" to -15.0, "ratio" to 2.0, "attackMs" to 18.0, "releaseMs" to 150.0, "kneeDb" to 6.0, "makeupDb" to 0.5)),
                V10ChainNode("st_4", "streaming_delivery", params = mapOf("targetLufs" to -14.0, "truePeakDbtp" to -1.0))
            )
        ),
        V10ProcessingPreset(
            id = "custom_mfth",
            name = "Custom MFTH",
            description = "Signature MFTH warmth, clarity, anchored sub & controlled ceiling.",
            targetLufs = -13.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("mf_1", "silence_management", params = mapOf("hpfHz" to 24.0)),
                V10ChainNode("mf_2", "mud_reduction", params = mapOf("freqHz" to 240.0, "cutDb" to 2.0, "q" to 1.6)),
                V10ChainNode("mf_3", "clarity_enhancer", params = mapOf("amount" to 0.35)),
                V10ChainNode("mf_4", "tape_saturation", params = mapOf("drive" to 0.22), dryWet = 0.6),
                V10ChainNode("mf_5", "mono_compatibility", params = mapOf("crossoverHz" to 115.0)),
                V10ChainNode("mf_6", "stereo_width", params = mapOf("width" to 1.12)),
                V10ChainNode("mf_7", "limiter", params = mapOf("gainDb" to 0.5, "ceilingDb" to -1.0, "releaseMs" to 55.0))
            )
        ),
        V10ProcessingPreset(
            id = "lofi_tape",
            name = "Lo-Fi Tape Warmth",
            description = "Vintage cassette saturation, softened highs & cozy mid warmth.",
            targetLufs = -14.5,
            targetTruePeakDbtp = -1.2,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("lf_1", "warmth", params = mapOf("gainDb" to 2.25)),
                V10ChainNode("lf_2", "tape_saturation", params = mapOf("drive" to 0.48), dryWet = 0.72),
                V10ChainNode("lf_3", "harshness_reduction", params = mapOf("freqHz" to 4800.0, "cutDb" to 2.5, "q" to 1.4)),
                V10ChainNode("lf_4", "compressor", params = mapOf("thresholdDb" to -18.0, "ratio" to 2.2, "attackMs" to 25.0, "releaseMs" to 210.0, "kneeDb" to 8.0, "makeupDb" to 1.0)),
                V10ChainNode("lf_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.2, "releaseMs" to 80.0))
            )
        ),
        V10ProcessingPreset(
            id = "acoustic_intimate",
            name = "Acoustic Intimate",
            description = "Natural guitar/piano dynamics with open air and subtle body.",
            targetLufs = -16.0,
            targetTruePeakDbtp = -1.2,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("ac_1", "silence_management", params = mapOf("hpfHz" to 26.0)),
                V10ChainNode("ac_2", "mud_reduction", params = mapOf("freqHz" to 230.0, "cutDb" to 1.25, "q" to 1.4)),
                V10ChainNode("ac_3", "air", params = mapOf("gainDb" to 1.5)),
                V10ChainNode("ac_4", "spatial_enhancement", params = mapOf("amount" to 0.2)),
                V10ChainNode("ac_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.2, "releaseMs" to 85.0))
            )
        ),
        V10ProcessingPreset(
            id = "podcast_broadcast",
            name = "Podcast & Radio Pro",
            description = "Speech intelligibility, plosive/sibilance control & EBU headroom.",
            targetLufs = -16.0,
            targetTruePeakDbtp = -1.5,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("pb_1", "silence_management", params = mapOf("hpfHz" to 42.0)),
                V10ChainNode("pb_2", "vocal_restore", params = mapOf("dePlosiveHz" to 95.0, "deBreathDb" to 5.5, "deEssAmount" to 0.45, "clarityDb" to 1.5)),
                V10ChainNode("pb_3", "presence", params = mapOf("gainDb" to 1.75, "q" to 1.3)),
                V10ChainNode("pb_4", "compressor", params = mapOf("thresholdDb" to -20.0, "ratio" to 3.2, "attackMs" to 10.0, "releaseMs" to 110.0, "kneeDb" to 6.0, "makeupDb" to 2.0)),
                V10ChainNode("pb_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.5, "releaseMs" to 60.0))
            )
        ),
        V10ProcessingPreset(
            id = "hiphop_trap_sub",
            name = "Hip-Hop / Trap Sub",
            description = "Centered 808 punch, tight transient snap & crisp hi-hat air.",
            targetLufs = -10.0,
            targetTruePeakDbtp = -0.8,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("ht_1", "mono_compatibility", params = mapOf("crossoverHz" to 135.0)),
                V10ChainNode("ht_2", "bass_enhancement", params = mapOf("amount" to 0.45)),
                V10ChainNode("ht_3", "punch_enhancer", params = mapOf("amount" to 0.4)),
                V10ChainNode("ht_4", "air", params = mapOf("gainDb" to 1.25)),
                V10ChainNode("ht_5", "soft_clipper", params = mapOf("drive" to 0.35, "ceilingDb" to -0.5)),
                V10ChainNode("ht_6", "limiter", params = mapOf("gainDb" to 1.25, "ceilingDb" to -0.8, "releaseMs" to 42.0))
            )
        ),
        V10ProcessingPreset(
            id = "rock_metal_glue",
            name = "Rock / Metal Glue",
            description = "Controlled guitars, midrange clarity & energetic bus glue.",
            targetLufs = -10.5,
            targetTruePeakDbtp = -0.9,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("rm_1", "silence_management", params = mapOf("hpfHz" to 30.0)),
                V10ChainNode("rm_2", "harshness_reduction", params = mapOf("freqHz" to 3600.0, "cutDb" to 1.75, "q" to 2.0)),
                V10ChainNode("rm_3", "multiband_compressor", params = mapOf("lowThreshDb" to -17.0, "midThreshDb" to -15.0, "highThreshDb" to -17.0, "ratio" to 2.6)),
                V10ChainNode("rm_4", "tube_coloration", params = mapOf("drive" to 0.25), dryWet = 0.55),
                V10ChainNode("rm_5", "limiter", params = mapOf("gainDb" to 1.0, "ceilingDb" to -0.9, "releaseMs" to 45.0))
            )
        ),
        V10ProcessingPreset(
            id = "afrobeat_groove",
            name = "Afrobeat / Reggaeton",
            description = "Warm rhythmic low-end, lively percussion & wide stereo chorus.",
            targetLufs = -11.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("af_1", "mono_compatibility", params = mapOf("crossoverHz" to 120.0)),
                V10ChainNode("af_2", "bass_enhancement", params = mapOf("amount" to 0.35)),
                V10ChainNode("af_3", "transient_shaper", params = mapOf("attack" to 0.3, "sustain" to 0.05)),
                V10ChainNode("af_4", "brightness", params = mapOf("gainDb" to 1.0)),
                V10ChainNode("af_5", "stereo_width", params = mapOf("width" to 1.15)),
                V10ChainNode("af_6", "limiter", params = mapOf("gainDb" to 0.75, "ceilingDb" to -1.0, "releaseMs" to 50.0))
            )
        ),
        V10ProcessingPreset(
            id = "classical_pure",
            name = "Classical Pure Dynamics",
            description = "Preserve orchestral crests with gentle -20 LUFS transparent ceiling.",
            targetLufs = -20.0,
            targetTruePeakDbtp = -1.5,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("cl_1", "silence_management", params = mapOf("hpfHz" to 18.0)),
                V10ChainNode("cl_2", "air", params = mapOf("gainDb" to 0.5)),
                V10ChainNode("cl_3", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.5, "releaseMs" to 120.0))
            )
        ),
        V10ProcessingPreset(
            id = "dereverb_room_fix",
            name = "De-Reverb Room Fix",
            description = "Tames boxy room echo & sharpens vocal/instrument focus.",
            targetLufs = -15.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("dr_1", "de_reverb", params = mapOf("strength" to 0.55, "decayMs" to 420.0, "spectralFloor" to 0.14)),
                V10ChainNode("dr_2", "mud_reduction", params = mapOf("freqHz" to 280.0, "cutDb" to 2.25, "q" to 1.7)),
                V10ChainNode("dr_3", "presence", params = mapOf("gainDb" to 1.25, "q" to 1.2)),
                V10ChainNode("dr_4", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 65.0))
            )
        ),
        V10ProcessingPreset(
            id = "clipping_rescue",
            name = "Clipping & Distortion Rescue",
            description = "Repairs peaks, softens harsh distortion fizz & restores headroom.",
            targetLufs = -14.5,
            targetTruePeakDbtp = -1.2,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("cr_1", "clipping_correction", params = mapOf("strength" to 0.85)),
                V10ChainNode("cr_2", "distortion_reduction", params = mapOf("strength" to 0.55, "kneeThreshold" to 0.62, "fizzReduction" to 0.45)),
                V10ChainNode("cr_3", "harshness_reduction", params = mapOf("freqHz" to 4100.0, "cutDb" to 2.0, "q" to 2.2)),
                V10ChainNode("cr_4", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.2, "releaseMs" to 70.0))
            )
        ),
        V10ProcessingPreset(
            id = "vinyl_master",
            name = "Vinyl & Analog Archival",
            description = "De-click/crackle, sub-sonic mono & warm mastering balance.",
            targetLufs = -16.0,
            targetTruePeakDbtp = -1.5,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("vn_1", "de_click", params = mapOf("sensitivity" to 0.62)),
                V10ChainNode("vn_2", "de_crackle", params = mapOf("sensitivity" to 0.35)),
                V10ChainNode("vn_3", "mono_compatibility", params = mapOf("crossoverHz" to 150.0)),
                V10ChainNode("vn_4", "warmth", params = mapOf("gainDb" to 1.0)),
                V10ChainNode("vn_5", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.5, "releaseMs" to 85.0))
            )
        ),
        V10ProcessingPreset(
            id = "apple_music_ready",
            name = "Apple Music (-16 LUFS)",
            description = "Sound Check friendly dynamics with generous -1.0 dBTP ceiling.",
            targetLufs = -16.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("am_1", "silence_management", params = mapOf("hpfHz" to 22.0)),
                V10ChainNode("am_2", "spectral_balance", params = mapOf("lowDb" to 0.5, "midDb" to 0.0, "highDb" to 0.5)),
                V10ChainNode("am_3", "loudness_optimization", params = mapOf("targetLufs" to -16.0, "truePeakDbtp" to -1.0))
            )
        ),
        V10ProcessingPreset(
            id = "youtube_loudness",
            name = "YouTube (-14 LUFS)",
            description = "Balanced video soundtrack loudness with controlled vocal midrange.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("yt_1", "silence_management", params = mapOf("hpfHz" to 26.0)),
                V10ChainNode("yt_2", "clarity_enhancer", params = mapOf("amount" to 0.3)),
                V10ChainNode("yt_3", "compressor", params = mapOf("thresholdDb" to -16.0, "ratio" to 2.2, "attackMs" to 18.0, "releaseMs" to 145.0, "kneeDb" to 6.0, "makeupDb" to 0.75)),
                V10ChainNode("yt_4", "streaming_delivery", params = mapOf("targetLufs" to -14.0, "truePeakDbtp" to -1.0))
            )
        ),
        V10ProcessingPreset(
            id = "spectral_prominence_rescue",
            name = "Anti-Prominence Spectrale",
            description = "Tames sharp narrowband resonances and whistling peaks via 1024-pt STFT attenuation.",
            targetLufs = -14.0,
            targetTruePeakDbtp = -1.0,
            isBuiltIn = true,
            nodes = listOf(
                V10ChainNode("sp_1", "silence_management", params = mapOf("hpfHz" to 26.0)),
                V10ChainNode("sp_2", "spectral_prominence", params = mapOf("strength" to 0.68, "thresholdDb" to 5.5)),
                V10ChainNode("sp_3", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 65.0))
            )
        )
    )
}
