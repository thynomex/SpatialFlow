package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

internal class InnerTubeHttpException(val statusCode: Int) : IOException("HTTP $statusCode")

/** Remain suspended until the body is read, so cancelling a search also stops slow body delivery. */
internal suspend fun Call.awaitResponseText(maxBytes: Long? = null): String = suspendCancellableCoroutine { continuation ->
    require(maxBytes == null || maxBytes in 0L until Long.MAX_VALUE)
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use {
                    if (!continuation.isActive) return
                    if (!it.isSuccessful) throw InnerTubeHttpException(it.code)
                    val body = it.body
                    if (maxBytes != null && (body.contentLength() > maxBytes || body.source().request(maxBytes + 1))) {
                        throw IOException("HTTP response exceeds the size limit")
                    }
                    Result.success(body.string())
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
