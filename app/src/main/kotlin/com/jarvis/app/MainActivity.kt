package com.jarvis.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.core.content.FileProvider
import com.jarvis.core.AccentPalette
import com.jarvis.core.CrashReporter
import com.jarvis.core.JarvisStateHolder
import com.jarvis.core.LocalLogStore
import com.jarvis.core.PermissionHelper
import com.jarvis.deviceintegration.JarvisAccessibilityService
import com.jarvis.memory.MemoryRepository
import com.jarvis.overlay.JarvisOverlayService
import com.jarvis.settings.MemoryManagerScreen
import com.jarvis.settings.PermissionStatuses
import com.jarvis.settings.SettingsScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val app: JarvisApplication
        get() = JarvisApplication.instance

    private val permissionRefreshTick = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleLaunchIntent(intent)

        setContent {
            val scope = rememberCoroutineScope()
            val navController = rememberNavController()
            val resumeTick by permissionRefreshTick

            val settings by JarvisStateHolder.settings.collectAsState()
            val palette = remember(settings.accentTheme, settings.customAccentArgb) {
                AccentPalette.from(settings.accentTheme, settings.customAccentArgb)
            }

            val assistantState by JarvisStateHolder.assistantState.collectAsState()
            val audioLevel by JarvisStateHolder.audioLevel.collectAsState()
            val partialTranscript by JarvisStateHolder.partialTranscript.collectAsState()
            val statusMessage by JarvisStateHolder.statusMessage.collectAsState()
            val errorMessage by JarvisStateHolder.errorMessage.collectAsState()
            val activeModelId by JarvisStateHolder.activeModelId.collectAsState()
            val connectionStatus by JarvisStateHolder.connectionStatus.collectAsState()
            val wakeWordActive by JarvisStateHolder.isWakeWordListening.collectAsState()
            val wakePulseKey by JarvisStateHolder.wakePulseSequence.collectAsState()
            val fallbackNotice by JarvisStateHolder.fallbackNotice.collectAsState()
            val hasApiKey by app.keyStore.hasApiKey.collectAsState()

            val messages by remember {
                app.memoryRepository.observeMessages(MemoryRepository.DEFAULT_CONVERSATION_ID)
            }.collectAsState(initial = emptyList())

            val memories by remember {
                app.memoryRepository.observeMemories()
            }.collectAsState(initial = emptyList())

            val models by app.modelFallbackManager.models.collectAsState()
            val activeRouterModel by app.modelFallbackManager.activeModelId.collectAsState()
            val isRefreshing by app.modelFallbackManager.isRefreshing.collectAsState()
            val discoveryError by app.modelFallbackManager.lastDiscoveryError.collectAsState()
            val voices by app.textToSpeech.availableVoices.collectAsState()

            val capability = remember { app.localAiEngine.inspectCapability() }
            var lastCrashReport by remember { mutableStateOf(CrashReporter.readLastCrash(this@MainActivity)) }

            var permissionState by remember { mutableStateOf(readPermissions()) }
            val refreshPermissions = {
                permissionState = readPermissions()
                app.syncOverlayService()
                app.resumeWakeWordIfEligible()
            }

            val micLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                refreshPermissions()
                if (!granted) {
                    Toast.makeText(this, "Microphone permission is needed for voice input.", Toast.LENGTH_SHORT).show()
                }
            }

            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) {
                refreshPermissions()
            }

            // Re-reads all permissions immediately whenever MainActivity resumes from system Settings
            LaunchedEffect(resumeTick) {
                refreshPermissions()
                lastCrashReport = CrashReporter.readLastCrash(this@MainActivity)
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = palette.primary,
                    secondary = palette.secondary,
                    background = palette.deep,
                    surface = palette.surface,
                    onBackground = palette.textPrimary,
                    onSurface = palette.textPrimary,
                    error = palette.error
                )
            ) {
                NavHost(navController = navController, startDestination = "main") {
                    composable("main") {
                        JarvisMainScreen(
                            assistantState = assistantState,
                            audioLevel = audioLevel,
                            partialTranscript = partialTranscript,
                            statusMessage = statusMessage,
                            errorMessage = errorMessage,
                            lastCrashReport = lastCrashReport,
                            activeModelId = activeModelId,
                            connectionStatus = connectionStatus,
                            wakeWordActive = wakeWordActive,
                            wakePulseKey = wakePulseKey,
                            fallbackNotice = fallbackNotice,
                            messages = messages,
                            hasApiKey = hasApiKey,
                            hasMicPermission = permissionState.microphone,
                            hasOverlayPermission = permissionState.overlay,
                            palette = palette,
                            animationIntensity = settings.animationIntensity,
                            onMicClick = {
                                if (!permissionState.microphone) {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    app.toggleListening()
                                }
                            },
                            onStopSpeaking = { app.stopSpeaking() },
                            onSendMessage = { app.handleUserInput(it, speakResponse = true) },
                            onReadClipboard = { app.readClipboardAndSpeak() },
                            onToggleFlashlight = {
                                val res = app.deviceActionExecutor.toggleFlashlight()
                                app.textToSpeech.speak(res.reply)
                            },
                            onShareTranscript = {
                                if (messages.isEmpty()) {
                                    Toast.makeText(this@MainActivity, "No conversation yet to share.", Toast.LENGTH_SHORT).show()
                                } else {
                                    val transcript = messages.joinToString("\n\n") { msg ->
                                        val speaker = if (msg.role == "user") "You" else "C.Y.R.U.S."
                                        "$speaker: ${msg.content}"
                                    }
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "C.Y.R.U.S. Conversation Transcript")
                                        putExtra(Intent.EXTRA_TEXT, transcript)
                                    }
                                    openActivitySafely(Intent.createChooser(shareIntent, "Export C.Y.R.U.S. Transcript"))
                                }
                            },
                            onMinimizeToBubble = {
                                if (!PermissionHelper.hasOverlayPermission(this@MainActivity)) {
                                    openActivitySafely(PermissionHelper.overlaySettingsIntent(this@MainActivity))
                                } else {
                                    app.syncOverlayService()
                                    moveTaskToBack(true)
                                }
                            },
                            onOpenSettings = {
                                permissionState = readPermissions()
                                navController.navigate("settings")
                            },
                            onDismissFallbackNotice = { JarvisStateHolder.postFallbackNotice(null) },
                            onDismissError = { JarvisStateHolder.clearError() },
                            onDismissCrashReport = {
                                CrashReporter.clearLastCrash(this@MainActivity)
                                lastCrashReport = null
                            },
                            onShareLogs = { shareLogFile() },
                            onSaveLogs = {
                                val msg = saveLogsToDownloads()
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                            }
                        )
                    }

                    composable("settings") {
                        SettingsScreen(
                            settings = settings,
                            palette = palette,
                            maskedApiKey = app.keyStore.getMaskedApiKey(),
                            hasApiKey = hasApiKey,
                            models = models,
                            activeModelId = activeRouterModel,
                            isRefreshingModels = isRefreshing,
                            modelDiscoveryError = discoveryError,
                            deviceCapability = capability,
                            voices = voices,
                            memoryCount = memories.size,
                            permissions = permissionState,
                            onBack = { navController.popBackStack() },
                            onUpdateSettings = { transform ->
                                scope.launch {
                                    runCatching {
                                        val prev = app.settingsRepository.current()
                                        app.settingsRepository.update(transform)
                                        val next = app.settingsRepository.current()
                                        if (prev.floatingBubbleEnabled != next.floatingBubbleEnabled) {
                                            app.syncOverlayService()
                                        }
                                    }
                                }
                            },
                            onSaveApiKey = { key ->
                                try {
                                    app.keyStore.saveApiKey(key)
                                    app.setKeyValidationState(null)
                                    val savedKey = app.keyStore.getApiKey()
                                    if (savedKey.isNotBlank()) {
                                        scope.launch { app.verifyStoredKey(savedKey) }
                                    }
                                } catch (t: Throwable) {
                                    Toast.makeText(this@MainActivity, t.message ?: "Keystore error", Toast.LENGTH_LONG).show()
                                }
                            },
                            onClearApiKey = {
                                app.keyStore.clearApiKey()
                                app.setKeyValidationState(null)
                            },
                            onTestConnection = {
                                val startMs = System.currentTimeMillis()
                                val key = app.keyStore.getApiKey()
                                if (key.isBlank()) {
                                    app.setKeyValidationState(false)
                                    "No API key saved yet. Paste your OpenRouter key and tap Save Key first."
                                } else {
                                    when (val keyCheck = app.verifyStoredKey(key)) {
                                        is com.jarvis.ai.ApiKeyCheckResult.Invalid ->
                                            "Key rejected (HTTP ${keyCheck.httpCode}): ${keyCheck.message}"
                                        is com.jarvis.ai.ApiKeyCheckResult.NetworkFailure ->
                                            "Network check failed: ${keyCheck.message}"
                                        is com.jarvis.ai.ApiKeyCheckResult.Valid -> {
                                            val res = app.modelFallbackManager.refreshFreeModels(key)
                                            val elapsed = System.currentTimeMillis() - startMs
                                            res.fold(
                                                onSuccess = { list ->
                                                    "Key verified (${elapsed}ms) • ${list.size} free chat models ready (top: ${list.firstOrNull()?.id ?: "none"})."
                                                },
                                                onFailure = { err ->
                                                    "Key is valid, but model refresh failed: ${err.message}"
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                            onRefreshModels = { app.refreshFreeModels() },
                            onToggleModelEnabled = { id, enabled ->
                                scope.launch { app.modelFallbackManager.setModelEnabled(id, enabled) }
                            },
                            onMoveModelPriority = { id, delta ->
                                scope.launch { app.modelFallbackManager.moveModelPriority(id, delta) }
                            },
                            onResetCooldowns = {
                                scope.launch { app.modelFallbackManager.resetCooldowns() }
                            },
                            onTestVoice = {
                                app.textToSpeech.speak("All systems operational. British voice calibration complete.")
                            },
                            onOpenMemoryManager = { navController.navigate("memory") },
                            onClearHistory = {
                                scope.launch {
                                    app.memoryRepository.clearConversationHistory()
                                    Toast.makeText(this@MainActivity, "Conversation history cleared", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onClearAllData = {
                                scope.launch {
                                    app.memoryRepository.clearAllData()
                                    app.settingsRepository.clearAll()
                                    app.keyStore.clearApiKey()
                                    Toast.makeText(this@MainActivity, "All local data cleared", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onRequestMicrophone = {
                                if (permissionState.microphone) {
                                    openActivitySafely(PermissionHelper.appDetailsSettingsIntent(this@MainActivity))
                                } else {
                                    runCatching { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                                }
                            },
                            onRequestOverlay = {
                                openActivitySafely(PermissionHelper.overlaySettingsIntent(this@MainActivity))
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissionState.notifications) {
                                    runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                                } else {
                                    openActivitySafely(PermissionHelper.appDetailsSettingsIntent(this@MainActivity))
                                }
                            },
                            onRequestAccessibility = {
                                openActivitySafely(PermissionHelper.accessibilitySettingsIntent())
                            },
                            onRequestNotificationListener = {
                                openActivitySafely(PermissionHelper.notificationListenerSettingsIntent())
                            },
                            logFileSizeLabel = LocalLogStore.getFileSizeLabel(this@MainActivity),
                            onReadLogs = { LocalLogStore.readLogs(this@MainActivity) },
                            onSaveLogsToDownloads = { saveLogsToDownloads() },
                            onShareLogFile = { shareLogFile() },
                            onClearLogs = {
                                LocalLogStore.clear(this@MainActivity)
                                CrashReporter.clearLastCrash(this@MainActivity)
                                lastCrashReport = null
                            }
                        )
                    }

                    composable("memory") {
                        MemoryManagerScreen(
                            memories = memories,
                            palette = palette,
                            onBack = { navController.popBackStack() },
                            onAddMemory = { content, category, pinned ->
                                scope.launch {
                                    app.memoryRepository.saveMemory(content, category, importance = 4, pinned = pinned)
                                }
                            },
                            onUpdateMemory = { memory ->
                                scope.launch { app.memoryRepository.updateMemory(memory) }
                            },
                            onDeleteMemory = { memory ->
                                scope.launch { app.memoryRepository.deleteMemory(memory) }
                            },
                            onClearHistory = {
                                scope.launch { app.memoryRepository.clearConversationHistory() }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        JarvisStateHolder.setUiVisible(true)
        permissionRefreshTick.value = permissionRefreshTick.value + 1
        app.syncOverlayService()
    }

    override fun onPause() {
        super.onPause()
        JarvisStateHolder.setUiVisible(false)
        app.syncOverlayService()
        app.resumeWakeWordIfEligible()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val fromOverlay = intent.getBooleanExtra(JarvisOverlayService.EXTRA_FROM_OVERLAY, false)
        val autoListen = intent.getBooleanExtra(JarvisOverlayService.EXTRA_AUTO_LISTEN, false)
        if (fromOverlay) {
            JarvisStateHolder.triggerWakePulse()
            intent.removeExtra(JarvisOverlayService.EXTRA_FROM_OVERLAY)
        }
        if (autoListen) {
            intent.removeExtra(JarvisOverlayService.EXTRA_AUTO_LISTEN)
            app.startVoiceListening(playChime = false)
        }
    }

    private fun openActivitySafely(intent: Intent) {
        runCatching { startActivity(intent) }
            .onFailure {
                Toast.makeText(this, "Could not open that screen on this device.", Toast.LENGTH_SHORT).show()
            }
    }

    private fun saveLogsToDownloads(): String {
        return LocalLogStore.saveCopyToDownloads(this).fold(
            onSuccess = { location -> "Saved log file to $location" },
            onFailure = { err -> "Could not save log file: ${err.message ?: "error"}" }
        )
    }

    private fun shareLogFile() {
        runCatching {
            val file = LocalLogStore.getLogFile(this)
            if (!file.exists() || file.length() == 0L) {
                Toast.makeText(this, "No logs recorded yet.", Toast.LENGTH_SHORT).show()
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "C.Y.R.U.S. Diagnostic & Crash Logs")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            openActivitySafely(Intent.createChooser(intent, "Share C.Y.R.U.S. Log File"))
        }.onFailure {
            // Safe fallback: share latest log text directly
            val fallbackText = LocalLogStore.readLogs(this, maxChars = 20_000)
                .ifBlank { "No logs recorded yet." }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "C.Y.R.U.S. Diagnostic & Crash Logs")
                putExtra(Intent.EXTRA_TEXT, fallbackText)
            }
            openActivitySafely(Intent.createChooser(intent, "Share C.Y.R.U.S. Logs"))
        }
    }

    private fun readPermissions(): PermissionStatuses {
        return PermissionStatuses(
            microphone = PermissionHelper.hasMicrophonePermission(this),
            overlay = PermissionHelper.hasOverlayPermission(this),
            notifications = PermissionHelper.hasNotificationPermission(this),
            accessibility = PermissionHelper.isAccessibilityServiceEnabled(
                this,
                JarvisAccessibilityService::class.java.name
            ),
            notificationListener = PermissionHelper.isNotificationListenerEnabled(
                this,
                com.jarvis.deviceintegration.JarvisNotificationListenerService::class.java.name
            )
        )
    }
}
