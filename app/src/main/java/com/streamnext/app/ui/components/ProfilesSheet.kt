package com.streamnext.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamnext.app.features.ProfileManager
import com.streamnext.app.ui.viewmodel.CineHubViewModel

/**
 * Gestión de perfiles locales (función 4): crear, cambiar, poner PIN y marcar
 * modo niños. El perfil activo decide el espacio de "continuar viendo" y, si
 * es infantil, filtra el catálogo a contenido familiar.
 */
@Composable
fun ProfilesSheet(
    viewModel: CineHubViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember { ProfileManager.get(context) }
    val activeId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var profiles by remember { mutableStateOf(manager.listProfiles()) }
    var newName by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var newIsKids by remember { mutableStateOf(false) }
    var pinPromptFor by remember { mutableStateOf<String?>(null) }
    var pinAttempt by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        profiles = manager.listProfiles()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Perfiles",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Cada perfil tiene su propio «continuar viendo».",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (profiles.isEmpty()) {
                Text(
                    text = "Todavía no hay perfiles. Crea el primero para separar " +
                        "el historial (por ejemplo, uno infantil).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            profiles.forEach { profile ->
                val isActive = profile.id == activeId
                Surface(
                    color = if (isActive) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .testTag("profile_row_${profile.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = profile.name + if (profile.kids) " · niños" else "",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (profile.hasPin) "Con PIN" else "Sin PIN",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isActive) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Perfil activo",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            TextButton(
                                onClick = {
                                    if (profile.hasPin) {
                                        pinPromptFor = profile.id
                                        pinAttempt = ""
                                    } else {
                                        viewModel.selectProfile(profile.id)
                                        message = "Perfil activo: ${profile.name}"
                                    }
                                },
                                modifier = Modifier.testTag("profile_select_${profile.id}")
                            ) { Text("Usar") }
                        }
                        TextButton(
                            onClick = {
                                viewModel.deleteProfile(profile.id)
                                refresh()
                                message = "Perfil eliminado"
                            }
                        ) { Text("Eliminar") }
                    }
                }
            }

            Text(
                text = "Nuevo perfil",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("Nombre") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_name_field")
            )
            OutlinedTextField(
                value = newPin,
                onValueChange = { newPin = it },
                label = { Text("PIN (opcional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_pin_field")
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Switch(
                    checked = newIsKids,
                    onCheckedChange = { newIsKids = it },
                    modifier = Modifier.testTag("profile_kids_switch")
                )
                Text(
                    text = "Modo niños (solo catálogo familiar)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Button(
                onClick = {
                    if (newName.isNotBlank()) {
                        viewModel.createProfile(
                            name = newName.trim(),
                            pin = newPin.takeIf { it.isNotBlank() },
                            kids = newIsKids
                        )
                        newName = ""
                        newPin = ""
                        newIsKids = false
                        refresh()
                        message = "Perfil creado"
                    }
                },
                enabled = newName.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("profile_create_button")
            ) { Text("Crear perfil") }

            Text(
                text = "El PIN se guarda solo como hash local: sirve para que un " +
                    "niño no cambie de perfil, no es seguridad bancaria.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("profile_message")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    val pendingId = pinPromptFor
    if (pendingId != null) {
        val profile = profiles.firstOrNull { it.id == pendingId }
        if (profile == null) {
            pinPromptFor = null
        } else {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pinPromptFor = null },
                title = { Text("PIN de ${profile.name}") },
                text = {
                    OutlinedTextField(
                        value = pinAttempt,
                        onValueChange = { pinAttempt = it },
                        label = { Text("PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (viewModel.verifyProfilePin(profile.id, pinAttempt)) {
                                viewModel.selectProfile(profile.id)
                                message = "Perfil activo: ${profile.name}"
                                pinPromptFor = null
                            } else {
                                message = "PIN incorrecto"
                            }
                        }
                    ) { Text("Entrar") }
                },
                dismissButton = {
                    TextButton(onClick = { pinPromptFor = null }) { Text("Cancelar") }
                }
            )
        }
    }
}