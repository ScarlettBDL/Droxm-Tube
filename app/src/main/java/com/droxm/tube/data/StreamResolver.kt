// Resolutor propio inspirado en BitChord (GPL-3.0): pide video y audio a InnerTube.
package com.droxm.tube.data

import android.webkit.CookieManager
import com.droxm.tube.auth.AuthStore
import com.droxm.tube.auth.Session
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Un formato ya resuelto. [height] es 0 en el audio. */
data class Media(
    val url: String,
    val mimeType: String,
    val height: Int,
    val kbps: Int,
    val contentLength: Long?,
    val userAgent: String,
    val origin: String?,
) {
    val headers: Map<String, String>
        get() = buildMap {
            put("User-Agent", userAgent)
            origin?.let {
                put("Origin", it)
                put("Referer", "$it/")
            }
        }
}

/** Todo lo reproducible de un video: una pista por resolución y el mejor audio. */
data class Streams(
    val videos: List<Media>,
    val audio: Media,
    /** El mejor audio AAC en MP4: lo que se puede guardar o unir a un MP4 en cualquier equipo. */
    val audioM4a: Media? = null,
    /** Video con audio ya unidos (itag 18, 360p): último recurso para descargar. */
    val muxed: Media? = null,
    /** Solo al resolver para descargar: videos H.264 del más alto permitido hacia abajo. */
    val h264Candidates: List<Media> = emptyList(),
    /** Solo al resolver para descargar: audios AAC en MP4, del mejor al peor. */
    val m4aCandidates: List<Media> = emptyList(),
) {
    /** El mejor video H.264 que no pase de [wanted]: es lo que MediaMuxer guarda en un MP4 sin problemas. */
    fun h264(wanted: Int): Media? =
        videos.filter { "avc1" in it.mimeType && it.height <= wanted }.maxByOrNull { it.height }

    val heights: List<Int> get() = videos.map { it.height }.sortedDescending()

    /** La resolución más alta que no pase de [wanted]; si todas pasan, la más baja. */
    fun video(wanted: Int): Media =
        videos.filter { it.height <= wanted }.maxByOrNull { it.height } ?: videos.minBy { it.height }
}

/**
 * Convierte un `videoId` en URLs que ExoPlayer puede reproducir. YouTube entrega
 * el video y el audio separados; el reproductor los une.
 */
object StreamResolver {
    /** Sesión activa; la usan los clientes web. */
    @Volatile
    var session: Session? = null

    private const val ORIGIN = "https://www.youtube.com"
    private const val TTL_MS = 60 * 60 * 1000L
    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

    private data class Client(
        val name: String,
        val version: String,
        val userAgent: String,
        val origin: String?,
        val id: Int,
        val androidSdk: Int? = null,
        val params: String? = null,
    )

    private val ANDROID_VR = Client(
        "ANDROID_VR", "1.65.10",
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        null, 28, 32,
    )
    private val ANDROID_TESTSUITE = Client(
        "ANDROID_TESTSUITE", "1.9",
        "com.google.android.youtube/1.9 (Linux; U; Android 11) gzip",
        null, 30, 30, "2AMB",
    )
    private val IOS = Client(
        "IOS", "21.26.4",
        "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        null, 5,
    )
    private val ANDROID = Client(
        "ANDROID", "21.26.364",
        "com.google.android.youtube/21.26.364 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        null, 3, 35,
    )
    private val WEB = Client("WEB", "2.20250101.00.00", WEB_UA, "https://www.youtube.com", 1)

    /** Cliente de TV (el `tv_downgraded` de yt-dlp): acepta la cookie y no pide PO token. */
    private val TV = Client(
        "TVHTML5", "5.20260707", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
        "https://www.youtube.com", 7,
    )

    private class Cached(val streams: Streams, val at: Long)
    private val cache = ConcurrentHashMap<String, Cached>()
    private val locks = ConcurrentHashMap<String, Any>()

    /** Token de visitante: sin él, YouTube responde "inicia sesión" a muchos videos. */
    @Volatile
    private var visitorId: String? = null

    @Volatile
    private var visitorTried = false
    private val visitorLock = Any()

    fun forget() {
        cache.clear()
        if (visitorId == null) visitorTried = false
    }

