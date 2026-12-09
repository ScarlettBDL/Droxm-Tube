package com.droxm.tube.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun compactNumbers() {
        assertEquals("999", compact(999))
        assertEquals("1,5 K", compact(1_500))
        assertEquals("2 M", compact(2_000_000))
        assertEquals("120 K", compact(120_400))
    }

    @Test
    fun relativeTime() {
        val hour = 3_600_000L
        assertEquals("hace un momento", ago(1_000, 1_000))
        assertEquals("hace 5 min", ago(0, 5 * 60_000L))
        assertEquals("hace 1 hora", ago(0, hour))
        assertEquals("hace 3 horas", ago(0, 3 * hour))
        assertEquals("hace 2 días", ago(0, 48 * hour))
        assertEquals("hace 2 semanas", ago(0, 15 * 24 * hour))
        assertEquals("hace 1 mes", ago(0, 40 * 24 * hour))
        assertEquals("hace 2 años", ago(0, 800 * 24 * hour))
    }

    @Test
    fun clockFormat() {
        assertEquals("0:05", clock(5_000))
        assertEquals("1:05", clock(65_000))
        assertEquals("1:02:03", clock(3_723_000))
        assertEquals("0:00", clock(-10))
    }

    @Test
    fun codecRoundTrip() {
        val video = Video("id", "Título", "Canal", "UC1", "https://a", "1:00", "1 K vistas", "https://t", 42L)
        assertEquals(video, Codec.video(JSONObject(Codec.toJson(video).toString())))
        val minimal = Video("solo", "Sin más")
        assertEquals(minimal, Codec.video(JSONObject(Codec.toJson(minimal).toString())))
        val channel = Channel("UC1", "Canal", null, "info")
        assertEquals(channel, Codec.channel(JSONObject(Codec.toJson(channel).toString())))
    }
}
