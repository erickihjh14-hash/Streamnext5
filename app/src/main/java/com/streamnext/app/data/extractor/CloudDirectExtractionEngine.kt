package com.streamnext.app.data.extractor

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.ExtractedSubtitle
import com.streamnext.app.player.NativeMediaIntegrityGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Caché persistente y en memoria de streams directos ya resueltos (`embedUrl -> directStreams`).
 * Elimina re-extracciones repetidas al reabrir una película, cambiar de episodio o retomar desde
 * Seguir Viendo, reduciendo el tiempo de resolución a < 5 ms.
 */
object ResolvedStreamCache {
    // v2: invalida las entradas de la v1 (algunas envenenadas por el prewarm
    // móvil sin verificar de la build del 14-dic). La próxima escritura recrea.
    private const val PREFS_NAME = "cinehub_resolved_stream_cache_v2"
    private const val KEY_ENTRIES_JSON = "entries_json"
    private const val MAX_ENTRIES = 96
    private const val SHORT_TOKEN_TTL_MS = 20L * 60L * 1000L // 20 min para tokens firmados/expiry
    private const val STANDARD_TTL_MS = 30L * 60L * 1000L // 30 min (antes 90: una URL muerta firmada vivía demasiado)

    private data class CacheEntry(
        val embedKey: String,
        val streams: List<ExtractedStream>,
        val savedAtMs: Long,
        val expiresAtMs: Long
    )

    private val memoryCache = ConcurrentHashMap<String, CacheEntry>()

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val raw = sp.getString(KEY_ENTRIES_JSON, null).orEmpty()
            if (raw.isNotBlank()) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val key = obj.optString("embedKey").trim()
                        val expiresAt = obj.optLong("expiresAtMs", 0L)
                        if (key.isBlank() || expiresAt <= now) continue
                        val streamsArr = obj.optJSONArray("streams") ?: continue
                        val list = mutableListOf<ExtractedStream>()
                        for (j in 0 until streamsArr.length()) {
                            val so = streamsArr.optJSONObject(j) ?: continue
                            val url = so.optString("url").trim()
                            if (!url.startsWith("http", ignoreCase = true)) continue
                            val subs = mutableListOf<ExtractedSubtitle>()
                            val subsArr = so.optJSONArray("subtitles")
                            if (subsArr != null) {
                                for (k in 0 until subsArr.length()) {
                                    val subObj = subsArr.optJSONObject(k) ?: continue
                                    val subUrl = subObj.optString("url").trim()
                                    if (subUrl.startsWith("http", ignoreCase = true)) {
                                        subs.add(
                                            ExtractedSubtitle(
                                                url = subUrl,
                                                language = subObj.optString("language", "es"),
                                                label = subObj.optString("label", "Español"),
                                                mimeType = subObj.optString("mimeType", "text/vtt")
                                            )
                                        )
                                    }
                                }
                            }
                            list.add(
                                ExtractedStream(
                                    label = so.optString("label", "Directo HD"),
                                    url = url,
                                    isDirectMedia = true,
                                    refererUrl = so.optString("refererUrl", ""),
                                    originUrl = so.optString("originUrl", ""),
                                    userAgent = so.optString("userAgent", ""),
                                    isVerified = so.optBoolean("isVerified", false),
                                    subtitleTracks = subs
                                )
                            )
                        }
                        if (list.isNotEmpty()) {
                            memoryCache[key] = CacheEntry(
                                embedKey = key,
                                streams = list,
                                savedAtMs = obj.optLong("savedAtMs", now),
                                expiresAtMs = expiresAt
                            )
                        }
                    }
                }
            }
        }
    }

    fun normalizeKey(url: String): String =
        MediaUrlSanitizer.sanitizeMediaUrl(url).trim().trimEnd('/')

    fun get(embedUrl: String): List<ExtractedStream> {
        val key = normalizeKey(embedUrl)
        if (key.isBlank()) return emptyList()
        val entry = memoryCache[key] ?: return emptyList()
        val now = System.currentTimeMillis()
        if (entry.expiresAtMs <= now) {
            memoryCache.remove(key)
            return emptyList()
        }
        return entry.streams.filter { s ->
            !HostHealthTracker.isInCooldown(s.url) && MediaUrlSanitizer.isValidPlayableUri(s.url)
        }
    }

    fun put(embedUrl: String, streams: List<ExtractedStream>) {
        val key = normalizeKey(embedUrl)
        if (key.isBlank()) return
        val directOnly = streams.filter {
            it.isDirectMedia &&
                it.url.startsWith("http", ignoreCase = true) &&
                !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(it.url)
        }.take(6)
        if (directOnly.isEmpty()) return

        val now = System.currentTimeMillis()
        val hasShortToken = directOnly.any { s ->
            val lc = s.url.lowercase()
            lc.contains("expiry=") || lc.contains("expires=") || lc.contains("token=") ||
                lc.contains("sig=") || lc.contains("md5=")
        }
        val ttl = if (hasShortToken) SHORT_TOKEN_TTL_MS else STANDARD_TTL_MS
        memoryCache[key] = CacheEntry(
            embedKey = key,
            streams = directOnly,
            savedAtMs = now,
            expiresAtMs = now + ttl
        )
        if (memoryCache.size > MAX_ENTRIES) {
            val oldest = memoryCache.entries.sortedBy { it.value.savedAtMs }.take(memoryCache.size - MAX_ENTRIES)
            oldest.forEach { memoryCache.remove(it.key) }
        }
        persistAsync()
    }

    fun invalidateUrl(badUrl: String) {
        val cleanBad = normalizeKey(badUrl)
        if (cleanBad.isBlank()) return
        var mutated = false
        if (memoryCache.remove(cleanBad) != null) mutated = true
        memoryCache.entries.toList().forEach { (key, entry) ->
            val filtered = entry.streams.filterNot { normalizeKey(it.url) == cleanBad }
            if (filtered.size != entry.streams.size) {
                mutated = true
                if (filtered.isEmpty()) {
                    memoryCache.remove(key)
                } else {
                    memoryCache[key] = entry.copy(streams = filtered)
                }
            }
        }
        if (mutated) persistAsync()
    }

    fun clearForTests() {
        memoryCache.clear()
        prefs?.edit()?.remove(KEY_ENTRIES_JSON)?.apply()
    }

    /** Limpieza total (memoria + disco) para el botón de reparación en Ajustes. */
    fun clear() {
        memoryCache.clear()
        prefs?.edit()?.remove(KEY_ENTRIES_JSON)?.apply()
    }

    private fun persistAsync() {
        val sp = prefs ?: return
        runCatching {
            val now = System.currentTimeMillis()
            val arr = JSONArray()
            memoryCache.values
                .filter { it.expiresAtMs > now }
                .sortedByDescending { it.savedAtMs }
                .take(MAX_ENTRIES)
                .forEach { entry ->
                    val obj = JSONObject()
                    obj.put("embedKey", entry.embedKey)
                    obj.put("savedAtMs", entry.savedAtMs)
                    obj.put("expiresAtMs", entry.expiresAtMs)
                    val streamsArr = JSONArray()
                    entry.streams.forEach { s ->
                        val so = JSONObject()
                        so.put("label", s.label)
                        so.put("url", s.url)
                        so.put("refererUrl", s.refererUrl)
                        so.put("originUrl", s.originUrl)
                        so.put("userAgent", s.userAgent)
                        so.put("isVerified", s.isVerified)
                        if (s.subtitleTracks.isNotEmpty()) {
                            val subsArr = JSONArray()
                            s.subtitleTracks.take(4).forEach { sub ->
                                subsArr.put(
                                    JSONObject()
                                        .put("url", sub.url)
                                        .put("language", sub.language)
                                        .put("label", sub.label)
                                        .put("mimeType", sub.mimeType)
                                )
                            }
                            so.put("subtitles", subsArr)
                        }
                        streamsArr.put(so)
                    }
                    obj.put("streams", streamsArr)
                    arr.put(obj)
                }
            sp.edit().putString(KEY_ENTRIES_JSON, arr.toString()).apply()
        }
    }
}

