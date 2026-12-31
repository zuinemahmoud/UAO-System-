package com.example.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.core.ai.AiCapability
import com.example.core.ai.AiProviderId
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.ai.UaoAiService
import com.example.core.runtime.UaoErrorLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class VoiceLanguage(val tag: String, val label: String) {
    SYSTEM("", "Système"),
    FR("fr-FR", "Français"),
    EN("en-US", "English"),
    AR("ar-SA", "العربية"),
    ES("es-ES", "Español");

    fun toLocale(): Locale = if (tag.isBlank()) Locale.getDefault() else Locale.forLanguageTag(tag)

    companion object {
        fun fromTagOrName(raw: String?): VoiceLanguage {
            if (raw.isNullOrBlank()) return SYSTEM
            return entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) || it.tag.equals(raw, ignoreCase = true)
            } ?: SYSTEM
        }
    }
}

data class TtsVoiceInfo(
    val name: String,
    val label: String,
    val localeTag: String,
    val isNetworkRequired: Boolean = false
)

data class VoiceAssistantSettings(
    val language: VoiceLanguage = VoiceLanguage.SYSTEM,
    val ttsEnabled: Boolean = true,
    val pauseOrDuckAudio: Boolean = true,
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val selectedVoiceName: String = "",
    val preferOfflineStt: Boolean = true,
    val showPartialResults: Boolean = true,
    val autoRouteUnknownToPrivateLm: Boolean = true,
    val autoSpeakPrivateLmReplies: Boolean = true
)

/**
 * Lightweight local persistence for native Android TTS/STT options (SharedPreferences).
 */
object VoiceSettingsStore {
    private const val PREFS_NAME = "uao_voice_settings"
    private const val KEY_LANG = "language"
    private const val KEY_TTS_ENABLED = "tts_enabled"
    private const val KEY_DUCK = "pause_or_duck"
    private const val KEY_RATE = "speech_rate"
    private const val KEY_PITCH = "pitch"
    private const val KEY_VOICE_NAME = "voice_name"
    private const val KEY_OFFLINE_STT = "prefer_offline_stt"
    private const val KEY_PARTIAL = "show_partial_results"
    private const val KEY_ROUTE_LM = "auto_route_privatelms"
    private const val KEY_SPEAK_LM = "auto_speak_privatelms"

    fun load(context: Context): VoiceAssistantSettings {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VoiceAssistantSettings(
            language = VoiceLanguage.fromTagOrName(sp.getString(KEY_LANG, VoiceLanguage.SYSTEM.name)),
            ttsEnabled = sp.getBoolean(KEY_TTS_ENABLED, true),
            pauseOrDuckAudio = sp.getBoolean(KEY_DUCK, true),
            speechRate = sp.getFloat(KEY_RATE, 1.0f).coerceIn(0.6f, 1.6f),
            pitch = sp.getFloat(KEY_PITCH, 1.0f).coerceIn(0.6f, 1.5f),
            selectedVoiceName = sp.getString(KEY_VOICE_NAME, "").orEmpty(),
            preferOfflineStt = sp.getBoolean(KEY_OFFLINE_STT, true),
            showPartialResults = sp.getBoolean(KEY_PARTIAL, true),
            autoRouteUnknownToPrivateLm = sp.getBoolean(KEY_ROUTE_LM, true),
            autoSpeakPrivateLmReplies = sp.getBoolean(KEY_SPEAK_LM, true)
        )
    }

    fun save(context: Context, settings: VoiceAssistantSettings) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANG, settings.language.name)
            .putBoolean(KEY_TTS_ENABLED, settings.ttsEnabled)
            .putBoolean(KEY_DUCK, settings.pauseOrDuckAudio)
            .putFloat(KEY_RATE, settings.speechRate.coerceIn(0.6f, 1.6f))
            .putFloat(KEY_PITCH, settings.pitch.coerceIn(0.6f, 1.5f))
            .putString(KEY_VOICE_NAME, settings.selectedVoiceName)
            .putBoolean(KEY_OFFLINE_STT, settings.preferOfflineStt)
            .putBoolean(KEY_PARTIAL, settings.showPartialResults)
            .putBoolean(KEY_ROUTE_LM, settings.autoRouteUnknownToPrivateLm)
            .putBoolean(KEY_SPEAK_LM, settings.autoSpeakPrivateLmReplies)
            .apply()
    }
}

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
 * Pure helper mapping Android [SpeechRecognizer] error codes to clear French messages.
 */
