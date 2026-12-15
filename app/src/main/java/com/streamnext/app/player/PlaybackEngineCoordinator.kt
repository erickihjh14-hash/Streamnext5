package com.streamnext.app.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.ExtractedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Modos de motor seleccionables por el usuario en el reproductor.
 */
enum class PlaybackEngineMode(
    val shortLabel: String,
    val title: String,
    val subtitle: String
) {
    AUTO_CASCADE(
        shortLabel = "Auto Cascada",
        title = "Auto Cascada (4 niveles)",
        subtitle = "Directo -> Proxy Local -> Extractor Nativo -> Externo"
    ),
    EXO_DIRECT_NO_PROXY(
        shortLabel = "Nativo Directo",
        title = "ExoPlayer Directo (sin proxy)",
        subtitle = "Conexión directa sin pasar por el proxy 127.0.0.1"
    ),
    EXO_LOCAL_PROXY(
        shortLabel = "Nativo + Proxy",
        title = "ExoPlayer + Proxy Local",
        subtitle = "Inyecta cookies, Referer y parches HLS mediante proxy local"
    ),
    EXO_DEEP_NATIVE(
        shortLabel = "Extractor Nativo",
        title = "Extractor Nativo Profundo",
        subtitle = "Intercepta JS, iframes y cookies en segundo plano para ExoPlayer HD"
    ),
    EXTERNAL_PLAYER(
        shortLabel = "Externo",
        title = "Reproductor Externo",
        subtitle = "Abre en VLC, MX Player o navegador del sistema"
    )
}

/**
 * Paso activo dentro de la cascada de reproducción 100% nativa de 4 niveles.
 */
enum class CascadeTier(val label: String) {
    DIRECT_EXO("Nivel 1 · Nativo Directo"),
    PROXY_EXO("Nivel 2 · Nativo + Proxy"),
    DEEP_NATIVE_EXTRACTOR("Nivel 3 · Extractor Nativo"),
    EXTERNAL_READY("Nivel 4 · Externo")
}

/**
 * Estado de prueba en vivo para cada servidor de video.
 */
enum class StreamDiagnosticStatus(val badgeLabel: String) {
    TESTING("Probando..."),
    LIVE_DIRECT("Listo HD"),
    WEB_ONLY("Extractor Nativo"),
    CHALLENGE("Verificación"),
    DEAD("Caído")
}

@Immutable
data class StreamDiagnosticResult(
    val streamUrl: String,
    val label: String,
    val status: StreamDiagnosticStatus,
    val httpCode: Int = 0,
    val latencyMs: Long = 0L,
    val throughputKbps: Long = 0L,
    val detail: String = ""
) {
    val sortRank: Int
        get() = when (status) {
            StreamDiagnosticStatus.LIVE_DIRECT -> 0
            StreamDiagnosticStatus.WEB_ONLY -> 1
            StreamDiagnosticStatus.CHALLENGE -> 2
            StreamDiagnosticStatus.TESTING -> 3
            StreamDiagnosticStatus.DEAD -> 4
        }
}

/**
 * Lógica pura de decisiones de la cascada de 4 niveles.
 */
object PlaybackCascadeEngine {

    fun initialTierFor(
        mode: PlaybackEngineMode,
        hasDirectUrl: Boolean,
        isOffline: Boolean
    ): CascadeTier {
        if (isOffline) return CascadeTier.DIRECT_EXO
        return when (mode) {
            PlaybackEngineMode.AUTO_CASCADE -> if (hasDirectUrl) CascadeTier.DIRECT_EXO else CascadeTier.PROXY_EXO
            PlaybackEngineMode.EXO_DIRECT_NO_PROXY -> CascadeTier.DIRECT_EXO
            PlaybackEngineMode.EXO_LOCAL_PROXY -> CascadeTier.PROXY_EXO
            PlaybackEngineMode.EXO_DEEP_NATIVE -> CascadeTier.DEEP_NATIVE_EXTRACTOR
            PlaybackEngineMode.EXTERNAL_PLAYER -> CascadeTier.EXTERNAL_READY
        }
    }

