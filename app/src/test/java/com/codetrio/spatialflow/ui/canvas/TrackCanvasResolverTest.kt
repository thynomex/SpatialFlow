package com.codetrio.spatialflow.ui.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackCanvasResolverTest {
    private fun response(url: String): ByteArray {
        val data = url.toByteArray()
        val entity = byteArrayOf(18, data.size.toByte()) + data
        return byteArrayOf(10, entity.size.toByte()) + entity
    }

    @Test fun acceptsCanvasUrlAndSkipsUnknownFields() {
        val url = "https://canvaz.scdn.co/example.mp4"
        assertEquals(url, TrackCanvasResolver.canvasFromProto(byteArrayOf(16, 1) + response(url)))
    }

    @Test fun discardsIncompleteOrNonVideoEntries() {
        assertNull(TrackCanvasResolver.canvasFromProto(byteArrayOf(10, 99, 18, 1)))
        assertNull(TrackCanvasResolver.canvasFromProto(response("https://example.com/cover.jpg")))
        assertNull(TrackCanvasResolver.canvasFromProto(response("http://example.com/media.mp4")))
    }
}
