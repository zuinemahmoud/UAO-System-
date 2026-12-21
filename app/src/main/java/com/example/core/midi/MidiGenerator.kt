package com.example.core.midi

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class MidiGenRole(val label: String) {
    MELODY("Melody"),
    BASS("Bass"),
    CHORDS("Chords"),
    RHYTHM("Rhythm"),
    ARPEGGIO("Arpeggio"),
    ELECTRONIC("Electronic"),
    COMPOSITION("Mini Composition")
}

enum class MidiScaleType(val label: String, val intervals: List<Int>) {
    MAJOR("Major", listOf(0, 2, 4, 5, 7, 9, 11)),
    MINOR("Minor", listOf(0, 2, 3, 5, 7, 8, 10)),
    DORIAN("Dorian", listOf(0, 2, 3, 5, 7, 9, 10)),
    PHRYGIAN("Phrygian", listOf(0, 1, 3, 5, 7, 8, 10)),
    PENTATONIC_MINOR("Pentatonic Minor", listOf(0, 3, 5, 7, 10)),
    PENTATONIC_MAJOR("Pentatonic Major", listOf(0, 2, 4, 7, 9)),
    HARMONIC_MINOR("Harmonic Minor", listOf(0, 2, 3, 5, 7, 8, 11)),
    HIJAZ("Hijaz", listOf(0, 1, 4, 5, 7, 8, 10))
}

data class MidiGenParams(
    val role: MidiGenRole = MidiGenRole.MELODY,
    val rootPitchClass: Int = 0, // 0 = C .. 11 = B
    val scale: MidiScaleType = MidiScaleType.MINOR,
    val bpm: Int = 120,
    val bars: Int = 1,
    val complexity: Float = 0.5f, // 0..1
    val density: Float = 0.6f,    // 0..1
    val minPitch: Int = 48,
    val maxPitch: Int = 84,
    val seed: Long = 2026L
)

/**
 * Deterministic, 100% offline procedural MIDI generator producing melodies, basslines,
 * chord progressions, rhythmic patterns, arpeggios, electronic motifs, and multi-bar
 * mini compositions — plus musical variations.
 *
 * Reuses [MidiEngine], [MidiPattern], and [MidiNoteEvent] directly.
 */
object MidiGenerator {

    private val MINOR_PROGRESSIONS = listOf(
        listOf(0, 5, 2, 6), // i - VI - III - VII
        listOf(0, 3, 4, 0), // i - iv - v - i
        listOf(0, 5, 3, 4), // i - VI - iv - v
        listOf(0, 6, 5, 4)  // i - VII - VI - v
    )

    private val MAJOR_PROGRESSIONS = listOf(
        listOf(0, 4, 5, 3), // I - V - vi - IV
        listOf(0, 3, 4, 0), // I - IV - V - I
        listOf(0, 5, 3, 4), // I - vi - IV - V
        listOf(1, 4, 0, 5)  // ii - V - I - vi
    )

    fun generate(params: MidiGenParams): MidiPattern {
        val safeBars = params.bars.coerceIn(1, 8)
        val totalSteps = safeBars * 16
        val safeBpm = params.bpm.coerceIn(40, 240)
        val rootPc = ((params.rootPitchClass % 12) + 12) % 12
        val complexity = params.complexity.coerceIn(0f, 1f)
        val density = params.density.coerceIn(0.05f, 1f)
        val rng = Random(params.seed)

        val lo = min(params.minPitch, params.maxPitch).coerceIn(24, 96)
        val hi = max(params.minPitch, params.maxPitch).coerceIn(lo + 7, 108)
        val pool = buildScalePool(rootPc, params.scale, lo, hi)
        val rootMidiBase = (lo + ((rootPc - (lo % 12) + 12) % 12)).coerceIn(lo, hi)

        val notes = when (params.role) {
            MidiGenRole.MELODY -> generateMelody(pool, totalSteps, density, complexity, rng)
            MidiGenRole.BASS -> generateBass(rootPc, params.scale, totalSteps, density, complexity, max(28, min(lo, 48)), rng)
            MidiGenRole.CHORDS -> generateChords(rootPc, params.scale, safeBars, complexity, max(48, min(lo + 12, 60)), hi)
            MidiGenRole.RHYTHM -> generateRhythm(totalSteps, density, complexity, rng)
            MidiGenRole.ARPEGGIO -> generateArpeggio(pool, rootPc, params.scale, totalSteps, density, complexity, rng)
            MidiGenRole.ELECTRONIC -> generateElectronic(rootPc, params.scale, totalSteps, density, complexity, rng)
            MidiGenRole.COMPOSITION -> generateComposition(rootPc, params.scale, safeBars, density, complexity, rng)
        }

        val keyLabel = MidiEngine.NOTE_NAMES[rootPc]
        return MidiPattern(
            name = "UAO ${params.role.label} $keyLabel ${params.scale.label}",
            bpm = safeBpm,
            totalSteps = totalSteps,
            ticksPerQuarter = 480,
            notes = notes
                .map {
                    it.copy(
                        pitch = it.pitch.coerceIn(0, 127),
                        startStep = it.startStep.coerceIn(0, totalSteps - 1),
                        durationSteps = it.durationSteps.coerceIn(1, totalSteps - it.startStep.coerceIn(0, totalSteps - 1)),
                        velocity = it.velocity.coerceIn(20, 127)
                    )
                }
                .distinctBy { it.pitch to it.startStep }
                .sortedWith(compareBy({ it.startStep }, { it.pitch }))
        )
    }

