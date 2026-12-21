package com.example.core.models

/**
 * Two clearly distinct primary environments sharing the exact same active track,
 * playback position, and project state.
 */
enum class AppWorkspaceMode(val shortLabel: String, val title: String) {
    LISTEN_LIBRARY("Listen & Library", "Mode A · Listen & Library"),
    STUDIO_EDITING("Studio & Editing", "Mode B · Studio & Editing")
}

/**
 * Progressive UI complexity selector across major tools.
 */
enum class ExperienceLevel(val label: String) {
    SIMPLE("Simple"),
    CUSTOM("Custom"),
    ADVANCED("Advanced")
}

/**
 * Intensity scaling for original UAO mastering styles (never applied to MFTH protected chain).
 */
enum class MasterIntensity(val label: String, val factor: Float) {
    LIGHT("Light", 0.65f),
    NORMAL("Normal", 1.0f),
    HEAVY("Heavy", 1.35f)
}

/**
 * 8 original UAO Mastering Styles (all free, zero subscription required).
 * Preserves UAO-V9 Pro engine parameters cleanly and never mutates MfthReferenceChain.
 */
enum class UaoMasterStyle(
    val id: String,
    val label: String,
    val description: String,
    val targetLufs: Float,
    val ceilingDbtp: Float,
    val highPassHz: Float,
    val lowShelfDb: Float,
    val lowMidDipDb: Float,
    val presenceDb: Float,
    val airShelfDb: Float,
    val sideAirDb: Float,
    val monoMakerHz: Float,
    val deEsserAmount: Float,
    val multibandEnabled: Boolean,
    val saturationDrive: Float,
    val softClipEnabled: Boolean,
    val compThresholdDb: Float,
    val compRatio: Float,
    val stereoWidth: Float
) {
    UNIVERSAL(
        "universal", "UNIVERSAL", "Balanced transparent general mastering",
        -14.0f, -1.0f, 28f, 0.8f, -0.7f, 0.9f, 1.1f, 0.5f, 110f, 0.25f, true, 0.14f, true, -16f, 2.5f, 1.08f
    ),
    FIRE(
        "fire", "FIRE", "Punch, drive & energetic loudness",
        -10.5f, -0.8f, 30f, 1.6f, -1.0f, 1.4f, 1.5f, 0.8f, 120f, 0.30f, true, 0.28f, true, -18f, 3.2f, 1.12f
    ),
    CLARITY(
        "clarity", "CLARITY", "Definition, articulation & vocal presence",
        -13.5f, -1.0f, 34f, 0.2f, -1.2f, 1.7f, 2.0f, 0.6f, 130f, 0.38f, true, 0.10f, false, -15f, 2.2f, 1.06f
    ),
    TAPE(
        "tape", "TAPE", "Controlled analog harmonic warmth",
        -13.0f, -1.0f, 26f, 1.2f, -0.3f, 0.4f, 0.6f, 0.2f, 100f, 0.20f, true, 0.34f, true, -17f, 2.4f, 1.04f
    ),
    NATURAL(
        "natural", "NATURAL", "Preserve original mix dynamics & tone",
        -16.0f, -1.2f, 24f, 0.0f, 0.0f, 0.0f, 0.2f, 0.0f, 80f, 0.12f, false, 0.03f, false, -12f, 1.5f, 1.00f
    ),
    CINEMATIC(
        "cinematic", "CINEMATIC", "Controlled depth, sub-weight & impact",
        -14.5f, -1.0f, 24f, 1.4f, -0.5f, 0.6f, 1.2f, 0.9f, 95f, 0.22f, true, 0.16f, true, -15f, 2.0f, 1.16f
    ),
    SPATIAL(
        "spatial", "SPATIAL", "Stereo width, air & immersive space",
        -14.0f, -1.0f, 28f, 0.5f, -0.6f, 0.8f, 1.6f, 1.4f, 125f, 0.25f, true, 0.12f, true, -15f, 2.2f, 1.24f
    ),
    PUNCH(
        "punch", "PUNCH", "Rhythmic transient impact & tight low end",
        -12.0f, -0.9f, 32f, 1.3f, -1.1f, 1.2f, 1.0f, 0.5f, 130f, 0.26f, true, 0.22f, true, -17f, 3.0f, 1.07f
    );

    /**
     * Scales tonal/dynamic offsets cleanly by intensity factor [0.35..1.5].
     * Always disables useMfthReferenceChain so the protected MFTH preset stays untouched.
     */
    fun toMasterParams(intensityFactor: Float = 1.0f, bitDepth: Int = 24): MasterParams {
        val k = intensityFactor.coerceIn(0.35f, 1.5f)
        val scaledWidth = (1.0f + (stereoWidth - 1.0f) * k).coerceIn(0.8f, 1.4f)
        val scaledRatio = (1.0f + (compRatio - 1.0f) * k).coerceIn(1.2f, 4.5f)
        val scaledLufs = (targetLufs + (k - 1.0f) * 1.4f).coerceIn(-23.0f, -8.5f)
        return MasterParams(
            presetName = "UAO · $label (${(k * 100).toInt()}%)",
            targetLufs = scaledLufs,
            ceilingDbtp = ceilingDbtp,
            highPassHz = highPassHz,
            lowShelfDb = (lowShelfDb * k).coerceIn(-4f, 4f),
            lowMidDipDb = (lowMidDipDb * k).coerceIn(-4f, 4f),
            presenceDb = (presenceDb * k).coerceIn(-4f, 4f),
            airShelfDb = (airShelfDb * k).coerceIn(-4f, 4f),
            sideAirDb = (sideAirDb * k).coerceIn(-2f, 3f),
            monoMakerHz = monoMakerHz,
            deEsserAmount = (deEsserAmount * k).coerceIn(0f, 0.85f),
            multibandEnabled = multibandEnabled,
            saturationDrive = (saturationDrive * k).coerceIn(0f, 0.6f),
            softClipEnabled = softClipEnabled,
            compThresholdDb = compThresholdDb,
            compRatio = scaledRatio,
            stereoWidth = scaledWidth,
            outputBitDepth = bitDepth,
            useMfthReferenceChain = false
        )
    }
}
