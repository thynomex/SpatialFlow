package com.codetrio.spatialflow.data.innertube

/** A CDN failure must try another extraction route rather than repeatedly returning native URLs. */
internal class NativePlayerRetryPolicy(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val retryAfterMs: Long = 60_000L,
    private val maxEntries: Int = 200
) {
    private val rejectedUntil = LinkedHashMap<String, Long>()

    init {
        require(retryAfterMs > 0 && maxEntries > 0)
    }

    @Synchronized fun invalidate(videoId: String) {
        rejectedUntil.remove(videoId)
        rejectedUntil[videoId] = now() + retryAfterMs
        while (rejectedUntil.size > maxEntries) rejectedUntil.remove(rejectedUntil.keys.first())
    }

    @Synchronized fun shouldTryNative(videoId: String): Boolean {
        val deadline = rejectedUntil[videoId] ?: return true
        if (deadline > now()) return false
        rejectedUntil.remove(videoId)
        return true
    }

    @Synchronized fun clear() = rejectedUntil.clear()
}
