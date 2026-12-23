package com.example.core.fingerprint

import android.content.Context
import androidx.core.content.edit
import com.example.core.audio.FlacDecoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioFingerprinter
import com.example.core.dsp.FftProcessor
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

enum class FingerprintMatchKind {
    EXACT_FILE_DUPLICATE,
    IDENTICAL_ACOUSTIC_CONTENT,
    NEAR_VERSION_MASTER,
    DISTINCT_AUDIO
}

data class AudioFingerprintProfile(
    val id: String,
    val fileName: String,
    val filePath: String,
    val fileSha256: String,
    val localAlgorithm: String,
    val localSignatureHex: String,
    val compactCode: String,
    val peakCount: Int,
    val durationMs: Long,
    val durationSeconds: Int,
    val sampleRate: Int,
    val bandFrames: List<Int>,
    val chromaprintBinaryAvailable: Boolean,
    val chromaprintFingerprint: String?,
    val chromaprintAlgorithm: String = "",
    val acoustId: String? = null,
    val musicBrainzRecordingId: String? = null,
    val musicBrainzReleaseId: String? = null,
    val musicBrainzArtistId: String? = null,
    val albumName: String? = null,
    val releaseId: String? = null,
    val mfthReferenceProtected: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("fileName", fileName)
        put("filePath", filePath)
        put("fileSha256", fileSha256)
        put("localAlgorithm", localAlgorithm)
        put("localSignatureHex", localSignatureHex)
        put("compactCode", compactCode)
        put("peakCount", peakCount)
        put("durationMs", durationMs)
        put("durationSeconds", durationSeconds)
        put("sampleRate", sampleRate)
        put("bandFrames", JSONArray(bandFrames))
        put("chromaprintBinaryAvailable", chromaprintBinaryAvailable)
        put("chromaprintFingerprint", chromaprintFingerprint ?: JSONObject.NULL)
        put("chromaprintAlgorithm", chromaprintAlgorithm)
        put("acoustId", acoustId ?: JSONObject.NULL)
        put("musicBrainzRecordingId", musicBrainzRecordingId ?: JSONObject.NULL)
        put("musicBrainzReleaseId", musicBrainzReleaseId ?: JSONObject.NULL)
        put("musicBrainzArtistId", musicBrainzArtistId ?: JSONObject.NULL)
        put("albumName", albumName ?: JSONObject.NULL)
        put("releaseId", releaseId ?: JSONObject.NULL)
        put("mfthReferenceProtected", mfthReferenceProtected)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJsonObject(o: JSONObject): AudioFingerprintProfile {
            val arr = o.optJSONArray("bandFrames")
            val frames = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) add(arr.optInt(i))
                }
            }
            fun optStrOrNull(k: String): String? =
                if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }

            return AudioFingerprintProfile(
                id = o.optString("id"),
                fileName = o.optString("fileName"),
                filePath = o.optString("filePath"),
                fileSha256 = o.optString("fileSha256"),
                localAlgorithm = o.optString("localAlgorithm"),
                localSignatureHex = o.optString("localSignatureHex"),
                compactCode = o.optString("compactCode"),
                peakCount = o.optInt("peakCount"),
                durationMs = o.optLong("durationMs"),
                durationSeconds = o.optInt("durationSeconds"),
                sampleRate = o.optInt("sampleRate"),
                bandFrames = frames,
                chromaprintBinaryAvailable = o.optBoolean("chromaprintBinaryAvailable", false),
                chromaprintFingerprint = optStrOrNull("chromaprintFingerprint"),
                chromaprintAlgorithm = o.optString("chromaprintAlgorithm"),
                acoustId = optStrOrNull("acoustId"),
                musicBrainzRecordingId = optStrOrNull("musicBrainzRecordingId"),
                musicBrainzReleaseId = optStrOrNull("musicBrainzReleaseId"),
                musicBrainzArtistId = optStrOrNull("musicBrainzArtistId"),
                albumName = optStrOrNull("albumName"),
                releaseId = optStrOrNull("releaseId"),
                mfthReferenceProtected = o.optBoolean("mfthReferenceProtected", false),
                createdAt = o.optLong("createdAt", 0L)
            )
        }
    }
}

data class FingerprintComparisonResult(
    val matchKind: FingerprintMatchKind,
    val acousticSimilarity: Double,
    val durationDeltaMs: Long,
    val sameSha256: Boolean,
    val matchedProfile: AudioFingerprintProfile,
    val summary: String
)

