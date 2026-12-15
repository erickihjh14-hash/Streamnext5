package com.streamnext.app.data.cache

import android.content.SharedPreferences
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCatalogSection
import org.json.JSONArray
import org.json.JSONObject

/**
 * Caché persistente ligera (Stale-While-Revalidate) para que el catálogo de inicio
 * aparezca al instante al abrir la app o cambiar de usuario sin bloquear la pantalla.
 */
object CatalogSnapshotCache {
    private const val SNAPSHOT_KEY_PREFIX = "catalog_snapshot_v1_"
    private const val MAX_ITEMS_PER_SECTION = 24
    private const val MAX_SNAPSHOT_AGE_MS = 12L * 60L * 60L * 1000L // 12 horas

    fun load(
        preferences: SharedPreferences?,
        userId: String,
        maxAgeMs: Long = MAX_SNAPSHOT_AGE_MS
    ): List<SourceCatalogSection> {
        if (preferences == null) return emptyList()
        val raw = preferences.getString("$SNAPSHOT_KEY_PREFIX$userId", null)
        if (raw.isNullOrBlank()) return emptyList()
        return deserialize(raw, nowMs = System.currentTimeMillis(), maxAgeMs = maxAgeMs)
    }

    fun save(
        preferences: SharedPreferences?,
        userId: String,
        sections: List<SourceCatalogSection>
    ) {
        if (preferences == null) return
        val nonEmpty = sections.filter { it.items.isNotEmpty() }
        if (nonEmpty.isEmpty()) return
        val serialized = serialize(nonEmpty, timestampMs = System.currentTimeMillis())
        preferences.edit()
            .putString("$SNAPSHOT_KEY_PREFIX$userId", serialized)
            .apply()
    }

    fun clear(preferences: SharedPreferences?, userId: String) {
        preferences?.edit()?.remove("$SNAPSHOT_KEY_PREFIX$userId")?.apply()
    }

    internal fun serialize(
        sections: List<SourceCatalogSection>,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val sectionsArr = JSONArray()
        for (sec in sections) {
            val secObj = JSONObject().apply {
                put("sourceId", sec.sourceId)
                put("sourceName", sec.sourceName)
                put("sourceUrl", sec.sourceUrl)
                put("category", sec.category)
                put("accentHex", sec.accentHex)
                put("isCustom", sec.isCustom)
            }
            val itemsArr = JSONArray()
            sec.items.take(MAX_ITEMS_PER_SECTION).forEach { item ->
                itemsArr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("posterUrl", item.posterUrl)
                        put("detailUrl", item.detailUrl)
                        put("directStreamUrl", item.directStreamUrl)
                        put("sourceId", item.sourceId)
                        put("sourceName", item.sourceName)
                        put("category", item.category)
                        put("mediaType", item.mediaType.wireValue)
                        put("year", item.year)
                        put("synopsis", item.synopsis.take(240))
                        put("useDesktopMode", item.useDesktopMode)
                    }
                )
            }
            secObj.put("items", itemsArr)
            sectionsArr.put(secObj)
        }
        return JSONObject()
            .put("savedAt", timestampMs)
            .put("sections", sectionsArr)
            .toString()
    }

    internal fun deserialize(
        rawJson: String,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = MAX_SNAPSHOT_AGE_MS
    ): List<SourceCatalogSection> {
        return runCatching {
            val root = JSONObject(rawJson)
            val savedAt = root.optLong("savedAt", 0L)
            if (savedAt <= 0L || (nowMs - savedAt) > maxAgeMs) {
                return@runCatching emptyList()
            }
            val sectionsArr = root.optJSONArray("sections") ?: return@runCatching emptyList()
            val out = ArrayList<SourceCatalogSection>(sectionsArr.length())
            for (i in 0 until sectionsArr.length()) {
                val secObj = sectionsArr.optJSONObject(i) ?: continue
                val itemsArr = secObj.optJSONArray("items") ?: JSONArray()
                val items = ArrayList<CatalogMediaItem>(itemsArr.length())
                for (j in 0 until itemsArr.length()) {
                    val itemObj = itemsArr.optJSONObject(j) ?: continue
                    val title = itemObj.optString("title").trim()
                    val detailUrl = itemObj.optString("detailUrl").trim()
                    if (title.isBlank() || detailUrl.isBlank()) continue
                    items.add(
                        CatalogMediaItem(
                            id = itemObj.optString("id"),
                            title = title,
                            posterUrl = itemObj.optString("posterUrl"),
                            detailUrl = detailUrl,
                            directStreamUrl = itemObj.optString("directStreamUrl"),
                            sourceId = itemObj.optString("sourceId"),
                            sourceName = itemObj.optString("sourceName"),
                            category = itemObj.optString("category"),
                            mediaType = MediaType.fromWire(itemObj.optString("mediaType")),
                            year = itemObj.optString("year"),
                            synopsis = itemObj.optString("synopsis"),
                            useDesktopMode = itemObj.optBoolean("useDesktopMode", true)
                        )
                    )
                }
                if (items.isNotEmpty()) {
                    out.add(
                        SourceCatalogSection(
                            sourceId = secObj.optString("sourceId"),
                            sourceName = secObj.optString("sourceName"),
                            sourceUrl = secObj.optString("sourceUrl"),
                            category = secObj.optString("category"),
                            accentHex = secObj.optString("accentHex", "#E50914"),
                            isCustom = secObj.optBoolean("isCustom", true),
                            items = items,
                            errorMessage = null
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }
}
