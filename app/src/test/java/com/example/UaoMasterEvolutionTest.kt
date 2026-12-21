package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.ModelCatalog
import com.example.core.ai.ModelCategory
import com.example.core.ai.RamCompatibility
import com.example.core.ai.ScriptValidator
import com.example.core.audio.WavCodec
import com.example.core.dsp.*
import com.example.core.models.*
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import com.example.core.streaming.SoundCloudAdapter
import com.example.core.streaming.SoundCloudReferenceStore
import com.example.core.streaming.StreamContentOrigin
import com.example.core.streaming.StreamingReferenceItem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoMasterEvolutionTest {

    @Test
    fun masteringStylesProvideAll8FreePresetsAndPreserveMfthSafety() {
        val styles = UaoMasterStyle.entries
        assertEquals(8, styles.size)
        styles.forEach { style ->
            val light = style.toMasterParams(MasterIntensity.LIGHT.factor)
            val heavy = style.toMasterParams(MasterIntensity.HEAVY.factor)
            assertFalse("Style must never mutate protected MFTH chain flag", light.useMfthReferenceChain)
            assertFalse(heavy.useMfthReferenceChain)
            assertTrue(heavy.targetLufs >= light.targetLufs)
        }
        assertEquals(
            "highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true",
            MfthReferenceChain.FFMPEG_FILTER_STRING
        )
    }

    @Test
    fun audioEditorNonDestructiveOpsPreserveSourceSha256AndExportProjectJson() {
        val dir = createTempDirectory("uao_evo_editor").toFile()
        try {
            val src = File(dir, "src.wav")
            WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 1.5)
            val hashBefore = PathSecurity.sha256(src)

            val peaks = AudioEditorEngine.extractWaveformPeaks(src, 64)
            assertEquals(64, peaks.size)
            assertTrue(peaks.maxOrNull()!! > 0.05f)

            listOf(
                EditorOpType.TRIM,
                EditorOpType.SILENCE_SELECTION,
                EditorOpType.FADE_IN_OUT,
                EditorOpType.GAIN,
                EditorOpType.NORMALIZE,
                EditorOpType.REVERSE
            ).forEach { op ->
                val out = File(dir, "out_${op.name.lowercase()}.wav")
                AudioEditorEngine.applyOperation(src, out, op, 0.2f, 0.8f, gainDb = -3f, fadeMs = 150)
                val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, out)
                assertTrue("Source changed on $op", qa.sourceIntegrityOk)
                assertTrue("QA failed on $op: ${qa.errors}", qa.passed)
            }

            val projJson = AudioEditorEngine.exportProjectJson(
                EditorProjectSnapshot("src.wav", 0.2f, 0.8f, listOf(0.25f, 0.5f), listOf(EditorStepRecord(EditorOpType.TRIM, 0.2f, 0.8f)))
            )
            assertTrue(projJson.contains("uao_editor_project_v1"))
            assertTrue(projJson.contains("TRIM"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun vocalStudioAndSampleStudioEnginesProduceValidWavOutputs() {
        val dir = createTempDirectory("uao_evo_vs").toFile()
        try {
            val src = File(dir, "src.wav")
            val vocOut = File(dir, "vocal.wav")
            val smpOut = File(dir, "sample_up.wav")
            WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 2.0)
            val hashBefore = PathSecurity.sha256(src)

            VocalStudioEngine.processWav(src, vocOut, VocalParams(presetName = VocalPreset.PODCAST_CLEAN.label, deHum50 = true))
            val qaVoc = AudioQualityVerifier.verifyWavOutput(src, hashBefore, vocOut)
            assertTrue("Vocal QA failed: ${qaVoc.errors}", qaVoc.passed)
            assertTrue(qaVoc.sourceIntegrityOk)

            val analysis = SampleStudioEngine.analyzeSample(src)
            assertTrue(analysis.durationMs > 1500L)

            SampleStudioEngine.pitchShiftWav(src, smpOut, semitones = 3.0f)
            val qaSmp = AudioQualityVerifier.verifyWavOutput(src, hashBefore, smpOut)
            assertTrue("Sample QA failed: ${qaSmp.errors}", qaSmp.passed)
            assertTrue(qaSmp.sourceIntegrityOk)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun scriptValidatorRejectsUnsafeActionsAndAcceptsBuiltInTemplates() {
        ScriptValidator.TEMPLATES.forEach { (name, json) ->
            val res = ScriptValidator.validate(json)
            assertTrue("Template '$name' should be valid: ${res.errors}", res.valid)
        }
        val bad = """{"name":"Evil","steps":[{"action":"SHELL_EXEC","note":"rm -rf"}]}"""
        val badRes = ScriptValidator.validate(bad)
        assertFalse("Disallowed action must fail validation", badRes.valid)
        assertTrue(badRes.errors.any { it.contains("SHELL_EXEC") })
    }

    @Test
    fun modelCatalogAndSoundCloudStoreStayCompliantAndSeparated() {
        val selectable = ModelCatalog.selectableEntries
        assertTrue(selectable.any { it.id == "basic_pitch_litert" })
        assertTrue(ModelCatalog.filterByCategory(ModelCategory.LLM).all { ModelCatalog.isLlmSizeMbAllowed(it.sizeMb) })
        assertFalse(selectable.any { it.id == "gemma3n_e2b" || it.id == "qwen25_15b_q4" || it.id == "phi35_mini_q4" })
        assertTrue(ModelCatalog.filterByCategory(ModelCategory.STEM).isEmpty())

        val dir = createTempDirectory("uao_evo_sc").toFile()
        try {
            assertTrue(SoundCloudAdapter.isValidPlatformUrl("https://soundcloud.com/artist/track"))
            assertFalse(SoundCloudAdapter.isValidPlatformUrl("https://evil.example.com/mp3"))
            assertTrue(SoundCloudAdapter.buildSearchUrl("gnawa fusion").startsWith("https://soundcloud.com/search?q="))

            val ref = StreamingReferenceItem("1", "soundcloud", "Test Track", "Artist", "Refs", "https://soundcloud.com/a/b", StreamContentOrigin.STREAMED)
            SoundCloudReferenceStore.save(dir, listOf(ref))
            val loaded = SoundCloudReferenceStore.load(dir)
            assertEquals(1, loaded.size)
            assertEquals(StreamContentOrigin.STREAMED, loaded.first().origin)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun localizationSupportsEnglishFrenchAndArabicModeLabels() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val frCtx = base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.FRENCH) })
        val arCtx = base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale("ar")) })

        assertTrue(frCtx.getString(R.string.mode_listen_library).contains("Écoute"))
        assertEquals("المكتبة", arCtx.getString(R.string.nav_library))
        assertTrue(arCtx.getString(R.string.mode_listen_library).contains("مكتبة"))
    }
}
