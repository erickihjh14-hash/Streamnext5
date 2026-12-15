package com.streamnext.app.data.extractor

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SiteVerificationRequest
import com.streamnext.app.data.model.SiteVerificationRetryAction
import com.streamnext.app.ui.screens.MediaDetailScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.UiState
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EpisodeExtractionAndPersistenceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class ScriptedFetcher(
        private val getResponses: Map<String, String> = emptyMap(),
        private val postHandler: (url: String, params: Map<String, String>) -> String = { _, _ -> "" },
        private val challengeUrls: Set<String> = emptySet(),
        private val webViewFallbackHtml: String? = null
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            if (url in challengeUrls) {
                throw SiteChallengeException(
                    code = 403,
                    host = "challenge.test",
                    challengeUrl = url,
                    isRecaptcha = true,
                    message = "challenge.test requiere completar reCAPTCHA"
                )
            }
            return getResponses[url] ?: ""
        }

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String = postHandler(url, formParams)

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? = webViewFallbackHtml
    }

    @Test
    fun sessionCookieJar_persistsVerifiedCookiesAcrossSimulatedRestartAndHttpCacheClear() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        SessionCookieJar.init(context)
        SessionCookieJar.clearShared(clearPersisted = true)

        val imported = SessionCookieJar.importCookiesFromHeader(
            url = "https://www3.animeflv.net/anime/naruto",
            rawCookieHeader = "cf_clearance=verified_tok_777; session_ok=yes"
        )
        assertEquals(2, imported)

        // Clearing HTTP cache only must preserve verified cookies
        val fetcher = DefaultWebPageFetcher(context)
        fetcher.clearHttpCacheOnly()
        val jarAfterHttpClear = SessionCookieJar()
        val afterClear = jarAfterHttpClear.loadForRequest("https://animeflv.net/ver/naruto-1".toHttpUrl())
        assertTrue(afterClear.any { it.name == "cf_clearance" && it.value == "verified_tok_777" })

        // Simulate app restart: wipe in-memory store without wiping SharedPreferences, then re-init
        SessionCookieJar.clearShared(clearPersisted = false)
        SessionCookieJar.init(context)

        val restored = SessionCookieJar().loadForRequest("https://www3.animeflv.net/browse".toHttpUrl())
        assertTrue(
            "Verified cf_clearance cookie must be restored from SharedPreferences after restart",
            restored.any { it.name == "cf_clearance" && it.value == "verified_tok_777" }
        )

        // Full clearCache() clears everything cleanly
        SessionCookieJar.clearShared(clearPersisted = true)
    }

    @Test
    fun extractMediaDetail_parsesNextJsNestedSlugObjectEpisodesAndIgnoresRelatedSeries() = runBlocking {
        val nextDataJson = """
            {
              "props": {
                "pageProps": {
                  "thisSerie": {
                    "title": "Breaking Bad",
                    "seasons": [
                      {
                        "number": 1,
                        "episodes": [
                          {
                            "title": "Pilot",
                            "number": 1,
                            "slug": {"name": "breaking-bad", "season": "1", "episode": "1"}
                          },
                          {
                            "title": "Cat's in the Bag",
                            "number": 2,
                            "slug": {"name": "breaking-bad", "season": "1", "episode": "2"}
                          }
                        ]
                      },
                      {
                        "number": 2,
                        "episodes": [
                          {
                            "title": "Seven Thirty-Seven",
                            "number": 1,
                            "slug": {"name": "breaking-bad", "season": "2", "episode": "1"}
                          }
                        ]
                      }
                    ]
                  },
                  "relatedSeries": [
                    {
                      "title": "Better Call Saul",
                      "episodes": [
                        {
                          "title": "Uno",
                          "number": 1,
                          "slug": {"name": "better-call-saul", "season": "1", "episode": "1"}
                        }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val html = """
            <html>
              <head><title>Breaking Bad</title></head>
              <body>
                <script id="__NEXT_DATA__" type="application/json">$nextDataJson</script>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            ScriptedFetcher(mapOf("https://cuevana.gs/serie/breaking-bad" to html))
        )
        val item = CatalogMediaItem(
            id = "bb1",
            title = "Breaking Bad",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/serie/breaking-bad",
            sourceId = "cuevana",
            sourceName = "Cuevana",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertEquals(3, detail.episodes.size)
        assertEquals(
            listOf(
                "https://cuevana.gs/serie/breaking-bad/temporada-1/episodio-1",
                "https://cuevana.gs/serie/breaking-bad/temporada-1/episodio-2",
                "https://cuevana.gs/serie/breaking-bad/temporada-2/episodio-1"
            ),
            detail.episodes.map { it.detailUrl }
        )
        assertTrue(detail.episodes.none { it.detailUrl.contains("better-call-saul") })
    }

    @Test
    fun extractMediaDetail_parsesInlineAnimeJsArraysAndJsonLdTvSeries() = runBlocking {
        val animeHtml = """
            <html>
              <head><title>Naruto Shippuden</title></head>
              <body>
                <script>
                  var anime_info = ["456", "Naruto Shippuden", "naruto-shippuden"];
                  var episodes = [[3, 9003], [1, 9001], [2, 9002]];
                </script>
              </body>
            </html>
        """.trimIndent()

        val jsonLdHtml = """
            <html>
              <head>
                <title>Dark</title>
                <script type="application/ld+json">
                  {
                    "@context": "https://schema.org",
                    "@type": "TVSeries",
                    "name": "Dark",
                    "containsSeason": [
                      {
                        "@type": "TVSeason",
                        "seasonNumber": 1,
                        "episode": [
                          {"@type": "TVEpisode", "episodeNumber": 1, "name": "Secrets", "url": "/serie/dark/s1e1"},
                          {"@type": "TVEpisode", "episodeNumber": 2, "name": "Lies", "url": "/serie/dark/s1e2"}
                        ]
                      },
                      {
                        "@type": "TVSeason",
                        "seasonNumber": 2,
                        "episode": [
                          {"@type": "TVEpisode", "episodeNumber": 1, "name": "Beginnings and Endings", "url": "/serie/dark/s2e1"}
                        ]
                      }
                    ]
                  }
                </script>
              </head>
              <body><h1>Dark</h1></body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            ScriptedFetcher(
                mapOf(
                    "https://www3.animeflv.net/anime/naruto-shippuden" to animeHtml,
                    "https://portal.test/serie/dark" to jsonLdHtml
                )
            )
        )

        val animeDetail = extractor.extractMediaDetail(
            CatalogMediaItem(
                id = "a1",
                title = "Naruto Shippuden",
                posterUrl = "",
                detailUrl = "https://www3.animeflv.net/anime/naruto-shippuden",
                sourceId = "animeflv",
                sourceName = "AnimeFLV",
                category = "Anime",
                mediaType = MediaType.SERIES
            )
        ).getOrThrow()
        assertEquals(3, animeDetail.episodes.size)
        assertEquals(listOf(1, 2, 3), animeDetail.episodes.map { it.episodeNumber })
        assertEquals("https://www3.animeflv.net/ver/naruto-shippuden-1", animeDetail.episodes.first().detailUrl)

        val ldDetail = extractor.extractMediaDetail(
            CatalogMediaItem(
                id = "d1",
                title = "Dark",
                posterUrl = "",
                detailUrl = "https://portal.test/serie/dark",
                sourceId = "portal",
                sourceName = "Portal",
                category = "Series",
                mediaType = MediaType.SERIES
            )
        ).getOrThrow()
        assertEquals(3, ldDetail.episodes.size)
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), ldDetail.episodes.map { it.seasonNumber to it.episodeNumber })
    }

    @Test
    fun extractMediaDetail_loadsWordPressAjaxAdditionalSeasonsAndBindsNumericIdSeries() = runBlocking {
        val pageHtml = """
            <html>
              <body>
                <h1>Breaking Bad</h1>
                <select id="select-season" data-post="555">
                  <option value="1">Temporada 1</option>
                  <option value="2">Temporada 2</option>
                </select>
                <ul class="episodios">
                  <li><a href="https://portal.test/episodio/breaking-bad-1x1">1x1 Piloto</a></li>
                  <li><a href="https://portal.test/episodio/stranger-things-1x1">1x1 Stranger Things</a></li>
                  <li><a href="https://portal.test/episodio/breaking-bad-trailer">Tráiler Oficial</a></li>
                </ul>
              </body>
            </html>
        """.trimIndent()

        val season2AjaxHtml = """
            <ul class="episodios">
              <li><a href="https://portal.test/episodio/breaking-bad-2x1">2x1 Seven Thirty-Seven</a></li>
              <li><a href="https://portal.test/episodio/breaking-bad-2x2">2x2 Grilled</a></li>
            </ul>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            ScriptedFetcher(
                getResponses = mapOf("https://portal.test/serie/12345" to pageHtml),
                postHandler = { url, params ->
                    if (url == "https://portal.test/wp-admin/admin-ajax.php" &&
                        params["post"] == "555" &&
                        params["season"] == "2"
                    ) {
                        season2AjaxHtml
                    } else ""
                }
            )
        )

        val detail = extractor.extractMediaDetail(
            CatalogMediaItem(
                id = "num1",
                title = "Breaking Bad",
                posterUrl = "",
                detailUrl = "https://portal.test/serie/12345",
                sourceId = "portal",
                sourceName = "Portal",
                category = "Series",
                mediaType = MediaType.SERIES
            )
        ).getOrThrow()

        assertEquals(3, detail.episodes.size)
        assertEquals(
            listOf(1 to 1, 2 to 1, 2 to 2),
            detail.episodes.map { it.seasonNumber to it.episodeNumber }
        )
        assertTrue(detail.episodes.none { it.detailUrl.contains("stranger-things") })
        assertTrue(detail.episodes.none { it.detailUrl.contains("trailer") })
    }

    @Test
    fun searchSource_strictlyFiltersSidebarWidgetsSubstringsAndSynopsisOnlyMatches() = runBlocking {
        val searchHtml = """
            <html>
              <body>
                <main class="search-results">
                  <article class="movie">
                    <a href="https://cineweb.test/serie/arrow-2012">
                      <img src="https://cineweb.test/img/arrow.jpg" />
                      <h2>Arrow (2012)</h2>
                    </a>
                  </article>
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/jack-sparrow">
                      <img src="https://cineweb.test/img/sparrow.jpg" />
                      <h2>Jack Sparrow (2017)</h2>
                    </a>
                  </article>
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/unrelated-drama">
                      <img src="https://cineweb.test/img/drama.jpg" />
                      <h2>Unrelated Drama (2020)</h2>
                      <p class="synopsis">A hero shoots an arrow in the forest.</p>
                    </a>
                  </article>
                </main>
                <div class="sidebar widget-popular">
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/arrow-sidebar">
                      <img src="https://cineweb.test/img/side.jpg" />
                      <h2>Arrow Sidebar Promo</h2>
                    </a>
                  </article>
                </div>
                <section class="related-movies">
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/arrow-related">
                      <img src="https://cineweb.test/img/rel.jpg" />
                      <h2>Arrow Related Suggestion</h2>
                    </a>
                  </article>
                </section>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            ScriptedFetcher(mapOf("https://cineweb.test/?s=Arrow" to searchHtml))
        )
        val source = ExtractionSourceDescriptor(
            id = "cw",
            name = "CineWeb",
            url = "https://cineweb.test/",
            category = "Series",
            accentHex = "#E50914"
        )

        val results = extractor.searchSource(source, "Arrow", page = 1).getOrThrow()
        assertEquals(1, results.size)
        assertEquals("Arrow (2012)", results.first().title)
    }

    @Test
    fun extractMediaDetail_and_extractEpisodeStreams_propagateSiteChallengeException() = runBlocking {
        val detailUrl = "https://challenge.test/serie/dark"
        val epUrl = "https://challenge.test/episodio/dark-1x1"
        val extractor = WebCatalogExtractor(
            ScriptedFetcher(
                challengeUrls = setOf(detailUrl, epUrl),
                webViewFallbackHtml = "<html><body><div class=\"g-recaptcha\"></div></body></html>"
            )
        )

        val detailRes = extractor.extractMediaDetail(
            CatalogMediaItem(
                id = "ch1",
                title = "Dark",
                posterUrl = "",
                detailUrl = detailUrl,
                sourceId = "ch",
                sourceName = "ChallengeSite",
                category = "Series",
                mediaType = MediaType.SERIES
            )
        )
        assertTrue(detailRes.isFailure)
        assertTrue(detailRes.exceptionOrNull() is SiteChallengeException)

        val epRes = extractor.extractEpisodeStreams(
            episode = ExtractedEpisode(1, 1, "Piloto", epUrl),
            refererUrl = detailUrl
        )
        assertTrue(epRes.isFailure)
        assertTrue(epRes.exceptionOrNull() is SiteChallengeException)
    }

    @Test
    fun mediaDetailScreen_showsManualVerificationOnChallengeErrorAndRecoveryCardWhenSeriesHasZeroEpisodes() {
        var verifiedReq: SiteVerificationRequest? = null
        var retried = false
        val challenge = SiteVerificationRequest(
            sourceId = "cuevana",
            sourceName = "Cuevana",
            url = "https://cuevana.gs/serie/dark",
            isRecaptcha = true,
            retryAction = SiteVerificationRetryAction.CatalogRefresh
        )

        composeTestRule.setContent {
            CineHubTheme {
                MediaDetailScreen(
                    detailState = UiState.Error("cuevana.gs requiere completar reCAPTCHA"),
                    isResolvingEpisode = false,
                    onClose = {},
                    onPlayStream = { _, _ -> },
                    onPlayEpisode = { _, _ -> },
                    onBookmarkMedia = {},
                    challengeRequest = challenge,
                    onVerifySite = { verifiedReq = it },
                    onRetryDetail = { retried = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("detail_verify_site_button").assertIsDisplayed().performClick()
        assertEquals("cuevana", verifiedReq?.sourceId)

        composeTestRule.onNodeWithTag("detail_retry_button").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun mediaDetailScreen_showsEmptyEpisodesRecoveryCardForSeriesWithoutEpisodes() {
        var retried = false
        var verifyTriggered = false
        var browserOpenedUrl = ""
        val seriesItem = CatalogMediaItem(
            id = "s_empty",
            title = "Serie Sin Episodios",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/serie/ejemplo",
            sourceId = "cuevana",
            sourceName = "Cuevana",
            category = "Series",
            mediaType = MediaType.SERIES
        )
        val detail = ExtractedMediaDetail(
            item = seriesItem,
            fullSynopsis = "Sinopsis de prueba",
            backdropUrl = "",
            year = "2024",
            genres = listOf("Drama"),
            streams = emptyList(),
            episodes = emptyList()
        )

        composeTestRule.setContent {
            CineHubTheme {
                MediaDetailScreen(
                    detailState = UiState.Success(detail),
                    isResolvingEpisode = false,
                    onClose = {},
                    onPlayStream = { _, _ -> },
                    onPlayEpisode = { _, _ -> },
                    onBookmarkMedia = {},
                    onVerifySite = { verifyTriggered = true },
                    onRetryDetail = { retried = true },
                    onOpenInBrowser = { url, _ -> browserOpenedUrl = url }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_lazy_column")
            .performScrollToNode(hasTestTag("detail_empty_episodes_card"))
        composeTestRule.onNodeWithTag("detail_empty_episodes_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_retry_episodes_button").performScrollTo().performClick()
        assertTrue(retried)

        composeTestRule.onNodeWithTag("detail_verify_episodes_button").performScrollTo().performClick()
        assertTrue(verifyTriggered)

        composeTestRule.onNodeWithTag("detail_open_browser_button").performScrollTo().performClick()
        assertEquals("https://cuevana.gs/serie/ejemplo", browserOpenedUrl)
    }
}
