package com.streamnext.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.streamnext.app.features.StreamNextPreferences

/**
 * Asistente de bienvenida de 3 pantallas (primer inicio):
 * 1) tipo de dispositivo, 2) idioma de subtítulos, 3) cómo añadir fuentes.
 * Se muestra una sola vez (`onboardingCompleted`); saltarlo deja los valores
 * por defecto (`es`).
 */
@Composable
fun WelcomeOnboardingDialog(onFinished: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { StreamNextPreferences.get(context) }
    var page by remember { mutableStateOf(0) }
    var device by remember { mutableStateOf(prefs.onboardingDevice) }
    var language by remember { mutableStateOf(prefs.subtitleLanguage) }

    fun finish() {
        prefs.onboardingDevice = device
        prefs.subtitleLanguage = language.ifBlank { "es" }
        prefs.onboardingCompleted = true
        onFinished()
    }

    AlertDialog(
        onDismissRequest = { finish() },
        modifier = Modifier.testTag("welcome_onboarding_dialog"),
        title = {
            Text(
                when (page) {
                    0 -> "Bienvenido a StreamNext 👋"
                    1 -> "Tu idioma"
                    else -> "Añade tus fuentes"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Paso ${page + 1} de 3",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when (page) {
                    0 -> {
                        Text(
                            "¿Qué dispositivo usarás?",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("StreamNext ajusta la fluidez y los efectos según tu equipo. Puedes cambiarlo luego en el reproductor.")
                        OnboardingChoice("📱 Teléfono gama baja", device == "low") { device = "low" }
                        OnboardingChoice("📱 Teléfono potente", device == "powerful") { device = "powerful" }
                        OnboardingChoice("📺 Android TV / Fire TV", device == "tv") { device = "tv" }
                    }
                    1 -> {
                        Text(
                            "¿Idioma preferido de subtítulos?",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        OnboardingChoice("Español", language == "es") { language = "es" }
                        OnboardingChoice("English", language == "en") { language = "en" }
                        OnboardingChoice("Português", language == "pt") { language = "pt" }
                    }
                    else -> {
                        Text(
                            "StreamNext reproduce lo que tú configuras",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Ve a la pestaña Fuentes y toca + para añadir tu primer sitio o add-on con un enlace. Tu historial y favoritos se guardan en este dispositivo; inicia sesión con Google solo si quieres sincronizarlos."
                        )
                        Text(
                            "Sin cuenta también funciona todo: catálogo, descargas offline y «Continuar viendo».",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { finish() }) { Text("Saltar") }
                if (page < 2) {
                    Button(
                        onClick = { page++ },
                        modifier = Modifier.testTag("onboarding_next_button")
                    ) { Text("Siguiente") }
                } else {
                    Button(
                        onClick = { finish() },
                        modifier = Modifier.testTag("onboarding_finish_button")
                    ) { Text("Empezar a ver 🎬") }
                }
            }
        }
    )
}

@Composable
private fun OnboardingChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
        ) { Text("✓ $label") }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
        ) { Text(label) }
    }
}
