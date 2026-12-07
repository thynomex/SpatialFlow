package com.codetrio.spatialflow.data.spotify

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.google.gson.annotations.SerializedName

@Keep
@Immutable
data class SpotifyTrack(
    @SerializedName("id") val id: String,
    @SerializedName("title") val title: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("durationMs") val durationMs: Long = 0,
    @SerializedName("imageUrl") val imageUrl: String? = null,
    @SerializedName("albumName") val albumName: String? = null,
    @SerializedName("isrc") val isrc: String? = null,
)

@Keep
@Immutable
data class SpotifyPlaylist(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("imageUrl") val imageUrl: String? = null,
    @SerializedName("ownerName") val ownerName: String? = null,
    @SerializedName("description") val description: String = "",
    @SerializedName("trackCount") val trackCount: Int = 0,
)

@Keep
@Immutable
data class SpotifyHomeSection(
    @SerializedName("id") val id: String,
    @SerializedName("title") val title: String,
    @SerializedName("playlists") val playlists: List<SpotifyPlaylist> = emptyList(),
    @SerializedName("tracks") val tracks: List<SpotifyTrack> = emptyList(),
)

@Keep
@Immutable
data class SpotifyProfile(
    @SerializedName("id") val id: String,
    @SerializedName("accountName") val accountName: String,
    @SerializedName("accountAvatarUrl") val accountAvatarUrl: String? = null,
)

@Keep
data class SpotifyResource<T>(
    @SerializedName("value") val value: T? = null,
    @SerializedName("isLoading") val isLoading: Boolean = false,
    @SerializedName("error") val error: String? = null,
)

enum class SpotifyAuthState {
    Disconnected, Authenticating, Connected, TokenExpired, Error,
}
