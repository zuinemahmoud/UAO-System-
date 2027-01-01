package com.example.data

import android.net.Uri
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.*
import com.example.core.models.*
import com.example.core.qa.AudioQualityVerifier
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.data.db.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Single source of truth coordinating Room persistence, UAO-DATA sandboxed storage,
 * and the pure-Kotlin streaming DSP audio engine.
 */
class UaoRepository(
    private val db: UaoDatabase,
    val storage: UaoStorageManager
) {
    val tracksFlow: Flow<List<AudioTrackItem>> = db.audioTrackDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val reportsFlow: Flow<List<OperationReportEntity>> = db.reportDao().observeAll()
    val presetsFlow: Flow<List<PresetEntity>> = db.presetDao().observeAll()
    val playlistsFlow: Flow<List<PlaylistEntity>> = db.playlistDao().observePlaylists()
    val watchedFoldersFlow: Flow<List<WatchedFolderEntity>> = db.watchedFolderDao().observeAll()
    val artistProfilesFlow: Flow<List<ArtistProfile>> = db.artistProfileDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }
    val fingerprintHistoryFlow: Flow<List<FingerprintHistoryEntity>> = db.fingerprintHistoryDao().observeAll()
    val v7AuditReportsFlow: Flow<List<V7AuditReportEntity>> = db.v7AuditReportDao().observeAll()

    suspend fun seedDefaultPresetsIfEmpty() = withContext(Dispatchers.IO) {
        ensureCuratedPresetsSeeded()
    }

    suspend fun ensureCuratedPresetsSeeded(): Int = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existingKeys = db.presetDao().getAllOnce()
            .map { it.name.trim().lowercase() to it.moduleId.trim().lowercase() }
            .toSet()
        val missing = builtInPresetsCatalog(now).filter { candidate ->
            (candidate.name.trim().lowercase() to candidate.moduleId.trim().lowercase()) !in existingKeys
        }
        if (missing.isNotEmpty()) {
            db.presetDao().insertAll(missing)
        }
        missing.size
    }

    private fun builtInPresetsCatalog(now: Long): List<PresetEntity> = listOf(
        PresetEntity(
            name = "UAO-V9 Balanced (-14 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Streaming-ready dynamic balance with gentle air shelf and -1.0 dBTP ceiling.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -14.0); put("ceilingDbtp", -1.0); put("highPassHz", 28.0)
                put("lowShelfDb", 0.8); put("lowMidDipDb", -0.7); put("presenceDb", 0.9)
                put("airShelfDb", 1.1); put("compThresholdDb", -16.0); put("compRatio", 2.5); put("stereoWidth", 1.08)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "UAO-V9 Broadcast (-16 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Conservative headroom for podcast, video, and broadcast loudness targets.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -16.0); put("ceilingDbtp", -1.5); put("highPassHz", 40.0)
                put("lowShelfDb", 0.2); put("lowMidDipDb", -1.0); put("presenceDb", 1.4)
                put("airShelfDb", 0.6); put("compThresholdDb", -18.0); put("compRatio", 2.8); put("stereoWidth", 1.0)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "UAO-V9 Loud Club (-10.5 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Higher density and punch for electronic masters with strict -0.8 dBTP guard.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -10.5); put("ceilingDbtp", -0.8); put("highPassHz", 30.0)
                put("lowShelfDb", 1.4); put("lowMidDipDb", -0.8); put("presenceDb", 1.0)
                put("airShelfDb", 1.3); put("compThresholdDb", -14.0); put("compRatio", 3.2); put("stereoWidth", 1.14)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Gentle Vinyl & Voice Clean",
            moduleId = ModuleType.CLEANING.id,
            description = "DC removal, 35 Hz HPF, moderate click repair, and transparent noise gate.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 35.0)
                put("clickRepairEnabled", true); put("clickSensitivity", 0.65); put("noiseGateEnabled", false)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Studio WAV 24-bit / 48 kHz",
            moduleId = ModuleType.EXPORT.id,
            description = "Lossless archival master export verified after write.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.WAV_24.name); put("sampleRate", 48000); put("channels", 2)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Hip-Hop / Trap Sub (-10 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Anchored mono sub below 135 Hz, punchy limiter & crisp highs.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -10.0); put("ceilingDbtp", -0.8); put("highPassHz", 26.0)
                put("lowShelfDb", 1.6); put("lowMidDipDb", -1.0); put("presenceDb", 0.9)
                put("airShelfDb", 1.4); put("compThresholdDb", -14.5); put("compRatio", 3.0); put("stereoWidth", 1.10)
                put("monoMakerHz", 135.0); put("saturationDrive", 0.24); put("softClipEnabled", true)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Acoustic Intimate (-16 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Gentle dynamics preserving acoustic resonance and stereo air.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -16.0); put("ceilingDbtp", -1.2); put("highPassHz", 28.0)
                put("lowShelfDb", 0.4); put("lowMidDipDb", -0.6); put("presenceDb", 0.7)
                put("airShelfDb", 1.3); put("compThresholdDb", -19.0); put("compRatio", 1.8); put("stereoWidth", 1.08)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Lo-Fi Warm Tape (-14.5 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Cozy analog warmth with softened top end and subtle saturation.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -14.5); put("ceilingDbtp", -1.2); put("highPassHz", 32.0)
                put("lowShelfDb", 1.8); put("lowMidDipDb", 0.0); put("presenceDb", -0.4)
                put("airShelfDb", -1.5); put("compThresholdDb", -18.0); put("compRatio", 2.4); put("stereoWidth", 1.0)
                put("saturationDrive", 0.34)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Classical Pure (-20 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Wide dynamic range preservation for orchestral & acoustic masters.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -20.0); put("ceilingDbtp", -1.5); put("highPassHz", 18.0)
                put("lowShelfDb", 0.0); put("lowMidDipDb", 0.0); put("presenceDb", 0.0)
                put("airShelfDb", 0.5); put("compThresholdDb", -12.0); put("compRatio", 1.3); put("stereoWidth", 1.04)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Vocals Crisp Modern (-14 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Clarté vocale ciblée, contrôle de sibilance et grave centré mono.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -14.0); put("ceilingDbtp", -1.0); put("highPassHz", 36.0)
                put("lowShelfDb", 0.2); put("lowMidDipDb", -1.2); put("presenceDb", 1.8)
                put("airShelfDb", 1.4); put("compThresholdDb", -17.0); put("compRatio", 2.7); put("stereoWidth", 1.06)
                put("monoMakerHz", 100.0); put("deEsserAmount", 0.42); put("saturationDrive", 0.16)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Podcast / Voix Broadcast (-16 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Voix parlée homogène, anti-sibilance renforcée et marge -1.5 dBTP.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -16.0); put("ceilingDbtp", -1.5); put("highPassHz", 55.0)
                put("lowShelfDb", -0.4); put("lowMidDipDb", -1.3); put("presenceDb", 1.7)
                put("airShelfDb", 0.8); put("compThresholdDb", -18.5); put("compRatio", 3.0); put("stereoWidth", 0.96)
                put("monoMakerHz", 140.0); put("deEsserAmount", 0.48); put("saturationDrive", 0.08)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Afro / Synth Pop Wide (-12 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Assise rythmique chaude, largeur stéréo aérée et air soyeux.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -12.0); put("ceilingDbtp", -0.9); put("highPassHz", 28.0)
                put("lowShelfDb", 1.2); put("lowMidDipDb", -0.9); put("presenceDb", 1.1)
                put("airShelfDb", 1.5); put("compThresholdDb", -15.5); put("compRatio", 2.8); put("stereoWidth", 1.15)
                put("sideAirDb", 0.9); put("monoMakerHz", 115.0); put("saturationDrive", 0.20)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "EDM Festival Punch (-9.5 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Impact maximal club/festival avec soft-clipping calibré à -0.8 dBTP.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -9.5); put("ceilingDbtp", -0.8); put("highPassHz", 30.0)
                put("lowShelfDb", 1.5); put("lowMidDipDb", -1.1); put("presenceDb", 1.2)
                put("airShelfDb", 1.6); put("compThresholdDb", -13.5); put("compRatio", 3.4); put("stereoWidth", 1.16)
                put("monoMakerHz", 125.0); put("saturationDrive", 0.28); put("softClipEnabled", true)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "De-Hum EU 50 Hz + DC Fix",
            moduleId = ModuleType.CLEANING.id,
            description = "Removes 50 Hz European mains hum, DC offset and sub-rumble.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 32.0)
                put("deHumEnabled", true); put("deHumHz", 50); put("clickRepairEnabled", false)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "De-Hum US 60 Hz + De-Click",
            moduleId = ModuleType.CLEANING.id,
            description = "Removes 60 Hz North American hum, impulse clicks & DC offset.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 36.0)
                put("deHumEnabled", true); put("deHumHz", 60); put("clickRepairEnabled", true); put("clickSensitivity", 0.7)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Podcast Clean & Gate",
            moduleId = ModuleType.CLEANING.id,
            description = "High-pass 55 Hz, de-clip rescue & transparent pause gate.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 55.0)
                put("deClipEnabled", true); put("clickRepairEnabled", true); put("clickSensitivity", 0.6)
                put("noiseGateEnabled", true)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "De-Sibilance + Warm Clean",
            moduleId = ModuleType.CLEANING.id,
            description = "Réparation douce des crêtes, coupe-bas 42 Hz et suppression des clics vocaux.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 42.0)
                put("deClipEnabled", true); put("clickRepairEnabled", true); put("clickSensitivity", 0.55)
                put("noiseGateEnabled", false)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Anti-Prominence Spectrale",
            moduleId = ModuleType.CLEANING.id,
            description = "Atténuation STFT 1024-pt des résonances étroites, pics agressifs et sifflements.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 30.0)
                put("deClipEnabled", false); put("clickRepairEnabled", true); put("clickSensitivity", 0.55)
                put("noiseGateEnabled", false)
                put("spectralProminenceEnabled", true)
                put("spectralProminenceStrength", 0.68)
                put("spectralProminenceThresholdDb", 6.0)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "FLAC 24-bit Archive",
            moduleId = ModuleType.EXPORT.id,
            description = "Lossless RFC 9639 FLAC compression keeping studio resolution.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.FLAC.name); put("sampleRate", 48000); put("channels", 2)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Studio Archival WAV 24-bit / 96 kHz",
            moduleId = ModuleType.EXPORT.id,
            description = "Master haute résolution non compressé pour archivage et gravure.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.WAV_24.name); put("sampleRate", 96000); put("channels", 2)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Streaming & Réseaux AAC 256k",
            moduleId = ModuleType.EXPORT.id,
            description = "Export M4A AAC-LC 48 kHz optimisé pour lecture mobile et partage social.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.AAC_M4A.name); put("sampleRate", 48000); put("channels", 2); put("bitrateKbps", 256)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "MP3 320 kbps Universal",
            moduleId = ModuleType.EXPORT.id,
            description = "Wide compatibility high-bitrate MP3 export (Jump3r offline).",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.MP3.name); put("sampleRate", 44100); put("channels", 2); put("bitrateKbps", 320)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Vinyl Warm Analog (-13 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Gentle harmonic warmth, soft glue compression, and rounded top end for analog-style masters.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -13.0); put("ceilingDbtp", -1.0); put("highPassHz", 26.0)
                put("lowShelfDb", 1.1); put("lowMidDipDb", -0.4); put("presenceDb", 0.5)
                put("airShelfDb", 0.3); put("compThresholdDb", -15.5); put("compRatio", 2.1)
                put("saturationDrive", 0.18); put("stereoWidth", 1.04)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Lo-Fi Chill Tape (-15 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Intimate dynamics, subtle tape saturation, and cozy midrange for lo-fi and beat tapes.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -15.0); put("ceilingDbtp", -1.2); put("highPassHz", 32.0)
                put("lowShelfDb", 1.5); put("lowMidDipDb", -0.3); put("presenceDb", -0.6)
                put("airShelfDb", -1.4); put("compThresholdDb", -18.0); put("compRatio", 2.4)
                put("saturationDrive", 0.28); put("stereoWidth", 0.98)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "De-Hum US 60 Hz + Clarity",
            moduleId = ModuleType.CLEANING.id,
            description = "Targets 60 Hz North American mains hum with DC offset removal and gentle sub-rumble HPF.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 42.0)
                put("deHumEnabled", true); put("deHumHz", 60); put("clickRepairEnabled", true)
                put("clickSensitivity", 0.55); put("noiseGateEnabled", false)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Acoustic / Jazz Natural (-15.5 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Dynamique naturelle préservée, léger creux bas-médiums et air doux pour jazz/acoustique.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -15.5); put("ceilingDbtp", -1.2); put("highPassHz", 24.0)
                put("lowShelfDb", 0.3); put("lowMidDipDb", -0.5); put("presenceDb", 0.6)
                put("airShelfDb", 1.0); put("compThresholdDb", -18.5); put("compRatio", 1.7)
                put("stereoWidth", 1.05); put("saturationDrive", 0.08)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "R&B / Soul Silky (-12.5 LUFS)",
            moduleId = ModuleType.MASTER.id,
            description = "Grave chaud et centré, de-esser soyeux et largeur stéréo subtile pour voix soul/R&B.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -12.5); put("ceilingDbtp", -1.0); put("highPassHz", 28.0)
                put("lowShelfDb", 1.2); put("lowMidDipDb", -0.8); put("presenceDb", 0.9)
                put("airShelfDb", 1.2); put("compThresholdDb", -16.0); put("compRatio", 2.4)
                put("stereoWidth", 1.12); put("monoMakerHz", 110.0); put("deEsserAmount", 0.38)
                put("saturationDrive", 0.16)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        ),
        PresetEntity(
            name = "Radio / Podcast MP3 192 kbps",
            moduleId = ModuleType.EXPORT.id,
            description = "Compromis clarté / légèreté idéal pour diffusion radio, podcast et envoi rapide.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.MP3.name); put("sampleRate", 44100); put("channels", 2); put("bitrateKbps", 192)
            }.toString(),
            isBuiltIn = true,
            updatedAt = now
        )
    )

    suspend fun importAudioFromUri(uri: Uri): AudioTrackItem = withContext(Dispatchers.IO) {
        val (file, safeName) = storage.importFromUri(uri)
        indexLocalFile(file, safeName, uri.toString(), category = "MUSIC", isProcessed = false, parentId = null)
    }

    suspend fun generateSyntheticSignal(
        signalType: SyntheticSignalType,
        sampleRate: Int = 44100,
        durationSec: Double = 6.0
    ): AudioTrackItem = withContext(Dispatchers.IO) {
        val slug = signalType.name.lowercase()
        val tempFile = storage.createTempFile("synth_$slug", "wav")
        val finalFile = storage.createUniqueMusicFile("uao_test_${slug}.wav")
        WavCodec.generateSyntheticWav(tempFile, signalType, sampleRate = sampleRate, durationSeconds = durationSec)
        PathSecurity.atomicCommit(tempFile, finalFile, storage.dataRoot)
        indexLocalFile(finalFile, finalFile.name, "synthetic://$slug", category = "MUSIC", isProcessed = false, parentId = null)
    }

    suspend fun registerOutputFile(file: File, parentId: Long?): AudioTrackItem =
        indexLocalFile(file, file.name, "", "OUTPUT", true, parentId)

    private suspend fun indexLocalFile(
        file: File,
        displayName: String,
        sourceUri: String,
        category: String,
        isProcessed: Boolean,
        parentId: Long?,
        artistOverride: String? = null,
        albumOverride: String? = null,
        genreOverride: String? = null
    ): AudioTrackItem {
        val info = MediaDecoder.probe(file)
        val wavMeta = if (WavCodec.isWavFile(file)) {
            runCatching { WavCodec.readHeader(file).metadata }.getOrDefault(emptyMap())
        } else emptyMap()
        val resolvedArtist = artistOverride ?: info.artist.ifBlank { wavMeta["artist"].orEmpty() }
        val resolvedAlbum = albumOverride ?: info.album.ifBlank { wavMeta["album"].orEmpty() }
        val resolvedGenre = genreOverride ?: info.genre.ifBlank { wavMeta["genre"].orEmpty() }
        val hash = PathSecurity.sha256(file)
        val entity = AudioTrackEntity(
            displayName = displayName,
            filePath = file.absolutePath,
            sourceUri = sourceUri,
            format = info.format,
            codec = info.codec,
            sampleRate = info.sampleRate,
            bitDepth = info.bitDepth,
            channels = info.channels,
            durationMs = info.durationMs,
            sizeBytes = file.length(),
            sha256 = hash,
            folderCategory = category,
            isProcessed = isProcessed,
            parentTrackId = parentId,
            importedAt = System.currentTimeMillis(),
            lastLufs = null,
            lastTruePeakDb = null,
            lastClippingCount = null,
            artist = resolvedArtist,
            album = resolvedAlbum,
            genre = resolvedGenre,
            isFavorite = false,
            lastPlayedAt = 0L,
            playCount = 0
        )
        val id = db.audioTrackDao().insert(entity)
        return entity.copy(id = id).toDomain()
    }

    /**
     * Resolves a readable PCM WAV file for any library item (direct for WAV, temp MediaCodec decode for compressed).
     */
    private fun <T> withDecodedWav(
        file: File,
        isCancelled: () -> Boolean,
        block: (wavFile: File, info: com.example.core.audio.AudioContainerInfo, isLossyDecoded: Boolean) -> T
    ): T {
        val info = MediaDecoder.probe(file)
        return if (WavCodec.isWavFile(file)) {
            block(file, info, false)
        } else {
            val tempWav = storage.createTempFile("decode", "wav")
            try {
                MediaDecoder.decodeToTempWav(file, tempWav, isCancelled)
                block(tempWav, info, true)
            } finally {
                tempWav.delete()
            }
        }
    }

    suspend fun analyzeTrack(
        track: AudioTrackItem,
        silenceThresholdDb: Double = -48.0,
        silenceMinMs: Int = 350,
        lowRamMode: Boolean = true,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {},
        saveReport: Boolean = true,
        chunkFramesOverride: Int? = null
    ): AnalysisResult = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val hashBefore = PathSecurity.sha256(src)
        if (hashBefore.isEmpty()) {
            throw IllegalStateException("Unable to read source audio file for SHA-256 verification: ${src.name}")
        }
        if (track.sha256.isNotBlank() && hashBefore != track.sha256) {
            throw SecurityException("Source integrity mismatch before analysis: file modified since import")
        }
        val chunk = (chunkFramesOverride ?: if (lowRamMode) 1024 else 4096).coerceIn(256, 4096)
        val result = withDecodedWav(src, isCancelled) { wav, info, decoded ->
            AudioAnalyzer.analyzeWav(
                wavFile = wav,
                originalFile = src,
                containerInfo = info,
                silenceThresholdDb = silenceThresholdDb,
                silenceMinDurationMs = silenceMinMs,
                isLossyDecoded = decoded,
                chunkFrames = chunk,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
        }
        if (result.sha256 != hashBefore) {
            throw SecurityException("Source integrity mismatch after analysis: file changed during analysis")
        }
        if (track.id > 0) {
            db.audioTrackDao().updateAnalysisSummary(
                track.id, result.lufsIntegrated, result.truePeakDbtp, result.clippingSamples
            )
        }
        if (saveReport) {
            val paramsJson = JSONObject().apply {
                put("silenceThresholdDb", silenceThresholdDb)
                put("silenceMinMs", silenceMinMs)
                put("integrityVerified", true)
                put("sha256", result.sha256)
            }
            val summary = "LUFS ${"%.1f".format(result.lufsIntegrated)} · Peak ${"%.1f".format(result.samplePeakDbfs)} dBFS · True Peak ${"%.1f".format(result.truePeakDbtp)} dBTP · RMS ${"%.1f".format(result.rmsDbfs)} dBFS"
            persistReport(
                module = ModuleType.ANALYZE,
                inputName = track.displayName,
                inputPath = track.filePath,
                outputName = "",
                outputPath = "",
                status = "SUCCESS",
                summary = summary,
                paramsJson = paramsJson,
                before = result,
                after = null
            )
        }
        result
    }

    suspend fun runCleaning(
        track: AudioTrackItem,
        params: CleanParams,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
        chunkFramesOverride: Int? = null
    ): ProcessOutcome = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val hashBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val targetFile = storage.createUniqueOutputFile("${base}_cleaned.wav")
        val tempOut = storage.createTempFile("clean_out", "wav")
        val chunk = (chunkFramesOverride ?: if (lowRamMode) 1024 else 4096).coerceIn(256, 4096)

        try {
            val (before, after, stats, qa) = withDecodedWav(src, isCancelled) { wav, info, decoded ->
                onProgress(0.10f, "Pre-analyzing original signal…")
                val beforeRes = AudioAnalyzer.analyzeWav(
                    wav, src, info,
                    params.silenceDetectThresholdDb.toDouble(),
                    params.silenceMinDurationMs,
                    decoded,
                    chunk,
                    isCancelled
                )
                onProgress(0.32f, "Cleaning audio stream…")
                val cleanStats = AudioCleaner.cleanWavWithOptions(
                    inputWav = wav,
                    outputWav = tempOut,
                    params = params,
                    preMeasuredDc = beforeRes.dcOffsetLinear,
                    outputBitDepth = null,
                    chunkFrames = chunk,
                    isCancelled = isCancelled
                ) { p -> onProgress(0.32f + p * 0.48f, "Cleaning audio stream…") }

                onProgress(0.84f, "Verifying cleaned output…")
                PathSecurity.atomicCommit(tempOut, targetFile, storage.dataRoot)
                val qaReport = AudioQualityVerifier.verifyWavOutput(src, hashBefore, targetFile, info.channels)
                if (!qaReport.sourceIntegrityOk) {
                    throw SecurityException("Source integrity mismatch after cleaning: original file changed")
                }
                val afterRes = AudioAnalyzer.analyzeWav(
                    targetFile, targetFile, MediaDecoder.probe(targetFile),
                    params.silenceDetectThresholdDb.toDouble(),
                    params.silenceMinDurationMs,
                    false,
                    chunk,
                    isCancelled
                )
                QuadCleanResult(beforeRes, afterRes, cleanStats, qaReport)
            }
            val newTrack = indexLocalFile(
                targetFile, targetFile.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            db.audioTrackDao().updateAnalysisSummary(newTrack.id, after.lufsIntegrated, after.truePeakDbtp, after.clippingSamples)

            val paramsJson = JSONObject().apply {
                put("removeDcOffset", params.removeDcOffset)
                put("highPassEnabled", params.highPassEnabled)
                put("highPassHz", params.highPassHz)
                put("deHumEnabled", params.deHumEnabled)
                put("deHumHz", params.deHumHz)
                put("deClipEnabled", params.deClipEnabled)
                put("clickRepairEnabled", params.clickRepairEnabled)
                put("clickSensitivity", params.clickSensitivity)
                put("noiseGateEnabled", params.noiseGateEnabled)
                put("trimEdges", params.trimEdges)
                put("spectralProminenceEnabled", params.spectralProminenceEnabled)
                put("spectralProminenceStrength", params.spectralProminenceStrength)
                put("spectralProminenceThresholdDb", params.spectralProminenceThresholdDb)
                put("clicksRepaired", stats.clicksRepaired)
                put("deClippedSamples", stats.deClippedSamples)
                put("deHumApplied", stats.deHumApplied)
                put("spectralProminenceApplied", stats.spectralProminenceApplied)
                put("spectralProminenceReductionDb", stats.spectralProminenceReductionDb)
                put("spectralProminencePeakHz", stats.spectralProminencePeakHz)
                put("dcRemovedLinear", stats.dcRemovedLinear)
                put("qaPassed", qa.passed)
                put("sourceIntegrityOk", qa.sourceIntegrityOk)
                put("outputSha256", qa.outputSha256)
            }
            val deHumStr = if (stats.deHumApplied) " · De-Hum ${params.deHumHz}Hz" else ""
            val deClipStr = if (stats.deClippedSamples > 0) " · De-Clip ${stats.deClippedSamples}" else ""
            val promStr = if (stats.spectralProminenceApplied) " · Anti-Prominence -${"%.1f".format(stats.spectralProminenceReductionDb)}dB@${stats.spectralProminencePeakHz}Hz" else ""
            val summary = "Cleaned: ${stats.clicksRepaired} clicks$deHumStr$deClipStr$promStr · Clipping ${before.clippingSamples}→${after.clippingSamples} · True Peak ${"%.1f".format(after.truePeakDbtp)} dBTP"
            val (reportId, json) = persistReport(
                ModuleType.CLEANING, track.displayName, track.filePath, targetFile.name, targetFile.absolutePath,
                "SUCCESS", summary, paramsJson, before, after
            )
            onProgress(1f, "Completed")
            ProcessOutcome(targetFile.absolutePath, targetFile.name, before, after, reportId, summary, json)
        } finally {
            if (tempOut.exists()) tempOut.delete()
        }
    }

    suspend fun runMastering(
        track: AudioTrackItem,
        params: MasterParams,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
        chunkFramesOverride: Int? = null
    ): ProcessOutcome = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val hashBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val isMfth = params.useMfthReferenceChain
        val targetFile = storage.createUniqueOutputFile(
            if (isMfth) "${base}_master_mfth.wav" else "${base}_master_uaov9.wav"
        )
        val tempMid = storage.createTempFile("master_mid", "wav")
        val tempOut = storage.createTempFile("master_out", "wav")
        try {
            val (before, after, qa) = withDecodedWav(src, isCancelled) { wav, info, decoded ->
                val chunk = (chunkFramesOverride ?: if (lowRamMode) 1024 else 4096).coerceIn(256, 4096)
                onProgress(0.08f, "Pre-analyzing source…")
                val beforeRes = AudioAnalyzer.analyzeWav(
                    wav, src, info, -48.0, 350, decoded, chunk, isCancelled
                )
                if (isMfth) {
                    MfthReferenceChain.processWav(
                        inputWav = wav,
                        tempMidWav = tempMid,
                        outputWav = tempOut,
                        chunkFrames = chunk,
                        outputBitDepth = params.outputBitDepth,
                        isCancelled = isCancelled,
                        onProgress = { p, stage -> onProgress(0.15f + p * 0.68f, stage) }
                    )
                } else {
                    UaoV9MasteringEngine.masterWav(
                        inputWav = wav,
                        tempMidWav = tempMid,
                        outputWav = tempOut,
                        params = params,
                        preMeasuredDc = beforeRes.dcOffsetLinear,
                        preMeasuredSpectrumDb = beforeRes.spectrumBandsDb,
                        isCancelled = isCancelled,
                        onProgress = { p, stage -> onProgress(0.15f + p * 0.68f, stage) }
                    )
                }
                onProgress(0.86f, "Committing & verifying QA…")
                PathSecurity.atomicCommit(tempOut, targetFile, storage.dataRoot)
                val qaReport = AudioQualityVerifier.verifyWavOutput(src, hashBefore, targetFile, info.channels)
                if (!qaReport.sourceIntegrityOk) {
                    throw SecurityException("Source integrity mismatch after mastering: original file changed")
                }
                val afterRes = AudioAnalyzer.analyzeWav(
                    targetFile, targetFile, MediaDecoder.probe(targetFile),
                    -48.0, 350, false, chunk, isCancelled
                )
                Triple(beforeRes, afterRes, qaReport)
            }
            val newTrack = indexLocalFile(
                targetFile, targetFile.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            db.audioTrackDao().updateAnalysisSummary(newTrack.id, after.lufsIntegrated, after.truePeakDbtp, after.clippingSamples)

            val paramsJson = JSONObject().apply {
                if (isMfth) {
                    put("engine", MfthReferenceChain.PROFILE_ID)
                    put("filter_spec", MfthReferenceChain.FFMPEG_FILTER_STRING)
                    put("targetLufs", MfthReferenceChain.TARGET_LUFS)
                    put("ceilingDbtp", MfthReferenceChain.TRUE_PEAK_DBTP)
                    put("highPassHz", MfthReferenceChain.HIGHPASS_HZ)
                    put("compRatio", MfthReferenceChain.COMP_RATIO)
                    put("outputBitDepth", params.outputBitDepth)
                } else {
                    put("engine", UaoV9MasteringEngine.ENGINE_ID)
                    put("preset", params.presetName)
                    put("targetLufs", params.targetLufs)
                    put("ceilingDbtp", params.ceilingDbtp)
                    put("highPassHz", params.highPassHz)
                    put("lowShelfDb", params.lowShelfDb)
                    put("lowMidDipDb", params.lowMidDipDb)
                    put("presenceDb", params.presenceDb)
                    put("airShelfDb", params.airShelfDb)
                    put("sideAirDb", params.sideAirDb)
                    put("monoMakerHz", params.monoMakerHz)
                    put("deEsserAmount", params.deEsserAmount)
                    put("multibandEnabled", params.multibandEnabled)
                    put("saturationDrive", params.saturationDrive)
                    put("softClipEnabled", params.softClipEnabled)
                    put("compThresholdDb", params.compThresholdDb)
                    put("compRatio", params.compRatio)
                    put("stereoWidth", params.stereoWidth)
                    put("matchReferenceName", params.matchReferenceName ?: "")
                    put("outputBitDepth", params.outputBitDepth)
                }
                put("qaPassed", qa.passed)
                put("sourceIntegrityOk", qa.sourceIntegrityOk)
                put("outputSha256", qa.outputSha256)
            }
            val label = if (isMfth) {
                "MFTH Studio Protected Chain"
            } else {
                val matchTag = if (!params.matchReferenceName.isNullOrBlank()) " · Match EQ" else ""
                "UAO-V9 Pro$matchTag"
            }
            val qaBadge = if (qa.passed) " · QA OK" else " · QA WARN"
            val summary = "Mastered ($label): LUFS ${"%.1f".format(before.lufsIntegrated)}→${"%.1f".format(after.lufsIntegrated)} · True Peak ${"%.1f".format(after.truePeakDbtp)} dBTP$qaBadge"
            val (reportId, json) = persistReport(
                ModuleType.MASTER, track.displayName, track.filePath, targetFile.name, targetFile.absolutePath,
                "SUCCESS", summary, paramsJson, before, after
            )
            onProgress(1f, "Verified")
            ProcessOutcome(targetFile.absolutePath, targetFile.name, before, after, reportId, summary, json)
        } finally {
            if (tempMid.exists()) tempMid.delete()
            if (tempOut.exists()) tempOut.delete()
        }
    }

    suspend fun runEnhance(
        track: AudioTrackItem,
        params: EnhanceParams,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
        chunkFramesOverride: Int? = null
    ): ProcessOutcome = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val hashBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val targetFile = storage.createUniqueOutputFile("${base}_enhanced.wav")
        val tempOut = storage.createTempFile("enh_out", "wav")
        val chunk = (chunkFramesOverride ?: if (lowRamMode) 1024 else 4096).coerceIn(256, 4096)
        try {
            val (before, after, qa) = withDecodedWav(src, isCancelled) { wav, info, decoded ->
                onProgress(0.10f, "Analyzing tonal baseline…")
                val beforeRes = AudioAnalyzer.analyzeWav(
                    wav, src, info, -48.0, 350, decoded, chunk, isCancelled
                )
                onProgress(0.32f, "Applying restrained enhancement…")
                AudioEnhancer.enhanceWav(wav, tempOut, params, beforeRes.rmsDbfs, isCancelled) { p ->
                    onProgress(0.32f + p * 0.50f, "Applying restrained enhancement…")
                }
                PathSecurity.atomicCommit(tempOut, targetFile, storage.dataRoot)
                val qaReport = AudioQualityVerifier.verifyWavOutput(src, hashBefore, targetFile, info.channels)
                if (!qaReport.sourceIntegrityOk) {
                    throw SecurityException("Source integrity mismatch after enhancement: original file changed")
                }
                onProgress(0.86f, "Verifying enhanced output…")
                val afterRes = AudioAnalyzer.analyzeWav(
                    targetFile, targetFile, MediaDecoder.probe(targetFile),
                    -48.0, 350, false, chunk, isCancelled
                )
                Triple(beforeRes, afterRes, qaReport)
            }
            val newTrack = indexLocalFile(
                targetFile, targetFile.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            db.audioTrackDao().updateAnalysisSummary(newTrack.id, after.lufsIntegrated, after.truePeakDbtp, after.clippingSamples)

            val paramsJson = JSONObject().apply {
                put("profile", params.profileName)
                put("warmthDb", params.warmthDb)
                put("clarityDb", params.clarityDb)
                put("presenceDb", params.presenceDb)
                put("exciterAmount", params.exciterAmount)
                put("transientPunch", params.transientPunch)
                put("stereoWidth", params.stereoWidth)
                put("targetRmsDbfs", params.targetRmsDbfs)
                put("limiterCeilingDb", params.limiterCeilingDb)
                put("qaPassed", qa.passed)
                put("sourceIntegrityOk", qa.sourceIntegrityOk)
                put("outputSha256", qa.outputSha256)
            }
            val summary = "Enhanced (${params.profileName}): RMS ${"%.1f".format(before.rmsDbfs)}→${"%.1f".format(after.rmsDbfs)} dBFS · True Peak ${"%.1f".format(after.truePeakDbtp)} dBTP"
            val (reportId, json) = persistReport(
                ModuleType.ENHANCE, track.displayName, track.filePath, targetFile.name, targetFile.absolutePath,
                "SUCCESS", summary, paramsJson, before, after
            )
            onProgress(1f, "Completed")
            ProcessOutcome(targetFile.absolutePath, targetFile.name, before, after, reportId, summary, json)
        } finally {
            if (tempOut.exists()) tempOut.delete()
        }
    }

    suspend fun writeMetadataCopy(
        track: AudioTrackItem,
        draft: MetadataDraft
    ): Pair<AudioTrackItem?, String> = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        if (WavCodec.isWavFile(src)) {
            val target = storage.createUniqueOutputFile("${base}_tagged.wav")
            val temp = storage.createTempFile("meta_wav", "wav")
            try {
                MetadataEditor.writeWavMetadataCopy(src, temp, draft)
                PathSecurity.atomicCommit(temp, target, storage.dataRoot)
                val newItem = indexLocalFile(target, target.name, "", "OUTPUT", true, track.id)
                val params = JSONObject().apply {
                    put("title", draft.title); put("artist", draft.artist); put("album", draft.album)
                    put("genre", draft.genre); put("year", draft.year); put("track", draft.trackNumber)
                    put("comment", draft.comment); put("mode", "RIFF_INFO_COPY")
                }
                persistReport(
                    ModuleType.METADATA, track.displayName, track.filePath, target.name, target.absolutePath,
                    "SUCCESS", "RIFF INFO metadata written to new WAV copy (original untouched).", params, null, null
                )
                newItem to "Saved RIFF INFO tags to ${target.name}"
            } finally {
                if (temp.exists()) temp.delete()
            }
        } else {
            val json = JSONObject().apply {
                put("source_file", track.displayName)
                put("format", track.format)
                put("title", draft.title); put("artist", draft.artist); put("album", draft.album)
                put("genre", draft.genre); put("year", draft.year); put("track_number", draft.trackNumber)
                put("comment", draft.comment); put("artwork_uri", draft.artworkUri)
                put("note", "Direct ID3/MP4 binary tag rewrite requires optional FFmpeg/mutagen; saved as verified JSON sidecar.")
            }.toString(2)
            val file = storage.writeJsonReportFile("${base}_metadata", json)
            persistReport(
                ModuleType.METADATA, track.displayName, track.filePath, file.name, file.absolutePath,
                "SUCCESS", "Saved metadata sidecar JSON (compressed format direct rewrite not bundled).", JSONObject(), null, null
            )
            null to "Saved metadata sidecar: ${file.name}"
        }
    }

    suspend fun generateFingerprint(
        track: AudioTrackItem,
        isCancelled: () -> Boolean = { false }
    ): Pair<FingerprintResult, File> = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val fp = withDecodedWav(src, isCancelled) { wav, _, _ ->
            AudioFingerprinter.fingerprintWav(wav, src, isCancelled)
        }
        val json = UaoJsonReportBuilder.fingerprintToJson(fp)
        val file = storage.writeJsonReportFile("fp_${PathSecurity.sanitizeBaseName(track.displayName)}", json)
        persistReport(
            ModuleType.FINGERPRINT, track.displayName, track.filePath, file.name, file.absolutePath,
            "SUCCESS", "Local acoustic signature ${fp.compactCode} (${fp.peakCount} landmarks, no upload).",
            JSONObject().apply { put("algorithm", fp.algorithm); put("compact_code", fp.compactCode) },
            null, null
        )
        fp to file
    }

    suspend fun embedWatermark(
        track: AudioTrackItem,
        payload: String,
        strengthDb: Double,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): WatermarkResult = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val target = storage.createUniqueOutputFile("${base}_watermarked.wav")
        val temp = storage.createTempFile("wm_out", "wav")
        try {
            val res = withDecodedWav(src, isCancelled) { wav, _, _ ->
                AudioWatermarker.embedWav(wav, temp, payload, strengthDb, isCancelled, onProgress)
            }
            PathSecurity.atomicCommit(temp, target, storage.dataRoot)
            val indexed = indexLocalFile(
                target, target.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            persistReport(
                ModuleType.WATERMARK, track.displayName, track.filePath, indexed.displayName, indexed.filePath,
                "SUCCESS", "Watermark embedded (gain ${"%.1f".format(strengthDb)} dB).",
                JSONObject().apply { put("mode", "EMBED"); put("strengthDb", strengthDb); put("payload_length", payload.length) },
                null, null
            )
            res.copy(fileName = target.name, outputPath = target.absolutePath, outputSha256 = indexed.sha256)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    suspend fun detectWatermark(
        track: AudioTrackItem,
        expectedPayload: String,
        isCancelled: () -> Boolean
    ): WatermarkResult = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val res = withDecodedWav(src, isCancelled) { wav, _, _ ->
            AudioWatermarker.detectWav(wav, expectedPayload, isCancelled)
        }
        persistReport(
            ModuleType.WATERMARK, track.displayName, track.filePath, "", "",
            "SUCCESS", if (res.detected) "Watermark MATCHED (${(res.confidence * 100).toInt()}%)" else "Watermark NOT detected",
            JSONObject().apply { put("mode", "DETECT"); put("confidence", res.confidence) },
            null, null
        )
        res
    }

    suspend fun exportAudio(
        track: AudioTrackItem,
        params: ExportParams,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Pair<AudioTrackItem, String> = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val srcShaBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val targetSrLabel = if (params.preserveSourceSampleRate && track.sampleRate > 0) track.sampleRate else params.sampleRate
        val target = storage.createUniqueOutputFile("${base}_${targetSrLabel / 1000}k.${params.format.extension}")
        val tempOut = storage.createTempFile("exp_out", params.format.extension)
        val needsCompressedStaging = params.format != ExportFormat.WAV_16 && params.format != ExportFormat.WAV_24
        val tempAacWav = if (needsCompressedStaging) storage.createTempFile("exp_enc_src", "wav") else null
        val tempDecodeWav = if (needsCompressedStaging && params.verifyAfterExport) storage.createTempFile("exp_verify_dec", "wav") else null
        try {
            val convertMsg = withDecodedWav(src, isCancelled) { wav, _, _ ->
                AudioConverter.convertWav(wav, tempOut, tempAacWav, params, isCancelled, onProgress)
            }
            PathSecurity.atomicCommit(tempOut, target, storage.dataRoot)

            val verifyReport = if (params.verifyAfterExport) {
                try {
                    AudioQualityVerifier.verifyExportPostDecode(
                        sourceFile = src,
                        sourceSha256Before = srcShaBefore,
                        outputFile = target,
                        tempDecodeWav = tempDecodeWav
                    )
                } catch (_: Exception) {
                    null
                }
            } else null

            val summaryMsg = if (verifyReport != null) {
                "$convertMsg | ${verifyReport.formatSummary()}"
            } else convertMsg

            val newItem = indexLocalFile(
                target, target.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            persistReport(
                ModuleType.EXPORT, track.displayName, track.filePath, target.name, target.absolutePath,
                if (verifyReport == null || verifyReport.passed) "SUCCESS" else "FAILED",
                summaryMsg,
                JSONObject().apply {
                    put("format", params.format.label)
                    put("qualityLevel", params.qualityLevel.label)
                    put("preserveSourceSampleRate", params.preserveSourceSampleRate)
                    put("sampleRate", verifyReport?.sampleRate ?: targetSrLabel)
                    put("channels", params.channels)
                    put("bitrateKbps", verifyReport?.bitrateKbps ?: params.bitrateKbps)
                    if (verifyReport != null) put("verification", verifyReport.toJson())
                },
                null, null
            )
            newItem to summaryMsg
        } finally {
            if (tempOut.exists()) tempOut.delete()
            tempAacWav?.delete()
            tempDecodeWav?.delete()
        }
    }

    /**
     * Full non-destructive processing pipeline: Clean -> Enhance -> Master V9 -> Watermark -> Export.
     * Uses isolated TEMP files for intermediate stages and atomically commits only the final verified output.
     */
    suspend fun runPipeline(
        track: AudioTrackItem,
        config: PipelineConfig,
        cleanParams: CleanParams,
        enhanceParams: EnhanceParams,
        masterParams: MasterParams,
        watermarkStrength: WatermarkStrength,
        exportParams: ExportParams,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
        chunkFramesOverride: Int? = null
    ): ProcessOutcome = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        if (!src.exists() || !src.isFile) {
            throw java.io.FileNotFoundException("Fichier audio introuvable : ${src.name}")
        }
        val hashBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val useExportExt = if (config.enableExport && exportParams.format.supportedNatively) exportParams.format.extension else "wav"
        val targetFile = storage.createUniqueOutputFile("${base}_pipeline.$useExportExt")
        val tempFiles = mutableListOf<File>()
        fun newTemp(tag: String, ext: String = "wav"): File = storage.createTempFile(tag, ext).also { tempFiles.add(it) }

        try {
            val (before, after, stageLog, qaPassed) = withDecodedWav(src, isCancelled) { initialWav, info, decoded ->
                val chunk = (chunkFramesOverride ?: if (lowRamMode) 1024 else 4096).coerceIn(256, 4096)
                onProgress(0.05f, "Pipeline: pre-analyzing source…")
                val beforeRes = AudioAnalyzer.analyzeWav(
                    initialWav, src, info,
                    cleanParams.silenceDetectThresholdDb.toDouble(),
                    cleanParams.silenceMinDurationMs,
                    decoded, chunk, isCancelled
                )
                var currentWav = initialWav
                var curDc = beforeRes.dcOffsetLinear
                var curRms = beforeRes.rmsDbfs
                var curSpec = beforeRes.spectrumBandsDb
                val executedStages = mutableListOf<String>()

                if (config.enableCleaning) {
                    onProgress(0.18f, "Pipeline [1/5]: Cleaning…")
                    val out = newTemp("pipe_clean")
                    val stats = AudioCleaner.cleanWavWithOptions(
                        inputWav = currentWav,
                        outputWav = out,
                        params = cleanParams,
                        preMeasuredDc = curDc,
                        outputBitDepth = null,
                        chunkFrames = chunk,
                        isCancelled = isCancelled
                    )
                    currentWav = out
                    curDc = 0.0
                    executedStages.add(
                        "Clean (${stats.clicksRepaired} clicks${if (stats.deHumApplied) ", de-hum" else ""}${if (stats.spectralProminenceApplied) ", anti-prominence -${"%.1f".format(stats.spectralProminenceReductionDb)}dB" else ""})"
                    )
                }
                if (config.enableEnhance) {
                    onProgress(0.36f, "Pipeline [2/5]: Enhance…")
                    val midAnalysis = AudioAnalyzer.analyzeWav(currentWav, currentWav, MediaDecoder.probe(currentWav), -48.0, 350, false, chunk, isCancelled)
                    curRms = midAnalysis.rmsDbfs
                    val out = newTemp("pipe_enh")
                    AudioEnhancer.enhanceWav(currentWav, out, enhanceParams, curRms, isCancelled)
                    currentWav = out
                    executedStages.add("Enhance (${enhanceParams.profileName})")
                }
                if (config.enableMaster) {
                    val out = newTemp("pipe_m_out")
                    if (masterParams.useMfthReferenceChain) {
                        onProgress(0.55f, "Pipeline [3/5]: MFTH Studio Protected Chain…")
                        val mid = newTemp("pipe_m_mfth_mid")
                        MfthReferenceChain.processWav(
                            inputWav = currentWav,
                            tempMidWav = mid,
                            outputWav = out,
                            chunkFrames = chunk,
                            outputBitDepth = masterParams.outputBitDepth,
                            isCancelled = isCancelled
                        )
                        executedStages.add("MFTH Ref (-13.0 LUFS)")
                    } else {
                        onProgress(0.55f, "Pipeline [3/5]: Master V9 Pro…")
                        val mid = newTemp("pipe_m_mid")
                        if (config.enableCleaning || config.enableEnhance) {
                            val pre = AudioAnalyzer.analyzeWav(currentWav, currentWav, MediaDecoder.probe(currentWav), -48.0, 350, false, chunk, isCancelled)
                            curDc = pre.dcOffsetLinear
                            curSpec = pre.spectrumBandsDb
                        }
                        UaoV9MasteringEngine.masterWav(currentWav, mid, out, masterParams, curDc, curSpec, isCancelled) { _, _ -> }
                        executedStages.add("Master V9 (${"%.1f".format(masterParams.targetLufs)} LUFS)")
                    }
                    currentWav = out
                }
                if (config.enableWatermark) {
                    onProgress(0.74f, "Pipeline [4/5]: Watermark…")
                    val out = newTemp("pipe_wm")
                    AudioWatermarker.embedWav(currentWav, out, config.watermarkPayload, watermarkStrength.gainDb, isCancelled)
                    currentWav = out
                    executedStages.add("Watermark (${watermarkStrength.label})")
                }
                val finalTemp = if (config.enableExport && exportParams.format.supportedNatively) {
                    onProgress(0.86f, "Pipeline [5/5]: Exporting ${exportParams.format.label}…")
                    val out = newTemp("pipe_exp", exportParams.format.extension)
                    val aacSrc = if (exportParams.format != ExportFormat.WAV_16 && exportParams.format != ExportFormat.WAV_24) newTemp("pipe_enc_src") else null
                    AudioConverter.convertWav(currentWav, out, aacSrc, exportParams, isCancelled)
                    executedStages.add("Export (${exportParams.format.label})")
                    out
                } else {
                    if (currentWav.canonicalPath == src.canonicalPath) {
                        val copyTemp = newTemp("pipe_passthrough")
                        currentWav.copyTo(copyTemp, overwrite = true)
                        executedStages.add("Copie bit-perfect")
                        copyTemp
                    } else {
                        currentWav
                    }
                }

                PathSecurity.atomicCommit(finalTemp, targetFile, storage.dataRoot)
                val qaOk = if (targetFile.extension.equals("wav", ignoreCase = true)) {
                    val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, targetFile)
                    if (!qa.sourceIntegrityOk) throw SecurityException("Source file SHA-256 changed during pipeline!")
                    qa.passed
                } else {
                    val hashAfter = PathSecurity.sha256(src)
                    if (hashAfter != hashBefore) throw SecurityException("Source file SHA-256 changed during pipeline!")
                    targetFile.exists() && targetFile.length() > 0L
                }
                val afterRes = withDecodedWav(targetFile, isCancelled) { verifyWav, verifyInfo, verifyDecoded ->
                    AudioAnalyzer.analyzeWav(verifyWav, targetFile, verifyInfo, -48.0, 350, verifyDecoded, chunk, isCancelled)
                }
                PipelineRunResult(beforeRes, afterRes, executedStages, qaOk)
            }

            val newTrack = indexLocalFile(
                targetFile, targetFile.name, "", "OUTPUT", true, track.id,
                artistOverride = track.artist.takeIf { it.isNotBlank() },
                albumOverride = track.album.takeIf { it.isNotBlank() },
                genreOverride = track.genre.takeIf { it.isNotBlank() }
            )
            db.audioTrackDao().updateAnalysisSummary(newTrack.id, after.lufsIntegrated, after.truePeakDbtp, after.clippingSamples)

            val summary = "Pipeline (${stageLog.joinToString(" → ")}): LUFS ${"%.1f".format(before.lufsIntegrated)}→${"%.1f".format(after.lufsIntegrated)} · TP ${"%.1f".format(after.truePeakDbtp)} dBTP · QA=${if (qaPassed) "OK" else "WARN"}"
            val paramsJson = JSONObject().apply {
                put("stages", JSONArray(stageLog))
                put("targetLufs", masterParams.targetLufs)
                put("mfthProtectedChain", masterParams.useMfthReferenceChain)
                put("qaPassed", qaPassed)
                put("sourceIntegrityOk", true)
                put("exportFormat", if (config.enableExport) exportParams.format.label else "WAV")
            }
            val (reportId, json) = persistReport(
                ModuleType.BATCH, track.displayName, track.filePath, targetFile.name, targetFile.absolutePath,
                "SUCCESS", summary, paramsJson, before, after
            )
            onProgress(1f, "Pipeline complete")
            ProcessOutcome(targetFile.absolutePath, targetFile.name, before, after, reportId, summary, json)
        } finally {
            tempFiles.forEach { if (it.exists()) it.delete() }
        }
    }

    suspend fun saveCustomPreset(name: String, moduleId: String, description: String, json: String) =
        withContext(Dispatchers.IO) {
            db.presetDao().insert(
                PresetEntity(
                    name = name.trim().ifBlank { "Custom Preset" },
                    moduleId = moduleId,
                    description = description.trim(),
                    parametersJson = json,
                    isBuiltIn = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

    suspend fun duplicatePreset(preset: PresetEntity): PresetEntity = withContext(Dispatchers.IO) {
        val existingNames = db.presetDao().getAllOnce().map { it.name.trim().lowercase() }.toSet()
        var candidate = "${preset.name.trim()} (Copie)"
        var idx = 2
        while (candidate.lowercase() in existingNames) {
            candidate = "${preset.name.trim()} (Copie $idx)"
            idx++
        }
        val copy = PresetEntity(
            name = candidate,
            moduleId = preset.moduleId,
            description = preset.description,
            parametersJson = preset.parametersJson,
            isBuiltIn = false,
            updatedAt = System.currentTimeMillis()
        )
        val id = db.presetDao().insert(copy)
        copy.copy(id = id)
    }

    suspend fun deleteCustomPreset(id: Long) = withContext(Dispatchers.IO) {
        db.presetDao().deleteCustomById(id)
    }

    suspend fun importPresetsJson(rawJson: String): Int = withContext(Dispatchers.IO) {
        val root = JSONObject(rawJson)
        val arr: JSONArray = root.getJSONArray("presets")
        val existingKeys = db.presetDao().getAllOnce()
            .map { it.name.trim().lowercase() to it.moduleId.trim().lowercase() }
            .toMutableSet()
        var imported = 0
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val name = obj.optString("name").trim()
            val moduleId = obj.optString("module_id").trim()
            val params = obj.optString("parameters_json").trim()
            val key = name.lowercase() to moduleId.lowercase()
            if (name.isNotEmpty() && moduleId.isNotEmpty() && params.isNotEmpty() && key !in existingKeys) {
                existingKeys.add(key)
                db.presetDao().insert(
                    PresetEntity(
                        name = name,
                        moduleId = moduleId,
                        description = obj.optString("description"),
                        parametersJson = params,
                        isBuiltIn = false,
                        updatedAt = now
                    )
                )
                imported++
            }
        }
        imported
    }

    suspend fun deleteTrack(track: AudioTrackItem) = withContext(Dispatchers.IO) {
        moveTrackToTrash(track)
    }

    suspend fun moveTrackToTrash(track: AudioTrackItem): com.example.core.storage.TrashedTrackRecord? = withContext(Dispatchers.IO) {
        val f = File(track.filePath)
        val trashed = if (f.exists()) {
            try {
                com.example.core.storage.SafeWriteModeEngine.moveToTrash(
                    trackId = track.id,
                    displayName = track.displayName,
                    trackFile = f,
                    trashDir = storage.trashDir,
                    rootGuard = storage.dataRoot
                )
            } catch (_: Exception) {
                null
            }
        } else null
        db.audioTrackDao().deleteById(track.id)
        trashed
    }

    suspend fun restoreTrashedTrack(
        track: AudioTrackItem,
        record: com.example.core.storage.TrashedTrackRecord
    ): Boolean = withContext(Dispatchers.IO) {
        val restored = com.example.core.storage.SafeWriteModeEngine.restoreFromTrash(
            record = record,
            rootGuard = storage.dataRoot
        ) ?: return@withContext false
        db.audioTrackDao().insert(
            AudioTrackEntity(
                displayName = track.displayName,
                filePath = restored.absolutePath,
                sourceUri = track.sourceUri,
                format = track.format,
                codec = track.codec,
                sampleRate = track.sampleRate,
                bitDepth = track.bitDepth,
                channels = track.channels,
                durationMs = track.durationMs,
                sizeBytes = restored.length(),
                sha256 = record.sha256.ifBlank { track.sha256 },
                folderCategory = track.folderCategory,
                isProcessed = track.isProcessed,
                parentTrackId = track.parentTrackId,
                importedAt = track.importedAt,
                lastLufs = track.lastLufs,
                lastTruePeakDb = track.lastTruePeakDb,
                lastClippingCount = track.lastClippingCount,
                artist = track.artist,
                album = track.album,
                genre = track.genre,
                isFavorite = track.isFavorite,
                lastPlayedAt = track.lastPlayedAt,
                playCount = track.playCount
            )
        )
        true
    }

    /**
     * LOT 3 — Replaces [track]'s file ONLY after [outputFile] passes validation & backup.
     * On any error, the original file is guaranteed intact and rolled back.
     */
    suspend fun applySafeDestructiveReplace(
        track: AudioTrackItem,
        outputFile: File,
        keepBackup: Boolean,
        operationLabel: String
    ): com.example.core.storage.SafeReplaceResult = withContext(Dispatchers.IO) {
        val original = File(track.filePath)
        val result = com.example.core.storage.SafeWriteModeEngine.replaceWithRollback(
            originalFile = original,
            candidateFile = outputFile,
            backupDir = storage.backupsDir,
            rootGuard = storage.dataRoot,
            journalFile = storage.writeModeJournalFile,
            keepBackup = keepBackup,
            operationLabel = operationLabel
        )
        if (result.ok && result.validation != null) {
            db.audioTrackDao().insert(
                AudioTrackEntity(
                    id = track.id,
                    displayName = track.displayName,
                    filePath = original.absolutePath,
                    sourceUri = track.sourceUri,
                    format = track.format,
                    codec = track.codec,
                    sampleRate = track.sampleRate,
                    bitDepth = track.bitDepth,
                    channels = track.channels,
                    durationMs = result.validation.durationMs.takeIf { it > 0L } ?: track.durationMs,
                    sizeBytes = result.validation.sizeBytes,
                    sha256 = result.validation.sha256,
                    folderCategory = track.folderCategory,
                    isProcessed = true,
                    parentTrackId = track.parentTrackId,
                    importedAt = track.importedAt,
                    lastLufs = track.lastLufs,
                    lastTruePeakDb = track.lastTruePeakDb,
                    lastClippingCount = track.lastClippingCount,
                    artist = track.artist,
                    album = track.album,
                    genre = track.genre,
                    isFavorite = track.isFavorite,
                    lastPlayedAt = track.lastPlayedAt,
                    playCount = track.playCount
                )
            )
        }
        result
    }

    suspend fun deleteReport(id: Long) = withContext(Dispatchers.IO) {
        db.reportDao().deleteById(id)
    }

    // --- LOT 4: Room-backed Batch Queue persistence ---
    suspend fun persistBatchQueue(module: ModuleType, items: List<BatchQueueItem>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val entities = items.mapIndexed { idx, item ->
            com.example.data.db.BatchQueueItemEntity(
                trackId = item.trackId,
                displayName = item.displayName,
                moduleName = module.name,
                status = item.status.name,
                progress = item.progress,
                outputPath = item.outputPath.orEmpty(),
                message = item.message,
                position = idx,
                updatedAt = now
            )
        }
        db.batchQueueDao().clearAll()
        if (entities.isNotEmpty()) {
            db.batchQueueDao().insertAll(entities)
        }
    }

    suspend fun loadPersistedBatchQueue(): Pair<ModuleType, List<BatchQueueItem>>? = withContext(Dispatchers.IO) {
        val rows = db.batchQueueDao().getAll()
        if (rows.isEmpty()) return@withContext null
        val modName = rows.first().moduleName
        val module = ModuleType.entries.firstOrNull { it.name == modName } ?: ModuleType.MASTER
        val items = rows.map { row ->
            val status = BatchItemStatus.entries.firstOrNull { it.name == row.status } ?: BatchItemStatus.PENDING
            BatchQueueItem(
                trackId = row.trackId,
                displayName = row.displayName,
                status = status,
                progress = row.progress,
                outputPath = row.outputPath.takeIf { it.isNotBlank() },
                message = row.message
            )
        }
        module to items
    }

    suspend fun clearPersistedBatchQueue() = withContext(Dispatchers.IO) {
        db.batchQueueDao().clearAll()
    }

    suspend fun toggleTrackFavorite(trackId: Long, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        if (trackId > 0L) db.audioTrackDao().updateFavorite(trackId, isFavorite)
    }

    suspend fun recordTrackPlayed(trackId: Long) = withContext(Dispatchers.IO) {
        if (trackId > 0L) db.audioTrackDao().recordPlayed(trackId, System.currentTimeMillis())
    }

    suspend fun updateTrackMetadataFields(trackId: Long, artist: String, album: String, genre: String) =
        withContext(Dispatchers.IO) {
            if (trackId > 0L) {
                db.audioTrackDao().updateMetadataFields(trackId, artist.trim(), album.trim(), genre.trim())
            }
        }

    suspend fun createPlaylist(name: String, description: String = "", coverUri: String = ""): Long =
        withContext(Dispatchers.IO) {
            db.playlistDao().insertPlaylist(
                PlaylistEntity(
                    name = name.trim().ifBlank { "Playlist" },
                    description = description.trim(),
                    coverUri = coverUri
                )
            )
        }

    suspend fun renamePlaylist(playlistId: Long, name: String, description: String = "") =
        withContext(Dispatchers.IO) {
            val clean = name.trim().ifBlank { "Playlist" }
            db.playlistDao().renamePlaylist(playlistId, clean, description.trim())
        }

    suspend fun updatePlaylistCover(playlistId: Long, coverUri: String) = withContext(Dispatchers.IO) {
        db.playlistDao().updatePlaylistCover(playlistId, coverUri)
    }

    suspend fun duplicatePlaylist(playlistId: Long, newName: String? = null): Long = withContext(Dispatchers.IO) {
        val original = db.playlistDao().getPlaylistById(playlistId)
        val copyName = (newName?.trim().takeIf { !it.isNullOrBlank() }
            ?: "${original?.name ?: "Playlist"} (Copie)")
        val newId = db.playlistDao().insertPlaylist(
            PlaylistEntity(
                name = copyName,
                description = original?.description.orEmpty(),
                coverUri = original?.coverUri.orEmpty()
            )
        )
        val refs = db.playlistDao().getPlaylistRefsOnce(playlistId)
        refs.forEachIndexed { idx, ref ->
            db.playlistDao().addTrackToPlaylist(
                PlaylistTrackCrossRef(
                    playlistId = newId,
                    trackId = ref.trackId,
                    position = idx
                )
            )
        }
        newId
    }

    suspend fun addTrackToPlaylist(playlistId: Long, trackId: Long) = withContext(Dispatchers.IO) {
        val nextPos = db.playlistDao().maxPosition(playlistId) + 1
        db.playlistDao().addTrackToPlaylist(
            PlaylistTrackCrossRef(playlistId = playlistId, trackId = trackId, position = nextPos)
        )
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) = withContext(Dispatchers.IO) {
        db.playlistDao().removeTrackFromPlaylist(playlistId, trackId)
    }

    suspend fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) = withContext(Dispatchers.IO) {
        val refs = db.playlistDao().getPlaylistRefsOnce(playlistId).toMutableList()
        if (fromIndex !in refs.indices || toIndex !in refs.indices || fromIndex == toIndex) return@withContext
        val moved = refs.removeAt(fromIndex)
        refs.add(toIndex, moved)
        refs.forEachIndexed { idx, ref ->
            db.playlistDao().updateTrackPosition(playlistId, ref.trackId, idx)
        }
    }

    suspend fun getPlaylistTracksOnce(playlistId: Long): List<AudioTrackItem> = withContext(Dispatchers.IO) {
        val refs = db.playlistDao().getPlaylistRefsOnce(playlistId)
        refs.mapNotNull { ref -> db.audioTrackDao().getById(ref.trackId)?.toDomain() }
    }

    suspend fun createPlaylistFromAlbum(albumName: String, trackIds: List<Long>): Long = withContext(Dispatchers.IO) {
        val newId = createPlaylist(
            name = albumName.trim().ifBlank { "Album Playlist" },
            description = "Créée depuis l'album $albumName"
        )
        trackIds.distinct().forEachIndexed { idx, tid ->
            db.playlistDao().addTrackToPlaylist(
                PlaylistTrackCrossRef(playlistId = newId, trackId = tid, position = idx)
            )
        }
        newId
    }

    data class PlaylistAlbumExportPreview(
        val playlistName: String,
        val trackCount: Int,
        val totalBytes: Long,
        val targetDirectory: String,
        val plannedFileNames: List<String>
    )

    suspend fun previewPlaylistAsAlbum(
        playlistId: Long,
        albumName: String
    ): PlaylistAlbumExportPreview = withContext(Dispatchers.IO) {
        val playlist = db.playlistDao().getPlaylistById(playlistId)
        val tracks = getPlaylistTracksOnce(playlistId)
        val safeAlbum = PathSecurity.sanitizeFileName(albumName.ifBlank { playlist?.name ?: "Album" }, "Album")
        val targetDir = File(File(storage.outputDir, "Albums"), safeAlbum)
        val planned = tracks.mapIndexed { idx, t ->
            val num = (idx + 1).toString().padStart(2, '0')
            val stem = PathSecurity.sanitizeBaseName(t.displayName)
            val ext = File(t.filePath).extension.ifBlank { t.format.lowercase() }.ifBlank { "wav" }
            "${num}_${stem}.$ext"
        }
        PlaylistAlbumExportPreview(
            playlistName = playlist?.name ?: "Playlist",
            trackCount = tracks.size,
            totalBytes = tracks.sumOf { it.sizeBytes },
            targetDirectory = targetDir.absolutePath,
            plannedFileNames = planned
        )
    }

    /**
     * Non-destructive export of a Playlist into UAO-DATA/OUTPUT/Albums/<SafeAlbumName>/.
     * Original audio files are strictly preserved untouched.
     */
    suspend fun exportPlaylistAsAlbum(
        playlistId: Long,
        albumName: String,
        artistName: String = "",
        coverPathOrUri: String = ""
    ): Pair<List<AudioTrackItem>, File> = withContext(Dispatchers.IO) {
        val playlist = db.playlistDao().getPlaylistById(playlistId)
        val sourceTracks = getPlaylistTracksOnce(playlistId)
        require(sourceTracks.isNotEmpty()) { "La playlist est vide." }

        val resolvedAlbum = albumName.trim().ifBlank { playlist?.name ?: "UAO Album" }
        val safeAlbumDirName = PathSecurity.sanitizeFileName(resolvedAlbum, "UAO_Album")
        val albumsRoot = PathSecurity.resolveSafeChild(storage.outputDir, "Albums").apply { mkdirs() }
        val albumDir = PathSecurity.resolveSafeChild(albumsRoot, safeAlbumDirName).apply { mkdirs() }

        val exportedItems = mutableListOf<AudioTrackItem>()
        sourceTracks.forEachIndexed { idx, track ->
            val src = File(track.filePath)
            if (!src.exists()) return@forEachIndexed
            val trackNum = (idx + 1).toString().padStart(2, '0')
            val stem = PathSecurity.sanitizeBaseName(track.displayName)
            val ext = src.extension.ifBlank { "wav" }.lowercase()
            val targetFile = PathSecurity.uniqueNonOverwritingFile(albumDir, "${trackNum}_${stem}.$ext")
            val tempFile = storage.createTempFile("album_exp_${trackNum}", ext)
            val resolvedArtist = artistName.trim().ifBlank { track.artist }
            try {
                if (WavCodec.isWavFile(src)) {
                    val existing = readExistingMetadata(track)
                    val draft = existing.copy(
                        title = existing.title.ifBlank { stem },
                        artist = resolvedArtist,
                        album = resolvedAlbum,
                        trackNumber = (idx + 1).toString()
                    )
                    MetadataEditor.writeWavMetadataCopy(src, tempFile, draft)
                } else {
                    src.inputStream().buffered(32 * 1024).use { inp ->
                        tempFile.outputStream().buffered(32 * 1024).use { out ->
                            inp.copyTo(out, 32 * 1024)
                            out.flush()
                        }
                    }
                }
                PathSecurity.atomicCreateNew(tempFile, targetFile, storage.dataRoot)
                val item = indexLocalFile(
                    file = targetFile,
                    displayName = targetFile.name,
                    sourceUri = "",
                    category = "OUTPUT",
                    isProcessed = true,
                    parentId = track.id,
                    artistOverride = resolvedArtist,
                    albumOverride = resolvedAlbum,
                    genreOverride = track.genre
                )
                exportedItems.add(item)
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }

        if (coverPathOrUri.isNotBlank()) {
            val coverTemp = storage.createTempFile("album_cover", "png")
            val coverTarget = PathSecurity.uniqueNonOverwritingFile(albumDir, "cover.png")
            try {
                val srcCoverFile = File(coverPathOrUri)
                if (srcCoverFile.exists() && srcCoverFile.isFile) {
                    srcCoverFile.copyTo(coverTemp, overwrite = true)
                    PathSecurity.atomicCreateNew(coverTemp, coverTarget, storage.dataRoot)
                } else {
                    val uri = Uri.parse(coverPathOrUri)
                    storage.appContext.contentResolver.openInputStream(uri)?.use { inp ->
                        coverTemp.outputStream().use { out -> inp.copyTo(out) }
                    }
                    if (coverTemp.exists() && coverTemp.length() > 0L) {
                        PathSecurity.atomicCreateNew(coverTemp, coverTarget, storage.dataRoot)
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (coverTemp.exists()) coverTemp.delete()
            }
        }

        persistReport(
            module = ModuleType.EXPORT,
            inputName = playlist?.name ?: resolvedAlbum,
            inputPath = "",
            outputName = albumDir.name,
            outputPath = albumDir.absolutePath,
            status = "SUCCESS",
            summary = "Album \"$resolvedAlbum\" exporté (${exportedItems.size} piste(s), originaux préservés).",
            paramsJson = JSONObject().apply {
                put("mode", "PLAYLIST_TO_ALBUM")
                put("album", resolvedAlbum)
                put("artist", artistName.trim())
                put("trackCount", exportedItems.size)
            },
            before = null,
            after = null
        )
        exportedItems to albumDir
    }

    suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        db.playlistDao().clearPlaylistTracks(playlistId)
        db.playlistDao().deletePlaylistById(playlistId)
    }

    suspend fun registerWatchedFolder(treeUri: String, displayName: String): Long = withContext(Dispatchers.IO) {
        db.watchedFolderDao().insert(WatchedFolderEntity(treeUri = treeUri, displayName = displayName))
    }

    suspend fun removeWatchedFolder(id: Long) = withContext(Dispatchers.IO) {
        db.watchedFolderDao().deleteById(id)
    }

    suspend fun runLibraryHealthScan(tracks: List<AudioTrackItem>): com.example.core.library.LibraryHealthSummary =
        withContext(Dispatchers.IO) {
            com.example.core.library.LibraryDiagnostics.scanLibrary(tracks)
        }

    fun observePlaylistTrackIds(playlistId: Long): Flow<List<Long>> =
        db.playlistDao().observeTrackIds(playlistId)

    suspend fun markWatchedFolderScanned(id: Long) = withContext(Dispatchers.IO) {
        db.watchedFolderDao().markScanned(id, System.currentTimeMillis())
    }

    suspend fun importAudioFromTree(
        treeUri: Uri,
        existingSourceUris: Set<String>,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val candidates = storage.listAudioDocumentUris(treeUri)
        val newUris = candidates.filter { it.toString() !in existingSourceUris }
        var imported = 0
        newUris.forEachIndexed { idx, uri ->
            if (isCancelled()) return@withContext imported
            onProgress(idx + 1, newUris.size)
            try {
                importAudioFromUri(uri)
                imported++
            } catch (_: Exception) {
                // Skip single unreadable file without aborting folder scan
            }
        }
        imported
    }

    suspend fun persistReport(
        module: ModuleType,
        inputName: String,
        inputPath: String,
        outputName: String,
        outputPath: String,
        status: String,
        summary: String,
        paramsJson: JSONObject,
        before: AnalysisResult?,
        after: AnalysisResult?,
        errorMessage: String = ""
    ): Pair<Long, String> {
        val originalPreserved = paramsJson.optString("write_mode") != "destructive_replace"
        val json = UaoJsonReportBuilder.buildOperationReportJson(
            module = module,
            inputName = inputName,
            outputName = outputName,
            status = status,
            summary = summary,
            parameters = paramsJson,
            before = before,
            after = after,
            errorMessage = errorMessage,
            originalPreserved = originalPreserved
        )
        val reportFile = storage.writeJsonReportFile("uao_${module.id}", json)
        val entity = OperationReportEntity(
            moduleId = module.id,
            moduleTitle = "${module.number} · ${module.title}",
            inputName = inputName,
            inputPath = inputPath,
            outputName = outputName,
            outputPath = outputPath,
            status = status,
            summary = summary,
            parametersJson = paramsJson.toString(),
            metricsBeforeJson = before?.let { UaoJsonReportBuilder.analysisToJson(it).toString() } ?: "",
            metricsAfterJson = after?.let { UaoJsonReportBuilder.analysisToJson(it).toString() } ?: "",
            fullReportJson = json,
            reportFilePath = reportFile.absolutePath,
            errorMessage = errorMessage,
            timestamp = System.currentTimeMillis()
        )
        val id = db.reportDao().insert(entity)
        return id to json
    }

    // --- Phase 3: Artist Profiles & Non-Destructive Quick Tag ---
    suspend fun seedDefaultArtistProfilesIfEmpty() = withContext(Dispatchers.IO) {
        if (db.artistProfileDao().count() > 0) return@withContext
        // MFTH Studio is seeded purely as an optional, editable reference preset (isDefault = false)
        db.artistProfileDao().upsert(ArtistProfileTemplates.mfthStudioReference().toEntity())
    }

    suspend fun saveArtistProfile(profile: ArtistProfile): Long = withContext(Dispatchers.IO) {
        val cleaned = profile.copy(
            profileName = profile.profileName.trim().ifBlank { "Untitled Profile" },
            artistName = profile.artistName.trim(),
            stageName = profile.stageName.trim(),
            legalName = profile.legalName.trim(),
            studio = profile.studio.trim(),
            label = profile.label.trim(),
            copyright = profile.copyright.trim(),
            rightsOwner = profile.rightsOwner.trim(),
            country = profile.country.trim(),
            city = profile.city.trim(),
            year = profile.year.trim(),
            primaryGenre = profile.primaryGenre.trim(),
            secondaryGenres = profile.secondaryGenres.trim(),
            defaultAlbum = profile.defaultAlbum.trim(),
            composer = profile.composer.trim(),
            producer = profile.producer.trim(),
            masteringEngineer = profile.masteringEngineer.trim(),
            comment = profile.comment.trim(),
            signature = profile.signature.trim(),
            language = profile.language.trim().ifBlank { "fr" }
        )
        if (cleaned.isDefault) {
            db.artistProfileDao().clearDefaultFlags()
        }
        db.artistProfileDao().upsert(cleaned.toEntity())
    }

    suspend fun duplicateArtistProfile(profile: ArtistProfile): Long = withContext(Dispatchers.IO) {
        val copy = profile.copy(
            id = 0,
            profileName = "${profile.profileName} (Copy)",
            isDefault = false,
            isReferencePreset = false
        )
        db.artistProfileDao().upsert(copy.toEntity())
    }

    suspend fun setDefaultArtistProfile(id: Long?) = withContext(Dispatchers.IO) {
        db.artistProfileDao().clearDefaultFlags()
        if (id != null && id > 0L) {
            db.artistProfileDao().setDefaultFlag(id)
        }
    }

    suspend fun deleteArtistProfile(id: Long) = withContext(Dispatchers.IO) {
        db.artistProfileDao().deleteById(id)
    }

    suspend fun readExistingMetadata(track: AudioTrackItem): MetadataDraft = withContext(Dispatchers.IO) {
        val file = File(track.filePath)
        val info = MediaDecoder.probe(file)
        val wavMeta = try {
            if (WavCodec.isWavFile(file)) WavCodec.readHeader(file).metadata else emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        MetadataDraft(
            title = wavMeta["title"] ?: info.title.ifBlank { PathSecurity.sanitizeBaseName(track.displayName) },
            artist = wavMeta["artist"] ?: info.artist,
            album = wavMeta["album"] ?: info.album,
            genre = wavMeta["genre"] ?: info.genre,
            year = wavMeta["year"] ?: info.year,
            trackNumber = wavMeta["trackNumber"] ?: "",
            comment = wavMeta["comment"] ?: ""
        )
    }

    suspend fun previewQuickTag(
        tracks: List<AudioTrackItem>,
        profile: ArtistProfile,
        overwriteExisting: Boolean = false
    ): List<QuickTagPreviewItem> = withContext(Dispatchers.IO) {
        tracks.map { track ->
            val existing = readExistingMetadata(track)
            QuickTagPlanner.planForTrack(track.id, track.displayName, existing, profile, overwriteExisting)
        }
    }

    suspend fun applyQuickTag(
        tracks: List<AudioTrackItem>,
        profile: ArtistProfile,
        overwriteExisting: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        var written = 0
        tracks.forEach { track ->
            val existing = readExistingMetadata(track)
            val preview = QuickTagPlanner.planForTrack(track.id, track.displayName, existing, profile, overwriteExisting)
            if (preview.fieldsToApply.isNotEmpty()) {
                writeMetadataCopy(track, preview.draft)
                written++
            }
        }
        written
    }

    private fun AudioTrackEntity.toDomain() = AudioTrackItem(
        id = id, displayName = displayName, filePath = filePath, sourceUri = sourceUri,
        format = format, codec = codec, sampleRate = sampleRate, bitDepth = bitDepth,
        channels = channels, durationMs = durationMs, sizeBytes = sizeBytes, sha256 = sha256,
        folderCategory = folderCategory, isProcessed = isProcessed, parentTrackId = parentTrackId,
        importedAt = importedAt, lastLufs = lastLufs, lastTruePeakDb = lastTruePeakDb,
        lastClippingCount = lastClippingCount,
        artist = artist, album = album, genre = genre,
        isFavorite = isFavorite, lastPlayedAt = lastPlayedAt, playCount = playCount
    )

    private fun ArtistProfileEntity.toDomain() = ArtistProfile(
        id = id, profileName = profileName, artistName = artistName, stageName = stageName,
        legalName = legalName, studio = studio, label = label, copyright = copyright,
        rightsOwner = rightsOwner, country = country, city = city, year = year,
        primaryGenre = primaryGenre, secondaryGenres = secondaryGenres, defaultAlbum = defaultAlbum,
        composer = composer, producer = producer, masteringEngineer = masteringEngineer,
        comment = comment, signature = signature, language = language,
        defaultArtworkUri = defaultArtworkUri, musicBrainzArtistId = musicBrainzArtistId,
        isDefault = isDefault, isReferencePreset = isReferencePreset
    )

    private data class QuadCleanResult(
        val before: AnalysisResult,
        val after: AnalysisResult,
        val stats: CleanStats,
        val qa: com.example.core.qa.QualityCheckReport
    )

    private data class PipelineRunResult(
        val before: AnalysisResult,
        val after: AnalysisResult,
        val stages: List<String>,
        val qaPassed: Boolean
    )

    suspend fun embedMetadataWatermark(
        track: AudioTrackItem,
        payload: String
    ): WatermarkResult = withContext(Dispatchers.IO) {
        val existing = readExistingMetadata(track)
        val marker = "UAO-WM:$payload"
        val updatedComment = listOf(existing.comment, marker).filter { it.isNotBlank() }.joinToString(" · ")
        val (newItem, message) = writeMetadataCopy(track, existing.copy(comment = updatedComment))
        WatermarkResult(
            mode = "EMBED · LAYER A",
            fileName = newItem?.displayName ?: track.displayName,
            payload = payload,
            detected = true,
            confidence = 1.0,
            strengthDb = 0.0,
            outputPath = newItem?.filePath,
            outputSha256 = newItem?.sha256,
            details = "$message — Tag: $marker"
        )
    }

    suspend fun detectMetadataWatermark(
        track: AudioTrackItem,
        expectedPayload: String
    ): WatermarkResult = withContext(Dispatchers.IO) {
        val existing = readExistingMetadata(track)
        val needle = "UAO-WM:$expectedPayload"
        val matched = existing.comment.contains(needle, ignoreCase = false)
        WatermarkResult(
            mode = "DETECT · LAYER A",
            fileName = track.displayName,
            payload = expectedPayload,
            detected = matched,
            confidence = if (matched) 1.0 else 0.0,
            strengthDb = 0.0,
            details = if (matched) "Found metadata watermark tag \"$needle\"." else "Tag \"$needle\" not present in RIFF INFO comment."
        )
    }

    suspend fun embedAudibleWatermarkCue(
        track: AudioTrackItem,
        payload: String,
        isCancelled: () -> Boolean = { false }
    ): WatermarkResult = withContext(Dispatchers.IO) {
        val src = File(track.filePath)
        val hashBefore = PathSecurity.sha256(src)
        val base = PathSecurity.sanitizeBaseName(track.displayName)
        val target = storage.createUniqueOutputFile("${base}_wm_audible.wav")
        val temp = storage.createTempFile("wm_aud", "wav")
        try {
            withDecodedWav(src, isCancelled) { wav, _, _ ->
                val header = WavCodec.readHeader(wav)
                val sr = header.sampleRate
                val ch = header.channels
                val cueFrames = (sr * 0.22).toInt().coerceAtLeast(1024)
                val totalFrames = header.totalFrames
                val cueStart = (totalFrames - cueFrames - sr / 5).coerceAtLeast(0L)
                val gainLin = FftProcessor.dbToLinear(-24.0)
                WavCodec.StreamingWavWriter(temp, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
                    val outBuf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(wav, chunkFrames = 1024) { _, data, framesRead, offset ->
                        if (isCancelled()) throw InterruptedException("Audible watermark cue canceled")
                        for (f in 0 until framesRead) {
                            val frameIdx = offset + f
                            val cueDelta = frameIdx - cueStart
                            var chime = 0.0
                            if (cueDelta in 0 until cueFrames) {
                                val t = cueDelta.toDouble() / cueFrames.toDouble()
                                val env = kotlin.math.sin(t * Math.PI)
                                val freq = if (t < 0.5) 880.0 else 1320.0
                                chime = env * gainLin * kotlin.math.sin(2.0 * Math.PI * freq * cueDelta / sr)
                            }
                            val idx = f * ch
                            for (c in 0 until ch) {
                                outBuf[idx + c] = (data[idx + c] + chime).coerceIn(-1.0, 1.0)
                            }
                        }
                        writer.writeInterleaved(outBuf, framesRead)
                        true
                    }
                }
            }
            PathSecurity.atomicCommit(temp, target, storage.dataRoot)
            val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, target)
            if (!qa.sourceIntegrityOk) throw SecurityException("Source integrity mismatch after audible cue")
            val indexed = indexLocalFile(target, target.name, "", "OUTPUT", true, track.id)
            persistReport(
                ModuleType.WATERMARK, track.displayName, track.filePath, indexed.displayName, indexed.filePath,
                "SUCCESS", "Audible ID cue (-24 dB tail chime) embedded on copy.",
                JSONObject().apply { put("mode", "EMBED_AUDIBLE_CUE"); put("payload", payload); put("qaPassed", qa.passed) },
                null, null
            )
            WatermarkResult(
                mode = "EMBED · LAYER B",
                fileName = target.name,
                payload = payload,
                detected = true,
                confidence = 1.0,
                strengthDb = -24.0,
                outputPath = target.absolutePath,
                outputSha256 = indexed.sha256,
                details = "Subtle -24 dB audible chime added near tail on new copy (original untouched)."
            )
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    suspend fun saveV7FingerprintHistory(profile: com.example.core.fingerprint.AudioFingerprintProfile): Long =
        withContext(Dispatchers.IO) {
            db.fingerprintHistoryDao().insert(
                FingerprintHistoryEntity(
                    profileId = profile.id,
                    fileName = profile.fileName,
                    filePath = profile.filePath,
                    fileSha256 = profile.fileSha256,
                    compactCode = profile.compactCode,
                    localSignatureHex = profile.localSignatureHex,
                    durationMs = profile.durationMs,
                    acoustId = profile.acoustId.orEmpty(),
                    musicBrainzRecordingId = profile.musicBrainzRecordingId.orEmpty(),
                    mfthReferenceProtected = profile.mfthReferenceProtected,
                    createdAt = profile.createdAt
                )
            )
        }

    suspend fun saveV7AuditReport(
        report: com.example.core.reports.ComprehensiveAuditReport,
        jobId: String,
        bundle: com.example.core.reports.AuditExportBundle,
        canonicalMasterPath: String,
        canonicalMasterSha256: String
    ): Long = withContext(Dispatchers.IO) {
        db.v7AuditReportDao().insert(
            V7AuditReportEntity(
                reportId = report.reportId,
                jobId = jobId,
                sourceFileName = report.sourceFileName,
                finalStatus = report.finalVerdictStatus,
                sectionCount = report.sections.size,
                canonicalMasterPath = canonicalMasterPath,
                canonicalMasterSha256 = canonicalMasterSha256,
                jsonPath = bundle.jsonFile.absolutePath,
                txtPath = bundle.txtFile.absolutePath,
                pdfPath = bundle.pdfFile.absolutePath,
                createdAt = report.generatedAtMs
            )
        )
    }

    private fun ArtistProfile.toEntity() = ArtistProfileEntity(
        id = id, profileName = profileName, artistName = artistName, stageName = stageName,
        legalName = legalName, studio = studio, label = label, copyright = copyright,
        rightsOwner = rightsOwner, country = country, city = city, year = year,
        primaryGenre = primaryGenre, secondaryGenres = secondaryGenres, defaultAlbum = defaultAlbum,
        composer = composer, producer = producer, masteringEngineer = masteringEngineer,
        comment = comment, signature = signature, language = language,
        defaultArtworkUri = defaultArtworkUri, musicBrainzArtistId = musicBrainzArtistId,
        isDefault = isDefault, isReferencePreset = isReferencePreset,
        updatedAt = System.currentTimeMillis()
    )
}
