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
 * Module 9 — EXPORT / CONVERSION
 * Real streaming WAV (16/24-bit, mono/stereo, linear resampling) & Android MediaCodec AAC-M4A.
 * Always verifies the output file container after writing.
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

        val targetWav = if (params.format == ExportFormat.AAC_M4A) {
            tempWavForAac ?: throw IllegalStateException("Temp WAV required for AAC encoding")
        } else outputFile

        val header = WavCodec.readHeader(inputWav)
        val inSr = header.sampleRate
        val inCh = header.channels
        val outSr = params.sampleRate.coerceIn(16000, 96000)
        val outCh = params.channels.coerceIn(1, 2)
        val outBits = if (params.format == ExportFormat.WAV_24) 24 else 16
        val ratio = inSr.toDouble() / outSr.toDouble()
        val totalFrames = header.totalFrames.coerceAtLeast(1L)

        // Streaming linear resampler & channel matrix
        var carryFrame = DoubleArray(inCh)
        var hasCarry = false
        var posInChunk = 0.0
        val outBuf = DoubleArray(2048 * outCh)
        var outFill = 0

        WavCodec.StreamingWavWriter(targetWav, outSr, outCh, outBits, dither = params.dither && outBits == 16).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 2048) { _, data, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("Export canceled")
                while (posInChunk < framesRead - 1) {
                    val idx0 = posInChunk.toInt()
                    val frac = posInChunk - idx0
                    val s0L = if (idx0 < 0 && hasCarry) carryFrame[0] else data[idx0.coerceAtLeast(0) * inCh]
                    val s1L = data[(idx0 + 1).coerceIn(0, framesRead - 1) * inCh]
                    val l = s0L + (s1L - s0L) * frac

                    val r = if (inCh >= 2) {
                        val s0R = if (idx0 < 0 && hasCarry) carryFrame[1] else data[idx0.coerceAtLeast(0) * inCh + 1]
                        val s1R = data[(idx0 + 1).coerceIn(0, framesRead - 1) * inCh + 1]
                        s0R + (s1R - s0R) * frac
                    } else l

                    if (outCh == 1) {
                        outBuf[outFill] = ((l + r) * 0.5).coerceIn(-1.0, 1.0)
                    } else {
                        outBuf[outFill * 2] = l.coerceIn(-1.0, 1.0)
                        outBuf[outFill * 2 + 1] = r.coerceIn(-1.0, 1.0)
                    }
                    outFill++
                    if (outFill >= 2048) {
                        writer.writeInterleaved(outBuf, outFill)
                        outFill = 0
                    }
                    posInChunk += ratio
                }
                for (c in 0 until inCh) carryFrame[c] = data[(framesRead - 1) * inCh + c]
                hasCarry = true
                posInChunk -= framesRead
                val scale = if (params.format == ExportFormat.AAC_M4A) 0.45f else 0.95f
                onProgress(scale * (framesOffset + framesRead).toFloat() / totalFrames.toFloat())
                true
            }
            if (outFill > 0) writer.writeInterleaved(outBuf, outFill)
        }

        if (params.format == ExportFormat.AAC_M4A) {
            MediaDecoder.encodeWavToAacM4a(
                wavFile = targetWav,
                targetM4a = outputFile,
                bitrateKbps = params.bitrateKbps,
                isCancelled = isCancelled,
                onProgress = { p -> onProgress(0.45f + 0.50f * p) }
            )
        }

        // Verify actual output container
        val verified = MediaDecoder.probe(outputFile)
        onProgress(1f)
        return "Verified ${verified.format} · ${verified.codec} · ${verified.sampleRate} Hz · ${verified.channels}ch · ${verified.durationMs} ms"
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
