package com.streamnext.app.core

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Estado del control remoto (update.json en la rama principal del repositorio).
 *
 * Campos del esquema (equivale al punto «Auto-Actualización» del plan de
 * lanzamiento): `versionCode`, `versionName`, `apkUrl`, `changeLog`,
 * `forceUpdate`, más el kill-switch global (`isAppEnabled` /
 * `maintenanceMessage`) para poder avisar o bloquear la app sin publicar APK.
 *
 * Deliberadamente tolerante: si el JSON no existe o está roto, [fromJson]
 * devuelve null y la app sigue funcionando con normalidad (nunca se bloquea el
 * arranque por un fallo de red).
 */
data class UpdateStatus(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val changeLog: String,
    val forceUpdate: Boolean,
    val isAppEnabled: Boolean,
    val maintenanceMessage: String
) {
    /** Solo ofrece actualización si la remota es estrictamente superior. */
    fun hasUpdateFor(currentVersionCode: Long): Boolean = versionCode > currentVersionCode
}

/** Serialización tolerante del update.json (round-trip para tests y herramientas). */
object UpdateJson {

    fun fromJson(raw: String): UpdateStatus? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val versionCode = root.optLong("versionCode", -1L)
        if (versionCode < 0L) return null
        val apkUrl = root.optString("apkUrl").trim()
        if (apkUrl.isEmpty()) return null
        return UpdateStatus(
            versionCode = versionCode,
            versionName = root.optString("versionName").ifBlank { versionCode.toString() },
            apkUrl = apkUrl,
            changeLog = root.optString("changeLog").trim(),
            forceUpdate = root.optBoolean("forceUpdate", false),
            isAppEnabled = root.optBoolean("isAppEnabled", true),
            maintenanceMessage = root.optString("maintenanceMessage").trim()
        )
    }

    fun toJson(status: UpdateStatus): String = JSONObject().apply {
        put("versionCode", status.versionCode)
        put("versionName", status.versionName)
        put("apkUrl", status.apkUrl)
        put("changeLog", status.changeLog)
        put("forceUpdate", status.forceUpdate)
        put("isAppEnabled", status.isAppEnabled)
        put("maintenanceMessage", status.maintenanceMessage)
    }.toString()
}

/**
 * Auto-actualización vía GitHub Releases (plan de lanzamiento, punto 3):
 *
 * - Al arrancar, consulta `update.json` (rama principal) con tiempo de espera
 *   corto: si la red falla, no pasa nada y no se vuelve a molestar al usuario.
 * - Si `forceUpdate` es verdadero (reparación masiva de extractores, problema de
 *   seguridad), bloquea la UI hasta instalar; si no, ofrece la actualización
 *   de forma descartable.
 * - Descarga con [DownloadManager] e instala con [FileProvider] + permiso
 *   `REQUEST_INSTALL_PACKAGES`; el kill-switch (`isAppEnabled=false`) muestra
 *   un aviso global en vez de la app.
 */
object AppUpdater {

    private const val TAG = "AppUpdater"

    /** URL pública del control remoto: cruda de la rama principal del repositorio. */
    const val DEFAULT_UPDATE_URL =
        "https://raw.githubusercontent.com/erickihjh14-hash/Streamnext5/main/update.json"

    private const val APK_FILE_NAME = "streamnext-update.apk"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000

    /** Consulta remota en IO; null si no hay red, el JSON está roto o el campo mínimo falta. */
    suspend fun fetchUpdateStatus(
        context: Context,
        url: String = DEFAULT_UPDATE_URL
    ): UpdateStatus? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (connection.responseCode !in 200..299) {
                Log.w(TAG, "update.json respondió ${connection.responseCode}; se ignora")
                return@withContext null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            UpdateJson.fromJson(body)
        } catch (e: Exception) {
            Log.i(TAG, "sin actualización remota disponible: ${e.message}")
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** true si el usuario ya concedió «instalar apps desconocidas» para esta app. */
    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    /** Intent a los ajustes de «instalar apps desconocidas» (Android 8+). */
    fun unknownSourcesSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
    }

    /**
     * Encola la descarga del APK en DownloadManager (notificación visible para
     * que el usuario sepa qué pasa). Devuelve el id de descarga o -1.
     */
    fun requestDownload(context: Context, status: UpdateStatus): Long {
        val request = DownloadManager.Request(Uri.parse(status.apkUrl)).apply {
            setTitle("StreamNext ${status.versionName}")
            setDescription("Actualización en segundo plano")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, APK_FILE_NAME)
            setAllowedOverRoaming(false)
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return -1L
        return runCatching { dm.enqueue(request) }.getOrDefault(-1L)
    }

    /** Archivo local donde DownloadManager deja el APK. */
    fun downloadedApkFile(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), APK_FILE_NAME)

    /**
     * Lanza el instalador del APK descargado vía FileProvider. Devuelve false
     * si el archivo todavía no está completo (descarga en curso).
     */
    fun installDownloadedApk(context: Context): Boolean {
        val apk = downloadedApkFile(context)
        if (!apk.exists() || apk.length() <= 0L) return false
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk
        )
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(install) }.isSuccess
    }
}