/**
 * Motor Cloud-API + Sandbox JS 2.0 + Caché Cero-Espera para extracción rápida de video sin WebView:
 * - Resuelve almacenamiento directo en la nube (Pixeldrain, Google Drive, MediaFire, Dropbox, Archive.org).
 * - Resuelve protocolos CDN/API modernos (BunnyCDN Stream, Vimeo config, MixDrop MDCore, VidMoly,
 *   StreamRuby, MegaCloud/RabbitStream, Embed.su, VidLink, VidSrc v2/xyz y PlayerJS multi-calidad).
 * - Ejecuta scripts ofuscados en `NativeJsSandbox` 2.0 interceptando llamadas dinámicas `fetch`/`XHR`
 *   y consultando el endpoint resultante vía OkHttp al instante.
 * - Compite múltiples embeds en paralelo (`resolveFastestDirectStreams`) devolviendo el primer stream
 *   reproducible al momento y guardándolo en `ResolvedStreamCache`.
 */
class CloudDirectExtractionEngine(
    private val fetcher: WebPageFetcher
) {
    /**
     * Compite en paralelo hasta [maxRaced] candidatos embed y devuelve los streams directos más rápidos,
     * consultando primero [ResolvedStreamCache] para respuesta en < 5 ms.
     */
    suspend fun resolveFastestDirectStreams(
        candidates: List<ExtractedStream>,
        detailUrl: String,
        useDesktopMode: Boolean = true,
        maxRaced: Int = 3
    ): List<ExtractedStream> = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) return@withContext emptyList()

        // 0. Respuesta instantánea si cualquiera de los candidatos ya está en caché directa
        val cachedHits = candidates.flatMap { cand ->
            if (cand.isDirectMedia) listOf(cand) else ResolvedStreamCache.get(cand.url)
        }
        if (cachedHits.any { it.isDirectMedia }) {
            val rankedCached = VideoStreamExtractor.rankAndDeduplicateStreams(cachedHits)
            rankedCached.firstOrNull { it.isDirectMedia }?.let {
                fetcher.prewarmConnection(it.url, it.refererUrl.ifBlank { detailUrl })
            }
            return@withContext rankedCached
        }

        val embedTargets = candidates
            .filter { !it.isDirectMedia && it.url.startsWith("http", ignoreCase = true) }
            .distinctBy { it.url }
            .take(maxRaced.coerceIn(1, 4))
        if (embedTargets.isEmpty()) return@withContext emptyList()

        val collected = mutableListOf<ExtractedStream>()
        val resultChannel = Channel<Pair<ExtractedStream, List<ExtractedStream>>>(capacity = embedTargets.size)

        coroutineScope {
            val jobs = embedTargets.map { target ->
                launch {
                    val found = runCatching {
                        VideoStreamExtractor(fetcher).resolveSingleEmbedOption(
                            embedUrl = target.url,
                            refererUrl = target.refererUrl.ifBlank { detailUrl },
                            labelPrefix = target.label,
                            useDesktopMode = useDesktopMode,
                            rootPageUrl = detailUrl
                        )
                    }.getOrDefault(emptyList())
                    if (found.any { it.isDirectMedia }) {
                        ResolvedStreamCache.put(target.url, found)
                    }
                    resultChannel.trySend(target to found)
                }
            }

            var completed = 0
            var directCount = 0
            var firstDirectMs = 0L
            val startedMs = System.currentTimeMillis()
            while (completed < embedTargets.size) {
                val now = System.currentTimeMillis()
                val waitMs = when {
                    directCount >= 2 -> 0L
                    // Primer directo: salir YA (antes esperaba 75ms extra por si
                    // aparecía otro; ese detalle retrasaba cada arranque).
                    directCount == 1 -> 0L
                    else -> (3_500L - (now - startedMs)).coerceAtLeast(0L)
                }
                if (waitMs <= 0L) break
                val packet = withTimeoutOrNull(waitMs) { resultChannel.receive() } ?: break
                completed++
                val direct = packet.second.filter { it.isDirectMedia }
                if (direct.isNotEmpty()) {
                    collected.addAll(direct)
                    directCount += direct.size
                    if (firstDirectMs == 0L) firstDirectMs = System.currentTimeMillis()
                }
            }
            while (true) {
                val buffered = resultChannel.tryReceive().getOrNull() ?: break
                collected.addAll(buffered.second.filter { it.isDirectMedia })
            }
            jobs.forEach { it.cancel() }
            resultChannel.close()
        }

        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(collected)
        ranked.firstOrNull { it.isDirectMedia }?.let { direct ->
            fetcher.prewarmConnection(direct.url, direct.refererUrl.ifBlank { detailUrl })
        }
        ranked
    }

    /**
     * Resuelve por protocolo/API directa sin WebView a partir de una URL embed o nube.
     */
    suspend fun tryExtractDirectByProtocol(
        embedUrl: String,
        refererUrl: String,
        labelPrefix: String,
        useDesktopMode: Boolean = true
    ): List<ExtractedStream> = withContext(Dispatchers.IO) {
        val cleanUrl = MediaUrlSanitizer.sanitizeMediaUrl(embedUrl)
        if (!cleanUrl.startsWith("http", ignoreCase = true)) return@withContext emptyList()

        // 0. Hit instantáneo en caché persistente/RAM
        val cached = ResolvedStreamCache.get(cleanUrl)
        if (cached.isNotEmpty()) return@withContext cached

        val out = mutableListOf<ExtractedStream>()
        val seen = HashSet<String>()
        val host = extractHost(cleanUrl).lowercase()
        val origin = extractOrigin(cleanUrl)

        try {
            when {
                // 1. Pixeldrain (/u/{id} o /file/{id} -> /api/file/{id}?download)
                host.contains("pixeldrain.com") || host.contains("pixeldrain.net") -> {
                    extractPixeldrain(cleanUrl, refererUrl, labelPrefix, out, seen)
                }
                // 2. Dropbox (?dl=0 -> ?raw=1)
                host.contains("dropbox.com") -> {
                    extractDropbox(cleanUrl, refererUrl, labelPrefix, out, seen)
                }
                // 3. Google Drive (/file/d/{id} o ?id={id})
                host.contains("drive.google.com") || host.contains("drive.usercontent.google.com") -> {
                    extractGoogleDrive(cleanUrl, labelPrefix, out, seen)
                }
                // 4. MediaFire (/file/{id}/...)
                host.contains("mediafire.com") -> {
                    extractMediaFire(cleanUrl, labelPrefix, out, seen)
                }
                // 5. Internet Archive (/details/{id} -> /metadata/{id})
                host.contains("archive.org") && cleanUrl.contains("/details/", ignoreCase = true) -> {
                    extractArchiveMetadata(cleanUrl, labelPrefix, out, seen)
                }
                // 6. BunnyCDN Stream (iframe.mediadelivery.net / video.bunnycdn.com)
                host.contains("mediadelivery.net") || host.contains("bunnycdn.com") -> {
                    extractBunnyStream(cleanUrl, refererUrl, labelPrefix, out, seen)
                }
                // 7. Vimeo Player Config API
                host.contains("player.vimeo.com") || host.contains("vimeo.com") -> {
                    extractVimeoConfig(cleanUrl, refererUrl, labelPrefix, out, seen)
                }
                // 8. MegaCloud / RabbitStream / Dokicloud / VidCloud AJAX API
                host.contains("megacloud") || host.contains("rabbitstream") ||
                    host.contains("dokicloud") || host.contains("vidcloud") -> {
                    extractMegaCloudApi(cleanUrl, origin, refererUrl, labelPrefix, out, seen)
                }
                // 9. Embed.su native vConfig -> /api/e/{hash}
                host.contains("embed.su") -> {
                    extractEmbedSuApi(cleanUrl, origin, refererUrl, labelPrefix, out, seen)
                }
                // 10. VidLink.pro native API
                host.contains("vidlink.pro") -> {
                    extractVidLinkApi(cleanUrl, origin, refererUrl, labelPrefix, out, seen)
                }
                // 11. VidSrc (vidsrc.cc / vidsrc.xyz / vidsrc.me / vidsrc.net / vidsrc.in)
                host.contains("vidsrc.") -> {
                    extractVidSrcApi(cleanUrl, origin, refererUrl, labelPrefix, out, seen)
                }
                // 12. AutoEmbed / MultiEmbed / 2Embed universal IMDb resolvers
                host.contains("autoembed") || host.contains("multiembed") ||
                    host.contains("streamingnow") || host.contains("2embed") -> {
                    extractAutoEmbedOrMultiEmbedApi(cleanUrl, origin, refererUrl, labelPrefix, out, seen)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }

        if (out.any { it.isDirectMedia }) {
            ResolvedStreamCache.put(cleanUrl, out)
        }
        out
    }

    /**
     * Extrae flujos desde HTML/JS ya descargado de una página embed usando patrones modernos
     * (MixDrop MDCore, VidMoly, StreamRuby, PlayerJS multi-calidad, BunnyCDN) + Sandbox JS 2.0
     * con ejecución automática de llamadas dinámicas `fetch`/`XMLHttpRequest`/`$.post` interceptadas.
     */
    suspend fun extractFromPagePayload(
        pageUrl: String,
        refererUrl: String,
        rawHtml: String,
        labelPrefix: String,
        useDesktopMode: Boolean = true,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        if (rawHtml.isBlank()) return
        val host = extractHost(pageUrl).lowercase()
        val origin = extractOrigin(pageUrl)
        val trimmedRaw = rawHtml.trimStart()
        if ((trimmedRaw.startsWith("{") || trimmedRaw.startsWith("[")) && !trimmedRaw.startsWith("<")) {
            parseStandardSourcesJson(rawHtml, pageUrl, origin, "$labelPrefix · API").forEach { s ->
                addDirectStreamIfValid(
                    url = s.url,
                    label = s.label,
                    refererUrl = s.refererUrl.ifBlank { pageUrl },
                    originUrl = s.originUrl.ifBlank { origin },
                    subtitles = s.subtitleTracks,
                    out = out,
                    seen = seen
                )
            }
            if (out.any { it.isDirectMedia }) return
        }
        val unpackedPayloads = VideoStreamExtractor.extractUnpackedJsPayloads(rawHtml)
        val allTexts = listOf(rawHtml) + unpackedPayloads

        // A. MixDrop (MDCore.wurl / MDCore.vfile / MDCore.furl)
        if (isMixDropHost(host) || rawHtml.contains("MDCore", ignoreCase = true)) {
            allTexts.forEach { text ->
                MIXDROP_WURL_REGEX.findAll(text).forEach { m ->
                    val resolved = normalizeProtocolUrl(m.groupValues[1], pageUrl)
                    addDirectStreamIfValid(
                        url = resolved,
                        label = "MixDrop · $labelPrefix",
                        refererUrl = pageUrl,
                        originUrl = origin,
                        out = out,
                        seen = seen
                    )
                }
            }
        }

        // B. PlayerJS multi-calidad `[1080p]url,[720p]url`, fuentes directas y <video>/<source>/[data-*] en cualquier servidor
        val tagPrefix = when {
            host.contains("vidmoly") -> "VidMoly"
            host.contains("ruby") -> "StreamRuby"
            else -> "Cloud HD"
        }
        allTexts.forEach { text ->
            extractPlayerJsMultiQuality(text, pageUrl, origin, labelPrefix, out, seen)
            val normalizedText = VideoStreamExtractor.unescapeMediaPayload(text)
            SOURCES_MEDIA_REGEX.findAll(normalizedText).forEach { m ->
                val resolved = VideoStreamExtractor.cleanMediaUrl(m.groupValues[1], pageUrl)
                addDirectStreamIfValid(
                    url = resolved,
                    label = "$tagPrefix · $labelPrefix",
                    refererUrl = pageUrl,
                    originUrl = origin,
                    out = out,
                    seen = seen
                )
            }
        }

        // C. BunnyCDN iframe.mediadelivery.net embedded HTML fallback
        if (host.contains("mediadelivery.net") || host.contains("bunnycdn.com")) {
            BUNNY_PLAYLIST_REGEX.findAll(rawHtml).forEach { m ->
                val resolved = VideoStreamExtractor.cleanMediaUrl(m.value, pageUrl)
                addDirectStreamIfValid(
                    url = resolved,
                    label = "BunnyCDN HLS · $labelPrefix",
                    refererUrl = pageUrl,
                    originUrl = origin,
                    out = out,
                    seen = seen
                )
            }
        }

        // D. Sandbox JS 2.0 + DOM media attrs + External player config scripts + fetch/XHR replay
        if (out.none { it.isDirectMedia }) {
            val doc = runCatching { Jsoup.parse(rawHtml, pageUrl) }.getOrNull()
            val pageSubs = NativeMediaIntegrityGuard.extractSubtitlesFromHtml(rawHtml, pageUrl)
            doc?.select("video[src], video[data-src], video[data-hls], video[data-mp4], source[src], source[data-src], [data-hls], [data-mp4], [data-stream], [data-file]")
                ?.forEach { el ->
                    val candidateAttr = listOf("src", "data-hls", "data-mp4", "data-stream", "data-file", "data-src")
                        .firstNotNullOfOrNull { attr ->
                            val rawVal = el.absUrl(attr).ifBlank { el.attr(attr) }.trim()
                            rawVal.takeIf { it.isNotBlank() }
                        }.orEmpty()
                    val resolved = VideoStreamExtractor.cleanMediaUrl(candidateAttr, pageUrl)
                    if (VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl(resolved, fromExplicitPlayerField = true)) {
                        addDirectStreamIfValid(
                            url = resolved,
                            label = VideoStreamExtractor.streamLabelForUrl(resolved, "$labelPrefix · DOM"),
                            refererUrl = pageUrl,
                            originUrl = origin,
                            subtitles = pageSubs,
                            out = out,
                            seen = seen
                        )
                    }
                }
            val candidateScripts = buildList {
                unpackedPayloads.take(3).forEach { if (it.length in 30..120_000) add(it) }
                doc?.select("script:not([src])")?.forEach { sc ->
                    val code = sc.data().ifBlank { sc.html() }.trim()
                    if (code.length in 40..120_000 && looksLikePlayerOrApiScript(code)) {
                        add(code)
                    }
                }
            }.distinct().take(4).toMutableList()

            if (out.none { it.isDirectMedia } && doc != null) {
                val externalConfigScripts = doc.select("script[src]")
                    .mapNotNull { sc ->
                        val src = sc.absUrl("src").ifBlank { resolveUrlSafely(pageUrl, sc.attr("src")) }
                        src.takeIf {
                            it.startsWith("http", true) &&
                                !VideoStreamExtractor.isAdOrTrackerUrl(it) &&
                                isLikelyPlayerConfigScriptUrl(it)
                        }
                    }
                    .distinct()
                    .take(2)
                for (scriptUrl in externalConfigScripts) {
                    val scriptBody = runCatching {
                        fetcher.fetchWithHeaders(
                            scriptUrl,
                            mapOf(
                                "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                                "Referer" to pageUrl
                            )
                        )
                    }.getOrNull().orEmpty()
                    if (scriptBody.isNotBlank() && scriptBody.length <= 160_000) {
                        val unescapedScript = VideoStreamExtractor.unescapeMediaPayload(scriptBody)
                        extractPlayerJsMultiQuality(unescapedScript, pageUrl, origin, labelPrefix, out, seen, pageSubs)
                        DIRECT_URL_SCAN_REGEX.findAll(unescapedScript).forEach { m ->
                            val resolved = VideoStreamExtractor.cleanMediaUrl(m.value, pageUrl)
                            addDirectStreamIfValid(
                                url = resolved,
                                label = VideoStreamExtractor.streamLabelForUrl(resolved, "$labelPrefix · Config JS"),
                                refererUrl = pageUrl,
                                originUrl = origin,
                                subtitles = pageSubs,
                                out = out,
                                seen = seen
                            )
                        }
                        if (out.none { it.isDirectMedia } && looksLikePlayerOrApiScript(scriptBody)) {
                            candidateScripts.add(scriptBody)
                        }
                    }
                    if (out.any { it.isDirectMedia }) break
                }
            }

            val interceptedCalls = mutableListOf<InterceptedJsRequest>()
            if (out.none { it.isDirectMedia }) {
                for (script in candidateScripts.distinct().take(5)) {
                    val res = NativeJsSandbox.extractWithInterceptedRequests(script)
                    res.outputs.forEach { captured ->
                        val normalizedCaptured = VideoStreamExtractor.unescapeMediaPayload(captured)
                        extractPlayerJsMultiQuality(normalizedCaptured, pageUrl, origin, labelPrefix, out, seen, pageSubs)
                        DIRECT_URL_SCAN_REGEX.findAll(normalizedCaptured).forEach { m ->
                            val resolved = VideoStreamExtractor.cleanMediaUrl(m.value, pageUrl)
                            addDirectStreamIfValid(
                                url = resolved,
                                label = VideoStreamExtractor.streamLabelForUrl(resolved, "$labelPrefix · Sandbox HD"),
                                refererUrl = pageUrl,
                                originUrl = origin,
                                subtitles = pageSubs,
                                out = out,
                                seen = seen
                            )
                        }
                    }
                    interceptedCalls.addAll(res.interceptedRequests)
                }
            }

            // E. Ejecuta llamadas dinámicas fetch/XHR/$.post interceptadas hacia APIs de video sin WebView
            if (out.none { it.isDirectMedia } && interceptedCalls.isNotEmpty()) {
                val apiTargets = interceptedCalls
                    .mapNotNull { req ->
                        val full = resolveUrlSafely(pageUrl, req.url)
                        if (full.startsWith("http", true) && !VideoStreamExtractor.isAdOrTrackerUrl(full) && looksLikeVideoApiEndpoint(full)) {
                            req.copy(url = full)
                        } else null
                    }
                    .distinctBy { "${it.method}:${it.url}" }
                    .take(2)

                for (req in apiTargets) {
                    val apiBody = runCatching {
                        when {
                            req.method.equals("POST", ignoreCase = true) && req.body.trimStart().startsWith("{") -> {
                                fetcher.postJson(
                                    url = req.url,
                                    jsonBody = req.body,
                                    headers = mapOf(
                                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                                        "Referer" to pageUrl,
                                        "Origin" to origin,
                                        "X-Requested-With" to "XMLHttpRequest",
                                        "Accept" to "application/json, text/plain, */*"
                                    )
                                )
                            }
                            req.method.equals("POST", ignoreCase = true) && req.body.isNotBlank() -> {
                                val formMap = parseSimpleFormPairs(req.body)
                                fetcher.postForm(
                                    url = req.url,
                                    formParams = formMap,
                                    useDesktopMode = useDesktopMode,
                                    referer = pageUrl
                                )
                            }
                            else -> {
                                fetcher.fetchWithHeaders(
                                    url = req.url,
                                    headers = mapOf(
                                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                                        "Referer" to pageUrl,
                                        "Origin" to origin,
                                        "X-Requested-With" to "XMLHttpRequest",
                                        "Accept" to "application/json, text/plain, */*"
                                    )
                                )
                            }
                        }
                    }.getOrNull().orEmpty()
                    if (apiBody.isNotBlank()) {
                        val parsedJson = parseStandardSourcesJson(apiBody, pageUrl, origin, "$labelPrefix · API HD")
                        parsedJson.forEach { s ->
                            addDirectStreamIfValid(
                                url = s.url,
                                label = s.label,
                                refererUrl = s.refererUrl.ifBlank { pageUrl },
                                originUrl = s.originUrl.ifBlank { origin },
                                subtitles = (pageSubs + s.subtitleTracks).distinctBy { it.url },
                                out = out,
                                seen = seen
                            )
                        }
                        if (out.none { it.isDirectMedia }) {
                            val apiSubs = NativeMediaIntegrityGuard.extractSubtitlesFromHtml(apiBody, req.url)
                            val combinedSubs = (pageSubs + apiSubs).distinctBy { it.url }
                            val normalized = VideoStreamExtractor.unescapeMediaPayload(apiBody)
                            DIRECT_URL_SCAN_REGEX.findAll(normalized).forEach { m ->
                                val resolved = VideoStreamExtractor.cleanMediaUrl(m.value, req.url)
                                addDirectStreamIfValid(
                                    url = resolved,
                                    label = VideoStreamExtractor.streamLabelForUrl(resolved, "$labelPrefix · API HD"),
                                    refererUrl = pageUrl,
                                    originUrl = origin,
                                    subtitles = combinedSubs,
                                    out = out,
                                    seen = seen
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun extractPixeldrain(
        pageUrl: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val fileId = PIXELDRAIN_ID_REGEX.find(pageUrl)?.groupValues?.getOrNull(1).orEmpty()
        if (fileId.isBlank()) return
        val infoJson = runCatching {
            fetcher.fetchWithHeaders(
                "https://pixeldrain.com/api/file/$fileId/info",
                mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Accept" to "application/json")
            )
        }.getOrNull().orEmpty()
        val ok = infoJson.isBlank() || runCatching { JSONObject(infoJson).optBoolean("success", true) }.getOrDefault(true)
        if (!ok) return
        val direct = "https://pixeldrain.com/api/file/$fileId?download"
        addDirectStreamIfValid(
            url = direct,
            label = "Pixeldrain HD · $labelPrefix",
            refererUrl = refererUrl.ifBlank { "https://pixeldrain.com/" },
            originUrl = "https://pixeldrain.com",
            out = out,
            seen = seen
        )
    }

    private fun extractDropbox(
        pageUrl: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val rawUrl = when {
            pageUrl.contains("dl=0", ignoreCase = true) -> pageUrl.replace("dl=0", "raw=1", ignoreCase = true)
            pageUrl.contains("dl=1", ignoreCase = true) -> pageUrl.replace("dl=1", "raw=1", ignoreCase = true)
            pageUrl.contains("raw=1", ignoreCase = true) -> pageUrl
            pageUrl.contains("?") -> "$pageUrl&raw=1"
            else -> "$pageUrl?raw=1"
        }
        addDirectStreamIfValid(
            url = rawUrl,
            label = "Dropbox Directo · $labelPrefix",
            refererUrl = refererUrl.ifBlank { "https://www.dropbox.com/" },
            originUrl = "https://www.dropbox.com",
            out = out,
            seen = seen
        )
    }

    private suspend fun extractGoogleDrive(
        pageUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val fileId = GDRIVE_ID_REGEX.find(pageUrl)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }.orEmpty()
        if (fileId.isBlank()) return
        val directConfirmUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t"
        val html = runCatching {
            fetcher.fetchWithHeaders(
                "https://drive.google.com/uc?export=download&id=$fileId",
                mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
            )
        }.getOrNull().orEmpty()
        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull()
        val inputConfirm = doc?.selectFirst("input[name=confirm]")?.attr("value")?.trim().orEmpty()
        val inputUuid = doc?.selectFirst("input[name=uuid]")?.attr("value")?.trim().orEmpty()
        val confirm = inputConfirm.ifBlank { GDRIVE_CONFIRM_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty() }
        val uuid = inputUuid.ifBlank { GDRIVE_UUID_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty() }
        val finalUrl = if (confirm.isNotBlank()) {
            buildString {
                append("https://drive.usercontent.google.com/download?id=").append(fileId)
                append("&export=download&confirm=").append(confirm)
                if (uuid.isNotBlank()) append("&uuid=").append(uuid)
            }
        } else {
            directConfirmUrl
        }
        addDirectStreamIfValid(
            url = finalUrl,
            label = "Google Drive HD · $labelPrefix",
            refererUrl = "https://drive.google.com/",
            originUrl = "https://drive.google.com",
            out = out,
            seen = seen
        )
    }

    private suspend fun extractMediaFire(
        pageUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Referer" to pageUrl)
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return
        val doc = Jsoup.parse(html, pageUrl)
        val dlBtn = doc.selectFirst("a#downloadButton[href], a.input[href*='download'], a[aria-label='Download file'][href]")
            ?.absUrl("href")
            ?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: MEDIAFIRE_DL_REGEX.find(html)?.value
        if (!dlBtn.isNullOrBlank()) {
            addDirectStreamIfValid(
                url = dlBtn,
                label = "MediaFire HD · $labelPrefix",
                refererUrl = pageUrl,
                originUrl = "https://www.mediafire.com",
                out = out,
                seen = seen
            )
        }
    }

    private suspend fun extractArchiveMetadata(
        pageUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val identifier = pageUrl.substringAfter("/details/", "").substringBefore("/").substringBefore("?").trim()
        if (identifier.isBlank()) return
        val rawJson = runCatching {
            fetcher.fetchWithHeaders(
                "https://archive.org/metadata/$identifier",
                mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Accept" to "application/json")
            )
        }.getOrNull().orEmpty()
        if (rawJson.isBlank()) return
        runCatching {
            val files = JSONObject(rawJson).optJSONArray("files") ?: return
            val videoCandidates = mutableListOf<Pair<String, Long>>()
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name").trim()
                val lc = name.lowercase()
                if ((lc.endsWith(".mp4") || lc.endsWith(".mkv") || lc.endsWith(".webm")) &&
                    !lc.contains("sample") && !lc.contains("trailer")
                ) {
                    val size = f.optString("size").toLongOrNull() ?: 0L
                    videoCandidates.add(name to size)
                }
            }
            videoCandidates.sortedByDescending { it.second }.take(2).forEach { (name, _) ->
                val encodedName = name.split("/").joinToString("/") { part ->
                    java.net.URLEncoder.encode(part, "UTF-8").replace("+", "%20")
                }
                val direct = "https://archive.org/download/$identifier/$encodedName"
                addDirectStreamIfValid(
                    url = direct,
                    label = "Archive HD · $labelPrefix",
                    refererUrl = "https://archive.org/",
                    originUrl = "https://archive.org",
                    out = out,
                    seen = seen
                )
            }
        }
    }

    private suspend fun extractBunnyStream(
        pageUrl: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { "https://iframe.mediadelivery.net/" }
                )
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return
        val subs = NativeMediaIntegrityGuard.extractSubtitlesFromHtml(html, pageUrl)
        BUNNY_PLAYLIST_REGEX.findAll(html).forEach { m ->
            addDirectStreamIfValid(
                url = m.value,
                label = "BunnyCDN HLS · $labelPrefix",
                refererUrl = pageUrl,
                originUrl = extractOrigin(pageUrl),
                subtitles = subs,
                out = out,
                seen = seen
            )
        }
        BUNNY_MP4_REGEX.findAll(html).forEach { m ->
            addDirectStreamIfValid(
                url = m.value,
                label = "BunnyCDN MP4 · $labelPrefix",
                refererUrl = pageUrl,
                originUrl = extractOrigin(pageUrl),
                subtitles = subs,
                out = out,
                seen = seen
            )
        }
    }

    private suspend fun extractVimeoConfig(
        pageUrl: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val videoId = VIMEO_ID_REGEX.find(pageUrl)?.groupValues?.getOrNull(1).orEmpty()
        if (videoId.isBlank()) return
        val cfgRaw = runCatching {
            fetcher.fetchWithHeaders(
                "https://player.vimeo.com/video/$videoId/config",
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { "https://vimeo.com/" },
                    "Accept" to "application/json"
                )
            )
        }.getOrNull().orEmpty()
        if (cfgRaw.isBlank()) return
        runCatching {
            val files = JSONObject(cfgRaw).optJSONObject("request")?.optJSONObject("files") ?: return
            val hlsCdns = files.optJSONObject("hls")?.optJSONObject("cdns")
            if (hlsCdns != null) {
                val keys = hlsCdns.keys()
                while (keys.hasNext()) {
                    val cdnObj = hlsCdns.optJSONObject(keys.next()) ?: continue
                    val u = cdnObj.optString("url").trim()
                    if (u.startsWith("http", true)) {
                        addDirectStreamIfValid(
                            url = u,
                            label = "Vimeo HLS · $labelPrefix",
                            refererUrl = "https://player.vimeo.com/",
                            originUrl = "https://player.vimeo.com",
                            out = out,
                            seen = seen
                        )
                    }
                }
            }
            val prog = files.optJSONArray("progressive")
            if (prog != null) {
                val bestList = (0 until prog.length()).mapNotNull { i ->
                    val o = prog.optJSONObject(i) ?: return@mapNotNull null
                    val u = o.optString("url").trim()
                    val h = o.optInt("height", 0)
                    if (u.startsWith("http", true)) h to u else null
                }.sortedByDescending { it.first }
                bestList.take(2).forEach { (h, u) ->
                    addDirectStreamIfValid(
                        url = u,
                        label = "Vimeo ${h}p · $labelPrefix",
                        refererUrl = "https://player.vimeo.com/",
                        originUrl = "https://player.vimeo.com",
                        out = out,
                        seen = seen
                    )
                }
            }
        }
    }

    private suspend fun extractMegaCloudApi(
        pageUrl: String,
        origin: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val embedId = pageUrl.substringBefore("?").trimEnd('/').substringAfterLast("/")
        if (embedId.length < 4 || origin.isBlank()) return
        val endpoints = listOf(
            "$origin/embed-2/v2/e-1/getSources?id=$embedId",
            "$origin/embed-2/ajax/e-1/getSources?id=$embedId",
            "$origin/ajax/embed-6-v2/getSources?id=$embedId"
        )
        for (ep in endpoints) {
            val body = runCatching {
                fetcher.fetchWithHeaders(
                    ep,
                    mapOf(
                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                        "Referer" to pageUrl,
                        "Origin" to origin,
                        "X-Requested-With" to "XMLHttpRequest",
                        "Accept" to "application/json"
                    )
                )
            }.getOrNull().orEmpty()
            if (body.isBlank() || !body.trimStart().startsWith("{")) continue
            val parsed = parseStandardSourcesJson(body, pageUrl, origin, "MegaCloud · $labelPrefix")
            if (parsed.isNotEmpty()) {
                parsed.forEach { s -> if (seen.add(s.url)) out.add(s) }
                return
            }
        }
    }

    private suspend fun extractEmbedSuApi(
        pageUrl: String,
        origin: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { origin }
                )
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return
        val vConfigMatch = EMBED_SU_VCONFIG_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
        if (vConfigMatch.isBlank()) return
        val decodedConfig = decodeBase64Flexible(vConfigMatch) ?: return
        val cfgObj = runCatching { JSONObject(decodedConfig) }.getOrNull() ?: return
        val hashToken = cfgObj.optString("hash").trim()
        if (hashToken.isBlank()) return
        val firstDecode = decodeBase64Flexible(hashToken) ?: return
        val serverHashes = runCatching {
            val arr = JSONArray(firstDecode)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("hash")?.takeIf { h -> h.isNotBlank() } }
        }.getOrElse {
            firstDecode.split(".").map { it.reversed() }.mapNotNull { part ->
                val sub = decodeBase64Flexible(part)
                runCatching { JSONArray(sub) }.getOrNull()?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("hash")?.takeIf { h -> h.isNotBlank() } }
                }
            }.flatten()
        }
        for (srvHash in serverHashes.take(3)) {
            val apiUrl = "$origin/api/e/$srvHash"
            val apiJson = runCatching {
                fetcher.fetchWithHeaders(
                    apiUrl,
                    mapOf(
                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                        "Referer" to pageUrl,
                        "Origin" to origin,
                        "Accept" to "application/json"
                    )
                )
            }.getOrNull().orEmpty()
            if (apiJson.isBlank()) continue
            val parsed = parseStandardSourcesJson(apiJson, pageUrl, origin, "EmbedSu · $labelPrefix")
            parsed.forEach { s -> if (seen.add(s.url)) out.add(s) }
            if (out.any { it.isDirectMedia }) return
        }
    }

    private suspend fun extractVidLinkApi(
        pageUrl: String,
        origin: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { origin }
                )
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return
        parseStandardSourcesJson(html, pageUrl, origin, "VidLink · $labelPrefix").forEach { s ->
            if (seen.add(s.url)) out.add(s)
        }
        if (out.none { it.isDirectMedia }) {
            extractFromPagePayload(pageUrl, refererUrl, html, labelPrefix, true, out, seen)
        }
    }

    private suspend fun extractVidSrcApi(
        pageUrl: String,
        origin: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { origin }
                )
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return

        // 1. Direct JSON/sources embedded in page or scripts
        parseStandardSourcesJson(html, pageUrl, origin, "VidSrc · $labelPrefix").forEach { s ->
            if (seen.add(s.url)) out.add(s)
        }
        if (out.any { it.isDirectMedia }) return

        // 2. VidSrc data-hash / rcp / prorcp iframe chain
        val doc = Jsoup.parse(html, pageUrl)
        val hashes = doc.select("[data-hash]").mapNotNull { it.attr("data-hash").trim().takeIf { h -> h.length >= 6 } }.distinct()
        for (hash in hashes.take(2)) {
            val rcpUrl = "$origin/rcp/$hash"
            val rcpHtml = runCatching {
                fetcher.fetchWithHeaders(
                    rcpUrl,
                    mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Referer" to pageUrl)
                )
            }.getOrNull().orEmpty()
            if (rcpHtml.isBlank()) continue
            val nextPath = VIDSRC_PRORCP_REGEX.find(rcpHtml)?.value
                ?: Jsoup.parse(rcpHtml, rcpUrl).selectFirst("iframe[src]")?.absUrl("src")
            if (!nextPath.isNullOrBlank()) {
                val prorcpUrl = resolveUrlSafely(rcpUrl, nextPath)
                val prorcpHtml = runCatching {
                    fetcher.fetchWithHeaders(
                        prorcpUrl,
                        mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Referer" to rcpUrl)
                    )
                }.getOrNull().orEmpty()
                if (prorcpHtml.isNotBlank()) {
                    parseStandardSourcesJson(prorcpHtml, prorcpUrl, extractOrigin(prorcpUrl), "VidSrc · $labelPrefix").forEach { s ->
                        if (seen.add(s.url)) out.add(s)
                    }
                    if (out.none { it.isDirectMedia }) {
                        extractFromPagePayload(prorcpUrl, rcpUrl, prorcpHtml, labelPrefix, true, out, seen)
                    }
                }
            }
            if (out.any { it.isDirectMedia }) return
        }

        // 3. VidSrc.cc /api/source/{hash}
        val mediaId = VIDSRC_ID_REGEX.find(html)?.groupValues?.getOrNull(1)
        if (!mediaId.isNullOrBlank()) {
            val serversJson = runCatching {
                fetcher.fetchWithHeaders(
                    "$origin/api/episodes/$mediaId/servers?num=&type=",
                    mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Referer" to pageUrl)
                )
            }.getOrNull().orEmpty()
            VIDSRC_HASH_FIELD_REGEX.findAll(serversJson).take(2).forEach { m ->
                val h = m.groupValues[1]
                val srcJson = runCatching {
                    fetcher.fetchWithHeaders(
                        "$origin/api/source/$h",
                        mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA, "Referer" to pageUrl)
                    )
                }.getOrNull().orEmpty()
                parseStandardSourcesJson(srcJson, pageUrl, origin, "VidSrc Pro · $labelPrefix").forEach { s ->
                    if (seen.add(s.url)) out.add(s)
                }
            }
        }
    }

    private suspend fun extractAutoEmbedOrMultiEmbedApi(
        pageUrl: String,
        origin: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val html = runCatching {
            fetcher.fetchWithHeaders(
                pageUrl,
                mapOf(
                    "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                    "Referer" to refererUrl.ifBlank { origin }
                )
            )
        }.getOrNull().orEmpty()
        if (html.isBlank()) return

        parseStandardSourcesJson(html, pageUrl, origin, "$labelPrefix · Universal").forEach { s ->
            if (seen.add(s.url)) out.add(s)
        }
        if (out.any { it.isDirectMedia }) return

        extractFromPagePayload(pageUrl, refererUrl, html, labelPrefix, true, out, seen)
        if (out.any { it.isDirectMedia }) return

        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull() ?: return
        val mirrorUrls = buildList {
            doc.select("iframe[src], iframe[data-src], [data-server], [data-url], [data-link], [data-src]").forEach { el ->
                listOf("src", "data-src", "data-url", "data-link", "data-server").forEach { attr ->
                    val raw = el.absUrl(attr).ifBlank { el.attr(attr) }.trim()
                    if (raw.isNotBlank()) {
                        val resolved = resolveUrlSafely(pageUrl, raw)
                        if (resolved.startsWith("http", true) &&
                            resolved != pageUrl &&
                            !VideoStreamExtractor.isAdOrTrackerUrl(resolved)
                        ) {
                            add(resolved)
                        }
                    }
                }
            }
        }.distinct().take(4)

        for (mirrorUrl in mirrorUrls) {
            val subHtml = runCatching {
                fetcher.fetchWithHeaders(
                    mirrorUrl,
                    mapOf(
                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                        "Referer" to pageUrl,
                        "Origin" to origin
                    )
                )
            }.getOrNull().orEmpty()
            if (subHtml.isNotBlank()) {
                extractFromPagePayload(mirrorUrl, pageUrl, subHtml, labelPrefix, true, out, seen)
                if (out.any { it.isDirectMedia }) return
            }
        }
    }

    internal fun parseStandardSourcesJson(
        rawBody: String,
        refererUrl: String,
        originUrl: String,
        label: String
    ): List<ExtractedStream> {
        if (rawBody.isBlank()) return emptyList()
        val normalized = VideoStreamExtractor.unescapeMediaPayload(rawBody)
        val subs = NativeMediaIntegrityGuard.extractSubtitlesFromHtml(normalized, refererUrl)
        val out = mutableListOf<ExtractedStream>()
        val seen = HashSet<String>()

        fun processJsonObject(root: JSONObject) {
            val dataObj = root.optJSONObject("data")
                ?: root.optJSONObject("stream")
                ?: root.optJSONObject("result")
                ?: root.optJSONObject("response")
                ?: root.optJSONObject("player")
                ?: root
            listOf("playlist", "source", "file", "hls", "mp4", "mpd", "stream", "url", "videoUrl", "video_url").forEach { key ->
                val direct = VideoStreamExtractor.cleanMediaUrl(dataObj.optString(key), refererUrl)
                if (direct.startsWith("http", true) &&
                    VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl(direct, fromExplicitPlayerField = true) &&
                    seen.add(direct)
                ) {
                    out.add(
                        ExtractedStream(
                            label = label,
                            url = direct,
                            isDirectMedia = true,
                            refererUrl = refererUrl,
                            originUrl = originUrl,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA,
                            subtitleTracks = subs
                        )
                    )
                }
            }
            val sourcesArr = dataObj.optJSONArray("sources")
                ?: root.optJSONArray("sources")
                ?: dataObj.optJSONArray("streams")
                ?: root.optJSONArray("streams")
            if (sourcesArr != null) {
                for (i in 0 until sourcesArr.length()) {
                    val item = sourcesArr.optJSONObject(i) ?: continue
                    val u = VideoStreamExtractor.cleanMediaUrl(
                        item.optString("file").ifBlank { item.optString("url") }.ifBlank { item.optString("src") },
                        refererUrl
                    )
                    val q = item.optString("label").ifBlank { item.optString("quality") }.trim()
                    if (u.startsWith("http", true) &&
                        !VideoStreamExtractor.isAdOrTrackerUrl(u) &&
                        !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(u) &&
                        seen.add(u)
                    ) {
                        out.add(
                            ExtractedStream(
                                label = if (q.isNotBlank()) "$label ($q)" else label,
                                url = u,
                                isDirectMedia = true,
                                refererUrl = refererUrl,
                                originUrl = originUrl,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA,
                                subtitleTracks = subs
                            )
                        )
                    }
                }
            }
            val tracksArr = dataObj.optJSONArray("tracks") ?: dataObj.optJSONArray("subtitles") ?: root.optJSONArray("tracks")
            val parsedJsonSubs = mutableListOf<ExtractedSubtitle>()
            if (tracksArr != null) {
                for (i in 0 until tracksArr.length()) {
                    val t = tracksArr.optJSONObject(i) ?: continue
                    val kind = t.optString("kind").lowercase()
                    if (kind.contains("thumb")) continue
                    val su = VideoStreamExtractor.cleanMediaUrl(
                        t.optString("file").ifBlank { t.optString("url") },
                        refererUrl
                    )
                    if (su.startsWith("http", true)) {
                        val lbl = t.optString("label").ifBlank { t.optString("lang") }.ifBlank { "Subtítulo" }
                        parsedJsonSubs.add(
                            ExtractedSubtitle(
                                url = su,
                                language = lbl.take(8).lowercase(),
                                label = lbl,
                                mimeType = if (su.contains(".srt", true)) "application/x-subrip" else "text/vtt"
                            )
                        )
                    }
                }
            }
            if (parsedJsonSubs.isNotEmpty() && out.isNotEmpty()) {
                val mergedSubs = (parsedJsonSubs + subs).distinctBy { it.url }
                val updated = out.map { it.copy(subtitleTracks = mergedSubs) }
                out.clear()
                out.addAll(updated)
            }
        }

        runCatching {
            val trimmed = rawBody.trim()
            when {
                trimmed.startsWith("{") -> processJsonObject(JSONObject(trimmed))
                trimmed.startsWith("[") -> {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        processJsonObject(obj)
                    }
                }
            }
        }

        if (out.isEmpty()) {
            extractPlayerJsMultiQuality(
                text = normalized,
                pageUrl = refererUrl,
                origin = originUrl,
                labelPrefix = label,
                out = out,
                seen = seen,
                subtitles = subs
            )
        }
        if (out.isEmpty()) {
            DIRECT_URL_SCAN_REGEX.findAll(normalized).forEach { m ->
                val resolved = VideoStreamExtractor.cleanMediaUrl(m.value, refererUrl)
                if (resolved.startsWith("http", true) &&
                    VideoStreamExtractor.isDirectVideoUrl(resolved) &&
                    !VideoStreamExtractor.isAdOrTrackerUrl(resolved) &&
                    !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                    seen.add(resolved)
                ) {
                    out.add(
                        ExtractedStream(
                            label = label,
                            url = resolved,
                            isDirectMedia = true,
                            refererUrl = refererUrl,
                            originUrl = originUrl,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA,
                            subtitleTracks = subs
                        )
                    )
                }
            }
        }
        return out
    }

    private fun extractPlayerJsMultiQuality(
        text: String,
        pageUrl: String,
        origin: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>,
        subtitles: List<ExtractedSubtitle> = emptyList()
    ) {
        PLAYERJS_QUALITY_ITEM_REGEX.findAll(text.replace("\\/", "/")).forEach { m ->
            val qLabel = m.groupValues[1].trim()
            val rawUrl = m.groupValues[2].trim()
            val resolved = VideoStreamExtractor.cleanMediaUrl(rawUrl, pageUrl)
            addDirectStreamIfValid(
                url = resolved,
                label = if (qLabel.isNotBlank()) "PlayerJS $qLabel · $labelPrefix" else "PlayerJS · $labelPrefix",
                refererUrl = pageUrl,
                originUrl = origin,
                subtitles = subtitles,
                out = out,
                seen = seen
            )
        }
    }

    private fun addDirectStreamIfValid(
        url: String,
        label: String,
        refererUrl: String,
        originUrl: String,
        subtitles: List<ExtractedSubtitle> = emptyList(),
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        if (!url.startsWith("http", ignoreCase = true)) return
        if (VideoStreamExtractor.isAdOrTrackerUrl(url)) return
        if (VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(url)) return
        if (!MediaUrlSanitizer.isValidPlayableUri(url)) return
        if (seen.add(url)) {
            out.add(
                ExtractedStream(
                    label = label,
                    url = url,
                    isDirectMedia = true,
                    refererUrl = refererUrl,
                    originUrl = originUrl,
                    userAgent = DefaultWebPageFetcher.DESKTOP_UA,
                    subtitleTracks = subtitles
                )
            )
        }
    }

    private fun isLikelyPlayerConfigScriptUrl(url: String): Boolean {
        val lc = url.lowercase().substringBefore("?").substringBefore("#")
        val excludedLibs = listOf(
            "jquery", "bootstrap", "analytics", "gtag", "googletagmanager",
            "hls.min", "hls.js", "video.min", "video.js", "jwplayer",
            "plyr.", "artplayer", "clappr", "shaka-player", "dash.all",
            "ads", "prebid", "popunder"
        )
        if (excludedLibs.any { lc.contains(it) }) return false
        return listOf("player", "embed", "config", "source", "video", "stream", "main", "app", "bundle")
            .any { lc.contains(it) }
    }

    private fun looksLikePlayerOrApiScript(code: String): Boolean {
        val lc = code.lowercase()
        return lc.contains("jwplayer") || lc.contains("playerjs") || lc.contains("clappr") ||
            lc.contains("artplayer") || lc.contains("videojs") || lc.contains("hls") ||
            lc.contains("plyr") || lc.contains("shaka") ||
            lc.contains("mdcore") || lc.contains("atob(") || lc.contains("fetch(") ||
            lc.contains("xmlhttprequest") || lc.contains("eval(function(p,a,c,k,e,d)")
    }

    private fun looksLikeVideoApiEndpoint(url: String): Boolean {
        val lc = url.lowercase()
        return lc.contains("/api/") || lc.contains("getsources") || lc.contains("playlist") ||
            lc.contains("source") || lc.contains("stream") || lc.contains("video") ||
            lc.contains("player") || lc.contains("m3u8") || lc.contains("mp4") ||
            lc.contains("mpd") || lc.contains(".json")
    }

    private fun parseSimpleFormPairs(rawBody: String): Map<String, String> {
        return rawBody.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val k = pair.substring(0, idx).trim()
            val v = pair.substring(idx + 1).trim()
            if (k.isBlank()) null else k to v
        }.toMap()
    }

    private fun isMixDropHost(host: String): Boolean =
        host.contains("mixdrop") || host.contains("mxdrop") || host.contains("m1xdrop") ||
            host.contains("mdy48tn") || host.contains("mdzsmut") || host.contains("mdfx9d")

    private fun normalizeProtocolUrl(raw: String, baseUrl: String): String {
        val trimmed = raw.trim()
        val withProto = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        return VideoStreamExtractor.cleanMediaUrl(withProto, baseUrl)
    }

    private fun decodeBase64Flexible(raw: String): String? {
        val clean = raw.trim().replace('-', '+').replace('_', '/')
        if (clean.length < 4) return null
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        return runCatching {
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun resolveUrlSafely(baseUrl: String, rel: String): String {
        val trimmed = rel.trim()
        if (trimmed.startsWith("//")) return "https:$trimmed"
        if (trimmed.startsWith("http", ignoreCase = true)) return trimmed
        return runCatching { URI(baseUrl).resolve(trimmed).toString() }.getOrDefault("")
    }

    private fun extractOrigin(url: String): String =
        runCatching {
            val u = URI(url)
            if (u.scheme != null && u.host != null) {
                val port = if (u.port != -1) ":${u.port}" else ""
                "${u.scheme}://${u.host}$port"
            } else ""
        }.getOrDefault("")

    private fun extractHost(url: String): String =
        runCatching { URI(url).host.orEmpty() }.getOrDefault("")

    companion object {
        private val PIXELDRAIN_ID_REGEX = Regex("""pixeldrain\.(?:com|net)/(?:u|file)/([A-Za-z0-9_-]{4,24})""", RegexOption.IGNORE_CASE)
        private val GDRIVE_ID_REGEX = Regex("""(?:/file/d/|/d/|[?&]id=)([A-Za-z0-9_-]{18,64})""", RegexOption.IGNORE_CASE)
        private val GDRIVE_CONFIRM_REGEX = Regex("""confirm=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        private val GDRIVE_UUID_REGEX = Regex("""uuid=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        private val MEDIAFIRE_DL_REGEX = Regex("""https?://download\d*\.mediafire\.com/[^\s"'<>]+""", RegexOption.IGNORE_CASE)
        private val VIMEO_ID_REGEX = Regex("""vimeo\.com/(?:video/)?(\d{5,14})""", RegexOption.IGNORE_CASE)
        private val BUNNY_PLAYLIST_REGEX = Regex("""https?://[^\s"'<>]+/playlist\.m3u8[^\s"'<>]*""", RegexOption.IGNORE_CASE)
        private val BUNNY_MP4_REGEX = Regex("""https?://[^\s"'<>]+/play_\d+p\.mp4[^\s"'<>]*""", RegexOption.IGNORE_CASE)
        private val MIXDROP_WURL_REGEX = Regex("""MDCore\.(?:wurl|vfile|furl)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val SOURCES_MEDIA_REGEX = Regex("""(?:file|src|source|hls|url)\s*[:=]\s*["'](https?://[^"']+\.(?:m3u8|mp4|mpd|webm|mkv)(?:[^"']*)?)["']""", RegexOption.IGNORE_CASE)
        private val PLAYERJS_QUALITY_ITEM_REGEX = Regex("""\[([0-9]{3,4}p|4K|HD|SD|Auto)](https?://[^,\s"'<>]+)""", RegexOption.IGNORE_CASE)
        private val DIRECT_URL_SCAN_REGEX = Regex("""https?://[^\s"'<>\\,\[\]]+?\.(?:m3u8|mp4|mpd|webm|mkv)(?:\?[^\s"'<>\\,\[\]]*)?""", RegexOption.IGNORE_CASE)
        private val EMBED_SU_VCONFIG_REGEX = Regex("""vConfig\s*=\s*JSON\.parse\(\s*atob\(\s*["']([^"']+)["']""")
        private val VIDSRC_PRORCP_REGEX = Regex("""/(?:prorcp|srcrcp)/[A-Za-z0-9_=-]+""", RegexOption.IGNORE_CASE)
        private val VIDSRC_ID_REGEX = Regex("""data-id\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val VIDSRC_HASH_FIELD_REGEX = Regex(""""hash"\s*:\s*"([^"]+)"""")
    }
}
