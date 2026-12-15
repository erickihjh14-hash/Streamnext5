package com.streamnext.app.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.player.NativeMediaIntegrityGuard
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent
import java.util.Locale

enum class QuickTrackTab(val title: String, val tag: String, val icon: ImageVector) {
    SERVERS("Servidores", "quick_tracks_tab_servers", Icons.Rounded.Dns),
    AUDIO("Audio", "quick_tracks_tab_audio", Icons.Rounded.Audiotrack),
    SUBTITLES("Subtítulos", "quick_tracks_tab_subtitles", Icons.Rounded.Subtitles)
}

@Immutable
data class LivePlayerTrackOption(
    val id: String,
    val label: String,
    val languageCode: String?,
    val detailBadge: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean,
    val isSpanish: Boolean
)

object PlayerQuickTrackExtractor {

    fun extractAudioOptions(tracks: Tracks?): List<LivePlayerTrackOption> {
        if (tracks == null) return emptyList()
        val results = mutableListOf<LivePlayerTrackOption>()
        tracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val fmt = group.getTrackFormat(trackIdx)
                val lang = fmt.language?.trim()?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                val rawLabel = fmt.label?.trim().orEmpty()
                val displayName = buildFriendlyTrackLabel(
                    rawLabel = rawLabel,
                    languageCode = lang,
                    fallback = "Pista de audio ${results.size + 1}"
                )
                val isEs = isSpanishCodeOrLabel(lang, rawLabel)
                val channelBadge = when {
                    fmt.channelCount >= 6 -> "5.1"
                    fmt.channelCount == 2 -> "Estéreo"
                    fmt.channelCount == 1 -> "Mono"
                    else -> ""
                }
                val bitrateBadge = if (fmt.bitrate > 0) "${fmt.bitrate / 1000} kbps" else ""
                val detail = listOf(channelBadge, bitrateBadge).filter { it.isNotBlank() }.joinToString(" · ")
                results.add(
                    LivePlayerTrackOption(
                        id = "audio_${groupIdx}_$trackIdx",
                        label = displayName,
                        languageCode = lang,
                        detailBadge = detail,
                        groupIndex = groupIdx,
                        trackIndex = trackIdx,
                        isSelected = group.isTrackSelected(trackIdx),
                        isSpanish = isEs
                    )
                )
            }
        }
        return results.sortedByDescending { it.isSpanish }
    }

    fun extractSubtitleOptions(tracks: Tracks?): List<LivePlayerTrackOption> {
        if (tracks == null) return emptyList()
        val results = mutableListOf<LivePlayerTrackOption>()
        tracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val fmt = group.getTrackFormat(trackIdx)
                val lang = fmt.language?.trim()?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                val rawLabel = fmt.label?.trim().orEmpty()
                val displayName = buildFriendlyTrackLabel(
                    rawLabel = rawLabel,
                    languageCode = lang,
                    fallback = "Subtítulos ${results.size + 1}"
                )
                val isEs = isSpanishCodeOrLabel(lang, rawLabel)
                val mimeTag = when {
                    fmt.sampleMimeType?.contains("vtt", ignoreCase = true) == true -> "VTT"
                    fmt.sampleMimeType?.contains("subrip", ignoreCase = true) == true -> "SRT"
                    fmt.sampleMimeType?.contains("cea", ignoreCase = true) == true -> "CC"
                    else -> ""
                }
                results.add(
                    LivePlayerTrackOption(
                        id = "sub_${groupIdx}_$trackIdx",
                        label = displayName,
                        languageCode = lang,
                        detailBadge = mimeTag,
                        groupIndex = groupIdx,
                        trackIndex = trackIdx,
                        isSelected = group.isTrackSelected(trackIdx),
                        isSpanish = isEs
                    )
                )
            }
        }
        return results.sortedByDescending { it.isSpanish }
    }

    @OptIn(UnstableApi::class)
    fun applyAudioSelection(player: ExoPlayer?, option: LivePlayerTrackOption): Boolean {
        if (player == null) return false
        val ts = player.trackSelector as? DefaultTrackSelector ?: return false
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return false
        if (group.type != C.TRACK_TYPE_AUDIO) return false
        return runCatching {
            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex))
            ts.setParameters(
                ts.buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .addOverride(override)
            )
            true
        }.getOrDefault(false)
    }

    @OptIn(UnstableApi::class)
    fun applySubtitleSelection(player: ExoPlayer?, option: LivePlayerTrackOption?): Boolean {
        if (player == null) return false
        val ts = player.trackSelector as? DefaultTrackSelector ?: return false
        return runCatching {
            if (option == null) {
                ts.setParameters(
                    ts.buildUponParameters()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                )
            } else {
                val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return false
                if (group.type != C.TRACK_TYPE_TEXT) return false
                val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex))
                ts.setParameters(
                    ts.buildUponParameters()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .addOverride(override)
                )
            }
            true
        }.getOrDefault(false)
    }

    private fun isSpanishCodeOrLabel(languageCode: String?, rawLabel: String): Boolean {
        val code = languageCode?.lowercase(Locale.ROOT).orEmpty()
        if (code == "es" || code == "spa" || code.startsWith("es-") || code.startsWith("es_")) return true
        val lower = rawLabel.lowercase(Locale.ROOT)
        return lower.contains("español") || lower.contains("espanol") ||
            lower.contains("latino") || lower.contains("castellano") || lower.contains("spanish")
    }

    private fun buildFriendlyTrackLabel(rawLabel: String, languageCode: String?, fallback: String): String {
        val cleanLang = languageCode?.lowercase(Locale.ROOT).orEmpty()
        val langDisplay = when {
            cleanLang == "es-419" || cleanLang == "es-mx" || cleanLang == "es-la" -> "Español Latino"
            cleanLang == "es-es" -> "Español (España)"
            cleanLang == "es" || cleanLang == "spa" || cleanLang.startsWith("es-") -> "Español"
            cleanLang == "en" || cleanLang == "eng" || cleanLang.startsWith("en-") -> "Inglés"
            cleanLang == "ja" || cleanLang == "jpn" -> "Japonés"
            cleanLang == "ko" || cleanLang == "kor" -> "Coreano"
            cleanLang == "fr" || cleanLang == "fre" || cleanLang == "fra" -> "Francés"
            cleanLang == "pt" || cleanLang == "por" || cleanLang.startsWith("pt-") -> "Portugués"
            cleanLang == "it" || cleanLang == "ita" -> "Italiano"
            cleanLang == "de" || cleanLang == "ger" || cleanLang == "deu" -> "Alemán"
            cleanLang.isNotBlank() -> cleanLang.uppercase(Locale.ROOT)
            else -> ""
        }
        return when {
            rawLabel.isNotBlank() && langDisplay.isNotBlank() &&
                !rawLabel.contains(langDisplay, ignoreCase = true) -> "$langDisplay · $rawLabel"
            rawLabel.isNotBlank() -> rawLabel
            langDisplay.isNotBlank() -> langDisplay
            else -> fallback
        }
    }
}

