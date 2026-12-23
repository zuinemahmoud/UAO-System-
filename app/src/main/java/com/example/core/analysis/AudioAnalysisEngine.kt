package com.example.core.analysis

import com.example.core.audio.FlacDecoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.MetadataProvenance
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.FftProcessor
import com.example.core.models.AnalysisResult
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

enum class FindingStatus(val badge: String) {
    VERIFIE("Vérifié"),
    DETECTE("Détecté"),
    ESTIME("Estimé"),
    NON_DISPONIBLE("Non disponible"),
    NON_TESTE("Non testé"),
    ECHEC("Échec")
}

enum class FindingSeverity {
    INFO,
    WARNING,
    CRITICAL
}

data class ForensicFinding(
    val code: String,
    val title: String,
    val status: FindingStatus,
    val severity: FindingSeverity,
    val measuredValue: String,
    val recommendation: String
)

data class ContainerForensicReport(
    val fileName: String,
    val filePath: String,
    val fileExtension: String,
    val detectedContainer: String,
    val detectedCodec: String,
    val detectedMime: String,
    val extensionMismatch: Boolean,
    val isLossless: Boolean,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val bitDepth: Int,
    val bitrateKbps: Int,
    val totalFrames: Long,
    val totalSamples: Long,
    val sha256: String,
    val presentTagSummary: Map<String, String>,
    val channelsProvenance: MetadataProvenance = MetadataProvenance.UNKNOWN,
    val bitDepthProvenance: MetadataProvenance = MetadataProvenance.UNKNOWN,
    val bitrateProvenance: MetadataProvenance = MetadataProvenance.UNKNOWN
) {
    fun displayBitDepth(): String = if (bitDepth > 0) "$bitDepth-bit" else "Non disponible"
    fun displayChannels(): String = when {
        channels <= 0 -> "Non disponible"
        channels == 1 -> "1 (Mono)"
        channels == 2 -> "2 (Stereo)"
        else -> "$channels ch"
    }
    fun displayBitrate(): String = if (bitrateKbps > 0) "$bitrateKbps kbps" else "Non disponible"
}

data class AcousticForensicMetrics(
    val lufsIntegrated: Double,
    val lufsMomentaryMax: Double,
    val lufsShortTermMax: Double,
    val loudnessRangeLu: Double,
    val truePeakDbtp: Double,
    val samplePeakDbfs: Double,
    val rmsDbfs: Double,
    val dynamicRangeDb: Double,
    val crestFactorDb: Double,
    val dcOffsetLinear: Double,
    val dcOffsetDb: Double,
    val clippingSamples: Long,
    val clippingEvents: Int,
    val potentialClippingSamples: Long,
    val leadingSilenceMs: Long,
    val trailingSilenceMs: Long,
    val totalSilenceMs: Long,
    val spectrumBandsDb: List<Double>,
    val stereoBalanceDb: Double,
    val stereoCorrelation: Double,
    val stereoWidthRatio: Double,
    val noiseFloorDbfs: Double,
    val hum50HzRatio: Double,
    val hum60HzRatio: Double,
    val clickTransientsDetected: Int
)