    /**
     * Determina si un fallo en Nivel 1 (ExoPlayer directo sin proxy) debe escalar inmediatamente
     * a Nivel 2 (ExoPlayer + Proxy Local) en el mismo enlace antes de descartar el servidor.
     */
    fun shouldEscalateDirectToProxy(
        mode: PlaybackEngineMode,
        currentlyUsingProxy: Boolean,
        isOffline: Boolean,
        httpCode: Int,
        isTerminalNotFound: Boolean
    ): Boolean {
        if (isOffline || currentlyUsingProxy) return false
        if (mode != PlaybackEngineMode.AUTO_CASCADE) return false
        if (isTerminalNotFound || httpCode in setOf(404, 410, 451)) return false
        return true
    }

    /**
     * Determina si tras agotar los servidores directos la sesión debe escalar automáticamente
     * al Nivel 3 (Extractor Nativo Profundo en segundo plano -> ExoPlayer HD) con cookies, proxy
     * local y rotación de User-Agent sin salir nunca del reproductor nativo.
     */
    fun shouldAutoEscalateToDeepNative(
        mode: PlaybackEngineMode,
        isOffline: Boolean,
        hasAutoEscalatedDeepNative: Boolean,
        bestDeepNativeTargetUrl: String?,
        stayStrictlyNative: Boolean = false
    ): Boolean {
        if (stayStrictlyNative || isOffline || hasAutoEscalatedDeepNative) return false
        if (bestDeepNativeTargetUrl.isNullOrBlank() || !MediaUrlSanitizer.isValidPlayableUri(bestDeepNativeTargetUrl)) {
            return false
        }
        return mode == PlaybackEngineMode.AUTO_CASCADE || mode == PlaybackEngineMode.EXO_DEEP_NATIVE
    }
}

/**
 * Enrutador unificado 100% nativo para garantizar que TODAS las opciones de reproducción (directas,
 * embebidas, wrappers, IMDb universales y páginas personalizadas) se resuelvan y ejecuten
 * dentro de ExoPlayer HD sin pantalla web intermedia.
 */
object PlaybackOptionRouter {

    /**
     * Resuelve el mejor objetivo para extracción nativa profunda priorizando SIEMPRE
     * la opción actualmente seleccionada por el usuario (embeds, wrappers o páginas directas).
     */
    fun resolveBestDeepNativeTargetUrl(
        streams: List<ExtractedStream>,
        selectedStreamIndex: Int,
        failedDirectUrls: Set<String>,
        detailUrl: String
    ): String? {
        val selected = streams.getOrNull(selectedStreamIndex)
            ?.url
            ?.let { MediaUrlSanitizer.sanitizeMediaUrl(it) }
            ?.takeIf { it.startsWith("http", ignoreCase = true) && MediaUrlSanitizer.isValidPlayableUri(it) }
        if (selected != null) return selected

        val anyUnfailedEmbed = streams
            .firstOrNull { !it.isDirectMedia && it.url !in failedDirectUrls && MediaUrlSanitizer.isValidPlayableUri(it.url) }
            ?.url
            ?.let { MediaUrlSanitizer.sanitizeMediaUrl(it) }
        if (!anyUnfailedEmbed.isNullOrBlank()) return anyUnfailedEmbed

        val anyEmbed = streams
            .firstOrNull { !it.isDirectMedia && MediaUrlSanitizer.isValidPlayableUri(it.url) }
            ?.url
            ?.let { MediaUrlSanitizer.sanitizeMediaUrl(it) }
        if (!anyEmbed.isNullOrBlank()) return anyEmbed

        val detailPage = detailUrl
            .takeIf {
                it.startsWith("http", ignoreCase = true) &&
                    MediaUrlSanitizer.isValidPlayableUri(it) &&
                    !VideoStreamExtractor.isDirectVideoUrl(it)
            }
        if (!detailPage.isNullOrBlank()) return detailPage

        return streams
            .firstOrNull { MediaUrlSanitizer.isValidPlayableUri(it.url) }
            ?.url
            ?.let { MediaUrlSanitizer.sanitizeMediaUrl(it) }
    }

