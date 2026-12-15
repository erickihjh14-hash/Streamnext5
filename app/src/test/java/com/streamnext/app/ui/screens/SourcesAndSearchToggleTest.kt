package com.streamnext.app.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.model.SourceCategory
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.UiState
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
class SourcesAndSearchToggleTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun sourcesScreen_togglesCustomAndPresetSites_andFiltersByActivationState() {
        val customSite = StreamingSource(
            id = "custom_cine_1",
            name = "MiWebPelis",
            url = "https://miwebpelis.example.com",
            category = SourceCategory.MOVIES.label
        )
        var enabledPresetIds by mutableStateOf(PresetSources.presetProviders.map { it.id }.toSet())
        var disabledCustomIds by mutableStateOf(emptySet<String>())

        composeTestRule.setContent {
            CineHubTheme {
                SourcesScreen(
                    customSourcesState = UiState.Success(listOf(customSite)),
                    enabledPresetIds = enabledPresetIds,
                    onTogglePresetProvider = { id ->
                        enabledPresetIds = if (id in enabledPresetIds) enabledPresetIds - id else enabledPresetIds + id
                    },
                    onInspectSourceCatalog = { _, _ -> },
                    onAddSourceClick = {},
                    onEditSourceClick = {},
                    onToggleFavorite = {},
                    onDeleteSource = {},
                    onOpenInternalBrowser = {},
                    onEnableAllPresets = {
                        enabledPresetIds = PresetSources.presetProviders.map { it.id }.toSet()
                    },
                    disabledCustomSourceIds = disabledCustomIds,
                    onToggleCustomSourceEnabled = { id ->
                        disabledCustomIds = if (id in disabledCustomIds) disabledCustomIds - id else disabledCustomIds + id
                    },
                    onDisableAllPresets = {
                        enabledPresetIds = emptySet()
                    },
                    onEnableAllCustomSources = {
                        disabledCustomIds = emptySet()
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Scroll to custom website card & switch, verify ON then toggle OFF
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("custom_source_card_custom_cine_1"))
        composeTestRule.onNodeWithTag("custom_source_switch_custom_cine_1").assertIsOn()
        composeTestRule.onNodeWithTag("custom_source_switch_custom_cine_1").performClick()
        composeTestRule.waitForIdle()
        assertTrue("custom_cine_1" in disabledCustomIds)
        composeTestRule.onNodeWithTag("custom_source_switch_custom_cine_1").assertIsOff()

        // Scroll to first preset website card & switch, verify ON then toggle OFF
        val firstPresetId = PresetSources.presetProviders.first().id
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("preset_provider_card_$firstPresetId"))
        composeTestRule.onNodeWithTag("preset_provider_switch_$firstPresetId").assertIsOn()
        composeTestRule.onNodeWithTag("preset_provider_switch_$firstPresetId").performClick()
        composeTestRule.waitForIdle()
        assertFalse(firstPresetId in enabledPresetIds)

        // Filter "Desactivados" shows both disabled custom & disabled preset sites
        composeTestRule.onNodeWithTag("sources_filter_disabled").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("custom_source_card_custom_cine_1"))
        composeTestRule.onNodeWithTag("custom_source_card_custom_cine_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("preset_provider_card_$firstPresetId"))
        composeTestRule.onNodeWithTag("preset_provider_card_$firstPresetId").assertIsDisplayed()

        // Re-enable custom website using the inline "Activar todos" button
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("sources_enable_all_custom_button"))
        composeTestRule.onNodeWithTag("sources_enable_all_custom_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(disabledCustomIds.isEmpty())

        // Back to "Todos", test bulk "Desactivar todos" and "Habilitar todos" on presets
        composeTestRule.onNodeWithTag("sources_filter_all").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("sources_disable_all_button"))
        composeTestRule.onNodeWithTag("sources_disable_all_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(enabledPresetIds.isEmpty())
        composeTestRule.onNodeWithTag("sources_websites_list")
            .performScrollToNode(hasTestTag("sources_enable_all_button"))
        composeTestRule.onNodeWithTag("sources_enable_all_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(PresetSources.presetProviders.size, enabledPresetIds.size)
    }

    @Test
    fun searchScreen_chooserAllowsTogglingSitesDirectly_evenWhenAllAreDisabled() {
        val customDesc = ExtractionSourceDescriptor(
            id = "custom_1",
            name = "CinePropio",
            url = "https://cinepropio.example.com",
            category = "Películas",
            accentHex = "#E50914",
            isCustom = true
        )
        val presetDesc = ExtractionSourceDescriptor(
            id = "preset_cuevana",
            name = "Cuevana 3",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#06B6D4",
            isCustom = false
        )

        var enabledIds by mutableStateOf(setOf("custom_1", "preset_cuevana"))

        composeTestRule.setContent {
            CineHubTheme {
                val active = listOf(customDesc, presetDesc).filter { it.id in enabledIds }
                val manageable = listOf(
                    ManageableWebSource(
                        id = customDesc.id,
                        name = customDesc.name,
                        url = customDesc.url,
                        category = customDesc.category,
                        accentHex = "#E50914",
                        isCustom = true,
                        isEnabled = customDesc.id in enabledIds
                    ),
                    ManageableWebSource(
                        id = presetDesc.id,
                        name = presetDesc.name,
                        url = presetDesc.url,
                        category = presetDesc.category,
                        accentHex = "#06B6D4",
                        isCustom = false,
                        isEnabled = presetDesc.id in enabledIds
                    )
                )
                SearchScreen(
                    searchQuery = "",
                    isGlobalSearch = false,
                    selectedSourceId = active.firstOrNull()?.id,
                    activeSources = active,
                    searchState = WebSearchState.Idle,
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
                    allManageableSources = manageable,
                    onToggleSourceEnabled = { id, _ ->
                        enabledIds = if (id in enabledIds) enabledIds - id else enabledIds + id
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Open chooser from Search and switch to "Activar / Desactivar" mode
        composeTestRule.onNodeWithTag("search_provider_picker_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("provider_chooser_mode_manage").performClick()
        composeTestRule.waitForIdle()

        // Turn OFF both websites directly from Search
        composeTestRule.onNodeWithTag("chooser_toggle_custom_1").performClick()
        composeTestRule.onNodeWithTag("chooser_toggle_preset_cuevana").performClick()
        composeTestRule.waitForIdle()
        assertTrue(enabledIds.isEmpty())

        // Close dialog and verify picker button remains clickable when 0 sites are active
        composeTestRule.onNodeWithText("Cerrar").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("search_provider_chooser_dialog").assertCountEquals(0)
        composeTestRule.onNodeWithText("Sin sitios activos (activar)").assertIsDisplayed()

        // Re-opening picker when 0 sites are active opens straight into manage mode so user can re-enable
        composeTestRule.onNodeWithTag("search_provider_picker_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chooser_toggle_custom_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chooser_toggle_custom_1").performClick()
        composeTestRule.waitForIdle()
        assertEquals(setOf("custom_1"), enabledIds)
    }
}
