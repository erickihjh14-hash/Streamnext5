package com.streamnext.app.data.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.streamnext.app.core.AdBlockCategory
import com.streamnext.app.core.AppNetworkOptimizer
import com.streamnext.app.core.EffectiveNetworkPolicy
import com.streamnext.app.core.ProtectionShieldManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ProtocolException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import okhttp3.internal.http2.StreamResetException
import kotlin.coroutines.resume

class HttpStatusException(
    val code: Int,
    val host: String,
    message: String
) : IOException(message)

class SiteChallengeException(
    val code: Int,
    val host: String,
    val challengeUrl: String,
    val isRecaptcha: Boolean,
    message: String
) : IOException(message)

data class FetchedHttpResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, List<String>>,
    val finalUrl: String
)

data class StreamProbeResult(
    val reachable: Boolean,
    val statusCode: Int = 0,
    val contentType: String = "",
    val latencyMs: Long = 0L,
    val isHardDead: Boolean = false,
    val contentLengthBytes: Long = -1L,
    val estimatedDurationSec: Float? = null,
    val isDamagedOrIncomplete: Boolean = false,
    val damageReason: String = ""
)

data class WebViewDynamicSnapshot(
    val html: String?,
    val seasonDomSnapshots: List<String> = emptyList(),
    val capturedPayloads: List<String> = emptyList()
)

interface WebPageFetcher {
    suspend fun fetchHttp(
        url: String,
        useDesktopMode: Boolean = true,
        referer: String? = null
    ): String

    suspend fun fetchHttpFast(
        url: String,
        useDesktopMode: Boolean = true,
        referer: String? = null,
        allowWebViewFallback: Boolean = false
    ): String = fetchHttp(url, useDesktopMode, referer)

    suspend fun fetchWithHeaders(
        url: String,
        headers: Map<String, String>
    ): String = fetchHttp(url, useDesktopMode = true, referer = headers["Referer"])

    suspend fun fetchResponseInfo(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): FetchedHttpResponse? = null

    suspend fun resolveRedirectUrl(
        url: String,
        referer: String? = null
    ): String? = null

    suspend fun postForm(
        url: String,
        formParams: Map<String, String>,
        useDesktopMode: Boolean = true,
        referer: String? = null
    ): String

    suspend fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        csrfCookieUrl: String? = null
    ): String = ""

    suspend fun renderDomWithWebView(
        url: String,
        useDesktopMode: Boolean = true,
        referer: String? = null
    ): String?

    suspend fun renderDynamicDetailWithWebView(
        url: String,
        useDesktopMode: Boolean = true,
        referer: String? = null
    ): WebViewDynamicSnapshot = WebViewDynamicSnapshot(
        html = renderDomWithWebView(url, useDesktopMode, referer)
    )

    suspend fun probeStreamUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        expectDirectMedia: Boolean = true
    ): StreamProbeResult? = null

    /**
     * Velocidad real de descarga (KB/s) bajando un rango acotado (256 KB).
     * 0 = no medible (error, no es directo o cliente sin implementar).
     */
    suspend fun measureThroughputKbps(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): Long = 0L

    fun prewarmConnection(url: String, referer: String? = null) {}

    fun prewarmStreamingConnection(url: String, referer: String? = null) {
        prewarmConnection(url, referer)
    }

    fun currentNetworkPolicy(): EffectiveNetworkPolicy = AppNetworkOptimizer.currentPolicy(null, null)

    fun clearCache() {}

    fun clearHttpCacheOnly() {
        clearCache()
    }
}

object AdBlockerRules {
    private val popupAndRedirectHosts = listOf(
        "popads.net", "popcash.net", "popmyads.com", "popunderjs.com", "propellerads.com",
        "propellerclick.com", "onclickalgo.com", "onclickperformance.com", "adsterra.com",
        "hilltopads.net", "clickadu.com", "monetag.com", "alwingulla.com", "galaksion.com",
        "admaven.com", "evadav.com", "pushground.com", "pushnami.com", "richads.com",
        "highperformanceformat.com", "profitablecpmrate.com", "topcreativeformat.com",
        "wayfarerorthodox.com", "bet365", "1xbet", "betano", "caliente.mx", "codere",
        "stake.com", "sh.st", "adf.ly", "ouo.io", "ouo.press", "shrinkme.io", "bc.vc",
        "shorte.st", "linkvertise.com", "cuty.io", "exe.io"
    )

    private val adAndVastHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "trafficstars.com", "adskeeper.co.uk",
        "mgid.com", "outbrain.com", "taboola.com", "acscdn.com", "realsrv.com",
        "tsyndicate.com", "magsrv.com", "bidgear.com", "adkernel.com", "vidoomy.com",
        "spotxchange.com", "springserve.com", "imasdk.googleapis.com", "pubads.g.doubleclick.net",
        "adnxs.com", "rubiconproject.com", "pubmatic.com", "openx.net", "smartadserver.com",
        "ero-advertising.com", "criteo.com", "criteo.net", "revcontent.com", "bidvertiser.com",
        "a-ads.com", "adsrvr.org", "adroll.com", "amazon-adsystem.com", "casalemedia.com",
        "indexww.com", "33across.com", "lijit.com", "sharethrough.com", "triplelift.com",
        "yieldmo.com", "teads.tv", "cedexis.com", "adform.net", "serving-sys.com",
        "flashtalking.com", "mediavine.com", "adthrive.com", "ezoic.net", "vlitag.com",
        "aniview.com", "connatix.com", "brid.tv", "primis.tech", "ex.co", "undertone.com",
        "gumgum.com", "kargo.com", "sonobi.com", "sovrn.com", "contextweb.com", "rhythmone.com"
    )

    private val trackerAndAntiAdblockHosts = listOf(
        "googletagmanager.com", "google-analytics.com", "histats.com", "yandex.ru/metrika",
        "mc.yandex.ru", "facebook.com/plugins", "connect.facebook.net", "doubleverify.com",
        "moatads.com", "scorecardresearch.com", "crwdcntrl.net", "quantserve.com",
        "hotjar.com", "mixpanel.com", "amplitude.com", "segment.io", "onesignal.com",
        "izooto.com", "coinimp.com", "coinhive.com", "cryptoloot.pro", "minero.cc",
        "blockadblock.com", "fuckadblock.com", "detectadblock.com", "admiral.com",
        "getadmiral.com", "btloader.com", "errorception.com", "sentry-cdn.com", "clarity.ms"
    )

    private val blockedHosts: List<String> = popupAndRedirectHosts + adAndVastHosts + trackerAndAntiAdblockHosts

    private val blockedUrlPatterns = listOf(
        "/vast/", "vast.xml", "/vpaid/", "/preroll/", "/midroll/", "/postroll/", "/adbreak/",
        "adserver.", "adservice.", "/advert/", "/ads/video", "video_ad", "videoad",
        "/popunder", "popunder.", "/pop.js", "adblock-detect", "antiadblock", "fuckadblock",
        "blockadblock", "/pagead/", "/gampad/", "doubleclick.net/gampad"
    )

    private val EMPTY_BYTES = ByteArray(0)

    fun classifyBlockedUrl(url: String, isNavigation: Boolean = false): AdBlockCategory? {
        if (url.length < 10) return null
        for (i in popupAndRedirectHosts.indices) {
            if (url.contains(popupAndRedirectHosts[i], ignoreCase = true)) {
                return AdBlockCategory.POPUP_OR_REDIRECT
            }
        }
        for (i in adAndVastHosts.indices) {
            if (url.contains(adAndVastHosts[i], ignoreCase = true)) {
                return if (isNavigation) AdBlockCategory.POPUP_OR_REDIRECT else AdBlockCategory.AD_OR_VAST
            }
        }
        for (i in trackerAndAntiAdblockHosts.indices) {
            if (url.contains(trackerAndAntiAdblockHosts[i], ignoreCase = true)) {
                return AdBlockCategory.TRACKER_OR_MINER
            }
        }
        for (i in blockedUrlPatterns.indices) {
            val pat = blockedUrlPatterns[i]
            if (url.contains(pat, ignoreCase = true)) {
                return when {
                    isNavigation || pat.contains("pop") -> AdBlockCategory.POPUP_OR_REDIRECT
                    pat.contains("adblock") -> AdBlockCategory.TRACKER_OR_MINER
                    else -> AdBlockCategory.AD_OR_VAST
                }
            }
        }
        return null
    }

    /**
     * Comprobación pura de URL publicitaria o rastreadora (usada en extracción estática).
     */
    fun isBlockedUrl(url: String): Boolean {
        if (url.length < 10) return false
        for (i in blockedHosts.indices) {
            if (url.contains(blockedHosts[i], ignoreCase = true)) return true
        }
        for (i in blockedUrlPatterns.indices) {
            if (url.contains(blockedUrlPatterns[i], ignoreCase = true)) return true
        }
        return false
    }

    /**
     * Evaluación en tiempo real respetando el interruptor del Escudo AdBlocker, bypass temporal 1x
     * y sumando métricas en vivo.
     */
    fun shouldBlockRequest(
        url: String,
        isNavigation: Boolean = false,
        pageUrl: String = ""
    ): Boolean {
        val shield = ProtectionShieldManager.stateFlow.value
        if (!shield.adBlockerEnabled) return false
        if ((pageUrl.isNotBlank() && ProtectionShieldManager.isDomainTemporarilyBypassed(pageUrl)) ||
            ProtectionShieldManager.isDomainTemporarilyBypassed(url)
        ) {
            return false
        }
        val category = classifyBlockedUrl(url, isNavigation = isNavigation) ?: return false
        if (!shield.adBlockerStrictMode && category == AdBlockCategory.TRACKER_OR_MINER) {
            return false
        }
        ProtectionShieldManager.recordBlocked(category)
        return true
    }

    fun emptyBlockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(EMPTY_BYTES))

    fun buildCosmeticAdBlockJs(strictMode: Boolean = ProtectionShieldManager.stateFlow.value.adBlockerStrictMode): String {
        val strictOverlayCleanup = if (strictMode) {
            """
                var vw = window.innerWidth || 360;
                var vh = window.innerHeight || 220;
                var allEls = document.querySelectorAll('div, a, section, aside, ins');
                for (var idx = 0; idx < allEls.length; idx++) {
                    var el = allEls[idx];
                    if (!el || el.querySelector('video, iframe[src*="player"], iframe[src*="embed"], .jwplayer, .video-js, .plyr')) continue;
                    var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
                    if (!cs) continue;
                    var pos = cs.position;
                    var zi = parseInt(cs.zIndex, 10) || 0;
                    if ((pos === 'fixed' || pos === 'absolute') && zi >= 500) {
                        var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
                        var coversScreen = rect && rect.width >= vw * 0.45 && rect.height >= vh * 0.45;
                        var isTransparentTrap = parseFloat(cs.opacity || '1') <= 0.15 || (el.tagName === 'A' && coversScreen);
                        var clsId = ((el.className || '') + ' ' + (el.id || '') + ' ' + (el.getAttribute && el.getAttribute('aria-label') || '')).toLowerCase();
                        var looksPlayerControl = /(play|reproduc|jw-|vjs-|plyr|art-|dplayer|fp-)/.test(clsId);
                        var looksAd = /ad-|ads-|banner|popup|popunder|overlay-ad|interstitial|adblock|promo|casino|bet|vast/.test(clsId);
                        if (!looksPlayerControl && (isTransparentTrap || looksAd)) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            try { el.remove(); } catch(e) {}
                        }
                    }
                }
            """.trimIndent()
        } else {
            ""
        }
        return """
            (function() {
                try {
                    window.open = function() { return null; };
                    window.alert = function() {};
                    window.confirm = function() { return false; };
                    window.prompt = function() { return null; };
                    if (!document.getElementById('__streamnext_adblock_css')) {
                        var st = document.createElement('style');
                        st.id = '__streamnext_adblock_css';
                        st.textContent = '[id*="popup"],[class*="popup"],[class*="popunder"],[id*="ad-overlay"],[class*="ad-overlay"],[class*="interstitial"],[id*="adblock"],[class*="adblock"],[class*="vast-blocker"],ins.adsbygoogle,.ads-banner,.ad-banner,.floating-ad{display:none!important;visibility:hidden!important;pointer-events:none!important;}';
                        (document.head || document.documentElement).appendChild(st);
                    }
                    document.querySelectorAll('a[target="_blank"]').forEach(function(a) {
                        if (/ad|pop|promo|casino|bet|track|click|out|go\./i.test(a.href || '')) {
                            a.removeAttribute('href');
                            a.style.pointerEvents = 'none';
                        }
                    });
                    document.querySelectorAll('[id*="popup"], [class*="popup"], [class*="popunder"], [id*="ad-overlay"], [class*="ad-overlay"], [class*="interstitial"], [id*="adblock"], [class*="adblock"]').forEach(function(el) {
                        if (!el.querySelector('video')) el.remove();
                    });
                    $strictOverlayCleanup
                } catch (e) {}
            })();
        """.trimIndent()
    }

    val ANTI_POPUP_JS: String
        get() = buildCosmeticAdBlockJs(strictMode = true)
}

