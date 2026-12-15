package com.streamnext.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.extractor.SiteChallengeException
import com.streamnext.app.data.extractor.UniversalCatalogResolver
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.SiteVerificationRequest

private enum class CoverageFilterTab(val label: String) {
    ALL("Todos"),
    HITS("Con resultados"),
    CLOUDFLARE("Cloudflare"),
    FAILED("Sin conexión"),
    EMPTY("Vacíos")
}

@Composable
fun SiteCoverageStatusDialog(
    query: String,
    providerResults: List<ProviderSearchResult>,
    onRetryProvider: (String) -> Unit,
    onSearchInWebView: (ProviderSearchResult) -> Unit,
    onDismiss: () -> Unit,
    challengeProviders: List<SiteVerificationRequest> = emptyList(),
    onVerifySite: (SiteVerificationRequest) -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(CoverageFilterTab.ALL) }

    val cloudflareCount = remember(providerResults) {
        providerResults.count { (it.state as? ProviderSearchItemState.Error)?.error is SiteChallengeException }
    }
    val hitsCount = remember(providerResults) {
        providerResults.count { (it.state as? ProviderSearchItemState.Success)?.results?.isNotEmpty() == true }
    }
    val failedCount = remember(providerResults) {
        providerResults.count {
            val err = (it.state as? ProviderSearchItemState.Error)?.error
            err != null && err !is SiteChallengeException
        }
    }
    val emptyCount = remember(providerResults) {
        providerResults.count { (it.state as? ProviderSearchItemState.Success)?.results?.isEmpty() == true }
    }

    val filtered = remember(providerResults, selectedTab) {
        val base = when (selectedTab) {
            CoverageFilterTab.ALL -> providerResults
            CoverageFilterTab.HITS -> providerResults.filter {
                (it.state as? ProviderSearchItemState.Success)?.results?.isNotEmpty() == true
            }
            CoverageFilterTab.CLOUDFLARE -> providerResults.filter {
                (it.state as? ProviderSearchItemState.Error)?.error is SiteChallengeException
            }
            CoverageFilterTab.FAILED -> providerResults.filter {
                val err = (it.state as? ProviderSearchItemState.Error)?.error
                err != null && err !is SiteChallengeException
            }
            CoverageFilterTab.EMPTY -> providerResults.filter {
                (it.state as? ProviderSearchItemState.Success)?.results?.isEmpty() == true
            }
        }
        base.sortedBy { pr ->
            when (val st = pr.state) {
                is ProviderSearchItemState.Error -> if (st.error is SiteChallengeException) 0 else 2
                is ProviderSearchItemState.Success -> if (st.results.isNotEmpty()) 1 else 3
                is ProviderSearchItemState.Loading -> 4
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("site_coverage_status_dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Estado de sitios (${providerResults.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Búsqueda: \"$query\" · Abre cualquier sitio bloqueado en WebView sin anuncios",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTab == CoverageFilterTab.ALL,
                        onClick = { selectedTab = CoverageFilterTab.ALL },
                        label = { Text("Todos (${providerResults.size})") }
                    )
                    FilterChip(
                        selected = selectedTab == CoverageFilterTab.HITS,
                        onClick = { selectedTab = CoverageFilterTab.HITS },
                        label = { Text("Activos ($hitsCount)") }
                    )
                    FilterChip(
                        selected = selectedTab == CoverageFilterTab.CLOUDFLARE,
                        onClick = { selectedTab = CoverageFilterTab.CLOUDFLARE },
                        label = { Text("Cloudflare ($cloudflareCount)") }
                    )
                    FilterChip(
                        selected = selectedTab == CoverageFilterTab.FAILED,
                        onClick = { selectedTab = CoverageFilterTab.FAILED },
                        label = { Text("Sin conexión ($failedCount)") }
                    )
                    FilterChip(
                        selected = selectedTab == CoverageFilterTab.EMPTY,
                        onClick = { selectedTab = CoverageFilterTab.EMPTY },
                        label = { Text("Sin resultados ($emptyCount)") }
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = filtered,
                        key = { "cov_${it.sourceId}" }
                    ) { pr ->
                        val isUniversal = pr.sourceId == UniversalCatalogResolver.UNIVERSAL_SOURCE_ID
                        val err = (pr.state as? ProviderSearchItemState.Error)?.error
                        val isChallenge = err is SiteChallengeException
                        val (statusText, statusColor) = when (val st = pr.state) {
                            is ProviderSearchItemState.Loading -> "Buscando..." to MaterialTheme.colorScheme.primary
                            is ProviderSearchItemState.Success -> {
                                if (st.results.isNotEmpty()) {
                                    "${st.results.size} resultados" to Color(0xFF10B981)
                                } else {
                                    "Sin coincidencias" to MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            }
                            is ProviderSearchItemState.Error -> {
                                if (isChallenge) {
                                    "Cloudflare / Verificación" to Color(0xFFF59E0B)
                                } else {
                                    "Sin conexión / Timeout" to MaterialTheme.colorScheme.error
                                }
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    when (pr.state) {
                                        is ProviderSearchItemState.Loading -> CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        is ProviderSearchItemState.Success -> Icon(
                                            imageVector = if (isUniversal) Icons.Rounded.Public else Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        is ProviderSearchItemState.Error -> Icon(
                                            imageVector = if (isChallenge) Icons.Rounded.Security else Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pr.sourceName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRetryProvider(pr.sourceId) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = "Reintentar ${pr.sourceName}",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                val challengeReq = challengeProviders.firstOrNull { it.sourceId == pr.sourceId }
                                if (challengeReq != null) {
                                    OutlinedButton(
                                        onClick = {
                                            onDismiss()
                                            onVerifySite(challengeReq)
                                        },
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("verify_site_chip_${challengeReq.sourceId}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Security,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Verificar ${challengeReq.sourceName}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (!isUniversal && pr.sourceUrl.startsWith("http", ignoreCase = true)) {
                                    OutlinedButton(
                                        onClick = { onSearchInWebView(pr) },
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("coverage_webview_${pr.sourceId}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Language,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isChallenge) {
                                                "Desbloquear y buscar en WebView"
                                            } else {
                                                "Buscar en WebView"
                                            },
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        }
    )
}
