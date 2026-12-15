package com.streamnext.app.core

import android.content.Context
import android.content.SharedPreferences
import com.streamnext.app.data.extractor.SessionCookieJar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

enum class AdBlockCategory {
    AD_OR_VAST,
    POPUP_OR_REDIRECT,
    TRACKER_OR_MINER
}

data class ProtectionShieldState(
    val adBlockerEnabled: Boolean = true,
    val adBlockerStrictMode: Boolean = true,
    val blockedAdsCount: Long = 0L,
    val blockedPopupsCount: Long = 0L,
    val blockedTrackersCount: Long = 0L,
    val antiRecaptchaAutoJump: Boolean = true,
    val silentCloudflarePass: Boolean = true,
    val aiPlaybackRecoveryEnabled: Boolean = true,
    val captchasAvoidedCount: Long = 0L,
    val aiRecoveriesCount: Long = 0L,
    val verifiedDomains: Map<String, Long> = emptyMap(),
    val temporaryBypassDomains: Set<String> = emptySet()
) {
    val totalBlockedCount: Long
        get() = blockedAdsCount + blockedPopupsCount + blockedTrackersCount

    val verifiedDomainCount: Int
        get() = verifiedDomains.size
}

/**
 * Gestor persistente del Escudo AdBlocker y el motor Anti-reCAPTCHA.
 * Mantiene estado reactivo (StateFlow) para Ajustes, Reproductor y Navegador Interno,
 * junto con contadores en vivo y bóveda de dominios verificados.
 */
object ProtectionShieldManager {
    private const val PREFS_NAME = "streamnext_protection_shield_v1"
    private const val KEY_ADBLOCK_ENABLED = "adblock_enabled"
    private const val KEY_ADBLOCK_STRICT = "adblock_strict"
    private const val KEY_BLOCKED_ADS = "blocked_ads"
    private const val KEY_BLOCKED_POPUPS = "blocked_popups"
    private const val KEY_BLOCKED_TRACKERS = "blocked_trackers"
    private const val KEY_ANTIRECAPTCHA_JUMP = "antirecaptcha_auto_jump"
    private const val KEY_SILENT_CF_PASS = "silent_cf_pass"
    private const val KEY_AI_RECOVERY_ENABLED = "ai_playback_recovery_enabled"
    private const val KEY_CAPTCHAS_AVOIDED = "captchas_avoided"
    private const val KEY_AI_RECOVERIES = "ai_recoveries_count"
    private const val KEY_VERIFIED_DOMAINS_JSON = "verified_domains_json"

    private const val CAPTCHA_WALL_COOLDOWN_MS = 10L * 60L * 1000L
    private const val VERIFIED_DOMAIN_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    private val _stateFlow = MutableStateFlow(ProtectionShieldState())
    val stateFlow: StateFlow<ProtectionShieldState> = _stateFlow.asStateFlow()

    private val captchaWalledHosts = ConcurrentHashMap<String, Long>()
    private val persistLock = Any()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var lastCounterPersistAtMs: Long = 0L

