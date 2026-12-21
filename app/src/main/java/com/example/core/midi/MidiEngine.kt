package com.example.core.midi

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioEditorEngine
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

data class MidiNoteEvent(
    val pitch: Int,          // MIDI note number 0..127 (60 = C4)
    val startStep: Int,      // 16th-note step index (0..patternSteps-1)
    val durationSteps: Int = 1,
    val velocity: Int = 100  // 1..127
)

data class MidiPattern(
    val name: String = "UAO Sketch",
    val bpm: Int = 120,
    val totalSteps: Int = 16,
    val ticksPerQuarter: Int = 480,
    val notes: List<MidiNoteEvent> = emptyList()
)

data class MidiFileSummary(
    val format: Int,
    val trackCount: Int,
    val ticksPerQuarter: Int,
    val estimatedBpm: Int,
    val noteCount: Int,
    val minPitch: Int,
    val maxPitch: Int,
    val durationBeats: Double
)

data class HarmonicAnalysis(
    val estimatedKey: String,
    val mode: String, // "Major" or "Minor"
    val confidence: Double,
    val chromaEnergy: List<Double>, // 12 values C..B normalized [0..1]
    val suggestedNotes: List<MidiNoteEvent>
)

/**
 * Pure-Kotlin real Standard MIDI File (SMF Format 0) writer/reader,
 * Goertzel chroma key/melody estimator, and polyphonic WAV synth preview renderer.
 *
 * Honest scope: classical signal-processing monophonic pitch/key estimation —
 * distinct from optional neural polyphonic models (Spotify Basic Pitch / YourMT3).
 */
object MidiEngine {

    val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    // Krumhansl-Schmuckler tonal hierarchy profiles
    private val MAJOR_PROFILE = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR_PROFILE = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    fun noteName(midiPitch: Int): String {
        val p = midiPitch.coerceIn(0, 127)
        val octave = (p / 12) - 1
        return "${NOTE_NAMES[p % 12]}$octave"
    }

    fun midiToHz(midiPitch: Int): Double = 440.0 * 2.0.pow((midiPitch - 69) / 12.0)

    fun hzToMidi(hz: Double): Int {
        if (hz <= 16.0) return 0
        return (69.0 + 12.0 * (ln(hz / 440.0) / ln(2.0))).roundToInt().coerceIn(24, 108)
    }

    /** Encodes a non-negative integer as MIDI Variable-Length Quantity (VLQ). */
    fun encodeVlq(value: Int): ByteArray {
        var v = value.coerceAtLeast(0)
        val buf = mutableListOf<Byte>()
        buf.add((v and 0x7F).toByte())
        v = v ushr 7
        while (v > 0) {
            buf.add(((v and 0x7F) or 0x80).toByte())
            v = v ushr 7
        }
        return buf.reversed().toByteArray()
    }

    /**
     * Writes a valid, DAW-compatible Standard MIDI File (SMF Format 0) to [targetFile].
     */
    fun writeSmf(pattern: MidiPattern, targetFile: File) {
        val tpq = pattern.ticksPerQuarter.coerceIn(96, 960)
        val bpm = pattern.bpm.coerceIn(40, 240)
        val mpq = (60_000_000 / bpm) // microseconds per quarter note
        val ticksPerStep = max(1, tpq / 4) // 16th-note grid

        data class RawEvent(val tick: Int, val priority: Int, val bytes: ByteArray)

        val events = mutableListOf<RawEvent>()

        // Track name meta event
        val nameBytes = pattern.name.trim().ifBlank { "UAO Sketch" }.toByteArray(Charsets.US_ASCII)
        events.add(
            RawEvent(
                0,
                0,
                byteArrayOf(0xFF.toByte(), 0x03.toByte()) + encodeVlq(nameBytes.size) + nameBytes
            )
        )

        // Set tempo meta event
        events.add(
            RawEvent(
                0,
                1,
                byteArrayOf(
                    0xFF.toByte(), 0x51.toByte(), 0x03.toByte(),
                    ((mpq ushr 16) and 0xFF).toByte(),
                    ((mpq ushr 8) and 0xFF).toByte(),
                    (mpq and 0xFF).toByte()
                )
            )
        )

        // Note On / Note Off pairs
        for (n in pattern.notes) {
            val pitch = n.pitch.coerceIn(0, 127)
            val vel = n.velocity.coerceIn(1, 127)
            val onTick = (n.startStep.coerceAtLeast(0)) * ticksPerStep
            val offTick = onTick + max(1, n.durationSteps) * ticksPerStep
            events.add(RawEvent(onTick, 3, byteArrayOf(0x90.toByte(), pitch.toByte(), vel.toByte())))
            events.add(RawEvent(offTick, 2, byteArrayOf(0x80.toByte(), pitch.toByte(), 0x00.toByte())))
        }

        events.sortWith(compareBy({ it.tick }, { it.priority }))

        val trackBytes = ByteArrayOutputStream()
        var lastTick = 0
        for (ev in events) {
            val delta = (ev.tick - lastTick).coerceAtLeast(0)
            trackBytes.write(encodeVlq(delta))
            trackBytes.write(ev.bytes)
            lastTick = ev.tick
        }
        // End of track
        trackBytes.write(byteArrayOf(0x00, 0xFF.toByte(), 0x2F.toByte(), 0x00))
        val trkData = trackBytes.toByteArray()

        targetFile.parentFile?.mkdirs()
        DataOutputStream(targetFile.outputStream().buffered()).use { dos ->
            // MThd header (format 0, 1 track, ticks per quarter)
            dos.write("MThd".toByteArray(Charsets.US_ASCII))
            dos.writeInt(6)
            dos.writeShort(0)
            dos.writeShort(1)
            dos.writeShort(tpq)
            // MTrk chunk
            dos.write("MTrk".toByteArray(Charsets.US_ASCII))
            dos.writeInt(trkData.size)
            dos.write(trkData)
            dos.flush()
        }
    }