    /** Resoluciones ya conocidas de un video, para el selector de calidad. */
    fun heightsFor(videoId: String): List<Int> = cache[videoId]?.streams?.heights.orEmpty()

    /**
     * Bloqueante: la usa el `ResolvingDataSource` de ExoPlayer. Video y audio se
     * piden en paralelo, así que se resuelve de a uno por video.
     */
    fun resolveBlocking(videoId: String, wanted: Int): Streams =
        synchronized(locks.getOrPut(videoId) { Any() }) { resolveLocked(videoId, wanted) }

    private fun resolveLocked(videoId: String, wanted: Int): Streams {
        cache[videoId]?.let { if (System.currentTimeMillis() - it.at < TTL_MS) return it.streams }
        blocked[videoId]?.let { if (it.until > System.currentTimeMillis()) throw IOException(it.message) }
        var last: Exception? = null
        val visitor = visitorId()
        val gvsToken = visitor?.let { PoToken.mint(it) }
        val playerToken = if (gvsToken != null) PoToken.mint(videoId) else null
        PlayLog.w(
            "resolve",
            "$videoId potoken=${if (gvsToken != null && playerToken != null) "ok" else "no"} " +
                "sesion=${if (session != null) "si" else "no"}",
        )
        val reasons = mutableListOf<String>()
        val webReasons = mutableListOf<String>()
        val tokens = if (gvsToken != null && playerToken != null) Tokens(visitor, gvsToken, playerToken) else null
        var partial: Partial? = null
        for (client in clients()) {
            val t0 = System.currentTimeMillis()
            try {
                val own = tokens?.takeIf { client !== TV }?.let { forClient(client, it) }
                val streams = ask(client, videoId, own)
                val video = streams?.let { probe(it.video(wanted), "video") }
                val audio = streams?.let { probe(it.audio, "audio") }
                val ok = video != null && audio != null && video.ok && audio.ok
                PlayLog.w(
                    "resolve",
                    "$videoId ${client.name}: alturas=${streams?.heights} " +
                        "probe=${if (ok) "ok" else "no"} " +
                        "${video?.detail.orEmpty()} ${audio?.detail.orEmpty()} " +
                        "(${System.currentTimeMillis() - t0} ms)",
                )
                if (streams != null && ok) {
                    cache[videoId] = Cached(streams, System.currentTimeMillis())
                    return streams
                }
                if (streams != null && partial == null && video!!.startOk && audio!!.startOk) {
                    partial = Partial(streams, client)
                }
                demote(client)
            } catch (e: Exception) {
                PlayLog.w("resolve", "$videoId ${client.name}: ${e.message} (${System.currentTimeMillis() - t0} ms)")
                demote(client)
                reasons += "${client.name}: ${e.message}"
                if (client.origin != null) webReasons += "${client.name}: ${e.message}"
                if (session == null || client.origin != null) last = e
            }
        }
        // Nadie pasó la prueba completa, pero una URL respondió al principio: ExoPlayer pide
        // rangos chicos y puede andar. Se cachea poco para volver a intentar pronto.
        partial?.let {
            PlayLog.w("resolve", "$videoId sin prueba completa; se prueba con ${it.client.name}")
            cache[videoId] = Cached(it.streams, System.currentTimeMillis() - TTL_MS + 2 * 60 * 1000L)
            return it.streams
        }
        // Con sesión, lo que cuenta es lo que dijeron los clientes que mandan la cookie.
        val loginNeeded = (if (session != null) webReasons else reasons).any { reason ->
            LOGIN_HINTS.any { reason.contains(it, ignoreCase = true) }
        }
        val message = when {
            loginNeeded && session != null -> SESSION_REJECTED_MESSAGE
            loginNeeded -> LOGIN_NEEDED_MESSAGE
            else -> last?.message?.let { "No se pudo obtener el video: $it" } ?: NO_VIDEO_MESSAGE
        }
        PlayLog.w("resolve", "$videoId sin video: ${reasons.joinToString(" | ")}")
        blocked[videoId] = Blocked(System.currentTimeMillis() + BLOCK_MS, message)
        throw IOException(message)
    }

    /** Lo que se baja: video H.264 y audio AAC para unir, o el MP4 que ya trae las dos pistas. */
    class DownloadPlan(val video: Media?, val audio: Media?, val muxed: Media?)

