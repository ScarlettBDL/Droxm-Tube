package com.droxm.tube.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Conversión a JSON, sin depender de Android para poder probarla. */
object Codec {
    fun toJson(v: Video): JSONObject = JSONObject()
        .put("id", v.id).put("title", v.title).put("channel", v.channel)
        .put("channelId", v.channelId.orEmpty()).put("channelAvatar", v.channelAvatar.orEmpty())
        .put("duration", v.duration).put("details", v.details)
        .put("thumbnail", v.thumbnail.orEmpty()).put("published", v.published)

    fun video(o: JSONObject) = Video(
        id = o.getString("id"),
        title = o.optString("title"),
        channel = o.optString("channel"),
        channelId = o.optString("channelId").ifBlank { null },
        channelAvatar = o.optString("channelAvatar").ifBlank { null },
        duration = o.optString("duration"),
        details = o.optString("details"),
        thumbnail = o.optString("thumbnail").ifBlank { null },
        published = o.optLong("published"),
    )

    fun toJson(p: Playlist): JSONObject = JSONObject()
        .put("id", p.id).put("name", p.name).put("remote", p.remote)
        .put("videos", JSONArray().also { array -> p.videos.forEach { array.put(toJson(it)) } })

    fun playlist(o: JSONObject): Playlist {
        val array = o.optJSONArray("videos") ?: JSONArray()
        return Playlist(
            o.getString("id"), o.optString("name"),
            List(array.length()) { video(array.getJSONObject(it)) },
            o.optBoolean("remote"),
        )
    }

    fun toJson(progress: Map<String, WatchProgress>): JSONObject {
        val o = JSONObject()
        progress.forEach { (id, p) -> o.put(id, JSONArray().put(p.position).put(p.duration)) }
        return o
    }

    fun progress(o: JSONObject): Map<String, WatchProgress> {
        val out = LinkedHashMap<String, WatchProgress>()
        for (id in o.keys()) {
            val pair = o.optJSONArray(id) ?: continue
            out[id] = WatchProgress(pair.optLong(0), pair.optLong(1))
        }
        return out
    }

    fun toJson(c: Channel): JSONObject = JSONObject()
        .put("id", c.id).put("name", c.name).put("avatar", c.avatar.orEmpty()).put("info", c.info)

    fun channel(o: JSONObject) = Channel(
        id = o.getString("id"),
        name = o.optString("name"),
        avatar = o.optString("avatar").ifBlank { null },
        info = o.optString("info"),
    )
}

