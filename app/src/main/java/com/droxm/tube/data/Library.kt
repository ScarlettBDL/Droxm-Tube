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

    fun toJson(c: Channel): JSONObject = JSONObject()
        .put("id", c.id).put("name", c.name).put("avatar", c.avatar.orEmpty()).put("info", c.info)

    fun channel(o: JSONObject) = Channel(
        id = o.getString("id"),
        name = o.optString("name"),
        avatar = o.optString("avatar").ifBlank { null },
        info = o.optString("info"),
    )
}

/** Lo que la app guarda en el equipo: canales seguidos, ver más tarde, historial y búsquedas. */
class Library(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("library", Context.MODE_PRIVATE)

    private val _follows = MutableStateFlow(read("follows", Codec::channel))
    private val _later = MutableStateFlow(read("later", Codec::video))
    private val _history = MutableStateFlow(read("history", Codec::video))
    private val _searches = MutableStateFlow(readStrings("searches"))

    val follows: StateFlow<List<Channel>> = _follows.asStateFlow()
    val later: StateFlow<List<Video>> = _later.asStateFlow()
    val history: StateFlow<List<Video>> = _history.asStateFlow()
    val searches: StateFlow<List<String>> = _searches.asStateFlow()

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
