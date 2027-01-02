package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

data class DropoutRepairStats(
    val dropoutsDetected: Int,
    val samplesRepaired: Int,
    val maxGapSamples: Int
)

data class PhaseStereoParams(
    val invertRight: Boolean = false,
    val invertLeft: Boolean = false,
    val bassMonoEnabled: Boolean = true,
    val bassMonoCutoffHz: Double = 110.0,
    val stereoWidth: Double = 1.0 // 0.0 = mono, 1.0 = original, 1.5 = wide
)

data class PhaseStereoStats(
    val correlationBefore: Double,
    val correlationAfter: Double,
    val lowBandCorrelationBefore: Double,
    val lowBandCorrelationAfter: Double,
    val lowBandSideReductionDb: Double,
    val monoCompatibilityOk: Boolean
)

data class TransientShaperParams(
    val attackDb: Double = 0.0,  // -12..+12 dB
    val sustainDb: Double = 0.0  // -12..+12 dB
)

data class TransientShaperStats(
    val framesProcessed: Long,
    val peakAttackGainDb: Double,
    val avgSustainGainDb: Double
)

enum class RepairPreset(val labelKey: String) {
    VINYL("repair_preset_vinyl"),
    CASSETTE("repair_preset_cassette"),
    VOICE("repair_preset_voice"),
    LIVE("repair_preset_live"),
    DIGITAL_MIX("repair_preset_digital_mix")
}

data class RepairPresetConfig(
    val preset: RepairPreset,
    val deClip: Boolean,
    val deClick: Boolean,
    val clickSensitivity: Float,
    val deHum: Boolean,
    val deHumHz: Int,
    val deNoise: Boolean,
    val deNoiseStrength: Float,
    val spectralProminence: Boolean,
    val prominenceStrength: Float,
    val bassMonoHz: Double,
    val dePlosive: Boolean = false,
    val deEss: Boolean = false
)

data class RepairPlanStep(
    val id: String,
    val title: String,
    val reason: String,
    val riskNote: String,
    val recommended: Boolean
)

data class LoudnessMatchStats(
    val dryRmsDbfs: Double,
    val wetRmsDbfs: Double,
    val matchGainDbForWet: Double,
    val deltaRmsDbfs: Double,
    val frameCountAligned: Long
)

/**
 * MISSION 3 — LOT 4: Modular restoration & stereo/transient repair suite.
 * Non-destructive streaming DSP utilities operating in 64-bit IEEE double precision:
 * 1. Short dropout repair (<= 5 ms gaps bounded by active audio, Hermite bridge)
 * 2. Phase polarity, stereo correlation, bass mono-maker crossover & width control
 * 3. Stereo-linked dual-envelope transient shaper (attack / sustain)
 * 4. Curated repair presets (Vinyl, Cassette, Voice, Live, Digital Mix)
 * 5. Transparent "Réparer cette piste" plan generator (never auto-applied without user validation)
 * 6. Aligned Delta-listen (wet - dry) & equal-loudness A/B gain matching
 */
object AudioRepairSuite {

    // -------------------------------------------------------------------------
    // 1. SHORT DROPOUT REPAIR (micro-gaps <= 5 ms bounded by active signal)
    // -------------------------------------------------------------------------

    fun repairDropoutsWav(
        inputWav: File,
        outputWav: File,
        maxGapMs: Double = 5.0,
        silenceThreshold: Double = 0.002,
        activeNeighborThreshold: Double = 0.04,
        isCancelled: () -> Boolean = { false }
    ): DropoutRepairStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val maxGap = (sr * maxGapMs.coerceIn(0.5, 12.0) / 1000.0).toInt().coerceIn(2, 512)
        val overlap = maxGap + 16
        val core = 4096

