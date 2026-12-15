package com.streamnext.app.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.WatchHistoryItem
import com.streamnext.app.ui.auth.AuthScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuthAndHistoryScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun authScreen_displaysGoogleAndNonGoogleOptionsAndStartsLocalProfile() {
        var signedInLocalName: String? = null

        composeTestRule.setContent {
            CineHubTheme {
                AuthScreen(
                    onGoogleAuthSuccess = {},
                    onNonGoogleSignIn = { name -> signedInLocalName = name },
                    skipAutoSignIn = true
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sign_in_google_button")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("non_google_name_input")
            .performScrollTo()
            .assertIsDisplayed()
            .performTextInput("Carlos")
        composeTestRule.onNodeWithTag("non_google_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals("Carlos", signedInLocalName)
    }

    @Test
    fun historyScreen_localModeShowsSyncBannerFiltersDeleteAndClear() {
        var openedItem: WatchHistoryItem? = null
        var deletedId: String? = null
        var cleared = false
        var switchedToGoogle = false

        val items = listOf(
            WatchHistoryItem(
                id = "h_movie",
                userId = "local_carlos",
                title = "Dune Parte Dos",
                detailUrl = "https://cineweb.test/pelicula/dune-2",
                streamUrl = "https://cdn.cineweb.test/dune2.m3u8",
                posterUrl = "",
                sourceName = "CineWeb",
                mediaType = MediaType.MOVIE.wireValue,
                positionMs = 120_000L,
                durationMs = 360_000L,
                watchedAtMillis = 1_700_000_000_000L
            ),
            WatchHistoryItem(
                id = "h_series",
                userId = "local_carlos",
                title = "Andor",
                detailUrl = "https://cineweb.test/serie/andor",
                streamUrl = "https://cdn.cineweb.test/andor_s1e1.m3u8",
                posterUrl = "",
                sourceName = "CineWeb",
                mediaType = MediaType.SERIES.wireValue,
                episodeLabel = "T1 · Ep 1",
                positionMs = 45_000L,
                durationMs = 2_400_000L,
                watchedAtMillis = 1_699_999_000_000L
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                HistoryScreen(
                    historyState = UiState.Success(items),
                    isGoogleAccount = false,
                    onOpenHistoryItem = { openedItem = it },
                    onDeleteHistoryItem = { deletedId = it },
                    onClearHistory = { cleared = true },
                    onSwitchToGoogleSignIn = { switchedToGoogle = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Guardado localmente (sesión sin Google)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("history_connect_google_button").performClick()
        assertTrue(switchedToGoogle)

        composeTestRule.onNodeWithTag("history_card_h_movie").assertIsDisplayed()

        // Filter to Series (moves h_series to the top of LazyColumn)
        composeTestRule.onNodeWithTag("history_filter_series").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, composeTestRule.onAllNodesWithTag("history_card_h_movie").fetchSemanticsNodes().size)
        composeTestRule.onNodeWithTag("history_card_h_series")
            .assertIsDisplayed()
            .performClick()
        assertEquals("h_series", openedItem?.id)

        // Delete item
        composeTestRule.onNodeWithTag("history_delete_h_series").performClick()
        assertEquals("h_series", deletedId)

        // Clear all via confirmation dialog
        composeTestRule.onNodeWithTag("history_clear_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Borrar todo").performClick()
        assertTrue(cleared)
    }

    @Test
    fun historyScreen_googleModeShowsCloudSyncAndHidesLocalBanner() {
        composeTestRule.setContent {
            CineHubTheme {
                HistoryScreen(
                    historyState = UiState.Success(emptyList()),
                    isGoogleAccount = true,
                    onOpenHistoryItem = {},
                    onDeleteHistoryItem = {},
                    onClearHistory = {},
                    onSwitchToGoogleSignIn = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Sincronizado con tu cuenta de Google").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithTag("history_connect_google_button").fetchSemanticsNodes().size)
    }

    @Test
    fun historyScreen_separatesSeriesAndMoviesApartadosWithEpisodeAndMinute() {
        val items = listOf(
            WatchHistoryItem(
                id = "h_series_ep4",
                userId = "google_uid_1",
                title = "Solo Leveling",
                detailUrl = "https://anime.test/serie/solo-leveling",
                streamUrl = "https://cdn.anime.test/s1e4.m3u8",
                posterUrl = "",
                sourceName = "AnimeWeb",
                mediaType = MediaType.SERIES.wireValue,
                episodeLabel = "T1 · Ep 4",
                positionMs = 1_125_000L, // 18:45
                durationMs = 2_700_000L, // 45:00
                watchedAtMillis = 1_700_000_500_000L
            ),
            WatchHistoryItem(
                id = "h_movie_interstellar",
                userId = "google_uid_1",
                title = "Interstellar",
                detailUrl = "https://cine.test/pelicula/interstellar",
                streamUrl = "https://cdn.cine.test/interstellar.m3u8",
                posterUrl = "",
                sourceName = "CineWeb",
                mediaType = MediaType.MOVIE.wireValue,
                positionMs = 2_530_000L, // 42:10
                durationMs = 10_140_000L, // 2:49:00
                watchedAtMillis = 1_700_000_000_000L
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                HistoryScreen(
                    historyState = UiState.Success(items),
                    isGoogleAccount = true,
                    onOpenHistoryItem = {},
                    onDeleteHistoryItem = {},
                    onClearHistory = {},
                    onSwitchToGoogleSignIn = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("history_section_series").assertIsDisplayed()
        composeTestRule.onNodeWithText("Episodio: T1 · Ep 4").assertIsDisplayed()
        composeTestRule.onNodeWithText("Min 18:45 / 45:00 (41%)").assertIsDisplayed()

        // Switch to Movies apartado
        composeTestRule.onNodeWithTag("history_filter_movies").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("history_card_h_movie_interstellar").assertIsDisplayed()
        composeTestRule.onNodeWithText("Min 42:10 / 2:49:00 (24%)").assertIsDisplayed()
    }
}
