package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

data class UniversalMediaRef(
    val mediaType: MediaType,
    val imdbId: String
)

data class UniversalIdentityMatch(
    val imdbId: String,
    val mediaType: MediaType,
    val officialTitle: String,
    val year: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val synopsis: String = "",
    val genres: List<String> = emptyList()
)

/**
 * Pool universal de servidores embebidos indexados por IMDb ID.
 * Se resuelven automáticamente mediante CloudDirectExtractionEngine y el Extractor Nativo Profundo
 * para reproducir flujos `.m3u8`/`.mp4` directamente en ExoPlayer Nativo HD.
 */
object UniversalImdbStreamProvider {

    const val HEADER_UNIVERSAL_FLAG = "X-Universal-Imdb"
    const val HEADER_ALLOW_DIRECT_PAGE = "X-Allow-Direct-Page"

    private val UNIVERSAL_EMBED_HOSTS = setOf(
        "vidsrc.cc",
        "vidsrc.xyz",
        "vidsrc.me",
        "vidsrc.to",
        "vidsrc.in",
        "vidsrc.net",
        "vidlink.pro",
        "embed.su",
        "autoembed.cc",
        "player.autoembed.cc",
        "multiembed.mov",
        "2embed.cc",
        "www.2embed.cc",
        "moviesapi.club"
    )

    fun isValidImdbId(raw: String?): Boolean =
        !raw.isNullOrBlank() && Regex("""^tt\d{6,10}$""", RegexOption.IGNORE_CASE).matches(raw.trim())

    fun extractImdbId(vararg candidates: String?): String? {
        val regex = Regex("""\b(tt\d{6,10})\b""", RegexOption.IGNORE_CASE)
        for (raw in candidates) {
            if (raw.isNullOrBlank()) continue
            val hit = regex.find(raw)?.groupValues?.getOrNull(1)?.lowercase()
            if (hit != null) return hit
        }
        return null
    }

    fun isUniversalStream(stream: ExtractedStream): Boolean =
        stream.customHeaders[HEADER_UNIVERSAL_FLAG] == "1" || isUniversalEmbedHost(stream.url)

    fun isUniversalEmbedHost(url: String): Boolean {
        val host = MediaUrlSanitizer.extractHostSafely(url).lowercase().removePrefix("www.")
        if (host.isBlank()) return false
        return UNIVERSAL_EMBED_HOSTS.any { known ->
            val cleanKnown = known.removePrefix("www.")
            host == cleanKnown || host.endsWith(".$cleanKnown")
        }
    }

    fun buildMovieStreams(imdbId: String, title: String = ""): List<ExtractedStream> {
        val id = extractImdbId(imdbId) ?: return emptyList()
        val headers = mapOf(
            HEADER_UNIVERSAL_FLAG to "1",
            HEADER_ALLOW_DIRECT_PAGE to "1"
        )
        return listOf(
            ExtractedStream(
                label = "Universal · VidSrc Pro",
                url = "https://vidsrc.cc/v2/embed/movie/$id",
                isDirectMedia = false,
                refererUrl = "https://vidsrc.cc/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · VidLink HD",
                url = "https://vidlink.pro/movie/$id",
                isDirectMedia = false,
                refererUrl = "https://vidlink.pro/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · VidSrc XYZ",
                url = "https://vidsrc.xyz/embed/movie/$id",
                isDirectMedia = false,
                refererUrl = "https://vidsrc.xyz/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · EmbedSu",
                url = "https://embed.su/embed/movie/$id",
                isDirectMedia = false,
                refererUrl = "https://embed.su/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · AutoEmbed",
                url = "https://player.autoembed.cc/embed/movie/$id",
                isDirectMedia = false,
                refererUrl = "https://player.autoembed.cc/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · MultiEmbed",
                url = "https://multiembed.mov/?video_id=$id",
                isDirectMedia = false,
                refererUrl = "https://multiembed.mov/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · 2Embed",
                url = "https://www.2embed.cc/embed/$id",
                isDirectMedia = false,
                refererUrl = "https://www.2embed.cc/",
                customHeaders = headers
            )
        )
    }

