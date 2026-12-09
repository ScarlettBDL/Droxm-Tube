package com.droxm.tube

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.droxm.tube.auth.AuthStore
import com.droxm.tube.auth.Session
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.StreamResolver
import com.droxm.tube.data.Video
import com.droxm.tube.data.YouTube
import com.droxm.tube.playback.PlaybackService
import com.droxm.tube.playback.StreamUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(
    val videos: List<Video> = emptyList(),
    val continuation: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val searched: Boolean = false,
)

data class PlayerState(
    val queue: List<MediaItem> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val speed: Float = 1f,
    val quality: Int = 720,
    val heights: List<Int> = emptyList(),
    val error: String? = null,
) {
    val current: MediaItem? get() = queue.getOrNull(index)
}

data class AccountState(
    val session: Session? = null,
    val verifying: Boolean = false,
    val error: String? = null,
    val loginOpen: Boolean = false,
)

class TubeViewModel(app: Application) : AndroidViewModel(app) {
    private val auth = AuthStore(app)
    private val prefs = app.getSharedPreferences("player", Context.MODE_PRIVATE)

    private val _search = MutableStateFlow(SearchState())
    val search = _search.asStateFlow()
    private val _player = MutableStateFlow(PlayerState(quality = prefs.getInt("quality", 720)))
    val player = _player.asStateFlow()
    private val _account = MutableStateFlow(AccountState(auth.load()))
    val account = _account.asStateFlow()
    private val _expanded = MutableStateFlow(false)
    val expanded = _expanded.asStateFlow()

    private var searchJob: Job? = null

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller = _controller.asStateFlow()
    private val future = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    init {
        StreamResolver.session = _account.value.session
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync(player)
                override fun onPlayerError(error: PlaybackException) {
                    _player.update { it.copy(error = error.cause?.message ?: "No se pudo reproducir") }
                }
            })
            _controller.value = c
            sync(c)
        }, ContextCompat.getMainExecutor(app))
    }

    private fun sync(player: Player) {
        val queue = List(player.mediaItemCount) { player.getMediaItemAt(it) }
        _player.update {
            it.copy(
                queue = queue,
                index = player.currentMediaItemIndex,
                playing = player.isPlaying,
                speed = player.playbackParameters.speed,
                heights = StreamResolver.heightsFor(player.currentMediaItem?.mediaId.orEmpty()),
                error = if (player.playerError == null) null else it.error,
            )
        }
    }

    fun search(query: String) {
        if (query.isBlank()) return
        searchJob?.cancel()
        _search.value = SearchState(loading = true, searched = true)
        searchJob = viewModelScope.launch {
            load { YouTube.search(query.trim(), _account.value.session) }
        }
    }

    fun loadMore() {
        val state = _search.value
        val token = state.continuation ?: return
        if (state.loading || state.error != null) return
        _search.value = state.copy(loading = true)
        searchJob = viewModelScope.launch {
            load { YouTube.more(token, _account.value.session) }
        }
    }

    private suspend fun load(fetch: suspend () -> com.droxm.tube.data.SearchPage) {
        try {
            val page = fetch()
            _search.update {
                it.copy(
                    videos = (it.videos + page.videos).distinctBy(Video::id),
                    continuation = page.continuation,
                    loading = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayLog.w("búsqueda", "${e.javaClass.simpleName}: ${e.message}")
            _search.update { it.copy(loading = false, error = "No se pudo buscar: ${e.message}") }
        }
    }

    fun play(video: Video) {
        val c = _controller.value ?: return
        c.setMediaItem(StreamUri.item(video, _player.value.quality))
        c.prepare()
        c.play()
        _expanded.value = true
    }

    fun enqueue(video: Video) {
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return play(video)
        c.addMediaItem(StreamUri.item(video, _player.value.quality))
    }

    fun jumpTo(index: Int) {
        val c = _controller.value ?: return
        c.seekTo(index, 0)
        c.prepare()
        c.play()
    }

    fun removeFromQueue(index: Int) {
        _controller.value?.removeMediaItem(index)
    }

    fun togglePlay() {
        val c = _controller.value ?: return
        if (c.isPlaying) c.pause() else {
            c.prepare()
            c.play()
        }
    }

    fun stop() {
        _controller.value?.run {
            stop()
            clearMediaItems()
        }
        _expanded.value = false
    }

    fun setSpeed(speed: Float) {
        _controller.value?.setPlaybackSpeed(speed)
    }

    /** Rearma la cola con la calidad nueva y sigue desde el mismo punto. */
    fun setQuality(quality: Int) {
        val c = _controller.value ?: return
        prefs.edit().putInt("quality", quality).apply()
        _player.update { it.copy(quality = quality) }
        if (c.mediaItemCount == 0) return
        val items = List(c.mediaItemCount) { StreamUri.withQuality(c.getMediaItemAt(it), quality) }
        c.setMediaItems(items, c.currentMediaItemIndex, c.currentPosition)
        c.prepare()
    }

    fun setExpanded(value: Boolean) {
        _expanded.value = value
    }

    fun openLogin() {
        _account.update { it.copy(loginOpen = true, error = null) }
    }

    fun closeLogin() {
        _account.update { it.copy(loginOpen = false, verifying = false) }
    }

    fun login(session: Session) {
        _account.update { it.copy(verifying = true, error = null) }
        viewModelScope.launch {
            try {
                val named = session.copy(name = YouTube.accountName(session))
                auth.save(named)
                StreamResolver.session = named
                StreamResolver.forget()
                _account.value = AccountState(named)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _account.update { it.copy(verifying = false, error = e.message) }
            }
        }
    }

    fun logout() {
        auth.clear()
        StreamResolver.session = null
        StreamResolver.forget()
        _account.value = AccountState()
    }

    override fun onCleared() {
        MediaController.releaseFuture(future)
    }
}
