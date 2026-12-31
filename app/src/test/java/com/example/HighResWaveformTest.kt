package com.example

import com.example.core.audio.HighResWaveformData
import com.example.core.audio.HighResWaveformExtractor
import com.example.core.audio.WaveformRegion
import com.example.core.audio.WaveformViewport
import com.example.core.audio.computeRulerTickFractions
import com.example.core.audio.formatWaveformTimestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class HighResWaveformTest {

    @Test
    fun viewportZoomAroundAnchorAndPanStayBounded() {
        val full = WaveformViewport.FULL
        val zoomed = full.zoomAround(anchorFrac = 0.25f, factor = 4f)
        assertEquals(0.25f, zoomed.span, 0.001f)
        assertEquals(4f, zoomed.zoomFactor, 0.01f)
        assertTrue(zoomed.startFrac in 0f..0.75f)
        assertTrue(zoomed.endFrac in 0.25f..1f)

        val clampedMax = zoomed.zoomAround(0.5f, 100f)
        assertEquals(WaveformViewport.MIN_SPAN, clampedMax.span, 0.0005f)
        assertEquals(WaveformViewport.MAX_ZOOM, clampedMax.zoomFactor, 0.05f)

        val pannedLeft = zoomed.panByFraction(-10f)
        assertEquals(0f, pannedLeft.startFrac, 0.0001f)
        assertEquals(zoomed.span, pannedLeft.endFrac, 0.0001f)

        val pannedRight = zoomed.panByFraction(10f)
        assertEquals(1f, pannedRight.endFrac, 0.0001f)
        assertEquals(1f - zoomed.span, pannedRight.startFrac, 0.0001f)
    }

    @Test
    fun viewportFitToRangeAndScreenMappingRoundTrip() {
        val vp = WaveformViewport.FULL.fitToRange(0.4f, 0.6f, paddingFraction = 0.1f)
        assertTrue(vp.startFrac < 0.4f)
        assertTrue(vp.endFrac > 0.6f)

        val frac = 0.52f
        val x = vp.toScreenX(frac, widthPx = 1000f)
        val roundTrip = vp.fromScreenX(x, widthPx = 1000f)
        assertEquals(frac, roundTrip, 0.001f)
    }

    @Test
    fun regionClampingHandlesInvertedAndTinySelections() {
        val inverted = WaveformRegion(0.8f, 0.2f).clamped()
        assertEquals(0.2f, inverted.startFrac, 0.0001f)
        assertEquals(0.8f, inverted.endFrac, 0.0001f)
        assertEquals(60_000L, inverted.durationMs(100_000L))

        val tiny = WaveformRegion(0.5f, 0.5f).clamped(minSpan = 0.02f)
        assertEquals(0.02f, tiny.span, 0.001f)
    }

    @Test
    fun rulerTicksAndTimestampFormattingAreConsistent() {
        assertEquals("0:00.0", formatWaveformTimestamp(-100L))
        assertEquals("1:23.4", formatWaveformTimestamp(83_450L, showTenths = true))
        assertEquals("1:23", formatWaveformTimestamp(83_450L, showTenths = false))
        assertEquals("1:02:03.5", formatWaveformTimestamp(3_723_500L, showTenths = true))

        val ticks1x = computeRulerTickFractions(WaveformViewport.FULL, totalDurationMs = 120_000L)
        val ticks16x = computeRulerTickFractions(WaveformViewport(0.25f, 0.3125f), totalDurationMs = 120_000L)
        assertTrue(ticks1x.isNotEmpty())
        assertTrue(ticks16x.isNotEmpty())
        assertTrue(ticks16x.all { it in 0.25f..0.3125f })
        assertEquals(ticks1x.sorted(), ticks1x)

        val noDuration = computeRulerTickFractions(WaveformViewport.FULL, totalDurationMs = 0L, targetTicks = 5)
        assertEquals(5, noDuration.size)
        assertEquals(0f, noDuration.first(), 0.0001f)
        assertEquals(1f, noDuration.last(), 0.0001f)
    }

    @Test
    fun fromPeaksOnlyNeverFabricatesRmsAndComputesClipCount() {
        val data = HighResWaveformData.fromPeaksOnly(listOf(0.2f, 0.5f, 0.99f, 0.3f), durationMs = 4_000L)
        assertNull(data.rms)
        assertNull(data.rmsDbInRange(0f, 1f))
        assertEquals(1, data.clipBinCountInRange(0f, 1f))
        val peakDb = data.peakDbInRange(0f, 1f)
        assertNotNull(peakDb)
        assertTrue(peakDb!! > -0.2 && peakDb <= 0.0)
    }

    @Test
    fun extractorReadsRealPcmWavPeakAndRmsAccurately() {
        val tmp = File.createTempFile("hr_wave_test", ".wav")
        try {
            val sampleRate = 8_000
            val frames = 8_000 // 1 second
            writeStereoPcm16Wav(tmp, sampleRate, frames) { i ->
                // First half: ~0.5 sine; second half: louder sine hitting near full scale
                val amp = if (i < frames / 2) 0.5 else 0.995
                amp * sin(2.0 * PI * 440.0 * i / sampleRate)
            }

            HighResWaveformExtractor.clearCache()
            val wf = HighResWaveformExtractor.extractFromWav(tmp, bins = 128)
            assertEquals(128, wf.binCount)
            assertEquals(sampleRate, wf.sampleRate)
            assertEquals(2, wf.channels)
            assertEquals(1000L, wf.durationMs)
            assertNotNull(wf.rms)

            val firstHalfPeak = wf.peakInRange(0.05f, 0.45f)
            val secondHalfPeak = wf.peakInRange(0.55f, 0.95f)
            assertTrue("Expected first half peak ~0.5, got $firstHalfPeak", firstHalfPeak in 0.42f..0.58f)
            assertTrue("Expected second half peak ~0.995, got $secondHalfPeak", secondHalfPeak > 0.96f)
            assertTrue(wf.clipBinCountInRange(0.55f, 0.95f) > 0)

            val firstHalfRmsDb = wf.rmsDbInRange(0.05f, 0.45f)!!
            val secondHalfRmsDb = wf.rmsDbInRange(0.55f, 0.95f)!!
            assertTrue("Second half RMS should be louder than first half", secondHalfRmsDb > firstHalfRmsDb + 4.0)
        } finally {
            tmp.delete()
            HighResWaveformExtractor.clearCache()
        }
    }

    private fun writeStereoPcm16Wav(
        file: File,
        sampleRate: Int,
        frames: Int,
        generator: (Int) -> Double
    ) {
        val channels = 2
        val dataSize = frames * channels * 2
        val bb = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1) // PCM
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * channels * 2)
        bb.putShort((channels * 2).toShort())
        bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSize)
        for (i in 0 until frames) {
            val s = (generator(i).coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
            bb.putShort(s)
            bb.putShort(s)
        }
        file.writeBytes(bb.array())
    }
}
