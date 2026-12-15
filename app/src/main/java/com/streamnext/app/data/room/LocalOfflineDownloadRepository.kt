package com.streamnext.app.data.room

import kotlinx.coroutines.flow.Flow

class LocalOfflineDownloadRepository(
    private val dao: OfflineDownloadDao
) {
    fun observeDownloads(userId: String): Flow<List<OfflineDownloadEntity>> =
        dao.observeDownloadsForUser(userId)

    suspend fun getAllOnce(): List<OfflineDownloadEntity> =
        dao.getAllDownloadsOnce()

    suspend fun getById(downloadId: String): OfflineDownloadEntity? =
        dao.getById(downloadId)

    suspend fun upsert(entity: OfflineDownloadEntity) =
        dao.upsertDownload(entity)

    suspend fun updateProgress(
        downloadId: String,
        status: String,
        progressPercent: Float,
        bytesDownloaded: Long,
        contentLengthBytes: Long,
        errorMessage: String = ""
    ) {
        dao.updateProgress(
            downloadId = downloadId,
            status = status,
            progressPercent = progressPercent,
            bytesDownloaded = bytesDownloaded,
            contentLengthBytes = contentLengthBytes,
            errorMessage = errorMessage,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    suspend fun deleteById(downloadId: String) =
        dao.deleteById(downloadId)

    suspend fun clearFailed(userId: String) =
        dao.clearFailedForUser(userId)
}
