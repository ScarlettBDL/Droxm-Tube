package com.droxm.tube.data

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedsTest {
    private val channel = Channel("UC1", "Canal", "https://a/b.jpg")

    private fun entry(id: String, link: String) = """
        <entry><id>yt:video:$id</id><yt:videoId>$id</yt:videoId><title>Hola &amp; chau</title>
        <link rel="alternate" href="$link"/><published>2024-12-09T10:00:00+00:00</published>
        <media:group><media:thumbnail url="http://i.ytimg.com/vi/$id/hqdefault.jpg" width="480" height="360"/>
        <media:community><media:statistics views="1500"/></media:community></media:group></entry>
    """

    @Test
    fun readsEntriesAndSkipsShorts() {
        val xml = "<feed><title>Canal</title>" +
            entry("abc", "https://www.youtube.com/watch?v=abc") +
            entry("corto", "https://www.youtube.com/shorts/corto") + "</feed>"
        val published = OffsetDateTime.parse("2024-12-09T10:00:00+00:00").toInstant().toEpochMilli()
        val videos = Feeds.parse(xml, channel, now = published + 3 * 3_600_000L)
        val video = videos.single()
        assertEquals("abc", video.id)
        assertEquals("Hola & chau", video.title)
        assertEquals("UC1", video.channelId)
        assertEquals("1,5 K vistas · hace 3 horas", video.details)
        assertEquals(published, video.published)
        assertTrue(video.thumbnail!!.endsWith("/abc/hqdefault.jpg"))
    }
}
