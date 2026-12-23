package com.droxm.tube.data

data class Video(
    val id: String,
    val title: String,
    val channel: String = "",
    val channelId: String? = null,
    val channelAvatar: String? = null,
    /** "12:34"; vacío en los directos. */
    val duration: String = "",
    /** Vistas y antigüedad, ya formateadas. */
    val details: String = "",
    val thumbnail: String? = null,
    /** Fecha de publicación en milisegundos, solo cuando se conoce. */
    val published: Long = 0L,
) {
    val channelRef: Channel? get() = channelId?.let { Channel(it, channel, channelAvatar) }
}

data class Channel(
    val id: String,
    val name: String,
    val avatar: String? = null,
    val info: String = "",
)

data class Page(
    val videos: List<Video> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val continuation: String? = null,
    /** Nombre y foto del canal, cuando la página es la de un canal. */
    val title: String? = null,
    val avatar: String? = null,
)

/** Cuánto se vio de un video, en milisegundos, para retomarlo donde quedó. */
data class WatchProgress(val position: Long, val duration: Long) {
    val fraction: Float get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    /** Desde dónde seguir: 0 si se vio muy poco o casi todo. */
    val resumeFrom: Long
        get() = when {
            position < 10_000L -> 0L
            duration > 0 && position > duration - 15_000L -> 0L
            else -> position - 2_000L
        }
}

/**
 * Lista de videos. Si [remote] es true es una playlist de la cuenta de YouTube y [id] es su
 * identificador allá; si no, vive solo en el equipo.
 */
data class Playlist(
    val id: String,
    val name: String,
    val videos: List<Video> = emptyList(),
    val remote: Boolean = false,
)

/** Una playlist de la cuenta tal como aparece en la biblioteca, todavía sin sus videos. */
data class RemotePlaylist(val id: String, val title: String)
