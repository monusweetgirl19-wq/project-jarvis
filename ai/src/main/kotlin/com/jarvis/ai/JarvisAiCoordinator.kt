package com.jarvis.ai

import com.jarvis.core.JarvisPrompts
import com.jarvis.core.JarvisSettings
import com.jarvis.core.SecureKeyStore
import com.jarvis.memory.MemoryRepository

class JarvisAiCoordinator(
    private val keyStore: SecureKeyStore,
    private val memoryRepository: MemoryRepository,
    val fallbackManager: ModelFallbackManager,
    val localAiEngine: LocalAiEngine
) {
    suspend fun generateReply(
        userMessage: String,
        conversationId: Long,
        settings: JarvisSettings,
        isOnline: Boolean
    ): AiReply {
        val relevantMemories = if (settings.memoryEnabled) {
            memoryRepository.getRelevantMemories(userMessage, limit = 8).map { it.content }
        } else {
            emptyList()
        }
        val summary = if (settings.memoryEnabled) {
            memoryRepository.getSummary(conversationId)
        } else {
            null
        }

        // Explicit local offline mode or no internet
        if (settings.offlineAiMode) {
            return localAiEngine.respondOffline(userMessage, relevantMemories, "Offline AI Mode enabled")
        }
        if (!isOnline) {
            return localAiEngine.respondOffline(userMessage, relevantMemories, "No internet connection")
        }

        val apiKey = keyStore.getApiKey()
        if (apiKey.isBlank()) {
            // Check if the user asked something local math/memory can answer first
            localAiEngine.evaluateSimpleMath(userMessage)?.let {
                return localAiEngine.respondOffline(userMessage, relevantMemories, "No API key configured")
            }
            return AiReply(
                text = "I don't have an OpenRouter API key yet. Open Settings > AI Engine to enter your free key, and I'll automatically select the best available free model. Until then, device commands like opening apps, setting alarms, checking time, and quick math still work.",
                modelUsed = LocalAiEngine.MODEL_ID,
                isOffline = true
            )
        }

        val systemPrompt = JarvisPrompts.buildSystemPrompt(relevantMemories, summary)
        val recentHistory = memoryRepository.getRecentContextMessages(conversationId, limit = 12)
        val messages = buildList {
            add(ChatMessage(role = "system", content = systemPrompt))
            recentHistory.forEach { msg ->
                if (msg.role == "user" || msg.role == "assistant") {
                    add(ChatMessage(role = msg.role, content = msg.content))
                }
            }
            if (recentHistory.lastOrNull()?.role != "user" || recentHistory.lastOrNull()?.content != userMessage) {
                add(ChatMessage(role = "user", content = userMessage))
            }
        }

        val result = fallbackManager.chatWithFallback(
            apiKey = apiKey,
            messages = messages,
            freeModelsOnly = settings.freeModelsOnly,
            autoFallbackEnabled = settings.autoFallbackEnabled
        )

        return result.getOrElse { err ->
            val errMsg = err.message ?: "Unable to reach OpenRouter"
            if (err is SecurityException) {
                AiReply(
                    text = "Your OpenRouter API key appears invalid or expired. Please check it in Settings > AI Engine. Details: $errMsg",
                    modelUsed = "auth-error",
                    isOffline = true
                )
            } else {
                val fallback = localAiEngine.respondOffline(userMessage, relevantMemories, "Cloud models unavailable")
                fallback.copy(
                    text = "${fallback.text}\n\n(Note: $errMsg)"
                )
            }
        }
    }
}
