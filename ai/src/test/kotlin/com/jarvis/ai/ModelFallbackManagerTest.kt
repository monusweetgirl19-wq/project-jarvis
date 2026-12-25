package com.jarvis.ai

import com.jarvis.core.FallbackNotice
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFallbackManagerTest {

    @Test
    fun `isStrictlyFree rejects paid or missing pricing even with free suffix`() {
        val paid = OpenRouterModelInfo(
            id = "fake/model:free",
            pricing = OpenRouterPricing(prompt = "0.0001", completion = "0")
        )
        val missing = OpenRouterModelInfo(id = "missing/model:free", pricing = null)
        val paidRequest = OpenRouterModelInfo(
            id = "req/model:free",
            pricing = OpenRouterPricing(prompt = "0", completion = "0", request = "0.01")
        )
        val trulyFree = OpenRouterModelInfo(
            id = "meta-llama/llama-3.3-70b-instruct:free",
            pricing = OpenRouterPricing(prompt = "0", completion = "0", request = "0")
        )

        assertFalse(paid.isStrictlyFree())
        assertFalse(missing.isStrictlyFree())
        assertFalse(paidRequest.isStrictlyFree())
        assertTrue(trulyFree.isStrictlyFree())
    }

    @Test
    fun `falls back automatically on 429 rate limit and 503 failure`() = runTest {
        var now = 1_000_000L
        val notices = mutableListOf<FallbackNotice>()
        val calls = mutableListOf<String>()

        val fakeGateway = object : OpenRouterGateway {
            override suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>> {
                return Result.success(
                    listOf(
                        OpenRouterModelInfo("m/one:free", "Model Alpha", pricing = OpenRouterPricing("0", "0")),
                        OpenRouterModelInfo("m/two:free", "Model Beta", pricing = OpenRouterPricing("0", "0")),
                        OpenRouterModelInfo("m/three:free", "Model Gamma", pricing = OpenRouterPricing("0", "0")),
                        OpenRouterModelInfo("m/paid", "Paid Model", pricing = OpenRouterPricing("0.5", "1.0"))
                    )
                )
            }

            override suspend fun sendChatCompletion(
                apiKey: String,
                modelId: String,
                messages: List<ChatMessage>,
                temperature: Double,
                maxTokens: Int
            ): OpenRouterCallResult {
                calls += modelId
                return when (modelId) {
                    "m/one:free" -> OpenRouterCallResult.Failure(429, "Rate limit exceeded", FailureKind.RATE_LIMITED, retryAfterSeconds = 120)
                    "m/two:free" -> OpenRouterCallResult.Failure(503, "Upstream down", FailureKind.PROVIDER_ERROR)
                    else -> OpenRouterCallResult.Success("All systems nominal.", modelId, 180L)
                }
            }
        }

        val manager = ModelFallbackManager(
            gateway = fakeGateway,
            clock = { now },
            onFallbackNotice = { notices += it }
        )
        manager.initialize()
        val reply = manager.chatWithFallback("sk-or-test", listOf(ChatMessage("user", "Status?"))).getOrThrow()

        assertEquals("m/three:free", reply.modelUsed)
        assertTrue(reply.fallbackOccurred)
        assertEquals(listOf("m/one:free", "m/two:free", "m/three:free"), calls)
        assertFalse(calls.contains("m/paid"))
        assertEquals(2, notices.size)

        // Next request immediately skips cooled-down models m/one and m/two
        calls.clear()
        val second = manager.chatWithFallback("sk-or-test", listOf(ChatMessage("user", "Again"))).getOrThrow()
        assertEquals("m/three:free", second.modelUsed)
        assertEquals(listOf("m/three:free"), calls)

        // Advance clock past cooldown -> m/one becomes eligible again
        now += 121_000L
        manager.recoverExpiredCooldowns()
        val modelOne = manager.models.value.first { it.id == "m/one:free" }
        assertEquals(ModelHealthStatus.AVAILABLE, modelOne.status)
    }

    @Test
    fun `invalid api key stops immediately without falling back through all models`() = runTest {
        val calls = mutableListOf<String>()
        val fakeGateway = object : OpenRouterGateway {
            override suspend fun fetchFreeModels(apiKey: String?): Result<List<OpenRouterModelInfo>> =
                Result.success(
                    listOf(
                        OpenRouterModelInfo("m/one:free", "One", pricing = OpenRouterPricing("0", "0")),
                        OpenRouterModelInfo("m/two:free", "Two", pricing = OpenRouterPricing("0", "0"))
                    )
                )

            override suspend fun sendChatCompletion(
                apiKey: String,
                modelId: String,
                messages: List<ChatMessage>,
                temperature: Double,
                maxTokens: Int
            ): OpenRouterCallResult {
                calls += modelId
                return OpenRouterCallResult.Failure(401, "Invalid API key", FailureKind.INVALID_API_KEY)
            }
        }

        val manager = ModelFallbackManager(fakeGateway)
        val result = manager.chatWithFallback("bad-key", listOf(ChatMessage("user", "Hi")))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(1, calls.size)
    }

    @Test
    fun `priority reordering moves model to top`() = runTest {
        val fakeGateway = object : OpenRouterGateway {
            override suspend fun fetchFreeModels(apiKey: String?) = Result.success(
                listOf(
                    OpenRouterModelInfo("a/first:free", "First", pricing = OpenRouterPricing("0", "0")),
                    OpenRouterModelInfo("b/second:free", "Second", pricing = OpenRouterPricing("0", "0"))
                )
            )
            override suspend fun sendChatCompletion(
                apiKey: String, modelId: String, messages: List<ChatMessage>, temperature: Double, maxTokens: Int
            ) = OpenRouterCallResult.Success("ok", modelId, 10L)
        }
        val manager = ModelFallbackManager(fakeGateway)
        manager.refreshFreeModels(null)
        manager.moveModelPriority("b/second:free", -1)
        assertEquals("b/second:free", manager.models.value.first().id)
    }
}
