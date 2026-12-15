package com.streamnext.app.data.extractor

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.ui.screens.SearchScreen
import com.streamnext.app.ui.theme.CineHubTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalCatalogAndStreamResolverTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `universal catalog searches Cinemeta movies, Cinemeta series, and TVMaze in parallel without duplicates`() = runBlocking {
        val movieJson = """
            {
              "metas": [
                {"id": "tt0816692", "imdb_id": "tt0816692", "name": "Interstellar", "releaseInfo": "2014", "poster": "https://img.example/interstellar.jpg", "description": "Explorers travel through a wormhole."}
              ]
            }
        """.trimIndent()
        val seriesJson = """
            {
              "metas": [
                {"id": "tt0903747", "imdb_id": "tt0903747", "name": "Breaking Bad", "releaseInfo": "2008-2013", "poster": "https://img.example/bb.jpg"}
              ]
            }
        """.trimIndent()
        val tvMazeJson = """
            [
              {"show": {"id": 169, "name": "Breaking Bad", "premiered": "2008-01-20", "externals": {"imdb": "tt0903747"}, "image": {"medium": "https://img.example/bb2.jpg"}}},
              {"show": {"id": 527, "name": "Better Call Saul", "premiered": "2015-02-08", "externals": {"imdb": "tt3032476"}, "image": {"medium": "https://img.example/bcs.jpg"}}}
            ]
        """.trimIndent()

        val resolver = UniversalCatalogResolver(
            FakeJsonFetcher { url ->
                when {
                    url.contains("/catalog/movie/") -> movieJson
                    url.contains("/catalog/series/") -> seriesJson
                    url.contains("api.tvmaze.com/search/shows") -> tvMazeJson
                    else -> ""
                }
            }
        )

        val results = resolver.searchUniversalCatalog("Breaking Bad")
        assertEquals(3, results.size)
        assertEquals(1, results.count { it.detailUrl == "universal://series/tt0903747" })
        assertTrue(results.any { it.detailUrl == "universal://movie/tt0816692" && it.mediaType == MediaType.MOVIE })
        assertTrue(results.any { it.detailUrl == "universal://series/tt3032476" && it.mediaType == MediaType.SERIES })
        assertEquals("Breaking Bad", results.first().title)
    }

    @Test
    fun `universal detail resolves movie IMDb servers and series seasons accurately`() = runBlocking {
        val movieMetaJson = """
            {
              "meta": {
                "id": "tt0816692",
                "name": "Interstellar",
                "releaseInfo": "2014",
                "poster": "https://img.example/poster.jpg",
                "background": "https://img.example/bg.jpg",
                "description": "Viaje interestelar.",
                "genres": ["Sci-Fi", "Drama"]
              }
            }
        """.trimIndent()

        val resolver = UniversalCatalogResolver(FakeJsonFetcher { movieMetaJson })
        val fallbackItem = CatalogMediaItem(
            id = "u1",
            title = "Interstellar",
            posterUrl = "",
            detailUrl = "universal://movie/tt0816692",
            sourceId = UniversalCatalogResolver.UNIVERSAL_SOURCE_ID,
            sourceName = UniversalCatalogResolver.UNIVERSAL_SOURCE_NAME,
            category = "Película",
            mediaType = MediaType.MOVIE
        )
        val ref = UniversalCatalogResolver.parseUniversalDetailUrl(fallbackItem.detailUrl)
        assertNotNull(ref)

        val detail = resolver.fetchUniversalDetail(ref!!, fallbackItem)
        assertNotNull(detail)
        assertEquals("2014", detail!!.year)
        assertTrue("Expected multiple Universal IMDb movie streams", detail.streams.size >= 5)
        assertTrue(detail.streams.all { UniversalImdbStreamProvider.isUniversalStream(it) })
        assertTrue(
            "VideoStreamExtractor must never reject Universal IMDb embed hosts",
            detail.streams.none { VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, fallbackItem.detailUrl) }
        )

        val epStreams = UniversalImdbStreamProvider.buildEpisodeStreams("tt0903747", season = 2, episode = 5, title = "Breaking Bad")
        assertTrue(epStreams.size >= 5)
        assertTrue(epStreams.any { it.url.contains("/tv/tt0903747/2/5") })
        assertTrue(epStreams.all { !VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, "https://pelisplus.example/ver/bb") })
    }

    @Test
    fun `mergeEpisodesWithOfficialGuide keeps scraped web links and fills missing titles and seasons`() {
        val scraped = listOf(
            ExtractedEpisode(1, 1, "Episodio 1", "https://site.example/ep/1x1"),
            ExtractedEpisode(1, 2, "Capítulo 2", "https://site.example/ep/1x2")
        )
        val guide = listOf(
            ExtractedEpisode(1, 1, "Pilot", "guide://cinemeta/tt0903747/S1E1"),
            ExtractedEpisode(1, 2, "Cat's in the Bag...", "guide://cinemeta/tt0903747/S1E2"),
            ExtractedEpisode(1, 3, "...And the Bag's in the River", "guide://cinemeta/tt0903747/S1E3"),
            ExtractedEpisode(2, 1, "Seven Thirty-Seven", "guide://cinemeta/tt0903747/S2E1")
        )

        val merged = UniversalCatalogResolver.mergeEpisodesWithOfficialGuide(scraped, guide)
        assertEquals(4, merged.size)
        assertEquals("https://site.example/ep/1x1", merged[0].detailUrl)
        assertEquals("Pilot", merged[0].title)
        assertEquals("https://site.example/ep/1x2", merged[1].detailUrl)
        assertEquals("Cat's in the Bag...", merged[1].title)
        assertEquals("guide://cinemeta/tt0903747/S1E3", merged[2].detailUrl)
        assertEquals(2, merged[3].seasonNumber)
        assertEquals("Seven Thirty-Seven", merged[3].title)
    }

    @Test
    fun `preset sources catalog includes expanded Latino, anime, dorama, documentary, live, and open cinema sites without duplicate IDs or URLs`() {
        val providers = PresetSources.presetProviders
        val uniqueIds = providers.map { it.id }.toSet()
        val uniqueUrls = providers.map { it.url.trim().trimEnd('/').lowercase() }.toSet()
        assertEquals("Preset provider IDs must be strictly unique", providers.size, uniqueIds.size)
        assertEquals("Preset provider URLs must be strictly unique", providers.size, uniqueUrls.size)
        assertTrue("Expected expanded catalog with 120+ preset sites, got ${providers.size}", providers.size >= 120)
        assertTrue(providers.any { it.id == "preset_archive_tv" })
        assertTrue(providers.any { it.id == "preset_animeav1" })
        assertTrue(providers.any { it.id == "preset_estrenosdoramas" })
        assertTrue(providers.any { it.id == "preset_tokyvideo" })
        assertTrue(providers.any { it.id == "preset_mercadoplay" })
        assertTrue(providers.any { it.id == "preset_inkapelis" })
        assertTrue(providers.any { it.id == "preset_hdfull" })
        assertTrue(providers.any { it.id == "preset_aniwatch" })
        assertTrue(providers.any { it.id == "preset_doramasvip" })
        assertTrue(providers.any { it.id == "preset_documaniatv" })
        assertTrue(providers.any { it.id == "preset_tdtchannels_tv" })
        assertFalse(providers.any { it.url.isBlank() || it.name.isBlank() })
    }

    @Test
    fun `search screen opens site coverage status dialog and launches WebView search for Cloudflare site`() {
        var openedBrowserQuery = ""
        var openedBrowserUrl: String? = null

        val globalState = WebSearchState.SuccessGlobalSearching(
            query = "Dark",
            providerResults = listOf(
                ProviderSearchResult(
                    sourceId = UniversalCatalogResolver.UNIVERSAL_SOURCE_ID,
                    sourceName = UniversalCatalogResolver.UNIVERSAL_SOURCE_NAME,
                    sourceUrl = "https://v3-cinemeta.strem.io",
                    accentHex = UniversalCatalogResolver.UNIVERSAL_ACCENT_HEX,
                    isCustom = false,
                    state = ProviderSearchItemState.Success(
                        listOf(
                            CatalogMediaItem(
                                id = "u_dark",
                                title = "Dark",
                                posterUrl = "",
                                detailUrl = "universal://series/tt5753856",
                                sourceId = UniversalCatalogResolver.UNIVERSAL_SOURCE_ID,
                                sourceName = UniversalCatalogResolver.UNIVERSAL_SOURCE_NAME,
                                category = "Serie",
                                mediaType = MediaType.SERIES,
                                year = "2017"
                            )
                        )
                    )
                ),
                ProviderSearchResult(
                    sourceId = "preset_cuevana",
                    sourceName = "Cuevana 3",
                    sourceUrl = "https://cuevana.gs",
                    accentHex = "#06B6D4",
                    isCustom = false,
                    state = ProviderSearchItemState.Error(
                        SiteChallengeException(
                            code = 403,
                            host = "cuevana.gs",
                            challengeUrl = "https://cuevana.gs/?s=Dark",
                            isRecaptcha = false,
                            message = "Cloudflare challenge"
                        )
                    )
                )
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "Dark",
                    isGlobalSearch = true,
                    selectedSourceId = null,
                    activeSources = emptyList(),
                    searchState = globalState,
                    onQuerySubmit = {},
                    onEmptyQuerySubmit = {},
                    onClearSearch = {},
                    onToggleGlobalSearch = {},
                    onSelectSourceId = {},
                    onLoadMore = {},
                    onRetrySingleSearch = {},
                    onRetryGlobalProvider = {},
                    onClearCacheAndRetry = {},
                    onOpenMediaDetail = {},
                    onPlayMediaDirectly = {},
                    onSeeAllSources = {},
                    onOpenInternalBrowser = { q, url ->
                        openedBrowserQuery = q
                        openedBrowserUrl = url
                    }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_site_coverage_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("site_coverage_status_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("coverage_webview_preset_cuevana").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals("Dark", openedBrowserQuery)
        assertTrue(
            "Expected Cuevana search URL to open in WebView, got $openedBrowserUrl",
            openedBrowserUrl?.contains("cuevana.gs", ignoreCase = true) == true
        )
    }

    @Test
    fun `universal catalog strictExactTitleOnly keeps base title and franchise entries while dropping unrelated titles`() = runBlocking {
        val movieJson = """
            {
              "metas": [
                {"id": "tt0816692", "imdb_id": "tt0816692", "name": "Interstellar", "releaseInfo": "2014", "poster": ""}
              ]
            }
        """.trimIndent()
        val seriesJson = """
            {
              "metas": [
                {"id": "tt0903747", "imdb_id": "tt0903747", "name": "Breaking Bad", "releaseInfo": "2008-2013", "poster": ""}
              ]
            }
        """.trimIndent()
        val tvMazeJson = """
            [
              {"show": {"id": 169, "name": "Breaking Bad", "premiered": "2008-01-20", "externals": {"imdb": "tt0903747"}}},
              {"show": {"id": 527, "name": "Better Call Saul", "premiered": "2015-02-08", "externals": {"imdb": "tt3032476"}}},
              {"show": {"id": 999, "name": "Breaking Bad: The Movie", "premiered": "2019-10-11", "externals": {"imdb": "tt9243946"}}}
            ]
        """.trimIndent()

        val resolver = UniversalCatalogResolver(
            FakeJsonFetcher { url ->
                when {
                    url.contains("/catalog/movie/") -> movieJson
                    url.contains("/catalog/series/") -> seriesJson
                    url.contains("api.tvmaze.com/search/shows") -> tvMazeJson
                    else -> ""
                }
            }
        )

        val strictResults = resolver.searchUniversalCatalog("Breaking Bad", strictExactTitleOnly = true)
        assertEquals(2, strictResults.size)
        assertEquals("Breaking Bad", strictResults.first().title)
        assertEquals("universal://series/tt0903747", strictResults.first().detailUrl)
        assertTrue(strictResults.any { it.title == "Breaking Bad: The Movie" })
        assertTrue(strictResults.none { it.title == "Better Call Saul" || it.title == "Interstellar" })
    }

    @Test
    fun `universal catalog filters trailers and enforces candidateYear on year queries`() = runBlocking {
        val movieJson = """
            {
              "metas": [
                {"id": "tt1160419", "imdb_id": "tt1160419", "name": "Dune", "releaseInfo": "2021", "poster": "https://img.example/dune2021.jpg"},
                {"id": "tt0087182", "imdb_id": "tt0087182", "name": "Dune", "releaseInfo": "1984", "poster": "https://img.example/dune1984.jpg"},
                {"id": "tt9999999", "imdb_id": "tt9999999", "name": "Dune Official Trailer", "releaseInfo": "2021", "poster": ""}
              ]
            }
        """.trimIndent()
        val resolver = UniversalCatalogResolver(
            FakeJsonFetcher { url ->
                if (url.contains("/catalog/movie/")) movieJson else ""
            }
        )

        val results = resolver.searchUniversalCatalog("Dune 2021", strictExactTitleOnly = true)
        assertEquals(1, results.size)
        assertEquals("universal://movie/tt1160419", results.first().detailUrl)
        assertEquals("2021", results.first().year)
    }

    private class FakeJsonFetcher(
        private val responder: (String) -> String
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = responder(url)
        override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
        override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
    }
}
