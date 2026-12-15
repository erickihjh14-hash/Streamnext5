package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ProviderSearchResult
import java.util.Locale

/**
 * Caché LRU ultrarrápida en memoria para búsquedas globales y por fuente.
 * Evita repetir peticiones HTTP y análisis Jsoup pesados en dispositivos de gama baja
 * cuando el usuario vuelve a consultar un título o alterna entre pestañas.
 * Se limpia automáticamente bajo presión de memoria (`onTrimMemory`).
 */
object ProgressiveSearchCache {
    private const val MAX_GLOBAL_ENTRIES = 20
    private const val MAX_SINGLE_ENTRIES = 24
    private const val ENTRY_TTL_MS = 5L * 60L * 1000L // 5 minutos

    private data class GlobalCacheEntry(
        val savedAtMs: Long,
        val results: List<ProviderSearchResult>
    )

    private data class SingleCacheEntry(
        val savedAtMs: Long,
        val items: List<CatalogMediaItem>,
        val hasMore: Boolean
    )

    private val lock = Any()

    private val globalCache = object : LinkedHashMap<String, GlobalCacheEntry>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GlobalCacheEntry>?): Boolean {
            return size > MAX_GLOBAL_ENTRIES
        }
    }

    private val singleCache = object : LinkedHashMap<String, SingleCacheEntry>(28, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SingleCacheEntry>?): Boolean {
            return size > MAX_SINGLE_ENTRIES
        }
    }

    private fun normalizeKey(query: String, scopeSignature: String): String {
        val cleanQ = query.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        return "$scopeSignature|$cleanQ"
    }

    fun getGlobal(query: String, scopeSignature: String, nowMs: Long = System.currentTimeMillis()): List<ProviderSearchResult>? {
        val key = normalizeKey(query, scopeSignature)
        synchronized(lock) {
            val entry = globalCache[key] ?: return null
            if ((nowMs - entry.savedAtMs) > ENTRY_TTL_MS) {
                globalCache.remove(key)
                return null
            }
            return entry.results
        }
    }

    fun putGlobal(
        query: String,
        scopeSignature: String,
        results: List<ProviderSearchResult>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (query.isBlank() || results.isEmpty()) return
        val key = normalizeKey(query, scopeSignature)
        synchronized(lock) {
            globalCache[key] = GlobalCacheEntry(savedAtMs = nowMs, results = results)
        }
    }

    fun getSingle(
        sourceId: String,
        query: String,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<CatalogMediaItem>, Boolean>? {
        val key = normalizeKey(query, sourceId)
        synchronized(lock) {
            val entry = singleCache[key] ?: return null
            if ((nowMs - entry.savedAtMs) > ENTRY_TTL_MS) {
                singleCache.remove(key)
                return null
            }
            return entry.items to entry.hasMore
        }
    }

    fun putSingle(
        sourceId: String,
        query: String,
        items: List<CatalogMediaItem>,
        hasMore: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (sourceId.isBlank() || query.isBlank()) return
        val key = normalizeKey(query, sourceId)
        synchronized(lock) {
            singleCache[key] = SingleCacheEntry(savedAtMs = nowMs, items = items, hasMore = hasMore)
        }
    }

    fun clear() {
        synchronized(lock) {
            globalCache.clear()
            singleCache.clear()
        }
    }
}
