package com.jarvis.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class OpenRouterModelsResponse(
    val data: List<OpenRouterModelInfo> = emptyList()
)

@Serializable
data class OpenRouterModelInfo(
    val id: String,
    val name: String = id,
    val description: String? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    val pricing: OpenRouterPricing? = null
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

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.65,
    @SerialName("max_tokens") val maxTokens: Int = 512
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String
)

@Serializable
data class ChatCompletionResponse(
    val id: String? = null,
    val model: String? = null,
    val choices: List<ChatChoice> = emptyList(),
    val error: OpenRouterApiError? = null
)

@Serializable
data class ChatChoice(
    val index: Int = 0,
    val message: ChatMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class OpenRouterApiError(
    val code: Int? = null,
    val message: String? = null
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
