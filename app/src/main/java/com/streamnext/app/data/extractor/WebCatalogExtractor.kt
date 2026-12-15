package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.PresetStreamingProvider
import com.streamnext.app.data.model.SourceCategory
import com.streamnext.app.data.model.StreamingSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

data class ExtractionSourceDescriptor(
    val id: String,
    val name: String,
    val url: String,
    val category: String,
    val accentHex: String,
    val isCustom: Boolean = true,
    val useDesktopMode: Boolean = true,
    val itemSelector: String = "",
    val titleSelector: String = "",
    val posterSelector: String = "",
    val linkSelector: String = ""
) {
    companion object {
        fun fromCustom(source: StreamingSource) = ExtractionSourceDescriptor(
            id = source.id,
            name = source.name,
            url = source.url,
            category = source.category,
            accentHex = source.accentHex,
            isCustom = true,
            useDesktopMode = source.useDesktopMode,
            itemSelector = source.itemSelector,
            titleSelector = source.titleSelector,
            posterSelector = source.posterSelector,
            linkSelector = source.linkSelector
        )

        fun fromPreset(preset: PresetStreamingProvider) = ExtractionSourceDescriptor(
            id = preset.id,
            name = preset.name,
            url = preset.url,
            category = preset.category,
            accentHex = preset.accentHex,
            isCustom = false,
            useDesktopMode = preset.useDesktopMode
        )
    }
}

