package com.streamnext.app.features

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Compartir con marca de tiempo (parte de 6A pedida explícitamente).
 *
 * Formato: `streamnext://watch?url=<detailUrl>&title=<...>&t=<segundos>`
 * La app registra un intent-filter VIEW para este esquema; al abrirlo,
 * resuelve el detalle y, si hay `t`, reanuda en ese segundo.
 */
data class SharedWatchLink(
    val detailUrl: String = "",
    val title: String = "",
    val startAtSeconds: Long = 0L
)

object ShareLinks {

    const val SCHEME = "streamnext"
    const val HOST = "watch"

    fun buildLink(detailUrl: String, title: String, positionMs: Long): String {
        val seconds = (positionMs.coerceAtLeast(0L) / 1000L)
        val u = Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST)
            .appendQueryParameter("url", detailUrl)
            .appendQueryParameter("title", title)
        if (seconds > 0) u.appendQueryParameter("t", seconds.toString())
        return u.build().toString()
    }

    /** Descarga oficial: cada usuario que comparte se vuelve promotor orgánico. */
    const val DOWNLOAD_URL =
        "https://github.com/erickihjh14-hash/Streamnext5/releases/latest"

    fun buildShareText(
        detailUrl: String,
        title: String,
        positionMs: Long,
        synopsis: String = ""
    ): String {
        val link = buildLink(detailUrl, title, positionMs)
        val mm = (positionMs / 60_000L).coerceAtLeast(0L)
        val ss = ((positionMs / 1000L) % 60).coerceAtLeast(0L)
        val stamp = if (positionMs > 0) " (desde ${mm}:${ss.toString().padStart(2, '0')})" else ""
        val cleanSynopsis = synopsis.trim().replace(Regex("\\s+"), " ").take(160)
        return buildString {
            append("Mira \"$title\" en StreamNext$stamp")
            if (cleanSynopsis.isNotBlank()) append("\n$cleanSynopsis")
            append("\n$link")
            append("\nDescarga StreamNext gratis (Android/Fire TV): $DOWNLOAD_URL")
        }
    }

    fun parse(uri: Uri?): SharedWatchLink? {
        if (uri == null) return null
        if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
        val rawUrl = decode(uri.getQueryParameter("url").orEmpty())
        val title = decode(uri.getQueryParameter("title").orEmpty())
        val t = uri.getQueryParameter("t")?.toLongOrNull() ?: 0L
        if (rawUrl.isBlank() && title.isBlank()) return null
        return SharedWatchLink(detailUrl = rawUrl, title = title, startAtSeconds = t.coerceAtLeast(0L))
    }

    fun parse(intent: Intent?): SharedWatchLink? =
        parse(intent?.data)

    fun shareIntent(context: Context, detailUrl: String, title: String, positionMs: Long, synopsis: String = ""): Intent {
        val text = buildShareText(detailUrl, title, positionMs, synopsis)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, title)
        }
    }

    fun launchShare(context: Context, detailUrl: String, title: String, positionMs: Long, synopsis: String = "") {
        val intent = shareIntent(context, detailUrl, title, positionMs, synopsis)
        runCatching {
            context.startActivity(
                Intent.createChooser(intent, "Compartir en StreamNext")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun decode(s: String): String = runCatching {
        URLDecoder.decode(s, StandardCharsets.UTF_8.name())
    }.getOrDefault(s)

    fun encode(s: String): String =
        URLEncoder.encode(s, StandardCharsets.UTF_8.name())
}
