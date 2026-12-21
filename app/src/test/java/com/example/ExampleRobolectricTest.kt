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

    @Test
    fun `reports directory and json report enforce owner-only permissions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = UaoStorageManager(context)
        val reportFile = storage.writeJsonReportFile("privacy_check", "{\"ok\":true}")
        try {
            com.example.core.security.PathSecurity.requireInsideRoot(storage.reportsDir, reportFile)
            val dirPerms = java.nio.file.Files.getPosixFilePermissions(storage.reportsDir.toPath())
            val filePerms = java.nio.file.Files.getPosixFilePermissions(reportFile.toPath())

            val forbidden = setOf(
                java.nio.file.attribute.PosixFilePermission.GROUP_READ,
                java.nio.file.attribute.PosixFilePermission.GROUP_WRITE,
                java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_READ,
                java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE
            )
            assertTrue("Reports dir must be owner-readable/writable/executable",
                dirPerms.containsAll(
                    setOf(
                        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE
                    )
                )
            )
            assertTrue("Reports dir must not grant group/other permissions: $dirPerms",
                dirPerms.none { it in forbidden })
            assertTrue("Report file must be owner-readable/writable",
                filePerms.containsAll(
                    setOf(
                        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE
                    )
                )
            )
            assertTrue("Report file must not grant group/other/execute permissions: $filePerms",
                filePerms.none { it in forbidden || it == java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE })
        } finally {
            reportFile.delete()
        }
    }
}