class WebCatalogExtractor(
    private val fetcher: WebPageFetcher = DefaultWebPageFetcher()
) {
    internal val webFetcher: WebPageFetcher
        get() = fetcher

    private val videoExtractor = VideoStreamExtractor(fetcher)

    private data class CachedEntry<V>(val value: V, val savedAtMs: Long)

    private class TimedLruCache<V>(
        private val maxEntries: Int,
        private val ttlMs: Long
    ) {
        private val map = object : LinkedHashMap<String, CachedEntry<V>>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry<V>>?): Boolean {
                return size > maxEntries
            }
        }

        @Synchronized
        fun get(key: String): V? {
            val entry = map[key] ?: return null
            if (System.currentTimeMillis() - entry.savedAtMs > ttlMs) {
                map.remove(key)
                return null
            }
            return entry.value
        }

        @Synchronized
        fun put(key: String, value: V) {
            map[key] = CachedEntry(value, System.currentTimeMillis())
        }

        @Synchronized
        fun clear() {
            map.clear()
        }
    }

    private val detailCache = TimedLruCache<ExtractedMediaDetail>(maxEntries = 80, ttlMs = DETAIL_CACHE_TTL_MS)
    private val episodeStreamsCache = TimedLruCache<List<ExtractedStream>>(maxEntries = 120, ttlMs = DETAIL_CACHE_TTL_MS)
    private val searchCache = TimedLruCache<List<CatalogMediaItem>>(maxEntries = 60, ttlMs = SEARCH_CACHE_TTL_MS)
    private val inFlightDetails = ConcurrentHashMap<String, Deferred<Result<ExtractedMediaDetail>>>()
    private val inFlightEpisodeStreams = ConcurrentHashMap<String, Deferred<Result<List<ExtractedStream>>>>()

    fun clearCache() {
        detailCache.clear()
        episodeStreamsCache.clear()
        searchCache.clear()
        fetcher.clearCache()
    }

    fun clearHttpCachePreservingCookies() {
        detailCache.clear()
        episodeStreamsCache.clear()
        searchCache.clear()
        fetcher.clearHttpCacheOnly()
    }

    fun hasCachedDetail(item: CatalogMediaItem): Boolean {
        val key = "${item.detailUrl.trim()}|${item.useDesktopMode}"
        return detailCache.get(key) != null
    }

    fun prewarmStream(stream: ExtractedStream) {
        if (!stream.url.startsWith("http", ignoreCase = true)) return
        val referer = stream.refererUrl.ifBlank { null }
        if (stream.isDirectMedia) {
            fetcher.prewarmStreamingConnection(stream.url, referer)
        } else {
            fetcher.prewarmConnection(stream.url, referer)
        }
    }

    /**
     * Resolves up to [maxEmbeds] non-direct embed candidates into direct playable streams in parallel
     * and prewarms the fastest direct connection so clicking Play starts near-instantly like CineCalidad.
     */
    suspend fun preResolveTopEmbedStreams(
        streams: List<ExtractedStream>,
        detailUrl: String,
        useDesktopMode: Boolean = true,
        maxEmbeds: Int = 2
    ): List<ExtractedStream> = withContext(Dispatchers.IO) {
        if (streams.isEmpty()) return@withContext emptyList()
        val alreadyDirect = streams.firstOrNull { it.isDirectMedia }
        if (alreadyDirect != null) {
            prewarmStream(alreadyDirect)
            return@withContext emptyList()
        }
        val embedTargets = streams
            .filter { !it.isDirectMedia && it.url.startsWith("http", ignoreCase = true) }
            .distinctBy { it.url }
            .take(maxEmbeds.coerceIn(1, 3))
        if (embedTargets.isEmpty()) return@withContext emptyList()

        CloudDirectExtractionEngine(fetcher).resolveFastestDirectStreams(
            candidates = embedTargets,
            detailUrl = detailUrl,
            useDesktopMode = useDesktopMode,
            maxRaced = maxEmbeds
        )
    }

    suspend fun prefetchMediaDetail(item: CatalogMediaItem): Boolean {
        if (item.detailUrl.isBlank()) return false
        if (item.directStreamUrl.isNotBlank() && VideoStreamExtractor.isDirectVideoUrl(item.directStreamUrl)) {
            fetcher.prewarmConnection(item.directStreamUrl, item.detailUrl.ifBlank { null })
            return true
        }
        if (hasCachedDetail(item)) return false
        val detail = runCatching { extractMediaDetail(item).getOrNull() }.getOrNull() ?: return false
        val direct = detail.streams.firstOrNull { it.isDirectMedia }
        if (direct != null) {
            prewarmStream(direct)
        } else if (detail.streams.isNotEmpty()) {
            val preResolved = preResolveTopEmbedStreams(detail.streams, item.detailUrl, item.useDesktopMode, maxEmbeds = 1)
            if (preResolved.any { it.isDirectMedia }) {
                val key = "${item.detailUrl.trim()}|${item.useDesktopMode}"
                val merged = VideoStreamExtractor.rankAndDeduplicateStreams(preResolved + detail.streams)
                detailCache.put(key, detail.copy(streams = merged))
            }
        }
        return true
    }

    suspend fun prefetchEpisodeStreams(
        episode: ExtractedEpisode,
        refererUrl: String,
        useDesktopMode: Boolean = true
    ) {
        if (episode.directStreamUrl.isNotBlank()) {
            fetcher.prewarmConnection(episode.directStreamUrl, refererUrl.ifBlank { null })
            return
        }
        if (episode.detailUrl.isBlank()) return
        val cacheKey = "${episode.detailUrl.trim()}|$useDesktopMode"
        val cached = episodeStreamsCache.get(cacheKey)
        if (cached != null) {
            cached.firstOrNull { it.isDirectMedia }?.let { prewarmStream(it) }
            return
        }
        runCatching {
            extractEpisodeStreams(episode, refererUrl, useDesktopMode).onSuccess { streams ->
                val direct = streams.firstOrNull { it.isDirectMedia }
                if (direct != null) {
                    prewarmStream(direct)
                } else if (streams.isNotEmpty()) {
                    val preResolved = preResolveTopEmbedStreams(streams, refererUrl, useDesktopMode, maxEmbeds = 1)
                    if (preResolved.any { it.isDirectMedia }) {
                        val merged = VideoStreamExtractor.rankAndDeduplicateStreams(preResolved + streams)
                        episodeStreamsCache.put(cacheKey, merged)
                    }
                }
            }
        }
    }

    suspend fun extractCatalog(
        source: ExtractionSourceDescriptor,
        searchQuery: String = ""
    ): Result<List<CatalogMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = source.url.trim()
            val lowerUrl = cleanUrl.lowercase()

            when {
                lowerUrl.contains("archive.org/") -> extractArchiveOrgCatalog(source, searchQuery, page = 1)
                lowerUrl.endsWith(".m3u") || lowerUrl.endsWith(".m3u8") -> {
                    val body = fetcher.fetchHttp(cleanUrl, source.useDesktopMode)
                    parseM3uPlaylist(body, source, searchQuery)
                }
                else -> extractUniversalWebsiteCatalog(source, searchQuery)
            }
        }
    }

    /**
     * Búsqueda directa en la web inspirada en StreamFlix (`Provider.search(query, page)`):
     * - Consulta endpoints de búsqueda reales con paginación.
     * - Usa caché breve en memoria para respuestas instantáneas al alternar filtros o pestañas.
     * - Propaga errores HTTP/red (ej. HTTP 409) para mostrar el diálogo/reintento de errores.
     */
    suspend fun searchSource(
        source: ExtractionSourceDescriptor,
        query: String,
        page: Int = 1
    ): Result<List<CatalogMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) {
                return@runCatching if (page <= 1) extractCatalog(source, "").getOrThrow() else emptyList()
            }

            val cacheKey = "${source.id}|${source.url.trim()}|${cleanQuery.lowercase()}|$page"
            searchCache.get(cacheKey)?.let { cached ->
                return@runCatching cached
            }

            val cleanUrl = source.url.trim()
            val lowerUrl = cleanUrl.lowercase()

            val rawResults = when {
                lowerUrl.contains("archive.org/") -> {
                    extractArchiveOrgCatalog(source, cleanQuery, page = page)
                }
                lowerUrl.endsWith(".m3u") || lowerUrl.endsWith(".m3u8") -> {
                    if (page > 1) emptyList()
                    else {
                        val body = fetcher.fetchHttp(cleanUrl, source.useDesktopMode)
                        parseM3uPlaylist(body, source, cleanQuery)
                    }
                }
                else -> {
                    extractWebsiteSearch(source, cleanQuery, page)
                }
            }

            val ordered = orderSearchResults(rawResults, cleanQuery)
            if (ordered.isNotEmpty()) {
                searchCache.put(cacheKey, ordered)
            }
            ordered
        }
    }

    /**
     * Detecta y ordena flujos directos o reproductores embebidos directamente desde el HTML activo del navegador.
     */
    fun extractStreamsFromBrowserHtml(
        html: String,
        pageUrl: String
    ): List<ExtractedStream> = videoExtractor.extractStreamsFromBrowserHtml(html, pageUrl)

    /**
     * Extrae películas, series o enlaces directos desde el HTML ya renderizado en el navegador web interno.
     */
    fun extractItemsFromHtml(
        html: String,
        pageUrl: String,
        sourceName: String,
        sourceId: String = "internal_browser",
        queryFilter: String = ""
    ): List<CatalogMediaItem> {
        if (html.isBlank()) return emptyList()
        if (html.trimStart().startsWith("#EXTM3U")) {
            val desc = ExtractionSourceDescriptor(
                id = sourceId,
                name = sourceName,
                url = pageUrl,
                category = SourceCategory.LIVE.label,
                accentHex = "#E50914"
            )
            return parseM3uPlaylist(html, desc, queryFilter)
        }
        val doc = Jsoup.parse(html, pageUrl)
        val descriptor = ExtractionSourceDescriptor(
            id = sourceId,
            name = sourceName,
            url = pageUrl,
            category = SourceCategory.MOVIES.label,
            accentHex = "#E50914"
        )
        val out = mutableListOf<CatalogMediaItem>()
        extractFromDocument(
            doc = doc,
            pageUrl = pageUrl,
            source = descriptor,
            searchQuery = queryFilter,
            out = out,
            seenUrls = hashSetOf(),
            minCardsPerSelector = 1
        )
        return if (queryFilter.isNotBlank()) orderSearchResults(out, queryFilter) else out
    }

    suspend fun extractMediaDetail(
        item: CatalogMediaItem,
        sourceSelectors: ExtractionSourceDescriptor? = null
    ): Result<ExtractedMediaDetail> = withContext(Dispatchers.IO) {
        if (item.directStreamUrl.isNotBlank() && VideoStreamExtractor.isDirectVideoUrl(item.directStreamUrl)) {
            return@withContext Result.success(
                ExtractedMediaDetail(
                    item = item,
                    fullSynopsis = item.synopsis.ifBlank { "Transmisión directa extraída de ${item.sourceName}." },
                    backdropUrl = item.posterUrl,
                    year = item.year,
                    genres = listOf(item.category),
                    streams = listOf(
                        ExtractedStream(
                            label = VideoStreamExtractor.streamLabelForUrl(item.directStreamUrl, "Reproducción Directa"),
                            url = item.directStreamUrl,
                            isDirectMedia = true,
                            refererUrl = item.detailUrl
                        )
                    ),
                    episodes = emptyList()
                )
            )
        }

        val cacheKey = "${item.detailUrl.trim()}|${item.useDesktopMode}"
        detailCache.get(cacheKey)?.let { cached ->
            return@withContext Result.success(
                cached.copy(
                    item = cached.item.copy(
                        id = item.id.ifBlank { cached.item.id },
                        title = item.title.ifBlank { cached.item.title },
                        posterUrl = item.posterUrl.ifBlank { cached.item.posterUrl },
                        sourceId = item.sourceId.ifBlank { cached.item.sourceId },
                        sourceName = item.sourceName.ifBlank { cached.item.sourceName }
                    )
                )
            )
        }

        inFlightDetails[cacheKey]?.let { existing ->
            val joined = runCatching { existing.await() }.getOrNull()
            if (joined != null && joined.isSuccess) return@withContext joined
        }

        coroutineScope {
            val deferred = async {
                runCatching {
                    val lowerDetail = item.detailUrl.lowercase()
                    val detail = when {
                        lowerDetail.contains("archive.org/details/") -> extractArchiveOrgDetail(item)
                        lowerDetail.contains("/videos/watch/") || lowerDetail.contains("/w/") -> extractPeerTubeOrHtmlDetail(item)
                        else -> extractHtmlDetail(item)
                    }
                    // NO cachear detalles sin ningún directo: son embeds sin
                    // resolver (p. ej. la extracción cortó por presupuesto) y
                    // cachearlos hacía que cada toque reprodujera esos embeds
                    // muertos durante 15 min. Re-extraer siempre es más lento
                    // pero correcto; con directo (o episodios) sí se cachea.
                    if (detail.streams.any { it.isDirectMedia } || detail.episodes.isNotEmpty()) {
                        detailCache.put(cacheKey, detail)
                    }
                    detail
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }
            }
            val prev = inFlightDetails.putIfAbsent(cacheKey, deferred)
            val activeDeferred = prev ?: deferred
            if (prev != null) {
                deferred.cancel()
            }
            try {
                activeDeferred.await()
            } finally {
                if (inFlightDetails[cacheKey] === activeDeferred) {
                    inFlightDetails.remove(cacheKey, activeDeferred)
                }
            }
        }
    }

    suspend fun extractEpisodeStreams(
        episode: ExtractedEpisode,
        refererUrl: String,
        useDesktopMode: Boolean = true
    ): Result<List<ExtractedStream>> = withContext(Dispatchers.IO) {
        if (episode.directStreamUrl.isNotBlank()) {
            return@withContext Result.success(
                listOf(
                    ExtractedStream(
                        label = VideoStreamExtractor.streamLabelForUrl(episode.directStreamUrl, episode.title),
                        url = episode.directStreamUrl,
                        isDirectMedia = VideoStreamExtractor.isDirectVideoUrl(episode.directStreamUrl),
                        refererUrl = refererUrl
                    )
                )
            )
        }
        val cacheKey = "${episode.detailUrl.trim()}|$useDesktopMode"
        episodeStreamsCache.get(cacheKey)?.let { cached ->
            return@withContext Result.success(cached)
        }

        inFlightEpisodeStreams[cacheKey]?.let { existing ->
            val joined = runCatching { existing.await() }.getOrNull()
            if (joined != null && joined.isSuccess) return@withContext joined
        }

        coroutineScope {
            val deferred = async {
                runCatching {
                    val primaryOrigin = extractOrigin(episode.detailUrl)
                    val epSuffix = if (primaryOrigin.isNotBlank()) episode.detailUrl.removePrefix(primaryOrigin) else ""
                    val candidateEpUrls = buildList {
                        add(episode.detailUrl)
                        if (primaryOrigin.isNotBlank()) {
                            mirrorOriginsFor(primaryOrigin)
                                .sortedByDescending { HostHealthTracker.healthScoreBonus(it) }
                                .take(3)
                                .forEach { mirrorOrigin ->
                                    val mirrorUrl = mirrorOrigin.trimEnd('/') + if (epSuffix.startsWith("/")) epSuffix else "/$epSuffix"
                                    if (mirrorUrl != episode.detailUrl) add(mirrorUrl)
                                }
                        }
                    }

                    var lastErr: Throwable? = null
                    var bestStreams: List<ExtractedStream> = emptyList()

                    for (epCandidateUrl in candidateEpUrls) {
                        var candidateReferer = refererUrl
                        if (candidateReferer.startsWith(primaryOrigin) && epCandidateUrl != episode.detailUrl) {
                            val candOrigin = extractOrigin(epCandidateUrl)
                            if (candOrigin.isNotBlank()) {
                                candidateReferer = candOrigin + candidateReferer.removePrefix(primaryOrigin)
                            }
                        }
                        try {
                            var html = try {
                                fetcher.fetchHttp(epCandidateUrl, useDesktopMode, candidateReferer)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (challenge: SiteChallengeException) {
                                lastErr = challenge
                                continue
                            } catch (httpErr: Exception) {
                                val recovered = runCatching {
                                    fetcher.renderDomWithWebView(epCandidateUrl, useDesktopMode, candidateReferer)
                                }.getOrNull()
                                if (!recovered.isNullOrBlank() && !DefaultWebPageFetcher.detectInteractiveChallenge(200, recovered).first) {
                                    recovered
                                } else {
                                    lastErr = httpErr
                                    continue
                                }
                            }
                            var doc = Jsoup.parse(html, epCandidateUrl)
                            var streams = videoExtractor.extractStreams(doc, html, epCandidateUrl, useDesktopMode)

                            if (!VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(streams, epCandidateUrl)) {
                                val rendered = fetcher.renderDomWithWebView(epCandidateUrl, useDesktopMode, candidateReferer)
                                if (!rendered.isNullOrBlank() && !DefaultWebPageFetcher.detectInteractiveChallenge(200, rendered).first) {
                                    html = rendered
                                    doc = Jsoup.parse(rendered, epCandidateUrl)
                                    val renderedStreams = videoExtractor.extractStreams(doc, rendered, epCandidateUrl, useDesktopMode)
                                    if (renderedStreams.isNotEmpty()) {
                                        streams = (streams + renderedStreams).distinctBy { it.url }
                                    }
                                }
                            }

                            val validStreams = streams.filterNot {
                                VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epCandidateUrl)
                            }
                            if (validStreams.size > bestStreams.size) {
                                bestStreams = validStreams
                            }
                            if (VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(validStreams, epCandidateUrl)) {
                                HostHealthTracker.recordSuccess(epCandidateUrl)
                                break
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            HostHealthTracker.recordFailure(epCandidateUrl)
                            lastErr = t
                        }
                    }

                    if (bestStreams.isNotEmpty()) {
                        episodeStreamsCache.put(cacheKey, bestStreams)
                        bestStreams
                    } else if (lastErr != null) {
                        throw lastErr
                    } else {
                        emptyList()
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }
            }
            val prev = inFlightEpisodeStreams.putIfAbsent(cacheKey, deferred)
            val activeDeferred = prev ?: deferred
            if (prev != null) {
                deferred.cancel()
            }
            try {
                activeDeferred.await()
            } finally {
                if (inFlightEpisodeStreams[cacheKey] === activeDeferred) {
                    inFlightEpisodeStreams.remove(cacheKey, activeDeferred)
                }
            }
        }
    }

    // --- Universal Website Catalog Extractor ---

    private suspend fun extractUniversalWebsiteCatalog(
        source: ExtractionSourceDescriptor,
        searchQuery: String
    ): List<CatalogMediaItem> {
        val rawBody = fetcher.fetchHttp(source.url, source.useDesktopMode)
        if (rawBody.trimStart().startsWith("#EXTM3U")) {
            return parseM3uPlaylist(rawBody, source, searchQuery)
        }

        val doc = Jsoup.parse(rawBody, source.url)
        val origin = extractOrigin(source.url)

        // Check PeerTube instance
        val isPeerTube = rawBody.contains("PeerTube", ignoreCase = true) ||
            doc.selectFirst("meta[property='og:platform'][content*='PeerTube'], meta[name='generator'][content*='PeerTube']") != null
        if (isPeerTube && origin.isNotBlank()) {
            val peerTubeItems = runCatching {
                extractPeerTubeCatalog(origin, source, searchQuery)
            }.getOrNull()
            if (!peerTubeItems.isNullOrEmpty()) return peerTubeItems
        }

        val collected = mutableListOf<CatalogMediaItem>()
        val seenUrls = hashSetOf<String>()

        // StreamFlix Reborn (v1.7.253) fast HTTP-first preset catalog extraction
        extractStreamFlixPresetCatalog(
            origin = origin,
            doc = doc,
            rawBody = rawBody,
            source = source,
            searchQuery = searchQuery,
            out = collected,
            seenUrls = seenUrls
        )

        if (collected.size < 4) {
            extractFromDocument(doc, source.url, source, searchQuery, collected, seenUrls)
        }

        // Only spin up headless Chromium WebView on catalog home when HTTP extraction found zero ready items
        if (collected.isEmpty()) {
            val renderedHtml = fetcher.renderDomWithWebView(source.url, source.useDesktopMode)
            if (!renderedHtml.isNullOrBlank()) {
                val renderedDoc = Jsoup.parse(renderedHtml, source.url)
                extractStreamFlixPresetCatalog(
                    origin = origin,
                    doc = renderedDoc,
                    rawBody = renderedHtml,
                    source = source,
                    searchQuery = searchQuery,
                    out = collected,
                    seenUrls = seenUrls
                )
                if (collected.isEmpty()) {
                    extractFromDocument(renderedDoc, source.url, source, searchQuery, collected, seenUrls)
                }
            }
        }

        // If user searched globally and local items are scarce, probe site search endpoint (?s=query)
        if (searchQuery.isNotBlank() && collected.size < 4 && origin.isNotBlank()) {
            val encoded = URLEncoder.encode(searchQuery.trim(), "UTF-8")
            listOf("$origin/?s=$encoded", "$origin/search?q=$encoded").forEach { searchUrl ->
                if (collected.size < 12) {
                    runCatching {
                        val sHtml = fetcher.fetchHttp(searchUrl, source.useDesktopMode, referer = source.url)
                        val sDoc = Jsoup.parse(sHtml, searchUrl)
                        extractFromDocument(sDoc, searchUrl, source, searchQuery, collected, seenUrls)
                    }
                }
            }
        }

        // Auto-discover dedicated /peliculas and /series subsections only if primary home + preset extraction yielded fewer than 8 items
        if (searchQuery.isBlank() && collected.size < 8) {
            val sectionUrls = discoverMovieAndSeriesSectionUrls(doc, source.url)
            if (sectionUrls.isNotEmpty()) {
                coroutineScope {
                    sectionUrls.map { (sectionUrl, hintedType) ->
                        async {
                            runCatching {
                                val secHtml = fetcher.fetchHttp(
                                    url = sectionUrl,
                                    useDesktopMode = source.useDesktopMode,
                                    referer = source.url
                                )
                                val secDoc = Jsoup.parse(secHtml, sectionUrl)
                                val secItems = mutableListOf<CatalogMediaItem>()
                                extractFromDocument(
                                    doc = secDoc,
                                    pageUrl = sectionUrl,
                                    source = source,
                                    searchQuery = "",
                                    out = secItems,
                                    seenUrls = hashSetOf(),
                                    forcedMediaTypeHint = hintedType
                                )
                                secItems
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten()
                }.forEach { item ->
                    if (seenUrls.add(item.detailUrl)) {
                        collected.add(item)
                    }
                }
            }
        }

        // WordPress REST API fallback (including DooPlay/ToroPlay custom post types)
        if (collected.size < 4 && origin.isNotBlank()) {
            extractWordPressCatalog(origin, source, searchQuery).forEach { wpItem ->
                if (seenUrls.add(wpItem.detailUrl)) {
                    collected.add(wpItem)
                }
            }
        }

        return collected.take(60)
    }

    /**
     * Replica fielmente los extractores por familia de sitios predeterminados de StreamFlix Reborn (v1.7.253):
     * - Cuevana / PoseidonHD2 / Cuevana8 (`__NEXT_DATA__`, `/wp-api/v1/listing/...`, `.MovieList li.TPostMv`, `article.TPost`)
     * - SoloLatino / FlixLatam (`article.item`, `.items .item`, `div.poster`)
     * - PelisPlusHD / PelisPlusGo (`.Posters a.Posters-link`, `.Posters-img`)
     * - CineCalidad / SeriesFlix / PelisflixHD / Gnula (`.home_post_cont`, `.TPostMv article.TPost`, `.items article.item`)
     * - AnimeFLV / TioAnime / MonosChinos / JKAnime / HiAnime (`ul.ListAnimes article.Anime`, `.animes article.anime`, `.anime__item`, `.flw-item`)
     */
    internal suspend fun extractStreamFlixPresetCatalog(
        origin: String,
        doc: Document,
        rawBody: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        out: MutableList<CatalogMediaItem>,
        seenUrls: HashSet<String>
    ) {
        val host = extractHost(source.url).lowercase()
        val presetSlug = when {
            host.contains("cuevana") || host.contains("poseidon") -> "cuevana"
            host.contains("sololatino") || host.contains("flixlatam") -> "sololatino"
            host.contains("pelisplus") || host.contains("repelisplus") -> "pelisplus"
            host.contains("cinecalidad") || host.contains("seriesflix") || host.contains("pelisflix") ||
                host.contains("gnula") || host.contains("cine24h") || host.contains("repelishd") ||
                host.contains("pelisgratishd") || host.contains("seriesmetro") || host.contains("tioplus") ||
                host.contains("cinehax") || host.contains("pelispedia") || host.contains("pelis28") ||
                host.contains("miradetodo") || host.contains("pelisforte") || host.contains("verpelisgratis") ||
                host.contains("pelisplay") || host.contains("pelisplanet") || host.contains("verpelisonline") ||
                host.contains("pelislatinohd") || host.contains("seriespapaya") || host.contains("serieslan") ||
                host.contains("series24") -> "wp_cine"
            host.contains("doramas") || host.contains("pandrama") -> "doramas"
            host.contains("anime") || host.contains("henaojara") || host.contains("lacartoons") -> "anime"
            host.contains("tokyvideo") || host.contains("dailymotion") -> "video_portal"
            else -> ""
        }
        if (presetSlug.isEmpty()) return

        when (presetSlug) {
            "cuevana" -> {
                // 1. Try __NEXT_DATA__ primary props
                extractNextDataCatalogItems(doc, origin, source, seenUrls, out)
                if (searchQuery.isNotBlank()) {
                    out.retainAll { matchesQuery(it.title, searchQuery) }
                }

                // 2. Try Cuevana /wp-api/v1/listing/(movies|tvshows) JSON endpoints if HTML had few ready items (catalog pages only)
                val docLocLower = doc.location().lowercase()
                val isSearchDoc = docLocLower.contains("/search") || docLocLower.contains("?s=") || docLocLower.contains("?q=")
                if (out.size < 6 && origin.isNotBlank() && searchQuery.isBlank() && !isSearchDoc &&
                    (host.contains("cuevana") || rawBody.contains("/wp-api/v1"))
                ) {
                    val endpoints = listOf(
                        "$origin/wp-api/v1/listing/movies?page=1" to MediaType.MOVIE,
                        "$origin/wp-api/v1/listing/tvshows?page=1" to MediaType.SERIES
                    )
                    endpoints.forEach { (apiUrl, mType) ->
                        runCatching {
                            val jsonRaw = fetcher.fetchHttp(
                                url = apiUrl,
                                useDesktopMode = source.useDesktopMode,
                                referer = source.url
                            )
                            val root = JSONObject(jsonRaw)
                            val dataObj = root.optJSONObject("data")
                            val arr = root.optJSONArray("data")
                                ?: dataObj?.optJSONArray("posts")
                                ?: dataObj?.optJSONArray("results")
                                ?: dataObj?.optJSONArray("items")
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val obj = arr.optJSONObject(i) ?: continue
                                    val rawTitle = obj.optString("title").ifBlank { obj.optString("name") }.trim()
                                    val slug = obj.optString("slug").trim()
                                    val rawUrl = obj.optString("url").ifBlank { obj.optString("link") }.trim()
                                    val prefix = if (mType == MediaType.SERIES) "serie" else "pelicula"
                                    val detailUrl = when {
                                        rawUrl.startsWith("http", true) -> rawUrl
                                        rawUrl.startsWith("/") -> "$origin$rawUrl"
                                        slug.isNotBlank() -> "$origin/$prefix/$slug"
                                        else -> ""
                                    }
                                    if (rawTitle.length < 2 || detailUrl.isBlank()) continue
                                    val cleanTitle = cleanTitleText(rawTitle)
                                    val overview = obj.optString("overview").ifBlank { obj.optString("description") }
                                    if (cleanTitle.length < 2 || isJunkNavTitle(cleanTitle) ||
                                        isTrailerOrPromoMedia(cleanTitle, detailUrl, overview) ||
                                        !seenUrls.add(detailUrl)
                                    ) continue
                                    val rawPoster = obj.optString("poster").ifBlank { obj.optString("image") }.trim()
                                    val poster = when {
                                        rawPoster.startsWith("http", true) -> rawPoster
                                        rawPoster.startsWith("/") -> "$origin$rawPoster"
                                        else -> ""
                                    }
                                    out.add(
                                        CatalogMediaItem(
                                            id = "${source.id}_sf_cuev_${out.size}",
                                            title = cleanTitle,
                                            posterUrl = poster,
                                            detailUrl = detailUrl,
                                            sourceId = source.id,
                                            sourceName = source.name,
                                            category = source.category,
                                            mediaType = mType,
                                            year = extractYear("${obj.optString("year")} ${obj.optString("release_date")} $rawTitle"),
                                            synopsis = overview,
                                            useDesktopMode = source.useDesktopMode,
                                            qualityHint = extractQualityHintFromTexts(rawTitle, obj.optString("quality"))
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Cuevana / PoseidonHD2 DOM selectors
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        ".MovieList li.TPostMv",
                        "li.TPostMv",
                        "article.TPost",
                        ".TPost",
                        "article.item"
                    ),
                    forcedType = null,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "sololatino" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        "div.items article.item",
                        "article.item",
                        ".items .item",
                        ".TPostMv article.TPost",
                        ".owl-item .item"
                    ),
                    forcedType = null,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "pelisplus" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        ".Posters a.Posters-link",
                        "a.Posters-link",
                        ".listing-content .Posters > a",
                        "article.item"
                    ),
                    forcedType = null,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "wp_cine" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        "div.home_post_cont",
                        ".TPostMv article.TPost",
                        "article.TPost",
                        ".items article.item",
                        "article.post",
                        ".MovieList li",
                        ".movies-list .ml-item",
                        ".Posters a.Posters-link",
                        ".peliculas article",
                        "article.movie",
                        "article.serie"
                    ),
                    forcedType = null,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "doramas" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        ".ListAnimes article.Anime",
                        ".herald-lay-b",
                        ".items article.item",
                        "article.TPost",
                        ".doramas li",
                        ".moviesList .item",
                        ".card",
                        "article.post"
                    ),
                    forcedType = MediaType.SERIES,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "anime" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        "ul.ListAnimes article.Anime",
                        ".ListAnimes li",
                        ".animes article.anime",
                        "article.Anime",
                        ".anime__item",
                        ".flw-item",
                        ".caps li",
                        ".listado-anime article",
                        "article.serie-card",
                        "article.post"
                    ),
                    forcedType = MediaType.SERIES,
                    out = out,
                    seenUrls = seenUrls
                )
            }
            "video_portal" -> {
                extractPresetCardsWithSelectors(
                    doc = doc,
                    pageUrl = source.url,
                    source = source,
                    searchQuery = searchQuery,
                    selectors = listOf(
                        "article.video",
                        ".video-card",
                        ".videos-list li",
                        ".video-item",
                        "article"
                    ),
                    forcedType = MediaType.MOVIE,
                    out = out,
                    seenUrls = seenUrls
                )
            }
        }
    }

    private fun extractPresetCardsWithSelectors(
        doc: Document,
        pageUrl: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        selectors: List<String>,
        forcedType: MediaType?,
        out: MutableList<CatalogMediaItem>,
        seenUrls: HashSet<String>
    ) {
        for (selector in selectors) {
            val cards = doc.select(selector).filter { !isNavigationChrome(it) }
            if (cards.isEmpty()) continue
            cards.take(80).forEachIndexed { idx, card ->
                val linkEl = if (card.tagName() == "a") card else card.selectFirst("a[href]") ?: return@forEachIndexed
                val detailUrl = linkEl.absUrl("href")
                if (!isPlausibleMediaDetailUrl(detailUrl, pageUrl) || !seenUrls.add(detailUrl)) return@forEachIndexed

                val rawTitle = card.selectFirst("h3.Title, h2.Title, .Title, .title, .Posters-content p, .name, h3, h2, .entry-title")
                    ?.text()?.trim()
                    ?.ifBlank { extractCardTitle(card, linkEl) }
                    ?: extractCardTitle(card, linkEl)
                val qHint = extractQualityHintFromCard(card, rawTitle)
                val title = cleanTitleText(rawTitle)
                if (title.length < 2 || isJunkNavTitle(title) ||
                    isTrailerOrPromoMedia(title, detailUrl) ||
                    !matchesQuery(title, searchQuery)
                ) {
                    return@forEachIndexed
                }
                val poster = extractPosterFromCard(card)
                val direct = if (VideoStreamExtractor.isDirectVideoUrl(detailUrl)) detailUrl else ""
                out.add(
                    CatalogMediaItem(
                        id = "${source.id}_sf_${out.size}_$idx",
                        title = title,
                        posterUrl = poster,
                        detailUrl = detailUrl,
                        directStreamUrl = direct,
                        sourceId = source.id,
                        sourceName = source.name,
                        category = source.category,
                        mediaType = forcedType ?: classifyCardMediaType(card, title, detailUrl, source.category),
                        year = extractYear("${card.text()} $title"),
                        useDesktopMode = source.useDesktopMode,
                        qualityHint = qHint
                    )
                )
            }
            if (out.size >= 48) break
        }
    }

    private fun extractFromDocument(
        doc: Document,
        pageUrl: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        out: MutableList<CatalogMediaItem>,
        seenUrls: HashSet<String>,
        forcedMediaTypeHint: MediaType? = null,
        minCardsPerSelector: Int = 2
    ) {
        // 1. Direct downloadable/streamable media links (Apache/Nginx open directories)
        doc.select("a[href]").filter { VideoStreamExtractor.isDirectVideoUrl(it.absUrl("href")) }
            .forEachIndexed { idx, link ->
                val videoUrl = link.absUrl("href")
                if (videoUrl.isNotBlank() && seenUrls.add(videoUrl)) {
                    val rawLinkTitle = link.text().trim()
                        .ifBlank { videoUrl.substringAfterLast('/').substringBefore('?') }
                        .substringBeforeLast('.')
                        .replace("_", " ")
                        .replace("-", " ")
                    val qHint = extractQualityHintFromTexts(rawLinkTitle, videoUrl)
                    val rawTitle = cleanTitleText(rawLinkTitle)
                    if (rawTitle.isNotBlank() && !isTrailerOrPromoMedia(rawTitle, videoUrl) && matchesQuery(rawTitle, searchQuery)) {
                        out.add(
                            CatalogMediaItem(
                                id = "${source.id}_dir_${out.size}_$idx",
                                title = rawTitle,
                                posterUrl = "",
                                detailUrl = videoUrl,
                                directStreamUrl = videoUrl,
                                sourceId = source.id,
                                sourceName = source.name,
                                category = source.category,
                                mediaType = forcedMediaTypeHint ?: guessMediaType(rawTitle, videoUrl, source.category),
                                year = extractYear(rawTitle),
                                useDesktopMode = source.useDesktopMode,
                                qualityHint = qHint
                            )
                        )
                    }
                }
            }

        // 2. User-provided CSS selectors (if configured)
        if (source.itemSelector.isNotBlank()) {
            doc.select(source.itemSelector).forEachIndexed { idx, card ->
                val linkEl = if (source.linkSelector.isNotBlank()) {
                    card.selectFirst(source.linkSelector)
                } else {
                    card.selectFirst("a[href]") ?: if (card.tagName() == "a") card else null
                }
                val href = linkEl?.absUrl("href").orEmpty()
                if (href.startsWith("http", ignoreCase = true) && seenUrls.add(href)) {
                    val rawTitle = if (source.titleSelector.isNotBlank()) {
                        card.selectFirst(source.titleSelector)?.text()?.trim().orEmpty()
                    } else {
                        extractCardTitle(card, linkEl)
                    }
                    val qHint = extractQualityHintFromCard(card, rawTitle)
                    val title = cleanTitleText(rawTitle)
                    val poster = if (source.posterSelector.isNotBlank()) {
                        extractPosterFromElement(card.selectFirst(source.posterSelector))
                    } else {
                        extractPosterFromCard(card)
                    }
                    if (title.isNotBlank() && !isTrailerOrPromoMedia(title, href) && matchesQuery(title, searchQuery)) {
                        out.add(
                            CatalogMediaItem(
                                id = "${source.id}_css_${out.size}_$idx",
                                title = title,
                                posterUrl = poster,
                                detailUrl = href,
                                sourceId = source.id,
                                sourceName = source.name,
                                category = source.category,
                                mediaType = forcedMediaTypeHint ?: classifyCardMediaType(card, title, href, source.category),
                                year = extractYear(card.text()),
                                useDesktopMode = source.useDesktopMode,
                                qualityHint = qHint
                            )
                        )
                    }
                }
            }
            if (out.isNotEmpty()) return
        }

        // 3. Schema.org JSON-LD catalog entries
        extractJsonLdCatalog(doc, source, searchQuery).forEach { item ->
            if (!isTrailerOrPromoMedia(item.title, item.detailUrl) && seenUrls.add(item.detailUrl)) {
                out.add(
                    if (forcedMediaTypeHint != null) item.copy(mediaType = forcedMediaTypeHint) else item
                )
            }
        }

        // 4. Multi-container DOM card heuristics (collect across ALL matching containers on the page)
        val candidateSelectors = listOf(
            "article:has(a[href]):has(img)",
            ".TPost:has(a[href])",
            ".ml-item:has(a[href])",
            ".movie-card:has(a[href])",
            ".MovieList li:has(a[href])",
            ".pelicula:has(a[href])",
            ".movie:has(a[href])",
            ".film:has(a[href])",
            ".serie:has(a[href])",
            ".series:has(a[href])",
            ".video-item:has(a[href])",
            ".card:has(a[href]):has(img)",
            ".item:has(a[href]):has(img)",
            ".post:has(a[href]):has(img)",
            "li:has(a[href]):has(img)",
            "div:has(> a[href] > img)",
            "a[href]:has(img)"
        )

        for (selector in candidateSelectors) {
            val matched = doc.select(selector).filter { el -> !isNavigationChrome(el) }
            if (matched.size < minCardsPerSelector) continue

            matched.take(36).forEachIndexed { idx, card ->
                val linkEl = if (card.tagName() == "a") card else card.selectFirst("a[href]") ?: return@forEachIndexed
                val detailUrl = linkEl.absUrl("href")
                if (!isPlausibleMediaDetailUrl(detailUrl, pageUrl) || !seenUrls.add(detailUrl)) return@forEachIndexed

                val rawCardTitle = extractCardTitle(card, linkEl)
                val qHint = extractQualityHintFromCard(card, rawCardTitle)
                val title = cleanTitleText(rawCardTitle)
                if (title.length < 2 || isJunkNavTitle(title) || isTrailerOrPromoMedia(title, detailUrl) || !matchesQuery(title, searchQuery)) return@forEachIndexed

                val poster = extractPosterFromCard(card)
                val direct = if (VideoStreamExtractor.isDirectVideoUrl(detailUrl)) detailUrl else ""
                out.add(
                    CatalogMediaItem(
                        id = "${source.id}_dom_${out.size}_$idx",
                        title = title,
                        posterUrl = poster,
                        detailUrl = detailUrl,
                        directStreamUrl = direct,
                        sourceId = source.id,
                        sourceName = source.name,
                        category = source.category,
                        mediaType = forcedMediaTypeHint ?: classifyCardMediaType(card, title, detailUrl, source.category),
                        year = extractYear("${card.text()} $title"),
                        useDesktopMode = source.useDesktopMode,
                        qualityHint = qHint
                    )
                )
            }
            if (out.size >= 36) break
        }
    }

    private fun discoverMovieAndSeriesSectionUrls(
        doc: Document,
        rootUrl: String
    ): List<Pair<String, MediaType>> {
        val rootHost = extractHost(rootUrl)
        val found = mutableListOf<Pair<String, MediaType>>()
        val seen = hashSetOf(rootUrl.trimEnd('/'))

        val movieKeywords = listOf("pelicula", "peliculas", "movie", "movies", "cine", "films")
        val seriesKeywords = listOf("serie", "series", "tv-show", "tvshows", "tv", "anime", "novelas")

        doc.select("a[href]").forEach { link ->
            val href = link.absUrl("href").trimEnd('/')
            if (!href.startsWith("http") || extractHost(href) != rootHost || !seen.add(href)) return@forEach
            val path = runCatching { URI(href).path.lowercase() }.getOrDefault("")
            val text = link.text().lowercase()
            if (path.length > 48 || path.contains("login") || path.contains("tag/") || path.contains("author/")) {
                return@forEach
            }

            when {
                found.none { it.second == MediaType.MOVIE } &&
                    movieKeywords.any { kw -> path.contains("/$kw") || text == kw } -> {
                    found.add(href to MediaType.MOVIE)
                }
                found.none { it.second == MediaType.SERIES } &&
                    seriesKeywords.any { kw -> path.contains("/$kw") || text == kw } -> {
                    found.add(href to MediaType.SERIES)
                }
            }
        }
        return found.take(2)
    }

    private suspend fun extractWordPressCatalog(
        origin: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String
    ): List<CatalogMediaItem> = coroutineScope {
        val searchPart = if (searchQuery.isNotBlank()) {
            "&search=${URLEncoder.encode(searchQuery.trim(), "UTF-8")}"
        } else ""
        val endpoints = listOf(
            "movies" to MediaType.MOVIE,
            "peliculas" to MediaType.MOVIE,
            "tvshows" to MediaType.SERIES,
            "series" to MediaType.SERIES,
            "posts" to null
        )

        endpoints.map { (endpoint, forcedType) ->
            async {
                val wpUrl = "$origin/wp-json/wp/v2/$endpoint?_embed&per_page=18$searchPart"
                val body = runCatching { fetcher.fetchHttp(wpUrl, useDesktopMode = true) }.getOrDefault("")
                if (!body.trimStart().startsWith("[")) return@async emptyList<CatalogMediaItem>()

                val arr = runCatching { JSONArray(body) }.getOrNull() ?: return@async emptyList<CatalogMediaItem>()
                val batch = mutableListOf<CatalogMediaItem>()
                for (i in 0 until arr.length()) {
                    val post = arr.optJSONObject(i) ?: continue
                    val link = post.optString("link")
                    val title = cleanTitleText(
                        Jsoup.parse(post.optJSONObject("title")?.optString("rendered").orEmpty()).text()
                    )
                    if (link.isBlank() || title.isBlank()) continue
                    val excerpt = Jsoup.parse(post.optJSONObject("excerpt")?.optString("rendered").orEmpty()).text().trim()
                    if (isTrailerOrPromoMedia(title, link, excerpt)) continue
                    val mediaArr = post.optJSONObject("_embedded")?.optJSONArray("wp:featuredmedia")
                    val poster = mediaArr?.optJSONObject(0)?.optString("source_url").orEmpty()
                    batch.add(
                        CatalogMediaItem(
                            id = "${source.id}_wp_${endpoint}_${post.optLong("id", i.toLong())}",
                            title = title,
                            posterUrl = poster,
                            detailUrl = link,
                            sourceId = source.id,
                            sourceName = source.name,
                            category = source.category,
                            mediaType = forcedType ?: guessMediaType(title, link, source.category),
                            year = extractYear("$title $excerpt"),
                            synopsis = excerpt,
                            useDesktopMode = source.useDesktopMode
                        )
                    )
                }
                batch
            }
        }.awaitAll().flatten().take(48)
    }

    private suspend fun extractHtmlDetail(item: CatalogMediaItem): ExtractedMediaDetail {
        val primaryOrigin = extractOrigin(item.detailUrl)
        val suffix = if (primaryOrigin.isNotBlank()) item.detailUrl.removePrefix(primaryOrigin) else ""
        val candidateUrls = buildList {
            add(item.detailUrl)
            if (primaryOrigin.isNotBlank()) {
                mirrorOriginsFor(primaryOrigin)
                    .sortedByDescending { HostHealthTracker.healthScoreBonus(it) }
                    .take(3)
                    .forEach { mirrorOrigin ->
                        val mirrorUrl = mirrorOrigin.trimEnd('/') + if (suffix.startsWith("/")) suffix else "/$suffix"
                        if (mirrorUrl != item.detailUrl) add(mirrorUrl)
                    }
            }
        }

        val detailLowerUrl = item.detailUrl.lowercase()
        val baseSeriesHint = item.mediaType == MediaType.SERIES ||
            detailLowerUrl.contains("/serie") ||
            detailLowerUrl.contains("/series") ||
            detailLowerUrl.contains("/tvshow") ||
            detailLowerUrl.contains("/anime") ||
            detailLowerUrl.contains("/dorama") ||
            detailLowerUrl.contains("/tv/")

        var bestDetail: ExtractedMediaDetail? = null
        var bestScore = -1
        var firstError: Throwable? = null

        for (candidateUrl in candidateUrls) {
            var html: String? = null
            try {
                html = fetcher.fetchHttp(candidateUrl, item.useDesktopMode)
            } catch (e: CancellationException) {
                throw e
            } catch (challenge: SiteChallengeException) {
                val recovered = runCatching {
                    fetcher.renderDomWithWebView(candidateUrl, item.useDesktopMode)
                }.getOrNull()
                if (!recovered.isNullOrBlank() && !DefaultWebPageFetcher.detectInteractiveChallenge(200, recovered).first) {
                    html = recovered
                } else {
                    if (firstError == null) firstError = challenge
                    continue
                }
            } catch (httpErr: Exception) {
                val recovered = runCatching {
                    fetcher.renderDomWithWebView(candidateUrl, item.useDesktopMode)
                }.getOrNull()
                if (!recovered.isNullOrBlank() && !DefaultWebPageFetcher.detectInteractiveChallenge(200, recovered).first) {
                    html = recovered
                } else {
                    HostHealthTracker.recordFailure(candidateUrl)
                    if (firstError == null) firstError = httpErr
                    continue
                }
            }

            if (html.isNullOrBlank()) continue
            var rawHtml = html
            var doc = Jsoup.parse(rawHtml, candidateUrl)

            val itemPath = runCatching { URI(candidateUrl).path.orEmpty().trim('/') }.getOrDefault("")
            val canonicalHref = doc.selectFirst("link[rel=canonical]")?.absUrl("href").orEmpty()
            val canonicalPath = runCatching { URI(canonicalHref).path.orEmpty().trim('/') }.getOrDefault("")
            val pageHeading = doc.selectFirst("h1, meta[property=og:title]")
                ?.let { if (it.tagName() == "meta") it.attr("content") else it.text() }
                .orEmpty()
            val lowerHeading = "$pageHeading ${doc.title()}".lowercase()
            val hasPlayerOrVideoElements = doc.selectFirst(
                "iframe[src], iframe[data-src], video, source[src], [data-option], [data-embed], " +
                    "[data-video], [data-server], [data-iframe], [data-player], #player, .player, .reproductor"
            ) != null || rawHtml.contains(".m3u8", ignoreCase = true) || rawHtml.contains(".mp4", ignoreCase = true)
            val looksLikeNotFoundOrRedirectedHome = itemPath.length >= 4 && (
                lowerHeading.contains("404") ||
                    lowerHeading.contains("página no encontrada") ||
                    lowerHeading.contains("pagina no encontrada") ||
                    lowerHeading.contains("page not found") ||
                    (!hasPlayerOrVideoElements &&
                        canonicalHref.isNotBlank() &&
                        canonicalPath.isEmpty() &&
                        item.title.isNotBlank() &&
                        !matchesQueryTokens(lowerHeading, item.title) &&
                        rawHtml.length > 8_000)
                )

            val hasSeasonControlsInDom = doc.selectFirst(
                "#seasons, .seasons, .episodios, .episodes, .episode-list, .episodes-list, " +
                    ".se-c, .se-a, select#select-season, select[name*=season], select[id*=season], " +
                    "[data-season], [data-season-id], [class*=temporada], [class*=season], [role=tablist]"
            ) != null
            val hasStrongSeriesSchemaOrMarkers = rawHtml.contains("video.tv_show", ignoreCase = true) ||
                rawHtml.contains("\"@type\":\"TVSeries\"", ignoreCase = true) ||
                rawHtml.contains("\"@type\": \"TVSeries\"", ignoreCase = true) ||
                rawHtml.contains("tv_show", ignoreCase = true) ||
                Regex("""(?i)(temporada\s*\d+|season\s*\d+|\b1x0?1\b|\bs0?1e0?1\b|lista\s+de\s+episodios|ver\s+episodios)""")
                    .containsMatchIn(rawHtml.take(90_000))
            val hasSeasonMarkersInHtml = hasStrongSeriesSchemaOrMarkers ||
                rawHtml.contains("temporada", ignoreCase = true) ||
                rawHtml.contains("episodio", ignoreCase = true)
            val isLikelySeriesPage = baseSeriesHint ||
                hasSeasonControlsInDom ||
                hasStrongSeriesSchemaOrMarkers ||
                (hasSeasonMarkersInHtml && item.mediaType != MediaType.MOVIE)

            var streams = if (looksLikeNotFoundOrRedirectedHome) {
                emptyList()
            } else {
                videoExtractor.extractStreams(doc, rawHtml, candidateUrl, item.useDesktopMode)
            }
            var episodes = if (looksLikeNotFoundOrRedirectedHome) {
                emptyList()
            } else {
                extractPagedEpisodesAcrossPages(doc, candidateUrl, seriesTitle = item.title)
            }

            // Strategy 5a: Cuevana / WordPress FastAPI multi-season episode fallback
            if (!looksLikeNotFoundOrRedirectedHome && episodes.isEmpty()) {
                val fastApiEpisodes = extractCuevanaFastApiEpisodes(candidateUrl, rawHtml, seriesTitle = item.title)
                if (fastApiEpisodes.isNotEmpty()) {
                    episodes = fastApiEpisodes
                }
            }

            // Strategy 5b: JKAnime AJAX paginated episode loader (`/ajax/pagination_episodes/{id}/{page}`)
            if (!looksLikeNotFoundOrRedirectedHome && episodes.isEmpty()) {
                val jkEpisodes = extractJkAnimeAjaxEpisodes(doc, rawHtml, candidateUrl, seriesTitle = item.title)
                if (jkEpisodes.isNotEmpty()) {
                    episodes = jkEpisodes
                }
            }

            // Strategy 5c: DooPlay / ToroPlay WordPress AJAX multi-season loader
            if (!looksLikeNotFoundOrRedirectedHome) {
                val ajaxSeasonEpisodes = extractWordPressAjaxSeasonEpisodes(
                    doc = doc,
                    pageUrl = candidateUrl,
                    seriesTitle = item.title,
                    existingEpisodes = episodes
                )
                if (ajaxSeasonEpisodes.isNotEmpty()) {
                    episodes = sortAndDeduplicateEpisodes(episodes + ajaxSeasonEpisodes)
                }
            }

            // Strategy 5d: 1-hop Watch/Player CTA follow (Gnula, RePelis, PelisGratisHD, MiraDeTodo, CineHax, VerPelisOnline)
            if (!looksLikeNotFoundOrRedirectedHome &&
                !VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(streams, candidateUrl)
            ) {
                val watchStreams = followWatchCtaLinksOneHop(doc, candidateUrl, item.useDesktopMode)
                if (watchStreams.isNotEmpty()) {
                    streams = VideoStreamExtractor.rankAndDeduplicateStreams(streams + watchStreams)
                }
            }

            // Detect multi-season controls where static HTML only populated 0 or 1 season
            val seasonTriggerCount = doc.select(
                "select#select-season option, select[name*=season] option, select[id*=season] option, " +
                    "[data-season], [data-season-id], .se-q, .season-btn, .seasons li"
            ).size
            val loadedSeasonCount = episodes.map { it.seasonNumber }.distinct().size
            val missingMultiSeasonTabs = isLikelySeriesPage && seasonTriggerCount > 1 && loadedSeasonCount <= 1

            // Invoke WebView DOM + interactive season automation if episodes are missing, multi-season tabs need clicking, or usable streams are missing
            val hasUsableStreamsNow = VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(streams, candidateUrl)
            val needsWebViewRender = !looksLikeNotFoundOrRedirectedHome && (
                (isLikelySeriesPage && (episodes.isEmpty() || missingMultiSeasonTabs)) || !hasUsableStreamsNow
            )
            if (needsWebViewRender) {
                val snapshot = if (isLikelySeriesPage) {
                    runCatching {
                        fetcher.renderDynamicDetailWithWebView(candidateUrl, item.useDesktopMode)
                    }.getOrElse { WebViewDynamicSnapshot(html = null) }
                } else {
                    WebViewDynamicSnapshot(
                        html = runCatching { fetcher.renderDomWithWebView(candidateUrl, item.useDesktopMode) }.getOrNull()
                    )
                }
                val rendered = snapshot.html
                val renderedValid = !rendered.isNullOrBlank() &&
                    !DefaultWebPageFetcher.detectInteractiveChallenge(200, rendered).first
                if (renderedValid && rendered != null) {
                    rawHtml = rendered
                    doc = Jsoup.parse(rendered, candidateUrl)
                    val renderedStreams = videoExtractor.extractStreams(doc, rendered, candidateUrl, item.useDesktopMode)
                    if (renderedStreams.isNotEmpty()) {
                        streams = VideoStreamExtractor.rankAndDeduplicateStreams(streams + renderedStreams)
                    }
                    val renderedEpisodes = extractEpisodesFromDocument(doc, candidateUrl, seriesTitle = item.title)
                    if (renderedEpisodes.isNotEmpty()) {
                        episodes = sortAndDeduplicateEpisodes(episodes + renderedEpisodes)
                    }
                    if (episodes.isEmpty()) {
                        val fastApiEpisodes = extractCuevanaFastApiEpisodes(candidateUrl, rendered, seriesTitle = item.title)
                        if (fastApiEpisodes.isNotEmpty()) {
                            episodes = fastApiEpisodes
                        }
                    }
                    val renderedAjaxEpisodes = extractWordPressAjaxSeasonEpisodes(
                        doc = doc,
                        pageUrl = candidateUrl,
                        seriesTitle = item.title,
                        existingEpisodes = episodes
                    )
                    if (renderedAjaxEpisodes.isNotEmpty()) {
                        episodes = sortAndDeduplicateEpisodes(episodes + renderedAjaxEpisodes)
                    }
                }
                if (snapshot.seasonDomSnapshots.isNotEmpty() || snapshot.capturedPayloads.isNotEmpty()) {
                    val harvested = mutableListOf<ExtractedEpisode>()
                    snapshot.seasonDomSnapshots.forEach { snapHtml ->
                        if (snapHtml.isNotBlank() && !DefaultWebPageFetcher.detectInteractiveChallenge(200, snapHtml).first) {
                            val snapDoc = Jsoup.parse(snapHtml, candidateUrl)
                            harvested.addAll(extractEpisodesFromDocument(snapDoc, candidateUrl, seriesTitle = item.title))
                        }
                    }
                    if (snapshot.capturedPayloads.isNotEmpty()) {
                        harvested.addAll(
                            extractEpisodesFromCapturedPayloads(
                                payloads = snapshot.capturedPayloads,
                                pageUrl = candidateUrl,
                                seriesTitle = item.title
                            )
                        )
                    }
                    if (harvested.isNotEmpty()) {
                        episodes = sortAndDeduplicateEpisodes(episodes + harvested)
                    }
                }
            }

            val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            val title = item.title.ifBlank { cleanTitleText(ogTitle ?: doc.title()) }

            val ogImage = doc.selectFirst("meta[property=og:image]")?.absUrl("content").orEmpty()
            val poster = item.posterUrl.ifBlank { ogImage }
            val backdrop = ogImage.ifBlank { poster }

            val synopsis = listOfNotNull(
                doc.selectFirst(".synopsis, .sinopsis, .description, .plot, .wp-content p, .entry-content p, [itemprop=description]")?.text(),
                doc.selectFirst("meta[property=og:description]")?.attr("content"),
                doc.selectFirst("meta[name=description]")?.attr("content"),
                item.synopsis
            ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

            val year = item.year.ifBlank {
                extractYear(doc.selectFirst(".year, .fecha, .date, [itemprop=datePublished]")?.text().orEmpty())
            }

            val genres = doc.select(".genres a, .genre a, .sgeneros a, [itemprop=genre], .category a")
                .map { it.text().trim() }
                .filter { it.length in 2..28 }
                .distinct()
                .take(4)
                .ifEmpty { listOf(item.category) }

            val sortedEpisodes = sortAndDeduplicateEpisodes(episodes)
            val detectedQualityTags = extractQualityTagsFromDetail(doc, item, streams)
            val mirrorNote = if (sortedEpisodes.isNotEmpty() && candidateUrl != item.detailUrl) {
                "Episodios cargados desde espejo (${extractHost(candidateUrl)})"
            } else ""

            val builtDetail = ExtractedMediaDetail(
                item = item.copy(
                    title = title,
                    posterUrl = poster,
                    detailUrl = if (candidateUrl != item.detailUrl && !looksLikeNotFoundOrRedirectedHome) candidateUrl else item.detailUrl,
                    mediaType = if (sortedEpisodes.isNotEmpty() || isLikelySeriesPage) MediaType.SERIES else item.mediaType
                ),
                fullSynopsis = synopsis.ifBlank { "Extraído de ${item.sourceName}. Listo para reproducir." },
                backdropUrl = backdrop,
                year = year,
                genres = genres,
                streams = streams,
                episodes = sortedEpisodes,
                detectedQualityTags = detectedQualityTags,
                episodesSourceNote = mirrorNote
            )

            val usableCount = streams.count {
                it.isDirectMedia || !VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, candidateUrl)
            }
            val score = when {
                looksLikeNotFoundOrRedirectedHome -> 0
                else -> (sortedEpisodes.size * 100) + (usableCount * 20) + 1
            }
            if (score > bestScore) {
                bestScore = score
                bestDetail = builtDetail
            }

            val isSufficient = !looksLikeNotFoundOrRedirectedHome && (
                (isLikelySeriesPage && sortedEpisodes.isNotEmpty()) ||
                    (!isLikelySeriesPage && VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(streams, candidateUrl))
                )
            if (isSufficient) {
                HostHealthTracker.recordSuccess(candidateUrl)
                break
            } else {
                HostHealthTracker.recordFailure(candidateUrl)
            }
        }

        return bestDetail ?: throw (firstError ?: IllegalStateException("No se pudo cargar ${item.detailUrl}"))
    }

    /**
     * Número de página que representa un enlace de paginación.
     * Prioriza data-page, luego el texto visible (p. ej. "134"), luego /page/N/ en la URL.
     */
    private suspend fun extractPagedEpisodesAcrossPages(
        doc: Document,
        pageUrl: String,
        seriesTitle: String
    ): List<ExtractedEpisode> {
        val allEpisodes = mutableListOf<ExtractedEpisode>()
        allEpisodes.addAll(extractEpisodesFromDocument(doc, pageUrl, seriesTitle))

        // El widget de paginación muestra solo una ventana (1..5 … 134): el total
        // REAL está en el número más alto de los enlaces. Antes se hacía .take(5)
        // y solo se recorrían 5 páginas de 134 → episodios faltantes.
        val pageLinks = doc.select(".pagination a, .nav-links a, a.page-numbers, [href*=/page/]")
            .mapNotNull { el ->
                val abs = el.absUrl("href").takeIf { it.startsWith("http") && it != pageUrl }
                    ?: return@mapNotNull null
                abs to parsePaginationPageNumber(abs, el)
            }
            .distinctBy { it.first }

        val detectedMaxPage = pageLinks.mapNotNull { it.second }.maxOrNull() ?: 0
        val lastPageUrl = pageLinks.lastOrNull { it.second == detectedMaxPage }?.first

        val pagesToFetch = buildList {
            if (detectedMaxPage > 1 && lastPageUrl != null) {
                for (p in 2..detectedMaxPage) {
                    val url = replacePageNumberInUrl(lastPageUrl, p)
                    if (url != pageUrl && !contains(url)) add(url)
                }
            } else {
                addAll(pageLinks.map { it.first })
            }
        }
            .distinct()
            .take(MAX_PAGINATION_PAGES)

        if (pagesToFetch.isNotEmpty()) {
            val gate = Semaphore(PAGINATION_FETCH_CONCURRENCY)
            val pagedResults = coroutineScope {
                pagesToFetch.map { pUrl ->
                    async {
                        gate.withPermit {
                            runCatching {
                                val pHtml = fetcher.fetchHttp(pUrl, useDesktopMode = true, referer = pageUrl)
                                val pDoc = Jsoup.parse(pHtml, pUrl)
                                extractEpisodesFromDocument(pDoc, pUrl, seriesTitle)
                            }.getOrDefault(emptyList())
                        }
                    }
                }.awaitAll()
            }
            pagedResults.forEach { allEpisodes.addAll(it) }
        }
        return sortAndDeduplicateEpisodes(allEpisodes)
    }

    /**
     * Extrae episodios directamente desde un snapshot HTML capturado en vivo desde el WebView interactivo.
     */
    fun extractEpisodesFromHtmlSnapshot(
        html: String,
        baseUrl: String,
        seriesTitle: String = ""
    ): List<ExtractedEpisode> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parse(html, baseUrl)
        return sortAndDeduplicateEpisodes(
            extractEpisodesFromDocument(
                doc = doc,
                pageUrl = baseUrl,
                seriesTitle = seriesTitle
            )
        )
    }

    private fun extractEpisodesFromDocument(
        doc: Document,
        pageUrl: String,
        seriesTitle: String = "",
        fallbackSeasonOverride: Int? = null
    ): List<ExtractedEpisode> {
        val episodes = mutableListOf<ExtractedEpisode>()
        val seenUrls = hashSetOf<String>()
        val bindingTokens = extractSeriesBindingTokens(pageUrl, seriesTitle)

        // Strategy 1: Parse Next.js __NEXT_DATA__ seasons/episodes (Cuevana, PoseidonHD2, FlixLatam)
        doc.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() }?.let { jsonText ->
            runCatching {
                val root = JSONObject(jsonText)
                extractEpisodesFromNextDataJson(
                    node = root,
                    baseUrl = pageUrl,
                    out = episodes,
                    seenUrls = seenUrls,
                    bindingTokens = bindingTokens,
                    inheritedSeason = fallbackSeasonOverride ?: 1
                )
            }
        }

        // Strategy 2: Parse inline JavaScript episode arrays (AnimeFLV, TioAnime, MonosChinos, SPA portals)
        extractEpisodesFromInlineScripts(
            doc = doc,
            pageUrl = pageUrl,
            seriesTitle = seriesTitle,
            bindingTokens = bindingTokens,
            out = episodes,
            seenUrls = seenUrls
        )

        // Strategy 3: Parse Schema.org JSON-LD TVSeries / TVSeason / TVEpisode structured data
        extractEpisodesFromJsonLd(
            doc = doc,
            pageUrl = pageUrl,
            bindingTokens = bindingTokens,
            out = episodes,
            seenUrls = seenUrls
        )

        // Strategy 4: Priority explicit DOM episode/season containers first
        val primaryCandidates = doc.select(
            ".mark-1, .episodios li, .episodios a[href], .episodes li, .episodes a[href], " +
                "#seasons li, #seasons a[href], .season li, .season a[href], " +
                ".se-c .se-a li, .se-c .se-a a[href], #episodeList li, #episodeList a[href], " +
                "#episode_list li, #episode_list a[href], .episodes_list a[href], .eplist li, .eplist a[href], " +
                ".list-caps a[href], .capitulos li, .capitulos a[href], .cap-list a[href], " +
                ".episodes-list li, .episodes-list a[href], .episodios-list a[href], .season-episodes li, " +
                ".episode-item, .caps li, .caps a[href], .chapters-list a[href], " +
                ".lista-capitulos li, .lista-capitulos a[href], .SeasonBx li, .SeasonBx a[href], " +
                "tr.Viewed, [data-season] li, [data-season] a[href], [data-season-id] a[href], " +
                ".tab-content .episode a[href], a.ep-link, [class*=episode] a[href], [class*=episodio] a[href], " +
                "[class*=capitulo] a[href], [class*=chapter] a[href], .list-episodes a[href], .episodes-ul a[href]"
        )

        collectDomEpisodeCandidates(
            candidates = primaryCandidates,
            pageUrl = pageUrl,
            bindingTokens = bindingTokens,
            fallbackSeasonOverride = fallbackSeasonOverride,
            out = episodes,
            seenUrls = seenUrls
        )

        // Conditional broad fallback ONLY when strategies 1–4 found zero episodes
        if (episodes.isEmpty()) {
            val broadCandidates = doc.select(
                "a[href*=episod], a[href*=capitulo], a[href*=season], a[href*=temporada], " +
                    "a[href*=/ep/], a[href*=-ep-], a[href*=/cap/], a[href*=/cap-], a[href*=-cap-], a[href*=chapter]"
            )
            collectDomEpisodeCandidates(
                candidates = broadCandidates,
                pageUrl = pageUrl,
                bindingTokens = bindingTokens,
                fallbackSeasonOverride = fallbackSeasonOverride,
                out = episodes,
                seenUrls = seenUrls
            )
        }

        return sortAndDeduplicateEpisodes(episodes)
    }

    private fun collectDomEpisodeCandidates(
        candidates: org.jsoup.select.Elements,
        pageUrl: String,
        bindingTokens: Set<String>,
        fallbackSeasonOverride: Int?,
        out: MutableList<ExtractedEpisode>,
        seenUrls: HashSet<String>
    ) {
        val perSeasonFallback = mutableMapOf<Int, Int>()
        candidates.take(500).forEach { el ->
            if (isUnrelatedLayoutContainer(el)) return@forEach
            val linkEl = if (el.tagName() == "a") {
                el
            } else {
                el.selectFirst(".episodiotitle a[href], a[href]") ?: return@forEach
            }
            if (isUnrelatedLayoutContainer(linkEl)) return@forEach
            var href = linkEl.absUrl("href")
            if (!href.startsWith("http")) {
                href = linkEl.absUrl("data-url").ifBlank { linkEl.absUrl("data-href") }
            }
            if (!href.startsWith("http") || href.trimEnd('/') == pageUrl.trimEnd('/')) return@forEach

            val numerandoText = el.selectFirst(".numerando")?.text().orEmpty()
            val rawText = linkEl.text().trim()
                .ifBlank { linkEl.attr("title").trim() }
                .ifBlank { el.selectFirst(".episodiotitle")?.text()?.trim().orEmpty() }
                .ifBlank { numerandoText }
            if (rawText.isBlank()) return@forEach
            if (isTrailerOrPromoMedia(rawText, href)) return@forEach
            if (isForeignSeriesEpisodeHref(href, bindingTokens)) return@forEach
            if (!seenUrls.add(href)) return@forEach

            val detectedParentSeason = fallbackSeasonOverride ?: detectSeasonForElement(el)
            val parsed = parseSeasonAndEpisode(
                numerandoText = numerandoText,
                titleText = rawText,
                url = href,
                fallbackSeason = detectedParentSeason
            )

            val seasonNum = parsed.first.coerceAtLeast(1)
            val epNum = parsed.second ?: run {
                val next = (perSeasonFallback[seasonNum] ?: 0) + 1
                perSeasonFallback[seasonNum] = next
                next
            }
            if ((perSeasonFallback[seasonNum] ?: 0) < epNum) {
                perSeasonFallback[seasonNum] = epNum
            }

            val direct = if (VideoStreamExtractor.isDirectVideoUrl(href)) href else ""
            out.add(
                ExtractedEpisode(
                    seasonNumber = seasonNum,
                    episodeNumber = epNum,
                    title = cleanEpisodeTitle(rawText, epNum).take(90),
                    detailUrl = href,
                    directStreamUrl = direct
                )
            )
        }
    }

    private fun extractEpisodesFromInlineScripts(
        doc: Document,
        pageUrl: String,
        seriesTitle: String,
        bindingTokens: Set<String>,
        out: MutableList<ExtractedEpisode>,
        seenUrls: HashSet<String>
    ) {
        val origin = extractOrigin(pageUrl)
        if (origin.isBlank()) return
        val pageSlug = runCatching {
            URI(pageUrl).path.orEmpty().trim('/').substringAfterLast('/')
        }.getOrDefault("")
        val inferredSeason = SEASON_ONLY_REGEX.find("$pageUrl $seriesTitle")
            ?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 99) ?: 1

        doc.select("script:not([src])").forEach { script ->
            val id = script.id().lowercase()
            val type = script.attr("type").lowercase()
            if (id == "__next_data__" || type.contains("ld+json")) return@forEach
            val body = script.data()
            if (body.length < 15) return@forEach

            // Pattern A: AnimeFLV / TioAnime style `var anime_info = [..., "slug"]` + `var episodes = [[12, 54321], ...]`
            val tupleArrayMatch = INLINE_EPISODE_TUPLES_REGEX.find(body)
            if (tupleArrayMatch != null) {
                val animeInfoSlug = ANIME_INFO_ARRAY_REGEX.find(body)?.groupValues?.getOrNull(1)?.let { arrRaw ->
                    runCatching {
                        val arr = JSONArray(arrRaw)
                        // anime_info is typically [id, title, slug, ...]
                        (2 downTo 0).firstNotNullOfOrNull { idx ->
                            val candidate = arr.optString(idx).trim()
                            candidate.takeIf { it.isNotBlank() && !it.all(Char::isDigit) && !it.contains(" ") }
                        }
                    }.getOrNull()
                }
                val slug = (animeInfoSlug ?: pageSlug).trim('/')
                if (slug.isNotBlank()) {
                    val tupleJson = tupleArrayMatch.groupValues[1]
                    runCatching {
                        val arr = JSONArray(tupleJson)
                        for (i in 0 until arr.length()) {
                            val pair = arr.optJSONArray(i) ?: continue
                            val epNum = pair.optInt(0, -1)
                            if (epNum <= 0) continue
                            val epUrl = "$origin/ver/$slug-$epNum"
                            if (seenUrls.add(epUrl)) {
                                out.add(
                                    ExtractedEpisode(
                                        seasonNumber = inferredSeason,
                                        episodeNumber = epNum,
                                        title = "Episodio $epNum",
                                        detailUrl = epUrl,
                                        directStreamUrl = ""
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Pattern B: Inline JS JSON arrays of episode objects `var episodes = [{...}, {...}]`
            INLINE_EPISODE_OBJECTS_REGEX.findAll(body).forEach { match ->
                val arrRaw = match.groupValues[1]
                runCatching {
                    val arr = JSONArray(arrRaw)
                    parseEpisodeJsonArray(
                        arr = arr,
                        baseUrl = pageUrl,
                        currentSeason = inferredSeason,
                        bindingTokens = bindingTokens,
                        out = out,
                        seenUrls = seenUrls
                    )
                }
            }
        }
    }

    private fun extractEpisodesFromJsonLd(
        doc: Document,
        pageUrl: String,
        bindingTokens: Set<String>,
        out: MutableList<ExtractedEpisode>,
        seenUrls: HashSet<String>
    ) {
        val origin = extractOrigin(pageUrl)

        fun walkJsonLd(node: Any?, inheritedSeason: Int) {
            when (node) {
                is JSONObject -> {
                    val type = node.optString("@type").lowercase()
                    val nodeSeason = node.optInt("seasonNumber", -1).takeIf { it > 0 }
                        ?: node.optJSONObject("partOfSeason")?.optInt("seasonNumber", -1)?.takeIf { it > 0 }
                        ?: inheritedSeason

                    if (type == "tvepisode" || type == "episode") {
                        val epNum = node.optInt("episodeNumber", -1).takeIf { it > 0 }
                            ?: node.optInt("position", -1).takeIf { it > 0 }
                            ?: (out.size + 1)
                        val epTitle = node.optString("name").ifBlank { node.optString("title") }.ifBlank { "Episodio $epNum" }
                        val rawUrl = node.optString("url")
                            .ifBlank { node.optString("contentUrl") }
                            .ifBlank { node.optString("@id") }
                        val resolved = when {
                            rawUrl.startsWith("http", ignoreCase = true) -> rawUrl
                            rawUrl.startsWith("/") && origin.isNotBlank() -> "$origin$rawUrl"
                            else -> ""
                        }
                        if (resolved.startsWith("http") &&
                            resolved.trimEnd('/') != pageUrl.trimEnd('/') &&
                            !isTrailerOrPromoMedia(epTitle, resolved) &&
                            !isForeignSeriesEpisodeHref(resolved, bindingTokens) &&
                            seenUrls.add(resolved)
                        ) {
                            out.add(
                                ExtractedEpisode(
                                    seasonNumber = nodeSeason,
                                    episodeNumber = epNum,
                                    title = cleanEpisodeTitle(epTitle, epNum).take(90),
                                    detailUrl = resolved,
                                    directStreamUrl = if (VideoStreamExtractor.isDirectVideoUrl(resolved)) resolved else ""
                                )
                            )
                        }
                        return
                    }

                    node.opt("@graph")?.let { walkJsonLd(it, nodeSeason) }
                    node.opt("containsSeason")?.let { walkJsonLd(it, nodeSeason) }
                    node.opt("seasons")?.let { walkJsonLd(it, nodeSeason) }
                    node.opt("episode")?.let { walkJsonLd(it, nodeSeason) }
                    node.opt("episodes")?.let { walkJsonLd(it, nodeSeason) }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walkJsonLd(node.opt(i), inheritedSeason)
                    }
                }
            }
        }

        doc.select("script[type='application/ld+json']").forEach { script ->
            val raw = script.data().trim()
            runCatching {
                when {
                    raw.startsWith("{") -> walkJsonLd(JSONObject(raw), 1)
                    raw.startsWith("[") -> walkJsonLd(JSONArray(raw), 1)
                }
            }
        }
    }

    private fun resolveEpisodeJsonUrl(
        epObj: JSONObject,
        baseUrl: String,
        epSeason: Int,
        epNum: Int
    ): String {
        val origin = extractOrigin(baseUrl)
        val urlCandidate = epObj.optString("url").trim().takeIf { it.isNotBlank() && !it.startsWith("{") }
            ?: epObj.optString("link").trim().takeIf { it.isNotBlank() && !it.startsWith("{") }
        if (!urlCandidate.isNullOrBlank()) {
            return when {
                urlCandidate.startsWith("http", ignoreCase = true) -> urlCandidate
                urlCandidate.startsWith("/") && origin.isNotBlank() -> "$origin$urlCandidate"
                else -> runCatching { URI(baseUrl).resolve(urlCandidate).toString() }.getOrDefault("")
            }
        }
        return when (val rawSlug = epObj.opt("slug")) {
            is JSONObject -> {
                val slugName = rawSlug.optString("name")
                    .ifBlank { rawSlug.optString("slug") }
                    .ifBlank { rawSlug.optString("serie") }
                    .trim()
                    .trim('/')
                val slugSeason = rawSlug.optString("season").trim().toIntOrNull()
                    ?: rawSlug.optInt("season", -1).takeIf { it > 0 }
                    ?: epSeason
                val slugEpisode = rawSlug.optString("episode").trim().toIntOrNull()
                    ?: rawSlug.optInt("episode", -1).takeIf { it > 0 }
                    ?: epNum
                if (slugName.isNotBlank() && origin.isNotBlank()) {
                    "$origin/serie/$slugName/temporada-$slugSeason/episodio-$slugEpisode"
                } else {
                    ""
                }
            }
            is String -> {
                val slugStr = rawSlug.trim()
                if (slugStr.isBlank()) ""
                else when {
                    slugStr.startsWith("http", ignoreCase = true) -> slugStr
                    !slugStr.contains("/") -> {
                        if (origin.isNotBlank()) "$origin/episodio/${slugStr.trimStart('/')}"
                        else runCatching { URI(baseUrl).resolve(slugStr).toString() }.getOrDefault("")
                    }
                    else -> runCatching { URI(baseUrl).resolve(slugStr).toString() }.getOrDefault("")
                }
            }
            else -> ""
        }
    }

    private fun parseEpisodeJsonArray(
        arr: JSONArray,
        baseUrl: String,
        currentSeason: Int,
        bindingTokens: Set<String>,
        out: MutableList<ExtractedEpisode>,
        seenUrls: HashSet<String>
    ) {
        for (i in 0 until arr.length()) {
            val epObj = arr.optJSONObject(i) ?: continue
            val slugObj = epObj.optJSONObject("slug")
            val epSeason = epObj.optInt("season", -1).takeIf { it > 0 }
                ?: epObj.optInt("seasonNumber", -1).takeIf { it > 0 }
                ?: epObj.optInt("season_number", -1).takeIf { it > 0 }
                ?: slugObj?.optString("season")?.toIntOrNull()?.takeIf { it > 0 }
                ?: currentSeason
            val epNum = epObj.optInt("episode", -1).takeIf { it > 0 }
                ?: epObj.optInt("episodeNumber", -1).takeIf { it > 0 }
                ?: epObj.optInt("episode_number", -1).takeIf { it > 0 }
                ?: epObj.optInt("number", -1).takeIf { it > 0 }
                ?: slugObj?.optString("episode")?.toIntOrNull()?.takeIf { it > 0 }
                ?: (i + 1)
            val epTitle = epObj.optString("title")
                .ifBlank { epObj.optString("name") }
                .ifBlank { "Episodio $epNum" }
            val resolved = resolveEpisodeJsonUrl(epObj, baseUrl, epSeason, epNum)
            if (resolved.startsWith("http") &&
                !isTrailerOrPromoMedia(epTitle, resolved) &&
                !isForeignSeriesEpisodeHref(resolved, bindingTokens) &&
                seenUrls.add(resolved)
            ) {
                out.add(
                    ExtractedEpisode(
                        seasonNumber = epSeason,
                        episodeNumber = epNum,
                        title = cleanEpisodeTitle(epTitle, epNum).take(90),
                        detailUrl = resolved,
                        directStreamUrl = if (VideoStreamExtractor.isDirectVideoUrl(resolved)) resolved else ""
                    )
                )
            }
        }
    }

    private fun extractEpisodesFromNextDataJson(
        node: Any?,
        baseUrl: String,
        out: MutableList<ExtractedEpisode>,
        seenUrls: HashSet<String>,
        bindingTokens: Set<String> = emptySet(),
        inheritedSeason: Int = 1
    ) {
        when (node) {
            is JSONObject -> {
                val hasEpisodeKey = EPISODE_ARRAY_JSON_KEYS.any { k -> node.has(k) }
                val currentSeason = node.optInt("season", -1).takeIf { it > 0 }
                    ?: node.optInt("seasonNumber", -1).takeIf { it > 0 }
                    ?: node.optInt("season_number", -1).takeIf { it > 0 }
                    ?: node.optInt("number", -1).takeIf { it > 0 && hasEpisodeKey }
                    ?: inheritedSeason

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val keyLower = key.lowercase()
                    if (keyLower in EXCLUDED_NEXT_DATA_KEYS) continue
                    val child = node.opt(key)
                    if (keyLower in EPISODE_ARRAY_JSON_KEYS && child is JSONArray) {
                        parseEpisodeJsonArray(
                            arr = child,
                            baseUrl = baseUrl,
                            currentSeason = currentSeason,
                            bindingTokens = bindingTokens,
                            out = out,
                            seenUrls = seenUrls
                        )
                    } else if (child is JSONObject || child is JSONArray) {
                        extractEpisodesFromNextDataJson(child, baseUrl, out, seenUrls, bindingTokens, currentSeason)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractEpisodesFromNextDataJson(node.opt(i), baseUrl, out, seenUrls, bindingTokens, inheritedSeason)
                }
            }
        }
    }

    private fun extractEpisodesFromCapturedPayloads(
        payloads: List<String>,
        pageUrl: String,
        seriesTitle: String
    ): List<ExtractedEpisode> {
        if (payloads.isEmpty()) return emptyList()
        val out = mutableListOf<ExtractedEpisode>()
        val seenUrls = hashSetOf<String>()
        val bindingTokens = extractSeriesBindingTokens(pageUrl, seriesTitle)

        payloads.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return@forEach
            when {
                trimmed.startsWith("{") -> {
                    runCatching {
                        val obj = JSONObject(trimmed)
                        extractEpisodesFromNextDataJson(
                            node = obj,
                            baseUrl = pageUrl,
                            out = out,
                            seenUrls = seenUrls,
                            bindingTokens = bindingTokens,
                            inheritedSeason = 1
                        )
                        val htmlFrag = obj.optString("html")
                            .ifBlank { obj.optString("content") }
                            .ifBlank { obj.optString("data") }
                        if (htmlFrag.contains("<")) {
                            val fragDoc = Jsoup.parse(htmlFrag, pageUrl)
                            out.addAll(extractEpisodesFromDocument(fragDoc, pageUrl, seriesTitle))
                        }
                    }
                }
                trimmed.startsWith("[") -> {
                    runCatching {
                        val arr = JSONArray(trimmed)
                        parseEpisodeJsonArray(
                            arr = arr,
                            baseUrl = pageUrl,
                            currentSeason = 1,
                            bindingTokens = bindingTokens,
                            out = out,
                            seenUrls = seenUrls
                        )
                    }
                }
                trimmed.contains("<") -> {
                    val fragDoc = Jsoup.parse(trimmed, pageUrl)
                    out.addAll(extractEpisodesFromDocument(fragDoc, pageUrl, seriesTitle))
                }
            }
        }
        return sortAndDeduplicateEpisodes(out)
    }

    private suspend fun extractWordPressAjaxSeasonEpisodes(
        doc: Document,
        pageUrl: String,
        seriesTitle: String,
        existingEpisodes: List<ExtractedEpisode>
    ): List<ExtractedEpisode> {
        val origin = extractOrigin(pageUrl)
        if (origin.isBlank()) return emptyList()

        val declaredSeasons = linkedSetOf<Int>()
        var postId = ""

        val seasonSelects = doc.select("select#select-season, select[id*=season], select[name*=season], select[class*=season], select[id*=temporada], select[class*=temporada]")
        seasonSelects.forEach { sel ->
            if (postId.isBlank()) {
                postId = sel.attr("data-post").ifBlank { sel.attr("data-id") }.ifBlank { sel.attr("data-serie") }.trim()
            }
            sel.select("option").forEach { opt ->
                if (postId.isBlank()) {
                    postId = opt.attr("data-post").ifBlank { opt.attr("data-id") }.ifBlank { opt.attr("data-serie") }.trim()
                }
                val num = opt.attr("data-season").toIntOrNull()
                    ?: opt.attr("value").trim().toIntOrNull()
                    ?: SEASON_ONLY_REGEX.find(opt.text())?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (num != null && num in 1..40) declaredSeasons.add(num)
            }
        }

        doc.select("[data-season][data-post], [data-season][data-id], [data-season][data-serie], a.season-btn[data-season], button[data-season]").forEach { el ->
            val num = el.attr("data-season").trim().toIntOrNull()
            if (num != null && num in 1..40) declaredSeasons.add(num)
            if (postId.isBlank()) {
                postId = el.attr("data-post").ifBlank { el.attr("data-id") }.ifBlank { el.attr("data-serie") }.trim()
            }
        }

        if (postId.isBlank()) {
            postId = doc.selectFirst("[data-post]")?.attr("data-post")?.trim().orEmpty()
                .ifBlank { doc.selectFirst("input[name=post_id], input[name=post]")?.attr("value")?.trim().orEmpty() }
                .ifBlank {
                    Regex("""\bpostid-(\d+)\b""").find(doc.body().className())?.groupValues?.getOrNull(1).orEmpty()
                }
        }

        if (postId.isBlank() || declaredSeasons.isEmpty()) return emptyList()

        val existingSeasons = existingEpisodes.map { it.seasonNumber }.toSet()
        val missingSeasons = declaredSeasons.filter { it !in existingSeasons }.sorted().take(40)
        if (missingSeasons.isEmpty()) return emptyList()

        val htmlStr = doc.outerHtml()
        val ajaxUrl = "$origin/wp-admin/admin-ajax.php"
        val actionsToTry = buildList {
            if (htmlStr.contains("tr_change_season", ignoreCase = true)) add("tr_change_season")
            if (htmlStr.contains("action_select_season", ignoreCase = true)) add("action_select_season")
            if (htmlStr.contains("doo_season", ignoreCase = true)) add("doo_season")
            if (htmlStr.contains("get_episodes", ignoreCase = true)) add("get_episodes")
            if (htmlStr.contains("load_episodes", ignoreCase = true)) add("load_episodes")
            add("action_select_season")
            add("tr_change_season")
            add("doo_season")
            add("get_episodes")
            add("load_episodes")
            add("get_season_episodes")
        }.distinct()

        return coroutineScope {
            missingSeasons.map { seasonNum ->
                async {
                    for (action in actionsToTry) {
                        val rawResp = runCatching {
                            fetcher.postForm(
                                url = ajaxUrl,
                                formParams = mapOf(
                                    "action" to action,
                                    "season" to seasonNum.toString(),
                                    "post" to postId,
                                    "post_id" to postId,
                                    "serie" to postId
                                ),
                                useDesktopMode = true,
                                referer = pageUrl
                            )
                        }.getOrDefault("")
                        if (rawResp.isBlank() || rawResp == "0" || rawResp == "-1") continue
                        val htmlFragment = if (rawResp.trimStart().startsWith("{")) {
                            runCatching {
                                val obj = JSONObject(rawResp)
                                obj.optString("html")
                                    .ifBlank { obj.optString("data") }
                                    .ifBlank { obj.optString("content") }
                            }.getOrDefault(rawResp)
                        } else {
                            rawResp
                        }
                        if (htmlFragment.isBlank()) continue
                        val fragDoc = Jsoup.parse(htmlFragment, pageUrl)
                        val parsed = extractEpisodesFromDocument(
                            doc = fragDoc,
                            pageUrl = pageUrl,
                            seriesTitle = seriesTitle,
                            fallbackSeasonOverride = seasonNum
                        )
                        if (parsed.isNotEmpty()) return@async parsed
                    }
                    emptyList<ExtractedEpisode>()
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun followWatchCtaLinksOneHop(
        doc: Document,
        detailPageUrl: String,
        useDesktopMode: Boolean
    ): List<ExtractedStream> {
        val origin = extractOrigin(detailPageUrl)
        val detailHost = extractHost(detailPageUrl).lowercase().removePrefix("www.")
        val cleanDetail = detailPageUrl.trimEnd('/')

        val detailRootDomain = detailHost.split('.').takeLast(2).joinToString(".")
        val ctaLinks = doc.select(
            "a[href*=/ver/], a[href*=/watch], a[href*=/play], a[href*=/online], " +
                "a[href*=/stream], a[href*=/embed], a[href*=/servidor], a[href*=/repro], " +
                "a.btn-watch, #btn-watch, a.watch-btn, a.play-btn, a.reproducir, " +
                "button[data-href], button[data-url], " +
                "a:matches((?i)^(ver(\\s+(pel[ií]cula|online|ahora|en\\s+hd))?|reproducir|play(\\s+now)?|watch(\\s+now)?)$)"
        ).mapNotNull { el ->
            if (isUnrelatedLayoutContainer(el)) return@mapNotNull null
            val rawHref = el.absUrl("href")
                .ifBlank { el.absUrl("data-href") }
                .ifBlank { el.absUrl("data-url") }
                .trim()
            val href = rawHref
            if (!href.startsWith("http", true)) return@mapNotNull null
            if (href.trimEnd('/') == cleanDetail) return@mapNotNull null
            val hrefHost = extractHost(href).lowercase().removePrefix("www.")
            val sameSiteOrSubdomain = detailHost.isBlank() ||
                hrefHost == detailHost ||
                hrefHost.endsWith(".$detailHost") ||
                (detailRootDomain.contains('.') && hrefHost.endsWith(".$detailRootDomain"))
            if (!sameSiteOrSubdomain) {
                return@mapNotNull null
            }
            if (isTrailerOrPromoMedia(el.text(), href)) return@mapNotNull null
            href
        }.distinct().take(2)

        if (ctaLinks.isEmpty()) return emptyList()
        val collected = mutableListOf<ExtractedStream>()
        for (watchUrl in ctaLinks) {
            val watchHtml = runCatching {
                fetcher.fetchWithHeaders(
                    watchUrl,
                    mapOf(
                        "Referer" to detailPageUrl,
                        "User-Agent" to if (useDesktopMode) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
                    )
                )
            }.getOrNull().orEmpty()
            if (watchHtml.isBlank() || DefaultWebPageFetcher.detectInteractiveChallenge(200, watchHtml).first) {
                continue
            }
            val watchDoc = Jsoup.parse(watchHtml, watchUrl)
            val watchStreams = videoExtractor.extractStreams(watchDoc, watchHtml, watchUrl, useDesktopMode)
            if (watchStreams.isNotEmpty()) {
                collected.addAll(watchStreams)
            }
            if (collected.any { it.isDirectMedia }) break
        }
        return VideoStreamExtractor.rankAndDeduplicateStreams(collected)
    }

    private suspend fun extractJkAnimeAjaxEpisodes(
        doc: Document,
        rawHtml: String,
        pageUrl: String,
        seriesTitle: String
    ): List<ExtractedEpisode> {
        val origin = extractOrigin(pageUrl).takeIf { it.isNotBlank() } ?: return emptyList()
        val animeId = JK_ANIME_PAGINATION_ID_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
            ?: doc.selectFirst("[data-anime]")?.attr("data-anime")?.trim()
            ?: return emptyList()
        if (animeId.isBlank()) return emptyList()

        val slug = runCatching { URI(pageUrl).path.orEmpty().trim('/').substringBeforeLast('/').ifBlank {
            URI(pageUrl).path.orEmpty().trim('/')
        } }.getOrDefault("").substringAfterLast('/')
        // ANTES: .size.coerceIn(1, 4) — contaba los enlaces VISIBLES del widget
        // (≈5) y cortaba en 4 páginas aunque el sitio tuviera 134. Ahora se lee
        // el número más alto de la paginación (texto/data-page) como total real.
        val detectedMaxPage = doc.select("a.numbers[href*=#pag], .anime__pagination a")
            .mapNotNull { el ->
                parsePaginationPageNumber("", el)
                    ?: el.attr("data-page").trim().toIntOrNull()
                    ?: el.text().trim().toIntOrNull()
            }
            .maxOrNull()
            ?.coerceAtLeast(1)
            ?: 1
        val pageCountHint = detectedMaxPage.coerceIn(1, MAX_JK_ANIME_PAGES)
        val pages = (1..pageCountHint).toList()
        val collected = mutableListOf<ExtractedEpisode>()
        val seenUrls = hashSetOf<String>()
        val bindingTokens = extractSeriesBindingTokens(pageUrl, seriesTitle)

        // Descargas en paralelo acotado (antes secuencial: listar 134 páginas así era
        // inviable); parseo en orden de página, ya en el hilo actual.
        val gate = Semaphore(JK_ANIME_FETCH_CONCURRENCY)
        val bodiesByPage = coroutineScope {
            pages.map { p ->
                async {
                    gate.withPermit {
                        val ajaxUrl = "$origin/ajax/pagination_episodes/$animeId/$p"
                        val body = runCatching {
                            fetcher.fetchWithHeaders(
                                ajaxUrl,
                                mapOf(
                                    "Referer" to pageUrl,
                                    "X-Requested-With" to "XMLHttpRequest",
                                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }.getOrNull().orEmpty().trim()
                        p to body
                    }
                }
            }.awaitAll()
        }.sortedBy { it.first }

        for ((p, body) in bodiesByPage) {
            if (body.isBlank()) continue
            if (body.startsWith("[")) {
                runCatching {
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val epNum = obj.optString("number").trim().toIntOrNull()
                            ?: obj.optInt("number", -1)
                        if (epNum <= 0) continue
                        val epTitle = obj.optString("title").trim().ifBlank { "Episodio $epNum" }
                        val epUrl = if (slug.isNotBlank()) "$origin/$slug/$epNum/" else "$origin/$epNum/"
                        if (seenUrls.add(epUrl)) {
                            collected.add(
                                ExtractedEpisode(
                                    seasonNumber = 1,
                                    episodeNumber = epNum,
                                    title = epTitle,
                                    detailUrl = epUrl
                                )
                            )
                        }
                    }
                }
            } else {
                val fragDoc = Jsoup.parse(body, pageUrl)
                val domEps = extractEpisodesFromDocument(fragDoc, pageUrl, seriesTitle, fallbackSeasonOverride = 1)
                domEps.forEach { ep ->
                    if (seenUrls.add(ep.detailUrl)) collected.add(ep)
                }
            }
            if (bindingTokens.isNotEmpty() && collected.isEmpty() && p == 1) break
        }
        return sortAndDeduplicateEpisodes(collected)
    }

    private suspend fun extractCuevanaFastApiEpisodes(
        pageUrl: String,
        rawHtml: String,
        seriesTitle: String = ""
    ): List<ExtractedEpisode> {
        val origin = extractOrigin(pageUrl)
        val uriPath = runCatching { URI(pageUrl).path.orEmpty().trim('/') }.getOrDefault("")
        val lowerPath = uriPath.lowercase()
        val host = extractHost(pageUrl).lowercase()
        val looksLikeCuevanaSeries = (host.contains("cuevana") || rawHtml.contains("/wp-api/v1")) &&
            (lowerPath.startsWith("serie") || lowerPath.startsWith("tvshow") || lowerPath.startsWith("anime"))
        if (!looksLikeCuevanaSeries || origin.isBlank()) return emptyList()

        val slug = uriPath.substringAfterLast('/').takeIf { it.isNotBlank() } ?: return emptyList()
        val postType = when {
            lowerPath.startsWith("anime") -> "animes"
            else -> "tvshows"
        }

        return runCatching {
            val encodedSlug = URLEncoder.encode(slug, "UTF-8")
            val singleUrl = "$origin/wp-api/v1/single/$postType?slug=$encodedSlug&postType=$postType"
            val singleRaw = fetcher.fetchHttp(singleUrl, useDesktopMode = true, referer = pageUrl)
            if (singleRaw.isBlank()) return@runCatching emptyList()
            val dataObj = JSONObject(singleRaw).optJSONObject("data") ?: return@runCatching emptyList()
            val seriesId = dataObj.optInt("_id", -1)

            val collected = mutableListOf<ExtractedEpisode>()
            val seenUrls = hashSetOf<String>()
            val bindingTokens = extractSeriesBindingTokens(pageUrl, seriesTitle)

            // 1. Inline seasons/episodes in `data`
            extractEpisodesFromNextDataJson(dataObj, pageUrl, collected, seenUrls, bindingTokens)

            // 2. If `seasons` lists season numbers without nested episodes, fetch `/wp-api/v1/single/episodes/list`
            if (collected.isEmpty() && seriesId > 0) {
                val seasonsArr = dataObj.optJSONArray("seasons")
                val seasonNumbers = buildList {
                    if (seasonsArr != null) {
                        for (i in 0 until seasonsArr.length()) {
                            val sObj = seasonsArr.optJSONObject(i)
                            val num = sObj?.optInt("number", -1)?.takeIf { it > 0 }
                                ?: sObj?.optInt("season", -1)?.takeIf { it > 0 }
                                ?: seasonsArr.optInt(i, -1).takeIf { it > 0 }
                            if (num != null) add(num)
                        }
                    }
                    if (isEmpty()) {
                        val totalSeasons = dataObj.optInt("total_seasons", -1)
                            .takeIf { it > 0 }
                            ?: dataObj.optInt("seasons_count", -1).takeIf { it > 0 }
                            ?: 1
                        for (s in 1..minOf(totalSeasons, 25)) add(s)
                    }
                }.distinct().sorted()

                val seasonBatches = coroutineScope {
                    seasonNumbers.map { seasonNum ->
                        async {
                            val listUrl = "$origin/wp-api/v1/single/episodes/list?_id=$seriesId&season=$seasonNum&limit=100"
                            val epRaw = runCatching {
                                fetcher.fetchHttp(listUrl, useDesktopMode = true, referer = pageUrl)
                            }.getOrNull() ?: return@async emptyList<ExtractedEpisode>()
                            val epJson = runCatching { JSONObject(epRaw) }.getOrNull() ?: return@async emptyList<ExtractedEpisode>()
                            val epArray = epJson.optJSONArray("data")
                                ?: epJson.optJSONObject("data")?.optJSONArray("episodes")
                                ?: epJson.optJSONArray("episodes")
                                ?: return@async emptyList<ExtractedEpisode>()
                            val parsed = mutableListOf<ExtractedEpisode>()
                            for (j in 0 until epArray.length()) {
                                val epObj = epArray.optJSONObject(j) ?: continue
                                val epSeason = epObj.optInt("season", -1).takeIf { it > 0 }
                                    ?: epObj.optInt("seasonNumber", -1).takeIf { it > 0 }
                                    ?: seasonNum
                                val epNum = epObj.optInt("number", -1).takeIf { it > 0 }
                                    ?: epObj.optInt("episode", -1).takeIf { it > 0 }
                                    ?: epObj.optInt("episodeNumber", -1).takeIf { it > 0 }
                                    ?: (j + 1)
                                val epTitle = epObj.optString("title")
                                    .ifBlank { epObj.optString("name") }
                                    .ifBlank { "Episodio $epNum" }
                                val rawLink = epObj.optString("url")
                                    .ifBlank { epObj.optString("link") }
                                    .ifBlank { epObj.optString("slug") }
                                if (rawLink.isBlank()) continue
                                val resolved = when {
                                    rawLink.startsWith("http", ignoreCase = true) -> rawLink
                                    !rawLink.contains("/") -> "$origin/episodio/${rawLink.trimStart('/')}"
                                    else -> runCatching { URI(origin).resolve(rawLink).toString() }.getOrDefault("")
                                }
                                if (resolved.startsWith("http")) {
                                    parsed.add(
                                        ExtractedEpisode(
                                            seasonNumber = epSeason,
                                            episodeNumber = epNum,
                                            title = cleanEpisodeTitle(epTitle, epNum).take(90),
                                            detailUrl = resolved,
                                            directStreamUrl = if (VideoStreamExtractor.isDirectVideoUrl(resolved)) resolved else ""
                                        )
                                    )
                                }
                            }
                            parsed
                        }
                    }.awaitAll().flatten()
                }
                seasonBatches.forEach { ep ->
                    if (seenUrls.add(ep.detailUrl)) {
                        collected.add(ep)
                    }
                }
            }

            sortAndDeduplicateEpisodes(collected)
        }.getOrDefault(emptyList())
    }

    private fun detectSeasonForElement(el: Element): Int? {
        val seasonAttrs = listOf("data-season", "data-season-number", "data-temporada", "data-season-id", "data-num")
        for (parent in el.parents()) {
            for (attr in seasonAttrs) {
                parent.attr(attr).trim().toIntOrNull()?.takeIf { it in 1..99 }?.let { return it }
            }
            val headerText = parent.selectFirst("> .se-t, > .season-title, > h2, > h3, > h4, > .title")?.text().orEmpty()
            SEASON_ONLY_REGEX.find(headerText)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }

            val idOrClass = "${parent.id()} ${parent.className()}"
            SEASON_CLASS_REGEX.find(idOrClass)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.takeIf { it in 1..99 }
                ?.let { return it }
        }
        return null
    }

    private fun parseSeasonAndEpisode(
        numerandoText: String,
        titleText: String,
        url: String,
        fallbackSeason: Int?
    ): Pair<Int, Int?> {
        val sources = listOf(numerandoText, titleText, url).filter { it.isNotBlank() }

        for (src in sources) {
            FULL_SEASON_EP_REGEX.find(src)?.let { m ->
                val season = (1..7 step 2).firstNotNullOfOrNull { idx ->
                    m.groupValues.getOrNull(idx)?.toIntOrNull()
                }
                val episode = (2..8 step 2).firstNotNullOfOrNull { idx ->
                    m.groupValues.getOrNull(idx)?.toIntOrNull()
                }
                if (season != null && episode != null) {
                    return season to episode
                }
            }
        }

        val season = fallbackSeason
            ?: sources.firstNotNullOfOrNull { s ->
                SEASON_ONLY_REGEX.find(s)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
            ?: 1

        val episode = sources.firstNotNullOfOrNull { s ->
            EPISODE_ONLY_REGEX.find(s)?.groupValues?.let { groups ->
                groups.drop(1).firstOrNull { it.isNotBlank() }?.toIntOrNull()
            }
        }

        return season to episode
    }

    private fun cleanEpisodeTitle(raw: String, epNum: Int): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "Episodio $epNum"
        return trimmed.replace(Regex("\\s+"), " ")
    }

    private fun sortAndDeduplicateEpisodes(episodes: List<ExtractedEpisode>): List<ExtractedEpisode> {
        if (episodes.isEmpty()) return emptyList()
        val seenKeys = hashSetOf<String>()
        return episodes
            .sortedWith(
                compareBy<ExtractedEpisode> { it.seasonNumber }
                    .thenBy { it.episodeNumber }
                    .thenBy { it.title }
            )
            .filter { ep ->
                val key = if (ep.directStreamUrl.isNotBlank()) {
                    "${ep.seasonNumber}_${ep.episodeNumber}_${ep.directStreamUrl}"
                } else {
                    "${ep.seasonNumber}_${ep.episodeNumber}_${ep.detailUrl}"
                }
                seenKeys.add(key)
            }
    }

    // --- Archive.org & PeerTube (only when user explicitly adds them) ---

    private suspend fun extractArchiveOrgCatalog(
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        page: Int = 1
    ): List<CatalogMediaItem> {
        val collectionId = source.url
            .substringAfter("archive.org/details/", "")
            .substringBefore("?")
            .substringBefore("/")
            .ifBlank { "feature_films" }

        val queryBuilder = StringBuilder("collection:($collectionId) AND mediatype:(movies)")
        if (searchQuery.isNotBlank()) {
            val cleanQ = searchQuery.trim().replace("\"", "")
            queryBuilder.append(" AND (title:(\"$cleanQ\") OR description:(\"$cleanQ\"))")
        }
        val encodedQ = URLEncoder.encode(queryBuilder.toString(), "UTF-8")
        val apiUrl =
            "https://archive.org/advancedsearch.php?q=$encodedQ&fl[]=identifier,title,description,year&sort[]=downloads+desc&rows=28&page=$page&output=json"

        val root = JSONObject(fetcher.fetchHttp(apiUrl, useDesktopMode = true))
        val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: JSONArray()

        val defaultType = if (source.category == SourceCategory.SERIES.label || collectionId.contains("tv", true)) {
            MediaType.SERIES
        } else {
            MediaType.MOVIE
        }

        val items = mutableListOf<CatalogMediaItem>()
        for (i in 0 until docs.length()) {
            val obj = docs.optJSONObject(i) ?: continue
            val identifier = obj.optString("identifier").trim()
            if (identifier.isBlank()) continue
            val title = obj.optString("title").trim().ifBlank { identifier }
            val rawDesc = obj.opt("description")
            val synopsis = when (rawDesc) {
                is JSONArray -> (0 until rawDesc.length()).joinToString(" ") { rawDesc.optString(it) }
                is String -> rawDesc
                else -> ""
            }.let { Jsoup.parse(it).text().trim() }

            items.add(
                CatalogMediaItem(
                    id = "${source.id}_$identifier",
                    title = title,
                    posterUrl = "https://archive.org/services/img/$identifier",
                    detailUrl = "https://archive.org/details/$identifier",
                    sourceId = source.id,
                    sourceName = source.name,
                    category = source.category,
                    mediaType = defaultType,
                    year = obj.optString("year").trim(),
                    synopsis = synopsis,
                    useDesktopMode = source.useDesktopMode
                )
            )
        }
        return items
    }

    private suspend fun extractArchiveOrgDetail(item: CatalogMediaItem): ExtractedMediaDetail {
        val identifier = item.detailUrl
            .substringAfter("archive.org/details/", "")
            .substringBefore("?")
            .substringBefore("/")
        if (identifier.isBlank()) return extractHtmlDetail(item)

        val json = JSONObject(fetcher.fetchHttp("https://archive.org/metadata/$identifier", true))
        val metadata = json.optJSONObject("metadata") ?: JSONObject()
        val files = json.optJSONArray("files") ?: JSONArray()

        val rawDesc = metadata.opt("description")
        val synopsis = when (rawDesc) {
            is JSONArray -> (0 until rawDesc.length()).joinToString("\n") { rawDesc.optString(it) }
            is String -> rawDesc
            else -> item.synopsis
        }.let { Jsoup.parse(it).text().trim() }.ifBlank { item.synopsis }

        val year = metadata.optString("year").ifBlank { item.year }
        val genres = mutableListOf<String>()
        when (val subj = metadata.opt("subject")) {
            is JSONArray -> for (i in 0 until minOf(4, subj.length())) {
                subj.optString(i).trim().takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
            is String -> subj.split(";", ",").map { it.trim() }.filter { it.isNotBlank() }.take(4).forEach { genres.add(it) }
        }
        if (genres.isEmpty()) genres.add(item.category)

        val videoFiles = mutableListOf<Pair<String, String>>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val name = f.optString("name")
            val format = f.optString("format")
            val lower = name.lowercase()
            if (lower.endsWith(".mp4") || lower.endsWith(".m3u8") || lower.endsWith(".webm")) {
                val encodedPath = name.split("/").joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }
                val downloadUrl = "https://archive.org/download/$identifier/$encodedPath"
                val label = if (format.isNotBlank()) "$format · ${name.substringAfterLast('/')}" else name.substringAfterLast('/')
                videoFiles.add(label to downloadUrl)
            }
        }

        val sortedVideos = videoFiles.sortedBy { (_, url) ->
            when {
                url.endsWith(".m3u8", true) -> 0
                url.contains("_512kb", true) -> 2
                else -> 1
            }
        }
        val streams = sortedVideos.map { (label, url) ->
            ExtractedStream(label.take(48), url, isDirectMedia = true, refererUrl = item.detailUrl)
        }
        val nonPreview = sortedVideos.filterNot { (_, url) -> url.contains("_512kb", true) }
        val episodes = if (nonPreview.size > 1) {
            val naturalCandidates = nonPreview.mapIndexed { idx, (label, url) ->
                val rawName = label.substringAfter("· ").substringBeforeLast(".").replace("_", " ").trim()
                val parsed = parseSeasonAndEpisode(
                    numerandoText = "",
                    titleText = rawName,
                    url = url,
                    fallbackSeason = null
                )
                val fallbackNum = ARCHIVE_TRAIL_NUM_REGEX.find(rawName)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: (idx + 1)
                val seasonNum = parsed.first.coerceAtLeast(1)
                val epNum = parsed.second ?: fallbackNum
                ExtractedEpisode(
                    seasonNumber = seasonNum,
                    episodeNumber = epNum,
                    title = rawName.ifBlank { "Episodio $epNum" },
                    detailUrl = item.detailUrl,
                    directStreamUrl = url
                )
            }
            sortAndDeduplicateEpisodes(naturalCandidates)
        } else emptyList()

        return ExtractedMediaDetail(
            item = item.copy(mediaType = if (episodes.size > 1) MediaType.SERIES else item.mediaType),
            fullSynopsis = synopsis.ifBlank { "Disponible en streaming directo desde ${item.sourceName}." },
            backdropUrl = "https://archive.org/services/img/$identifier",
            year = year,
            genres = genres,
            streams = streams,
            episodes = episodes
        )
    }

    private suspend fun extractPeerTubeCatalog(
        origin: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        page: Int = 1
    ): List<CatalogMediaItem> {
        val startOffset = ((page - 1).coerceAtLeast(0)) * 24
        val apiUrl = if (searchQuery.isNotBlank()) {
            "$origin/api/v1/search/videos?search=${URLEncoder.encode(searchQuery.trim(), "UTF-8")}&start=$startOffset&count=24"
        } else {
            "$origin/api/v1/videos?start=$startOffset&count=24&sort=-trending"
        }
        val json = JSONObject(fetcher.fetchHttp(apiUrl, useDesktopMode = true))
        val data = json.optJSONArray("data") ?: return emptyList()
        val items = mutableListOf<CatalogMediaItem>()
        for (i in 0 until data.length()) {
            val v = data.optJSONObject(i) ?: continue
            val uuid = v.optString("uuid").ifBlank { v.optString("shortUUID") }
            val name = v.optString("name").trim()
            if (uuid.isBlank() || name.isBlank()) continue
            val thumb = v.optString("thumbnailPath").let { if (it.startsWith("http")) it else "$origin$it" }
            items.add(
                CatalogMediaItem(
                    id = "${source.id}_pt_$uuid",
                    title = name,
                    posterUrl = thumb,
                    detailUrl = "$origin/videos/watch/$uuid",
                    sourceId = source.id,
                    sourceName = source.name,
                    category = source.category,
                    mediaType = MediaType.MOVIE,
                    synopsis = v.optString("truncatedDescription").ifBlank { v.optString("description") },
                    useDesktopMode = source.useDesktopMode
                )
            )
        }
        return items
    }

    private suspend fun extractPeerTubeOrHtmlDetail(item: CatalogMediaItem): ExtractedMediaDetail {
        val origin = extractOrigin(item.detailUrl)
        val uuid = item.detailUrl.substringAfterLast("/").substringBefore("?")
        if (origin.isNotBlank() && uuid.isNotBlank()) {
            val apiResult = runCatching {
                val json = JSONObject(fetcher.fetchHttp("$origin/api/v1/videos/$uuid", true))
                val title = json.optString("name").ifBlank { item.title }
                val desc = json.optString("description").ifBlank { item.synopsis }
                val thumb = json.optString("thumbnailPath").let {
                    if (it.startsWith("http")) it else "$origin$it"
                }.ifBlank { item.posterUrl }
                val streams = mutableListOf<ExtractedStream>()
                json.optJSONArray("streamingPlaylists")?.let { playlists ->
                    for (i in 0 until playlists.length()) {
                        playlists.optJSONObject(i)?.optString("playlistUrl")?.takeIf { it.isNotBlank() }?.let { plUrl ->
                            streams.add(ExtractedStream("HLS Adaptativo", plUrl, true, item.detailUrl))
                        }
                    }
                }
                json.optJSONArray("files")?.let { files ->
                    for (i in 0 until files.length()) {
                        val f = files.optJSONObject(i) ?: continue
                        val fUrl = f.optString("fileUrl")
                        val res = f.optJSONObject("resolution")?.optString("label").orEmpty()
                        if (fUrl.isNotBlank()) {
                            streams.add(
                                ExtractedStream(
                                    label = if (res.isNotBlank()) "MP4 $res" else "MP4 Directo",
                                    url = fUrl,
                                    isDirectMedia = true,
                                    refererUrl = item.detailUrl
                                )
                            )
                        }
                    }
                }
                if (streams.isNotEmpty()) {
                    ExtractedMediaDetail(
                        item = item.copy(title = title, posterUrl = thumb),
                        fullSynopsis = desc,
                        backdropUrl = thumb,
                        year = item.year,
                        genres = listOf(item.category),
                        streams = streams,
                        episodes = emptyList()
                    )
                } else null
            }.getOrNull()
            if (apiResult != null) return apiResult
        }
        return extractHtmlDetail(item)
    }

    // --- M3U / M3U8 & JSON-LD Parsers ---

    private fun parseM3uPlaylist(
        rawBody: String,
        source: ExtractionSourceDescriptor,
        searchQuery: String
    ): List<CatalogMediaItem> {
        val items = mutableListOf<CatalogMediaItem>()
        var currentTitle = ""
        var currentLogo = ""
        var currentGroup = source.category

        for (line in rawBody.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("#EXTINF", ignoreCase = true)) {
                currentTitle = trimmed.substringAfterLast(",").trim()
                currentLogo = Regex("""tvg-logo="([^"]*)"""").find(trimmed)?.groupValues?.get(1).orEmpty()
                currentGroup = Regex("""group-title="([^"]*)"""").find(trimmed)?.groupValues?.get(1)
                    ?.ifBlank { source.category } ?: source.category
            } else if (!trimmed.startsWith("#") && trimmed.startsWith("http", ignoreCase = true)) {
                val title = cleanTitleText(currentTitle.ifBlank { trimmed.substringAfterLast("/").substringBefore("?") })
                if (matchesQuery(title, searchQuery)) {
                    val mediaType = when {
                        SERIES_EPISODE_PATTERN.containsMatchIn(title) ||
                            currentGroup.contains("serie", ignoreCase = true) -> MediaType.SERIES
                        trimmed.contains(".m3u8", ignoreCase = true) &&
                            !currentGroup.contains("pelicula", ignoreCase = true) -> MediaType.LIVE
                        else -> MediaType.MOVIE
                    }
                    items.add(
                        CatalogMediaItem(
                            id = "${source.id}_m3u_${items.size}",
                            title = title,
                            posterUrl = currentLogo,
                            detailUrl = trimmed,
                            directStreamUrl = trimmed,
                            sourceId = source.id,
                            sourceName = source.name,
                            category = currentGroup,
                            mediaType = mediaType,
                            year = extractYear(title),
                            useDesktopMode = source.useDesktopMode
                        )
                    )
                }
                currentTitle = ""
                currentLogo = ""
                currentGroup = source.category
            }
        }
        return items.take(60)
    }

    private fun extractJsonLdCatalog(
        doc: Document,
        source: ExtractionSourceDescriptor,
        searchQuery: String
    ): List<CatalogMediaItem> {
        val results = mutableListOf<CatalogMediaItem>()
        doc.select("script[type='application/ld+json']").forEach { script ->
            val raw = script.data().trim()
            runCatching {
                if (raw.startsWith("{")) {
                    parseJsonLdObject(JSONObject(raw), source, searchQuery, results)
                } else if (raw.startsWith("[")) {
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { parseJsonLdObject(it, source, searchQuery, results) }
                    }
                }
            }
        }
        return results
    }

    private fun parseJsonLdObject(
        obj: JSONObject,
        source: ExtractionSourceDescriptor,
        searchQuery: String,
        out: MutableList<CatalogMediaItem>
    ) {
        val type = obj.optString("@type")
        if (type.equals("ItemList", ignoreCase = true)) {
            val elements = obj.optJSONArray("itemListElement") ?: return
            for (i in 0 until elements.length()) {
                val el = elements.optJSONObject(i) ?: continue
                val inner = el.optJSONObject("item") ?: el
                parseJsonLdObject(inner, source, searchQuery, out)
            }
            return
        }
        if (type in listOf("Movie", "TVSeries", "VideoObject", "CreativeWork")) {
            val title = cleanTitleText(obj.optString("name"))
            val url = obj.optString("url").ifBlank { obj.optString("contentUrl") }
            val image = when (val img = obj.opt("image")) {
                is String -> img
                is JSONObject -> img.optString("url")
                is JSONArray -> img.optString(0)
                else -> ""
            }
            if (title.isNotBlank() && url.startsWith("http") && matchesQuery(title, searchQuery)) {
                val direct = obj.optString("contentUrl").takeIf { VideoStreamExtractor.isDirectVideoUrl(it) }.orEmpty()
                out.add(
                    CatalogMediaItem(
                        id = "${source.id}_ld_${out.size}",
                        title = title,
                        posterUrl = image,
                        detailUrl = url,
                        directStreamUrl = direct,
                        sourceId = source.id,
                        sourceName = source.name,
                        category = source.category,
                        mediaType = if (type.equals("TVSeries", ignoreCase = true)) MediaType.SERIES else MediaType.MOVIE,
                        year = extractYear(obj.optString("datePublished").ifBlank { title }),
                        synopsis = obj.optString("description"),
                        useDesktopMode = source.useDesktopMode
                    )
                )
            }
        }
    }

    // --- DOM Parsing Helpers ---

    private fun extractCardTitle(card: Element, linkEl: Element?): String {
        val heading = card.selectFirst(
            "h1, h2, h3, h4, .title, .Title, .name, .entry-title, .movie-title, .film-name"
        )?.text()?.trim()
        if (!heading.isNullOrBlank()) return heading
        val linkTitle = linkEl?.attr("title")?.trim()
        if (!linkTitle.isNullOrBlank()) return linkTitle
        val imgAlt = card.selectFirst("img")?.attr("alt")?.trim()
        if (!imgAlt.isNullOrBlank()) return imgAlt
        return linkEl?.text()?.trim().orEmpty()
    }

    private fun extractPosterFromCard(card: Element): String {
        extractPosterFromElement(card.selectFirst("img"))?.takeIf { it.isNotBlank() }?.let { return it }
        card.selectFirst("picture source[srcset], source[data-srcset]")?.let { src ->
            val candidate = src.attr("srcset").ifBlank { src.attr("data-srcset") }
                .split(",").firstOrNull()?.trim()?.substringBefore(" ").orEmpty()
            if (candidate.startsWith("http")) return candidate
        }
        // Check inline CSS background-image on card or children
        card.select("[style*=background-image]").firstOrNull()?.let { bgEl ->
            val match = Regex("""url\(['"]?(https?://[^'")]+)['"]?\)""").find(bgEl.attr("style"))
            if (match != null) return match.groupValues[1]
        }
        return ""
    }

    private fun extractPosterFromElement(el: Element?): String {
        if (el == null) return ""
        val attrs = listOf("data-src", "data-lazy-src", "data-original", "data-url", "data-bg", "src")
        for (attr in attrs) {
            val abs = el.absUrl(attr)
            if (abs.startsWith("http", ignoreCase = true) && !abs.contains("data:image")) {
                return abs
            }
        }
        val srcset = el.attr("srcset").ifBlank { el.attr("data-srcset") }.trim()
        if (srcset.isNotBlank()) {
            val firstCandidate = srcset.split(",").firstOrNull()?.trim()?.substringBefore(" ").orEmpty()
            if (firstCandidate.startsWith("http")) return firstCandidate
        }
        return ""
    }

    private fun isNavigationChrome(el: Element): Boolean {
        val ownTag = el.tagName().lowercase()
        if (ownTag in listOf("nav", "header", "footer", "aside")) return true
        val ownMeta = "${el.id()} ${el.className()}".lowercase()
        if (NAVIGATION_AND_WIDGET_MARKERS.any { ownMeta.contains(it) }) return true
        return el.parents().any { parent ->
            if (parent.tagName().lowercase() in listOf("nav", "header", "footer", "aside")) return@any true
            val pMeta = "${parent.id()} ${parent.className()}".lowercase()
            NAVIGATION_AND_WIDGET_MARKERS.any { pMeta.contains(it) }
        }
    }

    private fun isUnrelatedLayoutContainer(el: Element): Boolean {
        val ownMeta = "${el.id()} ${el.className()}".lowercase()
        if (el.tagName().lowercase() in listOf("nav", "header", "footer", "aside")) return true
        if (UNRELATED_CONTAINER_MARKERS.any { ownMeta.contains(it) }) return true
        return el.parents().any { parent ->
            if (parent.tagName().lowercase() in listOf("nav", "header", "footer", "aside")) return@any true
            val pMeta = "${parent.id()} ${parent.className()}".lowercase()
            UNRELATED_CONTAINER_MARKERS.any { pMeta.contains(it) }
        }
    }

    private fun extractSeriesSlugTokens(pageUrl: String): Set<String> {
        val path = runCatching { URI(pageUrl).path.orEmpty().lowercase() }.getOrDefault("")
        val segments = path.trim('/').split('/').filter { it.isNotBlank() }
        val lastSeg = segments.lastOrNull().orEmpty()
        if (lastSeg.length < 3 || OPAQUE_ID_TOKEN_REGEX.matches(lastSeg)) return emptySet()
        return lastSeg.split('-', '_')
            .map { normalizeSearchText(it) }
            .filter {
                it.length >= 3 &&
                    it !in EPISODE_URL_GENERIC_WORDS &&
                    it !in SEARCH_STOP_WORDS &&
                    !it.all(Char::isDigit) &&
                    !OPAQUE_ID_TOKEN_REGEX.matches(it)
            }
            .toSet()
    }

    private fun extractSeriesBindingTokens(pageUrl: String, seriesTitle: String): Set<String> {
        val tokens = linkedSetOf<String>()
        tokens.addAll(extractSeriesSlugTokens(pageUrl))
        if (seriesTitle.isNotBlank()) {
            val cleanTitle = TRAILING_YEAR_REGEX.replace(normalizeSearchText(seriesTitle), "").trim()
            cleanTitle.split(' ')
                .map { it.trim() }
                .filter {
                    it.length >= 3 &&
                        it !in EPISODE_URL_GENERIC_WORDS &&
                        it !in SEARCH_STOP_WORDS &&
                        !it.all(Char::isDigit) &&
                        !OPAQUE_ID_TOKEN_REGEX.matches(it)
                }
                .forEach { tokens.add(it) }
        }
        return tokens
    }

    private fun isForeignSeriesEpisodeHref(href: String, seriesBindingTokens: Set<String>): Boolean {
        if (seriesBindingTokens.isEmpty()) return false
        val path = runCatching { URI(href).path.orEmpty().lowercase() }.getOrDefault("")
        val segments = path.trim('/').split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return false
        val relevantSegments = segments.takeLast(3)
        val hrefTokens = relevantSegments.flatMap { seg ->
            seg.split('-', '_')
        }
            .map { normalizeSearchText(it) }
            .filter { token ->
                token.length >= 3 &&
                    token !in EPISODE_URL_GENERIC_WORDS &&
                    token !in SEARCH_STOP_WORDS &&
                    !token.all(Char::isDigit) &&
                    !EPISODE_CODE_TOKEN_REGEX.matches(token) &&
                    !OPAQUE_ID_TOKEN_REGEX.matches(token)
            }
        if (hrefTokens.isEmpty()) return false
        val combinedHrefSlug = hrefTokens.joinToString("")
        if (combinedHrefSlug.length < 5) return false
        return hrefTokens.none { it in seriesBindingTokens }
    }

    private val EPISODE_CODE_TOKEN_REGEX = Regex("""^(?:[st]\d+e?\d+|\d+x\d+|(?:ep|epi|cap|part)\d+)$""")
    private val OPAQUE_ID_TOKEN_REGEX = Regex("""^(?:tt\d{5,}|\d{3,}|[a-f0-9]{12,})$""")

    private fun isPlausibleMediaDetailUrl(url: String, pageUrl: String): Boolean {
        if (!url.startsWith("http", ignoreCase = true)) return false
        val clean = url.trimEnd('/')
        if (clean == pageUrl.trimEnd('/')) return false
        val lower = clean.lowercase()
        val rejectedFragments = listOf(
            "/login", "/register", "/signup", "/dmca", "/privacy", "/terms",
            "/contact", "/contacto", "/about", "/tag/", "/author/", "javascript:", "#"
        )
        return rejectedFragments.none { lower.contains(it) }
    }

    private fun isJunkNavTitle(title: String): Boolean {
        val lower = title.lowercase().trim()
        return lower in setOf(
            "inicio", "home", "login", "registro", "dmca", "contacto", "política",
            "ver más", "ver todo", "siguiente", "anterior", "películas", "series", "hd", "cam"
        )
    }

    private fun cleanTitleText(raw: String): String {
        return TITLE_NOISE_REGEX.replace(raw, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .take(100)
    }

    private fun extractYear(text: String): String {
        return YEAR_EXTRACT_REGEX.find(text)?.value.orEmpty()
    }

    private fun classifyCardMediaType(card: Element, title: String, url: String, category: String): MediaType {
        val clsAndText = "${card.className()} ${card.selectFirst(".badge, .type, .tag, span")?.text().orEmpty()} $title $url $category".lowercase()
        return when {
            clsAndText.contains("en vivo") || clsAndText.contains("live") || url.lowercase().endsWith(".m3u8") -> MediaType.LIVE
            clsAndText.contains("serie") || clsAndText.contains("tvshow") || clsAndText.contains("/tv/") ||
                clsAndText.contains("temporada") || clsAndText.contains("season") ||
                clsAndText.contains("episod") || clsAndText.contains("anime") ||
                SERIES_EPISODE_PATTERN.containsMatchIn(title) -> MediaType.SERIES
            else -> MediaType.MOVIE
        }
    }

    private fun guessMediaType(title: String, url: String, category: String): MediaType {
        val combined = "$title $url $category".lowercase()
        return when {
            combined.contains("en vivo") || combined.contains("live") || combined.contains(".m3u8") -> MediaType.LIVE
            combined.contains("serie") || combined.contains("temporada") || combined.contains("season") ||
                combined.contains("episod") || combined.contains("anime") ||
                SERIES_EPISODE_PATTERN.containsMatchIn(title) -> MediaType.SERIES
            else -> MediaType.MOVIE
        }
    }

    private suspend fun extractWebsiteSearch(
        source: ExtractionSourceDescriptor,
        query: String,
        page: Int
    ): List<CatalogMediaItem> {
        val origin = extractOrigin(source.url)
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        if (origin.isBlank()) {
            val raw = fetcher.fetchHttp(source.url, source.useDesktopMode)
            val doc = Jsoup.parse(raw, source.url)
            val out = mutableListOf<CatalogMediaItem>()
            extractFromDocument(doc, source.url, source, query, out, hashSetOf())
            return out
        }

        // Check PeerTube instance first if applicable
        if (source.url.contains("framatube", ignoreCase = true) || source.url.contains("peertube", ignoreCase = true)) {
            val pt = runCatching { extractPeerTubeCatalog(origin, source, query, page) }.getOrNull()
            if (pt != null) return pt
        }

        val collected = mutableListOf<CatalogMediaItem>()
        val seenUrls = hashSetOf<String>()

        val isGenreQuery = isKnownGenreQuery(query)

        var sawSpaShellHtml = false

        suspend fun probeEndpoints(
            targetOrigin: String,
            endpoints: List<String>,
            requireTitleMatch: Boolean,
            knownSpecificCount: Int = 0
        ): Triple<Boolean, Boolean, Throwable?> {
            var anySuccess = false
            var fatalErr = false
            var err: Throwable? = null

            for ((idx, searchUrl) in endpoints.withIndex()) {
                try {
                    val html = fetcher.fetchHttp(
                        url = searchUrl,
                        useDesktopMode = source.useDesktopMode,
                        referer = targetOrigin
                    )
                    anySuccess = true
                    if (!sawSpaShellHtml && html.length in 100..28_000 &&
                        (html.contains("id=\"root\"", ignoreCase = true) ||
                            html.contains("id=\"app\"", ignoreCase = true) ||
                            html.contains("__NEXT_DATA__", ignoreCase = true) ||
                            html.contains("ng-app", ignoreCase = true))
                    ) {
                        sawSpaShellHtml = true
                    }
                    if (html.trimStart().startsWith("#EXTM3U")) {
                        val m3u = if (page <= 1) parseM3uPlaylist(html, source, query) else emptyList()
                        m3u.forEach { if (seenUrls.add(it.detailUrl)) collected.add(it) }
                        return Triple(true, false, null)
                    }
                    val doc = Jsoup.parse(html, searchUrl)
                    if (page == 1 && (html.contains("PeerTube", ignoreCase = true) ||
                            doc.selectFirst("meta[property='og:platform'][content*='PeerTube']") != null)
                    ) {
                        val pt = runCatching { extractPeerTubeCatalog(targetOrigin, source, query, page) }.getOrNull()
                        if (!pt.isNullOrEmpty()) {
                            pt.forEach { if (seenUrls.add(it.detailUrl)) collected.add(it) }
                            return Triple(true, false, null)
                        }
                    }
                    val pageItems = mutableListOf<CatalogMediaItem>()
                    extractStreamFlixPresetCatalog(
                        origin = targetOrigin,
                        doc = doc,
                        rawBody = html,
                        source = source,
                        searchQuery = "",
                        out = pageItems,
                        seenUrls = seenUrls
                    )
                    if (pageItems.isEmpty()) {
                        extractFromDocument(
                            doc = doc,
                            pageUrl = searchUrl,
                            source = source,
                            searchQuery = "",
                            out = pageItems,
                            seenUrls = seenUrls,
                            minCardsPerSelector = 1
                        )
                    }
                    if (pageItems.isEmpty()) {
                        extractNextDataCatalogItems(doc, targetOrigin, source, seenUrls, pageItems)
                    }
                    val nonPromoItems = pageItems.filterNot { item ->
                        isTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis)
                    }
                    val tokenMatched = if (requireTitleMatch) {
                        val strict = nonPromoItems.filter { item ->
                            isStrictTitleMatchForSearch(item.title, query, candidateYear = item.year)
                        }
                        if (strict.isNotEmpty() || !source.isCustom) {
                            strict
                        } else {
                            nonPromoItems.filter { item -> matchesQuery(item.title, query, item.year) }
                        }
                    } else {
                        nonPromoItems
                    }
                    val matched = tokenMatched
                    if (matched.isNotEmpty()) {
                        collected.addAll(matched)
                        break
                    }
                    // Si la web tiene endpoint específico conocido y devolvió HTML 200 limpio sin coincidencias,
                    // evitamos probar rutas genéricas innecesarias para acelerar la búsqueda global.
                    if (knownSpecificCount > 0 && idx >= knownSpecificCount - 1 && !source.isCustom) {
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e is HttpStatusException && e.code == 409) {
                        throw e
                    }
                    if (e !is HttpStatusException || e.code != 404 || err == null) {
                        err = e
                    }
                    // On SiteChallengeException keep trying remaining endpoints (e.g. /wp-json API) on custom sites;
                    // for known presets with a specific search endpoint, short-circuit immediately.
                    val isHardHostDown = e !is SiteChallengeException &&
                        (e !is HttpStatusException || e.code in setOf(401, 403, 429, 500, 502, 503, 504))
                    if (isHardHostDown) {
                        fatalErr = true
                        break
                    }
                    if (e is SiteChallengeException) {
                        fatalErr = true
                        if (!source.isCustom && knownSpecificCount > 0) {
                            break
                        }
                    }
                }
            }
            return Triple(anySuccess, fatalErr && !anySuccess, err)
        }

        suspend fun searchOrigin(targetOrigin: String): Triple<Boolean, Boolean, Throwable?> {
            if (isGenreQuery) {
                val genreEndpoints = buildSiteGenreEndpoints(targetOrigin, query, page).take(4)
                val genreOutcome = probeEndpoints(
                    targetOrigin = targetOrigin,
                    endpoints = genreEndpoints,
                    requireTitleMatch = false,
                    knownSpecificCount = if (hasSpecificSearchEndpoint(targetOrigin)) 2 else 0
                )
                if (collected.isNotEmpty() || genreOutcome.second) {
                    return genreOutcome
                }
            }
            val specificCount = buildSpecificSiteSearchEndpoints(targetOrigin, encoded, page).size
            val endpointLimit = when {
                source.isCustom -> 6
                specificCount > 0 -> (specificCount + 2).coerceIn(2, 5)
                else -> 4
            }
            val searchEndpoints = buildSiteSearchEndpoints(targetOrigin, encoded, page).take(endpointLimit)
            return probeEndpoints(
                targetOrigin = targetOrigin,
                endpoints = searchEndpoints,
                requireTitleMatch = !isGenreQuery,
                knownSpecificCount = specificCount
            )
        }

        val hasKnownSpecificEndpoint = hasSpecificSearchEndpoint(origin)
        var (anySuccessfulFetch, fatalHostError, lastError) = searchOrigin(origin)

        // Mirror domain failover whenever primary host returns no items or fails (cap to 1 best healthy mirror for presets)
        if (collected.isEmpty() && (!anySuccessfulFetch || fatalHostError || lastError != null)) {
            val allMirrors = mirrorOriginsFor(origin)
            val candidateMirrors = if (source.isCustom) allMirrors else allMirrors.take(1)
            for (mirrorOrigin in candidateMirrors) {
                val mirrorOutcome = searchOrigin(mirrorOrigin)
                if (mirrorOutcome.first) {
                    anySuccessfulFetch = true
                }
                if (collected.isNotEmpty()) {
                    fatalHostError = false
                    lastError = null
                    break
                }
                if (mirrorOutcome.first && !mirrorOutcome.second) {
                    fatalHostError = false
                    lastError = null
                }
            }
        }

        if (collected.isEmpty() && !fatalHostError && (!hasKnownSpecificEndpoint || source.isCustom || !anySuccessfulFetch)) {
            val wp = runCatching {
                extractWordPressCatalog(origin, source, query)
            }.getOrNull().orEmpty()
            wp.forEach { item ->
                if (!isTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis) &&
                    matchesQuery(item.title, query, item.year) &&
                    seenUrls.add(item.detailUrl)
                ) {
                    collected.add(item)
                }
            }
        }

        if (collected.isEmpty() && page == 1 && !fatalHostError && !hasKnownSpecificEndpoint) {
            try {
                val homeHtml = fetcher.fetchHttp(
                    url = source.url,
                    useDesktopMode = source.useDesktopMode
                )
                anySuccessfulFetch = true
                if (homeHtml.trimStart().startsWith("#EXTM3U")) {
                    return parseM3uPlaylist(homeHtml, source, query)
                }
                val homeDoc = Jsoup.parse(homeHtml, source.url)
                val homeItems = mutableListOf<CatalogMediaItem>()
                extractFromDocument(homeDoc, source.url, source, searchQuery = "", out = homeItems, seenUrls = hashSetOf())
                if (homeItems.isEmpty()) {
                    extractNextDataCatalogItems(homeDoc, origin, source, hashSetOf(), homeItems)
                }
                homeItems.filter { item ->
                    !isTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis) &&
                        matchesQuery(item.title, query, item.year)
                }.forEach { item ->
                    if (seenUrls.add(item.detailUrl)) {
                        collected.add(item)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }

        // JS/SPA or Cloudflare-protected sites: render primary search URL via WebView DOM when HTTP search yields nothing
        if (collected.isEmpty() && (source.isCustom || sawSpaShellHtml) && page == 1) {
            val webViewCandidates = buildSiteSearchEndpoints(origin, encoded, page).take(2) + listOf(source.url)
            for (wvUrl in webViewCandidates.distinct()) {
                val rendered = runCatching {
                    fetcher.renderDomWithWebView(wvUrl, source.useDesktopMode)
                }.getOrNull()
                if (rendered.isNullOrBlank() || DefaultWebPageFetcher.detectInteractiveChallenge(200, rendered).first) {
                    continue
                }
                anySuccessfulFetch = true
                val wvDoc = Jsoup.parse(rendered, wvUrl)
                val wvItems = mutableListOf<CatalogMediaItem>()
                extractStreamFlixPresetCatalog(
                    origin = origin,
                    doc = wvDoc,
                    rawBody = rendered,
                    source = source,
                    searchQuery = "",
                    out = wvItems,
                    seenUrls = hashSetOf()
                )
                if (wvItems.isEmpty()) {
                    extractFromDocument(
                        doc = wvDoc,
                        pageUrl = wvUrl,
                        source = source,
                        searchQuery = "",
                        out = wvItems,
                        seenUrls = hashSetOf(),
                        minCardsPerSelector = 1
                    )
                }
                if (wvItems.isEmpty()) {
                    extractNextDataCatalogItems(wvDoc, origin, source, hashSetOf(), wvItems)
                }
                val filteredWv = wvItems.filter { item ->
                    !isTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis) &&
                        (isGenreQuery || matchesQuery(item.title, query, item.year))
                }
                filteredWv.forEach { item ->
                    if (seenUrls.add(item.detailUrl)) {
                        collected.add(item)
                    }
                }
                if (collected.isNotEmpty()) {
                    lastError = null
                    break
                }
            }
        }

        if (collected.isEmpty() && !anySuccessfulFetch && lastError != null) {
            throw lastError
        }

        return collected.take(100)
    }

    private fun extractNextDataCatalogItems(
        doc: Document,
        origin: String,
        source: ExtractionSourceDescriptor,
        seenUrls: HashSet<String>,
        out: MutableList<CatalogMediaItem>
    ) {
        val nextText = doc.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val root = JSONObject(nextText)
            fun walk(node: Any?) {
                when (node) {
                    is JSONObject -> {
                        val rawTitle = node.optString("title").ifBlank { node.optString("name") }.trim()
                        val rawUrl = node.optString("url").ifBlank { node.optString("link") }.trim()
                        val slug = node.optString("slug").trim()
                        val poster = node.optString("poster").ifBlank { node.optString("image") }.ifBlank { node.optString("thumbnail") }.trim()
                        val mediaTypeRaw = node.optString("type").ifBlank { node.optString("postType") }.lowercase()
                        val candidateUrl = when {
                            rawUrl.startsWith("http", true) -> rawUrl
                            rawUrl.startsWith("/") && origin.isNotBlank() -> "$origin$rawUrl"
                            slug.isNotBlank() && origin.isNotBlank() -> {
                                val prefix = if (mediaTypeRaw.contains("serie") || mediaTypeRaw.contains("tv")) "serie" else "pelicula"
                                "$origin/$prefix/$slug"
                            }
                            else -> ""
                        }
                        if (rawTitle.length >= 2 && candidateUrl.startsWith("http") &&
                            isPlausibleMediaDetailUrl(candidateUrl, source.url) && seenUrls.add(candidateUrl)
                        ) {
                            val qualityHint = extractQualityHintFromTexts(
                                rawTitle,
                                node.optString("quality"),
                                node.optString("calidad")
                            )
                            val title = cleanTitleText(rawTitle)
                            val overview = node.optString("overview").ifBlank { node.optString("description") }
                            if (title.length >= 2 && !isJunkNavTitle(title) && !isTrailerOrPromoMedia(title, candidateUrl, overview)) {
                                val normalizedPoster = when {
                                    poster.startsWith("http", true) -> poster
                                    poster.startsWith("/") && origin.isNotBlank() -> "$origin$poster"
                                    else -> ""
                                }
                                val mType = when {
                                    mediaTypeRaw.contains("serie") || mediaTypeRaw.contains("tv") -> MediaType.SERIES
                                    else -> guessMediaType(title, candidateUrl, source.category)
                                }
                                out.add(
                                    CatalogMediaItem(
                                        id = "${source.id}_next_${out.size}",
                                        title = title,
                                        posterUrl = normalizedPoster,
                                        detailUrl = candidateUrl,
                                        sourceId = source.id,
                                        sourceName = source.name,
                                        category = source.category,
                                        mediaType = mType,
                                        year = extractYear("${node.optString("year")} ${node.optString("release_date")} $rawTitle"),
                                        synopsis = node.optString("overview").ifBlank { node.optString("description") },
                                        useDesktopMode = source.useDesktopMode,
                                        qualityHint = qualityHint
                                    )
                                )
                            }
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            if (key.lowercase() in EXCLUDED_NEXT_DATA_KEYS) continue
                            val child = node.opt(key)
                            if (child is JSONObject || child is JSONArray) walk(child)
                        }
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) walk(node.opt(i))
                    }
                }
            }
            walk(root)
        }
    }

    private fun extractQualityHintFromCard(card: Element, rawTitle: String): String {
        val badgeText = card.select(".calidad, .quality, .Qlty, .cal, [class*=quality], [class*=calidad], .badge, .tag")
            .joinToString(" ") { it.text() }
        return extractQualityHintFromTexts(badgeText, rawTitle)
    }

    private fun extractQualityHintFromTexts(vararg texts: String): String {
        val joined = texts.joinToString(" ")
        return when {
            QUALITY_4K_REGEX.containsMatchIn(joined) -> "4K"
            QUALITY_1080P_REGEX.containsMatchIn(joined) -> "1080p"
            QUALITY_720P_REGEX.containsMatchIn(joined) -> "720p"
            QUALITY_CAM_REGEX.containsMatchIn(joined) -> "CAM"
            QUALITY_480P_SIMPLE_REGEX.containsMatchIn(joined) -> "480p"
            QUALITY_HD_SIMPLE_REGEX.containsMatchIn(joined) -> "HD"
            else -> ""
        }
    }

    private fun extractQualityTagsFromDetail(
        doc: Document,
        item: CatalogMediaItem,
        streams: List<ExtractedStream>
    ): List<String> {
        val texts = buildList {
            doc.select(".calidad, .quality, .Qlty, .cal, [class*=quality], [class*=calidad], .meta, .data, .sheader .extra span")
                .forEach { add(it.text()) }
            doc.selectFirst("meta[property=og:title]")?.attr("content")?.let { add(it) }
            doc.selectFirst("h1")?.text()?.let { add(it) }
            doc.selectFirst("script#__NEXT_DATA__")?.data()?.take(6000)?.let { add(it) }
            if (item.qualityHint.isNotBlank()) add(item.qualityHint)
            streams.forEach {
                add(it.label)
                add(it.url)
            }
        }
        val combined = texts.joinToString(" ")
        val tags = linkedSetOf<String>()
        if (QUALITY_4K_REGEX.containsMatchIn(combined)) tags.add("4K UHD")
        if (QUALITY_1080P_REGEX.containsMatchIn(combined)) tags.add("1080p")
        if (QUALITY_720P_REGEX.containsMatchIn(combined)) tags.add("720p")
        if (QUALITY_480P_DETAIL_REGEX.containsMatchIn(combined)) tags.add("480p")
        if (QUALITY_CAM_REGEX.containsMatchIn(combined)) tags.add("CAM")
        if (QUALITY_HD_DETAIL_REGEX.containsMatchIn(combined)) tags.add("HD")
        if (streams.any { it.isDirectMedia }) tags.add("Directo")
        return tags.toList()
    }

    private fun orderSearchResults(
        items: List<CatalogMediaItem>,
        query: String
    ): List<CatalogMediaItem> {
        if (items.size <= 1) return items
        return items.sortedWith(
            compareByDescending<CatalogMediaItem> { item ->
                scoreSearchItemRelevance(item, query)
            }.thenByDescending { it.year.toIntOrNull() ?: 0 }
                .thenBy { it.title.lowercase() }
        )
    }

    private fun matchesQueryTokens(text: String, query: String): Boolean {
        val normQuery = normalizeSearchText(query)
        if (normQuery.isBlank()) return true
        val normText = normalizeSearchText(text)
        if (normText.isBlank()) return false

        if (containsPhraseWithWordBoundary(normText, normQuery)) {
            return true
        }

        // Handle spaced vs unspaced titles like "spiderman" <-> "spider man" without matching mid-word substrings
        val compactQuery = normQuery.replace(" ", "")
        if (compactQuery.length >= 6) {
            val textWords = normText.split(' ').filter { it.isNotBlank() }
            for (start in textWords.indices) {
                val sb = StringBuilder()
                for (end in start until minOf(textWords.size, start + 4)) {
                    sb.append(textWords[end])
                    val joined = sb.toString()
                    if (joined == compactQuery || (compactQuery.length >= 7 && (joined == "${compactQuery}s" || joined == "${compactQuery}es"))) {
                        return true
                    }
                    if (joined.length > compactQuery.length + 2) break
                }
            }
        }

        val tokens = significantSearchTokens(normQuery)
        if (tokens.isEmpty()) return true
        val matchedCount = tokens.count { token ->
            if (token.length <= 4) {
                containsTokenWithWordBoundary(normText, token)
            } else {
                containsTokenWithStrictBoundary(normText, token)
            }
        }
        return if (tokens.size <= 3) {
            matchedCount == tokens.size
        } else {
            matchedCount * 100 >= tokens.size * 85
        }
    }

    private fun containsTokenWithWordBoundary(normText: String, token: String): Boolean {
        if (token.isEmpty() || normText.length < token.length) return false
        var idx = normText.indexOf(token)
        while (idx >= 0) {
            val startOk = idx == 0 || normText[idx - 1].isWhitespace()
            val endIdx = idx + token.length
            val endOk = endIdx == normText.length || normText[endIdx].isWhitespace()
            if (startOk && endOk) return true
            idx = normText.indexOf(token, idx + 1)
        }
        return false
    }

    private fun containsTokenWithStrictBoundary(normText: String, token: String): Boolean {
        if (token.isEmpty() || normText.length < token.length) return false
        var idx = normText.indexOf(token)
        while (idx >= 0) {
            val startOk = idx == 0 || normText[idx - 1].isWhitespace()
            if (startOk) {
                val endIdx = idx + token.length
                val endOk = when {
                    endIdx == normText.length || normText[endIdx].isWhitespace() -> true
                    endIdx + 1 <= normText.length && normText[endIdx] == 's' &&
                        (endIdx + 1 == normText.length || normText[endIdx + 1].isWhitespace()) -> true
                    endIdx + 2 <= normText.length && normText[endIdx] == 'e' && normText[endIdx + 1] == 's' &&
                        (endIdx + 2 == normText.length || normText[endIdx + 2].isWhitespace()) -> true
                    else -> false
                }
                if (endOk) return true
            }
            idx = normText.indexOf(token, idx + 1)
        }
        return false
    }

    private fun containsPhraseWithWordBoundary(normText: String, phrase: String): Boolean {
        return if (phrase.length <= 4) {
            containsTokenWithWordBoundary(normText, phrase)
        } else {
            containsTokenWithStrictBoundary(normText, phrase)
        }
    }

    private fun matchesQuery(text: String, query: String, candidateYear: String = ""): Boolean {
        if (query.isBlank() || isKnownGenreQuery(query)) return true
        return isStrictTitleMatchForSearch(text, query, candidateYear = candidateYear)
    }

    private fun normalizeSearchText(raw: String): String {
        return normalizeSearchTextStatic(raw)
    }

    /**
     * Busca automáticamente la misma serie en otras fuentes activas cuando la página original
     * no muestra su lista de episodios o tiene temporadas incompletas.
     */
    suspend fun recoverEpisodesFromAlternateSources(
        item: CatalogMediaItem,
        activeSources: List<ExtractionSourceDescriptor>
    ): ExtractedMediaDetail? = withContext(Dispatchers.IO) {
        val cleanTitle = TRAILING_YEAR_REGEX.replace(cleanTitleText(item.title), "").trim()
        val expectedYear = extractYearToken(item.year).ifBlank { extractYearToken(item.title) }
        if (cleanTitle.length < 2 || activeSources.isEmpty()) return@withContext null

        val candidateSources = activeSources
            .filter { src ->
                val lowerUrl = src.url.lowercase()
                src.id != item.sourceId &&
                    !src.name.equals(item.sourceName, ignoreCase = true) &&
                    !lowerUrl.endsWith(".m3u") &&
                    !lowerUrl.endsWith(".m3u8") &&
                    !HostHealthTracker.isInCooldown(src.url) &&
                    !com.streamnext.app.core.ProtectionShieldManager.isHostCaptchaWalled(src.url)
            }
            .sortedWith(
                compareByDescending<ExtractionSourceDescriptor> { src ->
                    val catLower = src.category.lowercase()
                    val urlLower = src.url.lowercase()
                    val seriesAffinity = if (
                        catLower.contains("serie") || catLower.contains("anime") ||
                        urlLower.contains("poseidon") || urlLower.contains("cuevana") ||
                        urlLower.contains("seriesflix") || urlLower.contains("flixlatam") ||
                        urlLower.contains("sololatino") || urlLower.contains("animeflv") ||
                        urlLower.contains("tioanime")
                    ) 30 else 0
                    HostHealthTracker.healthScoreBonus(src.url) + seriesAffinity
                }
            )
            .take(8)

        if (candidateSources.isEmpty()) return@withContext null

        val matchedCandidates = coroutineScope {
            candidateSources.map { src ->
                async {
                    runCatching {
                        withTimeoutOrNull(7_500L) {
                            searchSource(src, cleanTitle, page = 1).getOrDefault(emptyList())
                        }.orEmpty()
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }.filter { cand ->
            !isTrailerOrPromoMedia(cand.title, cand.detailUrl, cand.synopsis) &&
                isStrictCrossSourceMatch(
                    expectedTitle = item.title,
                    expectedYear = expectedYear,
                    expectedType = MediaType.SERIES,
                    candidate = cand
                )
        }.sortedWith(
            compareByDescending<CatalogMediaItem> { cand ->
                val exact = normalizeStrictTitle(cand.title) == normalizeStrictTitle(cleanTitle)
                val seriesHint = cand.mediaType == MediaType.SERIES || cand.detailUrl.contains("serie", true)
                (if (exact) 100 else 0) + (if (seriesHint) 40 else 0) + HostHealthTracker.healthScoreBonus(cand.detailUrl)
            }
        ).distinctBy { it.detailUrl }.take(4)

        if (matchedCandidates.isEmpty()) return@withContext null

        val detailedResults = coroutineScope {
            matchedCandidates.map { cand ->
                async {
                    runCatching {
                        withTimeoutOrNull(9_000L) {
                            extractMediaDetail(cand).getOrNull()
                        }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }

        val richest = detailedResults
            .filter { det ->
                det.episodes.isNotEmpty() &&
                    isStrictTitleEquivalent(
                        expectedTitle = item.title,
                        expectedYear = expectedYear,
                        candidateTitle = det.item.title,
                        candidateYear = det.year.ifBlank { det.item.year }
                    )
            }
            .maxByOrNull { it.episodes.size }
            ?: return@withContext null

        richest.copy(
            episodesSourceNote = "Episodios recuperados desde ${richest.item.sourceName}"
        )
    }

    /**
     * Busca automáticamente la ficha completa (streams y/o episodios) en fuentes activas alternativas
     * cuando el sitio original bloquea con reCAPTCHA real o falla al conectar.
     */
    suspend fun findAlternateMediaDetail(
        item: CatalogMediaItem,
        activeSources: List<ExtractionSourceDescriptor>
    ): ExtractedMediaDetail? = withContext(Dispatchers.IO) {
        val cleanTitle = TRAILING_YEAR_REGEX.replace(cleanTitleText(item.title), "").trim()
        val expectedYear = extractYearToken(item.year).ifBlank { extractYearToken(item.title) }
        if (cleanTitle.length < 2 || activeSources.isEmpty()) return@withContext null

        val candidateSources = activeSources
            .filter { src ->
                val lowerUrl = src.url.lowercase()
                src.id != item.sourceId &&
                    !src.name.equals(item.sourceName, ignoreCase = true) &&
                    !lowerUrl.endsWith(".m3u") &&
                    !lowerUrl.endsWith(".m3u8") &&
                    !HostHealthTracker.isInCooldown(src.url) &&
                    !com.streamnext.app.core.ProtectionShieldManager.isHostCaptchaWalled(src.url)
            }
            .sortedByDescending { src ->
                val catLower = src.category.lowercase()
                val matchBonus = if (item.mediaType == MediaType.SERIES &&
                    (catLower.contains("serie") || catLower.contains("anime"))
                ) 25 else 0
                HostHealthTracker.healthScoreBonus(src.url) + matchBonus
            }
            .take(8)

        if (candidateSources.isEmpty()) return@withContext null

        val matchedCandidates = coroutineScope {
            candidateSources.map { src ->
                async {
                    runCatching {
                        withTimeoutOrNull(7_500L) {
                            searchSource(src, cleanTitle, page = 1).getOrDefault(emptyList())
                        }.orEmpty()
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }.filter { cand ->
            !isTrailerOrPromoMedia(cand.title, cand.detailUrl, cand.synopsis) &&
                isStrictCrossSourceMatch(
                    expectedTitle = item.title,
                    expectedYear = expectedYear,
                    expectedType = item.mediaType,
                    candidate = cand
                )
        }.sortedWith(
            compareByDescending<CatalogMediaItem> { cand ->
                val exact = normalizeStrictTitle(cand.title) == normalizeStrictTitle(cleanTitle)
                val typeMatch = cand.mediaType == item.mediaType
                (if (exact) 100 else 0) + (if (typeMatch) 35 else 0) + HostHealthTracker.healthScoreBonus(cand.detailUrl)
            }
        ).distinctBy { it.detailUrl }.take(4)

        if (matchedCandidates.isEmpty()) return@withContext null

        val details = coroutineScope {
            matchedCandidates.map { cand ->
                async {
                    runCatching {
                        withTimeoutOrNull(10_000L) {
                            extractMediaDetail(cand).getOrNull()
                        }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
        }

        val best = details
            .filter { det ->
                val titleOk = isStrictTitleEquivalent(
                    expectedTitle = item.title,
                    expectedYear = expectedYear,
                    candidateTitle = det.item.title,
                    candidateYear = det.year.ifBlank { det.item.year }
                )
                val typeOk = when (item.mediaType) {
                    MediaType.MOVIE -> !(det.episodes.isNotEmpty() && det.streams.isEmpty())
                    MediaType.SERIES -> det.episodes.isNotEmpty() || det.item.mediaType == MediaType.SERIES
                    else -> true
                }
                titleOk && typeOk && (
                    det.episodes.isNotEmpty() ||
                        VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(det.streams, det.item.detailUrl)
                    )
            }
            .maxByOrNull { det ->
                val directCount = det.streams.count { it.isDirectMedia }
                (det.episodes.size * 50) + (directCount * 30) + det.streams.size
            } ?: return@withContext null

        com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
        best.copy(
            episodesSourceNote = if (best.episodes.isNotEmpty()) {
                "Cargado automáticamente desde ${best.item.sourceName}"
            } else {
                best.episodesSourceNote
            }
        )
    }

    /**
     * Failover automático entre fuentes activas cuando el origen elegido no conecta
     * o devuelve enlaces muertos para una película o episodio concreto.
     * Valida de forma estricta título, secuela, año, tipo de medio y temporada/episodio
     * para garantizar que jamás se reproduzca una película o capítulo diferente al pedido.
     */
    suspend fun findCrossSourceStreams(
        title: String,
        mediaType: MediaType,
        excludeSourceName: String,
        activeSources: List<ExtractionSourceDescriptor>,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        expectedYear: String = "",
        searchAllPages: Boolean = true,
        discardedUrls: Set<String> = emptySet(),
        maxSearchConcurrency: Int = 4,
        maxExtractConcurrency: Int = 2,
        maxMatchedSites: Int = 8
    ): List<ExtractedStream> = withContext(Dispatchers.IO) {
        val cleanTitle = TRAILING_YEAR_REGEX.replace(cleanTitleText(title), "").trim()
        val resolvedExpectedYear = extractYearToken(expectedYear).ifBlank { extractYearToken(title) }
        if (cleanTitle.length < 2 || activeSources.isEmpty()) return@withContext emptyList()

        val sortedSources = activeSources
            .filter { src ->
                val lowerUrl = src.url.lowercase()
                !src.name.equals(excludeSourceName, ignoreCase = true) &&
                    !lowerUrl.endsWith(".m3u") &&
                    !lowerUrl.endsWith(".m3u8") &&
                    !HostHealthTracker.isInCooldown(src.url) &&
                    !com.streamnext.app.core.ProtectionShieldManager.isHostCaptchaWalled(src.url)
            }
            .sortedByDescending { src ->
                val catLower = src.category.lowercase()
                val matchCat = if (mediaType == MediaType.SERIES && (catLower.contains("serie") || catLower.contains("anime"))) 20 else 0
                val fastDirectBonus = when {
                    src.name.contains("cinecalidad", true) -> 65
                    src.name.contains("cuevana", true) || src.name.contains("poseidon", true) -> 42
                    src.name.contains("sololatino", true) || src.name.contains("flixlatam", true) -> 35
                    src.name.contains("animeflv", true) || src.name.contains("tioanime", true) -> 32
                    src.name.contains("latino", true) ||
                        src.name.contains("pelis", true) ||
                        src.name.contains("cine", true) ||
                        src.name.contains("series", true) -> 24
                    else -> 0
                }
                HostHealthTracker.healthScoreBonus(src.url) + matchCat + fastDirectBonus
            }

        val isLightBudget = maxSearchConcurrency <= 2
        val candidateSources = when {
            isLightBudget -> sortedSources.take(10)
            searchAllPages -> sortedSources.take(24)
            else -> sortedSources.take(12)
        }
        if (candidateSources.isEmpty()) return@withContext emptyList()

        val searchSemaphore = Semaphore(maxSearchConcurrency.coerceIn(1, 6))
        val matchedCandidates = coroutineScope {
            candidateSources.map { src ->
                async {
                    searchSemaphore.withPermit {
                        runCatching {
                            val page1 = withTimeoutOrNull(if (isLightBudget) 9_000L else 12_000L) {
                                searchSource(src, cleanTitle, page = 1).getOrDefault(emptyList())
                            }.orEmpty()
                            val strictPage1 = page1.filter { cand ->
                                !isTrailerOrPromoMedia(cand.title, cand.detailUrl, cand.synopsis) &&
                                    isStrictCrossSourceMatch(
                                        expectedTitle = title,
                                        expectedYear = resolvedExpectedYear,
                                        expectedType = mediaType,
                                        candidate = cand
                                    )
                            }
                            if (strictPage1.isNotEmpty() || !searchAllPages || isLightBudget || page1.isEmpty()) {
                                strictPage1
                            } else {
                                val page2 = withTimeoutOrNull(7_500L) {
                                    searchSource(src, cleanTitle, page = 2).getOrDefault(emptyList())
                                }.orEmpty()
                                page2.filter { cand ->
                                    !isTrailerOrPromoMedia(cand.title, cand.detailUrl, cand.synopsis) &&
                                        isStrictCrossSourceMatch(
                                            expectedTitle = title,
                                            expectedYear = resolvedExpectedYear,
                                            expectedType = mediaType,
                                            candidate = cand
                                        )
                                }
                            }
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }.sortedWith(
            compareByDescending<CatalogMediaItem> { cand ->
                val exact = normalizeStrictTitle(cand.title) == normalizeStrictTitle(cleanTitle)
                val typeMatch = cand.mediaType == mediaType
                val cinecalidadDirectBoost = when {
                    cand.sourceName.contains("cinecalidad", true) -> 55
                    cand.sourceName.contains("cuevana", true) || cand.sourceName.contains("poseidon", true) -> 30
                    cand.sourceName.contains("sololatino", true) || cand.sourceName.contains("flixlatam", true) -> 22
                    else -> 0
                }
                (if (exact) 100 else 0) + (if (typeMatch) 35 else 0) + cinecalidadDirectBoost + HostHealthTracker.healthScoreBonus(cand.detailUrl)
            }
        ).distinctBy { it.sourceName }.take(maxMatchedSites.coerceIn(2, 10))

        if (matchedCandidates.isEmpty()) return@withContext emptyList()

        val extractSemaphore = Semaphore(maxExtractConcurrency.coerceIn(1, 4))
        val collectedStreams = coroutineScope {
            matchedCandidates.map { cand ->
                async {
                    extractSemaphore.withPermit {
                        runCatching {
                            withTimeoutOrNull<List<ExtractedStream>>(if (isLightBudget) 12_000L else 16_000L) {
                                val detail = extractMediaDetail(cand).getOrNull() ?: return@withTimeoutOrNull emptyList()
                                // Verifica que la ficha final (después de posibles redirecciones) siga siendo exactamente el mismo título y año
                                if (!isStrictTitleEquivalent(
                                        expectedTitle = title,
                                        expectedYear = resolvedExpectedYear,
                                        candidateTitle = detail.item.title,
                                        candidateYear = detail.year.ifBlank { detail.item.year }
                                    )
                                ) {
                                    return@withTimeoutOrNull emptyList()
                                }
                                if (mediaType == MediaType.MOVIE && detail.episodes.isNotEmpty() && detail.streams.isEmpty()) {
                                    return@withTimeoutOrNull emptyList()
                                }
                                val rawStreams = if (mediaType == MediaType.SERIES && seasonNumber != null && episodeNumber != null) {
                                    val exactEp = detail.episodes.firstOrNull {
                                        it.seasonNumber == seasonNumber && it.episodeNumber == episodeNumber
                                    }
                                    // Solo permitir fallback sin temporada cuando se busca Temporada 1 y la ficha únicamente lista temporada 1
                                    val singleSeasonFallback = if (exactEp == null &&
                                        seasonNumber == 1 &&
                                        detail.episodes.isNotEmpty() &&
                                        detail.episodes.all { it.seasonNumber <= 1 }
                                    ) {
                                        detail.episodes.firstOrNull { it.episodeNumber == episodeNumber }
                                    } else {
                                        null
                                    }
                                    val ep = exactEp ?: singleSeasonFallback
                                    if (ep != null) {
                                        extractEpisodeStreams(
                                            episode = ep,
                                            refererUrl = detail.item.detailUrl,
                                            useDesktopMode = detail.item.useDesktopMode
                                        ).getOrDefault(emptyList())
                                    } else {
                                        emptyList()
                                    }
                                } else {
                                    detail.streams
                                }
                                rawStreams
                                    .filter { stream ->
                                        stream.url !in discardedUrls &&
                                            (stream.isDirectMedia ||
                                                !VideoStreamExtractor.isLikelyWebPageNotEmbed(stream.url, detail.item.detailUrl))
                                    }
                                    .map { stream ->
                                        val prefix = "[${cand.sourceName}] "
                                        if (stream.label.startsWith("[${cand.sourceName}]")) stream
                                        else stream.copy(label = "$prefix${stream.label}")
                                    }
                            }.orEmpty()
                        }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll().flatten()
        }

        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(collectedStreams)
        com.streamnext.app.player.NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = ranked,
            mediaType = mediaType,
            discardedUrls = discardedUrls,
            preferDirectOnlyWhenAvailable = true
        ).acceptedStreams
    }

    internal fun isStrictCrossSourceMatch(
        expectedTitle: String,
        expectedYear: String,
        expectedType: MediaType,
        candidate: CatalogMediaItem
    ): Boolean {
        val lowerUrl = candidate.detailUrl.lowercase()
        val isUrlSeries = lowerUrl.contains("/serie/") ||
            lowerUrl.contains("/series/") ||
            lowerUrl.contains("/tvshow/") ||
            lowerUrl.contains("/tv-show/") ||
            lowerUrl.contains("/dorama/") ||
            lowerUrl.contains("/episodio/") ||
            lowerUrl.contains("/capitulo/") ||
            lowerUrl.contains("/temporada/")
        val isUrlMovie = (lowerUrl.contains("/pelicula/") ||
            lowerUrl.contains("/peliculas/") ||
            lowerUrl.contains("/movie/") ||
            lowerUrl.contains("/movies/")) && !isUrlSeries

        when (expectedType) {
            MediaType.MOVIE -> {
                if (candidate.mediaType == MediaType.SERIES || isUrlSeries) return false
            }
            MediaType.SERIES -> {
                if (isUrlMovie) return false
            }
            else -> Unit
        }

        return isStrictTitleEquivalent(
            expectedTitle = expectedTitle,
            expectedYear = expectedYear,
            candidateTitle = candidate.title,
            candidateYear = candidate.year
        )
    }

    internal fun isStrictTitleEquivalent(
        expectedTitle: String,
        expectedYear: String,
        candidateTitle: String,
        candidateYear: String = ""
    ): Boolean {
        val expYear = extractYearToken(expectedYear).ifBlank { extractYearToken(expectedTitle) }
        val candYear = extractYearToken(candidateYear).ifBlank { extractYearToken(candidateTitle) }
        if (expYear.isNotBlank() && candYear.isNotBlank()) {
            val y1 = expYear.toIntOrNull()
            val y2 = candYear.toIntOrNull()
            if (y1 != null && y2 != null && kotlin.math.abs(y1 - y2) > 1) {
                return false
            }
        }

        // Algunos portales listan títulos bilingües separados por " / " o " | " (ej. "Dune / Duna")
        val candidateVariants = buildList {
            add(candidateTitle)
            if (candidateTitle.contains(" / ") || candidateTitle.contains(" | ")) {
                candidateTitle.split(Regex("\\s*(?:/|\\|)\\s*"))
                    .map { it.trim() }
                    .filter { it.length >= 2 }
                    .forEach { add(it) }
            }
        }
        val expectedVariants = buildList {
            add(expectedTitle)
            if (expectedTitle.contains(" / ") || expectedTitle.contains(" | ")) {
                expectedTitle.split(Regex("\\s*(?:/|\\|)\\s*"))
                    .map { it.trim() }
                    .filter { it.length >= 2 }
                    .forEach { add(it) }
            }
        }

        return expectedVariants.any { expVar ->
            candidateVariants.any { candVar ->
                areSingleTitlesStrictlyEquivalent(expVar, candVar)
            }
        }
    }

    private fun areSingleTitlesStrictlyEquivalent(expectedRaw: String, candidateRaw: String): Boolean {
        val expNorm = normalizeStrictTitle(expectedRaw)
        val candNorm = normalizeStrictTitle(candidateRaw)
        if (expNorm.isBlank() || candNorm.isBlank()) return false

        val expSequel = extractSequelMarker(expNorm)
        val candSequel = extractSequelMarker(candNorm)
        if (expSequel != candSequel) return false

        if (expNorm == candNorm) return true

        val expTokens = tokenizeStrictTitle(expNorm)
        val candTokens = tokenizeStrictTitle(candNorm)
        if (expTokens.isEmpty() || candTokens.isEmpty()) return false
        if (expTokens == candTokens) return true

        // Títulos de una sola palabra (ej. "Avatar", "Dune", "Up") requieren coincidencia exacta de 1 palabra
        // para no mezclar "Avatar" con "Avatar: El camino del agua" o "Up" con "Wake Up Dead Man"
        if (expTokens.size == 1 || candTokens.size == 1) {
            return expTokens.size == 1 && candTokens.size == 1 && expTokens.first() == candTokens.first()
        }

        val expSet = expTokens.toSet()
        val candSet = candTokens.toSet()
        val common = expSet.intersect(candSet).size
        val maxSize = maxOf(expSet.size, candSet.size)
        val minSize = minOf(expSet.size, candSet.size)

        // Impide que "El juego del calamar" coincida con spinoffs como "El juego del calamar: El desafío"
        if (candSet.size > expSet.size + 1 || expSet.size > candSet.size + 1) {
            return false
        }
        if (minSize <= 3) {
            return common == minSize && common * 100 / maxSize >= 80
        }
        return common * 100 / minSize >= 85 && common * 100 / maxSize >= 80
    }

    private fun extractYearToken(raw: String): String {
        val match = STRICT_YEAR_REGEX.find(raw) ?: return ""
        val y = match.groupValues[1].toIntOrNull() ?: return ""
        return if (y in 1920..2035) y.toString() else ""
    }

    private fun normalizeStrictTitle(raw: String): String {
        var cleaned = cleanTitleText(raw)
        cleaned = STRICT_PAREN_YEAR_REGEX.replace(cleaned, " ")
        cleaned = STRICT_TRAILING_YEAR_REGEX.replace(cleaned, " ")
        var norm = normalizeSearchText(cleaned)
        norm = STRICT_TITLE_NOISE_REGEX.replace(norm, " ")
        norm = MULTI_SPACE_REGEX.replace(norm, " ").trim()
        return norm
    }

    private fun extractSequelMarker(normalizedTitle: String): String? {
        val wordToNum = mapOf(
            "two" to "2", "dos" to "2", "ii" to "2",
            "three" to "3", "tres" to "3", "iii" to "3",
            "four" to "4", "cuatro" to "4", "iv" to "4",
            "five" to "5", "cinco" to "5", "v" to "5",
            "six" to "6", "seis" to "6", "vi" to "6",
            "seven" to "7", "siete" to "7", "vii" to "7",
            "eight" to "8", "ocho" to "8", "viii" to "8",
            "nine" to "9", "nueve" to "9", "ix" to "9"
        )
        STRICT_EXPLICIT_PART_REGEX.find(normalizedTitle)?.let { m ->
            val rawNum = m.groupValues[1].lowercase()
            return wordToNum[rawNum] ?: rawNum
        }
        val tokens = normalizedTitle.split(" ").filter { it.isNotBlank() }
        if (tokens.size >= 2) {
            val last = tokens.last()
            if (last in STRICT_SEQUEL_NUMERALS) {
                return wordToNum[last] ?: last
            }
            // También detecta número de secuela seguido de subtítulo (ej. "toy story 3 el gran escape")
            val midIdx = tokens.indexOfFirst { it in STRICT_SEQUEL_NUMERALS }
            if (midIdx >= 1) {
                val tok = tokens[midIdx]
                return wordToNum[tok] ?: tok
            }
        }
        return null
    }

    private fun tokenizeStrictTitle(normalizedTitle: String): List<String> {
        val wordToNum = mapOf(
            "two" to "2", "dos" to "2", "ii" to "2",
            "three" to "3", "tres" to "3", "iii" to "3",
            "four" to "4", "cuatro" to "4", "iv" to "4",
            "five" to "5", "cinco" to "5", "v" to "5",
            "six" to "6", "seis" to "6", "vi" to "6",
            "seven" to "7", "siete" to "7", "vii" to "7",
            "eight" to "8", "ocho" to "8", "viii" to "8",
            "nine" to "9", "nueve" to "9", "ix" to "9"
        )
        val rawTokens = normalizedTitle.split(" ").filter { it.isNotBlank() }
        val withoutLeadingArticle = if (rawTokens.size >= 2 && rawTokens.first() in STRICT_LEADING_ARTICLES) {
            rawTokens.drop(1)
        } else {
            rawTokens
        }
        return withoutLeadingArticle
            .filterNot { it in STRICT_STRUCTURAL_PART_WORDS }
            .map { tok -> wordToNum[tok] ?: tok }
            .filter { it.isNotBlank() }
    }


    private fun significantSearchTokens(normalizedQuery: String): List<String> {
        val allTokens = normalizedQuery.split(" ").filter { it.length >= 2 }
        if (allTokens.size <= 2) return allTokens
        val filtered = allTokens.filterNot { it in SEARCH_STOP_WORDS }
        return filtered.ifEmpty { allTokens }
    }

    private fun extractOrigin(url: String): String {
        return runCatching {
            val uri = URI(url)
            if (uri.scheme != null && uri.host != null) {
                val portPart = if (uri.port != -1) ":${uri.port}" else ""
                "${uri.scheme}://${uri.host}$portPart"
            } else ""
        }.getOrDefault("")
    }

    private fun extractHost(url: String): String {
        return runCatching { URI(url).host.orEmpty() }.getOrDefault(url)
    }

    companion object {
        private const val DETAIL_CACHE_TTL_MS = 15L * 60L * 1000L
        private const val SEARCH_CACHE_TTL_MS = 4L * 60L * 1000L

        // Paginación real: un widget muestra una ventana (1..5 … 134), así que el
        // total se lee del enlace con el número más alto, no de .take(5).
        private const val MAX_PAGINATION_PAGES = 150
        private const val PAGINATION_FETCH_CONCURRENCY = 6
        private const val MAX_JK_ANIME_PAGES = 80
        private const val JK_ANIME_FETCH_CONCURRENCY = 4
        private val PAGE_NUMBER_REGEX = Regex("""/page/(\d+)""", RegexOption.IGNORE_CASE)

        /**
         * Número de página que representa un enlace de paginación.
         * Prioriza data-page, luego el texto visible (p. ej. "134"), luego /page/N/ en la URL.
         */
        internal fun parsePaginationPageNumber(absUrl: String, el: Element): Int? {
            listOf(
                el.attr("data-page"),
                el.attr("data-pag"),
                el.text(),
                absUrl
            ).forEach { candidate ->
                if (candidate.isBlank()) return@forEach
                val fromUrl = PAGE_NUMBER_REGEX.find(candidate)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (fromUrl != null && fromUrl > 0) return fromUrl
                val fromText = candidate.trim().toIntOrNull()
                if (fromText != null && fromText > 0) return fromText
            }
            return null
        }

        /** Sustituye el número de página dentro de una URL /page/N/ (o la deja igual). */
        internal fun replacePageNumberInUrl(url: String, page: Int): String {
            val match = PAGE_NUMBER_REGEX.find(url) ?: return url
            val replacement = "/page/$page"
            return url.replaceRange(match.range, replacement)
        }
        private val STRICT_YEAR_REGEX = Regex("\\b((?:19|20)\\d{2})\\b")
        private val STRICT_PAREN_YEAR_REGEX = Regex("\\s*[(\\[](?:19|20)\\d{2}[)\\]]")
        private val STRICT_TRAILING_YEAR_REGEX = Regex("\\s+(?:19|20)\\d{2}$")
        private val STRICT_TITLE_NOISE_REGEX = Regex(
            "\\b(?:ver|online|gratis|hd|full\\s*hd|4k|uhd|1080p|720p|480p|cam|ts|hdrip|webrip|bluray|" +
                "latino|castellano|espanol|subtitulado|subtitulada|sub\\s*espanol|sub\\s*esp|sub|" +
                "pelicula\\s*completa|completa|completo|pelicula|movie|serie|series|anime|dorama)\\b",
            RegexOption.IGNORE_CASE
        )
        private val STRICT_EXPLICIT_PART_REGEX = Regex(
            "\\b(?:part|parte|chapter|capitulo|vol|volumen)\\s*(?:num\\s*)?(2|3|4|5|6|7|8|9|two|three|four|five|six|seven|eight|nine|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|ii|iii|iv|v|vi|vii|viii|ix)\\b",
            RegexOption.IGNORE_CASE
        )
        private val STRICT_SEQUEL_NUMERALS = setOf(
            "2", "3", "4", "5", "6", "7", "8", "9",
            "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix"
        )
        private val STRICT_LEADING_ARTICLES = setOf("el", "la", "los", "las", "un", "una", "the", "a", "an")
        private val STRICT_STRUCTURAL_PART_WORDS = setOf("part", "parte", "chapter", "capitulo", "vol", "volumen")
        private val SERIES_EPISODE_PATTERN = Regex("\\bS\\d{1,2}E\\d{1,2}\\b|\\b\\d{1,2}x\\d{1,2}\\b", RegexOption.IGNORE_CASE)
        private val FULL_SEASON_EP_REGEX = Regex(
            "(?:[ST](\\d{1,2})\\s*[-_xE]?\\s*E(\\d{1,3})|" +
                "\\b(\\d{1,2})\\s*[-xX]\\s*(\\d{1,3})\\b|" +
                "(?:Temporada|Season)\\s*(\\d{1,2})\\D{0,16}(?:Episodio|Episode|Cap[ií]tulo|Ep\\.?)\\s*(\\d{1,3})|" +
                "/(?:temporada|season)[/-]?(\\d{1,2})/(?:episodio|episode|capitulo|cap)[/-]?(\\d{1,3}))",
            RegexOption.IGNORE_CASE
        )
        private val SEASON_ONLY_REGEX = Regex(
            "(?:Temporada|Temp\\.?|Season|temporada-|season-)\\s*(\\d{1,2})",
            RegexOption.IGNORE_CASE
        )
        private val SEASON_CLASS_REGEX = Regex(
            "(?:season|temporada)[-_]?(\\d{1,2})",
            RegexOption.IGNORE_CASE
        )
        private val EPISODE_ONLY_REGEX = Regex(
            "(?:(?:Episodio|Episode|Cap[ií]tulo|Cap\\.?|Ep\\.?|Part|Parte)\\s*(\\d{1,3})|" +
                "/(?:episodio|episode|capitulo|cap)[/-]?(\\d{1,3})|" +
                "\\bE(\\d{1,3})\\b)",
            RegexOption.IGNORE_CASE
        )
        private val ARCHIVE_TRAIL_NUM_REGEX = Regex("(?:^|\\D)(\\d{1,3})$")
        private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
        private val SEARCH_PUNCTUATION_REGEX = Regex("[:\\-_'\".,!?()\\[\\]/]+")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val TRAILING_YEAR_REGEX = Regex("\\s*(?:\\(\\d{4}\\)|\\[\\d{4}\\]|\\d{4})\\s*$")
        private val TITLE_NOISE_REGEX = Regex(
            "\\b(?:1080p|720p|480p|4K|HDTV|WEB-DL|BluRay|HDRip|Latino|Subtitulado|Dual)\\b",
            RegexOption.IGNORE_CASE
        )
        private val YEAR_EXTRACT_REGEX = Regex("\\b(19[5-9]\\d|20[0-3]\\d)\\b")
        private val QUALITY_4K_REGEX = Regex("""\b(?:2160p|4k|uhd)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_1080P_REGEX = Regex("""\b(?:1080p|full\s*hd|fhd)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_720P_REGEX = Regex("""\b720p\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_CAM_REGEX = Regex("""\b(?:hdcam|cam|telesync|screener)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_480P_SIMPLE_REGEX = Regex("""\b(?:480p|dvdrip)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_480P_DETAIL_REGEX = Regex("""\b(?:480p|360p|dvdrip)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_HD_SIMPLE_REGEX = Regex("""\b(?:hd|web-?dl|bluray|hdrip)\b""", RegexOption.IGNORE_CASE)
        private val QUALITY_HD_DETAIL_REGEX = Regex("""\b(?:hd|web-?dl|bluray|hdrip|hdtv)\b""", RegexOption.IGNORE_CASE)
        private val SEARCH_STOP_WORDS = setOf(
            "el", "la", "los", "las", "de", "del", "en", "un", "una", "the", "of", "and", "in", "to"
        )
        private val INLINE_EPISODE_TUPLES_REGEX = Regex(
            """(?:var|let|const)\s+(?:episodes|episodios|caps|chapters)\s*=\s*(\[\s*\[\s*\d+\s*,[\s\S]{1,120000}?\]\s*\])""",
            RegexOption.IGNORE_CASE
        )
        private val JK_ANIME_PAGINATION_ID_REGEX = Regex(
            """ajax/pagination_episodes/(\d+)""",
            RegexOption.IGNORE_CASE
        )
        private val ANIME_INFO_ARRAY_REGEX = Regex(
            """(?:var|let|const)\s+(?:anime_info|serie_info|show_info)\s*=\s*(\[[^\]]{3,500}\])""",
            RegexOption.IGNORE_CASE
        )
        private val INLINE_EPISODE_OBJECTS_REGEX = Regex(
            """(?:episodes|episodios|episodeList|chapters)\s*[:=]\s*(\[\s*\{[\s\S]{10,60000}?\}\s*\])""",
            RegexOption.IGNORE_CASE
        )
        private val EPISODE_ARRAY_JSON_KEYS = setOf(
            "episodes", "episodios", "chapters", "caps", "episodelist", "chapterlist"
        )
        private val NAVIGATION_AND_WIDGET_MARKERS = listOf(
            "menu", "navbar", "footer", "breadcrumb", "sidebar", "widget",
            "related", "relacionad", "similar", "similares", "recommend", "recomendad",
            "also-like", "more-like", "you-may-like", "sugerencia", "mas-vist",
            "most-view", "most_view", "trending", "popular-list", "ultimos", "recientes",
            "comments", "disqus", "owl-carousel", "swiper-wrapper"
        )
        private val UNRELATED_CONTAINER_MARKERS = listOf(
            "sidebar", "related", "relacionad", "similar", "similares",
            "recommend", "recomendad", "latest-ep", "latest_ep", "recent-ep",
            "ultimos", "recientes", "popular-list", "trending", "comments", "disqus",
            "trailer", "teaser", "breadcrumb", "navbar", "footer", "widget",
            "also-like", "more-like", "you-may-like", "sugerencia", "mas-vist",
            "most-view", "most_view", "top-series", "top-movies", "owl-carousel", "swiper-wrapper"
        )
        private val EXCLUDED_NEXT_DATA_KEYS = setOf(
            "related", "relatedmovies", "relatedseries", "relatedshows", "relatedanimes",
            "recommendations", "recommended", "similar", "similarmovies", "morelikethis",
            "trending", "popular", "latest", "latestepisodes", "recent", "recentepisodes",
            "trailers", "trailer", "sidebar", "comments", "widget", "widgets",
            "carousel", "slider", "featured", "hero", "topmovies", "topseries",
            "mostviewed", "upcoming", "premiere", "novedades", "recientes",
            "destacados", "masvistos", "alsolike", "sugerencias", "suggestions",
            "youmaylike", "relates", "similars"
        )
        private val EPISODE_URL_GENERIC_WORDS = setOf(
            "ver", "watch", "episodio", "episode", "capitulo", "cap", "ep", "temporada",
            "season", "anime", "serie", "series", "tv", "pelicula", "sub", "espanol", "latino",
            "castellano", "online", "hd", "fhd", "1080p", "720p", "part", "parte"
        )
        private val TRAILER_OR_PROMO_REGEX = Regex(
            """\b(?:tr[aá]iler|teaser|avance|pr[oó]ximamente|coming\s*soon|promo|preview|clip|sneak\s*peek|sneak\s*preview|featurette|resumen|recap|review|rese[nñ]a|cr[ií]tica|an[aá]lisis|final\s+explicado|explicaci[oó]n|reacci[oó]n|reaction|entrevista|interview|making\s*of|behind\s*the\s*scenes|bloopers|escena(?:s)?\s+eliminada(?:s)?|soundtrack|ost|opening|ending|amv|gameplay|cortometraje|corto\s+animado|incompleta|incompleto|incomplete|sin\s+enlaces|sin\s+episodios|estreno\s+pendiente|workprint|sample\s+clip|sample\s+video|demo\s+video|video\s+de\s+prueba)\b""",
            RegexOption.IGNORE_CASE
        )

        fun isTrailerOrPromoMedia(title: String, url: String, snippet: String = ""): Boolean {
            val text = "$title $url $snippet"
            val lowerUrl = url.lowercase()
            return TRAILER_OR_PROMO_REGEX.containsMatchIn(text) ||
                StreamDurationFilter.isNonFeatureOrTestOrTrailer(title = title, snippet = snippet, url = url) ||
                lowerUrl.contains("/trailer") ||
                lowerUrl.contains("trailer.") ||
                lowerUrl.contains("/teaser") ||
                lowerUrl.contains("/shorts/") ||
                lowerUrl.contains("/clips/") ||
                lowerUrl.contains("/promo/") ||
                lowerUrl.contains("/prueba/") ||
                lowerUrl.contains("/prueba.") ||
                lowerUrl.contains("/test/") ||
                lowerUrl.contains("/sample/") ||
                lowerUrl.contains("/sample.") ||
                lowerUrl.contains("/samples/")
        }

        private val MIRROR_ORIGINS_BY_HOST = mapOf(
            "cuevana.gs" to listOf("https://cuevana.biz", "https://cuevana.pro", "https://cuevana3.eu", "https://cuevana8.com"),
            "cuevana.biz" to listOf("https://cuevana.gs", "https://cuevana.pro", "https://cuevana3.eu", "https://cuevana8.com"),
            "cuevana.pro" to listOf("https://cuevana.gs", "https://cuevana.biz", "https://cuevana3.eu"),
            "cuevana8.com" to listOf("https://cuevana.gs", "https://cuevana.biz", "https://cuevana.pro"),
            "cuevanaplus.cc" to listOf("https://cuevana.gs", "https://cuevana.biz", "https://cuevana.pro"),
            "poseidonhd2.co" to listOf("https://poseidonhd2.com", "https://www.poseidonhd.to", "https://poseidonhd2.net"),
            "www.poseidonhd2.co" to listOf("https://poseidonhd2.com", "https://www.poseidonhd.to", "https://poseidonhd2.net"),
            "www.cinecalidad.am" to listOf("https://cinecalidad.rs", "https://www.cinecalidad.ec", "https://cinecalidad.gg"),
            "cinecalidad.am" to listOf("https://cinecalidad.rs", "https://www.cinecalidad.ec", "https://cinecalidad.gg"),
            "animeflv.net" to listOf("https://www3.animeflv.net", "https://www2.animeflv.bz", "https://m.animeflv.net"),
            "www3.animeflv.net" to listOf("https://animeflv.net", "https://www2.animeflv.bz"),
            "tioanime.com" to listOf("https://tioanime.net", "https://tioanime.org"),
            "monoschinos2.com" to listOf("https://monoschinos.net", "https://monoschinos2.net"),
            "jkanime.net" to listOf("https://jkanime.bz", "https://jkanime.org"),
            "pelisplushd.bz" to listOf("https://pelisplushd.nu", "https://pelisplus.lat", "https://pelisplusgo.vip"),
            "pelisplus.io" to listOf("https://pelisplushd.bz", "https://pelisplus.lat", "https://pelisplushd.nu"),
            "pelisplusgo.vip" to listOf("https://pelisplushd.bz", "https://pelisplus.lat", "https://pelisplushd.nu"),
            "repelisplus.lat" to listOf("https://repelisplus.bz", "https://pelisplus.lat", "https://repelishd.city"),
            "repelishd.city" to listOf("https://repelisplus.lat", "https://repelishd.io", "https://pelisplus.lat"),
            "pelisflixhd.win" to listOf("https://pelisflix.fo", "https://pelisflix2.one", "https://pelisflix.li"),
            "pelis28.re" to listOf("https://pelis28.pe", "https://pelis28.co"),
            "miradetodo.co" to listOf("https://miradetodo.net", "https://miradetodo.io"),
            "pelisforte.se" to listOf("https://pelisforte.co", "https://pelisforte.net"),
            "verpelisgratis.org" to listOf("https://verpelisgratis.com", "https://verpelisgratis.net"),
            "pelisplay.lat" to listOf("https://pelisplay.co", "https://pelisplay.tv"),
            "pelisplanet.tv" to listOf("https://pelisplanet.org", "https://pelisplanet.net"),
            "tioplus.app" to listOf("https://tioplus.net", "https://tioplus.com"),
            "cine24h.online" to listOf("https://cine24h.net", "https://cine24h.org"),
            "cinehax.com" to listOf("https://cinehax.net", "https://cinehax.org"),
            "gnula.nu" to listOf("https://gnula.se", "https://www.gnula.life", "https://gnulahd.nu"),
            "gnula.is" to listOf("https://gnula.nu", "https://gnula.se", "https://gnulahd.nu"),
            "gnulahd.nu" to listOf("https://gnula.nu", "https://gnula.is", "https://gnula.se"),
            "www.pelispedia.de" to listOf("https://pelispedia.mov", "https://pelispedia.lat", "https://pelispedia.is"),
            "pelispedia.de" to listOf("https://pelispedia.mov", "https://pelispedia.lat", "https://pelispedia.is"),
            "seriesflixhd.lol" to listOf("https://seriesflix.video", "https://seriesflix.la", "https://seriesflix.nu"),
            "seriespapaya.tv" to listOf("https://seriespapaya.net", "https://seriespapaya.org"),
            "serieslan.com" to listOf("https://serieslan.net", "https://serieslan.org"),
            "pelisgratishd.io" to listOf("https://pelisgratishd.com", "https://pelisgratishd.net"),
            "seriesmetro.net" to listOf("https://seriesmetro.com", "https://seriesmetro.org"),
            "doramasflix.in" to listOf("https://doramasflix.co", "https://doramasflix.net"),
            "doramasmp4.dev" to listOf("https://doramasmp4.org", "https://doramasmp4.net"),
            "doramasyt.com" to listOf("https://doramasyt.net", "https://doramasyt.org"),
            "www3.animefenix.tv" to listOf("https://animefenix.tv", "https://animefenix2.tv"),
            "www.animeid.tv" to listOf("https://animeid.tv", "https://animeid.net"),
            "animeyt.es" to listOf("https://animeyt.tv", "https://animeyt.org"),
            "animepahe.ru" to listOf("https://animepahe.org", "https://animepahe.com"),
            "henaojara.com" to listOf("https://henaojara.net", "https://henaojara2.com"),
            "ww3.animeonline.ninja" to listOf("https://animeonline.ninja", "https://ww2.animeonline.ninja"),
            "latinoanime.co" to listOf("https://latinoanime.net", "https://latinoanime.org"),
            "sololatino.net" to listOf("https://sololatino.org", "https://sololatino.com", "https://sololatino.la"),
            "sololatino.org" to listOf("https://sololatino.net", "https://sololatino.com", "https://sololatino.la"),
            "sololatino.com" to listOf("https://sololatino.net", "https://sololatino.org", "https://sololatino.la"),
            "sololatino.la" to listOf("https://sololatino.net", "https://sololatino.org", "https://sololatino.com"),
            "flixlatam.com" to listOf("https://flixlatam.net", "https://flixlatam.org", "https://flixlatam.tv"),
            "hianime.to" to listOf("https://hianime.nz", "https://hianime.sx", "https://hianime.bz"),
            "cuevana4.nu" to listOf("https://cuevana.gs", "https://cuevana.biz", "https://cuevanahd.vip"),
            "cuevanahd.vip" to listOf("https://cuevana.gs", "https://cuevana.biz", "https://cuevana4.nu"),
            "pelisplus.lat" to listOf("https://pelisplushd.bz", "https://pelisplushd.nu", "https://pelisplus.io"),
            "pelisflix2.one" to listOf("https://pelisflixhd.win", "https://pelisflix.fo", "https://pelisflix.li"),
            "cinecalidad.lol" to listOf("https://www.cinecalidad.am", "https://cinecalidad.rs", "https://cinecalidad.gg"),
            "inkapelis.me" to listOf("https://inkapelis.la", "https://inkapelis.net", "https://inkapelis.tv"),
            "hdfull.love" to listOf("https://hdfull.one", "https://hdfull.sbs", "https://hdfull.me"),
            "pelismart.tv" to listOf("https://pelismart.net", "https://pelismart.org"),
            "pelishd24.com" to listOf("https://pelishd24.net", "https://pelishd24.lat"),
            "pelispop.org" to listOf("https://pelispop.net", "https://pelispop.lat"),
            "pelisvip.lat" to listOf("https://pelisvip.net", "https://pelisvip.org"),
            "repelis24.co" to listOf("https://repelis24.net", "https://repelis24.org"),
            "pelispedia.mov" to listOf("https://www.pelispedia.de", "https://pelispedia.lat", "https://pelispedia.is"),
            "seriesgato.tv" to listOf("https://seriesgato.net", "https://seriesgato.org"),
            "seriesblanco.org" to listOf("https://seriesblanco.info", "https://seriesblanco.net"),
            "aniwatchtv.to" to listOf("https://hianime.to", "https://aniwatch.to"),
            "9animetv.to" to listOf("https://9anime.pe", "https://9anime.gs"),
            "anitaku.bz" to listOf("https://anitaku.pe", "https://gogoanime3.co"),
            "animelatinohd.com" to listOf("https://animelatinohd.net", "https://animelatinohd.org"),
            "animefenix2.tv" to listOf("https://www3.animefenix.tv", "https://animefenix.tv"),
            "doramasvip.com" to listOf("https://doramasvip.net", "https://doramasvip.org"),
            "asianc.sh" to listOf("https://asianc.co", "https://dramacool.pa"),
            "kissasian.lu" to listOf("https://kissasian.pe", "https://kissasian.sh")
        )

        fun mirrorOriginsFor(origin: String): List<String> {
            val host = runCatching { URI(origin).host.orEmpty().lowercase() }.getOrDefault("")
            if (host.isBlank()) return emptyList()
            val normalizedHost = host.removePrefix("www.")
            return (MIRROR_ORIGINS_BY_HOST[host]
                ?: MIRROR_ORIGINS_BY_HOST[normalizedHost]
                ?: emptyList())
                .filter { mirror ->
                    val mirrorHost = runCatching { URI(mirror).host.orEmpty().lowercase() }.getOrDefault("")
                    mirrorHost.isNotBlank() && mirrorHost != host
                }
                .sortedWith(
                    compareBy<String> { com.streamnext.app.core.ProtectionShieldManager.isHostCaptchaWalled(it) }
                        .thenBy { HostHealthTracker.isInCooldown(it) }
                        .thenByDescending { HostHealthTracker.healthScoreBonus(it) }
                )
        }

        private fun hasSpecificSearchEndpoint(origin: String): Boolean {
            val lower = origin.lowercase()
            return listOf(
                "cuevana", "poseidon", "cinecalidad", "seriesflix", "cine24h", "sololatino",
                "flixlatam", "pelisflix", "tioplus", "lacartoons", "tioanime", "animeflv",
                "monoschinos", "jkanime", "gnula", "repelisplus", "animeblix", "pelispedia",
                "pelisplushd", "pelisplus", "repelishd", "pelis28", "miradetodo", "pelisforte",
                "verpelisgratis", "seriespapaya", "doramasmp4", "doramasyt", "animefenix",
                "animeid", "animeyt", "hianime", "serieslan", "archive.org", "henaojara",
                "animeonline", "latinoanime", "animepahe", "pelisgratishd", "seriesmetro",
                "verpelisonline", "pelislatinohd", "animeav1", "veranime", "estrenosdoramas",
                "doramasqueen", "pandrama", "series24", "doramasflix", "pelisplay",
                "pelisplanet", "cinehax", "tokyvideo", "pelishd24", "pelismart", "cinemitas",
                "pelispop", "pelisking", "peliscloud", "pelismax", "pelisretro", "inkapelis",
                "repelis24", "pelis123", "pelispro", "allpeliculas", "cinehdplus", "pelisvip",
                "hdfull", "zoowomaniacos", "cineclasico", "pelisgratis", "vercine", "estrenoscine",
                "seriesgato", "seriesbiblia", "seriesblanco", "documaniatv", "anime-jl",
                "animebum", "animelatinohd", "aniwatch", "9animetv", "anitaku", "animez",
                "animeomega", "doramasvip", "doramasgo", "doramasonline", "mundodrama",
                "estrenosk", "kissasian", "asianc", "dailymotion", "vimeo", "tubitv",
                "pluto.tv", "vix.com", "mercadolibre", "rakuten.tv", "plex.tv",
                "runtime.tv", "crunchyroll", "animeonegai", "viki.com", "rtve.es",
                "plus.nasa.gov", "retrocrush", "fawesome.tv", "filmrise"
            ).any { lower.contains(it) }
        }

        private fun buildSpecificSiteSearchEndpoints(origin: String, encodedQuery: String, page: Int = 1): List<String> {
            val cleanOrigin = origin.trimEnd('/')
            val encodedPath = encodedQuery.replace("+", "%20")
            val lower = cleanOrigin.lowercase()
            return when {
                lower.contains("cuevana8") -> {
                    if (page <= 1) listOf("$cleanOrigin/search/$encodedPath", "$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/search/$encodedPath/page/$page", "$cleanOrigin/page/$page/?s=$encodedQuery", "$cleanOrigin/search/$encodedPath?page=$page")
                }
                lower.contains("cuevana") || lower.contains("poseidon") -> {
                    if (page <= 1) listOf("$cleanOrigin/search?q=$encodedQuery")
                    else listOf("$cleanOrigin/search?q=$encodedQuery&page=$page", "$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("cinecalidad") || lower.contains("seriesflix") || lower.contains("cine24h") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery", "$cleanOrigin/?s=$encodedQuery&paged=$page")
                }
                lower.contains("sololatino") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("flixlatam") -> {
                    if (page <= 1) listOf("$cleanOrigin/search?s=$encodedQuery")
                    else listOf("$cleanOrigin/search?s=$encodedQuery&page=$page", "$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("pelisflix") -> {
                    if (page <= 1) listOf("$cleanOrigin/busqueda/$encodedPath")
                    else listOf("$cleanOrigin/busqueda/$encodedPath/page/$page")
                }
                lower.contains("tioplus") -> {
                    if (page <= 1) listOf("$cleanOrigin/search/$encodedPath")
                    else listOf("$cleanOrigin/search/$encodedPath/page/$page", "$cleanOrigin/search/$encodedPath?page=$page")
                }
                lower.contains("lacartoons") -> {
                    if (page <= 1) listOf("$cleanOrigin/?Titulo=$encodedQuery")
                    else listOf("$cleanOrigin/?Titulo=$encodedQuery&page=$page")
                }
                lower.contains("tioanime") -> {
                    if (page <= 1) listOf("$cleanOrigin/directorio?q=$encodedQuery")
                    else listOf("$cleanOrigin/directorio?q=$encodedQuery&p=$page", "$cleanOrigin/directorio?q=$encodedQuery&page=$page")
                }
                lower.contains("animeflv") || lower.contains("anime-jl") -> {
                    if (page <= 1) listOf("$cleanOrigin/browse?q=$encodedQuery")
                    else listOf("$cleanOrigin/browse?q=$encodedQuery&page=$page")
                }
                lower.contains("monoschinos") || lower.contains("animebum") || lower.contains("animeomega") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("animelatinohd") -> {
                    if (page <= 1) listOf("$cleanOrigin/animes?search=$encodedQuery")
                    else listOf("$cleanOrigin/animes?search=$encodedQuery&page=$page")
                }
                lower.contains("jkanime") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar/$encodedQuery/")
                    else listOf("$cleanOrigin/buscar/$encodedQuery/$page/")
                }
                lower.contains("gnula") || lower.contains("repelisplus") || lower.contains("pelispedia") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("animeblix") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("pelisplushd") || lower.contains("pelisplusgo") || lower.contains("pelisplus.lat") -> {
                    if (page <= 1) listOf("$cleanOrigin/search?s=$encodedQuery")
                    else listOf("$cleanOrigin/search?s=$encodedQuery&page=$page", "$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("repelishd") || lower.contains("pelis28") || lower.contains("miradetodo") ||
                    lower.contains("pelisforte") || lower.contains("verpelisgratis") ||
                    lower.contains("pelisgratishd") || lower.contains("seriesmetro") ||
                    lower.contains("henaojara") || lower.contains("animeonline") ||
                    lower.contains("inkapelis") || lower.contains("pelismart") ||
                    lower.contains("pelishd24") || lower.contains("cinemitas") ||
                    lower.contains("pelispop") || lower.contains("pelisking") ||
                    lower.contains("peliscloud") || lower.contains("pelismax") ||
                    lower.contains("pelisretro") || lower.contains("repelis24") ||
                    lower.contains("pelis123") || lower.contains("pelispro") ||
                    lower.contains("allpeliculas") || lower.contains("cinehdplus") ||
                    lower.contains("pelisvip") || lower.contains("zoowomaniacos") ||
                    lower.contains("cineclasico") || lower.contains("pelisgratis") ||
                    lower.contains("vercine") || lower.contains("estrenoscine") ||
                    lower.contains("seriesgato") || lower.contains("seriesbiblia") ||
                    lower.contains("seriesblanco") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("hdfull") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery", "$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("documaniatv") -> {
                    if (page <= 1) listOf("$cleanOrigin/search.php?keywords=$encodedQuery")
                    else listOf("$cleanOrigin/search.php?keywords=$encodedQuery&page=$page")
                }
                lower.contains("seriespapaya") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar.php?term=$encodedQuery", "$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("doramasmp4") || lower.contains("doramasyt") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("animefenix") -> {
                    if (page <= 1) listOf("$cleanOrigin/animes?q=$encodedQuery")
                    else listOf("$cleanOrigin/animes?q=$encodedQuery&page=$page")
                }
                lower.contains("animeid") || lower.contains("latinoanime") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("animeyt") || lower.contains("animez") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("hianime") || lower.contains("aniwatch") || lower.contains("9animetv") -> {
                    if (page <= 1) listOf("$cleanOrigin/search?keyword=$encodedQuery")
                    else listOf("$cleanOrigin/search?keyword=$encodedQuery&page=$page")
                }
                lower.contains("anitaku") -> {
                    if (page <= 1) listOf("$cleanOrigin/search.html?keyword=$encodedQuery")
                    else listOf("$cleanOrigin/search.html?keyword=$encodedQuery&page=$page")
                }
                lower.contains("animepahe") -> {
                    if (page <= 1) listOf("$cleanOrigin/anime?q=$encodedQuery")
                    else listOf("$cleanOrigin/anime?q=$encodedQuery&page=$page")
                }
                lower.contains("serieslan") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("archive.org") -> {
                    val collectionBase = if (lower.contains("archive.org/details/")) {
                        cleanOrigin
                    } else {
                        "https://archive.org/details/feature_films"
                    }
                    if (page <= 1) listOf("$collectionBase?query=$encodedQuery")
                    else listOf("$collectionBase?query=$encodedQuery&page=$page")
                }
                lower.contains("tokyvideo") -> {
                    if (page <= 1) listOf("$cleanOrigin/search/$encodedQuery")
                    else listOf("$cleanOrigin/search/$encodedQuery/$page")
                }
                lower.contains("verpelisonline") || lower.contains("pelislatinohd") || lower.contains("series24") ||
                    lower.contains("pelisplay") || lower.contains("pelisplanet") || lower.contains("cinehax") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("doramasflix") || lower.contains("doramasqueen") || lower.contains("estrenosdoramas") ||
                    lower.contains("pandrama") || lower.contains("doramasvip") || lower.contains("doramasgo") ||
                    lower.contains("doramasonline") || lower.contains("mundodrama") || lower.contains("estrenosk") -> {
                    if (page <= 1) listOf("$cleanOrigin/buscar?q=$encodedQuery", "$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/buscar?q=$encodedQuery&page=$page", "$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("kissasian") || lower.contains("asianc") -> {
                    if (page <= 1) listOf("$cleanOrigin/search.html?keyword=$encodedQuery", "$cleanOrigin/Search/$encodedPath")
                    else listOf("$cleanOrigin/search.html?keyword=$encodedQuery&page=$page")
                }
                lower.contains("animeav1") || lower.contains("veranime") -> {
                    if (page <= 1) listOf("$cleanOrigin/catalogo?search=$encodedQuery", "$cleanOrigin/buscar?q=$encodedQuery")
                    else listOf("$cleanOrigin/catalogo?search=$encodedQuery&page=$page", "$cleanOrigin/buscar?q=$encodedQuery&page=$page")
                }
                lower.contains("dailymotion") -> {
                    if (page <= 1) listOf("$cleanOrigin/search/$encodedPath")
                    else listOf("$cleanOrigin/search/$encodedPath/$page")
                }
                lower.contains("tubitv") -> {
                    listOf("$cleanOrigin/search/$encodedPath")
                }
                lower.contains("vix.com") -> {
                    listOf("$cleanOrigin/es-es/search?q=$encodedQuery")
                }
                lower.contains("rakuten.tv") -> {
                    listOf("$cleanOrigin/es/search?q=$encodedQuery")
                }
                lower.contains("rtve.es") -> {
                    val root = runCatching {
                        val u = URI(cleanOrigin)
                        "${u.scheme}://${u.authority}"
                    }.getOrDefault(cleanOrigin)
                    listOf("$root/play/buscador/?q=$encodedQuery")
                }
                lower.contains("plus.nasa.gov") -> {
                    if (page <= 1) listOf("$cleanOrigin/?s=$encodedQuery")
                    else listOf("$cleanOrigin/page/$page/?s=$encodedQuery")
                }
                lower.contains("vimeo") -> {
                    val root = runCatching {
                        val u = URI(cleanOrigin)
                        "${u.scheme}://${u.authority}"
                    }.getOrDefault(cleanOrigin)
                    if (page <= 1) listOf("$root/search?q=$encodedQuery")
                    else listOf("$root/search?q=$encodedQuery&page=$page")
                }
                lower.contains("pluto.tv") || lower.contains("mercadolibre") ||
                    lower.contains("plex.tv") || lower.contains("runtime.tv") || lower.contains("crunchyroll") ||
                    lower.contains("animeonegai") || lower.contains("viki.com") || lower.contains("retrocrush") ||
                    lower.contains("fawesome.tv") || lower.contains("filmrise") -> {
                    if (page <= 1) listOf("$cleanOrigin/search?q=$encodedQuery")
                    else listOf("$cleanOrigin/search?q=$encodedQuery&page=$page")
                }
                else -> emptyList()
            }
        }

        fun buildSiteSearchEndpoints(origin: String, encodedQuery: String, page: Int = 1): List<String> {
            val cleanOrigin = origin.trimEnd('/')
            val encodedPath = encodedQuery.replace("+", "%20")
            val specific = buildSpecificSiteSearchEndpoints(cleanOrigin, encodedQuery, page)
            val generic = if (page <= 1) {
                listOf(
                    "$cleanOrigin/?s=$encodedQuery",
                    "$cleanOrigin/search?q=$encodedQuery",
                    "$cleanOrigin/buscar?q=$encodedQuery",
                    "$cleanOrigin/search?s=$encodedQuery",
                    "$cleanOrigin/busqueda/$encodedPath",
                    "$cleanOrigin/search/$encodedPath"
                )
            } else {
                listOf(
                    "$cleanOrigin/page/$page/?s=$encodedQuery",
                    "$cleanOrigin/page/$page?s=$encodedQuery",
                    "$cleanOrigin/search?q=$encodedQuery&page=$page",
                    "$cleanOrigin/buscar?q=$encodedQuery&page=$page"
                )
            }
            return (specific + generic).distinct()
        }

        data class StreamFlixGenreSpec(
            val label: String,
            val slugEs: String,
            val slugEn: String
        )

        val STREAMFLIX_GENRES: List<StreamFlixGenreSpec> = listOf(
            StreamFlixGenreSpec("Acción", "accion", "action"),
            StreamFlixGenreSpec("Animación", "animacion", "animation"),
            StreamFlixGenreSpec("Aventura", "aventura", "adventure"),
            StreamFlixGenreSpec("Ciencia ficción", "ciencia-ficcion", "sci-fi"),
            StreamFlixGenreSpec("Comedia", "comedia", "comedy"),
            StreamFlixGenreSpec("Crimen", "crimen", "crime"),
            StreamFlixGenreSpec("Documental", "documental", "documentary"),
            StreamFlixGenreSpec("Drama", "drama", "drama"),
            StreamFlixGenreSpec("Fantasía", "fantasia", "fantasy"),
            StreamFlixGenreSpec("Misterio", "misterio", "mystery"),
            StreamFlixGenreSpec("Romance", "romance", "romance"),
            StreamFlixGenreSpec("Suspenso", "suspenso", "thriller"),
            StreamFlixGenreSpec("Terror", "terror", "horror")
        )

        fun resolveGenreSpec(query: String): StreamFlixGenreSpec? {
            val normalized = java.text.Normalizer.normalize(query.trim().lowercase(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .replace(Regex("[^a-z0-9\\s-]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (normalized.isBlank()) return null
            val hyphenated = normalized.replace(" ", "-")
            return STREAMFLIX_GENRES.firstOrNull { spec ->
                val normLabel = java.text.Normalizer.normalize(spec.label.lowercase(), java.text.Normalizer.Form.NFD)
                    .replace(Regex("\\p{Mn}+"), "")
                normalized == normLabel ||
                    normalized == spec.slugEs ||
                    hyphenated == spec.slugEs ||
                    normalized == spec.slugEn ||
                    hyphenated == spec.slugEn
            }
        }

        fun isKnownGenreQuery(query: String): Boolean = resolveGenreSpec(query) != null

        fun buildSiteGenreEndpoints(origin: String, genreQuery: String, page: Int = 1): List<String> {
            val cleanOrigin = origin.trimEnd('/')
            val lower = cleanOrigin.lowercase()
            val spec = resolveGenreSpec(genreQuery)
            val slugEs = spec?.slugEs ?: genreQuery.trim().lowercase().replace(" ", "-")
            val slugEn = spec?.slugEn ?: slugEs
            val pageSuffix = if (page > 1) "/page/$page" else ""

            val specific = when {
                lower.contains("cuevana") || lower.contains("poseidon") -> listOf(
                    if (page <= 1) "$cleanOrigin/genero/$slugEs" else "$cleanOrigin/genero/$slugEs/page/$page",
                    if (page <= 1) "$cleanOrigin/peliculas/genero/$slugEs" else "$cleanOrigin/peliculas/genero/$slugEs/page/$page",
                    if (page <= 1) "$cleanOrigin/genre/$slugEn" else "$cleanOrigin/genre/$slugEn/page/$page"
                )
                lower.contains("sololatino") -> listOf(
                    if (page <= 1) "$cleanOrigin/generos/$slugEs" else "$cleanOrigin/generos/$slugEs/page/$page",
                    if (page <= 1) "$cleanOrigin/genero/$slugEs" else "$cleanOrigin/genero/$slugEs/page/$page"
                )
                lower.contains("flixlatam") || lower.contains("pelisplushd") || lower.contains("pelisplusgo") -> listOf(
                    if (page <= 1) "$cleanOrigin/genres/$slugEs" else "$cleanOrigin/genres/$slugEs/page/$page",
                    if (page <= 1) "$cleanOrigin/genero/$slugEs" else "$cleanOrigin/genero/$slugEs/page/$page"
                )
                lower.contains("animeflv") -> listOf(
                    if (page <= 1) "$cleanOrigin/browse?genre=$slugEs" else "$cleanOrigin/browse?genre=$slugEs&page=$page",
                    "$cleanOrigin/browse?genre=$slugEn"
                )
                lower.contains("tioanime") -> listOf(
                    if (page <= 1) "$cleanOrigin/directorio?genero=$slugEs" else "$cleanOrigin/directorio?genero=$slugEs&p=$page"
                )
                lower.contains("jkanime") -> listOf(
                    if (page <= 1) "$cleanOrigin/directorio/$slugEs/" else "$cleanOrigin/directorio/$slugEs/$page/"
                )
                lower.contains("monoschinos") -> listOf(
                    if (page <= 1) "$cleanOrigin/animes?genero=$slugEs" else "$cleanOrigin/animes?genero=$slugEs&page=$page"
                )
                lower.contains("hianime") -> listOf(
                    if (page <= 1) "$cleanOrigin/genre/$slugEn" else "$cleanOrigin/genre/$slugEn?page=$page"
                )
                lower.contains("doramas") -> listOf(
                    if (page <= 1) "$cleanOrigin/generos/$slugEs" else "$cleanOrigin/generos/$slugEs/page/$page"
                )
                else -> listOf(
                    "$cleanOrigin/genero/$slugEs$pageSuffix",
                    "$cleanOrigin/category/$slugEs$pageSuffix"
                )
            }
            val generic = listOf(
                "$cleanOrigin/genero/$slugEs$pageSuffix",
                "$cleanOrigin/generos/$slugEs$pageSuffix",
                "$cleanOrigin/genre/$slugEn$pageSuffix",
                "$cleanOrigin/category/$slugEs$pageSuffix"
            )
            return (specific + generic).distinct()
        }

        private val PARENTHETICAL_GROUP_REGEX = Regex("""\s*\(([^()]{1,40})\)""")
        private val SEQUEL_IN_PARENS_REGEX = Regex(
            """(?:\d|\b(?:part|parte|chapter|capitulo|season|temporada|vol|volumen|two|three|four|five|six|seven|eight|nine|ii|iii|iv|v|vi|vii|viii|ix)\b)""",
            RegexOption.IGNORE_CASE
        )

        private fun normalizeSearchTextStatic(raw: String): String {
            val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
            return COMBINING_MARKS_REGEX.replace(decomposed, "")
                .lowercase()
                .replace("&", " and ")
                .replace("+", " ")
                .replace(SEARCH_PUNCTUATION_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
        }

        private fun cleanTitleTextStatic(raw: String): String {
            return TITLE_NOISE_REGEX.replace(raw, "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .take(100)
        }

        private fun extractYearTokenStatic(raw: String): String {
            val match = STRICT_YEAR_REGEX.find(raw) ?: return ""
            val y = match.groupValues[1].toIntOrNull() ?: return ""
            return if (y in 1920..2035) y.toString() else ""
        }

        private fun normalizeStrictTitleStatic(raw: String): String {
            var cleaned = cleanTitleTextStatic(raw)
            cleaned = STRICT_PAREN_YEAR_REGEX.replace(cleaned, " ")
            cleaned = STRICT_TRAILING_YEAR_REGEX.replace(cleaned, " ")
            var norm = normalizeSearchTextStatic(cleaned)
            norm = STRICT_TITLE_NOISE_REGEX.replace(norm, " ")
            norm = MULTI_SPACE_REGEX.replace(norm, " ").trim()
            return norm
        }

        private fun extractSequelMarkerStatic(normalizedTitle: String): String? {
            val wordToNum = mapOf(
                "two" to "2", "dos" to "2", "ii" to "2",
                "three" to "3", "tres" to "3", "iii" to "3",
                "four" to "4", "cuatro" to "4", "iv" to "4",
                "five" to "5", "cinco" to "5", "v" to "5",
                "six" to "6", "seis" to "6", "vi" to "6",
                "seven" to "7", "siete" to "7", "vii" to "7",
                "eight" to "8", "ocho" to "8", "viii" to "8",
                "nine" to "9", "nueve" to "9", "ix" to "9"
            )
            STRICT_EXPLICIT_PART_REGEX.find(normalizedTitle)?.let { m ->
                val rawNum = m.groupValues[1].lowercase()
                return wordToNum[rawNum] ?: rawNum
            }
            val tokens = normalizedTitle.split(" ").filter { it.isNotBlank() }
            if (tokens.size >= 2) {
                val last = tokens.last()
                if (last in STRICT_SEQUEL_NUMERALS) {
                    return wordToNum[last] ?: last
                }
                val midIdx = tokens.indexOfFirst { it in STRICT_SEQUEL_NUMERALS }
                if (midIdx >= 1) {
                    val tok = tokens[midIdx]
                    return wordToNum[tok] ?: tok
                }
            }
            return null
        }

        private val TITLE_CONNECTOR_WORDS = setOf("and", "y", "e")

        private fun tokenizeStrictTitleStatic(normalizedTitle: String): List<String> {
            val wordToNum = mapOf(
                "two" to "2", "dos" to "2", "ii" to "2",
                "three" to "3", "tres" to "3", "iii" to "3",
                "four" to "4", "cuatro" to "4", "iv" to "4",
                "five" to "5", "cinco" to "5", "v" to "5",
                "six" to "6", "seis" to "6", "vi" to "6",
                "seven" to "7", "siete" to "7", "vii" to "7",
                "eight" to "8", "ocho" to "8", "viii" to "8",
                "nine" to "9", "nueve" to "9", "ix" to "9"
            )
            val rawTokens = normalizedTitle.split(" ").filter { it.isNotBlank() }
            val withoutLeadingArticle = if (rawTokens.size >= 2 && rawTokens.first() in STRICT_LEADING_ARTICLES) {
                rawTokens.drop(1)
            } else {
                rawTokens
            }
            val base = withoutLeadingArticle
                .filterNot { it in STRICT_STRUCTURAL_PART_WORDS }
                .map { tok -> wordToNum[tok] ?: tok }
                .filter { it.isNotBlank() }
            return if (base.size >= 3) {
                base.filterNot { it in TITLE_CONNECTOR_WORDS }.ifEmpty { base }
            } else {
                base
            }
        }

        private val STRICT_FRANCHISE_PREFIX_WORDS = setOf(
            "amazing", "ultimate", "spectacular", "new", "lego", "marvel", "marvels",
            "disney", "disneys", "sony", "return", "regreso", "chronicles", "cronicas",
            "rise", "origins", "origenes", "curse", "maldicion", "bride", "son", "hijos"
        )

        private fun buildSearchTitleVariants(rawTitle: String): List<String> = buildList {
            add(rawTitle)
            if (rawTitle.contains(" / ") || rawTitle.contains(" | ")) {
                rawTitle.split(Regex("\\s*(?:/|\\|)\\s*"))
                    .map { it.trim() }
                    .filter { it.length >= 2 }
                    .forEach { add(it) }
            }
            val aliasStripped = PARENTHETICAL_GROUP_REGEX.replace(rawTitle) { m ->
                val inside = m.groupValues[1].trim()
                if (inside.isNotBlank() && !SEQUEL_IN_PARENS_REGEX.containsMatchIn(inside)) " " else m.value
            }.replace(MULTI_SPACE_REGEX, " ").trim()
            if (aliasStripped.length >= 2 && aliasStripped != rawTitle) {
                add(aliasStripped)
            }
        }

        fun scoreSearchItemRelevance(item: CatalogMediaItem, query: String): Int {
            val trimmedQuery = query.trim()
            var baseScore = 0
            if (trimmedQuery.isNotBlank() && !isKnownGenreQuery(trimmedQuery)) {
                val queryYear = extractYearTokenStatic(trimmedQuery)
                val candYear = extractYearTokenStatic(item.title).ifBlank { extractYearTokenStatic(item.year) }
                val candidateVariants = buildSearchTitleVariants(item.title)
                val queryVariants = buildSearchTitleVariants(trimmedQuery)

                for (qVar in queryVariants) {
                    val expNorm = normalizeStrictTitleStatic(qVar)
                    if (expNorm.isBlank()) continue
                    val expSequel = extractSequelMarkerStatic(expNorm)
                    val expTokens = tokenizeStrictTitleStatic(expNorm)
                    if (expTokens.isEmpty()) continue
                    val expCompact = expTokens.joinToString("")

                    for (cVar in candidateVariants) {
                        val candNorm = normalizeStrictTitleStatic(cVar)
                        if (candNorm.isBlank()) continue
                        val candSequel = extractSequelMarkerStatic(candNorm)
                        val candTokens = tokenizeStrictTitleStatic(candNorm)
                        if (candTokens.isEmpty()) continue
                        val candCompact = candTokens.joinToString("")

                        val matchTierScore = when {
                            expNorm == candNorm || expTokens == candTokens -> 1_200
                            expCompact.length >= 5 && expCompact == candCompact -> 1_080
                            candTokens.size > expTokens.size && candTokens.subList(0, expTokens.size) == expTokens -> {
                                (880 - (candTokens.size - expTokens.size) * 35).coerceAtLeast(620)
                            }
                            candTokens.size > expTokens.size && (expTokens.size >= 2 || expCompact.length >= 5) &&
                                java.util.Collections.indexOfSubList(candTokens, expTokens) == 1 &&
                                candTokens[0] in STRICT_FRANCHISE_PREFIX_WORDS -> {
                                (700 - (candTokens.size - expTokens.size) * 25).coerceAtLeast(520)
                            }
                            else -> 400
                        }
                        val sequelBonus = when {
                            expSequel == null && candSequel == null -> 60
                            expSequel != null && candSequel == expSequel -> 120
                            else -> 0
                        }
                        baseScore = maxOf(baseScore, matchTierScore + sequelBonus)
                    }
                }

                if (queryYear.isNotBlank() && candYear.isNotBlank()) {
                    val y1 = queryYear.toIntOrNull()
                    val y2 = candYear.toIntOrNull()
                    if (y1 != null && y2 != null) {
                        if (y1 == y2) baseScore += 300
                        else if (kotlin.math.abs(y1 - y2) == 1) baseScore += 90
                    }
                }
            }

            if (item.directStreamUrl.isNotBlank()) baseScore += 45
            if (item.posterUrl.isNotBlank()) baseScore += 25
            val lowerSrc = "${item.sourceName} ${item.detailUrl}".lowercase()
            if (lowerSrc.contains("cinecalidad") || lowerSrc.contains("cuevana") ||
                lowerSrc.contains("sololatino") || lowerSrc.contains("poseidon") ||
                lowerSrc.contains("flixlatam") || lowerSrc.contains("animeflv")
            ) {
                baseScore += 18
            }
            return baseScore
        }

        fun isStrictTitleMatchForSearch(
            candidateTitle: String,
            query: String,
            candidateYear: String = ""
        ): Boolean {
            val trimmedQuery = query.trim()
            if (trimmedQuery.isBlank() || isKnownGenreQuery(trimmedQuery)) return true
            val queryYear = extractYearTokenStatic(trimmedQuery)
            val candYear = extractYearTokenStatic(candidateTitle).ifBlank { extractYearTokenStatic(candidateYear) }
            if (queryYear.isNotBlank() && candYear.isNotBlank()) {
                val y1 = queryYear.toIntOrNull()
                val y2 = candYear.toIntOrNull()
                if (y1 != null && y2 != null && kotlin.math.abs(y1 - y2) > 1) {
                    return false
                }
            }

            val candidateVariants = buildSearchTitleVariants(candidateTitle)
            val queryVariants = buildSearchTitleVariants(trimmedQuery)

            return queryVariants.any { qVar ->
                val expNorm = normalizeStrictTitleStatic(qVar)
                if (expNorm.isBlank()) return@any false
                val expSequel = extractSequelMarkerStatic(expNorm)
                val expTokens = tokenizeStrictTitleStatic(expNorm)
                if (expTokens.isEmpty()) return@any false
                val expCompact = expTokens.joinToString("")

                candidateVariants.any { cVar ->
                    val candNorm = normalizeStrictTitleStatic(cVar)
                    if (candNorm.isBlank()) return@any false
                    val candSequel = extractSequelMarkerStatic(candNorm)
                    if (expSequel != null && candSequel != expSequel) return@any false
                    if (expNorm == candNorm) return@any true
                    val candTokens = tokenizeStrictTitleStatic(candNorm)
                    if (candTokens.isEmpty()) return@any false
                    if (expTokens == candTokens) return@any true
                    val candCompact = candTokens.joinToString("")
                    if (expCompact.length >= 5 && expCompact == candCompact) return@any true

                    // Match base title followed by sequels, numbered parts, prequels, or subtitles
                    val exactTokenPrefix = candTokens.size > expTokens.size &&
                        candTokens.subList(0, expTokens.size) == expTokens
                    if (exactTokenPrefix) {
                        if (expTokens.size == 1 && expTokens[0].length <= 3) {
                            val nextIsNumeral = candTokens.getOrNull(expTokens.size)?.all { it.isDigit() } == true
                            if (candSequel != null || nextIsNumeral || cVar.contains(':') || cVar.contains(" - ")) {
                                return@any true
                            }
                        } else {
                            return@any true
                        }
                    }

                    // Handle spaced vs unspaced titles with sequel subtitles (e.g. "Spiderman" -> "Spider-Man: No Way Home")
                    if (expCompact.length >= 5 && candTokens.size >= 2) {
                        val maxStart = minOf(1, candTokens.lastIndex)
                        for (start in 0..maxStart) {
                            if (start == 1 && candTokens[0] !in STRICT_FRANCHISE_PREFIX_WORDS) continue
                            val sb = StringBuilder()
                            for (end in start until minOf(candTokens.size, start + 4)) {
                                sb.append(candTokens[end])
                                val joined = sb.toString()
                                if (joined == expCompact) return@any true
                                if (joined.length > expCompact.length) break
                            }
                        }
                    }

                    // Match franchise prefix installments (e.g. "The Amazing Spider-Man 2", "The Lego Batman Movie")
                    if (candTokens.size > expTokens.size &&
                        (expTokens.size >= 2 || expCompact.length >= 5)
                    ) {
                        val subIdx = java.util.Collections.indexOfSubList(candTokens, expTokens)
                        if (subIdx == 1 && candTokens[0] in STRICT_FRANCHISE_PREFIX_WORDS) {
                            return@any true
                        }
                    }

                    false
                }
            }
        }

        fun buildSiteSearchUrl(baseUrl: String, query: String): String {
            val cleanQuery = query.trim()
            val cleanBase = baseUrl.trimEnd('/')
            if (cleanQuery.isBlank()) return baseUrl
            if (isKnownGenreQuery(cleanQuery)) {
                buildSiteGenreEndpoints(cleanBase, cleanQuery, page = 1).firstOrNull()?.let { return it }
            }
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val lower = cleanBase.lowercase()
            if (lower.endsWith(".m3u") || lower.endsWith(".m3u8")) return baseUrl
            return buildSiteSearchEndpoints(cleanBase, encoded, page = 1).firstOrNull() ?: "$cleanBase/?s=$encoded"
        }
    }
}
