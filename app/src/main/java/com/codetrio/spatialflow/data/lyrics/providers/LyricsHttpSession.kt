package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import okhttp3.Call
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal class LyricsHttpSession : Call.Factory {
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    override fun newCall(request: Request): Call = SharedHttpClients.api.newCall(request).also {
        it.timeout().timeout(4, TimeUnit.SECONDS)
        if (Thread.currentThread().isInterrupted) it.cancel() else calls.add(it)
    }
    fun cancelAll() { calls.forEach { it.cancel() }; calls.clear() }
}

