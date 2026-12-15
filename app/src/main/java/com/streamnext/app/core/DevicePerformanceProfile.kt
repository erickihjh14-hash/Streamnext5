package com.streamnext.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PerformanceTier {
    LOW_END,
    STANDARD
}

enum class AppPerformanceMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        label = "Automático (Según dispositivo)",
        shortLabel = "Auto",
        description = "Reduce automáticamente la carga gráfica en equipos de gama baja y mantiene fluidez total en equipos modernos."
    ),
    ULTRA_LIGHT(
        label = "Ultra Ligero (Gama Baja / Cero Lag)",
        shortLabel = "Ultra Ligero",
        description = "Mínimo consumo de RAM y GPU: tarjetas ligeras sin degradados pesados, pósters RGB565 y carga ultrarrápida."
    ),
    BALANCED(
        label = "Equilibrado (Rápido y Nítido)",
        shortLabel = "Equilibrado",
        description = "Equilibra nitidez visual, caché rápida y fluidez estable en pantallas HD y Full HD."
    ),
    HIGH_PERFORMANCE(
        label = "Máximo Rendimiento (Calidad Total)",
        shortLabel = "Máximo",
        description = "Precarga ampliada, máxima nitidez de carátulas y margen completo para 4K y mejoras visuales."
    )
}

enum class CompatTier {
    LEGACY_TV_OR_LOW_END,
    MAINSTREAM,
    FLAGSHIP
}

@Immutable
data class AdaptiveExoBufferSpec(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Int,
    val underMemoryPressure: Boolean
)

