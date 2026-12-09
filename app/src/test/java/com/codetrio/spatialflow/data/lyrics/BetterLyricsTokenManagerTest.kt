package com.codetrio.spatialflow.data.lyrics

import com.codetrio.spatialflow.data.lyrics.security.BetterLyricsTokenManager
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BetterLyricsTokenManagerTest {
    private fun jwt(expiry: Long) = "e30." + """{"exp":$expiry}""".encodeUtf8().base64Url() + ".signature"

    @Test fun exchangePerformsHttpOffCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        var httpThread: Thread? = null
        lateinit var request: Request
        val issued = jwt(System.currentTimeMillis() / 1000 + 600)
        val calls = OkHttpClient.Builder().addInterceptor { chain ->
            httpThread = Thread.currentThread()
            request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"jwt":"$issued"}""".toResponseBody()).build()
        }.build()

        assertEquals(issued, BetterLyricsTokenManager.exchange("user-proof", calls))
        assertNotSame(caller, httpThread)
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertEquals("POST", request.method)
        assertEquals("/verify-turnstile", request.url.encodedPath)
        assertEquals("user-proof", JsonParser.parseString(body).asJsonObject["token"].asString)
    }

    @Test fun expiredJwtIsRejectedWhileExistingOpaqueTokensStillWork() {
        assertTrue(BetterLyricsTokenManager.isUsable("manual-token", 100))
        assertFalse(BetterLyricsTokenManager.isCurrentJwt("manual-token", 100))
        assertFalse(BetterLyricsTokenManager.isUsable(jwt(100), 100))
        assertTrue(BetterLyricsTokenManager.isCurrentJwt(jwt(101), 100))
    }
}
