package com.jarvis.ai

import com.jarvis.core.FallbackNotice
import com.jarvis.core.JarvisLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface ModelPersistence {
    suspend fun loadModels(): List<ManagedModel>
    suspend fun saveModels(models: List<ManagedModel>)
    suspend fun loadLastDiscoveryMs(): Long
    suspend fun saveLastDiscoveryMs(timestampMs: Long)
}

class InMemoryModelPersistence : ModelPersistence {
    private var stored: List<ManagedModel> = emptyList()
    private var lastDiscovery: Long = 0L
    override suspend fun loadModels(): List<ManagedModel> = stored
    override suspend fun saveModels(models: List<ManagedModel>) { stored = models }
    override suspend fun loadLastDiscoveryMs(): Long = lastDiscovery
    override suspend fun saveLastDiscoveryMs(timestampMs: Long) { lastDiscovery = timestampMs }
}

/**
 * Intelligent OpenRouter free-model fallback orchestrator.
 *
 * Guarantees:
 * - Strictly blocks non-verified/paid models when `freeModelsOnly` is true.
 * - Routes requests to the highest-priority enabled, healthy model.
 * - Automatically detects HTTP 429 rate limits, 402 quota exhaustion, 404 removed models,
 *   5xx provider failures, timeouts, and empty responses.
 * - Applies cooldowns with Retry-After or exponential backoff, switches to the next eligible
 *   model, retries immediately, and periodically re-checks cooled-down models.
 */
