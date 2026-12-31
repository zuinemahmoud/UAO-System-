package com.example

import com.example.core.ai.LanServerPreset
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.intelligence.TrackHealthBadgeEngine
import com.example.core.intelligence.TrackHealthLevel
import com.example.core.models.AudioTrackItem
import com.example.core.storage.SafExportManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UaoSession10LlmSafHealthTest {

    private fun sampleTrack(
        lufs: Double? = null,
        tp: Double? = null,
        clips: Long? = null,
        sampleRate: Int = 44100
    ) = AudioTrackItem(
        id = 1L,
        displayName = "Test_Master.wav",
        filePath = "/tmp/Test_Master.wav",
        format = "WAV",
        codec = "PCM",
        sampleRate = sampleRate,
        bitDepth = 24,
        channels = 2,
        durationMs = 180_000L,
        sizeBytes = 30_000_000L,
        sha256 = "abcdef1234567890",
        lastLufs = lufs,
        lastTruePeakDb = tp,
        lastClippingCount = clips
    )

    @Test
    fun privateLmBridgeCandidatePortsPrioritizesPreferredAndDeduplicates() {
        val ports = PrivateLmAutoBridge.candidatePorts(11434)
        assertEquals(11434, ports.first())
        assertEquals(ports.size, ports.distinct().size)
        LanServerPreset.privateLmCandidatePorts.forEach { p ->
            assertTrue("Expected candidate port $p", p in ports)
        }
        val fallbackPorts = PrivateLmAutoBridge.candidatePorts(-1)
        assertEquals(LanServerPreset.PRIVATELM.defaultPort, fallbackPorts.first())
    }

    @Test
    fun privateLmNetworkAuthorityExplainsPermissionsAndLoopback() {
        val ok = PrivateLmAutoBridge.explainNetworkAuthority(hasInternetPerm = true, hasNetworkStatePerm = true)
        assertTrue(ok.contains("INTERNET : OK"))
        assertTrue(ok.contains("ACCESS_NETWORK_STATE : OK"))
        assertTrue(ok.contains("127.0.0.1"))

        val missing = PrivateLmAutoBridge.explainNetworkAuthority(hasInternetPerm = false, hasNetworkStatePerm = false)
        assertTrue(missing.contains("INTERNET : absent"))
        assertTrue(missing.contains("ACCESS_NETWORK_STATE : absent"))
    }

    @Test
    fun privateLmFriendlyNetworkErrorMapsCleartextAndSecurity() {
        val clear = PrivateLmAutoBridge.friendlyNetworkErrorMessage(
            IllegalStateException("CLEARTEXT communication to 127.0.0.1 not permitted")
        )
        assertTrue(clear.contains("network_security_config"))

        val sec = PrivateLmAutoBridge.friendlyNetworkErrorMessage(
            SecurityException("Permission denied")
        )
        assertTrue(sec.contains("ACCESS_NETWORK_STATE"))

        val ref = PrivateLmAutoBridge.friendlyNetworkErrorMessage(
            RuntimeException("ECONNREFUSED")
        )
        assertTrue(ref.contains("PrivateLM"))
    }

    @Test
    fun manifestAndNetworkSecurityConfigAllowLoopbackOnlyCleartext() {
        val manifest = resolveProjectFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.INTERNET"))
        assertTrue(manifest.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))

        val nsc = resolveProjectFile("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("cleartextTrafficPermitted=\"false\""))
        assertTrue(nsc.contains("cleartextTrafficPermitted=\"true\""))
        assertTrue(nsc.contains("127.0.0.1"))
        assertTrue(nsc.contains("localhost"))
    }

    @Test
    fun safExportManagerSanitizesDeduplicatesAndMapsMimeTypes() {
        assertEquals("my_track_v1.wav", SafExportManager.sanitizeFileName("my:track/v1", "wav"))
        assertEquals("uao_export.flac", SafExportManager.sanitizeFileName("   ", "flac"))
        assertEquals("song.mp3", SafExportManager.sanitizeFileName("song.mp3", "mp3"))

        val existing = setOf("Master.wav", "Master (2).wav")
        assertEquals("Master (3).wav", SafExportManager.uniqueNameAgainst(existing, "Master.wav"))
        assertEquals("Other.wav", SafExportManager.uniqueNameAgainst(existing, "Other.wav"))

        assertEquals("audio/wav", SafExportManager.mimeTypeForExtension(".WAV"))
        assertEquals("audio/mpeg", SafExportManager.mimeTypeForExtension("mp3"))
        assertEquals("audio/flac", SafExportManager.mimeTypeForExtension("flac"))
        assertEquals("audio/ogg", SafExportManager.mimeTypeForExtension("opus"))
    }

    @Test
    fun trackHealthBadgeEngineEvaluatesAllStatesHonestly() {
        val unanalyzed = TrackHealthBadgeEngine.evaluate(sampleTrack())
        assertEquals(TrackHealthLevel.UNANALYZED, unanalyzed.level)
        assertNull(unanalyzed.score)
        assertEquals(6, unanalyzed.platforms.size)

        val optimal = TrackHealthBadgeEngine.evaluate(sampleTrack(lufs = -14.0, tp = -1.2, clips = 0L))
        assertEquals(TrackHealthLevel.OPTIMAL, optimal.level)
        assertNotNull(optimal.score)
        assertTrue((optimal.score ?: 0) >= 85)
        assertTrue(optimal.platforms.any { it.id == "spotify" && it.status == TrackHealthLevel.OPTIMAL })

        val clipping = TrackHealthBadgeEngine.evaluate(sampleTrack(lufs = -7.0, tp = 0.8, clips = 42L))
        assertEquals(TrackHealthLevel.CRITICAL, clipping.level)
        assertTrue(clipping.platforms.all { it.status == TrackHealthLevel.CRITICAL })

        val quiet = TrackHealthBadgeEngine.evaluate(sampleTrack(lufs = -22.0, tp = -3.0, clips = 0L))
        assertEquals(TrackHealthLevel.CAUTION, quiet.level)
        assertTrue(quiet.actionHint.contains("Volume bas"))
    }

    private fun resolveProjectFile(relative: String): File {
        val direct = File(relative)
        if (direct.exists()) return direct
        val fromRoot = File("app/$relative")
        assertTrue("Missing file $relative", fromRoot.exists())
        return fromRoot
    }
}
