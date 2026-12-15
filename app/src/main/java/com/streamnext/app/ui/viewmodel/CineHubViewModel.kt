@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.streamnext.app.ui.viewmodel

import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamnext.app.core.SourceHealthScanner
import com.streamnext.app.core.SourceHealthState
import com.streamnext.app.core.SourceHealthStatus
import com.streamnext.app.core.StreamMetadataPrefetchManager
import com.streamnext.app.core.StreamMetadataPrefetchState
import com.streamnext.app.data.PresetSources
import com.streamnext.app.features.AutoSubtitleStore
import com.streamnext.app.features.EpisodeUpdateDetector
import com.streamnext.app.features.NewEpisodeNotifier
import com.streamnext.app.features.PlaybackTelemetry
import com.streamnext.app.features.ProfileManager
import com.streamnext.app.features.StreamNextPreferences
import com.streamnext.app.features.SubtitleAutoDownloader
import com.streamnext.app.data.addons.AddonInstallState
import com.streamnext.app.data.addons.ExternalAddonClient
import com.streamnext.app.data.addons.ExternalAddonConfig
import com.streamnext.app.data.addons.ExternalAddonManager
import com.streamnext.app.data.ai.FirebasePlaybackAiRecoveryAssistant
import com.streamnext.app.data.ai.PlaybackAiAction
import com.streamnext.app.data.ai.PlaybackAiDiagnosisClient
import com.streamnext.app.data.ai.PlaybackAiTimeoutException
import com.streamnext.app.data.ai.PlaybackAiUiState
import com.streamnext.app.data.ai.PlaybackFailureContext
import com.streamnext.app.data.cache.CatalogSnapshotCache
import com.streamnext.app.data.extractor.CloudDirectExtractionEngine
import com.streamnext.app.data.extractor.ExtractionSourceDescriptor
import com.streamnext.app.data.extractor.HttpStatusException
import com.streamnext.app.data.extractor.LocalStreamProxyServer
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.SeriesMetadataGuideResolver
import com.streamnext.app.data.extractor.SiteChallengeException
import com.streamnext.app.data.extractor.UniversalCatalogResolver
import com.streamnext.app.data.extractor.UniversalImdbStreamProvider
import com.streamnext.app.data.extractor.VidHideHostingService
import com.streamnext.app.data.extractor.VidHidePreferences
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.CatalogSortOption
import com.streamnext.app.data.model.CatalogTypeFilter
import com.streamnext.app.data.model.CompletenessStatus
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.HostedEpisode
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.MediaVerificationInfo
import com.streamnext.app.data.model.PERSONAL_SERVER_ACCENT_HEX
import com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_ID
import com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_NAME
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import com.streamnext.app.data.model.SiteVerificationRequest
import com.streamnext.app.data.model.SiteVerificationRetryAction
import com.streamnext.app.data.model.SourceCatalogSection
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.model.VidHideUploadResult
import com.streamnext.app.data.model.WatchHistoryItem
import com.streamnext.app.data.model.WebSearchState
import com.streamnext.app.data.repository.CineHubRepository
import com.streamnext.app.player.ServerLiveDiagnostics
import com.streamnext.app.player.StreamDiagnosticResult
import com.streamnext.app.player.VideoEnhancementPreferences
import com.streamnext.app.player.VideoResolutionPreference
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class PendingDownloadSelection(
    val detail: ExtractedMediaDetail,
    val episode: ExtractedEpisode?,
    val options: List<com.streamnext.app.data.model.DownloadQualityOption>
)

data class ActivePlaybackSession(
    val title: String,
    val subtitle: String,
    val streams: List<ExtractedStream>,
    val initialStreamIndex: Int = 0,
    val detailUrl: String,
    val posterUrl: String,
    val sourceName: String,
    val mediaType: MediaType = MediaType.MOVIE,
    val bookmarkId: String? = null,
    val episodes: List<ExtractedEpisode> = emptyList(),
    val currentEpisodeIndex: Int = -1,
    val useDesktopMode: Boolean = true,
    val suggestedResolutionPreference: VideoResolutionPreference? = null,
    val initialPositionMs: Long = 0L,
    val hasAttemptedRefresh: Boolean = false,
    val isOfflinePlayback: Boolean = false,
    val offlineDownloadId: String? = null,
    val year: String = "",
    val stayStrictlyNative: Boolean = false,
    val isSearchingCrossSiteStreams: Boolean = false,
    val crossSiteDiscoveryNote: String = ""
) {
    val hasNextEpisode: Boolean
        get() = currentEpisodeIndex >= 0 && currentEpisodeIndex + 1 < episodes.size

    val nextEpisode: ExtractedEpisode?
        get() = episodes.getOrNull(currentEpisodeIndex + 1)
}

