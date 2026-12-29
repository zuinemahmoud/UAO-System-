package com.example.core.audio

import com.example.core.midi.MidiEngine
import com.example.core.midi.MidiPattern
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

enum class OscillatorType(val label: String) {
    SINE("Sine"),
    TRIANGLE("Triangle"),
    SQUARE("Square"),
    SAWTOOTH("Sawtooth"),
    NOISE("Noise")
}

data class SynthPreset(
    val id: String,
    val name: String,
    val oscillator: OscillatorType,
    val secondaryOsc: OscillatorType? = null,
    val secondaryMix: Float = 0.25f,
    val detuneCents: Float = 0f,
    val attackMs: Float = 10f,
    val decayMs: Float = 90f,
    val sustain: Float = 0.65f,
    val releaseMs: Float = 120f,
    val filterCutoffHz: Float = 4500f,
    val filterResonance: Float = 0.15f,
    val gain: Float = 0.30f,
    val note: String = ""
)

/**
 * Extension point for future user-installed or SF2/WAV sample banks.
 * Keeping this interface explicit avoids pretending realistic acoustic samples are bundled.
 */
interface SynthSampleBank {
    val name: String
    fun hasSampleForPitch(midiPitch: Int): Boolean
    fun renderSampleFrame(midiPitch: Int, frameOffset: Long, sampleRate: Int): Double
}

/**
 * Lightweight, 100% offline polyphonic software synthesizer with:
 * - Oscillators: Sine, Triangle, Square, Sawtooth, Noise
 * - ADSR envelope
 * - One-pole/state-variable resonant low-pass filter
 * - 7 built-in presets (including "Piano Synth", explicitly labeled synthetic)
 * - Single-note preview WAV & full [MidiPattern] WAV rendering
 */
object SoftSynth {

