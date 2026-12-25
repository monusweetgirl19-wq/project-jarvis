package com.jarvis.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class OpenRouterModelsResponse(
    val data: List<OpenRouterModelInfo> = emptyList()
)

@Serializable
data class OpenRouterArchitecture(
    val modality: String? = null,
    @SerialName("input_modalities") val inputModalities: List<String>? = null,
    @SerialName("output_modalities") val outputModalities: List<String>? = null
)

@Serializable
data class OpenRouterModelInfo(
    val id: String,
    val name: String = id,
    val description: String? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    val pricing: OpenRouterPricing? = null,
    val architecture: OpenRouterArchitecture? = null
) {
    /**
     * Strictly verifies that OpenRouter reports zero cost for prompt, completion,
     * and any request/image charges if specified. Never assumes `:free` suffix alone guarantees free billing.
     */
    fun isStrictlyFree(): Boolean {
        val p = pricing ?: return false
        val promptZero = p.prompt.isZeroPrice()
        val completionZero = p.completion.isZeroPrice()
        val requestZero = p.request == null || p.request.isZeroPrice()
        val imageZero = p.image == null || p.image.isZeroPrice()
        return promptZero && completionZero && requestZero && imageZero
    }

    /**
     * Filters out non-chat models such as audio/music generation (e.g., Lyria),
     * alias duplicates (`~...`), and tool-only specialist endpoints.
     */
    fun isChatTextModel(): Boolean {
        if (id.startsWith("~")) return false
        val lower = id.lowercase()
        if (lower.contains("lyria") || lower.contains("embed") || lower.contains("moderation") ||
            lower.contains("guard") || lower.contains("whisper") || lower.contains("tts") ||
            lower.contains("toolcall")
        ) {
            return false
        }
        val arch = architecture ?: return true
        val outputs = arch.outputModalities
        if (!outputs.isNullOrEmpty()) {
            // Require text output and exclude pure audio-output generators
            if ("text" !in outputs || "audio" in outputs) return false
        }
        val modality = arch.modality?.lowercase()
        if (!modality.isNullOrBlank() && modality.contains("->")) {
            val outPart = modality.substringAfter("->")
            if (!outPart.contains("text") || outPart.contains("audio")) return false
        }
        return true
    }
}

@Serializable
data class OpenRouterPricing(
    val prompt: String? = null,
    val completion: String? = null,
    val request: String? = null,
    val image: String? = null
)

private fun String?.isZeroPrice(): Boolean {
    if (this.isNullOrBlank()) return false
    val value = toDoubleOrNull() ?: return false
    return value == 0.0
}

sealed interface ApiKeyCheckResult {
    data class Valid(val label: String?, val usageUsd: Double?, val limitUsd: Double?, val isFreeTier: Boolean) : ApiKeyCheckResult
    data class Invalid(val message: String, val httpCode: Int) : ApiKeyCheckResult
    data class NetworkFailure(val message: String) : ApiKeyCheckResult
}

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.65,
    @SerialName("max_tokens") val maxTokens: Int = 1024
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String? = null,
    val reasoning: String? = null
)

@Serializable
data class ChatCompletionResponse(
    val id: String? = null,
    val model: String? = null,
    val choices: List<ChatChoice> = emptyList()
)

@Serializable
data class ChatChoice(
    val index: Int = 0,
    val message: ChatMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
enum class ModelHealthStatus(val label: String) {
    AVAILABLE("Available"),
    RATE_LIMITED("Rate Limited"),
    QUOTA_EXHAUSTED("Quota Exhausted"),
    UNAVAILABLE("Unavailable"),
    UNKNOWN("Unchecked")
}

@Serializable
data class ManagedModel(
    val id: String,
    val displayName: String,
    val priority: Int,
    val enabled: Boolean = true,
    val isVerifiedFree: Boolean = false,
    val contextLength: Int = 0,
    val status: ModelHealthStatus = ModelHealthStatus.UNKNOWN,
    val cooldownUntilMs: Long = 0L,
    val failureCount: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null
) {
    fun isInCooldown(nowMs: Long = System.currentTimeMillis()): Boolean =
        cooldownUntilMs > nowMs

    fun cooldownRemainingSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        ((cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(0L)
}

sealed interface OpenRouterCallResult {
    data class Success(val text: String, val modelId: String, val latencyMs: Long) : OpenRouterCallResult
    data class Failure(
        val httpCode: Int?,
        val message: String,
        val kind: FailureKind,
        val retryAfterSeconds: Long? = null
    ) : OpenRouterCallResult
}

enum class FailureKind {
    INVALID_API_KEY,
    RATE_LIMITED,
    QUOTA_EXHAUSTED,
    MODEL_UNAVAILABLE,
    PROVIDER_ERROR,
    NETWORK_ERROR,
    EMPTY_RESPONSE
}

data class AiReply(
    val text: String,
    val modelUsed: String,
    val isOffline: Boolean = false,
    val fallbackOccurred: Boolean = false,
    val latencyMs: Long = 0L
)
