package com.streamnext.app.data.extractor

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.streamnext.app.core.SourceHealthScanner
import com.streamnext.app.core.SourceHealthStatus
import com.streamnext.app.data.addons.ExternalAddonClient
import com.streamnext.app.data.addons.ExternalAddonManager
import com.streamnext.app.data.addons.ExternalAddonType
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.PresetStreamingProvider
import com.streamnext.app.ui.screens.NativePlayerScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.ActivePlaybackSession
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HybridPlayerHealthAndAddonsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        SourceHealthScanner.clearForTests()
        ExternalAddonManager.clearForTests()
    }

    @After
    fun tearDown() {
        SourceHealthScanner.clearForTests()
        ExternalAddonManager.clearForTests()
    }

    @Test
    fun mediaUrlSanitizer_validatesAndEncodesSpacesBracketsUnicodeAndLocalUris() {
        val rawTrickyUrl = "https://cdn.video-stream.net/hls/Película [1080p]|Latino {v2}/master.m3u8?token=abc%20123&sig=a|b"
        assertTrue(MediaUrlSanitizer.isValidPlayableUri(rawTrickyUrl))

        val sanitized = MediaUrlSanitizer.sanitizeMediaUrl(rawTrickyUrl)
        assertFalse(sanitized.contains(" "))
        assertFalse(sanitized.contains("["))
        assertFalse(sanitized.contains("]"))
        assertFalse(sanitized.contains("|"))
        assertFalse(sanitized.contains("{"))
        // Must NOT double-encode existing %20
        assertTrue(sanitized.contains("token=abc%20123"))
        assertEquals("cdn.video-stream.net", MediaUrlSanitizer.extractHostSafely(rawTrickyUrl))
        assertEquals("https://cdn.video-stream.net", MediaUrlSanitizer.extractOriginSafely(rawTrickyUrl))

        // Offline local URIs must be accepted without false "servidor no válido" errors
        assertTrue(MediaUrlSanitizer.isValidPlayableUri("file:///data/user/0/app/files/movie.mp4", isOffline = true))
        assertTrue(MediaUrlSanitizer.isValidPlayableUri("content://com.streamnext.app.provider/video/42", isOffline = true))

        // Truly invalid URLs must still be rejected
        assertFalse(MediaUrlSanitizer.isValidPlayableUri("not-a-valid-host-url"))
        assertFalse(MediaUrlSanitizer.isValidPlayableUri("https:///missing-host.m3u8"))
        assertFalse(MediaUrlSanitizer.isValidPlayableUri(""))
    }

    @Test
    fun sourceHealthScanner_repairsDeadPrimaryViaKnownMirrorAndHidesDeadSources() = runTest {
        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                val lower = url.lowercase()
                return when {
                    lower.contains("cuevana.biz") -> throw HttpStatusException(522, "cuevana.biz", "Origin timeout")
                    lower.contains("cuevana3.eu") || lower.contains("cuevana.is") || lower.contains("cuevana.si") ->
                        "<html><head><title>Cuevana Mirror</title></head><body>" + "Peliculas HD Online ".repeat(25) + "</body></html>"
                    lower.contains("dead-site-test.invalid") ->
                        "<html><body>This domain is for sale on SedoParking</body></html>"
                    lower.contains("healthy-cinema.test") ->
                        "<html><head><title>Healthy</title></head><body>" + "Estrenos 2026 ".repeat(25) + "</body></html>"
                    else -> throw HttpStatusException(404, "unknown", "Not found")
                }
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
        }

        val providers = listOf(
            PresetStreamingProvider(
                id = "preset_cuevana",
                name = "Cuevana",
                url = "https://cuevana.biz/",
                category = "Películas",
                description = "Test Cuevana",
                accentHex = "#E50914"
            ),
            PresetStreamingProvider(
                id = "preset_dead",
                name = "Sitio Caído",
                url = "https://dead-site-test.invalid/",
                category = "Películas",
                description = "Dead",
                accentHex = "#E50914"
            ),
            PresetStreamingProvider(
                id = "preset_healthy",
                name = "Cine Sano",
                url = "https://healthy-cinema.test/",
                category = "Películas",
                description = "Healthy",
                accentHex = "#10B981"
            )
        )

        val state = SourceHealthScanner.scanAndRepairSources(providers, fakeFetcher, force = true)
        assertEquals(SourceHealthStatus.REPAIRED, state.records["preset_cuevana"]?.status)
        assertTrue(SourceHealthScanner.resolveEffectiveUrl("preset_cuevana", "https://cuevana.biz/") != "https://cuevana.biz/")
        assertEquals(SourceHealthStatus.DEAD, state.records["preset_dead"]?.status)
        assertTrue(SourceHealthScanner.isSourceHiddenAsDead("preset_dead"))
        assertEquals(SourceHealthStatus.ONLINE, state.records["preset_healthy"]?.status)
        assertFalse(SourceHealthScanner.isSourceHiddenAsDead("preset_healthy"))

        SourceHealthScanner.setHideDeadSources(false)
        assertFalse(SourceHealthScanner.isSourceHiddenAsDead("preset_dead"))
    }

    @Test
    fun externalAddonClient_installsAndParsesStremioManifestCatalogMetaEpisodesAndStreams() = runTest {
        val manifestJson = """
            {
              "id": "org.streamnext.demo",
              "version": "2.1.0",
              "name": "CineAddon HD",
              "description": "Películas y series en JSON",
              "resources": ["catalog", "meta", "stream"],
              "types": ["movie", "series"],
              "catalogs": [
                { "type": "series", "id": "top-series", "name": "Top Series", "extra": [{"name": "search"}] }
              ]
            }
        """.trimIndent()

        val catalogJson = """
            {
              "metas": [
                {
                  "id": "tt9999001",
                  "type": "series",
                  "name": "Aventura Espacial",
                  "poster": "https://img.addon.test/aventura.jpg",
                  "releaseInfo": "2026"
                }
              ]
            }
        """.trimIndent()

        val metaJson = """
            {
              "meta": {
                "id": "tt9999001",
                "type": "series",
                "name": "Aventura Espacial",
                "description": "Serie completa en 4K",
                "genres": ["Sci-Fi", "Aventura"],
                "videos": [
                  { "id": "tt9999001:1:1", "season": 1, "episode": 1, "title": "Piloto" },
                  { "id": "tt9999001:1:2", "season": 1, "episode": 2, "title": "Órbita" }
                ]
              }
            }
        """.trimIndent()

        val streamJson = """
            {
              "streams": [
                {
                  "name": "CDN 1080p",
                  "title": "Latino HLS",
                  "url": "https://cdn.addon.test/series/ep1 [1080p]/master.m3u8",
                  "behaviorHints": {
                    "proxyHeaders": {
                      "request": {
                        "Referer": "https://addon.test/"
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return when {
                    url.endsWith("/manifest.json") -> manifestJson
                    url.contains("/catalog/series/top-series") -> catalogJson
                    url.contains("/meta/series/tt9999001.json") -> metaJson
                    url.contains("/stream/series/") -> streamJson
                    else -> ""
                }
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
        }

        val client = ExternalAddonClient(fakeFetcher)
        val addon = client.inspectAndCreateAddon("https://addon.test/manifest.json").getOrThrow()
        assertEquals(ExternalAddonType.STREMIO_JSON, addon.type)
        assertEquals("CineAddon HD", addon.name)
        assertTrue(addon.supportsCatalog && addon.supportsMeta && addon.supportsStreams)

        ExternalAddonManager.addOrUpdate(addon)

        val items = client.fetchCatalog(addon)
        assertEquals(1, items.size)
        assertEquals("Aventura Espacial", items[0].title)
        assertTrue(ExternalAddonClient.isAddonDetailRef(items[0].detailUrl))

        val detail = client.extractAddonDetail(addon, items[0])
        assertEquals("Serie completa en 4K", detail.fullSynopsis)
        assertEquals(2, detail.episodes.size)
        assertEquals("Piloto", detail.episodes[0].title)

        val epStreams = client.extractAddonStreamsForRef(detail.episodes[0].detailUrl)
        assertEquals(1, epStreams.size)
        assertTrue(epStreams[0].isDirectMedia)
        assertEquals("https://addon.test/", epStreams[0].refererUrl)
        assertFalse(epStreams[0].url.contains(" "))
    }

    @Test
    fun externalAddonClient_parsesM3uPlaylistAndSimpleJsonCatalog() = runTest {
        val m3uPayload = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="https://img.tv/ch1.png" group-title="Películas",Cine Acción HD
            https://live.tv.test/cine/master.m3u8
            #EXTINF:-1 group-title="Deportes",Deportes 24/7
            https://live.tv.test/deportes/index.m3u8
        """.trimIndent()

        val simpleJson = """
            {
              "name": "Mi Catálogo JSON",
              "items": [
                {
                  "title": "Documental Océano",
                  "type": "movie",
                  "poster": "https://img.json.test/oceano.jpg",
                  "streamUrl": "https://cdn.json.test/oceano.mp4",
                  "year": "2025"
                }
              ]
            }
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return if (url.endsWith(".m3u")) m3uPayload else simpleJson
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
        }

        val client = ExternalAddonClient(fakeFetcher)
        val m3uAddon = client.inspectAndCreateAddon("https://listas.test/canales.m3u").getOrThrow()
        assertEquals(ExternalAddonType.M3U_PLAYLIST, m3uAddon.type)
        val m3uItems = client.fetchCatalog(m3uAddon)
        assertEquals(2, m3uItems.size)
        assertEquals("Cine Acción HD", m3uItems[0].title)
        assertEquals(MediaType.MOVIE, m3uItems[0].mediaType)

        val jsonAddon = client.inspectAndCreateAddon("https://listas.test/catalog.json").getOrThrow()
        assertEquals(ExternalAddonType.SIMPLE_JSON, jsonAddon.type)
        val jsonItems = client.fetchCatalog(jsonAddon)
        assertEquals(1, jsonItems.size)
        assertEquals("Documental Océano", jsonItems[0].title)
    }

    @Test
    fun nativePlayerScreen_switchesCleanlyBetweenNativeEngineModesWithoutWebOverlay() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val shadowCm = org.robolectric.Shadows.shadowOf(cm)
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val onlineCaps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            org.robolectric.Shadows.shadowOf(onlineCaps).apply {
                addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            shadowCm.setNetworkCapabilities(activeNetwork, onlineCaps)
        }

        val session = ActivePlaybackSession(
            title = "Película Motor Nativo",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/nativo",
            streams = listOf(
                ExtractedStream(
                    label = "Embed Protegido",
                    url = "https://embed.cineweb.test/e/nativo",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "StreamWeb"
        )

        composeTestRule.setContent {
            CineHubTheme {
                NativePlayerScreen(
                    session = session,
                    onClose = {},
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Removed Web Blindado toggle does not exist; Engine selector exposes all native modes cleanly
        composeTestRule.onNodeWithTag("native_player_mode_toggle_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("native_player_engine_selector_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("player_engine_selector_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_mode_exo_deep_native").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Stays strictly inside the native player with zero Web Blindado surface
        composeTestRule.onNodeWithTag("hardened_web_player_surface").assertDoesNotExist()
        composeTestRule.onNodeWithTag("native_player_engine_selector_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("engine_mode_exo_local_proxy").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hardened_web_player_surface").assertDoesNotExist()
        composeTestRule.onNodeWithTag("native_player_engine_selector_button").assertIsDisplayed()
    }
}
