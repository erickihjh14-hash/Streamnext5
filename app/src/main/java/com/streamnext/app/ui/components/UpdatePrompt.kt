package com.streamnext.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.streamnext.app.core.AppUpdater
import com.streamnext.app.core.UpdateStatus
import kotlinx.coroutines.delay

/**
 * Bloqueo global (kill-switch `isAppEnabled=false` del update.json): la app
 * muestra solo este aviso, sin navegación, hasta que se desactive desde el
 * servidor. Pensado para cortar una fuente rota o una reparación en curso.
 */
@Composable
fun MaintenanceScreen(
    message: String,
    onRetry: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "StreamNext en mantenimiento",
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = message.ifBlank {
                    "Estamos aplicando mejoras en las fuentes. Vuelve a intentarlo en unos minutos."
                },
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onRetry) { Text("Reintentar") }
        }
    }
}

/**
 * Diálogo obligatorio (forceUpdate): no se descarta. Descarga el APK con
 * DownloadManager y lanza el instalador en cuanto está completo.
 */
@Composable
fun ForceUpdateDialog(status: UpdateStatus) {
    val context = LocalContext.current
    var downloadId by remember { mutableStateOf(-1L) }
    var progress by remember { mutableIntStateOf(0) }
    var waitingPermission by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(status.apkUrl) {
        downloadId = AppUpdater.requestDownload(context, status)
        if (downloadId < 0L) {
            failed = true
            return@LaunchedEffect
        }
        // Polling del progreso: DownloadManager expone avance aproximado.
        val dm = context.getSystemService(android.content.Context.DOWNLOAD_SERVICE)
                as? android.app.DownloadManager
        while (true) {
            delay(1_000)
            val query = android.app.DownloadManager.Query().setFilterById(downloadId)
            val cursor = runCatching { dm?.query(query) }.getOrNull() ?: break
            cursor.use {
                if (!it.moveToFirst()) return@use
                val statusIdx = it.getColumnIndex(android.app.DownloadManager.COLUMN_STATUS)
                if (statusIdx < 0) {
                    failed = true
                    return@LaunchedEffect
                }
                when (it.getInt(statusIdx)) {
                    android.app.DownloadManager.STATUS_SUCCESSFUL -> {
                        if (AppUpdater.installDownloadedApk(context)) {
                            progress = 100
                            return@use
                        }
                        if (!AppUpdater.canInstallPackages(context)) {
                            waitingPermission = true
                        } else {
                            failed = true
                        }
                        return@LaunchedEffect
                    }
                    android.app.DownloadManager.STATUS_FAILED -> {
                        failed = true
                        return@LaunchedEffect
                    }
                    else -> {
                        val soFar = it.getColumnIndex(android.app.DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        val total = it.getColumnIndex(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                        if (soFar >= 0 && total >= 0) {
                            val done = it.getLong(soFar)
                            val tot = it.getLong(total)
                            if (tot > 0L) progress = ((done * 100L) / tot).toInt().coerceIn(0, 99)
                        }
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { /* obligatorio: no se descarta */ },
        title = { Text("Actualización obligatoria") },
        text = {
            Column {
                Text(
                    text = "StreamNext ${status.versionName} incluye correcciones necesarias " +
                        "para seguir reproduciendo. Instálala para continuar."
                )
                if (status.changeLog.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = status.changeLog,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(12.dp))
                when {
                    waitingPermission -> Text("Concede el permiso para instalar apps desconocidas y vuelve a abrir el diálogo.")
                    failed -> Text("La descarga falló. Comprueba tu conexión y reintenta.")
                    progress >= 100 -> Text("Descarga completa: abre el instalador para terminar.")
                    else -> {
                        Text("Descargando $progress%", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (waitingPermission) {
                        AppUpdater.unknownSourcesSettingsIntent(context)?.let {
                            runCatching { context.startActivity(it) }
                        }
                    } else if (progress >= 100) {
                        AppUpdater.installDownloadedApk(context)
                    }
                },
                enabled = waitingPermission || progress >= 100
            ) { Text(if (waitingPermission) "Abrir ajustes" else "Instalar") }
        },
        dismissButton = {
            if (failed) {
                TextButton(onClick = { AppUpdater.requestDownload(context, status) }) {
                    Text("Reintentar")
                }
            }
        }
    )
}

/** Actualización opcional: descartable, se ofrece tras arrancar normalmente. */
@Composable
fun OfferUpdateDialog(
    status: UpdateStatus,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var started by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva versión ${status.versionName}") },
        text = {
            Column {
                if (status.changeLog.isNotBlank()) {
                    Text(status.changeLog, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                }
                if (started) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.height(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text("Descargando en segundo plano…", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("Se descargará y podrás instalarla cuando quieras.")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!started) {
                        started = true
                        AppUpdater.requestDownload(context, status)
                    } else {
                        AppUpdater.installDownloadedApk(context)
                    }
                }
            ) { Text(if (started) "Instalar" else "Descargar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Después") }
        }
    }
}