package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.SpectralRepairAction
import com.example.core.dsp.SpectralRepairRegion
import com.example.core.dsp.VocalRestoreParams
import com.example.core.models.CleanParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * MISSION 3 — LOT 3 Verification Suite:
 * Numerically verifies every cleaning fix in AudioCleaner and AudioRestorationEngine:
 * 1. AudioCleaner reference chain order (Pre-DC before De-Clip, robust RMS edge trim, 5-harmonic De-Hum, in-place guard)
 * 2. trueDeClipWav adaptive headroom (mild clip = 1.0x; heavy clip < 0.99; zero fake sine dome; centered THD window)
 * 3. deClickAndDeCrackleWav multi-sample clicks (width 1..8) + stereo-linked transient protection
 * 4. deHumAndDeHissWav zero stereo HF crosstalk
 * 5. vocalRestoreWav hysteresis event counting (1 burst == 1 plosive, not frame spam) + stereo balance
 * 6. applySpectralRepairRegions exact frame count + aligned attenuation window
 */
class UaoMission3Lot3CleaningFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writeStereoWav(
        file: File,
        sampleRate: Int,
        frames: Int,
        bitsPerSample: Int = 24,
        generator: (Int) -> Pair<Double, Double>
    ) {
        WavCodec.StreamingWavWriter(file, sampleRate, 2, bitsPerSample).use { writer ->
            val buf = DoubleArray(frames * 2)
            for (f in 0 until frames) {
                val (l, r) = generator(f)
                buf[f * 2] = l.coerceIn(-1.0, 1.0)
                buf[f * 2 + 1] = r.coerceIn(-1.0, 1.0)
            }
            writer.writeInterleaved(buf, frames)
        }
    }

    private fun readChannel(file: File, chIndex: Int): DoubleArray {
        val h = WavCodec.readHeader(file)
        val out = DoubleArray(h.totalFrames.toInt())
        var idx = 0
        val channels = h.channels
        WavCodec.streamFrames(file, chunkFrames = 4096) { _, buf, frames, _ ->
            val c = chIndex.coerceIn(0, channels - 1)
            for (f in 0 until frames) {
                if (idx < out.size) out[idx++] = buf[f * channels + c]
            }
            true
        }
        return out
    }

    private fun goertzelDb(samples: DoubleArray, start: Int, end: Int, targetHz: Double, sr: Int): Double {
        val s = start.coerceIn(0, samples.size)
        val e = end.coerceIn(s + 1, samples.size)
        val n = e - s
        val k = (0.5 + n * targetHz / sr).toInt()
        val omega = 2.0 * PI * k / n
        val coeff = 2.0 * cos(omega)
        var q1 = 0.0
        var q2 = 0.0
        for (i in s until e) {
            val q0 = coeff * q1 - q2 + samples[i]
            q2 = q1
            q1 = q0
        }
        val mag = sqrt(max(0.0, q1 * q1 + q2 * q2 - q1 * q2 * coeff)) * 2.0 / n
        return 20.0 * log10(max(mag, 1e-12))
    }

    private fun rmsDb(samples: DoubleArray, start: Int, end: Int): Double {
        val s = start.coerceIn(0, samples.size)
        val e = end.coerceIn(s + 1, samples.size)
        var sumSq = 0.0
        for (i in s until e) sumSq += samples[i] * samples[i]
        return 20.0 * log10(max(sqrt(sumSq / (e - s)), 1e-12))
    }

    @Test
    fun `cleaner removes DC before De-Clip, trims past stray click, notches 5 hum harmonics, and refuses in-place`() {
        val sr = 48000
        val src = File(tempFolder.root, "chain_src.wav")
        val dst = File(tempFolder.root, "chain_dst.wav")

        // 1) In-place guard
        var threwInPlace = false
        try {
            AudioCleaner.cleanWav(src, src, CleanParams(removeDcOffset = true))
        } catch (_: IllegalArgumentException) {
            threwInPlace = true
        }
        assertTrue("cleanWav must refuse in-place overwrite", threwInPlace)

        // 2) Signal: 0.5 s leading silence with 1-sample click at frame 5000, then 1.0 s 440 Hz + 50/150/250 Hz hum + 0.15 DC offset
        val leadSilence = sr / 2 // 24000 frames
        val totalFrames = leadSilence + sr
        writeStereoWav(src, sr, totalFrames) { f ->
            val v = when {
                f == 5000 -> 0.85 // stray 1-sample click inside leading silence
                f < leadSilence -> 0.0
                else -> {
                    val t = (f - leadSilence).toDouble() / sr
                    0.15 +
                        0.30 * sin(2.0 * PI * 440.0 * t) +
                        0.12 * sin(2.0 * PI * 50.0 * t) +
                        0.10 * sin(2.0 * PI * 150.0 * t) +
                        0.08 * sin(2.0 * PI * 250.0 * t)
                }
            }
            v to v
        }

        val params = CleanParams(
            removeDcOffset = true,
            highPassEnabled = false,
            deHumEnabled = true,
            deHumHz = 50,
            deClipEnabled = true,
            clickRepairEnabled = true,
            noiseGateEnabled = false,
            trimEdges = true,
            spectralProminenceEnabled = false
        )
        val stats = AudioCleaner.cleanWav(src, dst, params)
        val outL = readChannel(dst, 0)
        val trimmedOffset = (leadSilence - stats.framesTrimmedStart).toInt().coerceAtLeast(0)
        val bodyStart = trimmedOffset + sr / 4
        val bodyEnd = (outL.size - sr / 8).coerceAtLeast(bodyStart + 4096)

        val inSrcL = readChannel(src, 0)
        val srcBodyStart = leadSilence + sr / 4
        val srcBodyEnd = leadSilence + sr - sr / 8
        val meanOut = outL.sliceArray(bodyStart until bodyEnd).average()
        val d50 = goertzelDb(outL, bodyStart, bodyEnd, 50.0, sr) - goertzelDb(inSrcL, srcBodyStart, srcBodyEnd, 50.0, sr)
        val d150 = goertzelDb(outL, bodyStart, bodyEnd, 150.0, sr) - goertzelDb(inSrcL, srcBodyStart, srcBodyEnd, 150.0, sr)
        val d250 = goertzelDb(outL, bodyStart, bodyEnd, 250.0, sr) - goertzelDb(inSrcL, srcBodyStart, srcBodyEnd, 250.0, sr)
        val d440 = goertzelDb(outL, bodyStart, bodyEnd, 440.0, sr) - goertzelDb(inSrcL, srcBodyStart, srcBodyEnd, 440.0, sr)

        println(
            "LOT3_T1 chain: dcRemoved=${"%.4f".format(stats.dcRemovedLinear)} meanOut=${"%.5f".format(meanOut)} " +
                "trimmedStart=${stats.framesTrimmedStart} clicks=${stats.clicksRepaired} " +
                "d50=${"%.2f".format(d50)}dB d150=${"%.2f".format(d150)}dB d250=${"%.2f".format(d250)}dB d440=${"%.2f".format(d440)}dB"
        )

        assertTrue("DC removed should approximate 0.15 (was ${stats.dcRemovedLinear})", stats.dcRemovedLinear > 0.08)
        assertTrue("Residual DC mean should be tiny (was $meanOut)", abs(meanOut) < 0.01)
        assertTrue("Single stray click in leading silence must NOT block trimEdges (trimmed=${stats.framesTrimmedStart})", stats.framesTrimmedStart > 18000L)
        assertTrue("50 Hz fundamental must drop > 12 dB (was $d50)", d50 < -12.0)
        assertTrue("150 Hz 3rd harmonic must drop > 12 dB (was $d150)", d150 < -12.0)
        assertTrue("250 Hz 5th harmonic must drop > 12 dB (was $d250)", d250 < -12.0)
        assertTrue("440 Hz music tone must stay intact (was $d440)", abs(d440) < 1.5)
    }

    @Test
    fun `trueDeClip uses adaptive headroom, removes fake dome on long runs, and centers THD window on first clip`() {
        val sr = 48000

        // (a) Single mild clipped sample at frame 10000 inside -6 dBFS sine -> headroomScale == 1.0 (0.0 dB clean delta!)
        val mildIn = File(tempFolder.root, "mild_clip_in.wav")
        val mildOut = File(tempFolder.root, "mild_clip_out.wav")
        writeStereoWav(mildIn, sr, sr) { f ->
            val v = if (f == 10000) 0.995 else 0.5 * sin(2.0 * PI * 440.0 * f / sr)
            v to v
        }
        val mildStats = AudioRestorationEngine.trueDeClipWav(mildIn, mildOut, clipThreshold = 0.985, strength = 0.85)
        val cleanBefore = rmsDb(readChannel(mildIn, 0), 20000, 40000)
        val cleanAfter = rmsDb(readChannel(mildOut, 0), 20000, 40000)
        val cleanDelta = cleanAfter - cleanBefore

        // (b) Heavy sustained clip at frame 10000..38000 -> headroomScale < 0.99 AND thdBefore reflects clip at frame 10000
        val heavyIn = File(tempFolder.root, "heavy_clip_in.wav")
        val heavyOut = File(tempFolder.root, "heavy_clip_out.wav")
        writeStereoWav(heavyIn, sr, sr) { f ->
            val v = if (f in 10000 until 38000) {
                (1.6 * sin(2.0 * PI * 220.0 * f / sr)).coerceIn(-1.0, 1.0)
            } else {
                0.35 * sin(2.0 * PI * 220.0 * f / sr)
            }
            v to v
        }
        val heavyStats = AudioRestorationEngine.trueDeClipWav(heavyIn, heavyOut, clipThreshold = 0.985, strength = 0.95)

        // (c) Long plateau (120 samples >= 0.99) -> NO synthetic sin dome!
        val longIn = File(tempFolder.root, "long_clip_in.wav")
        val longOut = File(tempFolder.root, "long_clip_out.wav")
        writeStereoWav(longIn, sr, 4096) { f ->
            val v = if (f in 1000..1119) 0.995 else 0.0
            v to v
        }
        AudioRestorationEngine.trueDeClipWav(longIn, longOut, clipThreshold = 0.985, strength = 1.0)
        val longL = readChannel(longOut, 0)
        val domeDiff = abs(longL[1060] - longL[1005])

        println(
            "LOT3_T2 deClip: mildScale=${"%.4f".format(mildStats.headroomScaleApplied)} cleanDelta=${"%.4f".format(cleanDelta)}dB " +
                "heavyScale=${"%.4f".format(heavyStats.headroomScaleApplied)} heavyThd=${"%.2f".format(heavyStats.thdBeforePercent)}%->${"%.2f".format(heavyStats.thdAfterPercent)}% " +
                "longDomeDiff=${"%.5f".format(domeDiff)}"
        )

        assertEquals("Mild single clip must NOT apply global attenuation", 1.0, mildStats.headroomScaleApplied, 1e-6)
        assertTrue("Clean region delta on mild clip must be 0.00 dB (was $cleanDelta)", abs(cleanDelta) < 0.05)
        assertTrue("Heavy clipping must apply adaptive headroom < 0.99 (was ${heavyStats.headroomScaleApplied})", heavyStats.headroomScaleApplied < 0.99)
        assertTrue("Centered THD window must see clip distortion at frame 10000 (was ${heavyStats.thdBeforePercent}%)", heavyStats.thdBeforePercent > 5.0)
        assertTrue("Heavy clipping THD must decrease (${heavyStats.thdBeforePercent}% -> ${heavyStats.thdAfterPercent}%)", heavyStats.thdAfterPercent < heavyStats.thdBeforePercent)
        assertTrue("Long plateau must NOT have synthetic sine dome (mid-edge diff=$domeDiff)", domeDiff < 0.01)
    }

    @Test
    fun `deClick repairs 3-sample click smoothly and protects sustained percussive transient`() {
        val sr = 48000
        val src = File(tempFolder.root, "click3_in.wav")
        val dst = File(tempFolder.root, "click3_out.wav")
        val clean = DoubleArray(sr) { f -> 0.15 * sin(2.0 * PI * 330.0 * f / sr) }
        val burstStart = 30000
        val burstEnd = 30600

        writeStereoWav(src, sr, sr) { f ->
            val v = when {
                f in 12000..12002 -> 0.95 // 3-sample positive click
                f in 20000..20005 -> -0.92 // 6-sample negative click
                f in burstStart until burstEnd -> 0.60 * sin(2.0 * PI * 180.0 * (f - burstStart) / sr)
                else -> clean[f]
            }
            v to v
        }

        val stats = AudioRestorationEngine.deClickAndDeCrackleWav(
            src, dst, clickSensitivity = 0.80, crackleSensitivity = 0.0, protectTransients = true
        )
        val outL = readChannel(dst, 0)
        val err3 = (12000..12002).maxOf { abs(outL[it] - clean[it]) }
        val err6 = (20000..20005).maxOf { abs(outL[it] - clean[it]) }
        val burstBefore = rmsDb(readChannel(src, 0), burstStart, burstEnd)
        val burstAfter = rmsDb(outL, burstStart, burstEnd)
        val burstDelta = burstAfter - burstBefore

        println(
            "LOT3_T3 deClick: clicksRepaired=${stats.clicksRepaired} err3=${"%.4f".format(err3)} " +
                "err6=${"%.4f".format(err6)} burstDelta=${"%.2f".format(burstDelta)}dB"
        )

        assertTrue("3-sample click must be repaired accurately (max err=$err3)", err3 < 0.25)
        assertTrue("6-sample click must be repaired accurately (max err=$err6)", err6 < 0.25)
        assertTrue("Percussive transient burst must be preserved (delta=$burstDelta dB)", burstDelta > -1.0)
    }

    @Test
    fun `deHiss uses stereo-linked envelope with symmetric L-R gain and cuts quiet hiss`() {
        val sr = 48000
        val rng = Random(77L)
        val hissL = DoubleArray(sr) { (rng.nextDouble() * 2.0 - 1.0) * 0.015 }
        val hissR = DoubleArray(sr) { (rng.nextDouble() * 2.0 - 1.0) * 0.015 }
        val stereoIn = File(tempFolder.root, "dehiss_stereo_in.wav")
        val stereoOut = File(tempFolder.root, "dehiss_stereo_out.wav")
        val asymIn = File(tempFolder.root, "dehiss_asym_in.wav")
        val asymOut = File(tempFolder.root, "dehiss_asym_out.wav")

        // Equal-energy stereo hiss -> both channels must get matching attenuation
        writeStereoWav(stereoIn, sr, sr) { f -> hissL[f] to hissR[f] }
        // Quiet hiss L + loud 9 kHz burst R -> stereo-linked detector must attenuate L identically to R (no phantom drift)
        writeStereoWav(asymIn, sr, sr) { f ->
            val r = if (f in 12000 until 36000) 0.55 * sin(2.0 * PI * 9000.0 * f / sr) else hissR[f]
            hissL[f] to r
        }

        AudioRestorationEngine.deHumAndDeHissWav(
            stereoIn, stereoOut, deHumEnabled = false, deHissEnabled = true, hissCutDb = 6.0
        )
        AudioRestorationEngine.deHumAndDeHissWav(
            asymIn, asymOut, deHumEnabled = false, deHissEnabled = true, hissCutDb = 6.0
        )

        val lCut = rmsDb(readChannel(stereoOut, 0), 16000, 32000) - rmsDb(readChannel(stereoIn, 0), 16000, 32000)
        val rCut = rmsDb(readChannel(stereoOut, 1), 16000, 32000) - rmsDb(readChannel(stereoIn, 1), 16000, 32000)
        val asymLCut = rmsDb(readChannel(asymOut, 0), 16000, 32000) - rmsDb(readChannel(asymIn, 0), 16000, 32000)
        val asymRCut = rmsDb(readChannel(asymOut, 1), 16000, 32000) - rmsDb(readChannel(asymIn, 1), 16000, 32000)

        println(
            "LOT3_T4 deHiss: eqCut=(${"%.2f".format(lCut)}, ${"%.2f".format(rCut)})dB " +
                "asymCut=(${"%.2f".format(asymLCut)}, ${"%.2f".format(asymRCut)})dB"
        )

        assertTrue("Quiet broadband hiss must be attenuated (L=$lCut dB, R=$rCut dB)", lCut < -2.0 && rCut < -2.0)
        assertTrue("Symmetric stereo hiss must receive matching L/R attenuation (diff=${abs(lCut - rCut)} dB)", abs(lCut - rCut) < 0.35)
        assertTrue("Loud 9 kHz burst on R must release stereo-linked de-hiss cleanly (asymRCut=$asymRCut dB)", asymRCut > -1.0)
        assertTrue("Stereo-linked L channel stays protected during loud R burst (asymLCut=$asymLCut dB)", asymLCut > lCut + 1.0)
    }

    @Test
    fun `vocalRestore counts single plosive burst once with hysteresis and preserves stereo balance`() {
        val sr = 48000
        val src = File(tempFolder.root, "vocal_plosive_in.wav")
        val dst = File(tempFolder.root, "vocal_plosive_out.wav")
        val burstStart = 12000
        val burstEnd = burstStart + (sr * 0.04).toInt() // 40 ms 80 Hz plosive burst

        writeStereoWav(src, sr, sr) { f ->
            val vocal = 0.12 * sin(2.0 * PI * 300.0 * f / sr)
            val plosive = if (f in burstStart until burstEnd) 0.72 * sin(2.0 * PI * 80.0 * f / sr) else 0.0
            (vocal + plosive) to (vocal + plosive)
        }

        val stats = AudioRestorationEngine.vocalRestoreWav(
            src, dst,
            VocalRestoreParams(
                vocalDeNoiseEnabled = false,
                dePlosiveEnabled = true,
                dePlosiveHz = 95.0,
                deEssEnabled = false,
                deBreathEnabled = false,
                clarityLiftDb = 0.0,
                warmthBodyDb = 0.0
            ),
            tempFolder.root
        )
        val outL = readChannel(dst, 0)
        val outR = readChannel(dst, 1)
        var maxLRDiff = 0.0
        for (i in outL.indices) {
            val d = abs(outL[i] - outR[i])
            if (d > maxLRDiff) maxLRDiff = d
        }

        println("LOT3_T5 vocalRestore: plosivesTamed=${stats.plosivesTamed} maxLRDiff=${"%.6f".format(maxLRDiff)}")

        assertEquals("A single 40 ms plosive burst must count as 1 event (not frame spam)", 1, stats.plosivesTamed)
        assertTrue("Stereo balance on identical L/R input must remain exact (maxDiff=$maxLRDiff)", maxLRDiff < 1e-5)
    }

    @Test
    fun `applySpectralRepairRegions preserves exact frame count and attenuates aligned target region`() {
        val sr = 48000
        for (len in listOf(8192, 48000)) {
            val src = File(tempFolder.root, "spec_rep_in_$len.wav")
            val dst = File(tempFolder.root, "spec_rep_out_$len.wav")
            writeStereoWav(src, sr, len) { f ->
                val v = 0.35 * sin(2.0 * PI * 2000.0 * f / sr) + 0.25 * sin(2.0 * PI * 440.0 * f / sr)
                v to v
            }
            val startMs = if (len == 8192) 40L else 250L
            val endMs = if (len == 8192) 130L else 750L
            val binsMod = AudioRestorationEngine.applySpectralRepairRegions(
                src, dst,
                listOf(
                    SpectralRepairRegion(
                        startMs = startMs,
                        endMs = endMs,
                        freqLowHz = 1800.0,
                        freqHighHz = 2200.0,
                        action = SpectralRepairAction.ATTENUATE,
                        attenuationDb = 24.0
                    )
                )
            )
            val hOut = WavCodec.readHeader(dst)
            val midStart = ((startMs + endMs) / 2 - 20).coerceAtLeast(0) * sr / 1000
            val midEnd = (midStart + sr / 20).coerceAtMost(len.toLong())
            val d2k = goertzelDb(readChannel(dst, 0), midStart.toInt(), midEnd.toInt(), 2000.0, sr) -
                goertzelDb(readChannel(src, 0), midStart.toInt(), midEnd.toInt(), 2000.0, sr)
            val d440 = goertzelDb(readChannel(dst, 0), midStart.toInt(), midEnd.toInt(), 440.0, sr) -
                goertzelDb(readChannel(src, 0), midStart.toInt(), midEnd.toInt(), 440.0, sr)

            println("LOT3_T6 specRepair(len=$len): outFrames=${hOut.totalFrames} binsMod=$binsMod d2k=${"%.2f".format(d2k)}dB d440=${"%.2f".format(d440)}dB")

            assertEquals("Exact frame count must be preserved for len=$len", len.toLong(), hOut.totalFrames)
            assertTrue("Target bins must be modified", binsMod > 0)
            assertTrue("2 kHz in repaired box must drop > 12 dB (was $d2k)", d2k < -12.0)
            assertTrue("440 Hz outside repaired box must stay transparent (was $d440)", abs(d440) < 0.5)
        }
    }
}