data class ForensicAudioReport(
    val container: ContainerForensicReport,
    val metrics: AcousticForensicMetrics,
    val baseAnalysis: AnalysisResult,
    val objectiveFindings: List<ForensicFinding>,
    val aiInterpretations: List<String> = emptyList()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("container", JSONObject().apply {
            put("fileName", container.fileName)
            put("fileExtension", container.fileExtension)
            put("detectedContainer", container.detectedContainer)
            put("detectedCodec", container.detectedCodec)
            put("detectedMime", container.detectedMime)
            put("extensionMismatch", container.extensionMismatch)
            put("isLossless", container.isLossless)
            put("sizeBytes", container.sizeBytes)
            put("durationMs", container.durationMs)
            put("sampleRate", container.sampleRate)
            put("channels", container.channels)
            put("bitDepth", container.bitDepth)
            put("bitrateKbps", container.bitrateKbps)
            put("totalFrames", container.totalFrames)
            put("totalSamples", container.totalSamples)
            put("sha256", container.sha256)
            put("channelsProvenance", container.channelsProvenance.name)
            put("bitDepthProvenance", container.bitDepthProvenance.name)
            put("bitrateProvenance", container.bitrateProvenance.name)
        })
        put("metrics", JSONObject().apply {
            put("lufsIntegrated", metrics.lufsIntegrated)
            put("lufsMomentaryMax", metrics.lufsMomentaryMax)
            put("lufsShortTermMax", metrics.lufsShortTermMax)
            put("lra", metrics.loudnessRangeLu)
            put("truePeakDbtp", metrics.truePeakDbtp)
            put("samplePeakDbfs", metrics.samplePeakDbfs)
            put("rmsDbfs", metrics.rmsDbfs)
            put("dynamicRangeDb", metrics.dynamicRangeDb)
            put("crestFactorDb", metrics.crestFactorDb)
            put("dcOffsetLinear", metrics.dcOffsetLinear)
            put("clippingSamples", metrics.clippingSamples)
            put("potentialClippingSamples", metrics.potentialClippingSamples)
            put("leadingSilenceMs", metrics.leadingSilenceMs)
            put("trailingSilenceMs", metrics.trailingSilenceMs)
            put("stereoBalanceDb", metrics.stereoBalanceDb)
            put("stereoCorrelation", metrics.stereoCorrelation)
            put("stereoWidthRatio", metrics.stereoWidthRatio)
            put("noiseFloorDbfs", metrics.noiseFloorDbfs)
            put("hum50HzRatio", metrics.hum50HzRatio)
            put("hum60HzRatio", metrics.hum60HzRatio)
            put("clickTransientsDetected", metrics.clickTransientsDetected)
        })
        put("objectiveFindings", JSONArray().apply {
            objectiveFindings.forEach { f ->
                put(JSONObject().apply {
                    put("code", f.code)
                    put("title", f.title)
                    put("status", f.status.badge)
                    put("severity", f.severity.name)
                    put("measuredValue", f.measuredValue)
                    put("recommendation", f.recommendation)
                })
            }
        })
        put("aiInterpretations", JSONArray(aiInterpretations))
    }
}

/**
 * V7 Complete Forensic Audio Analysis Engine.
 * Strictly separates verified objective container/DSP measurements from optional AI estimates.
 */
object AudioAnalysisEngine {

    private const val NEAR_CLIP_LINEAR = 0.960 // ~ -0.35 dBFS potential inter-sample / limiter risk

    fun inspectContainer(file: File): ContainerForensicReport {
        val magicFormat = detectMagicContainer(file)
        val info = MediaDecoder.probe(file)
        val ext = file.extension.lowercase()

        val expectedExtValid = when (magicFormat) {
            "WAV" -> ext == "wav" || ext == "wave"
            "FLAC" -> ext == "flac"
            "OGG/OPUS" -> ext == "opus" || ext == "ogg"
            "MP3" -> ext == "mp3"
            "AAC/M4A" -> ext in setOf("m4a", "mp4", "aac")
            else -> true
        }
        val detectedContainer = if (magicFormat != "UNKNOWN") magicFormat else info.format
        val detectedMime = when (detectedContainer) {
            "WAV" -> "audio/wav"
            "FLAC" -> "audio/flac"
            "MP3" -> "audio/mpeg"
            "OGG/OPUS" -> "audio/ogg"
            "AAC/M4A" -> "audio/mp4"
            else -> info.codec
        }
        val isLossless = detectedContainer == "WAV" || detectedContainer == "FLAC"
        val totalFrames = if (detectedContainer == "WAV" && WavCodec.isWavFile(file)) {
            WavCodec.readHeader(file).totalFrames
        } else {
            (info.durationMs * info.sampleRate.toLong()) / 1000L
        }
        val tags = buildMap {
            if (info.title.isNotBlank()) put("title", info.title)
            if (info.artist.isNotBlank()) put("artist", info.artist)
            if (info.album.isNotBlank()) put("album", info.album)
            if (info.genre.isNotBlank()) put("genre", info.genre)
            if (info.year.isNotBlank()) put("year", info.year)
        }

        return ContainerForensicReport(
            fileName = file.name,
            filePath = file.absolutePath,
            fileExtension = ext,
            detectedContainer = detectedContainer,
            detectedCodec = info.codec,
            detectedMime = detectedMime,
            extensionMismatch = (!expectedExtValid && magicFormat != "UNKNOWN") || info.extensionMismatch,
            isLossless = isLossless,
            sizeBytes = file.length(),
            durationMs = info.durationMs,
            sampleRate = info.sampleRate,
            channels = info.channels,
            bitDepth = info.bitDepth,
            bitrateKbps = info.bitrateKbps,
            totalFrames = totalFrames,
            totalSamples = if (info.channels > 0) totalFrames * info.channels.toLong() else 0L,
            sha256 = PathSecurity.sha256(file),
            presentTagSummary = tags,
            channelsProvenance = info.channelsProvenance,
            bitDepthProvenance = info.bitDepthProvenance,
            bitrateProvenance = info.bitrateProvenance
        )
    }

