package com.streamnext.app.data.ai

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.CompletenessStatus
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.MediaVerificationInfo
import com.streamnext.app.data.model.QualityTier

object MediaVerificationEvaluator {

    private val UHD_4K_REGEX = Regex("""\b(?:2160p|4k|uhd)\b""", RegexOption.IGNORE_CASE)
    private val FHD_1080_REGEX = Regex("""\b(?:1080p|1080i|full\s*hd|fhd)\b""", RegexOption.IGNORE_CASE)
    private val HD_720_REGEX = Regex("""\b720p\b""", RegexOption.IGNORE_CASE)
    private val SD_480_REGEX = Regex("""\b(?:480p|360p|dvdrip|sd)\b""", RegexOption.IGNORE_CASE)
    private val CAM_REGEX = Regex("""\b(?:hdcam|cam|telesync|hd-?ts|ts|screener|scr)\b""", RegexOption.IGNORE_CASE)
    private val WEB_HD_REGEX = Regex("""\b(?:hd|web-?dl|webrip|bluray|bdrip|hdrip|hdtv)\b""", RegexOption.IGNORE_CASE)
    private val TRAILER_ONLY_REGEX = Regex(
        """\b(?:tr[aá]iler|teaser|pr[oó]ximamente|coming\s*soon|avance|sneak\s*peek|workprint|sample\s+video|sample\s+clip|demo\s+video|video\s+de\s+prueba)\b""",
        RegexOption.IGNORE_CASE
    )
    private val YEAR_EXTRACT_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")

    fun initialHintVerification(item: CatalogMediaItem): MediaVerificationInfo {
        val (tier, tags) = detectQualityFromTexts(
            texts = listOf(item.qualityHint, item.title, item.synopsis.take(120)),
            streamCount = if (item.directStreamUrl.isNotBlank()) 1 else 0,
            directStreamCount = if (item.directStreamUrl.isNotBlank()) 1 else 0
        )
        val label = buildQualityLabel(tier, hasDirect = item.directStreamUrl.isNotBlank())
        return MediaVerificationInfo(
            detailUrl = item.detailUrl,
            completeness = CompletenessStatus.UNVERIFIED,
            completenessDetail = "",
            qualityTier = tier,
            qualityLabel = label,
            availableQualities = tags
        )
    }