    /**
     * Decide si una opción elegida debe activar el modo Extractor Nativo Profundo (Nivel 3:
     * Proxy Local + interceptor JS/DOM completo) desde el arranque.
     */
    fun shouldStartOptionInDeepNative(
        chosenStream: ExtractedStream,
        currentEngineMode: PlaybackEngineMode,
        isOffline: Boolean = false
    ): Boolean {
        if (isOffline) return false
        if (currentEngineMode == PlaybackEngineMode.EXO_DEEP_NATIVE) return true
        if (chosenStream.isDirectMedia) return false
        if (chosenStream.customHeaders["X-Allow-Direct-Page"] == "1") return true
        return com.streamnext.app.data.extractor.UniversalImdbStreamProvider.isUniversalStream(chosenStream)
    }

    /**
     * Detecta cuando una opción marcada inicialmente como `isDirectMedia = true` en realidad devolvió
     * HTML (p. ej. proxy HTTP 502 o contenedor no parseable tras agotar MIME) y debe degradarse al
     * extractor de embeds + sniffer nativo en segundo plano en lugar de descartarse como muerta.
     */
    fun shouldDemoteDirectToEmbed(
        activeDirectUrl: String,
        httpCode: Int,
        isParseErrorExhausted: Boolean,
        alreadyDemotedUrls: Set<String>,
        isOffline: Boolean
    ): Boolean {
        if (isOffline) return false
        if (!activeDirectUrl.startsWith("http", ignoreCase = true)) return false
        if (activeDirectUrl in alreadyDemotedUrls) return false
        return httpCode == 502 || isParseErrorExhausted
    }

    /**
     * Cuando el usuario seleccionó manualmente o fijó una opción embebida y la primera pasada rápida
     * no extrajo enlace directo a tiempo, escala una vez a re-escaneo profundo nativo (Proxy + UA alternativo).
     */
    fun shouldEscalateToDeepNativeReprobe(
        userSelectedOrPinned: Boolean,
        hasAlreadyRetriedDeep: Boolean,
        isOffline: Boolean,
        bestDeepNativeTargetUrl: String?
    ): Boolean {
        if (!userSelectedOrPinned || hasAlreadyRetriedDeep || isOffline) return false
        return !bestDeepNativeTargetUrl.isNullOrBlank() && MediaUrlSanitizer.isValidPlayableUri(bestDeepNativeTargetUrl)
    }

    private val PROXY_FIRST_HOSTS = listOf(
        "vidhide", "streamwish", "filemoon", "filelions", "dood", "vide0",
        "ds2play", "myvidplay", "streamtape", "mixdrop", "mxdrop", "uqload",
        "luluvdo", "gxplayer", "goodstream", "voe.", "vk.com", "ok.ru",
        "pixeldrain", "mp4upload", "sendvid", "wolfstream", "sbplay",
        "streamsb", "vidmoly", "vidoza", "upstream"
    )

    /**
     * Decide si un flujo directo debe iniciar directamente en Nivel 2 (Proxy Local) en lugar
     * de arriesgar un fallo en Nivel 1 (ExoPlayer directo) cuando el host requiere cookies,
     * Referer/Origin estricto, limpieza de segmentos TS camuflados en PNG o manifiestos .txt.
     */
    fun shouldPreferLocalProxyFirst(
        url: String,
        headers: Map<String, String>,
        refererUrl: String,
        mode: PlaybackEngineMode,
        isOffline: Boolean
    ): Boolean {
        if (isOffline) return false
        if (mode == PlaybackEngineMode.EXO_LOCAL_PROXY || mode == PlaybackEngineMode.EXO_DEEP_NATIVE) return true
        if (mode != PlaybackEngineMode.AUTO_CASCADE) return false
        val lower = url.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (headers.keys.any {
                it.equals("Cookie", true) ||
                    it.equals("Origin", true) ||
                    it.equals("Referer", true) ||
                    it.equals("Authorization", true)
            } || refererUrl.startsWith("http", ignoreCase = true)
        ) {
            return true
        }
        if (PROXY_FIRST_HOSTS.any { lower.contains(it) }) return true
        if (pathOnly.endsWith(".txt")) return true
        if (VideoStreamExtractor.inferMimeType(url) == null) return true
        return false
    }