@Composable
fun PlayerQuickTracksSheet(
    streams: List<ExtractedStream>,
    selectedStreamIndex: Int,
    failedDirectUrls: Set<String>,
    discardedReasonsByUrl: Map<String, String>,
    audioOptions: List<LivePlayerTrackOption>,
    subtitleOptions: List<LivePlayerTrackOption>,
    subtitlesDisabled: Boolean,
    isServerPinned: Boolean = false,
    onTogglePinServer: (() -> Unit)? = null,
    initialTab: QuickTrackTab = QuickTrackTab.SERVERS,
    onSelectServer: (Int) -> Unit,
    onSelectAudio: (LivePlayerTrackOption) -> Unit,
    onSelectSubtitle: (LivePlayerTrackOption?) -> Unit,
    // 3A/4A: tamaño y delay de subtítulos + modo de salto de intro.
    subtitleTextScale: Float = 1.0f,
    onSubtitleTextScaleChange: (Float) -> Unit = {},
    subtitleDelayMs: Long = 0L,
    onSubtitleDelayChange: (Long) -> Unit = {},
    skipIntroMode: String = "CARDS",
    onSkipIntroModeChange: (String) -> Unit = {},
    onMarkIntroEndHere: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    val closeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) runCatching { closeFocusRequester.requestFocus() }
    }

    Surface(
        color = Color(0xEB101219),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        shadowElevation = 16.dp,
        modifier = modifier
            .widthIn(min = 310.dp, max = 460.dp)
            .heightIn(max = 460.dp)
            .testTag("player_quick_tracks_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Audio, Subtítulos y Servidores",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Cambio rápido en vivo sin perder tu segundo",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(closeFocusRequester)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("quick_tracks_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar selector rápido",
                        tint = Color.White
                    )
                }
            }

            // 3 Quick Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickTrackTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val count = when (tab) {
                        QuickTrackTab.SERVERS -> streams.size
                        QuickTrackTab.AUDIO -> audioOptions.size
                        QuickTrackTab.SUBTITLES -> subtitleOptions.size
                    }
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.14f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .tvFocusRing(shape = RoundedCornerShape(12.dp))
                            .clickable { activeTab = tab }
                            .testTag(tab.tag)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(5.dp))
                            Text(
                                text = if (count > 0) "${tab.title} ($count)" else tab.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Tab Body
            when (activeTab) {
                QuickTrackTab.SERVERS -> {
                    if (onTogglePinServer != null) {
                        Surface(
                            color = if (isServerPinned) EmeraldAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isServerPinned) EmeraldAccent else Color.White.copy(alpha = 0.16f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .tvFocusRing(shape = RoundedCornerShape(12.dp))
                                .clickable { onTogglePinServer() }
                                .testTag("quick_tracks_pin_server_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = if (isServerPinned) "Desfijar servidor" else "Fijar servidor",
                                    tint = if (isServerPinned) EmeraldAccent else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isServerPinned) "Servidor fijado (sin cambios automáticos)" else "Fijar servidor actual",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isServerPinned) {
                                            "Toca para reactivar el cambio automático si falla"
                                        } else {
                                            "Pausa los saltos automáticos mientras carga o reproduce"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.7f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Se conservan todas las opciones. Solo se omiten automáticamente enlaces corruptos.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .testTag("quick_tracks_server_list")
                    ) {
                        itemsIndexed(streams, key = { idx, s -> "${idx}_${s.url}" }) { idx, stream ->
                            val isActive = idx == selectedStreamIndex
                            val corruptReason = discardedReasonsByUrl[stream.url]
                            val isCorruptOrSkipped = corruptReason != null || stream.url in failedDirectUrls
                            val langTier = NativeMediaIntegrityGuard.classifyStreamLanguage(stream)

                            val containerColor = when {
                                isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                                isCorruptOrSkipped -> AmberAccent.copy(alpha = 0.10f)
                                else -> Color.White.copy(alpha = 0.06f)
                            }
                            val borderColor = when {
                                isActive -> MaterialTheme.colorScheme.primary
                                isCorruptOrSkipped -> AmberAccent.copy(alpha = 0.45f)
                                else -> Color.White.copy(alpha = 0.12f)
                            }

                            Surface(
                                color = containerColor,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, borderColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(14.dp))
                                    .clickable { onSelectServer(idx) }
                                    .testTag("quick_track_server_item_$idx")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = when {
                                            isActive -> Icons.Rounded.CheckCircle
                                            isCorruptOrSkipped -> Icons.Rounded.ErrorOutline
                                            else -> Icons.Rounded.Dns
                                        },
                                        contentDescription = null,
                                        tint = when {
                                            isActive -> EmeraldAccent
                                            isCorruptOrSkipped -> AmberAccent
                                            else -> Color.White.copy(alpha = 0.8f)
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = stream.label.ifBlank { "Servidor ${idx + 1}" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            QuickStatusPill(
                                                text = when {
                                                    isActive -> "Activo"
                                                    isCorruptOrSkipped -> "Corrupto · Omitido"
                                                    else -> "Disponible"
                                                },
                                                background = when {
                                                    isActive -> EmeraldAccent.copy(alpha = 0.25f)
                                                    isCorruptOrSkipped -> AmberAccent.copy(alpha = 0.28f)
                                                    else -> Color.White.copy(alpha = 0.14f)
                                                }
                                            )
                                            QuickStatusPill(
                                                text = if (stream.isDirectMedia) "Directo HD" else "Respaldo",
                                                background = Color.White.copy(alpha = 0.12f)
                                            )
                                            if (langTier.badgeLabel.isNotBlank()) {
                                                QuickStatusPill(
                                                    text = langTier.badgeLabel,
                                                    background = MaterialTheme.colorScheme.secondary.copy(alpha = 0.24f)
                                                )
                                            }
                                        }
                                        if (!corruptReason.isNullOrBlank()) {
                                            Text(
                                                text = "$corruptReason (toca para reintentar)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = AmberAccent.copy(alpha = 0.92f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                QuickTrackTab.AUDIO -> {
                    if (audioOptions.isEmpty()) {
                        EmptyTrackHintCard(
                            title = "Audio integrado del servidor actual",
                            subtitle = "Este enlace ofrece una única pista de audio. Puedes cambiar a otro idioma desde la pestaña Servidores.",
                            actionLabel = "Ver servidores",
                            onAction = { activeTab = QuickTrackTab.SERVERS }
                        )
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                        ) {
                            itemsIndexed(audioOptions, key = { _, item -> item.id }) { idx, option ->
                                TrackOptionRow(
                                    label = option.label,
                                    detail = option.detailBadge,
                                    selected = option.isSelected,
                                    highlightSpanish = option.isSpanish,
                                    icon = Icons.Rounded.Audiotrack,
                                    onClick = { onSelectAudio(option) },
                                    modifier = Modifier.testTag("quick_track_audio_item_$idx")
                                )
                            }
                        }
                    }
                }

                QuickTrackTab.SUBTITLES -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .testTag("quick_tracks_subtitles_list")
                    ) {
                        // 3A/4A: ajustes de subtítulo (tamaño/delay) y salto de intro.
                        item(key = "sub_prefs") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Tamaño del subtítulo",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(0.8f, 1.0f, 1.25f, 1.5f).forEach { scale ->
                                        val selected = kotlin.math.abs(subtitleTextScale - scale) < 0.01f
                                        Surface(
                                            onClick = { onSubtitleTextScaleChange(scale) },
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.10f),
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier.testTag("subtitle_size_$scale")
                                        ) {
                                            Text(
                                                text = "${(scale * 100).toInt()}%",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "Delay: ${if (subtitleDelayMs > 0) "+" else ""}${subtitleDelayMs} ms",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(-600L, -200L, 0L, 200L, 600L).forEach { d ->
                                        val selected = subtitleDelayMs == d
                                        Surface(
                                            onClick = { onSubtitleDelayChange(d) },
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.10f),
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier.testTag("subtitle_delay_$d")
                                        ) {
                                            Text(
                                                text = if (d > 0) "+${d}" else d.toString(),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "Saltar intro",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("OFF" to "No", "CARDS" to "Botón", "AUTO" to "Automático").forEach { (mode, label) ->
                                        val selected = skipIntroMode == mode
                                        Surface(
                                            onClick = { onSkipIntroModeChange(mode) },
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.10f),
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier.testTag("skip_intro_mode_$mode")
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                                if (onMarkIntroEndHere != null) {
                                    Surface(
                                        onClick = onMarkIntroEndHere,
                                        color = Color.White.copy(alpha = 0.10f),
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.testTag("mark_intro_end_button")
                                    ) {
                                        Text(
                                            text = "Marcar fin de intro aquí (para esta serie)",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "sub_off") {
                            val isOffSelected = subtitlesDisabled || subtitleOptions.none { it.isSelected }
                            TrackOptionRow(
                                label = "Desactivados",
                                detail = "Sin subtítulos",
                                selected = isOffSelected,
                                highlightSpanish = false,
                                icon = Icons.Rounded.SubtitlesOff,
                                onClick = { onSelectSubtitle(null) },
                                modifier = Modifier.testTag("quick_track_sub_off")
                            )
                        }
                        if (subtitleOptions.isEmpty()) {
                            item(key = "sub_empty") {
                                EmptyTrackHintCard(
                                    title = "Sin pistas de subtítulos en este enlace",
                                    subtitle = "Si el video está en idioma original, prueba un servidor etiquetado como Sub ES o Español en Servidores.",
                                    actionLabel = "Ver servidores",
                                    onAction = { activeTab = QuickTrackTab.SERVERS }
                                )
                            }
                        } else {
                            itemsIndexed(subtitleOptions, key = { _, item -> item.id }) { idx, option ->
                                TrackOptionRow(
                                    label = option.label,
                                    detail = option.detailBadge,
                                    selected = !subtitlesDisabled && option.isSelected,
                                    highlightSpanish = option.isSpanish,
                                    icon = Icons.Rounded.Subtitles,
                                    onClick = { onSelectSubtitle(option) },
                                    modifier = Modifier.testTag("quick_track_sub_item_$idx")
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
private fun TrackOptionRow(
    label: String,
    detail: String,
    selected: Boolean,
    highlightSpanish: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .tvFocusRing(shape = RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = if (selected) EmeraldAccent else Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (highlightSpanish) {
                QuickStatusPill(
                    text = "ES",
                    background = EmeraldAccent.copy(alpha = 0.24f)
                )
            }
        }
    }
}

@Composable
private fun QuickStatusPill(
    text: String,
    background: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyTrackHintCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}