    fun evaluateLocal(
        item: CatalogMediaItem,
        detail: ExtractedMediaDetail?,
        expectedMediaType: MediaType? = null,
        expectedSeasons: Int? = null,
        expectedEpisodes: Int? = null,
        userQuery: String = ""
    ): MediaVerificationInfo {
        if (detail == null) {
            return initialHintVerification(item).copy(
                completeness = CompletenessStatus.UNVERIFIED,
                completenessDetail = "Sin acceso al detalle"
            )
        }

        val streams = detail.streams
        val playableEpisodes = detail.episodes.filter { ep ->
            ep.detailUrl.startsWith("http", ignoreCase = true) ||
                ep.directStreamUrl.startsWith("http", ignoreCase = true)
        }
        val episodes = playableEpisodes.ifEmpty { detail.episodes }
        val directCount = streams.count { it.isDirectMedia }
        val seasonGroups = episodes.groupBy { it.seasonNumber.coerceAtLeast(1) }
        val seasonCount = seasonGroups.size
        val episodeCount = playableEpisodes.size
        val gapCount = countEpisodeGaps(episodes)

        val qualityTexts = buildList {
            addAll(detail.detectedQualityTags)
            add(item.qualityHint)
            add(detail.item.title)
            add(item.title)
            streams.forEach { s ->
                add(s.label)
                add(s.url)
            }
            add(detail.fullSynopsis.take(200))
        }
        val (qualityTier, availableQualities) = detectQualityFromTexts(
            texts = qualityTexts,
            streamCount = streams.size,
            directStreamCount = directCount
        )
        val qualityLabel = buildQualityLabel(qualityTier, hasDirect = directCount > 0)

        val resolvedTitle = detail.item.title.ifBlank { item.title }
        val resolvedUrl = detail.item.detailUrl.ifBlank { item.detailUrl }
        val synopsisWindow = detail.fullSynopsis.take(500)
        val combinedText = "$resolvedTitle $synopsisWindow"
        val isExplicitNonFeatureOrTest =
            com.streamnext.app.data.extractor.WebCatalogExtractor.isTrailerOrPromoMedia(
                title = resolvedTitle,
                url = resolvedUrl,
                snippet = synopsisWindow
            ) || (
                streams.isNotEmpty() &&
                    streams.all { s ->
                        val sl = "${s.label} ${s.url}".lowercase()
                        TRAILER_ONLY_REGEX.containsMatchIn(sl) ||
                            com.streamnext.app.data.extractor.StreamDurationFilter.isNonFeatureOrTestOrTrailer(
                                title = s.label,
                                url = s.url
                            ) ||
                            sl.contains("youtube.com/embed") ||
                            sl.contains("youtu.be/")
                    } &&
                    playableEpisodes.isEmpty()
                )

        val mismatchReason = if (isExplicitNonFeatureOrTest) {
            "Tráiler, video de prueba o muestra (no completa)"
        } else {
            null
        }

        val looksTrailerOnly = isExplicitNonFeatureOrTest ||
            (streams.isEmpty() && playableEpisodes.isEmpty() && TRAILER_ONLY_REGEX.containsMatchIn(combinedText))
        val isSeries = detail.item.mediaType == MediaType.SERIES ||
            episodes.isNotEmpty() ||
            expectedMediaType == MediaType.SERIES

        val (completeness, completenessDetail) = when {
            mismatchReason != null -> {
                CompletenessStatus.INCOMPLETE to mismatchReason
            }
            isSeries -> evaluateSeriesCompleteness(
                seasonCount = seasonCount,
                episodeCount = episodeCount,
                gapCount = gapCount,
                streamCount = streams.size,
                looksTrailerOnly = looksTrailerOnly,
                expectedSeasons = expectedSeasons,
                expectedEpisodes = expectedEpisodes
            )
            streams.isNotEmpty() -> {
                val base = if (qualityTier == QualityTier.CAM_LOW) "Completa (CAM)" else "Película completa"
                val sourcePart = if (directCount > 0) {
                    "$directCount directa${if (directCount == 1) "" else "s"}"
                } else {
                    "${streams.size} servidor${if (streams.size == 1) "" else "es"}"
                }
                CompletenessStatus.COMPLETE to "$base · $sourcePart"
            }
            looksTrailerOnly -> CompletenessStatus.INCOMPLETE to "Solo tráiler / prueba / Próximamente"
            else -> CompletenessStatus.NO_STREAMS to "Sin enlaces reproducibles"
        }

        return MediaVerificationInfo(
            detailUrl = item.detailUrl,
            completeness = completeness,
            completenessDetail = completenessDetail,
            qualityTier = qualityTier,
            qualityLabel = qualityLabel,
            availableQualities = availableQualities,
            streamCount = streams.size,
            directStreamCount = directCount,
            seasonCount = seasonCount,
            episodeCount = episodeCount,
            episodeGapCount = gapCount,
            isMatchConfirmed = mismatchReason == null
        )
    }

    private fun evaluateSeriesCompleteness(
        seasonCount: Int,
        episodeCount: Int,
        gapCount: Int,
        streamCount: Int,
        looksTrailerOnly: Boolean,
        expectedSeasons: Int?,
        expectedEpisodes: Int?
    ): Pair<CompletenessStatus, String> {
        if (looksTrailerOnly) return CompletenessStatus.INCOMPLETE to "Solo tráiler / prueba / Próximamente"
        if (episodeCount == 0) {
            return when {
                streamCount > 0 -> CompletenessStatus.INCOMPLETE to "Sin lista de episodios"
                else -> CompletenessStatus.NO_STREAMS to "Sin episodios activos"
            }
        }
        val missingSeasons = expectedSeasons != null && expectedSeasons > 1 && seasonCount < expectedSeasons
        val missingManyEpisodes = expectedEpisodes != null && expectedEpisodes > 2 && episodeCount + 2 < expectedEpisodes
        val singleEpisodeIncomplete = episodeCount == 1 && (expectedEpisodes == null || expectedEpisodes > 1)
        return if (gapCount > 0 || missingSeasons || missingManyEpisodes || singleEpisodeIncomplete) {
            val detail = buildString {
                append("Incompleta · ${seasonCount}T · $episodeCount ep${if (episodeCount == 1) "" else "s"}")
                if (expectedSeasons != null && missingSeasons) {
                    append(" (de $expectedSeasons T)")
                } else if (gapCount > 0) {
                    append(" (-$gapCount faltante${if (gapCount == 1) "" else "s"})")
                }
            }
            CompletenessStatus.INCOMPLETE to detail
        } else {
            CompletenessStatus.COMPLETE to "Completa · ${seasonCount}T · $episodeCount eps"
        }
    }

