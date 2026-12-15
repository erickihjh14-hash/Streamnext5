package com.streamnext.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.model.BookmarkCategory
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCategory
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.model.UrlValidator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceEditorSheet(
    initialSource: StreamingSource?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        url: String,
        category: String,
        description: String,
        accentHex: String,
        isFavorite: Boolean,
        useDesktopMode: Boolean,
        itemSelector: String,
        titleSelector: String,
        posterSelector: String,
        linkSelector: String
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var name by remember(initialSource) { mutableStateOf(initialSource?.name ?: "") }
    var url by remember(initialSource) { mutableStateOf(initialSource?.url ?: "") }
    var category by remember(initialSource) {
        mutableStateOf(initialSource?.category ?: SourceCategory.MOVIES.label)
    }
    var description by remember(initialSource) { mutableStateOf(initialSource?.description ?: "") }
    var accentHex by remember(initialSource) {
        mutableStateOf(initialSource?.accentHex ?: PresetSources.accentPalette.first())
    }
    var isFavorite by remember(initialSource) { mutableStateOf(initialSource?.isFavorite ?: false) }
    var useDesktopMode by remember(initialSource) {
        mutableStateOf(initialSource?.useDesktopMode ?: true)
    }
    var itemSelector by remember(initialSource) { mutableStateOf(initialSource?.itemSelector ?: "") }
    var titleSelector by remember(initialSource) { mutableStateOf(initialSource?.titleSelector ?: "") }
    var posterSelector by remember(initialSource) { mutableStateOf(initialSource?.posterSelector ?: "") }
    var linkSelector by remember(initialSource) { mutableStateOf(initialSource?.linkSelector ?: "") }
    var showAdvancedSelectors by remember(initialSource) {
        mutableStateOf(!initialSource?.itemSelector.isNullOrBlank())
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (initialSource == null) "Agregar repositorio web" else "Editar repositorio web",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "Andromeda extraerá automáticamente las películas, series y streams de esta web (o playlist .m3u / .m3u8).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (initialSource == null && PresetSources.popularQuickAddSites.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Sitios populares (1 toque)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PresetSources.popularQuickAddSites.forEach { suggestion ->
                            val isSelected = url.equals(suggestion.url, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    name = suggestion.name
                                    url = suggestion.url
                                    category = suggestion.category
                                    description = suggestion.description
                                    accentHex = suggestion.accentHex
                                    validationError = null
                                },
                                label = { Text(suggestion.name) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.testTag("quick_add_site_${suggestion.id}")
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = {
                    if (it.length <= 60) name = it
                    validationError = null
                },
                label = { Text("Nombre del repositorio") },
                placeholder = { Text("Ej. Cine clásico, PelisWeb, Mi Lista M3U") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("source_name_input")
            )

            OutlinedTextField(
                value = url,
                onValueChange = {
                    if (it.length <= 500) url = it
                    validationError = null
                },
                label = { Text("URL del sitio web o playlist") },
                placeholder = { Text("https://ejemplo.com/peliculas") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("source_url_input")
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Categoría",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SourceCategory.entries.forEach { entry ->
                        val selected = category == entry.label
                        FilterChip(
                            selected = selected,
                            onClick = { category = entry.label },
                            label = { Text(entry.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            OutlinedTextField(
                value = description,
                onValueChange = { if (it.length <= 200) description = it },
                label = { Text("Descripción (opcional)") },
                placeholder = { Text("Idioma, tipo de catálogo o notas") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Color distintivo",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PresetSources.accentPalette.forEach { hex ->
                        val color = parseHexColor(hex)
                        val selected = accentHex.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(color)
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable { accentHex = hex }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fijar en favoritos",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Aparece primero en el catálogo principal",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isFavorite,
                    onCheckedChange = { isFavorite = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cabeceras de escritorio",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Solicita el catálogo completo para PC",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = useDesktopMode,
                    onCheckedChange = { useDesktopMode = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary)
                )
            }

            TextButton(
                onClick = { showAdvancedSelectors = !showAdvancedSelectors },
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(
                    text = if (showAdvancedSelectors) "Ocultar selectores CSS" else "Selectores CSS personalizados (opcional)",
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (showAdvancedSelectors) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = itemSelector,
                        onValueChange = { if (it.length <= 120) itemSelector = it },
                        label = { Text("Selector de tarjeta (ej. article.movie)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = titleSelector,
                        onValueChange = { if (it.length <= 120) titleSelector = it },
                        label = { Text("Selector de título (ej. h2.title)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = posterSelector,
                        onValueChange = { if (it.length <= 120) posterSelector = it },
                        label = { Text("Selector de póster (ej. img)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = linkSelector,
                        onValueChange = { if (it.length <= 120) linkSelector = it },
                        label = { Text("Selector de enlace (ej. a)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancelar")
                }
                Button(
                    onClick = {
                        val cleanName = name.trim()
                        val normalizedUrl = UrlValidator.normalizeAndValidate(url)
                        when {
                            cleanName.isEmpty() -> validationError = "Escribe un nombre para el repositorio."
                            normalizedUrl == null -> validationError = "Ingresa una URL válida (ej. https://sitio.com)."
                            else -> onSave(
                                cleanName,
                                normalizedUrl,
                                category,
                                description.trim(),
                                accentHex,
                                isFavorite,
                                useDesktopMode,
                                itemSelector.trim(),
                                titleSelector.trim(),
                                posterSelector.trim(),
                                linkSelector.trim()
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_source_button")
                ) {
                    Text(if (initialSource == null) "Guardar y extraer" else "Actualizar")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarkEditorSheet(
    initialBookmark: ContentBookmark?,
    prefillTitle: String = "",
    prefillUrl: String = "",
    prefillSourceName: String = "",
    prefillPosterUrl: String = "",
    prefillMediaType: String = MediaType.MOVIE.wireValue,
    availableSourceNames: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        url: String,
        sourceName: String,
        posterUrl: String,
        mediaType: String,
        category: String,
        notes: String,
        isFavorite: Boolean
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var title by remember(initialBookmark, prefillTitle) {
        mutableStateOf(initialBookmark?.title ?: prefillTitle)
    }
    var url by remember(initialBookmark, prefillUrl) {
        mutableStateOf(initialBookmark?.url ?: prefillUrl)
    }
    var sourceName by remember(initialBookmark, prefillSourceName) {
        mutableStateOf(initialBookmark?.sourceName ?: prefillSourceName)
    }
    var posterUrl by remember(initialBookmark, prefillPosterUrl) {
        mutableStateOf(initialBookmark?.posterUrl ?: prefillPosterUrl)
    }
    var mediaType by remember(initialBookmark, prefillMediaType) {
        mutableStateOf(initialBookmark?.mediaType ?: prefillMediaType)
    }
    var category by remember(initialBookmark) {
        mutableStateOf(initialBookmark?.category ?: BookmarkCategory.WATCHLIST.label)
    }
    var notes by remember(initialBookmark) { mutableStateOf(initialBookmark?.notes ?: "") }
    var isFavorite by remember(initialBookmark) { mutableStateOf(initialBookmark?.isFavorite ?: false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (initialBookmark == null) "Nuevo marcador" else "Editar marcador",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = title,
                onValueChange = {
                    if (it.length <= 120) title = it
                    validationError = null
                },
                label = { Text("Título del contenido") },
                placeholder = { Text("Ej. Película, Serie o Canal") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bookmark_title_input")
            )

            OutlinedTextField(
                value = url,
                onValueChange = {
                    if (it.length <= 500) url = it
                    validationError = null
                },
                label = { Text("Enlace de ficha o stream (URL)") },
                placeholder = { Text("https://...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bookmark_url_input")
            )

            OutlinedTextField(
                value = sourceName,
                onValueChange = { if (it.length <= 60) sourceName = it },
                label = { Text("Repositorio o fuente (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (availableSourceNames.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableSourceNames.distinct().take(10).forEach { candidate ->
                        FilterChip(
                            selected = sourceName.equals(candidate, ignoreCase = true),
                            onClick = { sourceName = candidate },
                            label = { Text(candidate) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Tipo",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaType.entries.forEach { mt ->
                        FilterChip(
                            selected = mediaType == mt.wireValue,
                            onClick = { mediaType = mt.wireValue },
                            label = { Text(mt.displayLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Lista / Categoría",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BookmarkCategory.entries.forEach { entry ->
                        val selected = category == entry.label
                        FilterChip(
                            selected = selected,
                            onClick = { category = entry.label },
                            label = { Text(entry.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { if (it.length <= 300) notes = it },
                label = { Text("Notas o episodio (opcional)") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Destacar en favoritos",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Acceso rápido desde el inicio",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isFavorite,
                    onCheckedChange = { isFavorite = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary)
                )
            }

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancelar")
                }
                Button(
                    onClick = {
                        val cleanTitle = title.trim()
                        val normalizedUrl = UrlValidator.normalizeAndValidate(url)
                        val cleanPoster = posterUrl.trim().let { p ->
                            if (p.isBlank()) "" else UrlValidator.normalizeAndValidate(p) ?: ""
                        }
                        when {
                            cleanTitle.isEmpty() -> validationError = "Escribe un título para el marcador."
                            normalizedUrl == null -> validationError = "Ingresa un enlace válido (https://...)."
                            else -> onSave(
                                cleanTitle,
                                normalizedUrl,
                                sourceName.trim().ifEmpty { extractDomainLabel(normalizedUrl) },
                                cleanPoster,
                                mediaType,
                                category,
                                notes.trim(),
                                isFavorite
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_bookmark_button")
                ) {
                    Text(if (initialBookmark == null) "Guardar marcador" else "Actualizar")
                }
            }
        }
    }
}
