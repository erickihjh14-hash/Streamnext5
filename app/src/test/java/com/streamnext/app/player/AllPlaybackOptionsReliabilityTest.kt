package com.streamnext.app.player

import com.streamnext.app.data.extractor.FetchedHttpResponse
import com.streamnext.app.data.extractor.LocalStreamProxyServer
import com.streamnext.app.data.extractor.SiteChallengeException
import com.streamnext.app.data.extractor.StreamProbeResult
import com.streamnext.app.data.extractor.UniversalImdbStreamProvider
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AllPlaybackOptionsReliabilityTest {

    @Test
    fun `findDisguisedTsOffset strips PNG prefix before MPEG-TS sync stride and ignores valid MP4 or clean TS`() {
        // 1. Disguised PNG header (8 bytes) followed by two valid 188-byte MPEG-TS packets
        val pngPrefix = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val tsPayload = ByteArray(188 * 2) { idx -> if (idx % 188 == 0) 0x47.toByte() else 0x11.toByte() }
        val disguised = pngPrefix + tsPayload
        assertEquals(8, LocalStreamProxyServer.findDisguisedTsOffset(disguised, disguised.size))

        // 2. Clean MPEG-TS starting at byte 0 -> offset 0
        assertEquals(0, LocalStreamProxyServer.findDisguisedTsOffset(tsPayload, tsPayload.size))

        // 3. Valid MP4 (ftyp box) -> offset 0 (never stripped)
        val mp4 = ByteArray(400)
        mp4[4] = 'f'.code.toByte()
        mp4[5] = 't'.code.toByte()
        mp4[6] = 'y'.code.toByte()
        mp4[7] = 'p'.code.toByte()
        assertEquals(0, LocalStreamProxyServer.findDisguisedTsOffset(mp4, mp4.size))
    }

    @Test
    fun `LocalStreamProxyServer rewrites spoofed-MIME HLS, strips PNG-disguised TS segments, handles CORS OPTIONS, and escalates own-origin Referer on 403`() {
        val pool = Executors.newCachedThreadPool()
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val upstreamPort = server.localPort
        val strictCdnAttempts = AtomicInteger(0)

        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val cleanTs = ByteArray(188 * 3) { idx -> if (idx % 188 == 0) 0x47.toByte() else (idx and 0x7F).toByte() }
        val disguisedSeg = pngHeader + cleanTs

        val serverTask = pool.submit {
            while (!server.isClosed) {
                val sock: Socket = runCatching { server.accept() }.getOrNull() ?: break
                pool.submit {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine().orEmpty()
                        val path = reqLine.split(' ').getOrNull(1).orEmpty()
                        val reqHeaders = mutableMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                reqHeaders[line.substring(0, colon).trim().lowercase()] =
                                    line.substring(colon + 1).trim()
                            }
                        }
                        val out = BufferedOutputStream(s.getOutputStream())
                        when (path) {
                            "/spoofed-hls" -> {
                                // CDN lies and sends Content-Type: video/mp4 for an HLS playlist!
                                val m3u8 = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6.0,\nseg0.png\n#EXT-X-ENDLIST\n"
                                    .toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${m3u8.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(m3u8)
                                out.flush()
                            }
                            "/seg0.png" -> {
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${disguisedSeg.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(disguisedSeg)
                                out.flush()
                            }
                            "/strict-own-origin.mp4" -> {
                                strictCdnAttempts.incrementAndGet()
                                val ref = reqHeaders["referer"].orEmpty()
                                val expectedOwnRef = "http://127.0.0.1:$upstreamPort/"
                                if (ref == expectedOwnRef) {
                                    val body = "OK_VIDEO_BYTES".toByteArray(Charsets.UTF_8)
                                    val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                    out.write(head.toByteArray(Charsets.ISO_8859_1))
                                    out.write(body)
                                } else {
                                    val head = "HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain\r\nContent-Length: 9\r\nConnection: close\r\n\r\nForbidden"
                                    out.write(head.toByteArray(Charsets.ISO_8859_1))
                                }
                                out.flush()
                            }
                            else -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                out.flush()
                            }
                        }
                    }
                }
            }
        }

        val proxy = LocalStreamProxyServer()
        val client = OkHttpClient()
        try {
            // 1. Spoofed MIME HLS playlist should still be detected & rewritten to /sub/
            val hlsProxyUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$upstreamPort/spoofed-hls",
                headers = mapOf("User-Agent" to "TestAgent/1.0"),
                useHttp1Only = true
            )
            assertNotNull(hlsProxyUrl)
            val m3u8Resp = client.newCall(Request.Builder().url(hlsProxyUrl!!).build()).execute()
            val m3u8Body = m3u8Resp.body?.string().orEmpty()
            assertEquals(200, m3u8Resp.code)
            assertTrue("Expected HLS Content-Type, got ${m3u8Resp.header("Content-Type")}",
                m3u8Resp.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true))
            assertEquals("*", m3u8Resp.header("Access-Control-Allow-Origin"))
            val rewrittenSegUrl = m3u8Body.lines().firstOrNull { it.startsWith("http://127.0.0.1") }
            assertNotNull("Segment URL must be rewritten through local proxy: $m3u8Body", rewrittenSegUrl)

            // 2. Disguised PNG-prefixed MPEG-TS segment must have its 8-byte PNG header stripped
            val segResp = client.newCall(Request.Builder().url(rewrittenSegUrl!!).build()).execute()
            val segBytes = segResp.body?.bytes() ?: ByteArray(0)
            assertEquals(200, segResp.code)
            assertEquals("video/mp2t", segResp.header("Content-Type"))
            assertArrayEquals(cleanTs, segBytes)

            // 3. OPTIONS CORS preflight must return 204 + Access-Control-Allow-Origin: *
            val optResp = client.newCall(Request.Builder().url(hlsProxyUrl).method("OPTIONS", null).build()).execute()
            assertEquals(204, optResp.code)
            assertEquals("*", optResp.header("Access-Control-Allow-Origin"))

            // 4. Strict CDN rejecting aggregator Referer with 403 must succeed via own-origin Referer escalation
            val strictProxyUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$upstreamPort/strict-own-origin.mp4",
                headers = mapOf(
                    "Referer" to "https://foreign-aggregator.example/",
                    "Origin" to "https://foreign-aggregator.example"
                ),
                useHttp1Only = true
            )
            val strictResp = client.newCall(Request.Builder().url(strictProxyUrl!!).build()).execute()
            assertEquals(200, strictResp.code)
            assertEquals("OK_VIDEO_BYTES", strictResp.body?.string())
            assertTrue("Expected multi-step escalation before succeeding", strictCdnAttempts.get() >= 2)
        } finally {
            proxy.stop()
            runCatching { server.close() }
            serverTask.cancel(true)
            pool.shutdownNow()
        }
    }

    @Test
    fun `PlaybackOptionRouter guarantees valid deep-native targets, mode routing, HTML demotion, and user-selected embed reprobe`() {
        val directStream = ExtractedStream(
            label = "Opción 1 · Directo HLS",
            url = "https://cdn.example.com/movie/master.m3u8",
            isDirectMedia = true
        )
        val regularEmbed = ExtractedStream(
            label = "Opción 2 · VidHide Latino",
            url = "https://vidhidepro.com/v/abc123",
            isDirectMedia = false
        )
        val universalEmbed = ExtractedStream(
            label = "Universal · VidSrc Pro",
            url = "https://vidsrc.cc/v2/embed/movie/tt0133093",
            isDirectMedia = false,
            customHeaders = mapOf(UniversalImdbStreamProvider.HEADER_UNIVERSAL_FLAG to "1")
        )
        val streams = listOf(directStream, regularEmbed, universalEmbed)

        // Selected option ALWAYS wins for resolveBestDeepNativeTargetUrl (including direct streams!)
        assertEquals(
            directStream.url,
            PlaybackOptionRouter.resolveBestDeepNativeTargetUrl(streams, 0, emptySet(), "https://site.example/movie")
        )
        assertEquals(
            regularEmbed.url,
            PlaybackOptionRouter.resolveBestDeepNativeTargetUrl(streams, 1, emptySet(), "https://site.example/movie")
        )
        assertEquals(
            universalEmbed.url,
            PlaybackOptionRouter.resolveBestDeepNativeTargetUrl(streams, 2, emptySet(), "https://site.example/movie")
        )

        // Mode routing on option select
        assertFalse(PlaybackOptionRouter.shouldStartOptionInDeepNative(directStream, PlaybackEngineMode.AUTO_CASCADE, false))
        assertTrue(PlaybackOptionRouter.shouldStartOptionInDeepNative(directStream, PlaybackEngineMode.EXO_DEEP_NATIVE, false))
        assertFalse(PlaybackOptionRouter.shouldStartOptionInDeepNative(regularEmbed, PlaybackEngineMode.AUTO_CASCADE, false))
        assertTrue(PlaybackOptionRouter.shouldStartOptionInDeepNative(universalEmbed, PlaybackEngineMode.AUTO_CASCADE, false))
        assertFalse(PlaybackOptionRouter.shouldStartOptionInDeepNative(universalEmbed, PlaybackEngineMode.EXO_DEEP_NATIVE, true))

        // Direct link returning HTML (proxy 502 or parse-exhausted) demotes once to embed resolution
        assertTrue(
            PlaybackOptionRouter.shouldDemoteDirectToEmbed(
                activeDirectUrl = directStream.url,
                httpCode = 502,
                isParseErrorExhausted = false,
                alreadyDemotedUrls = emptySet(),
                isOffline = false
            )
        )
        assertTrue(
            PlaybackOptionRouter.shouldDemoteDirectToEmbed(
                activeDirectUrl = directStream.url,
                httpCode = -1,
                isParseErrorExhausted = true,
                alreadyDemotedUrls = emptySet(),
                isOffline = false
            )
        )
        assertFalse(
            PlaybackOptionRouter.shouldDemoteDirectToEmbed(
                activeDirectUrl = directStream.url,
                httpCode = 502,
                isParseErrorExhausted = true,
                alreadyDemotedUrls = setOf(directStream.url),
                isOffline = false
            )
        )

        // User-selected embed timeout escalates cleanly once to Deep Native reprobe
        assertTrue(
            PlaybackOptionRouter.shouldEscalateToDeepNativeReprobe(
                userSelectedOrPinned = true,
                hasAlreadyRetriedDeep = false,
                isOffline = false,
                bestDeepNativeTargetUrl = regularEmbed.url
            )
        )
        assertFalse(
            PlaybackOptionRouter.shouldEscalateToDeepNativeReprobe(
                userSelectedOrPinned = true,
                hasAlreadyRetriedDeep = true,
                isOffline = false,
                bestDeepNativeTargetUrl = regularEmbed.url
            )
        )
        assertFalse(
            PlaybackOptionRouter.shouldEscalateToDeepNativeReprobe(
                userSelectedOrPinned = false,
                hasAlreadyRetriedDeep = false,
                isOffline = false,
                bestDeepNativeTargetUrl = regularEmbed.url
            )
        )
    }

    @Test
    fun `VideoStreamExtractor resolveSingleEmbedOption unwraps an on-demand embed option directly to HLS`() = runBlocking {
        val embedUrl = "https://customhost.example/embed/xyz987"
        val resolvedM3u8 = "https://edge-cdn.example/hls/xyz987/master.m3u8"
        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                if (url == embedUrl) {
                    return FetchedHttpResponse(
                        finalUrl = embedUrl,
                        code = 200,
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        body = """<html><body><script>jwplayer("v").setup({sources:[{file:"$resolvedM3u8"}]});</script></body></html>"""
                    )
                }
                return null
            }
        }

        val results = VideoStreamExtractor(fakeFetcher).resolveSingleEmbedOption(
            embedUrl = embedUrl,
            refererUrl = "https://catalog.example/pelicula/demo",
            labelPrefix = "Opción Custom"
        )
        assertTrue("Expected direct HLS stream from on-demand resolver, got: $results",
            results.any { it.isDirectMedia && it.url == resolvedM3u8 })
    }

    @Test
    fun `LocalStreamProxyServer appends MIME extension hints and routes suffixed proxy URLs end-to-end`() {
        val pool = Executors.newCachedThreadPool()
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val task = pool.submit {
            while (!server.isClosed) {
                val sock: Socket = runCatching { server.accept() }.getOrNull() ?: break
                pool.submit {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine().orEmpty()
                        val path = reqLine.split(' ').getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = BufferedOutputStream(s.getOutputStream())
                        when (path) {
                            "/tokenized-dash" -> {
                                val mpd = """<?xml version="1.0"?><MPD type="static"><Period></Period></MPD>"""
                                    .toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${mpd.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(mpd)
                                out.flush()
                            }
                            "/tokenized-hls" -> {
                                val m3u8 = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:5.0,\nchunk.ts\n#EXT-X-ENDLIST\n"
                                    .toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${m3u8.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(m3u8)
                                out.flush()
                            }
                            else -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                out.flush()
                            }
                        }
                    }
                }
            }
        }

        val proxy = LocalStreamProxyServer()
        val client = OkHttpClient()
        try {
            val hlsUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$port/tokenized-hls",
                headers = emptyMap(),
                useHttp1Only = true,
                mimeHint = "application/x-mpegURL"
            )
            assertTrue("Expected /master.m3u8 suffix for ExoPlayer HLS recognition, got $hlsUrl", hlsUrl.endsWith("/master.m3u8"))
            val hlsResp = client.newCall(Request.Builder().url(hlsUrl).build()).execute()
            assertEquals(200, hlsResp.code)
            assertTrue(hlsResp.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true))

            val dashUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$port/tokenized-dash",
                headers = emptyMap(),
                useHttp1Only = true,
                mimeHint = "application/dash+xml"
            )
            assertTrue("Expected /manifest.mpd suffix for DASH recognition, got $dashUrl", dashUrl.endsWith("/manifest.mpd"))
            val dashResp = client.newCall(Request.Builder().url(dashUrl).build()).execute()
            assertEquals(200, dashResp.code)
            assertTrue(dashResp.header("Content-Type").orEmpty().contains("dash+xml", ignoreCase = true))
        } finally {
            proxy.stop()
            runCatching { server.close() }
            task.cancel(true)
            pool.shutdownNow()
        }
    }

    @Test
    fun `PlaybackOptionRouter routes cookie-hotlink-tokenized streams to proxy first and adopts fresh streams after failure`() {
        // 1. Clean direct MP4 without headers or protected hosts stays fast Tier 1
        assertFalse(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = "https://cdn.example.com/movies/clean_1080p.mp4",
                headers = emptyMap(),
                refererUrl = "",
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false
            )
        )
        // 2. Streams with Referer/Cookie/protected host/extensionless token start directly in Tier 2 Local Proxy
        assertTrue(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = "https://cdn.example.com/movies/clean_1080p.mp4",
                headers = mapOf("Cookie" to "cf_clearance=abc"),
                refererUrl = "",
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false
            )
        )
        assertTrue(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = "https://edge01.vidhidepro.com/hls2/01/00123/master.m3u8",
                headers = emptyMap(),
                refererUrl = "",
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false
            )
        )
        assertTrue(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = "https://cdn-token.example/get?id=99812&sig=xyz",
                headers = emptyMap(),
                refererUrl = "",
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false
            )
        )
        // Offline playback must never route through local proxy
        assertFalse(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = "https://edge01.vidhidepro.com/hls2/01/00123/master.m3u8",
                headers = mapOf("Cookie" to "a=b"),
                refererUrl = "https://vidhidepro.com",
                mode = PlaybackEngineMode.EXO_LOCAL_PROXY,
                isOffline = true
            )
        )

        // 3. After failure + onRefreshStreams, selectStreamIndexAfterSessionUpdate must switch away from failed stream
        val deadStream = ExtractedStream(
            label = "Opción 1 · Caída",
            url = "https://dead.example/video.mp4",
            isDirectMedia = true
        )
        val freshBackup = ExtractedStream(
            label = "Respaldo Latino HD",
            url = "https://working-backup.example/master.m3u8",
            isDirectMedia = true
        )
        val selectionAfterFailure = PlaybackOptionRouter.selectStreamIndexAfterSessionUpdate(
            previousStreams = listOf(deadStream),
            newStreams = listOf(deadStream, freshBackup),
            previousSelectedIndex = 0,
            failedDirectUrls = setOf(deadStream.url),
            discardedUrls = emptySet(),
            isCurrentUrlReadyForPromotion = false,
            initialStreamIndex = 0
        )
        assertEquals(1, selectionAfterFailure.selectedIndex)
        assertTrue(selectionAfterFailure.resetPlaybackAttempt)

        // 4. While stream 0 is healthy, adding backups must keep stream 0 playing without reset
        val healthySelection = PlaybackOptionRouter.selectStreamIndexAfterSessionUpdate(
            previousStreams = listOf(deadStream),
            newStreams = listOf(deadStream, freshBackup),
            previousSelectedIndex = 0,
            failedDirectUrls = emptySet(),
            discardedUrls = emptySet(),
            isCurrentUrlReadyForPromotion = true,
            initialStreamIndex = 0
        )
        assertEquals(0, healthySelection.selectedIndex)
        assertFalse(healthySelection.resetPlaybackAttempt)
    }

    @Test
    fun `custom website player URLs, onclick, srcdoc, and X-Allow-Direct-Page routing all resolve cleanly`() = runBlocking {
        val detailUrl = "https://micustomsite.example/pelicula/inception-2010"

        // 1. Same-domain custom player paths & query params must NOT be rejected by isLikelyWebPageNotEmbed
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/watch/inception-2010", detailUrl))
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/pelicula/inception-2010/?opt=2", detailUrl))
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/ver/inception/servidor-1", detailUrl))
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/repro/9981", detailUrl))
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/iframe/abc", detailUrl))
        // Detail page itself, root, and catalog pages must still be rejected
        assertTrue(VideoStreamExtractor.isLikelyWebPageNotEmbed(detailUrl, detailUrl))
        assertTrue(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/", detailUrl))
        assertTrue(VideoStreamExtractor.isLikelyWebPageNotEmbed("https://micustomsite.example/genero/accion", detailUrl))

        // 2. X-Allow-Direct-Page fallback routes directly into Deep Native Extractor (zero Web Blindado)
        val customFallback = ExtractedStream(
            label = "MiSitio · Extractor Nativo",
            url = detailUrl,
            isDirectMedia = false,
            customHeaders = mapOf("X-Allow-Direct-Page" to "1")
        )
        assertTrue(
            PlaybackOptionRouter.shouldStartOptionInDeepNative(
                chosenStream = customFallback,
                currentEngineMode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false
            )
        )
        assertFalse(
            PlaybackOptionRouter.shouldStartOptionInDeepNative(
                chosenStream = customFallback,
                currentEngineMode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = true
            )
        )

        // 3. Extract embeds from custom website onclick + data-frame + srcdoc + inline JS player_url
        val embed1 = "https://fastcdn.example/e/opt1"
        val embed2 = "https://fastcdn.example/e/opt2"
        val m3u8From1 = "https://edge1.example/hls/opt1/master.m3u8"
        val m3u8From2 = "https://edge2.example/hls/opt2/master.m3u8"
        val customHtml = """
            <html>
            <head>
                <title>MiSitio Streaming</title>
                <link rel="canonical" href="https://micustomsite.example/" />
            </head>
            <body>
                <button onclick="loadPlayer('$embed1')">Servidor 1 Latino</button>
                <div data-frame="$embed2">Servidor 2 HD</div>
                <iframe srcdoc="<video src='https://edge3.example/direct/movie.mp4'></video>"></iframe>
            </body>
            </html>
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                if (url == detailUrl) {
                    throw SiteChallengeException(
                        code = 403,
                        host = "micustomsite.example",
                        challengeUrl = detailUrl,
                        isRecaptcha = false,
                        message = "Cloudflare JS challenge"
                    )
                }
                return ""
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""

            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? {
                return if (url == detailUrl) customHtml else null
            }

            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                return when (url) {
                    embed1 -> FetchedHttpResponse(
                        code = 200,
                        body = """<script>var file="$m3u8From1";</script>""",
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        finalUrl = embed1
                    )
                    embed2 -> FetchedHttpResponse(
                        code = 200,
                        body = """<script>var file="$m3u8From2";</script>""",
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        finalUrl = embed2
                    )
                    else -> null
                }
            }

            override suspend fun probeStreamUrl(url: String, headers: Map<String, String>, expectDirectMedia: Boolean): StreamProbeResult {
                return StreamProbeResult(reachable = true, statusCode = 200, contentType = "application/vnd.apple.mpegurl")
            }
        }

        val item = CatalogMediaItem(
            id = "custom_1",
            title = "Inception",
            posterUrl = "",
            detailUrl = detailUrl,
            sourceId = "custom_micustomsite",
            sourceName = "MiSitio",
            category = "Personalizada",
            mediaType = MediaType.MOVIE
        )
        val detail = WebCatalogExtractor(fakeFetcher).extractMediaDetail(item).getOrThrow()
        assertTrue(
            "Expected direct streams recovered despite Cloudflare challenge and root canonical, got: ${detail.streams}",
            detail.streams.any { it.isDirectMedia && it.url == m3u8From1 } &&
                detail.streams.any { it.isDirectMedia && it.url == m3u8From2 }
        )
    }

    @Test
    fun `verifyAndFilterPlayableStreams exits immediately once 2 direct streams verify without blocking on slow backup hosts`() = runBlocking {
        val fast1 = ExtractedStream("Fast 1", "https://fast1.example/master.m3u8", isDirectMedia = true)
        val fast2 = ExtractedStream("Fast 2", "https://fast2.example/master.m3u8", isDirectMedia = true)
        val slowBackup = ExtractedStream("Slow Backup", "https://slow.example/master.m3u8", isDirectMedia = true)

        val slowFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(url: String, headers: Map<String, String>, expectDirectMedia: Boolean): StreamProbeResult {
                return if (url.contains("slow.example")) {
                    delay(4_500L)
                    StreamProbeResult(reachable = true, statusCode = 200)
                } else {
                    delay(40L)
                    StreamProbeResult(reachable = true, statusCode = 200, contentType = "application/vnd.apple.mpegurl")
                }
            }
        }

        val startMs = System.currentTimeMillis()
        val verified = VideoStreamExtractor(slowFetcher).verifyAndFilterPlayableStreams(
            streams = listOf(fast1, fast2, slowBackup),
            pageUrl = "https://custom.example/pelicula/demo"
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Expected CineCalidad-speed early exit (<1200ms), took ${elapsedMs}ms", elapsedMs < 1_200L)
        assertEquals("All 3 options (2 verified + 1 unprobed slow backup) must remain available", 3, verified.size)
        assertTrue(verified.first { it.url == fast1.url }.isVerified)
        assertTrue(verified.first { it.url == fast2.url }.isVerified)
    }

    @Test
    fun `CloudDirectExtractionEngine resolveFastestDirectStreams returns almost immediately after first direct hit`() = runBlocking {
        val fastEmbed = ExtractedStream("Fast Embed", "https://fast-embed.example/e/1", isDirectMedia = false)
        val slowEmbed = ExtractedStream("Slow Embed", "https://slow-embed.example/e/2", isDirectMedia = false)
        val directHls = "https://cdn-fast.example/hls/master.m3u8"

        val fetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                return when (url) {
                    fastEmbed.url -> FetchedHttpResponse(
                        finalUrl = fastEmbed.url,
                        code = 200,
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        body = """<script>var file="$directHls";</script>"""
                    )
                    slowEmbed.url -> {
                        delay(3_000L)
                        FetchedHttpResponse(
                            finalUrl = slowEmbed.url,
                            code = 200,
                            headers = mapOf("Content-Type" to listOf("text/html")),
                            body = """<script>var file="https://cdn-slow.example/hls/master.m3u8";</script>"""
                        )
                    }
                    else -> null
                }
            }
        }

        val startMs = System.currentTimeMillis()
        val resolved = com.streamnext.app.data.extractor.CloudDirectExtractionEngine(fetcher).resolveFastestDirectStreams(
            candidates = listOf(fastEmbed, slowEmbed),
            detailUrl = "https://custom.example/pelicula/demo",
            maxRaced = 2
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Expected instant startup race (<450ms), took ${elapsedMs}ms", elapsedMs < 450L)
        assertTrue("Expected resolved direct stream $directHls, got $resolved", resolved.any { it.isDirectMedia && it.url == directHls })
    }
}
