package com.streamnext.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.SourceCatalogSection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class FrequentSourceStat(
    val sourceId: String,
    val sourceName: String,
    val visitCount: Int,
    val lastVisitedAtMs: Long
)

@Immutable
data class StreamMetadataPrefetchState(
    val enabled: Boolean = true,
    val frequentSources: List<FrequentSourceStat> = emptyList(),
    val prefetchedCount: Int = 0,
    val lastPrefetchedSourceName: String = ""
) {
    val topFrequentSources: List<FrequentSourceStat>
        get() = frequentSources.filter { it.visitCount >= StreamMetadataPrefetchManager.MIN_VISITS_FOR_FREQUENT }
            .take(5)
}

/**
 * Manages the user toggle for speculative video stream metadata pre-fetching and tracks
 * frequently visited sources so initial load & playback startup times are minimized for the
 * providers the user visits most often.
 */
object StreamMetadataPrefetchManager {
    private const val PREFS_NAME = "cinehub_stream_prefetch_prefs"
    private const val KEY_PREFETCH_ENABLED = "stream_metadata_prefetch_enabled"
    private const val KEY_FREQUENT_SOURCES_JSON = "frequent_sources_stats_json"
    private const val MAX_TRACKED_SOURCES = 40
    const val MIN_VISITS_FOR_FREQUENT = 2

