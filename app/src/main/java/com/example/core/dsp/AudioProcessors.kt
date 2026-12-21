package com.example.core.dsp

import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.models.*
import com.example.core.security.PathSecurity
import java.io.File
import kotlin.math.*

/**
 * Module 5 — COMPARE (non-destructive delta computation)
 */
object AudioComparator {
    fun compare(
        trackA: AnalysisResult,
        trackB: AnalysisResult,
        trackC: AnalysisResult? = null
    ): CompareResult = CompareResult(
        trackA = trackA,
        trackB = trackB,
        trackC = trackC,
        lufsDelta = trackB.lufsIntegrated - trackA.lufsIntegrated,
        peakDelta = trackB.samplePeakDbfs - trackA.samplePeakDbfs,
        truePeakDelta = trackB.truePeakDbtp - trackA.truePeakDbtp,
        rmsDelta = trackB.rmsDbfs - trackA.rmsDbfs,
        lraDelta = trackB.loudnessRangeLu - trackA.loudnessRangeLu,
        crestDelta = trackB.crestFactorDb - trackA.crestFactorDb,
        durationDeltaMs = trackB.durationMs - trackA.durationMs,
        clippingDelta = trackB.clippingSamples - trackA.clippingSamples,
        dcDeltaDb = trackB.dcOffsetDb - trackA.dcOffsetDb
    )

    /**
     * Real mean-centered octave-band spectral similarity (0.0 to 1.0) between two analyses.
     */
    fun spectrumSimilarity(bandsA: List<Double>, bandsB: List<Double>): Double {
        val n = minOf(bandsA.size, bandsB.size)
        if (n == 0) return 0.0
        var sumDiffSq = 0.0
        val meanA = bandsA.take(n).average()
        val meanB = bandsB.take(n).average()
        for (i in 0 until n) {
            val d = (bandsA[i] - meanA) - (bandsB[i] - meanB)
            sumDiffSq += d * d
        }
        val rmsDiffDb = sqrt(sumDiffSq / n)
        // 0 dB diff -> 1.0, 12+ dB RMS spectral tilt diff -> ~0.0
        return (1.0 - rmsDiffDb / 14.0).coerceIn(0.0, 1.0)
    }

    /**
     * Computes attenuation-only gain compensation (dB, in -18.0..0.0) so louder tracks
     * match the quietest active LUFS reference without introducing digital clipping.
     */
    fun loudnessMatchGainsDb(lufsValues: List<Double?>): List<Float> {
        val valid = lufsValues.filterNotNull().filter { it > -70.0 && it.isFinite() }
        if (valid.size < 2) return lufsValues.map { 0f }
        val quietest = valid.minOrNull() ?: return lufsValues.map { 0f }
        return lufsValues.map { lufs ->
            if (lufs != null && lufs > -70.0 && lufs.isFinite()) {
                (quietest - lufs).toFloat().coerceIn(-18f, 0f)
            } else {
                0f
            }
        }
    }
}

/**
 * Module 7 — FINGERPRINT / IDENTIFICATION
 * Deterministic local spectral peak-pair acoustic signature generator.
 * Never transmits fingerprints or audio externally.
 */
object AudioFingerprinter {

    private const val FFT_SIZE = 1024

    fun fingerprintWav(
        wavFile: File,
        originalFile: File = wavFile,
        isCancelled: () -> Boolean = { false }
    ): FingerprintResult {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels
        val hopFrames = (sr * 0.25).toInt().coerceAtLeast(1024)
        val frame = DoubleArray(FFT_SIZE)
        var fill = 0
        var framesSinceLast = 0
        val landmarks = StringBuilder()
        var peakCount = 0

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, data, framesRead, _ ->
            if (isCancelled()) throw InterruptedException("Fingerprinting canceled")
            for (f in 0 until framesRead) {
                var mono = 0.0
                for (c in 0 until ch) mono += data[f * ch + c]
                mono /= ch.toDouble()
                if (fill > 0) {
                    frame[fill++] = mono
                    if (fill >= FFT_SIZE) {
                        val mag = FftProcessor.magnitudeSpectrum(frame)
                        // Extract dominant bin in 4 perceptual bands (80..4000 Hz)
                        val bands = listOf(80..300, 300..800, 800..2000, 2000..4500)
                        val bandPeaks = IntArray(4)
                        for ((bi, range) in bands.withIndex()) {
                            val kStart = (range.first * FFT_SIZE / sr).coerceIn(1, mag.size - 1)
                            val kEnd = (range.last * FFT_SIZE / sr).coerceIn(kStart, mag.size - 1)
                            var bestK = kStart
                            var bestV = 0.0
                            for (k in kStart..kEnd) {
                                if (mag[k] > bestV) {
                                    bestV = mag[k]
                                    bestK = k
                                }
                            }
                            if (bestV > 1e-4) {
                                bandPeaks[bi] = bestK
                                peakCount++
                            }
                        }
                        landmarks.append(bandPeaks.joinToString(",")).append(";")
                        fill = 0
                        framesSinceLast = 0
                    }
                } else {
                    framesSinceLast++
                    if (framesSinceLast >= hopFrames) {
                        frame[0] = mono
                        fill = 1
                    }
                }
            }
            true
        }

