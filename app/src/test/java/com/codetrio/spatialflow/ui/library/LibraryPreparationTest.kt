package com.codetrio.spatialflow.ui.library

import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_OFF
import com.codetrio.spatialflow.viewmodel.nextQueueIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.atomic.AtomicReferenceArray

class LibraryPreparationTest {
    @Test
    fun allSortModesQueueSongsInDisplayedSectionOrder() = runTest {
        val songs = listOf(
            song(1, "Zulu", "Beta", duration = 700_000, added = NOW - 400 * DAY),
            song(2, "alpha", "Alpha", duration = 70_000, added = NOW),
            song(3, "Apple", "beta", duration = 150_000, added = NOW - DAY),
            song(4, "9 lives", "", duration = 300_000, added = NOW - 3 * DAY),
            song(5, "", "Alpha", duration = 500_000, added = NOW - 20 * DAY)
        )
        val expected = mapOf(
            SortOrder.A_Z to listOf("#", "A", "Z"),
            SortOrder.ARTIST to listOf("Unknown Artist", "Alpha", "Beta", "beta"),
            SortOrder.DURATION to listOf("Over 10 min", "6-10 min", "4-6 min", "2-4 min", "Under 2 min"),
            SortOrder.DATE_ADDED to listOf("Today", "Yesterday", "This Week", "This Month", "Older")
        )
        for (order in SortOrder.entries) {
            val snapshot = prepareLibrarySnapshot(songs, order, "", NOW)
            assertEquals(expected[order], snapshot.rows.mapNotNull { (it.row as? LibraryRow.Header)?.title })
            assertEquals(order.name, referenceSongs(songs, order), snapshot.filteredSongs)
            assertSame(songs, snapshot.sourceSongs)
            val rows = snapshot.rows.map { it.row }
            for (index in rows.indices) {
                val row = rows[index] as? LibraryRow.Song ?: continue
                val headerIndex = (index - 1 downTo 0).first { rows[it] is LibraryRow.Header }
                val end = (index + 1 until rows.size).firstOrNull { rows[it] is LibraryRow.Header } ?: rows.size
                assertEquals(index - headerIndex - 1, row.localIndex)
                assertEquals(end - headerIndex - 1, row.groupSize)
            }
        }
    }

