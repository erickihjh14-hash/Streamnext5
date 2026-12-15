package com.streamnext.app.data.room

import com.streamnext.app.data.model.WatchHistoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalWatchHistoryRepository(private val dao: WatchHistoryDao) {
    fun observeWatchHistory(userId: String): Flow<List<WatchHistoryItem>> {
        val flow = if (userId.isBlank()) dao.observeAllWatchHistory() else dao.observeWatchHistoryForUser(userId)
        return flow.map { list ->
            list.map { entity ->
                WatchHistoryItem(
                    id = entity.id,
                    userId = entity.userId,
                    title = entity.title,
                    detailUrl = entity.detailUrl,
                    streamUrl = entity.streamUrl,
                    posterUrl = entity.posterUrl,
                    sourceName = entity.sourceName,
                    mediaType = entity.mediaType,
                    episodeLabel = entity.episodeLabel,
                    positionMs = entity.positionMs,
                    durationMs = entity.durationMs,
                    watchedAtMillis = entity.watchedAtMillis
                )
            }
        }
    }

    suspend fun saveWatchHistory(item: WatchHistoryItem) {
        val entity = WatchHistoryEntity(
            id = item.id.ifBlank { "hist_${System.currentTimeMillis()}" },
            userId = item.userId,
            title = item.title,
            detailUrl = item.detailUrl,
            streamUrl = item.streamUrl,
            posterUrl = item.posterUrl,
            sourceName = item.sourceName,
            mediaType = item.mediaType,
            episodeLabel = item.episodeLabel,
            positionMs = item.positionMs,
            durationMs = item.durationMs,
            watchedAtMillis = if (item.watchedAtMillis > 0L) item.watchedAtMillis else System.currentTimeMillis()
        )
        dao.insertWatchHistory(entity)
    }

    suspend fun updateProgress(userId: String, id: String, positionMs: Long, durationMs: Long, watchedAtMillis: Long) {
        dao.updateProgress(id, positionMs, durationMs, watchedAtMillis)
    }

    suspend fun deleteWatchHistoryItem(userId: String, id: String) {
        dao.deleteById(id)
    }

    suspend fun clearWatchHistory(userId: String) {
        if (userId.isBlank()) {
            dao.clearAll()
        } else {
            dao.clearForUser(userId)
        }
    }
}
