package com.streamnext.app.data.repository

import android.content.SharedPreferences
import com.streamnext.app.data.model.BookmarkCategory
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.HostedEpisode
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_NAME
import com.streamnext.app.data.model.SourceCategory
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.model.WatchHistoryItem
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalUserLibraryStore(
    private val prefs: SharedPreferences? = null
) {
    private val sourcesFlows = ConcurrentHashMap<String, MutableStateFlow<List<StreamingSource>>>()
    private val bookmarksFlows = ConcurrentHashMap<String, MutableStateFlow<List<ContentBookmark>>>()
    private val historyFlows = ConcurrentHashMap<String, MutableStateFlow<List<WatchHistoryItem>>>()
    private val hostedMediaFlows = ConcurrentHashMap<String, MutableStateFlow<List<HostedMediaItem>>>()
    private val hostedEpisodesFlows = ConcurrentHashMap<String, MutableStateFlow<List<HostedEpisode>>>()

    private fun sourcesFlow(userId: String): MutableStateFlow<List<StreamingSource>> {
        return sourcesFlows.computeIfAbsent(userId) {
            MutableStateFlow(loadSourcesFromPrefs(userId))
        }
    }

    private fun bookmarksFlow(userId: String): MutableStateFlow<List<ContentBookmark>> {
        return bookmarksFlows.computeIfAbsent(userId) {
            MutableStateFlow(loadBookmarksFromPrefs(userId))
        }
    }

    private fun historyFlow(userId: String): MutableStateFlow<List<WatchHistoryItem>> {
        return historyFlows.computeIfAbsent(userId) {
            MutableStateFlow(loadHistoryFromPrefs(userId))
        }
    }

    private fun hostedMediaFlow(userId: String): MutableStateFlow<List<HostedMediaItem>> {
        return hostedMediaFlows.computeIfAbsent(userId) {
            MutableStateFlow(loadHostedMediaFromPrefs(userId))
        }
    }

    private fun hostedEpisodesKey(userId: String, mediaId: String): String = "$userId::$mediaId"

    private fun hostedEpisodesFlow(userId: String, mediaId: String): MutableStateFlow<List<HostedEpisode>> {
        return hostedEpisodesFlows.computeIfAbsent(hostedEpisodesKey(userId, mediaId)) {
            MutableStateFlow(loadHostedEpisodesFromPrefs(userId, mediaId))
        }
    }

    fun observeSources(userId: String): Flow<List<StreamingSource>> =
        sourcesFlow(userId).map { list ->
            list.sortedWith(
                compareByDescending<StreamingSource> { it.isFavorite }
                    .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
            )
        }

    fun observeBookmarks(userId: String): Flow<List<ContentBookmark>> =
        bookmarksFlow(userId).map { list ->
            list.sortedWith(
                compareByDescending<ContentBookmark> { it.isFavorite }
                    .thenByDescending { it.lastOpenedAtMillis }
            )
        }

    fun observeHistory(userId: String): Flow<List<WatchHistoryItem>> =
        historyFlow(userId).map { list ->
            list.sortedByDescending { it.watchedAtMillis }
        }

    @Synchronized
    fun addSource(userId: String, source: StreamingSource): String {
        val id = source.id.ifBlank { "lsrc_${UUID.randomUUID().toString().take(12)}" }
        val now = Timestamp.now()
        val entry = source.copy(id = id, userId = userId, createdAt = now, updatedAt = now)
        val updated = listOf(entry) + sourcesFlow(userId).value.filterNot { it.id == id }
        sourcesFlow(userId).value = updated
        saveSourcesToPrefs(userId, updated)
        return id
    }

    @Synchronized
    fun updateSource(userId: String, source: StreamingSource) {
        val now = Timestamp.now()
        val updated = sourcesFlow(userId).value.map { existing ->
            if (existing.id == source.id) source.copy(userId = userId, updatedAt = now) else existing
        }
        sourcesFlow(userId).value = updated
        saveSourcesToPrefs(userId, updated)
    }

    @Synchronized
    fun toggleSourceFavorite(userId: String, sourceId: String, isFavorite: Boolean) {
        val now = Timestamp.now()
        val updated = sourcesFlow(userId).value.map { existing ->
            if (existing.id == sourceId) existing.copy(isFavorite = isFavorite, updatedAt = now) else existing
        }
        sourcesFlow(userId).value = updated
        saveSourcesToPrefs(userId, updated)
    }

    @Synchronized
    fun deleteSource(userId: String, sourceId: String) {
        val updated = sourcesFlow(userId).value.filterNot { it.id == sourceId }
        sourcesFlow(userId).value = updated
        saveSourcesToPrefs(userId, updated)
    }

    @Synchronized
    fun addBookmark(userId: String, bookmark: ContentBookmark): String {
        val id = bookmark.id.ifBlank { "lbm_${UUID.randomUUID().toString().take(12)}" }
        val now = Timestamp.now()
        val entry = bookmark.copy(
            id = id,
            userId = userId,
            lastOpenedAtMillis = if (bookmark.lastOpenedAtMillis > 0L) bookmark.lastOpenedAtMillis else System.currentTimeMillis(),
            createdAt = now,
            updatedAt = now
        )
        val updated = listOf(entry) + bookmarksFlow(userId).value.filterNot { it.id == id }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
        return id
    }

    @Synchronized
    fun updateBookmark(userId: String, bookmark: ContentBookmark) {
        val now = Timestamp.now()
        val updated = bookmarksFlow(userId).value.map { existing ->
            if (existing.id == bookmark.id) bookmark.copy(userId = userId, updatedAt = now) else existing
        }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
    }

    @Synchronized
    fun toggleBookmarkFavorite(userId: String, bookmarkId: String, isFavorite: Boolean) {
        val now = Timestamp.now()
        val updated = bookmarksFlow(userId).value.map { existing ->
            if (existing.id == bookmarkId) existing.copy(isFavorite = isFavorite, updatedAt = now) else existing
        }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
    }

    @Synchronized
    fun toggleBookmarkWatched(userId: String, bookmarkId: String, isWatched: Boolean) {
        val now = Timestamp.now()
        val updated = bookmarksFlow(userId).value.map { existing ->
            if (existing.id == bookmarkId) existing.copy(isWatched = isWatched, updatedAt = now) else existing
        }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
    }

    @Synchronized
    fun markBookmarkOpened(userId: String, bookmarkId: String) {
        val nowMs = System.currentTimeMillis()
        val now = Timestamp.now()
        val updated = bookmarksFlow(userId).value.map { existing ->
            if (existing.id == bookmarkId) existing.copy(lastOpenedAtMillis = nowMs, updatedAt = now) else existing
        }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
    }

    @Synchronized
    fun deleteBookmark(userId: String, bookmarkId: String) {
        val updated = bookmarksFlow(userId).value.filterNot { it.id == bookmarkId }
        bookmarksFlow(userId).value = updated
        saveBookmarksToPrefs(userId, updated)
    }

    @Synchronized
    fun upsertHistory(userId: String, entry: WatchHistoryItem): String {
        val existingList = historyFlow(userId).value
        val existing = existingList.firstOrNull { it.id == entry.id }
        val now = Timestamp.now()
        val sameEpisode = existing != null && existing.episodeLabel.equals(entry.episodeLabel, ignoreCase = true)
        val merged = entry.copy(
            userId = userId,
            positionMs = when {
                entry.positionMs > 0L -> entry.positionMs
                sameEpisode -> existing?.positionMs ?: 0L
                else -> 0L
            },
            durationMs = when {
                entry.durationMs > 0L -> entry.durationMs
                sameEpisode -> existing?.durationMs ?: 0L
                else -> 0L
            },
            posterUrl = entry.posterUrl.ifBlank { existing?.posterUrl.orEmpty() },
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        val updated = (listOf(merged) + existingList.filterNot { it.id == entry.id }).take(MAX_LOCAL_HISTORY)
        historyFlow(userId).value = updated
        saveHistoryToPrefs(userId, updated)
        return entry.id
    }

    @Synchronized
    fun updateHistoryProgress(userId: String, historyId: String, positionMs: Long, durationMs: Long) {
        val nowMs = System.currentTimeMillis()
        val now = Timestamp.now()
        val updated = historyFlow(userId).value.map { item ->
            if (item.id == historyId) {
                item.copy(
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = if (durationMs > 0L) durationMs else item.durationMs,
                    watchedAtMillis = nowMs,
                    updatedAt = now
                )
            } else {
                item
            }
        }
        historyFlow(userId).value = updated
        saveHistoryToPrefs(userId, updated)
    }

    @Synchronized
    fun deleteHistoryItem(userId: String, historyId: String) {
        val updated = historyFlow(userId).value.filterNot { it.id == historyId }
        historyFlow(userId).value = updated
        saveHistoryToPrefs(userId, updated)
    }

    @Synchronized
    fun clearHistory(userId: String) {
        historyFlow(userId).value = emptyList()
        saveHistoryToPrefs(userId, emptyList())
    }

    private fun loadSourcesFromPrefs(userId: String): List<StreamingSource> {
        val raw = prefs?.getString("sources_$userId", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) return@mapNotNull null
                StreamingSource(
                    id = obj.optString("id"),
                    userId = userId,
                    name = obj.optString("name"),
                    url = url,
                    category = obj.optString("category", SourceCategory.MOVIES.label),
                    description = obj.optString("description"),
                    accentHex = obj.optString("accentHex", "#E50914"),
                    isFavorite = obj.optBoolean("isFavorite", false),
                    useDesktopMode = obj.optBoolean("useDesktopMode", true),
                    itemSelector = obj.optString("itemSelector"),
                    titleSelector = obj.optString("titleSelector"),
                    posterSelector = obj.optString("posterSelector"),
                    linkSelector = obj.optString("linkSelector"),
                    createdAt = Timestamp(obj.optLong("createdSec", 0L), 0)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveSourcesToPrefs(userId: String, list: List<StreamingSource>) {
        val p = prefs ?: return
        val arr = JSONArray()
        list.forEach { src ->
            arr.put(
                JSONObject().apply {
                    put("id", src.id)
                    put("name", src.name)
                    put("url", src.url)
                    put("category", src.category)
                    put("description", src.description)
                    put("accentHex", src.accentHex)
                    put("isFavorite", src.isFavorite)
                    put("useDesktopMode", src.useDesktopMode)
                    put("itemSelector", src.itemSelector)
                    put("titleSelector", src.titleSelector)
                    put("posterSelector", src.posterSelector)
                    put("linkSelector", src.linkSelector)
                    put("createdSec", src.createdAt?.seconds ?: 0L)
                }
            )
        }
        p.edit().putString("sources_$userId", arr.toString()).apply()
    }

    private fun loadBookmarksFromPrefs(userId: String): List<ContentBookmark> {
        val raw = prefs?.getString("bookmarks_$userId", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) return@mapNotNull null
                ContentBookmark(
                    id = obj.optString("id"),
                    userId = userId,
                    title = obj.optString("title"),
                    url = url,
                    sourceName = obj.optString("sourceName"),
                    posterUrl = obj.optString("posterUrl"),
                    mediaType = obj.optString("mediaType", MediaType.MOVIE.wireValue),
                    category = obj.optString("category", BookmarkCategory.WATCHLIST.label),
                    notes = obj.optString("notes"),
                    isWatched = obj.optBoolean("isWatched", false),
                    isFavorite = obj.optBoolean("isFavorite", false),
                    lastOpenedAtMillis = obj.optLong("lastOpenedAtMillis", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveBookmarksToPrefs(userId: String, list: List<ContentBookmark>) {
        val p = prefs ?: return
        val arr = JSONArray()
        list.forEach { bm ->
            arr.put(
                JSONObject().apply {
                    put("id", bm.id)
                    put("title", bm.title)
                    put("url", bm.url)
                    put("sourceName", bm.sourceName)
                    put("posterUrl", bm.posterUrl)
                    put("mediaType", bm.mediaType)
                    put("category", bm.category)
                    put("notes", bm.notes)
                    put("isWatched", bm.isWatched)
                    put("isFavorite", bm.isFavorite)
                    put("lastOpenedAtMillis", bm.lastOpenedAtMillis)
                }
            )
        }
        p.edit().putString("bookmarks_$userId", arr.toString()).apply()
    }

    private fun loadHistoryFromPrefs(userId: String): List<WatchHistoryItem> {
        val raw = prefs?.getString("history_$userId", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val detailUrl = obj.optString("detailUrl")
                if (detailUrl.isBlank()) return@mapNotNull null
                WatchHistoryItem(
                    id = obj.optString("id"),
                    userId = userId,
                    title = obj.optString("title"),
                    detailUrl = detailUrl,
                    streamUrl = obj.optString("streamUrl"),
                    posterUrl = obj.optString("posterUrl"),
                    sourceName = obj.optString("sourceName"),
                    mediaType = obj.optString("mediaType", MediaType.MOVIE.wireValue),
                    episodeLabel = obj.optString("episodeLabel"),
                    positionMs = obj.optLong("positionMs", 0L),
                    durationMs = obj.optLong("durationMs", 0L),
                    watchedAtMillis = obj.optLong("watchedAtMillis", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHistoryToPrefs(userId: String, list: List<WatchHistoryItem>) {
        val p = prefs ?: return
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("detailUrl", item.detailUrl)
                    put("streamUrl", item.streamUrl)
                    put("posterUrl", item.posterUrl)
                    put("sourceName", item.sourceName)
                    put("mediaType", item.mediaType)
                    put("episodeLabel", item.episodeLabel)
                    put("positionMs", item.positionMs)
                    put("durationMs", item.durationMs)
                    put("watchedAtMillis", item.watchedAtMillis)
                }
            )
        }
        p.edit().putString("history_$userId", arr.toString()).apply()
    }

    // --- Personal Media Server (Hosted Media & Series Episodes) ---

    fun observeHostedMedia(userId: String): Flow<List<HostedMediaItem>> =
        hostedMediaFlow(userId).map { list ->
            list.sortedWith(
                compareByDescending<HostedMediaItem> { it.pinned }
                    .thenByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
            )
        }

    fun observeHostedEpisodes(userId: String, mediaId: String): Flow<List<HostedEpisode>> =
        hostedEpisodesFlow(userId, mediaId).map { list ->
            list.sortedWith(
                compareBy<HostedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
            )
        }

    fun getHostedEpisodesOnce(userId: String, mediaId: String): List<HostedEpisode> =
        hostedEpisodesFlow(userId, mediaId).value.sortedWith(
            compareBy<HostedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
        )

    @Synchronized
    fun addHostedMedia(userId: String, item: HostedMediaItem, initialEpisodes: List<HostedEpisode> = emptyList()): String {
        val id = item.id.ifBlank { "lhm_${UUID.randomUUID().toString().take(12)}" }
        val now = Timestamp.now()
        val entry = item.copy(
            id = id,
            userId = userId,
            episodeCount = maxOf(item.episodeCount, initialEpisodes.size),
            createdAt = now,
            updatedAt = now
        )
        val updated = listOf(entry) + hostedMediaFlow(userId).value.filterNot { it.id == id }
        hostedMediaFlow(userId).value = updated
        saveHostedMediaToPrefs(userId, updated)
        if (initialEpisodes.isNotEmpty()) {
            val savedEps = initialEpisodes.mapIndexed { idx, ep ->
                ep.copy(
                    id = ep.id.ifBlank { "lep_${idx + 1}_${UUID.randomUUID().toString().take(8)}" },
                    userId = userId,
                    mediaId = id,
                    createdAt = now,
                    updatedAt = now
                )
            }
            hostedEpisodesFlow(userId, id).value = savedEps
            saveHostedEpisodesToPrefs(userId, id, savedEps)
        }
        return id
    }

    @Synchronized
    fun updateHostedMedia(userId: String, item: HostedMediaItem) {
        val now = Timestamp.now()
        val updated = hostedMediaFlow(userId).value.map { existing ->
            if (existing.id == item.id) {
                item.copy(
                    userId = userId,
                    createdAt = existing.createdAt ?: now,
                    updatedAt = now
                )
            } else {
                existing
            }
        }
        hostedMediaFlow(userId).value = updated
        saveHostedMediaToPrefs(userId, updated)
    }

    @Synchronized
    fun toggleHostedPinned(userId: String, mediaId: String, pinned: Boolean) {
        val now = Timestamp.now()
        val updated = hostedMediaFlow(userId).value.map { existing ->
            if (existing.id == mediaId) existing.copy(pinned = pinned, updatedAt = now) else existing
        }
        hostedMediaFlow(userId).value = updated
        saveHostedMediaToPrefs(userId, updated)
    }

    @Synchronized
    fun deleteHostedMedia(userId: String, mediaId: String) {
        val updated = hostedMediaFlow(userId).value.filterNot { it.id == mediaId }
        hostedMediaFlow(userId).value = updated
        saveHostedMediaToPrefs(userId, updated)
        hostedEpisodesFlow(userId, mediaId).value = emptyList()
        prefs?.edit()?.remove("hosted_episodes_${userId}_$mediaId")?.apply()
    }

    @Synchronized
    fun addHostedEpisode(userId: String, mediaId: String, episode: HostedEpisode): String {
        val id = episode.id.ifBlank { "lep_${UUID.randomUUID().toString().take(12)}" }
        val now = Timestamp.now()
        val entry = episode.copy(
            id = id,
            userId = userId,
            mediaId = mediaId,
            createdAt = now,
            updatedAt = now
        )
        val epFlow = hostedEpisodesFlow(userId, mediaId)
        val updatedEps = (epFlow.value.filterNot { it.id == id } + entry)
            .sortedWith(compareBy<HostedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
        epFlow.value = updatedEps
        saveHostedEpisodesToPrefs(userId, mediaId, updatedEps)
        updateEpisodeCountOnMedia(userId, mediaId, updatedEps.size, now)
        return id
    }

    @Synchronized
    fun deleteHostedEpisode(userId: String, mediaId: String, episodeId: String) {
        val epFlow = hostedEpisodesFlow(userId, mediaId)
        val updatedEps = epFlow.value.filterNot { it.id == episodeId }
        epFlow.value = updatedEps
        saveHostedEpisodesToPrefs(userId, mediaId, updatedEps)
        updateEpisodeCountOnMedia(userId, mediaId, updatedEps.size, Timestamp.now())
    }

    private fun updateEpisodeCountOnMedia(userId: String, mediaId: String, count: Int, now: Timestamp) {
        val updatedMedia = hostedMediaFlow(userId).value.map { media ->
            if (media.id == mediaId) media.copy(episodeCount = count, updatedAt = now) else media
        }
        hostedMediaFlow(userId).value = updatedMedia
        saveHostedMediaToPrefs(userId, updatedMedia)
    }

    private fun loadHostedMediaFromPrefs(userId: String): List<HostedMediaItem> {
        val raw = prefs?.getString("hosted_media_$userId", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val streamUrl = obj.optString("streamUrl")
                if (streamUrl.isBlank()) return@mapNotNull null
                HostedMediaItem(
                    id = obj.optString("id"),
                    userId = userId,
                    title = obj.optString("title"),
                    mediaType = obj.optString("mediaType", MediaType.MOVIE.wireValue),
                    streamUrl = streamUrl,
                    vidhideUrl = obj.optString("vidhideUrl"),
                    backupStreamUrl = obj.optString("backupStreamUrl"),
                    posterUrl = obj.optString("posterUrl"),
                    synopsis = obj.optString("synopsis"),
                    year = obj.optString("year"),
                    qualityLabel = obj.optString("qualityLabel"),
                    originPageUrl = obj.optString("originPageUrl"),
                    sourceLabel = obj.optString("sourceLabel", PERSONAL_SERVER_SOURCE_NAME),
                    pinned = obj.optBoolean("pinned", false),
                    episodeCount = obj.optInt("episodeCount", 0),
                    createdAt = Timestamp(obj.optLong("createdSec", 0L), 0),
                    updatedAt = Timestamp(obj.optLong("updatedSec", 0L), 0)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHostedMediaToPrefs(userId: String, list: List<HostedMediaItem>) {
        val p = prefs ?: return
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("mediaType", item.mediaType)
                    put("streamUrl", item.streamUrl)
                    put("vidhideUrl", item.vidhideUrl)
                    put("backupStreamUrl", item.backupStreamUrl)
                    put("posterUrl", item.posterUrl)
                    put("synopsis", item.synopsis)
                    put("year", item.year)
                    put("qualityLabel", item.qualityLabel)
                    put("originPageUrl", item.originPageUrl)
                    put("sourceLabel", item.sourceLabel)
                    put("pinned", item.pinned)
                    put("episodeCount", item.episodeCount)
                    put("createdSec", item.createdAt?.seconds ?: 0L)
                    put("updatedSec", item.updatedAt?.seconds ?: 0L)
                }
            )
        }
        p.edit().putString("hosted_media_$userId", arr.toString()).apply()
    }

    private fun loadHostedEpisodesFromPrefs(userId: String, mediaId: String): List<HostedEpisode> {
        val raw = prefs?.getString("hosted_episodes_${userId}_$mediaId", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val streamUrl = obj.optString("streamUrl")
                if (streamUrl.isBlank()) return@mapNotNull null
                HostedEpisode(
                    id = obj.optString("id"),
                    userId = userId,
                    mediaId = mediaId,
                    seasonNumber = obj.optInt("seasonNumber", 1).coerceAtLeast(1),
                    episodeNumber = obj.optInt("episodeNumber", 1).coerceAtLeast(1),
                    title = obj.optString("title"),
                    streamUrl = streamUrl,
                    vidhideUrl = obj.optString("vidhideUrl")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHostedEpisodesToPrefs(userId: String, mediaId: String, list: List<HostedEpisode>) {
        val p = prefs ?: return
        val arr = JSONArray()
        list.forEach { ep ->
            arr.put(
                JSONObject().apply {
                    put("id", ep.id)
                    put("seasonNumber", ep.seasonNumber)
                    put("episodeNumber", ep.episodeNumber)
                    put("title", ep.title)
                    put("streamUrl", ep.streamUrl)
                    put("vidhideUrl", ep.vidhideUrl)
                }
            )
        }
        p.edit().putString("hosted_episodes_${userId}_$mediaId", arr.toString()).apply()
    }

    private companion object {
        const val MAX_LOCAL_HISTORY = 120
    }
}
