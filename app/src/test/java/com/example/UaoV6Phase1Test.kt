package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.autopilot.*
import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class UaoV6Phase1Test {

    private lateinit var context: Context
    private lateinit var db: UaoDatabase
    private lateinit var storage: UaoStorageManager
    private lateinit var repository: UaoRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        repository = UaoRepository(db, storage)
    }

    @After
    fun tearDown() {
        db.close()
        storage.clearTemp()
    }

    private fun writeWav(name: String, seconds: Double = 1.0, amp: Double = 0.03): AudioTrackItem {
        val file = storage.createUniqueMusicFile(name)
        val sr = 44100
        val ch = 2
        val total = (sr * seconds).toLong()
        val buf = DoubleArray(1024 * ch)
        WavCodec.StreamingWavWriter(file, sr, ch, 24, dither = false).use { w ->
            var off = 0L
            while (off < total) {
                val take = minOf(1024L, total - off).toInt()
                for (f in 0 until take) {
                    val v = amp * sin(2.0 * PI * 440.0 * (off + f) / sr)
                    buf[f * 2] = v
                    buf[f * 2 + 1] = v
                }
                w.writeInterleaved(buf, take)
                off += take
            }
        }
        return AudioTrackItem(
            id = System.nanoTime(),
            displayName = file.name,
            filePath = file.absolutePath,
            format = "WAV",
            codec = "PCM",
            sampleRate = sr,
            bitDepth = 24,
            channels = ch,
            durationMs = (seconds * 1000).toLong(),
            sizeBytes = file.length(),
            sha256 = PathSecurity.sha256(file)
        )
    }

    @Test
    fun qaVerifier_rejectsCorruptExportAndBlankSourceShaWithoutCrash() {
        val track = writeWav("qa_src.wav")
        val src = File(track.filePath)
        val corruptFlac = storage.createTempFile("corrupt_out", "flac")
        corruptFlac.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val tmpDecode = storage.createTempFile("tmp_dec", "wav")

        val failBlankSha = AudioQualityVerifier.verifyExportPostDecode(src, "", File(track.filePath), tmpDecode)
        assertFalse(failBlankSha.passed)
        assertFalse(failBlankSha.sourceIntegrityOk)

        val failCorrupt = AudioQualityVerifier.verifyExportPostDecode(src, track.sha256, corruptFlac, tmpDecode)
        assertFalse("Corrupt export must never pass QA", failCorrupt.passed)
        assertTrue(failCorrupt.errors.isNotEmpty())

        val failMissingTemp = AudioQualityVerifier.verifyExportPostDecode(src, track.sha256, corruptFlac, null)
        assertFalse("Missing temp decode buffer for non-WAV must fail gracefully", failMissingTemp.passed)

        assertTrue(AudioQualityVerifier.quarantineOrDeleteFailedExport(corruptFlac))
        assertFalse(corruptFlac.exists())
    }

    @Test
    fun dinJson_separatesFourMetricTiersAndShaVsAcousticFingerprint() = runBlocking {
        val quiet = writeWav("din_tiers.wav", seconds = 1.2, amp = 0.03)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = quiet,
            prefs = AutopilotPreferences(
                level = AutomationLevel.AUTO_INTELLIGENT,
                goal = AutopilotGoal.STREAMING_RELEASE,
                targetExportFormat = ExportFormat.WAV_24,
                includeFingerprint = true,
                generateMetadataCopyIfMissing = false
            ),
            allTracks = listOf(quiet)
        )

        assertEquals("COMPLETED", res.din.finalStatus)
        assertNotNull(res.din.afterMetrics)
        assertNotNull(res.din.afterExportMetrics)
        assertTrue(res.din.afterExportMetrics!!.passed)

        val json = res.din.toJsonObject()
        assertTrue(json.has("metrics_source_container"))
        assertTrue(json.has("metrics_before"))
        assertTrue(json.has("metrics_after"))
        assertTrue(json.has("metrics_after_export_decoded"))

        val fp = json.getJSONObject("fingerprint")
        val shaDigest = fp.getString("sha256_file_digest")
        val acousticCode = fp.getString("acoustic_compact_code")
        assertEquals(quiet.sha256, shaDigest)
        assertTrue(acousticCode.isNotBlank())
        assertNotEquals("SHA-256 file hash and acoustic print must stay distinct", shaDigest, acousticCode)
    }

    @Test
    fun cancellation_cleansTempBuffersAndSetsCanceledStatus() = runBlocking {
        val quiet = writeWav("cancel_test.wav", seconds = 1.0, amp = 0.03)
        var calls = 0
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = quiet,
            prefs = AutopilotPreferences(
                level = AutomationLevel.AUTO_INTELLIGENT,
                goal = AutopilotGoal.STREAMING_RELEASE
            ),
            allTracks = listOf(quiet),
            controlState = {
                calls++
                if (calls > 2) PauseControlState.CANCELED else PauseControlState.RUNNING
            }
        )
        assertEquals("CANCELED", res.din.finalStatus)
        assertNull("Canceled run must never commit an output track", res.finalOutputTrack)
        assertTrue("Source integrity must remain true on cancellation", res.din.sourceIntegrityOk)
        val remainingApTemps = storage.tempDir.listFiles()?.filter { it.name.startsWith("ap_") }.orEmpty()
        assertTrue("All temporary ap_* WAV buffers should be cleaned up", remainingApTemps.isEmpty())
    }

    @Test
    fun dynamicStorageRequirement_scalesWithTrackDurationAndSampleRate() {
        val shortMb = AutopilotJobStore.computeRequiredStorageMb(
            sourceSizeBytes = 100_000L,
            sampleRate = 44100,
            channels = 2,
            durationMs = 10_000L,
            needsDecode = false
        )
        val longHiResMb = AutopilotJobStore.computeRequiredStorageMb(
            sourceSizeBytes = 50_000_000L,
            sampleRate = 96000,
            channels = 2,
            durationMs = 300_000L,
            needsDecode = true,
            intermediateStages = 3
        )
        assertEquals(AutopilotJobStore.MIN_REQUIRED_MB, shortMb)
        assertTrue("Long hi-res track must require > 250 MB workspace, got $longHiResMb MB", longHiResMb > 250L)
    }
}