    /**
     * Generates a musical variation of an existing [MidiPattern] while preserving its tempo,
     * length, and tonal anchor. Supports deterministic seeding for tests & undo/redo.
     */
    fun generateVariation(
        base: MidiPattern,
        scale: MidiScaleType = MidiScaleType.MINOR,
        rootPitchClass: Int = 0,
        intensity: Float = 0.4f,
        seed: Long = base.notes.size * 31L + 7L
    ): MidiPattern {
        val rng = Random(seed)
        val amt = intensity.coerceIn(0.05f, 1f)
        val pool = buildScalePool(((rootPitchClass % 12) + 12) % 12, scale, 36, 96)
        val maxStep = base.totalSteps.coerceAtLeast(16)
        val out = mutableListOf<MidiNoteEvent>()

        for (note in base.notes) {
            val roll = rng.nextFloat()
            when {
                roll < amt * 0.12f && base.notes.size > 4 -> {
                    // Occasional rhythmic rest
                    continue
                }
                roll < amt * 0.50f && pool.isNotEmpty() -> {
                    // Shift by 1–2 scale degrees
                    val idx = pool.indexOfFirst { it >= note.pitch }.let { if (it < 0) pool.size / 2 else it }
                    val shift = if (rng.nextBoolean()) 1 else -1
                    val nextPitch = pool[(idx + shift * (if (amt > 0.6f) 2 else 1)).coerceIn(0, pool.lastIndex)]
                    val nextVel = (note.velocity + rng.nextInt(-14, 15)).coerceIn(45, 125)
                    out.add(note.copy(pitch = nextPitch, velocity = nextVel))
                }
                roll < amt * 0.72f -> {
                    // Subtle timing syncopation within bounds
                    val shiftStep = if (rng.nextBoolean()) 1 else -1
                    val nextStart = (note.startStep + shiftStep).coerceIn(0, maxStep - 1)
                    out.add(note.copy(startStep = nextStart))
                }
                else -> {
                    out.add(note.copy(velocity = (note.velocity + rng.nextInt(-8, 9)).coerceIn(45, 125)))
                }
            }
        }

        // Occasional passing tone
        if (pool.isNotEmpty() && rng.nextFloat() < amt) {
            val step = rng.nextInt(0, maxStep)
            if (out.none { it.startStep == step }) {
                val p = pool[rng.nextInt(pool.size / 3, (pool.size * 2 / 3).coerceAtLeast(1))]
                out.add(MidiNoteEvent(pitch = p, startStep = step, durationSteps = 1, velocity = 78))
            }
        }

        return base.copy(
            name = "${base.name} var",
            notes = out.distinctBy { it.pitch to it.startStep }.sortedWith(compareBy({ it.startStep }, { it.pitch }))
        )
    }

    fun buildScalePool(rootPitchClass: Int, scale: MidiScaleType, minPitch: Int, maxPitch: Int): List<Int> {
        val pcSet = scale.intervals.map { (rootPitchClass + it) % 12 }.toSet()
        return (minPitch..maxPitch).filter { (it % 12) in pcSet }
    }

