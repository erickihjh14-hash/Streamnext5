package com.example.ui.components

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.CatalogMediaItem
import com.example.data.model.CompletenessStatus
import com.example.data.model.ContentBookmark
import com.example.data.model.MediaType
import com.example.data.model.MediaVerificationInfo
import com.example.data.model.PresetStreamingProvider
import com.example.data.model.QualityTier
import com.example.data.model.StreamingSource

fun isTelevisionDevice(context: Context): Boolean {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    val hasLeanback = context.packageManager?.hasSystemFeature(PackageManager.FEATURE_LEANBACK) == true
    return isTvMode || hasLeanback
}

fun Modifier.tvFocusRing(
    shape: Shape = RoundedCornerShape(10.dp),
    focusColor: Color = Color.White,
    borderWidth: Dp = 3.dp
): Modifier = composed {
    if (com.example.core.LocalUiPerformanceState.current?.isTv != true) {
        return@composed this
    }
    var isFocused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
        .graphicsLayer {
            val scale = if (isFocused) 1.03f else 1f
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (isFocused) {
                Modifier.border(width = borderWidth, color = focusColor, shape = shape)
            } else {
                Modifier
            }
        )
}

private val hexColorCache = java.util.concurrent.ConcurrentHashMap<String, Color>()

fun parseHexColor(hex: String, fallback: Color = Color(0xFF9D34FF)): Color {
    val trimmed = hex.trim()
    if (trimmed.isEmpty()) return fallback
    hexColorCache[trimmed]?.let { return it }
    val parsed = runCatching {
        Color(android.graphics.Color.parseColor(trimmed))
    }.getOrNull() ?: return fallback
    if (hexColorCache.size < 96) {
        hexColorCache.putIfAbsent(trimmed, parsed)
    }
    return parsed
}

fun extractDomainLabel(url: String): String {
    return url.removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .removePrefix("m.")
        .substringBefore("/")
}

