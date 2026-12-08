package com.codetrio.spatialflow.ui.canvas

import com.codetrio.spatialflow.service.dsp.MemoryPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

class CanvasTransitionStyleTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun expiredPositiveMetadataCanFindOfflineBytesUntilTheCanvasCacheIsCleared() = kotlinx.coroutines.runBlocking {
        var now = 1_000_000L
        val online = CanvasBackdropRepository(directory.root) { now }
        val url = "https://cdn.example.com/header.m3u8"
        online.store("album|a|artist", url)
        now += 2 * 24L * 60 * 60 * 1000
        val reloaded = CanvasBackdropRepository(directory.root) { now }
        assertNull(reloaded.get("album|a|artist"))
        assertEquals(url, reloaded.offline("album|a|artist"))
        reloaded.clear()
        assertNull(reloaded.offline("album|a|artist"))
    }

    @Test fun detailMatchesRequireCorrectEntityCreator() {
        val album = CanvasDetail(CanvasEntity.ALBUM, "mpre1", "Études, Vol. 1", "One Artist")
        assertTrue(album.accepts("Études Vol. 1", "One Artist"))
        assertFalse(album.accepts("Études Vol. 1", "Another Artist"))
        val playlist = CanvasDetail(CanvasEntity.PLAYLIST, "yt1", "New Music", "")
        assertFalse(playlist.accepts("New Music", ""))
        assertTrue(CanvasDetail(CanvasEntity.ARTIST, "artist1", "One Artist", "").accepts("One Artist", ""))
    }

    @Test fun transitionPreferencesRoundTripAndUnknownValuesFallback() {
        val preferences = MemoryPreferences()
        for (style in CanvasTransitionStyle.entries) { style.persist(preferences.api); assertEquals(style, CanvasTransitionStyle.load(preferences.api)) }
        assertEquals(CanvasTransitionStyle.CROSSFADE, CanvasTransitionStyle.fromPreference("unknown"))
        assertEquals(CanvasTransitionStyle.CROSSFADE, CanvasTransitionStyle.fromPreference(null))
        preferences.values[CanvasTransitionStyle.PREFERENCE_KEY] = 12f
        assertEquals(CanvasTransitionStyle.CROSSFADE, CanvasTransitionStyle.load(preferences.api))
    }

    @Test fun everyTransitionHasExactEndpointsFiniteStateAndComplementaryOpacity() {
        for (style in CanvasTransitionStyle.entries) {
            assertEquals(0f, CanvasTransition.alpha(style, 0f, true), 0f)
            assertEquals(1f, CanvasTransition.alpha(style, 1f, true), 0f)
            assertEquals(1f, CanvasTransition.alpha(style, 0f, false), 0f)
            assertEquals(0f, CanvasTransition.alpha(style, 1f, false), 0f)
            assertEquals(0f, CanvasTransition.translation(style, 1f, true), 0f)
            assertEquals(0f, CanvasTransition.rotation(style, 1f, true), 0f)
            for (frame in 0..100) {
                val progress = frame / 100f
                assertEquals(1f, CanvasTransition.alpha(style, progress, true) + CanvasTransition.alpha(style, progress, false), 1e-6f)
                assertTrue(CanvasTransition.scale(style, progress) in 0.9f..1f)
                for (incoming in listOf(false, true)) {
                    assertTrue(CanvasTransition.translation(style, progress, incoming).isFinite())
                    assertTrue(CanvasTransition.rotation(style, progress, incoming).isFinite())
                }
            }
        }
        assertEquals(1f, CanvasTransition.progress(Float.NaN), 0f)
        assertEquals(0f, CanvasTransition.progress(-1f), 0f)
        assertEquals(1f, CanvasTransition.progress(2f), 0f)
    }

    @Test fun animationRequiresVisibilityPlaybackAndForegroundTogether() {
        for (visible in listOf(false, true)) for (playing in listOf(false, true)) for (foreground in listOf(false, true)) {
            assertEquals(visible && playing && foreground, CanvasTransition.shouldAnimate(visible, playing, foreground))
        }
    }

    @Test fun metadataPersistsExpiresAndNeedsNoProxy() = runBlocking {
        var now = 1000L
        val repository = CanvasBackdropRepository(directory.root) { now }
        assertNull(repository.get("missing"))
        repository.store("track", "https://cdn.example.com/canvas.mp4")
        assertEquals("https://cdn.example.com/canvas.mp4", repository.get("track")?.canvasUrl)
        val reloaded = CanvasBackdropRepository(directory.root) { now }
        assertEquals(repository.get("track"), reloaded.get("track"))
        now += 25 * 60 * 60 * 1000L
        assertNull(reloaded.get("track"))
    }

    @Test fun optionalCanvasNegativeCacheAndDiskBoundRemainSmall() = runBlocking {
        val repository = CanvasBackdropRepository(directory.root)
        repository.store("none", null)
        assertNotNull(repository.get("none"))
        assertNull(repository.get("none")?.canvasUrl)
        repeat(110) { repository.store("track-$it", "https://cdn.example.com/$it.mp4") }
        val files = directory.root.resolve("canvas-metadata-v1").listFiles()!!
        assertTrue(files.size <= CanvasBackdropRepository.DISK_ENTRIES)
        assertTrue(files.sumOf { it.length() } < 96 * 8192)
    }

    @Test fun unsafeUrlsAndPrivateAddressesAreRejectedWithoutNetworkCalls() = runBlocking {
        for (url in listOf("http://example.com/video", "file:///etc/passwd", "https://user:password@example.com/a", "https://example.com:8443/a", "https://127.0.0.1/a", "https://10.0.0.1/a", "https://192.168.0.1/a", "https://100.64.0.1/a", "https://[::1]/a", "https://[fc00::1]/a", "https://localhost/a", "https://host.local/a")) {
            assertNull(url, CanvasNetworkPolicy.url(url))
        }
        assertNotNull(CanvasNetworkPolicy.url("https://cdn.example.com/video.mp4"))
        assertTrue(CanvasNetworkPolicy.publicAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(CanvasNetworkPolicy.publicAddress(InetAddress.getByName("169.254.169.254")))
        val repository = CanvasBackdropRepository(directory.root)
        assertNull(repository.get("track", "http://localhost/metadata"))
        repository.store("track", "https://10.0.0.1/video")
        assertNull(repository.get("track")?.canvasUrl)
    }

    @Test fun corruptAndOversizedDiskEntriesFallBackWithoutThrowing() = runBlocking {
        val repository = CanvasBackdropRepository(directory.root)
        repository.store("track", "https://cdn.example.com/video.mp4")
        val file = directory.root.resolve("canvas-metadata-v1").listFiles()!!.single()
        file.writeBytes(ByteArray(10000))
        assertNull(CanvasBackdropRepository(directory.root).get("track"))
        file.writeBytes(byteArrayOf(0, 1))
        assertNull(CanvasBackdropRepository(directory.root).get("track"))
    }

    @Test fun metadataParserRejectsDeepDuplicateOversizedAndTrailingContent() {
        assertEquals("https://cdn.example.com/video.mp4", CanvasNetworkPolicy.parseMetadata("""{"canvasUrl":"https://cdn.example.com/video.mp4","provider":"optional"}"""))
        assertNull(CanvasNetworkPolicy.parseMetadata("""{"canvasUrl":null}"""))
        assertNull(CanvasNetworkPolicy.parseMetadata("""{"canvasUrl":"https://127.0.0.1/private"}"""))
        for (payload in listOf("""{"nested":{}}""", """{"nested":[]}""", """{"canvasUrl":123}""", """{"canvasUrl":null,"canvasUrl":null}""", "{}{}", " ".repeat(16385), "[".repeat(10000))) {
            try { CanvasNetworkPolicy.parseMetadata(payload); fail("Accepted invalid payload") } catch (_: java.io.IOException) { }
        }
    }
}