    fun analyzeFile(
        sourceFile: File,
        tempDir: File,
        isCancelled: () -> Boolean = { false }
    ): ForensicAudioReport {
        val container = inspectContainer(sourceFile)
        var tempWav: File? = null
        val decodedWav: File = when {
            WavCodec.isWavFile(sourceFile) -> sourceFile
            else -> {
                tempDir.mkdirs()
                val tmp = File.createTempFile("uao_forensic_", ".wav", tempDir).also { tempWav = it }
                when (container.detectedContainer) {
                    "FLAC" -> FlacDecoder.decodeFlacToWav(sourceFile, tmp, isCancelled)
                    "OGG/OPUS" -> OggOpusEncoder.decodeOggOpusToWav(sourceFile, tmp, isCancelled)
                    else -> MediaDecoder.decodeToTempWav(sourceFile, tmp, isCancelled)
                }
                tmp
            }
        }

        try {
            val baseAnalysis = AudioAnalyzer.analyzeWav(
                wavFile = decodedWav,
                originalFile = sourceFile,
                isLossyDecoded = !container.isLossless,
                isCancelled = isCancelled
            )
            val detail = measureExtendedAcoustics(decodedWav, isCancelled)

            val metrics = AcousticForensicMetrics(
                lufsIntegrated = baseAnalysis.lufsIntegrated,
                lufsMomentaryMax = maxOf(baseAnalysis.lufsShortTermMax, detail.momentaryMaxLufs),
                lufsShortTermMax = baseAnalysis.lufsShortTermMax,
                loudnessRangeLu = baseAnalysis.loudnessRangeLu,
                truePeakDbtp = baseAnalysis.truePeakDbtp,
                samplePeakDbfs = baseAnalysis.samplePeakDbfs,
                rmsDbfs = baseAnalysis.rmsDbfs,
                dynamicRangeDb = (baseAnalysis.samplePeakDbfs - baseAnalysis.rmsDbfs).coerceAtLeast(0.0),
                crestFactorDb = baseAnalysis.crestFactorDb,
                dcOffsetLinear = baseAnalysis.dcOffsetLinear,
                dcOffsetDb = baseAnalysis.dcOffsetDb,
                clippingSamples = baseAnalysis.clippingSamples,
                clippingEvents = baseAnalysis.clippingEvents,
                potentialClippingSamples = detail.potentialClippingSamples,
                leadingSilenceMs = detail.leadingSilenceMs,
                trailingSilenceMs = detail.trailingSilenceMs,
                totalSilenceMs = baseAnalysis.totalSilenceMs,
                spectrumBandsDb = baseAnalysis.spectrumBandsDb,
                stereoBalanceDb = detail.stereoBalanceDb,
                stereoCorrelation = baseAnalysis.stereoCorrelation,
                stereoWidthRatio = detail.stereoWidthRatio,
                noiseFloorDbfs = detail.noiseFloorDbfs,
                hum50HzRatio = detail.hum50HzRatio,
                hum60HzRatio = detail.hum60HzRatio,
                clickTransientsDetected = detail.clickTransientsDetected
            )

            val findings = buildObjectiveFindings(container, metrics)
            return ForensicAudioReport(
                container = container,
                metrics = metrics,
                baseAnalysis = baseAnalysis.copy(
                    format = container.detectedContainer,
                    codec = container.detectedCodec
                ),
                objectiveFindings = findings
            )
        } finally {
            tempWav?.let { if (it.exists()) it.delete() }
        }
    }

