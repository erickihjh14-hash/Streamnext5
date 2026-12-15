package com.streamnext.app.features

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * Descarga automática de subtítulos (función 6) vía OpenSubtitles REST.
 *
 * Requiere API key gratuita del usuario (se pega en Ajustes/Fuentes); sin key
 * devuelve null en silencio y la app sigue con los subtítulos propios de la
 * fuente. Flujo: buscar por título/año/temporada/episodio e idioma ->
 * descargar el .srt (gzip) -> texto listo para cachear y adjuntar como
 * pista. Sin dependencias nuevas (HttpURLConnection + org.json), como el
 * resto del proyecto. Las piezas puras (query y parseo) son testeables.
 */
object SubtitleAutoDownloader {

    data class FoundSubtitle(
        val fileId: Long,
        val language: String,
        val downloads: Int
    )

    data class DownloadedSubtitle(
        val language: String,
        val srtText: String
    )

    /** Query de búsqueda para la API (params codificados). Pura. */
    fun buildSearchQuery(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        language: String
    ): String {
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        val parts = mutableListOf("languages=" + enc(language))
        if (title.isNotBlank()) parts += "query=" + enc(title)
        if (year != null && year > 0) parts += "year=$year"
        if (season != null && season > 0) parts += "season_number=$season"
        if (episode != null && episode > 0) parts += "episode_number=$episode"
        return parts.joinToString("&")
    }

    /** Primer resultado utilizable de la respuesta de búsqueda. Puro. */
    fun parseFirstResult(jsonText: String): FoundSubtitle? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val data = root.optJSONArray("data") ?: return null
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val attrs = item.optJSONObject("attributes") ?: continue
            val files = attrs.optJSONArray("files") ?: continue
            if (files.length() == 0) continue
            val fileId = files.optJSONObject(0)?.optLong("file_id") ?: continue
            if (fileId <= 0L) continue
            return FoundSubtitle(
                fileId = fileId,
                language = attrs.optString("language").ifBlank { "es" },
                downloads = attrs.optInt("download_count", 0)
            )
        }
        return null
    }

    /** Extrae el link directo del endpoint de descarga. Puro. */
    fun parseDownloadLink(jsonText: String): String? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        return root.optString("link").takeIf { it.startsWith("https://") }
    }

    /** Descomprime gzip si aplica; si no, devuelve el texto tal cual. Pura. */
    fun decodeSrtBytes(bytes: ByteArray): String {
        val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val stream: InputStream = if (isGzip) {
            runCatching { GZIPInputStream(ByteArrayInputStream(bytes)) }.getOrNull()
                ?: return ""
        } else {
            ByteArrayInputStream(bytes)
        }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Busca y descarga el mejor subtítulo. Bloqueante: llamar en IO.
     * null sin API key, sin resultados o ante cualquier fallo de red.
     */
    fun fetchBestSubtitle(
        apiKey: String,
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        language: String
    ): DownloadedSubtitle? {
        if (apiKey.isBlank()) return null
        val found = search(apiKey, title, year, season, episode, language) ?: return null
        val link = requestDownloadLink(apiKey, found.fileId) ?: return null
        val srt = downloadText(link) ?: return null
        if (srt.isBlank()) return null
        return DownloadedSubtitle(language = found.language, srtText = srt)
    }

    private fun openConnection(url: String, apiKey: String): HttpURLConnection? =
        runCatching {
            (URL(url) as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Api-Key", apiKey)
                setRequestProperty("User-Agent", "StreamNext SubtitleClient")
            }
        }.getOrNull()

    private fun search(
        apiKey: String,
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        language: String
    ): FoundSubtitle? {
        val qs = buildSearchQuery(title, year, season, episode, language)
        val conn = openConnection("https://api.opensubtitles.com/api/v1/subtitles?$qs", apiKey)
            ?: return null
        return runCatching {
            if (conn.responseCode !in 200..299) return null
            parseFirstResult(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull().also { conn.disconnect() }
    }

    private fun requestDownloadLink(apiKey: String, fileId: Long): String? {
        val conn = openConnection(
            "https://api.opensubtitles.com/api/v1/download", apiKey
        ) ?: return null
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        return runCatching {
            conn.outputStream.use { out ->
                out.write(JSONObject().put("file_id", fileId).toString().toByteArray(Charsets.UTF_8))
            }
            if (conn.responseCode !in 200..299) return null
            parseDownloadLink(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull().also { conn.disconnect() }
    }

    private fun downloadText(url: String): String? {
        val conn = runCatching {
            (URL(url) as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "StreamNext SubtitleClient")
            }
        }.getOrNull() ?: return null
        return runCatching {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            decodeSrtBytes(bytes)
        }.getOrNull().also { conn.disconnect() }
    }
}
