package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.models.SyntheticSignalType
import com.example.core.storage.UaoStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches UAO System`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("UAO System", context.getString(R.string.app_name))
    }

    @Test
    fun `storage manager initializes UAO-DATA directory structure`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = UaoStorageManager(context)
        assertTrue(storage.musicDir.exists())
        assertTrue(storage.outputDir.exists())
        assertTrue(storage.referencesDir.exists())
        assertTrue(storage.reportsDir.exists())
        assertTrue(storage.tempDir.exists())

        val sample = storage.createUniqueMusicFile("robo_test.wav")
        WavCodec.generateSyntheticWav(sample, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 0.5)
        assertTrue(sample.exists() && sample.length() > 44L)
        assertTrue(storage.storageUsageBytes()["MUSIC"] ?: 0L > 44L)
        sample.delete()
    }

    @Test
    fun `json report builder produces valid structured output`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = UaoStorageManager(context)
        val sample = storage.createUniqueMusicFile("report_test.wav")
        WavCodec.generateSyntheticWav(sample, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 0.8)
        val analysis = com.example.core.dsp.AudioAnalyzer.analyzeWav(sample)
        val json = com.example.core.reports.UaoJsonReportBuilder.buildOperationReportJson(
            com.example.core.models.ModuleType.ANALYZE,
            sample.name,
            "",
            "SUCCESS",
            "Verified",
            before = analysis
        )
        assertTrue(json.contains("\"module_id\": \"analyze\""))
        assertTrue(json.contains("\"original_preserved\": true"))
        assertTrue(json.contains("\"lufs_integrated\""))
        sample.delete()
    }
}
