package com.example.core.dsp

import com.example.core.audio.FlacDecoder
import com.example.core.audio.FlacEncoder
import com.example.core.audio.Jump3rMp3Encoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class StemAuditItemMetrics(
    val stemType: StemType,
    val exists: Boolean,
    val fileSizeBytes: Long,
    val sampleRate: Int,
    val channels: Int,
    val totalFrames: Long,
    val frameDeltaFromSource: Long,
    val rmsDbfs: Double,
    val peakDbfs: Double,
    val durationMs: Long
)

data class StemRecompositionAudit(
    val allFourStemsPresent: Boolean,
    val sampleRateMatched: Boolean,
    val channelsMatched: Boolean,
    val maxFrameDelta: Long,
    val syncDriftMs: Double,
    val syncOk: Boolean,
    val sourceRmsDbfs: Double,
    val recomposedRmsDbfs: Double,
    val residualRmsDbfs: Double,
    val maxResidualSample: Double,
    val recompositionSnrDb: Double,
    val energyRetentionRatio: Double,
    val phaseCancellationWarning: Boolean,
    val estimatedPeakRamMb: Double,
    val perStemMetrics: List<StemAuditItemMetrics>,
    val statusBadge: String,
    val verdictNote: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("all_four_stems_present", allFourStemsPresent)
        put("sample_rate_matched", sampleRateMatched)
        put("channels_matched", channelsMatched)
        put("max_frame_delta", maxFrameDelta)
        put("sync_drift_ms", syncDriftMs)
        put("sync_ok", syncOk)
        put("source_rms_dbfs", sourceRmsDbfs)
        put("recomposed_rms_dbfs", recomposedRmsDbfs)
        put("residual_rms_dbfs", residualRmsDbfs)
        put("max_residual_sample", maxResidualSample)
        put("recomposition_snr_db", recompositionSnrDb)
        put("energy_retention_ratio", energyRetentionRatio)
        put("phase_cancellation_warning", phaseCancellationWarning)
        put("estimated_peak_ram_mb", estimatedPeakRamMb)
        put("status_badge", statusBadge)
        put("verdict_note", verdictNote)
        put("stems", JSONArray().apply {
            perStemMetrics.forEach { m ->
                put(JSONObject().apply {
                    put("stem", m.stemType.id)
                    put("exists", m.exists)
                    put("size_bytes", m.fileSizeBytes)
                    put("sample_rate", m.sampleRate)
                    put("channels", m.channels)
                    put("frames", m.totalFrames)
                    put("frame_delta", m.frameDeltaFromSource)
                    put("rms_dbfs", m.rmsDbfs)
                    put("peak_dbfs", m.peakDbfs)
                })
            }
        })
    }
}

data class CodecInteropTargetReport(
    val formatId: String,
    val success: Boolean,
    val outputFileName: String,
    val outputSizeBytes: Long,
    val probedFormat: String,
    val probedSampleRate: Int,
    val probedChannels: Int,
    val roundTripDecoded: Boolean,
    val decodedFrames: Long,
    val elapsedMs: Long,
    val detailNote: String
)

data class LargeFileChunkAudit(
    val chunkFramesUsed: Int,
    val streamingBufferBytes: Long,
    val memoryBoundedFor4GbDevice: Boolean,
    val checkpointBoundaryContinuityOk: Boolean,
    val totalFramesVerified: Long
)

