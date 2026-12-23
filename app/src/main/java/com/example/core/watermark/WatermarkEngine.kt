package com.example.core.watermark

import android.content.Context
import androidx.core.content.edit
import com.example.core.ai.AIProviderManager
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.FlacDecoder
import com.example.core.audio.FlacEncoder
import com.example.core.audio.Jump3rMp3Encoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioWatermarker
import com.example.core.models.WatermarkResult
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class WatermarkProtectionSpec(
    val protectionId: String,
    val ownerLabel: String,
    val mfthProfileId: String,
    val trackIdentifier: String,
    val strengthDb: Double = -24.0
)

data class WatermarkRobustnessCheck(
    val scenario: String,
    val detected: Boolean,
    val confidence: Double,
    val measuredStrengthDb: Double,
    val notes: String,
    val executed: Boolean = true
)

data class WatermarkProtectionOutcome(
    val protectionId: String,
    val outputWav: File,
    val sourceFileIntact: Boolean,
    val postEmbedVerified: Boolean,
    val verificationConfidence: Double,
    val embedResult: WatermarkResult,
    val detectResult: WatermarkResult,
    val audiowmarkBinaryAvailable: Boolean,
    val robustnessChecks: List<WatermarkRobustnessCheck>,
    val auditMessage: String,
    val detectionRatePercent: Double = 0.0,
    val robustnessDisclaimer: String = "BPSK spread-spectrum pilot offers measurable resilience under mild gain/lossless transforms; no absolute immunity to lossy codecs, pitch/time-stretch, or aggressive filtering is claimed."
)

data class WatermarkAuditEntry(
    val timestampMs: Long,
    val operation: String,
    val protectionId: String,
    val ownerLabel: String,
    val fileName: String,
    val verified: Boolean,
    val confidence: Double
)

/**
 * V7 Watermark Orchestrator & Protection Engine.
 * - Uses Keystore-protected AES-256-GCM secret via [SecureKeyVault] (auto-provisioned 256-bit key if absent).
 * - Never exposes raw secret in return types, logs, or audit reports.
 * - Guards against silently overwriting an already registered watermark.
 * - Performs mandatory post-embed verification and optional 8-scenario robustness validation.
 */
object WatermarkEngine {

    private const val PREFS_AUDIT = "uao_v7_watermark_audit"
    private const val KEY_AUDIT_JSON = "audit_json"
    private const val KEY_PROTECTION_REGISTRY = "protection_registry_json"

    fun isAudiowmarkBinaryAvailable(): Boolean = listOf(
        "/system/bin/audiowmark",
        "/data/data/com.termux/files/usr/bin/audiowmark",
        "/usr/bin/audiowmark",
        "/usr/local/bin/audiowmark"
    ).any { File(it).let { f -> f.exists() && f.canExecute() } }

