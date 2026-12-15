package com.streamnext.app.features

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Auto-actualización desde GitHub Releases (función 12).
 *
 * OJO: el camino canónico de actualización es ahora
 * [com.streamnext.app.core.AppUpdater] + `update.json` (versionCode/apkUrl/changeLog/
 * forceUpdate + kill-switch), cableado en la raíz de AppNavigation: cubre
 * también el arranque sin sesión y permite forzar o bloquear la app. Este
 * objeto se mantiene como utilidad de comparación semántica de versiones
 * ("a.b.c"), cubierta por tests, útil para las notas de versión.
 *
 * Sin dependencias nuevas: HttpURLConnection + JSON del sistema, en el
 * estándar del proyecto (nada de retrofit por un GET).
 */
object GitHubUpdateChecker {

    const val DEFAULT_REPO_SLUG = "erickihjh14-hash/Streamnext5"

    data class UpdateInfo(
        val latestVersion: String,
        val releaseName: String,
        val apkDownloadUrl: String?,
        val releasePageUrl: String
    )

    /**
     * Comparación semántica simple "a.b.c": quita la "v" inicial, ignora
     * sufijos tras '-' y compara por componentes numéricos. Pura y testeable.
     */
    fun isNewerVersion(remote: String, local: String): Boolean {
        val r = parseVersion(remote)
        val l = parseVersion(local)
        val len = maxOf(r.size, l.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    fun parseVersion(raw: String): List<Int> =
        raw.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * GET /repos/{slug}/releases/latest y extracción del asset .apk.
     * Devuelve null si no hay red, no es 200 o el JSON no trae lo esperado.
     * Pensado para llamarse en Dispatchers.IO.
     */
    fun fetchLatest(repoSlug: String = DEFAULT_REPO_SLUG): UpdateInfo? {
        val conn = runCatching {
            (URL("https://api.github.com/repos/$repoSlug/releases/latest") as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "StreamNext-UpdateChecker")
            }
        }.getOrNull() ?: return null
        return runCatching {
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            parseLatestReleaseJson(text)
        }.getOrNull().also { conn.disconnect() }
    }

    fun parseLatestReleaseJson(jsonText: String): UpdateInfo? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val tag = root.optString("tag_name").trim()
        if (tag.isBlank()) return null
        val assets = root.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val name = assets.optJSONObject(i)?.optString("name").orEmpty()
                val url = assets.optJSONObject(i)?.optString("browser_download_url").orEmpty()
                if (name.endsWith(".apk", true) && url.startsWith("https://")) {
                    apkUrl = url
                    break
                }
            }
        }
        return UpdateInfo(
            latestVersion = tag,
            releaseName = root.optString("name").ifBlank { tag },
            apkDownloadUrl = apkUrl,
            releasePageUrl = root.optString("html_url")
        )
    }
}
