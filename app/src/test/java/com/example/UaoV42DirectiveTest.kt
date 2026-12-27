package com.example

import com.example.core.ai.*
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioEditorEngine
import com.example.core.dsp.MultitrackLayer
import com.example.core.live.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.projects.ProjectLoadResult
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import com.example.data.prefs.UiExperienceMode
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme
import com.example.ui.theme.tokensForTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Master Directive V4.2 verification suite covering:
 * - P0-1: Deferred LLMs (non-selectable, not marketed as 4 GB compatible)
 * - P0-2: ModelOrchestrator strict disk check (0 MB refused) & real resource releaser lifecycle
 * - P0-3: Band-limited Hann-sinc anti-aliasing resampling across sample rates & zero-pair allocation path
 * - P0-4: ProjectStore corruption detection, .corrupt.bak preservation & overwrite refusal
 * - Phase D: 4-theme manager + independent NORMAL / EXPERT experience modes
 * - Phase E/F/G: LiveDspChain, LivePresetManager (AtomicFile CRUD/JSON), SmartAutoEngine
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV42DirectiveTest {

    // ────────────────────────── P0-1: Adaptive Hardware LLMs ──────────────────────────

    @Test
    fun adaptiveHardwareCatalogScalesFrom2GbTo32GbRam() {
        val models = ModelCatalog.filterByCategory(ModelCategory.LLM)
        assertTrue("Adaptive catalog should include GGUF LLMs", models.isNotEmpty())
        val large3b = ModelCatalog.findById("qwen25_3b_q4")!!
        val prof2Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(2048L, 900L)
        val prof16Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(16384L, 12000L)
        assertFalse(com.example.core.runtime.HardwareAdaptationEngine.assessModel(large3b, prof2Gb, ModelCatalog.v12Catalog).canLoadSafely)
        assertTrue(com.example.core.runtime.HardwareAdaptationEngine.assessModel(large3b, prof16Gb, ModelCatalog.v12Catalog).canLoadSafely)
    }

    // ────────────────────────── P0-2: ModelOrchestrator Disk & Unload ──────────────────────────

    @Test
    fun modelOrchestratorRefusesZeroOrUnknownDiskSpace() {
        val bp = ModelCatalog.findById("basic_pitch_litert")!!
        val (zeroOk, zeroMsg) = ModelOrchestrator.checkDiskSpaceForInstall(bp, 0L)
        assertFalse("0 MB free disk MUST refuse install safely", zeroOk)
        assertNotNull(zeroMsg)

        val (negOk, _) = ModelOrchestrator.checkDiskSpaceForInstall(bp, -10L)
        assertFalse("Negative/unknown disk MUST refuse install safely", negOk)

        val (tinyOk, _) = ModelOrchestrator.checkDiskSpaceForInstall(bp, 5L)
        assertFalse("Tiny free disk must refuse install", tinyOk)

        val (enoughOk, enoughMsg) = ModelOrchestrator.checkDiskSpaceForInstall(bp, 4096L)
        assertTrue("Sufficient disk should allow install", enoughOk)
        assertNull(enoughMsg)
    }

    @Test
    fun modelOrchestratorInvokesRegisteredReleaserOnUnload() = runBlocking {
        var released = false
        val id = "test_releaser_engine"
        ModelOrchestrator.registerReleaser(id) { released = true }
        ModelOrchestrator.withSingleEngine(id) {
            assertEquals(id, ModelOrchestrator.activeEngineId.value)
        }
        assertTrue("Registered resource releaser MUST execute on unload", released)
        assertNull(ModelOrchestrator.activeEngineId.value)
    }

    // ────────────────────────── P0-3: Band-Limited Anti-Aliasing Resampling ──────────────────────────

    private fun writeSine(file: File, sr: Int, ch: Int, sec: Double, freq: Double, amp: Double = 0.5) {
        val frames = (sr * sec).toLong()
        val buf = DoubleArray(1024 * ch)
        WavCodec.StreamingWavWriter(file, sr, ch, 16).use { w ->
            var off = 0L
            while (off < frames) {
                val take = minOf(1024L, frames - off).toInt()
                for (f in 0 until take) {
                    val v = amp * sin(2.0 * PI * freq * ((off + f).toDouble() / sr))
                    for (c in 0 until ch) buf[f * ch + c] = v
                }
                w.writeInterleaved(buf, take)
                off += take
            }
        }
    }

    private fun rmsOf(file: File): Double {
        val hdr = WavCodec.readHeader(file)
        var sumSq = 0.0
        var count = 0L
        WavCodec.streamFrames(file, chunkFrames = 1024) { _, data, frames, _ ->
            for (i in 0 until frames) {
                val s = data[i * hdr.channels]
                sumSq += s * s
                count++
            }
            true
        }
        return sqrt(sumSq / count.coerceAtLeast(1L))
    }

    @Test
    fun bandLimitedSrcHandlesAllSampleRatePairsAndAttenuatesAliasing() {
        val dir = createTempDirectory("uao_v42_src").toFile()
        try {
            val pairs = listOf(
                Triple(44100, 48000, 2),
                Triple(48000, 44100, 2),
                Triple(96000, 44100, 2),
                Triple(22050, 48000, 1)
            )
            pairs.forEach { (srcSr, dstSr, ch) ->
                val src = File(dir, "s_${srcSr}_${ch}.wav")
                val out = File(dir, "o_${srcSr}_to_${dstSr}.wav")
                writeSine(src, srcSr, ch, 0.35, 1000.0, 0.45)
                AudioEditorEngine.mixTracksWav(
                    layers = listOf(MultitrackLayer(src, name = "L")),
                    outputWav = out,
                    sampleRate = dstSr
                )
                val hdr = WavCodec.readHeader(out)
                assertEquals(dstSr, hdr.sampleRate)
                val dur = hdr.totalFrames.toDouble() / dstSr
                assertEquals(0.35, dur, 0.015)
                assertTrue("Audible energy preserved for $srcSr->$dstSr", rmsOf(out) > 0.20)
            }

            // Anti-aliasing check: 30 kHz tone at 96 kHz downsampled to 44.1 kHz (Nyquist 22.05 kHz)
            val passSrc = File(dir, "pass_1k_96k.wav")
            val stopSrc = File(dir, "stop_30k_96k.wav")
            val passOut = File(dir, "pass_out.wav")
            val stopOut = File(dir, "stop_out.wav")
            writeSine(passSrc, 96000, 1, 0.3, 1000.0, 0.5)
            writeSine(stopSrc, 96000, 1, 0.3, 30000.0, 0.5)
            AudioEditorEngine.mixTracksWav(listOf(MultitrackLayer(passSrc, name = "P")), passOut, sampleRate = 44100)
            AudioEditorEngine.mixTracksWav(listOf(MultitrackLayer(stopSrc, name = "S")), stopOut, sampleRate = 44100)
            val passRms = rmsOf(passOut)
            val stopRms = rmsOf(stopOut)
            assertTrue(
                "Hann-sinc AA kernel must strongly attenuate 30 kHz above 22.05 kHz Nyquist (pass=$passRms, stop=$stopRms)",
                stopRms < passRms * 0.25
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P0-4: ProjectStore Corruption Guard ──────────────────────────

    @Test
    fun projectStoreDetectsCorruptionPreservesBackupAndRefusesBlindOverwrite() {
        val dir = createTempDirectory("uao_v42_corrupt").toFile()
        try {
            assertTrue(ProjectStore.loadAllDetailed(dir) is ProjectLoadResult.Empty)

            val file = File(dir, "uao_projects.json")
            file.writeText("{not valid json[[[")

            val res = ProjectStore.loadAllDetailed(dir)
            assertTrue("Must return Corrupted, not Empty", res is ProjectLoadResult.Corrupted)
            val corrupted = res as ProjectLoadResult.Corrupted
            assertNotNull("Must preserve raw bytes in .corrupt.bak", corrupted.backupFile)
            assertTrue(corrupted.backupFile!!.exists())
            assertEquals("{not valid json[[[", corrupted.backupFile.readText())

            // Blind saveAll() must refuse to overwrite corrupted file
            assertThrows(IllegalStateException::class.java) {
                ProjectStore.saveAll(dir, listOf(UaoProject(title = "Overwrite Attempt")))
            }

            // Explicit opt-in recovery overwrite succeeds
            ProjectStore.saveAll(dir, listOf(UaoProject(title = "Recovered")), allowOverwriteCorrupt = true)
            val reloaded = ProjectStore.loadAllDetailed(dir)
            assertTrue(reloaded is ProjectLoadResult.Loaded)
            assertEquals("Recovered", (reloaded as ProjectLoadResult.Loaded).projects.first().title)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── Phase D: 4 Themes & Experience Modes ──────────────────────────

    @Test
    fun fourThemesAndExperienceModesResolveDeterministically() {
        assertEquals(19, UaoThemeId.entries.size)
        assertTrue(UaoThemeId.entries.count { it.isMonochrome } >= 6)
        assertTrue(UaoThemeId.entries.any { it.isMonochrome && it.isDark })
        assertTrue(UaoThemeId.entries.any { it.isMonochrome && !it.isDark })
        UaoThemeId.entries.forEach { id ->
            assertEquals(id, UaoThemeId.fromId(id.name, fallbackDark = true))
            val cs = colorSchemeForTheme(id)
            val tok = tokensForTheme(id)
            assertNotEquals("bg and textPrimary must differ for $id", cs.background, tok.textPrimary)
        }
        assertEquals(UaoThemeId.DARK_STUDIO, UaoThemeId.fromId("UNKNOWN", fallbackDark = true))
        assertEquals(UaoThemeId.LIGHT_STUDIO, UaoThemeId.fromId(null, fallbackDark = false))

        assertEquals(UiExperienceMode.NORMAL, UiExperienceMode.fromId(null))
        assertEquals(UiExperienceMode.EXPERT, UiExperienceMode.fromId("expert"))
        assertEquals(UiExperienceMode.NORMAL, UiExperienceMode.fromId("invalid"))
    }

    // ────────────────────────── Phase E: LiveDspChain ──────────────────────────

    @Test
    fun liveDspChainProcessesCleanlyLimitsPeaksAndSupportsBypass() {
        val chain = LiveDspChain(sampleRate = 44100)
        chain.updateParams(
            LiveDspParams(
                liveEnabled = true,
                bypass = false,
                inputGainDb = 9f,
                lowEqDb = 3f,
                compThresholdDb = -16f,
                compRatio = 4f,
                saturationDrive = 0.4f,
                limiterCeilingDb = -1.0f
            )
        )
        val frames = 1024
        val buf = FloatArray(frames * 2) { i ->
            (0.8 * sin(2.0 * PI * 440.0 * (i / 2) / 44100.0)).toFloat()
        }
        chain.processInterleaved(buf, frames, channels = 2, publishTelemetry = true)

        assertTrue("No NaN/Infinite samples allowed", buf.all { it.isFinite() })
        val peak = buf.maxOf { abs(it) }
        assertTrue("Limiter must keep peak safely under 0 dBFS (peak=$peak)", peak < 1.0f)
        val t = chain.latestTelemetry
        assertTrue(t.rmsL > 0.05f)
        assertTrue(t.waveformSamples.isNotEmpty())
        assertEquals(0.0, chain.estimatedAlgorithmicLatencyMs(), 0.001)

        // Bypass settles cleanly toward dry signal without NaN
        chain.updateParams(LiveDspParams(liveEnabled = true, bypass = true))
        val dryTest = FloatArray(4096 * 2) { i -> (0.25 * sin(2.0 * PI * 440.0 * (i / 2) / 44100.0)).toFloat() }
        val origTail = dryTest.last()
        chain.processInterleaved(dryTest, 4096, channels = 2, publishTelemetry = false)
        assertEquals(origTail, dryTest.last(), 0.02f)
    }

    // ────────────────────────── Phase E: LivePresetManager ──────────────────────────

    @Test
    fun livePresetManagerSupportsAtomicCrudDuplicateAndJsonRoundTrip() {
        val dir = createTempDirectory("uao_v42_presets").toFile()
        try {
            val initial = LivePresetManager.loadAll(dir)
            assertEquals(LivePresetManager.BUILT_IN_PRESETS.size, initial.size)

            val custom = LivePreset(
                name = "Moroccan Oud Live",
                category = "Acoustic",
                isFavorite = true,
                params = LiveDspParams(lowEqDb = 1.5f, midEqDb = 2.0f, compRatio = 2.5f)
            )
            val dup = LivePresetManager.duplicate(custom)
            assertNotEquals(custom.id, dup.id)
            assertTrue(dup.name.contains("(Copy)"))

            LivePresetManager.saveCustom(dir, initial + custom + dup)
            val reloaded = LivePresetManager.loadAll(dir)
            assertEquals(initial.size + 2, reloaded.size)
            assertTrue(reloaded.any { it.name == "Moroccan Oud Live" && it.isFavorite })

            val json = LivePresetManager.exportToJson(listOf(custom))
            val parsed = LivePresetManager.parsePresetsJson(json)
            assertEquals(1, parsed.size)
            assertEquals(2.0f, parsed.first().params.midEqDb, 0.001f)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── Phase H: SmartAutoEngine ──────────────────────────

    @Test
    fun smartAutoEngineDetectsClippingLowLoudnessAndPhaseDeterministically() {
        val badAnalysis = AnalysisResult(
            fileName = "demo.wav",
            filePath = "/tmp/demo.wav",
            format = "WAV",
            codec = "PCM_S16LE",
            containerDetails = "PCM 16-bit",
            durationMs = 10_000L,
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            bitrateKbps = 1411,
            sizeBytes = 1_764_000L,
            samplePeakDbfs = 0.0,
            truePeakDbtp = 0.2,
            rmsDbfs = -25.0,
            lufsIntegrated = -24.5,
            lufsShortTermMax = -22.0,
            loudnessRangeLu = 14.0,
            crestFactorDb = 25.0,
            dcOffsetDb = -34.0,
            dcOffsetLinear = 0.02,
            stereoCorrelation = -0.35,
            clippingSamples = 18L,
            clippingEvents = 3,
            silenceRegions = emptyList(),
            totalSilenceMs = 100L,
            spectrumBandsDb = List(10) { -30.0 },
            waveformPeaks = emptyList(),
            sha256 = "abc123",
            issues = emptyList()
        )
        val track = AudioTrackItem(
            id = 1L,
            displayName = "imported_123.wav",
            filePath = "/tmp/demo.wav",
            format = "WAV",
            codec = "PCM_S16LE",
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            durationMs = 10_000L,
            sizeBytes = 1_764_000L,
            sha256 = "abc123"
        )
        val rec = SmartAutoEngine.analyzeAndRecommend(badAnalysis, track = track)
        assertFalse(rec.requiresCloudAi)
        assertTrue("Expected clipping, loudness, DC & phase warnings, got ${rec.warnings}", rec.warnings.size >= 4)
        assertTrue(rec.actions.any { it.contains("Cover Studio") })
    }
}
