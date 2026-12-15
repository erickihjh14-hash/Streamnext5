package com.streamnext.app.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.core.SourceHealthScanner
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.SeriesMetadataGuideResolver
import com.streamnext.app.data.extractor.StreamProbeResult
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [36])
class PlaybackCascadeAndEpisodeRecoveryTest {

    @Before
    fun setUp() {
        ProtectionShieldManager.clearForTests()
        val context = ApplicationProvider.getApplicationContext<Context>()
        SourceHealthScanner.init(context)
        SourceHealthScanner.clearForTests()
    }

    @After
    fun tearDown() {
        ProtectionShieldManager.clearForTests()
        SourceHealthScanner.clearForTests()
    }

    @Test
    fun `cascade engine escalates Tier 1 direct ExoPlayer to Tier 2 proxy on 403 or timeout`() {
        assertEquals(
            CascadeTier.DIRECT_EXO,
            PlaybackCascadeEngine.initialTierFor(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                hasDirectUrl = true,
                isOffline = false
            )
        )

        assertTrue(
            "403 in direct ExoPlayer should escalate to local proxy",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                currentlyUsingProxy = false,
                isOffline = false,
                httpCode = 403,
                isTerminalNotFound = false
            )
        )

        assertTrue(
            "Timeout/generic network error (code 0) should escalate to local proxy",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                currentlyUsingProxy = false,
                isOffline = false,
                httpCode = 0,
                isTerminalNotFound = false
            )
        )

        assertFalse(
            "HTTP 404 is terminal and must not waste time retrying via proxy",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                currentlyUsingProxy = false,
                isOffline = false,
                httpCode = 404,
                isTerminalNotFound = false
            )
        )

        assertFalse(
            "HTTP 410 is terminal and must not retry via proxy",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                currentlyUsingProxy = false,
                isOffline = false,
                httpCode = 410,
                isTerminalNotFound = false
            )
        )

        assertFalse(
            "Explicit EXO_DIRECT_NO_PROXY mode must stay direct",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.EXO_DIRECT_NO_PROXY,
                currentlyUsingProxy = false,
                isOffline = false,
                httpCode = 403,
                isTerminalNotFound = false
            )
        )

        assertFalse(
            "Offline playback must never escalate to proxy",
            PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                currentlyUsingProxy = false,
                isOffline = true,
                httpCode = 403,
                isTerminalNotFound = false
            )
        )
    }

    @Test
    fun `cascade engine auto-escalates to Deep Native Extractor even when only direct streams existed`() {
        assertTrue(
            PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false,
                hasAutoEscalatedDeepNative = false,
                bestDeepNativeTargetUrl = "https://pelisplus.example/ver/ejemplo-1x01"
            )
        )

        assertFalse(
            "Must not re-escalate to Deep Native twice automatically",
            PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false,
                hasAutoEscalatedDeepNative = true,
                bestDeepNativeTargetUrl = "https://pelisplus.example/ver/ejemplo-1x01"
            )
        )

        assertFalse(
            "Explicit Tier 2 proxy-only mode must not auto-escalate to Deep Native",
            PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                mode = PlaybackEngineMode.EXO_LOCAL_PROXY,
                isOffline = false,
                hasAutoEscalatedDeepNative = false,
                bestDeepNativeTargetUrl = "https://pelisplus.example/ver/ejemplo-1x01"
            )
        )
    }

    @Test
    fun `temporary per-domain AdBlock bypass unlocks host and clears cleanly`() {
        val adUrl = "https://cdn.popads.net/loader.js"
        val hostPageUrl = "https://streamwish.example/e/abc123"
        val unrelatedPageUrl = "https://otherhost.example/e/xyz999"

        assertTrue(
            "Ad host should be blocked by default",
            AdBlockerRules.shouldBlockRequest(url = adUrl, isNavigation = false, pageUrl = hostPageUrl)
        )

        ProtectionShieldManager.enableTemporaryDomainBypass(hostPageUrl)
        assertTrue(ProtectionShieldManager.isDomainTemporarilyBypassed("streamwish.example"))
        assertFalse(
            "Temporarily bypassed page should allow requests through",
            AdBlockerRules.shouldBlockRequest(url = adUrl, isNavigation = false, pageUrl = hostPageUrl)
        )
        assertTrue(
            "Unrelated domains must remain strictly ad-blocked",
            AdBlockerRules.shouldBlockRequest(url = adUrl, isNavigation = false, pageUrl = unrelatedPageUrl)
        )

        ProtectionShieldManager.clearAllTemporaryBypasses()
        assertFalse(ProtectionShieldManager.isDomainTemporarilyBypassed("streamwish.example"))
        assertTrue(
            "Clearing temporary bypasses must restore AdBlocker immediately",
            AdBlockerRules.shouldBlockRequest(url = adUrl, isNavigation = false, pageUrl = hostPageUrl)
        )
    }

    @Test
    fun `live server diagnostics probes streams and sorts fastest live streams first`() = runBlocking {
        val deadStream = ExtractedStream(
            label = "Servidor Caído",
            url = "https://dead.example/video.m3u8",
            isDirectMedia = true
        )
        val slowDirect = ExtractedStream(
            label = "Servidor Lento HD",
            url = "https://slow.example/master.m3u8",
            isDirectMedia = true
        )
        val fastDirect = ExtractedStream(
            label = "Servidor Rápido HD",
            url = "https://fast.example/index.m3u8",
            isDirectMedia = true
        )
        val embedStream = ExtractedStream(
            label = "Embed Web",
            url = "https://embed.example/e/12345",
            isDirectMedia = false
        )
        val challengeStream = ExtractedStream(
            label = "Servidor Cloudflare",
            url = "https://cf.example/video.mp4",
            isDirectMedia = true
        )

        val fakeFetcher = FakeDiagnosticsFetcher(
            probes = mapOf(
                deadStream.url to StreamProbeResult(
                    reachable = false,
                    statusCode = 404,
                    latencyMs = 90L,
                    isHardDead = true
                ),
                slowDirect.url to StreamProbeResult(
                    reachable = true,
                    statusCode = 200,
                    contentType = "application/vnd.apple.mpegurl",
                    latencyMs = 640L
                ),
                fastDirect.url to StreamProbeResult(
                    reachable = true,
                    statusCode = 200,
                    contentType = "application/vnd.apple.mpegurl",
                    latencyMs = 120L
                ),
                embedStream.url to StreamProbeResult(
                    reachable = true,
                    statusCode = 200,
                    contentType = "text/html",
                    latencyMs = 210L
                ),
                challengeStream.url to StreamProbeResult(
                    reachable = false,
                    statusCode = 403,
                    contentType = "text/html",
                    latencyMs = 180L
                )
            )
        )

        val input = listOf(deadStream, slowDirect, challengeStream, embedStream, fastDirect)
        val results = ServerLiveDiagnostics.probeStreams(input, fakeFetcher)
        val byUrl = results.associateBy { it.streamUrl }

        assertEquals(StreamDiagnosticStatus.DEAD, byUrl[deadStream.url]?.status)
        assertEquals(StreamDiagnosticStatus.LIVE_DIRECT, byUrl[fastDirect.url]?.status)
        assertEquals(StreamDiagnosticStatus.LIVE_DIRECT, byUrl[slowDirect.url]?.status)
        assertEquals(StreamDiagnosticStatus.WEB_ONLY, byUrl[embedStream.url]?.status)
        assertEquals(StreamDiagnosticStatus.CHALLENGE, byUrl[challengeStream.url]?.status)

        val sorted = ServerLiveDiagnostics.sortStreamsByDiagnostics(input, byUrl)
        assertEquals(
            listOf(fastDirect.url, slowDirect.url, embedStream.url, challengeStream.url, deadStream.url),
            sorted.map { it.url }
        )
    }

    @Test
    fun `series metadata guide resolver parses Cinemeta and TVMaze JSON payloads accurately`() {
        val cinemetaSearchJson = """
            {
              "metas": [
                {"id": "tt0903747", "imdb_id": "tt0903747", "name": "Breaking Bad", "releaseInfo": "2008-2013"},
                {"id": "tt9999999", "imdb_id": "tt9999999", "name": "Breaking Bad News", "releaseInfo": "2022"}
              ]
            }
        """.trimIndent()

        val cinemetaMatch = SeriesMetadataGuideResolver.parseCinemetaSearchBestMatch(
            rawJson = cinemetaSearchJson,
            expectedTitle = "Breaking Bad",
            expectedYear = "2008"
        )
        assertNotNull(cinemetaMatch)
        assertEquals("tt0903747", cinemetaMatch?.first)

        val cinemetaMetaJson = """
            {
              "meta": {
                "id": "tt0903747",
                "name": "Breaking Bad",
                "videos": [
                  {"season": 2, "episode": 1, "name": "Seven Thirty-Seven"},
                  {"season": 1, "episode": 2, "title": "Cat's in the Bag..."},
                  {"season": 1, "episode": 1, "name": "Pilot"},
                  {"season": 0, "episode": 1, "name": "Special"}
                ]
              }
            }
        """.trimIndent()

        val cinemetaEpisodes = SeriesMetadataGuideResolver.parseCinemetaEpisodes(cinemetaMetaJson, "tt0903747")
        assertEquals(3, cinemetaEpisodes.size)
        assertEquals(1, cinemetaEpisodes[0].seasonNumber)
        assertEquals(1, cinemetaEpisodes[0].episodeNumber)
        assertEquals("Pilot", cinemetaEpisodes[0].title)
        assertTrue(SeriesMetadataGuideResolver.isGuideEpisodeUrl(cinemetaEpisodes[0].detailUrl))
        assertEquals("guide://cinemeta/tt0903747/S1E1", cinemetaEpisodes[0].detailUrl)
        assertEquals(2, cinemetaEpisodes[2].seasonNumber)

        val tvMazeSearchJson = """
            [
              {"score": 0.9, "show": {"id": 82, "name": "Game of Thrones", "premiered": "2011-04-17"}},
              {"score": 0.4, "show": {"id": 999, "name": "Game of Thrones Aftermath", "premiered": "2019-05-01"}}
            ]
        """.trimIndent()
        val tvMatch = SeriesMetadataGuideResolver.parseTvMazeSearchBestMatch(
            rawJson = tvMazeSearchJson,
            expectedTitle = "Game of Thrones",
            expectedYear = "2011"
        )
        assertEquals("82", tvMatch?.first)

        val tvMazeEpisodesJson = """
            [
              {"season": 1, "number": 2, "name": "The Kingsroad"},
              {"season": 1, "number": 1, "name": "Winter Is Coming"}
            ]
        """.trimIndent()
        val tvEpisodes = SeriesMetadataGuideResolver.parseTvMazeEpisodes(tvMazeEpisodesJson, "82")
        assertEquals(2, tvEpisodes.size)
        assertEquals("Winter Is Coming", tvEpisodes[0].title)
        assertEquals("guide://tvmaze/82/S1E1", tvEpisodes[0].detailUrl)
    }

    @Test
    fun `source health scanner respects autoScanOnStartup preference and cache freshness`() {
        assertTrue("autoScanOnStartup should default to true", SourceHealthScanner.stateFlow.value.autoScanOnStartup)
        assertTrue(
            "Fresh scanner with no records should request startup scan",
            SourceHealthScanner.shouldRunStartupScan(sourcesCount = 5)
        )

        SourceHealthScanner.setAutoScanOnStartup(false)
        assertFalse(SourceHealthScanner.stateFlow.value.autoScanOnStartup)
        assertFalse(
            "When autoScanOnStartup is disabled, startup scan must not run",
            SourceHealthScanner.shouldRunStartupScan(sourcesCount = 5)
        )

        SourceHealthScanner.setAutoScanOnStartup(true)
        assertTrue(SourceHealthScanner.shouldRunStartupScan(sourcesCount = 5))
    }

    @Test
    fun `web catalog extractor promotes misclassified movie to series and extracts episodes`() = runBlocking {
        val seriesHtml = """
            <!doctype html>
            <html>
              <head>
                <title>Dark - Ver Serie Online</title>
                <meta property="og:type" content="video.tv_show" />
                <script type="application/ld+json">
                  {"@context":"https://schema.org","@type":"TVSeries","name":"Dark"}
                </script>
              </head>
              <body>
                <h1>Dark</h1>
                <section class="seasons">
                  <h2>Temporada 1</h2>
                  <ul>
                    <li><a href="/episodio/dark-1x01">1x01 - Secretos</a></li>
                    <li><a href="/episodio/dark-1x02">1x02 - Mentiras</a></li>
                    <li><a href="/episodio/dark-1x03">1x03 - Pasado y presente</a></li>
                  </ul>
                </section>
              </body>
            </html>
        """.trimIndent()

        val pageUrl = "https://catalog.example/ver/dark"
        val fetcher = FakeDiagnosticsFetcher(htmlByUrl = mapOf(pageUrl to seriesHtml))
        val extractor = WebCatalogExtractor(fetcher)

        val snapshotEpisodes = extractor.extractEpisodesFromHtmlSnapshot(
            html = seriesHtml,
            baseUrl = pageUrl,
            seriesTitle = "Dark"
        )
        assertEquals(3, snapshotEpisodes.size)
        assertEquals(listOf(1, 2, 3), snapshotEpisodes.map { it.episodeNumber })

        val misclassifiedMovie = CatalogMediaItem(
            id = "dark-item",
            title = "Dark",
            posterUrl = "",
            detailUrl = pageUrl,
            sourceId = "src-1",
            sourceName = "Catalogo Test",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(misclassifiedMovie).getOrThrow()
        assertEquals(
            "Page with TVSeries schema and season episodes must be promoted to MediaType.SERIES",
            MediaType.SERIES,
            detail.item.mediaType
        )
        assertTrue(
            "Expected at least 3 extracted episodes, got ${detail.episodes.size}",
            detail.episodes.size >= 3
        )
    }

    @Test
    fun `hardware WebView stays enabled on non-emulator Android devices regardless of renderD128`() {
        val origFingerprint = android.os.Build.FINGERPRINT
        val origHardware = android.os.Build.HARDWARE
        val origModel = android.os.Build.MODEL
        val origProduct = android.os.Build.PRODUCT
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build::class.java,
                "FINGERPRINT",
                "samsung/dm1qxxx/dm1q:14/UP1A.231005.007/S911B:user/release-keys"
            )
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build::class.java,
                "HARDWARE",
                "qcom"
            )
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build::class.java,
                "MODEL",
                "SM-S911B"
            )
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build::class.java,
                "PRODUCT",
                "dm1qxxx"
            )
            assertFalse(
                "Real Android devices must NOT be forced into software WebView rendering",
                com.streamnext.app.data.extractor.DefaultWebPageFetcher.isSoftwareWebViewRecommended()
            )
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "FINGERPRINT", origFingerprint)
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "HARDWARE", origHardware)
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", origModel)
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "PRODUCT", origProduct)
        }
    }

    @Test
    fun `webView renderer crash guard throttles repeated crashes and builds safe EME and WebGL shim`() {
        val fetcherCls = com.streamnext.app.data.extractor.DefaultWebPageFetcher
        fetcherCls.resetRendererCrashGuardForTests()
        try {
            assertFalse(fetcherCls.forceSoftwareWebView)
            assertFalse(fetcherCls.isWebViewCooldownActive(1_000_000L))
            assertFalse(fetcherCls.hasRepeatedRendererCrashes(1_000_000L))

            fetcherCls.recordRendererCrash(1_000_000L)
            assertTrue(fetcherCls.forceSoftwareWebView)
            assertTrue(fetcherCls.isWebViewCooldownActive(1_005_000L))
            assertTrue(fetcherCls.shouldSkipBackgroundWebView(1_005_000L))
            assertFalse(fetcherCls.hasRepeatedRendererCrashes(1_005_000L))

            fetcherCls.recordRendererCrash(1_008_000L)
            assertTrue(fetcherCls.hasRepeatedRendererCrashes(1_010_000L))
            assertTrue(fetcherCls.shouldSkipBackgroundWebView(1_010_000L))

            val softwareShim = fetcherCls.buildHeadlessSafeShimJs(disableWebGl = true)
            assertTrue(softwareShim.contains("requestMediaKeySystemAccess"))
            assertTrue(softwareShim.contains("if (true)"))

            val hardwareShim = fetcherCls.buildHeadlessSafeShimJs(disableWebGl = false)
            assertTrue(hardwareShim.contains("requestMediaKeySystemAccess"))
            assertTrue(hardwareShim.contains("if (false)"))
        } finally {
            fetcherCls.resetRendererCrashGuardForTests()
        }
    }

    @Test
    fun `stream extractor does not misclassify generic playlist html embeds or delete all options`() = runBlocking {
        assertFalse(
            com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl("https://player.example/playlist/12345")
        )
        assertFalse(
            com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl("https://player.example/manifest/abc")
        )
        assertTrue(
            com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl("https://cdn.example/playlist.m3u8?token=1")
        )
        assertTrue(
            com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl("https://cdn.example/manifest.mpd")
        )

        val embedPageUrl = "https://player.example/playlist/12345"
        val htmlWithEmbed = """
            <html><body>
              <iframe src="$embedPageUrl"></iframe>
            </body></html>
        """.trimIndent()
        val fetcher = FakeDiagnosticsFetcher(
            htmlByUrl = mapOf(
                "https://catalog.example/pelicula/prueba" to htmlWithEmbed,
                embedPageUrl to "<html><body><div id='player'>Player JS</div></body></html>"
            ),
            probes = mapOf(
                embedPageUrl to StreamProbeResult(
                    reachable = false,
                    statusCode = 200,
                    contentType = "text/html",
                    isHardDead = true,
                    isDamagedOrIncomplete = true,
                    damageReason = "Página HTML en lugar de video"
                )
            )
        )
        val extractor = com.streamnext.app.data.extractor.VideoStreamExtractor(fetcher)
        val doc = org.jsoup.Jsoup.parse(htmlWithEmbed, "https://catalog.example/pelicula/prueba")
        val streams = extractor.extractStreams(
            doc = doc,
            rawHtml = htmlWithEmbed,
            pageUrl = "https://catalog.example/pelicula/prueba",
            useDesktopMode = false
        )
        assertTrue(
            "Valid HTML embed player must be preserved as embed fallback rather than discarded",
            streams.any { it.url == embedPageUrl && !it.isDirectMedia }
        )
    }

    @Test
    fun `inferMimeType prioritizes explicit extensions over playlist substring and filters corrupt streams`() {
        assertEquals(
            androidx.media3.common.MimeTypes.VIDEO_MP4,
            com.streamnext.app.data.extractor.VideoStreamExtractor.inferMimeType(
                url = "https://cdn.example/playlist/movie.mp4?token=abc",
                label = "Directo HD"
            )
        )
        assertEquals(
            androidx.media3.common.MimeTypes.APPLICATION_M3U8,
            com.streamnext.app.data.extractor.VideoStreamExtractor.inferMimeType(
                url = "https://cdn.example/master.txt?token=1",
                label = "HLS"
            )
        )
        assertEquals(
            null,
            com.streamnext.app.data.extractor.VideoStreamExtractor.inferMimeType(
                url = "https://player.example/playlist/12345",
                label = "Embed"
            )
        )

        val tinyMp4Reason = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example/broken.mp4",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "video/mp4",
            contentLengthBytes = 12_000L,
            isPartialRangeResponse = false,
            payloadPreview = ""
        )
        assertNotNull("Tiny <64KB binary MP4 must be flagged as corrupt", tinyMp4Reason)

        val validMp4Stream = ExtractedStream(
            label = "Latino HD",
            url = "https://cdn.example/playlist/movie.mp4?token=1",
            isDirectMedia = true,
            isVerified = true
        )
        val brokenStream = ExtractedStream(
            label = "Servidor Roto",
            url = "https://cdn.example/broken.mp4",
            isDirectMedia = true
        )
        val deadEmbedStream = ExtractedStream(
            label = "Embed Eliminado",
            url = "https://embed.example/e/deleted",
            isDirectMedia = false
        )
        val outcome = NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = listOf(brokenStream, deadEmbedStream, validMp4Stream),
            mediaType = MediaType.MOVIE,
            probesByUrl = mapOf(
                brokenStream.url to StreamProbeResult(
                    reachable = false,
                    statusCode = 200,
                    contentType = "video/mp4",
                    isDamagedOrIncomplete = true,
                    damageReason = tinyMp4Reason.orEmpty()
                ),
                deadEmbedStream.url to StreamProbeResult(
                    reachable = false,
                    statusCode = 404,
                    isHardDead = true,
                    damageReason = "HTTP 404"
                )
            )
        )
        assertEquals(listOf(validMp4Stream.url), outcome.acceptedStreams.map { it.url })
        assertTrue(brokenStream.url in outcome.discardedReasonsByUrl)
        assertTrue(deadEmbedStream.url in outcome.discardedReasonsByUrl)
    }

    @Test
    fun `ready integrity rejects confirmed short error clips and audio-only files when alternatives exist`() {
        val shortClipVerdict = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 15_000L,
            videoWidth = 1280,
            videoHeight = 720,
            hasVideoTrack = true,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse("15s clip with alternatives should be discarded", shortClipVerdict.isValid)

        val audioOnlyVerdict = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 5_400_000L,
            videoWidth = 0,
            videoHeight = 0,
            hasVideoTrack = false,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse("Audio-only movie with alternatives should be discarded", audioOnlyVerdict.isValid)

        val healthyVerdict = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 5_400_000L,
            videoWidth = 1920,
            videoHeight = 1080,
            hasVideoTrack = true,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertTrue("Healthy movie stream must pass integrity check", healthyVerdict.isValid)
    }

    private class FakeDiagnosticsFetcher(
        private val htmlByUrl: Map<String, String> = emptyMap(),
        private val probes: Map<String, StreamProbeResult> = emptyMap()
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            return htmlByUrl[url] ?: ""
        }

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String = ""

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? = htmlByUrl[url]

        override suspend fun probeStreamUrl(
            url: String,
            headers: Map<String, String>,
            expectDirectMedia: Boolean
        ): StreamProbeResult? = probes[url]
    }
}
