package com.codetrio.spatialflow.data.spotify

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class SpotifyDependencies(
    val auth: SpotifyAuthManager,
    val repository: SpotifyRepositorySource,
    val matcher: SpotifyMatcher,
)

object SpotifyRuntime {
    @Volatile private var instance: SpotifyDependencies? = null
    private val defaultTotpProvider = SpotifyTotpProvider()
    @Volatile private var totpParameters: suspend () -> SpotifyTotpParameters? = { defaultTotpProvider.getParameters() }
    @Volatile private var homeQueryHash: () -> String? = { null }
    @Volatile private var webClientToken: String? = null

    fun setWebClientToken(token: String?) {
        webClientToken = token?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun peekWebClientToken(): String? = webClientToken

    fun configureWebPlayer(
        totpParameters: suspend () -> SpotifyTotpParameters?,
        homeQueryHash: () -> String?,
    ) {
        this.totpParameters = totpParameters
        this.homeQueryHash = homeQueryHash
    }

    fun get(application: Application): SpotifyDependencies = instance ?: synchronized(this) {
        instance ?: create(application).also { instance = it }
    }

    private fun create(application: Application): SpotifyDependencies {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val auth = SpotifyAuthManager(
            KeystoreSpotifyTokenStore(File(application.noBackupFilesDir, "spotify_session.bin"),
                legacyPrefs = application.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE)),
            SpotifyWebTokenExchange(
                onTotpRejected = { defaultTotpProvider.invalidate() },
                parameters = { totpParameters() },
            ),
            scope,
        )
        val matcher = SpotifyTrackMatcher(application.cacheDir, scope = scope)
        scope.launch { matcher.warmUp() }
        return SpotifyDependencies(auth,
            SpotifyRepository(
                SpotifyApiClient(
                    auth = auth,
                    homeQueryHash = { homeQueryHash() },
                    clientTokenProvider = { webClientToken },
                    preferPathfinder = true,
                ),
                SpotifyDiskCache(application.cacheDir),
                { auth.cacheIdentity },
                scope,
            ),
            matcher,
        )
    }
}
