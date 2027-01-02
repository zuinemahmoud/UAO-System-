package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioCleaner
import com.example.core.models.CleanParams
import com.example.core.models.SyntheticSignalType
import com.example.core.runtime.DspPerformanceProfile
import com.example.core.runtime.DynamicHardwareProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.runtime.RamTier
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * LOT 8 — Verification suite for adaptive performance profiles (FAST / BALANCED / QUALITY / CUSTOM),
 * memory-bounded block DSP invariance, Galaxy A05s 4 GB RAM sizing, and stale TEMP cleanup.
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot8PerformanceStabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun dspPerformanceProfiles_boundChunkSizeAndWorkersByDeviceRamAndPressure() {
        val hw2Gb = HardwareAdaptationEngine.profileForSimulatedRam(totalRamMb = 2048L, availableRamMb = 768L)
        val hwA05s = HardwareAdaptationEngine.profileForSimulatedRam(totalRamMb = 4096L, availableRamMb = 1500L)
        val hw8Gb = HardwareAdaptationEngine.profileForSimulatedRam(totalRamMb = 8192L, availableRamMb = 4096L)
        val hwLowPressure = DynamicHardwareProfile(
            totalRamMb = 4096L,
            availableRamMb = 420L,
            cpuCores = 6,
            primaryAbi = "arm64-v8a",
            ramTier = RamTier.TIER_4GB,
            recommendedMode = PerformanceMode.BALANCED_4GB,
            maxModelSizeBytes = 2048L * 1024L * 1024L,
            maxConcurrentThreads = 4,
            allowGpuOffload = true,
            lowMemory = true
        )

        // FAST: strict 512 frames and 1 worker on all tiers
        assertEquals(512, HardwareAdaptationEngine.resolveChunkFrames(hw8Gb, PerformanceMode.AUTO, DspPerformanceProfile.FAST))
        assertEquals(1, HardwareAdaptationEngine.resolveEffectiveConfig(hw8Gb, PerformanceMode.AUTO, DspPerformanceProfile.FAST).parallelWorkers)

        // BALANCED: 512 on 2 GB, 1024 on Galaxy A05s (4 GB), 2048 on 8 GB
        assertEquals(512, HardwareAdaptationEngine.resolveChunkFrames(hw2Gb, PerformanceMode.AUTO, DspPerformanceProfile.BALANCED))
        assertEquals(1024, HardwareAdaptationEngine.resolveChunkFrames(hwA05s, PerformanceMode.AUTO, DspPerformanceProfile.BALANCED))
        assertEquals(2048, HardwareAdaptationEngine.resolveChunkFrames(hw8Gb, PerformanceMode.AUTO, DspPerformanceProfile.BALANCED))

        // QUALITY: capped at 2048 on 2 GB or under lowMemory pressure, 4096 on healthy 4 GB / 8 GB
        assertEquals(2048, HardwareAdaptationEngine.resolveChunkFrames(hw2Gb, PerformanceMode.AUTO, DspPerformanceProfile.QUALITY))
        assertEquals(2048, HardwareAdaptationEngine.resolveChunkFrames(hwLowPressure, PerformanceMode.AUTO, DspPerformanceProfile.QUALITY))
        assertEquals(4096, HardwareAdaptationEngine.resolveChunkFrames(hwA05s, PerformanceMode.AUTO, DspPerformanceProfile.QUALITY))

        // CUSTOM: respects manual chunk frames clamped [256, 4096] and capped at 2048 under lowMemory pressure
        assertEquals(256, HardwareAdaptationEngine.resolveChunkFrames(hwA05s, PerformanceMode.AUTO, DspPerformanceProfile.CUSTOM, manualChunkFrames = 64))
        assertEquals(4096, HardwareAdaptationEngine.resolveChunkFrames(hwA05s, PerformanceMode.AUTO, DspPerformanceProfile.CUSTOM, manualChunkFrames = 8192))
        assertEquals(2048, HardwareAdaptationEngine.resolveChunkFrames(hwLowPressure, PerformanceMode.AUTO, DspPerformanceProfile.CUSTOM, manualChunkFrames = 4096))
    }

    @Test
    fun storageManager_purgeStaleTempFiles_preservesFreshTempMusicAndOutput() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val isolatedRoot = tempFolder.newFolder("uao_lot8_storage")
        val storage = UaoStorageManager(context, isolatedRoot)
        storage.clearTemp()

        val now = 10_000_000L
        val staleFile = File(storage.tempDir, "stale_decode.wav").apply {
            writeBytes(ByteArray(128) { 1 })
            setLastModified(now - 60L * 60L * 1000L) // 1 hour old
        }
        val freshFile = File(storage.tempDir, "fresh_active.wav").apply {
            writeBytes(ByteArray(64) { 2 })
            setLastModified(now - 60L * 1000L) // 1 min old
        }
        val userMusic = File(storage.musicDir, "lot8_keep_original.wav").apply {
            writeBytes(ByteArray(32) { 3 })
            setLastModified(now - 120L * 60L * 1000L)
        }
        val userOutput = File(storage.outputDir, "lot8_keep_master.wav").apply {
            writeBytes(ByteArray(48) { 4 })
            setLastModified(now - 120L * 60L * 1000L)
        }

        try {
            val reclaimed = storage.purgeStaleTempFiles(maxAgeMs = 30L * 60L * 1000L, nowMs = now)
            assertEquals(128L, reclaimed)
            assertFalse("Stale temp file must be purged", staleFile.exists())
            assertTrue("Fresh temp file must remain intact", freshFile.exists())
            assertTrue("MUSIC directory must never be touched", userMusic.exists())
            assertTrue("OUTPUT directory must never be touched", userOutput.exists())

            val clearedAll = storage.clearTemp()
            assertEquals(64L, clearedAll)
            assertFalse("Fresh temp file should be deleted on clearTemp", freshFile.exists())
            assertTrue("MUSIC directory preserved after clearTemp", userMusic.exists())
            assertTrue("OUTPUT directory preserved after clearTemp", userOutput.exists())
        } finally {
            staleFile.delete()
            freshFile.delete()
            userMusic.delete()
            userOutput.delete()
        }
    }

    @Test
    fun audioCleaner_producesBitIdenticalOutputAcrossFastBalancedQualityChunkSizes() {
        val input = tempFolder.newFile("lot8_chunk_src.wav")
        WavCodec.generateSyntheticWav(
            targetFile = input,
            signalType = SyntheticSignalType.DYNAMIC_CHORD,
            sampleRate = 48000,
            durationSeconds = 2.0,
            channels = 2,
            bitsPerSample = 24
        )
        val params = CleanParams(
            removeDcOffset = true,
            highPassEnabled = true,
            highPassHz = 30f,
            deHumEnabled = true,
            deHumHz = 50,
            deClipEnabled = false,
            clickRepairEnabled = false,
            noiseGateEnabled = false,
            trimEdges = false,
            spectralProminenceEnabled = false
        )
        val hashes = listOf(512, 1024, 4096).map { chunk ->
            val out = tempFolder.newFile("lot8_clean_${chunk}.wav")
            AudioCleaner.cleanWavWithOptions(
                inputWav = input,
                outputWav = out,
                params = params,
                chunkFrames = chunk
            )
            PathSecurity.sha256(out)
        }
        assertEquals("FAST (512) vs BALANCED A05s (1024) must match bit-for-bit", hashes[0], hashes[1])
        assertEquals("BALANCED A05s (1024) vs QUALITY (4096) must match bit-for-bit", hashes[1], hashes[2])
    }

    @Test
    fun lot8Strings_existInEnFrAndAr() {
        val required = listOf(
            "perf_profile_heading",
            "perf_profile_fast",
            "perf_profile_balanced",
            "perf_profile_quality",
            "perf_profile_custom"
        )
        val dirs = listOf("values", "values-fr", "values-ar")
        for (dir in dirs) {
            val file = listOf(
                File("app/src/main/res/$dir/strings.xml"),
                File("src/main/res/$dir/strings.xml")
            ).first { it.exists() }
            val text = file.readText()
            for (key in required) {
                assertTrue("Missing key $key in $dir/strings.xml", text.contains("name=\"$key\""))
            }
        }
    }
}
