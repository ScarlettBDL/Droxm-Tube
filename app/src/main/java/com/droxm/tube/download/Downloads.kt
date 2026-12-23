package com.droxm.tube.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.droxm.tube.data.Codec
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.StreamResolver
import com.droxm.tube.data.Video
import com.droxm.tube.playback.DownloadService
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Qué bajar: [quality] es el tope de resolución; en [audioOnly] no se usa. */
data class DownloadJob(val video: Video, val quality: Int, val audioOnly: Boolean) {
    val key: String get() = "${video.id}:${if (audioOnly) "a" else "v"}"
}

sealed interface DownloadState {
    data object Queued : DownloadState
    data class Running(val fraction: Float, val phase: String) : DownloadState
    data class Failed(val reason: String) : DownloadState
}

data class ActiveDownload(val job: DownloadJob, val state: DownloadState)

/** Una descarga terminada. [height] es la resolución real; 0 en el audio. */
data class SavedDownload(val video: Video, val audioOnly: Boolean, val height: Int, val uri: String) {
    val key: String get() = "${video.id}:${if (audioOnly) "a" else "v"}"
}

/**
 * Cola de descargas en segundo plano, de a una por vez. Lo terminado se recuerda en
 * preferencias; los archivos viven en `Movies/Droxm` y `Music/Droxm`.
 *
 * Un video se baja como dos pistas (video H.264 y audio AAC) que se unen en un MP4. Si el
 * video no ofrece H.264 o AAC, se usa el formato de 360p que ya trae las dos juntas.
 */
object Downloads {
    private const val PREFS = "downloads"
    private const val SAVED = "saved"
    private const val MAX_ATTEMPTS = 3
    private const val PAUSE_BETWEEN_MS = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<DownloadJob>(Channel.UNLIMITED)
    private val cancelled = Collections.synchronizedSet(mutableSetOf<String>())
    private var started = false
    private var appContext: Context? = null

    @Volatile
    private var current: Pair<String, Job>? = null

    private val _active = MutableStateFlow<List<ActiveDownload>>(emptyList())
    val active: StateFlow<List<ActiveDownload>> = _active.asStateFlow()

