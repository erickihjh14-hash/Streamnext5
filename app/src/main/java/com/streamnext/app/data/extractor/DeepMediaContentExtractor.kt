package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.ExtractedStream
import org.jsoup.Jsoup

/**
 * Extracción profunda para hosts/populares que el extractor literal (.m3u8/.mp4 en texto)
 * no cubría: Vimeo (playerConfig), Google Drive (preview -> descarga directa),
 * Telegram (og:video), YouTube (normalización a embed web reproducible) y metas
 * sociales genéricas (og:video / twitter:player:stream) de cualquier otro sitio.
 *
 * Solo parsea HTML/JSON ya descargado: no hace red. La descarga (página del player de
 * Vimeo, preview de Drive) la hace [VideoStreamExtractor] con su fetcher habitual.
 */
object DeepMediaContentExtractor {

    private val VIMEO_ID_REGEX = Regex(
        """(?:vimeo\.com/(?:video/|manage/videos/|)?|player\.vimeo\.com/video/)(\d{6,12})"""
    )
    private val DRIVE_FILE_ID_REGEX = Regex(
        """(?:drive\.google\.com/file/d/|drive\.google\.com/document/d/|docs\.google\.com/(?:document|file)/d/)([\w-]{20,})"""
    )
    private val DRIVE_OPEN_ID_REGEX = Regex("""(?:[?&](?:id|fileId)=)([\w-]{20,})""")
    private val YOUTUBE_ID_REGEX = Regex(
        """(?:youtube\.com/(?:watch\?v=|embed/|shorts/|live/|v/)|youtu\.be/|youtube-nocookie\.com/embed/)([\w-]{11})"""
    )
    private val MEDIA_URL_IN_JSON_REGEX = Regex(
        """"url"\s*:\s*"(https?://[^"\s\\]+\.(?:m3u8|mp4|webm|mpd|mov)(?:\?[^"\s\\]*)?)"""",
        RegexOption.IGNORE_CASE
    )
    private val QUALITY_NEARBY_REGEX = Regex(""""(?:quality|height)"\s*:\s*"?(\d{3,4})p?"""", RegexOption.IGNORE_CASE)
    private val DRIVE_USERCONTENT_REGEX = Regex(
        """https?://(?:drive\.)?usercontent\.google\.com/download\?[^\s"'\\<>]+"""
    )
    private val DRIVE_DOWNLOAD_URL_REGEX = Regex(""""downloadUrl"\s*:\s*"(https?://[^"\s\\]+)"""")
    private val TELEGRAM_VIDEO_REGEX = Regex(
        """https?://[^\s"'\\<>]+\.mp4(?:\?[^\s"'\\<>]*)?""", RegexOption.IGNORE_CASE
    )

    fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()

    fun extractVimeoId(url: String): String? = VIMEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1)

    fun extractDriveFileId(url: String): String? =
        DRIVE_FILE_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
            ?: DRIVE_OPEN_ID_REGEX.find(url)?.groupValues?.getOrNull(1)

    fun extractYouTubeId(url: String): String? = YOUTUBE_ID_REGEX.find(url)?.groupValues?.getOrNull(1)

    fun isVimeoUrl(url: String): Boolean = hostOf(url).contains("vimeo.com")

    fun isDriveUrl(url: String): Boolean = hostOf(url).contains("drive.google.com") ||
        hostOf(url).contains("docs.google.com")

    fun isTelegramUrl(url: String): Boolean = hostOf(url) == "t.me" || hostOf(url).endsWith(".telegram.org")

    fun isYouTubeUrl(url: String): Boolean {
        val h = hostOf(url)
        return h.contains("youtube.com") || h == "youtu.be" || h.contains("youtube-nocookie.com")
    }

    private fun acceptable(url: String, pageUrl: String): Boolean =
        url.startsWith("http", ignoreCase = true) &&
            !VideoStreamExtractor.isAdOrTrackerUrl(url) &&
            !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(url) &&
            !VideoStreamExtractor.isLikelyWebPageNotEmbed(url, pageUrl)

    private fun stream(label: String, url: String, pageUrl: String, direct: Boolean): ExtractedStream {
        val origin = MediaUrlSanitizer.extractOriginSafely(pageUrl).ifBlank { pageUrl }
        return ExtractedStream(
            label = label,
            url = url,
            isDirectMedia = direct,
            refererUrl = pageUrl,
            originUrl = origin,
            userAgent = DefaultWebPageFetcher.DESKTOP_UA
        )
    }

    /**
     * Parsea `window.playerConfig` de player.vimeo.com: manifiesto HLS (files.hls)
     * y MP4 progresivos por calidad. Devuelve directos, HLS primero.
     */
    fun extractVimeoStreams(html: String, pageUrl: String, labelPrefix: String = ""): List<ExtractedStream> {
        if (html.isBlank()) return emptyList()
        val unescaped = VideoStreamExtractor.unescapeMediaPayload(html)
        val out = linkedMapOf<String, ExtractedStream>()
        MEDIA_URL_IN_JSON_REGEX.findAll(unescaped).forEach { match ->
            val rawUrl = VideoStreamExtractor.cleanMediaUrl(match.groupValues[1], pageUrl)
            // En playerConfig conviven CDN de Vimeo (bitrates/vimeo.com) y thumbs: solo media.
            if (!acceptable(rawUrl, pageUrl)) return@forEach
            if (!VideoStreamExtractor.isDirectVideoUrl(rawUrl)) return@forEach
            val window = unescaped.substring((match.range.first - 260).coerceAtLeast(0), match.range.first)
            val quality = QUALITY_NEARBY_REGEX.findAll(window).lastOrNull()?.groupValues?.getOrNull(1)
            val qualityTag = quality?.let { "${it}p · " }.orEmpty()
            val isHls = VideoStreamExtractor.inferMimeType(rawUrl) == "application/x-mpegURL"
            out.putIfAbsent(
                rawUrl,
                stream(
                    label = "Vimeo ${qualityTag}${if (isHls) "HLS" else "MP4"}${suffix(labelPrefix)}",
                    url = rawUrl,
                    pageUrl = "https://player.vimeo.com/",
                    direct = true
                )
            )
        }
        return out.values.sortedByDescending { VideoStreamExtractor.streamPriorityScore(it.url, true) }
    }

    /**
     * Candidatos directos de un archivo de Google Drive: URLs usercontent ya firmadas
     * encontradas en la página preview + endpoint público uc?export=download.
     */
    fun extractDriveStreams(previewHtml: String, pageUrl: String, labelPrefix: String = ""): List<ExtractedStream> {
        val fileId = extractDriveFileId(pageUrl) ?: return emptyList()
        val out = linkedMapOf<String, ExtractedStream>()
        val unescaped = VideoStreamExtractor.unescapeMediaPayload(previewHtml)
        (DRIVE_USERCONTENT_REGEX.findAll(unescaped).map { it.value } +
            DRIVE_DOWNLOAD_URL_REGEX.findAll(unescaped).map { it.groupValues[1] }).forEach { raw ->
            val clean = VideoStreamExtractor.cleanMediaUrl(raw.replace("\\u003d", "=").replace("&amp;", "&"), pageUrl)
            if (clean.startsWith("http", ignoreCase = true) &&
                !VideoStreamExtractor.isAdOrTrackerUrl(clean) &&
                out.containsKey(clean).not()
            ) {
                out[clean] = stream(
                    label = "Google Drive${suffix(labelPrefix)}",
                    url = clean, pageUrl = pageUrl, direct = true
                )
            }
        }
        // Respaldo público (archivos compartidos como "cualquiera con el enlace").
        val ucUrl = "https://drive.google.com/uc?export=download&id=$fileId"
        if (!out.containsKey(ucUrl)) {
            out[ucUrl] = stream(
                label = "Google Drive (directo)${suffix(labelPrefix)}",
                url = ucUrl, pageUrl = pageUrl, direct = true
            )
        }
        return out.values.toList()
    }

    /** og:video / twitter:player:stream / <video><source> de posts públicos de Telegram. */
    fun extractTelegramStreams(html: String, pageUrl: String, labelPrefix: String = ""): List<ExtractedStream> {
        val fromMetas = extractSocialMetaStreams(html, pageUrl, labelPrefix)
        if (fromMetas.any { it.isDirectMedia }) return fromMetas
        val unescaped = VideoStreamExtractor.unescapeMediaPayload(html)
        val out = linkedMapOf<String, ExtractedStream>()
        fromMetas.forEach { out[it.url] = it }
        TELEGRAM_VIDEO_REGEX.findAll(unescaped).forEach { match ->
            val clean = VideoStreamExtractor.cleanMediaUrl(match.value, pageUrl)
            if (acceptable(clean, pageUrl)) {
                out.putIfAbsent(
                    clean,
                    stream("Telegram${suffix(labelPrefix)}", clean, pageUrl, direct = true)
                )
            }
        }
        return out.values.toList()
    }

    /** Normaliza cualquier URL de YouTube al embed nocookie (reproducible vía WebView). */
    fun extractYouTubeStream(pageUrl: String, labelPrefix: String = ""): ExtractedStream? {
        val id = extractYouTubeId(pageUrl) ?: return null
        return stream(
            label = "YouTube (web)${suffix(labelPrefix)}",
            url = "https://www.youtube-nocookie.com/embed/$id?rel=0",
            pageUrl = pageUrl,
            direct = false
        )
    }

    /**
     * Metas sociales genéricas de cualquier sitio: og:video(:secure_url),
     * twitter:player:stream (directo si es media) y twitter:player (embed web).
     */
    fun extractSocialMetaStreams(html: String, pageUrl: String, labelPrefix: String = ""): List<ExtractedStream> {
        if (html.isBlank()) return emptyList()
        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull() ?: return emptyList()
        val out = linkedMapOf<String, ExtractedStream>()

        fun register(rawContent: String, forceEmbedPage: Boolean) {
            val clean = VideoStreamExtractor.cleanMediaUrl(rawContent, pageUrl)
            if (clean.isBlank() || !acceptable(clean, pageUrl)) return
            val direct = !forceEmbedPage && VideoStreamExtractor.isDirectVideoUrl(clean)
            out.putIfAbsent(
                clean,
                stream(
                    label = VideoStreamExtractor.streamLabelForUrl(
                        clean,
                        if (direct) "Directo${suffix(labelPrefix)}" else "${hostOf(clean)}${suffix(labelPrefix)}"
                    ),
                    url = clean, pageUrl = pageUrl, direct = direct
                )
            )
        }

        doc.select(
            "meta[property='og:video'], meta[property='og:video:url'], " +
                "meta[property='og:video:secure_url'], meta[name='twitter:player:stream'], " +
                "meta[property='twitter:player:stream']"
        ).forEach { register(it.attr("content"), forceEmbedPage = false) }

        // <video>/<source> directos declarados en la página (Telegram y sitios ligeros).
        doc.select("video[src], video source[src]").forEach { el ->
            register(el.attr("src"), forceEmbedPage = false)
        }
        return out.values.toList()
    }

    /**
     * Punto de entrada único: según el host/id de la URL y el HTML ya descargado,
     * devuelve todo lo extraíble por esta vía profunda. No hace red.
     */
    fun extractDeepStreams(
        html: String,
        pageUrl: String,
        labelPrefix: String = ""
    ): List<ExtractedStream> {
        val out = linkedMapOf<String, ExtractedStream>()
        fun addAll(streams: List<ExtractedStream>) = streams.forEach { out.putIfAbsent(it.url, it) }

        when {
            isVimeoUrl(pageUrl) -> addAll(extractVimeoStreams(html, pageUrl, labelPrefix))
            isDriveUrl(pageUrl) -> addAll(extractDriveStreams(html, pageUrl, labelPrefix))
            isTelegramUrl(pageUrl) -> addAll(extractTelegramStreams(html, pageUrl, labelPrefix))
            isYouTubeUrl(pageUrl) -> extractYouTubeStream(pageUrl, labelPrefix)?.let { out.putIfAbsent(it.url, it) }
            else -> addAll(extractSocialMetaStreams(html, pageUrl, labelPrefix))
        }
        return out.values.toList()
    }

    private fun suffix(labelPrefix: String): String =
        labelPrefix.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
}
