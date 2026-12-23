package com.droxm.tube.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryCodecTest {
    @Test
    fun playlistSurvivesJson() {
        val playlist = Playlist("p1", "Favoritos", listOf(Video("a", "Uno", "Canal"), Video("b", "Dos")))
        assertEquals(playlist, Codec.playlist(Codec.toJson(playlist)))
    }

    @Test
    fun progressSurvivesJson() {
        val map = mapOf("a" to WatchProgress(5_000L, 100_000L), "b" to WatchProgress(0L, 0L))
        assertEquals(map, Codec.progress(Codec.toJson(map)))
    }

    @Test
    fun resumeSkipsTheStartAndTheEnd() {
        assertEquals(58_000L, WatchProgress(60_000L, 600_000L).resumeFrom)
        assertEquals(0L, WatchProgress(5_000L, 600_000L).resumeFrom)
        assertEquals(0L, WatchProgress(590_000L, 600_000L).resumeFrom)
    }

    @Test
    fun fractionIsClamped() {
        assertEquals(0.25f, WatchProgress(50L, 200L).fraction, 0.0001f)
        assertEquals(0f, WatchProgress(50L, 0L).fraction, 0.0001f)
    }

    @Test
    fun remoteFlagSurvivesJsonAndDefaultsToLocal() {
        val remote = Playlist("PLabcdefghijk1", "En la cuenta", listOf(Video("a", "Uno")), remote = true)
        assertEquals(remote, Codec.playlist(Codec.toJson(remote)))
        // Lo guardado por versiones viejas no tiene el campo: es una playlist del equipo.
        val old = Codec.toJson(Playlist("p1", "Vieja")).apply { remove("remote") }
        assertEquals(false, Codec.playlist(old).remote)
    }
}
