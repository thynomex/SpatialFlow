package com.codetrio.spatialflow.data.sourcepool

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SourcePoolAccountFeedTest {
    private val online = { false }
    private fun snapshot(label: String) = SourcePoolAccounts.Snapshot(deezerArls = listOf(label))

    @Test
    fun tokenChangeRevokesFreshAccountsAndResetsFailureCooldown() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        val replacement = snapshot("replacement")
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.refresh(online) { error("Duplicate refresh") })
        assertEquals(Triple(0, 0, 1), feed.counts.value)

        feed.invalidate()
        assertFalse(feed.isCurrent(old))
        assertTrue(feed.snapshot.deezerArls.isEmpty())
        assertEquals(Triple(0, 0, 0), feed.counts.value)
        assertFalse(feed.refresh(online) { null })
        assertFalse(feed.refresh(online) { error("Retry during cooldown") })

        feed.invalidate()
        assertTrue(feed.refresh(online) { replacement })
        assertSame(replacement, feed.snapshot)
    }

    @Test
    fun lateResponseForReplacedTokenCannotPublishAccounts() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val oldResponse = CompletableDeferred<SourcePoolAccounts.Snapshot>()
        val oldRefresh = async { feed.refresh(online) { withContext(NonCancellable) { oldResponse.await() } } }
        runCurrent()
        feed.invalidate()
        val fresh = snapshot("fresh")
        assertTrue(feed.refresh(online) { fresh })
        oldResponse.complete(snapshot("obsolete"))
        assertFalse(oldRefresh.await())
        assertSame(fresh, feed.snapshot)
        assertTrue(feed.isCurrent(fresh))
    }

    @Test
    fun revokingAnActiveLeaseCancelsTheRequestAndAllowsFallback() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        assertTrue(feed.refresh(online) { old })
        val started = CompletableDeferred<Unit>()
        var requestCancelled = false
        val resolver = async {
            feed.withSnapshot<String>(old) { isCurrent ->
                assertTrue(isCurrent())
                started.complete(Unit)
                try { awaitCancellation() } finally { requestCancelled = true }
            } ?: "fallback"
        }
        started.await()
        feed.invalidate()
        assertEquals("fallback", resolver.await())
        assertTrue(requestCancelled)
        assertNull(feed.withSnapshot<String>(old) { error("Revoked lease was used again") })
    }

    @Test
    fun providerIgnoringCancellationCannotUseItsLeaseForAFollowup() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        assertTrue(feed.refresh(online) { old })
        val firstResponse = CompletableDeferred<Unit>()
        var followups = 0
        val result = async {
            feed.withSnapshot(old) { isCurrent ->
                withContext(NonCancellable) { firstResponse.await() }
                if (isCurrent()) followups++
                "obsolete"
            }
        }
        runCurrent()
        feed.invalidate()
        firstResponse.complete(Unit)
        assertNull(result.await())
        assertEquals(0, followups)
    }

    @Test
    fun expiryDropsCredentialsAndFailureDelaysNextAttempt() = runTest {
        var clock = 100L
        val feed = SourcePoolAccountFeed(backgroundScope) { clock }
        val expired = snapshot("expired")
        assertTrue(feed.refresh(online) { expired })
        clock += SourcePoolAccountFeed.REFRESH_TTL_MS
        assertFalse(feed.isCurrent(expired))
        assertFalse(feed.refresh(online) { null })
        assertEquals(Triple(0, 0, 0), feed.counts.value)
        clock += SourcePoolAccountFeed.RETRY_DELAY_MS - 1
        assertFalse(feed.refresh(online) { error("Premature retry") })
        clock++
        assertTrue(feed.refresh(online) { snapshot("retried") })
    }

    @Test
    fun concurrentRefreshesShareTheCallUntilTheirLastConsumerLeaves() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        var requests = 0
        var cancellations = 0
        val refresh: suspend () -> Boolean = {
            feed.refresh(online) {
                requests++
                try { awaitCancellation() } finally { cancellations++ }
            }
        }
        val first = async { refresh() }
        val second = async { refresh() }
        runCurrent()
        assertEquals(1, requests)
        first.cancelAndJoin()
        assertEquals(0, cancellations)
        second.cancelAndJoin()
        runCurrent()
        assertEquals(1, cancellations)
        assertTrue(feed.refresh(online) { snapshot("retry") })
    }

    @Test
    fun offlineGuardPreventsBothStartingAndPublishing() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        var offline = true
        assertFalse(feed.refresh({ offline }) { error("Offline request") })
        offline = false
        val response = CompletableDeferred<SourcePoolAccounts.Snapshot>()
        val pending = async { feed.refresh({ offline }) { response.await() } }
        runCurrent()
        offline = true
        response.complete(snapshot("in flight"))
        assertFalse(pending.await())
        assertTrue(feed.snapshot.deezerArls.isEmpty())
        offline = false
        assertTrue(feed.refresh({ offline }) { snapshot("online again") })
    }

    @Test
    fun oversizedAccountArraysAreRejectedForEveryProvider() {
        val oversized = List(129) { "{}" }.joinToString(",")
        for (provider in listOf("deezer", "qobuz", "tidal")) {
            val body = """{"$provider":{"accounts":[$oversized]}}"""
            assertThrows(IOException::class.java) { SourcePoolAccounts.parseFeed(body, "test") }
        }
    }

    @Test
    fun parserReadsSupportedFieldsAndSkipsUnknownOrIncompleteEntries() {
        val body = """
            {
              "unknown": [1, {"ignored": true}],
              "deezer": {"accounts": [null, {}, {"arl": "sample"}]},
              "tidal": {"accounts": [{"token": "sample", "premium": true, "extra": {"ignored": [1]}}]},
              "qobuz": {"accounts": [{"token": "incomplete"}, {"token": "sample", "appId": "id", "appSecret": "secret"}]}
            }
        """.trimIndent()
        val parsed = SourcePoolAccounts.parseFeed(body, "test")
        assertEquals(listOf("sample"), parsed.deezerArls)
        assertEquals(listOf(SourcePoolAccounts.TidalAccount("sample", null, "US", true)), parsed.tidal)
        assertEquals(listOf(SourcePoolAccounts.QobuzAccount("sample", "id", "secret", false)), parsed.qobuz)
    }
}
