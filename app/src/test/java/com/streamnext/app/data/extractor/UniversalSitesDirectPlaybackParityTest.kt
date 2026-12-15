package com.streamnext.app.data.extractor

import android.util.Base64
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class UniversalSitesDirectPlaybackParityTest {

    private class MapHeadersFetcher(
        private val responses: Map<String, String>
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String =
            responses[url].orEmpty()

        override suspend fun fetchWithHeaders(url: String, headers: Map<String, String>): String =
            responses[url].orEmpty()

        override suspend fun postForm(
            url: String,
            formParams: Map<String, String>,
            useDesktopMode: Boolean,
            referer: String?
        ): String = ""

        override suspend fun renderDomWithWebView(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String? = null
    }

    private fun b64(text: String): String =
        Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    @Test
    fun animeFlvJsonObjectVideos_extractsLatAndSubDirectStreams() = runBlocking {
        val watchUrl = "https://animeflv.net/ver/solo-leveling-1"
        val html = """
            <html><body>
              <script>
                var videos = {
                  "SUB": [
                    {"server":"streamwish","title":"SW","code":"https://streamwish.to/e/sub111"},
                    {"server":"yourupload","title":"YourUpload","url":"https://www.yourupload.com/embed/yuSub"}
                  ],
                  "LAT": [
                    {"server":"vidhide","title":"VidHide","code":"https://vidhidepro.com/v/lat222"}
                  ]
                };
              </script>
            </body></html>
        """.trimIndent()

        val swHtml = """<html><body><script>var links={"hls4":"https://cdn.streamwish.to/sub111/master.m3u8"};</script></body></html>"""
        val yuHtml = """<html><body><script>jwplayer("p").setup({file:"https://cdn.yourupload.com/sub.mp4"});</script></body></html>"""
        val vhHtml = """<html><body><script>var links={"hls4":"https://cdn.vidhidepro.com/lat222/master.m3u8"};</script></body></html>"""

        val fetcher = MapHeadersFetcher(
            mapOf(
                watchUrl to html,
                "https://streamwish.to/e/sub111" to swHtml,
                "https://www.yourupload.com/embed/yuSub" to yuHtml,
                "https://vidhidepro.com/v/lat222" to vhHtml
            )
        )
        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(html, watchUrl),
            rawHtml = html,
            pageUrl = watchUrl,
            useDesktopMode = true
        )

        assertTrue(streams.any { it.url == "https://cdn.vidhidepro.com/lat222/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.streamwish.to/sub111/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.yourupload.com/sub.mp4" && it.isDirectMedia })
        // Latino stream should rank ahead of SUB stream
        val latIdx = streams.indexOfFirst { it.url == "https://cdn.vidhidepro.com/lat222/master.m3u8" }
        val subIdx = streams.indexOfFirst { it.url == "https://cdn.streamwish.to/sub111/master.m3u8" }
        assertTrue(latIdx in 0 until subIdx)
    }

    @Test
    fun jkAnime_ajaxEpisodesAndVideoArrayUm2_extractsAndAllowsSameHostPlayer() = runBlocking {
        val seriesUrl = "https://jkanime.net/jujutsu-kaisen/"
        val seriesHtml = """
            <html><body>
              <h1>Jujutsu Kaisen</h1>
              <a class="numbers" href="#pag1">1 - 12</a>
              <script>
                $.get('/ajax/pagination_episodes/777/1', function(res){});
              </script>
            </body></html>
        """.trimIndent()
        val ajaxJson = """[{"number":"1","title":"Ryomen Sukuna"},{"number":"2","title":"Por mi"}]"""

        val ep1Url = "https://jkanime.net/jujutsu-kaisen/1/"
        val um2Url = "https://jkanime.net/um2.php?e=abc&t=xyz"
        val ep1Html = """
            <html><body>
              <script>
                var video = [];
                video[0] = '<iframe src="$um2Url" allowfullscreen></iframe>';
              </script>
            </body></html>
        """.trimIndent()
        val um2Html = """
            <html><body>
              <video><source src="https://cdn.jkanime.net/hls/jk1.m3u8" /></video>
            </body></html>
        """.trimIndent()

        val fetcher = MapHeadersFetcher(
            mapOf(
                seriesUrl to seriesHtml,
                "https://jkanime.net/ajax/pagination_episodes/777/1" to ajaxJson,
                ep1Url to ep1Html,
                um2Url to um2Html
            )
        )
        val catalogExtractor = WebCatalogExtractor(fetcher)
        val detail = catalogExtractor.extractMediaDetail(
            CatalogMediaItem(
                id = "jk1",
                title = "Jujutsu Kaisen",
                posterUrl = "",
                detailUrl = seriesUrl,
                sourceId = "preset_jkanime",
                sourceName = "JKAnime",
                category = "Anime",
                mediaType = MediaType.SERIES
            )
        ).getOrThrow()

        assertEquals(2, detail.episodes.size)
        assertEquals("https://jkanime.net/jujutsu-kaisen/1/", detail.episodes[0].detailUrl)
        assertFalse(VideoStreamExtractor.isLikelyWebPageNotEmbed(um2Url, ep1Url))

        val epStreams = catalogExtractor.extractEpisodeStreams(
            episode = detail.episodes[0],
            refererUrl = seriesUrl,
            useDesktopMode = true
        ).getOrThrow()
        assertTrue(epStreams.any { it.url == "https://cdn.jkanime.net/hls/jk1.m3u8" && it.isDirectMedia })
    }

    @Test
    fun monosChinosDataPlayer_pelisPlusMirrors_onclickGoToPlayer_andEmbed69Wrapper_extractDirectStreams() = runBlocking {
        val pageUrl = "https://pelisplushd.bz/pelicula/matrix"
        val encodedVidHide = b64("https://vidhidepro.com/v/mc100")
        val embed69Url = "https://embed69.org/f/tt0133093"
        val luluUrl = "https://luluvid.com/e/pp200"

        val html = """
            <html><body>
              <p class="play-video" data-player="$encodedVidHide">VidHide</p>
              <ul class="ul-mirrors">
                <li data-r="$embed69Url">Latino</li>
                <li onclick="go_to_player('$luluUrl')">Lulu</li>
              </ul>
            </body></html>
        """.trimIndent()

        val embed69Html = """
            <html><body>
              <script>
                var dataLink = [
                  {"video_language":"LAT","sortedEmbeds":[{"servername":"filemoon","link":"https://filemoon.sx/e/e69m"}]}
                ];
              </script>
            </body></html>
        """.trimIndent()

        val fetcher = MapHeadersFetcher(
            mapOf(
                pageUrl to html,
                "https://vidhidepro.com/v/mc100" to """<html><body><script>var links={"hls4":"https://cdn.vidhidepro.com/mc100/master.m3u8"};</script></body></html>""",
                "https://luluvid.com/e/pp200" to """<html><body><script>jwplayer("v").setup({sources:[{file:"https://cdn.luluvid.com/pp200/master.m3u8"}]});</script></body></html>""",
                embed69Url to embed69Html,
                "https://filemoon.sx/e/e69m" to """<html><body><video><source src="https://cdn.filemoon.sx/e69m/master.m3u8"/></video></body></html>"""
            )
        )
        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(html, pageUrl),
            rawHtml = html,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(streams.any { it.url == "https://cdn.vidhidepro.com/mc100/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.luluvid.com/pp200/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.filemoon.sx/e69m/master.m3u8" && it.isDirectMedia })
    }

    @Test
    fun gnulaOneHopWatchCtaFollow_extractsStreamsFromVerWatchPage() = runBlocking {
        val detailUrl = "https://gnula.is/pelicula/gladiator-2"
        val watchUrl = "https://gnula.is/ver/gladiator-2-online"
        val detailHtml = """
            <html><body>
              <h1>Gladiator 2</h1>
              <p class="synopsis">Secuela épica.</p>
              <a class="btn-watch" href="$watchUrl">Ver Película</a>
            </body></html>
        """.trimIndent()
        val watchHtml = """
            <html><body>
              <iframe src="https://vidhidepro.com/v/glad2"></iframe>
            </body></html>
        """.trimIndent()
        val vidhideHtml = """
            <html><body><script>var links={"hls4":"https://cdn.vidhidepro.com/glad2/master.m3u8"};</script></body></html>
        """.trimIndent()

        val fetcher = MapHeadersFetcher(
            mapOf(
                detailUrl to detailHtml,
                watchUrl to watchHtml,
                "https://vidhidepro.com/v/glad2" to vidhideHtml
            )
        )
        val catalogExtractor = WebCatalogExtractor(fetcher)
        val detail = catalogExtractor.extractMediaDetail(
            CatalogMediaItem(
                id = "g1",
                title = "Gladiator 2",
                posterUrl = "",
                detailUrl = detailUrl,
                sourceId = "preset_gnula",
                sourceName = "Gnula",
                category = "Películas",
                mediaType = MediaType.MOVIE
            )
        ).getOrThrow()

        assertTrue(detail.streams.any { it.url == "https://cdn.vidhidepro.com/glad2/master.m3u8" && it.isDirectMedia })
    }

    @Test
    fun dailymotionTokyVideoMp4UploadSibnetAndOkRuStringMetadata_extractDirectStreams() = runBlocking {
        val pageUrl = "https://cinehax.com/pelicula/multi-host-2"
        val html = """
            <html><body>
              <iframe src="https://www.dailymotion.com/embed/video/x8abcde"></iframe>
              <iframe src="https://www.tokyvideo.com/embed/555444"></iframe>
              <iframe src="https://www.mp4upload.com/embed-mp4test99.html"></iframe>
              <iframe src="https://video.sibnet.ru/shell.php?videoid=987654"></iframe>
              <iframe src="https://ok.ru/videoembed/445566"></iframe>
            </body></html>
        """.trimIndent()

        val dmMeta = """{"qualities":{"auto":[{"type":"application/x-mpegURL","url":"https://vod.dailymotion.com/x8abcde/master.m3u8"}]}}"""
        val tokyHtml = """<html><body><video><source src="https://cdn.tokyvideo.com/videos/555444.mp4" /></video></body></html>"""
        val mp4Html = """<html><body><script>player.src("https://s4.mp4upload.com/d/mp4test99/video.mp4");</script></body></html>"""
        val sibnetHtml = """<html><body><script>player.src([{src: "/v/sibnet987654.mp4", type: "video/mp4"}]);</script></body></html>"""
        val okruHtml = """<html><body><div data-options='{"flashvars":{"metadata":"{\"videos\":[{\"name\":\"hd\",\"url\":\"https://vd9.okcdn.ru/ok445566.mp4\"}]}"}}'></div></body></html>"""

        val fetcher = MapHeadersFetcher(
            mapOf(
                pageUrl to html,
                "https://www.dailymotion.com/embed/video/x8abcde" to "<html><body></body></html>",
                "https://www.dailymotion.com/player/metadata/video/x8abcde" to dmMeta,
                "https://www.tokyvideo.com/embed/555444" to tokyHtml,
                "https://www.mp4upload.com/embed-mp4test99.html" to mp4Html,
                "https://video.sibnet.ru/shell.php?videoid=987654" to sibnetHtml,
                "https://ok.ru/videoembed/445566" to okruHtml
            )
        )
        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(html, pageUrl),
            rawHtml = html,
            pageUrl = pageUrl,
            useDesktopMode = true
        )

        assertTrue(streams.any { it.url == "https://vod.dailymotion.com/x8abcde/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.tokyvideo.com/videos/555444.mp4" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://s4.mp4upload.com/d/mp4test99/video.mp4" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://video.sibnet.ru/v/sibnet987654.mp4" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://vd9.okcdn.ru/ok445566.mp4" && it.isDirectMedia })
    }

    @Test
    fun allPresetFamilies_extractCatalogCardsFromDoramasAndWpCineAndAnime() = runBlocking {
        val doramasHtml = """
            <html><body>
              <div class="items">
                <article class="item">
                  <a href="https://doramasflix.in/doramas/goblin">
                    <img src="https://doramasflix.in/img/goblin.jpg" />
                    <h3 class="Title">Goblin</h3>
                  </a>
                </article>
              </div>
            </body></html>
        """.trimIndent()
        val cineHaxHtml = """
            <html><body>
              <div class="movies-list">
                <div class="ml-item">
                  <a href="https://cinehax.com/pelicula/inception-2010">
                    <img src="https://cinehax.com/img/inception.jpg" />
                    <h2 class="Title">Inception (2010)</h2>
                  </a>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val fetcher = MapHeadersFetcher(
            mapOf(
                "https://doramasflix.in" to doramasHtml,
                "https://cinehax.com" to cineHaxHtml
            )
        )
        val catalogExtractor = WebCatalogExtractor(fetcher)

        val doramas = catalogExtractor.extractCatalog(
            ExtractionSourceDescriptor("preset_doramasflix", "Doramasflix", "https://doramasflix.in", "Series", "#EC4899")
        ).getOrThrow()
        assertEquals(1, doramas.size)
        assertEquals("Goblin", doramas.first().title)
        assertEquals(MediaType.SERIES, doramas.first().mediaType)

        val cineHax = catalogExtractor.extractCatalog(
            ExtractionSourceDescriptor("preset_cinehax", "CineHax", "https://cinehax.com", "Películas", "#10B981")
        ).getOrThrow()
        assertEquals(1, cineHax.size)
        assertTrue(cineHax.first().title.contains("Inception"))
    }
}
