package com.streamnext.app.data.extractor

import java.net.URI

/**
 * Sanitizador y validador tolerante para URLs de video (HLS, MP4, DASH, local `file://`/`content://`).
 *
 * Evita falsos rechazos de `java.net.URI` cuando un CDN de streaming incluye espacios,
 * corchetes `[1080p]`, pipes `|`, llaves `{token}`, tildes o caracteres no-ASCII sin codificar,
 * sin romper firmas HMAC ni volver a codificar secuencias `%XX` existentes.
 */
object MediaUrlSanitizer {

    private val AUTHORITY_HOST_REGEX = Regex(
        pattern = """^https?://(?:[^@/?#]+@)?(\[[0-9a-fA-F:]+]|[^:/?#\s]+)(?::(\d{1,5}))?""",
        option = RegexOption.IGNORE_CASE
    )

    private val SCHEME_HOST_PORT_REGEX = Regex(
        pattern = """^(https?)://(?:[^@/?#]+@)?(\[[0-9a-fA-F:]+]|[^:/?#\s]+)(?::(\d{1,5}))?""",
        option = RegexOption.IGNORE_CASE
    )

    private val HEX_CHARS = "0123456789ABCDEF"

    /**
     * Normaliza y codifica de forma segura caracteres ilegales en rutas/consultas HTTP(S)
     * preservando esquemas locales (`file://`, `content://`) y firmas `%XX` ya válidas.
     */
    fun sanitizeMediaUrl(rawUrl: String): String {
        val cleaned = rawUrl
            .trim()
            .trim('"', '\'')
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
            .replace("\r", "")
            .replace("\n", "")
            .trim()

        if (cleaned.isEmpty()) return ""

        val withScheme = when {
            cleaned.startsWith("//") -> "https:$cleaned"
            else -> cleaned
        }

        val lower = withScheme.lowercase()
        if (lower.startsWith("file://") ||
            lower.startsWith("content://") ||
            lower.startsWith("android.resource://")
        ) {
            return withScheme
        }

        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return withScheme
        }

        val schemeEnd = withScheme.indexOf("://")
        if (schemeEnd < 0) return withScheme
        val authorityStart = schemeEnd + 3
        val pathStart = findPathQueryFragmentStart(withScheme, authorityStart)
        val authorityPart = if (pathStart >= 0) {
            withScheme.substring(0, pathStart)
        } else {
            withScheme
        }
        val tailPart = if (pathStart >= 0) withScheme.substring(pathStart) else ""
        if (tailPart.isEmpty()) return authorityPart

