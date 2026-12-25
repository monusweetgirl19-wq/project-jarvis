package com.jarvis.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.jarvisSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_settings")

class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext

    private object Keys {
        val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        val FLOATING_BUBBLE_ENABLED = booleanPreferencesKey("floating_bubble_enabled")
        val BUBBLE_SIZE_DP = floatPreferencesKey("bubble_size_dp")
        val BUBBLE_OPACITY = floatPreferencesKey("bubble_opacity")
        val BUBBLE_X = intPreferencesKey("bubble_x")
        val BUBBLE_Y = intPreferencesKey("bubble_y")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val LISTENING_ANIM_ENABLED = booleanPreferencesKey("listening_animation_enabled")

        val AUTO_FALLBACK_ENABLED = booleanPreferencesKey("auto_fallback_enabled")
        val FREE_MODELS_ONLY = booleanPreferencesKey("free_models_only")
        val OFFLINE_AI_MODE = booleanPreferencesKey("offline_ai_mode")
        val LOCAL_MODEL_PATH = stringPreferencesKey("local_model_path")
        val ACTIVE_CONVERSATION_ID = longPreferencesKey("active_conversation_id")

        val PREFERRED_VOICE_NAME = stringPreferencesKey("preferred_voice_name")
        val PREFER_BRITISH_ENGLISH = booleanPreferencesKey("prefer_british_english")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val WAKE_WORD_SENSITIVITY = floatPreferencesKey("wake_word_sensitivity")
        val AUTO_LISTEN_AFTER_REPLY = booleanPreferencesKey("auto_listen_after_reply")

        val MESSAGE_NOTIFICATIONS_ENABLED = booleanPreferencesKey("message_notifications_enabled")
        val CONFIRM_BEFORE_SENDING_REPLY = booleanPreferencesKey("confirm_before_sending_reply")
        val ANNOUNCE_INCOMING_MESSAGES = booleanPreferencesKey("announce_incoming_messages")

        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")

        val ACCENT_THEME = stringPreferencesKey("accent_theme")
        val CUSTOM_ACCENT_ARGB = longPreferencesKey("custom_accent_argb")
        val ANIMATION_INTENSITY = floatPreferencesKey("animation_intensity")

        val STABILITY_RESET_V111 = booleanPreferencesKey("stability_mode_v111_applied")
    }

    val settingsFlow: Flow<JarvisSettings> = appContext.jarvisSettingsDataStore.data.map { prefs ->
        val themeName = prefs[Keys.ACCENT_THEME]
        val theme = AccentTheme.entries.firstOrNull { it.name == themeName } ?: AccentTheme.CYAN
        JarvisSettings(
            startOnBoot = prefs[Keys.START_ON_BOOT] ?: false,
            floatingBubbleEnabled = prefs[Keys.FLOATING_BUBBLE_ENABLED] ?: true,
            bubbleSizeDp = prefs[Keys.BUBBLE_SIZE_DP] ?: 64f,
            bubbleOpacity = prefs[Keys.BUBBLE_OPACITY] ?: 0.94f,
            bubbleX = prefs[Keys.BUBBLE_X] ?: 24,
            bubbleY = prefs[Keys.BUBBLE_Y] ?: 360,
            wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
            listeningAnimationEnabled = prefs[Keys.LISTENING_ANIM_ENABLED] ?: false,
            autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK_ENABLED] ?: true,
            freeModelsOnly = prefs[Keys.FREE_MODELS_ONLY] ?: true,
            offlineAiMode = prefs[Keys.OFFLINE_AI_MODE] ?: false,
            localModelPath = prefs[Keys.LOCAL_MODEL_PATH] ?: "",
            activeConversationId = prefs[Keys.ACTIVE_CONVERSATION_ID] ?: 1L,
            preferredVoiceName = prefs[Keys.PREFERRED_VOICE_NAME] ?: "",
            preferBritishEnglish = prefs[Keys.PREFER_BRITISH_ENGLISH] ?: true,
            speechRate = prefs[Keys.SPEECH_RATE] ?: 1.02f,
            speechPitch = prefs[Keys.SPEECH_PITCH] ?: 0.94f,
            wakeWordSensitivity = prefs[Keys.WAKE_WORD_SENSITIVITY] ?: 0.55f,
            autoListenAfterReply = prefs[Keys.AUTO_LISTEN_AFTER_REPLY] ?: true,
            messageNotificationsEnabled = prefs[Keys.MESSAGE_NOTIFICATIONS_ENABLED] ?: true,
            confirmBeforeSendingReply = prefs[Keys.CONFIRM_BEFORE_SENDING_REPLY] ?: true,
            announceIncomingMessages = prefs[Keys.ANNOUNCE_INCOMING_MESSAGES] ?: false,
            memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
            accentTheme = theme,
            customAccentArgb = prefs[Keys.CUSTOM_ACCENT_ARGB] ?: 0xFF00E5FF,
            animationIntensity = prefs[Keys.ANIMATION_INTENSITY] ?: 0.85f
        )
    }

    suspend fun current(): JarvisSettings = settingsFlow.first()

    /**
     * One-time migration for users upgrading from v1.0.x/v1.1.0 where wakeWordEnabled=true
     * and listeningAnimationEnabled=true may already be persisted in DataStore.
     * After this runs once, users can manually toggle wake word back on if desired.
     */
    suspend fun applyStabilityDefaultsOnce() {
        appContext.jarvisSettingsDataStore.edit { prefs ->
            if (prefs[Keys.STABILITY_RESET_V111] != true) {
                prefs[Keys.WAKE_WORD_ENABLED] = false
                prefs[Keys.LISTENING_ANIM_ENABLED] = false
                prefs[Keys.STABILITY_RESET_V111] = true
            }
        }
    }

    suspend fun update(transform: (JarvisSettings) -> JarvisSettings) {
        appContext.jarvisSettingsDataStore.edit { prefs ->
            val current = JarvisSettings(
                startOnBoot = prefs[Keys.START_ON_BOOT] ?: false,
                floatingBubbleEnabled = prefs[Keys.FLOATING_BUBBLE_ENABLED] ?: true,
                bubbleSizeDp = prefs[Keys.BUBBLE_SIZE_DP] ?: 64f,
                bubbleOpacity = prefs[Keys.BUBBLE_OPACITY] ?: 0.94f,
                bubbleX = prefs[Keys.BUBBLE_X] ?: 24,
                bubbleY = prefs[Keys.BUBBLE_Y] ?: 360,
                wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
                listeningAnimationEnabled = prefs[Keys.LISTENING_ANIM_ENABLED] ?: false,
                autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK_ENABLED] ?: true,
                freeModelsOnly = prefs[Keys.FREE_MODELS_ONLY] ?: true,
                offlineAiMode = prefs[Keys.OFFLINE_AI_MODE] ?: false,
                localModelPath = prefs[Keys.LOCAL_MODEL_PATH] ?: "",
                activeConversationId = prefs[Keys.ACTIVE_CONVERSATION_ID] ?: 1L,
                preferredVoiceName = prefs[Keys.PREFERRED_VOICE_NAME] ?: "",
                preferBritishEnglish = prefs[Keys.PREFER_BRITISH_ENGLISH] ?: true,
                speechRate = prefs[Keys.SPEECH_RATE] ?: 1.02f,
                speechPitch = prefs[Keys.SPEECH_PITCH] ?: 0.94f,
                wakeWordSensitivity = prefs[Keys.WAKE_WORD_SENSITIVITY] ?: 0.55f,
                autoListenAfterReply = prefs[Keys.AUTO_LISTEN_AFTER_REPLY] ?: true,
                messageNotificationsEnabled = prefs[Keys.MESSAGE_NOTIFICATIONS_ENABLED] ?: true,
                confirmBeforeSendingReply = prefs[Keys.CONFIRM_BEFORE_SENDING_REPLY] ?: true,
                announceIncomingMessages = prefs[Keys.ANNOUNCE_INCOMING_MESSAGES] ?: false,
                memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
                accentTheme = AccentTheme.entries.firstOrNull { it.name == prefs[Keys.ACCENT_THEME] } ?: AccentTheme.CYAN,
                customAccentArgb = prefs[Keys.CUSTOM_ACCENT_ARGB] ?: 0xFF00E5FF,
                animationIntensity = prefs[Keys.ANIMATION_INTENSITY] ?: 0.85f
            )
            val updated = transform(current)
            prefs[Keys.START_ON_BOOT] = updated.startOnBoot
            prefs[Keys.FLOATING_BUBBLE_ENABLED] = updated.floatingBubbleEnabled
            prefs[Keys.BUBBLE_SIZE_DP] = updated.bubbleSizeDp
            prefs[Keys.BUBBLE_OPACITY] = updated.bubbleOpacity
            prefs[Keys.BUBBLE_X] = updated.bubbleX
            prefs[Keys.BUBBLE_Y] = updated.bubbleY
            prefs[Keys.WAKE_WORD_ENABLED] = updated.wakeWordEnabled
            prefs[Keys.LISTENING_ANIM_ENABLED] = updated.listeningAnimationEnabled
            prefs[Keys.AUTO_FALLBACK_ENABLED] = updated.autoFallbackEnabled
            prefs[Keys.FREE_MODELS_ONLY] = updated.freeModelsOnly
            prefs[Keys.OFFLINE_AI_MODE] = updated.offlineAiMode
            prefs[Keys.LOCAL_MODEL_PATH] = updated.localModelPath
            prefs[Keys.ACTIVE_CONVERSATION_ID] = updated.activeConversationId
            prefs[Keys.PREFERRED_VOICE_NAME] = updated.preferredVoiceName
            prefs[Keys.PREFER_BRITISH_ENGLISH] = updated.preferBritishEnglish
            prefs[Keys.SPEECH_RATE] = updated.speechRate
            prefs[Keys.SPEECH_PITCH] = updated.speechPitch
            prefs[Keys.WAKE_WORD_SENSITIVITY] = updated.wakeWordSensitivity
            prefs[Keys.AUTO_LISTEN_AFTER_REPLY] = updated.autoListenAfterReply
            prefs[Keys.MESSAGE_NOTIFICATIONS_ENABLED] = updated.messageNotificationsEnabled
            prefs[Keys.CONFIRM_BEFORE_SENDING_REPLY] = updated.confirmBeforeSendingReply
            prefs[Keys.ANNOUNCE_INCOMING_MESSAGES] = updated.announceIncomingMessages
            prefs[Keys.MEMORY_ENABLED] = updated.memoryEnabled
            prefs[Keys.ACCENT_THEME] = updated.accentTheme.name
            prefs[Keys.CUSTOM_ACCENT_ARGB] = updated.customAccentArgb
            prefs[Keys.ANIMATION_INTENSITY] = updated.animationIntensity
            prefs[Keys.STABILITY_RESET_V111] = true
        }
    }

    suspend fun clearAll() {
        appContext.jarvisSettingsDataStore.edit {
            it.clear()
            it[Keys.STABILITY_RESET_V111] = true
        }
    }
}
