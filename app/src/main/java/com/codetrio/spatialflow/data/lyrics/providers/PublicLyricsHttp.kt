package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal object PublicLyricsHttp {
    fun get(url: okhttp3.HttpUrl): String? {
        return execute(Request.Builder().url(url).header("Accept", "application/json, text/plain, application/ttml+xml").build())
    }

    fun execute(request: Request): String? {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Cancelled lyrics request")
        val call = SharedHttpClients.api.newCall(request)
        call.timeout().timeout(4, TimeUnit.SECONDS)
        val complete = CountDownLatch(1)
        var result: String? = null
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) { complete.countDown() }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) return
                        val body = it.body
                        if (body.contentLength() > 1_048_576) return
                        val source = body.source()
                        if (source.request(1_048_577L)) return
                        result = source.readUtf8()
                    }
                } catch (_: IOException) { result = null } finally { complete.countDown() }
            }
        })
        try { complete.await() } catch (error: InterruptedException) {
            call.cancel()
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Cancelled lyrics request")
        }
        return result
    }
}
