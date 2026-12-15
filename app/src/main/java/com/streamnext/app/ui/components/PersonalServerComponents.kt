package com.streamnext.app.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.streamnext.app.data.extractor.VidHideHostingService
import com.streamnext.app.data.model.HostedEpisode
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.VidHideUploadResult
import com.streamnext.app.ui.viewmodel.UiState

private val ServerAccentEmerald = Color(0xFF10B981)
private val VidHideAccentCyan = Color(0xFF06B6D4)

@Composable
fun PersonalServerHomeShelf(
    hostedMedia: List<HostedMediaItem>,
    onPlayHosted: (HostedMediaItem) -> Unit,
    onOpenHostedDetail: (HostedMediaItem) -> Unit,
    onUploadClick: () -> Unit,
    onOpenServerHub: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, ServerAccentEmerald.copy(alpha = 0.42f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                ServerAccentEmerald.copy(alpha = 0.16f),
                                VidHideAccentCyan.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = ServerAccentEmerald.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Dns,
                            contentDescription = "Mi Servidor propio",
                            tint = ServerAccentEmerald,
                            modifier = Modifier
                                .padding(8.dp)
                                .size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (hostedMedia.isEmpty()) {
                                "Mi Servidor + VidHide"
                            } else {
                                "Mi Servidor (${hostedMedia.size})"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (hostedMedia.isEmpty()) {
                                "Aloja tus enlaces MP4, M3U8 o VidHide sin depender de sitios externos"
                            } else {
                                "Reproducción directa instantánea y respaldo VidHide"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = onOpenServerHub,
                        border = BorderStroke(1.dp, ServerAccentEmerald.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("home_personal_server_manage_button")
                    ) {
                        Text("Gestionar", color = ServerAccentEmerald)
                    }
                    Button(
                        onClick = onUploadClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ServerAccentEmerald,
                            contentColor = Color(0xFF052E16)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("home_personal_server_upload_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = "Subir a Mi Servidor",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Subir", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (hostedMedia.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(
                    items = hostedMedia.take(15),
                    key = { "hosted_shelf_${it.id}" }
                ) { item ->
                    HostedShelfPosterTile(
                        item = item,
                        onPlay = { onPlayHosted(item) },
                        onOpenDetail = { onOpenHostedDetail(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HostedShelfPosterTile(
    item: HostedMediaItem,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val hasVidHide = item.vidhideUrl.isNotBlank() || VidHideHostingService.isVidHideUrl(item.streamUrl)
    val isSeries = item.mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)

    Column(
        modifier = Modifier
            .width(126.dp)
            .tvFocusRing(shape = MaterialTheme.shapes.small)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onOpenDetail)
            .testTag("hosted_shelf_card_${item.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (item.posterUrl.isNotBlank()) {
                AsyncImage(
                    model = rememberPosterImageRequest(item.posterUrl),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ServerAccentEmerald.copy(alpha = 0.34f),
                                    Color(0xFF0F172A)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSeries) Icons.Rounded.Tv else Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            // Top host badge
            Surface(
                color = (if (hasVidHide) VidHideAccentCyan else ServerAccentEmerald).copy(alpha = 0.92f),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            ) {
                Text(
                    text = if (hasVidHide) "VIDHIDE" else "SERVIDOR",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF042F2E),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }

            // 1-tap instant play FAB inside poster corner
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(48.dp)
                    .tvFocusRing(shape = CircleShape)
                    .clip(CircleShape)
                    .clickable(onClick = onPlay)
                    .testTag("hosted_shelf_play_${item.id}")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Reproducir ${item.title}",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = buildString {
                append(if (isSeries) "Serie" else "Película")
                if (isSeries && item.episodeCount > 0) append(" · ${item.episodeCount} ep.")
                else if (item.qualityLabel.isNotBlank()) append(" · ${item.qualityLabel}")
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PersonalServerHubContent(
    hostedMediaState: UiState<List<HostedMediaItem>>,
    vidHideApiKeyConfigured: Boolean,
    onAddClick: () -> Unit,
    onConfigureVidHideKey: () -> Unit,
    onPlayHosted: (HostedMediaItem) -> Unit,
    onOpenHostedDetail: (HostedMediaItem) -> Unit,
    onEditHosted: (HostedMediaItem) -> Unit,
    onManageEpisodes: (HostedMediaItem) -> Unit,
    onTogglePinHosted: (HostedMediaItem) -> Unit,
    onDeleteHosted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var filterType by remember { mutableStateOf<MediaType?>(null) }
    val hostedList = (hostedMediaState as? UiState.Success)?.data.orEmpty()
    val filteredList = remember(hostedList, filterType) {
        hostedList.filter { item ->
            filterType == null || item.mediaType.equals(filterType?.wireValue, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, ServerAccentEmerald.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = ServerAccentEmerald,
                            modifier = Modifier.size(26.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tu Servidor Propio + VidHide",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Guarda películas, series y episodios con enlace directo (.mp4/.m3u8) o VidHide para reproducir al instante sin caídas de páginas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onAddClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ServerAccentEmerald,
                                contentColor = Color(0xFF052E16)
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small)
                                .testTag("personal_server_add_button")
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Subir película o serie", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        OutlinedButton(
                            onClick = onConfigureVidHideKey,
                            border = BorderStroke(
                                1.dp,
                                if (vidHideApiKeyConfigured) VidHideAccentCyan else MaterialTheme.colorScheme.outline
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small)
                                .testTag("personal_server_vidhide_key_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = "Configurar API Key VidHide",
                                tint = if (vidHideApiKeyConfigured) VidHideAccentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (vidHideApiKeyConfigured) "VidHide API OK" else "VidHide API",
                                color = if (vidHideApiKeyConfigured) VidHideAccentCyan else Color.White
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filterType == null,
                    onClick = { filterType = null },
                    label = { Text("Todo (${hostedList.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ServerAccentEmerald,
                        selectedLabelColor = Color(0xFF052E16)
                    )
                )
                FilterChip(
                    selected = filterType == MediaType.MOVIE,
                    onClick = {
                        filterType = if (filterType == MediaType.MOVIE) null else MediaType.MOVIE
                    },
                    label = { Text("Películas") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ServerAccentEmerald,
                        selectedLabelColor = Color(0xFF052E16)
                    )
                )
                FilterChip(
                    selected = filterType == MediaType.SERIES,
                    onClick = {
                        filterType = if (filterType == MediaType.SERIES) null else MediaType.SERIES
                    },
                    label = { Text("Series") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ServerAccentEmerald,
                        selectedLabelColor = Color(0xFF052E16)
                    )
                )
            }
        }

        when (hostedMediaState) {
            UiState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = ServerAccentEmerald)
                    }
                }
            }

            is UiState.Error -> {
                item {
                    MinimalEmptyState(
                        title = "Error en Mi Servidor",
                        subtitle = hostedMediaState.message
                    )
                }
            }

            is UiState.Success -> {
                if (filteredList.isEmpty()) {
                    item {
                        MinimalEmptyState(
                            icon = Icons.Rounded.Dns,
                            title = if (hostedList.isEmpty()) "Tu servidor personal está vacío" else "Sin coincidencias",
                            subtitle = if (hostedList.isEmpty()) {
                                "Pulsa «Subir película o serie» para pegar un enlace directo (.mp4 / .m3u8) o de VidHide y tener tu propio servidor de streaming."
                            } else {
                                "Prueba cambiando el filtro superior."
                            }
                        )
                    }
                } else {
                    items(
                        items = filteredList,
                        key = { "hub_hosted_${it.id}" }
                    ) { item ->
                        HostedMediaCard(
                            item = item,
                            onPlay = { onPlayHosted(item) },
                            onOpenDetail = { onOpenHostedDetail(item) },
                            onEdit = { onEditHosted(item) },
                            onManageEpisodes = { onManageEpisodes(item) },
                            onTogglePin = { onTogglePinHosted(item) },
                            onDelete = { onDeleteHosted(item.id) }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun HostedMediaCard(
    item: HostedMediaItem,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
    onManageEpisodes: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val isSeries = item.mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)
    val hasVidHide = item.vidhideUrl.isNotBlank() || VidHideHostingService.isVidHideUrl(item.streamUrl)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (item.pinned) ServerAccentEmerald.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape = MaterialTheme.shapes.medium)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpenDetail)
            .testTag("hosted_media_card_${item.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(92.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.posterUrl.isNotBlank()) {
                        AsyncImage(
                            model = rememberPosterImageRequest(item.posterUrl),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isSeries) Icons.Rounded.Tv else Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = ServerAccentEmerald,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = (if (hasVidHide) VidHideAccentCyan else ServerAccentEmerald).copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = if (hasVidHide) "VidHide Fast" else "Directo",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (hasVidHide) VidHideAccentCyan else ServerAccentEmerald,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (item.qualityLabel.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = item.qualityLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val subLine = buildList {
                        add(if (isSeries) "Serie" else "Película")
                        if (item.year.isNotBlank()) add(item.year)
                        if (isSeries) add("${item.episodeCount} ep.")
                    }.joinToString(" · ")
                    Text(
                        text = subLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = item.vidhideUrl.ifBlank { item.streamUrl },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("hosted_card_play_${item.id}")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Ver ahora", fontWeight = FontWeight.Bold)
                }

                if (isSeries) {
                    OutlinedButton(
                        onClick = onManageEpisodes,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .testTag("hosted_card_episodes_${item.id}")
                    ) {
                        Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Episodios")
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("hosted_card_pin_${item.id}")
                ) {
                    Icon(
                        imageVector = if (item.pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (item.pinned) "Desfijar" else "Fijar arriba",
                        tint = if (item.pinned) ServerAccentEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("hosted_card_edit_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Editar entrada",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("hosted_card_delete_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Eliminar de Mi Servidor",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostedMediaEditorSheet(
    initialItem: HostedMediaItem?,
    vidHideApiKeyConfigured: Boolean,
    isUploadingToVidHide: Boolean,
    onUploadRemoteUrlToVidHide: (remoteUrl: String, onUploaded: (Result<VidHideUploadResult>) -> Unit) -> Unit,
    onOpenVidHideApiKeyDialog: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        mediaType: MediaType,
        primaryUrl: String,
        vidhideUrl: String,
        backupUrl: String,
        posterUrl: String,
        year: String,
        qualityLabel: String,
        synopsis: String,
        pinned: Boolean,
        uploadToVidHideCloud: Boolean
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(initialItem) { mutableStateOf(initialItem?.title.orEmpty()) }
    var mediaType by remember(initialItem) {
        mutableStateOf(
            if (initialItem?.mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)) {
                MediaType.SERIES
            } else {
                MediaType.MOVIE
            }
        )
    }
    var primaryUrl by remember(initialItem) { mutableStateOf(initialItem?.streamUrl.orEmpty()) }
    var vidhideUrl by remember(initialItem) { mutableStateOf(initialItem?.vidhideUrl.orEmpty()) }
    var backupUrl by remember(initialItem) { mutableStateOf(initialItem?.backupStreamUrl.orEmpty()) }
    var posterUrl by remember(initialItem) { mutableStateOf(initialItem?.posterUrl.orEmpty()) }
    var year by remember(initialItem) { mutableStateOf(initialItem?.year.orEmpty()) }
    var qualityLabel by remember(initialItem) { mutableStateOf(initialItem?.qualityLabel.orEmpty()) }
    var synopsis by remember(initialItem) { mutableStateOf(initialItem?.synopsis.orEmpty()) }
    var pinned by remember(initialItem) { mutableStateOf(initialItem?.pinned == true) }
    var uploadToVidHideCloud by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var vidhideStatusMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (initialItem == null) "Subir a Mi Servidor" else "Editar en Mi Servidor",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mediaType == MediaType.MOVIE,
                    onClick = { mediaType = MediaType.MOVIE },
                    leadingIcon = { Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Película") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ServerAccentEmerald,
                        selectedLabelColor = Color(0xFF052E16)
                    )
                )
                FilterChip(
                    selected = mediaType == MediaType.SERIES,
                    onClick = { mediaType = MediaType.SERIES },
                    leadingIcon = { Icon(Icons.Rounded.Tv, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Serie") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ServerAccentEmerald,
                        selectedLabelColor = Color(0xFF052E16)
                    )
                )
            }

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it
                    formError = null
                },
                label = { Text("Título de la película o serie") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hosted_editor_title_input")
            )

            OutlinedTextField(
                value = primaryUrl,
                onValueChange = {
                    primaryUrl = it
                    formError = null
                },
                label = { Text("Enlace directo (.mp4, .m3u8) o enlace VidHide") },
                placeholder = { Text("https://vidhidepro.com/v/... o https://.../video.mp4") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hosted_editor_url_input")
            )

            // VidHide Cloud hosting box
            Surface(
                color = VidHideAccentCyan.copy(alpha = 0.08f),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, VidHideAccentCyan.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Speed, contentDescription = null, tint = VidHideAccentCyan, modifier = Modifier.size(20.dp))
                        Text(
                            text = "Alojamiento rápido en VidHide",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenVidHideApiKeyDialog) {
                            Text(
                                text = if (vidHideApiKeyConfigured) "API Key lista" else "Configurar Key",
                                color = VidHideAccentCyan
                            )
                        }
                    }

                    OutlinedTextField(
                        value = vidhideUrl,
                        onValueChange = { vidhideUrl = it },
                        label = { Text("Enlace VidHide (opcional o generado)") },
                        placeholder = { Text("https://vidhidepro.com/e/...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hosted_editor_vidhide_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                val target = primaryUrl.trim().ifBlank { vidhideUrl.trim() }
                                if (!target.startsWith("http", ignoreCase = true)) {
                                    formError = "Introduce primero una URL HTTP/HTTPS válida arriba."
                                    return@OutlinedButton
                                }
                                onUploadRemoteUrlToVidHide(target) { res ->
                                    res.onSuccess { uploaded ->
                                        vidhideUrl = uploaded.embedUrl
                                        if (uploaded.directStreamUrl.isNotBlank() && primaryUrl.isBlank()) {
                                            primaryUrl = uploaded.directStreamUrl
                                        }
                                        vidhideStatusMsg = uploaded.statusMessage
                                    }.onFailure { err ->
                                        vidhideStatusMsg = err.localizedMessage
                                    }
                                }
                            },
                            enabled = !isUploadingToVidHide,
                            border = BorderStroke(1.dp, VidHideAccentCyan),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("hosted_editor_upload_vidhide_button")
                        ) {
                            if (isUploadingToVidHide) {
                                CircularProgressIndicator(color = VidHideAccentCyan, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Enviando...")
                            } else {
                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = VidHideAccentCyan, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Subir enlace a VidHide", color = VidHideAccentCyan)
                            }
                        }
                    }

                    if (!vidhideStatusMsg.isNullOrBlank()) {
                        Text(
                            text = vidhideStatusMsg.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = VidHideAccentCyan
                        )
                    }
                }
            }

            OutlinedTextField(
                value = backupUrl,
                onValueChange = { backupUrl = it },
                label = { Text("Enlace de respaldo (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = year,
                    onValueChange = { year = it },
                    label = { Text("Año") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = qualityLabel,
                    onValueChange = { qualityLabel = it },
                    label = { Text("Calidad (1080p, 4K)") },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f)
                )
            }

            OutlinedTextField(
                value = posterUrl,
                onValueChange = { posterUrl = it },
                label = { Text("URL de carátula / póster (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = synopsis,
                onValueChange = { synopsis = it },
                label = { Text("Sinopsis / notas (opcional)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Fijar en el inicio de Mi Servidor",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = pinned,
                    onCheckedChange = { pinned = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = ServerAccentEmerald)
                )
            }

            if (initialItem == null && primaryUrl.isNotBlank() && vidhideUrl.isBlank() && !VidHideHostingService.isVidHideUrl(primaryUrl) && vidHideApiKeyConfigured) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Espejar también en mi cuenta VidHide al guardar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = uploadToVidHideCloud,
                        onCheckedChange = { uploadToVidHideCloud = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = VidHideAccentCyan)
                    )
                }
            }

            if (!formError.isNullOrBlank()) {
                Text(
                    text = formError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancelar")
                }
                Button(
                    onClick = {
                        val effectivePrimary = primaryUrl.trim().ifBlank { vidhideUrl.trim() }
                        if (title.isBlank()) {
                            formError = "Escribe un título para guardarlo en Mi Servidor."
                            return@Button
                        }
                        if (!effectivePrimary.startsWith("http://", ignoreCase = true) &&
                            !effectivePrimary.startsWith("https://", ignoreCase = true)
                        ) {
                            formError = "Introduce una URL válida (http:// o https://)."
                            return@Button
                        }
                        onSave(
                            title.trim(),
                            mediaType,
                            effectivePrimary,
                            vidhideUrl.trim(),
                            backupUrl.trim(),
                            posterUrl.trim(),
                            year.trim(),
                            qualityLabel.trim(),
                            synopsis.trim(),
                            pinned,
                            uploadToVidHideCloud
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ServerAccentEmerald,
                        contentColor = Color(0xFF052E16)
                    ),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("hosted_editor_save_button")
                ) {
                    Text(
                        text = if (initialItem == null) "Guardar en Mi Servidor" else "Actualizar",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostedEpisodesManagerSheet(
    series: HostedMediaItem,
    episodes: List<HostedEpisode>,
    onPlaySeriesFromEpisode: (HostedMediaItem) -> Unit,
    onAddEpisode: (season: Int, episode: Int, title: String, streamUrl: String, vidhideUrl: String) -> Unit,
    onDeleteEpisode: (episodeId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var seasonInput by remember { mutableStateOf("1") }
    var episodeInput by remember(episodes.size) { mutableStateOf(((episodes.maxOfOrNull { it.episodeNumber } ?: 0) + 1).toString()) }
    var epTitleInput by remember { mutableStateOf("") }
    var epUrlInput by remember { mutableStateOf("") }
    var errMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = series.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${episodes.size} episodios en Mi Servidor",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { onPlaySeriesFromEpisode(series) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Ver")
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Añadir episodio",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = seasonInput,
                            onValueChange = { seasonInput = it.filter(Char::isDigit) },
                            label = { Text("Temp.") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.8f)
                        )
                        OutlinedTextField(
                            value = episodeInput,
                            onValueChange = { episodeInput = it.filter(Char::isDigit) },
                            label = { Text("Ep.") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.8f)
                        )
                        OutlinedTextField(
                            value = epTitleInput,
                            onValueChange = { epTitleInput = it },
                            label = { Text("Título opcional") },
                            singleLine = true,
                            modifier = Modifier.weight(1.6f)
                        )
                    }
                    OutlinedTextField(
                        value = epUrlInput,
                        onValueChange = {
                            epUrlInput = it
                            errMsg = null
                        },
                        label = { Text("Enlace directo MP4/M3U8 o VidHide") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hosted_episode_url_input")
                    )
                    if (!errMsg.isNullOrBlank()) {
                        Text(errMsg.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        onClick = {
                            val clean = epUrlInput.trim()
                            if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
                                errMsg = "Introduce un enlace HTTP o HTTPS válido."
                                return@Button
                            }
                            val sNum = (seasonInput.toIntOrNull() ?: 1).coerceIn(1, 200)
                            val eNum = (episodeInput.toIntOrNull() ?: 1).coerceIn(1, 5000)
                            val vidhideLink = if (VidHideHostingService.isVidHideUrl(clean)) clean else ""
                            onAddEpisode(sNum, eNum, epTitleInput.trim(), clean, vidhideLink)
                            epTitleInput = ""
                            epUrlInput = ""
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ServerAccentEmerald,
                            contentColor = Color(0xFF052E16)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("hosted_episode_add_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Agregar episodio", fontWeight = FontWeight.Bold)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(episodes, key = { "hosted_ep_${it.id}" }) { ep ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "T${ep.seasonNumber} · Ep ${ep.episodeNumber} · ${ep.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = ep.vidhideUrl.ifBlank { ep.streamUrl },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onDeleteEpisode(ep.id) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Eliminar episodio",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VidHideApiKeyDialog(
    hasConfiguredKey: Boolean,
    onSaveKey: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var apiKey by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Key, contentDescription = null, tint = VidHideAccentCyan)
                Text("Configurar VidHide API")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Con tu API Key de VidHide puedes enviar enlaces remotos de video a tu cuenta de alojamiento VidHide con un toque. Los enlaces directos .mp4/.m3u8 y URLs ya subidas a VidHide funcionan sin necesidad de API Key.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hasConfiguredKey) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = ServerAccentEmerald, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Ya tienes una API Key guardada en este dispositivo.",
                            style = MaterialTheme.typography.labelMedium,
                            color = ServerAccentEmerald
                        )
                    }
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Nueva API Key de VidHide") },
                    placeholder = { Text("Pega tu key de vidhide.com") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vidhide_api_key_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSaveKey(apiKey.trim())
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = VidHideAccentCyan, contentColor = Color(0xFF042F2E)),
                modifier = Modifier.testTag("vidhide_api_key_save_button")
            ) {
                Text("Guardar")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasConfiguredKey) {
                    TextButton(
                        onClick = {
                            onSaveKey("")
                            onDismiss()
                        }
                    ) {
                        Text("Borrar Key", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cerrar")
                }
            }
        }
    )
}
