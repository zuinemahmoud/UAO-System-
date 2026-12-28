package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiChatMessage
import com.example.core.ai.AiConversationStore
import com.example.core.ai.ChatIntent
import com.example.core.ai.ScriptValidator
import com.example.core.ai.SecureKeyVault
import com.example.core.models.AudioTrackItem
import com.example.core.runtime.UaoErrorLogStore
import com.example.data.db.OperationReportEntity
import com.example.ui.screens.DashboardMetricsCalculator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSession6ScreensAndDiagnosticsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
        UaoErrorLogStore.clear(context)
        AiConversationStore.clear(context)
    }

    @After
    fun tearDown() {
        AiConversationStore.clear(context)
        UaoErrorLogStore.clear(context)
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun `DashboardMetricsCalculator computes empty and populated workspace totals accurately`() {
        val empty = DashboardMetricsCalculator.compute(
            tracks = emptyList(),
            reports = emptyList(),
            storageUsage = emptyMap(),
            profileCount = 0,
            playlistCount = 0
        )
        assertEquals(0, empty.totalTracks)
        assertEquals(0, empty.processedTracks)
        assertEquals(0L, empty.totalLibraryBytes)
        assertEquals("IDLE", empty.latestStatus)

        val tracks = listOf(
            AudioTrackItem(
                id = 1L, displayName = "A.wav", filePath = "/tmp/a.wav", format = "wav", codec = "pcm",
                sampleRate = 48000, bitDepth = 24, channels = 2, durationMs = 10_000L, sizeBytes = 1_000L,
                sha256 = "h1", isProcessed = false
            ),
            AudioTrackItem(
                id = 2L, displayName = "B.wav", filePath = "/tmp/b.wav", format = "wav", codec = "pcm",
                sampleRate = 48000, bitDepth = 24, channels = 2, durationMs = 10_000L, sizeBytes = 1_000L,
                sha256 = "h2", isProcessed = true
            )
        )
        val reports = listOf(
            OperationReportEntity(
                moduleId = "master",
                moduleTitle = "Master V9",
                inputName = "A.wav",
                inputPath = "/tmp/a.wav",
                outputName = "B.wav",
                outputPath = "/tmp/b.wav",
                status = "SUCCESS",
                summary = "OK",
                parametersJson = "{}",
                metricsBeforeJson = "{}",
                metricsAfterJson = "{}",
                fullReportJson = "{}",
                reportFilePath = "",
                errorMessage = "",
                timestamp = 1_000L
            )
        )
        val populated = DashboardMetricsCalculator.compute(
            tracks = tracks,
            reports = reports,
            storageUsage = mapOf("MUSIC" to 100L, "OUTPUT" to 200L, "REFERENCES" to 50L, "REPORTS" to 25L, "TEMP" to 40L),
            profileCount = 3,
            playlistCount = 2
        )
        assertEquals(2, populated.totalTracks)
        assertEquals(1, populated.processedTracks)
        assertEquals(375L, populated.totalLibraryBytes)
        assertEquals(40L, populated.tempBytes)
        assertEquals(1, populated.reportCount)
        assertEquals("SUCCESS", populated.latestStatus)
        assertEquals(3, populated.profileCount)
        assertEquals(2, populated.playlistCount)
    }

    @Test
    fun `ScriptValidator accepts all templates and rejects malformed or blank scripts`() {
        assertTrue(ScriptValidator.TEMPLATES.isNotEmpty())
        ScriptValidator.TEMPLATES.forEach { (label, json) ->
            val result = ScriptValidator.validate(json)
            assertTrue("Template '$label' should be valid: ${result.errors}", result.valid)
        }
        assertFalse(ScriptValidator.validate("").valid)
        assertFalse(ScriptValidator.validate("{not json").valid)
        assertFalse(ScriptValidator.validate("""{"name":"Bad","steps":[]}""").valid)
    }

    @Test
    fun `AiConversationStore classifies studio intents and tracks confirmation state`() {
        assertEquals(ChatIntent.MASTERING, AiConversationStore.classifyIntent("Plan mastering -14 LUFS"))
        assertEquals(ChatIntent.RESTORATION, AiConversationStore.classifyIntent("Enlever bruit et hum 50Hz"))
        assertEquals(ChatIntent.LYRICS, AiConversationStore.classifyIntent("Écris un refrain de paroles"))
        assertEquals(ChatIntent.MIDI, AiConversationStore.classifyIntent("Convertir en midi piano roll"))
        assertEquals(ChatIntent.DIN_REPORT, AiConversationStore.classifyIntent("Résumé du rapport DIN PDF"))

        val msg = AiChatMessage(
            role = "assistant",
            content = "Proposition de master à -14 LUFS",
            intent = ChatIntent.MASTERING,
            providerId = "local",
            requiresConfirmation = true
        )
        val afterAppend = AiConversationStore.appendMessage(context, msg)
        assertEquals(1, afterAppend.size)
        assertFalse(afterAppend.first().confirmedByUser)

        val afterConfirm = AiConversationStore.markConfirmed(context, msg.id)
        assertTrue(afterConfirm.first().confirmedByUser)
    }

    @Test
    fun `UaoErrorLogStore logs Session 6 screen categories and redacts secrets`() {
        UaoErrorLogStore.log(context, "ANALYZE", "TXT export failed Bearer session_tok_xyz123")
        UaoErrorLogStore.log(context, "CREATIVE_AI", "Lyrics failed sk-live-secret-999999")
        UaoErrorLogStore.log(context, "MODEL_MANAGER", "Inference failed AIzaSyFakeToken7890")

        val entries = UaoErrorLogStore.readEntries(context)
        assertEquals(3, entries.size)
        assertTrue(entries.any { it.category == "ANALYZE" })
        assertTrue(entries.any { it.category == "CREATIVE_AI" })
        assertTrue(entries.any { it.category == "MODEL_MANAGER" })

        val report = UaoErrorLogStore.exportReport(context)
        assertTrue(report.contains("ANALYZE"))
        assertTrue(report.contains("CREATIVE_AI"))
        assertTrue(report.contains("MODEL_MANAGER"))
        assertFalse("Bearer token must be redacted", report.contains("session_tok_xyz123"))
        assertFalse("sk- token must be redacted", report.contains("sk-live-secret-999999"))
        assertFalse("AIza token must be redacted", report.contains("AIzaSyFakeToken7890"))
    }
}
