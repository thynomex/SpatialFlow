package com.codetrio.spatialflow.ui.player

import com.codetrio.spatialflow.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QueueSongKeysTest {
    @Test fun keysFollowTracksAcrossReorderWithDuplicateNumericIds() {
        val first = song(1, "/first.mp3")
        val collision = song(1, "/second.mp3")
        val other = song(2, "/other.mp3")
        val cache = QueueSongKeys()
        val songs = listOf(first, collision, other, first)
        val before = cache.forSongs(songs)
        assertSame(before, cache.forSongs(songs))
        assertEquals(4, before.toSet().size)
        val after = cache.forSongs(listOf(other, collision, first, first))
        assertEquals(listOf(before[2], before[1], before[0], before[3]), after)
    }

    private fun song(id: Long, path: String) = SongItem(id, "Track", "Artist", 0, path, 10, 0, path)
}