    private data class ExtendedDetail(
        val potentialClippingSamples: Long,
        val leadingSilenceMs: Long,
        val trailingSilenceMs: Long,
        val stereoBalanceDb: Double,
        val stereoWidthRatio: Double,
        val noiseFloorDbfs: Double,
        val hum50HzRatio: Double,
        val hum60HzRatio: Double,
        val clickTransientsDetected: Int,
        val momentaryMaxLufs: Double
    )

    private fun measureExtendedAcoustics(wavFile: File, isCancelled: () -> Boolean): ExtendedDetail {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        var potentialClips = 0L
        var sumL2 = 0.0
        var sumR2 = 0.0
        var sumMid2 = 0.0
        var sumSide2 = 0.0

        val silenceLin = FftProcessor.dbToLinear(-54.0)
        var firstNonSilentFrame = -1L
        var lastNonSilentFrame = -1L

        val blockFrames = (sr * 0.1).toInt().coerceAtLeast(160)
        var blockSq = 0.0
        var blockSamples = 0
        val blockRmsDbList = ArrayList<Double>(256)

        // Click / transient slew detector (short spike vs running abs average)
        var envAbs = 0.0
        var prevMono = 0.0
        var clickCount = 0

        // Single middle/representative FFT window of 4096 samples for 50/60 Hz hum analysis
        val humFftSize = 4096
        val humBuf = DoubleArray(humFftSize)
        var humFill = 0
        val humStartFrame = ((totalFrames - humFftSize) / 2L).coerceAtLeast(0L)

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, data, framesRead, offset ->
            if (isCancelled()) throw InterruptedException("Forensic measurement canceled")
            for (f in 0 until framesRead) {
                val frameIdx = offset + f
                var frameMax = 0.0
                var mono = 0.0
                for (c in 0 until ch) {
                    val s = data[f * ch + c]
                    val a = abs(s)
                    if (a >= NEAR_CLIP_LINEAR) potentialClips++
                    if (a > frameMax) frameMax = a
                    mono += s
                    blockSq += s * s
                    blockSamples++
                }
                mono /= ch.toDouble()

                if (frameMax > silenceLin) {
                    if (firstNonSilentFrame < 0L) firstNonSilentFrame = frameIdx
                    lastNonSilentFrame = frameIdx
                }

                if (ch >= 2) {
                    val l = data[f * ch]
                    val r = data[f * ch + 1]
                    sumL2 += l * l
                    sumR2 += r * r
                    val m = 0.5 * (l + r)
                    val side = 0.5 * (l - r)
                    sumMid2 += m * m
                    sumSide2 += side * side
                } else {
                    sumL2 += mono * mono
                    sumR2 += mono * mono
                    sumMid2 += mono * mono
                }

                val diff = abs(mono - prevMono)
                prevMono = mono
                if (frameIdx > 16 && diff > 0.35 && diff > envAbs * 8.5 + 0.05) {
                    clickCount++
                }
                envAbs = envAbs * 0.995 + abs(mono) * 0.005

                if (frameIdx >= humStartFrame && humFill < humFftSize) {
                    humBuf[humFill++] = mono
                }

                if (blockSamples >= blockFrames * ch) {
                    val rms = sqrt(blockSq / blockSamples.toDouble())
                    blockRmsDbList.add(FftProcessor.linearToDb(rms))
                    blockSq = 0.0
                    blockSamples = 0
                }
            }
            true
        }

        val leadingMs = if (firstNonSilentFrame > 0L) (firstNonSilentFrame * 1000L) / sr else if (firstNonSilentFrame < 0L) header.durationMs else 0L
        val trailingMs = if (lastNonSilentFrame >= 0L) ((totalFrames - 1L - lastNonSilentFrame) * 1000L) / sr else 0L

