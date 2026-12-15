package com.streamnext.app.data.downloads

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.DownloadQualityOption
import com.streamnext.app.data.model.ExtractedEpisode
import com.streamnext.app.data.model.ExtractedMediaDetail
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.OfflineDownloadStatus
import com.streamnext.app.data.room.CineHubDatabase
import com.streamnext.app.data.room.LocalOfflineDownloadRepository
import com.streamnext.app.data.room.OfflineDownloadEntity
import com.streamnext.app.ui.components.DownloadQualitySheet
import com.streamnext.app.ui.screens.DownloadsScreen
import com.streamnext.app.ui.screens.MediaDetailScreen
import com.streamnext.app.ui.theme.CineHubTheme
import com.streamnext.app.ui.viewmodel.UiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineDownloadsSystemTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: CineHubDatabase

    @Before
    fun setupDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, CineHubDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDownDb() {
        db.close()
    }

    @Test
    fun roomDao_persistsUpdatesClearsFailedAndDeletesDownloads() = runBlocking {
        val repo = LocalOfflineDownloadRepository(db.offlineDownloadDao())
        val movieId = OfflineDownloadCoordinator.buildDownloadId("https://site.test/peli/matrix", null)
        val epId = OfflineDownloadCoordinator.buildDownloadId(
            "https://site.test/serie/dark",
            ExtractedEpisode(1, 1, "Secrets", "https://site.test/ep/dark-1")
        )

        val movieEntity = OfflineDownloadEntity(
            downloadId = movieId,
            userId = "user_1",
            mediaType = MediaType.MOVIE.wireValue,
            title = "The Matrix",
            detailUrl = "https://site.test/peli/matrix",
            streamUrl = "https://cdn.site.test/matrix.m3u8",
            qualityLabel = "Full HD · 1080p",
            status = OfflineDownloadStatus.DOWNLOADING.wireValue,
            progressPercent = 42f,
            bytesDownloaded = 210_000_000L,
            contentLengthBytes = 500_000_000L
        )
        val failedEpEntity = OfflineDownloadEntity(
            downloadId = epId,
            userId = "user_1",
            mediaType = MediaType.SERIES.wireValue,
            title = "T1 · E1 · Secrets",
            seriesTitle = "Dark",
            seasonNumber = 1,
            episodeNumber = 1,
            episodeTitle = "Secrets",
            detailUrl = "https://site.test/ep/dark-1",
            streamUrl = "https://cdn.site.test/dark1.mp4",
            qualityLabel = "HD · 720p",
            status = OfflineDownloadStatus.FAILED.wireValue,
            errorMessage = "Timeout de red"
        )

        repo.upsert(movieEntity)
        repo.upsert(failedEpEntity)

        val list1 = repo.observeDownloads("user_1").first()
        assertEquals(2, list1.size)

        repo.updateProgress(
            downloadId = movieId,
            status = OfflineDownloadStatus.COMPLETED.wireValue,
            progressPercent = 100f,
            bytesDownloaded = 500_000_000L,
            contentLengthBytes = 500_000_000L
        )
        val updatedMovie = repo.getById(movieId)
        assertEquals(OfflineDownloadStatus.COMPLETED, updatedMovie?.statusEnum())
        assertEquals(100f, updatedMovie?.progressPercent ?: 0f, 0.01f)

        repo.clearFailed("user_1")
        val listAfterClear = repo.observeDownloads("user_1").first()
        assertEquals(1, listAfterClear.size)
        assertEquals(movieId, listAfterClear.first().downloadId)

        repo.deleteById(movieId)
        assertNull(repo.getById(movieId))
    }

    @Test
    fun coordinatorHelpers_generateDeterministicIdsAndReadableByteSizes() {
        val mov1 = OfflineDownloadCoordinator.buildDownloadId("https://a.test/pelicula/uno", null)
        val mov2 = OfflineDownloadCoordinator.buildDownloadId("https://a.test/pelicula/uno ", null)
        val ep1 = OfflineDownloadCoordinator.buildDownloadId(
            "https://a.test/serie/dos",
            ExtractedEpisode(2, 5, "Cap 5", "https://a.test/ep/5")
        )
        assertEquals(mov1, mov2)
        assertTrue(mov1.startsWith("dl_mov_"))
        assertTrue(ep1.startsWith("dl_ep_") && ep1.endsWith("_s2_e5"))

        assertEquals("0 MB", OfflineDownloadCoordinator.formatBytesCompact(0L))
        assertEquals("512 KB", OfflineDownloadCoordinator.formatBytesCompact(512 * 1024L))
        assertEquals("250.0 MB", OfflineDownloadCoordinator.formatBytesCompact(250L * 1024L * 1024L))
        assertEquals("1.50 GB", OfflineDownloadCoordinator.formatBytesCompact((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun manifest_registersDownloadServiceWithDataSyncAndNotificationPermissions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(perms.contains(android.Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(perms.contains(android.Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC))
        assertTrue(perms.contains(android.Manifest.permission.POST_NOTIFICATIONS))
        // Play Policy compliance check: never request legacy storage permissions
        assertFalse(perms.contains(android.Manifest.permission.READ_EXTERNAL_STORAGE))

        val serviceInfo = context.packageManager.getServiceInfo(
            ComponentName(context, CineHubDownloadService::class.java),
            0
        )
        assertNotNull(serviceInfo)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, serviceInfo.foregroundServiceType)
    }

    @Test
    fun downloadsScreen_rendersWifiSwitchQueueControlsAndGroupedCompletedSeries() {
        var toggledWifi: Boolean? = null
        var pausedId: String? = null
        var retriedId: String? = null
        var playedOfflineId: String? = null
        var clearedFailed = false

        val entities = listOf(
            OfflineDownloadEntity(
                downloadId = "dl_active_1",
                userId = "u1",
                title = "Dune: Parte Dos",
                detailUrl = "https://site.test/dune2",
                streamUrl = "https://cdn.site.test/dune2.m3u8",
                qualityLabel = "Full HD · 1080p",
                status = OfflineDownloadStatus.DOWNLOADING.wireValue,
                progressPercent = 65f,
                bytesDownloaded = 650_000_000L,
                contentLengthBytes = 1_000_000_000L
            ),
            OfflineDownloadEntity(
                downloadId = "dl_failed_1",
                userId = "u1",
                title = "Misión Imposible",
                detailUrl = "https://site.test/mi",
                streamUrl = "https://cdn.site.test/mi.mp4",
                qualityLabel = "HD · 720p",
                status = OfflineDownloadStatus.FAILED.wireValue,
                errorMessage = "Servidor desconectado"
            ),
            OfflineDownloadEntity(
                downloadId = "dl_done_ep1",
                userId = "u1",
                mediaType = MediaType.SERIES.wireValue,
                title = "T1 · E1 · Piloto",
                seriesTitle = "Breaking Bad",
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = "Piloto",
                detailUrl = "https://site.test/bb-1",
                streamUrl = "https://cdn.site.test/bb1.m3u8",
                qualityLabel = "Full HD · 1080p",
                status = OfflineDownloadStatus.COMPLETED.wireValue,
                progressPercent = 100f,
                bytesDownloaded = 420_000_000L
            )
        )

        composeTestRule.setContent {
            CineHubTheme {
                DownloadsScreen(
                    downloads = entities,
                    wifiOnlyEnabled = true,
                    cacheSizeBytes = 1_070_000_000L,
                    onToggleWifiOnly = { toggledWifi = it },
                    onPlayOffline = { playedOfflineId = it.downloadId },
                    onPauseDownload = { pausedId = it },
                    onResumeDownload = {},
                    onRetryDownload = { retriedId = it },
                    onDeleteDownload = {},
                    onClearFailed = { clearedFailed = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("downloads_wifi_only_switch").performClick()
        assertEquals(false, toggledWifi)

        composeTestRule.onNodeWithTag("download_pause_dl_active_1").performClick()
        assertEquals("dl_active_1", pausedId)

        composeTestRule.onNodeWithTag("download_retry_dl_failed_1").performClick()
        assertEquals("dl_failed_1", retriedId)

        composeTestRule.onNodeWithTag("downloads_clear_failed_button").performClick()
        assertTrue(clearedFailed)

        val seriesGroupTag = "downloads_series_group_${"Breaking Bad".hashCode()}"
        composeTestRule.onNodeWithTag("downloads_lazy_column")
            .performScrollToNode(hasTestTag(seriesGroupTag))
        composeTestRule.onNodeWithTag(seriesGroupTag).assertIsDisplayed()
        composeTestRule.onNodeWithTag("downloads_lazy_column")
            .performScrollToNode(hasText("T1 · E1 · Piloto"))
        composeTestRule.onNodeWithText("T1 · E1 · Piloto").performClick()
        assertEquals("dl_done_ep1", playedOfflineId)
    }

    @Test
    fun downloadQualitySheet_selectsQualityAndRespectsWifiToggle() {
        var chosenOption: DownloadQualityOption? = null
        var chosenWifi: Boolean? = null

        val item = CatalogMediaItem(
            id = "m_sheet",
            title = "Interestelar",
            posterUrl = "",
            detailUrl = "https://site.test/interestelar",
            sourceId = "s1",
            sourceName = "Cuevana",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        val detail = ExtractedMediaDetail(
            item = item,
            fullSynopsis = "Viaje espacial",
            backdropUrl = "",
            year = "2014",
            genres = listOf("Sci-Fi"),
            streams = emptyList(),
            episodes = emptyList()
        )
        val stream = ExtractedStream("VidHide HLS", "https://cdn.site.test/master.m3u8", isDirectMedia = true)
        val options = listOf(
            DownloadQualityOption("q1", "Full HD · 1080p", "HLS 1080p", stream, maxHeightPx = 1080, estimatedSizeLabel = "~1.4 GB / h"),
            DownloadQualityOption("q2", "HD · 720p (Equilibrado)", "HLS 720p", stream, maxHeightPx = 720, estimatedSizeLabel = "~750 MB / h")
        )

        composeTestRule.setContent {
            CineHubTheme {
                DownloadQualitySheet(
                    detail = detail,
                    episode = null,
                    options = options,
                    initialWifiOnly = true,
                    onDismiss = {},
                    onStartDownload = { opt, wifi ->
                        chosenOption = opt
                        chosenWifi = wifi
                    }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("download_quality_option_1").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("download_sheet_wifi_switch").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("download_sheet_start_button").performScrollTo().performClick()

        assertEquals("q2", chosenOption?.id)
        assertEquals(false, chosenWifi)
    }

    @Test
    fun mediaDetailScreen_exposesAlternateEpisodeSearchWhenEmptyAndOfflineEpisodeDownloadButtons() {
        var searchedAlternate = false
        var downloadedSeason: Int? = null
        var downloadedEpNum: Int? = null

        val seriesItem = CatalogMediaItem(
            id = "ser_dl",
            title = "The Last of Us",
            posterUrl = "",
            detailUrl = "https://sololatino.net/series/tlou",
            sourceId = "preset_sololatino",
            sourceName = "SoloLatino",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val emptyDetail = ExtractedMediaDetail(
            item = seriesItem,
            fullSynopsis = "Supervivencia.",
            backdropUrl = "",
            year = "2023",
            genres = listOf("Drama"),
            streams = emptyList(),
            episodes = emptyList()
        )

        composeTestRule.setContent {
            CineHubTheme {
                MediaDetailScreen(
                    detailState = UiState.Success(emptyDetail),
                    isResolvingEpisode = false,
                    onClose = {},
                    onPlayStream = { _, _ -> },
                    onPlayEpisode = { _, _ -> },
                    onBookmarkMedia = {},
                    onSearchAlternateEpisodes = { searchedAlternate = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_lazy_column")
            .performScrollToNode(hasTestTag("detail_empty_episodes_card"))
        composeTestRule.onNodeWithTag("detail_search_alternate_episodes_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(searchedAlternate)
    }

    @Test
    fun mediaDetailScreen_seasonAndEpisodeDownloadButtonsTriggerCallbacks() {
        var downloadedSeason: Int? = null
        var downloadedEpNum: Int? = null

        val seriesItem = CatalogMediaItem(
            id = "ser_ep_dl",
            title = "Arcane",
            posterUrl = "",
            detailUrl = "https://sololatino.net/series/arcane",
            sourceId = "preset_sololatino",
            sourceName = "SoloLatino",
            category = "Series",
            mediaType = MediaType.SERIES
        )
        val ep1 = ExtractedEpisode(1, 1, "Bienvenidos a la zona", "https://sololatino.net/ep/arcane-1x1")
        val ep1Id = OfflineDownloadCoordinator.buildDownloadId(seriesItem.detailUrl, ep1)
        val populatedDetail = ExtractedMediaDetail(
            item = seriesItem,
            fullSynopsis = "Piltover y Zaun.",
            backdropUrl = "",
            year = "2021",
            genres = listOf("Animación"),
            streams = emptyList(),
            episodes = listOf(ep1),
            episodesSourceNote = "Episodios recuperados desde Cuevana 3"
        )
        val completedEp = OfflineDownloadEntity(
            downloadId = ep1Id,
            userId = "u1",
            mediaType = MediaType.SERIES.wireValue,
            title = "T1 · E1 · Bienvenidos a la zona",
            seriesTitle = "Arcane",
            seasonNumber = 1,
            episodeNumber = 1,
            detailUrl = ep1.detailUrl,
            streamUrl = "https://cdn.site.test/arcane1.m3u8",
            status = OfflineDownloadStatus.COMPLETED.wireValue,
            progressPercent = 100f
        )

        composeTestRule.setContent {
            CineHubTheme {
                MediaDetailScreen(
                    detailState = UiState.Success(populatedDetail),
                    isResolvingEpisode = false,
                    onClose = {},
                    onPlayStream = { _, _ -> },
                    onPlayEpisode = { _, _ -> },
                    onBookmarkMedia = {},
                    offlineDownloads = listOf(completedEp),
                    onDownloadSeason = { _, season -> downloadedSeason = season },
                    onDownloadMedia = { _, ep -> downloadedEpNum = ep?.episodeNumber }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_lazy_column")
            .performScrollToNode(hasText("Episodios recuperados desde Cuevana 3"))
        composeTestRule.onNodeWithText("Episodios recuperados desde Cuevana 3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_download_season_button").performClick()
        assertEquals(1, downloadedSeason)

        composeTestRule.onNodeWithTag("detail_lazy_column")
            .performScrollToNode(hasTestTag("detail_download_episode_1_1"))
        composeTestRule.onNodeWithText("Offline listo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_download_episode_1_1").performClick()
        // Since ep1 is COMPLETED and onPlayOfflineDownload wasn't passed in this specific test, it falls back to onDownloadMedia
        assertEquals(1, downloadedEpNum)
    }
}
