package com.codetrio.spatialflow.data.sourcepool

import com.codetrio.spatialflow.data.innertube.StreamRequestCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job

internal class SourcePoolAccountFeed(scope: CoroutineScope, private val now: () -> Long) {
    private class Result(val snapshot: SourcePoolAccounts.Snapshot?, val expiresAt: Long)

    private val requests = StreamRequestCache<Long, Result>(scope, 1, { result, _ -> result.expiresAt }, now)
    private val empty = SourcePoolAccounts.Snapshot()
    private val activeLeases = mutableSetOf<Job>()
    private val mutableCounts = MutableStateFlow(empty.counts)
    val counts = mutableCounts.asStateFlow()
    private var generation = 0L

    val snapshot: SourcePoolAccounts.Snapshot
        @Synchronized get() = currentSnapshot() ?: empty

    @Synchronized
    fun isCurrent(snapshot: SourcePoolAccounts.Snapshot): Boolean = snapshot === currentSnapshot()

    suspend fun <T> withSnapshot(snapshot: SourcePoolAccounts.Snapshot, block: suspend (() -> Boolean) -> T?): T? {
        try {
            return coroutineScope {
                val operation = coroutineContext.job
                synchronized(this@SourcePoolAccountFeed) {
                    if (currentSnapshot() !== snapshot) return@coroutineScope null
                    activeLeases.add(operation)
                }
                try {
                    block { isCurrent(snapshot) }?.takeIf { isCurrent(snapshot) }
                } finally {
                    synchronized(this@SourcePoolAccountFeed) { activeLeases.remove(operation) }
                }
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (isCurrent(snapshot)) throw cancelled
            return null
        }
    }

    fun invalidate() {
        val leases: List<Job>
        val previous = synchronized(this) {
            val previous = generation
            generation++
            leases = activeLeases.toList()
            activeLeases.clear()
            mutableCounts.value = empty.counts
            previous
        }
        leases.forEach { it.cancel() }
        requests.invalidateMatching { it == previous }
    }

    suspend fun refresh(offline: () -> Boolean, load: suspend () -> SourcePoolAccounts.Snapshot?): Boolean {
        val requested = synchronized(this) {
            mutableCounts.value = currentSnapshot()?.counts ?: empty.counts
            generation
        }
        if (offline()) return false
        val result = requests.get(requested) {
            if (offline() || synchronized(this) { generation != requested }) return@get null
            val accounts = load()
            if (offline() || synchronized(this) { generation != requested }) return@get null
            Result(accounts, now() + if (accounts == null) RETRY_DELAY_MS else REFRESH_TTL_MS)
        }
        return synchronized(this) {
            if (generation != requested || offline()) return@synchronized false
            val current = currentSnapshot()
            mutableCounts.value = current?.counts ?: empty.counts
            current != null && current === result?.snapshot
        }
    }

    private fun currentSnapshot(): SourcePoolAccounts.Snapshot? =
        requests.peekForOfflineCopy(generation)?.takeIf { it.expiresAt > now() }?.snapshot

    companion object {
        const val REFRESH_TTL_MS = 30 * 60_000L
        const val RETRY_DELAY_MS = 60_000L
    }
}