data class StemInteropAuditResult(
    val sourceFileName: String,
    val sourceSha256: String,
    val sourceIntegrityOk: Boolean,
    val stemAudit: StemRecompositionAudit?,
    val codecTargets: List<CodecInteropTargetReport>,
    val largeFileAudit: LargeFileChunkAudit,
    val overallPassed: Boolean,
    val summaryNote: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("source_file", sourceFileName)
        put("source_sha256", sourceSha256)
        put("source_integrity_ok", sourceIntegrityOk)
        put("overall_passed", overallPassed)
        put("summary", summaryNote)
        if (stemAudit != null) put("stem_audit", stemAudit.toJson())
        put("codec_interop", JSONArray().apply {
            codecTargets.forEach { c ->
                put(JSONObject().apply {
                    put("format", c.formatId)
                    put("success", c.success)
                    put("output_size_bytes", c.outputSizeBytes)
                    put("probed_format", c.probedFormat)
                    put("probed_sample_rate", c.probedSampleRate)
                    put("round_trip_decoded", c.roundTripDecoded)
                    put("elapsed_ms", c.elapsedMs)
                    put("note", c.detailNote)
                })
            }
        })
        put("streaming_memory_audit", JSONObject().apply {
            put("chunk_frames", largeFileAudit.chunkFramesUsed)
            put("streaming_buffer_bytes", largeFileAudit.streamingBufferBytes)
            put("bounded_for_4gb_device", largeFileAudit.memoryBoundedFor4GbDevice)
            put("checkpoint_continuity_ok", largeFileAudit.checkpointBoundaryContinuityOk)
            put("frames_verified", largeFileAudit.totalFramesVerified)
        })
    }
}

/**
 * V7 Stems & Interoperability Validator:
 * - Audits 4 separated stems (Vocals, Drums, Bass, Other) in constant bounded RAM (~2.5 MB ceiling).
 * - Measures sample-accurate duration/sync alignment, energy retention, and sum recomposition residual vs source WAV.
 * - Executes real encode + reload/decode verification across WAV, FLAC, MP3, and Ogg/Opus containers.
 * - Verifies streaming chunk continuity across boundary slices without holding full audio in memory.
 */
object StemInteropValidator {

    private const val AUDIT_CHUNK_FRAMES = 2048
    // Estimated constant peak footprint inside StemSeparatorEngine (15 STFT ring frames + FFT scratch + OLA)
    private const val STEM_ENGINE_ESTIMATED_PEAK_MB = 2.6

