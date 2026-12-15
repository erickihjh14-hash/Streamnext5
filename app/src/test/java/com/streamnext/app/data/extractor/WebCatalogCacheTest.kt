package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebCatalogCacheTest {

    private class CountingFakeFetcher : WebPageFetcher {
        var detailFetchCount = 0
        var searchFetchCount = 0
        var clearCacheCount = 0

        override suspend fun fetchHttp(
            url: String,
            useDesktopMode: Boolean,
            referer: String?
        ): String {
            return when {
                url.contains("/pelicula/demo") -> {
                    detailFetchCount++
                    """
                        <html>
                          <head><title>Pelicula Demo (2024)</title></head>
                          <body>
                            <video src="https://cdn.test/demo/video.mp4"></video>
                            <p class="synopsis">Sinopsis de prueba</p>
                          </body>
                        </html>
                    """.trimIndent()
                }
                url.contains("?s=") -> {
                    searchFetchCount++
                    """
                        <html><body>
                          <article>
                            <a href="https://site.test/pelicula/demo" title="Pelicula Demo">
                              <img src="https://site.test/poster.jpg" alt="Pelicula Demo" />
                              <h3>Pelicula Demo</h3>
                            </a>
                          </article>
                        </body></html>
                    """.trimIndent()
                }
                else -> "<html><body></body></html>"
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

        override fun clearCache() {
            clearCacheCount++
        }
    }

    @Test
    fun `prefetchMediaDetail warms LRU cache and avoids duplicate HTTP detail requests`() = runTest {
        val fetcher = CountingFakeFetcher()
        val extractor = WebCatalogExtractor(fetcher)
        val item = CatalogMediaItem(
            id = "demo_1",
            title = "Pelicula Demo",
            posterUrl = "https://site.test/poster.jpg",
            detailUrl = "https://site.test/pelicula/demo",
            sourceId = "s1",
            sourceName = "TestSite",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )

        assertFalse(extractor.hasCachedDetail(item))
        extractor.prefetchMediaDetail(item)
        assertTrue(extractor.hasCachedDetail(item))
        assertEquals(1, fetcher.detailFetchCount)

        val secondResult = extractor.extractMediaDetail(item).getOrThrow()
        assertEquals(1, fetcher.detailFetchCount)
        assertEquals("https://cdn.test/demo/video.mp4", secondResult.streams.first().url)

        extractor.clearCache()
        assertFalse(extractor.hasCachedDetail(item))
        assertEquals(1, fetcher.clearCacheCount)
    }

    @Test
    fun `searchSource serves cached query results instantaneously until clearCache`() = runTest {
        val fetcher = CountingFakeFetcher()
        val extractor = WebCatalogExtractor(fetcher)
        val source = ExtractionSourceDescriptor(
            id = "s1",
            name = "TestSite",
            url = "https://site.test",
            category = "Películas",
            accentHex = "#E50914"
        )

        val first = extractor.searchSource(source, "Demo", page = 1).getOrThrow()
        val second = extractor.searchSource(source, "demo", page = 1).getOrThrow()

        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(1, fetcher.searchFetchCount)

        extractor.clearCache()
        extractor.searchSource(source, "Demo", page = 1).getOrThrow()
        assertEquals(2, fetcher.searchFetchCount)
    }
}