    data class StreamSessionSelection(
        val selectedIndex: Int,
        val resetPlaybackAttempt: Boolean
    )

    /**
     * Calcula qué índice debe activarse cuando `session.streams` se actualiza por
     * enriquecimiento en segundo plano o por `onRefreshStreams()`.
     * Nunca mantiene seleccionado un enlace ya marcado como fallido si llegaron fuentes nuevas.
     */
    fun selectStreamIndexAfterSessionUpdate(
        previousStreams: List<ExtractedStream>,
        newStreams: List<ExtractedStream>,
        previousSelectedIndex: Int,
        failedDirectUrls: Set<String>,
        discardedUrls: Set<String>,
        isCurrentUrlReadyForPromotion: Boolean,
        initialStreamIndex: Int
    ): StreamSessionSelection {
        if (newStreams.isEmpty()) {
            return StreamSessionSelection(selectedIndex = 0, resetPlaybackAttempt = false)
        }
        val previousSelected = previousStreams.getOrNull(previousSelectedIndex)
        val previousSelectedUrl = previousSelected?.url
        val preservedIndex = if (previousSelectedUrl != null) {
            newStreams.indexOfFirst { it.url == previousSelectedUrl }
        } else {
            -1
        }
        val isPreviousFailed = previousSelected != null &&
            (previousSelected.url in failedDirectUrls || previousSelected.url in discardedUrls)

        if (!isPreviousFailed &&
            preservedIndex >= 0 &&
            (previousSelected?.isDirectMedia == true || isCurrentUrlReadyForPromotion)
        ) {
            return StreamSessionSelection(selectedIndex = preservedIndex, resetPlaybackAttempt = false)
        }

        if (isPreviousFailed) {
            val previousUrls = previousStreams.mapTo(HashSet()) { it.url }
            val bestUnseenDirectIdx = newStreams.indices
                .filter { idx ->
                    val s = newStreams[idx]
                    s.isDirectMedia && s.url !in failedDirectUrls && s.url !in discardedUrls && s.url !in previousUrls
                }
                .maxByOrNull { idx -> NativeMediaIntegrityGuard.classifyStreamLanguage(newStreams[idx]).rank }
            if (bestUnseenDirectIdx != null) {
                return StreamSessionSelection(selectedIndex = bestUnseenDirectIdx, resetPlaybackAttempt = true)
            }
            val bestUnseenEmbedIdx = newStreams.indices
                .filter { idx ->
                    val s = newStreams[idx]
                    s.url !in failedDirectUrls && s.url !in discardedUrls && s.url !in previousUrls
                }
                .maxByOrNull { idx -> NativeMediaIntegrityGuard.classifyStreamLanguage(newStreams[idx]).rank }
            if (bestUnseenEmbedIdx != null) {
                return StreamSessionSelection(selectedIndex = bestUnseenEmbedIdx, resetPlaybackAttempt = true)
            }
            val anyUnfailedIdx = newStreams.indexOfFirst {
                it.url !in failedDirectUrls && it.url !in discardedUrls
            }
            if (anyUnfailedIdx >= 0) {
                return StreamSessionSelection(selectedIndex = anyUnfailedIdx, resetPlaybackAttempt = true)
            }
        }

        val arrivedDirectIdx = if (previousSelected?.isDirectMedia != true && !isCurrentUrlReadyForPromotion) {
            newStreams.indexOfFirst { it.isDirectMedia && it.url !in failedDirectUrls && it.url !in discardedUrls }
        } else {
            -1
        }
        if (arrivedDirectIdx >= 0) {
            return StreamSessionSelection(selectedIndex = arrivedDirectIdx, resetPlaybackAttempt = true)
        }
        if (preservedIndex >= 0) {
            return StreamSessionSelection(selectedIndex = preservedIndex, resetPlaybackAttempt = false)
        }
        return StreamSessionSelection(
            selectedIndex = initialStreamIndex.coerceIn(0, newStreams.lastIndex),
            resetPlaybackAttempt = true
        )
    }
}

