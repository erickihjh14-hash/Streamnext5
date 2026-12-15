package com.streamnext.app.core

import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.ui.components.MediaPosterCard
import com.streamnext.app.ui.theme.CineHubTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.system.measureTimeMillis

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LowEndPerformanceBenchmarkTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class CountingFetcher(
        private val responses: Map<String, String>
    ) : WebPageFetcher {
        var webViewRenders = 0
            private set

        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            return responses[url].orEmpty()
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
        ): String? {
            webViewRenders++
            return null
        }
    }

    @Test
    fun ultraLimitedDeviceProfile_capsConcurrencyRamAndVisualEffects() {
        val ultraLow = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 1024L,
            cpuCores = 2,
            sdkInt = Build.VERSION_CODES.P
        )

        assertTrue(ultraLow.isLowEnd)
        assertTrue(ultraLow.reduceVisualEffects)
        assertTrue(ultraLow.allowRgb565Bitmaps)
        assertTrue(ultraLow.catalogConcurrency <= 3)
        assertTrue(ultraLow.searchConcurrency <= 6)
        assertEquals(2, ultraLow.verificationConcurrency)
        assertTrue(ultraLow.coilMemoryCachePercent <= 0.10)
        assertTrue(ultraLow.httpMaxRequests <= 28)
    }

    @Test
    fun detailExtraction_doesNotLaunchHeavyWebViewWhenHttpAlreadyExtractedEpisodesAndStreams() = runBlocking {
        val seriesHtml = """
            <html>
              <head><meta property="og:title" content="Serie Veloz" /></head>
              <body>
                <iframe src="https://vidhidepro.com/v/abc123"></iframe>
                <div class="episodios">
                  <a href="https://cineweb.test/episodio/serie-veloz-1x1">1x1 Piloto</a>
                  <a href="https://cineweb.test/episodio/serie-veloz-1x2">1x2 Segundo</a>
                </div>
              </body>
            </html>
        """.trimIndent()
        val fetcher = CountingFetcher(
            mapOf("https://cineweb.test/serie/serie-veloz" to seriesHtml)
        )
        val extractor = WebCatalogExtractor(fetcher)
        val detail = extractor.extractMediaDetail(
            CatalogMediaItem(
                id = "s1",
                title = "Serie Veloz",
                posterUrl = "",
                detailUrl = "https://cineweb.test/serie/serie-veloz",
                sourceId = "src",
                sourceName = "CineWeb",
                category = "Series",
                mediaType = MediaType.SERIES
            )
        ).getOrThrow()

        assertEquals(2, detail.episodes.size)
        assertTrue(detail.streams.isNotEmpty())
        assertEquals(0, fetcher.webViewRenders)
    }

    @Test
    fun tokenBoundarySearch_processesLargeCatalogQuicklyWithoutRegexAllocationChurn() = runBlocking {
        val html = buildString {
            append("<html><body><div class='items'>")
            for (i in 1..40) {
                append(
                    "<article class='item'><a href='https://cuevana.gs/pelicula/pelicula-$i'>" +
                        "<img src='https://cuevana.gs/img/$i.jpg'/><h3>Película Prueba $i</h3></a></article>"
                )
            }
            append(
                "<article class='item'><a href='https://cuevana.gs/pelicula/avengers'>" +
                    "<img src='https://cuevana.gs/img/av.jpg'/><h3>Avengers</h3></a></article>"
            )
            append("</div></body></html>")
        }
        val fetcher = CountingFetcher(
            mapOf("https://cuevana.gs/search?q=avengers" to html)
        )
        val extractor = WebCatalogExtractor(fetcher)
        val source = ExtractionSourceDescriptor(
            id = "preset_cuevana",
            name = "Cuevana",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#06B6D4",
            isCustom = false
        )

        var lastCount = 0
        val elapsedMs = measureTimeMillis {
            repeat(10) { iter ->
                val results = extractor.searchSource(source, "avengers", page = 1).getOrThrow()
                if (iter == 0) lastCount = results.size
            }
        }
        assertEquals(1, lastCount)
        assertFalse(elapsedMs > 2_000L)
    }

    @Test
    fun sharedUiPerformanceState_rendersMediaPosterCardCleanlyInUltraLightMode() {
        val lowProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 1024L,
            cpuCores = 2,
            sdkInt = Build.VERSION_CODES.P
        )
        val netPolicy = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.DATA_SAVER,
            snapshot = NetworkEnvironmentSnapshot(isConnected = true, isMetered = true),
            isLowEndDevice = true
        )
        val uiState = UiPerformanceState(
            profile = lowProfile,
            networkPolicy = netPolicy,
            reducedGraphics = true
        )

        val item = CatalogMediaItem(
            id = "low1",
            title = "Película Ligera",
            posterUrl = "",
            detailUrl = "https://cineweb.test/pelicula/ligera",
            sourceId = "s1",
            sourceName = "CineWeb",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2025",
            qualityHint = "1080p"
        )

        composeTestRule.setContent {
            CineHubTheme {
                CompositionLocalProvider(LocalUiPerformanceState provides uiState) {
                    MediaPosterCard(
                        item = item,
                        accentColor = androidx.compose.ui.graphics.Color(0xFFE50914),
                        onClick = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("media_poster_low1").assertIsDisplayed()
    }
}
