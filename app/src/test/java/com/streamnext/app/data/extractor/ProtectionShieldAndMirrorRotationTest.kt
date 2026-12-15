package com.streamnext.app.data.extractor

import com.streamnext.app.core.AdBlockCategory
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ProtectionShieldAndMirrorRotationTest {

    @Before
    fun setUp() {
        ProtectionShieldManager.clearForTests()
        HostHealthTracker.clear()
    }

    @After
    fun tearDown() {
        ProtectionShieldManager.clearForTests()
        HostHealthTracker.clear()
    }

    @Test
    fun adblocker_blocksCategorizedAdsPopupsTrackersAndTracksLiveCounters() {
        val stateInitial = ProtectionShieldManager.stateFlow.value
        assertTrue(stateInitial.adBlockerEnabled)
        assertTrue(stateInitial.adBlockerStrictMode)
        assertEquals(0L, stateInitial.totalBlockedCount)

        assertTrue(AdBlockerRules.shouldBlockRequest("https://popads.net/click?id=99", isNavigation = true))
        assertTrue(AdBlockerRules.shouldBlockRequest("https://cdn.example.com/vast.xml?zone=1", isNavigation = false))
        assertTrue(AdBlockerRules.shouldBlockRequest("https://www.google-analytics.com/g/collect?v=2", isNavigation = false))
        assertFalse(AdBlockerRules.shouldBlockRequest("https://cdn.movies.example/hls/master.m3u8", isNavigation = false))

        val afterBlock = ProtectionShieldManager.stateFlow.value
        assertEquals(1L, afterBlock.blockedPopupsCount)
        assertEquals(1L, afterBlock.blockedAdsCount)
        assertEquals(1L, afterBlock.blockedTrackersCount)
        assertEquals(3L, afterBlock.totalBlockedCount)

        // Standard mode still blocks ads/popups while allowing general analytics trackers
        ProtectionShieldManager.setAdBlockerStrictMode(strict = false)
        assertFalse(AdBlockerRules.shouldBlockRequest("https://www.google-analytics.com/g/collect?v=2", isNavigation = false))
        assertTrue(AdBlockerRules.shouldBlockRequest("https://popcash.net/pop", isNavigation = true))
        assertTrue(AdBlockerRules.shouldBlockRequest("https://doubleclick.net/vast/preroll.xml", isNavigation = false))

        // Master OFF pauses request blocking, while pure isBlockedUrl still filters static extraction
        ProtectionShieldManager.setAdBlockerEnabled(enabled = false)
        assertFalse(AdBlockerRules.shouldBlockRequest("https://popads.net/click?id=100", isNavigation = true))
        assertTrue(AdBlockerRules.isBlockedUrl("https://popads.net/click?id=100"))

        ProtectionShieldManager.resetAdBlockerCounters()
        assertEquals(0L, ProtectionShieldManager.stateFlow.value.totalBlockedCount)
    }

    @Test
    fun antiRecaptcha_tracksCaptchaWalledHostsVerifiedSessionsAndPassiveIgnores() {
        val blockedUrl = "https://pelisplus.to/pelicula/inception"
        assertFalse(ProtectionShieldManager.isHostCaptchaWalled(blockedUrl))

        ProtectionShieldManager.markHostCaptchaWalled(blockedUrl)
        assertTrue(ProtectionShieldManager.isHostCaptchaWalled(blockedUrl))

        // Verifying the domain saves the session and clears captcha-wall cooldown immediately
        ProtectionShieldManager.markDomainVerified(blockedUrl)
        assertTrue(ProtectionShieldManager.isDomainVerified(blockedUrl))
        assertFalse(ProtectionShieldManager.isHostCaptchaWalled(blockedUrl))

        // Passive reCAPTCHA v3 badge on a real catalog page must NOT block and must increment avoided count
        val catalogHtml = """
            <html>
              <head>
                <title>Peliculas Online</title>
                <script src="https://www.google.com/recaptcha/api.js?render=6LdAbc123"></script>
              </head>
              <body>
                <div class="grecaptcha-badge">reCAPTCHA v3</div>
                <div class="movie-grid">
                  <article class="item"><a href="/pelicula/dune-2">Dune 2</a></article>
                  <article class="item"><a href="/pelicula/matrix">Matrix</a></article>
                  <article class="item"><a href="/pelicula/interstellar">Interstellar</a></article>
                </div>
                <iframe src="https://streamwish.to/e/abc123"></iframe>
                ${" ".repeat(1500)}
              </body>
            </html>
        """.trimIndent()
        val (isChallenge, _) = DefaultWebPageFetcher.detectInteractiveChallenge(200, catalogHtml)
        assertFalse(isChallenge)
        assertTrue(ProtectionShieldManager.stateFlow.value.captchasAvoidedCount >= 1L)

        ProtectionShieldManager.clearVerifiedSessions()
        assertFalse(ProtectionShieldManager.isDomainVerified(blockedUrl))
    }

    @Test
    fun videoHostMirrorResolver_buildsMirrorsAcrossMajorEmbedFamiliesPreservingPath() {
        val wishMirrors = VideoHostMirrorResolver.buildMirrorUrls("https://streamwish.to/e/xyz987?lang=es", maxMirrors = 4)
        assertTrue(wishMirrors.isNotEmpty())
        assertTrue(wishMirrors.all { it.endsWith("/e/xyz987?lang=es") })
        assertTrue(wishMirrors.none { it.contains("streamwish.to") })

        val filemoonMirrors = VideoHostMirrorResolver.buildMirrorUrls("https://filemoon.sx/e/moon123", maxMirrors = 3)
        assertTrue(filemoonMirrors.isNotEmpty())
        assertTrue(filemoonMirrors.all { it.endsWith("/e/moon123") })

        val doodMirrors = VideoHostMirrorResolver.buildMirrorUrls("https://dood.to/e/dood456", maxMirrors = 3)
        assertTrue(doodMirrors.isNotEmpty())
        assertTrue(doodMirrors.all { it.endsWith("/e/dood456") })

        val mixdropMirrors = VideoHostMirrorResolver.buildMirrorUrls("https://mixdrop.co/e/mix789", maxMirrors = 3)
        assertTrue(mixdropMirrors.isNotEmpty())
        assertTrue(mixdropMirrors.all { it.endsWith("/e/mix789") })

        assertTrue(VideoHostMirrorResolver.isKnownVideoEmbedHost("https://filemoon.to/e/abc"))
        assertTrue(VideoHostMirrorResolver.isKnownVideoEmbedHost("https://vidhidevip.com/v/abc"))
        assertFalse(VideoHostMirrorResolver.isKnownVideoEmbedHost("https://popads.net/ad"))
    }

    @Test
    fun videoStreamExtractor_rotatesDead404StreamWishEmbedToHealthyMirrorAndExtractsM3u8() = runBlocking {
        val pageUrl = "https://sololatino.net/peliculas/matrix/"
        val originalEmbed = "https://streamwish.to/e/movie42"
        val workingMirror = VideoHostMirrorResolver.buildMirrorUrls(originalEmbed, maxMirrors = 3).first()
        val expectedHls = "https://cdn-live.streamwish.net/hls/movie42/master.m3u8"

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                return when (url) {
                    originalEmbed -> FetchedHttpResponse(
                        code = 404,
                        body = "<html><body><h1>404 File not found</h1></body></html>",
                        headers = emptyMap(),
                        finalUrl = originalEmbed
                    )
                    workingMirror -> FetchedHttpResponse(
                        code = 200,
                        body = """
                            <html><body>
                              <script>
                                jwplayer("vplayer").setup({
                                  sources: [{file: "$expectedHls", label: "1080p"}]
                                });
                              </script>
                            </body></html>
                        """.trimIndent(),
                        headers = emptyMap(),
                        finalUrl = workingMirror
                    )
                    else -> FetchedHttpResponse(code = 404, body = "", headers = emptyMap(), finalUrl = url)
                }
            }
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(
                url: String,
                headers: Map<String, String>,
                expectDirectMedia: Boolean
            ): StreamProbeResult {
                return if (url == expectedHls) {
                    StreamProbeResult(
                        reachable = true,
                        statusCode = 200,
                        contentType = "application/vnd.apple.mpegurl",
                        latencyMs = 80L
                    )
                } else {
                    StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                }
            }
        }

        val pageHtml = """
            <html><body>
              <div class="player">
                <iframe src="$originalEmbed"></iframe>
              </div>
            </body></html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(fakeFetcher)
        val extracted = extractor.extractStreams(
            doc = Jsoup.parse(pageHtml, pageUrl),
            rawHtml = pageHtml,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(
            "Expected mirror rotation to extract $expectedHls, got: ${extracted.map { it.url }}",
            extracted.any { it.url == expectedHls && it.isDirectMedia }
        )
    }

    @Test
    fun webCatalogExtractor_skipsCaptchaWalledSourceAndRecoversDetailFromCleanSource() = runBlocking {
        val walledSource = ExtractionSourceDescriptor(
            id = "src_walled",
            name = "FuenteWalled",
            url = "https://walled-cinema.example",
            category = "Peliculas",
            accentHex = "#E50914"
        )
        val cleanSource = ExtractionSourceDescriptor(
            id = "src_clean",
            name = "FuenteClean",
            url = "https://clean-cinema.example",
            category = "Peliculas",
            accentHex = "#10B981"
        )
        ProtectionShieldManager.markHostCaptchaWalled(walledSource.url)

        val fetchedUrls = mutableListOf<String>()
        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                fetchedUrls += url
                return when {
                    url.startsWith("https://clean-cinema.example") && url.contains("s=") -> """
                        <html><body>
                          <article class="item">
                            <a href="https://clean-cinema.example/pelicula/inception-2010/">
                              <img src="https://clean-cinema.example/img/inception.jpg" alt="Inception" />
                              <h3>Inception (2010)</h3>
                            </a>
                          </article>
                        </body></html>
                    """.trimIndent()
                    url == "https://clean-cinema.example/pelicula/inception-2010/" -> """
                        <html><body>
                          <h1>Inception (2010)</h1>
                          <video src="https://cdn.clean-cinema.example/movies/inception-1080p.m3u8"></video>
                        </body></html>
                    """.trimIndent()
                    else -> throw HttpStatusException(404, url, "Not Found")
                }
            }
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(
                url: String,
                headers: Map<String, String>,
                expectDirectMedia: Boolean
            ): StreamProbeResult = StreamProbeResult(
                reachable = url.contains("inception-1080p.m3u8"),
                statusCode = if (url.contains("inception-1080p.m3u8")) 200 else 404,
                contentType = "application/vnd.apple.mpegurl",
                latencyMs = 60L
            )
        }

        val extractor = WebCatalogExtractor(fakeFetcher)
        val originalItem = CatalogMediaItem(
            id = "orig_1",
            sourceId = "src_orig",
            sourceName = "OrigenBloqueado",
            title = "Inception",
            posterUrl = "",
            category = "Peliculas",
            year = "2010",
            detailUrl = "https://blocked-origin.example/pelicula/inception-2010/",
            mediaType = MediaType.MOVIE
        )

        val recovered = extractor.findAlternateMediaDetail(
            item = originalItem,
            activeSources = listOf(walledSource, cleanSource)
        )

        assertNotNull("Should recover detail from clean non-walled source", recovered)
        assertEquals("FuenteClean", recovered!!.item.sourceName)
        assertTrue(recovered.streams.any { it.url.contains("inception-1080p.m3u8") })
        assertTrue(
            "Should never query captcha-walled source",
            fetchedUrls.none { it.contains("walled-cinema.example") }
        )
        assertTrue(ProtectionShieldManager.stateFlow.value.captchasAvoidedCount >= 1L)
    }

    @Test
    fun cosmeticAdblockJs_includesOverlayCleanupAndStrictModeSelectors() {
        val standardJs = AdBlockerRules.buildCosmeticAdBlockJs(strictMode = false)
        val strictJs = AdBlockerRules.buildCosmeticAdBlockJs(strictMode = true)
        assertTrue(standardJs.contains("__streamnext_adblock_css"))
        assertTrue(strictJs.contains("zIndex"))
        assertTrue(strictJs.length > standardJs.length)
        assertEquals(AdBlockCategory.POPUP_OR_REDIRECT, AdBlockerRules.classifyBlockedUrl("https://popads.net/go", true))
    }
}
