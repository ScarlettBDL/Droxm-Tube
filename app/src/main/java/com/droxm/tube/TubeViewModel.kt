package com.droxm.tube

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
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
import com.droxm.tube.data.AccountSync
import com.droxm.tube.data.Channel
import com.droxm.tube.data.Feed
import com.droxm.tube.data.Feeds
import com.droxm.tube.data.Library
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.Playlist
import com.droxm.tube.data.SearchFilter
import com.droxm.tube.data.StreamResolver
import com.droxm.tube.data.Video
import com.droxm.tube.data.YouTube
import com.droxm.tube.data.attempt
import com.droxm.tube.download.DownloadJob
import com.droxm.tube.download.Downloads
import com.droxm.tube.download.SavedDownload
import com.droxm.tube.playback.PlaybackService
import com.droxm.tube.playback.StreamUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Temas de las fichas del inicio; "Todo" es la lista recomendada. */
val TOPICS = listOf(
    "Todo", "Música", "Videojuegos", "Noticias", "Tecnología", "Cocina", "Deportes", "Películas", "Podcasts", "Aprender",
)

data class Settings(
    val autoplay: Boolean = true,
    val keepSpeed: Boolean = true,
    val speed: Float = 1f,
    val quality: Int = 720,
    val skipSeconds: Int = 10,
)

