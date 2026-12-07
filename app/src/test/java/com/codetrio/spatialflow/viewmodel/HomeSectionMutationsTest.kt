package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.HomeSection
import com.codetrio.spatialflow.data.innertube.OnlinePlaylist
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSectionMutationsTest {
    @Test fun pinningAndUnpinningMutateOnlySpeedDialAndPreserveOtherFeedSections() {
        val mix = HomeSection("Your Personalized Mix", listOf(item("mix")))
        val recommendations = HomeSection("Recommendations", listOf(item("other")))
        val pinned = song("pin")
        val afterPin = updateHomeSections(listOf(mix, recommendations), listOf(pinned), emptySet())
        assertSame(mix, afterPin[0])
        assertSame(recommendations, afterPin[2])
        assertEquals(listOf("pin"), ids(afterPin[1]))
        val afterUnpin = updateHomeSections(afterPin, emptyList(), emptySet(), setOf("pin"))
        assertEquals(listOf(mix, recommendations), afterUnpin)
    }

    @Test fun pinnedSongsLeadExistingSpeedDialWithoutDuplicatesAndWithNineItemLimit() {
        val speedDial = HomeSection("SPEED DIAL", (0..10).map { item(it.toString()) }, "browse", "params")
        val updated = updateHomeSections(listOf(speedDial), listOf(song("3"), song("new")), emptySet()).single()
        assertEquals(listOf("3", "new", "0", "1", "2", "4", "5", "6", "7"), ids(updated))
        assertEquals("browse", updated.browseEndpoint)
        assertEquals("params", updated.params)
        val unpinned = updateHomeSections(listOf(updated), listOf(song("new")), emptySet(), setOf("3", "new")).single()
        assertEquals("new", ids(unpinned).first())
        assertTrue("3" !in ids(unpinned))
    }

    @Test fun notInterestedRemovesEveryOccurrenceAndEmptySectionsWhilePreservingOtherItemKinds() {
        val playlist = SearchItem.Playlist(OnlinePlaylist("blocked", "Playlist"))
        val sections = listOf(HomeSection("Speed dial", listOf(item("blocked"), item("keep"))),
            HomeSection("Only blocked", listOf(item("blocked"))),
            HomeSection("Mixed", listOf(item("blocked"), playlist)))
        val updated = updateHomeSections(sections, listOf(song("blocked")), setOf("blocked"))
        assertEquals(listOf("Speed dial", "Mixed"), updated.map { it.title })
        assertEquals(listOf("keep"), ids(updated[0]))
        assertEquals(listOf(playlist), updated[1].items)
    }

    private fun song(id: String) = OnlineSong(id, "Song $id", "Artist")
    private fun item(id: String) = SearchItem.Song(song(id))
    private fun ids(section: HomeSection) = section.items.filterIsInstance<SearchItem.Song>().map { it.song.videoId }
}
