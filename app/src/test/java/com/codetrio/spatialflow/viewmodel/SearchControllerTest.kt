package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import kotlinx.coroutines.CancellationException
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

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {
    private class FakeSource : SearchSource {
        var searchCalls = 0
        var pageCalls = 0
        var suggestionCalls = 0
        var onSearch: suspend (String, SearchFilter?) -> Result<SearchResult> = { query, _ -> success(query) }
        var onPage: suspend (String) -> Result<SearchResult> = { success(it) }
        var onSuggestions: suspend (String) -> Result<List<String>> = { Result.success(listOf(it)) }
        override suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult> {
            searchCalls++
            return onSearch(query, filter)
        }
        override suspend fun continuation(token: String): Result<SearchResult> {
            pageCalls++
            return onPage(token)
        }
        override suspend fun suggestions(query: String): Result<List<String>> {
            suggestionCalls++
            return onSuggestions(query)
        }
    }

    @Test
    fun cancelledSearchCannotClearNewLoadingStateOrPublishLateResults() = runTest {
        val old = CompletableDeferred<Result<SearchResult>>()
        val latest = CompletableDeferred<Result<SearchResult>>()
        val source = FakeSource().apply {
            onSearch = { query, _ ->
                // Simulate a broken provider that returns even after its caller was cancelled.
                withContext(NonCancellable) { if (query == "old") old.await() else latest.await() }
            }
        }
        val controller = SearchController(this, source)
        controller.search("old")
        runCurrent()
        controller.search("new")
        runCurrent()
        old.complete(success("obsolete"))
        runCurrent()
        assertTrue(controller.state.isSearching)
        assertTrue(controller.state.results.isEmpty())
        latest.complete(success("current"))
        runCurrent()
        assertEquals(listOf(song("current")), controller.state.results)
        assertFalse(controller.state.isSearching)
        assertNull(controller.state.error)
    }

    @Test
    fun cancelledSearchFailureCannotReplaceCurrentErrorOrLoading() = runTest {
        val old = CompletableDeferred<Result<SearchResult>>()
        val latest = CompletableDeferred<Result<SearchResult>>()
        val source = FakeSource().apply {
            onSearch = { query, _ -> withContext(NonCancellable) { if (query == "old") old.await() else latest.await() } }
        }
        val controller = SearchController(this, source)
        controller.search("old")
        runCurrent()
        controller.search("new")
        runCurrent()
        old.complete(Result.failure(IOException("old request failed")))
        runCurrent()
        assertNull(controller.state.error)
        assertTrue(controller.state.isSearching)
        latest.complete(success("new"))
        runCurrent()
        assertNull(controller.state.error)
    }

    @Test
    fun stalePaginationCannotAppendToAnotherQuery() = runTest {
        val page = CompletableDeferred<Result<SearchResult>>()
        val source = FakeSource().apply {
            onSearch = { query, _ -> success(query, "$query-page") }
            onPage = { withContext(NonCancellable) { page.await() } }
        }
        val controller = SearchController(this, source)
        controller.search("first")
        runCurrent()
        controller.loadMore()
        runCurrent()
        controller.search("second")
        runCurrent()
        page.complete(success("first-page-song"))
        runCurrent()
        assertEquals(listOf(song("second")), controller.state.results)
        assertFalse(controller.state.isLoadingMore)
    }

    @Test
    fun shortQueryClearAndSubmitCancelSuggestions() = runTest {
        val response = CompletableDeferred<Result<List<String>>>()
        val source = FakeSource().apply { onSuggestions = { withContext(NonCancellable) { response.await() } } }
        val controller = SearchController(this, source)
        controller.setQuery("hello")
        advanceTimeBy(350)
        runCurrent()
        controller.setQuery("h")
        response.complete(Result.success(listOf("obsolete")))
        runCurrent()
        assertTrue(controller.state.suggestions.isEmpty())
        controller.setQuery("later")
        controller.clear()
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, source.suggestionCalls)
        controller.setQuery("submitted")
        controller.search("submitted")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, source.suggestionCalls)
        assertTrue(controller.state.suggestions.isEmpty())
    }

    @Test
    fun outOfOrderSuggestionsOnlyPublishLatestQuery() = runTest {
        val first = CompletableDeferred<Result<List<String>>>()
        val second = CompletableDeferred<Result<List<String>>>()
        val source = FakeSource().apply {
            onSuggestions = { query -> withContext(NonCancellable) { if (query == "first") first.await() else second.await() } }
        }
        val controller = SearchController(this, source)
        controller.setQuery("first")
        advanceTimeBy(350)
        runCurrent()
        controller.setQuery("second")
        advanceTimeBy(350)
        runCurrent()
        second.complete(Result.success(listOf("second result")))
        runCurrent()
        first.complete(Result.success(listOf("first result")))
        runCurrent()
        assertEquals(listOf("second result"), controller.state.suggestions)
    }

    @Test
    fun slowSearchShowsFeedbackThenTimesOutAndCancelsProvider() = runTest {
        var providerCancelled = false
        val source = FakeSource().apply {
            onSearch = { _, _ ->
                try { awaitCancellation() } catch (e: CancellationException) { providerCancelled = true; throw e }
            }
        }
        val controller = SearchController(this, source)
        controller.search("slow")
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(controller.state.isSlow)
        assertTrue(controller.state.isSearching)
        advanceTimeBy(18_000)
        runCurrent()
        assertTrue(providerCancelled)
        assertFalse(controller.state.isSearching)
        assertFalse(controller.state.isSlow)
        assertNotNull(controller.state.error)
        assertTrue(controller.state.results.isEmpty())
    }

    @Test
    fun retryKeepsUsefulResultsAndPageFailureNeedsExplicitRetry() = runTest {
        val source = FakeSource().apply { onSearch = { _, _ -> success("kept", "page") } }
        val controller = SearchController(this, source)
        controller.search("song")
        runCurrent()
        source.onSearch = { _, _ -> Result.failure(IOException("offline")) }
        controller.retrySearch()
        assertEquals(listOf(song("kept")), controller.state.results)
        runCurrent()
        assertEquals(listOf(song("kept")), controller.state.results)
        assertNotNull(controller.state.error)
        source.onPage = { Result.failure(IOException("offline")) }
        controller.loadMore()
        runCurrent()
        assertNotNull(controller.state.loadMoreError)
        repeat(10) { controller.loadMore() }
        runCurrent()
        assertEquals(1, source.pageCalls)
        source.onPage = { success("next", "page") }
        controller.loadMore(retry = true)
        runCurrent()
        assertEquals(listOf(song("kept"), song("next")), controller.state.results)
        assertFalse(controller.state.hasMore)
        assertNull(controller.state.loadMoreError)
    }

    @Test
    fun oneHundredIdenticalSearchesMakeOneRequestWhileCacheIsFresh() = runTest {
        val source = FakeSource()
        val controller = SearchController(this, source, nowMillis = { testScheduler.currentTime })
        repeat(100) {
            controller.search("same song")
            runCurrent()
        }
        assertEquals(1, source.searchCalls)
        assertEquals(listOf(song("same song")), controller.state.results)
        controller.setQuery("suggested song")
        advanceTimeBy(350)
        runCurrent()
        controller.setQuery("elsewhere")
        controller.setQuery("suggested song")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, source.suggestionCalls)
        assertEquals(listOf("suggested song"), controller.state.suggestions)
    }

    @Test
    fun oneHundredIdenticalSubmissionsShareAnInFlightRequest() = runTest {
        val response = CompletableDeferred<Result<SearchResult>>()
        val source = FakeSource().apply { onSearch = { _, _ -> response.await() } }
        val controller = SearchController(this, source)
        repeat(100) { controller.search("slow repeated query") }
        runCurrent()
        assertEquals(1, source.searchCalls)
        assertTrue(controller.state.isSearching)
        response.complete(success("slow repeated query"))
        runCurrent()
        assertEquals(1, source.searchCalls)
        assertEquals(listOf(song("slow repeated query")), controller.state.results)
        assertFalse(controller.state.isSearching)
    }

    @Test
    fun repeatedSearchUsesCacheButFilterAndAccountNeverShareIt() = runTest {
        var account = "one"
        val source = FakeSource()
        val controller = SearchController(this, source, account = { account }, nowMillis = { testScheduler.currentTime })
        controller.search("cached")
        runCurrent()
        controller.clear()
        controller.search("cached")
        assertFalse(controller.state.isSearching)
        assertEquals(1, source.searchCalls)
        controller.setFilter(SearchFilter.ALBUMS)
        runCurrent()
        assertEquals(2, source.searchCalls)
        account = "two"
        controller.accountChanged()
        assertTrue(controller.state.results.isEmpty())
        controller.search("cached")
        runCurrent()
        assertEquals(3, source.searchCalls)
    }

    @Test
    fun staleCacheIsVisibleDuringRefreshAndSurvivesFailure() = runTest {
        val source = FakeSource()
        val controller = SearchController(this, source, nowMillis = { testScheduler.currentTime })
        controller.search("cached")
        runCurrent()
        controller.clear()
        advanceTimeBy(3 * 60_000L)
        source.onSearch = { _, _ -> Result.failure(IOException("offline")) }
        controller.search("cached")
        assertEquals(listOf(song("cached")), controller.state.results)
        assertTrue(controller.state.isSearching)
        runCurrent()
        assertEquals(listOf(song("cached")), controller.state.results)
        assertNotNull(controller.state.error)
    }

    @Test
    fun cacheExpiresAndEvictsOldQueries() = runTest {
        val source = FakeSource()
        val controller = SearchController(this, source, nowMillis = { testScheduler.currentTime })
        repeat(9) { index -> controller.search("query$index"); runCurrent() }
        controller.search("query0")
        runCurrent()
        assertEquals(10, source.searchCalls)
        controller.clear()
        advanceTimeBy(30 * 60_000L)
        controller.search("query0")
        assertTrue(controller.state.results.isEmpty())
        runCurrent()
        assertEquals(11, source.searchCalls)
    }

    @Test
    fun clearStopsSearchAndPageAndDoesNotRepopulateResults() = runTest {
        val first = CompletableDeferred<Result<SearchResult>>()
        val source = FakeSource().apply { onSearch = { _, _ -> withContext(NonCancellable) { first.await() } } }
        val controller = SearchController(this, source)
        controller.search("running")
        runCurrent()
        controller.clear()
        first.complete(success("late", "token"))
        runCurrent()
        assertEquals(SearchState(), controller.state)
        controller.loadMore()
        assertEquals(0, source.pageCalls)
    }

    @Test
    fun deduplicatesPagesAndRechecksHiddenSongsForCacheHits() = runTest {
        var hidden = emptySet<String>()
        val source = FakeSource().apply {
            onSearch = { _, _ -> Result.success(SearchResult(listOf(song("one"), song("one")), "page")) }
            onPage = { Result.success(SearchResult(listOf(song("one"), song("two")))) }
        }
        val controller = SearchController(this, source, excludedSongIds = { hidden })
        controller.search("song")
        runCurrent()
        controller.loadMore()
        runCurrent()
        assertEquals(listOf(song("one"), song("two")), controller.state.results)
        hidden = setOf("one")
        controller.clear()
        controller.search("song")
        assertTrue(controller.state.results.isEmpty())
    }

    private companion object {
        fun song(id: String) = SearchItem.Song(OnlineSong(id, id, "artist"))
        fun success(id: String, continuation: String? = null) = Result.success(SearchResult(listOf(song(id)), continuation))
    }
}
