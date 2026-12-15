package com.streamnext.app.features

import android.content.Context
import java.net.URI

/**
 * Telemetría ANÓNIMA de fallos de reproducción (función 11).
 *
 * Registra SOLO: host del servidor (nunca la URL completa: sin tokens ni
 * query), categoría del fallo y marca de tiempo. Nada de títulos, cuentas ni
 * IPs. Sirve para detectar fuentes rotas en horas y no cuando se queja un
 * usuario. El envío lo conecta MainActivity vía [sink] (Firestore); si no hay
 * sink o el usuario lo apaga en Ajustes, no sale nada de la app.
 *
 * Estándar del proyecto: sin red en el hilo principal (el sink decide), sin
 * excepciones hacia fuera, apagable en cualquier momento.
 */
object PlaybackTelemetry {

    /** Destino de los eventos (Firestore en producción). null = solo local. */
    @Volatile
    var sink: ((Map<String, Any>) -> Unit)? = null

    data class Event(
        val kind: String,
        val host: String,
        val category: String,
        val atMs: Long = System.currentTimeMillis()
    ) {
        fun toMap(appVersion: String = "dev"): Map<String, Any> = mapOf(
            "kind" to kind,
            "host" to host,
            "category" to category,
            "atMs" to atMs,
            "appVersion" to appVersion
        )
    }

    /** Host pelado de una URL (sin path/query/usuario): lo único que se reporta. */
    fun hostOf(url: String): String {
        val host = runCatching { URI(url.trim()).host }.getOrNull()
        return host?.lowercase()?.takeIf { it.isNotBlank() } ?: "desconocido"
    }

    /** Categorías cerradas: nada de texto libre del usuario en la telemetría. */
    fun sanitizeCategory(raw: String): String {
        // Sin acentos ni mayúsculas: "caído" y "caido" entran por la misma rama.
        val text = raw.lowercase()
            .replace('á', 'a').replace('é', 'e').replace('í', 'i')
            .replace('ó', 'o').replace('ú', 'u').replace('ñ', 'n')
        return when {
            text.contains("403") -> "http_403"
            text.contains("404") -> "http_404"
            text.contains("429") -> "http_429"
            text.contains("timeout") || text.contains("agotado") -> "timeout"
            text.contains("sin verificar") || text.contains("embed") -> "embed_only"
            text.contains("dead") || text.contains("muerto") || text.contains("caido") -> "dead"
            else -> "other"
        }
    }

    fun record(context: Context, kind: String, url: String, category: String) {
        runCatching {
            if (!StreamNextPreferences.get(context).telemetryEnabled) return
            val event = Event(
                kind = kind,
                host = hostOf(url),
                category = sanitizeCategory(category)
            )
            val version = runCatching { com.streamnext.app.BuildConfig.VERSION_NAME }
                .getOrDefault("desconocida")
            sink?.invoke(event.toMap(version))
        }
    }
}
