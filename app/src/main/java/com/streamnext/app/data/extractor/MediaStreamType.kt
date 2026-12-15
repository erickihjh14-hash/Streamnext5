package com.streamnext.app.data.extractor

/**
 * Tipo de stream detectado en una petición de red (Opción A: observador).
 *
 * A la hora de observar la red, no todas las peticiones valen: un sitio pide
 * cientos de recursos (imágenes, analytics, anuncios, segmentos sueltos). Este
 * enum dice, sin ambigüedad, qué es un stream de vídeo utilizable y qué no.
 */
enum class MediaStreamType {
    /** Manifiesto HLS: el mejor caso, contiene todas las calidades. */
    HLS_MANIFEST,

    /** Manifiesto DASH (`.mpd`). */
    DASH_MANIFEST,

    /** Vídeo progresivo completo (`.mp4`, `.webm`, `.mkv`...). */
    PROGRESSIVE,

    /** Stream TS/HLS crudo dentro de una URL de API (sin extensión). */
    RAW_HLS_STREAM,

    /** NO es vídeo: recurso de página, imagen, anuncio o segmento suelto. */
    NOT_MEDIA;
}

/** Por qué una petición se aceptó o se rechazó (para telemetría y tests). */
enum class MediaRejection {
    NONE,
    NOT_HTTP,
    EMPTY,
    PAGE_OR_HTML,
    IMAGE_OR_STATIC,
    SEGMENT_SUELTO,
    AD_OR_TRACKER,
    /** No encaja en ningún patrón conocido: se rechaza por prudencia. */
    UNKNOWN
}

/**
 * Filtro PURO de peticiones de medio (testeable sin Android ni red).
 *
 * Lo usa el observador de red para decidir, en microsegundos y sin descargar
 * nada, si una petición capturada es un stream de vídeo que sirve para
 * reproducir. Decide por el patrón de la URL, igual que hiciste siempre, pero
 * ahora aplicado a lo que el navegador pide de verdad.
 */
object MediaRequestFilter {

    /** Extensiones de manifiesto HLS conocidas (DASH va aparte). */
    val MANIFEST_EXTENSIONS = listOf(".m3u8", ".m3u")
    // Ojo: ".ts" NO va aquí aunque sea contenedor de vídeo: una petición .ts es
    // casi siempre un segmento HLS suelto, y el chequeo de segmento (abajo) la
    // rechaza antes de llegar a progresivo. Dejarla aquí era código muerto.
    val PROGRESSIVE_EXTENSIONS = listOf(
        ".mp4", ".webm", ".mkv", ".mov", ".ogv", ".avi", ".flv", ".m4v", ".m2ts"
    )

    /** Fragmentos HLS sueltos: NO sirven para reproducir (son piezas, no el vídeo). */
    val SEGMENT_EXTENSIONS = listOf(".ts", ".m4s", ".aac", ".mp4a", ".vtt", ".srt")

    /** Extensiones que delatan una página, no un vídeo. */
    private val PAGE_EXTENSIONS = listOf(".html", ".htm", ".php", ".asp", ".aspx", ".jsp")

