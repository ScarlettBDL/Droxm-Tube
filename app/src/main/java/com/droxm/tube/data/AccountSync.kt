package com.droxm.tube.data

import com.droxm.tube.auth.Session
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Lo leído de la cuenta. Un campo en `null` es que esa parte falló y no hay que tocar lo local. */
class PulledLibrary(
    val likes: List<Video>?,
    val later: List<Video>?,
    val history: List<Video>?,
    val playlists: List<Playlist>?,
    val channels: List<Channel>?,
    val failed: List<String>,
)

/** Trae de YouTube Me gusta, Ver más tarde, historial, playlists y suscripciones. */
object AccountSync {
    private const val MAX_PLAYLISTS = 100
    private const val MAX_PLAYLIST_VIDEOS = 300

    /**
     * Lee todo en paralelo. [existing] son las playlists que ya hay en el equipo: si una lista
     * falla o llega vacía sin motivo, se conserva lo que había en vez de borrarla.
     */
    suspend fun pull(session: Session, withHistory: Boolean, existing: List<Playlist>): PulledLibrary = coroutineScope {
        val failed = Collections.synchronizedList(mutableListOf<String>())

        suspend fun <T> part(name: String, block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayLog.w("sync", "$name: ${e.javaClass.simpleName}: ${e.message}")
            failed += name
            null
        }

        val likes = async { part("Me gusta") { YouTube.playlistVideos("LL", session, MAX_PLAYLIST_VIDEOS).videos } }
        val later = async { part("Ver más tarde") { YouTube.playlistVideos("WL", session, MAX_PLAYLIST_VIDEOS).videos } }
        val history = async {
            if (withHistory) part("Historial") { YouTube.history(session).videos } else null
        }
        val channels = async { part("Suscripciones") { YouTube.accountChannels(session) } }
        val playlists = async { part("Playlists") { pullPlaylists(session, existing) } }

        val result = PulledLibrary(
            likes.await(), later.await(), history.await(), playlists.await(), channels.await(), failed.toList(),
        )
        PlayLog.w(
            "sync",
            "leído: me gusta=${result.likes?.size} luego=${result.later?.size} historial=${result.history?.size} " +
                "playlists=${result.playlists?.size} canales=${result.channels?.size} fallos=${result.failed}",
        )
        result
    }

    private suspend fun pullPlaylists(session: Session, existing: List<Playlist>): List<Playlist> = coroutineScope {
        val remote = YouTube.libraryPlaylists(session).take(MAX_PLAYLISTS)
        val gate = Semaphore(3)
        remote.map { entry ->
            async {
                gate.withPermit {
                    val before = existing.firstOrNull { it.id == entry.id }
                    val fetched = try {
                        YouTube.playlistVideos(entry.id, session, MAX_PLAYLIST_VIDEOS).videos
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        PlayLog.w("sync", "playlist ${entry.title}: ${e.javaClass.simpleName}: ${e.message}")
                        null
                    }
                    // Una respuesta vacía donde antes había videos suele ser un cambio de formato, no una playlist vaciada.
                    val videos = when {
                        fetched == null -> before?.videos.orEmpty()
                        fetched.isEmpty() && before?.videos?.isNotEmpty() == true -> before.videos
                        else -> fetched
                    }
                    Playlist(entry.id, entry.title, videos, remote = true)
                }
            }
        }.map { it.await() }
    }

    /**
     * Primera vez que se sincroniza: lo que había solo en el equipo se sube a la cuenta para no
     * perderlo. @return cuántos elementos se subieron.
     */
    suspend fun pushLocalExtras(
        session: Session,
        likes: List<Video>,
        later: List<Video>,
    ): Int {
        var sent = 0
        for (video in likes.take(100)) {
            try {
                YouTube.setLike(video.id, true, session)
                sent++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "subir me gusta ${video.id}: ${e.message}")
            }
        }
        for (video in later.take(100)) {
            try {
                YouTube.editPlaylist("WL", video.id, true, session)
                sent++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "subir ver más tarde ${video.id}: ${e.message}")
            }
        }
        return sent
    }

    /** Sube una playlist del equipo a la cuenta (privada). @return la playlist ya enlazada. */
    suspend fun uploadPlaylist(session: Session, local: Playlist): Playlist {
        val ids = local.videos.map { it.id }.distinct()
        val id = YouTube.createPlaylist(local.name, ids.take(50), session)
        // La creación admite pocos videos de una vez; el resto se agrega de a uno.
        for (videoId in ids.drop(50)) {
            try {
                YouTube.editPlaylist(id, videoId, true, session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "subir $videoId a ${local.name}: ${e.message}")
            }
        }
        return local.copy(id = id, remote = true)
    }
}
