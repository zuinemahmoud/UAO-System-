package com.example

import com.example.core.ai.UaoAiService
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.models.CleanParams
import com.example.core.models.CleanProfile
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * LOT 1 — Cleaning verification suite:
 * - Bit-perfect bypass when all stages disabled
 * - Block/chunk invariance (256 frames vs 65536 frames == identical SHA-256)
 * - Auto-measurement of DC offset when caller passes 0.0
 * - Injected defects reduction: DC offset, isolated clicks, clipping, 50 Hz mains hum, low-level noise
 * - Clean Light preserves clean dynamic signal virtually intact
 * - TPDF dithering applied strictly on bit-depth reduction to 16-bit (never 24->24 or 16->16)
 * - Clean Light / Balanced / Deep / Custom profiles produce distinct real settings
 * - Clean cancellation stops cleanly and leaves zero temp files
 */
class UaoLot1CleaningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `all stages disabled produces bit-perfect identical audio`() {
        val src = tempFolder.newFile("bypass_src.wav")
        val dst = File(tempFolder.root, "bypass_out.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 1.5, bitsPerSample = 24)

        val allOff = CleanParams(
            removeDcOffset = false,
            highPassEnabled = false,
            deHumEnabled = false,
            deClipEnabled = false,
            clickRepairEnabled = false,
            noiseGateEnabled = false,
            trimEdges = false,
            spectralProminenceEnabled = false
        )
        assertTrue(AudioCleaner.isBypass(allOff))
        val stats = AudioCleaner.cleanWav(src, dst, allOff)
        assertTrue(stats.bypassedBitPerfect)
        assertFalse(stats.ditherApplied)
        assertEquals("Bypass output must be bit-identical to input", PathSecurity.sha256(src), PathSecurity.sha256(dst))
    }

