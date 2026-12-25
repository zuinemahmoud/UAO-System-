package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.*
import com.example.core.audio.WavCodec
import com.example.core.autopilot.*
import com.example.core.dsp.AudioAnalyzer
import com.example.core.library.TrackEditBadge
import com.example.core.library.TrackEditionInspector
import com.example.core.models.*
import com.example.data.db.OperationReportEntity
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoV14SimpleModeLibraryAiTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "v14_test_${System.currentTimeMillis()}").apply { mkdirs() }
        context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_cloud_consent", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_meta", Context.MODE_PRIVATE).edit().clear().commit()
        AIFallbackManager.resetCircuitBreaker(null)
        AIFallbackManager.clearIdempotencyCache()

        val testAesKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testAesKey
        })
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        server.shutdown()
        tempDir.deleteRecursively()
        LocalLlmRuntimeEngine.unloadModel()
    }

    @Test
    fun freeQuotaSitesDirectoryContainsExtensiveGeminiFreeEntries() {
        val entries = FreeQuotaAiCatalog.entries
        assertTrue("Expected >= 14 free-quota / local presets", entries.size >= 14)
        assertTrue(entries.any { it.category == FreeQuotaCategory.FREE_CLOUD })
        assertTrue(entries.any { it.category == FreeQuotaCategory.LOCAL_UNLIMITED })

        val forbidden = listOf("gemini", "firebase", "generativelanguage", "aistudio", "ai.google")
        entries.forEach { preset ->
            val combined = "${preset.id} ${preset.name} ${preset.endpointUrl} ${preset.suggestedModel} ${preset.quotaSummary} ${preset.signupHint}".lowercase()
            forbidden.forEach { term ->
                assertFalse("Forbidden token '$term' found in preset ${preset.id}", term in combined)
            }
            assertTrue(
                "Preset URL must be HTTP/HTTPS: ${preset.endpointUrl}",
                preset.endpointUrl.startsWith("https://") || preset.endpointUrl.startsWith("http://127.0.0.1")
            )
        }
    }

    @Test
    fun unlimitedCustomProvidersAndDeepFallbackChainBeyondFiveProviders() = runBlocking {
        // Turn off strict offline & enable AI metrics
        AIProviderManager.setGlobalConfig(context, AiGlobalConfig(strictOfflineMode = false, useLoadedLocalGgufFirst = false))
        AIProviderManager.setConsentState(context, CloudConsentState(allowExternalAiTextMetrics = true))
        AIProviderManager.setRoutingChain(context, AiRoutingChainConfig(primaryId = "p0", allowPaidFallback = true))

        // Register 7 unlimited custom providers with distinct priorities & linked fallback chain
        val profiles = (0 until 7).map { idx ->
            AIProviderManager.saveProvider(
                context,
                AiProviderProfile(
                    id = "p$idx",
                    displayName = "Custom Free API #$idx",
                    type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
                    endpointUrl = server.url("/v1/chat/completions").toString(),
                    modelName = "llama-free-$idx",
                    enabled = true,
                    isDefault = (idx == 0),
                    isCustom = true,
                    requiresApiKey = false,
                    priority = idx + 1,
                    fallbackProviderId = if (idx < 6) "p${idx + 1}" else null,
                    hostLocation = ProviderHostLocation.LOCAL_DEVICE
                )
            )
        }
        assertEquals(7, profiles.size)

        val chain = AIRouter.buildCandidateChain(
            context = context,
            providers = AIProviderManager.listProviders(context),
            capability = AiCapability.DIAGNOSIS
        )
        assertTrue("Candidate chain must exceed old 5-provider cap (actual=${chain.size})", chain.size >= 7)

        // First 6 providers fail (HTTP 503), 7th succeeds
        val tinyServer = MockWebServer()
        tinyServer.start()
        try {
            (0 until 7).forEach { idx ->
                val p = AIProviderManager.getProvider(context, "p$idx")!!
                AIProviderManager.saveProvider(
                    context,
                    p.copy(endpointUrl = tinyServer.url("/v1/chat/completions").toString())
                )
            }
            repeat(6) {
                tinyServer.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":"quota exhausted"}"""))
            }
            tinyServer.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"model":"llama-free-6","choices":[{"message":{"content":"Réponse IA OK depuis p6"}}]}"""
                )
            )

            val res = AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "simple_mode_test",
                capability = AiCapability.DIAGNOSIS,
                systemPrompt = "UAO Test",
                userPrompt = "Test deep fallback",
                maxTransientRetries = 0
            )
            assertTrue("Expected fallback chain across 7 custom APIs to succeed: ${res.fallbackSummary}", res.succeeded)
            assertEquals("p6", res.response?.providerId)
            assertEquals("Réponse IA OK depuis p6", res.response?.text)
            assertEquals(7, res.attempts.size)
        } finally {
            tinyServer.shutdown()
        }
    }

    @Test
    fun trackEditionInspectorDerivesOriginalOutputBadgesInheritedTagsAndEditSummary() {
        val original = AudioTrackItem(
            id = 10L,
            displayName = "sunset_beat.wav",
            filePath = "/tmp/MUSIC/sunset_beat.wav",
            format = "wav",
            codec = "pcm_s24le",
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            durationMs = 120_000L,
            sizeBytes = 20_000_000L,
            sha256 = "abcdef0123456789",
            folderCategory = "MUSIC",
            isProcessed = false,
            artist = "MFTH",
            album = "Sessions 2026",
            genre = "Electro"
        )
        val output = AudioTrackItem(
            id = 11L,
            displayName = "sunset_beat_master_mfth.flac",
            filePath = "/tmp/OUTPUT/sunset_beat_master_mfth.flac",
            format = "flac",
            codec = "flac",
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            durationMs = 120_000L,
            sizeBytes = 12_000_000L,
            sha256 = "9988776655443322",
            folderCategory = "OUTPUT",
            isProcessed = true,
            parentTrackId = 10L,
            lastLufs = -13.9,
            lastTruePeakDb = -1.0,
            lastClippingCount = 0L,
            artist = "",
            album = "",
            genre = ""
        )
        val report = OperationReportEntity(
            moduleId = ModuleType.MASTER.id,
            moduleTitle = "03 · Master V9",
            inputName = original.displayName,
            inputPath = original.filePath,
            outputName = output.displayName,
            outputPath = output.filePath,
            status = "SUCCESS",
            summary = "Master V9 MFTH -13.9 LUFS / -1.0 dBTP (Clean + Enhance + Export)",
            parametersJson = """{"mfthProtectedChain":true}""",
            metricsBeforeJson = "{}",
            metricsAfterJson = "{}",
            fullReportJson = "{}",
            reportFilePath = "",
            errorMessage = "",
            timestamp = 1_700_000_000_000L
        )
        val wmReport = report.copy(
            moduleId = ModuleType.WATERMARK.id,
            moduleTitle = "08 · Watermark",
            summary = "Watermark MFTH appliqué",
            timestamp = 1_700_000_001_000L
        )

        val inspected = TrackEditionInspector.inspectAll(listOf(original, output), listOf(report, wmReport))
        val origInfo = inspected[10L]!!
        val outInfo = inspected[11L]!!

        assertTrue(origInfo.isOriginal)
        assertFalse(origInfo.isOutput)

        assertTrue(outInfo.isOutput)
        assertFalse(outInfo.isOriginal)
        assertEquals(original.displayName, outInfo.parentTrackName)
        assertTrue(outInfo.inheritedTagsFromParent)
        assertEquals("MFTH", outInfo.effectiveArtist)
        assertEquals("Sessions 2026", outInfo.effectiveAlbum)
        assertEquals("Electro", outInfo.effectiveGenre)
        assertEquals("Watermark MFTH appliqué", outInfo.lastEditSummary)

        assertTrue(TrackEditBadge.MASTERED in outInfo.badges)
        assertTrue(TrackEditBadge.MFTH in outInfo.badges)
        assertTrue(TrackEditBadge.EXPORTED in outInfo.badges)
        assertTrue(TrackEditBadge.WATERMARKED in outInfo.badges)
    }

    @Test
    fun simpleModeEngineFeedsMeasuredMetricsToAiAndBuildsExecutionPlan() = runBlocking {
        val wavFile = File(tempDir, "simple_test_clipped.wav")
        WavCodec.generateSyntheticWav(
            targetFile = wavFile,
            signalType = SyntheticSignalType.CLIPPED_MASTER,
            sampleRate = 44100,
            durationSeconds = 2.0
        )
        val analysis = AudioAnalyzer.analyzeWav(wavFile)
        val track = AudioTrackItem(
            id = 1L,
            displayName = wavFile.name,
            filePath = wavFile.absolutePath,
            format = "wav",
            codec = "pcm_s16le",
            sampleRate = 44100,
            bitDepth = 16,
            channels = 2,
            durationMs = 2000L,
            sizeBytes = wavFile.length(),
            sha256 = analysis.sha256,
            folderCategory = "MUSIC"
        )

        AIProviderManager.setGlobalConfig(context, AiGlobalConfig(strictOfflineMode = false, useLoadedLocalGgufFirst = false))
        AIProviderManager.setConsentState(context, CloudConsentState(allowExternalAiTextMetrics = true))
        val p = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "simple_mock_ai",
                displayName = "Simple Mode Mock IA",
                type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
                endpointUrl = server.url("/v1/chat/completions").toString(),
                modelName = "simple-test-llm",
                enabled = true,
                isDefault = true,
                isCustom = true,
                requiresApiKey = false,
                priority = 1,
                hostLocation = ProviderHostLocation.LOCAL_DEVICE
            )
        )
        AIProviderManager.setRoutingChain(context, AiRoutingChainConfig(primaryId = p.id))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"model":"simple-test-llm","choices":[{"message":{"content":"Diagnostic IA : True Peak trop chaud, appliquer De-Clip puis Master -10.5 LUFS."}}]}"""
            )
        )

        val selections = SimpleModeSelections(
            goalTarget = SimpleGoalTarget.CLUB_URBAN,
            stylePreset = SimpleStylePreset.URBAN_PUNCH,
            wantCleanRescue = true,
            wantDeHum = false,
            wantEnhance = true,
            wantMaster = true,
            wantWatermark = true,
            wantExport = true,
            exportFormat = ExportFormat.FLAC,
            customWish = "Garder l'impact sub et supprimer 50Hz hum"
        )

        val proposal = SimpleModeEngine.buildProposal(context, track, analysis, selections)

        val sentRequest = server.takeRequest()
        val sentBody = sentRequest.body.readUtf8()
        assertTrue("AI prompt must contain measured LUFS metric", "LUFS" in sentBody)
        assertTrue("AI prompt must contain measured True Peak dBTP", "dBTP" in sentBody)

        assertTrue(proposal.pipelineConfig.enableCleaning)
        assertTrue(proposal.pipelineConfig.enableEnhance)
        assertTrue(proposal.pipelineConfig.enableMaster)
        assertTrue(proposal.pipelineConfig.enableWatermark)
        assertTrue(proposal.pipelineConfig.enableExport)
        assertTrue("Custom wish mention of 50Hz hum should trigger deHum", proposal.cleanParams.deHumEnabled)
        assertEquals(SimpleGoalTarget.CLUB_URBAN.targetLufs, proposal.masterParams.targetLufs, 0.01f)
        assertEquals(ExportFormat.FLAC, proposal.exportParams.format)
        assertTrue("Diagnostic IA" in proposal.aiDiagnosticNote)
    }

    @Test
    fun settingsStorePersistsAppExperienceTierSimpleAndExpert() = runBlocking {
        val store = SettingsStore(context)
        val initial = store.preferencesFlow.first()
        assertEquals(AppExperienceTier.SIMPLE, AppExperienceTier.fromId(initial.appExperienceTier))

        store.setAppExperienceTier(AppExperienceTier.EXPERT)
        val afterExpert = store.preferencesFlow.first()
        assertEquals(AppExperienceTier.EXPERT, AppExperienceTier.fromId(afterExpert.appExperienceTier))

        store.setAppExperienceTier(AppExperienceTier.SIMPLE)
        val afterSimple = store.preferencesFlow.first()
        assertEquals(AppExperienceTier.SIMPLE, AppExperienceTier.fromId(afterSimple.appExperienceTier))
    }
}
