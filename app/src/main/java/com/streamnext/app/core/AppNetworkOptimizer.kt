package com.streamnext.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.streamnext.app.player.VideoResolutionPreference
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkDataMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        label = "Automático (Wi-Fi Veloz / Ahorro Móvil)",
        shortLabel = "Auto",
        description = "Máxima velocidad y precarga en Wi-Fi; ahorro inteligente de megas en datos móviles."
    ),
    TURBO(
        label = "Turbo (Máxima Velocidad)",
        shortLabel = "Turbo",
        description = "Precarga anticipada de episodios, búsqueda ampliada y máxima calidad sin límites."
    ),
    DATA_SAVER(
        label = "Ahorro de Datos (Bajo Consumo)",
        shortLabel = "Ahorro MB",
        description = "Reduce hasta un 70% el consumo de internet sin afectar la fluidez ni la rapidez de la app."
    )
}

enum class RelayMode(
    val label: String,
    val shortLabel: String
) {
    FALLBACK_ONLY(
        label = "Automático si falla directo",
        shortLabel = "Solo en fallos"
    ),
    ALWAYS(
        label = "Siempre por Relay Proxy",
        shortLabel = "Siempre"
    ),
    OFF(
        label = "Relay desactivado",
        shortLabel = "Desactivado"
    )
}

@Immutable
data class NetworkEnvironmentSnapshot(
    val isConnected: Boolean = true,
    val isMetered: Boolean = false,
    val systemDataSaverEnabled: Boolean = false
)

@Immutable
data class EffectiveNetworkPolicy(
    val mode: NetworkDataMode,
    val isDataSavingActive: Boolean,
    val allowBackgroundPrefetch: Boolean,
    val allowPosterPrefetch: Boolean,
    val maxPosterPrefetchCount: Int,
    val posterDecodeWidth: Int,
    val posterDecodeHeight: Int,
    val forceRgb565Posters: Boolean,
    val capibaraPresetProbeLimit: Int,
    val searchVerificationLimit: Int,
    val aiVerificationConcurrency: Int,
    val maxStreamBitrateBps: Int,
    val recommendedVideoResolution: VideoResolutionPreference,
    val loadBufferScale: Float
)

/**
 * Gestor inteligente de consumo de Internet y aceleración general de la app:
 * - Detecta redes medidas (datos móviles / Data Saver del sistema) o preferencia manual del usuario.
 * - Elimina descargas especulativas innecesarias cuando se busca ahorrar megas, manteniendo
 *   caché instantánea en memoria/disco para que la app siga respondiendo en milisegundos.
 * - En Wi-Fi / Turbo habilita precarga paralela, calentamiento TCP/TLS y búfer adaptativo rápido.
 * - Gestiona el Relay Proxy opcional (Cloudflare Worker / proxy HTTP) para evadir bloqueos regionales/SSL.
 */
object AppNetworkOptimizer {
    private const val PREFS_NAME = "cinehub_network_optimizer_prefs"
    private const val KEY_NETWORK_DATA_MODE = "network_data_mode"
    private const val KEY_RELAY_URL = "network_relay_url"
    private const val KEY_RELAY_MODE = "network_relay_mode"

    @Volatile
    private var initialized = false

    private val _modeFlow = MutableStateFlow(NetworkDataMode.AUTO)
    val modeFlow: StateFlow<NetworkDataMode> = _modeFlow.asStateFlow()

    private val _relayUrlFlow = MutableStateFlow("")
    val relayUrlFlow: StateFlow<String> = _relayUrlFlow.asStateFlow()

