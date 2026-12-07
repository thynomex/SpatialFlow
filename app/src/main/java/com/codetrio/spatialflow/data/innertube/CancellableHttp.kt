package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

internal class InnerTubeHttpException(val statusCode: Int) : IOException("HTTP $statusCode")

/** Remain suspended until the body is read, so cancelling a search also stops slow body delivery. */
internal suspend fun Call.awaitResponseText(): String = suspendCancellableCoroutine { continuation ->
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
                    Result.success(it.body.string())
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
