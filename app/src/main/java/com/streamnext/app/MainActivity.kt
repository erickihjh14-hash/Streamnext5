package com.streamnext.app

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.streamnext.app.core.configureAppCheck
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.repository.CineHubRepository
import com.streamnext.app.data.repository.LocalUserLibraryStore
import com.streamnext.app.ui.auth.AuthScreen
import com.streamnext.app.ui.auth.LocalSessionStore
import com.streamnext.app.ui.auth.signOut
import androidx.core.content.ContextCompat
import com.streamnext.app.ui.components.BookmarkEditorSheet
import com.streamnext.app.ui.components.CineHubImageLoader
import com.streamnext.app.ui.components.CineHubTopBar
import com.streamnext.app.ui.components.DownloadQualitySheet
import com.streamnext.app.ui.components.HostedEpisodesManagerSheet
import com.streamnext.app.ui.components.HostedMediaEditorSheet
import com.streamnext.app.ui.components.SiteVerificationDialog
import com.streamnext.app.ui.components.SourceEditorSheet
import com.streamnext.app.ui.components.ProfilesSheet
import com.streamnext.app.ui.components.SubscriptionSheet
import com.streamnext.app.ui.components.VidHideApiKeyDialog
import com.streamnext.app.ui.components.isTelevisionDevice
import com.streamnext.app.ui.components.tvFocusRing
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.PresetSources
import com.streamnext.app.ui.screens.DownloadsScreen
import com.streamnext.app.ui.screens.HomeScreen
import com.streamnext.app.ui.screens.InternalWebBrowserScreen
import com.streamnext.app.ui.screens.LibraryScreen
import com.streamnext.app.ui.screens.LibrarySubTab
import com.streamnext.app.ui.screens.ManageableWebSource
import com.streamnext.app.ui.screens.MediaDetailScreen
import com.streamnext.app.ui.screens.NativePlayerScreen
import com.streamnext.app.ui.screens.SearchScreen
import com.streamnext.app.ui.screens.SourcesScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.CineHubViewModel
import com.streamnext.app.ui.viewmodel.UiState
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.streamnext.app.features.EpisodeUpdateScheduler
import com.streamnext.app.features.NewEpisodeNotifier
import com.streamnext.app.features.PlaybackTelemetry

private enum class AppDestination(
    val label: String,
    val testTag: String
) {
    HOME("Inicio", "nav_home"),
    SEARCH("Buscar", "nav_search"),
    SOURCES("Fuentes", "nav_sources"),
    DOWNLOADS("Descargas", "nav_downloads"),
    LIBRARY("Biblioteca", "nav_library")
}

private data class BookmarkDraft(
    val title: String = "",
    val url: String = "",
    val sourceName: String = "",
    val posterUrl: String = "",
    val mediaType: String = MediaType.MOVIE.wireValue
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Guardián de crash: guarda el diagnóstico y reinicia sola la app.
        com.streamnext.app.core.CrashGuard.install(this)
        configureAppCheck(this, intent)
        CineHubImageLoader.installIfNeeded(this)
        com.streamnext.app.core.AppPerformanceManager.init(this)
        com.streamnext.app.core.AppNetworkOptimizer.init(this)
        enableEdgeToEdge()
        // v1.3.0: la app entera (scroll, animaciones, catálogo) pide la tasa
        // máxima del panel (120 Hz si existe). Antes el modo de alta tasa
        // solo se pedía DENTRO del player, así que la UI se movía a 60 Hz y
        // el contenido se sentía menos fluido / más cansado a la vista. El
        // player pisa preferredDisplayModeId durante la reproducción y al
        // salir lo restaura (onResume lo vuelve a pedir).
        requestHighestDisplayMode()
        setContent {
            CineHubTheme {
                AppNavigation()
            }
        }
        // Inicializaciones pesadas DIFERIDAS tras el primer frame, en IO:
        // leen SharedPreferences y parsean JSON (dominios verificados, salud
        // de fuentes, addons). Antes corrían en serie en onCreate ANTES de
        // setContent, bloqueando el hilo principal y retrasando la primera
        // pantalla. Ninguna se necesita para pintar el primer frame: sus
        // flows arrancan en estado por defecto y se actualizan al terminar.
        lifecycleScope.launch(Dispatchers.IO) {
            com.streamnext.app.core.StreamMetadataPrefetchManager.init(this@MainActivity)
            com.streamnext.app.core.ProtectionShieldManager.init(this@MainActivity)
            com.streamnext.app.core.SourceHealthScanner.init(this@MainActivity)
            com.streamnext.app.data.addons.ExternalAddonManager.init(this@MainActivity)
            // Pre-resolucion: autoriza (o no) el precalentamiento leyendo la red
            // real. Sin esto el prewarm quedaba apagado y no se notaba mejora.
            runCatching {
                com.streamnext.app.data.extractor.StreamWarmupSettings.init(this@MainActivity)
                com.streamnext.app.data.extractor.StreamWarmupSettings.refreshFromConnectivity(this@MainActivity)
            }
            // Avisos de episodios nuevos: crea el canal de notificación.
            runCatching { NewEpisodeNotifier.init(this@MainActivity) }
            // Chequeo periódico en segundo plano (WorkManager, red conectada
            // y batería no baja) de episodios nuevos en series universales.
            runCatching { EpisodeUpdateScheduler.schedule(this@MainActivity) }
            // Perfiles: toca el almacén para que el primero se cale al arrancar.
            runCatching { com.streamnext.app.features.ProfileManager.get(this@MainActivity) }
            // Recetas remotas de extracción (recipes.json del repo): se
            // cargan las ya aplicadas y se bajan las nuevas sin nuevo APK.
            runCatching {
                com.streamnext.app.data.extractor.RemoteRecipeStore.init(this@MainActivity)
                com.streamnext.app.data.extractor.RemoteRecipeSync.syncNow(this@MainActivity)
            }
            // Subtítulos automáticos: poda de .srt viejos (7 días).
            runCatching {
                com.streamnext.app.features.AutoSubtitleStore.pruneOld(this@MainActivity.cacheDir)
            }
            // Telemetría ANÓNIMA de fallos (función 11): solo host del servidor
            // y categoría. Sin cuenta Google no sale nada de la app.
            runCatching {
                PlaybackTelemetry.sink = { event ->
                    val uid = Firebase.auth.currentUser?.uid
                    if (!uid.isNullOrBlank()) {
                        FirebaseFirestore.getInstance()
                            .collection("users").document(uid)
                            .collection("playback_telemetry")
                            .add(event)
                    }
                }
            }
        }
    }

    /**
     * Pide el modo de pantalla de mayor refresco cuando el panel lo soporta
     * (p. ej. 120 Hz LTPO). Sin modos >60 Hz no toca nada. Seguro en TVs y
     * paneles fijos: el SO ignora modos inexistentes.
     */
    private fun requestHighestDisplayMode() {
        runCatching {
            val display = windowManager.defaultDisplay
            val best = display.supportedModes
                .maxByOrNull { it.refreshRate }
                ?.takeIf { it.refreshRate > 60.5f }
                ?: return
            val lp = window.attributes
            lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best.refreshRate
            window.attributes = lp
        }
    }

    override fun onResume() {
        super.onResume()
        // El player restaura preferred* a 0 al salir; al volver a primer
        // plano se vuelve a pedir la tasa alta para toda la UI.
        requestHighestDisplayMode()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            CineHubImageLoader.trimMemory(this)
            com.streamnext.app.data.extractor.ProgressiveSearchCache.clear()
        }
    }
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current
    val perfMode by com.streamnext.app.core.AppPerformanceManager.modeFlow.collectAsStateWithLifecycle()
    val fastUiMode by com.streamnext.app.core.AppPerformanceManager.fastUiModeFlow.collectAsStateWithLifecycle()
    val netMode by com.streamnext.app.core.AppNetworkOptimizer.modeFlow.collectAsStateWithLifecycle()
    val isTv = remember(context) { isTelevisionDevice(context) }
    val uiPerfState = remember(context, perfMode, fastUiMode, netMode, isTv) {
        val profile = com.streamnext.app.core.DevicePerformanceProfile.fromContext(context)
        val policy = com.streamnext.app.core.AppNetworkOptimizer.currentPolicy(context, profile)
        com.streamnext.app.core.UiPerformanceState(
            profile = profile,
            networkPolicy = policy,
            reducedGraphics = profile.reduceVisualEffects || fastUiMode,
            isTv = isTv,
            fastUiMode = fastUiMode
        )
    }

    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser
    var localSession by remember { mutableStateOf(LocalSessionStore.load(context)) }
    var skipAutoSignIn by remember { mutableStateOf(false) }

    // Diagnóstico del último cierre inesperado (si lo hubo): se muestra una sola
    // vez tras el reinicio automático para poder copiarlo y corregirlo.
    var crashReportText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        com.streamnext.app.core.CrashGuard.markHealthyStart(context)
        crashReportText = kotlinx.coroutines.withContext(Dispatchers.IO) {
            com.streamnext.app.core.CrashGuard.consumePendingReport(context)
        }
    }
    val crashReport = crashReportText
    if (crashReport != null) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { crashReportText = null },
            title = { Text("La app se cerró inesperadamente") },
            text = {
                Column {
                    Text("Reiniciamos automáticamente. Si vuelve a pasar, copia este diagnóstico y compártelo para corregirlo:")
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            text = crashReport.take(4_000),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(crashReport))
                    crashReportText = null
                }) { Text("Copiar diagnóstico") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { crashReportText = null }) { Text("Cerrar") }
            }
        )
    }

    // --- Control remoto (update.json): kill-switch y auto-actualización ---
    // Se consulta al arrancar (y al reintentar desde el aviso de mantenimiento)
    // con tiempo de espera corto: si la red falla, la app sigue normalmente.
    var updateCheckRound by remember { mutableStateOf(0) }
    var updateStatus by remember { mutableStateOf<com.streamnext.app.core.UpdateStatus?>(null) }
    LaunchedEffect(updateCheckRound) {
        updateStatus = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.streamnext.app.core.AppUpdater.fetchUpdateStatus(context)
            }.getOrNull()
        }
    }
    val remoteStatus = updateStatus
    val killSwitchStatus = remoteStatus?.takeIf { !it.isAppEnabled }
    val mandatoryStatus = remoteStatus?.takeIf {
        it.isAppEnabled && it.forceUpdate && it.hasUpdateFor(BuildConfig.VERSION_CODE.toLong())
    }
    val offeredStatus = remoteStatus?.takeIf {
        it.isAppEnabled && !it.forceUpdate && it.hasUpdateFor(BuildConfig.VERSION_CODE.toLong())
    }

    CompositionLocalProvider(com.streamnext.app.core.LocalUiPerformanceState provides uiPerfState) {
        when {
            killSwitchStatus != null -> {
                com.streamnext.app.ui.components.MaintenanceScreen(
                    message = killSwitchStatus.maintenanceMessage,
                    onRetry = { updateCheckRound = updateCheckRound + 1 }
                )
            }
            user != null -> {
                key(user.uid) {
                    CineHubMainShell(
                        currentUserId = user.uid,
                        userDisplayName = user.displayName ?: user.email ?: "Usuario Google",
                        isGoogleAccount = true,
                        isTv = isTv,
                        networkMode = netMode,
                        onSignedOut = {
                            localSession = LocalSessionStore.load(context)
                            skipAutoSignIn = true
                        }
                    )
                }
            }
            localSession.isActive -> {
                key(localSession.userId) {
                    CineHubMainShell(
                        currentUserId = localSession.userId,
                        userDisplayName = localSession.displayName,
                        isGoogleAccount = false,
                        isTv = isTv,
                        networkMode = netMode,
                        onSignedOut = {
                            LocalSessionStore.clear(context)
                            localSession = LocalSessionStore.load(context)
                            skipAutoSignIn = true
                        }
                    )
                }
            }
            else -> {
                AuthScreen(
                    onGoogleAuthSuccess = {
                        LocalSessionStore.clear(context)
                        localSession = LocalSessionStore.load(context)
                        skipAutoSignIn = false
                    },
                    onNonGoogleSignIn = { name ->
                        localSession = LocalSessionStore.startNonGoogleSession(context, name)
                        skipAutoSignIn = false
                    },
                    skipAutoSignIn = skipAutoSignIn
                )
            }
        }
        // Bienvenida la primera vez (3 pantallas): dispositivo + idioma + fuentes.
        var showWelcomeOnboarding by remember { mutableStateOf(false) }
        LaunchedEffect(user, localSession.isActive) {
            if ((user != null || localSession.isActive) &&
                !com.streamnext.app.features.StreamNextPreferences.get(context).onboardingCompleted
            ) {
                showWelcomeOnboarding = true
            }
        }
        if (showWelcomeOnboarding) {
            com.streamnext.app.ui.components.WelcomeOnboardingDialog(
                onFinished = { showWelcomeOnboarding = false }
            )
        }

        // Actualización obligatoria (no descartable) y oferta opcional.
        val mandatory = mandatoryStatus
        if (mandatory != null) {
            com.streamnext.app.ui.components.ForceUpdateDialog(status = mandatory)
        }
        var offerDismissed by remember { mutableStateOf(false) }
        val offered = offeredStatus
        if (offered != null && !offerDismissed) {
            com.streamnext.app.ui.components.OfferUpdateDialog(
                status = offered,
                onDismiss = { offerDismissed = true }
            )
        }
    }
}

