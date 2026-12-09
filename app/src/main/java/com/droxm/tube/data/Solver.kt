package com.droxm.tube.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Los clientes con cuenta mandan la URL cifrada (`signatureCipher`) y un parámetro `n` que hay que
 * transformar. Las dos cosas se resuelven con el reproductor de YouTube y el solver de yt-dlp
 * (assets/solver) en un WebView oculto. El WebView usa un origen falso y no tiene la cookie.
 *
 * Todo es bloqueante: no llamar desde el hilo principal.
 */
object Solver {
    /** Variantes del reproductor, las mismas que fuerza yt-dlp. */
    const val WEB_PLAYER = "tv-player-ias.vflset/tv-player-ias.js"
    const val TV_PLAYER = "player_ias_tcl.vflset/en_US/base.js"

    private const val PLAYER_TTL_MS = 6 * 60 * 60 * 1000L

    private class Player(val code: String, val timestamp: Int?, val at: Long)

    private val players = HashMap<String, Player>()
    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var web: WebView? = null
    private var prepared: String? = null

    @Volatile
    private var pending: String = ""
    private val waiting = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val counter = AtomicLong()

    fun init(context: Context) {
        if (app == null) app = context.applicationContext
    }

    /** Va en el pedido a `player`: tiene que ser el del mismo reproductor que después descifra. */
    @Synchronized
    fun signatureTimestamp(variant: String): Int? = try {
        player(variant).timestamp
    } catch (e: Exception) {
        PlayLog.w("firma", "no se pudo bajar el reproductor: ${e.message}")
        null
    }

    /** La URL lista para pedir de cada formato, o null si no se pudo descifrar. */
    @Synchronized
    fun urls(variant: String, formats: List<JSONObject>): List<String?> {
        class Item(val url: String, val param: String?, val scrambled: String?, val n: String?)

        val items = formats.map { format ->
            var url = format.optString("url").takeIf { it.isNotBlank() && it != "null" }
            var param: String? = null
            var scrambled: String? = null
            if (url == null) {
                val cipher = format.optString("signatureCipher").ifBlank { format.optString("cipher") }
                val parts = cipher.split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
                url = parts["url"]
                scrambled = parts["s"]
                param = parts["sp"] ?: "signature"
            }
            url?.let { Item(it, param, scrambled, N.find(it)?.groupValues?.get(2)) }
        }
        val sigs = items.mapNotNull { it?.scrambled }.distinct()
        val ns = items.mapNotNull { it?.n }.distinct()
        if (sigs.isEmpty() && ns.isEmpty()) return items.map { it?.url }
        val solved = solve(variant, sigs, ns)

        return items.map { item ->
            if (item == null) return@map null
            var url = item.url
            // Si `n` no salió, queda como estaba y que decida la prueba de la URL.
            item.n?.let { n -> solved["n:$n"]?.let { url = N.replace(url) { m -> m.groupValues[1] + "n=" + it } } }
            item.scrambled?.let { s ->
                val signature = solved["sig:$s"] ?: return@map null
                url += "&" + item.param + "=" + URLEncoder.encode(signature, "UTF-8")
            }
            url
        }
    }

    private val N = Regex("([?&])n=([^&]+)")

    /** YouTube cambia el reproductor seguido: ante un rechazo se baja de nuevo. */
    @Synchronized
    fun forget() {
        players.clear()
        prepared = null
    }

    private fun solve(variant: String, sigs: List<String>, ns: List<String>): Map<String, String> = try {
        val player = player(variant)
        val key = "$variant@${player.at}"
        if (web == null) start()
        if (prepared != key) {
            val t0 = System.currentTimeMillis()
            pending = player.code
            try {
                call("prepare", key, "", 90)
            } finally {
                pending = ""
            }
            prepared = key
            PlayLog.w("firma", "reproductor preparado en ${System.currentTimeMillis() - t0} ms")
        }
        val requests = JSONArray()
        val types = mutableListOf<String>()
        listOf("sig" to sigs, "n" to ns).forEach { (type, challenges) ->
            if (challenges.isNotEmpty()) {
                requests.put(JSONObject().put("type", type).put("challenges", JSONArray(challenges)))
                types += type
            }
        }
        val responses = JSONArray(call("solve", key, requests.toString(), 30))
        buildMap {
            types.forEachIndexed { i, type ->
                val response = responses.getJSONObject(i)
                val data = response.optJSONObject("data")
                if (data == null) {
                    PlayLog.w("firma", "$type: ${response.optString("error").lineSequence().first()}")
                } else {
                    data.keys().forEach { put("$type:$it", data.getString(it)) }
                }
            }
        }
    } catch (e: Exception) {
        val reason = (e as? ExecutionException)?.cause ?: e
        PlayLog.w("firma", "falló el solver: ${reason.javaClass.simpleName}: ${reason.message}")
        reset()
        emptyMap()
    }

    private fun player(variant: String): Player {
        players[variant]?.let { if (System.currentTimeMillis() - it.at < PLAYER_TTL_MS) return it }
        val iframe = get("https://www.youtube.com/iframe_api")
        val id = Regex("""player\\?/([0-9a-fA-F]{8})\\?/""").find(iframe)?.groupValues?.get(1)
            ?: throw IOException("sin id de reproductor")
        val code = get("https://www.youtube.com/s/player/$id/$variant")
        val timestamp = Regex("""(?:signatureTimestamp|sts)\s*:\s*([0-9]{5,8})""")
            .find(code)?.groupValues?.get(1)?.toIntOrNull()
        PlayLog.w("firma", "reproductor $id/${variant.substringBefore('.')} sts=$timestamp")
        return Player(code, timestamp, System.currentTimeMillis()).also { players[variant] = it }
    }

    private fun get(url: String): String =
        Http.client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body?.string().orEmpty()
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start() {
        val context = app ?: throw IllegalStateException("sin contexto")
        val html = context.assets.open("solver/solver.html").bufferedReader().use { it.readText() }
        val ready = CompletableFuture<Unit>()
        main.post {
            try {
                val view = WebView(context)
                view.settings.javaScriptEnabled = true
                view.addJavascriptInterface(Bridge, "Android")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        ready.complete(Unit)
                    }
                }
                web = view
                view.loadDataWithBaseURL("https://solver.invalid/", html, "text/html", "utf-8", null)
            } catch (e: Throwable) {
                ready.completeExceptionally(e)
            }
        }
        ready.get(20, TimeUnit.SECONDS)
    }

    private fun call(op: String, key: String, data: String, timeoutSeconds: Long): String {
        val id = counter.incrementAndGet().toString()
        val future = CompletableFuture<String>()
        waiting[id] = future
        try {
            main.post {
                val args = listOf(id, op, key, data).joinToString(",") { JSONObject.quote(it) }
                web?.evaluateJavascript("window.__run($args)", null)
                    ?: future.completeExceptionally(IllegalStateException("sin WebView"))
            }
            return future.get(timeoutSeconds, TimeUnit.SECONDS)
        } finally {
            waiting.remove(id)
        }
    }

    private fun reset() {
        val old = web
        web = null
        prepared = null
        if (old != null) main.post { runCatching { old.destroy() } }
    }

    private object Bridge {
        @JavascriptInterface
        fun asset(name: String): String =
            app!!.assets.open("solver/$name").bufferedReader().use { it.readText() }

        @JavascriptInterface
        fun player(): String = pending

        @JavascriptInterface
        fun done(id: String, value: String?, error: String?) {
            val future = waiting[id] ?: return
            if (error != null) future.completeExceptionally(IllegalStateException(error))
            else future.complete(value.orEmpty())
        }
    }
}
