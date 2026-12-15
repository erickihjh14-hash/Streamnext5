package com.streamnext.app.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.http.SslError
import com.streamnext.app.player.PlaybackOptionRouter
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import org.json.JSONTokener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.AdtsExtractor
import android.view.Surface
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.streamnext.app.R
import com.streamnext.app.core.AdBlockCategory
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.core.ProtectionShieldManager
import com.streamnext.app.data.ai.PlaybackAiAction
import com.streamnext.app.data.ai.PlaybackAiUiState
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.CloudDirectExtractionEngine
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.HostHealthTracker
import com.streamnext.app.data.extractor.LocalStreamProxyServer
import com.streamnext.app.data.extractor.ResolvedStreamCache
import com.streamnext.app.data.extractor.SessionCookieJar
import com.streamnext.app.data.extractor.VideoHostMirrorResolver
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.player.BloomMode
import com.streamnext.app.player.CascadeTier
import com.streamnext.app.player.ColorToneManager
import com.streamnext.app.player.ConnectionStabilityPolicy
import com.streamnext.app.player.PlaybackBufferPolicy
import com.streamnext.app.player.ContentVisualProfile
import com.streamnext.app.player.DebandMode
import com.streamnext.app.player.DeblockMode
import com.streamnext.app.player.DisplayModeCandidate
import com.streamnext.app.player.DlssMode
import com.streamnext.app.player.DolbyAtmosAudioController
import com.streamnext.app.player.DolbyAtmosMode
import com.streamnext.app.player.ExternalPlayerLauncher
import com.streamnext.app.player.FrameInterpolationMode
import com.streamnext.app.player.GlEffectHealthState
import com.streamnext.app.player.HdrColorConfig
import com.streamnext.app.player.HdrColorPreset
import com.streamnext.app.player.HdrMode
import com.streamnext.app.player.HdrToneMappingFilter
import com.streamnext.app.player.InterpolationMethod
import com.streamnext.app.player.LiveEnhancementTuning
import com.streamnext.app.player.LiveVideoEnhancementManager
import com.streamnext.app.player.MotionBlurMode
import com.streamnext.app.player.NativeMediaIntegrityGuard
import com.streamnext.app.player.PlaybackCascadeEngine
import com.streamnext.app.player.PlaybackEngineMode
import com.streamnext.app.player.ServerConnectionPhase
import com.streamnext.app.player.ServerLiveDiagnostics
import com.streamnext.app.player.StreamDiagnosticResult
import com.streamnext.app.player.StreamDiagnosticStatus
import com.streamnext.app.player.StreamLanguageTier
import com.streamnext.app.player.TrackDescriptor
import com.streamnext.app.player.TrackLanguageDecision
import com.streamnext.app.player.UpscaleTechMode
import com.streamnext.app.player.VideoAspectMode
import com.streamnext.app.player.VideoEnhancementConfig
import com.streamnext.app.player.VideoEnhancementMath
import com.streamnext.app.player.VideoEnhancementPreferences
import com.streamnext.app.player.VideoResolutionPreference
import com.streamnext.app.player.VSyncMemcSurfaceView
import com.streamnext.app.player.VSyncPhasePacer
import com.streamnext.app.player.VSyncMemcTelemetry
import com.streamnext.app.player.StreamResolutionBus
import com.streamnext.app.player.VSyncMemcTelemetryBus
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.ui.components.LivePlayerTrackOption
import com.streamnext.app.ui.components.PlaybackEngineSelectorOverlay
import com.streamnext.app.ui.components.PlayerQuickTrackExtractor
import com.streamnext.app.ui.components.PlayerQuickTracksSheet
import com.streamnext.app.ui.components.QuickTrackTab
import com.streamnext.app.ui.components.isTelevisionDevice
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.ui.theme.AmberAccent
import com.streamnext.app.ui.theme.EmeraldAccent
import com.streamnext.app.ui.viewmodel.ActivePlaybackSession
import androidx.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NativePlayerScreen(
    session: ActivePlaybackSession,
    onClose: () -> Unit,
    onBookmarkClick: () -> Unit,
    onNextEpisode: (() -> Unit)? = null,
    onSelectEpisode: ((ExtractedEpisode, Int) -> Unit)? = null,
    isResolvingNextEpisode: Boolean = false,
    onRefreshStreams: (suspend () -> Boolean)? = null,
    isRefreshingStreams: Boolean = false,
    aiRecoveryState: PlaybackAiUiState = PlaybackAiUiState.Idle,
    onTriggerAiRecovery: ((failedUrl: String, errorReason: String, httpCode: Int) -> Unit)? = null,
    isMinimized: Boolean = false,
    onMinimize: (() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    onPlaybackProgress: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
    onSaveToPersonalServer: ((title: String, detailUrl: String, streamUrl: String, posterUrl: String, mediaType: MediaType) -> Unit)? = null,
    onOpenInInternalWebPlayer: ((url: String, title: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val isTv = remember(context) { isTelevisionDevice(context) }
    val coroutineScope = rememberCoroutineScope()
    val initialOrientation = remember(context) {
        context.findActivity()?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    // Enter true immersive fullscreen (+ landscape on phones) while expanded; restore bars/orientation when minimized or closed
    DisposableEffect(context, hostView, isTv, isMinimized) {
        val activity = context.findActivity()
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, hostView) }
        if (!isMinimized) {
            insetsController?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController?.hide(WindowInsetsCompat.Type.systemBars())
            if (activity != null && !isTv) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            if (activity != null && !isTv) {
                activity.requestedOrientation = initialOrientation
            }
        }

        onDispose {
            if (!isMinimized) {
                insetsController?.show(WindowInsetsCompat.Type.systemBars())
                if (activity != null && !isTv) {
                    activity.requestedOrientation = initialOrientation
                }
            }
        }
    }

    val episodeSessionKey = "${session.detailUrl}|${session.currentEpisodeIndex}|${session.title}"
    var hasRefreshedSessionStreams by remember(episodeSessionKey) { mutableStateOf(false) }
    var failedDirectUrls by remember(episodeSessionKey) { mutableStateOf(emptySet<String>()) }
    var discardedStreamReasons by remember(episodeSessionKey) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var activeLanguageDecision by remember(episodeSessionKey) { mutableStateOf<TrackLanguageDecision?>(null) }
    var userSeekedNearEnd by remember(episodeSessionKey) { mutableStateOf(false) }
    var engineMode by remember(episodeSessionKey) { mutableStateOf(PlaybackEngineMode.AUTO_CASCADE) }
    var hasEscalatedToDeepNative by remember(episodeSessionKey) { mutableStateOf(false) }
    var autoRetryRounds by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var showEngineOverlay by remember(episodeSessionKey) { mutableStateOf(false) }
    var isTestingServers by remember(episodeSessionKey) { mutableStateOf(false) }
    var serverDiagnostics by remember(episodeSessionKey) { mutableStateOf<Map<String, StreamDiagnosticResult>>(emptyMap()) }
    var hasAutoTriggeredAiRecovery by remember(episodeSessionKey) { mutableStateOf(false) }
    val shieldState by ProtectionShieldManager.stateFlow.collectAsStateWithLifecycle()

    DisposableEffect(episodeSessionKey) {
        onDispose {
            ProtectionShieldManager.clearAllTemporaryBypasses()
        }
    }

    val safeCurrentStream = session.streams.getOrNull(0)
    if (safeCurrentStream == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    text = "Sin enlaces de video disponibles para ${session.title}.",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
                if (onRefreshStreams != null) {
                    // Antes esta pantalla era un callejón sin salida: si la
                    // extracción inicial volvía vacía no había forma de reintentar.
                    Button(onClick = {
                        coroutineScope.launch { runCatching { onRefreshStreams() } }
                    }) {
                        Text("Reintentar")
                    }
                }
                Button(onClick = onClose) {
                    Text("Volver")
                }
            }
        }
        return
    }

    var selectedStreamIndex by remember(episodeSessionKey) {
        mutableIntStateOf(session.initialStreamIndex.coerceIn(0, session.streams.lastIndex))
    }
    var attemptedStreamIndices by remember(episodeSessionKey) {
        mutableStateOf(setOf(session.initialStreamIndex.coerceIn(0, session.streams.lastIndex)))
    }
    var lastObservedStreams by remember(episodeSessionKey) { mutableStateOf(session.streams) }
    var isCurrentUrlReadyForPromotion by remember(episodeSessionKey) { mutableStateOf(false) }
    var refreshAdoptionNonce by remember(episodeSessionKey) { mutableIntStateOf(0) }
    if (session.streams != lastObservedStreams) {
        val selection = PlaybackOptionRouter.selectStreamIndexAfterSessionUpdate(
            previousStreams = lastObservedStreams,
            newStreams = session.streams,
            previousSelectedIndex = selectedStreamIndex,
            failedDirectUrls = failedDirectUrls,
            discardedUrls = discardedStreamReasons.keys,
            isCurrentUrlReadyForPromotion = isCurrentUrlReadyForPromotion,
            initialStreamIndex = session.initialStreamIndex
        )
        selectedStreamIndex = selection.selectedIndex
        if (selection.resetPlaybackAttempt) {
            attemptedStreamIndices = setOf(selection.selectedIndex)
            refreshAdoptionNonce++
        } else {
            attemptedStreamIndices = attemptedStreamIndices + selection.selectedIndex
        }
        lastObservedStreams = session.streams
    }

    val currentStream = session.streams.getOrNull(selectedStreamIndex) ?: safeCurrentStream
    val activeStreamKey = "$episodeSessionKey|$selectedStreamIndex|${currentStream.url}"

    var demotedToEmbedUrls by remember(episodeSessionKey) { mutableStateOf(emptySet<String>()) }
    var hasRetriedUserEmbedDeepNative by remember(activeStreamKey) { mutableStateOf(false) }
    var deepNativeAlternateUa by remember(activeStreamKey) { mutableStateOf(false) }
    var userManuallySelectedStreamIndex by remember(episodeSessionKey) {
        mutableStateOf<Int?>(if (session.initialStreamIndex > 0) session.initialStreamIndex else null)
    }

    val bestDeepNativeTargetUrl = remember(session, selectedStreamIndex, failedDirectUrls) {
        PlaybackOptionRouter.resolveBestDeepNativeTargetUrl(
            streams = session.streams,
            selectedStreamIndex = selectedStreamIndex,
            failedDirectUrls = failedDirectUrls,
            detailUrl = session.detailUrl
        )
    }

    var autoAdvancedForEpisode by remember(episodeSessionKey) { mutableStateOf(false) }
    // v1.4 estilo Netflix: al terminar el episodio no salta al instante;
    // muestra una tarjeta con cuenta regresiva de 8 s para ver el siguiente
    // o cancelarlo (ver overlay "Siguiente episodio" más abajo).
    var nextEpisodeCountdown by remember(episodeSessionKey) { mutableStateOf(false) }
    LaunchedEffect(nextEpisodeCountdown) {
        if (nextEpisodeCountdown) {
            kotlinx.coroutines.delay(8_000L)
            if (nextEpisodeCountdown) {
                nextEpisodeCountdown = false
                onNextEpisode?.invoke()
            }
        }
    }

    var capturedDirectUrl by remember(activeStreamKey) {
        mutableStateOf(
            if (currentStream.isDirectMedia && currentStream.url !in demotedToEmbedUrls) {
                MediaUrlSanitizer.sanitizeMediaUrl(currentStream.url)
            } else {
                null
            }
        )
    }
    var capturedFallbackUrls by remember(activeStreamKey) {
        mutableStateOf<List<String>>(emptyList())
    }
    var capturedHeadersByUrl by remember(activeStreamKey) {
        mutableStateOf<Map<String, Map<String, String>>>(emptyMap())
    }
    var capturedSubtitlesByUrl by remember(activeStreamKey) {
        mutableStateOf<Map<String, List<com.streamnext.app.data.model.ExtractedSubtitle>>>(emptyMap())
    }
    var verifiedMimeByUrl by remember(activeStreamKey) {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var forcedMimeType by remember(activeStreamKey) {
        mutableStateOf<String?>(null)
    }
    var triedMimeTypes by remember(activeStreamKey, capturedDirectUrl) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var headerVariant by remember(activeStreamKey) {
        mutableIntStateOf(0) // 0 = full Referer+Origin, 1 = Referer-only, 2 = alternate UA + Referer, 3 = clean UA, 4 = CDN own-origin Referer+Origin
    }
    var useHttp1ForStream by remember(activeStreamKey) {
        mutableStateOf(false)
    }
    var useLocalProxyForExo by remember(activeStreamKey, capturedDirectUrl, engineMode) {
        mutableStateOf(
            PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = capturedDirectUrl ?: currentStream.url,
                headers = capturedDirectUrl?.let { capturedHeadersByUrl[it] }.orEmpty() + currentStream.customHeaders,
                refererUrl = currentStream.refererUrl,
                mode = engineMode,
                isOffline = session.isOfflinePlayback
            )
        )
    }
    var recoveryAttemptsForUrl by remember(activeStreamKey, capturedDirectUrl) {
        mutableIntStateOf(0)
    }
    var isCurrentUrlReady by remember(
        activeStreamKey,
        capturedDirectUrl,
        headerVariant,
        useHttp1ForStream,
        useLocalProxyForExo,
        forcedMimeType
    ) {
        mutableStateOf(false)
    }
    var useSoftwareWebView by remember(activeStreamKey) {
        mutableStateOf(
            DefaultWebPageFetcher.forceSoftwareWebView ||
                DefaultWebPageFetcher.isSoftwareWebViewRecommended()
        )
    }
    var webViewReloadNonce by remember(activeStreamKey) { mutableIntStateOf(0) }
    var rendererDied by remember(activeStreamKey) { mutableStateOf(false) }
    var playerError by remember(activeStreamKey) { mutableStateOf<String?>(null) }
    var isBuffering by remember(activeStreamKey) { mutableStateOf(true) }
    var liveRecoveryMessage by remember(episodeSessionKey) { mutableStateOf<String?>(null) }
    var isServerPinned by remember(episodeSessionKey) { mutableStateOf(false) }
    var connectionPhase by remember(activeStreamKey) {
        mutableStateOf(
            if (currentStream.isDirectMedia) ServerConnectionPhase.CONNECTING else ServerConnectionPhase.PROBING_EMBED
        )
    }
    var connectionElapsedSec by remember(activeStreamKey) { mutableIntStateOf(0) }
    var snifferPageProgress by remember(activeStreamKey) { mutableIntStateOf(0) }
    var suggestedSpanishStreamIdx by remember(episodeSessionKey) { mutableStateOf<Int?>(null) }
    var dismissedSpanishSuggestion by remember(episodeSessionKey) { mutableStateOf(false) }

    LaunchedEffect(refreshAdoptionNonce) {
        if (refreshAdoptionNonce > 0) {
            playerError = null
            isBuffering = true
            isCurrentUrlReady = false
            isCurrentUrlReadyForPromotion = false
            liveRecoveryMessage = "Reproduciendo fuente alternativa..."
        }
    }

    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            runCatching { HostHealthTracker.init(context) }
            runCatching { com.streamnext.app.core.AppNetworkOptimizer.init(context) }
            runCatching { LocalStreamProxyServer.shared.ensureStarted() }
        }
    }

    // Fullscreen overlay + live settings visibility (toggled on screen tap or D-pad)
    var controlsVisible by remember { mutableStateOf(true) }
    var showServerSelector by remember { mutableStateOf(false) }
    var showQuickTracksSheet by remember { mutableStateOf(false) }
    var quickTracksInitialTab by remember { mutableStateOf(QuickTrackTab.SERVERS) }
    var showSettingsPanel by remember { mutableStateOf(false) }
    var showEpisodesPanel by remember { mutableStateOf(false) }
    var overlayInteractionTick by remember { mutableIntStateOf(0) }

    val perfProfile = remember(context) { DevicePerformanceProfile.fromContext(context) }
    val maxDisplayRefreshHz = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val act = context.findActivity()
                @Suppress("DEPRECATION")
                val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    act?.display
                } else {
                    act?.windowManager?.defaultDisplay
                }
                disp?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f
            }.getOrDefault(60f)
        } else {
            60f
        }
    }

    // Frame interpolation, HDR, Motion Blur, Bloom, FSR Edge, Deblock, Deband & Auto-Quality calibration
    var enhancementConfig by remember(context, perfProfile, session.suggestedResolutionPreference) {
        val loaded = VideoEnhancementPreferences.load(
            context = context,
            maxDisplayRefreshHz = maxDisplayRefreshHz,
            performanceProfile = perfProfile
        )
        val withSuggested = if (session.suggestedResolutionPreference != null) {
            loaded.copy(resolutionPreference = session.suggestedResolutionPreference)
        } else {
            loaded
        }
        val initialCalibrated = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = withSuggested,
            sourceWidth = 0,
            sourceHeight = 0,
            sourceBitrateBps = 0,
            isLowEnd = perfProfile.isLowEnd,
            contentTitle = session.title,
            sourceName = session.sourceName,
            streamLabel = currentStream.label
        ).config
        mutableStateOf(initialCalibrated)
    }

    LaunchedEffect(enhancementConfig.hdrColorConfig) {
        ColorToneManager.updateLiveColorConfig(enhancementConfig.hdrColorConfig)
    }

    val streamNextPrefsEarly = remember { com.streamnext.app.features.StreamNextPreferences.get(context) }
    var forcedQualityState by remember { mutableStateOf(streamNextPrefsEarly.forcedQuality) }

    // 5A: calidad forzada elegida por el usuario (AUTO = comportamiento normal).
    // Se aplica sobre enhancementConfig para reutilizar el pipeline de
    // restricciones de track existente; no se persiste en el perfil visual.
    LaunchedEffect(forcedQualityState) {
        val forced = VideoResolutionPreference.entries.firstOrNull { it.name == forcedQualityState }
        if (forced != null && enhancementConfig.resolutionPreference != forced) {
            enhancementConfig = enhancementConfig.copy(resolutionPreference = forced)
        }
    }

    LaunchedEffect(session.suggestedResolutionPreference) {
        val suggested = session.suggestedResolutionPreference
        if (suggested != null) {
            if (enhancementConfig.resolutionPreference != suggested) {
                enhancementConfig = enhancementConfig.copy(resolutionPreference = suggested)
            }
            // Sin persistir: la sugerencia del servidor aplica solo a ESTE stream.
            // Antes quedaba guardada y bajaba la calidad de todo lo demás
            // (fuente principal de "se ve pixelado" en sesiones siguientes).
        }
    }
    var glHealthState by remember(episodeSessionKey) {
        mutableStateOf(GlEffectHealthState())
    }
    var glEffectsRuntimeNote by remember(episodeSessionKey) { mutableStateOf<String?>(null) }
    var resumePositionMs by remember(episodeSessionKey) { mutableLongStateOf(session.initialPositionMs.coerceAtLeast(0L)) }

    // Live ExoPlayer telemetry & seekbar state (sourceFrameRate declared before display-refresh sync)
    var isPlaying by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var lastHealthyPositionMs by remember(episodeSessionKey) { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableFloatStateOf(0f) }
    var sourceVideoWidth by remember(activeStreamKey) { mutableIntStateOf(0) }
    var sourceVideoHeight by remember(activeStreamKey) { mutableIntStateOf(0) }
    var sourcePixelRatio by remember(activeStreamKey) { mutableFloatStateOf(1.0f) }
    var sourceFrameRate by remember(activeStreamKey) { mutableFloatStateOf(0f) }
    var sourceVideoBitrateBps by remember(activeStreamKey) { mutableIntStateOf(0) }
    var activeExoPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var liveAudioOptions by remember(activeStreamKey) { mutableStateOf<List<LivePlayerTrackOption>>(emptyList()) }
    var liveSubtitleOptions by remember(activeStreamKey) { mutableStateOf<List<LivePlayerTrackOption>>(emptyList()) }
    var activeSubtitleCues by remember(activeStreamKey) { mutableStateOf<List<Cue>>(emptyList()) }
    var userDisabledSubtitles by remember(episodeSessionKey) { mutableStateOf(false) }

    // Funciones 3A/4A/5A: preferencias unificadas (subtítulos, saltos, calidad forzada).
    val streamNextPrefs = remember { com.streamnext.app.features.StreamNextPreferences.get(context) }
    var subtitleTextScaleState by remember { mutableFloatStateOf(streamNextPrefs.subtitleTextScale) }
    var subtitleDelayMsState by remember { mutableLongStateOf(streamNextPrefs.subtitleDelayMs) }
    var skipIntroModeState by remember { mutableStateOf(streamNextPrefs.skipIntroMode) }
    var skipOutroEnabledState by remember { mutableStateOf(streamNextPrefs.skipOutroEnabled) }
    var pendingNegativeDelayCues by remember(activeStreamKey) { mutableStateOf<List<Cue>?>(null) }
    val learnedSkipMarkers = remember { com.streamnext.app.features.LearnedSkipMarkers.get(context) }
    var learnedIntroSegment by remember(session.title, session.subtitle) {
        mutableStateOf(learnedSkipMarkers.loadIntro(session.title))
    }
    var dismissedSkipSegmentEndMs by remember(activeStreamKey) { mutableLongStateOf(-1L) }
    var vsyncMemcFailed by remember(episodeSessionKey) { mutableStateOf(false) }
    var memcFailureRetries by remember(episodeSessionKey) { mutableIntStateOf(0) }
    val useVSyncMemc = enhancementConfig.frameInterpolation != FrameInterpolationMode.OFF && !vsyncMemcFailed
    // Reintento automático tras un fallo del motor: recrea la superficie MEMC
    // (antes un solo error apagaba la interpolación para todo el episodio).
    LaunchedEffect(vsyncMemcFailed) {
        if (vsyncMemcFailed && memcFailureRetries < 2) {
            memcFailureRetries++
            kotlinx.coroutines.delay(1_500L)
            vsyncMemcFailed = false
        }
    }
    val vsyncTelemetry by VSyncMemcTelemetryBus.state.collectAsStateWithLifecycle()

    DisposableEffect(useVSyncMemc) {
        if (!useVSyncMemc) {
            VSyncMemcTelemetryBus.reset()
        }
        onDispose {
            VSyncMemcTelemetryBus.reset()
        }
    }

    // Sync Android display refresh rate (1 Mid / 2 Mid / 60 / 90 / 120 / 144 Hz) to selected interpolation target
    DisposableEffect(context, enhancementConfig.frameInterpolation, sourceFrameRate, isMinimized) {
        val activity = context.findActivity()
        val window = activity?.window
        val effectiveFps = if (isMinimized || enhancementConfig.frameInterpolation == FrameInterpolationMode.OFF) {
            0
        } else {
            VideoEnhancementMath.computeEffectiveOutputFps(
                sourceFps = sourceFrameRate,
                mode = enhancementConfig.frameInterpolation
            )
        }
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                @Suppress("DEPRECATION")
                val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    activity.display
                } else {
                    activity.windowManager.defaultDisplay
                }
                if (display != null) {
                    val currentMode = display.mode
                    val candidates = display.supportedModes.map { m ->
                        DisplayModeCandidate(
                            modeId = m.modeId,
                            physicalWidth = m.physicalWidth,
                            physicalHeight = m.physicalHeight,
                            refreshRate = m.refreshRate
                        )
                    }
                    val sameResMaxHz = candidates
                        .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                        .maxOfOrNull { it.refreshRate }
                        ?: candidates.maxOfOrNull { it.refreshRate }
                        ?: 60f
                    // Objetivo honesto: el FPS efectivo del modo elegido, NUNCA
                    // más Hz de los que este panel/resolución puede dar. Antes
                    // los modos 2x/3x forzaban 120 Hz en paneles ≥115 Hz aunque
                    // el efectivo fuera 48/72 (24p→2x debe pedir 48, no 120):
                    // el panel cambiaba de modo para nada o ni cambiaba.
                    // Modos exactos (2x/3x): si el panel admite un múltiplo limpio
                    // mayor (30p@120Hz -> 4 rebanadas), se sincroniza a ese refresco
                    // en vez de bloquear el panel en el múltiplo mínimo (60 Hz).
                    val panelSyncFps = if (enhancementConfig.frameInterpolation.exactMidFrames > 0 && sourceFrameRate > 1f) {
                        maxOf(
                            effectiveFps.toFloat(),
                            VSyncPhasePacer.cleanPanelMultipleOutputHz(
                                sourceFps = sourceFrameRate,
                                exactMidFrames = enhancementConfig.frameInterpolation.exactMidFrames,
                                panelHz = sameResMaxHz
                            )
                        )
                    } else {
                        effectiveFps.toFloat()
                    }
                    val displaySyncTargetHz = when {
                        effectiveFps <= 0 -> 0
                        else -> {
                            // Modo REAL de esta resolución: el menor >= objetivo.
                            // Pedir 72 Hz (24p×3) en panel 60/120 fijaba la ventana
                            // en 60 (escalera); ahora va a 120 y el pacer emite 72
                            // fraccional parejo. Sin modos de la resolución, escalera.
                            val sameResRates = candidates
                                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                                .map { it.refreshRate }
                            VSyncPhasePacer.panelHzForTarget(panelSyncFps, sameResRates)
                                .takeIf { it > 0f }
                                ?.roundToInt()
                                ?: VideoEnhancementMath.clampToSupportedHz(
                                    panelSyncFps,
                                    sameResMaxHz
                                ).roundToInt()
                        }
                    }
                    val chosenId = VideoEnhancementMath.selectPreferredDisplayModeId(
                        candidates = candidates,
                        currentWidth = currentMode.physicalWidth,
                        currentHeight = currentMode.physicalHeight,
                        targetHz = displaySyncTargetHz
                    )
                    val lp = window.attributes
                    lp.preferredDisplayModeId = chosenId ?: 0
                    lp.preferredRefreshRate = if (displaySyncTargetHz > 0) displaySyncTargetHz.toFloat() else 0f
                    window.attributes = lp
                }
            }
        }
        onDispose {
            if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    val lp = window.attributes
                    if (lp.preferredDisplayModeId != 0 || lp.preferredRefreshRate != 0f) {
                        lp.preferredDisplayModeId = 0
                        lp.preferredRefreshRate = 0f
                        window.attributes = lp
                    }
                }
            }
        }
    }

    // Player ergonomic utilities: touch screen lock, sleep timer, 0ms before/after compare & swipe HUD
    var isScreenLocked by remember { mutableStateOf(false) }
    var showUnlockPrompt by remember { mutableStateOf(false) }
    var sleepTimerRemainingSec by remember { mutableStateOf<Int?>(null) }
    var sleepTimerFinishedBanner by remember { mutableStateOf(false) }
    var isCompareOriginalActive by remember { mutableStateOf(false) }
    var autoCalibrationSummary by remember(episodeSessionKey) {
        mutableStateOf(
            VideoEnhancementMath.computeAutoVisualCalibration(
                baseConfig = enhancementConfig,
                sourceWidth = 0,
                sourceHeight = 0,
                sourceBitrateBps = 0,
                isLowEnd = perfProfile.isLowEnd,
                contentTitle = session.title,
                sourceName = session.sourceName,
                streamLabel = currentStream.label
            ).summaryLabel
        )
    }
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureHudPercent by remember { mutableIntStateOf(0) }
    var gestureHudIsBrightness by remember { mutableStateOf(true) }
    var gestureHudTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(enhancementConfig) {
        LiveVideoEnhancementManager.syncFromConfig(enhancementConfig)
    }
    // El auto-calibrado se aplica UNA sola vez por stream (cuando ya hay
    // metadatos reales). Antes se re-aplicaba en cada cambio de bitrate/resolución
    // ABR y en cada cambio de configuración con auto=true: pisaba en silencio el
    // DLSS/Deblock/Deband/saturación que el usuario acababa de ajustar, por eso
    // las opciones de calidad se sentían "muertas". Ahora calibra al inicio y
    // luego respeta lo manual; se puede recalibrar con el botón del panel.
    var autoCalibratedStreamKey by remember(episodeSessionKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(
        enhancementConfig.autoQualityCalibration,
        sourceVideoWidth,
        sourceVideoHeight,
        sourceVideoBitrateBps,
        currentStream.label,
        session.title,
        session.sourceName,
        perfProfile.isLowEnd
    ) {
        val result = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = enhancementConfig,
            sourceWidth = sourceVideoWidth,
            sourceHeight = sourceVideoHeight,
            sourceBitrateBps = sourceVideoBitrateBps,
            isLowEnd = perfProfile.isLowEnd,
            contentTitle = session.title,
            sourceName = session.sourceName,
            streamLabel = currentStream.label
        )
        autoCalibrationSummary = result.summaryLabel
        val streamKey = "${session.title}|${currentStream.label}|${currentStream.url}"
        val hasRealMetadata = sourceVideoWidth > 0 && sourceVideoHeight > 0
        if (enhancementConfig.autoQualityCalibration && enhancementConfig != result.config &&
            hasRealMetadata && autoCalibratedStreamKey != streamKey
        ) {
            autoCalibratedStreamKey = streamKey
            ColorToneManager.updateLiveColorConfig(result.config.hdrColorConfig)
            LiveVideoEnhancementManager.syncFromConfig(result.config)
            enhancementConfig = result.config
        }
    }
    // Velocidad de reproducción EN VIVO: antes solo se aplicaba en prepare() y
    // los chips 0.75/1/1.25/1.5x no hacían nada visible hasta reiniciar el player.
    LaunchedEffect(enhancementConfig.playbackSpeed, activeExoPlayer) {
        runCatching {
            activeExoPlayer?.setPlaybackSpeed(enhancementConfig.playbackSpeed)
        }
    }
    LaunchedEffect(isCompareOriginalActive) {
        LiveVideoEnhancementManager.setBypassPreview(isCompareOriginalActive)
    }
    DisposableEffect(Unit) {
        onDispose {
            LiveVideoEnhancementManager.setBypassPreview(false)
        }
    }
    LaunchedEffect(isScreenLocked, showUnlockPrompt) {
        if (isScreenLocked && showUnlockPrompt) {
            delay(3500L)
            showUnlockPrompt = false
        }
    }
    LaunchedEffect(gestureHudTick) {
        if (gestureHudLabel != null) {
            delay(1100L)
            gestureHudLabel = null
        }
    }
    LaunchedEffect(sleepTimerRemainingSec != null) {
        while (sleepTimerRemainingSec != null) {
            delay(1000L)
            val currentRem = sleepTimerRemainingSec ?: break
            if (currentRem <= 1) {
                sleepTimerRemainingSec = null
                activeExoPlayer?.pause()
                sleepTimerFinishedBanner = true
                controlsVisible = true
                break
            } else {
                sleepTimerRemainingSec = currentRem - 1
            }
        }
    }

    val playPauseFocusRequester = remember { FocusRequester() }

    BackHandler(enabled = !isMinimized) {
        when {
            isScreenLocked -> showUnlockPrompt = true
            showEngineOverlay -> showEngineOverlay = false
            showQuickTracksSheet -> showQuickTracksSheet = false
            showSettingsPanel -> showSettingsPanel = false
            showEpisodesPanel -> showEpisodesPanel = false
            showServerSelector -> showServerSelector = false
            controlsVisible && isTv && activeDirectUrlVisible(capturedDirectUrl) -> controlsVisible = false
            isTv -> onClose()
            onMinimize != null -> onMinimize()
            else -> onClose()
        }
    }

    val okHttpClientH2 = remember {
        DefaultWebPageFetcher.getOrCreateSharedStreamingClient(useHttp1Only = false)
    }
    val okHttpClientH1 = remember {
        DefaultWebPageFetcher.getOrCreateSharedStreamingClient(useHttp1Only = true)
    }
    var isDeviceOnline by remember { mutableStateOf(DefaultWebPageFetcher.isNetworkConnected(context)) }
    var networkRecoveryNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(context) {
        DefaultWebPageFetcher.observeNetworkAvailability(context).collect { available ->
            val wasOffline = !isDeviceOnline
            isDeviceOnline = available
            if (available && wasOffline) {
                playerError = null
                isBuffering = true
                networkRecoveryNonce++
                webViewReloadNonce++
            }
        }
    }

    fun touchOverlay() {
        overlayInteractionTick++
    }

    fun formatPlaybackExceptionReason(error: PlaybackException): String {
        if (hasCauseInChain<UnknownHostException>(error)) {
            return if (!DefaultWebPageFetcher.isNetworkConnected(context)) {
                "Sin conexión a Internet. Conecta Wi-Fi o datos móviles para reanudar la reproducción."
            } else {
                "No se pudo resolver la dirección DNS del servidor de video."
            }
        }
        if (hasCauseInChain<SSLHandshakeException>(error)) {
            return "Error de certificado SSL al conectar con el servidor de video."
        }
        if (hasCauseInChain<SocketTimeoutException>(error)) {
            return "Tiempo de espera agotado al conectar con el servidor de video."
        }
        val httpError = findCauseInChain<HttpDataSource.InvalidResponseCodeException>(error)
        if (httpError != null) {
            return "El servidor rechazó la solicitud del video (HTTP ${httpError.responseCode})."
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                "Error de conexión con el servidor de video."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "El servidor tardó demasiado en responder."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                "El servidor rechazó la solicitud del video."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
                "Formato de transmisión no compatible en este servidor."
            else -> "Ningún servidor disponible pudo reproducir el video (${error.errorCodeName})."
        }
    }

    fun registerCapturedEmbedUrl(
        rawUrl: String,
        headers: Map<String, String>,
        baseUrl: String,
        trustMimeVerified: Boolean = false,
        verifiedMimeHint: String? = null,
        persistCacheForCurrentStream: Boolean = true
    ) {
        val clean = VideoStreamExtractor.cleanMediaUrl(rawUrl, baseUrl)
        if (!clean.startsWith("http", ignoreCase = true) ||
            (!trustMimeVerified && !isSniffedMediaUrl(clean)) ||
            AdBlockerRules.isBlockedUrl(clean) ||
            VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(clean) ||
            clean in failedDirectUrls
        ) {
            return
        }
        coroutineScope.launch(Dispatchers.IO) {
            runCatching {
                CookieManager.getInstance().flush()
                val rawCapturedCookie = entriesIgnoreCaseGet(headers, "Cookie")
                if (rawCapturedCookie.isNotBlank()) {
                    SessionCookieJar.importCookiesFromHeader(clean, rawCapturedCookie)
                    if (baseUrl.startsWith("http", ignoreCase = true)) {
                        SessionCookieJar.importCookiesFromHeader(baseUrl, rawCapturedCookie)
                    }
                }
                SessionCookieJar.importCookiesFromWebView(clean)
                if (baseUrl.startsWith("http", ignoreCase = true)) {
                    SessionCookieJar.importCookiesFromWebView(baseUrl)
                }
                if (currentStream.refererUrl.startsWith("http", ignoreCase = true)) {
                    SessionCookieJar.importCookiesFromWebView(currentStream.refererUrl)
                }
            }
        }
        if (headers.isNotEmpty()) {
            capturedHeadersByUrl = capturedHeadersByUrl + (clean to headers)
        }
        if (!verifiedMimeHint.isNullOrBlank()) {
            verifiedMimeByUrl = verifiedMimeByUrl + (clean to verifiedMimeHint)
        }
        val combined = (capturedFallbackUrls + clean).distinct()
            .filter { it !in failedDirectUrls }
            .sortedByDescending { VideoStreamExtractor.streamPriorityScore(it) + if (it in verifiedMimeByUrl) 50 else 0 }
        capturedFallbackUrls = combined
        if (capturedDirectUrl == null) {
            val best = combined.firstOrNull() ?: clean
            forcedMimeType = verifiedMimeByUrl[best]
            triedMimeTypes = emptySet()
            headerVariant = 0
            useHttp1ForStream = false
            useLocalProxyForExo = PlaybackOptionRouter.shouldPreferLocalProxyFirst(
                url = best,
                headers = capturedHeadersByUrl[best].orEmpty() + currentStream.customHeaders,
                refererUrl = currentStream.refererUrl,
                mode = engineMode,
                isOffline = session.isOfflinePlayback
            )
            recoveryAttemptsForUrl = 0
            isCurrentUrlReady = false
            capturedDirectUrl = best
            isBuffering = true
            if (persistCacheForCurrentStream && !currentStream.isDirectMedia && currentStream.url.startsWith("http", ignoreCase = true)) {
                ResolvedStreamCache.put(
                    currentStream.url,
                    listOf(
                        com.streamnext.app.data.model.ExtractedStream(
                            label = "${currentStream.label} · Directo",
                            url = best,
                            isDirectMedia = true,
                            refererUrl = baseUrl.ifBlank { currentStream.refererUrl },
                            originUrl = currentStream.originUrl,
                            userAgent = currentStream.userAgent,
                            subtitleTracks = currentStream.subtitleTracks
                        )
                    )
                )
            }
        }
    }

    fun selectPlaybackOption(idx: Int) {
        val safeIdx = idx.coerceIn(0, session.streams.lastIndex)
        val chosen = session.streams.getOrNull(safeIdx) ?: return
        val savedPos = maxOf(
            activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L,
            lastHealthyPositionMs,
            currentPosMs
        )
        resumePositionMs = savedPos
        failedDirectUrls = failedDirectUrls - chosen.url
        discardedStreamReasons = discardedStreamReasons - chosen.url
        demotedToEmbedUrls = demotedToEmbedUrls - chosen.url
        autoRetryRounds = 0
        hasEscalatedToDeepNative = false
        forcedMimeType = null
        triedMimeTypes = emptySet()
        headerVariant = 0
        useHttp1ForStream = false
        val startInDeepNative = PlaybackOptionRouter.shouldStartOptionInDeepNative(
            chosenStream = chosen,
            currentEngineMode = engineMode,
            isOffline = session.isOfflinePlayback
        )
        useLocalProxyForExo = startInDeepNative || PlaybackOptionRouter.shouldPreferLocalProxyFirst(
            url = chosen.url,
            headers = chosen.customHeaders,
            refererUrl = chosen.refererUrl,
            mode = engineMode,
            isOffline = session.isOfflinePlayback
        )
        recoveryAttemptsForUrl = 0
        isCurrentUrlReady = false
        playerError = null
        liveRecoveryMessage = if (startInDeepNative) {
            "Extractor Nativo Profundo · ${chosen.label}..."
        } else {
            "Conectando con ${chosen.label}..."
        }
        userManuallySelectedStreamIndex = safeIdx
        attemptedStreamIndices = attemptedStreamIndices + safeIdx
        selectedStreamIndex = safeIdx
        webViewReloadNonce++
        isBuffering = true
    }

    /**
     * Rondas extra automáticas al agotar los servidores sin respuesta: los embeds que
     * fallaron una vez por timeout/intersticial suelen funcionar al reintentarlos con
     * el otro User-Agent (desktop↔móvil) y en modo profundo, así que antes de mostrar
     * el error terminal se dan hasta 2 rondas completas más por otros servidores.
     * Los directos que ya fallaron duro se quedan fuera (no se reintentan enlaces muertos).
     * Devuelve true si la reproducción continúa con otro servidor.
     */
    fun tryAutoRetryRound(resumeClockSuffix: String): Boolean {
        if (session.isOfflinePlayback || autoRetryRounds >= 2 || session.streams.size < 2) return false
        val directUrls = session.streams.filter { it.isDirectMedia }.map { it.url }.toSet()
        failedDirectUrls = failedDirectUrls.intersect(directUrls)
        capturedFallbackUrls = emptyList()
        val ordered = session.streams.indices
            .filter { idx -> idx != selectedStreamIndex && session.streams[idx].url !in failedDirectUrls }
            .sortedWith(
                compareByDescending<Int> {
                    NativeMediaIntegrityGuard.classifyStreamLanguage(session.streams[it]).rank
                }.thenBy { kotlin.math.abs(it - selectedStreamIndex) }
            )
        if (ordered.isEmpty()) return false
        val pick = ordered.getOrNull(autoRetryRounds.coerceAtMost(ordered.lastIndex)) ?: return false
        autoRetryRounds += 1
        attemptedStreamIndices = setOf(pick)
        selectedStreamIndex = pick
        deepNativeAlternateUa = !deepNativeAlternateUa
        hasRetriedUserEmbedDeepNative = false
        forcedMimeType = null
        triedMimeTypes = emptySet()
        headerVariant = 0
        useHttp1ForStream = false
        recoveryAttemptsForUrl = 0
        isCurrentUrlReady = false
        capturedDirectUrl = null
        playerError = null
        isBuffering = true
        val roundLabel = if (autoRetryRounds >= 2) "Nivel 3 · " else ""
        liveRecoveryMessage = "${roundLabel}Reintentando otros servidores (ronda $autoRetryRounds)..."
        webViewReloadNonce++
        return true
    }

    fun advanceToNextServer(failedUrl: String?, errorReason: String, preservePositionMs: Long = -1L) {
        if (isServerPinned) {
            liveRecoveryMessage = null
            isBuffering = false
            connectionPhase = ServerConnectionPhase.PINNED_WAITING
            playerError = "Servidor fijado (${currentStream.label}): $errorReason"
            controlsVisible = true
            return
        }
        if (!failedUrl.isNullOrBlank()) {
            HostHealthTracker.recordFailure(failedUrl)
            ResolvedStreamCache.invalidateUrl(failedUrl)
            discardedStreamReasons = discardedStreamReasons + (failedUrl to errorReason)
        }
        val updatedFailed = if (!failedUrl.isNullOrBlank()) failedDirectUrls + failedUrl else failedDirectUrls
        failedDirectUrls = updatedFailed
        val effectiveResume = when {
            preservePositionMs == 0L -> 0L
            preservePositionMs > 0L -> maxOf(preservePositionMs, lastHealthyPositionMs)
            else -> maxOf(
                resumePositionMs,
                lastHealthyPositionMs,
                runCatching { activeExoPlayer?.currentPosition }.getOrNull()?.coerceAtLeast(0L) ?: 0L,
                currentPosMs
            )
        }
        resumePositionMs = effectiveResume
        if (effectiveResume > 1_000L) {
            lastHealthyPositionMs = effectiveResume
            onPlaybackProgress?.invoke(effectiveResume, durationMs)
        }
        val resumeClockSuffix = if (effectiveResume > 2_000L) {
            " en ${formatPlayerTime(effectiveResume)}"
        } else {
            ""
        }

        val nextCapturedFallback = capturedFallbackUrls.firstOrNull {
            it !in updatedFailed && (isSniffedMediaUrl(it) || it in verifiedMimeByUrl)
        }
        if (nextCapturedFallback != null && nextCapturedFallback != failedUrl) {
            liveRecoveryMessage = if (resumeClockSuffix.isNotEmpty()) {
                "Corte detectado · cambiando a respaldo$resumeClockSuffix..."
            } else {
                "Enlace corrupto omitido · cambiando a respaldo..."
            }
            forcedMimeType = verifiedMimeByUrl[nextCapturedFallback]
            triedMimeTypes = emptySet()
            headerVariant = 0
            useHttp1ForStream = false
            recoveryAttemptsForUrl = 0
            isCurrentUrlReady = false
            capturedDirectUrl = nextCapturedFallback
            playerError = null
            isBuffering = true
            return
        }

        // Priorizar siempre Español > Original + Subtítulos Español > Neutral > Otros al saltar un enlace corrupto
        val nextDirectIdx = session.streams.indices
            .filter { idx ->
                idx !in attemptedStreamIndices &&
                    session.streams[idx].isDirectMedia &&
                    session.streams[idx].url !in updatedFailed
            }
            .maxByOrNull { idx ->
                NativeMediaIntegrityGuard.classifyStreamLanguage(session.streams[idx]).rank
            }
        val nextEmbedIdx = session.streams.indices
            .filter { idx ->
                idx !in attemptedStreamIndices &&
                    !session.streams[idx].isDirectMedia &&
                    session.streams[idx].url !in updatedFailed &&
                    (session.streams[idx].customHeaders["X-Allow-Direct-Page"] == "1" ||
                        !VideoStreamExtractor.isLikelyWebPageNotEmbed(session.streams[idx].url, session.detailUrl))
            }
            .maxByOrNull { idx ->
                NativeMediaIntegrityGuard.classifyStreamLanguage(session.streams[idx]).rank
            }
        val nextIdx = nextDirectIdx ?: nextEmbedIdx

        if (nextIdx != null) {
            val nextStream = session.streams.getOrNull(nextIdx)
            val nextLabel = nextStream?.label ?: "alternativo"
            val langTag = nextStream?.let { NativeMediaIntegrityGuard.classifyStreamLanguage(it).badgeLabel }.orEmpty()
            val prefix = if (resumeClockSuffix.isNotEmpty()) {
                "Corte detectado · cambiando a $nextLabel"
            } else {
                "Enlace dañado omitido · cambiando a $nextLabel"
            }
            liveRecoveryMessage = if (langTag.isNotBlank()) {
                "$prefix ($langTag)$resumeClockSuffix..."
            } else {
                "$prefix$resumeClockSuffix..."
            }
            attemptedStreamIndices = attemptedStreamIndices + nextIdx
            selectedStreamIndex = nextIdx
            playerError = null
            isBuffering = true
        } else if (!hasRefreshedSessionStreams && !session.hasAttemptedRefresh && onRefreshStreams != null) {
            hasRefreshedSessionStreams = true
            liveRecoveryMessage = "Buscando fuente completa (ES / Sub ES) en todas las páginas..."
            isBuffering = true
            playerError = null
            coroutineScope.launch {
                val refreshed = runCatching { onRefreshStreams() }.getOrDefault(false)
                if (!refreshed) {
                    val canEscalateDeepNative = PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                        mode = engineMode,
                        isOffline = session.isOfflinePlayback,
                        hasAutoEscalatedDeepNative = hasEscalatedToDeepNative,
                        bestDeepNativeTargetUrl = bestDeepNativeTargetUrl,
                        stayStrictlyNative = session.stayStrictlyNative
                    )
                    if (canEscalateDeepNative && bestDeepNativeTargetUrl != null) {
                        hasEscalatedToDeepNative = true
                        engineMode = PlaybackEngineMode.EXO_DEEP_NATIVE
                        useLocalProxyForExo = true
                        capturedDirectUrl = null
                        deepNativeAlternateUa = !deepNativeAlternateUa
                        webViewReloadNonce++
                        liveRecoveryMessage = "Nivel 3 · Extractor Nativo Profundo analizando ${currentStream.label}..."
                        isBuffering = true
                        playerError = null
                    } else if (tryAutoRetryRound(resumeClockSuffix)) {
                        // Continúa en ronda extra con otro servidor / otro UA.
                    } else {
                        liveRecoveryMessage = null
                        isBuffering = false
                        playerError = errorReason
                        controlsVisible = true
                    }
                }
            }
        } else {
            val canEscalateDeepNative = PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                mode = engineMode,
                isOffline = session.isOfflinePlayback,
                hasAutoEscalatedDeepNative = hasEscalatedToDeepNative,
                bestDeepNativeTargetUrl = bestDeepNativeTargetUrl,
                stayStrictlyNative = session.stayStrictlyNative
            )
            if (canEscalateDeepNative && bestDeepNativeTargetUrl != null) {
                hasEscalatedToDeepNative = true
                engineMode = PlaybackEngineMode.EXO_DEEP_NATIVE
                useLocalProxyForExo = true
                capturedDirectUrl = null
                deepNativeAlternateUa = !deepNativeAlternateUa
                webViewReloadNonce++
                liveRecoveryMessage = "Nivel 3 · Extractor Nativo Profundo analizando ${currentStream.label}..."
                isBuffering = true
                playerError = null
            } else if (tryAutoRetryRound(resumeClockSuffix)) {
                // Continúa en ronda extra con otro servidor / otro UA.
            } else {
                liveRecoveryMessage = null
                isBuffering = false
                playerError = errorReason
                controlsVisible = true
                if (onTriggerAiRecovery != null &&
                    !hasAutoTriggeredAiRecovery &&
                    shieldState.aiPlaybackRecoveryEnabled &&
                    !session.isOfflinePlayback &&
                    isDeviceOnline
                ) {
                    hasAutoTriggeredAiRecovery = true
                    liveRecoveryMessage = "IA Gemini analizando bloqueo y buscando espejos..."
                    onTriggerAiRecovery(
                        failedUrl ?: currentStream.url,
                        errorReason,
                        0
                    )
                }
            }
        }
    }

    val activeDomainForBypass = remember(currentStream.url, bestDeepNativeTargetUrl, session.detailUrl) {
        bestDeepNativeTargetUrl ?: currentStream.url.ifBlank { session.detailUrl }
    }
    val isCurrentDomainBypassed = remember(shieldState.temporaryBypassDomains, activeDomainForBypass) {
        ProtectionShieldManager.isDomainTemporarilyBypassed(activeDomainForBypass)
    }

    fun toggleCurrentDomainBypass() {
        if (ProtectionShieldManager.isDomainTemporarilyBypassed(activeDomainForBypass)) {
            ProtectionShieldManager.clearTemporaryDomainBypass(activeDomainForBypass)
            liveRecoveryMessage = "Escudo AdBlocker restaurado"
        } else {
            ProtectionShieldManager.enableTemporaryDomainBypass(activeDomainForBypass)
            liveRecoveryMessage = "Modo Seguro 1x activo para este servidor"
        }
        webViewReloadNonce++
    }

    fun launchExternalPlayerNow() {
        val targetUrl = capturedDirectUrl?.takeIf { MediaUrlSanitizer.isValidPlayableUri(it) }
            ?: currentStream.url.takeIf { MediaUrlSanitizer.isValidPlayableUri(it) }
            ?: bestDeepNativeTargetUrl.orEmpty()
        val isDirect = capturedDirectUrl != null || currentStream.isDirectMedia
        ExternalPlayerLauncher.openExternal(
            context = context,
            url = targetUrl,
            title = session.title,
            isDirectMedia = isDirect
        ).onFailure { err ->
            liveRecoveryMessage = err.message ?: "No hay reproductor externo disponible"
        }
    }

    fun runInPlayerLiveDiagnostics() {
        if (isTestingServers || session.streams.isEmpty()) return
        isTestingServers = true
        coroutineScope.launch {
            try {
                val fetcher = DefaultWebPageFetcher(context.applicationContext)
                val results = ServerLiveDiagnostics.probeStreams(session.streams, fetcher)
                serverDiagnostics = results.associateBy { it.streamUrl }
                val firstAliveIdx = session.streams.indexOfFirst { st ->
                    val r = serverDiagnostics[st.url]
                    r?.status == StreamDiagnosticStatus.LIVE_DIRECT || r?.status == StreamDiagnosticStatus.WEB_ONLY
                }
                if (firstAliveIdx >= 0 && firstAliveIdx != selectedStreamIndex && playerError != null) {
                    selectedStreamIndex = firstAliveIdx
                    attemptedStreamIndices = attemptedStreamIndices + firstAliveIdx
                    playerError = null
                    isBuffering = true
                }
            } finally {
                isTestingServers = false
            }
        }
    }

    val activeDirectUrl = capturedDirectUrl?.let { MediaUrlSanitizer.sanitizeMediaUrl(it).ifBlank { it } }

    // Smart 8-12s progress-aware startup connection watchdog:
    // Grants full wait budget + automatic extensions whenever ExoPlayer is actively buffering data,
    // and strictly honors isServerPinned without ever cutting or skipping a working server.
    LaunchedEffect(
        session.isOfflinePlayback,
        isBuffering,
        capturedDirectUrl,
        isCurrentUrlReady,
        selectedStreamIndex,
        useHttp1ForStream,
        useLocalProxyForExo,
        isDeviceOnline,
        playerError,
        isServerPinned,
        networkRecoveryNonce,
        glHealthState,
        useSoftwareWebView,
        forcedMimeType,
        headerVariant
    ) {
        val targetUrl = capturedDirectUrl
        if (!session.isOfflinePlayback && isDeviceOnline && targetUrl != null && isBuffering && !isCurrentUrlReady && playerError == null) {
            val budget = ConnectionStabilityPolicy.computeDirectStartupWait(
                isLowEnd = perfProfile.isLowEnd,
                usingLocalProxy = useLocalProxyForExo,
                usingHttp1 = useHttp1ForStream
            )
            connectionPhase = when {
                isServerPinned -> ServerConnectionPhase.PINNED_WAITING
                useLocalProxyForExo -> ServerConnectionPhase.ESCALATING_PROXY
                useHttp1ForStream -> ServerConnectionPhase.ESCALATING_HTTP1
                else -> ServerConnectionPhase.CONNECTING
            }
            var elapsedMs = 0L
            var allowedMs = budget.baseWaitMs
            var extensionsUsed = 0
            var lastObservedBufferedMs = activeExoPlayer?.totalBufferedDuration?.coerceAtLeast(0L) ?: 0L
            var lastObservedBufferedPosMs = activeExoPlayer?.bufferedPosition?.coerceAtLeast(0L) ?: 0L
            val tickMs = 1_000L

            while (elapsedMs < allowedMs) {
                delay(tickMs)
                elapsedMs += tickMs
                connectionElapsedSec = (elapsedMs / 1_000L).toInt()
                if (!isDeviceOnline || capturedDirectUrl != targetUrl || !isBuffering || isCurrentUrlReady || playerError != null) {
                    return@LaunchedEffect
                }
                val player = activeExoPlayer
                val currentBuffered = player?.totalBufferedDuration?.coerceAtLeast(0L) ?: 0L
                val currentBufferedPos = player?.bufferedPosition?.coerceAtLeast(0L) ?: 0L
                val isActivelyReceivingData = currentBuffered > 0L &&
                    (currentBuffered > lastObservedBufferedMs || currentBufferedPos > lastObservedBufferedPosMs + 250L || currentBufferedPos > resumePositionMs + 500L)
                if (isActivelyReceivingData) {
                    lastObservedBufferedMs = maxOf(lastObservedBufferedMs, currentBuffered)
                    lastObservedBufferedPosMs = maxOf(lastObservedBufferedPosMs, currentBufferedPos)
                    connectionPhase = ServerConnectionPhase.RECEIVING_VIDEO
                    if (extensionsUsed < budget.maxExtensions && (allowedMs - elapsedMs) <= 3_000L) {
                        extensionsUsed += 1
                        allowedMs += budget.extensionOnActivityMs
                    }
                } else if (isServerPinned) {
                    connectionPhase = ServerConnectionPhase.PINNED_WAITING
                    // When pinned, never timeout or auto-switch while still trying to load
                    return@LaunchedEffect
                }
            }

            if (isDeviceOnline && capturedDirectUrl == targetUrl && isBuffering && !isCurrentUrlReady && playerError == null) {
                val player = activeExoPlayer
                val bufferedDurMs = player?.totalBufferedDuration?.coerceAtLeast(0L) ?: 0L
                val stillReceiving = bufferedDurMs > 500L
                if (!ConnectionStabilityPolicy.shouldAutoAdvanceServer(
                        isServerPinned = isServerPinned,
                        isReceivingData = stillReceiving,
                        isCurrentUrlReady = isCurrentUrlReady,
                        isTerminalError = false
                    )
                ) {
                    connectionPhase = if (isServerPinned) ServerConnectionPhase.PINNED_WAITING else ServerConnectionPhase.RECEIVING_VIDEO
                    return@LaunchedEffect
                }
                if (PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                        mode = engineMode,
                        currentlyUsingProxy = useLocalProxyForExo,
                        isOffline = session.isOfflinePlayback,
                        httpCode = 0,
                        isTerminalNotFound = false
                    )
                ) {
                    connectionPhase = ServerConnectionPhase.ESCALATING_PROXY
                    liveRecoveryMessage = "Nivel 2 · Probando vía Proxy Local..."
                    useLocalProxyForExo = true
                    recoveryAttemptsForUrl = 0
                } else if (!useHttp1ForStream && recoveryAttemptsForUrl == 0) {
                    connectionPhase = ServerConnectionPhase.ESCALATING_HTTP1
                    com.streamnext.app.data.extractor.ResilientDns.clearCache()
                    DefaultWebPageFetcher.evictStreamingConnections()
                    recoveryAttemptsForUrl += 1
                    useHttp1ForStream = true
                } else {
                    advanceToNextServer(
                        failedUrl = targetUrl,
                        errorReason = "El servidor ${currentStream.label} tardó demasiado en responder."
                    )
                }
            }
        }
    }

    // Vigilante de PAUSA a mitad de reproducción: el watchdog de arriba solo cubre el
    // arranque (!isCurrentUrlReady). Si tras estar reproduciendo el búfer se vacía y
    // ExoPlayer se queda esperando más de ~8 s sin recibir datos nuevos, este bloque
    // escala (proxy -> HTTP/1.1 -> siguiente servidor) conservando la posición,
    // en vez de dejar la pausa muerta hasta que algo falle por timeout.
    LaunchedEffect(
        session.isOfflinePlayback,
        capturedDirectUrl,
        selectedStreamIndex,
        useLocalProxyForExo,
        useHttp1ForStream,
        isServerPinned,
        isDeviceOnline
    ) {
        val stallTargetUrl = capturedDirectUrl
        if (session.isOfflinePlayback || !isDeviceOnline || stallTargetUrl == null || isServerPinned) return@LaunchedEffect
        var stallTicks = 0
        var lastBufferedPosMs = -1L
        var lastTotalBufferedMs = -1L
        // Anti-congelamiento: video "reproduciendo" con la posición clavada
        // (stall del decoder con búfer por delante). Nudges de seek acotados y,
        // si el frame no vuelve, escalación normal al siguiente nivel/servidor.
        var lastFreezePosMs = -1L
        var freezeTicks = 0
        var freezeEscalations = 0
        while (true) {
            delay(1_000L)
            // Nunca tumbar la app desde el vigilante: cualquier lectura sobre un
            // player en plena liberación/reconstrucción se ignora y se reintenta.
            try {
            if (capturedDirectUrl != stallTargetUrl || !isDeviceOnline || playerError != null) return@LaunchedEffect
            // Solo actuar si el video YA había arrancado (ready) y ahora está bufferando.
            if (!isBuffering || !isCurrentUrlReady) {
                stallTicks = 0
                lastBufferedPosMs = -1L
                lastTotalBufferedMs = -1L
                continue
            }
            val player = activeExoPlayer ?: continue
            // --- Anti-congelamiento de video (posición clavada reproduciendo) ---
            run {
                val freezePos = runCatching { player.currentPosition }.getOrDefault(-1L)
                val freezeDur = runCatching { player.duration }.getOrDefault(-1L)
                val wantsPlay = runCatching { player.playWhenReady }.getOrDefault(false)
                val nearEnd = freezeDur > 0L && freezePos >= freezeDur - 1_500L
                if (isCurrentUrlReady && !isBuffering && wantsPlay && freezePos >= 0L && !nearEnd) {
                    if (freezePos == lastFreezePosMs) {
                        freezeTicks++
                        if (freezeTicks >= 5) {
                            freezeTicks = 0
                            freezeEscalations++
                            if (freezeEscalations <= 2) {
                                runCatching { player.seekTo(freezePos + 1L) }
                            } else {
                                advanceToNextServer(
                                    failedUrl = stallTargetUrl,
                                    errorReason = "El video se congeló en ${currentStream.label} y no volvió a avanzar.",
                                    preservePositionMs = freezePos
                                )
                                return@LaunchedEffect
                            }
                            lastFreezePosMs = -1L
                        }
                    } else {
                        lastFreezePosMs = freezePos
                        freezeTicks = 0
                        freezeEscalations = 0
                    }
                } else {
                    lastFreezePosMs = -1L
                    freezeTicks = 0
                }
            }
            val bufferedPos = runCatching { player.bufferedPosition }.getOrDefault(-1L)
            val totalBuffered = runCatching { player.totalBufferedDuration }.getOrDefault(-1L)
            val currentPos = runCatching { player.currentPosition }.getOrDefault(-1L)
            val aheadMs = if (bufferedPos >= 0L && currentPos >= 0L) (bufferedPos - currentPos).coerceAtLeast(0L) else 0L
            val madeProgress = (lastBufferedPosMs >= 0L && bufferedPos > lastBufferedPosMs + 250L) ||
                (lastTotalBufferedMs >= 0L && totalBuffered > lastTotalBufferedMs + 250L)
            lastBufferedPosMs = bufferedPos
            lastTotalBufferedMs = totalBuffered
            if (madeProgress) {
                stallTicks = 0
                continue
            }
            stallTicks++
            // 8 s sin progreso real de datos con el búfer ya casi vacío = pausa muerta.
            if (stallTicks >= 8 && aheadMs < 3_000L) {
                val savedPos = runCatching { player.currentPosition }.getOrDefault(0L)
                when {
                    !useLocalProxyForExo && PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                        mode = engineMode,
                        currentlyUsingProxy = useLocalProxyForExo,
                        isOffline = session.isOfflinePlayback,
                        httpCode = 0,
                        isTerminalNotFound = false
                    ) -> {
                        liveRecoveryMessage = "La reproducción se pausó · reintentando vía Proxy Local..."
                        useLocalProxyForExo = true
                        recoveryAttemptsForUrl = 0
                    }
                    !useHttp1ForStream -> {
                        liveRecoveryMessage = "La reproducción se pausó · reconectando..."
                        com.streamnext.app.data.extractor.ResilientDns.clearCache()
                        DefaultWebPageFetcher.evictStreamingConnections()
                        useHttp1ForStream = true
                        recoveryAttemptsForUrl += 1
                    }
                    else -> {
                        advanceToNextServer(
                            failedUrl = stallTargetUrl,
                            errorReason = "La reproducción se pausó y el servidor ${currentStream.label} dejó de enviar datos.",
                            preservePositionMs = savedPos
                        )
                    }
                }
                return@LaunchedEffect
            }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Player en transición (liberado/reconstruyéndose): seguir vigilando.
                stallTicks = 0
                lastBufferedPosMs = -1L
                lastTotalBufferedMs = -1L
            }
        }
    }

    // Resolución anticipada del SIGUIENTE servidor mientras se reproduce: si el actual
    // se pausa algún día, el failover encuentra el directo ya resuelto en caché en vez
    // de esperar otros 10-20 s. Solo extrae páginas HTML del embed (no descarga video)
    // y solo con red no medida / Turbo (respeta Ahorro de datos).
    LaunchedEffect(session.detailUrl, selectedStreamIndex, isCurrentUrlReady) {
        if (session.isOfflinePlayback || !isCurrentUrlReady || session.streams.size < 2 || !isDeviceOnline) {
            return@LaunchedEffect
        }
        val allowPrefetch = com.streamnext.app.core.AppNetworkOptimizer
            .currentPolicy(context, perfProfile).allowBackgroundPrefetch
        if (!allowPrefetch) return@LaunchedEffect
        delay(5_000L)
        if (!isCurrentUrlReady || capturedDirectUrl == null) return@LaunchedEffect
        // Compuerta de holgura: solo pre-resolver con búfer por delante de sobra
        // (>=20 s); si va justo, la red/CPU se concentra en lo que suena y se
        // reintenta en el siguiente ciclo del efecto. Con >=60 s se preparan 2.
        val aheadNowMs = runCatching {
            val p = activeExoPlayer ?: return@runCatching -1L
            val buffered = p.bufferedPosition
            val pos = p.currentPosition
            if (buffered >= 0L && pos >= 0L) buffered - pos else -1L
        }.getOrDefault(-1L)
        if (aheadNowMs in 0..<20_000L) return@LaunchedEffect
        val prefetchCount = if (aheadNowMs >= 60_000L || aheadNowMs < 0L) 2 else 1
        val fetcher = DefaultWebPageFetcher(context.applicationContext)
        val extractor = VideoStreamExtractor(fetcher)
        // Foto fija de las opciones (la sesión puede refrescarse mientras tanto).
        val streamsSnapshot = session.streams.toList()
        val nextCandidates = streamsSnapshot.indices
            .filter { idx -> idx != selectedStreamIndex && !streamsSnapshot[idx].isDirectMedia }
            .sortedByDescending { idx ->
                NativeMediaIntegrityGuard.classifyStreamLanguage(streamsSnapshot[idx]).rank
            }
            .take(prefetchCount)
            .mapNotNull { idx -> streamsSnapshot.getOrNull(idx) }
        for (candidate in nextCandidates) {
            if (runCatching { ResolvedStreamCache.get(candidate.url).isNotEmpty() }.getOrDefault(false)) continue
            val resolved = runCatching {
                extractor.resolveSingleEmbedOption(
                    embedUrl = candidate.url,
                    refererUrl = candidate.refererUrl.ifBlank { session.detailUrl },
                    labelPrefix = candidate.label,
                    useDesktopMode = true,
                    rootPageUrl = session.detailUrl
                )
            }.getOrDefault(emptyList())
            val directOnly = resolved.filter { it.isDirectMedia && it.url.startsWith("http", ignoreCase = true) }
            if (directOnly.isNotEmpty()) {
                runCatching { ResolvedStreamCache.put(candidate.url, directOnly) }
            }
        }
    }

    // Auto-hide controls after 5s of uninterrupted playback when settings/server/episodes/quick-tracks sheets are closed
    LaunchedEffect(
        controlsVisible,
        isPlaying,
        showSettingsPanel,
        showQuickTracksSheet,
        showServerSelector,
        showEpisodesPanel,
        playerError,
        activeDirectUrl,
        overlayInteractionTick
    ) {
        if (controlsVisible &&
            activeDirectUrl != null &&
            isPlaying &&
            !isBuffering &&
            !showSettingsPanel &&
            !showQuickTracksSheet &&
            !showServerSelector &&
            !showEpisodesPanel &&
            playerError == null
        ) {
            delay(5000L)
            controlsVisible = false
        }
    }

    // Focus Play/Pause on TV when controls become visible
    LaunchedEffect(controlsVisible, isTv, showSettingsPanel, showQuickTracksSheet) {
        if (controlsVisible && isTv && !showSettingsPanel && !showQuickTracksSheet && activeDirectUrl != null) {
            runCatching { playPauseFocusRequester.requestFocus() }
        }
    }

    // Track playback position & telemetry smoothly + preserve exact second for cut recovery
    LaunchedEffect(activeExoPlayer, activeDirectUrl) {
        val player = activeExoPlayer ?: return@LaunchedEffect
        var lastReportedAtMs = 0L
        while (true) {
            isPlaying = player.isPlaying
            val rawDur = player.duration
            durationMs = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else 0L
            if (!isScrubbing) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                currentPosMs = pos
                if (isPlaying && pos > 1_000L) {
                    lastHealthyPositionMs = pos
                }
            }
            val nowMs = System.currentTimeMillis()
            if (isPlaying && currentPosMs > 2_000L && nowMs - lastReportedAtMs >= 8_000L) {
                lastReportedAtMs = nowMs
                onPlaybackProgress?.invoke(currentPosMs, durationMs)
            }
            player.videoFormat?.let { fmt ->
                if (fmt.width > 0 && fmt.height > 0) {
                    sourceVideoWidth = fmt.width
                    sourceVideoHeight = fmt.height
                }
                if (fmt.frameRate > 1f) {
                    sourceFrameRate = fmt.frameRate
                }
                if (fmt.bitrate > 0) {
                    sourceVideoBitrateBps = fmt.bitrate
                }
            }
            delay(if (controlsVisible) 450L else 950L)
        }
    }

    // Speculative warm-up of next backup direct server after 3s of healthy playback (skipped on low-end / low RAM)
    LaunchedEffect(activeDirectUrl, isCurrentUrlReady, selectedStreamIndex, session.streams.size) {
        if (!isCurrentUrlReady ||
            session.isOfflinePlayback ||
            perfProfile.isLowEnd ||
            DevicePerformanceProfile.isUnderMemoryPressure(context)
        ) {
            return@LaunchedEffect
        }
        delay(3_000L)
        val nextBackup = session.streams.withIndex().firstOrNull { (idx, stream) ->
            idx != selectedStreamIndex &&
                stream.isDirectMedia &&
                stream.url !in failedDirectUrls &&
                stream.url !in discardedStreamReasons &&
                MediaUrlSanitizer.isValidPlayableUri(stream.url)
        }?.value ?: return@LaunchedEffect

        withContext(Dispatchers.IO) {
            runCatching {
                DefaultWebPageFetcher(context).prewarmConnection(
                    url = nextBackup.url,
                    referer = nextBackup.refererUrl
                )
            }
        }
    }

    val rootContainerModifier = if (isMinimized) {
        modifier
            .fillMaxWidth()
            .widthIn(max = 540.dp)
            .height(70.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
            .clickable { onExpand?.invoke() }
            .testTag("mini_player_bar")
    } else {
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_MENU,
                    AndroidKeyEvent.KEYCODE_INFO -> {
                        controlsVisible = true
                        showSettingsPanel = !showSettingsPanel
                        touchOverlay()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        activeExoPlayer?.let { p ->
                            if (p.isPlaying) p.pause() else p.play()
                            controlsVisible = true
                            touchOverlay()
                            true
                        } ?: false
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
                        activeExoPlayer?.let { p ->
                            p.play()
                            controlsVisible = true
                            touchOverlay()
                            true
                        } ?: false
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        activeExoPlayer?.let { p ->
                            p.pause()
                            controlsVisible = true
                            touchOverlay()
                            true
                        } ?: false
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        activeExoPlayer?.let { p ->
                            p.seekTo((p.currentPosition + 10_000L).coerceAtMost(p.duration.coerceAtLeast(0L)))
                            controlsVisible = true
                            touchOverlay()
                            true
                        } ?: false
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> {
                        activeExoPlayer?.let { p ->
                            p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                            controlsVisible = true
                            touchOverlay()
                            true
                        } ?: false
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_UP,
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!controlsVisible && activeDirectUrl != null &&
                            !showSettingsPanel && !showQuickTracksSheet &&
                            !showEpisodesPanel && !showEngineOverlay && !showServerSelector
                        ) {
                            controlsVisible = true
                            touchOverlay()
                            true
                        } else {
                            false
                        }
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    AndroidKeyEvent.KEYCODE_ENTER -> {
                        if (!controlsVisible && activeDirectUrl != null &&
                            !showSettingsPanel && !showQuickTracksSheet &&
                            !showEpisodesPanel && !showEngineOverlay && !showServerSelector
                        ) {
                            controlsVisible = true
                            touchOverlay()
                            true
                        } else {
                            false
                        }
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (!controlsVisible && activeDirectUrl != null) {
                            activeExoPlayer?.let { p ->
                                val target = (p.currentPosition + 10_000L)
                                    .let { t -> if (durationMs > 0) t.coerceAtMost(durationMs) else t }
                                p.seekTo(target)
                            }
                            controlsVisible = true
                            touchOverlay()
                            true
                        } else {
                            false
                        }
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!controlsVisible && activeDirectUrl != null) {
                            activeExoPlayer?.let { p ->
                                p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                            }
                            controlsVisible = true
                            touchOverlay()
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .pointerInput(activeDirectUrl, playerError, isScreenLocked) {
                detectTapGestures(
                    onTap = {
                        if (playerError == null) {
                            if (isScreenLocked) {
                                showUnlockPrompt = !showUnlockPrompt
                            } else {
                                when {
                                    showQuickTracksSheet -> showQuickTracksSheet = false
                                    showSettingsPanel -> showSettingsPanel = false
                                    showEpisodesPanel -> showEpisodesPanel = false
                                    showServerSelector -> showServerSelector = false
                                    else -> controlsVisible = !controlsVisible
                                }
                                touchOverlay()
                            }
                        }
                    }
                )
            }
            .pointerInput(
                activeDirectUrl,
                playerError,
                isScreenLocked,
                showSettingsPanel,
                showQuickTracksSheet,
                showEpisodesPanel,
                showServerSelector,
                showEngineOverlay
            ) {
                if (isScreenLocked || playerError != null || showSettingsPanel || showQuickTracksSheet || showEpisodesPanel || showServerSelector || showEngineOverlay) {
                    return@pointerInput
                }
                var activeZone = 0 // -1 = left brightness, 1 = right volume, 0 = ignore center
                var brightnessFloat = 0.5f
                var volumeFloat = 0.5f
                var maxVol = 15
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val hostActivity = context.findActivity()

                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        val widthPx = size.width.toFloat().coerceAtLeast(1f)
                        val relX = startOffset.x / widthPx
                        activeZone = when {
                            relX <= 0.35f -> -1
                            relX >= 0.65f -> 1
                            else -> 0
                        }
                        if (activeZone == -1) {
                            val currentBright = hostActivity?.window?.attributes?.screenBrightness ?: -1f
                            brightnessFloat = if (currentBright in 0.01f..1.0f) currentBright else 0.55f
                        } else if (activeZone == 1 && audioManager != null) {
                            maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val currVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            volumeFloat = (currVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
                        }
                    },
                    onVerticalDrag = { _, dragAmount ->
                        if (activeZone == 0) return@detectVerticalDragGestures
                        val heightPx = size.height.toFloat().coerceAtLeast(240f)
                        val delta = -dragAmount / (heightPx * 0.65f)
                        if (activeZone == -1) {
                            brightnessFloat = (brightnessFloat + delta).coerceIn(0.05f, 1.0f)
                            hostActivity?.window?.let { win ->
                                runCatching {
                                    val lp = win.attributes
                                    lp.screenBrightness = brightnessFloat
                                    win.attributes = lp
                                }
                            }
                            gestureHudLabel = "Brillo"
                            gestureHudPercent = (brightnessFloat * 100f).roundToInt()
                            gestureHudIsBrightness = true
                            gestureHudTick++
                        } else if (activeZone == 1 && audioManager != null) {
                            volumeFloat = (volumeFloat + delta).coerceIn(0f, 1f)
                            val targetStep = (volumeFloat * maxVol).roundToInt().coerceIn(0, maxVol)
                            runCatching {
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                            }
                            gestureHudLabel = "Volumen"
                            gestureHudPercent = (volumeFloat * 100f).roundToInt()
                            gestureHudIsBrightness = false
                            gestureHudTick++
                        }
                    }
                )
            }
    }

    Box(modifier = rootContainerModifier) {
        val videoSurfaceContainerModifier = if (isMinimized) {
            Modifier
                .align(Alignment.CenterStart)
                .width(118.dp)
                .fillMaxHeight()
                .background(Color.Black)
        } else {
            Modifier.fillMaxSize()
        }

        Box(modifier = videoSurfaceContainerModifier) {
            if (!isDeviceOnline && !session.isOfflinePlayback) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (isMinimized) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = "Sin conexión",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .widthIn(max = 440.dp)
                                .padding(24.dp)
                                .testTag("native_player_offline_card")
                        ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Sin conexión a Internet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Conecta Wi-Fi o datos móviles. La reproducción se reanudará automáticamente en cuanto vuelva la red.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(
                            onClick = {
                                val connected = DefaultWebPageFetcher.isNetworkConnected(context)
                                isDeviceOnline = connected
                                if (connected) {
                                    playerError = null
                                    isBuffering = true
                                    networkRecoveryNonce++
                                    webViewReloadNonce++
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("native_player_offline_retry_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reintentar conexión")
                        }
                        OutlinedButton(
                            onClick = onClose,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                        ) {
                            Text("Volver")
                        }
                    }
                }
            }
            }
        } else if (activeDirectUrl != null) {
            if (!MediaUrlSanitizer.isValidPlayableUri(activeDirectUrl, isOffline = session.isOfflinePlayback) ||
                activeDirectUrl in failedDirectUrls
            ) {
                LaunchedEffect(activeDirectUrl, failedDirectUrls) {
                    advanceToNextServer(
                        failedUrl = activeDirectUrl,
                        errorReason = "El enlace del servidor de video no es válido o ya falló."
                    )
                }
            } else {
                val netPolicy = com.streamnext.app.core.AppNetworkOptimizer.currentPolicy(context, perfProfile)
                // Zero-restart key: HDR, Bloom, DLSS, FSR Edge, Deblock, Deband, live sliders, content profiles,
                // and Before/After update in 0ms inside the fused OpenGL shader without recreating ExoPlayer!
                val activeEffectsKey = listOf(
                    glHealthState,
                    useVSyncMemc,
                    if (useVSyncMemc) FrameInterpolationMode.OFF else enhancementConfig.frameInterpolation,
                    if (useVSyncMemc) false else (enhancementConfig.motionBlurMode != MotionBlurMode.OFF),
                    if (useVSyncMemc) false else enhancementConfig.hasVisualPostProcessActive,
                    if (useVSyncMemc) false else enhancementConfig.dlss4kUpscale,
                    if (!useVSyncMemc && enhancementConfig.frameInterpolation != FrameInterpolationMode.OFF) enhancementConfig.playbackSpeed else 1.0f,
                    headerVariant,
                    useHttp1ForStream,
                    forcedMimeType,
                    networkRecoveryNonce
                )

                val atmosController = remember { DolbyAtmosAudioController() }
                DisposableEffect(atmosController) {
                    onDispose {
                        atmosController.release()
                    }
                }

                val activeCapturedHeaders = capturedHeadersByUrl[activeDirectUrl].orEmpty()
                val effectiveRequestHeaders = remember(
                    activeDirectUrl,
                    activeCapturedHeaders,
                    headerVariant,
                    currentStream
                ) {
                    val defaultUa = if (session.useDesktopMode) {
                        DefaultWebPageFetcher.DESKTOP_UA
                    } else {
                        DefaultWebPageFetcher.MOBILE_UA
                    }
                    fun safeOrigin(rawUrl: String): String = runCatching {
                        val u = URI(rawUrl)
                        if (u.scheme != null && u.host != null) {
                            val port = if (u.port != -1) ":${u.port}" else ""
                            "${u.scheme}://${u.host}$port"
                        } else ""
                    }.getOrDefault("")
                    fun safeHost(rawUrl: String): String = runCatching {
                        URI(rawUrl).host.orEmpty().lowercase().removePrefix("www.")
                    }.getOrDefault("")
                    fun cleanHeaderVal(value: String): String =
                        value.replace("\r", "").replace("\n", "").trim()

                    val cdnOrigin = safeOrigin(activeDirectUrl)
                    buildMap {
                        when (headerVariant) {
                            4 -> {
                                put("User-Agent", currentStream.userAgent.ifBlank { defaultUa })
                                if (cdnOrigin.isNotBlank()) {
                                    put("Referer", "$cdnOrigin/")
                                    put("Origin", cdnOrigin)
                                }
                                put("Accept", "*/*")
                            }
                            3 -> {
                                put("User-Agent", DefaultWebPageFetcher.MOBILE_UA)
                                put("Accept", "*/*")
                            }
                            2 -> {
                                val baseUa = currentStream.userAgent.ifBlank { defaultUa }
                                val altUa = if (baseUa.contains("Mobile", ignoreCase = true)) {
                                    DefaultWebPageFetcher.DESKTOP_UA
                                } else {
                                    DefaultWebPageFetcher.MOBILE_UA
                                }
                                put("User-Agent", altUa)
                                val refOnly = entriesIgnoreCaseGet(activeCapturedHeaders, "Referer")
                                    .ifBlank { currentStream.refererUrl.ifBlank { session.detailUrl } }
                                if (refOnly.isNotBlank()) {
                                    put("Referer", cleanHeaderVal(refOnly))
                                }
                                put("Accept", "*/*")
                            }
                            1 -> {
                                put("User-Agent", currentStream.userAgent.ifBlank { defaultUa })
                                val refOnly = entriesIgnoreCaseGet(activeCapturedHeaders, "Referer")
                                    .ifBlank { currentStream.refererUrl.ifBlank { session.detailUrl } }
                                if (refOnly.isNotBlank()) {
                                    put("Referer", cleanHeaderVal(refOnly))
                                }
                                put("Accept", "*/*")
                            }
                            else -> {
                                put("User-Agent", currentStream.userAgent.ifBlank { defaultUa })
                                put("Accept", "*/*")
                                currentStream.customHeaders.forEach { (k, v) ->
                                    val cleanV = cleanHeaderVal(v)
                                    if (k.isNotBlank() && cleanV.isNotBlank() &&
                                        !k.startsWith("X-Allow-", true) &&
                                        !k.equals("Host", true) &&
                                        !k.equals("Content-Length", true) &&
                                        !k.equals("Connection", true)
                                    ) {
                                        put(k, cleanV)
                                    }
                                }
                                activeCapturedHeaders.forEach { (k, v) ->
                                    val cleanV = cleanHeaderVal(v)
                                    if (k.isNotBlank() && cleanV.isNotBlank() &&
                                        !k.equals("Host", true) &&
                                        !k.equals("Content-Length", true) &&
                                        !k.equals("Connection", true) &&
                                        !k.equals("Accept-Encoding", true) &&
                                        !k.equals("Range", true) &&
                                        !k.equals("Cookie", true)
                                    ) {
                                        put(k, cleanV)
                                    }
                                }
                                val capturedReferer = entriesIgnoreCaseGet(activeCapturedHeaders, "Referer")
                                val effectiveReferer = capturedReferer.ifBlank {
                                    currentStream.refererUrl.ifBlank { session.detailUrl }
                                }.let(::cleanHeaderVal)
                                if (effectiveReferer.isNotBlank()) {
                                    put("Referer", effectiveReferer)
                                }
                                val directHost = safeHost(activeDirectUrl)
                                val refHost = safeHost(effectiveReferer)
                                val capturedOrigin = entriesIgnoreCaseGet(activeCapturedHeaders, "Origin")
                                    .let(::cleanHeaderVal)
                                val sameHostOrigin = if (directHost.isNotBlank() && directHost == refHost) cdnOrigin else ""
                                val effectiveOrigin = capturedOrigin.ifBlank { sameHostOrigin }
                                if (effectiveOrigin.isNotBlank()) {
                                    put("Origin", effectiveOrigin)
                                }
                            }
                        }
                    }
                }
                LaunchedEffect(activeDirectUrl, currentStream.refererUrl, session.isOfflinePlayback) {
                    if (!session.isOfflinePlayback) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                SessionCookieJar.importCookiesFromWebView(activeDirectUrl)
                                if (currentStream.refererUrl.startsWith("http", true)) {
                                    SessionCookieJar.importCookiesFromWebView(currentStream.refererUrl)
                                }
                            }
                        }
                    }
                }
                val exoPlayer = remember(
                    activeDirectUrl,
                    effectiveRequestHeaders,
                    activeEffectsKey,
                    headerVariant,
                    useHttp1ForStream,
                    useLocalProxyForExo,
                    forcedMimeType,
                    networkRecoveryNonce,
                    session.isOfflinePlayback,
                    session.offlineDownloadId
                ) {
                    if (!session.isOfflinePlayback) {
                        runCatching {
                            val capturedCookie = entriesIgnoreCaseGet(activeCapturedHeaders, "Cookie")
                                .ifBlank { entriesIgnoreCaseGet(currentStream.customHeaders, "Cookie") }
                            if (capturedCookie.isNotBlank()) {
                                SessionCookieJar.importCookiesFromHeader(activeDirectUrl, capturedCookie)
                                if (currentStream.refererUrl.startsWith("http", true)) {
                                    SessionCookieJar.importCookiesFromHeader(currentStream.refererUrl, capturedCookie)
                                }
                            }
                        }
                    }
                    val dataSourceFactory: androidx.media3.datasource.DataSource.Factory =
                        if (session.isOfflinePlayback) {
                            com.streamnext.app.data.downloads.DownloadCacheHolder.buildReadOnlyOfflineDataSourceFactory(context)
                        } else {
                            // Tier 1 y Tier 2 usan OkHttp para conservar SessionCookieJar, ResilientDns (DoH),
                            // TLS endurecido y sanitización de cabeceras (Tier 1 sin overhead de 127.0.0.1).
                            val activeOkHttp = if (useHttp1ForStream) okHttpClientH1 else okHttpClientH2
                            OkHttpDataSource.Factory(activeOkHttp)
                                .setDefaultRequestProperties(effectiveRequestHeaders)
                        }
                    val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(2) {
                        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                            if (session.isOfflinePlayback) return C.TIME_UNSET
                            if (hasCauseInChain<UnknownHostException>(loadErrorInfo.exception) ||
                                hasCauseInChain<SSLHandshakeException>(loadErrorInfo.exception)
                            ) {
                                return C.TIME_UNSET
                            }
                            val httpErr = findCauseInChain<HttpDataSource.InvalidResponseCodeException>(loadErrorInfo.exception)
                            if (httpErr != null && httpErr.responseCode in setOf(400, 401, 403, 404, 405, 406, 410, 412, 451)) {
                                return C.TIME_UNSET
                            }
                            // Allow 1 quick retry for transient 429/5xx/timeout/EOF glitches before escalating
                            return if (loadErrorInfo.errorCount == 1) 450L else C.TIME_UNSET
                        }
                    }
                    val extractorsFactory = DefaultExtractorsFactory()
                        .setConstantBitrateSeekingEnabled(true)
                        .setAdtsExtractorFlags(AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING)
                    val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                        .setDrmSessionManagerProvider { DrmSessionManager.DRM_UNSUPPORTED }
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)

                    val isVidHideOrPersonal = currentStream.label.contains("VidHide", ignoreCase = true) ||
                        currentStream.label.contains("Servidor", ignoreCase = true) ||
                        session.sourceName.contains("Servidor", ignoreCase = true) ||
                        com.streamnext.app.data.extractor.VidHideHostingService.isVidHideUrl(currentStream.url) ||
                        com.streamnext.app.data.extractor.VidHideHostingService.isVidHideUrl(activeDirectUrl)
                    val scaleFactor = (enhancementConfig.resolutionPreference.bufferScale * netPolicy.loadBufferScale).coerceIn(0.35f, 1.3f)
                    val fastStartupFactor = if (isVidHideOrPersonal) 0.62f else 0.68f
                    val (availRamMb, isSystemLowMem) = DevicePerformanceProfile.readLiveMemorySnapshot(context)
                    val adaptiveBuffer = perfProfile.computeAdaptiveExoBuffer(
                        availableRamMb = availRamMb,
                        isSystemLowMemory = isSystemLowMem,
                        scaleFactor = (scaleFactor * fastStartupFactor).coerceAtLeast(0.35f)
                    )
                    // BÚFER AMPLIO con arranque rápido (PlaybackBufferPolicy):
                    // el búfer anterior (máx. 15 s / 16 MB) se vaciaba con cualquier
                    // bajada de red y causaba la pausa + reconexión lenta a otro
                    // servidor. Ahora bufferForPlayback sigue siendo corto (primer
                    // frame rápido) pero el techo en tiempo/bytes absorbe baches
                    // largos de red sin pausar. Turbo precarga más; Ahorro recorta.
                    val bufferSpec = PlaybackBufferPolicy.compute(
                        isLowEnd = perfProfile.isLowEnd,
                        underMemoryPressure = adaptiveBuffer.underMemoryPressure,
                        isDataSaving = netPolicy.isDataSavingActive,
                        isTurbo = netPolicy.mode == com.streamnext.app.core.NetworkDataMode.TURBO
                    )
                    val loadControl = DefaultLoadControl.Builder()
                        .setBufferDurationsMs(
                            bufferSpec.minBufferMs,
                            bufferSpec.maxBufferMs,
                            bufferSpec.bufferForPlaybackMs,
                            bufferSpec.bufferForPlaybackAfterRebufferMs
                        )
                        .setBackBuffer(bufferSpec.backBufferMs, true)
                        .setTargetBufferBytes(bufferSpec.targetBufferBytes)
                        .setPrioritizeTimeOverSizeThresholds(true)
                        .build()

                    val trackConstraints = VideoEnhancementMath.computeTrackSelectionConstraints(
                        resolutionPreference = enhancementConfig.resolutionPreference,
                        performanceProfile = perfProfile,
                        netPolicy = netPolicy
                    )
                    val trackSelector = DefaultTrackSelector(context).apply {
                        setParameters(
                            buildUponParameters()
                                .setMaxVideoSize(trackConstraints.maxWidth, trackConstraints.maxHeight)
                                .setMaxVideoBitrate(trackConstraints.maxBitrateBps)
                                .setForceHighestSupportedBitrate(trackConstraints.forceHighestSupportedBitrate)
                                .setExceedVideoConstraintsIfNecessary(trackConstraints.exceedVideoConstraintsIfNecessary)
                                .setPreferredAudioLanguages(*NativeMediaIntegrityGuard.PREFERRED_SPANISH_LANGUAGE_CODES)
                                .setPreferredTextLanguages(*NativeMediaIntegrityGuard.PREFERRED_SPANISH_LANGUAGE_CODES)
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, userDisabledSubtitles)
                        )
                    }

                    val renderersFactory = DefaultRenderersFactory(context)
                        .setEnableDecoderFallback(true)

                    val cinemaAudioAttributes = AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build()

                    ExoPlayer.Builder(context, renderersFactory)
                        .setLoadControl(loadControl)
                        .setTrackSelector(trackSelector)
                        .setMediaSourceFactory(mediaSourceFactory)
                        .setAudioAttributes(cinemaAudioAttributes, true)
                        .setHandleAudioBecomingNoisy(true)
                        .setSeekBackIncrementMs(10_000L)
                        .setSeekForwardIncrementMs(10_000L)
                        // OFF siempre: el cambio de modo del panel lo manda el
                        // motor MEMC (preferredDisplayModeId + setFrameRate); si
                        // ExoPlayer también intenta cambiar el frame rate, los dos
                        // se pelean y hay stalls/pantallazos al reproducir.
                        .setVideoChangeFrameRateStrategy(
                            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                        )
                        .build()
                        .apply {
                            if (!useVSyncMemc) {
                                var candidateHealth = glHealthState
                                var applied = false
                                val shouldMountPostProcess = !glHealthState.hasAnyDegradation &&
                                    enhancementConfig.hasActiveGlEffects
                                while (!applied) {
                                    val glEffects = VideoEnhancementMath.buildFusedVideoEffects(
                                        config = enhancementConfig,
                                        performanceProfile = perfProfile,
                                        healthState = candidateHealth,
                                        alwaysMountVisualPostProcess = shouldMountPostProcess
                                    )
                                    if (glEffects.isEmpty()) {
                                        applied = true
                                    } else {
                                        val result = runCatching { setVideoEffects(glEffects) }
                                        if (result.isSuccess) {
                                            applied = true
                                        } else {
                                            val next = candidateHealth.degradeForFailure(
                                                config = enhancementConfig,
                                                isLowEnd = perfProfile.isLowEnd
                                            )
                                            if (next == candidateHealth) {
                                                applied = true
                                            } else {
                                                candidateHealth = next
                                            }
                                        }
                                    }
                                }
                                if (candidateHealth != glHealthState) {
                                    glHealthState = candidateHealth
                                    glEffectsRuntimeNote = candidateHealth.lastStatusMessage
                                }
                            }
                        }
                }

                var currentAudioSessionId by remember(exoPlayer) {
                    mutableIntStateOf(exoPlayer.audioSessionId)
                }

                LaunchedEffect(exoPlayer, currentAudioSessionId, enhancementConfig.dolbyAtmosMode) {
                    val sid = if (currentAudioSessionId > 0) currentAudioSessionId else exoPlayer.audioSessionId
                    atmosController.apply(sid, enhancementConfig.dolbyAtmosMode)
                }

                LaunchedEffect(exoPlayer, enhancementConfig.resolutionPreference, netPolicy) {
                    val trackConstraints = VideoEnhancementMath.computeTrackSelectionConstraints(
                        resolutionPreference = enhancementConfig.resolutionPreference,
                        performanceProfile = perfProfile,
                        netPolicy = netPolicy
                    )
                    val ts = exoPlayer.trackSelector as? DefaultTrackSelector
                    if (ts != null) {
                        runCatching {
                            ts.setParameters(
                                ts.buildUponParameters()
                                    .setMaxVideoSize(trackConstraints.maxWidth, trackConstraints.maxHeight)
                                    .setMaxVideoBitrate(trackConstraints.maxBitrateBps)
                                    .setForceHighestSupportedBitrate(trackConstraints.forceHighestSupportedBitrate)
                                    .setExceedVideoConstraintsIfNecessary(trackConstraints.exceedVideoConstraintsIfNecessary)
                            )
                        }
                    }
                }

                DisposableEffect(exoPlayer, activeDirectUrl, activeEffectsKey) {
                    activeExoPlayer = exoPlayer
                    val listener = object : Player.Listener {
                        override fun onAudioSessionIdChanged(audioSessionId: Int) {
                            currentAudioSessionId = audioSessionId
                        }

                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                sourceVideoWidth = videoSize.width
                                sourceVideoHeight = videoSize.height
                                sourcePixelRatio = videoSize.pixelWidthHeightRatio
                            }
                        }

                        override fun onCues(cueGroup: CueGroup) {
                            // 3A: delay de subtítulos. Positivo: se programa la
                            // aparición. Negativo: se muestra el grupo anterior
                            // (cola de un grupo) para adelantarlos aprox. un cue.
                            val delay = subtitleDelayMsState
                            val incoming = cueGroup.cues
                            when {
                                userDisabledSubtitles -> activeSubtitleCues = incoming
                                delay > 0L -> {
                                    android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed({ activeSubtitleCues = incoming }, delay)
                                }
                                delay < 0L -> {
                                    val previous = pendingNegativeDelayCues
                                    if (previous != null) activeSubtitleCues = previous
                                    pendingNegativeDelayCues = incoming
                                }
                                else -> activeSubtitleCues = incoming
                            }
                        }

                        override fun onIsPlayingChanged(playing: Boolean) {
                            isPlaying = playing
                            if (playing) {
                                autoRetryRounds = 0
                                isCurrentUrlReady = true
                                isCurrentUrlReadyForPromotion = true
                                liveRecoveryMessage = null
                                HostHealthTracker.recordSuccess(activeDirectUrl)
                            }
                        }

                        override fun onTracksChanged(tracks: Tracks) {
                            liveAudioOptions = PlayerQuickTrackExtractor.extractAudioOptions(tracks)
                            liveSubtitleOptions = PlayerQuickTrackExtractor.extractSubtitleOptions(tracks)
                            val audioDescriptors = mutableListOf<TrackDescriptor>()
                            val textDescriptors = mutableListOf<TrackDescriptor>()
                            for (group in tracks.groups) {
                                when (group.type) {
                                    C.TRACK_TYPE_AUDIO -> {
                                        for (i in 0 until group.length) {
                                            val fmt = group.getTrackFormat(i)
                                            audioDescriptors.add(
                                                TrackDescriptor(
                                                    language = fmt.language,
                                                    label = fmt.label,
                                                    isSupported = group.isTrackSupported(i)
                                                )
                                            )
                                        }
                                    }
                                    C.TRACK_TYPE_TEXT -> {
                                        for (i in 0 until group.length) {
                                            val fmt = group.getTrackFormat(i)
                                            textDescriptors.add(
                                                TrackDescriptor(
                                                    language = fmt.language,
                                                    label = fmt.label,
                                                    isSupported = group.isTrackSupported(i)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            val decision = NativeMediaIntegrityGuard.resolvePreferredTrackAction(
                                audioTracks = audioDescriptors,
                                textTracks = textDescriptors,
                                streamLabelHint = currentStream.label
                            )
                            activeLanguageDecision = decision
                            val ts = exoPlayer.trackSelector as? DefaultTrackSelector
                            if (ts != null) {
                                runCatching {
                                    when (decision) {
                                        TrackLanguageDecision.SPANISH_AUDIO_SELECTED -> {
                                            suggestedSpanishStreamIdx = null
                                            ts.setParameters(
                                                ts.buildUponParameters()
                                                    .setPreferredAudioLanguages(*NativeMediaIntegrityGuard.PREFERRED_SPANISH_LANGUAGE_CODES)
                                                    .setPreferredTextLanguages(
                                                *(if (streamNextPrefs.subtitleLanguage == "es") {
                                                    NativeMediaIntegrityGuard.PREFERRED_SPANISH_LANGUAGE_CODES
                                                } else {
                                                    arrayOf(streamNextPrefs.subtitleLanguage)
                                                })
                                            )
                                                    .setSelectUndeterminedTextLanguage(false)
                                            )
                                        }
                                        TrackLanguageDecision.ORIGINAL_AUDIO_WITH_SPANISH_SUBS -> {
                                            suggestedSpanishStreamIdx = null
                                            if (!userDisabledSubtitles) {
                                                // Sin audio en español: mantener idioma original y activar subtítulos en español automáticamente
                                                ts.setParameters(
                                                    ts.buildUponParameters()
                                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                        .setPreferredTextLanguages(*NativeMediaIntegrityGuard.PREFERRED_SPANISH_LANGUAGE_CODES)
                                                        .setSelectUndeterminedTextLanguage(true)
                                                        .setIgnoredTextSelectionFlags(0)
                                                )
                                            }
                                        }
                                        TrackLanguageDecision.FOREIGN_NO_SPANISH_SUBS -> {
                                            // Nunca saltar un video que ya está reproduciendo bien solo por idioma/etiqueta.
                                            // Si existe otra opción en Español/VOSE disponible, mostrar un botón discreto en pantalla.
                                            if (!dismissedSpanishSuggestion) {
                                                val betterIdx = session.streams.indices
                                                    .filter { idx ->
                                                        idx != selectedStreamIndex &&
                                                            session.streams[idx].url !in failedDirectUrls &&
                                                            NativeMediaIntegrityGuard.classifyStreamLanguage(session.streams[idx]).rank >=
                                                            StreamLanguageTier.ORIGINAL_WITH_SPANISH_SUBS.rank
                                                    }
                                                    .maxByOrNull { idx ->
                                                        val st = session.streams[idx]
                                                        NativeMediaIntegrityGuard.classifyStreamLanguage(st).rank * 10 +
                                                            if (st.isDirectMedia) 5 else 0
                                                    }
                                                suggestedSpanishStreamIdx = betterIdx
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            isBuffering = playbackState == Player.STATE_BUFFERING
                            if (playbackState == Player.STATE_READY) {
                                isCurrentUrlReady = true
                                isCurrentUrlReadyForPromotion = true
                                connectionPhase = ServerConnectionPhase.PLAYING
                                connectionElapsedSec = 0
                                liveRecoveryMessage = null
                                HostHealthTracker.recordSuccess(activeDirectUrl)
                                val readyDuration = exoPlayer.duration
                                val isLiveOrDynamic = exoPlayer.isCurrentMediaItemLive || exoPlayer.isCurrentMediaItemDynamic
                                val hasAudioTrack = exoPlayer.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                                val hasAlternativesOrSearch = session.streams.indices.any { idx ->
                                    idx !in attemptedStreamIndices && session.streams[idx].url !in failedDirectUrls
                                } || (!hasRefreshedSessionStreams && !session.hasAttemptedRefresh && onRefreshStreams != null)
                                if (!isLiveOrDynamic && readyDuration in 1L until 90_000L) {
                                    val shortClipCheck = NativeMediaIntegrityGuard.checkReadyIntegrity(
                                        mediaType = session.mediaType,
                                        durationMs = readyDuration,
                                        videoWidth = exoPlayer.videoSize.width,
                                        videoHeight = exoPlayer.videoSize.height,
                                        hasVideoTrack = true,
                                        hasAudioTrack = hasAudioTrack,
                                        hasAlternativeStreamsOrSearch = hasAlternativesOrSearch
                                    )
                                    if (!shortClipCheck.isValid && !isServerPinned) {
                                        runCatching { exoPlayer.stop() }
                                        advanceToNextServer(
                                            failedUrl = activeDirectUrl,
                                            errorReason = shortClipCheck.discardReason,
                                            preservePositionMs = 0L
                                        )
                                        return
                                    }
                                }
                            }
                            if (playbackState == Player.STATE_ENDED) {
                                val endPos = maxOf(
                                    exoPlayer.currentPosition.coerceAtLeast(0L),
                                    lastHealthyPositionMs,
                                    currentPosMs
                                )
                                val endDur = exoPlayer.duration.takeIf { it != C.TIME_UNSET } ?: durationMs
                                val hasAlternativesOrSearch = session.streams.indices.any { idx ->
                                    idx !in attemptedStreamIndices && session.streams[idx].url !in failedDirectUrls
                                } || (!hasRefreshedSessionStreams && !session.hasAttemptedRefresh && onRefreshStreams != null)
                                val prematureCheck = NativeMediaIntegrityGuard.checkPrematureEnding(
                                    mediaType = session.mediaType,
                                    currentPositionMs = endPos,
                                    durationMs = endDur,
                                    userSeekedNearEnd = userSeekedNearEnd,
                                    hasAlternativeStreamsOrSearch = hasAlternativesOrSearch
                                )
                                if (!prematureCheck.isValid && !isServerPinned) {
                                    advanceToNextServer(
                                        failedUrl = activeDirectUrl,
                                        errorReason = prematureCheck.discardReason,
                                        preservePositionMs = endPos
                                    )
                                    return
                                }
                                if (session.hasNextEpisode &&
                                    onNextEpisode != null &&
                                    !autoAdvancedForEpisode
                                ) {
                                    autoAdvancedForEpisode = true
                                    nextEpisodeCountdown = true
                                }
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            isBuffering = false
                            val savedPos = maxOf(
                                exoPlayer.currentPosition.coerceAtLeast(0L),
                                lastHealthyPositionMs,
                                currentPosMs
                            )
                            if (savedPos > 1_000L) {
                                lastHealthyPositionMs = savedPos
                            }
                            // 0. If offline / UnknownHostException without internet, preserve valid servers and wait for connection
                            if (!session.isOfflinePlayback &&
                                hasCauseInChain<UnknownHostException>(error) &&
                                !DefaultWebPageFetcher.isNetworkConnected(context)
                            ) {
                                resumePositionMs = savedPos
                                isDeviceOnline = false
                                return
                            }

                            // 0b. Recover cleanly from sliding-window live/HLS playlists falling behind live edge
                            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                                playerError = null
                                isBuffering = true
                                exoPlayer.seekToDefaultPosition()
                                exoPlayer.prepare()
                                return
                            }

                            // 1. Graceful incremental degradation ONLY on genuine VideoFrameProcessor / OpenGL pipeline failure
                            val isGlPipelineError = error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
                                hasCauseInChain<androidx.media3.common.VideoFrameProcessingException>(error) ||
                                hasCauseInChain<androidx.media3.common.util.GlUtil.GlException>(error)
                            if (isGlPipelineError &&
                                glHealthState.hasRemainingActiveGlEffects(enhancementConfig)
                            ) {
                                val nextHealth = glHealthState.degradeForFailure(
                                    config = enhancementConfig,
                                    isLowEnd = perfProfile.isLowEnd
                                )
                                if (nextHealth != glHealthState) {
                                    resumePositionMs = savedPos
                                    glHealthState = nextHealth
                                    glEffectsRuntimeNote = nextHealth.lastStatusMessage
                                    liveRecoveryMessage = nextHealth.lastStatusMessage
                                    playerError = null
                                    isBuffering = true
                                    return
                                }
                            }

                            val httpErr = findCauseInChain<HttpDataSource.InvalidResponseCodeException>(error)
                            val httpCode = httpErr?.responseCode ?: -1
                            val isHardHttpNotFound = httpCode in setOf(404, 410, 451)
                            // Allow Tier 1 -> Tier 2 Proxy (which also supports HTTP/1.1 + Relay) before treating DNS/SSL as terminal
                            val isTerminalDeadServer = isHardHttpNotFound ||
                                (useLocalProxyForExo && (
                                    hasCauseInChain<SSLHandshakeException>(error) ||
                                        (hasCauseInChain<UnknownHostException>(error) && DefaultWebPageFetcher.isNetworkConnected(context))
                                    ))

                            // 1b. Cascade Tier 1 -> Tier 2: If direct ExoPlayer (no proxy) failed with non-404, escalate to Local Proxy once!
                            if (PlaybackCascadeEngine.shouldEscalateDirectToProxy(
                                    mode = engineMode,
                                    currentlyUsingProxy = useLocalProxyForExo,
                                    isOffline = session.isOfflinePlayback,
                                    httpCode = httpCode,
                                    isTerminalNotFound = isHardHttpNotFound
                                )
                            ) {
                                resumePositionMs = savedPos
                                connectionPhase = ServerConnectionPhase.ESCALATING_PROXY
                                liveRecoveryMessage = "Nivel 2 · Conectando vía Proxy Local..."
                                useLocalProxyForExo = true
                                forcedMimeType = null
                                triedMimeTypes = emptySet()
                                headerVariant = 0
                                recoveryAttemptsForUrl = 0
                                playerError = null
                                isBuffering = true
                                return
                            }

                            // 1c. If local proxy returned HTTP 502 because upstream served HTML (misclassified direct link),
                            // demote into the embed resolver + sniffer pipeline instead of discarding the option!
                            if (PlaybackOptionRouter.shouldDemoteDirectToEmbed(
                                    activeDirectUrl = activeDirectUrl,
                                    httpCode = httpCode,
                                    isParseErrorExhausted = false,
                                    alreadyDemotedUrls = demotedToEmbedUrls,
                                    isOffline = session.isOfflinePlayback
                                )
                            ) {
                                demotedToEmbedUrls = demotedToEmbedUrls + activeDirectUrl
                                capturedDirectUrl = null
                                liveRecoveryMessage = "Resolviendo enlace de video (${currentStream.label})..."
                                playerError = null
                                isBuffering = true
                                return
                            }

                            // 2. Hard terminal failures or exhausted recovery budget -> skip to next server (respects isServerPinned)
                            // Presupuesto corto: un servidor muerto se abandona tras
                            // ~3 reconstrucciones, no 8 (cada una costaba segundos).
                            val maxRetriesBeforeSkip = 3
                            if (isTerminalDeadServer || recoveryAttemptsForUrl >= maxRetriesBeforeSkip) {
                                advanceToNextServer(
                                    failedUrl = activeDirectUrl,
                                    errorReason = formatPlaybackExceptionReason(error),
                                    preservePositionMs = savedPos
                                )
                                return
                            }

                            // 3. Try alternate container/manifest formats (HLS -> MP4 -> DASH -> Auto-detect) before demoting/skipping
                            // Si la URL ya dice su tipo (.m3u8/.mpd/.mp4), ciclar MIME
                            // solo quema reconstrucciones: saltar directo a demote/skip.
                            val urlPathOnly = activeDirectUrl.substringBefore('#').substringBefore('?').lowercase()
                            val hasKnownContainerExt = urlPathOnly.endsWith(".m3u8") ||
                                urlPathOnly.endsWith(".mpd") || urlPathOnly.endsWith(".mp4") ||
                                urlPathOnly.endsWith(".webm") || urlPathOnly.endsWith(".mkv")
                            if (!hasKnownContainerExt && (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
                                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED)
                            ) {
                                val currentMimeUsed = when (forcedMimeType) {
                                    null -> VideoStreamExtractor.inferMimeType(activeDirectUrl, currentStream.label) ?: MIME_AUTO_DETECT
                                    MIME_AUTO_DETECT -> MIME_AUTO_DETECT
                                    else -> forcedMimeType!!
                                }
                                val updatedTried = triedMimeTypes + currentMimeUsed
                                val nextMime = listOf(
                                    MimeTypes.APPLICATION_M3U8,
                                    MimeTypes.VIDEO_MP4,
                                    MimeTypes.APPLICATION_MPD,
                                    MIME_AUTO_DETECT
                                ).firstOrNull { it !in updatedTried }
                                if (nextMime != null) {
                                    triedMimeTypes = updatedTried
                                    resumePositionMs = savedPos
                                    recoveryAttemptsForUrl += 1
                                    forcedMimeType = nextMime
                                    playerError = null
                                    isBuffering = true
                                    return
                                }
                                if (PlaybackOptionRouter.shouldDemoteDirectToEmbed(
                                        activeDirectUrl = activeDirectUrl,
                                        httpCode = httpCode,
                                        isParseErrorExhausted = true,
                                        alreadyDemotedUrls = demotedToEmbedUrls,
                                        isOffline = session.isOfflinePlayback
                                    )
                                ) {
                                    demotedToEmbedUrls = demotedToEmbedUrls + activeDirectUrl
                                    capturedDirectUrl = null
                                    liveRecoveryMessage = "Extrayendo flujo de video (${currentStream.label})..."
                                    playerError = null
                                    isBuffering = true
                                    return
                                }
                            }

                            // 4. For HTTP 400/401/403/405/406/412 hotlink/origin blocks, escalate headers (0 -> 1 -> 2 -> 3 -> 4)
                            if (httpCode in setOf(400, 401, 403, 405, 406, 412) && headerVariant < 4) {
                                resumePositionMs = savedPos
                                connectionPhase = ServerConnectionPhase.ESCALATING_HTTP1
                                recoveryAttemptsForUrl += 1
                                // Saltar directo a variante limpia (3): cada variante
                                // intermedia era un rebuild completo del player.
                                headerVariant = if (headerVariant < 3) 3 else 4
                                playerError = null
                                isBuffering = true
                                return
                            }

                            // 5. For HTTP/2 resets, timeouts, 429/5xx, or connection drops, switch once to HTTP/1.1 + flush DNS/pool
                            val isNetworkOrHttpError = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                            if (!useHttp1ForStream && isNetworkOrHttpError) {
                                com.streamnext.app.data.extractor.ResilientDns.clearCache()
                                DefaultWebPageFetcher.evictStreamingConnections()
                                resumePositionMs = savedPos
                                connectionPhase = ServerConnectionPhase.ESCALATING_HTTP1
                                if (savedPos > 2_000L) {
                                    liveRecoveryMessage = "Corte detectado · recuperando en ${formatPlayerTime(savedPos)}..."
                                }
                                recoveryAttemptsForUrl += 1
                                useHttp1ForStream = true
                                playerError = null
                                isBuffering = true
                                return
                            }

                            // 6. Escalate to clean UA (3) and CDN own-origin Referer+Origin (4) if HTTP/1.1 still failed
                            if (isNetworkOrHttpError && headerVariant < 4) {
                                resumePositionMs = savedPos
                                if (savedPos > 2_000L) {
                                    liveRecoveryMessage = "Reconectando en ${formatPlayerTime(savedPos)}..."
                                }
                                recoveryAttemptsForUrl += 1
                                headerVariant = if (headerVariant < 3) 3 else 4
                                playerError = null
                                isBuffering = true
                                return
                            }

                            advanceToNextServer(
                                failedUrl = activeDirectUrl,
                                errorReason = formatPlaybackExceptionReason(error),
                                preservePositionMs = savedPos
                            )
                        }
                    }
                    exoPlayer.addListener(listener)

                    val inferredMime = when (forcedMimeType) {
                        null -> VideoStreamExtractor.inferMimeType(activeDirectUrl, currentStream.label)
                        MIME_AUTO_DETECT -> null
                        else -> forcedMimeType
                    }
                    val mergedSubtitleTracks = (
                        currentStream.subtitleTracks +
                            capturedSubtitlesByUrl[activeDirectUrl].orEmpty() +
                            capturedSubtitlesByUrl["__SNIFF_PAGE__"].orEmpty() +
                            com.streamnext.app.features.AutoSubtitleStore.tracksFor(
                                detailUrl = session.detailUrl,
                                title = session.title,
                                episodeIndex = session.currentEpisodeIndex
                            )
                        ).distinctBy { it.url }
                    val subtitleConfigs = mergedSubtitleTracks.mapNotNull { sub ->
                        val cleanSub = MediaUrlSanitizer.sanitizeMediaUrl(sub.url)
                        if (!MediaUrlSanitizer.isValidPlayableUri(cleanSub)) return@mapNotNull null
                        val isEs = NativeMediaIntegrityGuard.isSpanishSubtitle(sub)
                        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(cleanSub))
                            .setMimeType(sub.mimeType.ifBlank { MimeTypes.TEXT_VTT })
                            .setLanguage(sub.language.ifBlank { if (isEs) "es" else "und" })
                            .setLabel(sub.label.ifBlank { if (isEs) "Español" else "Subtítulos" })
                            .setSelectionFlags(if (isEs && streamNextPrefs.subtitleLanguage == "es") C.SELECTION_FLAG_DEFAULT else 0)
                            .build()
                    }
                    val mediaItem = if (session.isOfflinePlayback) {
                        val cachedRequest = session.offlineDownloadId?.let { id ->
                            com.streamnext.app.data.downloads.DownloadCacheHolder.getCachedDownloadRequest(context, id)
                        }
                        cachedRequest?.toMediaItem() ?: MediaItem.Builder()
                            .setUri(activeDirectUrl)
                            .apply {
                                if (!inferredMime.isNullOrBlank()) {
                                    setMimeType(inferredMime)
                                }
                                if (subtitleConfigs.isNotEmpty()) {
                                    setSubtitleConfigurations(subtitleConfigs)
                                }
                            }
                            .build()
                    } else if (!useLocalProxyForExo) {
                        // Nivel 1: ExoPlayer Directo (sin cuello de botella en 127.0.0.1)
                        MediaItem.Builder()
                            .setUri(activeDirectUrl)
                            .apply {
                                if (!inferredMime.isNullOrBlank()) {
                                    setMimeType(inferredMime)
                                }
                                if (subtitleConfigs.isNotEmpty()) {
                                    setSubtitleConfigurations(subtitleConfigs)
                                }
                            }
                            .build()
                    } else {
                        // Nivel 2: ExoPlayer + Proxy Local con cookies, headers de sesión y pista MIME
                        val playbackUri = LocalStreamProxyServer.shared.registerStream(
                            upstreamUrl = activeDirectUrl,
                            headers = effectiveRequestHeaders,
                            useHttp1Only = useHttp1ForStream,
                            forceRelay = headerVariant >= 3 && com.streamnext.app.core.AppNetworkOptimizer.isValidRelayBaseUrl(
                                com.streamnext.app.core.AppNetworkOptimizer.relayUrlFlow.value
                            ),
                            mimeHint = inferredMime
                        )
                        MediaItem.Builder()
                            .setUri(playbackUri)
                            .apply {
                                if (!inferredMime.isNullOrBlank()) {
                                    setMimeType(inferredMime)
                                }
                                if (subtitleConfigs.isNotEmpty()) {
                                    setSubtitleConfigurations(subtitleConfigs)
                                }
                            }
                            .build()
                    }

                    runCatching {
                        exoPlayer.setMediaItem(mediaItem)
                        exoPlayer.prepare()
                        if (resumePositionMs > 2_000L) {
                            exoPlayer.seekTo(resumePositionMs)
                        }
                        exoPlayer.setPlaybackSpeed(enhancementConfig.playbackSpeed)
                        exoPlayer.playWhenReady = true
                    }.onFailure { err ->
                        advanceToNextServer(
                            failedUrl = activeDirectUrl,
                            errorReason = err.message ?: "No se pudo preparar la reproducción de video."
                        )
                    }

                    onDispose {
                        val pos = runCatching { exoPlayer.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                        val dur = runCatching { exoPlayer.duration.let { if (it != C.TIME_UNSET && it > 0L) it else 0L } }.getOrDefault(0L)
                        resumePositionMs = pos
                        if (pos > 1_000L) {
                            onPlaybackProgress?.invoke(pos, dur)
                        }
                        if (activeExoPlayer === exoPlayer) {
                            activeExoPlayer = null
                        }
                        runCatching { exoPlayer.removeListener(listener) }
                        runCatching { exoPlayer.release() }
                    }
                }

                // Deferred track check: allows slow HEVC/HLS/DASH streams ~6.0s after STATE_READY to bind
                // before classifying an audio-only stream as corrupt.
                LaunchedEffect(activeExoPlayer, isCurrentUrlReady, activeDirectUrl, selectedStreamIndex, isServerPinned) {
                    val player = activeExoPlayer ?: return@LaunchedEffect
                    if (!isCurrentUrlReady || isServerPinned || session.mediaType == com.streamnext.app.data.model.MediaType.LIVE) {
                        return@LaunchedEffect
                    }
                    delay(3_000L)
                    if (activeExoPlayer !== player || !isCurrentUrlReady || isServerPinned) return@LaunchedEffect
                    if (player.isCurrentMediaItemLive || player.isCurrentMediaItemDynamic) return@LaunchedEffect
                    val readyDuration = player.duration
                    val videoGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    val hasSupportedVideoTrack = videoGroups.any { group ->
                        (0 until group.length).any { idx -> group.isTrackSupported(idx) }
                    }
                    val hasVideoTrack = hasSupportedVideoTrack ||
                        player.videoFormat != null ||
                        player.videoSize.width > 0 ||
                        player.currentTracks.groups.isEmpty()
                    val hasAudioTrack = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                    val hasAlternativesOrSearch = session.streams.indices.any { idx ->
                        idx !in attemptedStreamIndices && session.streams[idx].url !in failedDirectUrls
                    } || (!hasRefreshedSessionStreams && !session.hasAttemptedRefresh && onRefreshStreams != null)
                    val integrity = NativeMediaIntegrityGuard.checkReadyIntegrity(
                        mediaType = session.mediaType,
                        durationMs = if (readyDuration != C.TIME_UNSET) readyDuration else -1L,
                        videoWidth = player.videoSize.width,
                        videoHeight = player.videoSize.height,
                        hasVideoTrack = hasVideoTrack,
                        hasAudioTrack = hasAudioTrack,
                        hasAlternativeStreamsOrSearch = hasAlternativesOrSearch
                    )
                    if (!integrity.isValid) {
                        runCatching { player.stop() }
                        advanceToNextServer(
                            failedUrl = activeDirectUrl,
                            errorReason = integrity.discardReason,
                            preservePositionMs = 0L
                        )
                    }
                }

                key(exoPlayer, useVSyncMemc && !isMinimized) {
                    if (useVSyncMemc && !isMinimized) {
                        var memcDecoderSurface by remember(exoPlayer) { mutableStateOf<Surface?>(null) }
                        var memcViewRef by remember(exoPlayer) { mutableStateOf<VSyncMemcSurfaceView?>(null) }

                        DisposableEffect(exoPlayer, memcDecoderSurface) {
                            val surface = memcDecoderSurface
                            if (surface != null && surface.isValid) {
                                runCatching { exoPlayer.setVideoSurface(surface) }
                            }
                            onDispose {
                                if (surface != null) {
                                    runCatching { exoPlayer.clearVideoSurface(surface) }
                                }
                            }
                        }

                        LaunchedEffect(memcViewRef, sourceVideoWidth, sourceVideoHeight, sourcePixelRatio, sourceFrameRate) {
                            memcViewRef?.updateVideoMetadata(
                                width = sourceVideoWidth,
                                height = sourceVideoHeight,
                                pixelRatio = sourcePixelRatio,
                                frameRate = sourceFrameRate
                            )
                        }

                        LaunchedEffect(memcViewRef, isPlaying) {
                            memcViewRef?.updatePlaybackState(isPlaying)
                        }

                        LaunchedEffect(memcViewRef, enhancementConfig, isCompareOriginalActive) {
                            memcViewRef?.notifyConfigChanged()
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidView(
                                factory = { ctx ->
                                    VSyncMemcSurfaceView(
                                        context = ctx,
                                        onDecoderSurfaceReady = { surface ->
                                            memcDecoderSurface = surface
                                        },
                                        onFallbackRequired = { reason ->
                                            glEffectsRuntimeNote = "Motor VSync MEMC ajustado a modo estándar ($reason)."
                                            vsyncMemcFailed = true
                                        }
                                    ).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        updateVideoMetadata(
                                            width = sourceVideoWidth,
                                            height = sourceVideoHeight,
                                            pixelRatio = sourcePixelRatio,
                                            frameRate = sourceFrameRate
                                        )
                                        updatePlaybackState(isPlaying)
                                        memcViewRef = this
                                    }
                                },
                                update = { view ->
                                    memcViewRef = view
                                    view.keepScreenOn = !isMinimized || isPlaying
                                },
                                onRelease = { view ->
                                    if (memcViewRef === view) memcViewRef = null
                                    val surface = memcDecoderSurface
                                    memcDecoderSurface = null
                                    if (surface != null) {
                                        runCatching { exoPlayer.clearVideoSurface(surface) }
                                    }
                                    view.releaseEngine()
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("vsync_memc_surface_view")
                            )

                            AndroidView(
                                factory = { ctx ->
                                    SubtitleView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setUserDefaultStyle()
                                        setUserDefaultTextSize()
                                    }
                                },
                                update = { subtitleView ->
                                    // 3A: tamaño de subtítulo según preferencia.
                                    subtitleView.setFixedTextSize(
                                        android.util.TypedValue.COMPLEX_UNIT_SP,
                                        16f * subtitleTextScaleState
                                    )
                                    subtitleView.setCues(activeSubtitleCues)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                val pv = runCatching {
                                    LayoutInflater.from(ctx).inflate(
                                        R.layout.streamnext_player_texture_view,
                                        null,
                                        false
                                    ) as PlayerView
                                }.getOrElse {
                                    PlayerView(ctx)
                                }
                                pv.apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    player = exoPlayer
                                    useController = false
                                    resizeMode = enhancementConfig.aspectMode.resizeMode
                                    isFocusable = false
                                    keepScreenOn = true
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                                }
                            },
                            update = { playerView ->
                                if (playerView.player !== exoPlayer) {
                                    playerView.player = exoPlayer
                                }
                                if (playerView.resizeMode != enhancementConfig.aspectMode.resizeMode) {
                                    playerView.resizeMode = enhancementConfig.aspectMode.resizeMode
                                }
                                playerView.keepScreenOn = !isMinimized || isPlaying
                            },
                            onRelease = { playerView ->
                                playerView.player = null
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        } else {
            val allowDirectPage = currentStream.customHeaders["X-Allow-Direct-Page"] == "1" ||
                engineMode == PlaybackEngineMode.EXO_DEEP_NATIVE ||
                hasEscalatedToDeepNative
            val rawTargetCandidate = if (
                hasEscalatedToDeepNative &&
                (currentStream.url in failedDirectUrls || !MediaUrlSanitizer.isValidPlayableUri(currentStream.url))
            ) {
                bestDeepNativeTargetUrl ?: currentStream.url
            } else {
                currentStream.url
            }
            val targetEmbedUrl = rawTargetCandidate
                .let { MediaUrlSanitizer.sanitizeMediaUrl(it) }
                .takeIf { MediaUrlSanitizer.isValidPlayableUri(it) }

            if (targetEmbedUrl == null) {
                LaunchedEffect(activeStreamKey) {
                    advanceToNextServer(
                        failedUrl = currentStream.url,
                        errorReason = "No se encontraron servidores de video directos para este título."
                    )
                }
            } else {
                // Motor Cloud-API + Caché Cero-Espera + Sandbox JS 2.0 + Race paralelo de embeds:
                // Resuelve VidHide, StreamWish, Filemoon, MixDrop, VidMoly, StreamRuby, BunnyCDN,
                // Pixeldrain, GDrive, Archive, Embed69, VidSrc, VidLink, EmbedSu, MegaCloud, etc. en <1.2s sin esperar al WebView oculto.
                LaunchedEffect(activeStreamKey, targetEmbedUrl) {
                    if (capturedDirectUrl != null || playerError != null) return@LaunchedEffect
                    ResolvedStreamCache.init(context.applicationContext)

                    val cachedDirect = ResolvedStreamCache.get(targetEmbedUrl)
                        .filter { it.isDirectMedia && it.url !in failedDirectUrls }
                    if (cachedDirect.isNotEmpty()) {
                        val primary = cachedDirect.first()
                        val extraHeaders = buildMap {
                            putAll(primary.customHeaders)
                            if (primary.refererUrl.isNotBlank()) put("Referer", primary.refererUrl)
                            if (primary.originUrl.isNotBlank()) put("Origin", primary.originUrl)
                            if (primary.userAgent.isNotBlank()) put("User-Agent", primary.userAgent)
                        }
                        cachedDirect.drop(1).forEach { backup ->
                            val backupHeaders = buildMap {
                                putAll(backup.customHeaders)
                                if (backup.refererUrl.isNotBlank()) put("Referer", backup.refererUrl)
                                if (backup.originUrl.isNotBlank()) put("Origin", backup.originUrl)
                                if (backup.userAgent.isNotBlank()) put("User-Agent", backup.userAgent)
                            }
                            if (backupHeaders.isNotEmpty()) {
                                capturedHeadersByUrl = capturedHeadersByUrl + (backup.url to backupHeaders)
                            }
                            if (backup.subtitleTracks.isNotEmpty()) {
                                capturedSubtitlesByUrl = capturedSubtitlesByUrl + (backup.url to backup.subtitleTracks)
                            }
                            if (backup.url !in capturedFallbackUrls) {
                                capturedFallbackUrls = capturedFallbackUrls + backup.url
                            }
                        }
                        if (primary.subtitleTracks.isNotEmpty()) {
                            val cleanPrimary = VideoStreamExtractor.cleanMediaUrl(
                                primary.url,
                                primary.refererUrl.ifBlank { targetEmbedUrl }
                            )
                            capturedSubtitlesByUrl = capturedSubtitlesByUrl +
                                (primary.url to primary.subtitleTracks) +
                                (cleanPrimary to primary.subtitleTracks)
                        }
                        registerCapturedEmbedUrl(
                            rawUrl = primary.url,
                            headers = extraHeaders,
                            baseUrl = primary.refererUrl.ifBlank { targetEmbedUrl },
                            trustMimeVerified = true
                        )
                        return@LaunchedEffect
                    }

                    val strictlySingleTarget = isServerPinned || userManuallySelectedStreamIndex == selectedStreamIndex
                    val raceTargets = if (strictlySingleTarget) {
                        listOf(currentStream.copy(url = targetEmbedUrl))
                    } else {
                        val extras = session.streams.filterIndexed { idx, st ->
                            idx != selectedStreamIndex &&
                                !st.isDirectMedia &&
                                idx !in attemptedStreamIndices &&
                                st.url !in failedDirectUrls &&
                                st.url.startsWith("http", ignoreCase = true)
                        }.take(2)
                        listOf(currentStream.copy(url = targetEmbedUrl)) + extras
                    }

                    val resolvedList = withContext(Dispatchers.IO) {
                        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                            runCatching {
                                val fetcher = DefaultWebPageFetcher(context.applicationContext)
                                val engine = CloudDirectExtractionEngine(fetcher)
                                val firstPass = engine.resolveFastestDirectStreams(
                                    candidates = raceTargets,
                                    detailUrl = session.detailUrl,
                                    useDesktopMode = session.useDesktopMode,
                                    maxRaced = raceTargets.size.coerceIn(1, 3)
                                )
                                if (firstPass.any { it.isDirectMedia } || !DefaultWebPageFetcher.shouldSkipBackgroundWebView()) {
                                    firstPass
                                } else {
                                    // Retry with alternate User-Agent on headless/GPU-less devices where background WebView is unavailable
                                    engine.resolveFastestDirectStreams(
                                        candidates = listOf(currentStream.copy(url = targetEmbedUrl)),
                                        detailUrl = session.detailUrl,
                                        useDesktopMode = !session.useDesktopMode,
                                        maxRaced = 1
                                    )
                                }
                            }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                    if (capturedDirectUrl == null && playerError == null) {
                        val directHits = resolvedList.filter { it.isDirectMedia && it.url !in failedDirectUrls }
                        if (directHits.isNotEmpty()) {
                            val primary = directHits.first()
                            val extraHeaders = buildMap {
                                putAll(primary.customHeaders)
                                if (primary.refererUrl.isNotBlank()) put("Referer", primary.refererUrl)
                                if (primary.originUrl.isNotBlank()) put("Origin", primary.originUrl)
                                if (primary.userAgent.isNotBlank()) put("User-Agent", primary.userAgent)
                            }
                            directHits.drop(1).forEach { backup ->
                                val backupHeaders = buildMap {
                                    putAll(backup.customHeaders)
                                    if (backup.refererUrl.isNotBlank()) put("Referer", backup.refererUrl)
                                    if (backup.originUrl.isNotBlank()) put("Origin", backup.originUrl)
                                    if (backup.userAgent.isNotBlank()) put("User-Agent", backup.userAgent)
                                }
                                if (backupHeaders.isNotEmpty()) {
                                    capturedHeadersByUrl = capturedHeadersByUrl + (backup.url to backupHeaders)
                                }
                                if (backup.subtitleTracks.isNotEmpty()) {
                                    capturedSubtitlesByUrl = capturedSubtitlesByUrl + (backup.url to backup.subtitleTracks)
                                }
                                if (backup.url !in capturedFallbackUrls) {
                                    capturedFallbackUrls = capturedFallbackUrls + backup.url
                                }
                            }
                            if (primary.subtitleTracks.isNotEmpty()) {
                                val cleanPrimary = VideoStreamExtractor.cleanMediaUrl(
                                    primary.url,
                                    primary.refererUrl.ifBlank { targetEmbedUrl }
                                )
                                capturedSubtitlesByUrl = capturedSubtitlesByUrl +
                                    (primary.url to primary.subtitleTracks) +
                                    (cleanPrimary to primary.subtitleTracks)
                            }
                            registerCapturedEmbedUrl(
                                rawUrl = primary.url,
                                headers = extraHeaders,
                                baseUrl = primary.refererUrl.ifBlank { targetEmbedUrl },
                                trustMimeVerified = true,
                                persistCacheForCurrentStream = raceTargets.size <= 1
                            )
                        } else if (DefaultWebPageFetcher.shouldSkipBackgroundWebView()) {
                            if (!isServerPinned) {
                                advanceToNextServer(
                                    failedUrl = targetEmbedUrl,
                                    errorReason = "Este servidor requiere navegador web; probando siguiente servidor..."
                                )
                            } else {
                                isBuffering = false
                                playerError = "Este servidor fijado requiere renderizador web. Usa 'Reproducir en Web Integrado' o cambia de servidor."
                            }
                        }
                    }
                }

                var readyToMountSnifferWebView by remember(targetEmbedUrl, webViewReloadNonce) {
                    mutableStateOf(false)
                }
                LaunchedEffect(targetEmbedUrl, webViewReloadNonce) {
                    delay(100L)
                    if (capturedDirectUrl != null || playerError != null) return@LaunchedEffect
                    if (!DefaultWebPageFetcher.shouldSkipBackgroundWebView()) {
                        readyToMountSnifferWebView = true
                    }
                }

                if (readyToMountSnifferWebView) {
                key(targetEmbedUrl, webViewReloadNonce, useSoftwareWebView) {
                    var snifferWebView by remember { mutableStateOf<WebView?>(null) }
                    var activeSniffUrl by remember(targetEmbedUrl) { mutableStateOf(targetEmbedUrl) }
                    var iframeHops by remember(targetEmbedUrl) { mutableIntStateOf(0) }
                    val visitedIframeUrls = remember(targetEmbedUrl) { mutableSetOf(targetEmbedUrl) }
                    val probedSnifferCandidates = remember(targetEmbedUrl) {
                        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
                    }

                    fun isSameSniffUrl(reqUrl: String?): Boolean {
                        val a = reqUrl.orEmpty().trim().trimEnd('/').substringBefore('#')
                        val b = activeSniffUrl.trim().trimEnd('/').substringBefore('#')
                        return a.isNotBlank() && b.isNotBlank() && a.equals(b, ignoreCase = true)
                    }

                    fun registerBridgeOrJsMedia(rawCandidate: String) {
                        when {
                            rawCandidate.startsWith("SUB::") -> {
                                val parts = rawCandidate.removePrefix("SUB::").split("::", limit = 3)
                                if (parts.size == 3) {
                                    val subUrl = VideoStreamExtractor.cleanMediaUrl(parts[2].trim(), activeSniffUrl)
                                    if (subUrl.startsWith("http", ignoreCase = true) && !AdBlockerRules.isBlockedUrl(subUrl)) {
                                        val rawLang = parts[0].trim().ifBlank { "und" }
                                        val rawLabel = parts[1].trim().ifBlank {
                                            if (rawLang.startsWith("es", ignoreCase = true)) "Español" else "Subtítulos"
                                        }
                                        val subMime = if (subUrl.contains(".srt", ignoreCase = true)) {
                                            MimeTypes.APPLICATION_SUBRIP
                                        } else {
                                            MimeTypes.TEXT_VTT
                                        }
                                        val sub = com.streamnext.app.data.model.ExtractedSubtitle(
                                            url = subUrl,
                                            label = rawLabel,
                                            language = rawLang,
                                            mimeType = subMime
                                        )
                                        val existingPageSubs = capturedSubtitlesByUrl["__SNIFF_PAGE__"].orEmpty()
                                        if (existingPageSubs.none { it.url == subUrl }) {
                                            val updatedSubs = existingPageSubs + sub
                                            var nextMap = capturedSubtitlesByUrl + ("__SNIFF_PAGE__" to updatedSubs)
                                            val activeKey = capturedDirectUrl
                                            if (!activeKey.isNullOrBlank()) {
                                                val mergedForUrl = (nextMap[activeKey].orEmpty() + sub).distinctBy { it.url }
                                                nextMap = nextMap + (activeKey to mergedForUrl)
                                            }
                                            capturedSubtitlesByUrl = nextMap
                                        }
                                    }
                                }
                            }
                            rawCandidate.startsWith("MIME::HLS::") -> {
                                registerCapturedEmbedUrl(
                                    rawUrl = rawCandidate.removePrefix("MIME::HLS::").trim(),
                                    headers = emptyMap(),
                                    baseUrl = activeSniffUrl,
                                    trustMimeVerified = true,
                                    verifiedMimeHint = MimeTypes.APPLICATION_M3U8
                                )
                            }
                            rawCandidate.startsWith("MIME::DASH::") -> {
                                registerCapturedEmbedUrl(
                                    rawUrl = rawCandidate.removePrefix("MIME::DASH::").trim(),
                                    headers = emptyMap(),
                                    baseUrl = activeSniffUrl,
                                    trustMimeVerified = true,
                                    verifiedMimeHint = MimeTypes.APPLICATION_MPD
                                )
                            }
                            rawCandidate.startsWith("MIME::MP4::") -> {
                                registerCapturedEmbedUrl(
                                    rawUrl = rawCandidate.removePrefix("MIME::MP4::").trim(),
                                    headers = emptyMap(),
                                    baseUrl = activeSniffUrl,
                                    trustMimeVerified = true,
                                    verifiedMimeHint = MimeTypes.VIDEO_MP4
                                )
                            }
                            rawCandidate.startsWith("MIME::VIDEO::") -> {
                                val resolvedVideo = rawCandidate.removePrefix("MIME::VIDEO::").trim()
                                registerCapturedEmbedUrl(
                                    rawUrl = resolvedVideo,
                                    headers = emptyMap(),
                                    baseUrl = activeSniffUrl,
                                    trustMimeVerified = true,
                                    verifiedMimeHint = VideoStreamExtractor.inferMimeType(resolvedVideo)
                                )
                            }
                            rawCandidate.startsWith("http", ignoreCase = true) -> {
                                registerCapturedEmbedUrl(rawCandidate, emptyMap(), activeSniffUrl)
                            }
                        }
                    }

                    fun handleSnifferJsResult(raw: String?, wv: WebView?) {
                        val candidate = decodeEmbedJsString(raw)
                        if (playerError != null || candidate.isBlank()) return
                        if (candidate.startsWith("IFRAME::")) {
                            val nestedUrl = candidate.removePrefix("IFRAME::").trim()
                            val isValidNested = nestedUrl.startsWith("http", ignoreCase = true) &&
                                !AdBlockerRules.isBlockedUrl(nestedUrl) &&
                                nestedUrl !in visitedIframeUrls &&
                                iframeHops < 5 &&
                                (VideoHostMirrorResolver.isKnownVideoEmbedHost(nestedUrl) ||
                                    com.streamnext.app.data.extractor.UniversalImdbStreamProvider.isUniversalEmbedHost(nestedUrl) ||
                                    nestedUrl.contains("/embed", true) ||
                                    nestedUrl.contains("/player", true) ||
                                    nestedUrl.contains("/reproductor", true) ||
                                    nestedUrl.contains("um2.php", true) ||
                                    nestedUrl.contains("jkplayer", true) ||
                                    nestedUrl.contains("cserver", true) ||
                                    nestedUrl.contains("/e/", true) ||
                                    nestedUrl.contains("/v/", true) ||
                                    nestedUrl.contains("/f/", true) ||
                                    nestedUrl.contains("/d/", true) ||
                                    nestedUrl.contains("/ir/", true) ||
                                    nestedUrl.contains("/go/", true) ||
                                    nestedUrl.contains("/out/", true) ||
                                    nestedUrl.contains("trembed=", true) ||
                                    nestedUrl.contains("trid=", true) ||
                                    nestedUrl.contains("embed69", true) ||
                                    nestedUrl.contains("xupalace", true) ||
                                    nestedUrl.contains("damedamehoy", true) ||
                                    nestedUrl.contains("tomatomatela", true) ||
                                    nestedUrl.contains("vidhide", true) ||
                                    nestedUrl.contains("filemoon", true) ||
                                    nestedUrl.contains("streamwish", true) ||
                                    nestedUrl.contains("voe.", true) ||
                                    nestedUrl.contains("mixdrop", true) ||
                                    nestedUrl.contains("dood", true) ||
                                    nestedUrl.contains("streamtape", true) ||
                                    nestedUrl.contains("ok.ru", true) ||
                                    nestedUrl.contains("vk.com", true))
                            if (isValidNested && wv != null && wv === snifferWebView && capturedDirectUrl == null) {
                                val prevReferer = activeSniffUrl
                                iframeHops += 1
                                visitedIframeUrls.add(nestedUrl)
                                activeSniffUrl = nestedUrl
                                runCatching {
                                    wv.loadUrl(nestedUrl, mapOf("Referer" to prevReferer))
                                }
                            }
                            return
                        }
                        registerBridgeOrJsMedia(candidate)
                    }

                    LaunchedEffect(snifferWebView, targetEmbedUrl, rendererDied, playerError, isServerPinned) {
                        if (rendererDied || playerError != null) return@LaunchedEffect
                        val budget = ConnectionStabilityPolicy.computeEmbedSnifferWait(perfProfile.isLowEnd)
                        val tickDelayMs = 200L
                        var elapsedMs = 0L
                        var allowedMs = budget.baseWaitMs
                        var extensionsUsed = 0
                        var lastObservedProgress = snifferPageProgress
                        var lastObservedHops = iframeHops
                        var ticks = 0
                        connectionPhase = if (isServerPinned) ServerConnectionPhase.PINNED_WAITING else ServerConnectionPhase.PROBING_EMBED

                        while (elapsedMs < allowedMs || isServerPinned) {
                            delay(tickDelayMs)
                            ticks++
                            elapsedMs += tickDelayMs
                            if (ticks % 5 == 0) {
                                connectionElapsedSec = (elapsedMs / 1_000L).toInt()
                            }
                            val wv = snifferWebView
                            if (rendererDied || capturedDirectUrl != null || playerError != null) {
                                return@LaunchedEffect
                            }
                            val madeProgress = (snifferPageProgress in 1..99 && snifferPageProgress != lastObservedProgress) ||
                                iframeHops > lastObservedHops
                            if (madeProgress) {
                                lastObservedProgress = snifferPageProgress
                                lastObservedHops = iframeHops
                                if (extensionsUsed < budget.maxExtensions && (allowedMs - elapsedMs) <= 2_500L) {
                                    extensionsUsed += 1
                                    allowedMs += budget.extensionOnActivityMs
                                }
                            }
                            if (wv != null) {
                                // Early synthetic center taps (200ms, 600ms, 1.2s, 2.0s, 3.2s) to wake up click-to-play overlays immediately
                                if ((ticks == 1 || ticks == 3 || ticks == 6 || ticks == 10 || ticks == 16) && wv.width > 0 && wv.height > 0) {
                                    runCatching {
                                        val cx = wv.width / 2f
                                        val cy = wv.height / 2f
                                        val now = SystemClock.uptimeMillis()
                                        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cx, cy, 0)
                                        val up = MotionEvent.obtain(now, now + 45L, MotionEvent.ACTION_UP, cx, cy, 0)
                                        wv.dispatchTouchEvent(down)
                                        wv.dispatchTouchEvent(up)
                                        down.recycle()
                                        up.recycle()
                                    }
                                }
                                if (ticks <= 10 || ticks % 2 == 0) {
                                    runCatching {
                                        wv.evaluateJavascript(AUTO_PLAY_SNIFF_JS) { raw ->
                                            handleSnifferJsResult(raw, wv)
                                        }
                                    }
                                }
                            }
                            if (isServerPinned && elapsedMs >= budget.maxTotalWaitMs * 2) {
                                break
                            }
                        }
                        if (capturedDirectUrl == null && playerError == null) {
                            val userSelectedThisOption = isServerPinned || userManuallySelectedStreamIndex == selectedStreamIndex
                            if (PlaybackOptionRouter.shouldEscalateToDeepNativeReprobe(
                                    userSelectedOrPinned = userSelectedThisOption,
                                    hasAlreadyRetriedDeep = hasRetriedUserEmbedDeepNative,
                                    isOffline = session.isOfflinePlayback,
                                    bestDeepNativeTargetUrl = bestDeepNativeTargetUrl
                                )
                            ) {
                                hasRetriedUserEmbedDeepNative = true
                                engineMode = PlaybackEngineMode.EXO_DEEP_NATIVE
                                useLocalProxyForExo = true
                                deepNativeAlternateUa = !deepNativeAlternateUa
                                webViewReloadNonce++
                                liveRecoveryMessage = "Nivel 3 · Extractor Nativo Profundo re-escaneando..."
                                isBuffering = true
                                playerError = null
                            } else if (!isServerPinned) {
                                advanceToNextServer(
                                    failedUrl = targetEmbedUrl,
                                    errorReason = "El servidor ${currentStream.label} no devolvió un flujo de video a tiempo."
                                )
                            }
                        }
                    }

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
                                        // Allow non-ad UI images so anti-adblock / bot checks render play controls normally
                                        loadsImagesAutomatically = true
                                        blockNetworkImage = false
                                        mediaPlaybackRequiresUserGesture = false
                                        javaScriptCanOpenWindowsAutomatically = false
                                        setSupportMultipleWindows(false)
                                        cacheMode = WebSettings.LOAD_NO_CACHE
                                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        val wantDesktop = if (deepNativeAlternateUa) !session.useDesktopMode else session.useDesktopMode
                                        val defaultSnifferUa = if (wantDesktop) {
                                            DefaultWebPageFetcher.DESKTOP_UA
                                        } else {
                                            DefaultWebPageFetcher.MOBILE_UA
                                        }
                                        userAgentString = if (deepNativeAlternateUa) {
                                            defaultSnifferUa
                                        } else {
                                            currentStream.userAgent.ifBlank { defaultSnifferUa }
                                        }
                                        allowFileAccess = false
                                        allowContentAccess = false
                                    }
                                    addJavascriptInterface(
                                        CineHubSnifferBridge { capturedUrl ->
                                            post {
                                                if (playerError == null && snifferWebView === this) {
                                                    registerBridgeOrJsMedia(capturedUrl)
                                                }
                                            }
                                        },
                                        "__cinehubBridge"
                                    )
                                    var lastResourceSniffAtMs = 0L
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            super.onProgressChanged(view, newProgress)
                                            if (view === snifferWebView) {
                                                snifferPageProgress = newProgress
                                            }
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString().orEmpty()
                                        if (AdBlockerRules.shouldBlockRequest(reqUrl, isNavigation = request?.isForMainFrame == true, pageUrl = activeSniffUrl)) {
                                            return AdBlockerRules.emptyBlockedResponse()
                                        }
                                        val cleanReq = VideoStreamExtractor.cleanMediaUrl(reqUrl, activeSniffUrl)
                                        val reqHeaders = request?.requestHeaders.orEmpty()
                                        if (isSniffedMediaUrl(cleanReq) && cleanReq !in failedDirectUrls) {
                                            view?.post {
                                                if (playerError == null && view === snifferWebView) {
                                                    registerCapturedEmbedUrl(cleanReq, reqHeaders, activeSniffUrl)
                                                }
                                            }
                                        } else {
                                            val lowerNoQuery = cleanReq.substringBefore('?').substringBefore('#').lowercase()
                                            val lowerFull = cleanReq.lowercase()
                                            val hasSegmentOrStreamHint = lowerFull.contains("m3u8") ||
                                                lowerFull.contains("hls") ||
                                                lowerFull.contains("mp4") ||
                                                lowerFull.contains("mpd") ||
                                                lowerFull.contains("video") ||
                                                lowerFull.contains("stream") ||
                                                lowerFull.contains("segment")
                                            val isHeadlessBloatAsset = request?.isForMainFrame != true && !hasSegmentOrStreamHint && (
                                                lowerNoQuery.endsWith(".css") ||
                                                    lowerNoQuery.endsWith(".woff") ||
                                                    lowerNoQuery.endsWith(".woff2") ||
                                                    lowerNoQuery.endsWith(".ttf") ||
                                                    lowerNoQuery.endsWith(".otf") ||
                                                    lowerNoQuery.endsWith(".eot") ||
                                                    lowerNoQuery.endsWith(".ico") ||
                                                    lowerNoQuery.endsWith(".svg") ||
                                                    lowerNoQuery.endsWith(".png") ||
                                                    lowerNoQuery.endsWith(".jpg") ||
                                                    lowerNoQuery.endsWith(".jpeg") ||
                                                    lowerNoQuery.endsWith(".webp") ||
                                                    lowerNoQuery.endsWith(".gif")
                                                )
                                            if (isHeadlessBloatAsset) {
                                                return AdBlockerRules.emptyBlockedResponse()
                                            }
                                            if (
                                                request?.isForMainFrame != true &&
                                                cleanReq.startsWith("http", ignoreCase = true) &&
                                                cleanReq !in failedDirectUrls &&
                                                !VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer(cleanReq) &&
                                                !AdBlockerRules.isBlockedUrl(cleanReq)
                                            ) {
                                            val cleanPathLower = lowerNoQuery
                                            val isObviousWebAsset = cleanPathLower.endsWith(".js") ||
                                                cleanPathLower.endsWith(".css") ||
                                                cleanPathLower.endsWith(".woff") ||
                                                cleanPathLower.endsWith(".woff2") ||
                                                cleanPathLower.endsWith(".ttf") ||
                                                cleanPathLower.endsWith(".png") ||
                                                cleanPathLower.endsWith(".jpg") ||
                                                cleanPathLower.endsWith(".jpeg") ||
                                                cleanPathLower.endsWith(".webp") ||
                                                cleanPathLower.endsWith(".gif") ||
                                                cleanPathLower.endsWith(".svg") ||
                                                cleanPathLower.endsWith(".ico") ||
                                                cleanPathLower.endsWith(".json") ||
                                                cleanPathLower.endsWith(".html") ||
                                                cleanPathLower.endsWith(".php") ||
                                                cleanPathLower.endsWith(".ts") ||
                                                cleanPathLower.endsWith(".m4s")
                                            val secFetchDest = entriesIgnoreCaseGet(reqHeaders, "Sec-Fetch-Dest")
                                            val rangeHdr = entriesIgnoreCaseGet(reqHeaders, "Range")
                                            val acceptHdr = entriesIgnoreCaseGet(reqHeaders, "Accept")
                                            val lowerReq = cleanReq.lowercase()
                                            val hasStreamHintInTokenUrl = lowerReq.contains("m3u8") ||
                                                lowerReq.contains("hls") ||
                                                lowerReq.contains("mpd") ||
                                                lowerReq.contains("manifest") ||
                                                lowerReq.contains("master") ||
                                                lowerReq.contains("playlist") ||
                                                lowerReq.contains("/stream") ||
                                                lowerReq.contains("/video") ||
                                                lowerReq.contains("/play") ||
                                                lowerReq.contains("token=") ||
                                                lowerReq.contains("expires=") ||
                                                lowerReq.contains("sig=")
                                            val looksLikeTokenizedVideoReq = !isObviousWebAsset && (
                                                secFetchDest.equals("video", ignoreCase = true) ||
                                                    (rangeHdr.startsWith("bytes=0", ignoreCase = true) &&
                                                        !acceptHdr.contains("text/html", ignoreCase = true) &&
                                                        !acceptHdr.contains("image/", ignoreCase = true)) ||
                                                    ((secFetchDest.equals("empty", ignoreCase = true) || secFetchDest.isBlank()) &&
                                                        hasStreamHintInTokenUrl &&
                                                        !acceptHdr.contains("text/html", ignoreCase = true) &&
                                                        !acceptHdr.contains("image/", ignoreCase = true))
                                                )
                                            if (looksLikeTokenizedVideoReq && probedSnifferCandidates.add(cleanReq)) {
                                                val pageSnap = activeSniffUrl
                                                coroutineScope.launch(Dispatchers.IO) {
                                                    runCatching {
                                                        val reqBuilder = okhttp3.Request.Builder()
                                                            .url(cleanReq)
                                                            .header("Range", "bytes=0-511")
                                                        reqHeaders.forEach { (hk, hv) ->
                                                            if (!hk.equals("Host", true) &&
                                                                !hk.equals("Range", true) &&
                                                                !hk.equals("Content-Length", true) &&
                                                                hv.isNotBlank()
                                                            ) {
                                                                reqBuilder.header(hk, hv.replace("\r", "").replace("\n", "").trim())
                                                            }
                                                        }
                                                        if (entriesIgnoreCaseGet(reqHeaders, "Referer").isBlank() && pageSnap.startsWith("http", true)) {
                                                            reqBuilder.header("Referer", pageSnap)
                                                        }
                                                        okHttpClientH2.newCall(reqBuilder.build()).execute().use { resp ->
                                                            if (!resp.isSuccessful && resp.code != 206) return@use
                                                            val ct = resp.header("Content-Type").orEmpty().lowercase()
                                                            if (ct.contains("text/html") || ct.contains("application/xhtml")) return@use
                                                            val bytes = resp.body?.source()?.let { src ->
                                                                src.request(512L)
                                                                src.buffer.clone().readByteArray(minOf(src.buffer.size, 512L))
                                                            } ?: ByteArray(0)
                                                            val peekStr = String(bytes, Charsets.UTF_8).trimStart()
                                                            val peekLow = peekStr.lowercase()
                                                            if (peekLow.startsWith("<!doctype") || peekLow.startsWith("<html") || peekLow.startsWith("<head")) {
                                                                return@use
                                                            }
                                                            val isMp4Box = bytes.size >= 8 &&
                                                                bytes[4] == 'f'.code.toByte() &&
                                                                bytes[5] == 't'.code.toByte() &&
                                                                bytes[6] == 'y'.code.toByte() &&
                                                                bytes[7] == 'p'.code.toByte()
                                                            val isEbml = bytes.size >= 4 &&
                                                                bytes[0] == 0x1A.toByte() &&
                                                                bytes[1] == 0x45.toByte() &&
                                                                bytes[2] == 0xDF.toByte() &&
                                                                bytes[3] == 0xA3.toByte()
                                                            val detectedMime = when {
                                                                ct.contains("mpegurl") || peekStr.startsWith("#EXTM3U") -> MimeTypes.APPLICATION_M3U8
                                                                ct.contains("dash+xml") || peekLow.contains("<mpd") -> MimeTypes.APPLICATION_MPD
                                                                ct.startsWith("video/") || isMp4Box || isEbml ->
                                                                    ct.substringBefore(';').trim().ifBlank { MimeTypes.VIDEO_MP4 }
                                                                else -> null
                                                            }
                                                            if (detectedMime != null) {
                                                                val contentRange = resp.header("Content-Range").orEmpty()
                                                                val totalBytes = contentRange.substringAfter('/', "").trim().toLongOrNull()
                                                                    ?: resp.header("Content-Length")?.trim()?.toLongOrNull()
                                                                    ?: -1L
                                                                val isTinyBinary = detectedMime.startsWith("video/") && totalBytes in 1L until 65_536L
                                                                if (!isTinyBinary) {
                                                                    view?.post {
                                                                        if (playerError == null && view === snifferWebView) {
                                                                            registerCapturedEmbedUrl(
                                                                                rawUrl = cleanReq,
                                                                                headers = reqHeaders,
                                                                                baseUrl = pageSnap,
                                                                                trustMimeVerified = true,
                                                                                verifiedMimeHint = detectedMime
                                                                            )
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
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onLoadResource(view: WebView?, url: String?) {
                                        super.onLoadResource(view, url)
                                        if (view == null || view !== snifferWebView || capturedDirectUrl != null) return
                                        val cleanRes = VideoStreamExtractor.cleanMediaUrl(url.orEmpty(), activeSniffUrl)
                                        if (isSniffedMediaUrl(cleanRes) && cleanRes !in failedDirectUrls) {
                                            view.post {
                                                if (playerError == null && view === snifferWebView) {
                                                    registerCapturedEmbedUrl(cleanRes, emptyMap(), activeSniffUrl)
                                                }
                                            }
                                        }
                                        val lower = url.orEmpty().lowercase()
                                        val nowMs = System.currentTimeMillis()
                                        if ((lower.endsWith(".js") || lower.contains("player") || lower.contains("embed")) &&
                                            nowMs - lastResourceSniffAtMs >= 350L
                                        ) {
                                            lastResourceSniffAtMs = nowMs
                                            runCatching {
                                                view.evaluateJavascript(AUTO_PLAY_SNIFF_JS) { raw ->
                                                    handleSnifferJsResult(raw, view)
                                                }
                                            }
                                        }
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val target = request?.url?.toString().orEmpty()
                                        if (!target.startsWith("http", ignoreCase = true) ||
                                            AdBlockerRules.shouldBlockRequest(target, isNavigation = true, pageUrl = activeSniffUrl)
                                        ) {
                                            return true
                                        }
                                        val cleanTarget = VideoStreamExtractor.cleanMediaUrl(target, activeSniffUrl)
                                        if (isSniffedMediaUrl(cleanTarget) && cleanTarget !in failedDirectUrls) {
                                            val reqHeaders = request?.requestHeaders.orEmpty()
                                            view?.post {
                                                if (playerError == null && view === snifferWebView) {
                                                    registerCapturedEmbedUrl(cleanTarget, reqHeaders, activeSniffUrl)
                                                }
                                            }
                                            return true
                                        }
                                        if (ProtectionShieldManager.isDomainTemporarilyBypassed(activeSniffUrl)) {
                                            return false
                                        }
                                        // Allow same host, video embeds, CDN token redirects, and player chains
                                        val currentHost = runCatching { URI(activeSniffUrl).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
                                        val targetHost = runCatching { URI(target).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
                                        val looksPlayerHop = VideoHostMirrorResolver.isKnownVideoEmbedHost(target) ||
                                            VideoStreamExtractor.isDirectVideoUrl(target) ||
                                            target.contains("/embed", true) ||
                                            target.contains("/player", true) ||
                                            target.contains("/reproductor", true) ||
                                            target.contains("um2.php", true) ||
                                            target.contains("jkplayer", true) ||
                                            target.contains("cserver", true) ||
                                            target.contains("/e/", true) ||
                                            target.contains("/v/", true) ||
                                            target.contains("/f/", true) ||
                                            target.contains("/d/", true) ||
                                            target.contains("trembed=", true) ||
                                            target.contains("trid=", true) ||
                                            target.contains("embed69", true) ||
                                            target.contains("xupalace", true) ||
                                            target.contains("damedamehoy", true) ||
                                            target.contains("tomatomatela", true) ||
                                            target.contains("/play", true) ||
                                            target.contains("/watch", true) ||
                                            target.contains("stream", true) ||
                                            target.contains("video", true) ||
                                            target.contains("cloudflare", true) ||
                                            target.contains("challenges.", true)
                                        if (currentHost.isNotBlank() && targetHost.isNotBlank() && targetHost != currentHost &&
                                            !targetHost.endsWith(".$currentHost") &&
                                            !looksPlayerHop
                                        ) {
                                            if (ProtectionShieldManager.stateFlow.value.adBlockerEnabled) {
                                                ProtectionShieldManager.recordBlocked(AdBlockCategory.POPUP_OR_REDIRECT)
                                            }
                                            return true
                                        }
                                        if (!allowDirectPage &&
                                            VideoStreamExtractor.isLikelyWebPageNotEmbed(target, session.detailUrl)
                                        ) {
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        if (view == null || view !== snifferWebView) return
                                        runCatching {
                                            view.evaluateJavascript(
                                                DefaultWebPageFetcher.buildHeadlessSafeShimJs(
                                                    disableWebGl = useSoftwareWebView || DefaultWebPageFetcher.isSoftwareWebViewRecommended()
                                                ),
                                                null
                                            )
                                            view.evaluateJavascript(AUTO_PLAY_SNIFF_JS) { raw ->
                                                handleSnifferJsResult(raw, view)
                                            }
                                        }
                                    }

                                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                                        super.onPageCommitVisible(view, url)
                                        if (view == null || view !== snifferWebView) return
                                        val shield = ProtectionShieldManager.stateFlow.value
                                        runCatching {
                                            if (shield.adBlockerEnabled) {
                                                view.evaluateJavascript(
                                                    AdBlockerRules.buildCosmeticAdBlockJs(shield.adBlockerStrictMode),
                                                    null
                                                )
                                            }
                                            view.evaluateJavascript(AUTO_PLAY_SNIFF_JS) { raw ->
                                                handleSnifferJsResult(raw, view)
                                            }
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (view == null || view !== snifferWebView) return
                                        runCatching { CookieManager.getInstance().flush() }
                                        val shield = ProtectionShieldManager.stateFlow.value
                                        runCatching {
                                            if (shield.adBlockerEnabled) {
                                                view.evaluateJavascript(
                                                    AdBlockerRules.buildCosmeticAdBlockJs(shield.adBlockerStrictMode),
                                                    null
                                                )
                                            }
                                            view.evaluateJavascript(AUTO_PLAY_SNIFF_JS) { raw ->
                                                handleSnifferJsResult(raw, view)
                                            }
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        val status = errorResponse?.statusCode ?: 0
                                        if (iframeHops > 0 && !isSameSniffUrl(request?.url?.toString())) {
                                            return
                                        }
                                        if (request?.isForMainFrame == true &&
                                            (status == 404 || status == 410 || status == 451) &&
                                            capturedDirectUrl == null &&
                                            playerError == null
                                        ) {
                                            view?.post {
                                                if (view === snifferWebView && capturedDirectUrl == null && playerError == null) {
                                                    advanceToNextServer(
                                                        failedUrl = targetEmbedUrl,
                                                        errorReason = "El servidor ${currentStream.label} respondió HTTP $status."
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        val errCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            error?.errorCode ?: WebViewClient.ERROR_UNKNOWN
                                        } else {
                                            WebViewClient.ERROR_UNKNOWN
                                        }
                                        val isUnsupportedOrAborted = errCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME ||
                                            errCode == WebViewClient.ERROR_UNKNOWN
                                        if (iframeHops > 0 && !isSameSniffUrl(request?.url?.toString())) {
                                            return
                                        }
                                        if (!isUnsupportedOrAborted &&
                                            request?.isForMainFrame == true &&
                                            capturedDirectUrl == null &&
                                            playerError == null
                                        ) {
                                            view?.post {
                                                if (view === snifferWebView && capturedDirectUrl == null && playerError == null) {
                                                    advanceToNextServer(
                                                        failedUrl = targetEmbedUrl,
                                                        errorReason = "Error al conectar con ${currentStream.label}."
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        handler?.cancel()
                                        if (capturedDirectUrl == null && playerError == null) {
                                            view?.post {
                                                if (view === snifferWebView && capturedDirectUrl == null && playerError == null) {
                                                    advanceToNextServer(
                                                        failedUrl = targetEmbedUrl,
                                                        errorReason = "Error de certificado SSL en ${currentStream.label}."
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        rendererDied = true
                                        DefaultWebPageFetcher.recordRendererCrash()
                                        if (snifferWebView === view) {
                                            snifferWebView = null
                                        }
                                        view?.post {
                                            runCatching {
                                                (view.parent as? ViewGroup)?.removeView(view)
                                                view.webViewClient = WebViewClient()
                                                view.removeAllViews()
                                                view.destroy()
                                            }
                                        }
                                        if (!useSoftwareWebView && !DefaultWebPageFetcher.shouldSkipBackgroundWebView()) {
                                            useSoftwareWebView = true
                                            rendererDied = false
                                            webViewReloadNonce++
                                            isBuffering = true
                                            playerError = null
                                        } else {
                                            advanceToNextServer(
                                                failedUrl = targetEmbedUrl,
                                                errorReason = "No se pudo completar la extracción automática en este servidor."
                                            )
                                        }
                                        return true
                                    }
                                }
                                    val headers = if (currentStream.refererUrl.isNotBlank()) {
                                        mapOf("Referer" to currentStream.refererUrl)
                                    } else emptyMap()
                                    // Asignar snifferWebView ANTES de loadUrl para no perder callbacks tempranos ni hooks JS
                                    snifferWebView = this
                                    loadUrl(targetEmbedUrl, headers)
                                }
                            }.getOrElse {
                                View(ctx).apply {
                                    post {
                                        advanceToNextServer(
                                            failedUrl = targetEmbedUrl,
                                            errorReason = "WebView no disponible; cambiando a servidor alternativo."
                                        )
                                    }
                                }
                            }
                        },
                        onRelease = { view ->
                            val wv = view as? WebView ?: return@AndroidView
                            if (snifferWebView === wv) {
                                snifferWebView = null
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
                        modifier = Modifier
                            .size(width = 360.dp, height = 220.dp)
                            .alpha(0f)
                    )
                }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (playerError == null) {
                        if (isMinimized) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp),
                                    strokeWidth = 3.dp
                                )
                                Text(
                                    text = if (isRefreshingStreams) {
                                        "Renovando enlaces del servidor..."
                                    } else {
                                        "Conectando con ${currentStream.label}..."
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = "Servidor ${attemptedStreamIndices.size} de ${session.streams.size} · Detección automática",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.72f)
                                )
                                if (shieldState.adBlockerEnabled) {
                                    Surface(
                                        color = Color(0xFF10B981).copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.50f)),
                                        modifier = Modifier.testTag("player_loading_shield_pill")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Shield,
                                                contentDescription = "Escudo AdBlocker activo",
                                                tint = Color(0xFF34D399),
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Escudo activo · ${shieldState.totalBlockedCount} bloqueados",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF6EE7B7)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        } // end videoSurfaceContainerModifier

        if (isMinimized) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 126.dp, end = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = session.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val miniStatus = when {
                            playerError != null -> "Error · Toca para abrir"
                            !isDeviceOnline -> "Sin conexión a Internet"
                            activeDirectUrl == null -> "Conectando ${currentStream.label}..."
                            isBuffering -> "Cargando..."
                            isPlaying -> "Reproduciendo · ${session.subtitle}"
                            else -> "Pausado · ${session.subtitle}"
                        }
                        Text(
                            text = miniStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (activeDirectUrl != null && isDeviceOnline && playerError == null) {
                        IconButton(
                            onClick = {
                                activeExoPlayer?.let { p ->
                                    if (p.isPlaying) p.pause() else p.play()
                                }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .tvFocusRing(shape = CircleShape)
                                .testTag("mini_player_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    IconButton(
                        onClick = { onExpand?.invoke() },
                        modifier = Modifier
                            .size(44.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("mini_player_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Expandir reproductor",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(44.dp)
                            .tvFocusRing(shape = CircleShape)
                            .testTag("mini_player_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar película",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (durationMs > 0L) {
                    LinearProgressIndicator(
                        progress = { (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .align(Alignment.BottomCenter)
                    )
                }
            }
        }

        // Fullscreen tap-triggered HUD & settings overlay (100% Native & unlocked)
        if (!isMinimized && controlsVisible && !isScreenLocked && playerError == null) {
            val playerReducedGraphics = com.streamnext.app.core.LocalUiPerformanceState.current?.reducedGraphics ?: true
            Box(modifier = Modifier.fillMaxSize()) {
                // Top HUD overlay bar
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .then(
                            if (playerReducedGraphics) {
                                Modifier.background(Color(0xC2000000))
                            } else {
                                Modifier.background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color(0xDC000000), Color(0x88000000), Color.Transparent)
                                    )
                                )
                            }
                        )
                        .displayCutoutPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    val minTitleReserve = if (maxWidth >= 420.dp) 96.dp else 4.dp
                    val maxActionRowWidth = if (isTv) {
                        (maxWidth - 260.dp).coerceAtLeast(360.dp)
                    } else {
                        (maxWidth - 24.dp - 48.dp - 48.dp - minTitleReserve).coerceIn(192.dp, 480.dp)
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        if (!isTv) {
                            IconButton(
                                onClick = { onMinimize?.invoke() ?: onClose() },
                                modifier = Modifier
                                    .size(48.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("native_player_back_button")
                            ) {
                                Icon(
                                    imageVector = if (onMinimize != null) {
                                        Icons.Rounded.KeyboardArrowDown
                                    } else {
                                        Icons.AutoMirrored.Rounded.ArrowBack
                                    },
                                    contentDescription = if (onMinimize != null) {
                                        "Minimizar para seguir navegando"
                                    } else {
                                        "Volver"
                                    },
                                    tint = Color.White
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val isVidHideBadge = currentStream.label.contains("VidHide", ignoreCase = true) ||
                                com.streamnext.app.data.extractor.VidHideHostingService.isVidHideUrl(currentStream.url) ||
                                (activeDirectUrl != null && com.streamnext.app.data.extractor.VidHideHostingService.isVidHideUrl(activeDirectUrl))
                            val isPersonalServerBadge = session.sourceName.contains("Servidor", ignoreCase = true) ||
                                currentStream.label.contains("Mi Servidor", ignoreCase = true)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isVidHideBadge || isPersonalServerBadge) {
                                    Surface(
                                        color = if (isVidHideBadge) Color(0xFF06B6D4) else Color(0xFF10B981),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = if (isVidHideBadge) "VidHide Fast Player" else "Mi Servidor",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF042F2E),
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (shieldState.adBlockerEnabled) {
                                    Surface(
                                        color = Color(0xFF10B981).copy(alpha = 0.22f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.55f)),
                                        modifier = Modifier.testTag("player_topbar_shield_badge")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Shield,
                                                contentDescription = "Escudo AdBlocker activo",
                                                tint = Color(0xFF34D399),
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "${shieldState.totalBlockedCount}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF6EE7B7)
                                            )
                                        }
                                    }
                                }
                            }
                            val activeBadge = enhancementConfig.summaryBadge()
                            val telemetrySuffix = buildString {
                                if (sourceVideoWidth > 0 && sourceVideoHeight > 0) {
                                    append(" · ${sourceVideoHeight}p")
                                }
                                val baseFps = if (sourceFrameRate > 1f) sourceFrameRate.roundToInt() else 0
                                val outFps = VideoEnhancementMath.computeEffectiveOutputFps(
                                    sourceFrameRate,
                                    enhancementConfig.frameInterpolation
                                )
                                if (enhancementConfig.frameInterpolation != FrameInterpolationMode.OFF) {
                                    val srcLabel = if (baseFps > 0) "$baseFps" else "24"
                                    if (vsyncTelemetry.engineActive && vsyncTelemetry.measuredOutputFps > 0) {
                                        append(" · $srcLabel→${vsyncTelemetry.measuredOutputFps} FPS REAL (VSync MEMC)")
                                    } else {
                                        append(" · $srcLabel→$outFps FPS (VSync MEMC)")
                                    }
                                } else if (baseFps > 0) {
                                    append(" · $baseFps FPS")
                                }
                                if (activeBadge.isNotBlank()) {
                                    append(" · $activeBadge")
                                }
                            }
                            Text(
                                text = (if (activeDirectUrl != null) {
                                    "${session.subtitle} · ${currentStream.label}"
                                } else {
                                    "${session.subtitle} · Conectando ${currentStream.label}"
                                }) + telemetrySuffix,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (isTv) {
                            // Calm, uncluttered Apple-TV-style labeled action pills for D-pad navigation
                            Row(
                                modifier = Modifier
                                    .widthIn(max = maxActionRowWidth)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TvHudPillButton(
                                    icon = Icons.Rounded.Subtitles,
                                    label = "Servidores / Audio",
                                    selected = showQuickTracksSheet,
                                    onClick = {
                                        touchOverlay()
                                        showSettingsPanel = false
                                        showServerSelector = false
                                        showEpisodesPanel = false
                                        showEngineOverlay = false
                                        quickTracksInitialTab = QuickTrackTab.SERVERS
                                        showQuickTracksSheet = !showQuickTracksSheet
                                    },
                                    modifier = Modifier.testTag("native_player_tracks_and_servers_button")
                                )
                                if (session.episodes.isNotEmpty() && onSelectEpisode != null) {
                                    TvHudPillButton(
                                        icon = Icons.Rounded.Movie,
                                        label = "Episodios",
                                        selected = showEpisodesPanel,
                                        onClick = {
                                            touchOverlay()
                                            showSettingsPanel = false
                                            showQuickTracksSheet = false
                                            showServerSelector = false
                                            showEpisodesPanel = !showEpisodesPanel
                                        },
                                        modifier = Modifier.testTag("native_player_episodes_button")
                                    )
                                }
                                if (session.hasNextEpisode && onNextEpisode != null) {
                                    TvHudPillButton(
                                        icon = Icons.Rounded.SkipNext,
                                        label = "Siguiente",
                                        selected = false,
                                        enabled = !isResolvingNextEpisode,
                                        onClick = {
                                            touchOverlay()
                                            onNextEpisode()
                                        },
                                        modifier = Modifier.testTag("native_player_next_episode_button")
                                    )
                                }
                                TvHudPillButton(
                                    icon = Icons.Rounded.Tune,
                                    label = "Calidad / HDR",
                                    selected = showSettingsPanel || enhancementConfig.hasAnyEnhancement,
                                    onClick = {
                                        touchOverlay()
                                        showServerSelector = false
                                        showQuickTracksSheet = false
                                        showSettingsPanel = !showSettingsPanel
                                    },
                                    modifier = Modifier.testTag("native_player_settings_button")
                                )
                                if (!session.isOfflinePlayback) {
                                    TvHudPillButton(
                                        icon = Icons.Rounded.NetworkCheck,
                                        label = "Motor",
                                        selected = showEngineOverlay,
                                        onClick = {
                                            touchOverlay()
                                            showSettingsPanel = false
                                            showServerSelector = false
                                            showEpisodesPanel = false
                                            showQuickTracksSheet = false
                                            showEngineOverlay = !showEngineOverlay
                                        },
                                        modifier = Modifier.testTag("native_player_engine_selector_button")
                                    )
                                }
                                TvHudPillButton(
                                    icon = Icons.Rounded.Close,
                                    label = "Cerrar",
                                    selected = false,
                                    onClick = onClose,
                                    modifier = Modifier.testTag("native_player_close_button")
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .widthIn(max = maxActionRowWidth)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Quick on-screen Audio, Subtitles & All-Servers selector (always first & immediately reachable)
                                IconButton(
                                    onClick = {
                                        touchOverlay()
                                        showSettingsPanel = false
                                        showServerSelector = false
                                        showEpisodesPanel = false
                                        showEngineOverlay = false
                                        quickTracksInitialTab = QuickTrackTab.SERVERS
                                        showQuickTracksSheet = !showQuickTracksSheet
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tvFocusRing(shape = CircleShape)
                                        .testTag("native_player_tracks_and_servers_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Subtitles,
                                        contentDescription = "Audio, subtítulos y servidores",
                                        tint = if (showQuickTracksSheet) MaterialTheme.colorScheme.primary else Color.White
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        touchOverlay()
                                        showServerSelector = false
                                        showQuickTracksSheet = false
                                        showSettingsPanel = !showSettingsPanel
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tvFocusRing(shape = CircleShape)
                                        .testTag("native_player_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = "Ajustes de reproducción e interpolación FPS",
                                        tint = if (showSettingsPanel || enhancementConfig.hasAnyEnhancement) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color.White
                                        }
                                    )
                                }

                                if (session.streams.size > 1) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            showSettingsPanel = false
                                            showEngineOverlay = false
                                            showQuickTracksSheet = false
                                            showServerSelector = !showServerSelector
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_servers_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.HighQuality,
                                            contentDescription = "Servidores",
                                            tint = if (showServerSelector) MaterialTheme.colorScheme.primary else Color.White
                                        )
                                    }
                                }

                                if (session.episodes.isNotEmpty() && onSelectEpisode != null) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            showSettingsPanel = false
                                            showQuickTracksSheet = false
                                            showServerSelector = false
                                            showEpisodesPanel = !showEpisodesPanel
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_episodes_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Movie,
                                            contentDescription = "Episodios de la serie",
                                            tint = if (showEpisodesPanel) MaterialTheme.colorScheme.primary else Color.White
                                        )
                                    }
                                }

                                if (session.hasNextEpisode && onNextEpisode != null) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            onNextEpisode()
                                        },
                                        enabled = !isResolvingNextEpisode,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_next_episode_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipNext,
                                            contentDescription = "Siguiente episodio",
                                            tint = Color.White
                                        )
                                    }
                                }

                                if (!session.isOfflinePlayback) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            showSettingsPanel = false
                                            showServerSelector = false
                                            showEpisodesPanel = false
                                            showQuickTracksSheet = false
                                            showEngineOverlay = !showEngineOverlay
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_engine_selector_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.NetworkCheck,
                                            contentDescription = "Motor de reproducción y test vivo de servidores",
                                            tint = if (showEngineOverlay) MaterialTheme.colorScheme.tertiary else Color.White
                                        )
                                    }
                                }

                                if (onMinimize != null) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            onMinimize()
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_minimize_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FullscreenExit,
                                            contentDescription = "Minimizar reproductor",
                                            tint = Color.White
                                        )
                                    }
                                }

                                if (onSaveToPersonalServer != null &&
                                    !session.sourceName.equals(com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_NAME, ignoreCase = true)
                                ) {
                                    IconButton(
                                        onClick = {
                                            touchOverlay()
                                            val targetStream = activeDirectUrl ?: currentStream.url
                                            onSaveToPersonalServer(
                                                session.title,
                                                session.detailUrl,
                                                targetStream,
                                                session.posterUrl,
                                                session.mediaType
                                            )
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .tvFocusRing(shape = CircleShape)
                                            .testTag("native_player_save_server_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudUpload,
                                            contentDescription = "Guardar en Mi Servidor",
                                            tint = Color(0xFF10B981)
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        touchOverlay()
                                        onBookmarkClick()
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tvFocusRing(shape = CircleShape)
                                        .testTag("native_player_bookmark_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkAdd,
                                        contentDescription = "Guardar en marcadores",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            IconButton(
                                onClick = onClose,
                                modifier = Modifier
                                    .size(48.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("native_player_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cerrar película",
                                    tint = Color.White
                                )
                            }
                        }
                    }

                    val languageBadgeText = activeLanguageDecision?.hudBadge
                        ?: NativeMediaIntegrityGuard.classifyStreamLanguage(currentStream).badgeLabel.takeIf { it.isNotBlank() }
                        ?: if (session.stayStrictlyNative) "ES · Nativo" else ""
                    val crossSiteBadgeText = when {
                        session.isSearchingCrossSiteStreams -> "Buscando en todas las páginas..."
                        session.crossSiteDiscoveryNote.isNotBlank() -> session.crossSiteDiscoveryNote
                        else -> ""
                    }
                    val discardedCount = discardedStreamReasons.size
                    if (languageBadgeText.isNotBlank() || crossSiteBadgeText.isNotBlank() || discardedCount > 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 2.dp)
                                .testTag("native_player_integrity_status_bar")
                        ) {
                            if (languageBadgeText.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = EmeraldAccent.copy(alpha = 0.22f),
                                    modifier = Modifier.testTag("native_player_language_badge")
                                ) {
                                    Text(
                                        text = languageBadgeText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (crossSiteBadgeText.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color.White.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .testTag("native_player_cross_site_badge")
                                ) {
                                    Text(
                                        text = crossSiteBadgeText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.92f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (discardedCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = AmberAccent.copy(alpha = 0.24f),
                                    modifier = Modifier.testTag("native_player_discarded_badge")
                                ) {
                                    Text(
                                        text = "$discardedCount descartado${if (discardedCount > 1) "s" else ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Keep ALL playback options visible (never delete servers; mark corrupt ones clearly)
                    val visibleServerEntries = session.streams.withIndex().toList()
                    if (showServerSelector && visibleServerEntries.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            visibleServerEntries.forEach { (idx, stream) ->
                                val isCorrupt = stream.url in discardedStreamReasons || stream.url in failedDirectUrls
                                FilterChip(
                                    selected = idx == selectedStreamIndex,
                                    onClick = {
                                        touchOverlay()
                                        val savedPos = maxOf(
                                            activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                                            lastHealthyPositionMs,
                                            currentPosMs
                                        )
                                        resumePositionMs = savedPos
                                        failedDirectUrls = failedDirectUrls - stream.url
                                        discardedStreamReasons = discardedStreamReasons - stream.url
                                        attemptedStreamIndices = attemptedStreamIndices + idx
                                        selectedStreamIndex = idx
                                        playerError = null
                                        isBuffering = true
                                        showServerSelector = false
                                    },
                                    leadingIcon = if (stream.isVerified && !isCorrupt) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "Enlace verificado",
                                                tint = EmeraldAccent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    label = {
                                        Text(
                                            if (isCorrupt) "${stream.label} · Omitido" else stream.label
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = Color.White,
                                        labelColor = if (isCorrupt) AmberAccent else Color.White
                                    ),
                                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                                )
                            }
                        }
                    }
                }
                }

                // Center Play/Pause & +/-10s transport controls when stream is active
                if (activeDirectUrl != null && !isBuffering && !showSettingsPanel) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Color(0x99000000),
                            shape = CircleShape
                        ) {
                            IconButton(
                                onClick = {
                                    touchOverlay()
                                    activeExoPlayer?.let { p ->
                                        p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                                    }
                                },
                                modifier = Modifier
                                    .size(52.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("native_player_rewind_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay10,
                                    contentDescription = "Retroceder 10 segundos",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape
                        ) {
                            IconButton(
                                onClick = {
                                    touchOverlay()
                                    activeExoPlayer?.let { p ->
                                        if (p.isPlaying) p.pause() else p.play()
                                    }
                                },
                                modifier = Modifier
                                    .size(64.dp)
                                    .focusRequester(playPauseFocusRequester)
                                    .tvFocusRing(shape = CircleShape, focusColor = Color.White)
                                    .testTag("native_player_play_pause_button")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }

                        Surface(
                            color = Color(0x99000000),
                            shape = CircleShape
                        ) {
                            IconButton(
                                onClick = {
                                    touchOverlay()
                                    activeExoPlayer?.let { p ->
                                        val nextPos = p.currentPosition + 10_000L
                                        val clamped = if (durationMs > 0L) nextPos.coerceAtMost(durationMs) else nextPos
                                        p.seekTo(clamped)
                                    }
                                },
                                modifier = Modifier
                                    .size(52.dp)
                                    .tvFocusRing(shape = CircleShape)
                                    .testTag("native_player_forward_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Forward10,
                                    contentDescription = "Adelantar 10 segundos",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                }

                // Bottom seekbar + quick toggles when ExoPlayer stream is active
                if (activeDirectUrl != null && !showSettingsPanel) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .then(
                                if (playerReducedGraphics) {
                                    Modifier.background(Color(0xCC000000))
                                } else {
                                    Modifier.background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, Color(0x99000000), Color(0xE0000000))
                                        )
                                    )
                                }
                            )
                            .displayCutoutPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        if (durationMs > 0L) {
                            val displayPositionMs = if (isScrubbing) scrubPreviewMs.toLong() else currentPosMs
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = formatPlayerTime(displayPositionMs),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White
                                )
                                Slider(
                                    value = displayPositionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                                    onValueChange = { value ->
                                        touchOverlay()
                                        isScrubbing = true
                                        scrubPreviewMs = value
                                    },
                                    onValueChangeFinished = {
                                        touchOverlay()
                                        val targetMs = scrubPreviewMs.toLong()
                                        userSeekedNearEnd = durationMs > 0L && targetMs >= (durationMs * 0.85).toLong()
                                        activeExoPlayer?.seekTo(targetMs)
                                        currentPosMs = targetMs
                                        isScrubbing = false
                                    },
                                    valueRange = 0f..durationMs.toFloat(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .onPreviewKeyEvent { keyEvent ->
                                            if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                            when (keyEvent.nativeKeyEvent.keyCode) {
                                                AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                    activeExoPlayer?.let { p ->
                                                        val nextPos = (p.currentPosition + 10_000L).coerceAtMost(durationMs)
                                                        p.seekTo(nextPos)
                                                        currentPosMs = nextPos
                                                    }
                                                    touchOverlay()
                                                    true
                                                }
                                                AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                                    activeExoPlayer?.let { p ->
                                                        val prevPos = (p.currentPosition - 10_000L).coerceAtLeast(0L)
                                                        p.seekTo(prevPos)
                                                        currentPosMs = prevPos
                                                    }
                                                    touchOverlay()
                                                    true
                                                }
                                                else -> false
                                            }
                                        }
                                )
                                Text(
                                    text = formatPlayerTime(durationMs),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (durationMs <= 0L) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "EN VIVO",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                Surface(
                                    color = Color(0x70FFFFFF).copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .clickable {
                                            touchOverlay()
                                            val modes = VideoAspectMode.entries
                                            val nextAspect = modes[(modes.indexOf(enhancementConfig.aspectMode) + 1) % modes.size]
                                            val updated = enhancementConfig.copy(aspectMode = nextAspect)
                                            enhancementConfig = updated
                                            VideoEnhancementPreferences.save(context, updated)
                                        }
                                        .testTag("native_player_aspect_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AspectRatio,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = enhancementConfig.aspectMode.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White
                                        )
                                    }
                                }

                                // Touch Screen Lock button (phone/tablet touchscreens only; avoid locking TV remote users)
                                if (!isTv) {
                                    Surface(
                                        color = Color.White.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                        modifier = Modifier
                                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                            .clickable {
                                                isScreenLocked = true
                                                showUnlockPrompt = true
                                                controlsVisible = false
                                                showSettingsPanel = false
                                                showEpisodesPanel = false
                                                showServerSelector = false
                                            }
                                            .testTag("native_player_lock_button")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = "Bloquear pantalla",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Bloquear",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }

                                // Quick Sleep Timer cycle button (Off -> 15 -> 30 -> 45 -> 60 -> Off)
                                val timerActive = sleepTimerRemainingSec != null
                                val timerLabel = sleepTimerRemainingSec?.let { rem ->
                                    val mins = rem / 60
                                    val secs = rem % 60
                                    String.format("%02d:%02d", mins, secs)
                                } ?: "Temp."
                                Surface(
                                    color = if (timerActive) Color(0xFF7C3AED) else Color.White.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (timerActive) Color(0xFFC4B5FD) else Color.White.copy(alpha = 0.22f)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .clickable {
                                            touchOverlay()
                                            sleepTimerFinishedBanner = false
                                            val currentMins = sleepTimerRemainingSec?.let { (it + 59) / 60 }
                                            val nextMins = when {
                                                currentMins == null -> 15
                                                currentMins <= 15 -> 30
                                                currentMins <= 30 -> 45
                                                currentMins <= 45 -> 60
                                                else -> null
                                            }
                                            sleepTimerRemainingSec = nextMins?.times(60)
                                        }
                                        .testTag("native_player_sleep_timer_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Bedtime,
                                            contentDescription = "Temporizador de apagado",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = timerLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = if (enhancementConfig.hasAnyEnhancement) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.White.copy(alpha = 0.14f)
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (enhancementConfig.hasAnyEnhancement) Color.Transparent else Color.White.copy(alpha = 0.24f)
                                ),
                                modifier = Modifier
                                    .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                    .clickable {
                                        touchOverlay()
                                        showSettingsPanel = true
                                    }
                                    .testTag("native_player_quick_enhance_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (enhancementConfig.hasAnyEnhancement) {
                                            "Cine: ${enhancementConfig.summaryBadge()}"
                                        } else {
                                            "HDR, Atmos, FPS y DLSS"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Before/After Original Preview Banner (0ms live shader bypass)
        if (!isMinimized && isCompareOriginalActive && playerError == null) {
            Surface(
                color = Color(0xE6F59E0B),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(top = 18.dp)
                    .clickable { isCompareOriginalActive = false }
                    .testTag("player_compare_original_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Compare,
                        contentDescription = null,
                        tint = Color(0xFF1C1917),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "VISTA ORIGINAL (SIN FILTROS) · Toca para volver",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1C1917)
                    )
                }
            }
        }

        // Floating Brightness / Volume vertical drag gesture HUD pill
        val activeGestureLabel = gestureHudLabel
        if (!isMinimized && activeGestureLabel != null && playerError == null) {
            Surface(
                color = Color(0xD9101016),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(top = if (isCompareOriginalActive) 66.dp else 20.dp)
                    .testTag("player_gesture_hud")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (gestureHudIsBrightness) Icons.Rounded.Brightness6 else Icons.Rounded.VolumeUp,
                        contentDescription = activeGestureLabel,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "$activeGestureLabel $gestureHudPercent%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    LinearProgressIndicator(
                        progress = { (gestureHudPercent / 100f).coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.25f),
                        modifier = Modifier
                            .width(72.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }
        }

        // Sleep Timer auto-pause banner
        if (!isMinimized && sleepTimerFinishedBanner && playerError == null) {
            Surface(
                color = Color(0xE6312E81),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFFA5B4FC).copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(top = 68.dp)
                    .clickable { sleepTimerFinishedBanner = false }
                    .testTag("player_sleep_timer_finished_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = Color(0xFFC4B5FD),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Temporizador finalizado · Reproducción pausada",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
            }
        }

        // Floating Unlock Screen Pill when Touch Lock is active
        if (!isMinimized && isScreenLocked && showUnlockPrompt && playerError == null) {
            Button(
                onClick = {
                    isScreenLocked = false
                    showUnlockPrompt = false
                    controlsVisible = true
                    touchOverlay()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xE6101016),
                    contentColor = Color.White
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 28.dp)
                    .height(48.dp)
                    .tvFocusRing(shape = RoundedCornerShape(24.dp))
                    .testTag("native_player_unlock_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.LockOpen,
                    contentDescription = "Desbloquear pantalla",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Desbloquear pantalla", fontWeight = FontWeight.SemiBold)
            }
        }

        // Video Settings & Frame Interpolation / Motion Blur / Bloom Panel
        if (!isMinimized && showSettingsPanel && !isScreenLocked && playerError == null) {
            VideoEnhancementSettingsOverlay(
                config = enhancementConfig,
                sourceWidth = sourceVideoWidth,
                sourceHeight = sourceVideoHeight,
                sourceFps = sourceFrameRate,
                glFallbackNote = glEffectsRuntimeNote,
                isLightweightGpuTier = perfProfile.isLowEnd ||
                    glHealthState.hasAnyDegradation,
                isVSyncMemcActive = useVSyncMemc,
                vsyncTelemetry = vsyncTelemetry,
                autoCalibrationSummary = autoCalibrationSummary,
                onToggleAutoCalibration = { enabled ->
                    touchOverlay()
                    val nextConfig = if (enabled) {
                        val calibrated = VideoEnhancementMath.computeAutoVisualCalibration(
                            baseConfig = enhancementConfig.copy(autoQualityCalibration = true),
                            sourceWidth = sourceVideoWidth,
                            sourceHeight = sourceVideoHeight,
                            sourceBitrateBps = sourceVideoBitrateBps,
                            isLowEnd = perfProfile.isLowEnd,
                            contentTitle = session.title,
                            sourceName = session.sourceName,
                            streamLabel = currentStream.label
                        )
                        autoCalibrationSummary = calibrated.summaryLabel
                        calibrated.config
                    } else {
                        enhancementConfig.copy(autoQualityCalibration = false)
                    }
                    ColorToneManager.updateLiveColorConfig(nextConfig.hdrColorConfig)
                    LiveVideoEnhancementManager.syncFromConfig(nextConfig)
                    val nextHealth = glHealthState.resetForChangedEffects(enhancementConfig, nextConfig)
                    glHealthState = nextHealth
                    glEffectsRuntimeNote = nextHealth.lastStatusMessage
                    resumePositionMs = activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: resumePositionMs
                    enhancementConfig = nextConfig
                    VideoEnhancementPreferences.save(context, nextConfig)
                },
                isCompareOriginalActive = isCompareOriginalActive,
                onToggleCompareOriginal = { active ->
                    touchOverlay()
                    isCompareOriginalActive = active
                },
                sleepTimerMinutesActive = sleepTimerRemainingSec?.let { (it + 59) / 60 },
                onSelectSleepTimerMinutes = { mins ->
                    touchOverlay()
                    sleepTimerFinishedBanner = false
                    sleepTimerRemainingSec = mins?.times(60)
                },
                onConfigChange = { updated ->
                    touchOverlay()
                    // Re-seleccionar Hz reintenta el motor MEMC desde cero.
                    if (updated.frameInterpolation != enhancementConfig.frameInterpolation) {
                        memcFailureRetries = 0
                        vsyncMemcFailed = false
                    }
                    ColorToneManager.updateLiveColorConfig(updated.hdrColorConfig)
                    LiveVideoEnhancementManager.syncFromConfig(updated)
                    val nextHealth = glHealthState.resetForChangedEffects(enhancementConfig, updated)
                    glHealthState = nextHealth
                    glEffectsRuntimeNote = nextHealth.lastStatusMessage
                    resumePositionMs = activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: resumePositionMs
                    enhancementConfig = updated
                    VideoEnhancementPreferences.save(context, updated)
                },
                onClose = {
                    touchOverlay()
                    showSettingsPanel = false
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(16.dp)
            )
        }

        if (!isMinimized && showEpisodesPanel && playerError == null && session.episodes.isNotEmpty() && onSelectEpisode != null) {
            NativePlayerEpisodesOverlay(
                episodes = session.episodes,
                currentIndex = session.currentEpisodeIndex,
                isResolving = isResolvingNextEpisode,
                onSelect = { ep, idx ->
                    touchOverlay()
                    showEpisodesPanel = false
                    onSelectEpisode.invoke(ep, idx)
                },
                onClose = {
                    touchOverlay()
                    showEpisodesPanel = false
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(16.dp)
            )
        }

        if (!isMinimized && nextEpisodeCountdown && session.hasNextEpisode) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 96.dp, start = 16.dp, end = 16.dp)
                    .testTag("next_episode_countdown_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Siguiente episodio en 8 s",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Reproduciendo automáticamente…",
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    TextButton(
                        onClick = {
                            nextEpisodeCountdown = false
                            onNextEpisode?.invoke()
                        },
                        modifier = Modifier.testTag("next_episode_play_now")
                    ) { Text("Ver ahora", color = Color(0xFF7DD3FC)) }
                    TextButton(
                        onClick = { nextEpisodeCountdown = false },
                        modifier = Modifier.testTag("next_episode_cancel")
                    ) { Text("Cancelar", color = Color.White.copy(alpha = 0.8f)) }
                }
            }
        }

        if (!isMinimized && showQuickTracksSheet) {
            PlayerQuickTracksSheet(
                streams = session.streams,
                selectedStreamIndex = selectedStreamIndex,
                failedDirectUrls = failedDirectUrls,
                discardedReasonsByUrl = discardedStreamReasons,
                audioOptions = liveAudioOptions,
                subtitleOptions = liveSubtitleOptions,
                subtitlesDisabled = userDisabledSubtitles,
                initialTab = quickTracksInitialTab,
                isServerPinned = isServerPinned,
                onTogglePinServer = if (!session.isOfflinePlayback) {
                    {
                        touchOverlay()
                        isServerPinned = !isServerPinned
                    }
                } else null,
                onSelectServer = { idx ->
                    touchOverlay()
                    selectPlaybackOption(idx)
                    showQuickTracksSheet = false
                },
                onSelectAudio = { option ->
                    touchOverlay()
                    PlayerQuickTrackExtractor.applyAudioSelection(activeExoPlayer, option)
                    liveAudioOptions = liveAudioOptions.map { it.copy(isSelected = it.id == option.id) }
                    showQuickTracksSheet = false
                },
                onSelectSubtitle = { option ->
                    touchOverlay()
                    userDisabledSubtitles = (option == null)
                    PlayerQuickTrackExtractor.applySubtitleSelection(activeExoPlayer, option)
                    liveSubtitleOptions = liveSubtitleOptions.map {
                        it.copy(isSelected = option != null && it.id == option.id)
                    }
                    showQuickTracksSheet = false
                },
                subtitleTextScale = subtitleTextScaleState,
                onSubtitleTextScaleChange = { scale ->
                    touchOverlay()
                    subtitleTextScaleState = scale
                    streamNextPrefs.subtitleTextScale = scale
                },
                subtitleDelayMs = subtitleDelayMsState,
                onSubtitleDelayChange = { delay ->
                    touchOverlay()
                    subtitleDelayMsState = delay
                    streamNextPrefs.subtitleDelayMs = delay
                    pendingNegativeDelayCues = null
                },
                skipIntroMode = skipIntroModeState,
                onSkipIntroModeChange = { mode ->
                    touchOverlay()
                    skipIntroModeState = mode
                    streamNextPrefs.skipIntroMode = mode
                    dismissedSkipSegmentEndMs = -1L
                },
                onMarkIntroEndHere = {
                    touchOverlay()
                    val pos = activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: currentPosMs
                    if (pos > 15_000L) {
                        learnedIntroSegment = learnedSkipMarkers.saveIntroEnd(session.title, pos)
                        showQuickTracksSheet = false
                    }
                },
                onClose = {
                    touchOverlay()
                    showQuickTracksSheet = false
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(16.dp)
            )
        }

        val showConnectionStatusPill = !isMinimized &&
            !session.isOfflinePlayback &&
            isDeviceOnline &&
            playerError == null &&
            ((isBuffering && !isCurrentUrlReady) || isServerPinned)

        if (showConnectionStatusPill) {
            val statusLabel = ConnectionStabilityPolicy.formatConnectionStatusLabel(
                phase = connectionPhase,
                serverLabel = currentStream.label,
                isServerPinned = isServerPinned,
                elapsedSec = connectionElapsedSec
            )
            Surface(
                color = Color(0xE00A0A0F),
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    1.dp,
                    if (isServerPinned) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(top = 62.dp, start = 16.dp, end = 16.dp)
                    .testTag("native_player_connection_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isBuffering && !isCurrentUrlReady) {
                        CircularProgressIndicator(
                            color = if (connectionPhase.isReceivingData) Color(0xFF34D399) else MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp)
                    )
                    Surface(
                        onClick = {
                            touchOverlay()
                            isServerPinned = !isServerPinned
                        },
                        color = if (isServerPinned) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.White.copy(alpha = 0.14f)
                        },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("native_player_pin_server_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = if (isServerPinned) "Desfijar servidor" else "Fijar servidor",
                                tint = if (isServerPinned) Color.White else Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (isServerPinned) "Fijado" else "Fijar",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        val spanishSuggestionTarget = suggestedSpanishStreamIdx?.let { idx ->
            session.streams.getOrNull(idx)?.takeIf { idx != selectedStreamIndex && it.url !in failedDirectUrls }
        }
        if (!isMinimized && spanishSuggestionTarget != null && !dismissedSpanishSuggestion && playerError == null && isCurrentUrlReady) {
            Surface(
                color = Color(0xE60B111C),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (controlsVisible) 108.dp else 24.dp, start = 16.dp, end = 16.dp)
                    .testTag("native_player_spanish_suggestion_pill")
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Translate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Opción en Español disponible",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        onClick = {
                            val idx = suggestedSpanishStreamIdx ?: return@Surface
                            touchOverlay()
                            val savedPos = maxOf(
                                activeExoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                                lastHealthyPositionMs,
                                currentPosMs
                            )
                            resumePositionMs = savedPos
                            suggestedSpanishStreamIdx = null
                            isServerPinned = false
                            attemptedStreamIndices = attemptedStreamIndices + idx
                            selectedStreamIndex = idx
                            playerError = null
                            isBuffering = true
                        },
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("native_player_spanish_suggestion_switch")
                    ) {
                        Text(
                            text = "Cambiar",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = { dismissedSpanishSuggestion = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("native_player_spanish_suggestion_dismiss")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Descartar aviso de idioma",
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // 4A: botón Saltar intro/outro (marcador aprendido, heurística u outro).
        val skipSegment = if (!isMinimized && playerError == null && durationMs > 0L &&
            skipIntroModeState != "OFF"
        ) {
            com.streamnext.app.features.SkipSegmentEngine.activeSegment(
                positionMs = currentPosMs,
                durationMs = durationMs,
                learned = learnedIntroSegment,
                heuristicIntroEnabled = skipIntroModeState == "AUTO",
                outroEnabled = skipOutroEnabledState
            )?.takeIf { it.endMs != dismissedSkipSegmentEndMs }
        } else null
        if (skipSegment != null) {
            Surface(
                onClick = {
                    touchOverlay()
                    if (skipIntroModeState == "AUTO") {
                        activeExoPlayer?.seekTo(skipSegment.endMs)
                    } else {
                        activeExoPlayer?.seekTo(skipSegment.endMs)
                    }
                },
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = if (controlsVisible) 108.dp else 28.dp, end = 20.dp)
                    .testTag("native_player_skip_segment_button")
            ) {
                Text(
                    text = skipSegment.kind.buttonLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        // Compartir con marca de tiempo + selector rápido de calidad forzada (5A).
        if (!isMinimized && playerError == null && activeDirectUrl != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = if (controlsVisible) 108.dp else 28.dp, start = 16.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        touchOverlay()
                        val pos = activeExoPlayer?.currentPosition
                            ?.coerceAtLeast(0L) ?: currentPosMs
                        com.streamnext.app.features.ShareLinks.launchShare(
                            context = context,
                            detailUrl = session.detailUrl.ifBlank { session.title },
                            title = session.title,
                            positionMs = pos
                        )
                    },
                    color = Color(0xE60B111C),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.testTag("native_player_share_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Compartir en este minuto",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Compartir",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                val forcedLabel = VideoResolutionPreference.entries
                    .firstOrNull { it.name == forcedQualityState }?.shortLabel ?: "Auto"
                Surface(
                    onClick = {
                        touchOverlay()
                        val order = listOf(
                            "AUTO", "UHD_4K", "FHD_1080P", "HD_720P", "SD_480P", "SD_360P", "PERFORMANCE"
                        )
                        val next = order[(order.indexOf(forcedQualityState).coerceAtLeast(0) + 1) % order.size]
                        forcedQualityState = next
                        streamNextPrefs.forcedQuality = next
                    },
                    color = Color(0xE60B111C),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.testTag("native_player_forced_quality_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.HighQuality,
                            contentDescription = "Calidad forzada",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Calidad: $forcedLabel",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // A3: senal en vivo de la resolucion. Mientras se resuelve un enlace
        // (que ya no se cuelga, gracias al presupuesto global) se le dice al
        // usuario en que fase esta, en vez de un "Cargando video..." mudo.
        val streamResolution by StreamResolutionBus.state.collectAsStateWithLifecycle()

        val activeRecoveryBannerText = when {
            aiRecoveryState is PlaybackAiUiState.Analyzing -> aiRecoveryState.stage
            liveRecoveryMessage != null -> liveRecoveryMessage
            streamResolution.isWaiting -> streamResolution.statusLabelOrNull()
            else -> null
        }
        if (!isMinimized && activeRecoveryBannerText != null && playerError == null && !showConnectionStatusPill) {
            Surface(
                color = Color(0xD90A0A0D),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(top = 18.dp)
                    .testTag("native_player_live_recovery_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = activeRecoveryBannerText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = Color.White
                    )
                }
            }
        }

        if (!isMinimized && isDeviceOnline && activeDirectUrl != null && isBuffering && playerError == null && liveRecoveryMessage == null && !showConnectionStatusPill) {
            Surface(
                color = Color.Black.copy(alpha = 0.74f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp
                    )
                    Text(
                        text = if (isRefreshingStreams) "Actualizando servidor..." else streamResolution.statusLabelOrNull() ?: "Cargando video...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
        }

        if (!isMinimized) {
        playerError?.let { errMsg ->
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 460.dp)
                    .padding(24.dp)
                    .testTag("native_player_error_card")
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No se pudo reproducir el video",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (aiRecoveryState !is PlaybackAiUiState.Idle) {
                        Surface(
                            color = when (aiRecoveryState) {
                                is PlaybackAiUiState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                is PlaybackAiUiState.Recovered -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                                is PlaybackAiUiState.Analyzing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                PlaybackAiUiState.Idle -> Color.Transparent
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                when (aiRecoveryState) {
                                    is PlaybackAiUiState.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                                    is PlaybackAiUiState.Recovered -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                                    is PlaybackAiUiState.Analyzing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    PlaybackAiUiState.Idle -> Color.Transparent
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("native_player_ai_status_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                when (aiRecoveryState) {
                                    is PlaybackAiUiState.Analyzing -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = aiRecoveryState.stage,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    is PlaybackAiUiState.Recovered -> {
                                        Text(
                                            text = "Diagnóstico IA: ${aiRecoveryState.diagnosis.diagnosisSummary}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        Text(
                                            text = aiRecoveryState.appliedOutcome,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (aiRecoveryState.diagnosis.recommendedAction == PlaybackAiAction.DEEP_NATIVE_EXTRACT ||
                                            aiRecoveryState.diagnosis.recommendedAction == PlaybackAiAction.MANUAL_CAPTCHA_VERIFY
                                        ) {
                                            Text(
                                                text = "Nota: Si el servidor exige verificación reCAPTCHA humana, usa \"Verificar sitio web manualmente\" o elige otro servidor espejo.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = AmberAccent
                                            )
                                        }
                                    }
                                    is PlaybackAiUiState.Error -> {
                                        Text(
                                            text = "Asistente IA sin conexión: ${aiRecoveryState.message}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    PlaybackAiUiState.Idle -> Unit
                                }
                            }
                        }
                    }
                    if (!session.isOfflinePlayback && onTriggerAiRecovery != null) {
                        Button(
                            onClick = {
                                hasAutoTriggeredAiRecovery = true
                                failedDirectUrls = failedDirectUrls - currentStream.url
                                onTriggerAiRecovery(
                                    activeDirectUrl ?: currentStream.url,
                                    errMsg,
                                    0
                                )
                            },
                            enabled = aiRecoveryState !is PlaybackAiUiState.Analyzing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("native_player_ai_recovery_button")
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (aiRecoveryState is PlaybackAiUiState.Analyzing) {
                                    "IA analizando bloqueos..."
                                } else {
                                    "Asistente IA · Reparar / Saltar reCAPTCHA"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = {
                            failedDirectUrls = emptySet()
                            hasRefreshedSessionStreams = true
                            headerVariant = 0
                            useHttp1ForStream = false
                            forcedMimeType = null
                            recoveryAttemptsForUrl = 0
                            isCurrentUrlReady = false
                            if (onRefreshStreams != null) {
                                isBuffering = true
                                playerError = null
                                coroutineScope.launch {
                                    val refreshed = onRefreshStreams()
                                    if (!refreshed) {
                                        val initial = session.streams.getOrNull(session.initialStreamIndex)
                                        attemptedStreamIndices = setOf(session.initialStreamIndex)
                                        selectedStreamIndex = session.initialStreamIndex
                                        capturedFallbackUrls = emptyList()
                                        capturedDirectUrl = if (initial?.isDirectMedia == true) initial.url else null
                                        networkRecoveryNonce++
                                        webViewReloadNonce++
                                    }
                                }
                            } else {
                                attemptedStreamIndices = setOf(session.initialStreamIndex)
                                selectedStreamIndex = session.initialStreamIndex
                                val initial = session.streams.getOrNull(session.initialStreamIndex)
                                capturedFallbackUrls = emptyList()
                                capturedDirectUrl = if (initial?.isDirectMedia == true) initial.url else null
                                playerError = null
                                isBuffering = true
                                networkRecoveryNonce++
                                webViewReloadNonce++
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusRing()
                            .testTag("native_player_retry_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reintentar y renovar servidores")
                    }

                    if (isServerPinned) {
                        OutlinedButton(
                            onClick = {
                                isServerPinned = false
                                advanceToNextServer(
                                    failedUrl = activeDirectUrl ?: currentStream.url,
                                    errorReason = errMsg
                                )
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("native_player_error_unpin_button")
                        ) {
                            Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Desfijar y cambiar servidor")
                        }
                    }

                    if (!session.isOfflinePlayback) {
                        Button(
                            onClick = {
                                val failingUrl = activeDirectUrl ?: currentStream.url
                                failedDirectUrls = failedDirectUrls - currentStream.url - failingUrl
                                discardedStreamReasons = discardedStreamReasons - currentStream.url - failingUrl
                                demotedToEmbedUrls = demotedToEmbedUrls - currentStream.url - failingUrl
                                ResolvedStreamCache.invalidateUrl(currentStream.url)
                                ResolvedStreamCache.invalidateUrl(failingUrl)
                                engineMode = PlaybackEngineMode.EXO_DEEP_NATIVE
                                useLocalProxyForExo = true
                                deepNativeAlternateUa = !deepNativeAlternateUa
                                if (!currentStream.isDirectMedia) {
                                    capturedDirectUrl = null
                                }
                                webViewReloadNonce++
                                playerError = null
                                isBuffering = true
                                liveRecoveryMessage = "Nivel 3 · Extractor Nativo Profundo re-escaneando..."
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = Color(0xFF041418)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                                .testTag("native_player_error_deep_native_button")
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Extractor Nativo Profundo (Re-escanear)", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (!session.isOfflinePlayback) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    showEngineOverlay = true
                                    runInPlayerLiveDiagnostics()
                                },
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .tvFocusRing()
                                    .testTag("native_player_error_engine_button")
                            ) {
                                Icon(
                                    Icons.Rounded.NetworkCheck,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Motor / Test", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { launchExternalPlayerNow() },
                                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .tvFocusRing()
                                    .testTag("native_player_error_external_button")
                            ) {
                                Icon(
                                    Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = EmeraldAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Externo", color = EmeraldAccent, maxLines = 1)
                            }
                        }
                        if (onOpenInInternalWebPlayer != null) {
                            OutlinedButton(
                                onClick = {
                                    val targetUrl = currentStream.url.takeIf { it.startsWith("http", true) }
                                        ?: session.detailUrl
                                    onOpenInInternalWebPlayer(targetUrl, session.title)
                                },
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .tvFocusRing()
                                    .testTag("native_player_error_internal_web_button")
                            ) {
                                Icon(
                                    Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reproducir en Web Integrado", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    if (session.streams.size > 1) {
                        OutlinedButton(
                            onClick = {
                                playerError = null
                                controlsVisible = true
                                showServerSelector = true
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .tvFocusRing()
                        ) {
                            Text("Elegir otro servidor (${session.streams.size})")
                        }
                    }

                    OutlinedButton(
                        onClick = onClose,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusRing()
                    ) {
                        Text("Volver")
                    }
                }
            }
        }

        if (showEngineOverlay) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable { showEngineOverlay = false }
                )
                val activeTierLabel = when {
                    engineMode == PlaybackEngineMode.EXO_DEEP_NATIVE || hasEscalatedToDeepNative ->
                        CascadeTier.DEEP_NATIVE_EXTRACTOR.label
                    useLocalProxyForExo -> CascadeTier.PROXY_EXO.label
                    else -> CascadeTier.DIRECT_EXO.label
                }
                PlaybackEngineSelectorOverlay(
                    selectedMode = engineMode,
                    activeTierLabel = activeTierLabel,
                    isDomainBypassed = isCurrentDomainBypassed,
                    isTestingServers = isTestingServers,
                    streams = session.streams,
                    selectedStreamIndex = selectedStreamIndex,
                    diagnosticsByUrl = serverDiagnostics,
                    onSelectMode = { chosen ->
                        engineMode = chosen
                        showEngineOverlay = false
                        playerError = null
                        failedDirectUrls = failedDirectUrls - currentStream.url
                        discardedStreamReasons = discardedStreamReasons - currentStream.url
                        demotedToEmbedUrls = demotedToEmbedUrls - currentStream.url
                        forcedMimeType = null
                        triedMimeTypes = emptySet()
                        headerVariant = 0
                        recoveryAttemptsForUrl = 0
                        when (chosen) {
                            PlaybackEngineMode.AUTO_CASCADE -> {
                                hasEscalatedToDeepNative = false
                                hasRetriedUserEmbedDeepNative = false
                                useLocalProxyForExo = false
                                isBuffering = true
                            }
                            PlaybackEngineMode.EXO_DIRECT_NO_PROXY -> {
                                useLocalProxyForExo = false
                                isBuffering = true
                            }
                            PlaybackEngineMode.EXO_LOCAL_PROXY -> {
                                useLocalProxyForExo = true
                                isBuffering = true
                            }
                            PlaybackEngineMode.EXO_DEEP_NATIVE -> {
                                useLocalProxyForExo = true
                                deepNativeAlternateUa = !deepNativeAlternateUa
                                if (!currentStream.isDirectMedia) {
                                    capturedDirectUrl = null
                                }
                                webViewReloadNonce++
                                liveRecoveryMessage = "Extractor Nativo Profundo · Proxy Local + JS activo"
                                isBuffering = true
                            }
                            PlaybackEngineMode.EXTERNAL_PLAYER -> {
                                if (session.stayStrictlyNative) {
                                    engineMode = PlaybackEngineMode.EXO_DIRECT_NO_PROXY
                                    liveRecoveryMessage = "Reproducción bloqueada en el reproductor nativo"
                                } else {
                                    launchExternalPlayerNow()
                                }
                            }
                        }
                    },
                    onToggleDomainBypass = { toggleCurrentDomainBypass() },
                    onRunLiveDiagnostics = { runInPlayerLiveDiagnostics() },
                    onSelectStream = { idx ->
                        selectPlaybackOption(idx)
                        showEngineOverlay = false
                    },
                    onOpenExternal = {
                        showEngineOverlay = false
                        if (session.stayStrictlyNative) {
                            liveRecoveryMessage = "Reproducción bloqueada en el reproductor nativo"
                        } else {
                            launchExternalPlayerNow()
                        }
                    },
                    onOpenInternalWeb = if (!session.isOfflinePlayback && onOpenInInternalWebPlayer != null) {
                        {
                            showEngineOverlay = false
                            val targetUrl = currentStream.url.takeIf { it.startsWith("http", true) }
                                ?: session.detailUrl
                            onOpenInInternalWebPlayer(targetUrl, session.title)
                        }
                    } else null,
                    onClose = { showEngineOverlay = false },
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
        }
    }
}

@Composable
private fun TvHudPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.14f),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.26f)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .tvFocusRing(shape = RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun NativePlayerEpisodesOverlay(
    episodes: List<ExtractedEpisode>,
    currentIndex: Int,
    isResolving: Boolean,
    onSelect: (ExtractedEpisode, Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    val closeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) runCatching { closeFocusRequester.requestFocus() }
    }
    val seasons = remember(episodes) { episodes.map { it.seasonNumber }.distinct().sorted() }
    var selectedSeason by remember(seasons, currentIndex, episodes) {
        mutableIntStateOf(
            episodes.getOrNull(currentIndex)?.seasonNumber ?: seasons.firstOrNull() ?: 1
        )
    }
    val visibleEpisodes = remember(episodes, selectedSeason) {
        episodes.filter { it.seasonNumber == selectedSeason }
    }

    Surface(
        color = Color(0xEE141418),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
            .widthIn(max = 440.dp)
            .heightIn(max = 520.dp)
            .fillMaxHeight(0.82f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Episodios de la serie",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "${episodes.size} episodios disponibles",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(closeFocusRequester)
                        .tvFocusRing(shape = CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar selector",
                        tint = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (seasons.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    seasons.forEach { season ->
                        val count = episodes.count { it.seasonNumber == season }
                        FilterChip(
                            selected = selectedSeason == season,
                            onClick = { selectedSeason = season },
                            label = { Text("Temporada $season ($count)") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White
                            ),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(visibleEpisodes) { _, ep ->
                    val absoluteIndex = episodes.indexOf(ep)
                    val isCurrent = absoluteIndex == currentIndex
                    Surface(
                        color = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color(0x33FFFFFF),
                        shape = MaterialTheme.shapes.medium,
                        border = if (isCurrent) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .tvFocusRing(shape = MaterialTheme.shapes.medium)
                            .clickable(enabled = !isResolving) {
                                onSelect(ep, absoluteIndex)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isCurrent) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Reproducir",
                                    tint = if (isCurrent) Color.White else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "E${ep.episodeNumber} · ${ep.title.ifBlank { "Episodio ${ep.episodeNumber}" }}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isCurrent) "Reproduciendo ahora" else "Temporada ${ep.seasonNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isResolving && isCurrent) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoEnhancementSettingsOverlay(
    config: VideoEnhancementConfig,
    sourceWidth: Int,
    sourceHeight: Int,
    sourceFps: Float,
    glFallbackNote: String?,
    isLightweightGpuTier: Boolean = false,
    isVSyncMemcActive: Boolean = false,
    vsyncTelemetry: VSyncMemcTelemetry = VSyncMemcTelemetry(),
    autoCalibrationSummary: String = "",
    onToggleAutoCalibration: (Boolean) -> Unit = {},
    isCompareOriginalActive: Boolean = false,
    onToggleCompareOriginal: (Boolean) -> Unit = {},
    sleepTimerMinutesActive: Int? = null,
    onSelectSleepTimerMinutes: (Int?) -> Unit = {},
    onConfigChange: (VideoEnhancementConfig) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isTv = com.streamnext.app.core.LocalUiPerformanceState.current?.isTv == true
    val closeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) runCatching { closeFocusRequester.requestFocus() }
    }
    Surface(
        color = Color(0xEE101016),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        modifier = modifier
            .widthIn(min = 300.dp, max = 440.dp)
            .heightIn(max = 520.dp)
            .pointerInput(Unit) { detectTapGestures { /* absorb taps inside settings panel */ } }
            .testTag("video_settings_overlay")
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Imagen y fluidez",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(closeFocusRequester)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("video_settings_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar ajustes",
                        tint = Color.White
                    )
                }
            }

            if (glFallbackNote != null) {
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = glFallbackNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberAccent,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Live frame-rate interpolation, FSR Edge/DLSS, Deblock, Deband, HDR, Motion Blur, Bloom & Dolby Atmos telemetry
            run {
                val baseFps = if (sourceFps > 1f) sourceFps.roundToInt() else 24
                val targetFps = VideoEnhancementMath.computeEffectiveOutputFps(sourceFps, config.frameInterpolation)
                val resInfo = if (sourceWidth > 0 && sourceHeight > 0) {
                    if (config.dlss4kUpscale) {
                        val projectedSize = VideoEnhancementMath.computeDlssTargetSize(
                            inputWidth = sourceWidth,
                            inputHeight = sourceHeight,
                            dlss4kEnabled = true,
                            isLowEnd = isLightweightGpuTier
                        )
                        "${sourceWidth}x${sourceHeight} → ${projectedSize.width}x${projectedSize.height} (4K DLSS) · "
                    } else {
                        "${sourceWidth}x${sourceHeight} · "
                    }
                } else if (config.dlss4kUpscale) {
                    val projectedSize = VideoEnhancementMath.computeDlssTargetSize(
                        inputWidth = 1920,
                        inputHeight = 1080,
                        dlss4kEnabled = true,
                        isLowEnd = isLightweightGpuTier
                    )
                    "${projectedSize.width}x${projectedSize.height} (4K DLSS) · "
                } else {
                    ""
                }
                val hdrInfo = if (config.hdrMode != HdrMode.OFF) " · ${config.hdrMode.shortLabel}" else ""
                val dlssInfo = if (config.dlssMode != DlssMode.OFF) " · ${config.upscaleTech.shortLabel} (${config.dlssMode.shortLabel})" else ""
                val deblockInfo = if (config.deblockMode != DeblockMode.OFF) " · ${config.deblockMode.shortLabel}" else ""
                val debandInfo = if (config.debandMode != DebandMode.OFF) " · ${config.debandMode.shortLabel}" else ""
                val blurInfo = if (config.motionBlurMode != MotionBlurMode.OFF) " · ${config.motionBlurMode.shortLabel}" else ""
                val bloomInfo = if (config.bloomMode != BloomMode.OFF) " · ${config.bloomMode.shortLabel}" else ""
                val atmosInfo = if (config.dolbyAtmosMode != DolbyAtmosMode.OFF) " · ${config.dolbyAtmosMode.shortLabel}" else ""
                val realFpsTag = if (vsyncTelemetry.engineActive && vsyncTelemetry.measuredOutputFps > 0) {
                    " (Real: ${vsyncTelemetry.measuredOutputFps} FPS)"
                } else {
                    ""
                }
                val gpuTierLabel = when {
                    isVSyncMemcActive -> "Motor VSync MEMC Hardware (0ms)"
                    isLightweightGpuTier -> "GPU Adaptativo Ligero (0ms)"
                    else -> "GPU Fusionado Pro (0ms)"
                }
                Surface(
                    color = Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "${resInfo}Origen: $baseFps FPS → Salida: $targetFps FPS$realFpsTag$hdrInfo$dlssInfo$deblockInfo$debandInfo$blurInfo$bloomInfo$atmosInfo · $gpuTierLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("video_settings_telemetry_banner")
                    )
                }
            }

            // 0ms Instant Before/After Original Comparison Toggle
            OutlinedButton(
                onClick = { onToggleCompareOriginal(!isCompareOriginalActive) },
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (isCompareOriginalActive) Color(0x33F59E0B) else Color.Transparent,
                    contentColor = if (isCompareOriginalActive) AmberAccent else Color.White
                ),
                border = BorderStroke(
                    1.dp,
                    if (isCompareOriginalActive) AmberAccent else Color.White.copy(alpha = 0.28f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
                    .testTag("compare_before_after_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Compare,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isCompareOriginalActive) {
                        "Viendo Original · Volver a Filtros Activos"
                    } else {
                        "Comparar Antes / Después (Vista Original 0ms)"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Automatic 0ms FSR Edge + Deblock + Deband calibration toggle (ON by default, no tap needed)
            Surface(
                color = if (config.autoQualityCalibration) {
                    Color(0xFF0EA5E9).copy(alpha = 0.14f)
                } else {
                    Color.White.copy(alpha = 0.05f)
                },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (config.autoQualityCalibration) {
                        Color(0xFF38BDF8).copy(alpha = 0.55f)
                    } else {
                        Color.White.copy(alpha = 0.16f)
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (config.autoQualityCalibration) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Calidad y Nitidez Automática (IA)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                        Text(
                            text = if (config.autoQualityCalibration) {
                                autoCalibrationSummary.ifBlank {
                                    "Saturación viva automática + Nitidez limpia sin pixelación (0ms)"
                                }
                            } else {
                                "Control manual · Puedes activar Automático cuando quieras"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (config.autoQualityCalibration) {
                                Color(0xFF7DD3FC)
                            } else {
                                Color.White.copy(alpha = 0.68f)
                            }
                        )
                    }
                    Switch(
                        checked = config.autoQualityCalibration,
                        onCheckedChange = onToggleAutoCalibration,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF0EA5E9),
                            uncheckedThumbColor = Color.White.copy(alpha = 0.85f),
                            uncheckedTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier
                            .tvFocusRing(shape = RoundedCornerShape(16.dp))
                            .testTag("auto_quality_calibration_switch")
                    )
                }
            }

            // ============ SIMPLE (rediseño v1.1.0): 3 presets que sí hacen algo ============
            // Automático = defaults recomendados del equipo (post-efectos en
            // neutro). Fluido = interpolación a la cadencia del panel, sin
            // ningún post-efecto. Original = sin interpolación ni efectos:
            // la imagen tal cual viene del stream. Todo lo demás (HDR, DLSS,
            // bloom, blur, deblock...) quedó bajo "Ajustes avanzados",
            // cerrado por defecto: era la saturación que cansaba la vista.
            var advancedExpanded by remember { mutableStateOf(false) }
            val panelRefreshHz = vsyncTelemetry.displayRefreshHz.toFloat().takeIf { it > 0f } ?: 60f
            val fluidMode = when {
                panelRefreshHz >= 115f -> FrameInterpolationMode.HZ_120
                panelRefreshHz >= 85f -> FrameInterpolationMode.HZ_90
                else -> FrameInterpolationMode.HZ_60
            }
            val postFxAllOff = config.bloomMode == BloomMode.OFF &&
                config.hdrMode == HdrMode.OFF &&
                config.motionBlurMode == MotionBlurMode.OFF &&
                config.dlssMode == DlssMode.OFF &&
                config.deblockMode == DeblockMode.OFF &&
                config.debandMode == DebandMode.OFF
            val isOriginalPreset = config.frameInterpolation == FrameInterpolationMode.OFF && postFxAllOff
            val isFluidPreset = config.frameInterpolation != FrameInterpolationMode.OFF && postFxAllOff
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Modo de imagen",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = !isOriginalPreset && !isFluidPreset,
                        onClick = {
                            val recommended = VideoEnhancementMath.recommendedDefaultConfig(
                                maxDisplayRefreshHz = panelRefreshHz,
                                isLowEnd = isLightweightGpuTier
                            )
                            onConfigChange(
                                // Imagen Perfecta (v1.2.1): se aplica el default
                                // recomendado COMPLETO, incluido el grado de
                                // color sano (sat<=1.08, brillo<=0,
                                // highlight>=0.85). Antes se preservaba el
                                // color guardado y el quemado volvía.
                                recommended.copy(
                                    aspectMode = config.aspectMode,
                                    dolbyAtmosMode = config.dolbyAtmosMode,
                                    resolutionPreference = config.resolutionPreference,
                                    playbackSpeed = config.playbackSpeed,
                                    interpolationMethod = config.interpolationMethod
                                )
                            )
                        },
                        label = { Text("✨ Imagen Perfecta") },
                        modifier = Modifier.testTag("simple_preset_auto")
                    )
                    FilterChip(
                        selected = isFluidPreset,
                        onClick = {
                            onConfigChange(
                                config.copy(
                                    frameInterpolation = fluidMode,
                                    bloomMode = BloomMode.OFF,
                                    hdrMode = HdrMode.OFF,
                                    motionBlurMode = MotionBlurMode.OFF,
                                    dlssMode = DlssMode.OFF,
                                    deblockMode = DeblockMode.OFF,
                                    debandMode = DebandMode.OFF,
                                    dlss4kUpscale = false,
                                    liveTuning = config.liveTuning.copy(interpolationStrength = 1.0f)
                                )
                            )
                        },
                        label = { Text("Fluido ${fluidMode.targetHz} Hz") },
                        modifier = Modifier.testTag("simple_preset_fluid")
                    )
                    FilterChip(
                        selected = isOriginalPreset,
                        onClick = {
                            onConfigChange(
                                config.copy(
                                    frameInterpolation = FrameInterpolationMode.OFF,
                                    bloomMode = BloomMode.OFF,
                                    hdrMode = HdrMode.OFF,
                                    motionBlurMode = MotionBlurMode.OFF,
                                    dlssMode = DlssMode.OFF,
                                    deblockMode = DeblockMode.OFF,
                                    debandMode = DebandMode.OFF,
                                    dlss4kUpscale = false
                                )
                            )
                        },
                        label = { Text("Original") },
                        modifier = Modifier.testTag("simple_preset_original")
                    )
                }
                Text(
                    text = "Imagen Perfecta equilibra tu equipo sin quemar (color natural, HDR suave y limpieza ligera), Fluido solo interpola frames y Original muestra el video tal cual viene.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Ajustes avanzados",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                IconButton(
                    onClick = { advancedExpanded = !advancedExpanded },
                    modifier = Modifier
                        .size(48.dp)
                        .tvFocusRing(shape = CircleShape)
                        .testTag("video_advanced_toggle")
                ) {
                    Icon(
                        imageVector = if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (advancedExpanded) "Ocultar ajustes avanzados" else "Mostrar ajustes avanzados",
                        tint = Color.White
                    )
                }
            }

            if (advancedExpanded) {
            // 1-tap Content Visual Profiles (instant GPU fusion)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Perfiles Rápidos por Contenido (Fluidez Fusionada)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ContentVisualProfile.entries.forEach { profile ->
                        val isNightSelected = profile == ContentVisualProfile.NIGHT_MODE && config.liveTuning.nightWarmth >= 0.30f
                        // Antes TODO chip usaba selected=isNightSelected: solo
                        // "Noche" se marcaba alguna vez y la selección mentía.
                        val isSelected = isNightSelected ||
                            (profile == ContentVisualProfile.CLASSIC_FLUID && config.bloomMode == BloomMode.SOFT && config.motionBlurMode == MotionBlurMode.CINEMATIC && config.dlssMode == DlssMode.BALANCED) ||
                            (profile == ContentVisualProfile.ACTION_120HZ && config.frameInterpolation.targetHz >= 120 && config.motionBlurMode != MotionBlurMode.OFF)
                        FilterChip(
                            selected = isSelected,
                            onClick = { onConfigChange(profile.applyTo(config)) },
                            label = { Text(profile.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7C3AED),
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.90f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("content_profile_${profile.name.lowercase()}")
                        )
                    }
                }
            }

            // 1-tap presets: 120 FPS Pro + Ultra Fluidez + Cinema Max + Low-End Motion Blur + Native
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onConfigChange(
                            config.copy(
                                frameInterpolation = FrameInterpolationMode.HZ_120,
                                dlssMode = DlssMode.BALANCED,
                                bloomMode = BloomMode.CINEMA,
                                autoQualityCalibration = false
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("video_preset_120fps_pro")
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("120 FPS + Bloom", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = {
                        onConfigChange(VideoEnhancementConfig(autoQualityCalibration = false))
                    },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusRing()
                ) {
                    Text("Nativo", color = Color.White)
                }
            }

            Button(
                onClick = {
                    onConfigChange(VideoEnhancementMath.ultraFluidCinemaPreset())
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF7C3AED),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
                    .testTag("video_preset_ultra_fluid")
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Ultra Fluidez: Flow 120Hz · Blur IGN · Kawase Bloom", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Button(
                onClick = {
                    onConfigChange(VideoEnhancementMath.cinemaMaxPreset())
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF0EA5E9),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
                    .testTag("video_preset_cinema_max")
            ) {
                Icon(Icons.Rounded.HighQuality, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Cine Máximo: HDR · DLSS · 120Hz · Atmos", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = {
                    onConfigChange(VideoEnhancementMath.lowEndMotionBlurPreset())
                },
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusRing()
                    .testTag("video_preset_low_end_blur")
            ) {
                Text(
                    text = "Gama Baja: Motion Blur + DLSS ligero",
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        com.streamnext.app.core.AppPerformanceManager.setMode(
                            context,
                            com.streamnext.app.core.AppPerformanceMode.ULTRA_LIGHT
                        )
                        onConfigChange(VideoEnhancementMath.ultraLightLowEndPreset())
                    },
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.75f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("video_preset_ultra_light")
                ) {
                    Text(
                        text = "Ultra Ligero (720p)",
                        color = Color(0xFF34D399),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = {
                        com.streamnext.app.core.AppPerformanceManager.setMode(
                            context,
                            com.streamnext.app.core.AppPerformanceMode.BALANCED
                        )
                        onConfigChange(VideoEnhancementMath.balancedPerformancePreset())
                    },
                    border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.75f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .tvFocusRing()
                        .testTag("video_preset_balanced")
                ) {
                    Text(
                        text = "Equilibrado 1080p",
                        color = Color(0xFFFBBF24),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Section: App-wide Low-End Graphical Load & Performance Mode
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val currentAppPerf by com.streamnext.app.core.AppPerformanceManager.modeFlow
                    .collectAsStateWithLifecycle()
                Text(
                    text = "Carga Gráfica y Rendimiento (Gama Baja / Máximo)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.streamnext.app.core.AppPerformanceMode.entries.forEach { perf ->
                        FilterChip(
                            selected = currentAppPerf == perf,
                            onClick = {
                                com.streamnext.app.core.AppPerformanceManager.setMode(context, perf)
                            },
                            label = { Text(perf.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF10B981),
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("player_perf_mode_${perf.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = currentAppPerf.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }

            // Section 0: Real-Time HDR Visual Tone Mapping
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "HDR Dinámico Visual (Contraste y Color)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HdrMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.hdrMode == mode,
                            onClick = {
                                onConfigChange(
                                    config.copy(
                                        hdrMode = mode,
                                        autoQualityCalibration = false
                                    )
                                )
                            },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hdr_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.hdrMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )

                HdrColorCalibrationManagerCard(
                    hdrMode = config.hdrMode,
                    colorConfig = config.hdrColorConfig,
                    onColorConfigChange = { nextColor ->
                        val nextHdrMode = if (config.hdrMode == HdrMode.OFF) HdrMode.DYNAMIC else config.hdrMode
                        onConfigChange(
                            config.copy(
                                hdrMode = nextHdrMode,
                                hdrColorConfig = nextColor.normalized(),
                                autoQualityCalibration = false
                            )
                        )
                    }
                )
            }

            // Section 0B: Dolby Atmos Spatial Audio
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Audio Espacial Dolby Atmos (En vivo)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DolbyAtmosMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.dolbyAtmosMode == mode,
                            onClick = { onConfigChange(config.copy(dolbyAtmosMode = mode)) },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("atmos_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.dolbyAtmosMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }

            // Section 1: Frame Interpolation (60 / 90 / 120 / 144 Hz)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Capacidad REAL de esta pantalla (supportedModes): un panel de
                // 60 Hz nunca se sentirá a 120 Hz por más que el motor sintetice
                // frames; mejor decirlo en la UI que dejar chips muertos arriba.
                val panelMaxHz = remember(context) {
                    runCatching {
                        val d = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            context.display
                        } else {
                            @Suppress("DEPRECATION") (context as? android.app.Activity)?.windowManager?.defaultDisplay
                        }
                        VSyncPhasePacer.maxSupportedRefreshHz(d?.supportedModes?.map { it.refreshRate } ?: emptyList())
                    }.getOrDefault(0f)
                }
                Text(
                    text = "Interpolación de Cuadros (Hz / FPS)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                if (panelMaxHz > 0f) {
                    Text(
                        text = "Tu pantalla llega hasta ${panelMaxHz.roundToInt()} Hz: la interpolación sintetiza frames a esa cadencia real (vsync bloqueado). Modos por encima de tu panel salen desactivados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.62f)
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FrameInterpolationMode.entries.forEach { mode ->
                        val wantedHz = VideoEnhancementMath.computeEffectiveOutputFps(sourceFps, mode)
                        val reachable = panelMaxHz <= 0f || mode == FrameInterpolationMode.OFF ||
                            wantedHz.toFloat() <= panelMaxHz + 0.5f
                        FilterChip(
                            selected = config.frameInterpolation == mode,
                            enabled = reachable,
                            onClick = { onConfigChange(config.copy(frameInterpolation = mode)) },
                            label = { Text(if (reachable) mode.shortLabel else "${mode.shortLabel} · máx ${"%.0f".format(panelMaxHz)}Hz") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("fps_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.frameInterpolation.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
                if (config.frameInterpolation != FrameInterpolationMode.OFF) {
                    val lookaheadMs = VideoEnhancementMath.computeInterpolationBufferForPlaybackMs(
                        mode = config.frameInterpolation,
                        baseBufferMs = 200
                    )
                    val cadenceDetail = when {
                        config.frameInterpolation.exactMidFrames == 1 -> "Motor VSync MEMC · 1 cuadro real en medio (2x) · Lookahead +${lookaheadMs}ms"
                        config.frameInterpolation.exactMidFrames >= 2 -> "Motor VSync MEMC · ${config.frameInterpolation.exactMidFrames} cuadros reales en medio · Lookahead +${lookaheadMs}ms"
                        else -> "Motor VSync MEMC Hardware · ${config.frameInterpolation.targetHz} Hz reales (SurfaceView + Choreographer)"
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("interpolation_latency_badge")
                    ) {
                        Text(
                            text = cadenceDetail,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFD8B4FE),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "Motor de Síntesis (0ms)",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.90f)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InterpolationMethod.entries.forEach { method ->
                            FilterChip(
                                selected = config.interpolationMethod == method,
                                onClick = { onConfigChange(config.copy(interpolationMethod = method)) },
                                label = { Text(method.shortLabel) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7C3AED),
                                    selectedLabelColor = Color.White,
                                    labelColor = Color.White.copy(alpha = 0.88f)
                                ),
                                modifier = Modifier
                                    .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                    .testTag("interp_method_${method.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = config.interpolationMethod.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.68f)
                    )
                    // Fuerza de interpolación en vivo (uniforme uWarpStrength):
                    // escala CUÁNTO deforma el flujo al sintetizar. 0% = frame
                    // actual limpio (sin artefactos, sin fluidez extra), 100% =
                    // flujo completo, 150% = fluidez máxima con más riesgo de
                    // deformación en bordes. Ajuste en vivo, sin reiniciar.
                    HdrColorSliderRow(
                        label = "Fuerza de Interpolación (fluidez MEMC en vivo)",
                        valueLabel = "${(config.liveTuning.interpolationStrength * 100f).roundToInt()}%",
                        value = config.liveTuning.interpolationStrength,
                        valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_INTERPOLATION_MULTIPLIER,
                        onValueChange = { nextStrength ->
                            val nextMode = if (config.frameInterpolation == FrameInterpolationMode.OFF && nextStrength > 0.05f) {
                                FrameInterpolationMode.HZ_120
                            } else {
                                config.frameInterpolation
                            }
                            onConfigChange(
                                config.copy(
                                    frameInterpolation = nextMode,
                                    autoQualityCalibration = false,
                                    liveTuning = config.liveTuning.copy(interpolationStrength = nextStrength).normalized()
                                )
                            )
                        },
                        sliderTag = "interpolation_strength_slider"
                    )
                }
            }

            // Section 2: Combo FSR Edge / DLSS Super-Resolución + Limpieza Anti-Compresión (Deblock + Deband)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Super-Resolución FSR Edge + Nitidez IA",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    UpscaleTechMode.entries.forEach { tech ->
                        FilterChip(
                            selected = config.upscaleTech == tech,
                            onClick = {
                                val nextDlss = if (config.dlssMode == DlssMode.OFF) DlssMode.BALANCED else config.dlssMode
                                onConfigChange(
                                    config.copy(
                                        upscaleTech = tech,
                                        dlssMode = nextDlss,
                                        autoQualityCalibration = false
                                    )
                                )
                            },
                            label = { Text(tech.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF0EA5E9),
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("upscale_tech_${tech.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.upscaleTech.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DlssMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.dlssMode == mode,
                            onClick = {
                                onConfigChange(
                                    config.copy(
                                        dlssMode = mode,
                                        autoQualityCalibration = false
                                    )
                                )
                            },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("dlss_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.dlssMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
                Surface(
                    color = if (config.dlss4kUpscale) Color(0xFF0EA5E9).copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (config.dlss4kUpscale) Color(0xFF38BDF8).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Escalado DLSS 4K UHD",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (config.dlss4kUpscale) Color(0xFF38BDF8) else Color.White
                                )
                                Text(
                                    text = "Reconstrucción de subpíxeles a cuadrícula 3840×2160 con análisis de bordes y protección anti-ruido.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.68f)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilterChip(
                                selected = config.dlss4kUpscale,
                                onClick = {
                                    val next4k = !config.dlss4kUpscale
                                    val nextDlss = if (next4k && config.dlssMode == DlssMode.OFF) {
                                        DlssMode.BALANCED
                                    } else {
                                        config.dlssMode
                                    }
                                    onConfigChange(
                                        config.copy(
                                            dlss4kUpscale = next4k,
                                            dlssMode = nextDlss,
                                            autoQualityCalibration = false
                                        )
                                    )
                                },
                                label = {
                                    Text(if (config.dlss4kUpscale) "4K Activo" else "Activar 4K")
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF0EA5E9),
                                    selectedLabelColor = Color.White,
                                    labelColor = Color.White.copy(alpha = 0.88f)
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                    .testTag("dlss_4k_upscale_chip")
                            )
                        }
                    }
                }
                HdrColorSliderRow(
                    label = "Nitidez ${config.upscaleTech.shortLabel} en vivo (0ms)",
                    valueLabel = "${(config.liveTuning.dlssSharpness * 100f).roundToInt()}%",
                    value = config.liveTuning.dlssSharpness,
                    valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER,
                    onValueChange = { nextSharp ->
                        val nextMode = if (config.dlssMode == DlssMode.OFF && nextSharp > 0.05f) {
                            DlssMode.BALANCED
                        } else {
                            config.dlssMode
                        }
                        onConfigChange(
                            config.copy(
                                dlssMode = nextMode,
                                autoQualityCalibration = false,
                                liveTuning = config.liveTuning.copy(dlssSharpness = nextSharp).normalized()
                            )
                        )
                    },
                    sliderTag = "dlss_live_sharpness_slider"
                )

                // Section 2B: Anti-Compression Deblock + Dark-Scene Deband Card
                Surface(
                    color = Color.White.copy(alpha = 0.05f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.28f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Limpieza Anti-Compresión y Escenas Oscuras (0ms)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF38BDF8)
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DeblockMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = config.deblockMode == mode,
                                    onClick = {
                                        onConfigChange(
                                            config.copy(
                                                deblockMode = mode,
                                                autoQualityCalibration = false
                                            )
                                        )
                                    },
                                    label = { Text(mode.shortLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF0EA5E9),
                                        selectedLabelColor = Color.White,
                                        labelColor = Color.White.copy(alpha = 0.88f)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .testTag("deblock_mode_${mode.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            text = config.deblockMode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.68f)
                        )
                        HdrColorSliderRow(
                            label = "Limpieza de cuadritos (Deblock)",
                            valueLabel = "${(config.liveTuning.deblockStrength * 100f).roundToInt()}%",
                            value = config.liveTuning.deblockStrength,
                            valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER,
                            onValueChange = { nextDeblock ->
                                val nextMode = if (config.deblockMode == DeblockMode.OFF && nextDeblock > 0.05f) {
                                    DeblockMode.SOFT
                                } else {
                                    config.deblockMode
                                }
                                onConfigChange(
                                    config.copy(
                                        deblockMode = nextMode,
                                        autoQualityCalibration = false,
                                        liveTuning = config.liveTuning.copy(deblockStrength = nextDeblock).normalized()
                                    )
                                )
                            },
                            sliderTag = "deblock_live_strength_slider"
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DebandMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = config.debandMode == mode,
                                    onClick = {
                                        onConfigChange(
                                            config.copy(
                                                debandMode = mode,
                                                autoQualityCalibration = false
                                            )
                                        )
                                    },
                                    label = { Text(mode.shortLabel) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF7C3AED),
                                        selectedLabelColor = Color.White,
                                        labelColor = Color.White.copy(alpha = 0.88f)
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                        .testTag("deband_mode_${mode.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            text = config.debandMode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.68f)
                        )
                        HdrColorSliderRow(
                            label = "Eliminador de bandas oscuras (Deband)",
                            valueLabel = "${(config.liveTuning.debandStrength * 100f).roundToInt()}%",
                            value = config.liveTuning.debandStrength,
                            valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER,
                            onValueChange = { nextDeband ->
                                val nextMode = if (config.debandMode == DebandMode.OFF && nextDeband > 0.05f) {
                                    DebandMode.STANDARD
                                } else {
                                    config.debandMode
                                }
                                onConfigChange(
                                    config.copy(
                                        debandMode = nextMode,
                                        autoQualityCalibration = false,
                                        liveTuning = config.liveTuning.copy(debandStrength = nextDeband).normalized()
                                    )
                                )
                            },
                            sliderTag = "deband_live_strength_slider"
                        )
                    }
                }
            }

            // Section 3: Cinematic Luminous Bloom
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Bloom Cinematográfico (Fluidez y Brillo)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BloomMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.bloomMode == mode,
                            onClick = {
                                val nextTuning = if (mode != BloomMode.OFF && config.liveTuning.bloomIntensity < 0.35f) {
                                    config.liveTuning.copy(bloomIntensity = LiveEnhancementTuning.DEFAULT_MULTIPLIER).normalized()
                                } else {
                                    config.liveTuning
                                }
                                onConfigChange(config.copy(bloomMode = mode, liveTuning = nextTuning))
                            },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("bloom_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.bloomMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
                HdrColorSliderRow(
                    label = "Intensidad Bloom en vivo (sin reiniciar)",
                    valueLabel = "${(config.liveTuning.bloomIntensity * 100f).roundToInt()}%",
                    value = config.liveTuning.bloomIntensity,
                    valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER,
                    onValueChange = { nextIntensity ->
                        val nextMode = if (config.bloomMode == BloomMode.OFF && nextIntensity > 0.05f) {
                            BloomMode.SOFT
                        } else {
                            config.bloomMode
                        }
                        onConfigChange(
                            config.copy(
                                bloomMode = nextMode,
                                liveTuning = config.liveTuning.copy(bloomIntensity = nextIntensity).normalized()
                            )
                        )
                    },
                    sliderTag = "bloom_live_intensity_slider"
                )
                HdrColorSliderRow(
                    label = "Sensibilidad de Luces (Umbral Bloom)",
                    valueLabel = String.format("%+.0f%%", -config.liveTuning.bloomThresholdOffset * 100f),
                    value = config.liveTuning.bloomThresholdOffset,
                    valueRange = LiveEnhancementTuning.MIN_THRESHOLD_OFFSET..LiveEnhancementTuning.MAX_THRESHOLD_OFFSET,
                    onValueChange = { nextOffset ->
                        val nextMode = if (config.bloomMode == BloomMode.OFF) BloomMode.SOFT else config.bloomMode
                        onConfigChange(
                            config.copy(
                                bloomMode = nextMode,
                                liveTuning = config.liveTuning.copy(bloomThresholdOffset = nextOffset).normalized()
                            )
                        )
                    },
                    sliderTag = "bloom_live_threshold_slider"
                )
            }

            // Section: Motion Blur Mode
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Desenfoque de Movimiento (Fluidez de Obturador)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MotionBlurMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.motionBlurMode == mode,
                            onClick = {
                                val nextTuning = if (mode != MotionBlurMode.OFF && config.liveTuning.motionBlurStrength < 0.35f) {
                                    config.liveTuning.copy(motionBlurStrength = LiveEnhancementTuning.DEFAULT_MULTIPLIER).normalized()
                                } else {
                                    config.liveTuning
                                }
                                onConfigChange(config.copy(motionBlurMode = mode, liveTuning = nextTuning))
                            },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("motion_blur_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.motionBlurMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
                HdrColorSliderRow(
                    label = "Fuerza del Obturador en vivo (sin reiniciar)",
                    valueLabel = "${(config.liveTuning.motionBlurStrength * 100f).roundToInt()}%",
                    value = config.liveTuning.motionBlurStrength,
                    valueRange = LiveEnhancementTuning.MIN_MULTIPLIER..LiveEnhancementTuning.MAX_BLUR_MULTIPLIER,
                    onValueChange = { nextStrength ->
                        val nextMode = if (config.motionBlurMode == MotionBlurMode.OFF && nextStrength > 0.05f) {
                            MotionBlurMode.CINEMATIC
                        } else {
                            config.motionBlurMode
                        }
                        onConfigChange(
                            config.copy(
                                motionBlurMode = nextMode,
                                liveTuning = config.liveTuning.copy(motionBlurStrength = nextStrength).normalized()
                            )
                        )
                    },
                    sliderTag = "blur_live_strength_slider"
                )
            }

            } // fin Ajustes avanzados

            // Section: Network Data Mode & Savings
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val currentNetMode by com.streamnext.app.core.AppNetworkOptimizer.modeFlow.collectAsStateWithLifecycle()
                Text(
                    text = "Consumo de Red y Ahorro de Internet",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.streamnext.app.core.NetworkDataMode.entries.forEach { mode ->
                        FilterChip(
                            selected = currentNetMode == mode,
                            onClick = { com.streamnext.app.core.AppNetworkOptimizer.setMode(context, mode) },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("player_network_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = currentNetMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }

            // Section 3: Resolution Preference
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Calidad de Video y Bitrate (Anti-Pixelación)",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VideoResolutionPreference.entries.forEach { res ->
                        FilterChip(
                            selected = config.resolutionPreference == res,
                            onClick = { onConfigChange(config.copy(resolutionPreference = res)) },
                            label = { Text(res.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("resolution_pref_${res.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = config.resolutionPreference.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }

            // Section 4: Aspect Ratio & Fullscreen Scaling
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Pantalla Completa y Proporción",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VideoAspectMode.entries.forEach { aspect ->
                        FilterChip(
                            selected = config.aspectMode == aspect,
                            onClick = { onConfigChange(config.copy(aspectMode = aspect)) },
                            label = { Text(aspect.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                        )
                    }
                }
            }

            // Section 4: Playback Speed
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Velocidad de Reproducción",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { spd ->
                        FilterChip(
                            selected = config.playbackSpeed == spd,
                            onClick = { onConfigChange(config.copy(playbackSpeed = spd)) },
                            label = { Text("${spd}x") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp))
                        )
                    }
                }
            }

            // Section 5: Sleep Timer
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = Color(0xFFC4B5FD),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Temporizador de Apagado (Pausa Automática)",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf<Int?>(null, 15, 30, 45, 60).forEach { mins ->
                        val isSelected = if (mins == null) {
                            sleepTimerMinutesActive == null
                        } else {
                            sleepTimerMinutesActive != null &&
                                sleepTimerMinutesActive in (mins - 14)..mins
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectSleepTimerMinutes(mins) },
                            label = { Text(if (mins == null) "Off" else "${mins} min") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7C3AED),
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.88f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("sleep_timer_chip_${mins ?: 0}")
                        )
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HdrColorCalibrationManagerCard(
    hdrMode: HdrMode,
    colorConfig: HdrColorConfig,
    onColorConfigChange: (HdrColorConfig) -> Unit
) {
    val cleanConfig = colorConfig.normalized()
    Surface(
        color = Color(0xFF161822),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hdr_color_manager_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ColorToneManager · Mapeo HDR Dinámico",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = if (hdrMode == HdrMode.OFF) {
                            "Ajusta cualquier control para activar HDR anti-quemado"
                        } else {
                            val dynLabel = if (cleanConfig.dynamicToneMapping) {
                                "Dinámico ${(cleanConfig.dynamicHeadroomStrength * 100).roundToInt()}%"
                            } else {
                                "Fijo"
                            }
                            "Curva ${cleanConfig.toneMappingFilter.shortLabel} · $dynLabel · Protección ${(cleanConfig.highlightProtection * 100).roundToInt()}%"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF38BDF8)
                    )
                }
                if (!cleanConfig.isDefault) {
                    OutlinedButton(
                        onClick = { onColorConfigChange(HdrColorConfig()) },
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusRing()
                            .testTag("hdr_color_reset_button")
                    ) {
                        Text(
                            text = "Restablecer",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }

            // Real-time tone mapping response curve preview (cyan = base, amber = bright scene adaptation)
            Surface(
                color = Color(0xFF0B0D14),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(66.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        if (w > 4f && h > 4f) {
                            // Linear unmapped reference diagonal
                            drawLine(
                                color = Color.White.copy(alpha = 0.18f),
                                start = Offset(0f, h),
                                end = Offset(w, 0f),
                                strokeWidth = 1.5f
                            )
                            val basePath = Path()
                            val brightPath = Path()
                            val steps = 28
                            for (i in 0..steps) {
                                val t = i / steps.toFloat()
                                val x = t * w
                                val baseMapped = ColorToneManager.applyPerceptualCorrection(t, cleanConfig)
                                val baseY = h - baseMapped.coerceIn(0f, 1f) * h
                                if (i == 0) basePath.moveTo(x, baseY) else basePath.lineTo(x, baseY)

                                if (cleanConfig.dynamicToneMapping) {
                                    val brightMapped = ColorToneManager.applyPerceptualCorrection(
                                        gammaLuma = t,
                                        config = cleanConfig,
                                        sceneAvgLuma = 0.78f,
                                        scenePeakLuma = 0.98f,
                                        overexposureRatio = 0.60f
                                    )
                                    val brightY = h - brightMapped.coerceIn(0f, 1f) * h
                                    if (i == 0) brightPath.moveTo(x, brightY) else brightPath.lineTo(x, brightY)
                                }
                            }
                            if (cleanConfig.dynamicToneMapping) {
                                drawPath(
                                    path = brightPath,
                                    color = Color(0xFFF59E0B).copy(alpha = 0.85f),
                                    style = Stroke(width = 2.6f, cap = StrokeCap.Round)
                                )
                            }
                            drawPath(
                                path = basePath,
                                color = Color(0xFF38BDF8),
                                style = Stroke(width = 3.2f, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Text(
                        text = if (cleanConfig.dynamicToneMapping) {
                            "Curva Base · Ámbar = Escena Brillante"
                        } else {
                            "Curva Anti-Quemado (Estática)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.60f),
                        modifier = Modifier.align(Alignment.TopStart)
                    )
                }
            }

            // Dynamic Scene Tone-Mapping Toggle & Headroom Slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Mapeo Dinámico Anti-Sobreexposición",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    Text(
                        text = "Mide luminancia del cuadro en GPU y protege blancos automáticamente",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
                Switch(
                    checked = cleanConfig.dynamicToneMapping,
                    onCheckedChange = { enabled ->
                        onColorConfigChange(cleanConfig.copy(dynamicToneMapping = enabled))
                    },
                    modifier = Modifier
                        .tvFocusRing(shape = RoundedCornerShape(16.dp))
                        .testTag("hdr_dynamic_tonemap_toggle")
                )
            }

            if (cleanConfig.dynamicToneMapping) {
                HdrColorSliderRow(
                    label = "Compensación Dinámica en Escenas Brillantes",
                    valueLabel = "${(cleanConfig.dynamicHeadroomStrength * 100f).roundToInt()}%",
                    value = cleanConfig.dynamicHeadroomStrength,
                    valueRange = 0.0f..1.0f,
                    onValueChange = { nextStrength ->
                        onColorConfigChange(cleanConfig.copy(dynamicHeadroomStrength = nextStrength))
                    },
                    sliderTag = "hdr_dynamic_headroom_slider"
                )
            }

            // Quick color presets
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HdrColorPreset.entries.forEach { preset ->
                    val isSelected = kotlin.math.abs(cleanConfig.saturation - preset.config.saturation) < 0.02f &&
                        kotlin.math.abs(cleanConfig.brightness - preset.config.brightness) < 0.01f &&
                        kotlin.math.abs(cleanConfig.highlightProtection - preset.config.highlightProtection) < 0.03f &&
                        cleanConfig.toneMappingFilter == preset.config.toneMappingFilter &&
                        cleanConfig.dynamicToneMapping == preset.config.dynamicToneMapping
                    FilterChip(
                        selected = isSelected,
                        onClick = { onColorConfigChange(preset.config) },
                        label = { Text(preset.shortLabel) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF0284C7),
                            selectedLabelColor = Color.White,
                            labelColor = Color.White.copy(alpha = 0.85f)
                        ),
                        modifier = Modifier
                            .tvFocusRing(shape = RoundedCornerShape(8.dp))
                            .testTag("hdr_color_preset_${preset.name.lowercase()}")
                    )
                }
            }

            // Tone-mapping filter selector
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Filtro de Mapeo de Tonos",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.90f)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HdrToneMappingFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = cleanConfig.toneMappingFilter == filter,
                            onClick = { onColorConfigChange(cleanConfig.copy(toneMappingFilter = filter)) },
                            label = { Text(filter.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7C3AED),
                                selectedLabelColor = Color.White,
                                labelColor = Color.White.copy(alpha = 0.85f)
                            ),
                            modifier = Modifier
                                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                                .testTag("hdr_tonemap_${filter.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = cleanConfig.toneMappingFilter.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.65f)
                )
            }

            // Saturation calibration slider
            HdrColorSliderRow(
                label = "Saturación de Color",
                valueLabel = "${(cleanConfig.saturation * 100f).roundToInt()}%",
                value = cleanConfig.saturation,
                valueRange = HdrColorConfig.MIN_SATURATION..HdrColorConfig.MAX_SATURATION,
                onValueChange = { nextSat ->
                    onColorConfigChange(cleanConfig.copy(saturation = nextSat))
                },
                sliderTag = "hdr_saturation_slider"
            )

            // Exposure brightness calibration slider (applied pre-tonemap)
            val brightPct = (cleanConfig.brightness * 100f).roundToInt()
            HdrColorSliderRow(
                label = "Brillo y Exposición",
                valueLabel = if (brightPct > 0) "+$brightPct%" else "$brightPct%",
                value = cleanConfig.brightness,
                valueRange = HdrColorConfig.MIN_BRIGHTNESS..HdrColorConfig.MAX_BRIGHTNESS,
                onValueChange = { nextBright ->
                    onColorConfigChange(cleanConfig.copy(brightness = nextBright))
                },
                sliderTag = "hdr_brightness_slider"
            )

            // Anti-burnout highlight rolloff slider
            HdrColorSliderRow(
                label = "Protección Luces Altas (Anti-Quemado)",
                valueLabel = "${(cleanConfig.highlightProtection * 100f).roundToInt()}%",
                value = cleanConfig.highlightProtection,
                valueRange = 0.0f..1.0f,
                onValueChange = { nextProtect ->
                    onColorConfigChange(cleanConfig.copy(highlightProtection = nextProtect))
                },
                sliderTag = "hdr_highlight_protection_slider"
            )
        }
    }
}

@Composable
private fun HdrColorSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    sliderTag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.88f)
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF38BDF8)
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF38BDF8),
                activeTrackColor = Color(0xFF38BDF8),
                inactiveTrackColor = Color.White.copy(alpha = 0.22f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusRing(shape = RoundedCornerShape(8.dp))
                .testTag(sliderTag)
        )
    }
}

private fun activeDirectUrlVisible(url: String?): Boolean = !url.isNullOrBlank()

private fun hasValidMediaHost(url: String): Boolean =
    MediaUrlSanitizer.isValidPlayableUri(url)

private inline fun <reified T : Throwable> hasCauseInChain(t: Throwable?): Boolean {
    return findCauseInChain<T>(t) != null
}

private inline fun <reified T : Throwable> findCauseInChain(t: Throwable?): T? {
    var curr = t
    var depth = 0
    while (curr != null && depth < 12) {
        if (curr is T) return curr
        curr = curr.cause
        depth++
    }
    return null
}

private tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

private fun formatPlayerTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private const val MIME_AUTO_DETECT = "__AUTO__"

private fun isSniffedMediaUrl(url: String): Boolean {
    return VideoStreamExtractor.isLikelyStreamUrl(url)
}

private fun entriesIgnoreCaseGet(map: Map<String, String>, targetKey: String): String {
    return map.entries.firstOrNull { it.key.equals(targetKey, ignoreCase = true) }?.value.orEmpty()
}

private fun decodeEmbedJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return runCatching {
        JSONTokener(raw).nextValue() as? String ?: raw.trim('"')
    }.getOrDefault("")
}

private val AUTO_PLAY_SNIFF_JS: String = """
    ${AdBlockerRules.ANTI_POPUP_JS}
    (function(){
      var resolveUrl = function(u) {
        if (!u || typeof u !== 'string') return '';
        var c = u.trim();
        if (!c || c.indexOf('blob:') === 0 || c.indexOf('data:') === 0 || c.indexOf('javascript:') === 0) return '';
        if (c.indexOf('http://') === 0 || c.indexOf('https://') === 0) return c;
        try { return new URL(c, window.location.href).href; } catch(e) { return ''; }
      };
      var isGood = function(u) {
        var c = resolveUrl(u);
        if (!c || c.indexOf('http') !== 0) return false;
        var l = c.toLowerCase();
        var p = l.split('?')[0].split('#')[0];
        if (/\.(ts|m4s|aac|m4a|mp3|vtt|srt|ass|key|js|css|png|jpg|jpeg|webp|avif|gif|svg)$/.test(p)) return false;
        if (/trailer|preview|teaser|bumper|preroll|pre-roll|midroll|postroll|\/vast\/|vast\.xml|\/vpaid\/|adbreak|adserver|adservice|doubleclick|googlesyndication|exosrv|tsyndicate|magsrv|vidoomy|video_ad|videoad|\/ads\/|\/advert\/|\/sample\.|\/samples\/|sample\.mp4|sample\.m3u8|test_video|test-video|video_prueba|video-prueba|dummy\.mp4|placeholder\.mp4|blank\.mp4|bg-video|background-video/.test(l)) return false;
        var isHlsTxt = /\.txt$/.test(p) && (l.indexOf('master.txt') !== -1 || l.indexOf('/m3u8/') !== -1 || l.indexOf('/hls') !== -1 || l.indexOf('index-v1') !== -1 || l.indexOf('urlset') !== -1);
        return isHlsTxt ||
               l.indexOf('.m3u8') !== -1 ||
               l.indexOf('/m3u8/') !== -1 ||
               l.indexOf('.mp4') !== -1 ||
               l.indexOf('.mpd') !== -1 ||
               l.indexOf('.webm') !== -1 ||
               l.indexOf('.mkv') !== -1 ||
               l.indexOf('master.txt') !== -1 ||
               l.indexOf('/hls/') !== -1 ||
               l.indexOf('/hls2/') !== -1 ||
               l.indexOf('/hls4/') !== -1 ||
               l.indexOf('urlset') !== -1 ||
               l.indexOf('/dash/') !== -1 ||
               l.indexOf('videoplayback') !== -1;
      };
      var isDirectPlayerHookUrl = function(u) {
        var c = resolveUrl(u);
        if (!c || c.indexOf('http') !== 0) return false;
        var l = c.toLowerCase();
        var p = l.split('?')[0].split('#')[0];
        if (/\.(html|htm|ts|m4s|aac|m4a|mp3|vtt|srt|ass|key|js|css|png|jpg|jpeg|webp|avif|gif|svg)$/.test(p)) return false;
        if (/trailer|preview|teaser|bumper|preroll|pre-roll|midroll|postroll|\/vast\/|vast\.xml|\/vpaid\/|adbreak|adserver|adservice|doubleclick|googlesyndication|exosrv|tsyndicate|magsrv|vidoomy|video_ad|videoad|\/ads\/|\/advert\/|\/sample\.|\/samples\/|sample\.mp4|sample\.m3u8|test_video|test-video|video_prueba|video-prueba|dummy\.mp4|placeholder\.mp4|blank\.mp4|bg-video|background-video/.test(l)) return false;
        return true;
      };
      var rec = function(u, mimeTag) {
        var c = resolveUrl(u);
        if (!c || c.indexOf('http') !== 0) return;
        if (!mimeTag && !isGood(c)) return;
        if (mimeTag && !isDirectPlayerHookUrl(c)) return;
        var payload = mimeTag ? ('MIME::' + mimeTag + '::' + c) : c;
        try {
          if (window.__cinehubBridge && typeof window.__cinehubBridge.onMediaFound === 'function') {
            window.__cinehubBridge.onMediaFound(payload);
          }
        } catch(e) {}
        var l = c.toLowerCase();
        window.__cinehubEmbedMedia = window.__cinehubEmbedMedia || [];
        if (window.__cinehubEmbedMedia.indexOf(payload) === -1) {
          if (l.indexOf('.m3u8') !== -1 || l.indexOf('master') !== -1 || mimeTag === 'HLS') {
            window.__cinehubEmbedMedia.unshift(payload);
          } else {
            window.__cinehubEmbedMedia.push(payload);
          }
        }
      };
      try {
        if (!window.__cinehubEmbedHooked) {
          window.__cinehubEmbedHooked = true;
          window.__cinehubEmbedMedia = window.__cinehubEmbedMedia || [];
          if (window.fetch) {
            var of = window.fetch;
            window.fetch = function(inp) {
              var reqU = '';
              try { reqU = typeof inp === 'string' ? inp : (inp && inp.url) || ''; rec(reqU, ''); } catch(e) {}
              var p = of.apply(this, arguments);
              try {
                if (p && typeof p.then === 'function') {
                  p.then(function(resp) {
                    try {
                      if (!resp) return;
                      var finalU = (resp.url || reqU || '').trim();
                      var ct = ((resp.headers && resp.headers.get && resp.headers.get('content-type')) || '').toLowerCase();
                      if (ct.indexOf('mpegurl') !== -1) {
                        rec(finalU, 'HLS');
                      } else if (ct.indexOf('dash+xml') !== -1) {
                        rec(finalU, 'DASH');
                      } else if (ct.indexOf('video/mp4') !== -1 || ct.indexOf('video/webm') !== -1) {
                        rec(finalU, 'MP4');
                      } else if (finalU && ct.indexOf('javascript') === -1 && ct.indexOf('css') === -1 && ct.indexOf('image/') === -1 && ct.indexOf('font/') === -1 && typeof resp.clone === 'function') {
                        resp.clone().text().then(function(txt) {
                          if (!txt) return;
                          if (txt.indexOf('#EXTM3U') !== -1) {
                            rec(finalU, 'HLS');
                          } else if (txt.indexOf('<MPD') !== -1) {
                            rec(finalU, 'DASH');
                          } else if (txt.length < 65536 && (txt.charAt(0) === '{' || txt.charAt(0) === '[')) {
                            var jm = txt.match(/https?:\\?\/\\?\/[^"'\s<>]+\.(?:m3u8|mp4|mpd|webm)(?:\?[^"'\s<>]*)?/i);
                            if (jm && jm[0]) { rec(jm[0].replace(/\\\//g, '/'), ''); }
                          }
                        }).catch(function(){});
                      }
                    } catch(e) {}
                  }).catch(function(){});
                }
              } catch(e) {}
              return p;
            };
          }
          if (window.XMLHttpRequest) {
            var ox = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(m, u) {
              try {
                this.__cinehubUrl = u;
                rec(u, '');
                if (!this.__cinehubLoadBound) {
                  this.__cinehubLoadBound = true;
                  this.addEventListener('load', function() {
                    try {
                      var ru = this.responseURL || this.__cinehubUrl || '';
                      var ct = (this.getResponseHeader && (this.getResponseHeader('content-type') || '')).toLowerCase();
                      if (ct.indexOf('mpegurl') !== -1) {
                        rec(ru, 'HLS');
                      } else if (ct.indexOf('dash+xml') !== -1) {
                        rec(ru, 'DASH');
                      } else if (ct.indexOf('video/mp4') !== -1 || ct.indexOf('video/webm') !== -1) {
                        rec(ru, 'MP4');
                      } else if (typeof this.responseText === 'string' && this.responseText.indexOf('#EXTM3U') !== -1) {
                        rec(ru, 'HLS');
                      } else if (typeof this.responseText === 'string' && this.responseText.indexOf('<MPD') !== -1) {
                        rec(ru, 'DASH');
                      } else if (typeof this.responseText === 'string' && this.responseText.length < 65536 && (this.responseText.charAt(0) === '{' || this.responseText.charAt(0) === '[')) {
                        var xm = this.responseText.match(/https?:\\?\/\\?\/[^"'\s<>]+\.(?:m3u8|mp4|mpd|webm)(?:\?[^"'\s<>]*)?/i);
                        if (xm && xm[0]) { rec(xm[0].replace(/\\\//g, '/'), ''); }
                      }
                    } catch(e) {}
                  });
                }
              } catch(e) {}
              return ox.apply(this, arguments);
            };
          }
          if (window.HTMLMediaElement) {
            var d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
            if (d && d.set) {
              var origSrcSet = d.set;
              Object.defineProperty(HTMLMediaElement.prototype, 'src', {
                configurable: true,
                enumerable: true,
                get: d.get,
                set: function(val) {
                  try { rec(val, isGood(val) ? '' : 'VIDEO'); } catch(e) {}
                  return origSrcSet.call(this, val);
                }
              });
            }
          }
          if (window.Element) {
            var osa = Element.prototype.setAttribute;
            Element.prototype.setAttribute = function(n, v) {
              try {
                if (n && ('' + n).toLowerCase() === 'src') {
                  var tag = (this.tagName || '').toUpperCase();
                  if (tag === 'VIDEO' || tag === 'SOURCE') {
                    rec(v, isGood(v) ? '' : 'VIDEO');
                  } else {
                    rec(v);
                  }
                }
              } catch(e) {}
              return osa.apply(this, arguments);
            };
          }
          if (!window.__cinehubExtraHooked) {
            window.__cinehubExtraHooked = true;
            if (window.Response && Response.prototype) {
              var origRespText = Response.prototype.text;
              Response.prototype.text = function() {
                var ru = this.url || '';
                var p = origRespText.apply(this, arguments);
                try {
                  if (p && typeof p.then === 'function') {
                    p.then(function(txt) {
                      if (!txt || typeof txt !== 'string') return;
                      if (txt.indexOf('#EXTM3U') !== -1 && ru) { rec(ru, 'HLS'); }
                      else if (txt.indexOf('<MPD') !== -1 && ru) { rec(ru, 'DASH'); }
                      else if (txt.length < 131072) {
                        var mm = txt.match(/https?:\\?\/\\?\/[^"'\s<>]+\.(?:m3u8|mp4|mpd|webm)(?:\?[^"'\s<>]*)?/i);
                        if (mm && mm[0]) { rec(mm[0].replace(/\\\//g, '/'), ''); }
                      }
                    }).catch(function(){});
                  }
                } catch(e) {}
                return p;
              };
              var origRespJson = Response.prototype.json;
              Response.prototype.json = function() {
                var p = origRespJson.apply(this, arguments);
                try {
                  if (p && typeof p.then === 'function') {
                    p.then(function(obj) {
                      try {
                        var str = JSON.stringify(obj);
                        if (str && str.length < 131072) {
                          var jm = str.match(/https?:\\?\/\\?\/[^"'\s<>]+\.(?:m3u8|mp4|mpd|webm)(?:\?[^"'\s<>]*)?/i);
                          if (jm && jm[0]) { rec(jm[0].replace(/\\\//g, '/'), ''); }
                        }
                      } catch(e) {}
                    }).catch(function(){});
                  }
                } catch(e) {}
                return p;
              };
            }
          }
        }
        if (!window.__cinehubHlsHooked && window.Hls && Hls.prototype && Hls.prototype.loadSource) {
          window.__cinehubHlsHooked = true;
          var ols = Hls.prototype.loadSource;
          Hls.prototype.loadSource = function(s) {
            try { rec(s, 'HLS'); } catch(e) {}
            return ols.apply(this, arguments);
          };
        }
        if (!window.__cinehubShakaHooked && window.shaka && shaka.Player && shaka.Player.prototype && shaka.Player.prototype.load) {
          window.__cinehubShakaHooked = true;
          var osh = shaka.Player.prototype.load;
          shaka.Player.prototype.load = function(u) {
            try {
              var mt = (typeof u === 'string' && u.toLowerCase().indexOf('.mpd') !== -1) ? 'DASH' : 'VIDEO';
              rec(u, mt);
            } catch(e) {}
            return osh.apply(this, arguments);
          };
        }
        if (!window.__cinehubDashHooked && window.dashjs && dashjs.MediaPlayer) {
          window.__cinehubDashHooked = true;
        }
        if (window.__cinehubEmbedMedia && window.__cinehubEmbedMedia.length) {
          for (var cm = 0; cm < window.__cinehubEmbedMedia.length; cm++) {
            var itemMedia = window.__cinehubEmbedMedia[cm];
            if (itemMedia && (itemMedia.indexOf('MIME::') === 0 || isGood(itemMedia))) return itemMedia;
          }
        }
      } catch(e) {}
      try {
        var emitSub = function(lang, label, u) {
          var su = resolveUrl(u);
          if (!su || su.indexOf('http') !== 0) return;
          if (window.__cinehubBridge && typeof window.__cinehubBridge.onMediaFound === 'function') {
            window.__cinehubBridge.onMediaFound('SUB::' + (lang || 'und') + '::' + (label || 'Subtítulos') + '::' + su);
          }
        };
        var tracks = document.querySelectorAll('track[src]');
        for (var ti = 0; ti < tracks.length; ti++) {
          var tk = tracks[ti];
          var kind = (tk.getAttribute('kind') || '').toLowerCase();
          if (!kind || kind === 'subtitles' || kind === 'captions') {
            emitSub(tk.getAttribute('srclang') || '', tk.getAttribute('label') || '', tk.getAttribute('src') || '');
          }
        }
      } catch(e) {}
      try {
        if (typeof jwplayer === 'function') {
          var jw = jwplayer();
          if (jw && typeof jw.getPlaylistItem === 'function') {
            var item = jw.getPlaylistItem();
            if (item && item.tracks && item.tracks.length && window.__cinehubBridge) {
              for (var jt = 0; jt < item.tracks.length; jt++) {
                var trk = item.tracks[jt];
                if (trk && trk.file && (!trk.kind || trk.kind === 'captions' || trk.kind === 'subtitles')) {
                  var jsu = resolveUrl(trk.file);
                  if (jsu) window.__cinehubBridge.onMediaFound('SUB::' + (trk.lang || 'und') + '::' + (trk.label || 'Subtítulos') + '::' + jsu);
                }
              }
            }
            if (item && item.file && isDirectPlayerHookUrl(item.file)) return isGood(item.file) ? resolveUrl(item.file) : ('MIME::VIDEO::' + resolveUrl(item.file));
            if (item && item.sources && item.sources.length && item.sources[0].file && isDirectPlayerHookUrl(item.sources[0].file)) {
              var jvf = resolveUrl(item.sources[0].file);
              return isGood(jvf) ? jvf : ('MIME::VIDEO::' + jvf);
            }
          }
        }
      } catch(e) {}
      try {
        if (typeof videojs === 'function' && videojs.getAllPlayers) {
          var vps = videojs.getAllPlayers() || [];
          for (var vp = 0; vp < vps.length; vp++) {
            var vsrc = vps[vp] && vps[vp].currentSrc ? vps[vp].currentSrc() : '';
            if (vsrc && isDirectPlayerHookUrl(vsrc)) return isGood(vsrc) ? resolveUrl(vsrc) : ('MIME::VIDEO::' + resolveUrl(vsrc));
          }
        }
      } catch(e) {}
      try {
        var extraPlayers = [window.player, window.art, window.dp, window.clapprPlayer, window.plyr];
        for (var ep = 0; ep < extraPlayers.length; ep++) {
          var inst = extraPlayers[ep];
          if (!inst) continue;
          var pSrc = inst.url || inst.source || inst.src || (inst.options && (inst.options.url || inst.options.source)) || (inst.video && inst.video.url) || '';
          if (pSrc && isDirectPlayerHookUrl(pSrc)) return isGood(pSrc) ? resolveUrl(pSrc) : ('MIME::VIDEO::' + resolveUrl(pSrc));
        }
      } catch(e) {}
      var scanDoc = function(doc) {
        if (!doc) return '';
        var videos = doc.querySelectorAll('video, video source, source, [data-video], [data-stream], [data-src], [data-file], [data-url], [data-hls], [data-mp4]');
        for (var i = 0; i < videos.length; i++) {
          var el = videos[i];
          var src = (el.currentSrc || el.src || el.getAttribute('data-hls') || el.getAttribute('data-mp4') || el.getAttribute('data-video') || el.getAttribute('data-stream') || el.getAttribute('data-file') || el.getAttribute('data-url') || el.getAttribute('data-src') || '').trim();
          if (isGood(src)) return resolveUrl(src);
          if ((el.tagName === 'VIDEO' || el.tagName === 'SOURCE') && src && isDirectPlayerHookUrl(src)) return 'MIME::VIDEO::' + resolveUrl(src);
          if (el.tagName === 'VIDEO') {
            try { el.muted = false; if (el.paused) { var p = el.play(); if (p && p.catch) p.catch(function(){}); } } catch(e) {}
          }
        }
        return '';
      };
      var foundMain = scanDoc(document);
      if (foundMain) return foundMain;
      try {
        var iframes = document.querySelectorAll('iframe');
        for (var f = 0; f < iframes.length; f++) {
          try {
            var fd = iframes[f].contentDocument || (iframes[f].contentWindow && iframes[f].contentWindow.document);
            var ff = scanDoc(fd);
            if (ff) return ff;
          } catch(e) {}
        }
      } catch(e) {}
      try {
        if (window.performance && typeof performance.getEntriesByType === 'function') {
          var entries = performance.getEntriesByType('resource') || [];
          for (var j = entries.length - 1; j >= 0; j--) {
            var n = entries[j] && entries[j].name ? entries[j].name : '';
            if (isGood(n)) return n;
          }
        }
      } catch(e) {}
      try {
        var iframesPerf = document.querySelectorAll('iframe');
        for (var fp = 0; fp < iframesPerf.length; fp++) {
          try {
            var iw = iframesPerf[fp].contentWindow;
            if (iw && iw.performance && typeof iw.performance.getEntriesByType === 'function') {
              var iEntries = iw.performance.getEntriesByType('resource') || [];
              for (var k = iEntries.length - 1; k >= 0; k--) {
                var iname = iEntries[k] && iEntries[k].name ? iEntries[k].name : '';
                if (isGood(iname)) return iname;
              }
            }
          } catch(e) {}
        }
      } catch(e) {}
      // Clean transparent click-hijack ad overlays before clicking real player controls
      try {
        var vw = window.innerWidth || 360;
        var vh = window.innerHeight || 220;
        var allEls = document.querySelectorAll('a, div, ins');
        for (var oi = 0; oi < allEls.length; oi++) {
          var oe = allEls[oi];
          if (oe.tagName === 'VIDEO' || oe.querySelector('video, iframe, button, [class*="play" i], [aria-label*="play" i]')) continue;
          var oMeta = (String(oe.className || '') + ' ' + String(oe.id || '') + ' ' + String(oe.getAttribute('aria-label') || '')).toLowerCase();
          if (/(play|reproduc|jw-|vjs-|plyr|art-|dplayer|fp-|video)/i.test(oMeta) && oe.tagName !== 'A') continue;
          var ocs = window.getComputedStyle(oe);
          if (!ocs) continue;
          var oz = parseInt(ocs.zIndex || '0', 10);
          var op = ocs.position;
          if ((op === 'fixed' || op === 'absolute') && oz >= 500) {
            var or = oe.getBoundingClientRect();
            if (or.width >= vw * 0.65 && or.height >= vh * 0.55) {
              oe.style.setProperty('display', 'none', 'important');
              oe.style.setProperty('pointer-events', 'none', 'important');
            }
          }
        }
      } catch(e) {}
      var isVis = function(el) {
        if (!el) return false;
        var cs = window.getComputedStyle(el);
        if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity || '1') <= 0.02) return false;
        var r = el.getBoundingClientRect();
        return r.width > 6 && r.height > 6;
      };
      var selectors = [
        '.vjs-big-play-button',
        '.plyr__control--overlaid',
        '[data-plyr="play"]',
        '.jw-icon-display',
        '.jw-display-icon-container',
        '.jw-icon-playback',
        '.art-state',
        '.dplayer-play-icon',
        '.fp-play',
        '.play-overlay',
        '#vplayer .play',
        '#play-btn',
        'button[aria-label*="Play" i]',
        'button[aria-label*="Reproducir" i]',
        'button[title*="Play" i]',
        'button[title*="Reproducir" i]',
        '.play-button',
        '.btn-play',
        '.play-btn',
        '[class*="play-btn"]'
      ];
      var clickedPlayBtn = false;
      for (var s = 0; s < selectors.length && !clickedPlayBtn; s++) {
        var btns = document.querySelectorAll(selectors[s]);
        for (var bi = 0; bi < btns.length; bi++) {
          if (isVis(btns[bi])) {
            try { btns[bi].click(); clickedPlayBtn = true; break; } catch(e) {}
          }
        }
      }
      var nowTs = Date.now();
      var tabClicks = window.__cinehubTabClicks || 0;
      var lastTabAt = window.__cinehubLastTabAt || 0;
      var hasActivePlayerEl = document.querySelector('video[src], video source[src], iframe[src*="player"], iframe[src*="embed"], iframe[src*="um2"], iframe[src*="vidhide"], iframe[src*="filemoon"], iframe[src*="voe"]');
      if (tabClicks < 4 && (nowTs - lastTabAt >= 2000) && (!hasActivePlayerEl || tabClicks === 0)) {
        var tabSelectors = [
          '#playeroptionsul li:not(.dooplay_player_option_trailer)',
          'ul.TPlayerNv li',
          '.TPlayerNv li',
          'div.Option[data-tplayernv]',
          'button.server-btn',
          '[data-option]',
          '[data-tr]',
          '[data-player]',
          '[data-play]',
          '.ul-mirrors li[data-r]',
          '.ODDIV li',
          'ul.optnslst li',
          '#player li[data-server]',
          '.optns-bx .Button',
          '.servers li',
          '#servers li',
          '.servers-list li',
          '.server-item',
          '.btn-server',
          '.play-video',
          '.reproducir',
          'a.btn-watch',
          '#btn-watch',
          '[data-server]'
        ];
        var candidates = [];
        for (var ts = 0; ts < tabSelectors.length; ts++) {
          var foundTabs = document.querySelectorAll(tabSelectors[ts]);
          for (var ft = 0; ft < foundTabs.length; ft++) {
            if (isVis(foundTabs[ft]) && candidates.indexOf(foundTabs[ft]) === -1) {
              candidates.push(foundTabs[ft]);
            }
          }
        }
        if (tabClicks < candidates.length) {
          window.__cinehubTabClicks = tabClicks + 1;
          window.__cinehubLastTabAt = nowTs;
          try { candidates[tabClicks].click(); } catch(e) {}
        }
      }
      // Detect nested cross-origin embed iframe so Kotlin can follow it directly
      try {
        var nestedIframes = document.querySelectorAll('iframe[src], iframe[data-src]');
        for (var ni = 0; ni < nestedIframes.length; ni++) {
          var rawSrc = (nestedIframes[ni].getAttribute('src') || nestedIframes[ni].getAttribute('data-src') || '').trim();
          var resolvedIframe = resolveUrl(rawSrc);
          if (resolvedIframe && resolvedIframe.indexOf('http') === 0) {
            var il = resolvedIframe.toLowerCase();
            if (il.indexOf('google') === -1 && il.indexOf('facebook') === -1 && il.indexOf('doubleclick') === -1 && il.indexOf('disqus') === -1 && il.indexOf('recaptcha') === -1) {
              if (/\/(embed|player|reproductor|cserver|e|v|f|d)\/|trembed=|trid=|um2\.php|jkplayer|embed69|xupalace|damedamehoy|tomatomatela|dailymotion|tokyvideo|sibnet|vidhide|filelions|streamwish|filemoon|dood|vide0|voe\.|mixdrop|luluvdo|streamtape|goodstream|uqload|wishfast|earnvids|mp4upload|supervideo|yourupload/i.test(il)) {
                return 'IFRAME::' + resolvedIframe;
              }
            }
          }
        }
      } catch(e) {}
      return '';
    })();
""".trimIndent()

private class CineHubSnifferBridge(
    private val onCaptured: (String) -> Unit
) {
    @JavascriptInterface
    fun onMediaFound(url: String) {
        if (url.startsWith("http", ignoreCase = true) || url.startsWith("MIME::") || url.startsWith("SUB::")) {
            runCatching { onCaptured(url) }
        }
    }
}

