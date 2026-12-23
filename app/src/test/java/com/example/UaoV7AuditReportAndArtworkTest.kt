package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.SecureKeyVault
import com.example.core.analysis.FindingStatus
import com.example.core.audio.WavCodec
import com.example.core.autopilot.DINWorkflowEngine
import com.example.core.autopilot.DinControlMode
import com.example.core.autopilot.DinWorkflowRequest
import com.example.core.metadata.ArtworkManager
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.metadata.EmbeddedArtworkData
import com.example.core.models.SyntheticSignalType
import com.example.core.reports.AudioAuditReportGenerator
import com.example.core.storage.UaoStorageManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7AuditReportAndArtworkTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private val tempFiles = mutableListOf<File>()
    private val testKey: SecretKey = SecretKeySpec(ByteArray(32) { (it + 11).toByte() }, "AES")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testKey
        })
    }

    @After
    fun tearDown() {
        tempFiles.forEach { if (it.exists()) it.deleteRecursively() }
        storage.clearTemp()
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun artworkGeneratesValid1080PngAndEmbedsCleanlyInCanonicalFlac() = runBlocking<Unit> {
        val coverPng = File(storage.tempDir, "test_cover_1080.png")
        tempFiles.add(coverPng)
        val validation = ArtworkManager.generateStudioCoverPng(
            targetFile = coverPng,
            title = "V7 Horizon",
            artist = "MFTH Studio",
            dimensionPx = 1080
        )
        assertTrue(validation.validImage)
        assertEquals("PNG", validation.format)
        assertEquals(1080, validation.widthPx)
        assertEquals(1080, validation.heightPx)
        assertTrue(validation.isSquare)
        assertTrue(validation.meetsReleaseResolution)
        assertEquals(FindingStatus.VERIFIE, validation.status)

        val src = File(storage.musicDir, "art_src_${System.nanoTime()}.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 1.0)
        tempFiles.add(src)

        val secretInVault = "sk-ultra-secret-token-never-export-998877"
        AIProviderManager.storeApiKey(context, "openai", secretInVault)

        val res = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = DinWorkflowRequest(
                sourceFile = src,
                mode = DinControlMode.AUTOMATIQUE,
                enableMultiAiPlanning = false,
                enableMetadataWrite = true,
                metadataOverride = AudioMetadataRecord(
                    title = "V7 Horizon",
                    artist = "MFTH Studio",
                    isrc = "FRUAO2600001"
                ),
                artworkToEmbed = EmbeddedArtworkData("image/png", coverPng.readBytes(), "Front Cover")
            )
        )

        val master = res.canonicalMasterFile!!
        tempFiles.add(master)
        tempFiles.add(File("${master.absolutePath}.uao-meta.json"))

        val postInv = AudioMetadataEngine.inspectFile(master)
        assertTrue("Canonical FLAC must contain embedded cover art", postInv.hasEmbeddedArtwork)
        assertEquals("image/png", postInv.artworkMime)

        val report = AudioAuditReportGenerator.buildComprehensiveReport(context, res, validation)
        assertEquals(20, report.sections.size)
        assertEquals((1..20).toList(), report.sections.map { it.number })
        assertEquals(FindingStatus.NON_TESTE, report.sections.first { it.number == 14 }.status) // AcoustID not run
        assertEquals(FindingStatus.VERIFIE, report.sections.first { it.number == 18 }.status) // Release ready local bundle

        val bundle = AudioAuditReportGenerator.exportAllFormats(report, storage)
        tempFiles.addAll(listOf(bundle.jsonFile, bundle.txtFile, bundle.pdfFile))

        assertTrue(bundle.jsonFile.exists() && bundle.jsonFile.length() > 200L)
        assertTrue(bundle.txtFile.exists() && bundle.txtFile.length() > 200L)
        assertTrue(bundle.pdfFile.exists() && bundle.pdfFile.length() > 200L)

        val pdfHead = String(bundle.pdfFile.readBytes().copyOfRange(0, 5), Charsets.US_ASCII)
        assertEquals("%PDF-", pdfHead)

        val txtContent = bundle.txtFile.readText(Charsets.UTF_8)
        val jsonContent = bundle.jsonFile.readText(Charsets.UTF_8)
        assertFalse("Audit TXT must NEVER expose Vault API secrets", txtContent.contains(secretInVault))
        assertFalse("Audit JSON must NEVER expose Vault API secrets", jsonContent.contains(secretInVault))
        assertTrue(txtContent.contains("[20/20]"))
    }
}
