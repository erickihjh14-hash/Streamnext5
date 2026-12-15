package com.streamnext.app.data.extractor

import com.streamnext.app.player.FusedVisualPostProcessShaderProgram
import com.streamnext.app.player.NativeMediaIntegrityGuard
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalAutoPlayReliabilityTest {

    private class FakeWebPageFetcher(
        private val getPages: Map<String, String> = emptyMap(),
        private val postJsonResponses: Map<String, String> = emptyMap(),
        private val postFormResponses: Map<String, String> = emptyMap()
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String =
            getPages[url] ?: ""

        override suspend fun fetchWithHeaders(url: String, headers: Map<String, String>): String =
            getPages[url] ?: ""

        override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
            val body = getPages[url] ?: return null
            return FetchedHttpResponse(
                code = 200,
                body = body,
                headers = mapOf("Content-Type" to listOf("text/html; charset=utf-8")),
                finalUrl = url
            )
        }

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String = postFormResponses[url] ?: ""

        override suspend fun postJson(
            url: String,
            jsonBody: String,
            headers: Map<String, String>,
            csrfCookieUrl: String?
        ): String = postJsonResponses[url] ?: ""

        override suspend fun probeStreamUrl(
            url: String,
            headers: Map<String, String>,
            expectDirectMedia: Boolean
        ): StreamProbeResult = StreamProbeResult(
            reachable = true,
            statusCode = 200,
            contentType = if (url.contains(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp4",
            latencyMs = 15L,
            isHardDead = false
        )

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? = null
    }

    @Test
    fun isLikelyWebPageNotEmbed_allowsToroPlayAndSameHostPlayerWrappers_rejectsDetailPages() {
        val detailUrl = "https://pelisplus.example/pelicula/inception-2010/"

        // Legitimate ToroPlay / same-host player wrappers MUST be allowed
        assertFalse(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                "https://pelisplus.example/?trembed=0&trid=12345&trtype=1",
                detailUrl
            )
        )
        assertFalse(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                "https://pelisplus.example/ir/goto.php?v=abc123",
                detailUrl
            )
        )
        assertFalse(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                "https://pelisplus.example/embed.php?id=999",
                detailUrl
            )
        )

        // Actual homepage / detail / catalog pages MUST still be rejected
        assertTrue(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                "https://pelisplus.example/",
                detailUrl
            )
        )
        assertTrue(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                detailUrl,
                detailUrl
            )
        )
        assertTrue(
            VideoStreamExtractor.isLikelyWebPageNotEmbed(
                "https://pelisplus.example/pelicula/otra-pelicula/",
                detailUrl
            )
        )
    }

    @Test
    fun extractStreams_resolvesToroPlayEscapedIframeToDirectHls() = runBlocking {
        val pageUrl = "https://pelisflix.example/pelicula/matrix/"
        val trembedUrl = "https://pelisflix.example/?trembed=0&trid=555&trtype=1"
        val hostEmbedUrl = "https://streamwish.example/e/matrix123"
        val directM3u8 = "https://cdn.streamwish.example/hls/matrix/master.m3u8"

        val mainHtml = """
            <html><body>
              <div class="TPlayerTb" id="Opt1">
                &lt;iframe src="$trembedUrl" frameborder="0" allowfullscreen&gt;&lt;/iframe&gt;
              </div>
            </body></html>
        """.trimIndent()

        val trembedHtml = """
            <html><body>
              <iframe src="$hostEmbedUrl"></iframe>
            </body></html>
        """.trimIndent()

        val hostHtml = """
            <html><body>
              <script>var sources = [{file: "$directM3u8"}];</script>
            </body></html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(
            FakeWebPageFetcher(
                getPages = mapOf(
                    trembedUrl to trembedHtml,
                    hostEmbedUrl to hostHtml
                )
            )
        )

        val streams = extractor.extractStreams(
            doc = Jsoup.parse(mainHtml, pageUrl),
            rawHtml = mainHtml,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(
            "Expected direct HLS stream extracted from ToroPlay escaped iframe, got: $streams",
            streams.any { it.isDirectMedia && it.url == directM3u8 }
        )
    }

    @Test
    fun extractStreams_resolvesEmbed69ApiDecryptToDirectStream() = runBlocking {
        val pageUrl = "https://cuevana.example/pelicula/dune/"
        val embed69Url = "https://embed69.org/f/tt1160419"
        val decryptedHostUrl = "https://filemoon.sx/e/dune4k"
        val directM3u8 = "https://cdn.filemoon.sx/hls/dune4k/index.m3u8"

        val mainHtml = """
            <html><body>
              <div class="pframe"><iframe src="$embed69Url"></iframe></div>
            </body></html>
        """.trimIndent()

        val embed69Html = """
            <html><body>
              <script>
                let dataLink = [{"video_language":"LAT","sortedEmbeds":[{"servername":"filemoon","link":"U2FsdGVkX19EncryptedBlobPayload123456"}]}];
              </script>
            </body></html>
        """.trimIndent()

        val decryptJson = """
            {"success":true,"links":[{"link":"$decryptedHostUrl"}]}
        """.trimIndent()

        val hostHtml = """
            <html><body>
              <script>player.setup({sources:[{file:"$directM3u8"}]});</script>
            </body></html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(
            FakeWebPageFetcher(
                getPages = mapOf(
                    embed69Url to embed69Html,
                    decryptedHostUrl to hostHtml
                ),
                postJsonResponses = mapOf(
                    "https://embed69.org/api/decrypt" to decryptJson
                )
            )
        )

        val streams = extractor.extractStreams(
            doc = Jsoup.parse(mainHtml, pageUrl),
            rawHtml = mainHtml,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(
            "Expected Embed69 /api/decrypt to yield direct HLS stream, got: $streams",
            streams.any { it.isDirectMedia && it.url == directM3u8 }
        )
    }

    @Test
    fun extractStreams_resolvesDameDameHoyBridgeToDirectMp4() = runBlocking {
        val pageUrl = "https://poseidonhd.example/pelicula/avatar/"
        val bridgeUrl = "https://damedamehoy.xyz/embed.html#abc123xyz99"
        val directMp4 = "https://cdn.damedamehoy.xyz/video/avatar-1080p.mp4"

        val mainHtml = """
            <html><body>
              <ul class="servers">
                <li data-option="$bridgeUrl">Servidor Latino</li>
              </ul>
            </body></html>
        """.trimIndent()

        val detailsJson = """{"status":200,"file":"$directMp4"}"""

        val extractor = VideoStreamExtractor(
            FakeWebPageFetcher(
                postFormResponses = mapOf(
                    "https://damedamehoy.xyz/details.php?v=abc123xyz99" to detailsJson
                )
            )
        )

        val streams = extractor.extractStreams(
            doc = Jsoup.parse(mainHtml, pageUrl),
            rawHtml = mainHtml,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(
            "Expected DameDameHoy bridge + universal data-option to yield direct MP4, got: $streams",
            streams.any { it.isDirectMedia && it.url == directMp4 }
        )
    }

    @Test
    fun detectProbeDamageReason_doesNotFlagHeadZeroContentLengthAsCorrupt() {
        // Common CDN response to HTTP HEAD: 200 OK, Content-Type: video/mp4, Content-Length: 0
        val headZeroResult = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example/movie.mp4",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "video/mp4",
            contentLengthBytes = 0L,
            payloadPreview = "",
            isPartialRangeResponse = false
        )
        assertNull("HEAD with Content-Length: 0 must NOT falsely delete a working MP4", headZeroResult)

        // Confirmed tiny binary (e.g. 2 KB error stub) MUST still be caught
        val confirmedTinyResult = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example/movie.mp4",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "video/mp4",
            contentLengthBytes = 2048L,
            payloadPreview = "tiny",
            isPartialRangeResponse = false
        )
        assertTrue(confirmedTinyResult != null)
    }

    @Test
    fun fusedMicroBloomShader_avoidsGlslBuiltinStepVariableCollision() {
        val shader = FusedVisualPostProcessShaderProgram.MICRO_BLOOM_EXTRACT_SHADER
        assertFalse(
            "MICRO_BLOOM_EXTRACT_SHADER must not declare a variable named 'step' (collides with GLSL ES 1.00 step() built-in)",
            Regex("""\bvec2\s+step\b""").containsMatchIn(shader)
        )
        assertTrue(shader.contains("vec2 texStep"))
    }
}
