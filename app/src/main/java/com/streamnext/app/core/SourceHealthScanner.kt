package com.streamnext.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.HostHealthTracker
import com.streamnext.app.data.extractor.HttpStatusException
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.SiteChallengeException
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.extractor.WebPageFetcher
import com.streamnext.app.data.model.PresetStreamingProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

enum class SourceHealthStatus(val label: String) {
    UNKNOWN("Sin escanear"),
    ONLINE("Activa"),
    REPAIRED("Espejo reparado"),
    CAPTCHA("Protegida"),
    DEAD("Caída");

    companion object {
        fun fromName(raw: String): SourceHealthStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

@Immutable
data class SourceHealthRecord(
    val sourceId: String,
    val originalUrl: String,
    val activeUrl: String,
    val status: SourceHealthStatus,
    val latencyMs: Long = 0L,
    val lastCheckedAtMs: Long = 0L,
    val note: String = ""
)

@Immutable
data class SourceHealthState(
    val records: Map<String, SourceHealthRecord> = emptyMap(),
    val isScanning: Boolean = false,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val hideDeadSources: Boolean = true,
    val autoScanOnStartup: Boolean = true,
    val lastScanAtMs: Long = 0L
) {
    val onlineCount: Int
        get() = records.values.count { it.status == SourceHealthStatus.ONLINE }

    val repairedCount: Int
        get() = records.values.count { it.status == SourceHealthStatus.REPAIRED }

    val captchaCount: Int
        get() = records.values.count { it.status == SourceHealthStatus.CAPTCHA }

    val deadCount: Int
        get() = records.values.count { it.status == SourceHealthStatus.DEAD }
}

/**
 * Escáner automático de salud y auto-reparación de dominios/espejos para fuentes predeterminadas.
 *
 * - Sondea en lotes concurrentes acotados (`Semaphore(10)`).
 * - Detecta páginas estacionadas (domain parking), caídas HTTP/DNS o muros de captcha.
 * - Cuando el dominio principal cae, rota automáticamente por los espejos conocidos de
 *   `WebCatalogExtractor.mirrorOriginsFor(...)` y persiste el espejo vivo con menor latencia.
 * - Permite ocultar automáticamente fuentes `DEAD` del Inicio y Búsqueda Global.
 */
object SourceHealthScanner {

    private const val PREFS_NAME = "streamnext_source_health_v1"
    private const val KEY_RECORDS_JSON = "records_json"
    private const val KEY_HIDE_DEAD = "hide_dead_sources"
    private const val KEY_HIDE_DEAD_MIGRATED_V2 = "hide_dead_sources_migrated_v2"
    private const val KEY_AUTO_SCAN_STARTUP = "auto_scan_startup"
    private const val KEY_LAST_SCAN_MS = "last_scan_ms"
    private const val PROBE_TIMEOUT_MS = 3_600L
    private const val FRESH_CACHE_WINDOW_MS = 10L * 60L * 1000L // 10 minutos

    private val PARKED_OR_DEAD_MARKERS = listOf(
        "domain is for sale",
        "buy this domain",
        "sedoparking",
        "hugedomains",
        "dan.com/buy-domain",
        "godaddy.com/domainsearch",
        "this domain has expired",
        "account suspended",
        "site not found",
        "error 522",
        "error 523",
        "error 521",
        "error 526",
        "origin is unreachable",
        "web server is down"
    )

    private var prefs: SharedPreferences? = null

    private val _stateFlow = MutableStateFlow(SourceHealthState())
    val stateFlow: StateFlow<SourceHealthState> = _stateFlow.asStateFlow()

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        // Migración única: ocultar "caídas" era el default y hacía desaparecer
        // ~78 de 134 sitios (un sondeo GET simple no detecta que el sitio
        // responde por WebView). A partir de aquí se muestran todos; el usuario
        // puede volver a activar el filtro desde el panel de salud de fuentes.
        val hideDeadMigrated = sp.getBoolean(KEY_HIDE_DEAD_MIGRATED_V2, false)
        if (!hideDeadMigrated) {
            sp.edit()
                .putBoolean(KEY_HIDE_DEAD_MIGRATED_V2, true)
                .putBoolean(KEY_HIDE_DEAD, false)
                .apply()
        }
        val hideDead = sp.getBoolean(KEY_HIDE_DEAD, false)
        val autoScanStartup = sp.getBoolean(KEY_AUTO_SCAN_STARTUP, true)
        val lastScanMs = sp.getLong(KEY_LAST_SCAN_MS, 0L)
        val restored = parseRecordsJson(sp.getString(KEY_RECORDS_JSON, null))
        _stateFlow.value = SourceHealthState(
            records = restored,
            isScanning = false,
            scannedCount = restored.size,
            totalCount = restored.size,
            hideDeadSources = hideDead,
            autoScanOnStartup = autoScanStartup,
            lastScanAtMs = lastScanMs
        )
    }

    fun setHideDeadSources(hide: Boolean) {
        _stateFlow.update { it.copy(hideDeadSources = hide) }
        prefs?.edit()?.putBoolean(KEY_HIDE_DEAD, hide)?.apply()
    }

    fun setAutoScanOnStartup(enabled: Boolean) {
        _stateFlow.update { it.copy(autoScanOnStartup = enabled) }
        prefs?.edit()?.putBoolean(KEY_AUTO_SCAN_STARTUP, enabled)?.apply()
    }

    fun shouldRunStartupScan(sourcesCount: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
        val state = _stateFlow.value
        if (!state.autoScanOnStartup || state.isScanning || sourcesCount <= 0) return false
        if (state.lastScanAtMs <= 0L || state.records.size < sourcesCount) return true
        return (nowMs - state.lastScanAtMs) >= FRESH_CACHE_WINDOW_MS
    }

    fun resolveEffectiveUrl(sourceId: String, defaultUrl: String): String {
        val rec = _stateFlow.value.records[sourceId] ?: return defaultUrl
        return if ((rec.status == SourceHealthStatus.REPAIRED || rec.status == SourceHealthStatus.ONLINE) &&
            MediaUrlSanitizer.isValidPlayableUri(rec.activeUrl)
        ) {
            rec.activeUrl
        } else {
            defaultUrl
        }
    }

    fun isSourceHiddenAsDead(sourceId: String): Boolean {
        val state = _stateFlow.value
        if (!state.hideDeadSources) return false
        return state.records[sourceId]?.status == SourceHealthStatus.DEAD
    }

    fun priorityRank(sourceId: String): Int {
        val rec = _stateFlow.value.records[sourceId] ?: return 2
        return when (rec.status) {
            SourceHealthStatus.ONLINE -> 0
            SourceHealthStatus.REPAIRED -> 1
            SourceHealthStatus.UNKNOWN -> 2
            SourceHealthStatus.CAPTCHA -> 3
            SourceHealthStatus.DEAD -> 4
        }
    }

    fun latencyFor(sourceId: String): Long =
        _stateFlow.value.records[sourceId]?.latencyMs?.takeIf { it > 0L } ?: Long.MAX_VALUE

    suspend fun scanAndRepairSources(
        sources: List<PresetStreamingProvider>,
        fetcher: WebPageFetcher,
        force: Boolean = false
    ): SourceHealthState = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext _stateFlow.value
        val now = System.currentTimeMillis()
        val currentState = _stateFlow.value
        if (!force && currentState.isScanning) {
            return@withContext currentState
        }
        if (!force && currentState.lastScanAtMs > 0L && (now - currentState.lastScanAtMs) < FRESH_CACHE_WINDOW_MS &&
            currentState.records.size >= sources.size
        ) {
            return@withContext currentState
        }

        val completedCounter = AtomicInteger(0)
        _stateFlow.update {
            it.copy(
                isScanning = true,
                scannedCount = 0,
                totalCount = sources.size
            )
        }

        val semaphore = Semaphore(10)
        val updatedRecords = LinkedHashMap<String, SourceHealthRecord>(currentState.records)

        val results = coroutineScope {
            sources.map { provider ->
                async {
                    semaphore.withPermit {
                        val rec = probeSingleProvider(provider, fetcher)
                        val done = completedCounter.incrementAndGet()
                        _stateFlow.update { st ->
                            val merged = LinkedHashMap(st.records)
                            merged[provider.id] = rec
                            st.copy(
                                records = merged,
                                scannedCount = done,
                                totalCount = sources.size
                            )
                        }
                        rec
                    }
                }
            }.awaitAll()
        }

        results.forEach { rec ->
            updatedRecords[rec.sourceId] = rec
        }

        val finishedAt = System.currentTimeMillis()
        val finalState = _stateFlow.value.copy(
            records = updatedRecords,
            isScanning = false,
            scannedCount = sources.size,
            totalCount = sources.size,
            lastScanAtMs = finishedAt
        )
        _stateFlow.value = finalState
        persistState(finalState)
        finalState
    }

