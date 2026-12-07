package com.codetrio.spatialflow.data.spotify

import androidx.annotation.Keep
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.model.SongItem
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

interface SpotifyMatcher {
    val cacheRevision: StateFlow<Long>
    fun cachedMatch(track: SpotifyTrack): SongItem?
    suspend fun resolve(track: SpotifyTrack): SongItem
    fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int = 8): Job
}

fun interface SpotifyMatchSearch {
    suspend fun search(query: String): List<OnlineSong>
}

class SpotifyTrackMatcher(
    cacheDir: File,
    private val search: SpotifyMatchSearch = SpotifyMatchSearch { query ->
        YouTubeMusic.search(query, SearchFilter.SONGS).getOrThrow().items.mapNotNull { (it as? SearchItem.Song)?.song }
    },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val capacity: Int = 1024,
    private val saveDebounceMs: Long = 500L,
) : SpotifyMatcher {
    private val file = File(cacheDir, "spotify_yt_match_cache.json")
    private val entries = object : LinkedHashMap<String, CachedMatch>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMatch>?): Boolean = size > capacity
    }
    private val inFlight = ConcurrentHashMap<String, Deferred<Result<SongItem>>>()
    private val preparedKeys = object : LinkedHashMap<SpotifyTrack, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SpotifyTrack, List<String>>?): Boolean = size > capacity
    }
    private val semaphore = Semaphore(4)
    private val persistenceMutex = Mutex()
    private val saveLock = Any()
    private var pendingSave: Job? = null
    private var saveVersion = 0L
    private var loaded = false
    private val gson = Gson()
    private val mutableCacheRevision = MutableStateFlow(0L)
    override val cacheRevision = mutableCacheRevision.asStateFlow()

    init { require(capacity > 0 && saveDebounceMs >= 0) }

    override fun cachedMatch(track: SpotifyTrack): SongItem? = synchronized(entries) {
        for (key in cachedKeys(track)) {
            val cached = entries[key] ?: continue
            if (fresh(cached.entry.savedAtMs)) return@synchronized cached.song
            entries.remove(key)
        }
        null
    }

    suspend fun warmUp() = withContext(dispatcher) {
        persistenceMutex.withLock {
            if (loaded) return@withLock
            try {
                if (file.isFile && file.length() <= 8 * 1024 * 1024) {
                    val root = SpotifyJson.parse(file.readText())?.takeIf { it.isJsonObject }?.asJsonObject
                    val restored = root?.get("entries")?.takeIf { it.isJsonObject }?.asJsonObject
                    restored?.entrySet()?.toList()?.takeLast(capacity)?.forEach { (key, value) ->
                        try {
                            val entry = gson.fromJson(value, MatchEntry::class.java)
                            if (entry != null && entry.videoId.isNotBlank() && entry.title.isNotBlank() && entry.artist.isNotBlank() && fresh(entry.savedAtMs)) {
                                synchronized(entries) { entries[key] = CachedMatch(entry, entry.toSong()) }
                            }
                        } catch (_: Exception) { }
                    }
                }
            } catch (_: Exception) { }
            loaded = true
            mutableCacheRevision.update { it + 1 }
        }
    }

    override suspend fun resolve(track: SpotifyTrack): SongItem {
        cachedMatch(track)?.let { return it }
        warmUp()
        cachedMatch(track)?.let { return it }
        val key = cachedKeys(track).first()
        inFlight[key]?.let { return it.await().getOrThrow() }
        val candidate = scope.async(dispatcher, start = CoroutineStart.LAZY) {
            spotifyResult {
                semaphore.withPermit {
                    cachedMatch(track)?.let { return@withPermit it }
                    val candidates = search.search("${track.title} ${track.artist}")
                    val best = candidates.filter { it.videoId.isNotBlank() }
                        .map { it to score(track, it) }.maxByOrNull { it.second }
                        ?.takeIf { it.second >= MIN_SCORE }?.first
                        ?: throw SpotifyException("No close YouTube Music match was found for this track.")
                    val entry = MatchEntry(best.videoId, track.title, track.artist,
                        best.durationMs.takeIf { it > 0 } ?: track.durationMs,
                        best.thumbnailUrl ?: track.imageUrl, clock())
                    val cached = CachedMatch(entry, entry.toSong())
                    synchronized(entries) { cachedKeys(track).forEach { entries[it] = cached } }
                    mutableCacheRevision.update { it + 1 }
                    scheduleSave()
                    cached.song
                }
            }
        }
        val existing = inFlight.putIfAbsent(key, candidate)
        if (existing != null) {
            candidate.cancel()
            return existing.await().getOrThrow()
        }
        candidate.invokeOnCompletion { inFlight.remove(key, candidate) }
        candidate.start()
        return candidate.await().getOrThrow()
    }

    override fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int): Job = scope.launch(dispatcher) {
        require(limit >= 0)
        warmUp()
        coroutineScope {
            tracks.asSequence().distinctBy(::signature).take(limit.coerceAtMost(32)).map { track ->
                async {
                    try { resolve(track) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
                }
            }.toList().awaitAll()
        }
    }

    suspend fun flush() = withContext(dispatcher) {
        persistenceMutex.withLock {
            val snapshot = synchronized(entries) {
                entries.filterValues { fresh(it.entry.savedAtMs) }.mapValues { it.value.entry }
            }
            SpotifyAtomicFiles.write(file, gson.toJson(MatchFile(snapshot)).toByteArray(Charsets.UTF_8))
        }
    }

    private fun scheduleSave() = synchronized(saveLock) {
        saveVersion++
        if (pendingSave?.isActive == true) return@synchronized
        pendingSave = scope.launch(dispatcher) {
            try {
                while (true) {
                    delay(saveDebounceMs)
                    val saving = synchronized(saveLock) { saveVersion }
                    try { flush() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
                    val finished = synchronized(saveLock) {
                        if (saveVersion == saving) { pendingSave = null; true } else false
                    }
                    if (finished) break
                }
            } catch (cancelled: CancellationException) {
                synchronized(saveLock) { pendingSave = null }
                throw cancelled
            }
        }
    }

    private fun fresh(savedAt: Long): Boolean = clock() >= savedAt && clock() - savedAt < CACHE_TTL_MS

    private fun cachedKeys(track: SpotifyTrack): List<String> = synchronized(preparedKeys) {
        preparedKeys.getOrPut(track) { keys(track) }
    }

    private class CachedMatch(val entry: MatchEntry, val song: SongItem)

    @Keep
    private data class MatchFile(@SerializedName("entries") val entries: Map<String, MatchEntry>)

    @Keep
    private data class MatchEntry(
        @SerializedName("videoId") val videoId: String,
        @SerializedName("title") val title: String,
        @SerializedName("artist") val artist: String,
        @SerializedName("durationMs") val durationMs: Long,
        @SerializedName("thumbnailUrl") val thumbnailUrl: String?,
        @SerializedName("savedAtMs") val savedAtMs: Long,
    ) {
        fun toSong(): SongItem = SongItem(videoId.hashCode().toLong(), title, artist, -1L, null, durationMs, 0L, null).also {
            it.videoId = videoId
            it.thumbnailUrl = thumbnailUrl
        }
    }

    companion object {
        const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val MIN_SCORE = 80
        private val punctuation = Regex("[^\\p{L}\\p{N}]+")
        private val accents = Regex("\\p{M}+")
        private val decorations = Regex("\\b(official|audio|video|lyrics|lyric|hd|hq|visualizer)\\b")
        private val topicSuffix = Regex("(?i)\\s*-?\\s*topic$")
        private val variants = listOf("live", "remix", "acoustic", "cover", "karaoke", "instrumental", "nightcore", "sped up", "slowed")

        fun normalize(value: String): String = punctuation.replace(
            accents.replace(Normalizer.normalize(value, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT), " ").trim()

        fun signature(track: SpotifyTrack): String = "${normalize(track.title)}|${normalize(track.artist)}|${track.durationMs.coerceAtLeast(0) / 5000}"

        fun keys(track: SpotifyTrack): List<String> = buildList {
            track.isrc?.let { normalize(it).replace(" ", "") }?.takeIf(String::isNotBlank)?.let { add("isrc:$it") }
            add(signature(track))
        }

        fun score(track: SpotifyTrack, candidate: OnlineSong): Int {
            val requestedTitle = normalize(track.title)
            val candidateTitle = normalize(candidate.title)
            val cleanTitle = normalize(decorations.replace(candidateTitle, ""))
            val targetTitle = normalize(decorations.replace(requestedTitle, ""))
            val titleSimilarity = similarity(targetTitle, cleanTitle)
            var score = if (targetTitle == cleanTitle) 60 else (titleSimilarity * 50).toInt()
            val artist = normalize(topicSuffix.replace(candidate.artist, ""))
            val targetArtist = normalize(track.artist)
            score += when {
                targetArtist == artist -> 50
                similarity(targetArtist, artist) >= 0.6 -> 30
                else -> -45
            }
            for (variant in variants) {
                val expected = " $requestedTitle ".contains(" $variant ")
                val actual = " $candidateTitle ".contains(" $variant ")
                if (actual && !expected) score -= 50
                if (expected && !actual) score -= 30
                if (expected && actual) score += 15
            }
            if (candidateTitle.contains("music video") || candidateTitle.contains("official video")) score -= 16
            if (candidateTitle.contains("audio") || topicSuffix.containsMatchIn(candidate.artist)) score += 12
            val duration = candidate.durationMs.takeIf { it > 0 } ?: parseDuration(candidate.duration)
            if (track.durationMs > 0 && duration > 0) {
                val delta = abs(track.durationMs - duration)
                score += when {
                    delta <= 4000 -> 25
                    delta <= 10_000 -> 10
                    delta > 60_000 -> -90
                    delta > 20_000 -> -45
                    else -> 0
                }
            }
            return if (titleSimilarity < 0.4) score - 80 else score
        }

        private fun similarity(first: String, second: String): Double {
            val left = first.split(' ').filter(String::isNotBlank).toSet()
            val right = second.split(' ').filter(String::isNotBlank).toSet()
            return if (left.isEmpty() || right.isEmpty()) 0.0 else left.intersect(right).size.toDouble() / left.union(right).size
        }

        private fun parseDuration(value: String?): Long = value?.split(':')?.map { it.toLongOrNull() ?: return 0 }
            ?.takeIf { it.size in 1..3 && it.all { part -> part in 0..999 } }
            ?.fold(0L) { seconds, part -> seconds * 60 + part }?.times(1000) ?: 0
    }
}