class SessionCookieJar : CookieJar {

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val hostKey = url.host.lowercase()
        val existing = sharedMemoryStore[hostKey].orEmpty().associateBy { it.name }.toMutableMap()
        cookies.forEach { cookie ->
            existing[cookie.name] = cookie
            val domKey = cookie.domain.trimStart('.').lowercase()
            if (domKey.isNotBlank() && domKey != hostKey) {
                val domMap = sharedMemoryStore[domKey].orEmpty().associateBy { it.name }.toMutableMap()
                domMap[cookie.name] = cookie
                sharedMemoryStore[domKey] = domMap.values.toList()
            }
        }
        sharedMemoryStore[hostKey] = existing.values.toList()
        persistStoreToDisk()
        runCatching {
            val cm = CookieManager.getInstance()
            cookies.forEach { c -> cm.setCookie(url.toString(), c.toString()) }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val result = linkedMapOf<String, Cookie>()
        if (sharedMemoryStore.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val hostLower = url.host.lowercase()
            sharedMemoryStore.forEach { (domainKey, cookies) ->
                if (hostLower == domainKey || hostLower.endsWith(".$domainKey")) {
                    for (i in cookies.indices) {
                        val cookie = cookies[i]
                        if (cookie.expiresAt >= now && cookie.matches(url)) {
                            result[cookie.name] = cookie
                        }
                    }
                }
            }
        }
        runCatching {
            val rawCookie = CookieManager.getInstance().getCookie(url.toString())
            if (!rawCookie.isNullOrBlank()) {
                rawCookie.split(";").forEach { pair ->
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0) {
                        val name = pair.substring(0, eqIdx).trim()
                        val value = pair.substring(eqIdx + 1).trim()
                        if (name.isNotEmpty()) {
                            val parsed = Cookie.Builder()
                                .name(name)
                                .value(value)
                                .domain(url.host)
                                .build()
                            result.putIfAbsent(parsed.name, parsed)
                        }
                    }
                }
            }
        }
        return if (result.isEmpty()) emptyList() else result.values.toList()
    }

    companion object {
        private const val PREFS_NAME = "streamnext_verified_cookies"
        private const val KEY_COOKIES_JSON = "cookies_v1"
        private const val VERIFIED_COOKIE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private const val MAX_PERSISTED_COOKIE_TTL_MS = 30L * 24L * 60L * 60L * 1000L

        private val sharedMemoryStore = ConcurrentHashMap<String, List<Cookie>>()
        private val persistLock = Any()

        @Volatile
        private var appPrefs: android.content.SharedPreferences? = null

        fun init(context: Context) {
            synchronized(persistLock) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                appPrefs = prefs
                val rawJson = prefs.getString(KEY_COOKIES_JSON, null) ?: return
                val now = System.currentTimeMillis()
                runCatching {
                    val root = JSONObject(rawJson)
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val domainKey = keys.next().trim().lowercase()
                        val arr = root.optJSONArray(domainKey) ?: continue
                        val validCookies = mutableListOf<Cookie>()
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val name = obj.optString("name").trim()
                            val value = obj.optString("value")
                            val domain = obj.optString("domain").trim().ifBlank { domainKey }
                            val path = obj.optString("path").ifBlank { "/" }
                            val expiresAt = obj.optLong("expiresAt", 0L)
                            if (name.isBlank() || expiresAt < now) continue
                            val builder = Cookie.Builder()
                                .name(name)
                                .value(value)
                                .domain(domain)
                                .path(path)
                                .expiresAt(expiresAt)
                            if (obj.optBoolean("secure", false)) builder.secure()
                            if (obj.optBoolean("httpOnly", false)) builder.httpOnly()
                            runCatching { builder.build() }.getOrNull()?.let { validCookies.add(it) }
                        }
                        if (validCookies.isNotEmpty()) {
                            val existing = sharedMemoryStore[domainKey].orEmpty().associateBy { it.name }.toMutableMap()
                            validCookies.forEach { cookie ->
                                existing.putIfAbsent(cookie.name, cookie)
                            }
                            sharedMemoryStore[domainKey] = existing.values.toList()
                            runCatching {
                                val cm = CookieManager.getInstance()
                                validCookies.forEach { c ->
                                    cm.setCookie("https://${c.domain.trimStart('.')}${c.path}", c.toString())
                                }
                            }
                        }
                    }
                    runCatching { CookieManager.getInstance().flush() }
                }
            }
        }

        private fun persistStoreToDisk() {
            val prefs = appPrefs ?: return
            synchronized(persistLock) {
                val now = System.currentTimeMillis()
                val root = JSONObject()
                sharedMemoryStore.forEach { (domainKey, cookies) ->
                    val arr = org.json.JSONArray()
                    cookies.forEach { cookie ->
                        if (cookie.expiresAt >= now) {
                            val cappedExpiry = minOf(cookie.expiresAt, now + MAX_PERSISTED_COOKIE_TTL_MS)
                            val obj = JSONObject().apply {
                                put("name", cookie.name)
                                put("value", cookie.value)
                                put("domain", cookie.domain)
                                put("path", cookie.path)
                                put("expiresAt", cappedExpiry)
                                put("secure", cookie.secure)
                                put("httpOnly", cookie.httpOnly)
                            }
                            arr.put(obj)
                        }
                    }
                    if (arr.length() > 0) {
                        root.put(domainKey, arr)
                    }
                }
                prefs.edit().putString(KEY_COOKIES_JSON, root.toString()).apply()
            }
        }

        fun clearShared(clearPersisted: Boolean = true) {
            sharedMemoryStore.clear()
            if (clearPersisted) {
                synchronized(persistLock) {
                    appPrefs?.edit()?.remove(KEY_COOKIES_JSON)?.apply()
                }
            }
        }

        fun importCookiesFromWebView(url: String): Int {
            if (!url.startsWith("http", ignoreCase = true)) return 0
            val rawCookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
            return importCookiesFromHeader(url, rawCookie)
        }

        fun importCookiesFromHeader(url: String, rawCookieHeader: String): Int {
            val httpUrl = url.toHttpUrlOrNull() ?: return 0
            if (rawCookieHeader.isBlank()) return 0
            val hostLower = httpUrl.host.lowercase()
            val apexHost = extractApexHost(hostLower)
            val targets = listOf(hostLower, apexHost).filter { it.isNotBlank() }.distinct()
            val parsedList = mutableListOf<Cookie>()
            val expiresAt = System.currentTimeMillis() + VERIFIED_COOKIE_TTL_MS
            rawCookieHeader.split(";").forEach { pair ->
                val eqIdx = pair.indexOf('=')
                if (eqIdx > 0) {
                    val name = pair.substring(0, eqIdx).trim()
                    val value = pair.substring(eqIdx + 1).trim()
                    if (name.isNotEmpty()) {
                        parsedList += Cookie.Builder()
                            .name(name)
                            .value(value)
                            .domain(apexHost.ifBlank { hostLower })
                            .expiresAt(expiresAt)
                            .build()
                    }
                }
            }
            if (parsedList.isEmpty()) return 0
            targets.forEach { dom ->
                val existing = sharedMemoryStore[dom].orEmpty().associateBy { it.name }.toMutableMap()
                parsedList.forEach { cookie ->
                    existing[cookie.name] = cookie
                }
                sharedMemoryStore[dom] = existing.values.toList()
            }
            persistStoreToDisk()
            runCatching {
                val cm = CookieManager.getInstance()
                parsedList.forEach { c -> cm.setCookie(url, c.toString()) }
                cm.flush()
            }
            return parsedList.size
        }

        private fun extractApexHost(hostLower: String): String {
            val parts = hostLower.trimStart('.').split('.').filter { it.isNotBlank() }
            return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else hostLower
        }
    }
}

