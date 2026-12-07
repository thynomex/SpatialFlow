package com.codetrio.spatialflow.data.innertube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.codetrio.spatialflow.data.innertube.InnerTubeClient.ClientType
import org.junit.Assert.*
import org.junit.Test

class InnerTubePlayerFallbackTest {
    private fun response(formats: String, status: String = "OK"): JsonObject = JsonParser.parseString(
        """{"playabilityStatus":{"status":"$status"},"streamingData":$formats}"""
    ).asJsonObject

    @Test fun emptyArraysDoNotSuppressTheNextNativeClient() {
        assertFalse(InnerTubeClient.isPlayerResponseValid(response("""{"adaptiveFormats":[],"formats":[]}""")))
    }

    @Test fun muxedOnlyAndroidResponseDoesNotSuppressIosAudio() {
        assertFalse(InnerTubeClient.isPlayerResponseValid(response(
            """{"formats":[{"mimeType":"video/mp4","url":"https://example.com/video"}]}"""
        )))
    }

    @Test fun audioWithoutAnyUrlOrCipherDoesNotSuppressFallback() {
        assertFalse(InnerTubeClient.isPlayerResponseValid(response(
            """{"adaptiveFormats":[{"mimeType":"audio/mp4","url":""}]}"""
        )))
    }

    @Test fun usableAudioCompletesNativeFallback() {
        assertTrue(InnerTubeClient.isPlayerResponseValid(response(
            """{"adaptiveFormats":[{"mimeType":"audio/mp4","url":"https://example.com/audio"}]}"""
        )))
    }

    @Test fun nonPlayableStatusCannotBeAcceptedBecauseFormatsExist() {
        assertFalse(InnerTubeClient.isPlayerResponseValid(response(
            """{"adaptiveFormats":[{"mimeType":"audio/mp4","url":"https://example.com/audio"}]}""",
            status = "UNPLAYABLE"
        )))
    }

    @Test fun youtubeMobilePlayerHeadersMatchHostAndOmitWebAccountCookies() {
        val previousCookie = InnerTubeClient.cookie
        val previousVisitor = InnerTubeClient.visitorData
        try {
            InnerTubeClient.cookie = "SAPISID=test-session"
            for (client in listOf(ClientType.ANDROID, ClientType.IOS)) {
                val headers = InnerTubeClient.buildHeaders(client, isYoutube = true)
                assertEquals("https://www.youtube.com", headers["Origin"])
                assertEquals("https://www.youtube.com/", headers["Referer"])
                assertFalse(headers.containsKey("Cookie"))
                assertFalse(headers.containsKey("Authorization"))
            }
        } finally {
            InnerTubeClient.cookie = previousCookie
            InnerTubeClient.visitorData = previousVisitor
        }
    }
}
