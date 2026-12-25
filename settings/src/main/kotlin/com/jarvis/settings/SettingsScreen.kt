package com.jarvis.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.DeviceAiCapability
import com.jarvis.ai.ManagedModel
import com.jarvis.ai.ModelHealthStatus
import com.jarvis.animations.FloatingBubbleVisual
import com.jarvis.core.AccentPalette
import com.jarvis.core.AccentTheme
import com.jarvis.core.AssistantState
import com.jarvis.core.JarvisSettings
import com.jarvis.voice.VoiceOption
import java.util.Locale

data class PermissionStatuses(
    val microphone: Boolean,
    val overlay: Boolean,
    val notifications: Boolean,
    val accessibility: Boolean,
    val notificationListener: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: JarvisSettings,
    palette: AccentPalette,
    maskedApiKey: String,
    hasApiKey: Boolean,
    models: List<ManagedModel>,
    activeModelId: String?,
    isRefreshingModels: Boolean,
    modelDiscoveryError: String?,
    deviceCapability: DeviceAiCapability,
    voices: List<VoiceOption>,
    memoryCount: Int,
    permissions: PermissionStatuses,
    onBack: () -> Unit,
    onUpdateSettings: ((JarvisSettings) -> JarvisSettings) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onTestConnection: suspend () -> String,
    onRefreshModels: () -> Unit,
    onToggleModelEnabled: (String, Boolean) -> Unit,
    onMoveModelPriority: (String, Int) -> Unit,
    onResetCooldowns: () -> Unit,
    onTestVoice: () -> Unit,
    onOpenMemoryManager: () -> Unit,
    onClearHistory: () -> Unit,
    onClearAllData: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestNotificationListener: () -> Unit,
    logFileSizeLabel: String,
    onReadLogs: () -> String,
    onSaveLogsToDownloads: () -> String,
    onShareLogFile: () -> Unit,
    onClearLogs: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var apiKeyInput by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var apiStatusMsg by remember { mutableStateOf<String?>(null) }
    var isTestingConnection by remember { mutableStateOf(false) }
    var voiceMenuExpanded by remember { mutableStateOf(false) }
    var showFreeOnlyWarning by remember { mutableStateOf(false) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var showAllModels by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var logPreviewText by remember { mutableStateOf("") }
    var logStatusMsg by remember { mutableStateOf<String?>(null) }
    var currentLogSize by remember(logFileSizeLabel) { mutableStateOf(logFileSizeLabel) }

    val customColorChoices = listOf(
        0xFF00E5FFL, 0xFF00BFA5L, 0xFF2979FFL, 0xFF651FFFL,
        0xFFFF4081L, 0xFFFFAB00L, 0xFF76FF03L
    )

    Scaffold(
        containerColor = palette.deep,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = palette.deep,
                    titleContentColor = palette.textPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = palette.primary
                        )
                    }
                },
                title = {
                    Column {
                        Text("C.Y.R.U.S. Systems", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text(
                            "Configuration & Diagnostics",
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. GENERAL
            item {
                SectionCard("GENERAL", Icons.Default.Tune, palette) {
                    ToggleRow(
                        title = "Floating Arc Reactor Bubble",
                        subtitle = "Keep C.Y.R.U.S. accessible above other apps",
                        checked = settings.floatingBubbleEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(floatingBubbleEnabled = enabled) } }
                    )
                    ToggleRow(
                        title = "Hey Cyrus Wake Word (Optional)",
                        subtitle = "Off by default for stability • Uses local sherpa-onnx KWS + mic foreground notice",
                        checked = settings.wakeWordEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(wakeWordEnabled = enabled) } }
                    )
                    ToggleRow(
                        title = "Screen-Edge Listening Glow",
                        subtitle = "Paused in v1.1.1 stability mode to prevent crashes & lag",
                        checked = settings.listeningAnimationEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(listeningAnimationEnabled = enabled) } }
                    )
                    ToggleRow(
                        title = "Start on Boot",
                        subtitle = "Restore the floating bubble after device restarts",
                        checked = settings.startOnBoot,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(startOnBoot = enabled) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FloatingBubbleVisual(
                            state = AssistantState.IDLE,
                            audioLevel = 0.2f,
                            wakeWordActive = settings.wakeWordEnabled,
                            palette = palette,
                            opacity = settings.bubbleOpacity,
                            modifier = Modifier.size(settings.bubbleSizeDp.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            SliderRow(
                                label = "Bubble Size",
                                valueLabel = "${settings.bubbleSizeDp.toInt()} dp",
                                value = settings.bubbleSizeDp,
                                valueRange = 48f..88f,
                                palette = palette,
                                onValueChange = { v -> onUpdateSettings { it.copy(bubbleSizeDp = v) } }
                            )
                            SliderRow(
                                label = "Bubble Opacity",
                                valueLabel = "${(settings.bubbleOpacity * 100).toInt()}%",
                                value = settings.bubbleOpacity,
                                valueRange = 0.4f..1.0f,
                                palette = palette,
                                onValueChange = { v -> onUpdateSettings { it.copy(bubbleOpacity = v) } }
                            )
                        }
                    }
                }
            }

            // 2. AI ENGINE
            item {
                SectionCard("AI ENGINE — OPENROUTER", Icons.Default.Key, palette) {
                    Text(
                        if (hasApiKey) "Stored securely in Android Keystore: $maskedApiKey"
                        else "No key configured. Get a free key at openrouter.ai/keys",
                        fontSize = 12.sp,
                        color = if (hasApiKey) palette.success else palette.warning
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("OpenRouter API Key") },
                        placeholder = { Text("sk-or-v1-…", color = palette.textSecondary) },
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle visibility",
                                    tint = palette.textSecondary
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.primary,
                            unfocusedBorderColor = palette.primary.copy(alpha = 0.3f),
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            focusedLabelColor = palette.primary
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (apiKeyInput.isNotBlank()) {
                                    onSaveApiKey(apiKeyInput.trim())
                                    apiKeyInput = ""
                                    apiStatusMsg = "API key encrypted & saved. Refreshing free models…"
                                    onRefreshModels()
                                }
                            },
                            enabled = apiKeyInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.deep)
                        ) { Text("Save Key") }

                        OutlinedButton(
                            onClick = {
                                if (!isTestingConnection) {
                                    isTestingConnection = true
                                    apiStatusMsg = "Testing OpenRouter connection…"
                                    scope.launch {
                                        apiStatusMsg = onTestConnection()
                                        isTestingConnection = false
                                    }
                                }
                            },
                            enabled = !isTestingConnection,
                            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.5f))
                        ) {
                            Text(if (isTestingConnection) "Testing…" else "Test", color = palette.primary)
                        }

                        if (hasApiKey) {
                            OutlinedButton(
                                onClick = {
                                    onClearApiKey()
                                    apiStatusMsg = "Stored API key removed."
                                },
                                border = BorderStroke(1.dp, palette.error.copy(alpha = 0.5f))
                            ) { Text("Remove", color = palette.error) }
                        }
                    }
                    apiStatusMsg?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, fontSize = 11.sp, color = palette.glow)
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = palette.primary.copy(alpha = 0.14f)
                    )

                    ToggleRow(
                        title = "Free Models Only (Safety Guard)",
                        subtitle = "Strictly blocks any paid OpenRouter model unless verified \$0",
                        checked = settings.freeModelsOnly,
                        palette = palette,
                        onCheckedChange = { enabled ->
                            if (!enabled) showFreeOnlyWarning = true
                            else onUpdateSettings { it.copy(freeModelsOnly = true) }
                        }
                    )
                    ToggleRow(
                        title = "Automatic Model Fallback",
                        subtitle = "Switch models automatically on HTTP 429, quota, or timeout",
                        checked = settings.autoFallbackEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(autoFallbackEnabled = enabled) } }
                    )
                    ToggleRow(
                        title = "Offline Local AI Mode",
                        subtitle = "Bypass cloud and use local commands, math & saved memory",
                        checked = settings.offlineAiMode,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(offlineAiMode = enabled) } }
                    )

                    // Hardware report for local LLM
                    Surface(
                        color = palette.deep.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                "Local Device Capability • ${String.format(Locale.US, "%.1f", deviceCapability.totalRamGb)} GB RAM • ${deviceCapability.cpuCores} cores • ${String.format(Locale.US, "%.1f", deviceCapability.freeStorageGb)} GB free",
                                fontSize = 11.sp,
                                color = palette.glow,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(deviceCapability.recommendation, fontSize = 11.sp, color = palette.textSecondary)
                        }
                    }

                    // Active model & refresh bar
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Model Priority (${models.count { it.enabled }} active)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = palette.textPrimary)
                            Text(
                                "Active: ${activeModelId?.substringAfterLast('/') ?: "Auto"}",
                                fontSize = 11.sp,
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isRefreshingModels) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = palette.primary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            IconButton(onClick = onRefreshModels) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh free models", tint = palette.primary)
                            }
                        }
                        TextButton(onClick = onResetCooldowns) {
                            Text("Reset", fontSize = 11.sp, color = palette.textSecondary)
                        }
                    }

                    modelDiscoveryError?.let {
                        Text(it, fontSize = 11.sp, color = palette.warning, modifier = Modifier.padding(bottom = 4.dp))
                    }

                    val displayedModels = if (showAllModels) models else models.take(6)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        displayedModels.forEachIndexed { idx, model ->
                            ModelPriorityRow(
                                model = model,
                                isActive = model.id == activeModelId,
                                canMoveUp = idx > 0,
                                canMoveDown = idx < models.lastIndex,
                                palette = palette,
                                onToggle = { onToggleModelEnabled(model.id, it) },
                                onMoveUp = { onMoveModelPriority(model.id, -1) },
                                onMoveDown = { onMoveModelPriority(model.id, +1) }
                            )
                        }
                    }
                    if (models.size > 6) {
                        TextButton(onClick = { showAllModels = !showAllModels }) {
                            Text(
                                if (showAllModels) "Show fewer models" else "Show all ${models.size} free models",
                                color = palette.primary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 3. VOICE
            item {
                SectionCard("VOICE & SPEECH", Icons.Default.GraphicEq, palette) {
                    ToggleRow(
                        title = "Prefer British English Voice",
                        subtitle = "Selects UK English TTS voice when available",
                        checked = settings.preferBritishEnglish,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(preferBritishEnglish = enabled) } }
                    )
                    ToggleRow(
                        title = "Auto-Listen After Speaking",
                        subtitle = "Hands-free follow-up conversation loop",
                        checked = settings.autoListenAfterReply,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(autoListenAfterReply = enabled) } }
                    )

                    Spacer(Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { voiceMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = voices.firstOrNull { it.name == settings.preferredVoiceName }?.displayLabel
                                    ?: "Voice: System Default / Auto UK",
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        DropdownMenu(
                            expanded = voiceMenuExpanded,
                            onDismissRequest = { voiceMenuExpanded = false },
                            modifier = Modifier.background(palette.surfaceElevated)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Auto (British English preferred)", color = palette.textPrimary) },
                                onClick = {
                                    onUpdateSettings { it.copy(preferredVoiceName = "") }
                                    voiceMenuExpanded = false
                                }
                            )
                            voices.take(20).forEach { voice ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            voice.displayLabel,
                                            color = if (voice.isBritish) palette.glow else palette.textPrimary,
                                            fontSize = 13.sp
                                        )
                                    },
                                    onClick = {
                                        onUpdateSettings { it.copy(preferredVoiceName = voice.name) }
                                        voiceMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    SliderRow(
                        label = "Speech Speed",
                        valueLabel = String.format(Locale.US, "%.2fx", settings.speechRate),
                        value = settings.speechRate,
                        valueRange = 0.7f..1.5f,
                        palette = palette,
                        onValueChange = { v -> onUpdateSettings { it.copy(speechRate = v) } }
                    )
                    SliderRow(
                        label = "Speech Pitch",
                        valueLabel = String.format(Locale.US, "%.2f", settings.speechPitch),
                        value = settings.speechPitch,
                        valueRange = 0.7f..1.3f,
                        palette = palette,
                        onValueChange = { v -> onUpdateSettings { it.copy(speechPitch = v) } }
                    )
                    SliderRow(
                        label = "Wake-Word Sensitivity",
                        valueLabel = "${(settings.wakeWordSensitivity * 100).toInt()}%",
                        value = settings.wakeWordSensitivity,
                        valueRange = 0.1f..0.9f,
                        palette = palette,
                        onValueChange = { v -> onUpdateSettings { it.copy(wakeWordSensitivity = v) } }
                    )
                    TextButton(onClick = onTestVoice) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("Test Cyrus Voice", color = palette.primary)
                    }
                }
            }

            // 4. MEMORY
            item {
                SectionCard("MEMORY SYSTEM", Icons.Default.Memory, palette) {
                    ToggleRow(
                        title = "Persistent Memory",
                        subtitle = "Store useful facts & preferences locally in Room SQLite",
                        checked = settings.memoryEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(memoryEnabled = enabled) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenMemoryManager,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.deep),
                            modifier = Modifier.weight(1f)
                        ) { Text("Manage ($memoryCount)") }
                        OutlinedButton(
                            onClick = onClearHistory,
                            border = BorderStroke(1.dp, palette.warning.copy(alpha = 0.5f)),
                            modifier = Modifier.weight(1f)
                        ) { Text("Clear Chat", color = palette.warning) }
                    }
                }
            }

            // 5. APPEARANCE
            item {
                SectionCard("APPEARANCE", Icons.Default.Palette, palette) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AccentTheme.entries.forEach { theme ->
                            val selected = settings.accentTheme == theme
                            val swatch = if (theme == AccentTheme.CUSTOM) Color(settings.customAccentArgb) else Color(theme.primaryHex)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) swatch.copy(alpha = 0.16f) else palette.deep.copy(alpha = 0.5f))
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) swatch else swatch.copy(alpha = 0.25f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onUpdateSettings { it.copy(accentTheme = theme) } }
                                    .padding(vertical = 10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    theme.displayName.substringBefore(' '),
                                    fontSize = 11.sp,
                                    color = palette.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (settings.accentTheme == AccentTheme.CUSTOM) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            customColorChoices.forEach { hex ->
                                val selected = settings.customAccentArgb == hex
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color(hex))
                                        .border(
                                            width = if (selected) 2.5.dp else 0.dp,
                                            color = Color.White,
                                            shape = CircleShape
                                        )
                                        .clickable { onUpdateSettings { it.copy(customAccentArgb = hex) } }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    SliderRow(
                        label = "Animation Intensity",
                        valueLabel = "${(settings.animationIntensity * 100).toInt()}%",
                        value = settings.animationIntensity,
                        valueRange = 0.3f..1.2f,
                        palette = palette,
                        onValueChange = { v -> onUpdateSettings { it.copy(animationIntensity = v) } }
                    )
                }
            }

            // 6. PRIVACY & PERMISSIONS
            item {
                SectionCard("PRIVACY & PERMISSIONS", Icons.Default.Security, palette) {
                    PermissionRow("Microphone", "Voice input & offline 'Hey Cyrus' wake word", permissions.microphone, palette, onRequestMicrophone)
                    PermissionRow("Display Over Other Apps", "Floating bubble & edge listening glow", permissions.overlay, palette, onRequestOverlay)
                    PermissionRow("Notifications", "Shows clear indicator when microphone is active", permissions.notifications, palette, onRequestNotifications)
                    PermissionRow("Notification Access (WhatsApp & Instagram)", "Lets C.Y.R.U.S. read incoming messages and reply only when you ask", permissions.notificationListener, palette, onRequestNotificationListener)
                    PermissionRow("Accessibility (Optional)", "Global actions only (Home, Back, Screenshot). Never reads screen data.", permissions.accessibility, palette, onRequestAccessibility)

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = palette.primary.copy(alpha = 0.14f)
                    )
                    ToggleRow(
                        title = "Read WhatsApp & Instagram Messages",
                        subtitle = "Keep recent messages locally in RAM (never sent to OpenRouter)",
                        checked = settings.messageNotificationsEnabled,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(messageNotificationsEnabled = enabled) } }
                    )
                    ToggleRow(
                        title = "Confirm Before Sending Replies",
                        subtitle = "C.Y.R.U.S. asks \"Say confirm to send, or cancel\" before replying",
                        checked = settings.confirmBeforeSendingReply,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(confirmBeforeSendingReply = enabled) } }
                    )
                    ToggleRow(
                        title = "Announce New Messages Aloud",
                        subtitle = "Quietly announce sender name when idle",
                        checked = settings.announceIncomingMessages,
                        palette = palette,
                        onCheckedChange = { enabled -> onUpdateSettings { it.copy(announceIncomingMessages = enabled) } }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = palette.primary.copy(alpha = 0.14f)
                    )
                    OutlinedButton(
                        onClick = { showClearAllDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, palette.error.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = null, tint = palette.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Clear All Local Data & API Key", color = palette.error)
                    }
                }
            }

            // 7. DIAGNOSTICS & LOGS
            item {
                SectionCard("DIAGNOSTICS & LOGS", Icons.Default.Tune, palette) {
                    Text(
                        "Local log file: $currentLogSize • API keys are automatically redacted. Never uploaded anywhere.",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                logPreviewText = onReadLogs().ifBlank { "No log entries recorded yet." }
                                showLogsDialog = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.deep),
                            modifier = Modifier.weight(1f)
                        ) { Text("View Logs", fontSize = 12.sp) }

                        OutlinedButton(
                            onClick = onShareLogFile,
                            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.5f)),
                            modifier = Modifier.weight(1f)
                        ) { Text("Share File", fontSize = 12.sp, color = palette.primary) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                logStatusMsg = onSaveLogsToDownloads()
                            },
                            border = BorderStroke(1.dp, palette.glow.copy(alpha = 0.5f)),
                            modifier = Modifier.weight(1f)
                        ) { Text("Save to Downloads", fontSize = 11.sp, color = palette.glow, maxLines = 1) }

                        OutlinedButton(
                            onClick = {
                                onClearLogs()
                                currentLogSize = "0 B"
                                logStatusMsg = "Local log file cleared."
                            },
                            border = BorderStroke(1.dp, palette.warning.copy(alpha = 0.5f))
                        ) { Text("Clear", fontSize = 11.sp, color = palette.warning) }
                    }
                    logStatusMsg?.let { status ->
                        Spacer(Modifier.height(6.dp))
                        Text(status, fontSize = 11.sp, color = palette.glow)
                    }
                }
            }

            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    if (showLogsDialog) {
        val context = androidx.compose.ui.platform.LocalContext.current
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("C.Y.R.U.S. Local Logs ($currentLogSize)", color = palette.textPrimary, fontSize = 16.sp) },
            text = {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .background(palette.deep, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    item {
                        Text(
                            logPreviewText,
                            color = palette.textPrimary,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("C.Y.R.U.S. Logs", logPreviewText))
                        android.widget.Toast.makeText(context, "Logs copied", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.deep)
                ) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { showLogsDialog = false }) {
                    Text("Close", color = palette.textSecondary)
                }
            }
        )
    }

    if (showFreeOnlyWarning) {
        AlertDialog(
            onDismissRequest = { showFreeOnlyWarning = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Disable Free-Only Guard?", color = palette.warning) },
            text = {
                Text(
                    "Allowing non-free OpenRouter models may incur charges on your OpenRouter account if you have credits. Keep this enabled to guarantee \$0 usage.",
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateSettings { it.copy(freeModelsOnly = false) }
                        showFreeOnlyWarning = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.warning, contentColor = palette.deep)
                ) { Text("Allow Anyway") }
            },
            dismissButton = {
                TextButton(onClick = { showFreeOnlyWarning = false }) {
                    Text("Keep Free Only", color = palette.primary)
                }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Reset all C.Y.R.U.S. data?", color = palette.error) },
            text = {
                Text(
                    "This wipes conversation history, saved memories, preferences, and your encrypted OpenRouter API key.",
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllData()
                        showClearAllDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error)
                ) { Text("Erase Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    palette: AccentPalette,
    content: @Composable () -> Unit
) {
    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.22f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    color = palette.primary
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    palette: AccentPalette,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.deep,
                checkedTrackColor = palette.primary,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.deep
            )
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    palette: AccentPalette,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = palette.textPrimary)
            Text(valueLabel, fontSize = 12.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = palette.glow,
                activeTrackColor = palette.primary,
                inactiveTrackColor = palette.primary.copy(alpha = 0.2f)
            )
        )
    }
}

