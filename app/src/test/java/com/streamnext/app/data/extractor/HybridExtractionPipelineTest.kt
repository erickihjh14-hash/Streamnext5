package com.streamnext.app.data.extractor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.core.AppNetworkOptimizer
import com.streamnext.app.core.RelayMode
import com.streamnext.app.player.BloomShaderProgram
import com.streamnext.app.player.DlssShaderProgram
import com.streamnext.app.player.HdrShaderProgram
import com.streamnext.app.player.MotionBlurShaderProgram
import com.streamnext.app.player.MotionInterpolationShaderProgram
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.Security
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HybridExtractionPipelineTest {

    @Before
    fun setUp() {
        HostHealthTracker.clear()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        AppNetworkOptimizer.setRelayConfig(ctx, "", RelayMode.FALLBACK_ONLY)
    }

    @After
    fun tearDown() {
        HostHealthTracker.clear()
    }

    @Test
    fun nativeJsSandbox_evaluatesStringConcatAndAtobExpressionsSafely() {
        val concatResult = NativeJsSandbox.evalStringExpression(
            "'//strtape.com/get_video?id=' + ('xyz123abc'.substring(3)) + '&token=ok'"
        )
        assertEquals("//strtape.com/get_video?id=123abc&token=ok", concatResult)

        // Base64 of "https://cdn.example.com/hls/master.m3u8"
        val atobResult = NativeJsSandbox.evalStringExpression(
            "atob('aHR0cHM6Ly9jZG4uZXhhbXBsZS5jb20vaGxzL21hc3Rlci5tM3U4')"
        )
        assertEquals("https://cdn.example.com/hls/master.m3u8", atobResult)
    }

    @Test
    fun nativeJsSandbox_extractsEvalDomJwplayerAndHlsFromObfuscatedScripts() {
        val script = """
            eval('var _secret = "https://edge1.examplecdn.net/stream/index.m3u8";');
            document.getElementById('botlink').innerHTML = '//streamtape.com/get_video?id=' + ('ab_TOKEN_99'.slice(3));
            jwplayer('player').setup({
                sources: [{ file: 'https://edge2.examplecdn.net/720p/video.mp4', label: '720p' }]
            });
            var h = new Hls();
            h.loadSource('https://edge3.examplecdn.net/live/playlist.m3u8');
        """.trimIndent()

        val extracted = NativeJsSandbox.extractFromObfuscatedScript(script)
        assertTrue(extracted.any { it.contains("https://edge1.examplecdn.net/stream/index.m3u8") })
        assertTrue(extracted.any { it.contains("//streamtape.com/get_video?id=TOKEN_99") })
        assertTrue(extracted.any { it.contains("https://edge2.examplecdn.net/720p/video.mp4") })
        assertTrue(extracted.any { it.contains("https://edge3.examplecdn.net/live/playlist.m3u8") })
    }

    @Test
    fun nativeJsSandbox_blocksJavaClassAccessAndHaltsInfiniteLoops() {
        val blockedJava = NativeJsSandbox.evalStringExpression("java.lang.System.getenv('PATH')")
        assertNull(blockedJava)

        val t0 = System.currentTimeMillis()
        val loopOut = NativeJsSandbox.extractFromObfuscatedScript(
            "while (true) { var x = 1 + 1; } document.getElementById('a').innerHTML = 'unreachable';"
        )
        val elapsed = System.currentTimeMillis() - t0
        assertFalse(loopOut.contains("unreachable"))
        assertTrue("Sandbox must terminate runaway script fast (took ${elapsed}ms)", elapsed < 2_500L)
    }

    @Test
    fun localStreamProxy_rewritesM3u8ManifestKeysMapsMediaAndSegments() {
        val manifest = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Latino",URI="audio/es_lat.m3u8"
            #EXT-X-KEY:METHOD=AES-128,URI="/keys/enc.key",IV=0x00000001
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            seg_001.ts?token=abc
            #EXTINF:4.0,
            https://cdn2.otherdomain.net/chunks/seg_002.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val proxyBase = "http://127.0.0.1:45678"
        val token = "testtoken123"
        val baseUrl = "https://media.examplecdn.com/hls/v1/playlist.m3u8?auth=99"

        val rewritten = LocalStreamProxyServer.rewriteM3u8Manifest(
            playlistText = manifest,
            baseUrl = baseUrl,
            token = token,
            proxyBaseUrl = proxyBase
        )

        val expectedAudio = "$proxyBase/sub/$token/${LocalStreamProxyServer.encodeUrlSafeBase64("https://media.examplecdn.com/hls/v1/audio/es_lat.m3u8")}"
        val expectedKey = "$proxyBase/sub/$token/${LocalStreamProxyServer.encodeUrlSafeBase64("https://media.examplecdn.com/keys/enc.key")}"
        val expectedMap = "$proxyBase/sub/$token/${LocalStreamProxyServer.encodeUrlSafeBase64("https://media.examplecdn.com/hls/v1/init.mp4")}"
        val expectedSeg1 = "$proxyBase/sub/$token/${LocalStreamProxyServer.encodeUrlSafeBase64("https://media.examplecdn.com/hls/v1/seg_001.ts?token=abc")}"
        val expectedSeg2 = "$proxyBase/sub/$token/${LocalStreamProxyServer.encodeUrlSafeBase64("https://cdn2.otherdomain.net/chunks/seg_002.ts")}"

        assertTrue(rewritten.contains("URI=\"$expectedAudio\""))
        assertTrue(rewritten.contains("URI=\"$expectedKey\""))
        assertTrue(rewritten.contains("URI=\"$expectedMap\""))
        assertTrue(rewritten.contains(expectedSeg1))
        assertTrue(rewritten.contains(expectedSeg2))

        val decoded = LocalStreamProxyServer.decodeUrlSafeBase64(
            expectedSeg1.substringAfter("/sub/$token/")
        )
        assertEquals("https://media.examplecdn.com/hls/v1/seg_001.ts?token=abc", decoded)
    }

    @Test
    fun localStreamProxy_servesLiveM3u8And206PartialByteRangePreservingHeaders() {
        val proxy = LocalStreamProxyServer()
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val mockCdn = ServerSocket(0, 16, loopback)
        val seenHeaders = mutableListOf<String>()

        val cdnThread = thread(isDaemon = true) {
            while (!mockCdn.isClosed) {
                val sock = runCatching { mockCdn.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLines = mutableListOf<String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            reqLines.add(line)
                        }
                        synchronized(seenHeaders) {
                            seenHeaders.addAll(reqLines)
                        }
                        val first = reqLines.firstOrNull().orEmpty()
                        val out = s.getOutputStream()
                        when {
                            first.contains("/master.m3u8") -> {
                                val m3u8 = "#EXTM3U\n#EXTINF:4.0,\nchunk_0.ts\n"
                                val bytes = m3u8.toByteArray(Charsets.UTF_8)
                                val head = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${bytes.size}\r\n\r\n"
                                out.write(head.toByteArray(Charsets.ISO_8859_1))
                                out.write(bytes)
                                out.flush()
                            }
                            first.contains("/chunk_0.ts") -> {
                                val hasRange = reqLines.any { it.startsWith("Range:", ignoreCase = true) }
                                val payload = "0123456789".toByteArray(Charsets.ISO_8859_1)
                                val resp = if (hasRange) {
                                    val sub = payload.sliceArray(2..5)
                                    val head = "HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp2t\r\nContent-Range: bytes 2-5/10\r\nContent-Length: ${sub.size}\r\n\r\n"
                                    head.toByteArray(Charsets.ISO_8859_1) + sub
                                } else {
                                    val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nContent-Length: ${payload.size}\r\n\r\n"
                                    head.toByteArray(Charsets.ISO_8859_1) + payload
                                }
                                out.write(resp)
                                out.flush()
                            }
                            else -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
                                out.flush()
                            }
                        }
                    }
                }
            }
        }

        try {
            val cdnPort = mockCdn.localPort
            val upstreamM3u8 = "http://127.0.0.1:$cdnPort/hls/master.m3u8"
            val proxiedUrl = proxy.registerStream(
                upstreamUrl = upstreamM3u8,
                headers = mapOf(
                    "Referer" to "https://vidhide.example/",
                    "Cookie" to "cf_clearance=demo_cookie_123"
                )
            )
            assertTrue(proxiedUrl.startsWith("http://127.0.0.1:"))

            val client = OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()

            val m3u8Text = client.newCall(Request.Builder().url(proxiedUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                resp.body?.string().orEmpty()
            }
            val rewrittenChunkLine = m3u8Text.lines().firstOrNull { it.startsWith("http://127.0.0.1:") }
            assertNotNull("Expected rewritten proxy sub-URL in M3U8", rewrittenChunkLine)

            val chunkReq = Request.Builder()
                .url(rewrittenChunkLine!!)
                .header("Range", "bytes=2-5")
                .build()
            client.newCall(chunkReq).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 2-5/10", resp.header("Content-Range"))
                assertEquals("2345", resp.body?.string())
            }

            synchronized(seenHeaders) {
                assertTrue(seenHeaders.any { it.equals("Referer: https://vidhide.example/", ignoreCase = true) })
                assertTrue(seenHeaders.any { it.contains("cf_clearance=demo_cookie_123") })
            }
        } finally {
            proxy.stop()
            runCatching { mockCdn.close() }
            cdnThread.interrupt()
        }
    }

    @Test
    fun appNetworkOptimizer_buildsAndValidatesRelayUrlsProperly() {
        assertTrue(AppNetworkOptimizer.isValidRelayBaseUrl("https://my-worker.workers.dev"))
        assertTrue(AppNetworkOptimizer.isValidRelayBaseUrl("https://relay.example.com/proxy?url={url}"))
        assertFalse(AppNetworkOptimizer.isValidRelayBaseUrl("ftp://invalid-scheme.com"))
        assertFalse(AppNetworkOptimizer.isValidRelayBaseUrl(""))

        val target = "https://vidhide.example/embed/abc?token=1"
        val queryRelay = AppNetworkOptimizer.buildRelayTargetUrl("https://my-worker.workers.dev", target)
        assertNotNull(queryRelay)
        assertTrue(queryRelay!!.startsWith("https://my-worker.workers.dev?url=https%3A%2F%2Fvidhide.example"))

        val templateRelay = AppNetworkOptimizer.buildRelayTargetUrl("https://relay.example.com/fetch?u={url}&fast=1", target)
        assertNotNull(templateRelay)
        assertTrue(templateRelay!!.startsWith("https://relay.example.com/fetch?u=https%3A%2F%2Fvidhide.example"))
        assertTrue(templateRelay.endsWith("&fast=1"))

        // Never wrap local loopback streams into external relay
        assertNull(AppNetworkOptimizer.buildRelayTargetUrl("https://my-worker.workers.dev", "http://127.0.0.1:9999/stream/abc"))
    }

    @Test
    fun hostHealthTracker_scoresHealthyHostsUpAndCoolsDownBrokenHosts() {
        val goodHost = "https://fast-vidhide.example/e/movie1"
        val brokenHost = "https://dead-mirror.example/e/movie1"

        HostHealthTracker.recordSuccess(goodHost, latencyMs = 180L)
        HostHealthTracker.recordSuccess(goodHost, latencyMs = 220L)

        HostHealthTracker.recordFailure(brokenHost, httpCode = 403)
        HostHealthTracker.recordFailure(brokenHost, httpCode = 502)

        assertFalse(HostHealthTracker.isInCooldown(goodHost))
        assertTrue(HostHealthTracker.isInCooldown(brokenHost))

        val goodBonus = HostHealthTracker.healthScoreBonus(goodHost)
        val brokenPenalty = HostHealthTracker.healthScoreBonus(brokenHost)
        assertTrue("Healthy fast host should gain positive score ($goodBonus)", goodBonus > 0)
        assertTrue("Degraded host in cooldown should get negative penalty ($brokenPenalty)", brokenPenalty < 0)

        val goodPriority = VideoStreamExtractor.serverCandidatePriorityScore("VidHide", goodHost)
        val brokenPriority = VideoStreamExtractor.serverCandidatePriorityScore("VidHide", brokenHost)
        assertTrue(goodPriority > brokenPriority)
    }

    @Test
    fun localStreamProxy_survivesAbruptClientDisconnectMidStreamWithoutCrashingWorker() {
        val proxy = LocalStreamProxyServer()
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val mockCdn = ServerSocket(0, 16, loopback)
        val uncaughtOnProxyWorker = AtomicReference<Throwable?>(null)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (thread.name.contains("LocalProxy") || thread.name.contains("ProxyAccept")) {
                uncaughtOnProxyWorker.set(throwable)
            } else {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }

        val cdnThread = thread(isDaemon = true) {
            while (!mockCdn.isClosed) {
                val sock = runCatching { mockCdn.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        sock.use { s ->
                            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val out = s.getOutputStream()
                            val totalBytes = 512 * 1024
                            val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: $totalBytes\r\n\r\n"
                            out.write(head.toByteArray(Charsets.ISO_8859_1))
                            val chunk = ByteArray(16 * 1024) { 0x5A }
                            repeat(totalBytes / chunk.size) {
                                out.write(chunk)
                                out.flush()
                                Thread.sleep(15)
                            }
                        }
                    }
                }
            }
        }

        try {
            val proxiedUrl = proxy.registerStream(
                upstreamUrl = "http://127.0.0.1:${mockCdn.localPort}/video.mp4",
                headers = emptyMap()
            )
            val port = proxy.listeningPort
            assertTrue(port > 0)
            val path = proxiedUrl.substringAfter("127.0.0.1:$port")

            // Simulate ExoPlayer seeking/canceling mid-stream by abruptly closing socket after reading headers
            Socket("127.0.0.1", port).use { s ->
                s.getOutputStream().write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val buf = ByteArray(256)
                s.getInputStream().read(buf)
            }
            Thread.sleep(200)
            assertNull("Proxy worker must catch Broken Pipe cleanly", uncaughtOnProxyWorker.get())

            // Verify proxy still serves subsequent healthy requests cleanly
            val client = OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            client.newCall(Request.Builder().url(proxiedUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(512 * 1024, resp.body?.bytes()?.size)
            }
            assertNull(uncaughtOnProxyWorker.get())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            proxy.stop()
            runCatching { mockCdn.close() }
            cdnThread.interrupt()
        }
    }

    @Test
    fun localStreamProxy_ensureStartedIsSafeFromMainThreadUnderRobolectric() {
        val proxy = LocalStreamProxyServer()
        try {
            assertTrue(proxy.ensureStarted())
            assertTrue(proxy.listeningPort > 0)
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun defaultWebPageFetcher_initializesWithoutMutatingGlobalSecurityProviders() {
        val beforeFirstProvider = Security.getProviders().firstOrNull()?.name
        val beforeConscryptCount = Security.getProviders().count { it.name.equals("Conscrypt", ignoreCase = true) }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fetcher = DefaultWebPageFetcher(ctx)
        assertNotNull(fetcher.client)
        val afterProviders = Security.getProviders().map { it.name }
        val afterConscryptCount = afterProviders.count { it.equals("Conscrypt", ignoreCase = true) }
        assertEquals(
            "Provider #1 must remain unchanged to avoid Firebase/Play Services/Android OpenSSL collisions",
            beforeFirstProvider,
            afterProviders.firstOrNull()
        )
        assertEquals(
            "DefaultWebPageFetcher must not register a global Conscrypt provider",
            beforeConscryptCount,
            afterConscryptCount
        )
    }

    @Test
    fun videoEnhancementShaders_useGuardedPrecisionForLowEndGpus() {
        val shaders = listOf(
            MotionInterpolationShaderProgram.FLOW_FIELD_FRAGMENT_SHADER,
            MotionInterpolationShaderProgram.OPTICAL_FLOW_INTERP_FRAGMENT_SHADER,
            MotionBlurShaderProgram.MB_FLOW_FRAGMENT_SHADER,
            MotionBlurShaderProgram.FRAGMENT_SHADER,
            BloomShaderProgram.BLOOM_PREFILTER_FRAGMENT_SHADER,
            BloomShaderProgram.FRAGMENT_SHADER,
            DlssShaderProgram.FRAGMENT_SHADER,
            HdrShaderProgram.FRAGMENT_SHADER
        )
        shaders.forEach { glsl ->
            assertTrue("Shader using highp must guard with GL_FRAGMENT_PRECISION_HIGH", glsl.contains("#ifdef GL_FRAGMENT_PRECISION_HIGH"))
            assertTrue("Shader must provide mediump fallback", glsl.contains("precision mediump float;"))
        }
    }
}
