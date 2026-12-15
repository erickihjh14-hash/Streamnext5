package com.streamnext.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Whatsapp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamnext.app.R
import com.streamnext.app.core.SourceHealthState
import com.streamnext.app.data.addons.AddonInstallState
import com.streamnext.app.data.addons.ExternalAddonConfig
import com.streamnext.app.data.addons.ExternalAddonType
import com.streamnext.app.data.addons.PresetExternalAddons
import com.streamnext.app.ui.theme.EmeraldAccent

/**
 * Panel compacto de Centro de Salud y Auto-Reparación de Espejos en la pestaña Sitios Web.
 */
@Composable
fun SourceHealthScannerCard(
    healthState: SourceHealthState,
    onScanAndRepair: () -> Unit,
    onToggleHideDead: (Boolean) -> Unit,
    onToggleAutoScanOnStartup: (Boolean) -> Unit = {},
    streamPrefetchEnabled: Boolean = true,
    onToggleStreamPrefetch: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.42f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("sources_health_scanner_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HealthAndSafety,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Escáner de Salud y Espejos",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (healthState.isScanning) {
                            "Analizando proveedores (${healthState.scannedCount}/${healthState.totalCount})..."
                        } else if (healthState.records.isEmpty()) {
                            "Repara dominios caídos a espejos vivos y oculta fuentes sin respuesta"
                        } else {
                            "${healthState.onlineCount} activas · ${healthState.repairedCount} reparadas · ${healthState.deadCount} caídas"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (healthState.isScanning && healthState.totalCount > 0) {
                LinearProgressIndicator(
                    progress = {
                        (healthState.scannedCount.toFloat() / healthState.totalCount.toFloat()).coerceIn(0f, 1f)
                    },
                    color = MaterialTheme.colorScheme.tertiary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            }

            if (healthState.records.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HealthMetricChip(
                        label = "Activas",
                        count = healthState.onlineCount,
                        tint = EmeraldAccent,
                        modifier = Modifier.weight(1f)
                    )
                    HealthMetricChip(
                        label = "Reparadas",
                        count = healthState.repairedCount,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                    HealthMetricChip(
                        label = "Caídas",
                        count = healthState.deadCount,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onScanAndRepair,
                    enabled = !healthState.isScanning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = Color(0xFF041418)
                    ),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("sources_scan_repair_button")
                ) {
                    if (healthState.isScanning) {
                        CircularProgressIndicator(
                            color = Color(0xFF041418),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (healthState.isScanning) "Escaneando..." else "Escanear y Reparar",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilterChip(
                    selected = healthState.hideDeadSources,
                    onClick = { onToggleHideDead(!healthState.hideDeadSources) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (healthState.hideDeadSources) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (healthState.hideDeadSources) "Caídas ocultas" else "Mostrar caídas",
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldAccent.copy(alpha = 0.22f),
                        selectedLabelColor = EmeraldAccent,
                        selectedLeadingIconColor = EmeraldAccent
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("sources_toggle_hide_dead_chip")
                )
            }

            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = healthState.autoScanOnStartup,
                    onClick = { onToggleAutoScanOnStartup(!healthState.autoScanOnStartup) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (healthState.autoScanOnStartup) "Auto-reparar al abrir: ON" else "Auto-reparar al abrir: OFF",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f),
                        selectedLabelColor = MaterialTheme.colorScheme.tertiary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.tertiary
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("sources_toggle_auto_startup_chip")
                )
                FilterChip(
                    selected = streamPrefetchEnabled,
                    onClick = { onToggleStreamPrefetch(!streamPrefetchEnabled) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(
                                if (streamPrefetchEnabled) R.string.stream_prefetch_chip_on else R.string.stream_prefetch_chip_off
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldAccent.copy(alpha = 0.22f),
                        selectedLabelColor = EmeraldAccent,
                        selectedLeadingIconColor = EmeraldAccent
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("sources_toggle_stream_prefetch_chip")
                )
                if (healthState.lastScanAtMs > 0L && !healthState.isScanning) {
                    val lastScanLabel = remember(healthState.lastScanAtMs) {
                        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(healthState.lastScanAtMs))
                    }
                    Text(
                        text = "Último: $lastScanLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }
            }

            // Canal de soporte (plan punto 4): reportes de fallos, fuentes
            // caídas y sugerencias sin salir de la app.
            val supportContext = LocalContext.current
            OutlinedButton(
                onClick = {
                    runCatching {
                        supportContext.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_ISSUES_URL))
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
            ) {
                Icon(
                    imageVector = Icons.Rounded.SupportAgent,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Soporte: reportar fallo o fuente caída",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Soporte directo por WhatsApp (canal oficial de difusión).
            OutlinedButton(
                onClick = {
                    runCatching {
                        supportContext.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_WHATSAPP_URL))
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
                    .testTag("sources_support_whatsapp_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Whatsapp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Escribir por WhatsApp",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private const val SUPPORT_ISSUES_URL =
    "https://github.com/erickihjh14-hash/Streamnext5/issues"

private const val SUPPORT_WHATSAPP_URL = "https://wa.me/528143365194"

@Composable
private fun HealthMetricChip(
    label: String,
    count: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tint
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/**
 * Pestaña modular de Addons JSON (protocolo Stremio manifest.json), catálogos JSON y listas M3U.
 */
@Composable
fun ExternalAddonsHubContent(
    addons: List<ExternalAddonConfig>,
    installState: AddonInstallState,
    onInstallAddon: (String) -> Unit,
    onToggleAddon: (String, Boolean) -> Unit,
    onRemoveAddon: (String) -> Unit,
    onInspectAddon: (sourceId: String, sourceName: String) -> Unit,
    onClearInstallState: () -> Unit,
    modifier: Modifier = Modifier
) {
    var urlInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Instalar Addon JSON o Lista M3U",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Compatible con manifest.json (Stremio), catálogos JSON y listas .m3u / .m3u8 con enlaces directos.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            if (installState !is AddonInstallState.Idle) onClearInstallState()
                        },
                        placeholder = { Text("https://mi-addon.com/manifest.json o lista.m3u") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("addon_url_input")
                    )

                    when (installState) {
                        is AddonInstallState.Success -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = EmeraldAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = installState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmeraldAccent
                                )
                            }
                        }
                        is AddonInstallState.Error -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = installState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        else -> Unit
                    }

                    Button(
                        onClick = {
                            onInstallAddon(urlInput)
                            if (urlInput.isNotBlank()) urlInput = ""
                        },
                        enabled = installState !is AddonInstallState.Validating && urlInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = Color(0xFF041418)
                        ),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusRing(shape = MaterialTheme.shapes.small)
                            .testTag("addon_install_button")
                    ) {
                        if (installState is AddonInstallState.Validating) {
                            CircularProgressIndicator(
                                color = Color(0xFF041418),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Validando addon...", fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(Icons.Rounded.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Validar e Instalar", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // v1.5: catálogo de addons OPCIONALES verificados. No se instalan
        // solos: el usuario elige. Al tocar Instalar se valida el manifest
        // en vivo (mismo flujo que pegar la URL a mano) y queda como un
        // addon normal, desinstalable desde su tarjeta.
        val installedManifests = addons.map { it.manifestUrl.lowercase().trimEnd('/') }.toSet()
        val catalogAvailable = PresetExternalAddons.catalogAddons.filter {
            it.manifestUrl.lowercase().trimEnd('/') !in installedManifests
        }
        if (catalogAvailable.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Catálogo de addons verificados (${catalogAvailable.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Fuentes y listas comprobadas en vivo. Instala solo las que quieras usar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(catalogAvailable, key = { "catalog_${it.id}" }) { catalogAddon ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .testTag("addon_catalog_card_${catalogAddon.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = catalogAddon.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (catalogAddon.description.isNotBlank()) {
                                Text(
                                    text = catalogAddon.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Button(
                            onClick = { onInstallAddon(catalogAddon.manifestUrl) },
                            enabled = installState !is AddonInstallState.Validating,
                            modifier = Modifier.testTag("addon_catalog_install_${catalogAddon.id}")
                        ) {
                            Text("Instalar")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Addons y listas instaladas (${addons.size})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        if (addons.isEmpty()) {
            item {
                MinimalEmptyState(
                    icon = Icons.Rounded.Extension,
                    title = "Sin addons externos todavía",
                    subtitle = "Pega arriba la URL de cualquier manifest.json de Stremio, catálogo JSON o lista M3U. Aparecerán automáticamente en Inicio, Búsqueda Global y Respaldo de Reproducción."
                )
            }
        } else {
            items(addons, key = { it.id }) { addon ->
                ExternalAddonCard(
                    addon = addon,
                    onToggle = { enabled -> onToggleAddon(addon.id, enabled) },
                    onInspect = { onInspectAddon(addon.descriptorSourceId, addon.name) },
                    onRemove = { onRemoveAddon(addon.id) }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun ExternalAddonCard(
    addon: ExternalAddonConfig,
    onToggle: (Boolean) -> Unit,
    onInspect: () -> Unit,
    onRemove: () -> Unit
) {
    val badgeColor = when (addon.type) {
        ExternalAddonType.STREMIO_JSON -> MaterialTheme.colorScheme.tertiary
        ExternalAddonType.M3U_PLAYLIST -> EmeraldAccent
        ExternalAddonType.SIMPLE_JSON -> MaterialTheme.colorScheme.primary
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (addon.enabled) badgeColor.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = addon.enabled, onClick = onInspect)
            .testTag("external_addon_card_${addon.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeColor.copy(alpha = 0.2f))
                    .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Extension,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = addon.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = badgeColor.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = addon.type.badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (addon.description.isNotBlank()) {
                    Text(
                        text = addon.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val capabilities = buildList {
                    if (addon.supportsCatalog) add("Catálogo")
                    if (addon.supportsSearch) add("Búsqueda")
                    if (addon.supportsMeta) add("Episodios")
                    if (addon.supportsStreams) add("Streams")
                }.joinToString(" · ")
                Text(
                    text = "$capabilities · v${addon.version}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .size(48.dp)
                    .tvFocusRing(shape = CircleShape)
                    .testTag("external_addon_delete_${addon.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Eliminar addon",
                    tint = MaterialTheme.colorScheme.error
                )
            }

            Switch(
                checked = addon.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedTrackColor = badgeColor)
            )
        }
    }
}