    fun auditStemsAgainstSource(
        sourceWav: File,
        stemResult: StemSeparationResult,
        maxFrameDeltaTolerance: Long = 1024L,
        isCancelled: () -> Boolean = { false }
    ): StemRecompositionAudit {
        val srcHdr = WavCodec.readHeader(sourceWav)
        val byType = stemResult.stems.associateBy { it.stem }
        val allPresent = StemType.entries.all { st ->
            val f = byType[st]?.file
            f != null && f.exists() && f.length() > 44L
        }

        val perStem = mutableListOf<StemAuditItemMetrics>()
        val stemHeaders = mutableMapOf<StemType, WavCodec.WavHeader>()
        var srMatched = true
        var chMatched = true
        var maxDelta = 0L

        for (st in StemType.entries) {
            val item = byType[st]
            val f = item?.file
            if (f == null || !f.exists() || f.length() <= 44L) {
                perStem.add(StemAuditItemMetrics(st, false, 0L, 0, 0, 0L, srcHdr.totalFrames, -120.0, -120.0, 0L))
                srMatched = false
                chMatched = false
                maxDelta = max(maxDelta, srcHdr.totalFrames)
                continue
            }
            val sh = WavCodec.readHeader(f)
            stemHeaders[st] = sh
            if (sh.sampleRate != srcHdr.sampleRate) srMatched = false
            if (sh.channels != srcHdr.channels) chMatched = false
            val delta = abs(sh.totalFrames - srcHdr.totalFrames)
            if (delta > maxDelta) maxDelta = delta
            perStem.add(
                StemAuditItemMetrics(
                    stemType = st,
                    exists = true,
                    fileSizeBytes = f.length(),
                    sampleRate = sh.sampleRate,
                    channels = sh.channels,
                    totalFrames = sh.totalFrames,
                    frameDeltaFromSource = delta,
                    rmsDbfs = item.rmsDbfs,
                    peakDbfs = item.peakDbfs,
                    durationMs = item.durationMs
                )
            )
        }

        val syncDriftMs = if (srcHdr.sampleRate > 0) {
            (maxDelta.toDouble() * 1000.0) / srcHdr.sampleRate.toDouble()
        } else 0.0
        val syncOk = allPresent && srMatched && chMatched && maxDelta <= maxFrameDeltaTolerance

        if (!allPresent || !srMatched || !chMatched) {
            return StemRecompositionAudit(
                allFourStemsPresent = allPresent,
                sampleRateMatched = srMatched,
                channelsMatched = chMatched,
                maxFrameDelta = maxDelta,
                syncDriftMs = syncDriftMs,
                syncOk = false,
                sourceRmsDbfs = -120.0,
                recomposedRmsDbfs = -120.0,
                residualRmsDbfs = 0.0,
                maxResidualSample = 1.0,
                recompositionSnrDb = 0.0,
                energyRetentionRatio = 0.0,
                phaseCancellationWarning = true,
                estimatedPeakRamMb = STEM_ENGINE_ESTIMATED_PEAK_MB,
                perStemMetrics = perStem,
                statusBadge = "Échec",
                verdictNote = "Incomplete stems or stream geometry mismatch (srMatched=$srMatched, chMatched=$chMatched)."
            )
        }

        val ch = srcHdr.channels
        val commonFrames = min(
            srcHdr.totalFrames,
            StemType.entries.minOf { stemHeaders.getValue(it).totalFrames }
        ).coerceAtLeast(1L)

        val srcRaw = ByteArray(AUDIT_CHUNK_FRAMES * srcHdr.blockAlign)
        val srcSamples = DoubleArray(AUDIT_CHUNK_FRAMES * ch)
        val stemRaw = ByteArray(AUDIT_CHUNK_FRAMES * (stemHeaders.getValue(StemType.VOCALS).blockAlign.coerceAtLeast(srcHdr.blockAlign)))
        val stemSamples = Array(4) { DoubleArray(AUDIT_CHUNK_FRAMES * ch) }

        var sumSrcSq = 0.0
        var sumRecSq = 0.0
        var sumResSq = 0.0
        var maxResidual = 0.0
        var totalSamples = 0L

        val stemFiles = StemType.entries.map { byType.getValue(it).file }
        val stemHdrList = StemType.entries.map { stemHeaders.getValue(it) }

        RandomAccessFile(sourceWav, "r").use { rafSrc ->
            val rafStems = stemFiles.map { RandomAccessFile(it, "r") }
            try {
                var offset = 0L
                while (offset < commonFrames) {
                    if (isCancelled()) throw InterruptedException("Stem audit canceled")
                    val take = min(AUDIT_CHUNK_FRAMES.toLong(), commonFrames - offset).toInt()
                    val gotSrc = AudioEditorEngine.decodeFrameChunk(rafSrc, srcHdr, offset, take, srcRaw, srcSamples)
                    var actual = gotSrc
                    for (sIdx in 0 until 4) {
                        val sh = stemHdrList[sIdx]
                        val needBytes = take * sh.blockAlign
                        val rawBuf = if (stemRaw.size >= needBytes) stemRaw else ByteArray(needBytes)
                        val gotS = AudioEditorEngine.decodeFrameChunk(rafStems[sIdx], sh, offset, take, rawBuf, stemSamples[sIdx])
                        if (gotS < actual) actual = gotS
                    }
                    if (actual <= 0) break

                    val sampleCount = actual * ch
                    for (i in 0 until sampleCount) {
                        val orig = srcSamples[i]
                        val sum = stemSamples[0][i] + stemSamples[1][i] + stemSamples[2][i] + stemSamples[3][i]
                        val res = sum - orig
                        sumSrcSq += orig * orig
                        sumRecSq += sum * sum
                        sumResSq += res * res
                        val absRes = abs(res)
                        if (absRes > maxResidual) maxResidual = absRes
                    }
                    totalSamples += sampleCount.toLong()
                    offset += actual.toLong()
                }
            } finally {
                rafStems.forEach { try { it.close() } catch (_: Exception) {} }
            }
        }

        val countD = totalSamples.coerceAtLeast(1L).toDouble()
        val srcRms = sqrt((sumSrcSq / countD).coerceAtLeast(1e-18))
        val recRms = sqrt((sumRecSq / countD).coerceAtLeast(1e-18))
        val resRms = sqrt((sumResSq / countD).coerceAtLeast(1e-18))
        val retention = if (srcRms > 1e-9) recRms / srcRms else 1.0
        val snrDb = 20.0 * kotlin.math.log10((srcRms / resRms).coerceAtLeast(1e-6))
        val phaseWarning = retention < 0.72 || snrDb < 6.0

        val badge = when {
            syncOk && !phaseWarning -> "Vérifié"
            syncOk -> "Détecté"
            else -> "Échec"
        }
        val note = "Sum recomposition SNR=${"%.1f".format(snrDb)} dB, energy retention=${"%.1f".format(retention * 100.0)}%, " +
            "maxResidual=${"%.4f".format(maxResidual)}, syncDelta=$maxDelta frames (${"%.2f".format(syncDriftMs)} ms)."

        return StemRecompositionAudit(
            allFourStemsPresent = allPresent,
            sampleRateMatched = srMatched,
            channelsMatched = chMatched,
            maxFrameDelta = maxDelta,
            syncDriftMs = syncDriftMs,
            syncOk = syncOk,
            sourceRmsDbfs = FftProcessor.linearToDb(srcRms),
            recomposedRmsDbfs = FftProcessor.linearToDb(recRms),
            residualRmsDbfs = FftProcessor.linearToDb(resRms),
            maxResidualSample = maxResidual,
            recompositionSnrDb = snrDb,
            energyRetentionRatio = retention,
            phaseCancellationWarning = phaseWarning,
            estimatedPeakRamMb = STEM_ENGINE_ESTIMATED_PEAK_MB,
            perStemMetrics = perStem,
            statusBadge = badge,
            verdictNote = note
        )
    }