    fun countEpisodeGaps(episodes: List<ExtractedEpisode>): Int {
        if (episodes.isEmpty()) return 0
        var totalGaps = 0
        val bySeason = episodes.groupBy { it.seasonNumber.coerceAtLeast(1) }
        for ((_, seasonEps) in bySeason) {
            val uniqueNumbers = seasonEps.map { it.episodeNumber }.filter { it > 0 }.toSet()
            if (uniqueNumbers.size < 2) continue
            val maxEp = uniqueNumbers.maxOrNull() ?: continue
            if (maxEp <= 200 && maxEp > uniqueNumbers.size) {
                totalGaps += (maxEp - uniqueNumbers.size)
            }
        }
        return totalGaps
    }

    fun detectQualityFromTexts(
        texts: List<String>,
        streamCount: Int,
        directStreamCount: Int
    ): Pair<QualityTier, List<String>> {
        val foundTags = linkedSetOf<String>()
        var bestTier = QualityTier.UNKNOWN

        fun promote(tier: QualityTier, tag: String) {
            foundTags.add(tag)
            if (tier.rank > bestTier.rank) {
                bestTier = tier
            }
        }

        texts.forEach { raw ->
            if (raw.isBlank()) return@forEach
            if (UHD_4K_REGEX.containsMatchIn(raw)) promote(QualityTier.UHD_4K, "4K")
            if (FHD_1080_REGEX.containsMatchIn(raw)) promote(QualityTier.FHD_1080P, "1080p")
            if (HD_720_REGEX.containsMatchIn(raw)) promote(QualityTier.HD_720P, "720p")
            if (WEB_HD_REGEX.containsMatchIn(raw)) promote(QualityTier.WEB_HD, "HD")
            if (SD_480_REGEX.containsMatchIn(raw)) promote(QualityTier.SD_480P, "480p")
            if (CAM_REGEX.containsMatchIn(raw)) {
                foundTags.add("CAM")
                if (bestTier == QualityTier.UNKNOWN) {
                    bestTier = QualityTier.CAM_LOW
                }
            }
        }

        if (bestTier == QualityTier.UNKNOWN && streamCount > 0) {
            bestTier = QualityTier.WEB_HD
            if (directStreamCount > 0) foundTags.add("HD")
        }

        return bestTier to foundTags.toList()
    }

    private fun buildQualityLabel(tier: QualityTier, hasDirect: Boolean): String {
        if (tier == QualityTier.UNKNOWN) return ""
        return if (hasDirect && tier != QualityTier.CAM_LOW) {
            "${tier.label} · Directo"
        } else {
            tier.label
        }
    }

    fun rankScore(info: MediaVerificationInfo?): Int {
        if (info == null) return 0
        var score = 0
        if (info.isMatchConfirmed) score += 10_000
        score += when (info.completeness) {
            CompletenessStatus.COMPLETE -> 2_000
            CompletenessStatus.CHECKING -> 600
            CompletenessStatus.UNVERIFIED -> 400
            CompletenessStatus.INCOMPLETE -> 200
            CompletenessStatus.NO_STREAMS -> 0
        }
        score += info.qualityTier.rank * 100
        score += minOf(info.directStreamCount, 5) * 15
        score += minOf(info.streamCount, 6) * 5
        return score
    }
}