    fun init(context: Context) {
        synchronized(persistLock) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val now = System.currentTimeMillis()
            val verified = loadVerifiedDomains(sp.getString(KEY_VERIFIED_DOMAINS_JSON, null), now)
            _stateFlow.value = ProtectionShieldState(
                adBlockerEnabled = sp.getBoolean(KEY_ADBLOCK_ENABLED, true),
                adBlockerStrictMode = sp.getBoolean(KEY_ADBLOCK_STRICT, true),
                blockedAdsCount = sp.getLong(KEY_BLOCKED_ADS, 0L).coerceAtLeast(0L),
                blockedPopupsCount = sp.getLong(KEY_BLOCKED_POPUPS, 0L).coerceAtLeast(0L),
                blockedTrackersCount = sp.getLong(KEY_BLOCKED_TRACKERS, 0L).coerceAtLeast(0L),
                antiRecaptchaAutoJump = sp.getBoolean(KEY_ANTIRECAPTCHA_JUMP, true),
                silentCloudflarePass = sp.getBoolean(KEY_SILENT_CF_PASS, true),
                aiPlaybackRecoveryEnabled = sp.getBoolean(KEY_AI_RECOVERY_ENABLED, true),
                captchasAvoidedCount = sp.getLong(KEY_CAPTCHAS_AVOIDED, 0L).coerceAtLeast(0L),
                aiRecoveriesCount = sp.getLong(KEY_AI_RECOVERIES, 0L).coerceAtLeast(0L),
                verifiedDomains = verified
            )
        }
    }

    fun setAdBlockerEnabled(enabled: Boolean) {
        _stateFlow.update { it.copy(adBlockerEnabled = enabled) }
        persistNow()
    }

    fun setAdBlockerStrictMode(strict: Boolean) {
        _stateFlow.update { it.copy(adBlockerStrictMode = strict) }
        persistNow()
    }

    fun setAntiRecaptchaAutoJump(enabled: Boolean) {
        _stateFlow.update { it.copy(antiRecaptchaAutoJump = enabled) }
        persistNow()
    }

    fun setSilentCloudflarePass(enabled: Boolean) {
        _stateFlow.update { it.copy(silentCloudflarePass = enabled) }
        persistNow()
    }

    fun setAiPlaybackRecoveryEnabled(enabled: Boolean) {
        _stateFlow.update { it.copy(aiPlaybackRecoveryEnabled = enabled) }
        persistNow()
    }

    fun recordBlocked(category: AdBlockCategory) {
        _stateFlow.update { st ->
            when (category) {
                AdBlockCategory.AD_OR_VAST -> st.copy(blockedAdsCount = st.blockedAdsCount + 1L)
                AdBlockCategory.POPUP_OR_REDIRECT -> st.copy(blockedPopupsCount = st.blockedPopupsCount + 1L)
                AdBlockCategory.TRACKER_OR_MINER -> st.copy(blockedTrackersCount = st.blockedTrackersCount + 1L)
            }
        }
        persistCountersThrottled()
    }

    fun resetAdBlockerCounters() {
        _stateFlow.update {
            it.copy(
                blockedAdsCount = 0L,
                blockedPopupsCount = 0L,
                blockedTrackersCount = 0L
            )
        }
        persistNow()
    }

    fun recordCaptchaAvoided(urlOrHost: String = "") {
        _stateFlow.update { it.copy(captchasAvoidedCount = it.captchasAvoidedCount + 1L) }
        persistCountersThrottled()
    }

    fun recordAiRecovery() {
        _stateFlow.update { it.copy(aiRecoveriesCount = it.aiRecoveriesCount + 1L) }
        persistCountersThrottled()
    }

    fun markHostCaptchaWalled(urlOrHost: String) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank() || host == "127.0.0.1" || host == "localhost") return
        captchaWalledHosts[host] = System.currentTimeMillis() + CAPTCHA_WALL_COOLDOWN_MS
    }

    fun isHostCaptchaWalled(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        val until = captchaWalledHosts[host] ?: return false
        if (System.currentTimeMillis() >= until) {
            captchaWalledHosts.remove(host)
            return false
        }
        return true
    }

    fun markDomainVerified(urlOrHost: String) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank() || host == "127.0.0.1" || host == "localhost") return
        captchaWalledHosts.remove(host)
        val now = System.currentTimeMillis()
        _stateFlow.update { st ->
            val pruned = st.verifiedDomains
                .filterValues { now - it <= VERIFIED_DOMAIN_TTL_MS }
                .toMutableMap()
            pruned[host] = now
            st.copy(verifiedDomains = pruned)
        }
        persistNow()
    }

    fun isDomainVerified(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        val ts = _stateFlow.value.verifiedDomains[host] ?: return false
        return System.currentTimeMillis() - ts <= VERIFIED_DOMAIN_TTL_MS
    }

    fun enableTemporaryDomainBypass(urlOrHost: String) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return
        _stateFlow.update { st -> st.copy(temporaryBypassDomains = st.temporaryBypassDomains + host) }
    }

    fun clearTemporaryDomainBypass(urlOrHost: String) {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return
        _stateFlow.update { st -> st.copy(temporaryBypassDomains = st.temporaryBypassDomains - host) }
    }

    fun clearAllTemporaryBypasses() {
        _stateFlow.update { st ->
            if (st.temporaryBypassDomains.isEmpty()) st else st.copy(temporaryBypassDomains = emptySet())
        }
    }

    fun isDomainTemporarilyBypassed(urlOrHost: String): Boolean {
        val host = normalizeHost(urlOrHost)
        if (host.isBlank()) return false
        val bypassed = _stateFlow.value.temporaryBypassDomains
        if (bypassed.isEmpty()) return false
        return bypassed.any { b -> host == b || host.endsWith(".$b") }
    }

    fun clearVerifiedSessions() {
        captchaWalledHosts.clear()
        runCatching { SessionCookieJar.clearShared(clearPersisted = true) }
        _stateFlow.update { it.copy(verifiedDomains = emptyMap()) }
        persistNow()
    }

    fun clearForTests() {
        captchaWalledHosts.clear()
        prefs = null
        lastCounterPersistAtMs = 0L
        _stateFlow.value = ProtectionShieldState()
    }

    fun normalizeHost(urlOrHost: String): String {
        val trimmed = urlOrHost.trim()
        if (trimmed.isBlank()) return ""
        val raw = if (trimmed.startsWith("http", ignoreCase = true)) {
            runCatching { URI(trimmed).host.orEmpty() }.getOrDefault("")
        } else {
            trimmed.substringBefore('/').substringBefore(':')
        }
        return raw.lowercase().removePrefix("www.")
    }

    private fun loadVerifiedDomains(rawJson: String?, now: Long): Map<String, Long> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        val out = linkedMapOf<String, Long>()
        runCatching {
            val root = JSONObject(rawJson)
            val keys = root.keys()
            while (keys.hasNext()) {
                val host = keys.next().trim().lowercase()
                val ts = root.optLong(host, 0L)
                if (host.isNotBlank() && ts > 0L && now - ts <= VERIFIED_DOMAIN_TTL_MS) {
                    out[host] = ts
                }
            }
        }
        return out
    }

    private fun persistCountersThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastCounterPersistAtMs < 1_500L) return
        lastCounterPersistAtMs = now
        persistNow()
    }

    private fun persistNow() {
        val sp = prefs ?: return
        val st = _stateFlow.value
        synchronized(persistLock) {
            runCatching {
                val verifiedJson = JSONObject().apply {
                    st.verifiedDomains.forEach { (host, ts) -> put(host, ts) }
                }.toString()
                sp.edit()
                    .putBoolean(KEY_ADBLOCK_ENABLED, st.adBlockerEnabled)
                    .putBoolean(KEY_ADBLOCK_STRICT, st.adBlockerStrictMode)
                    .putLong(KEY_BLOCKED_ADS, st.blockedAdsCount)
                    .putLong(KEY_BLOCKED_POPUPS, st.blockedPopupsCount)
                    .putLong(KEY_BLOCKED_TRACKERS, st.blockedTrackersCount)
                    .putBoolean(KEY_ANTIRECAPTCHA_JUMP, st.antiRecaptchaAutoJump)
                    .putBoolean(KEY_SILENT_CF_PASS, st.silentCloudflarePass)
                    .putBoolean(KEY_AI_RECOVERY_ENABLED, st.aiPlaybackRecoveryEnabled)
                    .putLong(KEY_CAPTCHAS_AVOIDED, st.captchasAvoidedCount)
                    .putLong(KEY_AI_RECOVERIES, st.aiRecoveriesCount)
                    .putString(KEY_VERIFIED_DOMAINS_JSON, verifiedJson)
                    .apply()
            }
        }
    }
}