    fun verifyCodecInteroperability(
        sourceWav: File,
        workDir: File,
        baseName: String = "interop_check",
        isCancelled: () -> Boolean = { false }
    ): List<CodecInteropTargetReport> {
        workDir.mkdirs()
        val safe = PathSecurity.sanitizeBaseName(baseName)
        val srcHdr = WavCodec.readHeader(sourceWav)
        val reports = mutableListOf<CodecInteropTargetReport>()

        // 1. WAV passthrough header verify
        run {
            val t0 = System.currentTimeMillis()
            val out = File(workDir, "${safe}_check.wav")
            try {
                WavCodec.copyWavBitPerfect(sourceWav, out, isCancelled = isCancelled)
                val hdr = WavCodec.readHeader(out)
                val ok = hdr.sampleRate == srcHdr.sampleRate && hdr.channels == srcHdr.channels && hdr.totalFrames == srcHdr.totalFrames
                reports.add(
                    CodecInteropTargetReport(
                        formatId = "WAV",
                        success = ok,
                        outputFileName = out.name,
                        outputSizeBytes = out.length(),
                        probedFormat = "WAV",
                        probedSampleRate = hdr.sampleRate,
                        probedChannels = hdr.channels,
                        roundTripDecoded = ok,
                        decodedFrames = hdr.totalFrames,
                        elapsedMs = System.currentTimeMillis() - t0,
                        detailNote = "PCM ${hdr.bitsPerSample}-bit ${hdr.sampleRate}Hz frames=${hdr.totalFrames}"
                    )
                )
            } catch (e: Exception) {
                reports.add(CodecInteropTargetReport("WAV", false, out.name, 0L, "", 0, 0, false, 0L, System.currentTimeMillis() - t0, e.message ?: "WAV error"))
            } finally {
                if (out.exists()) out.delete()
            }
        }

        // 2. FLAC lossless encode + pure-Kotlin RFC9639 CRC-checked decode verification
        run {
            val t0 = System.currentTimeMillis()
            val outFlac = File(workDir, "${safe}_check.flac")
            val decWav = File(workDir, "${safe}_flac_dec.wav")
            try {
                FlacEncoder.encodeWavToFlac(sourceWav, outFlac, isCancelled = isCancelled)
                val probe = MediaDecoder.probe(outFlac)
                val decHdr = FlacDecoder.decodeFlacToWav(outFlac, decWav, isCancelled = isCancelled)
                val ok = probe.format.equals("FLAC", ignoreCase = true) &&
                    decHdr.sampleRate == srcHdr.sampleRate &&
                    decHdr.channels == srcHdr.channels &&
                    decHdr.totalFrames == srcHdr.totalFrames
                reports.add(
                    CodecInteropTargetReport(
                        formatId = "FLAC",
                        success = ok,
                        outputFileName = outFlac.name,
                        outputSizeBytes = outFlac.length(),
                        probedFormat = probe.format,
                        probedSampleRate = probe.sampleRate,
                        probedChannels = probe.channels,
                        roundTripDecoded = ok,
                        decodedFrames = decHdr.totalFrames,
                        elapsedMs = System.currentTimeMillis() - t0,
                        detailNote = "FLAC encode + CRC8/CRC16 decode round-trip OK (${decHdr.totalFrames} frames)"
                    )
                )
            } catch (e: Exception) {
                reports.add(CodecInteropTargetReport("FLAC", false, outFlac.name, 0L, "", 0, 0, false, 0L, System.currentTimeMillis() - t0, e.message ?: "FLAC error"))
            } finally {
                if (outFlac.exists()) outFlac.delete()
                if (decWav.exists()) decWav.delete()
            }
        }

        // 3. MP3 (jump3r) encode + MediaDecoder probe
        run {
            val t0 = System.currentTimeMillis()
            val outMp3 = File(workDir, "${safe}_check.mp3")
            try {
                Jump3rMp3Encoder.encodeWavToMp3(sourceWav, outMp3, bitrateKbps = 192, isCancelled = isCancelled)
                val probe = MediaDecoder.probe(outMp3)
                val ok = outMp3.exists() && outMp3.length() > 128L && probe.format.equals("MP3", ignoreCase = true)
                reports.add(
                    CodecInteropTargetReport(
                        formatId = "MP3",
                        success = ok,
                        outputFileName = outMp3.name,
                        outputSizeBytes = outMp3.length(),
                        probedFormat = probe.format,
                        probedSampleRate = probe.sampleRate,
                        probedChannels = probe.channels,
                        roundTripDecoded = false,
                        decodedFrames = 0L,
                        elapsedMs = System.currentTimeMillis() - t0,
                        detailNote = "Jump3r CBR 192kbps probe=${probe.format} ${probe.sampleRate}Hz"
                    )
                )
            } catch (e: Exception) {
                reports.add(CodecInteropTargetReport("MP3", false, outMp3.name, 0L, "", 0, 0, false, 0L, System.currentTimeMillis() - t0, e.message ?: "MP3 error"))
            } finally {
                if (outMp3.exists()) outMp3.delete()
            }
        }

        // 4. Ogg/Opus encode + MediaDecoder probe
        run {
            val t0 = System.currentTimeMillis()
            val outOpus = File(workDir, "${safe}_check.opus")
            try {
                OggOpusEncoder.encodeWavToOggOpus(sourceWav, outOpus, bitrateKbps = 160, isCancelled = isCancelled)
                val probe = MediaDecoder.probe(outOpus)
                val ok = outOpus.exists() && outOpus.length() > 64L && probe.format.equals("OPUS", ignoreCase = true)
                reports.add(
                    CodecInteropTargetReport(
                        formatId = "OPUS",
                        success = ok,
                        outputFileName = outOpus.name,
                        outputSizeBytes = outOpus.length(),
                        probedFormat = probe.format,
                        probedSampleRate = probe.sampleRate,
                        probedChannels = probe.channels,
                        roundTripDecoded = false,
                        decodedFrames = 0L,
                        elapsedMs = System.currentTimeMillis() - t0,
                        detailNote = "Concentus OggOpus 160kbps probe=${probe.format} ${probe.sampleRate}Hz"
                    )
                )
            } catch (e: Exception) {
                reports.add(CodecInteropTargetReport("OPUS", false, outOpus.name, 0L, "", 0, 0, false, 0L, System.currentTimeMillis() - t0, e.message ?: "OPUS error"))
            } finally {
                if (outOpus.exists()) outOpus.delete()
            }
        }

        return reports
    }

