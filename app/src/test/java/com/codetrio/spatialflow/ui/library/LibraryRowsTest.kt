package com.codetrio.spatialflow.ui.library

import com.codetrio.spatialflow.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryRowsTest {
    @Test
    fun emptyGroupsProduceNoRows() {
        assertTrue(prepareLibraryRows(emptyMap()).isEmpty())
    }

    @Test
    fun preservesHeaderOrderSongOrderAndSongInstances() {
        val first = song(4)
        val second = song(2)
        val third = song(9)
        val rows = prepareLibraryRows(linkedMapOf(
            "Z" to listOf(first, second),
            "A" to listOf(third)
        ))

        assertEquals(5, rows.size)
        assertEquals(LibraryRow.Header("Z"), rows[0])
        assertSame(first, (rows[1] as LibraryRow.Song).song)
        assertSame(second, (rows[2] as LibraryRow.Song).song)
        assertEquals(LibraryRow.Header("A"), rows[3])
        assertSame(third, (rows[4] as LibraryRow.Song).song)
    }

    @Test
    fun singleSongIsBothFirstAndLastOfItsGroup() {
        val row = prepareLibraryRows(mapOf("Only" to listOf(song(1))))[1] as LibraryRow.Song

        assertEquals(0, row.localIndex)
        assertEquals(1, row.groupSize)
        assertEquals(row.groupSize - 1, row.localIndex)
    }

    @Test
    fun boundariesRestartAtEachHeaderAndEmptyGroupsRetainTheirHeader() {
        val rows = prepareLibraryRows(linkedMapOf(
            "Empty" to emptyList(),
            "Three" to listOf(song(1), song(2), song(3)),
            "Another empty" to emptyList(),
            "One" to listOf(song(4)),
            "Two" to listOf(song(5), song(6))
        ))

        assertEquals(listOf("Empty", "Three", "Another empty", "One", "Two"),
            rows.filterIsInstance<LibraryRow.Header>().map { it.title })
        assertEquals(listOf(0 to 3, 1 to 3, 2 to 3, 0 to 1, 0 to 2, 1 to 2),
            rows.filterIsInstance<LibraryRow.Song>().map { it.localIndex to it.groupSize })
    }

    @Test
    fun rebuildingAfterFilteringUpdatesSectionSizeAndLastRow() {
        val songs = List(4) { song(it.toLong()) }
        val original = prepareLibraryRows(mapOf("A" to songs))
        val filtered = prepareLibraryRows(mapOf("A" to listOf(songs[0], songs[3])))

        assertEquals(4, (original.last() as LibraryRow.Song).groupSize)
        val last = filtered.last() as LibraryRow.Song
        assertSame(songs[3], last.song)
        assertEquals(1, last.localIndex)
        assertEquals(2, last.groupSize)
        assertEquals(4, (original[1] as LibraryRow.Song).groupSize)
    }

    @Test
    fun allRowsMatchPreviousSectionScansForMixedAndLargeGroups() {
        val groups = linkedMapOf(
            "Empty" to emptyList(),
            "Large" to List(5_000) { song(it.toLong()) },
            "One" to listOf(song(6_000)),
            "Small" to List(17) { song(7_000L + it) }
        )
        val oldRows = mutableListOf<Any>()
        for ((header, songs) in groups) {
            oldRows.add(header)
            oldRows.addAll(songs)
        }
        val rows = prepareLibraryRows(groups)

        assertEquals(oldRows.size, rows.size)
        oldRows.forEachIndexed { index, item ->
            when (item) {
                is String -> assertEquals(LibraryRow.Header(item), rows[index])
                is SongItem -> {
                    var sectionStartIndex = index
                    for (i in index - 1 downTo 0) {
                        if (oldRows[i] is String) {
                            sectionStartIndex = i + 1
                            break
                        }
                        if (i == 0) sectionStartIndex = 0
                    }
                    var count = 0
                    for (i in sectionStartIndex until oldRows.size) {
                        if (oldRows[i] is String) break
                        count++
                    }
                    val row = rows[index] as LibraryRow.Song
                    assertSame(item, row.song)
                    assertEquals(index - sectionStartIndex, row.localIndex)
                    assertEquals(count, row.groupSize)
                }
            }
        }
    }

    private fun song(id: Long) = SongItem(
        id = id, title = "Song $id", artist = "Artist", albumId = 0,
        path = null, duration = 180_000, dateAdded = 0, data = null
    )
}
