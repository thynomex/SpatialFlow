package com.codetrio.spatialflow.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

sealed class SpotifyCredential {
    class Cookie(val value: String) : SpotifyCredential()
    class Bearer(val value: String) : SpotifyCredential()

    companion object {
        fun parse(input: String): SpotifyCredential {
            val value = input.trim()
            require(value.isNotEmpty() && value.length <= 16_384 && value.none { it.isISOControl() })
            if (value.startsWith("Bearer ", true)) return Bearer(validateBearer(value.substring(7).trim()))
            if (Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matches(value)) return Bearer(value)
            return Cookie(extractCookie(value))
        }

        fun extractCookie(input: String): String {
            val header = input.trim().removePrefixIgnoreCase("Cookie:").trim()
            require(header.isNotEmpty() && header.length <= 16_384 && header.none { it.isISOControl() })
            val parts = header.split(';').map(String::trim)
            val cookies = parts.filter { it.substringBefore('=').trim() == "sp_dc" }
                .map { it.substringAfter('=', "").trim() }.distinct()
            val cookie = when {
                cookies.size == 1 -> cookies.single()
                cookies.size > 1 -> throw IllegalArgumentException("Ambiguous Spotify cookie")
                parts.size == 1 && !header.contains('=') && !input.trim().startsWith("Cookie:", true) -> header
                else -> throw IllegalArgumentException("Missing Spotify cookie")
            }
            return validateCookieValue(cookie)
        }

        fun extractSpKey(input: String): String? {
            val header = input.trim().removePrefixIgnoreCase("Cookie:").trim()
            if (header.isEmpty() || header.length > 16_384 || header.any { it.isISOControl() }) return null
            val value = header.split(';')
                .map(String::trim)
                .firstOrNull { it.substringBefore('=').trim() == "sp_key" }
                ?.substringAfter('=', "")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            return try { validateCookieValue(value) } catch (_: IllegalArgumentException) { null }
        }

        fun validateCookieValue(value: String): String {
            require(value.isNotBlank() && value.length <= 8192 && value.all { it.code in 33..126 && it !in "\";,\\" })
            return value
        }

        fun validateBearer(input: String): String {
            val value = input.trim().removePrefixIgnoreCase("Bearer ").trim()
            require(value.isNotEmpty() && value.length <= 16_384 && value.all { it.isLetterOrDigit() && it.code < 128 || it in "-._~+/=" })
            return value
        }

        private fun String.removePrefixIgnoreCase(prefix: String): String =
            if (startsWith(prefix, true)) substring(prefix.length) else this
    }
}

