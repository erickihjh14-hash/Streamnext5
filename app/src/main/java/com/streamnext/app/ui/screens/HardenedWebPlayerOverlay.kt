package com.streamnext.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.streamnext.app.core.AdBlockCategory
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.SessionCookieJar
import com.streamnext.app.data.extractor.VideoHostMirrorResolver
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent

enum class PlayerPlaybackMode {
    NATIVE_HD,
    HARDENED_WEB
}

/**
 * Reproductor Web Blindado integrado dentro de NativePlayerScreen.
 *
 * Respaldo interactivo sin anuncios ni popups cuando un servidor usa DRM/MSE/Blob
 * o bloquea la extracción directa para ExoPlayer. Sigue interceptando pasivamente
 * flujos `.m3u8`/`.mp4` reales para ofrecer un botón "Pasar a Nativo HD" en 1 toque.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HardenedWebPlayerOverlay(
    title: String,
    subtitle: String,
    targetUrl: String,
    refererUrl: String,
    useDesktopMode: Boolean,
    streams: List<ExtractedStream>,
    selectedStreamIndex: Int,
    onSelectStream: (Int) -> Unit,
    upgradeableDirectStream: ExtractedStream?,
    shieldBlockedCount: Int,
    isDomainBypassed: Boolean = false,
    onToggleDomainBypass: (() -> Unit)? = null,
    onOpenEngineSelector: (() -> Unit)? = null,
    onOpenExternalPlayer: (() -> Unit)? = null,
    onCapturedDirectStream: (url: String, headers: Map<String, String>) -> Unit,
    onUpgradeToNativeHd: (ExtractedStream) -> Unit,
    onSwitchToNativeMode: () -> Unit,
    onMinimize: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var loadProgress by remember(targetUrl) { mutableIntStateOf(15) }
    var hudExpanded by remember { mutableStateOf(true) }
    var showServerChips by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    val sanitizedTarget = remember(targetUrl) { MediaUrlSanitizer.sanitizeMediaUrl(targetUrl) }
    val effectiveUa = remember(useDesktopMode) {
        if (useDesktopMode) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.loadUrl("about:blank")
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("hardened_web_player_surface")
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val container = FrameLayout(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                }
                val fullscreenContainer = FrameLayout(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    visibility = View.GONE
                    setBackgroundColor(android.graphics.Color.BLACK)
                }

                var customView: View? = null
                var customViewCallback: WebChromeClient.CustomViewCallback? = null

                val wv = WebView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        javaScriptCanOpenWindowsAutomatically = false
                        setSupportMultipleWindows(false)
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        userAgentString = effectiveUa
                    }

                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                    }

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onStreamDetected(rawUrl: String?, mime: String?) {
                                val candidate = rawUrl?.trim().orEmpty()
                                if (candidate.isBlank()) return
                                val clean = MediaUrlSanitizer.sanitizeMediaUrl(candidate)
                                val mimeLower = mime.orEmpty().lowercase()
                                val looksPlayable = VideoStreamExtractor.isDirectVideoUrl(clean) ||
                                    mimeLower.contains("mpegurl") ||
                                    mimeLower.startsWith("video/")
                                if (looksPlayable &&
                                    MediaUrlSanitizer.isValidPlayableUri(clean) &&
                                    !AdBlockerRules.isBlockedUrl(clean) &&
                                    !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(clean)
                                ) {
                                    val headers = buildMap {
                                        put("User-Agent", effectiveUa)
                                        val ref = sanitizedTarget.ifBlank { refererUrl }
                                        if (ref.startsWith("http", true)) {
                                            put("Referer", ref)
                                            val orig = MediaUrlSanitizer.extractOriginSafely(ref)
                                            if (orig.isNotBlank()) put("Origin", orig)
                                        }
                                    }
                                    post {
                                        onCapturedDirectStream(clean, headers)
                                    }
                                }
                            }
                        },
                        "StreamNextWebBridge"
                    )

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) return
                            customView?.let { fullscreenContainer.removeView(it) }
                            customView = view
                            customViewCallback = callback
                            fullscreenContainer.addView(
                                view,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                            fullscreenContainer.visibility = View.VISIBLE
                        }

                        override fun onHideCustomView() {
                            customView?.let { fullscreenContainer.removeView(it) }
                            customView = null
                            customViewCallback?.onCustomViewHidden()
                            customViewCallback = null
                            fullscreenContainer.visibility = View.GONE
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (reqUrl.isBlank()) return null

                            // Block ads/popups/trackers aggressively unless domain bypass ("Modo Seguro 1x") is active
                            if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = false, pageUrl = sanitizedTarget)) {
                                return AdBlockerRules.emptyBlockedResponse()
                            }

                            // Passively capture real HLS/MP4/DASH streams for 1-tap upgrade to Native HD
                            val clean = MediaUrlSanitizer.sanitizeMediaUrl(reqUrl)
                            if (VideoStreamExtractor.isDirectVideoUrl(clean) &&
                                !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(clean)
                            ) {
                                val headers = buildMap {
                                    request?.requestHeaders?.forEach { (k, v) ->
                                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                                    }
                                    if (!containsKey("User-Agent")) put("User-Agent", effectiveUa)
                                    if (!containsKey("Referer") && sanitizedTarget.startsWith("http", true)) {
                                        put("Referer", sanitizedTarget)
                                    }
                                }
                                view?.post {
                                    onCapturedDirectStream(clean, headers)
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val dest = request?.url?.toString().orEmpty()
                            if (dest.isBlank()) return true
                            if (!dest.startsWith("http://", true) && !dest.startsWith("https://", true)) {
                                return true // block intent://, market://, tel:, etc.
                            }
                            if (AdBlockerRules.shouldBlockRequest(dest, isNavigation = true, pageUrl = sanitizedTarget)) {
                                return true
                            }
                            // Allow same host, video embeds, player paths, CDN hops, or when domain bypass is active
                            if (ProtectionShieldManager.isDomainTemporarilyBypassed(sanitizedTarget)) {
                                return false
                            }
                            val targetHost = MediaUrlSanitizer.extractHostSafely(sanitizedTarget).removePrefix("www.")
                            val destHost = MediaUrlSanitizer.extractHostSafely(dest).removePrefix("www.")
                            val isMainFrame = request?.isForMainFrame == true
                            val looksLikePlayerChain = com.streamnext.app.data.extractor.UniversalImdbStreamProvider.isUniversalEmbedHost(dest) ||
                                VideoHostMirrorResolver.isKnownVideoEmbedHost(dest) ||
                                VideoStreamExtractor.isDirectVideoUrl(dest) ||
                                dest.contains("/embed", true) ||
                                dest.contains("/player", true) ||
                                dest.contains("/e/", true) ||
                                dest.contains("/v/", true) ||
                                dest.contains("/play", true) ||
                                dest.contains("stream", true) ||
                                dest.contains("video", true) ||
                                dest.contains("cloudflare", true) ||
                                dest.contains("challenges.", true)
                            if (isMainFrame && targetHost.isNotBlank() && destHost.isNotBlank() &&
                                destHost != targetHost &&
                                !destHost.endsWith(".$targetHost") &&
                                !looksLikePlayerChain
                            ) {
                                if (ProtectionShieldManager.stateFlow.value.adBlockerEnabled) {
                                    ProtectionShieldManager.recordBlocked(AdBlockCategory.POPUP_OR_REDIRECT)
                                }
                                return true
                            }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            loadProgress = 20
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            loadProgress = 100
                            runCatching {
                                CookieManager.getInstance().flush()
                                if (!url.isNullOrBlank()) {
                                    SessionCookieJar.importCookiesFromWebView(url)
                                }
                            }
                            if (!ProtectionShieldManager.isDomainTemporarilyBypassed(sanitizedTarget) &&
                                ProtectionShieldManager.stateFlow.value.adBlockerEnabled
                            ) {
                                view?.evaluateJavascript(AdBlockerRules.buildCosmeticAdBlockJs(), null)
                            }
                            view?.evaluateJavascript(PASSIVE_STREAM_BRIDGE_JS, null)
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            handler?.cancel()
                        }
                    }

                    val initialHeaders = buildMap {
                        if (refererUrl.startsWith("http", true)) {
                            put("Referer", refererUrl)
                        }
                    }
                    if (MediaUrlSanitizer.isValidPlayableUri(sanitizedTarget)) {
                        loadUrl(sanitizedTarget, initialHeaders)
                    }
                }

                webViewRef = wv
                container.addView(wv)
                container.addView(fullscreenContainer)
                container
            },
            update = { _ ->
                val wv = webViewRef ?: return@AndroidView
                val tagKey = "$sanitizedTarget|$reloadNonce"
                if (wv.tag != tagKey && MediaUrlSanitizer.isValidPlayableUri(sanitizedTarget)) {
                    wv.tag = tagKey
                    val headers = buildMap {
                        if (refererUrl.startsWith("http", true)) put("Referer", refererUrl)
                    }
                    wv.loadUrl(sanitizedTarget, headers)
                }
            }
        )

        // Subtle 2dp progress indicator during page/embed load
        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.TopCenter)
            )
        }

        // Collapsible floating HUD bar at the top
        if (hudExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0xD805070B))
                    .displayCutoutPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onMinimize != null) {
                        IconButton(
                            onClick = onMinimize,
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocusRing(shape = CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Minimizar reproductor",
                                tint = Color.White
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f))
                            ) {
                                Text(
                                    text = "Web Blindado",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = EmeraldAccent.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = "Escudo AdBlocker activo",
                                        tint = EmeraldAccent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = if (shieldBlockedCount > 0) "$shieldBlockedCount bloq." else "Sin anuncios",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldAccent
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = { hudExpanded = false },
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocusRing(shape = CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ExpandLess,
                            contentDescription = "Ocultar barra superior",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("hardened_web_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar reproductor",
                            tint = Color.White
                        )
                    }
                }

                // Compact responsive action row so controls never clip on narrow screens
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    upgradeableDirectStream?.let { detected ->
                        Button(
                            onClick = { onUpgradeToNativeHd(detected) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldAccent,
                                contentColor = Color(0xFF04140D)
                            ),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = RoundedCornerShape(50))
                                .testTag("player_upgrade_to_native_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Pasar a Nativo HD",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    FilterChip(
                        selected = false,
                        onClick = onSwitchToNativeMode,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.PlayCircle,
                                contentDescription = "Volver a reproductor Nativo HD",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text("Modo Nativo") },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0xAA161B26),
                            labelColor = Color.White,
                            iconColor = Color.White
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                            .testTag("hardened_web_switch_native_button")
                    )

                    if (streams.size > 1) {
                        FilterChip(
                            selected = showServerChips,
                            onClick = { showServerChips = !showServerChips },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.HighQuality,
                                    contentDescription = "Cambiar servidor",
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text("Servidores (${streams.size})") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xAA161B26),
                                selectedContainerColor = MaterialTheme.colorScheme.tertiary,
                                selectedLabelColor = Color.Black,
                                labelColor = Color.White,
                                iconColor = Color.White
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hardened_web_servers_button")
                        )
                    }

                    if (onOpenEngineSelector != null) {
                        FilterChip(
                            selected = false,
                            onClick = onOpenEngineSelector,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Cambiar motor de reproducción",
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text("Motor") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xAA161B26),
                                labelColor = Color.White,
                                iconColor = Color.White
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hardened_web_engine_button")
                        )
                    }

                    if (onToggleDomainBypass != null) {
                        FilterChip(
                            selected = isDomainBypassed,
                            onClick = {
                                onToggleDomainBypass()
                                reloadNonce++
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = "Bypass temporal de AdBlocker",
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text(if (isDomainBypassed) "Seguro 1x ON" else "Bypass 1x") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xAA161B26),
                                selectedContainerColor = AmberAccent.copy(alpha = 0.28f),
                                selectedLabelColor = AmberAccent,
                                selectedLeadingIconColor = AmberAccent,
                                labelColor = Color.White,
                                iconColor = EmeraldAccent
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hardened_web_bypass_button")
                        )
                    }

                    if (onOpenExternalPlayer != null) {
                        FilterChip(
                            selected = false,
                            onClick = onOpenExternalPlayer,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInNew,
                                    contentDescription = "Abrir en reproductor externo",
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = { Text("Externo") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color(0xAA161B26),
                                labelColor = Color.White,
                                iconColor = Color.White
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hardened_web_external_button")
                        )
                    }

                    FilterChip(
                        selected = false,
                        onClick = { reloadNonce++ },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Recargar reproductor web",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text("Recargar") },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0xAA161B26),
                            labelColor = Color.White,
                            iconColor = Color.White
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                    )
                }

                if (showServerChips && streams.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        streams.forEachIndexed { idx, stream ->
                            FilterChip(
                                selected = idx == selectedStreamIndex,
                                onClick = {
                                    onSelectStream(idx)
                                    showServerChips = false
                                },
                                label = { Text(stream.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.tertiary,
                                    selectedLabelColor = Color.Black,
                                    labelColor = Color.White
                                ),
                                modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                            )
                        }
                    }
                }
            }
        } else {
            // Compact floating pill to restore HUD bar without blocking playback controls
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .displayCutoutPadding()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                upgradeableDirectStream?.let { detected ->
                    Button(
                        onClick = { onUpgradeToNativeHd(detected) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldAccent,
                            contentColor = Color(0xFF04140D)
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing(shape = RoundedCornerShape(50))
                            .testTag("player_upgrade_to_native_button")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pasar a Nativo HD", fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    color = Color(0xCC0A0D12),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f))
                ) {
                    IconButton(
                        onClick = { hudExpanded = true },
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocusRing(shape = CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = "Mostrar barra del reproductor web",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

private const val PASSIVE_STREAM_BRIDGE_JS = """
(function() {
  try {
    if (window.__streamNextPassiveInstalled) return;
    window.__streamNextPassiveInstalled = true;
    var report = function(u, mime) {
      try {
        if (!u || typeof u !== 'string') return;
        if (window.StreamNextWebBridge && window.StreamNextWebBridge.onStreamDetected) {
          window.StreamNextWebBridge.onStreamDetected(u, mime || '');
        }
      } catch(e) {}
    };
    var scanVideos = function() {
      try {
        var vids = document.querySelectorAll('video, source');
        for (var i = 0; i < vids.length; i++) {
          var src = vids[i].currentSrc || vids[i].src || vids[i].getAttribute('src');
          if (src && /^https?:\/\//i.test(src)) report(src, vids[i].type || 'video/mp4');
        }
      } catch(e) {}
    };
    scanVideos();
    setInterval(scanVideos, 2500);
    if (window.fetch) {
      var origFetch = window.fetch;
      window.fetch = function() {
        var reqUrl = (typeof arguments[0] === 'string') ? arguments[0] : (arguments[0] && arguments[0].url);
        if (reqUrl && /(\.m3u8|\.mp4|\.mpd|master\.txt|\/hls\/)/i.test(reqUrl)) report(reqUrl, '');
        return origFetch.apply(this, arguments).then(function(res) {
          try {
            var ct = (res.headers && res.headers.get('content-type')) || '';
            if (/mpegurl|video\/mp4|dash\+xml/i.test(ct)) report(res.url || reqUrl, ct);
          } catch(e) {}
          return res;
        });
      };
    }
    if (window.XMLHttpRequest) {
      var origOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function(m, url) {
        if (typeof url === 'string' && /(\.m3u8|\.mp4|\.mpd|master\.txt|\/hls\/)/i.test(url)) {
          report(url, '');
        }
        return origOpen.apply(this, arguments);
      };
    }
  } catch(e) {}
})();
"""