@Composable
private fun ModelPriorityRow(
    model: ManagedModel,
    isActive: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    palette: AccentPalette,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val badgeColor = when (model.status) {
        ModelHealthStatus.AVAILABLE -> palette.success
        ModelHealthStatus.RATE_LIMITED -> palette.warning
        ModelHealthStatus.QUOTA_EXHAUSTED, ModelHealthStatus.UNAVAILABLE -> palette.error
        ModelHealthStatus.UNKNOWN -> palette.textSecondary
    }
    Surface(
        color = if (isActive) palette.primary.copy(alpha = 0.12f) else palette.deep.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (isActive) palette.primary.copy(alpha = 0.6f) else palette.primary.copy(alpha = 0.14f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    model.displayName,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (model.isInCooldown()) "${model.status.label} (${model.cooldownRemainingSeconds()}s)" else model.status.label,
                        fontSize = 10.sp,
                        color = badgeColor
                    )
                    if (model.isVerifiedFree) {
                        Text(" • \$0 verified", fontSize = 10.sp, color = palette.glow)
                    }
                    if (model.lastLatencyMs > 0) {
                        Text(" • ${model.lastLatencyMs}ms", fontSize = 10.sp, color = palette.textSecondary)
                    }
                }
            }
            IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "Priority up", tint = if (canMoveUp) palette.primary else palette.textSecondary.copy(alpha = 0.25f), modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "Priority down", tint = if (canMoveDown) palette.primary else palette.textSecondary.copy(alpha = 0.25f), modifier = Modifier.size(16.dp))
            }
            Switch(
                checked = model.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedTrackColor = palette.primary, checkedThumbColor = palette.deep)
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    palette: AccentPalette,
    onGrant: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
    ) {
        Icon(
            if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) palette.success else palette.warning,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = palette.textSecondary, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = onGrant,
            border = BorderStroke(1.dp, if (granted) palette.success.copy(alpha = 0.4f) else palette.primary)
        ) {
            Text(if (granted) "Manage" else "Grant", fontSize = 11.sp, color = if (granted) palette.success else palette.primary)
        }
    }
}
