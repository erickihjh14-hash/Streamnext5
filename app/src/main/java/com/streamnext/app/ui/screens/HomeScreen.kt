package com.streamnext.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.streamnext.app.core.AppPerformanceManager
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.R
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.CatalogSortOption
import com.streamnext.app.data.model.CatalogTypeFilter
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCatalogSection
import com.streamnext.app.data.model.WatchHistoryItem
import com.streamnext.app.ui.components.MediaPosterCard
import com.streamnext.app.ui.components.SubscriptionBadge
import com.streamnext.app.ui.components.cineItemEnter
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.PersonalServerHomeShelf
import com.streamnext.app.ui.components.ShimmerPosterRow
import com.streamnext.app.ui.components.parseHexColor
import com.streamnext.app.ui.components.rememberBackdropImageRequest
import com.streamnext.app.ui.components.rememberPosterImageRequest
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.UiState
import com.streamnext.app.ui.viewmodel.sortedByOption
import kotlinx.coroutines.launch

private data class HomeDerivedCatalogData(
    val allItems: List<CatalogMediaItem>,
    val sortedAllItems: List<CatalogMediaItem>,
    val moviesList: List<CatalogMediaItem>,
    val seriesList: List<CatalogMediaItem>,
    val liveList: List<CatalogMediaItem>,
    val moviesPreview: List<CatalogMediaItem>,
    val seriesPreview: List<CatalogMediaItem>,
    val livePreview: List<CatalogMediaItem>,
    val accentBySource: Map<String, Color>,
    val nonEmptySections: List<SourceCatalogSection>,
    val featuredItems: List<CatalogMediaItem>
)