    /**
     * Parses and validates a Standard MIDI File (.mid) into a structured summary.
     */
    fun readSmfSummary(file: File): MidiFileSummary {
        if (!file.exists() || file.length() < 14L) {
            throw IllegalArgumentException("Invalid MIDI file: too small")
        }
        val bytes = file.readBytes()
        if (bytes.size > 4 * 1024 * 1024) {
            throw IllegalArgumentException("MIDI file exceeds 4 MB safety limit")
        }
        val magic = String(bytes, 0, 4, Charsets.US_ASCII)
        if (magic != "MThd") {
            throw IllegalArgumentException("Invalid MIDI header (expected MThd)")
        }
        val hdrLen = readU32(bytes, 4)
        val format = readU16(bytes, 8)
        val tracks = readU16(bytes, 10)
        val division = readU16(bytes, 12).coerceAtLeast(1)

        var pos = 8 + hdrLen
        var tempoMpq = 500_000 // default 120 BPM
        var noteCount = 0
        var minPitch = 127
        var maxPitch = 0
        var maxTicks = 0

        repeat(tracks) {
            if (pos + 8 > bytes.size) return@repeat
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkLen = readU32(bytes, pos + 4)
            val end = (pos + 8 + chunkLen).coerceAtMost(bytes.size)
            if (chunkId == "MTrk") {
                var c = pos + 8
                var runningStatus = 0
                var ticks = 0
                while (c < end) {
                    val (delta, nextPos) = readVlq(bytes, c, end)
                    ticks += delta
                    c = nextPos
                    if (c >= end) break
                    var status = bytes[c].toInt() and 0xFF
                    if (status < 0x80) {
                        status = runningStatus
                    } else {
                        c++
                        if (status < 0xF0) runningStatus = status
                    }
                    when {
                        status == 0xFF && c < end -> {
                            val metaType = bytes[c++].toInt() and 0xFF
                            val (len, afterLen) = readVlq(bytes, c, end)
                            c = afterLen
                            if (metaType == 0x51 && len == 3 && c + 3 <= end) {
                                tempoMpq = ((bytes[c].toInt() and 0xFF) shl 16) or
                                    ((bytes[c + 1].toInt() and 0xFF) shl 8) or
                                    (bytes[c + 2].toInt() and 0xFF)
                            }
                            c += len
                        }
                        status == 0xF0 || status == 0xF7 -> {
                            val (len, afterLen) = readVlq(bytes, c, end)
                            c = afterLen + len
                        }
                        else -> {
                            val msgType = status and 0xF0
                            val dataLen = if (msgType == 0xC0 || msgType == 0xD0) 1 else 2
                            if (msgType == 0x90 && c + 1 < end) {
                                val pitch = bytes[c].toInt() and 0x7F
                                val vel = bytes[c + 1].toInt() and 0x7F
                                if (vel > 0) {
                                    noteCount++
                                    if (pitch < minPitch) minPitch = pitch
                                    if (pitch > maxPitch) maxPitch = pitch
                                }
                            }
                            c += dataLen
                        }
                    }
                }
                if (ticks > maxTicks) maxTicks = ticks
            }
            pos = end
        }

        val bpm = if (tempoMpq > 0) (60_000_000 / tempoMpq).coerceIn(20, 300) else 120
        return MidiFileSummary(
            format = format,
            trackCount = tracks,
            ticksPerQuarter = division,
            estimatedBpm = bpm,
            noteCount = noteCount,
            minPitch = if (noteCount > 0) minPitch else 0,
            maxPitch = if (noteCount > 0) maxPitch else 0,
            durationBeats = maxTicks.toDouble() / division.toDouble()
        )
    }