class DefaultWebPageFetcher(
    private val appContext: Context? = null
) : WebPageFetcher {

    init {
        installConscryptTlsIfAvailable()
        appContext?.let { ctx ->
            runCatching { SessionCookieJar.init(ctx) }
            runCatching { HostHealthTracker.init(ctx) }
            runCatching { AppNetworkOptimizer.init(ctx) }
            runCatching { ResolvedStreamCache.init(ctx) }
        }
    }

    private data class CachedHttpEntry(
        val body: String,
        val savedAtMs: Long
    )

    private val perfProfile = appContext?.let { com.streamnext.app.core.DevicePerformanceProfile.fromContext(it) }
    private val inFlightGets = ConcurrentHashMap<String, Deferred<String>>()
    private val deadHostsUntilMs = ConcurrentHashMap<String, Long>()
    private val memoryGetCache = object : LinkedHashMap<String, CachedHttpEntry>(80, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedHttpEntry>?): Boolean {
            return size > MAX_MEMORY_HTTP_CACHE_ENTRIES
        }
    }

    private fun safeReadBody(responseBody: okhttp3.ResponseBody?): String {
        if (responseBody == null) return ""
        return runCatching {
            // ANTES: responseBody.string() descargaba y decodificaba el cuerpo
            // COMPLETO en memoria y recortaba después — una página/host de
            // decenas de MB (o un gzip muy expansivo) agotaba la RAM antes del
            // recorte y la app se cerraba al buscar con varias fuentes en
            // paralelo. Ahora se lee del stream hasta el tope real y se corta
            // ahí: nunca se materializa más del límite.
            val maxBytes = 1_500_000
            val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buf = ByteArray(32 * 1024)
            responseBody.byteStream().use { input ->
                var remaining = maxBytes
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size, remaining))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
            val charset = responseBody.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
            String(out.toByteArray(), charset)
        }.getOrDefault("")
    }

    private fun getCachedHttpBody(key: String, ttlMs: Long): String? {
        synchronized(memoryGetCache) {
            val entry = memoryGetCache[key] ?: return null
            if (System.currentTimeMillis() - entry.savedAtMs > ttlMs) {
                memoryGetCache.remove(key)
                return null
            }
            return entry.body
        }
    }

    private fun putCachedHttpBody(key: String, body: String) {
        if (body.isBlank() || body.length > MAX_CACHED_BODY_CHARS) return
        synchronized(memoryGetCache) {
            memoryGetCache[key] = CachedHttpEntry(body, System.currentTimeMillis())
        }
    }

    override fun currentNetworkPolicy(): EffectiveNetworkPolicy =
        AppNetworkOptimizer.currentPolicy(appContext, perfProfile)

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = perfProfile?.httpMaxRequests ?: 96
                    maxRequestsPerHost = perfProfile?.httpMaxRequestsPerHost ?: 14
                }
            )
            .apply {
                appContext?.cacheDir?.let { dir ->
                    val cacheSize = perfProfile?.httpCacheBytes ?: (8L * 1024L * 1024L)
                    runCatching { Cache(File(dir, "streamnext_http_cache"), cacheSize) }
                        .getOrNull()
                        ?.let { cache(it) }
                }
                applyHardenedTls(this)
            }
            .dns(ResilientDns)
            .cookieJar(SessionCookieJar())
            .connectionPool(sharedConnectionPool)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            // callTimeout total: sin él, cancelar la corrutina NO corta un
            // execute() bloqueante en curso (la llamada sigue hasta morir
            // sola, reteniendo el permiso del semáforo de búsqueda y
            // acumulando trabajo zombi tras cada nueva búsqueda).
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val fastClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(2_500, TimeUnit.MILLISECONDS)
            .readTimeout(3_800, TimeUnit.MILLISECONDS)
            .writeTimeout(2_500, TimeUnit.MILLISECONDS)
            // 9 s: con 5,2 s el cliente rápido abortaba embeds cuyo interstitial
            // tarda más (normal en estos hosts) antes de poder resolverlos.
            .callTimeout(9_000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val fastHttp1Client: OkHttpClient by lazy {
        fastClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }

    private val http1Client: OkHttpClient by lazy {
        client.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }

    private val probeClient: OkHttpClient by lazy {
        client.newBuilder()
            .connectTimeout(3_000, TimeUnit.MILLISECONDS)
            .readTimeout(3_000, TimeUnit.MILLISECONDS)
            .writeTimeout(3_000, TimeUnit.MILLISECONDS)
            .callTimeout(4_000, TimeUnit.MILLISECONDS)
            .addNetworkInterceptor(streamingHeaderSanitizer)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val probeHttp1Client: OkHttpClient by lazy {
        probeClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }

    override suspend fun measureThroughputKbps(
        url: String,
        headers: Map<String, String>
    ): Long = withContext(Dispatchers.IO) {
        if (!url.startsWith("http", ignoreCase = true)) return@withContext 0L
        val builder = Request.Builder().url(url)
        if (!headers.keys.any { it.equals("User-Agent", true) }) {
            builder.header("User-Agent", DESKTOP_UA)
        }
        headers.forEach { (k, v) ->
            if (!k.equals("X-Allow-Direct-Page", true) && v.isNotBlank()) builder.header(k, v)
        }
        builder.header("Range", "bytes=0-262143")
        val startedNs = System.nanoTime()
        val bytes = runCatching {
            client.newCall(builder.build()).executeCancellable().use { resp ->
                if (resp.code !in 200..299) return@use 0
                resp.body?.bytes()?.size ?: 0
            }
        }.getOrDefault(0)
        if (bytes <= 0) return@withContext 0L
        val elapsedSec = (System.nanoTime() - startedNs) / 1_000_000_000.0
        if (elapsedSec <= 0.01) return@withContext 0L
        (bytes / 1024.0 / elapsedSec).toLong()
    }

    override fun prewarmConnection(url: String, referer: String?) {
        if (!url.startsWith("http", ignoreCase = true)) return
        if (currentNetworkPolicy().isDataSavingActive) return
        val lower = url.lowercase()
        val isLikelyMedia = lower.contains(".m3u8") ||
            lower.contains(".mp4") ||
            lower.contains(".mpd") ||
            lower.contains("/hls") ||
            lower.contains("master.txt") ||
            lower.contains("videoplayback")
        if (isLikelyMedia) {
            prewarmStreamingConnection(url, referer)
            return
        }
        runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DESKTOP_UA)
                .apply { if (!referer.isNullOrBlank()) header("Referer", referer) }
                .build()
            client.newCall(req).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) {}
                override fun onResponse(call: okhttp3.Call, response: Response) {
                    response.close()
                }
            })
        }
    }

    override fun prewarmStreamingConnection(url: String, referer: String?) {
        if (!url.startsWith("http", ignoreCase = true)) return
        if (currentNetworkPolicy().isDataSavingActive) return
        runCatching {
            val streamingClient = getOrCreateSharedStreamingClient(useHttp1Only = false)
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DESKTOP_UA)
                .apply { if (!referer.isNullOrBlank()) header("Referer", referer) }
                .build()
            streamingClient.newCall(req).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) {}
                override fun onResponse(call: okhttp3.Call, response: Response) {
                    response.close()
                }
            })
        }
    }

    override fun clearHttpCacheOnly() {
        synchronized(memoryGetCache) {
            memoryGetCache.clear()
        }
        deadHostsUntilMs.clear()
        ResilientDns.clearCache()
        runCatching { client.cache?.evictAll() }
        runCatching { appContext?.cacheDir?.let { File(it, "streamnext_http_cache").deleteRecursively() } }
    }

    override fun clearCache() {
        clearHttpCacheOnly()
        SessionCookieJar.clearShared(clearPersisted = true)
        runCatching { CookieManager.getInstance().removeAllCookies(null) }
    }

    /**
     * [execute] bloqueante pero cancelable: registra el [Call] en el Job
     * actual para que un timeout/cancelación de la corrutina corte la llamada
     * HTTP al instante. Sin esto, `execute()` ignoraba la cancelación y el
     * presupuesto de resolución no podía cortar nada (spinner infinito).
     */
    private suspend fun Call.executeCancellable(): Response {
        val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) runCatching { cancel() }
        }
        return try {
            execute()
        } finally {
            handle.dispose()
        }
    }

    private suspend fun executeWithRetry(
        request: Request,
        maxRetries: Int = 1,
        allowHttp1Fallback: Boolean = true,
        useFastTimeouts: Boolean = false
    ): Response {
        var attempt = 0
        var useHttp1 = false
        var lastError: IOException? = null
        val hostKey = request.url.host.lowercase()
        val now = System.currentTimeMillis()
        if (useFastTimeouts) {
            val blockedUntil = deadHostsUntilMs[hostKey]
            if (blockedUntil != null && blockedUntil > now) {
                throw UnknownHostException("Host DNS temporalmente inaccesible ($hostKey)")
            }
        }
        while (attempt <= maxRetries) {
            val activeClient = when {
                useHttp1 && useFastTimeouts -> fastHttp1Client
                useHttp1 -> http1Client
                useFastTimeouts -> fastClient
                else -> client
            }
            try {
                val response = activeClient.newCall(request).executeCancellable()
                deadHostsUntilMs.remove(hostKey)
                if (!useFastTimeouts && response.code in RETRYABLE_HTTP_CODES && attempt < maxRetries) {
                    response.close()
                    attempt++
                    delay(80L * attempt)
                    continue
                }
                return response
            } catch (ioe: IOException) {
                lastError = ioe
                val isHardUnreachable = ioe is UnknownHostException ||
                    ioe is java.net.ConnectException ||
                    ioe is java.net.SocketTimeoutException
                if (useFastTimeouts && isHardUnreachable) {
                    deadHostsUntilMs[hostKey] = System.currentTimeMillis() + 45_000L
                    throw ioe
                }
                if (ioe is SSLHandshakeException || ioe is UnknownHostException || attempt >= maxRetries) {
                    throw ioe
                }
                if (allowHttp1Fallback &&
                    (ioe is StreamResetException || ioe is ProtocolException || (!useFastTimeouts && attempt >= 1))
                ) {
                    useHttp1 = true
                    attempt++
                    delay(80L * attempt)
                    continue
                }
                if (useFastTimeouts) {
                    throw ioe
                }
                attempt++
                delay(80L * attempt)
            }
        }
        throw lastError ?: IOException("Error de conexión con el servidor")
    }

    override suspend fun fetchHttp(
        url: String,
        useDesktopMode: Boolean,
        referer: String?
    ): String = fetchHttpFast(
        url = url,
        useDesktopMode = useDesktopMode,
        referer = referer,
        allowWebViewFallback = true
    )

    override suspend fun fetchHttpFast(
        url: String,
        useDesktopMode: Boolean,
        referer: String?,
        allowWebViewFallback: Boolean
    ): String {
        val ua = if (useDesktopMode) DESKTOP_UA else MOBILE_UA
        val headers = buildMap {
            put("User-Agent", ua)
            put("Accept", "text/html,application/xhtml+xml,application/json,*/*;q=0.9")
            put("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            put("Upgrade-Insecure-Requests", "1")
            if (!referer.isNullOrBlank()) {
                put("Referer", referer)
            }
        }
        return fetchWithHeadersInternal(url, headers, allowWebViewFallback)
    }

    override suspend fun fetchWithHeaders(
        url: String,
        headers: Map<String, String>
    ): String = fetchWithHeadersInternal(url, headers, allowWebViewFallback = true)

    private suspend fun fetchWithHeadersInternal(
        url: String,
        headers: Map<String, String>,
        allowWebViewFallback: Boolean
    ): String = withContext(Dispatchers.IO) {
        val policy = currentNetworkPolicy()
        val uaKey = headers["User-Agent"].orEmpty().ifBlank { DESKTOP_UA }
        val refKey = headers["Referer"].orEmpty()
        val hasCustomAuthOrCookie = headers.keys.any {
            it.equals("Authorization", true) || it.equals("Cookie", true) || it.equals("X-XSRF-TOKEN", true)
        }
        val cacheKey = if (!hasCustomAuthOrCookie) "${url.trim()}|$uaKey|$refKey" else null
        val ttlMs = if (policy.isDataSavingActive) MEMORY_CACHE_TTL_DATA_SAVER_MS else MEMORY_CACHE_TTL_MS

        if (cacheKey != null) {
            getCachedHttpBody(cacheKey, ttlMs)?.let { cached ->
                return@withContext cached
            }
        }

        // Coalesce concurrent requests to the exact same URL so only 1 wire download happens
        if (cacheKey != null) {
            val existing = inFlightGets[cacheKey]
            if (existing != null && existing.isActive) {
                return@withContext existing.await()
            }
            return@withContext coroutineScope {
                val created = async {
                    executeUncachedGet(url, headers, allowWebViewFallback, policy)
                        .also { body -> putCachedHttpBody(cacheKey, body) }
                }
                val racer = inFlightGets.putIfAbsent(cacheKey, created)
                if (racer != null && racer.isActive) {
                    created.cancel()
                    racer.await()
                } else {
                    try {
                        created.await()
                    } finally {
                        inFlightGets.remove(cacheKey, created)
                    }
                }
            }
        }

        executeUncachedGet(url, headers, allowWebViewFallback, policy)
    }

    private suspend fun executeUncachedGet(
        url: String,
        headers: Map<String, String>,
        allowWebViewFallback: Boolean,
        policy: EffectiveNetworkPolicy
    ): String {
        val relayAlwaysUrl = AppNetworkOptimizer.resolveActiveRelayUrlForTarget(url, isRetryAfterFailure = false)
        val effectiveInitialUrl = relayAlwaysUrl ?: url
        val builder = Request.Builder().url(effectiveInitialUrl)
        if (!headers.containsKey("User-Agent")) {
            builder.header("User-Agent", DESKTOP_UA)
        }
        if (policy.isDataSavingActive) {
            builder.header("Save-Data", "on")
            builder.cacheControl(CacheControl.Builder().maxStale(10, TimeUnit.MINUTES).build())
        }
        if (relayAlwaysUrl == null) {
            headers.forEach { (k, v) -> builder.header(k, v) }
        } else {
            builder.header("User-Agent", headers["User-Agent"] ?: DESKTOP_UA)
        }

        val isFastRequest = !allowWebViewFallback
        val startNs = System.nanoTime()
        val initialResponse = try {
            executeWithRetry(
                request = builder.build(),
                maxRetries = 1,
                useFastTimeouts = isFastRequest
            )
        } catch (ioe: IOException) {
            HostHealthTracker.recordFailure(url)
            if (relayAlwaysUrl == null) {
                val relayFallback = AppNetworkOptimizer.resolveActiveRelayUrlForTarget(url, isRetryAfterFailure = true)
                if (!relayFallback.isNullOrBlank()) {
                    val relayResp = fetchViaRelayOrNull(relayFallback, headers["User-Agent"] ?: DESKTOP_UA)
                    if (relayResp != null) {
                        HostHealthTracker.recordSuccess(url, (System.nanoTime() - startNs) / 1_000_000L)
                        return relayResp
                    }
                }
            }
            throw ioe
        }

        initialResponse.use { response ->
            val finalUrl = response.request.url.toString()
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (response.isSuccessful && isBinaryMediaContentType(contentType, finalUrl)) {
                HostHealthTracker.recordSuccess(url, (System.nanoTime() - startNs) / 1_000_000L)
                return ""
            }
            val body = safeReadBody(response.body)
            if (!response.isSuccessful) {
                HostHealthTracker.recordFailure(url, response.code)
                val useDesktop = headers["User-Agent"]?.contains("Mobile") != true
                if (relayAlwaysUrl == null) {
                    val relayFallback = AppNetworkOptimizer.resolveActiveRelayUrlForTarget(url, isRetryAfterFailure = true)
                    if (!relayFallback.isNullOrBlank()) {
                        val relayBody = fetchViaRelayOrNull(relayFallback, headers["User-Agent"] ?: DESKTOP_UA)
                        if (!relayBody.isNullOrBlank() && !isChallengeOrBlocked(200, relayBody)) {
                            HostHealthTracker.recordSuccess(url, (System.nanoTime() - startNs) / 1_000_000L)
                            return relayBody
                        }
                    }
                }
                if (allowWebViewFallback &&
                    ProtectionShieldManager.stateFlow.value.silentCloudflarePass &&
                    isHtmlChallengeEligible(url) &&
                    isChallengeOrBlocked(response.code, body) &&
                    appContext != null
                ) {
                    val rendered = renderDomWithWebView(url, useDesktop, headers["Referer"])
                    if (!rendered.isNullOrBlank() && !detectInteractiveChallenge(200, rendered).first) {
                        ProtectionShieldManager.markDomainVerified(url)
                        ProtectionShieldManager.recordCaptchaAvoided(url)
                        return rendered
                    }
                }
                // Fallback retry on HTTP 403/406/401/429 with swapped UA & same-origin Referer (and no-referer fallback) over HTTP/1.1
                if (response.code in setOf(401, 403, 406, 429)) {
                    val altUa = if (useDesktop) MOBILE_UA else DESKTOP_UA
                    val origin = extractOriginFromUrl(url)
                    val refererCandidates = listOfNotNull(
                        origin.takeIf { it.isNotBlank() }?.let { "$it/" },
                        null
                    )
                    for (refCandidate in refererCandidates) {
                        val altReq = Request.Builder()
                            .url(url)
                            .header("User-Agent", altUa)
                            .header("Accept", headers["Accept"] ?: "text/html,application/xhtml+xml,application/json,*/*;q=0.9")
                            .header("Accept-Language", headers["Accept-Language"] ?: "es-ES,es;q=0.9,en;q=0.8")
                            .header("Sec-Fetch-Dest", "document")
                            .header("Sec-Fetch-Mode", "navigate")
                            .header("Sec-Fetch-Site", if (refCandidate != null) "same-origin" else "cross-site")
                            .header("Sec-Ch-Ua", "\"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
                            .header("Sec-Ch-Ua-Mobile", if (altUa == MOBILE_UA) "?1" else "?0")
                            .header("Sec-Ch-Ua-Platform", if (altUa == MOBILE_UA) "\"Android\"" else "\"Windows\"")
                            .apply {
                                if (!refCandidate.isNullOrBlank()) header("Referer", refCandidate)
                            }
                            .build()
                        val altSuccessBody = runCatching {
                            http1Client.newCall(altReq).executeCancellable().use { altResp ->
                                val altCt = altResp.header("Content-Type").orEmpty().lowercase()
                                val altFinal = altResp.request.url.toString()
                                if (altResp.isSuccessful && isBinaryMediaContentType(altCt, altFinal)) {
                                    return@use ""
                                }
                                val altBody = safeReadBody(altResp.body)
                                if (altResp.isSuccessful && altBody.isNotBlank() && !isChallengeOrBlocked(altResp.code, altBody)) {
                                    altBody
                                } else {
                                    null
                                }
                            }
                        }.getOrNull()
                        if (altSuccessBody != null) return altSuccessBody
                    }
                }
                val host = runCatching { URI(url).host.orEmpty() }.getOrDefault(url)
                val (isChallenge, isRecap) = detectInteractiveChallenge(response.code, body)
                if (isChallenge) {
                    ProtectionShieldManager.markHostCaptchaWalled(finalUrl.ifBlank { url })
                    throw SiteChallengeException(
                        code = response.code,
                        host = host,
                        challengeUrl = finalUrl.ifBlank { url },
                        isRecaptcha = isRecap,
                        message = if (isRecap) {
                            "$host requiere completar reCAPTCHA"
                        } else {
                            "$host requiere verificación de navegador"
                        }
                    )
                }
                throw HttpStatusException(response.code, host, "HTTP ${response.code} al consultar $host")
            }
            val (okChallenge, okRecap) = detectInteractiveChallenge(response.code, body)
            if (okChallenge && isHtmlChallengeEligible(url)) {
                if (allowWebViewFallback &&
                    ProtectionShieldManager.stateFlow.value.silentCloudflarePass &&
                    appContext != null
                ) {
                    val useDesktop = headers["User-Agent"]?.contains("Mobile") != true
                    val rendered = renderDomWithWebView(url, useDesktop, headers["Referer"])
                    if (!rendered.isNullOrBlank() && !detectInteractiveChallenge(200, rendered).first) {
                        ProtectionShieldManager.markDomainVerified(url)
                        ProtectionShieldManager.recordCaptchaAvoided(url)
                        return rendered
                    }
                }
                val host = runCatching { URI(url).host.orEmpty() }.getOrDefault(url)
                ProtectionShieldManager.markHostCaptchaWalled(finalUrl.ifBlank { url })
                throw SiteChallengeException(
                    code = response.code,
                    host = host,
                    challengeUrl = finalUrl.ifBlank { url },
                    isRecaptcha = okRecap,
                    message = if (okRecap) {
                        "$host requiere completar reCAPTCHA"
                    } else {
                        "$host requiere verificación de navegador"
                    }
                )
            }
            HostHealthTracker.recordSuccess(url, (System.nanoTime() - startNs) / 1_000_000L)
            return body
        }
    }

    private fun fetchViaRelayOrNull(relayTargetUrl: String, userAgent: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(relayTargetUrl)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/json,*/*;q=0.9")
                .build()
            fastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (isBinaryMediaContentType(ct, resp.request.url.toString())) return@use ""
                safeReadBody(resp.body)
            }
        }.getOrNull()
    }

    override suspend fun resolveRedirectUrl(
        url: String,
        referer: String?
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
            if (!referer.isNullOrBlank()) builder.header("Referer", referer)
            executeWithRetry(builder.build(), maxRetries = 1).use { response ->
                val finalUrl = response.request.url.toString()
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (isBinaryMediaContentType(contentType, finalUrl)) {
                    return@use finalUrl
                }
                val body = if (finalUrl.contains("vertexaisearch.cloud.google.com", ignoreCase = true) ||
                    (response.body?.contentLength() ?: 0L) in 1L..120_000L
                ) {
                    response.body?.string().orEmpty()
                } else {
                    ""
                }
                if (body.isNotBlank() && finalUrl.contains("vertexaisearch.cloud.google.com", ignoreCase = true)) {
                    extractHtmlOrJsRedirect(body, finalUrl)?.let { return@use it }
                }
                finalUrl
            }
        }.getOrNull()
    }

    override suspend fun postForm(
        url: String,
        formParams: Map<String, String>,
        useDesktopMode: Boolean,
        referer: String?
    ): String = withContext(Dispatchers.IO) {
        val ua = if (useDesktopMode) DESKTOP_UA else MOBILE_UA
        val altUa = if (useDesktopMode) MOBILE_UA else DESKTOP_UA
        val formBody = FormBody.Builder().apply {
            formParams.forEach { (k, v) -> add(k, v) }
        }.build()
        val effectiveReferer = referer?.takeIf { it.isNotBlank() } ?: extractOriginFromUrl(url).let { if (it.isNotBlank()) "$it/" else "" }
        val origin = extractOriginFromUrl(effectiveReferer.ifBlank { url })

        fun buildPostRequest(userAgent: String): Request = Request.Builder()
            .url(url)
            .post(formBody)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json,text/html,*/*;q=0.8")
            .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            .header("X-Requested-With", "XMLHttpRequest")
            .apply {
                if (effectiveReferer.isNotBlank()) header("Referer", effectiveReferer)
                if (origin.isNotBlank()) header("Origin", origin)
            }
            .build()

        runCatching {
            executeWithRetry(buildPostRequest(ua), maxRetries = 1).use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) return@runCatching body
                if (response.code in setOf(401, 403, 406)) {
                    http1Client.newCall(buildPostRequest(altUa)).executeCancellable().use { altResp ->
                        return@runCatching if (altResp.isSuccessful) altResp.body?.string().orEmpty() else ""
                    }
                }
                ""
            }
        }.getOrDefault("")
    }

    override suspend fun fetchResponseInfo(
        url: String,
        headers: Map<String, String>
    ): FetchedHttpResponse? = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(url)
            if (!headers.containsKey("User-Agent")) {
                builder.header("User-Agent", DESKTOP_UA)
            }
            if (!headers.containsKey("Accept-Language")) {
                builder.header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            }
            headers.forEach { (k, v) -> builder.header(k, v) }
            executeWithRetry(builder.build(), maxRetries = 1).use { response ->
                val headersMap = response.headers.toMultimap()
                val finalUrl = response.request.url.toString()
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (response.isSuccessful && isBinaryMediaContentType(contentType, finalUrl)) {
                    return@use FetchedHttpResponse(
                        code = response.code,
                        body = "",
                        headers = headersMap,
                        finalUrl = finalUrl
                    )
                }
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful || response.code !in setOf(401, 403, 406)) {
                    FetchedHttpResponse(
                        code = response.code,
                        body = body,
                        headers = headersMap,
                        finalUrl = finalUrl
                    )
                } else {
                    val usedDesktop = headers["User-Agent"]?.contains("Mobile") != true
                    val origin = extractOriginFromUrl(url)
                    val altUa = if (usedDesktop) MOBILE_UA else DESKTOP_UA
                    val retryReq = Request.Builder()
                        .url(url)
                        .header("User-Agent", altUa)
                        .header("Accept", headers["Accept"] ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                        .header("Sec-Fetch-Dest", "iframe")
                        .header("Sec-Fetch-Mode", "navigate")
                        .header("Sec-Fetch-Site", "cross-site")
                        .header("Sec-Ch-Ua", "\"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
                        .header("Sec-Ch-Ua-Mobile", if (altUa == MOBILE_UA) "?1" else "?0")
                        .apply {
                            if (origin.isNotBlank()) header("Referer", "$origin/")
                        }
                        .build()
                    http1Client.newCall(retryReq).executeCancellable().use { retryResp ->
                        val retryFinal = retryResp.request.url.toString()
                        val retryCt = retryResp.header("Content-Type").orEmpty().lowercase()
                        if (retryResp.isSuccessful) {
                            val retryBody = if (isBinaryMediaContentType(retryCt, retryFinal)) "" else retryResp.body?.string().orEmpty()
                            FetchedHttpResponse(
                                code = retryResp.code,
                                body = retryBody,
                                headers = retryResp.headers.toMultimap(),
                                finalUrl = retryFinal
                            )
                        } else {
                            FetchedHttpResponse(
                                code = response.code,
                                body = body,
                                headers = headersMap,
                                finalUrl = finalUrl
                            )
                        }
                    }
                }
            }
        }.getOrNull()
    }

    override suspend fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String>,
        csrfCookieUrl: String?
    ): String = withContext(Dispatchers.IO) {
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val parsedHttpUrl = url.toHttpUrlOrNull()
        val derivedOrigin = extractOriginFromUrl(headers["Referer"].orEmpty().ifBlank { url })

        fun buildRequest(): Request {
            val builder = Request.Builder()
                .url(url)
                .post(jsonBody.toRequestBody(mediaType))
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "application/json, */*")
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                .header("Content-Type", "application/json")
                .header("X-Requested-With", "XMLHttpRequest")
            if (derivedOrigin.isNotBlank() && !headers.keys.any { it.equals("Origin", true) }) {
                builder.header("Origin", derivedOrigin)
            }
            headers.forEach { (k, v) -> builder.header(k, v) }
            if (parsedHttpUrl != null && !headers.containsKey("X-XSRF-TOKEN")) {
                val xsrf = client.cookieJar.loadForRequest(parsedHttpUrl)
                    .firstOrNull { it.name == "XSRF-TOKEN" }
                    ?.value
                if (!xsrf.isNullOrBlank()) {
                    runCatching { URLDecoder.decode(xsrf, "UTF-8") }.getOrNull()?.let { decoded ->
                        builder.header("X-XSRF-TOKEN", decoded)
                    }
                }
            }
            return builder.build()
        }

        runCatching {
            executeWithRetry(buildRequest(), maxRetries = 1).use { initial ->
                if ((initial.code == 419 || initial.code == 403) && !csrfCookieUrl.isNullOrBlank()) {
                    initial.close()
                    runCatching {
                        val csrfReq = Request.Builder()
                            .url(csrfCookieUrl)
                            .header("User-Agent", DESKTOP_UA)
                            .build()
                        executeWithRetry(csrfReq, maxRetries = 1).close()
                    }
                    executeWithRetry(buildRequest(), maxRetries = 1).use { retry ->
                        return@runCatching if (retry.isSuccessful) retry.body?.string().orEmpty() else ""
                    }
                }
                if (initial.isSuccessful) return@runCatching initial.body?.string().orEmpty()
                if (initial.code in setOf(401, 403, 406)) {
                    val altReq = buildRequest().newBuilder().header("User-Agent", MOBILE_UA).build()
                    http1Client.newCall(altReq).executeCancellable().use { altResp ->
                        return@runCatching if (altResp.isSuccessful) altResp.body?.string().orEmpty() else ""
                    }
                }
                ""
            }
        }.getOrDefault("")
    }

    override suspend fun probeStreamUrl(
        url: String,
        headers: Map<String, String>,
        expectDirectMedia: Boolean
    ): StreamProbeResult? = withContext(Dispatchers.IO) {
        if (!url.startsWith("http", ignoreCase = true)) {
            return@withContext StreamProbeResult(reachable = false, isHardDead = true)
        }
        val startedNs = System.nanoTime()
        val lowerUrl = url.lowercase()
        val isManifestLike = expectDirectMedia && (
            lowerUrl.contains(".m3u8") ||
                lowerUrl.contains(".mpd") ||
                lowerUrl.contains("master.txt") ||
                lowerUrl.contains("/hls") ||
                lowerUrl.contains("/m3u8/") ||
                lowerUrl.contains("urlset") ||
                lowerUrl.contains("/playlist") ||
                lowerUrl.contains("/manifest")
            )

        fun buildBaseRequest(
            stripOrigin: Boolean = false,
            stripReferer: Boolean = false
        ): Request.Builder {
            val b = Request.Builder().url(url)
            if (!headers.keys.any { it.equals("User-Agent", true) }) {
                b.header("User-Agent", DESKTOP_UA)
            }
            if (!headers.keys.any { it.equals("Accept-Language", true) }) {
                b.header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            }
            headers.forEach { (k, v) ->
                if (!k.equals("X-Allow-Direct-Page", true) &&
                    v.isNotBlank() &&
                    !(stripOrigin && k.equals("Origin", true)) &&
                    !(stripReferer && k.equals("Referer", true))
                ) {
                    b.header(k, v)
                }
            }
            return b
        }

        fun readPrefix(
            resp: Response,
            maxBytes: Long = when {
                isManifestLike -> 32_768L
                !expectDirectMedia -> 16_384L
                else -> 2_048L
            }
        ): String = runCatching {
            val body = resp.body ?: return@runCatching ""
            val src = body.source()
            src.request(maxBytes)
            val takeBytes = minOf(src.buffer.size, maxBytes)
            if (takeBytes > 0L) src.buffer.clone().readUtf8(takeBytes) else ""
        }.getOrDefault("")

        fun extractTotalBytes(resp: Response, wasRangeRequest: Boolean): Long {
            val rangeHeader = resp.header("Content-Range").orEmpty()
            val totalFromRange = rangeHeader.substringAfter('/', "").trim().toLongOrNull()
            if (totalFromRange != null && totalFromRange > 0L) return totalFromRange
            // En respuestas 206 o peticiones Range sin Content-Range numérico total,
            // Content-Length solo mide el fragmento de 1 KB: jamás usarlo como tamaño total del video.
            if (resp.code == 206 || wasRangeRequest) return -1L
            val cl = resp.header("Content-Length")?.trim()?.toLongOrNull() ?: -1L
            return if (cl >= 0L) cl else -1L
        }

        fun evaluateResponse(
            code: Int,
            contentType: String,
            prefix: String,
            contentLengthBytes: Long = -1L,
            isPartialRangeResponse: Boolean = false
        ): StreamProbeResult {
            val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            val ct = contentType.lowercase()
            val prefixLower = prefix.lowercase()
            if (code in setOf(404, 410, 451)) {
                return StreamProbeResult(
                    reachable = false,
                    statusCode = code,
                    contentType = ct,
                    latencyMs = latencyMs,
                    isHardDead = true,
                    contentLengthBytes = contentLengthBytes,
                    isDamagedOrIncomplete = true,
                    damageReason = "Enlace caído (HTTP $code)"
                )
            }
            // Errores 5xx en sondas suelen ser temporales o bloqueos anti-sonda: NO marcar como hard-dead
            if (code in setOf(500, 502, 503, 504)) {
                return StreamProbeResult(
                    reachable = false,
                    statusCode = code,
                    contentType = ct,
                    latencyMs = latencyMs,
                    isHardDead = false,
                    contentLengthBytes = contentLengthBytes,
                    isDamagedOrIncomplete = false
                )
            }
            if (code in 200..299 || code == 206 || code == 304) {
                if (expectDirectMedia) {
                    val damageReason = com.streamnext.app.player.NativeMediaIntegrityGuard.detectProbeDamageReason(
                        url = url,
                        expectDirectMedia = true,
                        statusCode = code,
                        contentType = ct,
                        contentLengthBytes = contentLengthBytes,
                        payloadPreview = prefix,
                        isPartialRangeResponse = isPartialRangeResponse || (code == 206 && contentLengthBytes <= 0L)
                    )
                    if (damageReason != null) {
                        return StreamProbeResult(
                            reachable = false,
                            statusCode = code,
                            contentType = ct,
                            latencyMs = latencyMs,
                            isHardDead = true,
                            contentLengthBytes = contentLengthBytes,
                            estimatedDurationSec = StreamDurationFilter.estimateHlsVodDurationSeconds(prefix),
                            isDamagedOrIncomplete = true,
                            damageReason = damageReason
                        )
                    }
                } else {
                    val hasLivePlayerSignature = prefixLower.contains(".m3u8") ||
                        prefixLower.contains(".mp4") ||
                        prefixLower.contains("<video") ||
                        prefixLower.contains("jwplayer(") ||
                        prefixLower.contains("videojs(") ||
                        prefixLower.contains("plyr")
                    val isDeadEmbedText = !hasLivePlayerSignature &&
                        DEAD_EMBED_TEXT_MARKERS.any { prefixLower.contains(it) }
                    if (isDeadEmbedText) {
                        return StreamProbeResult(
                            reachable = false,
                            statusCode = code,
                            contentType = ct,
                            latencyMs = latencyMs,
                            isHardDead = true,
                            isDamagedOrIncomplete = true,
                            damageReason = "Video eliminado o no disponible"
                        )
                    }
                }
                HostHealthTracker.recordSuccess(url, latencyMs)
                return StreamProbeResult(
                    reachable = true,
                    statusCode = code,
                    contentType = ct,
                    latencyMs = latencyMs,
                    isHardDead = false,
                    contentLengthBytes = contentLengthBytes,
                    estimatedDurationSec = if (isManifestLike) StreamDurationFilter.estimateHlsVodDurationSeconds(prefix) else null
                )
            }
            // 401/403/429/5xx are NOT hard-dead: ExoPlayer/LocalStreamProxy/WebView sniffer can recover via
            // header escalation, HTTP/1.1, or WebView cookies. Mark reachable=false, isHardDead=false.
            return StreamProbeResult(
                reachable = false,
                statusCode = code,
                contentType = ct,
                latencyMs = latencyMs,
                isHardDead = false,
                contentLengthBytes = contentLengthBytes
            )
        }

        fun probeViaGet(
            activeClient: OkHttpClient,
            stripOrigin: Boolean = false,
            stripReferer: Boolean = false,
            allowRangeHeader: Boolean = true
        ): StreamProbeResult {
            val builder = buildBaseRequest(stripOrigin = stripOrigin, stripReferer = stripReferer).get()
            val sendRange = allowRangeHeader && expectDirectMedia && !isManifestLike
            // Never send Range header on HLS/DASH manifests (many CDNs reject Range on .m3u8 with 403/416/400)
            if (sendRange) {
                builder.header("Range", "bytes=0-1023")
            }
            return activeClient.newCall(builder.build()).execute().use { getResp ->
                val ct = getResp.header("Content-Type").orEmpty()
                val totalBytes = extractTotalBytes(getResp, wasRangeRequest = sendRange)
                val prefix = readPrefix(getResp)
                evaluateResponse(
                    code = getResp.code,
                    contentType = ct,
                    prefix = prefix,
                    contentLengthBytes = totalBytes,
                    isPartialRangeResponse = sendRange && totalBytes <= 0L
                )
            }
        }

        runCatching {
            var result: StreamProbeResult
            if (isManifestLike) {
                // Directly read up to 32 KB of playlist to validate #EXTM3U integrity & VOD duration
                result = probeViaGet(probeClient)
            } else {
                val headOutcome = probeClient.newCall(buildBaseRequest().head().build()).executeCancellable().use { headResp ->
                    val headCode = headResp.code
                    val headCt = headResp.header("Content-Type").orEmpty()
                    val headBytes = extractTotalBytes(headResp, wasRangeRequest = false)
                    val needsGet = headCode in setOf(400, 401, 403, 405, 406, 416, 501) ||
                        (headCode in 200..299 && (
                            headCt.contains("html", ignoreCase = true) ||
                                headCt.isBlank() ||
                                !expectDirectMedia ||
                                headBytes in 0L until com.streamnext.app.player.NativeMediaIntegrityGuard.MIN_CORRUPT_DIRECT_BYTES
                            ))
                    if (!needsGet) {
                        evaluateResponse(headCode, headCt, "", headBytes)
                    } else {
                        null
                    }
                }
                result = headOutcome ?: probeViaGet(probeClient)
                if (expectDirectMedia && !isManifestLike && !result.reachable && result.statusCode in setOf(400, 405, 416, 501)) {
                    val noRange = runCatching { probeViaGet(probeClient, allowRangeHeader = false) }.getOrNull()
                    if (noRange != null && (noRange.reachable || noRange.isHardDead)) {
                        result = noRange
                    }
                }
            }

            // If direct stream returned 401/403/406 with Referer/Origin, retry cleanly over HTTP/1.1 without Origin/Referer
            if (expectDirectMedia && !result.reachable && result.statusCode in setOf(401, 403, 406)) {
                val hasOrigin = headers.keys.any { it.equals("Origin", true) }
                if (hasOrigin) {
                    val noOrigin = runCatching { probeViaGet(probeHttp1Client, stripOrigin = true) }.getOrNull()
                    if (noOrigin != null && noOrigin.reachable) return@runCatching noOrigin
                }
                val clean = runCatching {
                    probeViaGet(probeHttp1Client, stripOrigin = true, stripReferer = true)
                }.getOrNull()
                if (clean != null && clean.reachable) return@runCatching clean
            }

            result
        }.getOrElse {
            // Network timeout / transient socket reset during probe MUST NOT mark the stream hard-dead!
            StreamProbeResult(
                reachable = false,
                statusCode = 0,
                contentType = "",
                latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L),
                isHardDead = false
            )
        }
    }

    override suspend fun renderDomWithWebView(
        url: String,
        useDesktopMode: Boolean,
        referer: String?
    ): String? = executeWebViewRender(
        url = url,
        useDesktopMode = useDesktopMode,
        referer = referer,
        interactiveSeasons = false
    ).html

    override suspend fun renderDynamicDetailWithWebView(
        url: String,
        useDesktopMode: Boolean,
        referer: String?
    ): WebViewDynamicSnapshot = executeWebViewRender(
        url = url,
        useDesktopMode = useDesktopMode,
        referer = referer,
        interactiveSeasons = true
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun executeWebViewRender(
        url: String,
        useDesktopMode: Boolean,
        referer: String?,
        interactiveSeasons: Boolean
    ): WebViewDynamicSnapshot {
        val ctx = appContext ?: return WebViewDynamicSnapshot(html = null)
        if (shouldSkipBackgroundWebView()) {
            return WebViewDynamicSnapshot(html = null)
        }
        val timeoutMs = if (interactiveSeasons) WEBVIEW_INTERACTIVE_TIMEOUT_MS else WEBVIEW_TIMEOUT_MS
        // El timeout envuelve TAMBIÉN la espera en la cola del mutex: antes,
        // con varias fuentes cayendo al fallback WebView, las demás esperaban
        // indefinidamente reteniendo permisos del semáforo de búsqueda
        // (una búsqueda podía colgar minutos). Ahora la cola tiene 2 s
        // máximo: si el WebView está ocupado, esta fuente devuelve null y
        // la búsqueda sigue por HTTP.
        return withTimeoutOrNull(timeoutMs + 2_000L) {
          webViewMutex.withLock {
            if (shouldSkipBackgroundWebView()) {
                return@withLock WebViewDynamicSnapshot(html = null)
            }
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main) {
                    val mainHandler = Handler(Looper.getMainLooper())
                    val snapshotResult = suspendCancellableCoroutine<WebViewDynamicSnapshot> { cont ->
                        var webView: WebView? = null
                        var settled = false
                        var rendererDead = false
                        var pendingEvalRunnable: Runnable? = null

                        fun finishWith(value: WebViewDynamicSnapshot) {
                            if (!settled) {
                                settled = true
                                pendingEvalRunnable?.let { mainHandler.removeCallbacks(it) }
                                pendingEvalRunnable = null
                                val wv = webView
                                webView = null
                                if (cont.isActive) cont.resume(value)
                                if (wv != null) {
                                    val dead = rendererDead
                                    mainHandler.post {
                                        runCatching {
                                            wv.webViewClient = WebViewClient()
                                            if (!dead) {
                                                wv.stopLoading()
                                                wv.loadUrl("about:blank")
                                                wv.clearHistory()
                                            }
                                            wv.removeAllViews()
                                            wv.destroy()
                                        }
                                    }
                                }
                            }
                        }

                        runCatching {
                            val wv = WebView(ctx).apply {
                                if (forceSoftwareWebView || isSoftwareWebViewRecommended()) {
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                }
                                layout(0, 0, 1, 1)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                    settings.safeBrowsingEnabled = false
                                }
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.loadsImagesAutomatically = false
                                settings.blockNetworkImage = true
                                settings.mediaPlaybackRequiresUserGesture = true
                                settings.setGeolocationEnabled(false)
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.setSupportMultipleWindows(false)
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.userAgentString = if (useDesktopMode) DESKTOP_UA else MOBILE_UA
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                runCatching {
                                    val cm = CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString().orEmpty()
                                        if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = false)) {
                                            return AdBlockerRules.emptyBlockedResponse()
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val target = request?.url?.toString().orEmpty()
                                        if (!target.startsWith("http", ignoreCase = true) ||
                                            AdBlockerRules.shouldBlockRequest(target, isNavigation = true)
                                        ) {
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        startedUrl: String?,
                                        favicon: android.graphics.Bitmap?
                                    ) {
                                        super.onPageStarted(view, startedUrl, favicon)
                                        if (!settled) {
                                            runCatching {
                                                view?.evaluateJavascript(
                                                    buildHeadlessSafeShimJs(disableWebGl = true),
                                                    null
                                                )
                                            }
                                            if (interactiveSeasons) {
                                                runCatching { view?.evaluateJavascript(NETWORK_CAPTURE_SHIM_JS, null) }
                                            }
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                        super.onPageFinished(view, finishedUrl)
                                        if (settled || webView == null) return
                                        if (ProtectionShieldManager.stateFlow.value.adBlockerEnabled) {
                                            runCatching { view?.evaluateJavascript(AdBlockerRules.buildCosmeticAdBlockJs(), null) }
                                        }
                                        if (!interactiveSeasons) {
                                            pendingEvalRunnable?.let { mainHandler.removeCallbacks(it) }
                                            val runnable = Runnable {
                                                val currentWv = webView
                                                if (settled || currentWv == null) return@Runnable
                                                runCatching {
                                                    currentWv.evaluateJavascript(
                                                        "(function(){return document.documentElement ? document.documentElement.outerHTML : '';})();"
                                                    ) { raw ->
                                                        runCatching { CookieManager.getInstance().flush() }
                                                        val decoded = decodeEvaluateJsString(raw)
                                                        finishWith(WebViewDynamicSnapshot(html = decoded.takeIf { it.isNotBlank() }))
                                                    }
                                                }.onFailure {
                                                    finishWith(WebViewDynamicSnapshot(html = null))
                                                }
                                            }
                                            pendingEvalRunnable = runnable
                                            mainHandler.postDelayed(runnable, 650L)
                                        } else {
                                            runCatching { view?.evaluateJavascript(NETWORK_CAPTURE_SHIM_JS, null) }
                                            pendingEvalRunnable?.let { mainHandler.removeCallbacks(it) }
                                            val startSeasonsRunnable = Runnable {
                                                val currentWv = webView
                                                if (settled || currentWv == null) return@Runnable
                                                runCatching {
                                                    currentWv.evaluateJavascript(SEASON_DRIVER_START_JS, null)
                                                }
                                                val pollRunnable = object : Runnable {
                                                    var polls = 0
                                                    override fun run() {
                                                        val activeWv = webView
                                                        if (settled || activeWv == null) return
                                                        polls++
                                                        runCatching {
                                                            activeWv.evaluateJavascript(
                                                                "(function(){if(window.__snSeasonsDone || $polls >= 16){return JSON.stringify({done:true,html:(document.documentElement?document.documentElement.outerHTML:''),snapshots:(window.__snSeasonSnapshots||[]),payloads:(window.__snCapturedPayloads||[])});}return 'WAIT';})();"
                                                            ) { raw ->
                                                                val decoded = decodeEvaluateJsString(raw)
                                                                if (decoded == "WAIT" && polls < 16 && !settled) {
                                                                    pendingEvalRunnable = this
                                                                    mainHandler.postDelayed(this, 260L)
                                                                } else {
                                                                    runCatching { CookieManager.getInstance().flush() }
                                                                    finishWith(parseDynamicSnapshotJson(decoded))
                                                                }
                                                            }
                                                        }.onFailure {
                                                            finishWith(WebViewDynamicSnapshot(html = null))
                                                        }
                                                    }
                                                }
                                                pendingEvalRunnable = pollRunnable
                                                mainHandler.postDelayed(pollRunnable, 350L)
                                            }
                                            pendingEvalRunnable = startSeasonsRunnable
                                            mainHandler.postDelayed(startSeasonsRunnable, 650L)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            finishWith(WebViewDynamicSnapshot(html = null))
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        handler?.cancel()
                                        finishWith(WebViewDynamicSnapshot(html = null))
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        rendererDead = true
                                        recordRendererCrash()
                                        finishWith(WebViewDynamicSnapshot(html = null))
                                        return true
                                    }
                                }
                            }
                            webView = wv
                            val headers = if (!referer.isNullOrBlank()) mapOf("Referer" to referer) else emptyMap()
                            wv.loadUrl(url, headers)
                        }.onFailure {
                            finishWith(WebViewDynamicSnapshot(html = null))
                        }

                        cont.invokeOnCancellation {
                            mainHandler.post { finishWith(WebViewDynamicSnapshot(html = null)) }
                        }
                    }
                    delay(50)
                    snapshotResult
                }
            } ?: WebViewDynamicSnapshot(html = null)
          }
        } ?: WebViewDynamicSnapshot(html = null)
    }

    private fun parseDynamicSnapshotJson(decoded: String): WebViewDynamicSnapshot {
        if (decoded.isBlank() || decoded == "WAIT") {
            return WebViewDynamicSnapshot(html = null)
        }
        return runCatching {
            val obj = JSONObject(decoded)
            val html = obj.optString("html").takeIf { it.isNotBlank() }
            val snapshots = mutableListOf<String>()
            val snapsArr = obj.optJSONArray("snapshots")
            if (snapsArr != null) {
                for (i in 0 until snapsArr.length()) {
                    val s = snapsArr.optString(i)
                    if (s.isNotBlank()) snapshots.add(s)
                }
            }
            val payloads = mutableListOf<String>()
            val payArr = obj.optJSONArray("payloads")
            if (payArr != null) {
                for (i in 0 until payArr.length()) {
                    val p = payArr.optString(i)
                    if (p.isNotBlank()) payloads.add(p)
                }
            }
            WebViewDynamicSnapshot(
                html = html,
                seasonDomSnapshots = snapshots,
                capturedPayloads = payloads
            )
        }.getOrElse {
            WebViewDynamicSnapshot(html = decoded.takeIf { it.contains("<") })
        }
    }

    private fun isHtmlChallengeEligible(url: String): Boolean {
        val lower = url.lowercase()
        return !lower.contains("/wp-json/") &&
            !lower.contains("/api/") &&
            !lower.contains("advancedsearch.php") &&
            !lower.contains("archive.org/metadata/") &&
            !lower.endsWith(".m3u") &&
            !lower.endsWith(".m3u8") &&
            !lower.endsWith(".mp4") &&
            !lower.endsWith(".json")
    }

    private fun isChallengeOrBlocked(code: Int, body: String): Boolean {
        if (code in setOf(403, 406, 429, 503, 520, 521, 522, 523, 524, 525, 526)) return true
        val lower = body.lowercase()
        val hasCatalog = hasCatalogOrPlayerMarkers(body, lower)
        return lower.contains("cf-browser-verification") ||
            lower.contains("<title>just a moment") ||
            lower.contains("just a moment...</title>") ||
            lower.contains("checking your browser") ||
            lower.contains("attention required! | cloudflare") ||
            lower.contains("ddos-guard") ||
            lower.contains("verify you are human") ||
            (!hasCatalog && body.length < 18_000 && lower.contains("enable javascript"))
    }

    private fun decodeEvaluateJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching {
            org.json.JSONTokener(raw).nextValue() as? String ?: raw.trim('"')
        }.getOrDefault("")
    }

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val RETRYABLE_HTTP_CODES = setOf(429, 502, 503, 504, 520, 521, 522, 523, 524, 525, 526)
        private const val WEBVIEW_TIMEOUT_MS = 5_000L
        private const val WEBVIEW_INTERACTIVE_TIMEOUT_MS = 8_000L
        private const val MAX_MEMORY_HTTP_CACHE_ENTRIES = 180
        private const val MAX_CACHED_BODY_CHARS = 900_000
        private const val MEMORY_CACHE_TTL_MS = 180_000L
        private const val MEMORY_CACHE_TTL_DATA_SAVER_MS = 300_000L

        private val HARD_DEAD_PROBE_CODES = setOf(404, 410, 451, 500, 502, 503, 504, 520, 521, 522, 523, 524, 525, 526)
        private val DEAD_EMBED_TEXT_MARKERS = listOf(
            "file was deleted",
            "file not found",
            "video not found",
            "has been removed",
            "no longer available",
            "este archivo fue eliminado",
            "video eliminado",
            "not found on this server"
        )

        private const val NETWORK_CAPTURE_SHIM_JS = """
            (function(){
                if (window.__snCaptureInstalled) return;
                window.__snCaptureInstalled = true;
                window.__snCapturedPayloads = window.__snCapturedPayloads || [];
                window.__snSeasonSnapshots = window.__snSeasonSnapshots || [];
                function pushPayload(url, text) {
                    try {
                        if (!text || text.length < 15 || text.length > 160000) return;
                        var u = (url || '').toLowerCase();
                        var t = text.toLowerCase();
                        var relevant = u.indexOf('episod') !== -1 || u.indexOf('season') !== -1 ||
                            u.indexOf('temporad') !== -1 || u.indexOf('cap') !== -1 ||
                            u.indexOf('ajax') !== -1 || u.indexOf('api') !== -1 ||
                            t.indexOf('episod') !== -1 || t.indexOf('season') !== -1 ||
                            t.indexOf('numerando') !== -1;
                        if (relevant && window.__snCapturedPayloads.length < 20) {
                            window.__snCapturedPayloads.push(text);
                        }
                    } catch (e) {}
                }
                if (window.fetch) {
                    var origFetch = window.fetch;
                    window.fetch = function() {
                        var argUrl = (arguments[0] && typeof arguments[0] === 'string') ? arguments[0] : ((arguments[0] && arguments[0].url) || '');
                        return origFetch.apply(this, arguments).then(function(resp) {
                            try {
                                resp.clone().text().then(function(txt) { pushPayload(argUrl, txt); });
                            } catch (e) {}
                            return resp;
                        });
                    };
                }
                if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                    var origOpen = XMLHttpRequest.prototype.open;
                    var origSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(m, u) {
                        this.__snUrl = u || '';
                        return origOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                        var self = this;
                        self.addEventListener('load', function() {
                            try {
                                if (typeof self.responseText === 'string') {
                                    pushPayload(self.__snUrl, self.responseText);
                                }
                            } catch (e) {}
                        });
                        return origSend.apply(this, arguments);
                    };
                }
            })();
        """

        private const val SEASON_DRIVER_START_JS = """
            (function(){
                if (window.__snSeasonDriverRunning) return;
                window.__snSeasonDriverRunning = true;
                window.__snSeasonsDone = false;
                window.__snSeasonSnapshots = window.__snSeasonSnapshots || [];
                function snapDom() {
                    try {
                        var selectors = ['#seasons', '.seasons', '.episodios', '.episodes', '.episodes-list', '.episode-list', '.se-c', '.lista-capitulos', '[class*="episode"]', '[class*="season"]', 'main'];
                        var parts = [];
                        for (var i = 0; i < selectors.length; i++) {
                            var nodes = document.querySelectorAll(selectors[i]);
                            for (var j = 0; j < nodes.length && parts.length < 6; j++) {
                                var h = nodes[j].outerHTML || '';
                                if (h.length > 40 && h.length < 180000) parts.push(h);
                            }
                            if (parts.length > 0) break;
                        }
                        var combined = parts.length > 0 ? parts.join('\n') : (document.body ? document.body.innerHTML : '');
                        if (combined && window.__snSeasonSnapshots.indexOf(combined) === -1 && window.__snSeasonSnapshots.length < 16) {
                            window.__snSeasonSnapshots.push(combined);
                        }
                    } catch (e) {}
                }
                try { window.scrollTo(0, Math.min(document.body ? document.body.scrollHeight : 1200, 1800)); } catch (e) {}
                snapDom();

                var tasks = [];
                try {
                    var selects = document.querySelectorAll('select#select-season, select[name*="season" i], select[id*="season" i], select[class*="season" i], select[data-season], select');
                    for (var s = 0; s < selects.length; s++) {
                        var sel = selects[s];
                        var hint = ((sel.id || '') + ' ' + (sel.name || '') + ' ' + (sel.className || '')).toLowerCase();
                        var opts = sel.options ? Array.prototype.slice.call(sel.options) : [];
                        var looksLikeSeason = hint.indexOf('season') !== -1 || hint.indexOf('temporad') !== -1 ||
                            opts.some(function(o){ return /temporada|season|\bt\d+/i.test(o.text || ''); });
                        if (looksLikeSeason && opts.length > 1) {
                            opts.slice(0, 10).forEach(function(opt, idx) {
                                tasks.push((function(selEl, optIdx){
                                    return function(){
                                        selEl.selectedIndex = optIdx;
                                        selEl.dispatchEvent(new Event('input', {bubbles: true}));
                                        selEl.dispatchEvent(new Event('change', {bubbles: true}));
                                    };
                                })(sel, idx));
                            });
                            break;
                        }
                    }
                } catch (e) {}

                try {
                    var tabs = document.querySelectorAll('[data-season]:not(select), [data-season-id], .se-q, .season-btn, .seasons-list li, .seasons li, [role="tab"], button, a');
                    var clickedSet = {};
                    for (var k = 0; k < tabs.length && tasks.length < 12; k++) {
                        var el = tabs[k];
                        var txt = (el.innerText || el.textContent || '').trim();
                        var hasAttr = el.hasAttribute('data-season') || el.hasAttribute('data-season-id') || el.classList.contains('se-q') || el.classList.contains('season-btn');
                        var matchesTxt = /^(?:temporada|temp\.?|season|t)\s*\d{1,2}$/i.test(txt) || /^s\d{1,2}$/i.test(txt);
                        if ((hasAttr || matchesTxt) && txt.length <= 36) {
                            var key = txt + '|' + (el.getAttribute('data-season') || el.getAttribute('data-season-id') || '');
                            if (!clickedSet[key]) {
                                clickedSet[key] = true;
                                tasks.push((function(btn){
                                    return function(){ try { btn.click(); } catch (err) {} };
                                })(el));
                            }
                        }
                    }
                } catch (e) {}

                var idx = 0;
                function runNext() {
                    snapDom();
                    if (idx >= tasks.length || idx >= 12) {
                        window.__snSeasonsDone = true;
                        return;
                    }
                    try { tasks[idx](); } catch (e) {}
                    idx++;
                    setTimeout(runNext, 250);
                }
                if (tasks.length === 0) {
                    setTimeout(function(){ snapDom(); window.__snSeasonsDone = true; }, 350);
                } else {
                    setTimeout(runNext, 180);
                }
            })();
        """

        private val sharedConnectionPool = ConnectionPool(24, 5, TimeUnit.MINUTES)
        private val webViewMutex = Mutex()
        private val rendererCrashLock = Any()
        private val rendererCrashTimestamps = ArrayDeque<Long>()

        @Volatile
        var backgroundWebViewCooldownUntilMs: Long = 0L

        @Volatile
        var forceSoftwareWebView: Boolean = false

        fun recordRendererCrash(nowMs: Long = System.currentTimeMillis()) {
            forceSoftwareWebView = true
            backgroundWebViewCooldownUntilMs = maxOf(backgroundWebViewCooldownUntilMs, nowMs + 60_000L)
            synchronized(rendererCrashLock) {
                while (rendererCrashTimestamps.isNotEmpty() && nowMs - rendererCrashTimestamps.first() > 90_000L) {
                    rendererCrashTimestamps.removeFirst()
                }
                rendererCrashTimestamps.addLast(nowMs)
            }
        }

        fun isWebViewCooldownActive(nowMs: Long = System.currentTimeMillis()): Boolean {
            return nowMs < backgroundWebViewCooldownUntilMs
        }

        fun hasRepeatedRendererCrashes(nowMs: Long = System.currentTimeMillis()): Boolean {
            synchronized(rendererCrashLock) {
                while (rendererCrashTimestamps.isNotEmpty() && nowMs - rendererCrashTimestamps.first() > 90_000L) {
                    rendererCrashTimestamps.removeFirst()
                }
                return rendererCrashTimestamps.size >= 2
            }
        }

        fun hasGpuRenderNode(): Boolean {
            return runCatching {
                java.io.File("/dev/dri/renderD128").exists() ||
                    java.io.File("/dev/kgsl-3d0").exists() ||
                    java.io.File("/dev/mali0").exists() ||
                    java.io.File("/dev/pvr_sync").exists()
            }.getOrDefault(false)
        }

        fun shouldSkipBackgroundWebView(nowMs: Long = System.currentTimeMillis()): Boolean {
            if (isWebViewCooldownActive(nowMs) || hasRepeatedRendererCrashes(nowMs)) return true
            return isSoftwareWebViewRecommended() && !hasGpuRenderNode()
        }

        fun resetRendererCrashGuardForTests() {
            forceSoftwareWebView = false
            backgroundWebViewCooldownUntilMs = 0L
            synchronized(rendererCrashLock) {
                rendererCrashTimestamps.clear()
            }
        }

        fun buildHeadlessSafeShimJs(disableWebGl: Boolean): String = """
            (function(){
              try {
                if (navigator && typeof navigator.requestMediaKeySystemAccess === 'function' && !navigator.__snEmeStubbed) {
                  navigator.__snEmeStubbed = true;
                  navigator.requestMediaKeySystemAccess = function() {
                    return Promise.reject(new DOMException('Unsupported keySystem', 'NotSupportedError'));
                  };
                }
              } catch(e) {}
              if (${if (disableWebGl) "true" else "false"}) {
                try {
                  if (window.HTMLCanvasElement && HTMLCanvasElement.prototype && !HTMLCanvasElement.prototype.__snWebGlGuarded) {
                    HTMLCanvasElement.prototype.__snWebGlGuarded = true;
                    var origGetContext = HTMLCanvasElement.prototype.getContext;
                    HTMLCanvasElement.prototype.getContext = function(type) {
                      var t = (type || '').toLowerCase();
                      if (t.indexOf('webgl') !== -1 || t === 'experimental-webgl' || t === 'webgpu') {
                        return null;
                      }
                      return origGetContext.apply(this, arguments);
                    };
                  }
                } catch(e) {}
              }
            })();
        """.trimIndent()

        private val TITLE_CHALLENGE_REGEX = Regex(
            """(?is)<title>[^<]*(?:just a moment|attention required|captcha|robot|security check|verificaci[oó]n|access denied)[^<]*</title>"""
        )
        private val RECAPTCHA_V3_PASSIVE_REGEX = Regex(
            """(?is)recaptcha/(?:api|enterprise)\.js\?[^"'<>]*\brender=|grecaptcha\.execute\s*\("""
        )

        private fun hasCatalogOrPlayerMarkers(body: String, lower: String = body.lowercase()): Boolean {
            return body.length > 45_000 ||
                lower.contains("movie-card") ||
                lower.contains("/pelicula/") ||
                lower.contains("/peliculas/") ||
                lower.contains("/serie/") ||
                lower.contains("/series/") ||
                lower.contains("episodio") ||
                lower.contains("temporada") ||
                lower.contains("capitulo") ||
                lower.contains("tpost") ||
                lower.contains("jwplayer") ||
                lower.contains("plyr") ||
                lower.contains("<iframe") ||
                lower.contains("<video") ||
                lower.contains("data-player") ||
                lower.contains("data-link") ||
                lower.contains("data-embed") ||
                lower.contains("data-season") ||
                lower.contains("__next_data__") ||
                lower.contains("wp-content/") ||
                lower.contains("og:title")
        }

        private fun extractOriginFromUrl(url: String): String {
            return runCatching {
                val uri = URI(url.trim())
                if (uri.scheme != null && uri.host != null) {
                    val portPart = if (uri.port != -1) ":${uri.port}" else ""
                    "${uri.scheme}://${uri.host}$portPart"
                } else ""
            }.getOrDefault("")
        }

        fun detectInteractiveChallenge(code: Int, body: String): Pair<Boolean, Boolean> {
            if (body.isBlank()) {
                val blockedByCode = code == 403 || code == 503
                return blockedByCode to false
            }
            val lower = body.lowercase()
            val hasCatalogMarkers = hasCatalogOrPlayerMarkers(body, lower)
            val isBlockedStatus = code in setOf(401, 403, 429, 503)

            val hasExplicitRecaptchaPrompt = lower.contains("solve the captcha") ||
                lower.contains("complete the captcha") ||
                lower.contains("recaptcha challenge") ||
                lower.contains("unusual traffic from your computer")
            val hasRecaptchaWidget = lower.contains("g-recaptcha") ||
                lower.contains("grecaptcha.render") ||
                lower.contains("recaptcha/api.js") ||
                lower.contains("recaptcha/enterprise.js")
            val isPassiveV3Only = RECAPTCHA_V3_PASSIVE_REGEX.containsMatchIn(lower) &&
                !lower.contains("class=\"g-recaptcha\"") &&
                !lower.contains("class='g-recaptcha'") &&
                !lower.contains("grecaptcha.render") &&
                !hasExplicitRecaptchaPrompt

            val hasCfOrBotChallenge = lower.contains("cf-browser-verification") ||
                lower.contains("cf-turnstile") ||
                lower.contains("challenges.cloudflare.com/turnstile") ||
                lower.contains("<title>just a moment") ||
                lower.contains("just a moment...</title>") ||
                lower.contains("checking your browser") ||
                lower.contains("attention required! | cloudflare") ||
                lower.contains("ddos-guard") ||
                lower.contains("verify you are human") ||
                lower.contains("hcaptcha.com/1/api.js") ||
                lower.contains("challenge-platform")

            val hasChallengeTitle = TITLE_CHALLENGE_REGEX.containsMatchIn(lower)
            val anchorCount = lower.split("<a ").size - 1

            if (isBlockedStatus) {
                if (hasRecaptchaWidget || hasExplicitRecaptchaPrompt) return true to true
                if (hasCfOrBotChallenge || hasChallengeTitle) return true to false
            }

            if (hasExplicitRecaptchaPrompt && (!hasCatalogMarkers || hasChallengeTitle || body.length < 22_000)) {
                return true to true
            }

            if (hasCfOrBotChallenge && (!hasCatalogMarkers || hasChallengeTitle)) {
                val recaptchaPresent = (hasRecaptchaWidget && !isPassiveV3Only) || hasExplicitRecaptchaPrompt
                return true to recaptchaPresent
            }

            // Passive reCAPTCHA v3 or secondary form/comment reCAPTCHA widgets on HTTP 200 content pages
            // must NEVER block catalog/detail extraction.
            if (hasRecaptchaWidget && !isPassiveV3Only) {
                val looksLikeInterstitialWall = hasChallengeTitle ||
                    (!hasCatalogMarkers && anchorCount < 6 && body.length < 22_000)
                if (looksLikeInterstitialWall) {
                    return true to true
                }
                ProtectionShieldManager.recordCaptchaAvoided()
            } else if (hasRecaptchaWidget && isPassiveV3Only) {
                ProtectionShieldManager.recordCaptchaAvoided()
            }
            return false to false
        }

        internal fun extractHtmlOrJsRedirect(html: String, baseUrl: String): String? {
            val patterns = listOf(
                Regex("""(?is)<meta[^>]+http-equiv=["']refresh["'][^>]+content=["'][^"']*url=([^"'>\s]+)["']"""),
                Regex("""(?is)window\.location(?:\.href)?\.replace\(\s*['"]([^'"]+)['"]\s*\)"""),
                Regex("""(?is)window\.location(?:\.href)?\s*=\s*['"]([^'"]+)['"]"""),
                Regex("""(?is)location\.href\s*=\s*['"]([^'"]+)['"]""")
            )
            patterns.forEach { rx ->
                val raw = rx.find(html)?.groupValues?.getOrNull(1)?.trim()
                if (!raw.isNullOrBlank() && !raw.startsWith("javascript:", true)) {
                    val resolved = runCatching { URI(baseUrl).resolve(raw).toString() }.getOrDefault(raw)
                    if (resolved.startsWith("http", true) && !resolved.contains("vertexaisearch.cloud.google.com", true)) {
                        return resolved
                    }
                }
            }
            return null
        }

        internal fun isBinaryMediaContentType(contentTypeLower: String, url: String): Boolean {
            if (contentTypeLower.startsWith("video/") ||
                contentTypeLower.startsWith("audio/") ||
                contentTypeLower.contains("application/octet-stream")
            ) {
                return true
            }
            val path = url.lowercase().substringBefore('?').substringBefore('#')
            return path.endsWith(".mp4") ||
                path.endsWith(".mkv") ||
                path.endsWith(".webm") ||
                path.endsWith(".mov") ||
                path.endsWith(".avi") ||
                path.endsWith(".ts")
        }

        private val streamingConnectionPool = ConnectionPool(20, 5, TimeUnit.MINUTES)
        private val streamingDispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }

        @Volatile
        private var sharedStreamingH2Client: OkHttpClient? = null

        @Volatile
        private var sharedStreamingH1Client: OkHttpClient? = null

        fun evictStreamingConnections() {
            runCatching { streamingConnectionPool.evictAll() }
            runCatching { sharedConnectionPool.evictAll() }
        }

        private val STORAGE_CDN_HOST_MARKERS = listOf(
            "amazonaws.com",
            "r2.cloudflarestorage.com",
            "storage.googleapis.com",
            "backblazeb2.com",
            "digitaloceanspaces.com"
        )

        private val streamingHeaderSanitizer = Interceptor { chain ->
            val req = chain.request()
            val host = req.url.host.lowercase()
            val isObjectStorage = STORAGE_CDN_HOST_MARKERS.any { host == it || host.endsWith(".$it") }
            val cleanReq = if (isObjectStorage) {
                req.newBuilder()
                    .removeHeader("Origin")
                    .removeHeader("Cookie")
                    .build()
            } else {
                req
            }
            chain.proceed(cleanReq)
        }

        @Volatile
        private var tlsHardeningChecked: Boolean = false

        @Volatile
        var isConscryptActive: Boolean = false
            private set

        private val cachedTlsBundle: Pair<javax.net.ssl.SSLSocketFactory, javax.net.ssl.X509TrustManager>? by lazy {
            runCatching {
                val tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                    javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
                )
                tmf.init(null as java.security.KeyStore?)
                val trustManager = tmf.trustManagers
                    .filterIsInstance<javax.net.ssl.X509TrustManager>()
                    .firstOrNull() ?: return@runCatching null
                val sslContext = javax.net.ssl.SSLContext.getInstance("TLS")
                sslContext.init(null, arrayOf<javax.net.ssl.TrustManager>(trustManager), null)
                val delegate = sslContext.socketFactory
                val wrappedFactory = object : javax.net.ssl.SSLSocketFactory() {
                    private fun configure(socket: java.net.Socket): java.net.Socket {
                        if (socket is javax.net.ssl.SSLSocket) {
                            runCatching {
                                val supported = socket.supportedProtocols.toSet()
                                val preferred = buildList {
                                    if ("TLSv1.3" in supported) add("TLSv1.3")
                                    if ("TLSv1.2" in supported) add("TLSv1.2")
                                }
                                if (preferred.isNotEmpty()) {
                                    socket.enabledProtocols = preferred.toTypedArray()
                                }
                            }
                        }
                        return socket
                    }

                    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
                    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
                    override fun createSocket(s: java.net.Socket?, host: String?, port: Int, autoClose: Boolean): java.net.Socket =
                        configure(delegate.createSocket(s, host, port, autoClose))
                    override fun createSocket(host: String?, port: Int): java.net.Socket =
                        configure(delegate.createSocket(host, port))
                    override fun createSocket(host: String?, port: Int, localHost: java.net.InetAddress?, localPort: Int): java.net.Socket =
                        configure(delegate.createSocket(host, port, localHost, localPort))
                    override fun createSocket(host: java.net.InetAddress?, port: Int): java.net.Socket =
                        configure(delegate.createSocket(host, port))
                    override fun createSocket(address: java.net.InetAddress?, port: Int, localAddress: java.net.InetAddress?, localPort: Int): java.net.Socket =
                        configure(delegate.createSocket(address, port, localAddress, localPort))
                }
                wrappedFactory to trustManager
            }.getOrNull()
        }

        fun applyHardenedTls(builder: OkHttpClient.Builder) {
            cachedTlsBundle?.let { (factory, trustManager) ->
                runCatching { builder.sslSocketFactory(factory, trustManager) }
            }
        }

        fun installConscryptTlsIfAvailable() {
            if (tlsHardeningChecked) return
            synchronized(this) {
                if (tlsHardeningChecked) return
                tlsHardeningChecked = true
                // Use safe per-client TLS 1.3/1.2 socket configuration instead of mutating global
                // java.security.Security provider #1 (which breaks Firebase/Play Services/Android 10+ OpenSSL).
                isConscryptActive = cachedTlsBundle != null
            }
        }

        suspend fun testRelayConnection(relayBaseUrl: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
            val probeTarget = AppNetworkOptimizer.buildRelayTargetUrl(relayBaseUrl, "https://1.1.1.1/cdn-cgi/trace")
                ?: return@withContext false to "URL de Relay inválida (usa http:// o https://)"
            installConscryptTlsIfAvailable()
            val probeClient = OkHttpClient.Builder()
                .apply { applyHardenedTls(this) }
                .dns(ResilientDns)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            val t0 = System.nanoTime()
            runCatching {
                val req = Request.Builder()
                    .url(probeTarget)
                    .header("User-Agent", DESKTOP_UA)
                    .build()
                probeClient.newCall(req).execute().use { resp ->
                    val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    if (resp.isSuccessful) {
                        true to "Relay activo · HTTP ${resp.code} (${ms} ms)"
                    } else {
                        false to "Relay respondió HTTP ${resp.code} (${ms} ms)"
                    }
                }
            }.getOrElse { err ->
                false to "Sin respuesta del Relay: ${err.message?.take(60) ?: "timeout"}"
            }
        }

        fun getOrCreateSharedStreamingClient(useHttp1Only: Boolean = false): OkHttpClient {
            val existing = if (useHttp1Only) sharedStreamingH1Client else sharedStreamingH2Client
            if (existing != null) return existing
            return synchronized(this) {
                val cached = if (useHttp1Only) sharedStreamingH1Client else sharedStreamingH2Client
                cached ?: createStreamingOkHttpClient(useHttp1Only = useHttp1Only).also { built ->
                    if (useHttp1Only) sharedStreamingH1Client = built else sharedStreamingH2Client = built
                }
            }
        }

        fun createStreamingOkHttpClient(
            maxIdleConnections: Int = 6,
            useHttp1Only: Boolean = false
        ): OkHttpClient {
            installConscryptTlsIfAvailable()
            return OkHttpClient.Builder()
                .apply { applyHardenedTls(this) }
                .dns(ResilientDns)
                .cookieJar(SessionCookieJar())
                .dispatcher(streamingDispatcher)
                .connectionPool(streamingConnectionPool)
                .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
                .protocols(
                    if (useHttp1Only) {
                        listOf(Protocol.HTTP_1_1)
                    } else {
                        listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)
                    }
                )
                // Arranque rápido: un host muerto se abandona en ~5s, no en 28s.
                // callTimeout 30s es solo red de seguridad (no corta segmentos
                // legítimos grandes); los reintentos los maneja ExoPlayer.
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .pingInterval(10, TimeUnit.SECONDS)
                .addNetworkInterceptor(streamingHeaderSanitizer)
                .retryOnConnectionFailure(false)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        fun isNetworkConnected(context: Context): Boolean {
            return runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return@runCatching true
                val active = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            }.getOrDefault(true)
        }

        fun observeNetworkAvailability(context: Context): Flow<Boolean> = callbackFlow {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm == null) {
                trySend(true)
                close()
                return@callbackFlow
            }
            trySend(isNetworkConnected(context))
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    trySend(true)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    trySend(hasInternet)
                }

                override fun onLost(network: Network) {
                    trySend(isNetworkConnected(context))
                }
            }
            val registered = runCatching {
                cm.registerDefaultNetworkCallback(callback)
                true
            }.getOrDefault(false)

            awaitClose {
                if (registered) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }.distinctUntilChanged()

        private fun hasEmulatorDevicePipes(): Boolean {
            return runCatching {
                java.io.File("/dev/qemu_pipe").exists() ||
                    java.io.File("/dev/goldfish_pipe").exists() ||
                    java.io.File("/dev/socket/qemud").exists()
            }.getOrDefault(false)
        }

        fun isSoftwareWebViewRecommended(): Boolean {
            val fingerprint = Build.FINGERPRINT.lowercase()
            val hardware = Build.HARDWARE.lowercase()
            val model = Build.MODEL.lowercase()
            val product = Build.PRODUCT.lowercase()
            val brand = Build.BRAND.lowercase()
            val device = Build.DEVICE.lowercase()
            val board = Build.BOARD.lowercase()
            val isEmulator = fingerprint.contains("generic") ||
                fingerprint.contains("emulator") ||
                (fingerprint.contains("test-keys") && (hardware.contains("ranchu") || hardware.contains("goldfish") || hardware.contains("vsoc"))) ||
                hardware.contains("ranchu") ||
                hardware.contains("goldfish") ||
                hardware.contains("cuttlefish") ||
                hardware.contains("cutf") ||
                hardware.contains("vsoc") ||
                hardware.contains("virtio") ||
                hardware.contains("qemu") ||
                hardware.contains("vbox") ||
                board.contains("goldfish") ||
                board.contains("cuttlefish") ||
                board.contains("vsoc") ||
                model.contains("emulator") ||
                model.contains("android sdk built for") ||
                model.contains("sdk_gphone") ||
                model.contains("cuttlefish") ||
                model.contains("vsoc") ||
                product.contains("sdk_gphone") ||
                product.contains("emulator") ||
                product.contains("vsoc") ||
                product.startsWith("cf_") ||
                product.startsWith("aosp_cf") ||
                device.contains("vsoc") ||
                device.contains("emulator") ||
                device.contains("emu64") ||
                (brand.startsWith("generic") && device.startsWith("generic")) ||
                hasEmulatorDevicePipes()
            return isEmulator
        }
    }
}