fun mapSpeechErrorToFrench(errorCode: Int): String = when (errorCode) {
    SpeechRecognizer.ERROR_AUDIO -> "Erreur d'enregistrement audio micro."
    SpeechRecognizer.ERROR_CLIENT -> "Session vocale interrompue."
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permission microphone (RECORD_AUDIO) requise."
    SpeechRecognizer.ERROR_NETWORK -> "Réseau requis par le moteur STT (activez le pack hors-ligne)."
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Délai réseau dépassé pour la reconnaissance vocale."
    SpeechRecognizer.ERROR_NO_MATCH -> "Aucune parole reconnue. Réessayez plus près du micro."
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Moteur vocal occupé, réessayez dans un instant."
    SpeechRecognizer.ERROR_SERVER -> "Service de reconnaissance vocale indisponible."
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Aucune voix détectée avant la fin du délai."
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Langue non prise en charge par ce moteur STT."
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Pack de langue STT absent (téléchargez-le hors-ligne)."
    else -> "Erreur reconnaissance vocale (code $errorCode)."
}

/**
 * Pure helper translating the actual AI provider id returned by [UaoAiService]
 * into an honest, accurate French source label (never mislabeling offline fallback as PrivateLM).
 */
fun resolveVoiceReplySourceLabel(sourceId: String, connectedPort: Int?): String {
    val clean = sourceId.trim()
    val lower = clean.lowercase(Locale.ROOT)
    return when {
        lower == AiProviderId.UAO_SMART_INTELLIGENCE.id -> "UAO Smart Intelligence (Hors-ligne)"
        lower.startsWith("gguf:") -> "Modèle local GGUF"
        lower.contains("privatelm") || lower.contains("local_server") ->
            "PrivateLM${connectedPort?.let { " :$it" }.orEmpty()}"
        clean.isBlank() -> "Assistant IA"
        else -> clean
    }
}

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
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, hint) }
        }
    }

    fun releaseFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }
}

class AndroidTtsEngine(private val context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    private val utteranceCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    fun isReady(): Boolean = ready

    fun init(onReady: (Boolean) -> Unit = {}) {
        if (tts != null) {
            onReady(ready)
            return
        }
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        finishUtterance(utteranceId)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        finishUtterance(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        finishUtterance(utteranceId)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        finishUtterance(utteranceId)
                    }
                })
                onReady(ready)
            }
        }.onFailure { err ->
            UaoErrorLogStore.log(context, "TTS_ENGINE", "Init failed: ${err.message}", err)
            ready = false
            onReady(false)
        }
    }

    private fun finishUtterance(utteranceId: String?) {
        if (utteranceId != null) {
            val cb = utteranceCallbacks.remove(utteranceId)
            _isSpeaking.value = utteranceCallbacks.isNotEmpty()
            cb?.invoke()
        } else {
            _isSpeaking.value = utteranceCallbacks.isNotEmpty()
        }
    }

    fun availableVoices(language: VoiceLanguage): List<TtsVoiceInfo> {
        val engine = tts ?: return emptyList()
        if (!ready) return emptyList()
        val targetLang = language.toLocale().language
        return runCatching {
            engine.voices
                ?.filter { v ->
                    language == VoiceLanguage.SYSTEM ||
                        v.locale?.language.equals(targetLang, ignoreCase = true)
                }
                ?.sortedWith(compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }.thenBy { it.locale?.toLanguageTag().orEmpty() }.thenBy { it.name })
                ?.take(24)
                ?.map { v ->
                    val tag = v.locale?.toLanguageTag().orEmpty()
                    val mode = if (v.isNetworkConnectionRequired) "Réseau" else "Local"
                    val shortName = v.name.substringAfterLast("-").take(14).ifBlank { v.name.take(14) }
                    TtsVoiceInfo(
                        name = v.name,
                        label = "$tag · $shortName ($mode)",
                        localeTag = tag,
                        isNetworkRequired = v.isNetworkConnectionRequired
                    )
                }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    fun speak(text: String, settings: VoiceAssistantSettings, onComplete: () -> Unit = {}): Boolean {
        val engine = tts ?: return false
        if (!ready || !settings.ttsEnabled || text.isBlank()) return false

        val chosenVoice = if (settings.selectedVoiceName.isNotBlank()) {
            runCatching {
                engine.voices?.firstOrNull { it.name == settings.selectedVoiceName }
            }.getOrNull()
        } else {
            null
        }

        if (chosenVoice != null) {
            runCatching { engine.voice = chosenVoice }
        } else {
            val loc = settings.language.toLocale()
            val langResult = engine.setLanguage(loc)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
        }

        engine.setSpeechRate(settings.speechRate.coerceIn(0.6f, 1.6f))
        engine.setPitch(settings.pitch.coerceIn(0.6f, 1.5f))

        val id = "uao_tts_${UUID.randomUUID().toString().take(8)}"
        utteranceCallbacks[id] = onComplete
        _isSpeaking.value = true
        val res = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (res != TextToSpeech.SUCCESS) {
            utteranceCallbacks.remove(id)
            _isSpeaking.value = false
            onComplete()
            return false
        }
        return true
    }

    fun stop() {
        runCatching { tts?.stop() }
        val pending = utteranceCallbacks.values.toList()
        utteranceCallbacks.clear()
        _isSpeaking.value = false
        pending.forEach { runCatching { it() } }
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }
}

