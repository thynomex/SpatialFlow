package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale

internal interface SearchSource {
    suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult>
    suspend fun continuation(token: String): Result<SearchResult>
    suspend fun suggestions(query: String): Result<List<String>>
}

internal data class SearchState(
    val query: String = "",
    val filter: SearchFilter? = null,
    val results: List<SearchItem> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSlow: Boolean = false,
    val hasSearched: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val showingCachedResults: Boolean = false
)

/** All requests belong to one submitted query. Cancellation alone cannot guarantee that ownership. */
internal class SearchController(
    private val scope: CoroutineScope,
    private val source: SearchSource,
    private val account: () -> String? = { null },
    private val excludedSongIds: () -> Set<String> = { emptySet() },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val store: SearchResultStore? = null,
    private val locale: () -> String = { Locale.getDefault().toLanguageTag() },
    private val onStateChanged: (SearchState) -> Unit = {}
) {
    var state = SearchState()
        private set

    private data class Key(val query: String, val filter: SearchFilter?, val account: String?, val locale: String) {
        fun storedKey() = SearchCacheKey.forSession(query, filter, account, locale)
    }
    private data class CachedResult(val result: SearchResult, val fetchedAt: Long)
    private val cache = object : LinkedHashMap<Key, CachedResult>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, CachedResult>?) = size > 8
    }
    private val suggestionCache = object : LinkedHashMap<String, Pair<List<String>, Long>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<List<String>, Long>>?) = size > 20
    }
    private var accountIdentity = account()
    private var localeIdentity = locale()
    private var activeKey: Key? = null
    private var continuation: String? = null
    private var generation = 0L
    private var suggestionGeneration = 0L
    private var searchJob: Job? = null
    private var pageJob: Job? = null
    private var suggestionJob: Job? = null

    fun setQuery(query: String) {
        checkAccount()
        if (query == state.query) return
        cancelRequests()
        if (query.isBlank()) {
            activeKey = null
            continuation = null
            publish(SearchState(query = query, filter = state.filter))
            return
        }
        val matchingResults = query.trim() == activeKey?.query && state.filter == activeKey?.filter
        publish(state.copy(
            query = query, results = if (matchingResults) state.results else emptyList(),
            suggestions = emptyList(), isSearching = false, isLoadingMore = false,
            isSlow = false, error = null, loadMoreError = null, hasMore = false,
            hasSearched = matchingResults && state.hasSearched,
            showingCachedResults = matchingResults && state.showingCachedResults
        ))
        if (query.trim().length >= 2) fetchSuggestions(query)
    }

    fun setFilter(filter: SearchFilter?) {
        checkAccount()
        if (filter == state.filter) return
        publish(state.copy(filter = filter))
        if (state.query.isNotBlank()) search(state.query)
    }

    fun search(query: String, refresh: Boolean = false) {
        checkAccount()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            clear()
            return
        }
        val requestedKey = Key(trimmed, state.filter, accountIdentity, localeIdentity)
        // Repeated taps for the same in-flight search share its result instead of restarting it.
        if (!refresh && requestedKey == activeKey && state.isSearching) return
        cancelRequests()
        val request = generation
        val key = requestedKey
        val sameQuery = key == activeKey
        activeKey = key
        val cached = cache[key]?.takeIf { nowMillis() - it.fetchedAt in 0 until CACHE_STALE_MS }
        val retained = if (sameQuery && state.results.isNotEmpty()) state.results else cached?.result?.items.orEmpty()
        continuation = if (sameQuery && retained.isNotEmpty()) continuation else cached?.result?.continuation
        val fresh = !refresh && cached != null && nowMillis() - cached.fetchedAt in 0 until CACHE_FRESH_MS
        publish(state.copy(
            query = trimmed, results = unique(retained), suggestions = emptyList(),
            isSearching = !fresh, isLoadingMore = false, isSlow = false, hasSearched = true,
            hasMore = continuation != null, error = null, loadMoreError = null,
            showingCachedResults = retained.isNotEmpty()
        ))
        if (fresh) return

        searchJob = scope.launch {
            val slowJob = launch {
                delay(SLOW_MS)
                if (owns(request, key)) publish(state.copy(isSlow = true))
            }
            try {
                if (cached == null && store != null) {
                    val saved = try {
                        withTimeoutOrNull(CACHE_LOOKUP_TIMEOUT_MS) { store.read(key.storedKey()) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (!owns(request, key)) return@launch
                    if (saved != null && saved.ageAt(nowMillis()) < CACHE_STALE_MS) {
                        val clean = saved.result.copy(items = unique(saved.result.items))
                        cache[key] = CachedResult(clean, saved.fetchedAt)
                        continuation = clean.continuation
                        publish(state.copy(results = clean.items, hasMore = continuation != null, showingCachedResults = true))
                        if (!refresh && saved.ageAt(nowMillis()) < CACHE_FRESH_MS) return@launch
                    }
                }
                val result = withTimeoutOrNull(SEARCH_TIMEOUT_MS) { source.search(trimmed, key.filter) }
                    ?: Result.failure(IOException("Search timed out"))
                currentCoroutineContext().ensureActive()
                if (!owns(request, key)) return@launch
                val response = result.getOrThrow()
                val clean = response.copy(items = unique(response.items))
                val fetchedAt = nowMillis()
                cache[key] = CachedResult(clean, fetchedAt)
                continuation = clean.continuation
                publish(state.copy(results = clean.items, hasMore = continuation != null, showingCachedResults = false))
                if (store != null) scope.launch {
                    try {
                        store.write(key.storedKey(), StoredSearchResult(clean, fetchedAt))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Caching is optional; search has already completed successfully.
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owns(request, key)) publish(state.copy(error = "Search could not connect. Check your connection and retry."))
            } finally {
                slowJob.cancel()
                if (owns(request, key)) publish(state.copy(isSearching = false, isSlow = false))
            }
        }
    }

    fun retrySearch() = search(activeKey?.query ?: state.query, refresh = true)

    fun loadMore(retry: Boolean = false) {
        checkAccount()
        val key = activeKey ?: return
        val token = continuation ?: return
        if (state.query.trim() != key.query || state.filter != key.filter || state.isSearching || state.isLoadingMore) return
        if (state.loadMoreError != null && !retry) return
        val request = generation
        publish(state.copy(isLoadingMore = true, isSlow = false, loadMoreError = null))
        pageJob = scope.launch {
            val slowJob = launch {
                delay(SLOW_MS)
                if (owns(request, key)) publish(state.copy(isSlow = true))
            }
            try {
                val result = withTimeoutOrNull(SEARCH_TIMEOUT_MS) { source.continuation(token) }
                    ?: Result.failure(IOException("Search timed out"))
                currentCoroutineContext().ensureActive()
                if (!owns(request, key)) return@launch
                val response = result.getOrThrow()
                // A repeated token cannot make progress and must not trigger another automatic page.
                continuation = response.continuation?.takeUnless { it == token }
                publish(state.copy(results = unique(state.results + response.items), hasMore = continuation != null))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owns(request, key)) publish(state.copy(loadMoreError = "Could not load more. Your results are still available."))
            } finally {
                slowJob.cancel()
                if (owns(request, key)) publish(state.copy(isLoadingMore = false, isSlow = false))
            }
        }
    }

    fun clear() {
        cancelRequests()
        activeKey = null
        continuation = null
        publish(SearchState())
    }

    fun accountChanged() { checkAccount() }

    fun clearSession() {
        cache.clear()
        suggestionCache.clear()
        clear()
    }

    fun removeExcludedSongs() = publish(state.copy(results = unique(state.results)))

    private fun fetchSuggestions(query: String) {
        val request = suggestionGeneration
        val session = accountIdentity
        val trimmed = query.trim()
        suggestionCache[trimmed]?.takeIf { nowMillis() - it.second < CACHE_FRESH_MS }?.let {
            publish(state.copy(suggestions = it.first))
            return
        }
        suggestionJob = scope.launch {
            delay(350)
            try {
                val result = withTimeoutOrNull(SUGGEST_TIMEOUT_MS) { source.suggestions(trimmed) }
                currentCoroutineContext().ensureActive()
                if (request != suggestionGeneration || state.query != query || account() != session) return@launch
                result?.getOrNull()?.let { suggestions ->
                    val clean = suggestions.filter { it.isNotBlank() }.distinct().take(8)
                    suggestionCache[trimmed] = clean to nowMillis()
                    publish(state.copy(suggestions = clean))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Search remains available through the keyboard and local history.
            }
        }
    }

    private fun checkAccount(): Boolean {
        if (accountIdentity == account() && localeIdentity == locale()) return false
        accountIdentity = account()
        localeIdentity = locale()
        clearSession()
        return true
    }

    private fun owns(request: Long, key: Key): Boolean {
        if (checkAccount()) return false
        return request == generation && key == activeKey
    }

    private fun cancelRequests() {
        generation++
        suggestionGeneration++
        searchJob?.cancel()
        pageJob?.cancel()
        suggestionJob?.cancel()
    }

    private fun unique(items: List<SearchItem>): List<SearchItem> {
        val excluded = excludedSongIds()
        return items.filterNot { it is SearchItem.Song && it.song.videoId in excluded }.distinctBy {
            when (it) {
                is SearchItem.Song -> "song-${it.song.videoId}"
                is SearchItem.Album -> "album-${it.album.browseId}"
                is SearchItem.Artist -> "artist-${it.artist.browseId}"
                is SearchItem.Playlist -> "playlist-${it.playlist.playlistId}"
            }
        }
    }

    private fun publish(next: SearchState) {
        state = next
        onStateChanged(next)
    }

    private companion object {
        const val SLOW_MS = 2_000L
        const val SEARCH_TIMEOUT_MS = 20_000L
        const val SUGGEST_TIMEOUT_MS = 5_000L
        const val CACHE_LOOKUP_TIMEOUT_MS = 100L
        const val CACHE_FRESH_MS = 3 * 60_000L
        const val CACHE_STALE_MS = 30 * 60_000L
    }
}
