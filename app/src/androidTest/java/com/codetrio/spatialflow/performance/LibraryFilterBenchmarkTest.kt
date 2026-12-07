package com.codetrio.spatialflow.performance

import android.os.Build
import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.library.LibraryRow
import com.codetrio.spatialflow.ui.library.LibrarySnapshot
import com.codetrio.spatialflow.ui.library.SortOrder
import com.codetrio.spatialflow.ui.library.prepareLibraryIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** After-only diagnosis of the bounded main-thread filter; this does not measure screen latency. */
@RunWith(AndroidJUnit4::class)
class LibraryFilterBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun uncachedExactTitleFilterAcrossAllOrders(): Unit = runBlocking {
        assertTrue("This diagnostic only supports the after build",
            InstrumentationRegistry.getArguments().getString("libraryPhase") != "before")
        val measurements = JSONArray()
        val report = JSONObject()
            .put("phase", "after")
            .put("diagnostic_only", true)
            .put("benchmark_times_gateable", false)
            .put("scope", "Fresh production library indexes, the same 5000-song run0 metadata as LibraryScreenBenchmarkTest, one uncached exact-title filter on main with the production 3ms budget. No Compose, input dispatch, artwork, rendering or network.")
            .put("cold_sample_note", "No filter warmup is performed. The first measured invocation is retained; indexing and application startup may already have loaded shared classes. Later samples reuse loaded code but always use fresh indexes and uncached queries.")
            .put("background_comparison", "A second fresh index per sample measures uncached prepare on Dispatchers.Default without a main-thread time budget. These timings are diagnostic, not a UI speedup comparison.")
            .put("device", Build.MODEL)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("songs", SONG_COUNT)
            .put("query", QUERY)
            .put("budget_nanos", MAIN_BUDGET_NANOS)
            .put("samples_per_order", SAMPLE_COUNT)
            .put("warmup_runs", 0)
            .put("completed", false)
            .put("measurements", measurements)
        val output = File(instrumentation.targetContext.filesDir, "performance/library-filter.json")
        output.parentFile?.mkdirs()
        fun save() = output.writeText(report.toString(2))
        save()
        try {
            repeat(SAMPLE_COUNT) { sample ->
                for (order in SortOrder.entries) {
                    val now = System.currentTimeMillis() / 1000
                    val songs = songsForRunZero(now)
                    val index = withContext(Dispatchers.Default) { prepareLibraryIndex(songs, now) }
                    assertNull("Every main measurement must start with an uncached query",
                        index.cachedSnapshot(order, QUERY, now))
                    var synchronousResult: LibrarySnapshot? = null
                    var elapsedNanos = 0L
                    var mainCpuNanos = 0L
                    onMain {
                        val cpuStarted = Debug.threadCpuTimeNanos()
                        val started = System.nanoTime()
                        synchronousResult = index.filterCachedSnapshot(order, QUERY, now, MAIN_BUDGET_NANOS)
                        elapsedNanos = System.nanoTime() - started
                        mainCpuNanos = Debug.threadCpuTimeNanos() - cpuStarted
                    }
                    var fallbackNanos = 0L
                    val snapshot = synchronousResult ?: withContext(Dispatchers.Default) {
                        val started = System.nanoTime()
                        index.prepare(order, QUERY, now).also { fallbackNanos = System.nanoTime() - started }
                    }
                    verifyResult(songs, order, snapshot)
                    val secondIndex = withContext(Dispatchers.Default) { prepareLibraryIndex(songs, now) }
                    assertNull(secondIndex.cachedSnapshot(order, QUERY, now))
                    var backgroundNanos = 0L
                    val backgroundSnapshot = withContext(Dispatchers.Default) {
                        val started = System.nanoTime()
                        secondIndex.prepare(order, QUERY, now).also { backgroundNanos = System.nanoTime() - started }
                    }
                    verifyResult(songs, order, backgroundSnapshot)
                    measurements.put(JSONObject()
                        .put("sort_order", order.name)
                        .put("sample", sample)
                        .put("first_filter_invocation", measurements.length() == 0)
                        .put("first_sample_for_order", sample == 0)
                        .put("elapsed_nanos", elapsedNanos)
                        .put("main_cpu_nanos", mainCpuNanos)
                        .put("synchronous_result", synchronousResult != null)
                        .put("fallback_prepare_nanos", if (synchronousResult == null) fallbackNanos else JSONObject.NULL)
                        .put("background_uncached_prepare_nanos", backgroundNanos)
                        .put("queue_ids", JSONArray(snapshot.filteredSongs.map { it.id }))
                        .put("headers", JSONArray(snapshot.rows.mapNotNull { (it.row as? LibraryRow.Header)?.title }))
                        .put("row_count", snapshot.rows.size)
                        .put("queue_and_headers_correct", true)
                        .put("background_queue_and_headers_correct", true))
                    save()
                }
            }
            report.put("completed", true)
        } catch (failure: Throwable) {
            report.put("failure", "${failure.javaClass.name}: ${failure.message}")
            throw failure
        } finally {
            save()
        }
    }

    private fun verifyResult(songs: List<SongItem>, order: SortOrder, snapshot: LibrarySnapshot) {
        val expected = songs.single { it.title.contains(QUERY, ignoreCase = true) }
        assertTrue(snapshot.matches(songs, order, QUERY))
        assertEquals(1, snapshot.filteredSongs.size)
        assertSame(expected, snapshot.filteredSongs.single())
        assertEquals(2, snapshot.rows.size)
        val expectedHeader = when (order) {
            SortOrder.A_Z -> "Z"
            SortOrder.ARTIST -> "Artist 086"
            SortOrder.DURATION -> "2-4 min"
            SortOrder.DATE_ADDED -> "Older"
        }
        assertEquals(expectedHeader, (snapshot.rows[0].row as LibraryRow.Header).title)
        assertEquals("header", snapshot.rows.contentTypeAt(0))
        val row = snapshot.rows[1].row as LibraryRow.Song
        assertSame(expected, row.song)
        assertEquals(0, row.localIndex)
        assertEquals(1, row.groupSize)
        assertEquals(expected.id, snapshot.rows.keyAt(1))
        assertEquals("song", snapshot.rows.contentTypeAt(1))
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    /** Keep the permutation and metadata identical to LibraryScreenBenchmarkTest.songsFor(0). */
    private fun songsForRunZero(now: Long): List<SongItem> = List(SONG_COUNT) { index ->
        val number = (index * 7919 + 3871) % SONG_COUNT
        SongItem(
            id = number.toLong(),
            title = "${'A' + number % 26} Track ${number.toString().padStart(5, '0')} run0",
            artist = "Artist ${(if (number == 0) 0 else (number * 17) % 102 + 1).toString().padStart(3, '0')}",
            albumId = 0, path = null,
            duration = if (number == 0) 1_000_000L else 60_000L + (number * 13 % 900) * 1000,
            dateAdded = now - (number * 11 % 1000) * 86400L - number, data = null
        )
    }

    private companion object {
        const val SONG_COUNT = 5_000
        const val SAMPLE_COUNT = 5
        const val MAIN_BUDGET_NANOS = 3_000_000L
        const val QUERY = "Z Track 04991"
    }
}