/**
 * V7 Fingerprinting & Version History Engine.
 * Strictly separates file hash (SHA-256), local acoustic signature, optional Chromaprint/fpcalc output,
 * AcoustID, and MusicBrainz identifiers. Preserves historical MFTH fingerprint records.
 */
object AudioFingerprintEngine {

    private const val PREFS_HISTORY = "uao_v7_fingerprint_history"
    private const val KEY_HISTORY_JSON = "history_json"
    private const val FFT_SIZE = 1024

    fun isFpcalcAvailable(): Boolean = findFpcalcBinary() != null

    fun findFpcalcBinary(): String? {
        val candidates = listOf(
            "/system/bin/fpcalc",
            "/vendor/bin/fpcalc",
            "/data/data/com.termux/files/usr/bin/fpcalc",
            "/usr/bin/fpcalc",
            "/usr/local/bin/fpcalc"
        )
        candidates.firstOrNull { File(it).let { f -> f.exists() && f.canExecute() } }?.let { return it }
        return null
    }

    fun fingerprintFile(
        sourceFile: File,
        tempDir: File,
        mfthReferenceProtected: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): AudioFingerprintProfile {
        var tempWav: File? = null
        val wavFile = if (WavCodec.isWavFile(sourceFile)) {
            sourceFile
        } else {
            tempDir.mkdirs()
            val tmp = File.createTempFile("uao_fp_", ".wav", tempDir).also { tempWav = it }
            val probe = MediaDecoder.probe(sourceFile)
            when (probe.format) {
                "FLAC" -> FlacDecoder.decodeFlacToWav(sourceFile, tmp, isCancelled)
                "OGG/OPUS" -> OggOpusEncoder.decodeOggOpusToWav(sourceFile, tmp, isCancelled)
                else -> MediaDecoder.decodeToTempWav(sourceFile, tmp, isCancelled)
            }
            tmp
        }

        try {
            val baseFp = AudioFingerprinter.fingerprintWav(wavFile, sourceFile, isCancelled)
            val packedTokens = extractPackedPerceptualTokens(wavFile, isCancelled)
            val fpcalcResult = tryRunFpcalc(sourceFile)
            val pureChroma = runCatching {
                ChromaprintPureEngine.fingerprintWav(wavFile, isCancelled = isCancelled)
            }.getOrNull()

            val effectiveChromaFp = fpcalcResult?.first ?: pureChroma?.encodedFingerprint?.takeIf { it.isNotBlank() }
            val effectiveChromaAlg = when {
                fpcalcResult != null -> "fpcalc (native libchromaprint)"
                pureChroma != null -> pureChroma.algorithm
                else -> ""
            }

            return AudioFingerprintProfile(
                id = "${baseFp.sha256.take(12)}_${System.currentTimeMillis()}",
                fileName = sourceFile.name,
                filePath = sourceFile.absolutePath,
                fileSha256 = baseFp.sha256,
                localAlgorithm = baseFp.algorithm,
                localSignatureHex = baseFp.signatureHex,
                compactCode = baseFp.compactCode,
                peakCount = baseFp.peakCount,
                durationMs = baseFp.durationMs,
                durationSeconds = ((baseFp.durationMs + 500L) / 1000L).toInt().coerceAtLeast(1),
                sampleRate = baseFp.sampleRate,
                bandFrames = packedTokens,
                chromaprintBinaryAvailable = fpcalcResult != null,
                chromaprintFingerprint = effectiveChromaFp,
                chromaprintAlgorithm = effectiveChromaAlg,
                mfthReferenceProtected = mfthReferenceProtected
            )
        } finally {
            tempWav?.let { if (it.exists()) it.delete() }
        }
    }

    /**
     * Batch fingerprinting with isolated per-file error handling (safe on 4 GB RAM).
     */
    fun fingerprintBatch(
        files: List<File>,
        tempDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (index: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> }
    ): Pair<List<AudioFingerprintProfile>, Map<String, String>> {
        val succeeded = mutableListOf<AudioFingerprintProfile>()
        val errors = linkedMapOf<String, String>()
        files.forEachIndexed { idx, file ->
            if (isCancelled()) throw InterruptedException("Batch fingerprinting cancelled")
            onProgress(idx + 1, files.size, file.name)
            try {
                succeeded.add(fingerprintFile(file, tempDir, isCancelled = isCancelled))
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                errors[file.name] = e.message ?: e.javaClass.simpleName
            }
        }
        return succeeded to errors
    }

