package com.streamnext.app.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.ui.theme.CineHubTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StreamFlixSearchScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val cuevanaSource = ExtractionSourceDescriptor(
        id = "cuevana_gs",
        name = "Cuevana 3",
        url = "https://cuevana.gs",
        category = "Películas",
        accentHex = "#E50914"
    )

    private val animeFlvSource = ExtractionSourceDescriptor(
        id = "animeflv",
        name = "AnimeFLV",
        url = "https://www3.animeflv.net",
        category = "Anime",
        accentHex = "#0EA5E9"
    )

    @Test
    fun idleScreen_removesAllAiSearchUi_andAllowsProviderAndGenreSelection() {
        var selectedProviderId: String? = null
        var submittedQuery: String? = null

        val extractedPreview = CatalogMediaItem(
            id = "cat_1",
            title = "Dune: Parte Dos",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/dune-2",
            sourceId = "cuevana_gs",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2024"
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "",
                    isGlobalSearch = false,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    loadedCatalogItems = listOf(extractedPreview),
                    searchState = WebSearchState.Idle,
                    onQuerySubmit = { submittedQuery = it },
                    onEmptyQuerySubmit = {},
                    onClearSearch = {},
                    onToggleGlobalSearch = {},
                    onSelectSourceId = { selectedProviderId = it },
                    onLoadMore = {},
                    onRetrySingleSearch = {},
                    onRetryGlobalProvider = {},
                    onClearCacheAndRetry = {},
                    onOpenMediaDetail = {},
                    onPlayMediaDirectly = {},
                    onSeeAllSources = {},
                    onOpenInternalBrowser = { _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Verify all AI / Capibara / StreamRadar affordances are completely removed
        composeTestRule.onAllNodesWithTag("search_ai_image_button").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("ai_insight_card").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("capibara_results_section").assertCountEquals(0)

        // Extracted catalog preview for active provider is displayed
        composeTestRule.onNodeWithTag("search_provider_catalog_preview").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dune: Parte Dos").assertIsDisplayed()

        // StreamFlix Provider Picker lets user choose another website
        composeTestRule.onNodeWithTag("search_provider_picker_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_provider_chooser_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("provider_option_animeflv").performClick()
        composeTestRule.waitForIdle()
        assertEquals("animeflv", selectedProviderId)

        // Clicking a genre submits it directly to extract genre catalog
        composeTestRule.onNodeWithTag("search_idle_list")
            .performScrollToNode(hasTestTag("search_genre_terror"))
        composeTestRule.onNodeWithTag("search_genre_terror").performClick()
        assertEquals("Terror", submittedQuery)
    }

    @Test
    fun singleProviderSearch_rendersGridAndLoadMorePagination() {
        var loadedMore = false
        val items = listOf(
            CatalogMediaItem(
                id = "m1",
                title = "Batman Begins",
                posterUrl = "",
                detailUrl = "https://cuevana.gs/pelicula/batman-begins",
                sourceId = "cuevana_gs",
                sourceName = "Cuevana 3",
                category = "Películas",
                mediaType = MediaType.MOVIE,
                year = "2005"
            ),
            CatalogMediaItem(
                id = "m2",
                title = "The Dark Knight",
                posterUrl = "",
                detailUrl = "https://cuevana.gs/pelicula/the-dark-knight",
                sourceId = "cuevana_gs",
                sourceName = "Cuevana 3",
                category = "Películas",
                mediaType = MediaType.MOVIE,
                year = "2008"
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "batman",
                    isGlobalSearch = false,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    searchState = WebSearchState.SuccessSearching(
                        query = "batman",
                        sourceId = "cuevana_gs",
                        sourceName = "Cuevana 3",
                        results = items,
                        hasMore = true
                    ),
                    onQuerySubmit = {},
                    onEmptyQuerySubmit = {},
                    onClearSearch = {},
                    onToggleGlobalSearch = {},
                    onSelectSourceId = {},
                    onLoadMore = { loadedMore = true },
                    onRetrySingleSearch = {},
                    onRetryGlobalProvider = {},
                    onClearCacheAndRetry = {},
                    onOpenMediaDetail = {},
                    onPlayMediaDirectly = {},
                    onSeeAllSources = {},
                    onOpenInternalBrowser = { _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Cuevana 3 · 2 resultados").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_single_results_grid")
            .performScrollToNode(hasTestTag("search_load_more_button"))
        composeTestRule.onNodeWithTag("search_load_more_button").performClick()
        assertTrue(loadedMore)
    }

    @Test
    fun globalSearch_rendersProviderRowsAndHidesZeroResultProviders() {
        val hitItem = CatalogMediaItem(
            id = "m1",
            title = "Interstellar",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/interstellar",
            sourceId = "cuevana_gs",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2014"
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "interstellar",
                    isGlobalSearch = true,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    searchState = WebSearchState.SuccessGlobalSearching(
                        query = "interstellar",
                        providerResults = listOf(
                            ProviderSearchResult(
                                sourceId = "cuevana_gs",
                                sourceName = "Cuevana 3",
                                sourceUrl = "https://cuevana.gs",
                                accentHex = "#E50914",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(listOf(hitItem))
                            ),
                            ProviderSearchResult(
                                sourceId = "animeflv",
                                sourceName = "AnimeFLV",
                                sourceUrl = "https://www3.animeflv.net",
                                accentHex = "#0EA5E9",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(emptyList())
                            )
                        )
                    ),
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
                    onOpenInternalBrowser = { _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Cuevana 3 - 1 resultado").assertIsDisplayed()
        // La lista global antepone la franja de progreso: el resultado puede
        // quedar bajo el pliegue en la ventana del emulador; scroll hasta él.
        composeTestRule.onNodeWithTag("search_global_results_list")
            .performScrollToNode(androidx.compose.ui.test.hasText("Interstellar"))
        composeTestRule.onNodeWithText("Interstellar").assertIsDisplayed()
        // 0-result completed providers stay hidden cleanly
        composeTestRule.onNodeWithText("AnimeFLV - 0 resultados").assertDoesNotExist()
    }

    @Test
    fun globalSearch_whenAllProvidersReturnZero_displaysProgressAndActionableEmptyCard() {
        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "pelicula inexistente",
                    isGlobalSearch = true,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    searchState = WebSearchState.SuccessGlobalSearching(
                        query = "pelicula inexistente",
                        providerResults = listOf(
                            ProviderSearchResult(
                                sourceId = "cuevana_gs",
                                sourceName = "Cuevana 3",
                                sourceUrl = "https://cuevana.gs",
                                accentHex = "#E50914",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(emptyList())
                            ),
                            ProviderSearchResult(
                                sourceId = "animeflv",
                                sourceName = "AnimeFLV",
                                sourceUrl = "https://www3.animeflv.net",
                                accentHex = "#0EA5E9",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(emptyList())
                            )
                        )
                    ),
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
                    onOpenInternalBrowser = { _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_global_progress_strip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_global_empty_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cuevana 3 - 0 resultados").assertDoesNotExist()
    }

    @Test
    fun webCatalogExtractor_routesGenreQueriesToGenreUrlWithoutRequiringGenreInTitle() = runTest {
        val fakeHtml = """
            <html><body>
              <div class="MovieList">
                <article class="TPost C">
                  <a href="https://cuevana.gs/pelicula/el-conjuro">
                    <div class="Image"><img src="https://img.cuevana.gs/conjuro.jpg" /></div>
                    <h2 class="Title">El Conjuro</h2>
                  </a>
                </article>
                <article class="TPost C">
                  <a href="https://cuevana.gs/pelicula/hereditary">
                    <div class="Image"><img src="https://img.cuevana.gs/hereditary.jpg" /></div>
                    <h2 class="Title">Hereditary</h2>
                  </a>
                </article>
              </div>
            </body></html>
        """.trimIndent()

        val requestedUrls = mutableListOf<String>()
        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                requestedUrls.add(url)
                return if (url.contains("/genero/terror")) fakeHtml else "<html><body></body></html>"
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
            ): String? = null
        }

        val extractor = WebCatalogExtractor(fakeFetcher)
        val result = extractor.searchSource(cuevanaSource, "Terror", page = 1).getOrThrow()

        assertTrue(requestedUrls.any { it == "https://cuevana.gs/genero/terror" })
        assertEquals(listOf("El Conjuro", "Hereditary"), result.map { it.title })
    }

    @Test
    fun globalSearch_hidesLoadingErrorLocalInstantAndVerificationStripInline() {
        val hitItem = CatalogMediaItem(
            id = "m1",
            title = "Interstellar",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/interstellar",
            sourceId = "cuevana_gs",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2014"
        )
        val localNoiseItem = CatalogMediaItem(
            id = "loc1",
            title = "Interstellar",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/interstellar-local",
            sourceId = "cuevana_gs",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2014"
        )
        val req = com.streamnext.app.data.model.SiteVerificationRequest(
            sourceId = "animeflv",
            sourceName = "AnimeFLV",
            url = "https://www3.animeflv.net/browse?q=interstellar",
            isRecaptcha = true,
            retryAction = com.streamnext.app.data.model.SiteVerificationRetryAction.GlobalProviderSearch(
                "animeflv",
                "interstellar"
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "interstellar",
                    isGlobalSearch = true,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    loadedCatalogItems = listOf(localNoiseItem),
                    searchState = WebSearchState.SuccessGlobalSearching(
                        query = "interstellar",
                        providerResults = listOf(
                            ProviderSearchResult(
                                sourceId = "cuevana_gs",
                                sourceName = "Cuevana 3",
                                sourceUrl = "https://cuevana.gs",
                                accentHex = "#E50914",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(listOf(hitItem))
                            ),
                            ProviderSearchResult(
                                sourceId = "animeflv",
                                sourceName = "AnimeFLV",
                                sourceUrl = "https://www3.animeflv.net",
                                accentHex = "#0EA5E9",
                                isCustom = false,
                                state = ProviderSearchItemState.Loading
                            ),
                            ProviderSearchResult(
                                sourceId = "broken_site",
                                sourceName = "Sitio Caído",
                                sourceUrl = "https://broken.test",
                                accentHex = "#F59E0B",
                                isCustom = false,
                                state = ProviderSearchItemState.Error(IllegalStateException("HTTP 403"))
                            )
                        )
                    ),
                    challengeProviders = listOf(req),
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
                    onOpenInternalBrowser = { _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        // Matching site group + title are displayed
        composeTestRule.onNodeWithText("Cuevana 3 - 1 resultado").assertIsDisplayed()
        // Igual que en el test hermano: la franja de progreso puede dejar el
        // resultado bajo el pliegue en CI; scroll hasta él antes de afirmar.
        composeTestRule.onNodeWithTag("search_global_results_list")
            .performScrollToNode(androidx.compose.ui.test.hasText("Interstellar"))
        composeTestRule.onNodeWithText("Interstellar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_site_coverage_button").assertIsDisplayed()

        // Clutter stays hidden inline during active search
        composeTestRule.onAllNodesWithTag("search_instant_local_row").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("search_verification_strip").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("global_provider_animeflv").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("global_provider_broken_site").assertCountEquals(0)
    }

    @Test
    fun globalSearch_displaysStopEarlyButtonWhenHitsAndLoadingCoexist() {
        var stoppedEarly = false
        val hit = CatalogMediaItem(
            id = "m_fast",
            title = "Matrix",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/matrix",
            sourceId = "cuevana_gs",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "1999"
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "Matrix",
                    isGlobalSearch = true,
                    selectedSourceId = "cuevana_gs",
                    activeSources = listOf(cuevanaSource, animeFlvSource),
                    searchState = WebSearchState.SuccessGlobalSearching(
                        query = "Matrix",
                        providerResults = listOf(
                            ProviderSearchResult(
                                sourceId = "cuevana_gs",
                                sourceName = "Cuevana 3",
                                sourceUrl = "https://cuevana.gs",
                                accentHex = "#E50914",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(listOf(hit))
                            ),
                            ProviderSearchResult(
                                sourceId = "animeflv",
                                sourceName = "AnimeFLV",
                                sourceUrl = "https://www3.animeflv.net",
                                accentHex = "#0EA5E9",
                                isCustom = false,
                                state = ProviderSearchItemState.Loading
                            )
                        ),
                        isWave1Completed = true
                    ),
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
                    onOpenInternalBrowser = { _, _ -> },
                    onStopSearchEarly = { stoppedEarly = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_stop_early_button").assertIsDisplayed().performClick()
        assertTrue(stoppedEarly)
    }
}
