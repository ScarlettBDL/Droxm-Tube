package com.droxm.tube.data

import com.droxm.tube.auth.AuthStore
import com.droxm.tube.auth.Session
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Búsqueda y cuenta en la API interna de YouTube. No es oficial: puede cambiar sin aviso. */
object YouTube {
    private const val ORIGIN = "https://www.youtube.com"

    /** Filtro "solo videos" de la búsqueda. */
    private const val ONLY_VIDEOS = "EgIQAQ%3D%3D"

    suspend fun search(query: String, session: Session?): SearchPage = withContext(Dispatchers.IO) {
        SearchParser.parse(request("search", session) { put("query", query).put("params", ONLY_VIDEOS) })
    }

    suspend fun more(continuation: String, session: Session?): SearchPage = withContext(Dispatchers.IO) {
        SearchParser.parse(request("search", session) { put("continuation", continuation) })
    }

    /** Sirve para comprobar que la sesión funciona antes de guardarla. */
    suspend fun accountName(session: Session): String = withContext(Dispatchers.IO) {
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
