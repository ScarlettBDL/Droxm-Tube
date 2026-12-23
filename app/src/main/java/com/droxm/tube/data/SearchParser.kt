package com.droxm.tube.data

import org.json.JSONArray
import org.json.JSONObject

/** Lee las respuestas de InnerTube. Separado de la red para poder probarlo. */
object SearchParser {
    private val RENDERERS = setOf(
        "videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "lockupViewModel",
        "channelRenderer", "gridChannelRenderer", "playlistVideoRenderer",
    )
    private val PLAYLIST_RENDERERS = setOf("gridPlaylistRenderer", "playlistRenderer", "lockupViewModel")
    private val SYSTEM_PLAYLISTS = setOf("LL", "WL", "LM", "HL")

    /** [within] limita la lectura a una parte de la respuesta (p. ej. `secondaryResults`). */
    fun parse(root: JSONObject, within: String? = null): Page {
        val scope = within?.let { key -> find(root, key) } ?: root
        val found = mutableListOf<Pair<String, JSONObject>>()
        walk(scope, found)
        val videos = ArrayList<Video>()
        val channels = ArrayList<Channel>()
        for ((key, node) in found) {
            when (key) {
                "channelRenderer", "gridChannelRenderer" -> channel(node)?.let(channels::add)
                "lockupViewModel" -> lockup(node)?.let(videos::add)
                else -> video(node)?.let(videos::add)
            }
        }
        val tokens = mutableListOf<JSONObject>()
        collect(scope, "continuationCommand", tokens)
        val token = tokens.lastOrNull()?.optString("token")?.ifBlank { null }
        return Page(videos.distinctBy { it.id }, channels.distinctBy { it.id }, token)
    }

    /**
     * Las playlists de la biblioteca de la cuenta. Se descartan las que arma YouTube solo
     * (mixes, Me gusta, Ver más tarde): esas se sincronizan por otro lado o no se pueden editar.
     */
    fun playlists(root: JSONObject): List<RemotePlaylist> {
        val found = mutableListOf<Pair<String, JSONObject>>()
        walk(root, found, PLAYLIST_RENDERERS)
        return found.mapNotNull { (key, node) ->
            val id: String
            val title: String
            if (key == "lockupViewModel") {
                if (node.optString("contentType") != "LOCKUP_CONTENT_TYPE_PLAYLIST") return@mapNotNull null
                id = node.optString("contentId")
                title = node.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                    ?.optJSONObject("title")?.optString("content").orEmpty()
            } else {
                id = node.optString("playlistId")
                title = text(node.optJSONObject("title"))
            }
            if (id.length < 13 || id in SYSTEM_PLAYLISTS || id.startsWith("RD") || title.isBlank()) null
            else RemotePlaylist(id, title)
        }.distinctBy { it.id }
    }

    /** Nombre y foto de un canal, de la respuesta de `browse`. */
    fun header(root: JSONObject): Pair<String?, String?> {
        val meta = find(root, "channelMetadataRenderer")
        val name = meta?.optString("title")?.ifBlank { null }
        val avatar = url(
            meta?.optJSONObject("avatar")?.optJSONArray("thumbnails")?.optJSONObject(0)?.optString("url")
        )
        return name to avatar
    }

    fun accountName(root: JSONObject): String? {
        val headers = mutableListOf<JSONObject>()
        collect(root, "activeAccountHeaderRenderer", headers)
        return headers.firstOrNull()?.let { text(it.optJSONObject("accountName")) }?.ifBlank { null }
    }