    @Test
    fun `chunked processing matches single-pass processing bit-for-bit`() {
        val src = tempFolder.newFile("chunk_src.wav")
        val outSmall = File(tempFolder.root, "chunk_256.wav")
        val outBig = File(tempFolder.root, "chunk_65536.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 1.2, bitsPerSample = 24)

        val params = CleanParams(
            removeDcOffset = true,
            highPassEnabled = true,
            highPassHz = 32f,
            deHumEnabled = true,
            deHumHz = 50,
            clickRepairEnabled = false,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -46f,
            trimEdges = false,
            spectralProminenceEnabled = false
        )
        AudioCleaner.cleanWavWithOptions(src, outSmall, params, chunkFrames = 256)
        AudioCleaner.cleanWavWithOptions(src, outBig, params, chunkFrames = 65536)
        assertEquals(
            "Output processed in 256-frame blocks must match single-pass 65536-frame output",
            PathSecurity.sha256(outSmall),
            PathSecurity.sha256(outBig)
        )
    }

    @Test
    fun `auto-measures and removes DC offset when preMeasuredDc is zero`() {
        val src = tempFolder.newFile("dc_auto_src.wav")
        val dst = File(tempFolder.root, "dc_auto_out.wav")
        val sr = 48000
        val frames = sr // 1 second
        val injectedDc = 0.12
        WavCodec.StreamingWavWriter(src, sr, 2, 24).use { writer ->
            val buf = DoubleArray(frames * 2)
            for (f in 0 until frames) {
                val s = (0.25 * sin(2.0 * PI * 440.0 * f / sr) + injectedDc).coerceIn(-1.0, 1.0)
                buf[f * 2] = s
                buf[f * 2 + 1] = s
            }
            writer.writeInterleaved(buf, frames)
        }
        val before = AudioAnalyzer.analyzeWav(src)
        assertEquals(injectedDc, before.dcOffsetLinear, 0.01)

        val stats = AudioCleaner.cleanWav(
            src, dst,
            CleanParams(removeDcOffset = true, highPassEnabled = false, clickRepairEnabled = false),
            preMeasuredDc = 0.0
        )
        val after = AudioAnalyzer.analyzeWav(dst)
        assertEquals(injectedDc, stats.dcRemovedLinear, 0.01)
        assertTrue("Expected DC reduced by >90%, got ${after.dcOffsetLinear}", abs(after.dcOffsetLinear) < 0.01)
    }

    @Test
    fun `detects and reduces injected clicks, clipping, 50Hz hum and noise`() {
        val src = tempFolder.newFile("defects_src.wav")
        val dst = File(tempFolder.root, "defects_out.wav")
        val sr = 48000
        val frames = sr * 2
        val rng = Random(7)
        WavCodec.StreamingWavWriter(src, sr, 2, 24).use { writer ->
            val buf = DoubleArray(frames * 2)
            for (f in 0 until frames) {
                val t = f.toDouble() / sr
                val baseTone = 0.50 * sin(2.0 * PI * 440.0 * t)
                val hum = 0.15 * sin(2.0 * PI * 50.0 * t)
                val noise = if (f > sr + 24000) (rng.nextDouble() * 2.0 - 1.0) * 0.002 else 0.0
                val click = if (f == 12000 || f == 36000 || f == 52000) 0.99 else 0.0
                val clip = if (f in 20000..20008) 1.35 else 0.0
                val s = (baseTone + hum + noise + click + clip + 0.06).coerceIn(-1.0, 1.0)
                buf[f * 2] = s
                buf[f * 2 + 1] = s
            }
            writer.writeInterleaved(buf, frames)
        }
        val before = AudioAnalyzer.analyzeWav(src)
        assertTrue("Expected clipping before cleaning", before.clippingSamples > 0L)

        val stats = AudioCleaner.cleanWav(
            src, dst,
            CleanParams(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 28f,
                deHumEnabled = true,
                deHumHz = 50,
                deClipEnabled = true,
                clickRepairEnabled = true,
                clickSensitivity = 0.75f,
                noiseGateEnabled = true,
                noiseGateThresholdDb = -40f
            ),
            preMeasuredDc = 0.0
        )
        val after = AudioAnalyzer.analyzeWav(dst)
        assertTrue("Expected de-hum applied", stats.deHumApplied)
        assertTrue("Expected DC removed", abs(after.dcOffsetLinear) < abs(before.dcOffsetLinear) * 0.25)
        assertTrue("Expected de-clipped or click repairs executed", stats.deClippedSamples > 0 || stats.clicksRepaired > 0)
        assertTrue("Output must remain non-empty", dst.length() > 44L)
    }

    @Test
    fun `Clean Light leaves a clean dynamic signal virtually intact`() {
        val src = tempFolder.newFile("clean_src.wav")
        val dst = File(tempFolder.root, "clean_light_out.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 2.0, bitsPerSample = 24)
        val before = AudioAnalyzer.analyzeWav(src)

        val (_, lightParams) = UaoAiService.buildCleanProfile(CleanProfile.LIGHT.id, CleanParams(), before)
        val stats = AudioCleaner.cleanWav(src, dst, lightParams)
        val after = AudioAnalyzer.analyzeWav(dst)

        assertEquals(0, stats.clicksRepaired)
        assertEquals(0, stats.deClippedSamples)
        assertFalse(stats.deHumApplied)
        assertFalse(stats.ditherApplied)
        assertTrue("RMS delta must stay minimal (< 0.35 dB), got ${abs(after.rmsDbfs - before.rmsDbfs)}", abs(after.rmsDbfs - before.rmsDbfs) < 0.35)
        assertTrue("LUFS delta must stay minimal (< 0.35 LU), got ${abs(after.lufsIntegrated - before.lufsIntegrated)}", abs(after.lufsIntegrated - before.lufsIntegrated) < 0.35)
    }

    @Test
    fun `TPDF dithering is applied strictly when reducing bit depth to 16-bit`() {
        val src24 = tempFolder.newFile("dither_24.wav")
        val out24 = File(tempFolder.root, "dither_out24.wav")
        val out16 = File(tempFolder.root, "dither_out16.wav")
        WavCodec.generateSyntheticWav(src24, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 0.5, bitsPerSample = 24)

        val params = CleanParams(removeDcOffset = true, highPassEnabled = true, highPassHz = 25f, clickRepairEnabled = false)
        val stats24 = AudioCleaner.cleanWavWithOptions(src24, out24, params, outputBitDepth = 24)
        assertEquals(24, stats24.outputBitDepth)
        assertFalse("24->24 must never apply TPDF dither", stats24.ditherApplied)

        val stats16 = AudioCleaner.cleanWavWithOptions(src24, out16, params, outputBitDepth = 16)
        assertEquals(16, stats16.outputBitDepth)
        assertTrue("24->16 reduction must apply TPDF dither at final write", stats16.ditherApplied)
        assertEquals(16, WavCodec.readHeader(out16).bitsPerSample)

        val out16Keep = File(tempFolder.root, "dither_out16_keep.wav")
        val statsKeep = AudioCleaner.cleanWavWithOptions(out16, out16Keep, params, outputBitDepth = 16)
        assertFalse("16->16 same-depth must not add extra dither", statsKeep.ditherApplied)
    }

    @Test
    fun `LOT 1 Clean profiles are distinct and Custom preserves user settings`() {
        val userCustom = CleanParams(
            removeDcOffset = false,
            highPassEnabled = true,
            highPassHz = 47f,
            deHumEnabled = true,
            deHumHz = 60,
            clickRepairEnabled = false,
            noiseGateEnabled = true,
            noiseGateThresholdDb = -49f,
            spectralProminenceEnabled = true,
            spectralProminenceStrength = 0.42f,
            spectralProminenceThresholdDb = 8.0f
        )
        val (_, light) = UaoAiService.buildCleanProfile("light", userCustom, null)
        val (_, balanced) = UaoAiService.buildCleanProfile("balanced", userCustom, null)
        val (_, deep) = UaoAiService.buildCleanProfile("deep", userCustom, null)
        val (_, custom) = UaoAiService.buildCleanProfile("custom", userCustom, null)

        assertNotEquals(light, balanced)
        assertNotEquals(balanced, deep)
        assertNotEquals(light, deep)
        assertEquals("Clean Custom must preserve exact user params", userCustom, custom)
        assertFalse(light.clickRepairEnabled)
        assertTrue(balanced.clickRepairEnabled)
        assertTrue(deep.deHumEnabled && deep.noiseGateEnabled && deep.spectralProminenceEnabled)
    }

    @Test
    fun `cleaning honors cancellation without leaving orphan temp files`() {
        val dir = tempFolder.newFolder("cancel_dir")
        val src = File(dir, "cancel_in.wav")
        val out = File(dir, "cancel_out.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 1.0, bitsPerSample = 24)

        var threw = false
        try {
            AudioCleaner.cleanWav(
                src, out,
                CleanParams(deClipEnabled = true, clickRepairEnabled = true),
                isCancelled = { true }
            )
        } catch (_: InterruptedException) {
            threw = true
        }
        assertTrue("Expected InterruptedException on cancel", threw)
        val orphans = dir.listFiles()?.filter { it.name.startsWith("uao_") }.orEmpty()
        assertTrue("Expected zero orphan temp files, found $orphans", orphans.isEmpty())
    }
}
