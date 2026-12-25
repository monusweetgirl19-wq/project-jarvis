package com.jarvis.ai

import com.jarvis.core.JarvisLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface OpenRouterGateway {
    suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult =
        ApiKeyCheckResult.Valid(null, null, null, true)

    suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>>
    suspend fun sendChatCompletion(
        apiKey: String,
        modelId: String,
        messages: List<ChatMessage>,
        temperature: Double = 0.65,
        maxTokens: Int = 1024
    ): OpenRouterCallResult
}

class OpenRouterClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient()
) : OpenRouterGateway {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * Truly verifies the API key against OpenRouter's authenticated `/api/v1/key` endpoint.
     * Unlike `/api/v1/models` (which is public and always returns HTTP 200), this accurately
     * catches invalid, revoked, malformed, or unauthorized keys.
     */
    override suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult = withContext(Dispatchers.IO) {
        val trimmed = sanitizeKey(apiKey)
        if (trimmed.isBlank()) {
            return@withContext ApiKeyCheckResult.Invalid("No OpenRouter API key entered.", 401)
        }

        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/key")
            .header("Authorization", "Bearer $trimmed")
            .header("HTTP-Referer", APP_REFERER)
            .header("X-Title", APP_TITLE)
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.code == 401 || response.code == 403) {
                    val (_, msg) = parseErrorObject(raw)
                    return@withContext ApiKeyCheckResult.Invalid(
                        message = JarvisLogger.sanitize(msg ?: "API key rejected by OpenRouter (HTTP ${response.code})."),
                        httpCode = response.code
                    )
                }
                if (!response.isSuccessful) {
                    val (_, msg) = parseErrorObject(raw)
                    return@withContext ApiKeyCheckResult.NetworkFailure(
                        JarvisLogger.sanitize(msg ?: "OpenRouter returned HTTP ${response.code}.")
                    )
                }
                val dataObj = runCatching {
                    json.parseToJsonElement(raw).jsonObject["data"]?.jsonObject
                }.getOrNull()
                ApiKeyCheckResult.Valid(
                    label = (dataObj?.get("label") as? JsonPrimitive)?.content,
                    usageUsd = (dataObj?.get("usage") as? JsonPrimitive)?.doubleOrNull,
                    limitUsd = (dataObj?.get("limit") as? JsonPrimitive)?.doubleOrNull,
                    isFreeTier = (dataObj?.get("is_free_tier") as? JsonPrimitive)?.booleanOrNull ?: true
                )
            }
        } catch (e: IOException) {
            ApiKeyCheckResult.NetworkFailure("Network error: ${e.message ?: "unable to reach OpenRouter"}")
        } catch (e: Exception) {
            ApiKeyCheckResult.NetworkFailure("Unexpected error: ${e.message ?: "unknown"}")
        }
    }

    override suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val requestBuilder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/models")
                    .header("HTTP-Referer", APP_REFERER)
                    .header("X-Title", APP_TITLE)
                    .get()
                val cleanKey = apiKey?.let { sanitizeKey(it) }.orEmpty()
                if (cleanKey.isNotBlank()) {
                    requestBuilder.header("Authorization", "Bearer $cleanKey")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException("OpenRouter model discovery failed (HTTP ${response.code}).")
                    }
                    val parsed = json.decodeFromString<OpenRouterModelsResponse>(body)
                    parsed.data
                        .filter { it.isStrictlyFree() && it.isChatTextModel() }
                        .sortedBy { it.name.lowercase() }
                }
            }.onFailure { err ->
                JarvisLogger.w(TAG, "Model discovery failed: ${err.message}")
            }
        }

    override suspend fun sendChatCompletion(
        apiKey: String,
        modelId: String,
        messages: List<ChatMessage>,
        temperature: Double,
        maxTokens: Int
    ): OpenRouterCallResult = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeKey(apiKey)
        if (cleanKey.isBlank()) {
            return@withContext OpenRouterCallResult.Failure(
                httpCode = 401,
                message = "No OpenRouter API key configured. Please add your free key in Settings > AI Engine.",
                kind = FailureKind.INVALID_API_KEY
            )
        }

        val payload = json.encodeToString(
            ChatCompletionRequest(
                model = modelId,
                messages = messages,
                temperature = temperature,
                maxTokens = maxTokens
            )
        )

        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer $cleanKey")
            .header("HTTP-Referer", APP_REFERER)
            .header("X-Title", APP_TITLE)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val startMs = System.currentTimeMillis()
        try {
            httpClient.newCall(request).execute().use { response ->
                val latency = System.currentTimeMillis() - startMs
                val rawBody = response.body?.string().orEmpty()
                val retryAfter = response.header("Retry-After")?.toLongOrNull()

                if (!response.isSuccessful) {
                    val (errCode, serverMsg) = parseErrorObject(rawBody)
                    var cleanError = JarvisLogger.sanitize(
                        serverMsg?.take(220) ?: "HTTP ${response.code}"
                    )
                    if (response.code == 404 && cleanError.contains("data policy", ignoreCase = true)) {
                        cleanError = "$cleanError — Enable free models in openrouter.ai/settings/privacy."
                    }
                    val kind = when (response.code) {
                        401, 403 -> FailureKind.INVALID_API_KEY
                        429 -> FailureKind.RATE_LIMITED
                        402 -> FailureKind.QUOTA_EXHAUSTED
                        404 -> FailureKind.MODEL_UNAVAILABLE
                        in 500..599 -> FailureKind.PROVIDER_ERROR
                        else -> if (errCode == 429) FailureKind.RATE_LIMITED else FailureKind.PROVIDER_ERROR
                    }
                    JarvisLogger.w(TAG, "Model $modelId returned HTTP ${response.code} ($kind): $cleanError")
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = response.code,
                        message = cleanError,
                        kind = kind,
                        retryAfterSeconds = retryAfter
                    )
                }

                // Some OpenRouter responses return HTTP 200 with an embedded "error" object
                val (embeddedCode, embeddedMsg) = parseErrorObject(rawBody)
                if (embeddedMsg != null) {
                    val kind = when (embeddedCode) {
                        429 -> FailureKind.RATE_LIMITED
                        402 -> FailureKind.QUOTA_EXHAUSTED
                        404 -> FailureKind.MODEL_UNAVAILABLE
                        401, 403 -> FailureKind.INVALID_API_KEY
                        else -> FailureKind.PROVIDER_ERROR
                    }
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = embeddedCode,
                        message = JarvisLogger.sanitize(embeddedMsg.take(220)),
                        kind = kind
                    )
                }

                val parsed = runCatching {
                    json.decodeFromString<ChatCompletionResponse>(rawBody)
                }.getOrElse {
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = response.code,
                        message = "Malformed response from provider.",
                        kind = FailureKind.PROVIDER_ERROR
                    )
                }

                val message = parsed.choices.firstOrNull()?.message
                val text = message?.content?.trim().orEmpty()
                if (text.isEmpty()) {
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = response.code,
                        message = "Provider returned an empty response.",
                        kind = FailureKind.EMPTY_RESPONSE
                    )
                }

                OpenRouterCallResult.Success(
                    text = text,
                    modelId = parsed.model ?: modelId,
                    latencyMs = latency
                )
            }
        } catch (e: IOException) {
            JarvisLogger.w(TAG, "Network failure calling $modelId: ${e.message}")
            OpenRouterCallResult.Failure(
                httpCode = null,
                message = "Network error or timeout: ${e.message ?: "connection interrupted"}",
                kind = FailureKind.NETWORK_ERROR
            )
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Unexpected error calling $modelId", e)
            OpenRouterCallResult.Failure(
                httpCode = null,
                message = "Unexpected error: ${e.message ?: "unknown"}",
                kind = FailureKind.PROVIDER_ERROR
            )
        }
    }

    /**
     * Parses OpenRouter error bodies flexibly whether `error.code` is an Int or String,
     * and includes `metadata.raw` when available for actionable diagnostics.
     */
    private fun parseErrorObject(rawBody: String): Pair<Int?, String?> {
        if (rawBody.isBlank()) return null to null
        return runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            val errObj = root["error"] as? JsonObject ?: return null to null
            val codePrimitive = errObj["code"] as? JsonPrimitive
            val intCode = codePrimitive?.intOrNull ?: codePrimitive?.content?.toIntOrNull()
            val message = (errObj["message"] as? JsonPrimitive)?.content
            val metaRaw = (errObj["metadata"] as? JsonObject)?.get("raw")?.jsonPrimitive?.content
            val combined = if (!metaRaw.isNullOrBlank() && message != null && !message.contains(metaRaw)) {
                "$message ($metaRaw)"
            } else {
                message ?: metaRaw
            }
            intCode to combined
        }.getOrDefault(null to null)
    }

    private fun sanitizeKey(raw: String): String {
        return raw
            .replace("\r", "")
            .replace("\n", "")
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .trim()
    }

    companion object {
        private const val TAG = "OpenRouterClient"
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        private const val APP_REFERER = "https://github.com/monusweetgirl19-wq/project-jarvis"
        private const val APP_TITLE = "C.Y.R.U.S. Android Assistant"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
