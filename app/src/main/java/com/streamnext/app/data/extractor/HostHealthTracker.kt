package com.streamnext.app.data.extractor

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

data class HostHealthRecord(
    val host: String,
    val successes: Int = 0,
    val failures: Int = 0,
    val consecutiveFailures: Int = 0,
    val avgLatencyMs: Long = 0L,
    val lastUpdatedMs: Long = 0L,
    val cooldownUntilMs: Long = 0L
)

/**
 * Memoria dinámica de salud de servidores y CDNs por red:
 * - Premia hosts que responden rápido y reproducen sin fallos recientemente.
 * - Penaliza temporalmente dominios que devolvieron 404/410/403/timeout para que los espejos sanos
 *   pasen primero automáticamente en siguientes reproducciones.
 */
object HostHealthTracker {
    private const val PREFS_NAME = "streamnext_host_health_v1"
    private const val KEY_HEALTH_JSON = "host_health_json"
    private const val COOLDOWN_MS = 45_000L
    private const val HARD_COOLDOWN_MS = 90_000L

    private val records = ConcurrentHashMap<String, HostHealthRecord>()

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val raw = sp.getString(KEY_HEALTH_JSON, null).orEmpty()
            if (raw.isNotBlank()) {
                runCatching {
                    val root = JSONObject(raw)
                    val now = System.currentTimeMillis()
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val host = keys.next().trim().lowercase()
                        val obj = root.optJSONObject(host) ?: continue
                        val updated = obj.optLong("lastUpdatedMs", 0L)
                        // Ignore stale records older than 48 hours
                        if (now - updated > 48L * 60L * 60L * 1000L) continue
                        records[host] = HostHealthRecord(
                            host = host,
                            successes = obj.optInt("successes", 0),
                            failures = obj.optInt("failures", 0),
                            consecutiveFailures = obj.optInt("consecutiveFailures", 0),
                            avgLatencyMs = obj.optLong("avgLatencyMs", 0L),
                            lastUpdatedMs = updated,
                            cooldownUntilMs = obj.optLong("cooldownUntilMs", 0L)
                        )
                    }
                }
            }
        }
    }

    fun normalizeHost(urlOrHost: String): String {
        val trimmed = urlOrHost.trim()
        if (trimmed.isBlank()) return ""
        val rawHost = if (trimmed.startsWith("http", ignoreCase = true)) {
            runCatching { URI(trimmed).host.orEmpty() }.getOrDefault("")
        } else {
            trimmed.substringBefore('/').substringBefore(':')
        }
        return rawHost.lowercase().removePrefix("www.")
    }

    fun recordSuccess(urlOrHost: String, latencyMs: Long = 350L) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank() || host == "127.0.0.1" || host == "localhost") return
        val now = System.currentTimeMillis()
        val prev = records[host]
        val clampedLatency = latencyMs.coerceIn(20L, 15_000L)
        val newAvg = if (prev == null || prev.avgLatencyMs <= 0L) {
            clampedLatency
        } else {
            ((prev.avgLatencyMs * 7L) + (clampedLatency * 3L)) / 10L
        }
        records[host] = HostHealthRecord(
            host = host,
            successes = (prev?.successes ?: 0) + 1,
            failures = prev?.failures ?: 0,
            consecutiveFailures = 0,
            avgLatencyMs = newAvg,
            lastUpdatedMs = now,
            cooldownUntilMs = 0L
        )
        persistAsync()
    }

    fun recordFailure(urlOrHost: String, httpCode: Int = 0) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank() || host == "127.0.0.1" || host == "localhost") return
        // Per-file missing/removed statuses (404/410/451) mean that specific video link is dead,
        // NOT that the entire hosting domain is down. Never blacklist the host domain for them.
        if (httpCode in setOf(404, 410, 451)) return
        val now = System.currentTimeMillis()
        val prev = records[host]
        val consecutive = (prev?.consecutiveFailures ?: 0) + 1
        val cooldown = when {
            consecutive >= 3 -> now + HARD_COOLDOWN_MS
            consecutive >= 2 || httpCode in setOf(502, 503, 520, 521, 522) -> now + COOLDOWN_MS
            else -> 0L
        }
        records[host] = HostHealthRecord(
            host = host,
            successes = prev?.successes ?: 0,
            failures = (prev?.failures ?: 0) + 1,
            consecutiveFailures = consecutive,
            avgLatencyMs = prev?.avgLatencyMs ?: 0L,
            lastUpdatedMs = now,
            cooldownUntilMs = cooldown
        )
        persistAsync()
    }

    fun isInCooldown(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        val rec = records[host] ?: return false
        return rec.cooldownUntilMs > System.currentTimeMillis()
    }

    fun healthScoreBonus(urlOrHost: String): Int {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return 0
        val rec = records[host] ?: return 0
        val now = System.currentTimeMillis()
        if (rec.cooldownUntilMs > now) {
            return -65
        }
        val total = rec.successes + rec.failures
        if (total == 0) return 0
        val successRate = rec.successes.toFloat() / total.toFloat()
        var score = ((successRate - 0.5f) * 50f).toInt()
        if (rec.consecutiveFailures == 0 && rec.avgLatencyMs in 1L..900L && rec.successes >= 1) {
            score += 18
        } else if (rec.consecutiveFailures == 1) {
            score -= 18
        }
        return score.coerceIn(-65, 45)
    }

    fun summaryText(): String {
        if (records.isEmpty()) return "Sin historial aún (aprendizaje automático activo)"
        val now = System.currentTimeMillis()
        val healthy = records.values.count { it.successes > it.failures && it.cooldownUntilMs <= now }
        val degraded = records.values.count { it.cooldownUntilMs > now || it.consecutiveFailures >= 2 }
        return "$healthy hosts estables · $degraded con cooldown temporal"
    }

    fun clear() {
        records.clear()
        prefs?.edit()?.remove(KEY_HEALTH_JSON)?.apply()
    }

    private fun persistAsync() {
        val sp = prefs ?: return
        runCatching {
            val root = JSONObject()
            records.entries
                .sortedByDescending { it.value.lastUpdatedMs }
                .take(40)
                .forEach { (host, rec) ->
                    root.put(
                        host,
                        JSONObject().apply {
                            put("successes", rec.successes)
                            put("failures", rec.failures)
                            put("consecutiveFailures", rec.consecutiveFailures)
                            put("avgLatencyMs", rec.avgLatencyMs)
                            put("lastUpdatedMs", rec.lastUpdatedMs)
                            put("cooldownUntilMs", rec.cooldownUntilMs)
                        }
                    )
                }
            sp.edit().putString(KEY_HEALTH_JSON, root.toString()).apply()
        }
    }
}