    private val _saved = MutableStateFlow<List<SavedDownload>>(emptyList())
    val saved: StateFlow<List<SavedDownload>> = _saved.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            _saved.value = readSaved(context.applicationContext)
        }
    }

    /** @return false si ya estaba descargado o en curso. */
    fun enqueue(context: Context, job: DownloadJob): Boolean {
        init(context)
        val known = _saved.value.firstOrNull { it.key == job.key }
        if (known != null) {
            if (DownloadStore.exists(context, Uri.parse(known.uri))) {
                _events.tryEmit("Ya está descargado: ${job.video.title}")
                return false
            }
            // El archivo ya no está (lo borró el usuario o el sistema): se olvida.
            _saved.update { list -> list.filter { it.key != job.key } }
            writeSaved(context, _saved.value)
        }
        val running = _active.value.firstOrNull { it.job.key == job.key }
        if (running != null && running.state !is DownloadState.Failed) return false
        cancelled.remove(job.key)
        progress(job, DownloadState.Queued)
        queue.trySend(job)
        startWorker()
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        return true
    }

    /** El archivo local de [videoId] si ya se bajó: se prefiere el video al audio. */
    fun localFor(videoId: String): SavedDownload? {
        val mine = _saved.value.filter { it.video.id == videoId }
        return mine.firstOrNull { !it.audioOnly } ?: mine.firstOrNull()
    }

    /** Encola varios a la vez (una playlist). @return cuántos se agregaron; el resto ya estaba. */
    fun enqueueAll(context: Context, jobs: List<DownloadJob>): Int =
        jobs.count { enqueueQuiet(context, it) }

    /** Como [enqueue] pero sin un aviso por cada video ya descargado. */
    private fun enqueueQuiet(context: Context, job: DownloadJob): Boolean {
        init(context)
        if (_saved.value.any { it.key == job.key }) return false
        return enqueue(context, job)
    }

    fun cancel(key: String) {
        cancelled.add(key)
        current?.takeIf { it.first == key }?.second?.cancel()
        remove(key)
    }

    fun dismiss(key: String) = remove(key)

    /** ¿Queda algo por bajar? El servicio lo usa para saber cuándo retirarse. */
    fun busy(): Boolean = _active.value.any { it.state !is DownloadState.Failed }

    fun delete(context: Context, saved: SavedDownload) {
        init(context)
        DownloadStore.delete(context, Uri.parse(saved.uri))
        _saved.update { list -> list.filter { it.key != saved.key } }
        writeSaved(context, _saved.value)
    }

    /** Olvida lo que el usuario borró desde fuera de la app. */
    fun prune(context: Context) {
        init(context)
        val before = _saved.value
        val after = before.filter { DownloadStore.exists(context, Uri.parse(it.uri)) }
        if (after.size != before.size) {
            _saved.value = after
            writeSaved(context, after)
        }
    }

    private fun startWorker() {
        synchronized(this) {
            if (started) return
            started = true
            scope.launch {
                for (job in queue) {
                    if (cancelled.remove(job.key)) {
                        remove(job.key)
                        continue
                    }
                    val child = scope.launch { download(job) }
                    current = job.key to child
                    child.join()
                    current = null
                    // Una pausa entre videos: pedidos en ráfaga son lo que más rápido hace que googlevideo corte.
                    delay(PAUSE_BETWEEN_MS)
                }
            }
        }
    }

    private suspend fun download(job: DownloadJob) {
        val context = appContext ?: return
        try {
            progress(job, DownloadState.Running(0f, "Preparando"))
            val result = withRetry(context, job)
            finish(context, job, result)
        } catch (e: CancellationException) {
            remove(job.key)
            throw e
        } catch (e: Exception) {
            PlayLog.w("descarga", "${job.video.id}: ${e.javaClass.simpleName}: ${e.message}")
            progress(job, DownloadState.Failed(e.message ?: "Error de descarga"))
            _events.tryEmit("No se pudo descargar: ${job.video.title}")
        }
    }

    private class Result(val uri: Uri, val height: Int)

    /**
     * Hasta [MAX_ATTEMPTS] intentos. Cada uno resuelve de nuevo (URLs frescas, formatos probados) y
     * entre uno y otro se espera más, porque un bloqueo de googlevideo suele ser por exceso de pedidos.
     */
    private suspend fun withRetry(context: Context, job: DownloadJob): Result {
        var attempt = 1
        while (true) {
            try {
                return execute(context, job)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlayLog.w("descarga", "${job.video.id} intento $attempt de $MAX_ATTEMPTS: ${e.javaClass.simpleName}: ${e.message}")
                if (attempt >= MAX_ATTEMPTS || !retriable(e)) throw e
                progress(job, DownloadState.Running(0f, "Reintentando ($attempt de $MAX_ATTEMPTS)"))
                delay(if (attempt == 1) 3_000L else 8_000L)
                attempt++
            }
        }
    }

    private fun retriable(e: Exception) = e is Downloader.Refused || e is StreamResolver.NoUsableUrl ||
        e is java.net.SocketException || e is java.net.SocketTimeoutException || e is javax.net.ssl.SSLException

    private suspend fun execute(context: Context, job: DownloadJob): Result {
        progress(job, DownloadState.Running(0f, "Buscando el video"))
        val plan = withContext(Dispatchers.IO) {
            StreamResolver.resolveForDownload(job.video.id, job.quality, job.audioOnly)
        }
        return if (job.audioOnly) {
            saveAudio(context, job, plan.audio ?: throw IOException("Este video no ofrece audio en M4A"))
        } else {
            saveVideo(context, job, plan)
        }
    }

    private suspend fun saveAudio(context: Context, job: DownloadJob, audio: com.droxm.tube.data.Media): Result {
        val name = Names.fileName(job.video.title, "", "m4a", job.video.id)
        val pending = DownloadStore.begin(context, name, DownloadStore.Kind.AUDIO, job.video.title)
        try {
            val total = Downloader.length(audio) ?: 0L
            var done = 0L
            pending.openStream().use { sink ->
                Downloader.fetch(audio, sink) { n ->
                    done += n
                    if (total > 0) progress(job, DownloadState.Running(done.toFloat() / total, "Descargando audio"))
                }
            }
            return Result(pending.commit(), 0)
        } catch (e: Throwable) {
            pending.abort()
            throw e
        }
    }

    private suspend fun saveVideo(context: Context, job: DownloadJob, plan: StreamResolver.DownloadPlan): Result {
        val video = plan.video
        val audio = plan.audio
        if (video != null && audio != null) return merge(context, job, video, audio)
        val muxed = plan.muxed
            ?: throw IOException("No hay una calidad H.264 con audio para guardar este video")
        val name = Names.fileName(job.video.title, "${muxed.height}p", "mp4", job.video.id)
        val pending = DownloadStore.begin(context, name, DownloadStore.Kind.VIDEO, job.video.title)
        try {
            val total = Downloader.length(muxed) ?: 0L
            var done = 0L
            pending.openStream().use { sink ->
                Downloader.fetch(muxed, sink) { n ->
                    done += n
                    if (total > 0) progress(job, DownloadState.Running(done.toFloat() / total, "Descargando video"))
                }
            }
            return Result(pending.commit(), muxed.height)
        } catch (e: Throwable) {
            pending.abort()
            throw e
        }
    }

    private suspend fun merge(
        context: Context,
        job: DownloadJob,
        video: com.droxm.tube.data.Media,
        audio: com.droxm.tube.data.Media,
    ): Result {
        val dir = File(context.cacheDir, "dl").apply { mkdirs() }
        val videoFile = File(dir, "${job.video.id}-v.tmp")
        val audioFile = File(dir, "${job.video.id}-a.tmp")
        val name = Names.fileName(job.video.title, "${video.height}p", "mp4", job.video.id)
        val pending = DownloadStore.begin(context, name, DownloadStore.Kind.VIDEO, job.video.title)
        try {
            val total = (Downloader.length(video) ?: 0L) + (Downloader.length(audio) ?: 0L)
            var done = 0L
            fun report(phase: String) {
                val fraction = if (total > 0) done.toFloat() / total * 0.94f else 0f
                progress(job, DownloadState.Running(fraction, phase))
            }
            FileOutputStream(videoFile).use { sink ->
                Downloader.fetch(video, sink) { n ->
                    done += n
                    report("Descargando video")
                }
            }
            FileOutputStream(audioFile).use { sink ->
                Downloader.fetch(audio, sink) { n ->
                    done += n
                    report("Descargando audio")
                }
            }
            progress(job, DownloadState.Running(0.95f, "Uniendo audio y video"))
            pending.openDescriptor().use { Merger.merge(videoFile.path, audioFile.path, it.fileDescriptor) }
            return Result(pending.commit(), video.height)
        } catch (e: Throwable) {
            pending.abort()
            throw e
        } finally {
            videoFile.delete()
            audioFile.delete()
        }
    }

    private fun finish(context: Context, job: DownloadJob, result: Result) {
        val saved = SavedDownload(job.video, job.audioOnly, result.height, result.uri.toString())
        _saved.update { list -> listOf(saved) + list.filter { it.key != saved.key } }
        writeSaved(context, _saved.value)
        remove(job.key)
        _events.tryEmit("Descarga lista: ${job.video.title}")
    }

    private fun progress(job: DownloadJob, state: DownloadState) {
        _active.update { list ->
            val entry = ActiveDownload(job, state)
            if (list.any { it.job.key == job.key }) list.map { if (it.job.key == job.key) entry else it }
            else list + entry
        }
    }

    private fun remove(key: String) {
        _active.update { list -> list.filter { it.job.key != key } }
    }

    private fun readSaved(context: Context): List<SavedDownload> = try {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SAVED, "[]"))
        List(array.length()) {
            val o = array.getJSONObject(it)
            SavedDownload(Codec.video(o.getJSONObject("video")), o.optBoolean("audioOnly"), o.optInt("height"), o.getString("uri"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun writeSaved(context: Context, list: List<SavedDownload>) {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject().put("video", Codec.toJson(it.video)).put("audioOnly", it.audioOnly)
                    .put("height", it.height).put("uri", it.uri)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SAVED, array.toString()).apply()
    }
}
