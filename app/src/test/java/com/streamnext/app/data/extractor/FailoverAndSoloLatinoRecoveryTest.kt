package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class FailoverAndSoloLatinoRecoveryTest {

    private class FailoverFakeFetcher(
        private val getMap: Map<String, String> = emptyMap(),
        private val headerGetHandler: (url: String, headers: Map<String, String>) -> String = { url, _ -> getMap[url].orEmpty() },
        private val postJsonHandler: (url: String, body: String, headers: Map<String, String>, csrfUrl: String?) -> String = { _, _, _, _ -> "" },
        private val postFormHandler: (url: String, params: Map<String, String>) -> String = { _, _ -> "" },
        private val webViewMap: Map<String, String> = emptyMap(),
        val recordedCalls: MutableList<String> = mutableListOf()
    ) : WebPageFetcher {

        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            recordedCalls.add("GET:$url")
            return getMap[url].orEmpty()
        }

        override suspend fun fetchWithHeaders(url: String, headers: Map<String, String>): String {
            recordedCalls.add("GET_HDR:$url")
            return headerGetHandler(url, headers)
        }

        override suspend fun postJson(
            url: String,
            jsonBody: String,
            headers: Map<String, String>,
            csrfCookieUrl: String?
        ): String {
            recordedCalls.add("POST_JSON:$url")
            return postJsonHandler(url, jsonBody, headers, csrfCookieUrl)
        }

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String {
            recordedCalls.add("POST_FORM:$url")
            return postFormHandler(url, formParams)
        }

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? {
            recordedCalls.add("WEBVIEW:$url")
            return webViewMap[url]
        }
    }

    @Test
    fun soloLatino_sanctumCsrfAndDataPlayerToken_andDooPlayOptions_extractStreamsAndRejectPageWrappers() = runBlocking {
        val pageUrl = "https://sololatino.net/peliculas/deadpool-test"
        val html = """
            <html>
              <head>
                <title>Deadpool Test</title>
                <meta name="csrf-token" content="sanctum_csrf_xyz" />
              </head>
              <body>
                <button class="server-btn" data-player-token="tok_solo_1">VidHide [LAT]</button>
                <ul>
                  <li class="dooplay_player_option" data-post="888" data-nume="1" data-type="movie">
                    <span class="title">Filemoon Pro</span>
                  </li>
                  <li class="dooplay_player_option dooplay_player_option_trailer" data-post="888" data-nume="trailer" data-type="movie">
                    <span class="title">Trailer</span>
                  </li>
                </ul>
              </body>
            </html>
        """.trimIndent()

        var csrfPreSeeded = false
        var sentCsrfHeader: String? = null
        val pages = mapOf(
            pageUrl to html,
            "https://vidhidepro.com/v/solo888" to """
                <html><body><script>var links = {"hls4":"https://cdn.vidhidepro.com/solo/master.m3u8"};</script></body></html>
            """.trimIndent(),
            "https://sololatino.net/wp-json/dooplayer/v2/888/movie/1" to """
                {"embed_url":"https://filemoon.sx/e/moon888"}
            """.trimIndent(),
            "https://filemoon.sx/e/moon888" to """
                <html><body><video><source src="https://cdn.filemoon.sx/hls/888.m3u8"/></video></body></html>
            """.trimIndent()
        )
        val fetcher = FailoverFakeFetcher(
            getMap = pages,
            headerGetHandler = { url, _ ->
                if (url == "https://sololatino.net/sanctum/csrf-cookie") {
                    csrfPreSeeded = true
                    ""
                } else {
                    pages[url].orEmpty()
                }
            },
            postJsonHandler = { url, body, headers, _ ->
                if (url == "https://sololatino.net/api/player-url" && body.contains("tok_solo_1")) {
                    sentCsrfHeader = headers["X-CSRF-TOKEN"]
                    """{"url":"https://vidhidepro.com/v/solo888"}"""
                } else ""
            }
        )

        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(html, pageUrl),
            rawHtml = html,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue("Sanctum CSRF endpoint must be pre-seeded", csrfPreSeeded)
        assertEquals("sanctum_csrf_xyz", sentCsrfHeader)
        assertTrue(streams.any { it.url == "https://cdn.vidhidepro.com/solo/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.filemoon.sx/hls/888.m3u8" && it.isDirectMedia })
        assertFalse(streams.any { it.url.contains("trailer", ignoreCase = true) })

        // Verify hasUsablePlayableOrEmbedStreams rejects wrapper page fallback and accepts real streams
        val fakeWrapperOnly = listOf(
            ExtractedStream(
                label = "Web Fallback",
                url = pageUrl,
                isDirectMedia = false,
                customHeaders = mapOf("X-Allow-Direct-Page" to "1")
            )
        )
        assertFalse(VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(fakeWrapperOnly, pageUrl))
        assertTrue(VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(streams, pageUrl))
    }

    @Test
    fun extractMediaDetail_seriesWithZeroEpisodesAndTrailerForcesWebViewRender() = runBlocking {
        val seriesUrl = "https://sololatino.net/series/fallout-2024"
        val initialStaticHtml = """
            <html>
              <head><title>Fallout</title></head>
              <body>
                <h1>Fallout</h1>
                <p class="synopsis">Serie en un refugio nuclear.</p>
                <div class="trailer"><iframe src="https://vidhidepro.com/v/trailer_like_iframe"></iframe></div>
              </body>
            </html>
        """.trimIndent()

        val renderedDomHtml = """
            <html>
              <body>
                <h1>Fallout</h1>
                <div class="episodios">
                  <article class="episode-item"><a href="/episodios/fallout-1x1">1x1 The End</a></article>
                  <article class="episode-item"><a href="/episodios/fallout-1x2">1x2 The Target</a></article>
                </div>
              </body>
            </html>
        """.trimIndent()

        val fetcher = FailoverFakeFetcher(
            getMap = mapOf(seriesUrl to initialStaticHtml),
            webViewMap = mapOf(seriesUrl to renderedDomHtml)
        )
        val extractor = WebCatalogExtractor(fetcher)
        val item = CatalogMediaItem(
            id = "s_fallout",
            title = "Fallout",
            posterUrl = "",
            detailUrl = seriesUrl,
            sourceId = "preset_sololatino",
            sourceName = "SoloLatino",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertTrue("WebView DOM render must trigger for series with 0 static episodes", fetcher.recordedCalls.contains("WEBVIEW:$seriesUrl"))
        assertEquals(2, detail.episodes.size)
        assertEquals(listOf(1, 2), detail.episodes.map { it.episodeNumber })
    }

    @Test
    fun recoverEpisodesFromAlternateSources_populatesEpisodesFromMirrorSourceWhenPrimaryEmpty() = runBlocking {
        val primaryItem = CatalogMediaItem(
            id = "s1",
            title = "Severance",
            posterUrl = "",
            detailUrl = "https://sololatino.net/series/severance",
            sourceId = "preset_sololatino",
            sourceName = "SoloLatino",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val altSearchHtml = """
            <html><body>
              <main class="search-results">
                <article class="item">
                  <a href="https://mirror.cineweb.test/serie/severance">
                    <img src="https://mirror.cineweb.test/img/severance.jpg" />
                    <h2>Severance</h2>
                  </a>
                </article>
              </main>
            </body></html>
        """.trimIndent()

        val altDetailHtml = """
            <html><body>
              <h1>Severance</h1>
              <ul class="episodios">
                <li><a href="https://mirror.cineweb.test/episodio/severance-1x1">1x1 Good News About Hell</a></li>
                <li><a href="https://mirror.cineweb.test/episodio/severance-1x2">1x2 Half Loop</a></li>
                <li><a href="https://mirror.cineweb.test/episodio/severance-1x3">1x3 In Perpetuity</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val fetcher = FailoverFakeFetcher(
            getMap = mapOf(
                "https://mirror.cineweb.test/?s=Severance" to altSearchHtml,
                "https://mirror.cineweb.test/serie/severance" to altDetailHtml
            )
        )
        val extractor = WebCatalogExtractor(fetcher)

        val sources = listOf(
            ExtractionSourceDescriptor("preset_sololatino", "SoloLatino", "https://sololatino.net", "Series", "#10B981"),
            ExtractionSourceDescriptor("alt_cineweb", "CineMirror", "https://mirror.cineweb.test", "Series", "#E50914")
        )

        val recovered = extractor.recoverEpisodesFromAlternateSources(primaryItem, sources)
        assertNotNull(recovered)
        assertEquals(3, recovered?.episodes?.size)
        assertTrue(recovered?.episodesSourceNote?.contains("CineMirror") == true)
    }

    @Test
    fun findCrossSourceStreams_recoversPlayableEpisodeStreamFromAlternateSource() = runBlocking {
        val altSearchHtml = """
            <html><body>
              <main class="search-results">
                <article class="item">
                  <a href="https://backup.stream.test/serie/andor">
                    <img src="https://backup.stream.test/img/andor.jpg" />
                    <h2>Andor</h2>
                  </a>
                </article>
              </main>
            </body></html>
        """.trimIndent()

        val altDetailHtml = """
            <html><body>
              <h1>Andor</h1>
              <ul class="episodios">
                <li><a href="https://backup.stream.test/episodio/andor-1x1">1x1 Kassa</a></li>
                <li><a href="https://backup.stream.test/episodio/andor-1x2">1x2 That Would Be Me</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val altEp2Html = """
            <html><body>
              <video><source src="https://cdn.backup.test/andor/s1e2/master.m3u8" /></video>
            </body></html>
        """.trimIndent()

        val fetcher = FailoverFakeFetcher(
            getMap = mapOf(
                "https://backup.stream.test/?s=Andor" to altSearchHtml,
                "https://backup.stream.test/serie/andor" to altDetailHtml,
                "https://backup.stream.test/episodio/andor-1x2" to altEp2Html
            )
        )
        val extractor = WebCatalogExtractor(fetcher)
        val sources = listOf(
            ExtractionSourceDescriptor("preset_sololatino", "SoloLatino", "https://sololatino.net", "Series", "#10B981"),
            ExtractionSourceDescriptor("alt_backup", "BackupTV", "https://backup.stream.test", "Series", "#3B82F6")
        )

        val streams = extractor.findCrossSourceStreams(
            title = "Andor (2022)",
            mediaType = MediaType.SERIES,
            excludeSourceName = "SoloLatino",
            activeSources = sources,
            seasonNumber = 1,
            episodeNumber = 2
        )

        assertTrue(streams.isNotEmpty())
        assertTrue(
            streams.any {
                it.url == "https://cdn.backup.test/andor/s1e2/master.m3u8" &&
                    it.isDirectMedia &&
                    it.label.contains("[BackupTV]")
            }
        )
    }
}
