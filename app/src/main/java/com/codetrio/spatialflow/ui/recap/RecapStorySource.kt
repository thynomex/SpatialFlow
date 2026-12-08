package com.codetrio.spatialflow.ui.recap

import com.codetrio.spatialflow.data.db.HistoryArtistCount
import com.codetrio.spatialflow.data.db.HistorySongCount
import com.codetrio.spatialflow.data.db.HistoryTotals
import com.codetrio.spatialflow.data.db.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import java.util.TimeZone

class RecapStorySource(private val database: MusicDatabase) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(period: RecapPeriod, nowMs: Long = System.currentTimeMillis(), timeZone: TimeZone = TimeZone.getDefault()): Flow<List<RecapStorySlide>> =
        database.invalidationTracker.createFlow("history_events", emitInitialState = true).mapLatest {
            withContext(Dispatchers.IO) {
                RecapStoryModel.build(load(period, nowMs, timeZone), period)
            }
        }

    private suspend fun load(period: RecapPeriod, nowMs: Long, timeZone: TimeZone): RecapAggregates {
        val where = if (period == RecapPeriod.ALL_TIME) "" else " WHERE timestamp >= ? AND timestamp <= ?"
        val args: Array<Any?> = if (period == RecapPeriod.ALL_TIME) emptyArray() else arrayOf(period.startMs(nowMs, timeZone), nowMs)
        val dao = database.playlistDao()
        val totals: HistoryTotals
        val songs: List<HistorySongCount>
        val artists: List<HistoryArtistCount>
        val peak: Int?
        if (period == RecapPeriod.ALL_TIME) {
            totals = dao.getHistoryTotals().first()
            songs = dao.getTopHistorySongs().first()
            artists = dao.getTopHistoryArtists().first()
            peak = dao.getPeakListeningHour().first()
        } else {
            totals = database.query("SELECT COUNT(*), COALESCE(SUM(duration), 0) FROM history_events$where", args).use { cursor ->
                if (cursor.moveToFirst()) HistoryTotals(cursor.getInt(0), cursor.getLong(1)) else HistoryTotals(0, 0)
            }
            songs = database.query("SELECT songId, title, artist, thumbnailUrl, COUNT(*) AS count FROM history_events$where GROUP BY songId ORDER BY count DESC, MAX(timestamp) DESC LIMIT 10", args).use { cursor ->
                buildList { while (cursor.moveToNext()) add(HistorySongCount(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getInt(4))) }
            }
            artists = database.query("SELECT artist, COUNT(*) AS count, MAX(NULLIF(thumbnailUrl, '')) FROM history_events$where GROUP BY artist ORDER BY count DESC, MAX(timestamp) DESC LIMIT 5", args).use { cursor ->
                buildList { while (cursor.moveToNext()) add(HistoryArtistCount(cursor.getString(0), cursor.getInt(1), cursor.getString(2))) }
            }
            peak = database.query("SELECT hourOfDay FROM history_events$where GROUP BY hourOfDay ORDER BY COUNT(*) DESC, hourOfDay ASC LIMIT 1", args).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else null
            }
        }
        val distinct = database.query("SELECT COUNT(DISTINCT songId) FROM history_events$where", args).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        val durations = database.query("SELECT songId, COALESCE(SUM(duration), 0) FROM history_events$where GROUP BY songId ORDER BY COUNT(*) DESC, MAX(timestamp) DESC LIMIT 10", args).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) }
        }
        val streakDays = computeLongestStreakDays(where, args, timeZone)
        return RecapAggregates(totals, songs, artists, peak, distinct, durations, streakDays)
    }

    private fun computeLongestStreakDays(where: String, args: Array<Any?>, timeZone: TimeZone): Int {
        val dayBuckets = database.query("SELECT timestamp FROM history_events$where ORDER BY timestamp ASC", args).use { cursor ->
            val cal = java.util.Calendar.getInstance(timeZone)
            val days = java.util.TreeSet<Long>()
            while (cursor.moveToNext()) {
                val ts = cursor.getLong(0)
                if (ts > 0L) {
                    cal.timeInMillis = ts
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
                    cal.set(java.util.Calendar.MINUTE, 0)
                    cal.set(java.util.Calendar.SECOND, 0)
                    cal.set(java.util.Calendar.MILLISECOND, 0)
                    days.add(cal.timeInMillis / 86_400_000L)
                }
            }
            days
        }
        if (dayBuckets.isEmpty()) return 0
        var best = 1
        var current = 1
        var prev: Long? = null
        for (day in dayBuckets) {
            if (prev != null) {
                if (day == prev + 1L) {
                    current++
                    if (current > best) best = current
                } else {
                    current = 1
                }
            }
            prev = day
        }
        return best
    }
}
