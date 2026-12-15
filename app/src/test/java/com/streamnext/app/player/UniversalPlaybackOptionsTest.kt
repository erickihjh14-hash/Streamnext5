package com.streamnext.app.player

import android.net.Uri
import com.streamnext.app.data.extractor.CloudDirectExtractionEngine
import com.streamnext.app.data.extractor.FetchedHttpResponse
import com.streamnext.app.data.extractor.LocalStreamProxyServer
import com.streamnext.app.data.extractor.NativeJsSandbox
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalPlaybackOptionsTest {

    @Test
    fun `LocalStreamProxyServer rewrites MPD BaseURL and preserves DASH templates`() {
        val mpdWithoutBase = """
            <?xml version="1.0" encoding="utf-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <SegmentTemplate initialization="init-${'$'}RepresentationID${'$'}.mp4" media="chunk-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s" />
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val rewrittenInjected = LocalStreamProxyServer.rewriteMpdManifest(
            mpdText = mpdWithoutBase,
            baseUrl = "https://cdn.example/vod/dash/manifest.mpd?token=xyz",
            token = "tok123",
            proxyBaseUrl = "http://127.0.0.1:8888"
        )
        assertTrue(
            "Expected injected <BaseURL> pointing through /sub/tok123/",
            rewrittenInjected.contains("<BaseURL>http://127.0.0.1:8888/sub/tok123/")
        )
        assertTrue(
            "Relative template variables must be preserved verbatim",
            rewrittenInjected.contains("""media="chunk-${'$'}RepresentationID${'$'}-${'$'}Number${'$'}.m4s"""")
        )

        val mpdWithExplicitBase = """
            <MPD><BaseURL>https://origin.cdn.example/media/720p/</BaseURL><SegmentTemplate media="https://other.cdn.example/seg/part-${'$'}Number${'$'}.m4s" /></MPD>
        """.trimIndent()
        val rewrittenExplicit = LocalStreamProxyServer.rewriteMpdManifest(
            mpdText = mpdWithExplicitBase,
            baseUrl = "https://cdn.example/vod/manifest.mpd",
            token = "tok456",
            proxyBaseUrl = "http://127.0.0.1:8888"
        )
        assertTrue(
            "Explicit <BaseURL> must be proxied",
            rewrittenExplicit.contains("<BaseURL>http://127.0.0.1:8888/sub/tok456/")
        )
        assertTrue(
            "Absolute template URL must split directory before '$' so ExoPlayer substitutes template suffix cleanly",
            rewrittenExplicit.contains("""/part-${'$'}Number${'$'}.m4s"""")
        )
    }

    @Test
    fun `LocalStreamProxyServer retries without Range after HTTP 416 and serves MPD plus relative DASH sub tail`() {
        val rangeAttempts = AtomicInteger(0)
        val noRangeHits = AtomicInteger(0)
        val subTailHit = AtomicInteger(0)
        val mpdPayload = """
            <?xml version="1.0" encoding="utf-8"?>
            <MPD type="static"><Period><AdaptationSet><SegmentTemplate media="seg-1.m4s" /></AdaptationSet></Period></MPD>
        """.trimIndent()

        val upstreamSocket = ServerSocket(0, 16, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val upstreamPort = upstreamSocket.localPort
        val upstreamThread = Thread {
            while (!upstreamSocket.isClosed) {
                val client = runCatching { upstreamSocket.accept() }.getOrNull() ?: break
                Thread {
                    client.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine().orEmpty()
                        var hasRange = false
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                hasRange = true
                            }
                        }
                        val path = reqLine.split(' ').getOrNull(1).orEmpty()
                        val out = s.getOutputStream()
                        when {
                            path.endsWith("/manifest.mpd") -> {
                                val bytes = mpdPayload.toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: application/dash+xml\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(bytes)
                            }
                            path.endsWith("/seg-1.m4s") -> {
                                subTailHit.incrementAndGet()
                                val bytes = "SEGMENTDATA".toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: video/iso.segment\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(bytes)
                            }
                            path.endsWith("/norange.mp4") && hasRange -> {
                                rangeAttempts.incrementAndGet()
                                val body = "Range Not Satisfiable".toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(body)
                            }
                            path.endsWith("/norange.mp4") && !hasRange -> {
                                noRangeHits.incrementAndGet()
                                val body = ByteArray(1024) { 0x41 }
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(body)
                            }
                        }
                        out.flush()
                    }
                }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }

        val proxy = LocalStreamProxyServer()
        try {
            assertTrue(proxy.ensureStarted())

            // 1. Range 416 automatic retry without Range header
            val mp4ProxyUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$upstreamPort/norange.mp4",
                headers = mapOf("Referer" to "https://embed.example/"),
                mimeHint = "video/mp4"
            )
            val mp4Conn = (URL(mp4ProxyUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=0-")
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(200, mp4Conn.responseCode)
            assertEquals(1024, mp4Conn.inputStream.readBytes().size)
            mp4Conn.disconnect()
            assertEquals(1, rangeAttempts.get())
            assertEquals(1, noRangeHits.get())

            // 2. MPD manifest rewriting + relative /sub/{token}/{b64}/seg-1.m4s segment fetch
            val mpdProxyUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:$upstreamPort/dash/manifest.mpd",
                headers = emptyMap(),
                mimeHint = "application/dash+xml"
            )
            val mpdConn = (URL(mpdProxyUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(200, mpdConn.responseCode)
            assertTrue(mpdConn.contentType.orEmpty().contains("dash+xml"))
            val rewrittenMpd = mpdConn.inputStream.bufferedReader().readText()
            mpdConn.disconnect()

            val basePrefix = Regex("""<BaseURL>([^<]+)</BaseURL>""").find(rewrittenMpd)?.groupValues?.getOrNull(1)
            assertNotNull("Expected rewritten <BaseURL> in MPD: $rewrittenMpd", basePrefix)
            val segUrl = Uri.parse(basePrefix!!).buildUpon().appendEncodedPath("seg-1.m4s").toString()
            val segConn = (URL(segUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            assertEquals(200, segConn.responseCode)
            assertEquals("SEGMENTDATA", segConn.inputStream.bufferedReader().readText())
            segConn.disconnect()
            assertEquals(1, subTailHit.get())
        } finally {
            proxy.stop()
            runCatching { upstreamSocket.close() }
            upstreamThread.interrupt()
        }
    }

    @Test
    fun `NativeJsSandbox executes nested eval and captures Plyr source setter plus array configs`() {
        val nestedEvalScript = """
            eval("eval(\"window.open('https://cdn.nested.example/vod/stream.m3u8?t=1');\")");
        """.trimIndent()
        val nestedOutputs = NativeJsSandbox.extractFromObfuscatedScript(nestedEvalScript)
        assertTrue(
            "Expected recursive eval + window.open to extract stream URL, got $nestedOutputs",
            nestedOutputs.any { it.contains("https://cdn.nested.example/vod/stream.m3u8?t=1") }
        )

        val plyrAndArrayScript = """
            var p = new Plyr('#player');
            p.source = {
              type: 'video',
              sources: [{ src: 'https://cdn.plyr.example/media/master.m3u8', type: 'application/x-mpegURL' }]
            };
            videojs('v1', [{ file: 'https://cdn.array.example/video/1080p.mp4' }]);
        """.trimIndent()
        val res = NativeJsSandbox.extractWithInterceptedRequests(plyrAndArrayScript)
        assertTrue(res.outputs.any { it.contains("https://cdn.plyr.example/media/master.m3u8") })
        assertTrue(res.outputs.any { it.contains("https://cdn.array.example/video/1080p.mp4") })
    }

    @Test
    fun `VideoStreamExtractor unescapes hex unicode tokens, distinguishes CDN fields vs webpages, and follows auto-submit forms`() {
        val escaped = """"https\x3a\x2f\x2fcdn.hex.example\x2fhls\x2fvideo.m3u8?a\u003d1\u0026b\x3d2""""
        val unescaped = VideoStreamExtractor.unescapeMediaPayload(escaped)
        assertTrue(
            "Expected decoded URL, got: [$unescaped]",
            unescaped.contains("https://cdn.hex.example/hls/video.m3u8?a=1&b=2")
        )

        // Extensionless CDN requires fromExplicitPlayerField = true AND real CDN/token markers
        assertFalse(VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl("https://player.example/playlist/12345", fromExplicitPlayerField = false))
        assertFalse(VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl("https://player.example/playlist/12345", fromExplicitPlayerField = true))
        assertFalse(VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl("https://vidhide.com/e/abc123", fromExplicitPlayerField = true))
        assertTrue(
            VideoStreamExtractor.isLikelyCdnOrDirectStreamUrl(
                "https://cdn.example/vod/asset123?token=abc&expire=999",
                fromExplicitPlayerField = true
            )
        )

        val formEmbedUrl = "https://hop.example/e/abc"
        val formTargetUrl = "https://hop.example/resolve"
        val directM3u8 = "https://cdn.hop.example/hls/final.m3u8"
        val formEmbedHtml = """
            <html><body>
            <form id="f" method="post" action="/resolve">
              <input type="hidden" name="id" value="abc" />
              <input type="hidden" name="token" value="xyz987" />
            </form>
            <script>document.getElementById('f').submit();</script>
            </body></html>
        """.trimIndent()
        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String =
                if (url == formEmbedUrl) formEmbedHtml else ""

            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? =
                if (url == formEmbedUrl) {
                    FetchedHttpResponse(
                        code = 200,
                        body = formEmbedHtml,
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        finalUrl = formEmbedUrl
                    )
                } else null

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String {
                return if (url == formTargetUrl && formParams["id"] == "abc" && formParams["token"] == "xyz987") {
                    """<script>jwplayer().setup({file: "$directM3u8"});</script>"""
                } else ""
            }

            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
        }

        val extracted = runBlocking {
            VideoStreamExtractor(fakeFetcher).resolveSingleEmbedOption(
                embedUrl = formEmbedUrl,
                refererUrl = "https://catalog.example/pelicula/demo",
                labelPrefix = "Hop Server"
            )
        }
        assertTrue(
            "Expected auto-submit form interstitial to resolve to $directM3u8, got $extracted",
            extracted.any { it.isDirectMedia && it.url == directM3u8 }
        )
    }

    @Test
    fun `CloudDirectExtractionEngine extracts extensionless JSON CDN, external player config JS, and AutoEmbed endpoints`() {
        runBlocking {
        val cdnExtensionless = "https://cdn.edge.example/stream/998877?token=validtok&expires=999999"
        val autoEmbedUrl = "https://player.autoembed.cc/embed/movie/tt1234567"
        val autoEmbedMirror = "https://mirror.autoembed.cc/api/source/tt1234567"
        val autoEmbedDirect = "https://hls.autoembedcdn.example/master/playlist.m3u8"
        val configPageUrl = "https://extjs.example/e/cfg1"
        val configScriptUrl = "https://extjs.example/js/player-config.js"
        val configDirect = "https://cdn.extjs.example/media/video.mp4"

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String =
                fetchWithHeaders(url, emptyMap())

            override suspend fun fetchWithHeaders(url: String, headers: Map<String, String>): String {
                return when (url) {
                    "https://api.example/sources.json" ->
                        """{"result":{"file":"$cdnExtensionless"}}"""
                    autoEmbedUrl ->
                        """<html><div data-server="$autoEmbedMirror"></div></html>"""
                    autoEmbedMirror ->
                        """{"sources":[{"file":"$autoEmbedDirect","label":"1080p"}]}"""
                    configScriptUrl ->
                        """window.__cfg = { file: "$configDirect" };"""
                    else -> ""
                }
            }

            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                return when (url) {
                    "https://api.example/sources.json" -> FetchedHttpResponse(
                        code = 200,
                        body = """{"result":{"file":"$cdnExtensionless"}}""",
                        headers = mapOf("Content-Type" to listOf("application/json")),
                        finalUrl = url
                    )
                    configPageUrl -> FetchedHttpResponse(
                        code = 200,
                        body = """<html><div id="player"></div><script src="/js/player-config.js"></script></html>""",
                        headers = mapOf("Content-Type" to listOf("text/html")),
                        finalUrl = url
                    )
                    else -> null
                }
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
        }

        val engine = CloudDirectExtractionEngine(fakeFetcher)

        // 1. Extensionless signed CDN in JSON result object
        val jsonStreams = engine.parseStandardSourcesJson(
            rawBody = """{"result":{"file":"$cdnExtensionless"}}""",
            refererUrl = "https://api.example/",
            originUrl = "https://api.example",
            label = "API"
        )
        assertTrue(jsonStreams.any { it.isDirectMedia && it.url == cdnExtensionless })

        // 2. External <script src=".../player-config.js"> resolved without WebView
        val outExtJs = mutableListOf<com.streamnext.app.data.model.ExtractedStream>()
        engine.extractFromPagePayload(
            pageUrl = configPageUrl,
            refererUrl = "https://extjs.example/",
            rawHtml = """<html><div id="player"></div><script src="/js/player-config.js"></script></html>""",
            labelPrefix = "ExtJS",
            useDesktopMode = true,
            out = outExtJs,
            seen = hashSetOf()
        )
        assertTrue(outExtJs.any { it.isDirectMedia && it.url == configDirect })

        // 3. Universal AutoEmbed resolver
        val autoEmbedResolved = engine.tryExtractDirectByProtocol(
            embedUrl = autoEmbedUrl,
            refererUrl = "https://player.autoembed.cc/",
            labelPrefix = "Universal"
        )
        assertTrue(
            "Expected AutoEmbed mirror chain to resolve $autoEmbedDirect, got $autoEmbedResolved",
            autoEmbedResolved.any { it.isDirectMedia && it.url == autoEmbedDirect }
        )
        }
    }
}
