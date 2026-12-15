package com.streamnext.app.data.extractor

import com.streamnext.app.core.AppPerformanceMode
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.repository.CineHubRepository
import com.streamnext.app.player.BloomMode
import com.streamnext.app.player.DlssMode
import com.streamnext.app.player.HdrMode
import com.streamnext.app.player.MotionBlurMode
import com.streamnext.app.player.VideoEnhancementMath
import com.streamnext.app.player.VideoResolutionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamDurationAndRadarTest {

    @Test
    fun streamDurationFilter_parsesCommonFormatsCorrectly() {
        assertEquals(225, StreamDurationFilter.parseDurationSeconds("Duración 3:45"))
        assertEquals(270, StreamDurationFilter.parseDurationSeconds("04:30 clip"))
        assertEquals(300, StreamDurationFilter.parseDurationSeconds("5:00"))
        assertEquals(2700, StreamDurationFilter.parseDurationSeconds("Episodio 45 min"))
        assertEquals(6720, StreamDurationFilter.parseDurationSeconds("Película completa 1h 52m"))
        assertEquals(7805, StreamDurationFilter.parseDurationSeconds("2:10:05"))
    }

    @Test
    fun streamDurationFilter_discardsVideosShorterThanFiveMinutes() {
        assertTrue(
            StreamDurationFilter.isTooShortForFullStreaming(
                title = "Dune Parte 2 Escena 3:40",
                snippet = "Duración 3 min 40 sec",
                url = "https://stream.example.com/dune-clip"
            )
        )
        assertTrue(
            StreamDurationFilter.isTooShortForFullStreaming(
                title = "Resumen en 4 minutos",
                snippet = "04:15",
                url = "https://stream.example.com/resumen"
            )
        )
        assertFalse(
            StreamDurationFilter.isTooShortForFullStreaming(
                title = "Dune Parte 2 Película Completa 1080p",
                snippet = "Duración 2h 46m Latino HD",
                url = "https://cuevana.example.com/pelicula/dune-parte-2"
            )
        )
        assertFalse(
            StreamDurationFilter.isTooShortForFullStreaming(
                title = "Solo Leveling Episodio 12",
                snippet = "Duración 24 min Sub Español",
                url = "https://animeflv.example.com/ver/solo-leveling-12"
            )
        )
    }

    @Test
    fun streamDurationFilter_rejectsShortVodHls_andAllowsFullOrLiveHls() {
        val shortVodM3u8 = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:60.0,
            seg1.ts
            #EXTINF:60.0,
            seg2.ts
            #EXTINF:45.0,
            seg3.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertEquals(165f, StreamDurationFilter.estimateHlsVodDurationSeconds(shortVodM3u8) ?: 0f, 0.1f)
        assertTrue(StreamDurationFilter.isTooShortVodHls(shortVodM3u8))

        val fullVodM3u8 = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-TARGETDURATION:10")
            repeat(60) { idx ->
                appendLine("#EXTINF:24.0,")
                appendLine("seg_$idx.ts")
            }
            appendLine("#EXT-X-ENDLIST")
        }
        assertEquals(1440f, StreamDurationFilter.estimateHlsVodDurationSeconds(fullVodM3u8) ?: 0f, 0.1f)
        assertFalse(StreamDurationFilter.isTooShortVodHls(fullVodM3u8))

        val masterPlaylist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080
            1080p.m3u8
        """.trimIndent()
        assertFalse(StreamDurationFilter.isTooShortVodHls(masterPlaylist))
    }

    @Test
    fun streamDurationFilter_runtimeGuardRejectsUnderFourAndAHalfMinutes() {
        assertTrue(StreamDurationFilter.isRuntimeDurationTooShort(180_000L)) // 3 min
        assertTrue(StreamDurationFilter.isRuntimeDurationTooShort(240_000L)) // 4 min
        assertFalse(StreamDurationFilter.isRuntimeDurationTooShort(300_000L)) // 5 min
        assertFalse(StreamDurationFilter.isRuntimeDurationTooShort(5_400_000L)) // 90 min
        assertFalse(StreamDurationFilter.isRuntimeDurationTooShort(0L)) // unknown/live
    }

    @Test
    fun appPerformanceMode_ultraLightReducesGraphicalLoadAndBuffers() {
        val base = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = 33
        )
        val ultraLight = base.withModeOverride(AppPerformanceMode.ULTRA_LIGHT)
        assertTrue(ultraLight.isLowEnd)
        assertTrue(ultraLight.reduceVisualEffects)
        assertTrue(ultraLight.posterDecodeWidth <= 220)
        assertTrue(ultraLight.exoTargetBufferBytes <= 8 * 1024 * 1024)

        val highPerf = base.withModeOverride(AppPerformanceMode.HIGH_PERFORMANCE)
        assertFalse(highPerf.reduceVisualEffects)
        assertFalse(highPerf.isLowEnd)
        assertTrue(highPerf.posterDecodeWidth >= 340 && highPerf.posterDecodeWidth > ultraLight.posterDecodeWidth)
    }

    @Test
    fun videoEnhancementPresets_ultraLightDisablesGpuShaders() {
        val ultra = VideoEnhancementMath.ultraLightLowEndPreset()
        assertFalse(ultra.hasActiveGlEffects)
        assertEquals(HdrMode.OFF, ultra.hdrMode)
        assertEquals(BloomMode.OFF, ultra.bloomMode)
        assertEquals(DlssMode.OFF, ultra.dlssMode)
        assertEquals(MotionBlurMode.OFF, ultra.motionBlurMode)
        assertEquals(VideoResolutionPreference.HD_720P, ultra.resolutionPreference)
        assertTrue(VideoEnhancementMath.buildVideoEffects(ultra).isEmpty())

        val balanced = VideoEnhancementMath.balancedPerformancePreset()
        assertTrue(balanced.hasActiveGlEffects)
        assertEquals(VideoResolutionPreference.FHD_1080P, balanced.resolutionPreference)
    }

    @Test
    fun historyDocId_consolidatesSeriesAcrossEpisodes_andSeparatesMovies() {
        val ep1Id = CineHubRepository.buildHistoryDocId(
            detailUrl = "https://anime.example.com/ver/solo-leveling-1",
            episodeLabel = "T1 · Ep 1",
            title = "Solo Leveling",
            mediaType = MediaType.SERIES.wireValue
        )
        val ep2Id = CineHubRepository.buildHistoryDocId(
            detailUrl = "https://anime.example.com/ver/solo-leveling-2",
            episodeLabel = "T1 · Ep 2",
            title = "Solo Leveling",
            mediaType = MediaType.SERIES.wireValue
        )
        assertEquals("Series should consolidate into one entry tracking latest episode", ep1Id, ep2Id)

        val movie1Id = CineHubRepository.buildHistoryDocId(
            detailUrl = "https://cine.example.com/pelicula/inception",
            episodeLabel = "",
            title = "Inception",
            mediaType = MediaType.MOVIE.wireValue
        )
        val movie2Id = CineHubRepository.buildHistoryDocId(
            detailUrl = "https://cine.example.com/pelicula/interstellar",
            episodeLabel = "",
            title = "Interstellar",
            mediaType = MediaType.MOVIE.wireValue
        )
        assertNotEquals("Distinct movies should keep separate history IDs", movie1Id, movie2Id)
    }

    @Test
    fun streamDurationFilter_rejectsTestPruebaSampleDemoAndPreservesRealTitles() {
        val rejected = listOf(
            Triple("Video de prueba", "", "https://stream.example.com/v1"),
            Triple("Prueba", "test stream", "https://stream.example.com/v2"),
            Triple("Película (Test)", "", "https://stream.example.com/movie"),
            Triple("Dune Sample Clip", "sample", "https://stream.example.com/dune"),
            Triple("Dune", "", "https://stream.example.com/video-de-prueba/1"),
            Triple("Spider-Man Tráiler Oficial", "Estreno", "https://stream.example.com/spidey")
        )
        rejected.forEach { (title, snippet, url) ->
            assertTrue(
                "Expected rejected by StreamDurationFilter: $title / $url",
                StreamDurationFilter.isTooShortForFullStreaming(title, snippet, url)
            )
            assertTrue(
                "Expected rejected by WebCatalogExtractor: $title / $url",
                WebCatalogExtractor.isTrailerOrPromoMedia(title, url, snippet)
            )
        }

        val allowed = listOf(
            Triple("Prueba de fuego", "Película completa 1080p", "https://cineweb.test/pelicula/prueba-de-fuego"),
            Triple("A prueba de muerte", "2h 07m Latino", "https://cineweb.test/pelicula/a-prueba-de-muerte"),
            Triple("Inception (2010)", "HD 1080p", "https://cineweb.test/pelicula/inception"),
            Triple("Solo Leveling", "Temporada 1 completa", "https://anime.test/anime/solo-leveling")
        )
        allowed.forEach { (title, snippet, url) ->
            assertFalse(
                "Expected allowed by StreamDurationFilter: $title",
                StreamDurationFilter.isTooShortForFullStreaming(title, snippet, url)
            )
            assertFalse(
                "Expected allowed by WebCatalogExtractor: $title",
                WebCatalogExtractor.isTrailerOrPromoMedia(title, url, snippet)
            )
        }
    }

    @Test
    fun mediaVerificationEvaluator_neverMarksTrailerOrTestComplete_evenWhenStreamsExist() {
        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "test_1",
            title = "Matrix (Video de prueba)",
            posterUrl = "",
            detailUrl = "https://cineweb.test/pelicula/matrix-prueba",
            sourceId = "src1",
            sourceName = "CineWeb",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        val detail = com.streamnext.app.data.model.ExtractedMediaDetail(
            item = item,
            fullSynopsis = "Clip de prueba",
            backdropUrl = "",
            year = "1999",
            genres = emptyList(),
            streams = listOf(
                com.streamnext.app.data.model.ExtractedStream(
                    label = "MP4 Directo",
                    url = "https://cdn.test/matrix_prueba.mp4",
                    isDirectMedia = true
                )
            ),
            episodes = emptyList()
        )

        val localEval = com.streamnext.app.data.ai.MediaVerificationEvaluator.evaluateLocal(
            item = item,
            detail = detail,
            userQuery = "Matrix"
        )
        assertEquals(com.streamnext.app.data.model.CompletenessStatus.INCOMPLETE, localEval.completeness)
        assertFalse(localEval.isMatchConfirmed)
    }
}
