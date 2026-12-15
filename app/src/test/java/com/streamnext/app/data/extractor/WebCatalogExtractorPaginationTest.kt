package com.streamnext.app.data.extractor

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regresión del bug "marca 5 páginas cuando en realidad son 134": el extractor
 * contaba los enlaces VISIBLES del widget de paginación (≈5) y cortaba ahí.
 * Ahora lee el número más alto como total real y genera las URLs 2..N.
 */
class WebCatalogExtractorPaginationTest {

    private fun link(html: String) = Jsoup.parse(html).selectFirst("a")!!

    @Test
    fun parsesTotalPagesFromVisiblePaginationNumbers() {
        // Widget típico: ventana 1..5 + último enlace con el total real (134)
        val doc = Jsoup.parse(
            """
            <div class="pagination">
              <a href="/page/1/">1</a><a href="/page/2/">2</a><a href="/page/3/">3</a>
              <a href="/page/4/">4</a><a href="/page/5/">5</a>
              <a class="numbers" data-page="134" href="#pag">134</a>
            </div>
            """.trimIndent(),
            "https://sitio.com/serie/x"
        )
        val links = doc.select("a")
        val max = links.mapNotNull { WebCatalogExtractor.parsePaginationPageNumber(it.absUrl("href"), it) }.maxOrNull()
        assertEquals(134, max)
    }

    @Test
    fun parsesPageNumberFromUrlWhenTextIsOpaque() {
        val el = link("""<a href="https://s.com/page/134/">Última »</a>""")
        assertEquals(134, WebCatalogExtractor.parsePaginationPageNumber(el.absUrl("href"), el))
    }

    @Test
    fun ignoresNonPageLinks() {
        val el = link("""<a href="https://s.com/siguiente/">Siguiente</a>""")
        assertNull(WebCatalogExtractor.parsePaginationPageNumber(el.absUrl("href"), el))
    }

    @Test
    fun rewritesPageNumberInUrl() {
        assertEquals(
            "https://s.com/page/134/",
            WebCatalogExtractor.replacePageNumberInUrl("https://s.com/page/134/", 134)
        )
        assertEquals(
            "https://s.com/page/2/",
            WebCatalogExtractor.replacePageNumberInUrl("https://s.com/page/134/", 2)
        )
        // Sin patrón /page/N/ se deja intacta (no inventa URLs)
        assertEquals(
            "https://s.com/serie/x",
            WebCatalogExtractor.replacePageNumberInUrl("https://s.com/serie/x", 7)
        )
    }

    @Test
    fun buildsEveryPageFromDetectedMaximum() {
        // Simula la decisión real del extractor: desde la URL de la última página
        // detectada (134) se construyen las páginas 2..133 para recorrerlas todas.
        val lastPageUrl = "https://s.com/serie/x/page/134/"
        val pages = (2..134).map { WebCatalogExtractor.replacePageNumberInUrl(lastPageUrl, it) }
        assertEquals(133, pages.size)
        assertEquals("https://s.com/serie/x/page/2/", pages.first())
        // 2..134 inclusive: la última página (134) sí se recorre
        assertEquals("https://s.com/serie/x/page/134/", pages.last())
        assertEquals(133, pages.distinct().size)
    }
}