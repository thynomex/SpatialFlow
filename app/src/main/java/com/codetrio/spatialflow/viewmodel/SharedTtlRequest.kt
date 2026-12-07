package com.codetrio.spatialflow.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** A cancelled waiter does not cancel a request shared by other tabs. */
internal class SharedTtlRequest<T : Any>(
    private val scope: CoroutineScope,
    private val ttlMillis: Long = 5 * 60_000L,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val cacheable: (T) -> Boolean = { true }
) {
    private val lock = Any()
    private var cached: T? = null
    private var completedAt = 0L
    private var inFlight: Deferred<T>? = null
    private var revision = 0L

    suspend fun load(force: Boolean = false, fetch: suspend () -> T): T {
        val request = synchronized(lock) {
            inFlight?.let { return@synchronized it }
            val age = clockMillis() - completedAt
            cached?.takeIf { !force && age >= 0 && age < ttlMillis }?.let {
                return@synchronized CompletableDeferred(it)
            }
            val generation = revision
            val pending = scope.async(start = CoroutineStart.LAZY) {
                fetch().also { result ->
                    synchronized(lock) {
                        if (generation == revision && cacheable(result)) {
                            cached = result
                            completedAt = clockMillis()
                        }
                    }
                }
            }
            inFlight = pending
            pending.invokeOnCompletion {
                synchronized(lock) { if (inFlight === pending) inFlight = null }
            }
            pending
        }
        request.start()
        return request.await()
    }

    fun invalidate() = synchronized(lock) {
        revision++
        cached = null
        inFlight?.cancel()
        inFlight = null
    }
}
