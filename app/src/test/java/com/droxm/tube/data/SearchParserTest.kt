package com.droxm.tube.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchParserTest {
    @Test
    fun readsVideosAndContinuation() {
        val page = SearchParser.parse(
            JSONObject(
                """
                {"contents":[
                  {"videoRenderer":{"videoId":"abc12345678","title":{"runs":[{"text":"Hola "},{"text":"mundo"}]},
                    "ownerText":{"runs":[{"text":"Canal","navigationEndpoint":{"browseEndpoint":{"browseId":"UC123"}}}]},
                    "lengthText":{"simpleText":"1:02"},
                    "shortViewCountText":{"simpleText":"3 K vistas"},
                    "publishedTimeText":{"simpleText":"hace 1 día"},
                    "thumbnail":{"thumbnails":[{"url":"chica"},{"url":"grande"}]}}},
                  {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"sigue"}}}}
                ]}
                """
            )
        )
        assertEquals(
            Video("abc12345678", "Hola mundo", "Canal", "UC123", null, "1:02", "3 K vistas · hace 1 día", "grande"),
            page.videos.single(),
        )
        assertEquals("sigue", page.continuation)
    }

    @Test
    fun readsLockupViewModel() {
        val page = SearchParser.parse(
            JSONObject(
                """
                {"lockupViewModel":{"contentId":"vid12345678","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                  "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[
                    {"thumbnailBadgeViewModel":{"text":"12:34"}}]}}]}},
                  "metadata":{"lockupMetadataViewModel":{"title":{"content":"Un video"},
                    "image":{"decoratedAvatarViewModel":{"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{
                      "browseEndpoint":{"browseId":"UCabc"}}}}},
                      "avatar":{"avatarViewModel":{"image":{"sources":[{"url":"https://a/b.jpg"}]}}}}},
                    "metadata":{"contentMetadataViewModel":{"metadataRows":[
                      {"metadataParts":[{"text":{"content":"Canal X"}}]},
                      {"metadataParts":[{"text":{"content":"10 K vistas"}},{"text":{"content":"hace 2 días"}}]}]}}}}}}
                """
            )
        )
        assertEquals(
            Video(
                "vid12345678", "Un video", "Canal X", "UCabc", "https://a/b.jpg", "12:34",
                "10 K vistas · hace 2 días", "https://i.ytimg.com/vi/vid12345678/hqdefault.jpg",
            ),
            page.videos.single(),
        )
    }

    @Test
    fun readsChannels() {
        val page = SearchParser.parse(
            JSONObject(
                """{"channelRenderer":{"channelId":"UC9","title":{"simpleText":"Mi canal"},
                   "thumbnail":{"thumbnails":[{"url":"//x/y.jpg"}]},"subscriberCountText":{"simpleText":"@mi"},
                   "videoCountText":{"simpleText":"1,2 M de suscriptores"}}}"""
            )
        )
        assertEquals(Channel("UC9", "Mi canal", "https://x/y.jpg", "@mi · 1,2 M de suscriptores"), page.channels.single())
    }

    @Test
    fun limitsReadingToASection() {
        val root = JSONObject(
            """
            {"results":{"videoRenderer":{"videoId":"principal","title":{"simpleText":"A"}}},
             "secondaryResults":{"compactVideoRenderer":{"videoId":"relacionado","title":{"simpleText":"B"}}}}
            """
        )
        assertEquals("relacionado", SearchParser.parse(root, within = "secondaryResults").videos.single().id)
    }

    @Test
    fun readsChannelHeader() {
        val root = JSONObject(
            """{"metadata":{"channelMetadataRenderer":{"title":"Canal","avatar":{"thumbnails":[{"url":"//a/b.jpg"}]}}}}"""
        )
        assertEquals("Canal" to "https://a/b.jpg", SearchParser.header(root))
    }

    @Test
    fun emptyResponse() {
        val page = SearchParser.parse(JSONObject("{}"))
        assertEquals(emptyList<Video>(), page.videos)
        assertNull(page.continuation)
    }

    @Test
    fun readsPlaylistItemsAndSkipsUnavailableOnes() {
        val page = SearchParser.parse(
            JSONObject(
                """
                {"contents":[
                  {"playlistVideoRenderer":{"videoId":"pl123456789","isPlayable":true,
                    "title":{"runs":[{"text":"Tema uno"}]},
                    "shortBylineText":{"runs":[{"text":"Artista","navigationEndpoint":{"browseEndpoint":{"browseId":"UCart"}}}]},
                    "lengthText":{"simpleText":"3:21"},
                    "videoInfo":{"runs":[{"text":"10 vistas"},{"text":" • "},{"text":"hace 2 años"}]},
                    "thumbnail":{"thumbnails":[{"url":"mini"}]}}},
                  {"playlistVideoRenderer":{"videoId":"gone1234567","isPlayable":false,
                    "title":{"simpleText":"[Video eliminado]"}}},
                  {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"mas"}}}}
                ]}
                """
            )
        )
        val video = page.videos.single()
        assertEquals("pl123456789", video.id)
        assertEquals("Tema uno", video.title)
        assertEquals("Artista", video.channel)
        assertEquals("3:21", video.duration)
        assertEquals("10 vistas · hace 2 años", video.details)
        assertEquals("mas", page.continuation)
    }

    @Test
    fun readsLibraryPlaylistsInBothFormats() {
        val found = SearchParser.playlists(
            JSONObject(
                """
                {"contents":[
                  {"gridPlaylistRenderer":{"playlistId":"PLabcdefghijk1","title":{"runs":[{"text":"Rock"}]}}},
                  {"lockupViewModel":{"contentId":"PLabcdefghijk2","contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST",
                    "metadata":{"lockupMetadataViewModel":{"title":{"content":"Estudio"}}}}},
                  {"lockupViewModel":{"contentId":"vid12345678","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                    "metadata":{"lockupMetadataViewModel":{"title":{"content":"Un video"}}}}},
                  {"gridPlaylistRenderer":{"playlistId":"WL","title":{"simpleText":"Ver más tarde"}}},
                  {"gridPlaylistRenderer":{"playlistId":"RDabcdefghijk3","title":{"simpleText":"Mix"}}}
                ]}
                """
            )
        )
        assertEquals(
            listOf(RemotePlaylist("PLabcdefghijk1", "Rock"), RemotePlaylist("PLabcdefghijk2", "Estudio")),
            found,
        )
    }
}
