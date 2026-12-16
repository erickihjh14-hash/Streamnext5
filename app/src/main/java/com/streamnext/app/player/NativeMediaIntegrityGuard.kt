package com.streamnext.app.player

import androidx.compose.runtime.Immutable
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.StreamDurationFilter
import com.streamnext.app.data.extractor.StreamProbeResult
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.ExtractedSubtitle
import com.streamnext.app.data.model.MediaType
import java.net.URI

/**
 * Clasificación de idioma y subtítulos de un stream para priorizar:
 * 1. Audio en Español (Latino / Castellano / Dual).
 * 2. Idioma Original con Subtítulos en Español (VOSE / pistas .vtt/.srt en español).
 * 3. Neutral / sin etiqueta (se inspeccionan las pistas reales dentro de ExoPlayer).
 * 4. Idioma extranjero sin subtítulos en español (descartable cuando existan opciones en español o VOSE).
 */
enum class StreamLanguageTier(
    val rank: Int,
    val badgeLabel: String
) {
    SPANISH_AUDIO(rank = 3, badgeLabel = "Español"),
    ORIGINAL_WITH_SPANISH_SUBS(rank = 2, badgeLabel = "Original · Sub ES"),
    NEUTRAL_UNKNOWN(rank = 1, badgeLabel = ""),
    FOREIGN_UNSUBTITLED(rank = 0, badgeLabel = "Sin sub ES")
}

@Immutable
data class TrackDescriptor(
    val language: String?,
    val label: String?,
    val isSupported: Boolean = true
)

enum class TrackLanguageDecision(val hudBadge: String) {
    SPANISH_AUDIO_SELECTED("Audio Español"),
    ORIGINAL_AUDIO_WITH_SPANISH_SUBS("Original · Sub Español"),
    FOREIGN_NO_SPANISH_SUBS("Original (buscando ES/Sub)")
}

@Immutable
data class RuntimeIntegrityVerdict(
    val isValid: Boolean,
    val discardReason: String = ""
)

@Immutable
data class StreamFilterOutcome(
    val acceptedStreams: List<ExtractedStream>,
    val discardedReasonsByUrl: Map<String, String>
)

/**
 * Guardián integral del reproductor nativo:
 * - Descarta contenido multimedia dañado, corrupto, truncado o incompleto (antes y durante la reproducción).
 * - Prioriza Español (Latino/Castellano) y, si no está disponible, Idioma Original + Subtítulos en Español.
 * - Extrae pistas de subtítulos (.vtt / .srt) para inyectarlas directamente en ExoPlayer sin salir del reproductor nativo.
 */
object NativeMediaIntegrityGuard {

    /** Tamaño mínimo (64 KB) por debajo del cual un MP4/MKV binario es claramente corrupto o vacío. */
    const val MIN_CORRUPT_DIRECT_BYTES = 64L * 1024L

    /** Duración mínima (90 s) para descartar bumpers de error/anuncios cuando hay otros servidores. */
    const val MIN_CORRUPT_CLIP_DURATION_MS = 90L * 1000L

    /** Duración mínima (90 s) para manifiestos VOD HLS que contienen solo un aviso de error o clip roto. */
    const val MIN_CORRUPT_HLS_DURATION_SECONDS = 90f

    /** Códigos de idioma preferidos para ExoPlayer DefaultTrackSelector (Español primero). */
    val PREFERRED_SPANISH_LANGUAGE_CODES: Array<String> = arrayOf(
        "es-419", "es-MX", "es-US", "es-ES", "es-AR", "es-CO", "es", "spa", "lat"
    )

    private val spanishAudioRegex = Regex(
        """(?<![a-z0-9])(latino|lat|es[-_]?la|es[-_]?mx|es[-_]?419|es[-_]?es|castellano|espa[ñn]ol|esp|spa|audio\s*lat|audio\s*esp|doblado|dub\s*es|dual|multi)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE
    )

    private val spanishSubRegex = Regex(
        """(?<![a-z0-9])(vose|sub[-_.\s]*esp|sub[-_.\s]*espa[ñn]ol|sub[-_.\s]*lat|sub[-_.\s]*latino|subtitulad[oa]|sub[-_.\s]*es|es[-_.\s]*sub|spanish\s*sub|subs?\s*es|subbed\s*es)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE
    )

