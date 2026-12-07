package com.codetrio.spatialflow.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyAuthTest {
    @Test fun parsesRawCookieAndFullHeader() {
        assertEquals("cookie-value", (SpotifyCredential.parse("cookie-value") as SpotifyCredential.Cookie).value)
        assertEquals("secret", SpotifyCredential.extractCookie("Cookie: other=value; sp_dc=secret; sp_key=unused"))
        assertEquals("secret", SpotifyCredential.extractCookie("cookie: sp_dc=secret"))
        assertEquals("secret", SpotifyCredential.extractCookie("sp_dc=secret; sp_dc=secret"))
    }

    @Test fun parsesBearerAndJwtWithoutTreatingThemAsCookies() {
        assertEquals("BQ.valid", (SpotifyCredential.parse("Bearer BQ.valid") as SpotifyCredential.Bearer).value)
        assertEquals("aaa.bbb.ccc", (SpotifyCredential.parse("aaa.bbb.ccc") as SpotifyCredential.Bearer).value)
        assertEquals("token", (SpotifyCredential.parse("bearer token") as SpotifyCredential.Bearer).value)
    }

    @Test fun rejectsAmbiguousMissingAndInjectedCredentials() {
        for (input in listOf("", "Cookie: other=value", "sp_dc=", "sp_dc=one;sp_dc=two", "sp_dc=ok\r\nX-Test: leaked", "Bearer invalid token")) {
            assertThrows(IllegalArgumentException::class.java) { SpotifyCredential.parse(input) }
        }
    }

    @Test fun directTokenPersistsExpiryAndNeverCallsExchange() = runTest {
        val store = MemorySpotifyTokenStore()
        val manager = SpotifyAuthManager(store, SpotifyTokenExchange { error("Must not exchange direct token") }, this, { 10_000 })
        val session = manager.connectWithDirectToken("Bearer direct", 60)
        assertEquals(70_000, session.accessTokenExpirationMs)
        assertEquals("direct", manager.requireAccessToken())
        assertNull(session.spDc)
        assertSame(session, store.peek())
        assertEquals(SpotifyAuthState.Connected, manager.authState.value)
        assertFalse(session.toString().contains("direct"))
    }

    @Test fun fiveExpiredRequestsShareOneRefresh() = runTest {
        var now = 0L
        var calls = 0
        val response = CompletableDeferred<Unit>()
        val manager = SpotifyAuthManager(MemorySpotifyTokenStore(), SpotifyTokenExchange {
            calls++
            if (calls > 1) response.await()
            SpotifyTransportToken("token$calls", now + 60_000)
        }, this, { now })
        manager.connectWithCookies("sp_dc=cookie")
        now = 61_000
        val requests = List(5) { async { manager.requireAccessToken() } }
        runCurrent()
        assertEquals(2, calls)
        response.complete(Unit)
        assertEquals(List(5) { "token2" }, requests.awaitAll())
        assertEquals(2, calls)
    }

    @Test fun cancellingOneWaiterDoesNotCancelSharedRefresh() = runTest {
        var now = 0L
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val manager = SpotifyAuthManager(MemorySpotifyTokenStore(), SpotifyTokenExchange {
            calls++
            if (calls > 1) gate.await()
            SpotifyTransportToken("token", now + 60_000)
        }, this, { now })
        manager.connectWithCookies("cookie")
        now = 70_000
        val cancelled = launch { manager.requireAccessToken() }
        val survivor = async { manager.requireAccessToken() }
        runCurrent()
        cancelled.cancel()
        gate.complete(Unit)
        assertEquals("token", survivor.await())
        assertEquals(2, calls)
    }

    @Test fun logoutCannotBeUndoneByLateRefresh() = runTest {
        var now = 0L
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val store = MemorySpotifyTokenStore()
        val manager = SpotifyAuthManager(store, SpotifyTokenExchange {
            calls++
            if (calls > 1) withContext(NonCancellable) { gate.await() }
            SpotifyTransportToken("token", now + 60_000)
        }, this, { now })
        manager.connectWithCookies("cookie")
        now = 70_000
        val refresh = launch { try { manager.requireAccessToken() } catch (_: CancellationException) { } }
        runCurrent()
        manager.logout()
        gate.complete(Unit)
        refresh.join()
        assertNull(manager.peekSession())
        assertNull(store.peek())
        assertEquals(SpotifyAuthState.Disconnected, manager.authState.value)
    }

    @Test fun expiredDirectTokenHasActionableStateAndNoRefreshNetwork() = runTest {
        var now = 0L
        val manager = SpotifyAuthManager(MemorySpotifyTokenStore(), SpotifyTokenExchange { error("No cookie") }, this, { now })
        manager.connectWithDirectToken("token", 60)
        now = 70_000
        try { manager.requireAccessToken(); fail("Expected expiry") } catch (_: SpotifyException) { }
        assertEquals(SpotifyAuthState.TokenExpired, manager.authState.value)
        assertTrue(manager.errorMessage.value!!.contains("bearer"))
    }

    @Test fun restoresValidSessionWithoutNetworkAndPreservesIdentity() = runTest {
        val session = SpotifySession(accessToken = "saved", accessTokenExpirationMs = 100_000, cacheIdentity = "account")
        val manager = SpotifyAuthManager(MemorySpotifyTokenStore(session), SpotifyTokenExchange { error("Unexpected network") }, this, { 0 })
        assertSame(session, manager.restoreSession())
        assertEquals("account", manager.cacheIdentity)
        assertEquals(SpotifyAuthState.Connected, manager.authState.value)
    }

    @Test fun restoreCannotRepopulateSessionAfterLogout() = runTest {
        val manager = SpotifyAuthManager(MemorySpotifyTokenStore(SpotifySession(accessToken = "saved", accessTokenExpirationMs = 100_000, cacheIdentity = "account")), scope = this, clock = { 0 })
        manager.logout()
        assertNull(manager.restoreSession())
        assertEquals(SpotifyAuthState.Disconnected, manager.authState.value)
    }

    @Test fun serverTimeTotpMatchesRfcVectorAndTransportUsesOnlySpDc() = runTest {
        val secret = "12345678901234567890".toByteArray()
        assertEquals("287082", SpotifyWebTokenExchange.totp(secret, 59))
        val requests = mutableListOf<okhttp3.Request>()
        val transport = SpotifyHttpTransport { request ->
            requests += request
            if (request.url.encodedPath.endsWith("server-time")) SpotifyHttpResponse(200, """{"serverTime":59}""")
            else SpotifyHttpResponse(200, """{"accessToken":"valid","accessTokenExpirationTimestampMs":90000,"clientId":"public-id","isAnonymous":false}""")
        }
        val token = SpotifyWebTokenExchange(transport) { SpotifyTotpParameters(secret, 1) }.exchange("cookie")
        assertEquals("valid", token.accessToken)
        assertEquals("287082", requests.last().url.queryParameter("totp"))
        assertEquals("sp_dc=cookie", requests.last().header("Cookie"))
        assertNull(requests.first().header("Cookie"))
        assertFalse(token.toString().contains("valid"))
    }

    @Test fun rotatedTransportAndAnonymousResponseFailWithoutLeakingSecrets() = runTest {
        for (response in listOf(SpotifyHttpResponse(400, "private cookie"), SpotifyHttpResponse(200, """{"isAnonymous":true,"accessToken":"private"}"""))) {
            val exchange = SpotifyWebTokenExchange(SpotifyHttpTransport {
                if (it.url.encodedPath.endsWith("server-time")) SpotifyHttpResponse(200, """{"serverTime":100}""") else response
            })
            try { exchange.exchange("secret"); fail("Expected fallback") } catch (error: SpotifyException) {
                assertTrue(error.message!!.contains("bearer"))
                assertFalse(error.message!!.contains("secret"))
                assertFalse(error.message!!.contains("private"))
            }
        }
    }

    @Test fun invalidManualLoginClearsPreviousSessionAndReportsError() = runTest {
        val store = MemorySpotifyTokenStore()
        val manager = SpotifyAuthManager(store, scope = this, clock = { 0 })
        manager.connectWithDirectToken("token")
        try { manager.loginWithManualToken("Cookie: missing=true"); fail("Expected invalid cookie") } catch (_: IllegalArgumentException) { }
        assertEquals(SpotifyAuthState.Error, manager.authState.value)
        assertNull(manager.peekSession())
        assertNull(store.peek())
    }

    @Test fun failedPersistentClearDoesNotLeaveConnectedState() = runTest {
        val memory = MemorySpotifyTokenStore()
        var failClear = false
        val store = object : SpotifyTokenStore by memory {
            override suspend fun clear() {
                if (failClear) throw java.io.IOException("disk is unavailable")
                memory.clear()
            }
        }
        val manager = SpotifyAuthManager(store, scope = this, clock = { 0 })
        manager.connectWithDirectToken("first")
        failClear = true
        try { manager.connectWithDirectToken("next"); fail("Expected storage failure") } catch (_: java.io.IOException) { }
        assertEquals(SpotifyAuthState.Error, manager.authState.value)
        assertNull(manager.peekSession())
    }

    @Test fun logoutFinishesDurableClearEvenWhenCallerIsCancelled() = runTest {
        val memory = MemorySpotifyTokenStore()
        val gate = CompletableDeferred<Unit>()
        var blockClear = false
        val store = object : SpotifyTokenStore by memory {
            override suspend fun clear() {
                if (blockClear) gate.await()
                memory.clear()
            }
        }
        val manager = SpotifyAuthManager(store, scope = this, clock = { 0 })
        manager.connectWithDirectToken("token")
        blockClear = true
        val logout = launch { manager.logout() }
        runCurrent()
        logout.cancel()
        gate.complete(Unit)
        logout.join()
        assertNull(store.peek())
        assertNull(manager.peekSession())
        assertEquals(SpotifyAuthState.Disconnected, manager.authState.value)
    }
}