/**
 * Probador en vivo de servidores con concurrencia acotada y clasificación por latencia/estado.
 */
object ServerLiveDiagnostics {

    private const val SINGLE_PROBE_TIMEOUT_MS = 3_200L

    suspend fun probeStreams(
        streams: List<ExtractedStream>,
        fetcher: WebPageFetcher
    ): List<StreamDiagnosticResult> = withContext(Dispatchers.IO) {
        if (streams.isEmpty()) return@withContext emptyList()
        val semaphore = Semaphore(6)
        coroutineScope {
            streams.map { stream ->
                async {
                    semaphore.withPermit {
                        probeSingleStream(stream, fetcher)
                    }
                }
            }.awaitAll()
        }
    }

    /** "12.4 MB/s" / "640 KB/s" para la UI de servidores. */
    fun formatSpeed(kbps: Long): String =
        if (kbps >= 1024L) {
            String.format(java.util.Locale.US, "%.1f MB/s", kbps / 1024.0)
        } else {
            "$kbps KB/s"
        }

    fun sortStreamsByDiagnostics(
        streams: List<ExtractedStream>,
        diagnostics: Map<String, StreamDiagnosticResult>
    ): List<ExtractedStream> {
        if (streams.size <= 1 || diagnostics.isEmpty()) return streams
        return streams.withIndex()
            .sortedWith(
                compareBy<IndexedValue<ExtractedStream>> { (_, stream) ->
                    diagnostics[stream.url]?.sortRank ?: 2
                }.thenByDescending { (_, stream) ->
                    diagnostics[stream.url]?.throughputKbps ?: 0L
                }.thenBy { (_, stream) ->
                    diagnostics[stream.url]?.latencyMs?.takeIf { it > 0L } ?: Long.MAX_VALUE
                }.thenBy { it.index }
            )
            .map { it.value }
    }

