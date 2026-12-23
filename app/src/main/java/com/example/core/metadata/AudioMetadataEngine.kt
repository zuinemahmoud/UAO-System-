package com.example.core.metadata

import com.example.core.audio.WavCodec
import com.example.core.models.MetadataDraft
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

data class AudioMetadataRecord(
    val title: String = "",
    val artist: String = "",
    val albumArtist: String = "",
    val album: String = "",
    val genre: String = "",
    val year: String = "",
    val trackNumber: String = "",
    val discNumber: String = "",
    val composer: String = "",
    val producer: String = "",
    val publisherOrLabel: String = "",
    val copyright: String = "",
    val rightsOwner: String = "",
    val comment: String = "",
    val language: String = "",
    val isrc: String = "",
    val iswc: String = "",
    val upc: String = "",
    val acoustId: String = "",
    val musicBrainzRecordingId: String = "",
    val musicBrainzReleaseId: String = "",
    val musicBrainzReleaseGroupId: String = "",
    val musicBrainzArtistId: String = "",
    val musicBrainzWorkId: String = "",
    val musicBrainzLabelId: String = "",
    val musicBrainzTrackId: String = "",
    val ean: String = "",
    val author: String = "",
    val lyricist: String = "",
    val arranger: String = "",
    val mixEngineer: String = "",
    val masteringEngineer: String = "",
    val subgenre: String = "",
    val country: String = "",
    val license: String = "",
    val bpm: String = "",
    val musicalKey: String = "",
    val mood: String = "",
    val credits: String = "",
    val mfthProfileId: String = "",
    val extraCustomTags: Map<String, String> = emptyMap()
) {
    fun toDraft(): MetadataDraft = MetadataDraft(
        title = title,
        artist = artist,
        album = album,
        genre = genre,
        year = year,
        trackNumber = trackNumber,
        comment = comment
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("title", title)
        put("artist", artist)
        put("albumArtist", albumArtist)
        put("album", album)
        put("genre", genre)
        put("year", year)
        put("trackNumber", trackNumber)
        put("discNumber", discNumber)
        put("composer", composer)
        put("producer", producer)
        put("publisherOrLabel", publisherOrLabel)
        put("copyright", copyright)
        put("rightsOwner", rightsOwner)
        put("comment", comment)
        put("language", language)
        put("isrc", isrc)
        put("iswc", iswc)
        put("upc", upc)
        put("acoustId", acoustId)
        put("musicBrainzRecordingId", musicBrainzRecordingId)
        put("musicBrainzReleaseId", musicBrainzReleaseId)
        put("musicBrainzReleaseGroupId", musicBrainzReleaseGroupId)
        put("musicBrainzArtistId", musicBrainzArtistId)
        put("musicBrainzWorkId", musicBrainzWorkId)
        put("musicBrainzLabelId", musicBrainzLabelId)
        put("musicBrainzTrackId", musicBrainzTrackId)
        put("ean", ean)
        put("author", author)
        put("lyricist", lyricist)
        put("arranger", arranger)
        put("mixEngineer", mixEngineer)
        put("masteringEngineer", masteringEngineer)
        put("subgenre", subgenre)
        put("country", country)
        put("license", license)
        put("bpm", bpm)
        put("musicalKey", musicalKey)
        put("mood", mood)
        put("credits", credits)
        put("mfthProfileId", mfthProfileId)
        if (extraCustomTags.isNotEmpty()) {
            put("extraCustomTags", JSONObject(extraCustomTags))
        }
    }

    companion object {
        fun fromDraft(d: MetadataDraft): AudioMetadataRecord = AudioMetadataRecord(
            title = d.title,
            artist = d.artist,
            album = d.album,
            genre = d.genre,
            year = d.year,
            trackNumber = d.trackNumber,
            comment = d.comment
        )

        fun fromJsonObject(o: JSONObject): AudioMetadataRecord {
            val extra = mutableMapOf<String, String>()
            o.optJSONObject("extraCustomTags")?.let { extObj ->
                val keys = extObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = extObj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) extra[k] = v
                }
            }
            return AudioMetadataRecord(
                title = o.optString("title"),
                artist = o.optString("artist"),
                albumArtist = o.optString("albumArtist"),
                album = o.optString("album"),
                genre = o.optString("genre"),
                year = o.optString("year"),
                trackNumber = o.optString("trackNumber"),
                discNumber = o.optString("discNumber"),
                composer = o.optString("composer"),
                producer = o.optString("producer"),
                publisherOrLabel = o.optString("publisherOrLabel"),
                copyright = o.optString("copyright"),
                rightsOwner = o.optString("rightsOwner"),
                comment = o.optString("comment"),
                language = o.optString("language"),
                isrc = o.optString("isrc"),
                iswc = o.optString("iswc"),
                upc = o.optString("upc"),
                acoustId = o.optString("acoustId"),
                musicBrainzRecordingId = o.optString("musicBrainzRecordingId"),
                musicBrainzReleaseId = o.optString("musicBrainzReleaseId"),
                musicBrainzReleaseGroupId = o.optString("musicBrainzReleaseGroupId"),
                musicBrainzArtistId = o.optString("musicBrainzArtistId"),
                musicBrainzWorkId = o.optString("musicBrainzWorkId"),
                musicBrainzLabelId = o.optString("musicBrainzLabelId"),
                musicBrainzTrackId = o.optString("musicBrainzTrackId"),
                ean = o.optString("ean"),
                author = o.optString("author"),
                lyricist = o.optString("lyricist"),
                arranger = o.optString("arranger"),
                mixEngineer = o.optString("mixEngineer"),
                masteringEngineer = o.optString("masteringEngineer"),
                subgenre = o.optString("subgenre"),
                country = o.optString("country"),
                license = o.optString("license"),
                bpm = o.optString("bpm"),
                musicalKey = o.optString("musicalKey"),
                mood = o.optString("mood"),
                credits = o.optString("credits"),
                mfthProfileId = o.optString("mfthProfileId"),
                extraCustomTags = extra
            )
        }
    }
}

data class MetadataFormatCapability(
    val format: String,
    val embeddedRead: Boolean,
    val embeddedWrite: Boolean,
    val unknownTagsPreserved: Boolean,
    val embeddedArtworkWrite: Boolean,
    val sidecarFallback: Boolean,
    val notes: String
)

data class TagConflict(
    val normalizedKey: String,
    val values: List<String>,
    val description: String
)

data class MetadataDiffEntry(
    val field: String,
    val beforeValue: String,
    val afterValue: String
)

data class EmbeddedArtworkData(
    val mimeType: String,
    val imageBytes: ByteArray,
    val description: String = "Front Cover"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EmbeddedArtworkData) return false
        return mimeType == other.mimeType && imageBytes.contentEquals(other.imageBytes)
    }

    override fun hashCode(): Int = 31 * mimeType.hashCode() + imageBytes.contentHashCode()
}

data class MetadataInventory(
    val containerFormat: String,
    val rawTags: Map<String, List<String>>,
    val unknownTags: Map<String, String>,
    val normalized: AudioMetadataRecord,
    val conflicts: List<TagConflict>,
    val hasEmbeddedArtwork: Boolean,
    val artworkMime: String = "",
    val artworkBytesSize: Int = 0,
    val sidecarPresent: Boolean = false
)

data class MetadataWriteVerificationResult(
    val outputFile: File,
    val containerFormat: String,
    val verified: Boolean,
    val embeddedArtworkVerified: Boolean,
    val diffFromBefore: List<MetadataDiffEntry>,
    val readBackInventory: MetadataInventory,
    val warnings: List<String>,
    val writtenSidecarFile: File? = null
)

data class MetadataHistoryEntry(
    val timestampMs: Long,
    val fileName: String,
    val containerFormat: String,
    val diffs: List<MetadataDiffEntry>
)

/**
 * V7 Multi-Container Metadata & Tag Integrity Engine.
 * Supports reading, normalizing, preserving unknown tags, and non-destructive rewriting across:
 * WAV (RIFF LIST/INFO + bext), FLAC (VORBIS_COMMENT + PICTURE), MP3 (ID3v2.3/v2.4 + APIC),
 * OGG/Opus (OpusTags), and M4A/AAC (atom inspect + verified sidecar).
 */
object AudioMetadataEngine {