    private fun generateMelody(
        pool: List<Int>,
        totalSteps: Int,
        density: Float,
        complexity: Float,
        rng: Random
    ): List<MidiNoteEvent> {
        if (pool.isEmpty()) return emptyList()
        val out = mutableListOf<MidiNoteEvent>()
        var idx = (pool.size / 2).coerceIn(0, pool.lastIndex)
        var step = 0
        while (step < totalSteps) {
            val isStrongBeat = step % 4 == 0
            val prob = if (isStrongBeat) (density * 0.85f + 0.15f) else (density * 0.72f)
            if (rng.nextFloat() < prob) {
                val maxLeap = if (complexity > 0.65f) 4 else if (complexity > 0.35f) 2 else 1
                val delta = rng.nextInt(-maxLeap, maxLeap + 1)
                idx = (idx + delta).coerceIn(0, pool.lastIndex)
                val dur = when {
                    isStrongBeat && rng.nextFloat() < (1f - complexity) * 0.6f -> 2
                    rng.nextFloat() < 0.25f -> 2
                    else -> 1
                }
                val vel = (if (isStrongBeat) 104 else 84) + rng.nextInt(-10, 12)
                out.add(MidiNoteEvent(pool[idx], step, dur, vel.coerceIn(55, 122)))
                step += if (complexity < 0.35f && dur > 1) 2 else 1
            } else {
                step += 1
            }
        }
        return out
    }

    private fun generateBass(
        rootPc: Int,
        scale: MidiScaleType,
        totalSteps: Int,
        density: Float,
        complexity: Float,
        baseOctave: Int,
        rng: Random
    ): List<MidiNoteEvent> {
        val out = mutableListOf<MidiNoteEvent>()
        val isMinorLike = scale.intervals.contains(3)
        val prog = (if (isMinorLike) MINOR_PROGRESSIONS else MAJOR_PROGRESSIONS)[rng.nextInt(4)]
        val bars = max(1, totalSteps / 16)
        for (bar in 0 until bars) {
            val degree = prog[bar % prog.size] % scale.intervals.size
            val chordRoot = normalizeToRange(baseOctave + rootPc + scale.intervals[degree], 28, 52)
            val fifth = chordRoot + 7
            val octave = (chordRoot + 12).coerceAtMost(60)
            val barStart = bar * 16
            // Anchor on beat 1
            out.add(MidiNoteEvent(chordRoot, barStart, 2, 110))
            for (sub in 2 until 16) {
                val strong = sub % 4 == 0
                val offbeat = sub % 4 == 2
                val chance = when {
                    strong -> density * 0.85f
                    offbeat -> density * (0.4f + complexity * 0.45f)
                    else -> complexity * density * 0.35f
                }
                if (rng.nextFloat() < chance) {
                    val pitch = when {
                        strong -> chordRoot
                        rng.nextFloat() < 0.25f -> octave
                        rng.nextFloat() < 0.55f -> fifth
                        else -> chordRoot
                    }
                    out.add(MidiNoteEvent(pitch, barStart + sub, if (strong) 2 else 1, if (strong) 102 else 82))
                }
            }
        }
        return out
    }

    private fun generateChords(
        rootPc: Int,
        scale: MidiScaleType,
        bars: Int,
        complexity: Float,
        basePitch: Int,
        maxPitch: Int
    ): List<MidiNoteEvent> {
        val out = mutableListOf<MidiNoteEvent>()
        val isMinorLike = scale.intervals.contains(3)
        val prog = if (isMinorLike) MINOR_PROGRESSIONS[0] else MAJOR_PROGRESSIONS[0]
        val scaleLen = scale.intervals.size
        for (bar in 0 until bars) {
            val deg = prog[bar % prog.size]
            val triadDegrees = if (complexity > 0.65f) listOf(0, 2, 4, 6) else listOf(0, 2, 4)
            val step = bar * 16
            for ((i, offset) in triadDegrees.withIndex()) {
                val totalDeg = deg + offset
                val octaveShift = (totalDeg / scaleLen) * 12
                val interval = scale.intervals[totalDeg % scaleLen]
                val pitch = normalizeToRange(basePitch + rootPc + interval + octaveShift, 45, maxPitch)
                out.add(MidiNoteEvent(pitch, step, 8, (88 - i * 4).coerceAtLeast(62)))
                if (complexity > 0.35f) {
                    out.add(MidiNoteEvent(pitch, step + 8, 8, (76 - i * 4).coerceAtLeast(56)))
                }
            }
        }
        return out
    }

