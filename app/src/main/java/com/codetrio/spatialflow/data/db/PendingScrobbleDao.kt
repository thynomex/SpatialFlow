package com.codetrio.spatialflow.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingScrobbleDao {
    @Insert
    suspend fun insert(scrobble: PendingScrobbleEntity): Long

    @Query("SELECT * FROM pending_scrobbles ORDER BY timestampSec ASC, id ASC LIMIT :limit")
    suspend fun getBatch(limit: Int = 50): List<PendingScrobbleEntity>

    @Query("DELETE FROM pending_scrobbles WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE pending_scrobbles SET attemptCount = attemptCount + 1, lastAttemptMs = :nowMs, lastError = :error WHERE id IN (:ids)")
    suspend fun incrementAttempt(ids: List<Long>, nowMs: Long, error: String)

    @Query("SELECT COUNT(*) FROM pending_scrobbles")
    fun countFlow(): Flow<Int>

    @Query("DELETE FROM pending_scrobbles WHERE attemptCount >= :maxAttempts")
    suspend fun pruneOldFailed(maxAttempts: Int = 8)

    @Query("DELETE FROM pending_scrobbles")
    suspend fun clear()
}