    /**
     * Resuelve para guardar en el equipo. A diferencia de la reproducción, acá se prueba en
     * googlevideo el formato exacto que se va a bajar (con repuestos de cada tipo) y se sigue
     * con el próximo cliente si no pasa; el MP4 de 360p, que no pide PO token, es el último
     * recurso. No se cachea ni se bloquea el video, para poder reintentar enseguida.
     */
    fun resolveForDownload(videoId: String, wanted: Int, audioOnly: Boolean): DownloadPlan {
        val visitor = visitorId()
        val gvsToken = visitor?.let { PoToken.mint(it) }
        val playerToken = if (gvsToken != null) PoToken.mint(videoId) else null
        val tokens = if (gvsToken != null && playerToken != null) Tokens(visitor, gvsToken, playerToken) else null
        PlayLog.w(
            "descarga",
            "$videoId resuelve ${if (audioOnly) "audio" else "video <=${wanted}p"} " +
                "potoken=${if (tokens != null) "ok" else "no"} sesion=${if (session != null) "si" else "no"}",
        )
        fun firstGood(client: Client, list: List<Media>, label: String): Media? {
            for (media in list) {
                val result = probe(media, label)
                PlayLog.w("descarga", "$videoId ${client.name} ${media.mimeType.substringBefore(';')} ${media.height}p ${result.detail}")
                if (result.ok) return media
            }
            return null
        }
        var muxed: Media? = null
        val notes = mutableListOf<String>()
        val loginReasons = mutableListOf<String>()
        for (client in clients()) {
            val t0 = System.currentTimeMillis()
            try {
                val own = tokens?.takeIf { client !== TV }?.let { forClient(client, it) }
                val streams = ask(client, videoId, own, wanted)
                if (streams == null) {
                    notes += "${client.name}: sin formatos"
                    continue
                }
                val audio = firstGood(client, streams.m4aCandidates, "audio")
                if (audioOnly) {
                    if (audio != null) return DownloadPlan(null, audio, null)
                } else if (audio != null) {
                    val video = firstGood(client, streams.h264Candidates, "video")
                    if (video != null) return DownloadPlan(video, audio, null)
                }
                if (!audioOnly && muxed == null) {
                    streams.muxed?.let { m ->
                        val result = probe(m, "mp4")
                        PlayLog.w("descarga", "$videoId ${client.name} 360p con audio ${result.detail}")
                        if (result.ok) muxed = m
                    }
                }
                notes += "${client.name}: 403"
                PlayLog.w("descarga", "$videoId ${client.name} sin formato que pase (${System.currentTimeMillis() - t0} ms)")
            } catch (e: Exception) {
                PlayLog.w("descarga", "$videoId ${client.name}: ${e.message} (${System.currentTimeMillis() - t0} ms)")
                notes += "${client.name}: ${e.message}"
                if (session == null || client.origin != null) loginReasons += e.message.orEmpty()
            }
        }
        muxed?.let { return DownloadPlan(null, null, it) }
        val loginNeeded = loginReasons.any { reason -> LOGIN_HINTS.any { reason.contains(it, ignoreCase = true) } }
        val message = when {
            loginNeeded && session != null -> SESSION_REJECTED_MESSAGE
            loginNeeded -> LOGIN_NEEDED_MESSAGE
            else -> "YouTube bloqueó todas las URLs (${notes.joinToString("; ")})"
        }
        // Un bloqueo puede ser pasajero (muchos pedidos seguidos): ese sí vale la pena reintentarlo.
        throw if (loginNeeded) IOException(message) else NoUsableUrl(message)
    }

    /** Ningún cliente dio una URL que googlevideo aceptara. */
    class NoUsableUrl(message: String) : IOException(message)

    /** Con sesión, el token de la URL de un cliente web va atado a la cuenta, no al visitante. */
    private fun forClient(client: Client, tokens: Tokens): Tokens {
        val account = session?.dataSyncId
        if (client.origin == null || account == null) return tokens
        val gvs = PoToken.mint(account) ?: return tokens
        return Tokens(tokens.visitor, gvs, tokens.player)
    }

    private fun demote(client: Client) {
        demoted[client.name] = System.currentTimeMillis() + DEMOTE_MS
    }

