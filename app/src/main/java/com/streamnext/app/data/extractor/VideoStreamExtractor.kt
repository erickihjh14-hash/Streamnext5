package com.streamnext.app.data.extractor

import android.util.Base64
import com.streamnext.app.data.model.ExtractedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.streamnext.app.player.ResolutionBudget
import com.streamnext.app.player.ResolutionPhase
import com.streamnext.app.player.StreamResolutionBus
import com.streamnext.app.data.extractor.FastApiHostFamily
import com.streamnext.app.data.extractor.StreamWarmupEngine
import com.streamnext.app.data.extractor.StreamWarmupSettings
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class VideoStreamExtractor(
    private val fetcher: WebPageFetcher
) {

    /**
     * Pre-resuelve en segundo plano los servidores mas probables de un titulo
     * (objetivo (a) del plan): para cuando el usuario toque, ya esta en cache
     * y la reproduccion es inmediata. Scope de vida larga: sobrevive a la
     * pantalla, y las reglas de gasto las pone StreamWarmupPlanner.
     */
    private val warmupEngine by lazy {
        StreamWarmupEngine(
            resolver = { embedUrl, refererUrl ->
                // Mismo resolutor recursivo que usa el presente, sin modo
                // escritorio. Es suspend: se llama directo, sin runBlocking.
                val out = mutableListOf<ExtractedStream>()
                runCatching {
                    unwrapEmbedRecursive(
                        embedUrl = embedUrl,
                        refererUrl = refererUrl,
                        labelPrefix = "Prewarm",
                        // MODO ESCRITORIO igual que la reproducción normal: con móvil
                        // el host sirve tokens/UA distintos y la URL cacheada por el
                        // prewarm no reproducía al tocar ("no conecta").
                        useDesktopMode = true,
                        depth = 0,
                        out = out,
                        seen = HashSet(),
                        rootPageUrl = refererUrl,
                        allowWebViewRender = false
                    )
                }
                out
            },
            cacheGet = { ResolvedStreamCache.get(it) },
            cachePut = { url, streams -> ResolvedStreamCache.put(url, streams) }
        )
    }

    /**
     * Contexto de precalentado: GLOBAL al proceso (StreamWarmupSettings), no por
     * instancia. Lo fija MainActivity una vez al arrancar leyendo la conectividad
     * real; mientras nadie lo fije, arranca desactivado y no se quema nada.
     */
    private val warmupContext: StreamWarmupPlanner.WarmupContext
        get() = StreamWarmupSettings.current()

    /** Scope de aplicacion para el precalentado (nunca bloquea al usuario). */
    private val warmupScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /** Fija el contexto de precalentado para TODO el proceso. */
    fun setWarmupContext(context: StreamWarmupPlanner.WarmupContext) {
        StreamWarmupSettings.update(context)
    }

    /** Detecta la conectividad real y autoriza (o no) el precalentado. */
    fun refreshWarmupFromConnectivity(appContext: android.content.Context) {
        StreamWarmupSettings.refreshFromConnectivity(appContext)
    }

    private data class DiscoveredServer(
        val label: String,
        val embedUrl: String,
        val refererUrl: String
    )

    /**
     * Synchronous DOM/script extractor used by the internal web browser to recognize
     * videos and embed players automatically as soon as a web page finishes loading.
     */
    fun extractStreamsFromBrowserHtml(html: String, pageUrl: String): List<ExtractedStream> {
        if (html.isBlank() || !pageUrl.startsWith("http", ignoreCase = true)) return emptyList()
        val rawStreams = mutableListOf<ExtractedStream>()
        val seen = hashSetOf<String>()
        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull() ?: return emptyList()

        collectStaticMediaFromPage(doc, html, pageUrl, rawStreams, seen)

        // Vías profundas sin extensión literal: Vimeo playerConfig, Drive, Telegram, YouTube y metas.
        DeepMediaContentExtractor.extractDeepStreams(html, pageUrl).forEach { s ->
            if (seen.add(s.url)) rawStreams.add(s)
        }

        extractUnpackedJsPayloads(html).forEach { payload ->
            extractMediaUrlsFromText(payload, pageUrl, "Stream Decodificado", rawStreams, seen)
        }

        collectEmbedCandidates(doc, html, pageUrl).take(6).forEachIndexed { idx, candidateUrl ->
            val clean = cleanMediaUrl(candidateUrl, pageUrl)
            if (clean.startsWith("http", true) &&
                !isAdOrTrackerUrl(clean) &&
                !isLikelyWebPageNotEmbed(clean, pageUrl) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(clean) &&
                seen.add(clean)
            ) {
                val isDirect = isDirectVideoUrl(clean)
                rawStreams.add(
                    ExtractedStream(
                        label = streamLabelForUrl(clean, if (isDirect) "Web Directo" else "Reproductor ${idx + 1}"),
                        url = clean,
                        isDirectMedia = isDirect,
                        refererUrl = pageUrl,
                        originUrl = extractOrigin(pageUrl)
                    )
                )
            }
        }

        return rankAndDeduplicateStreams(rawStreams)
    }

    suspend fun extractStreams(
        doc: Document,
        rawHtml: String,
        pageUrl: String,
        useDesktopMode: Boolean,
        budget: ResolutionBudget = ResolutionBudget.forDevice(isLowEnd = false)
    ): List<ExtractedStream> {
        val rawStreams = mutableListOf<ExtractedStream>()
        val seen = hashSetOf<String>()

        // A1: techo global. Sin esto la suma de fases dejaba la búsqueda colgada
        // 15-30 s (spinner infinito). Cada fase consume solo lo que le queda del
        // presupuesto compartido.
        // A3: senal en vivo. El usuario ve por que espera, en vez de un
        // spinner mudo durante 15-30 s.
        StreamResolutionBus.begin(budget.remainingMs())
        if (budget.isExhausted()) return emptyList()

        // 1. Direct media elements, JSON-LD & inline JS media links on the detail/episode page
        collectStaticMediaFromPage(doc, rawHtml, pageUrl, rawStreams, seen)

        // 2. Decode base64 URLs (atob('aHR0c...')) and Dean Edwards p,a,c,k,e,d
        extractUnpackedJsPayloads(rawHtml).forEach { payload ->
            extractMediaUrlsFromText(payload, pageUrl, "Stream Decodificado", rawStreams, seen)
        }

        // 3. Replicate StreamFlix provider-specific server resolvers (Cuevana FastAPI, PoseidonHD2,
        // SoloLatino PoW/Sanctum, FlixLatam dataLink, PelisflixHD, SeriesFlix, Cine24h, CineCalidad, TioAnime, DooPlay)
        val serverCandidates = LinkedHashMap<String, DiscoveredServer>()
        fun addServerCandidate(label: String, url: String, referer: String = pageUrl) {
            val clean = normalizeCandidateUrl(url, pageUrl)
            if (clean.startsWith("http", true) &&
                !isAdOrTrackerUrl(clean) &&
                !isLikelyWebPageNotEmbed(clean, pageUrl)
            ) {
                serverCandidates.putIfAbsent(clean, DiscoveredServer(label.ifBlank { extractHost(clean) }, clean, referer))
            }
        }

        // A1.1: los dos resolvedores de red corren EN PARALELO. Antes eran
        // secuenciales: la via rapida API (2 peticiones) terminaba antes de que
        // el otro resolvedor empezara, y si la API era lenta todo se paraba.
        // TOPADA a la mitad del presupuesto restante y a prueba de fallos: antes
        // se esperaba a que AMBOS terminaran sin techo, y si la fase de
        // proveedores consumía los 20 s, la carrera de embeds nacía con
        // remainingMs=0 (corte inmediato, cero directos, nada reproducía).
        // runCatching por rama: que una reviente ya no tumba a la otra ni al detalle.
        val providerAndAjaxServers = coroutineScope {
            val byProvider = async {
                runCatching { collectProviderSpecificServers(doc, rawHtml, pageUrl, useDesktopMode, budget) }
                    .getOrDefault(emptyList<DiscoveredServer>())
            }
            val byAjax = async {
                runCatching { resolveDooPlayAjaxServers(doc, pageUrl, useDesktopMode) }
                    .getOrDefault(emptyList<String>())
            }
            val providerCapMs = (budget.remainingMs() / 2L).coerceAtLeast(4_000L)
            // Rescate por rama: antes un solo timeout tiraba AMBOS resultados
            // (incluido lo ya descubierto offline). Ahora cada rama tiene su
            // techo y la que termine a tiempo conserva lo suyo.
            val providerResult = withTimeoutOrNull(providerCapMs) { byProvider.await() }
                ?: emptyList()
            val ajaxCapMs = (budget.remainingMs() / 3L).coerceAtLeast(3_000L)
            val ajaxResult = withTimeoutOrNull(ajaxCapMs) { byAjax.await() }
                ?: emptyList()
            if (!byProvider.isCompleted) byProvider.cancel()
            if (!byAjax.isCompleted) byAjax.cancel()
            providerResult to ajaxResult
        }
        providerAndAjaxServers.first.forEach { srv ->
            addServerCandidate(srv.label, srv.embedUrl, srv.refererUrl)
        }
        providerAndAjaxServers.second.forEachIndexed { idx, embedUrl ->
            addServerCandidate("Servidor ${idx + 1}", embedUrl, pageUrl)
        }

        collectEmbedCandidates(doc, rawHtml, pageUrl).forEachIndexed { idx, candidateUrl ->
            addServerCandidate("Opción ${idx + 1}", candidateUrl, pageUrl)
        }

        // A3: ya sabemos cuantos servidores hay en la pagina.
        StreamResolutionBus.progress(
            serversDiscovered = serverCandidates.size,
            serversResolved = rawStreams.count { it.isDirectMedia }
        )

        // 4. Prioritize reliable fast hosts (VidHide, Filemoon, VOE, Lulu, Ok.ru, StreamWish, MixDrop, Streamtape)
        // BEFORE racing so unknown ad-wrapped embeds never crowd out working servers, then concurrently race up to 12.
        val candidatesToProcess = serverCandidates.values
            .sortedByDescending { serverCandidatePriorityScore(it.label, it.embedUrl) }
            .take(12)
        if (candidatesToProcess.isNotEmpty()) {
            val existingDirect = rawStreams.count { it.isDirectMedia }
            val resultChannel = Channel<Pair<DiscoveredServer, List<ExtractedStream>>>(capacity = candidatesToProcess.size)
            val resolvedCandidates = hashSetOf<String>()
            coroutineScope {
                val jobs = candidatesToProcess.map { candidate ->
                    launch {
                        val serverOut = mutableListOf<ExtractedStream>()
                        val localSeen = hashSetOf<String>()
                        val cachedDirect = ResolvedStreamCache.get(candidate.embedUrl)
                        if (cachedDirect.isNotEmpty()) {
                            cachedDirect.forEach { s ->
                                if (localSeen.add(s.url)) serverOut.add(s)
                            }
                        } else if (isDirectVideoUrl(candidate.embedUrl)) {
                            if (localSeen.add(candidate.embedUrl)) {
                                serverOut.add(
                                    ExtractedStream(
                                        label = streamLabelForUrl(candidate.embedUrl, candidate.label),
                                        url = candidate.embedUrl,
                                        isDirectMedia = true,
                                        refererUrl = candidate.refererUrl,
                                        originUrl = extractOrigin(candidate.refererUrl)
                                    )
                                )
                            }
                        } else {
                            try {
                                // Techo duro por servidor: sin esto, un embed con
                                // interstitials lentos mantenía vivo su trabajo
                                // mucho más allá del presupuesto global y la
                                // resolución entera (y el spinner) no cortaba.
                                // El fetcher ahora cancela sus llamadas HTTP al
                                // cancelarse la corrutina, así el corte es real.
                                withTimeoutOrNull(budget.remainingMs().coerceAtLeast(3_000L)) {
                                    unwrapEmbedRecursive(
                                        embedUrl = candidate.embedUrl,
                                        refererUrl = candidate.refererUrl,
                                        labelPrefix = candidate.label,
                                        useDesktopMode = useDesktopMode,
                                        depth = 0,
                                        out = serverOut,
                                        seen = localSeen,
                                        rootPageUrl = pageUrl
                                    )
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                        resultChannel.trySend(candidate to serverOut)
                    }
                }

                // A3: la fase cambia con el tiempo; se emite antes de resolver.
                StreamResolutionBus.advance(
                    phase = budget.phase(),
                    budgetRemainingMs = budget.remainingMs()
                )
                var completedCount = 0
                var serverDirectCount = 0
                var firstServerDirectAtMs = 0L
                val startedAtMs = System.currentTimeMillis()
                while (completedCount < candidatesToProcess.size) {
                    val now = System.currentTimeMillis()
                    // A1: la espera de la carrera nunca pasa del techo global que
                    // quede; si el presupuesto se agotó, se corta ya.
                    val budgetCeilingMs = budget.remainingMs(now)
                    val remainingWaitMs = when {
                        budgetCeilingMs <= 0L -> 0L
                        serverDirectCount >= 3 -> 0L
                        serverDirectCount >= 1 -> (550L - (now - firstServerDirectAtMs)).coerceAtMost(budgetCeilingMs).coerceAtLeast(0L)
                        existingDirect > 0 -> (500L - (now - startedAtMs)).coerceAtMost(budgetCeilingMs).coerceAtLeast(0L)
                        // Sin ningún directo aún: esperar TODO el presupuesto que
                        // quede (sin tope propio). Los interstitials tardan
                        // 10-25 s; cortar antes dejaba solo embeds sin resolver
                        // y nada reproducía. Si hay directo, el arranque sigue
                        // siendo instantáneo por las ramas de arriba.
                        else -> budgetCeilingMs
                    }
                    if (remainingWaitMs <= 0L) break

                    val packet = withTimeoutOrNull(remainingWaitMs) { resultChannel.receive() } ?: break
                    completedCount++
                    resolvedCandidates.add(packet.first.embedUrl)
                    packet.second.forEach { stream ->
                        if (!isLikelyWebPageNotEmbed(stream.url, pageUrl) && seen.add(stream.url)) {
                            rawStreams.add(stream)
                            if (stream.isDirectMedia) {
                                serverDirectCount++
                                if (firstServerDirectAtMs == 0L) {
                                    firstServerDirectAtMs = System.currentTimeMillis()
                                }
                            }
                        }
                    }
                }
                while (true) {
                    val buffered = resultChannel.tryReceive().getOrNull() ?: break
                    resolvedCandidates.add(buffered.first.embedUrl)
                    buffered.second.forEach { stream ->
                        if (!isLikelyWebPageNotEmbed(stream.url, pageUrl) && seen.add(stream.url)) {
                            rawStreams.add(stream)
                        }
                    }
                }
                jobs.forEach { it.cancel() }
                resultChannel.close()

                // Always keep up to 6 healthy unfinished embed fallbacks (even if direct streams exist)
                // so every selectable server option remains playable on-demand without blocking initial launch.
                var addedFallbacks = 0
                candidatesToProcess.forEach { candidate ->
                    if (addedFallbacks < 6 &&
                        candidate.embedUrl !in resolvedCandidates &&
                        !HostHealthTracker.isInCooldown(candidate.embedUrl) &&
                        !isAdOrTrackerUrl(candidate.embedUrl) &&
                        !isLikelyWebPageNotEmbed(candidate.embedUrl, pageUrl) &&
                        !isLikelyNonVideoAssetOrSegmentOrTrailer(candidate.embedUrl) &&
                        seen.add(candidate.embedUrl)
                    ) {
                        val isDirect = isDirectVideoUrl(candidate.embedUrl)
                        rawStreams.add(
                            ExtractedStream(
                                label = if (isDirect) {
                                    streamLabelForUrl(candidate.embedUrl, candidate.label)
                                } else {
                                    "${candidate.label} · ${extractHost(candidate.embedUrl)}"
                                },
                                url = candidate.embedUrl,
                                isDirectMedia = isDirect,
                                refererUrl = candidate.refererUrl,
                                originUrl = extractOrigin(candidate.refererUrl)
                            )
                        )
                        addedFallbacks++
                    }
                }
            }
        }

        val pageSubtitles = com.streamnext.app.player.NativeMediaIntegrityGuard.extractSubtitlesFromHtml(rawHtml, pageUrl)
        val streamsWithSubs = if (pageSubtitles.isEmpty()) {
            rawStreams
        } else {
            rawStreams.map { s ->
                if (s.subtitleTracks.isEmpty()) s.copy(subtitleTracks = pageSubtitles)
                else s.copy(subtitleTracks = (s.subtitleTracks + pageSubtitles).distinctBy { it.url })
            }
        }

        val ranked = rankAndDeduplicateStreams(
            streamsWithSubs.filter { stream ->
                stream.url.startsWith("http", ignoreCase = true) &&
                    !isLikelyWebPageNotEmbed(stream.url, pageUrl) &&
                    !isLikelyNonVideoAssetOrSegmentOrTrailer(stream.url)
            }
        )
        val verified = verifyAndFilterPlayableStreams(ranked, pageUrl)
        // A3: la resolucion termino (exito o no): se apaga la senal.
        StreamResolutionBus.reset()

        // Fase 2 / objetivo (a): pre-resuelve por adelantado los servidores que
        // NO se resolvieron, para que cuando el usuario toque ya esten en cache y
        // la reproduccion sea inmediata. Se lanza EN SEGUNDO PLANO: el usuario
        // nunca espera por esto, y las reglas de gasto las pone el planificador.
        launchWarmupFor(verified, pageUrl, budget)
        verified.asSequence()
            .filter { it.isDirectMedia }
            .take(2)
            .forEach { direct -> fetcher.prewarmConnection(direct.url, direct.refererUrl) }
        return verified
    }

    /**
     * Lanza el precalentado de los embeds que quedaron sin resolver. No hace
     * nada si el contexto no lo permite (por defecto esta desactivado).
     */
    private fun launchWarmupFor(
        streams: List<ExtractedStream>,
        pageUrl: String,
        budget: ResolutionBudget
    ) {
        if (streams.isEmpty()) return
        val pending = streams
            .filter { !it.isDirectMedia }
            .map { stream ->
                StreamWarmupPlanner.WarmupCandidate(
                    url = stream.url,
                    priority = serverCandidatePriorityScore(stream.label, stream.url)
                )
            }
        if (pending.isEmpty()) return
        warmupEngine.warmupInBackground(
            scope = warmupScope,
            candidates = pending,
            refererUrl = pageUrl,
            budget = budget,
            context = warmupContext
        )
    }

    internal suspend fun verifyAndFilterPlayableStreams(
        streams: List<ExtractedStream>,
        pageUrl: String
    ): List<ExtractedStream> {
        if (streams.isEmpty()) return emptyList()
        val toProbe = streams.take(8)
        val remaining = streams.drop(8)
        val probeOutcomes = LinkedHashMap<String, Pair<StreamProbeResult?, Boolean>>()

        coroutineScope {
            val probeChannel = Channel<Pair<ExtractedStream, StreamProbeResult?>>(capacity = toProbe.size)
            val jobs = toProbe.map { stream ->
                launch {
                    val hdrs = buildMap {
                        if (stream.userAgent.isNotBlank()) put("User-Agent", stream.userAgent)
                        if (stream.refererUrl.isNotBlank()) put("Referer", stream.refererUrl)
                        if (stream.originUrl.isNotBlank()) put("Origin", stream.originUrl)
                        stream.customHeaders.forEach { (k, v) ->
                            if (!k.equals("X-Allow-Direct-Page", true) && v.isNotBlank()) {
                                put(k, v)
                            }
                        }
                    }
                    val probe = runCatching {
                        withTimeoutOrNull(2_000L) {
                            fetcher.probeStreamUrl(
                                url = stream.url,
                                headers = hdrs,
                                expectDirectMedia = stream.isDirectMedia
                            )
                        }
                    }.getOrNull()
                    probeChannel.trySend(stream to probe)
                }
            }

            // CineCalidad-style instant start: return as soon as 2-3 direct streams verify healthy
            // (or 1 direct stream + 380ms grace, max 1.75s total) without waiting on slow backup hosts.
            var completed = 0
            var verifiedDirectCount = 0
            var firstVerifiedDirectAtMs = 0L
            val startedAtMs = System.currentTimeMillis()
            while (completed < toProbe.size) {
                val now = System.currentTimeMillis()
                val waitMs = when {
                    verifiedDirectCount >= 2 -> 0L
                    verifiedDirectCount >= 1 -> (380L - (now - firstVerifiedDirectAtMs)).coerceAtLeast(0L)
                    else -> (1_750L - (now - startedAtMs)).coerceAtLeast(0L)
                }
                if (waitMs <= 0L) break
                val item = withTimeoutOrNull(waitMs) { probeChannel.receive() } ?: break
                completed++
                val (stream, probe) = item
                val isHealthy = probe != null && probe.reachable && !probe.isDamagedOrIncomplete
                probeOutcomes[stream.url] = probe to isHealthy
                if (isHealthy && stream.isDirectMedia) {
                    verifiedDirectCount++
                    if (firstVerifiedDirectAtMs == 0L) {
                        firstVerifiedDirectAtMs = System.currentTimeMillis()
                    }
                }
            }
            while (true) {
                val buffered = probeChannel.tryReceive().getOrNull() ?: break
                val (stream, probe) = buffered
                val isHealthy = probe != null && probe.reachable && !probe.isDamagedOrIncomplete
                probeOutcomes[stream.url] = probe to isHealthy
            }
            jobs.forEach { it.cancel() }
            probeChannel.close()
        }

        val anyProbed = probeOutcomes.values.any { it.first != null }
        if (!anyProbed) {
            return streams
        }

        val filtered = mutableListOf<ExtractedStream>()
        toProbe.forEach { stream ->
            val outcome = probeOutcomes[stream.url]
            val probe = outcome?.first
            when {
                probe == null -> {
                    // Sonda lenta o cancelada por arranque rápido: conservar la opción intacta
                    filtered.add(stream)
                }
                probe.reachable && !probe.isDamagedOrIncomplete -> {
                    filtered.add(stream.copy(isVerified = true))
                }
                probe.isHardDead || probe.isDamagedOrIncomplete -> {
                    val terminalHttp = probe.statusCode in setOf(404, 410, 451)
                    val deadText = probe.damageReason.contains("eliminado", ignoreCase = true) ||
                        probe.damageReason.contains("no disponible", ignoreCase = true)
                    when {
                        terminalHttp -> {
                            // HTTP terminal: el servidor confirma que no existe. Único descarte duro.
                        }
                        stream.isDirectMedia -> {
                            // NUNCA descartar un directo por el veredicto de la sonda:
                            // la sonda puede mentir (anti-hotlink, HEAD sin cuerpo,
                            // BOM en el manifiesto, cookies de sesión). Antes, un
                            // ".m3u8 corrupto" falso lo borraba y el reproductor se
                            // quedaba solo con embeds basura. Degradado sin verificar:
                            // el ranking lo pone tras los verificados, nunca fuera.
                            filtered.add(stream.copy(isVerified = false))
                        }
                        deadText -> {
                            // Página embed que la propia sonda leyó como eliminada: fuera.
                        }
                        else -> {
                            // Embed no directo marcado dañado: degradar para el
                            // extractor profundo bajo demanda (puede resolverlo).
                            filtered.add(stream.copy(isDirectMedia = false, isVerified = false))
                        }
                    }
                }
                else -> {
                    // 403/429/5xx transitorios o protegidos por cookies/headers: conservar para ExoPlayer / Proxy Local / WebView
                    if (stream.isDirectMedia || !isLikelyWebPageNotEmbed(stream.url, pageUrl)) {
                        filtered.add(stream)
                    }
                }
            }
        }
        // Conservar también los servidores restantes no sondeados para no perder respaldos reproducibles
        remaining.forEach { filtered.add(it) }
        // Nunca devolver lista vacía si originalmente había servidores disponibles
        if (filtered.isEmpty() && streams.isNotEmpty()) {
            return rankAndDeduplicateStreams(streams)
        }
        return rankAndDeduplicateStreams(filtered)
    }

    // --- StreamFlix Provider Server Resolvers ---

    private suspend fun collectProviderSpecificServers(
        doc: Document,
        rawHtml: String,
        pageUrl: String,
        useDesktopMode: Boolean,
        budget: ResolutionBudget
    ): List<DiscoveredServer> {
        // A1: si el presupuesto ya no da para una petición nueva, no se lanza
        // ninguna y se devuelve lo que haya dado el parseo offline (gratuito).
        if (budget.isTooLateForNewRequest()) return emptyList()
        val out = mutableListOf<DiscoveredServer>()
        val host = extractHost(pageUrl).lowercase()
        val origin = extractOrigin(pageUrl)

        // 1. Next.js __NEXT_DATA__ structured `videos` / `players` / `embeds` map (Cuevana, PoseidonHD2, etc.)
        doc.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() }?.let { nextJson ->
            runCatching {
                val pageProps = JSONObject(nextJson)
                    .optJSONObject("props")
                    ?.optJSONObject("pageProps")
                val videoObj = pageProps?.optJSONObject("thisMovie")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("movie")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("episode")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("thisEpisode")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("serie")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("data")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("post")?.optJSONObject("videos")
                    ?: pageProps?.optJSONObject("videos")
                if (videoObj != null) {
                    val langTags = mapOf(
                        "latino" to "[LAT]",
                        "lat" to "[LAT]",
                        "spanish" to "[CAST]",
                        "castellano" to "[CAST]",
                        "es" to "[CAST]",
                        "english" to "[SUB]",
                        "subtitulado" to "[SUB]",
                        "sub" to "[SUB]",
                        "japanese" to "[SUB]"
                    )
                    for ((langKey, tag) in langTags) {
                        val arr = videoObj.optJSONArray(langKey) ?: continue
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val resultUrl = obj.optString("result")
                                .ifBlank { obj.optString("url") }
                                .ifBlank { obj.optString("embed") }
                                .ifBlank { obj.optString("link") }
                                .trim()
                            val cyberlocker = obj.optString("cyberlocker")
                                .ifBlank { obj.optString("server") }
                                .ifBlank { obj.optString("servername") }
                                .trim()
                            if (resultUrl.startsWith("http", true)) {
                                val label = "$cyberlocker $tag".trim().ifBlank { "Servidor ${i + 1} $tag" }
                                out.add(DiscoveredServer(label, resultUrl, pageUrl))
                            }
                        }
                    }
                }
            }
        }

        // 1b. Barrido OFFLINE de botones `data-option` (CineCalidad y familia
        // DooPlay publican la URL del embed ya literal en el HTML). Va ANTES
        // que cualquier paso de red: si la vía API/AJAX se cuelga o el sitio
        // no expone endpoint, estos servidores ya están en `out` y no se pierden.
        doc.select("#playeroptionsul li[data-option], li[data-option], button[data-option]")
            .filterNot { el ->
                isExcludedDomContext(el) ||
                    el.hasClass("dooplay_player_option_trailer") ||
                    el.text().contains("trailer", ignoreCase = true)
            }
            .forEachIndexed { idx, el ->
                val rawOption = el.attr("data-option").trim()
                val decoded = when {
                    rawOption.startsWith("http", true) -> rawOption
                    rawOption.startsWith("//") -> "https:$rawOption"
                    rawOption.startsWith("/") -> normalizeCandidateUrl(rawOption, pageUrl)
                    isBase64Http(rawOption) -> decodeBase64String(rawOption)
                    else -> ""
                }.trim()
                val unwrapped = unwrapQueryUrlParam(decoded)
                if (unwrapped.startsWith("http", true) && !isAdOrTrackerUrl(unwrapped) &&
                    out.none { it.embedUrl == unwrapped }
                ) {
                    val name = el.text().trim().takeIf { it.length in 2..36 } ?: "Servidor ${idx + 1}"
                    val label = if (name.contains("[", true)) name else "$name [LAT]"
                    out.add(DiscoveredServer(label, unwrapped, pageUrl))
                }
            }

        // 2. WordPress FastAPI (`/wp-api/v1/single/...` -> `/wp-api/v1/player?postId=...&demo=0`)
        //    Devuelve TODOS los embeds en 2 peticiones, en vez de descender por
        //    HTML nivel por nivel. La familia incluye PoseidonHD2 (comparte el
        //    mismo stack de tema WordPress): antes solo entraba "cuevana" y
        //    Poseidon se quedaba en el camino lento de 10-20 s.
        if (origin.isNotBlank() && out.isEmpty() &&
            (FastApiHostFamily.canUseFastApi(host, rawHtml) || rawHtml.contains("/wp-api/v1"))
        ) {
            // A3: se dice al usuario que camino se tomo (senal en vivo).
            StreamResolutionBus.advance(
                phase = ResolutionPhase.RETRYING,
                budgetRemainingMs = budget.remainingMs(),
                note = "via rapida API - " + FastApiHostFamily.reasonFor(host, rawHtml)
            )
            // Techo por paso: si el sitio no expone la API (404/lento), este
            // paso no puede quemar el presupuesto entero de proveedores.
            out.addAll(
                withTimeoutOrNull(8_000L) { resolveCuevanaFastApiServers(origin, pageUrl) }
                    .orEmpty()
            )
        }

        // 3. SoloLatino (`button.server-btn`, `[data-player-token]`, `[data-server-url]`, Laravel Sanctum CSRF + PoW AES/JWT `dataLink`)
        val csrfMetaToken = doc.selectFirst("meta[name=csrf-token]")?.attr("content")?.trim().orEmpty()
        val soloBtns = doc.select(
            "button.server-btn, [data-player-token], [data-server-url], [data-player-id][data-player-model], " +
                ".server-item[data-url], .servers-list li[data-url], .player-options li[data-link], ul.server-list button"
        )
        if (soloBtns.isNotEmpty() && origin.isNotBlank()) {
            out.addAll(
                withTimeoutOrNull(10_000L) {
                    resolveSoloLatinoButtons(soloBtns, origin, pageUrl, csrfMetaToken)
                }.orEmpty()
            )
        }

        // 3b. DooPlay WordPress player options (`li.dooplay_player_option[data-post][data-nume][data-type]`)
        val dooPlayBtns = doc.select("li.dooplay_player_option[data-post][data-nume]")
            .filterNot { el ->
                el.hasClass("dooplay_player_option_trailer") ||
                    el.attr("data-nume").equals("trailer", ignoreCase = true) ||
                    el.text().contains("trailer", ignoreCase = true)
            }
        if (dooPlayBtns.isNotEmpty() && origin.isNotBlank()) {
            out.addAll(
                withTimeoutOrNull(8_000L) { resolveDooPlayOptions(dooPlayBtns, origin, pageUrl) }
                    .orEmpty()
            )
        }

        // 4. FlixLatam / Lazy iframes (`div.pframe iframe`, `#player iframe`, `[data-embed]`, `[data-iframe]`)
        val pframeIframes = doc.select(
            "div.pframe iframe[src], div.pframe iframe[data-src], div.pframe iframe[data-lazy-src], " +
                "#player iframe[data-src], .video-player iframe[data-src], .player-embed iframe[data-src], " +
                ".reproductor iframe[src], .reproductor iframe[data-src], .embed-responsive iframe[data-src]"
        )
        if (pframeIframes.isNotEmpty()) {
            // A1: solo bajar los iframes si el presupuesto lo permite; cada uno
            // podía costar hasta 12 s de callTimeout y aquí no había techo.
            val perIframeMs = ResolutionBudget.shareFor(
                remainingMs = budget.remainingMs(),
                tasks = pframeIframes.size.coerceAtMost(6),
                minPerTaskMs = 1_500L
            )
            val resolvedPframes = if (perIframeMs < 1_500L) {
                // Sin margen: se devuelven los iframes tal cual, sin bajarlos.
                // OJO: flatten() para que el tipo sea List<DiscoveredServer> como
                // la otra rama (sin él, Kotlin no puede unificar los tipos).
                pframeIframes.take(6).mapIndexed { idx, iframe ->
                    val rawSrc = iframe.attr("src").ifBlank { iframe.attr("data-src") }
                    val src = normalizeCandidateUrl(rawSrc, pageUrl)
                    if (src.startsWith("http")) listOf(DiscoveredServer("Servidor ${idx + 1}", src, pageUrl))
                    else emptyList()
                }.flatten()
            } else {
                coroutineScope {
                pframeIframes.take(6).mapIndexed { idx, iframe ->
                    async {
                        val rawSrc = iframe.attr("src")
                            .ifBlank { iframe.attr("data-src") }
                            .ifBlank { iframe.attr("data-lazy-src") }
                            .ifBlank { iframe.attr("data-litespeed-src") }
                        val src = normalizeCandidateUrl(rawSrc, pageUrl)
                        if (!src.startsWith("http") || isAdOrTrackerUrl(src)) return@async emptyList()
                        val embedHtml = runCatching {
                            // A1: techo por iframe = lo que el presupuesto puede
                            // darle. Antes este fetch se comía hasta 12 s suelto.
                            withTimeoutOrNull(perIframeMs) {
                                fetcher.fetchWithHeaders(
                                    src,
                                    mapOf(
                                        "Referer" to pageUrl,
                                        "User-Agent" to if (useDesktopMode) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
                                    )
                                )
                            }
                        }.getOrNull()
                        if (!embedHtml.isNullOrBlank()) {
                            val resolved = extractDataLinkAndPlayerVastServers(embedHtml, src, origin, "Servidor ${idx + 1}")
                            resolved.ifEmpty { listOf(DiscoveredServer("Servidor ${idx + 1}", src, pageUrl)) }
                        } else {
                            listOf(DiscoveredServer("Servidor ${idx + 1}", src, pageUrl))
                        }
                    }
                }.awaitAll().flatten()
                }
            }
            out.addAll(resolvedPframes)
        }

        // Also check inline dataLink / go_to_playerVast if directly present on the page itself
        if (rawHtml.contains("dataLink") || rawHtml.contains("go_to_playerVast")) {
            out.addAll(extractDataLinkAndPlayerVastServers(rawHtml, pageUrl, origin, "Servidor"))
        }

        // 5. PelisflixHD (`#player li[data-server]` Base64)
        doc.select("#player li[data-server]").forEachIndexed { idx, item ->
            val encoded = item.attr("data-server").trim()
            val decoded = decodeBase64String(encoded).trim()
            if (decoded.startsWith("http", true)) {
                val name = item.selectFirst("span")?.text()?.trim().orEmpty().ifBlank { "Opción ${idx + 1}" }
                out.add(DiscoveredServer(name, decoded, pageUrl))
            }
        }

        // 6. SeriesFlix (`.optns-bx .drpdn .Button.sgty[data-url]` Base64 + `?url=` unwrap)
        doc.select(".optns-bx .drpdn").forEach { group ->
            val lang = group.selectFirst("button.bstd")?.text()?.trim().orEmpty()
            group.select(".Button.sgty[data-url]").forEachIndexed { idx, btn ->
                val rawAttr = btn.attr("data-url").trim()
                val decoded = if (rawAttr.startsWith("http")) rawAttr else decodeBase64String(rawAttr).trim()
                val unwrapped = unwrapQueryUrlParam(decoded)
                if (unwrapped.startsWith("http", true)) {
                    val label = listOfNotNull(
                        lang.takeIf { it.isNotBlank() },
                        extractHost(unwrapped).substringBefore("."),
                        "#${idx + 1}"
                    ).joinToString(" · ")
                    out.add(DiscoveredServer(label, unwrapped, pageUrl))
                }
            }
        }

        // 7. Cine24h (`ul.optnslst li[data-src], .optnslst li` Base64 -> fetch wrapper -> iframe)
        val cine24Items = doc.select("ul.optnslst li[data-src], .optnslst li[data-src]")
        if (cine24Items.isNotEmpty()) {
            val cine24Resolved = coroutineScope {
                cine24Items.take(8).mapIndexed { idx, el ->
                    async {
                        val rawSrc = el.attr("data-src").trim()
                        val decoded = if (rawSrc.startsWith("http")) rawSrc else decodeBase64String(rawSrc).trim()
                        if (!decoded.startsWith("http", true)) return@async null
                        val info = el.selectFirst("button")?.text()?.trim().orEmpty().ifBlank { "Opción ${idx + 1}" }
                        val wrapperHtml = runCatching {
                            fetcher.fetchHttp(decoded, useDesktopMode, referer = pageUrl)
                        }.getOrNull()
                        val iframeSrc = wrapperHtml?.let {
                            Jsoup.parse(it, decoded).selectFirst("iframe")?.absUrl("src")
                        }.orEmpty()
                        val target = iframeSrc.ifBlank { decoded }
                        DiscoveredServer(info, target, decoded)
                    }
                }.awaitAll().filterNotNull()
            }
            out.addAll(cine24Resolved)
        }

        // 8. CineCalidad + Universal `data-option` / `data-tr` / ToroPlay / Select server options (applies CineCalidad's instant direct-host extraction to ALL sites)
        doc.select("#playeroptionsul li[data-option], li[data-option], button[data-option], [data-tr]")
            .filterNot { el ->
                isExcludedDomContext(el) ||
                    el.hasClass("dooplay_player_option_trailer") ||
                    el.text().contains("trailer", ignoreCase = true)
            }
            .forEachIndexed { idx, el ->
                val rawOption = el.attr("data-option").trim().ifBlank { el.attr("data-tr").trim() }
                val decoded = when {
                    rawOption.startsWith("http", true) -> rawOption
                    rawOption.startsWith("//") -> "https:$rawOption"
                    rawOption.startsWith("/") -> normalizeCandidateUrl(rawOption, pageUrl)
                    isBase64Http(rawOption) -> decodeBase64String(rawOption)
                    else -> ""
                }.trim()
                val unwrapped = unwrapQueryUrlParam(decoded)
                if (unwrapped.startsWith("http", true) && !isAdOrTrackerUrl(unwrapped)) {
                    val name = el.text().trim().takeIf { it.length in 2..36 } ?: "Servidor ${idx + 1}"
                    val label = if (name.contains("[", true)) name else "$name [LAT]"
                    out.add(DiscoveredServer(label, unwrapped, pageUrl))
                }
            }

        // 8b. ToroPlay / ToroFlix (`div.TPlayerTb` with literal or HTML-escaped `&lt;iframe src=".../?trembed=..."&gt;`, `a[href*=trembed]`, `<select> option`)
        doc.select("div.TPlayerTb, .TPlayer .TPlayerTb, div[id^=Opt], .player-embed").forEachIndexed { idx, tb ->
            val rawInner = tb.html()
            val unescapedInner = if (rawInner.contains("&lt;", true)) {
                org.jsoup.parser.Parser.unescapeEntities(rawInner, false)
            } else {
                rawInner
            }
            if (unescapedInner.contains("<iframe", true)) {
                Jsoup.parseBodyFragment(unescapedInner, pageUrl).select("iframe[src], iframe[data-src]").forEach { iframe ->
                    val rawSrc = iframe.attr("src").ifBlank { iframe.attr("data-src") }
                    val resolved = normalizeCandidateUrl(rawSrc, pageUrl)
                    if (resolved.startsWith("http", true) &&
                        !isAdOrTrackerUrl(resolved) &&
                        !isNonFeatureEmbedUrl(resolved) &&
                        !isLikelyWebPageNotEmbed(resolved, pageUrl)
                    ) {
                        out.add(DiscoveredServer("Opción ${idx + 1}", resolved, pageUrl))
                    }
                }
            }
        }
        doc.select("a[href*=trembed=], a[href*=trid=], select option[value^=http], select option[data-url], select option[data-embed]").forEachIndexed { idx, el ->
            if (isExcludedDomContext(el) || el.text().contains("trailer", ignoreCase = true)) return@forEachIndexed
            val raw = el.attr("href")
                .ifBlank { el.attr("data-url") }
                .ifBlank { el.attr("data-embed") }
                .ifBlank { el.attr("value") }
                .trim()
            val decoded = when {
                raw.startsWith("http", true) -> raw
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("/") -> normalizeCandidateUrl(raw, pageUrl)
                isBase64Http(raw) -> decodeBase64String(raw)
                else -> ""
            }
            val resolved = unwrapQueryUrlParam(decoded.trim())
            if (resolved.startsWith("http", true) &&
                !isAdOrTrackerUrl(resolved) &&
                !isNonFeatureEmbedUrl(resolved) &&
                !isLikelyWebPageNotEmbed(resolved, pageUrl)
            ) {
                val name = el.text().trim().takeIf { it.length in 2..36 } ?: "Opción ${idx + 1}"
                out.add(DiscoveredServer(name, resolved, pageUrl))
            }
        }

        // 9. AnimeFLV (`var videos = {"SUB":[...],"LAT":[...]}`) & TioAnime (`var videos = [["Server","https://..."]]`)
        doc.select("script").forEach { script ->
            val data = script.data().ifBlank { script.html() }
            if (data.contains("var videos") || data.contains("videos =")) {
                extractJsObjectLiteral(data, "var videos")
                    ?.let { objText ->
                        runCatching {
                            val obj = JSONObject(objText)
                            val langKeys = obj.keys()
                            while (langKeys.hasNext()) {
                                val langKey = langKeys.next()
                                val langTag = when {
                                    langKey.equals("LAT", true) || langKey.equals("latino", true) -> "[LAT]"
                                    langKey.equals("CAST", true) || langKey.equals("spanish", true) -> "[CAST]"
                                    else -> "[$langKey]"
                                }
                                val arr = obj.optJSONArray(langKey) ?: continue
                                for (i in 0 until arr.length()) {
                                    val entry = arr.optJSONObject(i) ?: continue
                                    val titleName = entry.optString("title")
                                        .ifBlank { entry.optString("server") }
                                        .trim()
                                        .ifBlank { "Anime ${i + 1}" }
                                    val rawCode = entry.optString("code").trim().let { c ->
                                        if (c.contains("<iframe", ignoreCase = true)) {
                                            IFRAME_SRC_REGEX.find(c)?.groupValues?.getOrNull(1).orEmpty()
                                        } else c
                                    }
                                    val rawDirect = entry.optString("url").trim()
                                    val codeUrl = if (rawCode.isNotBlank()) normalizeCandidateUrl(rawCode, pageUrl) else ""
                                    val directUrl = if (rawDirect.isNotBlank()) normalizeCandidateUrl(rawDirect, pageUrl) else ""
                                    val chosenUrl = when {
                                        codeUrl.startsWith("http", true) -> codeUrl
                                        directUrl.startsWith("http", true) -> directUrl
                                        else -> ""
                                    }
                                    if (chosenUrl.startsWith("http", true) && !isAdOrTrackerUrl(chosenUrl)) {
                                        out.add(DiscoveredServer("$titleName $langTag", chosenUrl, pageUrl))
                                    }
                                }
                            }
                        }
                    }

                extractJsArrayLiteral(data, "var videos")?.let { arrayText ->
                    runCatching {
                        val arr = JSONArray(arrayText)
                        for (i in 0 until arr.length()) {
                            val pair = arr.optJSONArray(i) ?: continue
                            val serverName = pair.optString(0).trim()
                            val rawUrl = pair.optString(1).trim()
                            val url = normalizeCandidateUrl(rawUrl, pageUrl)
                            if (url.startsWith("http", true) && !isAdOrTrackerUrl(url)) {
                                out.add(DiscoveredServer(serverName.ifBlank { "Anime ${i + 1}" }, url, pageUrl))
                            }
                        }
                    }
                }
            }

            // 10. JKAnime (`video[0] = '<iframe src="...">';` and `var servers = [{remote:"...", server:"..."}]`)
            if (data.contains("video[") || data.contains("var servers")) {
                JK_VIDEO_ARRAY_IFRAME_REGEX.findAll(data).forEachIndexed { idx, match ->
                    val rawSrc = match.groupValues.getOrNull(1).orEmpty()
                    val resolved = normalizeCandidateUrl(rawSrc, pageUrl)
                    if (resolved.startsWith("http", true) && !isAdOrTrackerUrl(resolved)) {
                        out.add(DiscoveredServer("JKAnime #${idx + 1}", resolved, pageUrl))
                    }
                }
                extractJsArrayLiteral(data, "var servers")?.let { serversJson ->
                    runCatching {
                        val arr = JSONArray(serversJson)
                        for (i in 0 until arr.length()) {
                            val srv = arr.optJSONObject(i) ?: continue
                            val srvName = srv.optString("server").ifBlank { srv.optString("name") }.trim().ifBlank { "Servidor ${i + 1}" }
                            val rawRemote = srv.optString("remote").ifBlank { srv.optString("url") }.trim()
                            val decoded = if (isBase64Http(rawRemote)) decodeBase64String(rawRemote) else rawRemote
                            val resolved = when {
                                decoded.startsWith("http", true) -> decoded
                                decoded.startsWith("//") -> "https:$decoded"
                                decoded.startsWith("/") -> normalizeCandidateUrl(decoded, pageUrl)
                                srv.optString("slug").isNotBlank() && origin.isNotBlank() ->
                                    "$origin/cserver/${srv.optString("slug").trim()}"
                                else -> ""
                            }
                            if (resolved.startsWith("http", true) && !isAdOrTrackerUrl(resolved)) {
                                out.add(DiscoveredServer(srvName, resolved, pageUrl))
                            }
                        }
                    }
                }
            }
        }

        // 11. MonosChinos2 / AnimeFenix / DoramasYT / DoramasFlix / PelisPlusHD / Gnula / RePelisHD
        //     `[data-player]`, `.ul-mirrors li[data-r]`, `[data-play]`, `[data-sv]`, `[data-vid]`
        doc.select("[data-player], .ul-mirrors li[data-r], [data-r], [data-play], [data-sv], [data-vid], [data-embed-url]").forEachIndexed { idx, el ->
            if (isExcludedDomContext(el) || el.text().contains("trailer", ignoreCase = true)) return@forEachIndexed
            val rawVal = listOf("data-player", "data-r", "data-play", "data-sv", "data-vid", "data-embed-url")
                .firstNotNullOfOrNull { attr -> el.attr(attr).trim().takeIf { it.isNotBlank() } }
                .orEmpty()
            val decoded = when {
                rawVal.startsWith("http", true) -> rawVal
                rawVal.startsWith("//") -> "https:$rawVal"
                rawVal.startsWith("/") -> normalizeCandidateUrl(rawVal, pageUrl)
                isBase64Http(rawVal) -> decodeBase64String(rawVal)
                else -> ""
            }
            val unwrapped = unwrapQueryUrlParam(decoded.trim())
            if (unwrapped.startsWith("http", true) &&
                !isAdOrTrackerUrl(unwrapped) &&
                !isNonFeatureEmbedUrl(unwrapped) &&
                !isLikelyWebPageNotEmbed(unwrapped, pageUrl)
            ) {
                val label = el.text().trim().takeIf { it.length in 2..36 } ?: "Servidor ${idx + 1}"
                out.add(DiscoveredServer(label, unwrapped, pageUrl))
            }
        }

        // 12. Inline JS onclick handlers: `go_to_player('...')`, `load_player('...')`, `cargar('...')`, `openEmbed('...')`
        doc.select("[onclick]").forEachIndexed { idx, el ->
            if (isExcludedDomContext(el) || el.text().contains("trailer", ignoreCase = true)) return@forEachIndexed
            val onclick = el.attr("onclick")
            val matchArg = GENERIC_ONCLICK_PLAYER_REGEX.find(onclick)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (matchArg.isBlank()) return@forEachIndexed
            val decoded = when {
                matchArg.startsWith("http", true) -> matchArg
                matchArg.startsWith("//") -> "https:$matchArg"
                matchArg.startsWith("/") -> normalizeCandidateUrl(matchArg, pageUrl)
                isBase64Http(matchArg) -> decodeBase64String(matchArg)
                else -> ""
            }
            val unwrapped = unwrapQueryUrlParam(decoded.trim())
            if (unwrapped.startsWith("http", true) &&
                !isAdOrTrackerUrl(unwrapped) &&
                !isNonFeatureEmbedUrl(unwrapped) &&
                !isLikelyWebPageNotEmbed(unwrapped, pageUrl)
            ) {
                val label = el.text().trim().takeIf { it.length in 2..36 } ?: "Opción ${idx + 1}"
                out.add(DiscoveredServer(label, unwrapped, pageUrl))
            }
        }

        return out
    }

    private suspend fun resolveCuevanaFastApiServers(origin: String, pageUrl: String): List<DiscoveredServer> {
        return runCatching {
            val uriPath = URI(pageUrl).path.orEmpty().trim('/')
            val slug = uriPath.substringAfterLast('/').takeIf { it.isNotBlank() } ?: return emptyList()
            val encodedSlug = URLEncoder.encode(slug, "UTF-8")
            val isEpisode = uriPath.contains("episod", true) || SLUG_EPISODE_REGEX.containsMatchIn(slug)
            val postType = when {
                isEpisode -> "episodes"
                uriPath.startsWith("anime", true) -> "animes"
                uriPath.startsWith("serie", true) || uriPath.startsWith("tvshow", true) -> "tvshows"
                else -> "movies"
            }

            val singleUrl = "$origin/wp-api/v1/single/$postType?slug=$encodedSlug&postType=$postType"
            // Endpoint JSON de API: sin fallback WebView (si no existe, el
            // render tardaba ~15 s por endpoint y quemaba todo el presupuesto).
            val singleRaw = fetcher.fetchHttpFast(
                singleUrl, useDesktopMode = true, referer = pageUrl, allowWebViewFallback = false
            )
            val singleRoot = JSONObject(singleRaw)
            val dataObj = singleRoot.optJSONObject("data") ?: return emptyList()
            val postId = if (isEpisode) {
                dataObj.optJSONObject("episode")?.optInt("_id", -1)?.takeIf { it > 0 }
                    ?: dataObj.optInt("_id", -1)
            } else {
                dataObj.optInt("_id", -1)
            }
            if (postId <= 0) return emptyList()

            val playerRaw = fetcher.fetchHttpFast(
                "$origin/wp-api/v1/player?postId=$postId&demo=0",
                useDesktopMode = true,
                referer = pageUrl,
                allowWebViewFallback = false
            )
            val playerData = JSONObject(playerRaw).optJSONObject("data") ?: return emptyList()
            val embeds = playerData.optJSONArray("embeds") ?: return emptyList()

            buildList {
                for (i in 0 until embeds.length()) {
                    val entry = embeds.optJSONObject(i) ?: continue
                    val embedUrl = entry.optString("url").trim()
                    if (!embedUrl.startsWith("http", true)) continue
                    val lang = entry.optString("language").trim()
                    val server = entry.optString("cyberlocker").ifBlank { entry.optString("server") }.trim()
                    val label = listOfNotNull(
                        server.takeIf { it.isNotBlank() },
                        lang.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank { "Cuevana ${i + 1}" }
                    add(DiscoveredServer(label, embedUrl, pageUrl))
                }
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun resolveSoloLatinoButtons(
        buttons: org.jsoup.select.Elements,
        origin: String,
        pageUrl: String,
        csrfMetaToken: String = ""
    ): List<DiscoveredServer> = coroutineScope {
        // Pre-seed Laravel Sanctum CSRF cookie once if buttons use playerToken so parallel requests don't race 419
        val needsSanctum = buttons.any {
            it.attr("data-player-token").isNotBlank() || it.attr("data-token").isNotBlank()
        }
        if (needsSanctum) {
            runCatching {
                fetcher.fetchWithHeaders(
                    "$origin/sanctum/csrf-cookie",
                    mapOf("Referer" to pageUrl, "Origin" to origin, "X-Requested-With" to "XMLHttpRequest")
                )
            }
        }
        buttons.distinctBy { btn ->
            listOf(
                btn.attr("data-player-token"),
                btn.attr("data-token"),
                btn.attr("data-server-url"),
                btn.attr("data-url"),
                btn.attr("data-link"),
                btn.attr("data-player-id")
            ).joinToString("|")
        }.take(8).mapIndexed { idx, btn ->
            async {
                val serverUrl = btn.attr("data-server-url").trim()
                    .ifBlank { btn.attr("data-url").trim() }
                    .ifBlank { btn.attr("data-link").trim() }
                    .ifBlank { btn.attr("data-embed").trim() }
                    .ifBlank { btn.attr("data-src").trim() }
                val playerId = btn.attr("data-player-id").trim()
                val playerModel = btn.attr("data-player-model").trim()
                val playerToken = btn.attr("data-player-token").trim()
                    .ifBlank { btn.attr("data-token").trim() }
                val btnLabel = btn.text().trim().ifBlank { "Servidor ${idx + 1}" }

                var inlineHtmlEmbed: String? = null
                val rawResolved: String? = when {
                    playerToken.isNotEmpty() -> {
                        val payload = JSONObject().put("t", playerToken).toString()
                        val reqHeaders = buildMap {
                            put("Referer", pageUrl)
                            put("Origin", origin)
                            if (csrfMetaToken.isNotBlank()) {
                                put("X-CSRF-TOKEN", csrfMetaToken)
                            }
                        }
                        val jsonResp = runCatching {
                            fetcher.postJson(
                                url = "$origin/api/player-url",
                                jsonBody = payload,
                                headers = reqHeaders,
                                csrfCookieUrl = "$origin/sanctum/csrf-cookie"
                            )
                        }.getOrDefault("")
                        if (jsonResp.trimStart().startsWith("<")) {
                            inlineHtmlEmbed = jsonResp
                            null
                        } else {
                            runCatching {
                                val obj = JSONObject(jsonResp)
                                obj.optString("url")
                                    .ifBlank { obj.optString("embed") }
                                    .ifBlank { obj.optString("link") }
                                    .ifBlank { obj.optJSONObject("data")?.optString("url").orEmpty() }
                                    .ifBlank { obj.optJSONObject("data")?.optString("embed").orEmpty() }
                            }.getOrNull()
                        }
                    }
                    serverUrl.isNotEmpty() -> {
                        if (serverUrl.startsWith("http", true)) serverUrl else normalizeCandidateUrl(serverUrl, origin)
                    }
                    playerId.isNotEmpty() && playerModel.isNotEmpty() -> {
                        val jsonResp = runCatching {
                            fetcher.fetchWithHeaders(
                                "$origin/api/player-url/$playerModel/$playerId",
                                mapOf("Referer" to pageUrl, "Origin" to origin, "X-Requested-With" to "XMLHttpRequest")
                            )
                        }.getOrDefault("")
                        if (jsonResp.trimStart().startsWith("<")) {
                            inlineHtmlEmbed = jsonResp
                            null
                        } else {
                            runCatching {
                                val obj = JSONObject(jsonResp)
                                obj.optString("url")
                                    .ifBlank { obj.optString("embed") }
                                    .ifBlank { obj.optJSONObject("data")?.optString("url").orEmpty() }
                            }.getOrNull()
                        }
                    }
                    else -> null
                }

                if (!inlineHtmlEmbed.isNullOrBlank()) {
                    val nested = extractDataLinkAndPlayerVastServers(inlineHtmlEmbed!!, pageUrl, origin, btnLabel)
                    if (nested.isNotEmpty()) return@async nested
                }

                val resolvedEmbedUrl = rawResolved?.let { normalizeCandidateUrl(it, origin) }
                if (!resolvedEmbedUrl.isNullOrBlank() && resolvedEmbedUrl.startsWith("http", true)) {
                    val embedHtml = runCatching {
                        fetcher.fetchWithHeaders(
                            resolvedEmbedUrl,
                            mapOf("Referer" to pageUrl, "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
                        )
                    }.getOrNull()
                    if (!embedHtml.isNullOrBlank()) {
                        val nested = extractDataLinkAndPlayerVastServers(embedHtml, resolvedEmbedUrl, origin, btnLabel)
                        nested.ifEmpty { listOf(DiscoveredServer(btnLabel, resolvedEmbedUrl, pageUrl)) }
                    } else {
                        listOf(DiscoveredServer(btnLabel, resolvedEmbedUrl, pageUrl))
                    }
                } else {
                    emptyList()
                }
            }
        }.awaitAll().flatten()
    }

    private suspend fun resolveDooPlayOptions(
        buttons: List<org.jsoup.nodes.Element>,
        origin: String,
        pageUrl: String
    ): List<DiscoveredServer> = coroutineScope {
        buttons.take(6).mapIndexed { idx, el ->
            async {
                val postId = el.attr("data-post").trim()
                val nume = el.attr("data-nume").trim()
                val type = el.attr("data-type").trim().ifBlank { "movie" }
                if (postId.isBlank() || nume.isBlank()) return@async emptyList()
                val label = el.selectFirst(".title, span")?.text()?.trim()
                    .orEmpty()
                    .ifBlank { el.text().trim() }
                    .ifBlank { "Servidor ${idx + 1}" }

                // 1. Try REST `/wp-json/dooplayer/v2/{post}/{type}/{nume}`
                val restRaw = runCatching {
                    fetcher.fetchWithHeaders(
                        "$origin/wp-json/dooplayer/v2/$postId/$type/$nume",
                        mapOf("Referer" to pageUrl, "Accept" to "application/json")
                    )
                }.getOrDefault("")

                var embedUrl = runCatching {
                    val obj = JSONObject(restRaw)
                    obj.optString("embed_url").ifBlank { obj.optString("url") }
                }.getOrNull().orEmpty()

                // 2. Fallback to WordPress `admin-ajax.php` (`action=doo_player_ajax`)
                if (embedUrl.isBlank()) {
                    val ajaxRaw = runCatching {
                        fetcher.postForm(
                            url = "$origin/wp-admin/admin-ajax.php",
                            formParams = mapOf(
                                "action" to "doo_player_ajax",
                                "post" to postId,
                                "nume" to nume,
                                "type" to type
                            ),
                            useDesktopMode = true,
                            referer = pageUrl
                        )
                    }.getOrDefault("")
                    if (ajaxRaw.trimStart().startsWith("{")) {
                        embedUrl = runCatching {
                            val obj = JSONObject(ajaxRaw)
                            val rawEmbed = obj.optString("embed_url").ifBlank { obj.optString("url") }
                            if (rawEmbed.contains("<iframe", true)) {
                                Jsoup.parse(rawEmbed, origin).selectFirst("iframe")?.absUrl("src").orEmpty()
                            } else rawEmbed
                        }.getOrDefault("")
                    } else if (ajaxRaw.contains("<iframe", true)) {
                        embedUrl = Jsoup.parse(ajaxRaw, origin).selectFirst("iframe")?.absUrl("src").orEmpty()
                    }
                }

                val cleanUrl = normalizeCandidateUrl(embedUrl, origin)
                if (cleanUrl.startsWith("http", true) && !isAdOrTrackerUrl(cleanUrl)) {
                    listOf(DiscoveredServer(label, cleanUrl, pageUrl))
                } else {
                    emptyList()
                }
            }
        }.awaitAll().flatten()
    }

    /**
     * Exact replication of StreamFlix FlixLatam, SoloLatino, Embed69 & Xupalace `dataLink`
     * (JWT + PoW AES-256-CBC + batch `POST /api/decrypt`) and `go_to_playerVast('...')` decryption.
     */
    private suspend fun extractDataLinkAndPlayerVastServers(
        embedHtml: String,
        embedUrl: String,
        siteOrigin: String,
        fallbackLabel: String
    ): List<DiscoveredServer> {
        val out = mutableListOf<DiscoveredServer>()
        val embedOrigin = extractOrigin(embedUrl).ifBlank { siteOrigin }
        val doc = Jsoup.parse(embedHtml, embedUrl)

        // Check PoW AES key params
        var aesKey: ByteArray? = null
        val challenge = POW_CHALLENGE_REGEX.find(embedHtml)?.groupValues?.get(1)
        val difficulty = POW_DIFFICULTY_REGEX.find(embedHtml)?.groupValues?.get(1)?.toIntOrNull()
        val salt = POW_SALT_REGEX.find(embedHtml)?.groupValues?.get(1)
        if (challenge != null && difficulty != null && salt != null && difficulty in 0..6) {
            aesKey = solveSha256PoW(challenge, difficulty, salt)
        }

        // 1. dataLink = [...] JSON array (plain HTTP, JWT, PoW AES, or Embed69/Xupalace POST /api/decrypt)
        val scriptData = doc.selectFirst("script:containsData(dataLink)")?.data() ?: embedHtml
        val dataLinkJson = DATA_LINK_REGEX.find(scriptData)?.groupValues?.get(1)
            ?: extractJsArrayLiteral(scriptData, "dataLink")
        if (!dataLinkJson.isNullOrBlank()) {
            val pendingApiDecrypt = mutableListOf<Triple<String, String, String>>() // (label, encryptedLink, videoLang)
            runCatching {
                val arr = JSONArray(dataLinkJson)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val videoLang = item.optString("video_language").trim()
                    val embedsArr = item.optJSONArray("sortedEmbeds") ?: item.optJSONArray("embeds") ?: continue
                    for (j in 0 until embedsArr.length()) {
                        val embed = embedsArr.optJSONObject(j) ?: continue
                        val serverName = embed.optString("servername").trim()
                        if (serverName.equals("download", true)) continue
                        val rawLink = embed.optString("link").trim()
                        if (rawLink.isBlank()) continue

                        val titleName = serverName.replaceFirstChar { it.titlecase(Locale.ROOT) }.ifBlank { fallbackLabel }
                        val label = if (videoLang.isNotBlank()) "$titleName [$videoLang]" else titleName

                        val decrypted = when {
                            rawLink.startsWith("http", true) -> rawLink
                            rawLink.split(".").size == 3 -> decodeJwtLinkPayload(rawLink)
                            aesKey != null -> decryptAesCbc(rawLink, aesKey)
                            else -> null
                        }?.trim()

                        if (!decrypted.isNullOrBlank() && decrypted.startsWith("http", true)) {
                            out.add(DiscoveredServer(label, decrypted, embedUrl))
                        } else if (!rawLink.startsWith("http", true) && rawLink.length >= 16) {
                            pendingApiDecrypt.add(Triple(label, rawLink, videoLang))
                        }
                    }
                }
            }

            // Batch-decrypt Embed69 / Xupalace encrypted links via POST <origin>/api/decrypt
            if (pendingApiDecrypt.isNotEmpty() && embedOrigin.startsWith("http", true)) {
                runCatching {
                    val linksArray = JSONArray()
                    pendingApiDecrypt.take(12).forEach { linksArray.put(it.second) }
                    val decryptBody = JSONObject().put("links", linksArray).toString()
                    val respText = fetcher.postJson(
                        url = "$embedOrigin/api/decrypt",
                        jsonBody = decryptBody,
                        headers = mapOf(
                            "Referer" to embedUrl,
                            "Origin" to embedOrigin,
                            "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                    if (respText.trimStart().startsWith("{")) {
                        val respObj = JSONObject(respText)
                        val respLinks = respObj.optJSONArray("links")
                        if (respLinks != null) {
                            for (k in 0 until minOf(respLinks.length(), pendingApiDecrypt.size)) {
                                val entry = respLinks.opt(k)
                                val urlStr = when (entry) {
                                    is JSONObject -> entry.optString("link").ifBlank { entry.optString("url") }
                                    is String -> entry
                                    else -> ""
                                }.trim()
                                val cleanUrl = normalizeCandidateUrl(urlStr, embedOrigin)
                                if (cleanUrl.startsWith("http", true) && !isAdOrTrackerUrl(cleanUrl)) {
                                    out.add(DiscoveredServer(pendingApiDecrypt[k].first, cleanUrl, embedUrl))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. .ODDIV .OD_1 li[onclick] -> go_to_playerVast('...')
        doc.select(".ODDIV .OD_1 li[onclick], li[onclick*=go_to_playerVast]").forEachIndexed { idx, el ->
            val onclick = el.attr("onclick")
            val matchUrl = PLAYER_VAST_REGEX.find(onclick)?.groupValues?.get(1)?.trim()
            if (!matchUrl.isNullOrBlank()) {
                val resolved = normalizeCandidateUrl(matchUrl, embedOrigin)
                val serverName = el.selectFirst("span")?.text()?.trim().orEmpty().ifBlank { "$fallbackLabel #${idx + 1}" }
                if (resolved.startsWith("http", true) &&
                    !serverName.contains("download", true) &&
                    !serverName.contains("1fichier", true)
                ) {
                    out.add(DiscoveredServer(serverName, resolved, embedUrl))
                }
            }
        }

        // 3. Nested direct <iframe> (including HTML-entity-escaped `&lt;iframe`) inside the embed wrapper
        if (out.isEmpty()) {
            val scanDoc = if (embedHtml.contains("&lt;iframe", true)) {
                Jsoup.parse(org.jsoup.parser.Parser.unescapeEntities(embedHtml, false), embedUrl)
            } else {
                doc
            }
            scanDoc.select("iframe[src], iframe[data-src]").forEach { iframe ->
                val raw = iframe.attr("src").ifBlank { iframe.attr("data-src") }
                val resolved = normalizeCandidateUrl(raw, embedOrigin)
                if (resolved.startsWith("http", true) && !isAdOrTrackerUrl(resolved) && resolved != embedUrl) {
                    out.add(DiscoveredServer("$fallbackLabel · ${extractHost(resolved)}", resolved, embedUrl))
                }
            }
        }

        return out
    }

    private fun collectStaticMediaFromPage(
        doc: Document,
        rawHtml: String,
        pageUrl: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        doc.select("video[src], video[data-src], video[data-hls], video[data-mp4], video[data-video], video[data-stream], video source[src], video source[data-src], source[src], source[data-src], [data-hls], [data-mp4], a[href]").forEach { el ->
            if (isExcludedDomContext(el)) return@forEach
            val attr = when {
                el.tagName() == "a" -> "href"
                el.hasAttr("src") -> "src"
                el.hasAttr("data-hls") -> "data-hls"
                el.hasAttr("data-mp4") -> "data-mp4"
                el.hasAttr("data-video") -> "data-video"
                el.hasAttr("data-stream") -> "data-stream"
                else -> "data-src"
            }
            val candidate = cleanMediaUrl(el.absUrl(attr).ifBlank { el.attr(attr) }, pageUrl)
            val isExplicitMediaTag = el.tagName() in setOf("video", "source") ||
                attr in setOf("data-hls", "data-mp4", "data-video", "data-stream")
            val validCandidate = if (el.tagName() == "a") {
                isLikelyStreamUrl(candidate)
            } else {
                candidate.startsWith("http", ignoreCase = true) &&
                    !isLikelyNonVideoAssetOrSegmentOrTrailer(candidate) &&
                    (isLikelyCdnOrDirectStreamUrl(candidate, fromExplicitPlayerField = isExplicitMediaTag) || !isLikelyWebPageNotEmbed(candidate, pageUrl))
            }
            if (validCandidate &&
                !isAdOrTrackerUrl(candidate) &&
                !isNonFeatureEmbedUrl(candidate) &&
                !isLikelyWebPageNotEmbed(candidate, pageUrl) &&
                seen.add(candidate)
            ) {
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(candidate, "Directo"),
                        url = candidate,
                        isDirectMedia = true,
                        refererUrl = pageUrl,
                        originUrl = extractOrigin(pageUrl)
                    )
                )
            }
        }

        doc.select("meta[property='og:video'], meta[property='og:video:url'], meta[property='og:video:secure_url']").forEach { meta ->
            val content = cleanMediaUrl(meta.attr("content"), pageUrl)
            if (content.startsWith("http", true) &&
                !isAdOrTrackerUrl(content) &&
                !isNonFeatureEmbedUrl(content) &&
                !isLikelyWebPageNotEmbed(content, pageUrl) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(content) &&
                seen.add(content)
            ) {
                val isDirect = isDirectVideoUrl(content)
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(content, if (isDirect) "Directo" else extractHost(content)),
                        url = content,
                        isDirectMedia = isDirect,
                        refererUrl = pageUrl,
                        originUrl = extractOrigin(pageUrl)
                    )
                )
            }
        }

        doc.select("script[type='application/ld+json']").forEach { script ->
            extractStreamsFromLdJson(script.data(), pageUrl, out, seen)
        }

        val cleanedRawHtml = stripNonContentHtmlSections(rawHtml)
        extractMediaUrlsFromText(cleanedRawHtml, pageUrl, "Extraído", out, seen)
    }

    private fun extractStreamsFromLdJson(
        jsonData: String,
        pageUrl: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        if (jsonData.isBlank()) return
        val parsedRoot = runCatching { org.json.JSONTokener(jsonData).nextValue() }.getOrNull()
        if (parsedRoot == null) {
            LD_JSON_URL_REGEX.findAll(jsonData).forEach { match ->
                val prefix = jsonData.substring((match.range.first - 65).coerceAtLeast(0), match.range.first).lowercase()
                if (hasNonFeatureKeyPrefix(prefix)) return@forEach
                val found = cleanMediaUrl(match.groupValues[1], pageUrl)
                addLdJsonStreamIfValid(found, pageUrl, out, seen)
            }
            return
        }

        fun walk(node: Any?, keyHint: String = "") {
            when (node) {
                is JSONObject -> {
                    val lowerKey = keyHint.lowercase()
                    if (lowerKey in EXCLUDED_JSON_SUBTREES) return

                    val typeVal = node.optString("@type").lowercase()
                    val nameVal = node.optString("name").ifBlank { node.optString("headline") }
                    val descVal = node.optString("description")
                    val durationStr = node.optString("duration")
                    val parsedDurationSec = parseIsoOrTextDurationSec(durationStr)
                    val isTrailerObject = (typeVal.contains("videoobject") || node.has("contentUrl") || node.has("embedUrl")) &&
                        (isNonFeatureTitleOrSnippet(nameVal, descVal) || (parsedDurationSec != null && parsedDurationSec in 1 until 300))

                    if (!isTrailerObject) {
                        listOf("contentUrl", "embedUrl", "contenturl", "embedurl").forEach { field ->
                            val rawUrl = node.optString(field).trim()
                            if (rawUrl.isNotBlank()) {
                                val found = cleanMediaUrl(rawUrl, pageUrl)
                                addLdJsonStreamIfValid(found, pageUrl, out, seen)
                            }
                        }
                    }

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val child = node.opt(k)
                        if (child is JSONObject || child is JSONArray) {
                            walk(child, k)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i), keyHint)
                    }
                }
            }
        }
        walk(parsedRoot)
    }

    private fun addLdJsonStreamIfValid(
        found: String,
        pageUrl: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        if (found.startsWith("http", true) &&
            !isAdOrTrackerUrl(found) &&
            !isNonFeatureEmbedUrl(found) &&
            !isLikelyWebPageNotEmbed(found, pageUrl) &&
            !isLikelyNonVideoAssetOrSegmentOrTrailer(found) &&
            seen.add(found)
        ) {
            val isDirect = isDirectVideoUrl(found)
            out.add(
                ExtractedStream(
                    label = streamLabelForUrl(found, if (isDirect) "Directo" else extractHost(found)),
                    url = found,
                    isDirectMedia = isDirect,
                    refererUrl = pageUrl,
                    originUrl = extractOrigin(pageUrl)
                )
            )
        }
    }

    private fun extractMediaUrlsFromText(
        text: String,
        refererUrl: String,
        labelHint: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>,
        originUrl: String = extractOrigin(refererUrl)
    ) {
        val unescaped = unescapeMediaPayload(text)

        fun isPrefixedByTrailerOrAdKey(matchStart: Int): Boolean {
            val prefixStart = (matchStart - 72).coerceAtLeast(0)
            var sliceStart = prefixStart
            for (idx in (matchStart - 1) downTo prefixStart) {
                val ch = unescaped[idx]
                if (ch == ';' || ch == '\n' || ch == '\r' || ch == ',' || ch == '{' || ch == '}') {
                    sliceStart = idx + 1
                    break
                }
            }
            val prefix = unescaped.substring(sliceStart, matchStart).lowercase()
            return hasNonFeatureKeyPrefix(prefix)
        }

        // 1. StreamWish / VidHide priority pattern: hls4 / hls3 / hls2 / file: "https://...m3u8" or "/stream/...m3u8"
        HLS_VARIANT_REGEX.findAll(unescaped)
            .sortedByDescending { it.groupValues[1].toIntOrNull() ?: 0 }
            .forEach { match ->
                if (isPrefixedByTrailerOrAdKey(match.range.first)) return@forEach
                val rawUrl = cleanMediaUrl(match.groupValues[2], refererUrl)
                if (rawUrl.startsWith("http", true) &&
                    !isAdOrTrackerUrl(rawUrl) &&
                    !isNonFeatureEmbedUrl(rawUrl) &&
                    !isLikelyNonVideoAssetOrSegmentOrTrailer(rawUrl) &&
                    seen.add(rawUrl)
                ) {
                    out.add(
                        ExtractedStream(
                            label = streamLabelForUrl(rawUrl, labelHint),
                            url = rawUrl,
                            isDirectMedia = true,
                            refererUrl = refererUrl,
                            originUrl = originUrl
                        )
                    )
                }
            }

        // 2. Direct Media Regex (.m3u8, .mp4, .webm, .mpd, tokenized streams)
        DIRECT_MEDIA_REGEX.findAll(unescaped).forEach { match ->
            if (isPrefixedByTrailerOrAdKey(match.range.first)) return@forEach
            val rawUrl = cleanMediaUrl(match.value, refererUrl)
            if (rawUrl.startsWith("http", true) &&
                !isAdOrTrackerUrl(rawUrl) &&
                !isNonFeatureEmbedUrl(rawUrl) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(rawUrl) &&
                seen.add(rawUrl)
            ) {
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(rawUrl, labelHint),
                        url = rawUrl,
                        isDirectMedia = true,
                        refererUrl = refererUrl,
                        originUrl = originUrl
                    )
                )
            }
        }

        // 3. JS Player setup configs (file, src, source, hlsUrl, mp4Url, video_url, playbackUrl, etc.)
        JS_PLAYER_KEY_REGEX.findAll(unescaped).forEach { match ->
            if (isPrefixedByTrailerOrAdKey(match.range.first)) return@forEach
            val candidate = cleanMediaUrl(match.groupValues[1], refererUrl)
            if (candidate.startsWith("http", ignoreCase = true) &&
                !isAdOrTrackerUrl(candidate) &&
                !isNonFeatureEmbedUrl(candidate) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(candidate) &&
                isLikelyCdnOrDirectStreamUrl(candidate, fromExplicitPlayerField = true) &&
                seen.add(candidate)
            ) {
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(candidate, labelHint),
                        url = candidate,
                        isDirectMedia = true,
                        refererUrl = refererUrl,
                        originUrl = originUrl
                    )
                )
            }
        }

        // 4. Hls.js loadSource(...) & Player.src(...) / Artplayer / Video.js / Plyr setup
        HLS_LOAD_SOURCE_REGEX.findAll(unescaped).forEach { match ->
            if (isPrefixedByTrailerOrAdKey(match.range.first)) return@forEach
            val candidate = cleanMediaUrl(match.groupValues[1], refererUrl)
            if (candidate.startsWith("http", true) &&
                !isAdOrTrackerUrl(candidate) &&
                !isNonFeatureEmbedUrl(candidate) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(candidate) &&
                seen.add(candidate)
            ) {
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(candidate, "$labelHint · HLS"),
                        url = candidate,
                        isDirectMedia = true,
                        refererUrl = refererUrl,
                        originUrl = originUrl
                    )
                )
            }
        }
    }

    private fun collectEmbedCandidates(
        doc: Document,
        rawHtml: String,
        pageUrl: String
    ): List<String> {
        val candidates = linkedSetOf<String>()

        fun registerCandidate(rawVal: String) {
            val trimmed = rawVal.trim().replace("\\/", "/")
            if (trimmed.isBlank()) return
            val resolved = when {
                trimmed.startsWith("http", ignoreCase = true) -> trimmed
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("/") -> resolveRelative(pageUrl, trimmed)
                isBase64Http(trimmed) -> decodeBase64String(trimmed)
                else -> ""
            }
            val unwrapped = unwrapQueryUrlParam(resolved)
            if (unwrapped.startsWith("http", ignoreCase = true) &&
                !isAdOrTrackerUrl(unwrapped) &&
                !isNonFeatureEmbedUrl(unwrapped) &&
                !isLikelyNonVideoAssetOrSegmentOrTrailer(unwrapped) &&
                !isLikelyWebPageNotEmbed(unwrapped, pageUrl)
            ) {
                candidates.add(unwrapped)
            }
        }

        doc.select("iframe").forEach { iframe ->
            if (isExcludedDomContext(iframe)) return@forEach
            listOf("src", "data-src", "data-lazy-src", "data-litespeed-src", "data-url", "data-iframe").forEach { attr ->
                val raw = iframe.attr(attr).trim()
                if (raw.isNotBlank()) registerCandidate(raw)
            }
            // Custom sites frequently nest the real player inside <iframe srcdoc="...">
            val srcdoc = iframe.attr("srcdoc").trim()
            if (srcdoc.isNotBlank()) {
                runCatching {
                    val innerDoc = Jsoup.parse(srcdoc, pageUrl)
                    innerDoc.select("iframe[src], iframe[data-src], video[src], source[src]").forEach { nested ->
                        val nestedRaw = nested.attr("src").ifBlank { nested.attr("data-src") }
                        if (nestedRaw.isNotBlank()) registerCandidate(nestedRaw)
                    }
                }
            }
        }

        // Legacy/custom <embed src="..."> and <object data="...">
        doc.select("embed[src], object[data]").forEach { el ->
            if (isExcludedDomContext(el)) return@forEach
            val raw = el.attr("src").ifBlank { el.attr("data") }
            if (raw.isNotBlank()) registerCandidate(raw)
        }

        // Player server tabs/buttons commonly used across DooPlay / Cuevana / CineCalidad / Custom streaming sites
        val embedAttrs = listOf(
            "data-embed", "data-video", "data-url", "data-link", "data-iframe", "data-src",
            "data-option", "data-server", "data-player", "data-play", "data-sv", "data-vid",
            "data-r", "data-hls", "data-mp4", "data-source", "data-src-video", "data-embed-url",
            "data-lazy", "data-href", "data-target", "data-frame", "data-file", "data-stream",
            "data-b64", "data-code", "data-hash", "data-mirror", "data-srv", "data-opt",
            "data-player-url", "data-embed-src"
        )
        embedAttrs.forEach { attr ->
            doc.select("[$attr]").forEach { el ->
                if (isExcludedDomContext(el) ||
                    el.hasClass("dooplay_player_option_trailer") ||
                    el.text().contains("trailer", ignoreCase = true)
                ) return@forEach
                registerCandidate(el.attr(attr))
            }
        }

        // Receta remota aplicada para este host (recipes.json del repo):
        // selectores EXTRA que se suman a los genéricos para cuando el sitio
        // cambió su HTML y lo ya conocido no encuentra el reproductor. Un
        // selector inválido en el JSON se ignora sin romper la extracción.
        RemoteRecipeStore.recipeForHost(pageUrl)?.let { recipe ->
            val extraSelectors = recipe.selectors.iframeSelectors +
                recipe.selectors.serverButtons +
                recipe.selectors.directLinks
            extraSelectors.forEach { selector ->
                runCatching { doc.select(selector) }.getOrNull()?.forEach { el ->
                    if (isExcludedDomContext(el)) return@forEach
                    listOf("src", "data-src", "data-url", "data-embed", "data-iframe", "data-option", "href")
                        .forEach { attr -> registerCandidate(el.attr(attr)) }
                }
            }
        }

        // Custom-site onclick player triggers: onclick="loadPlayer('https://...')" / changeServer('base64') / etc.
        val onclickUrlRegex = Regex("""(?i)['"]((https?:)?//[^'"\s<>]+|/[a-z0-9._/-]*(?:player|embed|watch|play|stream|video|repro|servidor|iframe|ver)[^'"\s<>]*|aHR0c[A-Za-z0-9+/=_-]{10,})['"]""")
        doc.select("[onclick]").forEach { el ->
            if (isExcludedDomContext(el) ||
                el.hasClass("dooplay_player_option_trailer") ||
                el.text().contains("trailer", ignoreCase = true)
            ) return@forEach
            val onclick = el.attr("onclick")
            if (onclick.isBlank() || onclick.contains("trailer", ignoreCase = true)) return@forEach
            onclickUrlRegex.findAll(onclick).forEach { m ->
                registerCandidate(m.groupValues[1])
            }
        }

        val cleanedHtml = stripNonContentHtmlSections(rawHtml)
        val htmlForIframeScan = if (cleanedHtml.contains("&lt;iframe", true)) {
            org.jsoup.parser.Parser.unescapeEntities(cleanedHtml, false)
        } else {
            cleanedHtml
        }
        IFRAME_SRC_REGEX
            .findAll(htmlForIframeScan)
            .forEach { match ->
                val prefix = htmlForIframeScan.substring((match.range.first - 65).coerceAtLeast(0), match.range.first).lowercase()
                if (hasNonFeatureKeyPrefix(prefix)) return@forEach
                registerCandidate(match.groupValues[1])
            }

        // Inline JS server/player assignments commonly used on custom websites
        val inlineJsPlayerUrlRegex = Regex(
            """(?i)\b(?:embed_?url|player_?url|iframe_?url|video_?url|stream_?url|server_?url|mirror_?url|src_?video)\s*[:=]\s*['"]((?:https?:)?\\?/\\?/[^'"\s<>]+|aHR0c[A-Za-z0-9+/=_-]{10,})['"]"""
        )
        inlineJsPlayerUrlRegex.findAll(cleanedHtml).take(16).forEach { m ->
            val prefix = cleanedHtml.substring((m.range.first - 65).coerceAtLeast(0), m.range.first).lowercase()
            if (!hasNonFeatureKeyPrefix(prefix)) {
                registerCandidate(m.groupValues[1])
            }
        }

        // Next.js __NEXT_DATA__ structured embed/stream extraction (skips related/recommendations/trailers subtrees!)
        doc.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() }?.let { nextData ->
            collectNextDataEmbeds(nextData, pageUrl, candidates)
        }

        return candidates.toList()
    }

    private fun collectNextDataEmbeds(
        nextDataJson: String,
        pageUrl: String,
        candidates: MutableSet<String>
    ) {
        val root = runCatching { JSONObject(nextDataJson) }.getOrNull() ?: return
        val pageHost = extractHost(pageUrl).lowercase().removePrefix("www.")

        fun walk(node: Any?, keyHint: String = "") {
            when (node) {
                is JSONObject -> {
                    val lowerKey = keyHint.lowercase()
                    if (lowerKey in EXCLUDED_JSON_SUBTREES) return
                    val objType = node.optString("type").lowercase()
                    if (objType == "trailer" || objType == "teaser") return

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val kLower = k.lowercase()
                        if (kLower in EXCLUDED_JSON_SUBTREES) continue
                        val child = node.opt(k)
                        when (child) {
                            is String -> {
                                val rawFound = child.trim().replace("\\/", "/")
                                val normalized = when {
                                    rawFound.startsWith("http", true) -> rawFound
                                    rawFound.startsWith("//") -> "https:$rawFound"
                                    else -> ""
                                }
                                if (normalized.isBlank()) continue
                                val isExplicitVideoKey = kLower in VIDEO_EMBED_JSON_KEYS
                                val isGenericUrlInVideoNode = (kLower == "url" || kLower == "link") &&
                                    (lowerKey in VIDEO_CONTAINER_JSON_KEYS || node.has("servername") || node.has("embed") || node.has("cyberlocker"))
                                if (!isExplicitVideoKey && !isGenericUrlInVideoNode) continue

                                val targetHost = extractHost(normalized).lowercase().removePrefix("www.")
                                val looksLikeInternalCatalogCard = (targetHost == pageHost) &&
                                    !isDirectVideoUrl(normalized) &&
                                    (node.has("slug") || node.has("poster") || node.has("titles"))
                                if (!looksLikeInternalCatalogCard &&
                                    !isAdOrTrackerUrl(normalized) &&
                                    !isNonFeatureEmbedUrl(normalized) &&
                                    !isLikelyNonVideoAssetOrSegmentOrTrailer(normalized) &&
                                    !isLikelyWebPageNotEmbed(normalized, pageUrl)
                                ) {
                                    candidates.add(normalized)
                                }
                            }
                            is JSONObject, is JSONArray -> walk(child, k)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i), keyHint)
                    }
                }
            }
        }
        walk(root)
    }

    /**
     * Resuelve bajo demanda una única opción/servidor embebido (VidHide, StreamWish, Filemoon,
     * Embed69, DameDameHoy, ToroPlay, Voe, Mixdrop, Dood, Streamtape, OkRu, etc.) a flujos directos
     * `.m3u8`/`.mp4` mediante OkHttp + desempaquetado JS + rotación de mirrors, para reproducir al
     * instante cualquier opción elegida por el usuario sin esperar al WebView oculto.
     */
    suspend fun resolveSingleEmbedOption(
        embedUrl: String,
        refererUrl: String,
        labelPrefix: String = "Servidor",
        useDesktopMode: Boolean = true,
        rootPageUrl: String = ""
    ): List<ExtractedStream> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val cleanUrl = MediaUrlSanitizer.sanitizeMediaUrl(embedUrl)
        if (!cleanUrl.startsWith("http", ignoreCase = true) || isAdOrTrackerUrl(cleanUrl)) {
            return@withContext emptyList()
        }
        val cachedDirect = ResolvedStreamCache.get(cleanUrl)
        if (cachedDirect.isNotEmpty()) {
            return@withContext cachedDirect
        }

        val out = mutableListOf<ExtractedStream>()
        val seen = HashSet<String>()
        val cloudEngine = CloudDirectExtractionEngine(fetcher)

        // Techo duro global de la resolución bajo demanda: las fases son
        // secuenciales y sin techo el usuario esperaba sin respuesta ante
        // cualquier host lento. Al cortarse se conserva lo ya resuelto.
        withTimeoutOrNull(45_000L) {
        // 1. Motor Cloud-API / Protocolo directo sin WebView (Pixeldrain, GDrive, Archive, BunnyCDN, Vimeo, VidSrc, VidLink, EmbedSu, MegaCloud)
        runCatching {
            cloudEngine.tryExtractDirectByProtocol(
                embedUrl = cleanUrl,
                refererUrl = refererUrl,
                labelPrefix = labelPrefix,
                useDesktopMode = useDesktopMode
            ).forEach { s ->
                if (seen.add(s.url)) out.add(s)
            }
        }

        // 2. Ruta rápida VidHide
        if (out.none { it.isDirectMedia } && VidHideHostingService.isVidHideUrl(cleanUrl)) {
            runCatching {
                val origin = extractOrigin(cleanUrl)
                val html = fetcher.fetchResponseInfo(
                    cleanUrl,
                    mapOf(
                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                        "Referer" to refererUrl.ifBlank { origin.ifBlank { cleanUrl } }
                    )
                )?.body.orEmpty()
                if (html.isNotBlank() && !isDeadEmbedPageHtml(html)) {
                    VidHideHostingService.parseVidHideStreamsFromHtml(
                        rawHtml = html,
                        pageUrl = cleanUrl,
                        labelPrefix = labelPrefix
                    ).forEach { s ->
                        if (seen.add(s.url)) out.add(s)
                    }
                }
            }
        }

        if (out.none { it.isDirectMedia }) {
            runCatching {
                unwrapEmbedRecursive(
                    embedUrl = cleanUrl,
                    refererUrl = refererUrl.ifBlank { extractOrigin(cleanUrl) },
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    depth = 0,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl,
                    allowExplicitRootEmbed = true
                )
            }
        }

        if (out.none { it.isDirectMedia } && VideoHostMirrorResolver.isKnownVideoEmbedHost(cleanUrl)) {
            runCatching {
                tryHostMirrorRotation(
                    embedUrl = cleanUrl,
                    refererUrl = refererUrl.ifBlank { extractOrigin(cleanUrl) },
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
            }
        }
        } // fin withTimeoutOrNull(45s)

        val finalStreams = rankAndDeduplicateStreams(out).filter {
            MediaUrlSanitizer.isValidPlayableUri(it.url) && !isLikelyNonVideoAssetOrSegmentOrTrailer(it.url)
        }
        if (finalStreams.any { it.isDirectMedia }) {
            ResolvedStreamCache.put(cleanUrl, finalStreams)
        }
        finalStreams
    }

    private suspend fun unwrapEmbedRecursive(
        embedUrl: String,
        refererUrl: String,
        labelPrefix: String,
        useDesktopMode: Boolean,
        depth: Int,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>,
        rootPageUrl: String,
        allowExplicitRootEmbed: Boolean = false,
        // El prewarm lo pasa a false: nunca debe acaparar el mutex de WebView
        // (lo necesita el sniffer del player) ni pagar renders en segundo plano.
        allowWebViewRender: Boolean = true
    ) {
        if (depth > 4 || !embedUrl.startsWith("http") || isAdOrTrackerUrl(embedUrl)) return
        if (!(allowExplicitRootEmbed && depth == 0) && isLikelyWebPageNotEmbed(embedUrl, rootPageUrl)) return

        val normalizedUrl = normalizeHostEmbedUrl(unwrapQueryUrlParam(embedUrl))
        val origin = extractOrigin(normalizedUrl)

        // 0. DameDameHoy / TomatoMatela `#HASH` direct bridge (`POST /details.php?v=HASH`)
        val lowerNormUrl = normalizedUrl.lowercase()
        if ((lowerNormUrl.contains("damedamehoy.") || lowerNormUrl.contains("tomatomatela.") || lowerNormUrl.contains("/embed.html#")) &&
            normalizedUrl.contains("#") &&
            origin.startsWith("http", true)
        ) {
            val hashToken = normalizedUrl.substringAfter("#").substringBefore("&").trim()
            if (hashToken.length >= 6) {
                val detailsResp = runCatching {
                    fetcher.postForm(
                        url = "$origin/details.php?v=$hashToken",
                        formParams = emptyMap(),
                        useDesktopMode = true,
                        referer = normalizedUrl
                    )
                }.getOrDefault("")
                val fileUrl = runCatching {
                    val obj = JSONObject(detailsResp)
                    obj.optString("file").ifBlank { obj.optString("url") }.trim()
                }.getOrDefault("")
                val resolvedFile = normalizeCandidateUrl(fileUrl, origin)
                if (resolvedFile.startsWith("http", true) && !isAdOrTrackerUrl(resolvedFile)) {
                    if (isDirectVideoUrl(resolvedFile)) {
                        if (seen.add(resolvedFile)) {
                            out.add(
                                ExtractedStream(
                                    label = streamLabelForUrl(resolvedFile, labelPrefix),
                                    url = resolvedFile,
                                    isDirectMedia = true,
                                    refererUrl = normalizedUrl,
                                    originUrl = origin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                        return
                    } else if (resolvedFile != normalizedUrl) {
                        unwrapEmbedRecursive(
                            embedUrl = resolvedFile,
                            refererUrl = normalizedUrl,
                            labelPrefix = labelPrefix,
                            useDesktopMode = useDesktopMode,
                            depth = depth + 1,
                            out = out,
                            seen = seen,
                            rootPageUrl = rootPageUrl
                        )
                        return
                    }
                }
            }
        }

        // 0b. StreamFlix Universal Bridge pre-resolution (`mysync.mov/stream/` or `player.*`)
        if (lowerNormUrl.contains("mysync.mov/stream/") ||
            extractHost(normalizedUrl).startsWith("player.", true)
        ) {
            val bridgeHtml = runCatching {
                fetcher.fetchWithHeaders(
                    normalizedUrl,
                    mapOf(
                        "Referer" to refererUrl,
                        "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA
                    )
                )
            }.getOrNull().orEmpty()
            val bridgeRedirect = findJsOrMetaRedirect(bridgeHtml)
                ?: Jsoup.parse(bridgeHtml, normalizedUrl).selectFirst("iframe[src], iframe[data-src]")
                    ?.let { it.absUrl("src").ifBlank { it.absUrl("data-src") } }
                ?: bridgeHtml.substringAfter("var url = '", "").substringBefore("'").takeIf { it.startsWith("http") }
            if (!bridgeRedirect.isNullOrBlank()) {
                val resolvedBridge = resolveRelative(normalizedUrl, bridgeRedirect)
                if (resolvedBridge.startsWith("http") && resolvedBridge != normalizedUrl) {
                    unwrapEmbedRecursive(
                        embedUrl = resolvedBridge,
                        refererUrl = normalizedUrl,
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        depth = depth + 1,
                        out = out,
                        seen = seen,
                        rootPageUrl = rootPageUrl
                    )
                    return
                }
            }
        }

        var usedUa = if (useDesktopMode) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
        val headers = buildMap {
            put("User-Agent", usedUa)
            if (refererUrl.isNotBlank()) {
                put("Referer", refererUrl)
                val refOrigin = extractOrigin(refererUrl)
                if (refOrigin.isNotBlank()) {
                    put("Origin", refOrigin)
                }
            }
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
        }

        var responseInfo = fetcher.fetchResponseInfo(normalizedUrl, headers)
        if (responseInfo == null || responseInfo.code in setOf(401, 403, 406, 429, 503)) {
            val toggledUa = if (useDesktopMode) DefaultWebPageFetcher.MOBILE_UA else DefaultWebPageFetcher.DESKTOP_UA
            val altHeaders = buildMap {
                put("User-Agent", toggledUa)
                if (origin.isNotBlank()) put("Referer", "$origin/")
                put("Accept", "*/*")
                put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            }
            val retried = runCatching { fetcher.fetchResponseInfo(normalizedUrl, altHeaders) }.getOrNull()
            if (retried != null && (retried.code in 200..299 || retried.body.length > (responseInfo?.body?.length ?: 0))) {
                responseInfo = retried
                usedUa = toggledUa
            }
        }
        val redirectedUrl = responseInfo?.finalUrl?.takeIf { it.startsWith("http") } ?: normalizedUrl
        val redirectedContentType = responseInfo?.headers?.entries
            ?.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.firstOrNull().orEmpty().lowercase()
        if (isDirectVideoUrl(redirectedUrl) ||
            redirectedContentType.startsWith("video/") ||
            redirectedContentType.startsWith("audio/") ||
            redirectedContentType.contains("mpegurl") ||
            redirectedContentType.contains("dash+xml")
        ) {
            if (seen.add(redirectedUrl)) {
                val effectiveReferer = normalizedUrl.ifBlank { refererUrl }
                out.add(
                    ExtractedStream(
                        label = streamLabelForUrl(redirectedUrl, labelPrefix),
                        url = redirectedUrl,
                        isDirectMedia = true,
                        refererUrl = effectiveReferer,
                        originUrl = extractOrigin(effectiveReferer),
                        userAgent = usedUa
                    )
                )
            }
            return
        }

        if (responseInfo?.code in setOf(404, 410, 451)) {
            if (depth == 0) {
                tryHostMirrorRotation(
                    embedUrl = normalizedUrl,
                    refererUrl = refererUrl,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
            }
            return
        }

        val html = responseInfo?.body?.takeIf { it.isNotBlank() && (responseInfo.code in 200..299 || responseInfo.body.length > 200) }
            ?: runCatching {
                fetcher.fetchWithHeaders(normalizedUrl, headers)
            }.getOrNull()
            ?: runCatching {
                fetcher.fetchHttpFast(
                    url = normalizedUrl,
                    useDesktopMode = !useDesktopMode,
                    referer = origin.ifBlank { refererUrl },
                    allowWebViewFallback = false
                )
            }.getOrNull()
            ?: runCatching {
                fetcher.fetchHttpFast(
                    url = normalizedUrl,
                    useDesktopMode = true,
                    referer = null,
                    allowWebViewFallback = false
                )
            }.getOrNull()

        if (html.isNullOrBlank()) {
            HostHealthTracker.recordFailure(normalizedUrl)
            // Rotate across ALL known video host mirrors (VidHide, StreamWish, Filemoon, Doodstream, VOE, MixDrop, LuluVdo, etc.)
            if (depth == 0) {
                tryHostMirrorRotation(
                    embedUrl = normalizedUrl,
                    refererUrl = refererUrl,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
                if (out.any { it.isDirectMedia }) return
            }

            // Try API-only extractors (Filemoon/LoadX) even if HTML was skipped
            val apiBefore = out.size
            extractApiOnlyHosts(normalizedUrl, refererUrl, labelPrefix, out, seen)
            if (out.size == apiBefore &&
                !HostHealthTracker.isInCooldown(normalizedUrl) &&
                seen.add(normalizedUrl) &&
                !isLikelyWebPageNotEmbed(normalizedUrl, rootPageUrl)
            ) {
                out.add(
                    ExtractedStream(
                        label = "$labelPrefix · ${extractHost(normalizedUrl)}",
                        url = normalizedUrl,
                        isDirectMedia = false,
                        refererUrl = refererUrl,
                        originUrl = extractOrigin(refererUrl),
                        userAgent = usedUa
                    )
                )
            }
            return
        }

        if (isDeadEmbedPageHtml(html)) {
            if (depth == 0) {
                tryHostMirrorRotation(
                    embedUrl = normalizedUrl,
                    refererUrl = refererUrl,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
            }
            return
        }

        val effectiveUrl = responseInfo?.finalUrl?.takeIf { it.startsWith("http") } ?: normalizedUrl
        val beforeCount = out.size
        val extractStartNs = System.nanoTime()
        val trimmedHtml = html.trimStart()
        if ((trimmedHtml.startsWith("{") || trimmedHtml.startsWith("[")) && !trimmedHtml.startsWith("<")) {
            val jsonStreams = CloudDirectExtractionEngine(fetcher).parseStandardSourcesJson(
                rawBody = html,
                refererUrl = effectiveUrl,
                originUrl = extractOrigin(effectiveUrl),
                label = labelPrefix
            )
            jsonStreams.forEach { s ->
                if (seen.add(s.url)) out.add(s)
            }
            if (out.none { it.isDirectMedia } && depth < 4) {
                val jsonEmbedUrls = extractEmbedUrlsFromJsonText(html, effectiveUrl)
                for (hopUrl in jsonEmbedUrls.take(3)) {
                    unwrapEmbedRecursive(
                        embedUrl = hopUrl,
                        refererUrl = effectiveUrl,
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        depth = depth + 1,
                        out = out,
                        seen = seen,
                        rootPageUrl = rootPageUrl
                    )
                    if (out.any { it.isDirectMedia }) break
                }
            }
            if (out.size > beforeCount) {
                if (out.drop(beforeCount).any { it.isDirectMedia }) {
                    HostHealthTracker.recordSuccess(effectiveUrl, (System.nanoTime() - extractStartNs) / 1_000_000L)
                    ResolvedStreamCache.put(normalizedUrl, out.drop(beforeCount))
                }
                return
            }
        }
        val doc = Jsoup.parse(html, effectiveUrl)

        // A. Check ALL StreamFlix Host-Specific Extractors first
        extractKnownHostStreams(
            pageUrl = effectiveUrl,
            refererUrl = refererUrl,
            doc = doc,
            rawHtml = html,
            responseHeaders = responseInfo?.headers.orEmpty(),
            labelPrefix = labelPrefix,
            useDesktopMode = useDesktopMode,
            out = out,
            seen = seen
        )

        // A2. Unwrap Embed69 / Xupalace / dataLink / go_to_playerVast wrappers concurrently for CineCalidad-speed launch!
        if (depth < 3 && (html.contains("dataLink") || html.contains("go_to_playerVast") || html.contains("ODDIV"))) {
            val wrapperServers = extractDataLinkAndPlayerVastServers(
                embedHtml = html,
                embedUrl = effectiveUrl,
                siteOrigin = extractOrigin(effectiveUrl),
                fallbackLabel = labelPrefix
            )
            if (wrapperServers.isNotEmpty()) {
                val topWrappers = wrapperServers
                    .sortedByDescending { serverCandidatePriorityScore(it.label, it.embedUrl) }
                    .take(6)
                val nestedCandidates = mutableListOf<DiscoveredServer>()
                topWrappers.forEach { ws ->
                    if (isDirectVideoUrl(ws.embedUrl)) {
                        if (seen.add(ws.embedUrl)) {
                            out.add(
                                ExtractedStream(
                                    label = streamLabelForUrl(ws.embedUrl, ws.label),
                                    url = ws.embedUrl,
                                    isDirectMedia = true,
                                    refererUrl = ws.refererUrl,
                                    originUrl = extractOrigin(ws.refererUrl),
                                    userAgent = usedUa
                                )
                            )
                        }
                    } else if (ws.embedUrl != effectiveUrl) {
                        nestedCandidates.add(ws)
                    }
                }
                if (nestedCandidates.isNotEmpty()) {
                    val wrapperChannel = Channel<Pair<DiscoveredServer, List<ExtractedStream>>>(capacity = nestedCandidates.size)
                    val resolvedWrapperUrls = hashSetOf<String>()
                    coroutineScope {
                        val jobs = nestedCandidates.map { ws ->
                            launch {
                                val localOut = mutableListOf<ExtractedStream>()
                                val localSeen = hashSetOf<String>()
                                try {
                                    unwrapEmbedRecursive(
                                        embedUrl = ws.embedUrl,
                                        refererUrl = effectiveUrl,
                                        labelPrefix = ws.label,
                                        useDesktopMode = useDesktopMode,
                                        depth = depth + 1,
                                        out = localOut,
                                        seen = localSeen,
                                        rootPageUrl = rootPageUrl
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                }
                                wrapperChannel.trySend(ws to localOut)
                            }
                        }
                        var completed = 0
                        var directFound = out.count { it.isDirectMedia }
                        var firstDirectMs = if (directFound > 0) System.currentTimeMillis() else 0L
                        val startedMs = System.currentTimeMillis()
                        while (completed < nestedCandidates.size) {
                            val now = System.currentTimeMillis()
                            val waitMs = when {
                                directFound >= 3 -> 0L
                                directFound >= 1 -> (500L - (now - firstDirectMs)).coerceAtLeast(0L)
                                else -> (4_200L - (now - startedMs)).coerceAtLeast(0L)
                            }
                            if (waitMs <= 0L) break
                            val packet = withTimeoutOrNull(waitMs) { wrapperChannel.receive() } ?: break
                            completed++
                            resolvedWrapperUrls.add(packet.first.embedUrl)
                            packet.second.forEach { s ->
                                if (seen.add(s.url)) {
                                    out.add(s)
                                    if (s.isDirectMedia) {
                                        directFound++
                                        if (firstDirectMs == 0L) firstDirectMs = System.currentTimeMillis()
                                    }
                                }
                            }
                        }
                        while (true) {
                            val buffered = wrapperChannel.tryReceive().getOrNull() ?: break
                            resolvedWrapperUrls.add(buffered.first.embedUrl)
                            buffered.second.forEach { s ->
                                if (seen.add(s.url)) out.add(s)
                            }
                        }
                        jobs.forEach { it.cancel() }
                        wrapperChannel.close()
                    }
                    // Preserve any unresolved wrapper mirrors as on-demand fallbacks
                    nestedCandidates.forEach { ws ->
                        if (ws.embedUrl !in resolvedWrapperUrls &&
                            !HostHealthTracker.isInCooldown(ws.embedUrl) &&
                            seen.add(ws.embedUrl)
                        ) {
                            out.add(
                                ExtractedStream(
                                    label = "${ws.label} · ${extractHost(ws.embedUrl)}",
                                    url = ws.embedUrl,
                                    isDirectMedia = false,
                                    refererUrl = effectiveUrl,
                                    originUrl = extractOrigin(effectiveUrl),
                                    userAgent = usedUa
                                )
                            )
                        }
                    }
                }
            }
        }

        // B. Generic static media + full radix-95 JsUnpacker + base64 + CloudDirect (MixDrop/VidMoly/StreamRuby/BunnyCDN/Sandbox 2.0 fetch/XHR)
        collectStaticMediaFromPage(doc, html, effectiveUrl, out, seen)
        extractUnpackedJsPayloads(html).forEach { unpacked ->
            extractMediaUrlsFromText(unpacked, effectiveUrl, "$labelPrefix · Stream", out, seen, extractOrigin(effectiveUrl))
        }
        if (out.none { it.isDirectMedia }) {
            runCatching {
                CloudDirectExtractionEngine(fetcher).extractFromPagePayload(
                    pageUrl = effectiveUrl,
                    refererUrl = refererUrl,
                    rawHtml = html,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen
                )
            }
        }
        if (out.size > beforeCount && out.drop(beforeCount).any { it.isDirectMedia }) {
            HostHealthTracker.recordSuccess(effectiveUrl, (System.nanoTime() - extractStartNs) / 1_000_000L)
            ResolvedStreamCache.put(normalizedUrl, out.drop(beforeCount))
        }

        // C. Follow bridge / JS redirect hops & nested iframes
        // OJO: la puerta es "aún sin directos", no "out sin cambios": pasos
        // genéricos previos pueden añadir basura no-directa y con la puerta
        // anterior jamás se seguían el redirect JS (espejos VOE) ni el
        // formulario de reto (Vimeos/VidHide) — nada reproducía.
        if (out.none { it.isDirectMedia } && depth < 4) {
            val jsRedirect = findJsOrMetaRedirect(html)
                ?: extractUnpackedJsPayloads(html).firstNotNullOfOrNull { findJsOrMetaRedirect(it) }
            if (!jsRedirect.isNullOrBlank()) {
                val resolvedRedirect = resolveRelative(effectiveUrl, jsRedirect)
                if (resolvedRedirect.startsWith("http") && resolvedRedirect != effectiveUrl) {
                    unwrapEmbedRecursive(
                        embedUrl = resolvedRedirect,
                        refererUrl = effectiveUrl,
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        depth = depth + 1,
                        out = out,
                        seen = seen,
                        rootPageUrl = rootPageUrl
                    )
                    if (out.size > beforeCount) return
                }
            }

            val iframeScanDoc = if (html.contains("&lt;iframe", true)) {
                Jsoup.parse(org.jsoup.parser.Parser.unescapeEntities(html, false), effectiveUrl)
            } else {
                doc
            }
            val nestedIframes = iframeScanDoc.select("iframe[src], iframe[data-src], iframe[data-lazy-src]")
                .mapNotNull { el ->
                    el.absUrl("src")
                        .ifBlank { el.absUrl("data-src") }
                        .ifBlank { el.absUrl("data-lazy-src") }
                        .takeIf {
                            it.startsWith("http") &&
                                it != effectiveUrl &&
                                !isAdOrTrackerUrl(it) &&
                                !isLikelyWebPageNotEmbed(it, rootPageUrl)
                        }
                }
                .distinct()
            if (nestedIframes.isNotEmpty()) {
                nestedIframes.take(4).forEach { nested ->
                    unwrapEmbedRecursive(
                        embedUrl = nested,
                        refererUrl = effectiveUrl,
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        depth = depth + 1,
                        out = out,
                        seen = seen,
                        rootPageUrl = rootPageUrl
                    )
                }
            } else {
                val formHopHandled = tryFollowAutoSubmitForm(
                    doc = iframeScanDoc,
                    rawHtml = html,
                    effectiveUrl = effectiveUrl,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    depth = depth,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
                if (!formHopHandled && depth == 0) {
                    tryHostMirrorRotation(
                        embedUrl = effectiveUrl,
                        refererUrl = refererUrl,
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        out = out,
                        seen = seen,
                        rootPageUrl = rootPageUrl
                    )
                }
            }
            if (out.size == beforeCount && depth == 0 && allowWebViewRender && html.length < 16_000) {
                // D. Headless ad-blocked WebView DOM render fallback (only for compact JS interstitials)
                val rendered = fetcher.renderDomWithWebView(effectiveUrl, useDesktopMode, referer = refererUrl)
                if (!rendered.isNullOrBlank()) {
                    val renderedDoc = Jsoup.parse(rendered, effectiveUrl)
                    extractKnownHostStreams(
                        pageUrl = effectiveUrl,
                        refererUrl = refererUrl,
                        doc = renderedDoc,
                        rawHtml = rendered,
                        responseHeaders = emptyMap(),
                        labelPrefix = labelPrefix,
                        useDesktopMode = useDesktopMode,
                        out = out,
                        seen = seen
                    )
                    collectStaticMediaFromPage(renderedDoc, rendered, effectiveUrl, out, seen)
                }
            }
        }

        // E. Keep ONLY healthy real embed-host URL as sniffer fallback (NEVER dead/404 or webpage)
        val respCode = responseInfo?.code ?: 200
        if (out.size == beforeCount &&
            respCode in 200..399 &&
            !isDeadEmbedPageHtml(html) &&
            !HostHealthTracker.isInCooldown(effectiveUrl) &&
            seen.add(effectiveUrl) &&
            !isLikelyWebPageNotEmbed(effectiveUrl, rootPageUrl)
        ) {
            out.add(
                ExtractedStream(
                    label = "$labelPrefix · ${extractHost(effectiveUrl)}",
                    url = effectiveUrl,
                    isDirectMedia = false,
                    refererUrl = refererUrl,
                    originUrl = extractOrigin(refererUrl),
                    userAgent = usedUa
                )
            )
        }
    }

    private suspend fun tryFollowAutoSubmitForm(
        doc: Document,
        rawHtml: String,
        effectiveUrl: String,
        labelPrefix: String,
        useDesktopMode: Boolean,
        depth: Int,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>,
        rootPageUrl: String
    ): Boolean {
        if (depth >= 4) return false
        val forms = doc.select("form[action]")
        if (forms.isEmpty()) return false
        val candidateForm = forms.firstOrNull { form ->
            val actionLower = form.attr("action").lowercase()
            val idClassLower = "${form.id()} ${form.className()}".lowercase()
            val isSearchOrAuth = listOf("search", "buscar", "login", "signin", "register", "comment", "subscribe", "newsletter")
                .any { actionLower.contains(it) || idClassLower.contains(it) }
            if (isSearchOrAuth) return@firstOrNull false
            val hasHiddenOrSubmit = form.select("input[type=hidden]").isNotEmpty() ||
                rawHtml.contains(".submit()", ignoreCase = true) ||
                form.select("button[type=submit], input[type=submit]").isNotEmpty()
            hasHiddenOrSubmit
        } ?: return false

        val actionUrl = candidateForm.absUrl("action").ifBlank {
            resolveRelative(effectiveUrl, candidateForm.attr("action"))
        }
        if (!actionUrl.startsWith("http", ignoreCase = true) || isAdOrTrackerUrl(actionUrl)) return false

        val params = LinkedHashMap<String, String>()
        candidateForm.select("input[name]").forEach { input ->
            val name = input.attr("name").trim()
            if (name.isNotBlank()) {
                params[name] = input.attr("value")
            }
        }
        val method = candidateForm.attr("method").trim().lowercase()
        val nextBody = runCatching {
            if (method == "get") {
                val query = params.entries.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }
                val targetUrl = if (query.isBlank()) actionUrl else {
                    if (actionUrl.contains("?")) "$actionUrl&$query" else "$actionUrl?$query"
                }
                fetcher.fetchHttp(targetUrl, useDesktopMode = useDesktopMode, referer = effectiveUrl)
            } else {
                fetcher.postForm(
                    url = actionUrl,
                    formParams = params,
                    useDesktopMode = useDesktopMode,
                    referer = effectiveUrl
                )
            }
        }.getOrNull().orEmpty()
        if (nextBody.isBlank()) return false

        val before = out.size
        val trimmedNext = nextBody.trimStart()
        if (trimmedNext.startsWith("{") || trimmedNext.startsWith("[")) {
            CloudDirectExtractionEngine(fetcher).parseStandardSourcesJson(
                rawBody = nextBody,
                refererUrl = actionUrl,
                originUrl = extractOrigin(actionUrl),
                label = labelPrefix
            ).forEach { s -> if (seen.add(s.url)) out.add(s) }
        }
        val nextDoc = Jsoup.parse(nextBody, actionUrl)
        extractKnownHostStreams(
            pageUrl = actionUrl,
            refererUrl = effectiveUrl,
            doc = nextDoc,
            rawHtml = nextBody,
            responseHeaders = emptyMap(),
            labelPrefix = labelPrefix,
            useDesktopMode = useDesktopMode,
            out = out,
            seen = seen
        )
        collectStaticMediaFromPage(nextDoc, nextBody, actionUrl, out, seen)
        extractUnpackedJsPayloads(nextBody).forEach { unpacked ->
            extractMediaUrlsFromText(unpacked, actionUrl, "$labelPrefix · Stream", out, seen, extractOrigin(actionUrl))
        }
        if (out.none { it.isDirectMedia }) {
            runCatching {
                CloudDirectExtractionEngine(fetcher).extractFromPagePayload(
                    pageUrl = actionUrl,
                    refererUrl = effectiveUrl,
                    rawHtml = nextBody,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    out = out,
                    seen = seen
                )
            }
        }
        if (out.size == before) {
            val nestedIframes = nextDoc.select("iframe[src], iframe[data-src]")
                .mapNotNull { el ->
                    el.absUrl("src").ifBlank { el.absUrl("data-src") }
                        .takeIf { it.startsWith("http") && it != actionUrl && !isAdOrTrackerUrl(it) && !isLikelyWebPageNotEmbed(it, rootPageUrl) }
                }
                .distinct()
            nestedIframes.take(3).forEach { nested ->
                unwrapEmbedRecursive(
                    embedUrl = nested,
                    refererUrl = actionUrl,
                    labelPrefix = labelPrefix,
                    useDesktopMode = useDesktopMode,
                    depth = depth + 1,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
            }
        }
        return out.size > before
    }

    private fun extractEmbedUrlsFromJsonText(jsonText: String, baseUrl: String): List<String> {
        val urls = linkedSetOf<String>()
        val parsed = runCatching { org.json.JSONTokener(jsonText).nextValue() }.getOrNull() ?: return emptyList()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    listOf("embed_url", "embedUrl", "iframe", "player", "url", "link", "redirect").forEach { key ->
                        val raw = node.optString(key).trim()
                        if (raw.isNotBlank()) {
                            val clean = cleanMediaUrl(raw, baseUrl)
                            if (clean.startsWith("http", true) && !isDirectVideoUrl(clean) && !isAdOrTrackerUrl(clean)) {
                                urls.add(clean)
                            }
                        }
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val child = node.opt(keys.next())
                        if (child is JSONObject || child is JSONArray) walk(child)
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
            }
        }
        walk(parsed)
        return urls.toList()
    }

    private suspend fun tryHostMirrorRotation(
        embedUrl: String,
        refererUrl: String,
        labelPrefix: String,
        useDesktopMode: Boolean,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>,
        rootPageUrl: String
    ) {
        val mirrorUrls = VideoHostMirrorResolver.buildMirrorUrls(embedUrl, maxMirrors = 2)
        if (mirrorUrls.isEmpty()) return
        for (mirrorUrl in mirrorUrls) {
            val before = out.size
            if (VidHideHostingService.isVidHideUrl(mirrorUrl)) {
                val mirrorOrigin = extractOrigin(mirrorUrl)
                val mirrorHtml = runCatching {
                    fetcher.fetchResponseInfo(
                        mirrorUrl,
                        mapOf(
                            "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                            "Referer" to mirrorOrigin.ifBlank { mirrorUrl }
                        )
                    )?.body.orEmpty()
                }.getOrDefault("")
                if (mirrorHtml.isNotBlank() && !isDeadEmbedPageHtml(mirrorHtml)) {
                    VidHideHostingService.parseVidHideStreamsFromHtml(
                        rawHtml = mirrorHtml,
                        pageUrl = mirrorUrl,
                        labelPrefix = "Mirror · $labelPrefix"
                    ).forEach { s ->
                        if (seen.add(s.url)) out.add(s)
                    }
                }
            } else {
                unwrapEmbedRecursive(
                    embedUrl = mirrorUrl,
                    refererUrl = refererUrl,
                    labelPrefix = "Mirror · $labelPrefix",
                    useDesktopMode = useDesktopMode,
                    depth = 1,
                    out = out,
                    seen = seen,
                    rootPageUrl = rootPageUrl
                )
            }
            if (out.size > before && out.drop(before).any { it.isDirectMedia }) {
                break
            }
        }
    }

    private suspend fun extractApiOnlyHosts(
        embedUrl: String,
        refererUrl: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val host = extractHost(embedUrl).lowercase()
        if (isFilemoonHost(host)) {
            extractFilemoonApi(embedUrl, labelPrefix, out, seen)
        }
        if (host.contains("loadx")) {
            extractLoadX(embedUrl, emptyMap(), labelPrefix, out, seen)
        }
    }

    /**
     * Exact replication of StreamFlix host extractors:
     * MixDrop, Ok.ru, Streamtape, Dood/Vide0, VOE (DecryptF7), StreamWish/VidHide,
     * LuluVdo, Goodstream, GxPlayer, Uqload (/dl), Vidoza, LoadX, Filemoon (Attest+PoW+AES-GCM).
     */
    private suspend fun extractKnownHostStreams(
        pageUrl: String,
        refererUrl: String,
        doc: Document,
        rawHtml: String,
        responseHeaders: Map<String, List<String>>,
        labelPrefix: String,
        useDesktopMode: Boolean,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val host = extractHost(pageUrl).lowercase()
        val origin = extractOrigin(pageUrl)

        // 1. MixDrop (wurl = "https://...")
        if (host.contains("mixdrop") || host.contains("mxdrop") || host.contains("m1xdrop") ||
            host.contains("mdy48tn") || host.contains("mdzsmut") || host.contains("mdfx9d") ||
            host.contains("mixdroop")
        ) {
            val candidates = listOf(rawHtml) + extractUnpackedJsPayloads(rawHtml)
            candidates.forEach { text ->
                MIXDROP_WURL_REGEX.find(text)?.groupValues?.get(1)?.let { src ->
                    val finalUrl = when {
                        src.startsWith("//") -> "https:$src"
                        src.startsWith("http") -> src
                        else -> "https://$src"
                    }
                    if (seen.add(finalUrl)) {
                        out.add(
                            ExtractedStream(
                                label = "MixDrop · $labelPrefix",
                                url = finalUrl,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
        }

        // 2. Ok.ru (div[data-options] -> flashvars.metadata -> HLS adaptive + videos array)
        if (host.contains("ok.ru") || host.contains("odnoklassniki")) {
            val dataOptions = doc.selectFirst("div[data-options]")?.attr("data-options")
                ?: OKRU_DATA_OPTIONS_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
                    ?.replace("&quot;", "\"")?.replace("&amp;", "&")
            if (!dataOptions.isNullOrBlank()) {
                runCatching {
                    val flashvars = JSONObject(dataOptions).getJSONObject("flashvars")
                    val metadata = flashvars.optJSONObject("metadata")
                        ?: flashvars.optString("metadata").takeIf { it.isNotBlank() }?.let { JSONObject(it) }
                        ?: return@runCatching
                    listOf("hlsMasterPlaylistUrl", "hlsManifestUrl", "ondemandHls").forEach { hlsKey ->
                        val hlsUrl = metadata.optString(hlsKey).replace("\\/", "/").trim()
                        if (hlsUrl.startsWith("http", true) && seen.add(hlsUrl)) {
                            out.add(
                                ExtractedStream(
                                    label = "Ok.ru HLS · $labelPrefix",
                                    url = hlsUrl,
                                    isDirectMedia = true,
                                    refererUrl = "https://ok.ru",
                                    originUrl = "https://ok.ru",
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }
                    val videosArr = metadata.optJSONArray("videos") ?: return@runCatching
                    val parsed = (0 until videosArr.length()).mapNotNull { i ->
                        val v = videosArr.optJSONObject(i) ?: return@mapNotNull null
                        val u = v.optString("url").replace("\\/", "/").trim()
                        val q = when (v.optString("name")) {
                            "ultra" -> "2160p"
                            "quad" -> "1440p"
                            "full" -> "1080p"
                            "hd" -> "720p"
                            "sd" -> "480p"
                            "low" -> "360p"
                            else -> v.optString("name")
                        }
                        if (u.startsWith("http")) q to u else null
                    }.reversed()
                    parsed.forEach { (q, u) ->
                        if (seen.add(u)) {
                            out.add(ExtractedStream("Ok.ru $q", u, true, "https://ok.ru", "https://ok.ru"))
                        }
                    }
                }
            }
        }

        // 3. Streamtape & mirrors (document.getElementById('botlink'|'norobotlink'|'robotlink').innerHTML = ...)
        if (isStreamtapeHost(host)) {
            var foundTape = false
            STREAMTAPE_BOTLINK_REGEX.find(rawHtml)?.let { match ->
                var paramStr = match.groupValues[2]
                SUBSTRING_OFFSET_REGEX.findAll(match.groupValues[3]).forEach { offMatch ->
                    val offset = offMatch.groupValues[1].toIntOrNull() ?: 0
                    if (offset in 0..paramStr.length) {
                        paramStr = paramStr.substring(offset)
                    }
                }
                val id = PARAM_ID_REGEX.find(paramStr)?.groupValues?.get(1)
                val exp = PARAM_EXPIRES_REGEX.find(paramStr)?.groupValues?.get(1)
                val ip = PARAM_IP_REGEX.find(paramStr)?.groupValues?.get(1)
                val tok = PARAM_TOKEN_REGEX.find(paramStr)?.groupValues?.get(1)
                if (id != null && exp != null && ip != null && tok != null) {
                    val getVideoUrl = "$origin/get_video?id=$id&expires=$exp&ip=$ip&token=$tok&stream=1"
                    val resolvedUrl = fetcher.resolveRedirectUrl(getVideoUrl, pageUrl) ?: getVideoUrl
                    if (seen.add(resolvedUrl)) {
                        foundTape = true
                        out.add(
                            ExtractedStream(
                                label = "Streamtape · $labelPrefix",
                                url = resolvedUrl,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
            if (!foundTape) {
                STREAMTAPE_BOTLINK_EXPR_REGEX.find(rawHtml)?.groupValues?.get(1)?.let { rhsExpr ->
                    val evalUrl = NativeJsSandbox.evalStringExpression(rhsExpr)?.let { cleanMediaUrl(it, pageUrl) }
                    if (!evalUrl.isNullOrBlank() && evalUrl.startsWith("http", true)) {
                        val withStream = if (evalUrl.contains("stream=1")) evalUrl else "$evalUrl&stream=1"
                        val resolvedUrl = fetcher.resolveRedirectUrl(withStream, pageUrl) ?: withStream
                        if (seen.add(resolvedUrl)) {
                            out.add(
                                ExtractedStream(
                                    label = "Streamtape JS · $labelPrefix",
                                    url = resolvedUrl,
                                    isDirectMedia = true,
                                    refererUrl = pageUrl,
                                    originUrl = origin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }
                }
            }
        }

        // 4. Dood / DoodLi / Vide0 / Ds2play / MyVidPlay (/pass_md5/...)
        if (host.contains("dood") || host.contains("vide0") || host.contains("ds2play") ||
            host.contains("d0000d") || host.contains("d000d") || host.contains("myvidplay") ||
            host.contains("do7go") || rawHtml.contains("/pass_md5/")
        ) {
            DOOD_PASS_MD5_REGEX.find(rawHtml)?.groupValues?.get(1)?.let { md5Path ->
                val md5Url = if (md5Path.startsWith("http", true)) md5Path else resolveRelative(pageUrl, md5Path)
                val token = md5Path.substringAfterLast("/")
                val body = runCatching {
                    fetcher.fetchWithHeaders(
                        md5Url,
                        mapOf("Referer" to pageUrl, "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
                    )
                }.getOrDefault("").trim()
                if (body.startsWith("http")) {
                    val rng = java.util.concurrent.ThreadLocalRandom.current()
                    val nonceChars = CharArray(10) { DOOD_NONCE_ALPHABET[rng.nextInt(DOOD_NONCE_ALPHABET.length)] }
                    val hash = String(nonceChars)
                    val finalUrl = "$body$hash?token=$token&expiry=${System.currentTimeMillis()}"
                    if (seen.add(finalUrl)) {
                        out.add(
                            ExtractedStream(
                                label = "DoodStream · $labelPrefix",
                                url = finalUrl,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
        }

        // 5. VOE (`DecryptHelper.decryptF7` + rotating domain follow up to 2 hops + unpacked + base64/inline HLS fallback)
        if (isVoeHost(host) || doc.selectFirst("script[type=application/json]") != null ||
            rawHtml.contains("prompt(\"Node\"", true) ||
            rawHtml.contains("wc0", true) ||
            rawHtml.contains("'hls'", true) || rawHtml.contains("\"hls\"", true)
        ) {
            extractVoe(pageUrl, doc, rawHtml, labelPrefix, out, seen)
        }

        // 6. GxPlayer (`var video = {"id":...,"uid":...,"md5":...,"status":...}`)
        if (host.contains("gxplayer") || rawHtml.contains("var video =")) {
            val scriptContent = doc.select("script").firstOrNull { it.html().contains("var video =") }?.html()
                ?: if (rawHtml.contains("var video =")) rawHtml else null
            if (scriptContent != null) {
                val id = GX_ID_REGEX.find(scriptContent)?.groupValues?.get(1).orEmpty()
                val uid = GX_UID_REGEX.find(scriptContent)?.groupValues?.get(1).orEmpty()
                val md5 = GX_MD5_REGEX.find(scriptContent)?.groupValues?.get(1).orEmpty()
                val status = GX_STATUS_REGEX.find(scriptContent)?.groupValues?.get(1).orEmpty()
                if (id.isNotBlank() && uid.isNotBlank() && md5.isNotBlank()) {
                    val videoUrl = "$origin/m3u8/$uid/$md5/master.txt?s=1&id=$id&cache=$status"
                    if (seen.add(videoUrl)) {
                        out.add(
                            ExtractedStream(
                                label = "GxPlayer · $labelPrefix",
                                url = videoUrl,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
        }

        // 7. Vidoza / Videzz (`<source src="...">`)
        if (host.contains("vidoza") || host.contains("videzz")) {
            doc.selectFirst("source[src]")?.absUrl("src")?.takeIf { it.startsWith("http") }?.let { src ->
                if (seen.add(src)) {
                    out.add(
                        ExtractedStream(
                            label = "Vidoza · $labelPrefix",
                            url = src,
                            isDirectMedia = true,
                            refererUrl = pageUrl,
                            originUrl = origin,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                }
            }
        }

        // 8. Goodstream (`jwplayer` + `sources` + `file: "..."`)
        if (host.contains("goodstream") || (rawHtml.contains("jwplayer") && rawHtml.contains("sources"))) {
            doc.select("script").forEach { script ->
                val data = script.data().ifBlank { script.html() }
                if (data.contains("jwplayer") && data.contains("sources") && data.contains("file")) {
                    JS_FILE_PROP_REGEX.find(data)?.groupValues?.get(1)?.let { src ->
                        val resolved = resolveRelative(pageUrl, src)
                        if (resolved.startsWith("http") && seen.add(resolved)) {
                            out.add(
                                ExtractedStream(
                                    label = "Goodstream · $labelPrefix",
                                    url = resolved,
                                    isDirectMedia = true,
                                    refererUrl = origin,
                                    originUrl = origin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }
                }
            }
        }

        // 9. LuluVdo / LuluStream / LuluVid (`eval(function(p,a,c,k,e,d)...)` or `sources:[{file:"..."}]`)
        if (host.contains("luluvdo") || host.contains("lulustream") || host.contains("luluvid") || host.contains("lulu.")) {
            val luluTexts = listOf(rawHtml) + extractUnpackedJsPayloads(rawHtml)
            luluTexts.forEach { text ->
                val src = SOURCES_FILE_REGEX.find(text)?.groupValues?.get(1)
                    ?: JS_FILE_PROP_REGEX.find(text)?.groupValues?.get(1)
                    ?: UQLOAD_SOURCES_REGEX.find(text)?.groupValues?.get(1)
                if (src != null) {
                    val resolved = cleanMediaUrl(src, pageUrl)
                    if (resolved.startsWith("http") &&
                        !isAdOrTrackerUrl(resolved) &&
                        !isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                        seen.add(resolved)
                    ) {
                        out.add(
                            ExtractedStream(
                                label = "LuluStream · $labelPrefix",
                                url = resolved,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
        }

        // 10. Uqload (`uqload.*` — direct /embed- or POST /dl fallback or sources:[...])
        if (host.contains("uqload")) {
            val uqloadTexts = listOf(rawHtml) + extractUnpackedJsPayloads(rawHtml)
            var foundUqload = false
            uqloadTexts.forEach { text ->
                (JS_FILE_PROP_REGEX.find(text)?.groupValues?.get(1)
                    ?: UQLOAD_SOURCES_REGEX.find(text)?.groupValues?.get(1))?.let { src ->
                    val resolved = resolveRelative(pageUrl, src)
                    if (resolved.startsWith("http") && seen.add(resolved)) {
                        foundUqload = true
                        out.add(
                            ExtractedStream(
                                label = "Uqload · $labelPrefix",
                                url = resolved,
                                isDirectMedia = true,
                                refererUrl = origin,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
            if (!foundUqload) {
                val cleanLink = pageUrl.substringBefore("?").substringBefore("#").trimEnd('/')
                // Formas reales: /e/CODE, /embed-CODE.html, /CODE, /download/CODE
                val lastSegment = cleanLink.substringAfterLast("/")
                    .substringBefore(".html").substringBefore(".htm")
                    .removePrefix("embed-").removePrefix("e-")
                val fileCode = if (cleanLink.contains("/e/")) {
                    cleanLink.substringAfter("/e/").substringBefore("/").substringBefore(".html")
                } else {
                    lastSegment
                }
                if (fileCode.isNotBlank()) {
                    // op=embed primero; si no devuelve fuente, op=download (espejos .vc/.to lo exigen a veces)
                    for (op in listOf("embed", "download")) {
                        if (foundUqload) break
                        val dlHtml = runCatching {
                            fetcher.postForm(
                                url = "$origin/dl",
                                formParams = mapOf(
                                    "op" to op,
                                    "file_code" to fileCode,
                                    "auto" to "1",
                                    "referer" to (refererUrl.ifBlank { "$origin/" })
                                ),
                                useDesktopMode = useDesktopMode,
                                referer = refererUrl.ifBlank { "$origin/" }
                            )
                        }.getOrDefault("")
                        (listOf(dlHtml) + extractUnpackedJsPayloads(dlHtml)).forEach { unpacked ->
                            (JS_FILE_PROP_REGEX.find(unpacked)?.groupValues?.get(1)
                                ?: UQLOAD_SOURCES_REGEX.find(unpacked)?.groupValues?.get(1))?.let { src ->
                                val resolved = resolveRelative(pageUrl, src)
                                if (resolved.startsWith("http") && seen.add(resolved)) {
                                    foundUqload = true
                                    out.add(
                                        ExtractedStream(
                                            label = "Uqload · $labelPrefix",
                                            url = resolved,
                                            isDirectMedia = true,
                                            refererUrl = origin,
                                            originUrl = origin,
                                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 11. LoadX (`fireplayer_player` Set-Cookie -> POST `/player/index.php?data=$videoId&do=getVideo`)
        if (host.contains("loadx")) {
            extractLoadX(pageUrl, responseHeaders, labelPrefix, out, seen)
        }

        // 12. Filemoon (`filemoon`, `bf0skv.org`, `byse*`, `moflix-stream.link`) — API Attestation + AES-GCM + packed fallback
        if (isFilemoonHost(host)) {
            extractFilemoonApi(pageUrl, labelPrefix, out, seen)
            extractUnpackedJsPayloads(rawHtml).forEach { unpacked ->
                extractMediaUrlsFromText(unpacked, pageUrl, "Filemoon · $labelPrefix", out, seen, origin)
            }
        }

        // 13. VidHide / StreamHide / FileLions / StreamWish / EarnVids / mirrors
        if (isVidHideOrWishHost(host) ||
            rawHtml.contains("var links", true) ||
            rawHtml.contains("hls4") ||
            rawHtml.contains("hls2")
        ) {
            val isVidHideFamily = VidHideHostingService.isVidHideUrl(pageUrl) ||
                host.contains("hide")
            val hideLabel = when {
                isVidHideFamily -> "VidHide Fast"
                host.contains("filelions") || host.contains("fviplions") -> "FileLions"
                else -> "StreamWish"
            }
            VidHideHostingService.parseVidHideStreamsFromHtml(
                rawHtml = rawHtml,
                pageUrl = pageUrl,
                labelPrefix = "$hideLabel · $labelPrefix"
            ).forEach { s ->
                if (seen.add(s.url)) out.add(s)
            }
        }

        // 14. VK Video (`vk.com/video_ext.php`, `vkvideo.ru`) -> `hls` / `url1080` / `url720` / `url480`
        if (host.contains("vk.com") || host.contains("vkvideo.ru")) {
            val normalizedHtml = unescapeMediaPayload(rawHtml)
            VK_STREAM_REGEX.findAll(normalizedHtml).forEach { match ->
                val qualityKey = match.groupValues[1].lowercase()
                val rawUrl = cleanMediaUrl(match.groupValues[2], pageUrl)
                if (rawUrl.startsWith("http", true) && !isAdOrTrackerUrl(rawUrl) && seen.add(rawUrl)) {
                    val tag = when {
                        qualityKey.contains("hls") -> "HLS"
                        qualityKey.startsWith("url") -> "${qualityKey.removePrefix("url")}p"
                        else -> qualityKey.uppercase()
                    }
                    out.add(
                        ExtractedStream(
                            label = "VK $tag · $labelPrefix",
                            url = rawUrl,
                            isDirectMedia = true,
                            refererUrl = pageUrl,
                            originUrl = origin,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                }
            }
        }

        // 15. SendVid (`sendvid.com`) -> `video_source` / `<source src>`
        if (host.contains("sendvid")) {
            val sendvidSrc = doc.selectFirst("source#video_source[src], source[src]")?.absUrl("src")
                ?.takeIf { it.startsWith("http", true) }
                ?: SENDVID_SOURCE_REGEX.find(rawHtml)?.groupValues?.get(1)?.let { cleanMediaUrl(it, pageUrl) }
            if (!sendvidSrc.isNullOrBlank() && sendvidSrc.startsWith("http", true) && seen.add(sendvidSrc)) {
                out.add(
                    ExtractedStream(
                        label = "SendVid · $labelPrefix",
                        url = sendvidSrc,
                        isDirectMedia = true,
                        refererUrl = pageUrl,
                        originUrl = origin,
                        userAgent = DefaultWebPageFetcher.DESKTOP_UA
                    )
                )
            }
        }

        // 16. YourUpload (`yourupload.com`) -> jwplayer file / og:video
        if (host.contains("yourupload")) {
            val yuSrc = JS_FILE_PROP_REGEX.find(rawHtml)?.groupValues?.get(1)
                ?.let { cleanMediaUrl(it, pageUrl) }
                ?.takeIf { it.startsWith("http", true) && !it.endsWith(".jpg", true) && !it.endsWith(".png", true) }
                ?: doc.selectFirst("meta[property='og:video'], meta[property='og:video:url']")?.attr("content")
                    ?.let { cleanMediaUrl(it, pageUrl) }
            if (!yuSrc.isNullOrBlank() && yuSrc.startsWith("http", true) && seen.add(yuSrc)) {
                out.add(
                    ExtractedStream(
                        label = "YourUpload · $labelPrefix",
                        url = yuSrc,
                        isDirectMedia = true,
                        refererUrl = pageUrl,
                        originUrl = origin,
                        userAgent = DefaultWebPageFetcher.DESKTOP_UA
                    )
                )
            }
        }

        // 17. Dailymotion (`dailymotion.com`, `dai.ly`) -> `/player/metadata/video/{id}` HLS JSON API
        if (host.contains("dailymotion") || host.contains("dai.ly")) {
            val dmId = DAILYMOTION_ID_REGEX.find(pageUrl)?.groupValues?.getOrNull(1)
            if (!dmId.isNullOrBlank()) {
                val metaJson = runCatching {
                    fetcher.fetchWithHeaders(
                        "https://www.dailymotion.com/player/metadata/video/$dmId",
                        mapOf(
                            "Referer" to pageUrl,
                            "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
                            "Accept" to "application/json"
                        )
                    )
                }.getOrNull().orEmpty()
                if (metaJson.isNotBlank()) {
                    runCatching {
                        val qualities = JSONObject(metaJson).optJSONObject("qualities")
                        val autoArr = qualities?.optJSONArray("auto")
                        if (autoArr != null) {
                            for (i in 0 until autoArr.length()) {
                                val u = autoArr.optJSONObject(i)?.optString("url")?.trim().orEmpty()
                                if (u.startsWith("http", true) && seen.add(u)) {
                                    out.add(
                                        ExtractedStream(
                                            label = "Dailymotion HLS · $labelPrefix",
                                            url = u,
                                            isDirectMedia = true,
                                            refererUrl = "https://www.dailymotion.com/",
                                            originUrl = "https://www.dailymotion.com",
                                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 18. TokyVideo (`tokyvideo.com`) -> `<source src>` or inline `videoUrl`
        if (host.contains("tokyvideo")) {
            val tokySrc = doc.selectFirst("video source[src], source[src]")?.absUrl("src")
                ?.takeIf { it.startsWith("http", true) }
                ?: TOKYVIDEO_URL_REGEX.find(unescapeMediaPayload(rawHtml))?.groupValues?.getOrNull(1)
                    ?.let { cleanMediaUrl(it, pageUrl) }
            if (!tokySrc.isNullOrBlank() && tokySrc.startsWith("http", true) && seen.add(tokySrc)) {
                out.add(
                    ExtractedStream(
                        label = "TokyVideo · $labelPrefix",
                        url = tokySrc,
                        isDirectMedia = true,
                        refererUrl = pageUrl,
                        originUrl = origin,
                        userAgent = DefaultWebPageFetcher.DESKTOP_UA
                    )
                )
            }
        }

        // 19. MP4Upload (`mp4upload.com`) -> `player.src("...")` or `<source src>`
        if (host.contains("mp4upload")) {
            val mp4Texts = listOf(rawHtml) + extractUnpackedJsPayloads(rawHtml)
            mp4Texts.forEach { text ->
                val found = MP4UPLOAD_SRC_REGEX.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
                    ?: doc.selectFirst("video source[src], source[src]")?.absUrl("src")
                val resolved = found?.let { cleanMediaUrl(it, pageUrl) }.orEmpty()
                if (resolved.startsWith("http", true) && !isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) && seen.add(resolved)) {
                    out.add(
                        ExtractedStream(
                            label = "MP4Upload · $labelPrefix",
                            url = resolved,
                            isDirectMedia = true,
                            refererUrl = pageUrl,
                            originUrl = origin,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                }
            }
        }

        // 20. Sibnet (`video.sibnet.ru`) -> `player.src([{src: "..."}])`
        if (host.contains("sibnet")) {
            SIBNET_SRC_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)?.let { relSrc ->
                val resolved = cleanMediaUrl(relSrc, pageUrl)
                if (resolved.startsWith("http", true) && seen.add(resolved)) {
                    out.add(
                        ExtractedStream(
                            label = "Sibnet · $labelPrefix",
                            url = resolved,
                            isDirectMedia = true,
                            refererUrl = pageUrl,
                            originUrl = origin,
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                }
            }
        }

        // 21. Extracción profunda (Vimeo / Google Drive / Telegram / YouTube / metas sociales)
        // Si la página actual ya es la del player (Vimeo) o una preview (Drive), se parsea
        // tal cual; si es la URL pública, se descarga UNA página más (player/preview) y se parsea.
        var deepHtml = rawHtml
        val vimeoId = DeepMediaContentExtractor.extractVimeoId(pageUrl)
        val driveId = DeepMediaContentExtractor.extractDriveFileId(pageUrl)
        if (vimeoId != null && !pageUrl.contains("player.vimeo.com")) {
            deepHtml = runCatching {
                fetcher.fetchWithHeaders(
                    "https://player.vimeo.com/video/$vimeoId",
                    mapOf("Referer" to pageUrl, "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
                )
            }.getOrDefault("").ifBlank { rawHtml }
        } else if (driveId != null && !pageUrl.contains("/uc?")) {
            deepHtml = runCatching {
                fetcher.fetchWithHeaders(
                    "https://drive.google.com/file/d/$driveId/view",
                    mapOf("User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
                )
            }.getOrDefault("").ifBlank { rawHtml }
        }
        DeepMediaContentExtractor.extractDeepStreams(deepHtml, pageUrl, labelPrefix).forEach { s ->
            if (seen.add(s.url)) out.add(s)
        }
    }

    private suspend fun extractVoe(
        pageUrl: String,
        doc: Document,
        rawHtml: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val origin = extractOrigin(pageUrl)

        suspend fun tryDecryptFromDoc(targetDoc: Document, targetHtml: String, targetOrigin: String, currentPageUrl: String): Boolean {
            var foundAny = false
            targetDoc.select("script[type=application/json]").forEach { script ->
                val rawData = script.data().trim()
                val candidates = buildList {
                    val trimmed = rawData.trim()
                    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                        runCatching {
                            val arr = JSONArray(trimmed)
                            for (i in 0 until arr.length()) {
                                arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                            }
                        }
                    }
                    add(trimmed.trim('"'))
                }
                candidates.forEach { encoded ->
                    decryptVoeF7(encoded)?.let { jsonObj ->
                        val rawMedia = jsonObj.optString("source")
                            .ifBlank { jsonObj.optString("hls") }
                            .ifBlank { jsonObj.optString("file") }
                            .ifBlank { jsonObj.optString("direct_access_url") }
                            .replace("\\/", "/")
                            .trim()
                        val m3u8 = if (isBase64Http(rawMedia)) decodeBase64String(rawMedia) else rawMedia
                        if (m3u8.startsWith("http", true) && !isAdOrTrackerUrl(m3u8) && seen.add(m3u8)) {
                            foundAny = true
                            out.add(
                                ExtractedStream(
                                    label = "VOE · $labelPrefix",
                                    url = m3u8,
                                    isDirectMedia = true,
                                    refererUrl = currentPageUrl,
                                    originUrl = targetOrigin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }
                }
                VOE_JSON_M3U8_REGEX.find(rawData)?.value?.let { m3u8 ->
                    val clean = m3u8.replace("\\/", "/")
                    if (!isAdOrTrackerUrl(clean) && seen.add(clean)) {
                        foundAny = true
                        out.add(
                            ExtractedStream(
                                label = "VOE · $labelPrefix",
                                url = clean,
                                isDirectMedia = true,
                                refererUrl = currentPageUrl,
                                originUrl = targetOrigin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
            if (!foundAny) {
                val searchTexts = listOf(targetHtml) + extractUnpackedJsPayloads(targetHtml)
                for (text in searchTexts) {
                    VOE_INLINE_HLS_KEY_REGEX.findAll(text).forEach { match ->
                        val rawVal = match.groupValues[1].trim()
                        val decoded = if (isBase64Http(rawVal)) decodeBase64String(rawVal) else rawVal
                        val clean = cleanMediaUrl(decoded, currentPageUrl)
                        if (clean.startsWith("http", true) &&
                            !isAdOrTrackerUrl(clean) &&
                            !isLikelyNonVideoAssetOrSegmentOrTrailer(clean) &&
                            seen.add(clean)
                        ) {
                            foundAny = true
                            out.add(
                                ExtractedStream(
                                    label = "VOE · $labelPrefix",
                                    url = clean,
                                    isDirectMedia = true,
                                    refererUrl = currentPageUrl,
                                    originUrl = targetOrigin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }
                }
            }
            if (!foundAny) {
                VOE_HTML_M3U8_REGEX.find(targetHtml)?.value?.let { m3u8 ->
                    val clean = m3u8.replace("\\/", "/")
                    if (!isAdOrTrackerUrl(clean) && seen.add(clean)) {
                        foundAny = true
                        out.add(
                            ExtractedStream(
                                label = "VOE · $labelPrefix",
                                url = clean,
                                isDirectMedia = true,
                                refererUrl = currentPageUrl,
                                originUrl = targetOrigin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }
            return foundAny
        }

        if (tryDecryptFromDoc(doc, rawHtml, origin, pageUrl)) return

        // VOE frequently emits minimal interstitial HTML redirecting across up to 2 rotating domains
        var currentHopUrl = pageUrl
        var currentHopHtml = rawHtml
        val visitedHops = hashSetOf(pageUrl)
        for (hop in 1..2) {
            val redirectUrl = findJsOrMetaRedirect(currentHopHtml)
                ?: VOE_FALLBACK_HTTPS_REGEX.findAll(currentHopHtml)
                    .map { it.value }
                    .firstOrNull { cand ->
                        val lc = cand.lowercase()
                        cand != currentHopUrl &&
                            !isAdOrTrackerUrl(cand) &&
                            !lc.contains("fonts.googleapis") &&
                            !lc.contains("fonts.gstatic") &&
                            !lc.contains("cloudflare.com") &&
                            !lc.contains("jsdelivr.net") &&
                            !lc.contains("unpkg.com") &&
                            !lc.contains("jquery.com") &&
                            !lc.endsWith(".js") &&
                            !lc.endsWith(".css") &&
                            !lc.endsWith(".png") &&
                            !lc.endsWith(".svg") &&
                            !lc.endsWith(".ico") &&
                            !lc.endsWith(".woff") &&
                            !lc.endsWith(".woff2") &&
                            !lc.endsWith(".ttf") &&
                            !lc.endsWith(".webp") &&
                            !lc.endsWith(".jpg") &&
                            !lc.endsWith(".jpeg")
                    }
            if (redirectUrl.isNullOrBlank() ||
                redirectUrl.endsWith(".js", true) ||
                redirectUrl.endsWith(".css", true) ||
                isAdOrTrackerUrl(redirectUrl)
            ) {
                break
            }
            val resolvedVoe = resolveRelative(currentHopUrl, redirectUrl)
            if (!visitedHops.add(resolvedVoe)) break
            val hopHtml = runCatching {
                fetcher.fetchWithHeaders(
                    resolvedVoe,
                    mapOf("Referer" to currentHopUrl, "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA)
                )
            }.getOrNull()
            if (hopHtml.isNullOrBlank()) break
            if (tryDecryptFromDoc(Jsoup.parse(hopHtml, resolvedVoe), hopHtml, extractOrigin(resolvedVoe), resolvedVoe)) {
                return
            }
            currentHopUrl = resolvedVoe
            currentHopHtml = hopHtml
        }
    }

    private suspend fun extractLoadX(
        pageUrl: String,
        existingHeaders: Map<String, List<String>>,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val origin = extractOrigin(pageUrl).ifBlank { "https://loadx.ws" }
        val videoId = pageUrl.substringBefore("?").trimEnd('/').substringAfterLast("/")
        if (videoId.isBlank()) return

        val headersToInspect = existingHeaders.ifEmpty {
            fetcher.fetchResponseInfo(
                pageUrl,
                mapOf("User-Agent" to FIREFOX_UA)
            )?.headers.orEmpty()
        }

        val fireCookie = headersToInspect.entries
            .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
            ?.value
            ?.firstNotNullOfOrNull { raw ->
                raw.split(";").firstOrNull { it.trim().startsWith("fireplayer_player=") }?.trim()
            } ?: return

        val response = runCatching {
            fetcher.postJson(
                url = "$origin/player/index.php?data=$videoId&do=getVideo",
                jsonBody = "",
                headers = mapOf(
                    "User-Agent" to FIREFOX_UA,
                    "Referer" to origin,
                    "Origin" to origin,
                    "Cookie" to fireCookie,
                    "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8"
                )
            )
        }.getOrNull().orEmpty()

        val videoUrl = runCatching { JSONObject(response).optString("videoSource") }.getOrNull().orEmpty()
        if (videoUrl.startsWith("http", true) && seen.add(videoUrl)) {
            out.add(
                ExtractedStream(
                    label = "LoadX · $labelPrefix",
                    url = videoUrl,
                    isDirectMedia = true,
                    refererUrl = origin,
                    originUrl = origin,
                    userAgent = FIREFOX_UA
                )
            )
        }
    }

    private suspend fun extractFilemoonApi(
        link: String,
        labelPrefix: String,
        out: MutableList<ExtractedStream>,
        seen: HashSet<String>
    ) {
        val matcher = FILEMOON_LINK_REGEX.find(link) ?: return
        val linkType = matcher.groupValues[1]
        val videoId = matcher.groupValues[2]
        val currentDomain = extractOrigin(link).takeIf { it.isNotBlank() } ?: return
        val apiPrefix = if (linkType == "e") "embed/" else ""
        val ua = DefaultWebPageFetcher.DESKTOP_UA

        val headersInitial = mapOf(
            "Referer" to link,
            "Origin" to currentDomain,
            "User-Agent" to ua,
            "Accept" to "application/json, text/plain, */*"
        )

        runCatching {
            val detailsJson = JSONObject(
                fetcher.fetchWithHeaders("$currentDomain/api/videos/$videoId/${apiPrefix}details", headersInitial)
            )
            val embedFrameUrl = detailsJson.optString("embed_frame_url").takeIf { it.startsWith("http") }
                ?: return@runCatching
            val playbackDomain = extractOrigin(embedFrameUrl).ifBlank { currentDomain }

            val captchaRequired = runCatching {
                JSONObject(
                    fetcher.fetchWithHeaders("$currentDomain/api/videos/$videoId/${apiPrefix}settings", headersInitial)
                ).optBoolean("captcha_required", false)
            }.getOrDefault(false)

            val challengeJson = JSONObject(
                fetcher.postJson(
                    url = "$playbackDomain/api/videos/access/challenge",
                    jsonBody = "{}",
                    headers = mapOf(
                        "Referer" to embedFrameUrl,
                        "Origin" to playbackDomain,
                        "User-Agent" to ua
                    )
                )
            )
            val challengeId = challengeJson.optString("challenge_id").takeIf { it.isNotBlank() } ?: return@runCatching
            val nonce = challengeJson.optString("nonce").takeIf { it.isNotBlank() } ?: return@runCatching

            var viewerId = UUID.randomUUID().toString().replace("-", "")
            var deviceId = UUID.randomUUID().toString().replace("-", "")
            val attestData = generateFilemoonAttestation(nonce)

            val attestBody = JSONObject().apply {
                put("viewer_id", viewerId)
                put("device_id", deviceId)
                put("challenge_id", challengeId)
                put("nonce", nonce)
                put("signature", attestData.first)
                put("public_key", attestData.second)
                put("client", JSONObject().apply {
                    put("user_agent", ua)
                    put("architecture", "x86")
                    put("bitness", "64")
                    put("platform", "Windows")
                    put("platform_version", "10.0.0")
                    put("pixel_ratio", 1.0)
                    put("screen_width", 1920)
                    put("screen_height", 1080)
                    put("languages", JSONArray().put("en-US"))
                })
                put("storage", JSONObject().apply {
                    put("cookie", viewerId)
                    put("local_storage", viewerId)
                    put("indexed_db", "$viewerId:$deviceId")
                    put("cache_storage", "$viewerId:$deviceId")
                })
                put("attributes", JSONObject().put("entropy", "high"))
            }

            val attestResp = JSONObject(
                fetcher.postJson(
                    url = "$playbackDomain/api/videos/access/attest",
                    jsonBody = attestBody.toString(),
                    headers = mapOf(
                        "Referer" to embedFrameUrl,
                        "Origin" to playbackDomain,
                        "User-Agent" to ua
                    )
                )
            )
            val token = attestResp.optString("token").takeIf { it.isNotBlank() } ?: return@runCatching
            viewerId = attestResp.optString("viewer_id").ifBlank { viewerId }
            deviceId = attestResp.optString("device_id").ifBlank { deviceId }
            val confidence = attestResp.optDouble("confidence", 0.9)

            val fingerprintJson = JSONObject().apply {
                put("token", token)
                put("viewer_id", viewerId)
                put("device_id", deviceId)
                put("confidence", confidence)
            }

            val playbackHeaders = mutableMapOf(
                "Referer" to embedFrameUrl,
                "Origin" to playbackDomain,
                "X-Embed-Parent" to link,
                "User-Agent" to ua
            )

            if (captchaRequired) {
                val capResp = JSONObject(
                    fetcher.postJson(
                        url = "$playbackDomain/api/videos/$videoId/embed/captcha",
                        jsonBody = JSONObject().put("fingerprint", fingerprintJson).toString(),
                        headers = playbackHeaders
                    )
                )
                val powNonce = capResp.optString("pow_nonce")
                val powDifficulty = capResp.optInt("pow_difficulty", 16)
                val powToken = capResp.optString("pow_token")
                if (powNonce.isNotBlank() && powToken.isNotBlank()) {
                    val solution = solveFilemoonPow(powNonce, powDifficulty)
                    val verifyResp = JSONObject(
                        fetcher.postJson(
                            url = "$playbackDomain/api/videos/$videoId/embed/captcha/verify",
                            jsonBody = JSONObject().apply {
                                put("pow_token", powToken)
                                put("solution", solution)
                                put("fingerprint", fingerprintJson)
                            }.toString(),
                            headers = playbackHeaders
                        )
                    )
                    verifyResp.optString("token").takeIf { it.isNotBlank() }?.let { capTok ->
                        playbackHeaders["X-Captcha-Token"] = capTok
                    }
                }
            }

            val playbackResp = JSONObject(
                fetcher.postJson(
                    url = "$playbackDomain/api/videos/$videoId/embed/playback",
                    jsonBody = JSONObject().put("fingerprint", fingerprintJson).toString(),
                    headers = playbackHeaders
                )
            )
            val playbackObj = playbackResp.optJSONObject("playback") ?: return@runCatching
            val decryptedJson = decryptFilemoonPlayback(playbackObj) ?: return@runCatching
            val sources = JSONObject(decryptedJson).optJSONArray("sources") ?: return@runCatching
            for (i in 0 until sources.length()) {
                val url = sources.optJSONObject(i)?.optString("url").orEmpty()
                if (url.startsWith("http", true) && seen.add(url)) {
                    out.add(
                        ExtractedStream(
                            label = "Filemoon · $labelPrefix",
                            url = url,
                            isDirectMedia = true,
                            refererUrl = embedFrameUrl,
                            originUrl = playbackDomain,
                            userAgent = ua
                        )
                    )
                }
            }
        }
    }

    private suspend fun resolveDooPlayAjaxServers(
        doc: Document,
        pageUrl: String,
        useDesktopMode: Boolean
    ): List<String> = coroutineScope {
        val origin = extractOrigin(pageUrl)
        if (origin.isBlank()) return@coroutineScope emptyList()
        val serverEls = doc.select("[data-post][data-nume][data-type]").take(6)
        if (serverEls.isEmpty()) return@coroutineScope emptyList()

        val ajaxUrl = "$origin/wp-admin/admin-ajax.php"
        serverEls.map { el ->
            async {
                val postId = el.attr("data-post").trim()
                val nume = el.attr("data-nume").trim()
                val type = el.attr("data-type").trim()
                if (postId.isBlank() || nume.isBlank() || nume.equals("trailer", ignoreCase = true)) {
                    return@async null
                }

                fun parseEmbedResponse(body: String): String? {
                    if (body.isBlank()) return null
                    val embedUrl = runCatching {
                        JSONObject(body).optString("embed_url")
                    }.getOrDefault("").ifBlank {
                        Jsoup.parse(body, pageUrl).selectFirst("iframe")?.absUrl("src").orEmpty()
                    }
                    return embedUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                }

                val body = runCatching {
                    fetcher.postForm(
                        url = ajaxUrl,
                        formParams = mapOf(
                            "action" to "doo_player_ajax",
                            "post" to postId,
                            "nume" to nume,
                            "type" to type
                        ),
                        useDesktopMode = useDesktopMode,
                        referer = pageUrl
                    )
                }.getOrDefault("")

                parseEmbedResponse(body) ?: runCatching {
                    val restBody = fetcher.fetchHttpFast(
                        url = "$origin/wp-json/dooplayer/v2/$postId/$type/$nume",
                        useDesktopMode = useDesktopMode,
                        referer = pageUrl,
                        allowWebViewFallback = false
                    )
                    parseEmbedResponse(restBody)
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    // --- Crypto & Decoding Helpers (exact StreamFlix ports) ---

    private fun solveSha256PoW(challenge: String, difficulty: Int, salt: String): ByteArray {
        val prefix = "0".repeat(difficulty)
        var nonce = 0
        val md = MessageDigest.getInstance("SHA-256")
        while (nonce < 5_000_000) {
            val hashBytes = md.digest((challenge + nonce).toByteArray(Charsets.UTF_8))
            val hex = hashBytes.joinToString("") { "%02x".format(it) }
            if (hex.startsWith(prefix)) {
                return md.digest((challenge + nonce + salt).toByteArray(Charsets.UTF_8))
            }
            nonce++
        }
        return md.digest((challenge + salt).toByteArray(Charsets.UTF_8))
    }

    private fun decryptAesCbc(encrypted: String, aesKey: ByteArray): String? {
        return runCatching {
            val decoded = Base64.decode(encrypted, Base64.DEFAULT)
            if (decoded.size <= 16) return null
            val iv = decoded.copyOfRange(0, 16)
            val cipherText = decoded.copyOfRange(16, decoded.size)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun decodeJwtLinkPayload(jwt: String): String? {
        return runCatching {
            val parts = jwt.split(".")
            if (parts.size < 2) return null
            val payloadJson = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
            JSONObject(payloadJson).optString("link").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * Exact replication of StreamFlix `DecryptHelper.decryptF7` used by VOE extractors.
     */
    private fun decryptVoeF7(encodedInput: String): JSONObject? {
        if (encodedInput.isBlank()) return null
        return runCatching {
            val rot = encodedInput.map { c ->
                when (c) {
                    in 'A'..'Z' -> ((c - 'A' + 13) % 26 + 'A'.code).toChar()
                    in 'a'..'z' -> ((c - 'a' + 13) % 26 + 'a'.code).toChar()
                    else -> c
                }
            }.joinToString("")
            val replaced = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&").fold(rot) { acc, pat ->
                acc.replace(pat, "_")
            }.replace("_", "")
            val step1 = String(Base64.decode(replaced, Base64.DEFAULT), Charsets.UTF_8)
            val shifted = step1.map { (it.code - 3).toChar() }.joinToString("").reversed()
            val finalJson = String(Base64.decode(shifted, Base64.DEFAULT), Charsets.UTF_8)
            JSONObject(finalJson)
        }.getOrNull()
    }

    private fun generateFilemoonAttestation(nonce: String): Pair<String, JSONObject> {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val pub = kp.public as ECPublicKey
        fun BigIntBytes(bi: java.math.BigInteger): ByteArray {
            val raw = bi.toByteArray()
            return if (raw.isNotEmpty() && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        }
        val flags = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        val x = Base64.encodeToString(BigIntBytes(pub.w.affineX), flags)
        val y = Base64.encodeToString(BigIntBytes(pub.w.affineY), flags)

        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(kp.private)
        sig.update(nonce.toByteArray())
        val der = sig.sign()
        // Convert ASN.1 DER signature to 64-byte raw R||S
        var offset = 2
        val rLen = der[offset + 1].toInt() and 0xFF
        val rRaw = der.copyOfRange(offset + 2, offset + 2 + rLen)
        val r = if (rRaw.isNotEmpty() && rRaw[0] == 0.toByte()) rRaw.copyOfRange(1, rRaw.size) else rRaw
        offset += 2 + rLen
        val sLen = der[offset + 1].toInt() and 0xFF
        val sRaw = der.copyOfRange(offset + 2, offset + 2 + sLen)
        val s = if (sRaw.isNotEmpty() && sRaw[0] == 0.toByte()) sRaw.copyOfRange(1, sRaw.size) else sRaw
        val rawSig = ByteArray(64)
        System.arraycopy(r, 0, rawSig, (32 - r.size).coerceAtLeast(0), minOf(r.size, 32))
        System.arraycopy(s, 0, rawSig, (64 - s.size).coerceAtLeast(32), minOf(s.size, 32))

        val encodedSig = Base64.encodeToString(rawSig, flags)
        val jwk = JSONObject().apply {
            put("crv", "P-256")
            put("ext", true)
            put("key_ops", JSONArray().put("verify"))
            put("kty", "EC")
            put("x", x)
            put("y", y)
        }
        return encodedSig to jwk
    }

    private fun solveFilemoonPow(nonce: String, difficulty: Int): String {
        if (difficulty <= 0) return "0"
        fun rotl(v: Int, bits: Int): Int = (v shl bits) or (v ushr (32 - bits))
        fun ye(t: IntArray) {
            t[0] = t[0] + t[1]; t[3] = rotl(t[3] xor t[0], 16)
            t[2] = t[2] + t[3]; t[1] = rotl(t[1] xor t[2], 12)
            t[0] = t[0] + t[1]; t[3] = rotl(t[3] xor t[0], 8)
            t[2] = t[2] + t[3]; t[1] = rotl(t[1] xor t[2], 7)
        }
        fun gr(t: ByteArray): IntArray {
            val be = 64; val dr = 8; val lt = 63; val lr = 6; val hr = 11
            val e = intArrayOf(1779033703, -1150833019, 1013904242, -1521486534)
            for (b in t) {
                e[0] = e[0] + (b.toInt() and 0xFF)
                e[0] = rotl(e[0], 7)
                ye(e)
            }
            repeat(8) { ye(e) }
            val r = IntArray(be)
            for (i in 0 until be) {
                ye(e); r[i] = e[0] xor e[2]
            }
            repeat(dr) {
                for (s in 0 until be) {
                    val a = r[s] and lt
                    var c = rotl(r[s] + r[a], 13)
                    c = c xor (r[(s + 1) and lt] * lr)
                    r[s] = c; e[0] = e[0] xor c; ye(e)
                }
            }
            val n = IntArray(8)
            val o = be / 8
            for (i in 0 until 8) {
                ye(e)
                var s = e[0]
                val a = i * o
                for (c in 0 until o) {
                    val d = r[a + c]
                    s = rotl(s + d, 5) xor (d * hr)
                }
                n[i] = s xor e[2]
            }
            return n
        }
        fun wr(t: IntArray): Int {
            var e = 0
            for (n in t) {
                if (n == 0) { e += 32; continue }
                return e + Integer.numberOfLeadingZeros(n)
            }
            return e
        }
        val prefix = "$nonce:"
        var s = 0
        while (true) {
            if (wr(gr((prefix + s).toByteArray(Charsets.ISO_8859_1))) >= difficulty) return s.toString()
            s++
        }
    }

    private fun decryptFilemoonPlayback(data: JSONObject): String? {
        return runCatching {
            val flags = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            val iv = Base64.decode(data.getString("iv"), flags)
            val payload = Base64.decode(data.getString("payload"), flags)
            val keyParts = data.getJSONArray("key_parts")
            val version = data.optString("version").toIntOrNull()
            val (p1, p2) = if (version != null && version in 1..20 && keyParts.length() >= 30) {
                val idx1 = version - 1
                val idx2 = (31 - version) - 1
                Base64.decode(keyParts.getString(idx1), flags) to Base64.decode(keyParts.getString(idx2), flags)
            } else if (keyParts.length() >= 2) {
                Base64.decode(keyParts.getString(0), flags) to Base64.decode(keyParts.getString(1), flags)
            } else {
                return null
            }
            val key = ByteArray(p1.size + p2.size)
            System.arraycopy(p1, 0, key, 0, p1.size)
            System.arraycopy(p2, 0, key, p1.size, p2.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            String(cipher.doFinal(payload), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun extractJsArrayLiteral(script: String, varName: String): String? =
        extractJsBalancedLiteral(script, varName, '[', ']')

    private fun extractJsObjectLiteral(script: String, varName: String): String? =
        extractJsBalancedLiteral(script, varName, '{', '}')

    private fun extractJsBalancedLiteral(
        script: String,
        varName: String,
        openChar: Char,
        closeChar: Char
    ): String? {
        val startIdx = script.indexOf(varName)
        if (startIdx == -1) return null
        val bracketStart = script.indexOf(openChar, startIdx)
        if (bracketStart == -1) return null
        var depth = 0
        var inString = false
        var stringChar = '"'
        var escaped = false
        for (i in bracketStart until script.length) {
            val c = script[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"' || c == '\'') {
                if (!inString) {
                    inString = true
                    stringChar = c
                } else if (c == stringChar) {
                    inString = false
                }
            } else if (!inString) {
                if (c == openChar) depth++
                else if (c == closeChar) {
                    depth--
                    if (depth == 0) return script.substring(bracketStart, i + 1)
                }
            }
        }
        return null
    }

    // extractUnpackedJsPayloads moved to Companion so VidHideHostingService shares the exact unpacker.

    private fun findJsOrMetaRedirect(text: String): String? {
        val normalized = text.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&")
        val direct = REDIRECT_PATTERNS
            .asSequence()
            .mapNotNull { it.find(normalized)?.groupValues?.getOrNull(1)?.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("javascript:", true) }
        if (direct != null) return direct
        val atobEncoded = ATOB_REDIRECT_REGEX.find(normalized)?.groupValues?.getOrNull(1)?.trim()
        if (!atobEncoded.isNullOrBlank()) {
            val decoded = decodeBase64String(atobEncoded).trim()
            if (decoded.startsWith("http", true)) return decoded
        }
        return null
    }

    private fun normalizeHostEmbedUrl(url: String): String {
        val lower = url.lowercase()
        return if (lower.contains("mixdrop") || lower.contains("mxdrop") || lower.contains("m1xdrop")) {
            url.replace("/emb/", "/e/").replace("/f/", "/e/")
        } else {
            url
        }
    }

    private fun unwrapQueryUrlParam(url: String): String {
        val idx = url.indexOf("?url=", ignoreCase = true)
        if (idx == -1) return url
        val encoded = url.substring(idx + 5).substringBefore("&")
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault("")
        return if (decoded.startsWith("http", true)) decoded else url
    }

    private fun normalizeCandidateUrl(raw: String, pageUrl: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank() ||
            trimmed.startsWith("#") ||
            trimmed.startsWith("javascript:", ignoreCase = true) ||
            trimmed.startsWith("data:", ignoreCase = true)
        ) {
            return ""
        }
        return when {
            trimmed.startsWith("http", true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> resolveRelative(pageUrl, trimmed)
            isBase64Http(trimmed) -> decodeBase64String(trimmed)
            else -> resolveRelative(pageUrl, trimmed)
        }
    }

    private fun isBase64Http(value: String): Boolean {
        return value.startsWith("aHR0c") && value.length >= 16
    }

    // decodeBase64String moved to Companion.

    private fun isVoeHost(host: String): Boolean {
        val lc = host.lowercase()
        return lc.contains("voe") ||
            listOf(
                "jilliandescribecompany", "mikaylaarealike", "christopheruntilpoint",
                "walterprettytheir", "crystaltreatmenteast", "lauradaydo",
                "lancewhosedifficult", "dianaavoidthey", "jefferycontrolmodel",
                "charlestoughrace", "richardquestionbuilding", "jessicayeahcatch",
                "juliewomanwish", "rebeccapracticeloss", "johnbeyondnation", "jamesbornmain",
                "audinext", "robertordercharacter", "maxfinishseveral", "alejandrocentury",
                "kathleenmemberhistory", "jonathansociology", "donaldlineelse",
                "chuckle-tube", "loriwithinask", "stevenimaginelittle",
                "kellywhatcould", "edwardarriveoften", "heather", "sarah"
            ).any { lc.contains(it) }
    }

    private fun isFilemoonHost(host: String): Boolean {
        val lc = host.lowercase()
        return lc.contains("filemoon") ||
            lc.contains("bf0skv") ||
            lc.contains("byse") ||
            lc.contains("moonplayer") ||
            lc.contains("kerapoxy") ||
            lc.contains("moflix-stream.link")
    }

    private fun isVidHideOrWishHost(host: String): Boolean {
        val lc = host.lowercase()
        return listOf(
            "vidhide", "streamhide", "guccihide", "ahvsh", "odvidhide",
            "filelions", "fviplions",
            "streamwish", "wishfast", "flaswish", "wishonly", "playerwish", "strwish", "embedwish",
            "cdnwish", "awish", "dwish", "mwish", "obeywish", "sfastwish", "hlswish",
            "dhtpre", "peytone", "ryderjet", "smoothpre", "movearnpre", "earnvids", "callistanise",
            "minochinos", "fdews", "dintezuvio", "bingezove", "mivalyo", "lylxan",
            "hglink", "haxloppd", "dumbalag", "kravaxxa", "davioad", "taylorplayer",
            "dingtezuni", "dinisglows"
        ).any { lc.contains(it) }
    }

    private fun isStreamtapeHost(host: String): Boolean {
        val lc = host.lowercase()
        return lc.contains("streamtape") ||
            lc.contains("streamta.") ||
            lc.contains("strcloud") ||
            lc.contains("strtape") ||
            lc.contains("stapadblockuser") ||
            lc.contains("shavetape") ||
            lc.contains("adblockeronstape") ||
            lc.contains("tapewithadblock") ||
            lc.contains("watchadsontape")
    }

    companion object {
        private const val FIREFOX_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10.15; rv:139.0) Gecko/20100101 Firefox/139.0"

        private val HLS_VARIANT_REGEX = Regex(
            """(?:["']?hls(\d*)["']?|["']?file["']?)\s*[:=]\s*["']((?:https?://|/)[^"']+(?:\.m3u8|master\.txt|index-v1[^"']*\.txt|/hls\d*/|/m3u8/|urlset)[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val DIRECT_MEDIA_REGEX = Regex(
            """https?://[^\s"'<>\\]+?\.(?:m3u8|mp4|webm|mpd|mov|mkv)(?:\?[^\s"'<>\\]*)?""",
            RegexOption.IGNORE_CASE
        )
        private val JS_PLAYER_KEY_REGEX = Regex(
            """(?:["']?(?:file|src|source|sources|hls|hlsUrl|hls_url|mp4Url|mp4_url|videoUrl|video_url|videoSrc|video_src|fileUrl|file_url|streamUrl|stream_url|playbackUrl|playback_url|manifestUrl|dashUrl|stream|manifest)["']?\s*[:=]\s*["'])(https?://[^"']+|//[^"']+|/[^"']+\.(?:m3u8|mp4|mpd|webm|mkv)[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val HLS_LOAD_SOURCE_REGEX = Regex(
            """(?:hls|player|dp|art|jwplayer\(\))?\s*\.\s*(?:loadSource|src|source)\s*\(\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val REDIRECT_PATTERNS = listOf(
            Regex("""(?is)window\.location(?:\.href)?\.replace\(\s*['"]([^'"]+)['"]\s*\)"""),
            Regex("""(?is)window\.location(?:\.href)?\s*=\s*['"]([^'"]+)['"]"""),
            Regex("""(?is)location\.replace\(\s*['"]([^'"]+)['"]\s*\)"""),
            Regex("""(?is)location\.href\s*=\s*['"]([^'"]+)['"]"""),
            Regex("""(?is)<meta[^>]+http-equiv=["']refresh["'][^>]+content=["'][^"']*url=([^"'>]+)["']""")
        )
        private val ATOB_REDIRECT_REGEX = Regex("""(?is)(?:window\.)?location(?:\.href)?\s*=\s*atob\(\s*['"]([A-Za-z0-9+/=]+)['"]\s*\)""")

        private const val DOOD_NONCE_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val SLUG_EPISODE_REGEX = Regex("""\d+x\d+$""")
        private val POW_CHALLENGE_REGEX = Regex("""const\s+POW_CHALLENGE\s*=\s*['"]([^'"]+)['"]\s*;""")
        private val POW_DIFFICULTY_REGEX = Regex("""const\s+POW_DIFFICULTY\s*=\s*(\d+)\s*;""")
        private val POW_SALT_REGEX = Regex("""const\s+POW_SALT\s*=\s*['"]([^'"]+)['"]\s*;""")
        private val DATA_LINK_REGEX = Regex("""dataLink\s*=\s*(\[[\s\S]+?\])\s*;""")
        private val PLAYER_VAST_REGEX = Regex("""go_to_playerVast\(\s*['"]([^'"]+)['"]""")
        private val GENERIC_ONCLICK_PLAYER_REGEX = Regex(
            """(?:go_to_player|load_player|cargar|openEmbed|setPlayer|changeServer|playVideo|selectServer)\(\s*['"]([^'"]+)['"]""",
            RegexOption.IGNORE_CASE
        )
        private val JK_VIDEO_ARRAY_IFRAME_REGEX = Regex(
            """video\[\d+\]\s*=\s*['"][^'"]*<iframe[^>]+src=['"]([^'"]+)['"]""",
            RegexOption.IGNORE_CASE
        )
        private val LD_JSON_URL_REGEX = Regex("\"(?:contentUrl|embedUrl)\"\\s*:\\s*\"(https?://[^\"]+)\"")
        private val IFRAME_SRC_REGEX = Regex(
            """<iframe[^>]+(?:src|data-src|data-lazy-src)=["']((?:https?:)?//[^"']+|/[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val MIXDROP_WURL_REGEX = Regex("""wurl\s*=\s*["']([^"']+)["']""")
        private val STREAMTAPE_BOTLINK_REGEX = Regex(
            """document\.getElementById\(['"](?:norobotlink|robotlink|botlink)['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(['"]([^'"]+)['"]\)((?:\.substring\(\d+\))+)"""
        )
        private val STREAMTAPE_BOTLINK_EXPR_REGEX = Regex(
            """document\.getElementById\(['"](?:norobotlink|robotlink|botlink)['"]\)\.innerHTML\s*=\s*([^\n;]+)"""
        )
        private val OBFUSCATED_SCRIPT_BLOCK_REGEX = Regex("""(?is)<script[^>]*>([\s\S]{30,36000}?)</script>""")
        private val SUBSTRING_OFFSET_REGEX = Regex("""\.substring\((\d+)\)""")
        private val PARAM_ID_REGEX = Regex("""id=([^&]+)""")
        private val PARAM_EXPIRES_REGEX = Regex("""expires=([^&]+)""")
        private val PARAM_IP_REGEX = Regex("""ip=([^&]+)""")
        private val PARAM_TOKEN_REGEX = Regex("""token=([^&]+)""")
        private val DOOD_PASS_MD5_REGEX = Regex("""['"`]((?:https?://[^'"`]+)?/pass_md5/[^'"`]+)['"`]""")
        private val GX_ID_REGEX = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"")
        private val GX_UID_REGEX = Regex("\"uid\"\\s*:\\s*\"([^\"]+)\"")
        private val GX_MD5_REGEX = Regex("\"md5\"\\s*:\\s*\"([^\"]+)\"")
        private val GX_STATUS_REGEX = Regex("\"status\"\\s*:\\s*\"([^\"]+)\"")
        private val JS_FILE_PROP_REGEX = Regex("""file\s*:\s*["']([^"']+)["']""")
        private val UQLOAD_SOURCES_REGEX = Regex("""sources\s*:\s*\[\s*["']([^"']+)["']""")
        private val SOURCES_FILE_REGEX = Regex("""sources\s*:\s*\[\s*\{\s*file\s*:\s*["']([^"']+)["']""")
        private val VOE_JSON_M3U8_REGEX = Regex("""https?://[^\s"'\\]+\.m3u8[^\s"'\\]*""")
        private val VOE_HTML_M3U8_REGEX = Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""")
        private val VOE_INLINE_HLS_KEY_REGEX = Regex("""['"](?:hls|file)['"]\s*:\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
        private val VOE_FALLBACK_HTTPS_REGEX = Regex("""https://([a-zA-Z0-9.-]+)/[a-zA-Z0-9_/=?&-]*""")
        private val FILEMOON_LINK_REGEX = Regex("""/(e|d)/([a-zA-Z0-9]+)""")
        private val BASE64_HTTP_REGEX = Regex("""aHR0c[A-Za-z0-9+/=]{12,}""")
        private val VK_STREAM_REGEX = Regex(
            """["']?(hls_ondemand|hls|url1080|url720|url480|url360)["']?\s*[:=]\s*["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val SENDVID_SOURCE_REGEX = Regex(
            """var\s+video_source\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val OKRU_DATA_OPTIONS_REGEX = Regex(
            """data-options=["'](\{[^"']+\}|[^"']*flashvars[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val DAILYMOTION_ID_REGEX = Regex(
            """(?:dailymotion\.com/(?:embed/)?video/|dai\.ly/)([a-zA-Z0-9]+)""",
            RegexOption.IGNORE_CASE
        )
        private val TOKYVIDEO_URL_REGEX = Regex(
            """["']?(?:videoUrl|video_url|contentUrl)["']?\s*[:=]\s*["'](https?://[^"']+\.(?:mp4|m3u8)[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val MP4UPLOAD_SRC_REGEX = Regex(
            """player\.src\(\s*["']([^"']+\.mp4[^"']*)["']|src\s*:\s*["'](https?://[^"']+\.mp4[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val SIBNET_SRC_REGEX = Regex(
            """player\.src\(\s*\[\s*\{\s*src\s*:\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )

        private val ESCAPE_SEQ_REGEX = Regex(
            """\\{1,2}(/|\\|x[0-9a-fA-F]{2}|u[0-9a-fA-F]{4})"""
        )

        fun decodeBase64String(encoded: String): String {
            return runCatching {
                String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault("")
        }

        fun extractUnpackedJsPayloads(html: String): List<String> {
            val out = mutableListOf<String>()
            BASE64_HTTP_REGEX.findAll(html).forEach { match ->
                val decoded = decodeBase64String(match.value)
                if (decoded.startsWith("http")) out.add(decoded)
            }
            val jsUnpacked = JsUnpacker(html).unpackAll()
            out.addAll(jsUnpacked)
            // If obfuscated JS scripts aren't yet decoded by regex unpacker, execute cleanly in Rhino JS sandbox
            if (jsUnpacked.isEmpty() &&
                (html.contains("eval(", true) || html.contains("fromCharCode", true) || html.contains("atob(", true))
            ) {
                val scripts = OBFUSCATED_SCRIPT_BLOCK_REGEX.findAll(html)
                    .map { it.groupValues[1] }
                    .filter { it.contains("eval(", true) || it.contains("fromCharCode", true) || it.contains("atob(", true) }
                    .take(4)
                    .toList()
                val targets = scripts.ifEmpty {
                    if (html.length <= 40_000 && !html.contains("<html", true)) listOf(html) else emptyList()
                }
                targets.forEach { scriptCode ->
                    out.addAll(NativeJsSandbox.extractFromObfuscatedScript(scriptCode))
                }
            }
            return out.distinct()
        }

        fun unescapeMediaPayload(raw: String): String {
            if (!raw.contains('\\') && !raw.contains("&amp;", ignoreCase = true)) return raw
            return ESCAPE_SEQ_REGEX.replace(raw) { match ->
                val token = match.groupValues[1]
                when {
                    token == "/" -> "/"
                    token == "\\" -> "\\"
                    token.startsWith("x", ignoreCase = true) -> {
                        val code = token.substring(1).toIntOrNull(16)
                        if (code != null && code in 0x20..0x7E) code.toChar().toString() else match.value
                    }
                    token.startsWith("u", ignoreCase = true) -> {
                        val code = token.substring(1).toIntOrNull(16)
                        if (code != null && code in 0x20..0x7E) code.toChar().toString() else match.value
                    }
                    else -> match.value
                }
            }.replace("&amp;", "&", ignoreCase = true)
        }

        /**
         * Sanitizes and cleans extracted media stream URLs to prevent playback failures from
         * malformed query strings, escaped slashes or surrounding script syntax.
         */
        fun cleanMediaUrl(raw: String, baseUrl: String = ""): String {
            if (raw.isBlank()) return ""
            var url = raw.trim().trim('\'', '"', '`', '<', '>', '{', '}', '[', ']', ';', ',')
            url = unescapeMediaPayload(url)
            if (url.startsWith("//")) {
                url = "https:$url"
            } else if (url.startsWith("/") && baseUrl.isNotBlank()) {
                url = resolveRelative(baseUrl, url)
            }
            listOf("url=", "file=", "source=").forEach { key ->
                val lowerUrl = url.lowercase()
                val idx = lowerUrl.indexOf("?$key").let { if (it >= 0) it else lowerUrl.indexOf("&$key") }
                if (idx >= 0) {
                    val subUrl = url.substring(idx + 1 + key.length).substringBefore("&")
                    val decoded = runCatching { URLDecoder.decode(subUrl, "UTF-8") }.getOrNull()
                    if (decoded != null && decoded.startsWith("http", ignoreCase = true)) {
                        url = decoded
                    }
                }
            }
            return url.trim()
        }

        /**
         * Rejects individual HLS/DASH media segments (.ts, .m4s, .aac), subtitle tracks (.vtt, .srt),
         * encryption keys (.key), static assets (.js, .css, .webp, .jpg), and short preview/trailer clips.
         */
        fun isLikelyNonVideoAssetOrSegmentOrTrailer(url: String): Boolean {
            val lower = url.trim().lowercase()
            if (lower.isBlank() ||
                lower.startsWith("blob:") ||
                lower.startsWith("data:") ||
                lower.startsWith("javascript:") ||
                lower.contains("\${") ||
                lower.contains("{{") ||
                lower.contains("}}")
            ) {
                return true
            }
            val path = lower.substringBefore("?").substringBefore("#")
            val blockedExtensions = listOf(
                ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".svg", ".ico",
                ".webp", ".avif", ".woff", ".woff2", ".ttf", ".otf",
                ".vtt", ".srt", ".ass", ".ssa", ".sub", ".dfxp", ".ttml",
                ".ts", ".m4s", ".cmfv", ".cmfa", ".aac", ".m4a", ".mp3", ".ogg", ".opus",
                ".key", ".json", ".xml", ".txt"
            )
            val isMasterTxt = lower.contains("master.txt") ||
                (path.endsWith(".txt") && (
                    lower.contains("/m3u8/") ||
                        lower.contains("/hls") ||
                        lower.contains("index-v1") ||
                        lower.contains("urlset") ||
                        lower.contains("playlist") ||
                        lower.contains("manifest") ||
                        lower.contains("chunklist") ||
                        lower.contains("m3u8")
                    ))
            if (!isMasterTxt && blockedExtensions.any { path.endsWith(it) }) {
                return true
            }
            val trailerMarkers = listOf(
                "/trailer/", "/trailers/", "/trailer.", "trailer.mp4", "trailer.m3u8",
                "-trailer.", "_trailer.", "teaser.", "/teaser/",
                "/preview/", "/preview.", "preview.mp4", "preview.m3u8",
                "bumper", "preroll", "pre-roll", "midroll", "mid-roll", "postroll",
                "/vast/", "vast.", "/vpaid/", "/adbreak/", "/advert/", "/ads/", "video_ad", "videoad",
                "/intro.mp4", "/bg.mp4", "background.mp4", "hero.mp4", "banner.mp4",
                "/shorts/", "/clip/", "/clips/", "/promo/", "promo.mp4",
                "/sample.", "/samples/", "sample.mp4", "sample.m3u8",
                "test_video", "test-video", "video_prueba", "video-prueba",
                "/prueba/", "prueba.mp4", "prueba.m3u8", "test.mp4", "test.m3u8",
                "dummy.mp4", "placeholder.mp4"
            )
            if (trailerMarkers.any { lower.contains(it) }) {
                return true
            }
            return false
        }

        /**
         * Scores extracted stream candidates so Master HLS manifests beat individual quality variants,
         * DASH manifests, MP4 files, and generic page/embed URLs.
         */
        fun isDeadEmbedPageHtml(html: String): Boolean {
            if (html.isBlank()) return false
            val lower = html.lowercase()
            if (lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains("jwplayer") || lower.contains("<video")) {
                return false
            }
            val deadMarkers = listOf(
                "file was deleted",
                "file has been deleted",
                "this file is no longer available",
                "video has been removed",
                "video was deleted",
                "video not found",
                "file not found",
                "este archivo fue eliminado",
                "el video fue eliminado",
                "archivo eliminado",
                "error 404",
                "page not found",
                "copyright infringement",
                "removed due to dmca"
            )
            return bodyHasSmallSize(html) && deadMarkers.any { lower.contains(it) }
        }

        private fun bodyHasSmallSize(html: String): Boolean = html.length < 28_000

        fun streamPriorityScore(url: String, isDirectMedia: Boolean = true, isVerified: Boolean = false): Int {
            val lower = url.lowercase()
            val path = lower.substringBefore("?").substringBefore("#")
            var score = if (isDirectMedia) 100 else 10
            if (isVerified) score += 25
            if (isLikelyNonVideoAssetOrSegmentOrTrailer(url)) return -500

            when {
                path.endsWith(".m3u8") || lower.contains(".m3u8") -> {
                    score += 80
                    if (lower.contains("master") || lower.contains("index") || lower.contains("playlist")) {
                        score += 25
                    }
                    if (lower.contains("chunklist")) {
                        score -= 10
                    }
                }
                lower.contains("/m3u8/") || lower.contains("master.txt") -> score += 75
                path.endsWith(".mpd") || lower.contains(".mpd") -> score += 68
                path.endsWith(".mp4") || lower.contains(".mp4") -> score += 55
                path.endsWith(".mkv") || path.endsWith(".webm") || path.endsWith(".mov") -> score += 45
                lower.contains("/hls/") || lower.contains("/dash/") -> score += 40
                lower.contains("videoplayback") || lower.contains("get_video") -> score += 35
            }

            // v1.3.0 Calidad primero: resolución y audio pesan MUCHO más que
            // antes (4K sumaba +8). Un 1080p con audio 5.1 debe ganarle a un
            // 720p mudo de un host rápido; una copia CAM pierde contra todo.
            when {
                lower.contains("2160") || lower.contains("4k") || lower.contains("uhd") -> score += 60
                lower.contains("1080") || lower.contains("fhd") -> score += 42
                lower.contains("720") || lower.contains("hd") && !lower.contains("hdcam") -> score += 18
                lower.contains("480") -> score += 2
                lower.contains("360") -> score -= 15
            }
            // Audio: las URLs de torrents/debrid suelen anunciar la mezcla.
            when {
                lower.contains("atmos") || lower.contains("eac3") || lower.contains("ec-3") -> score += 16
                lower.contains("ddp5") || lower.contains("dd+5") || lower.contains("dts") -> score += 14
                lower.contains("5.1") || lower.contains("6ch") || lower.contains("7.1") -> score += 12
                lower.contains("ac3") || lower.contains("dd5") || lower.contains("truehd") -> score += 10
                lower.contains("aac") || lower.contains("mp3") -> score += 4
            }
            // HDR / Dolby Vision si la URL lo anuncia.
            if (lower.contains("dolbyvision") || lower.contains("dolby-vision") || lower.contains("/dv/")) score += 12
            else if (lower.contains("hdr10") || lower.contains("hdr")) score += 8
            // Bitrate anunciado (tokens tipo 8000k, 12000kbps, 25mbps).
            val bitrateKbps = Regex("(\\d{4,5})k(?:bps)?").find(lower)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("(\\d{1,2})mbps").find(lower)?.groupValues?.get(1)?.toIntOrNull()?.times(1000)
            if (bitrateKbps != null) score += when {
                bitrateKbps >= 15_000 -> 18
                bitrateKbps >= 8_000 -> 12
                bitrateKbps >= 4_000 -> 7
                bitrateKbps >= 1_500 -> 3
                else -> -6
            }
            // Origen de grabación en sala / baja fidelidad: penalizar fuerte.
            if (lower.contains("hdcam") || lower.contains("hdts") || lower.contains("camrip") ||
                lower.contains("telecine") || lower.contains("telesync") || lower.contains("screener")) {
                score -= 90
            }
            if (isDirectMedia && (lower.contains("/hls4/") || lower.contains("/hls2/") || VidHideHostingService.isVidHideUrl(url))) {
                score += 15
            }
            return score
        }

        /**
         * Prioritizes reliable, fast-resolving video hosts before racing so unknown ad-wrapped
         * iframes never consume the top 12 resolution slots ahead of VidHide/VOE/Filemoon/Ok.ru/etc.
         */
        /**
         * Etiqueta legible de calidad inferida de URL+label (ej. "1080p ·
         * 5.1 · HDR"). Sirve para mostrar qué calidad se está eligiendo por
         * defecto y para tests del ranking. Nunca lanza.
         */
        fun streamQualityLabel(url: String, label: String = ""): String {
            val combined = "${url.lowercase()} ${label.lowercase()}"
            val res = when {
                combined.contains("2160") || combined.contains("4k") || combined.contains("uhd") -> "4K"
                combined.contains("1080") || combined.contains("fhd") -> "1080p"
                combined.contains("720") -> "720p"
                combined.contains("480") -> "480p"
                combined.contains("360") -> "360p"
                else -> "Auto"
            }
            val audio = when {
                combined.contains("atmos") || combined.contains("eac3") -> "Atmos/EAC3"
                combined.contains("5.1") || combined.contains("dts") || combined.contains("ddp") -> "5.1"
                combined.contains("ac3") -> "AC3"
                combined.contains("aac") -> "AAC"
                else -> null
            }
            val hdr = when {
                combined.contains("dolbyvision") || combined.contains("dolby-vision") -> "Dolby Vision"
                combined.contains("hdr") -> "HDR"
                else -> null
            }
            return listOfNotNull(res, audio, hdr).joinToString(" · ")
        }

        fun serverCandidatePriorityScore(label: String, embedUrl: String): Int {
            if (isDirectVideoUrl(embedUrl)) return 1000 + HostHealthTracker.healthScoreBonus(embedUrl)
            val combined = "${label.lowercase()} ${embedUrl.lowercase()}"
            val baseScore = when {
                combined.contains("vidhide") || combined.contains("streamhide") || combined.contains("odvidhide") || combined.contains("guccihide") -> 92
                combined.contains("filemoon") || combined.contains("bf0skv") || combined.contains("byse") -> 88
                combined.contains("voe") -> 85
                combined.contains("lulu") -> 82
                combined.contains("ok.ru") || combined.contains("okru") -> 80
                combined.contains("streamwish") || combined.contains("wish") || combined.contains("filelions") -> 78
                combined.contains("mixdrop") || combined.contains("mxdrop") -> 74
                combined.contains("streamtape") || combined.contains("strtape") || combined.contains("strcloud") -> 70
                combined.contains("goodstream") || combined.contains("gxplayer") -> 68
                combined.contains("dood") || combined.contains("vide0") || combined.contains("ds2play") -> 65
                combined.contains("uqload") || combined.contains("vidoza") || combined.contains("loadx") -> 60
                combined.contains("embed69") || combined.contains("xupalace") -> 76
                combined.contains("dailymotion") || combined.contains("tokyvideo") -> 72
                combined.contains("vimeo") || combined.contains("drive.google") ||
                    combined.contains("usercontent.google") || combined.contains("telegram") -> 74
                combined.contains("youtube") -> 45
                combined.contains("vk.com") || combined.contains("vkvideo") || combined.contains("sendvid") ||
                    combined.contains("yourupload") || combined.contains("mp4upload") || combined.contains("sibnet") -> 56
                else -> 20
            }
            return baseScore + HostHealthTracker.healthScoreBonus(embedUrl)
        }

        fun rankAndDeduplicateStreams(streams: List<ExtractedStream>): List<ExtractedStream> {
            val unique = LinkedHashMap<String, ExtractedStream>()
            streams.forEach { s ->
                val clean = cleanMediaUrl(s.url, s.refererUrl)
                if (clean.startsWith("http", true) && !isLikelyNonVideoAssetOrSegmentOrTrailer(clean)) {
                    val normalized = s.copy(url = clean)
                    val existing = unique[clean]
                    if (existing == null || (!existing.isDirectMedia && normalized.isDirectMedia)) {
                        val mergedSubs = ((existing?.subtitleTracks.orEmpty()) + normalized.subtitleTracks).distinctBy { it.url }
                        unique[clean] = normalized.copy(
                            isVerified = (existing?.isVerified == true) || normalized.isVerified,
                            subtitleTracks = mergedSubs
                        )
                    } else {
                        val mergedSubs = (existing.subtitleTracks + normalized.subtitleTracks).distinctBy { it.url }
                        unique[clean] = existing.copy(
                            isVerified = existing.isVerified || normalized.isVerified,
                            subtitleTracks = mergedSubs
                        )
                    }
                }
            }
            return unique.values.sortedByDescending {
                streamPriorityScore(it.url, it.isDirectMedia, it.isVerified) +
                    com.streamnext.app.player.NativeMediaIntegrityGuard.languagePriorityBonus(it)
            }
        }

        /**
         * Prevents detail/catalog HTML pages from ever entering playable streams and redirecting
         * the player back to the website.
         */
        fun isLikelyWebPageNotEmbed(candidateUrl: String, detailPageUrl: String): Boolean {
            val sanitizedCand = MediaUrlSanitizer.sanitizeMediaUrl(candidateUrl)
            val sanitizedDetail = MediaUrlSanitizer.sanitizeMediaUrl(detailPageUrl)
            if (isDirectVideoUrl(sanitizedCand)) return false
            if (UniversalImdbStreamProvider.isUniversalEmbedHost(sanitizedCand)) return false
            val cleanCand = sanitizedCand.trim().trimEnd('/').lowercase()
            val cleanDetail = sanitizedDetail.trim().trimEnd('/').lowercase()
            if (cleanCand.isBlank() || (cleanDetail.isNotBlank() && cleanCand == cleanDetail)) {
                return true
            }
            val candHost = MediaUrlSanitizer.extractHostSafely(sanitizedCand).removePrefix("www.")
            val detailHost = MediaUrlSanitizer.extractHostSafely(sanitizedDetail).removePrefix("www.")
            val candUri = runCatching { URI(sanitizedCand) }.getOrNull()
            if (candHost.isNotBlank() && candHost == detailHost) {
                val path = candUri?.path.orEmpty().lowercase()
                val query = candUri?.rawQuery.orEmpty().lowercase()
                val hasPlayerQueryParam = query.isNotBlank() && listOf(
                    "trembed=", "trid=", "trtype=", "player=", "server=",
                    "embed=", "mirror=", "play=", "option=", "v=", "stream=",
                    "opt=", "op=", "srv=", "sv=", "source=", "src=", "video=",
                    "file=", "link=", "tab=", "lang=", "watch=", "mid=", "pid="
                ).any { query.contains(it) }
                if (hasPlayerQueryParam) {
                    return false
                }
                if (path.isBlank() || path == "/") return true
                val genuinePlayerMarkers = listOf(
                    "/player", "/reproductor", "player.php", "um2.php", "jkplayer",
                    "/cserver", "/embed", "/stream", "load.php", "/wp-api/v1/player",
                    "/api/player", "/ir/", "/go/", "/out/", "/r/", "/link/", "/goto",
                    "/v/", "/e/", "/f/", "/d/", "/play/", "/mirror/", "/redirect/",
                    "/watch/", "/video/", "/iframe", "/servidor", "/server/", "/opcion",
                    "/repro/", "/embed-", "/player-", "/ver-online", "/p/", "/s/",
                    "embed.php", "play.php", "link.php", "out.php", "goto.php",
                    "r.php", "repro.php", "video.php", "watch.php", "stream.php",
                    "iframe.php", "get_video", "get_player"
                )
                if (genuinePlayerMarkers.any { path.contains(it) }) {
                    return false
                }
                val detailPathMarkers = listOf(
                    "/pelicula/", "/peliculas/", "/movie/", "/movies/",
                    "/serie/", "/series/", "/tvshow/",
                    "/episodio/", "/episode/", "/ver/",
                    "/anime/", "/animes/", "/genero/", "/genre/",
                    "/buscar", "/search", "/directorio", "/tag/", "/category/"
                )
                if (detailPathMarkers.any { path.contains(it) }) return true
            }
            return false
        }

        fun isDirectVideoUrl(url: String): Boolean {
            if (!url.startsWith("http", ignoreCase = true)) return false
            if (isLikelyNonVideoAssetOrSegmentOrTrailer(url)) return false
            val lower = url.lowercase()
            val path = lower.substringBefore("?").substringBefore("#")
            if (path.endsWith(".html") || path.endsWith(".htm")) {
                return false
            }
            if (path.endsWith(".mp4") ||
                path.endsWith(".m3u8") ||
                path.endsWith(".webm") ||
                path.endsWith(".mkv") ||
                path.endsWith(".mpd") ||
                path.endsWith(".mov") ||
                path.endsWith(".ogv") ||
                path.endsWith(".flv")
            ) {
                return true
            }
            // Recognize tokenized HLS playlists, DASH manifests and direct video CDNs
            val isHlsTxtManifest = path.endsWith(".txt") &&
                (lower.contains("master.txt") || lower.contains("/m3u8/") || lower.contains("/hls") || lower.contains("index-v1") || lower.contains("urlset"))
            return isHlsTxtManifest ||
                lower.contains(".m3u8") ||
                lower.contains(".mpd") ||
                lower.contains("/hls/") ||
                lower.contains("/hls2/") ||
                lower.contains("/hls4/") ||
                lower.contains("urlset") ||
                lower.contains("/dash/") ||
                lower.contains("/manifest.mpd") ||
                lower.contains("/manifest.m3u8") ||
                lower.contains("/playlist.m3u8") ||
                lower.contains("/chunklist") ||
                lower.contains("master.txt") ||
                lower.contains("videoplayback") ||
                lower.contains("mime=video") ||
                lower.contains("get_video") ||
                lower.contains("stream.php") ||
                (lower.contains("/stream/") && (lower.contains("token=") || lower.contains("expires=") || lower.contains("/hls"))) ||
                // Manifiestos sin extensión servidos por CDN/player moderno (firmados):
                // /playlist?..., /master?..., ?format=m3u8|hls|mpd|dash, /manifest/...
                (lower.contains("format=m3u8") || lower.contains("format=hls") ||
                    lower.contains("format=mpd") || lower.contains("format=dash") ||
                    lower.contains("type=m3u8") || lower.contains("type=application/x-mpegurl")) ||
                ((path.endsWith("/playlist") || path.endsWith("/master") || path.endsWith("/manifest") ||
                    path.contains("/playlist/") || path.contains("/manifest/")) &&
                    (lower.contains("token=") || lower.contains("expires=") || lower.contains("sig=") ||
                        lower.contains("auth=") || lower.contains("hdnts=")))
        }

        /**
         * Field-aware direct CDN recognizer: allows extensionless signed/tokenized CDN media URLs
         * ONLY when explicitly referenced in a player media field (e.g., `file:`, `hls:`, `<video src>`),
         * never polluting generic page/embed URL heuristics.
         */
        fun isLikelyCdnOrDirectStreamUrl(url: String, fromExplicitPlayerField: Boolean = false): Boolean {
            if (isDirectVideoUrl(url)) return true
            if (!fromExplicitPlayerField) return false
            if (!url.startsWith("http", ignoreCase = true)) return false
            if (isAdOrTrackerUrl(url) || isLikelyNonVideoAssetOrSegmentOrTrailer(url)) return false
            val lower = url.lowercase()
            val path = lower.substringBefore("?").substringBefore("#")
            if (path.endsWith(".html") || path.endsWith(".htm") || path.endsWith(".asp") || path.endsWith(".aspx")) {
                return false
            }
            if (path.endsWith(".php") && !lower.contains("stream.php") && !lower.contains("get_video")) {
                return false
            }
            if (VideoHostMirrorResolver.isKnownVideoEmbedHost(url) || UniversalImdbStreamProvider.isUniversalEmbedHost(url)) {
                return false
            }
            val cdnMarkers = listOf(
                "token=", "expire", "sig=", "md5=", "hash=", "key=", "mime=video", "playback",
                "format=m3u8", "format=hls", "format=mpd", "/playlist", "/manifest", "/master.",
                "/cdn", "/vod", "/video", "/stream", "/file", "/media", "/download",
                "archive.org/download", "pixeldrain.com/api/file", "usercontent.google.com", "dropbox.com"
            )
            return cdnMarkers.any { lower.contains(it) }
        }

        /**
         * Checks whether a web URL intercepted by browser or network sniffer is a playable video stream.
         */
        fun isLikelyStreamUrl(url: String): Boolean {
            if (!url.startsWith("http", ignoreCase = true)) return false
            if (isAdOrTrackerUrl(url)) return false
            if (isLikelyNonVideoAssetOrSegmentOrTrailer(url)) return false
            return isDirectVideoUrl(url)
        }

        fun inferMimeType(url: String, label: String = ""): String? {
            val lower = url.lowercase()
            val pathOnly = lower.substringBefore("?").substringBefore("#")
            val labelLower = label.lowercase()
            val isHlsTxtManifest = pathOnly.endsWith(".txt") &&
                (lower.contains("master.txt") || lower.contains("/m3u8/") || lower.contains("/hls") || lower.contains("index-v1") || lower.contains("urlset"))
            return when {
                // 1. Explicit manifest/container extensions ALWAYS win over generic heuristics
                isHlsTxtManifest ||
                    pathOnly.endsWith(".m3u8") ||
                    lower.contains(".m3u8") -> "application/x-mpegURL"
                pathOnly.endsWith(".mpd") ||
                    lower.contains(".mpd") -> "application/dash+xml"
                pathOnly.endsWith(".mp4") ||
                    lower.contains(".mp4") -> "video/mp4"
                pathOnly.endsWith(".webm") || lower.contains(".webm") -> "video/webm"
                pathOnly.endsWith(".mkv") || lower.contains(".mkv") -> "video/x-matroska"
                pathOnly.endsWith(".mov") || lower.contains(".mov") -> "video/quicktime"
                // 2. Path/label heuristics for tokenized URLs without file extensions
                lower.contains("/m3u8/") ||
                    lower.contains("/hls/") ||
                    lower.contains("/hls2/") ||
                    lower.contains("/hls4/") ||
                    lower.contains("urlset") ||
                    lower.contains("master.txt") ||
                    lower.contains("playlist.txt") ||
                    lower.contains("chunklist") ||
                    labelLower.startsWith("hls") ||
                    labelLower.contains("gxplayer") -> "application/x-mpegURL"
                lower.contains("/dash/") ||
                    labelLower.contains("dash") ||
                    lower.contains("format=mpd") || lower.contains("format=dash") -> "application/dash+xml"
                lower.contains("format=m3u8") || lower.contains("format=hls") ||
                    lower.contains("type=m3u8") ||
                    pathOnly.endsWith("/playlist") || pathOnly.endsWith("/master") -> "application/x-mpegURL"
                labelLower.contains("hls") ||
                    labelLower.contains("m3u8") -> "application/x-mpegURL"
                lower.contains("videoplayback") ||
                    lower.contains("get_video") ||
                    lower.contains("mime=video") -> "video/mp4"
                else -> null
            }
        }

        fun isAdOrTrackerUrl(url: String): Boolean {
            return AdBlockerRules.isBlockedUrl(url)
        }

        fun streamLabelForUrl(url: String, fallback: String): String {
            val lower = url.lowercase()
            return when {
                lower.contains(".m3u8") || lower.contains("/m3u8/") || lower.contains("/hls2/") ||
                    lower.contains("/hls4/") || lower.contains("urlset") || lower.contains("master.txt") -> "HLS · $fallback"
                lower.contains(".mp4") -> "MP4 · $fallback"
                lower.contains(".webm") -> "WebM · $fallback"
                lower.contains(".mpd") -> "DASH · $fallback"
                else -> fallback
            }
        }

        private val NON_FEATURE_PREFIX_MARKERS = listOf(
            "trailer", "teaser", "preview", "preroll", "pre_roll", "pre-roll",
            "bumper", "adurl", "ad_url", "vast", "thumbvideo", "hovervideo", "promo"
        )
        private val EXCLUDED_DOM_MARKERS = listOf(
            "sidebar", "related", "relacionad", "similar", "similares",
            "recommend", "recomendad", "trending", "latest-ep", "latest_ep",
            "recent-ep", "ultimos", "comments", "comment-section", "disqus",
            "trailer", "teaser", "recaptcha", "turnstile"
        )
        private val EXCLUDED_JSON_SUBTREES = setOf(
            "related", "relatedmovies", "relatedseries", "relatedshows", "relatedanimes",
            "recommendations", "recommended", "similar", "similarmovies", "morelikethis",
            "trending", "popular", "latest", "latestepisodes", "recent", "recentepisodes",
            "trailer", "trailers", "teaser", "teasers", "cast", "actors", "crew",
            "genres", "comments", "sidebar", "haspart", "relatedlink"
        )
        private val VIDEO_EMBED_JSON_KEYS = setOf(
            "embedurl", "embed_url", "embed", "player", "playerurl", "player_url",
            "video", "videourl", "video_url", "stream", "streamurl", "stream_url",
            "hls", "hlsurl", "mp4", "mp4url", "cyberlocker", "file", "manifesturl"
        )
        private val VIDEO_CONTAINER_JSON_KEYS = setOf(
            "videos", "embeds", "servers", "players", "streams", "sources",
            "latino", "spanish", "subtitulado", "english", "castellano"
        )
        private val STRIP_NON_CONTENT_HTML_REGEX = Regex(
            """(?is)<(?:aside|footer|nav)\b[^>]*>.*?</(?:aside|footer|nav)>"""
        )
        private val STRIP_STRUCTURED_JSON_SCRIPT_REGEX = Regex(
            """(?is)<script\b[^>]*(?:id\s*=\s*["']__NEXT_DATA__["']|type\s*=\s*["']application/ld\+json["'])[^>]*>.*?</script>"""
        )
        private val STRIP_RELATED_SECTION_REGEX = Regex(
            """(?is)<section\b[^>]*\b(?:sidebar|related|related-movies|related-series|relacionados|similar|recommended|recomendados|trending|comments)\b[^>]*>.*?</section>"""
        )

        private fun hasNonFeatureKeyPrefix(prefixLower: String): Boolean {
            return NON_FEATURE_PREFIX_MARKERS.any { prefixLower.contains(it) }
        }

        private fun stripNonContentHtmlSections(rawHtml: String): String {
            var cleaned = rawHtml
            if (cleaned.contains("<aside", true) || cleaned.contains("<footer", true) || cleaned.contains("<nav", true)) {
                cleaned = STRIP_NON_CONTENT_HTML_REGEX.replace(cleaned, " ")
            }
            if (cleaned.contains("__NEXT_DATA__", true) || cleaned.contains("ld+json", true)) {
                cleaned = STRIP_STRUCTURED_JSON_SCRIPT_REGEX.replace(cleaned, " ")
            }
            if (cleaned.contains("<section", true)) {
                cleaned = STRIP_RELATED_SECTION_REGEX.replace(cleaned, " ")
            }
            return cleaned
        }

        private fun isExcludedDomContext(el: org.jsoup.nodes.Element): Boolean {
            val elTag = el.tagName().lowercase()
            if (elTag in listOf("aside", "footer", "nav")) return true
            val ownDesc = "${el.id()} ${el.className()} ${el.attr("title")} ${el.attr("aria-label")}".lowercase()
            if (EXCLUDED_DOM_MARKERS.any { ownDesc.contains(it) }) return true
            return el.parents().any { parent ->
                val pTag = parent.tagName().lowercase()
                if (pTag in listOf("aside", "footer", "nav")) return@any true
                val pDesc = "${parent.id()} ${parent.className()}".lowercase()
                EXCLUDED_DOM_MARKERS.any { pDesc.contains(it) }
            }
        }

        private fun isNonFeatureEmbedUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains("youtube.com/embed") ||
                lower.contains("youtube-nocookie.com/embed") ||
                lower.contains("youtu.be/") ||
                lower.contains("recaptcha") ||
                lower.contains("hcaptcha") ||
                lower.contains("challenges.cloudflare.com") ||
                lower.contains("disqus.com") ||
                lower.contains("facebook.com/plugins") ||
                lower.contains("platform.twitter.com") ||
                lower.contains("themoviedb.org") ||
                lower.contains("image.tmdb.org") ||
                lower.contains("gravatar.com")
        }

        private fun isNonFeatureTitleOrSnippet(title: String, snippet: String): Boolean {
            val combined = "$title $snippet".lowercase()
            return Regex("""\b(tr[aá]iler|teaser|avance|preview|opening|ending|short|clip|video\s+de\s+prueba|test\s+video|sample\s+video|demo\s+video)\b""").containsMatchIn(combined)
        }

        private fun parseIsoOrTextDurationSec(raw: String): Int? {
            if (raw.isBlank()) return null
            val trimmed = raw.trim().uppercase()
            if (trimmed.startsWith("PT")) {
                val hours = Regex("""(\d+)H""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val mins = Regex("""(\d+)M""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val secs = Regex("""(\d+)S""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val total = hours * 3600 + mins * 60 + secs
                if (total > 0) return total
            }
            return StreamDurationFilter.parseDurationSeconds(raw)
        }

        private fun resolveRelative(baseUrl: String, rel: String): String {
            return runCatching { URI(baseUrl).resolve(rel).toString() }.getOrDefault("")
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

        fun hasUsablePlayableOrEmbedStreams(
            streams: List<ExtractedStream>,
            pageUrl: String
        ): Boolean {
            return streams.any { stream ->
                val isDirectFallbackWrapper = stream.customHeaders["X-Allow-Direct-Page"] == "1"
                !isDirectFallbackWrapper && (
                    stream.isDirectMedia ||
                        (stream.url.startsWith("http", ignoreCase = true) &&
                            !isLikelyWebPageNotEmbed(stream.url, pageUrl))
                    )
            }
        }
    }
}
