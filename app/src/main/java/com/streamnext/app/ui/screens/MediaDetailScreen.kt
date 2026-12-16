package com.streamnext.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.streamnext.app.data.ai.PlaybackAiUiState
import com.streamnext.app.data.downloads.OfflineDownloadCoordinator
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.OfflineDownloadStatus
import com.streamnext.app.data.model.SiteVerificationRequest
import com.streamnext.app.data.model.SiteVerificationRetryAction
import com.streamnext.app.data.room.OfflineDownloadEntity
import com.streamnext.app.player.StreamDiagnosticResult
import com.streamnext.app.player.StreamDiagnosticStatus
import com.streamnext.app.ui.components.ServerLiveDiagnosticsList
import com.streamnext.app.ui.components.isTelevisionDevice
import com.streamnext.app.ui.components.rememberBackdropImageRequest
import com.streamnext.app.ui.components.rememberPosterImageRequest
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent
import com.streamnext.app.ui.viewmodel.UiState

@Composable
fun MediaDetailScreen(
    detailState: UiState<ExtractedMediaDetail>,
    isResolvingEpisode: Boolean,
    onClose: () -> Unit,
    onPlayStream: (ExtractedMediaDetail, Int) -> Unit,
    onPlayEpisode: (ExtractedMediaDetail, ExtractedEpisode) -> Unit,
    onBookmarkMedia: (CatalogMediaItem) -> Unit,
    challengeRequest: SiteVerificationRequest? = null,
    onVerifySite: (SiteVerificationRequest) -> Unit = {},
    onRetryDetail: () -> Unit = {},
    onOpenInBrowser: (url: String, title: String) -> Unit = { _, _ -> },
    onSaveToPersonalServer: ((ExtractedMediaDetail) -> Unit)? = null,
    offlineDownloads: List<OfflineDownloadEntity> = emptyList(),
    isPreparingDownload: Boolean = false,
    isSearchingAlternateEpisodes: Boolean = false,
    isTestingServers: Boolean = false,
    serverDiagnostics: Map<String, StreamDiagnosticResult> = emptyMap(),
    onTestServers: ((ExtractedMediaDetail) -> Unit)? = null,
    isLoadingOfficialGuide: Boolean = false,
    onLoadOfficialGuide: ((ExtractedMediaDetail) -> Unit)? = null,
    onOpenInteractiveEpisodes: ((ExtractedMediaDetail) -> Unit)? = null,
    onDownloadMedia: ((ExtractedMediaDetail, ExtractedEpisode?) -> Unit)? = null,
    onDownloadSeason: ((ExtractedMediaDetail, Int) -> Unit)? = null,
    onPlayOfflineDownload: ((OfflineDownloadEntity) -> Unit)? = null,
    onSearchAlternateEpisodes: ((ExtractedMediaDetail) -> Unit)? = null,
    aiRecoveryState: PlaybackAiUiState = PlaybackAiUiState.Idle,
    onTriggerAiRecovery: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler {
        onClose()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when (detailState) {
            UiState.Loading -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Extrayendo catálogo y enlaces del sitio...",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DetailBackButton(
                    onClose = onClose,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(8.dp)
                )
            }

            is UiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (challengeRequest != null) Icons.Rounded.VerifiedUser else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = if (challengeRequest != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (challengeRequest != null) {
                            "Verificación manual requerida"
                        } else {
                            "No se pudo extraer este título"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = detailState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (challengeRequest != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Completa la verificación una vez: tus cookies de sesión se guardarán entre reinicios.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { onVerifySite(challengeRequest) },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small)
                                .testTag("detail_verify_site_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = "Verificar sitio manualmente",
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (challengeRequest.isRecaptcha) {
                                    "Verificar sitio (reCAPTCHA)"
                                } else {
                                    "Verificar sitio"
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    if (aiRecoveryState !is PlaybackAiUiState.Idle) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            color = when (aiRecoveryState) {
                                is PlaybackAiUiState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                is PlaybackAiUiState.Recovered -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                                is PlaybackAiUiState.Analyzing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                PlaybackAiUiState.Idle -> Color.Transparent
                            },
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(
                                1.dp,
                                when (aiRecoveryState) {
                                    is PlaybackAiUiState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                                    is PlaybackAiUiState.Recovered -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                                    is PlaybackAiUiState.Analyzing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    PlaybackAiUiState.Idle -> Color.Transparent
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 460.dp)
                                .testTag("detail_ai_status_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                when (aiRecoveryState) {
                                    is PlaybackAiUiState.Analyzing -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Text(
                                                text = aiRecoveryState.stage,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    is PlaybackAiUiState.Recovered -> {
                                        Text(
                                            text = "Diagnóstico IA: ${aiRecoveryState.diagnosis.diagnosisSummary}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        Text(
                                            text = aiRecoveryState.appliedOutcome,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    is PlaybackAiUiState.Error -> {
                                        Text(
                                            text = "Asistente IA sin conexión: ${aiRecoveryState.message}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    PlaybackAiUiState.Idle -> Unit
                                }
                            }
                        }
                    }
                    if (onTriggerAiRecovery != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { onTriggerAiRecovery(detailState.message) },
                            enabled = aiRecoveryState !is PlaybackAiUiState.Analyzing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = Color.White
                            ),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = MaterialTheme.shapes.small)
                                .testTag("detail_ai_recovery_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Rescatar con IA Gemini",
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (aiRecoveryState is PlaybackAiUiState.Analyzing) {
                                    "IA buscando espejos..."
                                } else {
                                    "Rescatar con IA (Gemini)"
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onRetryDetail,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .testTag("detail_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reintentar extracción",
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Reintentar",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                DetailBackButton(
                    onClose = onClose,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(8.dp)
                )
            }

            is UiState.Success -> {
                val context = LocalContext.current
                val isTv = remember(context) { isTelevisionDevice(context) }
                val playFocusRequester = remember { FocusRequester() }
                val detail = detailState.data
                val item = detail.item
                var selectedStreamIdx by remember(detail) { mutableIntStateOf(0) }
                val sortedAllEpisodes = remember(detail.episodes) {
                    detail.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }
                            .thenBy { it.episodeNumber }
                            .thenBy { it.title }
                    )
                }
                val seasons = remember(sortedAllEpisodes) {
                    sortedAllEpisodes.map { it.seasonNumber }.distinct().sorted()
                }
                var selectedSeason by remember(seasons) {
                    mutableIntStateOf(seasons.firstOrNull() ?: 1)
                }
                val visibleEpisodes = remember(sortedAllEpisodes, selectedSeason) {
                    sortedAllEpisodes
                        .filter { it.seasonNumber == selectedSeason }
                        .sortedBy { it.episodeNumber }
                }

                LaunchedEffect(detail, isTv) {
                    if (isTv) {
                        runCatching { playFocusRequester.requestFocus() }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .testTag("detail_lazy_column"),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp)
                        ) {
                            if (detail.backdropUrl.isNotBlank()) {
                                AsyncImage(
                                    model = rememberBackdropImageRequest(detail.backdropUrl),
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                            }

                            val detailReducedGraphics = com.streamnext.app.core.LocalUiPerformanceState.current?.reducedGraphics ?: true
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (detailReducedGraphics) {
                                            Modifier.background(Color(0x8A050508))
                                        } else {
                                            Modifier.background(
                                                Brush.verticalGradient(
                                                    colors = listOf(
                                                        Color(0x88050508),
                                                        Color(0x44050508),
                                                        MaterialTheme.colorScheme.background
                                                    )
                                                )
                                            )
                                        }
                                    )
                            )

                            DetailBackButton(
                                onClose = onClose,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .statusBarsPadding()
                                    .padding(8.dp)
                            )

                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                if (item.posterUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = rememberPosterImageRequest(item.posterUrl),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .width(96.dp)
                                            .aspectRatio(2f / 3f)
                                            .clip(MaterialTheme.shapes.small)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = item.sourceName.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    val meta = buildList {
                                        if (detail.year.isNotBlank()) add(detail.year)
                                        add(item.mediaType.displayLabel)
                                        addAll(detail.genres.take(2))
                                    }.joinToString(" · ")
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val movieDownloadId = remember(item.detailUrl) {
                                OfflineDownloadCoordinator.buildDownloadId(item.detailUrl, null)
                            }
                            val movieDownloadEntity = remember(offlineDownloads, movieDownloadId) {
                                offlineDownloads.firstOrNull { it.downloadId == movieDownloadId }
                            }

                            Button(
                                onClick = {
                                    if (movieDownloadEntity?.statusEnum() == OfflineDownloadStatus.COMPLETED && onPlayOfflineDownload != null) {
                                        onPlayOfflineDownload(movieDownloadEntity)
                                    } else if (sortedAllEpisodes.isNotEmpty() &&
                                        (item.mediaType == MediaType.SERIES || detail.streams.isEmpty())
                                    ) {
                                        onPlayEpisode(detail, sortedAllEpisodes.first())
                                    } else {
                                        onPlayStream(detail, selectedStreamIdx)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = Color(0xFF050508)
                                ),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .focusRequester(playFocusRequester)
                                    .tvFocusRing(
                                        shape = MaterialTheme.shapes.small,
                                        focusColor = MaterialTheme.colorScheme.primary
                                    )
                                    .testTag("detail_play_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                val isSeriesQuickPlay = sortedAllEpisodes.isNotEmpty() &&
                                    (item.mediaType == MediaType.SERIES || detail.streams.isEmpty())
                                val firstPlayEpisode = sortedAllEpisodes.firstOrNull()
                                Text(
                                    text = when {
                                        movieDownloadEntity?.statusEnum() == OfflineDownloadStatus.COMPLETED -> "Reproducir offline"
                                        isSeriesQuickPlay && firstPlayEpisode != null ->
                                            "Reproducir T${firstPlayEpisode.seasonNumber}·E${firstPlayEpisode.episodeNumber}"
                                        else -> "Reproducir ahora"
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onBookmarkMedia(item) },
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                                        .testTag("detail_bookmark_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = "Guardar en marcadores",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Mi Lista",
                                        color = Color.White
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        com.streamnext.app.features.ShareLinks.launchShare(
                                            context = context,
                                            detailUrl = item.detailUrl,
                                            title = item.title,
                                            positionMs = 0L,
                                            synopsis = item.synopsis
                                        )
                                    },
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                                        .testTag("detail_share_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = "Compartir",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Compartir",
                                        color = Color.White
                                    )
                                }

                                if (onDownloadMedia != null && item.mediaType != MediaType.SERIES && sortedAllEpisodes.isEmpty()) {
                                    val movieStatus = movieDownloadEntity?.statusEnum()
                                    val dlLabel = when (movieStatus) {
                                        OfflineDownloadStatus.COMPLETED -> "Offline listo"
                                        OfflineDownloadStatus.DOWNLOADING -> "${movieDownloadEntity.progressPercent.toInt()}%"
                                        OfflineDownloadStatus.QUEUED -> "En cola"
                                        OfflineDownloadStatus.WAITING_WIFI -> "Esperando Wi-Fi"
                                        OfflineDownloadStatus.PAUSED -> "Pausada"
                                        else -> "Descargar"
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            if (movieStatus == OfflineDownloadStatus.COMPLETED && onPlayOfflineDownload != null && movieDownloadEntity != null) {
                                                onPlayOfflineDownload(movieDownloadEntity)
                                            } else {
                                                onDownloadMedia(detail, null)
                                            }
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (movieStatus == OfflineDownloadStatus.COMPLETED) EmeraldAccent else MaterialTheme.colorScheme.outline
                                        ),
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                                            .testTag("detail_download_movie_button")
                                    ) {
                                        Icon(
                                            imageVector = if (movieStatus == OfflineDownloadStatus.COMPLETED) {
                                                Icons.Rounded.DownloadDone
                                            } else {
                                                Icons.Rounded.Download
                                            },
                                            contentDescription = "Descargar película offline",
                                            tint = if (movieStatus == OfflineDownloadStatus.COMPLETED) EmeraldAccent else Color.White
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = dlLabel,
                                            color = if (movieStatus == OfflineDownloadStatus.COMPLETED) EmeraldAccent else Color.White
                                        )
                                    }
                                }

                                if (onSaveToPersonalServer != null &&
                                    item.sourceId != com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_ID
                                ) {
                                    OutlinedButton(
                                        onClick = { onSaveToPersonalServer(detail) },
                                        border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.6f)),
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                                            .testTag("detail_save_personal_server_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudUpload,
                                            contentDescription = "Guardar en Mi Servidor",
                                            tint = EmeraldAccent
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Alojar",
                                            color = EmeraldAccent
                                        )
                                    }
                                }
                            }

                            if (detail.streams.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val hasDirectReady = remember(detail.streams) { detail.streams.any { it.isDirectMedia } }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "Servidores de video (${detail.streams.size})",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (hasDirectReady) {
                                                Surface(
                                                    color = EmeraldAccent.copy(alpha = 0.18f),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "Listo HD",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = EmeraldAccent,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        if (onTestServers != null) {
                                            OutlinedButton(
                                                onClick = { onTestServers(detail) },
                                                enabled = !isTestingServers,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f)),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_test_servers_button")
                                            ) {
                                                if (isTestingServers) {
                                                    CircularProgressIndicator(
                                                        color = MaterialTheme.colorScheme.tertiary,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.NetworkCheck,
                                                        contentDescription = "Probar servidores en vivo",
                                                        tint = MaterialTheme.colorScheme.tertiary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (isTestingServers) "Probando..." else "Test vivo",
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                            }
                                        }
                                    }

                                    if (serverDiagnostics.isNotEmpty()) {
                                        ServerLiveDiagnosticsList(
                                            streams = detail.streams,
                                            selectedStreamIndex = selectedStreamIdx,
                                            diagnosticsByUrl = serverDiagnostics,
                                            onSelectStream = { idx ->
                                                selectedStreamIdx = idx
                                                onPlayStream(detail, idx)
                                            }
                                        )
                                    } else if (detail.streams.size > 1) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            detail.streams.forEachIndexed { idx, stream ->
                                                FilterChip(
                                                    selected = idx == selectedStreamIdx,
                                                    onClick = { selectedStreamIdx = idx },
                                                    leadingIcon = if (stream.isVerified) {
                                                        {
                                                            Icon(
                                                                imageVector = Icons.Rounded.CheckCircle,
                                                                contentDescription = "Verificado",
                                                                tint = EmeraldAccent,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    } else null,
                                                    label = { Text(stream.label) },
                                                    colors = FilterChipDefaults.filterChipColors(
                                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                                        selectedLabelColor = Color.White
                                                    ),
                                                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Text(
                                text = detail.fullSynopsis,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (sortedAllEpisodes.isNotEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (detail.episodesSourceNote.isNotBlank()) {
                                    Surface(
                                        color = EmeraldAccent.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.4f))
                                    ) {
                                        Text(
                                            text = detail.episodesSourceNote,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = EmeraldAccent,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (seasons.size > 1) {
                                            "Temporadas (${seasons.size}) · ${sortedAllEpisodes.size} ep."
                                        } else {
                                            "Temporada $selectedSeason · ${sortedAllEpisodes.size} ep."
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (!isTv && onOpenInteractiveEpisodes != null && item.detailUrl.startsWith("http", ignoreCase = true)) {
                                            OutlinedButton(
                                                onClick = { onOpenInteractiveEpisodes(detail) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_explore_more_seasons_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.FindInPage,
                                                    contentDescription = "Explorar más temporadas en Web",
                                                    tint = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Web", color = MaterialTheme.colorScheme.tertiary)
                                            }
                                        }
                                        if (onDownloadSeason != null) {
                                            OutlinedButton(
                                                onClick = { onDownloadSeason(detail, selectedSeason) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_download_season_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Download,
                                                    contentDescription = "Descargar temporada $selectedSeason",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Descargar T$selectedSeason")
                                            }
                                        }
                                    }
                                }

                                if (seasons.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        seasons.forEach { season ->
                                            val countInSeason = sortedAllEpisodes.count { it.seasonNumber == season }
                                            FilterChip(
                                                selected = selectedSeason == season,
                                                onClick = { selectedSeason = season },
                                                label = { Text("Temporada $season ($countInSeason)") },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                                    selectedLabelColor = Color.White
                                                ),
                                                modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        itemsIndexed(
                            items = visibleEpisodes,
                            key = { idx, ep -> "${ep.seasonNumber}_${ep.episodeNumber}_${ep.detailUrl}_${ep.directStreamUrl}" }
                        ) { _, ep ->
                            var epFocused by remember { mutableStateOf(false) }
                            val epDlId = remember(item.detailUrl, ep.seasonNumber, ep.episodeNumber) {
                                OfflineDownloadCoordinator.buildDownloadId(item.detailUrl, ep)
                            }
                            val epDlEntity = remember(offlineDownloads, epDlId) {
                                offlineDownloads.firstOrNull { it.downloadId == epDlId }
                            }
                            val epDlStatus = epDlEntity?.statusEnum()

                            Surface(
                                color = if (epFocused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(
                                    width = if (epFocused) 2.5.dp else 1.dp,
                                    color = if (epFocused) Color.White else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 5.dp)
                                    .onFocusChanged { epFocused = it.hasFocus }
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(enabled = !isResolvingEpisode) {
                                        if (epDlStatus == OfflineDownloadStatus.COMPLETED && onPlayOfflineDownload != null && epDlEntity != null) {
                                            onPlayOfflineDownload(epDlEntity)
                                        } else {
                                            onPlayEpisode(detail, ep)
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (epDlStatus == OfflineDownloadStatus.COMPLETED) {
                                                    EmeraldAccent.copy(alpha = 0.18f)
                                                } else {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                }
                                            )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "Reproducir episodio",
                                            tint = if (epDlStatus == OfflineDownloadStatus.COMPLETED) EmeraldAccent else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(5.dp)
                                            ) {
                                                Text(
                                                    text = "T${ep.seasonNumber} · E${ep.episodeNumber}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            val epMetaLabel = when (epDlStatus) {
                                                OfflineDownloadStatus.COMPLETED -> "Offline listo"
                                                OfflineDownloadStatus.DOWNLOADING -> "Descargando ${epDlEntity.progressPercent.toInt()}%"
                                                OfflineDownloadStatus.QUEUED -> "En cola"
                                                OfflineDownloadStatus.WAITING_WIFI -> "Esperando Wi-Fi"
                                                OfflineDownloadStatus.PAUSED -> "Pausado"
                                                OfflineDownloadStatus.FAILED -> "Error descarga"
                                                null -> if (ep.directStreamUrl.isNotBlank()) "Reproducción directa" else "Auto-extracción"
                                            }
                                            Text(
                                                text = epMetaLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when (epDlStatus) {
                                                    OfflineDownloadStatus.COMPLETED -> EmeraldAccent
                                                    OfflineDownloadStatus.WAITING_WIFI, OfflineDownloadStatus.PAUSED -> AmberAccent
                                                    OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = ep.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (onDownloadMedia != null) {
                                        IconButton(
                                            onClick = {
                                                if (epDlStatus == OfflineDownloadStatus.COMPLETED && onPlayOfflineDownload != null && epDlEntity != null) {
                                                    onPlayOfflineDownload(epDlEntity)
                                                } else {
                                                    onDownloadMedia(detail, ep)
                                                }
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .tvFocusRing(shape = CircleShape)
                                                .testTag("detail_download_episode_${ep.seasonNumber}_${ep.episodeNumber}")
                                        ) {
                                            Icon(
                                                imageVector = if (epDlStatus == OfflineDownloadStatus.COMPLETED) {
                                                    Icons.Rounded.DownloadDone
                                                } else {
                                                    Icons.Rounded.Download
                                                },
                                                contentDescription = "Descargar episodio T${ep.seasonNumber} E${ep.episodeNumber}",
                                                tint = if (epDlStatus == OfflineDownloadStatus.COMPLETED) {
                                                    EmeraldAccent
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            val isExplicitSeries = item.mediaType == MediaType.SERIES
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 16.dp)
                                    .testTag("detail_empty_episodes_card")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isExplicitSeries) Icons.Rounded.ErrorOutline else Icons.Rounded.MenuBook,
                                            contentDescription = null,
                                            tint = if (isExplicitSeries) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                                        )
                                        Text(
                                            text = if (isExplicitSeries) {
                                                "Rescate de episodios y temporadas"
                                            } else {
                                                "¿Es una serie? Carga episodios al instante"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(
                                        text = if (isExplicitSeries) {
                                            "Carga todas las temporadas desde la guía oficial (Cinemeta / TVMaze), explora las pestañas en WebView interactivo o busca en fuentes espejo vivas."
                                        } else {
                                            "Si este título tiene capítulos que el portal ocultó o marcó como película, puedes cargar su guía oficial o escanear sus temporadas manualmente."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (onLoadOfficialGuide != null) {
                                            Button(
                                                onClick = { onLoadOfficialGuide(detail) },
                                                enabled = !isLoadingOfficialGuide,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                                    contentColor = Color(0xFF041418)
                                                ),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_load_official_guide_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MenuBook,
                                                    contentDescription = "Cargar guía oficial de episodios",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (isLoadingOfficialGuide) "Cargando guía..." else "Guía Oficial (Cinemeta/TVMaze)",
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        if (onOpenInteractiveEpisodes != null && item.detailUrl.startsWith("http", ignoreCase = true)) {
                                            Button(
                                                onClick = { onOpenInteractiveEpisodes(detail) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = EmeraldAccent,
                                                    contentColor = Color(0xFF04140D)
                                                ),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_interactive_web_episodes_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.FindInPage,
                                                    contentDescription = "Explorar temporadas en WebView interactivo",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Explorar temporadas en Web", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        if (onSearchAlternateEpisodes != null) {
                                            OutlinedButton(
                                                onClick = { onSearchAlternateEpisodes(detail) },
                                                enabled = !isSearchingAlternateEpisodes,
                                                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.65f)),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_search_alternate_episodes_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.TravelExplore,
                                                    contentDescription = "Buscar episodios en otras fuentes",
                                                    tint = EmeraldAccent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (isSearchingAlternateEpisodes) "Buscando..." else "Buscar en fuentes vivas",
                                                    color = EmeraldAccent
                                                )
                                            }
                                        }
                                        if (isExplicitSeries) {
                                            OutlinedButton(
                                                onClick = onRetryDetail,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_retry_episodes_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "Reintentar episodios",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Reintentar")
                                            }
                                        }
                                        if (item.detailUrl.startsWith("http", ignoreCase = true)) {
                                            OutlinedButton(
                                                onClick = {
                                                    onVerifySite(
                                                        SiteVerificationRequest(
                                                            sourceId = item.sourceId.ifBlank { item.sourceName },
                                                            sourceName = item.sourceName.ifBlank { "Sitio web" },
                                                            url = item.detailUrl,
                                                            isRecaptcha = true,
                                                            retryAction = SiteVerificationRetryAction.MediaDetail(item)
                                                        )
                                                    )
                                                },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_verify_episodes_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.VerifiedUser,
                                                    contentDescription = "Verificar sitio",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Verificar sitio")
                                            }
                                            OutlinedButton(
                                                onClick = { onOpenInBrowser(item.detailUrl, item.title) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                shape = MaterialTheme.shapes.small,
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                                                    .testTag("detail_open_browser_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.OpenInBrowser,
                                                    contentDescription = "Abrir serie en navegador interno",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Navegador")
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

        if (isResolvingEpisode || isPreparingDownload || isSearchingAlternateEpisodes || isLoadingOfficialGuide) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = when {
                                isPreparingDownload -> "Analizando calidades descargables..."
                                isLoadingOfficialGuide -> "Cargando guía oficial (Cinemeta / TVMaze)..."
                                isSearchingAlternateEpisodes -> "Buscando episodios en fuentes espejo..."
                                else -> "Extrayendo episodio..."
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailBackButton(
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.Black.copy(alpha = 0.6f),
        shape = CircleShape,
        modifier = modifier
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(48.dp)
                .tvFocusRing(shape = CircleShape)
                .testTag("detail_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Volver al catálogo",
                tint = Color.White
            )
        }
    }
}