    private fun video(r: JSONObject): Video? {
        val id = r.optString("videoId").ifBlank { return null }
        // En las playlists, los videos borrados o privados vienen marcados como no reproducibles.
        if (r.has("isPlayable") && !r.optBoolean("isPlayable", true)) return null
        val owner = r.optJSONObject("ownerText") ?: r.optJSONObject("longBylineText")
            ?: r.optJSONObject("shortBylineText")
        val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val avatar = r.optJSONObject("channelThumbnailSupportedRenderers")
            ?.optJSONObject("channelThumbnailWithLinkRenderer")?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")?.optJSONObject(0)?.optString("url")
            ?: r.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails")?.optJSONObject(0)?.optString("url")
        var duration = text(r.optJSONObject("lengthText"))
        if (duration.isBlank()) {
            duration = text(find(r, "thumbnailOverlayTimeStatusRenderer")?.optJSONObject("text"))
        }
        val views = listOf("shortViewCountText", "viewCountText")
            .map { text(r.optJSONObject(it)) }.firstOrNull { it.isNotBlank() }.orEmpty()
        val details = listOf(views, text(r.optJSONObject("publishedTimeText")))
            .filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { text(r.optJSONObject("videoInfo")).replace(" • ", " · ") }
        return Video(
            id = id,
            title = text(r.optJSONObject("title")),
            channel = text(owner),
            channelId = owner?.let { findString(it, "browseId") }?.takeIf { it.startsWith("UC") },
            channelAvatar = url(avatar?.ifBlank { null }),
            duration = duration,
            details = details,
            thumbnail = url(thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")?.ifBlank { null })
                ?: thumbnailOf(id),
        )
    }

    /** El formato nuevo de YouTube: todo va dentro de `lockupViewModel`. */
    private fun lockup(l: JSONObject): Video? {
        if (l.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = l.optString("contentId").ifBlank { return null }
        val meta = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = meta?.optJSONObject("title")?.optString("content").orEmpty()
        if (title.isBlank()) return null
        val rows = meta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        val parts = ArrayList<List<String>>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                parts += List(row.length()) { text(row.optJSONObject(it)?.optJSONObject("text")) }
                    .filter { it.isNotBlank() }
            }
        }
        val image = meta?.optJSONObject("image")
        return Video(
            id = id,
            title = title,
            channel = parts.getOrNull(0)?.firstOrNull().orEmpty(),
            channelId = findString(image, "browseId")?.takeIf { it.startsWith("UC") },
            channelAvatar = url(findString(image, "url")),
            duration = findString(l.optJSONObject("contentImage"), "text")?.takeIf { ':' in it }.orEmpty(),
            details = parts.drop(1).flatten().joinToString(" · "),
            thumbnail = thumbnailOf(id),
        )
    }

    private fun channel(r: JSONObject): Channel? {
        val id = r.optString("channelId").ifBlank { return null }
        val name = text(r.optJSONObject("title")).ifBlank { return null }
        val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val info = listOf("subscriberCountText", "videoCountText")
            .map { text(r.optJSONObject(it)) }.filter { it.isNotBlank() }.joinToString(" · ")
        return Channel(
            id, name,
            url(thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")?.ifBlank { null }),
            info,
        )
    }

    fun thumbnailOf(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    private fun url(value: String?): String? = value?.takeIf { it.isNotBlank() }
        ?.let { if (it.startsWith("//")) "https:$it" else it }

    /** Un texto de InnerTube viene como `simpleText`, `content` o partido en `runs`. */
    private fun text(node: JSONObject?): String {
        if (node == null) return ""
        (node.opt("simpleText") as? String)?.takeIf { it.isNotBlank() }?.let { return it }
        (node.opt("content") as? String)?.takeIf { it.isNotBlank() }?.let { return it }
        val runs = node.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    }

    private fun walk(node: Any?, out: MutableList<Pair<String, JSONObject>>, keys: Set<String> = RENDERERS) {
        when (node) {
            is JSONObject -> node.keys().forEach { name ->
                val child = node.opt(name)
                if (name in keys && child is JSONObject) out.add(name to child) else walk(child, out, keys)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), out, keys)
        }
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

    /** El primer objeto que cuelga de [key], en cualquier nivel. */
    private fun find(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(key)?.let { return it }
                for (name in node.keys()) find(node.opt(name), key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) find(node.opt(i), key)?.let { return it }
        }
        return null
    }

    /** El primer texto no vacío guardado bajo [key], en cualquier nivel. */
    private fun findString(node: Any?, key: String): String? {
        when (node) {
            is JSONObject -> {
                (node.opt(key) as? String)?.takeIf { it.isNotBlank() }?.let { return it }
                for (name in node.keys()) findString(node.opt(name), key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findString(node.opt(i), key)?.let { return it }
        }
        return null
    }
}