    private val _relayModeFlow = MutableStateFlow(RelayMode.FALLBACK_ONLY)
    val relayModeFlow: StateFlow<RelayMode> = _relayModeFlow.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedName = prefs.getString(KEY_NETWORK_DATA_MODE, null)
            val parsed = savedName?.let { n -> NetworkDataMode.entries.firstOrNull { it.name == n } }
            if (parsed != null) {
                _modeFlow.value = parsed
            }
            _relayUrlFlow.value = prefs.getString(KEY_RELAY_URL, "").orEmpty().trim()
            val savedRelayMode = prefs.getString(KEY_RELAY_MODE, null)
            val parsedRelayMode = savedRelayMode?.let { n -> RelayMode.entries.firstOrNull { it.name == n } }
            if (parsedRelayMode != null) {
                _relayModeFlow.value = parsedRelayMode
            }
            initialized = true
        }
    }

    fun setMode(context: Context, mode: NetworkDataMode) {
        init(context)
        _modeFlow.value = mode
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NETWORK_DATA_MODE, mode.name)
            .apply()
    }

    fun setRelayConfig(context: Context, rawUrl: String, mode: RelayMode) {
        init(context)
        val cleanUrl = rawUrl.trim()
        _relayUrlFlow.value = cleanUrl
        _relayModeFlow.value = mode
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RELAY_URL, cleanUrl)
            .putString(KEY_RELAY_MODE, mode.name)
            .apply()
    }

    fun isValidRelayBaseUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        return runCatching {
            val uri = java.net.URI(trimmed.replace("{url}", "https://example.com"))
            (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun buildRelayTargetUrl(relayBase: String, targetUrl: String): String? {
        val base = relayBase.trim()
        if (!isValidRelayBaseUrl(base)) return null
        val target = targetUrl.trim()
        if (!target.startsWith("http", ignoreCase = true)) return null
        if (target.startsWith(base, ignoreCase = true)) return null
        val targetHost = runCatching { java.net.URI(target).host.orEmpty() }.getOrDefault("")
        if (targetHost == "127.0.0.1" || targetHost.equals("localhost", ignoreCase = true)) return null
        val encoded = runCatching { java.net.URLEncoder.encode(target, "UTF-8") }.getOrNull() ?: return null
        return when {
            base.contains("{url}") -> base.replace("{url}", encoded)
            base.endsWith("url=", ignoreCase = true) || base.endsWith("u=", ignoreCase = true) -> "$base$encoded"
            base.contains("?") -> "$base&url=$encoded"
            else -> "$base?url=$encoded"
        }
    }

    fun resolveActiveRelayUrlForTarget(targetUrl: String, isRetryAfterFailure: Boolean): String? {
        val relayBase = _relayUrlFlow.value
        if (relayBase.isBlank()) return null
        return when (_relayModeFlow.value) {
            RelayMode.OFF -> null
            RelayMode.ALWAYS -> buildRelayTargetUrl(relayBase, targetUrl)
            RelayMode.FALLBACK_ONLY -> if (isRetryAfterFailure) buildRelayTargetUrl(relayBase, targetUrl) else null
        }
    }

    fun detectSnapshot(context: Context): NetworkEnvironmentSnapshot {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching NetworkEnvironmentSnapshot()
            val active = cm.activeNetwork ?: return@runCatching NetworkEnvironmentSnapshot(isConnected = false)
            val caps = cm.getNetworkCapabilities(active)
                ?: return@runCatching NetworkEnvironmentSnapshot(isConnected = false)
            val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isMetered = cm.isActiveNetworkMetered || !unmetered
            val sysSaver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            } else {
                false
            }
            NetworkEnvironmentSnapshot(
                isConnected = connected,
                isMetered = isMetered,
                systemDataSaverEnabled = sysSaver
            )
        }.getOrDefault(NetworkEnvironmentSnapshot())
    }

    fun currentPolicy(
        context: Context? = null,
        perfProfile: DevicePerformanceProfile? = null
    ): EffectiveNetworkPolicy {
        if (context != null) {
            init(context)
        }
        val mode = _modeFlow.value
        val snapshot = context?.let { detectSnapshot(it) } ?: NetworkEnvironmentSnapshot()
        return computePolicy(
            mode = mode,
            snapshot = snapshot,
            isLowEndDevice = perfProfile?.isLowEnd ?: false
        )
    }

    fun computePolicy(
        mode: NetworkDataMode,
        snapshot: NetworkEnvironmentSnapshot,
        isLowEndDevice: Boolean = false
    ): EffectiveNetworkPolicy {
        val savingActive = when (mode) {
            NetworkDataMode.DATA_SAVER -> true
            NetworkDataMode.TURBO -> false
            NetworkDataMode.AUTO -> snapshot.isMetered || snapshot.systemDataSaverEnabled
        }

        return if (savingActive) {
            EffectiveNetworkPolicy(
                mode = mode,
                isDataSavingActive = true,
                allowBackgroundPrefetch = false,
                allowPosterPrefetch = false,
                maxPosterPrefetchCount = 0,
                posterDecodeWidth = 240,
                posterDecodeHeight = 360,
                forceRgb565Posters = true,
                capibaraPresetProbeLimit = 4,
                searchVerificationLimit = 6,
                aiVerificationConcurrency = 3,
                maxStreamBitrateBps = if (mode == NetworkDataMode.DATA_SAVER) 3_500_000 else 5_500_000,
                recommendedVideoResolution = VideoResolutionPreference.HD_720P,
                loadBufferScale = if (mode == NetworkDataMode.DATA_SAVER) 0.85f else 0.78f
            )
        } else {
            val isTurbo = mode == NetworkDataMode.TURBO
            EffectiveNetworkPolicy(
                mode = mode,
                isDataSavingActive = false,
                allowBackgroundPrefetch = true,
                allowPosterPrefetch = true,
                maxPosterPrefetchCount = when {
                    isLowEndDevice -> 8
                    isTurbo -> 18
                    else -> 12
                },
                posterDecodeWidth = if (isLowEndDevice) 280 else 360,
                posterDecodeHeight = if (isLowEndDevice) 420 else 540,
                forceRgb565Posters = isLowEndDevice,
                capibaraPresetProbeLimit = if (isTurbo) 12 else 8,
                searchVerificationLimit = if (isTurbo) 14 else 10,
                aiVerificationConcurrency = if (isTurbo) 6 else 5,
                maxStreamBitrateBps = Int.MAX_VALUE,
                recommendedVideoResolution = VideoResolutionPreference.NATIVE,
                loadBufferScale = if (isTurbo) 1.0f else 0.90f
            )
        }
    }
}