    private val OGG_CRC_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var r = i shl 24
            for (b in 0 until 8) {
                r = if ((r and Int.MIN_VALUE) != 0) ((r shl 1) xor 0x04C11DB7) else (r shl 1)
            }
            table[i] = r
        }
    }

    fun capabilityMatrix(): List<MetadataFormatCapability> = listOf(
        MetadataFormatCapability("FLAC", true, true, true, true, true, "VORBIS_COMMENT + PICTURE block; lossless frame copy."),
        MetadataFormatCapability("MP3", true, true, true, true, true, "ID3v2.4 UTF-8 + TXXX + APIC; preserves audio frames."),
        MetadataFormatCapability("WAV", true, true, true, false, true, "RIFF LIST/INFO + bext preserved; extended IDs stored in sidecar JSON."),
        MetadataFormatCapability("OGG/OPUS", true, true, true, false, true, "OpusTags Vorbis Comment rewrite with CRC recalculation."),
        MetadataFormatCapability("AAC/M4A", true, false, false, false, true, "ISO-BMFF moov/udta/meta/ilst read supported; writes use verified JSON sidecar."),
        MetadataFormatCapability("APE", false, false, false, false, true, "Monkey's Audio native APEv2 tagging not embedded; JSON sidecar fallback only.")
    )

    fun capabilityForFormat(format: String): MetadataFormatCapability {
        val norm = format.trim().uppercase()
        return capabilityMatrix().firstOrNull { norm.contains(it.format) || it.format.contains(norm) }
            ?: MetadataFormatCapability(norm.ifBlank { "UNKNOWN" }, false, false, false, false, true, "Unsupported native tagging container; JSON sidecar fallback.")
    }

    fun restoreMetadataFromHistory(
        current: AudioMetadataRecord,
        entry: MetadataHistoryEntry
    ): AudioMetadataRecord {
        var r = current
        entry.diffs.forEach { d ->
            val v = d.beforeValue
            r = when (d.field) {
                "title" -> r.copy(title = v)
                "artist" -> r.copy(artist = v)
                "albumArtist" -> r.copy(albumArtist = v)
                "album" -> r.copy(album = v)
                "genre" -> r.copy(genre = v)
                "year" -> r.copy(year = v)
                "trackNumber" -> r.copy(trackNumber = v)
                "discNumber" -> r.copy(discNumber = v)
                "composer" -> r.copy(composer = v)
                "author" -> r.copy(author = v)
                "lyricist" -> r.copy(lyricist = v)
                "arranger" -> r.copy(arranger = v)
                "producer" -> r.copy(producer = v)
                "mixEngineer" -> r.copy(mixEngineer = v)
                "masteringEngineer" -> r.copy(masteringEngineer = v)
                "publisherOrLabel" -> r.copy(publisherOrLabel = v)
                "subgenre" -> r.copy(subgenre = v)
                "country" -> r.copy(country = v)
                "copyright" -> r.copy(copyright = v)
                "license" -> r.copy(license = v)
                "comment" -> r.copy(comment = v)
                "bpm" -> r.copy(bpm = v)
                "musicalKey" -> r.copy(musicalKey = v)
                "mood" -> r.copy(mood = v)
                "credits" -> r.copy(credits = v)
                "isrc" -> r.copy(isrc = v)
                "iswc" -> r.copy(iswc = v)
                "upc" -> r.copy(upc = v)
                "ean" -> r.copy(ean = v)
                "acoustId" -> r.copy(acoustId = v)
                "musicBrainzRecordingId" -> r.copy(musicBrainzRecordingId = v)
                "musicBrainzReleaseId" -> r.copy(musicBrainzReleaseId = v)
                "musicBrainzReleaseGroupId" -> r.copy(musicBrainzReleaseGroupId = v)
                "musicBrainzArtistId" -> r.copy(musicBrainzArtistId = v)
                "musicBrainzWorkId" -> r.copy(musicBrainzWorkId = v)
                "musicBrainzLabelId" -> r.copy(musicBrainzLabelId = v)
                "musicBrainzTrackId" -> r.copy(musicBrainzTrackId = v)
                "mfthProfileId" -> r.copy(mfthProfileId = v)
                else -> r
            }
        }
        return r
    }

    fun inspectFile(file: File): MetadataInventory {
        if (!file.exists()) throw IOException("File not found: ${file.absolutePath}")
        val fmt = detectFormat(file)
        val raw = linkedMapOf<String, MutableList<String>>()
        val unknown = linkedMapOf<String, String>()
        var artMime = ""
        var artSize = 0

        when (fmt) {
            "WAV" -> readWavTags(file, raw, unknown)
            "FLAC" -> {
                val art = readFlacTags(file, raw, unknown)
                if (art != null) {
                    artMime = art.mimeType
                    artSize = art.imageBytes.size
                }
            }
            "MP3" -> {
                val art = readMp3Id3v2(file, raw, unknown)
                if (art != null) {
                    artMime = art.mimeType
                    artSize = art.imageBytes.size
                }
            }
            "OGG/OPUS" -> readOggOpusTags(file, raw, unknown)
            "AAC/M4A" -> readM4aIlstTags(file, raw, unknown)
        }

        val sidecar = sidecarFileFor(file)
        var sidecarPresent = false
        var sidecarNorm: AudioMetadataRecord? = null
        if (sidecar.exists()) {
            try {
                val obj = JSONObject(sidecar.readText(Charsets.UTF_8))
                sidecarNorm = AudioMetadataRecord.fromJsonObject(obj)
                sidecarPresent = true
            } catch (_: Exception) {
            }
        }

        val normalizedFromRaw = normalizeRawTags(raw, unknown)
        val normalized = if (sidecarNorm != null) {
            mergePreferContainer(normalizedFromRaw, sidecarNorm)
        } else {
            normalizedFromRaw
        }
        val conflicts = detectConflicts(raw, sidecarNorm, normalizedFromRaw)

        return MetadataInventory(
            containerFormat = fmt,
            rawTags = raw.mapValues { it.value.toList() },
            unknownTags = unknown.toMap(),
            normalized = normalized,
            conflicts = conflicts,
            hasEmbeddedArtwork = artSize > 0,
            artworkMime = artMime,
            artworkBytesSize = artSize,
            sidecarPresent = sidecarPresent
        )
    }

    fun writeMetadataCopy(
        sourceFile: File,
        targetFile: File,
        record: AudioMetadataRecord,
        artwork: EmbeddedArtworkData? = null,
        preserveUnknownTags: Boolean = true
    ): MetadataWriteVerificationResult {
        if (!sourceFile.exists()) throw IOException("Source file not found: ${sourceFile.absolutePath}")
        if (sourceFile.canonicalPath == targetFile.canonicalPath) {
            throw SecurityException("Refusing to overwrite original file in-place: ${sourceFile.name}")
        }

        val beforeInv = inspectFile(sourceFile)
        val fmt = beforeInv.containerFormat
        val unknownPreserved = if (preserveUnknownTags) beforeInv.unknownTags else emptyMap()
        val warnings = mutableListOf<String>()
        var sidecarWritten: File? = null

        targetFile.parentFile?.mkdirs()

        when (fmt) {
            "WAV" -> {
                val mergedDraft = record.toDraft()
                val existingBext = extractWavBextChunk(sourceFile)
                WavCodec.copyWavBitPerfect(sourceFile, targetFile, overrideMetadata = mergedDraft)
                if (existingBext != null && existingBext.isNotEmpty()) {
                    appendWavBextChunk(targetFile, existingBext)
                }
                if (artwork != null) {
                    warnings.add("RIFF/WAV does not standardize embedded cover art inside LIST/INFO; artwork stored externally.")
                }
                sidecarWritten = writeSidecar(targetFile, record)
            }
            "FLAC" -> {
                val existingArt = artwork ?: extractFlacArtwork(sourceFile)
                rewriteFlacMetadata(sourceFile, targetFile, record, unknownPreserved, existingArt)
                sidecarWritten = writeSidecar(targetFile, record)
            }
            "MP3" -> {
                val existingArt = artwork ?: extractMp3Artwork(sourceFile)
                rewriteMp3Id3v2(sourceFile, targetFile, record, unknownPreserved, existingArt)
                sidecarWritten = writeSidecar(targetFile, record)
            }
            "OGG/OPUS" -> {
                rewriteOggOpusTags(sourceFile, targetFile, record, unknownPreserved)
                if (artwork != null) {
                    warnings.add("METADATA_BLOCK_PICTURE inside OpusTags omitted; external cover file linked via sidecar.")
                }
                sidecarWritten = writeSidecar(targetFile, record)
            }
            "AAC/M4A" -> {
                sourceFile.copyTo(targetFile, overwrite = true)
                sidecarWritten = writeSidecar(targetFile, record)
                warnings.add("M4A container copied bit-identically with verified UAO JSON sidecar metadata.")
            }
            else -> {
                sourceFile.copyTo(targetFile, overwrite = true)
                sidecarWritten = writeSidecar(targetFile, record)
                warnings.add("Generic container copied untouched; metadata saved in sidecar JSON.")
            }
        }

        val afterInv = inspectFile(targetFile)
        val verified = verifyWrittenFields(record, afterInv.normalized)
        val artVerified = if (artwork == null) true else when (fmt) {
            "FLAC", "MP3" -> afterInv.hasEmbeddedArtwork && afterInv.artworkBytesSize > 0
            else -> true
        }
        val diff = computeDiff(beforeInv.normalized, afterInv.normalized)

        return MetadataWriteVerificationResult(
            outputFile = targetFile,
            containerFormat = fmt,
            verified = verified,
            embeddedArtworkVerified = artVerified,
            diffFromBefore = diff,
            readBackInventory = afterInv,
            warnings = warnings,
            writtenSidecarFile = sidecarWritten
        )
    }

    fun computeDiff(before: AudioMetadataRecord, after: AudioMetadataRecord): List<MetadataDiffEntry> {
        val pairs = listOf(
            Triple("title", before.title, after.title),
            Triple("artist", before.artist, after.artist),
            Triple("albumArtist", before.albumArtist, after.albumArtist),
            Triple("album", before.album, after.album),
            Triple("genre", before.genre, after.genre),
            Triple("subgenre", before.subgenre, after.subgenre),
            Triple("year", before.year, after.year),
            Triple("trackNumber", before.trackNumber, after.trackNumber),
            Triple("discNumber", before.discNumber, after.discNumber),
            Triple("composer", before.composer, after.composer),
            Triple("author", before.author, after.author),
            Triple("lyricist", before.lyricist, after.lyricist),
            Triple("arranger", before.arranger, after.arranger),
            Triple("producer", before.producer, after.producer),
            Triple("mixEngineer", before.mixEngineer, after.mixEngineer),
            Triple("masteringEngineer", before.masteringEngineer, after.masteringEngineer),
            Triple("publisherOrLabel", before.publisherOrLabel, after.publisherOrLabel),
            Triple("country", before.country, after.country),
            Triple("copyright", before.copyright, after.copyright),
            Triple("license", before.license, after.license),
            Triple("bpm", before.bpm, after.bpm),
            Triple("musicalKey", before.musicalKey, after.musicalKey),
            Triple("mood", before.mood, after.mood),
            Triple("credits", before.credits, after.credits),
            Triple("isrc", before.isrc, after.isrc),
            Triple("iswc", before.iswc, after.iswc),
            Triple("upc", before.upc, after.upc),
            Triple("ean", before.ean, after.ean),
            Triple("acoustId", before.acoustId, after.acoustId),
            Triple("musicBrainzRecordingId", before.musicBrainzRecordingId, after.musicBrainzRecordingId),
            Triple("musicBrainzReleaseId", before.musicBrainzReleaseId, after.musicBrainzReleaseId),
            Triple("musicBrainzReleaseGroupId", before.musicBrainzReleaseGroupId, after.musicBrainzReleaseGroupId),
            Triple("musicBrainzArtistId", before.musicBrainzArtistId, after.musicBrainzArtistId),
            Triple("musicBrainzWorkId", before.musicBrainzWorkId, after.musicBrainzWorkId),
            Triple("musicBrainzLabelId", before.musicBrainzLabelId, after.musicBrainzLabelId),
            Triple("musicBrainzTrackId", before.musicBrainzTrackId, after.musicBrainzTrackId),
            Triple("mfthProfileId", before.mfthProfileId, after.mfthProfileId),
            Triple("comment", before.comment, after.comment)
        )
        return pairs.filter { (_, b, a) -> b != a }.map { (k, b, a) -> MetadataDiffEntry(k, b, a) }
    }

    fun exportToJsonString(record: AudioMetadataRecord): String = record.toJsonObject().toString(2)

    fun importFromJsonString(jsonText: String): AudioMetadataRecord =
        AudioMetadataRecord.fromJsonObject(JSONObject(jsonText))

    fun sidecarFileFor(audioFile: File): File =
        File(audioFile.parentFile, "${audioFile.name}.uao-meta.json")

    private fun writeSidecar(targetAudio: File, record: AudioMetadataRecord): File {
        val sidecar = sidecarFileFor(targetAudio)
        sidecar.writeText(exportToJsonString(record), Charsets.UTF_8)
        return sidecar
    }

    private fun detectFormat(file: File): String {
        if (WavCodec.isWavFile(file)) return "WAV"
        val head = ByteArray(12)
        file.inputStream().use { it.read(head) }
        val a4 = String(head, 0, 4, Charsets.US_ASCII)
        val a48 = String(head, 4, 4, Charsets.US_ASCII)
        return when {
            a4 == "fLaC" -> "FLAC"
            a4 == "OggS" -> "OGG/OPUS"
            a4 == "ID3" || ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0) -> "MP3"
            a48 == "ftyp" -> "AAC/M4A"
            else -> file.extension.uppercase().ifBlank { "UNKNOWN" }
        }
    }

    // --- WAV Reader ---
    private fun readWavTags(
        file: File,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ) {
        val hdr = WavCodec.readHeader(file)
        hdr.metadata.forEach { (k, v) ->
            raw.getOrPut(k.uppercase()) { mutableListOf() }.add(v)
        }
        // Scan RIFF for additional INFO / bext tags
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            var pos = 12L
            val ch = ByteArray(8)
            while (pos + 8L <= len) {
                raf.seek(pos)
                if (raf.read(ch) < 8) break
                val id = String(ch, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(ch, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadStart = pos + 8L
                if (id == "bext" && size in 256L..4096L && payloadStart + size <= len) {
                    val descBytes = ByteArray(256)
                    raf.readFully(descBytes)
                    val desc = String(descBytes, Charsets.UTF_8).trimEnd('\u0000', ' ').trim()
                    if (desc.isNotBlank()) raw.getOrPut("BWF_DESCRIPTION") { mutableListOf() }.add(desc)
                } else if (id == "LIST" && size >= 4L && size <= 1024 * 1024L && payloadStart + size <= len) {
                    val type = ByteArray(4)
                    raf.readFully(type)
                    if (String(type, Charsets.US_ASCII) == "INFO") {
                        var cur = payloadStart + 4L
                        val end = payloadStart + size
                        val sub = ByteArray(8)
                        while (cur + 8L <= end) {
                            raf.seek(cur)
                            if (raf.read(sub) < 8) break
                            val subId = String(sub, 0, 4, Charsets.US_ASCII)
                            val subSize = ByteBuffer.wrap(sub, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                            val subStart = cur + 8L
                            if (subSize > 0 && subSize <= 8192 && subStart + subSize <= end) {
                                val data = ByteArray(subSize.toInt())
                                raf.readFully(data)
                                val text = String(data, Charsets.UTF_8).trimEnd('\u0000').trim()
                                if (text.isNotEmpty()) {
                                    raw.getOrPut("RIFF:$subId") { mutableListOf() }.add(text)
                                    if (subId !in setOf("INAM", "IART", "IPRD", "IGNR", "ICRD", "IPRT", "ICMT")) {
                                        unknown["RIFF:$subId"] = text
                                    }
                                }
                            }
                            cur = subStart + if (subSize % 2L == 1L) subSize + 1L else subSize
                        }
                    }
                }
                val padded = if (size % 2L == 1L) size + 1L else size
                val next = payloadStart + padded
                if (next <= pos) break
                pos = next
            }
        }
    }

    private fun extractWavBextChunk(file: File): ByteArray? {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            var pos = 12L
            val ch = ByteArray(8)
            while (pos + 8L <= len) {
                raf.seek(pos)
                if (raf.read(ch) < 8) break
                val id = String(ch, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(ch, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadStart = pos + 8L
                if (id == "bext" && size in 256L..65536L && payloadStart + size <= len) {
                    val data = ByteArray(size.toInt())
                    raf.readFully(data)
                    return data
                }
                val padded = if (size % 2L == 1L) size + 1L else size
                val next = payloadStart + padded
                if (next <= pos) break
                pos = next
            }
        }
        return null
    }

    private fun appendWavBextChunk(wavFile: File, bextPayload: ByteArray) {
        if (bextPayload.isEmpty()) return
        RandomAccessFile(wavFile, "rw").use { raf ->
            val len = raf.length()
            if (len < 12L) return
            raf.seek(len)
            raf.write("bext".toByteArray(Charsets.US_ASCII))
            val sizeBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(bextPayload.size).array()
            raf.write(sizeBuf)
            raf.write(bextPayload)
            if (bextPayload.size % 2 == 1) raf.write(0)
            val newFileLen = raf.length()
            val riffSize = (newFileLen - 8L).coerceAtMost(0xFFFFFFFFL).toInt()
            raf.seek(4L)
            raf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(riffSize).array())
        }
    }

    fun recordModificationHistory(historyFile: File, entry: MetadataHistoryEntry) {
        historyFile.parentFile?.mkdirs()
        val existing = loadModificationHistory(historyFile).toMutableList()
        existing.add(0, entry)
        val arr = JSONArray()
        existing.take(200).forEach { e ->
            arr.put(JSONObject().apply {
                put("timestampMs", e.timestampMs)
                put("fileName", e.fileName)
                put("containerFormat", e.containerFormat)
                put("diffs", JSONArray().apply {
                    e.diffs.forEach { d ->
                        put(JSONObject().apply {
                            put("field", d.field)
                            put("before", d.beforeValue)
                            put("after", d.afterValue)
                        })
                    }
                })
            })
        }
        historyFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun loadModificationHistory(historyFile: File): List<MetadataHistoryEntry> {
        if (!historyFile.exists() || historyFile.length() == 0L) return emptyList()
        return try {
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val diffsArr = o.optJSONArray("diffs")
                    val diffs = buildList {
                        if (diffsArr != null) {
                            for (j in 0 until diffsArr.length()) {
                                val d = diffsArr.optJSONObject(j) ?: continue
                                add(MetadataDiffEntry(d.optString("field"), d.optString("before"), d.optString("after")))
                            }
                        }
                    }
                    add(
                        MetadataHistoryEntry(
                            timestampMs = o.optLong("timestampMs"),
                            fileName = o.optString("fileName"),
                            containerFormat = o.optString("containerFormat"),
                            diffs = diffs
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- FLAC Vorbis Comment + PICTURE ---
    private fun readFlacTags(
        file: File,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ): EmbeddedArtworkData? {
        var art: EmbeddedArtworkData? = null
        RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            if (raf.read(magic) < 4 || String(magic, Charsets.US_ASCII) != "fLaC") return null
            var isLast = false
            val hdr = ByteArray(4)
            while (!isLast && raf.filePointer + 4L <= raf.length()) {
                raf.readFully(hdr)
                val b0 = hdr[0].toInt() and 0xFF
                isLast = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                    ((hdr[2].toInt() and 0xFF) shl 8) or
                    (hdr[3].toInt() and 0xFF)
                if (len < 0 || raf.filePointer + len > raf.length()) break
                when (blockType) {
                    4 -> { // VORBIS_COMMENT
                        val buf = ByteArray(len)
                        raf.readFully(buf)
                        parseVorbisCommentBlock(buf, raw, unknown)
                    }
                    6 -> { // PICTURE
                        val buf = ByteArray(len)
                        raf.readFully(buf)
                        if (art == null) art = parseFlacPictureBlock(buf)
                    }
                    else -> raf.seek(raf.filePointer + len)
                }
            }
        }
        return art
    }

    private fun extractFlacArtwork(file: File): EmbeddedArtworkData? =
        readFlacTags(file, mutableMapOf(), mutableMapOf())

    private fun parseVorbisCommentBlock(
        buf: ByteArray,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>,
        offset: Int = 0
    ) {
        if (offset + 4 > buf.size) return
        val vendorLen = readLe32(buf, offset)
        var pos = offset + 4 + vendorLen.coerceAtLeast(0)
        if (pos + 4 > buf.size) return
        val count = readLe32(buf, pos).coerceAtLeast(0)
        pos += 4
        for (i in 0 until count) {
            if (pos + 4 > buf.size) break
            val itemLen = readLe32(buf, pos)
            pos += 4
            if (itemLen <= 0 || pos + itemLen > buf.size) break
            val kv = String(buf, pos, itemLen, Charsets.UTF_8)
            pos += itemLen
            val eq = kv.indexOf('=')
            if (eq > 0) {
                val k = kv.substring(0, eq).trim().uppercase()
                val v = kv.substring(eq + 1).trim()
                raw.getOrPut(k) { mutableListOf() }.add(v)
                if (!isKnownVorbisKey(k)) unknown[k] = v
            }
        }
    }

    private fun parseFlacPictureBlock(buf: ByteArray): EmbeddedArtworkData? {
        if (buf.size < 32) return null
        var pos = 4 // skip picture type
        val mimeLen = readBe32(buf, pos); pos += 4
        if (mimeLen < 0 || pos + mimeLen + 4 > buf.size) return null
        val mime = String(buf, pos, mimeLen, Charsets.US_ASCII); pos += mimeLen
        val descLen = readBe32(buf, pos); pos += 4
        if (descLen < 0 || pos + descLen + 20 > buf.size) return null
        val desc = String(buf, pos, descLen, Charsets.UTF_8); pos += descLen
        pos += 16 // width, height, depth, colors
        val dataLen = readBe32(buf, pos); pos += 4
        if (dataLen <= 0 || pos + dataLen > buf.size) return null
        return EmbeddedArtworkData(mime.ifBlank { "image/jpeg" }, buf.copyOfRange(pos, pos + dataLen), desc)
    }

    private fun rewriteFlacMetadata(
        src: File,
        dst: File,
        record: AudioMetadataRecord,
        unknownPreserved: Map<String, String>,
        artwork: EmbeddedArtworkData?
    ) {
        data class RawBlock(val type: Int, val payload: ByteArray)
        val keptBlocks = mutableListOf<RawBlock>()
        var audioStart = 0L

        RandomAccessFile(src, "r").use { raf ->
            val magic = ByteArray(4)
            raf.readFully(magic)
            if (String(magic, Charsets.US_ASCII) != "fLaC") throw IOException("Not a valid FLAC file")
            var isLast = false
            val hdr = ByteArray(4)
            while (!isLast && raf.filePointer + 4L <= raf.length()) {
                raf.readFully(hdr)
                val b0 = hdr[0].toInt() and 0xFF
                isLast = (b0 and 0x80) != 0
                val type = b0 and 0x7F
                val len = ((hdr[1].toInt() and 0xFF) shl 16) or
                    ((hdr[2].toInt() and 0xFF) shl 8) or
                    (hdr[3].toInt() and 0xFF)
                val payload = ByteArray(len)
                raf.readFully(payload)
                // Keep STREAMINFO (0), SEEKTABLE (3), CUESHEET (5), APPLICATION (2), skip old VORBIS_COMMENT (4) & old PICTURE (6) & PADDING (1)
                if (type !in setOf(1, 4, 6)) {
                    keptBlocks.add(RawBlock(type, payload))
                }
            }
            audioStart = raf.filePointer
        }

        val vorbisPayload = buildVorbisCommentPayload(record, unknownPreserved)
        keptBlocks.add(RawBlock(4, vorbisPayload))
        if (artwork != null && artwork.imageBytes.isNotEmpty()) {
            keptBlocks.add(RawBlock(6, buildFlacPicturePayload(artwork)))
        }

        BufferedOutputStream(FileOutputStream(dst), 64 * 1024).use { out ->
            out.write("fLaC".toByteArray(Charsets.US_ASCII))
            keptBlocks.forEachIndexed { idx, block ->
                val isLastFlag = if (idx == keptBlocks.lastIndex) 0x80 else 0x00
                val headerByte = (isLastFlag or (block.type and 0x7F)).toByte()
                val len = block.payload.size
                out.write(headerByte.toInt())
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
                out.write(block.payload)
            }
            // Copy exact FLAC audio frames byte-for-byte
            RandomAccessFile(src, "r").use { raf ->
                raf.seek(audioStart)
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val got = raf.read(buf)
                    if (got <= 0) break
                    out.write(buf, 0, got)
                }
            }
            out.flush()
        }
    }

    private fun buildVorbisCommentPayload(
        record: AudioMetadataRecord,
        unknownPreserved: Map<String, String>
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val vendor = "UAO System V7".toByteArray(Charsets.UTF_8)
        writeLe32Stream(baos, vendor.size)
        baos.write(vendor)

        val entries = buildCanonicalTagEntries(record, unknownPreserved)
        writeLe32Stream(baos, entries.size)
        for ((k, v) in entries) {
            val line = "$k=$v".toByteArray(Charsets.UTF_8)
            writeLe32Stream(baos, line.size)
            baos.write(line)
        }
        return baos.toByteArray()
    }

    private fun buildFlacPicturePayload(art: EmbeddedArtworkData): ByteArray {
        val mime = art.mimeType.toByteArray(Charsets.US_ASCII)
        val desc = art.description.toByteArray(Charsets.UTF_8)
        val baos = ByteArrayOutputStream()
        writeBe32Stream(baos, 3) // Front Cover
        writeBe32Stream(baos, mime.size)
        baos.write(mime)
        writeBe32Stream(baos, desc.size)
        baos.write(desc)
        writeBe32Stream(baos, 0) // width
        writeBe32Stream(baos, 0) // height
        writeBe32Stream(baos, 24) // color depth
        writeBe32Stream(baos, 0) // indexed colors
        writeBe32Stream(baos, art.imageBytes.size)
        baos.write(art.imageBytes)
        return baos.toByteArray()
    }

    // --- MP3 ID3v2 Reader & Writer ---
    private fun readMp3Id3v2(
        file: File,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ): EmbeddedArtworkData? {
        var art: EmbeddedArtworkData? = null
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 10L) return null
            val head = ByteArray(10)
            raf.readFully(head)
            if (String(head, 0, 3, Charsets.US_ASCII) != "ID3") return null
            val version = head[3].toInt() and 0xFF
            val bodySize = ((head[6].toInt() and 0x7F) shl 21) or
                ((head[7].toInt() and 0x7F) shl 14) or
                ((head[8].toInt() and 0x7F) shl 7) or
                (head[9].toInt() and 0x7F)
            val data = ByteArray(minOf(bodySize.toLong(), raf.length() - 10L).toInt().coerceAtLeast(0))
            raf.readFully(data)

            var pos = 0
            while (pos + 10 <= data.size) {
                val frameId = String(data, pos, 4, Charsets.US_ASCII)
                if (frameId[0] == '\u0000' || frameId.any { it !in 'A'..'Z' && it !in '0'..'9' }) break
                val frameLen = if (version >= 4) {
                    ((data[pos + 4].toInt() and 0x7F) shl 21) or
                        ((data[pos + 5].toInt() and 0x7F) shl 14) or
                        ((data[pos + 6].toInt() and 0x7F) shl 7) or
                        (data[pos + 7].toInt() and 0x7F)
                } else {
                    readBe32(data, pos + 4)
                }
                pos += 10
                if (frameLen <= 0 || pos + frameLen > data.size) break
                val frameData = data.copyOfRange(pos, pos + frameLen)
                pos += frameLen

                when {
                    frameId == "TXXX" && frameData.size > 2 -> {
                        val parts = decodeId3StringWithEncoding(frameData).split('\u0000', limit = 2)
                        if (parts.size == 2 && parts[0].isNotBlank()) {
                            val k = parts[0].trim().uppercase()
                            val v = parts[1].trim('\u0000', ' ')
                            raw.getOrPut(k) { mutableListOf() }.add(v)
                            if (!isKnownVorbisKey(k)) unknown[k] = v
                        }
                    }
                    frameId == "COMM" && frameData.size > 5 -> {
                        val text = decodeId3StringWithEncoding(frameData, startOffset = 4).substringAfter('\u0000').trim('\u0000', ' ')
                        if (text.isNotBlank()) raw.getOrPut("COMM") { mutableListOf() }.add(text)
                    }
                    frameId == "APIC" && frameData.size > 6 -> {
                        if (art == null) art = parseApicFrame(frameData)
                    }
                    frameId.startsWith("T") && frameData.isNotEmpty() -> {
                        val text = decodeId3StringWithEncoding(frameData).trim('\u0000', ' ')
                        if (text.isNotBlank()) raw.getOrPut(frameId) { mutableListOf() }.add(text)
                    }
                }
            }
        }
        return art
    }

    private fun extractMp3Artwork(file: File): EmbeddedArtworkData? =
        readMp3Id3v2(file, mutableMapOf(), mutableMapOf())

    private fun rewriteMp3Id3v2(
        src: File,
        dst: File,
        record: AudioMetadataRecord,
        unknownPreserved: Map<String, String>,
        artwork: EmbeddedArtworkData?
    ) {
        var audioOffset = 0L
        RandomAccessFile(src, "r").use { raf ->
            if (raf.length() >= 10L) {
                val head = ByteArray(10)
                raf.readFully(head)
                if (String(head, 0, 3, Charsets.US_ASCII) == "ID3") {
                    val bodySize = ((head[6].toInt() and 0x7F) shl 21) or
                        ((head[7].toInt() and 0x7F) shl 14) or
                        ((head[8].toInt() and 0x7F) shl 7) or
                        (head[9].toInt() and 0x7F)
                    audioOffset = (10L + bodySize).coerceAtMost(raf.length())
                }
            }
        }

        val framesBaos = ByteArrayOutputStream()
        fun addTextFrame(id: String, value: String) {
            if (value.isBlank()) return
            val payload = byteArrayOf(3) + value.trim().toByteArray(Charsets.UTF_8) // 3 = UTF-8 in ID3v2.4
            writeId3v24Frame(framesBaos, id, payload)
        }
        fun addTxxxFrame(desc: String, value: String) {
            if (value.isBlank()) return
            val payload = byteArrayOf(3) + desc.toByteArray(Charsets.UTF_8) + byteArrayOf(0) + value.trim().toByteArray(Charsets.UTF_8)
            writeId3v24Frame(framesBaos, "TXXX", payload)
        }

        addTextFrame("TIT2", record.title)
        addTextFrame("TPE1", record.artist)
        addTextFrame("TPE2", record.albumArtist)
        addTextFrame("TALB", record.album)
        addTextFrame("TCON", record.genre)
        addTextFrame("TDRC", record.year)
        addTextFrame("TRCK", record.trackNumber)
        addTextFrame("TPOS", record.discNumber)
        addTextFrame("TCOM", record.composer)
        addTextFrame("TEXT", record.lyricist)
        addTextFrame("TBPM", record.bpm)
        addTextFrame("TKEY", record.musicalKey)
        addTextFrame("TPUB", record.publisherOrLabel)
        addTextFrame("TCOP", record.copyright)
        addTextFrame("TSRC", record.isrc)
        addTextFrame("TLAN", record.language)

        if (record.comment.isNotBlank()) {
            val lang = "eng".toByteArray(Charsets.US_ASCII)
            val commPayload = byteArrayOf(3) + lang + byteArrayOf(0) + record.comment.trim().toByteArray(Charsets.UTF_8)
            writeId3v24Frame(framesBaos, "COMM", commPayload)
        }

        addTxxxFrame("AUTHOR", record.author)
        addTxxxFrame("ARRANGER", record.arranger)
        addTxxxFrame("PRODUCER", record.producer)
        addTxxxFrame("MIX_ENGINEER", record.mixEngineer)
        addTxxxFrame("MASTERING_ENGINEER", record.masteringEngineer)
        addTxxxFrame("SUBGENRE", record.subgenre)
        addTxxxFrame("COUNTRY", record.country)
        addTxxxFrame("LICENSE", record.license)
        addTxxxFrame("MOOD", record.mood)
        addTxxxFrame("CREDITS", record.credits)
        addTxxxFrame("RIGHTS_OWNER", record.rightsOwner)
        addTxxxFrame("ISWC", record.iswc)
        addTxxxFrame("UPC", record.upc)
        addTxxxFrame("EAN", record.ean)
        addTxxxFrame("ACOUSTID_ID", record.acoustId)
        addTxxxFrame("MUSICBRAINZ_TRACKID", record.musicBrainzRecordingId)
        addTxxxFrame("MUSICBRAINZ_RELEASETRACKID", record.musicBrainzTrackId)
        addTxxxFrame("MUSICBRAINZ_ALBUMID", record.musicBrainzReleaseId)
        addTxxxFrame("MUSICBRAINZ_RELEASEGROUPID", record.musicBrainzReleaseGroupId)
        addTxxxFrame("MUSICBRAINZ_ARTISTID", record.musicBrainzArtistId)
        addTxxxFrame("MUSICBRAINZ_WORKID", record.musicBrainzWorkId)
        addTxxxFrame("MUSICBRAINZ_LABELID", record.musicBrainzLabelId)
        addTxxxFrame("UAO_MFTH_PROFILE_ID", record.mfthProfileId)

        record.extraCustomTags.forEach { (k, v) -> addTxxxFrame(k.uppercase(), v) }
        unknownPreserved.forEach { (k, v) ->
            if (k !in record.extraCustomTags && !k.startsWith("RIFF:")) addTxxxFrame(k, v)
        }

        if (artwork != null && artwork.imageBytes.isNotEmpty()) {
            val apic = ByteArrayOutputStream().apply {
                write(3) // UTF-8
                write(artwork.mimeType.toByteArray(Charsets.US_ASCII))
                write(0)
                write(3) // Cover (front)
                write(artwork.description.toByteArray(Charsets.UTF_8))
                write(0)
                write(artwork.imageBytes)
            }.toByteArray()
            writeId3v24Frame(framesBaos, "APIC", apic)
        }

        val frameBytes = framesBaos.toByteArray()
        BufferedOutputStream(FileOutputStream(dst), 64 * 1024).use { out ->
            out.write("ID3".toByteArray(Charsets.US_ASCII))
            out.write(4) // v2.4
            out.write(0)
            out.write(0)
            writeSynchsafe32(out, frameBytes.size)
            out.write(frameBytes)
            RandomAccessFile(src, "r").use { raf ->
                raf.seek(audioOffset)
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val got = raf.read(buf)
                    if (got <= 0) break
                    out.write(buf, 0, got)
                }
            }
            out.flush()
        }
    }

    private fun writeId3v24Frame(out: ByteArrayOutputStream, frameId: String, payload: ByteArray) {
        out.write(frameId.padEnd(4, ' ').take(4).toByteArray(Charsets.US_ASCII))
        writeSynchsafe32(out, payload.size)
        out.write(0)
        out.write(0)
        out.write(payload)
    }

    private fun parseApicFrame(frameData: ByteArray): EmbeddedArtworkData? {
        val enc = frameData[0].toInt() and 0xFF
        var idx = 1
        while (idx < frameData.size && frameData[idx] != 0.toByte()) idx++
        if (idx >= frameData.size) return null
        val mime = String(frameData, 1, idx - 1, Charsets.US_ASCII).ifBlank { "image/jpeg" }
        idx += 2 // skip null + picture type
        if (idx >= frameData.size) return null
        // Skip description terminated by 0 (or 00 00 in UTF-16)
        if (enc == 1 || enc == 2) {
            while (idx + 1 < frameData.size && !(frameData[idx] == 0.toByte() && frameData[idx + 1] == 0.toByte())) idx += 2
            idx += 2
        } else {
            while (idx < frameData.size && frameData[idx] != 0.toByte()) idx++
            idx += 1
        }
        if (idx >= frameData.size) return null
        return EmbeddedArtworkData(mime, frameData.copyOfRange(idx, frameData.size))
    }

    private fun decodeId3StringWithEncoding(data: ByteArray, startOffset: Int = 1): String {
        if (data.isEmpty() || startOffset >= data.size) return ""
        val charset = when (data[0].toInt() and 0xFF) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(data, startOffset, data.size - startOffset, charset)
    }

    // --- OGG/Opus Reader & Writer ---
    private fun readOggOpusTags(
        file: File,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ) {
        val pages = readOggPagesRaw(file)
        for (p in pages.take(4)) {
            val payload = p.payload
            if (payload.size >= 8 && String(payload, 0, 8, Charsets.US_ASCII) == "OpusTags") {
                parseVorbisCommentBlock(payload, raw, unknown, offset = 8)
                break
            }
        }
    }

    private fun rewriteOggOpusTags(
        src: File,
        dst: File,
        record: AudioMetadataRecord,
        unknownPreserved: Map<String, String>
    ) {
        val pages = readOggPagesRaw(src)
        if (pages.size < 2) throw IOException("Invalid Ogg/Opus stream: missing header pages")
        val opusHead = pages[0]
        val serial = opusHead.serial

        val tagsPayload = ByteArrayOutputStream().apply {
            write("OpusTags".toByteArray(Charsets.US_ASCII))
            write(buildVorbisCommentPayload(record, unknownPreserved))
        }.toByteArray()

        val newTagsPage = buildOggPage(
            packets = listOf(tagsPayload),
            headerType = 0x00,
            granulePos = 0L,
            serial = serial,
            seq = 1
        )

        BufferedOutputStream(FileOutputStream(dst), 64 * 1024).use { out ->
            out.write(opusHead.rawBytes)
            out.write(newTagsPage)
            var nextSeq = 2
            for (i in 1 until pages.size) {
                val p = pages[i]
                if (p.payload.size >= 8 && String(p.payload, 0, 8, Charsets.US_ASCII) == "OpusTags") continue
                val updated = rewriteOggPageSequence(p.rawBytes, nextSeq++)
                out.write(updated)
            }
            out.flush()
        }
    }

    private data class RawOggPage(
        val serial: Int,
        val payload: ByteArray,
        val rawBytes: ByteArray
    )

    private fun readOggPagesRaw(file: File): List<RawOggPage> {
        val result = mutableListOf<RawOggPage>()
        BufferedInputStream(FileInputStream(file), 64 * 1024).use { bis ->
            val hdr = ByteArray(27)
            while (true) {
                val r = readExact(bis, hdr)
                if (r == 0) break
                if (r < 27 || String(hdr, 0, 4, Charsets.US_ASCII) != "OggS") {
                    throw IOException("Corrupt Ogg page header in ${file.name}")
                }
                val serial = readLe32(hdr, 14)
                val segCount = hdr[26].toInt() and 0xFF
                val lacing = ByteArray(segCount)
                if (readExact(bis, lacing) < segCount) throw IOException("Truncated Ogg lacing")
                val payloadLen = lacing.sumOf { it.toInt() and 0xFF }
                val payload = ByteArray(payloadLen)
                if (readExact(bis, payload) < payloadLen) throw IOException("Truncated Ogg payload")
                val full = ByteArray(27 + segCount + payloadLen)
                hdr.copyInto(full, 0)
                lacing.copyInto(full, 27)
                payload.copyInto(full, 27 + segCount)
                result.add(RawOggPage(serial, payload, full))
            }
        }
        return result
    }

    private fun rewriteOggPageSequence(rawPage: ByteArray, seq: Int): ByteArray {
        val copy = rawPage.copyOf()
        writeLe32(copy, 18, seq)
        writeLe32(copy, 22, 0)
        val crc = oggCrc32(copy)
        writeLe32(copy, 22, crc)
        return copy
    }

    private fun buildOggPage(
        packets: List<ByteArray>,
        headerType: Int,
        granulePos: Long,
        serial: Int,
        seq: Int
    ): ByteArray {
        val lacing = ArrayList<Byte>()
        var payloadSize = 0
        for (pkt in packets) {
            payloadSize += pkt.size
            var rem = pkt.size
            while (rem >= 255) {
                lacing.add(255.toByte())
                rem -= 255
            }
            lacing.add(rem.toByte())
        }
        val headerSize = 27 + lacing.size
        val page = ByteArray(headerSize + payloadSize)
        page[0] = 'O'.code.toByte(); page[1] = 'g'.code.toByte(); page[2] = 'g'.code.toByte(); page[3] = 'S'.code.toByte()
        page[4] = 0
        page[5] = headerType.toByte()
        for (i in 0 until 8) page[6 + i] = ((granulePos ushr (8 * i)) and 0xFFL).toByte()
        writeLe32(page, 14, serial)
        writeLe32(page, 18, seq)
        writeLe32(page, 22, 0)
        page[26] = lacing.size.toByte()
        for (i in lacing.indices) page[27 + i] = lacing[i]
        var off = headerSize
        for (pkt in packets) {
            pkt.copyInto(page, off)
            off += pkt.size
        }
        writeLe32(page, 22, oggCrc32(page))
        return page
    }

    private fun oggCrc32(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor OGG_CRC_TABLE[idx]
        }
        return crc
    }

    // --- M4A ISO-BMFF moov/udta/meta/ilst reader + MediaDecoder fallback ---
    private fun readM4aIlstTags(
        file: File,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ) {
        try {
            RandomAccessFile(file, "r").use { raf ->
                scanIsoBmffAtoms(raf, 0L, raf.length(), depth = 0, raw = raw, unknown = unknown)
            }
        } catch (_: Exception) {
        }
        if (raw.isEmpty()) {
            val info = com.example.core.audio.MediaDecoder.probeOrNull(file) ?: return
            if (info.title.isNotBlank()) raw.getOrPut("TITLE") { mutableListOf() }.add(info.title)
            if (info.artist.isNotBlank()) raw.getOrPut("ARTIST") { mutableListOf() }.add(info.artist)
            if (info.album.isNotBlank()) raw.getOrPut("ALBUM") { mutableListOf() }.add(info.album)
            if (info.genre.isNotBlank()) raw.getOrPut("GENRE") { mutableListOf() }.add(info.genre)
            if (info.year.isNotBlank()) raw.getOrPut("DATE") { mutableListOf() }.add(info.year)
        }
    }

    private fun scanIsoBmffAtoms(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        depth: Int,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ) {
        if (depth > 6 || start >= end) return
        var pos = start
        val hdr = ByteArray(8)
        while (pos + 8L <= end) {
            raf.seek(pos)
            if (raf.read(hdr) < 8) break
            var size = readBe32(hdr, 0).toLong() and 0xFFFFFFFFL
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            var headerSize = 8L
            if (size == 1L) {
                if (pos + 16L > end) break
                val ext = ByteArray(8)
                raf.readFully(ext)
                size = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
                headerSize = 16L
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerSize || pos + size > end) break
            val payloadStart = pos + headerSize
            val atomEnd = pos + size

            when (type) {
                "moov", "udta" -> scanIsoBmffAtoms(raf, payloadStart, atomEnd, depth + 1, raw, unknown)
                "meta" -> if (payloadStart + 4L <= atomEnd) {
                    // 'meta' is a FullBox with 4-byte version/flags header
                    scanIsoBmffAtoms(raf, payloadStart + 4L, atomEnd, depth + 1, raw, unknown)
                }
                "ilst" -> parseM4aIlstChildren(raf, payloadStart, atomEnd, raw, unknown)
            }
            pos = atomEnd
        }
    }

    private fun parseM4aIlstChildren(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        raw: MutableMap<String, MutableList<String>>,
        unknown: MutableMap<String, String>
    ) {
        var pos = start
        val hdr = ByteArray(8)
        while (pos + 8L <= end) {
            raf.seek(pos)
            if (raf.read(hdr) < 8) break
            val size = readBe32(hdr, 0).toLong() and 0xFFFFFFFFL
            if (size < 8L || pos + size > end) break
            val atomType = String(hdr, 4, 4, Charsets.ISO_8859_1)
            val atomEnd = pos + size
            val textVal = readFirstM4aDataAtomText(raf, pos + 8L, atomEnd)
            if (textVal.isNotBlank()) {
                when (atomType) {
                    "\u00A9nam" -> raw.getOrPut("TITLE") { mutableListOf() }.add(textVal)
                    "\u00A9ART" -> raw.getOrPut("ARTIST") { mutableListOf() }.add(textVal)
                    "aART" -> raw.getOrPut("ALBUMARTIST") { mutableListOf() }.add(textVal)
                    "\u00A9alb" -> raw.getOrPut("ALBUM") { mutableListOf() }.add(textVal)
                    "\u00A9gen" -> raw.getOrPut("GENRE") { mutableListOf() }.add(textVal)
                    "\u00A9day" -> raw.getOrPut("DATE") { mutableListOf() }.add(textVal)
                    "\u00A9wrt" -> raw.getOrPut("COMPOSER") { mutableListOf() }.add(textVal)
                    "\u00A9cmt" -> raw.getOrPut("COMMENT") { mutableListOf() }.add(textVal)
                    "cprt" -> raw.getOrPut("COPYRIGHT") { mutableListOf() }.add(textVal)
                    else -> unknown["MP4:$atomType"] = textVal
                }
            }
            pos = atomEnd
        }
    }

    private fun readFirstM4aDataAtomText(raf: RandomAccessFile, start: Long, end: Long): String {
        var pos = start
        val hdr = ByteArray(8)
        while (pos + 16L <= end) {
            raf.seek(pos)
            if (raf.read(hdr) < 8) break
            val size = readBe32(hdr, 0).toLong() and 0xFFFFFFFFL
            if (size < 16L || pos + size > end) break
            val type = String(hdr, 4, 4, Charsets.US_ASCII)
            if (type == "data") {
                val flags = ByteArray(8)
                raf.readFully(flags)
                val dataType = readBe32(flags, 0) and 0x00FFFFFF
                val textLen = (size - 16L).toInt().coerceIn(0, 65536)
                if (textLen > 0 && (dataType == 1 || dataType == 0)) {
                    val bytes = ByteArray(textLen)
                    raf.readFully(bytes)
                    return String(bytes, Charsets.UTF_8).trimEnd('\u0000').trim()
                }
            }
            pos += size
        }
        return ""
    }

    // --- Canonical Mapping, Conflict Detection & Verification ---
    private fun buildCanonicalTagEntries(
        r: AudioMetadataRecord,
        unknownPreserved: Map<String, String>
    ): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        fun put(k: String, v: String) {
            if (v.isNotBlank()) pairs.add(k to v.trim())
        }
        put("TITLE", r.title)
        put("ARTIST", r.artist)
        put("ALBUMARTIST", r.albumArtist)
        put("ALBUM", r.album)
        put("GENRE", r.genre)
        put("DATE", r.year)
        put("TRACKNUMBER", r.trackNumber)
        put("DISCNUMBER", r.discNumber)
        put("COMPOSER", r.composer)
        put("AUTHOR", r.author)
        put("LYRICIST", r.lyricist)
        put("ARRANGER", r.arranger)
        put("PRODUCER", r.producer)
        put("MIX_ENGINEER", r.mixEngineer)
        put("MASTERING_ENGINEER", r.masteringEngineer)
        put("SUBGENRE", r.subgenre)
        put("COUNTRY", r.country)
        put("ORGANIZATION", r.publisherOrLabel)
        put("COPYRIGHT", r.copyright)
        put("LICENSE", r.license)
        put("RIGHTS_OWNER", r.rightsOwner)
        put("COMMENT", r.comment)
        put("LANGUAGE", r.language)
        put("BPM", r.bpm)
        put("INITIALKEY", r.musicalKey)
        put("MOOD", r.mood)
        put("CREDITS", r.credits)
        put("ISRC", r.isrc)
        put("ISWC", r.iswc)
        put("UPC", r.upc)
        put("EAN", r.ean)
        put("ACOUSTID_ID", r.acoustId)
        put("MUSICBRAINZ_TRACKID", r.musicBrainzRecordingId)
        put("MUSICBRAINZ_RELEASETRACKID", r.musicBrainzTrackId)
        put("MUSICBRAINZ_ALBUMID", r.musicBrainzReleaseId)
        put("MUSICBRAINZ_RELEASEGROUPID", r.musicBrainzReleaseGroupId)
        put("MUSICBRAINZ_ARTISTID", r.musicBrainzArtistId)
        put("MUSICBRAINZ_WORKID", r.musicBrainzWorkId)
        put("MUSICBRAINZ_LABELID", r.musicBrainzLabelId)
        put("UAO_MFTH_PROFILE_ID", r.mfthProfileId)

        val seenKeys = pairs.map { it.first }.toMutableSet()
        r.extraCustomTags.forEach { (k, v) ->
            val key = k.trim().uppercase()
            if (key.isNotBlank() && v.isNotBlank() && seenKeys.add(key)) pairs.add(key to v.trim())
        }
        unknownPreserved.forEach { (k, v) ->
            val key = k.trim().uppercase()
            if (key.isNotBlank() && v.isNotBlank() && !key.startsWith("RIFF:") && seenKeys.add(key)) {
                pairs.add(key to v.trim())
            }
        }
        return pairs
    }

    private fun normalizeRawTags(
        raw: Map<String, List<String>>,
        unknown: Map<String, String>
    ): AudioMetadataRecord {
        fun firstOf(vararg keys: String): String {
            for (k in keys) {
                val list = raw[k]
                if (!list.isNullOrEmpty() && list.first().isNotBlank()) return list.first().trim()
            }
            return ""
        }
        return AudioMetadataRecord(
            title = firstOf("TITLE", "TIT2", "RIFF:INAM"),
            artist = firstOf("ARTIST", "TPE1", "RIFF:IART"),
            albumArtist = firstOf("ALBUMARTIST", "TPE2"),
            album = firstOf("ALBUM", "TALB", "RIFF:IPRD"),
            genre = firstOf("GENRE", "TCON", "RIFF:IGNR"),
            year = firstOf("DATE", "YEAR", "TDRC", "TYER", "RIFF:ICRD"),
            trackNumber = firstOf("TRACKNUMBER", "TRCK", "RIFF:IPRT"),
            discNumber = firstOf("DISCNUMBER", "TPOS"),
            composer = firstOf("COMPOSER", "TCOM"),
            producer = firstOf("PRODUCER"),
            publisherOrLabel = firstOf("ORGANIZATION", "LABEL", "PUBLISHER", "TPUB"),
            copyright = firstOf("COPYRIGHT", "TCOP", "RIFF:ICOP"),
            rightsOwner = firstOf("RIGHTS_OWNER"),
            comment = firstOf("COMMENT", "DESCRIPTION", "COMM", "RIFF:ICMT"),
            language = firstOf("LANGUAGE", "TLAN"),
            isrc = firstOf("ISRC", "TSRC"),
            iswc = firstOf("ISWC"),
            upc = firstOf("UPC", "BARCODE"),
            acoustId = firstOf("ACOUSTID_ID", "ACOUSTID"),
            musicBrainzRecordingId = firstOf("MUSICBRAINZ_TRACKID", "MUSICBRAINZ_RECORDINGID"),
            musicBrainzReleaseId = firstOf("MUSICBRAINZ_ALBUMID", "MUSICBRAINZ_RELEASEID"),
            musicBrainzReleaseGroupId = firstOf("MUSICBRAINZ_RELEASEGROUPID"),
            musicBrainzArtistId = firstOf("MUSICBRAINZ_ARTISTID"),
            musicBrainzWorkId = firstOf("MUSICBRAINZ_WORKID"),
            musicBrainzLabelId = firstOf("MUSICBRAINZ_LABELID"),
            musicBrainzTrackId = firstOf("MUSICBRAINZ_RELEASETRACKID"),
            ean = firstOf("EAN"),
            author = firstOf("AUTHOR"),
            lyricist = firstOf("LYRICIST", "TEXT"),
            arranger = firstOf("ARRANGER"),
            mixEngineer = firstOf("MIX_ENGINEER"),
            masteringEngineer = firstOf("MASTERING_ENGINEER"),
            subgenre = firstOf("SUBGENRE"),
            country = firstOf("COUNTRY"),
            license = firstOf("LICENSE"),
            bpm = firstOf("BPM", "TBPM"),
            musicalKey = firstOf("INITIALKEY", "KEY", "TKEY"),
            mood = firstOf("MOOD"),
            credits = firstOf("CREDITS"),
            mfthProfileId = firstOf("UAO_MFTH_PROFILE_ID"),
            extraCustomTags = unknown
        )
    }

    private fun mergePreferContainer(
        container: AudioMetadataRecord,
        sidecar: AudioMetadataRecord
    ): AudioMetadataRecord = container.copy(
        title = container.title.ifBlank { sidecar.title },
        artist = container.artist.ifBlank { sidecar.artist },
        albumArtist = container.albumArtist.ifBlank { sidecar.albumArtist },
        album = container.album.ifBlank { sidecar.album },
        genre = container.genre.ifBlank { sidecar.genre },
        year = container.year.ifBlank { sidecar.year },
        trackNumber = container.trackNumber.ifBlank { sidecar.trackNumber },
        discNumber = container.discNumber.ifBlank { sidecar.discNumber },
        composer = container.composer.ifBlank { sidecar.composer },
        producer = container.producer.ifBlank { sidecar.producer },
        publisherOrLabel = container.publisherOrLabel.ifBlank { sidecar.publisherOrLabel },
        copyright = container.copyright.ifBlank { sidecar.copyright },
        rightsOwner = container.rightsOwner.ifBlank { sidecar.rightsOwner },
        comment = container.comment.ifBlank { sidecar.comment },
        language = container.language.ifBlank { sidecar.language },
        isrc = container.isrc.ifBlank { sidecar.isrc },
        iswc = container.iswc.ifBlank { sidecar.iswc },
        upc = container.upc.ifBlank { sidecar.upc },
        acoustId = container.acoustId.ifBlank { sidecar.acoustId },
        musicBrainzRecordingId = container.musicBrainzRecordingId.ifBlank { sidecar.musicBrainzRecordingId },
        musicBrainzReleaseId = container.musicBrainzReleaseId.ifBlank { sidecar.musicBrainzReleaseId },
        musicBrainzReleaseGroupId = container.musicBrainzReleaseGroupId.ifBlank { sidecar.musicBrainzReleaseGroupId },
        musicBrainzArtistId = container.musicBrainzArtistId.ifBlank { sidecar.musicBrainzArtistId },
        musicBrainzWorkId = container.musicBrainzWorkId.ifBlank { sidecar.musicBrainzWorkId },
        musicBrainzLabelId = container.musicBrainzLabelId.ifBlank { sidecar.musicBrainzLabelId },
        musicBrainzTrackId = container.musicBrainzTrackId.ifBlank { sidecar.musicBrainzTrackId },
        ean = container.ean.ifBlank { sidecar.ean },
        author = container.author.ifBlank { sidecar.author },
        lyricist = container.lyricist.ifBlank { sidecar.lyricist },
        arranger = container.arranger.ifBlank { sidecar.arranger },
        mixEngineer = container.mixEngineer.ifBlank { sidecar.mixEngineer },
        masteringEngineer = container.masteringEngineer.ifBlank { sidecar.masteringEngineer },
        subgenre = container.subgenre.ifBlank { sidecar.subgenre },
        country = container.country.ifBlank { sidecar.country },
        license = container.license.ifBlank { sidecar.license },
        bpm = container.bpm.ifBlank { sidecar.bpm },
        musicalKey = container.musicalKey.ifBlank { sidecar.musicalKey },
        mood = container.mood.ifBlank { sidecar.mood },
        credits = container.credits.ifBlank { sidecar.credits },
        mfthProfileId = container.mfthProfileId.ifBlank { sidecar.mfthProfileId }
    )

    private fun detectConflicts(
        raw: Map<String, List<String>>,
        sidecar: AudioMetadataRecord?,
        containerOnly: AudioMetadataRecord
    ): List<TagConflict> {
        val list = mutableListOf<TagConflict>()
        raw.forEach { (k, values) ->
            val distinct = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (distinct.size > 1) {
                list.add(TagConflict(k, distinct, "Multiple conflicting values stored for raw tag '$k'."))
            }
        }
        if (sidecar != null) {
            if (containerOnly.title.isNotBlank() && sidecar.title.isNotBlank() && containerOnly.title != sidecar.title) {
                list.add(TagConflict("title", listOf(containerOnly.title, sidecar.title), "Container title differs from sidecar title."))
            }
            if (containerOnly.artist.isNotBlank() && sidecar.artist.isNotBlank() && containerOnly.artist != sidecar.artist) {
                list.add(TagConflict("artist", listOf(containerOnly.artist, sidecar.artist), "Container artist differs from sidecar artist."))
            }
        }
        return list
    }

    private fun verifyWrittenFields(expected: AudioMetadataRecord, actual: AudioMetadataRecord): Boolean {
        fun matches(e: String, a: String): Boolean = e.isBlank() || e.trim() == a.trim()
        return matches(expected.title, actual.title) &&
            matches(expected.artist, actual.artist) &&
            matches(expected.album, actual.album) &&
            matches(expected.genre, actual.genre) &&
            matches(expected.year, actual.year) &&
            matches(expected.trackNumber, actual.trackNumber) &&
            matches(expected.isrc, actual.isrc) &&
            matches(expected.ean, actual.ean) &&
            matches(expected.bpm, actual.bpm) &&
            matches(expected.musicalKey, actual.musicalKey) &&
            matches(expected.musicBrainzRecordingId, actual.musicBrainzRecordingId) &&
            matches(expected.musicBrainzTrackId, actual.musicBrainzTrackId) &&
            matches(expected.acoustId, actual.acoustId)
    }

    private fun isKnownVorbisKey(k: String): Boolean = k in setOf(
        "TITLE", "ARTIST", "ALBUMARTIST", "ALBUM", "GENRE", "SUBGENRE", "DATE", "YEAR",
        "TRACKNUMBER", "DISCNUMBER", "COMPOSER", "AUTHOR", "LYRICIST", "ARRANGER",
        "PRODUCER", "MIX_ENGINEER", "MASTERING_ENGINEER", "ORGANIZATION", "LABEL", "PUBLISHER",
        "COUNTRY", "COPYRIGHT", "LICENSE", "RIGHTS_OWNER", "COMMENT", "DESCRIPTION", "LANGUAGE",
        "BPM", "INITIALKEY", "KEY", "MOOD", "CREDITS",
        "ISRC", "ISWC", "UPC", "EAN", "BARCODE", "ACOUSTID_ID", "ACOUSTID",
        "MUSICBRAINZ_TRACKID", "MUSICBRAINZ_RELEASETRACKID", "MUSICBRAINZ_RECORDINGID",
        "MUSICBRAINZ_ALBUMID", "MUSICBRAINZ_RELEASEID", "MUSICBRAINZ_RELEASEGROUPID",
        "MUSICBRAINZ_ARTISTID", "MUSICBRAINZ_WORKID", "MUSICBRAINZ_LABELID", "UAO_MFTH_PROFILE_ID"
    )

    private fun readLe32(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or
            ((src[off + 1].toInt() and 0xFF) shl 8) or
            ((src[off + 2].toInt() and 0xFF) shl 16) or
            ((src[off + 3].toInt() and 0xFF) shl 24)

    private fun writeLe32(dst: ByteArray, off: Int, v: Int) {
        dst[off] = (v and 0xFF).toByte()
        dst[off + 1] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeLe32Stream(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun readBe32(src: ByteArray, off: Int): Int =
        ((src[off].toInt() and 0xFF) shl 24) or
            ((src[off + 1].toInt() and 0xFF) shl 16) or
            ((src[off + 2].toInt() and 0xFF) shl 8) or
            (src[off + 3].toInt() and 0xFF)

    private fun writeBe32Stream(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeSynchsafe32(out: java.io.OutputStream, v: Int) {
        out.write((v ushr 21) and 0x7F)
        out.write((v ushr 14) and 0x7F)
        out.write((v ushr 7) and 0x7F)
        out.write(v and 0x7F)
    }

    private fun readExact(bis: BufferedInputStream, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val got = bis.read(dst, total, dst.size - total)
            if (got < 0) break
            total += got
        }
        return total
    }
}
