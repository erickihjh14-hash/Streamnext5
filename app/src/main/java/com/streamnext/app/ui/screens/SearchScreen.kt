package com.streamnext.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.extractor.SiteChallengeException
import com.streamnext.app.data.extractor.UniversalCatalogResolver
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.CatalogSortOption
import com.streamnext.app.data.model.CatalogTypeFilter
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.MediaVerificationInfo
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.SiteVerificationRequest
import com.streamnext.app.data.model.SiteVerificationRetryAction
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.ui.components.ErrorDetailsDialog
import com.streamnext.app.ui.components.MediaPosterCard
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.ShimmerLoadingGrid
import com.streamnext.app.ui.components.SiteCoverageStatusDialog
import com.streamnext.app.ui.components.extractDomainLabel
import com.streamnext.app.ui.components.parseHexColor
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.sortedByOption

private val STREAMFLIX_QUICK_GENRES = listOf(
    "Acción",
    "Animación",
    "Aventura",
    "Ciencia ficción",
    "Comedia",
    "Crimen",
    "Documental",
    "Drama",
    "Fantasía",
    "Misterio",
    "Romance",
    "Suspenso",
    "Terror"
)

@Immutable
data class ManageableWebSource(
    val id: String,
    val name: String,
    val url: String,
    val category: String,
    val accentHex: String,
    val isCustom: Boolean,
    val isEnabled: Boolean
)

