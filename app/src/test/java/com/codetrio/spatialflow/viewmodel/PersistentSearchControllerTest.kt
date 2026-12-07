package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class PersistentSearchControllerTest {
    private class MemoryStore : SearchResultStore {
        val entries = mutableMapOf<SearchCacheKey, StoredSearchResult>()
        var onRead: suspend (SearchCacheKey) -> StoredSearchResult? = { entries[it] }
        override suspend fun read(key: SearchCacheKey) = onRead(key)
        override suspend fun write(key: SearchCacheKey, entry: StoredSearchResult) { entries[key] = entry }
    }
    private class Source : SearchSource {
        var calls = 0
        var onSearch: suspend () -> Result<SearchResult> = { Result.success(result) }
        override suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult> { calls++; return onSearch() }
        override suspend fun continuation(token: String) = Result.success(result)
        override suspend fun suggestions(query: String) = Result.success(emptyList<String>())
    }

    @Test fun recreatedControllerUsesStoredResultsWithoutNetwork() = runTest {
        val store = MemoryStore()
        val source = Source()
        SearchController(this, source, store = store, nowMillis = { 1_000L }).search("query")
        runCurrent()
        assertEquals(1, source.calls)
        val recreated = SearchController(this, source, store = store, nowMillis = { 2_000L })
        recreated.search("query")
        runCurrent()
        assertEquals(1, source.calls)
        assertEquals(result.items, recreated.state.results)
        assertFalse(recreated.state.isSearching)
        assertTrue(recreated.state.showingCachedResults)
        assertTrue(recreated.state.hasMore)
    }

    @Test fun staleStoredResultsAppearWhileRefreshIsRunningAndSurviveFailure() = runTest {
        val store = MemoryStore().apply { entries[key()] = StoredSearchResult(result, 0) }
        val reply = CompletableDeferred<Result<SearchResult>>()
        val source = Source().apply { onSearch = { reply.await() } }
        val controller = SearchController(this, source, store = store, nowMillis = { 4 * 60_000L })
        controller.search("query")
        runCurrent()
        assertEquals(result.items, controller.state.results)
        assertTrue(controller.state.isSearching)
        reply.complete(Result.failure(IOException("offline")))
        runCurrent()
        assertEquals(result.items, controller.state.results)
        assertNotNull(controller.state.error)
        assertFalse(controller.state.isSearching)
    }

    @Test fun expiredStoredResultsNeverAppear() = runTest {
        val store = MemoryStore().apply { entries[key()] = StoredSearchResult(result, 0) }
        val source = Source().apply { onSearch = { Result.failure(IOException("offline")) } }
        val controller = SearchController(this, source, store = store, nowMillis = { 31 * 60_000L })
        controller.search("query")
        runCurrent()
        assertTrue(controller.state.results.isEmpty())
        assertEquals(1, source.calls)
    }

    @Test fun explicitRetryAlwaysUsesNetworkEvenWithFreshStoredResults() = runTest {
        val store = MemoryStore().apply { entries[key()] = StoredSearchResult(result, 0) }
        val source = Source()
        val controller = SearchController(this, source, store = store, nowMillis = { 1_000L })
        controller.search("query")
        runCurrent()
        assertEquals(0, source.calls)
        controller.retrySearch()
        runCurrent()
        assertEquals(1, source.calls)
    }

    @Test fun cacheTimeoutAndReadFailureFallThroughToRealSearch() = runTest {
        val source = Source()
        val slow = MemoryStore().apply { onRead = { awaitCancellation() } }
        SearchController(this, source, store = slow).search("query")
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, source.calls)
        val broken = MemoryStore().apply { onRead = { throw IOException("broken disk") } }
        val controller = SearchController(this, source, store = broken)
        controller.search("query")
        runCurrent()
        assertEquals(2, source.calls)
        assertEquals(result.items, controller.state.results)
        assertNull(controller.state.error)
    }

    @Test fun lateDiskResponseCannotRepopulateClearedOrDifferentAccountSearch() = runTest {
        val reply = CompletableDeferred<StoredSearchResult?>()
        val store = MemoryStore().apply { onRead = { withContext(NonCancellable) { reply.await() } } }
        val source = Source()
        var account = "first"
        val controller = SearchController(this, source, store = store, account = { account })
        controller.search("query")
        runCurrent()
        account = "second"
        controller.accountChanged()
        reply.complete(StoredSearchResult(result, System.currentTimeMillis()))
        runCurrent()
        assertEquals(SearchState(), controller.state)
        assertEquals(0, source.calls)
    }

    @Test fun changedLocaleAndHiddenSongsAreRecheckedForStoredResults() = runTest {
        val store = MemoryStore().apply { entries[key("en-US")] = StoredSearchResult(result, 0) }
        val source = Source()
        var locale = "en-US"
        val controller = SearchController(this, source, store = store, locale = { locale },
            excludedSongIds = { setOf("id") }, nowMillis = { 1_000L })
        controller.search("query")
        runCurrent()
        assertTrue(controller.state.results.isEmpty())
        assertEquals(0, source.calls)
        locale = "fr-FR"
        controller.search("query")
        runCurrent()
        assertEquals(1, source.calls)
    }

    private fun key(locale: String = Locale.getDefault().toLanguageTag()) =
        SearchCacheKey.forSession("query", null, null, locale)
    private companion object {
        val result = SearchResult(listOf(SearchItem.Song(OnlineSong("id", "Title", "Artist"))), "page-two")
    }
}