    @Volatile
    private var initialized = false

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _stateFlow = MutableStateFlow(StreamMetadataPrefetchState())
    val stateFlow: StateFlow<StreamMetadataPrefetchState> = _stateFlow.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val enabled = sp.getBoolean(KEY_PREFETCH_ENABLED, true)
            val savedSources = parseFrequentSources(sp.getString(KEY_FREQUENT_SOURCES_JSON, null))
            _stateFlow.value = StreamMetadataPrefetchState(
                enabled = enabled,
                frequentSources = savedSources
            )
            initialized = true
        }
    }

    fun setEnabled(enabled: Boolean, context: Context? = null) {
        if (context != null) init(context)
        _stateFlow.update { it.copy(enabled = enabled) }
        val sp = prefs ?: context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp?.edit()?.putBoolean(KEY_PREFETCH_ENABLED, enabled)?.apply()
    }

    fun recordSourceVisit(
        sourceId: String,
        sourceName: String,
        context: Context? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cleanId = sourceId.trim()
        if (cleanId.isBlank()) return
        if (context != null) init(context)
        val cleanName = sourceName.trim().ifBlank { cleanId }

        var updatedList: List<FrequentSourceStat> = emptyList()
        _stateFlow.update { state ->
            val mutable = state.frequentSources.toMutableList()
            val idx = mutable.indexOfFirst { it.sourceId == cleanId }
            if (idx >= 0) {
                val existing = mutable[idx]
                mutable[idx] = existing.copy(
                    sourceName = cleanName.ifBlank { existing.sourceName },
                    visitCount = existing.visitCount + 1,
                    lastVisitedAtMs = nowMs
                )
            } else {
                mutable.add(
                    FrequentSourceStat(
                        sourceId = cleanId,
                        sourceName = cleanName,
                        visitCount = 1,
                        lastVisitedAtMs = nowMs
                    )
                )
            }
            updatedList = mutable
                .sortedWith(
                    compareByDescending<FrequentSourceStat> { it.visitCount }
                        .thenByDescending { it.lastVisitedAtMs }
                )
                .take(MAX_TRACKED_SOURCES)
            state.copy(frequentSources = updatedList)
        }
        persistFrequentSources(updatedList, context)
    }

    fun recordPrefetchCompleted(sourceName: String) {
        val cleanName = sourceName.trim()
        _stateFlow.update { state ->
            state.copy(
                prefetchedCount = state.prefetchedCount + 1,
                lastPrefetchedSourceName = cleanName.ifBlank { state.lastPrefetchedSourceName }
            )
        }
    }

    fun clearVisitStats(context: Context? = null) {
        if (context != null) init(context)
        _stateFlow.update { state ->
            state.copy(
                frequentSources = emptyList(),
                prefetchedCount = 0,
                lastPrefetchedSourceName = ""
            )
        }
        val sp = prefs ?: context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp?.edit()?.remove(KEY_FREQUENT_SOURCES_JSON)?.apply()
    }

    fun visitCountFor(sourceId: String): Int {
        if (sourceId.isBlank()) return 0
        return _stateFlow.value.frequentSources.firstOrNull { it.sourceId == sourceId }?.visitCount ?: 0
    }

    fun isFrequentSource(sourceId: String, minVisits: Int = MIN_VISITS_FOR_FREQUENT): Boolean {
        return visitCountFor(sourceId) >= minVisits
    }

    fun shouldPrefetch(
        context: Context? = null,
        perfProfile: DevicePerformanceProfile? = null
    ): Boolean {
        if (context != null) init(context)
        if (!_stateFlow.value.enabled) return false
        val policy = AppNetworkOptimizer.currentPolicy(context = context, perfProfile = perfProfile)
        return policy.allowBackgroundPrefetch
    }

    /**
     * Selects catalog items whose video stream metadata should be pre-fetched in the background.
     * Prioritizes frequently visited sources first (ranked by visit count & recency) and optionally
     * boosts an actively inspected [preferredSourceId].
     */
    fun selectItemsForPrefetch(
        sections: List<SourceCatalogSection>,
        maxItems: Int,
        preferredSourceId: String? = null,
        minVisitsForFrequent: Int = MIN_VISITS_FOR_FREQUENT
    ): List<CatalogMediaItem> {
        if (maxItems <= 0 || sections.isEmpty()) return emptyList()
        val statsById = _stateFlow.value.frequentSources.associateBy { it.sourceId }
        val nonEmptySections = sections.filter { it.items.isNotEmpty() }
        if (nonEmptySections.isEmpty()) return emptyList()

        val rankedSections = nonEmptySections.sortedWith(
            compareByDescending<SourceCatalogSection> { section ->
                if (!preferredSourceId.isNullOrBlank() && section.sourceId == preferredSourceId) 1 else 0
            }.thenByDescending { section ->
                val visits = statsById[section.sourceId]?.visitCount ?: 0
                if (visits >= minVisitsForFrequent) visits else 0
            }.thenByDescending { section ->
                statsById[section.sourceId]?.visitCount ?: 0
            }.thenByDescending { section ->
                statsById[section.sourceId]?.lastVisitedAtMs ?: 0L
            }
        )

        val hasFrequentOrPreferred = rankedSections.any { section ->
            (!preferredSourceId.isNullOrBlank() && section.sourceId == preferredSourceId) ||
                (statsById[section.sourceId]?.visitCount ?: 0) >= minVisitsForFrequent
        }

        val selected = mutableListOf<CatalogMediaItem>()
        val seenUrls = HashSet<String>()

        for (section in rankedSections) {
            if (selected.size >= maxItems) break
            val visits = statsById[section.sourceId]?.visitCount ?: 0
            val isPreferred = !preferredSourceId.isNullOrBlank() && section.sourceId == preferredSourceId
            val isFrequent = visits >= minVisitsForFrequent

            val perSectionQuota = when {
                isPreferred && isFrequent -> minOf(3, maxItems - selected.size)
                isPreferred || isFrequent -> minOf(2, maxItems - selected.size)
                hasFrequentOrPreferred -> 1
                else -> minOf(2, maxItems - selected.size)
            }

            var taken = 0
            for (item in section.items) {
                if (taken >= perSectionQuota || selected.size >= maxItems) break
                val urlKey = item.detailUrl.trim()
                if (urlKey.isBlank()) continue
                if (seenUrls.add(urlKey)) {
                    selected.add(item)
                    taken++
                }
            }
        }
        return selected
    }

    internal fun resetForTests() {
        synchronized(this) {
            initialized = false
            prefs = null
            _stateFlow.value = StreamMetadataPrefetchState()
        }
    }

    private fun persistFrequentSources(list: List<FrequentSourceStat>, context: Context?) {
        val sp = prefs ?: context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?: return
        val json = runCatching {
            val arr = JSONArray()
            list.forEach { stat ->
                arr.put(
                    JSONObject()
                        .put("sourceId", stat.sourceId)
                        .put("sourceName", stat.sourceName)
                        .put("visitCount", stat.visitCount)
                        .put("lastVisitedAtMs", stat.lastVisitedAtMs)
                )
            }
            arr.toString()
        }.getOrNull() ?: return
        sp.edit().putString(KEY_FREQUENT_SOURCES_JSON, json).apply()
    }

    private fun parseFrequentSources(rawJson: String?): List<FrequentSourceStat> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("sourceId").trim()
                    if (id.isBlank()) continue
                    val name = obj.optString("sourceName").trim().ifBlank { id }
                    val count = obj.optInt("visitCount", 0).coerceAtLeast(1)
                    val lastMs = obj.optLong("lastVisitedAtMs", 0L).coerceAtLeast(0L)
                    add(FrequentSourceStat(id, name, count, lastMs))
                }
            }.sortedWith(
                compareByDescending<FrequentSourceStat> { it.visitCount }
                    .thenByDescending { it.lastVisitedAtMs }
            ).take(MAX_TRACKED_SOURCES)
        }.getOrDefault(emptyList())
    }
}
