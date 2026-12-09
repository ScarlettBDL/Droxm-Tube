package com.droxm.tube.data

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Registro corto de la reproducción online, para poder compartirlo si algo falla. */
object PlayLog {
    private const val MAX_BYTES = 120_000L
    private var file: File? = null
    private val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "playback.log")
    }

    @Synchronized
    fun w(tag: String, message: String) {
        Log.w("Droxm", "$tag $message")
        val f = file ?: return
        runCatching {
            if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast((MAX_BYTES / 2).toInt()))
            f.appendText("${format.format(Date())} $tag $message\n")
        }
    }

    /** Empieza un registro nuevo, sin los datos viejos. */
    @Synchronized
    fun clear() {
        runCatching { file?.writeText("") }
        w("registro", "reiniciado")
    }

    @Synchronized
    fun tail(): String = runCatching { file?.readText()?.takeLast(30_000).orEmpty() }.getOrDefault("")
}
