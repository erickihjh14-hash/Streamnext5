package com.streamnext.app.data.room

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val userId: String = "",
    val title: String,
    val url: String,
    val posterUrl: String = "",
    val sourceName: String = "",
    val mediaType: String = "MOVIE",
    val category: String = "Favoritos",
    val notes: String = "",
    val isWatched: Boolean = false,
    val isFavorite: Boolean = true,
    val lastOpenedAtMillis: Long = System.currentTimeMillis()
)