/** Lo que la app guarda en el equipo: canales seguidos, ver más tarde, me gusta, playlists, historial, progreso y búsquedas. */
class Library(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("library", Context.MODE_PRIVATE)

    private val _follows = MutableStateFlow(read("follows", Codec::channel))
    private val _later = MutableStateFlow(read("later", Codec::video))
    private val _history = MutableStateFlow(read("history", Codec::video))
    private val _searches = MutableStateFlow(readStrings("searches"))
    private val _likes = MutableStateFlow(read("likes", Codec::video))
    private val _playlists = MutableStateFlow(read("playlists", Codec::playlist))
    private val _progress = MutableStateFlow(readProgress())

    val follows: StateFlow<List<Channel>> = _follows.asStateFlow()
    val later: StateFlow<List<Video>> = _later.asStateFlow()
    val history: StateFlow<List<Video>> = _history.asStateFlow()
    val searches: StateFlow<List<String>> = _searches.asStateFlow()
    val likes: StateFlow<List<Video>> = _likes.asStateFlow()
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    /** Cuánto se vio de cada video, por id; los más recientes al final. */
    val progress: StateFlow<Map<String, WatchProgress>> = _progress.asStateFlow()

    /** Devuelve true si ahora el canal está seguido. */
    fun toggleFollow(channel: Channel): Boolean {
        val current = _follows.value
        val following = current.none { it.id == channel.id }
        _follows.value = if (following) current + channel else current.filter { it.id != channel.id }
        saveChannels("follows", _follows.value)
        return following
    }

    fun follow(channels: List<Channel>) {
        val known = _follows.value.map { it.id }.toSet()
        _follows.value = _follows.value + channels.filter { it.id !in known }.distinctBy { it.id }
        saveChannels("follows", _follows.value)
    }

    /** Devuelve true si ahora el video está guardado. */
    fun toggleLater(video: Video): Boolean {
        val current = _later.value
        val saved = current.none { it.id == video.id }
        _later.value = if (saved) listOf(video) + current.take(299) else current.filter { it.id != video.id }
        saveVideos("later", _later.value)
        return saved
    }

    fun clearLater() {
        _later.value = emptyList()
        saveVideos("later", emptyList())
    }

    fun addHistory(video: Video) {
        _history.value = (listOf(video) + _history.value.filter { it.id != video.id }).take(150)
        saveVideos("history", _history.value)
    }

    fun clearHistory() {
        _history.value = emptyList()
        saveVideos("history", emptyList())
    }

    /** Devuelve true si ahora el video tiene "me gusta". */
    fun toggleLike(video: Video): Boolean {
        val current = _likes.value
        val liked = current.none { it.id == video.id }
        _likes.value = if (liked) listOf(video) + current.take(299) else current.filter { it.id != video.id }
        saveVideos("likes", _likes.value)
        return liked
    }

    // ------------------------------------------------------- Sincronización con la cuenta

    /**
     * Aplica lo leído de la cuenta. La cuenta manda, salvo que una parte llegue vacía y acá haya
     * datos (casi seguro un cambio de formato de YouTube, no que todo se borró). Con
     * [keepLocal] (primera sincronización) lo que solo estaba en el equipo se conserva.
     */
    fun applySync(pulled: PulledLibrary, keepLocal: Boolean) {
        pulled.likes?.let { remote ->
            val merged = mergeList(_likes.value, remote, keepLocal)
            if (merged != null) {
                _likes.value = merged
                saveVideos("likes", merged)
            }
        }
        pulled.later?.let { remote ->
            val merged = mergeList(_later.value, remote, keepLocal)
            if (merged != null) {
                _later.value = merged
                saveVideos("later", merged)
            }
        }
        pulled.history?.let { remote ->
            if (remote.isNotEmpty()) {
                val ids = remote.map { it.id }.toSet()
                _history.value = (_history.value.filter { it.id !in ids } + remote).take(150)
                saveVideos("history", _history.value)
            }
        }
        pulled.playlists?.let { remote ->
            if (remote.isNotEmpty() || _playlists.value.none { it.remote }) {
                _playlists.value = remote + _playlists.value.filter { !it.remote }
                savePlaylists()
            }
        }
        pulled.channels?.let { if (it.isNotEmpty()) follow(it) }
    }

    private fun mergeList(local: List<Video>, remote: List<Video>, keepLocal: Boolean): List<Video>? {
        if (remote.isEmpty() && local.isNotEmpty() && !keepLocal) return null
        val ids = remote.map { it.id }.toSet()
        val extra = if (keepLocal) local.filter { it.id !in ids } else emptyList()
        return (remote + extra).take(300)
    }

    /** Lo que quedó solo en el equipo y no está en [remote]: es lo que hay que subir la primera vez. */
    fun onlyLocal(local: List<Video>, remote: List<Video>?): List<Video> {
        val ids = remote.orEmpty().map { it.id }.toSet()
        return local.filter { it.id !in ids }
    }

    /** Agrega una playlist ya creada en la cuenta. */
    fun addPlaylist(playlist: Playlist) {
        _playlists.value = _playlists.value.filter { it.id != playlist.id } + playlist
        savePlaylists()
    }

    /** Vuelve a poner una playlist borrada si la cuenta no aceptó el cambio. */
    fun restorePlaylist(playlist: Playlist) {
        if (_playlists.value.none { it.id == playlist.id }) addPlaylist(playlist)
    }

    /** Cambia una playlist del equipo por su versión ya subida a la cuenta. */
    fun replacePlaylist(localId: String, uploaded: Playlist) {
        _playlists.value = _playlists.value.map { if (it.id == localId) uploaded else it }
        savePlaylists()
    }

    /** Al cerrar sesión, las playlists de la cuenta salen del equipo; siguen en YouTube. */
    fun dropRemotePlaylists() {
        _playlists.value = _playlists.value.filter { !it.remote }
        savePlaylists()
    }

    /** Crea la playlist, con [first] adentro si se pasa. */
    fun createPlaylist(name: String, first: Video? = null): Playlist {
        val playlist = Playlist("p${System.currentTimeMillis()}", name, listOfNotNull(first))
        _playlists.value = _playlists.value + playlist
        savePlaylists()
        return playlist
    }

    fun deletePlaylist(id: String) {
        _playlists.value = _playlists.value.filter { it.id != id }
        savePlaylists()
    }

    /** Devuelve true si el video quedó dentro de la playlist. */
    fun toggleInPlaylist(id: String, video: Video): Boolean {
        var inside = false
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id != id) {
                playlist
            } else if (playlist.videos.any { it.id == video.id }) {
                playlist.copy(videos = playlist.videos.filter { it.id != video.id })
            } else {
                inside = true
                playlist.copy(videos = playlist.videos + video)
            }
        }
        savePlaylists()
        return inside
    }

    fun saveProgress(id: String, position: Long, duration: Long) {
        if (duration <= 0L || position < 0L) return
        val updated = LinkedHashMap<String, WatchProgress>(_progress.value)
        updated.remove(id)
        updated[id] = WatchProgress(position, duration)
        while (updated.size > 200) updated.remove(updated.keys.first())
        _progress.value = updated
        prefs.edit().putString("progress", Codec.toJson(updated).toString()).apply()
    }

    fun addSearch(query: String) {
        _searches.value = (listOf(query) + _searches.value.filter { !it.equals(query, true) }).take(20)
        saveStrings("searches", _searches.value)
    }

    fun removeSearch(query: String) {
        _searches.value = _searches.value.filter { it != query }
        saveStrings("searches", _searches.value)
    }

    fun clearSearches() {
        _searches.value = emptyList()
        saveStrings("searches", emptyList())
    }

    private fun <T> read(key: String, parse: (JSONObject) -> T): List<T> = try {
        val array = JSONArray(prefs.getString(key, "[]"))
        List(array.length()) { parse(array.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun readProgress(): Map<String, WatchProgress> = try {
        Codec.progress(JSONObject(prefs.getString("progress", "{}")))
    } catch (e: Exception) {
        emptyMap()
    }

    private fun savePlaylists() {
        val array = JSONArray()
        _playlists.value.forEach { array.put(Codec.toJson(it)) }
        prefs.edit().putString("playlists", array.toString()).apply()
    }

    private fun readStrings(key: String): List<String> = try {
        val array = JSONArray(prefs.getString(key, "[]"))
        List(array.length()) { array.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun saveVideos(key: String, items: List<Video>) {
        val array = JSONArray()
        items.forEach { array.put(Codec.toJson(it)) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    private fun saveChannels(key: String, items: List<Channel>) {
        val array = JSONArray()
        items.forEach { array.put(Codec.toJson(it)) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    private fun saveStrings(key: String, items: List<String>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        prefs.edit().putString(key, array.toString()).apply()
    }
}
