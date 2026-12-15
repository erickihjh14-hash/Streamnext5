package com.streamnext.app.ui.screens

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.UrlValidator
import com.streamnext.app.ui.components.MediaPosterCard
import com.streamnext.app.ui.components.MinimalEmptyState
import com.streamnext.app.ui.components.extractDomainLabel
import com.streamnext.app.ui.components.parseHexColor
import com.streamnext.app.ui.components.tvFocusRing
import org.json.JSONTokener
import java.net.URLEncoder

data class InternalBrowserPresetChip(
    val id: String,
    val name: String,
    val url: String,
    val accentHex: String
)

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InternalWebBrowserScreen(
    initialQuery: String,
    initialUrl: String?,
    activeSources: List<ExtractionSourceDescriptor>,
    onExtractHtmlToCatalog: (html: String, pageUrl: String, sourceName: String, queryFilter: String) -> List<CatalogMediaItem>,
    onOpenMediaDetail: (CatalogMediaItem) -> Unit,
    onPlaySniffedStream: (title: String, pageUrl: String, stream: ExtractedStream) -> Unit,
    onSaveCurrentSite: (name: String, url: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onDetectStreamsInHtml: ((html: String, pageUrl: String) -> List<ExtractedStream>)? = null,
    onPlayDetectedStreams: ((title: String, pageUrl: String, streams: List<ExtractedStream>) -> Unit)? = null,
    onSaveStreamToPersonalServer: ((title: String, pageUrl: String, streamUrl: String) -> Unit)? = null
) {
    val focusManager = LocalFocusManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val isLowEndDefault = remember(context) {
        com.streamnext.app.core.DevicePerformanceProfile.fromContext(context).isLowEnd
    }
    var lowEndLightBrowserMode by remember { mutableStateOf(isLowEndDefault) }
    val shieldState by com.streamnext.app.core.ProtectionShieldManager.stateFlow.collectAsStateWithLifecycle()

    val presetChips = remember(activeSources) {
        val customChips = activeSources.filter { it.isCustom }.map {
            InternalBrowserPresetChip(it.id, it.name, it.url, it.accentHex)
        }
        val streamFlixPresets = PresetSources.presetProviders
            .filterNot { it.url.endsWith(".m3u", ignoreCase = true) || it.url.endsWith(".m3u8", ignoreCase = true) }
            .map { InternalBrowserPresetChip(it.id, it.name, it.url, it.accentHex) }
        customChips + streamFlixPresets
    }

    val defaultSite = remember(initialUrl, presetChips) {
        if (!initialUrl.isNullOrBlank()) {
            presetChips.firstOrNull { initialUrl.contains(extractDomainLabel(it.url), ignoreCase = true) }
                ?: presetChips.first()
        } else {
            presetChips.first()
        }
    }

    var selectedChipId by remember { mutableStateOf(defaultSite.id) }
    var searchOrUrlInput by remember {
        mutableStateOf(
            when {
                initialQuery.isNotBlank() -> initialQuery
                !initialUrl.isNullOrBlank() -> initialUrl
                else -> defaultSite.url
            }
        )
    }

    val startUrl = remember(initialUrl, initialQuery, defaultSite) {
        when {
            !initialUrl.isNullOrBlank() -> initialUrl
            initialQuery.isNotBlank() -> buildBrowserTargetUrl(defaultSite, initialQuery)
            else -> defaultSite.url
        }
    }

    var currentUrl by remember { mutableStateOf(startUrl) }
    var pageTitle by remember { mutableStateOf(defaultSite.name) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var useSoftwareWebView by remember {
        mutableStateOf(
            DefaultWebPageFetcher.forceSoftwareWebView ||
                DefaultWebPageFetcher.isSoftwareWebViewRecommended()
        )
    }
    var useDesktopUa by remember { mutableStateOf(false) }
    var rendererDied by remember { mutableStateOf(false) }
    var webViewNonce by remember { mutableIntStateOf(0) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    fun exitFullscreenCustomVideo() {
        val currentCustom = customVideoView
        runCatching { (currentCustom?.parent as? ViewGroup)?.removeView(currentCustom) }
        runCatching { customViewCallback?.onCustomViewHidden() }
        customVideoView = null
        customViewCallback = null
    }

    var detectedStreams by remember { mutableStateOf<List<ExtractedStream>>(emptyList()) }
    val sniffedStream = detectedStreams.firstOrNull()
    var extractedResults by remember { mutableStateOf<List<CatalogMediaItem>?>(null) }
    var isExtractingPage by remember { mutableStateOf(false) }

    fun mergeDetectedBrowserStreams(candidates: List<ExtractedStream>) {
        if (candidates.isEmpty()) return
        val filtered = candidates.filter { cand ->
            cand.url.startsWith("http", ignoreCase = true) &&
                !VideoStreamExtractor.isAdOrTrackerUrl(cand.url) &&
                !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(cand.url) &&
                (!cand.isDirectMedia || VideoStreamExtractor.isLikelyStreamUrl(cand.url))
        }
        if (filtered.isEmpty()) return
        detectedStreams = VideoStreamExtractor.rankAndDeduplicateStreams(detectedStreams + filtered)
    }

    fun promoteDetectedBrowserUrl(
        rawUrl: String,
        requestHeaders: Map<String, String> = emptyMap(),
        pageUrl: String = currentUrl
    ) {
        val cleaned = VideoStreamExtractor.cleanMediaUrl(rawUrl, pageUrl)
        if (!VideoStreamExtractor.isLikelyStreamUrl(cleaned)) return
        val referer = requestHeaders.entries
            .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            .orEmpty()
            .ifBlank { pageUrl }
        val origin = requestHeaders.entries
            .firstOrNull { it.key.equals("Origin", ignoreCase = true) }
            ?.value
            .orEmpty()
        val ua = requestHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            .orEmpty()
            .ifBlank {
                if (useDesktopUa) DefaultWebPageFetcher.DESKTOP_UA else DefaultWebPageFetcher.MOBILE_UA
            }
        val filteredHeaders = requestHeaders.filterKeys { k ->
            !k.equals("Host", true) &&
                !k.equals("Content-Length", true) &&
                !k.equals("Connection", true)
        }
        val detected = ExtractedStream(
            label = VideoStreamExtractor.streamLabelForUrl(cleaned, "Stream capturado"),
            url = cleaned,
            isDirectMedia = true,
            refererUrl = referer,
            originUrl = origin,
            userAgent = ua,
            customHeaders = filteredHeaders
        )
        mergeDetectedBrowserStreams(listOf(detected))
    }

    fun scanWebViewDomForVideos(wv: WebView, pageUrl: String, scanHtmlEmbeds: Boolean) {
        runCatching {
            wv.evaluateJavascript(AUTO_DETECT_BROWSER_VIDEO_JS) { raw ->
                val candidate = decodeBrowserJsString(raw)
                if (candidate.startsWith("http", ignoreCase = true)) {
                    promoteDetectedBrowserUrl(candidate, emptyMap(), pageUrl)
                }
            }
            if (scanHtmlEmbeds && onDetectStreamsInHtml != null) {
                wv.evaluateJavascript(
                    "(function(){return document.documentElement ? document.documentElement.outerHTML : '';})();"
                ) { rawHtml ->
                    val html = decodeBrowserJsString(rawHtml)
                    if (html.isNotBlank()) {
                        val parsed = onDetectStreamsInHtml(html, pageUrl)
                        mergeDetectedBrowserStreams(parsed)
                    }
                }
            }
        }
    }

    // Periodically scan active WebView DOM / Performance API / JS player hooks / iframes for video streams
    LaunchedEffect(webViewInstance, currentUrl, rendererDied) {
        val wv = webViewInstance ?: return@LaunchedEffect
        if (rendererDied) return@LaunchedEffect
        var tick = 0
        while (!rendererDied) {
            delay(if (tick == 0) 650L else 1100L)
            tick++
            scanWebViewDomForVideos(wv, currentUrl, scanHtmlEmbeds = tick % 3 == 1)
        }
    }

    BackHandler {
        val wv = webViewInstance
        when {
            customVideoView != null -> exitFullscreenCustomVideo()
            extractedResults != null -> extractedResults = null
            wv != null && wv.canGoBack() -> wv.goBack()
            else -> onClose()
        }
    }

    fun navigateToInput(rawInput: String, targetChip: InternalBrowserPresetChip? = null) {
        val trimmed = rawInput.trim()
        val chip = targetChip ?: presetChips.firstOrNull { it.id == selectedChipId } ?: defaultSite
        val normalizedUrl = if (trimmed.contains('.') && !trimmed.contains(' ')) {
            UrlValidator.normalizeAndValidate(trimmed)
        } else null

        val destination = when {
            normalizedUrl != null && targetChip == null -> normalizedUrl
            trimmed.isNotBlank() -> buildBrowserTargetUrl(chip, trimmed)
            else -> chip.url
        }
        detectedStreams = emptyList()
        rendererDied = false
        currentUrl = destination
        webViewInstance?.loadUrl(destination)
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Browser top search / URL bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("internal_browser_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar buscador web interno",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }

                OutlinedTextField(
                    value = searchOrUrlInput,
                    onValueChange = { searchOrUrlInput = it },
                    placeholder = { Text("Buscar película/serie o escribir URL...") },
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            imageVector = if (searchOrUrlInput.startsWith("http", true)) {
                                Icons.Rounded.Language
                            } else {
                                Icons.Rounded.Search
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            navigateToInput(searchOrUrlInput)
                        }
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("internal_browser_input")
                )

                Button(
                    onClick = {
                        focusManager.clearFocus()
                        navigateToInput(searchOrUrlInput)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("internal_browser_go_button")
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "Ir o buscar")
                }
            }

            // All 15 StreamFlix Preset Websites + Custom Sources quick switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presetChips.forEach { chip ->
                    val selected = selectedChipId == chip.id
                    FilterChip(
                        selected = selected,
                        onClick = {
                            selectedChipId = chip.id
                            val queryText = searchOrUrlInput.trim()
                            val cleanQuery = if (queryText.startsWith("http", true) || queryText.contains('.')) "" else queryText
                            val nextUrl = buildBrowserTargetUrl(chip, cleanQuery)
                            if (cleanQuery.isBlank()) {
                                searchOrUrlInput = chip.url
                            }
                            detectedStreams = emptyList()
                            rendererDied = false
                            currentUrl = nextUrl
                            webViewInstance?.loadUrl(nextUrl)
                        },
                        label = { Text(chip.name, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = parseHexColor(chip.accentHex),
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // Browser controls bar (back, forward, reload, save site)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { webViewInstance?.goBack() },
                    enabled = canGoBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Atrás",
                        tint = if (canGoBack) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                }
                IconButton(
                    onClick = { webViewInstance?.goForward() },
                    enabled = canGoForward,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Adelante",
                        tint = if (canGoForward) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                }
                IconButton(
                    onClick = {
                        if (rendererDied) {
                            rendererDied = false
                            webViewNonce++
                        } else {
                            webViewInstance?.reload()
                        }
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Recargar página",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = extractDomainLabel(currentUrl),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        val hostTitle = pageTitle.ifBlank { extractDomainLabel(currentUrl) }
                            .substringBefore(" - ")
                            .take(28)
                        onSaveCurrentSite(hostTitle, currentUrl)
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddCircleOutline,
                        contentDescription = "Guardar sitio en Fuentes",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Specialized Streaming Browser status & low-end acceleration bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .horizontalScroll(rememberScrollState())
                    .testTag("streaming_browser_status_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = Color(0xFF0EA5E9).copy(alpha = 0.16f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "Navegador Web Directo",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                FilterChip(
                    selected = shieldState.adBlockerEnabled,
                    onClick = {
                        com.streamnext.app.core.ProtectionShieldManager.setAdBlockerEnabled(
                            !shieldState.adBlockerEnabled
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (shieldState.adBlockerEnabled) {
                                "Escudo ON · ${shieldState.totalBlockedCount}"
                            } else {
                                "Escudo OFF"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF10B981).copy(alpha = 0.22f),
                        selectedLabelColor = Color(0xFF34D399),
                        selectedLeadingIconColor = Color(0xFF34D399)
                    ),
                    modifier = Modifier.testTag("internal_browser_shield_chip")
                )
                FilterChip(
                    selected = lowEndLightBrowserMode,
                    onClick = {
                        lowEndLightBrowserMode = !lowEndLightBrowserMode
                        webViewInstance?.settings?.loadsImagesAutomatically = !lowEndLightBrowserMode
                        webViewInstance?.reload()
                    },
                    label = {
                        Text(
                            text = if (lowEndLightBrowserMode) "Modo Ligero ON" else "Modo Ligero",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFF59E0B),
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("streaming_browser_light_mode_chip")
                )
                FilterChip(
                    selected = useDesktopUa,
                    onClick = {
                        useDesktopUa = !useDesktopUa
                        webViewInstance?.settings?.userAgentString = if (useDesktopUa) {
                            DefaultWebPageFetcher.DESKTOP_UA
                        } else {
                            DefaultWebPageFetcher.MOBILE_UA
                        }
                        webViewInstance?.reload()
                    },
                    label = {
                        Text(
                            text = if (useDesktopUa) "Modo PC ON" else "Modo Móvil",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF9333EA),
                        selectedLabelColor = Color.White
                    ),
                    modifier = Modifier.testTag("internal_browser_ua_chip")
                )
            }

            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
            }

            // WebView content area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (rendererDied) {
                    MinimalEmptyState(
                        icon = Icons.Rounded.Language,
                        title = "El navegador interno se detuvo",
                        subtitle = "Ocurrió una limitación gráfica temporal en el renderizador web. Pulsa recargar para continuar en modo seguro.",
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                    Button(
                        onClick = {
                            useSoftwareWebView = true
                            rendererDied = false
                            webViewNonce++
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(24.dp)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Recargar navegador")
                    }
                } else {
                    key(webViewNonce, useSoftwareWebView) {
                        AndroidView(
                            factory = { ctx ->
                                runCatching {
                                    WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        if (useSoftwareWebView) {
                                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                        }
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                            settings.safeBrowsingEnabled = false
                                        }
                                        setBackgroundColor(android.graphics.Color.BLACK)
                                        runCatching {
                                            val cm = CookieManager.getInstance()
                                            cm.setAcceptCookie(true)
                                            cm.setAcceptThirdPartyCookies(this, true)
                                        }
                                        settings.apply {
                                            javaScriptEnabled = true
                                            domStorageEnabled = true
                                            mediaPlaybackRequiresUserGesture = false
                                            javaScriptCanOpenWindowsAutomatically = false
                                            setSupportMultipleWindows(false)
                                            loadsImagesAutomatically = !lowEndLightBrowserMode
                                            cacheMode = WebSettings.LOAD_DEFAULT
                                            userAgentString = if (useDesktopUa) {
                                                DefaultWebPageFetcher.DESKTOP_UA
                                            } else {
                                                DefaultWebPageFetcher.MOBILE_UA
                                            }
                                            allowFileAccess = false
                                            allowContentAccess = false
                                        }
                                        var lastMainFrameUrl = currentUrl
                                        webChromeClient = object : WebChromeClient() {
                                            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                                if (view == null) {
                                                    runCatching { callback?.onCustomViewHidden() }
                                                    return
                                                }
                                                if (customVideoView != null) {
                                                    exitFullscreenCustomVideo()
                                                }
                                                customVideoView = view
                                                customViewCallback = callback
                                            }

                                            override fun onHideCustomView() {
                                                exitFullscreenCustomVideo()
                                            }

                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                loadProgress = newProgress
                                                if (view != null && newProgress >= 20) {
                                                    runCatching {
                                                        view.evaluateJavascript(AdBlockerRules.ANTI_POPUP_JS, null)
                                                        view.evaluateJavascript(BROWSER_STREAM_HOOK_JS, null)
                                                    }
                                                }
                                            }

                                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                                if (!title.isNullOrBlank()) pageTitle = title
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            override fun onPageStarted(
                                                view: WebView?,
                                                url: String?,
                                                favicon: android.graphics.Bitmap?
                                            ) {
                                                super.onPageStarted(view, url, favicon)
                                                if (!url.isNullOrBlank() && url != lastMainFrameUrl) {
                                                    lastMainFrameUrl = url
                                                    view?.post {
                                                        if (currentUrl != url) {
                                                            currentUrl = url
                                                            detectedStreams = emptyList()
                                                        }
                                                    }
                                                }
                                            }

                                            override fun onPageCommitVisible(view: WebView?, url: String?) {
                                                super.onPageCommitVisible(view, url)
                                                if (!url.isNullOrBlank()) lastMainFrameUrl = url
                                                val shield = com.streamnext.app.core.ProtectionShieldManager.stateFlow.value
                                                if (view != null) {
                                                    runCatching {
                                                        if (shield.adBlockerEnabled) {
                                                            view.evaluateJavascript(AdBlockerRules.ANTI_POPUP_JS, null)
                                                            view.evaluateJavascript(
                                                                AdBlockerRules.buildCosmeticAdBlockJs(shield.adBlockerStrictMode),
                                                                null
                                                            )
                                                        }
                                                        view.evaluateJavascript(BROWSER_STREAM_HOOK_JS, null)
                                                    }
                                                }
                                            }

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                val reqUrl = request?.url?.toString().orEmpty()
                                                if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = request?.isForMainFrame == true)) {
                                                    return AdBlockerRules.emptyBlockedResponse()
                                                }
                                                if (VideoStreamExtractor.isLikelyStreamUrl(reqUrl)) {
                                                    val reqHeaders = request?.requestHeaders.orEmpty()
                                                    val refererFallback = lastMainFrameUrl
                                                    view?.post {
                                                        promoteDetectedBrowserUrl(reqUrl, reqHeaders, refererFallback)
                                                    }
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

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                super.onPageFinished(view, url)
                                                val settledUrl = url?.takeIf { it.isNotBlank() } ?: lastMainFrameUrl
                                                lastMainFrameUrl = settledUrl
                                                currentUrl = settledUrl
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true
                                                if (settledUrl.startsWith("http", ignoreCase = true)) {
                                                    com.streamnext.app.data.extractor.SessionCookieJar.importCookiesFromWebView(settledUrl)
                                                }
                                                val shield = com.streamnext.app.core.ProtectionShieldManager.stateFlow.value
                                                if (view != null) {
                                                    runCatching {
                                                        if (shield.adBlockerEnabled) {
                                                            view.evaluateJavascript(AdBlockerRules.ANTI_POPUP_JS, null)
                                                            view.evaluateJavascript(
                                                                AdBlockerRules.buildCosmeticAdBlockJs(shield.adBlockerStrictMode),
                                                                null
                                                            )
                                                        }
                                                        view.evaluateJavascript(BROWSER_STREAM_HOOK_JS, null)
                                                    }
                                                    scanWebViewDomForVideos(view, settledUrl, scanHtmlEmbeds = true)
                                                }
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
                                                useSoftwareWebView = true
                                                rendererDied = true
                                                if (webViewInstance === view) {
                                                    webViewInstance = null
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
                                        loadUrl(currentUrl)
                                        webViewInstance = this
                                    }
                                }.getOrElse {
                                    rendererDied = true
                                    View(ctx)
                                }
                            },
                            onRelease = { view ->
                                val wv = view as? WebView ?: return@AndroidView
                                if (webViewInstance === wv) {
                                    webViewInstance = null
                                }
                                runCatching {
                                    wv.webViewClient = WebViewClient()
                                    if (!rendererDied) {
                                        wv.stopLoading()
                                        wv.loadUrl("about:blank")
                                        wv.clearHistory()
                                    }
                                    wv.removeAllViews()
                                    wv.destroy()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Bottom floating extraction & direct stream action bar
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val wv = webViewInstance ?: return@OutlinedButton
                            isExtractingPage = true
                            wv.evaluateJavascript(
                                "(function(){return document.documentElement ? document.documentElement.outerHTML : '';})();"
                            ) { raw ->
                                isExtractingPage = false
                                val html = decodeBrowserJsString(raw)
                                val srcName = presetChips.firstOrNull { it.id == selectedChipId }?.name
                                    ?: extractDomainLabel(currentUrl)
                                extractedResults = onExtractHtmlToCatalog(html, currentUrl, srcName, "")
                            }
                        },
                        enabled = !isExtractingPage && !rendererDied,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("internal_browser_extract_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isExtractingPage) "Extrayendo..." else "Extraer títulos",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val stream = sniffedStream
                    if (stream != null) {
                        Button(
                            onClick = {
                                val resolvedTitle = pageTitle.ifBlank { "Video web" }
                                val allDetected = detectedStreams.ifEmpty { listOf(stream) }
                                if (onPlayDetectedStreams != null) {
                                    onPlayDetectedStreams(resolvedTitle, currentUrl, allDetected)
                                } else {
                                    onPlaySniffedStream(resolvedTitle, currentUrl, stream)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("internal_browser_play_sniffed_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (stream.isDirectMedia) Color(0xFF10B981) else Color(0xFF06B6D4))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            val formatTag = when {
                                !stream.isDirectMedia -> "Auto"
                                stream.url.contains(".m3u8", true) || stream.url.contains("master.txt", true) -> "HLS"
                                stream.url.contains(".mpd", true) -> "DASH"
                                stream.url.contains(".mp4", true) -> "MP4"
                                else -> "Video"
                            }
                            val backupSuffix = if (detectedStreams.size > 1) " (+${detectedStreams.size - 1})" else ""
                            Text("Reproducir · $formatTag$backupSuffix", fontWeight = FontWeight.Bold)
                        }
                        if (onSaveStreamToPersonalServer != null) {
                            OutlinedButton(
                                onClick = {
                                    val resolvedTitle = pageTitle.ifBlank { "Video web" }
                                    onSaveStreamToPersonalServer(resolvedTitle, currentUrl, stream.url)
                                },
                                border = BorderStroke(1.dp, Color(0xFF10B981)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    contentColor = Color(0xFF10B981)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("internal_browser_save_server_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = "Alojar enlace detectado en Mi Servidor",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Alojar", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        val fsView = customVideoView
        if (fsView != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("internal_browser_fullscreen_video_box")
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            runCatching { (fsView.parent as? ViewGroup)?.removeView(fsView) }
                            addView(
                                fsView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    onRelease = { container ->
                        runCatching { (container as? ViewGroup)?.removeAllViews() }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    extractedResults?.let { items ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { extractedResults = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                val cols = if (maxWidth >= 600.dp) 4 else 3
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Títulos extraídos de la web (${items.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (items.isEmpty()) {
                        MinimalEmptyState(
                            icon = Icons.Rounded.Language,
                            title = "No se detectaron tarjetas de películas o series",
                            subtitle = "Navega dentro de una página de catálogo, resultados o ficha de película e inténtalo de nuevo."
                        )
                    } else {
                        val rows = items.chunked(cols)
                        LazyColumn(
                            modifier = Modifier.height(420.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(rows, key = { idx, r -> "bext_${r.firstOrNull()?.detailUrl.orEmpty()}" }) { _, rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowItems.forEach { item ->
                                        MediaPosterCard(
                                            item = item,
                                            accentColor = MaterialTheme.colorScheme.primary,
                                            onClick = {
                                                extractedResults = null
                                                onOpenMediaDetail(item)
                                            },
                                            fillWidth = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(cols - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun buildBrowserTargetUrl(chip: InternalBrowserPresetChip, query: String): String {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return chip.url
    return WebCatalogExtractor.buildSiteSearchUrl(chip.url, cleanQuery)
}

private val BROWSER_STREAM_HOOK_JS: String = """
    (function(){
      try {
        if (window.__cinehubStreamHooked) return;
        window.__cinehubStreamHooked = true;
        window.__cinehubCapturedMedia = window.__cinehubCapturedMedia || [];
        var isPlayableUrl = function(u) {
          if (typeof u !== 'string') return false;
          var clean = u.trim();
          if (clean.indexOf('http') !== 0) return false;
          var lower = clean.toLowerCase();
          var path = lower.split('?')[0].split('#')[0];
          if (/\.(ts|m4s|aac|m4a|mp3|vtt|srt|ass|key|js|css|png|jpg|jpeg|webp|avif|gif|svg)$/.test(path)) return false;
          if (/trailer|preview|teaser|bumper|preroll/.test(lower)) return false;
          return lower.indexOf('.m3u8') !== -1 ||
                 lower.indexOf('/m3u8/') !== -1 ||
                 lower.indexOf('.mp4') !== -1 ||
                 lower.indexOf('.mpd') !== -1 ||
                 lower.indexOf('.webm') !== -1 ||
                 lower.indexOf('.mkv') !== -1 ||
                 lower.indexOf('master.txt') !== -1 ||
                 lower.indexOf('/hls/') !== -1 ||
                 lower.indexOf('/dash/') !== -1 ||
                 lower.indexOf('videoplayback') !== -1;
        };
        var record = function(u) {
          if (!isPlayableUrl(u)) return;
          var clean = u.trim();
          var lower = clean.toLowerCase();
          var idx = window.__cinehubCapturedMedia.indexOf(clean);
          if (idx === -1) {
            if (lower.indexOf('.m3u8') !== -1 || lower.indexOf('master') !== -1) {
              window.__cinehubCapturedMedia.unshift(clean);
            } else {
              window.__cinehubCapturedMedia.push(clean);
            }
          }
        };
        window.__cinehubRecordUrl = record;
        if (window.fetch) {
          var origFetch = window.fetch;
          window.fetch = function(input) {
            try { record(typeof input === 'string' ? input : (input && input.url)); } catch(e) {}
            return origFetch.apply(this, arguments);
          };
        }
        if (window.XMLHttpRequest) {
          var origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method, url) {
            try { record(url); } catch(e) {}
            return origOpen.apply(this, arguments);
          };
        }
        if (window.HTMLMediaElement) {
          var origPlay = HTMLMediaElement.prototype.play;
          HTMLMediaElement.prototype.play = function() {
            try { record(this.currentSrc || this.src); } catch(e) {}
            return origPlay.apply(this, arguments);
          };
          var desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
          if (desc && desc.set) {
            var origSrcSet = desc.set;
            Object.defineProperty(HTMLMediaElement.prototype, 'src', {
              configurable: true,
              enumerable: true,
              get: desc.get,
              set: function(val) {
                try { record(val); } catch(e) {}
                return origSrcSet.call(this, val);
              }
            });
          }
        }
        if (window.Element) {
          var origSetAttr = Element.prototype.setAttribute;
          Element.prototype.setAttribute = function(name, value) {
            try {
              if (name && ('' + name).toLowerCase() === 'src') record(value);
            } catch(e) {}
            return origSetAttr.apply(this, arguments);
          };
        }
        if (window.Hls && Hls.prototype && Hls.prototype.loadSource) {
          var origLoadSource = Hls.prototype.loadSource;
          Hls.prototype.loadSource = function(src) {
            try { record(src); } catch(e) {}
            return origLoadSource.apply(this, arguments);
          };
        }
        if (window.shaka && shaka.Player && shaka.Player.prototype && shaka.Player.prototype.load) {
          var origShakaLoad = shaka.Player.prototype.load;
          shaka.Player.prototype.load = function(src) {
            try { record(src); } catch(e) {}
            return origShakaLoad.apply(this, arguments);
          };
        }
      } catch(e) {}
    })();
""".trimIndent()

private val AUTO_DETECT_BROWSER_VIDEO_JS: String = """
    (function(){
      var isGood = function(u) {
        if (!u || typeof u !== 'string') return false;
        var s = u.trim();
        if (s.indexOf('http') !== 0) return false;
        var l = s.toLowerCase();
        var p = l.split('?')[0].split('#')[0];
        if (/\.(ts|m4s|aac|vtt|srt|key|js|css|png|jpg|jpeg|webp|gif|svg)$/.test(p)) return false;
        if (/trailer|preview|teaser|bumper|preroll/.test(l)) return false;
        return l.indexOf('.m3u8') !== -1 || l.indexOf('/m3u8/') !== -1 || l.indexOf('.mpd') !== -1 || l.indexOf('.mp4') !== -1 || l.indexOf('.webm') !== -1 || l.indexOf('.mkv') !== -1 || l.indexOf('master.txt') !== -1 || l.indexOf('/hls/') !== -1 || l.indexOf('videoplayback') !== -1;
      };
      var inspectDoc = function(doc) {
        if (!doc) return '';
        try {
          var els = doc.querySelectorAll('video, video source, source');
          for (var i = 0; i < els.length; i++) {
            var el = els[i];
            var vid = (el.tagName && el.tagName.toLowerCase() === 'video') ? el : el.closest && el.closest('video');
            if (vid && typeof vid.duration === 'number' && isFinite(vid.duration) && vid.duration > 0 && vid.duration < 270) {
              continue; // Descarta videos cortos < 4.5-5 minutos (trailers/promos/anuncios)
            }
            var src = (el.currentSrc || el.src || el.getAttribute('data-src') || '').trim();
            if (isGood(src)) return src;
          }
        } catch(e) {}
        return '';
      };
      try {
        if (window.__cinehubCapturedMedia && window.__cinehubCapturedMedia.length) {
          for (var c = 0; c < window.__cinehubCapturedMedia.length; c++) {
            if (isGood(window.__cinehubCapturedMedia[c])) return window.__cinehubCapturedMedia[c];
          }
        }
        if (typeof jwplayer === 'function') {
          var jw = jwplayer();
          if (jw && typeof jw.getPlaylistItem === 'function') {
            var item = jw.getPlaylistItem();
            if (item && isGood(item.file)) return item.file;
            if (item && item.sources && item.sources.length && isGood(item.sources[0].file)) return item.sources[0].file;
          }
        }
        if (typeof videojs === 'function' && videojs.getAllPlayers) {
          var vplayers = videojs.getAllPlayers() || [];
          for (var v = 0; v < vplayers.length; v++) {
            var vsrc = vplayers[v] && vplayers[v].currentSrc ? vplayers[v].currentSrc() : '';
            if (isGood(vsrc)) return vsrc;
          }
        }
        var foundDom = inspectDoc(document);
        if (foundDom) return foundDom;
        var frames = document.querySelectorAll('iframe');
        for (var f = 0; f < frames.length; f++) {
          try {
            var fd = frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document);
            var ff = inspectDoc(fd);
            if (ff) return ff;
          } catch(e) {}
        }
        if (window.performance && typeof performance.getEntriesByType === 'function') {
          var entries = performance.getEntriesByType('resource') || [];
          for (var j = entries.length - 1; j >= 0; j--) {
            var n = entries[j] && entries[j].name ? entries[j].name : '';
            if (isGood(n)) return n;
          }
        }
      } catch(e) {}
      return '';
    })();
""".trimIndent()

private fun decodeBrowserJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return runCatching {
        JSONTokener(raw).nextValue() as? String ?: raw.trim('"')
    }.getOrDefault("")
}