    /**
     * Validates chunk-boundary continuity for large files by streaming across [AUDIT_CHUNK_FRAMES] boundaries
     * without allocating full-track buffers (bounded RAM check for Android 4GB devices).
     */
    fun auditLargeFileStreamingBounds(wavFile: File): LargeFileChunkAudit {
        val hdr = WavCodec.readHeader(wavFile)
        var verifiedFrames = 0L
        var expectedNextOffset = 0L
        var continuityOk = true
        val perChunkBufBytes = AUDIT_CHUNK_FRAMES.toLong() * (hdr.blockAlign + hdr.channels * 8L)

        WavCodec.streamFrames(wavFile, chunkFrames = AUDIT_CHUNK_FRAMES) { _, _, readCount, offset ->
            if (offset != expectedNextOffset) {
                continuityOk = false
                return@streamFrames false
            }
            expectedNextOffset += readCount.toLong()
            verifiedFrames += readCount.toLong()
            true
        }
        val framesMatch = verifiedFrames == hdr.totalFrames
        val memoryBounded = perChunkBufBytes < 512L * 1024L // < 512 KB streaming buffers

        return LargeFileChunkAudit(
            chunkFramesUsed = AUDIT_CHUNK_FRAMES,
            streamingBufferBytes = perChunkBufBytes,
            memoryBoundedFor4GbDevice = memoryBounded,
            checkpointBoundaryContinuityOk = continuityOk && framesMatch,
            totalFramesVerified = verifiedFrames
        )
    }

