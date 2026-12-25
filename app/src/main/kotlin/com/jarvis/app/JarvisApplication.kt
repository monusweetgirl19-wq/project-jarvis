package com.jarvis.app

import android.app.Application
import com.jarvis.ai.ApiKeyCheckResult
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
import com.jarvis.core.JarvisStateHolder
import com.jarvis.core.NetworkMonitor
import com.jarvis.core.PermissionHelper
import com.jarvis.core.SecureKeyStore
import com.jarvis.core.SettingsRepository
import com.jarvis.deviceintegration.DeviceActionExecutor
import com.jarvis.deviceintegration.DeviceCommandParser
import com.jarvis.memory.JarvisDatabase
import com.jarvis.memory.MemoryRepository
import com.jarvis.overlay.OverlayServiceController
import com.jarvis.voice.JarvisSpeechRecognizer
import com.jarvis.voice.JarvisTextToSpeech
import com.jarvis.wakeword.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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

    // Tracks actual authenticated OpenRouter /api/v1/key result (null = not yet verified)
    private val keyValidState = MutableStateFlow<Boolean?>(null)

    @Volatile
    private var suppressAutoListenOnce = false
    @Volatile
    private var forceListenAfterSpeechOnce = false
    private var activationJob: Job? = null
    private var watchdogJob: Job? = null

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
                if (JarvisStateHolder.assistantState.value == AssistantState.LISTENING) {
                    JarvisStateHolder.setAudioLevel(level)
                }
            },
            onError = { message, isQuietNoSpeech ->
                cancelWatchdog()
                JarvisStateHolder.setPartialTranscript("")
                if (isQuietNoSpeech) {
                    JarvisStateHolder.setAssistantState(AssistantState.IDLE, message)
                    resumeWakeWordIfEligible()
                } else {
                    ActivationSoundPlayer.playErrorTone()
                    JarvisStateHolder.setError(message)
                    appScope.launch {
                        delay(2800)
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
                    armWatchdog(20_000L)
                }
            }
        )

        textToSpeech = JarvisTextToSpeech(
            context = this,
            onSpeakingStarted = {
                cancelWatchdog()
                JarvisStateHolder.setAssistantState(AssistantState.SPEAKING, "Speaking…")
            },
            onSpeakingFinished = {
                JarvisStateHolder.setAudioLevel(0f)
                val settings = JarvisStateHolder.settings.value
                val forceListen = forceListenAfterSpeechOnce
                forceListenAfterSpeechOnce = false
                val shouldAutoListen = (forceListen || (settings.autoListenAfterReply && JarvisStateHolder.isUiVisible.value)) &&
                    !suppressAutoListenOnce &&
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
                if (JarvisStateHolder.assistantState.value == AssistantState.SPEAKING) {
                    JarvisStateHolder.setAudioLevel(energy)
                }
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
            onMicLevel = {
                // Intentionally do NOT pump mic RMS into global StateFlow during IDLE
                // to prevent unnecessary overlay/UI redraws and battery drain.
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
            observeIncomingMessages()
            startCooldownRecoveryLoop()
            if (networkMonitor.isOnline.value) {
                val existingKey = keyStore.getApiKey()
                if (existingKey.isNotBlank()) {
                    verifyStoredKey(existingKey)
                }
                modelFallbackManager.refreshFreeModels(existingKey.ifBlank { null })
            }
        }
    }

    private fun observeIncomingMessages() {
        appScope.launch {
            com.jarvis.deviceintegration.MessageNotificationStore.newMessageEvents.collect { msg ->
                val settings = JarvisStateHolder.settings.value
                if (!settings.messageNotificationsEnabled || !settings.announceIncomingMessages) return@collect
                if (JarvisStateHolder.assistantState.value == AssistantState.IDLE) {
                    wakeWordEngine.pause()
                    JarvisStateHolder.setWakeWordListening(false)
                    textToSpeech.speak("New ${msg.app.label} message from ${msg.displaySender()}.")
                }
            }
        }
    }

    fun setKeyValidationState(isValid: Boolean?) {
        keyValidState.value = isValid
    }

    suspend fun verifyStoredKey(apiKey: String): ApiKeyCheckResult {
        val result = openRouterClient.validateApiKey(apiKey)
        when (result) {
            is ApiKeyCheckResult.Valid -> keyValidState.value = true
            is ApiKeyCheckResult.Invalid -> keyValidState.value = false
            is ApiKeyCheckResult.NetworkFailure -> {
                // Keep prior validation status during transient network issues
            }
        }
        return result
    }

    private fun observeSystemState() {
        appScope.launch {
            combine(
                settingsRepository.settingsFlow,
                networkMonitor.isOnline,
                keyStore.hasApiKey,
                modelFallbackManager.activeModelId,
                keyValidState
            ) { settings, online, hasKey, activeModel, keyValid ->
                SystemSnapshot(settings, online, hasKey, activeModel, keyValid)
            }.collect { snap ->
                JarvisStateHolder.updateSettingsSnapshot(snap.settings)

                // Sync TTS settings
                textToSpeech.applyVoicePreferences(
                    voiceName = snap.settings.preferredVoiceName,
                    preferBritishEnglish = snap.settings.preferBritishEnglish,
                    rate = snap.settings.speechRate,
                    pitch = snap.settings.speechPitch
                )

                // Sync wake word threshold
                wakeWordEngine.setThreshold(snap.settings.wakeWordThreshold())

                // Compute honest connection status pill (checks real key validation!)
                val status = when {
                    snap.settings.offlineAiMode -> ConnectionStatus.LOCAL_MODE
                    !snap.online -> ConnectionStatus.OFFLINE
                    !snap.hasKey -> ConnectionStatus.NO_API_KEY
                    snap.keyValid == false -> ConnectionStatus.NO_API_KEY
                    else -> ConnectionStatus.ONLINE
                }
                JarvisStateHolder.setConnectionStatus(status)

                val displayModel = when {
                    snap.settings.offlineAiMode || !snap.online || !snap.hasKey || snap.keyValid == false -> LocalAiEngine.MODEL_ID
                    !snap.activeModel.isNullOrBlank() -> snap.activeModel
                    else -> "openrouter/free"
                }
                JarvisStateHolder.setActiveModel(displayModel)

                // Sync wake word engine running state
                val state = JarvisStateHolder.assistantState.value
                val shouldRunWakeWord = snap.settings.wakeWordEnabled &&
                    PermissionHelper.hasMicrophonePermission(this@JarvisApplication) &&
                    state == AssistantState.IDLE
                if (shouldRunWakeWord && !wakeWordEngine.isRunning.value) {
                    wakeWordEngine.start()
                    JarvisStateHolder.setWakeWordListening(true)
                } else if (!snap.settings.wakeWordEnabled && wakeWordEngine.isRunning.value) {
                    wakeWordEngine.stop()
                    JarvisStateHolder.setWakeWordListening(false)
                }

                // Sync foreground overlay service
                if (snap.settings.floatingBubbleEnabled && PermissionHelper.hasOverlayPermission(this@JarvisApplication)) {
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
                    JarvisCommand.ActivateFromBubble -> onOverlayOrbActivated(playChime = true)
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

    /**
     * Hands-free wake word flow (NEVER opens MainActivity!):
     *  1. Release AudioRecord cleanly via pauseAndAwait().
     *  2. Switch floating orb to THINKING animation + subtle chime.
     *  3. Light up the screen edges (LISTENING) and capture speech directly in background.
     */
    fun onWakeWordTriggered() {
        JarvisLogger.i(TAG, "Wake word detected — activating orb in background (no app launch)")
        onOverlayOrbActivated(playChime = true)
    }

    private fun onOverlayOrbActivated(playChime: Boolean) {
        if (activationJob?.isActive == true) return
        activationJob = appScope.launch {
            // If already speaking, interrupt speech cleanly
            if (JarvisStateHolder.assistantState.value == AssistantState.SPEAKING) {
                suppressAutoListenOnce = true
                textToSpeech.stop()
            }
            // Show thinking animation on the orb first while releasing AudioRecord safely
            JarvisStateHolder.setAssistantState(AssistantState.PROCESSING, "Waking up…")
            JarvisStateHolder.setWakeWordListening(false)
            if (playChime) ActivationSoundPlayer.playWakeChime()

            wakeWordEngine.pauseAndAwait(timeoutMs = 500L)
            // Small hardware settle prevents AudioRecord -> SpeechRecognizer collision crashes
            delay(140L)

            // Light up screen edges & begin listening directly over current app
            JarvisStateHolder.triggerWakePulse()
            startVoiceListeningInternal()
        }
    }

    fun triggerAnimatedActivation(greetOnly: Boolean = false) {
        if (greetOnly) {
            JarvisStateHolder.triggerWakePulse()
            ActivationSoundPlayer.playWakeChime()
            JarvisStateHolder.setAssistantState(AssistantState.ACTIVATING, "Systems online")
            appScope.launch {
                wakeWordEngine.pauseAndAwait(timeoutMs = 450L)
                textToSpeech.speak(JarvisPrompts.timeAwareGreeting())
            }
        } else {
            onOverlayOrbActivated(playChime = true)
        }
    }

    fun toggleListening() {
        when (JarvisStateHolder.assistantState.value) {
            AssistantState.LISTENING -> {
                cancelWatchdog()
                speechRecognizer.stopListening()
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                resumeWakeWordIfEligible()
            }
            AssistantState.SPEAKING -> {
                suppressAutoListenOnce = true
                textToSpeech.stop()
                onOverlayOrbActivated(playChime = true)
            }
            else -> onOverlayOrbActivated(playChime = true)
        }
    }

    fun startVoiceListening(playChime: Boolean = false) {
        appScope.launch {
            if (!PermissionHelper.hasMicrophonePermission(this@JarvisApplication)) {
                JarvisStateHolder.setError("Microphone permission required. Tap Grant in Settings > Privacy.")
                return@launch
            }
            suppressAutoListenOnce = false
            textToSpeech.stop()
            wakeWordEngine.pauseAndAwait(timeoutMs = 450L)
            JarvisStateHolder.setWakeWordListening(false)
            if (playChime) ActivationSoundPlayer.playListenTick()
            delay(100L)
            startVoiceListeningInternal()
        }
    }

    private fun startVoiceListeningInternal() {
        if (!PermissionHelper.hasMicrophonePermission(this)) {
            JarvisStateHolder.setError("Microphone permission required. Tap Grant in Settings > Privacy.")
            return
        }
        JarvisStateHolder.setAssistantState(AssistantState.LISTENING, "Listening…")
        armWatchdog(20_000L)
        val lang = if (JarvisStateHolder.settings.value.preferBritishEnglish) "en-GB" else "en-US"
        speechRecognizer.startListening(lang)
    }

    fun stopSpeaking() {
        cancelWatchdog()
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
        JarvisStateHolder.setAssistantState(AssistantState.PROCESSING, "Thinking…")
        armWatchdog(45_000L)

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
                val execution = deviceActionExecutor.execute(
                    command = command,
                    confirmBeforeSendingReply = settings.confirmBeforeSendingReply
                )
                if (execution.handled) {
                    cancelWatchdog()
                    forceListenAfterSpeechOnce = execution.needsConfirmation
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
            if (reply.modelUsed == "auth-error") {
                keyValidState.value = false
            } else if (!reply.isOffline) {
                keyValidState.value = true
            }

            cancelWatchdog()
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
            val key = keyStore.getApiKey()
            if (key.isNotBlank()) verifyStoredKey(key)
            modelFallbackManager.refreshFreeModels(key.ifBlank { null })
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

    private fun armWatchdog(timeoutMs: Long) {
        watchdogJob?.cancel()
        watchdogJob = appScope.launch {
            delay(timeoutMs)
            val state = JarvisStateHolder.assistantState.value
            if (state == AssistantState.LISTENING || state == AssistantState.PROCESSING) {
                JarvisLogger.w(TAG, "Watchdog reset from stuck state=$state")
                speechRecognizer.cancel()
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Timed out — standing by")
                resumeWakeWordIfEligible()
            }
        }
    }

    private fun cancelWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    override fun onTerminate() {
        cancelWatchdog()
        wakeWordEngine.release()
        speechRecognizer.release()
        textToSpeech.release()
        networkMonitor.stop()
        super.onTerminate()
    }

    private data class SystemSnapshot(
        val settings: com.jarvis.core.JarvisSettings,
        val online: Boolean,
        val hasKey: Boolean,
        val activeModel: String?,
        val keyValid: Boolean?
    )

    companion object {
        private const val TAG = "JarvisApp"
        lateinit var instance: JarvisApplication
            private set
    }
}
