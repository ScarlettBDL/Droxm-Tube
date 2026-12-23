package com.droxm.tube.data

import com.droxm.tube.auth.AuthStore
import com.droxm.tube.auth.Session
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Filtros de la búsqueda. Los `params` son los mismos que usa la web. */
enum class SearchFilter(val label: String, val params: String) {
    VIDEOS("Todo", "EgIQAQ%3D%3D"),
    TODAY("Hoy", "EgQIAhAB"),
    WEEK("Esta semana", "EgQIAxAB"),
    SHORT("Cortos", "EgQQARgB"),
    LONG("Largos", "EgQQARgD"),
    VIEWS("Más vistos", "CAMSAhAB"),
    CHANNELS("Canales", "EgIQAg%3D%3D"),
}

/** Búsqueda, recomendaciones y cuenta en la API interna de YouTube. No es oficial: puede cambiar sin aviso. */
object YouTube {
    private const val ORIGIN = "https://www.youtube.com"
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"

    /** Pestaña "Videos" de un canal, de los más nuevos a los más viejos. */
    private const val CHANNEL_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    suspend fun search(query: String, filter: SearchFilter, session: Session?): Page = io {
        SearchParser.parse(request("search", session) { put("query", query).put("params", filter.params) })
    }

    /** Inicio personalizado con cuenta; sin cuenta, lo que YouTube muestre o tendencias. */
    suspend fun home(session: Session?): Page = io {
        val page = SearchParser.parse(request("browse", session) { put("browseId", "FEwhat_to_watch") })
        if (page.videos.isNotEmpty()) page
        else SearchParser.parse(
            request("search", session) { put("query", "tendencias").put("params", SearchFilter.TODAY.params) }
        )
    }

    suspend fun related(videoId: String, session: Session?): Page = io {
        SearchParser.parse(request("next", session) { put("videoId", videoId) }, within = "secondaryResults")
    }

    suspend fun channel(id: String, session: Session?): Page = io {
        val root = request("browse", session) { put("browseId", id).put("params", CHANNEL_VIDEOS) }
        val (name, avatar) = SearchParser.header(root)
        SearchParser.parse(root).copy(title = name, avatar = avatar)
    }

    /** Siguiente página de [path] (`search`, `browse` o `next`). */
    suspend fun more(path: String, token: String, session: Session?): Page = io {
        SearchParser.parse(request(path, session) { put("continuation", token) })
    }

    /** Canales a los que sigue la cuenta de Google. */
    suspend fun accountChannels(session: Session): List<Channel> = io {
        var page = SearchParser.parse(request("browse", session) { put("browseId", "FEchannels") })
        val all = LinkedHashMap<String, Channel>()
        page.channels.forEach { all[it.id] = it }
        var pages = 0
        while (page.continuation != null && pages++ < 20) {
            val token = page.continuation!!
            page = SearchParser.parse(request("browse", session) { put("continuation", token) })
            page.channels.forEach { all[it.id] = it }
        }
        all.values.toList()
    }

    // ------------------------------------------------- Biblioteca de la cuenta (lectura)

    /** Lo leído de una lista de la cuenta; [complete] es false si había más que [limit]. */
    class Fetched(val videos: List<Video>, val complete: Boolean)

    /** Me gusta (`LL`), Ver más tarde (`WL`) o una playlist propia por su id. */
    suspend fun playlistVideos(id: String, session: Session, limit: Int = 300): Fetched =
        browseAll("VL$id", session, limit)

    /** Historial de reproducción de la cuenta, del más reciente al más viejo. */
    suspend fun history(session: Session, limit: Int = 150): Fetched = browseAll("FEhistory", session, limit)

    /** Playlists de la biblioteca de la cuenta, sin sus videos. */
    suspend fun libraryPlaylists(session: Session): List<RemotePlaylist> = io {
        var root = JSONObject(post("browse", baseBody(session).put("browseId", "FEplaylist_aggregation"), session))
        val all = LinkedHashMap<String, RemotePlaylist>()
        var pages = 0
        while (true) {
            SearchParser.playlists(root).forEach { all[it.id] = it }
            val token = SearchParser.parse(root).continuation
            if (token == null || pages++ >= 10) break
            root = JSONObject(post("browse", baseBody(session).put("continuation", token), session))
        }
        all.values.toList()
    }

    private suspend fun browseAll(browseId: String, session: Session, limit: Int): Fetched = io {
        var page = SearchParser.parse(JSONObject(post("browse", baseBody(session).put("browseId", browseId), session)))
        val videos = LinkedHashMap<String, Video>()
        page.videos.forEach { videos[it.id] = it }
        var token = page.continuation
        var pages = 0
        while (token != null && videos.size < limit && pages++ < 30) {
            val next = token
            page = SearchParser.parse(
                JSONObject(post("browse", baseBody(session).put("continuation", next), session))
            )
            page.videos.forEach { videos[it.id] = it }
            token = page.continuation
        }
        Fetched(videos.values.take(limit), complete = token == null && videos.size <= limit)
    }

    // ------------------------------------------------ Biblioteca de la cuenta (escritura)

    suspend fun setLike(videoId: String, on: Boolean, session: Session) = io {
        write(if (on) "like/like" else "like/removelike", session) {
            put("target", JSONObject().put("videoId", videoId))
        }
        Unit
    }

    /** Agrega o quita [videoId] de una playlist propia o de Ver más tarde (`WL`). */
    suspend fun editPlaylist(playlistId: String, videoId: String, add: Boolean, session: Session) = io {
        val action = JSONObject()
        if (add) {
            action.put("action", "ACTION_ADD_VIDEO").put("addedVideoId", videoId)
                .put("dedupeOption", "DEDUPE_OPTION_SKIP")
        } else {
            action.put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID").put("removedVideoId", videoId)
        }
        val response = write("browse/edit_playlist", session) {
            put("playlistId", playlistId).put("actions", JSONArray().put(action))
        }
        val status = response.optString("status")
        if (status.isNotEmpty() && status != "STATUS_SUCCEEDED") throw IOException("YouTube respondió $status")
        Unit
    }

