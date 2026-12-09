package com.droxm.tube.playback

import android.net.Uri
import androidx.media3.common.C
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.StreamResolver

/**
 * Pide el audio de googlevideo por rangos chicos, igual que el descargador.
 *
 * Un pedido abierto (`bytes=0-`) lo frena o lo rechaza con 403, sobre todo con
 * los clientes nativos de InnerTube; por eso el audio se baja pedazo a pedazo.
 * Todo lo que no sea googlevideo (archivos locales, etc.) pasa sin tocar.
 */
class ChunkedDataSource(private val upstream: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var chunked = false
    private var position = 0L
    private var end = C.LENGTH_UNSET.toLong()
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var finished = false
    private var url = ""

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val host = dataSpec.uri.host.orEmpty()
        chunked = host.endsWith("googlevideo.com")
        if (!chunked) return upstream.open(dataSpec)

        spec = dataSpec
        url = dataSpec.uri.toString()
        position = dataSpec.position
        finished = false
        chunkOpen = false
        val clen = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }
        end = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> position + dataSpec.length
            clen != null -> clen
            else -> C.LENGTH_UNSET.toLong()
        }
        if (end != C.LENGTH_UNSET.toLong() && position >= end) {
            finished = true
            return 0
        }
        openChunk()
        return if (end == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else end - position
    }

    /** Si el tramo abierto es "todo lo que falta" y no un pedazo chico. */
    private var wholeOpen = false

    private fun openChunk() {
        val base = spec ?: return
        val key = clientKey(url)
        while (true) {
            val whole = key !in chunkOnly
            val size = StreamResolver.rangeBytesFor(url)
            val remaining = if (end == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else end - position
            val wanted = when {
                whole -> remaining
                remaining == C.LENGTH_UNSET.toLong() -> size
                else -> minOf(size, remaining)
            }
            val t0 = System.currentTimeMillis()
            PlayLog.w("open", "${key} pos=$position want=$wanted whole=$whole")
            try {
                upstream.open(base.buildUpon().setPosition(position).setLength(wanted).build())
                PlayLog.w("open", "ok en ${System.currentTimeMillis() - t0} ms")
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                PlayLog.w("open", "HTTP ${e.responseCode} en ${System.currentTimeMillis() - t0} ms")
                runCatching { upstream.close() }
                // 416: se pidió más allá del final; solo vale si no sabíamos el largo.
                if (e.responseCode == 416 && end == C.LENGTH_UNSET.toLong()) {
                    finished = true
                    return
                }
                if (whole) {
                    // El pedido entero no le gustó a este cliente: pedazos de acá en más.
                    chunkOnly += key
                    continue
                }
                if (e.responseCode in REFUSED) StreamResolver.onPlaybackRefused(url, e.responseCode)
                throw e
            } catch (e: IOException) {
                PlayLog.w("open", "error ${e.javaClass.simpleName}: ${e.message}")
                runCatching { upstream.close() }
                if (whole) {
                    chunkOnly += key
                    continue
                }
                throw e
            }
            chunkOpen = true
            wholeOpen = whole
            chunkRemaining = if (wanted == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else wanted
            return
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunked) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        while (true) {
            if (finished) return C.RESULT_END_OF_INPUT
            if (!chunkOpen) {
                if (end != C.LENGTH_UNSET.toLong() && position >= end) {
                    finished = true
                    return C.RESULT_END_OF_INPUT
                }
                openChunk()
                continue
            }
            val read = try {
                upstream.read(buffer, offset, minOf(length.toLong(), chunkRemaining).toInt())
            } catch (e: IOException) {
                PlayLog.w("read", "error en pos=$position ${e.javaClass.simpleName}: ${e.message} whole=$wholeOpen")
                if (!wholeOpen) throw e
                // La descarga entera se cortó a mitad: se sigue en pedazos desde acá.
                chunkOnly += clientKey(url)
                runCatching { upstream.close() }
                chunkOpen = false
                continue
            }
            if (read == C.RESULT_END_OF_INPUT) {
                PlayLog.w("read", "fin del flujo en pos=$position end=$end")
                upstream.close()
                chunkOpen = false
                finished = true
                return C.RESULT_END_OF_INPUT
            }
            position += read
            chunkRemaining -= read
            if (chunkRemaining <= 0L) {
                upstream.close()
                chunkOpen = false
            }
            return read
        }
    }

    override fun getUri(): Uri? = if (chunked) spec?.uri else upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        try {
            upstream.close()
        } finally {
            chunkOpen = false
            spec = null
        }
    }

    private companion object {
        val REFUSED = setOf(403, 404, 410)

        /** Clientes de InnerTube a los que googlevideo no les sirve el archivo entero. */
        val chunkOnly: MutableSet<String> = ConcurrentHashMap.newKeySet()

        fun clientKey(url: String): String =
            Uri.parse(url).getQueryParameter("c")?.uppercase() ?: "?"
    }
}