    fun compareProfiles(a: AudioFingerprintProfile, b: AudioFingerprintProfile): FingerprintComparisonResult {
        val sameSha = a.fileSha256 == b.fileSha256 && a.fileSha256.isNotBlank()
        val durationDelta = abs(a.durationMs - b.durationMs)
        val tokenSim = computeTokenSimilarity(a.bandFrames, b.bandFrames)
        val chromaSim = if (!a.chromaprintFingerprint.isNullOrBlank() &&
            !b.chromaprintFingerprint.isNullOrBlank() &&
            a.chromaprintAlgorithm == ChromaprintPureEngine.ALGORITHM_ID &&
            b.chromaprintAlgorithm == ChromaprintPureEngine.ALGORITHM_ID
        ) {
            ChromaprintPureEngine.compareEncodedFingerprints(a.chromaprintFingerprint, b.chromaprintFingerprint)
        } else {
            -1.0
        }
        val similarity = when {
            sameSha -> 1.0
            chromaSim >= 0.0 -> maxOf(tokenSim, (tokenSim * 0.45 + chromaSim * 0.55))
            else -> tokenSim
        }

        val kind = when {
            sameSha -> FingerprintMatchKind.EXACT_FILE_DUPLICATE
            similarity >= 0.90 && durationDelta <= 500L -> FingerprintMatchKind.IDENTICAL_ACOUSTIC_CONTENT
            similarity >= 0.65 && durationDelta <= 2500L -> FingerprintMatchKind.NEAR_VERSION_MASTER
            else -> FingerprintMatchKind.DISTINCT_AUDIO
        }
        val pct = (similarity * 100.0).let { "%.1f".format(it) }
        val chromaNote = if (chromaSim >= 0.0) " · Chroma ${(chromaSim * 100.0).let { "%.0f".format(it) }}%" else ""
        return FingerprintComparisonResult(
            matchKind = kind,
            acousticSimilarity = similarity,
            durationDeltaMs = durationDelta,
            sameSha256 = sameSha,
            matchedProfile = b,
            summary = "${kind.name} · acoustic match $pct%$chromaNote · Δduration ${durationDelta}ms · ${b.fileName}"
        )
    }

    /**
     * Scans a list of profiles and returns all duplicate / near-version pairs (exact SHA-256 & acoustic).
     */
    fun findLibraryDuplicates(profiles: List<AudioFingerprintProfile>): List<Pair<AudioFingerprintProfile, FingerprintComparisonResult>> {
        val findings = mutableListOf<Pair<AudioFingerprintProfile, FingerprintComparisonResult>>()
        for (i in profiles.indices) {
            for (j in i + 1 until profiles.size) {
                val cmp = compareProfiles(profiles[i], profiles[j])
                if (cmp.matchKind != FingerprintMatchKind.DISTINCT_AUDIO) {
                    findings.add(profiles[i] to cmp)
                }
            }
        }
        return findings.sortedByDescending { it.second.acousticSimilarity }
    }

    fun verifyPostProcessingIdentity(
        original: AudioFingerprintProfile,
        processed: AudioFingerprintProfile,
        minSimilarity: Double = 0.60,
        maxDurationDriftMs: Long = 2000L
    ): Pair<Boolean, String> {
        val cmp = compareProfiles(original, processed)
        val ok = cmp.acousticSimilarity >= minSimilarity && cmp.durationDeltaMs <= maxDurationDriftMs
        val note = if (ok) {
            "Post-processing identity verified (${(cmp.acousticSimilarity * 100).toInt()}% match, Δ=${cmp.durationDeltaMs}ms)."
        } else {
            "Identity drift warning (${(cmp.acousticSimilarity * 100).toInt()}% match, Δ=${cmp.durationDeltaMs}ms)."
        }
        return ok to note
    }

    @Synchronized
    fun saveToHistory(context: Context, profile: AudioFingerprintProfile): List<AudioFingerprintProfile> {
        val existing = loadHistory(context).filterNot { it.id == profile.id }
        val updated = (listOf(profile) + existing).take(200)
        val arr = JSONArray()
        updated.forEach { arr.put(it.toJsonObject()) }
        context.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
            .edit { putString(KEY_HISTORY_JSON, arr.toString()) }
        return updated
    }

    @Synchronized
    fun loadHistory(context: Context): List<AudioFingerprintProfile> {
        val raw = context.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_JSON, null)
            ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(AudioFingerprintProfile.fromJsonObject(it)) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun exportHistoryJson(profiles: List<AudioFingerprintProfile>): String {
        val root = JSONObject().apply {
            put("schema", "uao_fingerprint_registry_v7")
            put("exportedAtMs", System.currentTimeMillis())
            put("count", profiles.size)
            put("fingerprints", JSONArray().apply {
                profiles.forEach { put(it.toJsonObject()) }
            })
        }
        return root.toString(2)
    }

