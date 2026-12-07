package com.codetrio.spatialflow.data.lyrics

import com.codetrio.spatialflow.data.lyrics.providers.LrcLibProvider
import com.codetrio.spatialflow.data.lyrics.providers.paxsenix.PaxsenixAppleMusicProvider
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.io.InterruptedIOException
import java.lang.reflect.Proxy

class ProviderRegressionTest {
    @Test fun appleMusicMatchesMillisecondDurationsBelowAndAboveSixMinutes() {
        for (durationMs in listOf(90_000L, 180_000L, 359_999L, 360_001L, 600_000L)) {
            var requestedId: String? = null
            val api = Proxy.newProxyInstance(PaxsenixApi::class.java.classLoader, arrayOf(PaxsenixApi::class.java)) { _, method, args ->
                when (method.name) {
                    "searchAppleMusic" -> call<JsonElement> {
                        Response.success(JsonParser.parseString("""{"results":{"songs":{"data":[{"id":"wrong","attributes":{"name":"Title","artistName":"Artist","durationInMillis":9999999}},{"id":"correct","attributes":{"name":"Title","artistName":"Artist","durationInMillis":DURATION}}]}}}""".replace("DURATION", durationMs.toString())))
                    }
                    "getAppleMusicLyrics" -> {
                        requestedId = args!![0] as String
                        call<ResponseBody> { Response.success("".toResponseBody()) }
                    }
                    else -> error("Unexpected request " + method.name)
                }
            } as PaxsenixApi
            PaxsenixAppleMusicProvider(api) { "test-token-not-a-credential" }.search(TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = durationMs))
            assertEquals("Duration $durationMs was rescaled", "correct", requestedId)
        }
        assertEquals(0, PaxsenixAppleMusicProvider.durationMatchScore(0, 180_000))
        assertEquals(10, PaxsenixAppleMusicProvider.durationMatchScore(180_000, 182_999))
        assertEquals(5, PaxsenixAppleMusicProvider.durationMatchScore(180_000, 183_000))
        assertEquals(0, PaxsenixAppleMusicProvider.durationMatchScore(180_000, 190_000))
    }

    @Test fun lrclibInstrumentalDirectMatchStopsBeforeFuzzyPasses() {
        var directCalls = 0
        val api = object : LrcLibApi {
            override fun getLyrics(trackName: String, artistName: String, albumName: String?, duration: Float?): Call<LrcLibResponse> = call {
                directCalls++
                Response.success(LrcLibResponse(1, "Title", "Artist", null, 180f, true, null, null))
            }
            override fun searchLyrics(query: String): Call<List<LrcLibResponse>> = error("Instrumental started a fuzzy pass")
        }
        val result = LrcLibProvider(api).search(TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = 180_000))
        assertTrue(result!!.isInstrumental)
        assertEquals(1, directCalls)
    }

    @Test fun lrclibDoesNotSwallowAnInterruptedIoCallOrStartAnotherPass() {
        var calls = 0
        val api = object : LrcLibApi {
            override fun getLyrics(trackName: String, artistName: String, albumName: String?, duration: Float?): Call<LrcLibResponse> = call {
                calls++
                throw InterruptedIOException("Cancelled body read")
            }
            override fun searchLyrics(query: String): Call<List<LrcLibResponse>> = error("Interrupted request started a fuzzy pass")
        }
        try {
            assertThrows(InterruptedException::class.java) { LrcLibProvider(api).search(TrackMetadata()) }
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals(1, calls)
        } finally { Thread.interrupted() }
    }

    @Test fun lrclibChecksTheInterruptFlagBeforeItsDurationlessRetry() {
        var calls = 0
        val api = object : LrcLibApi {
            override fun getLyrics(trackName: String, artistName: String, albumName: String?, duration: Float?): Call<LrcLibResponse> = call {
                calls++
                Thread.currentThread().interrupt()
                Response.success<LrcLibResponse>(null)
            }
            override fun searchLyrics(query: String): Call<List<LrcLibResponse>> = error("Interrupted request started a fuzzy pass")
        }
        try {
            assertThrows(InterruptedException::class.java) { LrcLibProvider(api).search(TrackMetadata()) }
            assertEquals(1, calls)
        } finally { Thread.interrupted() }
    }

    private fun <T> call(execute: () -> Response<T>): Call<T> = object : Call<T> {
        override fun execute() = execute.invoke()
        override fun enqueue(callback: Callback<T>) = error("Unexpected asynchronous call")
        override fun isExecuted() = false
        override fun cancel() = Unit
        override fun isCanceled() = false
        override fun clone(): Call<T> = call(execute)
        override fun request(): Request = Request.Builder().url("https://example.test/").build()
        override fun timeout() = Timeout.NONE
    }
}
