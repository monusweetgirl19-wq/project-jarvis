package com.jarvis.ai

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenRouterClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenRouterClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenRouterClient(baseUrl = server.url("/api/v1").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `validateApiKey checks authenticated key endpoint accurately`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"error":{"message":"User not found.","code":401}}""")
        )
        val bad = client.validateApiKey("sk-or-v1-badkey123456")
        assertTrue(bad is ApiKeyCheckResult.Invalid)
        assertEquals(401, (bad as ApiKeyCheckResult.Invalid).httpCode)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"data":{"label":"jarvis","usage":0.0,"limit":null,"is_free_tier":true}}""")
        )
        val ok = client.validateApiKey("sk-or-v1-goodkey123456")
        assertTrue(ok is ApiKeyCheckResult.Valid)
        assertEquals("jarvis", (ok as ApiKeyCheckResult.Valid).label)
    }

    @Test
    fun `fetchFreeModels filters strictly to zero-priced text chat models`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "data": [
                    {
                      "id": "openrouter/free",
                      "name": "Free Models Router",
                      "pricing": { "prompt": "0", "completion": "0" },
                      "architecture": { "modality": "text+image->text", "output_modalities": ["text"] }
                    },
                    {
                      "id": "google/lyria-4",
                      "name": "Google: Lyria 4",
                      "pricing": { "prompt": "0", "completion": "0" },
                      "architecture": { "modality": "text+audio->text+audio", "output_modalities": ["text", "audio"] }
                    },
                    {
                      "id": "~recursive/flint-latest:free",
                      "name": "Flint Alias",
                      "pricing": { "prompt": "0", "completion": "0" },
                      "architecture": { "modality": "text->text", "output_modalities": ["text"] }
                    },
                    {
                      "id": "sneaky/paid:free",
                      "name": "Sneaky Paid",
                      "pricing": { "prompt": "0.0005", "completion": "0.001" }
                    },
                    {
                      "id": "missing/pricing:free",
                      "name": "No Pricing"
                    }
                  ]
                }
                """.trimIndent()
            )
        )

        val result = client.fetchFreeModels(apiKey = null)
        assertTrue(result.isSuccess)
        val models = result.getOrThrow()
        assertEquals(1, models.size)
        assertEquals("openrouter/free", models.first().id)
    }

    @Test
    fun `sendChatCompletion parses success, 429 retry-after, string error codes, metadata, empty, and sanitizes 401`() = runTest {
        // 1. Success
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "id": "chat-1",
                  "model": "openrouter/free",
                  "choices": [{ "index": 0, "message": { "role": "assistant", "content": "Good evening, sir." } }]
                }
                """.trimIndent()
            )
        )
        val ok = client.sendChatCompletion("sk-or-v1-secretkey12345", "openrouter/free", listOf(ChatMessage("user", "Hi")))
        assertTrue(ok is OpenRouterCallResult.Success)
        assertEquals("Good evening, sir.", (ok as OpenRouterCallResult.Success).text)

        // 2. HTTP 429 with Retry-After + metadata.raw
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .addHeader("Retry-After", "45")
                .setBody("""{"error":{"code":429,"message":"Rate limited","metadata":{"raw":"Provider busy"}}}""")
        )
        val rateLimited = client.sendChatCompletion("sk-or-v1-secretkey12345", "openrouter/free", listOf(ChatMessage("user", "Hi")))
        assertTrue(rateLimited is OpenRouterCallResult.Failure)
        rateLimited as OpenRouterCallResult.Failure
        assertEquals(FailureKind.RATE_LIMITED, rateLimited.kind)
        assertEquals(45L, rateLimited.retryAfterSeconds)
        assertTrue(rateLimited.message.contains("Provider busy"))

        // 3. HTTP 401 with string error code + echoed key -> must still parse & redact!
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"code":"invalid_api_key","message":"Invalid key sk-or-v1-secretkey12345"}}""")
        )
        val authFail = client.sendChatCompletion("sk-or-v1-secretkey12345", "openrouter/free", listOf(ChatMessage("user", "Hi")))
        assertTrue(authFail is OpenRouterCallResult.Failure)
        authFail as OpenRouterCallResult.Failure
        assertEquals(FailureKind.INVALID_API_KEY, authFail.kind)
        assertFalse(authFail.message.contains("sk-or-v1-secretkey12345"))
        assertTrue(authFail.message.contains("[REDACTED]"))

        // 4. Empty completion
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"role":"assistant","content":"   "}}]}""")
        )
        val empty = client.sendChatCompletion("sk-or-v1-secretkey12345", "openrouter/free", listOf(ChatMessage("user", "Hi")))
        assertTrue(empty is OpenRouterCallResult.Failure)
        assertEquals(FailureKind.EMPTY_RESPONSE, (empty as OpenRouterCallResult.Failure).kind)
    }
}
