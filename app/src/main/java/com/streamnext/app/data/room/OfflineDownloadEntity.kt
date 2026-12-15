package com.streamnext.app.data.room

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.OfflineDownloadStatus

@Entity(tableName = "offline_downloads")
data class OfflineDownloadEntity(
    @PrimaryKey val downloadId: String,
    val userId: String = "",
    val mediaType: String = MediaType.MOVIE.wireValue,
    val title: String,
    val seriesTitle: String = "",
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val episodeTitle: String = "",
    val posterUrl: String = "",
    val detailUrl: String,
    val sourceName: String = "",
    val streamUrl: String,
    val refererUrl: String = "",
    val originUrl: String = "",
    val userAgent: String = "",
    val headersJson: String = "{}",
    val qualityLabel: String = "Auto",
    val status: String = OfflineDownloadStatus.QUEUED.wireValue,
    val progressPercent: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val contentLengthBytes: Long = -1L,
    val errorMessage: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun statusEnum(): OfflineDownloadStatus = OfflineDownloadStatus.fromWire(status)
}
