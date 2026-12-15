package com.streamnext.app.ui.components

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.player.PlaybackEngineMode
import com.streamnext.app.player.StreamDiagnosticResult
import com.streamnext.app.player.StreamDiagnosticStatus
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent

/**
 * Panel flotante de Selector de Motor de Reproducción (4 niveles), Test Vivo de Servidores
 * y Bypass Temporal de AdBlocker ("Modo Seguro 1x") dentro del reproductor.
 */
@Composable
fun PlaybackEngineSelectorOverlay(
    selectedMode: PlaybackEngineMode,
    activeTierLabel: String,
    isDomainBypassed: Boolean,
    isTestingServers: Boolean,
    streams: List<ExtractedStream>,
    selectedStreamIndex: Int,
    diagnosticsByUrl: Map<String, StreamDiagnosticResult>,
    onSelectMode: (PlaybackEngineMode) -> Unit,
    onToggleDomainBypass: () -> Unit,
    onRunLiveDiagnostics: () -> Unit,
    onSelectStream: (Int) -> Unit,
    onOpenExternal: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenInternalWeb: (() -> Unit)? = null
) {
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    val closeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) runCatching { closeFocusRequester.requestFocus() }
    }
    Surface(
        color = Color(0xF212151C),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .widthIn(max = 460.dp)
            .heightIn(max = 560.dp)
            .testTag("player_engine_selector_overlay")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Motor y Diagnóstico",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = activeTierLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(closeFocusRequester)
                        .tvFocusRing(shape = CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar panel de motor",
                        tint = Color.White
                    )
                }
            }

            // 5 Engine Modes
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaybackEngineMode.entries.forEach { mode ->
                    val isSelected = mode == selectedMode
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        } else {
                            Color(0xFF1A1F2B)
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.14f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .clickable {
                                if (mode == PlaybackEngineMode.EXTERNAL_PLAYER) {
                                    onOpenExternal()
                                } else {
                                    onSelectMode(mode)
                                }
                            }
                            .testTag("engine_mode_${mode.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = when (mode) {
                                    PlaybackEngineMode.AUTO_CASCADE -> Icons.Rounded.Speed
                                    PlaybackEngineMode.EXO_DIRECT_NO_PROXY -> Icons.Rounded.PlayArrow
                                    PlaybackEngineMode.EXO_LOCAL_PROXY -> Icons.Rounded.Shield
                                    PlaybackEngineMode.EXO_DEEP_NATIVE -> Icons.Rounded.AutoAwesome
                                    PlaybackEngineMode.EXTERNAL_PLAYER -> Icons.Rounded.OpenInNew
                                },
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Text(
                                    text = mode.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.7f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Seleccionado",
                                    tint = EmeraldAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Temporary AdBlock Bypass + Live Server Test Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onToggleDomainBypass,
                    border = BorderStroke(1.dp, if (isDomainBypassed) AmberAccent else EmeraldAccent.copy(alpha = 0.6f)),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("engine_toggle_bypass_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (isDomainBypassed) AmberAccent else EmeraldAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isDomainBypassed) "Seguro 1x ON" else "Bypass 1x",
                        color = if (isDomainBypassed) AmberAccent else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = onRunLiveDiagnostics,
                    enabled = !isTestingServers && streams.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = Color(0xFF041418)
                    ),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("engine_run_live_test_button")
                ) {
                    if (isTestingServers) {
                        CircularProgressIndicator(
                            color = Color(0xFF041418),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isTestingServers) "Probando..." else "Test vivo",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (onOpenInternalWeb != null) {
                OutlinedButton(
                    onClick = onOpenInternalWeb,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("engine_open_internal_web_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Reproducir en Web Integrado",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (diagnosticsByUrl.isNotEmpty() || streams.isNotEmpty()) {
                ServerLiveDiagnosticsList(
                    streams = streams,
                    selectedStreamIndex = selectedStreamIndex,
                    diagnosticsByUrl = diagnosticsByUrl,
                    onSelectStream = { idx ->
                        onSelectStream(idx)
                        onClose()
                    }
                )
            }
        }
    }
}

/**
 * Lista reutilizable de estado en vivo de servidores (usada tanto en el reproductor como en Detalle).
 */
@Composable
fun ServerLiveDiagnosticsList(
    streams: List<ExtractedStream>,
    selectedStreamIndex: Int,
    diagnosticsByUrl: Map<String, StreamDiagnosticResult>,
    onSelectStream: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Estado de servidores (${streams.size})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.85f)
        )
        streams.forEachIndexed { idx, stream ->
            val diag = diagnosticsByUrl[stream.url]
            val badgeTint = when (diag?.status) {
                StreamDiagnosticStatus.LIVE_DIRECT -> EmeraldAccent
                StreamDiagnosticStatus.WEB_ONLY, StreamDiagnosticStatus.CHALLENGE -> AmberAccent
                StreamDiagnosticStatus.DEAD -> MaterialTheme.colorScheme.error
                StreamDiagnosticStatus.TESTING, null -> Color.White.copy(alpha = 0.65f)
            }
            val isSelected = idx == selectedStreamIndex
            Surface(
                color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color(0xFF1A1F2B),
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else badgeTint.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .tvFocusRing(shape = MaterialTheme.shapes.small)
                    .clickable { onSelectStream(idx) }
                    .testTag("server_diag_item_$idx")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(badgeTint)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stream.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = diag?.detail?.ifBlank { diag.status.badgeLabel }
                                ?: if (stream.isDirectMedia) "Stream directo" else "Embed web",
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (diag?.status == StreamDiagnosticStatus.DEAD) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Servidor caído",
                            tint = badgeTint,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Reproducir este servidor",
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
