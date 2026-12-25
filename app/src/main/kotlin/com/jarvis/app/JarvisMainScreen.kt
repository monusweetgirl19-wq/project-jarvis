package com.jarvis.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.animations.ArcReactorOrb
import com.jarvis.animations.AudioWaveformBar
import com.jarvis.animations.WakeUpParticleBurst
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState
import com.jarvis.core.ConnectionStatus
import com.jarvis.core.FallbackNotice
import com.jarvis.memory.MessageEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun JarvisMainScreen(
    assistantState: AssistantState,
    audioLevel: Float,
    partialTranscript: String,
    statusMessage: String,
    errorMessage: String?,
    lastCrashReport: String?,
    activeModelId: String,
    connectionStatus: ConnectionStatus,
    wakeWordActive: Boolean,
    wakePulseKey: Long,
    fallbackNotice: FallbackNotice?,
    messages: List<MessageEntity>,
    hasApiKey: Boolean,
    hasMicPermission: Boolean,
    hasOverlayPermission: Boolean,
    palette: AccentPalette,
    animationIntensity: Float,
    onMicClick: () -> Unit,
    onStopSpeaking: () -> Unit,
    onSendMessage: (String) -> Unit,
    onReadClipboard: () -> Unit,
    onToggleFlashlight: () -> Unit,
    onShareTranscript: () -> Unit,
    onMinimizeToBubble: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissFallbackNotice: () -> Unit,
    onDismissError: () -> Unit,
    onDismissCrashReport: () -> Unit,
    onShareLogs: () -> Unit,
    onSaveLogs: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var textInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val showScrollToBottom by remember {
        derivedStateOf {
            messages.size > 3 && listState.canScrollForward
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    val quickPrompts = remember {
        listOf(
            "What time is it?",
            "Open Settings",
            "What can you do?",
            "Calculate 128 * 24"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF030812),
                        palette.deep,
                        Color(0xFF050E1E)
                    )
                )
            )
    ) {
        // Full-screen holographic wake-up particle burst
        WakeUpParticleBurst(
            triggerKey = wakePulseKey,
            palette = palette,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top Futuristic HUD Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "C.Y.R.U.S.",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp
                        )
                        Spacer(Modifier.width(8.dp))
                        StatusPill(connectionStatus, palette)
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onOpenSettings() }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (wakeWordActive) palette.success else palette.primary.copy(alpha = 0.6f))
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = buildString {
                                append(activeModelId.substringAfterLast('/'))
                                if (wakeWordActive) append(" • Hey Cyrus ready")
                            },
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (messages.isNotEmpty()) {
                    IconButton(onClick = onShareTranscript) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "Export conversation transcript",
                            tint = palette.primary
                        )
                    }
                }
                IconButton(onClick = onMinimizeToBubble) {
                    Icon(
                        Icons.Default.Minimize,
                        contentDescription = "Minimize to floating bubble",
                        tint = palette.primary
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = palette.primary
                    )
                }
            }

            // Fallback model switch banner
            AnimatedVisibility(visible = fallbackNotice != null, enter = fadeIn(), exit = fadeOut()) {
                fallbackNotice?.let { notice ->
                    Surface(
                        color = palette.warning.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.warning.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = palette.warning, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Switched ${notice.fromModel} → ${notice.toModel} (${notice.reason})",
                                fontSize = 11.sp,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = onDismissFallbackNotice, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

            // Error alert banner
            AnimatedVisibility(visible = errorMessage != null) {
                errorMessage?.let { err ->
                    Surface(
                        color = palette.error.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.error.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clickable { onDismissError() }
                    ) {
                        Text(
                            err,
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Local Crash Log banner (shown after an unexpected crash so the user can copy it)
            lastCrashReport?.let { report ->
                var expanded by remember { mutableStateOf(false) }
                Surface(
                    color = palette.error.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.error.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Last Crash Report (Saved Locally)",
                                color = palette.error,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { expanded = !expanded }
                            )
                            Text(
                                if (expanded) "Hide" else "View",
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clickable { expanded = !expanded }
                                    .padding(horizontal = 6.dp)
                            )
                            Text(
                                "Copy",
                                color = palette.glow,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("C.Y.R.U.S. Crash Log", report))
                                        Toast.makeText(context, "Crash log copied", Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 6.dp)
                            )
                            IconButton(
                                onClick = onDismissCrashReport,
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Dismiss crash report",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        if (expanded) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                report,
                                color = palette.textPrimary,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                maxLines = 18,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            val summaryLine = report.lineSequence()
                                .firstOrNull { it.startsWith("Error:") }
                                ?: report.lineSequence().firstOrNull().orEmpty()
                            if (summaryLine.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    summaryLine,
                                    color = palette.textPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Save Full Log File",
                                color = palette.glow,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable { onSaveLogs() }
                            )
                            Text(
                                "Share Log File",
                                color = palette.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable { onShareLogs() }
                            )
                        }
                    }
                }
            }

            // Setup onboarding chip (compact, non-intrusive)
            if (!hasMicPermission || !hasOverlayPermission || !hasApiKey) {
                Surface(
                    color = palette.surface.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Complete Quick Setup",
                                color = palette.glow,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                            val missing = buildList {
                                if (!hasMicPermission) add("Microphone")
                                if (!hasOverlayPermission) add("Overlay Bubble")
                                if (!hasApiKey) add("Free OpenRouter Key")
                            }.joinToString(" • ")
                            Text(missing, color = palette.textSecondary, fontSize = 11.sp)
                        }
                        Button(
                            onClick = onOpenSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.deep),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Setup", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Hero Animated Arc Reactor Stage
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            ) {
                ArcReactorOrb(
                    state = assistantState,
                    audioLevel = audioLevel,
                    palette = palette,
                    intensity = animationIntensity,
                    modifier = Modifier
                        .size(if (messages.isEmpty()) 196.dp else 138.dp)
                        .clickable { onMicClick() }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    assistantState.displayLabel,
                    color = when (assistantState) {
                        AssistantState.ERROR -> palette.error
                        AssistantState.SPEAKING -> palette.glow
                        else -> palette.primary
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.6.sp
                )
                val liveLine = partialTranscript.ifBlank { statusMessage }
                if (liveLine.isNotBlank()) {
                    Text(
                        liveLine,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp)
                    )
                }
                AudioWaveformBar(
                    state = assistantState,
                    audioLevel = audioLevel,
                    palette = palette,
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(22.dp)
                        .padding(top = 2.dp)
                )
            }

            // Conversation History
            if (messages.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "All systems operational.",
                        color = palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap the status orb or type below. (\"Hey Cyrus\" wake word is optional in Settings.)",
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(quickPrompts) { prompt ->
                            Surface(
                                color = palette.surface,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.3f)),
                                modifier = Modifier.clickable { onSendMessage(prompt) }
                            ) {
                                Text(
                                    prompt,
                                    color = palette.textPrimary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            MessageBubble(
                                message = msg,
                                palette = palette,
                                onCopy = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("C.Y.R.U.S.", msg.content))
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showScrollToBottom,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = 10.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                scope.launch { listState.animateScrollToItem(messages.lastIndex) }
                            },
                            containerColor = palette.surfaceElevated,
                            contentColor = palette.primary
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Scroll to latest")
                        }
                    }
                }
            }

            // Bottom Control Dock
            Surface(
                color = palette.surface.copy(alpha = 0.94f),
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.22f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    // Quick-Action HUD Chips
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        item {
                            QuickActionChip(
                                icon = Icons.Default.ChatBubbleOutline,
                                label = "Messages",
                                palette = palette,
                                onClick = { onSendMessage("Check my messages") }
                            )
                        }
                        item {
                            QuickActionChip(
                                icon = Icons.Default.Bolt,
                                label = "Diagnostics",
                                palette = palette,
                                onClick = { onSendMessage("System diagnostics") }
                            )
                        }
                        item {
                            QuickActionChip(
                                icon = Icons.Default.FlashlightOn,
                                label = "Flashlight",
                                palette = palette,
                                onClick = onToggleFlashlight
                            )
                        }
                        item {
                            QuickActionChip(
                                icon = Icons.Default.Timer,
                                label = "5m Timer",
                                palette = palette,
                                onClick = { onSendMessage("Set a timer for 5 minutes") }
                            )
                        }
                        item {
                            QuickActionChip(
                                icon = Icons.Default.ContentPaste,
                                label = "Clipboard",
                                palette = palette,
                                onClick = onReadClipboard
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = textInput,
                            onValueChange = { textInput = it },
                            placeholder = {
                                Text("Message Cyrus…", color = palette.textSecondary, fontSize = 13.sp)
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (textInput.isNotBlank()) {
                                        onSendMessage(textInput)
                                        textInput = ""
                                    }
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.primary,
                                unfocusedBorderColor = palette.primary.copy(alpha = 0.25f),
                                focusedTextColor = palette.textPrimary,
                                unfocusedTextColor = palette.textPrimary,
                                focusedContainerColor = palette.deep.copy(alpha = 0.85f),
                                unfocusedContainerColor = palette.deep.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier.weight(1f)
                        )

                        if (textInput.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    onSendMessage(textInput)
                                    textInput = ""
                                },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(palette.primary)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = palette.deep, modifier = Modifier.size(20.dp))
                            }
                        } else if (assistantState == AssistantState.SPEAKING) {
                            IconButton(
                                onClick = onStopSpeaking,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(palette.error)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop speaking", tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        } else {
                            IconButton(
                                onClick = onMicClick,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (assistantState == AssistantState.LISTENING) palette.glow else palette.primary
                                    )
                            ) {
                                Icon(
                                    Icons.Default.Mic,
                                    contentDescription = "Voice input",
                                    tint = palette.deep,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: ConnectionStatus, palette: AccentPalette) {
    val color = when (status) {
        ConnectionStatus.ONLINE -> palette.success
        ConnectionStatus.LOCAL_MODE -> palette.glow
        ConnectionStatus.NO_API_KEY -> palette.warning
        ConnectionStatus.OFFLINE -> palette.error
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            status.displayLabel.uppercase(),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun MessageBubble(
    message: MessageEntity,
    palette: AccentPalette,
    onCopy: () -> Unit
) {
    val isUser = message.role == "user"
    val timeStr = remember(message.timestamp) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestamp))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) palette.primary.copy(alpha = 0.18f) else palette.surface,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            border = BorderStroke(
                1.dp,
                if (isUser) palette.primary.copy(alpha = 0.45f) else palette.primary.copy(alpha = 0.2f)
            ),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isUser) "YOU" else "C.Y.R.U.S.",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = if (isUser) palette.glow else palette.primary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(timeStr, fontSize = 10.sp, color = palette.textSecondary)
                    if (!isUser && !message.modelUsed.isNullOrBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            message.modelUsed!!.substringAfterLast('/').take(18),
                            fontSize = 9.sp,
                            color = palette.textSecondary.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = palette.textSecondary.copy(alpha = 0.6f),
                        modifier = Modifier
                            .size(13.dp)
                            .clickable { onCopy() }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    message.content,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

@Composable
private fun QuickActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    palette: AccentPalette,
    onClick: () -> Unit
) {
    Surface(
        color = palette.deep.copy(alpha = 0.78f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.30f)),
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.glow,
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = palette.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

