package com.streamnext.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.data.extractor.VidHideHostingService
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.HostedEpisode
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.repository.LocalUserLibraryStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VidHideAndPersonalServerTest {

    @Test
    fun vidHideHostingService_identifiesUrlsAndNormalizesMirrors() {
        assertTrue(VidHideHostingService.isVidHideUrl("https://vidhidepro.com/v/abc12345xy"))
        assertTrue(VidHideHostingService.isVidHideUrl("https://dhtpre.com/e/movie0099zz"))
        assertTrue(VidHideHostingService.isVidHideUrl("https://peytonepre.com/f/series7788aa.html"))
        assertFalse(VidHideHostingService.isVidHideUrl("https://cuevana.gs/pelicula/matrix"))

        assertEquals("abc12345xy", VidHideHostingService.extractFileCode("https://vidhidepro.com/v/abc12345xy"))
        assertEquals("movie0099zz", VidHideHostingService.extractFileCode("https://dhtpre.com/e/movie0099zz"))
        assertEquals("series7788aa", VidHideHostingService.extractFileCode("https://peytonepre.com/f/series7788aa.html"))
        assertEquals("code987654", VidHideHostingService.extractFileCode("https://vidhideplus.com/embed-code987654.html"))

        assertEquals(
            "https://vidhidepro.com/e/abc12345xy",
            VidHideHostingService.normalizeVidHideEmbedUrl("https://vidhidepro.com/v/abc12345xy")
        )

        val mirrors = VidHideHostingService.buildVidHideMirrorUrls("https://vidhidepro.com/v/abc12345xy")
        assertTrue(mirrors.contains("https://vidhidepro.com/e/abc12345xy"))
        assertTrue(mirrors.contains("https://dhtpre.com/e/abc12345xy"))
        assertTrue(mirrors.contains("https://peytonepre.com/e/abc12345xy"))
    }

    @Test
    fun vidHideHostingService_parsesRemoteUploadJsonAndErrors() {
        val successJson = """
            {
              "status": 200,
              "msg": "OK",
              "result": {
                "filecode": "vh99887766"
              }
            }
        """.trimIndent()
        val parsed = VidHideHostingService.parseRemoteUploadResponse(successJson)
        assertEquals("vh99887766", parsed.fileCode)
        assertEquals("https://vidhidepro.com/e/vh99887766", parsed.embedUrl)
        assertEquals("https://vidhidepro.com/v/vh99887766", parsed.watchUrl)

        val errorJson = """
            {
              "status": 403,
              "msg": "Invalid API key"
            }
        """.trimIndent()
        assertThrows(IllegalStateException::class.java) {
            VidHideHostingService.parseRemoteUploadResponse(errorJson)
        }
    }

    @Test
    fun vidHideHostingService_extractsLinksFromVarLinksAndPackedJs() {
        val htmlWithLinks = """
            <html><body>
              <script>
                var links = {
                  "hls2": "https://cdn2.vidhidepro.com/stream/fallback/index.m3u8",
                  "hls4": "/hls2/01/00442/master.m3u8?t=fast99"
                };
              </script>
            </body></html>
        """.trimIndent()

        val extracted = VidHideHostingService.parseVidHideStreamsFromHtml(
            rawHtml = htmlWithLinks,
            pageUrl = "https://vidhidepro.com/e/testfile01"
        )
        assertEquals(2, extracted.size)
        assertEquals("https://vidhidepro.com/hls2/01/00442/master.m3u8?t=fast99", extracted.first().url)
        assertTrue(extracted.first().label.contains("HLS4"))
        assertTrue(extracted.all { it.isDirectMedia })

        // Dean Edwards p,a,c,k,e,d payload test
        val packedHtml = """
            <script>
            eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('3 2={\'4\':\'0://5.6.1/7/8.9\'};',10,10,'https|com|links|var|hls4|cdn|vidhidefast|v|master|m3u8'.split('|')))
            </script>
        """.trimIndent()
        val unpackedStreams = VidHideHostingService.parseVidHideStreamsFromHtml(
            rawHtml = packedHtml,
            pageUrl = "https://vidhidefast.com/e/packed01"
        )
        assertEquals(1, unpackedStreams.size)
        assertEquals("https://cdn.vidhidefast.com/v/master.m3u8", unpackedStreams.first().url)
        assertTrue(unpackedStreams.first().isDirectMedia)
    }

    @Test
    fun streamPriorityScore_prioritizesVidHideHls4ManifestsFirst() {
        val genericMp4 = ExtractedStream(
            label = "Servidor Genérico MP4",
            url = "https://example.org/movie.mp4",
            isDirectMedia = true
        )
        val vidhideHls4 = ExtractedStream(
            label = "VidHide Fast · HLS4",
            url = "https://cdn.vidhidepro.com/hls4/movie/master.m3u8",
            isDirectMedia = true
        )
        val embedOnly = ExtractedStream(
            label = "VidHide Embed",
            url = "https://vidhidepro.com/e/abc12345",
            isDirectMedia = false
        )

        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(embedOnly, genericMp4, vidhideHls4))
        assertEquals(vidhideHls4.url, ranked.first().url)
        assertEquals(embedOnly.url, ranked.last().url)
    }

    @Test
    fun localUserLibraryStore_persistsHostedMoviesSeriesAndEpisodes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_personal_server_prefs", Context.MODE_PRIVATE)
        val store = LocalUserLibraryStore(prefs)
        val uid = "test_personal_server_uid"

        val movie = HostedMediaItem(
            id = "hosted_movie_1",
            userId = uid,
            title = "Akira",
            mediaType = MediaType.MOVIE.wireValue,
            streamUrl = "https://cdn.vidhidepro.com/hls4/akira.m3u8",
            vidhideUrl = "https://vidhidepro.com/e/akira1988",
            qualityLabel = "VidHide HD",
            pinned = false
        )
        store.addHostedMedia(uid, movie)
        store.toggleHostedPinned(uid, "hosted_movie_1", true)

        val series = HostedMediaItem(
            id = "hosted_series_1",
            userId = uid,
            title = "Andor",
            mediaType = MediaType.SERIES.wireValue,
            streamUrl = "https://vidhidepro.com/e/andors1e1",
            vidhideUrl = "https://vidhidepro.com/e/andors1e1",
            episodeCount = 1
        )
        val ep1 = HostedEpisode(
            id = "ep_1",
            mediaId = "hosted_series_1",
            seasonNumber = 1,
            episodeNumber = 1,
            title = "Kassa",
            streamUrl = "https://cdn.vidhidepro.com/andor_s1e1.m3u8",
            vidhideUrl = "https://vidhidepro.com/e/andors1e1"
        )
        val ep2 = HostedEpisode(
            id = "ep_2",
            mediaId = "hosted_series_1",
            seasonNumber = 1,
            episodeNumber = 2,
            title = "That Would Be Me",
            streamUrl = "https://cdn.vidhidepro.com/andor_s1e2.m3u8",
            vidhideUrl = "https://vidhidepro.com/e/andors1e2"
        )
        store.addHostedMedia(uid, series, listOf(ep1))
        store.addHostedEpisode(uid, "hosted_series_1", ep2)

        val hostedList = store.observeHostedMedia(uid).first()
        assertEquals(2, hostedList.size)
        val storedMovie = hostedList.firstOrNull { it.id == "hosted_movie_1" }
        assertNotNull(storedMovie)
        assertTrue(storedMovie!!.pinned)

        val storedSeries = hostedList.firstOrNull { it.id == "hosted_series_1" }
        assertNotNull(storedSeries)
        assertEquals(2, storedSeries!!.episodeCount)

        val episodes = store.getHostedEpisodesOnce(uid, "hosted_series_1")
        assertEquals(2, episodes.size)

        // Delete one episode and verify episodeCount decrements
        store.deleteHostedEpisode(uid, "hosted_series_1", "ep_1")
        val afterEpDelete = store.observeHostedMedia(uid).first().first { it.id == "hosted_series_1" }
        assertEquals(1, afterEpDelete.episodeCount)

        // Create a fresh LocalUserLibraryStore instance to confirm disk persistence
        val reloadedStore = LocalUserLibraryStore(prefs)
        val reloadedList = reloadedStore.observeHostedMedia(uid).first()
        assertEquals(2, reloadedList.size)
        assertEquals(1, reloadedStore.getHostedEpisodesOnce(uid, "hosted_series_1").size)

        // Delete series and verify cascade deletes episodes
        reloadedStore.deleteHostedMedia(uid, "hosted_series_1")
        assertEquals(1, reloadedStore.observeHostedMedia(uid).first().size)
        assertTrue(reloadedStore.getHostedEpisodesOnce(uid, "hosted_series_1").isEmpty())
    }
}