    private fun generateRhythm(
        totalSteps: Int,
        density: Float,
        complexity: Float,
        rng: Random
    ): List<MidiNoteEvent> {
        // GM drum mapping: 36=Kick, 38=Snare, 42=Closed Hat, 46=Open Hat, 39=Clap
        val out = mutableListOf<MidiNoteEvent>()
        for (step in 0 until totalSteps) {
            val pos = step % 16
            // Kick on 0, 8 (+ syncopation)
            if (pos == 0 || pos == 8 || (complexity > 0.4f && pos == 10 && rng.nextFloat() < density)) {
                out.add(MidiNoteEvent(36, step, 1, 118))
            }
            // Snare / clap on 4, 12
            if (pos == 4 || pos == 12) {
                out.add(MidiNoteEvent(38, step, 1, 108))
            }
            // Hi-hat grid
            val hatStep = if (density > 0.55f) step % 2 == 0 else pos % 4 == 2
            if (hatStep || (complexity > 0.7f && rng.nextFloat() < density * 0.45f)) {
                val isOpen = pos == 14 && complexity > 0.5f
                out.add(MidiNoteEvent(if (isOpen) 46 else 42, step, 1, if (pos % 4 == 0) 92 else 74))
            }
        }
        return out
    }

    private fun generateArpeggio(
        pool: List<Int>,
        rootPc: Int,
        scale: MidiScaleType,
        totalSteps: Int,
        density: Float,
        complexity: Float,
        rng: Random
    ): List<MidiNoteEvent> {
        val chordPool = buildScalePool(rootPc, scale, 48, 84)
            .filter { p ->
                val rel = (p - rootPc + 12) % 12
                rel == 0 || rel == scale.intervals.getOrElse(2) { 4 } || rel == scale.intervals.getOrElse(4) { 7 }
            }
            .ifEmpty { pool }
        if (chordPool.isEmpty()) return emptyList()
        val out = mutableListOf<MidiNoteEvent>()
        val stride = if (density > 0.65f) 1 else 2
        var idx = 0
        var dir = 1
        var step = 0
        while (step < totalSteps) {
            val pitch = chordPool[idx.coerceIn(0, chordPool.lastIndex)]
            out.add(MidiNoteEvent(pitch, step, stride, if (step % 4 == 0) 104 else 86))
            idx += dir
            if (idx >= chordPool.size - 1 || idx <= 0) {
                dir = -dir
                idx = idx.coerceIn(0, chordPool.lastIndex)
            }
            if (complexity > 0.6f && rng.nextFloat() < 0.2f) {
                idx = (idx + 1) % chordPool.size
            }
            step += stride
        }
        return out
    }

    private fun generateElectronic(
        rootPc: Int,
        scale: MidiScaleType,
        totalSteps: Int,
        density: Float,
        complexity: Float,
        rng: Random
    ): List<MidiNoteEvent> {
        val out = mutableListOf<MidiNoteEvent>()
        val bassPitch = normalizeToRange(36 + rootPc, 36, 47)
        val leadPool = buildScalePool(rootPc, scale, 60, 84)
        for (step in 0 until totalSteps) {
            val pos = step % 16
            // 4-on-the-floor kick pulse
            if (pos % 4 == 0) out.add(MidiNoteEvent(36, step, 1, 118))
            // Offbeat bassline
            if (pos % 4 == 2 && rng.nextFloat() < (0.6f + density * 0.4f)) {
                out.add(MidiNoteEvent(bassPitch, step, 1, 102))
            }
            // Crisp stab / lead motif
            if (leadPool.isNotEmpty() && (pos == 0 || pos == 3 || pos == 6 || pos == 11 || pos == 14) && rng.nextFloat() < density) {
                val p = leadPool[(pos + rng.nextInt(0, if (complexity > 0.5f) 4 else 2)) % leadPool.size]
                out.add(MidiNoteEvent(p, step, 1, 90))
            }
        }
        return out
    }

    private fun generateComposition(
        rootPc: Int,
        scale: MidiScaleType,
        bars: Int,
        density: Float,
        complexity: Float,
        rng: Random
    ): List<MidiNoteEvent> {
        val totalSteps = bars * 16
        val pool = buildScalePool(rootPc, scale, 60, 84)
        val bass = generateBass(rootPc, scale, totalSteps, (density * 0.85f).coerceAtLeast(0.3f), complexity, 36, rng)
        val chords = generateChords(rootPc, scale, bars, complexity * 0.6f, 48, 72)
        val melody = generateMelody(pool, totalSteps, density * 0.7f, complexity, rng)
        return (bass + chords + melody).sortedWith(compareBy({ it.startStep }, { it.pitch }))
    }

    private fun normalizeToRange(pitch: Int, minP: Int, maxP: Int): Int {
        var p = pitch
        while (p < minP) p += 12
        while (p > maxP) p -= 12
        return p.coerceIn(0, 127)
    }
}
