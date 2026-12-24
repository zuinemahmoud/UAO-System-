package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.mastering.*
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV10MasteringStudioTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v10_presets", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v10_master_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun validatorRejectsUnsupportedEnginesAndClampsInvalidAiParams() {
        // Implemented classical non-neural restoration engines validate & clamp; unknown engines must be rejected
        val dr = V10ProcessingCatalog.validateAndClampNode(V10ChainNode("p1", "de_reverb", params = mapOf("strength" to 9.0, "decayMs" to 50.0)))
        assertNotNull(dr)
        assertEquals(1.0, dr!!.params["strength"]!!, 1e-6)
        assertEquals(120.0, dr.params["decayMs"]!!, 1e-6)
        val ds = V10ProcessingCatalog.validateAndClampNode(V10ChainNode("p2", "distortion_reduction", params = mapOf("strength" to -1.0, "kneeThreshold" to 2.0)))
        assertNotNull(ds)
        assertEquals(0.05, ds!!.params["strength"]!!, 1e-6)
        assertEquals(0.95, ds.params["kneeThreshold"]!!, 1e-6)
        assertNull(V10ProcessingCatalog.validateAndClampNode(V10ChainNode("p3", "non_existent_fx")))

        // Out-of-bounds & NaN params must be clamped strictly
        val unsafe = V10ChainNode(
            nodeId = "eq1",
            effectId = "parametric_eq",
            dryWet = 99.0,
            params = mapOf("freqHz" to 999999.0, "gainDb" to Double.NaN, "q" to -5.0, "evilKey" to 123.0)
        )
        val safe = V10ProcessingCatalog.validateAndClampNode(unsafe)!!
        assertEquals(1.0, safe.dryWet, 1e-6)
        assertEquals(16000.0, safe.params["freqHz"]!!, 1e-6)
        assertEquals(0.0, safe.params["gainDb"]!!, 1e-6)
        assertEquals(0.3, safe.params["q"]!!, 1e-6)
        assertFalse(safe.params.containsKey("evilKey"))
    }

    @Test
    fun catalogHas10RealPresetsAndRoundTripsJsonWithUndoRedoHistory() {
        val presets = V10ProcessingCatalog.builtInPresets()
        assertTrue("Expected at least 10 V10 presets, got ${presets.size}", presets.size >= 10)
        val universal = presets.first { it.id == "universal" }
        val json = V10ModularDspChain.exportPresetJson(universal)
        val imported = V10ModularDspChain.importPresetJson(json)
        assertNotNull(imported)
        assertEquals(universal.nodes.size, imported!!.nodes.size)

        val hist = V10ChainHistory(universal.nodes)
        hist.push(universal.nodes.dropLast(1))
        assertTrue(hist.canUndo())
        assertEquals(universal.nodes.size, hist.undo().size)
        assertTrue(hist.canRedo())
        assertEquals(universal.nodes.size - 1, hist.redo().size)
    }

    @Test
    fun modularChainRendersCleanClippedNoisyPhaseAndPreservesOriginalSha256() {
        val src = File(workDir, "source.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, durationSeconds = 3.0)
        val origHash = PathSecurity.sha256(src)

        val out = File(workDir, "out_mastered.wav")
        val nodes = listOf(
            V10ChainNode("1", "silence_management", params = mapOf("hpfHz" to 25.0)),
            V10ChainNode("2", "mud_reduction", params = mapOf("freqHz" to 250.0, "cutDb" to 2.0, "q" to 1.5)),
            V10ChainNode("3", "compressor", params = mapOf("thresholdDb" to -16.0, "ratio" to 2.5, "attackMs" to 15.0, "releaseMs" to 120.0, "kneeDb" to 6.0, "makeupDb" to 1.0)),
            V10ChainNode("4", "multiband_compressor", params = mapOf("lowThreshDb" to -18.0, "midThreshDb" to -16.0, "highThreshDb" to -18.0, "ratio" to 2.2)),
            V10ChainNode("5", "transient_shaper", params = mapOf("attack" to 0.25, "sustain" to 0.0)),
            V10ChainNode("6", "mono_compatibility", params = mapOf("crossoverHz" to 120.0)),
            V10ChainNode("7", "tape_saturation", params = mapOf("drive" to 0.25), dryWet = 0.6),
            V10ChainNode("8", "tube_coloration", params = mapOf("drive" to 0.2), dryWet = 0.4),
            V10ChainNode("9", "de_ess", params = mapOf("freqHz" to 6800.0, "amount" to 0.3)),
            V10ChainNode("10", "loudness_optimization", params = mapOf("targetLufs" to -14.0, "truePeakDbtp" to -1.0))
        )

        val render = V10ModularDspChain.renderChainWav(src, out, nodes, workDir)
        assertTrue(out.exists() && out.length() > 1000L)
        assertEquals("Original source file must remain byte-for-byte untouched", origHash, PathSecurity.sha256(src))
        assertTrue("Loudness should be controlled near -14 LUFS", render.lufsAfterEstimate > -22.0 && render.lufsAfterEstimate < -8.0)
        assertTrue("Peak should stay safely bounded", render.peakAfterDbfs <= 0.05)

        // Verify live projection works for live-compatible chain
        val liveSubset = listOf(V10ChainNode("l1", "warmth", params = mapOf("gainDb" to 2.0)), V10ChainNode("l2", "limiter", params = mapOf("gainDb" to 0.0, "ceilingDb" to -1.0, "releaseMs" to 60.0)))
        assertTrue(V10ModularDspChain.isChainLiveCompatible(liveSubset))
        val liveParams = V10ModularDspChain.toLiveDspParams(liveSubset)
        assertTrue(liveParams.lowEqDb > 1.5f)
        assertEquals(-1.0f, liveParams.limiterCeilingDb, 0.05f)
    }

    @Test
    fun aiMasteringEngineDecidesNoTreatmentForSilentFileAndExecutesFullPipelineForNormalFile() {
        val silence = File(workDir, "silent.wav")
        WavCodec.StreamingWavWriter(silence, 44100, 2, 16).use { w ->
            w.writeInterleaved(DoubleArray(4096 * 2), 4096)
            w.writeInterleaved(DoubleArray(4096 * 2), 4096)
        }
        val silentAnalysis = AudioAnalyzer.analyzeWav(silence)
        val universal = V10ProcessingCatalog.builtInPresets().first { it.id == "universal" }
        val silentPlan = V10AiMasteringEngine.buildPlan(silentAnalysis, universal, V10Mode.AI_MASTERING)
        assertTrue("Silent audio should return NO_TREATMENT_NEEDED", silentPlan.noTreatmentNeeded)

        // Non-silent audio executes full plan + QC + explanation
        val music = File(workDir, "music.wav")
        writePhaseInvertedOrLowTone(music, phaseInvert = true)
        val musicAnalysis = AudioAnalyzer.analyzeWav(music)
        val plan = V10AiMasteringEngine.buildPlan(musicAnalysis, universal, V10Mode.AI_MASTERING)
        assertFalse(plan.noTreatmentNeeded)

        val exec = V10AiMasteringEngine.executePlan(music, workDir, plan, workDir)
        assertNotNull(exec.outputFile)
        assertNotNull(exec.afterAnalysis)
        assertNotNull(exec.qcVerdict)
        assertTrue(exec.explanationLines.isNotEmpty())
    }

    private fun writePhaseInvertedOrLowTone(file: File, phaseInvert: Boolean) {
        val sr = 44100
        val frames = sr * 2
        WavCodec.StreamingWavWriter(file, sr, 2, 16).use { w ->
            val buf = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val s = 0.25 * sin(2.0 * PI * 220.0 * i / sr)
                buf[i * 2] = s
                buf[i * 2 + 1] = if (phaseInvert) -s else s
            }
            w.writeInterleaved(buf, frames)
        }
    }
}
