package com.example

import android.content.ComponentName
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.PowerManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.example.core.ai.ModelCatalog
import com.example.core.ai.ModelCategory
import com.example.core.ai.ModelInstallState
import com.example.core.ai.ModelOrchestrator
import com.example.core.ai.RamCompatibility
import com.example.core.audio.FlacEncoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.autopilot.AudioToolRegistry
import com.example.core.autopilot.AutomationLevel
import com.example.core.autopilot.AutopilotGoal
import com.example.core.autopilot.AutopilotOrchestrator
import com.example.core.autopilot.AutopilotPreferences
import com.example.core.autopilot.AutopilotWorker
import com.example.core.autopilot.DeviceThermalMonitor
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioConverter
import com.example.core.dsp.StemSeparatorEngine
import com.example.core.dsp.StemType
import com.example.core.live.UaoSystemCaptureService
import com.example.core.models.AudioTrackItem
import com.example.core.models.EngineAvailability
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.ExportQualityLevel
import com.example.core.models.MetadataDraft
import com.example.core.models.ModuleType
import com.example.core.playback.UaoPlaybackService
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.AudioTrackEntity
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * End-to-end verification of all embedded non-LLM capabilities:
 * 1. Offline bundled Basic Pitch TFLite asset extraction & strict LLM exclusion.
 * 2. Pure-Kotlin FLAC, pure-Java Jump3r MP3, and pure-Java Concentus OggOpus encoders + probes + Opus decode.
 * 3. On-device 4-stem STFT HPSS separator (Vocals / Drums / Bass / Other).
 * 4. WorkManager AutopilotWorker + DeviceThermalMonitor status mapping.
 * 5. Foreground service declarations in AndroidManifest (Playback + System LIVE + DataSync) and 25 modules invariant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoEmbeddedCapabilitiesTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private lateinit var tempFiles: MutableList<File>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        tempFiles = mutableListOf()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { if (it.exists()) it.delete() }
        storage.clearTemp()
    }

    private fun writeStereoTestWav(
        name: String,
        sampleRate: Int = 44100,
        bitsPerSample: Int = 24,
        seconds: Double = 1.2
    ): File {
        val file = storage.createUniqueMusicFile(name)
        tempFiles.add(file)
        val totalFrames = (sampleRate * seconds).toLong()
        val buf = DoubleArray(1024 * 2)
        WavCodec.StreamingWavWriter(
            targetFile = file,
            sampleRate = sampleRate,
            channels = 2,
            bitsPerSample = bitsPerSample,
            dither = false,
            infoMetadata = MetadataDraft(title = "Test Tone", artist = "MFTH Studio")
        ).use { writer ->
            var off = 0L
            while (off < totalFrames) {
                val take = minOf(1024L, totalFrames - off).toInt()
                for (f in 0 until take) {
                    val t = (off + f).toDouble() / sampleRate.toDouble()
                    val bass = 0.25 * sin(2.0 * PI * 80.0 * t)
                    val vocalCenter = 0.22 * sin(2.0 * PI * 880.0 * t)
                    val sideAccomp = 0.14 * sin(2.0 * PI * 2200.0 * t)
                    buf[f * 2] = (bass + vocalCenter + sideAccomp).coerceIn(-0.95, 0.95)
                    buf[f * 2 + 1] = (bass + vocalCenter - sideAccomp).coerceIn(-0.95, 0.95)
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
        return file
    }

    private fun verifyWithFfmpegIfPresent(audioFile: File) {
        val ffmpeg = File("/usr/bin/ffmpeg")
        if (!ffmpeg.exists() || !ffmpeg.canExecute()) return
        val proc = ProcessBuilder(
            ffmpeg.absolutePath,
            "-v", "error",
            "-i", audioFile.absolutePath,
            "-f", "null",
            "-"
        ).redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        assertEquals("ffmpeg decode check failed for ${audioFile.name}: $output", 0, code)
        assertTrue("ffmpeg reported errors for ${audioFile.name}: $output", output.isBlank())
    }

    @Test
    fun `offline basic pitch asset installs with exact sha256 and llms remain excluded`() {
        val modelsDir = File(context.filesDir, "test_models_${System.nanoTime()}")
        modelsDir.mkdirs()
        try {
            val installed = ModelOrchestrator.ensureBundledAssetsInstalled(context, modelsDir, storage.tempDir)
            assertTrue("Expected basic_pitch_litert to install offline", installed.contains("basic_pitch_litert"))

            val modelFile = File(modelsDir, ModelCatalog.BASIC_PITCH_FILE)
            assertTrue(modelFile.exists())
            assertTrue(modelFile.length() > 500_000L)
            assertEquals(ModelCatalog.BASIC_PITCH_SHA256, PathSecurity.sha256(modelFile))
            assertEquals(ModelInstallState.INSTALLED, ModelOrchestrator.getState("basic_pitch_litert").state)

            // Verify LLMs remain strictly excluded / deferred per user directive ("à part les LLM")
            assertTrue(ModelCatalog.selectableEntries.none { it.category == ModelCategory.LLM })
            assertTrue(
                ModelCatalog.entries
                    .filter { it.category == ModelCategory.LLM }
                    .all { !it.selectable && it.compatibility == RamCompatibility.DEFERRED }
            )
            val toolIds = AudioToolRegistry.allTools(EngineAvailability()).associateBy { it.id }
            assertFalse(toolIds.getValue("runtime_litert_lm").available)
        } finally {
            modelsDir.deleteRecursively()
        }
    }

    @Test
    fun `embedded flac encoder produces valid 16bit and 24bit flac containers`() {
        val src24 = writeStereoTestWav("flac_src_24.wav", sampleRate = 48000, bitsPerSample = 24, seconds = 0.8)
        val out24 = storage.createUniqueOutputFile("flac_out_24.flac")
        tempFiles.add(out24)

        FlacEncoder.encodeWavToFlac(src24, out24, MetadataDraft(title = "Studio 24", artist = "UAO"))
        assertTrue(out24.exists() && out24.length() > 128L)
        val magic = out24.inputStream().use { ByteArray(4).apply { it.read(this) } }
        assertEquals("fLaC", String(magic, Charsets.US_ASCII))

        val probed24 = MediaDecoder.probe(out24)
        assertEquals("FLAC", probed24.format)
        assertEquals(48000, probed24.sampleRate)
        assertEquals(24, probed24.bitDepth)
        assertEquals(2, probed24.channels)
        assertTrue(probed24.durationMs in 700L..900L)
        verifyWithFfmpegIfPresent(out24)

        val src16 = writeStereoTestWav("flac_src_16.wav", sampleRate = 44100, bitsPerSample = 16, seconds = 0.6)
        val out16 = storage.createUniqueOutputFile("flac_out_16.flac")
        tempFiles.add(out16)
        FlacEncoder.encodeWavToFlac(src16, out16)
        val probed16 = MediaDecoder.probe(out16)
        assertEquals(16, probed16.bitDepth)
        assertEquals(44100, probed16.sampleRate)
        verifyWithFfmpegIfPresent(out16)

        // Verify pure-Kotlin FlacDecoder preserves 24-bit precision losslessly
        val dec24Wav = storage.createTempFile("flac_dec_24", ".wav")
        tempFiles.add(dec24Wav)
        val flacQa = AudioQualityVerifier.verifyExportPostDecode(
            sourceFile = src24,
            sourceSha256Before = PathSecurity.sha256(src24),
            outputFile = out24,
            tempDecodeWav = dec24Wav
        )
        assertTrue("FLAC post-decode QA failed: ${flacQa.errors}", flacQa.passed)
        assertEquals(24, WavCodec.readHeader(dec24Wav).bitsPerSample)
        assertEquals(0L, flacQa.clippingSamples)
    }

    @Test
    fun `embedded jump3r mp3 encoder produces valid playable mp3 frames`() {
        val src = writeStereoTestWav("mp3_src.wav", sampleRate = 44100, bitsPerSample = 24, seconds = 1.0)
        val outMp3 = storage.createUniqueOutputFile("mp3_out.mp3")
        tempFiles.add(outMp3)

        val summary = AudioConverter.convertWav(
            inputWav = src,
            outputFile = outMp3,
            tempWavForAac = null,
            params = ExportParams(
                format = ExportFormat.MP3,
                qualityLevel = ExportQualityLevel.VERY_HIGH,
                preserveSourceSampleRate = true,
                channels = 2,
                bitrateKbps = 256
            )
        )
        assertTrue(outMp3.exists() && outMp3.length() > 4000L)
        assertTrue(summary.contains("Verified", ignoreCase = true))
        val head = outMp3.inputStream().use { ByteArray(3).apply { it.read(this) } }
        assertTrue(
            "Expected ID3 header or MPEG sync frame",
            String(head, Charsets.US_ASCII) == "ID3" ||
                ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0)
        )
        verifyWithFfmpegIfPresent(outMp3)
    }

    @Test
    fun `embedded concentus oggopus encoder supports 44k src roundtrip decode and qa verification`() {
        val src44 = writeStereoTestWav("opus_src_44.wav", sampleRate = 44100, bitsPerSample = 24, seconds = 1.0)
        val shaBefore = PathSecurity.sha256(src44)
        val outOpus = storage.createUniqueOutputFile("opus_out_44.opus")
        tempFiles.add(outOpus)

        OggOpusEncoder.encodeWavToOggOpus(
            wavFile = src44,
            targetOpus = outOpus,
            bitrateKbps = 160,
            metadata = MetadataDraft(title = "Opus Check", artist = "UAO")
        )
        assertTrue(outOpus.exists() && outOpus.length() > 1000L)
        val probe = OggOpusEncoder.probeOggOpus(outOpus)
        assertNotNull(probe)
        assertEquals("OPUS", probe!!.format)
        assertEquals(48000, probe.sampleRate)
        assertEquals(2, probe.channels)
        assertTrue("Expected ~1000ms duration, got ${probe.durationMs}", probe.durationMs in 850L..1150L)

        val decodedWav = storage.createTempFile("opus_roundtrip", ".wav")
        tempFiles.add(decodedWav)
        val qa = AudioQualityVerifier.verifyExportPostDecode(src44, shaBefore, outOpus, decodedWav)
        assertTrue("Post-decode QA failed: ${qa.errors}", qa.passed)
        assertTrue(qa.sourceIntegrityOk)
        assertTrue("Decoded Opus energy too low: ${qa.rmsDbfs}", qa.rmsDbfs > -40.0)
        verifyWithFfmpegIfPresent(outOpus)
    }

    @Test
    fun `on device 4-stem separator writes four valid stems without modifying source`() {
        val src = writeStereoTestWav("stem_mix.wav", sampleRate = 44100, bitsPerSample = 24, seconds = 1.2)
        val shaBefore = PathSecurity.sha256(src)
        val stemDir = File(storage.outputDir, "test_stems_${System.nanoTime()}").apply { mkdirs() }
        try {
            val res = StemSeparatorEngine.separate4Stems(
                inputWav = src,
                outputDir = stemDir,
                baseName = "stem_mix"
            )
            assertTrue(res.sourceIntegrityOk)
            assertEquals(shaBefore, res.sourceSha256Before)
            assertEquals(4, res.stems.size)
            assertEquals(
                setOf(StemType.VOCALS, StemType.DRUMS, StemType.BASS, StemType.OTHER),
                res.stems.map { it.stem }.toSet()
            )
            val srcFrames = WavCodec.readHeader(src).totalFrames
            for (item in res.stems) {
                assertTrue("Stem ${item.stem.id} missing", item.file.exists() && item.file.length() > 1000L)
                val stemHeader = WavCodec.readHeader(item.file)
                assertEquals(44100, stemHeader.sampleRate)
                assertEquals(2, stemHeader.channels)
                assertTrue(
                    "Frame count mismatch on ${item.stem.id}: ${stemHeader.totalFrames} vs $srcFrames",
                    abs(stemHeader.totalFrames - srcFrames) <= 1024L
                )
            }
            val vocalsItem = res.stems.first { it.stem == StemType.VOCALS }
            val bassItem = res.stems.first { it.stem == StemType.BASS }
            val otherItem = res.stems.first { it.stem == StemType.OTHER }
            assertTrue("Expected non-silent vocals stem", vocalsItem.rmsDbfs > -55.0)
            assertTrue("Expected non-silent bass stem", bassItem.rmsDbfs > -55.0)
            assertTrue("Expected non-silent other stem", otherItem.rmsDbfs > -55.0)
        } finally {
            stemDir.deleteRecursively()
        }
    }

    @Test
    fun `autopilot orchestrator exports flac and opus cleanly end to end`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = UaoRepository(db, storage)
            val wav = writeStereoTestWav("ap_opus_src.wav", sampleRate = 44100, bitsPerSample = 24, seconds = 1.0)
            val analysis = AudioAnalyzer.analyzeWav(wav)
            val item = AudioTrackItem(
                id = 101L,
                displayName = wav.name,
                filePath = wav.absolutePath,
                format = "WAV",
                codec = "PCM 24-bit",
                sampleRate = 44100,
                bitDepth = 24,
                channels = 2,
                durationMs = 1000L,
                sizeBytes = wav.length(),
                sha256 = PathSecurity.sha256(wav),
                lastLufs = analysis.lufsIntegrated,
                lastTruePeakDb = analysis.truePeakDbtp
            )

            val opusOut = AutopilotOrchestrator.runTrackAutopilot(
                repository = repo,
                track = item,
                prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.PODCAST_VOICE,
                    targetExportFormat = ExportFormat.OPUS,
                    targetExportQuality = ExportQualityLevel.HIGH,
                    includeFingerprint = false
                ),
                allTracks = listOf(item),
                availability = EngineAvailability(),
                lowRamMode = true
            )
            assertTrue(
                "Unexpected Opus DIN status: ${opusOut.din.finalStatus}",
                opusOut.din.finalStatus == "COMPLETED" || opusOut.din.finalStatus == "COMPLETED_NO_OP"
            )
            assertTrue(opusOut.exportFiles.jsonFile.exists())
            assertTrue(opusOut.exportFiles.summaryTextFile.exists())

            val flacOut = AutopilotOrchestrator.runTrackAutopilot(
                repository = repo,
                track = item,
                prefs = AutopilotPreferences(
                    level = AutomationLevel.AUTO_INTELLIGENT,
                    goal = AutopilotGoal.STREAMING_RELEASE,
                    targetExportFormat = ExportFormat.FLAC,
                    targetExportQuality = ExportQualityLevel.VERY_HIGH,
                    includeFingerprint = false
                ),
                allTracks = listOf(item),
                availability = EngineAvailability(),
                lowRamMode = true
            )
            assertTrue(
                "Unexpected FLAC DIN status: ${flacOut.din.finalStatus}",
                flacOut.din.finalStatus == "COMPLETED" || flacOut.din.finalStatus == "COMPLETED_NO_OP"
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `workmanager autopilot worker completes using persisted room database`() = runBlocking {
        // Seed the singleton database used by AutopilotWorker
        val db = UaoDatabase.getInstance(context)
        val wav = writeStereoTestWav("worker_src.wav", sampleRate = 44100, bitsPerSample = 24, seconds = 1.0)
        val analysis = AudioAnalyzer.analyzeWav(wav)
        val sha = PathSecurity.sha256(wav)
        val insertedId = db.audioTrackDao().insert(
            AudioTrackEntity(
                displayName = wav.name,
                filePath = wav.absolutePath,
                sourceUri = "",
                format = "WAV",
                codec = "PCM 24-bit",
                sampleRate = 44100,
                bitDepth = 24,
                channels = 2,
                durationMs = 1000L,
                sizeBytes = wav.length(),
                sha256 = sha,
                folderCategory = "MUSIC",
                isProcessed = false,
                parentTrackId = null,
                importedAt = System.currentTimeMillis(),
                lastLufs = analysis.lufsIntegrated,
                lastTruePeakDb = analysis.truePeakDbtp,
                lastClippingCount = analysis.clippingSamples
            )
        )

        val worker = TestListenableWorkerBuilder<AutopilotWorker>(context)
            .setInputData(
                workDataOf(
                    AutopilotWorker.KEY_TRACK_ID to insertedId,
                    AutopilotWorker.KEY_GOAL_ID to AutopilotGoal.STREAMING_RELEASE.id,
                    AutopilotWorker.KEY_LEVEL_NAME to AutomationLevel.AUTO_INTELLIGENT.name,
                    AutopilotWorker.KEY_EXPORT_FORMAT to ExportFormat.FLAC.name,
                    AutopilotWorker.KEY_EXPORT_QUALITY to ExportQualityLevel.HIGH.name,
                    AutopilotWorker.KEY_FINGERPRINT to false,
                    AutopilotWorker.KEY_WATERMARK to false
                )
            )
            .build()

        val result = worker.doWork()
        assertTrue("Expected Worker Result.success, got $result", result is ListenableWorker.Result.Success)
        val success = result as ListenableWorker.Result.Success
        val dinId = success.outputData.getString(AutopilotWorker.KEY_DIN_ID).orEmpty()
        val finalStatus = success.outputData.getString(AutopilotWorker.KEY_FINAL_STATUS).orEmpty()
        val jsonPath = success.outputData.getString(AutopilotWorker.KEY_JSON_PATH).orEmpty()
        assertTrue("Unexpected dinId=$dinId", dinId.startsWith("din_"))
        assertTrue("Unexpected worker finalStatus=$finalStatus", finalStatus == "COMPLETED" || finalStatus == "COMPLETED_NO_OP")
        assertTrue(File(jsonPath).exists())
    }

    @Test
    fun `thermal monitor tool registry manifest services and 25 modules invariant hold`() {
        assertEquals(25, ModuleType.entries.size)

        val nominal = DeviceThermalMonitor.mapStatus(PowerManager.THERMAL_STATUS_NONE)
        assertFalse(nominal.shouldThrottle)
        assertFalse(nominal.coolDownRecommended)

        val moderate = DeviceThermalMonitor.mapStatus(PowerManager.THERMAL_STATUS_MODERATE)
        assertTrue(moderate.shouldThrottle)
        assertFalse(moderate.coolDownRecommended)

        val severe = DeviceThermalMonitor.mapStatus(PowerManager.THERMAL_STATUS_SEVERE)
        assertTrue(severe.shouldThrottle)
        assertTrue(severe.coolDownRecommended)

        val tools = AudioToolRegistry.allTools(EngineAvailability()).associateBy { it.id }
        assertTrue(tools.getValue("codec_flac_optional").available)
        assertTrue(tools.getValue("codec_mp3_optional").available)
        assertTrue(tools.getValue("codec_ogg_opus_optional").available)
        assertTrue(tools.getValue("uao_stem_separator_4").available)
        assertFalse(tools.getValue("runtime_litert_lm").available)

        val pm = context.packageManager
        val playbackInfo = pm.getServiceInfo(ComponentName(context, UaoPlaybackService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, playbackInfo.foregroundServiceType)

        val captureInfo = pm.getServiceInfo(ComponentName(context, UaoSystemCaptureService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, captureInfo.foregroundServiceType)
    }
}