    /** Crea una playlist privada en la cuenta y devuelve su id. */
    suspend fun createPlaylist(title: String, videoIds: List<String>, session: Session): String = io {
        val response = write("playlist/create", session) {
            put("title", title).put("privacyStatus", "PRIVATE")
                .put("videoIds", JSONArray().also { array -> videoIds.forEach(array::put) })
        }
        response.optString("playlistId").ifBlank { throw IOException("YouTube no devolvió el id de la playlist") }
    }

    suspend fun deletePlaylist(playlistId: String, session: Session) = io {
        write("playlist/delete", session) { put("playlistId", playlistId) }
        Unit
    }

    suspend fun setSubscribed(channelId: String, on: Boolean, session: Session) = io {
        write(if (on) "subscription/subscribe" else "subscription/unsubscribe", session) {
            put("channelIds", JSONArray().put(channelId))
                .put("params", if (on) "EgIIAhgA" else "CgIIAhgA")
        }
        Unit
    }

    /**
     * Anota [videoId] en el historial de la cuenta: pide los datos de seguimiento del video y
     * avisa que se empezó a ver, igual que hace la web.
     */
    suspend fun markWatched(videoId: String, session: Session) = io {
        val root = write("player", session) {
            put("videoId", videoId).put("contentCheckOk", true).put("racyCheckOk", true)
        }
        val base = root.optJSONObject("playbackTracking")?.optJSONObject("videostatsPlaybackUrl")
            ?.optString("baseUrl").orEmpty()
        if (base.isBlank()) throw IOException("YouTube no dio la dirección de seguimiento")
        val url = base.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || !(url.host == "youtube.com" || url.host.endsWith(".youtube.com"))) {
            throw IOException("Dirección de seguimiento inesperada")
        }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val cpn = String(CharArray(16) { alphabet[java.security.SecureRandom().nextInt(alphabet.length)] })
        val request = Request.Builder()
            .url(url.newBuilder().setQueryParameter("ver", "2").setQueryParameter("cpn", cpn).build())
            .header("User-Agent", USER_AGENT)
            .header("Cookie", session.cookie)
            .header("Origin", ORIGIN)
            .apply { AuthStore.authorization(session.cookie, ORIGIN)?.let { header("Authorization", it) } }
            .build()
        Http.client.newCall(request).execute().use { if (!it.isSuccessful) throw HttpError(it.code, "seguimiento") }
        Unit
    }

    suspend fun suggestions(query: String): List<String> = io {
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=" +
            Locale.getDefault().language.ifEmpty { "es" } + "&q=" + URLEncoder.encode(query, "UTF-8")
        Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val list = JSONArray(response.body?.string().orEmpty()).getJSONArray(1)
            List(list.length()) { list.getString(it) }
        }
    }

    /** Sirve para comprobar que la sesión funciona antes de guardarla. */
    suspend fun accountName(session: Session): String = io {
        val response = JSONObject(post("account/account_menu", baseBody(session), session))
        SearchParser.accountName(response) ?: throw IOException("YouTube no reconoció la sesión")
    }

    private class HttpError(val code: Int, detail: String = "") :
        IOException(if (detail.isBlank()) "HTTP $code" else "HTTP $code ($detail)")

    /** Escribir en la cuenta exige sesión: si falla, no se reintenta sin cuenta como en las lecturas. */
    private fun write(path: String, session: Session, fill: JSONObject.() -> Unit): JSONObject =
        JSONObject(post(path, baseBody(session).apply { fill() }, session))

    /** Con la sesión vencida reintenta sin cuenta. */
    private fun request(path: String, session: Session?, fill: JSONObject.() -> Unit): JSONObject {
        fun send(auth: Session?) = JSONObject(post(path, baseBody(auth).apply { fill() }, auth))
        return try {
            send(session)
        } catch (e: HttpError) {
            if (session != null && (e.code == 401 || e.code == 403)) send(null) else throw e
        }
    }

    private fun clientVersion(): String {
        val day = SimpleDateFormat("yyyyMMdd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        return "2.$day.00.00"
    }

    private fun baseBody(session: Session?): JSONObject {
        val client = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", clientVersion())
            .put("hl", Locale.getDefault().language.ifEmpty { "es" })
            .put("gl", Locale.getDefault().country.takeIf { it.length == 2 } ?: "AR")
        val context = JSONObject().put("client", client)
        session?.dataSyncId?.let { context.put("user", JSONObject().put("onBehalfOfUser", it)) }
        return JSONObject().put("context", context)
    }

    private fun post(path: String, body: JSONObject, session: Session?): String {
        val connection = URL("$ORIGIN/youtubei/v1/$path?prettyPrint=false").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            // La cookie no tiene que viajar a otro lado que no sea esta dirección.
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Origin", ORIGIN)
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("X-YouTube-Client-Name", "1")
            connection.setRequestProperty("X-YouTube-Client-Version", clientVersion())
            if (session != null) {
                connection.setRequestProperty("Cookie", session.cookie)
                connection.setRequestProperty("X-Goog-AuthUser", session.authUser ?: "0")
                AuthStore.authorization(session.cookie, ORIGIN)
                    ?.let { connection.setRequestProperty("Authorization", it) }
            }
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = runCatching {
                    JSONObject(connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
                        .optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                throw HttpError(code, detail.take(120))
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
