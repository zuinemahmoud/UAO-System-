package com.example

import android.content.Context
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AIRouter
import com.example.core.ai.AiCapability
import com.example.core.ai.AiProviderId
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.ai.RoutingTargetKind
import com.example.core.voice.VoiceAssistantSettings
import com.example.core.voice.VoiceCommandIntent
import com.example.core.voice.VoiceCommandParser
import com.example.core.voice.VoiceLanguage
import com.example.core.voice.VoiceSettingsStore
import com.example.core.voice.mapSpeechErrorToFrench
import com.example.core.voice.resolveVoiceReplySourceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoVoiceNativeAndPrivateLmTest {

    @Test
    fun voiceSettingsStore_persistsAndClampsAllOptions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val custom = VoiceAssistantSettings(
            language = VoiceLanguage.FR,
            ttsEnabled = false,
            pauseOrDuckAudio = false,
            speechRate = 2.5f, // should clamp to 1.6f
            pitch = 0.2f,      // should clamp to 0.6f
            selectedVoiceName = "fr-fr-x-vlf-local",
            preferOfflineStt = false,
            showPartialResults = false,
            autoRouteUnknownToPrivateLm = true,
            autoSpeakPrivateLmReplies = false
        )
        VoiceSettingsStore.save(context, custom)
        val loaded = VoiceSettingsStore.load(context)

        assertEquals(VoiceLanguage.FR, loaded.language)
        assertFalse(loaded.ttsEnabled)
        assertFalse(loaded.pauseOrDuckAudio)
        assertEquals(1.6f, loaded.speechRate, 0.001f)
        assertEquals(0.6f, loaded.pitch, 0.001f)
        assertEquals("fr-fr-x-vlf-local", loaded.selectedVoiceName)
        assertFalse(loaded.preferOfflineStt)
        assertFalse(loaded.showPartialResults)
        assertTrue(loaded.autoRouteUnknownToPrivateLm)
        assertFalse(loaded.autoSpeakPrivateLmReplies)
    }

    @Test
    fun mapSpeechErrorToFrench_returnsClearMessagesForStandardCodes() {
        assertTrue(mapSpeechErrorToFrench(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS).contains("RECORD_AUDIO"))
        assertTrue(mapSpeechErrorToFrench(SpeechRecognizer.ERROR_NO_MATCH).contains("Aucune parole"))
        assertTrue(mapSpeechErrorToFrench(SpeechRecognizer.ERROR_NETWORK).contains("hors-ligne"))
        assertTrue(mapSpeechErrorToFrench(SpeechRecognizer.ERROR_AUDIO).contains("micro"))
        assertTrue(mapSpeechErrorToFrench(999).contains("999"))
    }

    @Test
    fun voiceLanguage_resolvesByTagOrNameAndDefaultsToSystem() {
        assertEquals(VoiceLanguage.FR, VoiceLanguage.fromTagOrName("fr-FR"))
        assertEquals(VoiceLanguage.EN, VoiceLanguage.fromTagOrName("EN"))
        assertEquals(VoiceLanguage.AR, VoiceLanguage.fromTagOrName("ar-SA"))
        assertEquals(VoiceLanguage.SYSTEM, VoiceLanguage.fromTagOrName("unknown_lang"))
        assertEquals(VoiceLanguage.SYSTEM, VoiceLanguage.fromTagOrName(null))
    }

    @Test
    fun voiceCommandParser_routesKnownCommandsAndLeavesFreeTextForPrivateLm() {
        val bpm = VoiceCommandParser.parse("Donne-moi le BPM de ce morceau", VoiceLanguage.FR)
        assertEquals(VoiceCommandIntent.READ_BPM, bpm.intent)

        val destructive = VoiceCommandParser.parse("supprime tout maintenant", VoiceLanguage.FR)
        assertEquals(VoiceCommandIntent.DESTRUCTIVE_REJECTED, destructive.intent)
        assertTrue(destructive.requiresConfirmation)

        // Free-form prompt should be UNKNOWN so it routes automatically to PrivateLM
        val freeForm = VoiceCommandParser.parse("Comment réduire la résonance à 300 Hz sur une voix ?", VoiceLanguage.FR)
        assertEquals(VoiceCommandIntent.UNKNOWN, freeForm.intent)
    }

    @Test
    fun resolveVoiceReplySourceLabel_neverMislabelsOfflineFallbackAsPrivateLm() {
        assertEquals(
            "UAO Smart Intelligence (Hors-ligne)",
            resolveVoiceReplySourceLabel(AiProviderId.UAO_SMART_INTELLIGENCE.id, connectedPort = 8080)
        )
        assertEquals(
            "Modèle local GGUF",
            resolveVoiceReplySourceLabel("gguf:qwen2.5-0.5b", connectedPort = 8080)
        )
        assertEquals(
            "PrivateLM :8080",
            resolveVoiceReplySourceLabel("privatelm_local", connectedPort = 8080)
        )
        assertEquals(
            "Assistant IA",
            resolveVoiceReplySourceLabel("", connectedPort = null)
        )
    }

    @Test
    fun privateLmAutoBridge_backsOffWhenStoppedAndResetsWhenConnected() {
        assertEquals(12_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = false, consecutiveMisses = 1, ecoPowerMode = false))
        assertEquals(20_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = false, consecutiveMisses = 2, ecoPowerMode = false))
        assertEquals(35_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = false, consecutiveMisses = 3, ecoPowerMode = false))
        assertEquals(45_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = false, consecutiveMisses = 5, ecoPowerMode = false))
        assertEquals(25_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = true, consecutiveMisses = 0, ecoPowerMode = false))
        assertEquals(40_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = true, consecutiveMisses = 0, ecoPowerMode = true))
        assertEquals(60_000L, PrivateLmAutoBridge.computeNextPollDelayMs(connected = false, consecutiveMisses = 4, ecoPowerMode = true))
    }

    @Test
    fun aiRouter_localOnlyStrictlyBlocksNonLocalProvidersEvenWithoutStrictOfflineMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cfg = AIProviderManager.getGlobalConfig(context)
        AIProviderManager.setGlobalConfig(context, cfg.copy(strictOfflineMode = false))

        val decision = AIRouter.routeOperation(
            context = context,
            taskKind = "studio_advice",
            capability = AiCapability.DIAGNOSIS,
            includesPrivateAudioOrFingerprint = false,
            localOnly = true
        )
        val hasCloudCandidate = decision.candidateProviders.any { !AIRouter.isLocalEndpoint(it.endpointUrl) }
        assertFalse("localOnly must never route to cloud endpoints", hasCloudCandidate)
        assertTrue(
            decision.kind == RoutingTargetKind.BLOCKED_MISSING_CONSENT ||
                decision.candidateProviders.all { AIRouter.isLocalEndpoint(it.endpointUrl) }
        )
    }
}
