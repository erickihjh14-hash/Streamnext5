package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests de la decisión de fast path (A1.1 del plan).
 *
 * El test estrella reproduce el bug real: `poseidonhd2.com` NO contiene
 * "cuevana", así que la condición vieja lo dejaba fuera y tardaba 10-20 s.
 */
class FastApiHostFamilyTest {

    // ---------- El bug exacto que había ----------

    @Test
    fun `poseidon is now accepted even though the host has no cuevana`() {
        val host = "poseidonhd2.com"
        val html = "<html><body>sin referencias al api</body></html>"

        assertTrue(FastApiHostFamily.canUseFastApi(host, html))
        assertFalse(
            "la condición vieja se basaba solo en 'cuevana'",
            host.contains("cuevana")
        )
        assertEquals("familia WordPress conocida (poseidonhd2.com)", FastApiHostFamily.reasonFor(host, html))
    }

    @Test
    fun `other poseidon domains in the alias map are accepted`() {
        for (h in listOf("poseidonhd2.co", "poseidonhd.to", "poseidonhd2.net", "www.poseidonhd2.com")) {
            assertTrue("debe aceptar $h", FastApiHostFamily.canUseFastApi(h, ""))
        }
    }

    // ---------- Cuevana sigue funcionando (no hay regresión) ----------

    @Test
    fun `cuevana family still accepted`() {
        for (h in listOf("cuevana3.eu", "www.cuevana8.es", "cuevana.pro", "cuevana3.com")) {
            assertTrue("debe aceptar $h", FastApiHostFamily.canUseFastApi(h, ""))
        }
    }

    // ---------- El HTML delata el API (segunda vía) ----------

    @Test
    fun `html signature alone enables the fast path`() {
        val host = "sitio-desconocido.example"
        val html = """<script>fetch("/wp-api/v1/player?postId=42")</script>"""
        assertTrue(FastApiHostFamily.canUseFastApi(host, html))
        assertEquals("el HTML expone /wp-api/v1", FastApiHostFamily.reasonFor(host, html))
    }

    // ---------- Lo que NO debe colarse ----------

    @Test
    fun `unrelated hosts cannot use the fast path`() {
        for (h in listOf("youtube.com", "ok.ru", "voe.sx", "filemoon.sx", "netflix.com")) {
            assertFalse("no debe aceptar $h", FastApiHostFamily.canUseFastApi(h, ""))
        }
    }

    @Test
    fun `the fast path is off for empty html and unknown host`() {
        assertFalse(FastApiHostFamily.canUseFastApi("", ""))
        assertFalse(FastApiHostFamily.canUseFastApi("desconocido.example", ""))
        assertEquals("sin fast path disponible", FastApiHostFamily.reasonFor("desconocido.example", ""))
    }

    // ---------- Normalización de host ----------

    @Test
    fun `host is normalized before matching`() {
        // Esquema, mayúsculas, puerto y www. no deben impedir el match.
        assertTrue(FastApiHostFamily.canUseFastApi("https://WWW.PoseidonHD2.com:443/pelicula", ""))
        assertTrue(FastApiHostFamily.canUseFastApi("http://poseidonhd.to", ""))
    }

    @Test
    fun `no false positive from a host that merely contains the token elsewhere`() {
        // "cuevana" like token must be in the HOST, not anywhere.
        assertFalse(
            "un blog que mencione cuevana en el path no es la familia",
            FastApiHostFamily.canUseFastApi("midominio.com", "hablando de cuevana en texto")
        )
    }
}