@Composable
private fun CineHubMainShell(
    currentUserId: String,
    userDisplayName: String?,
    isGoogleAccount: Boolean,
    isTv: Boolean,
    networkMode: com.streamnext.app.core.NetworkDataMode,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: CineHubViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val extractor = WebCatalogExtractor(DefaultWebPageFetcher(app.applicationContext))
                val prefs = app.getSharedPreferences("cinehub_presets", Context.MODE_PRIVATE)
                val localLibraryPrefs = app.getSharedPreferences("cinehub_local_library", Context.MODE_PRIVATE)
                val repo = CineHubRepository(
                    db = db,
                    auth = Firebase.auth,
                    localStore = LocalUserLibraryStore(localLibraryPrefs),
                    sessionUserId = currentUserId
                )
                CineHubViewModel(repo, currentUserId, extractor, prefs, appContext = app.applicationContext)
            }
        }
    )

    // Solo recolectamos los 4 flujos estructurales en el shell raíz para evitar recomposiciones globales en gama baja
    val selectedDetailState by viewModel.selectedDetailState.collectAsStateWithLifecycle()
    val activePlayback by viewModel.activePlayback.collectAsStateWithLifecycle()
    val isPlayerMinimized by viewModel.isPlayerMinimized.collectAsStateWithLifecycle()
    val isResolvingDirectPlay by viewModel.isResolvingDirectPlay.collectAsStateWithLifecycle()

    var currentDestination by remember { mutableStateOf(AppDestination.HOME) }
    var librarySubTab by remember { mutableStateOf(LibrarySubTab.BOOKMARKS) }
    var inspectedSourceFilter by remember { mutableStateOf<Pair<String, String>?>(null) }
    var internalBrowserRequest by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var interactiveEpisodesDetail by remember { mutableStateOf<com.streamnext.app.data.model.ExtractedMediaDetail?>(null) }
    var openPersonalServerInSources by remember { mutableStateOf(false) }

    var askedNotificationPermission by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* La descarga continúa aunque las notificaciones estén desactivadas */ }

    fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotificationPermission) {
            askedNotificationPermission = true
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    var showSourceSheet by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<StreamingSource?>(null) }

    var showHostedEditorSheet by remember { mutableStateOf(false) }
    var editingHostedMedia by remember { mutableStateOf<HostedMediaItem?>(null) }
    var managingEpisodesForHosted by remember { mutableStateOf<HostedMediaItem?>(null) }
    var showVidHideApiKeyDialog by remember { mutableStateOf(false) }

    var showBookmarkSheet by remember { mutableStateOf(false) }
    var showSubscriptionSheet by remember { mutableStateOf(false) }
    var showProfilesSheet by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var editingBookmark by remember { mutableStateOf<ContentBookmark?>(null) }
    var bookmarkDraft by remember { mutableStateOf<BookmarkDraft?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    StatusBannerCollector(viewModel = viewModel, snackbarHostState = snackbarHostState)

    // Auto-actualización (plan punto 3): el chequeo vive en AppNavigation, en
    // la raíz, vía update.json (versionCode/apkUrl/changeLog/forceUpdate) más
    // el kill-switch global. Antes había aquí un GET diario a la API de
    // Releases con un diálogo que solo abría el navegador: quedaba fuera del
    // alcance del kill-switch (no cubría el arranque sin sesión) y duplicaba
    // el aviso. El comparador semántico sigue en GitHubUpdateChecker (tests).

    // Permiso de notificaciones: sin él no pueden mostrarse los avisos de
    // episodios nuevos (función 2). Se pide una sola vez por sesión.
    LaunchedEffect(Unit) { requestNotificationsIfNeeded() }

    // Enlace compartido (streamnext://watch?url=…&t=…): abre el detalle y
    // al reproducir arranca en el segundo indicado.
    LaunchedEffect(Unit) {
        val activity = context as? android.app.Activity ?: return@LaunchedEffect
        val link = com.streamnext.app.features.ShareLinks.parse(activity.intent)
        if (link != null && link.detailUrl.isNotBlank()) {
            viewModel.openSharedWatchLink(link)
        }
    }

    // 2A: con cuenta Google, migrar biblioteca local a la nube una sola vez
    // y sincronizar preferencias (subtítulos, calidad forzada, filtros, saltos).
    // La sesión local ya no usa la cuenta: el historial/favoritos viven en
    // Firestore por usuario desde el repositorio.
    LaunchedEffect(currentUserId, isGoogleAccount) {
        if (isGoogleAccount) {
            runCatching {
                com.streamnext.app.features.CloudLibrarySync.pullPreferencesIfNewer(context, currentUserId)
                com.streamnext.app.features.CloudLibrarySync.migrateLocalLibraryToCloud(context, currentUserId)
                com.streamnext.app.features.CloudLibrarySync.pullHistoryMerge(context, currentUserId)
                com.streamnext.app.features.CloudLibrarySync.pushPreferences(context, currentUserId)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = isTv || maxWidth >= 600.dp
        val showUnderlayContent = activePlayback == null || isPlayerMinimized
        val showMainTabs = selectedDetailState == null && internalBrowserRequest == null && showUnderlayContent
        val hasMiniPlayer = activePlayback != null && isPlayerMinimized

        androidx.activity.compose.BackHandler(
            enabled = isTv && showMainTabs && currentDestination != AppDestination.HOME &&
                !showSourceSheet && !showBookmarkSheet && !showHostedEditorSheet &&
                managingEpisodesForHosted == null && !showVidHideApiKeyDialog && interactiveEpisodesDetail == null
        ) {
            currentDestination = AppDestination.HOME
        }

        Box(modifier = Modifier.fillMaxSize()) {
        if (showMainTabs) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            // Barra estilo Netflix: 4 destinos. Fuentes sale de
                            // la barra (sigue accesible desde Inicio, Buscar y
                            // los estados vacíos vía onSeeAllSources).
                            AppDestination.entries.filter { it != AppDestination.SOURCES }.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    icon = {
                                        ScopedDestinationNavIcon(
                                            destination = dest,
                                            selected = selected,
                                            viewModel = viewModel
                                        )
                                    },
                                    label = { Text(dest.label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.White,
                                        selectedTextColor = MaterialTheme.colorScheme.onBackground,
                                        indicatorColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(bottom = if (hasMiniPlayer) 80.dp else 0.dp)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxHeight()
                                .statusBarsPadding()
                                .padding(vertical = if (isTv) 16.dp else 0.dp)
                        ) {
                            // Barra estilo Netflix: 4 destinos. Fuentes sale de
                            // la barra (sigue accesible desde Inicio, Buscar y
                            // los estados vacíos vía onSeeAllSources).
                            AppDestination.entries.filter { it != AppDestination.SOURCES }.forEach { dest ->
                                val selected = currentDestination == dest
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentDestination = dest },
                                    icon = {
                                        ScopedDestinationNavIcon(
                                            destination = dest,
                                            selected = selected,
                                            viewModel = viewModel
                                        )
                                    },
                                    label = { Text(dest.label) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = Color.White,
                                        selectedTextColor = MaterialTheme.colorScheme.onBackground,
                                        indicatorColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier
                                        .tvFocusRing(shape = RoundedCornerShape(14.dp))
                                        .testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .padding(horizontal = if (isTv) 16.dp else 0.dp, vertical = if (isTv) 8.dp else 0.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (isTv) Modifier else Modifier.widthIn(max = 1280.dp))
                        ) {
                            CineHubTopBar(
                                userDisplayName = userDisplayName,
                                isGoogleAccount = isGoogleAccount,
                                onAccountClick = {
                                    if (!isGoogleAccount) {
                                        LocalSessionStore.clear(context)
                                        onSignedOut()
                                    }
                                },
                                currentNetworkMode = networkMode,
                                onNetworkModeChange = { mode ->
                                    com.streamnext.app.core.AppNetworkOptimizer.setMode(context, mode)
                                },
                                onToggleStreamPrefetch = { enabled ->
                                    viewModel.setStreamMetadataPrefetchEnabled(enabled)
                                },
                                onResetFrequentSources = {
                                    viewModel.clearFrequentSourcePrefetchStats()
                                },
                                onSignOutClick = {
                                    if (isGoogleAccount) {
                                        signOut(
                                            credentialManager = credentialManager,
                                            scope = scope,
                                            context = context,
                                            onSignOutComplete = onSignedOut
                                        )
                                    } else {
                                        LocalSessionStore.clear(context)
                                        onSignedOut()
                                    }
                                }
                            )

                            // v1.3.0: transición suave entre pestañas (fade +
                            // desplazamiento corto con resorte). Antes era un
                            // corte seco. Se salta en modo UI rápida/TV con
                            // gráficos reducidos para no gastar GPU.
                            val screenEnterAnim = remember { Animatable(1f) }
                            val perfNow = com.streamnext.app.core.LocalUiPerformanceState.current
                            val screenAnimEnabled = perfNow?.fastUiMode != true && perfNow?.reducedGraphics != true
                            LaunchedEffect(currentDestination) {
                                if (screenAnimEnabled) {
                                    screenEnterAnim.snapTo(0.88f)
                                    screenEnterAnim.animateTo(
                                        1f,
                                        spring(dampingRatio = 0.82f, stiffness = 320f)
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .graphicsLayer {
                                        val v = screenEnterAnim.value
                                        alpha = v
                                        translationX = (1f - v) * 42f
                                    }
                            ) {
                                // SaveableStateHolder por pestaña: al cambiar de
                                // destino se guarda el estado salvable (scroll
                                // de listas, campos) y se restaura al volver.
                                // Antes todo se destruía y Home/Search se
                                // recomponían desde cero en cada cambio de tab.
                                val saveableStateHolder = rememberSaveableStateHolder()
                                saveableStateHolder.SaveableStateProvider(currentDestination.name) {
                                when (currentDestination) {
                                    AppDestination.HOME -> HomeTabScope(
                                        viewModel = viewModel,
                                        inspectedSourceFilter = inspectedSourceFilter,
                                        onUpdateInspectedSourceFilter = { inspectedSourceFilter = it },
                                        onOpenSearchTab = { currentDestination = AppDestination.SEARCH },
                                        onOpenInternalBrowser = { internalBrowserRequest = "" to null },
                                        onAddSourceClick = {
                                            editingSource = null
                                            showSourceSheet = true
                                        },
                                        onSeeAllSources = { currentDestination = AppDestination.SOURCES },
                                        onSeeAllBookmarks = {
                                            librarySubTab = LibrarySubTab.BOOKMARKS
                                            currentDestination = AppDestination.LIBRARY
                                        },
                                        onSeeAllHistory = {
                                            librarySubTab = LibrarySubTab.HISTORY
                                            currentDestination = AppDestination.LIBRARY
                                        },
                                        onUploadToPersonalServer = {
                                            editingHostedMedia = null
                                            showHostedEditorSheet = true
                                        },
                                        onOpenPersonalServerTab = {
                                            openPersonalServerInSources = true
                                            currentDestination = AppDestination.SOURCES
                                        },
                                        onOpenSubscription = { showSubscriptionSheet = true },
                                        onOpenProfiles = { showProfilesSheet = true },
                                        onOpenAbout = { showAboutDialog = true }
                                    )

                                    AppDestination.SEARCH -> SearchTabScope(
                                        viewModel = viewModel,
                                        onSeeAllSources = { currentDestination = AppDestination.SOURCES },
                                        onOpenInternalBrowser = { query, url ->
                                            internalBrowserRequest = query to url
                                        },
                                        onOpenProviderCatalog = { sourceId, sourceName ->
                                            viewModel.selectAndExtractProvider(sourceId)
                                            inspectedSourceFilter = sourceId to sourceName
                                            currentDestination = AppDestination.HOME
                                        }
                                    )

                                    AppDestination.SOURCES -> SourcesTabScope(
                                        viewModel = viewModel,
                                        inspectedSourceFilter = inspectedSourceFilter,
                                        onClearInspectedSourceFilter = { inspectedSourceFilter = null },
                                        onInspectSourceCatalog = { sourceId, sourceName ->
                                            viewModel.selectAndExtractProvider(sourceId)
                                            inspectedSourceFilter = sourceId to sourceName
                                            currentDestination = AppDestination.HOME
                                        },
                                        onAddSourceClick = {
                                            editingSource = null
                                            showSourceSheet = true
                                        },
                                        onEditSourceClick = { src ->
                                            editingSource = src
                                            showSourceSheet = true
                                        },
                                        onOpenInternalBrowser = { internalBrowserRequest = "" to null },
                                        openPersonalServerInSources = openPersonalServerInSources,
                                        onPersonalServerTabSeen = { openPersonalServerInSources = false },
                                        onAddHostedClick = {
                                            editingHostedMedia = null
                                            showHostedEditorSheet = true
                                        },
                                        onConfigureVidHideKey = { showVidHideApiKeyDialog = true },
                                        onEditHosted = { hosted ->
                                            editingHostedMedia = hosted
                                            showHostedEditorSheet = true
                                        },
                                        onManageHostedEpisodes = { hosted -> managingEpisodesForHosted = hosted }
                                    )

                                    AppDestination.DOWNLOADS -> DownloadsTabScope(viewModel = viewModel)

                                    AppDestination.LIBRARY -> LibraryTabScope(
                                        viewModel = viewModel,
                                        selectedTab = librarySubTab,
                                        onSelectTab = { librarySubTab = it },
                                        isGoogleAccount = isGoogleAccount,
                                        onAddBookmarkClick = {
                                            editingBookmark = null
                                            bookmarkDraft = null
                                            showBookmarkSheet = true
                                        },
                                        onEditBookmarkClick = { bm ->
                                            editingBookmark = bm
                                            bookmarkDraft = null
                                            showBookmarkSheet = true
                                        },
                                        onSwitchToGoogleSignIn = {
                                            LocalSessionStore.clear(context)
                                            onSignedOut()
                                        }
                                    )
                                }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (selectedDetailState != null && showUnderlayContent) {
            selectedDetailState?.let { detailState ->
                DetailOverlayScope(
                    viewModel = viewModel,
                    detailState = detailState,
                    hasMiniPlayer = hasMiniPlayer,
                    requestNotificationsIfNeeded = ::requestNotificationsIfNeeded,
                    onOpenInteractiveEpisodes = { detail -> interactiveEpisodesDetail = detail },
                    onOpenInBrowser = { url, title -> internalBrowserRequest = title to url }
                )
            }
        }

        if (internalBrowserRequest != null && showUnderlayContent) {
            internalBrowserRequest?.let { (query, url) ->
                val activeDescriptors by viewModel.activeDescriptors.collectAsStateWithLifecycle()
                InternalWebBrowserScreen(
                    initialQuery = query,
                    initialUrl = url,
                    activeSources = activeDescriptors,
                    onExtractHtmlToCatalog = { html, pageUrl, srcName, filter ->
                        viewModel.extractItemsFromBrowserHtml(html, pageUrl, srcName, filter)
                    },
                    onDetectStreamsInHtml = { html, pageUrl ->
                        viewModel.extractStreamsFromBrowserHtml(html, pageUrl)
                    },
                    onOpenMediaDetail = { item -> viewModel.openMediaDetail(item) },
                    onPlaySniffedStream = { title, pageUrl, stream ->
                        viewModel.playSniffedBrowserStream(title, pageUrl, stream)
                    },
                    onPlayDetectedStreams = { title, pageUrl, streams ->
                        val primary = streams.firstOrNull()
                        if (primary != null) {
                            viewModel.playSniffedBrowserStream(title, pageUrl, primary, streams.drop(1))
                        }
                    },
                    onSaveCurrentSite = { name, siteUrl ->
                        editingSource = StreamingSource(name = name, url = siteUrl)
                        showSourceSheet = true
                    },
                    onSaveStreamToPersonalServer = { title, pageUrl, streamUrl ->
                        viewModel.saveQuickLinkToPersonalServer(
                            title = title,
                            pageUrl = pageUrl,
                            streamUrl = streamUrl
                        )
                    },
                    onClose = { internalBrowserRequest = null },
                    modifier = Modifier.padding(bottom = if (hasMiniPlayer) 80.dp else 0.dp)
                )
            }
        }

        interactiveEpisodesDetail?.let { targetDetail ->
            com.streamnext.app.ui.screens.InteractiveEpisodeExtractorOverlay(
                seriesTitle = targetDetail.item.title,
                initialUrl = targetDetail.item.detailUrl,
                useDesktopMode = targetDetail.item.useDesktopMode,
                onExtractEpisodesFromHtml = { html, pageUrl ->
                    viewModel.extractEpisodesFromInteractiveHtml(html, pageUrl, targetDetail.item.title)
                },
                onImportEpisodes = { episodes ->
                    viewModel.importEpisodesFromInteractiveWeb(targetDetail, episodes)
                    interactiveEpisodesDetail = null
                },
                onDismiss = { interactiveEpisodesDetail = null }
            )
        }

        if (activePlayback != null) {
            activePlayback?.let { session ->
                val playerContainerModifier = if (isPlayerMinimized) {
                    val bottomOffset = if (showMainTabs && !useRail) 88.dp else 12.dp
                    Modifier
                        .align(if (useRail) Alignment.BottomEnd else Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(start = 12.dp, end = 12.dp, bottom = bottomOffset)
                } else {
                    Modifier.fillMaxSize()
                }
                PlayerOverlayScope(
                    viewModel = viewModel,
                    session = session,
                    isPlayerMinimized = isPlayerMinimized,
                    onBookmarkClick = {
                        editingBookmark = null
                        bookmarkDraft = BookmarkDraft(
                            title = session.title,
                            url = session.detailUrl,
                            sourceName = session.sourceName,
                            posterUrl = session.posterUrl,
                            mediaType = session.mediaType.wireValue
                        )
                        showBookmarkSheet = true
                    },
                    onOpenInInternalWebPlayer = { targetUrl, targetTitle ->
                        viewModel.closePlayback()
                        internalBrowserRequest = targetTitle to targetUrl
                    },
                    modifier = playerContainerModifier
                )
            }
        }

        if (isResolvingDirectPlay && showUnderlayContent) {
            androidx.compose.material3.Surface(
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                text = "Extrayendo y reproduciendo...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    bottom = when {
                        hasMiniPlayer && showMainTabs && !useRail -> 164.dp
                        hasMiniPlayer -> 92.dp
                        activePlayback != null || selectedDetailState != null || internalBrowserRequest != null -> 24.dp
                        else -> 72.dp
                    }
                )
        )

        if (showSourceSheet) {
            SourceEditorSheet(
                initialSource = editingSource,
                onDismiss = {
                    showSourceSheet = false
                    editingSource = null
                },
                onSave = { name, url, category, description, accentHex, isFavorite, useDesktopMode, itemSelector, titleSelector, posterSelector, linkSelector ->
                    val existing = editingSource
                    if (existing == null || existing.id.isBlank()) {
                        viewModel.addCustomSource(
                            name = name,
                            url = url,
                            category = category,
                            description = description,
                            accentHex = accentHex,
                            isFavorite = isFavorite,
                            useDesktopMode = useDesktopMode,
                            itemSelector = itemSelector,
                            titleSelector = titleSelector,
                            posterSelector = posterSelector,
                            linkSelector = linkSelector
                        )
                    } else {
                        viewModel.updateCustomSource(
                            existing.copy(
                                name = name,
                                url = url,
                                category = category,
                                description = description,
                                accentHex = accentHex,
                                isFavorite = isFavorite,
                                useDesktopMode = useDesktopMode,
                                itemSelector = itemSelector,
                                titleSelector = titleSelector,
                                posterSelector = posterSelector,
                                linkSelector = linkSelector
                            )
                        )
                    }
                    showSourceSheet = false
                    editingSource = null
                }
            )
        }

        if (showBookmarkSheet) {
            val activeDescriptors by viewModel.activeDescriptors.collectAsStateWithLifecycle()
            val availableSourceNames = remember(activeDescriptors) {
                activeDescriptors.map { it.name }.distinct()
            }
            BookmarkEditorSheet(
                initialBookmark = editingBookmark,
                prefillTitle = bookmarkDraft?.title.orEmpty(),
                prefillUrl = bookmarkDraft?.url.orEmpty(),
                prefillSourceName = bookmarkDraft?.sourceName.orEmpty(),
                prefillPosterUrl = bookmarkDraft?.posterUrl.orEmpty(),
                prefillMediaType = bookmarkDraft?.mediaType ?: MediaType.MOVIE.wireValue,
                availableSourceNames = availableSourceNames,
                onDismiss = {
                    showBookmarkSheet = false
                    editingBookmark = null
                    bookmarkDraft = null
                },
                onSave = { title, url, sourceName, posterUrl, mediaType, category, notes, isFavorite ->
                    val existing = editingBookmark
                    if (existing == null) {
                        viewModel.addBookmark(
                            title = title,
                            url = url,
                            sourceName = sourceName,
                            posterUrl = posterUrl,
                            mediaType = mediaType,
                            category = category,
                            notes = notes,
                            isFavorite = isFavorite
                        )
                    } else {
                        viewModel.updateBookmark(
                            existing.copy(
                                title = title,
                                url = url,
                                sourceName = sourceName,
                                posterUrl = posterUrl,
                                mediaType = mediaType,
                                category = category,
                                notes = notes,
                                isFavorite = isFavorite
                            )
                        )
                    }
                    showBookmarkSheet = false
                    editingBookmark = null
                    bookmarkDraft = null
                }
            )
        }

        // Planes de suscripción (prueba de monetización).
        if (showSubscriptionSheet) {
            SubscriptionSheet(
                onDismiss = { showSubscriptionSheet = false }
            )
        }

        // Soporte y privacidad dentro de la app (hoja de lanzamiento).
        if (showAboutDialog) {
            com.streamnext.app.ui.components.AboutSupportDialog(
                onDismiss = { showAboutDialog = false }
            )
        }

        // Perfiles (continuar viendo por perfil + modo niños).
        if (showProfilesSheet) {
            ProfilesSheet(
                viewModel = viewModel,
                onDismiss = { showProfilesSheet = false }
            )
        }

        PendingVerificationAndDownloadDialogsScope(
            viewModel = viewModel,
            requestNotificationsIfNeeded = ::requestNotificationsIfNeeded
        )

        if (showHostedEditorSheet) {
            val vidHideApiKeyConfigured by viewModel.vidHideApiKeyConfigured.collectAsStateWithLifecycle()
            val isUploadingToVidHide by viewModel.isUploadingToVidHide.collectAsStateWithLifecycle()
            HostedMediaEditorSheet(
                initialItem = editingHostedMedia,
                vidHideApiKeyConfigured = vidHideApiKeyConfigured,
                isUploadingToVidHide = isUploadingToVidHide,
                onUploadRemoteUrlToVidHide = { remoteUrl, onResult ->
                    viewModel.uploadRemoteVideoToVidHide(remoteUrl, onResult = onResult)
                },
                onOpenVidHideApiKeyDialog = { showVidHideApiKeyDialog = true },
                onDismiss = {
                    showHostedEditorSheet = false
                    editingHostedMedia = null
                },
                onSave = { title, mediaType, primaryUrl, vidhideUrl, backupUrl, posterUrl, year, qualityLabel, synopsis, pinned, uploadToVidHideCloud ->
                    val existing = editingHostedMedia
                    if (existing == null || existing.id.isBlank()) {
                        viewModel.hostMediaOnPersonalServer(
                            title = title,
                            mediaType = mediaType,
                            primaryUrl = primaryUrl,
                            vidhideUrl = vidhideUrl,
                            backupStreamUrl = backupUrl,
                            posterUrl = posterUrl,
                            synopsis = synopsis,
                            year = year,
                            qualityLabel = qualityLabel,
                            pinned = pinned,
                            uploadToVidHideCloud = uploadToVidHideCloud
                        )
                    } else {
                        viewModel.updateHostedMedia(
                            existing.copy(
                                title = title,
                                mediaType = mediaType.wireValue,
                                streamUrl = primaryUrl,
                                vidhideUrl = vidhideUrl,
                                backupStreamUrl = backupUrl,
                                posterUrl = posterUrl,
                                year = year,
                                qualityLabel = qualityLabel,
                                synopsis = synopsis,
                                pinned = pinned
                            )
                        )
                    }
                    showHostedEditorSheet = false
                    editingHostedMedia = null
                }
            )
        }

        managingEpisodesForHosted?.let { hostedSeries ->
            val episodesFlow = remember(hostedSeries.id) {
                viewModel.observeHostedEpisodesFlow(hostedSeries.id)
            }
            val episodes by episodesFlow.collectAsStateWithLifecycle(emptyList())
            HostedEpisodesManagerSheet(
                series = hostedSeries,
                episodes = episodes,
                onPlaySeriesFromEpisode = { series ->
                    managingEpisodesForHosted = null
                    viewModel.playHostedMedia(series)
                },
                onAddEpisode = { season, epNum, epTitle, epStream, epVidHide ->
                    viewModel.addEpisodeToHostedSeries(
                        mediaId = hostedSeries.id,
                        seasonNumber = season,
                        episodeNumber = epNum,
                        title = epTitle,
                        streamUrl = epStream,
                        vidhideUrl = epVidHide
                    )
                },
                onDeleteEpisode = { epId ->
                    viewModel.deleteHostedEpisode(hostedSeries.id, epId)
                },
                onDismiss = { managingEpisodesForHosted = null }
            )
        }

        if (showVidHideApiKeyDialog) {
            val vidHideApiKeyConfigured by viewModel.vidHideApiKeyConfigured.collectAsStateWithLifecycle()
            VidHideApiKeyDialog(
                hasConfiguredKey = vidHideApiKeyConfigured,
                onSaveKey = { key -> viewModel.saveVidHideApiKey(key) },
                onDismiss = { showVidHideApiKeyDialog = false }
            )
        }
        }
    }
}

@Composable
private fun StatusBannerCollector(
    viewModel: CineHubViewModel,
    snackbarHostState: SnackbarHostState
) {
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }
}

@Composable
private fun ScopedDestinationNavIcon(
    destination: AppDestination,
    selected: Boolean,
    viewModel: CineHubViewModel
) {
    if (destination == AppDestination.DOWNLOADS) {
        val activeDownloadCount by viewModel.activeDownloadCount.collectAsStateWithLifecycle()
        DestinationNavIcon(
            destination = destination,
            selected = selected,
            activeDownloadCount = activeDownloadCount
        )
    } else {
        DestinationNavIcon(
            destination = destination,
            selected = selected,
            activeDownloadCount = 0
        )
    }
}

@Composable
private fun HomeTabScope(
    viewModel: CineHubViewModel,
    inspectedSourceFilter: Pair<String, String>?,
    onUpdateInspectedSourceFilter: (Pair<String, String>?) -> Unit,
    onOpenSearchTab: () -> Unit,
    onOpenInternalBrowser: () -> Unit,
    onAddSourceClick: () -> Unit,
    onSeeAllSources: () -> Unit,
    onSeeAllBookmarks: () -> Unit,
    onSeeAllHistory: () -> Unit,
    onUploadToPersonalServer: () -> Unit,
    onOpenPersonalServerTab: () -> Unit,
    onOpenSubscription: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenAbout: () -> Unit = {}
) {
    val context = LocalContext.current
    val catalogState by viewModel.catalogState.collectAsStateWithLifecycle()
    val isRefreshingCatalog by viewModel.isRefreshingCatalog.collectAsStateWithLifecycle()
    val activeDescriptors by viewModel.activeDescriptors.collectAsStateWithLifecycle()
    val bookmarksState by viewModel.bookmarksState.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()
    val typeFilter by viewModel.typeFilter.collectAsStateWithLifecycle()
    val sortOption by viewModel.sortOption.collectAsStateWithLifecycle()
    val hostedMediaState by viewModel.hostedMediaState.collectAsStateWithLifecycle()

    val hostedMediaList = (hostedMediaState as? UiState.Success)?.data.orEmpty()
    val allSections = (catalogState as? UiState.Success)?.data.orEmpty()
    val displayedCatalogState = remember(catalogState, inspectedSourceFilter) {
        val filterId = inspectedSourceFilter?.first
        if (filterId != null && catalogState is UiState.Success) {
            UiState.Success((catalogState as UiState.Success).data.filter { it.sourceId == filterId })
        } else {
            catalogState
        }
    }

    val sharedPerf = com.streamnext.app.core.LocalUiPerformanceState.current
    val prefetchSignature = remember(allSections) {
        val first = allSections.firstOrNull { it.items.isNotEmpty() }?.items?.firstOrNull()
        if (first == null) "" else "${allSections.size}:${first.detailUrl}"
    }
    LaunchedEffect(prefetchSignature, sharedPerf?.profile?.isLowEnd) {
        if (prefetchSignature.isNotEmpty() && sharedPerf?.profile?.isLowEnd != true) {
            val urls = allSections.asSequence()
                .flatMap { it.items.asSequence() }
                .map { it.posterUrl }
                .filter { it.isNotBlank() }
                .distinct()
                .take(14)
                .toList()
            if (urls.isNotEmpty()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    CineHubImageLoader.prefetchPosters(context = context, urls = urls)
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (inspectedSourceFilter != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = true,
                    onClick = { onUpdateInspectedSourceFilter(null) },
                    label = { Text("Fuente: ${inspectedSourceFilter.second}") },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Ver todas las fuentes",
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White,
                        selectedTrailingIconColor = Color.White
                    )
                )
            }
        }
        HomeScreen(
            catalogState = displayedCatalogState,
            allAvailableSections = allSections,
            isRefreshingCatalog = isRefreshingCatalog,
            selectedProviderId = inspectedSourceFilter?.first,
            onSelectProviderId = { id ->
                onUpdateInspectedSourceFilter(
                    if (id == null) {
                        null
                    } else {
                        viewModel.selectAndExtractProvider(id)
                        val found = allSections.firstOrNull { it.sourceId == id }
                        val fallbackDesc = activeDescriptors.firstOrNull { it.id == id }
                        when {
                            found != null -> found.sourceId to found.sourceName
                            fallbackDesc != null -> fallbackDesc.id to fallbackDesc.name
                            else -> null
                        }
                    }
                )
            },
            bookmarksState = bookmarksState,
            typeFilter = typeFilter,
            sortOption = sortOption,
            onTypeFilterChange = { viewModel.setTypeFilter(it) },
            onOpenSearchTab = onOpenSearchTab,
            onOpenInternalBrowser = onOpenInternalBrowser,
            onRefreshCatalog = { viewModel.refreshCatalogNow() },
            onOpenMediaDetail = { item -> viewModel.openMediaDetail(item) },
            onPlayMediaDirectly = { item -> viewModel.playMediaDirectly(item) },
            onPrefetchMedia = { item -> viewModel.prefetchMediaDetail(item) },
            onOpenBookmark = { bm -> viewModel.openMediaDetailFromBookmark(bm) },
            onQuickBookmarkMedia = { item -> viewModel.quickBookmarkMedia(item) },
            onAddSourceClick = onAddSourceClick,
            onSeeAllSources = onSeeAllSources,
            onSeeAllBookmarks = onSeeAllBookmarks,
            historyState = historyState,
            onOpenHistoryItem = { entry -> viewModel.openHistoryItem(entry) },
            onSeeAllHistory = onSeeAllHistory,
            hostedMedia = hostedMediaList,
            onPlayHostedMedia = { hosted -> viewModel.playHostedMedia(hosted) },
            onOpenHostedMedia = { hosted -> viewModel.openMediaDetail(hosted.toCatalogMediaItem()) },
            onUploadToPersonalServer = onUploadToPersonalServer,
            onOpenPersonalServerTab = onOpenPersonalServerTab,
            onOpenSubscription = onOpenSubscription,
            onOpenProfiles = onOpenProfiles,
            onOpenAbout = onOpenAbout,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SearchTabScope(
    viewModel: CineHubViewModel,
    onSeeAllSources: () -> Unit,
    onOpenInternalBrowser: (String, String?) -> Unit,
    onOpenProviderCatalog: (String, String) -> Unit
) {
    val webSearchQuery by viewModel.webSearchQuery.collectAsStateWithLifecycle()
    val isGlobalSearch by viewModel.isGlobalSearch.collectAsStateWithLifecycle()
    val selectedSearchSourceId by viewModel.selectedSearchSourceId.collectAsStateWithLifecycle()
    val isExtractingSelectedProvider by viewModel.isExtractingSelectedProvider.collectAsStateWithLifecycle()
    val webSearchState by viewModel.webSearchState.collectAsStateWithLifecycle()
    val verificationByUrl by viewModel.verificationByUrl.collectAsStateWithLifecycle()
    val activeDescriptors by viewModel.activeDescriptors.collectAsStateWithLifecycle()
    val challengeProviders by viewModel.challengeProviders.collectAsStateWithLifecycle()
    val catalogState by viewModel.catalogState.collectAsStateWithLifecycle()
    val hostedMediaState by viewModel.hostedMediaState.collectAsStateWithLifecycle()
    val customSourcesState by viewModel.customSourcesState.collectAsStateWithLifecycle()
    val enabledPresetIds by viewModel.enabledPresetIds.collectAsStateWithLifecycle()
    val disabledCustomSourceIds by viewModel.disabledCustomSourceIds.collectAsStateWithLifecycle()

    val hostedMediaList = (hostedMediaState as? UiState.Success)?.data.orEmpty()
    val catalogSections = (catalogState as? UiState.Success)?.data.orEmpty()
    val allCatalogItems = remember(catalogSections, hostedMediaList) {
        val total = hostedMediaList.size + catalogSections.sumOf { it.items.size }
        ArrayList<com.streamnext.app.data.model.CatalogMediaItem>(total).apply {
            hostedMediaList.forEach { add(it.toCatalogMediaItem()) }
            catalogSections.forEach { addAll(it.items) }
        }
    }
    val allManageableSources = remember(customSourcesState, enabledPresetIds, disabledCustomSourceIds) {
        val customList = (customSourcesState as? UiState.Success)?.data.orEmpty().map { src ->
            ManageableWebSource(
                id = src.id,
                name = src.name,
                url = src.url,
                category = src.category,
                accentHex = src.accentHex,
                isCustom = true,
                isEnabled = src.id !in disabledCustomSourceIds
            )
        }
        val presetList = PresetSources.presetProviders.map { preset ->
            ManageableWebSource(
                id = preset.id,
                name = preset.name,
                url = preset.url,
                category = preset.category,
                accentHex = preset.accentHex,
                isCustom = false,
                isEnabled = preset.id in enabledPresetIds
            )
        }
        customList + presetList
    }

    SearchScreen(
        searchQuery = webSearchQuery,
        isGlobalSearch = isGlobalSearch,
        selectedSourceId = selectedSearchSourceId,
        activeSources = activeDescriptors,
        loadedCatalogItems = allCatalogItems,
        searchState = webSearchState,
        verificationByUrl = verificationByUrl,
        onQuerySubmit = { query -> viewModel.searchWeb(query) },
        onEmptyQuerySubmit = { viewModel.showEmptySearchWarning() },
        onClearSearch = { viewModel.clearWebSearch() },
        onToggleGlobalSearch = { enabled -> viewModel.setGlobalSearchEnabled(enabled) },
        onSelectSourceId = { id ->
            if (id != null) {
                viewModel.selectAndExtractProvider(id)
            } else {
                viewModel.selectSearchSource(null)
            }
        },
        onLoadMore = { viewModel.loadMoreSearchResults() },
        onRetrySingleSearch = { viewModel.searchWeb(webSearchQuery) },
        onRetryGlobalProvider = { id -> viewModel.retryProviderGlobalSearch(id) },
        onClearCacheAndRetry = { viewModel.clearCacheAndRetrySearch() },
        onOpenMediaDetail = { item -> viewModel.openMediaDetail(item) },
        onPlayMediaDirectly = { item -> viewModel.playMediaDirectly(item) },
        onSeeAllSources = onSeeAllSources,
        onOpenInternalBrowser = onOpenInternalBrowser,
        challengeProviders = challengeProviders,
        onVerifySite = { req -> viewModel.openSiteVerification(req) },
        isExtractingProvider = isExtractingSelectedProvider,
        onOpenProviderCatalog = onOpenProviderCatalog,
        allManageableSources = allManageableSources,
        onToggleSourceEnabled = { id, isCustom -> viewModel.toggleWebSourceEnabled(id, isCustom) },
        onStopSearchEarly = { viewModel.stopGlobalSearchEarly() },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun SourcesTabScope(
    viewModel: CineHubViewModel,
    inspectedSourceFilter: Pair<String, String>?,
    onClearInspectedSourceFilter: () -> Unit,
    onInspectSourceCatalog: (String, String) -> Unit,
    onAddSourceClick: () -> Unit,
    onEditSourceClick: (StreamingSource) -> Unit,
    onOpenInternalBrowser: () -> Unit,
    openPersonalServerInSources: Boolean,
    onPersonalServerTabSeen: () -> Unit,
    onAddHostedClick: () -> Unit,
    onConfigureVidHideKey: () -> Unit,
    onEditHosted: (HostedMediaItem) -> Unit,
    onManageHostedEpisodes: (HostedMediaItem) -> Unit
) {
    val customSourcesState by viewModel.customSourcesState.collectAsStateWithLifecycle()
    val enabledPresetIds by viewModel.enabledPresetIds.collectAsStateWithLifecycle()
    val disabledCustomSourceIds by viewModel.disabledCustomSourceIds.collectAsStateWithLifecycle()
    val sourceHealthState by viewModel.sourceHealthState.collectAsStateWithLifecycle()
    val streamPrefetchState by viewModel.streamPrefetchState.collectAsStateWithLifecycle()
    val externalAddons by viewModel.externalAddonsState.collectAsStateWithLifecycle()
    val addonInstallState by viewModel.addonInstallState.collectAsStateWithLifecycle()
    val hostedMediaState by viewModel.hostedMediaState.collectAsStateWithLifecycle()
    val vidHideApiKeyConfigured by viewModel.vidHideApiKeyConfigured.collectAsStateWithLifecycle()

    SourcesScreen(
        customSourcesState = customSourcesState,
        enabledPresetIds = enabledPresetIds,
        onTogglePresetProvider = { id ->
            if (inspectedSourceFilter?.first == id) {
                onClearInspectedSourceFilter()
            }
            viewModel.togglePresetProvider(id)
        },
        onInspectSourceCatalog = onInspectSourceCatalog,
        onAddSourceClick = onAddSourceClick,
        onEditSourceClick = onEditSourceClick,
        onToggleFavorite = { src -> viewModel.toggleSourceFavorite(src) },
        onDeleteSource = { id ->
            if (inspectedSourceFilter?.first == id) {
                onClearInspectedSourceFilter()
            }
            viewModel.deleteCustomSource(id)
        },
        onOpenInternalBrowser = onOpenInternalBrowser,
        onEnableAllPresets = { viewModel.enableAllPresetProviders() },
        disabledCustomSourceIds = disabledCustomSourceIds,
        onToggleCustomSourceEnabled = { id ->
            if (inspectedSourceFilter?.first == id) {
                onClearInspectedSourceFilter()
            }
            viewModel.toggleCustomSourceEnabled(id)
        },
        onDisableAllPresets = {
            if (inspectedSourceFilter != null && PresetSources.presetProviders.any { it.id == inspectedSourceFilter.first }) {
                onClearInspectedSourceFilter()
            }
            viewModel.disableAllPresetProviders()
        },
        onEnableAllCustomSources = { viewModel.enableAllCustomSources() },
        sourceHealthState = sourceHealthState,
        onScanAndRepairSources = { viewModel.scanAndRepairAllSources(force = true) },
        onRepairPlaybackCaches = { viewModel.clearPlaybackCaches() },
        onToggleHideDeadSources = { hide -> viewModel.setHideDeadSources(hide) },
        onToggleAutoScanOnStartup = { enabled -> viewModel.setAutoScanOnStartup(enabled) },
        streamPrefetchEnabled = streamPrefetchState.enabled,
        onToggleStreamPrefetch = { enabled -> viewModel.setStreamMetadataPrefetchEnabled(enabled) },
        externalAddons = externalAddons,
        addonInstallState = addonInstallState,
        onInstallExternalAddon = { url -> viewModel.installExternalAddon(url) },
        onToggleExternalAddon = { id, enabled -> viewModel.toggleExternalAddon(id, enabled) },
        onRemoveExternalAddon = { id -> viewModel.removeExternalAddon(id) },
        onClearAddonInstallState = { viewModel.clearAddonInstallState() },
        hostedMediaState = hostedMediaState,
        vidHideApiKeyConfigured = vidHideApiKeyConfigured,
        initialShowPersonalServer = openPersonalServerInSources,
        onPersonalServerTabSeen = onPersonalServerTabSeen,
        onAddHostedClick = onAddHostedClick,
        onConfigureVidHideKey = onConfigureVidHideKey,
        onPlayHosted = { hosted -> viewModel.playHostedMedia(hosted) },
        onOpenHostedDetail = { hosted -> viewModel.openMediaDetail(hosted.toCatalogMediaItem()) },
        onEditHosted = onEditHosted,
        onManageHostedEpisodes = onManageHostedEpisodes,
        onTogglePinHosted = { hosted -> viewModel.toggleHostedPinned(hosted) },
        onDeleteHosted = { mediaId -> viewModel.deleteHostedMedia(mediaId) },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun DownloadsTabScope(viewModel: CineHubViewModel) {
    val offlineDownloads by viewModel.offlineDownloadsState.collectAsStateWithLifecycle()
    val wifiOnlyDownloads by viewModel.wifiOnlyDownloads.collectAsStateWithLifecycle()
    DownloadsScreen(
        downloads = offlineDownloads,
        wifiOnlyEnabled = wifiOnlyDownloads,
        cacheSizeBytes = remember(offlineDownloads) { viewModel.getOfflineCacheSizeBytes() },
        onToggleWifiOnly = { enabled -> viewModel.setWifiOnlyDownloads(enabled) },
        onPlayOffline = { entity -> viewModel.playOfflineDownload(entity) },
        onPauseDownload = { id -> viewModel.pauseOfflineDownload(id) },
        onResumeDownload = { id -> viewModel.resumeOfflineDownload(id) },
        onRetryDownload = { id -> viewModel.retryOfflineDownload(id) },
        onDeleteDownload = { id -> viewModel.deleteOfflineDownload(id) },
        onClearFailed = { viewModel.clearFailedOfflineDownloads() },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun LibraryTabScope(
    viewModel: CineHubViewModel,
    selectedTab: LibrarySubTab,
    onSelectTab: (LibrarySubTab) -> Unit,
    isGoogleAccount: Boolean,
    onAddBookmarkClick: () -> Unit,
    onEditBookmarkClick: (ContentBookmark) -> Unit,
    onSwitchToGoogleSignIn: () -> Unit
) {
    val bookmarksState by viewModel.bookmarksState.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()
    LibraryScreen(
        selectedTab = selectedTab,
        onSelectTab = onSelectTab,
        bookmarksState = bookmarksState,
        historyState = historyState,
        isGoogleAccount = isGoogleAccount,
        onOpenBookmark = { bm -> viewModel.openMediaDetailFromBookmark(bm) },
        onAddBookmarkClick = onAddBookmarkClick,
        onEditBookmarkClick = onEditBookmarkClick,
        onToggleFavorite = { bm -> viewModel.toggleBookmarkFavorite(bm) },
        onToggleWatched = { bm -> viewModel.toggleBookmarkWatched(bm) },
        onDeleteBookmark = { id -> viewModel.deleteBookmark(id) },
        onOpenHistoryItem = { entry -> viewModel.openHistoryItem(entry) },
        onDeleteHistoryItem = { id -> viewModel.deleteHistoryItem(id) },
        onClearHistory = { viewModel.clearHistory() },
        onSwitchToGoogleSignIn = onSwitchToGoogleSignIn,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun DetailOverlayScope(
    viewModel: CineHubViewModel,
    detailState: UiState<com.streamnext.app.data.model.ExtractedMediaDetail>,
    hasMiniPlayer: Boolean,
    requestNotificationsIfNeeded: () -> Unit,
    onOpenInteractiveEpisodes: (com.streamnext.app.data.model.ExtractedMediaDetail) -> Unit,
    onOpenInBrowser: (String, String) -> Unit
) {
    val isResolvingEpisode by viewModel.isResolvingEpisode.collectAsStateWithLifecycle()
    val offlineDownloads by viewModel.offlineDownloadsState.collectAsStateWithLifecycle()
    val isPreparingDownload by viewModel.isPreparingDownload.collectAsStateWithLifecycle()
    val isSearchingAlternateEpisodes by viewModel.isSearchingAlternateEpisodes.collectAsStateWithLifecycle()
    val isTestingDetailServers by viewModel.isTestingDetailServers.collectAsStateWithLifecycle()
    val detailServerDiagnostics by viewModel.detailServerDiagnostics.collectAsStateWithLifecycle()
    val isLoadingOfficialGuide by viewModel.isLoadingOfficialGuide.collectAsStateWithLifecycle()
    val detailChallengeRequest by viewModel.detailChallengeRequest.collectAsStateWithLifecycle()
    val playbackAiState by viewModel.playbackAiState.collectAsStateWithLifecycle()

    MediaDetailScreen(
        detailState = detailState,
        isResolvingEpisode = isResolvingEpisode,
        onClose = { viewModel.closeMediaDetail() },
        onPlayStream = { detail, streamIdx -> viewModel.playFromDetail(detail, streamIdx) },
        onPlayEpisode = { detail, episode -> viewModel.playEpisode(detail, episode) },
        onBookmarkMedia = { item -> viewModel.quickBookmarkMedia(item) },
        onSaveToPersonalServer = { detail -> viewModel.saveExtractedDetailToPersonalServer(detail) },
        offlineDownloads = offlineDownloads,
        isPreparingDownload = isPreparingDownload,
        isSearchingAlternateEpisodes = isSearchingAlternateEpisodes,
        isTestingServers = isTestingDetailServers,
        serverDiagnostics = detailServerDiagnostics,
        onTestServers = { detail -> viewModel.testDetailServers(detail) },
        isLoadingOfficialGuide = isLoadingOfficialGuide,
        onLoadOfficialGuide = { detail -> viewModel.loadOfficialEpisodeGuide(detail) },
        onOpenInteractiveEpisodes = onOpenInteractiveEpisodes,
        onDownloadMedia = { detail, ep ->
            requestNotificationsIfNeeded()
            viewModel.prepareDownload(detail, ep)
        },
        onDownloadSeason = { detail, season ->
            requestNotificationsIfNeeded()
            viewModel.downloadSeasonBatch(detail, season)
        },
        onPlayOfflineDownload = { entity -> viewModel.playOfflineDownload(entity) },
        onSearchAlternateEpisodes = { detail -> viewModel.searchEpisodesInAlternateSources(detail) },
        challengeRequest = detailChallengeRequest,
        onVerifySite = { req -> viewModel.openSiteVerification(req) },
        onRetryDetail = { viewModel.retryCurrentMediaDetail() },
        onOpenInBrowser = onOpenInBrowser,
        aiRecoveryState = playbackAiState,
        onTriggerAiRecovery = { errMsg -> viewModel.diagnoseCurrentDetailWithAi(errMsg) },
        modifier = Modifier.padding(bottom = if (hasMiniPlayer) 80.dp else 0.dp)
    )
}

@Composable
private fun PlayerOverlayScope(
    viewModel: CineHubViewModel,
    session: com.streamnext.app.ui.viewmodel.ActivePlaybackSession,
    isPlayerMinimized: Boolean,
    onBookmarkClick: () -> Unit,
    onOpenInInternalWebPlayer: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isResolvingEpisode by viewModel.isResolvingEpisode.collectAsStateWithLifecycle()
    val isRefreshingStreams by viewModel.isRefreshingStreams.collectAsStateWithLifecycle()
    val playbackAiState by viewModel.playbackAiState.collectAsStateWithLifecycle()
    NativePlayerScreen(
        session = session,
        onClose = { viewModel.closePlayback() },
        onNextEpisode = { viewModel.playNextEpisodeInSession() },
        onSelectEpisode = { ep, idx -> viewModel.playSpecificEpisodeInSession(ep, idx) },
        isResolvingNextEpisode = isResolvingEpisode,
        onRefreshStreams = { viewModel.refreshActivePlaybackStreams() },
        isRefreshingStreams = isRefreshingStreams,
        aiRecoveryState = playbackAiState,
        onTriggerAiRecovery = { failedUrl, errorReason, httpCode ->
            viewModel.triggerAiPlaybackRecovery(failedUrl, errorReason, httpCode)
        },
        isMinimized = isPlayerMinimized,
        onMinimize = { viewModel.minimizePlayback() },
        onExpand = { viewModel.expandPlayback() },
        onPlaybackProgress = { pos, dur -> viewModel.updateActivePlaybackProgress(pos, dur) },
        onSaveToPersonalServer = { title, detailUrl, streamUrl, posterUrl, mediaType ->
            viewModel.saveQuickLinkToPersonalServer(
                title = title,
                pageUrl = detailUrl,
                streamUrl = streamUrl,
                posterUrl = posterUrl,
                mediaType = mediaType
            )
        },
        onBookmarkClick = onBookmarkClick,
        onOpenInInternalWebPlayer = onOpenInInternalWebPlayer,
        modifier = modifier
    )
}

@Composable
private fun PendingVerificationAndDownloadDialogsScope(
    viewModel: CineHubViewModel,
    requestNotificationsIfNeeded: () -> Unit
) {
    val pendingVerification by viewModel.pendingVerification.collectAsStateWithLifecycle()
    val pendingDownloadSelection by viewModel.pendingDownloadSelection.collectAsStateWithLifecycle()
    val wifiOnlyDownloads by viewModel.wifiOnlyDownloads.collectAsStateWithLifecycle()

    pendingVerification?.let { verifyReq ->
        SiteVerificationDialog(
            request = verifyReq,
            onVerified = { verifiedUrl ->
                viewModel.onSiteVerificationCompleted(verifiedUrl)
            },
            onDismiss = {
                viewModel.dismissSiteVerification()
            }
        )
    }

    pendingDownloadSelection?.let { pending ->
        DownloadQualitySheet(
            detail = pending.detail,
            episode = pending.episode,
            options = pending.options,
            initialWifiOnly = wifiOnlyDownloads,
            onDismiss = { viewModel.dismissPendingDownloadSelection() },
            onStartDownload = { selectedOption, wifiOnly ->
                requestNotificationsIfNeeded()
                viewModel.confirmAndStartDownload(
                    detail = pending.detail,
                    episode = pending.episode,
                    selectedOption = selectedOption,
                    wifiOnly = wifiOnly
                )
            }
        )
    }
}

@Composable
private fun DestinationNavIcon(
    destination: AppDestination,
    selected: Boolean,
    activeDownloadCount: Int
) {
    val iconVector = destinationIcon(destination, selected)
    if (destination == AppDestination.DOWNLOADS && activeDownloadCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                ) {
                    Text(activeDownloadCount.coerceAtMost(99).toString())
                }
            }
        ) {
            Icon(imageVector = iconVector, contentDescription = destination.label)
        }
    } else {
        Icon(imageVector = iconVector, contentDescription = destination.label)
    }
}

private fun destinationIcon(destination: AppDestination, selected: Boolean) = when (destination) {
    AppDestination.HOME -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
    AppDestination.SEARCH -> if (selected) Icons.Rounded.Search else Icons.Outlined.Search
    AppDestination.SOURCES -> if (selected) Icons.Rounded.Language else Icons.Outlined.Language
    AppDestination.DOWNLOADS -> if (selected) Icons.Rounded.Download else Icons.Outlined.Download
    AppDestination.LIBRARY -> if (selected) Icons.Rounded.Bookmarks else Icons.Outlined.Bookmarks
}
