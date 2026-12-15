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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.model.BookmarkCategory
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.ui.components.BookmarkCard
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.UiState

private enum class BookmarkStatusFilter(val label: String) {
    ALL("Todos"),
    PENDING("Pendientes"),
    FAVORITES("Favoritos"),
    WATCHED("Vistos")
}

@Composable
fun BookmarksScreen(
    bookmarksState: UiState<List<ContentBookmark>>,
    onOpenBookmark: (ContentBookmark) -> Unit,
    onAddBookmarkClick: () -> Unit,
    onEditBookmarkClick: (ContentBookmark) -> Unit,
    onToggleFavorite: (ContentBookmark) -> Unit,
    onToggleWatched: (ContentBookmark) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var statusFilter by remember { mutableStateOf(BookmarkStatusFilter.ALL) }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val bookmarks = (bookmarksState as? UiState.Success)?.data.orEmpty()
    val filtered = remember(bookmarks, statusFilter, categoryFilter, searchQuery) {
        bookmarks.filter { bm ->
            val matchesStatus = when (statusFilter) {
                BookmarkStatusFilter.ALL -> true
                BookmarkStatusFilter.PENDING -> !bm.isWatched
                BookmarkStatusFilter.FAVORITES -> bm.isFavorite
                BookmarkStatusFilter.WATCHED -> bm.isWatched
            }
            val matchesCategory = categoryFilter == null || bm.category == categoryFilter
            val matchesQuery = searchQuery.isBlank() ||
                bm.title.contains(searchQuery, ignoreCase = true) ||
                bm.sourceName.contains(searchQuery, ignoreCase = true) ||
                bm.notes.contains(searchQuery, ignoreCase = true)
            matchesStatus && matchesCategory && matchesQuery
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
                    text = "Marcadores",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Series y películas guardadas listas para reproducir",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onAddBookmarkClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                ),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .height(48.dp)
                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                    .testTag("bookmarks_add_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Nuevo")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text("Buscar película, serie o nota...") },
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
            BookmarkStatusFilter.entries.forEach { st ->
                FilterChip(
                    selected = statusFilter == st,
                    onClick = { statusFilter = st },
                    label = { Text(st.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = categoryFilter == null,
                onClick = { categoryFilter = null },
                label = { Text("Todas las listas") }
            )
            BookmarkCategory.entries.forEach { cat ->
                FilterChip(
                    selected = categoryFilter == cat.label,
                    onClick = {
                        categoryFilter = if (categoryFilter == cat.label) null else cat.label
                    },
                    label = { Text(cat.label) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when (bookmarksState) {
            UiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            is UiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    MinimalEmptyState(
                        icon = Icons.Rounded.BookmarkBorder,
                        title = "Error al cargar marcadores",
                        subtitle = bookmarksState.message
                    )
                }
            }
            is UiState.Success -> {
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        MinimalEmptyState(
                            icon = Icons.Rounded.BookmarkBorder,
                            title = if (bookmarks.isEmpty()) "Sin marcadores guardados" else "Sin resultados",
                            subtitle = if (bookmarks.isEmpty()) {
                                "Guarda películas o series desde el catálogo extraído o añade un enlace directo con Nuevo."
                            } else {
                                "Prueba cambiando el filtro o los términos de búsqueda."
                            }
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(filtered, key = { idx, it -> "bm_${it.id}" }) { _, bookmark ->
                            BookmarkCard(
                                bookmark = bookmark,
                                onOpen = { onOpenBookmark(bookmark) },
                                onToggleFavorite = { onToggleFavorite(bookmark) },
                                onToggleWatched = { onToggleWatched(bookmark) },
                                onEdit = { onEditBookmarkClick(bookmark) },
                                onDelete = { onDeleteBookmark(bookmark.id) }
                            )
                        }
                        item { Spacer(modifier = Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}