    fun buildEpisodeStreams(
        imdbId: String,
        season: Int,
        episode: Int,
        title: String = ""
    ): List<ExtractedStream> {
        val id = extractImdbId(imdbId) ?: return emptyList()
        val s = season.coerceAtLeast(1)
        val e = episode.coerceAtLeast(1)
        val headers = mapOf(
            HEADER_UNIVERSAL_FLAG to "1",
            HEADER_ALLOW_DIRECT_PAGE to "1"
        )
        return listOf(
            ExtractedStream(
                label = "Universal · VidSrc Pro (T$s·E$e)",
                url = "https://vidsrc.cc/v2/embed/tv/$id/$s/$e",
                isDirectMedia = false,
                refererUrl = "https://vidsrc.cc/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · VidLink HD (T$s·E$e)",
                url = "https://vidlink.pro/tv/$id/$s/$e",
                isDirectMedia = false,
                refererUrl = "https://vidlink.pro/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · VidSrc XYZ (T$s·E$e)",
                url = "https://vidsrc.xyz/embed/tv/$id/$s-$e",
                isDirectMedia = false,
                refererUrl = "https://vidsrc.xyz/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · EmbedSu (T$s·E$e)",
                url = "https://embed.su/embed/tv/$id/$s/$e",
                isDirectMedia = false,
                refererUrl = "https://embed.su/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · AutoEmbed (T$s·E$e)",
                url = "https://player.autoembed.cc/embed/tv/$id/$s/$e",
                isDirectMedia = false,
                refererUrl = "https://player.autoembed.cc/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · MultiEmbed (T$s·E$e)",
                url = "https://multiembed.mov/?video_id=$id&s=$s&e=$e",
                isDirectMedia = false,
                refererUrl = "https://multiembed.mov/",
                customHeaders = headers
            ),
            ExtractedStream(
                label = "Universal · 2Embed (T$s·E$e)",
                url = "https://www.2embed.cc/embedtv/$id&s=$s&e=$e",
                isDirectMedia = false,
                refererUrl = "https://www.2embed.cc/",
                customHeaders = headers
            )
        )
    }
}

/**
 * Motor Universal de Catálogo, Metadatos e Identidad IMDb basado en las APIs públicas
 * sin clave de Stremio Cinemeta (películas y series) + TVMaze (respaldo de series/episodios).
 */