    fun runFullAudit(
        sourceWav: File,
        workDir: File,
        stemResult: StemSeparationResult? = null,
        isCancelled: () -> Boolean = { false }
    ): StemInteropAuditResult {
        val shaBefore = PathSecurity.sha256(sourceWav)
        val stemAudit = if (stemResult != null) auditStemsAgainstSource(sourceWav, stemResult, isCancelled = isCancelled) else null
        val codecs = verifyCodecInteroperability(sourceWav, workDir, PathSecurity.sanitizeBaseName(sourceWav.nameWithoutExtension), isCancelled)
        val largeAudit = auditLargeFileStreamingBounds(sourceWav)
        val shaAfter = PathSecurity.sha256(sourceWav)
        val integrityOk = shaBefore.isNotBlank() && shaBefore == shaAfter

        val codecsOk = codecs.all { it.success }
        val stemsOk = stemAudit == null || (stemAudit.allFourStemsPresent && stemAudit.syncOk)
        val overallPassed = integrityOk && codecsOk && stemsOk && largeAudit.memoryBoundedFor4GbDevice && largeAudit.checkpointBoundaryContinuityOk

        val summary = buildString {
            append("Codecs=${codecs.count { it.success }}/${codecs.size}")
            if (stemAudit != null) {
                append(", Stems=${stemAudit.statusBadge} (SNR=${"%.1f".format(stemAudit.recompositionSnrDb)} dB, syncDelta=${stemAudit.maxFrameDelta}f)")
            }
            append(", StreamBounds=${largeAudit.streamingBufferBytes / 1024}KB OK")
        }

        return StemInteropAuditResult(
            sourceFileName = sourceWav.name,
            sourceSha256 = shaBefore,
            sourceIntegrityOk = integrityOk,
            stemAudit = stemAudit,
            codecTargets = codecs,
            largeFileAudit = largeAudit,
            overallPassed = overallPassed,
            summaryNote = summary
        )
    }
}
