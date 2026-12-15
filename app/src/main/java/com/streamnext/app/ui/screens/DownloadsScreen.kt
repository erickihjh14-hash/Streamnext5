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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.streamnext.app.data.downloads.OfflineDownloadCoordinator
import com.streamnext.app.data.model.OfflineDownloadStatus
import com.streamnext.app.data.room.OfflineDownloadEntity
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.rememberPosterImageRequest
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent

private enum class DownloadsFilter(val label: String, val tagSuffix: String) {
    ALL("Todo", "all"),
    ACTIVE("En cola / Activas", "active"),
    COMPLETED("Listas offline", "completed")
}

@Composable
fun DownloadsScreen(
    downloads: List<OfflineDownloadEntity>,
    wifiOnlyEnabled: Boolean,
    cacheSizeBytes: Long,
    onToggleWifiOnly: (Boolean) -> Unit,
    onPlayOffline: (OfflineDownloadEntity) -> Unit,
    onPauseDownload: (String) -> Unit,
    onResumeDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onDeleteDownload: (String) -> Unit,
    onClearFailed: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf(DownloadsFilter.ALL) }
    val expandedSeriesMap = remember { mutableStateMapOf<String, Boolean>() }

    val activeQueue = remember(downloads) {
        downloads.filter { it.statusEnum() != OfflineDownloadStatus.COMPLETED }
    }
    val completedItems = remember(downloads) {
        downloads.filter { it.statusEnum() == OfflineDownloadStatus.COMPLETED }
    }
    val hasFailed = remember(downloads) {
        downloads.any { it.statusEnum() == OfflineDownloadStatus.FAILED }
    }

    val completedMovies = remember(completedItems) {
        completedItems.filter { it.seriesTitle.isBlank() }
    }
    val completedSeriesGrouped = remember(completedItems) {
        completedItems
            .filter { it.seriesTitle.isNotBlank() }
            .groupBy { it.seriesTitle }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }

    val showActiveSection = selectedFilter == DownloadsFilter.ALL || selectedFilter == DownloadsFilter.ACTIVE
    val showCompletedSection = selectedFilter == DownloadsFilter.ALL || selectedFilter == DownloadsFilter.COMPLETED

    val visibleIsEmpty = when (selectedFilter) {
        DownloadsFilter.ALL -> downloads.isEmpty()
        DownloadsFilter.ACTIVE -> activeQueue.isEmpty()
        DownloadsFilter.COMPLETED -> completedItems.isEmpty()
    }

    val totalBytesShown = remember(cacheSizeBytes, downloads) {
        val dbSum = downloads.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
        maxOf(cacheSizeBytes, dbSum)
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
                    text = "Descargas",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = buildString {
                        append("${completedItems.size} listas offline")
                        if (activeQueue.isNotEmpty()) {
                            append(" · ${activeQueue.size} en cola")
                        }
                        append(" · ${OfflineDownloadCoordinator.formatBytesCompact(totalBytesShown)}")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (hasFailed) {
                OutlinedButton(
                    onClick = onClearFailed,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("downloads_clear_failed_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Limpiar errores", color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = if (wifiOnlyEnabled) EmeraldAccent else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Solo descargar con Wi-Fi",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (wifiOnlyEnabled) {
                            "Ahorra datos móviles automáticamente"
                        } else {
                            "Descargando en Wi-Fi y datos móviles"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wifiOnlyEnabled,
                    onCheckedChange = onToggleWifiOnly,
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.testTag("downloads_wifi_only_switch")
                )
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
            DownloadsFilter.entries.forEach { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = {
                        val count = when (filter) {
                            DownloadsFilter.ALL -> downloads.size
                            DownloadsFilter.ACTIVE -> activeQueue.size
                            DownloadsFilter.COMPLETED -> completedItems.size
                        }
                        Text(if (count > 0) "${filter.label} ($count)" else filter.label)
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    ),
                    modifier = Modifier.testTag("downloads_filter_${filter.tagSuffix}")
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (visibleIsEmpty) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                MinimalEmptyState(
                    icon = Icons.Rounded.Download,
                    title = when (selectedFilter) {
                        DownloadsFilter.ALL -> "Sin descargas guardadas"
                        DownloadsFilter.ACTIVE -> "No hay descargas activas"
                        DownloadsFilter.COMPLETED -> "Aún no tienes descargas completadas"
                    },
                    subtitle = "Abre cualquier película o episodio y toca Descargar para elegir calidad y verlo 100% sin conexión."
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("downloads_lazy_column"),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showActiveSection && activeQueue.isNotEmpty()) {
                    item(key = "header_active_queue") {
                        Text(
                            text = "Cola y progreso (${activeQueue.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .padding(vertical = 4.dp)
                                .testTag("downloads_active_header")
                        )
                    }
                    itemsIndexed(activeQueue, key = { idx, item -> "dl_act_${item.downloadId}" }) { _, entity ->
                        ActiveDownloadCard(
                            entity = entity,
                            onPause = { onPauseDownload(entity.downloadId) },
                            onResume = { onResumeDownload(entity.downloadId) },
                            onRetry = { onRetryDownload(entity.downloadId) },
                            onDelete = { onDeleteDownload(entity.downloadId) }
                        )
                    }
                }

                if (showCompletedSection && (completedMovies.isNotEmpty() || completedSeriesGrouped.isNotEmpty())) {
                    item(key = "header_completed_offline") {
                        Text(
                            text = "Disponibles sin conexión (${completedItems.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .padding(top = 6.dp, bottom = 4.dp)
                                .testTag("downloads_completed_header")
                        )
                    }

                    itemsIndexed(completedMovies, key = { idx, item -> "dl_mov_${item.downloadId}" }) { _, entity ->
                        CompletedMovieCard(
                            entity = entity,
                            onPlay = { onPlayOffline(entity) },
                            onDelete = { onDeleteDownload(entity.downloadId) }
                        )
                    }

                    completedSeriesGrouped.forEach { (seriesTitle, rawEpisodes) ->
                        val sortedEpisodes = rawEpisodes.sortedWith(
                            compareBy<OfflineDownloadEntity> { it.seasonNumber }
                                .thenBy { it.episodeNumber }
                        )
                        val isExpanded = expandedSeriesMap[seriesTitle] ?: (completedSeriesGrouped.size == 1)
                        val totalSeriesBytes = sortedEpisodes.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
                        item(key = "dl_series_group_$seriesTitle") {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("downloads_series_group_${seriesTitle.hashCode()}")
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedSeriesMap[seriesTitle] = !isExpanded }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(56.dp)
                                                .aspectRatio(2f / 3f)
                                                .clip(MaterialTheme.shapes.small)
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val poster = sortedEpisodes.firstOrNull { it.posterUrl.isNotBlank() }?.posterUrl.orEmpty()
                                            if (poster.isNotBlank()) {
                                                AsyncImage(
                                                    model = rememberPosterImageRequest(poster),
                                                    contentDescription = seriesTitle,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Rounded.Folder,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = seriesTitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "${sortedEpisodes.size} episodios offline · ${OfflineDownloadCoordinator.formatBytesCompact(totalSeriesBytes)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = EmeraldAccent
                                            )
                                        }
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = if (isExpanded) "Contraer serie" else "Expandir serie",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (isExpanded) {
                                        sortedEpisodes.forEach { epEntity ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { onPlayOffline(epEntity) }
                                                    .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(CircleShape)
                                                        .background(EmeraldAccent.copy(alpha = 0.16f))
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.PlayArrow,
                                                        contentDescription = "Reproducir sin conexión",
                                                        tint = EmeraldAccent
                                                    )
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = epEntity.title,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${epEntity.qualityLabel} · ${OfflineDownloadCoordinator.formatBytesCompact(epEntity.bytesDownloaded)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onDeleteDownload(epEntity.downloadId) },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .tvFocusRing(shape = CircleShape)
                                                        .testTag("download_delete_${epEntity.downloadId}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.DeleteOutline,
                                                        contentDescription = "Eliminar episodio descargado",
                                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun ActiveDownloadCard(
    entity: OfflineDownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val status = entity.statusEnum()
    val statusColor = when (status) {
        OfflineDownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        OfflineDownloadStatus.WAITING_WIFI, OfflineDownloadStatus.PAUSED -> AmberAccent
        OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pct = entity.progressPercent.coerceIn(0f, 100f)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_active_card_${entity.downloadId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .aspectRatio(2f / 3f)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (entity.posterUrl.isNotBlank()) {
                        AsyncImage(
                            model = rememberPosterImageRequest(entity.posterUrl),
                            contentDescription = entity.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (status == OfflineDownloadStatus.FAILED) Icons.Rounded.ErrorOutline else Icons.Rounded.Download,
                            contentDescription = null,
                            tint = statusColor
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    if (entity.seriesTitle.isNotBlank()) {
                        Text(
                            text = entity.seriesTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = entity.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = statusColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = status.displayLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = buildString {
                                append(entity.qualityLabel)
                                if (entity.bytesDownloaded > 0L) {
                                    append(" · ")
                                    append(OfflineDownloadCoordinator.formatBytesCompact(entity.bytesDownloaded))
                                }
                                if (entity.contentLengthBytes > 0L) {
                                    append(" / ")
                                    append(OfflineDownloadCoordinator.formatBytesCompact(entity.contentLengthBytes))
                                }
                                if (pct > 0f) {
                                    append(" (${pct.toInt()}%)")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                when (status) {
                    OfflineDownloadStatus.DOWNLOADING,
                    OfflineDownloadStatus.QUEUED -> {
                        IconButton(
                            onClick = onPause,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("download_pause_${entity.downloadId}")
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pausar descarga")
                        }
                    }
                    OfflineDownloadStatus.PAUSED,
                    OfflineDownloadStatus.WAITING_WIFI -> {
                        IconButton(
                            onClick = onResume,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("download_resume_${entity.downloadId}")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Reanudar descarga", tint = EmeraldAccent)
                        }
                    }
                    OfflineDownloadStatus.FAILED -> {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("download_retry_${entity.downloadId}")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reintentar descarga", tint = AmberAccent)
                        }
                    }
                    OfflineDownloadStatus.COMPLETED -> Unit
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("download_delete_${entity.downloadId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Cancelar y eliminar descarga",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                    )
                }
            }

            if (status == OfflineDownloadStatus.DOWNLOADING || status == OfflineDownloadStatus.QUEUED || pct > 0f) {
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    color = statusColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }

            if (status == OfflineDownloadStatus.FAILED && entity.errorMessage.isNotBlank()) {
                Text(
                    text = entity.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CompletedMovieCard(
    entity: OfflineDownloadEntity,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = if (isFocused) Color.White else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { isFocused = it.hasFocus }
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onPlay)
            .testTag("download_play_${entity.downloadId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(64.dp)
                    .aspectRatio(2f / 3f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (entity.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberPosterImageRequest(entity.posterUrl),
                        contentDescription = entity.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.OfflinePin,
                        contentDescription = null,
                        tint = EmeraldAccent,
                        modifier = Modifier.size(28.dp)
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
                    text = entity.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = EmeraldAccent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldAccent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Lista offline",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldAccent
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            append(entity.qualityLabel)
                            if (entity.bytesDownloaded > 0L) {
                                append(" · ")
                                append(OfflineDownloadCoordinator.formatBytesCompact(entity.bytesDownloaded))
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(48.dp)
                    .tvFocusRing(shape = CircleShape)
                    .testTag("download_delete_${entity.downloadId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Eliminar descarga",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                )
            }
        }
    }
}