    @Synchronized
    fun importHistoryJson(context: Context, jsonText: String, merge: Boolean = true): Int {
        val arr = try {
            val root = JSONObject(jsonText)
            root.optJSONArray("fingerprints") ?: JSONArray()
        } catch (_: Exception) {
            try {
                JSONArray(jsonText)
            } catch (_: Exception) {
                return 0
            }
        }
        val incoming = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val p = AudioFingerprintProfile.fromJsonObject(obj)
                if (p.id.isNotBlank() && p.fileSha256.isNotBlank()) add(p)
            }
        }
        if (incoming.isEmpty()) return 0
        val merged = if (merge) {
            val map = linkedMapOf<String, AudioFingerprintProfile>()
            loadHistory(context).forEach { map[it.id] = it }
            incoming.forEach { map[it.id] = it }
            map.values.sortedByDescending { it.createdAt }.take(200)
        } else {
            incoming.take(200)
        }
        val outArr = JSONArray()
        merged.forEach { outArr.put(it.toJsonObject()) }
        context.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
            .edit { putString(KEY_HISTORY_JSON, outArr.toString()) }
        return incoming.size
    }

    fun findSimilarInHistory(
        context: Context,
        target: AudioFingerprintProfile
    ): List<FingerprintComparisonResult> {
        return loadHistory(context)
            .filter { it.filePath != target.filePath || it.fileSha256 != target.fileSha256 }
            .map { compareProfiles(target, it) }
            .filter { it.matchKind != FingerprintMatchKind.DISTINCT_AUDIO }
            .sortedByDescending { it.acousticSimilarity }
    }

    private fun extractPackedPerceptualTokens(
        wavFile: File,
        isCancelled: () -> Boolean
    ): List<Int> {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels
        val hopFrames = (sr * 0.25).toInt().coerceAtLeast(1024)
        val frame = DoubleArray(FFT_SIZE)
        var fill = 0
        var framesSinceLast = 0
        val tokens = ArrayList<Int>(256)
        val bands = listOf(80..300, 300..800, 800..2000, 2000..4500)

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, data, framesRead, _ ->
            if (isCancelled()) throw InterruptedException("Fingerprint extraction canceled")
            for (f in 0 until framesRead) {
                var mono = 0.0
                for (c in 0 until ch) mono += data[f * ch + c]
                mono /= ch.toDouble()
                if (fill > 0) {
                    frame[fill++] = mono
                    if (fill >= FFT_SIZE) {
                        val mag = FftProcessor.magnitudeSpectrum(frame)
                        var packed = 0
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
                            // Quantize peak frequency in 40 Hz buckets into 8 bits per band -> SR independent
                            val freqHz = (bestK * sr) / FFT_SIZE
                            val bucket = if (bestV > 1e-4) (freqHz / 40).coerceIn(1, 255) else 0
                            packed = packed or ((bucket and 0xFF) shl (bi * 8))
                        }
                        tokens.add(packed)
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
        return tokens
    }

    private fun computeTokenSimilarity(a: List<Int>, b: List<Int>): Double {
        val len = minOf(a.size, b.size)
        if (len == 0) return 0.0
        var bestScore = 0.0
        // Small alignment window (-2..+2 frames) handles codec pre-skip shifts cleanly
        for (shift in -2..2) {
            var matchedBands = 0
            var totalBands = 0
            for (i in 0 until len) {
                val j = i + shift
                if (j !in b.indices) continue
                val tA = a[i]
                val tB = b[j]
                for (band in 0..3) {
                    val vA = (tA ushr (band * 8)) and 0xFF
                    val vB = (tB ushr (band * 8)) and 0xFF
                    if (vA == 0 && vB == 0) continue
                    totalBands++
                    if (abs(vA - vB) <= 1) matchedBands++
                }
            }
            if (totalBands > 0) {
                bestScore = maxOf(bestScore, matchedBands.toDouble() / totalBands.toDouble())
            }
        }
        return bestScore.coerceIn(0.0, 1.0)
    }

    private fun tryRunFpcalc(audioFile: File): Pair<String, Int>? {
        val bin = findFpcalcBinary() ?: return null
        return try {
            val proc = ProcessBuilder(bin, "-json", audioFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val exit = proc.waitFor()
            if (exit == 0) {
                val json = JSONObject(out)
                val fp = json.optString("fingerprint")
                val dur = json.optInt("duration", 0)
                if (fp.isNotBlank()) fp to dur else null
            } else null
        } catch (_: Exception) {
            null
        }
    }
}
