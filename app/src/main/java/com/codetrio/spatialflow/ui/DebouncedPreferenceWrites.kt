package com.codetrio.spatialflow.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Slider values update UI immediately; preferences receive the final values together. */
internal class DebouncedPreferenceWrites(
    private val scope: CoroutineScope,
    private val delayMillis: Long = 250L,
    private val commit: (Map<String, Number>) -> Unit
) {
    private val pending = LinkedHashMap<String, Number>()
    private var scheduled: Job? = null

    fun set(key: String, value: Number) {
        pending[key] = value
        scheduled?.cancel()
        scheduled = scope.launch { delay(delayMillis); flush() }
    }

    fun flush() {
        scheduled?.cancel()
        scheduled = null
        if (pending.isEmpty()) return
        val values = pending.toMap()
        pending.clear()
        commit(values)
    }

    fun discard() {
        scheduled?.cancel()
        scheduled = null
        pending.clear()
    }
}