    private suspend fun probeSingleProvider(
        provider: PresetStreamingProvider,
        fetcher: WebPageFetcher
    ): SourceHealthRecord {
        val originalUrl = provider.url.trim()
        val primaryOutcome = probeUrlCandidate(originalUrl, provider.useDesktopMode, fetcher)
        if (primaryOutcome.status == SourceHealthStatus.ONLINE) {
            HostHealthTracker.recordSuccess(originalUrl, primaryOutcome.latencyMs)
            return SourceHealthRecord(
                sourceId = provider.id,
                originalUrl = originalUrl,
                activeUrl = originalUrl,
                status = SourceHealthStatus.ONLINE,
                latencyMs = primaryOutcome.latencyMs,
                lastCheckedAtMs = System.currentTimeMillis(),
                note = "OK (${primaryOutcome.latencyMs}ms)"
            )
        }

        // Primary failed, parked, or captcha-walled -> auto-test known mirrors!
        val primaryOrigin = MediaUrlSanitizer.extractOriginSafely(originalUrl).ifBlank { originalUrl }
        val mirrors = WebCatalogExtractor.mirrorOriginsFor(primaryOrigin)
            .filterNot { it.equals(primaryOrigin, ignoreCase = true) || it.equals(originalUrl.trimEnd('/'), ignoreCase = true) }
            .take(5)

        var sawCaptchaMirror = primaryOutcome.status == SourceHealthStatus.CAPTCHA
        var captchaUrl = if (sawCaptchaMirror) originalUrl else ""

        for (mirrorOrigin in mirrors) {
            val candidateUrl = if (mirrorOrigin.endsWith("/")) mirrorOrigin else "$mirrorOrigin/"
            val mirrorOutcome = probeUrlCandidate(candidateUrl, provider.useDesktopMode, fetcher)
            if (mirrorOutcome.status == SourceHealthStatus.ONLINE) {
                HostHealthTracker.recordSuccess(candidateUrl, mirrorOutcome.latencyMs)
                if (primaryOutcome.status == SourceHealthStatus.CAPTCHA) {
                    ProtectionShieldManager.recordCaptchaAvoided(originalUrl)
                }
                return SourceHealthRecord(
                    sourceId = provider.id,
                    originalUrl = originalUrl,
                    activeUrl = candidateUrl,
                    status = SourceHealthStatus.REPAIRED,
                    latencyMs = mirrorOutcome.latencyMs,
                    lastCheckedAtMs = System.currentTimeMillis(),
                    note = "Reparado -> ${MediaUrlSanitizer.extractHostSafely(candidateUrl)}"
                )
            }
            if (mirrorOutcome.status == SourceHealthStatus.CAPTCHA && !sawCaptchaMirror) {
                sawCaptchaMirror = true
                captchaUrl = candidateUrl
            }
        }

        val finalStatus = if (sawCaptchaMirror) SourceHealthStatus.CAPTCHA else SourceHealthStatus.DEAD
        if (finalStatus == SourceHealthStatus.DEAD) {
            HostHealthTracker.recordFailure(originalUrl, primaryOutcome.httpCode.takeIf { it > 0 } ?: 503)
        }
        return SourceHealthRecord(
            sourceId = provider.id,
            originalUrl = originalUrl,
            activeUrl = captchaUrl.ifBlank { originalUrl },
            status = finalStatus,
            latencyMs = primaryOutcome.latencyMs,
            lastCheckedAtMs = System.currentTimeMillis(),
            note = if (finalStatus == SourceHealthStatus.CAPTCHA) {
                "Requiere verificación/captcha"
            } else {
                primaryOutcome.reason.ifBlank { "Sin respuesta" }
            }
        )
    }

