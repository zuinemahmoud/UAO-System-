package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.MfthReferenceChain
import com.example.core.dsp.UaoV9MasteringEngine
import com.example.core.models.SyntheticSignalType
import com.example.core.models.UaoMasterStyle
import com.example.core.security.PathSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Non-regression golden lock for protected zones (recorded before LOT 1 edits):
 * - UaoV9MasteringEngine
 * - MfthReferenceChain
 * - 8 protected mastering styles (UNIVERSAL..PUNCH)
 *
 * Any intentional sound change requires explicit user approval before updating these hashes.
 */
class UaoProtectedStylesRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val expectedInputSha256 =
        "17014b24fb80b15627b1ad0523891e8972c2167cbd94bb36331f9aadb5dcdadc"

    private val expectedStyleHashes = mapOf(
        UaoMasterStyle.UNIVERSAL to "11a79c865e67d075bb29b20b99fcee0695c7d04f3314d7fc1b4c57963c7c365e",
        UaoMasterStyle.FIRE to "24f9cc46695c7de74cee126300650abb13fcba97d6553cc4870472198b389335",
        UaoMasterStyle.CLARITY to "aae31c057f4752734f055ce80b21cdb2c80eaac712bb3d5ceeaa81cbf56c4c63",
        UaoMasterStyle.TAPE to "6a3e4383d90ce58f76a1f85140aed04808531882e25795aae2dd0d267598bb76",
        UaoMasterStyle.NATURAL to "f44c7cfbeeef745cfcd94fe880433b19272072b7cb694e058daa761956c1ba73",
        UaoMasterStyle.CINEMATIC to "90e4ce48f99276378aa4249f88b9a70825723c8f28629d750d36ef04a3fe1730",
        UaoMasterStyle.SPATIAL to "0cf5168b781b0bef47a0a3dd3257082b15a3ae99383329a8cbdbd976b8fc484f",
        UaoMasterStyle.PUNCH to "077e9f81bf0eaef76d6a35a91817ed42221b9b7ce676022ef1a7d59e94f74d18"
    )

    private val expectedMfthHash =
        "fb3d19c0a8a9d05d1e8ab7f5aa9f35bb039b5abeef96856ed41baf09eca7a45c"

    @Test
    fun `protected 8 mastering styles and mfth chain match golden LOT 0 hashes`() {
        val input = tempFolder.newFile("ref_dynamic_chord_48k.wav")
        WavCodec.generateSyntheticWav(
            targetFile = input,
            signalType = SyntheticSignalType.DYNAMIC_CHORD,
            sampleRate = 48000,
            durationSeconds = 3.0,
            channels = 2,
            bitsPerSample = 24
        )
        assertEquals(expectedInputSha256, PathSecurity.sha256(input))
        val before = AudioAnalyzer.analyzeWav(input)

        UaoMasterStyle.entries.forEach { style ->
            val mid = tempFolder.newFile("mid_${style.id}.wav")
            val out = tempFolder.newFile("out_${style.id}.wav")
            val params = style.toMasterParams(intensityFactor = 1.0f, bitDepth = 24)
            UaoV9MasteringEngine.masterWav(
                inputWav = input,
                tempMidWav = mid,
                outputWav = out,
                params = params,
                preMeasuredDc = before.dcOffsetLinear,
                preMeasuredSpectrumDb = before.spectrumBandsDb
            )
            assertEquals(
                "Protected style ${style.name} output drifted from golden LOT 0 baseline!",
                expectedStyleHashes.getValue(style),
                PathSecurity.sha256(out)
            )
            val after = AudioAnalyzer.analyzeWav(out)
            assertTrue(
                "${style.name}: true peak ${after.truePeakDbtp} must respect ceiling ${params.ceilingDbtp}",
                after.truePeakDbtp <= params.ceilingDbtp + 0.35
            )
        }

        val mfthMid = tempFolder.newFile("mid_mfth.wav")
        val mfthOut = tempFolder.newFile("out_mfth.wav")
        MfthReferenceChain.processWav(
            inputWav = input,
            tempMidWav = mfthMid,
            outputWav = mfthOut,
            chunkFrames = 1024,
            outputBitDepth = 24
        )
        assertEquals(
            "Protected MFTH Studio Reference Chain output drifted from golden LOT 0 baseline!",
            expectedMfthHash,
            PathSecurity.sha256(mfthOut)
        )
        assertEquals(expectedInputSha256, PathSecurity.sha256(input))
    }
}