class UniversalCatalogResolver(
    private val fetcher: WebPageFetcher
) {
    private val identityCache = ConcurrentHashMap<String, UniversalIdentityMatch>()

    suspend fun searchUniversalCatalog(
        query: String,
        strictExactTitleOnly: Boolean = false
    ): List<CatalogMediaItem> = withContext(Dispatchers.IO) {
        val cleanQuery = SeriesMetadataGuideResolver.sanitizeQueryTitle(query).ifBlank { query.trim() }
        if (cleanQuery.length < 2) return@withContext emptyList()
        val encodedCinemeta = URLEncoder.encode(cleanQuery, "UTF-8").replace("+", "%20")
        val encodedTvMaze = URLEncoder.encode(cleanQuery, "UTF-8")

        coroutineScope {
            val moviesDeferred = async {
                runCatching {
                    withTimeoutOrNull(9_000L) {
                        fetcher.fetchHttp(
                            url = "$CINEMETA_BASE/catalog/movie/top/search=$encodedCinemeta.json",
                            useDesktopMode = true,
                            referer = null
                        )
                    }.orEmpty()
                }.getOrDefault("")
            }
            val seriesDeferred = async {
                runCatching {
                    withTimeoutOrNull(9_000L) {
                        fetcher.fetchHttp(
                            url = "$CINEMETA_BASE/catalog/series/top/search=$encodedCinemeta.json",
                            useDesktopMode = true,
                            referer = null
                        )
                    }.orEmpty()
                }.getOrDefault("")
            }
            val tvMazeDeferred = async {
                runCatching {
                    withTimeoutOrNull(8_000L) {
                        fetcher.fetchHttp(
                            url = "$TVMAZE_BASE/search/shows?q=$encodedTvMaze",
                            useDesktopMode = true,
                            referer = null
                        )
                    }.orEmpty()
                }.getOrDefault("")
            }

            val movieItems = parseCinemetaCatalogItems(moviesDeferred.await(), MediaType.MOVIE)
            val seriesItems = parseCinemetaCatalogItems(seriesDeferred.await(), MediaType.SERIES)
            val tvMazeItems = parseTvMazeCatalogItems(tvMazeDeferred.await())

            val merged = LinkedHashMap<String, CatalogMediaItem>()
            (movieItems + seriesItems + tvMazeItems).forEach { item ->
                if (WebCatalogExtractor.isTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis)) {
                    return@forEach
                }
                val imdbKey = UniversalImdbStreamProvider.extractImdbId(item.detailUrl)
                val dedupKey = imdbKey?.let { "${item.mediaType.wireValue}:$it" }
                    ?: "${item.mediaType.wireValue}:${normalizeComparable(item.title)}"
                val existing = merged[dedupKey]
                if (existing == null || (existing.posterUrl.isBlank() && item.posterUrl.isNotBlank())) {
                    merged[dedupKey] = item
                }
            }

            val baseItems = if (strictExactTitleOnly && !WebCatalogExtractor.isKnownGenreQuery(query)) {
                merged.values.filter { item ->
                    WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, cleanQuery, item.year) ||
                        WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, query, item.year)
                }
            } else {
                merged.values.toList()
            }

            baseItems
                .sortedByDescending { item ->
                    scoreQueryMatch(cleanQuery, item.title, item.year) +
                        WebCatalogExtractor.scoreSearchItemRelevance(item, query) / 25
                }
                .take(48)
        }
    }

    suspend fun fetchUniversalDetail(
        ref: UniversalMediaRef,
        fallbackItem: CatalogMediaItem
    ): ExtractedMediaDetail? = withContext(Dispatchers.IO) {
        val typeSegment = if (ref.mediaType == MediaType.SERIES) "series" else "movie"
        val metaUrl = "$CINEMETA_BASE/meta/$typeSegment/${ref.imdbId}.json"
        val rawJson = runCatching {
            withTimeoutOrNull(11_000L) {
                fetcher.fetchHttp(
                    url = metaUrl,
                    useDesktopMode = true,
                    referer = null
                )
            }.orEmpty()
        }.getOrDefault("")

        val parsed = parseCinemetaDetail(rawJson, ref, fallbackItem)
        if (parsed != null) {
            if (ref.mediaType == MediaType.SERIES && parsed.episodes.isEmpty()) {
                val tvGuide = runCatching {
                    SeriesMetadataGuideResolver(fetcher).fetchOfficialEpisodeGuide(
                        title = parsed.item.title,
                        year = parsed.year
                    )
                }.getOrNull()
                if (tvGuide != null && tvGuide.episodes.isNotEmpty()) {
                    return@withContext parsed.copy(
                        episodes = tvGuide.episodes,
                        episodesSourceNote = "Catálogo Universal (${tvGuide.providerName}): ${tvGuide.episodes.size} episodios · Servidores IMDb listos"
                    )
                }
            }
            return@withContext parsed
        }

        // Fallback constructivo usando los datos del item + pool IMDb
        val universalStreams = if (ref.mediaType == MediaType.MOVIE) {
            UniversalImdbStreamProvider.buildMovieStreams(ref.imdbId, fallbackItem.title)
        } else {
            emptyList()
        }
        val tvEpisodes = if (ref.mediaType == MediaType.SERIES) {
            runCatching {
                SeriesMetadataGuideResolver(fetcher).fetchOfficialEpisodeGuide(
                    title = fallbackItem.title,
                    year = fallbackItem.year
                )?.episodes.orEmpty()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        ExtractedMediaDetail(
            item = fallbackItem.copy(
                mediaType = ref.mediaType,
                detailUrl = buildUniversalDetailUrl(ref.mediaType, ref.imdbId)
            ),
            fullSynopsis = fallbackItem.synopsis.ifBlank {
                "Ficha oficial verificada (${ref.imdbId.uppercase()}) lista con servidores universales."
            },
            backdropUrl = fallbackItem.posterUrl,
            year = fallbackItem.year,
            genres = listOf(ref.mediaType.displayLabel, "Universal IMDb"),
            streams = universalStreams,
            episodes = tvEpisodes,
            episodesSourceNote = if (tvEpisodes.isNotEmpty()) {
                "Catálogo Universal · ${tvEpisodes.size} episodios con servidores IMDb"
            } else {
                ""
            }
        )
    }

    suspend fun resolveImdbIdentity(
        title: String,
        mediaTypeHint: MediaType? = null,
        year: String = ""
    ): UniversalIdentityMatch? = withContext(Dispatchers.IO) {
        val cleanTitle = SeriesMetadataGuideResolver.sanitizeQueryTitle(title)
        if (cleanTitle.length < 2) return@withContext null
        val cacheKey = "${normalizeComparable(cleanTitle)}|${mediaTypeHint?.wireValue ?: "any"}|${year.take(4)}"
        identityCache[cacheKey]?.let { return@withContext it }

        val encoded = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
        val targetYear = Regex("""(19|20)\d{2}""").find(year)?.value.orEmpty()

        val match = coroutineScope {
            val movieDeferred = async {
                runCatching {
                    withTimeoutOrNull(5_500L) {
                        fetcher.fetchHttpFast(
                            url = "$CINEMETA_BASE/catalog/movie/top/search=$encoded.json",
                            useDesktopMode = true,
                            referer = null,
                            allowWebViewFallback = false
                        )
                    }.orEmpty()
                }.getOrDefault("")
            }
            val seriesDeferred = async {
                runCatching {
                    withTimeoutOrNull(5_500L) {
                        fetcher.fetchHttpFast(
                            url = "$CINEMETA_BASE/catalog/series/top/search=$encoded.json",
                            useDesktopMode = true,
                            referer = null,
                            allowWebViewFallback = false
                        )
                    }.orEmpty()
                }.getOrDefault("")
            }

            val bestMovie = parseBestIdentityFromCatalogJson(movieDeferred.await(), MediaType.MOVIE, cleanTitle, targetYear)
            val bestSeries = parseBestIdentityFromCatalogJson(seriesDeferred.await(), MediaType.SERIES, cleanTitle, targetYear)

            chooseBestIdentity(bestMovie, bestSeries, mediaTypeHint)
        }

        if (match != null) {
            identityCache[cacheKey] = match
        }
        match
    }

    suspend fun fetchEpisodesByImdbId(imdbId: String, fallbackTitle: String = "", year: String = ""): List<ExtractedEpisode> =
        withContext(Dispatchers.IO) {
            val validId = UniversalImdbStreamProvider.extractImdbId(imdbId) ?: return@withContext emptyList()
            val rawJson = runCatching {
                withTimeoutOrNull(6_500L) {
                    fetcher.fetchHttpFast(
                        url = "$CINEMETA_BASE/meta/series/$validId.json",
                        useDesktopMode = true,
                        referer = null,
                        allowWebViewFallback = false
                    )
                }.orEmpty()
            }.getOrDefault("")
            val cinemetaEps = SeriesMetadataGuideResolver.parseCinemetaEpisodes(rawJson, validId)
            if (cinemetaEps.isNotEmpty()) return@withContext cinemetaEps
            if (fallbackTitle.isNotBlank()) {
                return@withContext runCatching {
                    SeriesMetadataGuideResolver(fetcher).fetchOfficialEpisodeGuide(fallbackTitle, year)?.episodes.orEmpty()
                }.getOrDefault(emptyList())
            }
            emptyList()
        }

    companion object {
        const val UNIVERSAL_SOURCE_ID = "universal_cinemeta"
        const val UNIVERSAL_SOURCE_NAME = "Catálogo Universal · IMDb"
        const val UNIVERSAL_ACCENT_HEX = "#06B6D4"

        private const val UNIVERSAL_PREFIX = "universal://"
        private const val CINEMETA_BASE = "https://v3-cinemeta.strem.io"
        private const val TVMAZE_BASE = "https://api.tvmaze.com"

        fun isUniversalDetailUrl(url: String): Boolean =
            url.startsWith(UNIVERSAL_PREFIX, ignoreCase = true)

        fun buildUniversalDetailUrl(mediaType: MediaType, imdbId: String): String {
            val typePart = if (mediaType == MediaType.SERIES) "series" else "movie"
            return "$UNIVERSAL_PREFIX$typePart/${imdbId.lowercase()}"
        }

        fun parseUniversalDetailUrl(url: String): UniversalMediaRef? {
            if (!isUniversalDetailUrl(url)) return null
            val body = url.substring(UNIVERSAL_PREFIX.length).trim('/')
            val parts = body.split('/')
            if (parts.size < 2) return null
            val type = if (parts[0].equals("series", ignoreCase = true)) MediaType.SERIES else MediaType.MOVIE
            val imdbId = UniversalImdbStreamProvider.extractImdbId(parts[1]) ?: return null
            return UniversalMediaRef(mediaType = type, imdbId = imdbId)
        }

        /**
         * Fusiona episodios extraídos de un sitio web con la guía oficial (Cinemeta/TVMaze)
         * por clave (temporada, episodio): conserva los enlaces reales de la web cuando existen
         * y completa temporadas/episodios faltantes o títulos genéricos con la guía oficial.
         */
        fun mergeEpisodesWithOfficialGuide(
            scrapedEpisodes: List<ExtractedEpisode>,
            guideEpisodes: List<ExtractedEpisode>
        ): List<ExtractedEpisode> {
            if (scrapedEpisodes.isEmpty()) {
                return guideEpisodes.sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
            }
            if (guideEpisodes.isEmpty()) {
                return scrapedEpisodes.sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
            }
            val merged = LinkedHashMap<Pair<Int, Int>, ExtractedEpisode>()
            guideEpisodes.forEach { guideEp ->
                merged[guideEp.seasonNumber to guideEp.episodeNumber] = guideEp
            }
            scrapedEpisodes.forEach { webEp ->
                val key = webEp.seasonNumber to webEp.episodeNumber
                val guideMatch = merged[key]
                val hasWebLink = webEp.detailUrl.startsWith("http", ignoreCase = true) || webEp.directStreamUrl.isNotBlank()
                if (hasWebLink) {
                    val webTitleGeneric = webEp.title.isBlank() ||
                        Regex("""(?i)^(episodio|cap[ií]tulo|cap|ep|episode)\s*\d+$""").matches(webEp.title.trim())
                    val betterTitle = if (webTitleGeneric && guideMatch != null && guideMatch.title.isNotBlank()) {
                        guideMatch.title
                    } else {
                        webEp.title.ifBlank { guideMatch?.title ?: "Episodio ${webEp.episodeNumber}" }
                    }
                    merged[key] = webEp.copy(title = betterTitle)
                } else if (guideMatch == null) {
                    merged[key] = webEp
                }
            }
            return merged.values.sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
        }

        internal fun parseCinemetaCatalogItems(rawJson: String, mediaType: MediaType): List<CatalogMediaItem> {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("{")) return emptyList()
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
            val metas = root.optJSONArray("metas") ?: return emptyList()
            val out = ArrayList<CatalogMediaItem>(metas.length().coerceAtMost(20))
            val seen = HashSet<String>()
            for (i in 0 until metas.length().coerceAtMost(20)) {
                val obj = metas.optJSONObject(i) ?: continue
                val imdbId = UniversalImdbStreamProvider.extractImdbId(
                    obj.optString("imdb_id"),
                    obj.optString("id")
                ) ?: continue
                if (!seen.add(imdbId)) continue
                val title = obj.optString("name").trim()
                if (title.isBlank()) continue
                val poster = obj.optString("poster").trim()
                val year = Regex("""(19|20)\d{2}""").find(obj.optString("releaseInfo"))?.value.orEmpty()
                val synopsis = obj.optString("description").trim()
                out.add(
                    CatalogMediaItem(
                        id = "${UNIVERSAL_SOURCE_ID}_${mediaType.wireValue}_$imdbId",
                        title = title,
                        posterUrl = poster,
                        detailUrl = buildUniversalDetailUrl(mediaType, imdbId),
                        sourceId = UNIVERSAL_SOURCE_ID,
                        sourceName = UNIVERSAL_SOURCE_NAME,
                        category = mediaType.displayLabel,
                        mediaType = mediaType,
                        year = year,
                        synopsis = synopsis,
                        qualityHint = "IMDb · HD"
                    )
                )
            }
            return out
        }

        internal fun parseTvMazeCatalogItems(rawJson: String): List<CatalogMediaItem> {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("[")) return emptyList()
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = ArrayList<CatalogMediaItem>(arr.length().coerceAtMost(12))
            val seen = HashSet<String>()
            for (i in 0 until arr.length().coerceAtMost(12)) {
                val entry = arr.optJSONObject(i) ?: continue
                val show = entry.optJSONObject("show") ?: continue
                val externals = show.optJSONObject("externals")
                val imdbId = UniversalImdbStreamProvider.extractImdbId(externals?.optString("imdb")) ?: continue
                if (!seen.add(imdbId)) continue
                val title = show.optString("name").trim()
                if (title.isBlank()) continue
                val imageObj = show.optJSONObject("image")
                val poster = imageObj?.optString("medium").orEmpty().ifBlank { imageObj?.optString("original").orEmpty() }
                val year = Regex("""(19|20)\d{2}""").find(show.optString("premiered"))?.value.orEmpty()
                val rawSummary = show.optString("summary").replace(Regex("""<[^>]+>"""), " ").replace(Regex("""\s+"""), " ").trim()
                out.add(
                    CatalogMediaItem(
                        id = "${UNIVERSAL_SOURCE_ID}_series_$imdbId",
                        title = title,
                        posterUrl = poster,
                        detailUrl = buildUniversalDetailUrl(MediaType.SERIES, imdbId),
                        sourceId = UNIVERSAL_SOURCE_ID,
                        sourceName = UNIVERSAL_SOURCE_NAME,
                        category = MediaType.SERIES.displayLabel,
                        mediaType = MediaType.SERIES,
                        year = year,
                        synopsis = rawSummary,
                        qualityHint = "IMDb · TV"
                    )
                )
            }
            return out
        }

        internal fun parseCinemetaDetail(
            rawJson: String,
            ref: UniversalMediaRef,
            fallbackItem: CatalogMediaItem
        ): ExtractedMediaDetail? {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val meta = root.optJSONObject("meta") ?: return null
            val name = meta.optString("name").trim().ifBlank { fallbackItem.title }
            val poster = meta.optString("poster").trim().ifBlank { fallbackItem.posterUrl }
            val backdrop = meta.optString("background").trim().ifBlank { poster }
            val synopsis = meta.optString("description").trim().ifBlank { fallbackItem.synopsis }
            val year = Regex("""(19|20)\d{2}""").find(meta.optString("releaseInfo"))?.value
                ?.ifBlank { fallbackItem.year } ?: fallbackItem.year
            val genresArr = meta.optJSONArray("genres")
            val genres = buildList {
                if (genresArr != null) {
                    for (i in 0 until genresArr.length()) {
                        val g = genresArr.optString(i).trim()
                        if (g.isNotBlank()) add(g)
                    }
                }
                if (isEmpty()) add(ref.mediaType.displayLabel)
                add("Universal IMDb")
            }.distinct()

            val episodes = if (ref.mediaType == MediaType.SERIES) {
                SeriesMetadataGuideResolver.parseCinemetaEpisodes(rawJson, ref.imdbId)
            } else {
                emptyList()
            }
            val streams = if (ref.mediaType == MediaType.MOVIE) {
                UniversalImdbStreamProvider.buildMovieStreams(ref.imdbId, name)
            } else {
                emptyList()
            }
            val note = if (episodes.isNotEmpty()) {
                val seasonsCount = episodes.map { it.seasonNumber }.distinct().size
                "Catálogo Universal (IMDb ${ref.imdbId.uppercase()}) · ${episodes.size} episodios en $seasonsCount temp."
            } else {
                ""
            }
            return ExtractedMediaDetail(
                item = fallbackItem.copy(
                    title = name,
                    posterUrl = poster,
                    mediaType = ref.mediaType,
                    year = year,
                    detailUrl = buildUniversalDetailUrl(ref.mediaType, ref.imdbId),
                    sourceId = fallbackItem.sourceId.ifBlank { UNIVERSAL_SOURCE_ID },
                    sourceName = fallbackItem.sourceName.ifBlank { UNIVERSAL_SOURCE_NAME }
                ),
                fullSynopsis = synopsis.ifBlank { "Sinopsis oficial no disponible." },
                backdropUrl = backdrop,
                year = year,
                genres = genres,
                streams = streams,
                episodes = episodes,
                episodesSourceNote = note
            )
        }

        internal fun parseBestIdentityFromCatalogJson(
            rawJson: String,
            mediaType: MediaType,
            expectedTitle: String,
            expectedYear: String
        ): Pair<Int, UniversalIdentityMatch>? {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val metas = root.optJSONArray("metas") ?: return null
            var bestScore = -1
            var bestMatch: UniversalIdentityMatch? = null
            for (i in 0 until metas.length().coerceAtMost(15)) {
                val obj = metas.optJSONObject(i) ?: continue
                val imdbId = UniversalImdbStreamProvider.extractImdbId(
                    obj.optString("imdb_id"),
                    obj.optString("id")
                ) ?: continue
                val name = obj.optString("name").trim()
                if (name.isBlank()) continue
                val releaseInfo = obj.optString("releaseInfo")
                val score = scoreIdentityMatch(expectedTitle, name, expectedYear, releaseInfo)
                if (score > bestScore) {
                    bestScore = score
                    val year = Regex("""(19|20)\d{2}""").find(releaseInfo)?.value.orEmpty()
                    val genresArr = obj.optJSONArray("genres")
                    val genres = buildList {
                        if (genresArr != null) {
                            for (gIdx in 0 until genresArr.length()) {
                                val g = genresArr.optString(gIdx).trim()
                                if (g.isNotBlank()) add(g)
                            }
                        }
                    }
                    bestMatch = UniversalIdentityMatch(
                        imdbId = imdbId,
                        mediaType = mediaType,
                        officialTitle = name,
                        year = year,
                        posterUrl = obj.optString("poster").trim(),
                        backdropUrl = obj.optString("background").trim(),
                        synopsis = obj.optString("description").trim(),
                        genres = genres
                    )
                }
            }
            return if (bestScore >= 52 && bestMatch != null) bestScore to bestMatch else null
        }

        internal fun chooseBestIdentity(
            bestMovie: Pair<Int, UniversalIdentityMatch>?,
            bestSeries: Pair<Int, UniversalIdentityMatch>?,
            hint: MediaType?
        ): UniversalIdentityMatch? {
            if (bestMovie == null && bestSeries == null) return null
            if (bestMovie == null) return bestSeries?.second
            if (bestSeries == null) return bestMovie.second
            val movieScore = bestMovie.first + if (hint == MediaType.MOVIE) 10 else 0
            val seriesScore = bestSeries.first + if (hint == MediaType.SERIES) 12 else 0
            return if (seriesScore >= movieScore) bestSeries.second else bestMovie.second
        }

        private fun scoreQueryMatch(query: String, title: String, year: String): Int {
            return scoreIdentityMatch(query, title, "", year)
        }

        private fun scoreIdentityMatch(
            expectedTitle: String,
            candidateTitle: String,
            expectedYear: String,
            candidateYearInfo: String
        ): Int {
            val normExp = normalizeComparable(expectedTitle)
            val normCand = normalizeComparable(candidateTitle)
            if (normExp.isBlank() || normCand.isBlank()) return 0
            var score = when {
                normExp == normCand -> 100
                normCand.startsWith("$normExp ") || normExp.startsWith("$normCand ") -> 82
                normCand.contains(normExp) || normExp.contains(normCand) -> 70
                else -> {
                    val expTokens = normExp.split(" ").filter { it.length >= 2 }.toSet()
                    val candTokens = normCand.split(" ").filter { it.length >= 2 }.toSet()
                    if (expTokens.isEmpty() || candTokens.isEmpty()) 0
                    else {
                        val overlap = expTokens.intersect(candTokens).size
                        (overlap * 76) / maxOf(expTokens.size, candTokens.size)
                    }
                }
            }
            if (expectedYear.isNotBlank() && candidateYearInfo.contains(expectedYear)) {
                score += 18
            }
            return score
        }

        private fun normalizeComparable(raw: String): String {
            val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            return decomposed
                .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
    }
}
