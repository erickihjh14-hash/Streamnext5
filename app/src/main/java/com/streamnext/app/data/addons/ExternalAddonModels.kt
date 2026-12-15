package com.streamnext.app.data.addons

import androidx.compose.runtime.Immutable

const val EXTERNAL_ADDON_SOURCE_PREFIX = "addon_"
const val EXTERNAL_ADDON_DETAIL_SCHEME = "addon://"

enum class ExternalAddonType(val label: String, val badge: String) {
    STREMIO_JSON("Addon Stremio JSON", "Stremio"),
    SIMPLE_JSON("Catálogo JSON", "JSON"),
    M3U_PLAYLIST("Lista M3U / IPTV", "M3U");

    companion object {
        fun fromName(raw: String): ExternalAddonType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SIMPLE_JSON
    }
}

@Immutable
data class AddonCatalogDef(
    val type: String, // "movie", "series", "tv", "channel"
    val id: String,
    val name: String,
    val supportsSearch: Boolean = false
)

@Immutable
data class ExternalAddonConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val manifestUrl: String,
    val type: ExternalAddonType,
    val version: String = "1.0.0",
    val description: String = "",
    val supportsCatalog: Boolean = true,
    val supportsSearch: Boolean = true,
    val supportsMeta: Boolean = false,
    val supportsStreams: Boolean = true,
    val catalogs: List<AddonCatalogDef> = emptyList(),
    val enabled: Boolean = true,
    val accentHex: String = "#06B6D4",
    val addedAtMs: Long = System.currentTimeMillis()
) {
    val descriptorSourceId: String
        get() = "$EXTERNAL_ADDON_SOURCE_PREFIX$id"
}

@Immutable
sealed interface AddonInstallState {
    data object Idle : AddonInstallState
    data object Validating : AddonInstallState
    data class Success(val message: String) : AddonInstallState
    data class Error(val message: String) : AddonInstallState
}
