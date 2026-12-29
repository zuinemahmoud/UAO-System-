package com.example.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

enum class VoiceLanguage(val tag: String, val label: String) {
    SYSTEM("", "Système"),
    FR("fr-FR", "Français"),
    EN("en-US", "English"),
    AR("ar-SA", "العربية"),
    ES("es-ES", "Español");

    fun toLocale(): Locale = if (tag.isBlank()) Locale.getDefault() else Locale.forLanguageTag(tag)
}

data class VoiceAssistantSettings(
    val language: VoiceLanguage = VoiceLanguage.SYSTEM,
    val ttsEnabled: Boolean = true,
    val pauseOrDuckAudio: Boolean = true,
    val speechRate: Float = 1.0f
)

enum class VoiceCommandIntent {
    ANALYZE_FILE,
    READ_BPM,
    READ_KEY,
    READ_ISSUES,
    EXPLAIN_REPORT,
    CHECK_PENDING_CHANGES,
    OPEN_CLEANING,
    OPEN_MASTERING,
    OPEN_LIBRARY,
    OPEN_PROGRESS,
    APPLY_CHANGES_CONFIRMED,
    STOP_SPEAKING,
    DISABLE_VOICE,
    DESTRUCTIVE_REJECTED,
    UNKNOWN
}

data class ParsedVoiceCommand(
    val rawTranscript: String,
    val intent: VoiceCommandIntent,
    val requiresConfirmation: Boolean = false,
    val responseHint: String
)

/**
 * 100% deterministic offline voice command parser (FR / EN / AR / ES).
 * Never requires an LLM and strictly refuses destructive/ambiguous commands without explicit UI confirmation.
 */
object VoiceCommandParser {

    fun parse(transcript: String, language: VoiceLanguage = VoiceLanguage.SYSTEM): ParsedVoiceCommand {
        val clean = transcript.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) {
            return ParsedVoiceCommand(transcript, VoiceCommandIntent.UNKNOWN, false, "Aucune commande détectée.")
        }

        // Guard against destructive or ambiguous commands
        if (matchesAny(clean, listOf("supprime tout", "efface tout", "delete all", "wipe", "format", "احذف الكل", "borra todo"))) {
            return ParsedVoiceCommand(
                rawTranscript = transcript,
                intent = VoiceCommandIntent.DESTRUCTIVE_REJECTED,
                requiresConfirmation = true,
                responseHint = "Action destructive refusée par commande vocale. Veuillez confirmer manuellement à l'écran."
            )
        }

