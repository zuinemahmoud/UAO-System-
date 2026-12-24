package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.*
import com.example.core.autopilot.HybridAudioAiWorkflowEngine
import com.example.core.autopilot.HybridDspPlan
import com.example.core.playback.RepeatMode
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.core.runtime.ComponentStatus
import com.example.core.runtime.EmbeddedComponentRegistry
import com.example.core.ai.*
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
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoV12AiCenterAndLlmTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "v12_test_${System.currentTimeMillis()}").apply { mkdirs() }
        server = MockWebServer()
        server.start()
        val key: javax.crypto.SecretKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): javax.crypto.SecretKey = key
        })
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        server.shutdown()
        tempDir.deleteRecursively()
        LocalLlmRuntimeEngine.unloadModel()
    }

    // -------------------------------------------------------------------------
    // 1. AI Center, LAN Server Config & Connection Testing
    // -------------------------------------------------------------------------

    @Test
    fun testLanEndpointBuilderAndPresets() {
        val endpoint = LanServerPreset.buildEndpoint("192.168.1.150", 11434, "/v1/chat/completions")
        assertEquals("http://192.168.1.150:11434/v1/chat/completions", endpoint)

        val endpointLmStudio = LanServerPreset.buildEndpoint("http://localhost/", 1234, "v1/chat/completions")
        assertEquals("http://localhost:1234/v1/chat/completions", endpointLmStudio)

        assertEquals(11434, LanServerPreset.OLLAMA.defaultPort)
        assertEquals(1234, LanServerPreset.LM_STUDIO.defaultPort)
        assertEquals(8080, LanServerPreset.LOCAL_AI.defaultPort)
    }

    @Test
    fun testSaveAndRetrieveLanServerProvider() {
        val lanProfile = AiProviderProfile(
            id = "test_ollama_lan",
            displayName = "Ollama Local LAN",
            type = AiProviderType.LOCAL_SERVER,
            endpointUrl = "http://192.168.1.100:11434/v1/chat/completions",
            modelName = "llama3.2:1b",
            hostLocation = ProviderHostLocation.LAN_SERVER,
            enabled = true,
            isCustom = true,
            requiresApiKey = false
        )

        AIProviderManager.saveProvider(context, lanProfile)
        val fetched = AIProviderManager.getProvider(context, "test_ollama_lan")
        assertNotNull(fetched)
        assertEquals("Ollama Local LAN", fetched!!.displayName)
        assertEquals(ProviderHostLocation.LAN_SERVER, fetched.hostLocation)
        assertEquals("http://192.168.1.100:11434/v1/chat/completions", fetched.endpointUrl)

        AIProviderManager.deleteCustomProvider(context, "test_ollama_lan")
        assertNull(AIProviderManager.getProvider(context, "test_ollama_lan"))
    }

    @Test
    fun testRealConnectionTestSuccessWithMockServer() = runBlocking {
        val mockUrl = server.url("/v1/chat/completions").toString()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""
                    {
                        "model": "qwen2.5:0.5b",
                        "choices": [
                            {"message": {"content": "OK from UAO local server"}}
                        ]
                    }
                """.trimIndent())
        )

        val profile = AiProviderProfile(
            id = "test_mock_lan",
            displayName = "Mock LAN Server",
            type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = mockUrl,
            modelName = "qwen2.5:0.5b",
            hostLocation = ProviderHostLocation.LAN_SERVER,
            enabled = true,
            requiresApiKey = false
        )
        AIProviderManager.saveProvider(context, profile)

        val testRes = MultiAiHttpClient.testConnection(context, profile)
        assertTrue("Test connection must succeed on HTTP 200 with non-empty text", testRes.ok)
        assertEquals(200, testRes.statusCode)
        assertTrue("Latency must be positive", testRes.latencyMs >= 0)
        assertEquals("qwen2.5:0.5b", testRes.modelReported)

        val updated = AIProviderManager.getProvider(context, "test_mock_lan")!!
        assertTrue("Provider must be marked verifiedConnected after successful test", updated.verifiedConnected)
        assertNotNull(updated.lastVerifiedTimestamp)
    }

    @Test
    fun testConnectionTestFailureCategorization() = runBlocking {
        val mockUrl = server.url("/v1/chat/completions").toString()
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error": {"message": "Invalid API key"}}""")
        )

        val profile = AiProviderProfile(
            id = "test_auth_fail",
            displayName = "Failing Auth Provider",
            type = AiProviderType.OPENAI,
            endpointUrl = mockUrl,
            modelName = "gpt-4o-mini",
            hostLocation = ProviderHostLocation.CLOUD_API,
            enabled = true,
            requiresApiKey = true
        )
        AIProviderManager.saveProvider(context, profile, newApiKey = "bad_key")

        val testRes = MultiAiHttpClient.testConnection(context, profile)
        assertFalse("Test connection must fail on 401", testRes.ok)
        assertEquals(401, testRes.statusCode)
        assertEquals(AiFailureKind.AUTH_FAILED, testRes.failureKind)

        val updated = AIProviderManager.getProvider(context, "test_auth_fail")!!
        assertFalse("Provider must NOT be marked verifiedConnected on failure", updated.verifiedConnected)
    }

    @Test
    fun testFallbackRoutingChainConfiguration() {
        val chain = AiRoutingChainConfig(
            primaryId = "local_server",
            backup1Id = "openai",
            backup2Id = "deepseek",
            allowPaidFallback = true
        )
        AIProviderManager.setRoutingChain(context, chain)

        val readChain = AIProviderManager.getRoutingChain(context)
        assertEquals("local_server", readChain.primaryId)
        assertEquals("openai", readChain.backup1Id)
        assertEquals("deepseek", readChain.backup2Id)
        assertTrue(readChain.allowPaidFallback)
    }

    // -------------------------------------------------------------------------
    // 2. Compact Model Catalog & Galaxy A05s Hardware Safety
    // -------------------------------------------------------------------------

    @Test
    fun testV12CatalogCompleteness() {
        val catalog = ModelCatalog.v12Catalog
        assertTrue("Catalog must contain at least 12 models across RAM tiers", catalog.size >= 12)

        val modelIds = catalog.map { it.id }
        assertTrue("Must contain SmolLM2 135M", modelIds.contains("smollm2_135m_q4"))
        assertTrue("Must contain SmolLM2 360M", modelIds.contains("smollm2_360m_q4"))
        assertTrue("Must contain Qwen 2.5 0.5B", modelIds.contains("qwen25_05b_q4"))
        assertTrue("Must contain MobileLLM 125M", modelIds.contains("mobilellm_125m_q4"))
        assertTrue("Must contain OpenELM 270M", modelIds.contains("openelm_270m_q4"))
        assertTrue("Must contain Llama 3.2 1B", modelIds.contains("llama32_1b_instruct_q4"))
        assertTrue("Must contain TinyLlama 1.1B", modelIds.contains("tinyllama_11b_q4"))
        assertTrue("Must contain Granite 1B", modelIds.contains("granite_1b_q4"))
        assertTrue("Must contain Qwen 2.5 3B for high-RAM devices", modelIds.contains("qwen25_3b_q4"))
        assertTrue(
            "GGUF LLM entries must be selectable for adaptive hardware checks",
            catalog.filter { it.category == ModelCategory.LLM }.all {
                it.selectable && ModelCatalog.isSpecSelectable(it)
            }
        )
    }

    @Test
    fun testGalaxyA05sHardwareSafetyAssessment() {
        val profile4Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(4096L, 1900L)
        val profile8Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(8192L, 5200L)

        val smol = ModelCatalog.findV12ModelById("smollm2_135m_q4")!!
        val smolVerdict = ModelCatalog.assessHardwareSafety(smol, profile4Gb)
        assertEquals(RamCompatibility.RECOMMENDED, smolVerdict.status)
        assertTrue(ModelCatalog.isSpecSelectable(smol))

        val gemma = ModelCatalog.findV12ModelById("gemma2_2b_q4")!!
        val gemma4Gb = ModelCatalog.assessHardwareSafety(gemma, profile4Gb)
        val gemma8Gb = ModelCatalog.assessHardwareSafety(gemma, profile8Gb)
        assertEquals(RamCompatibility.DEFERRED, gemma4Gb.status)
        assertEquals(RamCompatibility.RECOMMENDED, gemma8Gb.status)
    }

    @Test
    fun testAdaptiveRamTiersFrom2GbTo32Gb() {
        val smol = ModelCatalog.findV12ModelById("smollm2_135m_q4")!!
        val gemma = ModelCatalog.findV12ModelById("gemma2_2b_q4")!!
        val qwen3b = ModelCatalog.findV12ModelById("qwen25_3b_q4")!!

        // (totalMb, availMb) spanning 2, 3, 4, 6, 8, 12, 16, 24, 32 GB
        val tiers = listOf(
            2048L to 900L,
            3072L to 1400L,
            4096L to 1900L,
            6144L to 3800L,
            8192L to 5200L,
            12288L to 8000L,
            16384L to 11000L,
            24576L to 18000L,
            32768L to 24000L
        )
        tiers.forEach { (totalMb, availMb) ->
            val p = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(totalMb, availMb)
            val smolA = com.example.core.runtime.HardwareAdaptationEngine.assessModel(smol, p, ModelCatalog.v12Catalog)
            assertTrue("SmolLM2 135M must be runnable on ${totalMb}MB/${availMb}MB", smolA.canLoadSafely)
            assertTrue("SmolLM2 135M must be recommended on ${totalMb}MB/${availMb}MB", smolA.isRecommended)

            val qwenA = com.example.core.runtime.HardwareAdaptationEngine.assessModel(qwen3b, p, ModelCatalog.v12Catalog)
            assertTrue("Download must remain allowed on ${totalMb}MB for future use", qwenA.canDownload)
            assertTrue("ABI/runtime compatible on ${totalMb}MB", qwenA.isCompatible)
        }

        // 4 GB / 1900 MB free: Gemma 2 2B (2900 MB peak) is downloadable, NOT runnable now
        val p4 = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(4096L, 1900L)
        val g4 = com.example.core.runtime.HardwareAdaptationEngine.assessModel(gemma, p4, ModelCatalog.v12Catalog)
        assertTrue(g4.canDownload)
        assertTrue(g4.canInstall)
        assertTrue(g4.isCompatible)
        assertFalse(g4.canLoadSafely)
        assertTrue(g4.isTemporarilyDiscouraged)
        assertNotNull(g4.lighterAlternativeId)

        // 6 GB / 3800 MB free: Gemma 2 2B fits with reserve -> TIGHT_WARNING (CAUTION)
        val p6 = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(6144L, 3800L)
        val g6 = com.example.core.runtime.HardwareAdaptationEngine.assessModel(gemma, p6, ModelCatalog.v12Catalog)
        assertEquals(RamCompatibility.CAUTION, g6.legacyCompatibility)
        assertTrue(g6.canLoadSafely)
        assertTrue(g6.isTemporarilyDiscouraged)

        // 32 GB / 24000 MB free: Qwen 2.5 3B is RECOMMENDED
        val p32 = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(32768L, 24000L)
        val q32 = com.example.core.runtime.HardwareAdaptationEngine.assessModel(qwen3b, p32, ModelCatalog.v12Catalog)
        assertEquals(RamCompatibility.RECOMMENDED, q32.legacyCompatibility)
        assertTrue(q32.isRecommended)
        assertFalse(q32.isTemporarilyDiscouraged)
    }

    // -------------------------------------------------------------------------
    // 3. GGUF Parser & Local LLM Runtime Engine Lifecycle
    // -------------------------------------------------------------------------

    @Test
    fun testGgufBinaryParserValidHeader() {
        val ggufFile = File(tempDir, "test_model.gguf")
        RandomAccessFile(ggufFile, "rw").use { raf ->
            val bb = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0x46554747) // "GGUF" magic
            bb.putInt(3)          // version 3
            bb.putLong(128L)      // tensor count
            bb.putLong(2L)        // kv count
            raf.write(bb.array(), 0, 24)

            // Write 1 key: "general.architecture"
            val keyBytes = "general.architecture".toByteArray(Charsets.UTF_8)
            val valBytes = "llama".toByteArray(Charsets.UTF_8)
            val kvBuf = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
            kvBuf.putLong(keyBytes.size.toLong())
            kvBuf.put(keyBytes)
            kvBuf.putInt(8) // GGUF_TYPE_STRING
            kvBuf.putLong(valBytes.size.toLong())
            kvBuf.put(valBytes)
            raf.write(kvBuf.array(), 0, kvBuf.position())
        }

        val meta = LocalLlmRuntimeEngine.parseGgufHeader(ggufFile)
        assertTrue("Must be identified as valid GGUF", meta.isValidGguf)
        assertEquals(3, meta.version)
        assertEquals(128L, meta.tensorCount)
        assertEquals(2L, meta.kvCount)
        assertEquals("llama", meta.architecture)
    }

    @Test
    fun testGgufParserRejectsCorruptFile() {
        val nonGguf = File(tempDir, "invalid.txt").apply { writeText("Hello not a GGUF file") }
        val meta = LocalLlmRuntimeEngine.parseGgufHeader(nonGguf)
        assertFalse(meta.isValidGguf)
        assertNotNull(meta.error)
    }

    @Test
    fun testSingleModelLockInRamAndUnload() = runBlocking {
        val gguf1 = File(tempDir, "model1.gguf").apply { writeDummyGguf(this) }
        val gguf2 = File(tempDir, "model2.gguf").apply { writeDummyGguf(this) }

        val spec1 = LocalModelSpec(
            id = "m1",
            name = "Model 1",
            developer = "Dev",
            family = "F",
            category = ModelCategory.LLM,
            sizeMb = 50,
            ramLoadEstimateMb = 100,
            ramInferenceEstimateMb = 200,
            tempStorageMb = 50,
            quantization = "Q4",
            license = "MIT",
            sourceUrl = "",
            fileName = "model1.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Test",
            runtimeStatus = "Installed"
        )
        val spec2 = spec1.copy(id = "m2", name = "Model 2", fileName = "model2.gguf")

        // GGUF parsing is not inference; never claim an absent runtime loaded the model.
        val res1 = LocalLlmRuntimeEngine.loadModel(context, spec1, gguf1)
        assertTrue(res1.isFailure)
        assertNull(LocalLlmRuntimeEngine.getLoadedModelId())

        val res2 = LocalLlmRuntimeEngine.loadModel(context, spec2, gguf2)
        assertTrue(res2.isFailure)
        assertNull(LocalLlmRuntimeEngine.getLoadedModelId())

        LocalLlmRuntimeEngine.unloadModel()
        assertFalse(LocalLlmRuntimeEngine.isModelLoaded())
    }

    @Test
    fun testLocalModelSelfTestReportsModelLoadFailureSafely() = runBlocking {
        val gguf = File(tempDir, "self_test_model.gguf").apply { writeDummyGguf(this) }
        val spec = LocalModelSpec(
            id = "test_self",
            name = "Test Self Model",
            developer = "UAO",
            family = "SmolLM2",
            category = ModelCategory.LLM,
            sizeMb = 50,
            ramLoadEstimateMb = 120,
            ramInferenceEstimateMb = 220,
            tempStorageMb = 50,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "",
            fileName = "self_test_model.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Testing",
            runtimeStatus = "Installed"
        )

        val selfTestRes = LocalLlmRuntimeEngine.runSelfTest(context, spec, gguf)
        assertFalse("Self-test must fail without a real runtime", selfTestRes.ok)
        assertEquals(0, selfTestRes.tokensGenerated)
        assertEquals(0f, selfTestRes.tokensPerSec, 0f)
        assertTrue("Self-test latency must be at least 1 ms", selfTestRes.latencyMs >= 1L)
        assertTrue(selfTestRes.responseText.isEmpty())
        assertTrue("Self-test must expose a failure reason", !selfTestRes.error.isNullOrBlank())
        assertFalse("Model must be cleanly unloaded after self-test", LocalLlmRuntimeEngine.isModelLoaded())

        val generation = runCatching { LocalLlmRuntimeEngine.generateText("Test prompt") }
        assertTrue(generation.isFailure)
        assertTrue("Generation must be rejected when no model is loaded", generation.exceptionOrNull()?.message.orEmpty().contains("No local llama.cpp model loaded"))
    }

    @Test
    fun testSafModelImportNonDestructive() = runBlocking {
        val dummyData = ByteArray(128).apply {
            val bb = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0x46554747) // GGUF magic
            bb.putInt(2)
        }
        val stream = ByteArrayInputStream(dummyData)
        val targetDir = File(tempDir, "models_imported")

        val res = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = stream,
            originalFileName = "my_custom_qwen.gguf",
            targetDir = targetDir
        )

        assertTrue("Import must succeed", res.isSuccess)
        val spec = res.getOrThrow()
        assertEquals("my_custom_qwen.gguf", spec.fileName)
        assertTrue(spec.isCustom)
        val importedFile = File(targetDir, spec.fileName)
        assertTrue("Imported file must exist in target dir", importedFile.exists())
        assertEquals(dummyData.size.toLong(), importedFile.length())
    }

    @Test
    fun testSafModelImportRejectsNonGgufFile() = runBlocking {
        val targetDir = File(tempDir, "invalid_model_import")
        val result = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream("not a model".toByteArray()),
            originalFileName = "invalid.gguf",
            targetDir = targetDir
        )

        assertTrue(result.isFailure)
        assertTrue(targetDir.listFiles().orEmpty().isEmpty())
    }

    // -------------------------------------------------------------------------
    // 4. Extension Center & Diagnostics Probe
    // -------------------------------------------------------------------------

    @Test
    fun testExtensionCenterProbesDoNotCrash() {
        val diagDir = File(tempDir, "ext_diag")
        val reports = EmbeddedComponentRegistry.runDiagnostics(context, diagDir)
        assertTrue("Must report at least 15 components", reports.size >= 15)

        val wavReport = reports.firstOrNull { it.id == "wav_codec" }
        assertNotNull(wavReport)
        assertEquals(ComponentStatus.TESTED, wavReport!!.status)
        assertTrue(wavReport.bundledInApk)

        val ffmpegReport = reports.firstOrNull { it.id == "native_ffmpeg" }
        assertNotNull(ffmpegReport)
        assertFalse("Native external FFmpeg must not be falsely claimed bundled", ffmpegReport!!.bundledInApk)
    }

    // -------------------------------------------------------------------------
    // 5. VLC-Style Player Queue State & Controls
    // -------------------------------------------------------------------------

    @Test
    fun testSmartPlaybackQueueControls() {
        val ids = listOf(1L, 2L, 3L)
        val state = SmartQueueState(queueTrackIds = ids, currentIndex = 0)
        assertEquals(1L, state.currentTrackId)

        val nextState = state.copy(currentIndex = (state.currentIndex + 1) % ids.size)
        assertEquals(2L, nextState.currentTrackId)

        // Repeat mode cycle
        var repeat = RepeatMode.OFF
        repeat = when (repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        assertEquals(RepeatMode.ALL, repeat)
    }

    // -------------------------------------------------------------------------
    // 6. Hybrid Audio AI Workflow (DSP -> LLM -> DSP -> QC)
    // -------------------------------------------------------------------------

    @Test
    fun testHybridAudioAiWorkflowClosedLoop() = runBlocking {
        val testWav = File(tempDir, "tone_440.wav")
        writeTestSineWav(testWav, sampleRate = 44100, channels = 1, durationSec = 1.0, freqHz = 440.0)

        // Step 1: Diagnose & Plan
        val (initialMetrics, plan) = HybridAudioAiWorkflowEngine.diagnoseAndPlan(
            context = context,
            audioFile = testWav,
            targetReleaseFormat = "Streaming (-14 LUFS)"
        )
        assertNotNull(initialMetrics)
        assertNotNull(plan)
        assertEquals(-1.0, plan.peakCeilingDb, 0.01)

        // Step 2: Execute DSP & QC
        val outDir = File(tempDir, "masters")
        val result = HybridAudioAiWorkflowEngine.executeProcessingAndQc(
            context = context,
            sourceFile = testWav,
            initialMetrics = initialMetrics,
            plan = plan,
            targetOutputDir = outDir
        )

        assertNotNull(result)
        assertTrue("Output file must exist", result.outputFile.exists())
        assertTrue("QA must pass", result.qaReport.passed)
        assertTrue("Output size must be > 0", result.qaReport.outputSizeBytes > 0)
        assertTrue("DIN report snippet must contain session header", result.dinReportSnippet.contains("DIN HYBRID SESSION REPORT"))
    }

    private fun writeDummyGguf(file: File) {
        RandomAccessFile(file, "rw").use { raf ->
            val bb = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0x46554747) // GGUF
            bb.putInt(3)
            bb.putLong(10L)
            bb.putLong(1L)
            raf.write(bb.array(), 0, 24)

            val keyBytes = "general.architecture".toByteArray(Charsets.UTF_8)
            val valBytes = "smollm".toByteArray(Charsets.UTF_8)
            val kvBuf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
            kvBuf.putLong(keyBytes.size.toLong())
            kvBuf.put(keyBytes)
            kvBuf.putInt(8)
            kvBuf.putLong(valBytes.size.toLong())
            kvBuf.put(valBytes)
            raf.write(kvBuf.array(), 0, kvBuf.position())
        }
    }

    private fun writeTestSineWav(
        file: File,
        sampleRate: Int = 44100,
        channels: Int = 1,
        durationSec: Double = 1.0,
        freqHz: Double = 440.0
    ) {
        val totalSamples = (sampleRate * durationSec).toInt()
        val dataSize = totalSamples * channels * 2
        val totalFileSize = 44 + dataSize

        file.outputStream().use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(totalFileSize - 8)
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1) // PCM
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(sampleRate * channels * 2)
            header.putShort((channels * 2).toShort())
            header.putShort(16)
            header.put("data".toByteArray())
            header.putInt(dataSize)
            out.write(header.array())

            val buf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate.toDouble()
                val sampleVal = (Math.sin(2.0 * Math.PI * freqHz * t) * 0.7 * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                buf.clear()
                buf.putShort(sampleVal)
                out.write(buf.array())
            }
        }
    }
}
