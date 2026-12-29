package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.core.models.ArtistProfile
import com.example.core.models.CleanParams
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.storage.PortableProfileManager
import com.example.data.db.OperationReportEntity
import com.example.data.db.PresetEntity
import com.example.data.prefs.UaoPreferences
import com.example.ui.screens.ReportFilterCategory
import com.example.ui.screens.buildSessionReportsSummaryText
import com.example.ui.screens.computePresetParamDiffs
import com.example.ui.screens.extractReportMetricsDelta
import com.example.ui.screens.filterOperationReports
import com.example.ui.screens.redactSensitiveTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase5ExportReportsOptionsTest {

    private fun sampleReport(
        id: Long,
        moduleId: String,
        moduleTitle: String,
        status: String = "SUCCESS",
        inputName: String = "demo_song.wav",
        outputName: String = "demo_song_master.wav",
        summary: String = "Completed cleanly",
        beforeJson: String = "",
        afterJson: String = ""
    ) = OperationReportEntity(
        id = id,
        moduleId = moduleId,
        moduleTitle = moduleTitle,
        inputName = inputName,
        inputPath = "/tmp/$inputName",
        outputName = outputName,
        outputPath = if (outputName.isNotBlank()) "/tmp/$outputName" else "",
        status = status,
        summary = summary,
        parametersJson = "{}",
        metricsBeforeJson = beforeJson,
        metricsAfterJson = afterJson,
        fullReportJson = """{"status":"$status"}""",
        reportFilePath = "",
        errorMessage = if (status == "ERROR") "Encoder failed" else "",
        timestamp = 1_750_000_000_000L + id
    )

    @Test
    fun `computePresetParamDiffs handles master cleaning export and malformed json safely`() {
        val masterPreset = PresetEntity(
            id = 1L,
            name = "Club Loud",
            moduleId = ModuleType.MASTER.id,
            description = "Loud club target",
            parametersJson = """{"targetLufs": -9.5, "ceilingDbtp": -0.8, "monoMakerHz": 130.0}""",
            isBuiltIn = false,
            updatedAt = 1L
        )
        val diffs = computePresetParamDiffs(
            preset = masterPreset,
            currentMaster = MasterParams(targetLufs = -14.0f, ceilingDbtp = -1.0f, monoMakerHz = 110.0f)
        )
        assertTrue(diffs.any { it.label == "Cible LUFS" && it.changed })
        assertTrue(diffs.any { it.label == "Plafond TP" && it.changed })
        assertTrue(diffs.any { it.label == "Mono Bass" && it.changed })

        val cleanPreset = PresetEntity(
            id = 2L,
            name = "De-Hum 60",
            moduleId = ModuleType.CLEANING.id,
            description = "60 Hz cleanup",
            parametersJson = """{"deHumEnabled": true, "deHumHz": 60}""",
            isBuiltIn = true,
            updatedAt = 1L
        )
        val cleanDiffs = computePresetParamDiffs(cleanPreset, currentClean = CleanParams(deHumEnabled = false))
        assertTrue(cleanDiffs.any { it.label == "De-Hum" && it.changed && it.presetValue == "60 Hz" })

        val exportPreset = PresetEntity(
            id = 3L,
            name = "Archive FLAC",
            moduleId = ModuleType.EXPORT.id,
            description = "FLAC 48k",
            parametersJson = """{"format":"FLAC","sampleRate":48000,"channels":2}""",
            isBuiltIn = false,
            updatedAt = 1L
        )
        val expDiffs = computePresetParamDiffs(
            exportPreset,
            currentExport = ExportParams(format = ExportFormat.WAV_16, sampleRate = 44100, channels = 1)
        )
        assertEquals(3, expDiffs.size)
        assertTrue(expDiffs.all { it.changed })

        val broken = PresetEntity(4L, "Broken", ModuleType.MASTER.id, "", "{bad-json", false, 1L)
        assertTrue(computePresetParamDiffs(broken).isEmpty())
    }

    @Test
    fun `filterOperationReports filters by category and search query`() {
        val reports = listOf(
            sampleReport(1L, ModuleType.MASTER.id, "03 · Master V9", "SUCCESS", "beat.wav", "beat_m.wav", "Normalized -14 LUFS"),
            sampleReport(2L, ModuleType.EXPORT.id, "09 · Export", "ERROR", "vocals.wav", "", "Output write failed"),
            sampleReport(3L, ModuleType.ANALYZE.id, "01 · Analyze", "SUCCESS", "mix.flac", "", "Measured -16 LUFS")
        )

        assertEquals(3, filterOperationReports(reports, "", ReportFilterCategory.ALL).size)
        assertEquals(2, filterOperationReports(reports, "", ReportFilterCategory.SUCCESS).size)
        assertEquals(listOf(2L), filterOperationReports(reports, "", ReportFilterCategory.ERROR).map { it.id })
        assertEquals(listOf(1L, 3L), filterOperationReports(reports, "", ReportFilterCategory.DSP).map { it.id })
        assertEquals(listOf(2L), filterOperationReports(reports, "", ReportFilterCategory.DELIVERY).map { it.id })
        assertEquals(listOf(1L), filterOperationReports(reports, "beat", ReportFilterCategory.ALL).map { it.id })
        assertEquals(listOf(3L), filterOperationReports(reports, "mix.flac", ReportFilterCategory.DSP).map { it.id })
    }

    @Test
    fun `extractReportMetricsDelta parses before and after audio telemetry safely`() {
        val withDelta = sampleReport(
            id = 10L,
            moduleId = ModuleType.MASTER.id,
            moduleTitle = "03 · Master",
            beforeJson = """{"lufs_integrated": -21.4, "true_peak_dbtp": 0.4, "clipping_samples": 18}""",
            afterJson = """{"lufs_integrated": -14.0, "true_peak_dbtp": -1.1, "clipping_samples": 0}"""
        )
        val delta = extractReportMetricsDelta(withDelta)
        assertNotNull(delta)
        assertEquals(-21.4, delta!!.lufsBefore!!, 0.01)
        assertEquals(-14.0, delta.lufsAfter!!, 0.01)
        assertEquals(0.4, delta.peakBefore!!, 0.01)
        assertEquals(-1.1, delta.peakAfter!!, 0.01)
        assertEquals(18L, delta.clipBefore)
        assertEquals(0L, delta.clipAfter)

        val emptyReport = sampleReport(11L, ModuleType.EXPORT.id, "09 · Export")
        assertNull(extractReportMetricsDelta(emptyReport))
    }

    @Test
    fun `redactSensitiveTokens and session report export never leak secrets`() {
        val raw = "Authorization: Bearer super_secret_token_987654 | key=sk-liveSecretKey1234567890 | google=AIzaSyExampleKey1234567890 | api_key=my_hidden_key_999"
        val redacted = redactSensitiveTokens(raw)
        assertFalse(redacted.contains("super_secret_token_987654"))
        assertFalse(redacted.contains("sk-liveSecretKey1234567890"))
        assertFalse(redacted.contains("AIzaSyExampleKey1234567890"))
        assertFalse(redacted.contains("my_hidden_key_999"))
        assertTrue(redacted.contains("[REDACTED"))

        val rawJson = """{"api_key": "super_json_secret_999", "token":"tok_abc123456789", "ok": true}"""
        val redactedJson = redactSensitiveTokens(rawJson)
        assertFalse(redactedJson.contains("super_json_secret_999"))
        assertFalse(redactedJson.contains("tok_abc123456789"))
        assertTrue(redactedJson.contains(""""api_key": "[REDACTED]""""))
        assertTrue(redactedJson.contains(""""token":"[REDACTED]""""))
        assertTrue(redactedJson.contains(""""ok": true"""))

        val summary = buildSessionReportsSummaryText(
            listOf(
                sampleReport(
                    id = 20L,
                    moduleId = ModuleType.MASTER.id,
                    moduleTitle = "03 · Master",
                    summary = "Token Bearer abcdefgh12345678 rejected",
                    beforeJson = """{"lufs_integrated": -19.2, "true_peak_dbtp": -0.5}""",
                    afterJson = """{"lufs_integrated": -13.8, "true_peak_dbtp": -1.1}"""
                )
            )
        )
        assertFalse(summary.contains("abcdefgh12345678"))
        assertTrue(summary.contains("LUFS -19.2 -> -13.8"))
        assertTrue(summary.contains("zéro clé API incluse"))
    }

    @Test
    fun `portable profile exports without secrets and validates schema safely`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val customPreset = PresetEntity(
            id = 5L,
            name = "Warm Moroccan Acoustic",
            moduleId = ModuleType.MASTER.id,
            description = "Acoustic master",
            parametersJson = """{"targetLufs": -14.5}""",
            isBuiltIn = false,
            updatedAt = 100L
        )
        val profile = ArtistProfile(
            id = 2L,
            profileName = "MFTH",
            artistName = "Mahmoud Zuine",
            studio = "MFTH Studio",
            country = "Morocco",
            isDefault = true
        )
        val exported = PortableProfileManager.exportJson(
            context = context,
            prefs = UaoPreferences(),
            artistProfiles = listOf(profile),
            allPresets = listOf(customPreset)
        )
        assertTrue(exported.contains("\"secretsIncluded\": false"))
        assertTrue(exported.contains("Warm Moroccan Acoustic"))
        assertTrue(exported.contains("MFTH Studio"))

        val parsed = PortableProfileManager.validateAndParse(exported)
        assertTrue(parsed.isSuccess)
        val bundle = parsed.getOrThrow()
        assertEquals(1, bundle.artistProfiles.size)
        assertEquals(1, bundle.customPresets.size)
        assertFalse(PortableProfileManager.validateAndParse("").isSuccess)
        assertFalse(PortableProfileManager.validateAndParse("""{"schemaVersion":0}""").isSuccess)
    }

    @Test
    fun `fileprovider share intents resolve cleanly for reports temp and projects dirs`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = com.example.core.storage.UaoStorageManager(context)
        val reportFile = storage.writeTextReportFile("test_rep", "ok")
        val tempFile = storage.createTempFile("test_safe", "json").apply { writeText("""{"ok":true}""") }
        val projectFile = com.example.core.security.PathSecurity.uniqueNonOverwritingFile(storage.projectsDir, "proj_test.json")
            .apply { writeText("{}") }

        listOf(
            reportFile to "text/plain",
            tempFile to "application/json",
            projectFile to "application/json"
        ).forEach { (file, mime) ->
            val intent = storage.buildShareIntent(file, mime)
            assertEquals(android.content.Intent.ACTION_SEND, intent.action)
            assertEquals(mime, intent.type)
            assertNotNull(intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
        }
    }
}
