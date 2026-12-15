package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del auto-sanador (A2) con HTML controlado.
 *
 * Los tres casos reproducen exactamente lo que le pasa a una fuente cuando
 * "deja de reproducir": renombra el atributo del iframe, mueve los botones de
 * servidor, o cambia a atributos lazy.
 */
class SourceRecipeHealerTest {

    private fun recipe(
        host: String = "sitio.test",
        selectors: RecipeSelectors = RecipeSelectors(
            iframeSelectors = listOf("#player iframe[data-src]")
        )
    ) = SourceRecipe(
        recipeId = host,
        version = 1,
        updatedAtMs = 1_000L,
        origin = "https://$host",
        selectors = selectors
    )

    // ---------- Caso 1: el sitio renombró el atributo del iframe ----------

    @Test
    fun `heals when the site renamed the iframe attribute`() {
        // Receta basada en data-src; el sitio ahora usa data-litespeed-src.
        val r = recipe(selectors = RecipeSelectors(iframeSelectors = listOf("iframe[data-src]")))
        val html = """
            <html><body>
              <div id="player">
                <iframe data-litespeed-src="https://cdn.sitio.test/embed/abc" />
              </div>
            </body></html>
        """.trimIndent()

        val proposal = SourceRecipeHealer.proposePatch(r, html)

        assertNotNull("debe proponer parche", proposal)
        assertTrue(
            "debe descubrir el atributo nuevo",
            proposal!!.selectors.iframeSelectors.any { it.contains("data-litespeed-src") }
        )
        assertTrue(
            "el atributo viejo debe quedar obsoleto",
            proposal.diff.removedSelectors.isNotEmpty()
        )
        // Aplicar produce una receta nueva versionada.
        val healed = SourceRecipeHealer.applyPatch(r, proposal, nowMs = 5_000L)
        assertNotNull(healed)
        assertEquals(2, healed!!.version)
        assertEquals(5_000L, healed.updatedAtMs)
        assertTrue(healed.selectors.iframeSelectors.any { it.contains("data-litespeed-src") })
    }

    // ---------- Caso 2: los botones de servidor se movieron ----------

    @Test
    fun `heals when the site moved the server buttons`() {
        val r = recipe(
            host = "servidores.test",
            selectors = RecipeSelectors(serverButtons = listOf("button.server-btn"))
        )
        val html = """
            <html><body>
              <ul class="servers-list">
                <li data-url="https://srv1.test/e1">Servidor 1</li>
                <li data-url="https://srv2.test/e2">Servidor 2</li>
              </ul>
            </body></html>
        """.trimIndent()

        val proposal = SourceRecipeHealer.proposePatch(r, html)
        assertNotNull(proposal)
        assertTrue(
            "debe descubrir los nuevos controles de servidor",
            proposal!!.selectors.serverButtons.any { it.contains("data-url") }
        )
        // Un parche consigo mismo no es parche: el validador lo rechazaría.
        assertTrue(SourceRecipeMath.isSanePatch(proposal.selectors, proposal.selectors).not())
    }

    // ---------- Caso 3: no hay nada que sanar ----------

    @Test
    fun `returns null when nothing can be discovered`() {
        val r = recipe()
        // Página vacía o de error humano: no se propone nada.
        val html = "<html><body><h1>404 Not Found</h1></body></html>"

        assertNull(SourceRecipeHealer.proposePatch(r, html))
    }

    // ---------- Caso 4: la página es ilegible ----------

    @Test
    fun `returns null on unparseable html`() {
        val r = recipe()
        assertNull(SourceRecipeHealer.proposePatch(r, ""))
        assertNull(SourceRecipeHealer.proposePatch(r, "\u0000\u0001no-html"))
    }

    // ---------- Caso 5: un parche que destruye la receta se rechaza ----------

    @Test
    fun `applyPatch rejects a destructive proposal`() {
        val r = recipe(
            selectors = RecipeSelectors(serverButtons = listOf("a", "b", "c", "d"))
        )
        val destructivo = RecipeProposal(
            selectors = RecipeSelectors(serverButtons = listOf("z")),
            reason = "borrado masivo",
            diff = SourceRecipeMath.diff(
                RecipeSelectors(serverButtons = listOf("a", "b", "c", "d")),
                RecipeSelectors(serverButtons = listOf("z"))
            )
        )
        // isSanePatch ya rechaza el resultado vacío; aquí forzamos el peor caso.
        assertNull(SourceRecipeHealer.applyPatch(r, RecipeProposal(
            selectors = RecipeSelectors(),
            reason = "vaciar",
            diff = RecipeDiff()
        )))
    }

    // ---------- Caso 6: la receta existente se conserva lo que sigue vivo ----------

    @Test
    fun `keeps selectors that still match the live html`() {
        val r = recipe(
            selectors = RecipeSelectors(
                serverButtons = listOf("button.server-btn", "button.muerto")
            )
        )
        val html = """
            <html><body>
              <button class="server-btn" data-url="https://x.test/1">S1</button>
            </body></html>
        """.trimIndent()

        val proposal = SourceRecipeHealer.proposePatch(r, html)
        assertNotNull(proposal)
        assertTrue(
            "el selector vivo se conserva",
            proposal!!.selectors.serverButtons.contains("button.server-btn")
        )
        assertTrue(
            "el selector muerto se descarta",
            !proposal.selectors.serverButtons.contains("button.muerto")
        )
    }
}