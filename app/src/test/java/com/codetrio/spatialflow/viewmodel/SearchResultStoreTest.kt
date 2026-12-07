package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineAlbum
import com.codetrio.spatialflow.data.innertube.OnlineArtist
import com.codetrio.spatialflow.data.innertube.OnlineArtistRef
import com.codetrio.spatialflow.data.innertube.OnlinePlaylist
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SearchResultStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun freshStoreInstanceReadsEveryResultTypeAndContinuation() = runBlocking {
        val directory = temporary.newFolder()
        val key = key()
        val expected = StoredSearchResult(SearchResult(listOf(
            SearchItem.Song(OnlineSong("song", "Song", "Artist", durationMs = 123_000)),
            SearchItem.Album(OnlineAlbum("album", title = "Album", artists = listOf(OnlineArtistRef("Artist")))),
            SearchItem.Artist(OnlineArtist("artist", "Artist")),
            SearchItem.Playlist(OnlinePlaylist("playlist", "Playlist", author = OnlineArtistRef("Author")))
        ), "next-page"), 123_456L)
        FileSearchResultStore(directory).write(key, expected)
        assertEquals(expected, FileSearchResultStore(directory).read(key))
    }

    @Test fun queryFilterAccountAndLocaleNeverShareDiskEntries() = runBlocking {
        val directory = temporary.newFolder()
        val store = FileSearchResultStore(directory)
        store.write(key(), entry())
        assertNull(store.read(key(query = "other")))
        assertNull(store.read(key(filter = SearchFilter.SONGS)))
        assertNull(store.read(key(account = "other-cookie")))
        assertNull(store.read(key(locale = "fr-FR")))
        assertNotNull(store.read(key(query = " query ")))
        val serialized = directory.listFiles()!!.joinToString { it.name + it.readText() }
        assertFalse(serialized.contains("secret-cookie"))
    }

    @Test fun brokenTruncatedOrWrongVersionCacheIsAMiss() = runBlocking {
        val directory = temporary.newFolder()
        val store = FileSearchResultStore(directory)
        store.write(key(), entry())
        val file = directory.listFiles()!!.single()
        val valid = file.readText()
        file.writeText("{")
        assertNull(store.read(key()))
        file.writeText(valid.replace("\"version\":1", "\"version\":999"))
        assertNull(store.read(key()))
        file.writeText(valid.replace("\"videoId\":\"song\"", "\"videoId\":null"))
        assertNull(store.read(key()))
    }

    @Test fun corruptPlaylistAuthorWithoutAStringNameIsACacheMiss() = runBlocking {
        val directory = temporary.newFolder()
        val store = FileSearchResultStore(directory)
        val playlist = StoredSearchResult(SearchResult(listOf(SearchItem.Playlist(
            OnlinePlaylist("playlist", "Playlist", author = OnlineArtistRef("Author"))
        ))), 100L)
        store.write(key(), playlist)
        val file = directory.listFiles()!!.single()
        val valid = file.readText()
        listOf("{}", "{\"name\":null}", "{\"name\":123}", "{\"name\":{}}", "[]").forEach { malformed ->
            val json = JsonParser.parseString(valid).asJsonObject
            json.getAsJsonArray("items")[0].asJsonObject.getAsJsonObject("data")
                .add("author", JsonParser.parseString(malformed))
            file.writeText(json.toString())
            assertNull("Malformed playlist author must never reach the UI: $malformed", store.read(key()))
        }
        file.writeText(valid)
        assertEquals(playlist, store.read(key()))
        store.write(key(), playlist.copy(result = SearchResult(listOf(SearchItem.Playlist(
            OnlinePlaylist("playlist", "Playlist")
        )))))
        assertNotNull("An absent optional author remains valid", store.read(key()))
    }

    @Test fun purgeDeletesFilesAndInvalidatesEveryExistingStoreForThatDirectory() = runBlocking {
        val directory = File(temporary.newFolder(), FileSearchResultStore.DIRECTORY_NAME)
        val first = FileSearchResultStore(directory)
        val otherInstance = FileSearchResultStore(directory)
        first.write(key(), entry())
        otherInstance.write(key(account = "second-account"), entry())
        File(directory, "orphan.json.tmp").writeText("interrupted write")
        assertEquals(3, directory.listFiles()!!.size)

        FileSearchResultStore.purgeDirectory(directory).await()
        assertFalse("Logout must remove the actual cache directory", directory.exists())
        assertNull(first.read(key()))
        first.write(key(), entry())
        otherInstance.write(key(account = "second-account"), entry())
        assertFalse("Late old-session writers must not recreate the directory", directory.exists())

        val fresh = FileSearchResultStore(directory)
        fresh.write(key(account = null), entry())
        assertEquals(entry(), fresh.read(key(account = null)))
        assertNull(fresh.read(key()))
        assertNull(fresh.read(key(account = "second-account")))
        first.write(key(), entry())
        assertEquals(1, directory.listFiles()!!.size)
        assertEquals(entry(), fresh.read(key(account = null)))
    }

    @Test fun queuedWriteCannotRecreateFilesAfterPurge() = runBlocking {
        val directory = File(temporary.newFolder(), FileSearchResultStore.DIRECTORY_NAME)
        val store = FileSearchResultStore(directory)
        store.write(key(), entry())
        val fileLock = FileSearchResultStore::class.java.getDeclaredField("fileLock")
            .apply { isAccessible = true }.get(null)
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            synchronized(fileLock) { acquired.countDown(); release.await(5, TimeUnit.SECONDS) }
        }.apply { start() }
        try {
            assertTrue(acquired.await(2, TimeUnit.SECONDS))
            val queued = async(start = CoroutineStart.UNDISPATCHED) { store.write(key(query = "late"), entry()) }
            // Invalidation must finish synchronously even while a filesystem operation is blocked.
            val purged = FileSearchResultStore.purgeDirectory(directory)
            val duringPurge = FileSearchResultStore(directory)
            release.countDown()
            queued.await()
            purged.await()
            assertFalse(directory.exists())
            assertNull(duringPurge.read(key()))
            store.write(key(), entry())
            assertFalse(directory.exists())
            duringPurge.write(key(account = "new-account"), entry())
            assertNotNull(duringPurge.read(key(account = "new-account")))
            assertNull(duringPurge.read(key()))
        } finally {
            release.countDown()
            holder.join(2_000L)
        }
    }

    @Test fun writesStayWithinEntryCountAndByteBudget() = runBlocking {
        val directory = temporary.newFolder()
        val store = FileSearchResultStore(directory)
        repeat(40) { store.write(key(query = "query-$it"), entry()) }
        val files = directory.listFiles()!!.filter { it.extension == "json" }
        assertTrue(files.size <= 24)
        assertTrue(files.sumOf { it.length() } <= 2L * 1024 * 1024)
        assertNotNull(store.read(key(query = "query-39")))
        store.write(key(query = "huge"), StoredSearchResult(SearchResult(listOf(
            SearchItem.Song(OnlineSong("huge", "X".repeat(300 * 1024), "Artist"))
        )), 100))
        assertNull(store.read(key(query = "huge")))
        assertTrue(directory.listFiles()!!.none { it.extension == "tmp" })
    }

    @Test fun unavailableDirectoryLeavesReadsAndWritesOptional() = runBlocking {
        val path = temporary.newFile()
        val store = FileSearchResultStore(path)
        store.write(key(), entry())
        assertNull(store.read(key()))
        assertTrue(path.isFile)
    }

    @Test fun nextWriteCleansTemporaryFilesLeftByAStoppedProcess() = runBlocking {
        val directory = temporary.newFolder()
        File(directory, "stopped.json.tmp").writeText("interrupted write")
        val store = FileSearchResultStore(directory)
        store.write(key(), entry())
        assertNotNull(store.read(key()))
        assertTrue(directory.listFiles()!!.none { it.name.endsWith(".json.tmp") })
    }

    @Test fun blockedDiskLaneDoesNotHoldSearchPastItsCacheDeadline(): Unit = runBlocking {
        val store = FileSearchResultStore(temporary.newFolder())
        val lockField = FileSearchResultStore::class.java.getDeclaredField("fileLock").apply { isAccessible = true }
        val fileLock = lockField.get(null)
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            synchronized(fileLock) { acquired.countDown(); release.await(5, TimeUnit.SECONDS) }
        }.apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            assertTrue(acquired.await(2, TimeUnit.SECONDS))
            val searched = CompletableDeferred<Unit>()
            val source = object : SearchSource {
                override suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult> {
                    searched.complete(Unit)
                    return Result.success(SearchResult(emptyList()))
                }
                override suspend fun continuation(token: String) = Result.success(SearchResult(emptyList()))
                override suspend fun suggestions(query: String) = Result.success(emptyList<String>())
            }
            SearchController(scope, source, store = store).search("blocked storage")
            withTimeout(2_000L) { searched.await() }
            assertEquals("Network started while filesystem lane was still blocked", 1L, release.count)
        } finally {
            release.countDown()
            holder.join(2_000)
            scope.cancel()
        }
    }

    @Test fun clockRollbackNeverMakesAnEntryFreshForever() {
        assertEquals(Long.MAX_VALUE, entry().copy(fetchedAt = Long.MIN_VALUE).ageAt(100))
        assertEquals(Long.MAX_VALUE, entry().copy(fetchedAt = -1).ageAt(100))
        assertEquals(Long.MAX_VALUE, entry().ageAt(99))
        assertEquals(0, entry().ageAt(100))
        assertEquals(10, entry().ageAt(110))
    }

    private fun key(
        query: String = "query", filter: SearchFilter? = null,
        account: String? = "secret-cookie", locale: String = "en-US"
    ) = SearchCacheKey.forSession(query, filter, account, locale)

    private fun entry() = StoredSearchResult(SearchResult(listOf(
        SearchItem.Song(OnlineSong("song", "Song", "Artist"))
    )), 100L)
}
