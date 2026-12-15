package com.streamnext.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.streamnext.app.core.SourceHealthState
import com.streamnext.app.core.SourceHealthStatus
import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.extractor.StreamWarmupSettings
import com.streamnext.app.data.addons.AddonInstallState
import com.streamnext.app.data.addons.ExternalAddonConfig
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.SourceCategory
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.ui.components.CustomSourceCard
import com.streamnext.app.ui.components.ExternalAddonsHubContent
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.PersonalServerHubContent
import com.streamnext.app.ui.components.PresetProviderCard
import com.streamnext.app.ui.components.SourceHealthScannerCard
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.UiState

private enum class SourcesSubTab {
    WEBSITES,
    ADDONS,
    PERSONAL_SERVER
}

private enum class SourcesActivationFilter {
    ALL,
    ACTIVE_ONLY,
    DISABLED_ONLY
}

@Composable
fun SourcesScreen(
    customSourcesState: UiState<List<StreamingSource>>,
    enabledPresetIds: Set<String>,
    onTogglePresetProvider: (String) -> Unit,
    onInspectSourceCatalog: (sourceId: String, sourceName: String) -> Unit,
    onAddSourceClick: () -> Unit,
    onEditSourceClick: (StreamingSource) -> Unit,
    onToggleFavorite: (StreamingSource) -> Unit,
    onDeleteSource: (String) -> Unit,
    onOpenInternalBrowser: () -> Unit,
    onEnableAllPresets: () -> Unit = {},
    disabledCustomSourceIds: Set<String> = emptySet(),
    onToggleCustomSourceEnabled: (String) -> Unit = {},
    onDisableAllPresets: () -> Unit = {},
    onEnableAllCustomSources: () -> Unit = {},
    sourceHealthState: SourceHealthState = SourceHealthState(),
    onScanAndRepairSources: () -> Unit = {},
    onRepairPlaybackCaches: () -> Unit = {},
    onToggleHideDeadSources: (Boolean) -> Unit = {},
    onToggleAutoScanOnStartup: (Boolean) -> Unit = {},
    streamPrefetchEnabled: Boolean = true,
    onToggleStreamPrefetch: (Boolean) -> Unit = {},
    externalAddons: List<ExternalAddonConfig> = emptyList(),
    addonInstallState: AddonInstallState = AddonInstallState.Idle,
    onInstallExternalAddon: (String) -> Unit = {},
    onToggleExternalAddon: (String, Boolean) -> Unit = { _, _ -> },
    onRemoveExternalAddon: (String) -> Unit = {},
    onClearAddonInstallState: () -> Unit = {},
    hostedMediaState: UiState<List<HostedMediaItem>> = UiState.Success(emptyList()),
    vidHideApiKeyConfigured: Boolean = false,
    initialShowPersonalServer: Boolean = false,
    onPersonalServerTabSeen: () -> Unit = {},
    onAddHostedClick: () -> Unit = {},
    onConfigureVidHideKey: () -> Unit = {},
    onPlayHosted: (HostedMediaItem) -> Unit = {},
    onOpenHostedDetail: (HostedMediaItem) -> Unit = {},
    onEditHosted: (HostedMediaItem) -> Unit = {},
    onManageHostedEpisodes: (HostedMediaItem) -> Unit = {},
    onTogglePinHosted: (HostedMediaItem) -> Unit = {},
    onDeleteHosted: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var activationFilter by remember { mutableStateOf(SourcesActivationFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var activeTab by remember {
        mutableStateOf(if (initialShowPersonalServer) SourcesSubTab.PERSONAL_SERVER else SourcesSubTab.WEBSITES)
    }

    var mobilePrewarmAllowed by remember { mutableStateOf(StreamWarmupSettings.mobileAllowed()) }
    var repairDone by remember { mutableStateOf(false) }
    val appContext = LocalContext.current

    LaunchedEffect(initialShowPersonalServer) {
        if (initialShowPersonalServer) {
            activeTab = SourcesSubTab.PERSONAL_SERVER
            onPersonalServerTabSeen()
        }
    }

    val hostedCount = (hostedMediaState as? UiState.Success)?.data?.size ?: 0
    val customSources = (customSourcesState as? UiState.Success)?.data.orEmpty()
    val enabledCustomCount = remember(customSources, disabledCustomSourceIds) {
        customSources.count { it.id !in disabledCustomSourceIds }
    }
    val totalWebsitesCount = customSources.size + PresetSources.presetProviders.size
    val totalActiveWebsitesCount = enabledCustomCount + enabledPresetIds.size
    val totalDisabledWebsitesCount = (totalWebsitesCount - totalActiveWebsitesCount).coerceAtLeast(0)

    val filteredCustom = remember(customSources, selectedCategory, searchQuery, activationFilter, disabledCustomSourceIds) {
        customSources.filter { src ->
            val isEnabled = src.id !in disabledCustomSourceIds
            val matchesActivation = when (activationFilter) {
                SourcesActivationFilter.ALL -> true
                SourcesActivationFilter.ACTIVE_ONLY -> isEnabled
                SourcesActivationFilter.DISABLED_ONLY -> !isEnabled
            }
            matchesActivation &&
                (selectedCategory == null || src.category == selectedCategory) &&
                (searchQuery.isBlank() ||
                    src.name.contains(searchQuery, ignoreCase = true) ||
                    src.url.contains(searchQuery, ignoreCase = true))
        }
    }
    val filteredPresets = remember(selectedCategory, searchQuery, sourceHealthState, activationFilter, enabledPresetIds) {
        PresetSources.presetProviders.filter { preset ->
            val hiddenDead = sourceHealthState.hideDeadSources &&
                sourceHealthState.records[preset.id]?.status == SourceHealthStatus.DEAD
            val isEnabled = preset.id in enabledPresetIds
            val matchesActivation = when (activationFilter) {
                SourcesActivationFilter.ALL -> true
                SourcesActivationFilter.ACTIVE_ONLY -> isEnabled
                SourcesActivationFilter.DISABLED_ONLY -> !isEnabled
            }
            !hiddenDead &&
                matchesActivation &&
                (selectedCategory == null || preset.category == selectedCategory) &&
                (searchQuery.isBlank() ||
                    preset.name.contains(searchQuery, ignoreCase = true) ||
                    preset.description.contains(searchQuery, ignoreCase = true) ||
                    preset.url.contains(searchQuery, ignoreCase = true))
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (activeTab) {
                        SourcesSubTab.PERSONAL_SERVER -> "Mi Servidor Propio"
                        SourcesSubTab.ADDONS -> "Addons y Listas Externas"
                        SourcesSubTab.WEBSITES -> "Fuentes y Proveedores"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = when (activeTab) {
                        SourcesSubTab.PERSONAL_SERVER -> "Aloja tus películas y series con enlaces directos o VidHide"
                        SourcesSubTab.ADDONS -> "Conecta addons Stremio JSON, catálogos JSON y listas M3U"
                        SourcesSubTab.WEBSITES -> "Sitios web, salud de espejos y proveedores predeterminados"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedIconButton(
                    onClick = onOpenInternalBrowser,
                    modifier = Modifier
                        .height(48.dp)
                        .width(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("sources_open_browser_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = "Abrir buscador web interno",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (activeTab != SourcesSubTab.ADDONS) {
                    val isPersonal = activeTab == SourcesSubTab.PERSONAL_SERVER
                    Button(
                        onClick = if (isPersonal) onAddHostedClick else onAddSourceClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPersonal) Color(0xFF10B981) else MaterialTheme.colorScheme.primary,
                            contentColor = if (isPersonal) Color(0xFF052E16) else Color.White
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .testTag("sources_add_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isPersonal) "Subir" else "Agregar")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeTab == SourcesSubTab.WEBSITES,
                onClick = { activeTab = SourcesSubTab.WEBSITES },
                leadingIcon = {
                    Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.width(16.dp))
                },
                label = { Text("Sitios Web (${customSources.size + PresetSources.presetProviders.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = Color.White,
                    selectedLeadingIconColor = Color.White
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_tab_websites")
            )
            FilterChip(
                selected = activeTab == SourcesSubTab.ADDONS,
                onClick = { activeTab = SourcesSubTab.ADDONS },
                leadingIcon = {
                    Icon(Icons.Rounded.Extension, contentDescription = null, modifier = Modifier.width(16.dp))
                },
                label = { Text("Addons & Listas (${externalAddons.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.tertiary,
                    selectedLabelColor = Color(0xFF041418),
                    selectedLeadingIconColor = Color(0xFF041418)
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_tab_addons")
            )
            FilterChip(
                selected = activeTab == SourcesSubTab.PERSONAL_SERVER,
                onClick = { activeTab = SourcesSubTab.PERSONAL_SERVER },
                leadingIcon = {
                    Icon(Icons.Rounded.Dns, contentDescription = null, modifier = Modifier.width(16.dp))
                },
                label = { Text("Mi Servidor ($hostedCount)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFF10B981),
                    selectedLabelColor = Color(0xFF052E16),
                    selectedLeadingIconColor = Color(0xFF052E16)
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_tab_personal_server")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (activeTab) {
            SourcesSubTab.PERSONAL_SERVER -> {
                PersonalServerHubContent(
                    hostedMediaState = hostedMediaState,
                    vidHideApiKeyConfigured = vidHideApiKeyConfigured,
                    onAddClick = onAddHostedClick,
                    onConfigureVidHideKey = onConfigureVidHideKey,
                    onPlayHosted = onPlayHosted,
                    onOpenHostedDetail = onOpenHostedDetail,
                    onEditHosted = onEditHosted,
                    onManageEpisodes = onManageHostedEpisodes,
                    onTogglePinHosted = onTogglePinHosted,
                    onDeleteHosted = onDeleteHosted,
                    modifier = Modifier.weight(1f)
                )
                return@Column
            }

            SourcesSubTab.ADDONS -> {
                ExternalAddonsHubContent(
                    addons = externalAddons,
                    installState = addonInstallState,
                    onInstallAddon = onInstallExternalAddon,
                    onToggleAddon = onToggleExternalAddon,
                    onRemoveAddon = onRemoveExternalAddon,
                    onInspectAddon = onInspectSourceCatalog,
                    onClearInstallState = onClearAddonInstallState,
                    modifier = Modifier.weight(1f)
                )
                return@Column
            }

            SourcesSubTab.WEBSITES -> Unit
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null)
            },
            placeholder = { Text("Buscar sitio web o proveedor...") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("Todas (${customSources.size + PresetSources.presetProviders.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = Color.White
                )
            )
            SourceCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat.label,
                    onClick = {
                        selectedCategory = if (selectedCategory == cat.label) null else cat.label
                    },
                    label = { Text(cat.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activationFilter == SourcesActivationFilter.ALL,
                onClick = { activationFilter = SourcesActivationFilter.ALL },
                label = { Text("Todos ($totalWebsitesCount)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_filter_all")
            )
            FilterChip(
                selected = activationFilter == SourcesActivationFilter.ACTIVE_ONLY,
                onClick = {
                    activationFilter = if (activationFilter == SourcesActivationFilter.ACTIVE_ONLY) {
                        SourcesActivationFilter.ALL
                    } else {
                        SourcesActivationFilter.ACTIVE_ONLY
                    }
                },
                label = { Text("Activos ($totalActiveWebsitesCount)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFF10B981),
                    selectedLabelColor = Color(0xFF052E16)
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_filter_active")
            )
            FilterChip(
                selected = activationFilter == SourcesActivationFilter.DISABLED_ONLY,
                onClick = {
                    activationFilter = if (activationFilter == SourcesActivationFilter.DISABLED_ONLY) {
                        SourcesActivationFilter.ALL
                    } else {
                        SourcesActivationFilter.DISABLED_ONLY
                    }
                },
                label = { Text("Desactivados ($totalDisabledWebsitesCount)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier
                    .tvFocusRing()
                    .testTag("sources_filter_disabled")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("sources_websites_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "health_scanner_card") {
                SourceHealthScannerCard(
                    healthState = sourceHealthState,
                    onScanAndRepair = onScanAndRepairSources,
                    onToggleHideDead = onToggleHideDeadSources,
                    onToggleAutoScanOnStartup = onToggleAutoScanOnStartup,
                    streamPrefetchEnabled = streamPrefetchEnabled,
                    onToggleStreamPrefetch = onToggleStreamPrefetch
                )
            }

            item(key = "playback_repair_card") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Reparación de reproducción",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Si un título no reproduce o se queda cargando, limpia la caché de streams y detalles y restablece la salud de los hosts. La próxima vez que abras un título se re-extraerá desde cero.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            onRepairPlaybackCaches()
                            repairDone = true
                        },
                        modifier = Modifier.testTag("sources_repair_playback_button")
                    ) {
                        Text("Limpiar cachés y restablecer salud")
                    }
                    if (repairDone) {
                        Text(
                            text = "Reparación aplicada. Vuelve a abrir un título para re-extraerlo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Permitir pre-resolución en datos móviles\n(gasta datos en segundo plano para abrir instantáneo)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = mobilePrewarmAllowed,
                            onCheckedChange = { allowed ->
                                mobilePrewarmAllowed = allowed
                                StreamWarmupSettings.setMobileAllowed(appContext, allowed)
                            },
                            modifier = Modifier.testTag("sources_mobile_prewarm_switch")
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (customSources.isNotEmpty()) {
                            "Tus sitios web ($enabledCustomCount/${customSources.size} activos)"
                        } else {
                            "Tus sitios web (0)"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    if (enabledCustomCount < customSources.size) {
                        TextButton(
                            onClick = onEnableAllCustomSources,
                            modifier = Modifier.testTag("sources_enable_all_custom_button")
                        ) {
                            Text("Activar todos")
                        }
                    }
                }
            }

            when (customSourcesState) {
                UiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                is UiState.Error -> {
                    item {
                        MinimalEmptyState(
                            title = "No se pudieron cargar tus sitios",
                            subtitle = customSourcesState.message
                        )
                    }
                }

                is UiState.Success -> {
                    if (filteredCustom.isEmpty()) {
                        item {
                            MinimalEmptyState(
                                icon = Icons.Rounded.Language,
                                title = if (customSources.isEmpty()) "Aún no agregaste sitios propios" else "Sin coincidencias",
                                subtitle = if (customSources.isEmpty()) {
                                    "Pulsa Agregar para añadir cualquier web de películas, series o lista .m3u / .m3u8 además de los predeterminados."
                                } else {
                                    "Prueba con otro filtro o estado."
                                }
                            )
                        }
                    } else {
                        itemsIndexed(filteredCustom, key = { idx, src -> "custom_${src.id}" }) { _, source ->
                            val isCustomEnabled = source.id !in disabledCustomSourceIds
                            CustomSourceCard(
                                source = source,
                                isEnabled = isCustomEnabled,
                                onToggleEnabled = { onToggleCustomSourceEnabled(source.id) },
                                onOpen = { onInspectSourceCatalog(source.id, source.name) },
                                onToggleFavorite = { onToggleFavorite(source) },
                                onEdit = { onEditSourceClick(source) },
                                onDelete = { onDeleteSource(source.id) }
                            )
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Proveedores predeterminados (${enabledPresetIds.size}/${PresetSources.presetProviders.size} activos)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (enabledPresetIds.isNotEmpty()) {
                            TextButton(
                                onClick = onDisableAllPresets,
                                modifier = Modifier.testTag("sources_disable_all_button")
                            ) {
                                Text("Desactivar todos")
                            }
                        }
                        if (enabledPresetIds.size < PresetSources.presetProviders.size) {
                            TextButton(
                                onClick = onEnableAllPresets,
                                modifier = Modifier.testTag("sources_enable_all_button")
                            ) {
                                Text("Habilitar todos")
                            }
                        }
                    }
                }
                Text(
                    text = "Activa o desactiva cualquier sitio web propio o predeterminado a tu gusto. Solo los sitios activos aparecen en Inicio y Búsqueda.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            itemsIndexed(filteredPresets, key = { idx, p -> "preset_${p.id}" }) { _, preset ->
                val isEnabled = preset.id in enabledPresetIds
                PresetProviderCard(
                    provider = preset,
                    isEnabled = isEnabled,
                    healthRecord = sourceHealthState.records[preset.id],
                    onToggleEnabled = { onTogglePresetProvider(preset.id) },
                    onInspect = { onInspectSourceCatalog(preset.id, preset.name) }
                )
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}
