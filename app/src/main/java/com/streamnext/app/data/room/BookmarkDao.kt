package com.streamnext.app.data.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE userId = :userId ORDER BY isFavorite DESC, lastOpenedAtMillis DESC")
    fun observeBookmarksForUser(userId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE userId = :userId AND isFavorite = 1 ORDER BY lastOpenedAtMillis DESC")
    fun observeFavoritesForUser(userId: String): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(entity: BookmarkEntity)

    @Query("UPDATE bookmarks SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun toggleFavorite(id: String, isFavorite: Boolean)

    @Query("UPDATE bookmarks SET isWatched = :isWatched WHERE id = :id")
    suspend fun toggleWatched(id: String, isWatched: Boolean)

    @Query("UPDATE bookmarks SET lastOpenedAtMillis = :timestamp WHERE id = :id")
    suspend fun markOpened(id: String, timestamp: Long)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM bookmarks WHERE userId = :userId")
    suspend fun clearForUser(userId: String)
}