data class SubsState(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

data class ChannelView(val channel: Channel, val feed: Feed)

data class PlayerState(
    val queue: List<Video> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val speed: Float = 1f,
    val heights: List<Int> = emptyList(),
    val repeat: Boolean = false,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val error: String? = null,
) {
    val current: Video? get() = queue.getOrNull(index)
}

/** Estado de la sincronización con la cuenta de YouTube. */
data class SyncState(val running: Boolean = false, val last: Long = 0L)

data class AccountState(
    val session: Session? = null,
    val verifying: Boolean = false,
    val error: String? = null,
    val loginOpen: Boolean = false,
)

class TubeViewModel(app: Application) : AndroidViewModel(app) {
    val library = Library(app)
    private val auth = AuthStore(app)
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Datos de cada video que pasó por la app: la cola solo guarda el id. */
    private val known = HashMap<String, Video>()

    private val _settings = MutableStateFlow(
        Settings(
            autoplay = prefs.getBoolean("autoplay", true),
            keepSpeed = prefs.getBoolean("keepSpeed", true),
            speed = prefs.getFloat("speed", 1f),
            quality = prefs.getInt("quality", 720),
            skipSeconds = prefs.getInt("skip", 10),
        )
    )
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _sync = MutableStateFlow(SyncState(last = prefs.getLong("lastSync", 0L)))
    val sync: StateFlow<SyncState> = _sync.asStateFlow()

    /** Si lo que se ve queda también en el historial de la cuenta. */
    private val _syncHistory = MutableStateFlow(prefs.getBoolean("syncHistory", true))
    val syncHistory: StateFlow<Boolean> = _syncHistory.asStateFlow()

    private val _account = MutableStateFlow(AccountState(auth.load()))
    val account: StateFlow<AccountState> = _account.asStateFlow()

    private val _expanded = MutableStateFlow(false)
    val expanded: StateFlow<Boolean> = _expanded.asStateFlow()

    private val _pip = MutableStateFlow(false)
    val pip: StateFlow<Boolean> = _pip.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _player = MutableStateFlow(PlayerState())
    val player: StateFlow<PlayerState> = _player.asStateFlow()

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    // Inicio
    private val _chip = MutableStateFlow(0)
    val chip: StateFlow<Int> = _chip.asStateFlow()
    private val _home = MutableStateFlow(homeFeed(0))
    val home: StateFlow<Feed> = _home.asStateFlow()

    // Búsqueda
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _filter = MutableStateFlow(SearchFilter.VIDEOS)
    val filter: StateFlow<SearchFilter> = _filter.asStateFlow()
    private val _searchFeed = MutableStateFlow<Feed?>(null)
    val searchFeed: StateFlow<Feed?> = _searchFeed.asStateFlow()
    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions.asStateFlow()
    private var suggestJob: Job? = null

    // Canal abierto, suscripciones y relacionados
    private val _channel = MutableStateFlow<ChannelView?>(null)
    val channel: StateFlow<ChannelView?> = _channel.asStateFlow()
    private val _subs = MutableStateFlow(SubsState())
    val subs: StateFlow<SubsState> = _subs.asStateFlow()
    private var subsJob: Job? = null
    private val _related = MutableStateFlow<Feed?>(null)
    val related: StateFlow<Feed?> = _related.asStateFlow()

    // Temporizador de apagado
    private val _sleepEnd = MutableStateFlow<Long?>(null)
    val sleepEnd: StateFlow<Long?> = _sleepEnd.asStateFlow()
    private var sleepJob: Job? = null

    private var lastId: String? = null
    private var beforeBoost = 1f

    private val future = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    private val _downloadTarget = MutableStateFlow<Video?>(null)
    val downloadTarget: StateFlow<Video?> = _downloadTarget.asStateFlow()

    /** Video que se está por guardar en una playlist; abre la hoja de playlists. */
    private val _playlistTarget = MutableStateFlow<Video?>(null)
    val playlistTarget: StateFlow<Video?> = _playlistTarget.asStateFlow()

    init {
        Downloads.init(app)
        viewModelScope.launch { Downloads.events.collect { _message.value = it } }
        StreamResolver.session = _account.value.session
        _home.value.start()
        // Al abrir la app con sesión, se pone al día en segundo plano (como mucho cada 15 minutos).
        if (_account.value.session != null && System.currentTimeMillis() - _sync.value.last > 15 * 60_000L) {
            syncNow(quiet = true)
        }
        viewModelScope.launch {
            // Con cada cambio en los canales seguidos se rearma el feed, sin repetir pedidos seguidos.
            library.follows.collectLatest {
                delay(500)
                refreshSubs()
            }
        }
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            if (_settings.value.keepSpeed) c.setPlaybackSpeed(_settings.value.speed)
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync(player)

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        markWatched()
                        autoNext()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (!isPlaying) saveProgress(c)
                }

                override fun onPlayerError(error: PlaybackException) {
                    _player.update { it.copy(error = error.cause?.message ?: "No se pudo reproducir") }
                }
            })
            _controller.value = c
            sync(c)
            // Cada 5 s se anota por dónde va, para retomar el video donde quedó.
            viewModelScope.launch {
                while (true) {
                    delay(5_000)
                    val player = _controller.value ?: continue
                    if (player.isPlaying) saveProgress(player)
                }
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun saveProgress(player: Player) {
        if (player.playbackState == Player.STATE_ENDED) return
        val id = player.currentMediaItem?.mediaId ?: return
        val duration = player.duration.takeIf { it > 0 } ?: return
        library.saveProgress(id, player.currentPosition.coerceAtLeast(0L), duration)
    }

    /** Terminó el video: queda con la barra completa en las miniaturas. */
    private fun markWatched() {
        val c = _controller.value ?: return
        val id = c.currentMediaItem?.mediaId ?: return
        val duration = c.duration.takeIf { it > 0 } ?: return
        library.saveProgress(id, duration, duration)
    }

    private fun resumeAt(video: Video): Long = library.progress.value[video.id]?.resumeFrom ?: 0L

    private fun session() = _account.value.session

    // ---------------------------------------------------------------- Inicio

    private fun homeFeed(chip: Int) = Feed(
        viewModelScope,
        first = {
            if (chip == 0) YouTube.home(session())
            else YouTube.search(TOPICS[chip], SearchFilter.VIDEOS, session())
        },
        next = { YouTube.more(if (chip == 0) "browse" else "search", it, session()) },
    )

    fun selectChip(index: Int) {
        if (index == _chip.value) return
        _chip.value = index
        _home.value = homeFeed(index).also { it.start() }
    }

    private fun resetHome() {
        _home.value = homeFeed(_chip.value).also { it.start() }
    }

    // -------------------------------------------------------------- Búsqueda

    fun onQuery(text: String) {
        _query.value = text
        suggestJob?.cancel()
        if (text.isBlank()) {
            _suggestions.value = emptyList()
            return
        }
        suggestJob = viewModelScope.launch {
            delay(180)
            _suggestions.value = attempt(emptyList()) { YouTube.suggestions(text.trim()) }
        }
    }

    fun submitSearch(text: String = _query.value) {
        val q = text.trim()
        if (q.isEmpty()) return
        _query.value = q
        _suggestions.value = emptyList()
        library.addSearch(q)
        val filter = _filter.value
        _searchFeed.value = Feed(
            viewModelScope,
            first = { YouTube.search(q, filter, session()) },
            next = { YouTube.more("search", it, session()) },
        ).also { it.start() }
    }

    fun setFilter(filter: SearchFilter) {
        _filter.value = filter
        if (_searchFeed.value != null) submitSearch()
    }

    // ---------------------------------------------------------------- Canales

    private fun Video.of(channel: Channel) = copy(
        channel = channel.name.ifBlank { this.channel },
        channelId = channelId ?: channel.id,
        channelAvatar = channelAvatar ?: channel.avatar,
    )

    fun openChannel(channel: Channel) {
        _expanded.value = false
        _channel.value = ChannelView(
            channel,
            Feed(
                viewModelScope,
                first = { YouTube.channel(channel.id, session()).let { p -> p.copy(videos = p.videos.map { it.of(channel) }) } },
                next = { YouTube.more("browse", it, session()).let { p -> p.copy(videos = p.videos.map { it.of(channel) }) } },
            ).also { it.start() },
        )
    }

    fun closeChannel() {
        _channel.value = null
    }

    fun toggleFollow(channel: Channel) {
        val on = library.toggleFollow(channel)
        _message.value = if (on) "Seguís a ${channel.name}" else "Dejaste de seguir a ${channel.name}"
        push("suscripción", { library.toggleFollow(channel) }) { YouTube.setSubscribed(channel.id, on, it) }
    }

    fun refreshSubs() {
        subsJob?.cancel()
        val follows = library.follows.value
        if (follows.isEmpty()) {
            _subs.value = SubsState()
            return
        }
        _subs.update { it.copy(loading = true, error = null) }
        subsJob = viewModelScope.launch {
            try {
                _subs.value = SubsState(Feeds.subscriptions(follows))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("suscripciones", "${e.javaClass.simpleName}: ${e.message}")
                _subs.value = SubsState(error = "No se pudieron cargar las novedades")
            }
        }
    }

    /** Sigue los canales a los que la cuenta de Google ya está suscripta. */
    fun importSubscriptions() {
        val active = session()
        if (active == null) {
            _message.value = "Iniciá sesión para importar tus suscripciones"
            return
        }
        viewModelScope.launch {
            try {
                val channels = YouTube.accountChannels(active)
                if (channels.isEmpty()) {
                    _message.value = "No se encontraron suscripciones en la cuenta"
                } else {
                    library.follow(channels)
                    _message.value = "Importados ${channels.size} canales"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("importar", "${e.javaClass.simpleName}: ${e.message}")
                _message.value = "No se pudieron importar las suscripciones"
            }
        }
    }

    // ------------------------------------------------------------ Biblioteca

    fun toggleLater(video: Video) {
        known[video.id] = video
        val saved = library.toggleLater(video)
        _message.value = if (saved) "Guardado en Ver más tarde" else "Quitado de Ver más tarde"
        push("Ver más tarde", { library.toggleLater(video) }) { YouTube.editPlaylist("WL", video.id, saved, it) }
    }

    fun toggleLike(video: Video) {
        known[video.id] = video
        val liked = library.toggleLike(video)
        _message.value = if (liked) "Te gusta este video" else "Quitaste tu me gusta"
        push("me gusta", { library.toggleLike(video) }) { YouTube.setLike(video.id, liked, it) }
    }

    fun askPlaylist(video: Video) {
        known[video.id] = video
        _playlistTarget.value = video
    }

    fun dismissPlaylist() {
        _playlistTarget.value = null
    }

    fun toggleInPlaylist(id: String, video: Video) {
        known[video.id] = video
        val inside = library.toggleInPlaylist(id, video)
        val playlist = library.playlists.value.firstOrNull { it.id == id }
        _message.value = if (inside) "Agregado a ${playlist?.name.orEmpty()}" else "Quitado de ${playlist?.name.orEmpty()}"
        if (playlist?.remote == true) {
            push("playlist", { library.toggleInPlaylist(id, video) }) { YouTube.editPlaylist(id, video.id, inside, it) }
        }
    }

    fun createPlaylist(name: String, first: Video? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        first?.let { known[it.id] = it }
        val active = session()
        if (active == null) {
            library.createPlaylist(clean, first)
            _message.value = "Playlist «$clean» creada"
            return
        }
        // Con sesión se crea en la cuenta (privada); si YouTube no la acepta queda solo en el equipo.
        viewModelScope.launch {
            try {
                val id = YouTube.createPlaylist(clean, listOfNotNull(first?.id), active)
                library.addPlaylist(Playlist(id, clean, listOfNotNull(first), remote = true))
                _message.value = "Playlist «$clean» creada en YouTube"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "crear playlist: ${e.javaClass.simpleName}: ${e.message}")
                library.createPlaylist(clean, first)
                _message.value = "Playlist «$clean» creada solo en el equipo: YouTube no la aceptó"
            }
        }
    }

    fun deletePlaylist(id: String) {
        val playlist = library.playlists.value.firstOrNull { it.id == id }
        library.deletePlaylist(id)
        if (playlist?.remote == true) {
            push("borrar playlist", { library.restorePlaylist(playlist) }) { YouTube.deletePlaylist(id, it) }
        }
    }

    /** Sube a la cuenta las playlists que solo existen en el equipo (quedan privadas). */
    fun uploadLocalPlaylists() {
        val active = session()
        if (active == null) {
            _message.value = "Iniciá sesión para subir las playlists"
            return
        }
        val locals = library.playlists.value.filter { !it.remote }
        if (locals.isEmpty()) {
            _message.value = "No hay playlists solo del equipo"
            return
        }
        viewModelScope.launch {
            var done = 0
            for (local in locals) {
                try {
                    library.replacePlaylist(local.id, AccountSync.uploadPlaylist(active, local))
                    done++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PlayLog.w("sync", "subir playlist ${local.name}: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            _message.value = if (done == locals.size) "Se subieron $done playlists a YouTube"
            else "Se subieron $done de ${locals.size} playlists; mirá el registro"
        }
    }

    // --------------------------------------------------- Sincronización con la cuenta

    /** Manda un cambio a la cuenta; si no lo acepta, se deshace acá para no quedar distinto. */
    private fun push(what: String, undo: () -> Unit, block: suspend (Session) -> Unit) {
        val active = session() ?: return
        viewModelScope.launch {
            try {
                block(active)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "$what: ${e.javaClass.simpleName}: ${e.message}")
                undo()
                _message.value = "YouTube no aceptó el cambio ($what): se deshizo"
            }
        }
    }

    /** Lee de la cuenta Me gusta, Ver más tarde, playlists, historial y suscripciones. */
    fun syncNow(quiet: Boolean = false) {
        val active = session()
        if (active == null) {
            if (!quiet) _message.value = "Iniciá sesión para sincronizar con YouTube"
            return
        }
        if (_sync.value.running) return
        _sync.update { it.copy(running = true) }
        viewModelScope.launch {
            try {
                val first = _sync.value.last == 0L
                val pulled = AccountSync.pull(active, _syncHistory.value, library.playlists.value)
                // Primera vez: lo que solo estaba acá se sube antes de mezclar, para no perderlo.
                val extraLikes = if (first && pulled.likes != null) library.onlyLocal(library.likes.value, pulled.likes) else emptyList()
                val extraLater = if (first && pulled.later != null) library.onlyLocal(library.later.value, pulled.later) else emptyList()
                library.applySync(pulled, keepLocal = first)
                val uploaded = if (extraLikes.isNotEmpty() || extraLater.isNotEmpty()) {
                    AccountSync.pushLocalExtras(active, extraLikes, extraLater)
                } else 0
                val now = System.currentTimeMillis()
                // Si algo falló no se marca como hecha, para reintentar la mezcla inicial.
                if (pulled.failed.isEmpty()) {
                    prefs.edit().putLong("lastSync", now).apply()
                    _sync.value = SyncState(false, now)
                } else {
                    _sync.update { it.copy(running = false) }
                }
                val note = when {
                    pulled.failed.isNotEmpty() -> "Sincronizado con fallos en: ${pulled.failed.joinToString()}"
                    uploaded > 0 -> "Sincronizado con YouTube; se subieron $uploaded del equipo"
                    !quiet -> "Sincronizado con YouTube"
                    else -> null
                }
                if (note != null) _message.value = note
            } catch (e: CancellationException) {
                _sync.update { it.copy(running = false) }
                throw e
            } catch (e: Exception) {
                PlayLog.w("sync", "${e.javaClass.simpleName}: ${e.message}")
                _sync.update { it.copy(running = false) }
                if (!quiet) _message.value = "No se pudo sincronizar con YouTube"
            }
        }
    }

    fun setSyncHistory(value: Boolean) {
        _syncHistory.value = value
        prefs.edit().putBoolean("syncHistory", value).apply()
    }

    fun clearMessage() {
        _message.value = null
    }

    // ----------------------------------------------------------- Reproducción

    private fun videoOf(item: MediaItem): Video = known[item.mediaId] ?: Video(
        id = item.mediaId,
        title = item.mediaMetadata.title?.toString().orEmpty(),
        channel = item.mediaMetadata.artist?.toString().orEmpty(),
        thumbnail = item.mediaMetadata.artworkUri?.toString(),
    )

    private fun sync(player: Player) {
        val queue = List(player.mediaItemCount) { videoOf(player.getMediaItemAt(it)) }
        val currentId = player.currentMediaItem?.mediaId
        _player.update {
            it.copy(
                queue = queue,
                index = player.currentMediaItemIndex,
                playing = player.isPlaying,
                buffering = player.playbackState == Player.STATE_BUFFERING,
                speed = player.playbackParameters.speed,
                heights = StreamResolver.heightsFor(currentId.orEmpty()),
                repeat = player.repeatMode == Player.REPEAT_MODE_ONE,
                hasNext = player.hasNextMediaItem(),
                hasPrevious = player.hasPreviousMediaItem(),
                error = if (player.isPlaying) null else it.error,
            )
        }
        if (currentId == null) {
            lastId = null
        } else if (currentId != lastId) {
            lastId = currentId
            onCurrent(currentId)
        }
    }

    /** Cambió el video en reproducción: va al historial y se piden los relacionados. */
    private fun onCurrent(id: String) {
        known[id]?.let(library::addHistory)
        val active = session()
        if (active != null && _syncHistory.value) {
            viewModelScope.launch {
                try {
                    YouTube.markWatched(id, active)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PlayLog.w("sync", "historial $id: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
        _related.value = Feed(
            viewModelScope,
            first = { YouTube.related(id, session()).let { p -> p.copy(videos = p.videos.filter { it.id != id }) } },
            next = { YouTube.more("next", it, session()).let { p -> p.copy(videos = p.videos.filter { it.id != id }) } },
        ).also { it.start() }
    }

    /** Terminó el último video de la cola: sigue con el primer relacionado si está activada la reproducción automática. */
    private fun autoNext() {
        val c = _controller.value ?: return
        if (!_settings.value.autoplay || c.hasNextMediaItem() || c.repeatMode != Player.REPEAT_MODE_OFF) return
        val currentId = c.currentMediaItem?.mediaId
        val next = _related.value?.state?.value?.videos?.firstOrNull { it.id != currentId } ?: return
        known[next.id] = next
        c.addMediaItem(itemFor(next))
        c.seekTo(c.mediaItemCount - 1, 0)
        c.prepare()
        c.play()
    }

    /** Si el video ya está descargado se reproduce del archivo: arranca al instante y sin red. */
    private fun itemFor(video: Video): MediaItem =
        Downloads.localFor(video.id)?.let { StreamUri.local(video, Uri.parse(it.uri)) }
            ?: StreamUri.item(video, _settings.value.quality)

    /** Reproduce [video]. Con [keepQueue] entra después del actual en vez de reemplazar la cola. */
    fun play(video: Video, keepQueue: Boolean = false) {
        val c = _controller.value ?: return
        known[video.id] = video
        val item = itemFor(video)
        val start = resumeAt(video)
        if (keepQueue && c.mediaItemCount > 0) {
            val at = c.currentMediaItemIndex + 1
            c.addMediaItem(at, item)
            c.seekTo(at, start)
        } else {
            c.setMediaItem(item, start)
        }
        c.prepare()
        c.play()
        _expanded.value = true
    }

    fun askDownload(video: Video) {
        known[video.id] = video
        _downloadTarget.value = video
    }

    fun dismissDownload() {
        _downloadTarget.value = null
    }

    fun download(video: Video, quality: Int, audioOnly: Boolean) {
        known[video.id] = video
        _downloadTarget.value = null
        val queued = Downloads.enqueue(getApplication<Application>(), DownloadJob(video, quality, audioOnly))
        if (queued) _message.value = "Descarga en cola"
    }

    /** Una lista de videos (playlist, me gusta…) a la que se le elige la calidad antes de bajarla. */
    class BatchTarget(val title: String, val videos: List<Video>)

    private val _batchTarget = MutableStateFlow<BatchTarget?>(null)
    val batchTarget: StateFlow<BatchTarget?> = _batchTarget.asStateFlow()

    fun askDownloadAll(title: String, videos: List<Video>) {
        if (videos.isEmpty()) return
        videos.forEach { known[it.id] = it }
        _batchTarget.value = BatchTarget(title, videos)
    }

    fun dismissDownloadAll() {
        _batchTarget.value = null
    }

    fun downloadAll(videos: List<Video>, quality: Int, audioOnly: Boolean) {
        _batchTarget.value = null
        val added = Downloads.enqueueAll(
            getApplication<Application>(), videos.distinctBy { it.id }.map { DownloadJob(it, quality, audioOnly) },
        )
        _message.value = when (added) {
            0 -> "Ya estaba todo descargado o en cola"
            1 -> "1 descarga en cola"
            else -> "$added descargas en cola"
        }
    }

    /** Reproduce todo lo descargado, un solo archivo por video. */
    fun playAllDownloads() {
        val videos = Downloads.saved.value.map { it.video }.distinctBy { it.id }
        playAll(videos)
    }

    fun cancelDownload(key: String) = Downloads.cancel(key)

    fun dismissFailed(key: String) = Downloads.dismiss(key)

    fun retryDownload(job: DownloadJob) {
        Downloads.dismiss(job.key)
        Downloads.enqueue(getApplication<Application>(), job)
    }

    fun playDownload(saved: SavedDownload) {
        val c = _controller.value ?: return
        known[saved.video.id] = saved.video
        c.setMediaItem(StreamUri.local(saved.video, Uri.parse(saved.uri)), resumeAt(saved.video))
        c.prepare()
        c.play()
        _expanded.value = true
    }

    fun deleteDownload(saved: SavedDownload) {
        viewModelScope.launch(Dispatchers.IO) { Downloads.delete(getApplication<Application>(), saved) }
    }

    fun pruneDownloads() {
        viewModelScope.launch(Dispatchers.IO) { Downloads.prune(getApplication<Application>()) }
    }

    fun playNext(video: Video) {
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return play(video)
        known[video.id] = video
        c.addMediaItem(c.currentMediaItemIndex + 1, itemFor(video))
        _message.value = "Se reproduce a continuación"
    }

    fun enqueue(video: Video) {
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return play(video)
        known[video.id] = video
        c.addMediaItem(itemFor(video))
        _message.value = "Agregado a la cola"
    }

    fun playAll(videos: List<Video>) {
        val c = _controller.value ?: return
        if (videos.isEmpty()) return
        videos.forEach { known[it.id] = it }
        c.setMediaItems(videos.map { itemFor(it) }, 0, resumeAt(videos.first()))
        c.prepare()
        c.play()
        _expanded.value = true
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

    /** Quita lo que viene después del video actual. */
    fun clearUpcoming() {
        val c = _controller.value ?: return
        c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
    }

    fun togglePlay() {
        val c = _controller.value ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            c.prepare()
            c.play()
        }
    }

    fun next() {
        _controller.value?.seekToNextMediaItem()
    }

    fun previous() {
        _controller.value?.seekToPreviousMediaItem()
    }

    fun seekBy(ms: Long) {
        val c = _controller.value ?: return
        val end = c.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        c.seekTo((c.currentPosition + ms).coerceIn(0L, end))
    }

    fun stop() {
        _controller.value?.run {
            stop()
            clearMediaItems()
        }
        _expanded.value = false
        _related.value = null
        lastId = null
    }

    fun setSpeed(speed: Float) {
        _controller.value?.setPlaybackSpeed(speed)
        if (_settings.value.keepSpeed) update { it.copy(speed = speed) }
    }

    /** Mantener apretado acelera a 2x; al soltar vuelve a la velocidad de antes. */
    fun boost(on: Boolean) {
        val c = _controller.value ?: return
        if (on) {
            beforeBoost = c.playbackParameters.speed
            c.setPlaybackSpeed(2f)
        } else {
            c.setPlaybackSpeed(beforeBoost)
        }
    }

    fun setRepeat(on: Boolean) {
        _controller.value?.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    /** Rearma la cola con la calidad nueva y sigue desde el mismo punto. */
    fun setQuality(quality: Int) {
        update { it.copy(quality = quality) }
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return
        val items = List(c.mediaItemCount) { StreamUri.withQuality(c.getMediaItemAt(it), quality) }
        c.setMediaItems(items, c.currentMediaItemIndex, c.currentPosition)
        c.prepare()
    }

    fun update(transform: (Settings) -> Settings) {
        val s = transform(_settings.value)
        _settings.value = s
        prefs.edit()
            .putBoolean("autoplay", s.autoplay).putBoolean("keepSpeed", s.keepSpeed)
            .putFloat("speed", s.speed).putInt("quality", s.quality).putInt("skip", s.skipSeconds)
            .apply()
    }

    /** Pausa la reproducción dentro de [minutes] minutos; 0 la desactiva. */
    fun setSleep(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _sleepEnd.value = null
            return
        }
        _sleepEnd.value = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = viewModelScope.launch {
            delay(minutes * 60_000L)
            _controller.value?.pause()
            _sleepEnd.value = null
            _message.value = "Temporizador: reproducción en pausa"
        }
    }

    fun setExpanded(value: Boolean) {
        _expanded.value = value
    }

    fun setPip(value: Boolean) {
        _pip.value = value
    }

    /** Si al salir de la app conviene seguir viendo en una ventana flotante. */
    fun shouldPip(): Boolean = _expanded.value && _player.value.playing

    // ---------------------------------------------------------------- Cuenta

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
                resetHome()
                _sync.value = SyncState()
                prefs.edit().remove("lastSync").apply()
                syncNow()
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
        library.dropRemotePlaylists()
        _sync.value = SyncState()
        prefs.edit().remove("lastSync").apply()
        resetHome()
    }

    override fun onCleared() {
        MediaController.releaseFuture(future)
    }
}
