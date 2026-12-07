package com.codetrio.spatialflow.performance

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.library.LibraryRow
import com.codetrio.spatialflow.ui.library.prepareLibraryRows
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Measures section-row preparation and boundary lookup, not Compose rendering or networking. */
@RunWith(AndroidJUnit4::class)
class LibraryRowBenchmarkTest {
    @Test
    fun sectionRowsIncludePreparationAndIdenticalFullScroll() {
        val results = JSONArray()
        val scenarios = listOf(
            Scenario("5000 songs, one artist or date group", listOf(5_000)),
            Scenario("5000 songs, 26 alphabetical groups", List(26) { if (it < 8) 193 else 192 }),
            Scenario("250 songs, mixed section sizes", listOf(1, 2, 7, 40, 200))
        )
        val report = JSONObject()
            .put("benchmark", "library section row preparation and full scroll")
            .put("scope", "Both paths flatten the same already grouped songs inside every timed sample, then visit identical visible rows while scrolling down and up. Sorting, grouping, Compose, artwork and networking are excluded.")
            .put("build_type", "debug instrumentation")
            .put("device", Build.MODEL)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("warmup_runs_per_path", WARMUP_RUNS)
            .put("samples_per_path", SAMPLE_COUNT)
            .put("visible_rows", VISIBLE_ROWS)
            .put("scroll_step_rows", SCROLL_STEP)
            .put("scroll_directions", "down then up")
            .put("includes_preprocessing", true)
            .put("scenarios", results)

        for (scenario in scenarios) {
            val groups = songsFor(scenario.groupSizes)
            val previousRows = previousRows(groups)
            val productionRows = prepareLibraryRows(groups)
            assertEquivalent(previousRows, productionRows)
            val visits = scrollVisits(previousRows.size)
            val expected = previousWorkload(groups, visits)
            assertEquals(expected, productionWorkload(groups, visits))

            repeat(WARMUP_RUNS) {
                assertEquals(expected, previousWorkload(groups, visits))
                assertEquals(expected, productionWorkload(groups, visits))
            }

            val previousNanos = mutableListOf<Long>()
            val productionNanos = mutableListOf<Long>()
            // Alternating order avoids consistently giving either path the warmer device.
            repeat(SAMPLE_COUNT) { sample ->
                if (sample % 2 == 0) {
                    previousNanos += measure(expected) { previousWorkload(groups, visits) }
                    productionNanos += measure(expected) { productionWorkload(groups, visits) }
                } else {
                    productionNanos += measure(expected) { productionWorkload(groups, visits) }
                    previousNanos += measure(expected) { previousWorkload(groups, visits) }
                }
            }

            val previousMedian = previousNanos.sorted()[SAMPLE_COUNT / 2]
            val productionMedian = productionNanos.sorted()[SAMPLE_COUNT / 2]
            val result = JSONObject()
                .put("name", scenario.name)
                .put("songs", scenario.groupSizes.sum())
                .put("group_sizes", JSONArray(scenario.groupSizes))
                .put("rows_including_headers", previousRows.size)
                .put("row_visits_per_sample", visits.size)
                .put("song_visits_per_sample", visits.count { previousRows[it] is SongItem })
                .put("previous_raw_nanos", JSONArray(previousNanos))
                .put("production_raw_nanos", JSONArray(productionNanos))
                .put("previous_median_nanos", previousMedian)
                .put("production_median_nanos", productionMedian)
                .put("median_speedup", previousMedian.toDouble() / productionMedian)
                .put("equivalent_rows", true)
                .put("workload_checksum", expected)
            results.put(result)
            Log.i(TAG, result.toString())
            writeReport(report)
        }
    }

    private fun measure(expected: Long, workload: () -> Long): Long {
        val started = SystemClock.elapsedRealtimeNanos()
        val result = workload()
        val elapsed = SystemClock.elapsedRealtimeNanos() - started
        consumedResult = result
        assertEquals("Timed workload must preserve every row boundary", expected, result)
        return elapsed
    }