@Composable
fun CineHubTopBar(
    userDisplayName: String?,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier,
    isGoogleAccount: Boolean = false,
    onAccountClick: (() -> Unit)? = null,
    currentNetworkMode: com.example.core.NetworkDataMode = com.example.core.NetworkDataMode.AUTO,
    onNetworkModeChange: (com.example.core.NetworkDataMode) -> Unit = {},
    onToggleStreamPrefetch: ((Boolean) -> Unit)? = null,
    onResetFrequentSources: (() -> Unit)? = null
) {
    var showNetworkDialog by remember { mutableStateOf(false) }
    val shieldState by com.example.core.ProtectionShieldManager.stateFlow
        .collectAsStateWithLifecycle()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val reducedGraphicsTop = com.example.core.LocalUiPerformanceState.current?.reducedGraphics ?: true
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .then(
                            if (reducedGraphicsTop) {
                                Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                            } else {
                                Modifier.background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.80f),
                                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.58f)
                                        )
                                    )
                                )
                            }
                        )
                )
                Image(
                    painter = painterResource(id = R.drawable.ic_cinehub_mark),
                    contentDescription = "Logo de Andromeda",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
            }
            Column {
                Text(
                    text = "ANDROMEDA",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { showNetworkDialog = true }
                    .tvFocusRing(shape = RoundedCornerShape(50))
                    .testTag("network_mode_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when (currentNetworkMode) {
                                    com.example.core.NetworkDataMode.TURBO -> Color(0xFF10B981)
                                    com.example.core.NetworkDataMode.DATA_SAVER -> Color(0xFFF59E0B)
                                    com.example.core.NetworkDataMode.AUTO -> Color(0xFF3B82F6)
                                }
                            )
                    )
                    Text(
                        text = currentNetworkMode.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (shieldState.adBlockerEnabled) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Escudo AdBlocker activo",
                            tint = Color(0xFF10B981),
                            modifier = Modifier
                                .size(14.dp)
                                .testTag("topbar_shield_indicator")
                        )
                    }
                }
            }

            if (!userDisplayName.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        1.dp,
                        if (isGoogleAccount) Color(0xFF10B981).copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .then(
                            if (onAccountClick != null) {
                                Modifier
                                    .tvFocusRing(shape = RoundedCornerShape(50))
                                    .clickable(onClick = onAccountClick)
                            } else {
                                Modifier
                            }
                        )
                        .testTag("user_account_badge")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = if (isGoogleAccount) Icons.Rounded.CloudDone else Icons.Rounded.PersonOutline,
                            contentDescription = if (isGoogleAccount) "Cuenta de Google conectada" else "Sesión local sin Google",
                            tint = if (isGoogleAccount) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = userDisplayName.substringBefore(" "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            IconButton(
                onClick = onSignOutClick,
                modifier = Modifier
                    .size(48.dp)
                    .tvFocusRing(shape = CircleShape)
                    .testTag("sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = "Cerrar sesión",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showNetworkDialog) {
        val dialogContext = androidx.compose.ui.platform.LocalContext.current
        val dialogScope = rememberCoroutineScope()
        val currentPerfMode by com.example.core.AppPerformanceManager.modeFlow
            .collectAsStateWithLifecycle()
        val fastUiMode by com.example.core.AppPerformanceManager.fastUiModeFlow
            .collectAsStateWithLifecycle()
        val prefetchState by com.example.core.StreamMetadataPrefetchManager.stateFlow
            .collectAsStateWithLifecycle()
        val savedRelayUrl by com.example.core.AppNetworkOptimizer.relayUrlFlow
            .collectAsStateWithLifecycle()
        val savedRelayMode by com.example.core.AppNetworkOptimizer.relayModeFlow
            .collectAsStateWithLifecycle()
        var relayInput by remember(showNetworkDialog, savedRelayUrl) { mutableStateOf(savedRelayUrl) }
        var relayTestResult by remember(showNetworkDialog) { mutableStateOf<Pair<Boolean, String>?>(null) }
        var isTestingRelay by remember(showNetworkDialog) { mutableStateOf(false) }
        var healthSummary by remember(showNetworkDialog) {
            mutableStateOf(com.example.data.extractor.HostHealthTracker.summaryText())
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showNetworkDialog = false },
            title = { Text("Rendimiento, Red y Protección") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    // --- Escudo AdBlocker Card ---
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (shieldState.adBlockerEnabled) {
                                Color(0xFF10B981).copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("adblock_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = null,
                                        tint = if (shieldState.adBlockerEnabled) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Escudo AdBlocker",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (shieldState.adBlockerEnabled) {
                                                "Activo · ${shieldState.totalBlockedCount} bloqueados"
                                            } else {
                                                "Desactivado temporalmente"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (shieldState.adBlockerEnabled) Color(0xFF6EE7B7) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = shieldState.adBlockerEnabled,
                                    onCheckedChange = { enabled ->
                                        com.example.core.ProtectionShieldManager.setAdBlockerEnabled(enabled)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF10B981)
                                    ),
                                    modifier = Modifier.testTag("adblock_master_switch")
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = !shieldState.adBlockerStrictMode,
                                    enabled = shieldState.adBlockerEnabled,
                                    onClick = {
                                        com.example.core.ProtectionShieldManager.setAdBlockerStrictMode(false)
                                    },
                                    label = { Text("Estándar") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF10B981),
                                        selectedLabelColor = Color(0xFF042F2E)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .testTag("adblock_mode_standard")
                                )
                                FilterChip(
                                    selected = shieldState.adBlockerStrictMode,
                                    enabled = shieldState.adBlockerEnabled,
                                    onClick = {
                                        com.example.core.ProtectionShieldManager.setAdBlockerStrictMode(true)
                                    },
                                    label = { Text("Estricto") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF10B981),
                                        selectedLabelColor = Color(0xFF042F2E)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .testTag("adblock_mode_strict")
                                )
                            }

                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "Anuncios/VAST: ${shieldState.blockedAdsCount}",
                                    "Popups: ${shieldState.blockedPopupsCount}",
                                    "Rastreadores: ${shieldState.blockedTrackersCount}"
                                ).forEach { counterText ->
                                    Surface(
                                        color = Color(0xFF10B981).copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.40f))
                                    ) {
                                        Text(
                                            text = counterText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF6EE7B7),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    com.example.core.ProtectionShieldManager.resetAdBlockerCounters()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .tvFocusRing()
                                    .testTag("adblock_reset_counters_button")
                            ) {
                                Text("Reiniciar contadores")
                            }
                        }
                    }

                    // --- Escudo Anti-reCAPTCHA Card ---
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = Color(0xFF06B6D4).copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("antirecaptcha_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(22.dp)
                                )
                                Column {
                                    Text(
                                        text = "Escudo Anti-reCAPTCHA",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Salto automático a espejos limpios y sesiones persistentes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Auto-salto a espejo limpio",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = shieldState.antiRecaptchaAutoJump,
                                    onCheckedChange = { enabled ->
                                        com.example.core.ProtectionShieldManager.setAntiRecaptchaAutoJump(enabled)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF0EA5E9)
                                    ),
                                    modifier = Modifier.testTag("antirecaptcha_autojump_switch")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Paso silencioso Cloudflare JS",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = shieldState.silentCloudflarePass,
                                    onCheckedChange = { enabled ->
                                        com.example.core.ProtectionShieldManager.setSilentCloudflarePass(enabled)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF0EA5E9)
                                    ),
                                    modifier = Modifier.testTag("antirecaptcha_silent_cf_switch")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Asistente IA Gemini anti-fallos",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Diagnostica bloqueos, repara cabeceras y busca espejos limpios sin CAPTCHA",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = shieldState.aiPlaybackRecoveryEnabled,
                                    onCheckedChange = { enabled ->
                                        com.example.core.ProtectionShieldManager.setAiPlaybackRecoveryEnabled(enabled)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF0EA5E9)
                                    ),
                                    modifier = Modifier.testTag("antirecaptcha_ai_recovery_switch")
                                )
                            }

                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "Captchas evitados: ${shieldState.captchasAvoidedCount}",
                                    "Rescates IA: ${shieldState.aiRecoveriesCount}",
                                    "Sesiones guardadas: ${shieldState.verifiedDomains.size}"
                                ).forEach { label ->
                                    Surface(
                                        color = Color(0xFF0EA5E9).copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(alpha = 0.40f))
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF38BDF8),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    com.example.core.ProtectionShieldManager.clearVerifiedSessions()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .tvFocusRing()
                                    .testTag("antirecaptcha_clear_sessions_button")
                            ) {
                                Text("Limpiar sesiones verificadas")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Velocidad Máxima y Carga Gráfica:",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        color = if (fastUiMode) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (fastUiMode) 2.dp else 1.dp,
                            color = if (fastUiMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fast_ui_mode_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Modo Ultra Rápido (Sin animaciones)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (fastUiMode) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Desactiva degradados, sombras y animaciones y aligera las portadas para respuesta instantánea.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = fastUiMode,
                                onCheckedChange = { enabled ->
                                    com.example.core.AppPerformanceManager.setFastUiMode(dialogContext, enabled)
                                },
                                modifier = Modifier.testTag("fast_ui_mode_switch")
                            )
                        }
                    }
                    com.example.core.AppPerformanceMode.entries.forEach { perf ->
                        val selected = currentPerfMode == perf
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    com.example.core.AppPerformanceManager.setMode(dialogContext, perf)
                                }
                                .tvFocusRing(shape = RoundedCornerShape(12.dp))
                                .testTag("perf_mode_${perf.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = perf.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = perf.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Consumo de Red y Velocidad de Streaming:",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    // --- Precarga de Metadatos de Video Card ---
                    val isDataSaverPaused = prefetchState.enabled &&
                        currentNetworkMode == com.example.core.NetworkDataMode.DATA_SAVER
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (prefetchState.enabled && !isDataSaverPaused) {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stream_prefetch_settings_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Bolt,
                                        contentDescription = null,
                                        tint = if (prefetchState.enabled && !isDataSaverPaused) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column {
                                        Text(
                                            text = stringResource(R.string.stream_prefetch_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = when {
                                                !prefetchState.enabled -> stringResource(R.string.stream_prefetch_status_disabled)
                                                isDataSaverPaused -> stringResource(R.string.stream_prefetch_status_paused_data_saver)
                                                prefetchState.prefetchedCount > 0 ->
                                                    "Activa · ${prefetchState.prefetchedCount} precargados"
                                                else -> stringResource(R.string.stream_prefetch_subtitle)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (prefetchState.enabled && !isDataSaverPaused) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                                Switch(
                                    checked = prefetchState.enabled,
                                    onCheckedChange = { enabled ->
                                        if (onToggleStreamPrefetch != null) {
                                            onToggleStreamPrefetch(enabled)
                                        } else {
                                            com.example.core.StreamMetadataPrefetchManager.setEnabled(enabled, dialogContext)
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("stream_prefetch_toggle_switch")
                                )
                            }

                            if (prefetchState.enabled) {
                                Text(
                                    text = stringResource(R.string.stream_prefetch_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val topSources = prefetchState.topFrequentSources
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (topSources.isEmpty()) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = stringResource(R.string.stream_prefetch_learning_sources),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else {
                                        topSources.forEach { stat ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.40f)
                                                )
                                            ) {
                                                Text(
                                                    text = "${stat.sourceName} (${stat.visitCount})",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (prefetchState.frequentSources.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        if (onResetFrequentSources != null) {
                                            onResetFrequentSources()
                                        } else {
                                            com.example.core.StreamMetadataPrefetchManager.clearVisitStats(dialogContext)
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .tvFocusRing()
                                        .testTag("stream_prefetch_reset_stats_button")
                                ) {
                                    Text(stringResource(R.string.stream_prefetch_reset_history))
                                }
                            }
                        }
                    }
                    com.example.core.NetworkDataMode.entries.forEach { mode ->
                        val selected = currentNetworkMode == mode
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onNetworkModeChange(mode)
                                    showNetworkDialog = false
                                }
                                .tvFocusRing(shape = RoundedCornerShape(12.dp))
                                .testTag("network_mode_${mode.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Motor Híbrido y Relay Opcional (Anti-Bloqueos):",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val tlsLabel = if (com.example.data.extractor.DefaultWebPageFetcher.isConscryptActive) {
                            "TLS 1.3 + DoH"
                        } else {
                            "TLS Sistema + DoH"
                        }
                        listOf(tlsLabel, "DoH Paralelo", "Proxy Local 127.0.0.1", "Sandbox JS").forEach { badge ->
                            Surface(
                                color = Color(0xFF10B981).copy(alpha = 0.14f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF6EE7B7),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = relayInput,
                        onValueChange = { relayInput = it },
                        label = { Text("URL Relay / Cloudflare Worker (Opcional)") },
                        placeholder = { Text("https://mi-worker.workers.dev/?url=") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("network_relay_url_input")
                    )

                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.example.core.RelayMode.entries.forEach { rMode ->
                            FilterChip(
                                selected = savedRelayMode == rMode,
                                onClick = {
                                    com.example.core.AppNetworkOptimizer.setRelayConfig(dialogContext, relayInput, rMode)
                                },
                                label = { Text(rMode.shortLabel) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier
                                    .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                    .testTag("network_relay_mode_${rMode.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                com.example.core.AppNetworkOptimizer.setRelayConfig(
                                    dialogContext,
                                    relayInput,
                                    savedRelayMode
                                )
                                if (relayInput.isBlank()) {
                                    relayTestResult = true to "Relay vacío: guardado como desactivado"
                                } else {
                                    isTestingRelay = true
                                    relayTestResult = null
                                    dialogScope.launch {
                                        val res = com.example.data.extractor.DefaultWebPageFetcher.testRelayConnection(relayInput)
                                        isTestingRelay = false
                                        relayTestResult = res
                                    }
                                }
                            },
                            enabled = !isTestingRelay,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("network_relay_test_button")
                        ) {
                            Text(if (isTestingRelay) "Probando..." else "Guardar y Probar")
                        }
                        OutlinedButton(
                            onClick = {
                                com.example.data.extractor.HostHealthTracker.clear()
                                com.example.data.extractor.ResilientDns.clearCache()
                                healthSummary = com.example.data.extractor.HostHealthTracker.summaryText()
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("network_clear_host_health_button")
                        ) {
                            Text("Limpiar salud")
                        }
                    }

                    relayTestResult?.let { (ok, msg) ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) Color(0xFF10B981) else MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = "Salud de servidores: $healthSummary",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { showNetworkDialog = false }) {
                    Text("Cerrar")
                }
            }
        )
    }
}

// Scrim inferior compartido por TODAS las tarjetas: antes cada póster creaba
// su propio Brush.verticalGradient en cada composición (shader nuevo por
// tarjeta y por recomposición, overdraw constante durante el scroll). Un
// solo Brush estático para toda la app.
private val PosterBottomScrim: Brush by lazy {
    Brush.verticalGradient(
        colors = listOf(
            Color.Transparent,
            Color.Transparent,
            Color.Black.copy(alpha = 0.72f)
        )
    )
}

@Composable
fun MediaPosterCard(
    item: CatalogMediaItem,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    onQuickPlay: (() -> Unit)? = null,
    verification: MediaVerificationInfo? = null
) {
    val sharedPerf = com.example.core.LocalUiPerformanceState.current
    val reducedGraphics = if (sharedPerf != null) {
        sharedPerf.reducedGraphics
    } else {
        val context = androidx.compose.ui.platform.LocalContext.current
        val perfMode by com.example.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
        remember(context, perfMode) {
            com.example.core.DevicePerformanceProfile.fromContext(context).reduceVisualEffects
        }
    }
    val isTv = sharedPerf?.isTv == true
    val sizeModifier = if (fillWidth) {
        modifier.fillMaxWidth()
    } else {
        modifier.width(136.dp)
    }

    var isFocused by remember(isTv) { mutableStateOf(false) }

    Surface(
        color = if (isTv && isFocused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isTv && isFocused) 3.dp else 1.dp,
            color = if (isTv && isFocused) Color.White else MaterialTheme.colorScheme.outline
        ),
        modifier = sizeModifier
            .then(
                if (isTv) {
                    Modifier
                        .onFocusChanged { isFocused = it.hasFocus }
                        .graphicsLayer {
                            val s = if (isFocused) 1.04f else 1f
                            scaleX = s
                            scaleY = s
                        }
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown &&
                                onQuickPlay != null &&
                                (keyEvent.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PLAY ||
                                    keyEvent.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                            ) {
                                onQuickPlay()
                                true
                            } else {
                                false
                            }
                        }
                } else {
                    Modifier
                }
            )
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("media_poster_${item.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val posterBackdropMod = if (reducedGraphics) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.25f),
                                MaterialTheme.colorScheme.surfaceVariant
                            )
                        )
                    )
            }
            Box(modifier = posterBackdropMod) {
                if (item.posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberPosterImageRequest(item.posterUrl),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = accentColor.copy(alpha = 0.7f),
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }

                if (!reducedGraphics) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PosterBottomScrim)
                    )
                } else if (item.year.isNotBlank() || onQuickPlay != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(34.dp)
                            .background(Color.Black.copy(alpha = 0.56f))
                    )
                }

                if (item.mediaType != MediaType.MOVIE) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = item.mediaType.displayLabel.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                val qualityBadgeText = verification?.let { v ->
                    v.qualityTier.shortBadge.ifBlank {
                        v.qualityLabel.substringBefore(" ·").trim().take(8)
                    }
                }.orEmpty().ifBlank { item.qualityHint }

                if (qualityBadgeText.isNotBlank()) {
                    val qualityBadgeColor = when (verification?.qualityTier) {
                        QualityTier.UHD_4K -> Color(0xFFD97706)
                        QualityTier.FHD_1080P -> Color(0xFF059669)
                        QualityTier.HD_720P, QualityTier.WEB_HD -> Color(0xFF0284C7)
                        QualityTier.CAM_LOW -> Color(0xFFEA580C)
                        QualityTier.SD_480P -> Color(0xFF6B7280)
                        else -> Color(0xFF0284C7)
                    }
                    Surface(
                        color = qualityBadgeColor.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .testTag("poster_quality_badge_${item.id}")
                    ) {
                        Text(
                            text = qualityBadgeText.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                if (item.year.isNotBlank()) {
                    Text(
                        text = item.year,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    )
                }

                if (onQuickPlay != null) {
                    if (isTv) {
                        // On Android TV, show a subtle non-focusable play indicator when focused so D-pad moves in 1 step per card
                        if (isFocused) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp)
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else {
                        IconButton(
                            onClick = onQuickPlay,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("poster_quick_play_${item.id}")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.92f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Reproducir ${item.title} directamente",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (verification != null) {
                    val statusColor = when (verification.completeness) {
                        CompletenessStatus.COMPLETE -> Color(0xFF10B981)
                        CompletenessStatus.INCOMPLETE -> Color(0xFFF59E0B)
                        CompletenessStatus.NO_STREAMS -> Color(0xFFEF4444)
                        CompletenessStatus.CHECKING -> MaterialTheme.colorScheme.primary
                        CompletenessStatus.UNVERIFIED -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val statusLabel = verification.completenessDetail.ifBlank { verification.completeness.label }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("poster_completeness_${item.id}")
                    ) {
                        when (verification.completeness) {
                            CompletenessStatus.CHECKING -> CircularProgressIndicator(
                                color = statusColor,
                                strokeWidth = 1.5.dp,
                                modifier = Modifier.size(12.dp)
                            )
                            CompletenessStatus.COMPLETE -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Completa",
                                tint = statusColor,
                                modifier = Modifier.size(13.dp)
                            )
                            CompletenessStatus.INCOMPLETE -> Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = "Incompleta",
                                tint = statusColor,
                                modifier = Modifier.size(13.dp)
                            )
                            CompletenessStatus.NO_STREAMS -> Icon(
                                imageVector = Icons.Rounded.LinkOff,
                                contentDescription = "Sin enlaces",
                                tint = statusColor,
                                modifier = Modifier.size(13.dp)
                            )
                            CompletenessStatus.UNVERIFIED -> Unit
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PresetProviderCard(
    provider: PresetStreamingProvider,
    isEnabled: Boolean,
    onToggleEnabled: () -> Unit,
    onInspect: () -> Unit,
    healthRecord: com.example.core.SourceHealthRecord? = null,
    modifier: Modifier = Modifier
) {
    val sharedPerf = com.example.core.LocalUiPerformanceState.current
    val reducedGraphics = if (sharedPerf != null) {
        sharedPerf.reducedGraphics
    } else {
        val context = androidx.compose.ui.platform.LocalContext.current
        val perfMode by com.example.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
        remember(context, perfMode) {
            com.example.core.DevicePerformanceProfile.fromContext(context).reduceVisualEffects
        }
    }
    val accent = remember(provider.accentHex) { parseHexColor(provider.accentHex, Color(0xFF9D34FF)) }
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = when {
        isFocused -> Color.White
        isEnabled -> accent.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outline
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(width = if (isFocused) 2.5.dp else 1.dp, color = borderColor),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { isFocused = it.hasFocus }
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = isEnabled, onClick = onInspect)
            .testTag("preset_provider_card_${provider.id}")
    ) {
        val rowBgModifier = if (reducedGraphics) {
            Modifier.fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            accent.copy(alpha = if (isEnabled) 0.16f else 0.05f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
        }
        Row(
            modifier = rowBgModifier
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.22f))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            ) {
                Text(
                    text = provider.name.take(1).uppercase(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = provider.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = provider.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (!isEnabled) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = "Desactivado",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                if (healthRecord != null && healthRecord.status != com.example.core.SourceHealthStatus.UNKNOWN) {
                    Spacer(modifier = Modifier.height(3.dp))
                    val (badgeColor, badgeLabel) = when (healthRecord.status) {
                        com.example.core.SourceHealthStatus.ONLINE ->
                            Color(0xFF10B981) to if (healthRecord.latencyMs > 0L) "Activa · ${healthRecord.latencyMs}ms" else "Activa"
                        com.example.core.SourceHealthStatus.REPAIRED ->
                            MaterialTheme.colorScheme.tertiary to (healthRecord.note.ifBlank { "Espejo reparado" })
                        com.example.core.SourceHealthStatus.CAPTCHA ->
                            Color(0xFFF59E0B) to "Captcha / Protegida"
                        com.example.core.SourceHealthStatus.DEAD ->
                            MaterialTheme.colorScheme.error to "Caída"
                        com.example.core.SourceHealthStatus.UNKNOWN ->
                            MaterialTheme.colorScheme.onSurfaceVariant to ""
                    }
                    Surface(
                        color = badgeColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = provider.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Switch(
                checked = isEnabled,
                onCheckedChange = { onToggleEnabled() },
                colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .tvFocusRing(shape = CircleShape)
                    .semantics {
                        contentDescription = if (isEnabled) {
                            "Desactivar ${provider.name}"
                        } else {
                            "Activar ${provider.name}"
                        }
                    }
                    .testTag("preset_provider_switch_${provider.id}")
            )
        }
    }
}

@Composable
fun CustomSourceCard(
    source: StreamingSource,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    onToggleEnabled: (() -> Unit)? = null
) {
    val sharedPerf = com.example.core.LocalUiPerformanceState.current
    val reducedGraphics = if (sharedPerf != null) {
        sharedPerf.reducedGraphics
    } else {
        val context = androidx.compose.ui.platform.LocalContext.current
        val perfMode by com.example.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
        remember(context, perfMode) {
            com.example.core.DevicePerformanceProfile.fromContext(context).reduceVisualEffects
        }
    }
    val accent = remember(source.accentHex) { parseHexColor(source.accentHex, Color(0xFF9D34FF)) }
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = when {
        isFocused -> Color.White
        isEnabled -> accent.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outline
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isFocused) 2.5.dp else 1.dp,
            color = borderColor
        ),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { isFocused = it.hasFocus }
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = isEnabled, onClick = onOpen)
            .testTag("custom_source_card_${source.id}")
    ) {
        val rowBgModifier = if (reducedGraphics) {
            Modifier.fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            accent.copy(alpha = if (isEnabled) 0.16f else 0.05f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
        }
        Row(
            modifier = rowBgModifier
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (isEnabled) 0.24f else 0.10f))
                    .border(
                        1.dp,
                        accent.copy(alpha = if (isEnabled) 0.6f else 0.28f),
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Text(
                    text = source.name.take(1).uppercase().ifEmpty { "S" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isEnabled) Color.White else Color.White.copy(alpha = 0.6f)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = source.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (source.useDesktopMode) {
                        Icon(
                            imageVector = Icons.Rounded.DesktopWindows,
                            contentDescription = "Modo escritorio",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (!isEnabled) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = "Desactivado",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${source.category} · ${extractDomainLabel(source.url)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (source.itemSelector.isNotBlank()) {
                    Text(
                        text = "Selector: ${source.itemSelector}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (onToggleEnabled != null) {
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { onToggleEnabled() },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .tvFocusRing(shape = CircleShape)
                        .semantics {
                            contentDescription = if (isEnabled) {
                                "Desactivar ${source.name}"
                            } else {
                                "Activar ${source.name}"
                            }
                        }
                        .testTag("custom_source_switch_${source.id}")
                )
            }
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (source.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                    contentDescription = if (source.isFavorite) "Quitar de favoritos" else "Marcar favorito",
                    tint = if (source.isFavorite) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onEdit,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Editar sitio",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Eliminar sitio",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                )
            }
        }
    }
}

@Composable
fun BookmarkCard(
    bookmark: ContentBookmark,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleWatched: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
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
            .testTag("bookmark_card_${bookmark.id}")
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
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bookmark.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (bookmark.isWatched) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = bookmark.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = bookmark.sourceName.ifBlank { extractDomainLabel(bookmark.url) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (bookmark.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = bookmark.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleWatched,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (bookmark.isWatched) Icons.Rounded.CheckCircle else Icons.Outlined.CheckCircle,
                            contentDescription = if (bookmark.isWatched) "Marcar como pendiente" else "Marcar como visto",
                            tint = if (bookmark.isWatched) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (bookmark.isFavorite) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (bookmark.isFavorite) "Quitar de favoritos" else "Destacar marcador",
                            tint = if (bookmark.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Editar marcador",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Eliminar marcador",
                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MinimalEmptyState(
    icon: ImageVector = Icons.Rounded.Language,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ShimmerPosterRow(
    count: Int = 5,
    modifier: Modifier = Modifier
) {
    val placeholderColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(count) {
            Column(
                modifier = Modifier
                    .width(136.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .background(placeholderColor)
                )
                Box(
                    modifier = Modifier
                        .padding(10.dp)
                        .fillMaxWidth(0.78f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(placeholderColor)
                )
            }
        }
    }
}

@Composable
fun ShimmerLoadingGrid(
    columns: Int = 3,
    rows: Int = 2,
    modifier: Modifier = Modifier
) {
    val placeholderColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                repeat(columns) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(2f / 3f)
                            .clip(MaterialTheme.shapes.medium)
                            .background(placeholderColor)
                            .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                    )
                }
            }
        }
    }
}