    private suspend fun probeSingleStream(
        stream: ExtractedStream,
        fetcher: WebPageFetcher
    ): StreamDiagnosticResult {
        val cleanUrl = MediaUrlSanitizer.sanitizeMediaUrl(stream.url)
        if (!MediaUrlSanitizer.isValidPlayableUri(cleanUrl)) {
            return StreamDiagnosticResult(
                streamUrl = stream.url,
                label = stream.label,
                status = StreamDiagnosticStatus.DEAD,
                detail = "URL malformada"
            )
        }
        val headers = buildMap {
            if (stream.refererUrl.startsWith("http", ignoreCase = true)) {
                put("Referer", stream.refererUrl)
            }
            if (stream.userAgent.isNotBlank()) {
                put("User-Agent", stream.userAgent)
            }
            stream.customHeaders.forEach { (k, v) ->
                if (!k.startsWith("X-Allow-", true) && k.isNotBlank() && v.isNotBlank()) {
                    put(k, v)
                }
            }
        }
        val probe = withTimeoutOrNull(SINGLE_PROBE_TIMEOUT_MS) {
            runCatching {
                fetcher.probeStreamUrl(
                    url = cleanUrl,
                    headers = headers,
                    expectDirectMedia = stream.isDirectMedia
                )
            }.getOrNull()
        }
        if (probe == null) {
            return StreamDiagnosticResult(
                streamUrl = stream.url,
                label = stream.label,
                status = if (stream.isDirectMedia) StreamDiagnosticStatus.DEAD else StreamDiagnosticStatus.WEB_ONLY,
                detail = if (stream.isDirectMedia) "Tiempo agotado" else "Extractor Nativo"
            )
        }
        val code = probe.statusCode
        val latency = probe.latencyMs.coerceAtLeast(1L)
        val ctLower = probe.contentType.lowercase()
        return when {
            probe.isHardDead || probe.isDamagedOrIncomplete || code in setOf(404, 410, 451, 500, 502, 503, 504) -> {
                StreamDiagnosticResult(
                    streamUrl = stream.url,
                    label = stream.label,
                    status = StreamDiagnosticStatus.DEAD,
                    httpCode = code,
                    latencyMs = latency,
                    detail = probe.damageReason.ifBlank {
                        if (code > 0) "HTTP $code" else "Sin respuesta"
                    }
                )
            }
            code == 403 || code == 429 -> {
                StreamDiagnosticResult(
                    streamUrl = stream.url,
                    label = stream.label,
                    status = StreamDiagnosticStatus.CHALLENGE,
                    httpCode = code,
                    latencyMs = latency,
                    detail = if (code == 403) "Bloqueo 403 · Usar Proxy/IA" else "Límite 429"
                )
            }
            probe.reachable && (
                stream.isDirectMedia ||
                    VideoStreamExtractor.isDirectVideoUrl(cleanUrl) ||
                    ctLower.contains("mpegurl") ||
                    ctLower.contains("video/") ||
                    ctLower.contains("dash+xml") ||
                    ctLower.contains("octet-stream")
                ) -> {
                // Velocidad real (KB/s) sobre un rango acotado: el usuario ve
                // "12.4 MB/s · 84 ms" y elige servidor informado, no a ciegas.
                val kbps = withTimeoutOrNull(4_000L) {
                    runCatching { fetcher.measureThroughputKbps(cleanUrl, headers) }
                        .getOrDefault(0L)
                } ?: 0L
                StreamDiagnosticResult(
                    streamUrl = stream.url,
                    label = stream.label,
                    status = StreamDiagnosticStatus.LIVE_DIRECT,
                    httpCode = code.takeIf { it > 0 } ?: 200,
                    latencyMs = latency,
                    throughputKbps = kbps,
                    detail = if (kbps > 0L) {
                        "${formatSpeed(kbps)} · ${latency} ms"
                    } else {
                        "Listo (${latency} ms)"
                    }
                )
            }
            probe.reachable -> {
                StreamDiagnosticResult(
                    streamUrl = stream.url,
                    label = stream.label,
                    status = StreamDiagnosticStatus.WEB_ONLY,
                    httpCode = code.takeIf { it > 0 } ?: 200,
                    latencyMs = latency,
                    detail = "Embed vivo (${latency} ms)"
                )
            }
            else -> {
                StreamDiagnosticResult(
                    streamUrl = stream.url,
                    label = stream.label,
                    status = StreamDiagnosticStatus.DEAD,
                    httpCode = code,
                    latencyMs = latency,
                    detail = if (code > 0) "HTTP $code" else "No disponible"
                )
            }
        }
    }
}

/**
 * Lanzador del Nivel 4: Reproductor externo (VLC, MX Player) o navegador del sistema.
 */
object ExternalPlayerLauncher {

    fun openExternal(
        context: Context,
        url: String,
        title: String,
        isDirectMedia: Boolean
    ): Result<Unit> {
        val clean = MediaUrlSanitizer.sanitizeMediaUrl(url)
        if (!MediaUrlSanitizer.isValidPlayableUri(clean)) {
            return Result.failure(IllegalArgumentException("Enlace no válido para reproductor externo."))
        }
        return runCatching {
            val uri = Uri.parse(clean)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                if (isDirectMedia || VideoStreamExtractor.isDirectVideoUrl(clean)) {
                    val mime = when {
                        clean.contains(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
                        clean.contains(".mpd", ignoreCase = true) -> "application/dash+xml"
                        else -> "video/*"
                    }
                    setDataAndType(uri, mime)
                    putExtra("title", title)
                } else {
                    data = uri
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(
                intent,
                if (isDirectMedia) "Abrir video con..." else "Abrir servidor en..."
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }
}
