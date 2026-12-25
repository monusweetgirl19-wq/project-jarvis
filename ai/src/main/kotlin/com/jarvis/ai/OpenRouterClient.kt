package com.jarvis.ai

import com.jarvis.core.JarvisLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface OpenRouterGateway {
    suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>>
    suspend fun sendChatCompletion(
        apiKey: String,
        modelId: String,
        messages: List<ChatMessage>,
        temperature: Double = 0.65,
        maxTokens: Int = 512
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

    override suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val requestBuilder = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/models")
                    .header("HTTP-Referer", APP_REFERER)
                    .header("X-Title", APP_TITLE)
                    .get()
                if (!apiKey.isNullOrBlank()) {
                    requestBuilder.header("Authorization", "Bearer $apiKey")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException("OpenRouter model discovery failed (HTTP ${response.code}).")
                    }
                    val parsed = json.decodeFromString<OpenRouterModelsResponse>(body)
                    parsed.data
                        .filter { it.isStrictlyFree() }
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
        if (apiKey.isBlank()) {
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
            .header("Authorization", "Bearer $apiKey")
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
                    val serverError = runCatching {
                        json.decodeFromString<ChatCompletionResponse>(rawBody).error?.message
                    }.getOrNull()
                    val cleanError = JarvisLogger.sanitize(
                        serverError?.take(180) ?: "HTTP ${response.code}"
                    )
                    val kind = when (response.code) {
                        401, 403 -> FailureKind.INVALID_API_KEY
                        429 -> FailureKind.RATE_LIMITED
                        402 -> FailureKind.QUOTA_EXHAUSTED
                        404 -> FailureKind.MODEL_UNAVAILABLE
                        in 500..599 -> FailureKind.PROVIDER_ERROR
                        else -> FailureKind.PROVIDER_ERROR
                    }
                    JarvisLogger.w(TAG, "Model $modelId returned HTTP ${response.code} ($kind): $cleanError")
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = response.code,
                        message = cleanError,
                        kind = kind,
                        retryAfterSeconds = retryAfter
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

                if (parsed.error != null) {
                    val errCode = parsed.error.code
                    val kind = when (errCode) {
                        429 -> FailureKind.RATE_LIMITED
                        402 -> FailureKind.QUOTA_EXHAUSTED
                        404 -> FailureKind.MODEL_UNAVAILABLE
                        401, 403 -> FailureKind.INVALID_API_KEY
                        else -> FailureKind.PROVIDER_ERROR
                    }
                    return@withContext OpenRouterCallResult.Failure(
                        httpCode = errCode,
                        message = JarvisLogger.sanitize(parsed.error.message ?: "Provider error"),
                        kind = kind
                    )
                }

                val text = parsed.choices.firstOrNull()?.message?.content?.trim().orEmpty()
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

    companion object {
        private const val TAG = "OpenRouterClient"
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        private const val APP_REFERER = "https://github.com/jarvis-android"
        private const val APP_TITLE = "JARVIS Android Assistant"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