    val BUILT_IN_PRESETS: List<SynthPreset> = listOf(
        SynthPreset(
            id = "piano_synth",
            name = "Piano Synth",
            oscillator = OscillatorType.TRIANGLE,
            secondaryOsc = OscillatorType.SINE,
            secondaryMix = 0.45f,
            detuneCents = 2f,
            attackMs = 6f,
            decayMs = 240f,
            sustain = 0.32f,
            releaseMs = 220f,
            filterCutoffHz = 3800f,
            filterResonance = 0.12f,
            gain = 0.30f,
            note = "Synthetic percussive keys (not a sampled acoustic grand)"
        ),
        SynthPreset(
            id = "bass",
            name = "Bass",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.SINE,
            secondaryMix = 0.40f,
            attackMs = 8f,
            decayMs = 120f,
            sustain = 0.55f,
            releaseMs = 90f,
            filterCutoffHz = 900f,
            filterResonance = 0.30f,
            gain = 0.34f
        ),
        SynthPreset(
            id = "deep_bass",
            name = "Deep Bass",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.22f,
            attackMs = 12f,
            decayMs = 180f,
            sustain = 0.72f,
            releaseMs = 140f,
            filterCutoffHz = 420f,
            filterResonance = 0.22f,
            gain = 0.38f
        ),
        SynthPreset(
            id = "lead",
            name = "Lead",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.SQUARE,
            secondaryMix = 0.28f,
            detuneCents = 8f,
            attackMs = 10f,
            decayMs = 80f,
            sustain = 0.78f,
            releaseMs = 110f,
            filterCutoffHz = 5600f,
            filterResonance = 0.28f,
            gain = 0.26f
        ),
        SynthPreset(
            id = "pad",
            name = "Pad",
            oscillator = OscillatorType.TRIANGLE,
            secondaryOsc = OscillatorType.SAWTOOTH,
            secondaryMix = 0.30f,
            detuneCents = 12f,
            attackMs = 160f,
            decayMs = 260f,
            sustain = 0.80f,
            releaseMs = 420f,
            filterCutoffHz = 2200f,
            filterResonance = 0.14f,
            gain = 0.24f
        ),
        SynthPreset(
            id = "pluck",
            name = "Pluck",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.35f,
            attackMs = 2f,
            decayMs = 140f,
            sustain = 0.08f,
            releaseMs = 110f,
            filterCutoffHz = 2800f,
            filterResonance = 0.32f,
            gain = 0.32f
        ),
        SynthPreset(
            id = "percussion",
            name = "Electronic Percussion",
            oscillator = OscillatorType.NOISE,
            secondaryOsc = OscillatorType.SINE,
            secondaryMix = 0.50f,
            attackMs = 1f,
            decayMs = 85f,
            sustain = 0.02f,
            releaseMs = 55f,
            filterCutoffHz = 3400f,
            filterResonance = 0.20f,
            gain = 0.36f,
            note = "Synthetic percussive drums (maps MIDI 36/38/42/46 distinctly)"
        ),
        SynthPreset(
            id = "electric_keys",
            name = "Electric Keys",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.32f,
            detuneCents = 4f,
            attackMs = 4f,
            decayMs = 310f,
            sustain = 0.28f,
            releaseMs = 260f,
            filterCutoffHz = 2900f,
            filterResonance = 0.16f,
            gain = 0.30f,
            note = "Warm synthetic tine-style electric keys"
        ),
        SynthPreset(
            id = "acid_bass",
            name = "Acid Bass 303",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.SQUARE,
            secondaryMix = 0.18f,
            attackMs = 3f,
            decayMs = 150f,
            sustain = 0.26f,
            releaseMs = 70f,
            filterCutoffHz = 1150f,
            filterResonance = 0.62f,
            gain = 0.31f,
            note = "High-resonance squelchy synth bass"
        ),
        SynthPreset(
            id = "sub_808",
            name = "Sub 808",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.12f,
            attackMs = 5f,
            decayMs = 420f,
            sustain = 0.18f,
            releaseMs = 280f,
            filterCutoffHz = 260f,
            filterResonance = 0.10f,
            gain = 0.42f,
            note = "Clean deep sub-bass tone for 808 patterns"
        ),
        SynthPreset(
            id = "brass_lead",
            name = "Bright Brass Lead",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.SAWTOOTH,
            secondaryMix = 0.55f,
            detuneCents = 10f,
            attackMs = 38f,
            decayMs = 140f,
            sustain = 0.72f,
            releaseMs = 150f,
            filterCutoffHz = 4800f,
            filterResonance = 0.22f,
            gain = 0.25f
        ),
        SynthPreset(
            id = "strings_pad",
            name = "Lush Strings Pad",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.52f,
            detuneCents = 14f,
            attackMs = 240f,
            decayMs = 320f,
            sustain = 0.85f,
            releaseMs = 520f,
            filterCutoffHz = 2600f,
            filterResonance = 0.12f,
            gain = 0.22f
        ),
        SynthPreset(
            id = "bell_pluck",
            name = "Crystal Bell Pluck",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.SQUARE,
            secondaryMix = 0.20f,
            detuneCents = 3f,
            attackMs = 1f,
            decayMs = 280f,
            sustain = 0.05f,
            releaseMs = 340f,
            filterCutoffHz = 6200f,
            filterResonance = 0.24f,
            gain = 0.28f
        ),
        SynthPreset(
            id = "ambient_drone",
            name = "Ambient Drone",
            oscillator = OscillatorType.TRIANGLE,
            secondaryOsc = OscillatorType.SINE,
            secondaryMix = 0.60f,
            detuneCents = 16f,
            attackMs = 450f,
            decayMs = 600f,
            sustain = 0.90f,
            releaseMs = 900f,
            filterCutoffHz = 1200f,
            filterResonance = 0.18f,
            gain = 0.24f
        ),
        SynthPreset(
            id = "chip_square",
            name = "Chip Square Lead",
            oscillator = OscillatorType.SQUARE,
            secondaryOsc = null,
            attackMs = 2f,
            decayMs = 60f,
            sustain = 0.80f,
            releaseMs = 65f,
            filterCutoffHz = 7200f,
            filterResonance = 0.08f,
            gain = 0.22f,
            note = "Retro 8-bit square wave lead"
        ),
        SynthPreset(
            id = "organ_tone",
            name = "Warm Organ",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.TRIANGLE,
            secondaryMix = 0.50f,
            detuneCents = 3f,
            attackMs = 8f,
            decayMs = 40f,
            sustain = 0.92f,
            releaseMs = 60f,
            filterCutoffHz = 3200f,
            filterResonance = 0.10f,
            gain = 0.26f,
            note = "Sustained drawbar-style studio organ"
        ),
        SynthPreset(
            id = "fm_glass",
            name = "Glass Keys",
            oscillator = OscillatorType.SINE,
            secondaryOsc = OscillatorType.SAWTOOTH,
            secondaryMix = 0.16f,
            detuneCents = 6f,
            attackMs = 3f,
            decayMs = 360f,
            sustain = 0.18f,
            releaseMs = 420f,
            filterCutoffHz = 5400f,
            filterResonance = 0.18f,
            gain = 0.27f,
            note = "Airy crystalline synth keys for pop & ambient"
        ),
        SynthPreset(
            id = "warm_analog_bass",
            name = "Analog Fat Bass",
            oscillator = OscillatorType.SAWTOOTH,
            secondaryOsc = OscillatorType.SAWTOOTH,
            secondaryMix = 0.48f,
            detuneCents = 7f,
            attackMs = 6f,
            decayMs = 190f,
            sustain = 0.60f,
            releaseMs = 110f,
            filterCutoffHz = 760f,
            filterResonance = 0.34f,
            gain = 0.33f,
            note = "Dual detuned saw analog bass with warm cutoff"
        )
    )