    /**
     * Fragmentos de hosts/rutas de publicidad y trackers (sobre el path sin
     * query: un token "vast" en la query de un stream legítimo no debe contar).
     * Sin este corte, un manifiesto .m3u8 de DoubleClick pasaba como HLS real
     * y el observador capturaba el anuncio en vez del stream.
     */
    private val AD_OR_TRACKER_FRAGMENTS = listOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "amazon-adsystem.com", "scorecardresearch.com",
        "/pagead/", "/gampad/", "/vast"
    )

    /** Recursos estáticos que nunca son vídeo. */
    private val STATIC_PREFIXES = listOf(
        "/img/", "/images/", "/css/", "/js/", "/fonts/", "/assets/", "/static/",
        "/avatar", "/logo", "/favicon", "/thumb", "/poster", "/banner", "/icon"
    )

    /**
     * Clasifica una URL capturada.
     *
     * @return el tipo de stream, o [MediaStreamType.NOT_MEDIA] con su motivo.
     */
    fun classify(url: String): Pair<MediaStreamType, MediaRejection> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return MediaStreamType.NOT_MEDIA to MediaRejection.EMPTY
        if (!trimmed.startsWith("http://", true) &&
            !trimmed.startsWith("https://", true) &&
            !trimmed.startsWith("blob:", true)
        ) {
            return MediaStreamType.NOT_MEDIA to MediaRejection.NOT_HTTP
        }

        val lower = trimmed.lowercase()
        // Para un blob: no hay path que mirar, se acepta como stream crudo.
        if (lower.startsWith("blob:")) {
            return MediaStreamType.RAW_HLS_STREAM to MediaRejection.NONE
        }

        val path = lower.substringBefore('?').substringBefore('#')
        val fileName = path.substringAfterLast('/')

        // Publicidad/trackers: primero, porque un .m3u8 de ad server parece un
        // manifiesto HLS legítimo y hay que cortarlo antes de clasificarlo.
        if (AD_OR_TRACKER_FRAGMENTS.any { path.contains(it) }) {
            return MediaStreamType.NOT_MEDIA to MediaRejection.AD_OR_TRACKER
        }

        // Página disfrazada: la trampa más común.
        if (PAGE_EXTENSIONS.any { fileName.endsWith(it) }) {
            return MediaStreamType.NOT_MEDIA to MediaRejection.PAGE_OR_HTML
        }

        // Segmento suelto: es una pieza del vídeo, no el vídeo.
        if (SEGMENT_EXTENSIONS.any { fileName.endsWith(it) && !hasManifestSignal(lower, path) }) {
            return MediaStreamType.NOT_MEDIA to MediaRejection.SEGMENT_SUELTO
        }

        // Recurso estático.
        if (STATIC_PREFIXES.any { path.contains(it) } &&
            PROGRESSIVE_EXTENSIONS.none { fileName.endsWith(it) } &&
            !hasManifestSignal(lower, path)
        ) {
            return MediaStreamType.NOT_MEDIA to MediaRejection.IMAGE_OR_STATIC
        }

        // DASH ANTES que HLS: su señal es clara (.mpd o /dash/) y no debe confundirse.
        if (fileName.endsWith(".mpd") || path.contains("/dash/") || path.contains(".mpd")) {
            return MediaStreamType.DASH_MANIFEST to MediaRejection.NONE
        }

        // Manifiestos HLS: por extensión, por ruta, o por la señal del patrón
        // (master.txt / index-v1...), que es como los sirven VidHide y StreamWish.
        if (MANIFEST_EXTENSIONS.any { fileName.endsWith(it) } ||
            path.contains("/hls/") || path.contains("/m3u8/") ||
            path.contains("/manifest") || path.contains("/playlist") ||
            hasManifestSignal(lower, path)
        ) {
            // Ojo: un .ts dentro de /hls/ sigue siendo segmento.
            if (SEGMENT_EXTENSIONS.any { fileName.endsWith(it) }) {
                return MediaStreamType.NOT_MEDIA to MediaRejection.SEGMENT_SUELTO
            }
            return MediaStreamType.HLS_MANIFEST to MediaRejection.NONE
        }

        // Vídeo progresivo completo.
        if (PROGRESSIVE_EXTENSIONS.any { fileName.endsWith(it) }) {
            return MediaStreamType.PROGRESSIVE to MediaRejection.NONE
        }

        // Stream crudo: URL de API sin extensión que responde vídeo.
        if (hasManifestSignal(lower, path) || looksLikeStreamApi(lower)) {
            return MediaStreamType.RAW_HLS_STREAM to MediaRejection.NONE
        }

        return MediaStreamType.NOT_MEDIA to MediaRejection.UNKNOWN
    }

    /** Señales de que la URL, aunque sin extensión, es un manifiesto/stream. */
    private fun hasManifestSignal(lower: String, path: String): Boolean =
        lower.contains("m3u8") || lower.contains("master.txt") ||
            lower.contains("index-v1") || lower.contains("urlset") ||
            lower.contains("playlist") || lower.contains("manifest") ||
            path.contains("/hls") || path.contains("/stream")

    /** APIs típicas de reproductor que devuelven vídeo. */
    private fun looksLikeStreamApi(lower: String): Boolean =
        lower.contains("/api/") || lower.contains("/player/") ||
            lower.contains("/embed/") || lower.contains("/get_file") ||
            lower.contains("/dl?") || lower.contains("/download")

    /**
     * ¿Vale la pena capturar esta URL? Atajo para el interceptor.
     */
    fun isCapturable(url: String): Boolean {
        val (type, _) = classify(url)
        return type != MediaStreamType.NOT_MEDIA
    }
}