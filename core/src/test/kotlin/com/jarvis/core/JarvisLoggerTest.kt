package com.jarvis.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class JarvisLoggerTest {

    @Test
    fun `redacts openrouter api keys and bearer tokens`() {
        val raw = "Failed calling with key sk-or-v1-1234567890abcdef and Bearer secret_token_value_123"
        val sanitized = JarvisLogger.sanitize(raw)
        assertFalse(sanitized.contains("sk-or-v1-1234567890abcdef"))
        assertFalse(sanitized.contains("secret_token_value_123"))
        assertEquals("Failed calling with key [REDACTED] and [REDACTED]", sanitized)
    }
}
