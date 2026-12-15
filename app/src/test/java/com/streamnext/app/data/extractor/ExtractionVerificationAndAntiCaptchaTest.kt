package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ExtractionVerificationAndAntiCaptchaTest {

    @Test
    fun detectInteractiveChallenge_ignoresPassiveRecaptchaV3AndFormWidgetsOnHttp200() {
        val passiveV3DetailHtml = """
            <html>
              <head>
                <title>Ver Pelicula Online</title>
                <script src="https://www.google.com/recaptcha/api.js?render=6LdAbc123"></script>
              </head>
              <body>
                <main>
                  <h1>Dune: Part Two</h1>
                  <div class="player"><iframe src="https://vidhidepro.com/v/dune2"></iframe></div>
                  <script>grecaptcha.execute('6LdAbc123', {action: 'homepage'});</script>
                </main>
              </body>
            </html>
        """.trimIndent()
        val (v3Challenge, v3IsRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(200, passiveV3DetailHtml)
        assertFalse("Passive reCAPTCHA v3 on HTTP 200 must not block", v3Challenge)
        assertFalse(v3IsRecap)

        val commentFormRecaptchaHtml = """
            <html>
              <head><title>SeriesHD - The Last of Us</title><meta property="og:title" content="The Last of Us" /></head>
              <body>
                <article class="post">
                  <h1>The Last of Us</h1>
                  <div id="seasons">
                    <a href="/episodio/1x1">1x1</a>
                    <a href="/episodio/1x2">1x2</a>
                  </div>
                  <form id="report-broken">
                    <div class="g-recaptcha" data-sitekey="footer_comment_key"></div>
                    <script src="https://www.google.com/recaptcha/api.js"></script>
                  </form>
                </article>
              </body>
            </html>
        """.trimIndent()
        val (formChallenge, formIsRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(200, commentFormRecaptchaHtml)
        assertFalse("Secondary comment/report reCAPTCHA on valid detail page must not block", formChallenge)
        assertFalse(formIsRecap)

        val realCaptchaWall = """
            <html>
              <head><title>Security Check - Captcha</title></head>
              <body>
                <p>Verify you are human and solve the captcha to continue.</p>
                <div class="g-recaptcha" data-sitekey="wall_key"></div>
                <script src="https://www.google.com/recaptcha/api.js"></script>
              </body>
            </html>
        """.trimIndent()
        val (wallChallenge, wallIsRecap) = DefaultWebPageFetcher.detectInteractiveChallenge(200, realCaptchaWall)
        assertTrue("Genuine interstitial captcha wall must still be detected", wallChallenge)
        assertTrue(wallIsRecap)
    }

    @Test
    fun extractStreams_verifiesLiveUrlsAndHidesDeadOrDeletedOptions() = runBlocking {
        HostHealthTracker.clear()
        val pageUrl = "https://portal.test/pelicula/matrix"
        val aliveHls = "https://cdn-alive.test/master.m3u8"
        val deadMp4 = "https://cdn-dead.test/missing_1080p.mp4"
        val deletedEmbed = "https://embed-deleted.test/e/xyz999"

        val pageHtml = """
            <html><body>
              <h1>Matrix</h1>
              <script>
                var s1 = "$aliveHls";
                var s2 = "$deadMp4";
              </script>
              <iframe src="$deletedEmbed"></iframe>
            </body></html>
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun fetchResponseInfo(url: String, headers: Map<String, String>): FetchedHttpResponse? {
                return if (url == deletedEmbed) {
                    FetchedHttpResponse(
                        code = 404,
                        body = "<html><body><h1>File was deleted</h1></body></html>",
                        headers = emptyMap(),
                        finalUrl = deletedEmbed
                    )
                } else null
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(
                url: String,
                headers: Map<String, String>,
                expectDirectMedia: Boolean
            ): StreamProbeResult {
                return when (url) {
                    aliveHls -> StreamProbeResult(reachable = true, statusCode = 200, contentType = "application/vnd.apple.mpegurl", latencyMs = 95L)
                    deadMp4 -> StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                    else -> StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                }
            }
        }

        val extractor = VideoStreamExtractor(fakeFetcher)
        val streams = extractor.extractStreams(Jsoup.parse(pageHtml, pageUrl), pageHtml, pageUrl, useDesktopMode = true)

        assertEquals(1, streams.size)
        assertEquals(aliveHls, streams.first().url)
        assertTrue(streams.first().isVerified)
        assertFalse(streams.any { it.url == deadMp4 })
        assertFalse(streams.any { it.url == deletedEmbed })
        HostHealthTracker.clear()
    }

    @Test
    fun extractMediaDetail_mergesWebViewSeasonSnapshotsAndCapturedNetworkPayloads() = runBlocking {
        val seriesUrl = "https://series-spa.test/serie/arcane"
        val staticShellHtml = """
            <html>
              <head><title>Arcane</title></head>
              <body>
                <h1>Arcane</h1>
                <select id="select-season">
                  <option value="1">Temporada 1</option>
                  <option value="2">Temporada 2</option>
                </select>
                <div id="episodes-root">Cargando capítulos...</div>
              </body>
            </html>
        """.trimIndent()

        val season1Snapshot = """
            <div class="episodios">
              <a href="https://series-spa.test/ver/arcane-1x1">1x1 Welcome to the Playground</a>
              <a href="https://series-spa.test/ver/arcane-1x2">1x2 Some Mysteries Are Better Left Unsolved</a>
            </div>
        """.trimIndent()

        val season2CapturedJson = """
            {
              "season": 2,
              "episodes": [
                {"episodeNumber": 1, "title": "Heavy Is the Crown", "url": "https://series-spa.test/ver/arcane-2x1"},
                {"episodeNumber": 2, "title": "Watch It All Burn", "url": "https://series-spa.test/ver/arcane-2x2"}
              ]
            }
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return if (url == seriesUrl) staticShellHtml else ""
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = staticShellHtml
            override suspend fun renderDynamicDetailWithWebView(
                url: String,
                useDesktopMode: Boolean,
                referer: String?
            ): WebViewDynamicSnapshot {
                return WebViewDynamicSnapshot(
                    html = staticShellHtml,
                    seasonDomSnapshots = listOf(season1Snapshot),
                    capturedPayloads = listOf(season2CapturedJson)
                )
            }
        }

        val extractor = WebCatalogExtractor(fakeFetcher)
        val item = CatalogMediaItem(
            id = "arcane_1",
            title = "Arcane",
            posterUrl = "",
            detailUrl = seriesUrl,
            sourceId = "spa_src",
            sourceName = "SeriesSPA",
            category = "Series",
            mediaType = MediaType.SERIES
        )

        val detail = extractor.extractMediaDetail(item).getOrThrow()
        assertEquals(4, detail.episodes.size)
        assertEquals(listOf(1, 1, 2, 2), detail.episodes.map { it.seasonNumber })
        assertEquals(listOf(1, 2, 1, 2), detail.episodes.map { it.episodeNumber })
    }

    @Test
    fun findAlternateMediaDetail_bypassesPrimaryRecaptchaBlockViaActiveSource() = runBlocking {
        HostHealthTracker.clear()
        val blockedItem = CatalogMediaItem(
            id = "m_blocked",
            title = "Oppenheimer",
            posterUrl = "",
            detailUrl = "https://locked-site.test/pelicula/oppenheimer",
            sourceId = "src_locked",
            sourceName = "LockedSite",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        val altSearchHtml = """
            <html><body>
              <div class="search-results">
                <article class="movie-card">
                  <a href="https://healthy-alt.test/pelicula/oppenheimer-2023">
                    <img src="https://healthy-alt.test/poster.jpg" />
                    <h2>Oppenheimer</h2>
                  </a>
                </article>
              </div>
            </body></html>
        """.trimIndent()

        val altDetailHtml = """
            <html><body>
              <h1>Oppenheimer</h1>
              <script>var hls = "https://cdn-healthy.test/oppenheimer/master.m3u8";</script>
            </body></html>
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                return when {
                    url.startsWith("https://locked-site.test") -> {
                        throw SiteChallengeException(403, "locked-site.test", url, isRecaptcha = true, message = "Captcha")
                    }
                    url == "https://healthy-alt.test/?s=Oppenheimer" -> altSearchHtml
                    url == "https://healthy-alt.test/pelicula/oppenheimer-2023" -> altDetailHtml
                    else -> ""
                }
            }

            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(url: String, headers: Map<String, String>, expectDirectMedia: Boolean): StreamProbeResult {
                return if (url == "https://cdn-healthy.test/oppenheimer/master.m3u8") {
                    StreamProbeResult(reachable = true, statusCode = 200)
                } else {
                    StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                }
            }
        }

        val extractor = WebCatalogExtractor(fakeFetcher)
        val sources = listOf(
            ExtractionSourceDescriptor("src_locked", "LockedSite", "https://locked-site.test", "Películas", "#E50914"),
            ExtractionSourceDescriptor("src_alt", "HealthyAlt", "https://healthy-alt.test", "Películas", "#10B981")
        )

        val recovered = extractor.findAlternateMediaDetail(blockedItem, sources)
        assertNotNull("Alternate detail must recover automatically when primary source has reCAPTCHA", recovered)
        assertEquals("HealthyAlt", recovered?.item?.sourceName)
        assertTrue(recovered?.streams?.any { it.url == "https://cdn-healthy.test/oppenheimer/master.m3u8" && it.isVerified } == true)
        HostHealthTracker.clear()
    }

    @Test
    fun strictCrossSourceMatching_rejectsWrongSequelsSpinoffsYearsTypesAndWrongSeasons() = runBlocking {
        HostHealthTracker.clear()
        val extractor = WebCatalogExtractor(
            object : WebPageFetcher {
                override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String {
                    return when (url) {
                        "https://mirror.test/?s=Dune" -> """
                            <html><body>
                              <article class="card">
                                <a href="https://mirror.test/pelicula/dune-part-two"><h2>Dune: Part Two (2024)</h2></a>
                              </article>
                              <article class="card">
                                <a href="https://mirror.test/pelicula/dune-1984"><h2>Dune (1984)</h2></a>
                              </article>
                            </body></html>
                        """.trimIndent()
                        "https://mirror.test/?s=Severance" -> """
                            <html><body>
                              <article class="card">
                                <a href="https://mirror.test/serie/severance"><h2>Severance</h2></a>
                              </article>
                            </body></html>
                        """.trimIndent()
                        "https://mirror.test/serie/severance" -> """
                            <html><body>
                              <h1>Severance</h1>
                              <div class="episodes">
                                <a href="https://mirror.test/ver/severance-1x1">1x1 Good News</a>
                                <a href="https://mirror.test/ver/severance-1x2">1x2 Half Loop</a>
                              </div>
                            </body></html>
                        """.trimIndent()
                        else -> ""
                    }
                }
                override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
                override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            }
        )

        // Strict title / sequel / spinoff / year checks
        assertFalse(extractor.isStrictTitleEquivalent("Dune", "2021", "Dune: Part Two", "2024"))
        assertFalse(extractor.isStrictTitleEquivalent("Dune", "", "Dune 2", ""))
        assertFalse(extractor.isStrictTitleEquivalent("El juego del calamar", "", "El juego del calamar: El desafío", ""))
        assertFalse(extractor.isStrictTitleEquivalent("Avatar", "", "Avatar: El camino del agua", ""))
        assertFalse(extractor.isStrictTitleEquivalent("Up", "", "Wake Up Dead Man", ""))
        assertFalse(extractor.isStrictTitleEquivalent("Dune", "1984", "Dune", "2021"))
        assertTrue(extractor.isStrictTitleEquivalent("Dune", "2021", "Dune (2021) HD Latino", ""))
        assertTrue(extractor.isStrictTitleEquivalent("John Wick 4", "", "John Wick: Chapter 4", ""))
        assertTrue(extractor.isStrictTitleEquivalent("Dune", "2021", "Dune / Duna", "2021"))

        // Strict MediaType checks
        val seriesCand = CatalogMediaItem(
            id = "s1",
            title = "Avatar",
            posterUrl = "",
            detailUrl = "https://mirror.test/serie/avatar",
            sourceId = "m1",
            sourceName = "Mirror",
            category = "Series",
            mediaType = MediaType.SERIES
        )
        assertFalse(extractor.isStrictCrossSourceMatch("Avatar", "2009", MediaType.MOVIE, seriesCand))

        val movieCand = CatalogMediaItem(
            id = "m1",
            title = "The Last of Us",
            posterUrl = "",
            detailUrl = "https://mirror.test/pelicula/the-last-of-us",
            sourceId = "m1",
            sourceName = "Mirror",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        assertFalse(extractor.isStrictCrossSourceMatch("The Last of Us", "2023", MediaType.SERIES, movieCand))

        val mirrorSources = listOf(
            ExtractionSourceDescriptor("m1", "Mirror", "https://mirror.test", "Películas y Series", "#2563EB")
        )

        // Must NOT play "Dune: Part Two" or "Dune (1984)" when user asked for "Dune (2021)"
        val duneStreams = extractor.findCrossSourceStreams(
            title = "Dune",
            mediaType = MediaType.MOVIE,
            excludeSourceName = "Origin",
            activeSources = mirrorSources,
            expectedYear = "2021"
        )
        assertTrue("Must never fall back to a sequel or wrong-year remake", duneStreams.isEmpty())

        // Must NOT play Season 1 Ep 2 when user asked for Season 3 Ep 2
        val wrongSeasonStreams = extractor.findCrossSourceStreams(
            title = "Severance",
            mediaType = MediaType.SERIES,
            excludeSourceName = "Origin",
            activeSources = mirrorSources,
            seasonNumber = 3,
            episodeNumber = 2
        )
        assertTrue("Must never fall back from S3E2 to S1E2", wrongSeasonStreams.isEmpty())
        HostHealthTracker.clear()
    }

    @Test
    fun hostHealthAndStreamVerification_neverBlacklistsHostOn404AndKeepsRecoverableStreams() = runBlocking {
        HostHealthTracker.clear()

        // Multiple 404s for individual deleted files must NEVER put the entire video host in cooldown
        HostHealthTracker.recordFailure("https://vidhide.test/v/deleted1", httpCode = 404)
        HostHealthTracker.recordFailure("https://vidhide.test/v/deleted2", httpCode = 404)
        HostHealthTracker.recordFailure("https://vidhide.test/v/deleted3", httpCode = 410)
        assertFalse(HostHealthTracker.isInCooldown("https://vidhide.test/v/working"))

        // Single transient 403 must not immediately blacklist the host
        HostHealthTracker.recordFailure("https://streamcdn.test/v/file1", httpCode = 403)
        assertFalse(HostHealthTracker.isInCooldown("https://streamcdn.test/v/file2"))

        // Verification must hide confirmed 404s and VAST ads, but KEEP slow/403-recoverable streams
        val pageUrl = "https://portal.test/pelicula/inception"
        val slowValidHls = "https://slow-cdn.test/inception/master.m3u8"
        val deadMp4 = "https://dead-cdn.test/inception_gone.mp4"
        val vastAdMp4 = "https://cdn.exosrv.com/vast/preroll_ad.mp4"
        val html = """
            <html><body>
              <script>
                var a = "$slowValidHls";
                var b = "$deadMp4";
                var c = "$vastAdMp4";
              </script>
            </body></html>
        """.trimIndent()

        val fakeFetcher = object : WebPageFetcher {
            override suspend fun fetchHttp(url: String, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun postForm(url: String, formParams: Map<String, String>, useDesktopMode: Boolean, referer: String?): String = ""
            override suspend fun renderDomWithWebView(url: String, useDesktopMode: Boolean, referer: String?): String? = null
            override suspend fun probeStreamUrl(url: String, headers: Map<String, String>, expectDirectMedia: Boolean): StreamProbeResult {
                return when (url) {
                    slowValidHls -> StreamProbeResult(reachable = false, statusCode = 0, isHardDead = false)
                    deadMp4 -> StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                    else -> StreamProbeResult(reachable = false, statusCode = 404, isHardDead = true)
                }
            }
        }

        val extractor = VideoStreamExtractor(fakeFetcher)
        val streams = extractor.extractStreams(Jsoup.parse(html, pageUrl), html, pageUrl, useDesktopMode = true)
        assertTrue("Slow/timed-out direct stream must be preserved instead of emptying list", streams.any { it.url == slowValidHls })
        assertFalse("Confirmed 404 stream must be hidden", streams.any { it.url == deadMp4 })
        assertFalse("VAST/ad video URL must be rejected", streams.any { it.url == vastAdMp4 })
        HostHealthTracker.clear()
    }

    @Test
    fun localStreamProxy_sniffsDisguisedHlsManifestAndRecoversFromOrigin403() {
        val server = java.net.ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val manifestBody = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6.0,\nseg0.ts\n#EXT-X-ENDLIST\n"

        val serverThread = Thread {
            repeat(4) {
                val client = runCatching { server.accept() }.getOrNull() ?: return@Thread
                try {
                    val reader = java.io.BufferedReader(java.io.InputStreamReader(client.getInputStream()))
                    val reqLine = reader.readLine()
                    if (reqLine != null) {
                        var hasOrigin = false
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.lowercase().startsWith("origin:")) hasOrigin = true
                        }
                        val out = client.getOutputStream()
                        if (reqLine.contains("/v/opaque_playlist") && hasOrigin) {
                            val resp = "HTTP/1.1 403 Forbidden\r\nContent-Length: 9\r\nConnection: close\r\n\r\nForbidden"
                            out.write(resp.toByteArray())
                        } else if (reqLine.contains("/v/opaque_playlist")) {
                            val bytes = manifestBody.toByteArray(Charsets.UTF_8)
                            val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            out.write(resp.toByteArray())
                            out.write(bytes)
                        } else {
                            val resp = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(resp.toByteArray())
                        }
                        out.flush()
                    }
                } finally {
                    runCatching { client.close() }
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            val proxyUri = LocalStreamProxyServer.shared.registerStream(
                upstreamUrl = "http://127.0.0.1:$port/v/opaque_playlist",
                headers = mapOf(
                    "Origin" to "https://embed.blocked.test",
                    "Referer" to "https://embed.blocked.test/"
                ),
                useHttp1Only = false
            )
            val conn = java.net.URL(proxyUri).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            assertEquals("Proxy must transparently retry without Origin on 403", 200, conn.responseCode)
            val contentType = conn.contentType.orEmpty().lowercase()
            assertTrue("Proxy must sniff #EXTM3U and serve HLS MIME type (got $contentType)", contentType.contains("mpegurl"))
            val body = conn.inputStream.bufferedReader().readText()
            assertTrue("Proxy must rewrite disguised HLS playlist segments through /sub/", body.contains("/sub/"))
            conn.disconnect()
        } finally {
            runCatching { server.close() }
        }
    }
}

