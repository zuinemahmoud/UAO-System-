package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.fingerprint.AudioFingerprintEngine
import com.example.core.fingerprint.ChromaprintPureEngine
import com.example.core.metadata.IdentifierProvenance
import com.example.core.metadata.MusicIdentifierManager
import com.example.core.metadata.MusicIdentifierType
import com.example.core.models.SyntheticSignalType
import com.example.core.runtime.ComponentStatus
import com.example.core.runtime.EmbeddedComponentRegistry
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7ChromaprintAndIdentifiersTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_music_identifiers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_fingerprint_history", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v7_chroma_id_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun chromaprintEncodeDecodeRoundTripIncludingEdgeBits() {
        val raw = intArrayOf(0, 1, Int.MIN_VALUE, -1, 0x55AA55AA, 0x12345678)
        val encoded = ChromaprintPureEngine.encodeSubfingerprints(raw)
        val decoded = ChromaprintPureEngine.decodeSubfingerprints(encoded)
        assertArrayEquals(raw, decoded)
    }

    @Test
    fun chromaprintSimilarityAndSilenceHandling() {
        val a = File(workDir, "tone_a.wav")
        val b = File(workDir, "tone_b.wav")
        val c = File(workDir, "silence.wav")
        WavCodec.generateSyntheticWav(a, SyntheticSignalType.DYNAMIC_CHORD, durationSeconds = 4.0)
        WavCodec.generateSyntheticWav(b, SyntheticSignalType.DYNAMIC_CHORD, durationSeconds = 4.0)
        writeSilenceWav(c, 44100, 2, 3)

        val fpA = ChromaprintPureEngine.fingerprintWav(a)
        val fpB = ChromaprintPureEngine.fingerprintWav(b)
        val fpC = ChromaprintPureEngine.fingerprintWav(c)

        assertFalse(fpA.isNativeLibChromaprint)
        assertTrue(fpA.rawSubfingerprints.isNotEmpty())
        val simSame = ChromaprintPureEngine.compareSubfingerprints(fpA.rawSubfingerprints, fpB.rawSubfingerprints)
        assertEquals(1.0, simSame, 1e-6)
        assertTrue("Silence should have valid result without crash", fpC.durationSeconds >= 2)
    }

    @Test
    fun batchFingerprintIsolatesErrorsAndDetectsDuplicates() {
        val a = File(workDir, "dup_1.wav")
        val b = File(workDir, "dup_2.wav")
        val missing = File(workDir, "does_not_exist.wav")
        WavCodec.generateSyntheticWav(a, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 3.0)
        a.copyTo(b, overwrite = true)

        val (profiles, failures) = AudioFingerprintEngine.fingerprintBatch(
            files = listOf(a, missing, b),
            tempDir = workDir
        )
        assertEquals(2, profiles.size)
        assertEquals(1, failures.size)

        profiles.forEach { AudioFingerprintEngine.saveToHistory(context, it) }
        val dups = AudioFingerprintEngine.findLibraryDuplicates(profiles)
        assertTrue("Exact copy should be flagged as duplicate", dups.isNotEmpty())

        val json = AudioFingerprintEngine.exportHistoryJson(profiles)
        assertTrue(json.contains("dup_1.wav"))
        context.getSharedPreferences("uao_v7_fingerprint_history", Context.MODE_PRIVATE).edit().clear().commit()
        val imported = AudioFingerprintEngine.importHistoryJson(context, json)
        assertEquals(2, imported)
    }

    @Test
    fun musicIdentifiersValidateGuardOverwriteAndDetectCrossTrackConflicts() {
        assertTrue(MusicIdentifierManager.validate(MusicIdentifierType.ISRC, "USRC17607839").valid)
        assertFalse(MusicIdentifierManager.validate(MusicIdentifierType.ISRC, "BAD").valid)
        assertTrue(MusicIdentifierManager.validate(MusicIdentifierType.ISWC, "T-034524680-1").valid)
        assertTrue(MusicIdentifierManager.validate(MusicIdentifierType.UPC, "036000291452").valid)
        assertFalse(MusicIdentifierManager.validate(MusicIdentifierType.UPC, "036000291459").valid)
        assertTrue(MusicIdentifierManager.validate(MusicIdentifierType.EAN, "4006381333931").valid)
        assertTrue(
            MusicIdentifierManager.validate(
                MusicIdentifierType.MUSICBRAINZ_RECORDING_ID,
                "550e8400-e29b-41d4-a716-446655440000"
            ).valid
        )
        assertEquals(14, MusicIdentifierType.entries.size)

        val sha1 = "1".repeat(64)
        val sha2 = "2".repeat(64)
        val first = MusicIdentifierManager.setIdentifier(
            context, sha1, MusicIdentifierType.ISRC, "USRC17607839", IdentifierProvenance.MANUAL
        )
        assertTrue(first.applied)

        val blocked = MusicIdentifierManager.setIdentifier(
            context, sha1, MusicIdentifierType.ISRC, "GBAYE0000001", IdentifierProvenance.MUSICBRAINZ, allowOverwrite = false
        )
        assertFalse(blocked.applied)
        assertNotNull(blocked.conflict)

        MusicIdentifierManager.setIdentifier(
            context, sha2, MusicIdentifierType.ISRC, "USRC17607839", IdentifierProvenance.MANUAL
        )
        val conflicts = MusicIdentifierManager.detectCrossTrackConflicts(context)
        assertTrue(conflicts.any { it.type == MusicIdentifierType.ISRC })
    }

    @Test
    fun embeddedComponentRegistryReportsBundledAndHonestUnavailableNativeBinaries() {
        val reports = EmbeddedComponentRegistry.runDiagnostics(context, workDir)
        val byId = reports.associateBy { it.id }

        assertEquals(ComponentStatus.TESTED, byId["chromaprint_kotlin"]?.status)
        assertEquals(ComponentStatus.TESTED, byId["music_identifiers"]?.status)
        assertEquals(ComponentStatus.TESTED, byId["metadata_engine"]?.status)
        assertEquals(ComponentStatus.TESTED, byId["pdf_report_engine"]?.status)

        assertEquals(ComponentStatus.UNAVAILABLE, byId["native_fpcalc"]?.status)
        assertEquals(ComponentStatus.UNAVAILABLE, byId["native_audiowmark"]?.status)
        assertEquals(false, byId["native_ffmpeg"]?.bundledInApk)
    }

    private fun writeSilenceWav(file: File, sr: Int, ch: Int, sec: Int) {
        WavCodec.StreamingWavWriter(file, sr, ch, 16).use { w ->
            val zeros = DoubleArray(4096 * ch)
            var left = sr * sec
            while (left > 0) {
                val n = minOf(left, 4096)
                w.writeInterleaved(zeros, n)
                left -= n
            }
        }
    }
}