/**
 * Resilient DNS resolver combining system DNS with DNS-over-HTTPS fallback (Cloudflare 1.1.1.1 / Google 8.8.8.8)
 * when ISP/emulator DNS fails with UnknownHostException while the device is online.
 */
object ResilientDns : Dns {
    private data class CachedEntry(val addresses: List<InetAddress>, val expiresAtMs: Long)
    internal data class DohQueryResult(val addresses: List<InetAddress>, val isNxDomain: Boolean = false)

    private const val NEGATIVE_DNS_TTL_MS = 45_000L

    private val systemDnsCache = ConcurrentHashMap<String, CachedEntry>()
    private val dohCache = ConcurrentHashMap<String, CachedEntry>()
    private val negativeDnsCache = ConcurrentHashMap<String, Long>()
    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1_600, TimeUnit.MILLISECONDS)
            .readTimeout(1_600, TimeUnit.MILLISECONDS)
            .callTimeout(2_000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun clearCache() {
        systemDnsCache.clear()
        dohCache.clear()
        negativeDnsCache.clear()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim()
        if (cleanHost.isEmpty()) throw UnknownHostException("Empty host")
        if (isIpLiteral(cleanHost)) {
            return listOf(InetAddress.getByName(cleanHost))
        }

        val now = System.currentTimeMillis()
        systemDnsCache[cleanHost]?.let { cached ->
            if (cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
        }
        negativeDnsCache[cleanHost]?.let { negativeUntil ->
            if (negativeUntil > now) {
                throw UnknownHostException("Cached unreachable host: $cleanHost")
            } else {
                negativeDnsCache.remove(cleanHost)
            }
        }

        return try {
            val rawSystem = preferIpv4First(Dns.SYSTEM.lookup(cleanHost))
            // Bypass ISP DNS sinkholes (0.0.0.0, 127.x.x.x, ::1) for external streaming domains
            val validSystem = rawSystem.filterNot { isSinkholeOrLoopback(it) }
            if (validSystem.isEmpty()) {
                val dohResolved = lookupDohWithCache(cleanHost, now)
                if (dohResolved.isNotEmpty()) {
                    return dohResolved
                }
                if (rawSystem.isNotEmpty()) return rawSystem
                negativeDnsCache[cleanHost] = now + NEGATIVE_DNS_TTL_MS
                throw UnknownHostException("Sinkholed DNS for $cleanHost")
            }
            val enriched = if (validSystem.none { it is Inet4Address }) {
                val dohIpv4 = resolveViaDoh(cleanHost).filterIsInstance<Inet4Address>().filterNot { isSinkholeOrLoopback(it) }
                preferIpv4First((dohIpv4 + validSystem).distinct())
            } else {
                validSystem
            }
            if (enriched.isNotEmpty()) {
                negativeDnsCache.remove(cleanHost)
                systemDnsCache[cleanHost] = CachedEntry(enriched, now + TimeUnit.SECONDS.toMillis(180))
            }
            enriched
        } catch (systemError: UnknownHostException) {
            val resolved = lookupDohWithCache(cleanHost, now)
            if (resolved.isNotEmpty()) {
                negativeDnsCache.remove(cleanHost)
                resolved
            } else {
                negativeDnsCache[cleanHost] = System.currentTimeMillis() + NEGATIVE_DNS_TTL_MS
                throw systemError
            }
        }
    }

    private fun lookupDohWithCache(cleanHost: String, now: Long): List<InetAddress> {
        dohCache[cleanHost]?.let { cached ->
            if (cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
        }
        val resolved = preferIpv4First(resolveViaDoh(cleanHost).filterNot { isSinkholeOrLoopback(it) })
        if (resolved.isNotEmpty()) {
            dohCache[cleanHost] = CachedEntry(resolved, now + TimeUnit.MINUTES.toMillis(8))
        }
        return resolved
    }

    private fun isSinkholeOrLoopback(addr: InetAddress): Boolean {
        return addr.isAnyLocalAddress || addr.isLoopbackAddress
    }

    private val dohRaceExecutor by lazy {
        Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "StreamNext-DoH").apply { isDaemon = true }
        }
    }

    private fun querySingleDohEndpoint(url: String): DohQueryResult = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .build()
        dohClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use DohQueryResult(emptyList(), isNxDomain = false)
            val body = resp.body?.string().orEmpty()
            parseDohResponse(body)
        }
    }.getOrDefault(DohQueryResult(emptyList(), isNxDomain = false))

    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        val encoded = runCatching { URLEncoder.encode(hostname, "UTF-8") }.getOrDefault(hostname)
        // Race Cloudflare 1.1.1.1 & Google 8.8.8.8 in parallel so first resolver wins within ~100-400ms
        val primaryEndpoints = listOf(
            "https://1.1.1.1/dns-query?name=$encoded&type=A",
            "https://8.8.8.8/resolve?name=$encoded&type=A"
        )
        val completionService = ExecutorCompletionService<DohQueryResult>(dohRaceExecutor)
        val futures = primaryEndpoints.map { endpoint ->
            completionService.submit { querySingleDohEndpoint(endpoint) }
        }
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1_700L)
        var sawExplicitNxDomain = false
        for (i in primaryEndpoints.indices) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime()).coerceAtLeast(1L)
            val completed = runCatching { completionService.poll(remainingMs, TimeUnit.MILLISECONDS) }.getOrNull() ?: break
            val res = runCatching { completed.get() }.getOrDefault(DohQueryResult(emptyList()))
            if (res.addresses.isNotEmpty()) {
                futures.forEach { it.cancel(true) }
                return res.addresses
            }
            if (res.isNxDomain) {
                sawExplicitNxDomain = true
            }
        }
        futures.forEach { it.cancel(true) }
        if (sawExplicitNxDomain) {
            return emptyList()
        }
        // Quad9 secondary fallback only when both primary DoH resolvers failed at transport level
        return querySingleDohEndpoint("https://dns.quad9.net:5053/dns-query?name=$encoded&type=A").addresses
    }

    internal fun parseDohResponse(jsonBody: String): DohQueryResult {
        if (jsonBody.isBlank()) return DohQueryResult(emptyList(), isNxDomain = false)
        val obj = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return DohQueryResult(emptyList())
        val status = obj.optInt("Status", 0)
        val answers = obj.optJSONArray("Answer") ?: return DohQueryResult(emptyList(), isNxDomain = status == 3)
        val out = mutableListOf<InetAddress>()
        for (i in 0 until answers.length()) {
            val item = answers.optJSONObject(i) ?: continue
            val type = item.optInt("type", -1)
            val data = item.optString("data").trim()
            if ((type == 1 || type == 28) && isIpLiteral(data)) {
                runCatching { InetAddress.getByName(data) }.getOrNull()?.let { out.add(it) }
            }
        }
        return DohQueryResult(
            addresses = preferIpv4First(out),
            isNxDomain = status == 3 && out.isEmpty()
        )
    }

    internal fun parseDohAddresses(jsonBody: String): List<InetAddress> = parseDohResponse(jsonBody).addresses

    internal fun preferIpv4First(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.size <= 1) return addresses
        val ipv4 = addresses.filterIsInstance<Inet4Address>()
        val other = addresses.filterNot { it is Inet4Address }
        return ipv4 + other
    }

    private val IPV4_LITERAL_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    private fun isIpLiteral(host: String): Boolean {
        return IPV4_LITERAL_REGEX.matches(host) || (host.contains(':') && !host.contains('/'))
    }
}