    private const val PROBE_AT = 1_572_864L

    /**
     * googlevideo corta con 403 los pedidos que pasan del primer MB (y a veces desde el byte 0)
     * cuando la URL exige PO token. Antes de elegir una URL se piden 1 KB del principio y 1 KB
     * lejos del principio (cerca del final si el archivo es chico). Siempre se prueba: un archivo
     * chico o de largo desconocido no es garantía de que funcione.
     */
    private class Probe(val startOk: Boolean, val farOk: Boolean, val detail: String) {
        val ok get() = startOk && farOk
    }

    /** Resultado de probar un formato: código HTTP del principio y de un punto lejano. */
    private fun probe(stream: Media, label: String): Probe {
        val length = stream.contentLength
        val far = if (length != null) minOf(PROBE_AT, maxOf(0L, length - 1024)) else PROBE_AT
        val results = listOf(0L, far).distinct().map { at ->
            try {
                val request = Request.Builder().url(stream.url)
                    .header("Range", "bytes=$at-${at + 1023}")
                    .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
                    .build()
                Http.client.newCall(request).execute().use { it.code }
            } catch (e: IOException) {
                -1 // sin red no se puede juzgar; que decida el reproductor
            }
        }
        fun good(code: Int) = code in 200..299 || code == 416 || code == -1
        return Probe(
            startOk = good(results.first()),
            farOk = results.all(::good),
            detail = "$label=${results.joinToString("/")}",
        )
    }

    /** Una URL que pasó el principio pero no la lectura lejana; se usa si nada pasa completo. */
    private class Partial(val streams: Streams, val client: Client)

    /** Videos para los que ningún cliente dio una URL que pasara la prueba: no se reintenta enseguida. */
    private class Blocked(val until: Long, val message: String)
    private val blocked = ConcurrentHashMap<String, Blocked>()
    private const val BLOCK_MS = 45_000L
    private const val NO_VIDEO_MESSAGE = "YouTube no dio un video que se pueda reproducir"
    private const val LOGIN_NEEDED_MESSAGE =
        "Este video pide iniciar sesión (edad o verificación). Iniciá sesión desde el ícono de cuenta."
    private const val SESSION_REJECTED_MESSAGE =
        "YouTube no aceptó tu sesión para este video. Cerrá sesión y volvé a entrar desde el ícono de " +
            "cuenta; si sigue igual, copiá el registro (Ver registro)."

    /** Partes de los avisos de YouTube que piden sesión, en inglés o en español. */
    private val LOGIN_HINTS = listOf("sign in", "inicia sesi", "iniciar sesi", "confirm", "confirma", "bot", "edad")

    /**
     * La cookie con la que se pide. Si el navegador interno guarda otra de la misma cuenta, se usa
     * esa: es la que YouTube rotó más tarde y la vieja puede haber quedado sin efecto.
     */
    private fun cookieFor(active: Session): String {
        val live = runCatching { CookieManager.getInstance().getCookie(ORIGIN) }.getOrNull()
        if (live.isNullOrBlank() || !AuthStore.hasApiSid(live)) return active.cookie
        return if (AuthStore.sameAccount(live, active.cookie)) live else active.cookie
    }

    /** El cliente que debe acompañar la descarga de bytes de [url]. */
    fun mediaHeadersFor(url: String): Map<String, String> = clientFor(url).let { client ->
        buildMap {
            put("User-Agent", client.userAgent)
            client.origin?.let {
                put("Origin", it)
                put("Referer", "$it/")
            }
        }
    }

    /** Tamaño máximo de rango que googlevideo sirve sin frenar. */
    fun rangeBytesFor(url: String): Long {
        val name = clientNameOf(url)?.uppercase(Locale.ROOT)
        return if (name == "ANDROID_VR" || name?.startsWith("TVHTML5_SIMPLY") == true) {
            512L * 1024
        } else {
            1024L * 1024
        }
    }

    /** googlevideo rechazó la URL: se olvida lo cacheado para que la próxima resuelva de nuevo. */
    fun onPlaybackRefused(url: String, code: Int) {
        cache.clear()
        if (clientNameOf(url) != null) {
            val client = clientFor(url)
            demoted[client.name] = System.currentTimeMillis() + DEMOTE_MS
            if (client.origin != null) Solver.forget()
        }
        // Un visitante marcado como bot es una causa posible; se pide otro.
        visitorId = null
        visitorTried = false
    }