    fun findRegisteredProtectionId(context: Context, fileSha256: String): String? {
        val raw = context.getSharedPreferences(PREFS_AUDIT, Context.MODE_PRIVATE)
            .getString(KEY_PROTECTION_REGISTRY, null) ?: return null
        return try {
            JSONObject(raw).optString(fileSha256.trim().lowercase()).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun registerProtection(context: Context, fileSha256: String, protectionId: String) {
        val prefs = context.getSharedPreferences(PREFS_AUDIT, Context.MODE_PRIVATE)
        val obj = try {
            JSONObject(prefs.getString(KEY_PROTECTION_REGISTRY, null) ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        obj.put(fileSha256.trim().lowercase(), protectionId)
        prefs.edit { putString(KEY_PROTECTION_REGISTRY, obj.toString()) }
    }

    fun ensureWatermarkSecret(context: Context): Boolean {
        if (SecureKeyVault.hasSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT)) return true
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return SecureKeyVault.storeSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT, hex)
    }

    fun deriveSealedToken(context: Context, spec: WatermarkProtectionSpec): String {
        ensureWatermarkSecret(context)
        val secret = SecureKeyVault.readSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT)
            ?: throw IllegalStateException("Keystore watermark secret unavailable")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val payloadCanonical = "${spec.protectionId}|${spec.ownerLabel}|${spec.mfthProfileId}|${spec.trackIdentifier}"
        val digest = mac.doFinal(payloadCanonical.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    fun buildProtectionId(ownerLabel: String, sourceSha256: String): String {
        val raw = "${ownerLabel.trim()}:${sourceSha256.take(16)}"
        val hash = PathSecurity.sha256(raw.toByteArray(Charsets.UTF_8))
        return "UAO-WM-${hash.take(10).uppercase()}"
    }

    fun embedAndVerifyWav(
        context: Context,
        sourceWav: File,
        outputWav: File,
        spec: WatermarkProtectionSpec,
        tempDir: File,
        runRobustnessSuite: Boolean = false,
        allowOverwriteExistingWatermark: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): WatermarkProtectionOutcome {
        if (sourceWav.canonicalPath == outputWav.canonicalPath) {
            throw SecurityException("Refusing to watermark source file in-place: ${sourceWav.name}")
        }
        val sourceHashBefore = PathSecurity.sha256(sourceWav)
        val existingId = findRegisteredProtectionId(context, sourceHashBefore)
        if (existingId != null && !allowOverwriteExistingWatermark) {
            throw IllegalStateException("Source already has registered watermark ($existingId). Explicit authorization required to replace it.")
        }
        val sealedToken = deriveSealedToken(context, spec)

        outputWav.parentFile?.mkdirs()
        val embedRes = AudioWatermarker.embedWav(
            inputWav = sourceWav,
            outputWav = outputWav,
            payload = sealedToken,
            strengthDb = spec.strengthDb,
            isCancelled = isCancelled
        )

        val detectRes = AudioWatermarker.detectWav(
            inputWav = outputWav,
            expectedPayload = sealedToken,
            isCancelled = isCancelled
        )

        val robustness = if (runRobustnessSuite) {
            evaluateRobustness(outputWav, sealedToken, tempDir, isCancelled)
        } else {
            emptyList()
        }

        val executedChecks = robustness.filter { it.executed }
        val detectionRate = if (executedChecks.isNotEmpty()) {
            (executedChecks.count { it.detected }.toDouble() / executedChecks.size.toDouble()) * 100.0
        } else {
            if (detectRes.detected) 100.0 else 0.0
        }

        val sourceIntact = PathSecurity.sha256(sourceWav) == sourceHashBefore
        val postVerified = detectRes.detected && detectRes.confidence >= 0.30
        if (postVerified && sourceIntact) {
            registerProtection(context, PathSecurity.sha256(outputWav), spec.protectionId)
        }

        recordAudit(
            context,
            WatermarkAuditEntry(
                timestampMs = System.currentTimeMillis(),
                operation = "EMBED_AND_VERIFY",
                protectionId = spec.protectionId,
                ownerLabel = spec.ownerLabel,
                fileName = outputWav.name,
                verified = postVerified && sourceIntact,
                confidence = detectRes.confidence
            )
        )

        return WatermarkProtectionOutcome(
            protectionId = spec.protectionId,
            outputWav = outputWav,
            sourceFileIntact = sourceIntact,
            postEmbedVerified = postVerified,
            verificationConfidence = detectRes.confidence,
            embedResult = embedRes.copy(payload = spec.protectionId),
            detectResult = detectRes.copy(payload = spec.protectionId),
            audiowmarkBinaryAvailable = isAudiowmarkBinaryAvailable(),
            robustnessChecks = robustness,
            detectionRatePercent = detectionRate,
            auditMessage = if (postVerified) {
                "Watermark ${spec.protectionId} embedded & verified (${(detectRes.confidence * 100).toInt()}% confidence; robustness ${"%.0f".format(detectionRate)}% of executed checks)."
            } else {
                "Watermark embedded but post-verify correlation low (${(detectRes.confidence * 100).toInt()}%)."
            }
        )
    }

    fun detectProtectedWav(
        context: Context,
        candidateWav: File,
        spec: WatermarkProtectionSpec,
        isCancelled: () -> Boolean = { false }
    ): WatermarkResult {
        val sealedToken = deriveSealedToken(context, spec)
        val rawDetect = AudioWatermarker.detectWav(candidateWav, sealedToken, isCancelled)
        recordAudit(
            context,
            WatermarkAuditEntry(
                timestampMs = System.currentTimeMillis(),
                operation = "DETECT",
                protectionId = spec.protectionId,
                ownerLabel = spec.ownerLabel,
                fileName = candidateWav.name,
                verified = rawDetect.detected,
                confidence = rawDetect.confidence
            )
        )
        return rawDetect.copy(
            payload = spec.protectionId,
            externalAudiowmarkAvailable = isAudiowmarkBinaryAvailable()
        )
    }

    fun loadAuditLog(context: Context): List<WatermarkAuditEntry> {
        val raw = context.getSharedPreferences(PREFS_AUDIT, Context.MODE_PRIVATE)
            .getString(KEY_AUDIT_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        WatermarkAuditEntry(
                            timestampMs = o.optLong("timestampMs"),
                            operation = o.optString("operation"),
                            protectionId = o.optString("protectionId"),
                            ownerLabel = o.optString("ownerLabel"),
                            fileName = o.optString("fileName"),
                            verified = o.optBoolean("verified"),
                            confidence = o.optDouble("confidence")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun evaluateRobustness(
        watermarkedWav: File,
        sealedToken: String,
        tempDir: File,
        isCancelled: () -> Boolean
    ): List<WatermarkRobustnessCheck> {
        val checks = mutableListOf<WatermarkRobustnessCheck>()
        tempDir.mkdirs()

        // 1. Gain attenuation (-3 dB)
        val gainWav = File.createTempFile("wm_gain_", ".wav", tempDir)
        try {
            val hdr = WavCodec.readHeader(watermarkedWav)
            val gainLin = 0.707945784 // -3.0 dB
            WavCodec.StreamingWavWriter(gainWav, hdr.sampleRate, hdr.channels, hdr.bitsPerSample.coerceIn(16, 24)).use { writer ->
                val outBuf = DoubleArray(2048 * hdr.channels)
                WavCodec.streamFrames(watermarkedWav, 2048) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Robustness gain canceled")
                    for (i in 0 until framesRead * hdr.channels) outBuf[i] = data[i] * gainLin
                    writer.writeInterleaved(outBuf, framesRead)
                    true
                }
            }
            val det = AudioWatermarker.detectWav(gainWav, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "gain_attenuation_-3dB",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details
                )
            )
        } finally {
            gainWav.delete()
        }

        // 2. Peak normalization (-1.0 dBFS)
        val normWav = File.createTempFile("wm_norm_", ".wav", tempDir)
        try {
            val hdr = WavCodec.readHeader(watermarkedWav)
            var peak = 0.0
            WavCodec.streamFrames(watermarkedWav, 2048) { _, data, framesRead, _ ->
                if (isCancelled()) throw InterruptedException("Robustness norm scan canceled")
                for (i in 0 until framesRead * hdr.channels) {
                    val a = kotlin.math.abs(data[i])
                    if (a > peak) peak = a
                }
                true
            }
            val targetPeak = 0.891250938 // -1.0 dBFS
            val gainLin = if (peak > 1e-6) (targetPeak / peak).coerceAtMost(8.0) else 1.0
            WavCodec.StreamingWavWriter(normWav, hdr.sampleRate, hdr.channels, hdr.bitsPerSample.coerceIn(16, 24)).use { writer ->
                val outBuf = DoubleArray(2048 * hdr.channels)
                WavCodec.streamFrames(watermarkedWav, 2048) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Robustness norm canceled")
                    for (i in 0 until framesRead * hdr.channels) outBuf[i] = (data[i] * gainLin).coerceIn(-1.0, 1.0)
                    writer.writeInterleaved(outBuf, framesRead)
                    true
                }
            }
            val det = AudioWatermarker.detectWav(normWav, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "normalization_peak_-1dB",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } finally {
            normWav.delete()
        }

        // 3. Soft dynamic compression (3:1 above -12 dBFS)
        val compWav = File.createTempFile("wm_comp_", ".wav", tempDir)
        try {
            val hdr = WavCodec.readHeader(watermarkedWav)
            val threshold = 0.251188643 // -12 dBFS
            val ratio = 3.0
            val atk = kotlin.math.exp(-1.0 / (0.010 * hdr.sampleRate))
            val rel = kotlin.math.exp(-1.0 / (0.120 * hdr.sampleRate))
            var env = 0.0
            WavCodec.StreamingWavWriter(compWav, hdr.sampleRate, hdr.channels, hdr.bitsPerSample.coerceIn(16, 24)).use { writer ->
                val outBuf = DoubleArray(2048 * hdr.channels)
                WavCodec.streamFrames(watermarkedWav, 2048) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Robustness comp canceled")
                    for (f in 0 until framesRead) {
                        var framePeak = 0.0
                        val base = f * hdr.channels
                        for (c in 0 until hdr.channels) {
                            val a = kotlin.math.abs(data[base + c])
                            if (a > framePeak) framePeak = a
                        }
                        env = if (framePeak > env) atk * env + (1.0 - atk) * framePeak else rel * env + (1.0 - rel) * framePeak
                        val gain = if (env > threshold) {
                            val dbOver = 20.0 * kotlin.math.log10(env / threshold)
                            val grDb = dbOver * (1.0 - 1.0 / ratio)
                            Math.pow(10.0, -grDb / 20.0)
                        } else 1.0
                        for (c in 0 until hdr.channels) {
                            outBuf[base + c] = (data[base + c] * gain).coerceIn(-1.0, 1.0)
                        }
                    }
                    writer.writeInterleaved(outBuf, framesRead)
                    true
                }
            }
            val det = AudioWatermarker.detectWav(compWav, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "soft_compression_3to1",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } finally {
            compWav.delete()
        }

        // 4. FLAC lossless encode -> decode round-trip
        val flacTmp = File.createTempFile("wm_flac_", ".flac", tempDir)
        val flacDecoded = File.createTempFile("wm_flac_dec_", ".wav", tempDir)
        try {
            FlacEncoder.encodeWavToFlac(watermarkedWav, flacTmp, isCancelled = isCancelled)
            FlacDecoder.decodeFlacToWav(flacTmp, flacDecoded, isCancelled = isCancelled)
            val det = AudioWatermarker.detectWav(flacDecoded, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "flac_reencode_roundtrip",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } finally {
            flacTmp.delete()
            flacDecoded.delete()
        }

        // 5. Resample round-trip (48k <-> 44.1k) using band-limited AudioConverter
        val resampMid = File.createTempFile("wm_rs_mid_", ".wav", tempDir)
        val resampBack = File.createTempFile("wm_rs_back_", ".wav", tempDir)
        try {
            val hdr = WavCodec.readHeader(watermarkedWav)
            val midSr = if (hdr.sampleRate == 48000) 44100 else 48000
            val label = "resample_${hdr.sampleRate / 1000}k_to_${midSr / 1000}k_roundtrip"
            com.example.core.dsp.AudioConverter.convertWav(
                inputWav = watermarkedWav,
                outputFile = resampMid,
                tempWavForAac = null,
                params = com.example.core.models.ExportParams(
                    format = com.example.core.models.ExportFormat.WAV_24,
                    sampleRate = midSr,
                    channels = hdr.channels,
                    preserveSourceSampleRate = false
                ),
                isCancelled = isCancelled
            )
            com.example.core.dsp.AudioConverter.convertWav(
                inputWav = resampMid,
                outputFile = resampBack,
                tempWavForAac = null,
                params = com.example.core.models.ExportParams(
                    format = com.example.core.models.ExportFormat.WAV_24,
                    sampleRate = hdr.sampleRate,
                    channels = hdr.channels,
                    preserveSourceSampleRate = false
                ),
                isCancelled = isCancelled
            )
            val det = AudioWatermarker.detectWav(resampBack, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = label,
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "resample_roundtrip",
                    detected = false,
                    confidence = 0.0,
                    measuredStrengthDb = Double.NEGATIVE_INFINITY,
                    notes = "Non exécuté: ${e.message ?: e.javaClass.simpleName}",
                    executed = false
                )
            )
        } finally {
            resampMid.delete()
            resampBack.delete()
        }

        // 6. OGG/Opus pure-Kotlin encode -> decode round-trip
        val opusTmp = File.createTempFile("wm_opus_", ".opus", tempDir)
        val opusDecoded = File.createTempFile("wm_opus_dec_", ".wav", tempDir)
        try {
            OggOpusEncoder.encodeWavToOggOpus(watermarkedWav, opusTmp, bitrateKbps = 128, isCancelled = isCancelled)
            OggOpusEncoder.decodeOggOpusToWav(opusTmp, opusDecoded, isCancelled = isCancelled)
            val det = AudioWatermarker.detectWav(opusDecoded, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "ogg_opus_roundtrip",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "ogg_opus_roundtrip",
                    detected = false,
                    confidence = 0.0,
                    measuredStrengthDb = Double.NEGATIVE_INFINITY,
                    notes = "Non exécuté: ${e.message ?: e.javaClass.simpleName}",
                    executed = false
                )
            )
        } finally {
            opusTmp.delete()
            opusDecoded.delete()
        }

        // 7. MP3 192 kbps encode -> decode round-trip (decoder requires Android MediaCodec on device)
        val mp3Tmp = File.createTempFile("wm_mp3_", ".mp3", tempDir)
        val mp3Decoded = File.createTempFile("wm_mp3_dec_", ".wav", tempDir)
        try {
            Jump3rMp3Encoder.encodeWavToMp3(watermarkedWav, mp3Tmp, bitrateKbps = 192, isCancelled = isCancelled)
            MediaDecoder.decodeToTempWav(mp3Tmp, mp3Decoded, isCancelled = isCancelled)
            val det = AudioWatermarker.detectWav(mp3Decoded, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "mp3_reencode_192kbps",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            val encodedBytes = if (mp3Tmp.exists()) mp3Tmp.length() else 0L
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "mp3_reencode_192kbps",
                    detected = false,
                    confidence = 0.0,
                    measuredStrengthDb = Double.NEGATIVE_INFINITY,
                    notes = "Encode MP3 OK ($encodedBytes octets), décodeur MediaCodec indisponible dans cet environnement: ${e.message ?: e.javaClass.simpleName}",
                    executed = false
                )
            )
        } finally {
            mp3Tmp.delete()
            mp3Decoded.delete()
        }

        // 8. AAC/M4A 256 kbps encode -> decode round-trip (requires Android MediaCodec on device)
        val m4aTmp = File.createTempFile("wm_aac_", ".m4a", tempDir)
        val m4aDecoded = File.createTempFile("wm_aac_dec_", ".wav", tempDir)
        try {
            MediaDecoder.encodeWavToAacM4a(watermarkedWav, m4aTmp, bitrateKbps = 256, isCancelled = isCancelled)
            MediaDecoder.decodeToTempWav(m4aTmp, m4aDecoded, isCancelled = isCancelled)
            val det = AudioWatermarker.detectWav(m4aDecoded, sealedToken, isCancelled)
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "aac_m4a_roundtrip",
                    detected = det.detected,
                    confidence = det.confidence,
                    measuredStrengthDb = det.strengthDb,
                    notes = det.details,
                    executed = true
                )
            )
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            checks.add(
                WatermarkRobustnessCheck(
                    scenario = "aac_m4a_roundtrip",
                    detected = false,
                    confidence = 0.0,
                    measuredStrengthDb = Double.NEGATIVE_INFINITY,
                    notes = "MediaCodec AAC indisponible dans cet environnement: ${e.message ?: e.javaClass.simpleName}",
                    executed = false
                )
            )
        } finally {
            m4aTmp.delete()
            m4aDecoded.delete()
        }

        return checks
    }

    @Synchronized
    private fun recordAudit(context: Context, entry: WatermarkAuditEntry) {
        val current = loadAuditLog(context).toMutableList()
        current.add(0, entry)
        val arr = JSONArray()
        current.take(100).forEach { e ->
            arr.put(JSONObject().apply {
                put("timestampMs", e.timestampMs)
                put("operation", e.operation)
                put("protectionId", e.protectionId)
                put("ownerLabel", e.ownerLabel)
                put("fileName", e.fileName)
                put("verified", e.verified)
                put("confidence", e.confidence)
            })
        }
        context.getSharedPreferences(PREFS_AUDIT, Context.MODE_PRIVATE)
            .edit { putString(KEY_AUDIT_JSON, arr.toString()) }
    }
}