    /**
     * Estimates musical key (Krumhansl-Schmuckler) and extracts a quantized 16-step melody sketch
     * from a WAV file using lightweight constant-RAM Goertzel energy across semitones C3..B5.
     */
    fun analyzeAudioToMidi(wavFile: File, steps: Int = 16): HarmonicAnalysis {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate
        val ch = header.channels
        val total = header.totalFrames.coerceAtLeast(1L)
        val safeSteps = steps.coerceIn(8, 32)
        val chroma = DoubleArray(12)
        val suggested = mutableListOf<MidiNoteEvent>()
        val framesPerStep = max(512L, total / safeSteps)
        val analysisWin = min(2048, framesPerStep.toInt())
        val rawBuf = ByteArray(analysisWin * header.blockAlign)
        val sampleBuf = DoubleArray(analysisWin * ch)
        val monoBuf = DoubleArray(analysisWin)

        // Precompute frequencies C3 (48) .. B5 (83)
        val pitches = (48..83).toList()

        RandomAccessFile(wavFile, "r").use { raf ->
            for (step in 0 until safeSteps) {
                val startFrame = (step * framesPerStep).coerceIn(0L, total - 1L)
                val got = AudioEditorEngine.decodeFrameChunk(raf, header, startFrame, analysisWin, rawBuf, sampleBuf)
                if (got < 256) continue
                var energySum = 0.0
                for (f in 0 until got) {
                    var m = 0.0
                    for (c in 0 until ch) m += sampleBuf[f * ch + c]
                    val v = m / ch
                    // Hann window
                    val w = 0.5 * (1.0 - cos(2.0 * PI * f / (got - 1)))
                    monoBuf[f] = v * w
                    energySum += v * v
                }
                val rms = kotlin.math.sqrt(energySum / got)
                if (rms < 0.015) continue // skip silence

                var bestPitch = 60
                var bestPow = 0.0
                for (p in pitches) {
                    val freq = midiToHz(p)
                    if (freq >= sr * 0.45) continue
                    val pow = goertzelPower(monoBuf, got, sr, freq)
                    chroma[p % 12] += pow
                    if (pow > bestPow) {
                        bestPow = pow
                        bestPitch = p
                    }
                }
                val vel = (rms * 180.0).roundToInt().coerceIn(50, 120)
                suggested.add(MidiNoteEvent(pitch = bestPitch, startStep = step, durationSteps = 1, velocity = vel))
            }
        }

        val maxChroma = chroma.maxOrNull()?.takeIf { it > 1e-9 } ?: 1.0
        val normChroma = chroma.map { (it / maxChroma).coerceIn(0.0, 1.0) }

        var bestKey = "C"
        var bestMode = "Major"
        var bestCorr = -2.0
        for (root in 0..11) {
            val majCorr = pearsonRotate(normChroma, MAJOR_PROFILE, root)
            if (majCorr > bestCorr) {
                bestCorr = majCorr
                bestKey = NOTE_NAMES[root]
                bestMode = "Major"
            }
            val minCorr = pearsonRotate(normChroma, MINOR_PROFILE, root)
            if (minCorr > bestCorr) {
                bestCorr = minCorr
                bestKey = NOTE_NAMES[root]
                bestMode = "Minor"
            }
        }
        val confidence = ((bestCorr + 1.0) * 0.5).coerceIn(0.0, 1.0)
        return HarmonicAnalysis(
            estimatedKey = bestKey,
            mode = bestMode,
            confidence = confidence,
            chromaEnergy = normChroma,
            suggestedNotes = suggested
        )
    }

