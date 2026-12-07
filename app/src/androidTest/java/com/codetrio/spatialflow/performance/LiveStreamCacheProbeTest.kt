package com.codetrio.spatialflow.performance

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.innertube.NewPipeStreamExtractor
import com.codetrio.spatialflow.data.innertube.ResolvedStream
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Optional live-source check. Default regression runs have no external network dependency. */
@RunWith(AndroidJUnit4::class)
class LiveStreamCacheProbeTest {
    @Test fun liveSourceKeepsConservativeCacheEligibility(): Unit = runBlocking {
        val requestedId = InstrumentationRegistry.getArguments().getString("probeVideoId")
        val query = InstrumentationRegistry.getArguments().getString("probeQuery")
        assumeTrue("Set probeVideoId or probeQuery to run this external-network check", !requestedId.isNullOrBlank() || !query.isNullOrBlank())
        val videoId = requestedId ?: YouTubeMusic.search(query!!, SearchFilter.SONGS).getOrThrow()
            .items.filterIsInstance<SearchItem.Song>().first().song.videoId
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YouTubeMusic.invalidateStream(videoId)
        val started = SystemClock.elapsedRealtimeNanos()
        val resolved = YouTubeMusic.getResolvedStream(videoId).getOrThrow()
        val elapsed = SystemClock.elapsedRealtimeNanos() - started
        val stream = NewPipeStreamExtractor.getPlayerResult(videoId)?.streams?.firstOrNull()
        val address = android.net.Uri.parse(resolved.url)
        val report = JSONObject()
            .put("videoId", videoId)
            .put("measuredAtEpochMs", System.currentTimeMillis())
            .put("coldResolutionMs", elapsed / 1_000_000.0)
            .put("stableKeyAvailable", resolved.cacheKey != null)
            .put("itag", stream?.itag)
            .put("codec", stream?.codec)
            .put("mimeType", stream?.mimeType)
            .put("contentLength", stream?.contentLength)
            .put("lastModified", stream?.lastModified)
            .put("isProgressive", stream?.isProgressive)
            .put("urlQueryKeys", org.json.JSONArray(address.queryParameterNames.toList()))
            .put("urlItag", address.getQueryParameter("itag"))
            .put("urlClen", address.getQueryParameter("clen"))
            .put("urlLmt", address.getQueryParameter("lmt"))
            .put("urlMime", address.getQueryParameter("mime"))
        val output = File(context.filesDir, "performance/live-stream-probe.json")
        check(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs())
        output.writeText(report.toString(2))
        assertTrue(resolved.url.startsWith("https://"))
        if (stream != null) {
            assertEquals(ResolvedStream.from(videoId, stream).cacheKey, resolved.cacheKey)
        } else {
            assertNull("Video fallback must keep its URL identity", resolved.cacheKey)
        }
    }
}
