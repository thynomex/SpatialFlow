package com.codetrio.spatialflow.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.data.repository.SharedSongRepository
import com.codetrio.spatialflow.domain.error.Result
import com.codetrio.spatialflow.model.SongItem

internal sealed interface IncomingMusicLink {
    data class Search(val query: String) : IncomingMusicLink
    data class Video(val id: String) : IncomingMusicLink
    data class Playlist(val id: String) : IncomingMusicLink
    data class Artist(val id: String) : IncomingMusicLink
    data class Album(val id: String) : IncomingMusicLink
    data class SpotifyPlaylist(val id: String) : IncomingMusicLink
    data class Share(val id: String) : IncomingMusicLink
    data object Supporter : IncomingMusicLink

    companion object {
        private val webLink = Regex("""(?:https?://|lumen://|spatialflow://|spotify:(?://)?playlist[:/])[^\s<>"]+""", RegexOption.IGNORE_CASE)
        private val videoId = Regex("[A-Za-z0-9_-]{11}")
        private val browseId = Regex("[A-Za-z0-9_-]{2,128}")
        private val spotifyId = Regex("[A-Za-z0-9]{22}")

        fun from(intent: Intent): IncomingMusicLink? {
            val uri = when (intent.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?.let { webLink.find(it)?.value?.trimEnd('.', ',', ')', ']') }?.let(Uri::parse)
                else -> null
            } ?: return null
            if (uri.scheme.equals("spotify", true)) {
                return uri.schemeSpecificPart.removePrefix("//").removePrefix("playlist:")
                    .removePrefix("playlist/").takeIf(spotifyId::matches)?.let(::SpotifyPlaylist)
            }
            DeepLinkManager.extractFromUri(uri)?.let { return Share(it) }
            val host = uri.host?.lowercase() ?: return null
            val parts = uri.pathSegments
            if (uri.scheme == "lumen" || uri.scheme == "spatialflow") return when (host) {
                "supporter", "reward" -> Supporter
                "playlist" -> (parts.firstOrNull() ?: uri.getQueryParameter("list") ?: uri.getQueryParameter("id"))
                    ?.takeIf(browseId::matches)?.let(::Playlist)
                "album" -> (parts.firstOrNull() ?: uri.getQueryParameter("id"))
                    ?.takeIf(browseId::matches)?.let(::Album)
                "track", "play" -> (parts.firstOrNull() ?: uri.getQueryParameter("v"))
                    ?.takeIf(videoId::matches)?.let(::Video)
                else -> null
            }
            if (uri.scheme !in setOf("https", "http")) return null
            return when (host) {
                "supportspatialflow.vercel.app" -> Supporter.takeIf { parts.firstOrNull() == "reward" }
                "open.spotify.com" -> parts.indexOf("playlist").takeIf { it >= 0 }?.let { parts.getOrNull(it + 1) }
                    ?.takeIf(spotifyId::matches)?.let(::SpotifyPlaylist)
                "youtu.be" -> parts.firstOrNull()?.takeIf(videoId::matches)?.let(::Video)
                "youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com" -> when (parts.firstOrNull()) {
                    "watch" -> uri.getQueryParameter("v")?.takeIf(videoId::matches)?.let(::Video)
                    "search" -> (uri.getQueryParameter("q") ?: uri.getQueryParameter("search_query"))?.take(250)?.let(::Search)
                    "playlist" -> uri.getQueryParameter("list")?.removePrefix("VL")?.takeIf(browseId::matches)?.let(::Playlist)
                    "shorts", "embed", "live" -> parts.getOrNull(1)?.takeIf(videoId::matches)?.let(::Video)
                    "channel" -> parts.getOrNull(1)?.takeIf(browseId::matches)?.let(::Artist)
                    "browse" -> parts.getOrNull(1)?.takeIf(browseId::matches)?.let {
                        when {
                            it.startsWith("VL") -> Playlist(it.drop(2))
                            it.startsWith("UC") -> Artist(it)
                            else -> Album(it)
                        }
                    }
                    else -> null
                }
                else -> null
            }
        }

        suspend fun resolve(context: Context, target: IncomingMusicLink): SongItem? {
            if (context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getBoolean("offline_only_mode", false)) return null
            if (target is Video) {
                val info = YouTubeMusic.player(target.id).getOrNull()
                return SongItem.createOnlineSong(target.id, info?.title ?: target.id, info?.artist,
                    "innertube://${target.id}", info?.durationMs ?: 0, info?.thumbnailUrl)
            }
            if (target !is Share) return null
            val data = (SharedSongRepository.from(context).getSharedSong(target.id) as? Result.Success)?.data ?: return null
            val id = data.providerId.takeIf { data.provider.equals("youtube", true) && videoId.matches(it) }
                ?: YouTubeMusic.search("${data.title} ${data.artist}", SearchFilter.SONGS)
                    .getOrNull()?.items?.filterIsInstance<SearchItem.Song>()?.firstOrNull()?.song?.videoId
                ?: return null
            return SongItem.createOnlineSong(id, data.title, data.artist, "innertube://$id",
                (data.duration ?: 0).coerceIn(0, Long.MAX_VALUE / 1000) * 1000, data.artworkUrl)
        }
    }
}