        return when {
            matchesAny(clean, listOf("arrête", "stop", "silence", "tais-toi", "توقف", "detener", "parar")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.STOP_SPEAKING, false, "Lecture vocale arrêtée.")

            matchesAny(clean, listOf("désactive la voix", "disable voice", "off voice", "تعطيل الصوت", "desactivar voz")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.DISABLE_VOICE, false, "Assistant vocal désactivé.")

            matchesAny(clean, listOf("bpm", "tempo", "سرعة الإيقاع", "ritmo")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.READ_BPM, false, "Lecture du BPM estimé.")

            matchesAny(clean, listOf("tonalité", "clé musicale", "key", "scale", "المفتاح", "tonalidad")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.READ_KEY, false, "Lecture de la tonalité estimée.")

            matchesAny(clean, listOf("problème", "défaut", "erreur", "issue", "problem", "clip", "مشكلة", "problema")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.READ_ISSUES, false, "Résumé des problèmes audio détectés.")

            matchesAny(clean, listOf("explique", "rapport", "explain", "report", "summary", "تقرير", "explica", "informe")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.EXPLAIN_REPORT, false, "Explication du rapport d'analyse.")

            matchesAny(clean, listOf("applique les changements", "applique les modifications", "apply changes", "appliquer", "تطبيق", "aplicar")) ->
                ParsedVoiceCommand(
                    rawTranscript = transcript,
                    intent = VoiceCommandIntent.APPLY_CHANGES_CONFIRMED,
                    requiresConfirmation = true,
                    responseHint = "Veuillez confirmer l'application des paramètres dans le Smart Action Center."
                )

            matchesAny(clean, listOf("en attente", "changement", "pending", "modif", "تغييرات", "pendientes")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.CHECK_PENDING_CHANGES, false, "Vérification des changements en attente.")

            matchesAny(clean, listOf("analyse", "analyze", "analyser", "scan", "تحليل", "analizar")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.ANALYZE_FILE, false, "Ouverture de l'analyse audio.")

            matchesAny(clean, listOf("cleaning", "nettoie", "nettoyage", "clean", "تنظيف", "limpiar", "limpieza")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.OPEN_CLEANING, false, "Ouverture du module Cleaning.")

            matchesAny(clean, listOf("master", "mastering", "ماستر", "masterizar")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.OPEN_MASTERING, false, "Ouverture du module Mastering.")

            matchesAny(clean, listOf("bibliothèque", "library", "fichiers", "مكتبة", "biblioteca")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.OPEN_LIBRARY, false, "Ouverture de la bibliothèque.")

            matchesAny(clean, listOf("progression", "tâche", "progress", "jobs", "تقدم", "progreso")) ->
                ParsedVoiceCommand(transcript, VoiceCommandIntent.OPEN_PROGRESS, false, "Ouverture du centre de progression.")

            else -> ParsedVoiceCommand(
                rawTranscript = transcript,
                intent = VoiceCommandIntent.UNKNOWN,
                requiresConfirmation = false,
                responseHint = when (language) {
                    VoiceLanguage.EN -> "Command not recognized offline."
                    VoiceLanguage.ES -> "Comando no reconocido sin conexión."
                    VoiceLanguage.AR -> "الأمر غير معروف دون اتصال."
                    else -> "Commande non reconnue hors ligne."
                }
            )
        }
    }

    private fun matchesAny(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it) }
}

interface VoiceCommandRouter {
    fun route(command: ParsedVoiceCommand): String
}

class VoiceFeedbackController(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null

    fun acquireFocus(duckOrPause: Boolean) {
        val am = audioManager ?: return
        if (!duckOrPause) return
        val hint = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(hint)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, hint)
        }
    }

    fun releaseFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }
}

class AndroidTtsEngine(private val context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    fun init(onReady: (Boolean) -> Unit = {}) {
        if (tts != null) {
            onReady(ready)
            return
        }
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { _isSpeaking.value = true }
                    override fun onDone(utteranceId: String?) { _isSpeaking.value = false }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { _isSpeaking.value = false }
                })
                onReady(ready)
            }
        }.onFailure {
            ready = false
            onReady(false)
        }
    }

    fun speak(text: String, settings: VoiceAssistantSettings, onComplete: () -> Unit = {}): Boolean {
        val engine = tts ?: return false
        if (!ready || !settings.ttsEnabled || text.isBlank()) return false
        val loc = settings.language.toLocale()
        val langResult = engine.setLanguage(loc)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.getDefault())
        }
        engine.setSpeechRate(settings.speechRate.coerceIn(0.6f, 1.6f))
        val id = "uao_tts_${UUID.randomUUID().toString().take(8)}"
        _isSpeaking.value = true
        val res = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        if (res != TextToSpeech.SUCCESS) {
            _isSpeaking.value = false
            onComplete()
            return false
        }
        return true
    }

    fun stop() {
        runCatching { tts?.stop() }
        _isSpeaking.value = false
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }
}

class AndroidSttEngine(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context.applicationContext)
    }.getOrDefault(false)

    fun startSingleUtterance(
        language: VoiceLanguage,
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isAvailable()) {
            onError("Reconnaissance vocale Android indisponible sur cet appareil.")
            return
        }
        stop()
        val appCtx = context.applicationContext
        val rec = SpeechRecognizer.createSpeechRecognizer(appCtx)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                stop()
                onError("Erreur reconnaissance vocale (code $error).")
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                stop()
                if (text.isNotBlank()) onResult(text) else onError("Aucune parole comprise.")
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLocale().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        rec.startListening(intent)
    }

    fun stop() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }
}

