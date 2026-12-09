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
                  {"videoRenderer":{"videoId":"abc","title":{"runs":[{"text":"Hola "},{"text":"mundo"}]},
                    "ownerText":{"runs":[{"text":"Canal"}]},"lengthText":{"simpleText":"1:02"},
                    "shortViewCountText":{"simpleText":"3 K vistas"},
                    "thumbnail":{"thumbnails":[{"url":"chica"},{"url":"grande"}]}}},
                  {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"sigue"}}}}
                ]}
                """
            )
        )
        assertEquals(Video("abc", "Hola mundo", "Canal", "1:02", "3 K vistas", "grande"), page.videos.single())
        assertEquals("sigue", page.continuation)
    }

    @Test
    fun emptyResponse() {
        val page = SearchParser.parse(JSONObject("{}"))
        assertEquals(emptyList<Video>(), page.videos)
        assertNull(page.continuation)
    }
}
