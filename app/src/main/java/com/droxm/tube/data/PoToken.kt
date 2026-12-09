package com.droxm.tube.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/**
 * PO tokens de YouTube. googlevideo rechaza (403) las URLs que no llevan uno; se genera corriendo
 * BotGuard en un WebView oculto con origen youtube.com (mismo flujo que usa NewPipe).
 *
 * [mint] es bloqueante y no puede llamarse desde el hilo principal. Devuelve null si algo falla
 * (y no vuelve a intentarlo durante un minuto), así que quien lo use debe seguir andando sin token.
 */
object PoToken {
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
    private const val LOAD_TIMEOUT_S = 15L
    private const val INIT_TIMEOUT_S = 45L
    private const val MINT_TIMEOUT_S = 15L
    private const val FAIL_BACKOFF_MS = 60_000L
    private const val MIN_LIFE_MS = 5 * 60_000L

    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile
    private var web: WebView? = null
    private var validUntil = 0L
    private var failedAt = 0L
    private val waiting = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val counter = AtomicLong()

    fun init(context: Context) {
        if (app == null) app = context.applicationContext
    }

    /** Token firmado para [identifier] (visitorData para googlevideo, videoId para `player`). */
    fun mint(identifier: String): String? {
        val context = app ?: return null
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (failedAt != 0L && now - failedAt < FAIL_BACKOFF_MS) return null
            return try {
                if (web == null || now >= validUntil) start(context)
                val token = call("mint", identifier, MINT_TIMEOUT_S)
                token.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                val reason = (e as? ExecutionException)?.cause ?: e
                PlayLog.w("potoken", "falló: ${reason.javaClass.simpleName}: ${reason.message}")
                reset()
                failedAt = System.currentTimeMillis()
                null
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start(context: Context) {
        reset()
        val t0 = System.currentTimeMillis()
        val html = context.assets.open("po_token.html").bufferedReader().use { it.readText() }
        val ready = CompletableFuture<Unit>()
        main.post {
            try {
                val view = WebView(context)
                view.settings.javaScriptEnabled = true
                view.settings.userAgentString = UA
                view.addJavascriptInterface(Bridge, "Android")
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        ready.complete(Unit)
                    }
                }
                web = view
                view.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
            } catch (e: Throwable) {
                ready.completeExceptionally(e)
            }
        }
        ready.get(LOAD_TIMEOUT_S, TimeUnit.SECONDS)
        val seconds = call("init", "", INIT_TIMEOUT_S).toLongOrNull() ?: 3600L
        validUntil = System.currentTimeMillis() + maxOf(MIN_LIFE_MS, seconds * 1000 - MIN_LIFE_MS)
        failedAt = 0L
        PlayLog.w("potoken", "sesión lista en ${System.currentTimeMillis() - t0} ms (vive ${seconds}s)")
    }

    private fun call(op: String, arg: String, timeoutSeconds: Long): String {
        val id = counter.incrementAndGet().toString()
        val future = CompletableFuture<String>()
        waiting[id] = future
        try {
            main.post {
                web?.evaluateJavascript(
                    "window.__run(${JSONObject.quote(id)},${JSONObject.quote(op)},${JSONObject.quote(arg)})",
                    null,
                ) ?: future.completeExceptionally(IllegalStateException("sin WebView"))
            }
            return future.get(timeoutSeconds, TimeUnit.SECONDS)
        } finally {
            waiting.remove(id)
        }
    }

    private fun reset() {
        val old = web
        web = null
        validUntil = 0L
        if (old != null) main.post { runCatching { old.destroy() } }
    }

    private object Bridge {
        @JavascriptInterface
        fun done(id: String, value: String?, error: String?) {
            val future = waiting[id] ?: return
            if (error != null) future.completeExceptionally(IllegalStateException(error))
            else future.complete(value.orEmpty())
        }
    }
}
