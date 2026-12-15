package com.streamnext.app.data.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OfflineDownloadDao {
    @Query("SELECT * FROM offline_downloads WHERE userId = :userId ORDER BY createdAtMillis DESC")
    fun observeDownloadsForUser(userId: String): Flow<List<OfflineDownloadEntity>>

    @Query("SELECT * FROM offline_downloads ORDER BY createdAtMillis DESC")
    suspend fun getAllDownloadsOnce(): List<OfflineDownloadEntity>

    @Query("SELECT * FROM offline_downloads WHERE downloadId = :downloadId LIMIT 1")
    suspend fun getById(downloadId: String): OfflineDownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(entity: OfflineDownloadEntity)

    @Query(
        "UPDATE offline_downloads SET status = :status, progressPercent = :progressPercent, " +
            "bytesDownloaded = :bytesDownloaded, contentLengthBytes = :contentLengthBytes, " +
            "errorMessage = :errorMessage, updatedAtMillis = :updatedAtMillis WHERE downloadId = :downloadId"
    )
    suspend fun updateProgress(
        downloadId: String,
        status: String,
        progressPercent: Float,
        bytesDownloaded: Long,
        contentLengthBytes: Long,
        errorMessage: String,
        updatedAtMillis: Long
    )

    @Query("DELETE FROM offline_downloads WHERE downloadId = :downloadId")
    suspend fun deleteById(downloadId: String)

    @Query("DELETE FROM offline_downloads WHERE userId = :userId AND status = 'failed'")
    suspend fun clearFailedForUser(userId: String)
}
