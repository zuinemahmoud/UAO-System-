package com.example.core.metadata

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.FlacDecoder
import com.example.core.audio.FlacEncoder
import com.example.core.audio.Jump3rMp3Encoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7MetadataEngineTest {

    private lateinit var workDir: File

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        workDir = File(ctx.cacheDir, "v7_meta_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun writesAndVerifiesFlacMp3OpusWavMetadataPreservingOriginalAndAudioIntegrity() {
        val baseWav = File(workDir, "src.wav")
        WavCodec.generateSyntheticWav(baseWav, SyntheticSignalType.CALIBRATION_SINE, 48000, 1.5, 2, 16)
        val wavShaBefore = PathSecurity.sha256(baseWav)

        val record = AudioMetadataRecord(
            title = "Atlas Signal V7",
            artist = "MFTH Studio",
            albumArtist = "MFTH Collective",
            album = "Forensic Sessions",
            genre = "Ambient Electronic",
            year = "2026",
            trackNumber = "03",
            composer = "Zuine",
            publisherOrLabel = "MFTH Records",
            copyright = "© 2026 MFTH Studio",
            isrc = "FR9X92600001",
            acoustId = "88a1c3f2-0000-4000-8000-111111111111",
            musicBrainzRecordingId = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            mfthProfileId = "mfth-studio-reference",
            extraCustomTags = mapOf("UAO_CUSTOM_KEEP" to "preserve-me")
        )

        // 1. WAV round-trip
        val wavTagged = File(workDir, "tagged.wav")
        val wavRes = AudioMetadataEngine.writeMetadataCopy(baseWav, wavTagged, record)
        assertTrue(wavRes.verified)
        assertEquals(wavShaBefore, PathSecurity.sha256(baseWav))
        assertEquals("Atlas Signal V7", wavRes.readBackInventory.normalized.title)

        // 2. FLAC round-trip + embedded cover art + strict decoder verification
        val srcFlac = File(workDir, "src.flac")
        FlacEncoder.encodeWavToFlac(baseWav, srcFlac)
        val dstFlac = File(workDir, "tagged.flac")
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val flacRes = AudioMetadataEngine.writeMetadataCopy(
            sourceFile = srcFlac,
            targetFile = dstFlac,
            record = record,
            artwork = EmbeddedArtworkData("image/png", fakePng, "Front")
        )
        assertTrue(flacRes.verified)
        assertTrue(flacRes.embeddedArtworkVerified)
        assertEquals("FR9X92600001", flacRes.readBackInventory.normalized.isrc)
        assertEquals("preserve-me", flacRes.readBackInventory.unknownTags["UAO_CUSTOM_KEEP"])
        val decodedFlacWav = File(workDir, "decoded_flac.wav")
        val flacHdr = FlacDecoder.decodeFlacToWav(dstFlac, decodedFlacWav)
        assertEquals(48000, flacHdr.sampleRate)

        // 3. MP3 ID3v2.4 UTF-8 + APIC round-trip
        val srcMp3 = File(workDir, "src.mp3")
        Jump3rMp3Encoder.encodeWavToMp3(baseWav, srcMp3, bitrateKbps = 192)
        val dstMp3 = File(workDir, "tagged.mp3")
        val mp3Res = AudioMetadataEngine.writeMetadataCopy(
            sourceFile = srcMp3,
            targetFile = dstMp3,
            record = record.copy(title = "Écho Nocturne · العربية"),
            artwork = EmbeddedArtworkData("image/jpeg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        )
        assertTrue(mp3Res.verified)
        assertTrue(mp3Res.embeddedArtworkVerified)
        assertEquals("Écho Nocturne · العربية", mp3Res.readBackInventory.normalized.title)
        assertEquals("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", mp3Res.readBackInventory.normalized.musicBrainzRecordingId)

        // 4. OGG/Opus OpusTags rewrite + strict Ogg CRC-32 decode verification
        val srcOpus = File(workDir, "src.opus")
        OggOpusEncoder.encodeWavToOggOpus(baseWav, srcOpus, bitrateKbps = 128)
        val dstOpus = File(workDir, "tagged.opus")
        val opusRes = AudioMetadataEngine.writeMetadataCopy(srcOpus, dstOpus, record)
        assertTrue(opusRes.verified)
        assertEquals("FR9X92600001", opusRes.readBackInventory.normalized.isrc)
        val decodedOpusWav = File(workDir, "decoded_opus.wav")
        val opusHdr = OggOpusEncoder.decodeOggOpusToWav(dstOpus, decodedOpusWav)
        assertEquals(48000, opusHdr.sampleRate)

        // 5. JSON export/import parity
        val json = AudioMetadataEngine.exportToJsonString(record)
        val imported = AudioMetadataEngine.importFromJsonString(json)
        assertEquals(record.title, imported.title)
        assertEquals(record.isrc, imported.isrc)
        assertEquals("preserve-me", imported.extraCustomTags["UAO_CUSTOM_KEEP"])
    }

    @Test
    fun preservesWavBextChunkParsesM4aIlstAtomsAndPersistsHistory() {
        // 1. WAV bext preservation across metadata copy
        val baseWav = File(workDir, "bext_src.wav")
        WavCodec.generateSyntheticWav(baseWav, SyntheticSignalType.CALIBRATION_SINE, 48000, 0.5, 1, 16)
        val bextPayload = ByteArray(256)
        "BWF Broadcast Master Description".toByteArray(Charsets.UTF_8).copyInto(bextPayload)
        java.io.RandomAccessFile(baseWav, "rw").use { raf ->
            raf.seek(raf.length())
            raf.write("bext".toByteArray(Charsets.US_ASCII))
            raf.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(bextPayload.size).array())
            raf.write(bextPayload)
            val newRiffSize = (raf.length() - 8L).toInt()
            raf.seek(4L)
            raf.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(newRiffSize).array())
        }
        val bextDst = File(workDir, "bext_dst.wav")
        val res = AudioMetadataEngine.writeMetadataCopy(baseWav, bextDst, AudioMetadataRecord(title = "BWF Title"))
        assertTrue(res.verified)
        val inv = AudioMetadataEngine.inspectFile(bextDst)
        assertEquals("BWF Broadcast Master Description", inv.rawTags["BWF_DESCRIPTION"]?.firstOrNull())

        // 2. Minimal ISO-BMFF M4A with ftyp -> moov -> udta -> meta -> ilst -> ©nam/©ART/data
        fun atom(type: String, payload: ByteArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            out.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(8 + payload.size).array())
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            return out.toByteArray()
        }
        fun textIlstItem(fourCc: String, value: String): ByteArray {
            val text = value.toByteArray(Charsets.UTF_8)
            val dataBody = ByteArray(8 + text.size)
            dataBody[3] = 1 // UTF-8 data type
            text.copyInto(dataBody, 8)
            return atom(fourCc, atom("data", dataBody))
        }
        val ftyp = atom("ftyp", "M4A \u0000\u0000\u0000\u0000M4A mp42".toByteArray(Charsets.ISO_8859_1))
        val ilst = atom("ilst", textIlstItem("\u00A9nam", "Atom Song") + textIlstItem("\u00A9ART", "Atom Artist"))
        val meta = atom("meta", ByteArray(4) + ilst)
        val moov = atom("moov", atom("udta", meta))
        val fakeM4a = File(workDir, "tags.m4a")
        fakeM4a.writeBytes(ftyp + moov)
        val m4aInv = AudioMetadataEngine.inspectFile(fakeM4a)
        assertEquals("AAC/M4A", m4aInv.containerFormat)
        assertEquals("Atom Song", m4aInv.normalized.title)
        assertEquals("Atom Artist", m4aInv.normalized.artist)

        // 3. Modification history persistence
        val histFile = File(workDir, "meta_history.json")
        AudioMetadataEngine.recordModificationHistory(
            histFile,
            MetadataHistoryEntry(
                timestampMs = 1700000000000L,
                fileName = bextDst.name,
                containerFormat = "WAV",
                diffs = res.diffFromBefore
            )
        )
        val loaded = AudioMetadataEngine.loadModificationHistory(histFile)
        assertEquals(1, loaded.size)
        assertEquals(bextDst.name, loaded.first().fileName)
        assertTrue(loaded.first().diffs.any { it.field == "title" && it.afterValue == "BWF Title" })
    }
}
