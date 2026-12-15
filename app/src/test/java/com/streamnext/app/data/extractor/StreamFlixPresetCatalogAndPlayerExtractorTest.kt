package com.streamnext.app.data.extractor

import android.util.Base64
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
class StreamFlixPresetCatalogAndPlayerExtractorTest {

    private class MapFetcher(
        private val responses: Map<String, String>
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            return responses[url].orEmpty()
        }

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

    private fun encodeVoeF7Payload(json: String): String {
        val b1 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val reversedShifted = b1.reversed().map { (it.code + 3).toChar() }.joinToString("")
        val b2 = Base64.encodeToString(reversedShifted.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return b2.map { c ->
            when (c) {
                in 'A'..'Z' -> ((c - 'A' + 13) % 26 + 'A'.code).toChar()
                in 'a'..'z' -> ((c - 'a' + 13) % 26 + 'a'.code).toChar()
                else -> c
            }
        }.joinToString("")
    }

    @Test
    fun streamFlixPresets_extractReadyCatalogsAndFilterTrailersAcrossFamilies() = runBlocking {
        val cuevanaHome = "<html><head><title>Cuevana</title></head><body><div id='root'></div></body></html>"
        val cuevanaMoviesApi = """
            {
              "data": [
                {
                  "title": "Dune: Parte Dos",
                  "slug": "dune-parte-dos",
                  "poster": "/posters/dune2.jpg",
                  "year": "2024",
                  "quality": "1080p"
                },
                {
                  "title": "Dune Parte Dos - Tráiler Oficial",
                  "slug": "dune-trailer",
                  "poster": "/posters/trailer.jpg",
                  "year": "2024"
                }
              ]
            }
        """.trimIndent()
        val cuevanaSeriesApi = """
            {
              "data": [
                {
                  "title": "Fallout",
                  "slug": "fallout",
                  "poster": "/posters/fallout.jpg",
                  "year": "2024"
                }
              ]
            }
        """.trimIndent()

        val soloLatinoHome = """
            <html><body>
              <div class="items">
                <article class="item">
                  <a href="https://sololatino.net/peliculas/oppenheimer-2023">
                    <img data-src="https://sololatino.net/img/opp.jpg" />
                    <h3 class="Title">Oppenheimer</h3>
                    <span class="quality">FHD 1080p</span>
                  </a>
                </article>
                <article class="item">
                  <a href="https://sololatino.net/peliculas/teaser-oppenheimer">
                    <img data-src="https://sololatino.net/img/t.jpg" />
                    <h3 class="Title">Teaser Oficial</h3>
                  </a>
                </article>
              </div>
            </body></html>
        """.trimIndent()

        val animeFlvHome = """
            <html><body>
              <ul class="ListAnimes">
                <li>
                  <article class="Anime">
                    <a href="https://animeflv.net/anime/frieren">
                      <img src="https://animeflv.net/img/frieren.jpg" />
                      <h3 class="Title">Sousou no Frieren</h3>
                    </a>
                  </article>
                </li>
              </ul>
            </body></html>
        """.trimIndent()

        val fetcher = MapFetcher(
            mapOf(
                "https://cuevana.gs" to cuevanaHome,
                "https://cuevana.gs/wp-api/v1/listing/movies?page=1" to cuevanaMoviesApi,
                "https://cuevana.gs/wp-api/v1/listing/tvshows?page=1" to cuevanaSeriesApi,
                "https://sololatino.net" to soloLatinoHome,
                "https://animeflv.net" to animeFlvHome
            )
        )
        val extractor = WebCatalogExtractor(fetcher)

        val cuevanaItems = extractor.extractCatalog(
            ExtractionSourceDescriptor("preset_cuevana", "Cuevana 3", "https://cuevana.gs", "Películas", "#06B6D4", isCustom = false)
        ).getOrThrow()
        assertEquals(2, cuevanaItems.size)
        assertTrue(cuevanaItems.any { it.title == "Dune: Parte Dos" && it.mediaType == MediaType.MOVIE && it.qualityHint == "1080p" })
        assertTrue(cuevanaItems.any { it.title == "Fallout" && it.mediaType == MediaType.SERIES })
        assertFalse(cuevanaItems.any { it.title.contains("Tráiler", ignoreCase = true) })

        val soloItems = extractor.extractCatalog(
            ExtractionSourceDescriptor("preset_sololatino", "SoloLatino", "https://sololatino.net", "Películas", "#10B981", isCustom = false)
        ).getOrThrow()
        assertEquals(1, soloItems.size)
        assertEquals("Oppenheimer", soloItems.first().title)

        val animeItems = extractor.extractCatalog(
            ExtractionSourceDescriptor("preset_animeflv", "AnimeFLV", "https://animeflv.net", "Anime", "#E50914", isCustom = false)
        ).getOrThrow()
        assertEquals(1, animeItems.size)
        assertEquals("Sousou no Frieren", animeItems.first().title)
        assertEquals(MediaType.SERIES, animeItems.first().mediaType)
    }

    @Test
    fun vidHideAndVoeAndLulu_extractDirectPlayableUrls() = runBlocking {
        val vidHideHtml = """
            <html><body>
              <script>
                var links = {
                  "hls4": "/stream/1080/master.m3u8?t=fast",
                  "hls2": "https://cdn.vidhidepro.com/hls2/index.m3u8"
                };
              </script>
            </body></html>
        """.trimIndent()

        val voeHop1Html = """
            <html><body>
              <script>window.location.href = 'https://audinext.com/e/finalvideo123';</script>
            </body></html>
        """.trimIndent()
        val f7Encoded = encodeVoeF7Payload("""{"hls":"https://cdn.audinext.com/hls/master.m3u8"}""")
        val voeHop2Html = """
            <html><body>
              <script type="application/json">["$f7Encoded"]</script>
            </body></html>
        """.trimIndent()

        val luluHtml = """
            <html><body>
              <script>
                jwplayer("vplayer").setup({sources:[{file:"https://cdn.luluvid.com/v/master.m3u8"}]});
              </script>
            </body></html>
        """.trimIndent()

        val vidHideDetailHtml = """<html><body><iframe src="https://vidhidepro.com/v/test123"></iframe></body></html>"""
        val voeDetailHtml = """<html><body><iframe src="https://voe.sx/e/testvoe"></iframe></body></html>"""
        val luluDetailHtml = """<html><body><iframe src="https://luluvid.com/e/testlulu"></iframe></body></html>"""

        val fetcher = MapFetcher(
            mapOf(
                "https://cuevana.gs/pelicula/vidhide-test" to vidHideDetailHtml,
                "https://vidhidepro.com/v/test123" to vidHideHtml,
                "https://cuevana.gs/pelicula/voe-test" to voeDetailHtml,
                "https://voe.sx/e/testvoe" to voeHop1Html,
                "https://audinext.com/e/finalvideo123" to voeHop2Html,
                "https://sololatino.net/peliculas/lulu-test" to luluDetailHtml,
                "https://luluvid.com/e/testlulu" to luluHtml
            )
        )
        val extractor = VideoStreamExtractor(fetcher)

        val vidHideStreams = extractor.extractStreams(
            doc = Jsoup.parse(vidHideDetailHtml, "https://cuevana.gs/pelicula/vidhide-test"),
            rawHtml = vidHideDetailHtml,
            pageUrl = "https://cuevana.gs/pelicula/vidhide-test",
            useDesktopMode = true
        )
        assertTrue(vidHideStreams.any { it.url == "https://vidhidepro.com/stream/1080/master.m3u8?t=fast" && it.isDirectMedia })
        assertTrue(vidHideStreams.any { it.url == "https://cdn.vidhidepro.com/hls2/index.m3u8" && it.isDirectMedia })

        val voeStreams = extractor.extractStreams(
            doc = Jsoup.parse(voeDetailHtml, "https://cuevana.gs/pelicula/voe-test"),
            rawHtml = voeDetailHtml,
            pageUrl = "https://cuevana.gs/pelicula/voe-test",
            useDesktopMode = true
        )
        assertTrue(voeStreams.any { it.url == "https://cdn.audinext.com/hls/master.m3u8" && it.isDirectMedia })

        val luluStreams = extractor.extractStreams(
            doc = Jsoup.parse(luluDetailHtml, "https://sololatino.net/peliculas/lulu-test"),
            rawHtml = luluDetailHtml,
            pageUrl = "https://sololatino.net/peliculas/lulu-test",
            useDesktopMode = true
        )
        assertTrue(luluStreams.any { it.url == "https://cdn.luluvid.com/v/master.m3u8" && it.isDirectMedia })
    }

    @Test
    fun vidHideSingleQuotedLinks_streamtapeChainedSubstring_andDoodPassMd5_extractPlayableStreams() = runBlocking {
        val vidHideSingleQuoteHtml = """
            <html><body>
              <script>
                var links = {
                  'hls4': '/hls2/01/98765/urlset/master.txt?t=abc',
                  hls2: 'https://cdn.vidhideplus.com/stream/v2/master.txt'
                };
              </script>
            </body></html>
        """.trimIndent()

        val streamtapeHtml = """
            <html><body>
              <script>
                document.getElementById('botlink').innerHTML = '//streamtape.com/get_video?' + ('xyzabcid=vid123&expires=999999&ip=1.2.3.4&token=tok999').substring(3).substring(3);
              </script>
            </body></html>
        """.trimIndent()

        val doodHtml = """
            <html><body>
              <script>
                ${'$'}.get('/pass_md5/12345-abcde/tok_dood', function(data) {});
              </script>
            </body></html>
        """.trimIndent()

        val detailHtml = """
            <html><body>
              <iframe src="https://vidhideplus.com/e/sq123"></iframe>
              <iframe src="https://streamtape.com/e/st123"></iframe>
              <iframe src="https://dood.wf/e/dd123"></iframe>
            </body></html>
        """.trimIndent()

        val fetcher = MapFetcher(
            mapOf(
                "https://cuevana.gs/pelicula/multi-hosts" to detailHtml,
                "https://vidhideplus.com/e/sq123" to vidHideSingleQuoteHtml,
                "https://streamtape.com/e/st123" to streamtapeHtml,
                "https://dood.wf/e/dd123" to doodHtml,
                "https://dood.wf/pass_md5/12345-abcde/tok_dood" to "https://cdn-dood.example/v/abc/"
            )
        )
        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(detailHtml, "https://cuevana.gs/pelicula/multi-hosts"),
            rawHtml = detailHtml,
            pageUrl = "https://cuevana.gs/pelicula/multi-hosts",
            useDesktopMode = true
        )

        val vidHideHls4 = "https://vidhideplus.com/hls2/01/98765/urlset/master.txt?t=abc"
        assertTrue(streams.any { it.url == vidHideHls4 && it.isDirectMedia })
        assertTrue(VideoStreamExtractor.isDirectVideoUrl(vidHideHls4))
        assertEquals("application/x-mpegURL", VideoStreamExtractor.inferMimeType(vidHideHls4))
        assertTrue(streams.any { it.url.contains("streamtape.com/get_video?id=vid123") && it.isDirectMedia })
        assertTrue(streams.any { it.url.startsWith("https://cdn-dood.example/v/abc/") && it.url.contains("token=tok_dood") && it.isDirectMedia })
    }

