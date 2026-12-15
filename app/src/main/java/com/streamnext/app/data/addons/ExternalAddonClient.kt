package com.streamnext.app.data.addons

import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Cliente universal para fuentes modulares externas:
 * 1. Addons protocolo Stremio (`manifest.json` -> `/catalog`, `/meta`, `/stream`).
 * 2. Catálogos JSON simples (listas de películas/series/canales con enlaces directos).
 * 3. Listas M3U / M3U8 (`#EXTM3U` / `#EXTINF` con tvg-logo, group-title y stream directo).
 */
class ExternalAddonClient(
    private val fetcher: WebPageFetcher
) {
    data class ParsedAddonItemRef(
        val addonId: String,
        val mediaTypeWire: String,
        val externalItemId: String
    )

    suspend fun inspectAndCreateAddon(rawUrl: String): Result<ExternalAddonConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedInput = UrlValidator.normalizeAndValidate(rawUrl)
                ?: throw IllegalArgumentException("URL inválida. Usa un enlace http:// o https:// válido.")

            val sanitized = MediaUrlSanitizer.sanitizeMediaUrl(normalizedInput)
            val body = fetcher.fetchHttpFast(
                url = sanitized,
                useDesktopMode = true,
                referer = null,
                allowWebViewFallback = false
            ).trim()

            if (body.isBlank()) {
                throw IllegalStateException("El enlace devolvió una respuesta vacía.")
            }

            // 1. Detect M3U / M3U8 playlist
            val lowerUrl = sanitized.lowercase(Locale.ROOT)
            val looksM3uBody = body.startsWith("#EXTM3U", ignoreCase = true) ||
                body.contains("#EXTINF:", ignoreCase = true)
            if (looksM3uBody || (lowerUrl.contains(".m3u") && !body.startsWith("{") && !body.startsWith("["))) {
                val parsedItems = parseM3uEntries(body, "temp", "Lista M3U")
                if (parsedItems.isEmpty()) {
                    throw IllegalStateException("La lista M3U no contiene canales ni enlaces reproducibles.")
                }
                val hostLabel = MediaUrlSanitizer.extractHostSafely(sanitized)
                    .removePrefix("www.")
                    .substringBefore('.')
                    .replaceFirstChar { it.uppercase() }
                    .ifBlank { "Lista M3U" }
                val cleanId = sanitizeId("m3u_${hostLabel}_${sanitized.hashCode().toUInt()}")
                return@runCatching ExternalAddonConfig(
                    id = cleanId,
                    name = "$hostLabel M3U (${parsedItems.size})",
                    baseUrl = sanitized,
                    manifestUrl = sanitized,
                    type = ExternalAddonType.M3U_PLAYLIST,
                    version = "M3U",
                    description = "${parsedItems.size} canales/enlaces directos listos para reproducir.",
                    supportsCatalog = true,
                    supportsSearch = true,
                    supportsMeta = false,
                    supportsStreams = true,
                    accentHex = "#10B981"
                )
            }

            // 2. Detect Stremio manifest.json
            if (body.startsWith("{")) {
                val obj = JSONObject(body)
                val isStremioManifest = obj.has("id") && obj.has("name") &&
                    (obj.has("resources") || obj.has("catalogs") || sanitized.endsWith("manifest.json", ignoreCase = true))
                if (isStremioManifest) {
                    return@runCatching parseStremioManifest(obj, sanitized)
                }

                // 3. Detect Simple JSON Catalog object ({ items/movies/series/channels: [...] })
                val itemsArray = extractSimpleJsonArray(obj)
                if (itemsArray != null && itemsArray.length() > 0) {
                    val name = obj.optString("name").ifBlank {
                        obj.optString("title").ifBlank {
                            MediaUrlSanitizer.extractHostSafely(sanitized).removePrefix("www.").ifBlank { "Catálogo JSON" }
                        }
                    }
                    val cleanId = sanitizeId("json_${name}_${sanitized.hashCode().toUInt()}")
                    return@runCatching ExternalAddonConfig(
                        id = cleanId,
                        name = name,
                        baseUrl = sanitized,
                        manifestUrl = sanitized,
                        type = ExternalAddonType.SIMPLE_JSON,
                        version = obj.optString("version", "1.0"),
                        description = obj.optString("description").ifBlank {
                            "${itemsArray.length()} títulos en catálogo JSON externo."
                        },
                        supportsCatalog = true,
                        supportsSearch = true,
                        supportsMeta = false,
                        supportsStreams = true,
                        accentHex = "#38BDF8"
                    )
                }
            }

            // 4. Detect root JSON array catalog ([ { title, url/streamUrl, ... } ])
            if (body.startsWith("[")) {
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    val hostLabel = MediaUrlSanitizer.extractHostSafely(sanitized)
                        .removePrefix("www.")
                        .ifBlank { "Catálogo JSON" }
                    val cleanId = sanitizeId("json_${hostLabel}_${sanitized.hashCode().toUInt()}")
                    return@runCatching ExternalAddonConfig(
                        id = cleanId,
                        name = hostLabel,
                        baseUrl = sanitized,
                        manifestUrl = sanitized,
                        type = ExternalAddonType.SIMPLE_JSON,
                        version = "1.0",
                        description = "${arr.length()} títulos en lista JSON.",
                        supportsCatalog = true,
                        supportsSearch = true,
                        supportsMeta = false,
                        supportsStreams = true,
                        accentHex = "#38BDF8"
                    )
                }
            }

            throw IllegalArgumentException(
                "Formato no reconocido. Introduce un manifest.json (Stremio), un catálogo JSON o una lista .m3u/.m3u8."
            )
        }
    }

    suspend fun fetchCatalog(addon: ExternalAddonConfig, maxItems: Int = 60): List<CatalogMediaItem> =
        withContext(Dispatchers.IO) {
            when (addon.type) {
                ExternalAddonType.M3U_PLAYLIST -> {
                    val text = fetcher.fetchHttpFast(addon.manifestUrl, useDesktopMode = true, allowWebViewFallback = false)
                    parseM3uEntries(text, addon.descriptorSourceId, addon.name).take(maxItems)
                }
                ExternalAddonType.SIMPLE_JSON -> {
                    val text = fetcher.fetchHttpFast(addon.manifestUrl, useDesktopMode = true, allowWebViewFallback = false)
                    parseSimpleJsonCatalog(text, addon).take(maxItems)
                }
                ExternalAddonType.STREMIO_JSON -> {
                    val collected = mutableListOf<CatalogMediaItem>()
                    val seen = HashSet<String>()
                    val targetCatalogs = addon.catalogs.take(3)
                    for (cat in targetCatalogs) {
                        val endpoint = "${addon.baseUrl.trimEnd('/')}/catalog/${encodeSegment(cat.type)}/${encodeSegment(cat.id)}.json"
                        val jsonText = runCatching {
                            fetcher.fetchHttpFast(endpoint, useDesktopMode = true, allowWebViewFallback = false)
                        }.getOrNull() ?: continue
                        val parsed = parseStremioMetasResponse(jsonText, addon, cat.type)
                        parsed.forEach { item ->
                            if (seen.add(item.detailUrl)) collected.add(item)
                        }
                        if (collected.size >= maxItems) break
                    }
                    collected.take(maxItems)
                }
            }
        }

    suspend fun searchAddon(addon: ExternalAddonConfig, query: String): List<CatalogMediaItem> =
        withContext(Dispatchers.IO) {
            val trimmedQuery = query.trim()
            if (trimmedQuery.isBlank()) return@withContext emptyList()
            when (addon.type) {
                ExternalAddonType.M3U_PLAYLIST, ExternalAddonType.SIMPLE_JSON -> {
                    val allItems = runCatching { fetchCatalog(addon, maxItems = 300) }.getOrDefault(emptyList())
                    allItems.filter { item ->
                        com.streamnext.app.data.extractor.WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, trimmedQuery)
                    }.take(40)
                }
                ExternalAddonType.STREMIO_JSON -> {
                    val results = mutableListOf<CatalogMediaItem>()
                    val seen = HashSet<String>()
                    val searchableCatalogs = addon.catalogs.filter { it.supportsSearch }
                        .ifEmpty { addon.catalogs.take(2) }
                        .take(3)
                    val encodedQuery = URLEncoder.encode(trimmedQuery, "UTF-8").replace("+", "%20")
                    for (cat in searchableCatalogs) {
                        val endpoint = "${addon.baseUrl.trimEnd('/')}/catalog/${encodeSegment(cat.type)}/${encodeSegment(cat.id)}/search=$encodedQuery.json"
                        val jsonText = runCatching {
                            fetcher.fetchHttpFast(endpoint, useDesktopMode = true, allowWebViewFallback = false)
                        }.getOrNull() ?: continue
                        val parsed = parseStremioMetasResponse(jsonText, addon, cat.type)
                        parsed.forEach { item ->
                            if (com.streamnext.app.data.extractor.WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, trimmedQuery) &&
                                seen.add(item.detailUrl)
                            ) {
                                results.add(item)
                            }
                        }
                    }
                    results.take(40)
                }
            }
        }

    suspend fun extractAddonDetail(
        addon: ExternalAddonConfig,
        item: CatalogMediaItem
    ): ExtractedMediaDetail = withContext(Dispatchers.IO) {
        if (addon.type != ExternalAddonType.STREMIO_JSON) {
            val direct = MediaUrlSanitizer.sanitizeMediaUrl(item.directStreamUrl.ifBlank { item.detailUrl })
            val streams = if (MediaUrlSanitizer.isValidPlayableUri(direct)) {
                listOf(
                    ExtractedStream(
                        label = "${addon.name} · Directo",
                        url = direct,
                        isDirectMedia = true,
                        refererUrl = MediaUrlSanitizer.extractOriginSafely(direct),
                        isVerified = true
                    )
                )
            } else {
                emptyList()
            }
            return@withContext ExtractedMediaDetail(
                item = item,
                fullSynopsis = item.synopsis.ifBlank { "Fuente externa: ${addon.name}" },
                backdropUrl = item.posterUrl,
                year = item.year,
                genres = listOf(item.category),
                streams = streams,
                episodes = emptyList()
            )
        }

        val ref = parseAddonDetailRef(item.detailUrl)
            ?: return@withContext ExtractedMediaDetail(
                item = item,
                fullSynopsis = item.synopsis,
                backdropUrl = item.posterUrl,
                year = item.year,
                genres = emptyList(),
                streams = emptyList(),
                episodes = emptyList()
            )

        var synopsis = item.synopsis
        var backdrop = item.posterUrl
        var year = item.year
        var genres = listOf(item.category)
        val episodes = mutableListOf<ExtractedEpisode>()

        if (addon.supportsMeta) {
            val metaUrl = "${addon.baseUrl.trimEnd('/')}/meta/${encodeSegment(ref.mediaTypeWire)}/${encodeSegment(ref.externalItemId)}.json"
            val metaBody = runCatching {
                fetcher.fetchHttpFast(metaUrl, useDesktopMode = true, allowWebViewFallback = false)
            }.getOrNull()
            if (!metaBody.isNullOrBlank()) {
                runCatching {
                    val meta = JSONObject(metaBody).optJSONObject("meta")
                    if (meta != null) {
                        synopsis = meta.optString("description").ifBlank { synopsis }
                        backdrop = meta.optString("background").ifBlank {
                            meta.optString("poster").ifBlank { backdrop }
                        }
                        year = meta.optString("releaseInfo").ifBlank { meta.optString("year").ifBlank { year } }
                        val genreArr = meta.optJSONArray("genres")
                        if (genreArr != null && genreArr.length() > 0) {
                            genres = (0 until genreArr.length())
                                .mapNotNull { genreArr.optString(it).takeIf(String::isNotBlank) }
                        }
                        val videosArr = meta.optJSONArray("videos")
                        if (videosArr != null) {
                            for (i in 0 until videosArr.length()) {
                                val v = videosArr.optJSONObject(i) ?: continue
                                val videoId = v.optString("id").trim()
                                if (videoId.isBlank()) continue
                                val seasonNum = v.optInt("season", 1).coerceAtLeast(1)
                                val epNum = v.optInt("episode", v.optInt("number", i + 1)).coerceAtLeast(1)
                                val epTitle = v.optString("title").ifBlank {
                                    v.optString("name").ifBlank { "Episodio $epNum" }
                                }
                                episodes.add(
                                    ExtractedEpisode(
                                        seasonNumber = seasonNum,
                                        episodeNumber = epNum,
                                        title = epTitle,
                                        detailUrl = buildAddonDetailRef(addon.id, ref.mediaTypeWire, videoId)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        val streams = if (addon.supportsStreams && episodes.isEmpty()) {
            fetchStremioStreams(addon, ref.mediaTypeWire, ref.externalItemId)
        } else {
            emptyList()
        }

        ExtractedMediaDetail(
            item = item.copy(
                mediaType = if (episodes.isNotEmpty() || ref.mediaTypeWire.equals("series", true)) {
                    MediaType.SERIES
                } else {
                    item.mediaType
                }
            ),
            fullSynopsis = synopsis,
            backdropUrl = backdrop,
            year = year,
            genres = genres,
            streams = streams,
            episodes = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
        )
    }

    suspend fun extractAddonStreamsForRef(detailOrEpisodeUrl: String): List<ExtractedStream> =
        withContext(Dispatchers.IO) {
            val ref = parseAddonDetailRef(detailOrEpisodeUrl) ?: return@withContext emptyList()
            val addon = ExternalAddonManager.findById(ref.addonId) ?: return@withContext emptyList()
            if (addon.type != ExternalAddonType.STREMIO_JSON || !addon.supportsStreams) {
                return@withContext emptyList()
            }
            fetchStremioStreams(addon, ref.mediaTypeWire, ref.externalItemId)
        }

    /**
     * Busca streams alternativos en todos los addons habilitados para el failover automático.
     */
    suspend fun findFailoverStreamsFromAddons(
        title: String,
        mediaType: MediaType,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ): List<ExtractedStream> = withContext(Dispatchers.IO) {
        val enabled = ExternalAddonManager.getEnabledAddons().filter { it.supportsStreams }
        if (enabled.isEmpty() || title.isBlank()) return@withContext emptyList()

        val normTarget = normalizeForMatch(title)
        val collected = mutableListOf<ExtractedStream>()

        for (addon in enabled.take(4)) {
            val candidates = runCatching { searchAddon(addon, title) }.getOrDefault(emptyList())
            val best = candidates.firstOrNull { cand ->
                val normCand = normalizeForMatch(cand.title)
                normCand == normTarget || normCand.contains(normTarget) || normTarget.contains(normCand)
            } ?: continue

            if (addon.type != ExternalAddonType.STREMIO_JSON) {
                val direct = MediaUrlSanitizer.sanitizeMediaUrl(best.directStreamUrl.ifBlank { best.detailUrl })
                if (MediaUrlSanitizer.isValidPlayableUri(direct)) {
                    collected.add(
                        ExtractedStream(
                            label = "${addon.name} · ${best.title.take(22)}",
                            url = direct,
                            isDirectMedia = true,
                            isVerified = true
                        )
                    )
                }
            } else {
                val ref = parseAddonDetailRef(best.detailUrl) ?: continue
                val streamId = if (mediaType == MediaType.SERIES && seasonNumber != null && episodeNumber != null) {
                    "${ref.externalItemId}:$seasonNumber:$episodeNumber"
                } else {
                    ref.externalItemId
                }
                val streams = fetchStremioStreams(addon, ref.mediaTypeWire, streamId)
                collected.addAll(streams.take(3))
            }
            if (collected.size >= 4) break
        }
        collected
    }

    private suspend fun fetchStremioStreams(
        addon: ExternalAddonConfig,
        typeWire: String,
        externalId: String
    ): List<ExtractedStream> {
        val streamUrl = "${addon.baseUrl.trimEnd('/')}/stream/${encodeSegment(typeWire)}/${encodeSegment(externalId)}.json"
        val body = runCatching {
            fetcher.fetchHttpFast(streamUrl, useDesktopMode = true, allowWebViewFallback = false)
        }.getOrNull() ?: return emptyList()

        return runCatching {
            val root = JSONObject(body)
            val arr = root.optJSONArray("streams") ?: return@runCatching emptyList()
            val out = mutableListOf<ExtractedStream>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val directUrl = s.optString("url").trim()
                val externalUrl = s.optString("externalUrl").trim()
                val candidateUrl = MediaUrlSanitizer.sanitizeMediaUrl(
                    directUrl.ifBlank { externalUrl }
                )
                if (!MediaUrlSanitizer.isValidPlayableUri(candidateUrl)) continue
                val isDirect = directUrl.isNotBlank()
                val titleText = s.optString("title").ifBlank { s.optString("description") }
                    .lineSequence().firstOrNull().orEmpty().trim()
                val nameText = s.optString("name").trim()
                val label = listOf(addon.name, nameText, titleText)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" · ")
                    .take(56)
                    .ifBlank { "${addon.name} #${i + 1}" }

                val headers = LinkedHashMap<String, String>()
                val proxyHeaders = s.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")
                    ?.optJSONObject("request")
                if (proxyHeaders != null) {
                    val keys = proxyHeaders.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = proxyHeaders.optString(k).trim()
                        if (k.isNotBlank() && v.isNotBlank()) {
                            headers[k] = v
                        }
                    }
                }
                val referer = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value.orEmpty()
                val origin = headers.entries.firstOrNull { it.key.equals("Origin", true) }?.value.orEmpty()
                val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty()

                out.add(
                    ExtractedStream(
                        label = label,
                        url = candidateUrl,
                        isDirectMedia = isDirect,
                        refererUrl = referer,
                        originUrl = origin,
                        userAgent = ua,
                        customHeaders = headers,
                        isVerified = isDirect
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun parseStremioManifest(obj: JSONObject, manifestUrl: String): ExternalAddonConfig {
        val rawId = obj.optString("id").trim().ifBlank { "stremio_${manifestUrl.hashCode().toUInt()}" }
        val name = obj.optString("name").trim().ifBlank { "Addon Stremio" }
        val version = obj.optString("version", "1.0.0")
        val description = obj.optString("description", "")
        val baseUrl = manifestUrl.removeSuffix("/manifest.json").removeSuffix("manifest.json").trimEnd('/')

        var supportsCatalog = false
        var supportsMeta = false
        var supportsStreams = false
        val resources = obj.optJSONArray("resources")
        if (resources != null) {
            for (i in 0 until resources.length()) {
                val entry = resources.opt(i)
                val resName = when (entry) {
                    is String -> entry
                    is JSONObject -> entry.optString("name")
                    else -> ""
                }.lowercase(Locale.ROOT)
                when (resName) {
                    "catalog" -> supportsCatalog = true
                    "meta" -> supportsMeta = true
                    "stream" -> supportsStreams = true
                }
            }
        }

        val catalogs = mutableListOf<AddonCatalogDef>()
        val catArr = obj.optJSONArray("catalogs")
        if (catArr != null) {
            for (i in 0 until catArr.length()) {
                val c = catArr.optJSONObject(i) ?: continue
                val type = c.optString("type").trim()
                val id = c.optString("id").trim()
                if (type.isBlank() || id.isBlank()) continue
                var hasSearch = false
                val extraArr = c.optJSONArray("extra")
                if (extraArr != null) {
                    for (e in 0 until extraArr.length()) {
                        val extraName = extraArr.optJSONObject(e)?.optString("name").orEmpty()
                        if (extraName.equals("search", ignoreCase = true)) {
                            hasSearch = true
                        }
                    }
                }
                val extraSupported = c.optJSONArray("extraSupported")
                if (!hasSearch && extraSupported != null) {
                    for (e in 0 until extraSupported.length()) {
                        if (extraSupported.optString(e).equals("search", ignoreCase = true)) {
                            hasSearch = true
                        }
                    }
                }
                catalogs.add(
                    AddonCatalogDef(
                        type = type,
                        id = id,
                        name = c.optString("name", id),
                        supportsSearch = hasSearch
                    )
                )
            }
        }

        if (catalogs.isNotEmpty()) supportsCatalog = true
        val supportsSearch = catalogs.any { it.supportsSearch } || supportsCatalog

        return ExternalAddonConfig(
            id = sanitizeId(rawId),
            name = name,
            baseUrl = baseUrl,
            manifestUrl = manifestUrl,
            type = ExternalAddonType.STREMIO_JSON,
            version = version,
            description = description.ifBlank { "Addon compatible con protocolo Stremio JSON." },
            supportsCatalog = supportsCatalog,
            supportsSearch = supportsSearch,
            supportsMeta = supportsMeta,
            supportsStreams = supportsStreams,
            catalogs = catalogs,
            accentHex = "#06B6D4"
        )
    }

    private fun parseStremioMetasResponse(
        jsonText: String,
        addon: ExternalAddonConfig,
        fallbackType: String
    ): List<CatalogMediaItem> = runCatching {
        val root = JSONObject(jsonText)
        val metas = root.optJSONArray("metas") ?: return@runCatching emptyList()
        val list = mutableListOf<CatalogMediaItem>()
        for (i in 0 until metas.length()) {
            val m = metas.optJSONObject(i) ?: continue
            val externalId = m.optString("id").trim()
            val title = m.optString("name").trim()
            if (externalId.isBlank() || title.isBlank()) continue
            val typeWire = m.optString("type", fallbackType).lowercase(Locale.ROOT)
            val mediaType = when (typeWire) {
                "series", "anime" -> MediaType.SERIES
                "tv", "channel" -> MediaType.LIVE
                else -> MediaType.MOVIE
            }
            val detailRef = buildAddonDetailRef(addon.id, typeWire, externalId)
            list.add(
                CatalogMediaItem(
                    id = "${addon.descriptorSourceId}_${externalId.hashCode()}",
                    title = title,
                    posterUrl = m.optString("poster"),
                    detailUrl = detailRef,
                    directStreamUrl = "",
                    sourceId = addon.descriptorSourceId,
                    sourceName = addon.name,
                    category = mediaType.displayLabel,
                    mediaType = mediaType,
                    year = m.optString("releaseInfo").ifBlank { m.optString("year") },
                    synopsis = m.optString("description"),
                    useDesktopMode = true,
                    qualityHint = "Addon"
                )
            )
        }
        list
    }.getOrDefault(emptyList())

    private fun parseSimpleJsonCatalog(
        jsonText: String,
        addon: ExternalAddonConfig
    ): List<CatalogMediaItem> = runCatching {
        val trimmed = jsonText.trim()
        val arr = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> extractSimpleJsonArray(JSONObject(trimmed)) ?: return@runCatching emptyList()
            else -> return@runCatching emptyList()
        }
        val items = mutableListOf<CatalogMediaItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").ifBlank { obj.optString("name") }.trim()
            val streamUrl = MediaUrlSanitizer.sanitizeMediaUrl(
                obj.optString("streamUrl")
                    .ifBlank { obj.optString("url") }
                    .ifBlank { obj.optString("videoUrl") }
            )
            if (title.isBlank() || !MediaUrlSanitizer.isValidPlayableUri(streamUrl)) continue
            val rawType = obj.optString("type", "movie").lowercase(Locale.ROOT)
            val mediaType = when {
                rawType.contains("serie") || rawType.contains("show") -> MediaType.SERIES
                rawType.contains("live") || rawType.contains("tv") -> MediaType.LIVE
                else -> MediaType.MOVIE
            }
            items.add(
                CatalogMediaItem(
                    id = "${addon.descriptorSourceId}_${i}_${title.hashCode()}",
                    title = title,
                    posterUrl = obj.optString("poster").ifBlank { obj.optString("posterUrl").ifBlank { obj.optString("logo") } },
                    detailUrl = streamUrl,
                    directStreamUrl = streamUrl,
                    sourceId = addon.descriptorSourceId,
                    sourceName = addon.name,
                    category = obj.optString("category").ifBlank { mediaType.displayLabel },
                    mediaType = mediaType,
                    year = obj.optString("year"),
                    synopsis = obj.optString("synopsis").ifBlank { obj.optString("description") },
                    useDesktopMode = true,
                    qualityHint = obj.optString("quality", "JSON HD")
                )
            )
        }
        items
    }.getOrDefault(emptyList())

    private fun extractSimpleJsonArray(obj: JSONObject): JSONArray? {
        val keys = listOf("items", "movies", "series", "channels", "catalog", "data", "videos")
        for (key in keys) {
            obj.optJSONArray(key)?.let { return it }
        }
        return null
    }

    internal fun parseM3uEntries(
        m3uText: String,
        sourceId: String,
        sourceName: String
    ): List<CatalogMediaItem> {
        val lines = m3uText.lines()
        val items = mutableListOf<CatalogMediaItem>()
        var pendingTitle = ""
        var pendingLogo = ""
        var pendingGroup = ""

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingLogo = M3U_LOGO_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
                pendingGroup = M3U_GROUP_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
                pendingTitle = line.substringAfterLast(',', "").trim()
                continue
            }
            if (line.startsWith("#")) continue
            val sanitized = MediaUrlSanitizer.sanitizeMediaUrl(line)
            if (MediaUrlSanitizer.isValidPlayableUri(sanitized)) {
                val title = pendingTitle.ifBlank {
                    sanitized.substringAfterLast('/').substringBefore('?').ifBlank { "Canal ${items.size + 1}" }
                }
                val lowerGroup = normalizeForMatch(pendingGroup)
                val mediaType = when {
                    lowerGroup.contains("pelic") || lowerGroup.contains("movie") || lowerGroup.contains("cine") -> MediaType.MOVIE
                    lowerGroup.contains("serie") || lowerGroup.contains("anime") -> MediaType.SERIES
                    else -> MediaType.LIVE
                }
                items.add(
                    CatalogMediaItem(
                        id = "${sourceId}_${items.size}_${sanitized.hashCode()}",
                        title = title,
                        posterUrl = pendingLogo,
                        detailUrl = sanitized,
                        directStreamUrl = sanitized,
                        sourceId = sourceId,
                        sourceName = sourceName,
                        category = pendingGroup.ifBlank { mediaType.displayLabel },
                        mediaType = mediaType,
                        year = "",
                        synopsis = if (pendingGroup.isNotBlank()) "Grupo: $pendingGroup" else "Enlace directo M3U",
                        useDesktopMode = true,
                        qualityHint = "M3U"
                    )
                )
            }
            pendingTitle = ""
            pendingLogo = ""
            pendingGroup = ""
        }
        return items
    }

    companion object {
        private val M3U_LOGO_REGEX = Regex("""tvg-logo="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val M3U_GROUP_REGEX = Regex("""group-title="([^"]+)"""", RegexOption.IGNORE_CASE)

        fun isAddonDetailRef(url: String): Boolean =
            url.startsWith(EXTERNAL_ADDON_DETAIL_SCHEME, ignoreCase = true)

        fun buildAddonDetailRef(addonId: String, mediaTypeWire: String, externalItemId: String): String {
            val encodedId = URLEncoder.encode(externalItemId, "UTF-8")
            return "$EXTERNAL_ADDON_DETAIL_SCHEME$addonId/$mediaTypeWire/$encodedId"
        }

        fun parseAddonDetailRef(url: String): ParsedAddonItemRef? {
            if (!isAddonDetailRef(url)) return null
            val rest = url.substring(EXTERNAL_ADDON_DETAIL_SCHEME.length)
            val parts = rest.split('/', limit = 3)
            if (parts.size < 3) return null
            val addonId = parts[0].trim()
            val typeWire = parts[1].trim()
            val decodedId = runCatching { URLDecoder.decode(parts[2], "UTF-8") }.getOrDefault(parts[2]).trim()
            if (addonId.isBlank() || typeWire.isBlank() || decodedId.isBlank()) return null
            return ParsedAddonItemRef(addonId, typeWire, decodedId)
        }

        private fun encodeSegment(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun sanitizeId(raw: String): String =
            raw.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9._-]"), "_")
                .take(48)
                .ifBlank { "addon_${System.currentTimeMillis()}" }

        private fun normalizeForMatch(text: String): String {
            val nfd = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
