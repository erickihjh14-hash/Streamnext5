package com.streamnext.app.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Scale
import com.streamnext.app.core.AppNetworkOptimizer
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.data.extractor.ResilientDns
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.File
import java.util.concurrent.TimeUnit

object CineHubImageLoader {
    @Volatile
    private var installed = false
    private val prefetchedUrls = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )

    fun installIfNeeded(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val profile = DevicePerformanceProfile.fromContext(appContext)
            val useHardwareBitmaps = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
            val imageOkHttp = OkHttpClient.Builder()
                .dns(ResilientDns)
                .dispatcher(
                    Dispatcher().apply {
                        maxRequests = if (profile.isLowEnd) 12 else 48
                        maxRequestsPerHost = if (profile.isLowEnd) 4 else 12
                    }
                )
                .connectionPool(ConnectionPool(profile.httpMaxIdleConnections.coerceAtLeast(4), 3, TimeUnit.MINUTES))
                .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            val loader = ImageLoader.Builder(appContext)
                .okHttpClient(imageOkHttp)
                .memoryCache {
                    MemoryCache.Builder(appContext)
                        .maxSizePercent(profile.coilMemoryCachePercent)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(appContext.cacheDir, "streamnext_img_cache"))
                        .maxSizeBytes(profile.coilDiskCacheBytes)
                        .build()
                }
                .allowHardware(useHardwareBitmaps)
                .allowRgb565(profile.allowRgb565Bitmaps)
                // v1.4: crossfade corto en equipos capaces (la
                // aparición de pósters deja de ser un parpadeo).
                .crossfade(if (profile.isLowEnd) 0 else 180)
                .respectCacheHeaders(false)
                .build()
            Coil.setImageLoader(loader)
            installed = true
        }
    }

    fun trimMemory(context: Context) {
        prefetchedUrls.clear()
        runCatching {
            Coil.imageLoader(context.applicationContext).memoryCache?.clear()
        }
    }

    fun prefetchPosters(context: Context, urls: List<String>) {
        if (urls.isEmpty()) return
        installIfNeeded(context)
        val appContext = context.applicationContext
        val profile = DevicePerformanceProfile.fromContext(appContext)
        // En gama baja o bajo presión de memoria, evitar precargas de pósters para no competir con la UI ni saturar RAM
        if (profile.isLowEnd || DevicePerformanceProfile.isUnderMemoryPressure(appContext)) return
        val policy = AppNetworkOptimizer.currentPolicy(appContext, profile)
        if (!policy.allowPosterPrefetch) return
        val fastUi = com.streamnext.app.core.AppPerformanceManager.fastUiModeFlow.value
        val loader = Coil.imageLoader(appContext)
        val limit = policy.maxPosterPrefetchCount.coerceAtMost(if (fastUi) 10 else 16)
        val targetW = if (fastUi) minOf(policy.posterDecodeWidth, 220) else policy.posterDecodeWidth
        val targetH = if (fastUi) minOf(policy.posterDecodeHeight, 330) else policy.posterDecodeHeight
        val useRgb565 = fastUi || policy.forceRgb565Posters || profile.allowRgb565Bitmaps
        if (prefetchedUrls.size > 200) {
            prefetchedUrls.clear()
        }
        urls.asSequence()
            .filter { it.isNotBlank() && it.startsWith("http", ignoreCase = true) }
            .distinct()
            .filter { prefetchedUrls.add(it) }
            .take(limit)
            .forEach { url ->
                loader.enqueue(
                    ImageRequest.Builder(appContext)
                        .data(url)
                        .size(targetW, targetH)
                        .scale(Scale.FILL)
                        .allowRgb565(useRgb565)
                        .crossfade(false)
                        .build()
                )
            }
    }
}

@Composable
fun rememberPosterImageRequest(url: String): ImageRequest {
    val context = LocalContext.current
    val sharedState = com.streamnext.app.core.LocalUiPerformanceState.current
    val (profile, policy) = if (sharedState != null) {
        sharedState.profile to sharedState.networkPolicy
    } else {
        val netMode by AppNetworkOptimizer.modeFlow.collectAsStateWithLifecycle()
        val perfMode by com.streamnext.app.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
        val resolvedProfile = remember(context, perfMode) { DevicePerformanceProfile.fromContext(context) }
        val resolvedPolicy = remember(netMode, resolvedProfile) { AppNetworkOptimizer.currentPolicy(context, resolvedProfile) }
        resolvedProfile to resolvedPolicy
    }
    val fastUi = sharedState?.fastUiMode ?: com.streamnext.app.core.AppPerformanceManager.fastUiModeFlow.value
    val baseWidth = minOf(policy.posterDecodeWidth, profile.posterDecodeWidth)
    val baseHeight = minOf(policy.posterDecodeHeight, profile.posterDecodeHeight)
    val width = if (profile.isLowEnd) minOf(baseWidth, 180) else if (fastUi) minOf(baseWidth, 240) else baseWidth
    val height = if (profile.isLowEnd) minOf(baseHeight, 270) else if (fastUi) minOf(baseHeight, 360) else baseHeight
    val useRgb565 = profile.isLowEnd || fastUi || policy.forceRgb565Posters || profile.allowRgb565Bitmaps
    val allowHardware = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
    return remember(url, width, height, useRgb565, allowHardware) {
        ImageRequest.Builder(context)
            .data(url)
            .size(width, height)
            .scale(Scale.FILL)
            .allowHardware(allowHardware)
            .allowRgb565(useRgb565)
            .crossfade(false)
            .build()
    }
}

@Composable
fun rememberBackdropImageRequest(url: String): ImageRequest {
    val context = LocalContext.current
    val sharedState = com.streamnext.app.core.LocalUiPerformanceState.current
    val (profile, policy) = if (sharedState != null) {
        sharedState.profile to sharedState.networkPolicy
    } else {
        val netMode by AppNetworkOptimizer.modeFlow.collectAsStateWithLifecycle()
        val perfMode by com.streamnext.app.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
        val resolvedProfile = remember(context, perfMode) { DevicePerformanceProfile.fromContext(context) }
        val resolvedPolicy = remember(netMode, resolvedProfile) { AppNetworkOptimizer.currentPolicy(context, resolvedProfile) }
        resolvedProfile to resolvedPolicy
    }
    val fastUi = sharedState?.fastUiMode ?: com.streamnext.app.core.AppPerformanceManager.fastUiModeFlow.value
    val baseW = if (policy.isDataSavingActive) minOf(560, profile.backdropDecodeWidth) else profile.backdropDecodeWidth
    val baseH = if (policy.isDataSavingActive) minOf(315, profile.backdropDecodeHeight) else profile.backdropDecodeHeight
    val w = if (profile.isLowEnd) minOf(baseW, 480) else if (fastUi) minOf(baseW, 640) else baseW
    val h = if (profile.isLowEnd) minOf(baseH, 270) else if (fastUi) minOf(baseH, 360) else baseH
    val useRgb565 = profile.isLowEnd || fastUi || policy.forceRgb565Posters || profile.allowRgb565Bitmaps
    val allowHardware = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
    return remember(url, w, h, useRgb565, allowHardware) {
        ImageRequest.Builder(context)
            .data(url)
            .size(w, h)
            .scale(Scale.FILL)
            .allowHardware(allowHardware)
            .allowRgb565(useRgb565)
            .crossfade(false)
            .build()
    }
}