    @Test
    fun webCatalogExtractor_localizedSearchTitlesFallback_andDetailMirrorFailover() = runBlocking {
        val searchHtml = """
            <html><body>
              <div class="items">
                <article class="item">
                  <a href="https://cuevana.gs/pelicula/intensamente-2">
                    <img src="https://cuevana.gs/img/intensamente.jpg" />
                    <h3 class="Title">Intensamente 2 / Inside Out 2</h3>
                  </a>
                </article>
              </div>
            </body></html>
        """.trimIndent()

        val mirrorDetailHtml = """
            <html><body>
              <h1>Intensamente 2</h1>
              <iframe src="https://cdn.cuevana.biz/direct/intensamente2.m3u8"></iframe>
            </body></html>
        """.trimIndent()

        val fetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return when {
                    url.startsWith("https://cuevana.gs/search?q=") -> searchHtml
                    url == "https://cuevana.gs/pelicula/intensamente-2" -> throw java.io.IOException("Primary timeout")
                    url == "https://cuevana.biz/pelicula/intensamente-2" -> mirrorDetailHtml
                    else -> ""
                }
            }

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

        val extractor = WebCatalogExtractor(fetcher)
        val source = ExtractionSourceDescriptor("cuevana", "Cuevana", "https://cuevana.gs", "Películas", "#E50914")
        val found = extractor.searchSource(source, "Inside Out 2", page = 1).getOrThrow()
        assertEquals(1, found.size)
        assertTrue(found.first().title.contains("Intensamente 2"))

