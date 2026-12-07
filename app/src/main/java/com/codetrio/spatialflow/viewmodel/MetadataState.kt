package com.codetrio.spatialflow.viewmodel

import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect

/** Playback IDs stay equal while refreshed metadata objects must still reach their consumers. */
internal class MetadataSnapshot<T>(val value: T)

internal class MetadataState<T>(initial: T) {
    private val state = MutableStateFlow(MetadataSnapshot(initial))
    val snapshots: StateFlow<MetadataSnapshot<T>> = state.asStateFlow()
    var value: T
        get() = state.value.value
        set(value) {
            if (state.value.value !== value) state.value = MetadataSnapshot(value)
        }

    private val values = object : StateFlow<T> {
        override val value: T get() = this@MetadataState.value
        override val replayCache: List<T> get() = listOf(value)
        @OptIn(InternalCoroutinesApi::class)
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            state.collect { collector.emit(it.value) }
        }
    }

    fun asStateFlow(): StateFlow<T> = values
}
