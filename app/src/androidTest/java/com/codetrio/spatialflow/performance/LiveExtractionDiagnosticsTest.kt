package com.codetrio.spatialflow.performance

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.innertube.InnerTubeClient
import com.codetrio.spatialflow.data.innertube.InnerTubeParser
import com.codetrio.spatialflow.data.innertube.NewPipeDownloader
import com.codetrio.spatialflow.data.innertube.NewPipeStreamExtractor
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Opt-in real-source diagnostics. Reports never contain stream URLs, cookies, or signatures. */
@RunWith(AndroidJUnit4::class)
class LiveExtractionDiagnosticsTest {
    @Test fun compareExtractorAndNativePlayer(): Unit = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Set liveExtractionProbe=true to enable external-network diagnostics",
            arguments.getString("liveExtractionProbe") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        NewPipeStreamExtractor.init(context)
        val ids = arguments.getString("probeVideoIds")
            ?.split(',')?.filter { it.isNotBlank() }
            ?: listOf("dQw4w9WgXcQ", "5qap5aO4i9A", "DhSdNJ3jSAM")
        val reports = JSONArray()
        val output = File(context.filesDir, "performance/live-extraction-diagnostics.json")
        check(output.parentFile!!.isDirectory || output.parentFile!!.mkdirs())
        fun save() {
            output.writeText(JSONObject()
                .put("measuredAtEpochMs", System.currentTimeMillis())
                .put("tracks", reports).toString(2))
        }
        for (id in ids) {
            val report = JSONObject().put("videoId", id)
            reports.put(report)
            var started = SystemClock.elapsedRealtime()
            try {
                val info = NewPipeDownloader.getInstance().runExtraction(20_000L) {
                    StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
                }
                report.put("newPipeMs", SystemClock.elapsedRealtime() - started)
                    .put("newPipeAudioCount", info.audioStreams.size)
                    .put("newPipeMuxedCount", info.videoStreams.size)
                    .put("newPipeAudio", JSONArray(info.audioStreams.map { stream ->
                        JSONObject().put("itag", stream.itag).put("mimeType", stream.format?.mimeType)
                            .put("isUrl", stream.isUrl).put("deliveryMethod", stream.deliveryMethod.name)
                    }))
                    .put("newPipeMuxed", JSONArray(info.videoStreams.map { stream ->
                        JSONObject().put("itag", stream.itag).put("mimeType", stream.format?.mimeType)
                            .put("isUrl", stream.isUrl).put("deliveryMethod", stream.deliveryMethod.name)
                    }))
                    .put("newPipeErrors", JSONArray(info.errors.map(::errorReport)))
            } catch (error: Exception) {
                report.put("newPipeMs", SystemClock.elapsedRealtime() - started)
                    .put("newPipeError", errorReport(error))
            }
            save()
            started = SystemClock.elapsedRealtime()
            try {
                val response = InnerTubeClient.player(id)
                val streaming = response.getAsJsonObject("streamingData")
                val status = response.getAsJsonObject("playabilityStatus")
                report.put("nativePlayerMs", SystemClock.elapsedRealtime() - started)
                    .put("nativePlayerStatus", status?.get("status")?.asString)
                    .put("nativePlayerReason", status?.get("reason")?.asString)
                    .put("nativeAdaptiveCount", streaming?.getAsJsonArray("adaptiveFormats")?.size() ?: 0)
                    .put("nativeMuxedCount", streaming?.getAsJsonArray("formats")?.size() ?: 0)
                    .put("nativeParsedAudioCount", InnerTubeParser.parsePlayerResponse(response)?.streams?.size ?: 0)
            } catch (error: Exception) {
                report.put("nativePlayerMs", SystemClock.elapsedRealtime() - started)
                    .put("nativePlayerError", errorReport(error))
            }
            save()
            YouTubeMusic.invalidateStream(id)
            started = SystemClock.elapsedRealtime()
            try {
                val resolved = YouTubeMusic.getResolvedStream(id).getOrThrow()
                report.put("facadeResolutionMs", SystemClock.elapsedRealtime() - started)
                    .put("stableKeyAvailable", resolved.cacheKey != null)
                val address = android.net.Uri.parse(resolved.url)
                report.put("facadeItag", address.getQueryParameter("itag"))
                    .put("facadeMime", address.getQueryParameter("mime"))
                    .put("firstBytes", firstBytes(resolved.url))
            } catch (error: Exception) {
                report.put("facadeResolutionMs", SystemClock.elapsedRealtime() - started)
                    .put("facadeError", errorReport(error))
            }
            save()
        }
    }

    private fun firstBytes(url: String): JSONObject {
        val started = SystemClock.elapsedRealtime()
        val report = JSONObject()
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Range", "bytes=0-16383")
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            report.put("httpStatus", connection.responseCode).put("mimeType", connection.contentType)
            if (connection.responseCode in 200..299) {
                val bytes = ByteArray(16_384)
                var count = 0
                connection.inputStream.use { input ->
                    while (count < bytes.size) {
                        val read = input.read(bytes, count, bytes.size - count)
                        if (read < 0) break
                        count += read
                    }
                }
                report.put("bytesRead", count)
            }
        } catch (error: Exception) {
            report.put("error", errorReport(error))
        } finally {
            connection.disconnect()
        }
        return report.put("elapsedMs", SystemClock.elapsedRealtime() - started)
    }

    private fun errorReport(error: Throwable): JSONObject = JSONObject()
        .put("type", error.javaClass.simpleName)
        .put("message", error.message?.replace(Regex("https?://[^\\s]+"), "[redacted-url]")?.take(300))
}
