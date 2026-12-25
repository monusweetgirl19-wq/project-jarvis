package com.jarvis.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.jarvis.core.JarvisLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin

data class VoiceOption(
    val name: String,
    val displayLabel: String,
    val localeTag: String,
    val isOffline: Boolean,
    val isBritish: Boolean
)

class JarvisTextToSpeech(
    context: Context,
    private val onSpeakingStarted: () -> Unit = {},
    private val onSpeakingFinished: () -> Unit = {},
    private val onSpeechEnergy: (Float) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var initialized = false
    private var pulseTick = 0

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<VoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<VoiceOption>> = _availableVoices.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _unavailableReason = MutableStateFlow<String?>(null)
    val unavailableReason: StateFlow<String?> = _unavailableReason.asStateFlow()

    private var preferredVoiceName: String = ""
    private var preferBritish: Boolean = true
    private var speechRate: Float = 1.02f
    private var speechPitch: Float = 0.94f

    private val pulseRunnable = object : Runnable {
        override fun run() {
            if (_isSpeaking.value) {
                pulseTick++
                val wave = 0.35f + 0.35f * abs(sin(pulseTick * 0.42f)) + 0.25f * abs(sin(pulseTick * 1.13f))
                onSpeechEnergy(wave.coerceIn(0f, 1f))
                mainHandler.postDelayed(this, 60L)
            } else {
                onSpeechEnergy(0f)
            }
        }
    }

    init {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    initialized = true
                    _isReady.value = true
                    _unavailableReason.value = null
                    setupListener()
                    refreshVoices()
                    applyVoicePreferences(preferredVoiceName, preferBritish, speechRate, speechPitch)
                } else {
                    initialized = false
                    _isReady.value = false
                    _unavailableReason.value = "Android Text-to-Speech engine unavailable on this device."
                    JarvisLogger.w(TAG, "TTS initialization failed with status=$status")
                }
            }
        } catch (e: Exception) {
            _unavailableReason.value = "Unable to start Text-to-Speech: ${e.message ?: "unavailable"}"
            JarvisLogger.e(TAG, "TTS exception on init", e)
        }
    }

    fun applyVoicePreferences(
        voiceName: String,
        preferBritishEnglish: Boolean,
        rate: Float,
        pitch: Float
    ) {
        preferredVoiceName = voiceName
        preferBritish = preferBritishEnglish
        speechRate = rate.coerceIn(0.6f, 1.8f)
        speechPitch = pitch.coerceIn(0.6f, 1.6f)

        val engine = tts ?: return
        if (!initialized) return

        try {
            engine.setSpeechRate(speechRate)
            engine.setPitch(speechPitch)

            val voices = engine.voices?.toList().orEmpty()
            val selected: Voice? = when {
                voiceName.isNotBlank() -> voices.firstOrNull { it.name == voiceName }
                preferBritishEnglish -> selectBestBritishVoice(voices)
                else -> voices.firstOrNull { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            }

            if (selected != null) {
                engine.voice = selected
            } else if (preferBritishEnglish) {
                val res = engine.setLanguage(Locale.UK)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.US)
                }
            }
        } catch (e: Exception) {
            JarvisLogger.w(TAG, "Failed applying voice preferences", e)
        }
    }

    fun speak(rawText: String, flush: Boolean = true) {
        val text = sanitizeForSpeech(rawText)
        if (text.isBlank()) return
        val engine = tts
        if (!initialized || engine == null) {
            onError(_unavailableReason.value ?: "Voice output is still initializing.")
            onSpeakingFinished()
            return
        }

        mainHandler.post {
            try {
                engine.setSpeechRate(speechRate)
                engine.setPitch(speechPitch)
                val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val id = UUID.randomUUID().toString()
                engine.speak(text, queueMode, null, id)
            } catch (e: Exception) {
                JarvisLogger.e(TAG, "TTS speak failed", e)
                _isSpeaking.value = false
                onSpeakingFinished()
                onError("Unable to speak response.")
            }
        }
    }

    fun stop() {
        mainHandler.post {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
            if (_isSpeaking.value) {
                _isSpeaking.value = false
                onSpeechEnergy(0f)
                onSpeakingFinished()
            }
        }
    }

    fun release() {
        mainHandler.removeCallbacks(pulseRunnable)
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        initialized = false
        _isReady.value = false
    }

    fun refreshVoices() {
        val engine = tts ?: return
        if (!initialized) return
        val list = engine.voices.orEmpty()
            .filter { it.locale.language.equals("en", ignoreCase = true) }
            .sortedWith(
                compareByDescending<Voice> { it.locale.country.equals("GB", ignoreCase = true) }
                    .thenByDescending { !it.isNetworkConnectionRequired }
                    .thenBy { it.name }
            )
            .map { voice ->
                val isBritish = voice.locale.country.equals("GB", ignoreCase = true)
                val offline = !voice.isNetworkConnectionRequired
                val region = voice.locale.displayCountry.ifBlank { voice.locale.toLanguageTag() }
                val tag = if (offline) "Offline" else "Online"
                VoiceOption(
                    name = voice.name,
                    displayLabel = "$region • ${voice.name.substringAfterLast('-').take(16)} ($tag)",
                    localeTag = voice.locale.toLanguageTag(),
                    isOffline = offline,
                    isBritish = isBritish
                )
            }
        _availableVoices.value = list
    }

    private fun setupListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post {
                    _isSpeaking.value = true
                    pulseTick = 0
                    mainHandler.removeCallbacks(pulseRunnable)
                    mainHandler.post(pulseRunnable)
                    onSpeakingStarted()
                }
            }

            override fun onDone(utteranceId: String?) {
                mainHandler.post {
                    _isSpeaking.value = false
                    mainHandler.removeCallbacks(pulseRunnable)
                    onSpeechEnergy(0f)
                    onSpeakingFinished()
                }
            }

            @Deprecated("Deprecated in API 21")
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    _isSpeaking.value = false
                    mainHandler.removeCallbacks(pulseRunnable)
                    onSpeechEnergy(0f)
                    onSpeakingFinished()
                }
            }
        })
    }

    private fun selectBestBritishVoice(voices: List<Voice>): Voice? {
        val ukVoices = voices.filter { it.locale.language == "en" && it.locale.country == "GB" }
        // Prefer offline male-sounding / high-quality GB voice when available
        val offlineUk = ukVoices.filter { !it.isNetworkConnectionRequired }
        val pool = offlineUk.ifEmpty { ukVoices }
        return pool.firstOrNull { it.name.contains("rjs", true) || it.name.contains("gbd", true) || it.name.contains("gbb", true) || it.name.contains("male", true) }
            ?: pool.maxByOrNull { it.quality }
    }

    private fun sanitizeForSpeech(text: String): String {
        return text
            .replace(Regex("```[\\s\\S]*?```"), "code block omitted")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("^#+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("https?://\\S+"), "a link")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "JarvisTTS"
    }
}
