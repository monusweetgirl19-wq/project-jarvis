package com.jarvis.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface JarvisCommand {
    data object ActivateFromBubble : JarvisCommand
    data object ActivateFromWakeWord : JarvisCommand
    data object ToggleListening : JarvisCommand
    data object StopSpeaking : JarvisCommand
    data object MinimizeToBubble : JarvisCommand
}

data class FallbackNotice(
    val fromModel: String,
    val toModel: String,
    val reason: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Process-wide reactive state hub shared by the Compose UI, Foreground Overlay Service,
 * Wake-Word Engine, SpeechRecognizer, TextToSpeech, and OpenRouter AI coordinator.
 */
object JarvisStateHolder {

    private val _assistantState = MutableStateFlow(AssistantState.IDLE)
    val assistantState: StateFlow<AssistantState> = _assistantState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _activeModelId = MutableStateFlow("Initializing...")
    val activeModelId: StateFlow<String> = _activeModelId.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.ONLINE)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _isWakeWordListening = MutableStateFlow(false)
    val isWakeWordListening: StateFlow<Boolean> = _isWakeWordListening.asStateFlow()

    private val _isUiVisible = MutableStateFlow(false)
    val isUiVisible: StateFlow<Boolean> = _isUiVisible.asStateFlow()

    private val _isOverlayServiceRunning = MutableStateFlow(false)
    val isOverlayServiceRunning: StateFlow<Boolean> = _isOverlayServiceRunning.asStateFlow()

    private val _wakePulseSequence = MutableStateFlow(0L)
    val wakePulseSequence: StateFlow<Long> = _wakePulseSequence.asStateFlow()

    private val _fallbackNotice = MutableStateFlow<FallbackNotice?>(null)
    val fallbackNotice: StateFlow<FallbackNotice?> = _fallbackNotice.asStateFlow()

    private val _settings = MutableStateFlow(JarvisSettings())
    val settings: StateFlow<JarvisSettings> = _settings.asStateFlow()

    private val _commands = MutableSharedFlow<JarvisCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<JarvisCommand> = _commands.asSharedFlow()

    fun setAssistantState(state: AssistantState, message: String? = null) {
        _assistantState.value = state
        if (message != null) {
            _statusMessage.value = message
        }
        if (state != AssistantState.ERROR) {
            _errorMessage.value = null
        }
    }

    fun setAudioLevel(level: Float) {
        _audioLevel.value = level.coerceIn(0f, 1f)
    }

    fun setPartialTranscript(text: String) {
        _partialTranscript.value = text
    }

    fun setError(message: String) {
        _errorMessage.value = message
        _statusMessage.value = message
        _assistantState.value = AssistantState.ERROR
    }

    fun clearError() {
        _errorMessage.value = null
        if (_assistantState.value == AssistantState.ERROR) {
            _assistantState.value = AssistantState.IDLE
            _statusMessage.value = "Ready"
        }
    }

    fun setActiveModel(modelId: String) {
        _activeModelId.value = modelId
    }

    fun setConnectionStatus(status: ConnectionStatus) {
        _connectionStatus.value = status
    }

    fun setWakeWordListening(active: Boolean) {
        _isWakeWordListening.value = active
    }

    fun setUiVisible(visible: Boolean) {
        _isUiVisible.value = visible
    }

    fun setOverlayServiceRunning(running: Boolean) {
        _isOverlayServiceRunning.value = running
    }

    fun triggerWakePulse() {
        _wakePulseSequence.value = _wakePulseSequence.value + 1L
    }

    fun postFallbackNotice(notice: FallbackNotice?) {
        _fallbackNotice.value = notice
    }

    fun updateSettingsSnapshot(settings: JarvisSettings) {
        _settings.value = settings
    }

    fun emitCommand(command: JarvisCommand) {
        _commands.tryEmit(command)
    }
}