        val signatureHex = PathSecurity.sha256(landmarks.toString().toByteArray(Charsets.UTF_8))
        val compactCode = signatureHex.take(16).chunked(4).joinToString("-").uppercase()
        return FingerprintResult(
            trackName = originalFile.name,
            algorithm = "UAO-LocalConstellation-FFT1024",
            signatureHex = signatureHex,
            compactCode = compactCode,
            peakCount = peakCount,
            durationMs = header.durationMs,
            sampleRate = sr,
            sha256 = PathSecurity.sha256(originalFile),
            externalFpcalcAvailable = false
        )
    }
}

/**
 * Module 8 — WATERMARK
 * Local spread-spectrum echo-signature watermark embedder & correlator for PCM WAV.
 * Uses a deterministic pseudo-random polarity sequence derived from the user payload string.
 * Note: Clearly distinguished from external `audiowmark` CLI binary (optional/absent).
 */
object AudioWatermarker {

    private const val CARRIER_HZ = 16200.0
    private const val FRAME_SYNC_KEY = "UAO-WM-V2:"

    private fun payloadToBits(payload: String): BooleanArray {
        val hash = PathSecurity.sha256((FRAME_SYNC_KEY + payload.trim()).toByteArray(Charsets.UTF_8))
        val bits = BooleanArray(64)
        for (i in 0 until 64) {
            val nibble = hash[i / 4].digitToInt(16)
            bits[i] = ((nibble shr (3 - (i % 4))) and 1) == 1
        }
        return bits
    }

    private fun carrierFreqFor(sampleRate: Int): Double =
        CARRIER_HZ.coerceAtMost(sampleRate * 0.38)

    fun embedWav(
        inputWav: File,
        outputWav: File,
        payload: String,
        strengthDb: Double = -26.0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): WatermarkResult {
        val cleanPayload = payload.trim().ifBlank { "UAO-MARK" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val alpha = FftProcessor.dbToLinear(strengthDb.coerceIn(-40.0, -14.0))
        val bits = payloadToBits(cleanPayload)
        val chipLen = (sr * 0.04).toInt().coerceAtLeast(256)
        val carrierHz = carrierFreqFor(sr)
        val twoPiF = 2.0 * PI * carrierHz / sr.toDouble()

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Watermark embed canceled")
                val outBuf = DoubleArray(framesRead * ch)
                for (f in 0 until framesRead) {
                    val globalFrame = framesOffset + f
                    val bitIdx = ((globalFrame / chipLen) % bits.size).toInt()
                    val sign = if (bits[bitIdx]) 1.0 else -1.0
                    val pilot = sign * alpha * sin(twoPiF * globalFrame)
                    for (c in 0 until ch) {
                        outBuf[f * ch + c] = (data[f * ch + c] + pilot).coerceIn(-1.0, 1.0)
                    }
                }
                writer.writeInterleaved(outBuf, framesRead)
                onProgress((framesOffset + framesRead).toFloat() / totalFrames.toFloat())
                true
            }
        }

