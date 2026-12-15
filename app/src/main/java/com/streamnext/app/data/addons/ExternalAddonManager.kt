package com.streamnext.app.data.addons

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gestor persistente de Addons externos (Stremio JSON, Catálogos JSON y listas M3U/M3U8).
 * Totalmente local, ligero y sincronizado por StateFlow con Inicio, Búsqueda y Reproducción.
 */
object ExternalAddonManager {

    private const val PREFS_NAME = "streamnext_external_addons_v1"
    private const val KEY_ADDONS_JSON = "installed_addons_json"
    private const val KEY_PRESETS_SEEDED_V1 = "preset_addons_seeded_v1"

    private var prefs: SharedPreferences? = null

    private val _addonsFlow = MutableStateFlow<List<ExternalAddonConfig>>(emptyList())
    val addonsFlow: StateFlow<List<ExternalAddonConfig>> = _addonsFlow.asStateFlow()

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        _addonsFlow.value = parseAddonsJson(sp.getString(KEY_ADDONS_JSON, null))
        seedPresetAddonsOnce(sp)
    }

    /**
     * Preinstala los addons de fábrica UNA sola vez: si el usuario desinstala un
     * preset, la bandera evita que reaparezca. Los addons que el usuario ya tenía
     * (por id o por URL) nunca se duplican ni se sobrescriben.
     */
    private fun seedPresetAddonsOnce(sp: SharedPreferences) {
        if (sp.getBoolean(KEY_PRESETS_SEEDED_V1, false)) return
        val merged = PresetExternalAddons.mergeMissing(_addonsFlow.value)
        if (merged.size != _addonsFlow.value.size) {
            _addonsFlow.value = merged
            persist()
        }
        sp.edit().putBoolean(KEY_PRESETS_SEEDED_V1, true).apply()
    }

    fun getEnabledAddons(): List<ExternalAddonConfig> =
        _addonsFlow.value.filter { it.enabled }

    fun findById(addonId: String): ExternalAddonConfig? =
        _addonsFlow.value.firstOrNull { it.id == addonId }

    fun findByDescriptorSourceId(sourceId: String): ExternalAddonConfig? {
        if (!sourceId.startsWith(EXTERNAL_ADDON_SOURCE_PREFIX)) return null
        val addonId = sourceId.removePrefix(EXTERNAL_ADDON_SOURCE_PREFIX)
        return findById(addonId)
    }

    fun addOrUpdate(addon: ExternalAddonConfig) {
        _addonsFlow.update { current ->
            val filtered = current.filterNot {
                it.id == addon.id || it.manifestUrl.equals(addon.manifestUrl, ignoreCase = true)
            }
            listOf(addon) + filtered
        }
        persist()
    }

    fun setEnabled(addonId: String, enabled: Boolean) {
        _addonsFlow.update { list ->
            list.map { if (it.id == addonId) it.copy(enabled = enabled) else it }
        }
        persist()
    }

    fun remove(addonId: String) {
        _addonsFlow.update { list -> list.filterNot { it.id == addonId } }
        persist()
    }

    private fun persist() {
        val sp = prefs ?: return
        val arr = JSONArray()
        _addonsFlow.value.forEach { addon ->
            val catalogsArr = JSONArray()
            addon.catalogs.forEach { cat ->
                catalogsArr.put(
                    JSONObject().apply {
                        put("type", cat.type)
                        put("id", cat.id)
                        put("name", cat.name)
                        put("supportsSearch", cat.supportsSearch)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", addon.id)
                    put("name", addon.name)
                    put("baseUrl", addon.baseUrl)
                    put("manifestUrl", addon.manifestUrl)
                    put("type", addon.type.name)
                    put("version", addon.version)
                    put("description", addon.description)
                    put("supportsCatalog", addon.supportsCatalog)
                    put("supportsSearch", addon.supportsSearch)
                    put("supportsMeta", addon.supportsMeta)
                    put("supportsStreams", addon.supportsStreams)
                    put("catalogs", catalogsArr)
                    put("enabled", addon.enabled)
                    put("accentHex", addon.accentHex)
                    put("addedAtMs", addon.addedAtMs)
                }
            )
        }
        sp.edit().putString(KEY_ADDONS_JSON, arr.toString()).apply()
    }

    private fun parseAddonsJson(raw: String?): List<ExternalAddonConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val result = mutableListOf<ExternalAddonConfig>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val manifestUrl = obj.optString("manifestUrl").trim()
                if (id.isBlank() || manifestUrl.isBlank()) continue
                val catArr = obj.optJSONArray("catalogs")
                val catalogs = mutableListOf<AddonCatalogDef>()
                if (catArr != null) {
                    for (c in 0 until catArr.length()) {
                        val cObj = catArr.optJSONObject(c) ?: continue
                        val cType = cObj.optString("type").trim()
                        val cId = cObj.optString("id").trim()
                        if (cType.isNotBlank() && cId.isNotBlank()) {
                            catalogs.add(
                                AddonCatalogDef(
                                    type = cType,
                                    id = cId,
                                    name = cObj.optString("name", cId),
                                    supportsSearch = cObj.optBoolean("supportsSearch", false)
                                )
                            )
                        }
                    }
                }
                result.add(
                    ExternalAddonConfig(
                        id = id,
                        name = obj.optString("name", "Addon"),
                        baseUrl = obj.optString("baseUrl", manifestUrl),
                        manifestUrl = manifestUrl,
                        type = ExternalAddonType.fromName(obj.optString("type")),
                        version = obj.optString("version", "1.0.0"),
                        description = obj.optString("description"),
                        supportsCatalog = obj.optBoolean("supportsCatalog", true),
                        supportsSearch = obj.optBoolean("supportsSearch", true),
                        supportsMeta = obj.optBoolean("supportsMeta", false),
                        supportsStreams = obj.optBoolean("supportsStreams", true),
                        catalogs = catalogs,
                        enabled = obj.optBoolean("enabled", true),
                        accentHex = obj.optString("accentHex", "#06B6D4"),
                        addedAtMs = obj.optLong("addedAtMs", System.currentTimeMillis())
                    )
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    internal fun clearForTests() {
        _addonsFlow.value = emptyList()
        prefs?.edit()?.clear()?.apply()
    }
}