data class DevicePerformanceProfile(
    val tier: PerformanceTier,
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val coilMemoryCachePercent: Double,
    val coilDiskCacheBytes: Long,
    val allowRgb565Bitmaps: Boolean,
    val posterDecodeWidth: Int,
    val posterDecodeHeight: Int,
    val backdropDecodeWidth: Int,
    val backdropDecodeHeight: Int,
    val exoMinBufferMs: Int,
    val exoMaxBufferMs: Int,
    val exoBufferForPlaybackMs: Int,
    val exoBufferForPlaybackAfterRebufferMs: Int,
    val exoTargetBufferBytes: Int,
    val exoMaxVideoWidth: Int,
    val exoMaxVideoHeight: Int,
    val httpCacheBytes: Long,
    val httpMaxIdleConnections: Int,
    val glTexturePoolSize: Int,
    val compatTier: CompatTier = if (tier == PerformanceTier.LOW_END) CompatTier.LEGACY_TV_OR_LOW_END else CompatTier.MAINSTREAM,
    val catalogConcurrency: Int = if (tier == PerformanceTier.LOW_END) 3 else 8,
    val searchConcurrency: Int = if (tier == PerformanceTier.LOW_END) 3 else 12,
    val verificationConcurrency: Int = if (tier == PerformanceTier.LOW_END) 2 else 4,
    val httpMaxRequests: Int = if (tier == PerformanceTier.LOW_END) 24 else 96,
    val httpMaxRequestsPerHost: Int = if (tier == PerformanceTier.LOW_END) 4 else 16,
    val crossSiteSearchConcurrency: Int = if (tier == PerformanceTier.LOW_END) 2 else 6,
    val crossSiteExtractConcurrency: Int = if (tier == PerformanceTier.LOW_END) 1 else 4,
    val searchWave1Size: Int = if (tier == PerformanceTier.LOW_END) 4 else 10,
    val searchEmitThrottleMs: Long = if (tier == PerformanceTier.LOW_END) 240L else 100L,
    val preferDirectLightweightPlayback: Boolean = tier == PerformanceTier.LOW_END
) {
    val isLowEnd: Boolean
        get() = tier == PerformanceTier.LOW_END

    /** True when heavy gradients, decorative overlays and shimmer animations should be minimized. */
    val reduceVisualEffects: Boolean
        get() = isLowEnd

    /**
     * Calcula un buffer ligero adaptable para ExoPlayer combinando el perfil de hardware
     * con la RAM libre actual del dispositivo para evitar OOM y arrancar casi al instante.
     */
    fun computeAdaptiveExoBuffer(
        availableRamMb: Long,
        isSystemLowMemory: Boolean,
        scaleFactor: Float = 1f
    ): AdaptiveExoBufferSpec {
        val underPressure = isSystemLowMemory || (availableRamMb in 1L..520L)
        val ramFactor = when {
            underPressure -> 0.55f
            isLowEnd || (availableRamMb in 1L..900L) -> 0.78f
            else -> 1.0f
        }
        val combined = (scaleFactor * ramFactor).coerceIn(0.35f, 1.25f)
        val minBuf = (exoMinBufferMs * combined).toInt().coerceIn(2_500, 12_000)
        val maxBuf = (exoMaxBufferMs * combined).toInt().coerceAtLeast(minBuf + 3_500).coerceAtMost(28_000)
        val playStart = (exoBufferForPlaybackMs * combined).toInt().coerceIn(500, 800)
        val rebuffer = (exoBufferForPlaybackAfterRebufferMs * combined).toInt().coerceIn(1_500, 2_500)
        val targetBytes = (exoTargetBufferBytes * combined).toInt()
            .coerceIn(3 * 1024 * 1024, if (underPressure) 6 * 1024 * 1024 else 24 * 1024 * 1024)
        return AdaptiveExoBufferSpec(
            minBufferMs = minBuf,
            maxBufferMs = maxBuf,
            bufferForPlaybackMs = playStart,
            bufferForPlaybackAfterRebufferMs = rebuffer,
            targetBufferBytes = targetBytes,
            underMemoryPressure = underPressure
        )
    }

    /** Applies an explicit user performance mode override on top of hardware capabilities. */
    fun withModeOverride(mode: AppPerformanceMode): DevicePerformanceProfile {
        return when (mode) {
            AppPerformanceMode.AUTO -> this
            AppPerformanceMode.ULTRA_LIGHT -> copy(
                tier = PerformanceTier.LOW_END,
                compatTier = CompatTier.LEGACY_TV_OR_LOW_END,
                coilMemoryCachePercent = 0.06,
                coilDiskCacheBytes = 10L * 1024L * 1024L,
                allowRgb565Bitmaps = true,
                posterDecodeWidth = 180,
                posterDecodeHeight = 270,
                backdropDecodeWidth = 480,
                backdropDecodeHeight = 270,
                exoMinBufferMs = 3_500,
                exoMaxBufferMs = 10_000,
                exoBufferForPlaybackMs = 210,
                exoBufferForPlaybackAfterRebufferMs = 600,
                exoTargetBufferBytes = 5 * 1024 * 1024,
                exoMaxVideoWidth = 1280,
                exoMaxVideoHeight = 720,
                httpCacheBytes = 4L * 1024L * 1024L,
                httpMaxIdleConnections = 4,
                glTexturePoolSize = 2,
                catalogConcurrency = 2,
                searchConcurrency = 2,
                verificationConcurrency = 2,
                httpMaxRequests = 20,
                httpMaxRequestsPerHost = 4,
                crossSiteSearchConcurrency = 2,
                crossSiteExtractConcurrency = 1,
                searchWave1Size = 3,
                searchEmitThrottleMs = 280L,
                preferDirectLightweightPlayback = true
            )
            AppPerformanceMode.BALANCED -> copy(
                tier = if (isLowRamDevice) PerformanceTier.LOW_END else PerformanceTier.STANDARD,
                compatTier = if (isLowRamDevice) CompatTier.LEGACY_TV_OR_LOW_END else CompatTier.MAINSTREAM,
                coilMemoryCachePercent = 0.16,
                coilDiskCacheBytes = 40L * 1024L * 1024L,
                allowRgb565Bitmaps = isLowRamDevice || totalRamMb <= LOW_END_RAM_THRESHOLD_MB,
                posterDecodeWidth = 260,
                posterDecodeHeight = 390,
                backdropDecodeWidth = 768,
                backdropDecodeHeight = 432,
                exoMinBufferMs = 6_500,
                exoMaxBufferMs = 18_000,
                exoBufferForPlaybackMs = 190,
                exoBufferForPlaybackAfterRebufferMs = 620,
                exoTargetBufferBytes = 12 * 1024 * 1024,
                exoMaxVideoWidth = 1920,
                exoMaxVideoHeight = 1080,
                httpCacheBytes = 10L * 1024L * 1024L,
                httpMaxIdleConnections = 14,
                glTexturePoolSize = 4,
                catalogConcurrency = 7,
                searchConcurrency = 12,
                verificationConcurrency = 4,
                httpMaxRequests = 96,
                httpMaxRequestsPerHost = 14,
                crossSiteSearchConcurrency = 5,
                crossSiteExtractConcurrency = 3,
                searchWave1Size = 10,
                searchEmitThrottleMs = 110L,
                preferDirectLightweightPlayback = isLowRamDevice
            )
            AppPerformanceMode.HIGH_PERFORMANCE -> copy(
                tier = PerformanceTier.STANDARD,
                compatTier = CompatTier.FLAGSHIP,
                coilMemoryCachePercent = 0.22,
                coilDiskCacheBytes = 64L * 1024L * 1024L,
                allowRgb565Bitmaps = false,
                posterDecodeWidth = 340,
                posterDecodeHeight = 510,
                backdropDecodeWidth = 1080,
                backdropDecodeHeight = 608,
                exoMinBufferMs = 9_000,
                exoMaxBufferMs = 26_000,
                exoBufferForPlaybackMs = 180,
                exoBufferForPlaybackAfterRebufferMs = 640,
                exoTargetBufferBytes = 22 * 1024 * 1024,
                exoMaxVideoWidth = 3840,
                exoMaxVideoHeight = 2160,
                httpCacheBytes = 16L * 1024L * 1024L,
                httpMaxIdleConnections = 24,
                glTexturePoolSize = 6,
                catalogConcurrency = 10,
                searchConcurrency = 16,
                verificationConcurrency = 5,
                httpMaxRequests = 128,
                httpMaxRequestsPerHost = 20,
                crossSiteSearchConcurrency = 6,
                crossSiteExtractConcurrency = 4,
                searchWave1Size = 12,
                searchEmitThrottleMs = 90L,
                preferDirectLightweightPlayback = false
            )
        }
    }

    companion object {
        /** Dispositivos <= 4 GB de RAM en Android moderno necesitan modo ligero automático para fluidez real. */
        private const val LOW_END_RAM_THRESHOLD_MB = 4096L

        @Volatile
        private var cachedProfile: DevicePerformanceProfile? = null

        @Volatile
        private var cachedOverrideMode: AppPerformanceMode? = null

        @Volatile
        private var cachedEffectiveProfile: DevicePerformanceProfile? = null

        /** Consulta rápida de RAM disponible en tiempo real (en MB) y bandera lowMemory del sistema. */
        fun readLiveMemorySnapshot(context: Context): Pair<Long, Boolean> {
            val appContext = context.applicationContext ?: context
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return 2048L to false
            val memInfo = ActivityManager.MemoryInfo()
            return runCatching {
                am.getMemoryInfo(memInfo)
                val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
                availMb to memInfo.lowMemory
            }.getOrDefault(2048L to false)
        }

        fun isUnderMemoryPressure(context: Context): Boolean {
            val (availMb, isLow) = readLiveMemorySnapshot(context)
            return isLow || (availMb in 1L..520L)
        }

        fun fromContext(context: Context): DevicePerformanceProfile {
            val base = cachedProfile ?: run {
                val appContext = context.applicationContext ?: context
                val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                val totalRamMb = runCatching {
                    am?.getMemoryInfo(memInfo)
                    if (memInfo.totalMem > 0L) memInfo.totalMem / (1024L * 1024L) else 4096L
                }.getOrDefault(4096L)
                val isLowRamFlag = runCatching { am?.isLowRamDevice ?: false }.getOrDefault(false)
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                computeProfile(
                    isLowRamFlag = isLowRamFlag,
                    totalRamMb = totalRamMb,
                    cpuCores = cores,
                    sdkInt = Build.VERSION.SDK_INT
                ).also { cachedProfile = it }
            }
            AppPerformanceManager.init(context)
            val currentMode = AppPerformanceManager.modeFlow.value
            val cachedMode = cachedOverrideMode
            val cachedEffective = cachedEffectiveProfile
            if (cachedMode == currentMode && cachedEffective != null) {
                return cachedEffective
            }
            return base.withModeOverride(currentMode).also {
                cachedOverrideMode = currentMode
                cachedEffectiveProfile = it
            }
        }

        fun computeProfile(
            isLowRamFlag: Boolean,
            totalRamMb: Long,
            cpuCores: Int,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): DevicePerformanceProfile {
            val isLowEnd = isLowRamFlag ||
                (totalRamMb in 1L..LOW_END_RAM_THRESHOLD_MB) ||
                (cpuCores <= 4) ||
                sdkInt <= Build.VERSION_CODES.Q

            val isFlagship = !isLowEnd &&
                totalRamMb >= 6144L &&
                cpuCores >= 8 &&
                sdkInt >= Build.VERSION_CODES.S

            val isSevereLowRam = isLowRamFlag || (totalRamMb in 1L..2560L) || cpuCores <= 4

            return if (isLowEnd) {
                DevicePerformanceProfile(
                    tier = PerformanceTier.LOW_END,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamFlag,
                    cpuCores = cpuCores,
                    coilMemoryCachePercent = if (isSevereLowRam) 0.06 else 0.08,
                    coilDiskCacheBytes = 10L * 1024L * 1024L,
                    allowRgb565Bitmaps = true,
                    posterDecodeWidth = if (isSevereLowRam) 180 else 210,
                    posterDecodeHeight = if (isSevereLowRam) 270 else 315,
                    backdropDecodeWidth = if (isSevereLowRam) 480 else 560,
                    backdropDecodeHeight = if (isSevereLowRam) 270 else 315,
                    exoMinBufferMs = if (isSevereLowRam) 3_500 else 4_800,
                    exoMaxBufferMs = if (isSevereLowRam) 10_000 else 13_000,
                    exoBufferForPlaybackMs = 220,
                    exoBufferForPlaybackAfterRebufferMs = if (isSevereLowRam) 600 else 680,
                    exoTargetBufferBytes = if (isSevereLowRam) 5 * 1024 * 1024 else 7 * 1024 * 1024,
                    exoMaxVideoWidth = if (isSevereLowRam) 1280 else 1920,
                    exoMaxVideoHeight = if (isSevereLowRam) 720 else 1080,
                    httpCacheBytes = 4L * 1024L * 1024L,
                    httpMaxIdleConnections = 4,
                    glTexturePoolSize = 2,
                    compatTier = CompatTier.LEGACY_TV_OR_LOW_END,
                    catalogConcurrency = if (isSevereLowRam) 2 else 3,
                    searchConcurrency = if (isSevereLowRam) 2 else 3,
                    verificationConcurrency = 2,
                    httpMaxRequests = if (isSevereLowRam) 18 else 26,
                    httpMaxRequestsPerHost = if (isSevereLowRam) 4 else 5,
                    crossSiteSearchConcurrency = 2,
                    crossSiteExtractConcurrency = 1,
                    searchWave1Size = if (isSevereLowRam) 3 else 4,
                    searchEmitThrottleMs = if (isSevereLowRam) 280L else 220L,
                    preferDirectLightweightPlayback = true
                )
            } else if (isFlagship) {
                DevicePerformanceProfile(
                    tier = PerformanceTier.STANDARD,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamFlag,
                    cpuCores = cpuCores,
                    coilMemoryCachePercent = 0.22,
                    coilDiskCacheBytes = 64L * 1024L * 1024L,
                    allowRgb565Bitmaps = false,
                    posterDecodeWidth = 340,
                    posterDecodeHeight = 510,
                    backdropDecodeWidth = 1080,
                    backdropDecodeHeight = 608,
                    exoMinBufferMs = 9_000,
                    exoMaxBufferMs = 24_000,
                    exoBufferForPlaybackMs = 180,
                    exoBufferForPlaybackAfterRebufferMs = 640,
                    exoTargetBufferBytes = 20 * 1024 * 1024,
                    exoMaxVideoWidth = 3840,
                    exoMaxVideoHeight = 2160,
                    httpCacheBytes = 16L * 1024L * 1024L,
                    httpMaxIdleConnections = 24,
                    glTexturePoolSize = 5,
                    compatTier = CompatTier.FLAGSHIP,
                    catalogConcurrency = 10,
                    searchConcurrency = 16,
                    verificationConcurrency = 5,
                    httpMaxRequests = 128,
                    httpMaxRequestsPerHost = 20,
                    crossSiteSearchConcurrency = 6,
                    crossSiteExtractConcurrency = 4,
                    searchWave1Size = 12,
                    searchEmitThrottleMs = 90L,
                    preferDirectLightweightPlayback = false
                )
            } else {
                DevicePerformanceProfile(
                    tier = PerformanceTier.STANDARD,
                    totalRamMb = totalRamMb,
                    isLowRamDevice = isLowRamFlag,
                    cpuCores = cpuCores,
                    coilMemoryCachePercent = 0.18,
                    coilDiskCacheBytes = 48L * 1024L * 1024L,
                    allowRgb565Bitmaps = false,
                    posterDecodeWidth = 280,
                    posterDecodeHeight = 420,
                    backdropDecodeWidth = 854,
                    backdropDecodeHeight = 480,
                    exoMinBufferMs = 7_500,
                    exoMaxBufferMs = 20_000,
                    exoBufferForPlaybackMs = 190,
                    exoBufferForPlaybackAfterRebufferMs = 620,
                    exoTargetBufferBytes = 15 * 1024 * 1024,
                    exoMaxVideoWidth = 1920,
                    exoMaxVideoHeight = 1080,
                    httpCacheBytes = 12L * 1024L * 1024L,
                    httpMaxIdleConnections = 16,
                    glTexturePoolSize = 4,
                    compatTier = CompatTier.MAINSTREAM,
                    catalogConcurrency = 8,
                    searchConcurrency = 12,
                    verificationConcurrency = 4,
                    httpMaxRequests = 96,
                    httpMaxRequestsPerHost = 16,
                    crossSiteSearchConcurrency = 5,
                    crossSiteExtractConcurrency = 3,
                    searchWave1Size = 10,
                    searchEmitThrottleMs = 110L,
                    preferDirectLightweightPlayback = false
                )
            }
        }
    }
}