    /**
     * Synthesizes a [MidiPattern] to a clean stereo WAV file (warm triangle+sine + ADSR envelope)
     * so users can immediately hear their MIDI sketch and export audio without external synths.
     */
    fun renderPatternToWav(pattern: MidiPattern, outputWav: File, sampleRate: Int = 44100): Long {
        val sr = sampleRate.coerceIn(22050, 48000)
        val stepSeconds = 60.0 / (pattern.bpm.coerceIn(40, 240) * 4.0)
        val totalSeconds = max(1.0, pattern.totalSteps * stepSeconds + 0.35)
        val totalFrames = (totalSeconds * sr).toLong()

        data class ActiveVoice(
            val freq: Double,
            val startFrame: Long,
            val endFrame: Long,
            val amp: Double
        )

        val voices = pattern.notes.map { n ->
            val startF = (n.startStep * stepSeconds * sr).toLong()
            val endF = ((n.startStep + max(1, n.durationSteps)) * stepSeconds * sr).toLong()
            ActiveVoice(
                freq = midiToHz(n.pitch),
                startFrame = startF,
                endFrame = endF,
                amp = (n.velocity / 127.0) * 0.28
            )
        }

        val attackFrames = (0.012 * sr).toLong().coerceAtLeast(1L)
        val releaseFrames = (0.060 * sr).toLong().coerceAtLeast(1L)
        val chunk = 1024
        val buf = DoubleArray(chunk * 2)

        WavCodec.StreamingWavWriter(outputWav, sr, 2, 16).use { writer ->
            var offset = 0L
            while (offset < totalFrames) {
                val take = min(chunk.toLong(), totalFrames - offset).toInt()
                for (f in 0 until take) {
                    val absF = offset + f
                    val t = absF.toDouble() / sr
                    var sum = 0.0
                    for (v in voices) {
                        if (absF < v.startFrame || absF > v.endFrame + releaseFrames) continue
                        val rel = absF - v.startFrame
                        val env = when {
                            rel < attackFrames -> rel.toDouble() / attackFrames.toDouble()
                            absF > v.endFrame -> (1.0 - (absF - v.endFrame).toDouble() / releaseFrames.toDouble()).coerceIn(0.0, 1.0)
                            else -> 0.85
                        }
                        val phase = (v.freq * t) % 1.0
                        val tri = 4.0 * kotlin.math.abs(phase - 0.5) - 1.0
                        val sine = sin(2.0 * PI * v.freq * t)
                        sum += (sine * 0.65 + tri * 0.35) * env * v.amp
                    }
                    val clean = tanh(sum).coerceIn(-0.98, 0.98)
                    buf[f * 2] = clean
                    buf[f * 2 + 1] = clean
                }
                writer.writeInterleaved(buf, take)
                offset += take
            }
        }
        return totalFrames
    }

    /** Generates a musical default chord/arpeggio pattern in the given root key. */
    fun buildDefaultPattern(rootPitch: Int = 60, minor: Boolean = true, bpm: Int = 120): MidiPattern {
        val scale = if (minor) listOf(0, 3, 7, 10, 12) else listOf(0, 4, 7, 11, 12)
        val notes = listOf(
            MidiNoteEvent(rootPitch + scale[0], 0, 2, 102),
            MidiNoteEvent(rootPitch + scale[1], 2, 2, 92),
            MidiNoteEvent(rootPitch + scale[2], 4, 2, 98),
            MidiNoteEvent(rootPitch + scale[3], 6, 2, 88),
            MidiNoteEvent(rootPitch + scale[4], 8, 2, 106),
            MidiNoteEvent(rootPitch + scale[2], 10, 2, 94),
            MidiNoteEvent(rootPitch + scale[1], 12, 2, 90),
            MidiNoteEvent(rootPitch + scale[0], 14, 2, 100)
        )
        return MidiPattern(
            name = "UAO ${NOTE_NAMES[rootPitch % 12]} ${if (minor) "Minor" else "Major"}",
            bpm = bpm,
            totalSteps = 16,
            notes = notes
        )
    }

    private fun goertzelPower(samples: DoubleArray, length: Int, sampleRate: Int, targetHz: Double): Double {
        val k = ((0.5 + (length.toDouble() * targetHz) / sampleRate)).toInt()
        val w = (2.0 * PI * k) / length
        val coeff = 2.0 * cos(w)
        var s0 = 0.0
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until length) {
            s0 = samples[i] + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        return max(0.0, s1 * s1 + s2 * s2 - coeff * s1 * s2)
    }

    private fun pearsonRotate(chroma: List<Double>, profile: DoubleArray, rootShift: Int): Double {
        val meanC = chroma.average()
        val meanP = profile.average()
        var num = 0.0
        var denC = 0.0
        var denP = 0.0
        for (i in 0..11) {
            val c = chroma[(i + rootShift) % 12] - meanC
            val p = profile[i] - meanP
            num += c * p
            denC += c * c
            denP += p * p
        }
        val den = kotlin.math.sqrt(denC * denP)
        return if (den > 1e-9) num / den else 0.0
    }

    private fun readU16(bytes: ByteArray, off: Int): Int =
        ((bytes[off].toInt() and 0xFF) shl 8) or (bytes[off + 1].toInt() and 0xFF)

    private fun readU32(bytes: ByteArray, off: Int): Int =
        ((bytes[off].toInt() and 0xFF) shl 24) or
            ((bytes[off + 1].toInt() and 0xFF) shl 16) or
            ((bytes[off + 2].toInt() and 0xFF) shl 8) or
            (bytes[off + 3].toInt() and 0xFF)

    private fun readVlq(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int> {
        var value = 0
        var pos = start
        var count = 0
        while (pos < end && count < 4) {
            val b = bytes[pos++].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            if ((b and 0x80) == 0) break
            count++
        }
        return value to pos
    }
}
