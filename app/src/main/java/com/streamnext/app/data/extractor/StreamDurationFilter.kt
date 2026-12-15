package com.streamnext.app.data.extractor

/**
 * Filtro estricto de duración para mejorar la búsqueda y reproducción de streaming:
 * - Descarta trailers, promos, clips cortos, Shorts/Reels y videos menores a 5 minutos (300 s)
 *   en resultados de búsqueda, metadatos y listas HLS VOD.
 * - En el reproductor nativo, si un servidor devuelve un video finito menor a 4.5–5 minutos
 *   (270 s) y existen otros servidores de respaldo, permite descartarlo y avanzar al video completo.
 */
object StreamDurationFilter {

    /** Duración mínima (en segundos) para aceptar un resultado de película/serie/anime en búsqueda. */
    const val MIN_FULL_STREAM_DURATION_SECONDS = 300 // 5 minutos

    /** Duración mínima (en milisegundos) en tiempo de reproducción para considerar un stream completo. */
    const val MIN_PLAYABLE_STREAM_DURATION_MS = 270_000L // 4 min 30 s

    private val isoDurationRegex = Regex(
        """\bPT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?\b""",
        RegexOption.IGNORE_CASE
    )
    private val hmsClockRegex = Regex("""(?<!\d)(\d{1,2}):([0-5]\d):([0-5]\d)(?!\d)""")
    private val msClockRegex = Regex("""(?<!\d)(\d{1,3}):([0-5]\d)(?!\d)""")
    private val hoursMinutesTextRegex = Regex(
        """(?<![A-Za-z\d])(\d{1,2})\s*(?:h|hr|hrs|hora|horas)\s*(?:(\d{1,2})\s*(?:m|min|mins|minuto|minutos)?)?\b""",
        RegexOption.IGNORE_CASE
    )
    private val minutesTextRegex = Regex(
        """(?<![A-Za-z\d])(\d{1,3})\s*(?:min|mins|minuto|minutos|m\b)(?:\s*(\d{1,2})\s*(?:s|seg|segs|sec|secs|segundo|segundos))?""",
        RegexOption.IGNORE_CASE
    )
    private val secondsOnlyRegex = Regex(
        """(?<![A-Za-z\d])(\d{1,3})\s*(seg|segs|sec|secs|segundo|segundos|second|seconds)\b""",
        RegexOption.IGNORE_CASE
    )
    private val extInfRegex = Regex("""#EXTINF:\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE)

    private val shortPlatformOrClipUrlMarkers = listOf(
        "/shorts/", "youtube.com/shorts", "youtu.be/shorts",
        "tiktok.com/", "instagram.com/reel", "/reels/",
        "/trailer", "trailer.", "/teaser", "teaser.",
        "/preview", "preview.", "/promo", "/clip/", "/clips/",
        "bumper", "preroll", "pre-roll", "/intro.mp4", "intro_",
        "/sample.", "/samples/", "sample.mp4", "sample.m3u8",
        "test_video", "test-video", "video_prueba", "video-prueba",
        "/prueba/", "prueba.mp4", "prueba.m3u8", "test.mp4", "test.m3u8",
        "dummy.mp4", "placeholder.mp4"
    )

    private val shortClipTitleMarkers = listOf(
        "trailer oficial", "official trailer", "tráiler oficial",
        "teaser trailer", "avance oficial", "sneak peek",
        "resumen en ", "en 3 minutos", "en 4 minutos", "en 2 minutos",
        "en 1 minuto", "corto de ", "clip oficial", "escena eliminada",
        "detrás de cámaras", "behind the scenes", "making of",
        "promo oficial", "tv spot", "spot oficial", "#shorts", "shorts",
        "video de prueba", "videos de prueba", "archivo de prueba", "stream de prueba",
        "capítulo de prueba", "capitulo de prueba", "episodio de prueba", "prueba técnica",
        "prueba tecnica", "test video", "test stream", "sample video", "demo video",
        "demo reel", "placeholder video", "dummy video", "solo muestra",
        "muestra gratis", "vista previa"
    )

    private val testOrSamplePhraseRegex = Regex(
        """(?:\(\s*(?:test|prueba|sample|demo)\s*\)|\[\s*(?:test|prueba|sample|demo)\s*\]|\b(?:video\s+de\s+prueba|videos\s+de\s+prueba|video[-_\s]+prueba|stream\s+de\s+prueba|archivo\s+de\s+prueba|episodio\s+de\s+prueba|cap[ií]tulo\s+de\s+prueba|enlace\s+de\s+prueba|servidor\s+de\s+prueba|prueba\s+t[eé]cnica|test\s+video|video\s+test|test\s+stream|stream\s+test|sample\s+video|video\s+sample|sample\s+clip|demo\s+video|demo\s+reel|dummy\s+video|placeholder\s+video|screen\s+test|solo\s+muestra|muestra\s+gratis|vista\s+previa)\b)""",
        RegexOption.IGNORE_CASE
    )

    private val exactStandaloneTestTitles = setOf(
        "prueba", "test", "sample", "video de prueba", "test video", "sample video", "demo video"
    )

    fun isTestOrSampleMedia(title: String, snippet: String = "", url: String = ""): Boolean {
        val lowerTitle = title.trim().lowercase()
        val lowerSnippet = snippet.trim().lowercase()
        if (lowerTitle in exactStandaloneTestTitles || lowerSnippet == "sample") {
            return true
        }
        val lowerUrl = url.trim().lowercase()
        val urlPath = lowerUrl.substringBefore('?').substringBefore('#')
        val testUrlHit = listOf(
            "/sample.", "/samples/", "sample.mp4", "sample.m3u8",
            "test_video", "test-video", "video_prueba", "video-prueba",
            "/video-de-prueba", "video-de-prueba", "video_de_prueba",
            "/prueba/", "prueba.mp4", "prueba.m3u8", "_prueba.mp4", "-prueba.mp4",
            "test.mp4", "test.m3u8", "dummy.mp4", "placeholder.mp4"
        ).any { urlPath.contains(it) || lowerUrl.contains(it) }
        if (testUrlHit) return true
        val combined = "$title $snippet"
        return testOrSamplePhraseRegex.containsMatchIn(combined)
    }

    fun isNonFeatureOrTestOrTrailer(title: String, snippet: String = "", url: String = ""): Boolean {
        if (isTestOrSampleMedia(title, snippet, url)) return true
        val lowerUrl = url.trim().lowercase()
        if (shortPlatformOrClipUrlMarkers.any { lowerUrl.contains(it) }) return true
        val lowerText = "$title $snippet".lowercase()
        if (shortClipTitleMarkers.any { lowerText.contains(it) }) return true
        val parsedSec = parseDurationSeconds("$title $snippet")
        return parsedSec != null && parsedSec in 1 until MIN_FULL_STREAM_DURATION_SECONDS
    }

    /**
     * Extrae la duración en segundos a partir de cadenas de texto, metadatos HTML,
     * duración ISO-8601 (`PT4M12S`), reloj (`03:45`, `1:42:10`) o etiquetas (`4 min`, `1h 35m`).
     * Devuelve `null` si no se encuentra un indicador confiable de duración.
     */
    fun parseDurationSeconds(text: String): Int? {
        if (text.isBlank()) return null

        // 1. ISO-8601 duration (e.g., PT3M45S, PT1H48M)
        isoDurationRegex.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val sec = m.groupValues[3].toIntOrNull() ?: 0
            val total = h * 3600 + min * 60 + sec
            if (total > 0) return total
        }

        // 2. HH:MM:SS clock format (e.g., 01:45:20 or 0:04:12)
        hmsClockRegex.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val sec = m.groupValues[3].toIntOrNull() ?: 0
            if (h <= 12) {
                val total = h * 3600 + min * 60 + sec
                if (total > 0) return total
            }
        }

        // 3. Explicit hours + optional minutes (e.g., "1h 45m", "2 horas 10 min")
        hoursMinutesTextRegex.find(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            if (h in 1..12 && min in 0..59) {
                return h * 3600 + min * 60
            }
        }

        // 4. Explicit minutes text (e.g., "4 min", "3 minutos", "118 mins")
        minutesTextRegex.find(text)?.let { m ->
            val min = m.groupValues[1].toIntOrNull() ?: 0
            val sec = m.groupValues[2].toIntOrNull() ?: 0
            if (min in 1..480 && sec in 0..59) {
                // Avoid matching things like "24m views" or "10m downloads"
                val suffixAfter = text.substring(m.range.last + 1).trimStart().lowercase()
                val isCountSuffix = suffixAfter.startsWith("views") ||
                    suffixAfter.startsWith("vistas") ||
                    suffixAfter.startsWith("visualiz")
                if (!isCountSuffix) {
                    return min * 60 + sec
                }
            }
        }

        // 5. MM:SS clock format (e.g., "03:42", "4:15", "45:00") — avoid aspect ratios like 16:9 or 4:3
        msClockRegex.findAll(text).forEach { m ->
            val min = m.groupValues[1].toIntOrNull() ?: return@forEach
            val sec = m.groupValues[2].toIntOrNull() ?: return@forEach
            // Skip known aspect ratios like 16:09 or 21:09 if preceded by "aspect" / "ratio"
            val before = text.substring(0, m.range.first).takeLast(12).lowercase()
            if (before.contains("ratio") || before.contains("aspect")) return@forEach
            if (min in 0..300 && sec in 0..59) {
                val total = min * 60 + sec
                if (total > 0) return total
            }
        }

        // 6. Seconds-only duration (e.g., "180 seg", "95 seconds")
        secondsOnlyRegex.find(text)?.let { m ->
            val sec = m.groupValues[1].toIntOrNull() ?: 0
            val unit = m.groupValues[2].lowercase()
            val isInvalidOrdinal = (unit == "segundo" || unit == "second") && sec != 1
            if (!isInvalidOrdinal && sec in 1..600) return sec
        }

        return null
    }

    /**
     * Formatea una duración en segundos en etiqueta legible (`1h 48m`, `44 min`, `3:45`).
     */
    fun formatDurationLabel(durationSeconds: Int?): String {
        if (durationSeconds == null || durationSeconds <= 0) return ""
        val hours = durationSeconds / 3600
        val minutes = (durationSeconds % 3600) / 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes} min"
            else -> "${durationSeconds}s"
        }
    }

    /**
     * Determina si un candidato de búsqueda o página web corresponde a un video corto (< 5 min),
     * trailer, promo, clip, prueba técnica o Short y debe descartarse para mejorar la búsqueda de streaming.
     */
    fun isTooShortForFullStreaming(
        title: String,
        snippet: String = "",
        url: String = "",
        explicitDurationSec: Int? = null,
        minDurationSec: Int = MIN_FULL_STREAM_DURATION_SECONDS
    ): Boolean {
        if (explicitDurationSec != null && explicitDurationSec in 1 until minDurationSec) {
            return true
        }
        if (isTestOrSampleMedia(title, snippet, url)) {
            return true
        }
        val lowerUrl = url.trim().lowercase()
        if (shortPlatformOrClipUrlMarkers.any { lowerUrl.contains(it) }) {
            return true
        }
        val combinedText = "$title $snippet".trim()
        val lowerText = combinedText.lowercase()
        if (shortClipTitleMarkers.any { lowerText.contains(it) }) {
            return true
        }
        val parsedSec = parseDurationSeconds(combinedText)
        if (parsedSec != null && parsedSec in 1 until minDurationSec) {
            return true
        }
        return false
    }

    /**
     * Suma las etiquetas `#EXTINF:` de un manifiesto HLS VOD (.m3u8) para estimar su duración real.
     * Devuelve `null` para Master Playlists (`#EXT-X-STREAM-INF`) o canales en vivo sin `#EXT-X-ENDLIST`.
     */
    fun estimateHlsVodDurationSeconds(m3u8Content: String): Float? {
        if (m3u8Content.isBlank()) return null
        if (m3u8Content.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            return null // Master playlist (multi-variant), not a media segment list
        }
        val isVod = m3u8Content.contains("#EXT-X-ENDLIST", ignoreCase = true) ||
            m3u8Content.contains("#EXT-X-PLAYLIST-TYPE:VOD", ignoreCase = true)
        if (!isVod) {
            return null // Live sliding-window stream
        }
        var total = 0f
        var count = 0
        extInfRegex.findAll(m3u8Content).forEach { match ->
            val seg = match.groupValues[1].toFloatOrNull()
            if (seg != null && seg > 0f) {
                total += seg
                count++
            }
        }
        return if (count > 0) total else null
    }

    /**
     * Devuelve `true` cuando un manifiesto HLS VOD tiene una duración total real menor a 5 minutos
     * (por ejemplo trailers, bumpers o intros publicitarios).
     */
    fun isTooShortVodHls(
        m3u8Content: String,
        minDurationSec: Int = MIN_FULL_STREAM_DURATION_SECONDS
    ): Boolean {
        val total = estimateHlsVodDurationSeconds(m3u8Content) ?: return false
        return total > 0f && total < minDurationSec.toFloat()
    }

    /**
     * Valida la duración reportada por ExoPlayer al estar listo (`STATE_READY`).
     * Devuelve `true` si el video finito dura menos de 4.5 minutos (descartable cuando hay servidores de respaldo).
     */
    fun isRuntimeDurationTooShort(durationMs: Long): Boolean {
        return durationMs in 1L until MIN_PLAYABLE_STREAM_DURATION_MS
    }
}
