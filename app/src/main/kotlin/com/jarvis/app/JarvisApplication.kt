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
import com.jarvis.core.CrashReporter
import com.jarvis.core.JarvisCommand
import com.jarvis.core.JarvisLogger
import com.jarvis.core.JarvisPrompts
import com.jarvis.core.JarvisStateHolder
import com.jarvis.core.LocalLogStore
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
        // Start persistent sanitized local log file & crash logger first
        LocalLogStore.init(this, BuildConfig.VERSION_NAME)
        CrashReporter.install(this)
        instance = this

        settingsRepository = SettingsRepository(this)
        keyStore = SecureKeyStore(this)
        networkMonitor = NetworkMonitor(this).also { runCatching { it.start() } }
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
                // Intentionally disabled in stability mode to avoid redundant UI/overlay redraws.
            },
            onStatusError = { error ->
                JarvisLogger.w(TAG, "Wake word issue: $error")
                JarvisStateHolder.setWakeWordListening(false)
                JarvisStateHolder.setError(error)
            }
        )

        appScope.launch {
            try {
                // One-time migration disables wake word & edge glow for users upgrading from v1.1.0
                settingsRepository.applyStabilityDefaultsOnce()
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
            } catch (t: Throwable) {
                JarvisLogger.e(TAG, "Startup initialization error handled safely", t)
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
        var lastVoiceSignature: String? = null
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

                // Only update TTS when voice settings actually change
                val voiceSig = "${snap.settings.preferredVoiceName}|${snap.settings.preferBritishEnglish}|${snap.settings.speechRate}|${snap.settings.speechPitch}"
                if (voiceSig != lastVoiceSignature) {
                    lastVoiceSignature = voiceSig
                    textToSpeech.applyVoicePreferences(
                        voiceName = snap.settings.preferredVoiceName,
                        preferBritishEnglish = snap.settings.preferBritishEnglish,
                        rate = snap.settings.speechRate,
                        pitch = snap.settings.speechPitch
                    )
                }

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
                    runCatching { wakeWordEngine.start() }
                        .onSuccess { JarvisStateHolder.setWakeWordListening(true) }
                        .onFailure {
                            JarvisLogger.e(TAG, "Wake word start failed safely", it)
                            JarvisStateHolder.setWakeWordListening(false)
                        }
                } else if (!snap.settings.wakeWordEnabled && wakeWordEngine.isRunning.value) {
                    runCatching { wakeWordEngine.stop() }
                    JarvisStateHolder.setWakeWordListening(false)
                }

                // Sync foreground overlay service
                if (snap.settings.floatingBubbleEnabled && PermissionHelper.hasOverlayPermission(this@JarvisApplication)) {
                    if (!JarvisStateHolder.isOverlayServiceRunning.value) {
                        runCatching { OverlayServiceController.start(this@JarvisApplication) }
                    }
                }
            }
        }
    }

    private fun observeCommands() {
        appScope.launch {
            JarvisStateHolder.commands.collect { cmd ->
                when (cmd) {
                    JarvisCommand.ActivateFromBubble -> onOverlayOrbActivated(playChime = false)
                    JarvisCommand.ActivateFromWakeWord -> onWakeWordTriggered()
                    JarvisCommand.ToggleListening -> toggleListening()
                    JarvisCommand.StopSpeaking -> stopSpeaking()
                    JarvisCommand.MinimizeToBubble -> {
                        JarvisStateHolder.setUiVisible(false)
                        if (JarvisStateHolder.settings.value.floatingBubbleEnabled &&
                            PermissionHelper.hasOverlayPermission(this@JarvisApplication)
                        ) {
                            runCatching { OverlayServiceController.start(this@JarvisApplication) }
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
                runCatching { modelFallbackManager.recoverExpiredCooldowns() }
            }
        }
    }

    /**
     * Hands-free wake word flow (NEVER opens MainActivity!):
     *  1. Release AudioRecord cleanly via pauseAndAwait().
     *  2. Switch floating orb to PROCESSING state.
     *  3. Begin listening directly in background.
     */
    fun onWakeWordTriggered() {
        JarvisLogger.i(TAG, "Wake word detected — activating orb in background (no app launch)")
        onOverlayOrbActivated(playChime = false)
    }

    private fun onOverlayOrbActivated(playChime: Boolean) {
        if (activationJob?.isActive == true) return
        activationJob = appScope.launch {
            try {
                // If already speaking, interrupt speech cleanly
                if (JarvisStateHolder.assistantState.value == AssistantState.SPEAKING) {
                    suppressAutoListenOnce = true
                    runCatching { textToSpeech.stop() }
                }
                JarvisStateHolder.setAssistantState(AssistantState.PROCESSING, "Ready…")
                JarvisStateHolder.setWakeWordListening(false)
                if (playChime) runCatching { ActivationSoundPlayer.playWakeChime() }

                wakeWordEngine.pauseAndAwait(timeoutMs = 500L)
                // Small hardware settle prevents AudioRecord -> SpeechRecognizer collision crashes
                delay(180L)

                startVoiceListeningInternal()
            } catch (t: Throwable) {
                JarvisLogger.e(TAG, "Overlay activation error handled safely", t)
                JarvisStateHolder.setError("Could not start voice input: ${t.message ?: "error"}")
            }
        }
    }

    fun triggerAnimatedActivation(greetOnly: Boolean = false) {
        if (greetOnly) {
            JarvisStateHolder.setAssistantState(AssistantState.ACTIVATING, "Systems online")
            appScope.launch {
                runCatching {
                    wakeWordEngine.pauseAndAwait(timeoutMs = 450L)
                    textToSpeech.speak(JarvisPrompts.timeAwareGreeting())
                }
            }
        } else {
            onOverlayOrbActivated(playChime = false)
        }
    }

    fun toggleListening() {
        when (JarvisStateHolder.assistantState.value) {
            AssistantState.LISTENING -> {
                cancelWatchdog()
                runCatching { speechRecognizer.stopListening() }
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                resumeWakeWordIfEligible()
            }
            AssistantState.SPEAKING -> {
                suppressAutoListenOnce = true
                runCatching { textToSpeech.stop() }
                onOverlayOrbActivated(playChime = false)
            }
            else -> onOverlayOrbActivated(playChime = false)
        }
    }

    fun startVoiceListening(playChime: Boolean = false) {
        appScope.launch {
            try {
                if (!PermissionHelper.hasMicrophonePermission(this@JarvisApplication)) {
                    JarvisStateHolder.setError("Microphone permission required. Tap Grant in Settings > Privacy.")
                    return@launch
                }
                suppressAutoListenOnce = false
                runCatching { textToSpeech.stop() }
                wakeWordEngine.pauseAndAwait(timeoutMs = 450L)
                JarvisStateHolder.setWakeWordListening(false)
                if (playChime) runCatching { ActivationSoundPlayer.playListenTick() }
                delay(120L)
                startVoiceListeningInternal()
            } catch (t: Throwable) {
                JarvisLogger.e(TAG, "startVoiceListening failed safely", t)
                JarvisStateHolder.setError("Voice listening failed: ${t.message ?: "error"}")
            }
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
        runCatching { textToSpeech.stop() }
        JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
        resumeWakeWordIfEligible()
    }

    fun handleUserInput(rawText: String, speakResponse: Boolean = true) {
        val text = rawText.trim()
        if (text.isBlank()) return

        suppressAutoListenOnce = false
        runCatching { textToSpeech.stop() }
        wakeWordEngine.pause()
        JarvisStateHolder.setWakeWordListening(false)
        JarvisStateHolder.setAssistantState(AssistantState.PROCESSING, "Thinking…")
        armWatchdog(45_000L)

        appScope.launch {
            try {
                val settings = settingsRepository.current()
                val conversationId = memoryRepository.ensureDefaultConversation()

                // Persist user turn
                memoryRepository.addMessage(conversationId, role = "user", content = text)

                // Capture explicit memory facts locally (zero API cost)
                if (settings.memoryEnabled) {
                    runCatching { memoryRepository.captureMemoriesFromUserMessage(text) }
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
            } catch (t: Throwable) {
                cancelWatchdog()
                JarvisLogger.e(TAG, "handleUserInput failed safely", t)
                JarvisStateHolder.setError("Error processing request: ${t.message ?: t::class.java.simpleName}")
                JarvisStateHolder.setAssistantState(AssistantState.IDLE, "Standing by")
                resumeWakeWordIfEligible()
            }
        }
    }

    fun readClipboardAndSpeak() {
        val result = deviceActionExecutor.readClipboard()
        appScope.launch {
            runCatching {
                val convId = memoryRepository.ensureDefaultConversation()
                memoryRepository.addMessage(convId, role = "user", content = "Read my clipboard")
                memoryRepository.addMessage(convId, role = "assistant", content = result.reply, modelUsed = "android/clipboard")
                textToSpeech.speak(result.reply)
            }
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
