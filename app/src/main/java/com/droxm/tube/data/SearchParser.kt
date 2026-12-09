package com.droxm.tube.data

import org.json.JSONArray
import org.json.JSONObject

data class Video(
    val id: String,
    val title: String,
    val channel: String,
    /** "12:34"; vacío en los directos. */
    val duration: String,
    /** Vistas y antigüedad, ya formateadas por YouTube. */
    val details: String,
    val thumbnail: String?,
)

data class SearchPage(val videos: List<Video>, val continuation: String?)

/** Lee las respuestas de InnerTube. Separado de la red para poder probarlo. */
object SearchParser {
    fun parse(root: JSONObject): SearchPage {
        val renderers = mutableListOf<JSONObject>()
        collect(root, "videoRenderer", renderers)
        val continuations = mutableListOf<JSONObject>()
        collect(root, "continuationCommand", continuations)
        return SearchPage(
            renderers.mapNotNull(::video).distinctBy { it.id },
            continuations.firstNotNullOfOrNull { it.optString("token").ifBlank { null } },
        )
    }

    fun accountName(root: JSONObject): String? {
        val headers = mutableListOf<JSONObject>()
        collect(root, "activeAccountHeaderRenderer", headers)
        return headers.firstOrNull()?.let { text(it.optJSONObject("accountName")) }?.ifBlank { null }
    }

    private fun video(renderer: JSONObject): Video? {
        val id = renderer.optString("videoId").ifBlank { return null }
        val thumbnails = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        return Video(
            id = id,
            title = text(renderer.optJSONObject("title")),
            channel = text(renderer.optJSONObject("ownerText")),
            duration = text(renderer.optJSONObject("lengthText")),
            details = listOf("shortViewCountText", "publishedTimeText")
                .map { text(renderer.optJSONObject(it)) }
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            thumbnail = thumbnails?.optJSONObject(thumbnails.length() - 1)?.optString("url")?.ifBlank { null },
        )
    }

    /** Un texto de InnerTube viene como `simpleText` o partido en `runs`. */
    private fun text(node: JSONObject?): String {
        if (node == null) return ""
        node.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = node.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    }

    private fun collect(node: Any?, key: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> node.keys().forEach { name ->
                val child = node.opt(name)
                if (name == key && child is JSONObject) out.add(child) else collect(child, key, out)
            }
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), key, out)
        }
    }
}