    @Test
    fun nextFromEachPickedRowFollowsTheDisplayedQueueAcrossSections() = runTest {
        val repeated = song(7, "Zulu track", "Mix", duration = 500_000, added = NOW - DAY)
        val other = song(7, "Alpha track", "mix", duration = 300_000, added = NOW)
        val last = song(3, "Bravo track", "Mix", duration = 120_000, added = NOW - 90 * DAY)
        val hidden = song(4, "Solo track", "Other", duration = 200_000, added = NOW - 2 * DAY)
        val songs = listOf(last, repeated, hidden, other, repeated)
        val library = prepareLibraryIndex(songs, NOW)
        val random = Random(1L)
        for (order in SortOrder.entries) {
            for (query in listOf("", "track", "mix")) {
                val snapshot = library.prepare(order, query, NOW)
                val expected = referenceSongs(songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }, order)
                var ordinal = 0
                for ((rowIndex, keyedRow) in snapshot.rows.withIndex()) {
                    val picked = snapshot.rows.songIndexAt(rowIndex)
                    val row = keyedRow.row
                    if (row is LibraryRow.Header) {
                        assertEquals(-1, picked)
                        continue
                    }
                    assertEquals(ordinal, picked)
                    assertSame(expected[ordinal], snapshot.filteredSongs[picked])
                    assertSame((row as LibraryRow.Song).song, snapshot.filteredSongs[picked])
                    val next = nextQueueIndex(snapshot.filteredSongs.size, picked, REPEAT_OFF, false, random)
                    if (ordinal == expected.lastIndex) assertEquals(-1, next)
                    else assertSame(expected[ordinal + 1], snapshot.filteredSongs[next])
                    ordinal++
                }
                assertEquals(expected.size, ordinal)
            }
        }
    }

    @Test
    fun keysSurviveSortingRegroupingAndSearchWithDuplicateNumericIds() = runTest {
        val first = song(1, "Zulu", "A").apply { videoId = "video:one" }
        val second = song(1, "Alpha", "B").apply { videoId = "video:two" }
        val third = song(1, "Third", "C", path = "/local/third.mp3")
        val fourth = song(1, "Last", "D", path = "/local/fourth.mp3")
        val songs = listOf(first, second, third, fourth)
        val alphabetic = prepareLibrarySnapshot(songs, SortOrder.A_Z, "", NOW)
        val artist = prepareLibrarySnapshot(songs, SortOrder.ARTIST, "", NOW)
        val filtered = prepareLibrarySnapshot(songs, SortOrder.DURATION, "Last", NOW)
        assertEquals(alphabetic.rows.size, alphabetic.rows.map { it.key }.toSet().size)
        assertEquals(songKeys(alphabetic).toSet(), songKeys(artist).toSet())
        val fourthKey = alphabetic.rows.first { (it.row as? LibraryRow.Song)?.song === fourth }.key
        assertEquals(listOf(fourthKey), songKeys(filtered))
        assertTrue(alphabetic.rows.filter { it.row is LibraryRow.Header }.none { it.key in songKeys(alphabetic) })
    }

    @Test
    fun identicalSourceDuplicatesKeepUniqueOccurrencesAfterFiltering() = runTest {
        val first = song(7, "First copy", "A", path = "/same.mp3")
        val second = song(7, "Second copy", "B", path = "/same.mp3")
        val songs = listOf(first, second, second)
        val original = prepareLibrarySnapshot(songs, SortOrder.A_Z, "", NOW)
        val filtered = prepareLibrarySnapshot(songs, SortOrder.ARTIST, "Second", NOW)
        assertEquals(3, songKeys(original).toSet().size)
        assertEquals(songKeys(original).drop(1).toSet(), songKeys(filtered).toSet())
    }

    @Test
    fun filteringMatchesArtistCaseAndKeepsExactVisibleSongInstances() = runTest {
        val first = song(1, "Other", "Needle Artist")
        val second = song(2, "needle title", "Other")
        val songs = listOf(first, song(3, "No match", "Other"), second)
        val snapshot = prepareLibrarySnapshot(songs, SortOrder.A_Z, "NEEDLE", NOW)
        assertEquals(listOf(second, first), snapshot.filteredSongs)
        val shown = snapshot.rows.mapNotNull { (it.row as? LibraryRow.Song)?.song }
        assertSame(second, shown[0])
        assertSame(first, shown[1])
        assertTrue(prepareLibrarySnapshot(songs, SortOrder.A_Z, "missing", NOW).rows.isEmpty())
    }

    @Test
    fun alphabeticalHeadersKeepUnicodeExpansionAndNonLetters() = runTest {
        val songs = listOf(song(1, "ßong"), song(2, "9 song"), song(3, ""))
        val headers = prepareLibrarySnapshot(songs, SortOrder.A_Z, "", NOW).rows
            .mapNotNull { (it.row as? LibraryRow.Header)?.title }
        assertEquals(listOf("#", "S"), headers)
    }

    @Test
    fun requestAndSnapshotEqualityCannotHideMetadataEdits() = runTest {
        val original = listOf(song(1, "Old"))
        val edited = listOf(song(1, "New"))
        assertEquals(original, edited) // SongItem intentionally compares numeric IDs only.
        assertEquals(LibrarySourceKey(original), LibrarySourceKey(original))
        assertNotEquals(LibrarySourceKey(original), LibrarySourceKey(edited))
        val snapshot = prepareLibrarySnapshot(original, SortOrder.A_Z, "", NOW)
        assertTrue(snapshot.matches(original, SortOrder.A_Z, ""))
        assertTrue(!snapshot.matches(edited, SortOrder.A_Z, ""))
        assertTrue(!snapshot.matches(original, SortOrder.ARTIST, ""))
        assertTrue(!snapshot.matches(original, SortOrder.A_Z, "new query"))
        assertNotEquals(snapshot,
            prepareLibrarySnapshot(edited, SortOrder.A_Z, "", NOW))
    }

    @Test
    fun cancelledPreparationStopsBeforeReadingSource() = runTest {
        var accessed = false
        val songs = object : AbstractList<SongItem>() {
            override val size: Int get() { accessed = true; return 5000 }
            override fun get(index: Int): SongItem { accessed = true; return song(index.toLong()) }
        }
        var cancellationObserved = false
        val job = launch {
            cancel()
            try {
                prepareLibrarySnapshot(songs, SortOrder.A_Z, "", NOW)
            } catch (_: CancellationException) {
                cancellationObserved = true
            }
        }
        job.join()
        assertTrue(cancellationObserved)
        assertTrue(!accessed)
    }

    @Test
    fun cancellationDuringLargeSourceStopsBeforePublishingRows() = runTest {
        var reads = 0
        var cancelled = false
        var cancelWork: () -> Unit = {}
        val source = object : AbstractList<SongItem>() {
            override val size = 5000
            override fun get(index: Int): SongItem {
                reads++
                if (reads == 200) cancelWork()
                return song(index.toLong())
            }
        }
        val work = launch {
            cancelWork = { cancel() }
            try {
                prepareLibrarySnapshot(source, SortOrder.A_Z, "", NOW)
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        work.join()
        assertTrue(cancelled)
        assertTrue("Preparation must notice cancellation between chunks", reads < 500)
    }

    @Test
    fun indexBuildsOnlyRequestedOrdersAndRetainsThemWhenSwitching() = runTest {
        val index = prepareLibraryIndex(List(512) { song(it.toLong()) }, NOW)
        assertEquals(Long.MAX_VALUE, index.nextDateChangeSeconds)
        for (order in SortOrder.entries) {
            assertTrue(index.cachedSnapshot(order, "", NOW) == null)
            assertTrue(index.filterCachedSnapshot(order, "Needle", NOW, Long.MAX_VALUE) {
                error("An unbuilt order must not sort or filter on the caller thread")
            } == null)
        }
        val artist = index.prepare(SortOrder.ARTIST, "", NOW)
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "", NOW) == null)
        assertTrue(index.cachedSnapshot(SortOrder.DATE_ADDED, "", NOW) == null)
        assertTrue(index.cachedSnapshot(SortOrder.DURATION, "", NOW) == null)
        val duration = index.prepare(SortOrder.DURATION, "", NOW)
        assertSame(artist, index.prepare(SortOrder.ARTIST, "", NOW))
        assertSame(duration, index.prepare(SortOrder.DURATION, "", NOW))
        assertEquals(Long.MAX_VALUE, index.nextDateChangeSeconds)
        index.prepare(SortOrder.DATE_ADDED, "", NOW)
        assertEquals(NOW + DAY, index.nextDateChangeSeconds)
    }

    @Test
    fun indexCachesEmptySortsAndRows() = runTest {
        val first = song(1, "First")
        val second = song(2, "Second")
        val index = prepareLibraryIndex(listOf(first, second), NOW)
        for (order in SortOrder.entries) {
            val cached = index.prepare(order, "", NOW)
            assertSame(cached, index.cachedSnapshot(order, "", NOW))
            assertSame(cached.rows, index.prepare(order, "", NOW).rows)
            assertSame(cached.rows[1], cached.rows[1])
        }
    }

    @Test
    fun indexCachesCaseInsensitiveQueries() = runTest {
        val first = song(1, "Needle one", "Artist")
        val second = song(2, "Other", "Needle artist")
        val index = prepareLibraryIndex(listOf(first, second), NOW)
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "needle", NOW) == null)
        val prepared = index.prepare(SortOrder.A_Z, "NEEDLE", NOW)
        val lowercase = index.cachedSnapshot(SortOrder.A_Z, "needle", NOW)!!
        assertTrue(lowercase.matches(index.sourceSongs, SortOrder.A_Z, "needle"))
        assertSame(prepared.rows, lowercase.rows)
        assertSame(lowercase, index.prepare(SortOrder.A_Z, "needle", NOW))
    }

    @Test
    fun keysUseLongForUniqueIdsAndStringsOnlyForDuplicates() = runTest {
        val unique = song(10, "Unique")
        val duplicateA = song(11, "Duplicate A", path = "/a.mp3")
        val duplicateB = song(11, "Duplicate B", path = "/b.mp3")
        val rows = prepareLibrarySnapshot(listOf(unique, duplicateA, duplicateB), SortOrder.A_Z, "", NOW)
            .rows.filter { it.row is LibraryRow.Song }
        assertTrue(rows.first { (it.row as LibraryRow.Song).song === unique }.key is Long)
        assertTrue(rows.filter { (it.row as LibraryRow.Song).song !== unique }.all { it.key is String })
        assertEquals(3, rows.map { it.key }.toSet().size)
    }

    @Test
    fun dateSortExpiresAtTheNextBucketBoundary() = runTest {
        val added = NOW - 86_399L
        val index = prepareLibraryIndex(listOf(song(1, "Almost yesterday", added = added)), NOW)
        val today = index.prepare(SortOrder.DATE_ADDED, "", NOW)
        assertEquals("Today", (today.rows[0].row as LibraryRow.Header).title)
        assertEquals(NOW + 1, index.nextDateChangeSeconds)
        assertTrue(index.cachedSnapshot(SortOrder.DATE_ADDED, "", NOW + 1) == null)
        val yesterday = index.prepare(SortOrder.DATE_ADDED, "", NOW + 1)
        assertEquals("Yesterday", (yesterday.rows[0].row as LibraryRow.Header).title)
    }

    @Test
    fun queryPreparationNeverReadsOrRebuildsTheOriginalSourceAgain() = runTest {
        val backing = List(256) { song(it.toLong(), "Title $it", "Artist ${it % 7}") }
        var reads = 0
        var mayRead = true
        val songs = object : AbstractList<SongItem>() {
            override val size = backing.size
            override fun get(index: Int): SongItem {
                check(mayRead) { "Preparation reread its source after indexing" }
                reads++
                return backing[index]
            }
        }
        val index = prepareLibraryIndex(songs, NOW)
        assertEquals(backing.size, reads)
        mayRead = false
        for (order in SortOrder.entries) {
            val query = index.prepare(order, "Artist 3", NOW)
            assertEquals(referenceSongs(backing.filter { it.artist == "Artist 3" }, order), query.filteredSongs)
            assertEquals(query.filteredSongs.size, query.rows.count { it.row is LibraryRow.Song })
            assertSame(query, index.prepare(order, "Artist 3", NOW))
        }
        assertEquals(backing.size, reads)
    }

    @Test
    fun filteredArtistTiesKeepTheFirstSurvivingSectionOrder() = runTest {
        val songs = listOf(
            song(1, "Hidden", "beta"),
            song(2, "Needle first", "Beta"),
            song(3, "Needle second", "beta")
        )
        val index = prepareLibraryIndex(songs, NOW)
        val all = index.prepare(SortOrder.ARTIST, "", NOW)
        val filtered = index.prepare(SortOrder.ARTIST, "Needle", NOW)
        assertEquals(listOf("beta", "Beta"), headers(all))
        assertEquals(listOf("Beta", "beta"), headers(filtered))
        assertEquals(listOf(2L, 3L), filtered.rows.mapNotNull { (it.row as? LibraryRow.Song)?.song?.id })
        filtered.rows.filter { it.row is LibraryRow.Song }.forEach {
            val row = it.row as LibraryRow.Song
            assertEquals(0, row.localIndex)
            assertEquals(1, row.groupSize)
            assertSame(it, filtered.rows.first { candidate -> candidate.key == it.key })
        }
    }

    @Test
    fun filteredWholeSectionsReuseTheirExistingRowObjects() = runTest {
        val alpha = song(1, "A needle", "First")
        val bravo = song(2, "B other", "Second")
        val index = prepareLibraryIndex(listOf(alpha, bravo), NOW)
        val all = index.prepare(SortOrder.A_Z, "", NOW)
        val filtered = index.prepare(SortOrder.A_Z, "needle", NOW)
        assertSame(all.rows[0], filtered.rows[0])
        assertSame(all.rows[1], filtered.rows[1])
    }

    @Test
    fun unicodeSearchMatchesTheOriginalIgnoreCaseBehavior() = runTest {
        val songs = listOf(song(1, "İstanbul"), song(2, "Σigma ς"), song(3, "long ſ"),
            song(4, "ßong"), song(5, "𐐀 song"), song(6, "plain"))
        val index = prepareLibraryIndex(songs, NOW)
        for (query in listOf("i", "I", "ı", "σ", "ς", "s", "SS", "𐐨", "𐐀")) {
            val expected = songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
            assertEquals(query, referenceSongs(expected, SortOrder.A_Z), index.prepare(SortOrder.A_Z, query, NOW).filteredSongs)
        }
    }

    @Test
    fun queryCachesAreBoundedAndNeverEvictTheEmptySort() = runTest {
        val index = prepareLibraryIndex(List(4) { song(it.toLong()) }, NOW)
        val empty = index.prepare(SortOrder.A_Z, "", NOW)
        index.prepare(SortOrder.A_Z, "one", NOW)
        index.prepare(SortOrder.A_Z, "two", NOW)
        index.prepare(SortOrder.A_Z, "three", NOW)
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "one", NOW) == null)
        assertSame(empty, index.cachedSnapshot(SortOrder.A_Z, "", NOW))
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "two", NOW) != null)
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "three", NOW) != null)
    }

    @Test
    fun cancelledWarmPreparationCannotReturnOrPublishCachedRows() = runTest {
        val index = prepareLibraryIndex(List(512) { song(it.toLong()) }, NOW)
        val cached = index.prepare(SortOrder.A_Z, "1", NOW)
        var cancellationObserved = false
        val work = launch {
            cancel()
            try { index.prepare(SortOrder.A_Z, "1", NOW) }
            catch (_: CancellationException) { cancellationObserved = true }
        }
        work.join()
        assertTrue(cancellationObserved)
        assertSame(cached, index.cachedSnapshot(SortOrder.A_Z, "1", NOW))
        assertTrue(index.cachedSnapshot(SortOrder.ARTIST, "never prepared", NOW) == null)
    }

    @Test
    fun duplicateExtremeLongIdsNeverCollideWithNumericOrHeaderKeys() = runTest {
        val songs = listOf(song(Long.MIN_VALUE, "A"), song(Long.MAX_VALUE, "B"),
            song(0, "C"), song(-1, "D"), song(-1, "E"))
        val index = prepareLibraryIndex(songs, NOW)
        val keys = index.prepare(SortOrder.A_Z, "", NOW).rows.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.contains(Long.MIN_VALUE))
        assertTrue(keys.contains(Long.MAX_VALUE))
        assertTrue(keys.contains(0L))
        assertTrue(!keys.contains(-1L))
    }

    @Test
    fun dateCacheAlsoInvalidatesOnClockRollbackAndKeepsOlderBucketsStable() = runTest {
        val index = prepareLibraryIndex(listOf(song(1, "Older", added = NOW - 400 * DAY)), NOW)
        val older = index.prepare(SortOrder.DATE_ADDED, "", NOW)
        assertSame(older, index.cachedSnapshot(SortOrder.DATE_ADDED, "", NOW + DAY))
        assertTrue(index.cachedSnapshot(SortOrder.DATE_ADDED, "", NOW - 500 * DAY) == null)
        val earlier = index.prepare(SortOrder.DATE_ADDED, "", NOW - 500 * DAY)
        assertEquals(listOf("Today"), headers(earlier))
        assertEquals(listOf("Older"), headers(older))
    }

    @Test
    fun budgetedMainFilterMatchesBackgroundPreparationAndPublishesOnlyTheCompleteSnapshot() = runTest {
        val songs = listOf(song(1, "Hidden", "beta"), song(2, "Needle first", "Beta"),
            song(2, "Needle second", "beta", path = "/duplicate.mp3"), song(3, "Other", "Alpha"))
        val expectedIndex = prepareLibraryIndex(songs, NOW)
        val mainIndex = prepareLibraryIndex(songs, NOW)
        for (order in SortOrder.entries) {
            val expected = expectedIndex.prepare(order, "NEEDLE", NOW)
            mainIndex.prepare(order, "", NOW)
            val result = mainIndex.filterCachedSnapshot(order, "NEEDLE", NOW, 1) { 0L }!!
            assertTrue(result.matches(songs, order, "NEEDLE"))
            assertEquals(expected.filteredSongs.map { it.title }, result.filteredSongs.map { it.title })
            assertEquals(expected.rows, result.rows)
            assertSame(result, mainIndex.cachedSnapshot(order, "NEEDLE", NOW))
            assertSame(result, mainIndex.prepare(order, "NEEDLE", NOW))
            result.rows.indices.forEach { assertSame(result.rows[it], result.rows[it]) }
        }
    }

    @Test
    fun budgetExpiryDuringFilteringDoesNotPublishPartialMatchesAndAllowsBackgroundRetry() = runTest {
        val songs = List(1_024) { song(it.toLong(), "Needle $it") }
        val index = prepareLibraryIndex(songs, NOW)
        val empty = index.prepare(SortOrder.A_Z, "", NOW)
        var clockReads = 0L
        val aborted = index.filterCachedSnapshot(SortOrder.A_Z, "Needle 7", NOW, 250) {
            clockReads++ * 100L
        }
        assertTrue(aborted == null)
        assertTrue("The budget must expire after filtering begins", clockReads >= 4)
        assertTrue(index.cachedSnapshot(SortOrder.A_Z, "Needle 7", NOW) == null)
        assertSame(empty, index.cachedSnapshot(SortOrder.A_Z, "", NOW))
        val completed = index.prepare(SortOrder.A_Z, "Needle 7", NOW)
        assertEquals(referenceSongs(songs.filter { it.title.contains("Needle 7") }, SortOrder.A_Z), completed.filteredSongs)
        assertSame(completed, index.cachedSnapshot(SortOrder.A_Z, "Needle 7", NOW))
    }

    @Test
    fun exhaustedBudgetsKeepEmptyAndQueryCacheHitsButDoNotStartUncachedWork() = runTest {
        val index = prepareLibraryIndex(listOf(song(1, "Needle"), song(2, "Other")), NOW)
        val empty = index.prepare(SortOrder.A_Z, "", NOW)
        val cached = index.prepare(SortOrder.A_Z, "Needle", NOW)
        val neverReadClock = { error("Cached or exhausted work must not consult the filtering clock") }
        assertSame(empty, index.filterCachedSnapshot(SortOrder.A_Z, "", NOW, 0, neverReadClock))
        assertSame(cached, index.filterCachedSnapshot(SortOrder.A_Z, "Needle", NOW, 0, neverReadClock))
        assertTrue(index.filterCachedSnapshot(SortOrder.A_Z, "uncached", NOW, 0, neverReadClock) == null)
        assertTrue(index.filterCachedSnapshot(SortOrder.ARTIST, "uncached", NOW, -1, neverReadClock) == null)
        assertTrue(index.cachedSnapshot(SortOrder.ARTIST, "uncached", NOW) == null)
    }

    @Test
    fun mainFilterNeverRebuildsAnExpiredDateOrder() = runTest {
        val index = prepareLibraryIndex(listOf(song(1, "Needle", added = NOW - DAY + 1)), NOW)
        val original = index.prepare(SortOrder.DATE_ADDED, "", NOW)
        index.prepare(SortOrder.DATE_ADDED, "Needle", NOW)
        assertTrue(index.filterCachedSnapshot(SortOrder.DATE_ADDED, "Needle", NOW + 1, Long.MAX_VALUE) {
            error("An expired order must return before filtering")
        } == null)
        assertTrue(index.cachedSnapshot(SortOrder.DATE_ADDED, "", NOW + 1) == null)
        assertEquals(listOf("Today"), headers(original))
        val refreshed = index.prepare(SortOrder.DATE_ADDED, "Needle", NOW + 1)
        assertEquals(listOf("Yesterday"), headers(refreshed))
        assertSame(refreshed, index.filterCachedSnapshot(SortOrder.DATE_ADDED, "Needle", NOW + 1, 0))
    }

    @Test
    fun replacementSourceWithEqualIdsGetsFreshMetadataAndASeparateIndex() = runTest {
        val oldSongs = listOf(song(1, "Old", "Artist"))
        val newSongs = listOf(song(1, "New", "Updated artist"))
        val old = prepareLibraryIndex(oldSongs, NOW)
        val replacement = prepareLibraryIndex(newSongs, NOW)
        assertEquals(oldSongs, newSongs)
        assertTrue(old.sourceSongs !== replacement.sourceSongs)
        assertSame(newSongs[0], (replacement.prepare(SortOrder.A_Z, "", NOW).rows[1].row as LibraryRow.Song).song)
        assertTrue(replacement.prepare(SortOrder.A_Z, "old", NOW).filteredSongs.isEmpty())
        assertEquals(listOf(1L), old.prepare(SortOrder.A_Z, "old", NOW).filteredSongs.map { it.id })
    }

    @Test
    fun keyAndContentTypeLookupsNeverMaterializeOffscreenRows() = runTest {
        val songs = List(512) { index ->
            song(index.toLong(), if (index < 257) "Needle $index" else "Other $index")
        }
        val index = prepareLibraryIndex(songs, NOW)
        for (order in SortOrder.entries) {
            val snapshots = listOf(index.prepare(order, "", NOW), index.prepare(order, "Needle 0", NOW),
                index.prepare(order, "Needle", NOW))
            for (snapshot in snapshots) {
                assertEquals(0, materializedRowCount(snapshot.rows))
                for (row in snapshot.rows.indices) {
                    val key = snapshot.rows.keyAt(row)
                    assertSame(key, snapshot.rows.keyAt(row))
                    val expectedType = if (key is String && key.startsWith("header:")) "header" else "song"
                    assertEquals(expectedType, snapshot.rows.contentTypeAt(row))
                }
                assertEquals("Metadata lookup must leave offscreen row caches empty",
                    0, materializedRowCount(snapshot.rows))
            }
            for (snapshot in snapshots) {
                for (row in snapshot.rows.indices) {
                    val materialized = snapshot.rows[row]
                    assertEquals(materialized.key, snapshot.rows.keyAt(row))
                    assertEquals(if (materialized.row is LibraryRow.Header) "header" else "song",
                        snapshot.rows.contentTypeAt(row))
                    assertSame(materialized, snapshot.rows[row])
                }
            }
        }
    }

    @Test
    fun narrowAndBroadMatchBoundariesMatchIndependentGroupingInEveryOrder() = runTest {
        for (count in listOf(0, 1, 256, 257)) {
            val selected = BooleanArray(600)
            repeat(count) { selected[it * 37 % selected.size] = true }
            val artists = arrayOf("beta", "Beta", "BETA", "alpha", "Alpha", "", "Gamma")
            val songs = List(selected.size) { index ->
                val prefix = if (selected[index]) "Needle" else "Other"
                song(index.toLong(), "$prefix ${599 - index}", artists[index % artists.size],
                    duration = (index % 13) * 60_000L, added = NOW - (index % 400) * DAY)
            }
            val index = prepareLibraryIndex(songs, NOW)
            for (order in SortOrder.entries) {
                index.prepare(order, "", NOW)
                val snapshot = index.filterCachedSnapshot(order, "Needle", NOW, 1) { 0L }!!
                val matchingSongs = songs.filter { it.title.contains("Needle", ignoreCase = true) }
                val expectedRows = referenceRows(matchingSongs, order)
                val expectedQueue = expectedRows.filterIsInstance<LibraryRow.Song>().map { it.song }
                assertEquals(count, snapshot.filteredSongs.size)
                expectedQueue.indices.forEach { assertSame(expectedQueue[it], snapshot.filteredSongs[it]) }
                assertEquals("$order with $count matches", expectedRows, snapshot.rows.map { it.row })
                expectedRows.indices.forEach { row ->
                    val expectedSong = expectedRows[row] as? LibraryRow.Song
                    if (expectedSong != null) assertSame(expectedSong.song, (snapshot.rows[row].row as LibraryRow.Song).song)
                    assertEquals(snapshot.rows[row].key, snapshot.rows.keyAt(row))
                }
                if (count == 0) assertSame(LibraryRows.Empty, snapshot.rows)
                assertSame(snapshot, index.prepare(order, "Needle", NOW))
            }
        }
    }

    @Test
    fun narrowArtistFilterPreservesFirstSurvivingGroupOrderAcrossInterleavedCaseTies() = runTest {
        val songs = listOf(
            song(1, "Hidden", "beta"),
            song(2, "Needle first", "Beta"),
            song(3, "Needle lowercase", "beta"),
            song(4, "Hidden again", "Beta"),
            song(5, "Needle second", "Beta"),
            song(6, "Hidden lowercase", "beta"),
            song(7, "Needle third", "Beta"),
            song(8, "Needle uppercase", "BETA")
        )
        val index = prepareLibraryIndex(songs, NOW)
        assertEquals(listOf("beta", "Beta", "BETA"), headers(index.prepare(SortOrder.ARTIST, "", NOW)))
        val snapshot = index.prepare(SortOrder.ARTIST, "Needle", NOW)
        assertEquals(listOf("Beta", "beta", "BETA"), headers(snapshot))
        assertEquals(listOf(2L, 5L, 7L, 3L, 8L), snapshot.rows.mapNotNull { (it.row as? LibraryRow.Song)?.song?.id })
        assertEquals(listOf(2L, 5L, 7L, 3L, 8L), snapshot.filteredSongs.map { it.id })
        assertEquals(referenceRows(songs.filter { it.title.contains("Needle") }, SortOrder.ARTIST), snapshot.rows.map { it.row })
    }

    @Test
    fun narrowMatchQueueKeepsDisplayedOccurrencesOfDuplicateIds() = runTest {
        val first = song(7, "Needle Z", "beta", path = "/same.mp3")
        val second = song(7, "Needle A", "Beta", path = "/same.mp3")
        val songs = listOf(first, song(8, "Hidden"), second, first)
        val index = prepareLibraryIndex(songs, NOW)
        for (order in SortOrder.entries) {
            val snapshot = index.prepare(order, "Needle", NOW)
            assertEquals(3, snapshot.filteredSongs.size)
            val expectedRows = referenceRows(listOf(first, second, first), order)
            expectedRows.filterIsInstance<LibraryRow.Song>().forEachIndexed { index, row ->
                assertSame(row.song, snapshot.filteredSongs[index])
            }
            val keys = snapshot.rows.indices.filter { snapshot.rows.contentTypeAt(it) == "song" }
                .map { snapshot.rows.keyAt(it) }
            assertEquals(3, keys.toSet().size)
            assertEquals(expectedRows, snapshot.rows.map { it.row })
            assertTrue(keys.all { it is String })
        }
    }

    private fun referenceSongs(songs: List<SongItem>, order: SortOrder) =
        referenceRows(songs, order).filterIsInstance<LibraryRow.Song>().map { it.song }

    private fun referenceRows(songs: List<SongItem>, order: SortOrder): List<LibraryRow> {
        val sorted = when (order) {
            SortOrder.A_Z -> songs.sortedBy { it.title.lowercase() }
            SortOrder.ARTIST -> songs.sortedBy { it.artist.lowercase() }
            SortOrder.DURATION -> songs.sortedByDescending { it.duration }
            SortOrder.DATE_ADDED -> songs.sortedByDescending { it.dateAdded }
        }
        val groups = sorted.groupBy { song ->
            when (order) {
                SortOrder.A_Z -> {
                    val first = song.title.firstOrNull()?.toString()?.uppercase()?.firstOrNull()
                    if (first?.isLetter() == true) first.toString() else "#"
                }
                SortOrder.ARTIST -> song.artist.ifBlank { "Unknown Artist" }
                SortOrder.DURATION -> when (song.duration / 60_000) {
                    in Long.MIN_VALUE until 2L -> "Under 2 min"
                    in 2L until 4L -> "2-4 min"
                    in 4L until 6L -> "4-6 min"
                    in 6L until 10L -> "6-10 min"
                    else -> "Over 10 min"
                }
                SortOrder.DATE_ADDED -> when ((NOW - song.dateAdded) / DAY) {
                    in Long.MIN_VALUE until 1L -> "Today"
                    1L -> "Yesterday"
                    in 2L until 7L -> "This Week"
                    in 7L until 30L -> "This Month"
                    in 30L until 365L -> "This Year"
                    else -> "Older"
                }
            }
        }
        return groups.flatMap { (title, members) ->
            listOf(LibraryRow.Header(title)) + members.mapIndexed { index, song -> LibraryRow.Song(song, index, members.size) }
        }
    }

    /** Inspect the actual row caches so the assertion detects accidental get() calls during lookup. */
    private fun materializedRowCount(rows: LibraryRows): Int {
        if (rows === LibraryRows.Empty) return 0
        fun read(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(target)
        fun count(cache: Any?): Int {
            val array = cache as? AtomicReferenceArray<*> ?: return 0
            return (0 until array.length()).count { array.get(it) != null }
        }
        val prepared = read(rows, "prepared")!!
        return count(read(prepared, "headerRows")) + count(read(prepared, "songRows")) + count(read(rows, "partialRows"))
    }

    private fun headers(snapshot: LibrarySnapshot) = snapshot.rows.mapNotNull { (it.row as? LibraryRow.Header)?.title }

    private fun songKeys(snapshot: LibrarySnapshot) = snapshot.rows.filter { it.row is LibraryRow.Song }.map { it.key }

    private fun song(id: Long, title: String = "Song $id", artist: String = "Artist",
        duration: Long = 180_000, added: Long = NOW, path: String? = null) =
        SongItem(id, title, artist, 0, path, duration, added, path)

    private companion object {
        const val NOW = 1_797_000_000L
        const val DAY = 86_400L
    }
}
