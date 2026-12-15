package com.streamnext.app.core

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCatalogSection
import com.streamnext.app.ui.components.CineHubTopBar
import com.streamnext.app.ui.components.SourceHealthScannerCard
import com.streamnext.app.ui.theme.CineHubTheme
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
class StreamMetadataPrefetchTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("cinehub_stream_prefetch_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        StreamMetadataPrefetchManager.resetForTests()
        AppNetworkOptimizer.setMode(context, NetworkDataMode.TURBO)
    }

    @After
    fun tearDown() {
        StreamMetadataPrefetchManager.resetForTests()
        AppNetworkOptimizer.setMode(context, NetworkDataMode.AUTO)
    }

    private fun sampleSection(sourceId: String, sourceName: String, count: Int = 3): SourceCatalogSection {
        val items = (1..count).map { idx ->
            CatalogMediaItem(
                id = "${sourceId}_item_$idx",
                title = "$sourceName Movie $idx",
                detailUrl = "https://$sourceId.example/movie/$idx",
                posterUrl = "https://$sourceId.example/poster/$idx.jpg",
                sourceId = sourceId,
                sourceName = sourceName,
                category = "Películas",
                mediaType = MediaType.MOVIE
            )
        }
        return SourceCatalogSection(
            sourceId = sourceId,
            sourceName = sourceName,
            sourceUrl = "https://$sourceId.example/",
            category = "Películas",
            accentHex = "#E50914",
            isCustom = false,
            items = items
        )
    }

    @Test
    fun togglePreference_persistsAcrossReinitializationAndGatesShouldPrefetch() {
        StreamMetadataPrefetchManager.init(context)
        assertTrue(StreamMetadataPrefetchManager.stateFlow.value.enabled)
        assertTrue(StreamMetadataPrefetchManager.shouldPrefetch(context))

        StreamMetadataPrefetchManager.setEnabled(false, context)
        assertFalse(StreamMetadataPrefetchManager.stateFlow.value.enabled)
        assertFalse(StreamMetadataPrefetchManager.shouldPrefetch(context))

        // Simulate app restart
        StreamMetadataPrefetchManager.resetForTests()
        StreamMetadataPrefetchManager.init(context)
        assertFalse(StreamMetadataPrefetchManager.stateFlow.value.enabled)
        assertFalse(StreamMetadataPrefetchManager.shouldPrefetch(context))

        // Re-enable and verify DATA_SAVER still pauses background prefetch
        StreamMetadataPrefetchManager.setEnabled(true, context)
        assertTrue(StreamMetadataPrefetchManager.shouldPrefetch(context))

        AppNetworkOptimizer.setMode(context, NetworkDataMode.DATA_SAVER)
        assertFalse(StreamMetadataPrefetchManager.shouldPrefetch(context))
    }

    @Test
    fun frequentSources_arePersistedAndPrioritizedInSelectItemsForPrefetch() {
        StreamMetadataPrefetchManager.init(context)

        // Record visits so CineCalidad (4 visits) > Cuevana (2 visits) > Unvisited (0 visits)
        repeat(2) { StreamMetadataPrefetchManager.recordSourceVisit("cuevana", "Cuevana", context, nowMs = 1_000L + it) }
        repeat(4) { StreamMetadataPrefetchManager.recordSourceVisit("cinecalidad", "CineCalidad", context, nowMs = 2_000L + it) }

        // Reload from SharedPreferences to verify persistence
        StreamMetadataPrefetchManager.resetForTests()
        StreamMetadataPrefetchManager.init(context)

        assertEquals(4, StreamMetadataPrefetchManager.visitCountFor("cinecalidad"))
        assertEquals(2, StreamMetadataPrefetchManager.visitCountFor("cuevana"))
        assertTrue(StreamMetadataPrefetchManager.isFrequentSource("cinecalidad"))
        assertTrue(StreamMetadataPrefetchManager.isFrequentSource("cuevana"))
        assertFalse(StreamMetadataPrefetchManager.isFrequentSource("random_site"))

        val sections = listOf(
            sampleSection("random_site", "RandomSite"),
            sampleSection("cuevana", "Cuevana"),
            sampleSection("cinecalidad", "CineCalidad")
        )

        val picked = StreamMetadataPrefetchManager.selectItemsForPrefetch(
            sections = sections,
            maxItems = 4
        )

        assertEquals(4, picked.size)
        // First two items should come from the most frequently visited source (CineCalidad)
        assertEquals("cinecalidad", picked[0].sourceId)
        assertEquals("cinecalidad", picked[1].sourceId)
        // Next two items should come from the second most frequent source (Cuevana)
        assertEquals("cuevana", picked[2].sourceId)
        assertEquals("cuevana", picked[3].sourceId)

        // Clearing stats resets frequent sources
        StreamMetadataPrefetchManager.clearVisitStats(context)
        assertTrue(StreamMetadataPrefetchManager.stateFlow.value.frequentSources.isEmpty())
    }

    @Test
    fun topBarSettingsDialog_displaysAndTogglesStreamMetadataPrefetchSwitch() {
        StreamMetadataPrefetchManager.init(context)
        repeat(3) { StreamMetadataPrefetchManager.recordSourceVisit("cinecalidad", "CineCalidad", context) }

        var toggledValue: Boolean? = null
        composeRule.setContent {
            CineHubTheme {
                CineHubTopBar(
                    userDisplayName = "Tester",
                    onSignOutClick = {},
                    currentNetworkMode = NetworkDataMode.TURBO,
                    onToggleStreamPrefetch = { enabled ->
                        toggledValue = enabled
                        StreamMetadataPrefetchManager.setEnabled(enabled, context)
                    }
                )
            }
        }

        composeRule.onNodeWithTag("network_mode_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stream_prefetch_settings_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("CineCalidad (3)").assertIsDisplayed()
        composeRule.onNodeWithTag("stream_prefetch_toggle_switch").assertIsOn()

        composeRule.onNodeWithTag("stream_prefetch_toggle_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(false, toggledValue)
        assertFalse(StreamMetadataPrefetchManager.stateFlow.value.enabled)
        composeRule.onNodeWithTag("stream_prefetch_toggle_switch").assertIsOff()
    }

    @Test
    fun sourceHealthScannerCard_quickChipTogglesStreamMetadataPrefetch() {
        var isEnabled = true
        composeRule.setContent {
            CineHubTheme {
                SourceHealthScannerCard(
                    healthState = SourceHealthState(),
                    onScanAndRepair = {},
                    onToggleHideDead = {},
                    streamPrefetchEnabled = isEnabled,
                    onToggleStreamPrefetch = { isEnabled = it }
                )
            }
        }

        composeRule.onNodeWithTag("sources_toggle_stream_prefetch_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(isEnabled)
    }
}
