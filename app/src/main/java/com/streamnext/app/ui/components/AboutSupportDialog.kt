package com.streamnext.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.streamnext.app.BuildConfig

/**
 * «Acerca de / Soporte»: resumen de privacidad y términos dentro de la app
 * (punto 6 de la hoja de ruta de lanzamiento) más los canales oficiales de
 * soporte. El texto completo vive en PRIVACY.md/TERMS.md del repositorio y
 * se abre con el enlace directo.
 */
@Composable
fun AboutSupportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("about_support_dialog"),
        title = { Text("StreamNext · Soporte y privacidad") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Versión ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Tu privacidad, en corto",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "StreamNext no aloja ni distribuye contenido: solo reproduce lo que" +
                        " tú configuras desde tus propias fuentes y add-ons. No vendemos datos" +
                        " ni los compartimos con fines publicitarios. Puedes usar la app en" +
                        " modo local sin cuenta.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Si inicias sesión con Google guardamos en Firebase únicamente tu" +
                        " historial, favoritos y preferencias para sincronizarlos entre tus" +
                        " dispositivos. Los informes de fallos son anónimos (sin datos" +
                        " personales ni contenido). No rastreamos tus fuentes ni add-ons.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Cada fuente o add-on externo puede tener su propia política de" +
                        " privacidad. Tú decides qué configurar, y eres responsable del uso" +
                        " que hagas de la app.",
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Soporte oficial",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Button(
                    onClick = { openUrl("https://wa.me/528143365194") },
                    modifier = Modifier.testTag("about_support_whatsapp")
                ) { Text("WhatsApp de soporte") }
                OutlinedButton(
                    onClick = {
                        openUrl(
                            "mailto:erickihjh14@gmail.com" +
                                "?subject=${Uri.encode("StreamNext " + BuildConfig.VERSION_NAME + " — ayuda")}"
                        )
                    },
                    modifier = Modifier.testTag("about_support_email")
                ) { Text("Correo: erickihjh14@gmail.com") }
                OutlinedButton(
                    onClick = { openUrl("https://github.com/erickihjh14-hash/Streamnext5/issues") },
                    modifier = Modifier.testTag("about_support_issues")
                ) { Text("Reportar en GitHub Issues") }
                TextButton(
                    onClick = {
                        openUrl("https://github.com/erickihjh14-hash/Streamnext5/blob/main/PRIVACY.md")
                    },
                    modifier = Modifier.testTag("about_support_privacy")
                ) { Text("Política de privacidad completa") }
                TextButton(
                    onClick = {
                        openUrl("https://github.com/erickihjh14-hash/Streamnext5/blob/main/TERMS.md")
                    },
                    modifier = Modifier.testTag("about_support_terms")
                ) { Text("Términos de uso completos") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        }
    )
}
