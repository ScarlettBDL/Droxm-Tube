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
        val page = SearchParser.parse(request("browse", session) { put("browseId", "FEchannels") })
        page.channels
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

    private class HttpError(val code: Int) : IOException("HTTP $code")

    /** Con la sesión vencida reintenta sin cuenta. */
    private fun request(path: String, session: Session?, fill: JSONObject.() -> Unit): JSONObject {
        fun send(auth: Session?) = JSONObject(post(path, baseBody(auth).apply { fill() }, auth))
        return try {
            send(session)
        } catch (e: HttpError) {
            if (session != null && (e.code == 401 || e.code == 403)) send(null) else throw e
        }
    }

    private fun baseBody(session: Session?): JSONObject {
        val day = SimpleDateFormat("yyyyMMdd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val client = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", "2.$day.00.00")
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
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            if (session != null) {
                connection.setRequestProperty("Cookie", session.cookie)
                connection.setRequestProperty("X-Goog-AuthUser", session.authUser ?: "0")
                AuthStore.authorization(session.cookie, ORIGIN)
                    ?.let { connection.setRequestProperty("Authorization", it) }
            }
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw HttpError(code)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