data class VoiceAssistantUiState(
    val settings: VoiceAssistantSettings = VoiceAssistantSettings(),
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val lastTranscript: String = "",
    val lastResponse: String = "",
    val lastError: String? = null
)

/**
 * Push-to-talk Android Voice Assistant Manager (Phase 11).
 * - Zero permanent background listening.
 * - Strictly halts TTS before starting STT so STT never listens to TTS output.
 * - Releases AudioFocus, TTS, and SpeechRecognizer cleanly.
 */
class UaoVoiceAssistantManager(
    context: Context,
    private val router: VoiceCommandRouter
) {
    private val appCtx = context.applicationContext
    private val tts = AndroidTtsEngine(appCtx)
    private val stt = AndroidSttEngine(appCtx)
    private val feedback = VoiceFeedbackController(appCtx)

    private val _state = MutableStateFlow(VoiceAssistantUiState())
    val state: StateFlow<VoiceAssistantUiState> = _state.asStateFlow()

    fun updateSettings(settings: VoiceAssistantSettings) {
        _state.value = _state.value.copy(settings = settings)
        if (!settings.ttsEnabled) stopSpeaking()
    }

    fun startListening() {
        // Critical: stop TTS before listening so microphone never captures assistant speech
        stopSpeaking()
        if (!stt.isAvailable()) {
            _state.value = _state.value.copy(listening = false, lastError = "Service STT Android indisponible sur cet appareil.")
            return
        }
        feedback.acquireFocus(_state.value.settings.pauseOrDuckAudio)
        _state.value = _state.value.copy(listening = true, lastError = null)
        stt.startSingleUtterance(
            language = _state.value.settings.language,
            onResult = { transcript ->
                _state.value = _state.value.copy(listening = false, lastTranscript = transcript)
                handleTranscript(transcript)
            },
            onError = { err ->
                feedback.releaseFocus()
                _state.value = _state.value.copy(listening = false, lastError = err)
            }
        )
    }

    fun handleTranscript(transcript: String): ParsedVoiceCommand {
        val parsed = VoiceCommandParser.parse(transcript, _state.value.settings.language)
        if (parsed.intent == VoiceCommandIntent.STOP_SPEAKING) {
            stopSpeaking()
        }
        if (parsed.intent == VoiceCommandIntent.DISABLE_VOICE) {
            updateSettings(_state.value.settings.copy(ttsEnabled = false))
        }
        val reply = router.route(parsed).ifBlank { parsed.responseHint }
        _state.value = _state.value.copy(lastTranscript = transcript, lastResponse = reply)
        if (parsed.intent != VoiceCommandIntent.STOP_SPEAKING && parsed.intent != VoiceCommandIntent.DISABLE_VOICE) {
            speakReply(reply)
        } else {
            feedback.releaseFocus()
        }
        return parsed
    }

    fun speakReply(text: String) {
        val cfg = _state.value.settings
        if (!cfg.ttsEnabled || text.isBlank()) return
        stt.stop()
        feedback.acquireFocus(cfg.pauseOrDuckAudio)
        tts.init { ok ->
            if (ok) {
                _state.value = _state.value.copy(speaking = true)
                val started = tts.speak(text, cfg) {
                    _state.value = _state.value.copy(speaking = false)
                    feedback.releaseFocus()
                }
                if (!started) {
                    _state.value = _state.value.copy(speaking = false)
                    feedback.releaseFocus()
                }
            } else {
                feedback.releaseFocus()
            }
        }
    }

    fun stopSpeaking() {
        tts.stop()
        _state.value = _state.value.copy(speaking = false)
        feedback.releaseFocus()
    }

    fun release() {
        stt.stop()
        tts.release()
        feedback.releaseFocus()
        _state.value = _state.value.copy(listening = false, speaking = false)
    }
}