        return authorityPart + percentEncodeIllegalTailChars(tailPart)
    }

    /**
     * Valida si la URI es reproducible por ExoPlayer o el proxy local sin lanzar `URISyntaxException`.
     */
    fun isValidPlayableUri(rawUrl: String, isOffline: Boolean = false): Boolean {
        val sanitized = sanitizeMediaUrl(rawUrl)
        if (sanitized.isBlank()) return false
        val lower = sanitized.lowercase()

        if (lower.startsWith("file://")) {
            val path = sanitized.substringAfter("file://").trim()
            return path.isNotEmpty()
        }
        if (lower.startsWith("content://") || lower.startsWith("android.resource://")) {
            return sanitized.substringAfter("://").trim().isNotEmpty()
        }
        if (isOffline && sanitized.startsWith("/")) {
            return sanitized.length > 1
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }

        val host = extractHostSafely(sanitized)
        if (host.isBlank()) return false
        if (host.any { it.isWhitespace() || it == '/' || it == '\\' }) return false

        // Reject malformed hosts with no TLD unless loopback or IPv6 literal
        val unbracketed = host.removePrefix("[").removeSuffix("]")
        val isLoopback = unbracketed.equals("localhost", ignoreCase = true) ||
            unbracketed == "127.0.0.1" ||
            unbracketed == "::1"
        val isIpv6 = host.startsWith("[") && host.endsWith("]") && unbracketed.contains(':')
        val hasValidDomainDot = unbracketed.contains('.') &&
            !unbracketed.startsWith('.') &&
            !unbracketed.endsWith('.') &&
            !unbracketed.contains("..")

        return isLoopback || isIpv6 || hasValidDomainDot
    }

    /**
     * Extrae el host en minúsculas incluso si el path/query contiene caracteres sin codificar.
     */
    fun extractHostSafely(rawUrl: String): String {
        val sanitized = sanitizeMediaUrl(rawUrl)
        if (sanitized.isBlank()) return ""
        val uriHost = runCatching { URI(sanitized).host }.getOrNull()
        if (!uriHost.isNullOrBlank()) {
            return uriHost.lowercase()
        }
        val match = AUTHORITY_HOST_REGEX.find(sanitized) ?: return ""
        return match.groupValues[1].lowercase()
    }

    /**
     * Extrae `scheme://host[:port]` de forma segura para construir `Origin`/`Referer`.
     */
    fun extractOriginSafely(rawUrl: String): String {
        val sanitized = sanitizeMediaUrl(rawUrl)
        if (sanitized.isBlank()) return ""
        val uriOrigin = runCatching {
            val u = URI(sanitized)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                val port = if (u.port != -1) ":${u.port}" else ""
                "${u.scheme.lowercase()}://${u.host.lowercase()}$port"
            } else {
                ""
            }
        }.getOrDefault("")
        if (uriOrigin.isNotBlank()) return uriOrigin

        val match = SCHEME_HOST_PORT_REGEX.find(sanitized) ?: return ""
        val scheme = match.groupValues[1].lowercase()
        val host = match.groupValues[2].lowercase()
        val port = match.groupValues[3]
        return if (port.isNotBlank()) "$scheme://$host:$port" else "$scheme://$host"
    }

    private fun findPathQueryFragmentStart(url: String, fromIndex: Int): Int {
        for (i in fromIndex until url.length) {
            val c = url[i]
            if (c == '/' || c == '?' || c == '#') return i
        }
        return -1
    }

    private fun percentEncodeIllegalTailChars(tail: String): String {
        val sb = StringBuilder(tail.length + 16)
        var i = 0
        while (i < tail.length) {
            val ch = tail[i]
            if (ch == '%' && i + 2 < tail.length && isHex(tail[i + 1]) && isHex(tail[i + 2])) {
                sb.append(ch).append(tail[i + 1]).append(tail[i + 2])
                i += 3
                continue
            }
            if (isSafeUriTailChar(ch)) {
                sb.append(ch)
                i++
            } else {
                // Handle surrogate pairs cleanly for UTF-8 encoding
                val codePoint = Character.codePointAt(tail, i)
                val charCount = Character.charCount(codePoint)
                val utf8Bytes = tail.substring(i, i + charCount).toByteArray(Charsets.UTF_8)
                for (b in utf8Bytes) {
                    val v = b.toInt() and 0xFF
                    sb.append('%')
                    sb.append(HEX_CHARS[(v ushr 4) and 0x0F])
                    sb.append(HEX_CHARS[v and 0x0F])
                }
                i += charCount
            }
        }
        return sb.toString()
    }

    private fun isHex(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun isSafeUriTailChar(c: Char): Boolean {
        if (c.code <= 0x20 || c.code >= 0x7F) return false
        return when (c) {
            // Unreserved + RFC 3986 gen-delims/sub-delims allowed in path/query/fragment
            in 'a'..'z',
            in 'A'..'Z',
            in '0'..'9',
            '-', '.', '_', '~',
            '/', '?', '#', ':', '@',
            '!', '$', '&', '\'', '(', ')', '*', '+', ',', ';', '=' -> true
            else -> false // encodes space, [, ], |, {, }, ^, \, ", <, >, `, % (unpaired)
        }
    }
}