class ModelFallbackManager(
    private val gateway: OpenRouterGateway,
    private val persistence: ModelPersistence = InMemoryModelPersistence(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onFallbackNotice: (FallbackNotice) -> Unit = {}
) {
    private val mutex = Mutex()

    private val _models = MutableStateFlow<List<ManagedModel>>(defaultSeedModels())
    val models: StateFlow<List<ManagedModel>> = _models.asStateFlow()

    private val _activeModelId = MutableStateFlow<String?>(null)
    val activeModelId: StateFlow<String?> = _activeModelId.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _lastDiscoveryError = MutableStateFlow<String?>(null)
    val lastDiscoveryError: StateFlow<String?> = _lastDiscoveryError.asStateFlow()

    private var hasVerifiedDiscovery = false

    suspend fun initialize() {
        mutex.withLock {
            val saved = persistence.loadModels()
            if (saved.isNotEmpty()) {
                _models.value = saved.sortedBy { it.priority }
                hasVerifiedDiscovery = saved.any { it.isVerifiedFree }
            }
            refreshCooldownStatusesLocked(clock())
            _activeModelId.value = _models.value.firstOrNull { it.enabled }?.id
        }
    }

    /**
     * Queries OpenRouter `/api/v1/models` and strictly keeps only models reporting zero cost.
     * Preserves user-configured priority and enabled/disabled choices for known models.
     */
    suspend fun refreshFreeModels(apiKey: String?): Result<List<ManagedModel>> {
        _isRefreshing.value = true
        _lastDiscoveryError.value = null
        return try {
            val discoveredResult = gateway.fetchFreeModels(apiKey)
            val discovered = discoveredResult.getOrElse { err ->
                _lastDiscoveryError.value = err.message ?: "Unable to refresh OpenRouter models"
                return Result.failure(err)
            }

            val updatedList = mutex.withLock {
                val existingById = _models.value.associateBy { it.id }
                val discoveredIds = discovered.map { it.id }.toSet()

                val prioritizedDiscovered = discovered.map { info ->
                    val existing = existingById[info.id]
                    if (existing != null) {
                        existing.copy(
                            displayName = info.name,
                            contextLength = info.contextLength ?: existing.contextLength,
                            isVerifiedFree = true,
                            status = if (existing.isInCooldown(clock())) existing.status else ModelHealthStatus.AVAILABLE
                        )
                    } else {
                        ManagedModel(
                            id = info.id,
                            displayName = info.name,
                            priority = preferredSeedRank(info.id),
                            enabled = true,
                            isVerifiedFree = true,
                            contextLength = info.contextLength ?: 0,
                            status = ModelHealthStatus.AVAILABLE
                        )
                    }
                }

                // Keep user-added or previously saved models marked as unverified if missing from discovery
                val retainedUnverified = _models.value
                    .filter { it.id !in discoveredIds && !it.id.endsWith(":free") && it.id != "openrouter/free" }
                    .map { it.copy(isVerifiedFree = false) }

                val merged = (prioritizedDiscovered + retainedUnverified)
                    .sortedWith(compareBy<ManagedModel> { it.priority }.thenBy { it.displayName.lowercase() })
                    .mapIndexed { idx, model -> model.copy(priority = idx) }

                hasVerifiedDiscovery = true
                _models.value = merged
                persistence.saveModels(merged)
                persistence.saveLastDiscoveryMs(clock())
                _activeModelId.value = merged.firstOrNull { it.enabled && it.isVerifiedFree }?.id
                merged
            }

            Result.success(updatedList)
        } finally {
            _isRefreshing.value = false
        }
    }

    suspend fun chatWithFallback(
        apiKey: String,
        messages: List<ChatMessage>,
        freeModelsOnly: Boolean = true,
        autoFallbackEnabled: Boolean = true
    ): Result<AiReply> {
        // Ensure we have verified free model pricing at least once before making paid-risky requests
        if (freeModelsOnly && !hasVerifiedDiscovery) {
            refreshFreeModels(apiKey)
        }

        val now = clock()
        val candidates = mutex.withLock {
            refreshCooldownStatusesLocked(now)
            val eligible = _models.value
                .filter { model ->
                    model.enabled && (!freeModelsOnly || isSafeFreeModel(model))
                }
                .sortedBy { it.priority }

            // Try non-cooldown models first; cap at 5 attempts per turn so voice never stalls forever.
            val healthy = eligible.filter { !it.isInCooldown(now) }
            val cooling = eligible.filter { it.isInCooldown(now) }.sortedBy { it.cooldownUntilMs }
            val ordered = (if (healthy.isNotEmpty()) healthy else cooling.take(1)).take(5)
            if (autoFallbackEnabled) ordered else ordered.take(1)
        }

        if (candidates.isEmpty()) {
            val msg = if (freeModelsOnly) {
                "No verified free OpenRouter models are currently available. Tap 'Refresh Free Models' in Settings > AI Engine or enable Local AI Mode."
            } else {
                "No AI models are enabled. Please enable at least one model in Settings > AI Engine."
            }
            return Result.failure(IllegalStateException(msg))
        }

        var firstAttemptedId: String? = null
        var lastError: String = "All available models failed to respond."

        for ((index, model) in candidates.withIndex()) {
            if (firstAttemptedId == null) firstAttemptedId = model.id
            _activeModelId.value = model.id

            val result = gateway.sendChatCompletion(
                apiKey = apiKey,
                modelId = model.id,
                messages = messages
            )

            when (result) {
                is OpenRouterCallResult.Success -> {
                    mutex.withLock {
                        updateModelLocked(model.id) {
                            it.copy(
                                status = ModelHealthStatus.AVAILABLE,
                                cooldownUntilMs = 0L,
                                failureCount = 0,
                                lastLatencyMs = result.latencyMs,
                                lastError = null
                            )
                        }
                    }
                    _activeModelId.value = model.id
                    return Result.success(
                        AiReply(
                            text = result.text,
                            modelUsed = model.id,
                            isOffline = false,
                            fallbackOccurred = index > 0,
                            latencyMs = result.latencyMs
                        )
                    )
                }

                is OpenRouterCallResult.Failure -> {
                    lastError = result.message
                    // Invalid API key won't succeed on another model — stop immediately.
                    if (result.kind == FailureKind.INVALID_API_KEY) {
                        return Result.failure(SecurityException(result.message))
                    }
                    // OpenRouter account privacy setting blocks ALL free models — don't lock every model out for 6h.
                    if (result.httpCode == 404 && result.message.contains("data policy", ignoreCase = true)) {
                        return Result.failure(IllegalStateException(result.message))
                    }

                    val cooldownMs = computeCooldownMs(result, model.failureCount)
                    val newStatus = when (result.kind) {
                        FailureKind.RATE_LIMITED -> ModelHealthStatus.RATE_LIMITED
                        FailureKind.QUOTA_EXHAUSTED -> ModelHealthStatus.QUOTA_EXHAUSTED
                        FailureKind.MODEL_UNAVAILABLE -> ModelHealthStatus.UNAVAILABLE
                        else -> ModelHealthStatus.UNAVAILABLE
                    }

                    mutex.withLock {
                        updateModelLocked(model.id) {
                            it.copy(
                                status = newStatus,
                                cooldownUntilMs = clock() + cooldownMs,
                                failureCount = it.failureCount + 1,
                                lastError = result.message
                            )
                        }
                    }

                    val nextCandidate = candidates.getOrNull(index + 1)
                    if (nextCandidate != null) {
                        val reasonLabel = when (result.kind) {
                            FailureKind.RATE_LIMITED -> "rate limited (429)"
                            FailureKind.QUOTA_EXHAUSTED -> "quota exhausted"
                            FailureKind.MODEL_UNAVAILABLE -> "unavailable"
                            FailureKind.NETWORK_ERROR -> "network timeout"
                            FailureKind.EMPTY_RESPONSE -> "empty response"
                            else -> "provider error"
                        }
                        JarvisLogger.i(TAG, "Falling back from ${model.id} to ${nextCandidate.id} ($reasonLabel)")
                        onFallbackNotice(
                            FallbackNotice(
                                fromModel = model.id.substringAfterLast('/'),
                                toModel = nextCandidate.id.substringAfterLast('/'),
                                reason = reasonLabel
                            )
                        )
                    }
                }
            }
        }

        return Result.failure(IllegalStateException("All free models failed. Last error: $lastError"))
    }

    suspend fun setModelEnabled(modelId: String, enabled: Boolean) {
        mutex.withLock {
            updateModelLocked(modelId) { it.copy(enabled = enabled) }
        }
    }

    suspend fun moveModelPriority(modelId: String, delta: Int) {
        mutex.withLock {
            val list = _models.value.toMutableList()
            val index = list.indexOfFirst { it.id == modelId }
            if (index == -1) return
            val target = (index + delta).coerceIn(0, list.lastIndex)
            if (target == index) return
            val item = list.removeAt(index)
            list.add(target, item)
            val reindexed = list.mapIndexed { idx, model -> model.copy(priority = idx) }
            _models.value = reindexed
            persistence.saveModels(reindexed)
        }
    }

    suspend fun resetCooldowns() {
        mutex.withLock {
            val reset = _models.value.map {
                it.copy(
                    status = if (it.isVerifiedFree) ModelHealthStatus.AVAILABLE else ModelHealthStatus.UNKNOWN,
                    cooldownUntilMs = 0L,
                    failureCount = 0,
                    lastError = null
                )
            }
            _models.value = reset
            persistence.saveModels(reset)
        }
    }

    /**
     * Checks previously cooled-down models whose timer has elapsed and marks them eligible again.
     */
    suspend fun recoverExpiredCooldowns() {
        mutex.withLock {
            refreshCooldownStatusesLocked(clock())
        }
    }

    private fun isSafeFreeModel(model: ManagedModel): Boolean {
        // Never allow any model unless verified free via OpenRouter pricing API!
        // Before first network discovery succeeds (e.g., unit test or transient startup failure),
        // only allow explicitly `:free`-tagged seed IDs or `openrouter/free`.
        return if (hasVerifiedDiscovery) {
            model.isVerifiedFree
        } else {
            model.isVerifiedFree || model.id == "openrouter/free" || model.id.endsWith(":free")
        }
    }

    private suspend fun refreshCooldownStatusesLocked(nowMs: Long) {
        var changed = false
        val updated = _models.value.map { model ->
            if (model.cooldownUntilMs > 0L && model.cooldownUntilMs <= nowMs) {
                changed = true
                model.copy(
                    status = if (model.isVerifiedFree) ModelHealthStatus.AVAILABLE else ModelHealthStatus.UNKNOWN,
                    cooldownUntilMs = 0L,
                    lastError = null
                )
            } else {
                model
            }
        }
        if (changed) {
            _models.value = updated
            persistence.saveModels(updated)
        }
    }

    private suspend fun updateModelLocked(modelId: String, transform: (ManagedModel) -> ManagedModel) {
        val updated = _models.value.map { if (it.id == modelId) transform(it) else it }
        _models.value = updated
        persistence.saveModels(updated)
    }

    private fun computeCooldownMs(failure: OpenRouterCallResult.Failure, previousFailures: Int): Long {
        failure.retryAfterSeconds?.let { seconds ->
            return (seconds.coerceIn(10L, 3600L)) * 1000L
        }
        val backoffFactor = 1L shl previousFailures.coerceIn(0, 4)
        return when (failure.kind) {
            FailureKind.RATE_LIMITED -> 60_000L * backoffFactor
            FailureKind.QUOTA_EXHAUSTED -> 30 * 60_000L
            FailureKind.MODEL_UNAVAILABLE -> 6 * 60 * 60_000L
            FailureKind.PROVIDER_ERROR, FailureKind.NETWORK_ERROR, FailureKind.EMPTY_RESPONSE -> 90_000L * backoffFactor
            FailureKind.INVALID_API_KEY -> 0L
        }.coerceAtMost(6 * 60 * 60_000L)
    }

    private fun preferredSeedRank(modelId: String): Int {
        val seedIndex = DEFAULT_SEED_IDS.indexOf(modelId)
        return if (seedIndex >= 0) seedIndex else 100
    }

    companion object {
        private const val TAG = "ModelFallbackManager"

        // Verified live on OpenRouter; `openrouter/free` auto-routes to the best healthy $0 chat model
        private val DEFAULT_SEED_IDS = listOf(
            "openrouter/free",
            "google/gemma-4-26b-a4b-it:free",
            "google/gemma-4-31b-it:free",
            "nvidia/nemotron-3.5-lightning:free",
            "liquid/lfm-3-1.7b:free",
            "z-ai/glm-5.3:free",
            "recursive/flint-v1.1:free",
            "nvidia/nemotron-3-ultra-550b-a55b:free"
        )

        fun defaultSeedModels(): List<ManagedModel> = DEFAULT_SEED_IDS.mapIndexed { index, id ->
            val label = if (id == "openrouter/free") {
                "OpenRouter Free Router (Auto)"
            } else {
                id.substringAfter('/').substringBefore(':').replace('-', ' ')
                    .replaceFirstChar { it.uppercase() } + " (Free)"
            }
            ManagedModel(
                id = id,
                displayName = label,
                priority = index,
                enabled = true,
                isVerifiedFree = false,
                status = ModelHealthStatus.UNKNOWN
            )
        }
    }
}
