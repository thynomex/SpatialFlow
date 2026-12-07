package com.codetrio.spatialflow.util

import com.codetrio.spatialflow.data.innertube.InnerTubeHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.File
import java.io.IOException

/** Cancellation owns the call until the entire file has been copied, including blocking reads. */
internal suspend fun Call.awaitAudioDownload(
    target: File,
    expectedBytes: Long?,
    onProgress: (Int) -> Unit = {}
): Long = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel(); target.delete() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            target.delete()
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            var copied = false
            val result = try {
                val count = response.use {
                    if (!continuation.isActive) return
                    if (it.code != 200) throw InnerTubeHttpException(it.code)
                    val body = it.body
                    val length = expectedBytes?.takeIf { size -> size > 0 } ?: body.contentLength()
                    body.byteStream().use { input ->
                        target.outputStream().use { output ->
                            DownloadTransfer.copy(input, output, length, {
                                if (!continuation.isActive) throw CancellationException("Download cancelled")
                            }, onProgress)
                        }
                    }
                }
                copied = true
                Result.success(count)
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                if (!copied || !continuation.isActive) target.delete()
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