        val work = Array(ch) { DoubleArray(core + overlap * 2) }
        val carry = Array(ch) { DoubleArray(overlap) }
        var carryCount = 0
        var dropouts = 0
        var repairedSamples = 0
        var maxGapSeen = 0

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            val outBuf = DoubleArray((core + overlap) * ch)
            WavCodec.streamFrames(inputWav, chunkFrames = core) { _, buf, frames, offset ->
                if (isCancelled()) throw InterruptedException("Dropout repair cancelled")
                val len = carryCount + frames
                for (c in 0 until ch) {
                    for (i in 0 until carryCount) work[c][i] = carry[c][i]
                    for (i in 0 until frames) work[c][carryCount + i] = buf[i * ch + c]
                }

                var i = 4
                val limit = (len - maxGap - 4).coerceAtLeast(4)
                while (i < limit) {
                    var peak = 0.0
                    for (c in 0 until ch) peak = max(peak, abs(work[c][i]))
                    if (peak <= silenceThreshold) {
                        var j = i
                        while (j < len - 3 && (j - i) <= maxGap) {
                            var jp = 0.0
                            for (c in 0 until ch) jp = max(jp, abs(work[c][j]))
                            if (jp > silenceThreshold) break
                            j++
                        }
                        val gapLen = j - i
                        if (gapLen in 2..maxGap && i >= 8 && j + 8 < len) {
                            var leftEnergy = 0.0
                            var rightEnergy = 0.0
                            for (c in 0 until ch) {
                                for (k in (i - 8) until i) leftEnergy = max(leftEnergy, abs(work[c][k]))
                                for (k in j until (j + 8)) rightEnergy = max(rightEnergy, abs(work[c][k]))
                            }
                            if (leftEnergy >= activeNeighborThreshold && rightEnergy >= activeNeighborThreshold) {
                                val leftIdx = i - 1
                                val rightIdx = j
                                val span = (rightIdx - leftIdx).toDouble()
                                for (c in 0 until ch) {
                                    val w = work[c]
                                    val y0 = w[leftIdx]
                                    val y1 = w[rightIdx]
                                    val m0 = (w[leftIdx] - w[leftIdx - 1]).coerceIn(-0.4, 0.4)
                                    val m1 = (w[rightIdx + 1] - w[rightIdx]).coerceIn(-0.4, 0.4)
                                    for (k in i until j) {
                                        val t = (k - leftIdx).toDouble() / span
                                        val t2 = t * t
                                        val t3 = t2 * t
                                        val v = (2.0 * t3 - 3.0 * t2 + 1.0) * y0 +
                                            (t3 - 2.0 * t2 + t) * (m0 * span) +
                                            (-2.0 * t3 + 3.0 * t2) * y1 +
                                            (t3 - t2) * (m1 * span)
                                        w[k] = v.coerceIn(-1.0, 1.0)
                                    }
                                }
                                dropouts++
                                repairedSamples += gapLen
                                if (gapLen > maxGapSeen) maxGapSeen = gapLen
                                i = j + 1
                                continue
                            }
                        }
                        i = j.coerceAtLeast(i + 1)
                    } else {
                        i++
                    }
                }

                val isLast = (offset + frames) >= totalFrames
                val emit = if (isLast) len else (len - overlap).coerceAtLeast(0)
                if (emit > 0) {
                    for (f in 0 until emit) {
                        for (c in 0 until ch) outBuf[f * ch + c] = work[c][f].coerceIn(-1.0, 1.0)
                    }
                    writer.writeInterleaved(outBuf, emit)
                }
                if (!isLast) {
                    val keep = minOf(overlap, len)
                    for (c in 0 until ch) System.arraycopy(work[c], len - keep, carry[c], 0, keep)
                    carryCount = keep
                } else {
                    carryCount = 0
                }
                true
            }
        }
        return DropoutRepairStats(dropouts, repairedSamples, maxGapSeen)
    }

    // -------------------------------------------------------------------------
    // 2. PHASE POLARITY, STEREO CORRELATION, BASS MONO-MAKER & WIDTH
    // -------------------------------------------------------------------------

    fun fixPhaseAndBassMonoWav(
        inputWav: File,
        outputWav: File,
        params: PhaseStereoParams = PhaseStereoParams(),
        isCancelled: () -> Boolean = { false }
    ): PhaseStereoStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        if (ch == 1) {
            WavCodec.copyWavBitPerfect(inputWav, outputWav, isCancelled = isCancelled)
            return PhaseStereoStats(1.0, 1.0, 1.0, 1.0, 0.0, true)
        }

        val cutoff = params.bassMonoCutoffHz.coerceIn(40.0, 260.0)
        val width = params.stereoWidth.coerceIn(0.0, 1.6)
        val invL = if (params.invertLeft) -1.0 else 1.0
        val invR = if (params.invertRight) -1.0 else 1.0

        // Side-channel high-pass (keeps L+R mid 100% linear/untouched while mono-izing sub-bass side!)
        val sideHp1 = BiquadFilter.highPass(sr, cutoff, 0.707)
        val sideHp2 = BiquadFilter.highPass(sr, cutoff, 0.707)
        val probeLowLBefore = BiquadFilter.lowPass(sr, cutoff, 0.707)
        val probeLowRBefore = BiquadFilter.lowPass(sr, cutoff, 0.707)
        val probeLowLAfter = BiquadFilter.lowPass(sr, cutoff, 0.707)
        val probeLowRAfter = BiquadFilter.lowPass(sr, cutoff, 0.707)

        var bLR = 0.0; var bL2 = 0.0; var bR2 = 0.0
        var aLR = 0.0; var aL2 = 0.0; var aR2 = 0.0
        var blLR = 0.0; var blL2 = 0.0; var blR2 = 0.0; var blSide2 = 0.0
        var alLR = 0.0; var alL2 = 0.0; var alR2 = 0.0; var alSide2 = 0.0

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("Phase/Stereo processing cancelled")
                for (f in 0 until frames) {
                    val l0 = buf[f * 2]
                    val r0 = buf[f * 2 + 1]
                    bLR += l0 * r0; bL2 += l0 * l0; bR2 += r0 * r0
                    val blL = probeLowLBefore.process(l0)
                    val blR = probeLowRBefore.process(r0)
                    blLR += blL * blR; blL2 += blL * blL; blR2 += blR * blR
                    val blS = 0.5 * (blL - blR)
                    blSide2 += blS * blS

                    val l = l0 * invL
                    val r = r0 * invR
                    val mid = 0.5 * (l + r)
                    var side = 0.5 * (l - r)
                    if (params.bassMonoEnabled) {
                        side = sideHp2.process(sideHp1.process(side))
                    }
                    side *= width
                    val lOut = (mid + side).coerceIn(-1.0, 1.0)
                    val rOut = (mid - side).coerceIn(-1.0, 1.0)
                    buf[f * 2] = lOut
                    buf[f * 2 + 1] = rOut

                    aLR += lOut * rOut; aL2 += lOut * lOut; aR2 += rOut * rOut
                    val alL = probeLowLAfter.process(lOut)
                    val alR = probeLowRAfter.process(rOut)
                    alLR += alL * alR; alL2 += alL * alL; alR2 += alR * alR
                    val alS = 0.5 * (alL - alR)
                    alSide2 += alS * alS
                }
                writer.writeInterleaved(buf, frames)
                true
            }
        }

        fun corr(lr: Double, l2: Double, r2: Double): Double {
            val den = sqrt(l2 * r2)
            return if (den > 1e-12) (lr / den).coerceIn(-1.0, 1.0) else 1.0
        }
        val cBefore = corr(bLR, bL2, bR2)
        val cAfter = corr(aLR, aL2, aR2)
        val lowBefore = corr(blLR, blL2, blR2)
        val lowAfter = corr(alLR, alL2, alR2)
        val lowSideRedDb = if (blSide2 > 1e-12) 10.0 * log10(max(alSide2, 1e-18) / blSide2) else 0.0
        return PhaseStereoStats(
            correlationBefore = cBefore,
            correlationAfter = cAfter,
            lowBandCorrelationBefore = lowBefore,
            lowBandCorrelationAfter = lowAfter,
            lowBandSideReductionDb = lowSideRedDb,
            monoCompatibilityOk = cAfter >= 0.0 && (!params.bassMonoEnabled || lowAfter >= 0.85)
        )
    }

    // -------------------------------------------------------------------------
    // 3. STEREO-LINKED DUAL-ENVELOPE TRANSIENT SHAPER
    // -------------------------------------------------------------------------

    fun shapeTransientsWav(
        inputWav: File,
        outputWav: File,
        params: TransientShaperParams,
        isCancelled: () -> Boolean = { false }
    ): TransientShaperStats {
        require(inputWav.canonicalPath != outputWav.canonicalPath) { "Refusing in-place overwrite" }
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels.coerceIn(1, 2)
        val atkDb = params.attackDb.coerceIn(-12.0, 12.0)
        val susDb = params.sustainDb.coerceIn(-12.0, 12.0)
        if (abs(atkDb) < 1e-4 && abs(susDb) < 1e-4) {
            WavCodec.copyWavBitPerfect(inputWav, outputWav, isCancelled = isCancelled)
            return TransientShaperStats(header.totalFrames, 0.0, 0.0)
        }

        val fastAtk = exp(-1.0 / (0.0015 * sr))
        val fastRel = exp(-1.0 / (0.015 * sr))
        val slowAtk = exp(-1.0 / (0.025 * sr))
        val slowRel = exp(-1.0 / (0.120 * sr))
        var envFast = 0.0
        var envSlow = 0.0
        var peakAtkDb = 0.0
        var susDbSum = 0.0
        var framesTotal = 0L

        WavCodec.StreamingWavWriter(outputWav, sr, ch, header.bitsPerSample.coerceIn(16, 24)).use { writer ->
            WavCodec.streamFrames(inputWav, chunkFrames = 4096) { _, buf, frames, _ ->
                if (isCancelled()) throw InterruptedException("Transient shaper cancelled")
                for (f in 0 until frames) {
                    var peak = 0.0
                    for (c in 0 until ch) peak = max(peak, abs(buf[f * ch + c]))
                    envFast = if (peak > envFast) fastAtk * envFast + (1.0 - fastAtk) * peak else fastRel * envFast + (1.0 - fastRel) * peak
                    envSlow = if (peak > envSlow) slowAtk * envSlow + (1.0 - slowAtk) * peak else slowRel * envSlow + (1.0 - slowRel) * peak

                    val denom = max(envSlow, 1e-4)
                    val ratio = (envFast - envSlow) / denom
                    val gainDb = if (ratio > 0.0) {
                        val w = ratio.coerceIn(0.0, 1.0)
                        val g = w * atkDb
                        if (abs(g) > abs(peakAtkDb)) peakAtkDb = g
                        g
                    } else {
                        val w = (-ratio * 1.4).coerceIn(0.0, 1.0)
                        val g = w * susDb
                        susDbSum += g
                        g
                    }
                    val gLin = FftProcessor.dbToLinear(gainDb.coerceIn(-14.0, 14.0))
                    for (c in 0 until ch) {
                        val s = buf[f * ch + c] * gLin
                        // Gentle safety soft clamp above 0.985
                        buf[f * ch + c] = if (abs(s) > 0.985) {
                            kotlin.math.sign(s) * (0.985 + 0.014 * kotlin.math.tanh((abs(s) - 0.985) / 0.014))
                        } else s
                    }
                    framesTotal++
                }
                writer.writeInterleaved(buf, frames)
                true
            }
        }
        return TransientShaperStats(
            framesProcessed = framesTotal,
            peakAttackGainDb = peakAtkDb,
            avgSustainGainDb = if (framesTotal > 0L) susDbSum / framesTotal.toDouble() else 0.0
        )
    }

    // -------------------------------------------------------------------------
    // 4. REPAIR PRESETS & "RÉPARER CETTE PISTE" ASSISTANT
    // -------------------------------------------------------------------------

    fun presetConfig(preset: RepairPreset): RepairPresetConfig = when (preset) {
        RepairPreset.VINYL -> RepairPresetConfig(
            preset = preset, deClip = false, deClick = true, clickSensitivity = 0.78f,
            deHum = true, deHumHz = 50, deNoise = true, deNoiseStrength = 0.45f,
            spectralProminence = false, prominenceStrength = 0.3f, bassMonoHz = 140.0
        )
        RepairPreset.CASSETTE -> RepairPresetConfig(
            preset = preset, deClip = false, deClick = false, clickSensitivity = 0.4f,
            deHum = true, deHumHz = 50, deNoise = true, deNoiseStrength = 0.68f,
            spectralProminence = false, prominenceStrength = 0.3f, bassMonoHz = 120.0
        )
        RepairPreset.VOICE -> RepairPresetConfig(
            preset = preset, deClip = true, deClick = true, clickSensitivity = 0.55f,
            deHum = true, deHumHz = 50, deNoise = true, deNoiseStrength = 0.50f,
            spectralProminence = true, prominenceStrength = 0.45f, bassMonoHz = 90.0,
            dePlosive = true, deEss = true
        )
        RepairPreset.LIVE -> RepairPresetConfig(
            preset = preset, deClip = true, deClick = false, clickSensitivity = 0.4f,
            deHum = true, deHumHz = 50, deNoise = true, deNoiseStrength = 0.38f,
            spectralProminence = true, prominenceStrength = 0.60f, bassMonoHz = 100.0
        )
        RepairPreset.DIGITAL_MIX -> RepairPresetConfig(
            preset = preset, deClip = true, deClick = true, clickSensitivity = 0.5f,
            deHum = false, deHumHz = 50, deNoise = false, deNoiseStrength = 0.0f,
            spectralProminence = true, prominenceStrength = 0.40f, bassMonoHz = 100.0
        )
    }

    fun buildRepairPlan(
        findings: List<ArtifactFinding>,
        stereoCorrelation: Double = 1.0
    ): List<RepairPlanStep> {
        val steps = mutableListOf<RepairPlanStep>()
        findings.forEach { f ->
            when (f.type) {
                ArtifactType.DIGITAL_CLIPPING -> steps.add(
                    RepairPlanStep("declip", "True De-Clip", f.proposedAction, f.artisticRiskNote, true)
                )
                ArtifactType.IMPULSE_CLICK -> steps.add(
                    RepairPlanStep("declick", "De-Click (1..8 éch.)", f.proposedAction, f.artisticRiskNote, true)
                )
                ArtifactType.MAINS_HUM -> steps.add(
                    RepairPlanStep("dehum", "De-Hum (×5 harmoniques)", f.proposedAction, f.artisticRiskNote, true)
                )
                ArtifactType.HIGH_FREQ_HISS -> steps.add(
                    RepairPlanStep("denoise", "Spectral De-Noise", f.proposedAction, f.artisticRiskNote, f.confidencePercent >= 75)
                )
                ArtifactType.METALLIC_RINGING -> steps.add(
                    RepairPlanStep("prominence", "Anti-Prominence Spectrale", f.proposedAction, f.artisticRiskNote, f.confidencePercent >= 65)
                )
                ArtifactType.DROPOUT_DISCONTINUITY -> steps.add(
                    RepairPlanStep("dropout", "Réparation micro-coupure", f.proposedAction, f.artisticRiskNote, false)
                )
                ArtifactType.SUB_RUMBLE -> steps.add(
                    RepairPlanStep("hpf", "Filtre passe-haut sub-rumble", f.proposedAction, f.artisticRiskNote, true)
                )
                else -> Unit
            }
        }
        if (stereoCorrelation < 0.25) {
            steps.add(
                RepairPlanStep(
                    id = "phase_mono",
                    title = "Correction phase & bass mono",
                    reason = "Corrélation stéréo basse (${"%.2f".format(stereoCorrelation)})",
                    riskNote = "Vérifier la largeur stéréo en comparaison A/B iso-niveau.",
                    recommended = true
                )
            )
        }
        return steps
    }

    // -------------------------------------------------------------------------
    // 5. DELTA-LISTEN (wet - dry) & EQUAL-LOUDNESS A/B MATCHING
    // -------------------------------------------------------------------------

    fun computeDeltaAndLoudnessMatch(
        dryWav: File,
        wetWav: File,
        deltaOutWav: File,
        isCancelled: () -> Boolean = { false }
    ): LoudnessMatchStats {
        require(deltaOutWav.canonicalPath != dryWav.canonicalPath && deltaOutWav.canonicalPath != wetWav.canonicalPath) {
            "Delta output must not overwrite dry or wet file"
        }
        val hDry = WavCodec.readHeader(dryWav)
        val hWet = WavCodec.readHeader(wetWav)
        require(hDry.sampleRate == hWet.sampleRate && hDry.channels == hWet.channels) {
            "Dry and wet files must share sample rate and channel count"
        }
        val ch = hDry.channels.coerceIn(1, 2)
        val alignedFrames = minOf(hDry.totalFrames, hWet.totalFrames)
        val dryBuf = DoubleArray(4096 * ch)
        val wetBuf = DoubleArray(4096 * ch)
        val deltaBuf = DoubleArray(4096 * ch)

        var drySq = 0.0
        var wetSq = 0.0
        var deltaSq = 0.0
        var totalSamples = 0L

        // Read in lockstep chunks via two Streaming readers? Use readFrames range or stream whole into chunked pairs
        val dryAll = ArrayList<DoubleArray>()
        val wetAll = ArrayList<DoubleArray>()
        WavCodec.streamFrames(dryWav, chunkFrames = 4096) { _, buf, frames, _ ->
            if (isCancelled()) throw InterruptedException("Delta compute cancelled")
            dryAll.add(buf.copyOf(frames * ch))
            true
        }
        WavCodec.streamFrames(wetWav, chunkFrames = 4096) { _, buf, frames, _ ->
            if (isCancelled()) throw InterruptedException("Delta compute cancelled")
            wetAll.add(buf.copyOf(frames * ch))
            true
        }
        val dFlat = DoubleArray((alignedFrames * ch).toInt())
        val wFlat = DoubleArray((alignedFrames * ch).toInt())
        var pos = 0
        for (c in dryAll) {
            val take = minOf(c.size, dFlat.size - pos)
            if (take <= 0) break
            System.arraycopy(c, 0, dFlat, pos, take)
            pos += take
        }
        pos = 0
        for (c in wetAll) {
            val take = minOf(c.size, wFlat.size - pos)
            if (take <= 0) break
            System.arraycopy(c, 0, wFlat, pos, take)
            pos += take
        }

        WavCodec.StreamingWavWriter(deltaOutWav, hDry.sampleRate, ch, hDry.bitsPerSample.coerceIn(16, 24)).use { writer ->
            var fIdx = 0L
            while (fIdx < alignedFrames) {
                val batch = minOf(4096L, alignedFrames - fIdx).toInt()
                val base = (fIdx * ch).toInt()
                for (i in 0 until batch * ch) {
                    val d = dFlat[base + i]
                    val w = wFlat[base + i]
                    val diff = (w - d).coerceIn(-1.0, 1.0)
                    deltaBuf[i] = diff
                    drySq += d * d
                    wetSq += w * w
                    deltaSq += diff * diff
                    totalSamples++
                }
                writer.writeInterleaved(deltaBuf, batch)
                fIdx += batch
            }
        }
        // avoid unused locals
        dryBuf[0] = 0.0; wetBuf[0] = 0.0

        val dryDb = if (totalSamples > 0) 20.0 * log10(max(sqrt(drySq / totalSamples), 1e-12)) else -140.0
        val wetDb = if (totalSamples > 0) 20.0 * log10(max(sqrt(wetSq / totalSamples), 1e-12)) else -140.0
        val deltaDb = if (totalSamples > 0) 20.0 * log10(max(sqrt(deltaSq / totalSamples), 1e-12)) else -140.0
        val matchGain = (dryDb - wetDb).coerceIn(-18.0, 18.0)

        return LoudnessMatchStats(
            dryRmsDbfs = dryDb,
            wetRmsDbfs = wetDb,
            matchGainDbForWet = matchGain,
            deltaRmsDbfs = deltaDb,
            frameCountAligned = alignedFrames
        )
    }
}