    /** Clientes cuya URL googlevideo rechazó hace poco: van al final un rato. */
    private val demoted = ConcurrentHashMap<String, Long>()
    private const val DEMOTE_MS = 60 * 1000L

    private fun clients(): List<Client> {
        // ANDROID_VR entrega todas las calidades con URL directa. Si no puede (edad,
        // videos para chicos), con sesión siguen los clientes que aceptan la cookie.
        val list = mutableListOf(ANDROID_VR)
        if (session != null) {
            list += TV
            list += WEB
        }
        list += IOS
        list += ANDROID
        list += ANDROID_TESTSUITE
        if (session == null) list += WEB
        val now = System.currentTimeMillis()
        val (bad, good) = list.partition { (demoted[it.name] ?: 0L) > now }
        return good + bad
    }

    private class Tokens(val visitor: String?, val gvs: String, val player: String)

    private fun ask(client: Client, videoId: String, tokens: Tokens?, wanted: Int? = null): Streams? {
        val web = client.origin != null
        val timestamp = if (web) Solver.signatureTimestamp(playerFor(client)) else null
        val body = JSONObject()
            .put("context", context(client, tokens?.visitor))
            .apply {
                tokens?.let {
                    put("serviceIntegrityDimensions", JSONObject().put("poToken", it.player))
                }
            }
            .apply {
                timestamp?.let {
                    val playback = JSONObject().put("signatureTimestamp", it)
                        .put("html5Preference", "HTML5_PREF_WANTS")
                    put("playbackContext", JSONObject().put("contentPlaybackContext", playback))
                }
            }
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .apply { client.params?.let { put("params", it) } }

        // Cada cliente web pregunta en su propio dominio: el origen firmado tiene que coincidir.
        val connection = URL("${client.origin ?: ORIGIN}/youtubei/v1/player?prettyPrint=false")
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", client.userAgent)
            connection.setRequestProperty("X-YouTube-Client-Name", client.id.toString())
            connection.setRequestProperty("X-YouTube-Client-Version", versionFor(client))
            connection.setRequestProperty("Accept-Language", "es-AR,es;q=0.9,en;q=0.8")
            visitorId()?.let { connection.setRequestProperty("X-Goog-Visitor-Id", it) }
            client.origin?.let {
                connection.setRequestProperty("Origin", it)
                connection.setRequestProperty("Referer", "$it/")
            }
            // La cookie solo tiene sentido en los clientes web; los nativos
            // autentican de otra forma y no la necesitan para reproducir.
            val active = session
            if (active != null && client.origin != null) {
                val cookie = cookieFor(active)
                connection.setRequestProperty("Cookie", cookie)
                connection.setRequestProperty("X-Origin", client.origin)
                connection.setRequestProperty("X-Goog-AuthUser", active.authUser ?: "0")
                AuthStore.authorization(cookie, client.origin)
                    ?.let { connection.setRequestProperty("Authorization", it) }
            }
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("HTTP $code")
            return parse(JSONObject(text), videoId, client, tokens?.gvs, wanted)
        } finally {
            connection.disconnect()
        }
    }

    private fun context(client: Client, visitorData: String? = null): JSONObject {
        val json = JSONObject()
            .put("clientName", client.name)
            .put("clientVersion", versionFor(client))
            .put("hl", Locale.getDefault().language.ifEmpty { "es" })
            .put("gl", Locale.getDefault().country.takeIf { it.length == 2 } ?: "AR")
            .put("userAgent", client.userAgent)
        visitorData?.let { json.put("visitorData", it) }
        client.androidSdk?.let {
            json.put("androidSdkVersion", it).put("osName", "Android")
                .put("osVersion", if (it == 30) "11" else "15")
        }
        if (client.name == "IOS") json.put("deviceModel", "iPhone16,2")
        val context = JSONObject().put("client", json)
        session?.let { active ->
            // yt-dlp no manda `onBehalfOfUser`; en TV puede hacer que YouTube rechace el pedido.
            if (client.origin != null && client !== TV) {
                active.dataSyncId?.let { context.put("user", JSONObject().put("onBehalfOfUser", it)) }
            }
        }
        return context
    }

    private fun parse(root: JSONObject, videoId: String, client: Client, pot: String?, wanted: Int? = null): Streams? {
        val status = root.optJSONObject("playabilityStatus")
        val state = status?.optString("status").orEmpty()
        if (state.isNotEmpty() && state != "OK") {
            val reason = status?.optString("reason").orEmpty()
            throw IOException(reason.ifBlank { state })
        }
        val data = root.optJSONObject("streamingData") ?: return null
        val adaptive = mutableListOf<JSONObject>()
        collectFormats(data.optJSONArray("adaptiveFormats"), adaptive)
        val muxed = mutableListOf<JSONObject>()
        collectFormats(data.optJSONArray("formats"), muxed)

        fun mime(format: JSONObject) = format.optString("mimeType")
        fun bitrate(format: JSONObject) = format.optLong("bitrate")
        fun usable(format: JSONObject) =
            format.has("url") || format.has("signatureCipher") || format.has("cipher")
        // "1080p60" -> 1080: en los videos verticales `height` no es la calidad.
        fun quality(format: JSONObject) =
            format.optString("qualityLabel").substringBefore('p').toIntOrNull() ?: format.optInt("height")
        // H.264 anda en cualquier equipo; VP9 cubre lo que pasa de 1080p; AV1 al final.
        fun codecRank(format: JSONObject) = when {
            "avc1" in mime(format) -> 2
            "vp9" in mime(format) || "vp09" in mime(format) -> 1
            else -> 0
        }

        // Un formato por resolución, elegido antes de descifrar.
        val videos = adaptive.filter { mime(it).startsWith("video/") && usable(it) && quality(it) > 0 }
            .groupBy(::quality)
            .map { (_, group) -> group.maxWith(compareBy<JSONObject>({ codecRank(it) }, { bitrate(it) })) }
            .toMutableList()
        val audios = adaptive.filter { mime(it).startsWith("audio/") && usable(it) }
        // Con varios idiomas, la pista original.
        val original = audios.filter { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") != false }
            .ifEmpty { audios }
        var audio = original.maxByOrNull(::bitrate)
        // Último recurso: itag 18 (360p con audio incluido), sirve para las dos pistas.
        val fallback = muxed.firstOrNull { it.optInt("itag") == 18 && usable(it) }
        if (videos.isEmpty()) fallback?.let { videos += it }
        if (audio == null) audio = fallback
        if (videos.isEmpty() || audio == null) return null

        // El AAC en MP4 y el itag 18 solo sirven para descargar, pero se descifran junto con el resto.
        val m4a = original.filter { mime(it).startsWith("audio/mp4") }.maxByOrNull(::bitrate)
        val extras = listOfNotNull(
            m4a?.takeIf { it !== audio },
            fallback?.takeIf { f -> f !== audio && videos.none { it === f } },
        )
        // Para descargar se piden además varios H.264 y AAC de repuesto: cada formato puede
        // exigir PO token por su cuenta, y con uno solo un 403 tira abajo toda la descarga.
        val dlVideos = if (wanted == null) emptyList() else {
            val h264 = adaptive.filter { mime(it).startsWith("video/") && "avc1" in mime(it) && usable(it) && quality(it) > 0 }
                .groupBy(::quality).map { (_, group) -> group.maxBy(::bitrate) }
            h264.filter { quality(it) <= wanted }.sortedByDescending(::quality)
                .ifEmpty { h264.sortedBy(::quality) }.take(3)
        }
        val dlAudios = if (wanted == null) emptyList() else {
            original.filter { mime(it).startsWith("audio/mp4") }.sortedByDescending(::bitrate).take(2)
        }
        val picked = (videos + audio + extras + dlVideos + dlAudios).distinct()
        val urls = if (client.origin != null) {
            Solver.urls(playerFor(client), picked)
        } else {
            picked.map { format -> format.optString("url").takeIf { it.isNotBlank() && it != "null" } }
        }

        fun withPot(url: String) =
            if (pot == null || url.contains("pot=")) url
            else url + "&pot=" + java.net.URLEncoder.encode(pot, "UTF-8")

        fun media(format: JSONObject, url: String, height: Int) = Media(
            url = withPot(url),
            mimeType = mime(format),
            height = height,
            kbps = (bitrate(format) / 1000).toInt(),
            contentLength = format.optString("contentLength").toLongOrNull(),
            userAgent = client.userAgent,
            origin = client.origin,
        )

        val solvedVideos = videos.zip(urls).mapNotNull { (format, url) ->
            url?.let { media(format, it, quality(format)) }
        }
        fun urlOf(format: JSONObject?): String? = format?.let { f ->
            picked.indexOf(f).takeIf { it >= 0 }?.let { urls.getOrNull(it) }
        }
        val solvedAudio = urlOf(audio)?.let { media(audio, it, 0) }
        val solvedM4a = m4a?.let { f -> urlOf(f)?.let { media(f, it, 0) } }
        val solvedMuxed = fallback?.let { f ->
            urlOf(f)?.let { media(f, it, quality(f).takeIf { h -> h > 0 } ?: 360) }
        }
        if (solvedVideos.isEmpty() || solvedAudio == null) {
            PlayLog.w("resolve", "$videoId ${client.name}: sin URLs directas sabr=${data.has("serverAbrStreamingUrl")}")
            return null
        }
        val h264Candidates = dlVideos.mapNotNull { f -> urlOf(f)?.let { media(f, it, quality(f)) } }
        val m4aCandidates = dlAudios.mapNotNull { f -> urlOf(f)?.let { media(f, it, 0) } }
        return Streams(solvedVideos, solvedAudio, solvedM4a, solvedMuxed, h264Candidates, m4aCandidates)
    }

    private fun playerFor(client: Client) = if (client === TV) Solver.TV_PLAYER else Solver.WEB_PLAYER

    private fun collectFormats(array: JSONArray?, out: MutableList<JSONObject>) {
        if (array == null) return
        for (i in 0 until array.length()) array.optJSONObject(i)?.let(out::add)
    }

    private fun clientFor(url: String): Client {
        val name = clientNameOf(url)?.uppercase(Locale.ROOT)
        return when {
            name == null -> WEB
            name == "ANDROID_VR" -> ANDROID_VR
            name == "ANDROID_TESTSUITE" -> ANDROID_TESTSUITE
            name.startsWith("ANDROID") -> ANDROID
            name.startsWith("IOS") -> IOS
            name == "TVHTML5" -> TV
            name.startsWith("WEB") || name == "MWEB" -> WEB
            else -> IOS
        }
    }

    private fun visitorId(): String? {
        visitorId?.let { return it }
        synchronized(visitorLock) {
            visitorId?.let { return it }
            if (visitorTried) return null
            visitorTried = true
            return fetchVisitorId().also { visitorId = it }
        }
    }

    /**
     * Pide un `visitorData` nuevo. Es un pedido chico (unos 800 bytes) y se
     * hace una sola vez por proceso; el valor se manda como encabezado en cada
     * consulta a `player`.
     */
    private fun fetchVisitorId(): String? = runCatching {
        val body = JSONObject().put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", versionFor(WEB))
                    .put("hl", Locale.getDefault().language.ifEmpty { "es" })
                    .put("gl", Locale.getDefault().country.takeIf { it.length == 2 } ?: "AR")
                    .put("userAgent", WEB_UA),
            ),
        )
        val connection = URL("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", WEB_UA)
            connection.setRequestProperty("Origin", "https://www.youtube.com")
            connection.setRequestProperty("Referer", "https://www.youtube.com/")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            if (connection.responseCode !in 200..299) return null
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            JSONObject(text).optJSONObject("responseContext")
                ?.optString("visitorData")
                ?.takeIf { it.isNotBlank() && it != "null" }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun versionFor(client: Client): String {
        if (client.name != "WEB") return client.version
        val day = SimpleDateFormat("yyyyMMdd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        return "2.$day.00.00"
    }

    private fun clientNameOf(url: String): String? =
        runCatching { URL(url).query }.getOrNull()?.let { param(it, "c") }

    private fun param(query: String, key: String): String? =
        query.split('&').firstNotNullOfOrNull { part ->
            val name = part.substringBefore('=')
            if (name == key) part.substringAfter('=', "").ifBlank { null } else null
        }
}