@Composable
fun SearchScreen(
    searchQuery: String,
    isGlobalSearch: Boolean,
    selectedSourceId: String?,
    activeSources: List<ExtractionSourceDescriptor>,
    searchState: WebSearchState,
    onQuerySubmit: (String) -> Unit,
    onEmptyQuerySubmit: () -> Unit,
    onClearSearch: () -> Unit,
    onToggleGlobalSearch: (Boolean) -> Unit,
    onSelectSourceId: (String?) -> Unit,
    onLoadMore: () -> Unit,
    onRetrySingleSearch: () -> Unit,
    onRetryGlobalProvider: (String) -> Unit,
    onClearCacheAndRetry: () -> Unit,
    onOpenMediaDetail: (CatalogMediaItem) -> Unit,
    onPlayMediaDirectly: (CatalogMediaItem) -> Unit,
    onSeeAllSources: () -> Unit,
    onOpenInternalBrowser: (query: String, url: String?) -> Unit,
    modifier: Modifier = Modifier,
    loadedCatalogItems: List<CatalogMediaItem> = emptyList(),
    verificationByUrl: Map<String, MediaVerificationInfo> = emptyMap(),
    challengeProviders: List<SiteVerificationRequest> = emptyList(),
    onVerifySite: (SiteVerificationRequest) -> Unit = {},
    isExtractingProvider: Boolean = false,
    onOpenProviderCatalog: ((sourceId: String, sourceName: String) -> Unit)? = null,
    allManageableSources: List<ManageableWebSource> = emptyList(),
    onToggleSourceEnabled: ((sourceId: String, isCustom: Boolean) -> Unit)? = null,
    onStopSearchEarly: () -> Unit = {}
) {
    val focusManager = LocalFocusManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var draftQuery by remember(searchQuery) { mutableStateOf(searchQuery) }
    var typeFilter by remember { mutableStateOf(CatalogTypeFilter.ALL) }
    var sortOption by remember { mutableStateOf(CatalogSortOption.RELEVANCE) }
    // 6A: filtros de idioma/calidad (persistidos y sincronizables).
    val searchFeaturePrefs = remember { com.streamnext.app.features.StreamNextPreferences.get(context) }
    var languageFilter by remember { mutableStateOf(searchFeaturePrefs.searchLanguageFilter) }
    var minQualityFilter by remember { mutableStateOf(searchFeaturePrefs.searchMinQuality) }
    var inspectedError by remember { mutableStateOf<Pair<String, Throwable>?>(null) }
    var showProviderChooser by remember { mutableStateOf(false) }
    var showSiteCoverageDialog by remember { mutableStateOf(false) }

    val activeProvider = remember(activeSources, selectedSourceId) {
        activeSources.firstOrNull { it.id == selectedSourceId } ?: activeSources.firstOrNull()
    }

    val providerCatalogItems = remember(loadedCatalogItems, activeProvider, activeSources) {
        val targetId = activeProvider?.id
        loadedCatalogItems.asSequence()
            .filter { item -> targetId == null || item.sourceId == targetId }
            .filterNot { item -> isLikelyTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis) }
            .distinctBy { it.detailUrl }
            .take(24)
            .toList()
    }

    var instantLocalMatches by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
    LaunchedEffect(draftQuery, searchState, loadedCatalogItems, activeProvider, isGlobalSearch) {
        val q = draftQuery.trim()
        if (searchState !is WebSearchState.Idle || q.length < 2 || loadedCatalogItems.isEmpty()) {
            instantLocalMatches = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(80L)
        val computed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            loadedCatalogItems.asSequence()
                .filter { item ->
                    isGlobalSearch || activeProvider == null || item.sourceId == activeProvider.id
                }
                .distinctBy { it.detailUrl }
                .filterNot { item ->
                    isLikelyTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis)
                }
                .filter { item ->
                    WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, q)
                }
                .take(12)
                .toList()
        }
        instantLocalMatches = computed
    }

    // Retain last single-provider results while SearchingMore loads page N+1 (matches StreamFlix)
    var cachedSingleSuccess by remember { mutableStateOf<WebSearchState.SuccessSearching?>(null) }
    LaunchedEffect(searchState) {
        when (searchState) {
            is WebSearchState.SuccessSearching -> cachedSingleSuccess = searchState
            is WebSearchState.Idle,
            is WebSearchState.Searching,
            is WebSearchState.GlobalSearching,
            is WebSearchState.SuccessGlobalSearching,
            is WebSearchState.FailedSearching -> {
                if (searchState !is WebSearchState.SuccessSearching) {
                    cachedSingleSuccess = null
                }
            }
            is WebSearchState.SearchingMore -> Unit
        }
    }

    val accentBySource = remember(activeSources) {
        activeSources.associate { it.id to it.accentHex }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gridColumns = when {
            maxWidth >= 960.dp -> 6
            maxWidth >= 600.dp -> 5
            else -> 3
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // StreamFlix Reborn Search Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draftQuery,
                    onValueChange = { draftQuery = it },
                    placeholder = {
                        Text(
                            text = if (isGlobalSearch || activeProvider == null) {
                                "Buscar película, serie o anime..."
                            } else {
                                "Buscar en ${activeProvider.name}..."
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Buscar",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = {
                        if (draftQuery.isNotEmpty() || searchState != WebSearchState.Idle) {
                            IconButton(
                                onClick = {
                                    draftQuery = ""
                                    onClearSearch()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Limpiar búsqueda",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            val trimmed = draftQuery.trim()
                            if (trimmed.isEmpty()) {
                                onEmptyQuerySubmit()
                            } else {
                                focusManager.clearFocus()
                                onQuerySubmit(trimmed)
                            }
                        }
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("search_input")
                )

                Button(
                    onClick = {
                        val trimmed = draftQuery.trim()
                        if (trimmed.isEmpty()) {
                            onEmptyQuerySubmit()
                        } else {
                            focusManager.clearFocus()
                            onQuerySubmit(trimmed)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(54.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.medium)
                        .testTag("search_submit_button")
                ) {
                    Text("Buscar")
                }
            }

            // StreamFlix Active Provider Selector + Búsqueda global toggle (`sw_global_search`)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(
                        1.dp,
                        if (activeProvider != null && !isGlobalSearch) {
                            parseHexColor(activeProvider.accentHex, MaterialTheme.colorScheme.primary).copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.outline
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .tvFocusRing(shape = MaterialTheme.shapes.medium)
                        .clickable(enabled = activeSources.isNotEmpty() || allManageableSources.isNotEmpty()) {
                            showProviderChooser = true
                        }
                        .testTag("search_provider_picker_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val dotColor = activeProvider?.let {
                            parseHexColor(it.accentHex, MaterialTheme.colorScheme.primary)
                        } ?: MaterialTheme.colorScheme.onSurfaceVariant
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = when {
                                activeProvider != null -> "Sitio: ${activeProvider.name}"
                                allManageableSources.isNotEmpty() -> "Sin sitios activos (activar)"
                                else -> "Elegir sitio web"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = "Cambiar sitio web",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val isTvSwitch = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
                    Text(
                        text = "Búsqueda global",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = isGlobalSearch,
                        onCheckedChange = onToggleGlobalSearch,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .then(if (isTvSwitch) Modifier.tvFocusRing(shape = RoundedCornerShape(16.dp)) else Modifier)
                            .testTag("search_global_switch")
                    )
                }
            }

            // Secondary row: Ver catálogo del sitio activo + Abrir sitio en navegador web
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activeProvider != null && onOpenProviderCatalog != null) {
                    OutlinedButton(
                        onClick = { onOpenProviderCatalog(activeProvider.id, activeProvider.name) },
                        border = BorderStroke(
                            1.dp,
                            parseHexColor(activeProvider.accentHex, MaterialTheme.colorScheme.primary).copy(alpha = 0.55f)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.medium)
                            .testTag("search_open_provider_catalog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ver catálogo de ${activeProvider.name}", maxLines = 1)
                    }
                }

                if (com.streamnext.app.core.LocalUiPerformanceState.current?.isTv != true) {
                    OutlinedButton(
                        onClick = {
                            val q = draftQuery.trim()
                            val targetUrl = activeProvider?.let { src ->
                                if (q.isNotBlank()) WebCatalogExtractor.buildSiteSearchUrl(src.url, q)
                                else src.url
                            }
                            onOpenInternalBrowser(q, targetUrl)
                        },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.medium)
                            .testTag("search_open_internal_browser_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Abrir en navegador web", maxLines = 1)
                    }
                }
            }

            // 0ms Instant Local Catalog Filter Strip while user types
            if (instantLocalMatches.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("search_instant_local_row")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "En catálogo cargado (${instantLocalMatches.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Toca para abrir o reproducir",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(
                            items = instantLocalMatches,
                            key = { idx, item -> "inst_${item.sourceId}_${item.detailUrl}" },
                            contentType = { _, _ -> "poster_card" }
                        ) { _, item ->
                            val accent = parseHexColor(
                                accentBySource[item.sourceId] ?: "#9D34FF",
                                MaterialTheme.colorScheme.primary
                            )
                            MediaPosterCard(
                                item = item,
                                accentColor = accent,
                                onClick = { onOpenMediaDetail(item) },
                                onQuickPlay = { onPlayMediaDirectly(item) }
                            )
                        }
                    }
                }
            }

            // Filters & sort row when search results are displayed
            if (searchState is WebSearchState.SuccessSearching ||
                searchState is WebSearchState.SearchingMore ||
                searchState is WebSearchState.SuccessGlobalSearching
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CatalogTypeFilter.entries.forEach { tf ->
                        FilterChip(
                            selected = typeFilter == tf,
                            onClick = { typeFilter = tf },
                            label = { Text(tf.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("search_filter_${tf.name.lowercase()}")
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Sort,
                        contentDescription = "Ordenar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    listOf(
                        CatalogSortOption.RELEVANCE,
                        CatalogSortOption.TITLE_ASC,
                        CatalogSortOption.YEAR_DESC
                    ).forEach { opt ->
                        FilterChip(
                            selected = sortOption == opt,
                            onClick = { sortOption = opt },
                            label = { Text(opt.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                        )
                    }
                }
                // 6A: idioma (latino primero) y calidad mínima.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("ALL" to "Todo idioma", "LATINO" to "Español latino", "CASTELLANO" to "Castellano", "SUBTITULADO" to "Subtitulado", "INGLES" to "Inglés").forEach { (code, label) ->
                        FilterChip(
                            selected = languageFilter == code,
                            onClick = {
                                languageFilter = code
                                searchFeaturePrefs.searchLanguageFilter = code
                            },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("search_lang_filter_${code.lowercase()}")
                        )
                    }
                    listOf("" to "Toda calidad", "720" to "HD 720+", "1080" to "FHD 1080+").forEach { (code, label) ->
                        FilterChip(
                            selected = minQualityFilter == code,
                            onClick = {
                                minQualityFilter = code
                                searchFeaturePrefs.searchMinQuality = code
                            },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("search_quality_filter_${code.ifBlank { "all" }}")
                        )
                    }
                }
            }

            // StreamFlix Main Search Body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val currentState = searchState) {
                    WebSearchState.Idle -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("search_idle_list"),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // StreamFlix Active Provider Strip & Extracted Catalog Preview
                            if (activeSources.isNotEmpty() && activeProvider != null) {
                                item(key = "idle_active_provider_card") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface,
                                        shape = MaterialTheme.shapes.medium,
                                        border = BorderStroke(
                                            1.dp,
                                            parseHexColor(activeProvider.accentHex, MaterialTheme.colorScheme.primary)
                                                .copy(alpha = 0.45f)
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("search_active_provider_card")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Sitio seleccionado: ${activeProvider.name}",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${extractDomainLabel(activeProvider.url)} · ${activeProvider.category}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                TextButton(
                                                    onClick = { showProviderChooser = true },
                                                    modifier = Modifier
                                                        .height(48.dp)
                                                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                        .testTag("search_change_provider_inline_button")
                                                ) {
                                                    Text("Cambiar sitio")
                                                }
                                            }

                                            // Quick horizontal pills for fast switching across sites (hidden on TV where "Cambiar sitio" modal keeps navigation calm)
                                            if (com.streamnext.app.core.LocalUiPerformanceState.current?.isTv != true) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .horizontalScroll(rememberScrollState()),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    activeSources.take(15).forEach { src ->
                                                        val isSelected = src.id == activeProvider.id
                                                        val accent = parseHexColor(
                                                            src.accentHex,
                                                            MaterialTheme.colorScheme.primary
                                                        )
                                                        FilterChip(
                                                            selected = isSelected,
                                                            onClick = { onSelectSourceId(src.id) },
                                                            label = { Text(src.name, maxLines = 1) },
                                                            colors = FilterChipDefaults.filterChipColors(
                                                                selectedContainerColor = accent,
                                                                selectedLabelColor = Color.White
                                                            ),
                                                            modifier = Modifier
                                                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                                                .testTag("search_quick_provider_${src.id}")
                                                        )
                                                    }
                                                }
                                            }

                                            if (isExtractingProvider) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    CircularProgressIndicator(
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                    Text(
                                                        text = "Extrayendo catálogo de ${activeProvider.name}...",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            } else if (providerCatalogItems.isNotEmpty()) {
                                                Column(
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.testTag("search_provider_catalog_preview")
                                                ) {
                                                    Text(
                                                        text = "Catálogo extraído de ${activeProvider.name} (${providerCatalogItems.size})",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    val accent = parseHexColor(
                                                        activeProvider.accentHex,
                                                        MaterialTheme.colorScheme.primary
                                                    )
                                                    LazyRow(
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        itemsIndexed(
                                                            items = providerCatalogItems,
                                                            key = { idx, item -> "pcat_${activeProvider.id}_${item.detailUrl}" },
                                                            contentType = { _, _ -> "poster_card" }
                                                        ) { _, item ->
                                                            MediaPosterCard(
                                                                item = item,
                                                                accentColor = accent,
                                                                onClick = { onOpenMediaDetail(item) },
                                                                onQuickPlay = { onPlayMediaDirectly(item) }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "idle_genres_header") {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Géneros",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = if (isGlobalSearch || activeProvider == null) {
                                            "Toca un género para extraer títulos en todos los sitios activos."
                                        } else {
                                            "Toca un género para extraer títulos directamente desde ${activeProvider.name}."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            val genreRows = STREAMFLIX_QUICK_GENRES.chunked(2)
                            itemsIndexed(
                                items = genreRows,
                                key = { idx, row -> "genre_row_${row.first()}" }
                            ) { _, row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    row.forEach { genre ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = MaterialTheme.shapes.medium,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(50.dp)
                                                .tvFocusRing(shape = MaterialTheme.shapes.medium)
                                                .clickable {
                                                    draftQuery = genre
                                                    focusManager.clearFocus()
                                                    onQuerySubmit(genre)
                                                }
                                                .testTag("search_genre_${genre.lowercase().replace(" ", "_")}")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.CenterStart,
                                                modifier = Modifier.padding(horizontal = 14.dp)
                                            ) {
                                                Text(
                                                    text = genre,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (row.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }

                            if (activeSources.isEmpty()) {
                                item(key = "idle_no_sources") {
                                    MinimalEmptyState(
                                        title = "Sin sitios activos",
                                        subtitle = "Activa proveedores predeterminados o agrega tu propio sitio web en Fuentes."
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Button(
                                        onClick = onSeeAllSources,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        Text("Ir a Fuentes")
                                    }
                                }
                            }
                        }
                    }

                    WebSearchState.Searching, WebSearchState.GlobalSearching -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Text(
                                    text = if (isGlobalSearch || activeProvider == null) {
                                        "Buscando en los sitios web..."
                                    } else {
                                        "Extrayendo resultados de ${activeProvider.name}..."
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            ShimmerLoadingGrid(columns = gridColumns, rows = 2)
                        }
                    }

                    is WebSearchState.FailedSearching -> {
                        val failedSourceUrl = activeSources.firstOrNull { it.name == currentState.sourceName }?.url
                        val challengeErr = currentState.error as? SiteChallengeException
                        val verifyAction: (() -> Unit)? = if (challengeErr != null) {
                            {
                                val matchedSource = activeSources.firstOrNull { it.name == currentState.sourceName }
                                onVerifySite(
                                    SiteVerificationRequest(
                                        sourceId = matchedSource?.id ?: currentState.sourceName,
                                        sourceName = currentState.sourceName,
                                        url = challengeErr.challengeUrl.ifBlank {
                                            failedSourceUrl?.let {
                                                WebCatalogExtractor.buildSiteSearchUrl(it, currentState.query)
                                            }.orEmpty()
                                        },
                                        isRecaptcha = challengeErr.isRecaptcha,
                                        retryAction = SiteVerificationRetryAction.SingleProviderSearch(
                                            sourceId = matchedSource?.id ?: selectedSourceId.orEmpty(),
                                            query = currentState.query
                                        )
                                    )
                                )
                            }
                        } else {
                            null
                        }
                        StreamFlixSearchErrorPanel(
                            sourceName = currentState.sourceName,
                            error = currentState.error,
                            httpCode = currentState.httpCode,
                            onVerifySite = verifyAction,
                            onRetry = onRetrySingleSearch,
                            onClearCache = onClearCacheAndRetry,
                            onOpenInInternalBrowser = {
                                val targetUrl = failedSourceUrl?.let {
                                    WebCatalogExtractor.buildSiteSearchUrl(it, currentState.query)
                                }
                                onOpenInternalBrowser(currentState.query, targetUrl)
                            },
                            onShowDetails = {
                                inspectedError = currentState.sourceName to currentState.error
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        )
                    }

                    is WebSearchState.SuccessSearching, WebSearchState.SearchingMore -> {
                        val activeSuccess = (currentState as? WebSearchState.SuccessSearching) ?: cachedSingleSuccess
                        val isLoadingMore = currentState is WebSearchState.SearchingMore
                        if (activeSuccess == null) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            }
                        } else {
                            val filtered = remember(activeSuccess.results, typeFilter, sortOption, languageFilter, minQualityFilter) {
                                val base = com.streamnext.app.features.SearchFilterLogic.applySearchFilters(
                                    items = activeSuccess.results.filter { item -> matchesStreamFlixType(item, typeFilter) },
                                    languageFilter = languageFilter,
                                    minQuality = minQualityFilter
                                )
                                if (sortOption == CatalogSortOption.RELEVANCE) base
                                else base.sortedByOption(sortOption)
                            }

                            if (filtered.isEmpty() && !isLoadingMore) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    MinimalEmptyState(
                                        icon = Icons.Rounded.Movie,
                                        title = "Sin resultados en ${activeSuccess.sourceName}",
                                        subtitle = "Cambia de sitio web arriba o activa 'Búsqueda global' para consultar todos los sitios."
                                    )
                                    OutlinedButton(
                                        onClick = { showProviderChooser = true },
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Text("Elegir otro sitio web")
                                    }
                                    if (!isGlobalSearch) {
                                        Button(
                                            onClick = { onToggleGlobalSearch(true) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = Color.White
                                            ),
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Text("Activar Búsqueda global")
                                        }
                                    }
                                }
                            } else {
                                // remember: antes el chunked de TODOS los
                                // resultados se recalculaba en cada
                                // recomposición (cada tecla en el buscador).
                                val rows = remember(filtered, gridColumns) { filtered.chunked(gridColumns) }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("search_single_results_grid"),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    item(key = "single_header") {
                                        Text(
                                            text = "${activeSuccess.sourceName} · ${filtered.size} ${if (filtered.size == 1) "resultado" else "resultados"}",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                    }

                                    itemsIndexed(
                                        items = rows,
                                        key = { rowIdx, row -> "sgrid_${row.firstOrNull()?.detailUrl.orEmpty()}" }
                                    ) { _, rowItems ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            rowItems.forEach { item ->
                                                val accent = parseHexColor(
                                                    accentBySource[item.sourceId] ?: "#9D34FF",
                                                    MaterialTheme.colorScheme.primary
                                                )
                                                MediaPosterCard(
                                                    item = item,
                                                    accentColor = accent,
                                                    onClick = { onOpenMediaDetail(item) },
                                                    onQuickPlay = { onPlayMediaDirectly(item) },
                                                    fillWidth = true,
                                                    verification = verificationByUrl[item.detailUrl],
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            repeat(gridColumns - rowItems.size) {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }

                                    if (isLoadingMore) {
                                        item(key = "single_loading_more") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                        }
                                    } else if (activeSuccess.hasMore) {
                                        item(key = "single_load_more") {
                                            OutlinedButton(
                                                onClick = onLoadMore,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.medium)
                                                    .testTag("search_load_more_button")
                                            ) {
                                                Text("Cargar más resultados")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    is WebSearchState.SuccessGlobalSearching -> {
                        if (currentState.providerResults.isEmpty()) {
                            MinimalEmptyState(
                                title = "Sin sitios activos",
                                subtitle = "Habilita proveedores predeterminados o añade un sitio web en Fuentes.",
                                modifier = Modifier.padding(20.dp)
                            )
                        } else {
                            val summaryCounts = remember(currentState.providerResults, typeFilter) {
                                val total = currentState.providerResults.size
                                var loading = 0
                                var visibleHits = 0
                                var errors = 0
                                var cloudflare = 0
                                for (pr in currentState.providerResults) {
                                    when (val st = pr.state) {
                                        is ProviderSearchItemState.Loading -> loading++
                                        is ProviderSearchItemState.Success -> {
                                            if (st.results.any { matchesStreamFlixType(it, typeFilter) }) {
                                                visibleHits++
                                            }
                                        }
                                        is ProviderSearchItemState.Error -> {
                                            errors++
                                            if (st.error is SiteChallengeException) {
                                                cloudflare++
                                            }
                                        }
                                    }
                                }
                                intArrayOf(total, loading, total - loading, visibleHits, errors, cloudflare)
                            }
                            val totalSites = summaryCounts[0]
                            val loadingSites = summaryCounts[1]
                            val completedSites = summaryCounts[2]
                            val visibleHitSites = summaryCounts[3]
                            val errorSites = summaryCounts[4]
                            val cloudflareSites = summaryCounts[5]
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("search_global_results_list"),
                                contentPadding = PaddingValues(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                item(key = "global_progress_strip") {
                                    val summaryText = when {
                                        currentState.fromCache ->
                                            "Búsqueda completa (caché) · $visibleHitSites con resultados ($totalSites sitios)"
                                        loadingSites > 0 && currentState.isWave1Completed ->
                                            "Resultados parciales · analizando a fondo ($completedSites/$totalSites) · $visibleHitSites con resultados"
                                        loadingSites > 0 ->
                                            "Buscando en todos los sitios · $completedSites/$totalSites listos · $visibleHitSites con resultados"
                                        else ->
                                            "Búsqueda completa en $totalSites sitios · $visibleHitSites con resultados"
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp)
                                            .testTag("search_global_progress_strip")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                if (loadingSites > 0) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(14.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Public,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                Text(
                                                    text = summaryText,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Surface(
                                                    onClick = { showSiteCoverageDialog = true },
                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(8.dp),
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                                    modifier = Modifier
                                                        .heightIn(min = 36.dp)
                                                        .testTag("search_site_coverage_button")
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Language,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Text(
                                                            text = "Estado de sitios ($totalSites) · WebView",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }
                                                if (cloudflareSites > 0) {
                                                    Surface(
                                                        onClick = { showSiteCoverageDialog = true },
                                                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                                                        shape = RoundedCornerShape(8.dp),
                                                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
                                                        modifier = Modifier.heightIn(min = 36.dp)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Security,
                                                                contentDescription = null,
                                                                tint = Color(0xFFF59E0B),
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Text(
                                                                text = "$cloudflareSites Cloudflare",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = Color(0xFFF59E0B)
                                                            )
                                                        }
                                                    }
                                                } else if (errorSites > 0) {
                                                    Surface(
                                                        onClick = { showSiteCoverageDialog = true },
                                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                                        shape = RoundedCornerShape(8.dp),
                                                        modifier = Modifier.heightIn(min = 36.dp)
                                                    ) {
                                                        Text(
                                                            text = "$errorSites sin conexión",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                                if (loadingSites > 0 && visibleHitSites > 0) {
                                                    Surface(
                                                        onClick = onStopSearchEarly,
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        shape = RoundedCornerShape(8.dp),
                                                        border = BorderStroke(
                                                            1.dp,
                                                            MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                                        ),
                                                        modifier = Modifier
                                                            .heightIn(min = 48.dp)
                                                            .testTag("search_stop_early_button")
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Stop,
                                                                contentDescription = "Detener búsqueda",
                                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Text(
                                                                text = "Detener",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = currentState.providerResults,
                                    key = { idx, pr -> "global_${pr.sourceId}" }
                                ) { _, providerResult ->
                                    GlobalProviderResultSection(
                                        providerResult = providerResult,
                                        typeFilter = typeFilter,
                                        sortOption = sortOption,
                                        verificationByUrl = verificationByUrl,
                                        onOpenMediaDetail = onOpenMediaDetail,
                                        onPlayMediaDirectly = onPlayMediaDirectly,
                                        onRetryProvider = { onRetryGlobalProvider(providerResult.sourceId) },
                                        onOpenInBrowser = {
                                            val searchUrl = WebCatalogExtractor.buildSiteSearchUrl(
                                                providerResult.sourceUrl,
                                                currentState.query
                                            )
                                            onOpenInternalBrowser(currentState.query, searchUrl)
                                        },
                                        onShowErrorDetails = { err ->
                                            inspectedError = providerResult.sourceName to err
                                        }
                                    )
                                }

                                if (loadingSites == 0 && visibleHitSites == 0) {
                                    item(key = "global_no_hits_fallback") {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 20.dp)
                                                .testTag("search_global_empty_card")
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(18.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Text(
                                                    text = "Sin coincidencias para \"${currentState.query}\"",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "Prueba con menos palabras, quita el filtro de tipo o busca directamente en un sitio específico.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    OutlinedButton(
                                                        onClick = { showProviderChooser = true }
                                                    ) {
                                                        Text("Elegir sitio")
                                                    }
                                                    if (activeProvider != null) {
                                                        Button(
                                                            onClick = {
                                                                onOpenInternalBrowser(
                                                                    currentState.query,
                                                                    WebCatalogExtractor.buildSiteSearchUrl(
                                                                        activeProvider.url,
                                                                        currentState.query
                                                                    )
                                                                )
                                                            }
                                                        ) {
                                                            Text("Abrir en navegador")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showProviderChooser) {
        ProviderChooserDialog(
            activeSources = activeSources,
            selectedSourceId = activeProvider?.id,
            allManageableSources = allManageableSources,
            onToggleSourceEnabled = onToggleSourceEnabled,
            onSelectSource = { source ->
                onSelectSourceId(source.id)
                showProviderChooser = false
            },
            onOpenSourcesTab = {
                showProviderChooser = false
                onSeeAllSources()
            },
            onDismiss = { showProviderChooser = false }
        )
    }

    if (showSiteCoverageDialog) {
        val globalState = searchState as? WebSearchState.SuccessGlobalSearching
        if (globalState != null) {
            SiteCoverageStatusDialog(
                query = globalState.query,
                providerResults = globalState.providerResults,
                onRetryProvider = { sourceId -> onRetryGlobalProvider(sourceId) },
                onSearchInWebView = { pr ->
                    showSiteCoverageDialog = false
                    val url = WebCatalogExtractor.buildSiteSearchUrl(pr.sourceUrl, globalState.query)
                    onOpenInternalBrowser(globalState.query, url)
                },
                onDismiss = { showSiteCoverageDialog = false },
                challengeProviders = challengeProviders,
                onVerifySite = onVerifySite
            )
        } else {
            showSiteCoverageDialog = false
        }
    }

    inspectedError?.let { (srcName, err) ->
        ErrorDetailsDialog(
            error = err,
            sourceName = srcName,
            onDismiss = { inspectedError = null }
        )
    }
}

@Composable
private fun ProviderChooserDialog(
    activeSources: List<ExtractionSourceDescriptor>,
    selectedSourceId: String?,
    allManageableSources: List<ManageableWebSource> = emptyList(),
    onToggleSourceEnabled: ((sourceId: String, isCustom: Boolean) -> Unit)? = null,
    onSelectSource: (ExtractionSourceDescriptor) -> Unit,
    onOpenSourcesTab: () -> Unit,
    onDismiss: () -> Unit
) {
    var filterText by remember { mutableStateOf("") }
    val canManage = onToggleSourceEnabled != null && allManageableSources.isNotEmpty()
    var manageMode by remember(activeSources.isEmpty(), canManage) {
        mutableStateOf(canManage && activeSources.isEmpty())
    }
    val filteredActive = remember(activeSources, filterText) {
        val q = filterText.trim().lowercase()
        if (q.isBlank()) activeSources
        else activeSources.filter {
            it.name.lowercase().contains(q) ||
                it.url.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }
    val filteredManageable = remember(allManageableSources, filterText) {
        val q = filterText.trim().lowercase()
        if (q.isBlank()) allManageableSources
        else allManageableSources.filter {
            it.name.lowercase().contains(q) ||
                it.url.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }
    val enabledCount = remember(allManageableSources) { allManageableSources.count { it.isEnabled } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = if (manageMode) {
                    "Activar o desactivar sitios ($enabledCount/${allManageableSources.size})"
                } else {
                    "Elegir sitio web (${activeSources.size})"
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_provider_chooser_dialog")
            ) {
                if (canManage) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !manageMode,
                            onClick = { manageMode = false },
                            label = { Text("Elegir (${activeSources.size})") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier
                                .tvFocusRing()
                                .testTag("provider_chooser_mode_select")
                        )
                        FilterChip(
                            selected = manageMode,
                            onClick = { manageMode = true },
                            label = { Text("Activar / Desactivar") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF10B981),
                                selectedLabelColor = Color(0xFF052E16)
                            ),
                            modifier = Modifier
                                .tvFocusRing()
                                .testTag("provider_chooser_mode_manage")
                        )
                    }
                }

                OutlinedTextField(
                    value = filterText,
                    onValueChange = { filterText = it },
                    placeholder = { Text("Filtrar sitio web...") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_chooser_filter_input")
                )

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    if (manageMode && onToggleSourceEnabled != null) {
                        itemsIndexed(
                            items = filteredManageable,
                            key = { idx, src -> "manage_${src.id}" }
                        ) { _, src ->
                            val accent = parseHexColor(src.accentHex, MaterialTheme.colorScheme.primary)
                            Surface(
                                color = if (src.isEnabled) {
                                    accent.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (src.isEnabled) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .tvFocusRing(shape = MaterialTheme.shapes.medium)
                                    .clickable { onToggleSourceEnabled(src.id, src.isCustom) }
                                    .testTag("chooser_manage_row_${src.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(if (src.isEnabled) accent else accent.copy(alpha = 0.35f))
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = src.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (src.isEnabled) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(extractDomainLabel(src.url))
                                                append(" · ")
                                                append(src.category)
                                                if (src.isCustom) append(" · Propio")
                                                if (!src.isEnabled) append(" · Desactivado")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Switch(
                                        checked = src.isEnabled,
                                        onCheckedChange = { onToggleSourceEnabled(src.id, src.isCustom) },
                                        colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.testTag("chooser_toggle_${src.id}")
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = filteredActive,
                            key = { idx, src -> "chooser_${src.id}" }
                        ) { _, src ->
                            val isSelected = src.id == selectedSourceId
                            val accent = parseHexColor(src.accentHex, MaterialTheme.colorScheme.primary)
                            Surface(
                                color = if (isSelected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) accent else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .tvFocusRing(shape = MaterialTheme.shapes.medium)
                                    .clickable { onSelectSource(src) }
                                    .testTag("provider_option_${src.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = src.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${extractDomainLabel(src.url)} · ${src.category}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Sitio activo",
                                            tint = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        },
        dismissButton = {
            TextButton(onClick = onOpenSourcesTab) {
                Text("Gestionar fuentes")
            }
        }
    )
}

private fun isLikelyTrailerOrPromoMedia(title: String, url: String, synopsis: String = ""): Boolean {
    return WebCatalogExtractor.isTrailerOrPromoMedia(title, url, synopsis)
}

private fun matchesStreamFlixType(item: CatalogMediaItem, typeFilter: CatalogTypeFilter): Boolean {
    val typeOk = when (typeFilter) {
        CatalogTypeFilter.ALL -> item.mediaType == MediaType.MOVIE || item.mediaType == MediaType.SERIES
        CatalogTypeFilter.MOVIES -> item.mediaType == MediaType.MOVIE
        CatalogTypeFilter.SERIES -> item.mediaType == MediaType.SERIES
        CatalogTypeFilter.LIVE -> item.mediaType == MediaType.LIVE
    }
    if (!typeOk) return false
    return !isLikelyTrailerOrPromoMedia(item.title, item.detailUrl, item.synopsis)
}

@Composable
private fun SiteVerificationStrip(
    challengeProviders: List<SiteVerificationRequest>,
    onVerifySite: (SiteVerificationRequest) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .testTag("search_verification_strip")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Verificación de sitios (${challengeProviders.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Toca un sitio solo si deseas completar su verificación y ver sus resultados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                challengeProviders.forEach { req ->
                    OutlinedButton(
                        onClick = { onVerifySite(req) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.medium)
                            .testTag("verify_site_chip_${req.sourceId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Verificar ${req.sourceName}")
                    }
                }
            }
        }
    }
}

@Composable
private fun GlobalProviderResultSection(
    providerResult: ProviderSearchResult,
    typeFilter: CatalogTypeFilter,
    sortOption: CatalogSortOption,
    verificationByUrl: Map<String, MediaVerificationInfo>,
    onOpenMediaDetail: (CatalogMediaItem) -> Unit,
    onPlayMediaDirectly: (CatalogMediaItem) -> Unit,
    onRetryProvider: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onShowErrorDetails: (Throwable) -> Unit
) {
    val accent = parseHexColor(providerResult.accentHex, MaterialTheme.colorScheme.primary)
    val successFiltered = remember(providerResult.state, typeFilter, sortOption) {
        val st = providerResult.state as? ProviderSearchItemState.Success ?: return@remember null
        st.results
            .filter { item -> matchesStreamFlixType(item, typeFilter) }
            .let { list ->
                if (sortOption == CatalogSortOption.RELEVANCE) list
                else list.sortedByOption(sortOption)
            }
    }

    // Show ONLY sites with matching titles; hide Loading, Error, and 0-result sections cleanly
    if (providerResult.state !is ProviderSearchItemState.Success || successFiltered.isNullOrEmpty()) {
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val statusSuffix = when (providerResult.state) {
            is ProviderSearchItemState.Loading -> "Buscando..."
            is ProviderSearchItemState.Error -> "Sin respuesta"
            is ProviderSearchItemState.Success -> {
                val filteredList = successFiltered.orEmpty()
                val word = if (filteredList.size == 1) "resultado" else "resultados"
                "${filteredList.size} $word"
            }
        }

        val isUniversalRow = providerResult.sourceId == UniversalCatalogResolver.UNIVERSAL_SOURCE_ID
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${providerResult.sourceName} - $statusSuffix",
                style = MaterialTheme.typography.titleMedium,
                color = if (providerResult.state is ProviderSearchItemState.Error) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onBackground
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isUniversalRow) {
                Surface(
                    color = accent.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "IMDb · Oficial",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            if (providerResult.state is ProviderSearchItemState.Loading) {
                CircularProgressIndicator(
                    color = accent,
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
            }
        }

        when (val st = providerResult.state) {
            is ProviderSearchItemState.Loading -> Unit
            is ProviderSearchItemState.Success -> {
                val filtered = successFiltered.orEmpty()
                if (filtered.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            items = filtered,
                            key = { idx, item -> "gitem_${providerResult.sourceId}_${item.id}_${item.detailUrl}" },
                            contentType = { _, _ -> "poster_card" }
                        ) { _, item ->
                            MediaPosterCard(
                                item = item,
                                accentColor = accent,
                                onClick = { onOpenMediaDetail(item) },
                                onQuickPlay = { onPlayMediaDirectly(item) },
                                verification = verificationByUrl[item.detailUrl]
                            )
                        }
                    }
                }
            }

            is ProviderSearchItemState.Error -> {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = st.error.localizedMessage ?: "Error al buscar en ${providerResult.sourceName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRetryProvider,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reintentar")
                            }
                            OutlinedButton(
                                onClick = onOpenInBrowser,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Navegador")
                            }
                            TextButton(
                                onClick = { onShowErrorDetails(st.error) },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Detalles")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Panel de error de búsqueda replicado fielmente de `layout_is_loading_mobile.xml` de StreamFlix:
 * Título de error + Reintentar + Vaciar caché + Navegador interno + Detalles del error.
 */
@Composable
private fun StreamFlixSearchErrorPanel(
    sourceName: String,
    error: Throwable,
    httpCode: Int?,
    onRetry: () -> Unit,
    onClearCache: () -> Unit,
    onOpenInInternalBrowser: () -> Unit,
    onShowDetails: () -> Unit,
    modifier: Modifier = Modifier,
    onVerifySite: (() -> Unit)? = null
) {
    val isChallenge = error is SiteChallengeException
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (isChallenge) Icons.Rounded.Security else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = if (isChallenge) "Verificación requerida (reCAPTCHA)" else "Ocurrió un error",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isChallenge) {
                "$sourceName pide completar una verificación de seguridad para mostrar sus resultados."
            } else {
                buildString {
                    append(sourceName)
                    if (httpCode != null) append(" (HTTP $httpCode)")
                    append(": ")
                    append(error.localizedMessage ?: "Error desconocido")
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(22.dp))

        if (onVerifySite != null) {
            Button(
                onClick = onVerifySite,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("search_verify_site_button")
            ) {
                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Completar verificación / reCAPTCHA")
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("search_error_retry_button")
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Reintentar")
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = onClearCache,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("search_error_clear_cache_button")
        ) {
            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Vaciar caché")
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = onOpenInInternalBrowser,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("search_error_browser_button")
        ) {
            Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Abrir en navegador interno")
        }

        Spacer(modifier = Modifier.height(10.dp))

        TextButton(
            onClick = onShowDetails,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("search_error_details_button")
        ) {
            Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Detalles del error")
        }
    }
}
