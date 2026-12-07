package com.codetrio.spatialflow.data.lastfm

import com.codetrio.spatialflow.data.db.PendingScrobbleDao
import com.codetrio.spatialflow.data.db.PendingScrobbleEntity
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeScrobbleDao : PendingScrobbleDao {
    val rows = mutableListOf<PendingScrobbleEntity>()
    val count = MutableStateFlow(0)
    var nextId = 1L
    var batchReads = 0
    override suspend fun insert(scrobble: PendingScrobbleEntity): Long {
        val id = if (scrobble.id == 0L) nextId++ else scrobble.id
        rows += scrobble.copy(id = id)
        count.value = rows.size
        return id
    }
    override suspend fun getBatch(limit: Int): List<PendingScrobbleEntity> {
        batchReads++
        return rows.sortedWith(compareBy({ it.timestampSec }, { it.id })).take(limit)
    }
    override suspend fun deleteByIds(ids: List<Long>) { rows.removeAll { it.id in ids }; count.value = rows.size }
    override suspend fun incrementAttempt(ids: List<Long>, nowMs: Long, error: String) {
        rows.replaceAll { row -> if (row.id in ids) row.copy(attemptCount = row.attemptCount + 1, lastAttemptMs = nowMs, lastError = error) else row }
    }
    override fun countFlow() = count
    override suspend fun pruneOldFailed(maxAttempts: Int) { rows.removeAll { it.attemptCount >= maxAttempts }; count.value = rows.size }
    override suspend fun clear() { rows.clear(); count.value = 0 }
}

internal open class FakeLastFmGateway : LastFmGateway {
    val batches = mutableListOf<List<PendingScrobbleEntity>>()
    var nowPlayingCalls = 0
    val loves = mutableListOf<Boolean>()
    var submit: suspend (List<PendingScrobbleEntity>) -> LastFmBatchResult = { rows -> LastFmBatchResult(rows.map { it.id }) }
    override suspend fun getMobileSession(credentials: LastFmApiCredentials, username: String, password: String) = LastFmSession(username, "test-session")
    override suspend fun getSession(credentials: LastFmApiCredentials, token: String) = LastFmSession("listener", "test-session")
    override suspend fun loginWithSessionKey(credentials: LastFmApiCredentials, sessionKey: String) = LastFmSession("listener", sessionKey)
    override suspend fun updateNowPlaying(credentials: LastFmApiCredentials, session: LastFmSession, track: PendingScrobbleEntity) { nowPlayingCalls++ }
    override suspend fun scrobble(credentials: LastFmApiCredentials, session: LastFmSession, tracks: List<PendingScrobbleEntity>): LastFmBatchResult { batches += tracks; return submit(tracks) }
    override suspend fun setLoved(credentials: LastFmApiCredentials, session: LastFmSession, title: String, artist: String, loved: Boolean) { loves += loved }
    override suspend fun getUserInfo(credentials: LastFmApiCredentials, username: String) = LastFmUser(username)
    override suspend fun getRecentTracks(credentials: LastFmApiCredentials, username: String) = emptyList<LastFmTrack>()
    override suspend fun getLovedTracks(credentials: LastFmApiCredentials, username: String) = emptyList<LastFmTrack>()
    override suspend fun getTopTracks(credentials: LastFmApiCredentials, username: String, period: LastFmPeriod) = emptyList<LastFmTrack>()
}

internal fun queuedTrack(index: Int = 1) = PendingScrobbleEntity(artist = "Artist $index", track = "Track $index", album = "Album", durationSec = 300, timestampSec = 1_700_000_000L + index)
