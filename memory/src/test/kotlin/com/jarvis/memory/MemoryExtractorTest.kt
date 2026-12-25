package com.jarvis.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExtractorTest {

    @Test
    fun `extracts explicit user facts and ignores questions`() {
        val name = MemoryExtractor.extract("My name is Tony Stark.")
        assertEquals(1, name.size)
        assertTrue(name.first().second.content.contains("Tony Stark"))

        val explicit = MemoryExtractor.extract("Remember that I take my tea without sugar.")
        assertEquals(1, explicit.size)
        assertEquals("I take my tea without sugar", explicit.first().second.content)

        assertTrue(MemoryExtractor.extract("My name is what?").isEmpty())
    }
}
