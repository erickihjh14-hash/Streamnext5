package com.streamnext.app.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.SessionCookieJar
import com.streamnext.app.data.model.SiteVerificationRequest
import kotlinx.coroutines.delay

/**
 * Diálogo interactivo para que el usuario complete manualmente un reCAPTCHA o verificación
 * de seguridad del sitio web. Al completarse, sincroniza las cookies de sesión (cf_clearance,
 * cookies de verificación) directamente hacia SessionCookieJar y reintenta la conexión sin errores.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteVerificationDialog(
    request: SiteVerificationRequest,
    onVerified: (verifiedUrl: String) -> Unit,
    onDismiss: () -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember(request.url) { mutableStateOf(request.url) }
    var pageProgress by remember { mutableIntStateOf(15) }
    var autoDetectedClearance by remember { mutableStateOf(false) }
    var alreadySubmitted by remember(request.url) { mutableStateOf(false) }

    fun finalizeVerification(targetUrl: String) {
        if (alreadySubmitted) return
        alreadySubmitted = true
        runCatching { CookieManager.getInstance().flush() }
        SessionCookieJar.importCookiesFromWebView(targetUrl)
        com.streamnext.app.core.ProtectionShieldManager.markDomainVerified(targetUrl)
        if (targetUrl != request.url) {
            SessionCookieJar.importCookiesFromWebView(request.url)
            com.streamnext.app.core.ProtectionShieldManager.markDomainVerified(request.url)
        }
        onVerified(targetUrl)
    }

    // Periodically check whether the user finished the interactive verification challenge
    LaunchedEffect(request.url) {
        delay(2_000L)
        while (!alreadySubmitted) {
            val wv = webViewRef
            if (wv != null) {
                val urlNow = currentUrl.ifBlank { request.url }
                val rawCookie = runCatching {
                    CookieManager.getInstance().getCookie(urlNow).orEmpty()
                }.getOrDefault("")
                val hasClearanceCookie = rawCookie.contains("cf_clearance=", ignoreCase = true) ||
                    rawCookie.contains("__ddg", ignoreCase = true)

                if (hasClearanceCookie) {
                    wv.evaluateJavascript(
                        "(function(){return (document.title || '') + '||' + (document.body ? document.body.innerText.length : 0) + '||' + (document.documentElement ? document.documentElement.outerHTML.slice(0, 6000) : '');})();"
                    ) { raw ->
                        val decoded = runCatching {
                            org.json.JSONTokener(raw ?: "").nextValue() as? String ?: ""
                        }.getOrDefault("")
                        val htmlSnippet = decoded.substringAfterLast("||", "")
                        val (stillChallenge, _) = DefaultWebPageFetcher.detectInteractiveChallenge(200, htmlSnippet)
                        if (!stillChallenge && htmlSnippet.length > 500) {
                            autoDetectedClearance = true
                            finalizeVerification(urlNow)
                        }
                    }
                }
            }
            delay(1_400L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            if (wv != null) {
                runCatching {
                    wv.stopLoading()
                    wv.webViewClient = WebViewClient()
                    wv.webChromeClient = null
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("site_verification_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Top Header Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (autoDetectedClearance) Icons.Rounded.CheckCircle else Icons.Rounded.Security,
                                contentDescription = null,
                                tint = if (autoDetectedClearance) Color(0xFF10B981) else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Verificación · ${request.sourceName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (autoDetectedClearance) {
                                        "Verificación detectada · Guardando sesión..."
                                    } else if (request.isRecaptcha) {
                                        "Completa el reCAPTCHA y pulsa 'Listo · Entrar' (tu sesión se guardará)"
                                    } else {
                                        "Espera la comprobación del sitio o pulsa 'Listo · Entrar' (sesión guardada)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("site_verify_cancel_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cerrar verificación",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (pageProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { pageProgress / 100f },
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                            )
                        }
                    }
                }

                // Interactive WebView for human verification (reCAPTCHA / Turnstile / site cookie check)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.White)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            runCatching {
                                WebView(ctx).apply {
                                    if (DefaultWebPageFetcher.forceSoftwareWebView || DefaultWebPageFetcher.isSoftwareWebViewRecommended()) {
                                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                        settings.safeBrowsingEnabled = false
                                    }
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.loadsImagesAutomatically = true
                                    settings.blockNetworkImage = false
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    // Use exact same desktop UA as OkHttp so Cloudflare/reCAPTCHA session cookies match!
                                    settings.userAgentString = DefaultWebPageFetcher.DESKTOP_UA
                                    runCatching {
                                        val cm = CookieManager.getInstance()
                                        cm.setAcceptCookie(true)
                                        cm.setAcceptThirdPartyCookies(this, true)
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            pageProgress = newProgress
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            webReq: WebResourceRequest?
                                        ): WebResourceResponse? {
                                            val reqUrl = webReq?.url?.toString().orEmpty()
                                            if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = webReq?.isForMainFrame == true)) {
                                                return AdBlockerRules.emptyBlockedResponse()
                                            }
                                            return super.shouldInterceptRequest(view, webReq)
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            webReq: WebResourceRequest?
                                        ): Boolean {
                                            val target = webReq?.url?.toString().orEmpty()
                                            if (!target.startsWith("http", ignoreCase = true) ||
                                                AdBlockerRules.shouldBlockRequest(target, isNavigation = true)
                                            ) {
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                            super.onPageFinished(view, finishedUrl)
                                            if (!finishedUrl.isNullOrBlank()) {
                                                currentUrl = finishedUrl
                                            }
                                            val shield = com.streamnext.app.core.ProtectionShieldManager.stateFlow.value
                                            if (view != null && shield.adBlockerEnabled) {
                                                runCatching {
                                                    view.evaluateJavascript(
                                                        AdBlockerRules.buildCosmeticAdBlockJs(shield.adBlockerStrictMode),
                                                        null
                                                    )
                                                }
                                            }
                                            runCatching { CookieManager.getInstance().flush() }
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
                                                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                                                    view.webViewClient = WebViewClient()
                                                    view.removeAllViews()
                                                    view.destroy()
                                                }
                                            }
                                            return true
                                        }
                                    }
                                    webViewRef = this
                                    loadUrl(request.url)
                                }
                            }.getOrElse {
                                android.widget.TextView(ctx).apply {
                                    text = "WebView no disponible en este dispositivo en este momento."
                                    setTextColor(android.graphics.Color.DKGRAY)
                                    setPadding(32, 32, 32, 32)
                                }
                            }
                        }
                    )
                }

                // Bottom Action Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { webViewRef?.reload() },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("site_verify_reload_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Recargar página",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Recargar")
                        }
                        Button(
                            onClick = { finalizeVerification(currentUrl.ifBlank { request.url }) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("site_verify_done_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Listo · Entrar al sitio",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
