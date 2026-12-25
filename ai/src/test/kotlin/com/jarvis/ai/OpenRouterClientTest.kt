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
    fun `fetchFreeModels filters strictly to zero-priced models`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "data": [
                    {
                      "id": "free/alpha:free",
                      "name": "Alpha Free",
                      "context_length": 32768,
                      "pricing": { "prompt": "0", "completion": "0", "request": "0" }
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
        assertEquals("free/alpha:free", models.first().id)
    }

    @Test
    fun `sendChatCompletion parses success, 429 retry-after, empty response, and sanitizes 401`() = runTest {
        // 1. Success
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "id": "chat-1",
                  "model": "free/alpha:free",
                  "choices": [{ "index": 0, "message": { "role": "assistant", "content": "Good evening, sir." } }]
                }
                """.trimIndent()
            )
        )
        val ok = client.sendChatCompletion("sk-or-v1-secretkey12345", "free/alpha:free", listOf(ChatMessage("user", "Hi")))
        assertTrue(ok is OpenRouterCallResult.Success)
        assertEquals("Good evening, sir.", (ok as OpenRouterCallResult.Success).text)

        // 2. HTTP 429 with Retry-After
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .addHeader("Retry-After", "45")
                .setBody("""{"error":{"code":429,"message":"Rate limited"}}""")
        )
        val rateLimited = client.sendChatCompletion("sk-or-v1-secretkey12345", "free/alpha:free", listOf(ChatMessage("user", "Hi")))
        assertTrue(rateLimited is OpenRouterCallResult.Failure)
        rateLimited as OpenRouterCallResult.Failure
        assertEquals(FailureKind.RATE_LIMITED, rateLimited.kind)
        assertEquals(45L, rateLimited.retryAfterSeconds)

        // 3. HTTP 401 with echoed key -> must be redacted!
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"code":401,"message":"Invalid key sk-or-v1-secretkey12345"}}""")
        )
        val authFail = client.sendChatCompletion("sk-or-v1-secretkey12345", "free/alpha:free", listOf(ChatMessage("user", "Hi")))
        assertTrue(authFail is OpenRouterCallResult.Failure)
        authFail as OpenRouterCallResult.Failure
        assertEquals(FailureKind.INVALID_API_KEY, authFail.kind)
        assertFalse(authFail.message.contains("sk-or-v1-secretkey12345"))

        // 4. Empty completion
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"role":"assistant","content":"   "}}]}""")
        )
        val empty = client.sendChatCompletion("sk-or-v1-secretkey12345", "free/alpha:free", listOf(ChatMessage("user", "Hi")))
        assertTrue(empty is OpenRouterCallResult.Failure)
        assertEquals(FailureKind.EMPTY_RESPONSE, (empty as OpenRouterCallResult.Failure).kind)
    }
}
