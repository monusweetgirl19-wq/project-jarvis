package com.jarvis.app

import android.app.Application
import android.content.Intent
import com.jarvis.ai.DataStoreModelPersistence
import com.jarvis.ai.JarvisAiCoordinator
import com.jarvis.ai.LocalAiEngine
import com.jarvis.ai.ModelFallbackManager
import com.jarvis.ai.OpenRouterClient
import com.jarvis.animations.ActivationSoundPlayer
import com.jarvis.core.AssistantState
import com.jarvis.core.ConnectionStatus
import com.jarvis.core.JarvisCommand
import com.jarvis.core.JarvisLogger
import com.jarvis.core.JarvisPrompts
import com.jarvis.core.JarvisSettings
import com.jarvis.core.JarvisStateHolder
import com.jarvis.core.NetworkMonitor
import com.jarvis.core.PermissionHelper
import com.jarvis.core.SecureKeyStore
import com.jarvis.core.SettingsRepository
import com.jarvis.deviceintegration.DeviceActionExecutor
import com.jarvis.deviceintegration.DeviceCommandParser
import com.jarvis.memory.JarvisDatabase
import com.jarvis.memory.MemoryRepository
import com.jarvis.overlay.JarvisOverlayService
import com.jarvis.overlay.OverlayServiceController
import com.jarvis.voice.JarvisSpeechRecognizer
import com.jarvis.voice.JarvisTextToSpeech
import com.jarvis.wakeword.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class JarvisApplication : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var keyStore: SecureKeyStore
        private set
    lateinit var networkMonitor: NetworkMonitor
        private set
    lateinit var database: JarvisDatabase
        private set
    lateinit var memoryRepository: MemoryRepository
        private set
    lateinit var openRouterClient: OpenRouterClient
        private set
    lateinit var modelFallbackManager: ModelFallbackManager
        private set
    lateinit var localAiEngine: LocalAiEngine
        private set
    lateinit var aiCoordinator: JarvisAiCoordinator
        private set
    lateinit var deviceActionExecutor: DeviceActionExecutor
        private set
    lateinit var speechRecognizer: JarvisSpeechRecognizer
        private set
    lateinit var textToSpeech: JarvisTextToSpeech
        private set
    lateinit var wakeWordEngine: WakeWordEngine
        private set

    @Volatile
    private var suppressAutoListenOnce = false

    override fun onCreate() {
        super.onCreate()
        instance = this

        settingsRepository = SettingsRepository(this)
        keyStore = SecureKeyStore(this)
        networkMonitor = NetworkMonitor(this).also { it.start() }
        database = JarvisDatabase.getInstance(this)
        memoryRepository = MemoryRepository(database)
        openRouterClient = OpenRouterClient()
        modelFallbackManager = ModelFallbackManager(
            gateway = openRouterClient,
            persistence = DataStoreModelPersistence(this),
            onFallbackNotice = { notice ->
                JarvisStateHolder.postFallbackNotice(notice)
            }
        )
        localAiEngine = LocalAiEngine(this)
        aiCoordinator = JarvisAiCoordinator(
            keyStore = keyStore,
            memoryRepository = memoryRepository,
            fallbackManager = modelFallbackManager,
            localAiEngine = localAiEngine
        )
        deviceActionExecutor = DeviceActionExecutor(this)

        speechRecognizer = JarvisSpeechRecognizer(
            context = this,
            onPartialResult = { partial ->
                JarvisStateHolder.setPartialTranscript(partial)
            },
            onFinalResult = { finalText ->
                JarvisStateHolder.setPartialTranscript("")
                handleUserInput(finalText, speakResponse = true)
            },
            onRmsChanged = { level ->
                JarvisStateHolder.setAudioLevel(level)
            },
            onError = { message, isQuietNoSpeech ->
                JarvisStateHolder.setPartialTranscript("")
                if (isQuietNoSpeech) {
                    JarvisStateHolder.setAssistantState(AssistantState.IDLE, message)
                    resumeWakeWordIfEligible()
                } else {
                    ActivationSoundPlayer.playErrorTone()
                    JarvisStateHolder.setError(message)
                    appScope.launch {
                        delay(3200)
                        if (JarvisStateHolder.assistantState.value == AssistantState.ERROR) {
                            JarvisStateHolder.clearError()
                            resumeWakeWordIfEligible()
                        }
                    }
                }
            },
            onListeningStateChanged = { listening ->
                if (listening) {
                    JarvisStateHolder.setAssistantState(AssistantState.LISTENING, "Listening…")
                }
            }
        )

        textToSpeech = JarvisTextToSpeech(
            context = this,
            onSpeakingStarted = {
                JarvisStateHolder.setAssistantState(AssistantState.SPEAKING, "Speaking…")
            },
            onSpeakingFinished = {
                JarvisStateHolder.setAudioLevel(0f)
                val settings = JarvisStateHolder.settings.value
                val shouldAutoListen = settings.autoListenAfterReply &&
                    !suppressAutoListenOnce &&
                    JarvisStateHolder.isUiVisible.value &&
                    PermissionHelper.hasMicrophonePermission(this)
                suppressAutoListenOnce = false
                if (shouldAutoListen) {
                    startVoiceListening(playChime = false)
                } else {
                    JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                    resumeWakeWordIfEligible()
                }
            },
            onSpeechEnergy = { energy ->
                JarvisStateHolder.setAudioLevel(energy)
            },
            onError = { err ->
                JarvisLogger.w(TAG, "TTS error: $err")
            }
        )

        wakeWordEngine = WakeWordEngine(
            context = this,
            onWakeWordDetected = {
                appScope.launch {
                    onWakeWordTriggered()
                }
            },
            onMicLevel = { level ->
                if (JarvisStateHolder.assistantState.value == AssistantState.IDLE &&
                    !JarvisStateHolder.isUiVisible.value
                ) {
                    // Keep idle bubble subtly alive without draining GPU
                    JarvisStateHolder.setAudioLevel((level * 0.4f).coerceIn(0f, 0.35f))
                }
            },
            onStatusError = { error ->
                JarvisLogger.w(TAG, "Wake word issue: $error")
                JarvisStateHolder.setWakeWordListening(false)
            }
        )

        appScope.launch {
            memoryRepository.ensureDefaultConversation()
            modelFallbackManager.initialize()
            observeSystemState()
            observeCommands()
            startCooldownRecoveryLoop()
            if (networkMonitor.isOnline.value) {
                modelFallbackManager.refreshFreeModels(keyStore.getApiKey().ifBlank { null })
            }
        }
    }

    private fun observeSystemState() {
        appScope.launch {
            combine(
                settingsRepository.settingsFlow,
                networkMonitor.isOnline,
                keyStore.hasApiKey,
                modelFallbackManager.activeModelId
            ) { settings, online, hasKey, activeModel ->
                Triple(settings, online to hasKey, activeModel)
            }.collect { (settings, netAndKey, activeModel) ->
                val (online, hasKey) = netAndKey
                JarvisStateHolder.updateSettingsSnapshot(settings)

                // Sync TTS settings
                textToSpeech.applyVoicePreferences(
                    voiceName = settings.preferredVoiceName,
                    preferBritishEnglish = settings.preferBritishEnglish,
                    rate = settings.speechRate,
                    pitch = settings.speechPitch
                )

                // Sync wake word threshold
                wakeWordEngine.setThreshold(settings.wakeWordThreshold())

                // Compute connection status pill
                val status = when {
                    settings.offlineAiMode -> ConnectionStatus.LOCAL_MODE
                    !online -> ConnectionStatus.OFFLINE
                    !hasKey -> ConnectionStatus.NO_API_KEY
                    else -> ConnectionStatus.ONLINE
                }
                JarvisStateHolder.setConnectionStatus(status)

                val displayModel = when {
                    settings.offlineAiMode || !online || !hasKey -> LocalAiEngine.MODEL_ID
                    !activeModel.isNullOrBlank() -> activeModel
                    else -> "Auto Free"
                }
                JarvisStateHolder.setActiveModel(displayModel)

                // Sync wake word engine running state
                val state = JarvisStateHolder.assistantState.value
                val shouldRunWakeWord = settings.wakeWordEnabled &&
                    PermissionHelper.hasMicrophonePermission(this@JarvisApplication) &&
                    state == AssistantState.IDLE
                if (shouldRunWakeWord && !wakeWordEngine.isRunning.value) {
                    wakeWordEngine.start()
                    JarvisStateHolder.setWakeWordListening(true)
                } else if (!settings.wakeWordEnabled && wakeWordEngine.isRunning.value) {
                    wakeWordEngine.stop()
                    JarvisStateHolder.setWakeWordListening(false)
                }

                // Sync foreground overlay service
                if (settings.floatingBubbleEnabled && PermissionHelper.hasOverlayPermission(this@JarvisApplication)) {
                    if (!JarvisStateHolder.isOverlayServiceRunning.value) {
                        OverlayServiceController.start(this@JarvisApplication)
                    }
                }
            }
        }
    }

    private fun observeCommands() {
        appScope.launch {
            JarvisStateHolder.commands.collect { cmd ->
                when (cmd) {
                    JarvisCommand.ActivateFromBubble -> triggerAnimatedActivation(greetOnly = false)
                    JarvisCommand.ActivateFromWakeWord -> onWakeWordTriggered()
                    JarvisCommand.ToggleListening -> toggleListening()
                    JarvisCommand.StopSpeaking -> stopSpeaking()
                    JarvisCommand.MinimizeToBubble -> {
                        JarvisStateHolder.setUiVisible(false)
                        if (JarvisStateHolder.settings.value.floatingBubbleEnabled &&
                            PermissionHelper.hasOverlayPermission(this@JarvisApplication)
                        ) {
                            OverlayServiceController.start(this@JarvisApplication)
                        }
                    }
                }
            }
        }
    }

    private fun startCooldownRecoveryLoop() {
        appScope.launch {
            while (true) {
                delay(60_000L)
                modelFallbackManager.recoverExpiredCooldowns()
            }
        }
    }

    fun onWakeWordTriggered() {
        JarvisLogger.i(TAG, "Activating JARVIS from wake word")
        JarvisStateHolder.triggerWakePulse()
        wakeWordEngine.pause()
        JarvisStateHolder.setWakeWordListening(false)
        JarvisStateHolder.setAssistantState(AssistantState.ACTIVATING, "Online — listening…")
        ActivationSoundPlayer.playWakeChime()

        // Surface UI smoothly when woken hands-free
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(JarvisOverlayService.EXTRA_AUTO_LISTEN, true)
            putExtra(JarvisOverlayService.EXTRA_FROM_OVERLAY, true)
        }
        runCatching { startActivity(intent) }

        appScope.launch {
            delay(380L)
            startVoiceListening(playChime = false)
        }
    }

    fun triggerAnimatedActivation(greetOnly: Boolean = false) {
        JarvisStateHolder.triggerWakePulse()
        ActivationSoundPlayer.playWakeChime()
        JarvisStateHolder.setAssistantState(AssistantState.ACTIVATING, "Systems online")
        wakeWordEngine.pause()
        JarvisStateHolder.setWakeWordListening(false)

        appScope.launch {
            delay(350L)
            if (greetOnly) {
                textToSpeech.speak(JarvisPrompts.timeAwareGreeting())
            } else {
                startVoiceListening(playChime = false)
            }
        }
    }

    fun toggleListening() {
        when (JarvisStateHolder.assistantState.value) {
            AssistantState.LISTENING -> {
                speechRecognizer.stopListening()
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                resumeWakeWordIfEligible()
            }
            AssistantState.SPEAKING -> {
                // Allow interrupting JARVIS mid-sentence to speak immediately
                suppressAutoListenOnce = true
                textToSpeech.stop()
                startVoiceListening(playChime = true)
            }
            else -> startVoiceListening(playChime = true)
        }
    }

    fun startVoiceListening(playChime: Boolean = false) {
        if (!PermissionHelper.hasMicrophonePermission(this)) {
            JarvisStateHolder.setError("Microphone permission required. Tap Grant in Settings > Privacy.")
            return
        }
        suppressAutoListenOnce = false
        textToSpeech.stop()
        wakeWordEngine.pause()
        JarvisStateHolder.setWakeWordListening(false)
        if (playChime) ActivationSoundPlayer.playListenTick()
        JarvisStateHolder.setAssistantState(AssistantState.LISTENING, "Listening…")
        val lang = if (JarvisStateHolder.settings.value.preferBritishEnglish) "en-GB" else "en-US"
        speechRecognizer.startListening(lang)
    }

    fun stopSpeaking() {
        suppressAutoListenOnce = true
        textToSpeech.stop()
        JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
        resumeWakeWordIfEligible()
    }

    fun handleUserInput(rawText: String, speakResponse: Boolean = true) {
        val text = rawText.trim()
        if (text.isBlank()) return

        suppressAutoListenOnce = false
        textToSpeech.stop()
        wakeWordEngine.pause()
        JarvisStateHolder.setWakeWordListening(false)
        JarvisStateHolder.setAssistantState(AssistantState.PROCESSING, "Processing…")

        appScope.launch {
            val settings = settingsRepository.current()
            val conversationId = memoryRepository.ensureDefaultConversation()

            // Persist user turn
            memoryRepository.addMessage(conversationId, role = "user", content = text)

            // Capture explicit memory facts locally (zero API cost)
            if (settings.memoryEnabled) {
                memoryRepository.captureMemoriesFromUserMessage(text)
            }

            // 1. Check legitimate local Android device actions first
            val command = DeviceCommandParser.parse(text)
            if (command != null) {
                val execution = deviceActionExecutor.execute(command)
                if (execution.handled) {
                    memoryRepository.addMessage(
                        conversationId = conversationId,
                        role = "assistant",
                        content = execution.reply,
                        modelUsed = "android/system-action"
                    )
                    JarvisStateHolder.setActiveModel("system-action")
                    if (speakResponse) {
                        textToSpeech.speak(execution.reply)
                    } else {
                        JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                        resumeWakeWordIfEligible()
                    }
                    return@launch
                }
            }

            // 2. Query OpenRouter free-model fallback or Local Offline AI Engine
            val reply = aiCoordinator.generateReply(
                userMessage = text,
                conversationId = conversationId,
                settings = settings,
                isOnline = networkMonitor.checkCurrentConnectivity()
            )

            memoryRepository.addMessage(
                conversationId = conversationId,
                role = "assistant",
                content = reply.text,
                modelUsed = reply.modelUsed
            )
            JarvisStateHolder.setActiveModel(reply.modelUsed)

            if (speakResponse) {
                textToSpeech.speak(reply.text)
            } else {
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                resumeWakeWordIfEligible()
            }
        }
    }

    fun readClipboardAndSpeak() {
        val result = deviceActionExecutor.readClipboard()
        appScope.launch {
            val convId = memoryRepository.ensureDefaultConversation()
            memoryRepository.addMessage(convId, role = "user", content = "Read my clipboard")
            memoryRepository.addMessage(convId, role = "assistant", content = result.reply, modelUsed = "android/clipboard")
            textToSpeech.speak(result.reply)
        }
    }

    fun refreshFreeModels() {
        appScope.launch {
            modelFallbackManager.refreshFreeModels(keyStore.getApiKey().ifBlank { null })
        }
    }

    fun resumeWakeWordIfEligible() {
        val settings = JarvisStateHolder.settings.value
        if (settings.wakeWordEnabled &&
            PermissionHelper.hasMicrophonePermission(this) &&
            JarvisStateHolder.assistantState.value == AssistantState.IDLE
        ) {
            wakeWordEngine.resume()
            JarvisStateHolder.setWakeWordListening(true)
        }
    }

    fun syncOverlayService() {
        val settings = JarvisStateHolder.settings.value
        if (settings.floatingBubbleEnabled && PermissionHelper.hasOverlayPermission(this)) {
            OverlayServiceController.start(this)
        } else {
            OverlayServiceController.stop(this)
        }
    }

    override fun onTerminate() {
        wakeWordEngine.release()
        speechRecognizer.release()
        textToSpeech.release()
        networkMonitor.stop()
        super.onTerminate()
    }

    companion object {
        private const val TAG = "JarvisApp"
        lateinit var instance: JarvisApplication
            private set
    }
}
