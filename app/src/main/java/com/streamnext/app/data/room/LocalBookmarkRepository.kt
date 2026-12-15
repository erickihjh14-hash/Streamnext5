package com.streamnext.app.data.room

import com.streamnext.app.data.model.ContentBookmark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalBookmarkRepository(private val dao: BookmarkDao) {
    fun observeBookmarks(userId: String): Flow<List<ContentBookmark>> {
        return dao.observeBookmarksForUser(userId).map { entities ->
            entities.map { e ->
                ContentBookmark(
                    id = e.id,
                    title = e.title,
                    url = e.url,
                    posterUrl = e.posterUrl,
                    sourceName = e.sourceName,
                    mediaType = e.mediaType,
                    category = e.category,
                    notes = e.notes,
                    isWatched = e.isWatched,
                    isFavorite = e.isFavorite,
                    lastOpenedAtMillis = e.lastOpenedAtMillis
                )
            }
        }
    }

    suspend fun saveBookmark(userId: String, bookmark: ContentBookmark) {
        dao.insertBookmark(
            BookmarkEntity(
                id = bookmark.id.ifBlank { "bm_${System.currentTimeMillis()}" },
                userId = userId,
                title = bookmark.title,
                url = bookmark.url,
                posterUrl = bookmark.posterUrl,
                sourceName = bookmark.sourceName,
                mediaType = bookmark.mediaType,
                category = bookmark.category,
                notes = bookmark.notes,
                isWatched = bookmark.isWatched,
                isFavorite = bookmark.isFavorite,
                lastOpenedAtMillis = bookmark.lastOpenedAtMillis
            )
        )
    }

    suspend fun toggleFavorite(id: String, isFavorite: Boolean) {
        dao.toggleFavorite(id, isFavorite)
    }

    suspend fun toggleWatched(id: String, isWatched: Boolean) {
        dao.toggleWatched(id, isWatched)
    }

    suspend fun markOpened(id: String) {
        dao.markOpened(id, System.currentTimeMillis())
    }

    suspend fun deleteBookmark(id: String) {
        dao.deleteById(id)
    }

    suspend fun clearBookmarks(userId: String) {
        dao.clearForUser(userId)
    }
}