    private data class ProbeOutcome(
        val status: SourceHealthStatus,
        val latencyMs: Long = 0L,
        val httpCode: Int = 0,
        val reason: String = ""
    )

    private suspend fun probeUrlCandidate(
        url: String,
        useDesktopMode: Boolean,
        fetcher: WebPageFetcher
    ): ProbeOutcome {
        val startNs = System.nanoTime()
        return try {
            val html = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                fetcher.fetchHttpFast(
                    url = url,
                    useDesktopMode = useDesktopMode,
                    referer = null,
                    allowWebViewFallback = false
                )
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (html == null) {
                return ProbeOutcome(
                    status = SourceHealthStatus.DEAD,
                    latencyMs = elapsedMs,
                    reason = "Tiempo agotado"
                )
            }
            val trimmed = html.trim()
            if (trimmed.length < 180) {
                return ProbeOutcome(
                    status = SourceHealthStatus.DEAD,
                    latencyMs = elapsedMs,
                    reason = "Respuesta vacía"
                )
            }
            val lower = trimmed.take(12_000).lowercase()
            if (PARKED_OR_DEAD_MARKERS.any { lower.contains(it) }) {
                return ProbeOutcome(
                    status = SourceHealthStatus.DEAD,
                    latencyMs = elapsedMs,
                    reason = "Dominio caído o estacionado"
                )
            }
            val (isChallenge, _) = DefaultWebPageFetcher.detectInteractiveChallenge(
                code = 200,
                body = trimmed
            )
            if (isChallenge) {
                return ProbeOutcome(
                    status = SourceHealthStatus.CAPTCHA,
                    latencyMs = elapsedMs,
                    httpCode = 403,
                    reason = "Captcha / Cloudflare"
                )
            }
            ProbeOutcome(
                status = SourceHealthStatus.ONLINE,
                latencyMs = elapsedMs,
                httpCode = 200
            )
        } catch (challenge: SiteChallengeException) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            ProbeOutcome(
                status = SourceHealthStatus.CAPTCHA,
                latencyMs = elapsedMs,
                httpCode = challenge.code,
                reason = "Captcha (${challenge.code})"
            )
        } catch (httpErr: HttpStatusException) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val status = if (httpErr.code == 403 || httpErr.code == 429) {
                SourceHealthStatus.CAPTCHA
            } else {
                SourceHealthStatus.DEAD
            }
            ProbeOutcome(
                status = status,
                latencyMs = elapsedMs,
                httpCode = httpErr.code,
                reason = "HTTP ${httpErr.code}"
            )
        } catch (t: Throwable) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            ProbeOutcome(
                status = SourceHealthStatus.DEAD,
                latencyMs = elapsedMs,
                reason = t.message?.take(48).orEmpty().ifBlank { "Error de red" }
            )
        }
    }

    private fun persistState(state: SourceHealthState) {
        val sp = prefs ?: return
        val arr = JSONArray()
        state.records.values.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("sourceId", rec.sourceId)
                    put("originalUrl", rec.originalUrl)
                    put("activeUrl", rec.activeUrl)
                    put("status", rec.status.name)
                    put("latencyMs", rec.latencyMs)
                    put("lastCheckedAtMs", rec.lastCheckedAtMs)
                    put("note", rec.note)
                }
            )
        }
        sp.edit()
            .putString(KEY_RECORDS_JSON, arr.toString())
            .putBoolean(KEY_HIDE_DEAD, state.hideDeadSources)
            .putBoolean(KEY_AUTO_SCAN_STARTUP, state.autoScanOnStartup)
            .putLong(KEY_LAST_SCAN_MS, state.lastScanAtMs)
            .apply()
    }

    private fun parseRecordsJson(raw: String?): Map<String, SourceHealthRecord> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            val map = LinkedHashMap<String, SourceHealthRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("sourceId").trim()
                if (id.isBlank()) continue
                map[id] = SourceHealthRecord(
                    sourceId = id,
                    originalUrl = obj.optString("originalUrl"),
                    activeUrl = obj.optString("activeUrl"),
                    status = SourceHealthStatus.fromName(obj.optString("status")),
                    latencyMs = obj.optLong("latencyMs", 0L),
                    lastCheckedAtMs = obj.optLong("lastCheckedAtMs", 0L),
                    note = obj.optString("note")
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    internal fun clearForTests() {
        _stateFlow.value = SourceHealthState()
        prefs?.edit()?.clear()?.apply()
    }
}