class SpotifyAuthManager(
    private val store: SpotifyTokenStore,
    private val exchange: SpotifyTokenExchange = SpotifyWebTokenExchange(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val session = AtomicReference<SpotifySession?>()
    private val revision = AtomicLong()
    private val mutationMutex = Mutex()
    private val refreshMutex = Mutex()
    private var activeRefresh: Deferred<Result<SpotifySession>>? = null
    private val mutableState = MutableStateFlow(SpotifyAuthState.Disconnected)
    private val mutableError = MutableStateFlow<String?>(null)
    private val mutableSessionRevision = MutableStateFlow(0L)
    val authState = mutableState.asStateFlow()
    val errorMessage = mutableError.asStateFlow()
    val sessionChanges = mutableSessionRevision.asStateFlow()
    val sessionRevision: Long get() = revision.get()
    val cacheIdentity: String? get() = session.get()?.cacheIdentity
    fun peekSession(): SpotifySession? = session.get()
    fun hasRefreshCookie(): Boolean = session.get()?.spDc != null

    suspend fun connectWithCookies(cookieHeader: String): SpotifySession = connect { cookieSession(cookieHeader) }

    private suspend fun cookieSession(cookieHeader: String): SpotifySession {
        val cookie = SpotifyCredential.extractCookie(cookieHeader)
        val spKey = SpotifyCredential.extractSpKey(cookieHeader)
        val token = exchange.exchange(cookie, spKey)
        return SpotifySession(cookie, token.accessToken, token.expirationMs, token.clientId, UUID.randomUUID().toString(), spKey)
    }

    suspend fun connectWithDirectToken(
        bearerToken: String,
        expiresInSec: Long = 3600L,
        cookieHeader: String? = null,
    ): SpotifySession = connect { directSession(bearerToken, expiresInSec, cookieHeader) }

    private fun directSession(
        bearerToken: String,
        expiresInSec: Long,
        cookieHeader: String? = null,
    ): SpotifySession {
        require(expiresInSec in 1..604_800)
        val spDc = cookieHeader?.let {
            try { SpotifyCredential.extractCookie(it) } catch (_: IllegalArgumentException) { null }
        }
        val spKey = cookieHeader?.let { SpotifyCredential.extractSpKey(it) }
        return SpotifySession(
            spDc = spDc,
            accessToken = SpotifyCredential.validateBearer(bearerToken),
            accessTokenExpirationMs = Math.addExact(clock(), expiresInSec * 1000L),
            cacheIdentity = UUID.randomUUID().toString(),
            spKey = spKey,
        )
    }

    suspend fun loginWithManualToken(input: String): SpotifySession = connect {
        when (val credential = SpotifyCredential.parse(input)) {
            is SpotifyCredential.Cookie -> cookieSession(input)
            is SpotifyCredential.Bearer -> directSession(credential.value, 3600L)
        }
    }

    suspend fun restoreSession(): SpotifySession? {
        val expectedRevision = revision.get()
        try {
            val restored = mutationMutex.withLock {
                if (revision.get() != expectedRevision) return session.get()
                session.get() ?: store.read().also { session.set(it) }
            } ?: return null
            if (restored.isUsable(clock())) {
                if (revision.get() == expectedRevision) mutableState.value = SpotifyAuthState.Connected
                return restored
            }
            if (restored.spDc != null) {
                mutationMutex.withLock {
                    if (revision.get() == expectedRevision && mutableState.value == SpotifyAuthState.Disconnected) {
                        mutableState.value = SpotifyAuthState.Authenticating
                    }
                }
            }
            return refreshTokenSilently()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            report(error, expectedRevision)
            throw error
        }
    }

    suspend fun requireAccessToken(forceRefresh: Boolean = false): String {
        val current = session.get() ?: throw SpotifyException("Sign in to Spotify first.", 401)
        if (!forceRefresh && current.isUsable(clock())) return current.accessToken
        return refresh(forceRefresh).accessToken
    }

    suspend fun refreshTokenSilently(): SpotifySession = refresh(false)

    private suspend fun refresh(force: Boolean): SpotifySession {
        val expectedRevision = revision.get()
        val deferred = refreshMutex.withLock {
            val current = session.get() ?: throw SpotifyException("Sign in to Spotify first.", 401)
            if (!force && current.isUsable(clock())) return current
            activeRefresh?.takeIf { !it.isCompleted } ?: scope.async(start = CoroutineStart.LAZY) {
                spotifyResult {
                    try {
                        val cookie = current.spDc ?: throw SpotifyException("Spotify token expired. Paste a new bearer token or sign in again.", 401)
                        val token = exchange.exchange(cookie, current.spKey)
                        val refreshed = SpotifySession(cookie, token.accessToken, token.expirationMs, token.clientId, current.cacheIdentity, current.spKey)
                        if (!refreshed.isUsable(clock(), 0)) throw SpotifyException("Spotify returned an expired token. Sign in again.", 401)
                        mutationMutex.withLock {
                            if (revision.get() != expectedRevision) throw CancellationException("Spotify session changed")
                            store.write(refreshed)
                            session.set(refreshed)
                            mutableState.value = SpotifyAuthState.Connected
                            mutableError.value = null
                        }
                        refreshed
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        report(error, expectedRevision)
                        throw error
                    }
                }
            }.also { activeRefresh = it; it.start() }
        }
        return deferred.await().getOrThrow()
    }

    suspend fun logout() = withContext(NonCancellable) {
        mutationMutex.withLock {
            mutableSessionRevision.value = revision.incrementAndGet()
            session.set(null)
            mutableState.value = SpotifyAuthState.Disconnected
            mutableError.value = null
            refreshMutex.withLock { activeRefresh?.cancel(); activeRefresh = null }
            store.clear()
        }
    }

    private suspend fun connect(block: suspend () -> SpotifySession): SpotifySession {
        var expectedRevision = revision.get()
        try {
            mutationMutex.withLock {
                expectedRevision = revision.incrementAndGet()
                mutableSessionRevision.value = expectedRevision
                refreshMutex.withLock { activeRefresh?.cancel(); activeRefresh = null }
                session.set(null)
                mutableState.value = SpotifyAuthState.Authenticating
                mutableError.value = null
                store.clear()
            }
            val connected = block()
            if (!connected.isUsable(clock(), 0)) throw SpotifyException("Spotify returned an expired token. Sign in again.", 401)
            return mutationMutex.withLock {
                if (revision.get() != expectedRevision) throw CancellationException("Spotify session changed")
                store.write(connected)
                session.set(connected)
                mutableState.value = SpotifyAuthState.Connected
                connected
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                mutationMutex.withLock { if (revision.get() == expectedRevision) mutableState.value = SpotifyAuthState.Disconnected }
            }
            throw cancelled
        } catch (error: Exception) {
            report(error, expectedRevision)
            throw error
        }
    }

    private suspend fun report(error: Throwable, expectedRevision: Long) {
        mutationMutex.withLock {
            if (revision.get() == expectedRevision) {
                mutableError.value = spotifyError(error)
                mutableState.value = if ((error as? SpotifyException)?.statusCode == 401) SpotifyAuthState.TokenExpired else SpotifyAuthState.Error
            }
        }
    }
}
