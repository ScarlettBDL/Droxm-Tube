package com.droxm.tube.download

import com.droxm.tube.data.Http
import com.droxm.tube.data.Media
import com.droxm.tube.data.StreamResolver
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response

/**
 * Baja un formato de googlevideo a disco. Adaptado de Droxm-Music (BitChord, GPL-3.0).
 *
 * Dos cosas no son obvias y las dos importan:
 *  - **Rangos chicos, no un solo GET.** googlevideo frena una respuesta continua a la
 *    velocidad de reproducción; pedida de a pedazos, la misma descarga llega a velocidad de línea.
 *  - **Los encabezados del cliente que generó la URL.** googlevideo compara esa identidad con la
 *    del pedido de bytes; con otra, responde 403.
 */
object Downloader {
    /** googlevideo cortó la URL: hay que volver a resolver el video. */
    class Refused(val url: String, val code: Int) : IOException("YouTube rechazó la descarga (HTTP $code)")

    private const val CHUNK_BYTES = 2L * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024
    private val REFUSED = setOf(403, 404, 410)

    /** El tamaño total: viene en la URL como `clen`; si no, se lee de un pedido de un byte. Bloqueante. */
    fun length(media: Media): Long? {
        media.contentLength?.takeIf { it > 0 }?.let { return it }
        media.url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
        return runCatching {
            open(media, 0, 1).use { response ->
                response.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()?.takeIf { it > 0 }
            }
        }.getOrNull()
    }

    /**
     * Escribe todo [media] en [sink]. [onBytes] recibe cuántos bytes llegaron cada vez.
     * @throws Refused si googlevideo corta la URL a mitad de camino.
     */
    suspend fun fetch(media: Media, sink: OutputStream, onBytes: (Long) -> Unit): Long =
        withContext(Dispatchers.IO) {
            val total = length(media) ?: throw IOException("No se pudo medir el tamaño del archivo")
            val buffer = ByteArray(BUFFER_BYTES)
            var position = 0L
            while (position < total) {
                coroutineContext.ensureActive()
                val size = minOf(CHUNK_BYTES, StreamResolver.rangeBytesFor(media.url), total - position)
                open(media, position, size).use { response ->
                    if (response.code in REFUSED) throw Refused(media.url, response.code)
                    if (response.code !in 200..299) throw IOException("Descarga fallida (HTTP ${response.code})")
                    val source = response.body?.byteStream() ?: throw IOException("Respuesta vacía")
                    var chunk = 0L
                    while (chunk < size) {
                        coroutineContext.ensureActive()
                        val wanted = minOf(buffer.size.toLong(), size - chunk).toInt()
                        val read = source.read(buffer, 0, wanted)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                        chunk += read
                        position += read
                        onBytes(read.toLong())
                    }
                    // Un rango que se corta antes de tiempo no es grave (el próximo pide lo que falta),
                    // pero uno que no trae nada haría girar este ciclo para siempre.
                    if (chunk == 0L) throw IOException("La descarga se detuvo en $position B")
                }
            }
            sink.flush()
            position
        }

    private fun open(media: Media, position: Long, length: Long): Response = Http.client.newCall(
        Request.Builder()
            .url(media.url)
            .header("Range", "bytes=$position-${position + length - 1}")
            .apply { media.headers.forEach { (name, value) -> header(name, value) } }
            .build()
    ).execute()
}