    fun findPreset(id: String): SynthPreset =
        BUILT_IN_PRESETS.firstOrNull { it.id == id } ?: BUILT_IN_PRESETS.first()

    /** Evaluates a single normalized oscillator cycle for phase in [0, 1). */
    fun sampleOscillator(type: OscillatorType, phase: Double, rng: Random? = null): Double {
        val p = phase - kotlin.math.floor(phase)
        return when (type) {
            OscillatorType.SINE -> sin(2.0 * PI * p)
            OscillatorType.TRIANGLE -> 4.0 * abs(p - 0.5) - 1.0
            OscillatorType.SQUARE -> if (p < 0.5) 1.0 else -1.0
            OscillatorType.SAWTOOTH -> 2.0 * p - 1.0
            OscillatorType.NOISE -> (rng?.nextDouble(-1.0, 1.0) ?: ((sin(p * 12345.6789) * 43758.5453) % 1.0 * 2.0 - 1.0))
        }
    }

    /** Computes ADSR envelope gain at [relFrame] for a note ending at [noteLenFrames]. */
    fun computeAdsr(
        relFrame: Long,
        noteLenFrames: Long,
        preset: SynthPreset,
        sampleRate: Int
    ): Double {
        if (relFrame < 0L) return 0.0
        val attackF = max(1L, ((preset.attackMs / 1000.0) * sampleRate).toLong())
        val decayF = max(1L, ((preset.decayMs / 1000.0) * sampleRate).toLong())
        val releaseF = max(1L, ((preset.releaseMs / 1000.0) * sampleRate).toLong())
        val sus = preset.sustain.toDouble().coerceIn(0.0, 1.0)

        if (relFrame >= noteLenFrames) {
            val rPos = relFrame - noteLenFrames
            if (rPos >= releaseF) return 0.0
            val levelAtRelease = levelBeforeRelease(noteLenFrames, attackF, decayF, sus)
            return levelAtRelease * (1.0 - rPos.toDouble() / releaseF.toDouble()).coerceIn(0.0, 1.0)
        }
        return levelBeforeRelease(relFrame, attackF, decayF, sus)
    }

    private fun levelBeforeRelease(pos: Long, attackF: Long, decayF: Long, sus: Double): Double = when {
        pos < attackF -> pos.toDouble() / attackF.toDouble()
        pos < attackF + decayF -> {
            val dRatio = (pos - attackF).toDouble() / decayF.toDouble()
            1.0 - (1.0 - sus) * dRatio
        }
        else -> sus
    }

    /** Renders a single note preview WAV for auditioning presets or oscillator settings. */
    fun renderNotePreviewWav(
        midiPitch: Int,
        preset: SynthPreset,
        outputWav: File,
        durationSeconds: Double = 0.85,
        sampleRate: Int = 44100
    ): Long {
        val sr = sampleRate.coerceIn(22050, 48000)
        val totalFrames = max(sr / 10, (durationSeconds * sr).toInt()).toLong()
        val noteLenFrames = (totalFrames * 0.7).toLong().coerceAtLeast(1L)
        val pattern = MidiPattern(
            name = "Preview ${MidiEngine.noteName(midiPitch)}",
            bpm = 120,
            totalSteps = 4,
            notes = listOf(com.example.core.midi.MidiNoteEvent(midiPitch, 0, 2, 108))
        )
        return renderPatternToWav(pattern, preset, outputWav, sr, fixedTotalFrames = totalFrames, fixedNoteLen = noteLenFrames)
    }

