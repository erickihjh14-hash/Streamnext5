package com.streamnext.app.data.extractor

import android.util.Base64
import com.streamnext.app.data.model.ExtractedStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudDirectExtractionEngineTest {

    private class FakeCloudFetcher(
        private val responses: Map<String, String> = emptyMap(),
        private val delayedResponses: Map<String, Pair<Long, String>> = emptyMap(),
        private val requestCounter: AtomicInteger = AtomicInteger(0)
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            requestCounter.incrementAndGet()
            delayedResponses[url]?.let { (ms, body) ->
                delay(ms)
                return body
            }
            return responses[url].orEmpty()
        }

        override suspend fun fetchWithHeaders(url: String, headers: Map<String, String>): String {
            requestCounter.incrementAndGet()
            delayedResponses[url]?.let { (ms, body) ->
                delay(ms)
                return body
            }
            return responses[url].orEmpty()
        }

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String {
            requestCounter.incrementAndGet()
            return responses[url].orEmpty()
        }

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? = null
    }

    @Before
    fun setUp() {
        ResolvedStreamCache.init(RuntimeEnvironment.getApplication())
        ResolvedStreamCache.clearForTests()
    }

    @After
    fun tearDown() {
        ResolvedStreamCache.clearForTests()
    }

    @Test
    fun cloudStorageResolvers_extractPixeldrainGdriveDropboxMediaFireAndArchiveDirectly() = runBlocking {
        val fetcher = FakeCloudFetcher(
            responses = mapOf(
                "https://pixeldrain.com/api/file/AbCd1234/info" to """{"success":true,"name":"movie.mp4"}""",
                "https://drive.google.com/uc?export=download&id=1AbCdEfGhIjKlMnOpQrStUvWxYz" to
                    """<html><body><form action="https://drive.usercontent.google.com/download"><input name="confirm" value="tok99"/></form></body></html>""",
                "https://www.mediafire.com/file/mf777/pelicula.mp4/file" to
                    """<html><body><a id="downloadButton" href="https://download1500.mediafire.com/direct/pelicula.mp4">Download</a></body></html>""",
                "https://archive.org/metadata/classic_cinema_1080" to
                    """{"files":[{"name":"thumb.jpg","size":"12000"},{"name":"sample_clip.mp4","size":"500000"},{"name":"feature_film.mp4","size":"980000000"}]}"""
            )
        )
        val engine = CloudDirectExtractionEngine(fetcher)

        val pd = engine.tryExtractDirectByProtocol("https://pixeldrain.com/u/AbCd1234", "https://web.test/", "PD")
        assertTrue(pd.any { it.url == "https://pixeldrain.com/api/file/AbCd1234?download" && it.isDirectMedia })

        val db = engine.tryExtractDirectByProtocol("https://www.dropbox.com/s/xyz/video.mp4?dl=0", "https://web.test/", "DB")
        assertTrue(db.any { it.url.contains("raw=1") && it.isDirectMedia })

        val gd = engine.tryExtractDirectByProtocol("https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view", "https://web.test/", "GD")
        assertTrue(gd.any { it.url.contains("drive.usercontent.google.com/download") && it.url.contains("confirm=tok99") && it.isDirectMedia })

        val mf = engine.tryExtractDirectByProtocol("https://www.mediafire.com/file/mf777/pelicula.mp4/file", "https://web.test/", "MF")
        assertTrue(mf.any { it.url == "https://download1500.mediafire.com/direct/pelicula.mp4" && it.isDirectMedia })

        val arch = engine.tryExtractDirectByProtocol("https://archive.org/details/classic_cinema_1080", "https://web.test/", "AR")
        assertTrue(arch.any { it.url == "https://archive.org/download/classic_cinema_1080/feature_film.mp4" && it.isDirectMedia })
        assertFalse(arch.any { it.url.contains("sample_clip") })
    }

    @Test
    fun modernEmbedApis_extractMegaCloudEmbedSuAndVidSrcDirectly() = runBlocking {
        val srvJson = Base64.encodeToString("""[{"hash":"srvHash01","name":"viper"}]""".toByteArray(), Base64.NO_WRAP)
        val vConfigJson = Base64.encodeToString("""{"hash":"$srvJson"}""".toByteArray(), Base64.NO_WRAP)
        val fetcher = FakeCloudFetcher(
            responses = mapOf(
                "https://megacloud.tv/embed-2/v2/e-1/getSources?id=mc999" to
                    """{"sources":[{"file":"https://cdn.megacloud.tv/hls/mc999/master.m3u8"}],"tracks":[{"file":"https://cdn.megacloud.tv/subs/es.vtt","label":"Español","kind":"captions"}]}""",
                "https://embed.su/embed/movie/tt0133093" to
                    """<html><body><script>window.vConfig = JSON.parse(atob("$vConfigJson"));</script></body></html>""",
                "https://embed.su/api/e/srvHash01" to
                    """{"source":"https://cdn.embed.su/hls/matrix/index.m3u8","subtitles":[{"url":"https://cdn.embed.su/sub/es.vtt","label":"Spanish"}]}""",
                "https://vidsrc.xyz/embed/movie/tt0133093" to
                    """<html><body><div class="server" data-hash="h123456">Server 1</div></body></html>""",
                "https://vidsrc.xyz/rcp/h123456" to
                    """<html><body><script>var src = "/prorcp/p987654";</script></body></html>""",
                "https://vidsrc.xyz/prorcp/p987654" to
                    """<html><body><script>new Playerjs({file:"[1080p]https://cdn.vidsrc.xyz/1080/master.m3u8,[720p]https://cdn.vidsrc.xyz/720/master.m3u8"});</script></body></html>"""
            )
        )
        val engine = CloudDirectExtractionEngine(fetcher)

        val mega = engine.tryExtractDirectByProtocol("https://megacloud.tv/embed-2/e-1/mc999?z=", "https://cine.test/", "Mega")
        assertTrue(mega.any { it.url == "https://cdn.megacloud.tv/hls/mc999/master.m3u8" && it.isDirectMedia })
        assertTrue(mega.first().subtitleTracks.any { it.url == "https://cdn.megacloud.tv/subs/es.vtt" })

        val embedSu = engine.tryExtractDirectByProtocol("https://embed.su/embed/movie/tt0133093", "https://cine.test/", "EmbedSu")
        assertTrue(embedSu.any { it.url == "https://cdn.embed.su/hls/matrix/index.m3u8" && it.isDirectMedia })
        assertTrue(embedSu.first().subtitleTracks.any { it.url == "https://cdn.embed.su/sub/es.vtt" })

        val vidSrc = engine.tryExtractDirectByProtocol("https://vidsrc.xyz/embed/movie/tt0133093", "https://cine.test/", "VidSrc")
        assertTrue(vidSrc.any { it.url == "https://cdn.vidsrc.xyz/1080/master.m3u8" && it.isDirectMedia })
    }

    @Test
    fun nativeJsSandbox2_interceptsFetchXhrPlayerJsAndExecutesDynamicVideoApi() = runBlocking {
        val script = """
            var p = new Playerjs({file: "https://cdn.playerjs.test/direct.mp4"});
            var ep = "/api/source/dynamic77?token=" + atob("YWJj");
            fetch(ep, { method: "GET" });
        """.trimIndent()
        val res = NativeJsSandbox.extractWithInterceptedRequests(script)
        assertTrue(res.outputs.any { it.contains("https://cdn.playerjs.test/direct.mp4") })
        assertTrue(res.interceptedRequests.any { it.url == "/api/source/dynamic77?token=abc" && it.method == "GET" })

        val htmlWithFetchOnly = """
            <html><body>
              <script>
                var apiEndpoint = "/api/playlist/" + "movie55";
                fetch(apiEndpoint);
              </script>
            </body></html>
        """.trimIndent()
        val fetcher = FakeCloudFetcher(
            responses = mapOf(
                "https://streamhost.test/api/playlist/movie55" to """{"hls":"https://cdn.streamhost.test/movie55/master.m3u8"}"""
            )
        )
        val out = mutableListOf<ExtractedStream>()
        val seen = HashSet<String>()
        CloudDirectExtractionEngine(fetcher).extractFromPagePayload(
            pageUrl = "https://streamhost.test/e/movie55",
            refererUrl = "https://cineweb.test/",
            rawHtml = htmlWithFetchOnly,
            labelPrefix = "TestHost",
            useDesktopMode = true,
            out = out,
            seen = seen
        )
        assertTrue(out.any { it.url == "https://cdn.streamhost.test/movie55/master.m3u8" && it.isDirectMedia })
    }

    @Test
    fun resolvedStreamCache_returnsZeroNetworkHitAndInvalidatesBrokenUrl() = runBlocking {
        val calls = AtomicInteger(0)
        val embedUrl = "https://vidlink.pro/movie/tt0133093"
        val directUrl = "https://cdn.vidlink.pro/tt0133093/master.m3u8"
        val fetcher = FakeCloudFetcher(
            responses = mapOf(
                embedUrl to """<html><body><script>var stream = {"playlist":"$directUrl"};</script></body></html>"""
            ),
            requestCounter = calls
        )
        val extractor = VideoStreamExtractor(fetcher)

        val first = extractor.resolveSingleEmbedOption(embedUrl, "https://cine.test/", "VidLink")
        assertTrue(first.any { it.url == directUrl && it.isDirectMedia })
        val callsAfterFirst = calls.get()
        assertTrue(callsAfterFirst >= 1)

        val second = extractor.resolveSingleEmbedOption(embedUrl, "https://cine.test/", "VidLink")
        assertEquals(directUrl, second.first().url)
        assertEquals(callsAfterFirst, calls.get())

        ResolvedStreamCache.invalidateUrl(directUrl)
        assertTrue(ResolvedStreamCache.get(embedUrl).isEmpty())
    }

    @Test
    fun resolveFastestDirectStreams_racesEmbedsAndReturnsFastestDirectStreamWithoutWaitingForSlowEmbed() = runBlocking {
        val slowEmbed = ExtractedStream("SlowEmbed", "https://slowhost.test/e/1", isDirectMedia = false)
        val fastEmbed = ExtractedStream("FastEmbed", "https://vidsrc.xyz/embed/movie/tt9999999", isDirectMedia = false)
        val fetcher = FakeCloudFetcher(
            responses = mapOf(
                "https://vidsrc.xyz/embed/movie/tt9999999" to
                    """<html><body><script>var stream={"playlist":"https://cdn.fast.test/live/master.m3u8"};</script></body></html>"""
            ),
            delayedResponses = mapOf(
                "https://slowhost.test/e/1" to (5_000L to """<html><body><video src="https://cdn.slow.test/slow.mp4"/></body></html>""")
            )
        )
        val engine = CloudDirectExtractionEngine(fetcher)
        val results = engine.resolveFastestDirectStreams(
            candidates = listOf(slowEmbed, fastEmbed),
            detailUrl = "https://cine.test/",
            useDesktopMode = true,
            maxRaced = 2
        )
        assertTrue(results.any { it.url == "https://cdn.fast.test/live/master.m3u8" && it.isDirectMedia })
    }
}
