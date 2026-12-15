package com.streamnext.app.data.downloads

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.SessionCookieJar
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
object DownloadCacheHolder {

    private const val CACHE_DIR_NAME = "streamnext_offline_cache"
    private const val HEADERS_PREFS_NAME = "streamnext_download_headers"
    private const val HEADERS_MAP_KEY = "headers_by_url_v1"

    @Volatile
    private var databaseProvider: DatabaseProvider? = null

    @Volatile
    private var downloadCache: SimpleCache? = null

    @Volatile
    private var downloadManager: DownloadManager? = null

    private val headersByUrl = ConcurrentHashMap<String, Map<String, String>>()
    private val headersByOrigin = ConcurrentHashMap<String, Map<String, String>>()

    @Volatile
    private var headersLoadedFromPrefs = false

    @Synchronized
    fun getDatabaseProvider(context: Context): DatabaseProvider {
        databaseProvider?.let { return it }
        return StandaloneDatabaseProvider(context.applicationContext).also {
            databaseProvider = it
        }
    }

    @Synchronized
    fun getCache(context: Context): Cache {
        downloadCache?.let { return it }
        val appCtx = context.applicationContext
        val cacheDir = File(appCtx.noBackupFilesDir, CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
        return SimpleCache(
            cacheDir,
            NoOpCacheEvictor(),
            getDatabaseProvider(appCtx)
        ).also {
            downloadCache = it
        }
    }

    @Synchronized
    fun getDownloadManager(context: Context): DownloadManager {
        downloadManager?.let { return it }
        val appCtx = context.applicationContext
        ensureHeadersLoaded(appCtx)
        val upstreamFactory = buildUpstreamDataSourceFactory(appCtx)
        return DownloadManager(
            appCtx,
            getDatabaseProvider(appCtx),
            getCache(appCtx),
            upstreamFactory,
            Executors.newFixedThreadPool(4)
        ).apply {
            maxParallelDownloads = 2
            minRetryCount = 2
        }.also {
            downloadManager = it
        }
    }

    fun registerHeaders(
        context: Context,
        streamUrl: String,
        headers: Map<String, String>
    ) {
        if (streamUrl.isBlank() || headers.isEmpty()) return
        val appCtx = context.applicationContext
        ensureHeadersLoaded(appCtx)
        val sanitized = headers.filterKeys {
            it.isNotBlank() &&
                !it.equals("Host", ignoreCase = true) &&
                !it.equals("Content-Length", ignoreCase = true) &&
                !it.equals("Connection", ignoreCase = true) &&
                !it.equals("Range", ignoreCase = true)
        }
        if (sanitized.isEmpty()) return
        headersByUrl[streamUrl] = sanitized
        extractOrigin(streamUrl)?.let { origin ->
            headersByOrigin[origin] = sanitized
        }
        persistHeaders(appCtx)
    }

    fun resolveHeadersForUri(context: Context, uri: Uri): Map<String, String> {
        ensureHeadersLoaded(context.applicationContext)
        val raw = uri.toString()
        headersByUrl[raw]?.let { return it }
        extractOrigin(raw)?.let { origin ->
            headersByOrigin[origin]?.let { return it }
        }
        return mapOf(
            "User-Agent" to DefaultWebPageFetcher.DESKTOP_UA,
            "Accept" to "*/*"
        )
    }

    fun buildUpstreamDataSourceFactory(context: Context): DataSource.Factory {
        val appCtx = context.applicationContext
        val client = DefaultWebPageFetcher.createStreamingOkHttpClient(
            maxIdleConnections = 8,
            useHttp1Only = false
        )
        val okHttpFactory = OkHttpDataSource.Factory(client)
        return ResolvingDataSource.Factory(okHttpFactory) { dataSpec ->
            val headers = resolveHeadersForUri(appCtx, dataSpec.uri)
            runCatching { SessionCookieJar.importCookiesFromWebView(dataSpec.uri.toString()) }
            if (headers.isEmpty()) {
                dataSpec
            } else {
                dataSpec.buildUpon()
                    .setHttpRequestHeaders(headers)
                    .build()
            }
        }
    }

    fun buildReadOnlyOfflineDataSourceFactory(context: Context): CacheDataSource.Factory {
        return CacheDataSource.Factory()
            .setCache(getCache(context.applicationContext))
            .setUpstreamDataSourceFactory(null)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun getCachedDownloadRequest(context: Context, downloadId: String): DownloadRequest? {
        return runCatching {
            getDownloadManager(context.applicationContext)
                .downloadIndex
                .getDownload(downloadId)
                ?.request
        }.getOrNull()
    }

    fun getCacheSizeBytes(context: Context): Long {
        return runCatching {
            getCache(context.applicationContext).cacheSpace.coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    private fun ensureHeadersLoaded(context: Context) {
        if (headersLoadedFromPrefs) return
        synchronized(this) {
            if (headersLoadedFromPrefs) return
            runCatching {
                val prefs = context.getSharedPreferences(HEADERS_PREFS_NAME, Context.MODE_PRIVATE)
                val rawJson = prefs.getString(HEADERS_MAP_KEY, null).orEmpty()
                if (rawJson.isNotBlank()) {
                    val root = JSONObject(rawJson)
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val url = keys.next()
                        val obj = root.optJSONObject(url) ?: continue
                        val map = buildMap {
                            val hk = obj.keys()
                            while (hk.hasNext()) {
                                val h = hk.next()
                                val v = obj.optString(h)
                                if (h.isNotBlank() && v.isNotBlank()) put(h, v)
                            }
                        }
                        if (map.isNotEmpty()) {
                            headersByUrl[url] = map
                            extractOrigin(url)?.let { headersByOrigin[it] = map }
                        }
                    }
                }
            }
            headersLoadedFromPrefs = true
        }
    }

    private fun persistHeaders(context: Context) {
        runCatching {
            val root = JSONObject()
            headersByUrl.entries.take(60).forEach { (url, map) ->
                val obj = JSONObject()
                map.forEach { (k, v) -> obj.put(k, v) }
                root.put(url, obj)
            }
            context.getSharedPreferences(HEADERS_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(HEADERS_MAP_KEY, root.toString())
                .apply()
        }
    }

    private fun extractOrigin(rawUrl: String): String? {
        return runCatching {
            val u = URI(rawUrl)
            val scheme = u.scheme ?: return@runCatching null
            val host = u.host ?: return@runCatching null
            val port = if (u.port != -1) ":${u.port}" else ""
            "$scheme://$host$port"
        }.getOrNull()
    }
}
