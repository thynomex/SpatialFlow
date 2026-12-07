package com.codetrio.spatialflow.data.spotify

import kotlinx.coroutines.flow.Flow

interface SpotifyRepositorySource {
    fun observeHome(forceRefresh: Boolean = false): Flow<SpotifyResource<List<SpotifyHomeSection>>>
    fun observePlaylists(forceRefresh: Boolean = false): Flow<SpotifyResource<List<SpotifyPlaylist>>>
    fun observeLikedTracks(forceRefresh: Boolean = false): Flow<SpotifyResource<List<SpotifyTrack>>>
    suspend fun getProfile(): SpotifyProfile
    suspend fun getPlaylist(playlistId: String): SpotifyPlaylist
    suspend fun getPlaylistTracks(playlistId: String): List<SpotifyTrack>
    suspend fun clearCache()
}
