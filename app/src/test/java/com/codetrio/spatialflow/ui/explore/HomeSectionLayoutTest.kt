package com.codetrio.spatialflow.ui.explore

import com.codetrio.spatialflow.data.innertube.HomeSection
import com.codetrio.spatialflow.data.innertube.OnlinePlaylist
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.ui.trianglePulse
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSectionLayoutTest {
    @Test fun eachOfTheSixSectionLayoutsGetsItsOwnRecyclingType() {
        val songs = List(5) { SearchItem.Song(OnlineSong("$it", "Song", "Artist")) }
        assertEquals(HomeSectionLayout.PERSONALIZED_MIX, homeSectionLayout(HomeSection("Your Personalized Mix", songs)))
        assertEquals(HomeSectionLayout.SPEED_DIAL, homeSectionLayout(HomeSection("SPEED DIAL", songs)))
        assertEquals(HomeSectionLayout.DISCOVER, homeSectionLayout(HomeSection("Your Daily Discover", songs)))
        assertEquals(HomeSectionLayout.COMMUNITY, homeSectionLayout(HomeSection("From the community", songs)))
        assertEquals(HomeSectionLayout.SONG_COLUMNS, homeSectionLayout(HomeSection("More songs", songs)))
        assertEquals(HomeSectionLayout.CAROUSEL, homeSectionLayout(HomeSection("Playlists",
            listOf(SearchItem.Playlist(OnlinePlaylist("id", "Playlist"))))))
        assertEquals(HomeSectionLayout.SONG_COLUMNS, homeSectionLayout(HomeSection("Your Personalized Mix", songs.take(4))))
    }

    @Test fun sharedClockPulseReversesAndRepeatsWithoutChangingLayout() {
        assertEquals(0f, trianglePulse(0, 350))
        assertEquals(0.5f, trianglePulse(175, 350))
        assertEquals(1f, trianglePulse(350, 350))
        assertEquals(0.5f, trianglePulse(525, 350))
        assertEquals(0f, trianglePulse(700, 350))
        assertEquals(0.5f, trianglePulse(875, 350))
    }
}
