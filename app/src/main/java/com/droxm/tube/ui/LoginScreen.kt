// Adaptado de BitChord (https://github.com/kushagrasinghx/BitChord, commit 2135620), GPL-3.0.
package com.droxm.tube.ui

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.droxm.tube.auth.AuthStore
import com.droxm.tube.auth.Session
import org.json.JSONObject

private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val LOGIN_URL = "https://accounts.google.com/ServiceLogin" +
    "?ltmpl=music&service=youtube&prompt=select_account" +
    "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/** Lee de la propia página qué cuenta y canal están activos. */
private const val PROBE = """
(function () {
  try {
    var get = function (k) { var v = window.ytcfg.get(k); return v ? String(v) : ''; };
    return {
      loggedIn: !!window.ytcfg.get('LOGGED_IN'),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX')
    };
  } catch (e) { return null; }
})()
"""

/**
 * Login en la página real de Google. La sesión recién se toma cuando se toca
 * "Usar esta cuenta", para dar tiempo a elegir canal.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    verifying: Boolean,
    error: String?,
    onCaptured: (Session) -> Unit,
    onClose: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var notReady by remember { mutableStateOf(false) }

    fun capture() {
        val view = webView ?: return
        // Solo se evalúa y se lee la sesión estando en YouTube Music.
        val cookie = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
        if (view.url?.startsWith("$MUSIC_ORIGIN/") != true || cookie == null || !AuthStore.hasApiSid(cookie)) {
            notReady = true
            return
        }
        view.evaluateJavascript(PROBE) { raw ->
            val config = runCatching { JSONObject(raw) }.getOrNull()
            if (config == null || !config.optBoolean("loggedIn")) {
                notReady = true
            } else {
                notReady = false
                CookieManager.getInstance().flush()
                fun text(key: String) = config.optString(key).ifBlank { null }
                onCaptured(
                    Session(
                        cookie = cookie,
                        authUser = text("authUser"),
                        dataSyncId = text("pageId") ?: AuthStore.normalizeDataSyncId(text("dataSyncId")),
                    )
                )
            }
        }
    }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onClose()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Evita que los toques pasen a la pantalla de atrás.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Rounded.Close, "Cerrar") }
            Text("Iniciar sesión", Modifier.weight(1f))
            Button(onClick = ::capture, enabled = ready && !verifying) { Text("Usar esta cuenta") }
        }
        if (verifying) LinearProgressIndicator(Modifier.fillMaxWidth())
        val message = error
            ?: if (notReady) "Todavía no hay una sesión iniciada en la página." else null
        message?.let {
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    // Que la consola de la página no termine en logcat.
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(message: ConsoleMessage) = true
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            ready = url?.startsWith("$MUSIC_ORIGIN/") == true
                        }
                    }
                    webView = this
                    loadUrl(LOGIN_URL)
                }
            },
            onRelease = {
                webView = null
                it.destroy()
            },
        )
    }
}

/** Olvida también el login que conserva el navegador interno. */
fun clearBrowserSession() {
    runCatching {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        android.webkit.WebStorage.getInstance().deleteAllData()
    }
}