        val detail = extractor.extractMediaDetail(found.first(), source).getOrThrow()
        assertTrue(detail.streams.any { it.url == "https://cdn.cuevana.biz/direct/intensamente2.m3u8" })
    }

    @Test
    fun priorityScoring_okruHls_vk_sendvid_yourupload_and_dohParsing() = runBlocking {
        assertTrue(
            VideoStreamExtractor.serverCandidatePriorityScore("Opción", "https://vidhidepro.com/v/abc") >
                VideoStreamExtractor.serverCandidatePriorityScore("Opción", "https://random-ad-embed.example/p/123")
        )
        assertTrue(
            VideoStreamExtractor.serverCandidatePriorityScore("Filemoon", "https://filemoon.sx/e/xyz") >
                VideoStreamExtractor.serverCandidatePriorityScore("VK", "https://vkvideo.ru/video_ext.php?oid=1&id=2")
        )

        val okNestedHtml = """
            <html><body>
              <div data-options='{"flashvars":{"metadata":{"hlsMasterPlaylistUrl":"https://vd1.okcdn.ru/hls/master.m3u8","videos":[{"name":"hd","url":"https://vd1.okcdn.ru/video720.mp4"}]}}}'></div>
            </body></html>
        """.trimIndent()
        val vkHtml = """<html><body><script>var playerParams = {"hls":"https:\/\/cdn.vkvideo.ru\/hls\/1080.m3u8","url720":"https:\/\/cdn.vkvideo.ru\/mp4\/720.mp4"};</script></body></html>"""
        val sendvidHtml = """<html><body><video><source id="video_source" src="https://cdn.sendvid.com/v/sv123.mp4" type="video/mp4"/></video></body></html>"""
        val yourUploadHtml = """<html><body><script>jwplayerOptions = { file: 'https://cdn.yourupload.com/media/yu999.mp4' };</script></body></html>"""

        val detailHtml = """
            <html><body>
              <iframe src="https://ok.ru/videoembed/998877"></iframe>
              <iframe src="https://vkvideo.ru/video_ext.php?oid=1&id=2"></iframe>
              <iframe src="https://sendvid.com/embed/sv123"></iframe>
              <iframe src="https://www.yourupload.com/embed/yu999"></iframe>
            </body></html>
        """.trimIndent()

        val fetcher = MapFetcher(
            mapOf(
                "https://cuevana.gs/pelicula/extra-hosts" to detailHtml,
                "https://ok.ru/videoembed/998877" to okNestedHtml,
                "https://vkvideo.ru/video_ext.php?oid=1&id=2" to vkHtml,
                "https://sendvid.com/embed/sv123" to sendvidHtml,
                "https://www.yourupload.com/embed/yu999" to yourUploadHtml
            )
        )
        val extractor = VideoStreamExtractor(fetcher)
        val streams = extractor.extractStreams(
            doc = Jsoup.parse(detailHtml, "https://cuevana.gs/pelicula/extra-hosts"),
            rawHtml = detailHtml,
            pageUrl = "https://cuevana.gs/pelicula/extra-hosts",
            useDesktopMode = true
        )

        assertTrue(streams.any { it.url == "https://vd1.okcdn.ru/hls/master.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.vkvideo.ru/hls/1080.m3u8" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.sendvid.com/v/sv123.mp4" && it.isDirectMedia })
        assertTrue(streams.any { it.url == "https://cdn.yourupload.com/media/yu999.mp4" && it.isDirectMedia })

        val dohJson = """{"Answer":[{"name":"example.com.","type":28,"data":"2001:db8::1"},{"name":"example.com.","type":1,"data":"93.184.216.34"}]}"""
        val parsedIps = ResilientDns.parseDohAddresses(dohJson)
        assertEquals(2, parsedIps.size)
        assertEquals("93.184.216.34", parsedIps.first().hostAddress)
    }
}