@Composable
fun HomeScreen(
    catalogState: UiState<List<SourceCatalogSection>>,
    allAvailableSections: List<SourceCatalogSection>,
    selectedProviderId: String?,
    onSelectProviderId: (String?) -> Unit,
    bookmarksState: UiState<List<ContentBookmark>>,
    typeFilter: CatalogTypeFilter,
    sortOption: CatalogSortOption,
    onTypeFilterChange: (CatalogTypeFilter) -> Unit,
    onOpenSearchTab: () -> Unit,
    onOpenInternalBrowser: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onOpenMediaDetail: (CatalogMediaItem) -> Unit,
    onPlayMediaDirectly: (CatalogMediaItem) -> Unit,
    onOpenBookmark: (ContentBookmark) -> Unit,
    onQuickBookmarkMedia: (CatalogMediaItem) -> Unit,
    onAddSourceClick: () -> Unit,
    onSeeAllSources: () -> Unit,
    onSeeAllBookmarks: () -> Unit,
    modifier: Modifier = Modifier,
    isRefreshingCatalog: Boolean = false,
    onPrefetchMedia: (CatalogMediaItem) -> Unit = {},
    historyState: UiState<List<WatchHistoryItem>> = UiState.Success(emptyList()),
    onOpenHistoryItem: (WatchHistoryItem) -> Unit = {},
    onSeeAllHistory: () -> Unit = {},
    hostedMedia: List<HostedMediaItem> = emptyList(),
    onPlayHostedMedia: (HostedMediaItem) -> Unit = {},
    onOpenHostedMedia: (HostedMediaItem) -> Unit = {},
    onUploadToPersonalServer: () -> Unit = {},
    onOpenPersonalServerTab: () -> Unit = {},
    onOpenSubscription: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenAbout: () -> Unit = {}
) {
    val sections = (catalogState as? UiState.Success)?.data.orEmpty()
    val derivedCatalog = remember(sections, sortOption) {
        val totalCount = sections.sumOf { it.items.size }
        val rawAll = ArrayList<CatalogMediaItem>(totalCount)
        val nonEmpty = ArrayList<SourceCatalogSection>(sections.size)
        val accents = HashMap<String, Color>(sections.size * 2)
        for (sec in sections) {
            accents[sec.sourceId] = parseHexColor(sec.accentHex)
            if (sec.items.isNotEmpty()) {
                nonEmpty.add(sec)
                rawAll.addAll(sec.items)
            }
        }
        val sortedAll = rawAll.sortedByOption(sortOption)
        val movies = ArrayList<CatalogMediaItem>(sortedAll.size / 2 + 1)
        val series = ArrayList<CatalogMediaItem>(sortedAll.size / 2 + 1)
        val live = ArrayList<CatalogMediaItem>(16)
        val featuredWithPoster = ArrayList<CatalogMediaItem>(5)
        for (item in sortedAll) {
            when (item.mediaType) {
                MediaType.MOVIE -> movies.add(item)
                MediaType.SERIES -> series.add(item)
                MediaType.LIVE -> live.add(item)
            }
            if (featuredWithPoster.size < 5 && item.posterUrl.isNotBlank()) {
                featuredWithPoster.add(item)
            }
        }
        val featured = if (featuredWithPoster.isNotEmpty()) featuredWithPoster else sortedAll.take(5)
        HomeDerivedCatalogData(
            allItems = rawAll,
            sortedAllItems = sortedAll,
            moviesList = movies,
            seriesList = series,
            liveList = live,
            moviesPreview = movies.take(24),
            seriesPreview = series.take(24),
            livePreview = live.take(24),
            accentBySource = accents,
            nonEmptySections = nonEmpty,
            featuredItems = featured
        )
    }
    val allItems = derivedCatalog.allItems
    val sortedAllItems = derivedCatalog.sortedAllItems
    val moviesList = derivedCatalog.moviesList
    val seriesList = derivedCatalog.seriesList
    val liveList = derivedCatalog.liveList
    val accentBySource = derivedCatalog.accentBySource
    // Cartelera de estrenos: año en curso y anterior, sin duplicados por URL.
    val premieresList = remember(allItems) {
        com.streamnext.app.features.PremiereLogic.selectPremieres(allItems, limit = 24)
    }
    val premieresPreview = premieresList.take(12)
    val moviesPreview = derivedCatalog.moviesPreview
    val seriesPreview = derivedCatalog.seriesPreview
    val livePreview = derivedCatalog.livePreview
    // Deportes en vivo (función 10): se derivan de los canales en vivo.
    val sportsPreview = remember(liveList) {
        com.streamnext.app.features.SportsFilter.filterSports(liveList) { item ->
            listOfNotNull(item.category, item.title).joinToString(" ")
        }.take(24)
    }
    val nonEmptySections = derivedCatalog.nonEmptySections
    val featuredItems = derivedCatalog.featuredItems
    val bookmarks = (bookmarksState as? UiState.Success)?.data.orEmpty()
    val historyItems = (historyState as? UiState.Success)?.data.orEmpty()
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    var showTvProviderDialog by remember { mutableStateOf(false) }
    val subscriptionState by com.streamnext.app.features.SubscriptionManager
        .get(LocalContext.current)
        .state
        .collectAsStateWithLifecycle()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gridColumns = when {
            maxWidth >= 960.dp -> 6
            maxWidth >= 600.dp -> 5
            else -> 3
        }
        val fallbackPrimary = MaterialTheme.colorScheme.primary
        val activeItems = remember(typeFilter, moviesList, seriesList, liveList, sortedAllItems) {
            when (typeFilter) {
                CatalogTypeFilter.MOVIES -> moviesList
                CatalogTypeFilter.SERIES -> seriesList
                CatalogTypeFilter.LIVE -> liveList
                CatalogTypeFilter.ALL -> sortedAllItems
            }
        }
        val activeRows = remember(activeItems, gridColumns) {
            activeItems.chunked(gridColumns)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // StreamFlix-style tappable search launcher leading to the dedicated Buscar tab
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.medium)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(onClick = onOpenSearchTab)
                            .testTag("home_search_launcher")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Ir a Buscar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Buscar película, serie o anime...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (!isTv) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            // Fuentes (fuera de la barra inferior estilo
                            // Netflix): un solo botón junto al buscador. El
                            // navegador interno vive en Buscar/Fuentes.
                            IconButton(
                                onClick = onSeeAllSources,
                                modifier = Modifier
                                    .size(52.dp)
                                    .tvFocusRing(shape = MaterialTheme.shapes.medium)
                                    .testTag("home_sources_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Fuentes",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        IconButton(
                            onClick = onRefreshCatalog,
                            modifier = Modifier
                                .size(52.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.medium)
                        ) {
                            if (isRefreshingCatalog && catalogState is UiState.Success) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Actualizar catálogo",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            if (isRefreshingCatalog && catalogState is UiState.Success && allItems.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Sincronizando fuentes nuevas en segundo plano...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (typeFilter == CatalogTypeFilter.ALL && selectedProviderId == null && hostedMedia.isNotEmpty()) {
                item {
                    PersonalServerHomeShelf(
                        hostedMedia = hostedMedia,
                        onPlayHosted = onPlayHostedMedia,
                        onOpenHostedDetail = onOpenHostedMedia,
                        onUploadClick = onUploadToPersonalServer,
                        onOpenServerHub = onOpenPersonalServerTab
                    )
                }
            }

            if (isTv) {
                if (allAvailableSections.isNotEmpty() || sections.isNotEmpty()) {
                    item(key = "home_tv_compact_filters") {
                        val selectedSourceName = allAvailableSections.firstOrNull { it.sourceId == selectedProviderId }?.sourceName
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (allAvailableSections.isNotEmpty()) {
                                FilterChip(
                                    selected = selectedProviderId != null,
                                    onClick = { showTvProviderDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Language,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = if (selectedSourceName != null) "Fuente: $selectedSourceName" else "Fuentes: Todas",
                                            maxLines = 1
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color.White,
                                        selectedLabelColor = Color(0xFF050508)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .testTag("tv_home_source_picker_chip")
                                )
                            }
                            if (sections.isNotEmpty()) {
                                CatalogTypeFilter.entries.forEach { tf ->
                                    if (tf != CatalogTypeFilter.LIVE || liveList.isNotEmpty()) {
                                        val count = when (tf) {
                                            CatalogTypeFilter.ALL -> allItems.size
                                            CatalogTypeFilter.MOVIES -> moviesList.size
                                            CatalogTypeFilter.SERIES -> seriesList.size
                                            CatalogTypeFilter.LIVE -> liveList.size
                                        }
                                        FilterChip(
                                            selected = typeFilter == tf,
                                            onClick = { onTypeFilterChange(tf) },
                                            label = { Text("${tf.label} ($count)") },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                                selectedLabelColor = Color.White
                                            ),
                                            modifier = Modifier
                                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                                .testTag("filter_type_${tf.name.lowercase()}")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Type Filter Row (Movies / Series / Live)
                if (sections.isNotEmpty()) {
                    item(key = "home_type_filters") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CatalogTypeFilter.entries.forEach { tf ->
                                if (tf != CatalogTypeFilter.LIVE || liveList.isNotEmpty()) {
                                    FilterChip(
                                        selected = typeFilter == tf,
                                        onClick = { onTypeFilterChange(tf) },
                                        label = { Text(tf.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                            .testTag("filter_type_${tf.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // StreamFlix-style Hero Featured Carousel
            if (typeFilter == CatalogTypeFilter.ALL) {
                item {
                    HeroSwiperCarousel(
                        // Billboard único estilo Netflix: un solo título en
                        // grande, sin carrusel rotando (menos movimiento
                        // constante = menos saturación y menos consumo).
                        featuredItems = featuredItems.take(1),
                        onPlayOrOpen = onPlayMediaDirectly,
                        onQuickBookmark = onQuickBookmarkMedia,
                        onAddSourceClick = onAddSourceClick,
                        onPrefetchMedia = onPrefetchMedia
                    )
                }
            }

            // Watch History / Continuar viendo row
            if (historyItems.isNotEmpty() && typeFilter == CatalogTypeFilter.ALL) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            title = "Continuar viendo",
                            actionLabel = "Historial",
                            onActionClick = onSeeAllHistory
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val historySlice = historyItems.take(12)
                            itemsIndexed(
                                items = historySlice,
                                key = { idx, h -> "hist_${h.id}_${h.detailUrl}" },
                                contentType = { _, _ -> "history_tile" }
                            ) { idx, entry ->
                                HistoryPosterTile(
                                    modifier = Modifier.cineItemEnter(idx),
                                    entry = entry,
                                    onClick = { onOpenHistoryItem(entry) }
                                )
                            }
                        }
                    }
                }
            }

            // User's Bookmarks / Mi Lista row
            if (bookmarks.isNotEmpty() && typeFilter == CatalogTypeFilter.ALL) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            title = "Mi Lista y Marcadores",
                            actionLabel = "Gestionar",
                            onActionClick = onSeeAllBookmarks
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val bookmarkSlice = bookmarks.take(12)
                            itemsIndexed(
                                items = bookmarkSlice,
                                key = { idx, bm -> "bm_${bm.id}" },
                                contentType = { _, _ -> "bookmark_tile" }
                            ) { idx, bm ->
                                BookmarkPosterTile(
                                    modifier = Modifier.cineItemEnter(idx),
                                    bookmark = bm,
                                    onClick = { onOpenBookmark(bm) }
                                )
                            }
                        }
                    }
                }
            }

            when (catalogState) {
                UiState.Loading -> {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Extrayendo catálogo de tus fuentes...",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                            ShimmerPosterRow()
                        }
                    }
                }

                is UiState.Error -> {
                    item {
                        MinimalEmptyState(
                            title = "Error al extraer el catálogo",
                            subtitle = catalogState.message,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }

                is UiState.Success -> {
                    if (sections.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                MinimalEmptyState(
                                    icon = Icons.Rounded.Language,
                                    title = "Activa proveedores o agrega tu sitio web",
                                    subtitle = "Habilita proveedores predeterminados en la pestaña Fuentes o añade cualquier sitio web externo y Andromeda organizará su catálogo automáticamente."
                                )
                                Button(
                                    onClick = onAddSourceClick,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                                        .testTag("home_empty_add_source_button")
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Agregar sitio web")
                                }
                            }
                        }
                    } else if (typeFilter != CatalogTypeFilter.ALL) {
                        if (activeItems.isEmpty()) {
                            item {
                                MinimalEmptyState(
                                    icon = Icons.Rounded.Movie,
                                    title = "Sin títulos en ${typeFilter.label}",
                                    subtitle = "Las fuentes activas no devolvieron resultados en esta categoría.",
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = activeRows,
                                key = { rowIdx, row -> "grid_${typeFilter.name}_${row.firstOrNull()?.id.orEmpty()}" },
                                contentType = { _, _ -> "grid_row" }
                            ) { _, rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowItems.forEachIndexed { idx, item ->
                                        val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                        MediaPosterCard(
                                            item = item,
                                            accentColor = accent,
                                            onClick = { onOpenMediaDetail(item) },
                                            onQuickPlay = { onPlayMediaDirectly(item) },
                                            fillWidth = true,
                                            modifier = Modifier.weight(1f).cineItemEnter(idx)
                                        )
                                    }
                                    repeat(gridColumns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        if (premieresPreview.isNotEmpty()) {
                            item(key = "home_section_estrenos", contentType = "catalog_row") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "🆕 Cartelera de estrenos (${premieresList.size})",
                                        actionLabel = "Ver todas",
                                        onActionClick = { onTypeFilterChange(CatalogTypeFilter.ALL) }
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        itemsIndexed(
                                            items = premieresPreview,
                                            key = { idx, item -> "est_${item.sourceId}_${item.id}_${item.detailUrl}" },
                                            contentType = { _, _ -> "poster_card" }
                                        ) { idx, item ->
                                            val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                            MediaPosterCard(
                                                modifier = Modifier.cineItemEnter(idx),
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

                        if (moviesPreview.isNotEmpty()) {
                            item(key = "home_section_movies", contentType = "catalog_row") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Películas (${moviesList.size})",
                                        actionLabel = "Ver todas",
                                        onActionClick = { onTypeFilterChange(CatalogTypeFilter.MOVIES) }
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        itemsIndexed(
                                            items = moviesPreview,
                                            key = { idx, item -> "mov_${item.sourceId}_${item.id}_${item.detailUrl}" },
                                            contentType = { _, _ -> "poster_card" }
                                        ) { idx, item ->
                                            val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                            MediaPosterCard(
                                                modifier = Modifier.cineItemEnter(idx),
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

                        if (seriesPreview.isNotEmpty()) {
                            item(key = "home_section_series", contentType = "catalog_row") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Series (${seriesList.size})",
                                        actionLabel = "Ver todas",
                                        onActionClick = { onTypeFilterChange(CatalogTypeFilter.SERIES) }
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        itemsIndexed(
                                            items = seriesPreview,
                                            key = { idx, item -> "ser_${item.sourceId}_${item.id}_${item.detailUrl}" },
                                            contentType = { _, _ -> "poster_card" }
                                        ) { idx, item ->
                                            val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                            MediaPosterCard(
                                                modifier = Modifier.cineItemEnter(idx),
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

                        // Planes y suscripción (prueba de monetización).
                        item(key = "home_section_subscription", contentType = "plan_card") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SubscriptionBadge(
                                    subscription = subscriptionState,
                                    onClick = onOpenSubscription
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                        .copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onOpenProfiles() }
                                        .testTag("home_profiles_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 6.dp
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Perfiles",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                        .copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onOpenAbout() }
                                        .testTag("home_about_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 6.dp
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Soporte",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                        if (livePreview.isNotEmpty()) {
                            item(key = "home_section_live", contentType = "catalog_row") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Canales en vivo (${liveList.size})",
                                        actionLabel = "Ver todos",
                                        onActionClick = { onTypeFilterChange(CatalogTypeFilter.LIVE) }
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        itemsIndexed(
                                            items = livePreview,
                                            key = { idx, item -> "live_${item.sourceId}_${item.id}_${item.detailUrl}" },
                                            contentType = { _, _ -> "poster_card" }
                                        ) { idx, item ->
                                            val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                            MediaPosterCard(
                                                modifier = Modifier.cineItemEnter(idx),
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

                        // Deportes en vivo (función 10): propia fila cuando hay
                        // canales deportivos, para que no se pierdan entre todos.
                        if (sportsPreview.isNotEmpty()) {
                            item(key = "home_section_sports", contentType = "catalog_row") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Deportes en vivo (${sportsPreview.size})",
                                        actionLabel = "Ver todos",
                                        onActionClick = { onTypeFilterChange(CatalogTypeFilter.LIVE) }
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        itemsIndexed(
                                            items = sportsPreview,
                                            key = { idx, item -> "sports_${item.sourceId}_${item.id}_${item.detailUrl}" },
                                            contentType = { _, _ -> "poster_card" }
                                        ) { idx, item ->
                                            val accent = accentBySource[item.sourceId] ?: fallbackPrimary
                                            MediaPosterCard(
                                                modifier = Modifier.cineItemEnter(idx),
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

                        if (allItems.isEmpty()) {
                            item {
                                MinimalEmptyState(
                                    icon = Icons.Rounded.Movie,
                                    title = "No se extrajeron títulos",
                                    subtitle = "Verifica la URL o ajusta los selectores CSS desde Fuentes.",
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showTvProviderDialog) {
            TvHomeSourcePickerDialog(
                sections = allAvailableSections,
                selectedProviderId = selectedProviderId,
                onSelectProviderId = onSelectProviderId,
                onDismiss = { showTvProviderDialog = false }
            )
        }
    }
}

@Composable
private fun HeroSwiperCarousel(
    featuredItems: List<CatalogMediaItem>,
    onPlayOrOpen: (CatalogMediaItem) -> Unit,
    onQuickBookmark: (CatalogMediaItem) -> Unit,
    onAddSourceClick: () -> Unit,
    onPrefetchMedia: (CatalogMediaItem) -> Unit = {}
) {
    if (featuredItems.isEmpty()) {
        HeroSlideCard(
            featured = null,
            onPlayOrOpen = onPlayOrOpen,
            onQuickBookmark = onQuickBookmark,
            onAddSourceClick = onAddSourceClick,
            pagerCount = 0,
            currentPage = 0,
            onPrevPage = null,
            onNextPage = null
        )
        return
    }

    val pagerState = rememberPagerState(pageCount = { featuredItems.size })
    val scope = rememberCoroutineScope()
    val allowPrefetch = com.streamnext.app.core.LocalUiPerformanceState.current?.networkPolicy?.allowBackgroundPrefetch ?: false
    val activeHeroItem = featuredItems.getOrNull(pagerState.currentPage)
    LaunchedEffect(activeHeroItem?.detailUrl, allowPrefetch) {
        if (allowPrefetch && activeHeroItem != null) {
            onPrefetchMedia(activeHeroItem)
        }
    }
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxWidth()
    ) { page ->
        val item = featuredItems[page]
        HeroSlideCard(
            featured = item,
            onPlayOrOpen = onPlayOrOpen,
            onQuickBookmark = onQuickBookmark,
            onAddSourceClick = onAddSourceClick,
            pagerCount = featuredItems.size,
            currentPage = pagerState.currentPage,
            onPrevPage = if (featuredItems.size > 1) {
                {
                    val prev = if (pagerState.currentPage <= 0) featuredItems.lastIndex else pagerState.currentPage - 1
                    scope.launch { pagerState.scrollToPage(prev) }
                }
            } else null,
            onNextPage = if (featuredItems.size > 1) {
                {
                    val next = if (pagerState.currentPage >= featuredItems.lastIndex) 0 else pagerState.currentPage + 1
                    scope.launch { pagerState.scrollToPage(next) }
                }
            } else null
        )
    }
}

@Composable
private fun HeroSlideCard(
    featured: CatalogMediaItem?,
    onPlayOrOpen: (CatalogMediaItem) -> Unit,
    onQuickBookmark: (CatalogMediaItem) -> Unit,
    onAddSourceClick: () -> Unit,
    pagerCount: Int,
    currentPage: Int,
    onPrevPage: (() -> Unit)? = null,
    onNextPage: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
        ) {
            if (featured != null && featured.posterUrl.isNotBlank()) {
                AsyncImage(
                    model = rememberBackdropImageRequest(featured.posterUrl),
                    contentDescription = featured.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_cinema),
                    contentDescription = "Galaxia Andrómeda · Banner de Andromeda",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            val sharedPerf = com.streamnext.app.core.LocalUiPerformanceState.current
            val reduceVisualEffects = if (sharedPerf != null) {
                sharedPerf.reducedGraphics
            } else {
                val context = LocalContext.current
                val perfMode by AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
                remember(context, perfMode) {
                    DevicePerformanceProfile.fromContext(context).reduceVisualEffects
                }
            }
            if (reduceVisualEffects) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x9E050508))
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x33050508),
                                    Color(0xB8050508),
                                    Color(0xFA050508)
                                )
                            )
                        )
                )
            }

            if (pagerCount > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                ) {
                    if (onPrevPage != null) {
                        IconButton(
                            onClick = onPrevPage,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = "Destacado anterior",
                                tint = Color.White
                            )
                        }
                    }
                    repeat(pagerCount) { idx ->
                        val dotWidth = if (idx == currentPage) 20.dp else 6.dp
                        Box(
                            modifier = Modifier
                                .width(dotWidth)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (idx == currentPage) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.45f)
                                )
                        )
                    }
                    if (onNextPage != null) {
                        IconButton(
                            onClick = onNextPage,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Siguiente destacado",
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.Bottom
            ) {
                val badge = featured?.let {
                    listOfNotNull(
                        it.sourceName.uppercase(),
                        it.mediaType.displayLabel.uppercase(),
                        it.year.takeIf { y -> y.isNotBlank() }
                    ).joinToString(" · ")
                } ?: "STREAMING MULTIFUENTE"
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = featured?.title ?: "Películas, series y sitios externos",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (featured != null && featured.synopsis.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = featured.synopsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (featured != null) {
                        Button(
                            onClick = { onPlayOrOpen(featured) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF050508)
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small, focusColor = MaterialTheme.colorScheme.primary)
                                .testTag("hero_play_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Reproducir",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        OutlinedButton(
                            onClick = { onQuickBookmark(featured) },
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(0x880B0912),
                                contentColor = Color.White
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BookmarkAdd,
                                contentDescription = "Guardar en Mi Lista",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Mi Lista")
                        }
                    }

                    // Solo en estado vacío: con contenido, el + duplicaba el
                    // botón de agregar sitio de la fila superior.
                    if (featured == null) {
                    OutlinedButton(
                        onClick = onAddSourceClick,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0x880B0912),
                            contentColor = Color.White
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .testTag("home_add_source_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Agregar sitio web",
                            modifier = Modifier.size(18.dp)
                        )
                        if (featured == null) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Agregar sitio")
                        }
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkPosterTile(
    bookmark: ContentBookmark,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isTv && isFocused) 3.dp else 1.dp,
            color = if (isTv && isFocused) Color.White else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .width(128.dp)
            .onFocusChanged { isFocused = it.hasFocus }
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (bookmark.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberPosterImageRequest(bookmark.posterUrl),
                        contentDescription = bookmark.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                val reducedGraphics = com.streamnext.app.core.LocalUiPerformanceState.current?.reducedGraphics ?: true
                if (reducedGraphics) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(34.dp)
                            .background(Color.Black.copy(alpha = 0.56f))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                                )
                            )
                    )
                }
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(5.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = bookmark.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = bookmark.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun HistoryPosterTile(
    entry: WatchHistoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sharedPerf = com.streamnext.app.core.LocalUiPerformanceState.current
    val isTv = sharedPerf?.isTv == true
    val reduceVisualEffects = sharedPerf?.reducedGraphics ?: true
    var isFocused by remember(isTv) { mutableStateOf(false) }
    val hasProgress = entry.positionMs > 1_000L && entry.durationMs > 0L
    val progress = if (hasProgress) {
        (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isTv && isFocused) 2.5.dp else 1.dp,
            color = if (isTv && isFocused) Color.White else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .width(136.dp)
            .then(if (isTv) Modifier.onFocusChanged { isFocused = it.hasFocus } else Modifier)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("home_history_tile_${entry.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (entry.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberPosterImageRequest(entry.posterUrl),
                        contentDescription = entry.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                if (reduceVisualEffects) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.32f))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                                )
                            )
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Continuar ${entry.title}",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (hasProgress) {
                    LinearProgressIndicator(
                        progress = { progress },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.25f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter)
                    )
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val progressLabel = buildString {
                    if (entry.episodeLabel.isNotBlank()) {
                        append(entry.episodeLabel)
                    } else if (entry.mediaType == MediaType.SERIES.wireValue) {
                        append("T1 · Ep 1")
                    }
                    if (entry.positionMs > 1_000L) {
                        if (isNotEmpty()) append(" · ")
                        append("Min ")
                        append(formatHistoryDuration(entry.positionMs))
                    } else if (isEmpty() && entry.sourceName.isNotBlank()) {
                        append(entry.sourceName)
                    }
                }
                if (progressLabel.isNotBlank()) {
                    Text(
                        text = progressLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.positionMs > 1_000L || entry.episodeLabel.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    actionLabel: String,
    onActionClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onActionClick,
            modifier = Modifier
                .height(48.dp)
                .tvFocusRing(shape = MaterialTheme.shapes.small)
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun TvHomeSourcePickerDialog(
    sections: List<SourceCatalogSection>,
    selectedProviderId: String?,
    onSelectProviderId: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Elegir fuente") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .width(360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedProviderId == null,
                    onClick = {
                        onSelectProviderId(null)
                        onDismiss()
                    },
                    label = { Text("Todas las fuentes") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                )
                sections.take(16).forEach { sec ->
                    val isSelected = selectedProviderId == sec.sourceId
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            onSelectProviderId(sec.sourceId)
                            onDismiss()
                        },
                        label = { Text("${sec.sourceName} (${sec.items.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.tvFocusRing(shape = MaterialTheme.shapes.small)
            ) {
                Text("Cerrar")
            }
        }
    )
}
