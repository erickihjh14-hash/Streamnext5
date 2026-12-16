package com.streamnext.app.data.extractor

import android.content.Context
import android.util.Log
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.VidHideUploadResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object VidHidePreferences {
    private const val PREF_NAME = "cinehub_vidhide_config"
    private const val KEY_API_KEY = "vidhide_api_key_v1"

    fun getApiKey(context: Context?): String {
        if (context == null) return ""
        return runCatching {
            context.applicationContext
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_API_KEY, "")
                .orEmpty()
                .trim()
        }.getOrDefault("")
    }

    fun setApiKey(context: Context?, apiKey: String) {
        if (context == null) return
        val clean = apiKey.trim()
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .apply {
                    if (clean.isEmpty()) remove(KEY_API_KEY) else putString(KEY_API_KEY, clean)
                }
                .apply()
        }
    }

    fun hasApiKey(context: Context?): Boolean = getApiKey(context).isNotBlank()
}

class VidHideHostingService(
    private val fetcher: WebPageFetcher = DefaultWebPageFetcher(),
    private val apiHttpClient: OkHttpClient = defaultApiClient
) {
    /**
     * Submits a direct/remote video URL to the VidHide Remote Upload API when an API key is provided,
     * or wraps an existing VidHide watch/embed URL into canonical mirror-ready links immediately.
     */
    fun uploadRemoteUrlToVidHide(
        remoteVideoUrl: String,
        apiKey: String
    ): Result<VidHideUploadResult> {
        val cleanUrl = remoteVideoUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return Result.failure(IllegalArgumentException("Introduce una URL HTTP o HTTPS válida para alojar en VidHide."))
        }

        // If user already supplied a VidHide link, normalize & return immediately without needing an API key.
        if (isVidHideUrl(cleanUrl)) {
            val code = extractFileCode(cleanUrl)
                ?: return Result.failure(IllegalArgumentException("No se pudo identificar el código de archivo de VidHide en esta URL."))
            val embedUrl = "https://vidhidepro.com/e/$code"
            val watchUrl = "https://vidhidepro.com/v/$code"
            val apiDirect = if (apiKey.isNotBlank()) fetchDirectLinkFromApi(apiKey, code).orEmpty() else ""
            return Result.success(
                VidHideUploadResult(
                    fileCode = code,
                    embedUrl = embedUrl,
                    watchUrl = watchUrl,
                    directStreamUrl = apiDirect,
                    statusMessage = "Enlace VidHide listo (código $code)"
                )
            )
        }

        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return Result.failure(
                IllegalStateException(
                    "Para subir un video externo remotamente a VidHide configura tu API Key de VidHide, o guarda el enlace directo .mp4/.m3u8 directamente en Mi Servidor."
                )
            )
        }

        return runCatching {
            val encodedUrl = URLEncoder.encode(cleanUrl, "UTF-8")
            val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
            val endpoint = "https://vidhideapi.com/api/upload/url?key=$encodedKey&url=$encodedUrl"
            val req = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", DefaultWebPageFetcher.DESKTOP_UA)
                .get()
                .build()
            val body = apiHttpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful && text.isBlank()) {
                    throw IllegalStateException("VidHide API respondió HTTP ${resp.code}")
                }
                text
            }
            parseRemoteUploadResponse(body)
        }
    }

    fun fetchDirectLinkFromApi(apiKey: String, fileCode: String): String? {
        val cleanKey = apiKey.trim()
        val cleanCode = fileCode.trim()
        if (cleanKey.isBlank() || cleanCode.isBlank()) return null
        return runCatching {
            val endpoint =
                "https://vidhideapi.com/api/file/direct_link?key=${URLEncoder.encode(cleanKey, "UTF-8")}&file_code=${URLEncoder.encode(cleanCode, "UTF-8")}"
            val req = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", DefaultWebPageFetcher.DESKTOP_UA)
                .get()
                .build()
            val body = apiHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
            if (body.isBlank()) return null
            val json = JSONObject(body)
            if (json.optInt("status", 0) !in 200..299) return null
            val resultObj = json.optJSONObject("result")
            val direct = resultObj?.optString("url").orEmpty()
                .ifBlank {
                    val versions = resultObj?.optJSONArray("versions")
                    if (versions != null && versions.length() > 0) {
                        versions.optJSONObject(0)?.optString("url").orEmpty()
                    } else ""
                }
            direct.takeIf { it.startsWith("http", ignoreCase = true) }
        }.getOrNull()
    }

    /**
     * Resolves a VidHide / FileHide / EarnVids watch or embed link into fast direct HLS (.m3u8) / MP4
     * streams, automatically rotating across mirror hosts sharing the same file code if blocked.
     */
    suspend fun resolveVidHidePlayableStreams(
        vidhideUrl: String,
        refererUrl: String = "",
        optionalApiKey: String = ""
    ): List<ExtractedStream> {
        val trimmed = vidhideUrl.trim()
        if (!trimmed.startsWith("http", ignoreCase = true)) return emptyList()

        val out = mutableListOf<ExtractedStream>()
        val seen = HashSet<String>()
        val fileCode = extractFileCode(trimmed)

        if (optionalApiKey.isNotBlank() && !fileCode.isNullOrBlank()) {
            fetchDirectLinkFromApi(optionalApiKey, fileCode)?.let { apiUrl ->
                if (seen.add(apiUrl)) {
                    out.add(
                        ExtractedStream(
                            label = "VidHide Cloud Directo",
                            url = apiUrl,
                            isDirectMedia = true,
                            refererUrl = trimmed,
                            originUrl = extractOrigin(trimmed),
                            userAgent = DefaultWebPageFetcher.DESKTOP_UA
                        )
                    )
                }
            }
        }

        val candidates = buildVidHideMirrorUrls(trimmed).take(4)
        for ((idx, candidateUrl) in candidates.withIndex()) {
            val origin = extractOrigin(candidateUrl)
            val reqHeaders = buildMap {
                put("User-Agent", DefaultWebPageFetcher.DESKTOP_UA)
                put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                val effRef = refererUrl.ifBlank { origin.ifBlank { candidateUrl } }
                if (effRef.isNotBlank()) put("Referer", effRef)
            }
            val html = runCatching {
                fetcher.fetchResponseInfo(candidateUrl, reqHeaders)?.let { info ->
                    if (info.body.length > 100) info.body else ""
                }.orEmpty().ifBlank {
                    fetcher.fetchHttpFast(
                        url = candidateUrl,
                        useDesktopMode = true,
                        referer = origin.ifBlank { null },
                        allowWebViewFallback = false
                    )
                }
            }.getOrDefault("")

            if (html.isBlank()) continue
            val parsed = parseVidHideStreamsFromHtml(
                rawHtml = html,
                pageUrl = candidateUrl,
                labelPrefix = if (idx == 0) "VidHide Fast" else "VidHide Mirror"
            )
            parsed.forEach { stream ->
                if (seen.add(stream.url)) {
                    out.add(stream)
                }
            }
            if (out.any { it.isDirectMedia }) {
                break
            }
        }

        return VideoStreamExtractor.rankAndDeduplicateStreams(out)
    }

    companion object {
        private const val TAG = "VidHideHosting"

        private val defaultApiClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        val VIDHIDE_HOST_MARKERS = listOf(
            "vidhide", "streamhide", "guccihide", "ahvsh", "odvidhide",
            "dhtpre", "peytone", "ryderjet", "smoothpre", "movearnpre",
            "earnvids", "mivalyo", "dintezuvio", "bingezove", "callistanise",
            "minochinos", "fdews", "dingtezuni", "dinisglows",
            "vimeos", "videoapp"
        )

        val VIDHIDE_ROTATING_MIRRORS = listOf(
            "vidhidepro.com",
            "dhtpre.com",
            "peytonepre.com",
            "vidhideplus.com",
            "vidhidefast.com"
        )

        private val FILE_CODE_REGEX = Regex(
            """/(?:v|e|f|d|s|embed-|download/)?([a-zA-Z0-9_-]{8,24})(?:\.html)?(?:[?#]|$)""",
            RegexOption.IGNORE_CASE
        )
        private val PATH_PREFIX_CODE_REGEX = Regex(
            """/(?:v|e|f|d|s)/([a-zA-Z0-9_-]{6,28})""",
            RegexOption.IGNORE_CASE
        )
        private val EMBED_DASH_CODE_REGEX = Regex(
            """/embed-([a-zA-Z0-9_-]{6,28})""",
            RegexOption.IGNORE_CASE
        )
        private val VAR_LINKS_REGEX = Regex("""(?:var|let|const)\s+links\s*=\s*(\{[\s\S]{5,2500}?\})""")
        private val JS_KEY_LINK_REGEX = Regex("""['"]?hls(4|2|3)?['"]?\s*[:=]\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
        private val HLS_VARIANT_REGEX = Regex(
            """(?:["']?hls(\d*)["']?|["']?file["']?)\s*[:=]\s*["']((?:https?://|/)[^"']+(?:\.m3u8|master\.txt|index-v1[^"']*\.txt|/hls\d*/|/m3u8/|urlset)[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val SOURCES_FILE_REGEX = Regex("""sources\s*:\s*\[\s*\{\s*file\s*:\s*["']([^"']+)["']""")
        private val JS_FILE_PROP_REGEX = Regex("""file\s*:\s*["']([^"']+)["']""")

        fun isVidHideUrl(urlOrHost: String): Boolean {
            if (urlOrHost.isBlank()) return false
            val host = runCatching {
                if (urlOrHost.contains("://")) URI(urlOrHost).host.orEmpty() else urlOrHost
            }.getOrDefault(urlOrHost).lowercase()
            return VIDHIDE_HOST_MARKERS.any { host.contains(it) }
        }

        fun extractFileCode(url: String): String? {
            val uriPath = runCatching { URI(url.trim()).path.orEmpty() }.getOrDefault(url.trim())
            PATH_PREFIX_CODE_REGEX.find(uriPath)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
            EMBED_DASH_CODE_REGEX.find(uriPath)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
            FILE_CODE_REGEX.find(uriPath)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
            val lastSeg = uriPath.trimEnd('/').substringAfterLast('/').substringBefore('.').trim()
            return lastSeg.takeIf { it.length in 6..28 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' } }
        }

        fun normalizeVidHideEmbedUrl(url: String): String {
            val trimmed = url.trim()
            if (!isVidHideUrl(trimmed)) return trimmed
            val code = extractFileCode(trimmed) ?: return trimmed
            val origin = extractOrigin(trimmed).ifBlank { "https://vidhidepro.com" }
            return "$origin/e/$code"
        }

        fun buildVidHideMirrorUrls(originalUrl: String): List<String> {
            val trimmed = originalUrl.trim()
            if (!trimmed.startsWith("http", ignoreCase = true)) return emptyList()
            val normalized = normalizeVidHideEmbedUrl(trimmed)
            val code = extractFileCode(trimmed)
            val out = LinkedHashSet<String>()
            out.add(normalized)
            if (normalized != trimmed) out.add(trimmed)
            if (!code.isNullOrBlank()) {
                VIDHIDE_ROTATING_MIRRORS.forEach { domain ->
                    out.add("https://$domain/e/$code")
                }
            }
            return out.toList()
        }

        fun parseRemoteUploadResponse(jsonBody: String): VidHideUploadResult {
            val root = runCatching { JSONObject(jsonBody) }.getOrElse {
                throw IllegalStateException("Respuesta inesperada de VidHide: ${jsonBody.take(120)}")
            }
            val status = root.optInt("status", 0)
            val msg = root.optString("msg").ifBlank { root.optString("message") }
            if (status !in 200..299) {
                throw IllegalStateException(msg.ifBlank { "VidHide API rechazó la carga (status $status)." })
            }
            val resultObj = root.optJSONObject("result")
            val resultArr = root.optJSONArray("result")
            val fileCode = resultObj?.optString("filecode").orEmpty()
                .ifBlank { resultObj?.optString("file_code").orEmpty() }
                .ifBlank { resultArr?.optJSONObject(0)?.optString("filecode").orEmpty() }
                .ifBlank { resultArr?.optJSONObject(0)?.optString("file_code").orEmpty() }
                .trim()
            if (fileCode.isBlank()) {
                throw IllegalStateException(
                    msg.ifBlank { "VidHide procesó la petición pero no devolvió ningún filecode." }
                )
            }
            return VidHideUploadResult(
                fileCode = fileCode,
                embedUrl = "https://vidhidepro.com/e/$fileCode",
                watchUrl = "https://vidhidepro.com/v/$fileCode",
                statusMessage = msg.ifBlank { "Archivo enviado a tu nube VidHide ($fileCode)" }
            )
        }

        fun parseVidHideStreamsFromHtml(
            rawHtml: String,
            pageUrl: String,
            labelPrefix: String = "VidHide Fast"
        ): List<ExtractedStream> {
            if (rawHtml.isBlank()) return emptyList()
            val origin = extractOrigin(pageUrl)
            val out = mutableListOf<ExtractedStream>()
            val seen = HashSet<String>()
            val texts = listOf(rawHtml) + VideoStreamExtractor.extractUnpackedJsPayloads(rawHtml)

            texts.forEach { text ->
                val unescaped = VideoStreamExtractor.unescapeMediaPayload(text)

                VAR_LINKS_REGEX.findAll(unescaped).forEach { m ->
                    val block = m.groupValues[1]
                    val entries = LinkedHashMap<String, String>()
                    runCatching {
                        val json = JSONObject(block)
                        listOf("hls4", "hls2", "hls3", "hls").forEach { key ->
                            val rawLink = json.optString(key).trim()
                            if (rawLink.isNotBlank()) entries[key] = rawLink
                        }
                    }
                    if (entries.isEmpty()) {
                        JS_KEY_LINK_REGEX.findAll(block).forEach { km ->
                            val key = "hls${km.groupValues[1]}"
                            val valStr = km.groupValues[2].trim()
                            if (valStr.isNotBlank() && !entries.containsKey(key)) {
                                entries[key] = valStr
                            }
                        }
                    }
                    listOf("hls4", "hls2", "hls3", "hls").forEach { key ->
                        val rawLink = entries[key].orEmpty()
                        if (rawLink.isNotBlank()) {
                            val resolved = VideoStreamExtractor.cleanMediaUrl(rawLink, pageUrl)
                            if (resolved.startsWith("http", ignoreCase = true) &&
                                !VideoStreamExtractor.isAdOrTrackerUrl(resolved) &&
                                !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                                seen.add(resolved)
                            ) {
                                val hlsTag = if (key == "hls4") "$labelPrefix · HLS4" else "$labelPrefix · HLS"
                                out.add(
                                    ExtractedStream(
                                        label = hlsTag,
                                        url = resolved,
                                        isDirectMedia = true,
                                        refererUrl = pageUrl,
                                        originUrl = origin,
                                        userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                    )
                                )
                            }
                        }
                    }
                }

                HLS_VARIANT_REGEX.findAll(unescaped)
                    .sortedByDescending { it.groupValues[1].toIntOrNull() ?: 0 }
                    .forEach { match ->
                        val resolved = VideoStreamExtractor.cleanMediaUrl(match.groupValues[2], pageUrl)
                        if (resolved.startsWith("http", ignoreCase = true) &&
                            !VideoStreamExtractor.isAdOrTrackerUrl(resolved) &&
                            !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                            seen.add(resolved)
                        ) {
                            out.add(
                                ExtractedStream(
                                    label = "$labelPrefix · HLS",
                                    url = resolved,
                                    isDirectMedia = true,
                                    refererUrl = pageUrl,
                                    originUrl = origin,
                                    userAgent = DefaultWebPageFetcher.DESKTOP_UA
                                )
                            )
                        }
                    }

                SOURCES_FILE_REGEX.findAll(unescaped).forEach { match ->
                    val resolved = VideoStreamExtractor.cleanMediaUrl(match.groupValues[1], pageUrl)
                    if (resolved.startsWith("http", ignoreCase = true) &&
                        VideoStreamExtractor.isDirectVideoUrl(resolved) &&
                        !VideoStreamExtractor.isAdOrTrackerUrl(resolved) &&
                        !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                        seen.add(resolved)
                    ) {
                        out.add(
                            ExtractedStream(
                                label = "$labelPrefix · Directo",
                                url = resolved,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }

                JS_FILE_PROP_REGEX.findAll(unescaped).forEach { match ->
                    val resolved = VideoStreamExtractor.cleanMediaUrl(match.groupValues[1], pageUrl)
                    if (resolved.startsWith("http", ignoreCase = true) &&
                        VideoStreamExtractor.isDirectVideoUrl(resolved) &&
                        !VideoStreamExtractor.isAdOrTrackerUrl(resolved) &&
                        !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(resolved) &&
                        seen.add(resolved)
                    ) {
                        out.add(
                            ExtractedStream(
                                label = "$labelPrefix · Directo",
                                url = resolved,
                                isDirectMedia = true,
                                refererUrl = pageUrl,
                                originUrl = origin,
                                userAgent = DefaultWebPageFetcher.DESKTOP_UA
                            )
                        )
                    }
                }
            }

            if (out.isEmpty()) {
                Log.d(TAG, "No inline HLS/MP4 found inside VidHide HTML for $pageUrl")
            }
            return VideoStreamExtractor.rankAndDeduplicateStreams(out)
        }

        private fun extractOrigin(url: String): String {
            return runCatching {
                val uri = URI(url.trim())
                if (uri.scheme != null && uri.host != null) {
                    val portPart = if (uri.port != -1) ":${uri.port}" else ""
                    "${uri.scheme}://${uri.host}$portPart"
                } else ""
            }.getOrDefault("")
        }
    }
}
