package com.streamnext.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tv
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.WatchHistoryItem
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.extractDomainLabel
import com.streamnext.app.ui.components.rememberPosterImageRequest
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.viewmodel.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryTypeFilter(val label: String) {
    ALL("Todo"),
    SERIES("Series"),
    MOVIES("Películas"),
    WEB("Web")
}

private fun WatchHistoryItem.isWebOnlyHistory(): Boolean {
    return sourceName.equals("Buscador Web", ignoreCase = true) ||
        mediaType == MediaType.LIVE.wireValue
}

@Composable
fun HistoryScreen(
    historyState: UiState<List<WatchHistoryItem>>,
    isGoogleAccount: Boolean,
    onOpenHistoryItem: (WatchHistoryItem) -> Unit,
    onDeleteHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSwitchToGoogleSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    var typeFilter by remember { mutableStateOf(HistoryTypeFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }

    val allEntries = (historyState as? UiState.Success)?.data.orEmpty()
    val totalSeriesCount = remember(allEntries) {
        allEntries.count { it.mediaType == MediaType.SERIES.wireValue }
    }
    val totalMoviesCount = remember(allEntries) {
        allEntries.count { it.mediaType == MediaType.MOVIE.wireValue && !it.isWebOnlyHistory() }
    }

    val filtered = remember(allEntries, typeFilter, searchQuery) {
        allEntries.filter { entry ->
            val matchesType = when (typeFilter) {
                HistoryTypeFilter.ALL -> true
                HistoryTypeFilter.MOVIES -> entry.mediaType == MediaType.MOVIE.wireValue && !entry.isWebOnlyHistory()
                HistoryTypeFilter.SERIES -> entry.mediaType == MediaType.SERIES.wireValue
                HistoryTypeFilter.WEB -> entry.isWebOnlyHistory()
            }
            val matchesQuery = searchQuery.isBlank() ||
                entry.title.contains(searchQuery, ignoreCase = true) ||
                entry.episodeLabel.contains(searchQuery, ignoreCase = true) ||
                entry.sourceName.contains(searchQuery, ignoreCase = true)
            matchesType && matchesQuery
        }
    }

    val seriesEntries = remember(filtered) {
        filtered.filter { it.mediaType == MediaType.SERIES.wireValue }
    }
    val movieEntries = remember(filtered) {
        filtered.filter { it.mediaType == MediaType.MOVIE.wireValue && !it.isWebOnlyHistory() }
    }
    val otherEntries = remember(filtered) {
        filtered.filter { it.mediaType != MediaType.SERIES.wireValue && (it.mediaType != MediaType.MOVIE.wireValue || it.isWebOnlyHistory()) }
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
                    text = "Historial",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isGoogleAccount) Icons.Rounded.CloudDone else Icons.Rounded.PhoneAndroid,
                        contentDescription = null,
                        tint = if (isGoogleAccount) Color(0xFF10B981) else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (isGoogleAccount) {
                            "Sincronizado con tu cuenta de Google"
                        } else {
                            "Guardado localmente (sesión sin Google)"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (allEntries.isNotEmpty()) {
                OutlinedButton(
                    onClick = { showClearConfirm = true },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("history_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Limpiar", color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }

        if (!isGoogleAccount) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Respalda tu historial en la nube",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Inicia sesión con Google para conservar tu historial en cualquier dispositivo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onSwitchToGoogleSignIn,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = RoundedCornerShape(10.dp))
                            .testTag("history_connect_google_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Google")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text("Buscar por serie, película o episodio...") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("history_search_input")
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HistoryTypeFilter.entries.forEach { tf ->
                val chipLabel = when (tf) {
                    HistoryTypeFilter.SERIES -> if (totalSeriesCount > 0) "Series ($totalSeriesCount)" else tf.label
                    HistoryTypeFilter.MOVIES -> if (totalMoviesCount > 0) "Películas ($totalMoviesCount)" else tf.label
                    else -> tf.label
                }
                FilterChip(
                    selected = typeFilter == tf,
                    onClick = { typeFilter = tf },
                    label = { Text(chipLabel) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = if (tf == HistoryTypeFilter.SERIES) {
                            Color(0xFF8B5CF6)
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        selectedLabelColor = Color.White
                    ),
                    modifier = Modifier.testTag("history_filter_${tf.name.lowercase()}")
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        when (historyState) {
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
                        icon = Icons.Rounded.History,
                        title = "Error al cargar el historial",
                        subtitle = historyState.message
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
                            icon = Icons.Rounded.History,
                            title = if (allEntries.isEmpty()) "Tu historial está vacío" else "Sin coincidencias",
                            subtitle = if (allEntries.isEmpty()) {
                                "Cada película y serie que reproduzcas guardará automáticamente tu episodio y minuto exacto para retomarlo."
                            } else {
                                "Prueba con otro filtro o término de búsqueda."
                            }
                        )
                    }
                } else {
                    val latestSeriesTs = seriesEntries.maxOfOrNull { it.watchedAtMillis } ?: 0L
                    val latestMovieTs = movieEntries.maxOfOrNull { it.watchedAtMillis } ?: 0L
                    val showSeriesFirst = latestSeriesTs >= latestMovieTs

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (typeFilter == HistoryTypeFilter.ALL) {
                            val orderedSections = if (showSeriesFirst) {
                                listOf("series", "movies")
                            } else {
                                listOf("movies", "series")
                            }
                            orderedSections.forEach { sectionKey ->
                                if (sectionKey == "series" && seriesEntries.isNotEmpty()) {
                                    item(key = "section_header_series") {
                                        HistoryApartadoHeader(
                                            title = "Series · Episodio y minuto (${seriesEntries.size})",
                                            icon = Icons.Rounded.Tv,
                                            accentColor = Color(0xFF8B5CF6),
                                            testTag = "history_section_series"
                                        )
                                    }
                                    itemsIndexed(seriesEntries, key = { idx, it -> "ser_${it.id}" }) { _, entry ->
                                        HistoryItemCard(
                                            entry = entry,
                                            onOpen = { onOpenHistoryItem(entry) },
                                            onDelete = { onDeleteHistoryItem(entry.id) }
                                        )
                                    }
                                } else if (sectionKey == "movies" && movieEntries.isNotEmpty()) {
                                    item(key = "section_header_movies") {
                                        HistoryApartadoHeader(
                                            title = "Películas · Minuto guardado (${movieEntries.size})",
                                            icon = Icons.Rounded.Movie,
                                            accentColor = MaterialTheme.colorScheme.primary,
                                            testTag = "history_section_movies"
                                        )
                                    }
                                    itemsIndexed(movieEntries, key = { idx, it -> "mov_${it.id}" }) { _, entry ->
                                        HistoryItemCard(
                                            entry = entry,
                                            onOpen = { onOpenHistoryItem(entry) },
                                            onDelete = { onDeleteHistoryItem(entry.id) }
                                        )
                                    }
                                }
                            }

                            if (otherEntries.isNotEmpty()) {
                                item(key = "section_header_other") {
                                    HistoryApartadoHeader(
                                        title = "Web y otros (${otherEntries.size})",
                                        icon = Icons.Rounded.History,
                                        accentColor = Color(0xFF0EA5E9),
                                        testTag = "history_section_other"
                                    )
                                }
                                itemsIndexed(otherEntries, key = { idx, it -> "oth_${it.id}" }) { _, entry ->
                                    HistoryItemCard(
                                        entry = entry,
                                        onOpen = { onOpenHistoryItem(entry) },
                                        onDelete = { onDeleteHistoryItem(entry.id) }
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(filtered, key = { idx, it -> "hist_all_${it.id}" }) { _, entry ->
                                HistoryItemCard(
                                    entry = entry,
                                    onOpen = { onOpenHistoryItem(entry) },
                                    onDelete = { onDeleteHistoryItem(entry.id) }
                                )
                            }
                        }
                        item { Spacer(modifier = Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Limpiar historial") },
            text = {
                Text("¿Seguro que quieres borrar todo tu historial de reproducción? Esta acción no afecta tus marcadores guardados.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearHistory()
                    }
                ) {
                    Text("Borrar todo", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun HistoryApartadoHeader(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag(testTag)
    ) {
        Surface(
            color = accentColor.copy(alpha = 0.16f),
            shape = RoundedCornerShape(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier
                    .padding(6.dp)
                    .size(16.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun HistoryItemCard(
    entry: WatchHistoryItem,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val isSeries = entry.mediaType == MediaType.SERIES.wireValue
    val hasProgress = entry.positionMs > 1_000L && entry.durationMs > 0L
    val progressFraction = if (hasProgress) {
        (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val progressPct = (progressFraction * 100f).toInt().coerceIn(0, 100)
    val accent = if (isSeries) Color(0xFF8B5CF6) else MaterialTheme.colorScheme.primary

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = if (isFocused) Color.White else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { isFocused = it.hasFocus }
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen)
            .testTag("history_card_${entry.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(68.dp)
                    .aspectRatio(2f / 3f)
                    .clip(MaterialTheme.shapes.small)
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
                        tint = accent,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Prominent Episode & Exact Minute progress badges
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    if (isSeries || entry.episodeLabel.isNotBlank()) {
                        Surface(
                            color = Color(0xFF8B5CF6).copy(alpha = 0.2f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Color(0xFF8B5CF6).copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "Episodio: ${entry.episodeLabel.ifBlank { "T1 · Ep 1" }}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFC4B5FD),
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }

                    val minuteText = if (entry.positionMs > 1_000L) {
                        if (entry.durationMs > 0L) {
                            "Min ${formatHistoryDuration(entry.positionMs)} / ${formatHistoryDuration(entry.durationMs)} ($progressPct%)"
                        } else {
                            "Min ${formatHistoryDuration(entry.positionMs)}"
                        }
                    } else {
                        "Min 00:00 (Inicio)"
                    }
                    Surface(
                        color = accent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = minuteText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(5.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = MediaType.fromWire(entry.mediaType).displayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = entry.sourceName.ifBlank { extractDomainLabel(entry.detailUrl) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }

                val metaLine = buildString {
                    if (entry.watchedAtMillis > 0L) {
                        append(formatHistoryTimestamp(entry.watchedAtMillis))
                    }
                    if (entry.durationMs > entry.positionMs && entry.positionMs > 1_000L) {
                        val remainingMin = ((entry.durationMs - entry.positionMs) / 60_000L).coerceAtLeast(1L)
                        if (isNotEmpty()) append(" · ")
                        append("Quedan $remainingMin min")
                    }
                }
                if (metaLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (hasProgress) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        color = accent,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(48.dp)
                    .tvFocusRing(shape = CircleShape)
                    .testTag("history_delete_${entry.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Eliminar del historial",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                )
            }
        }
    }
}

internal fun formatHistoryDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatHistoryTimestamp(epochMs: Long): String {
    return runCatching {
        SimpleDateFormat("dd MMM, HH:mm", Locale("es", "ES")).format(Date(epochMs))
    }.getOrDefault("")
}
