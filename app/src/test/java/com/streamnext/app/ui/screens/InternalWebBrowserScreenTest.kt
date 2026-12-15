package com.streamnext.app.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.ui.theme.CineHubTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InternalWebBrowserScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun rendersInternalBrowserControlsAndPresetChipsCleanly() {
        val sampleSource = ExtractionSourceDescriptor(
            id = "custom_1",
            name = "MiFuente",
            url = "https://mifuentetest.example/",
            category = "Películas",
            accentHex = "#E50914"
        )

        composeTestRule.setContent {
            CineHubTheme {
                InternalWebBrowserScreen(
                    initialQuery = "matrix",
                    initialUrl = "https://cuevana.gs/pelicula/the-matrix",
                    activeSources = listOf(sampleSource),
                    onExtractHtmlToCatalog = { _, _, _, _ -> emptyList() },
                    onDetectStreamsInHtml = { _, _ -> emptyList() },
                    onOpenMediaDetail = {},
                    onPlaySniffedStream = { _, _, _ -> },
                    onPlayDetectedStreams = { _, _, _ -> },
                    onSaveCurrentSite = { _, _ -> },
                    onClose = {}
                )
            }
        }

        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("internal_browser_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("internal_browser_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("internal_browser_go_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("internal_browser_extract_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_browser_status_strip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_browser_light_mode_chip").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("MiFuente").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Cuevana 3").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Radar Cine").assertDoesNotExist()
    }
}