    private val foreignUnsubtitledRegex = Regex(
        """(?<![a-z0-9])(english|ingl[eé]s|eng|en[-_]?us|en[-_]?gb|eng\s*dub|dub\s*eng|japanese|japon[eé]s|jpn|raw|sin\s*subt[ií]tulos?|no\s*subs?|vostfr|french|fran[cç]ais|vf|italian|italiano|ita|german|deutsch|ger|russian|rus|hindi|portuguese|pt[-_]?br|dublado)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE
    )

    private val trackTagRegex = Regex(
        """<track\b[^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val attrSrcRegex = Regex("""\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val attrLangRegex = Regex("""\bsrclang\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val attrLabelRegex = Regex("""\blabel\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private val jsSubtitleObjectRegex = Regex(
        """\{[^{}]{0,400}(?:file|src|url)\s*:\s*["']([^"']+\.(?:vtt|srt|ass)(?:\?[^"']*)?)["'][^{}]{0,400}\}""",
        RegexOption.IGNORE_CASE
    )
    private val jsLabelValueRegex = Regex("""(?:label|title|name|lang|language)\s*:\s*["']([^"']{1,40})["']""", RegexOption.IGNORE_CASE)
    private val rawSubtitleUrlRegex = Regex(
        """https?://[^\s"'<>\\]+\.(?:vtt|srt)(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE
    )

    fun isSpanishLanguageCodeOrLabel(language: String?, label: String?): Boolean {
        val lang = language.orEmpty().trim().lowercase()
        val lbl = label.orEmpty().trim().lowercase()
        if (lang == "es" || lang == "spa" || lang == "lat" || lang.startsWith("es-") || lang.startsWith("es_")) {
            return true
        }
        return lbl.contains("español") ||
            lbl.contains("espanol") ||
            lbl.contains("latino") ||
            lbl.contains("castellano") ||
            lbl.contains("spanish") ||
            lbl == "es" ||
            lbl == "esp" ||
            lbl == "lat"
    }

    fun isSpanishSubtitle(sub: ExtractedSubtitle): Boolean {
        return isSpanishLanguageCodeOrLabel(sub.language, sub.label) ||
            spanishAudioRegex.containsMatchIn(sub.url) ||
            spanishSubRegex.containsMatchIn(sub.url)
    }

    fun classifyStreamLanguage(stream: ExtractedStream): StreamLanguageTier {
        val combined = "${stream.label} ${stream.url}"
        val hasSpanishSubTrack = stream.subtitleTracks.any { isSpanishSubtitle(it) }
        val hasSubMarker = spanishSubRegex.containsMatchIn(combined)
        val hasSpanishAudioMarker = spanishAudioRegex.containsMatchIn(combined)

        // Note: "Sub Español" / "Sub Latino" matches both sub and spanish tokens -> treat as VOSE unless explicit audio/dub
        val explicitDubOrAudio = combined.contains("audio latino", ignoreCase = true) ||
            combined.contains("audio español", ignoreCase = true) ||
            combined.contains("audio espanol", ignoreCase = true) ||
            combined.contains("doblado", ignoreCase = true) ||
            combined.contains("dual", ignoreCase = true)

        if (hasSubMarker && !explicitDubOrAudio) {
            return StreamLanguageTier.ORIGINAL_WITH_SPANISH_SUBS
        }
        if (hasSpanishAudioMarker) {
            return StreamLanguageTier.SPANISH_AUDIO
        }
        if (hasSpanishSubTrack) {
            return StreamLanguageTier.ORIGINAL_WITH_SPANISH_SUBS
        }
        if (foreignUnsubtitledRegex.containsMatchIn(combined)) {
            return StreamLanguageTier.FOREIGN_UNSUBTITLED
        }
        return StreamLanguageTier.NEUTRAL_UNKNOWN
    }

    /**
     * Bonificación de prioridad para ordenar servidores (sin eliminar opciones reproducibles):
     * Español (+60) > Original + Sub Español (+32) > Neutral (0) > Otros idiomas (-20).
     */
    fun languagePriorityBonus(stream: ExtractedStream): Int = when (classifyStreamLanguage(stream)) {
        StreamLanguageTier.SPANISH_AUDIO -> 60
        StreamLanguageTier.ORIGINAL_WITH_SPANISH_SUBS -> 32
        StreamLanguageTier.NEUTRAL_UNKNOWN -> 0
        StreamLanguageTier.FOREIGN_UNSUBTITLED -> -20
    }

    /**
     * Evalúa únicamente si el resultado de sondeo HTTP/HLS de un stream indica contenido
     * realmente corrupto, caído o no reproducible. Nunca descarta enlaces sanos por respuestas
     * lentas, errores 5xx transitorios ni respuestas parciales Range (206).
     */
    fun detectProbeDamageReason(
        url: String,
        expectDirectMedia: Boolean,
        statusCode: Int,
        contentType: String,
        contentLengthBytes: Long,
        payloadPreview: String,
        mediaType: MediaType = MediaType.MOVIE,
        isPartialRangeResponse: Boolean = false
    ): String? {
        // Solo códigos HTTP terminales confirman un enlace definitivamente muerto.
        // Los 401/403/429/500/502/503/504 suelen ser anti-bot, falta de cookies/Referer o sobrecarga temporal;
        // sus cuerpos HTML de error NO deben descartar un enlace que sí reproduce en ExoPlayer o Proxy Local.
        if (statusCode in setOf(404, 410, 451)) {
            return "Enlace caído (HTTP $statusCode)"
        }
        if (statusCode !in 200..299) {
            return null
        }
        if (!expectDirectMedia) return null

        val ct = contentType.lowercase()
        // BOM al inicio (algunos CDN anteponen U+FEFF al manifiesto): sin
        // quitarlo, "#EXTM3U" no se reconocía y un HLS bueno caía como
        // "manifiesto corrupto" (falso positivo de descarte).
        val previewTrim = payloadPreview.trimStart().trimStart('\uFEFF').trimStart()
        val previewLower = previewTrim.lowercase()
        val lowerUrl = url.lowercase()
        val ctIsManifest = ct.contains("mpegurl") || ct.contains("vnd.apple.mpegurl")

        val isHlsUrl = lowerUrl.contains(".m3u8") ||
            lowerUrl.contains("/m3u8/") ||
            lowerUrl.contains("master.txt") ||
            lowerUrl.contains("chunklist")
        val isDashUrl = lowerUrl.contains(".mpd") || lowerUrl.contains("/dash/")

        val looksLikeHls = previewLower.contains("#extm3u") || previewLower.contains("#ext-x-")
        val looksLikeDash = previewLower.contains("<mpd")
        val looksLikeMp4Binary = payloadPreview.contains("ftyp", ignoreCase = false)

        if (!looksLikeHls && !looksLikeDash && !looksLikeMp4Binary) {
            if (ct.contains("application/json") || previewTrim.startsWith("{") || previewTrim.startsWith("[")) {
                if (previewLower.contains("\"error\"") || previewLower.contains("\"message\"") || ct.contains("application/json")) {
                    return "Respuesta JSON en lugar de video"
                }
            }
            if (ct.startsWith("image/") && !isHlsUrl && !isDashUrl) {
                return "Archivo no reproducible (tipo $ct)"
            }
            if (!ctIsManifest && (ct.contains("text/html") || ct.contains("application/xhtml") ||
                previewLower.startsWith("<!doctype") || previewLower.startsWith("<html"))
            ) {
                return "Página HTML en lugar de video"
            }
            if ((previewLower.startsWith("<?xml") || previewLower.startsWith("<error")) &&
                (previewLower.contains("<error") || previewLower.contains("accessdenied") || previewLower.contains("nosuchkey"))
            ) {
                return "Error XML del servidor en lugar de video"
            }
            if (ct.contains("text/plain") && (
                    previewLower.contains("not found") ||
                        previewLower.contains("file was deleted") ||
                        previewLower.contains("video has been removed") ||
                        previewLower.contains("error 404")
                    )
            ) {
                return "Enlace eliminado o expirado"
            }
        }

        if (isHlsUrl && payloadPreview.isNotBlank() && !looksLikeHls && !ct.startsWith("video/") && !ctIsManifest && !looksLikeMp4Binary) {
            return "Manifiesto HLS corrupto o vacío"
        }
        if (isDashUrl && payloadPreview.isNotBlank() && !looksLikeDash && !ct.startsWith("video/") && !looksLikeMp4Binary) {
            return "Manifiesto DASH corrupto o vacío"
        }

        if (looksLikeHls && !previewLower.contains("#ext-x-stream-inf")) {
            // Solo evaluar duración VOD cuando el manifiesto se leyó completo (#EXT-X-ENDLIST presente y sin truncar)
            val hasCompleteEndlist = previewLower.contains("#ext-x-endlist") && payloadPreview.length < 30_000
            val hasSegments = previewLower.contains("#extinf:") ||
                previewLower.contains("#ext-x-part:") ||
                previewLower.contains("#ext-x-map:")
            if (hasCompleteEndlist && !hasSegments) {
                return "Lista HLS vacía sin segmentos"
            }
            if (hasCompleteEndlist) {
                val estSec = StreamDurationFilter.estimateHlsVodDurationSeconds(payloadPreview)
                if (estSec != null && estSec > 0f && estSec < MIN_CORRUPT_HLS_DURATION_SECONDS) {
                    return "Video corrupto o aviso corto (${estSec.toInt()}s)"
                }
            }
        }

        val isDirectBinaryVideo = !isHlsUrl && !isDashUrl && !looksLikeHls && !looksLikeDash && (
            lowerUrl.substringBefore('?').endsWith(".mp4") ||
                lowerUrl.substringBefore('?').endsWith(".mkv") ||
                lowerUrl.substringBefore('?').endsWith(".webm") ||
                ct.startsWith("video/")
            )
        // Nunca confundir el Content-Length de una petición Range (206) o un HEAD con Content-Length: 0 con un archivo vacío
        val isConfirmedTinyBinary = contentLengthBytes in 1L until MIN_CORRUPT_DIRECT_BYTES ||
            (contentLengthBytes == 0L && payloadPreview.isNotEmpty())
        if (isDirectBinaryVideo && !isPartialRangeResponse && isConfirmedTinyBinary) {
            return "Archivo de video vacío o corrupto (${contentLengthBytes / 1024} KB)"
        }

        return null
    }

    /**
     * Conserva TODAS las opciones de reproducción válidas (incluidos respaldos e idiomas alternativos)
     * y descarta ÚNICAMENTE URLs inválidas, archivos claramente no reproducibles o sondas confirmadas como corruptas/caídas.
     * Ordena priorizando Directo + Español > Directo + Original con Sub ES > Directo > Respaldos.
     */
    fun filterAndPrioritizeNativeStreams(
        streams: List<ExtractedStream>,
        mediaType: MediaType = MediaType.MOVIE,
        probesByUrl: Map<String, StreamProbeResult> = emptyMap(),
        discardedUrls: Set<String> = emptySet(),
        preferDirectOnlyWhenAvailable: Boolean = true
    ): StreamFilterOutcome {
        val discarded = LinkedHashMap<String, String>()
        val candidates = mutableListOf<ExtractedStream>()
        val demotedUrls = mutableSetOf<String>()

        streams.forEach { stream ->
            val cleanUrl = MediaUrlSanitizer.sanitizeMediaUrl(stream.url)
            if (!MediaUrlSanitizer.isValidPlayableUri(cleanUrl)) {
                discarded[stream.url] = "URL multimedia corrupta"
                return@forEach
            }
            if (stream.url in discardedUrls || cleanUrl in discardedUrls) {
                discarded[stream.url] = "Enlace dañado omitido"
                return@forEach
            }
            if (mediaType != MediaType.LIVE && VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(cleanUrl)) {
                discarded[stream.url] = "Recurso no reproducible (imagen/segmento/trailer)"
                return@forEach
            }
            val probe = probesByUrl[stream.url] ?: probesByUrl[cleanUrl]
            if (probe != null && (probe.isHardDead || probe.isDamagedOrIncomplete)) {
                if (probe.statusCode in setOf(404, 410, 451)) {
                    // HTTP terminal: muerte confirmada por el servidor.
                    discarded[stream.url] = probe.damageReason.ifBlank { "Stream corrupto o caído" }
                    return@forEach
                }
                // La sonda puede mentir (anti-hotlink, HEAD, cookies, BOM):
                // un veredicto "dañado" NO elimina contenido reproducible.
                // Se conserva degradado al final; el reproductor lo prueba
                // tras los sanos y antes que quedarse sin nada.
                demotedUrls.add(cleanUrl)
            }
            candidates.add(stream.copy(url = cleanUrl))
        }

        // Deduplicar fusionando subtítulos descubiertos sin borrar nunca servidores alternativos ni otros idiomas
        val deduped = LinkedHashMap<String, ExtractedStream>()
        candidates.forEach { s ->
            val prev = deduped[s.url]
            if (prev == null) {
                deduped[s.url] = s
            } else {
                val mergedSubs = (prev.subtitleTracks + s.subtitleTracks).distinctBy { it.url }
                val chosen = if (!prev.isDirectMedia && s.isDirectMedia) s else prev
                deduped[s.url] = chosen.copy(
                    isVerified = prev.isVerified || s.isVerified,
                    subtitleTracks = mergedSubs
                )
            }
        }

        val hasDirect = deduped.values.any { it.isDirectMedia }
        val sorted = deduped.values.sortedWith(
            compareByDescending<ExtractedStream> { if (it.url in demotedUrls) 0 else 1 }
                .thenByDescending { if (preferDirectOnlyWhenAvailable && hasDirect && it.isDirectMedia) 1 else 0 }
                .thenByDescending { classifyStreamLanguage(it).rank }
                .thenByDescending { if (it.isVerified) 1 else 0 }
                .thenByDescending {
                    VideoStreamExtractor.streamPriorityScore(it.url, it.isDirectMedia, it.isVerified)
                }
        )
        return StreamFilterOutcome(
            acceptedStreams = sorted,
            discardedReasonsByUrl = discarded
        )
    }

    /**
     * Valida en tiempo real la integridad de un stream cuando ExoPlayer entra en STATE_READY.
     * Solo rechaza contenido claramente corrupto/no reproducible (pista de video ausente o aviso de error < 90s)
     * cuando existen otras opciones de servidor.
     */
    fun checkReadyIntegrity(
        mediaType: MediaType,
        durationMs: Long,
        videoWidth: Int,
        videoHeight: Int,
        hasVideoTrack: Boolean,
        hasAudioTrack: Boolean,
        hasAlternativeStreamsOrSearch: Boolean
    ): RuntimeIntegrityVerdict {
        if (mediaType == MediaType.LIVE || !hasAlternativeStreamsOrSearch) {
            return RuntimeIntegrityVerdict(isValid = true)
        }
        if (durationMs in 1L until MIN_CORRUPT_CLIP_DURATION_MS) {
            return RuntimeIntegrityVerdict(
                isValid = false,
                discardReason = "Clip de error o aviso corto (< 90s) omitido; probando otro servidor..."
            )
        }
        if (!hasVideoTrack && videoWidth <= 0 && videoHeight <= 0 && hasAudioTrack) {
            return RuntimeIntegrityVerdict(
                isValid = false,
                discardReason = "Archivo corrupto sin pista de video; cambiando de servidor..."
            )
        }
        return RuntimeIntegrityVerdict(isValid = true)
    }

    /**
     * Detecta cuando ExoPlayer llega a STATE_ENDED de forma prematura por un archivo truncado o corrupto.
     */
    fun checkPrematureEnding(
        mediaType: MediaType,
        currentPositionMs: Long,
        durationMs: Long,
        userSeekedNearEnd: Boolean,
        hasAlternativeStreamsOrSearch: Boolean
    ): RuntimeIntegrityVerdict {
        if (mediaType == MediaType.LIVE || userSeekedNearEnd || !hasAlternativeStreamsOrSearch) {
            return RuntimeIntegrityVerdict(isValid = true)
        }
        // Si terminó con menos de 90 s reproducidos (incluido corte inmediato < 1.5s) y duración desconocida o muy corta -> archivo truncado/corrupto
        if (currentPositionMs in 0L until MIN_CORRUPT_CLIP_DURATION_MS &&
            (durationMs <= 0L || durationMs < MIN_CORRUPT_CLIP_DURATION_MS)
        ) {
            return RuntimeIntegrityVerdict(
                isValid = false,
                discardReason = "Stream truncado o cortado al inicio; cambiando de fuente..."
            )
        }
        // Si la duración total conocida era >= 5 min, pero terminó antes del 84% -> corte corrupto a mitad de película
        val fiveMinutesMs = 5L * 60L * 1000L
        if (durationMs >= fiveMinutesMs &&
            currentPositionMs >= 0L &&
            currentPositionMs < (durationMs * 0.84).toLong()
        ) {
            return RuntimeIntegrityVerdict(
                isValid = false,
                discardReason = "Corte detectado a mitad de reproducción; recuperando en otro servidor..."
            )
        }
        return RuntimeIntegrityVerdict(isValid = true)
    }

    /**
     * Decide la selección óptima de pistas en ExoPlayer:
     * 1. Si hay pista de audio en Español -> seleccionar Audio Español.
     * 2. Si NO hay audio en Español, pero hay subtítulos en Español -> mantener Audio Original y activar Subtítulos Español.
     * 3. Si no hay ni audio ni subtítulos en Español -> reportar para permitir cambio automático si aparece fuente ES/VOSE.
     */
    fun resolvePreferredTrackAction(
        audioTracks: List<TrackDescriptor>,
        textTracks: List<TrackDescriptor>,
        streamLabelHint: String = ""
    ): TrackLanguageDecision {
        val supportedAudio = audioTracks.filter { it.isSupported }
        val supportedText = textTracks.filter { it.isSupported }

        val hasSpanishAudio = supportedAudio.any { isSpanishLanguageCodeOrLabel(it.language, it.label) }
        if (hasSpanishAudio) {
            return TrackLanguageDecision.SPANISH_AUDIO_SELECTED
        }

        val hasSpanishText = supportedText.any { isSpanishLanguageCodeOrLabel(it.language, it.label) }
        if (hasSpanishText) {
            return TrackLanguageDecision.ORIGINAL_AUDIO_WITH_SPANISH_SUBS
        }

        // Si el stream tiene audio sin metadatos de idioma (típico en MP4/HLS latino single-track), respetar etiqueta del servidor
        val hasUnknownOnlyAudio = supportedAudio.isEmpty() || supportedAudio.all {
            it.language.isNullOrBlank() || it.language.equals("und", ignoreCase = true)
        }
        if (hasUnknownOnlyAudio && streamLabelHint.isNotBlank()) {
            val hintTier = classifyStreamLanguage(
                ExtractedStream(label = streamLabelHint, url = "https://placeholder.local/video.m3u8", isDirectMedia = true)
            )
            if (hintTier == StreamLanguageTier.SPANISH_AUDIO) {
                return TrackLanguageDecision.SPANISH_AUDIO_SELECTED
            }
            if (hintTier == StreamLanguageTier.ORIGINAL_WITH_SPANISH_SUBS) {
                return TrackLanguageDecision.ORIGINAL_AUDIO_WITH_SPANISH_SUBS
            }
        }

        return TrackLanguageDecision.FOREIGN_NO_SPANISH_SUBS
    }

    /**
     * Extrae pistas de subtítulos (.vtt / .srt / .ass) desde HTML o configuraciones JS de reproductores
     * (HTML5 <track>, JWPlayer tracks:[], VideoJS, Plyr), priorizando Español primero.
     */
    fun extractSubtitlesFromHtml(html: String, baseUrl: String): List<ExtractedSubtitle> {
        if (html.isBlank()) return emptyList()
        val found = LinkedHashMap<String, ExtractedSubtitle>()

        fun register(rawUrl: String, rawLang: String = "", rawLabel: String = "") {
            val resolved = resolveUrl(rawUrl.trim().replace("\\/", "/"), baseUrl) ?: return
            val lower = resolved.lowercase()
            val path = lower.substringBefore('?').substringBefore('#')
            val mime = when {
                path.endsWith(".vtt") || lower.contains(".vtt") -> "text/vtt"
                path.endsWith(".srt") || lower.contains(".srt") -> "application/x-subrip"
                path.endsWith(".ass") || path.endsWith(".ssa") -> "text/x-ssa"
                else -> return
            }
            val inferredLang = when {
                rawLang.isNotBlank() -> rawLang.trim().lowercase()
                isSpanishLanguageCodeOrLabel(rawLang, "$rawLabel $resolved") -> "es"
                lower.contains("eng") || rawLabel.contains("english", true) || rawLabel.contains("ingl", true) -> "en"
                else -> "es"
            }
            val inferredLabel = rawLabel.trim().ifBlank {
                if (isSpanishLanguageCodeOrLabel(inferredLang, resolved)) "Español" else inferredLang.uppercase()
            }
            found.putIfAbsent(
                resolved,
                ExtractedSubtitle(
                    url = resolved,
                    language = inferredLang,
                    label = inferredLabel,
                    mimeType = mime
                )
            )
        }

        // 1. HTML5 <track kind="subtitles" srclang="es" label="Español" src="...">
        trackTagRegex.findAll(html).forEach { match ->
            val tag = match.value
            val src = attrSrcRegex.find(tag)?.groupValues?.getOrNull(1) ?: return@forEach
            val lang = attrLangRegex.find(tag)?.groupValues?.getOrNull(1).orEmpty()
            val label = attrLabelRegex.find(tag)?.groupValues?.getOrNull(1).orEmpty()
            register(src, lang, label)
        }

        // 2. JWPlayer / Plyr JS tracks objects: { file: "...vtt", label: "Español" }
        jsSubtitleObjectRegex.findAll(html).forEach { match ->
            val objText = match.value
            val url = match.groupValues.getOrNull(1) ?: return@forEach
            val label = jsLabelValueRegex.find(objText)?.groupValues?.getOrNull(1).orEmpty()
            register(url, "", label)
        }

        // 3. Direct .vtt / .srt URLs present in inline player scripts
        rawSubtitleUrlRegex.findAll(html).take(8).forEach { match ->
            register(match.value)
        }

        return found.values
            .sortedByDescending { if (isSpanishSubtitle(it)) 1 else 0 }
            .take(6)
    }

    private fun resolveUrl(raw: String, baseUrl: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.startsWith("data:", true) || clean.startsWith("javascript:", true)) {
            return null
        }
        return runCatching {
            val uri = when {
                clean.startsWith("http://", true) || clean.startsWith("https://", true) -> URI(clean)
                clean.startsWith("//") -> URI("https:$clean")
                baseUrl.startsWith("http", true) -> URI(baseUrl).resolve(clean)
                else -> return null
            }
            uri.toString().takeIf { it.startsWith("http", ignoreCase = true) }
        }.getOrNull()
    }
}
