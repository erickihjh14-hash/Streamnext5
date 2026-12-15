package com.streamnext.app.data.extractor

import android.os.Looper
import android.util.Base64
import com.streamnext.app.core.AppNetworkOptimizer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Proxy de streaming en bucle local (`127.0.0.1`) inspirado en CloudStream / Web Video Caster.
 *
 * Resuelve los fallos típicos de ExoPlayer directo frente a CDNs protegidos:
 * 1. Conserva exactamente `Cookie`, `Referer`, `Origin` y `User-Agent` capturados en redirecciones 302.
 * 2. Reescribe manifiestos HLS (.m3u8 / master.txt) en vuelo para que sub-playlists, segmentos `.ts`/`.m4s`,
 *    pistas `#EXT-X-MEDIA`, segmentos `#EXT-X-MAP` y llaves `#EXT-X-KEY` pasen por el mismo túnel autenticado.
 * 3. Aplica failover automático HTTP/2 -> HTTP/1.1 y envío transparente por el Relay Proxy opcional si el
 *    CDN bloquea con HTTP 403/429 o falla DNS/SSL, sin cortar la reproducción.
 */
class LocalStreamProxyServer {

    data class StreamRegistration(
        val token: String,
        val upstreamUrl: String,
        val headers: Map<String, String>,
        val useHttp1Only: Boolean = false,
        val forceRelay: Boolean = false,
        val registeredAtMs: Long = System.currentTimeMillis()
    )

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workerPool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "StreamNext-LocalProxy").apply { isDaemon = true }
    }

    private val registrations = ConcurrentHashMap<String, StreamRegistration>()

    @Volatile
    var listeningPort: Int = 0
        private set

    private val h2Client: OkHttpClient
        get() = DefaultWebPageFetcher.getOrCreateSharedStreamingClient(useHttp1Only = false)

    private val h1Client: OkHttpClient
        get() = DefaultWebPageFetcher.getOrCreateSharedStreamingClient(useHttp1Only = true)

    private val cookieSyncByHostMs = ConcurrentHashMap<String, Long>()

    fun ensureStarted(): Boolean {
        if (running.get() && listeningPort > 0) return true
        val isMain = runCatching { Looper.getMainLooper().isCurrentThread }.getOrDefault(false)
        if (isMain) {
            return runCatching {
                workerPool.submit(Callable { startSocketServerInternal() }).get(500, TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
        }
        return startSocketServerInternal()
    }

    private fun startSocketServerInternal(): Boolean {
        if (running.get() && listeningPort > 0) return true
        synchronized(this) {
            if (running.get() && listeningPort > 0) return true
            return runCatching {
                val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
                val ss = ServerSocket(0, 64, loopback)
                serverSocket = ss
                listeningPort = ss.localPort
                running.set(true)
                acceptThread = Thread({
                    try {
                        while (running.get() && !ss.isClosed) {
                            val clientSocket = try {
                                ss.accept()
                            } catch (_: Throwable) {
                                break
                            }
                            runCatching {
                                workerPool.execute {
                                    try {
                                        handleConnection(clientSocket)
                                    } catch (_: Throwable) {
                                        runCatching { clientSocket.close() }
                                    }
                                }
                            }.onFailure {
                                runCatching { clientSocket.close() }
                            }
                        }
                        // El bucle terminó (accept lanzó o cerraron el socket):
                        // marcarse muerto para que ensureStarted() re-enlace en
                        // el próximo uso. Sin esto el estado quedaba "zombie"
                        // (running=true, puerto>0) emitiendo URLs 127.0.0.1 que
                        // nadie aceptaba y el player esperaba hasta el watchdog.
                        running.set(false)
                        listeningPort = 0
                    } catch (_: Throwable) {
                        running.set(false)
                        listeningPort = 0
                        // Never allow background accept loop to terminate app process
                    }
                }, "StreamNext-ProxyAccept").apply {
                    isDaemon = true
                    start()
                }
                true
            }.getOrDefault(false)
        }
    }

    fun proxyBaseUrl(): String = if (listeningPort > 0) "http://127.0.0.1:$listeningPort" else ""

    fun registerStream(
        upstreamUrl: String,
        headers: Map<String, String>,
        useHttp1Only: Boolean = false,
        forceRelay: Boolean = false,
        mimeHint: String? = null
    ): String {
        val sanitizedUpstream = MediaUrlSanitizer.sanitizeMediaUrl(upstreamUrl)
        if (!sanitizedUpstream.startsWith("http", ignoreCase = true)) return sanitizedUpstream
        if (!ensureStarted()) return sanitizedUpstream
        if (registrations.size > 40) {
            val cutoff = registrations.entries.sortedBy { it.value.registeredAtMs }.take(20)
            cutoff.forEach { registrations.remove(it.key) }
        }
        val token = UUID.randomUUID().toString().replace("-", "").take(20)
        registrations[token] = StreamRegistration(
            token = token,
            upstreamUrl = sanitizedUpstream,
            headers = headers,
            useHttp1Only = useHttp1Only,
            forceRelay = forceRelay
        )
        val extSuffix = extensionSuffixForMime(
            mimeHint = mimeHint ?: VideoStreamExtractor.inferMimeType(sanitizedUpstream),
            upstreamUrl = sanitizedUpstream
        )
        return "http://127.0.0.1:$listeningPort/stream/$token$extSuffix"
    }

    fun stop() {
        running.set(false)
        listeningPort = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        registrations.clear()
    }

    private fun handleConnection(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 15_000
                sock.tcpNoDelay = true
            }
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(sock.getOutputStream(), 64 * 1024)

            val requestHead = readHttpHeaderLines(input)
            if (requestHead.isEmpty()) {
                writeSimpleResponse(output, 400, "Bad Request", "Invalid request")
                return
            }
            val requestLine = requestHead.firstOrNull().orEmpty()
            val requestLineParts = requestLine.split(' ')
            if (requestLineParts.size < 2) {
                writeSimpleResponse(output, 400, "Bad Request", "Malformed request line")
                return
            }
            val method = requestLineParts[0].uppercase()
            val rawPath = requestLineParts[1]
            if (method == "OPTIONS") {
                val corsResp = buildString {
                    append("HTTP/1.1 204 No Content\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                    append("Access-Control-Allow-Headers: Range, If-Range, Content-Type\r\n")
                    append("Access-Control-Max-Age: 86400\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(Charsets.ISO_8859_1)
                output.write(corsResp)
                output.flush()
                return
            }
            if (method != "GET" && method != "HEAD") {
                writeSimpleResponse(output, 405, "Method Not Allowed", "Unsupported method")
                return
            }

            val incomingHeaders = LinkedHashMap<String, String>()
            for (i in 1 until requestHead.size) {
                val line = requestHead[i]
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    incomingHeaders[key] = value
                }
            }

            val targetPair = resolveRouteTarget(rawPath)
            if (targetPair == null) {
                writeSimpleResponse(output, 403, "Forbidden", "Invalid or expired proxy token")
                return
            }
            val (reg, upstreamUrl) = targetPair
            val pathOnly = rawPath.substringBefore('?')

            val startNs = System.nanoTime()
            val upstreamResp = executeUpstreamWithFallback(
                method = method,
                upstreamUrl = upstreamUrl,
                reg = reg,
                incomingRange = incomingHeaders["Range"],
                incomingIfRange = incomingHeaders["If-Range"]
            )
            if (upstreamResp == null) {
                HostHealthTracker.recordFailure(upstreamUrl, 502)
                writeSimpleResponse(output, 502, "Bad Gateway", "Upstream connection failed")
                return
            }

            upstreamResp.use { resp ->
                val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
                if (!resp.isSuccessful && resp.code != 206) {
                    HostHealthTracker.recordFailure(upstreamUrl, resp.code)
                    writeSimpleResponse(output, resp.code, resp.message.ifBlank { "Error" }, "Upstream HTTP ${resp.code}")
                    return
                }
                HostHealthTracker.recordSuccess(upstreamUrl, latencyMs)

                val effectiveUpstreamUrl = resp.request.url.toString()
                val relayBase = AppNetworkOptimizer.relayUrlFlow.value
                val manifestBaseUrl = if (relayBase.isNotBlank() && effectiveUpstreamUrl.startsWith(relayBase, ignoreCase = true)) {
                    upstreamUrl
                } else {
                    effectiveUpstreamUrl
                }
                val contentType = resp.header("Content-Type").orEmpty()
                val ctLower = contentType.lowercase()
                val contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val isMidFileRange = incomingHeaders["Range"]
                    ?.lowercase()
                    ?.let { it.contains("bytes=") && !it.contains("bytes=0-") } == true
                val looksLikeHlsUrl = isHlsPlaylistUrl(manifestBaseUrl) || isHlsPlaylistUrl(upstreamUrl)
                val isSmallOrChunked = contentLength <= 0L || contentLength <= 3L * 1024L * 1024L
                val isLikelyDisguisedSegment = ctLower.startsWith("image/") ||
                    ctLower.contains("javascript") ||
                    ctLower.contains("octet-stream") ||
                    ctLower.contains("binary/") ||
                    ctLower.contains("text/plain") ||
                    ctLower.contains("text/html") ||
                    ctLower.isBlank() ||
                    ctLower.contains("mp2t") ||
                    pathOnly.startsWith("/sub/")
                // Peek first 512 bytes for small/chunked non-mid-range GETs so CDNs that spoof
                // Content-Type (e.g. HLS served as video/mp4 or image/png, or TS segments prefixed
                // with fake PNG/GIF headers) are rewritten/cleaned transparently for ExoPlayer.
                val shouldSniffHeaderBytes = method == "GET" &&
                    !isMidFileRange &&
                    (looksLikeHlsUrl ||
                        ctLower.contains("mpegurl") ||
                        ctLower.contains("x-mpegurl") ||
                        ctLower.contains("dash+xml") ||
                        (isSmallOrChunked && (isLikelyDisguisedSegment ||
                            ctLower.startsWith("video/") ||
                            ctLower.contains("application/mp4") ||
                            ctLower.contains("application/xhtml") ||
                            ctLower.contains("application/force-download"))))

                if (shouldSniffHeaderBytes) {
                    val bodyStream = resp.body?.byteStream()
                    if (bodyStream != null) {
                        val peekBuf = ByteArray(512)
                        var peekLen = 0
                        while (peekLen < peekBuf.size) {
                            val r = bodyStream.read(peekBuf, peekLen, peekBuf.size - peekLen)
                            if (r == -1) break
                            peekLen += r
                        }
                        val peekText = String(peekBuf, 0, peekLen, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                        val peekLower = peekText.lowercase()
                        if (peekText.startsWith("#EXTM3U", ignoreCase = true) || peekLower.contains("<mpd")) {
                            val isDashMpd = !peekText.startsWith("#EXTM3U", ignoreCase = true) && peekLower.contains("<mpd")
                            val maxManifestBytes = 3 * 1024 * 1024
                            val buf = ByteArray(16 * 1024)
                            val collected = ByteArrayOutputStream()
                            collected.write(peekBuf, 0, peekLen)
                            var totalRead = peekLen
                            var exceededLimit = false
                            var read = 0
                            while (bodyStream.read(buf).also { read = it } != -1) {
                                totalRead += read
                                if (totalRead > maxManifestBytes) {
                                    exceededLimit = true
                                    break
                                }
                                collected.write(buf, 0, read)
                            }
                            val prefixBytes = collected.toByteArray()
                            if (!exceededLimit) {
                                val bodyText = prefixBytes.toString(Charsets.UTF_8)
                                val rewritten = if (isDashMpd) {
                                    rewriteMpdManifest(
                                        mpdText = bodyText,
                                        baseUrl = manifestBaseUrl,
                                        token = reg.token,
                                        proxyBaseUrl = proxyBaseUrl()
                                    )
                                } else {
                                    rewriteM3u8Manifest(
                                        playlistText = bodyText,
                                        baseUrl = manifestBaseUrl,
                                        token = reg.token,
                                        proxyBaseUrl = proxyBaseUrl()
                                    )
                                }
                                val respContentType = if (isDashMpd) {
                                    "application/dash+xml; charset=utf-8"
                                } else {
                                    "application/vnd.apple.mpegurl; charset=utf-8"
                                }
                                val bytes = rewritten.toByteArray(Charsets.UTF_8)
                                val headerBytes = buildString {
                                    append("HTTP/1.1 200 OK\r\n")
                                    append("Content-Type: $respContentType\r\n")
                                    append("Content-Length: ${bytes.size}\r\n")
                                    append("Access-Control-Allow-Origin: *\r\n")
                                    append("Cache-Control: no-cache\r\n")
                                    append("Connection: close\r\n\r\n")
                                }.toByteArray(Charsets.ISO_8859_1)
                                output.write(headerBytes)
                                output.write(bytes)
                                output.flush()
                                return
                            }
                            val headerBytes = buildString {
                                append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                                if (contentType.isNotBlank()) append("Content-Type: $contentType\r\n")
                                resp.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                                append("Access-Control-Allow-Origin: *\r\n")
                                append("Connection: close\r\n\r\n")
                            }.toByteArray(Charsets.ISO_8859_1)
                            output.write(headerBytes)
                            output.write(prefixBytes)
                            if (read > 0) output.write(buf, 0, read)
                            while (bodyStream.read(buf).also { read = it } != -1) {
                                output.write(buf, 0, read)
                            }
                            output.flush()
                            return
                        }

                        // Detect HLS MPEG-TS segments disguised with fake PNG/GIF/BMP/JPEG/junk headers
                        val disguisedTsOffset = findDisguisedTsOffset(peekBuf, peekLen)
                        if (disguisedTsOffset > 0) {
                            val adjustedLength = if (contentLength > disguisedTsOffset) {
                                contentLength - disguisedTsOffset
                            } else {
                                -1L
                            }
                            val statusHeader = buildString {
                                append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                                append("Content-Type: video/mp2t\r\n")
                                if (adjustedLength >= 0L) append("Content-Length: $adjustedLength\r\n")
                                append("Access-Control-Allow-Origin: *\r\n")
                                append("Connection: close\r\n\r\n")
                            }.toByteArray(Charsets.ISO_8859_1)
                            output.write(statusHeader)
                            if (peekLen > disguisedTsOffset) {
                                output.write(peekBuf, disguisedTsOffset, peekLen - disguisedTsOffset)
                            }
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while (bodyStream.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                            }
                            output.flush()
                            return
                        }

                        val isHtmlErrorPayload = !peekLower.contains("<mpd") && (
                            ctLower.contains("text/html") ||
                                ctLower.contains("application/xhtml") ||
                                peekLower.startsWith("<!doctype") ||
                                peekLower.startsWith("<html") ||
                                peekLower.startsWith("<head")
                            )
                        if (isHtmlErrorPayload) {
                            HostHealthTracker.recordFailure(upstreamUrl, 502)
                            writeSimpleResponse(
                                output,
                                502,
                                "Bad Gateway",
                                "Upstream returned HTML instead of playable video stream"
                            )
                            return
                        }

                        // Not an HLS manifest (e.g. MP4/TS/DASH) -> stream peeked bytes + rest immediately
                        val effectiveContentType = when {
                            peekLower.contains("<mpd") -> "application/dash+xml; charset=utf-8"
                            ctLower.startsWith("image/") && peekLen >= 4 && peekBuf[0] == 0x47.toByte() -> "video/mp2t"
                            else -> contentType
                        }
                        val statusHeader = buildString {
                            append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                            if (effectiveContentType.isNotBlank()) append("Content-Type: $effectiveContentType\r\n")
                            resp.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                            resp.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                            resp.header("Accept-Ranges")?.let { append("Accept-Ranges: $it\r\n") }
                            append("Access-Control-Allow-Origin: *\r\n")
                            append("Connection: close\r\n\r\n")
                        }.toByteArray(Charsets.ISO_8859_1)
                        output.write(statusHeader)
                        if (peekLen > 0) output.write(peekBuf, 0, peekLen)
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        while (bodyStream.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                        return
                    }
                }

                // Binary video/audio/key/segment pass-through preserving 206 Partial Content & Content-Range
                val statusHeader = buildString {
                    append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                    if (contentType.isNotBlank()) append("Content-Type: $contentType\r\n")
                    resp.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                    resp.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                    resp.header("Accept-Ranges")?.let { append("Accept-Ranges: $it\r\n") }
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(Charsets.ISO_8859_1)
                output.write(statusHeader)
                if (method == "GET") {
                    val bodyStream = resp.body?.byteStream()
                    if (bodyStream != null) {
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        while (bodyStream.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                        }
                    }
                }
                output.flush()
            }
        }
    }

    private fun resolveRouteTarget(rawPath: String): Pair<StreamRegistration, String>? {
        val qIdx = rawPath.indexOf('?')
        val pathOnly = if (qIdx >= 0) rawPath.substring(0, qIdx) else rawPath
        val rawQuery = if (qIdx >= 0) rawPath.substring(qIdx) else ""
        return when {
            pathOnly.startsWith("/stream/") -> {
                val token = pathOnly.removePrefix("/stream/").substringBefore('/')
                val reg = registrations[token] ?: return null
                reg to reg.upstreamUrl
            }
            pathOnly.startsWith("/sub/") -> {
                val rest = pathOnly.removePrefix("/sub/")
                val firstSlash = rest.indexOf('/')
                if (firstSlash <= 0) return null
                val token = rest.substring(0, firstSlash)
                val afterToken = rest.substring(firstSlash + 1)
                val secondSlash = afterToken.indexOf('/')
                val encoded = if (secondSlash >= 0) afterToken.substring(0, secondSlash) else afterToken
                val relTail = if (secondSlash >= 0) afterToken.substring(secondSlash + 1) else ""
                val reg = registrations[token] ?: return null
                val baseDecoded = decodeUrlSafeBase64(encoded) ?: return null
                if (!baseDecoded.startsWith("http", ignoreCase = true)) return null
                val resolvedUrl = if (relTail.isNotEmpty() || rawQuery.isNotEmpty()) {
                    val baseWithSlash = if (relTail.isNotEmpty() && !baseDecoded.endsWith("/")) "$baseDecoded/" else baseDecoded
                    runCatching {
                        URI(baseWithSlash).resolve("$relTail$rawQuery").toString()
                    }.getOrDefault("$baseWithSlash$relTail$rawQuery")
                } else {
                    baseDecoded
                }
                reg to resolvedUrl
            }
            else -> null
        }
    }

    private fun executeUpstreamWithFallback(
        method: String,
        upstreamUrl: String,
        reg: StreamRegistration,
        incomingRange: String?,
        incomingIfRange: String?
    ): Response? {
        fun buildRequest(
            targetUrl: String,
            isRelay: Boolean,
            stripOrigin: Boolean = false,
            stripReferer: Boolean = false,
            overrideOrigin: String? = null,
            overrideReferer: String? = null,
            overrideUserAgent: String? = null,
            includeRange: Boolean = true
        ): Request {
            val builder = Request.Builder().url(targetUrl)
            if (method == "HEAD") builder.head() else builder.get()
            var hasCookieHeader = false
            if (!isRelay) {
                reg.headers.forEach { (k, v) ->
                    if (!k.equals("Host", true) &&
                        !k.equals("Content-Length", true) &&
                        !k.equals("Connection", true) &&
                        !k.equals("Accept-Encoding", true) &&
                        !k.equals("Range", true) &&
                        !(stripOrigin && k.equals("Origin", true)) &&
                        !(stripReferer && k.equals("Referer", true)) &&
                        !(overrideUserAgent != null && k.equals("User-Agent", true))
                    ) {
                        if (k.equals("Cookie", true)) hasCookieHeader = true
                        builder.header(k, v)
                    }
                }
                if (!overrideReferer.isNullOrBlank()) {
                    builder.header("Referer", overrideReferer)
                }
                if (!overrideOrigin.isNullOrBlank()) {
                    builder.header("Origin", overrideOrigin)
                }
                if (!overrideUserAgent.isNullOrBlank()) {
                    builder.header("User-Agent", overrideUserAgent)
                }
                if (!hasCookieHeader) {
                    val hostKey = runCatching { URI(targetUrl).host.orEmpty().lowercase() }.getOrDefault("")
                    val nowMs = System.currentTimeMillis()
                    val lastSync = if (hostKey.isNotEmpty()) cookieSyncByHostMs[hostKey] ?: 0L else 0L
                    if (hostKey.isEmpty() || nowMs - lastSync >= 30_000L) {
                        if (hostKey.isNotEmpty()) cookieSyncByHostMs[hostKey] = nowMs
                        runCatching { SessionCookieJar.importCookiesFromWebView(targetUrl) }
                    }
                }
            } else {
                builder.header("User-Agent", overrideUserAgent ?: reg.headers["User-Agent"] ?: DefaultWebPageFetcher.DESKTOP_UA)
            }
            if (includeRange && !incomingRange.isNullOrBlank()) {
                builder.header("Range", incomingRange)
            }
            if (includeRange && !incomingIfRange.isNullOrBlank()) {
                builder.header("If-Range", incomingIfRange)
            }
            return builder.build()
        }

        val forcedRelayTarget = if (reg.forceRelay) {
            AppNetworkOptimizer.buildRelayTargetUrl(AppNetworkOptimizer.relayUrlFlow.value, upstreamUrl)
        } else {
            AppNetworkOptimizer.resolveActiveRelayUrlForTarget(upstreamUrl, isRetryAfterFailure = false)
        }
        val initialTarget = forcedRelayTarget ?: upstreamUrl
        val initialIsRelay = forcedRelayTarget != null
        val initialClient = if (reg.useHttp1Only) h1Client else h2Client

        var lastResp: Response? = runCatching {
            initialClient.newCall(buildRequest(initialTarget, initialIsRelay)).execute()
        }.getOrNull()

        if (lastResp != null && (lastResp.isSuccessful || lastResp.code == 206)) {
            return lastResp
        }
        var lastCode = lastResp?.code ?: -1

        // 0. Retry without Range headers if upstream rejects Range/If-Range (400 / 416 / 501)
        if (!incomingRange.isNullOrBlank() && lastCode in setOf(400, 416, 501)) {
            val noRangeResp = runCatching {
                initialClient.newCall(buildRequest(initialTarget, initialIsRelay, includeRange = false)).execute()
            }.getOrNull()
            if (noRangeResp != null) {
                lastResp?.close()
                lastResp = noRangeResp
                lastCode = noRangeResp.code
                if (noRangeResp.isSuccessful || noRangeResp.code == 206) return noRangeResp
            }
        }

        // 1. Escalate Origin/Referer/UA headers transparently on 401/403/406 (common on cross-domain HLS segments & strict CDNs)
        if (!initialIsRelay && lastCode in setOf(401, 403, 406)) {
            val hasOrigin = reg.headers.keys.any { it.equals("Origin", true) }
            val hasReferer = reg.headers.keys.any { it.equals("Referer", true) }
            if (hasOrigin) {
                val noOriginResp = runCatching {
                    h1Client.newCall(buildRequest(initialTarget, isRelay = false, stripOrigin = true, stripReferer = false)).execute()
                }.getOrNull()
                if (noOriginResp != null) {
                    lastResp?.close()
                    lastResp = noOriginResp
                    lastCode = noOriginResp.code
                    if (noOriginResp.isSuccessful || noOriginResp.code == 206) return noOriginResp
                }
            }
            if (hasReferer && lastCode in setOf(401, 403, 406)) {
                val cleanResp = runCatching {
                    h1Client.newCall(buildRequest(initialTarget, isRelay = false, stripOrigin = true, stripReferer = true)).execute()
                }.getOrNull()
                if (cleanResp != null) {
                    lastResp?.close()
                    lastResp = cleanResp
                    lastCode = cleanResp.code
                    if (cleanResp.isSuccessful || cleanResp.code == 206) return cleanResp
                }
            }
            val ownOrigin = MediaUrlSanitizer.extractOriginSafely(initialTarget)
            if (ownOrigin.startsWith("http", ignoreCase = true) && lastCode in setOf(401, 403, 406)) {
                val ownOriginResp = runCatching {
                    h1Client.newCall(
                        buildRequest(
                            targetUrl = initialTarget,
                            isRelay = false,
                            stripOrigin = true,
                            stripReferer = true,
                            overrideOrigin = ownOrigin,
                            overrideReferer = "$ownOrigin/"
                        )
                    ).execute()
                }.getOrNull()
                if (ownOriginResp != null) {
                    lastResp?.close()
                    lastResp = ownOriginResp
                    lastCode = ownOriginResp.code
                    if (ownOriginResp.isSuccessful || ownOriginResp.code == 206) return ownOriginResp
                }
            }
            if (lastCode in setOf(401, 403, 406)) {
                val currentUa = reg.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty()
                val swappedUa = if (currentUa.contains("Mobile", ignoreCase = true)) {
                    DefaultWebPageFetcher.DESKTOP_UA
                } else {
                    DefaultWebPageFetcher.MOBILE_UA
                }
                val uaSwapResp = runCatching {
                    h1Client.newCall(
                        buildRequest(
                            targetUrl = initialTarget,
                            isRelay = false,
                            stripOrigin = true,
                            stripReferer = true,
                            overrideReferer = ownOrigin.takeIf { it.startsWith("http", true) }?.let { "$it/" },
                            overrideUserAgent = swappedUa
                        )
                    ).execute()
                }.getOrNull()
                if (uaSwapResp != null) {
                    lastResp?.close()
                    lastResp = uaSwapResp
                    lastCode = uaSwapResp.code
                    if (uaSwapResp.isSuccessful || uaSwapResp.code == 206) return uaSwapResp
                }
            }
        }

        // 2. Retry with HTTP/1.1 if HTTP/2 stalled/errored cleanly
        if (!reg.useHttp1Only && (lastResp == null || lastCode in setOf(429, 502, 503))) {
            val h1Resp = runCatching {
                h1Client.newCall(buildRequest(initialTarget, initialIsRelay)).execute()
            }.getOrNull()
            if (h1Resp != null) {
                lastResp?.close()
                lastResp = h1Resp
                if (h1Resp.isSuccessful || h1Resp.code == 206) return h1Resp
            }
        }

        // 3. Retry via optional user-configured Relay Proxy if direct failed with block/timeout/SSL
        if (!initialIsRelay) {
            val relayFallback = AppNetworkOptimizer.resolveActiveRelayUrlForTarget(upstreamUrl, isRetryAfterFailure = true)
            if (!relayFallback.isNullOrBlank()) {
                val relayResp = runCatching {
                    h1Client.newCall(buildRequest(relayFallback, isRelay = true)).execute()
                }.getOrNull()
                if (relayResp != null) {
                    lastResp?.close()
                    return relayResp
                }
            }
        }

        return lastResp
    }

    private fun readHttpHeaderLines(input: InputStream): List<String> {
        val lines = mutableListOf<String>()
        val sb = StringBuilder()
        while (lines.size < 64) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) {
                val line = sb.toString().trimEnd('\r')
                sb.setLength(0)
                if (line.isEmpty()) break
                lines.add(line)
            } else {
                sb.append(b.toChar())
            }
        }
        return lines
    }

    private fun writeSimpleResponse(output: BufferedOutputStream, code: Int, reason: String, body: String) {
        val payload = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $reason\r\nContent-Type: text/plain\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
            .toByteArray(Charsets.ISO_8859_1)
        runCatching {
            output.write(headers)
            output.write(payload)
            output.flush()
        }
    }

    companion object {
        val shared: LocalStreamProxyServer by lazy { LocalStreamProxyServer() }

        private val ATTRIBUTE_URI_REGEX = Regex("""URI=(["'])([^"']+)\1""")

        internal fun encodeUrlSafeBase64(url: String): String {
            return Base64.encodeToString(
                url.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
        }

        internal fun decodeUrlSafeBase64(encoded: String): String? {
            return runCatching {
                String(
                    Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                    Charsets.UTF_8
                )
            }.getOrNull()
        }

        internal fun isHlsPlaylistUrl(url: String): Boolean {
            val lower = url.lowercase()
            val path = lower.substringBefore('?').substringBefore('#')
            return path.endsWith(".m3u8") ||
                lower.contains(".m3u8") ||
                lower.contains("master.txt") ||
                (path.endsWith(".txt") && (lower.contains("/hls") || lower.contains("/m3u8/") || lower.contains("urlset")))
        }

        internal fun extensionSuffixForMime(mimeHint: String?, upstreamUrl: String = ""): String {
            val m = mimeHint.orEmpty().lowercase()
            val u = upstreamUrl.lowercase()
            return when {
                m.contains("mpegurl") || isHlsPlaylistUrl(u) -> "/master.m3u8"
                m.contains("dash") || u.contains(".mpd") -> "/manifest.mpd"
                m.contains("webm") || u.contains(".webm") -> "/video.webm"
                m.contains("matroska") || u.contains(".mkv") -> "/video.mkv"
                m.contains("mp4") || u.contains(".mp4") || u.contains("videoplayback") -> "/video.mp4"
                else -> ""
            }
        }

        /**
         * Detecta segmentos MPEG-TS camuflados con una cabecera falsa de imagen (PNG/GIF/BMP/JPEG/ICO
         * o relleno corto) antes del primer paquete TS (byte de sincronía `0x47` repetido exactamente
         * 188 bytes después). Devuelve el offset en bytes a recortar, o `0` si el flujo ya es limpio.
         */
        internal fun findDisguisedTsOffset(buf: ByteArray, len: Int): Int {
            if (len < 190) return 0
            // Already starts with clean MPEG-TS sync byte
            if (buf[0] == 0x47.toByte()) return 0
            // Never strip real MP4/fMP4 (`ftyp`/`styp`/`moof`/`mdat`), WebM (`\x1A\x45\xDF\xA3`), or ID3 tags
            val isIsoBmff = len >= 8 && (
                (buf[4] == 'f'.code.toByte() && buf[5] == 't'.code.toByte() && buf[6] == 'y'.code.toByte() && buf[7] == 'p'.code.toByte()) ||
                    (buf[4] == 's'.code.toByte() && buf[5] == 't'.code.toByte() && buf[6] == 'y'.code.toByte() && buf[7] == 'p'.code.toByte()) ||
                    (buf[4] == 'm'.code.toByte() && buf[5] == 'o'.code.toByte() && buf[6] == 'o'.code.toByte() && buf[7] == 'f'.code.toByte())
                )
            val isWebm = len >= 4 && buf[0] == 0x1A.toByte() && buf[1] == 0x45.toByte() && buf[2] == 0xDF.toByte() && buf[3] == 0xA3.toByte()
            val isId3 = len >= 3 && buf[0] == 'I'.code.toByte() && buf[1] == 'D'.code.toByte() && buf[2] == '3'.code.toByte()
            if (isIsoBmff || isWebm || isId3) return 0

            val hasFakeImagePrefix =
                (len >= 4 && buf[0] == 0x89.toByte() && buf[1] == 'P'.code.toByte() && buf[2] == 'N'.code.toByte() && buf[3] == 'G'.code.toByte()) ||
                    (len >= 4 && buf[0] == 'G'.code.toByte() && buf[1] == 'I'.code.toByte() && buf[2] == 'F'.code.toByte() && buf[3] == '8'.code.toByte()) ||
                    (len >= 3 && buf[0] == 0xFF.toByte() && buf[1] == 0xD8.toByte() && buf[2] == 0xFF.toByte()) ||
                    (len >= 2 && buf[0] == 'B'.code.toByte() && buf[1] == 'M'.code.toByte()) ||
                    (len >= 4 && buf[0] == 0x00.toByte() && buf[1] == 0x00.toByte() && buf[2] == 0x01.toByte() && buf[3] == 0x00.toByte())

            val maxSearch = (len - 189).coerceAtMost(256)
            for (offset in 1..maxSearch) {
                if (buf[offset] == 0x47.toByte() && buf[offset + 188] == 0x47.toByte()) {
                    val thirdMatches = (offset + 376 >= len) || (buf[offset + 376] == 0x47.toByte())
                    if (hasFakeImagePrefix || thirdMatches) {
                        return offset
                    }
                }
            }
            return 0
        }

        /**
         * Reescribe todas las URLs (segmentos, playlists hijas, llaves AES-128 `#EXT-X-KEY`,
         * segmentos de inicio `#EXT-X-MAP`, pistas alternas `#EXT-X-MEDIA`) dentro de un `.m3u8`
         * para enrutarlas por el túnel `127.0.0.1` conservando cookies, `Referer` y Relay.
         */
        private val MPD_BASE_URL_REGEX = Regex("""(?is)<BaseURL([^>]*)>([^<]+)</BaseURL>""")
        private val MPD_OPEN_TAG_REGEX = Regex("""(?is)<MPD\b[^>]*>""")
        private val MPD_ATTR_URI_REGEX = Regex("""\b(sourceURL|initialization|media|xlink:href)\s*=\s*(["'])([^"']+)\2""", RegexOption.IGNORE_CASE)

        /**
         * Reescribe manifiestos DASH (.mpd) para enrutar `<BaseURL>`, atributos `initialization`/`media`/`sourceURL`/`xlink:href`
         * y rutas relativas mediante el túnel `127.0.0.1`, preservando variables plantilla `$Number$`/`$RepresentationID$`/`$Time$`.
         */
        internal fun rewriteMpdManifest(
            mpdText: String,
            baseUrl: String,
            token: String,
            proxyBaseUrl: String
        ): String {
            if (mpdText.isBlank() || proxyBaseUrl.isBlank()) return mpdText
            val sanitizedBase = MediaUrlSanitizer.sanitizeMediaUrl(baseUrl)
            val baseUri = runCatching { URI(sanitizedBase) }.getOrNull()

            fun resolveAgainstBase(rawRef: String): String {
                val trimmed = rawRef.trim()
                if (trimmed.isBlank()) return ""
                return runCatching {
                    when {
                        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) ->
                            MediaUrlSanitizer.sanitizeMediaUrl(trimmed)
                        trimmed.startsWith("//") ->
                            MediaUrlSanitizer.sanitizeMediaUrl("${baseUri?.scheme ?: "https"}:$trimmed")
                        baseUri != null ->
                            MediaUrlSanitizer.sanitizeMediaUrl(baseUri.resolve(trimmed).toString())
                        else -> trimmed
                    }
                }.getOrDefault(trimmed)
            }

            fun toProxyDirUrl(dirUrl: String): String {
                val clean = MediaUrlSanitizer.sanitizeMediaUrl(dirUrl)
                if (!clean.startsWith("http", ignoreCase = true)) return dirUrl
                return "$proxyBaseUrl/sub/$token/${encodeUrlSafeBase64(clean)}/"
            }

            fun toProxySubRef(rawRef: String): String {
                val trimmed = rawRef.trim()
                if (trimmed.isBlank() || trimmed.startsWith("data:", true) || trimmed.startsWith("http://127.0.0.1")) {
                    return trimmed
                }
                // Preserve relative DASH template / path attributes so ExoPlayer resolves them against rewritten <BaseURL>
                if (!trimmed.startsWith("http://", true) &&
                    !trimmed.startsWith("https://", true) &&
                    !trimmed.startsWith("//")
                ) {
                    return trimmed
                }
                val resolved = resolveAgainstBase(trimmed)
                if (!resolved.startsWith("http", ignoreCase = true)) return trimmed
                val dollarIdx = resolved.indexOf('$')
                if (dollarIdx >= 0) {
                    val beforeDollar = resolved.substring(0, dollarIdx)
                    val lastSlash = beforeDollar.lastIndexOf('/')
                    if (lastSlash > 7) {
                        val dirPart = resolved.substring(0, lastSlash + 1)
                        val tailTemplate = resolved.substring(lastSlash + 1)
                        return "${toProxyDirUrl(dirPart)}$tailTemplate"
                    }
                }
                return "$proxyBaseUrl/sub/$token/${encodeUrlSafeBase64(resolved)}"
            }

            var hasBaseUrlTag = false
            var rewritten = MPD_BASE_URL_REGEX.replace(mpdText) { m ->
                hasBaseUrlTag = true
                val attrs = m.groupValues[1]
                val inner = m.groupValues[2].trim()
                if (inner.startsWith("http://127.0.0.1")) {
                    m.value
                } else {
                    val resolved = resolveAgainstBase(inner)
                    val rewrittenInner = if (resolved.startsWith("http", true)) {
                        val ensuredDir = if (!resolved.endsWith("/") && !resolved.substringBefore('?').substringAfterLast('/').contains('.')) {
                            "$resolved/"
                        } else {
                            resolved
                        }
                        "$proxyBaseUrl/sub/$token/${encodeUrlSafeBase64(ensuredDir)}" + if (ensuredDir.endsWith("/")) "/" else ""
                    } else {
                        inner
                    }
                    "<BaseURL$attrs>$rewrittenInner</BaseURL>"
                }
            }

            if (!hasBaseUrlTag && sanitizedBase.startsWith("http", ignoreCase = true)) {
                val baseDir = sanitizedBase.substringBefore('?').substringBefore('#').let { noQuery ->
                    val lastSlash = noQuery.lastIndexOf('/')
                    if (lastSlash > 7) noQuery.substring(0, lastSlash + 1) else "$noQuery/"
                }
                val injectedBaseUrl = "<BaseURL>${toProxyDirUrl(baseDir)}</BaseURL>"
                val openMatch = MPD_OPEN_TAG_REGEX.find(rewritten)
                if (openMatch != null) {
                    val insertPos = openMatch.range.last + 1
                    rewritten = rewritten.substring(0, insertPos) + injectedBaseUrl + rewritten.substring(insertPos)
                }
            }

            rewritten = MPD_ATTR_URI_REGEX.replace(rewritten) { m ->
                val attrName = m.groupValues[1]
                val quote = m.groupValues[2]
                val rawVal = m.groupValues[3]
                "$attrName=$quote${toProxySubRef(rawVal)}$quote"
            }

            return rewritten
        }

        internal fun rewriteM3u8Manifest(
            playlistText: String,
            baseUrl: String,
            token: String,
            proxyBaseUrl: String
        ): String {
            if (playlistText.isBlank() || proxyBaseUrl.isBlank()) return playlistText
            val sanitizedBase = MediaUrlSanitizer.sanitizeMediaUrl(baseUrl)
            val baseUri = runCatching { URI(sanitizedBase) }.getOrNull()

            fun toProxySubUrl(rawRef: String): String {
                val trimmed = rawRef.trim()
                if (trimmed.isBlank() || trimmed.startsWith("data:", true) || trimmed.startsWith("http://127.0.0.1")) {
                    return trimmed
                }
                val resolved = runCatching {
                    when {
                        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) ->
                            MediaUrlSanitizer.sanitizeMediaUrl(trimmed)
                        trimmed.startsWith("//") ->
                            MediaUrlSanitizer.sanitizeMediaUrl("${baseUri?.scheme ?: "https"}:$trimmed")
                        baseUri != null ->
                            MediaUrlSanitizer.sanitizeMediaUrl(baseUri.resolve(MediaUrlSanitizer.sanitizeMediaUrl(trimmed)).toString())
                        else -> trimmed
                    }
                }.getOrDefault(trimmed)
                if (!resolved.startsWith("http", ignoreCase = true)) return trimmed
                return "$proxyBaseUrl/sub/$token/${encodeUrlSafeBase64(resolved)}"
            }

            return playlistText.lines().joinToString("\n") { rawLine ->
                val trimmed = rawLine.trim()
                when {
                    trimmed.isEmpty() -> rawLine
                    trimmed.startsWith("#") -> {
                        if (trimmed.contains("URI=", ignoreCase = true)) {
                            ATTRIBUTE_URI_REGEX.replace(rawLine) { m ->
                                val quote = m.groupValues[1]
                                val inner = m.groupValues[2]
                                "URI=$quote${toProxySubUrl(inner)}$quote"
                            }
                        } else {
                            rawLine
                        }
                    }
                    else -> toProxySubUrl(trimmed)
                }
            }
        }
    }
}