        return WatermarkResult(
            mode = "EMBED",
            fileName = outputWav.name,
            payload = cleanPayload,
            detected = true,
            confidence = 1.0,
            strengthDb = strengthDb,
            outputPath = outputWav.absolutePath,
            outputSha256 = PathSecurity.sha256(outputWav),
            externalAudiowmarkAvailable = false,
            details = "Spread-spectrum BPSK pilot watermark embedded (${carrierHz.toInt()} Hz, gain ${"%.1f".format(strengthDb)} dB). External audiowmark CLI not bundled."
        )
    }

    fun detectWav(
        inputWav: File,
        expectedPayload: String,
        isCancelled: () -> Boolean = { false }
    ): WatermarkResult {
        val cleanPayload = expectedPayload.trim().ifBlank { "UAO-MARK" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val bits = payloadToBits(cleanPayload)
        val chipLen = (sr * 0.04).toInt().coerceAtLeast(256)
        val carrierHz = carrierFreqFor(sr)
        val twoPiF = 2.0 * PI * carrierHz / sr.toDouble()

        val hpf = BiquadFilter.highPass(sr, (carrierHz * 0.72).coerceAtMost(sr * 0.42), q = 0.707)
        var corrSin = 0.0
        var corrCos = 0.0
        var refEnergy = 0.0
        var sigEnergy = 0.0
        var sampleCount = 0L

        WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
            if (isCancelled()) throw InterruptedException("Watermark detect canceled")
            for (f in 0 until framesRead) {
                val globalFrame = framesOffset + f
                val bitIdx = ((globalFrame / chipLen) % bits.size).toInt()
                val sign = if (bits[bitIdx]) 1.0 else -1.0
                var mono = 0.0
                for (c in 0 until ch) mono += data[f * ch + c]
                mono /= ch.toDouble()
                val filtered = hpf.process(mono)
                val angle = twoPiF * globalFrame
                val refS = sign * sin(angle)
                val refC = sign * cos(angle)
                corrSin += filtered * refS
                corrCos += filtered * refC
                refEnergy += refS * refS
                sigEnergy += filtered * filtered
                sampleCount++
            }
            true
        }

        val corrMag = hypot(corrSin, corrCos)
        val normalizedCorr = if (refEnergy > 1e-9 && sigEnergy > 1e-9) {
            corrMag / sqrt(refEnergy * sigEnergy)
        } else 0.0
        val estimatedAmp = if (refEnergy > 1e-9) (corrMag / refEnergy).coerceAtLeast(0.0) else 0.0
        val detected = normalizedCorr > 0.25 && estimatedAmp > 0.002
        val confidence = (normalizedCorr / 0.85).coerceIn(0.0, 1.0)
        return WatermarkResult(
            mode = "DETECT",
            fileName = inputWav.name,
            payload = cleanPayload,
            detected = detected,
            confidence = confidence,
            strengthDb = if (estimatedAmp > 1e-6) FftProcessor.linearToDb(estimatedAmp) else -96.0,
            externalAudiowmarkAvailable = false,
            details = if (detected) {
                "BPSK carrier correlation ${(normalizedCorr * 100.0).let { "%.1f".format(it) }}% (pilot ${"%.1f".format(FftProcessor.linearToDb(estimatedAmp))} dBFS) across $sampleCount samples matched \"$cleanPayload\"."
            } else {
                "No significant match for \"$cleanPayload\" (correlation ${(normalizedCorr * 100.0).let { "%.1f".format(it) }}%)."
            }
        )
    }
}

/**
 * Module 9 — EXPORT / CONVERSION (V4.4 High-Quality Pipeline)
 * - Preserves source sample rate by default (never silently upsamples 44.1 kHz -> 96/192 kHz).
 * - Bit-perfect byte-for-byte WAV passthrough when format/rate/channels/depth match the source.
 * - Single final quantization with TPDF dithering STRICTLY on reduction to 16-bit PCM.
 * - Non-dithered intermediate WAV (24-bit when source > 16-bit) before MediaCodec AAC encode.
 * - Band-limited windowed Hann-sinc anti-aliasing resampler whenever sample rate conversion is needed.
 */
object AudioConverter {

