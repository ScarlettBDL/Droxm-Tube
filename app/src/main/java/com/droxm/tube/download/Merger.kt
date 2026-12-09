package com.droxm.tube.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Une la pista de video y la de audio, que YouTube entrega por separado, en un solo MP4.
 * No recodifica nada: copia las muestras tal cual, así que es rápido y no pierde calidad.
 */
object Merger {
    private class Source(path: String, prefix: String) {
        val extractor = MediaExtractor().apply { setDataSource(path) }
        val index: Int
        val format: MediaFormat
        var track = -1

        init {
            val found = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix)
            }
            if (found == null) {
                extractor.release()
                throw IOException("El archivo descargado no tiene pista de $prefix")
            }
            index = found
            format = extractor.getTrackFormat(found)
            extractor.selectTrack(found)
        }

        /** Instante de la próxima muestra, o -1 si ya no quedan. */
        val time: Long get() = extractor.sampleTime
    }

    fun merge(videoPath: String, audioPath: String, out: FileDescriptor) {
        val video = Source(videoPath, "video/")
        val audio = try {
            Source(audioPath, "audio/")
        } catch (e: Exception) {
            video.extractor.release()
            throw e
        }
        val muxer = MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            video.track = muxer.addTrack(video.format)
            audio.track = muxer.addTrack(audio.format)
            muxer.start()
            started = true
            val buffer = ByteBuffer.allocateDirect(BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val vt = video.time
                val at = audio.time
                if (vt < 0 && at < 0) break
                // Se intercalan por instante: el MP4 queda ordenado como espera cualquier reproductor.
                val source = when {
                    vt < 0 -> audio
                    at < 0 -> video
                    vt <= at -> video
                    else -> audio
                }
                buffer.clear()
                val size = source.extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val sync = source.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, source.extractor.sampleTime, if (sync) MediaCodec.BUFFER_FLAG_SYNC_FRAME else 0)
                muxer.writeSampleData(source.track, buffer, info)
                source.extractor.advance()
            }
        } finally {
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            video.extractor.release()
            audio.extractor.release()
        }
    }

    /** Un cuadro de 1080p puede pasar de 1 MB; con 4 MB sobra. */
    private const val BUFFER_BYTES = 4 * 1024 * 1024
}
