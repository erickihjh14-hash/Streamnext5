package com.streamnext.app.data.room

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val id: String,
    val userId: String = "",
    val title: String,
    val detailUrl: String,
    val streamUrl: String = "",
    val posterUrl: String = "",
    val sourceName: String = "",
    val mediaType: String,
    val episodeLabel: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watchedAtMillis: Long = System.currentTimeMillis()
)