class AndroidSttEngine(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var recognizer: SpeechRecognizer? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context.applicationContext)
    }.getOrDefault(false)

    fun startSingleUtterance(
        settings: VoiceAssistantSettings,
        onPartialResult: (String) -> Unit = {},
        onRmsChanged: (Float) -> Unit = {},
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isAvailable()) {
            onError("Reconnaissance vocale Android indisponible sur cet appareil.")
            return
        }
        stop()
        val appCtx = context.applicationContext
        val rec = runCatching { SpeechRecognizer.createSpeechRecognizer(appCtx) }.getOrNull()
        if (rec == null) {
            onError("Impossible d'initialiser le moteur STT Android.")
            return
        }
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                onRmsChanged(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                stop()
                onError(mapSpeechErrorToFrench(error))
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                stop()
                if (text.isNotBlank()) onResult(text) else onError("Aucune parole comprise.")
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (settings.showPartialResults) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (partial.isNotBlank()) onPartialResult(partial)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language.toLocale().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, settings.showPartialResults)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, settings.preferOfflineStt)
            }
        }
        runOnMain {
            runCatching {
                rec.startListening(intent)
            }.onFailure { err ->
                stop()
                UaoErrorLogStore.log(appCtx, "STT_ENGINE", "startListening failed: ${err.message}", err)
                onError("Impossible de démarrer l'écoute vocale.")
            }
        }
    }

    fun stop() {
        runOnMain {
            val rec = recognizer ?: return@runOnMain
            recognizer = null
            runCatching {
                rec.stopListening()
                rec.cancel()
                rec.destroy()
            }
        }
    }
}

data class VoiceAssistantUiState(
    val settings: VoiceAssistantSettings = VoiceAssistantSettings(),
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val ttsReady: Boolean = false,
    val sttAvailable: Boolean = false,
    val availableVoices: List<TtsVoiceInfo> = emptyList(),
    val partialTranscript: String = "",
    val micRmsDb: Float = 0f,
    val lastTranscript: String = "",
    val lastResponse: String = "",
    val lastReplySource: String = "",
    val privateLmThinking: Boolean = false,
    val lastError: String? = null
)

/**
 * Push-to-talk native Android Voice Assistant Manager with full TTS/STT options
 * and automatic PrivateLM loopback integration.
 * - Zero permanent background listening.
 * - Strictly halts TTS before starting STT so STT never listens to TTS output.
 * - Releases AudioFocus, TTS, SpeechRecognizer, and PrivateLM jobs cleanly.
 */
