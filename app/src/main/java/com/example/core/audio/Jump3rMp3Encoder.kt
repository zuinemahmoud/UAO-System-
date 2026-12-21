package com.example.core.audio

import com.example.core.models.MetadataDraft
import de.sciss.jump3r.mp3.*
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-Java LAME MP3 encoder powered by `de.sciss:jump3r:1.0.5` (LGPL-2.1).
 * Uses `de.sciss.jump3r.mp3.*` directly (Android-safe, zero `javax.sound.sampled` dependency).
 * Supports 128–320 kbps CBR MP3 encoding with ID3v2 tags + Xing/LAME VBR header frame.
 */
object Jump3rMp3Encoder {

    fun encodeWavToMp3(
        wavFile: File,
        targetMp3: File,
        bitrateKbps: Int = 256,
        metadata: MetadataDraft = MetadataDraft(),
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ) {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate.coerceIn(8000, 48000)
        val ch = header.channels.coerceIn(1, 2)
        val br = nearestAllowedMp3Bitrate(bitrateKbps.coerceIn(64, 320), sr)

        val lame = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val presets = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val mpg = MPGLib()

        lame.setModules(ga, bs, presets, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        presets.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)

        val gfp = lame.lame_init()
        gfp.num_channels = ch
        gfp.in_samplerate = sr
        gfp.out_samplerate = sr
        gfp.brate = br
        gfp.quality = 2 // High quality LAME preset
        gfp.mode = if (ch == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.VBR = VbrMode.vbr_off
        gfp.bWriteVbrTag = true
        gfp.write_id3tag_automatic = true

        id3.id3tag_init(gfp)
        val title = metadata.title.ifBlank { header.metadata["title"].orEmpty() }
        val artist = metadata.artist.ifBlank { header.metadata["artist"].orEmpty() }
        val album = metadata.album.ifBlank { header.metadata["album"].orEmpty() }
        val genre = metadata.genre.ifBlank { header.metadata["genre"].orEmpty() }
        val year = metadata.year.ifBlank { header.metadata["year"].orEmpty() }
        val comment = metadata.comment.ifBlank { header.metadata["comment"].orEmpty() }
        if (title.isNotBlank()) id3.id3tag_set_title(gfp, title)
        if (artist.isNotBlank()) id3.id3tag_set_artist(gfp, artist)
        if (album.isNotBlank()) id3.id3tag_set_album(gfp, album)
        if (genre.isNotBlank()) id3.id3tag_set_genre(gfp, genre)
        if (year.isNotBlank()) id3.id3tag_set_year(gfp, year)
        if (comment.isNotBlank()) id3.id3tag_set_comment(gfp, comment)

        val initRc = lame.lame_init_params(gfp)
        require(initRc >= 0) { "Jump3r LAME init failed (rc=$initRc, sr=$sr, br=$br)" }

        val chunkFrames = 1152
        val leftInt = IntArray(chunkFrames)
        val rightInt = IntArray(chunkFrames)
        val mp3Buf = ByteArray(max(8192, (1.25 * chunkFrames + 7200).roundToInt()))
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        var id3v2Size = 0

        try {
            BufferedOutputStream(FileOutputStream(targetMp3), 64 * 1024).use { out ->
                val id3TagBytes = ByteArray(16384)
                val id3Len = id3.lame_get_id3v2_tag(gfp, id3TagBytes, id3TagBytes.size)
                if (id3Len > 0) {
                    out.write(id3TagBytes, 0, id3Len)
                    id3v2Size = id3Len
                }

                WavCodec.streamFrames(wavFile, chunkFrames = chunkFrames) { h, interleaved, framesRead, framesOffset ->
                    if (isCancelled()) throw InterruptedException("MP3 encoding canceled")
                    val inCh = h.channels
                    for (f in 0 until framesRead) {
                        val base = f * inCh
                        val l = (interleaved[base].coerceIn(-1.0, 1.0) * 2147483647.0).roundToInt()
                        val r = if (inCh >= 2) (interleaved[base + 1].coerceIn(-1.0, 1.0) * 2147483647.0).roundToInt() else l
                        leftInt[f] = l
                        rightInt[f] = r
                    }
                    // Jump3r lame_encode_buffer_int scales int samples by 2^-16 internally
                    val nBytes = lame.lame_encode_buffer_int(gfp, leftInt, rightInt, framesRead, mp3Buf, 0, mp3Buf.size)
                    if (nBytes < 0) {
                        throw IllegalStateException("Jump3r encode error code=$nBytes")
                    }
                    if (nBytes > 0) {
                        out.write(mp3Buf, 0, nBytes)
                    }
                    onProgress(((framesOffset + framesRead).toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.94f))
                    true
                }

                val flushBytes = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
                if (flushBytes > 0) {
                    out.write(mp3Buf, 0, flushBytes)
                }
                val id3v1Bytes = ByteArray(128)
                val v1Len = id3.lame_get_id3v1_tag(gfp, id3v1Bytes, id3v1Bytes.size)
                if (v1Len > 0) {
                    out.write(id3v1Bytes, 0, v1Len)
                }
                out.flush()
            }

            // Write final LAME/Xing info frame right after ID3v2 header
            val xingBuf = ByteArray(VBRTag.MAXFRAMESIZE)
            val xingSize = vbr.getLameTagFrame(gfp, xingBuf)
            if (xingSize > 0) {
                RandomAccessFile(targetMp3, "rw").use { raf ->
                    raf.seek(id3v2Size.toLong())
                    raf.write(xingBuf, 0, xingSize)
                }
            }
        } finally {
            runCatching { lame.lame_close(gfp) }
        }
        onProgress(1f)
    }

    private fun nearestAllowedMp3Bitrate(requested: Int, sampleRate: Int): Int {
        val allowed = if (sampleRate >= 32000) {
            intArrayOf(64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        } else {
            intArrayOf(64, 80, 96, 112, 128, 144, 160)
        }
        return allowed.minByOrNull { kotlin.math.abs(it - requested) } ?: 192
    }
}
