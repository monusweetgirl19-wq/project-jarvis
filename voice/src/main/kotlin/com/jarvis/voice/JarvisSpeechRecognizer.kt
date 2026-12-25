package com.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.jarvis.core.JarvisLogger
import com.jarvis.core.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class JarvisSpeechRecognizer(
    private val context: Context,
    private val onPartialResult: (String) -> Unit = {},
    private val onFinalResult: (String) -> Unit = {},
    private val onRmsChanged: (Float) -> Unit = {},
    private val onError: (String, Boolean) -> Unit = { _, _ -> },
    private val onListeningStateChanged: (Boolean) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context)
    }.getOrDefault(false)

    fun startListening(languageTag: String = "en-GB") {
        mainHandler.post {
            if (!PermissionHelper.hasMicrophonePermission(context)) {
                onError("Microphone permission is required for voice input.", false)
                return@post
            }
            if (!isAvailable()) {
                onError("Speech recognition service is not available on this device.", false)
                return@post
            }

            stopInternal()
            val instance = ensureRecognizer()
            if (instance == null) {
                onError("Speech recognition could not be initialized on this device.", false)
                return@post
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            }

            try {
                _isListening.value = true
                onListeningStateChanged(true)
                instance.startListening(intent)
            } catch (t: Throwable) {
                _isListening.value = false
                onListeningStateChanged(false)
                destroyRecognizerInternal()
                JarvisLogger.e(TAG, "Failed to start SpeechRecognizer", t)
                onError("Could not start voice recognition: ${t.message ?: "unknown error"}", false)
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            _isListening.value = false
            onListeningStateChanged(false)
            onRmsChanged(0f)
        }
    }

    fun cancel() {
        mainHandler.post { stopInternal() }
    }

    fun release() {
        mainHandler.post {
            stopInternal()
            destroyRecognizerInternal()
        }
    }

    private fun stopInternal() {
        runCatching { recognizer?.cancel() }
        _isListening.value = false
        onListeningStateChanged(false)
        onRmsChanged(0f)
    }

    private fun destroyRecognizerInternal() {
        val current = recognizer
        recognizer = null
        runCatching { current?.destroy() }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        return try {
            val instance = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _isListening.value = true
                        onListeningStateChanged(true)
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        // Android SpeechRecognizer reports roughly [-2..10] dB
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        this@JarvisSpeechRecognizer.onRmsChanged.invoke(normalized)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        this@JarvisSpeechRecognizer.onRmsChanged.invoke(0f)
                    }

                    override fun onError(error: Int) {
                        _isListening.value = false
                        onListeningStateChanged(false)
                        this@JarvisSpeechRecognizer.onRmsChanged.invoke(0f)
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_CLIENT
                        ) {
                            destroyRecognizerInternal()
                        }
                        val (message, isNoSpeech) = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Tap the mic to try again." to true
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected." to true
                            SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error occurred." to false
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a brief network connection unless offline packs are installed." to false
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is denied." to false
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer was busy. Please tap again." to false
                            SpeechRecognizer.ERROR_CLIENT -> "Speech recognition reset. Tap to try again." to true
                            else -> "Voice input error ($error)." to false
                        }
                        this@JarvisSpeechRecognizer.onError.invoke(message, isNoSpeech)
                    }

                    override fun onResults(results: Bundle?) {
                        _isListening.value = false
                        onListeningStateChanged(false)
                        this@JarvisSpeechRecognizer.onRmsChanged.invoke(0f)
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val raw = matches?.firstOrNull()?.trim().orEmpty()
                        if (raw.isNotEmpty()) {
                            onFinalResult(applyAutoPunctuation(raw))
                        } else {
                            this@JarvisSpeechRecognizer.onError.invoke("I didn't catch that.", true)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            onPartialResult(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            recognizer = instance
            instance
        } catch (t: Throwable) {
            JarvisLogger.e(TAG, "createSpeechRecognizer failed safely", t)
            null
        }
    }

    internal fun applyAutoPunctuation(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return trimmed
        val capitalized = trimmed.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        val endsWithPunct = capitalized.last() in ".!?"
        if (endsWithPunct) return capitalized
        val lower = capitalized.lowercase()
        val isQuestion = listOf("what ", "what's ", "who ", "where ", "when ", "why ", "how ", "can you ", "could you ", "is ", "are ", "do ", "does ")
            .any { lower.startsWith(it) }
        return if (isQuestion) "$capitalized?" else capitalized
    }

    companion object {
        private const val TAG = "SpeechRecognizer"
    }
}