    /**
     * Renders a full [MidiPattern] to a stereo 16-bit WAV file using constant-RAM streaming.
     * Supports cooperative cancellation and optional [SynthSampleBank].
     */
    fun renderPatternToWav(
        pattern: MidiPattern,
        preset: SynthPreset,
        outputWav: File,
        sampleRate: Int = 44100,
        sampleBank: SynthSampleBank? = null,
        fixedTotalFrames: Long? = null,
        fixedNoteLen: Long? = null,
        isCancelled: () -> Boolean = { false }
    ): Long {
        val sr = sampleRate.coerceIn(22050, 48000)
        val stepSeconds = 60.0 / (pattern.bpm.coerceIn(40, 240) * 4.0)
        val releaseTailSec = (preset.releaseMs / 1000.0).coerceIn(0.05, 1.5)
        val totalSeconds = max(0.5, pattern.totalSteps * stepSeconds + releaseTailSec + 0.15)
        val totalFrames = fixedTotalFrames ?: (totalSeconds * sr).toLong()
        val releaseF = max(1L, ((preset.releaseMs / 1000.0) * sr).toLong())
        val detuneRatio = Math.pow(2.0, preset.detuneCents.toDouble() / 1200.0)

        data class ActiveVoice(
            val pitch: Int,
            val freq: Double,
            val startFrame: Long,
            val noteLen: Long,
            val amp: Double,
            var phase1: Double = 0.0,
            var phase2: Double = 0.0
        )

        val voices = pattern.notes.map { n ->
            val startF = (n.startStep.coerceAtLeast(0) * stepSeconds * sr).toLong()
            val lenF = fixedNoteLen ?: (max(1, n.durationSteps) * stepSeconds * sr).toLong()
            ActiveVoice(
                pitch = n.pitch.coerceIn(0, 127),
                freq = MidiEngine.midiToHz(n.pitch.coerceIn(0, 127)),
                startFrame = startF,
                noteLen = lenF,
                amp = (n.velocity.coerceIn(1, 127) / 127.0) * preset.gain.toDouble().coerceIn(0.05, 0.9)
            )
        }

        // State-variable low-pass filter coefficients (stable Chamberlin SVF)
        val cutoff = preset.filterCutoffHz.toDouble().coerceIn(80.0, sr * 0.44)
        val fCoeff = (2.0 * sin(PI * cutoff / sr)).coerceIn(0.005, 0.85)
        val qDamp = (1.0 - preset.filterResonance.toDouble().coerceIn(0.0, 0.85) * 0.82).coerceIn(0.15, 1.0)
        var lowL = 0.0
        var bandL = 0.0

        val rng = Random(4242)
        val chunk = 1024
        val buf = DoubleArray(chunk * 2)
        var written = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, 2, 16).use { writer ->
            var offset = 0L
            while (offset < totalFrames) {
                if (isCancelled()) {
                    throw InterruptedException("Synth rendering cancelled")
                }
                val take = min(chunk.toLong(), totalFrames - offset).toInt()
                for (f in 0 until take) {
                    val absF = offset + f
                    var sum = 0.0
                    for (v in voices) {
                        val rel = absF - v.startFrame
                        if (rel < 0L || rel > v.noteLen + releaseF) continue

                        val env = computeAdsr(rel, v.noteLen, preset, sr)
                        if (env <= 1e-5) continue

                        val sampleVal = when {
                            sampleBank != null && sampleBank.hasSampleForPitch(v.pitch) -> {
                                sampleBank.renderSampleFrame(v.pitch, rel, sr)
                            }
                            preset.id == "percussion" -> {
                                renderPercussionFrame(v.pitch, rel, sr, rng)
                            }
                            else -> {
                                val s1 = sampleOscillator(preset.oscillator, v.phase1, rng)
                                val sec = preset.secondaryOsc
                                val sOut = if (sec != null) {
                                    val s2 = sampleOscillator(sec, v.phase2, rng)
                                    val m = preset.secondaryMix.toDouble().coerceIn(0.0, 1.0)
                                    s1 * (1.0 - m) + s2 * m
                                } else s1
                                v.phase1 += v.freq / sr
                                v.phase2 += (v.freq * detuneRatio) / sr
                                sOut
                            }
                        }
                        sum += sampleVal * env * v.amp
                    }

                    // Apply resonant SVF low-pass filter
                    val high = sum - lowL - qDamp * bandL
                    bandL += fCoeff * high
                    lowL += fCoeff * bandL
                    // Guard numerical stability
                    if (!lowL.isFinite()) {
                        lowL = 0.0
                        bandL = 0.0
                    }
                    val clean = tanh(lowL).coerceIn(-0.98, 0.98)
                    buf[f * 2] = clean
                    buf[f * 2 + 1] = clean
                }
                writer.writeInterleaved(buf, take)
                offset += take
                written += take
            }
        }
        return written
    }

    private fun renderPercussionFrame(midiPitch: Int, relFrame: Long, sampleRate: Int, rng: Random): Double {
        val t = relFrame.toDouble() / sampleRate
        return when (midiPitch) {
            36, 35 -> { // Kick: pitch-drop sine
                val f = 48.0 + 120.0 * exp(-t * 28.0)
                sin(2.0 * PI * f * t) * exp(-t * 10.0)
            }
            38, 40, 39 -> { // Snare/Clap: noise burst + body
                val body = sin(2.0 * PI * 185.0 * t) * exp(-t * 22.0) * 0.55
                val snap = rng.nextDouble(-1.0, 1.0) * exp(-t * 18.0) * 0.65
                body + snap
            }
            else -> { // Hi-hat / shaker: crisp noise
                val decay = if (midiPitch == 46) 9.0 else 36.0
                rng.nextDouble(-1.0, 1.0) * exp(-t * decay) * 0.55
            }
        }
    }
}
