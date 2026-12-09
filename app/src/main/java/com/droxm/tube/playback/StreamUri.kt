package com.droxm.tube.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.droxm.tube.data.Video

/**
 * La cola guarda `droxm-stream:///<videoId>?q=<calidad>`; las URL reales se piden
 * recién cuando el reproductor necesita los bytes.
 */
object StreamUri {
    const val SCHEME = "droxm-stream"

    fun of(videoId: String, quality: Int): Uri =
        Uri.parse("$SCHEME:///$videoId").buildUpon().appendQueryParameter("q", quality.toString()).build()

    fun item(video: Video, quality: Int): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(video.title)
            .setArtist(video.channel)
            .setArtworkUri(video.thumbnail?.let(Uri::parse))
            .build()
        return withQuality(MediaItem.Builder().setMediaId(video.id).setMediaMetadata(metadata).build(), quality)
    }

    /** La URI viaja en `requestMetadata` porque la sesión descarta la otra. */
    fun withQuality(item: MediaItem, quality: Int): MediaItem {
        // Un archivo descargado no tiene calidades: se deja como está.
        val current = item.requestMetadata.mediaUri
        if (current != null && current.scheme != SCHEME) return item
        val uri = of(item.mediaId, quality)
        return item.buildUpon()
            .setUri(uri)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .build()
    }

    /** Un video ya descargado: se reproduce desde el archivo, sin red. */
    fun local(video: Video, uri: Uri): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(video.title)
            .setArtist(video.channel)
            .setArtworkUri(video.thumbnail?.let(Uri::parse))
            .build()
        return MediaItem.Builder()
            .setMediaId(video.id)
            .setUri(uri)
            .setMediaMetadata(metadata)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .build()
    }
}
