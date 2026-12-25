package com.jarvis.core

import kotlinx.serialization.Serializable

@Serializable
data class JarvisSettings(
    // General
    val startOnBoot: Boolean = false,
    val floatingBubbleEnabled: Boolean = true,
    val bubbleSizeDp: Float = 64f,
    val bubbleOpacity: Float = 0.94f,
    val bubbleX: Int = 24,
    val bubbleY: Int = 360,
    val wakeWordEnabled: Boolean = false,
    val listeningAnimationEnabled: Boolean = false,

    // AI
    val autoFallbackEnabled: Boolean = true,
    val freeModelsOnly: Boolean = true,
    val offlineAiMode: Boolean = false,
    val localModelPath: String = "",
    val activeConversationId: Long = 1L,

    // Voice
    val preferredVoiceName: String = "",
    val preferBritishEnglish: Boolean = true,
    val speechRate: Float = 1.02f,
    val speechPitch: Float = 0.94f,
    val wakeWordSensitivity: Float = 0.55f, // 0.1 = strict (high threshold), 0.9 = very sensitive
    val autoListenAfterReply: Boolean = true,

    // Messages (WhatsApp & Instagram notifications)
    val messageNotificationsEnabled: Boolean = true,
    val confirmBeforeSendingReply: Boolean = true,
    val announceIncomingMessages: Boolean = false,

    // Memory
    val memoryEnabled: Boolean = true,

    // Appearance
    val accentTheme: AccentTheme = AccentTheme.CYAN,
    val customAccentArgb: Long = 0xFF00E5FF,
    val animationIntensity: Float = 0.85f
) {
    /**
     * Converts user sensitivity [0.1..0.9] into openWakeWord detection threshold.
     * Higher sensitivity -> lower threshold so softer speech still triggers.
     */
    fun wakeWordThreshold(): Float {
        val clamped = wakeWordSensitivity.coerceIn(0.1f, 0.95f)
        return (0.85f - clamped * 0.65f).coerceIn(0.22f, 0.80f)
    }
}