class UaoVoiceAssistantManager(
    context: Context,
    private val router: VoiceCommandRouter,
    private val privateLmContextProvider: () -> String? = { null }
) {
    private val appCtx = context.applicationContext
    private val tts = AndroidTtsEngine(appCtx)
    private val stt = AndroidSttEngine(appCtx)
    private val feedback = VoiceFeedbackController(appCtx)
    private val lmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lmJob: Job? = null

    private val initialSettings = runCatching { VoiceSettingsStore.load(appCtx) }.getOrDefault(VoiceAssistantSettings())
    private val _state = MutableStateFlow(
        VoiceAssistantUiState(
            settings = initialSettings,
            sttAvailable = stt.isAvailable()
        )
    )
    val state: StateFlow<VoiceAssistantUiState> = _state.asStateFlow()

    fun refreshCapabilities() {
        val sttOk = stt.isAvailable()
        tts.init { ready ->
            _state.value = _state.value.copy(
                ttsReady = ready,
                sttAvailable = sttOk,
                availableVoices = if (ready) tts.availableVoices(_state.value.settings.language) else emptyList()
            )
        }
    }

    fun updateSettings(
        settings: VoiceAssistantSettings,
        refreshVoices: Boolean = true
    ) {
        val normalized = settings.copy(
            speechRate = settings.speechRate.coerceIn(0.6f, 1.6f),
            pitch = settings.pitch.coerceIn(0.6f, 1.5f)
        )
        runCatching { VoiceSettingsStore.save(appCtx, normalized) }
        val languageChanged = normalized.language != _state.value.settings.language
        val voices = if ((refreshVoices || languageChanged) && tts.isReady()) {
            tts.availableVoices(normalized.language)
        } else {
            _state.value.availableVoices
        }
        _state.value = _state.value.copy(
            settings = normalized,
            availableVoices = voices
        )
        if (!normalized.ttsEnabled) stopSpeaking()
    }

    fun startListening() {
        // Critical: stop TTS & pending PrivateLM request before listening
        cancelPrivateLm()
        stopSpeaking()
        if (!stt.isAvailable()) {
            _state.value = _state.value.copy(
                listening = false,
                sttAvailable = false,
                lastError = "Service STT Android indisponible sur cet appareil."
            )
            return
        }
        feedback.acquireFocus(_state.value.settings.pauseOrDuckAudio)
        _state.value = _state.value.copy(
            listening = true,
            sttAvailable = true,
            partialTranscript = "",
            micRmsDb = 0f,
            lastError = null
        )
        stt.startSingleUtterance(
            settings = _state.value.settings,
            onPartialResult = { partial ->
                _state.value = _state.value.copy(partialTranscript = partial)
            },
            onRmsChanged = { rms ->
                _state.value = _state.value.copy(micRmsDb = rms)
            },
            onResult = { transcript ->
                _state.value = _state.value.copy(
                    listening = false,
                    partialTranscript = "",
                    micRmsDb = 0f,
                    lastTranscript = transcript
                )
                handleTranscript(transcript)
            },
            onError = { err ->
                feedback.releaseFocus()
                _state.value = _state.value.copy(
                    listening = false,
                    partialTranscript = "",
                    micRmsDb = 0f,
                    lastError = err
                )
            }
        )
    }

    fun stopListening() {
        stt.stop()
        feedback.releaseFocus()
        _state.value = _state.value.copy(
            listening = false,
            partialTranscript = "",
            micRmsDb = 0f
        )
    }

    fun handleTranscript(transcript: String): ParsedVoiceCommand {
        val cfg = _state.value.settings
        val parsed = VoiceCommandParser.parse(transcript, cfg.language)
        if (parsed.intent == VoiceCommandIntent.STOP_SPEAKING) {
            stopSpeaking()
            cancelPrivateLm()
        }
        if (parsed.intent == VoiceCommandIntent.DISABLE_VOICE) {
            updateSettings(cfg.copy(ttsEnabled = false))
        }

        // Route free-form questions automatically to PrivateLM when enabled
        if (parsed.intent == VoiceCommandIntent.UNKNOWN && cfg.autoRouteUnknownToPrivateLm && transcript.isNotBlank()) {
            _state.value = _state.value.copy(lastTranscript = transcript, lastError = null)
            askPrivateLm(transcript)
            return parsed
        }

        val reply = router.route(parsed).ifBlank { parsed.responseHint }
        _state.value = _state.value.copy(
            lastTranscript = transcript,
            lastResponse = reply,
            lastReplySource = "Hors-ligne (Commandes UAO)",
            lastError = null
        )
        if (parsed.intent != VoiceCommandIntent.STOP_SPEAKING && parsed.intent != VoiceCommandIntent.DISABLE_VOICE) {
            speakReply(reply)
        } else {
            feedback.releaseFocus()
        }
        return parsed
    }

    /**
     * Automatically connects to PrivateLM (if enabled) and streams a concise reply,
     * optionally reading it back with native Android TTS.
     */
    fun askPrivateLm(promptText: String) {
        val clean = promptText.trim()
        if (clean.isBlank()) return
        cancelPrivateLm()
        _state.value = _state.value.copy(
            lastTranscript = clean,
            privateLmThinking = true,
            lastResponse = "",
            lastReplySource = "Connexion PrivateLM…",
            lastError = null
        )
        lmJob = lmScope.launch {
            try {
                // Auto-probe and activate PrivateLM bridge if not connected yet
                var bridge = PrivateLmAutoBridge.status.value
                if (!bridge.isConnected && PrivateLmAutoBridge.isAutoConnectEnabled(appCtx)) {
                    bridge = PrivateLmAutoBridge.probeAndConnectNow(appCtx, autoActivateProvider = true)
                }
                val studioContext = runCatching { privateLmContextProvider()?.trim() }.getOrNull().orEmpty()
                val enrichedPrompt = if (studioContext.isNotBlank()) {
                    "$studioContext\n\nQuestion utilisateur : $clean"
                } else {
                    clean
                }
                val (reply, source) = UaoAiService.streamAdviceRouted(
                    context = appCtx,
                    prompt = enrichedPrompt,
                    capability = AiCapability.DIAGNOSIS
                ) { partial ->
                    _state.value = _state.value.copy(
                        lastResponse = partial,
                        lastReplySource = if (bridge.isConnected) "PrivateLM :${bridge.port}" else "Assistant IA"
                    )
                }
                val finalReply = reply.trim().ifBlank { "Aucune réponse reçue de PrivateLM." }
                val sourceLabel = resolveVoiceReplySourceLabel(source, bridge.port)
                _state.value = _state.value.copy(
                    privateLmThinking = false,
                    lastResponse = finalReply,
                    lastReplySource = sourceLabel
                )
                if (_state.value.settings.autoSpeakPrivateLmReplies && _state.value.settings.ttsEnabled) {
                    speakReply(finalReply)
                }
            } catch (_: CancellationException) {
                _state.value = _state.value.copy(privateLmThinking = false)
            } catch (e: Exception) {
                UaoErrorLogStore.log(appCtx, "VOICE_PRIVATELM", "Erreur voix->PrivateLM : ${e.message}", e)
                _state.value = _state.value.copy(
                    privateLmThinking = false,
                    lastReplySource = "PrivateLM indisponible",
                    lastError = "Impossible de joindre PrivateLM : ${e.message ?: "serveur arrêté"}."
                )
            }
        }
    }

    fun retryLastPrivateLm() {
        val last = _state.value.lastTranscript.trim()
        if (last.isNotEmpty()) {
            askPrivateLm(last)
        }
    }

    fun cancelPrivateLm() {
        lmJob?.cancel()
        lmJob = null
        _state.value = _state.value.copy(privateLmThinking = false)
    }

    fun testTts(customSample: String? = null) {
        val sample = customSample?.takeIf { it.isNotBlank() } ?: when (_state.value.settings.language) {
            VoiceLanguage.EN -> "Native Android voice synthesis is ready in UAO System."
            VoiceLanguage.ES -> "La síntesis de voz nativa de Android está lista en UAO System."
            VoiceLanguage.AR -> "خدمة تحويل النص إلى كلام جاهزة في تطبيق UAO System."
            else -> "Synthèse vocale native Android prête dans UAO System."
        }
        speakReply(sample, forceAllow = true)
    }

    fun speakReply(text: String, forceAllow: Boolean = false) {
        val cfg = _state.value.settings
        if ((!cfg.ttsEnabled && !forceAllow) || text.isBlank()) return
        val effectiveCfg = if (forceAllow) cfg.copy(ttsEnabled = true) else cfg
        stt.stop()
        feedback.acquireFocus(effectiveCfg.pauseOrDuckAudio)
        tts.init { ok ->
            _state.value = _state.value.copy(
                ttsReady = ok,
                availableVoices = if (ok) tts.availableVoices(effectiveCfg.language) else emptyList()
            )
            if (ok) {
                _state.value = _state.value.copy(speaking = true)
                val started = tts.speak(text, effectiveCfg) {
                    _state.value = _state.value.copy(speaking = false)
                    feedback.releaseFocus()
                }
                if (!started) {
                    _state.value = _state.value.copy(speaking = false)
                    feedback.releaseFocus()
                }
            } else {
                feedback.releaseFocus()
                _state.value = _state.value.copy(
                    speaking = false,
                    lastError = "Moteur TTS Android indisponible sur cet appareil."
                )
            }
        }
    }

    fun stopSpeaking() {
        tts.stop()
        _state.value = _state.value.copy(speaking = false)
        feedback.releaseFocus()
    }

    fun release() {
        cancelPrivateLm()
        lmScope.cancel()
        stt.stop()
        tts.release()
        feedback.releaseFocus()
        _state.value = _state.value.copy(listening = false, speaking = false)
    }
}
