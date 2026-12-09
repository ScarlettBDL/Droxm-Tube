package com.droxm.tube.playback

import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/** Une la pista de video y la de audio, que YouTube entrega por separado. */
class MergedSourceFactory(data: DataSource.Factory) : MediaSource.Factory {
    private val progressive = ProgressiveMediaSource.Factory(data)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        progressive.setDrmSessionManagerProvider(provider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        progressive.setLoadErrorHandlingPolicy(policy)
        return this
    }

    override fun getSupportedTypes(): IntArray = progressive.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration!!.uri
        // Los archivos descargados son un MP4 común y corriente.
        if (uri.scheme != StreamUri.SCHEME) return progressive.createMediaSource(mediaItem)
        fun track(name: String) = progressive.createMediaSource(
            mediaItem.buildUpon().setUri(uri.buildUpon().appendQueryParameter("t", name).build()).build()
        )
        return MergingMediaSource(true, true, track("v"), track("a"))
    }
}
