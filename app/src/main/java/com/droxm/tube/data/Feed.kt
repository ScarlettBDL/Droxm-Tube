package com.droxm.tube.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Como `runCatching`, pero sin tragarse la cancelación de la corrutina. */
suspend fun <T> attempt(default: T, block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    default
}

data class FeedState(
    val videos: List<Video> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val continuation: String? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val title: String? = null,
    val avatar: String? = null,
)

/** Una lista que se carga por páginas (inicio, búsqueda, canal, relacionados). */
class Feed(
    private val scope: CoroutineScope,
    private val first: suspend () -> Page,
    private val next: suspend (String) -> Page,
) {
    private val _state = MutableStateFlow(FeedState())
    val state: StateFlow<FeedState> = _state.asStateFlow()
    private var job: Job? = null
    private var started = false

    /** Carga la primera página una sola vez. */
    fun start() {
        if (started) return
        started = true
        reload()
    }

    fun reload() {
        started = true
        job?.cancel()
        _state.value = FeedState()
        job = scope.launch { run(first) }
    }

    fun more() {
        val current = _state.value
        val token = current.continuation ?: return
        if (current.loading || current.error != null) return
        _state.update { it.copy(loading = true) }
        job = scope.launch { run { next(token) } }
    }

    private suspend fun run(fetch: suspend () -> Page) {
        try {
            val page = fetch()
            _state.update {
                it.copy(
                    videos = (it.videos + page.videos).distinctBy(Video::id),
                    channels = (it.channels + page.channels).distinctBy(Channel::id),
                    continuation = page.continuation,
                    loading = false,
                    error = null,
                    title = page.title ?: it.title,
                    avatar = page.avatar ?: it.avatar,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayLog.w("lista", "${e.javaClass.simpleName}: ${e.message}")
            _state.update { it.copy(loading = false, error = "No se pudo cargar: ${e.message}") }
        }
    }
}
