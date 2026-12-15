package com.streamnext.app.data.downloads

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import com.streamnext.app.data.extractor.DefaultWebPageFetcher
import com.streamnext.app.data.extractor.VidHideHostingService
import com.streamnext.app.data.extractor.VidHidePreferences
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.DownloadQualityOption
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.OfflineDownloadStatus
import com.streamnext.app.data.room.LocalOfflineDownloadRepository
import com.streamnext.app.data.room.OfflineDownloadEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI
import kotlin.coroutines.resume

@OptIn(UnstableApi::class)
class OfflineDownloadCoordinator(
    private val context: Context,
    private val repository: LocalOfflineDownloadRepository,
    private val extractor: WebCatalogExtractor,
    private val vidHideService: VidHideHostingService = VidHideHostingService()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var progressPollingJob: Job? = null
    private var listenerAttached = false

    fun isWifiOnlyEnabled(): Boolean = prefs.getBoolean(KEY_WIFI_ONLY, true)

    fun setWifiOnlyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        val req = buildRequirements(enabled)
        runCatching {
            DownloadService.sendSetRequirements(
                appContext,
                CineHubDownloadService::class.java,
                req,
                false
            )
        }
    }

    fun attachAndSync() {
        val dm = runCatching { DownloadCacheHolder.getDownloadManager(appContext) }.getOrNull() ?: return
        if (!listenerAttached) {
            listenerAttached = true
            dm.addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?
                ) {
                    scope.launch {
                        syncDownloadToRoom(download, finalException)
                        ensurePollingIfNeeded(downloadManager)
                    }
                }

                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                    scope.launch {
                        repository.deleteById(download.request.id)
                    }
                }

                override fun onRequirementsStateChanged(
                    downloadManager: DownloadManager,
                    requirements: Requirements,
                    notMetRequirements: Int
                ) {
                    scope.launch {
                        syncAllActiveDownloads(downloadManager, notMetRequirements)
                    }
                }
            })
        }

        scope.launch {
            runCatching {
                val cursor = dm.downloadIndex.getDownloads()
                cursor.use {
                    while (it.moveToNext()) {
                        syncDownloadToRoom(it.download, null)
                    }
                }
                ensurePollingIfNeeded(dm)
            }
        }
    }

    private fun ensurePollingIfNeeded(dm: DownloadManager) {
        val hasActive = dm.currentDownloads.any {
            it.state == Download.STATE_DOWNLOADING ||
                it.state == Download.STATE_QUEUED ||
                it.state == Download.STATE_RESTARTING
        }
        if (hasActive && progressPollingJob?.isActive != true) {
            progressPollingJob = scope.launch {
                while (isActive) {
                    val active = dm.currentDownloads
                    if (active.isEmpty()) break
                    active.forEach { d -> syncDownloadToRoom(d, null) }
                    delay(1_100L)
                }
            }
        }
    }

    private suspend fun syncAllActiveDownloads(dm: DownloadManager, notMetRequirements: Int) {
        dm.currentDownloads.forEach { d ->
            val waitingWifi = notMetRequirements != 0 &&
                d.state == Download.STATE_QUEUED &&
                isWifiOnlyEnabled()
            if (waitingWifi) {
                repository.updateProgress(
                    downloadId = d.request.id,
                    status = OfflineDownloadStatus.WAITING_WIFI.wireValue,
                    progressPercent = normalizePercent(d.percentDownloaded),
                    bytesDownloaded = d.bytesDownloaded,
                    contentLengthBytes = d.contentLength,
                    errorMessage = ""
                )
            } else {
                syncDownloadToRoom(d, null)
            }
        }
    }

    private suspend fun syncDownloadToRoom(download: Download, finalException: Exception?) {
        val id = download.request.id
        repository.getById(id) ?: return
        val status = when (download.state) {
            Download.STATE_COMPLETED -> OfflineDownloadStatus.COMPLETED
            Download.STATE_FAILED -> OfflineDownloadStatus.FAILED
            Download.STATE_STOPPED -> {
                if (download.stopReason == STOP_REASON_USER_PAUSED) {
                    OfflineDownloadStatus.PAUSED
                } else {
                    OfflineDownloadStatus.PAUSED
                }
            }
            Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> OfflineDownloadStatus.DOWNLOADING
            Download.STATE_QUEUED -> {
                val dm = runCatching { DownloadCacheHolder.getDownloadManager(appContext) }.getOrNull()
                if (dm != null && dm.notMetRequirements != 0 && isWifiOnlyEnabled()) {
                    OfflineDownloadStatus.WAITING_WIFI
                } else {
                    OfflineDownloadStatus.QUEUED
                }
            }
            else -> OfflineDownloadStatus.QUEUED
        }

        val errMsg = when {
            status == OfflineDownloadStatus.FAILED -> {
                finalException?.localizedMessage
                    ?: "Error al descargar (código ${download.failureReason})"
            }
            else -> ""
        }

        val pct = if (status == OfflineDownloadStatus.COMPLETED) {
            100f
        } else {
            normalizePercent(download.percentDownloaded)
        }

        repository.updateProgress(
            downloadId = id,
            status = status.wireValue,
            progressPercent = pct,
            bytesDownloaded = download.bytesDownloaded.coerceAtLeast(0L),
            contentLengthBytes = download.contentLength,
            errorMessage = errMsg
        )
    }

    suspend fun prepareQualityOptions(
        detail: ExtractedMediaDetail,
        episode: ExtractedEpisode? = null
    ): Result<List<DownloadQualityOption>> = withContext(Dispatchers.IO) {
        val pageUrl = episode?.detailUrl?.ifBlank { detail.item.detailUrl } ?: detail.item.detailUrl
        val rawStreams = if (episode != null) {
            val fastDirect = episode.directStreamUrl.takeIf {
                it.startsWith("http", ignoreCase = true)
            }?.let { directUrl ->
                listOf(
                    ExtractedStream(
                        label = VideoStreamExtractor.streamLabelForUrl(directUrl, detail.item.sourceName),
                        url = directUrl,
                        isDirectMedia = VideoStreamExtractor.isDirectVideoUrl(directUrl) ||
                            VidHideHostingService.isVidHideUrl(directUrl).not() && directUrl.contains(".m3u8", true),
                        refererUrl = pageUrl
                    )
                )
            }.orEmpty()
            val extracted = extractor.extractEpisodeStreams(
                episode = episode,
                refererUrl = detail.item.detailUrl,
                useDesktopMode = detail.item.useDesktopMode
            ).getOrDefault(emptyList())
            VideoStreamExtractor.rankAndDeduplicateStreams(fastDirect + extracted)
        } else {
            VideoStreamExtractor.rankAndDeduplicateStreams(detail.streams)
        }.filterNot {
            VideoStreamExtractor.isLikelyWebPageNotEmbed(it.url, pageUrl) ||
                it.url.startsWith("http://127.0.0.1", ignoreCase = true) ||
                it.url.startsWith("http://localhost", ignoreCase = true)
        }

        val resolvedStreams = resolveDirectStreamsForOffline(
            rawStreams = rawStreams,
            pageUrl = pageUrl,
            useDesktopMode = detail.item.useDesktopMode
        )

        val directPlayable = resolvedStreams.filter {
            it.isDirectMedia || VideoStreamExtractor.isDirectVideoUrl(it.url)
        }

        if (directPlayable.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("No se encontró un enlace MP4 o HLS (.m3u8) descargable en los servidores de este título.")
            )
        }

        val bestStream = directPlayable.first()
        val isHls = bestStream.url.contains(".m3u8", ignoreCase = true) ||
            bestStream.label.contains("HLS", ignoreCase = true)

        val options = mutableListOf<DownloadQualityOption>()
        if (isHls) {
            val probedVariants = probeHlsQualities(bestStream)
            if (probedVariants.isNotEmpty()) {
                options.add(
                    DownloadQualityOption(
                        id = "hls_auto_${bestStream.url.hashCode()}",
                        label = "Auto · Máxima calidad",
                        formatBadge = "HLS",
                        stream = bestStream,
                        maxHeightPx = null,
                        maxBitrateBps = null,
                        estimatedSizeLabel = "Adaptativo"
                    )
                )
                options.addAll(probedVariants)
            } else {
                options.addAll(
                    listOf(
                        DownloadQualityOption(
                            id = "hls_auto_${bestStream.url.hashCode()}",
                            label = "Auto · Máxima disponible",
                            formatBadge = "HLS",
                            stream = bestStream,
                            maxHeightPx = null,
                            maxBitrateBps = null,
                            estimatedSizeLabel = "Original"
                        ),
                        DownloadQualityOption(
                            id = "hls_1080_${bestStream.url.hashCode()}",
                            label = "Full HD · 1080p",
                            formatBadge = "HLS 1080p",
                            stream = bestStream,
                            maxHeightPx = 1080,
                            maxBitrateBps = 5_500_000,
                            estimatedSizeLabel = "~1.5 GB / h"
                        ),
                        DownloadQualityOption(
                            id = "hls_720_${bestStream.url.hashCode()}",
                            label = "HD · 720p (Equilibrado)",
                            formatBadge = "HLS 720p",
                            stream = bestStream,
                            maxHeightPx = 720,
                            maxBitrateBps = 2_800_000,
                            estimatedSizeLabel = "~800 MB / h"
                        ),
                        DownloadQualityOption(
                            id = "hls_480_${bestStream.url.hashCode()}",
                            label = "SD · 480p (Ahorro)",
                            formatBadge = "HLS 480p",
                            stream = bestStream,
                            maxHeightPx = 480,
                            maxBitrateBps = 1_200_000,
                            estimatedSizeLabel = "~400 MB / h"
                        )
                    )
                )
            }
        }

        directPlayable.forEachIndexed { idx, stream ->
            if (idx == 0 && isHls) return@forEachIndexed
            val formatBadge = when {
                stream.url.contains(".mp4", ignoreCase = true) -> "MP4"
                stream.url.contains(".m3u8", ignoreCase = true) -> "HLS"
                stream.url.contains(".mkv", ignoreCase = true) -> "MKV"
                else -> "Directo"
            }
            val sizeLabel = if (idx == 0) probeContentLengthLabel(stream) else ""
            options.add(
                DownloadQualityOption(
                    id = "direct_${idx}_${stream.url.hashCode()}",
                    label = stream.label.ifBlank { "Servidor ${idx + 1}" },
                    formatBadge = formatBadge,
                    stream = stream,
                    estimatedSizeLabel = sizeLabel
                )
            )
        }

        Result.success(options.distinctBy { "${it.label}|${it.stream.url}|${it.maxHeightPx}" })
    }

    suspend fun enqueueDownload(
        userId: String,
        detail: ExtractedMediaDetail,
        episode: ExtractedEpisode?,
        selectedOption: DownloadQualityOption,
        wifiOnly: Boolean
    ): Result<OfflineDownloadEntity> = withContext(Dispatchers.IO) {
        val cleanUrl = selectedOption.stream.url.trim()
        if (!cleanUrl.startsWith("http", ignoreCase = true) ||
            cleanUrl.startsWith("http://127.0.0.1", ignoreCase = true)
        ) {
            return@withContext Result.failure(
                IllegalArgumentException("URL inválida para descarga offline: $cleanUrl")
            )
        }

        val downloadId = buildDownloadId(detail.item.detailUrl, episode)
        val requestHeaders = buildHeadersForStream(selectedOption.stream, detail.item.detailUrl)
        DownloadCacheHolder.registerHeaders(appContext, cleanUrl, requestHeaders)

        val request = buildDownloadRequest(
            downloadId = downloadId,
            titleLabel = if (episode != null) {
                "${detail.item.title} T${episode.seasonNumber}·E${episode.episodeNumber}"
            } else {
                detail.item.title
            },
            option = selectedOption
        )

        val now = System.currentTimeMillis()
        val initialStatus = if (wifiOnly && !isUnmeteredNetworkConnected()) {
            OfflineDownloadStatus.WAITING_WIFI
        } else {
            OfflineDownloadStatus.QUEUED
        }

        val entity = OfflineDownloadEntity(
            downloadId = downloadId,
            userId = userId,
            mediaType = if (episode != null || detail.item.mediaType == MediaType.SERIES) {
                MediaType.SERIES.wireValue
            } else {
                MediaType.MOVIE.wireValue
            },
            title = if (episode != null) {
                "T${episode.seasonNumber} · E${episode.episodeNumber} · ${episode.title}"
            } else {
                detail.item.title
            },
            seriesTitle = if (episode != null) detail.item.title else "",
            seasonNumber = episode?.seasonNumber ?: 0,
            episodeNumber = episode?.episodeNumber ?: 0,
            episodeTitle = episode?.title ?: "",
            posterUrl = detail.item.posterUrl,
            detailUrl = episode?.detailUrl?.ifBlank { detail.item.detailUrl } ?: detail.item.detailUrl,
            sourceName = detail.item.sourceName,
            streamUrl = cleanUrl,
            refererUrl = selectedOption.stream.refererUrl.ifBlank { detail.item.detailUrl },
            originUrl = selectedOption.stream.originUrl,
            userAgent = selectedOption.stream.userAgent.ifBlank { DefaultWebPageFetcher.DESKTOP_UA },
            headersJson = serializeHeaders(requestHeaders),
            qualityLabel = selectedOption.label,
            status = initialStatus.wireValue,
            progressPercent = 0f,
            bytesDownloaded = 0L,
            contentLengthBytes = -1L,
            errorMessage = "",
            createdAtMillis = now,
            updatedAtMillis = now
        )

        repository.upsert(entity)
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()

        runCatching {
            DownloadService.sendSetRequirements(
                appContext,
                CineHubDownloadService::class.java,
                buildRequirements(wifiOnly),
                false
            )
            DownloadService.sendAddDownload(
                appContext,
                CineHubDownloadService::class.java,
                request,
                false
            )
            attachAndSync()
        }.onFailure { err ->
            repository.updateProgress(
                downloadId = downloadId,
                status = OfflineDownloadStatus.FAILED.wireValue,
                progressPercent = 0f,
                bytesDownloaded = 0L,
                contentLengthBytes = -1L,
                errorMessage = err.localizedMessage ?: "No se pudo iniciar el servicio de descargas"
            )
            return@withContext Result.failure(err)
        }

        Result.success(entity)
    }

    suspend fun pauseDownload(downloadId: String) = withContext(Dispatchers.IO) {
        runCatching {
            DownloadService.sendSetStopReason(
                appContext,
                CineHubDownloadService::class.java,
                downloadId,
                STOP_REASON_USER_PAUSED,
                false
            )
        }
        val existing = repository.getById(downloadId)
        if (existing != null) {
            repository.updateProgress(
                downloadId = downloadId,
                status = OfflineDownloadStatus.PAUSED.wireValue,
                progressPercent = existing.progressPercent,
                bytesDownloaded = existing.bytesDownloaded,
                contentLengthBytes = existing.contentLengthBytes
            )
        }
    }

    suspend fun resumeDownload(downloadId: String) = withContext(Dispatchers.IO) {
        val existing = repository.getById(downloadId)
        if (existing != null) {
            restoreHeadersFromEntity(existing)
            val nextStatus = if (isWifiOnlyEnabled() && !isUnmeteredNetworkConnected()) {
                OfflineDownloadStatus.WAITING_WIFI
            } else {
                OfflineDownloadStatus.QUEUED
            }
            repository.updateProgress(
                downloadId = downloadId,
                status = nextStatus.wireValue,
                progressPercent = existing.progressPercent,
                bytesDownloaded = existing.bytesDownloaded,
                contentLengthBytes = existing.contentLengthBytes
            )
        }
        runCatching {
            DownloadService.sendSetRequirements(
                appContext,
                CineHubDownloadService::class.java,
                buildRequirements(isWifiOnlyEnabled()),
                false
            )
            DownloadService.sendSetStopReason(
                appContext,
                CineHubDownloadService::class.java,
                downloadId,
                Download.STOP_REASON_NONE,
                false
            )
        }
    }

    suspend fun retryDownload(downloadId: String) = withContext(Dispatchers.IO) {
        val existing = repository.getById(downloadId) ?: return@withContext
        val headers = restoreHeadersFromEntity(existing)
        val stream = ExtractedStream(
            label = existing.qualityLabel,
            url = existing.streamUrl,
            isDirectMedia = true,
            refererUrl = existing.refererUrl,
            originUrl = existing.originUrl,
            userAgent = existing.userAgent,
            customHeaders = headers
        )
        val option = DownloadQualityOption(
            id = "retry_${existing.downloadId}",
            label = existing.qualityLabel,
            formatBadge = if (existing.streamUrl.contains(".m3u8", true)) "HLS" else "MP4",
            stream = stream
        )
        val request = buildDownloadRequest(existing.downloadId, existing.title, option)
        val nextStatus = if (isWifiOnlyEnabled() && !isUnmeteredNetworkConnected()) {
            OfflineDownloadStatus.WAITING_WIFI
        } else {
            OfflineDownloadStatus.QUEUED
        }
        repository.updateProgress(
            downloadId = existing.downloadId,
            status = nextStatus.wireValue,
            progressPercent = existing.progressPercent,
            bytesDownloaded = existing.bytesDownloaded,
            contentLengthBytes = existing.contentLengthBytes,
            errorMessage = ""
        )
        runCatching {
            DownloadService.sendSetRequirements(
                appContext,
                CineHubDownloadService::class.java,
                buildRequirements(isWifiOnlyEnabled()),
                false
            )
            DownloadService.sendAddDownload(
                appContext,
                CineHubDownloadService::class.java,
                request,
                false
            )
        }
    }

    suspend fun removeDownload(downloadId: String) = withContext(Dispatchers.IO) {
        runCatching {
            DownloadService.sendRemoveDownload(
                appContext,
                CineHubDownloadService::class.java,
                downloadId,
                false
            )
        }
        repository.deleteById(downloadId)
    }

    suspend fun clearFailedDownloads(userId: String) = withContext(Dispatchers.IO) {
        val all = repository.getAllOnce().filter {
            it.userId == userId && it.statusEnum() == OfflineDownloadStatus.FAILED
        }
        all.forEach { entity ->
            runCatching {
                DownloadService.sendRemoveDownload(
                    appContext,
                    CineHubDownloadService::class.java,
                    entity.downloadId,
                    false
                )
            }
        }
        repository.clearFailed(userId)
    }

    private suspend fun resolveDirectStreamsForOffline(
        rawStreams: List<ExtractedStream>,
        pageUrl: String,
        useDesktopMode: Boolean
    ): List<ExtractedStream> {
        val directOnes = rawStreams.filter {
            it.isDirectMedia || VideoStreamExtractor.isDirectVideoUrl(it.url)
        }.toMutableList()
        if (directOnes.isNotEmpty()) {
            return VideoStreamExtractor.rankAndDeduplicateStreams(directOnes)
        }

        val apiKey = VidHidePreferences.getApiKey(appContext)
        val fetcher = DefaultWebPageFetcher(appContext)
        val streamExtractor = VideoStreamExtractor(fetcher)

        for (candidate in rawStreams.take(5)) {
            if (VidHideHostingService.isVidHideUrl(candidate.url)) {
                val resolved = runCatching {
                    vidHideService.resolveVidHidePlayableStreams(
                        vidhideUrl = candidate.url,
                        refererUrl = candidate.refererUrl.ifBlank { pageUrl },
                        optionalApiKey = apiKey
                    )
                }.getOrDefault(emptyList())
                directOnes.addAll(resolved.filter { it.isDirectMedia || VideoStreamExtractor.isDirectVideoUrl(it.url) })
                if (directOnes.isNotEmpty()) break
            }

            val pageHtml = runCatching {
                withTimeoutOrNull(7_000L) {
                    fetcher.fetchHttp(
                        url = candidate.url,
                        useDesktopMode = useDesktopMode,
                        referer = candidate.refererUrl.ifBlank { pageUrl }
                    )
                }
            }.getOrNull().orEmpty()

            if (pageHtml.isNotBlank()) {
                val extracted = runCatching {
                    val candDoc = Jsoup.parse(pageHtml, candidate.url)
                    streamExtractor.extractStreams(
                        doc = candDoc,
                        rawHtml = pageHtml,
                        pageUrl = candidate.url,
                        useDesktopMode = useDesktopMode
                    )
                }.getOrDefault(emptyList())
                directOnes.addAll(extracted.filter { it.isDirectMedia || VideoStreamExtractor.isDirectVideoUrl(it.url) })
                if (directOnes.isNotEmpty()) break
            }
        }

        return VideoStreamExtractor.rankAndDeduplicateStreams(directOnes)
    }

    private suspend fun probeHlsQualities(stream: ExtractedStream): List<DownloadQualityOption> {
        return withTimeoutOrNull(4_500L) {
            suspendCancellableCoroutine { cont ->
                Handler(Looper.getMainLooper()).post {
                    runCatching {
                        DownloadCacheHolder.registerHeaders(
                            appContext,
                            stream.url,
                            buildHeadersForStream(stream, stream.refererUrl)
                        )
                        val mediaItem = MediaItem.Builder()
                            .setUri(stream.url)
                            .setMimeType(MimeTypes.APPLICATION_M3U8)
                            .build()
                        val helper = DownloadHelper.forMediaItem(
                            appContext,
                            mediaItem,
                            DefaultRenderersFactory(appContext),
                            DownloadCacheHolder.buildUpstreamDataSourceFactory(appContext)
                        )
                        helper.prepare(object : DownloadHelper.Callback {
                            override fun onPrepared(helper: DownloadHelper) {
                                val mapped = mutableListOf<DownloadQualityOption>()
                                runCatching {
                                    if (helper.periodCount > 0) {
                                        val trackGroups = helper.getTrackGroups(0)
                                        val heightsSeen = HashSet<Int>()
                                        for (g in 0 until trackGroups.length) {
                                            val group = trackGroups.get(g)
                                            for (t in 0 until group.length) {
                                                val fmt = group.getFormat(t)
                                                if (fmt.sampleMimeType?.startsWith("video/") == true && fmt.height > 0) {
                                                    if (heightsSeen.add(fmt.height)) {
                                                        val kbps = if (fmt.bitrate > 0) " · ${fmt.bitrate / 1000} kbps" else ""
                                                        val tier = when {
                                                            fmt.height >= 2000 -> "4K UHD"
                                                            fmt.height >= 1000 -> "Full HD"
                                                            fmt.height >= 700 -> "HD"
                                                            else -> "SD"
                                                        }
                                                        mapped.add(
                                                            DownloadQualityOption(
                                                                id = "hls_${fmt.height}_${stream.url.hashCode()}",
                                                                label = "$tier · ${fmt.height}p$kbps",
                                                                formatBadge = "HLS ${fmt.height}p",
                                                                stream = stream,
                                                                maxHeightPx = fmt.height,
                                                                maxBitrateBps = fmt.bitrate.takeIf { it > 0 },
                                                                estimatedSizeLabel = if (fmt.bitrate > 0) {
                                                                    val mbPerHour = (fmt.bitrate.toLong() * 3600L) / (8L * 1024L * 1024L)
                                                                    "~$mbPerHour MB / h"
                                                                } else ""
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                helper.release()
                                if (cont.isActive) {
                                    cont.resume(mapped.sortedByDescending { it.maxHeightPx ?: 0 })
                                }
                            }

                            override fun onPrepareError(helper: DownloadHelper, e: IOException) {
                                helper.release()
                                if (cont.isActive) cont.resume(emptyList())
                            }
                        })
                    }.onFailure {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                }
            }
        }.orEmpty()
    }

    private suspend fun buildDownloadRequest(
        downloadId: String,
        titleLabel: String,
        option: DownloadQualityOption
    ): DownloadRequest {
        val cleanUrl = option.stream.url.trim()
        val mime = VideoStreamExtractor.inferMimeType(cleanUrl, option.stream.label)
        val titleBytes = titleLabel.take(80).toByteArray(Charsets.UTF_8)

        if (option.maxHeightPx != null && (mime == MimeTypes.APPLICATION_M3U8 || cleanUrl.contains(".m3u8", true))) {
            val helperRequest = withTimeoutOrNull(3_500L) {
                suspendCancellableCoroutine<DownloadRequest?> { cont ->
                    Handler(Looper.getMainLooper()).post {
                        runCatching {
                            val mediaItem = MediaItem.Builder()
                                .setUri(cleanUrl)
                                .setMimeType(MimeTypes.APPLICATION_M3U8)
                                .build()
                            val helper = DownloadHelper.forMediaItem(
                                appContext,
                                mediaItem,
                                DefaultRenderersFactory(appContext),
                                DownloadCacheHolder.buildUpstreamDataSourceFactory(appContext)
                            )
                            helper.prepare(object : DownloadHelper.Callback {
                                override fun onPrepared(helper: DownloadHelper) {
                                    val req = runCatching {
                                        val params = DownloadHelper.getDefaultTrackSelectorParameters(appContext)
                                            .buildUpon()
                                            .setMaxVideoSize(Int.MAX_VALUE, option.maxHeightPx)
                                            .apply {
                                                option.maxBitrateBps?.let { setMaxVideoBitrate(it) }
                                            }
                                            .build()
                                        for (p in 0 until helper.periodCount) {
                                            helper.clearTrackSelections(p)
                                            helper.addTrackSelection(p, params)
                                        }
                                        helper.getDownloadRequest(downloadId, titleBytes)
                                    }.getOrNull()
                                    helper.release()
                                    if (cont.isActive) cont.resume(req)
                                }

                                override fun onPrepareError(helper: DownloadHelper, e: IOException) {
                                    helper.release()
                                    if (cont.isActive) cont.resume(null)
                                }
                            })
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
            if (helperRequest != null) return helperRequest
        }

        return DownloadRequest.Builder(downloadId, Uri.parse(cleanUrl))
            .setData(titleBytes)
            .apply {
                if (!mime.isNullOrBlank()) {
                    setMimeType(mime)
                }
            }
            .build()
    }

    private fun probeContentLengthLabel(stream: ExtractedStream): String {
        return runCatching {
            val client = DefaultWebPageFetcher.createStreamingOkHttpClient(4, useHttp1Only = false)
            val reqBuilder = okhttp3.Request.Builder()
                .url(stream.url)
                .head()
            buildHeadersForStream(stream, stream.refererUrl).forEach { (k, v) ->
                reqBuilder.header(k, v)
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                if (len > 0L) formatBytesCompact(len) else ""
            }
        }.getOrDefault("")
    }

    private fun buildHeadersForStream(
        stream: ExtractedStream,
        fallbackDetailUrl: String
    ): Map<String, String> = buildMap {
        put("User-Agent", stream.userAgent.ifBlank { DefaultWebPageFetcher.DESKTOP_UA })
        put("Accept", "*/*")
        val ref = stream.refererUrl.ifBlank { fallbackDetailUrl }
        if (ref.startsWith("http", ignoreCase = true)) {
            put("Referer", ref)
        }
        val explicitOrigin = stream.originUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: extractOrigin(ref)
        if (!explicitOrigin.isNullOrBlank()) {
            put("Origin", explicitOrigin)
        }
        stream.customHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank() && !k.startsWith("X-Allow-", ignoreCase = true)) {
                put(k, v)
            }
        }
    }

    private fun restoreHeadersFromEntity(entity: OfflineDownloadEntity): Map<String, String> {
        val parsed = deserializeHeaders(entity.headersJson).toMutableMap()
        if ("User-Agent" !in parsed) {
            parsed["User-Agent"] = entity.userAgent.ifBlank { DefaultWebPageFetcher.DESKTOP_UA }
        }
        if ("Referer" !in parsed && entity.refererUrl.startsWith("http", ignoreCase = true)) {
            parsed["Referer"] = entity.refererUrl
        }
        if ("Origin" !in parsed && entity.originUrl.startsWith("http", ignoreCase = true)) {
            parsed["Origin"] = entity.originUrl
        }
        DownloadCacheHolder.registerHeaders(appContext, entity.streamUrl, parsed)
        return parsed
    }

    private fun serializeHeaders(headers: Map<String, String>): String {
        val obj = JSONObject()
        headers.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun deserializeHeaders(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(json)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun buildRequirements(wifiOnly: Boolean): Requirements {
        return Requirements(
            if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK
        )
    }

    private fun isUnmeteredNetworkConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun normalizePercent(raw: Float): Float {
        if (raw.isNaN() || raw == C.PERCENTAGE_UNSET.toFloat() || raw < 0f) return 0f
        return raw.coerceIn(0f, 100f)
    }

    private fun extractOrigin(rawUrl: String): String? {
        return runCatching {
            val u = URI(rawUrl)
            val s = u.scheme ?: return@runCatching null
            val h = u.host ?: return@runCatching null
            val p = if (u.port != -1) ":${u.port}" else ""
            "$s://$h$p"
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "streamnext_download_prefs"
        private const val KEY_WIFI_ONLY = "wifi_only_enabled"
        const val STOP_REASON_USER_PAUSED = 100

        fun buildDownloadId(detailUrl: String, episode: ExtractedEpisode?): String {
            val baseHash = detailUrl.trim().hashCode().toUInt().toString(16)
            return if (episode != null) {
                "dl_ep_${baseHash}_s${episode.seasonNumber}_e${episode.episodeNumber}"
            } else {
                "dl_mov_$baseHash"
            }
        }

        fun formatBytesCompact(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(java.util.Locale.US, "%.2f GB", gb)
                mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f MB", mb)
                else -> "${kb.toInt().coerceAtLeast(1)} KB"
            }
        }
    }
}
