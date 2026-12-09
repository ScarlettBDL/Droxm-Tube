package com.droxm.tube.data

import java.io.IOException
import java.time.OffsetDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request

/**
 * Novedades de los canales seguidos, leídas del RSS público de cada canal:
 * no necesita cuenta ni clave y trae fecha y vistas.
 */
object Feeds {
    private val ENTRY = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val ID = Regex("<yt:videoId>(.*?)</yt:videoId>")
    private val TITLE = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val PUBLISHED = Regex("<published>(.*?)</published>")
    private val THUMBNAIL = Regex("<media:thumbnail url=\"(.*?)\"")
    private val VIEWS = Regex("<media:statistics views=\"(\\d+)\"")

    suspend fun subscriptions(channels: List<Channel>): List<Video> = coroutineScope {
        val gate = Semaphore(8)
        channels.map { channel ->
            async(Dispatchers.IO) { gate.withPermit { attempt(emptyList()) { fetch(channel) } } }
        }.awaitAll().flatten().sortedByDescending { it.published }.take(120)
    }

    private fun fetch(channel: Channel): List<Video> {
        val request = Request.Builder()
            .url("https://www.youtube.com/feeds/videos.xml?channel_id=${channel.id}").build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return parse(response.body?.string().orEmpty(), channel)
        }
    }

    /** Los Shorts se descartan: el feed los trae mezclados con los videos. */
    fun parse(xml: String, channel: Channel, now: Long = System.currentTimeMillis()): List<Video> =
        ENTRY.findAll(xml).mapNotNull { match ->
            val entry = match.groupValues[1]
            if ("youtube.com/shorts/" in entry) return@mapNotNull null
            val id = ID.find(entry)?.groupValues?.get(1) ?: return@mapNotNull null
            val published = PUBLISHED.find(entry)?.groupValues?.get(1)
                ?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
            val views = VIEWS.find(entry)?.groupValues?.get(1)?.toLongOrNull()
            Video(
                id = id,
                title = unescape(TITLE.find(entry)?.groupValues?.get(1).orEmpty()),
                channel = channel.name,
                channelId = channel.id,
                channelAvatar = channel.avatar,
                details = listOfNotNull(
                    views?.let { "${compact(it)} vistas" },
                    published.takeIf { it > 0 }?.let { ago(it, now) },
                ).joinToString(" · "),
                thumbnail = SearchParser.thumbnailOf(id),
                published = published,
            )
        }.toList()

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
}
