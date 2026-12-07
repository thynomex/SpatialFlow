package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineAlbum
import com.codetrio.spatialflow.data.innertube.OnlineArtist
import com.codetrio.spatialflow.data.innertube.OnlinePlaylist
import com.codetrio.spatialflow.data.innertube.OnlineSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal interface AccountLibrarySource {
    suspend fun playlists(): Result<List<OnlinePlaylist>>
    suspend fun podcasts(): Result<List<OnlinePlaylist>>
    suspend fun albums(): Result<List<OnlineAlbum>>
    suspend fun songs(): Result<List<OnlineSong>>
    suspend fun history(): Result<List<OnlineSong>>
    suspend fun artists(): Result<List<OnlineArtist>>
}

internal data class AccountLibrary(
    val playlists: List<OnlinePlaylist> = emptyList(),
    val podcasts: List<OnlinePlaylist> = emptyList(),
    val albums: List<OnlineAlbum> = emptyList(),
    val songs: List<OnlineSong> = emptyList(),
    val history: List<OnlineSong> = emptyList(),
    val artists: List<OnlineArtist> = emptyList()
)

internal data class AccountLibraryResult(val library: AccountLibrary, val failures: List<Throwable>)

internal class AccountLibraryLoader(
    scope: CoroutineScope,
    private val source: AccountLibrarySource,
    clockMillis: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val request = SharedTtlRequest<AccountLibraryResult>(scope, clockMillis = clockMillis,
        cacheable = { it.failures.isEmpty() })
    private var previous = AccountLibrary()

    suspend fun load(force: Boolean = false): AccountLibraryResult = request.load(force) {
        fetch(previous).also {
            currentCoroutineContext().ensureActive()
            previous = it.library
        }
    }

    fun invalidate() {
        request.invalidate()
        previous = AccountLibrary()
    }

    private suspend fun fetch(previous: AccountLibrary): AccountLibraryResult = coroutineScope {
        val playlistsTask = async { safely { source.playlists() } }
        val podcastsTask = async { safely { source.podcasts() } }
        val albumsTask = async { safely { source.albums() } }
        val songsTask = async { safely { source.songs() } }
        val historyTask = async { safely { source.history() } }
        val artistsTask = async { safely { source.artists() } }
        val results = awaitAll(playlistsTask, podcastsTask, albumsTask, songsTask, historyTask, artistsTask)

        val playlists = playlistsTask.await().getOrNull()?.filter {
            it.title.isNotEmpty() && !it.title.equals("New playlist", ignoreCase = true)
        } ?: previous.playlists
        val podcasts = podcastsTask.await().getOrNull() ?: playlists.filter {
            it.title.contains("podcast", ignoreCase = true) || it.title.contains("show", ignoreCase = true)
        }
        val albums = albumsTask.await().getOrNull() ?: previous.albums
        val songs = songsTask.await().getOrNull() ?: previous.songs
        val artists = LinkedHashMap<String, OnlineArtist>()
        (artistsTask.await().getOrNull() ?: previous.artists).forEach { artists[it.browseId] = it }
        albums.forEach { album ->
            album.artists.forEach { ref ->
                ref.id?.let { id -> artists.putIfAbsent(id, OnlineArtist(id, ref.name, album.thumbnailUrl)) }
            }
        }
        songs.forEach { song ->
            song.artistId?.let { id -> artists.putIfAbsent(id, OnlineArtist(id, song.artist, song.thumbnailUrl)) }
        }
        AccountLibraryResult(
            AccountLibrary(playlists, podcasts, albums, songs, historyTask.await().getOrNull() ?: previous.history,
                artists.values.sortedBy { it.title.lowercase() }),
            results.mapNotNull { it.exceptionOrNull() }
        )
    }

    private suspend fun <T> safely(block: suspend () -> Result<T>): Result<T> = try {
        block().also { currentCoroutineContext().ensureActive() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
