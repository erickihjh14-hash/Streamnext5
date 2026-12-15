package com.streamnext.app.data.extractor

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.SiteVerificationRequest
import com.streamnext.app.data.model.SiteVerificationRetryAction
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.ui.screens.SearchScreen
import com.streamnext.app.ui.theme.CineHubTheme
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConnectionAndVerificationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun detectInteractiveChallenge_identifiesRecaptchaAndCloudflareAndIgnoresCatalogHtml() {
        val recaptchaHtml = """
            <html><head><title>Verification</title></head>
            <body><div class="g-recaptcha" data-sitekey="abc"></div>
            <script src="https://www.google.com/recaptcha/api.js"></script>
            <p>Please solve the captcha</p></body></html>
        """.trimIndent()
        val (recapChallenge, isRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(403, recaptchaHtml)
        assertTrue(recapChallenge)
        assertTrue(isRecap)

        val cfInterstitial = """
            <html><head><title>Just a moment...</title></head>
            <body><div id="cf-browser-verification">Checking your browser</div></body></html>
        """.trimIndent()
        val (cfChallenge, cfRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(200, cfInterstitial)
        assertTrue(cfChallenge)
        assertFalse(cfRecap)

        val normalMovieHtml = """
            <html><head><title>Peliculas HD Online</title></head>
            <body>
                <noscript>Please enable JavaScript to improve experience</noscript>
                <article class="movie-card"><a href="/pelicula/dune"><img src="poster.jpg"/><h2>Dune</h2></a></article>
                <article class="movie-card"><a href="/pelicula/matrix"><img src="poster2.jpg"/><h2>Matrix</h2></a></article>
            </body></html>
        """.trimIndent()
        val (normalChallenge, normalRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(200, normalMovieHtml)
        assertFalse(normalChallenge)
        assertFalse(normalRecap)
    }

    @Test
    fun adBlockerRules_allowsVerificationDomainsWhileBlockingAds() {
        assertFalse(AdBlockerRules.isBlockedUrl("https://www.google.com/recaptcha/api.js"))
        assertFalse(AdBlockerRules.isBlockedUrl("https://www.gstatic.com/recaptcha/releases/abc/recaptcha.js"))
        assertFalse(AdBlockerRules.isBlockedUrl("https://challenges.cloudflare.com/turnstile/v0/api.js"))
        assertFalse(AdBlockerRules.isBlockedUrl("https://js.hcaptcha.com/1/api.js"))
        assertTrue(AdBlockerRules.isBlockedUrl("https://ads.doubleclick.net/pixel"))
        assertTrue(AdBlockerRules.isBlockedUrl("https://cdn.popads.net/pop.js"))
    }

    @Test
    fun sessionCookieJar_importCookiesFromHeaderSharesWithSubdomains() {
        SessionCookieJar.clearShared()
        val count = SessionCookieJar.importCookiesFromHeader(
            url = "https://www3.animeflv.net/browse?q=naruto",
            rawCookieHeader = "cf_clearance=token_xyz_123; session_id=abc999"
        )
        assertEquals(2, count)

        val jar = SessionCookieJar()
        val loadedOnSameHost = jar.loadForRequest("https://www3.animeflv.net/browse?q=bleach".toHttpUrl())
        assertTrue(loadedOnSameHost.any { it.name == "cf_clearance" && it.value == "token_xyz_123" })

        val loadedOnApex = jar.loadForRequest("https://animeflv.net/".toHttpUrl())
        assertTrue(loadedOnApex.any { it.name == "cf_clearance" && it.value == "token_xyz_123" })
        SessionCookieJar.clearShared()
    }

    @Test
    fun webCatalogExtractor_mirrorFailoverRecoversWhenPrimaryDomainFails() = runBlocking {
        val fakeFetcher = object : WebPageFetcher {
            var requestedUrls = mutableListOf<String>()

            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return fetchHttpFast(url, useDesktopMode, referer, allowWebViewFallback = false)
            }

            override suspend fun fetchHttpFast(
                url: String,
                useDesktopMode: Boolean,
                referer: String?,
                allowWebViewFallback: Boolean
            ): String {
                requestedUrls.add(url)
                if (url.contains("cuevana.gs")) {
                    throw IOException("Simulated DNS/connect error on primary domain")
                }
                if (url.contains("cuevana.biz")) {
                    return """
                        <html><body>
                            <article class="movie-card">
                                <a href="https://cuevana.biz/pelicula/inception-2010">
                                    <img src="https://cuevana.biz/img/inception.jpg" />
                                    <h3>Inception</h3>
                                </a>
                            </article>
                            <article class="movie-card">
                                <a href="https://cuevana.biz/pelicula/interstellar-2014">
                                    <img src="https://cuevana.biz/img/interstellar.jpg" />
                                    <h3>Interstellar</h3>
                                </a>
                            </article>
                        </body></html>
                    """.trimIndent()
                }
                throw IOException("Unknown host")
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
        val source = ExtractionSourceDescriptor(
            id = "cuevana_test",
            name = "Cuevana",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#E50914"
        )

        val result = extractor.searchSource(source, "Inception", page = 1)
        assertTrue("Mirror failover should succeed", result.isSuccess)
        val items = result.getOrDefault(emptyList())
        assertEquals(1, items.size)
        assertEquals("Inception", items.first().title)
        assertTrue(items.first().detailUrl.contains("cuevana.biz"))
        assertTrue(fakeFetcher.requestedUrls.any { it.contains("cuevana.gs") })
        assertTrue(fakeFetcher.requestedUrls.any { it.contains("cuevana.biz") })
    }

    @Test
    fun searchScreen_displaysVerificationStripAndTriggersVerifyCallback() {
        var verifiedRequest: SiteVerificationRequest? = null
        val req = SiteVerificationRequest(
            sourceId = "animeflv",
            sourceName = "AnimeFLV",
            url = "https://www3.animeflv.net/browse?q=naruto",
            isRecaptcha = true,
            retryAction = SiteVerificationRetryAction.GlobalProviderSearch("animeflv", "naruto")
        )
        val sourceDesc = ExtractionSourceDescriptor(
            id = "animeflv",
            name = "AnimeFLV",
            url = "https://www3.animeflv.net",
            category = "Anime",
            accentHex = "#3B82F6"
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "naruto",
                    isGlobalSearch = true,
                    selectedSourceId = null,
                    activeSources = listOf(sourceDesc),
                    searchState = WebSearchState.SuccessGlobalSearching(
                        query = "naruto",
                        providerResults = listOf(
                            ProviderSearchResult(
                                sourceId = "animeflv",
                                sourceName = "AnimeFLV",
                                sourceUrl = "https://www3.animeflv.net",
                                accentHex = "#3B82F6",
                                isCustom = false,
                                state = ProviderSearchItemState.Success(emptyList())
                            )
                        )
                    ),
                    challengeProviders = listOf(req),
                    onVerifySite = { verifiedRequest = it },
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

        // Verify inline verification strip is hidden so only matching titles appear inline
        composeTestRule.onAllNodesWithTag("search_verification_strip").assertCountEquals(0)
        composeTestRule.onNodeWithTag("search_site_coverage_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("site_coverage_status_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("verify_site_chip_animeflv").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("animeflv", verifiedRequest?.sourceId)
    }

    @Test
    fun searchScreen_singleProviderChallengeShowsRecaptchaButton() {
        var triggeredVerify: SiteVerificationRequest? = null
        val sourceDesc = ExtractionSourceDescriptor(
            id = "cuevana",
            name = "Cuevana",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#E50914"
        )

        composeTestRule.setContent {
            CineHubTheme {
                SearchScreen(
                    searchQuery = "matrix",
                    isGlobalSearch = false,
                    selectedSourceId = "cuevana",
                    activeSources = listOf(sourceDesc),
                    searchState = WebSearchState.FailedSearching(
                        query = "matrix",
                        sourceName = "Cuevana",
                        error = SiteChallengeException(
                            code = 403,
                            host = "cuevana.gs",
                            challengeUrl = "https://cuevana.gs/?s=matrix",
                            isRecaptcha = true,
                            message = "cuevana.gs requiere completar reCAPTCHA"
                        ),
                        httpCode = 403
                    ),
                    onVerifySite = { triggeredVerify = it },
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

        composeTestRule.onNodeWithTag("search_verify_site_button").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("cuevana", triggeredVerify?.sourceId)
        assertTrue(triggeredVerify?.isRecaptcha == true)
    }
}