        val rmsL = sqrt((sumL2 / totalFrames.toDouble()).coerceAtLeast(1e-18))
        val rmsR = sqrt((sumR2 / totalFrames.toDouble()).coerceAtLeast(1e-18))
        val balanceDb = (FftProcessor.linearToDb(rmsL) - FftProcessor.linearToDb(rmsR)).coerceIn(-24.0, 24.0)
        val stereoWidth = if (sumMid2 > 1e-15) (sqrt(sumSide2) / sqrt(sumMid2)).coerceIn(0.0, 2.0) else 0.0

        val sortedBlocks = blockRmsDbList.filter { it > -96.0 }.sorted()
        val noiseFloorDb = if (sortedBlocks.isNotEmpty()) {
            sortedBlocks[(sortedBlocks.size * 0.10).toInt().coerceIn(0, sortedBlocks.lastIndex)]
        } else -96.0

        val momentaryMaxDb = (sortedBlocks.maxOrNull() ?: -70.0)
        val (hum50, hum60) = computeHumRatios(humBuf, humFill, sr)

        return ExtendedDetail(
            potentialClippingSamples = potentialClips,
            leadingSilenceMs = leadingMs,
            trailingSilenceMs = trailingMs,
            stereoBalanceDb = balanceDb,
            stereoWidthRatio = stereoWidth,
            noiseFloorDbfs = noiseFloorDb,
            hum50HzRatio = hum50,
            hum60HzRatio = hum60,
            clickTransientsDetected = clickCount,
            momentaryMaxLufs = momentaryMaxDb
        )
    }

    private fun computeHumRatios(buf: DoubleArray, len: Int, sr: Int): Pair<Double, Double> {
        if (len < 1024) return 0.0 to 0.0
        val padded = DoubleArray(4096)
        val copyLen = minOf(len, 4096)
        for (i in 0 until copyLen) padded[i] = buf[i]
        val mag = FftProcessor.magnitudeSpectrum(padded)
        fun peakNear(targetHz: Double): Double {
            val bin = ((targetHz * 4096.0) / sr.toDouble()).roundToInt().coerceIn(2, mag.size - 3)
            val center = maxOf(mag[bin - 1], mag[bin], mag[bin + 1])
            val neighbor = ((mag.getOrNull(bin - 3) ?: 0.0) + (mag.getOrNull(bin + 3) ?: 0.0)) * 0.5
            return if (neighbor > 1e-6 && center > 1e-4) (center / neighbor) else 0.0
        }
        return peakNear(50.0) to peakNear(60.0)
    }

    private fun buildObjectiveFindings(
        c: ContainerForensicReport,
        m: AcousticForensicMetrics
    ): List<ForensicFinding> {
        val list = mutableListOf<ForensicFinding>()

        if (c.extensionMismatch) {
            list.add(
                ForensicFinding(
                    code = "CONTAINER_MISMATCH",
                    title = "Extension mismatch with real container",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = ".${c.fileExtension} vs ${c.detectedContainer}",
                    recommendation = "Rename or export explicitly into canonical ${c.detectedContainer} container."
                )
            )
        } else {
            list.add(
                ForensicFinding(
                    code = "CONTAINER_VERIFIED",
                    title = "Container & codec integrity",
                    status = FindingStatus.VERIFIE,
                    severity = FindingSeverity.INFO,
                    measuredValue = "${c.detectedContainer} (${c.detectedCodec}) · ${c.sampleRate}Hz ${c.bitDepth}-bit ${c.channels}ch",
                    recommendation = if (c.isLossless) "Lossless source verified." else "Lossy container; transcoding to lossless cannot recover discarded harmonics."
                )
            )
        }

        if (m.clippingSamples > 0L) {
            list.add(
                ForensicFinding(
                    code = "HARD_CLIPPING",
                    title = "Digital sample clipping",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.CRITICAL,
                    measuredValue = "${m.clippingSamples} samples (${m.clippingEvents} events)",
                    recommendation = "Apply AudioCleaner de-clip + headroom trim before mastering."
                )
            )
        } else if (m.potentialClippingSamples > 0L || m.truePeakDbtp > -0.3) {
            list.add(
                ForensicFinding(
                    code = "TRUE_PEAK_HOT",
                    title = "Inter-sample / True Peak clipping risk",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = "TP ${"%.2f".format(m.truePeakDbtp)} dBTP · near-clip ${m.potentialClippingSamples}",
                    recommendation = "Set true-peak limiter ceiling <= -1.0 dBTP."
                )
            )
        }

        if (abs(m.dcOffsetLinear) > 0.005) {
            list.add(
                ForensicFinding(
                    code = "DC_OFFSET",
                    title = "DC offset bias",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = "${"%.4f".format(m.dcOffsetLinear)} (${"%.1f".format(m.dcOffsetDb)} dBFS)",
                    recommendation = "Enable DC removal + sub-rumble high-pass filter."
                )
            )
        }

        if (m.hum50HzRatio > 3.2 || m.hum60HzRatio > 3.2) {
            val hz = if (m.hum50HzRatio >= m.hum60HzRatio) "50 Hz" else "60 Hz"
            val ratio = maxOf(m.hum50HzRatio, m.hum60HzRatio)
            list.add(
                ForensicFinding(
                    code = "MAINS_HUM",
                    title = "Mains hum peak ($hz)",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = "$hz ratio ${"%.1f".format(ratio)}x vs floor",
                    recommendation = "Enable targeted $hz De-Hum notch filtering."
                )
            )
        }

        if (abs(m.stereoBalanceDb) > 1.5 && c.channels >= 2) {
            list.add(
                ForensicFinding(
                    code = "STEREO_IMBALANCE",
                    title = "L/R channel energy imbalance",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = "${"%.2f".format(m.stereoBalanceDb)} dB L-R",
                    recommendation = "Review stereo pan/trim before final master."
                )
            )
        }

        if (m.stereoCorrelation < 0.0 && c.channels >= 2) {
            list.add(
                ForensicFinding(
                    code = "PHASE_CORRELATION",
                    title = "Negative stereo phase correlation",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.CRITICAL,
                    measuredValue = "${"%.2f".format(m.stereoCorrelation)}",
                    recommendation = "Tighten low-end mono-maker and reduce stereo widening."
                )
            )
        }

        if (m.leadingSilenceMs > 600L || m.trailingSilenceMs > 800L) {
            list.add(
                ForensicFinding(
                    code = "EDGE_SILENCE",
                    title = "Excess leading/trailing silence",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.INFO,
                    measuredValue = "Head ${m.leadingSilenceMs}ms · Tail ${m.trailingSilenceMs}ms",
                    recommendation = "Trim head/tail silence safely without cutting reverb tails."
                )
            )
        }

        if (m.lufsIntegrated > -8.5 && m.crestFactorDb < 6.5) {
            list.add(
                ForensicFinding(
                    code = "OVER_COMPRESSED",
                    title = "High loudness / reduced micro-dynamics",
                    status = FindingStatus.DETECTE,
                    severity = FindingSeverity.WARNING,
                    measuredValue = "${"%.1f".format(m.lufsIntegrated)} LUFS · Crest ${"%.1f".format(m.crestFactorDb)} dB",
                    recommendation = "Skip aggressive compression/limiting to avoid further crushing dynamics."
                )
            )
        }

        return list
    }

    private fun detectMagicContainer(file: File): String {
        if (!file.exists() || file.length() < 12L) return "UNKNOWN"
        return try {
            val head = ByteArray(12)
            file.inputStream().use { it.read(head) }
            val ascii4 = String(head, 0, 4, Charsets.US_ASCII)
            val ascii8_12 = String(head, 8, 4, Charsets.US_ASCII)
            val ascii4_8 = String(head, 4, 4, Charsets.US_ASCII)
            when {
                ascii4 == "RIFF" && ascii8_12 == "WAVE" -> "WAV"
                ascii4 == "fLaC" -> "FLAC"
                ascii4 == "OggS" -> "OGG/OPUS"
                ascii4 == "ID3" || ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0) -> "MP3"
                ascii4_8 == "ftyp" -> "AAC/M4A"
                else -> if (OggOpusEncoder.probeOggOpus(file) != null) "OGG/OPUS" else "UNKNOWN"
            }
        } catch (_: Exception) {
            "UNKNOWN"
        }
    }
}
