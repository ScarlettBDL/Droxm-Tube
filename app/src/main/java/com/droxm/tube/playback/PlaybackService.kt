package com.droxm.tube.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.droxm.tube.MainActivity
import com.droxm.tube.auth.AuthStore
import com.droxm.tube.data.Http
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.PoToken
import com.droxm.tube.data.Solver
import com.droxm.tube.data.StreamResolver
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException

/** Reproduce también en segundo plano; Media3 genera la notificación. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        PlayLog.init(this)
        PoToken.init(this)
        Solver.init(this)
        if (StreamResolver.session == null) StreamResolver.session = AuthStore(this).load()

        // DefaultDataSource: http por OkHttp y también content:// y file:// de lo descargado.
        val network = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(Http.client))
        val resolving = ResolvingDataSource.Factory(
            DataSource.Factory { ChunkedDataSource(network.createDataSource()) },
            ResolvingDataSource.Resolver { resolve(it) },
        )
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(MergedSourceFactory(resolving))
            .build()
        player.addListener(object : Player.Listener {
            private var retriedId: String? = null

            override fun onPlayerError(error: PlaybackException) {
                val chain = generateSequence<Throwable>(error) { it.cause }
                    .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
                PlayLog.w("player", "ERROR ${error.errorCodeName} pos=${player.currentPosition} $chain")
                // Un reintento por video: las URL vencen y la caché ya se limpió.
                val id = player.currentMediaItem?.mediaId ?: return
                if (id != retriedId) {
                    retriedId = id
                    player.prepare()
                }
            }
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(Callback())
            .build()
    }

    private fun resolve(spec: DataSpec): DataSpec {
        val uri = spec.uri
        if (uri.scheme != StreamUri.SCHEME) return spec
        val id = uri.lastPathSegment ?: throw IOException("Video sin id")
        val quality = uri.getQueryParameter("q")?.toIntOrNull() ?: 720
        val streams = StreamResolver.resolveBlocking(id, quality)
        val media = if (uri.getQueryParameter("t") == "a") streams.audio else streams.video(quality)
        return spec.buildUpon()
            .setUri(media.url)
            .setHttpRequestHeaders(media.headers)
            .build()
    }

    private class Callback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }.toMutableList()
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player ?: return
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
