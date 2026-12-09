package com.droxm.tube.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    @Test
    fun removesIllegalCharacters() {
        assertEquals("Hola mundo (720p).mp4", Names.fileName("Hola: mundo/ *?", "720p", "mp4", "id"))
    }

    @Test
    fun usesFallbackWhenTitleIsEmpty() {
        assertEquals("abc123.m4a", Names.fileName("...", "", "m4a", "abc123"))
        assertEquals("abc123.m4a", Names.fileName("   ", "", "m4a", "abc123"))
    }

    @Test
    fun limitsLength() {
        val name = Names.fileName("a".repeat(500), "1080p", "mp4", "id")
        assertEquals(120 + " (1080p).mp4".length, name.length)
        assertTrue(name.endsWith(" (1080p).mp4"))
    }
}
