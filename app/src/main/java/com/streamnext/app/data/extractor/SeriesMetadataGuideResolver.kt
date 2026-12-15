package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.ExtractedEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer

data class OfficialSeriesGuideResult(
    val providerName: String,
    val externalId: String,
    val matchedTitle: String,
    val episodes: List<ExtractedEpisode>
)

/**
 * Resolutor oficial de temporadas y episodios usando APIs públicas reales sin clave:
 * 1. Stremio Cinemeta (`https://v3-cinemeta.strem.io`)
 * 2. TVMaze (`https://api.tvmaze.com`) como respaldo instantáneo
 *
 * Genera episodios con URI sintética `guide://<provider>/<id>/S<season>E<episode>` que el ViewModel
 * resuelve automáticamente en fuentes vivas, addons instalados o Extractor Nativo Profundo.
 */
class SeriesMetadataGuideResolver(
    private val fetcher: WebPageFetcher
) {

    suspend fun fetchOfficialEpisodeGuide(
        title: String,
        year: String = ""
    ): OfficialSeriesGuideResult? = withContext(Dispatchers.IO) {
        val cleanTitle = sanitizeQueryTitle(title)
        if (cleanTitle.length < 2) return@withContext null

        val cinemeta = runCatching {
            withTimeoutOrNull(7_500L) { fetchFromCinemeta(cleanTitle, year) }
        }.getOrNull()
        if (cinemeta != null && cinemeta.episodes.isNotEmpty()) {
            return@withContext cinemeta
        }

        val tvMaze = runCatching {
            withTimeoutOrNull(7_500L) { fetchFromTvMaze(cleanTitle, year) }
        }.getOrNull()
        if (tvMaze != null && tvMaze.episodes.isNotEmpty()) {
            return@withContext tvMaze
        }

        null
    }

    private suspend fun fetchFromCinemeta(
        cleanTitle: String,
        year: String
    ): OfficialSeriesGuideResult? {
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
        val searchUrl = "$CINEMETA_BASE/catalog/series/top/search=$encoded.json"
        val searchJson = fetcher.fetchHttpFast(
            url = searchUrl,
            useDesktopMode = true,
            referer = null,
            allowWebViewFallback = false
        )
        val match = parseCinemetaSearchBestMatch(searchJson, cleanTitle, year) ?: return null
        val metaUrl = "$CINEMETA_BASE/meta/series/${match.first}.json"
        val metaJson = fetcher.fetchHttpFast(
            url = metaUrl,
            useDesktopMode = true,
            referer = null,
            allowWebViewFallback = false
        )
        val episodes = parseCinemetaEpisodes(metaJson, match.first)
        if (episodes.isEmpty()) return null
        return OfficialSeriesGuideResult(
            providerName = "Cinemeta",
            externalId = match.first,
            matchedTitle = match.second.ifBlank { cleanTitle },
            episodes = episodes
        )
    }

    private suspend fun fetchFromTvMaze(
        cleanTitle: String,
        year: String
    ): OfficialSeriesGuideResult? {
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
        val searchUrl = "$TVMAZE_BASE/search/shows?q=$encoded"
        val searchJson = fetcher.fetchHttpFast(
            url = searchUrl,
            useDesktopMode = true,
            referer = null,
            allowWebViewFallback = false
        )
        val match = parseTvMazeSearchBestMatch(searchJson, cleanTitle, year) ?: return null
        val episodesUrl = "$TVMAZE_BASE/shows/${match.first}/episodes"
        val episodesJson = fetcher.fetchHttpFast(
            url = episodesUrl,
            useDesktopMode = true,
            referer = null,
            allowWebViewFallback = false
        )
        val episodes = parseTvMazeEpisodes(episodesJson, match.first)
        if (episodes.isEmpty()) return null
        return OfficialSeriesGuideResult(
            providerName = "TVMaze",
            externalId = match.first,
            matchedTitle = match.second.ifBlank { cleanTitle },
            episodes = episodes
        )
    }

    companion object {
        private const val CINEMETA_BASE = "https://v3-cinemeta.strem.io"
        private const val TVMAZE_BASE = "https://api.tvmaze.com"
        private const val GUIDE_PREFIX = "guide://"

        fun isGuideEpisodeUrl(url: String): Boolean =
            url.startsWith(GUIDE_PREFIX, ignoreCase = true)

        fun buildGuideEpisodeUrl(provider: String, externalId: String, season: Int, episode: Int): String =
            "$GUIDE_PREFIX${provider.lowercase()}/$externalId/S${season}E${episode}"

        fun sanitizeQueryTitle(raw: String): String {
            return raw
                .replace(Regex("""\((19|20)\d{2}\)"""), " ")
                .replace(Regex("""\[[^\]]*]"""), " ")
                .replace(Regex("""(?i)\b(latino|castellano|sub\s*espa[ñn]ol|subtitulado|online|hd|1080p|720p|4k|ver\s+serie|serie|completa|temporada\s*\d+)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        internal fun parseCinemetaSearchBestMatch(
            rawJson: String,
            expectedTitle: String,
            expectedYear: String = ""
        ): Pair<String, String>? {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val metas = root.optJSONArray("metas") ?: return null
            val targetYear = Regex("""(19|20)\d{2}""").find(expectedYear)?.value.orEmpty()
            var bestScore = -1
            var bestMatch: Pair<String, String>? = null
            for (i in 0 until metas.length()) {
                val obj = metas.optJSONObject(i) ?: continue
                val id = obj.optString("imdb_id").ifBlank { obj.optString("id") }.trim()
                val name = obj.optString("name").trim()
                if (id.isBlank() || name.isBlank()) continue
                val releaseInfo = obj.optString("releaseInfo")
                val score = scoreTitleMatch(expectedTitle, name, targetYear, releaseInfo)
                if (score > bestScore) {
                    bestScore = score
                    bestMatch = id to name
                }
            }
            return if (bestScore >= 40) bestMatch else null
        }

        internal fun parseCinemetaEpisodes(
            rawJson: String,
            externalId: String
        ): List<ExtractedEpisode> {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("{")) return emptyList()
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
            val meta = root.optJSONObject("meta") ?: root
            val videos = meta.optJSONArray("videos") ?: return emptyList()
            val out = ArrayList<ExtractedEpisode>(videos.length())
            val seen = HashSet<Pair<Int, Int>>()
            for (i in 0 until videos.length()) {
                val obj = videos.optJSONObject(i) ?: continue
                val season = obj.optInt("season", 0)
                val epNum = obj.optInt("episode", obj.optInt("number", 0))
                if (season <= 0 || epNum <= 0) continue
                if (!seen.add(season to epNum)) continue
                val rawName = obj.optString("name")
                    .ifBlank { obj.optString("title") }
                    .trim()
                val epTitle = rawName.ifBlank { "Episodio $epNum" }
                out.add(
                    ExtractedEpisode(
                        seasonNumber = season,
                        episodeNumber = epNum,
                        title = epTitle,
                        detailUrl = buildGuideEpisodeUrl("cinemeta", externalId, season, epNum),
                        directStreamUrl = ""
                    )
                )
            }
            return out.sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
        }

        internal fun parseTvMazeSearchBestMatch(
            rawJson: String,
            expectedTitle: String,
            expectedYear: String = ""
        ): Pair<String, String>? {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("[")) return null
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
            val targetYear = Regex("""(19|20)\d{2}""").find(expectedYear)?.value.orEmpty()
            var bestScore = -1
            var bestMatch: Pair<String, String>? = null
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val show = entry.optJSONObject("show") ?: continue
                val id = show.optInt("id", -1)
                val name = show.optString("name").trim()
                if (id <= 0 || name.isBlank()) continue
                val premiered = show.optString("premiered")
                val score = scoreTitleMatch(expectedTitle, name, targetYear, premiered)
                if (score > bestScore) {
                    bestScore = score
                    bestMatch = id.toString() to name
                }
            }
            return if (bestScore >= 40) bestMatch else null
        }

        internal fun parseTvMazeEpisodes(
            rawJson: String,
            showId: String
        ): List<ExtractedEpisode> {
            val trimmed = rawJson.trim()
            if (!trimmed.startsWith("[")) return emptyList()
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = ArrayList<ExtractedEpisode>(arr.length())
            val seen = HashSet<Pair<Int, Int>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val season = obj.optInt("season", 0)
                val epNum = obj.optInt("number", 0)
                if (season <= 0 || epNum <= 0) continue
                if (!seen.add(season to epNum)) continue
                val name = obj.optString("name").trim().ifBlank { "Episodio $epNum" }
                out.add(
                    ExtractedEpisode(
                        seasonNumber = season,
                        episodeNumber = epNum,
                        title = name,
                        detailUrl = buildGuideEpisodeUrl("tvmaze", showId, season, epNum),
                        directStreamUrl = ""
                    )
                )
            }
            return out.sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
        }

        private fun scoreTitleMatch(
            expectedTitle: String,
            candidateTitle: String,
            expectedYear: String,
            candidateYearInfo: String
        ): Int {
            val normExpected = normalizeComparable(expectedTitle)
            val normCandidate = normalizeComparable(candidateTitle)
            if (normExpected.isBlank() || normCandidate.isBlank()) return 0
            var score = when {
                normExpected == normCandidate -> 100
                normCandidate.startsWith(normExpected) || normExpected.startsWith(normCandidate) -> 80
                else -> {
                    val expTokens = normExpected.split(" ").filter { it.length >= 2 }.toSet()
                    val candTokens = normCandidate.split(" ").filter { it.length >= 2 }.toSet()
                    if (expTokens.isEmpty() || candTokens.isEmpty()) 0
                    else {
                        val overlap = expTokens.intersect(candTokens).size
                        ((overlap * 75) / maxOf(expTokens.size, candTokens.size))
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
