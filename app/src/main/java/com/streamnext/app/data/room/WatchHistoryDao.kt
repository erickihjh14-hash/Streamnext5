package com.streamnext.app.data.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history ORDER BY watchedAtMillis DESC")
    fun observeAllWatchHistory(): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM watch_history WHERE userId = :userId ORDER BY watchedAtMillis DESC")
    fun observeWatchHistoryForUser(userId: String): Flow<List<WatchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWatchHistory(entity: WatchHistoryEntity)

    @Query("UPDATE watch_history SET positionMs = :positionMs, durationMs = :durationMs, watchedAtMillis = :watchedAtMillis WHERE id = :id")
    suspend fun updateProgress(id: String, positionMs: Long, durationMs: Long, watchedAtMillis: Long)

    @Query("DELETE FROM watch_history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM watch_history")
    suspend fun clearAll()

    @Query("DELETE FROM watch_history WHERE userId = :userId")
    suspend fun clearForUser(userId: String)
}
