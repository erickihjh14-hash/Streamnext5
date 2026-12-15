package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.CatalogSortOption
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.ui.viewmodel.sortedByOption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class WebCatalogExtractorTest {

    private class FakeWebPageFetcher(
        private val responses: Map<String, String>
    ) : WebPageFetcher {
        override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
            return responses[url] ?: ""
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

    @Test
    fun extractCatalog_separatesMoviesAndSeriesAcrossSectionsAndSubpages() = runBlocking {
        val homeHtml = """
            <html>
              <body>
                <nav><a href="https://cineweb.test/series">Series</a></nav>
                <div class="catalog">
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/matrix-1999" title="The Matrix (1999) 1080p">
                      <img data-src="https://cineweb.test/posters/matrix.jpg" />
                      <h2>The Matrix (1999) 1080p</h2>
                    </a>
                  </article>
                  <article class="movie">
                    <a href="https://cineweb.test/pelicula/avatar-2009" title="Avatar">
                      <img src="https://cineweb.test/posters/avatar.jpg" />
                      <h2>Avatar 2009</h2>
                    </a>
                  </article>
                </div>
              </body>
            </html>
        """.trimIndent()

        val seriesHtml = """
            <html>
              <body>
                <article class="serie">
                  <a href="https://cineweb.test/serie/dark-2017">
                    <img src="https://cineweb.test/posters/dark.jpg" />
                    <h3>Dark (2017)</h3>
                  </a>
                </article>
                <article class="serie">
                  <a href="https://cineweb.test/serie/andor-2022">
                    <img src="https://cineweb.test/posters/andor.jpg" />
                    <h3>Andor (2022)</h3>
                  </a>
                </article>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/" to homeHtml,
                    "https://cineweb.test/series" to seriesHtml
                )
            )
        )

        val source = ExtractionSourceDescriptor(
            id = "src1",
            name = "CineWeb",
            url = "https://cineweb.test/",
            category = "Películas",
            accentHex = "#E50914"
        )

        val items = extractor.extractCatalog(source).getOrThrow()
        assertEquals(4, items.size)
        val movies = items.filter { it.mediaType == MediaType.MOVIE }
        val series = items.filter { it.mediaType == MediaType.SERIES }
        assertEquals(2, movies.size)
        assertEquals(2, series.size)
        assertEquals("https://cineweb.test/posters/matrix.jpg", movies.first { it.title.contains("Matrix") }.posterUrl)

        val sortedAZ = items.sortedByOption(CatalogSortOption.TITLE_ASC).map { it.title }
        assertEquals("Andor (2022)", sortedAZ.first())
        val sortedYear = items.sortedByOption(CatalogSortOption.YEAR_DESC).map { it.year }
        assertEquals("2022", sortedYear.first())
    }

    @Test
    fun extractMediaDetail_unwrapsNestedIframeAndBase64VideoStreamsAndEpisodes() = runBlocking {
        // Base64 of "https://cdn.stream.test/master.m3u8" = "aHR0cHM6Ly9jZG4uc3RyZWFtLnRlc3QvbWFzdGVyLm0zdTg="
        val detailHtml = """
            <html>
              <head>
                <meta property="og:title" content="Serie Ejemplo" />
                <meta property="og:image" content="https://cineweb.test/bg.jpg" />
              </head>
              <body>
                <div class="synopsis">Sinopsis completa de prueba.</div>
                <iframe src="https://embed.cineweb.test/player/101"></iframe>
                <ul class="episodios">
                  <li><a href="https://cineweb.test/ep/s01e01">S01E01 Piloto</a></li>
                  <li><a href="https://cineweb.test/ep/s01e02">S01E02 Segundo</a></li>
                </ul>
              </body>
            </html>
        """.trimIndent()

        val embedHtml = """
            <html>
              <body>
                <iframe data-src="https://host.video.test/e/xyz"></iframe>
              </body>
            </html>
        """.trimIndent()

        val hostHtml = """
            <html>
              <body>
                <script>
                  var s = atob("aHR0cHM6Ly9jZG4uc3RyZWFtLnRlc3QvbWFzdGVyLm0zdTg=");
                  var backup = { file: "https://cdn.stream.test/video_720p.mp4" };
                </script>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/serie/ejemplo" to detailHtml,
                    "https://embed.cineweb.test/player/101" to embedHtml,
                    "https://host.video.test/e/xyz" to hostHtml
                )
            )
        )

        val stubItem = com.streamnext.app.data.model.CatalogMediaItem(
            id = "item1",
            title = "Serie Ejemplo",
            posterUrl = "",
            detailUrl = "https://cineweb.test/serie/ejemplo",
            sourceId = "src1",
            sourceName = "CineWeb",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(stubItem).getOrThrow()
        assertEquals(2, detail.episodes.size)
        assertEquals(1, detail.episodes[0].seasonNumber)
        assertEquals(1, detail.episodes[0].episodeNumber)
        assertEquals(2, detail.episodes[1].episodeNumber)
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://cdn.stream.test/video_720p.mp4" })
    }

    @Test
    fun jsUnpacker_unpacksRadix62PackedPayload() {
        val packed = "eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\\\b'+c.toString(a)+'\\\\b','g'),k[c]);return p}('0 1={\"2\":\"3://4.5/6.7\"};',8,8,'var|cfg|hls|https|cdn|test|master|m3u8'.split('|')))"
        val unpacker = JsUnpacker(packed)
        assertTrue(unpacker.detect())
        val unpacked = unpacker.unpack() ?: ""
        assertTrue(unpacked.contains("https://cdn.test/master.m3u8"))
    }

    @Test
    fun extractMediaDetail_extractsMixDropAndOkRuHosts() = runBlocking {
        val detailHtml = """
            <html>
              <body>
                <div class="player">
                  <iframe src="https://mixdrop.ag/emb/abc123"></iframe>
                  <iframe src="https://ok.ru/videoembed/98765"></iframe>
                </div>
              </body>
            </html>
        """.trimIndent()

        val mixdropHtml = """
            <html><body><script>MDCore.wurl="//s1.mixdrop.cdn/v/movie.mp4?s=1";</script></body></html>
        """.trimIndent()

        val okruHtml = """
            <html><body><div data-options='{"flashvars":{"metadata":"{\"videos\":[{\"name\":\"hd\",\"url\":\"https://vd.ok.ru/720.mp4\"}]}"}}'></div></body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/pelicula/accion" to detailHtml,
                    "https://mixdrop.ag/e/abc123" to mixdropHtml,
                    "https://ok.ru/videoembed/98765" to okruHtml
                )
            )
        )

        val stubItem = com.streamnext.app.data.model.CatalogMediaItem(
            id = "m1",
            title = "Acción Total",
            posterUrl = "",
            detailUrl = "https://cineweb.test/pelicula/accion",
            sourceId = "src1",
            sourceName = "CineWeb",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(stubItem).getOrThrow()
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://s1.mixdrop.cdn/v/movie.mp4?s=1" })
    }

    @Test
    fun presetProviders_mapToValidExtractionDescriptors() {
        val presets = com.streamnext.app.data.PresetSources.presetProviders
        val expectedSize = presets.size
        assertEquals(expectedSize, presets.size)
        assertEquals(presets.size, presets.map { it.id }.toSet().size)
        assertTrue(presets.all { it.defaultEnabled })
        presets.forEach { preset ->
            val desc = ExtractionSourceDescriptor.fromPreset(preset)
            assertEquals(preset.id, desc.id)
            assertEquals(preset.url, desc.url)
            assertEquals(false, desc.isCustom)
        }
        val quickAdd = com.streamnext.app.data.PresetSources.popularQuickAddSites
        assertEquals(14, quickAdd.size)
        assertEquals(quickAdd.size, quickAdd.map { it.id }.toSet().size)
        assertTrue(quickAdd.all { it.url.startsWith("https://") && it.name.isNotBlank() })
    }

    @Test
    fun buildSiteSearchUrl_usesStreamFlixEndpointsForPresets() {
        assertEquals(
            "https://cuevana.gs/search?q=inception",
            WebCatalogExtractor.buildSiteSearchUrl("https://cuevana.gs", "inception")
        )
        assertEquals(
            "https://www.cinecalidad.am/?s=avatar",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.cinecalidad.am", "avatar")
        )
        assertEquals(
            "https://sololatino.net/buscar?q=batman",
            WebCatalogExtractor.buildSiteSearchUrl("https://sololatino.net", "batman")
        )
        assertEquals(
            "https://pelisflixhd.win/busqueda/dune",
            WebCatalogExtractor.buildSiteSearchUrl("https://pelisflixhd.win", "dune")
        )
        assertEquals(
            "https://www.lacartoons.com/?Titulo=ben",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.lacartoons.com", "ben")
        )
        assertEquals(
            "https://pelisplushd.bz/search?s=matrix",
            WebCatalogExtractor.buildSiteSearchUrl("https://pelisplushd.bz", "matrix")
        )
        assertEquals(
            "https://doramasmp4.dev/buscar?q=goblin",
            WebCatalogExtractor.buildSiteSearchUrl("https://doramasmp4.dev", "goblin")
        )
        assertEquals(
            "https://www3.animefenix.tv/animes?q=naruto",
            WebCatalogExtractor.buildSiteSearchUrl("https://www3.animefenix.tv", "naruto")
        )
        assertEquals(
            "https://hianime.to/search?keyword=bleach",
            WebCatalogExtractor.buildSiteSearchUrl("https://hianime.to", "bleach")
        )
        assertEquals(
            "https://animepahe.ru/anime?q=one+piece",
            WebCatalogExtractor.buildSiteSearchUrl("https://animepahe.ru", "one piece")
        )
        assertEquals(
            "https://archive.org/details/feature_films?query=nosferatu",
            WebCatalogExtractor.buildSiteSearchUrl("https://archive.org/details/feature_films", "nosferatu")
        )
        assertTrue(WebCatalogExtractor.isTrailerOrPromoMedia("Dune 2 Tráiler Oficial", "https://site.test/dune"))
        assertTrue(WebCatalogExtractor.isTrailerOrPromoMedia("Resumen en 10 minutos", "https://site.test/recap"))
        assertTrue(WebCatalogExtractor.isTrailerOrPromoMedia("Naruto Opening 16", "https://site.test/op"))
        assertFalse(WebCatalogExtractor.isTrailerOrPromoMedia("Dune Parte Dos (2024)", "https://site.test/pelicula/dune-2"))
    }

    @Test
    fun extractItemsFromHtml_extractsInternalBrowserResults() {
        val html = """
            <html><body>
              <article class="movie">
                <a href="https://cuevana.gs/pelicula/inception-2010">
                  <img src="https://cuevana.gs/posters/inception.jpg" />
                  <h2>Inception (2010)</h2>
                </a>
              </article>
            </body></html>
        """.trimIndent()
        val extractor = WebCatalogExtractor(FakeWebPageFetcher(emptyMap()))
        val items = extractor.extractItemsFromHtml(html, "https://cuevana.gs/search?q=inception", "Cuevana 3")
        assertEquals(1, items.size)
        assertEquals("Inception (2010)", items.first().title)
        assertEquals("https://cuevana.gs/pelicula/inception-2010", items.first().detailUrl)
    }

    @Test
    fun searchSource_enforcesStrictTitleMatchAndSupportsGenrePagination() = runBlocking {
        val page1Html = """
            <html><body>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/matrix-resurrections">
                  <img src="https://cineweb.test/posters/resurrections.jpg" />
                  <h2>The Matrix Resurrections (2021)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/matrix">
                  <img src="https://cineweb.test/posters/matrix.jpg" />
                  <h2>Matrix (1999)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/matrix-reloaded">
                  <img src="https://cineweb.test/posters/reloaded.jpg" />
                  <h2>Matrix Reloaded (2003)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/jack-sparrow">
                  <img src="https://cineweb.test/posters/unrelated.jpg" />
                  <h2>Jack Sparrow (2020)</h2>
                </a>
              </article>
            </body></html>
        """.trimIndent()

        val genrePage2Html = """
            <html><body>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/el-conjuro-2">
                  <img src="https://cineweb.test/posters/conjuro2.jpg" />
                  <h2>El Conjuro 2 (2016)</h2>
                </a>
              </article>
            </body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/?s=matrix" to page1Html,
                    "https://cineweb.test/genero/terror" to page1Html,
                    "https://cineweb.test/genero/terror/page/2/" to genrePage2Html,
                    "https://cineweb.test/genero/terror/page/2" to genrePage2Html
                )
            )
        )

        val source = ExtractionSourceDescriptor(
            id = "src1",
            name = "CineWeb",
            url = "https://cineweb.test/",
            category = "Películas",
            accentHex = "#E50914"
        )

        val withSequels = extractor.searchSource(source, "matrix", page = 1).getOrThrow()
        assertEquals(3, withSequels.size)
        assertEquals("Matrix (1999)", withSequels.first().title)
        assertTrue(withSequels.any { it.title.contains("Matrix Reloaded") })
        assertTrue(withSequels.any { it.title.contains("The Matrix Resurrections") })
        assertFalse(withSequels.any { it.title.contains("Jack Sparrow") })

        val genrePage2 = extractor.searchSource(source, "Terror", page = 2).getOrThrow()
        assertEquals(1, genrePage2.size)
        assertTrue(genrePage2.first().title.contains("El Conjuro 2"))
    }

    @Test
    fun isStrictTitleMatchForSearch_acceptsBaseAndSequelsWhileRejectingUnrelatedTitles() {
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Matrix (1999)", "matrix"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("The Matrix HD Latino", "Matrix"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Matrix Reloaded (2003)", "matrix"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("The Matrix Resurrections", "matrix"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Batman Begins (2005)", "Batman"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("The Lego Batman Movie", "Batman"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Naruto Shippuden", "Naruto"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("El Conjuro 2 (2016)", "El Conjuro"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("John Wick: Chapter 4", "John Wick"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("It (Eso) 2017", "It"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("It: Chapter Two", "It"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Spider-Man (2002)", "Spiderman"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Spider-Man: No Way Home", "Spiderman"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("The Amazing Spider-Man 2", "Spiderman"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Dune (2021) Dual", "Dune"))

        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Jack Sparrow", "Arrow"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Titanic", "It"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Supergirl", "Up"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("John Wick 3", "John Wick 2"))
    }

    @Test
    fun buildSiteSearchEndpoints_includesPaginationAcrossProvidersForSequelDiscovery() {
        val cuevanaP2 = WebCatalogExtractor.buildSiteSearchEndpoints("https://cuevana.gs", "john+wick", page = 2)
        val animeflvP2 = WebCatalogExtractor.buildSiteSearchEndpoints("https://www3.animeflv.net", "naruto", page = 2)
        val flixP2 = WebCatalogExtractor.buildSiteSearchEndpoints("https://flixlatam.com", "matrix", page = 2)

        assertTrue(cuevanaP2.any { it.contains("page=2") || it.contains("/page/2") })
        assertTrue(animeflvP2.any { it.contains("page=2") })
        assertTrue(flixP2.any { it.contains("page=2") || it.contains("/page/2") })
    }

    @Test
    fun searchSource_propagatesHttpStatusExceptionOn409And500() = runBlocking {
        val failingFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                if (url.contains("409")) {
                    throw HttpStatusException(code = 409, host = "blocked.test", message = "HTTP 409 Conflict")
                }
                throw HttpStatusException(code = 500, host = "broken.test", message = "HTTP 500 Server Error")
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

        val extractor = WebCatalogExtractor(failingFetcher)

        val source409 = ExtractionSourceDescriptor(
            id = "s409",
            name = "BlockedSite",
            url = "https://blocked.test/",
            category = "Películas",
            accentHex = "#E50914"
        )
        val res409 = extractor.searchSource(source409, "409test", page = 1)
        assertTrue(res409.isFailure)
        val ex409 = res409.exceptionOrNull() as? HttpStatusException
        assertEquals(409, ex409?.code)

        val source500 = ExtractionSourceDescriptor(
            id = "s500",
            name = "BrokenSite",
            url = "https://broken.test/",
            category = "Películas",
            accentHex = "#E50914"
        )
        val res500 = extractor.searchSource(source500, "500test", page = 1)
        assertTrue(res500.isFailure)
        val ex500 = res500.exceptionOrNull() as? HttpStatusException
        assertEquals(500, ex500?.code)
    }

    @Test
    fun extractMediaDetail_ordersOutOfOrderMultiSeasonHtmlEpisodesCorrectly() = runBlocking {
        val seriesHtml = """
            <html>
              <body>
                <div class="season" data-season="2">
                  <ul class="episodios">
                    <li>
                      <div class="numerando">2 - 10</div>
                      <a href="https://cineweb.test/temporada-2/episodio-10">Final T2</a>
                    </li>
                    <li>
                      <div class="numerando">2 - 1</div>
                      <a href="https://cineweb.test/temporada-2/episodio-1">Estreno T2</a>
                    </li>
                  </ul>
                </div>
                <div class="season" data-season="1">
                  <ul class="episodios">
                    <li><a href="https://cineweb.test/ep/t1e3">T1E3 Tercero</a></li>
                    <li><a href="https://cineweb.test/ep/t1e1">T1E1 Piloto</a></li>
                    <li><a href="https://cineweb.test/ep/t1e2">T1E2 Segundo</a></li>
                  </ul>
                </div>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(mapOf("https://cineweb.test/serie/multi" to seriesHtml))
        )

        val stub = com.streamnext.app.data.model.CatalogMediaItem(
            id = "s_multi",
            title = "Serie Multi",
            posterUrl = "",
            detailUrl = "https://cineweb.test/serie/multi",
            sourceId = "src1",
            sourceName = "CineWeb",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(stub).getOrThrow()
        assertEquals(MediaType.SERIES, detail.item.mediaType)
        assertEquals(5, detail.episodes.size)
        assertEquals(
            listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1, 2 to 10),
            detail.episodes.map { it.seasonNumber to it.episodeNumber }
        )
    }

    @Test
    fun extractArchiveOrgDetail_ordersMultiEpisodeFilesBySeasonAndEpisode() = runBlocking {
        val metadataJson = """
            {
              "metadata": {
                "title": "Colección Clásica",
                "year": "2020",
                "description": "Serie completa en archive."
              },
              "files": [
                {"name": "Show_S02E01_Return.mp4", "format": "MPEG4"},
                {"name": "Show_S01E10_Finale.mp4", "format": "MPEG4"},
                {"name": "Show_S01E02_Second.mp4", "format": "MPEG4"},
                {"name": "Show_S01E01_Pilot.mp4", "format": "MPEG4"}
              ]
            }
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(mapOf("https://archive.org/metadata/classic_show" to metadataJson))
        )

        val stub = com.streamnext.app.data.model.CatalogMediaItem(
            id = "arch1",
            title = "Colección Clásica",
            posterUrl = "",
            detailUrl = "https://archive.org/details/classic_show",
            sourceId = "arch",
            sourceName = "Archive",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(stub).getOrThrow()
        assertEquals(MediaType.SERIES, detail.item.mediaType)
        assertEquals(4, detail.episodes.size)
        assertEquals(
            listOf(1 to 1, 1 to 2, 1 to 10, 2 to 1),
            detail.episodes.map { it.seasonNumber to it.episodeNumber }
        )
    }

    @Test
    fun extractEpisodeStreams_neverReturnsWebpageUrlWhenNoVideoExists() = runBlocking {
        val emptyPageHtml = """
            <html><body><h1>Película Sin Servidores</h1><p>Próximamente</p></body></html>
        """.trimIndent()
        val episodeUrl = "https://cineweb.test/episodio/sin-video-1x1"
        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(mapOf(episodeUrl to emptyPageHtml))
        )
        val ep = com.streamnext.app.data.model.ExtractedEpisode(
            seasonNumber = 1,
            episodeNumber = 1,
            title = "Sin video",
            detailUrl = episodeUrl
        )
        val streams = extractor.extractEpisodeStreams(ep, "https://cineweb.test/serie/test").getOrThrow()
        assertTrue(streams.isEmpty())
    }

    @Test
    fun extractMediaDetail_resolvesCuevanaFastApiAndVoeF7AndGxPlayer() = runBlocking {
        // Construct an encoded VOE F7 payload for {"source":"https://cdn.voe.test/hls/master.m3u8"}
        val rawJson = """{"source":"https://cdn.voe.test/hls/master.m3u8"}"""
        val b64First = android.util.Base64.encodeToString(rawJson.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        val reversed = b64First.reversed()
        val shifted = reversed.map { (it.code + 3).toChar() }.joinToString("")
        val b64Second = android.util.Base64.encodeToString(shifted.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        val rot13ed = b64Second.map { c ->
            when (c) {
                in 'A'..'Z' -> ((c - 'A' + 13) % 26 + 'A'.code).toChar()
                in 'a'..'z' -> ((c - 'a' + 13) % 26 + 'a'.code).toChar()
                else -> c
            }
        }.joinToString("")

        val moviePageHtml = """
            <html><head><title>Matrix Cuevana</title></head><body><div>WP FastAPI Cuevana</div></body></html>
        """.trimIndent()
        val fastApiSingleJson = """{"data":{"_id":4242,"title":"Matrix","type":"movies"}}"""
        val fastApiPlayerJson = """
            {
              "data": {
                "embeds": [
                  {"server":"VOE","language":"Latino","url":"https://mysync.mov/stream/abc"},
                  {"server":"GxPlayer","language":"Subtitulado","url":"https://watch.gxplayer.xyz/watch?v=99"}
                ]
              }
            }
        """.trimIndent()
        val bridgeHtml = """<script>window.location.replace("https://voe.sx/e/voe123");</script>"""
        val voeHtml = """
            <html><body><script type="application/json">["$rot13ed"]</script></body></html>
        """.trimIndent()
        val gxHtml = """
            <html><body><script>var video = {"id":"111","uid":"u222","md5":"m333","status":"ok"};</script></body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cuevana.gs/pelicula/the-matrix" to moviePageHtml,
                    "https://cuevana.gs/wp-api/v1/single/movies?slug=the-matrix&postType=movies" to fastApiSingleJson,
                    "https://cuevana.gs/wp-api/v1/player?postId=4242&demo=0" to fastApiPlayerJson,
                    "https://mysync.mov/stream/abc" to bridgeHtml,
                    "https://voe.sx/e/voe123" to voeHtml,
                    "https://watch.gxplayer.xyz/watch?v=99" to gxHtml
                )
            )
        )

        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "c1",
            title = "The Matrix",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/pelicula/the-matrix",
            sourceId = "preset_cuevana",
            sourceName = "Cuevana 3",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://cdn.voe.test/hls/master.m3u8" })
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://watch.gxplayer.xyz/m3u8/u222/m333/master.txt?s=1&id=111&cache=ok" })
        assertTrue(detail.streams.none { it.url == item.detailUrl })
    }

    @Test
    fun extractMediaDetail_resolvesFlixLatamPowAesAndJwtAndGoodstreamVidoza() = runBlocking {
        // Compute real AES-256-CBC cipher using FlixLatam's PoW (difficulty = 1)
        val challenge = "chal_test"
        val salt = "salt_test"
        val md = java.security.MessageDigest.getInstance("SHA-256")
        var nonce = 0
        var aesKey = ByteArray(0)
        while (true) {
            val h = md.digest((challenge + nonce).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            if (h.startsWith("0")) {
                aesKey = md.digest((challenge + nonce + salt).toByteArray(Charsets.UTF_8))
                break
            }
            nonce++
        }
        val iv = ByteArray(16) { it.toByte() }
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(aesKey, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        val encryptedBytes = cipher.doFinal("https://goodstream.one/embed-gs99.html".toByteArray(Charsets.UTF_8))
        val combined = iv + encryptedBytes
        val aesBase64 = android.util.Base64.encodeToString(combined, android.util.Base64.NO_WRAP)

        // Construct JWT for second server (Vidoza)
        val jwtPayloadJson = """{"link":"https://vidoza.net/embed-vz88.html"}"""
        val jwtPayloadB64 = android.util.Base64.encodeToString(
            jwtPayloadJson.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val fakeJwt = "eyJhbGciOiJub25lIn0.$jwtPayloadB64.sig"

        val flixHtml = """
            <html><body>
              <div class="pframe"><iframe src="https://embed.flixlatam.com/player/77"></iframe></div>
            </body></html>
        """.trimIndent()

        val embedPageHtml = """
            <html><body>
              <script>
                const POW_CHALLENGE = '$challenge';
                const POW_DIFFICULTY = 1;
                const POW_SALT = '$salt';
                var dataLink = [
                  {
                    "video_language": "LAT",
                    "sortedEmbeds": [
                      {"servername": "goodstream", "link": "$aesBase64"},
                      {"servername": "vidoza", "link": "$fakeJwt"}
                    ]
                  }
                ];
              </script>
            </body></html>
        """.trimIndent()

        val goodstreamHtml = """
            <html><body><script type="text/javascript">
              jwplayer("vplayer").setup({sources: [{file: "https://cdn.goodstream.test/video.m3u8"}]});
            </script></body></html>
        """.trimIndent()

        val vidozaHtml = """
            <html><body><video><source src="https://cdn.vidoza.test/movie.mp4" type="video/mp4" /></video></body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://flixlatam.com/pelicula-ejemplo/" to flixHtml,
                    "https://embed.flixlatam.com/player/77" to embedPageHtml,
                    "https://goodstream.one/embed-gs99.html" to goodstreamHtml,
                    "https://vidoza.net/embed-vz88.html" to vidozaHtml
                )
            )
        )

        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "fl1",
            title = "Pelicula Ejemplo",
            posterUrl = "",
            detailUrl = "https://flixlatam.com/pelicula-ejemplo/",
            sourceId = "preset_flixlatam",
            sourceName = "FlixLatam",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://cdn.goodstream.test/video.m3u8" })
        assertTrue(detail.streams.any { it.isDirectMedia && it.url == "https://cdn.vidoza.test/movie.mp4" })
        assertTrue(detail.streams.none { it.url == item.detailUrl })
    }

    @Test
    fun extractMediaDetail_resolvesCuevanaFastApiMultiSeasonEpisodesInOrder() = runBlocking {
        val seriesHtml = """
            <html><head><title>Serie Prueba</title></head><body><div>WP FastAPI</div></body></html>
        """.trimIndent()
        val singleSeriesJson = """
            {
              "data": {
                "_id": 777,
                "title": "Serie Prueba",
                "seasons": [
                  {"number": 2},
                  {"number": 1}
                ]
              }
            }
        """.trimIndent()
        val s1EpisodesJson = """
            {
              "data": [
                {"season": 1, "number": 3, "title": "Tercero", "slug": "serie-prueba-1x3"},
                {"season": 1, "number": 1, "title": "Piloto", "slug": "serie-prueba-1x1"},
                {"season": 1, "number": 2, "title": "Segundo", "slug": "serie-prueba-1x2"}
              ]
            }
        """.trimIndent()
        val s2EpisodesJson = """
            {
              "data": [
                {"season": 2, "number": 2, "title": "Segundo T2", "slug": "serie-prueba-2x2"},
                {"season": 2, "number": 1, "title": "Estreno T2", "slug": "serie-prueba-2x1"}
              ]
            }
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cuevana.gs/serie/serie-prueba" to seriesHtml,
                    "https://cuevana.gs/wp-api/v1/single/tvshows?slug=serie-prueba&postType=tvshows" to singleSeriesJson,
                    "https://cuevana.gs/wp-api/v1/single/episodes/list?_id=777&season=1&limit=100" to s1EpisodesJson,
                    "https://cuevana.gs/wp-api/v1/single/episodes/list?_id=777&season=2&limit=100" to s2EpisodesJson
                )
            )
        )

        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "cs1",
            title = "Serie Prueba",
            posterUrl = "",
            detailUrl = "https://cuevana.gs/serie/serie-prueba",
            sourceId = "preset_cuevana",
            sourceName = "Cuevana 3",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertEquals(MediaType.SERIES, detail.item.mediaType)
        assertEquals(5, detail.episodes.size)
        assertEquals(
            listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1, 2 to 2),
            detail.episodes.map { it.seasonNumber to it.episodeNumber }
        )
        assertEquals("https://cuevana.gs/episodio/serie-prueba-1x1", detail.episodes.first().detailUrl)
    }

    @Test
    fun inferMimeType_recognizesDisguisedHlsDashMp4AndMkv() {
        assertEquals(
            "application/x-mpegURL",
            VideoStreamExtractor.inferMimeType("https://watch.gxplayer.xyz/m3u8/u222/m333/master.txt?s=1", "GxPlayer")
        )
        assertEquals(
            "application/x-mpegURL",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/live/playlist.m3u8?token=abc")
        )
        assertEquals(
            "application/dash+xml",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/stream/manifest.mpd")
        )
        assertEquals(
            "video/mp4",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/movies/film.mp4?expires=999")
        )
        assertEquals(
            "video/x-matroska",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/movies/film.mkv")
        )
    }

    @Test
    fun sessionCookieJar_sharesDomainCookiesAcrossInstancesAndClearsProperly() {
        SessionCookieJar.clearShared()
        val jarExtractor = SessionCookieJar()
        val jarExoPlayer = SessionCookieJar()

        val pageHttpUrl = okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host("streamhost.test")
            .addPathSegments("player/1")
            .build()
        val cdnHttpUrl = okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host("cdn.streamhost.test")
            .addPathSegments("hls/master.m3u8")
            .build()

        val sessionCookie = okhttp3.Cookie.Builder()
            .name("cf_clearance")
            .value("tok_123")
            .domain("streamhost.test")
            .expiresAt(System.currentTimeMillis() + 600_000L)
            .build()

        jarExtractor.saveFromResponse(pageHttpUrl, listOf(sessionCookie))
        val loadedForSubdomain = jarExoPlayer.loadForRequest(cdnHttpUrl)
        assertTrue(loadedForSubdomain.any { it.name == "cf_clearance" && it.value == "tok_123" })

        SessionCookieJar.clearShared()
        assertTrue(jarExoPlayer.loadForRequest(cdnHttpUrl).isEmpty())
    }

    @Test
    fun resilientDns_parsesDohJsonRecordsAndResolvesIpLiterals() {
        val sampleDohJson = """
            {
              "Status": 0,
              "Answer": [
                {"name": "cdn.example.com", "type": 5, "TTL": 60, "data": "alias.example.net."},
                {"name": "alias.example.net", "type": 1, "TTL": 300, "data": "104.21.45.67"},
                {"name": "alias.example.net", "type": 28, "TTL": 300, "data": "2606:4700:3030::6815:2d43"}
              ]
            }
        """.trimIndent()

        val parsed = ResilientDns.parseDohAddresses(sampleDohJson)
        assertEquals(2, parsed.size)
        assertEquals("104.21.45.67", parsed[0].hostAddress)
        assertTrue(ResilientDns.parseDohAddresses("""{"Status":3}""").isEmpty())

        val loopback = ResilientDns.lookup("127.0.0.1")
        assertEquals(1, loopback.size)
        assertEquals("127.0.0.1", loopback.first().hostAddress)
    }

    @Test
    fun cleanMediaUrl_and_isLikelyStreamUrl_handleEscapedSlashesProxyParamsAndAssets() {
        // Escaped slashes and unicode ampersands from JSON/JS scripts
        val dirty = "\"https:\\/\\/cdn.stream.test\\/hls\\/master.m3u8?token=abc\\u0026exp=999\";"
        assertEquals(
            "https://cdn.stream.test/hls/master.m3u8?token=abc&exp=999",
            VideoStreamExtractor.cleanMediaUrl(dirty, "https://embed.example.com/player")
        )

        // Proxy ?url= unwrapping
        val proxied = "https://proxy.example.com/p?url=https%3A%2F%2Fcdn.real.test%2Fvideo.mp4%3Fs%3D1&ref=foo"
        assertEquals(
            "https://cdn.real.test/video.mp4?s=1",
            VideoStreamExtractor.cleanMediaUrl(proxied)
        )

        // Relative path resolution
        assertEquals(
            "https://embed.example.com/hls/v1/playlist.m3u8",
            VideoStreamExtractor.cleanMediaUrl("/hls/v1/playlist.m3u8", "https://embed.example.com/player/12")
        )

        // Stream URL recognition vs static assets / non-video URLs
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/hls/master.m3u8?t=123"))
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/dash/manifest.mpd"))
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/stream/playlist?token=abc"))
        org.junit.Assert.assertFalse(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/assets/poster.jpg"))
        org.junit.Assert.assertFalse(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/app.js"))
        org.junit.Assert.assertFalse(VideoStreamExtractor.isLikelyStreamUrl("blob:https://embed.example.com/12345"))
    }

    @Test
    fun extractMediaDetail_extractsHlsLoadSourceAndPlayerLoadSource() = runBlocking {
        val pageHtml = """
            <html><body>
              <script>
                var hls = new Hls();
                hls.loadSource('https:\/\/cdn.hlsjs.test\/live\/stream_1080p.m3u8?tk=xyz');
              </script>
            </body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(mapOf("https://cineweb.test/pelicula/hlsjs-demo" to pageHtml))
        )
        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "hls1",
            title = "HLS Demo",
            posterUrl = "",
            detailUrl = "https://cineweb.test/pelicula/hlsjs-demo",
            sourceId = "src1",
            sourceName = "CineWeb",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertTrue(
            detail.streams.any {
                it.isDirectMedia && it.url == "https://cdn.hlsjs.test/live/stream_1080p.m3u8?tk=xyz"
            }
        )
    }

    @Test
    fun isLikelyStreamUrl_and_isDirectVideoUrl_rejectSegmentsSubtitlesImagesAndTrailers() {
        val rejectedUrls = listOf(
            "https://cdn.example.com/hls/seg_0001.ts",
            "https://cdn.example.com/hls/segment-42.ts?token=abc",
            "https://cdn.example.com/dash/init_v1.m4s",
            "https://cdn.example.com/hls/sub_es.vtt",
            "https://cdn.example.com/hls/caps.srt",
            "https://cdn.example.com/hls/enc.key",
            "https://cdn.example.com/hls/poster.webp",
            "https://cdn.example.com/hls/audio_es.aac",
            "https://cdn.example.com/videos/movie-trailer.mp4",
            "https://cdn.example.com/videos/preview/clip.m3u8"
        )
        rejectedUrls.forEach { badUrl ->
            org.junit.Assert.assertFalse("Expected rejected by isLikelyStreamUrl: $badUrl", VideoStreamExtractor.isLikelyStreamUrl(badUrl))
            org.junit.Assert.assertFalse("Expected rejected by isDirectVideoUrl: $badUrl", VideoStreamExtractor.isDirectVideoUrl(badUrl))
        }

        // Valid playable playlists/videos must still pass
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/hls/master.m3u8?token=ok"))
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/dash/manifest.mpd"))
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://cdn.example.com/movies/feature_1080p.mp4"))
        assertTrue(VideoStreamExtractor.isLikelyStreamUrl("https://watch.gxplayer.xyz/m3u8/u1/m2/master.txt?s=1"))
    }

    @Test
    fun cleanMediaUrl_decodesHexAndUnicodeEscapesAndProxyParams() {
        val hexAndUnicode = "https:\\x2f\\x2fcdn.stream.test\\u002Fhls\\u002Fmaster.m3u8?tk\\u003dxyz\\x26exp\\x3d99"
        assertEquals(
            "https://cdn.stream.test/hls/master.m3u8?tk=xyz&exp=99",
            VideoStreamExtractor.cleanMediaUrl(hexAndUnicode)
        )

        val proxyFile = "https://relay.example.com/wrap?file=https%3A%2F%2Fmedia.cdn.test%2Fmovie.mp4%3Fh%3D1"
        assertEquals(
            "https://media.cdn.test/movie.mp4?h=1",
            VideoStreamExtractor.cleanMediaUrl(proxyFile)
        )
    }

    @Test
    fun rankAndDeduplicateStreams_prefersMasterHlsOverDashMp4VariantsAndEmbeds() {
        val embed = com.streamnext.app.data.model.ExtractedStream("Embed", "https://host.test/embed/1", isDirectMedia = false)
        val mp4 = com.streamnext.app.data.model.ExtractedStream("MP4", "https://cdn.test/video_720p.mp4", isDirectMedia = true)
        val dash = com.streamnext.app.data.model.ExtractedStream("DASH", "https://cdn.test/manifest.mpd", isDirectMedia = true)
        val variantHls = com.streamnext.app.data.model.ExtractedStream("Variant", "https://cdn.test/hls/chunklist_480.m3u8", isDirectMedia = true)
        val masterHls = com.streamnext.app.data.model.ExtractedStream("Master", "https://cdn.test/hls/master.m3u8", isDirectMedia = true)
        val tsSegment = com.streamnext.app.data.model.ExtractedStream("Segment", "https://cdn.test/hls/seg_01.ts", isDirectMedia = true)

        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(
            listOf(embed, tsSegment, mp4, variantHls, dash, masterHls)
        )
        assertEquals(5, ranked.size)
        // Master HLS siempre primero. Tras e2cb9d5 (quality-first), un MP4
        // 720p conocido (173) supera por poco a la variante HLS 480p (172)
        // y al DASH sin resolución anunciada (168); el embed va último.
        assertEquals("https://cdn.test/hls/master.m3u8", ranked[0].url)
        assertEquals("https://cdn.test/video_720p.mp4", ranked[1].url)
        assertEquals("https://cdn.test/hls/chunklist_480.m3u8", ranked[2].url)
        assertEquals("https://cdn.test/manifest.mpd", ranked[3].url)
        assertEquals("https://host.test/embed/1", ranked[4].url)
    }

    @Test
    fun extractStreamsFromBrowserHtml_autoDetectsDirectStreamsConfigsAndEmbedsWithoutSegments() {
        val html = """
            <html>
              <head>
                <meta property="og:video:secure_url" content="https://cdn.meta.test/movie_720p.mp4" />
              </head>
              <body>
                <video data-src="https://cdn.dom.test/hls/seg_01.ts"></video>
                <iframe data-src="https://embed.provider.test/e/xyz123"></iframe>
                <script>
                  var config = {
                    hlsUrl: "https:\\x2f\\x2fcdn.auto.test\\u002Fhls\\u002Fmaster.m3u8?tk\\u003dabc123",
                    subtitle: "https://cdn.auto.test/hls/subs_es.vtt"
                  };
                  var previewClip = "https://cdn.auto.test/videos/trailer.mp4";
                </script>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(FakeWebPageFetcher(emptyMap()))
        val detected = extractor.extractStreamsFromBrowserHtml(html, "https://cineweb.test/ver/pelicula")

        assertTrue(detected.any { it.isDirectMedia && it.url == "https://cdn.auto.test/hls/master.m3u8?tk=abc123" })
        assertTrue(detected.any { it.isDirectMedia && it.url == "https://cdn.meta.test/movie_720p.mp4" })
        assertTrue(detected.any { !it.isDirectMedia && it.url == "https://embed.provider.test/e/xyz123" })
        // Master HLS must be ranked first
        assertEquals("https://cdn.auto.test/hls/master.m3u8?tk=abc123", detected.first().url)
        // Segments, subtitles and trailers must be filtered out
        assertTrue(detected.none { it.url.endsWith(".ts") || it.url.endsWith(".vtt") || it.url.contains("trailer") })
    }

    @Test
    fun resilientDns_prefersIpv4AheadOfIpv6_andExtractsInterstitialRedirects() {
        val v6 = java.net.InetAddress.getByName("2606:4700:3030::6815:2d43")
        val v4 = java.net.InetAddress.getByName("104.21.45.67")
        val sorted = ResilientDns.preferIpv4First(listOf(v6, v4))
        assertEquals(listOf(v4, v6), sorted)

        val metaHtml = """<html><head><meta http-equiv="refresh" content="0;url=https://stream.example/watch/1"></head></html>"""
        assertEquals(
            "https://stream.example/watch/1",
            DefaultWebPageFetcher.extractHtmlOrJsRedirect(metaHtml, "https://vertexaisearch.cloud.google.com/r")
        )
        val jsHtml = """<html><script>window.location.replace('/pelicula/dune');</script></html>"""
        assertEquals(
            "https://portal.example/pelicula/dune",
            DefaultWebPageFetcher.extractHtmlOrJsRedirect(jsHtml, "https://portal.example/go")
        )
    }

    @Test
    fun extractMediaDetail_recoversViaWebViewOnHttp403_andRetainsUnreachableEmbedFallbacks() = runBlocking {
        val detailUrl = "https://protected.example/pelicula/matrix"
        val embedUrl = "https://slowhost.example/embed/xyz777"
        val protectedHtml = """
            <html><body>
              <h1>The Matrix</h1>
              <div class="player"><iframe src="$embedUrl"></iframe></div>
            </body></html>
        """.trimIndent()

        val recoveringFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                if (url == detailUrl) {
                    throw HttpStatusException(403, "protected.example", "HTTP 403 Forbidden")
                }
                throw java.io.IOException("Timeout connecting to embed")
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
            ): String? = if (url == detailUrl) protectedHtml else null
        }

        val extractor = WebCatalogExtractor(recoveringFetcher)
        val item = com.streamnext.app.data.model.CatalogMediaItem(
            id = "p1",
            title = "The Matrix",
            posterUrl = "",
            detailUrl = detailUrl,
            sourceId = "src_prot",
            sourceName = "ProtectedSite",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertTrue(detail.streams.any { !it.isDirectMedia && it.url == embedUrl })
    }

    @Test
    fun webPageFetcher_detectsBinaryMediaContentTypes_andConfiguresHttp1StreamingClient() {
        assertTrue(DefaultWebPageFetcher.isBinaryMediaContentType("video/mp4", "https://cdn.test/file"))
        assertTrue(DefaultWebPageFetcher.isBinaryMediaContentType("application/octet-stream", "https://cdn.test/download"))
        assertTrue(DefaultWebPageFetcher.isBinaryMediaContentType("text/plain", "https://cdn.test/movie.mkv?token=1"))
        assertFalse(DefaultWebPageFetcher.isBinaryMediaContentType("text/html; charset=utf-8", "https://cdn.test/embed/123"))
        assertFalse(DefaultWebPageFetcher.isBinaryMediaContentType("application/vnd.apple.mpegurl", "https://cdn.test/master.m3u8"))

        val h1Client = DefaultWebPageFetcher.createStreamingOkHttpClient(useHttp1Only = true)
        assertEquals(listOf(okhttp3.Protocol.HTTP_1_1), h1Client.protocols)

        val h2Client = DefaultWebPageFetcher.createStreamingOkHttpClient(useHttp1Only = false)
        assertTrue(h2Client.protocols.contains(okhttp3.Protocol.HTTP_2))
        assertTrue(h2Client.protocols.contains(okhttp3.Protocol.HTTP_1_1))
    }

    @Test
    fun videoStreamExtractor_emitsDirectStreamWhenEmbedRedirectsToBinaryVideo() = runBlocking {
        val pageUrl = "https://cineweb.test/pelicula/inception"
        val embedBridgeUrl = "https://bridge.test/go?id=42"
        val finalVideoUrl = "https://cdn.video.test/stream/inception_1080p.mp4"
        val detailHtml = """
            <html><body>
              <h1>Inception</h1>
              <iframe src="$embedBridgeUrl"></iframe>
            </body></html>
        """.trimIndent()

        val redirectFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return if (url == pageUrl) detailHtml else ""
            }

            override suspend fun fetchResponseInfo(
                url: String,
                headers: Map<String, String>
            ): FetchedHttpResponse? {
                if (url == embedBridgeUrl) {
                    return FetchedHttpResponse(
                        code = 200,
                        body = "",
                        headers = mapOf("Content-Type" to listOf("video/mp4")),
                        finalUrl = finalVideoUrl
                    )
                }
                return null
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

        val streamExtractor = VideoStreamExtractor(redirectFetcher)
        val doc = org.jsoup.Jsoup.parse(detailHtml, pageUrl)
        val detail = streamExtractor.extractStreams(doc, detailHtml, pageUrl, useDesktopMode = true)

        assertTrue(detail.any { it.isDirectMedia && it.url == finalVideoUrl })
    }

    @Test
    fun videoStreamExtractor_ignoresSidebarRelatedYouTubeTrailersShortLdJsonAndNextDataRelated() = runBlocking {
        val pageUrl = "https://cineweb.test/pelicula/interstellar-2014"
        val html = """
            <html>
              <head>
                <script type="application/ld+json">
                  {
                    "@context": "https://schema.org",
                    "@type": "Movie",
                    "name": "Interstellar",
                    "trailer": {
                      "@type": "VideoObject",
                      "name": "Official Trailer",
                      "duration": "PT2M15S",
                      "contentUrl": "https://cdn.example.com/videos/interstellar-official.mp4",
                      "embedUrl": "https://www.youtube.com/embed/zSWdZVtXT7E"
                    },
                    "relatedLink": {
                      "@type": "VideoObject",
                      "duration": "PT1H45M",
                      "contentUrl": "https://cdn.example.com/movies/unrelated-gravity.mp4"
                    }
                  }
                </script>
                <script id="__NEXT_DATA__" type="application/json">
                  {
                    "props": {
                      "pageProps": {
                        "videoUrl": "https://cdn.real.test/hls/interstellar_main.m3u8",
                        "relatedMovies": [
                          {
                            "title": "Gravity",
                            "videoUrl": "https://cdn.example.com/movies/gravity_related.m3u8",
                            "embedUrl": "https://embed.other.test/gravity"
                          }
                        ]
                      }
                    }
                  }
                </script>
              </head>
              <body>
                <main>
                  <h1>Interstellar</h1>
                  <iframe src="https://www.youtube.com/embed/trailerXYZ"></iframe>
                  <script>
                    var trailerUrl = "https://cdn.example.com/clip/promo_clip.mp4";
                    var mainStream = "https://cdn.real.test/mp4/interstellar_720p.mp4";
                  </script>
                </main>
                <aside class="sidebar">
                  <h3>Últimos agregados</h3>
                  <iframe src="https://embed.sidebar.test/e/other_movie"></iframe>
                  <video src="https://cdn.sidebar.test/other_movie.mp4"></video>
                </aside>
                <section class="related-movies">
                  <iframe src="https://embed.related.test/e/inception"></iframe>
                </section>
                <footer>
                  <video src="https://cdn.footer.test/banner.mp4"></video>
                </footer>
              </body>
            </html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(FakeWebPageFetcher(emptyMap()))
        val doc = org.jsoup.Jsoup.parse(html, pageUrl)
        val streams = extractor.extractStreams(doc, html, pageUrl, useDesktopMode = true)
        val urls = streams.map { it.url }

        assertTrue(urls.contains("https://cdn.real.test/hls/interstellar_main.m3u8"))
        assertTrue(urls.contains("https://cdn.real.test/mp4/interstellar_720p.mp4"))
        assertFalse(urls.any { it.contains("youtube.com") })
        assertFalse(urls.any { it.contains("interstellar-official") })
        assertFalse(urls.any { it.contains("gravity") })
        assertFalse(urls.any { it.contains("promo_clip") })
        assertFalse(urls.any { it.contains("sidebar") })
        assertFalse(urls.any { it.contains("related") || it.contains("inception") })
        assertFalse(urls.any { it.contains("footer") })
    }

    @Test
    fun webCatalogExtractor_ignoresForeignSidebarEpisodesAnd404HomepageRedirects() = runBlocking {
        val seriesHtml = """
            <html><body>
              <h1>Solo Leveling</h1>
              <div class="episodes">
                <a href="https://animeweb.test/ver/solo-leveling-1x1">Episodio 1</a>
                <a href="https://animeweb.test/ver/solo-leveling-1x2">Episodio 2</a>
              </div>
              <aside class="sidebar">
                <h3>Últimos episodios</h3>
                <a href="https://animeweb.test/ver/one-piece-1x1100">One Piece Episodio 1100</a>
              </aside>
              <script id="__NEXT_DATA__" type="application/json">
                {
                  "props": {
                    "episodes": [{"season": 1, "episode": 3, "url": "https://animeweb.test/ver/solo-leveling-1x3"}],
                    "relatedSeries": [
                      {"season": 1, "episode": 1, "url": "https://animeweb.test/ver/naruto-shippuden-1x1"}
                    ]
                  }
                }
              </script>
            </body></html>
        """.trimIndent()

        val notFoundHtml = """
            <html>
              <head><title>404 Página no encontrada</title></head>
              <body><h1>Error 404 - No encontrado</h1><video src="https://cdn.test/promo.mp4"></video></body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://animeweb.test/anime/solo-leveling" to seriesHtml,
                    "https://animeweb.test/pelicula/no-existe" to notFoundHtml
                )
            )
        )

        val seriesStub = com.streamnext.app.data.model.CatalogMediaItem(
            id = "sl1",
            title = "Solo Leveling",
            posterUrl = "",
            detailUrl = "https://animeweb.test/anime/solo-leveling",
            sourceId = "anime1",
            sourceName = "AnimeWeb",
            category = "Anime",
            mediaType = MediaType.SERIES
        )
        val detail = extractor.extractMediaDetail(seriesStub).getOrThrow()
        assertEquals(3, detail.episodes.size)
        assertTrue(detail.episodes.all { it.detailUrl.contains("solo-leveling") })
        assertFalse(detail.episodes.any { it.detailUrl.contains("one-piece") || it.detailUrl.contains("naruto") })

        val missingStub = com.streamnext.app.data.model.CatalogMediaItem(
            id = "m404",
            title = "Pelicula Inexistente",
            posterUrl = "",
            detailUrl = "https://animeweb.test/pelicula/no-existe",
            sourceId = "anime1",
            sourceName = "AnimeWeb",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        val missingDetail = extractor.extractMediaDetail(missingStub).getOrThrow()
        assertTrue(missingDetail.streams.isEmpty())
        assertTrue(missingDetail.episodes.isEmpty())
    }

    @Test
    fun searchSource_shortQueriesDoNotMatchUnrelatedLongerTitlesBySubstring() = runBlocking {
        val searchHtml = """
            <html><body>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/titanic-1997">
                  <img src="https://cineweb.test/posters/titanic.jpg" />
                  <h2>Titanic (1997)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/superman-2025">
                  <img src="https://cineweb.test/posters/superman.jpg" />
                  <h2>Superman (2025)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/it-2017">
                  <img src="https://cineweb.test/posters/it.jpg" />
                  <h2>It (Eso) 2017</h2>
                </a>
              </article>
            </body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/?s=It" to searchHtml,
                    "https://cineweb.test/?s=it" to searchHtml
                )
            )
        )
        val source = ExtractionSourceDescriptor(
            id = "src1",
            name = "CineWeb",
            url = "https://cineweb.test/",
            category = "Películas",
            accentHex = "#E50914"
        )
        val results = extractor.searchSource(source, "It", page = 1).getOrThrow()
        assertEquals(1, results.size)
        assertTrue(results.first().title.startsWith("It"))
    }

    @Test
    fun videoStreamExtractor_doesNotCancelServerUnwrapWhenInlineRegexHitsAndRejectsTemplates() = runBlocking {
        val pageUrl = "https://cineweb.test/pelicula/dune-2021"
        val serverEmbedUrl = "https://voe.sx/e/dune999"
        val unwrappedStreamUrl = "https://cdn.voe.test/hls/dune_1080p.m3u8"
        val html = """
            <html><body>
              <script>
                var tpl = "https://cdn.template.test/${'$'}{videoId}/master.m3u8";
                var a = "https://cdn.inline.test/stream/part1.mp4";
                var b = "https://cdn.inline.test/stream/part2.mp4";
              </script>
              <div class="player">
                <iframe src="$serverEmbedUrl"></iframe>
              </div>
            </body></html>
        """.trimIndent()

        val slowServerFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                if (url == serverEmbedUrl) {
                    kotlinx.coroutines.delay(150)
                    return """<html><script>var hls = "$unwrappedStreamUrl";</script></html>"""
                }
                return ""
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

        val extractor = VideoStreamExtractor(slowServerFetcher)
        val doc = org.jsoup.Jsoup.parse(html, pageUrl)
        val streams = extractor.extractStreams(doc, html, pageUrl, useDesktopMode = true)
        val urls = streams.map { it.url }

        assertTrue("Expected unwrapped server stream to be extracted", urls.contains(unwrappedStreamUrl))
        assertFalse("Expected JS template URL to be rejected", urls.any { it.contains("\${") })
    }

    @Test
    fun videoStreamExtractor_extractsStreamtapeBotlinkUqloadSourcesWithAuthHeaders_andSanitizesObjectStorage() = runBlocking {
        val pageUrl = "https://cineweb.test/pelicula/dune-part-two"
        val streamtapeEmbed = "https://streamtape.com/e/abcd1234"
        val resolvedStreamtape = "https://tapecontent.net/get_video?id=abcd&expires=9999&ip=1.2.3.4&token=xyz&stream=1"
        val uqloadEmbed = "https://uqload.cx/embed-uq123.html"
        val uqloadMp4 = "https://m34.uqload.cx/3q4x/v.mp4"

        val detailHtml = """
            <html><body>
              <h1>Dune Part Two</h1>
              <div class="player">
                <iframe src="$streamtapeEmbed"></iframe>
                <iframe src="$uqloadEmbed"></iframe>
              </div>
            </body></html>
        """.trimIndent()

        val streamtapeHtml = """
            <html><body><script>
              document.getElementById('botlink').innerHTML = '//streamtape.com/get_' + ('xxxvideo?id=abcd&expires=9999&ip=1.2.3.4&token=xyz&stream=1').substring(3);
            </script></body></html>
        """.trimIndent()

        val uqloadHtml = """
            <html><body><script>
              var player = new Clappr.Player({sources: ["$uqloadMp4"], width: '100%'});
            </script></body></html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(
            object : WebPageFetcher {
                override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
                override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                    return when (url) {
                        streamtapeEmbed -> FetchedHttpResponse(200, streamtapeHtml, emptyMap(), streamtapeEmbed)
                        uqloadEmbed -> FetchedHttpResponse(200, uqloadHtml, emptyMap(), uqloadEmbed)
                        else -> null
                    }
                }
                override suspend fun resolveRedirectUrl(url: String, referer: String?): String? {
                    return if (url.contains("get_video")) resolvedStreamtape else null
                }
                override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
                override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            }
        )

        val doc = org.jsoup.Jsoup.parse(detailHtml, pageUrl)
        val streams = extractor.extractStreams(doc, detailHtml, pageUrl, useDesktopMode = true)

        val stStream = streams.firstOrNull { it.url == resolvedStreamtape }
        assertTrue("Streamtape botlink stream should be extracted", stStream != null && stStream.isDirectMedia)
        assertEquals(streamtapeEmbed, stStream?.refererUrl)
        assertEquals("https://streamtape.com", stStream?.originUrl)
        assertEquals(DefaultWebPageFetcher.DESKTOP_UA, stStream?.userAgent)

        val uqStream = streams.firstOrNull { it.url == uqloadMp4 }
        assertTrue("Uqload sources array stream should be extracted", uqStream != null && uqStream.isDirectMedia)
        assertEquals("https://uqload.cx", uqStream?.refererUrl)
        assertEquals("https://uqload.cx", uqStream?.originUrl)
        assertEquals(DefaultWebPageFetcher.DESKTOP_UA, uqStream?.userAgent)
    }

    @Test
    fun searchAndNextDataCatalog_rejectTrailersAndTestVideosAndKeepFullMovies() = runBlocking {
        val searchHtml = """
            <html><body>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/inception-trailer">
                  <img src="https://cineweb.test/img/t.jpg" />
                  <h2>Inception Tráiler Oficial</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/video-de-prueba">
                  <img src="https://cineweb.test/img/p.jpg" />
                  <h2>Inception (Video de prueba)</h2>
                </a>
              </article>
              <article class="movie">
                <a href="https://cineweb.test/pelicula/inception-2010">
                  <img src="https://cineweb.test/img/ok.jpg" />
                  <h2>Inception (2010)</h2>
                </a>
              </article>
            </body></html>
        """.trimIndent()

        val nextDataSearchHtml = """
            <html><head>
              <script id="__NEXT_DATA__" type="application/json">
                {
                  "props": {
                    "pageProps": {
                      "movies": [
                        {"title": "Inception Sample Clip", "slug": "inception-sample", "type": "movie"},
                        {"title": "Inception Video de prueba", "slug": "inception-test", "type": "movie"},
                        {"title": "Inception (2010) Full HD", "slug": "inception-full-hd", "type": "movie"}
                      ]
                    }
                  }
                }
              </script>
            </head><body><div id="__next"></div></body></html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            FakeWebPageFetcher(
                mapOf(
                    "https://cineweb.test/?s=Inception" to searchHtml,
                    "https://nextjs.test/?s=Inception" to nextDataSearchHtml
                )
            )
        )
        val domSource = ExtractionSourceDescriptor(
            id = "cw",
            name = "CineWeb",
            url = "https://cineweb.test/",
            category = "Películas",
            accentHex = "#E50914"
        )
        val domResults = extractor.searchSource(domSource, "Inception", page = 1).getOrThrow()
        assertEquals(1, domResults.size)
        assertEquals("Inception (2010)", domResults.first().title)

        val nextSource = ExtractionSourceDescriptor(
            id = "nx",
            name = "NextSite",
            url = "https://nextjs.test/",
            category = "Películas",
            accentHex = "#3B82F6"
        )
        val nextResults = extractor.searchSource(nextSource, "Inception", page = 1).getOrThrow()
        assertEquals(1, nextResults.size)
        assertEquals("Inception (2010) Full HD", nextResults.first().title)
    }

    @Test
    fun videoStreamExtractor_extractsVidHideHls4TxtAndVoeBase64_ignoringThumbnailsAndSubtitles() = runBlocking {
        val pageUrl = "https://cineweb.test/pelicula/vidhide-voe-test"
        val vidHideEmbed = "https://vidhidepro.com/v/abc999"
        val voeEmbed = "https://voe.sx/e/voe777"
        val vidHideHlsTxt = "https://cdn.vidhide.test/hls2/01/00123/index-v1-a1.txt?t=xyz"
        // Base64 of "https://cdn.voe.test/engine/hls2/master.m3u8?s=ok"
        val voeHlsUrl = "https://cdn.voe.test/engine/hls2/master.m3u8?s=ok"
        val voeHlsB64 = android.util.Base64.encodeToString(
            voeHlsUrl.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )

        val detailHtml = """
            <html><body>
              <div class="player">
                <iframe src="$vidHideEmbed"></iframe>
                <iframe src="$voeEmbed"></iframe>
              </div>
            </body></html>
        """.trimIndent()

        val vidHideHtml = """
            <html><body><script>
              var cfg = {
                image: "https://cdn.vidhide.test/thumb.jpg",
                tracks: [{file: "https://cdn.vidhide.test/subs_es.vtt", kind: "captions"}],
                links: {"hls2": "/hls2/01/00123/alt.m3u8", "hls4": "$vidHideHlsTxt"}
              };
            </script></body></html>
        """.trimIndent()

        val voeHtml = """
            <html><body><script>
              var sources = {'hls': '$voeHlsB64', 'video_height': 1080};
            </script></body></html>
        """.trimIndent()

        val extractor = VideoStreamExtractor(
            FakeWebPageFetcher(
                mapOf(
                    vidHideEmbed to vidHideHtml,
                    voeEmbed to voeHtml
                )
            )
        )
        val doc = org.jsoup.Jsoup.parse(detailHtml, pageUrl)
        val streams = extractor.extractStreams(doc, detailHtml, pageUrl, useDesktopMode = true)
        val urls = streams.map { it.url }

        assertTrue("Expected VidHide hls4 .txt HLS manifest", urls.contains(vidHideHlsTxt))
        assertTrue("Expected VOE base64 HLS stream", urls.contains(voeHlsUrl))
        assertFalse("Must ignore subtitle .vtt files", urls.any { it.endsWith(".vtt") })
        assertFalse("Must ignore thumbnail .jpg files", urls.any { it.endsWith(".jpg") })
        assertEquals("application/x-mpegURL", VideoStreamExtractor.inferMimeType(vidHideHlsTxt))
    }

    @Test
    fun presetProviders_haveUniqueUrlsValidCategoriesAndNewSearchEndpoints() {
        val presets = com.streamnext.app.data.PresetSources.presetProviders
        val validCategories = com.streamnext.app.data.model.SourceCategory.entries.map { it.label }.toSet()
        assertTrue("Expected 130+ preset sites for fast coverage, got ${presets.size}", presets.size >= 130)
        assertEquals(presets.size, presets.map { it.id }.toSet().size)
        assertEquals(presets.size, presets.map { it.url.trim().trimEnd('/').lowercase() }.toSet().size)
        assertTrue(presets.all { it.url.startsWith("https://") && it.category in validCategories && it.description.isNotBlank() })

        assertEquals(
            "https://inkapelis.me/?s=avatar",
            WebCatalogExtractor.buildSiteSearchUrl("https://inkapelis.me", "avatar")
        )
        assertEquals(
            "https://aniwatchtv.to/search?keyword=naruto",
            WebCatalogExtractor.buildSiteSearchUrl("https://aniwatchtv.to", "naruto")
        )
        assertEquals(
            "https://www.documaniatv.com/search.php?keywords=cosmos",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.documaniatv.com", "cosmos")
        )
        assertEquals(
            "https://archive.org/details/documentaries?query=space",
            WebCatalogExtractor.buildSiteSearchUrl("https://archive.org/details/documentaries", "space")
        )
        assertTrue(WebCatalogExtractor.mirrorOriginsFor("https://inkapelis.me").isNotEmpty())
        assertTrue(WebCatalogExtractor.mirrorOriginsFor("https://hdfull.love").isNotEmpty())
        assertTrue(WebCatalogExtractor.mirrorOriginsFor("https://aniwatchtv.to").isNotEmpty())
    }

    @Test
    fun searchSource_knownSpecificPresetStopsEarlyWithoutProbingGenericFallbacks() = runBlocking {
        val requestedUrls = mutableListOf<String>()
        val countingFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                requestedUrls.add(url)
                return "<html><body><main><h1>Sin resultados</h1></main></body></html>"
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

        val extractor = WebCatalogExtractor(countingFetcher)
        val presetSource = ExtractionSourceDescriptor(
            id = "preset_cuevana",
            name = "Cuevana 3",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#06B6D4",
            isCustom = false
        )

        val results = extractor.searchSource(presetSource, "pelicula_inexistente_xyz", page = 1).getOrThrow()
        assertTrue(results.isEmpty())
        assertEquals(
            "Known preset should stop after its specific search endpoint returns HTTP 200 without probing generic fallbacks: $requestedUrls",
            listOf("https://cuevana.gs/search?q=pelicula_inexistente_xyz"),
            requestedUrls
        )
    }

    @Test
    fun fastSearchOptimizations_coverSpaPresetsCapMirrorsAndDetectDohNxDomain() = runBlocking {
        // 1. SPA/Official presets have direct specific search endpoints so they stop after 1 probe
        assertEquals(
            "https://www.dailymotion.com/search/matrix",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.dailymotion.com", "matrix")
        )
        assertEquals(
            "https://tubitv.com/search/dune",
            WebCatalogExtractor.buildSiteSearchUrl("https://tubitv.com", "dune")
        )
        assertEquals(
            "https://www.crunchyroll.com/search?q=naruto",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.crunchyroll.com", "naruto")
        )
        assertEquals(
            "https://www.rtve.es/play/buscador/?q=quijote",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.rtve.es/play", "quijote")
        )
        assertEquals(
            "https://www.viki.com/search?q=goblin",
            WebCatalogExtractor.buildSiteSearchUrl("https://www.viki.com", "goblin")
        )

        val spaRequestedUrls = mutableListOf<String>()
        val spaExtractor = WebCatalogExtractor(
            object : WebPageFetcher {
                override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                    spaRequestedUrls.add(url)
                    return "<html><body><div>Empty</div></body></html>"
                }

                override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
                override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            }
        )
        val crunchySource = ExtractionSourceDescriptor(
            id = "preset_crunchyroll_preset",
            name = "Crunchyroll",
            url = "https://www.crunchyroll.com",
            category = "Anime",
            accentHex = "#F59E0B",
            isCustom = false
        )
        spaExtractor.searchSource(crunchySource, "inexistente_999", page = 1).getOrThrow()
        assertEquals(listOf("https://www.crunchyroll.com/search?q=inexistente_999"), spaRequestedUrls)

        // 2. Preset sources cap mirror failover to primary + at most 1 best healthy mirror
        val mirrorRequestedHosts = mutableListOf<String>()
        val failingMirrorExtractor = WebCatalogExtractor(
            object : WebPageFetcher {
                override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                    mirrorRequestedHosts.add(java.net.URI(url).host.orEmpty())
                    throw java.io.IOException("Host unreachable")
                }

                override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
                override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            }
        )
        val presetCuevana = ExtractionSourceDescriptor(
            id = "preset_cuevana",
            name = "Cuevana 3",
            url = "https://cuevana.gs",
            category = "Películas",
            accentHex = "#06B6D4",
            isCustom = false
        )
        failingMirrorExtractor.searchSource(presetCuevana, "matrix", page = 1)
        assertEquals(
            "Preset search should probe primary + max 1 top mirror instead of cascading through all mirrors: $mirrorRequestedHosts",
            2,
            mirrorRequestedHosts.distinct().size
        )

        // 3. ResilientDns distinguishes explicit NXDOMAIN (Status=3) from valid Answer records
        val nxDomainResult = ResilientDns.parseDohResponse("""{"Status":3,"TC":false,"RD":true,"RA":true}""")
        assertTrue(nxDomainResult.isNxDomain)
        assertTrue(nxDomainResult.addresses.isEmpty())

        val validDohResult = ResilientDns.parseDohResponse(
            """{"Status":0,"Answer":[{"name":"example.com","type":1,"data":"93.184.216.34"}]}"""
        )
        assertFalse(validDohResult.isNxDomain)
        assertEquals(listOf("93.184.216.34"), validDohResult.addresses.map { it.hostAddress })
    }

    @Test
    fun `strict title match supports connector equivalence, candidateYear precision, and short 3-char title guard`() {
        // Connector equivalence (& / and / y)
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Deadpool & Wolverine", "Deadpool y Wolverine"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Deadpool & Wolverine", "Deadpool and Wolverine"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Fast & Furious X", "Fast and Furious X"))

        // candidateYear precision filtering
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Dune", "Dune 2021", candidateYear = "2021"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Dune", "Dune 2021", candidateYear = "1984"))

        // Short 3-char title false-positive guard
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Her (2013)", "Her"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Her Alibi", "Her"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Saw (2004)", "Saw"))
        assertTrue(WebCatalogExtractor.isStrictTitleMatchForSearch("Saw 2", "Saw"))
        assertFalse(WebCatalogExtractor.isStrictTitleMatchForSearch("Saw Grass", "Saw"))
    }

    @Test
    fun `scoreSearchItemRelevance ranks exact title, matching year, and direct playable streams highest`() {
        val exactPlayable = CatalogMediaItem(
            id = "1",
            title = "Dune",
            posterUrl = "https://img.example/dune2021.jpg",
            detailUrl = "https://cinecalidad.example/dune-2021",
            directStreamUrl = "https://cdn.example/dune.m3u8",
            sourceId = "preset_cinecalidad",
            sourceName = "CineCalidad",
            category = "Películas",
            mediaType = MediaType.MOVIE,
            year = "2021"
        )
        val exactOldYear = exactPlayable.copy(
            id = "2",
            detailUrl = "https://cine.example/dune-1984",
            directStreamUrl = "",
            sourceId = "preset_other",
            sourceName = "Otro",
            year = "1984"
        )
        val sequelItem = exactPlayable.copy(
            id = "3",
            title = "Dune: Part Two",
            detailUrl = "https://cine.example/dune-2",
            directStreamUrl = "",
            year = "2024"
        )

        val ranked = listOf(sequelItem, exactOldYear, exactPlayable)
            .sortedByDescending { WebCatalogExtractor.scoreSearchItemRelevance(it, "Dune 2021") }

        assertEquals("1", ranked.first().id)
        assertEquals("3", ranked.last().id)
    }

    @Test
    fun `website search uses full fetchHttp and SPA WebView fallback instead of fetchHttpFast shortcuts`() = kotlinx.coroutines.test.runTest {
        var fastFetchCalls = 0
        var fullFetchCalls = 0
        var webViewCalls = 0

        val spaShellHtml = """
            <html>
              <head><title>Portal</title></head>
              <body>
                <div id="root"></div>
                <script src="/assets/bundle.js"></script>
              </body>
            </html>
        """.trimIndent()

        val renderedSpaHtml = """
            <html>
              <body>
                <div class="results">
                  <article class="card">
                    <a href="https://customportal.example/pelicula/inception-2010" title="Inception (2010)">
                      <img src="https://customportal.example/posters/inception.jpg" alt="Inception (2010)" />
                      <h3>Inception (2010)</h3>
                    </a>
                  </article>
                </div>
              </body>
            </html>
        """.trimIndent()

        val extractor = WebCatalogExtractor(
            object : WebPageFetcher {
                override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                    fullFetchCalls++
                    return spaShellHtml
                }

                override suspend fun fetchHttpFast(
                    url: String,
                    useDesktopMode: Boolean,
                    referer: String?,
                    allowWebViewFallback: Boolean
                ): String {
                    fastFetchCalls++
                    error("fetchHttpFast should not be called during full-quality website search")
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
                ): String? {
                    webViewCalls++
                    return renderedSpaHtml
                }
            }
        )

        val customSource = ExtractionSourceDescriptor(
            id = "custom_spa_portal",
            name = "Custom SPA Portal",
            url = "https://customportal.example",
            category = "Películas",
            accentHex = "#9D34FF",
            isCustom = true
        )

        val results = extractor.searchSource(customSource, "Inception", page = 1).getOrThrow()

        assertEquals("fetchHttpFast must not be used for search", 0, fastFetchCalls)
        assertTrue("Full fetchHttp should be invoked", fullFetchCalls > 0)
        assertTrue("SPA shell should trigger renderDomWithWebView fallback", webViewCalls > 0)
        assertEquals(1, results.size)
        assertEquals("Inception (2010)", results.first().title)
    }
}
