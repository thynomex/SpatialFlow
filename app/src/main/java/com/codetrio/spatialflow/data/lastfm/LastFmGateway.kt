package com.codetrio.spatialflow.data.lastfm

import com.codetrio.spatialflow.data.db.PendingScrobbleEntity

interface LastFmGateway {
    suspend fun getMobileSession(credentials: LastFmApiCredentials, username: String, password: String): LastFmSession
    suspend fun getSession(credentials: LastFmApiCredentials, token: String): LastFmSession
    suspend fun loginWithSessionKey(credentials: LastFmApiCredentials, sessionKey: String): LastFmSession
    suspend fun updateNowPlaying(credentials: LastFmApiCredentials, session: LastFmSession, track: PendingScrobbleEntity)
    suspend fun scrobble(credentials: LastFmApiCredentials, session: LastFmSession, tracks: List<PendingScrobbleEntity>): LastFmBatchResult
    suspend fun setLoved(credentials: LastFmApiCredentials, session: LastFmSession, title: String, artist: String, loved: Boolean)
    suspend fun getUserInfo(credentials: LastFmApiCredentials, username: String): LastFmUser
    suspend fun getRecentTracks(credentials: LastFmApiCredentials, username: String): List<LastFmTrack>
    suspend fun getLovedTracks(credentials: LastFmApiCredentials, username: String): List<LastFmTrack>
    suspend fun getTopTracks(credentials: LastFmApiCredentials, username: String, period: LastFmPeriod): List<LastFmTrack>
}
