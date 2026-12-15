package com.streamnext.app.data.cache

import android.content.SharedPreferences
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCatalogSection
import com.streamnext.app.features.XmltvParser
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

    // --- Guía XMLTV ya parseada (plan de pulido final) ---
    // El parseo en flujo es barato, pero con miles de canales repetirlo en
    // cada apertura no aporta: el resultado se guarda aquí (misma vida útil
    // de 12 h que el snapshot de catálogo) y se reutiliza tal cual.

    private const val GUIDE_KEY_PREFIX = "xmltv_guide_v1_"
    private const val MAX_GUIDE_PROGRAMS = 5_000

    fun saveGuide(
        preferences: SharedPreferences?,
        guideKey: String,
        programs: List<XmltvParser.GuideProgram>
    ) {
        if (preferences == null || programs.isEmpty()) return
        preferences.edit()
            .putString(
                "$GUIDE_KEY_PREFIX$guideKey",
                serializeGuide(programs, timestampMs = System.currentTimeMillis())
            )
            .apply()
    }

    fun loadGuide(
        preferences: SharedPreferences?,
        guideKey: String,
        maxAgeMs: Long = MAX_SNAPSHOT_AGE_MS
    ): List<XmltvParser.GuideProgram> {
        if (preferences == null) return emptyList()
        val raw = preferences.getString("$GUIDE_KEY_PREFIX$guideKey", null)
        if (raw.isNullOrBlank()) return emptyList()
        return deserializeGuide(raw, nowMs = System.currentTimeMillis(), maxAgeMs = maxAgeMs)
    }

    internal fun serializeGuide(
        programs: List<XmltvParser.GuideProgram>,
        timestampMs: Long
    ): String {
        val arr = JSONArray()
        programs.take(MAX_GUIDE_PROGRAMS).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("channel", p.channelId)
                    put("title", p.title)
                    put("desc", p.description.take(240))
                    put("start", p.startMs)
                    put("end", p.endMs)
                }
            )
        }
        return JSONObject().put("savedAt", timestampMs).put("programs", arr).toString()
    }

    internal fun deserializeGuide(
        rawJson: String,
        nowMs: Long,
        maxAgeMs: Long = MAX_SNAPSHOT_AGE_MS
    ): List<XmltvParser.GuideProgram> {
        return runCatching {
            val root = JSONObject(rawJson)
            val savedAt = root.optLong("savedAt", 0L)
            if (savedAt <= 0L || (nowMs - savedAt) > maxAgeMs) return@runCatching emptyList()
            val arr = root.optJSONArray("programs") ?: return@runCatching emptyList()
            val out = ArrayList<XmltvParser.GuideProgram>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val channel = o.optString("channel").trim()
                val title = o.optString("title").trim()
                if (channel.isBlank() || title.isBlank()) continue
                out += XmltvParser.GuideProgram(
                    channelId = channel,
                    title = title,
                    description = o.optString("desc"),
                    startMs = o.optLong("start", 0L),
                    endMs = o.optLong("end", 0L)
                )
            }
            out
        }.getOrDefault(emptyList())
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
