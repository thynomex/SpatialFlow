package com.codetrio.spatialflow.data.sourcepool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressiveStreamUrlTest {
    @Test fun acceptsDirectHttpsMediaAndPreservesSignedQueryParameters() {
        val media = "https://cdn.example/track.flac?k=A%2BB&sig=two%2Fthree"
        assertEquals(media, progressiveHttpsUrl(media)?.toString())
    }

    @Test fun rejectsInvalidTransportsCredentialsAndManifests() {
        for (value in listOf(null, "file:///sdcard/audio", "http://cdn.example/audio", "https://localhost/audio",
            "https://user:pass@cdn.example/audio", "https://cdn.example/list.M3U8?sig=1", "https://cdn.example/list.mpd",
            "deezer://cdn.example/track")) {
            assertNull(value, progressiveHttpsUrl(value))
        }
    }
}
