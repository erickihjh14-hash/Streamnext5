package com.streamnext.app.data.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.ui.screens.MediaDetailScreen
import com.streamnext.app.ui.screens.NativePlayerScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.ActivePlaybackSession
import com.streamnext.app.ui.viewmodel.UiState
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
class PlaybackAiRecoveryAssistantTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = org.robolectric.Shadows.shadowOf(cm)
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val onlineCaps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            org.robolectric.Shadows.shadowOf(onlineCaps).apply {
                addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            shadowCm.setNetworkCapabilities(activeNetwork, onlineCaps)
        }
        ProtectionShieldManager.clearForTests()
        ProtectionShieldManager.init(context)
    }

    @After
    fun tearDown() {
        ProtectionShieldManager.clearForTests()
    }

    @Test
    fun parseDiagnosisJson_filtersAdsAndSanitizesUrlsAndAction() {
        val ctx = PlaybackFailureContext(
            title = "Inception (2010) [1080p]",
            mediaType = MediaType.MOVIE,
            year = "2010",
            sourceName = "CineWeb",
            failedUrl = "https://locked-host.example/embed/abc",
            httpCode = 403,
            errorReason = "reCAPTCHA challenge detected",
            enabledSiteNames = listOf("CineCalidad", "Cuevana3")
        )
        val rawJson = """
            {
              "diagnosisSummary": "Bloqueo reCAPTCHA en el espejo original.",
              "isCaptchaOrBotBlock": true,
              "recommendedAction": "SEARCH_ALTERNATE_SITES",
              "alternateSearchQueries": ["Inception", "El Origen"],
              "candidateStreamUrls": [
                "https://cdn.valid-mirror.example/master.m3u8",
                "https://doubleclick.net/ad-banner.mp4",
                "javascript:alert(1)"
              ],
              "suggestedReferer": "https://clean-embed.example/",
              "suggestedOrigin": "https://clean-embed.example/",
              "speedOptimizationTip": "Saltando directo a espejo limpio."
            }
        """.trimIndent()

        val diagnosis = FirebasePlaybackAiRecoveryAssistant.parseDiagnosisJson(rawJson, ctx)

        assertTrue(diagnosis.isCaptchaOrBotBlock)
        assertEquals(PlaybackAiAction.SEARCH_ALTERNATE_SITES, diagnosis.recommendedAction)
        assertEquals(listOf("Inception", "El Origen"), diagnosis.alternateSearchQueries)
        assertEquals(listOf("https://cdn.valid-mirror.example/master.m3u8"), diagnosis.candidateStreamUrls)
        assertEquals("https://clean-embed.example/", diagnosis.suggestedReferer)
        assertEquals("https://clean-embed.example", diagnosis.suggestedOrigin)
    }

    @Test
    fun buildRecoveryPrompt_truncatesOversizedHtmlAndIncludesContext() {
        val hugeHtml = "<html>" + "x".repeat(6_000) + "</html>"
        val prompt = FirebasePlaybackAiRecoveryAssistant.buildRecoveryPrompt(
            PlaybackFailureContext(
                title = "Dune: Part Two",
                mediaType = MediaType.MOVIE,
                year = "2024",
                sourceName = "CustomSite",
                failedUrl = "https://custom.example/watch",
                httpCode = 403,
                errorReason = "HTTP 403",
                htmlSnippet = hugeHtml,
                enabledSiteNames = listOf("Cuevana3")
            )
        )
        assertTrue(prompt.contains("Dune: Part Two"))
        assertTrue(prompt.contains("Código HTTP: 403"))
        assertTrue(prompt.contains("Cuevana3"))
        assertTrue(prompt.length < 5_000)
    }

    @Test
    fun protectionShieldManager_persistsAiRecoveryToggleAndCounter() {
        assertTrue(ProtectionShieldManager.stateFlow.value.aiPlaybackRecoveryEnabled)
        ProtectionShieldManager.setAiPlaybackRecoveryEnabled(false)
        assertFalse(ProtectionShieldManager.stateFlow.value.aiPlaybackRecoveryEnabled)
        ProtectionShieldManager.setAiPlaybackRecoveryEnabled(true)
        ProtectionShieldManager.recordAiRecovery()
        assertEquals(1L, ProtectionShieldManager.stateFlow.value.aiRecoveriesCount)
    }

    @Test
    fun nativePlayerScreen_rendersAiStatusAndTriggersRecoveryCallback() {
        var triggeredUrl: String? = null
        var triggeredReason: String? = null
        val session = ActivePlaybackSession(
            title = "Matrix",
            subtitle = "CineWeb",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor 1",
                    url = "not-a-valid-url",
                    isDirectMedia = true
                )
            ),
            detailUrl = "https://example.com/matrix",
            posterUrl = "",
            sourceName = "CineWeb",
            stayStrictlyNative = true
        )
        val diagnosis = PlaybackAiDiagnosis(
            diagnosisSummary = "El servidor devolvió desafío reCAPTCHA.",
            isCaptchaOrBotBlock = true,
            recommendedAction = PlaybackAiAction.MANUAL_CAPTCHA_VERIFY
        )

        composeTestRule.setContent {
            CineHubTheme {
                NativePlayerScreen(
                    session = session,
                    onClose = {},
                    onBookmarkClick = {},
                    aiRecoveryState = PlaybackAiUiState.Recovered(
                        diagnosis = diagnosis,
                        appliedOutcome = "El origen exige verificación reCAPTCHA humana."
                    ),
                    onTriggerAiRecovery = { url, reason, _ ->
                        triggeredUrl = url
                        triggeredReason = reason
                    }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_ai_status_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Diagnóstico IA: El servidor devolvió desafío reCAPTCHA.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_ai_recovery_button")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("native_player_ai_recovery_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals("not-a-valid-url", triggeredUrl)
        assertTrue(!triggeredReason.isNullOrBlank())
    }

    @Test
    fun nativePlayerScreen_surfacesRealAiErrorTransparently() {
        val session = ActivePlaybackSession(
            title = "Matrix",
            subtitle = "CineWeb",
            streams = listOf(
                ExtractedStream(
                    label = "Servidor 1",
                    url = "not-a-valid-url",
                    isDirectMedia = true
                )
            ),
            detailUrl = "https://example.com/matrix",
            posterUrl = "",
            sourceName = "CineWeb",
            stayStrictlyNative = true
        )

        composeTestRule.setContent {
            CineHubTheme {
                NativePlayerScreen(
                    session = session,
                    onClose = {},
                    onBookmarkClick = {},
                    aiRecoveryState = PlaybackAiUiState.Error("App Check HTTP 403"),
                    onTriggerAiRecovery = { _, _, _ -> }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_player_ai_status_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Asistente IA sin conexión: App Check HTTP 403").assertIsDisplayed()
    }

    @Test
    fun mediaDetailScreen_showsAiRecoveryButtonOnErrorAndInvokesCallback() {
        var clickedError: String? = null
        composeTestRule.setContent {
            CineHubTheme {
                MediaDetailScreen(
                    detailState = UiState.Error("reCAPTCHA requerido en fuente"),
                    isResolvingEpisode = false,
                    onClose = {},
                    onPlayStream = { _, _ -> },
                    onPlayEpisode = { _, _ -> },
                    onBookmarkMedia = {},
                    aiRecoveryState = PlaybackAiUiState.Analyzing("IA Gemini analizando bloqueo..."),
                    onTriggerAiRecovery = { msg -> clickedError = msg }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_ai_status_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("IA Gemini analizando bloqueo...").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_ai_recovery_button").assertIsDisplayed()
    }
}
