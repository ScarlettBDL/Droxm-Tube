// Adaptado de BitChord (https://github.com/kushagrasinghx/BitChord, commit 2135620), GPL-3.0.
package com.droxm.tube.data

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Cliente HTTP compartido por las descargas y el etiquetado. */
object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}