class CineHubViewModel(
    private val repository: CineHubRepository,
    private val currentUserId: String,
    private val extractor: WebCatalogExtractor = WebCatalogExtractor(),
    private val preferences: SharedPreferences? = null,
    private val appContext: android.content.Context? = null,
    private val vidHideService: VidHideHostingService = VidHideHostingService(),
    offlineDownloadRepository: com.streamnext.app.data.room.LocalOfflineDownloadRepository? = null,
    private val playbackAiClient: PlaybackAiDiagnosisClient = FirebasePlaybackAiRecoveryAssistant()
) : ViewModel() {

    private val downloadRepository: com.streamnext.app.data.room.LocalOfflineDownloadRepository? =
        offlineDownloadRepository ?: appContext?.let { ctx ->
            runCatching {
                com.streamnext.app.data.room.LocalOfflineDownloadRepository(
                    com.streamnext.app.data.room.CineHubDatabase.getDatabase(ctx).offlineDownloadDao()
                )
            }.getOrNull()
        }

    private val downloadCoordinator: com.streamnext.app.data.downloads.OfflineDownloadCoordinator? =
        if (appContext != null && downloadRepository != null) {
            com.streamnext.app.data.downloads.OfflineDownloadCoordinator(
                context = appContext,
                repository = downloadRepository,
                extractor = extractor,
                vidHideService = vidHideService
            )
        } else {
            null
        }

    val hostedMediaState: StateFlow<UiState<List<HostedMediaItem>>> =
        repository.observeHostedMedia(currentUserId)
            .map<List<HostedMediaItem>, UiState<List<HostedMediaItem>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing hosted media", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "No se pudo cargar Mi Servidor."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    private val _isUploadingToVidHide = MutableStateFlow(false)
    val isUploadingToVidHide: StateFlow<Boolean> = _isUploadingToVidHide.asStateFlow()

    private val _vidHideApiKeyConfigured = MutableStateFlow(VidHidePreferences.hasApiKey(appContext))
    val vidHideApiKeyConfigured: StateFlow<Boolean> = _vidHideApiKeyConfigured.asStateFlow()

    val customSourcesState: StateFlow<UiState<List<StreamingSource>>> =
        repository.observeSources(currentUserId)
            .map<List<StreamingSource>, UiState<List<StreamingSource>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing custom sources", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "No se pudieron cargar tus sitios web."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    // Perfiles locales (función 4): el perfil activo decide el modo niños y
    // el espacio de "continuar viendo". Declarado antes de los flujos de
    // historial/marcadores para que reaccionen al cambiar de perfil.
    private val _activeProfileId = MutableStateFlow(
        appContext?.let { ProfileManager.get(it).activeProfileId() }
    )
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    val bookmarksState: StateFlow<UiState<List<ContentBookmark>>> =
        _activeProfileId.flatMapLatest { profileId ->
            repository.observeBookmarks(effectiveProfileUserId(profileId))
        }
            .map<List<ContentBookmark>, UiState<List<ContentBookmark>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing bookmarks", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "No se pudieron cargar tus marcadores."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val historyState: StateFlow<UiState<List<WatchHistoryItem>>> =
        _activeProfileId.flatMapLatest { profileId ->
            repository.observeHistory(effectiveProfileUserId(profileId))
        }
            .map<List<WatchHistoryItem>, UiState<List<WatchHistoryItem>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing watch history", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "No se pudo cargar tu historial."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    private val _enabledPresetIds = MutableStateFlow(loadInitialEnabledPresets())
    val enabledPresetIds: StateFlow<Set<String>> = _enabledPresetIds.asStateFlow()

    private val _disabledCustomSourceIds = MutableStateFlow(loadInitialDisabledCustomSourceIds())
    val disabledCustomSourceIds: StateFlow<Set<String>> = _disabledCustomSourceIds.asStateFlow()

    private val _catalogState = MutableStateFlow<UiState<List<SourceCatalogSection>>>(UiState.Loading)
    val catalogState: StateFlow<UiState<List<SourceCatalogSection>>> = _catalogState.asStateFlow()

    private val _isRefreshingCatalog = MutableStateFlow(false)
    val isRefreshingCatalog: StateFlow<Boolean> = _isRefreshingCatalog.asStateFlow()

    private val _typeFilter = MutableStateFlow(CatalogTypeFilter.ALL)
    val typeFilter: StateFlow<CatalogTypeFilter> = _typeFilter.asStateFlow()

    private val _sortOption = MutableStateFlow(CatalogSortOption.RELEVANCE)
    val sortOption: StateFlow<CatalogSortOption> = _sortOption.asStateFlow()

    private val _selectedDetailState = MutableStateFlow<UiState<ExtractedMediaDetail>?>(null)
    val selectedDetailState: StateFlow<UiState<ExtractedMediaDetail>?> = _selectedDetailState.asStateFlow()

    private val _activePlayback = MutableStateFlow<ActivePlaybackSession?>(null)
    val activePlayback: StateFlow<ActivePlaybackSession?> = _activePlayback.asStateFlow()

    private val _isPlayerMinimized = MutableStateFlow(false)
    val isPlayerMinimized: StateFlow<Boolean> = _isPlayerMinimized.asStateFlow()

    private val _isResolvingEpisode = MutableStateFlow(false)
    val isResolvingEpisode: StateFlow<Boolean> = _isResolvingEpisode.asStateFlow()

    private val _isResolvingDirectPlay = MutableStateFlow(false)
    val isResolvingDirectPlay: StateFlow<Boolean> = _isResolvingDirectPlay.asStateFlow()

    private val _isRefreshingStreams = MutableStateFlow(false)
    val isRefreshingStreams: StateFlow<Boolean> = _isRefreshingStreams.asStateFlow()

    private val _playbackAiState = MutableStateFlow<PlaybackAiUiState>(PlaybackAiUiState.Idle)
    val playbackAiState: StateFlow<PlaybackAiUiState> = _playbackAiState.asStateFlow()

    private var aiRecoveryJob: Job? = null

    private val _catalogSearchQuery = MutableStateFlow("")
    val catalogSearchQuery: StateFlow<String> = _catalogSearchQuery.asStateFlow()

    private val externalAddonClient = ExternalAddonClient(extractor.webFetcher)
    private val seriesGuideResolver = SeriesMetadataGuideResolver(extractor.webFetcher)
    private val universalCatalogResolver = UniversalCatalogResolver(extractor.webFetcher)

    val sourceHealthState: StateFlow<SourceHealthState> = SourceHealthScanner.stateFlow
    val externalAddonsState: StateFlow<List<ExternalAddonConfig>> = ExternalAddonManager.addonsFlow

    private val _addonInstallState = MutableStateFlow<AddonInstallState>(AddonInstallState.Idle)
    val addonInstallState: StateFlow<AddonInstallState> = _addonInstallState.asStateFlow()

    private val _isTestingDetailServers = MutableStateFlow(false)
    val isTestingDetailServers: StateFlow<Boolean> = _isTestingDetailServers.asStateFlow()

    private val _detailServerDiagnostics = MutableStateFlow<Map<String, StreamDiagnosticResult>>(emptyMap())
    val detailServerDiagnostics: StateFlow<Map<String, StreamDiagnosticResult>> = _detailServerDiagnostics.asStateFlow()

    private val _isLoadingOfficialGuide = MutableStateFlow(false)
    val isLoadingOfficialGuide: StateFlow<Boolean> = _isLoadingOfficialGuide.asStateFlow()

    val activeProfile: StateFlow<ProfileManager.Profile?> =
        _activeProfileId.map { id ->
            val manager = appContext?.let { ProfileManager.get(it) } ?: return@map null
            manager.listProfiles().firstOrNull { it.id == id }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isKidsMode: StateFlow<Boolean> = _activeProfileId
        .map { id ->
            val manager = appContext?.let { ProfileManager.get(it) } ?: return@map false
            manager.listProfiles().firstOrNull { it.id == id }?.kids == true
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun listProfiles(): List<ProfileManager.Profile> =
        appContext?.let { ProfileManager.get(it).listProfiles() } ?: emptyList()

    fun createProfile(name: String, pin: String?, kids: Boolean) {
        val manager = appContext?.let { ProfileManager.get(it) } ?: return
        val profile = manager.createProfile(name = name, pin = pin, kids = kids)
        selectProfile(profile.id)
    }

    fun deleteProfile(id: String) {
        val manager = appContext?.let { ProfileManager.get(it) } ?: return
        manager.deleteProfile(id)
        _activeProfileId.value = manager.activeProfileId()
    }

    fun selectProfile(id: String?) {
        val manager = appContext?.let { ProfileManager.get(it) } ?: return
        if (id != null && manager.listProfiles().none { it.id == id }) return
        manager.setActiveProfile(id)
        _activeProfileId.value = manager.activeProfileId()
    }

    fun verifyProfilePin(id: String, pin: String): Boolean {
        val manager = appContext?.let { ProfileManager.get(it) } ?: return false
        val profile = manager.listProfiles().firstOrNull { it.id == id } ?: return false
        return manager.verifyPin(profile, pin)
    }

    /**
     * userId efectivo para LEER historial/marcadores: con perfil activo manda
     * el perfil, solo para usuarios locales (guest/local_*), que es donde el
     * DAO filtra por userId. Con cuenta en la nube se sigue leyendo Firestore
     * por uid (las reglas exigen propietario = uid), igual que hasta ahora.
     */
    private fun effectiveProfileUserId(profileId: String?): String =
        if (currentUserId == "guest_user" || currentUserId.startsWith("local_")) {
            profileId ?: currentUserId
        } else {
            currentUserId
        }

    /**
     * userId real de historial: el mismo bucket que usan las LECTURAS
     * ([effectiveProfileUserId]). Antes usaba ProfileManager sin condición:
     * con cuenta en la nube + perfil escribía en el bucket local del perfil
     * pero leía de Firestore (desajuste). Ahora perfil solo manda en local.
     */
    private val historyUserId: String
        get() = effectiveProfileUserId(_activeProfileId.value)

    /**
     * Modo niños: deja solo lo familiar en cada fuente. Se aplica al emitir el
     * catálogo, así cubre Inicio y Buscar con un único filtro y sin trabajo
     * extra cuando no hay perfil infantil activo.
     */
    private fun List<SourceCatalogSection>.applyKidsFilter(): List<SourceCatalogSection> {
        if (!isKidsMode.value) return this
        return map { section ->
            section.copy(
                items = ProfileManager.filterKidsSafe(section.items) { item ->
                    item.category.ifBlank { item.title }
                }
            )
        }.filter { it.items.isNotEmpty() }
    }

    val activeDescriptors: StateFlow<List<ExtractionSourceDescriptor>> =
        combine(
            customSourcesState,
            enabledPresetIds,
            disabledCustomSourceIds,
            SourceHealthScanner.stateFlow,
            ExternalAddonManager.addonsFlow
        ) { customState, presetIds, disabledCustomIds, healthState, addons ->
            val custom = (customState as? UiState.Success)?.data.orEmpty()
                .filter { it.id !in disabledCustomIds }
                .map { ExtractionSourceDescriptor.fromCustom(it) }
            val enabledAddons = addons
                .filter { it.enabled }
                .map { addon ->
                    ExtractionSourceDescriptor(
                        id = addon.descriptorSourceId,
                        name = addon.name,
                        url = addon.manifestUrl,
                        category = addon.type.badge,
                        accentHex = addon.accentHex,
                        isCustom = true,
                        useDesktopMode = true
                    )
                }
            val enabledPresets = PresetSources.presetProviders
                .filter { it.id in presetIds }
            val filteredPresets = if (healthState.hideDeadSources) {
                val alive = enabledPresets.filterNot { preset ->
                    healthState.records[preset.id]?.status == SourceHealthStatus.DEAD
                }
                alive.ifEmpty { enabledPresets }
            } else {
                enabledPresets
            }
            val presets = filteredPresets
                .sortedWith(
                    compareBy<com.streamnext.app.data.model.PresetStreamingProvider> {
                        SourceHealthScanner.priorityRank(it.id)
                    }.thenBy { SourceHealthScanner.latencyFor(it.id) }
                )
                .map { preset ->
                    val resolvedUrl = SourceHealthScanner.resolveEffectiveUrl(preset.id, preset.url)
                    ExtractionSourceDescriptor.fromPreset(preset.copy(url = resolvedUrl))
                }
            enabledAddons + custom + presets
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = PresetSources.presetProviders
                .filter { it.id in _enabledPresetIds.value }
                .map { ExtractionSourceDescriptor.fromPreset(it) }
        )

    private val _webSearchQuery = MutableStateFlow("")
    val webSearchQuery: StateFlow<String> = _webSearchQuery.asStateFlow()

    private val _isGlobalSearch = MutableStateFlow(loadInitialGlobalSearch())
    val isGlobalSearch: StateFlow<Boolean> = _isGlobalSearch.asStateFlow()

    private val _selectedSearchSourceId = MutableStateFlow(loadInitialSelectedProvider())
    val selectedSearchSourceId: StateFlow<String?> = _selectedSearchSourceId.asStateFlow()

    private val _isExtractingSelectedProvider = MutableStateFlow(false)
    val isExtractingSelectedProvider: StateFlow<Boolean> = _isExtractingSelectedProvider.asStateFlow()

    private val _webSearchState = MutableStateFlow<WebSearchState>(WebSearchState.Idle)
    val webSearchState: StateFlow<WebSearchState> = _webSearchState.asStateFlow()

    private val _verificationByUrl = MutableStateFlow<Map<String, MediaVerificationInfo>>(emptyMap())
    val verificationByUrl: StateFlow<Map<String, MediaVerificationInfo>> = _verificationByUrl.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _pendingVerification = MutableStateFlow<SiteVerificationRequest?>(null)
    val pendingVerification: StateFlow<SiteVerificationRequest?> = _pendingVerification.asStateFlow()

    private val _challengeProviders = MutableStateFlow<List<SiteVerificationRequest>>(emptyList())
    val challengeProviders: StateFlow<List<SiteVerificationRequest>> = _challengeProviders.asStateFlow()

    private val _detailChallengeRequest = MutableStateFlow<SiteVerificationRequest?>(null)
    val detailChallengeRequest: StateFlow<SiteVerificationRequest?> = _detailChallengeRequest.asStateFlow()

    val offlineDownloadsState: StateFlow<List<com.streamnext.app.data.room.OfflineDownloadEntity>> =
        downloadRepository?.observeDownloads(currentUserId)
            ?.catch { emit(emptyList()) }
            ?.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList()
            ) ?: MutableStateFlow(emptyList())

    val activeDownloadCount: StateFlow<Int> = offlineDownloadsState
        .map { list ->
            list.count {
                val st = it.statusEnum()
                st == com.streamnext.app.data.model.OfflineDownloadStatus.DOWNLOADING ||
                    st == com.streamnext.app.data.model.OfflineDownloadStatus.QUEUED ||
                    st == com.streamnext.app.data.model.OfflineDownloadStatus.WAITING_WIFI
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = 0
        )

    private val _wifiOnlyDownloads = MutableStateFlow(downloadCoordinator?.isWifiOnlyEnabled() ?: true)
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    private val _isPreparingDownload = MutableStateFlow(false)
    val isPreparingDownload: StateFlow<Boolean> = _isPreparingDownload.asStateFlow()

    private val _pendingDownloadSelection = MutableStateFlow<PendingDownloadSelection?>(null)
    val pendingDownloadSelection: StateFlow<PendingDownloadSelection?> = _pendingDownloadSelection.asStateFlow()

    private val _isSearchingAlternateEpisodes = MutableStateFlow(false)
    val isSearchingAlternateEpisodes: StateFlow<Boolean> = _isSearchingAlternateEpisodes.asStateFlow()

    val streamPrefetchState: StateFlow<StreamMetadataPrefetchState> = StreamMetadataPrefetchManager.stateFlow

    private var lastOpenedDetailItem: CatalogMediaItem? = null

    private var lastExtractedSignature: String? = null
    private var catalogRefreshJob: Job? = null
    private var metadataPrefetchJob: Job? = null
    private var searchJob: Job? = null
    private var currentSearchPage: Int = 1
    private var hasAutoCleared409: Boolean = false
    private val searchGeneration = AtomicLong(0L)
    private val globalResultsMutex = Mutex()
    private val catalogMutex = Mutex()
    private val deviceProfile = appContext?.let {
        com.streamnext.app.core.DevicePerformanceProfile.fromContext(it)
    }
    private val prefetchSemaphore = Semaphore(if (deviceProfile?.isLowEnd == true) 1 else 2)
    private val catalogSemaphore = Semaphore(deviceProfile?.catalogConcurrency ?: 4)
    // ANTES 16-28 permisos: cada fuente prueba 4-6 endpoints en serie dentro
    // de su permiso, así que la concurrencia real era de decenas de sockets +
    // parseos Jsoup simultáneos compitiendo por CPU — la búsqueda se sentía
    // lenta y a veces cerraba la app (memoria). 6 fuentes a la vez sigue
    // siendo búsqueda global rápida, pero con picos de memoria/CPU acotados:
    // los resultados llegan un poco más escalonados y la app no se congela.
    private val searchSemaphore = Semaphore(
        if (deviceProfile?.isLowEnd == true) 4 else 6
    )
    private var activeHistoryDocId: String? = null
    private var lastProgressPersistMs: Long = 0L

    init {
        appContext?.let {
            StreamMetadataPrefetchManager.init(it)
            com.streamnext.app.data.extractor.ResolvedStreamCache.init(it)
        }
        downloadCoordinator?.attachAndSync()
        // Carga del caché de catálogo + precalentamiento de conexiones en segundo plano para arranque instantáneo
        viewModelScope.launch(Dispatchers.IO) {
            val enabledPresetSnapshot = _enabledPresetIds.value
            if (preferences != null) {
                val disabledCustomSnapshot = _disabledCustomSourceIds.value
                val allKnownPresetIds = PresetSources.presetProviders.map { it.id }.toSet()
                val cachedSnapshot = CatalogSnapshotCache.load(preferences, currentUserId)
                    .filter { sec ->
                        if (sec.sourceId in allKnownPresetIds) {
                            sec.sourceId in enabledPresetSnapshot
                        } else {
                            sec.sourceId !in disabledCustomSnapshot
                        }
                    }
                if (cachedSnapshot.isNotEmpty() && _catalogState.value is UiState.Loading) {
                    _catalogState.value = UiState.Success(cachedSnapshot)
                    scheduleFrequentSourceMetadataPrefetch(cachedSnapshot)
                }
            }
            // Precalentamos DNS+TLS de los 6 proveedores principales para que abrir fichas y buscar sea inmediato
            if (deviceProfile?.isLowEnd != true && enabledPresetSnapshot.isNotEmpty()) {
                PresetSources.presetProviders
                    .asSequence()
                    .filter { it.id in enabledPresetSnapshot }
                    .sortedWith(
                        compareBy<com.streamnext.app.data.model.PresetStreamingProvider> { SourceHealthScanner.priorityRank(it.id) }
                            .thenBy { SourceHealthScanner.latencyFor(it.id) }
                    )
                    .take(6)
                    .forEach { preset ->
                        val effectiveUrl = SourceHealthScanner.resolveEffectiveUrl(preset.id, preset.url)
                        extractor.webFetcher.prewarmConnection(effectiveUrl, effectiveUrl)
                    }
            }
        }

        viewModelScope.launch {
            combine(customSourcesState, enabledPresetIds, disabledCustomSourceIds) { customState, presetIds, disabledCustomIds ->
                Triple(customState, presetIds, disabledCustomIds)
            }.collect { (customState, presetIds, disabledCustomIds) ->
                val customList = (customState as? UiState.Success)?.data
                if (customList != null || customState is UiState.Error) {
                    val activeCustom = customList.orEmpty().filter { it.id !in disabledCustomIds }
                    val sig = buildSignature(activeCustom, presetIds, _catalogSearchQuery.value)
                    if (sig != lastExtractedSignature) {
                        lastExtractedSignature = sig
                        refreshCatalog(
                            customSources = activeCustom,
                            presetIds = presetIds,
                            query = _catalogSearchQuery.value
                        )
                    }
                }
            }
        }

        // Auto-reparación silenciosa diferida para que el arranque de Inicio sea instantáneo sin competir por CPU ni red
        viewModelScope.launch(Dispatchers.IO) {
            delay(STARTUP_HEALTH_SCAN_DELAY_MS)
            val enabledProviders = PresetSources.presetProviders.filter { it.id in _enabledPresetIds.value }
            if (SourceHealthScanner.shouldRunStartupScan(enabledProviders.size)) {
                runCatching {
                    val result = SourceHealthScanner.scanAndRepairSources(
                        sources = enabledProviders,
                        fetcher = extractor.webFetcher,
                        force = false
                    )
                    if (result.repairedCount > 0) {
                        _statusBanner.value = "Auto-reparación: ${result.repairedCount} espejos restaurados (${result.onlineCount + result.repairedCount} activos)"
                    }
                }
            }
        }
    }

    fun setAutoScanOnStartup(enabled: Boolean) {
        SourceHealthScanner.setAutoScanOnStartup(enabled)
        _statusBanner.value = if (enabled) {
            "Auto-reparación automática al iniciar activada"
        } else {
            "Auto-reparación al iniciar desactivada"
        }
    }

    private fun loadInitialEnabledPresets(): Set<String> {
        val disabledKey = "${PREF_DISABLED_KEY_PREFIX}_$currentUserId"
        val validIds = PresetSources.presetProviders.map { it.id }.toSet()
        val disabled = preferences?.getStringSet(disabledKey, null).orEmpty()
        return validIds - disabled
    }

    private fun persistEnabledPresets(ids: Set<String>) {
        val disabledKey = "${PREF_DISABLED_KEY_PREFIX}_$currentUserId"
        val validIds = PresetSources.presetProviders.map { it.id }.toSet()
        val disabledIds = validIds - ids
        preferences?.edit()?.putStringSet(disabledKey, disabledIds)?.apply()
    }

    private fun loadInitialDisabledCustomSourceIds(): Set<String> {
        val key = "${PREF_DISABLED_CUSTOM_KEY_PREFIX}_$currentUserId"
        return preferences?.getStringSet(key, null)?.toSet().orEmpty()
    }

    private fun persistDisabledCustomSourceIds(ids: Set<String>) {
        val key = "${PREF_DISABLED_CUSTOM_KEY_PREFIX}_$currentUserId"
        preferences?.edit()?.putStringSet(key, ids)?.apply()
    }

    private fun syncSelectedSearchSourceAfterDisable(
        disabledSourceId: String,
        enabledPresets: Set<String>,
        disabledCustomIds: Set<String>
    ) {
        if (_selectedSearchSourceId.value != disabledSourceId) return
        val enabledCustomFirst = (customSourcesState.value as? UiState.Success)?.data.orEmpty()
            .firstOrNull { it.id !in disabledCustomIds }
            ?.id
        val enabledPresetFirst = PresetSources.presetProviders
            .firstOrNull { it.id in enabledPresets }
            ?.id
        val fallbackId = enabledCustomFirst ?: enabledPresetFirst
        _selectedSearchSourceId.value = fallbackId
        persistSelectedProvider(fallbackId)
    }

    private fun buildSignature(
        customSources: List<StreamingSource>,
        presetIds: Set<String>,
        query: String
    ): String {
        val customPart = customSources.joinToString("|") { "${it.id}:${it.url}:${it.itemSelector}:${it.useDesktopMode}" }
        val presetPart = presetIds.sorted().joinToString(",")
        return "$customPart::$presetPart::$query"
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun setTypeFilter(filter: CatalogTypeFilter) {
        _typeFilter.value = filter
    }

    fun setSortOption(option: CatalogSortOption) {
        _sortOption.value = option
    }

    fun togglePresetProvider(presetId: String) {
        val current = _enabledPresetIds.value
        val turningOn = presetId !in current
        val updated = if (turningOn) current + presetId else current - presetId
        _enabledPresetIds.value = updated
        persistEnabledPresets(updated)
        if (!turningOn) {
            syncSelectedSearchSourceAfterDisable(presetId, updated, _disabledCustomSourceIds.value)
        }
        val siteName = PresetSources.presetProviders.firstOrNull { it.id == presetId }?.name ?: presetId
        _statusBanner.value = if (turningOn) {
            "Sitio \"$siteName\" activado"
        } else {
            "Sitio \"$siteName\" desactivado"
        }
    }

    fun toggleCustomSourceEnabled(sourceId: String) {
        val currentDisabled = _disabledCustomSourceIds.value
        val turningOn = sourceId in currentDisabled
        val updated = if (turningOn) currentDisabled - sourceId else currentDisabled + sourceId
        _disabledCustomSourceIds.value = updated
        persistDisabledCustomSourceIds(updated)
        if (!turningOn) {
            syncSelectedSearchSourceAfterDisable(sourceId, _enabledPresetIds.value, updated)
        }
        val siteName = (customSourcesState.value as? UiState.Success)?.data
            ?.firstOrNull { it.id == sourceId }?.name
            ?: "Sitio personalizado"
        _statusBanner.value = if (turningOn) {
            "Sitio \"$siteName\" activado"
        } else {
            "Sitio \"$siteName\" desactivado"
        }
    }

    fun toggleWebSourceEnabled(sourceId: String, isCustom: Boolean) {
        if (isCustom) {
            toggleCustomSourceEnabled(sourceId)
        } else {
            togglePresetProvider(sourceId)
        }
    }

    fun enableAllPresetProviders() {
        val allIds = PresetSources.presetProviders.map { it.id }.toSet()
        if (_enabledPresetIds.value != allIds) {
            _enabledPresetIds.value = allIds
            persistEnabledPresets(allIds)
        }
        _statusBanner.value = "Todos los sitios predeterminados activados (${allIds.size})"
    }

    fun disableAllPresetProviders() {
        if (_enabledPresetIds.value.isNotEmpty()) {
            val prev = _enabledPresetIds.value
            _enabledPresetIds.value = emptySet()
            persistEnabledPresets(emptySet())
            if (_selectedSearchSourceId.value in prev) {
                syncSelectedSearchSourceAfterDisable(
                    _selectedSearchSourceId.value.orEmpty(),
                    emptySet(),
                    _disabledCustomSourceIds.value
                )
            }
        }
        _statusBanner.value = "Sitios predeterminados desactivados; activa solo los que prefieras"
    }

    fun enableAllCustomSources() {
        if (_disabledCustomSourceIds.value.isNotEmpty()) {
            _disabledCustomSourceIds.value = emptySet()
            persistDisabledCustomSourceIds(emptySet())
        }
        _statusBanner.value = "Todos tus sitios web propios activados"
    }

    fun disableAllCustomSources() {
        val customIds = (customSourcesState.value as? UiState.Success)?.data
            .orEmpty()
            .map { it.id }
            .toSet()
        if (customIds.isNotEmpty()) {
            _disabledCustomSourceIds.value = customIds
            persistDisabledCustomSourceIds(customIds)
            if (_selectedSearchSourceId.value in customIds) {
                syncSelectedSearchSourceAfterDisable(
                    _selectedSearchSourceId.value.orEmpty(),
                    _enabledPresetIds.value,
                    customIds
                )
            }
        }
        _statusBanner.value = "Tus sitios web propios fueron desactivados"
    }

    fun scanAndRepairAllSources(force: Boolean = true) {
        viewModelScope.launch {
            val state = SourceHealthScanner.scanAndRepairSources(
                sources = PresetSources.presetProviders,
                fetcher = extractor.webFetcher,
                force = force
            )
            val summary = buildString {
                append("Escaneo listo: ${state.onlineCount} activas")
                if (state.repairedCount > 0) append(" · ${state.repairedCount} reparadas")
                if (state.deadCount > 0) append(" · ${state.deadCount} caídas")
            }
            _statusBanner.value = summary
            refreshCatalogNow()
        }
    }

    /**
     * Reparación manual de la reproducción (pantalla Fuentes): limpia todo el
     * estado persistente que puede dejar los streams muertos entre versiones
     * (caché de streams resueltos, detalles extraídos y salud/cooldowns de hosts).
     */
    fun clearPlaybackCaches() {
        extractor.clearCache()
        com.streamnext.app.data.extractor.ResolvedStreamCache.clear()
        com.streamnext.app.data.extractor.HostHealthTracker.clear()
        _statusBanner.value = "Reparación lista: cachés de reproducción limpiados y salud de fuentes restablecida"
    }

    fun setHideDeadSources(hide: Boolean) {
        SourceHealthScanner.setHideDeadSources(hide)
        _statusBanner.value = if (hide) {
            "Fuentes caídas ocultadas automáticamente del Inicio y Búsqueda"
        } else {
            "Mostrando todas las fuentes (incluyendo caídas)"
        }
        refreshCatalogNow()
    }

    fun installExternalAddon(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            _addonInstallState.value = AddonInstallState.Error("Introduce una URL de manifest.json, catálogo JSON o lista M3U.")
            return
        }
        viewModelScope.launch {
            _addonInstallState.value = AddonInstallState.Validating
            externalAddonClient.inspectAndCreateAddon(trimmed)
                .onSuccess { addon ->
                    ExternalAddonManager.addOrUpdate(addon)
                    _addonInstallState.value = AddonInstallState.Success("${addon.name} instalado correctamente.")
                    _statusBanner.value = "Addon instalado: ${addon.name}"
                    refreshCatalogNow()
                }
                .onFailure { err ->
                    _addonInstallState.value = AddonInstallState.Error(
                        err.message ?: "No se pudo validar el addon o lista."
                    )
                }
        }
    }

    fun toggleExternalAddon(addonId: String, enabled: Boolean) {
        ExternalAddonManager.setEnabled(addonId, enabled)
        refreshCatalogNow()
    }

    fun removeExternalAddon(addonId: String) {
        ExternalAddonManager.remove(addonId)
        _statusBanner.value = "Addon eliminado"
        refreshCatalogNow()
    }

    fun clearAddonInstallState() {
        _addonInstallState.value = AddonInstallState.Idle
    }

    fun searchCatalog(query: String) {
        _catalogSearchQuery.value = query
        val disabledCustom = _disabledCustomSourceIds.value
        val custom = (customSourcesState.value as? UiState.Success)?.data.orEmpty()
            .filter { it.id !in disabledCustom }
        val presetIds = _enabledPresetIds.value
        lastExtractedSignature = buildSignature(custom, presetIds, query)
        refreshCatalog(customSources = custom, presetIds = presetIds, query = query)
    }

    fun refreshCatalogNow() {
        val disabledCustom = _disabledCustomSourceIds.value
        val custom = (customSourcesState.value as? UiState.Success)?.data.orEmpty()
            .filter { it.id !in disabledCustom }
        refreshCatalog(customSources = custom, presetIds = _enabledPresetIds.value, query = _catalogSearchQuery.value)
    }

    private fun loadInitialGlobalSearch(): Boolean {
        val key = "${PREF_GLOBAL_SEARCH_KEY_PREFIX}_$currentUserId"
        return preferences?.getBoolean(key, true) ?: true
    }

    private fun loadInitialSelectedProvider(): String? {
        val key = "${PREF_CURRENT_PROVIDER_KEY_PREFIX}_$currentUserId"
        val saved = preferences?.getString(key, null)?.takeIf { it.isNotBlank() }
        val enabledIds = loadInitialEnabledPresets()
        val disabledCustomIds = loadInitialDisabledCustomSourceIds()
        val isKnownPreset = saved != null && PresetSources.presetProviders.any { it.id == saved }
        if (saved != null && ((isKnownPreset && saved in enabledIds) || (!isKnownPreset && saved !in disabledCustomIds))) {
            return saved
        }
        return PresetSources.presetProviders.firstOrNull { it.id in enabledIds }?.id
    }

    private fun persistSelectedProvider(sourceId: String?) {
        val key = "${PREF_CURRENT_PROVIDER_KEY_PREFIX}_$currentUserId"
        preferences?.edit()?.putString(key, sourceId ?: "")?.apply()
    }

    fun setGlobalSearchEnabled(enabled: Boolean) {
        _isGlobalSearch.value = enabled
        val key = "${PREF_GLOBAL_SEARCH_KEY_PREFIX}_$currentUserId"
        preferences?.edit()?.putBoolean(key, enabled)?.apply()
        val q = _webSearchQuery.value
        if (q.isNotBlank()) {
            searchWeb(q)
        }
    }

    fun selectSearchSource(sourceId: String?) {
        _selectedSearchSourceId.value = sourceId
        persistSelectedProvider(sourceId)
        if (!sourceId.isNullOrBlank()) {
            recordSourceVisitForPrefetch(sourceId)
            ensureProviderCatalogExtracted(sourceId)
        }
        if (!_isGlobalSearch.value && _webSearchQuery.value.isNotBlank()) {
            searchWeb(_webSearchQuery.value)
        }
    }

    /**
     * Flujo StreamFlix Reborn: al elegir un sitio web se fija como proveedor activo y se extrae
     * inmediatamente su catálogo completo listo para reproducir.
     */
    fun selectAndExtractProvider(sourceId: String, forceExtract: Boolean = false) {
        _selectedSearchSourceId.value = sourceId
        persistSelectedProvider(sourceId)
        recordSourceVisitForPrefetch(sourceId)
        ensureProviderCatalogExtracted(sourceId, forceExtract = forceExtract)
        if (!_isGlobalSearch.value && _webSearchQuery.value.isNotBlank()) {
            searchWeb(_webSearchQuery.value)
        }
    }

    private fun recordSourceVisitForPrefetch(sourceId: String, sourceNameHint: String = "") {
        val cleanId = sourceId.trim()
        if (cleanId.isBlank()) return
        val resolvedName = sourceNameHint.trim().ifBlank {
            activeDescriptors.value.firstOrNull { it.id == cleanId }?.name
                ?: resolveSourceDescriptor(cleanId)?.name
                ?: cleanId
        }
        StreamMetadataPrefetchManager.recordSourceVisit(
            sourceId = cleanId,
            sourceName = resolvedName,
            context = appContext
        )
    }

    private fun ensureProviderCatalogExtracted(sourceId: String, forceExtract: Boolean = false) {
        val desc = activeDescriptors.value.firstOrNull { it.id == sourceId } ?: resolveSourceDescriptor(sourceId) ?: return
        val existingSections = (_catalogState.value as? UiState.Success)?.data.orEmpty()
        val existing = existingSections.firstOrNull { it.sourceId == sourceId }
        if (!forceExtract && existing != null && existing.items.isNotEmpty()) {
            scheduleFrequentSourceMetadataPrefetch(existingSections, preferredSourceId = desc.id)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isExtractingSelectedProvider.value = true
            try {
                val result = withTimeoutOrNull(14_000L) {
                    extractor.extractCatalog(desc, _catalogSearchQuery.value)
                } ?: Result.success(emptyList())
                val updatedSection = SourceCatalogSection(
                    sourceId = desc.id,
                    sourceName = desc.name,
                    sourceUrl = desc.url,
                    category = desc.category,
                    accentHex = desc.accentHex,
                    isCustom = desc.isCustom,
                    items = result.getOrDefault(emptyList()),
                    errorMessage = result.exceptionOrNull()?.localizedMessage
                )
                var snapshotForPrefetch: List<SourceCatalogSection> = emptyList()
                catalogMutex.withLock {
                    val currentList = ((_catalogState.value as? UiState.Success)?.data.orEmpty()).toMutableList()
                    val idx = currentList.indexOfFirst { it.sourceId == desc.id }
                    if (idx >= 0) {
                        currentList[idx] = updatedSection
                    } else {
                        currentList.add(0, updatedSection)
                    }
                    snapshotForPrefetch = currentList.toList()
                    _catalogState.value = UiState.Success(snapshotForPrefetch)
                    if (_catalogSearchQuery.value.isBlank()) {
                        CatalogSnapshotCache.save(preferences, currentUserId, snapshotForPrefetch)
                    }
                }
                if (updatedSection.items.isNotEmpty()) {
                    scheduleFrequentSourceMetadataPrefetch(snapshotForPrefetch, preferredSourceId = desc.id)
                }
            } finally {
                _isExtractingSelectedProvider.value = false
            }
        }
    }

    fun clearWebSearch() {
        searchGeneration.incrementAndGet()
        searchJob?.cancel()
        _webSearchQuery.value = ""
        currentSearchPage = 1
        _webSearchState.value = WebSearchState.Idle
        _verificationByUrl.value = emptyMap()
    }

    fun stopGlobalSearchEarly() {
        val current = _webSearchState.value as? WebSearchState.SuccessGlobalSearching ?: return
        searchGeneration.incrementAndGet()
        searchJob?.cancel()
        val finalized = current.providerResults.map { pr ->
            if (pr.state is ProviderSearchItemState.Loading) {
                pr.copy(state = ProviderSearchItemState.Success(emptyList()))
            } else {
                pr
            }
        }
        _webSearchState.value = current.copy(
            providerResults = sortProviderResults(finalized, current.query),
            isWave1Completed = true
        )
    }

    fun showEmptySearchWarning() {
        _statusBanner.value = "Por favor, introduce un término de búsqueda"
    }

    fun searchWeb(query: String) {
        val trimmed = query.trim()
        _webSearchQuery.value = trimmed
        if (trimmed.isBlank()) {
            clearWebSearch()
            return
        }

        val descriptors = activeDescriptors.value
        if (descriptors.isEmpty()) {
            _webSearchState.value = WebSearchState.FailedSearching(
                query = trimmed,
                sourceName = "Fuentes",
                error = IllegalStateException("No hay fuentes ni proveedores activos. Habilita uno en la pestaña Fuentes.")
            )
            return
        }

        val gen = searchGeneration.incrementAndGet()
        searchJob?.cancel()
        _challengeProviders.value = emptyList()

        if (_isGlobalSearch.value) {
            val allGlobalDescriptors = buildAllGlobalSearchDescriptors()
            runIntegratedGlobalSearch(
                rawUserQuery = trimmed,
                descriptors = allGlobalDescriptors.ifEmpty { descriptors },
                generation = gen
            )
        } else {
            if (_selectedSearchSourceId.value == PERSONAL_SERVER_SOURCE_ID) {
                runPersonalServerSingleSearch(trimmed)
                return
            }
            val target = descriptors.firstOrNull { it.id == _selectedSearchSourceId.value }
                ?: descriptors.firstOrNull()
                ?: return
            _selectedSearchSourceId.value = target.id
            persistSelectedProvider(target.id)
            runSingleProviderSearch(trimmed, target, gen)
        }
    }

    /**
     * Construye la lista COMPLETA de fuentes habilitadas para búsqueda global sin descartar
     * silenciosamente sitios marcados como caídos por un sondeo HTTP inicial, priorizando primero
     * los más rápidos/activos y dejando al final los que puedan requerir WebView.
     */
    private fun buildAllGlobalSearchDescriptors(): List<ExtractionSourceDescriptor> {
        val disabledCustom = _disabledCustomSourceIds.value
        val custom = (customSourcesState.value as? UiState.Success)?.data.orEmpty()
            .filter { it.id !in disabledCustom }
            .map { ExtractionSourceDescriptor.fromCustom(it) }
        val enabledAddons = ExternalAddonManager.addonsFlow.value
            .filter { it.enabled }
            .map { addon ->
                ExtractionSourceDescriptor(
                    id = addon.descriptorSourceId,
                    name = addon.name,
                    url = addon.manifestUrl,
                    category = addon.type.badge,
                    accentHex = addon.accentHex,
                    isCustom = true,
                    useDesktopMode = true
                )
            }
        val enabledIds = _enabledPresetIds.value
        val enabledPresets = PresetSources.presetProviders.filter { it.id in enabledIds }
        // Un sitio marcado DEAD por un sondeo rápido YA NO se excluye de la
        // búsqueda global: ese sondeo es un simple GET que Cloudflare/bot-wall
        // bloquea con 403/timeout aunque el sitio funcione perfecto por WebView
        // o con cabeceras reales (era así como desaparecían ~78 de 134 sitios).
        // El estado DEAD solo baja su prioridad (priorityRank) para no gastar la
        // primera ola en hosts que no respondieron al sondeo.
        val alivePresets = enabledPresets
        val candidatePresets = if (alivePresets.isNotEmpty() || custom.isNotEmpty() || enabledAddons.isNotEmpty()) {
            alivePresets
        } else {
            enabledPresets
        }
        val presets = candidatePresets
            .sortedWith(
                compareBy<com.streamnext.app.data.model.PresetStreamingProvider> {
                    SourceHealthScanner.priorityRank(it.id)
                }.thenBy {
                    if (it.id in STREAMING_PRIORITY_PRESET_IDS) 0 else 1
                }.thenBy { SourceHealthScanner.latencyFor(it.id) }
            )
            .map { preset ->
                val resolvedUrl = SourceHealthScanner.resolveEffectiveUrl(preset.id, preset.url)
                ExtractionSourceDescriptor.fromPreset(preset.copy(url = resolvedUrl))
            }
        return enabledAddons + custom + presets
    }

    private fun matchingHostedCatalogItems(query: String): List<CatalogMediaItem> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val isGenre = WebCatalogExtractor.isKnownGenreQuery(clean)
        val hosted = (hostedMediaState.value as? UiState.Success)?.data.orEmpty()
        return hosted.filter { item ->
            if (isGenre) {
                "${item.title} ${item.synopsis}".contains(clean, ignoreCase = true)
            } else {
                WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, clean, candidateYear = item.year)
            }
        }.map { it.toCatalogMediaItem() }
            .sortedByDescending { WebCatalogExtractor.scoreSearchItemRelevance(it, clean) }
    }

    private fun matchingLiveCatalogProviders(
        query: String,
        excludedSourceIds: Set<String>
    ): List<ProviderSearchResult> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val sections = (_catalogState.value as? UiState.Success)?.data.orEmpty()
        if (sections.isEmpty()) return emptyList()
        val isGenre = WebCatalogExtractor.isKnownGenreQuery(clean)
        val enabledPresetIds = _enabledPresetIds.value
        val disabledCustomIds = _disabledCustomSourceIds.value

        return sections.mapNotNull { section ->
            if (section.sourceId in excludedSourceIds) return@mapNotNull null
            if (section.isCustom && section.sourceId in disabledCustomIds) return@mapNotNull null
            if (!section.isCustom && section.sourceId !in enabledPresetIds) return@mapNotNull null
            val liveItems = section.items.filter { item ->
                item.mediaType == MediaType.LIVE && (
                    if (isGenre) {
                        "${item.title} ${item.category} ${item.synopsis}".contains(clean, ignoreCase = true)
                    } else {
                        WebCatalogExtractor.isStrictTitleMatchForSearch(item.title, clean, candidateYear = item.year) ||
                            (clean.length >= 4 && item.title.contains(clean, ignoreCase = true))
                    }
                )
            }
            if (liveItems.isEmpty()) {
                null
            } else {
                val ranked = liveItems
                    .sortedByDescending { WebCatalogExtractor.scoreSearchItemRelevance(it, clean) }
                    .take(25)
                ProviderSearchResult(
                    sourceId = section.sourceId,
                    sourceName = section.sourceName,
                    sourceUrl = section.sourceUrl,
                    accentHex = section.accentHex,
                    isCustom = section.isCustom,
                    state = ProviderSearchItemState.Success(ranked)
                )
            }
        }
    }

    private fun filterStrictSearchItems(
        items: List<CatalogMediaItem>,
        query: String
    ): List<CatalogMediaItem> {
        val clean = items.filterNot {
            WebCatalogExtractor.isTrailerOrPromoMedia(it.title, it.detailUrl, it.synopsis)
        }
        if (WebCatalogExtractor.isKnownGenreQuery(query)) {
            return clean.sortedByDescending { WebCatalogExtractor.scoreSearchItemRelevance(it, query) }
        }
        return clean
            .filter { WebCatalogExtractor.isStrictTitleMatchForSearch(it.title, query, candidateYear = it.year) }
            .sortedByDescending { WebCatalogExtractor.scoreSearchItemRelevance(it, query) }
    }

    private fun runPersonalServerSingleSearch(query: String) {
        val matches = matchingHostedCatalogItems(query)
        _webSearchState.value = WebSearchState.SuccessSearching(
            query = query,
            sourceId = PERSONAL_SERVER_SOURCE_ID,
            sourceName = PERSONAL_SERVER_SOURCE_NAME,
            results = matches,
            hasMore = false
        )
    }

    private fun runSingleProviderSearch(
        query: String,
        target: ExtractionSourceDescriptor,
        generation: Long
    ) {
        val cached = com.streamnext.app.data.extractor.ProgressiveSearchCache.getSingle(target.id, query)
        if (cached != null) {
            currentSearchPage = 1
            _webSearchState.value = WebSearchState.SuccessSearching(
                query = query,
                sourceId = target.id,
                sourceName = target.name,
                results = cached.first,
                hasMore = cached.second,
                fromCache = true
            )
            return
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            _webSearchState.value = WebSearchState.Searching
            currentSearchPage = 1

            val allowExtraPages = deviceProfile?.isLowEnd != true
            val result = searchProviderSingle(target, query, allowExtraPages = allowExtraPages)
            if (searchGeneration.get() != generation) return@launch

            result.onSuccess { rawItems ->
                val items = filterStrictSearchItems(rawItems, query)
                val hasMore = rawItems.isNotEmpty()
                com.streamnext.app.data.extractor.ProgressiveSearchCache.putSingle(target.id, query, items, hasMore)
                _webSearchState.value = WebSearchState.SuccessSearching(
                    query = query,
                    sourceId = target.id,
                    sourceName = target.name,
                    results = items,
                    hasMore = hasMore,
                    fromCache = false
                )
            }.onFailure { err ->
                if (err is SiteChallengeException) {
                    registerChallengeProvider(
                        SiteVerificationRequest(
                            sourceId = target.id,
                            sourceName = target.name,
                            url = err.challengeUrl.ifBlank {
                                WebCatalogExtractor.buildSiteSearchUrl(target.url, query)
                            },
                            isRecaptcha = err.isRecaptcha,
                            retryAction = SiteVerificationRetryAction.SingleProviderSearch(
                                sourceId = target.id,
                                query = query
                            )
                        )
                    )
                }
                _webSearchState.value = WebSearchState.FailedSearching(
                    query = query,
                    sourceName = target.name,
                    error = err,
                    httpCode = (err as? HttpStatusException)?.code
                )
            }
        }
    }

    fun loadMoreSearchResults() {
        val current = _webSearchState.value as? WebSearchState.SuccessSearching ?: return
        if (!current.hasMore) return
        val target = activeDescriptors.value.firstOrNull { it.id == current.sourceId } ?: return
        val gen = searchGeneration.get()

        // Asignado a searchJob: una búsqueda nueva lo cancela de verdad (antes
        // seguía en segundo plano consumiendo red/CPU tras cambiar de búsqueda).
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            _webSearchState.value = WebSearchState.SearchingMore
            val nextPage = currentSearchPage + 1
            extractor.searchSource(target, current.query, page = nextPage)
                .onSuccess { incoming ->
                    if (searchGeneration.get() != gen) return@onSuccess
                    val existingKeys = current.results.asSequence().map { it.detailUrl }.toHashSet()
                    val uniqueNew = filterStrictSearchItems(incoming, current.query)
                        .filterNot { it.detailUrl in existingKeys }
                    currentSearchPage = nextPage
                    val combined = current.results + uniqueNew
                    _webSearchState.value = WebSearchState.SuccessSearching(
                        query = current.query,
                        sourceId = current.sourceId,
                        sourceName = current.sourceName,
                        results = combined,
                        // Sin items únicos nuevos, paginar más solo repite
                        // duplicados (antes hasMore casi siempre era true).
                        hasMore = uniqueNew.isNotEmpty()
                    )
                }
                .onFailure { err ->
                    if (searchGeneration.get() != gen) return@onFailure
                    _webSearchState.value = WebSearchState.FailedSearching(
                        query = current.query,
                        sourceName = current.sourceName,
                        error = err,
                        httpCode = (err as? HttpStatusException)?.code
                    )
                }
        }
    }

    private fun runIntegratedGlobalSearch(
        rawUserQuery: String,
        descriptors: List<ExtractionSourceDescriptor>,
        generation: Long
    ) {
        val movieSeriesDescriptors = descriptors.filterNot { desc ->
            val lowerUrl = desc.url.lowercase()
            lowerUrl.endsWith(".m3u") || lowerUrl.endsWith(".m3u8") ||
                desc.category.equals("En Vivo", ignoreCase = true)
        }.ifEmpty { descriptors }

        val movieSeriesIds = movieSeriesDescriptors.mapTo(HashSet()) { it.id }
        val hostedMatches = matchingHostedCatalogItems(rawUserQuery)
        val personalServerPrefix = if (hostedMatches.isNotEmpty()) {
            listOf(
                ProviderSearchResult(
                    sourceId = PERSONAL_SERVER_SOURCE_ID,
                    sourceName = PERSONAL_SERVER_SOURCE_NAME,
                    sourceUrl = "https://servidor.streamnext.local",
                    accentHex = PERSONAL_SERVER_ACCENT_HEX,
                    isCustom = true,
                    state = ProviderSearchItemState.Success(hostedMatches)
                )
            )
        } else {
            emptyList()
        }
        val liveMatchesPrefix = matchingLiveCatalogProviders(
            query = rawUserQuery,
            excludedSourceIds = movieSeriesIds
        )
        val fastLocalPrefix = personalServerPrefix + liveMatchesPrefix

        val scopeSignature = movieSeriesDescriptors.joinToString(",") { it.id }
        val cachedGlobal = com.streamnext.app.data.extractor.ProgressiveSearchCache.getGlobal(rawUserQuery, scopeSignature)
        if (cachedGlobal != null) {
            _webSearchState.value = WebSearchState.SuccessGlobalSearching(
                query = rawUserQuery,
                providerResults = sortProviderResults(fastLocalPrefix + cachedGlobal, rawUserQuery),
                fromCache = true,
                isWave1Completed = true
            )
            return
        }

        val emitThrottleMs = deviceProfile?.searchEmitThrottleMs ?: SEARCH_EMIT_THROTTLE_MS
        val wave1Size = (deviceProfile?.searchWave1Size ?: 10).coerceIn(4, 14)
        val isLowEnd = deviceProfile?.isLowEnd == true
        val webSourceTimeoutMs = if (isLowEnd) 15_000L else 14_000L
        val deadProbeTimeoutMs = 6_000L
        val universalTimeoutMs = if (isLowEnd) 11_000L else 10_000L

        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val universalSlot = ProviderSearchResult(
                sourceId = UniversalCatalogResolver.UNIVERSAL_SOURCE_ID,
                sourceName = UniversalCatalogResolver.UNIVERSAL_SOURCE_NAME,
                sourceUrl = "https://v3-cinemeta.strem.io",
                accentHex = UniversalCatalogResolver.UNIVERSAL_ACCENT_HEX,
                isCustom = false,
                state = ProviderSearchItemState.Loading
            )
            val initialWeb = movieSeriesDescriptors.map { desc ->
                ProviderSearchResult(
                    sourceId = desc.id,
                    sourceName = desc.name,
                    sourceUrl = desc.url,
                    accentHex = desc.accentHex,
                    isCustom = desc.isCustom,
                    state = ProviderSearchItemState.Loading
                )
            }
            val mutableResults = (listOf(universalSlot) + initialWeb).toMutableList()
            val wave1Indices = movieSeriesDescriptors.indices.take(wave1Size)
            val wave2Indices = movieSeriesDescriptors.indices.drop(wave1Size)
            val wave1Remaining = AtomicInteger(wave1Indices.size)
            var wave1Done = wave1Indices.isEmpty()
            _webSearchState.value = WebSearchState.SuccessGlobalSearching(
                query = rawUserQuery,
                providerResults = sortProviderResults(fastLocalPrefix + mutableResults, rawUserQuery),
                fromCache = false,
                isWave1Completed = wave1Done
            )

            var lastEmitMs = 0L
            var hasEmittedWebHit = false
            var hasPendingUpdate = false

            fun publishIfNeededLocked(force: Boolean) {
                if (searchGeneration.get() != generation) return
                val now = System.currentTimeMillis()
                if (force || (now - lastEmitMs) >= emitThrottleMs) {
                    _webSearchState.value = WebSearchState.SuccessGlobalSearching(
                        query = rawUserQuery,
                        providerResults = sortProviderResults(fastLocalPrefix + mutableResults, rawUserQuery),
                        fromCache = false,
                        isWave1Completed = wave1Done
                    )
                    lastEmitMs = now
                    hasPendingUpdate = false
                } else {
                    hasPendingUpdate = true
                }
            }

            suspend fun queryAndRecordDescriptor(
                webIdx: Int,
                desc: ExtractionSourceDescriptor
            ) {
                val slotIndex = webIdx + 1
                val healthStatus = SourceHealthScanner.stateFlow.value.records[desc.id]?.status
                val sourceTimeoutMs = if (healthStatus == SourceHealthStatus.DEAD) {
                    deadProbeTimeoutMs
                } else {
                    webSourceTimeoutMs
                }
                val res = searchSemaphore.withPermit {
                    if (searchGeneration.get() != generation) {
                        Result.success(emptyList())
                    } else {
                        withTimeoutOrNull(sourceTimeoutMs) {
                            searchProviderSingle(desc, rawUserQuery, allowExtraPages = false)
                        } ?: Result.failure(
                            java.net.SocketTimeoutException("Tiempo de espera agotado al consultar ${desc.name}")
                        )
                    }
                }
                if (searchGeneration.get() != generation) return

                val items = filterStrictSearchItems(res.getOrNull().orEmpty(), rawUserQuery)
                val updatedItem = res.fold(
                    onSuccess = { _ ->
                        ProviderSearchResult(
                            sourceId = desc.id,
                            sourceName = desc.name,
                            sourceUrl = desc.url,
                            accentHex = desc.accentHex,
                            isCustom = desc.isCustom,
                            state = ProviderSearchItemState.Success(items)
                        )
                    },
                    onFailure = { err ->
                        val challengeErr = err as? SiteChallengeException
                        if (challengeErr != null) {
                            registerChallengeProvider(
                                SiteVerificationRequest(
                                    sourceId = desc.id,
                                    sourceName = desc.name,
                                    url = challengeErr.challengeUrl.ifBlank {
                                        WebCatalogExtractor.buildSiteSearchUrl(desc.url, rawUserQuery)
                                    },
                                    isRecaptcha = challengeErr.isRecaptcha,
                                    retryAction = SiteVerificationRetryAction.GlobalProviderSearch(
                                        sourceId = desc.id,
                                        query = rawUserQuery
                                    )
                                )
                            )
                        }
                        ProviderSearchResult(
                            sourceId = desc.id,
                            sourceName = desc.name,
                            sourceUrl = desc.url,
                            accentHex = desc.accentHex,
                            isCustom = desc.isCustom,
                            state = ProviderSearchItemState.Error(err)
                        )
                    }
                )
                globalResultsMutex.withLock {
                    if (searchGeneration.get() != generation) return@withLock
                    mutableResults[slotIndex] = updatedItem
                    val isFirstWebHit = items.isNotEmpty() && !hasEmittedWebHit
                    if (isFirstWebHit) hasEmittedWebHit = true
                    publishIfNeededLocked(force = isFirstWebHit)
                }
            }

            // Búsqueda global completa sin recortes automáticos: todas las fuentes concluyen con calidad total
            // mientras los resultados aparecen progresivamente conforme responden.
            coroutineScope {
                val allSearchJobs = mutableListOf<Job>()
                allSearchJobs += launch {
                    val universalRes = runCatching {
                        withTimeoutOrNull(universalTimeoutMs) {
                            universalCatalogResolver.searchUniversalCatalog(
                                query = rawUserQuery,
                                strictExactTitleOnly = !WebCatalogExtractor.isKnownGenreQuery(rawUserQuery)
                            )
                        }.orEmpty()
                    }
                    if (searchGeneration.get() != generation) return@launch
                    val updatedUniversal = universalRes.fold(
                        onSuccess = { items ->
                            universalSlot.copy(state = ProviderSearchItemState.Success(items))
                        },
                        onFailure = { err ->
                            universalSlot.copy(state = ProviderSearchItemState.Error(err))
                        }
                    )
                    globalResultsMutex.withLock {
                        if (searchGeneration.get() != generation) return@withLock
                        mutableResults[0] = updatedUniversal
                        publishIfNeededLocked(force = true)
                    }
                }

                wave1Indices.forEach { webIdx ->
                    allSearchJobs += launch {
                        try {
                            queryAndRecordDescriptor(webIdx, movieSeriesDescriptors[webIdx])
                        } finally {
                            if (wave1Remaining.decrementAndGet() <= 0 &&
                                searchGeneration.get() == generation
                            ) {
                                globalResultsMutex.withLock {
                                    if (!wave1Done) {
                                        wave1Done = true
                                        publishIfNeededLocked(force = true)
                                    }
                                }
                            }
                        }
                    }
                }

                wave2Indices.forEach { webIdx ->
                    allSearchJobs += launch {
                        if (searchGeneration.get() == generation) {
                            queryAndRecordDescriptor(webIdx, movieSeriesDescriptors[webIdx])
                        }
                    }
                }

                allSearchJobs.joinAll()
            }

            globalResultsMutex.withLock {
                if (searchGeneration.get() == generation) {
                    wave1Done = true
                    var unresolvedLoadingCount = 0
                    for (i in mutableResults.indices) {
                        if (mutableResults[i].state is ProviderSearchItemState.Loading) {
                            unresolvedLoadingCount++
                            mutableResults[i] = mutableResults[i].copy(
                                state = ProviderSearchItemState.Success(emptyList())
                            )
                        }
                    }
                    if (hasPendingUpdate || mutableResults.isNotEmpty()) {
                        publishIfNeededLocked(force = true)
                    }
                    if (unresolvedLoadingCount == 0) {
                        com.streamnext.app.data.extractor.ProgressiveSearchCache.putGlobal(
                            query = rawUserQuery,
                            scopeSignature = scopeSignature,
                            results = mutableResults.toList()
                        )
                    }
                }
            }
        }
    }

    private suspend fun searchProviderSingle(
        desc: ExtractionSourceDescriptor,
        query: String,
        allowExtraPages: Boolean = false
    ): Result<List<CatalogMediaItem>> {
        val clean = query.trim()
        if (clean.isBlank()) return Result.success(emptyList())
        ExternalAddonManager.findByDescriptorSourceId(desc.id)?.let { addon ->
            return runCatching { externalAddonClient.searchAddon(addon, clean) }
        }
        var page1Res = extractor.searchSource(desc, clean, page = 1)
        val err = page1Res.exceptionOrNull()
        if (err is HttpStatusException && err.code == 409 && !hasAutoCleared409) {
            hasAutoCleared409 = true
            extractor.clearHttpCachePreservingCookies()
            _statusBanner.value = "Caché HTTP vaciada automáticamente por error HTTP 409"
            page1Res = extractor.searchSource(desc, clean, page = 1)
        }
        val page1Items = page1Res.getOrElse { return page1Res }
        if (page1Items.isEmpty() || !allowExtraPages) return page1Res

        val merged = LinkedHashMap<String, CatalogMediaItem>(page1Items.size * 2)
        page1Items.forEach { item ->
            merged.putIfAbsent(item.detailUrl.trim().lowercase(), item)
        }

        // Solo página 2 adicional en búsqueda de fuente única cuando no estamos en modo gama baja
        val page2Res = runCatching { extractor.searchSource(desc, clean, page = 2).getOrNull() }.getOrNull()
        page2Res?.forEach { item ->
            merged.putIfAbsent(item.detailUrl.trim().lowercase(), item)
        }
        return Result.success(merged.values.toList())
    }

    private fun sortProviderResults(
        results: List<ProviderSearchResult>,
        query: String = ""
    ): List<ProviderSearchResult> {
        return results.sortedWith(
            compareBy<ProviderSearchResult> { result ->
                when (val s = result.state) {
                    is ProviderSearchItemState.Success -> {
                        when {
                            result.sourceId == PERSONAL_SERVER_SOURCE_ID && s.results.isNotEmpty() -> 0
                            result.sourceId == UniversalCatalogResolver.UNIVERSAL_SOURCE_ID && s.results.isNotEmpty() -> 1
                            s.results.isNotEmpty() -> 2
                            else -> 4
                        }
                    }
                    is ProviderSearchItemState.Loading -> if (result.sourceId == UniversalCatalogResolver.UNIVERSAL_SOURCE_ID) 1 else 3
                    is ProviderSearchItemState.Error -> 5
                }
            }.thenByDescending { result ->
                val list = (result.state as? ProviderSearchItemState.Success)?.results
                list?.maxOfOrNull { WebCatalogExtractor.scoreSearchItemRelevance(it, query) } ?: 0
            }.thenByDescending { result ->
                val list = (result.state as? ProviderSearchItemState.Success)?.results
                list?.any { it.directStreamUrl.isNotBlank() } == true
            }.thenByDescending { result ->
                (result.state as? ProviderSearchItemState.Success)?.results?.size ?: 0
            }.thenBy { result ->
                SourceHealthScanner.priorityRank(result.sourceId)
            }.thenBy { result ->
                SourceHealthScanner.latencyFor(result.sourceId)
            }
        )
    }

    fun retryProviderGlobalSearch(sourceId: String) {
        val currentState = _webSearchState.value as? WebSearchState.SuccessGlobalSearching ?: return
        val query = currentState.query
        // Generación: si el usuario busca otra cosa mientras tanto, este
        // reintento no debe publicar su resultado en la búsqueda nueva. Y va
        // asignado a searchJob para que la búsqueda nueva lo cancele.
        val gen = searchGeneration.get()

        if (sourceId == UniversalCatalogResolver.UNIVERSAL_SOURCE_ID) {
            searchJob = viewModelScope.launch(Dispatchers.IO) {
                globalResultsMutex.withLock {
                    val list = (_webSearchState.value as? WebSearchState.SuccessGlobalSearching)
                        ?.providerResults?.toMutableList() ?: return@withLock
                    val idx = list.indexOfFirst { it.sourceId == sourceId }
                    if (idx >= 0) {
                        list[idx] = list[idx].copy(state = ProviderSearchItemState.Loading)
                        _webSearchState.value = WebSearchState.SuccessGlobalSearching(query, sortProviderResults(list, query))
                    }
                }
                val res = runCatching {
                    universalCatalogResolver.searchUniversalCatalog(
                        query = query,
                        strictExactTitleOnly = !WebCatalogExtractor.isKnownGenreQuery(query)
                    )
                }
                globalResultsMutex.withLock {
                    if (searchGeneration.get() != gen) return@withLock
                    val list = (_webSearchState.value as? WebSearchState.SuccessGlobalSearching)
                        ?.providerResults?.toMutableList() ?: return@withLock
                    val idx = list.indexOfFirst { it.sourceId == sourceId }
                    if (idx >= 0) {
                        list[idx] = res.fold(
                            onSuccess = { items -> list[idx].copy(state = ProviderSearchItemState.Success(items)) },
                            onFailure = { err -> list[idx].copy(state = ProviderSearchItemState.Error(err)) }
                        )
                        _webSearchState.value = WebSearchState.SuccessGlobalSearching(query, sortProviderResults(list, query))
                    }
                }
            }
            return
        }

        val desc = buildAllGlobalSearchDescriptors().firstOrNull { it.id == sourceId }
            ?: activeDescriptors.value.firstOrNull { it.id == sourceId }
            ?: return

        searchJob = viewModelScope.launch(Dispatchers.IO) {
            globalResultsMutex.withLock {
                val list = (_webSearchState.value as? WebSearchState.SuccessGlobalSearching)
                    ?.providerResults?.toMutableList() ?: return@withLock
                val idx = list.indexOfFirst { it.sourceId == sourceId }
                if (idx >= 0) {
                    list[idx] = list[idx].copy(state = ProviderSearchItemState.Loading)
                    _webSearchState.value = WebSearchState.SuccessGlobalSearching(query, sortProviderResults(list, query))
                }
            }

            val res = searchProviderSingle(desc, query)
            globalResultsMutex.withLock {
                if (searchGeneration.get() != gen) return@withLock
                val list = (_webSearchState.value as? WebSearchState.SuccessGlobalSearching)
                    ?.providerResults?.toMutableList() ?: return@withLock
                val idx = list.indexOfFirst { it.sourceId == sourceId }
                if (idx >= 0) {
                    list[idx] = res.fold(
                        onSuccess = { items ->
                            val clean = filterStrictSearchItems(items, query)
                            list[idx].copy(state = ProviderSearchItemState.Success(clean))
                        },
                        onFailure = { err -> list[idx].copy(state = ProviderSearchItemState.Error(err)) }
                    )
                    _webSearchState.value = WebSearchState.SuccessGlobalSearching(query, sortProviderResults(list, query))
                }
            }
        }
    }

    fun openSiteVerification(request: SiteVerificationRequest) {
        _pendingVerification.value = request
    }

    fun dismissSiteVerification() {
        _pendingVerification.value = null
    }

    fun onSiteVerificationCompleted(verifiedUrl: String) {
        val completed = _pendingVerification.value ?: return
        _pendingVerification.value = null
        _detailChallengeRequest.value = null
        _challengeProviders.value = _challengeProviders.value.filterNot { it.sourceId == completed.sourceId }
        com.streamnext.app.core.ProtectionShieldManager.markDomainVerified(verifiedUrl)
        com.streamnext.app.core.ProtectionShieldManager.markDomainVerified(completed.url)
        extractor.clearHttpCachePreservingCookies()
        _statusBanner.value = "Sesión guardada para ${completed.sourceName}. Reintentando..."
        when (val action = completed.retryAction) {
            is SiteVerificationRetryAction.GlobalProviderSearch -> {
                retryProviderGlobalSearch(action.sourceId)
            }
            is SiteVerificationRetryAction.SingleProviderSearch -> {
                searchWeb(action.query)
            }
            is SiteVerificationRetryAction.MediaDetail -> {
                openMediaDetail(action.item)
            }
            is SiteVerificationRetryAction.EpisodePlay -> {
                playEpisode(action.detail, action.episode, initialPositionMs = action.initialPositionMs)
            }
            is SiteVerificationRetryAction.SessionEpisodePlay -> {
                playSpecificEpisodeInSession(action.episode, action.episodeIndex)
            }
            is SiteVerificationRetryAction.CatalogRefresh -> {
                refreshCatalogNow()
            }
        }
    }

    private fun registerChallengeProvider(request: SiteVerificationRequest) {
        val current = _challengeProviders.value
        if (current.any { it.sourceId == request.sourceId }) return
        _challengeProviders.value = current + request
    }

    fun clearCacheAndRetrySearch() {
        com.streamnext.app.data.extractor.ProgressiveSearchCache.clear()
        extractor.clearHttpCachePreservingCookies()
        _statusBanner.value = "Caché vaciada (sesiones verificadas conservadas)"
        val q = _webSearchQuery.value
        if (q.isNotBlank()) {
            searchWeb(q)
        }
    }

    fun trimMemoryCaches() {
        com.streamnext.app.data.extractor.ProgressiveSearchCache.clear()
        extractor.clearHttpCachePreservingCookies()
    }

    fun setStreamMetadataPrefetchEnabled(enabled: Boolean) {
        StreamMetadataPrefetchManager.setEnabled(enabled, appContext)
        if (!enabled) {
            metadataPrefetchJob?.cancel()
            metadataPrefetchJob = null
        } else {
            val sections = (_catalogState.value as? UiState.Success)?.data.orEmpty()
            if (sections.isNotEmpty()) {
                scheduleFrequentSourceMetadataPrefetch(sections)
            }
        }
    }

    fun clearFrequentSourcePrefetchStats() {
        StreamMetadataPrefetchManager.clearVisitStats(appContext)
    }

    private fun canPrefetchStreamMetadata(): Boolean {
        return StreamMetadataPrefetchManager.shouldPrefetch(appContext, deviceProfile)
    }

    private fun scheduleFrequentSourceMetadataPrefetch(
        sections: List<SourceCatalogSection>,
        preferredSourceId: String? = null
    ) {
        val fastUi = com.streamnext.app.core.AppPerformanceManager.fastUiModeFlow.value
        if (fastUi || !canPrefetchStreamMetadata()) return
        val maxItems = when {
            deviceProfile?.isLowEnd == true -> 2
            com.streamnext.app.core.AppNetworkOptimizer.modeFlow.value == com.streamnext.app.core.NetworkDataMode.TURBO -> 6
            else -> 4
        }
        val candidates = StreamMetadataPrefetchManager.selectItemsForPrefetch(
            sections = sections,
            maxItems = maxItems,
            preferredSourceId = preferredSourceId
        ).filter { it.detailUrl.isNotBlank() && !extractor.hasCachedDetail(it) }
        if (candidates.isEmpty()) return

        metadataPrefetchJob?.cancel()
        metadataPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            for (candidate in candidates) {
                if (!canPrefetchStreamMetadata()) break
                prefetchSemaphore.withPermit {
                    if (!canPrefetchStreamMetadata()) return@withPermit
                    val prefetched = extractor.prefetchMediaDetail(candidate)
                    if (prefetched) {
                        StreamMetadataPrefetchManager.recordPrefetchCompleted(candidate.sourceName)
                    }
                }
            }
        }
    }

    fun prefetchMediaDetail(item: CatalogMediaItem) {
        if (!canPrefetchStreamMetadata()) return
        if (item.detailUrl.isBlank() || extractor.hasCachedDetail(item)) return
        viewModelScope.launch(Dispatchers.IO) {
            prefetchSemaphore.withPermit {
                if (!canPrefetchStreamMetadata()) return@withPermit
                val prefetched = extractor.prefetchMediaDetail(item)
                if (prefetched) {
                    StreamMetadataPrefetchManager.recordPrefetchCompleted(item.sourceName)
                }
            }
        }
    }

    private fun refreshCatalog(
        customSources: List<StreamingSource>,
        presetIds: Set<String>,
        query: String
    ) {
        val healthState = SourceHealthScanner.stateFlow.value
        val enabledPresets = PresetSources.presetProviders.filter { it.id in presetIds }
        val filteredPresets = if (healthState.hideDeadSources) {
            val alive = enabledPresets.filterNot { healthState.records[it.id]?.status == SourceHealthStatus.DEAD }
            alive.ifEmpty { enabledPresets }
        } else {
            enabledPresets
        }
        val rankedPresets = filteredPresets
            .sortedWith(
                compareBy<com.streamnext.app.data.model.PresetStreamingProvider> { SourceHealthScanner.priorityRank(it.id) }
                    .thenBy { SourceHealthScanner.latencyFor(it.id) }
            )
        // En portada (Inicio) priorizamos las fuentes más rápidas/activas para evitar 65+ descargas simultáneas al abrir.
        // La búsqueda global y el selector de fuentes siguen cubriendo el 100% de los sitios habilitados.
        val presetsForCatalog = if (query.isBlank()) {
            val limit = if (deviceProfile?.isLowEnd == true) {
                HOME_FEED_PRESET_LIMIT_LOW_END
            } else {
                HOME_FEED_PRESET_LIMIT_STANDARD
            }
            rankedPresets.take(limit)
        } else {
            rankedPresets
        }
        val activePresets = presetsForCatalog.map { preset ->
            val effectiveUrl = SourceHealthScanner.resolveEffectiveUrl(preset.id, preset.url)
            ExtractionSourceDescriptor.fromPreset(preset.copy(url = effectiveUrl))
        }
        val addonDescriptors = ExternalAddonManager.getEnabledAddons().map { addon ->
            ExtractionSourceDescriptor(
                id = addon.descriptorSourceId,
                name = addon.name,
                url = addon.manifestUrl,
                category = addon.type.badge,
                accentHex = addon.accentHex,
                isCustom = true,
                useDesktopMode = true
            )
        }
        val disabledCustom = _disabledCustomSourceIds.value
        val descriptors = addonDescriptors +
            customSources.filter { it.id !in disabledCustom }.map { ExtractionSourceDescriptor.fromCustom(it) } +
            activePresets

        catalogRefreshJob?.cancel()
        if (descriptors.isEmpty()) {
            _isRefreshingCatalog.value = false
            _catalogState.value = UiState.Success(emptyList())
            return
        }

        catalogRefreshJob = viewModelScope.launch {
            _isRefreshingCatalog.value = true
            val existingById = ((_catalogState.value as? UiState.Success)?.data.orEmpty())
                .associateBy { it.sourceId }

            val mutableSections = descriptors.map { desc ->
                existingById[desc.id] ?: SourceCatalogSection(
                    sourceId = desc.id,
                    sourceName = desc.name,
                    sourceUrl = desc.url,
                    category = desc.category,
                    accentHex = desc.accentHex,
                    isCustom = desc.isCustom,
                    items = emptyList(),
                    errorMessage = null
                )
            }.toMutableList()

            if (mutableSections.none { it.items.isNotEmpty() }) {
                _catalogState.value = UiState.Loading
            }

            var lastCatalogEmitMs = 0L
            var hasEmittedFirstCatalogBatch = false

            try {
                coroutineScope {
                    descriptors.forEachIndexed { idx, desc ->
                        launch {
                            val result = catalogSemaphore.withPermit {
                                val perSourceBudgetMs = if (deviceProfile?.isLowEnd == true) 9_000L else 12_000L
                                val addon = ExternalAddonManager.findByDescriptorSourceId(desc.id)
                                withTimeoutOrNull(perSourceBudgetMs) {
                                    if (addon != null) {
                                        runCatching {
                                            if (query.isNotBlank()) {
                                                externalAddonClient.searchAddon(addon, query)
                                            } else {
                                                externalAddonClient.fetchCatalog(addon)
                                            }
                                        }
                                    } else {
                                        extractor.extractCatalog(desc, query)
                                    }
                                } ?: Result.success(emptyList())
                            }
                            val updatedSection = SourceCatalogSection(
                                sourceId = desc.id,
                                sourceName = desc.name,
                                sourceUrl = desc.url,
                                category = desc.category,
                                accentHex = desc.accentHex,
                                isCustom = desc.isCustom,
                                items = result.getOrDefault(emptyList()),
                                errorMessage = result.exceptionOrNull()?.localizedMessage
                            )
                            catalogMutex.withLock {
                                mutableSections[idx] = updatedSection
                                val hasAnyItems = mutableSections.any { it.items.isNotEmpty() }
                                if (hasAnyItems) {
                                    val now = System.currentTimeMillis()
                                    val shouldEmitNow = !hasEmittedFirstCatalogBatch ||
                                        (now - lastCatalogEmitMs) >= CATALOG_EMIT_THROTTLE_MS
                                    if (shouldEmitNow) {
                                        hasEmittedFirstCatalogBatch = true
                                        lastCatalogEmitMs = now
                                        _catalogState.value = UiState.Success(
                                            mutableSections.toList().applyKidsFilter()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                val finalSections = mutableSections.toList().applyKidsFilter()
                _catalogState.value = UiState.Success(finalSections)
                if (query.isBlank() && preferences != null) {
                    withContext(Dispatchers.IO) {
                        CatalogSnapshotCache.save(preferences, currentUserId, finalSections)
                    }
                }
                scheduleFrequentSourceMetadataPrefetch(finalSections)
            } finally {
                _isRefreshingCatalog.value = false
            }
        }
    }

    private fun resolveSourceDescriptor(sourceId: String): ExtractionSourceDescriptor? {
        ExternalAddonManager.findByDescriptorSourceId(sourceId)?.let { addon ->
            return ExtractionSourceDescriptor(
                id = addon.descriptorSourceId,
                name = addon.name,
                url = addon.manifestUrl,
                category = addon.type.badge,
                accentHex = addon.accentHex,
                isCustom = true,
                useDesktopMode = true
            )
        }
        return (customSourcesState.value as? UiState.Success)
            ?.data
            ?.firstOrNull { it.id == sourceId }
            ?.let { ExtractionSourceDescriptor.fromCustom(it) }
            ?: PresetSources.presetProviders
                .firstOrNull { it.id == sourceId }
                ?.let { preset ->
                    val effectiveUrl = SourceHealthScanner.resolveEffectiveUrl(preset.id, preset.url)
                    ExtractionSourceDescriptor.fromPreset(preset.copy(url = effectiveUrl))
                }
    }

    private fun findHostedMediaForItem(item: CatalogMediaItem): HostedMediaItem? {
        if (item.sourceId != PERSONAL_SERVER_SOURCE_ID && !item.id.startsWith("hosted_")) {
            return null
        }
        val hostedId = item.id.removePrefix("hosted_")
        return (hostedMediaState.value as? UiState.Success)
            ?.data
            ?.firstOrNull { it.id == hostedId }
    }

    private suspend fun buildHostedStreams(
        hosted: HostedMediaItem,
        labelOverride: String? = null
    ): List<ExtractedStream> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val rawCandidates = mutableListOf<ExtractedStream>()
        val pageRef = hosted.effectiveDetailUrl()
        val apiKey = VidHidePreferences.getApiKey(appContext)
        val badgePrefix = labelOverride ?: PERSONAL_SERVER_SOURCE_NAME

        val vidhideCandidate = hosted.vidhideUrl.takeIf { it.isNotBlank() }
            ?: hosted.streamUrl.takeIf { VidHideHostingService.isVidHideUrl(it) }
            .orEmpty()

        if (vidhideCandidate.isNotBlank()) {
            val resolved = runCatching {
                vidHideService.resolveVidHidePlayableStreams(
                    vidhideUrl = vidhideCandidate,
                    refererUrl = pageRef,
                    optionalApiKey = apiKey
                )
            }.getOrDefault(emptyList())
            resolved.forEach { s ->
                rawCandidates.add(s.copy(label = "$badgePrefix · ${s.label}"))
            }
        }

        hosted.streamUrl.takeIf { it.startsWith("http", ignoreCase = true) }?.let { primary ->
            val isDirect = VideoStreamExtractor.isDirectVideoUrl(primary)
            val isVidHide = VidHideHostingService.isVidHideUrl(primary)
            val lbl = when {
                isDirect -> VideoStreamExtractor.streamLabelForUrl(primary, badgePrefix)
                isVidHide -> "$badgePrefix · VidHide Enlace"
                else -> "$badgePrefix · Principal"
            }
            rawCandidates.add(
                ExtractedStream(
                    label = lbl,
                    url = if (isVidHide) VidHideHostingService.normalizeVidHideEmbedUrl(primary) else primary,
                    isDirectMedia = isDirect,
                    refererUrl = hosted.originPageUrl.ifBlank { pageRef }
                )
            )
        }

        if (vidhideCandidate.isNotBlank() &&
            !vidhideCandidate.equals(hosted.streamUrl, ignoreCase = true)
        ) {
            rawCandidates.add(
                ExtractedStream(
                    label = "$badgePrefix · VidHide Mirror",
                    url = VidHideHostingService.normalizeVidHideEmbedUrl(vidhideCandidate),
                    isDirectMedia = false,
                    refererUrl = vidhideCandidate
                )
            )
        }

        hosted.backupStreamUrl.takeIf { it.startsWith("http", ignoreCase = true) }?.let { backup ->
            val isDirect = VideoStreamExtractor.isDirectVideoUrl(backup)
            rawCandidates.add(
                ExtractedStream(
                    label = if (isDirect) VideoStreamExtractor.streamLabelForUrl(backup, "Respaldo") else "$badgePrefix · Respaldo",
                    url = backup,
                    isDirectMedia = isDirect,
                    refererUrl = hosted.originPageUrl.ifBlank { pageRef }
                )
            )
        }

        VideoStreamExtractor.rankAndDeduplicateStreams(rawCandidates)
    }

    private suspend fun resolveVidHideStreamsIfNeeded(
        streams: List<ExtractedStream>,
        refererUrl: String
    ): List<ExtractedStream> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (streams.isEmpty() || streams.first().isDirectMedia) return@withContext streams
        val vidhideFirst = streams.firstOrNull { !it.isDirectMedia && VidHideHostingService.isVidHideUrl(it.url) }
            ?: return@withContext streams
        val apiKey = VidHidePreferences.getApiKey(appContext)
        val resolved = runCatching {
            vidHideService.resolveVidHidePlayableStreams(
                vidhideUrl = vidhideFirst.url,
                refererUrl = refererUrl.ifBlank { vidhideFirst.refererUrl },
                optionalApiKey = apiKey
            )
        }.getOrDefault(emptyList())
        if (resolved.isEmpty()) streams else VideoStreamExtractor.rankAndDeduplicateStreams(resolved + streams)
    }

    fun openMediaDetail(item: CatalogMediaItem) {
        lastOpenedDetailItem = item
        recordSourceVisitForPrefetch(item.sourceId, item.sourceName)
        _detailChallengeRequest.value = null
        _detailServerDiagnostics.value = emptyMap()
        _selectedDetailState.value = UiState.Loading

        findHostedMediaForItem(item)?.let { hosted ->
            viewModelScope.launch {
                val streams = buildHostedStreams(hosted)
                val hostedEpisodes = repository.getHostedEpisodesOnce(currentUserId, hosted.id)
                    .getOrDefault(emptyList())
                    .map { it.toExtractedEpisode() }
                    .sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
                val catalogItem = hosted.toCatalogMediaItem()
                val detail = ExtractedMediaDetail(
                    item = catalogItem,
                    fullSynopsis = hosted.synopsis.ifBlank {
                        if (hosted.vidhideUrl.isNotBlank()) {
                            "Alojado en Mi Servidor con reproducción ultrarrápida vía VidHide."
                        } else {
                            "Alojado en Mi Servidor personal listo para reproducción directa."
                        }
                    },
                    backdropUrl = hosted.posterUrl,
                    year = hosted.year,
                    genres = listOfNotNull(
                        hosted.qualityLabel.takeIf { it.isNotBlank() },
                        if (hosted.vidhideUrl.isNotBlank()) "VidHide Cloud" else "Mi Servidor"
                    ),
                    streams = streams,
                    episodes = hostedEpisodes
                )
                _selectedDetailState.value = UiState.Success(detail)
                notifyEpisodeUpdatesIfNeeded(detail)
                streams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
            }
            return
        }

        val universalRef = UniversalCatalogResolver.parseUniversalDetailUrl(item.detailUrl)
        if (universalRef != null) {
            viewModelScope.launch {
                val universalDetail = runCatching {
                    universalCatalogResolver.fetchUniversalDetail(universalRef, item)
                }.getOrNull()
                if (universalDetail != null) {
                    val sortedEps = universalDetail.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                    val initialDetail = universalDetail.copy(episodes = sortedEps)
                    _selectedDetailState.value = UiState.Success(initialDetail)
                    notifyEpisodeUpdatesIfNeeded(initialDetail)
                    // En segundo plano buscamos enlaces nativos directos en las webs para sumarlos arriba de los servidores IMDb
                    if (universalRef.mediaType == MediaType.MOVIE) {
                        viewModelScope.launch(Dispatchers.IO) {
                            val webStreams = runCatching {
                                extractor.findCrossSourceStreams(
                                    title = initialDetail.item.title,
                                    mediaType = MediaType.MOVIE,
                                    excludeSourceName = "",
                                    activeSources = activeDescriptors.value,
                                    expectedYear = initialDetail.year
                                )
                            }.getOrDefault(emptyList())
                            if (webStreams.isNotEmpty()) {
                                val current = (_selectedDetailState.value as? UiState.Success)?.data
                                if (current != null && current.item.detailUrl == initialDetail.item.detailUrl) {
                                    val combined = VideoStreamExtractor.rankAndDeduplicateStreams(webStreams + current.streams)
                                    _selectedDetailState.value = UiState.Success(current.copy(streams = combined))
                                    combined.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                                }
                            }
                        }
                    }
                } else {
                    _selectedDetailState.value = UiState.Error("No se pudo cargar la ficha oficial de ${item.title}.")
                }
            }
            return
        }

        val matchingAddon = ExternalAddonManager.findByDescriptorSourceId(item.sourceId)
            ?: ExternalAddonClient.parseAddonDetailRef(item.detailUrl)?.let { ExternalAddonManager.findById(it.addonId) }
        if (matchingAddon != null) {
            viewModelScope.launch {
                runCatching { externalAddonClient.extractAddonDetail(matchingAddon, item) }
                    .onSuccess { detail ->
                        _selectedDetailState.value = UiState.Success(detail)
                        notifyEpisodeUpdatesIfNeeded(detail)
                        detail.streams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                    }
                    .onFailure { err ->
                        _selectedDetailState.value = UiState.Error(err.message ?: "No se pudo cargar el detalle del addon.")
                    }
            }
            return
        }

        viewModelScope.launch {
            val desc = resolveSourceDescriptor(item.sourceId)
            var result = extractor.extractMediaDetail(item, desc)
            if (result.isFailure && result.exceptionOrNull() !is SiteChallengeException) {
                extractor.clearHttpCachePreservingCookies()
                result = extractor.extractMediaDetail(item, desc)
            }
            result
                .onSuccess { detail ->
                    _detailChallengeRequest.value = null
                    var resolvedDetail = detail
                    if (resolvedDetail.episodes.isEmpty() && looksLikeSeriesItem(resolvedDetail.item)) {
                        val recovered = runCatching {
                            extractor.recoverEpisodesFromAlternateSources(
                                item = resolvedDetail.item,
                                activeSources = activeDescriptors.value
                            )
                        }.getOrNull()
                        if (recovered != null && recovered.episodes.isNotEmpty()) {
                            val combinedStreams = VideoStreamExtractor.rankAndDeduplicateStreams(
                                resolvedDetail.streams + recovered.streams
                            )
                            resolvedDetail = resolvedDetail.copy(
                                item = resolvedDetail.item.copy(mediaType = MediaType.SERIES),
                                episodes = recovered.episodes,
                                streams = combinedStreams,
                                episodesSourceNote = recovered.episodesSourceNote
                            )
                            if (recovered.episodesSourceNote.isNotBlank()) {
                                _statusBanner.value = recovered.episodesSourceNote
                            }
                        } else {
                            // Respaldo automático con Guía Oficial (Cinemeta / TVMaze)
                            val guide = runCatching {
                                seriesGuideResolver.fetchOfficialEpisodeGuide(
                                    title = resolvedDetail.item.title,
                                    year = resolvedDetail.year.ifBlank { resolvedDetail.item.year }
                                )
                            }.getOrNull()
                            if (guide != null && guide.episodes.isNotEmpty()) {
                                val note = "Guía oficial (${guide.providerName}): ${guide.episodes.size} episodios detectados · Auto-conexión al reproducir"
                                resolvedDetail = resolvedDetail.copy(
                                    item = resolvedDetail.item.copy(mediaType = MediaType.SERIES),
                                    episodes = guide.episodes,
                                    episodesSourceNote = note
                                )
                                _statusBanner.value = note
                            }
                        }
                    }
                    // Enriquecimiento universal automático: corrige Película vs Serie, fusiona temporadas faltantes y suma servidores IMDb
                    resolvedDetail = enrichDetailWithUniversalMetadata(resolvedDetail)
                    val sortedEpisodes = resolvedDetail.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                    _selectedDetailState.value = UiState.Success(resolvedDetail.copy(episodes = sortedEpisodes))
                    notifyEpisodeUpdatesIfNeeded(resolvedDetail.copy(episodes = sortedEpisodes))
                    val firstEp = sortedEpisodes.firstOrNull()
                    if (firstEp != null) {
                        if (canPrefetchStreamMetadata()) {
                            viewModelScope.launch(Dispatchers.IO) {
                                prefetchSemaphore.withPermit {
                                    if (!canPrefetchStreamMetadata()) return@withPermit
                                    extractor.prefetchEpisodeStreams(
                                        episode = firstEp,
                                        refererUrl = resolvedDetail.item.detailUrl,
                                        useDesktopMode = resolvedDetail.item.useDesktopMode
                                    )
                                    StreamMetadataPrefetchManager.recordPrefetchCompleted(resolvedDetail.item.sourceName)
                                }
                            }
                        }
                    } else {
                        resolvedDetail.streams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                        if (resolvedDetail.streams.none { it.isDirectMedia }) {
                            val detailUrlSnap = resolvedDetail.item.detailUrl
                            val titleSnap = resolvedDetail.item.title
                            val excludeSnap = resolvedDetail.item.sourceName
                            val yearSnap = resolvedDetail.year.ifBlank { resolvedDetail.item.year }
                            val useDesktopSnap = resolvedDetail.item.useDesktopMode
                            val initialStreamsSnap = resolvedDetail.streams
                            if (initialStreamsSnap.isNotEmpty()) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    val preResolved = runCatching {
                                        extractor.preResolveTopEmbedStreams(
                                            streams = initialStreamsSnap,
                                            detailUrl = detailUrlSnap,
                                            useDesktopMode = useDesktopSnap,
                                            maxEmbeds = 3
                                        )
                                    }.getOrDefault(emptyList())
                                    if (preResolved.any { it.isDirectMedia }) {
                                        var prewarmTarget: ExtractedStream? = null
                                        _selectedDetailState.update { prev ->
                                            val current = (prev as? UiState.Success)?.data
                                            if (current != null && current.item.detailUrl == detailUrlSnap) {
                                                val merged = VideoStreamExtractor.rankAndDeduplicateStreams(preResolved + current.streams)
                                                prewarmTarget = merged.firstOrNull { it.isDirectMedia }
                                                UiState.Success(current.copy(streams = merged))
                                            } else {
                                                prev
                                            }
                                        }
                                        prewarmTarget?.let { extractor.prewarmStream(it) }
                                    }
                                }
                            }
                            viewModelScope.launch(Dispatchers.IO) {
                                val boostStreams = runCatching {
                                    resolveCrossSourceAndImdbBackups(
                                        title = titleSnap,
                                        mediaType = MediaType.MOVIE,
                                        excludeSourceName = excludeSnap,
                                        year = yearSnap,
                                        hintUrls = listOf(detailUrlSnap)
                                    )
                                }.getOrDefault(emptyList())
                                if (boostStreams.isNotEmpty()) {
                                    var prewarmTarget: ExtractedStream? = null
                                    _selectedDetailState.update { prev ->
                                        val current = (prev as? UiState.Success)?.data
                                        if (current != null && current.item.detailUrl == detailUrlSnap) {
                                            val merged = VideoStreamExtractor.rankAndDeduplicateStreams(current.streams + boostStreams)
                                            prewarmTarget = merged.firstOrNull { it.isDirectMedia }
                                            UiState.Success(current.copy(streams = merged))
                                        } else {
                                            prev
                                        }
                                    }
                                    prewarmTarget?.let { extractor.prewarmStream(it) }
                                }
                            }
                        }
                    }
                }
                .onFailure { err ->
                    val allowAutoJump = err !is SiteChallengeException ||
                        com.streamnext.app.core.ProtectionShieldManager.stateFlow.value.antiRecaptchaAutoJump
                    val recoveredAlt = if (allowAutoJump) {
                        runCatching {
                            if (looksLikeSeriesItem(item)) {
                                extractor.recoverEpisodesFromAlternateSources(
                                    item = item,
                                    activeSources = activeDescriptors.value
                                ) ?: extractor.findAlternateMediaDetail(item, activeDescriptors.value)
                            } else {
                                extractor.findAlternateMediaDetail(item, activeDescriptors.value)
                            }
                        }.getOrNull()
                    } else null

                    if (recoveredAlt != null &&
                        (recoveredAlt.episodes.isNotEmpty() || recoveredAlt.streams.isNotEmpty())
                    ) {
                        if (err is SiteChallengeException) {
                            com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                        }
                        _detailChallengeRequest.value = null
                        val enrichedAlt = enrichDetailWithUniversalMetadata(recoveredAlt)
                        val sortedRecoveredEps = enrichedAlt.episodes.sortedWith(
                            compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                        )
                        _selectedDetailState.value = UiState.Success(
                            enrichedAlt.copy(episodes = sortedRecoveredEps)
                        )
                        _statusBanner.value = enrichedAlt.episodesSourceNote.ifBlank {
                            if (err is SiteChallengeException) {
                                "Anti-reCAPTCHA: saltado a espejo limpio (${enrichedAlt.item.sourceName})"
                            } else {
                                "Cargado desde fuente espejo: ${enrichedAlt.item.sourceName}"
                            }
                        }
                        return@onFailure
                    }

                    // Rescate Universal IMDb: si todas las webs fallan o están bloqueadas, cargamos ficha oficial + servidores universales
                    val universalIdentity = runCatching {
                        universalCatalogResolver.resolveImdbIdentity(
                            title = item.title,
                            mediaTypeHint = if (looksLikeSeriesItem(item)) MediaType.SERIES else item.mediaType,
                            year = item.year
                        )
                    }.getOrNull()
                    if (universalIdentity != null) {
                        val universalDetail = runCatching {
                            universalCatalogResolver.fetchUniversalDetail(
                                ref = com.streamnext.app.data.extractor.UniversalMediaRef(
                                    mediaType = universalIdentity.mediaType,
                                    imdbId = universalIdentity.imdbId
                                ),
                                fallbackItem = item
                            )
                        }.getOrNull()
                        if (universalDetail != null && (universalDetail.episodes.isNotEmpty() || universalDetail.streams.isNotEmpty())) {
                            if (err is SiteChallengeException) {
                                com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                            }
                            _detailChallengeRequest.value = null
                            val sortedUniversalEps = universalDetail.episodes.sortedWith(
                                compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                            )
                            _selectedDetailState.value = UiState.Success(
                                universalDetail.copy(episodes = sortedUniversalEps)
                            )
                            _statusBanner.value = "Recuperado con Catálogo Universal IMDb (${universalIdentity.imdbId.uppercase()})"
                            return@onFailure
                        }
                    }

                    val isCustomSite = resolveSourceDescriptor(item.sourceId)?.isCustom == true ||
                        item.sourceId.startsWith("custom_", ignoreCase = true)
                    val isHardNotFound = err is HttpStatusException && (err.code == 404 || err.code == 410)
                    val safeDetailUrl = com.streamnext.app.data.extractor.MediaUrlSanitizer.sanitizeMediaUrl(item.detailUrl)
                    if (safeDetailUrl.startsWith("http", ignoreCase = true) &&
                        (isCustomSite || (err !is SiteChallengeException && !isHardNotFound))
                    ) {
                        _detailChallengeRequest.value = null
                        val directWebStream = ExtractedStream(
                            label = "${item.sourceName.ifBlank { "Web" }} · Extractor Nativo",
                            url = safeDetailUrl,
                            isDirectMedia = false,
                            refererUrl = safeDetailUrl,
                            customHeaders = mapOf("X-Allow-Direct-Page" to "1")
                        )
                        _selectedDetailState.value = UiState.Success(
                            ExtractedMediaDetail(
                                item = item.copy(detailUrl = safeDetailUrl),
                                fullSynopsis = item.synopsis.ifBlank {
                                    "Listo para reproducir directamente desde ${item.sourceName.ifBlank { "el sitio web" }} con detección automática de video HD."
                                },
                                backdropUrl = item.posterUrl,
                                year = item.year,
                                genres = listOf(item.category).filter { it.isNotBlank() },
                                streams = listOf(directWebStream),
                                episodes = emptyList()
                            )
                        )
                        return@onFailure
                    }

                    if (err is SiteChallengeException) {
                        val req = SiteVerificationRequest(
                            sourceId = item.sourceId.ifBlank { err.host },
                            sourceName = item.sourceName.ifBlank { err.host },
                            url = err.challengeUrl.ifBlank { item.detailUrl },
                            isRecaptcha = err.isRecaptcha,
                            retryAction = SiteVerificationRetryAction.MediaDetail(item)
                        )
                        _detailChallengeRequest.value = req
                        registerChallengeProvider(req)
                    }
                    _selectedDetailState.value = UiState.Error(
                        err.localizedMessage ?: "No se pudo extraer la información de ${item.title}."
                    )
                }
        }
    }

    private suspend fun enrichDetailWithUniversalMetadata(detail: ExtractedMediaDetail): ExtractedMediaDetail {
        if (detail.item.mediaType == MediaType.LIVE) return detail
        val hintType = if (detail.episodes.isNotEmpty() || looksLikeSeriesItem(detail.item)) {
            MediaType.SERIES
        } else {
            detail.item.mediaType
        }
        val identity = runCatching {
            universalCatalogResolver.resolveImdbIdentity(
                title = detail.item.title,
                mediaTypeHint = hintType,
                year = detail.year.ifBlank { detail.item.year }
            )
        }.getOrNull() ?: return detail

        var updatedItem = detail.item.copy(
            posterUrl = detail.item.posterUrl.ifBlank { identity.posterUrl },
            year = detail.item.year.ifBlank { identity.year }
        )
        var updatedEpisodes = detail.episodes
        var updatedNote = detail.episodesSourceNote
        var updatedStreams = detail.streams

        val shouldTreatAsSeries = detail.episodes.isNotEmpty() ||
            detail.item.mediaType == MediaType.SERIES ||
            looksLikeSeriesItem(detail.item) ||
            (detail.streams.isEmpty() && identity.mediaType == MediaType.SERIES)

        if (shouldTreatAsSeries && identity.mediaType == MediaType.SERIES) {
            val officialEpisodes = runCatching {
                universalCatalogResolver.fetchEpisodesByImdbId(
                    imdbId = identity.imdbId,
                    fallbackTitle = identity.officialTitle,
                    year = identity.year
                )
            }.getOrDefault(emptyList())
            if (officialEpisodes.isNotEmpty()) {
                updatedItem = updatedItem.copy(mediaType = MediaType.SERIES)
                val merged = UniversalCatalogResolver.mergeEpisodesWithOfficialGuide(
                    scrapedEpisodes = detail.episodes,
                    guideEpisodes = officialEpisodes
                )
                if (merged.size > detail.episodes.size) {
                    val seasonsCount = merged.map { it.seasonNumber }.distinct().size
                    updatedNote = if (detail.episodes.isEmpty()) {
                        "Guía Universal IMDb (${identity.imdbId.uppercase()}): ${merged.size} episodios en $seasonsCount temp."
                    } else {
                        "${detail.episodes.size} ep. de la web + ${merged.size - detail.episodes.size} completados con Guía IMDb"
                    }
                }
                updatedEpisodes = merged
            }
        }

        if (updatedItem.mediaType != MediaType.SERIES || updatedEpisodes.isEmpty()) {
            val existingUniversal = updatedStreams.any { UniversalImdbStreamProvider.isUniversalStream(it) }
            if (!existingUniversal) {
                val universalMovieStreams = UniversalImdbStreamProvider.buildMovieStreams(
                    imdbId = identity.imdbId,
                    title = identity.officialTitle
                )
                if (universalMovieStreams.isNotEmpty()) {
                    val seenUrls = updatedStreams.map { it.url }.toHashSet()
                    updatedStreams = updatedStreams + universalMovieStreams.filter { it.url !in seenUrls }
                }
            }
        }

        return detail.copy(
            item = updatedItem,
            fullSynopsis = detail.fullSynopsis.ifBlank { identity.synopsis },
            backdropUrl = detail.backdropUrl.ifBlank { identity.backdropUrl.ifBlank { identity.posterUrl } },
            year = detail.year.ifBlank { identity.year },
            genres = detail.genres.ifEmpty { identity.genres },
            streams = updatedStreams,
            episodes = updatedEpisodes,
            episodesSourceNote = updatedNote
        )
    }

    private fun looksLikeSeriesItem(item: CatalogMediaItem): Boolean {
        if (item.mediaType == MediaType.SERIES) return true
        val lowerUrl = item.detailUrl.lowercase()
        val lowerCat = item.category.lowercase()
        return lowerUrl.contains("/serie") ||
            lowerUrl.contains("/series") ||
            lowerUrl.contains("/tvshow") ||
            lowerUrl.contains("/anime") ||
            lowerUrl.contains("/dorama") ||
            lowerUrl.contains("/tv/") ||
            lowerCat.contains("serie") ||
            lowerCat.contains("anime")
    }

    fun searchEpisodesInAlternateSources(detail: ExtractedMediaDetail) {
        if (_isSearchingAlternateEpisodes.value) return
        viewModelScope.launch {
            _isSearchingAlternateEpisodes.value = true
            try {
                val recovered = extractor.recoverEpisodesFromAlternateSources(
                    item = detail.item,
                    activeSources = activeDescriptors.value
                )
                if (recovered != null && recovered.episodes.isNotEmpty()) {
                    val sorted = recovered.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                    val mergedStreams = VideoStreamExtractor.rankAndDeduplicateStreams(
                        detail.streams + recovered.streams
                    )
                    _selectedDetailState.value = UiState.Success(
                        detail.copy(
                            item = detail.item.copy(mediaType = MediaType.SERIES),
                            episodes = sorted,
                            streams = mergedStreams,
                            episodesSourceNote = recovered.episodesSourceNote
                        )
                    )
                    _statusBanner.value = recovered.episodesSourceNote
                } else {
                    val guide = runCatching {
                        seriesGuideResolver.fetchOfficialEpisodeGuide(
                            title = detail.item.title,
                            year = detail.year.ifBlank { detail.item.year }
                        )
                    }.getOrNull()
                    if (guide != null && guide.episodes.isNotEmpty()) {
                        val note = "Guía oficial (${guide.providerName}): ${guide.episodes.size} episodios cargados"
                        _selectedDetailState.value = UiState.Success(
                            detail.copy(
                                item = detail.item.copy(mediaType = MediaType.SERIES),
                                episodes = guide.episodes,
                                episodesSourceNote = note
                            )
                        )
                        _statusBanner.value = note
                    } else {
                        _statusBanner.value = "No se encontraron episodios disponibles en las fuentes espejo ni en la guía oficial."
                    }
                }
            } finally {
                _isSearchingAlternateEpisodes.value = false
            }
        }
    }

    fun loadOfficialEpisodeGuide(detail: ExtractedMediaDetail) {
        if (_isLoadingOfficialGuide.value) return
        viewModelScope.launch {
            _isLoadingOfficialGuide.value = true
            try {
                val guide = runCatching {
                    seriesGuideResolver.fetchOfficialEpisodeGuide(
                        title = detail.item.title,
                        year = detail.year.ifBlank { detail.item.year }
                    )
                }.getOrNull()
                if (guide != null && guide.episodes.isNotEmpty()) {
                    val note = "Guía oficial (${guide.providerName}): ${guide.episodes.size} episodios · Auto-conexión al reproducir"
                    _selectedDetailState.value = UiState.Success(
                        detail.copy(
                            item = detail.item.copy(mediaType = MediaType.SERIES),
                            episodes = guide.episodes,
                            episodesSourceNote = note
                        )
                    )
                    _statusBanner.value = note
                } else {
                    _statusBanner.value = "No se encontró guía oficial en Cinemeta ni TVMaze para \"${detail.item.title}\"."
                }
            } finally {
                _isLoadingOfficialGuide.value = false
            }
        }
    }

    fun extractEpisodesFromInteractiveHtml(
        html: String,
        pageUrl: String,
        seriesTitle: String
    ): List<ExtractedEpisode> = extractor.extractEpisodesFromHtmlSnapshot(html, pageUrl, seriesTitle)

    fun importEpisodesFromInteractiveWeb(
        detail: ExtractedMediaDetail,
        importedEpisodes: List<ExtractedEpisode>
    ) {
        if (importedEpisodes.isEmpty()) {
            _statusBanner.value = "No se detectaron episodios en la vista web."
            return
        }
        val merged = (detail.episodes + importedEpisodes)
            .distinctBy { "${it.seasonNumber}_${it.episodeNumber}_${it.detailUrl}" }
            .sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
        val seasonCount = merged.map { it.seasonNumber }.distinct().size
        val note = "WebView interactivo: ${merged.size} episodios ($seasonCount temporada${if (seasonCount == 1) "" else "s"}) importados"
        _selectedDetailState.value = UiState.Success(
            detail.copy(
                item = detail.item.copy(mediaType = MediaType.SERIES),
                episodes = merged,
                episodesSourceNote = note
            )
        )
        _statusBanner.value = note
    }

    fun testDetailServers(detail: ExtractedMediaDetail) {
        if (_isTestingDetailServers.value || detail.streams.isEmpty()) return
        viewModelScope.launch {
            _isTestingDetailServers.value = true
            try {
                val results = ServerLiveDiagnostics.probeStreams(detail.streams, extractor.webFetcher)
                val map = results.associateBy { it.streamUrl }
                _detailServerDiagnostics.value = map
                val reordered = ServerLiveDiagnostics.sortStreamsByDiagnostics(detail.streams, map)
                val aliveCount = results.count {
                    it.status == com.streamnext.app.player.StreamDiagnosticStatus.LIVE_DIRECT ||
                        it.status == com.streamnext.app.player.StreamDiagnosticStatus.WEB_ONLY
                }
                val current = (_selectedDetailState.value as? UiState.Success)?.data
                if (current != null && current.item.detailUrl == detail.item.detailUrl) {
                    _selectedDetailState.value = UiState.Success(current.copy(streams = reordered))
                }
                _statusBanner.value = "Test vivo: $aliveCount de ${results.size} servidores activos (ordenados por rapidez)"
            } finally {
                _isTestingDetailServers.value = false
            }
        }
    }

    fun retryCurrentMediaDetail() {
        val current = lastOpenedDetailItem ?: (_selectedDetailState.value as? UiState.Success)?.data?.item ?: return
        extractor.clearHttpCachePreservingCookies()
        openMediaDetail(current)
    }

    fun diagnoseCurrentDetailWithAi(errorMessage: String) {
        val current = lastOpenedDetailItem ?: (_selectedDetailState.value as? UiState.Success)?.data?.item ?: return
        diagnoseDetailWithAi(
            item = current,
            errorMessage = errorMessage,
            isCaptchaChallenge = _detailChallengeRequest.value != null
        )
    }

    private fun resolvePlaybackResolutionPreference(): VideoResolutionPreference? = null

    /** Timestamp pendiente de un enlace compartido (streamnext://watch?t=…). */
    @Volatile private var pendingSharedStartMs: Long = 0L

    fun setPendingSharedStart(startAtSeconds: Long) {
        pendingSharedStartMs = startAtSeconds.coerceAtLeast(0L) * 1000L
    }

    private fun consumeSharedStart(fallbackMs: Long): Long {
        val pending = pendingSharedStartMs
        if (pending > 0L) {
            pendingSharedStartMs = 0L
            return pending
        }
        return fallbackMs.coerceAtLeast(0L)
    }

    /** Abre un enlace compartido: detalle + arranque en el segundo indicado. */
    fun openSharedWatchLink(link: com.streamnext.app.features.SharedWatchLink) {
        if (link.detailUrl.isBlank()) return
        setPendingSharedStart(link.startAtSeconds)
        openMediaDetail(
            CatalogMediaItem(
                id = link.detailUrl.hashCode().toUInt().toString(16),
                title = link.title.ifBlank { "Contenido compartido" },
                posterUrl = "",
                detailUrl = link.detailUrl,
                sourceId = "",
                sourceName = "Compartido",
                category = "Compartido"
            )
        )
    }

    fun playHostedMedia(hosted: HostedMediaItem, initialPositionMs: Long = 0L) {
        playMediaDirectly(
            item = hosted.toCatalogMediaItem(),
            initialPositionMs = consumeSharedStart(initialPositionMs)
        )
    }

    private suspend fun resolveCrossSourceAndImdbBackups(
        title: String,
        mediaType: MediaType,
        excludeSourceName: String = "",
        year: String = "",
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        hintUrls: List<String> = emptyList(),
        includeCrossSiteSearch: Boolean = true,
        stayStrictlyNative: Boolean = false,
        discardedUrls: Set<String> = emptySet()
    ): List<ExtractedStream> = coroutineScope {
        val searchConc = deviceProfile?.crossSiteSearchConcurrency ?: 3
        val extractConc = deviceProfile?.crossSiteExtractConcurrency ?: 2
        val maxSites = if (deviceProfile?.isLowEnd == true) 5 else 8
        val webAndAddonDeferred: kotlinx.coroutines.Deferred<List<ExtractedStream>>? = if (includeCrossSiteSearch) {
            async(Dispatchers.IO) {
                val webFailover = runCatching {
                    extractor.findCrossSourceStreams(
                        title = title,
                        mediaType = mediaType,
                        excludeSourceName = excludeSourceName,
                        activeSources = activeDescriptors.value,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        expectedYear = year,
                        searchAllPages = deviceProfile?.isLowEnd != true,
                        discardedUrls = discardedUrls,
                        maxSearchConcurrency = searchConc,
                        maxExtractConcurrency = extractConc,
                        maxMatchedSites = maxSites
                    )
                }.getOrDefault(emptyList())
                val addonFailover = runCatching {
                    externalAddonClient.findFailoverStreamsFromAddons(
                        title = title,
                        mediaType = mediaType,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber
                    )
                }.getOrDefault(emptyList())
                webFailover + addonFailover
            }
        } else null

        val imdbDeferred: kotlinx.coroutines.Deferred<List<ExtractedStream>>? = if (!stayStrictlyNative) {
            async(Dispatchers.IO) {
                val imdbId = UniversalImdbStreamProvider.extractImdbId(*hintUrls.toTypedArray())
                    ?: runCatching {
                        universalCatalogResolver.resolveImdbIdentity(
                            title = title,
                            mediaTypeHint = mediaType,
                            year = year
                        )?.imdbId
                    }.getOrNull()
                if (imdbId != null) {
                    if (seasonNumber != null && episodeNumber != null) {
                        UniversalImdbStreamProvider.buildEpisodeStreams(imdbId, seasonNumber, episodeNumber, title)
                    } else {
                        UniversalImdbStreamProvider.buildMovieStreams(imdbId, title)
                    }
                } else {
                    emptyList()
                }
            }
        } else null

        val crossStreams = webAndAddonDeferred?.await().orEmpty()
        val imdbStreams = imdbDeferred?.await().orEmpty()
        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(crossStreams + imdbStreams)
        com.streamnext.app.player.NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = ranked,
            mediaType = mediaType,
            discardedUrls = discardedUrls,
            preferDirectOnlyWhenAvailable = true
        ).acceptedStreams
    }

    private fun scheduleBackupStreamsEnrichment(session: ActivePlaybackSession) {
        if (session.isOfflinePlayback ||
            session.mediaType == MediaType.LIVE ||
            session.title.isBlank()
        ) {
            return
        }
        val isLowEnd = deviceProfile?.isLowEnd == true
        val directCount = session.streams.count { it.isDirectMedia }
        // En gama baja, si ya contamos con >= 3 servidores directos sanos, no saturar CPU/RAM con raspado extra inmediato
        if (isLowEnd && directCount >= 3) {
            return
        }
        val sessionDetailUrl = session.detailUrl
        val sessionEpisodeIdx = session.currentEpisodeIndex
        val sessionTitle = session.title
        viewModelScope.launch(Dispatchers.IO) {
            // Dar prioridad de red y CPU al primer frame de ExoPlayer antes de enriquecer respaldos
            kotlinx.coroutines.delay(if (isLowEnd) 1_400L else 700L)
            val activeAtStart = _activePlayback.value
            if (activeAtStart == null ||
                activeAtStart.detailUrl != sessionDetailUrl ||
                activeAtStart.currentEpisodeIndex != sessionEpisodeIdx ||
                activeAtStart.title != sessionTitle
            ) {
                return@launch
            }
            _activePlayback.value = activeAtStart.copy(
                isSearchingCrossSiteStreams = true,
                crossSiteDiscoveryNote = "Buscando respaldos..."
            )
            try {
                val activeEp = session.episodes.getOrNull(sessionEpisodeIdx)
                val parsedEp = if (activeEp != null) {
                    activeEp.seasonNumber to activeEp.episodeNumber
                } else {
                    parseSeasonEpisode(session.subtitle)
                }
                val backups = resolveCrossSourceAndImdbBackups(
                    title = session.title,
                    mediaType = session.mediaType,
                    excludeSourceName = session.sourceName,
                    year = session.year,
                    seasonNumber = parsedEp?.first,
                    episodeNumber = parsedEp?.second,
                    hintUrls = listOfNotNull(session.detailUrl, activeEp?.detailUrl),
                    includeCrossSiteSearch = true,
                    stayStrictlyNative = session.stayStrictlyNative
                )
                val current = _activePlayback.value ?: return@launch
                if (current.detailUrl != sessionDetailUrl ||
                    current.currentEpisodeIndex != sessionEpisodeIdx ||
                    current.title != sessionTitle
                ) {
                    return@launch
                }
                val existingUrls = current.streams.asSequence().map { it.url }.toHashSet()
                val extra = backups.filter { it.url !in existingUrls }
                val mergedStreams = when {
                    extra.isEmpty() -> current.streams
                    current.streams.none { it.isDirectMedia } && extra.any { it.isDirectMedia } -> {
                        val extraDirect = extra.filter { it.isDirectMedia }
                        val extraOther = extra.filterNot { it.isDirectMedia }
                        extraDirect + current.streams + extraOther
                    }
                    else -> current.streams + extra
                }
                val discoveryNote = if (extra.isNotEmpty()) {
                    "+${extra.size} servidores de respaldo"
                } else {
                    ""
                }
                _activePlayback.value = current.copy(
                    streams = mergedStreams,
                    isSearchingCrossSiteStreams = false,
                    crossSiteDiscoveryNote = discoveryNote
                )
            } catch (_: Throwable) {
                val current = _activePlayback.value
                if (current != null &&
                    current.detailUrl == sessionDetailUrl &&
                    current.currentEpisodeIndex == sessionEpisodeIdx &&
                    current.title == sessionTitle
                ) {
                    _activePlayback.value = current.copy(
                        isSearchingCrossSiteStreams = false,
                        crossSiteDiscoveryNote = ""
                    )
                }
            }
        }
    }

    /**
     * Resuelve y comienza a reproducir directamente la película o el primer episodio de la serie
     * sin requerir pasos manuales intermedios.
     */
    fun playMediaDirectly(
        item: CatalogMediaItem,
        initialPositionMs: Long = 0L,
        preferredEpisodeLabel: String = ""
    ) {
        val effectiveEpisodeHint = preferredEpisodeLabel
        recordSourceVisitForPrefetch(item.sourceId, item.sourceName)
        findHostedMediaForItem(item)?.let { hosted ->
            viewModelScope.launch {
                _isResolvingDirectPlay.value = true
                try {
                    val catalogItem = hosted.toCatalogMediaItem()
                    val isSeries = hosted.mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)
                    val hostedEpisodes = if (isSeries) {
                        repository.getHostedEpisodesOnce(currentUserId, hosted.id)
                            .getOrDefault(emptyList())
                            .map { it.toExtractedEpisode() }
                            .sortedWith(compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
                    } else {
                        emptyList()
                    }
                    val streams = buildHostedStreams(hosted)
                    val syntheticDetail = ExtractedMediaDetail(
                        item = catalogItem,
                        fullSynopsis = hosted.synopsis,
                        backdropUrl = hosted.posterUrl,
                        year = hosted.year,
                        genres = listOfNotNull(
                            hosted.qualityLabel.takeIf { it.isNotBlank() },
                            if (hosted.vidhideUrl.isNotBlank()) "VidHide Cloud" else "Mi Servidor"
                        ),
                        streams = streams,
                        episodes = hostedEpisodes
                    )
                    if (hostedEpisodes.isNotEmpty()) {
                        val targetEp = findMatchingEpisode(
                            episodes = hostedEpisodes,
                            episodeLabel = effectiveEpisodeHint,
                            fallbackDetailUrl = catalogItem.detailUrl
                        ) ?: hostedEpisodes.first()
                        playEpisodeInternal(
                            detail = syntheticDetail,
                            episode = targetEp,
                            initialPositionMs = consumeSharedStart(initialPositionMs)
                        )
                    } else if (streams.isNotEmpty()) {
                        streams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                        _isPlayerMinimized.value = false
                        val newSession = ActivePlaybackSession(
                            title = hosted.title,
                            subtitle = if (hosted.vidhideUrl.isNotBlank()) "Mi Servidor · VidHide" else "Mi Servidor Directo",
                            streams = streams,
                            initialStreamIndex = 0,
                            detailUrl = catalogItem.detailUrl,
                            posterUrl = hosted.posterUrl,
                            sourceName = PERSONAL_SERVER_SOURCE_NAME,
                            mediaType = MediaType.MOVIE,
                            useDesktopMode = true,
                            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
                            initialPositionMs = consumeSharedStart(initialPositionMs),
                            stayStrictlyNative = false
                        )
                        refreshedPlaybackKeys.clear()
                        _activePlayback.value = newSession
                        recordPlaybackToHistory(newSession)
                        scheduleBackupStreamsEnrichment(newSession)
                    } else {
                        _statusBanner.value = "Esta entrada de Mi Servidor aún no tiene un enlace de reproducción válido."
                    }
                } finally {
                    _isResolvingDirectPlay.value = false
                }
            }
            return
        }

        if (item.directStreamUrl.isNotBlank() && com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl(item.directStreamUrl)) {
            val directStream = ExtractedStream(
                label = com.streamnext.app.data.extractor.VideoStreamExtractor.streamLabelForUrl(
                    item.directStreamUrl,
                    "Directo"
                ),
                url = item.directStreamUrl,
                isDirectMedia = true,
                refererUrl = item.detailUrl
            )
            extractor.prewarmStream(directStream)
            _isPlayerMinimized.value = false
            val newSession = ActivePlaybackSession(
                title = item.title,
                subtitle = effectiveEpisodeHint.ifBlank { item.sourceName },
                streams = listOf(directStream),
                initialStreamIndex = 0,
                detailUrl = item.detailUrl,
                posterUrl = item.posterUrl,
                sourceName = item.sourceName,
                mediaType = item.mediaType,
                useDesktopMode = item.useDesktopMode,
                suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
                initialPositionMs = consumeSharedStart(initialPositionMs),
                year = item.year,
                stayStrictlyNative = false
            )
            refreshedPlaybackKeys.clear()
            _activePlayback.value = newSession
            recordPlaybackToHistory(newSession)
            scheduleBackupStreamsEnrichment(newSession)
            return
        }

        val directAddon = ExternalAddonManager.findByDescriptorSourceId(item.sourceId)
            ?: ExternalAddonClient.parseAddonDetailRef(item.detailUrl)?.let { ExternalAddonManager.findById(it.addonId) }
        if (directAddon != null) {
            viewModelScope.launch {
                _isResolvingDirectPlay.value = true
                try {
                    val detail = externalAddonClient.extractAddonDetail(directAddon, item)
                    if (detail.episodes.isNotEmpty()) {
                        val targetEp = findMatchingEpisode(
                            episodes = detail.episodes,
                            episodeLabel = effectiveEpisodeHint,
                            fallbackDetailUrl = item.detailUrl
                        ) ?: detail.episodes.first()
                        playEpisodeInternal(detail, targetEp, initialPositionMs = consumeSharedStart(initialPositionMs))
                    } else if (detail.streams.isNotEmpty()) {
                        launchSessionFromDetail(
                            detail = detail,
                            sortedEpisodes = detail.episodes,
                            baseStreams = detail.streams,
                            streamIndex = 0,
                            initialPositionMs = consumeSharedStart(initialPositionMs)
                        )
                    } else {
                        val parsedEp = parseSeasonEpisode(effectiveEpisodeHint)
                        val backups = resolveCrossSourceAndImdbBackups(
                            title = item.title,
                            mediaType = item.mediaType,
                            excludeSourceName = directAddon.name,
                            year = item.year,
                            seasonNumber = parsedEp?.first,
                            episodeNumber = parsedEp?.second,
                            hintUrls = listOf(item.detailUrl)
                        )
                        if (backups.isNotEmpty()) {
                            _statusBanner.value = "Conectando vía fuentes espejo e IMDb..."
                            launchSessionFromDetail(
                                detail = detail,
                                sortedEpisodes = detail.episodes,
                                baseStreams = backups,
                                streamIndex = 0,
                                initialPositionMs = consumeSharedStart(initialPositionMs)
                            )
                        } else {
                            _statusBanner.value = "El addon ${directAddon.name} no devolvió enlaces para ${item.title}."
                        }
                    }
                } catch (err: Throwable) {
                    val parsedEp = parseSeasonEpisode(effectiveEpisodeHint)
                    val backups = resolveCrossSourceAndImdbBackups(
                        title = item.title,
                        mediaType = item.mediaType,
                        excludeSourceName = directAddon.name,
                        year = item.year,
                        seasonNumber = parsedEp?.first,
                        episodeNumber = parsedEp?.second,
                        hintUrls = listOf(item.detailUrl)
                    )
                    if (backups.isNotEmpty()) {
                        _statusBanner.value = "Addon sin respuesta; conectado a fuente alternativa"
                        launchSessionFromDetail(
                            detail = ExtractedMediaDetail(
                                item = item,
                                fullSynopsis = item.synopsis,
                                backdropUrl = item.posterUrl,
                                year = item.year,
                                genres = emptyList(),
                                streams = backups,
                                episodes = emptyList()
                            ),
                            sortedEpisodes = emptyList(),
                            baseStreams = backups,
                            streamIndex = 0,
                            initialPositionMs = consumeSharedStart(initialPositionMs)
                        )
                    } else {
                        _statusBanner.value = formatPlaybackConnectionError(item.title, err)
                    }
                } finally {
                    _isResolvingDirectPlay.value = false
                }
            }
            return
        }

        viewModelScope.launch {
            _isResolvingDirectPlay.value = true
            val sourceDesc = resolveSourceDescriptor(item.sourceId)
            var detailResult = extractor.extractMediaDetail(item, sourceDesc)
            if (detailResult.isFailure && detailResult.exceptionOrNull() !is SiteChallengeException) {
                detailResult = extractor.extractMediaDetail(item, sourceDesc)
            }
            detailResult
                .onSuccess { detail ->
                    var resolvedDetail = detail
                    if (resolvedDetail.episodes.isEmpty() && looksLikeSeriesItem(resolvedDetail.item)) {
                        val recovered = runCatching {
                            extractor.recoverEpisodesFromAlternateSources(
                                item = resolvedDetail.item,
                                activeSources = activeDescriptors.value
                            )
                        }.getOrNull()
                        if (recovered != null && recovered.episodes.isNotEmpty()) {
                            resolvedDetail = resolvedDetail.copy(
                                episodes = recovered.episodes,
                                streams = VideoStreamExtractor.rankAndDeduplicateStreams(resolvedDetail.streams + recovered.streams),
                                episodesSourceNote = recovered.episodesSourceNote
                            )
                        }
                    }
                    val sortedEpisodes = resolvedDetail.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                    val normalizedDetail = resolvedDetail.copy(episodes = sortedEpisodes)
                    val usableStreams = normalizedDetail.streams.filterNot {
                        VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, normalizedDetail.item.detailUrl)
                    }
                    when {
                        sortedEpisodes.isNotEmpty() &&
                            (normalizedDetail.item.mediaType == MediaType.SERIES || usableStreams.isEmpty()) -> {
                            val targetEpisode = findMatchingEpisode(
                                episodes = sortedEpisodes,
                                episodeLabel = effectiveEpisodeHint,
                                fallbackDetailUrl = item.detailUrl
                            ) ?: sortedEpisodes.first()
                            playEpisodeInternal(
                                detail = normalizedDetail,
                                episode = targetEpisode,
                                initialPositionMs = consumeSharedStart(initialPositionMs)
                            )
                        }
                        usableStreams.isNotEmpty() -> {
                            // Arranque instantáneo estilo CineCalidad: abrir el reproductor de inmediato
                            // sin bloquear 3.8s esperando fuentes cruzadas; scheduleBackupStreamsEnrichment
                            // enriquece respaldos directos e IMDb en segundo plano.
                            launchSessionFromDetail(
                                detail = normalizedDetail.copy(streams = usableStreams),
                                sortedEpisodes = sortedEpisodes,
                                baseStreams = usableStreams,
                                streamIndex = 0,
                                initialPositionMs = consumeSharedStart(initialPositionMs)
                            )
                        }
                        else -> {
                            val parsedEp = parseSeasonEpisode(preferredEpisodeLabel)
                            val failoverStreams = resolveCrossSourceAndImdbBackups(
                                title = normalizedDetail.item.title,
                                mediaType = normalizedDetail.item.mediaType,
                                excludeSourceName = normalizedDetail.item.sourceName,
                                year = normalizedDetail.year.ifBlank { item.year },
                                seasonNumber = parsedEp?.first,
                                episodeNumber = parsedEp?.second,
                                hintUrls = listOf(normalizedDetail.item.detailUrl, normalizedDetail.episodesSourceNote)
                            )
                            if (failoverStreams.isNotEmpty()) {
                                _statusBanner.value = "Conectado automáticamente a fuente espejo / IMDb"
                                launchSessionFromDetail(
                                    detail = normalizedDetail,
                                    sortedEpisodes = sortedEpisodes,
                                    baseStreams = failoverStreams,
                                    streamIndex = 0,
                                    initialPositionMs = consumeSharedStart(initialPositionMs)
                                )
                            } else if (normalizedDetail.item.detailUrl.startsWith("http", ignoreCase = true)) {
                                launchOpenWebSnifferPlayback(
                                    item = normalizedDetail.item,
                                    posterUrl = normalizedDetail.posterUrlOrFallback(item),
                                    initialPositionMs = consumeSharedStart(initialPositionMs),
                                    episodeLabel = preferredEpisodeLabel
                                )
                            } else {
                                playFromDetail(normalizedDetail, 0, initialPositionMs = consumeSharedStart(initialPositionMs))
                            }
                        }
                    }
                    _isResolvingDirectPlay.value = false
                }
                .onFailure { err ->
                    val allowAutoJump = err !is SiteChallengeException ||
                        com.streamnext.app.core.ProtectionShieldManager.stateFlow.value.antiRecaptchaAutoJump
                    val parsedEp = parseSeasonEpisode(preferredEpisodeLabel)
                    val failoverStreams = if (allowAutoJump) {
                        resolveCrossSourceAndImdbBackups(
                            title = item.title,
                            mediaType = item.mediaType,
                            excludeSourceName = item.sourceName,
                            year = item.year,
                            seasonNumber = parsedEp?.first,
                            episodeNumber = parsedEp?.second,
                            hintUrls = listOf(item.detailUrl)
                        )
                    } else emptyList()
                    _isResolvingDirectPlay.value = false
                    if (failoverStreams.isNotEmpty()) {
                        if (err is SiteChallengeException) {
                            com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                        }
                        _statusBanner.value = if (err is SiteChallengeException) {
                            "Anti-reCAPTCHA: ${item.sourceName.ifBlank { "Fuente" }} omitida · conectado a espejo limpio"
                        } else {
                            "${item.sourceName.ifBlank { "Fuente" }} sin conexión; cambiando a fuente alternativa..."
                        }
                        launchSessionFromDetail(
                            detail = ExtractedMediaDetail(
                                item = item,
                                fullSynopsis = item.synopsis,
                                backdropUrl = item.posterUrl,
                                year = item.year,
                                genres = emptyList(),
                                streams = failoverStreams,
                                episodes = emptyList()
                            ),
                            sortedEpisodes = emptyList(),
                            baseStreams = failoverStreams,
                            streamIndex = 0,
                            initialPositionMs = consumeSharedStart(initialPositionMs)
                        )
                        return@onFailure
                    }
                    val isCustomSite = sourceDesc?.isCustom == true ||
                        item.sourceId.startsWith("custom_", ignoreCase = true)
                    val safeDetailUrl = com.streamnext.app.data.extractor.MediaUrlSanitizer.sanitizeMediaUrl(item.detailUrl)
                    if (err is SiteChallengeException && !isCustomSite) {
                        val req = SiteVerificationRequest(
                            sourceId = item.sourceId.ifBlank { err.host },
                            sourceName = item.sourceName.ifBlank { err.host },
                            url = err.challengeUrl.ifBlank { safeDetailUrl },
                            isRecaptcha = err.isRecaptcha,
                            retryAction = SiteVerificationRetryAction.MediaDetail(item)
                        )
                        registerChallengeProvider(req)
                        openSiteVerification(req)
                        return@onFailure
                    }
                    val isHardGone = err is HttpStatusException && (err.code == 404 || err.code == 410)
                    if (safeDetailUrl.startsWith("http", ignoreCase = true) && (isCustomSite || !isHardGone)) {
                        launchOpenWebSnifferPlayback(
                            item = item.copy(detailUrl = safeDetailUrl),
                            posterUrl = item.posterUrl,
                            initialPositionMs = consumeSharedStart(initialPositionMs),
                            episodeLabel = preferredEpisodeLabel
                        )
                    } else {
                        _statusBanner.value = formatPlaybackConnectionError(item.title, err)
                    }
                }
        }
    }

    private fun ExtractedMediaDetail.posterUrlOrFallback(fallback: CatalogMediaItem): String {
        return item.posterUrl.ifBlank { fallback.posterUrl }
    }

    private fun launchOpenWebSnifferPlayback(
        item: CatalogMediaItem,
        posterUrl: String,
        initialPositionMs: Long = 0L,
        episodeLabel: String = ""
    ) {
        val safeUrl = com.streamnext.app.data.extractor.MediaUrlSanitizer.sanitizeMediaUrl(item.detailUrl)
            .ifBlank { item.detailUrl }
        val snifferStream = ExtractedStream(
            label = "${item.sourceName.ifBlank { "Web abierta" }} · Extractor Nativo",
            url = safeUrl,
            isDirectMedia = false,
            refererUrl = safeUrl,
            customHeaders = mapOf("X-Allow-Direct-Page" to "1")
        )
        _isPlayerMinimized.value = false
        val newSession = ActivePlaybackSession(
            title = item.title,
            subtitle = episodeLabel.ifBlank { item.sourceName },
            streams = listOf(snifferStream),
            initialStreamIndex = 0,
            detailUrl = safeUrl,
            posterUrl = posterUrl,
            sourceName = item.sourceName,
            mediaType = item.mediaType,
            useDesktopMode = item.useDesktopMode,
            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
            initialPositionMs = consumeSharedStart(initialPositionMs),
            year = item.year,
            stayStrictlyNative = false
        )
        refreshedPlaybackKeys.clear()
        _activePlayback.value = newSession
        recordPlaybackToHistory(newSession)
        scheduleBackupStreamsEnrichment(newSession)
    }

    fun openMediaDetailFromBookmark(bookmark: ContentBookmark) {
        recordBookmarkOpened(bookmark.id)
        val syntheticItem = CatalogMediaItem(
            id = "bm_${bookmark.id}",
            title = bookmark.title,
            posterUrl = bookmark.posterUrl,
            detailUrl = bookmark.url,
            directStreamUrl = if (bookmark.url.lowercase().let {
                    it.endsWith(".mp4") || it.endsWith(".m3u8") || it.endsWith(".webm")
                }
            ) bookmark.url else "",
            sourceId = "",
            sourceName = bookmark.sourceName,
            category = bookmark.category,
            mediaType = MediaType.fromWire(bookmark.mediaType),
            synopsis = bookmark.notes
        )
        openMediaDetail(syntheticItem)
    }

    fun closeMediaDetail() {
        _selectedDetailState.value = null
        _detailChallengeRequest.value = null
        _playbackAiState.value = PlaybackAiUiState.Idle
    }

    private fun withDirectPageSnifferFallback(
        streams: List<ExtractedStream>,
        pageUrl: String,
        refererUrl: String,
        sourceName: String
    ): List<ExtractedStream> {
        if (!pageUrl.startsWith("http", ignoreCase = true) ||
            com.streamnext.app.data.extractor.VideoStreamExtractor.isDirectVideoUrl(pageUrl) ||
            streams.isNotEmpty()
        ) {
            return streams
        }
        return listOf(
            ExtractedStream(
                label = "${sourceName.ifBlank { "Web" }} · Auto Web",
                url = pageUrl,
                isDirectMedia = false,
                refererUrl = refererUrl.ifBlank { pageUrl },
                customHeaders = mapOf("X-Allow-Direct-Page" to "1")
            )
        )
    }

    fun playFromDetail(detail: ExtractedMediaDetail, streamIndex: Int = 0, initialPositionMs: Long = 0L) {
        val sortedEpisodes = detail.episodes.sortedWith(
            compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
        )
        val requestedRaw = detail.streams.getOrNull(streamIndex)
        val filteredStreams = detail.streams.filterNot {
            com.streamnext.app.data.extractor.VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, detail.item.detailUrl)
        }
        val baseStreams = if (requestedRaw != null &&
            com.streamnext.app.data.extractor.MediaUrlSanitizer.isValidPlayableUri(requestedRaw.url) &&
            filteredStreams.none { it.url == requestedRaw.url }
        ) {
            val preservedRequested = requestedRaw.copy(
                customHeaders = requestedRaw.customHeaders + ("X-Allow-Direct-Page" to "1")
            )
            listOf(preservedRequested) + filteredStreams
        } else {
            filteredStreams
        }
        if (baseStreams.isEmpty()) {
            if (sortedEpisodes.isNotEmpty()) {
                viewModelScope.launch {
                    _isResolvingEpisode.value = true
                    try {
                        playEpisodeInternal(detail, sortedEpisodes.first(), initialPositionMs = consumeSharedStart(initialPositionMs))
                    } finally {
                        _isResolvingEpisode.value = false
                    }
                }
                return
            }
            viewModelScope.launch {
                _isResolvingDirectPlay.value = true
                try {
                    val failoverStreams = resolveCrossSourceAndImdbBackups(
                        title = detail.item.title,
                        mediaType = detail.item.mediaType,
                        excludeSourceName = detail.item.sourceName,
                        year = detail.year.ifBlank { detail.item.year },
                        hintUrls = listOf(detail.item.detailUrl, detail.episodesSourceNote)
                    )
                    if (failoverStreams.isNotEmpty()) {
                        _statusBanner.value = "Conectando vía fuentes espejo / IMDb..."
                        launchSessionFromDetail(detail, sortedEpisodes, failoverStreams, 0, initialPositionMs)
                    } else if (detail.item.detailUrl.startsWith("http", ignoreCase = true)) {
                        launchOpenWebSnifferPlayback(detail.item, detail.item.posterUrl, initialPositionMs = consumeSharedStart(initialPositionMs))
                    } else {
                        _statusBanner.value = "No se encontraron servidores de video reproducibles para ${detail.item.title}."
                    }
                } finally {
                    _isResolvingDirectPlay.value = false
                }
            }
            return
        }
        val mappedStreamIndex = requestedRaw?.url?.let { reqUrl ->
            baseStreams.indexOfFirst { it.url == reqUrl }.takeIf { it >= 0 }
        } ?: streamIndex.coerceIn(0, baseStreams.lastIndex)
        val chosenRaw = baseStreams.getOrNull(mappedStreamIndex) ?: baseStreams.first()
        if (!chosenRaw.isDirectMedia && VidHideHostingService.isVidHideUrl(chosenRaw.url)) {
            viewModelScope.launch {
                _isResolvingDirectPlay.value = true
                try {
                    val prioritized = listOf(chosenRaw) + baseStreams.filter { it.url != chosenRaw.url }
                    val resolved = resolveVidHideStreamsIfNeeded(prioritized, detail.item.detailUrl)
                    launchSessionFromDetail(detail, sortedEpisodes, resolved, 0, initialPositionMs)
                } finally {
                    _isResolvingDirectPlay.value = false
                }
            }
            return
        }
        // Arranque instantáneo estilo CineCalidad: no bloquear 3.8s buscando espejos antes de abrir el reproductor;
        // launchSessionFromDetail precalienta el servidor y enriquece respaldos en segundo plano.
        launchSessionFromDetail(detail, sortedEpisodes, baseStreams, mappedStreamIndex, initialPositionMs)
    }

    private fun launchSessionFromDetail(
        detail: ExtractedMediaDetail,
        sortedEpisodes: List<ExtractedEpisode>,
        baseStreams: List<ExtractedStream>,
        streamIndex: Int,
        initialPositionMs: Long
    ) {
        val requestedStream = baseStreams.getOrNull(streamIndex)
        val requestedUrl = requestedStream?.url
        val sanitizedRequestedUrl = requestedUrl?.let { com.streamnext.app.data.extractor.MediaUrlSanitizer.sanitizeMediaUrl(it) }
        val filteredBase = com.streamnext.app.player.NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = baseStreams,
            mediaType = detail.item.mediaType,
            preferDirectOnlyWhenAvailable = true
        ).acceptedStreams.ifEmpty { baseStreams }
        val baseWithRequested = if (requestedStream != null &&
            !sanitizedRequestedUrl.isNullOrBlank() &&
            com.streamnext.app.data.extractor.MediaUrlSanitizer.isValidPlayableUri(sanitizedRequestedUrl) &&
            filteredBase.none { it.url == requestedUrl || it.url == sanitizedRequestedUrl }
        ) {
            listOf(requestedStream.copy(url = sanitizedRequestedUrl)) + filteredBase
        } else {
            filteredBase
        }
        val streams = withDirectPageSnifferFallback(
            streams = baseWithRequested,
            pageUrl = detail.item.detailUrl,
            refererUrl = detail.item.detailUrl,
            sourceName = detail.item.sourceName
        )
        val selectedIndex = if (!requestedUrl.isNullOrBlank()) {
            streams.indexOfFirst { it.url == requestedUrl || it.url == sanitizedRequestedUrl }
                .takeIf { it >= 0 }
                ?: streamIndex.coerceIn(0, streams.lastIndex)
        } else {
            streamIndex.coerceIn(0, streams.lastIndex)
        }
        extractor.prewarmStream(streams[selectedIndex])
        streams.asSequence()
            .filterIndexed { idx, s -> idx != selectedIndex && s.isDirectMedia }
            .take(1)
            .forEach { extractor.prewarmStream(it) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { LocalStreamProxyServer.shared.ensureStarted() }
        }
        _isPlayerMinimized.value = false
        _playbackAiState.value = PlaybackAiUiState.Idle
        val newSession = ActivePlaybackSession(
            title = detail.item.title,
            subtitle = detail.item.sourceName,
            streams = streams,
            initialStreamIndex = selectedIndex,
            detailUrl = detail.item.detailUrl,
            posterUrl = detail.item.posterUrl,
            sourceName = detail.item.sourceName,
            mediaType = detail.item.mediaType,
            episodes = sortedEpisodes,
            currentEpisodeIndex = -1,
            useDesktopMode = detail.item.useDesktopMode,
            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
            initialPositionMs = consumeSharedStart(initialPositionMs),
            year = detail.year.ifBlank { detail.item.year },
            stayStrictlyNative = false
        )
        refreshedPlaybackKeys.clear()
        _activePlayback.value = newSession
        recordPlaybackToHistory(newSession)
        scheduleBackupStreamsEnrichment(newSession)
    }

    fun playEpisode(detail: ExtractedMediaDetail, episode: ExtractedEpisode, initialPositionMs: Long = 0L) {
        viewModelScope.launch {
            _isResolvingEpisode.value = true
            playEpisodeInternal(detail, episode, initialPositionMs = consumeSharedStart(initialPositionMs))
            _isResolvingEpisode.value = false
        }
    }

    private suspend fun playEpisodeInternal(
        detail: ExtractedMediaDetail,
        episode: ExtractedEpisode,
        initialPositionMs: Long = 0L
    ) {
        val sortedEpisodes = detail.episodes.sortedWith(
            compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
        )
        val epIdx = sortedEpisodes.indexOfFirst {
            it.seasonNumber == episode.seasonNumber &&
                it.episodeNumber == episode.episodeNumber &&
                it.detailUrl == episode.detailUrl &&
                it.directStreamUrl == episode.directStreamUrl
        }.takeIf { it >= 0 } ?: 0

        val epUrl = episode.detailUrl.ifBlank { detail.item.detailUrl }
        val isGuideEpisode = SeriesMetadataGuideResolver.isGuideEpisodeUrl(epUrl)
        val fastEpStreams = if (isGuideEpisode) emptyList() else resolveEpisodeFastDirectOrVidHide(episode, epUrl, detail.item.sourceName)
        var episodeResult: Result<List<ExtractedStream>> = when {
            isGuideEpisode -> Result.success(emptyList())
            ExternalAddonClient.isAddonDetailRef(epUrl) -> {
                runCatching { externalAddonClient.extractAddonStreamsForRef(epUrl) }
            }
            fastEpStreams.isNotEmpty() -> {
                Result.success(fastEpStreams)
            }
            else -> {
                extractor.extractEpisodeStreams(
                    episode = episode,
                    refererUrl = detail.item.detailUrl,
                    useDesktopMode = detail.item.useDesktopMode
                )
            }
        }
        var streams = episodeResult.getOrDefault(emptyList()).filterNot {
            com.streamnext.app.data.extractor.VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
        }
        if (streams.isEmpty() && !isGuideEpisode && !ExternalAddonClient.isAddonDetailRef(epUrl) && episodeResult.exceptionOrNull() !is SiteChallengeException) {
            episodeResult = extractor.extractEpisodeStreams(
                episode = episode,
                refererUrl = detail.item.detailUrl,
                useDesktopMode = detail.item.useDesktopMode
            )
            streams = episodeResult.getOrDefault(emptyList()).filterNot {
                com.streamnext.app.data.extractor.VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
            }
        }

        val resolvedImdbId = UniversalImdbStreamProvider.extractImdbId(
            epUrl,
            detail.item.detailUrl,
            detail.episodesSourceNote
        ) ?: runCatching {
            universalCatalogResolver.resolveImdbIdentity(
                title = detail.item.title,
                mediaTypeHint = MediaType.SERIES,
                year = detail.year.ifBlank { detail.item.year }
            )?.imdbId
        }.getOrNull()
        val universalEpisodeStreams = if (resolvedImdbId != null) {
            UniversalImdbStreamProvider.buildEpisodeStreams(
                imdbId = resolvedImdbId,
                season = episode.seasonNumber,
                episode = episode.episodeNumber,
                title = detail.item.title
            )
        } else {
            emptyList()
        }

        if (streams.isEmpty()) {
            val err = episodeResult.exceptionOrNull()
            val allowAutoJump = isGuideEpisode || err !is SiteChallengeException ||
                com.streamnext.app.core.ProtectionShieldManager.stateFlow.value.antiRecaptchaAutoJump
            val failoverStreams = if (allowAutoJump) {
                val webFailover = runCatching {
                    extractor.findCrossSourceStreams(
                        title = detail.item.title,
                        mediaType = MediaType.SERIES,
                        excludeSourceName = if (isGuideEpisode) "" else detail.item.sourceName,
                        activeSources = activeDescriptors.value,
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.episodeNumber,
                        expectedYear = detail.year.ifBlank { detail.item.year }
                    )
                }.getOrDefault(emptyList())
                val addonFailover = if (webFailover.isEmpty()) {
                    runCatching {
                        externalAddonClient.findFailoverStreamsFromAddons(
                            title = detail.item.title,
                            mediaType = MediaType.SERIES,
                            seasonNumber = episode.seasonNumber,
                            episodeNumber = episode.episodeNumber
                        )
                    }.getOrDefault(emptyList())
                } else emptyList()
                webFailover + addonFailover
            } else emptyList()
            if (failoverStreams.isNotEmpty()) {
                if (err is SiteChallengeException) {
                    com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                }
                _statusBanner.value = when {
                    isGuideEpisode -> "Guía oficial · T${episode.seasonNumber}·E${episode.episodeNumber} conectado en vivo"
                    err is SiteChallengeException -> "Anti-reCAPTCHA · Episodio conectado desde espejo limpio"
                    else -> "Episodio conectado vía fuente espejo automática"
                }
                val seenUrls = failoverStreams.map { it.url }.toHashSet()
                streams = failoverStreams + universalEpisodeStreams.filter { it.url !in seenUrls }
            } else if (universalEpisodeStreams.isNotEmpty()) {
                if (err is SiteChallengeException) {
                    com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                }
                _statusBanner.value = "T${episode.seasonNumber}·E${episode.episodeNumber} conectado vía Servidores Universales IMDb"
                streams = universalEpisodeStreams
            } else if (err is SiteChallengeException &&
                resolveSourceDescriptor(detail.item.sourceId)?.isCustom != true &&
                !detail.item.sourceId.startsWith("custom_", ignoreCase = true)
            ) {
                val req = SiteVerificationRequest(
                    sourceId = detail.item.sourceId.ifBlank { err.host },
                    sourceName = detail.item.sourceName.ifBlank { err.host },
                    url = err.challengeUrl.ifBlank { epUrl },
                    isRecaptcha = err.isRecaptcha,
                    retryAction = SiteVerificationRetryAction.EpisodePlay(
                        detail = detail,
                        episode = episode,
                        initialPositionMs = consumeSharedStart(initialPositionMs)
                    )
                )
                registerChallengeProvider(req)
                openSiteVerification(req)
                return
            } else {
                val isCustomSite = resolveSourceDescriptor(detail.item.sourceId)?.isCustom == true ||
                    detail.item.sourceId.startsWith("custom_", ignoreCase = true)
                val isHardNotFound = err is HttpStatusException && (err.code == 404 || err.code == 410)
                val fallbackWebUrl = when {
                    !isGuideEpisode && epUrl.startsWith("http", ignoreCase = true) -> epUrl
                    detail.item.detailUrl.startsWith("http", ignoreCase = true) -> detail.item.detailUrl
                    else -> ""
                }
                if ((isCustomSite || !isHardNotFound) && fallbackWebUrl.isNotBlank()) {
                    streams = listOf(
                        ExtractedStream(
                            label = "${detail.item.sourceName.ifBlank { "Servidor" }} · Extractor Nativo",
                            url = fallbackWebUrl,
                            isDirectMedia = false,
                            refererUrl = detail.item.detailUrl,
                            customHeaders = mapOf("X-Allow-Direct-Page" to "1")
                        )
                    )
                } else {
                    _statusBanner.value = if (err != null) {
                        formatPlaybackConnectionError("${detail.item.title} T${episode.seasonNumber}·E${episode.episodeNumber}", err)
                    } else {
                        "No se encontraron servidores de video para T${episode.seasonNumber}·E${episode.episodeNumber}."
                    }
                    return
                }
            }
        } else {
            val safeFallbackUrl = if (isGuideEpisode) detail.item.detailUrl else epUrl
            val withFallback = withDirectPageSnifferFallback(
                streams = streams,
                pageUrl = safeFallbackUrl,
                refererUrl = detail.item.detailUrl,
                sourceName = detail.item.sourceName
            )
            // Arranque instantáneo estilo CineCalidad para episodios: sin espera bloqueante de 3.8s;
            // scheduleBackupStreamsEnrichment enriquece servidores espejo e IMDb en segundo plano.
            val seenUrls = withFallback.map { it.url }.toHashSet()
            streams = withFallback + universalEpisodeStreams.filter { it.url !in seenUrls }
        }

        val filteredEpStreams = com.streamnext.app.player.NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = streams,
            mediaType = MediaType.SERIES,
            preferDirectOnlyWhenAvailable = true
        ).acceptedStreams.ifEmpty { streams }
        extractor.prewarmStream(filteredEpStreams.first())
        filteredEpStreams.drop(1).firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { LocalStreamProxyServer.shared.ensureStarted() }
        }
        _isPlayerMinimized.value = false
        val formattedEpLabel = formatSeriesEpisodeLabel(episode)
        val newSession = ActivePlaybackSession(
            title = detail.item.title,
            subtitle = formattedEpLabel,
            streams = filteredEpStreams,
            initialStreamIndex = 0,
            detailUrl = epUrl,
            posterUrl = detail.item.posterUrl,
            sourceName = detail.item.sourceName,
            mediaType = MediaType.SERIES,
            episodes = sortedEpisodes,
            currentEpisodeIndex = epIdx,
            useDesktopMode = detail.item.useDesktopMode,
            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
            initialPositionMs = consumeSharedStart(initialPositionMs),
            year = detail.year.ifBlank { detail.item.year },
            stayStrictlyNative = false
        )
        refreshedPlaybackKeys.clear()
        _activePlayback.value = newSession
        recordPlaybackToHistory(newSession)
        scheduleBackupStreamsEnrichment(newSession)
        // Mientras se ve este episodio, dejar en cola el siguiente (opt-in).
        maybeAutoDownloadNextEpisode(detail, sortedEpisodes, epIdx)

        if (canPrefetchStreamMetadata()) {
            sortedEpisodes.getOrNull(epIdx + 1)?.let { nextEpisode ->
                viewModelScope.launch(Dispatchers.IO) {
                    prefetchSemaphore.withPermit {
                        if (!canPrefetchStreamMetadata()) return@withPermit
                        extractor.prefetchEpisodeStreams(
                            episode = nextEpisode,
                            refererUrl = detail.item.detailUrl,
                            useDesktopMode = detail.item.useDesktopMode
                        )
                        StreamMetadataPrefetchManager.recordPrefetchCompleted(detail.item.sourceName)
                    }
                }
            }
        }
    }

    fun playNextEpisodeInSession() {
        val session = _activePlayback.value ?: return
        val nextEp = session.nextEpisode ?: return
        val nextIdx = session.currentEpisodeIndex + 1

        if (session.isOfflinePlayback) {
            val match = offlineDownloadsState.value.firstOrNull {
                it.seriesTitle.equals(session.title, ignoreCase = true) &&
                    it.seasonNumber == nextEp.seasonNumber &&
                    it.episodeNumber == nextEp.episodeNumber &&
                    it.statusEnum() == com.streamnext.app.data.model.OfflineDownloadStatus.COMPLETED
            }
            if (match != null) {
                playOfflineDownload(match)
            }
            return
        }

        viewModelScope.launch {
            _isResolvingEpisode.value = true
            val epUrl = nextEp.detailUrl.ifBlank { session.detailUrl }
            val fastEpStreams = resolveEpisodeFastDirectOrVidHide(nextEp, epUrl, session.sourceName)
            var episodeResult = if (fastEpStreams.isNotEmpty()) {
                Result.success(fastEpStreams)
            } else {
                extractor.extractEpisodeStreams(
                    episode = nextEp,
                    refererUrl = session.detailUrl,
                    useDesktopMode = session.useDesktopMode
                )
            }
            var streams = episodeResult.getOrDefault(emptyList()).filterNot {
                VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
            }
            if (streams.isEmpty() && episodeResult.exceptionOrNull() !is SiteChallengeException) {
                episodeResult = extractor.extractEpisodeStreams(
                    episode = nextEp,
                    refererUrl = session.detailUrl,
                    useDesktopMode = session.useDesktopMode
                )
                streams = episodeResult.getOrDefault(emptyList()).filterNot {
                    VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
                }
            }
            if (streams.isEmpty()) {
                val err = episodeResult.exceptionOrNull()
                val allowAutoJump = err !is SiteChallengeException ||
                    com.streamnext.app.core.ProtectionShieldManager.stateFlow.value.antiRecaptchaAutoJump
                if (allowAutoJump) {
                    val webFailover = runCatching {
                        extractor.findCrossSourceStreams(
                            title = session.title,
                            mediaType = MediaType.SERIES,
                            excludeSourceName = session.sourceName,
                            activeSources = activeDescriptors.value,
                            seasonNumber = nextEp.seasonNumber,
                            episodeNumber = nextEp.episodeNumber,
                            expectedYear = session.year
                        )
                    }.getOrDefault(emptyList())
                    val addonFailover = if (webFailover.isEmpty()) {
                        runCatching {
                            externalAddonClient.findFailoverStreamsFromAddons(
                                title = session.title,
                                mediaType = MediaType.SERIES,
                                seasonNumber = nextEp.seasonNumber,
                                episodeNumber = nextEp.episodeNumber
                            )
                        }.getOrDefault(emptyList())
                    } else emptyList()
                    streams = webFailover + addonFailover
                    if (streams.isNotEmpty()) {
                        if (err is SiteChallengeException) {
                            com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                        }
                        _statusBanner.value = if (err is SiteChallengeException) {
                            "Anti-reCAPTCHA · Siguiente episodio desde espejo limpio"
                        } else {
                            "Siguiente episodio conectado vía fuente espejo"
                        }
                    }
                }
            }
            _isResolvingEpisode.value = false
            val nextImdbId = UniversalImdbStreamProvider.extractImdbId(epUrl, session.detailUrl)
                ?: runCatching {
                    universalCatalogResolver.resolveImdbIdentity(
                        title = session.title,
                        mediaTypeHint = MediaType.SERIES,
                        year = session.year
                    )?.imdbId
                }.getOrNull()
            val universalNextEpStreams = if (nextImdbId != null) {
                UniversalImdbStreamProvider.buildEpisodeStreams(
                    imdbId = nextImdbId,
                    season = nextEp.seasonNumber,
                    episode = nextEp.episodeNumber,
                    title = session.title
                )
            } else emptyList()

            if (streams.isEmpty()) {
                val err = episodeResult.exceptionOrNull()
                if (universalNextEpStreams.isNotEmpty()) {
                    streams = universalNextEpStreams
                    _statusBanner.value = "T${nextEp.seasonNumber}·E${nextEp.episodeNumber} conectado vía Servidores Universales IMDb"
                } else if (err is SiteChallengeException) {
                    val req = SiteVerificationRequest(
                        sourceId = err.host.ifBlank { session.sourceName },
                        sourceName = session.sourceName.ifBlank { err.host },
                        url = err.challengeUrl.ifBlank { epUrl },
                        isRecaptcha = err.isRecaptcha,
                        retryAction = SiteVerificationRetryAction.SessionEpisodePlay(nextEp, nextIdx)
                    )
                    registerChallengeProvider(req)
                    openSiteVerification(req)
                    return@launch
                } else {
                    val isHardNotFound = err is HttpStatusException && (err.code == 404 || err.code == 410)
                    if (!isHardNotFound && epUrl.startsWith("http", ignoreCase = true)) {
                        streams = listOf(
                            ExtractedStream(
                                label = "${session.sourceName.ifBlank { "Servidor" }} · Auto Web",
                                url = epUrl,
                                isDirectMedia = false,
                                refererUrl = session.detailUrl,
                                customHeaders = mapOf("X-Allow-Direct-Page" to "1")
                            )
                        )
                    } else {
                        _statusBanner.value = if (err != null) {
                            formatPlaybackConnectionError("${session.title} T${nextEp.seasonNumber}·E${nextEp.episodeNumber}", err)
                        } else {
                            "No se encontraron servidores de video para T${nextEp.seasonNumber}·E${nextEp.episodeNumber}."
                        }
                        return@launch
                    }
                }
            } else {
                val withFallback = withDirectPageSnifferFallback(
                    streams = streams,
                    pageUrl = epUrl,
                    refererUrl = session.detailUrl,
                    sourceName = session.sourceName
                )
                val seen = withFallback.map { it.url }.toHashSet()
                streams = withFallback + universalNextEpStreams.filter { it.url !in seen }
            }
            extractor.prewarmStream(streams.first())
            val updatedSession = session.copy(
                subtitle = formatSeriesEpisodeLabel(nextEp),
                streams = streams,
                initialStreamIndex = 0,
                detailUrl = epUrl,
                currentEpisodeIndex = nextIdx,
                initialPositionMs = 0L,
                hasAttemptedRefresh = false
            )
            refreshedPlaybackKeys.clear()
            _activePlayback.value = updatedSession
            recordPlaybackToHistory(updatedSession)
            scheduleBackupStreamsEnrichment(updatedSession)

            if (canPrefetchStreamMetadata()) {
                session.episodes.getOrNull(nextIdx + 1)?.let { upcomingEp ->
                    viewModelScope.launch(Dispatchers.IO) {
                        prefetchSemaphore.withPermit {
                            if (!canPrefetchStreamMetadata()) return@withPermit
                            extractor.prefetchEpisodeStreams(
                                episode = upcomingEp,
                                refererUrl = epUrl,
                                useDesktopMode = session.useDesktopMode
                            )
                            StreamMetadataPrefetchManager.recordPrefetchCompleted(session.sourceName)
                        }
                    }
                }
            }
        }
    }

    fun playSpecificEpisodeInSession(episode: ExtractedEpisode, episodeIndex: Int) {
        val session = _activePlayback.value ?: return
        if (session.isOfflinePlayback) {
            val match = offlineDownloadsState.value.firstOrNull {
                it.seriesTitle.equals(session.title, ignoreCase = true) &&
                    it.seasonNumber == episode.seasonNumber &&
                    it.episodeNumber == episode.episodeNumber &&
                    it.statusEnum() == com.streamnext.app.data.model.OfflineDownloadStatus.COMPLETED
            }
            if (match != null) {
                playOfflineDownload(match)
            }
            return
        }

        viewModelScope.launch {
            _isResolvingEpisode.value = true
            val epUrl = episode.detailUrl.ifBlank { session.detailUrl }
            val fastEpStreams = resolveEpisodeFastDirectOrVidHide(episode, epUrl, session.sourceName)
            var episodeResult = if (fastEpStreams.isNotEmpty()) {
                Result.success(fastEpStreams)
            } else {
                extractor.extractEpisodeStreams(
                    episode = episode,
                    refererUrl = session.detailUrl,
                    useDesktopMode = session.useDesktopMode
                )
            }
            var streams = episodeResult.getOrDefault(emptyList()).filterNot {
                VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
            }
            if (streams.isEmpty() && episodeResult.exceptionOrNull() !is SiteChallengeException) {
                episodeResult = extractor.extractEpisodeStreams(
                    episode = episode,
                    refererUrl = session.detailUrl,
                    useDesktopMode = session.useDesktopMode
                )
                streams = episodeResult.getOrDefault(emptyList()).filterNot {
                    VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, epUrl)
                }
            }
            if (streams.isEmpty()) {
                val err = episodeResult.exceptionOrNull()
                val allowAutoJump = err !is SiteChallengeException ||
                    com.streamnext.app.core.ProtectionShieldManager.stateFlow.value.antiRecaptchaAutoJump
                if (allowAutoJump) {
                    val webFailover = runCatching {
                        extractor.findCrossSourceStreams(
                            title = session.title,
                            mediaType = MediaType.SERIES,
                            excludeSourceName = session.sourceName,
                            activeSources = activeDescriptors.value,
                            seasonNumber = episode.seasonNumber,
                            episodeNumber = episode.episodeNumber,
                            expectedYear = session.year
                        )
                    }.getOrDefault(emptyList())
                    val addonFailover = if (webFailover.isEmpty()) {
                        runCatching {
                            externalAddonClient.findFailoverStreamsFromAddons(
                                title = session.title,
                                mediaType = MediaType.SERIES,
                                seasonNumber = episode.seasonNumber,
                                episodeNumber = episode.episodeNumber
                            )
                        }.getOrDefault(emptyList())
                    } else emptyList()
                    streams = webFailover + addonFailover
                    if (streams.isNotEmpty()) {
                        if (err is SiteChallengeException) {
                            com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided()
                        }
                        _statusBanner.value = if (err is SiteChallengeException) {
                            "Anti-reCAPTCHA · Episodio desde espejo limpio"
                        } else {
                            "Episodio conectado vía fuente espejo"
                        }
                    }
                }
            }
            val specificImdbId = UniversalImdbStreamProvider.extractImdbId(epUrl, session.detailUrl)
                ?: runCatching {
                    universalCatalogResolver.resolveImdbIdentity(
                        title = session.title,
                        mediaTypeHint = MediaType.SERIES,
                        year = session.year
                    )?.imdbId
                }.getOrNull()
            val universalSpecificStreams = if (specificImdbId != null) {
                UniversalImdbStreamProvider.buildEpisodeStreams(
                    imdbId = specificImdbId,
                    season = episode.seasonNumber,
                    episode = episode.episodeNumber,
                    title = session.title
                )
            } else emptyList()
            _isResolvingEpisode.value = false
            if (streams.isEmpty()) {
                val err = episodeResult.exceptionOrNull()
                if (universalSpecificStreams.isNotEmpty()) {
                    streams = universalSpecificStreams
                    _statusBanner.value = "T${episode.seasonNumber}·E${episode.episodeNumber} conectado vía Servidores Universales IMDb"
                } else if (err is SiteChallengeException) {
                    val req = SiteVerificationRequest(
                        sourceId = err.host.ifBlank { session.sourceName },
                        sourceName = session.sourceName.ifBlank { err.host },
                        url = err.challengeUrl.ifBlank { epUrl },
                        isRecaptcha = err.isRecaptcha,
                        retryAction = SiteVerificationRetryAction.SessionEpisodePlay(episode, episodeIndex)
                    )
                    registerChallengeProvider(req)
                    openSiteVerification(req)
                    return@launch
                } else {
                    val isHardNotFound = err is HttpStatusException && (err.code == 404 || err.code == 410)
                    if (!isHardNotFound && epUrl.startsWith("http", ignoreCase = true)) {
                        streams = listOf(
                            ExtractedStream(
                                label = "${session.sourceName.ifBlank { "Servidor" }} · Extractor Nativo",
                                url = epUrl,
                                isDirectMedia = false,
                                refererUrl = session.detailUrl,
                                customHeaders = mapOf("X-Allow-Direct-Page" to "1")
                            )
                        )
                    } else {
                        _statusBanner.value = if (err != null) {
                            formatPlaybackConnectionError("${session.title} T${episode.seasonNumber}·E${episode.episodeNumber}", err)
                        } else {
                            "No se encontraron servidores de video para T${episode.seasonNumber}·E${episode.episodeNumber}."
                        }
                        return@launch
                    }
                }
            } else {
                val withFallback = withDirectPageSnifferFallback(
                    streams = streams,
                    pageUrl = epUrl,
                    refererUrl = session.detailUrl,
                    sourceName = session.sourceName
                )
                val seen = withFallback.map { it.url }.toHashSet()
                streams = withFallback + universalSpecificStreams.filter { it.url !in seen }
            }
            extractor.prewarmStream(streams.first())
            val updatedSession = session.copy(
                subtitle = formatSeriesEpisodeLabel(episode),
                streams = streams,
                initialStreamIndex = 0,
                detailUrl = epUrl,
                currentEpisodeIndex = episodeIndex,
                initialPositionMs = 0L,
                hasAttemptedRefresh = false
            )
            refreshedPlaybackKeys.clear()
            _activePlayback.value = updatedSession
            recordPlaybackToHistory(updatedSession)
            scheduleBackupStreamsEnrichment(updatedSession)
        }
    }

    @Volatile
    private var lastTrackedPlaybackPositionMs: Long = 0L

    private val refreshedPlaybackKeys = ConcurrentHashMap.newKeySet<String>()

    suspend fun refreshActivePlaybackStreams(preservePositionMs: Long = lastTrackedPlaybackPositionMs): Boolean {
        val session = _activePlayback.value ?: return false
        if (session.isOfflinePlayback || session.detailUrl.isBlank()) return false
        val sessionKey = "${session.detailUrl}|${session.currentEpisodeIndex}"
        if (session.hasAttemptedRefresh || !refreshedPlaybackKeys.add(sessionKey)) {
            return false
        }
        _isRefreshingStreams.value = true
        return try {
            extractor.clearHttpCachePreservingCookies()
            val hostedMatch = (hostedMediaState.value as? UiState.Success<List<HostedMediaItem>>)?.data?.firstOrNull { item ->
                item.effectiveDetailUrl() == session.detailUrl ||
                    (session.sourceName == PERSONAL_SERVER_SOURCE_NAME && item.title.equals(session.title, ignoreCase = true))
            }
            val freshStreams = when {
                hostedMatch != null && session.currentEpisodeIndex >= 0 && session.currentEpisodeIndex < session.episodes.size -> {
                    val ep = session.episodes[session.currentEpisodeIndex]
                    resolveEpisodeFastDirectOrVidHide(ep, ep.detailUrl.ifBlank { session.detailUrl }, PERSONAL_SERVER_SOURCE_NAME)
                }
                hostedMatch != null -> {
                    buildHostedStreams(hostedMatch)
                }
                session.sourceName == PERSONAL_SERVER_SOURCE_NAME || session.detailUrl.contains("servidor.streamnext.local", ignoreCase = true) -> {
                    resolveVidHideStreamsIfNeeded(session.streams, session.detailUrl)
                }
                session.currentEpisodeIndex >= 0 && session.currentEpisodeIndex < session.episodes.size -> {
                    val ep = session.episodes[session.currentEpisodeIndex]
                    val epFast = resolveEpisodeFastDirectOrVidHide(ep, ep.detailUrl.ifBlank { session.detailUrl }, session.sourceName)
                    if (epFast.any { it.isDirectMedia }) {
                        epFast
                    } else {
                        extractor.extractEpisodeStreams(
                            episode = ep,
                            refererUrl = session.detailUrl,
                            useDesktopMode = session.useDesktopMode
                        ).getOrDefault(emptyList())
                    }
                }
                else -> {
                    val syntheticItem = CatalogMediaItem(
                        id = "refresh_${session.detailUrl.hashCode()}",
                        title = session.title,
                        posterUrl = session.posterUrl,
                        detailUrl = session.detailUrl,
                        sourceId = "",
                        sourceName = session.sourceName,
                        category = session.mediaType.displayLabel,
                        mediaType = session.mediaType,
                        useDesktopMode = session.useDesktopMode
                    )
                    extractor.extractMediaDetail(syntheticItem)
                        .getOrNull()
                        ?.streams
                        .orEmpty()
                }
            }.filterNot {
                com.streamnext.app.data.extractor.VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, session.detailUrl)
            }
            val oldUrls = session.streams.map { it.url }.toSet()
            var unseenFreshStreams = freshStreams.filter { it.url !in oldUrls }
            var usedCrossSource = false
            if (unseenFreshStreams.none { it.isDirectMedia && it.isVerified } ||
                !VideoStreamExtractor.hasUsablePlayableOrEmbedStreams(unseenFreshStreams, session.detailUrl)
            ) {
                val activeEp = session.episodes.getOrNull(session.currentEpisodeIndex)
                val parsedEp = if (activeEp != null) {
                    activeEp.seasonNumber to activeEp.episodeNumber
                } else {
                    parseSeasonEpisode(session.subtitle)
                }
                val webCrossSource = runCatching {
                    extractor.findCrossSourceStreams(
                        title = session.title,
                        mediaType = session.mediaType,
                        excludeSourceName = session.sourceName,
                        activeSources = activeDescriptors.value,
                        seasonNumber = parsedEp?.first,
                        episodeNumber = parsedEp?.second,
                        expectedYear = session.year,
                        searchAllPages = deviceProfile?.isLowEnd != true,
                        discardedUrls = oldUrls,
                        maxSearchConcurrency = deviceProfile?.crossSiteSearchConcurrency ?: 3,
                        maxExtractConcurrency = deviceProfile?.crossSiteExtractConcurrency ?: 2,
                        maxMatchedSites = if (deviceProfile?.isLowEnd == true) 5 else 8
                    )
                }.getOrDefault(emptyList())
                val addonCrossSource = runCatching {
                    externalAddonClient.findFailoverStreamsFromAddons(
                        title = session.title,
                        mediaType = session.mediaType,
                        seasonNumber = parsedEp?.first,
                        episodeNumber = parsedEp?.second
                    )
                }.getOrDefault(emptyList())
                val universalFallbackStreams = if (!session.stayStrictlyNative) {
                    runCatching {
                        val imdbId = UniversalImdbStreamProvider.extractImdbId(session.detailUrl, activeEp?.detailUrl)
                            ?: universalCatalogResolver.resolveImdbIdentity(
                                title = session.title,
                                mediaTypeHint = session.mediaType,
                                year = session.year
                            )?.imdbId
                        if (imdbId != null) {
                            if (parsedEp != null) {
                                UniversalImdbStreamProvider.buildEpisodeStreams(imdbId, parsedEp.first, parsedEp.second, session.title)
                            } else {
                                UniversalImdbStreamProvider.buildMovieStreams(imdbId, session.title)
                            }
                        } else emptyList()
                    }.getOrDefault(emptyList())
                } else emptyList()
                val crossSource = webCrossSource + addonCrossSource + universalFallbackStreams
                val filteredCross = crossSource.filter { it.url !in oldUrls }
                if (filteredCross.isNotEmpty()) {
                    usedCrossSource = true
                }
                val mergedRanked = VideoStreamExtractor.rankAndDeduplicateStreams(
                    unseenFreshStreams + filteredCross
                )
                unseenFreshStreams = com.streamnext.app.player.NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
                    streams = mergedRanked,
                    mediaType = session.mediaType,
                    discardedUrls = oldUrls,
                    preferDirectOnlyWhenAvailable = true
                ).acceptedStreams
            }
            val nextStreams = unseenFreshStreams.filter { it.url !in oldUrls }
            if (nextStreams.isNotEmpty()) {
                val resumeAt = preservePositionMs.coerceAtLeast(session.initialPositionMs)
                nextStreams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                if (usedCrossSource) {
                    _statusBanner.value = "Fuente alternativa ES/Sub encontrada en otra página (modo nativo)"
                }
                _activePlayback.value = session.copy(
                    streams = nextStreams,
                    initialStreamIndex = 0,
                    initialPositionMs = resumeAt,
                    hasAttemptedRefresh = true,
                    isSearchingCrossSiteStreams = false,
                    crossSiteDiscoveryNote = if (usedCrossSource) "Reemplazado desde otras páginas (ES / Sub ES)" else ""
                )
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            _isRefreshingStreams.value = false
        }
    }

    fun minimizePlayback() {
        if (_activePlayback.value != null) {
            _isPlayerMinimized.value = true
        }
    }

    fun expandPlayback() {
        _isPlayerMinimized.value = false
    }

    fun closePlayback() {
        aiRecoveryJob?.cancel()
        aiRecoveryJob = null
        lastTrackedPlaybackPositionMs = 0L
        refreshedPlaybackKeys.clear()
        _isPlayerMinimized.value = false
        _playbackAiState.value = PlaybackAiUiState.Idle
        _activePlayback.value = null
    }

    fun dismissAiRecoveryBanner() {
        _playbackAiState.value = PlaybackAiUiState.Idle
    }

    /**
     * Usa Firebase AI Logic (Gemini 3.8 Flash) para diagnosticar bloqueos (incluyendo reCAPTCHA,
     * Cloudflare, HTTP 403/404 y embeds complejos), reparar cabeceras/URLs y buscar espejos limpios
     * en los sitios activos con títulos normalizados.
     */
    fun triggerAiPlaybackRecovery(
        failedUrl: String,
        errorReason: String,
        httpCode: Int = 0
    ) {
        val session = _activePlayback.value ?: return
        // Telemetría anónima: SOLO host + categoría, nunca la URL ni el título.
        reportPlaybackFailure(failedUrl, errorReason, httpCode)
        if (aiRecoveryJob?.isActive == true) return
        val sessionDetailUrl = session.detailUrl
        val sessionEpIdx = session.currentEpisodeIndex
        val sessionTitle = session.title

        aiRecoveryJob = viewModelScope.launch {
            _playbackAiState.value = PlaybackAiUiState.Analyzing(
                "IA Gemini diagnosticando fallo y buscando espejos sin reCAPTCHA..."
            )
            try {
                val htmlSnippet = withContext(Dispatchers.IO) {
                    val probeUrl = MediaUrlSanitizer.sanitizeMediaUrl(failedUrl)
                    if (probeUrl.startsWith("http", ignoreCase = true) &&
                        !VideoStreamExtractor.isDirectVideoUrl(probeUrl)
                    ) {
                        runCatching {
                            withTimeoutOrNull(4_500L) {
                                extractor.webFetcher.fetchWithHeaders(
                                    url = probeUrl,
                                    headers = mapOf(
                                        "User-Agent" to com.streamnext.app.data.extractor.DefaultWebPageFetcher.DESKTOP_UA,
                                        "Referer" to session.detailUrl
                                    )
                                )
                            }
                        }.getOrNull().orEmpty().take(3_500)
                    } else {
                        ""
                    }
                }

                val enabledNames = activeDescriptors.value.map { it.name }.distinct()
                val failureCtx = PlaybackFailureContext(
                    title = session.title,
                    mediaType = session.mediaType,
                    year = session.year,
                    episodeLabel = session.subtitle,
                    sourceName = session.sourceName,
                    failedUrl = failedUrl,
                    httpCode = httpCode,
                    errorReason = errorReason,
                    htmlSnippet = htmlSnippet,
                    availableStreamLabels = session.streams.map { it.label },
                    enabledSiteNames = enabledNames
                )

                val diagnosis = playbackAiClient.diagnosePlaybackFailure(failureCtx)
                val recoveredStreams = withContext(Dispatchers.IO) {
                    val collected = mutableListOf<ExtractedStream>()
                    val seenUrls = HashSet<String>()
                    val directEngine = CloudDirectExtractionEngine(extractor.webFetcher)

                    fun addUnique(stream: ExtractedStream) {
                        val clean = MediaUrlSanitizer.sanitizeMediaUrl(stream.url)
                        if (clean.startsWith("http", ignoreCase = true) &&
                            MediaUrlSanitizer.isValidPlayableUri(clean) &&
                            seenUrls.add(clean)
                        ) {
                            collected.add(stream.copy(url = clean))
                        }
                    }

                    // 1. Probar URLs rescatadas directamente por la IA o reparar cabeceras del enlace fallido
                    val aiCandidates = buildList {
                        diagnosis.candidateStreamUrls.forEach { candidateUrl ->
                            val isDirect = VideoStreamExtractor.isDirectVideoUrl(candidateUrl)
                            add(
                                ExtractedStream(
                                    label = "IA Rescate · ${if (isDirect) "Directo HD" else "Embed"}",
                                    url = candidateUrl,
                                    isDirectMedia = isDirect,
                                    refererUrl = diagnosis.suggestedReferer.ifBlank { session.detailUrl },
                                    originUrl = diagnosis.suggestedOrigin,
                                    isVerified = isDirect
                                )
                            )
                        }
                        if (failedUrl.startsWith("http", ignoreCase = true) &&
                            (diagnosis.suggestedReferer.isNotBlank() || diagnosis.suggestedOrigin.isNotBlank())
                        ) {
                            add(
                                ExtractedStream(
                                    label = "IA Cabeceras reparadas",
                                    url = failedUrl,
                                    isDirectMedia = VideoStreamExtractor.isDirectVideoUrl(failedUrl),
                                    refererUrl = diagnosis.suggestedReferer.ifBlank { session.detailUrl },
                                    originUrl = diagnosis.suggestedOrigin,
                                    customHeaders = buildMap {
                                        if (diagnosis.suggestedReferer.isNotBlank()) put("Referer", diagnosis.suggestedReferer)
                                        if (diagnosis.suggestedOrigin.isNotBlank()) put("Origin", diagnosis.suggestedOrigin)
                                    }
                                )
                            )
                        }
                    }

                    for (cand in aiCandidates) {
                        if (cand.isDirectMedia) {
                            addUnique(cand)
                        } else {
                            val resolved = runCatching {
                                directEngine.tryExtractDirectByProtocol(
                                    embedUrl = cand.url,
                                    refererUrl = cand.refererUrl,
                                    labelPrefix = "IA Gemini",
                                    useDesktopMode = session.useDesktopMode
                                ).ifEmpty {
                                    VideoStreamExtractor(extractor.webFetcher).resolveSingleEmbedOption(
                                        embedUrl = cand.url,
                                        refererUrl = cand.refererUrl,
                                        labelPrefix = "IA Gemini",
                                        useDesktopMode = session.useDesktopMode,
                                        rootPageUrl = session.detailUrl
                                    )
                                }
                            }.getOrDefault(emptyList())
                            if (resolved.any { it.isDirectMedia }) {
                                resolved.forEach(::addUnique)
                            } else {
                                addUnique(cand)
                            }
                        }
                    }

                    // 2. Si hay bloqueo o faltan enlaces directos, buscar con las consultas normalizadas de la IA en otras webs habilitadas
                    val needsMirrorSearch = collected.none { it.isDirectMedia } ||
                        diagnosis.isCaptchaOrBotBlock ||
                        diagnosis.recommendedAction == PlaybackAiAction.SEARCH_ALTERNATE_SITES ||
                        diagnosis.recommendedAction == PlaybackAiAction.SWITCH_CLEAN_MIRROR
                    if (needsMirrorSearch) {
                        _playbackAiState.value = PlaybackAiUiState.Analyzing(
                            "IA Gemini buscando espejos limpios en webs activas..."
                        )
                        val activeEp = session.episodes.getOrNull(session.currentEpisodeIndex)
                        val parsedEp = if (activeEp != null) {
                            activeEp.seasonNumber to activeEp.episodeNumber
                        } else {
                            parseSeasonEpisode(session.subtitle)
                        }
                        val queries = diagnosis.alternateSearchQueries
                            .ifEmpty { listOf(session.title) }
                            .take(2)
                        val oldUrls = session.streams.map { it.url }.toSet() + failedUrl
                        for (q in queries) {
                            val crossStreams = runCatching {
                                extractor.findCrossSourceStreams(
                                    title = q,
                                    mediaType = session.mediaType,
                                    excludeSourceName = if (diagnosis.isCaptchaOrBotBlock) session.sourceName else "",
                                    activeSources = activeDescriptors.value,
                                    seasonNumber = parsedEp?.first,
                                    episodeNumber = parsedEp?.second,
                                    expectedYear = session.year,
                                    searchAllPages = deviceProfile?.isLowEnd != true,
                                    discardedUrls = oldUrls,
                                    maxSearchConcurrency = deviceProfile?.crossSiteSearchConcurrency ?: 3,
                                    maxExtractConcurrency = deviceProfile?.crossSiteExtractConcurrency ?: 2,
                                    maxMatchedSites = 6
                                )
                            }.getOrDefault(emptyList())
                            crossStreams.forEach(::addUnique)
                            if (collected.any { it.isDirectMedia }) break
                        }

                        if (!session.stayStrictlyNative && collected.none { it.isDirectMedia }) {
                            val imdbId = UniversalImdbStreamProvider.extractImdbId(session.detailUrl, activeEp?.detailUrl)
                                ?: queries.firstNotNullOfOrNull { q ->
                                    runCatching {
                                        universalCatalogResolver.resolveImdbIdentity(
                                            title = q,
                                            mediaTypeHint = session.mediaType,
                                            year = session.year
                                        )?.imdbId
                                    }.getOrNull()
                                }
                            if (imdbId != null) {
                                val universalStreams = if (parsedEp != null) {
                                    UniversalImdbStreamProvider.buildEpisodeStreams(
                                        imdbId = imdbId,
                                        season = parsedEp.first,
                                        episode = parsedEp.second,
                                        title = session.title
                                    )
                                } else {
                                    UniversalImdbStreamProvider.buildMovieStreams(imdbId, session.title)
                                }
                                universalStreams.forEach(::addUnique)
                            }
                        }
                    }

                    VideoStreamExtractor.rankAndDeduplicateStreams(collected)
                }

                val current = _activePlayback.value
                if (current == null ||
                    current.detailUrl != sessionDetailUrl ||
                    current.currentEpisodeIndex != sessionEpIdx ||
                    current.title != sessionTitle
                ) {
                    return@launch
                }

                val existingSet = current.streams.map { it.url }.toSet()
                val trulyNew = recoveredStreams.filter { it.url !in existingSet || it.url == failedUrl && it.customHeaders.isNotEmpty() }
                if (trulyNew.isNotEmpty()) {
                    com.streamnext.app.core.ProtectionShieldManager.recordAiRecovery()
                    if (diagnosis.isCaptchaOrBotBlock) {
                        com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided(failedUrl)
                    }
                    trulyNew.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
                    val merged = trulyNew + current.streams.filter { it.url != failedUrl }
                    _activePlayback.value = current.copy(
                        streams = merged,
                        initialStreamIndex = 0,
                        hasAttemptedRefresh = true,
                        crossSiteDiscoveryNote = "IA Gemini · ${diagnosis.diagnosisSummary}"
                    )
                    _playbackAiState.value = PlaybackAiUiState.Recovered(
                        diagnosis = diagnosis,
                        appliedOutcome = "Se conectaron ${trulyNew.size} opción(es) recuperada(s) y se activó la mejor ruta."
                    )
                } else {
                    val outcomeMsg = when {
                        diagnosis.isCaptchaOrBotBlock ->
                            "El origen exige verificación reCAPTCHA humana y no hay otros espejos activos ahora. Usa «Extractor Nativo Profundo» o activa más webs en Fuentes."
                        diagnosis.recommendedAction == PlaybackAiAction.DEEP_NATIVE_EXTRACT ->
                            "La IA recomienda re-escanear este servidor con el Extractor Nativo Profundo."
                        else ->
                            diagnosis.speedOptimizationTip
                    }
                    _playbackAiState.value = PlaybackAiUiState.Recovered(
                        diagnosis = diagnosis,
                        appliedOutcome = outcomeMsg
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlaybackAiTimeoutException) {
                Log.e(TAG, "AI playback recovery timed out", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    e.message ?: "Tiempo de espera agotado al consultar la IA."
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI playback recovery coroutine timeout", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    "La IA tardó demasiado en responder. Reintenta o cambia de servidor manualmente."
                )
            } catch (e: Exception) {
                Log.e(TAG, "AI playback recovery failed", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    e.localizedMessage ?: "No se pudo conectar con Firebase AI Logic (Gemini)."
                )
            }
        }
    }

    /**
     * Rescate IA desde la pantalla de detalle cuando una página falla o bloquea con reCAPTCHA.
     */
    fun diagnoseDetailWithAi(
        item: CatalogMediaItem,
        errorMessage: String,
        isCaptchaChallenge: Boolean
    ) {
        if (aiRecoveryJob?.isActive == true) return
        aiRecoveryJob = viewModelScope.launch {
            _playbackAiState.value = PlaybackAiUiState.Analyzing(
                "IA Gemini analizando bloqueo de ${item.sourceName.ifBlank { "la fuente" }}..."
            )
            try {
                val diagnosis = playbackAiClient.diagnosePlaybackFailure(
                    PlaybackFailureContext(
                        title = item.title,
                        mediaType = item.mediaType,
                        year = item.year,
                        sourceName = item.sourceName,
                        failedUrl = item.detailUrl,
                        errorReason = errorMessage,
                        enabledSiteNames = activeDescriptors.value.map { it.name }.distinct()
                    )
                )
                val queries = diagnosis.alternateSearchQueries
                    .ifEmpty { listOf(item.title) }
                    .take(3)
                var recoveredDetail: ExtractedMediaDetail? = null
                for (q in queries) {
                    val candidateItem = item.copy(title = q)
                    recoveredDetail = withContext(Dispatchers.IO) {
                        runCatching {
                            if (looksLikeSeriesItem(candidateItem)) {
                                extractor.recoverEpisodesFromAlternateSources(
                                    item = candidateItem,
                                    activeSources = activeDescriptors.value
                                ) ?: extractor.findAlternateMediaDetail(candidateItem, activeDescriptors.value)
                            } else {
                                extractor.findAlternateMediaDetail(candidateItem, activeDescriptors.value)
                            }
                        }.getOrNull()
                    }
                    if (recoveredDetail != null && (recoveredDetail.streams.isNotEmpty() || recoveredDetail.episodes.isNotEmpty())) {
                        break
                    }
                }
                if (recoveredDetail != null && (recoveredDetail.streams.isNotEmpty() || recoveredDetail.episodes.isNotEmpty())) {
                    com.streamnext.app.core.ProtectionShieldManager.recordAiRecovery()
                    if (isCaptchaChallenge || diagnosis.isCaptchaOrBotBlock) {
                        com.streamnext.app.core.ProtectionShieldManager.recordCaptchaAvoided(item.detailUrl)
                    }
                    _detailChallengeRequest.value = null
                    val enriched = enrichDetailWithUniversalMetadata(recoveredDetail)
                    val sortedEps = enriched.episodes.sortedWith(
                        compareBy<ExtractedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                    _selectedDetailState.value = UiState.Success(enriched.copy(episodes = sortedEps))
                    _statusBanner.value = "IA Gemini · Rescatado desde ${enriched.item.sourceName}"
                    _playbackAiState.value = PlaybackAiUiState.Recovered(
                        diagnosis = diagnosis,
                        appliedOutcome = "Título encontrado en espejo limpio (${enriched.item.sourceName})."
                    )
                } else {
                    _playbackAiState.value = PlaybackAiUiState.Recovered(
                        diagnosis = diagnosis,
                        appliedOutcome = if (isCaptchaChallenge || diagnosis.isCaptchaOrBotBlock) {
                            "No hay otro espejo abierto; toca «Verificar sitio (reCAPTCHA)» para autorizar este dominio una vez."
                        } else {
                            diagnosis.speedOptimizationTip
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlaybackAiTimeoutException) {
                Log.e(TAG, "AI detail diagnosis timed out", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    e.message ?: "Tiempo de espera agotado al consultar la IA."
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI detail diagnosis coroutine timeout", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    "La IA tardó demasiado en responder."
                )
            } catch (e: Exception) {
                Log.e(TAG, "AI detail diagnosis failed", e)
                _playbackAiState.value = PlaybackAiUiState.Error(
                    e.localizedMessage ?: "No se pudo consultar a Firebase AI Logic (Gemini)."
                )
            }
        }
    }

    private fun formatPlaybackConnectionError(title: String, err: Throwable): String {
        val msg = err.localizedMessage.orEmpty().lowercase()
        return when {
            err is HttpStatusException && (err.code == 403 || err.code == 429) ->
                "El servidor bloqueó temporalmente la conexión (HTTP ${err.code}) para $title. Limpia caché o usa otro proveedor."
            msg.contains("timeout") || msg.contains("timed out") ->
                "Tiempo de espera agotado al conectar con el servidor para $title."
            msg.contains("ssl") || msg.contains("cert") || msg.contains("handshake") ->
                "Error de certificado SSL al conectar con el servidor de $title."
            msg.contains("unknownhost") || msg.contains("unable to resolve host") ->
                "No se pudo conectar con el servidor de $title (verifica tu conexión o cambia de proveedor)."
            else ->
                "No se pudo extraer un flujo de video para $title. Prueba otra fuente."
        }
    }

    fun extractItemsFromBrowserHtml(
        html: String,
        pageUrl: String,
        sourceName: String,
        queryFilter: String = ""
    ): List<CatalogMediaItem> {
        return extractor.extractItemsFromHtml(
            html = html,
            pageUrl = pageUrl,
            sourceName = sourceName,
            queryFilter = queryFilter
        )
    }

    fun extractStreamsFromBrowserHtml(
        html: String,
        pageUrl: String
    ): List<ExtractedStream> {
        return extractor.extractStreamsFromBrowserHtml(
            html = html,
            pageUrl = pageUrl
        )
    }

    fun playSniffedBrowserStream(
        title: String,
        pageUrl: String,
        stream: ExtractedStream,
        fallbackStreams: List<ExtractedStream> = emptyList()
    ) {
        _isPlayerMinimized.value = false
        val orderedStreams = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(stream) + fallbackStreams)
            .ifEmpty { listOf(stream) }
        orderedStreams.firstOrNull { it.isDirectMedia }?.let { extractor.prewarmStream(it) }
        val newSession = ActivePlaybackSession(
            title = title,
            subtitle = "Buscador Web Interno",
            streams = orderedStreams,
            initialStreamIndex = 0,
            detailUrl = pageUrl,
            posterUrl = "",
            sourceName = "Buscador Web",
            mediaType = MediaType.MOVIE,
            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
            stayStrictlyNative = false
        )
        _activePlayback.value = newSession
        recordPlaybackToHistory(newSession)
        scheduleBackupStreamsEnrichment(newSession)
    }

    private fun formatSeriesEpisodeLabel(episode: ExtractedEpisode): String {
        val season = episode.seasonNumber.coerceAtLeast(1)
        val epNum = episode.episodeNumber.coerceAtLeast(1)
        val cleanTitle = episode.title.trim()
        val isGenericTitle = cleanTitle.isBlank() ||
            cleanTitle.equals("Episodio $epNum", ignoreCase = true) ||
            cleanTitle.equals("Episode $epNum", ignoreCase = true) ||
            cleanTitle.equals("Cap $epNum", ignoreCase = true) ||
            cleanTitle.equals("T$season · E$epNum", ignoreCase = true)
        return if (isGenericTitle) {
            "T$season · Ep $epNum"
        } else {
            "T$season · Ep $epNum · $cleanTitle".take(140)
        }
    }

    private fun findMatchingEpisode(
        episodes: List<ExtractedEpisode>,
        episodeLabel: String,
        fallbackDetailUrl: String
    ): ExtractedEpisode? {
        if (episodes.isEmpty()) return null
        if (fallbackDetailUrl.isNotBlank()) {
            episodes.firstOrNull {
                it.detailUrl.equals(fallbackDetailUrl, ignoreCase = true)
            }?.let { return it }
        }
        val parsed = parseSeasonEpisode(episodeLabel)
        if (parsed != null) {
            val (season, ep) = parsed
            episodes.firstOrNull {
                it.seasonNumber == season && it.episodeNumber == ep
            }?.let { return it }
            episodes.firstOrNull { it.episodeNumber == ep }?.let { return it }
        }
        return null
    }

    private fun parseSeasonEpisode(label: String): Pair<Int, Int>? {
        if (label.isBlank()) return null
        val tEp = Regex("""(?:T|Temporada|S|Season)\s*(\d{1,2})\s*[·\-xX\s]+\s*(?:Ep|Episodio|E|Episode|Cap)\s*(\d{1,4})""", RegexOption.IGNORE_CASE)
            .find(label)
        if (tEp != null) {
            val s = tEp.groupValues[1].toIntOrNull() ?: 1
            val e = tEp.groupValues[2].toIntOrNull() ?: return null
            return s to e
        }
        val epOnly = Regex("""(?:Ep|Episodio|Cap[ií]tulo|Episode)\s*(\d{1,4})""", RegexOption.IGNORE_CASE)
            .find(label)
        if (epOnly != null) {
            val e = epOnly.groupValues[1].toIntOrNull() ?: return null
            return 1 to e
        }
        return null
    }

    // --- Watch History CRUD & Resume Tracking ---

    private fun recordPlaybackToHistory(session: ActivePlaybackSession) {
        // Subtítulos automáticos: se lanza aquí porque este método es el
        // embudo único de TODAS las sesiones (película, episodio, offline
        // excluido dentro de la propia función).
        maybeDownloadAutoSubtitles(session)
        val streamUrl = session.streams.getOrNull(session.initialStreamIndex)?.url.orEmpty()
        val effectiveMediaType = if (session.currentEpisodeIndex >= 0 || session.episodes.isNotEmpty()) {
            MediaType.SERIES
        } else {
            session.mediaType
        }
        val episodeLabel = if (effectiveMediaType == MediaType.SERIES) {
            val epObj = session.episodes.getOrNull(session.currentEpisodeIndex)
            when {
                epObj != null -> formatSeriesEpisodeLabel(epObj)
                session.subtitle.isNotBlank() && !session.subtitle.equals(session.sourceName, ignoreCase = true) ->
                    session.subtitle.take(140)
                else -> "T1 · Ep 1"
            }
        } else {
            ""
        }
        val expectedId = CineHubRepository.buildHistoryDocId(
            detailUrl = session.detailUrl.ifBlank { streamUrl },
            episodeLabel = episodeLabel,
            title = session.title,
            mediaType = effectiveMediaType.wireValue
        )
        activeHistoryDocId = expectedId
        lastProgressPersistMs = 0L
        viewModelScope.launch {
            repository.recordWatchHistory(
                userId = historyUserId,
                title = session.title,
                detailUrl = session.detailUrl.ifBlank { streamUrl },
                streamUrl = streamUrl,
                posterUrl = session.posterUrl,
                sourceName = session.sourceName,
                mediaType = effectiveMediaType.wireValue,
                episodeLabel = episodeLabel,
                positionMs = session.initialPositionMs,
                durationMs = 0L
            ).onSuccess { savedId ->
                if (_activePlayback.value?.detailUrl == session.detailUrl) {
                    activeHistoryDocId = savedId
                }
            }
        }
    }

    fun updateActivePlaybackProgress(positionMs: Long, durationMs: Long, force: Boolean = false) {
        if (positionMs > 1_000L) {
            lastTrackedPlaybackPositionMs = positionMs
        }
        val docId = activeHistoryDocId ?: return
        if (positionMs <= 1_000L) return
        val now = System.currentTimeMillis()
        if (!force && now - lastProgressPersistMs < 5_000L) return
        lastProgressPersistMs = now
        viewModelScope.launch {
            repository.updateWatchProgress(
                userId = historyUserId,
                historyId = docId,
                positionMs = positionMs,
                durationMs = durationMs
            )
        }
    }

    fun openHistoryItem(entry: WatchHistoryItem) {
        val mediaType = MediaType.fromWire(entry.mediaType)
        if (entry.streamUrl.isNotBlank() &&
            com.streamnext.app.data.extractor.VideoStreamExtractor.isLikelyStreamUrl(entry.streamUrl)
        ) {
            val stream = ExtractedStream(
                label = com.streamnext.app.data.extractor.VideoStreamExtractor.streamLabelForUrl(
                    entry.streamUrl,
                    "Historial"
                ),
                url = entry.streamUrl,
                isDirectMedia = true,
                refererUrl = entry.detailUrl
            )
            extractor.prewarmStream(stream)
            _isPlayerMinimized.value = false
            val session = ActivePlaybackSession(
                title = entry.title,
                subtitle = entry.episodeLabel.ifBlank { entry.sourceName },
                streams = listOf(stream),
                initialStreamIndex = 0,
                detailUrl = entry.detailUrl,
                posterUrl = entry.posterUrl,
                sourceName = entry.sourceName,
                mediaType = mediaType,
                suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
                initialPositionMs = consumeSharedStart(entry.positionMs),
                stayStrictlyNative = false
            )
            _activePlayback.value = session
            recordPlaybackToHistory(session)
            scheduleBackupStreamsEnrichment(session)
            return
        }

        val item = CatalogMediaItem(
            id = "hist_${entry.id}",
            title = entry.title,
            posterUrl = entry.posterUrl,
            detailUrl = entry.detailUrl,
            directStreamUrl = entry.streamUrl,
            sourceId = "",
            sourceName = entry.sourceName,
            category = mediaType.displayLabel,
            mediaType = mediaType
        )
        playMediaDirectly(
            item = item,
            initialPositionMs = consumeSharedStart(entry.positionMs),
            preferredEpisodeLabel = entry.episodeLabel
        )
    }

    fun deleteHistoryItem(historyId: String) {
        viewModelScope.launch {
            repository.deleteWatchHistoryItem(historyUserId, historyId)
                .onSuccess {
                    _statusBanner.value = "Eliminado del historial"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo eliminar del historial"
                }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearWatchHistory(historyUserId)
                .onSuccess {
                    _statusBanner.value = "Historial borrado"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo borrar el historial"
                }
        }
    }

    // --- Custom Sources CRUD ---

    fun saveDiscoveredExternalSite(
        siteName: String,
        pageUrl: String,
        mediaType: MediaType = MediaType.MOVIE
    ) {
        val originUrl = runCatching {
            val uri = java.net.URI(pageUrl.trim())
            val scheme = uri.scheme?.takeIf { it.startsWith("http", true) } ?: "https"
            val host = uri.host.orEmpty()
            if (host.isBlank()) pageUrl.trim() else "$scheme://$host"
        }.getOrDefault(pageUrl.trim())

        val normalizedHost = runCatching {
            java.net.URI(originUrl).host.orEmpty().lowercase().removePrefix("www.")
        }.getOrDefault("")
        val existingUrls = activeDescriptors.value.map { it.url } +
            (customSourcesState.value as? UiState.Success)?.data.orEmpty().map { it.url }
        val alreadyExists = existingUrls.any { rawUrl ->
            val h = runCatching {
                java.net.URI(rawUrl).host.orEmpty().lowercase().removePrefix("www.")
            }.getOrDefault("")
            h == normalizedHost && normalizedHost.isNotBlank()
        }
        if (alreadyExists) {
            _statusBanner.value = "El sitio $normalizedHost ya está agregado en Fuentes"
            return
        }

        val cleanName = siteName.trim()
            .ifBlank { normalizedHost.replaceFirstChar { it.uppercase() } }
            .take(40)
        val accent = PresetSources.accentPalette[
            kotlin.math.abs(normalizedHost.hashCode()) % PresetSources.accentPalette.size
        ]
        addCustomSource(
            name = cleanName,
            url = originUrl,
            category = mediaType.displayLabel,
            description = "Sitio web guardado desde el navegador de streaming.",
            accentHex = accent,
            isFavorite = false,
            useDesktopMode = true
        )
    }

    fun addCustomSource(
        name: String,
        url: String,
        category: String,
        description: String,
        accentHex: String,
        isFavorite: Boolean,
        useDesktopMode: Boolean,
        itemSelector: String = "",
        titleSelector: String = "",
        posterSelector: String = "",
        linkSelector: String = ""
    ) {
        viewModelScope.launch {
            repository.addSource(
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
            ).onSuccess { sourceId ->
                _statusBanner.value = "Sitio \"$name\" agregado; extrayendo catálogo..."
                val desc = ExtractionSourceDescriptor(
                    id = sourceId,
                    name = name,
                    url = url,
                    category = category,
                    accentHex = accentHex,
                    isCustom = true,
                    useDesktopMode = useDesktopMode,
                    itemSelector = itemSelector,
                    titleSelector = titleSelector,
                    posterSelector = posterSelector,
                    linkSelector = linkSelector
                )
                runCatching {
                    extractor.extractCatalog(desc, "").onSuccess { items ->
                        if (items.isNotEmpty()) {
                            _selectedSearchSourceId.value = sourceId
                            persistSelectedProvider(sourceId)
                            _statusBanner.value = "Sitio \"$name\" listo: ${items.size} películas y series extraídas."
                        } else {
                            _statusBanner.value = "Sitio \"$name\" agregado correctamente."
                        }
                    }.onFailure {
                        _statusBanner.value = "Sitio \"$name\" agregado (extracción en segundo plano)."
                    }
                }
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo guardar el sitio"
            }
        }
    }

    fun updateCustomSource(source: StreamingSource) {
        viewModelScope.launch {
            repository.updateSource(source)
                .onSuccess {
                    _statusBanner.value = "Sitio actualizado"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo actualizar el sitio"
                }
        }
    }

    fun toggleSourceFavorite(source: StreamingSource) {
        viewModelScope.launch {
            repository.toggleSourceFavorite(source.id, !source.isFavorite)
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Error al actualizar favorito"
                }
        }
    }

    fun deleteCustomSource(sourceId: String) {
        viewModelScope.launch {
            repository.deleteSource(sourceId)
                .onSuccess {
                    if (sourceId in _disabledCustomSourceIds.value) {
                        val updated = _disabledCustomSourceIds.value - sourceId
                        _disabledCustomSourceIds.value = updated
                        persistDisabledCustomSourceIds(updated)
                    }
                    _statusBanner.value = "Sitio eliminado"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo eliminar el sitio"
                }
        }
    }

    // --- Bookmarks CRUD ---

    fun addBookmark(
        title: String,
        url: String,
        sourceName: String,
        posterUrl: String = "",
        mediaType: String = MediaType.MOVIE.wireValue,
        category: String,
        notes: String,
        isFavorite: Boolean
    ) {
        viewModelScope.launch {
            repository.addBookmark(
                title = title,
                url = url,
                sourceName = sourceName,
                posterUrl = posterUrl,
                mediaType = mediaType,
                category = category,
                notes = notes,
                isFavorite = isFavorite,
                userId = effectiveProfileUserId(_activeProfileId.value)
            ).onSuccess {
                _statusBanner.value = "Guardado en marcadores"
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo guardar el marcador"
            }
        }
    }

    fun quickBookmarkMedia(item: CatalogMediaItem) {
        val category = when (item.mediaType) {
            MediaType.SERIES -> "Series"
            MediaType.LIVE -> "En vivo"
            MediaType.MOVIE -> "Películas"
        }
        addBookmark(
            title = item.title,
            url = item.detailUrl,
            sourceName = item.sourceName,
            posterUrl = item.posterUrl,
            mediaType = item.mediaType.wireValue,
            category = category,
            notes = item.year.takeIf { it.isNotBlank() }?.let { "Año $it" }.orEmpty(),
            isFavorite = false
        )
    }

    fun updateBookmark(bookmark: ContentBookmark) {
        viewModelScope.launch {
            repository.updateBookmark(bookmark, userId = effectiveProfileUserId(_activeProfileId.value))
                .onSuccess {
                    _statusBanner.value = "Marcador actualizado"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo actualizar el marcador"
                }
        }
    }

    fun toggleBookmarkFavorite(bookmark: ContentBookmark) {
        viewModelScope.launch {
            repository.toggleBookmarkFavorite(bookmark.id, !bookmark.isFavorite, userId = effectiveProfileUserId(_activeProfileId.value))
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Error al actualizar favorito"
                }
        }
    }

    fun toggleBookmarkWatched(bookmark: ContentBookmark) {
        viewModelScope.launch {
            repository.toggleBookmarkWatched(bookmark.id, !bookmark.isWatched, userId = effectiveProfileUserId(_activeProfileId.value))
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Error al actualizar estado"
                }
        }
    }

    fun recordBookmarkOpened(bookmarkId: String) {
        viewModelScope.launch {
            repository.markBookmarkOpened(bookmarkId, userId = effectiveProfileUserId(_activeProfileId.value))
        }
    }

    fun deleteBookmark(bookmarkId: String) {
        viewModelScope.launch {
            repository.deleteBookmark(bookmarkId, userId = effectiveProfileUserId(_activeProfileId.value))
                .onSuccess {
                    _statusBanner.value = "Marcador eliminado"
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo eliminar el marcador"
                }
        }
    }

    private suspend fun resolveEpisodeFastDirectOrVidHide(
        episode: ExtractedEpisode,
        epUrl: String,
        sourceName: String
    ): List<ExtractedStream> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val candidates = mutableListOf<ExtractedStream>()
        val apiKey = VidHidePreferences.getApiKey(appContext)
        val badge = sourceName.ifBlank { PERSONAL_SERVER_SOURCE_NAME }

        val vidhideCandidate = listOf(episode.detailUrl, episode.directStreamUrl)
            .firstOrNull { VidHideHostingService.isVidHideUrl(it) }
            .orEmpty()
        if (vidhideCandidate.isNotBlank()) {
            val resolved = runCatching {
                vidHideService.resolveVidHidePlayableStreams(
                    vidhideUrl = vidhideCandidate,
                    refererUrl = epUrl,
                    optionalApiKey = apiKey
                )
            }.getOrDefault(emptyList())
            resolved.forEach { candidates.add(it.copy(label = "$badge · ${it.label}")) }
            candidates.add(
                ExtractedStream(
                    label = "$badge · VidHide",
                    url = VidHideHostingService.normalizeVidHideEmbedUrl(vidhideCandidate),
                    isDirectMedia = false,
                    refererUrl = vidhideCandidate
                )
            )
        }
        val directCandidate = episode.directStreamUrl.takeIf { it.startsWith("http", ignoreCase = true) }.orEmpty()
        if (directCandidate.isNotBlank() && VideoStreamExtractor.isDirectVideoUrl(directCandidate)) {
            candidates.add(
                ExtractedStream(
                    label = VideoStreamExtractor.streamLabelForUrl(directCandidate, badge),
                    url = directCandidate,
                    isDirectMedia = true,
                    refererUrl = epUrl
                )
            )
        }
        VideoStreamExtractor.rankAndDeduplicateStreams(candidates)
    }

    // --- Personal Media Server (Mi Servidor) & VidHide Hosting CRUD ---

    fun saveVidHideApiKey(apiKey: String) {
        VidHidePreferences.setApiKey(appContext, apiKey)
        val configured = VidHidePreferences.hasApiKey(appContext)
        _vidHideApiKeyConfigured.value = configured
        _statusBanner.value = if (configured) {
            "API Key de VidHide guardada en este dispositivo"
        } else {
            "API Key de VidHide eliminada"
        }
    }

    fun observeHostedEpisodesFlow(mediaId: String) =
        repository.observeHostedEpisodes(currentUserId, mediaId)

    fun uploadRemoteVideoToVidHide(
        remoteUrl: String,
        customApiKey: String = "",
        onResult: (Result<VidHideUploadResult>) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isUploadingToVidHide.value = true
            val effectiveKey = customApiKey.trim().ifBlank { VidHidePreferences.getApiKey(appContext) }
            val result = vidHideService.uploadRemoteUrlToVidHide(remoteUrl, effectiveKey)
            _isUploadingToVidHide.value = false
            result.onSuccess { res ->
                _statusBanner.value = res.statusMessage
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo subir el enlace a VidHide."
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    fun hostMediaOnPersonalServer(
        title: String,
        mediaType: MediaType,
        primaryUrl: String,
        vidhideUrl: String = "",
        backupStreamUrl: String = "",
        posterUrl: String = "",
        synopsis: String = "",
        year: String = "",
        qualityLabel: String = "",
        originPageUrl: String = "",
        pinned: Boolean = false,
        uploadToVidHideCloud: Boolean = false
    ) {
        viewModelScope.launch {
            val rawPrimary = primaryUrl.trim()
            var effectiveVidHide = vidhideUrl.trim()
            var effectiveStream = rawPrimary

            if (effectiveVidHide.isBlank() && VidHideHostingService.isVidHideUrl(rawPrimary)) {
                effectiveVidHide = VidHideHostingService.normalizeVidHideEmbedUrl(rawPrimary)
            }
            if (effectiveStream.isBlank() && effectiveVidHide.isNotBlank()) {
                effectiveStream = effectiveVidHide
            }

            if (uploadToVidHideCloud && effectiveStream.startsWith("http", ignoreCase = true) && !VidHideHostingService.isVidHideUrl(effectiveStream)) {
                _isUploadingToVidHide.value = true
                val key = VidHidePreferences.getApiKey(appContext)
                val uploadRes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    vidHideService.uploadRemoteUrlToVidHide(effectiveStream, key)
                }
                _isUploadingToVidHide.value = false
                uploadRes.onSuccess { uploaded ->
                    effectiveVidHide = uploaded.embedUrl
                    if (uploaded.directStreamUrl.isNotBlank()) {
                        effectiveStream = uploaded.directStreamUrl
                    }
                }.onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "No se pudo alojar en VidHide nube; se guardó con el enlace original."
                }
            }

            val initialEpisodes = if (mediaType == MediaType.SERIES && effectiveStream.startsWith("http", ignoreCase = true)) {
                listOf(
                    HostedEpisode(
                        seasonNumber = 1,
                        episodeNumber = 1,
                        title = "Episodio 1",
                        streamUrl = effectiveStream,
                        vidhideUrl = effectiveVidHide
                    )
                )
            } else {
                emptyList()
            }

            repository.addHostedMedia(
                title = title,
                mediaType = mediaType.wireValue,
                streamUrl = effectiveStream,
                vidhideUrl = effectiveVidHide,
                backupStreamUrl = backupStreamUrl,
                posterUrl = posterUrl,
                synopsis = synopsis,
                year = year,
                qualityLabel = qualityLabel,
                originPageUrl = originPageUrl,
                sourceLabel = PERSONAL_SERVER_SOURCE_NAME,
                pinned = pinned,
                initialEpisodes = initialEpisodes
            ).onSuccess {
                _statusBanner.value = "\"${title.trim().ifBlank { "Video" }}\" guardado en Mi Servidor"
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo guardar en Mi Servidor"
            }
        }
    }

    fun updateHostedMedia(item: HostedMediaItem) {
        viewModelScope.launch {
            repository.updateHostedMedia(item)
                .onSuccess { _statusBanner.value = "Entrada de Mi Servidor actualizada" }
                .onFailure { err -> _statusBanner.value = err.localizedMessage ?: "No se pudo actualizar" }
        }
    }

    fun toggleHostedPinned(item: HostedMediaItem) {
        viewModelScope.launch {
            repository.toggleHostedPinned(item.id, !item.pinned)
                .onFailure { err -> _statusBanner.value = err.localizedMessage ?: "No se pudo fijar" }
        }
    }

    fun deleteHostedMedia(mediaId: String) {
        viewModelScope.launch {
            repository.deleteHostedMedia(mediaId)
                .onSuccess { _statusBanner.value = "Eliminado de Mi Servidor" }
                .onFailure { err -> _statusBanner.value = err.localizedMessage ?: "No se pudo eliminar" }
        }
    }

    fun addEpisodeToHostedSeries(
        mediaId: String,
        seasonNumber: Int,
        episodeNumber: Int,
        title: String,
        streamUrl: String,
        vidhideUrl: String = ""
    ) {
        viewModelScope.launch {
            val cleanPrimary = streamUrl.trim()
            val cleanVidHide = vidhideUrl.trim().ifBlank {
                if (VidHideHostingService.isVidHideUrl(cleanPrimary)) {
                    VidHideHostingService.normalizeVidHideEmbedUrl(cleanPrimary)
                } else ""
            }
            repository.addHostedEpisode(
                mediaId = mediaId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                title = title,
                streamUrl = cleanPrimary.ifBlank { cleanVidHide },
                vidhideUrl = cleanVidHide
            ).onSuccess {
                _statusBanner.value = "Episodio T${seasonNumber.coerceAtLeast(1)}·E${episodeNumber.coerceAtLeast(1)} guardado"
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo añadir el episodio"
            }
        }
    }

    fun deleteHostedEpisode(mediaId: String, episodeId: String) {
        viewModelScope.launch {
            repository.deleteHostedEpisode(mediaId, episodeId)
                .onSuccess { _statusBanner.value = "Episodio eliminado" }
                .onFailure { err -> _statusBanner.value = err.localizedMessage ?: "No se pudo eliminar el episodio" }
        }
    }

    fun saveExtractedDetailToPersonalServer(detail: ExtractedMediaDetail) {
        val item = detail.item
        val vidhideCandidate = detail.streams
            .firstOrNull { VidHideHostingService.isVidHideUrl(it.url) }
            ?.url
            .orEmpty()
        val bestDirect = detail.streams
            .firstOrNull { it.isDirectMedia }
            ?.url
            ?: detail.streams.firstOrNull()?.url
            ?: item.directStreamUrl.takeIf { it.isNotBlank() }
            ?: item.detailUrl
        val backup = detail.streams.drop(1).firstOrNull()?.url.orEmpty()
        val episodesToHost = detail.episodes.take(150).mapNotNull { ep ->
            val epPrimary = ep.directStreamUrl.ifBlank { ep.detailUrl }
            if (!epPrimary.startsWith("http", ignoreCase = true)) return@mapNotNull null
            HostedEpisode(
                seasonNumber = ep.seasonNumber.coerceAtLeast(1),
                episodeNumber = ep.episodeNumber.coerceAtLeast(1),
                title = ep.title,
                streamUrl = epPrimary,
                vidhideUrl = if (VidHideHostingService.isVidHideUrl(epPrimary)) {
                    VidHideHostingService.normalizeVidHideEmbedUrl(epPrimary)
                } else ""
            )
        }
        viewModelScope.launch {
            repository.addHostedMedia(
                title = item.title,
                mediaType = item.mediaType.wireValue,
                streamUrl = bestDirect,
                vidhideUrl = if (vidhideCandidate.isNotBlank()) {
                    VidHideHostingService.normalizeVidHideEmbedUrl(vidhideCandidate)
                } else "",
                backupStreamUrl = backup,
                posterUrl = item.posterUrl,
                synopsis = detail.fullSynopsis,
                year = detail.year.ifBlank { item.year },
                qualityLabel = item.qualityHint.ifBlank {
                    if (vidhideCandidate.isNotBlank()) "VidHide HD" else "Directo"
                },
                originPageUrl = item.detailUrl,
                sourceLabel = item.sourceName.ifBlank { PERSONAL_SERVER_SOURCE_NAME },
                pinned = false,
                initialEpisodes = episodesToHost
            ).onSuccess {
                _statusBanner.value = "Guardado en Mi Servidor: ${item.title}"
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo guardar en Mi Servidor"
            }
        }
    }

    fun saveQuickLinkToPersonalServer(
        title: String,
        pageUrl: String,
        streamUrl: String,
        posterUrl: String = "",
        mediaType: MediaType = MediaType.MOVIE
    ) {
        val cleanStream = streamUrl.trim().ifBlank { pageUrl.trim() }
        val vidhideCandidate = listOf(cleanStream, pageUrl)
            .firstOrNull { VidHideHostingService.isVidHideUrl(it) }
            ?.let { VidHideHostingService.normalizeVidHideEmbedUrl(it) }
            .orEmpty()
        val quality = when {
            vidhideCandidate.isNotBlank() -> "VidHide HD"
            cleanStream.contains(".m3u8", true) -> "HLS Directo"
            cleanStream.contains(".mp4", true) -> "MP4 Directo"
            else -> "Directo"
        }
        hostMediaOnPersonalServer(
            title = title.trim().ifBlank { "Video guardado" },
            mediaType = mediaType,
            primaryUrl = cleanStream,
            vidhideUrl = vidhideCandidate,
            posterUrl = posterUrl,
            qualityLabel = quality,
            originPageUrl = pageUrl
        )
    }

    // --- Offline Downloads Management ---

    fun setWifiOnlyDownloads(enabled: Boolean) {
        _wifiOnlyDownloads.value = enabled
        downloadCoordinator?.setWifiOnlyEnabled(enabled)
        _statusBanner.value = if (enabled) {
            "Descargas restringidas a Wi-Fi"
        } else {
            "Descargas habilitadas en Wi-Fi y datos móviles"
        }
    }

    fun dismissPendingDownloadSelection() {
        _pendingDownloadSelection.value = null
    }

    fun prepareDownload(detail: ExtractedMediaDetail, episode: ExtractedEpisode? = null) {
        val coordinator = downloadCoordinator
        if (coordinator == null) {
            _statusBanner.value = "El gestor de descargas no está disponible en esta sesión."
            return
        }
        viewModelScope.launch {
            _isPreparingDownload.value = true
            val result = coordinator.prepareQualityOptions(detail, episode)
            _isPreparingDownload.value = false
            result.onSuccess { options ->
                _pendingDownloadSelection.value = PendingDownloadSelection(
                    detail = detail,
                    episode = episode,
                    options = options
                )
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "No se pudo preparar la descarga offline."
            }
        }
    }

    fun confirmAndStartDownload(
        detail: ExtractedMediaDetail,
        episode: ExtractedEpisode?,
        selectedOption: com.streamnext.app.data.model.DownloadQualityOption,
        wifiOnly: Boolean
    ) {
        val coordinator = downloadCoordinator ?: return
        _pendingDownloadSelection.value = null
        _wifiOnlyDownloads.value = wifiOnly
        viewModelScope.launch {
            coordinator.enqueueDownload(
                userId = currentUserId,
                detail = detail,
                episode = episode,
                selectedOption = selectedOption,
                wifiOnly = wifiOnly
            ).onSuccess { entity ->
                _statusBanner.value = if (entity.statusEnum() == com.streamnext.app.data.model.OfflineDownloadStatus.WAITING_WIFI) {
                    "En cola (esperando Wi-Fi): ${entity.title}"
                } else {
                    "Descarga iniciada: ${entity.title}"
                }
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Error al iniciar la descarga."
            }
        }
    }

    fun downloadSeasonBatch(
        detail: ExtractedMediaDetail,
        seasonNumber: Int,
        wifiOnly: Boolean = _wifiOnlyDownloads.value
    ) {
        val coordinator = downloadCoordinator ?: return
        val seasonEpisodes = detail.episodes
            .filter { it.seasonNumber == seasonNumber }
            .sortedBy { it.episodeNumber }
        if (seasonEpisodes.isEmpty()) {
            _statusBanner.value = "No hay episodios en la temporada $seasonNumber."
            return
        }
        viewModelScope.launch {
            _isPreparingDownload.value = true
            var enqueuedCount = 0
            for (ep in seasonEpisodes) {
                val optionsRes = coordinator.prepareQualityOptions(detail, ep)
                val firstOption = optionsRes.getOrNull()?.firstOrNull()
                if (firstOption != null) {
                    val res = coordinator.enqueueDownload(
                        userId = currentUserId,
                        detail = detail,
                        episode = ep,
                        selectedOption = firstOption,
                        wifiOnly = wifiOnly
                    )
                    if (res.isSuccess) enqueuedCount++
                }
            }
            _isPreparingDownload.value = false
            _statusBanner.value = if (enqueuedCount > 0) {
                "Se pusieron en cola $enqueuedCount episodios de la Temporada $seasonNumber"
            } else {
                "No se encontraron enlaces directos descargables en esta temporada."
            }
        }
    }

    fun pauseOfflineDownload(downloadId: String) {
        viewModelScope.launch {
            downloadCoordinator?.pauseDownload(downloadId)
        }
    }

    fun resumeOfflineDownload(downloadId: String) {
        viewModelScope.launch {
            downloadCoordinator?.resumeDownload(downloadId)
        }
    }

    fun retryOfflineDownload(downloadId: String) {
        viewModelScope.launch {
            downloadCoordinator?.retryDownload(downloadId)
        }
    }

    fun deleteOfflineDownload(downloadId: String) {
        viewModelScope.launch {
            downloadCoordinator?.removeDownload(downloadId)
            _statusBanner.value = "Descarga eliminada"
        }
    }

    fun clearFailedOfflineDownloads() {
        viewModelScope.launch {
            downloadCoordinator?.clearFailedDownloads(currentUserId)
            _statusBanner.value = "Descargas fallidas limpiadas"
        }
    }

    fun playOfflineDownload(entity: com.streamnext.app.data.room.OfflineDownloadEntity) {
        if (entity.statusEnum() != com.streamnext.app.data.model.OfflineDownloadStatus.COMPLETED) {
            _statusBanner.value = "Espera a que termine la descarga para reproducir sin conexión."
            return
        }
        val headersMap = buildMap {
            if (entity.userAgent.isNotBlank()) put("User-Agent", entity.userAgent)
            if (entity.refererUrl.isNotBlank()) put("Referer", entity.refererUrl)
            if (entity.originUrl.isNotBlank()) put("Origin", entity.originUrl)
        }
        val stream = ExtractedStream(
            label = "Offline · ${entity.qualityLabel}",
            url = entity.streamUrl,
            isDirectMedia = true,
            refererUrl = entity.refererUrl,
            originUrl = entity.originUrl,
            userAgent = entity.userAgent,
            customHeaders = headersMap
        )

        val siblingSeriesEntities = if (entity.seriesTitle.isNotBlank()) {
            offlineDownloadsState.value
                .filter {
                    it.seriesTitle.equals(entity.seriesTitle, ignoreCase = true) &&
                        it.statusEnum() == com.streamnext.app.data.model.OfflineDownloadStatus.COMPLETED
                }
                .sortedWith(
                    compareBy<com.streamnext.app.data.room.OfflineDownloadEntity> { it.seasonNumber }
                        .thenBy { it.episodeNumber }
                )
        } else {
            emptyList()
        }

        val offlineEpisodes = siblingSeriesEntities.map { ep ->
            ExtractedEpisode(
                seasonNumber = ep.seasonNumber.coerceAtLeast(1),
                episodeNumber = ep.episodeNumber.coerceAtLeast(1),
                title = ep.episodeTitle.ifBlank { ep.title },
                detailUrl = ep.detailUrl,
                directStreamUrl = ep.streamUrl
            )
        }
        val currentEpIdx = siblingSeriesEntities.indexOfFirst { it.downloadId == entity.downloadId }

        _isPlayerMinimized.value = false
        val session = ActivePlaybackSession(
            title = entity.seriesTitle.ifBlank { entity.title },
            subtitle = if (entity.seriesTitle.isNotBlank()) {
                "Offline · T${entity.seasonNumber.coerceAtLeast(1)} · E${entity.episodeNumber.coerceAtLeast(1)}"
            } else {
                "Reproducción offline · ${entity.qualityLabel}"
            },
            streams = listOf(stream),
            initialStreamIndex = 0,
            detailUrl = entity.detailUrl,
            posterUrl = entity.posterUrl,
            sourceName = "Descargas Offline",
            mediaType = MediaType.fromWire(entity.mediaType),
            episodes = offlineEpisodes,
            currentEpisodeIndex = currentEpIdx,
            suggestedResolutionPreference = resolvePlaybackResolutionPreference(),
            isOfflinePlayback = true,
            offlineDownloadId = entity.downloadId
        )
        refreshedPlaybackKeys.clear()
        _activePlayback.value = session
    }

    fun getOfflineCacheSizeBytes(): Long {
        val ctx = appContext ?: return 0L
        return com.streamnext.app.data.downloads.DownloadCacheHolder.getCacheSizeBytes(ctx)
    }

    // ------------------------------------------------------------------
    // Funciones nuevas (v1.1.3): avisos de episodios, subtítulos
    // automáticos, telemetría anónima y descarga del siguiente episodio.
    // Todo se engancha en puntos que YA recorrían estas rutas, así que no
    // se añade ningún trabajo al camino de reproducción cuando la opción
    // está apagada.
    // ------------------------------------------------------------------

    /**
     * Avisos de episodios nuevos: compara el conteo conocido de cada serie
     * seguida con el del detalle que se acaba de abrir. Solo notifica si
     * creció (nunca al revés) y guarda el máximo visto.
     */
    private fun notifyEpisodeUpdatesIfNeeded(detail: ExtractedMediaDetail) {
        val context = appContext ?: return
        if (detail.episodes.isEmpty()) return
        val key = EpisodeUpdateDetector.seriesKey(detail.item.detailUrl, detail.item.title)
        viewModelScope.launch {
            val updates = withContext(Dispatchers.IO) {
                val current = mapOf(key to (detail.item.title to detail.episodes.size))
                val updates = EpisodeUpdateDetector.detect(
                    known = NewEpisodeNotifier.knownCounts(context),
                    current = current
                )
                NewEpisodeNotifier.recordSeriesTitle(context, key, detail.item.title)
                NewEpisodeNotifier.recordCounts(context, mapOf(key to detail.episodes.size))
                updates
            }
            if (updates.isNotEmpty()) {
                NewEpisodeNotifier.notifyNewEpisodes(context, updates)
            }
        }
    }

    /** ¿Red sin medidor (WiFi/Ethernet)? Para decidir descargas automáticas. */
    private fun isUnmeteredNetwork(): Boolean {
        val context = appContext ?: return false
        return runCatching {
            val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager
                if (cm == null) return false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.type == android.net.ConnectivityManager.TYPE_WIFI
            }
        }.getOrDefault(false)
    }

    /**
     * Descarga automática del SIGUIENTE episodio mientras se reproduce el
     * actual (solo si el usuario la activó y hay red sin medidor). Reusa el
     * coordinador de descargas existente: misma cola, misma calidad elegida
     * por el usuario.
     */
    private fun maybeAutoDownloadNextEpisode(
        detail: ExtractedMediaDetail,
        sortedEpisodes: List<ExtractedEpisode>,
        currentIndex: Int
    ) {
        val context = appContext ?: return
        val coordinator = downloadCoordinator ?: return
        val prefs = StreamNextPreferences.get(context)
        if (!prefs.autoNextEpisodeDownload) return
        if (!isUnmeteredNetwork()) return
        val next = sortedEpisodes.getOrNull(currentIndex + 1) ?: return
        viewModelScope.launch {
            // prepareQualityOptions ya devuelve Result: no hace falta runCatching.
            val option = coordinator.prepareQualityOptions(detail, next)
                .getOrNull()
                ?.firstOrNull()
                ?: return@launch
            val result = coordinator.enqueueDownload(
                userId = historyUserId,
                detail = detail,
                episode = next,
                selectedOption = option,
                wifiOnly = true
            )
            result.onSuccess { entity ->
                _statusBanner.value =
                    "Descargando el siguiente episodio: ${entity.title}"
            }.onFailure {
                // Silencioso a propósito: es una cortesía, no un error del usuario.
            }
        }
    }

    /**
     * Subtítulos automáticos: si la fuente no trae pista y el usuario pegó su
     * API key de OpenSubtitles, baja el .srt y lo deja en caché para que el
     * reproductor lo adjunte como pista más.
     */
    private fun maybeDownloadAutoSubtitles(session: ActivePlaybackSession) {
        val context = appContext ?: return
        if (session.isOfflinePlayback) return
        val prefs = StreamNextPreferences.get(context)
        if (!prefs.autoSubtitles) return
        val apiKey = prefs.openSubtitlesApiKey
        if (apiKey.isBlank()) return
        val key = autoSubtitleCacheKey(session)
        if (key.isBlank()) return
        if (AutoSubtitleStore.has(key)) return
        val season = session.episodes.getOrNull(session.currentEpisodeIndex)?.seasonNumber
        val episode = session.episodes.getOrNull(session.currentEpisodeIndex)?.episodeNumber
        viewModelScope.launch {
            val downloaded = withContext(Dispatchers.IO) {
                runCatching {
                    SubtitleAutoDownloader.fetchBestSubtitle(
                        apiKey = apiKey,
                        title = session.title,
                        year = session.year.toIntOrNull(),
                        season = season,
                        episode = episode,
                        language = prefs.subtitleLanguage
                    )
                }.getOrNull()
            } ?: return@launch
            val file = AutoSubtitleStore.write(
                key = key,
                srtText = downloaded.srtText,
                cacheDir = context.cacheDir
            )
            if (!file.isNullOrBlank()) {
                AutoSubtitleStore.put(key, file, downloaded.language)
            }
        }
    }

    /** Clave estable por detalle+episodio para la caché de subtítulos. */
    private fun autoSubtitleCacheKey(session: ActivePlaybackSession): String =
        AutoSubtitleStore.keyFor(
            detailUrl = session.detailUrl,
            title = session.title,
            episodeIndex = session.currentEpisodeIndex
        )

    /** Reporte ANÓNIMO de fallo (solo host + categoría), si el usuario lo permite. */
    private fun reportPlaybackFailure(failedUrl: String, errorReason: String, httpCode: Int) {
        val context = appContext ?: return
        val category = buildString {
            append(PlaybackTelemetry.sanitizeCategory(errorReason))
            if (httpCode > 0) append("_http_").append(httpCode)
        }
        PlaybackTelemetry.record(
            context = context,
            kind = "playback_failure",
            url = failedUrl,
            category = category
        )
    }

    private companion object {
        const val TAG = "CineHubVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
        const val PREF_DISABLED_KEY_PREFIX = "disabled_presets_v2"
        const val PREF_DISABLED_CUSTOM_KEY_PREFIX = "disabled_custom_sources_v1"
        const val PREF_GLOBAL_SEARCH_KEY_PREFIX = "global_search_enabled_v2"
        const val PREF_CURRENT_PROVIDER_KEY_PREFIX = "current_provider_id_v1"
        // Antes 5,5 s: el escaneo de salud competía por CPU/red con el refresh
        // del catálogo justo al abrir (primeros segundos = fluidez percibida).
        // 30 s: el arranque va limpio y la reparación silenciosa igual ocurre.
        const val STARTUP_HEALTH_SCAN_DELAY_MS = 30_000L
        const val SEARCH_EMIT_THROTTLE_MS = 160L
        // 180 ms emitía el catálogo completo ~5 veces por segundo durante la
        // carga: cada emisión re-derivaba y re-compaginaba toda la Home en el
        // hilo principal (tirones). 450 ms sigue viéndose progresivo y cuesta
        // menos de la mitad de recomposiciones; la emisión final no cambia.
        const val CATALOG_EMIT_THROTTLE_MS = 450L
        const val HOME_FEED_PRESET_LIMIT_STANDARD = 14
        const val HOME_FEED_PRESET_LIMIT_LOW_END = 8

        val STREAMING_PRIORITY_PRESET_IDS: Set<String> = setOf(
            "preset_cinecalidad",
            "preset_cuevana",
            "preset_cuevana_pro",
            "preset_cuevana_hd",
            "preset_sololatino",
            "preset_poseidon",
            "preset_flixlatam",
            "preset_seriesflix",
            "preset_pelisplushd",
            "preset_pelisflix",
            "preset_tioplus",
            "preset_cine24h",
            "preset_animeflv",
            "preset_tioanime",
            "preset_jkanime",
            "preset_monoschinos",
            "preset_gnula",
            "preset_repelisplus",
            "preset_inkapelis",
            "preset_hdfull",
            "preset_doramasflix",
            "preset_archive_films",
            "preset_archive_tv",
            "preset_archive_docs"
        )
    }
}

fun List<CatalogMediaItem>.sortedByOption(option: CatalogSortOption): List<CatalogMediaItem> {
    return when (option) {
        CatalogSortOption.RELEVANCE -> sortedWith(
            compareByDescending<CatalogMediaItem> { it.posterUrl.isNotBlank() }
                .thenByDescending { it.year.toIntOrNull() ?: 0 }
        )
        CatalogSortOption.TITLE_ASC -> sortedBy { it.title.lowercase() }
        CatalogSortOption.TITLE_DESC -> sortedByDescending { it.title.lowercase() }
        CatalogSortOption.YEAR_DESC -> sortedWith(
            compareByDescending<CatalogMediaItem> { it.year.toIntOrNull() ?: 0 }
                .thenBy { it.title.lowercase() }
        )
        CatalogSortOption.SOURCE -> sortedWith(
            compareBy<CatalogMediaItem> { it.sourceName.lowercase() }
                .thenBy { it.title.lowercase() }
        )
    }
}
