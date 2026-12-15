package com.streamnext.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.SessionCookieJar
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/**
 * Extractor interactivo de temporadas y episodios en WebView visible.
 *
 * Permite al usuario tocar pestañas de Temporada 1 / 2 / 3 en el portal real mientras
 * la app escanea el DOM en vivo y acumula todos los episodios detectados para importarlos en 1 toque.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InteractiveEpisodeExtractorOverlay(
    seriesTitle: String,
    initialUrl: String,
    useDesktopMode: Boolean,
    onExtractEpisodesFromHtml: (html: String, pageUrl: String) -> List<ExtractedEpisode>,
    onImportEpisodes: (List<ExtractedEpisode>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onDismiss() }

    val scope = rememberCoroutineScope()
    var loadProgress by remember { mutableIntStateOf(10) }
    var currentUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var collectedEpisodes by remember(initialUrl) { mutableStateOf<List<ExtractedEpisode>>(emptyList()) }
    var isScanningDom by remember { mutableStateOf(false) }
    var bypassActive by remember(initialUrl) {
        mutableStateOf(ProtectionShieldManager.isDomainTemporarilyBypassed(initialUrl))
    }

    val effectiveUa = remember(useDesktopMode) {
        if (useDesktopMode) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
    }

    fun mergeDetectedEpisodes(incoming: List<ExtractedEpisode>) {
        if (incoming.isEmpty()) return
        val map = LinkedHashMap<String, ExtractedEpisode>()
        (collectedEpisodes + incoming).forEach { ep ->
            val key = "${ep.seasonNumber}_${ep.episodeNumber}_${ep.detailUrl.ifBlank { ep.directStreamUrl }}"
            map[key] = ep
        }
        collectedEpisodes = map.values.sortedWith(
            compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
        )
    }

    fun triggerDomScan(wv: WebView?) {
        val target = wv ?: return
        isScanningDom = true
        val urlSnapshot = target.url?.takeIf { it.startsWith("http", true) } ?: currentUrl
        target.evaluateJavascript(
            "(function(){try{return document.documentElement.outerHTML;}catch(e){return '';}})();"
        ) { raw ->
            scope.launch {
                val parsed = withContext(Dispatchers.Default) {
                    val decoded = runCatching {
                        if (raw.isNullOrBlank() || raw == "null") "" else JSONTokener(raw).nextValue()?.toString().orEmpty()
                    }.getOrDefault("")
                    if (decoded.length > 200) {
                        onExtractEpisodesFromHtml(decoded, urlSnapshot)
                    } else {
                        emptyList()
                    }
                }
                if (parsed.isNotEmpty()) {
                    mergeDetectedEpisodes(parsed)
                }
                isScanningDom = false
            }
        }
    }

    DisposableEffect(initialUrl) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.loadUrl("about:blank")
                webViewRef?.destroy()
                webViewRef = null
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("interactive_episode_extractor_overlay")
    ) {
        // Top Header Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("interactive_episodes_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar extractor de temporadas",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Explorar temporadas · $seriesTitle",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Toca las pestañas de temporada y pulsa Escanear o Importar",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        if (bypassActive) {
                            ProtectionShieldManager.clearTemporaryDomainBypass(currentUrl)
                            bypassActive = false
                        } else {
                            ProtectionShieldManager.enableTemporaryDomainBypass(currentUrl)
                            bypassActive = true
                        }
                        webViewRef?.reload()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("interactive_episodes_bypass_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = if (bypassActive) "Restaurar AdBlock" else "Bypass temporal 1x",
                        tint = if (bypassActive) AmberAccent else EmeraldAccent
                    )
                }
                IconButton(
                    onClick = { webViewRef?.reload() },
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Recargar página",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        // Interactive WebView
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        if (DefaultWebPageFetcher.forceSoftwareWebView || DefaultWebPageFetcher.isSoftwareWebViewRecommended()) {
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                            settings.safeBrowsingEnabled = false
                        }
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            userAgentString = effectiveUa
                        }
                        runCatching {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = false, pageUrl = currentUrl)) {
                                    return AdBlockerRules.emptyBlockedResponse()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val dest = request?.url?.toString().orEmpty()
                                if (!dest.startsWith("http://", true) && !dest.startsWith("https://", true)) {
                                    return true
                                }
                                if (AdBlockerRules.shouldBlockRequest(dest, isNavigation = true, pageUrl = currentUrl)) {
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                                loadProgress = 25
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loadProgress = 100
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    runCatching {
                                        CookieManager.getInstance().flush()
                                        SessionCookieJar.importCookiesFromWebView(url)
                                    }
                                }
                                if (!ProtectionShieldManager.isDomainTemporarilyBypassed(currentUrl) &&
                                    ProtectionShieldManager.stateFlow.value.adBlockerEnabled
                                ) {
                                    view?.evaluateJavascript(AdBlockerRules.buildCosmeticAdBlockJs(), null)
                                }
                                triggerDomScan(view)
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                DefaultWebPageFetcher.recordRendererCrash()
                                if (webViewRef === view) {
                                    webViewRef = null
                                }
                                view?.post {
                                    runCatching {
                                        (view.parent as? ViewGroup)?.removeView(view)
                                        view.webViewClient = WebViewClient()
                                        view.removeAllViews()
                                        view.destroy()
                                    }
                                }
                                return true
                            }
                        }
                        val sanitized = MediaUrlSanitizer.sanitizeMediaUrl(initialUrl)
                        if (MediaUrlSanitizer.isValidPlayableUri(sanitized)) {
                            loadUrl(sanitized)
                        }
                        webViewRef = this
                    }
                }
            )
        }

        // Bottom Action Dock for live scan & import
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            val seasonCount = remember(collectedEpisodes) {
                collectedEpisodes.map { it.seasonNumber }.distinct().size
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { triggerDomScan(webViewRef) },
                    enabled = !isScanningDom,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("interactive_episodes_scan_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FindInPage,
                        contentDescription = "Escanear episodios visibles ahora",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isScanningDom) "Escaneando..." else "Escanear ahora")
                }

                Button(
                    onClick = { onImportEpisodes(collectedEpisodes) },
                    enabled = collectedEpisodes.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldAccent,
                        contentColor = Color(0xFF04140D)
                    ),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing(shape = MaterialTheme.shapes.small)
                        .testTag("interactive_episodes_import_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (collectedEpisodes.isEmpty()) {
                            "0 episodios detectados"
                        } else {
                            "Importar ${collectedEpisodes.size} ep. (${seasonCount}T)"
                        },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