    private fun productionWorkload(groups: Map<String, List<SongItem>>, visits: IntArray): Long {
        val rows = prepareLibraryRows(groups)
        var checksum = 1L
        for (index in visits) {
            when (val row = rows[index]) {
                is LibraryRow.Header -> checksum = checksum * 31 + row.title.hashCode()
                is LibraryRow.Song -> {
                    checksum = checksum * 31 + row.song.id
                    checksum = checksum * 31 + row.localIndex
                    checksum = checksum * 31 + row.groupSize
                }
            }
        }
        return checksum
    }

    private fun previousWorkload(groups: Map<String, List<SongItem>>, visits: IntArray): Long {
        val rows = previousRows(groups)
        var checksum = 1L
        for (index in visits) {
            when (val item = rows[index]) {
                is String -> checksum = checksum * 31 + item.hashCode()
                is SongItem -> {
                    withPreviousBoundary(rows, index) { localIndex, groupSize ->
                        checksum = checksum * 31 + item.id
                        checksum = checksum * 31 + localIndex
                        checksum = checksum * 31 + groupSize
                    }
                }
            }
        }
        return checksum
    }

    private fun previousRows(groups: Map<String, List<SongItem>>): List<Any> {
        // LibraryScreen previously flattened its sections this way on each input change.
        val rows = mutableListOf<Any>()
        for ((header, songs) in groups) {
            rows.add(header)
            rows.addAll(songs)
        }
        return rows
    }

    private inline fun withPreviousBoundary(
        rows: List<Any>,
        index: Int,
        consume: (localIndex: Int, groupSize: Int) -> Unit
    ) {
        // These are the previous LibraryScreen row-composition scans.
        var sectionStartIndex = index
        for (i in index - 1 downTo 0) {
            if (rows[i] is String) {
                sectionStartIndex = i + 1
                break
            }
            if (i == 0) sectionStartIndex = 0
        }
        var count = 0
        for (i in sectionStartIndex until rows.size) {
            if (rows[i] is String) break
            count++
        }
        consume(index - sectionStartIndex, count)
    }

    private fun assertEquivalent(previous: List<Any>, production: List<LibraryRow>) {
        assertEquals(previous.size, production.size)
        previous.forEachIndexed { index, item ->
            when (item) {
                is String -> assertEquals(LibraryRow.Header(item), production[index])
                is SongItem -> {
                    val row = production[index] as LibraryRow.Song
                    assertSame(item, row.song)
                    withPreviousBoundary(previous, index) { localIndex, groupSize ->
                        assertEquals(localIndex, row.localIndex)
                        assertEquals(groupSize, row.groupSize)
                    }
                }
            }
        }
    }

    private fun scrollVisits(rowCount: Int): IntArray {
        val positions = mutableListOf<Int>()
        val tops = (0 until rowCount step SCROLL_STEP).toList()
        for (top in tops + tops.asReversed()) {
            for (index in top until minOf(top + VISIBLE_ROWS, rowCount)) {
                positions.add(index)
            }
        }
        return positions.toIntArray()
    }

    private fun songsFor(groupSizes: List<Int>): Map<String, List<SongItem>> {
        var nextId = 0L
        return linkedMapOf<String, List<SongItem>>().apply {
            groupSizes.forEachIndexed { index, count ->
                put("Group $index", List(count) {
                    val id = nextId++
                    SongItem(id, "Song $id", "Artist $index", 0, null, 180_000, 0, null)
                })
            }
        }
    }

    private fun writeReport(report: JSONObject) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val reportFile = File(context.filesDir, "performance/library-rows.json")
        check(reportFile.parentFile!!.isDirectory || reportFile.parentFile!!.mkdirs())
        reportFile.writeText(report.toString(2))
        Log.i(TAG, "Report: ${reportFile.absolutePath}")
    }

    private data class Scenario(val name: String, val groupSizes: List<Int>)
    private companion object {
        const val TAG = "LibraryRowBenchmark"
        const val WARMUP_RUNS = 3
        const val SAMPLE_COUNT = 7
        const val VISIBLE_ROWS = 12
        const val SCROLL_STEP = 6

        @Volatile
        var consumedResult = 0L
    }
}
