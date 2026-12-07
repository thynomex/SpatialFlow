package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LrcLibApi
import com.codetrio.spatialflow.data.lyrics.LrcLibResponse
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.math.abs

/**
 * LrcLib provider — primary synced lyrics source.
 * Two-pass strategy:
 * 1. Direct GET with exact title/artist/duration
 * 2. If failed → search API with fuzzy query
 */
class LrcLibProvider(private val api: LrcLibApi) : LyricsProvider {

    private fun checkCancellation(error: Exception? = null) {
        if (error is InterruptedException ||
            (error is InterruptedIOException && error !is SocketTimeoutException)) {
            Thread.currentThread().interrupt()
        }
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Lyrics request cancelled")
    }

    override fun getName(): String = "LRCLIB"

    override fun getPriority(): Int = 1 // Highest priority — best synced lyrics source

    override fun search(track: TrackMetadata): LyricsResult? {
        checkCancellation()
        // Pass 1: Direct GET with exact parameters
        val directResult = tryDirectGet(track)
        if (directResult != null && (directResult.hasLyrics() || directResult.isInstrumental)) {
            return directResult
        }

        checkCancellation()
        // Pass 2: Search API with fuzzy query
        val searchResult = trySearchApi(track)
        if (searchResult != null && (searchResult.hasLyrics() || searchResult.isInstrumental)) {
            return searchResult
        }

        checkCancellation()
        // Pass 3: Search with title only (no artist)
        val titleOnlyResult = trySearchTitleOnly(track)
        if (titleOnlyResult != null && (titleOnlyResult.hasLyrics() || titleOnlyResult.isInstrumental)) {
            return titleOnlyResult
        }

        return null
    }

    private fun tryDirectGet(track: TrackMetadata): LyricsResult? {
        try {
            val durationSec = track.durationMs / 1000f
            var response = api.getLyrics(
                track.cleanedTitle,
                track.cleanedArtist,
                if (track.album.isEmpty()) null else track.album,
                durationSec
            ).execute()

            if (!response.isSuccessful || response.body() == null) {
                checkCancellation()
                response = api.getLyrics(
                    track.cleanedTitle,
                    track.cleanedArtist,
                    null,
                    null
                ).execute()
            }

            if (response.isSuccessful && response.body() != null) {
                return convertResponse(response.body()!!)
            }
        } catch (e: Exception) {
            checkCancellation(e)
        }
        return null
    }

    private fun trySearchApi(track: TrackMetadata): LyricsResult? {
        try {
            val query = "${track.cleanedArtist} ${track.cleanedTitle}"
            val response = api.searchLyrics(query.trim()).execute()

            if (response.isSuccessful && !response.body().isNullOrEmpty()) {
                // Find best match from search results
                return findBestMatch(response.body()!!, track)
            }
        } catch (e: Exception) {
            checkCancellation(e)
        }
        return null
    }

    private fun trySearchTitleOnly(track: TrackMetadata): LyricsResult? {
        try {
            val response = api.searchLyrics(track.cleanedTitle).execute()

            if (response.isSuccessful && !response.body().isNullOrEmpty()) {
                return findBestMatch(response.body()!!, track)
            }
        } catch (e: Exception) {
            checkCancellation(e)
        }
        return null
    }

    private fun findBestMatch(results: List<LrcLibResponse>, track: TrackMetadata): LyricsResult? {
        var bestPlain: LyricsResult? = null
        var instrumental: LyricsResult? = null

        for (item in results) {
            checkCancellation()

            // Duration check — reject if > 60 seconds off (or > 120 seconds off if title similarity is very high)
            if (track.durationMs > 0 && item.duration > 0) {
                val diff = abs((track.durationMs / 1000f) - item.duration)
                if (diff > 60) {
                    val titleSim = com.codetrio.spatialflow.data.lyrics.LyricsNormalizer.similarity(track.cleanedTitle, item.name ?: "")
                    if (titleSim < 0.9f || diff > 120) {
                        continue
                    }
                }
            }

            val result = convertResponse(item) ?: continue
            if (result.isInstrumental && !result.hasLyrics()) {
                // Fuzzy results may contain unrelated instrumentals; require an exact metadata match.
                if (com.codetrio.spatialflow.data.lyrics.LyricsNormalizer.similarity(track.cleanedTitle, item.name ?: "") >= 0.9f &&
                    com.codetrio.spatialflow.data.lyrics.LyricsNormalizer.similarity(track.cleanedArtist, item.artistName ?: "") >= 0.9f &&
                    (track.durationMs <= 0 || abs(track.durationMs / 1000f - item.duration) <= 5)) {
                    instrumental = result
                }
                continue
            }
            if (result.isSynced) {
                // The first valid synced candidate is the same winner the full scan used.
                return result
            } else if (bestPlain == null) {
                bestPlain = result
            }
        }

        // Prefer synced over plain
        return bestPlain ?: instrumental
    }

    private fun convertResponse(response: LrcLibResponse?): LyricsResult? {
        if (response == null) return null

        val result = LyricsResult(
            providerName = getName(),
            matchedTitle = response.name,
            matchedArtist = response.artistName,
            matchedAlbum = response.albumName,
            matchedDuration = response.duration,
            isInstrumental = response.instrumental
        )

        if (!response.syncedLyrics.isNullOrEmpty()) {
            result.setSyncedLyrics(response.syncedLyrics)
        }
        if (!response.plainLyrics.isNullOrEmpty()) {
            result.plainLyrics = response.plainLyrics
        }

        if (!result.hasLyrics() && !response.instrumental) {
            return null
        }

        return result
    }
}
