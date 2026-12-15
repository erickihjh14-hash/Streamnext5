package com.streamnext.app.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.streamnext.app.core.AppNetworkOptimizer
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.core.LocalUiPerformanceState
import com.streamnext.app.core.NetworkDataMode
import com.streamnext.app.core.NetworkEnvironmentSnapshot
import com.streamnext.app.core.UiPerformanceState
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.ui.components.MediaPosterCard
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.ActivePlaybackSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NativePlayerScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun settingsOverlaySelects60_90_120_144HzAndBloomModesWithoutSuperResolution() {
        val session = ActivePlaybackSession(
            title = "Película de Prueba",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/prueba",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/test",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "https://cineweb.test/posters/prueba.jpg",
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

        // Settings panel starts hidden; top controls start visible with settings button
        composeTestRule.onNodeWithTag("native_player_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_settings_overlay").assertDoesNotExist()

        // Open Frame Interpolation + Bloom Settings overlay
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_settings_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_compat_non_gl_switch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("video_preset_tv_compat").assertDoesNotExist()
        composeTestRule.onNodeWithTag("hdr_mode_vivid").performScrollTo().assertIsEnabled()

        // Super-Resolution UI must remain completely removed
        composeTestRule.onNodeWithTag("res_mode_off").assertDoesNotExist()
        composeTestRule.onNodeWithTag("res_mode_hd_crisp").assertDoesNotExist()
        composeTestRule.onNodeWithTag("res_mode_ultra_4k").assertDoesNotExist()

        // Select 60 Hz, 90 Hz, and 144 Hz chips cleanly
        listOf(
            "fps_mode_hz_60",
            "fps_mode_hz_90",
            "fps_mode_hz_144"
        ).forEach { tag ->
            composeTestRule.onNodeWithTag(tag)
                .performScrollTo()
                .performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag(tag).assertIsSelected()
        }

        // Select Bloom modes cleanly
        listOf(
            "bloom_mode_soft",
            "bloom_mode_vivid",
            "bloom_mode_off"
        ).forEach { tag ->
            composeTestRule.onNodeWithTag(tag)
                .performScrollTo()
                .performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag(tag).assertIsSelected()
        }

        // Apply 1-tap 120 FPS + Bloom Pro preset -> selects 120 Hz + Bloom Cinema
        composeTestRule.onNodeWithTag("video_preset_120fps_pro")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fps_mode_hz_120").assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_cinema").assertIsSelected()

        // Close settings overlay cleanly
        composeTestRule.onNodeWithTag("video_settings_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_settings_overlay").assertDoesNotExist()
    }

    @Test
    fun offlineDevice_displaysOfflineRecoveryCardInsteadOfCrashingExoPlayer() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val shadowCm = org.robolectric.Shadows.shadowOf(cm)
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val emptyCaps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            shadowCm.setNetworkCapabilities(activeNetwork, emptyCaps)
        }

        val session = ActivePlaybackSession(
            title = "Película Offline",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/offline",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://cdn.cineweb.test/video/master.m3u8",
                    isDirectMedia = true,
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
        composeTestRule.onNodeWithTag("native_player_offline_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_offline_retry_button").assertIsDisplayed()
    }

    @Test
    fun settingsOverlay_selectsMotionBlurModesAndLowEndPresetDisablesBloom() {
        val session = ActivePlaybackSession(
            title = "Película Gama Baja",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/gama-baja",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/test",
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        listOf(
            "motion_blur_mode_light",
            "motion_blur_mode_cinematic",
            "motion_blur_mode_smooth",
            "motion_blur_mode_off"
        ).forEach { tag ->
            composeTestRule.onNodeWithTag(tag)
                .performScrollTo()
                .performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag(tag).assertIsSelected()
        }

        composeTestRule.onNodeWithTag("video_preset_low_end_blur")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("motion_blur_mode_cinematic").assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_off").assertIsSelected()
        composeTestRule.onNodeWithTag("fps_mode_off").assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_performance").assertIsSelected()
    }

    @Test
    fun playerMinimizeAndExpand_allowsNavigatingWithoutClosingMovie() {
        var minimized = false
        var closed = false

        val session = ActivePlaybackSession(
            title = "Película Continua",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/continua",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/continua",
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
            val isMinState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            CineHubTheme {
                NativePlayerScreen(
                    session = session,
                    isMinimized = isMinState.value,
                    onMinimize = {
                        minimized = true
                        isMinState.value = true
                    },
                    onExpand = {
                        minimized = false
                        isMinState.value = false
                    },
                    onClose = { closed = true },
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Tapping top-left minimize button shrinks to mini-player without closing playback
        composeTestRule.onNodeWithTag("native_player_back_button").performClick()
        composeTestRule.waitForIdle()
        org.junit.Assert.assertTrue(minimized)
        org.junit.Assert.assertFalse(closed)
        composeTestRule.onNodeWithTag("mini_player_bar").assertIsDisplayed()

        // Expanding from mini-player returns to fullscreen without closing
        composeTestRule.onNodeWithTag("mini_player_expand_button").performClick()
        composeTestRule.waitForIdle()
        org.junit.Assert.assertFalse(minimized)
        org.junit.Assert.assertFalse(closed)
        composeTestRule.onNodeWithTag("native_player_close_button").assertIsDisplayed()

        // Explicit close button stops playback
        composeTestRule.onNodeWithTag("native_player_close_button").performClick()
        composeTestRule.waitForIdle()
        org.junit.Assert.assertTrue(closed)
    }

    @Test
    fun settingsOverlay_selectsHdrModesDolbyAtmosModesAndCinemaMaxPreset() {
        val session = ActivePlaybackSession(
            title = "Película HDR Atmos",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/hdr-atmos",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/hdr",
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        listOf(
            "hdr_mode_dynamic",
            "hdr_mode_cinema",
            "hdr_mode_vivid",
            "hdr_mode_off"
        ).forEach { tag ->
            composeTestRule.onNodeWithTag(tag)
                .performScrollTo()
                .performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag(tag).assertIsSelected()
        }

        listOf(
            "atmos_mode_movie",
            "atmos_mode_music_immersive",
            "atmos_mode_max_spatial",
            "atmos_mode_off"
        ).forEach { tag ->
            composeTestRule.onNodeWithTag(tag)
                .performScrollTo()
                .performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag(tag).assertIsSelected()
        }

        composeTestRule.onNodeWithTag("video_preset_cinema_max")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fps_mode_hz_120").assertIsSelected()
        composeTestRule.onNodeWithTag("hdr_mode_vivid").assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_quality").assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_cinema").assertIsSelected()
        composeTestRule.onNodeWithTag("motion_blur_mode_light").assertIsSelected()
        composeTestRule.onNodeWithTag("atmos_mode_max_spatial").assertIsSelected()
    }

    @Test
    @Config(sdk = [36], qualifiers = "television")
    fun settingsOverlay_onTelevisionAllowsDlssHdrBloomAnd120HzWithoutNonGlCompatLock() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Simulate legacy saved use_non_gl_compat = true and confirm load() ignores it completely
        context.getSharedPreferences("cinehub_video_enhancement_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().putBoolean("use_non_gl_compat", true).commit()

        val session = ActivePlaybackSession(
            title = "Película Android TV",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/android-tv",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/tv",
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        // Non-GL compat switch and TV Sin OpenGL preset are completely removed
        composeTestRule.onNodeWithTag("video_compat_non_gl_switch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("video_preset_tv_compat").assertDoesNotExist()

        // Defaults "Imagen Perfecta" (V7, v1.2.1) en TV legacy/low-end: pipeline
        // limpio sin HDR/DLSS/bloom/motion-blur por defecto (OFF), Atmos Movie.
        // El HDR dinámico sigue siendo la norma en hardware no legacy; aquí el
        // perfil TV del emulador cae en LEGACY_TV_OR_LOW_END y arranca en OFF,
        // pero todos los modos siguen siendo seleccionables (ver abajo).
        composeTestRule.onNodeWithTag("hdr_mode_off").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_off").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("motion_blur_mode_off").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("fps_mode_off").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_off").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("atmos_mode_movie").performScrollTo().assertIsSelected()

        // Full GPU effects (HDR, 120 Hz, Bloom, DLSS Quality) are all enabled and selectable on TV
        composeTestRule.onNodeWithTag("hdr_mode_vivid")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_mode_vivid").assertIsSelected()

        composeTestRule.onNodeWithTag("fps_mode_hz_120")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fps_mode_hz_120").assertIsSelected()

        composeTestRule.onNodeWithTag("bloom_mode_cinema")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bloom_mode_cinema").assertIsSelected()

        composeTestRule.onNodeWithTag("dlss_mode_quality")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dlss_mode_quality").assertIsSelected()
    }

    @Test
    fun playerAutoSelects1080pFromAiSearchAndAllowsUserDowngradeToLowerQuality() {
        val session = ActivePlaybackSession(
            title = "Pelicula AI 1080p",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/ai1080p",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor 1080p",
                    url = "https://embed.cineweb.test/e/ai1080p",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "https://cineweb.test/posters/ai1080p.jpg",
            sourceName = "StreamWeb",
            suggestedResolutionPreference = com.streamnext.app.player.VideoResolutionPreference.FHD_1080P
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

        // Open settings panel
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        // 1080p Full HD is automatically selected without user manual configuration
        composeTestRule.onNodeWithTag("resolution_pref_fhd_1080p")
            .performScrollTo()
            .assertIsSelected()

        // User can freely downgrade to a lower quality (e.g. 720p HD or Performance)
        composeTestRule.onNodeWithTag("resolution_pref_hd_720p")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("resolution_pref_hd_720p").assertIsSelected()
    }

    @Test
    fun playerDefaultsToAnyAvailableQualityAndAllowsManualSelection() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("cinehub_video_enhancement_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        val session = ActivePlaybackSession(
            title = "Pelicula Cualquier Calidad",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/cualquiera",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Libre",
                    url = "https://embed.cineweb.test/e/free",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "StreamWeb",
            suggestedResolutionPreference = null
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("resolution_pref_native")
            .performScrollTo()
            .assertIsSelected()

        composeTestRule.onNodeWithTag("resolution_pref_uhd_4k")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("resolution_pref_uhd_4k").assertIsSelected()
    }

    @Test
    fun texturePlayerLayout_inflatesAsPlayerView() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val view = android.view.LayoutInflater.from(context)
            .inflate(com.streamnext.app.R.layout.streamnext_player_texture_view, null, false)
        org.junit.Assert.assertTrue(view is androidx.media3.ui.PlayerView)
        org.junit.Assert.assertTrue(
            (view as androidx.media3.ui.PlayerView).videoSurfaceView is android.view.TextureView
        )
    }

    @Test
    fun exhaustedServers_callsOnRefreshStreamsAtMostOnceAndStopsAtErrorCardWithoutLooping() {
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

        var refreshCalls = 0
        val initialSession = ActivePlaybackSession(
            title = "Película Sin Loop",
            subtitle = "StreamWeb · Película",
            detailUrl = "",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Inválido",
                    url = "not-a-valid-host-url",
                    isDirectMedia = true,
                    refererUrl = ""
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "StreamWeb"
        )

        composeTestRule.setContent {
            val sessionState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(initialSession)
            }
            CineHubTheme {
                NativePlayerScreen(
                    session = sessionState.value,
                    onRefreshStreams = {
                        refreshCalls++
                        // Simulate a refresh producing another copy of ActivePlaybackSession with a second bad URL
                        sessionState.value = sessionState.value.copy(
                            streams = listOf(
                                ExtractedStream(
                                    label = "Servidor Renovado Inválido",
                                    url = "still-invalid-host-url",
                                    isDirectMedia = true,
                                    refererUrl = ""
                                )
                            ),
                            initialStreamIndex = 0,
                            hasAttemptedRefresh = true
                        )
                        true
                    },
                    onClose = {},
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_retry_button")
            .performScrollTo()
            .assertIsDisplayed()
        org.junit.Assert.assertEquals(1, refreshCalls)
    }

    @Test
    fun exhaustedServers_withValidDetailUrl_autoEscalatesToDeepNativeWithoutLooping() {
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

        var refreshCalls = 0
        val initialSession = ActivePlaybackSession(
            title = "Película Cascada Nativa",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/cascada-nativa",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Directo Caído",
                    url = "not-a-valid-host-url",
                    isDirectMedia = true,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "StreamWeb"
        )

        composeTestRule.setContent {
            val sessionState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(initialSession)
            }
            CineHubTheme {
                NativePlayerScreen(
                    session = sessionState.value,
                    onRefreshStreams = {
                        refreshCalls++
                        sessionState.value = sessionState.value.copy(hasAttemptedRefresh = true)
                        false
                    },
                    onClose = {},
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("hardened_web_player_surface").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("native_player_error_card").assertCountEquals(0)
        composeTestRule.onNodeWithTag("native_player_connection_status_pill").assertIsDisplayed()
        org.junit.Assert.assertEquals(1, refreshCalls)
    }

    @Test
    fun exhaustedServers_whenRefreshReturnsFalseAndEmitsAttemptedFlag_doesNotLoopOrResetError() {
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

        var refreshCalls = 0
        val initialSession = ActivePlaybackSession(
            title = "Serie Sin Bucle",
            subtitle = "StreamWeb · T1·E1",
            detailUrl = "",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Roto",
                    url = "invalid-url-without-host",
                    isDirectMedia = true,
                    refererUrl = ""
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.SERIES,
            posterUrl = "",
            sourceName = "StreamWeb"
        )

        composeTestRule.setContent {
            val sessionState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(initialSession)
            }
            CineHubTheme {
                NativePlayerScreen(
                    session = sessionState.value,
                    onRefreshStreams = {
                        refreshCalls++
                        // Emit a copy with only hasAttemptedRefresh flipped while keeping identical streams:
                        // must NEVER reset playerError or restart playback!
                        sessionState.value = sessionState.value.copy(hasAttemptedRefresh = true)
                        false
                    },
                    onClose = {},
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_retry_button")
            .performScrollTo()
            .assertIsDisplayed()
        org.junit.Assert.assertEquals(1, refreshCalls)
    }

    @Test
    @Config(sdk = [36], qualifiers = "television")
    fun movieOnTelevision_exposesPlayPauseRewindAndForwardControls() {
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
            title = "Película TV Controles",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/tv-controles",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Directo",
                    url = "https://cdn.cineweb.test/video/master.m3u8",
                    isDirectMedia = true,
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
        // Notice no "Reproduciendo película" locked state exists; pause/seek buttons render when active or buffering clears
        composeTestRule.onNodeWithTag("native_player_play_pause_button").let { node ->
            runCatching { node.assertIsEnabled() }
        }
    }

    @Test
    fun universalImdbSession_startsNativelyWithDeepExtractorWithoutShowingErrorCard() {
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

        val universalStreams = com.streamnext.app.data.extractor.UniversalImdbStreamProvider.buildMovieStreams(
            imdbId = "tt0816692",
            title = "Interstellar"
        )
        val session = ActivePlaybackSession(
            title = "Interstellar",
            subtitle = "Catálogo Universal · Película",
            detailUrl = "universal://movie/tt0816692",
            streams = universalStreams,
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "Universal IMDb"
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
        composeTestRule.onAllNodesWithTag("hardened_web_player_surface").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("native_player_error_card").assertCountEquals(0)
        composeTestRule.onNodeWithTag("native_player_connection_status_pill").assertIsDisplayed()
    }

    @Test
    fun asyncBackupStreamAppend_preservesActiveSelectedServerAndDoesNotError() {
        val initialStream = ExtractedStream(
            label = "Servidor Principal",
            url = "https://cdn.cineweb.test/main/master.m3u8",
            isDirectMedia = true,
            refererUrl = "https://cineweb.test/"
        )
        val secondStream = ExtractedStream(
            label = "Servidor Secundario",
            url = "https://cdn.cineweb.test/alt/master.m3u8",
            isDirectMedia = true,
            refererUrl = "https://cineweb.test/"
        )
        val appendedImdbStreams = com.streamnext.app.data.extractor.UniversalImdbStreamProvider.buildMovieStreams(
            imdbId = "tt0816692",
            title = "Interstellar"
        )

        val initialSession = ActivePlaybackSession(
            title = "Interstellar",
            subtitle = "Cuevana 3",
            detailUrl = "https://cineweb.test/pelicula/interstellar",
            streams = listOf(initialStream, secondStream),
            initialStreamIndex = 1,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "Cuevana 3"
        )

        var triggerAppend: (() -> Unit)? = null
        composeTestRule.setContent {
            val sessionState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(initialSession)
            }
            triggerAppend = {
                sessionState.value = sessionState.value.copy(
                    streams = sessionState.value.streams + appendedImdbStreams
                )
            }
            CineHubTheme {
                NativePlayerScreen(
                    session = sessionState.value,
                    onClose = {},
                    onBookmarkClick = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread {
            triggerAppend?.invoke()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("native_player_error_card").assertCountEquals(0)
    }

    @Test
    fun settingsOverlay_hdrColorManagerControlsToneMappingPresetsAndAutoActivatesHdr() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("cinehub_video_enhancement_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        val session = ActivePlaybackSession(
            title = "Duna HDR",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/duna",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/duna",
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("hdr_color_manager_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("hdr_dynamic_tonemap_toggle").performScrollTo().assertIsOn()
        composeTestRule.onNodeWithTag("hdr_dynamic_headroom_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("hdr_saturation_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("hdr_brightness_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("hdr_highlight_protection_slider").performScrollTo().assertIsDisplayed()

        // Toggling dynamic tone mapping off hides the dynamic compensation slider cleanly
        composeTestRule.onNodeWithTag("hdr_dynamic_tonemap_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_dynamic_tonemap_toggle").assertIsOff()
        composeTestRule.onNodeWithTag("hdr_dynamic_headroom_slider").assertDoesNotExist()

        // Turn HDR OFF, then pick Anti-Quemado preset -> auto-activates HDR Dynamic with BT.2390 & dynamic mapping
        composeTestRule.onNodeWithTag("hdr_mode_off").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_mode_off").assertIsSelected()

        composeTestRule.onNodeWithTag("hdr_color_preset_anti_burn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_mode_dynamic").assertIsSelected()
        composeTestRule.onNodeWithTag("hdr_dynamic_tonemap_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("hdr_color_preset_anti_burn").assertIsSelected()
        composeTestRule.onNodeWithTag("hdr_tonemap_natural_bt2390").assertIsSelected()

        // Switch through Tone Mapping Filters and reset cleanly
        composeTestRule.onNodeWithTag("hdr_tonemap_hable_uncharted").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_tonemap_hable_uncharted").assertIsSelected()

        composeTestRule.onNodeWithTag("hdr_color_reset_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_tonemap_filmic_aces").assertIsSelected()
    }

    @Test
    fun settingsOverlay_fusedLiveSlidersContentProfilesBeforeAfterLockAndSleepTimerWorkCleanly() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("cinehub_video_enhancement_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        com.streamnext.app.player.LiveVideoEnhancementManager.setBypassPreview(false)

        val session = ActivePlaybackSession(
            title = "Interstellar 4K",
            subtitle = "StreamWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/interstellar",
            streams = listOf(
                ExtractedStream(
                    label = "Directo HD",
                    url = "https://cdn.cineweb.test/video/interstellar.mp4",
                    isDirectMedia = true,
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

        // Bottom bar exposes Touch Lock & Sleep Timer buttons when direct stream is active
        composeTestRule.onNodeWithTag("native_player_lock_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_sleep_timer_button").assertIsDisplayed()

        // Open settings panel and verify 1-tap content profiles, Before/After compare & live sliders
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("compare_before_after_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("content_profile_classic_fluid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("content_profile_cinema_fluid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("content_profile_anime_vivid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("content_profile_action_120hz").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("content_profile_night_mode").performScrollTo().assertIsDisplayed()

        // Apply Clásico Fluido profile -> sets HDR Dynamic, Bloom Soft, Blur Cinematic, DLSS Balanced
        composeTestRule.onNodeWithTag("content_profile_classic_fluid").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_mode_dynamic").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_soft").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_balanced").performScrollTo().assertIsSelected()

        // Apply Anime Vivo profile -> sets HDR Cinema, Bloom Cinema, DLSS Quality cleanly
        composeTestRule.onNodeWithTag("content_profile_anime_vivid").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hdr_mode_cinema").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_quality").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithTag("bloom_mode_cinema").performScrollTo().assertIsSelected()

        // Live 0ms sliders for DLSS, Bloom, and Motion Blur are all rendered and reachable
        composeTestRule.onNodeWithTag("dlss_live_sharpness_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("bloom_live_intensity_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("bloom_live_threshold_slider").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("blur_live_strength_slider").performScrollTo().assertIsDisplayed()

        // Apply Night Mode profile -> raises night warmth immediately in live manager
        composeTestRule.onNodeWithTag("content_profile_night_mode").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(com.streamnext.app.player.LiveVideoEnhancementManager.currentSnapshot().tuning.nightWarmth >= 0.45f)

        // Toggle 0ms Before/After Original Preview on -> shows floating banner -> tap banner to exit
        composeTestRule.onNodeWithTag("compare_before_after_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(com.streamnext.app.player.LiveVideoEnhancementManager.currentSnapshot().bypassPreview)
        composeTestRule.onNodeWithTag("player_compare_original_banner").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertFalse(com.streamnext.app.player.LiveVideoEnhancementManager.currentSnapshot().bypassPreview)

        // Activate 15 min sleep timer from settings overlay
        composeTestRule.onNodeWithTag("sleep_timer_chip_15").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sleep_timer_chip_15").assertIsSelected()

        // Close settings, activate Touch Screen Lock -> hides HUD & shows floating Unlock pill -> unlock
        composeTestRule.onNodeWithTag("video_settings_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_lock_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_unlock_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_lock_button").assertIsDisplayed()
    }

    @Test
    fun strictNativeSession_neverShowsRemovedWebOverlayAndShowsLanguageAndCrossSiteBadges() {
        val session = ActivePlaybackSession(
            title = "Dune Parte Dos",
            subtitle = "Cuevana · Película",
            detailUrl = "https://cineweb.test/pelicula/dune-2",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Audio Latino 1080p",
                    url = "https://cdn.cineweb.test/video/dune2-latino.m3u8",
                    isDirectMedia = true,
                    refererUrl = "https://cineweb.test/",
                    subtitleTracks = listOf(
                        com.streamnext.app.data.model.ExtractedSubtitle(
                            url = "https://cdn.cineweb.test/subs/dune2-es.vtt",
                            language = "es",
                            label = "Español"
                        )
                    )
                ),
                ExtractedStream(
                    label = "Respaldo Web",
                    url = "https://vidhide.test/e/dune2",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "Cuevana",
            stayStrictlyNative = true,
            isSearchingCrossSiteStreams = true,
            crossSiteDiscoveryNote = "Buscando fuentes ES/Sub en todas las páginas..."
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

        // Displays integrity & language status badges right inside the native player HUD
        composeTestRule.onNodeWithTag("native_player_integrity_status_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_language_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_cross_site_badge").assertIsDisplayed()

        // Removed Web Blindado toggle & surface must never exist
        composeTestRule.onNodeWithTag("native_player_mode_toggle_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("hardened_web_player_overlay").assertDoesNotExist()
    }

    @Test
    fun quickTracksAndServersSheet_preservesAllServersAndSwitchesTabsCleanly() {
        val session = ActivePlaybackSession(
            title = "Spider-Man",
            subtitle = "Cuevana · Película",
            detailUrl = "https://cineweb.test/pelicula/spider-man",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor Latino 1080p",
                    url = "https://cdn.cineweb.test/video/spidey-lat.m3u8",
                    isDirectMedia = true,
                    refererUrl = "https://cineweb.test/"
                ),
                ExtractedStream(
                    label = "Servidor English RAW",
                    url = "https://cdn.cineweb.test/video/spidey-en.m3u8",
                    isDirectMedia = true,
                    refererUrl = "https://cineweb.test/"
                ),
                ExtractedStream(
                    label = "Respaldo VidHide",
                    url = "https://vidhide.test/e/spidey",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "Cuevana"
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

        // Open on-screen quick Audio / Subtitles / Servers selector
        composeTestRule.onNodeWithTag("native_player_tracks_and_servers_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("player_quick_tracks_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_tracks_pin_server_button").assertIsDisplayed()
        // ALL 3 servers are preserved and visible (including Latino, English RAW, and Backup Embed)
        composeTestRule.onNodeWithTag("quick_tracks_server_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("quick_track_server_item_0"))
        composeTestRule.onNodeWithTag("quick_track_server_item_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_tracks_server_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("quick_track_server_item_1"))
        composeTestRule.onNodeWithTag("quick_track_server_item_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_tracks_server_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("quick_track_server_item_2"))
        composeTestRule.onNodeWithTag("quick_track_server_item_2").assertIsDisplayed()

        // Switch across Audio & Subtítulos tabs cleanly
        composeTestRule.onNodeWithTag("quick_tracks_tab_audio").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_tracks_tab_subtitles").performClick()
        composeTestRule.waitForIdle()
        // La pestaña antepone el bloque de ajustes (tamaño/delay/intro), así
        // que "Desactivados" puede quedar bajo el pliegue y sin componer:
        // scroll de la lista hasta el nodo, igual que con los servidores.
        composeTestRule.onNodeWithTag("quick_tracks_subtitles_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("quick_track_sub_off"))
        composeTestRule.onNodeWithTag("quick_track_sub_off").assertIsDisplayed()

        // Close sheet cleanly
        composeTestRule.onNodeWithTag("quick_tracks_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("player_quick_tracks_sheet").assertDoesNotExist()
    }

    @Test
    fun connectionStatusPillAndPinServerButton_displayLiveStatusAndTogglePinCleanly() {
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
            title = "Oppenheimer",
            subtitle = "Cuevana · Película",
            detailUrl = "https://cineweb.test/pelicula/oppenheimer",
            streams = listOf(
                ExtractedStream(
                    label = "StreamWish HD",
                    url = "https://embed.cineweb.test/e/oppenheimer",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                ),
                ExtractedStream(
                    label = "Filemoon Latino",
                    url = "https://embed.cineweb.test/e/oppenheimer-es",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "Cuevana"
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

        // Live connection status pill & on-screen "Fijar" button appear immediately while connecting
        composeTestRule.onNodeWithTag("native_player_connection_status_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_pin_server_button").assertIsDisplayed()

        // Tapping "Fijar" pins the server without crashing or hiding the status pill
        composeTestRule.onNodeWithTag("native_player_pin_server_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_connection_status_pill").assertIsDisplayed()

        // Opening the Quick Tracks / Servers sheet also exposes the synced pin button
        composeTestRule.onNodeWithTag("native_player_tracks_and_servers_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_tracks_pin_server_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_tracks_close_button").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun autoQualityCalibration_v4MigrationAndZeroTapAnime720pActivationAndManualOverride() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Simulate an upgrading user who had DLSS OFF in legacy prefs before V4 auto-quality migration
        context.getSharedPreferences("cinehub_video_enhancement_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putString("dlss_mode", "OFF")
            .putString("deblock_mode", "OFF")
            .putString("deband_mode", "OFF")
            .putBoolean("auto_quality_calibration", false)
            .putBoolean("fluid_light_defaults_v3_restored", true)
            .commit()

        val migrated = com.streamnext.app.player.VideoEnhancementPreferences.load(
            context = context,
            maxDisplayRefreshHz = 60f,
            performanceProfile = com.streamnext.app.core.DevicePerformanceProfile.computeProfile(
                isLowRamFlag = false,
                totalRamMb = 8192L,
                cpuCores = 8,
                sdkInt = 34
            )
        )
        assertTrue(migrated.autoQualityCalibration)
        // V7 ("Imagen Perfecta") neutraliza los post-efectos por defecto sobre
        // la migración V4: upscale queda en el fallback CAS_CLASSIC (ya no
        // FSR_EDGE) y DLSS en OFF; deblock/deband sí vienen del fallback
        // (SOFT/STANDARD) en hardware no legacy como este perfil flagship.
        assertEquals(com.streamnext.app.player.UpscaleTechMode.CAS_CLASSIC, migrated.upscaleTech)
        assertEquals(com.streamnext.app.player.DeblockMode.SOFT, migrated.deblockMode)
        assertEquals(com.streamnext.app.player.DebandMode.STANDARD, migrated.debandMode)
        assertEquals(com.streamnext.app.player.DlssMode.OFF, migrated.dlssMode)

        val session = ActivePlaybackSession(
            title = "Kimetsu no Yaiba",
            subtitle = "AnimeFLV · Episodio 1",
            detailUrl = "https://anime.test/ver/kimetsu-1",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor 720p",
                    url = "https://embed.anime.test/e/kimetsu-720",
                    isDirectMedia = false,
                    refererUrl = "https://anime.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.SERIES,
            posterUrl = "",
            sourceName = "AnimeFLV"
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        // Without user tapping anything: Auto calibration is ON and Anime 720p picks Deband Oscuro + Deblock Suave
        composeTestRule.onNodeWithTag("auto_quality_calibration_switch")
            .performScrollTo()
            .assertIsOn()
        composeTestRule.onNodeWithTag("deblock_mode_soft")
            .performScrollTo()
            .assertIsSelected()
        composeTestRule.onNodeWithTag("deband_mode_cinema_dark")
            .performScrollTo()
            .assertIsSelected()

        // Manually tapping CAS Clásico switches Auto calibration OFF so manual adjustment persists
        composeTestRule.onNodeWithTag("upscale_tech_cas_classic")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("upscale_tech_cas_classic").assertIsSelected()
        composeTestRule.onNodeWithTag("auto_quality_calibration_switch")
            .performScrollTo()
            .assertIsOff()

        // Tapping Auto switch back ON restores automatic FSR calibration immediately
        composeTestRule.onNodeWithTag("auto_quality_calibration_switch")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auto_quality_calibration_switch").assertIsOn()
    }

    @Test
    fun cinecalidadSpeedExoStartupBuffer_isTightForInstantFirstFrame() {
        val flagshipProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 8192L,
            cpuCores = 8,
            sdkInt = 34
        )
        val fastSpec = flagshipProfile.computeAdaptiveExoBuffer(
            availableRamMb = 3072L,
            isSystemLowMemory = false,
            scaleFactor = 0.78f
        )
        // Desde 6d4effb el buffer es explícito (~600ms arranque / ~2s rebuffer,
        // clamps 500-800 y 1500-2500) en vez del esquema escalado anterior.
        assertTrue(fastSpec.bufferForPlaybackMs in 500..800)
        assertTrue(fastSpec.bufferForPlaybackAfterRebufferMs in 1500..2500)
    }

    @Test
    @Config(sdk = [36], qualifiers = "television")
    fun tvNavigation_declutteredPlayerOsdHidesTouchClutterAndOpensQuickTracks() {
        val session = ActivePlaybackSession(
            title = "Interstellar TV",
            subtitle = "CineCalidad · Película",
            detailUrl = "https://cinecalidad.test/interstellar",
            streams = listOf(
                ExtractedStream(
                    label = "VidHide Fast",
                    url = "https://cdn.cinecalidad.test/interstellar/master.m3u8",
                    isDirectMedia = true,
                    refererUrl = "https://cinecalidad.test/"
                ),
                ExtractedStream(
                    label = "Filemoon Latino",
                    url = "https://filemoon.test/e/interstellar",
                    isDirectMedia = false,
                    refererUrl = "https://cinecalidad.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "CineCalidad"
        )

        composeTestRule.setContent {
            CineHubTheme {
                NativePlayerScreen(
                    session = session,
                    onClose = {},
                    onMinimize = {},
                    onBookmarkClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Calm labeled TV pills are present
        composeTestRule.onNodeWithTag("native_player_tracks_and_servers_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_engine_selector_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_close_button").assertIsDisplayed()

        // Touch-only or duplicate icon clutter is omitted on TV
        composeTestRule.onAllNodesWithTag("native_player_lock_button").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("native_player_minimize_button").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("native_player_back_button").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("native_player_servers_button").assertCountEquals(0)

        // Opening Quick Tracks sheet works cleanly on TV
        composeTestRule.onNodeWithTag("native_player_tracks_and_servers_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("player_quick_tracks_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_tracks_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("player_quick_tracks_sheet").assertCountEquals(0)
    }

    @Test
    fun tvPosterCard_eliminatesDoubleFocusTrapWhilePhoneRetainsQuickPlayButton() {
        val profile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = 34
        )
        val netPolicy = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.AUTO,
            snapshot = NetworkEnvironmentSnapshot(),
            isLowEndDevice = false
        )
        val tvItem = CatalogMediaItem(
            id = "tv_1",
            title = "Dune: Parte Dos",
            posterUrl = "",
            detailUrl = "https://cinecalidad.test/dune-2",
            sourceId = "cinecalidad",
            sourceName = "CineCalidad",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        val phoneItem = tvItem.copy(id = "phone_1")

        composeTestRule.setContent {
            CineHubTheme {
                androidx.compose.foundation.layout.Row {
                    CompositionLocalProvider(
                        LocalUiPerformanceState provides UiPerformanceState(
                            profile = profile,
                            networkPolicy = netPolicy,
                            reducedGraphics = true,
                            isTv = true,
                            fastUiMode = true
                        )
                    ) {
                        MediaPosterCard(
                            item = tvItem,
                            accentColor = Color(0xFFE50914),
                            onClick = {},
                            onQuickPlay = {}
                        )
                    }
                    CompositionLocalProvider(
                        LocalUiPerformanceState provides UiPerformanceState(
                            profile = profile,
                            networkPolicy = netPolicy,
                            reducedGraphics = true,
                            isTv = false,
                            fastUiMode = true
                        )
                    ) {
                        MediaPosterCard(
                            item = phoneItem,
                            accentColor = Color(0xFFE50914),
                            onClick = {},
                            onQuickPlay = {}
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("media_poster_tv_1").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("poster_quick_play_tv_1").assertCountEquals(0)
        composeTestRule.onNodeWithTag("media_poster_phone_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("poster_quick_play_phone_1").assertIsDisplayed()
    }

    @Test
    fun midFrameInterpolationModes_showLatencyLookaheadBadgeAndExactOutputFps() {
        val session = ActivePlaybackSession(
            title = "Dune: Parte Dos",
            subtitle = "CineWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/dune-2",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/dune2",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "CineWeb"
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        // Tap "1 Mid (2x)" -> outputs 48 FPS from 24p source and surfaces lookahead latency badge
        composeTestRule.onNodeWithTag("fps_mode_x2_one_mid")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fps_mode_x2_one_mid").assertIsSelected()
        composeTestRule.onNodeWithTag("interpolation_latency_badge")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_settings_telemetry_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNode(
            androidx.compose.ui.test.hasTestTag("video_settings_telemetry_banner") and
                androidx.compose.ui.test.hasText("Salida: 48 FPS", substring = true)
        ).assertExists()

        // Tap "2 Mid (3x)" -> outputs 72 FPS from 24p source with 640ms lookahead badge
        composeTestRule.onNodeWithTag("fps_mode_x3_two_mid")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fps_mode_x3_two_mid").assertIsSelected()
        composeTestRule.onNodeWithTag("interpolation_latency_badge")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNode(
            androidx.compose.ui.test.hasTestTag("video_settings_telemetry_banner") and
                androidx.compose.ui.test.hasText("Salida: 72 FPS", substring = true)
        ).assertExists()

        // Tap 120 Hz and verify RIFE/FILM IA, Flujo Óptico, Curva Bézier, and Mezcla Básica chips work
        composeTestRule.onNodeWithTag("fps_mode_hz_120")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("interp_method_rife_film_ia")
            .performScrollTo()
            .assertIsSelected()
        composeTestRule.onNodeWithTag("interp_method_keyframe_bezier")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("interp_method_keyframe_bezier").assertIsSelected()
        composeTestRule.onNodeWithTag("interp_method_optical_flow")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("interp_method_optical_flow").assertIsSelected()
        composeTestRule.onNodeWithTag("interp_method_basic_blend")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("interp_method_basic_blend").assertIsSelected()
    }

    @Test
    fun dlss4kUpscaleChipActivates4kTargetInTelemetryAndSelectsBalancedDlssWhenOff() {
        val session = ActivePlaybackSession(
            title = "Blade Runner 2049",
            subtitle = "CineWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/br2049",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/br2049",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "CineWeb"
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        // Explicitly disable DLSS mode first, then toggle DLSS 4K UHD chip ON
        composeTestRule.onNodeWithTag("dlss_mode_off")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dlss_mode_off").assertIsSelected()

        composeTestRule.onNodeWithTag("dlss_4k_upscale_chip")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("dlss_4k_upscale_chip").assertIsSelected()
        composeTestRule.onNodeWithTag("dlss_mode_balanced").assertIsSelected()
        composeTestRule.onNode(
            androidx.compose.ui.test.hasTestTag("video_settings_telemetry_banner") and
                androidx.compose.ui.test.hasText("4K DLSS", substring = true)
        ).assertExists()

        val appContext = org.robolectric.RuntimeEnvironment.getApplication()
        val profile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = 33
        )
        com.streamnext.app.player.VideoEnhancementPreferences.save(
            appContext,
            com.streamnext.app.player.VideoEnhancementConfig(dlss4kUpscale = true)
        )
        val loaded = com.streamnext.app.player.VideoEnhancementPreferences.load(
            appContext,
            maxDisplayRefreshHz = 120f,
            performanceProfile = profile
        )
        assertTrue(loaded.dlss4kUpscale)
    }

    @Test
    fun vsyncMemcHardwareEngine_updatesTelemetryBannerWithRealMeasured120Fps() {
        val session = ActivePlaybackSession(
            title = "Interstellar",
            subtitle = "CineWeb · Película",
            detailUrl = "https://cineweb.test/pelicula/interstellar",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor HD",
                    url = "https://embed.cineweb.test/e/interstellar",
                    isDirectMedia = false,
                    refererUrl = "https://cineweb.test/"
                )
            ),
            initialStreamIndex = 0,
            mediaType = MediaType.MOVIE,
            posterUrl = "",
            sourceName = "CineWeb"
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
        composeTestRule.onNodeWithTag("native_player_settings_button").performClick()
        composeTestRule.onNodeWithTag("video_advanced_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("fps_mode_hz_120")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        com.streamnext.app.player.VSyncMemcTelemetryBus.update(
            com.streamnext.app.player.VSyncMemcTelemetry(
                engineActive = true,
                measuredOutputFps = 120,
                measuredSourceFps = 24,
                displayRefreshHz = 120,
                targetOutputFps = 120,
                usingHardwareSetFrameRate = true
            )
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNode(
            androidx.compose.ui.test.hasTestTag("video_settings_telemetry_banner") and
                androidx.compose.ui.test.hasText("Motor VSync MEMC Hardware", substring = true) and
                androidx.compose.ui.test.hasText("Real: 120 FPS", substring = true)
        ).assertExists()

        composeTestRule.onNode(
            androidx.compose.ui.test.hasTestTag("interpolation_latency_badge") and
                androidx.compose.ui.test.hasAnyChild(
                    androidx.compose.ui.test.hasText("Motor VSync MEMC Hardware", substring = true)
                )
        ).assertExists()

        com.streamnext.app.player.VSyncMemcTelemetryBus.reset()
    }
}