object AppPerformanceManager {
    private const val PREFS_NAME = "cinehub_performance_mode_prefs"
    private const val KEY_PERF_MODE = "app_performance_mode"
    private const val KEY_FAST_UI_MODE = "app_fast_ui_zero_anim"

    @Volatile
    private var initialized = false

    private val _modeFlow = MutableStateFlow(AppPerformanceMode.AUTO)
    val modeFlow: StateFlow<AppPerformanceMode> = _modeFlow.asStateFlow()

    /**
     * Modo Ultra Rápido activo por defecto: elimina animaciones, sombras,
     * degradados pesados y recorta la decodificación de pósters para máxima respuesta.
     */
    private val _fastUiModeFlow = MutableStateFlow(true)
    val fastUiModeFlow: StateFlow<Boolean> = _fastUiModeFlow.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY_PERF_MODE, null)
            val parsed = saved?.let { name -> AppPerformanceMode.entries.firstOrNull { it.name == name } }
            if (parsed != null) {
                _modeFlow.value = parsed
            }
            _fastUiModeFlow.value = prefs.getBoolean(KEY_FAST_UI_MODE, true)
            initialized = true
        }
    }

    fun setMode(context: Context, mode: AppPerformanceMode) {
        init(context)
        _modeFlow.value = mode
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PERF_MODE, mode.name)
            .apply()
    }

    fun setFastUiMode(context: Context, enabled: Boolean) {
        init(context)
        _fastUiModeFlow.value = enabled
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FAST_UI_MODE, enabled)
            .apply()
    }
}

@Immutable
data class UiPerformanceState(
    val profile: DevicePerformanceProfile,
    val networkPolicy: EffectiveNetworkPolicy,
    val reducedGraphics: Boolean,
    val isTv: Boolean = false,
    val fastUiMode: Boolean = true
)

val LocalUiPerformanceState = staticCompositionLocalOf<UiPerformanceState?> { null }
