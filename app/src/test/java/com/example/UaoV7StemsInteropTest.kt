package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.dsp.StemInteropValidator
import com.example.core.dsp.StemSeparatorEngine
import com.example.core.storage.UaoStorageManager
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
class UaoV7StemsInteropTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        tempFiles.clear()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { if (it.exists()) it.deleteRecursively() }
        storage.clearTemp()
    }

    private fun createStereoMixWav(name: String, sr: Int = 48000, durationSec: Double = 1.1): File {
        val wav = storage.createTempFile(name, ".wav")
        tempFiles.add(wav)
        val totalFrames = (sr * durationSec).toLong()
        val chunk = 1024
        val buf = DoubleArray(chunk * 2)
        WavCodec.StreamingWavWriter(wav, sr, 2, 24, dither = false).use { w ->
            var off = 0L
            while (off < totalFrames) {
                val n = minOf(chunk.toLong(), totalFrames - off).toInt()
                for (i in 0 until n) {
                    val t = (off + i).toDouble() / sr.toDouble()
                    val bass = 0.25 * sin(2.0 * PI * 75.0 * t)
                    val vocal = 0.22 * sin(2.0 * PI * 1100.0 * t)
                    val hiL = 0.16 * sin(2.0 * PI * 3600.0 * t)
                    val hiR = 0.16 * sin(2.0 * PI * 3600.0 * t + 0.6)
                    buf[i * 2] = (bass + vocal + hiL).coerceIn(-0.95, 0.95)
                    buf[i * 2 + 1] = (bass + vocal + hiR).coerceIn(-0.95, 0.95)
                }
                w.writeInterleaved(buf, n)
                off += n
            }
        }
        return wav
    }

    @Test
    fun stemRecompositionAndSyncAuditSucceedsInBoundedRam() {
        val srcWav = createStereoMixWav("v7_stem_src", sr = 48000, durationSec = 1.2)
        val stemsDir = File(storage.tempDir, "v7_stems_${System.nanoTime()}").apply { mkdirs() }
        val interopDir = File(storage.tempDir, "v7_interop_${System.nanoTime()}").apply { mkdirs() }
        tempFiles.addAll(listOf(stemsDir, interopDir))

        val separation = StemSeparatorEngine.separate4Stems(
            inputWav = srcWav,
            outputDir = stemsDir,
            baseName = "MixTrack",
            sourceFileForIntegrity = srcWav
        )

        val audit = StemInteropValidator.runFullAudit(
            sourceWav = srcWav,
            workDir = interopDir,
            stemResult = separation
        )

        assertTrue("Source integrity SHA-256 must be unchanged", audit.sourceIntegrityOk)
        assertTrue("Full stems + interop audit must pass: ${audit.summaryNote}", audit.overallPassed)

        val stemAudit = audit.stemAudit!!
        assertTrue(stemAudit.allFourStemsPresent)
        assertTrue(stemAudit.sampleRateMatched)
        assertTrue(stemAudit.channelsMatched)
        assertTrue("Sync drift must stay within tolerance", stemAudit.syncOk)
        assertEquals(0L, stemAudit.maxFrameDelta)
        assertTrue("Energy retention must stay balanced (${stemAudit.energyRetentionRatio})", stemAudit.energyRetentionRatio > 0.72)
        assertTrue("Recomposition SNR must be coherent (${stemAudit.recompositionSnrDb} dB)", stemAudit.recompositionSnrDb > 6.0)
        assertFalse("Should not trigger severe phase cancellation warning", stemAudit.phaseCancellationWarning)
        assertTrue("Peak RAM must fit target 4 GB phone budget", stemAudit.estimatedPeakRamMb < 32.0)

        // Check all 4 codecs verified
        val codecMap = audit.codecTargets.associateBy { it.formatId }
        assertTrue(codecMap["WAV"]?.success == true)
        assertTrue(codecMap["FLAC"]?.success == true)
        assertTrue(codecMap["FLAC"]?.roundTripDecoded == true)
        assertTrue(codecMap["MP3"]?.success == true)
        assertTrue(codecMap["OPUS"]?.success == true)

        assertTrue(audit.largeFileAudit.memoryBoundedFor4GbDevice)
        assertTrue(audit.largeFileAudit.checkpointBoundaryContinuityOk)
        assertEquals(WavCodec.readHeader(srcWav).totalFrames, audit.largeFileAudit.totalFramesVerified)
    }
}