    fun convertWav(
        inputWav: File,
        outputFile: File,
        tempWavForAac: File?,
        params: ExportParams,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): String {
        if (!params.format.supportedNatively) {
            throw UnsupportedOperationException("${params.format.label} requires an optional external encoder (${params.format.note}).")
        }

        val header = WavCodec.readHeader(inputWav)
        val inSr = header.sampleRate
        val inCh = header.channels
        val inBits = header.bitsPerSample
        val outSr = if (params.preserveSourceSampleRate) inSr else params.sampleRate.coerceIn(16000, 96000)
        val outCh = params.channels.coerceIn(1, 2)
        val isWavOut = params.format == ExportFormat.WAV_16 || params.format == ExportFormat.WAV_24
        val isFlac = params.format == ExportFormat.FLAC
        val isAac = params.format == ExportFormat.AAC_M4A
        val isMp3 = params.format == ExportFormat.MP3
        val isOpus = params.format == ExportFormat.OPUS
        val outBits = when (params.format) {
            ExportFormat.WAV_24 -> 24
            ExportFormat.WAV_16 -> 16
            ExportFormat.FLAC -> if (inBits > 16 && params.qualityLevel.wavBitDepthHint == 24) 24 else 16
            else -> if (inBits > 16) 24 else 16 // Clean non-dithered PCM stage for compressed encoders
        }
        val effectiveBitrate = params.bitrateKbps.coerceIn(64, 320)

        // Rule A (V4.4): True bit-perfect WAV passthrough when no transformation is needed.
        val isUntransformedWav = isWavOut &&
            header.audioFormat == 1 &&
            outSr == inSr &&
            outCh == inCh &&
            outBits == inBits

        if (isUntransformedWav) {
            WavCodec.copyWavBitPerfect(
                inputWav = inputWav,
                outputWav = outputFile,
                isCancelled = isCancelled,
                onProgress = { p -> onProgress(p * 0.95f) }
            )
            val verified = MediaDecoder.probe(outputFile)
            onProgress(1f)
            return "Bit-perfect ${verified.format} · ${outBits}-bit · ${verified.sampleRate} Hz · ${verified.channels}ch · ${verified.durationMs} ms"
        }

        val canEncodeDirectlyFromInput = !isWavOut &&
            header.audioFormat == 1 &&
            outSr == inSr &&
            outCh == inCh &&
            (inBits == 16 || inBits == 24) &&
            (!isFlac || outBits == inBits)

        var autoScratchWav: File? = null
        val stagedWav: File = when {
            isWavOut -> outputFile
            canEncodeDirectlyFromInput -> inputWav
            tempWavForAac != null -> tempWavForAac
            else -> File.createTempFile("uao_conv_stage", ".wav", outputFile.parentFile).also { autoScratchWav = it }
        }

        // Rule A (V4.4): Apply TPDF dither STRICTLY when reducing bit depth to 16-bit PCM/FLAC.
        val applyTpdf = (isWavOut || isFlac) && outBits == 16 && inBits > 16 && params.dither

        try {
            if (!canEncodeDirectlyFromInput) {
                val preEncodeScale = if (isWavOut) 0.95f else 0.45f
                if (outSr == inSr) {
                    val totalFrames = header.totalFrames.coerceAtLeast(1L)
                    val outBuf = DoubleArray(2048 * outCh)
                    WavCodec.StreamingWavWriter(stagedWav, outSr, outCh, outBits, dither = applyTpdf).use { writer ->
                        WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                            if (isCancelled()) throw InterruptedException("Export canceled")
                            for (f in 0 until framesRead) {
                                val baseIn = f * inCh
                                val l = data[baseIn]
                                val r = if (inCh >= 2) data[baseIn + 1] else l
                                if (outCh == 1) {
                                    outBuf[f] = ((l + r) * 0.5).coerceIn(-1.0, 1.0)
                                } else {
                                    outBuf[f * 2] = l.coerceIn(-1.0, 1.0)
                                    outBuf[f * 2 + 1] = r.coerceIn(-1.0, 1.0)
                                }
                            }
                            writer.writeInterleaved(outBuf, framesRead)
                            onProgress(preEncodeScale * (framesOffset + framesRead).toFloat() / totalFrames.toFloat())
                            true
                        }
                    }
                } else {
                    // Rule E (V4.4): Windowed Hann-sinc anti-aliasing resampler (offline quality)
                    val stepRatio = inSr.toDouble() / outSr.toDouble()
                    val outFrames = kotlin.math.ceil(header.totalFrames.toDouble() / stepRatio).toLong().coerceAtLeast(1L)
                    val lastFrame = (header.totalFrames - 1L).coerceAtLeast(0L)
                    val halfTaps = if (stepRatio > 1.02) kotlin.math.min(20, kotlin.math.max(10, kotlin.math.ceil(5.0 * stepRatio).toInt())) else 8
                    val cutoff = if (stepRatio > 1.02) (0.90 / stepRatio) else 1.0
                    val span = halfTaps.toDouble()

                    val windowFrames = 4096
                    val rawBuf = ByteArray(windowFrames * header.blockAlign)
                    val sampleBuf = DoubleArray(windowFrames * inCh)
                    var winStart = -1L
                    var winValid = 0

                    java.io.RandomAccessFile(inputWav, "r").use { raf ->
                        fun ensureWindow(lo: Long, hi: Long): Boolean {
                            if (winStart >= 0L && lo >= winStart && hi < winStart + winValid) return true
                            val newStart = lo.coerceIn(0L, lastFrame)
                            val toRead = kotlin.math.min(windowFrames.toLong(), header.totalFrames - newStart).toInt().coerceAtLeast(0)
                            if (toRead <= 0) return false
                            raf.seek(header.dataOffset + newStart * header.blockAlign)
                            val bytesToRead = toRead * header.blockAlign
                            val gotBytes = raf.read(rawBuf, 0, bytesToRead)
                            if (gotBytes <= 0) return false
                            val framesGot = gotBytes / header.blockAlign
                            decodeRawChunk(rawBuf, framesGot * inCh, header, sampleBuf)
                            winStart = newStart
                            winValid = framesGot
                            return framesGot > 0
                        }

                        val outBuf = DoubleArray(2048 * outCh)
                        var outFill = 0
                        WavCodec.StreamingWavWriter(stagedWav, outSr, outCh, outBits, dither = applyTpdf).use { writer ->
                            for (outIdx in 0L until outFrames) {
                                if ((outIdx and 1023L) == 0L) {
                                    if (isCancelled()) throw InterruptedException("Export canceled")
                                    onProgress(preEncodeScale * (outIdx.toFloat() / outFrames.toFloat()))
                                }
                                val srcPos = outIdx.toDouble() * stepRatio
                                val center = kotlin.math.floor(srcPos).toLong()
                                val lo = (center - halfTaps + 1L).coerceAtLeast(0L)
                                val hi = (center + halfTaps).coerceAtMost(lastFrame)
                                if (!ensureWindow(lo, hi)) break

                                var sumL = 0.0
                                var sumR = 0.0
                                var wSum = 0.0
                                for (k in lo..hi) {
                                    val dx = srcPos - k.toDouble()
                                    val sincArg = dx * cutoff
                                    val sinc = if (kotlin.math.abs(sincArg) < 1e-7) 1.0 else kotlin.math.sin(kotlin.math.PI * sincArg) / (kotlin.math.PI * sincArg)
                                    val normWin = (dx / span).coerceIn(-1.0, 1.0)
                                    val hann = 0.5 * (1.0 + kotlin.math.cos(kotlin.math.PI * normWin))
                                    val w = sinc * hann
                                    val rIdx = (k - winStart).toInt().coerceIn(0, (winValid - 1).coerceAtLeast(0))
                                    val sL = sampleBuf[rIdx * inCh]
                                    val sR = if (inCh >= 2) sampleBuf[rIdx * inCh + 1] else sL
                                    sumL += sL * w
                                    sumR += sR * w
                                    wSum += w
                                }
                                val inv = if (kotlin.math.abs(wSum) > 1e-9) 1.0 / wSum else 0.0
                                val l = (sumL * inv).coerceIn(-1.0, 1.0)
                                val r = (sumR * inv).coerceIn(-1.0, 1.0)

                                if (outCh == 1) {
                                    outBuf[outFill] = ((l + r) * 0.5).coerceIn(-1.0, 1.0)
                                } else {
                                    outBuf[outFill * 2] = l
                                    outBuf[outFill * 2 + 1] = r
                                }
                                outFill++
                                if (outFill >= 2048) {
                                    writer.writeInterleaved(outBuf, outFill)
                                    outFill = 0
                                }
                            }
                            if (outFill > 0) writer.writeInterleaved(outBuf, outFill)
                        }
                    }
                }
            }

            val baseProg = if (canEncodeDirectlyFromInput) 0f else 0.45f
            val spanProg = 0.95f - baseProg
            when {
                isAac -> MediaDecoder.encodeWavToAacM4a(
                    wavFile = stagedWav,
                    targetM4a = outputFile,
                    bitrateKbps = effectiveBitrate,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(baseProg + spanProg * p) }
                )
                isFlac -> com.example.core.audio.FlacEncoder.encodeWavToFlac(
                    wavFile = stagedWav,
                    targetFlac = outputFile,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(baseProg + spanProg * p) }
                )
                isMp3 -> com.example.core.audio.Jump3rMp3Encoder.encodeWavToMp3(
                    wavFile = stagedWav,
                    targetMp3 = outputFile,
                    bitrateKbps = effectiveBitrate,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(baseProg + spanProg * p) }
                )
                isOpus -> com.example.core.audio.OggOpusEncoder.encodeWavToOggOpus(
                    wavFile = stagedWav,
                    targetOpus = outputFile,
                    bitrateKbps = effectiveBitrate.coerceAtMost(256),
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(baseProg + spanProg * p) }
                )
            }

            // Verify actual output container
            val verified = MediaDecoder.probe(outputFile)
            val ditherNote = if (applyTpdf) " · TPDF 16-bit" else ""
            val srcNote = when {
                isOpus && outSr != 48000 -> " · Opus 48k Hann-sinc"
                outSr != inSr -> " · Hann-sinc SRC"
                else -> " · source SR preserved"
            }
            onProgress(1f)
            return "Verified ${verified.format} · ${verified.codec} · ${verified.sampleRate} Hz · ${verified.channels}ch · ${verified.durationMs} ms$srcNote$ditherNote"
        } finally {
            autoScratchWav?.delete()
        }
    }

    private fun decodeRawChunk(src: ByteArray, sampleCount: Int, header: WavCodec.WavHeader, dst: DoubleArray) {
        when {
            header.audioFormat == 3 && header.bitsPerSample == 32 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val bits = (src[off].toInt() and 0xFF) or
                        ((src[off + 1].toInt() and 0xFF) shl 8) or
                        ((src[off + 2].toInt() and 0xFF) shl 16) or
                        ((src[off + 3].toInt() and 0xFF) shl 24)
                    val v = java.lang.Float.intBitsToFloat(bits).toDouble()
                    dst[i] = if (v.isFinite()) v else 0.0
                    off += 4
                }
            }
            header.bitsPerSample == 8 -> {
                for (i in 0 until sampleCount) dst[i] = ((src[i].toInt() and 0xFF) - 128) / 128.0
            }
            header.bitsPerSample == 16 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val lo = src[off].toInt() and 0xFF
                    val hi = src[off + 1].toInt()
                    dst[i] = ((hi shl 8) or lo) / 32768.0
                    off += 2
                }
            }
            header.bitsPerSample == 24 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val b0 = src[off].toInt() and 0xFF
                    val b1 = src[off + 1].toInt() and 0xFF
                    val b2 = src[off + 2].toInt()
                    dst[i] = ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
                    off += 3
                }
            }
            header.bitsPerSample == 32 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val v = (src[off].toInt() and 0xFF) or
                        ((src[off + 1].toInt() and 0xFF) shl 8) or
                        ((src[off + 2].toInt() and 0xFF) shl 16) or
                        (src[off + 3].toInt() shl 24)
                    dst[i] = v / 2147483648.0
                    off += 4
                }
            }
        }
    }
}

/**
 * Module 6 — METADATA writer (atomic RIFF LIST/INFO copy for WAV, never touches source).
 */
object MetadataEditor {
    fun writeWavMetadataCopy(
        inputWav: File,
        outputWav: File,
        draft: MetadataDraft
    ) {
        val header = WavCodec.readHeader(inputWav)
        WavCodec.StreamingWavWriter(
            targetFile = outputWav,
            sampleRate = header.sampleRate,
            channels = header.channels,
            bitsPerSample = header.bitsPerSample.coerceIn(16, 24),
            dither = false,
            infoMetadata = draft
        ).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, _ ->
                writer.writeInterleaved(data, framesRead)
                true
            }
        }
    }
}
