package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests de la receta de extracción y de las reglas de parcheo (A2).
 *
 * La idea: un parche automático solo se aplica si es *razonable*; si no, se
 * descarta y la fuente se oculta en vez de quedar rota y silenciosa.
 */
class SourceRecipeTest {

    private fun selectors(
        buttons: List<String> = emptyList(),
        iframes: List<String> = emptyList(),
        keys: List<String> = emptyList(),
        attrs: List<String> = emptyList(),
        direct: List<String> = emptyList()
    ) = RecipeSelectors(buttons, iframes, keys, attrs, direct)

    private fun recipe(
        host: String = "cuevana3.eu",
        version: Int = 1,
        selectors: RecipeSelectors = selectors(buttons = listOf("button.server-btn"))
    ) = SourceRecipe(
        recipeId = host,
        version = version,
        updatedAtMs = 1_000L,
        origin = "https://$host",
        selectors = selectors
    )

    // ---------- modelo ----------

    @Test
    fun `canonicalHost normalizes scheme www port case and path`() {
        assertEquals("cuevana3.eu", SourceRecipeMath.canonicalHost("https://www.Cuevana3.eu/peli?x=1"))
        assertEquals("cuevana3.eu", SourceRecipeMath.canonicalHost("http://cuevana3.eu:8080/x"))
        assertEquals("sololatino.net", SourceRecipeMath.canonicalHost("https://www.sololatino.net"))
        // Sin esquema también funciona.
        assertEquals("pelisflix.co", SourceRecipeMath.canonicalHost("pelisflix.co/ver"))
    }

    @Test
    fun `bump increments version stamps time and records the reason`() {
        val r0 = recipe(version = 4)
        val nuevos = selectors(buttons = listOf("button.server-btn", "[data-player-token]"))
        val r1 = r0.bump(nuevos, reason = "boton movido a data-player-token", nowMs = 9_999L)

        assertEquals(5, r1.version)
        assertEquals(9_999L, r1.updatedAtMs)
        assertEquals("boton movido a data-player-token", r1.notes)
        assertEquals(2, r1.selectors.ruleCount)
    }

    @Test
    fun `empty selectors is a useless recipe`() {
        val s = selectors()
        assertTrue(s.isEmpty)
        assertEquals(0, s.ruleCount)
        assertFalse(selectors(buttons = listOf("a")).isEmpty)
    }

    // ---------- diff ----------

    @Test
    fun `diff reports what entered and what left`() {
        val before = selectors(buttons = listOf("button.server-btn", "button.viejo"))
        val after = selectors(buttons = listOf("button.server-btn", "[data-player-token]"))

        val d = SourceRecipeMath.diff(before, after)
        assertEquals(listOf("[data-player-token]"), d.addedSelectors)
        assertEquals(listOf("button.viejo"), d.removedSelectors)
        assertFalse(d.isEmpty)
    }

    @Test
    fun `diff is empty when nothing changed`() {
        val a = selectors(buttons = listOf("x"))
        assertTrue(SourceRecipeMath.diff(a, a).isEmpty)
    }

    // ---------- validación de parches (el corazón) ----------

    @Test
    fun `a patch that adds a selector is sane`() {
        val before = selectors(buttons = listOf("button.server-btn"))
        val after = selectors(buttons = listOf("button.server-btn", "[data-player-token]"))
        assertTrue(SourceRecipeMath.isSanePatch(before, after))
    }

    @Test
    fun `a patch that ends up empty is rejected`() {
        val before = selectors(buttons = listOf("button.server-btn"))
        assertFalse(SourceRecipeMath.isSanePatch(before, selectors()))
    }

    @Test
    fun `a patch that changes nothing is rejected`() {
        val same = selectors(buttons = listOf("button.server-btn"))
        assertFalse(SourceRecipeMath.isSanePatch(same, same))
    }

    @Test
    fun `a patch that destroys more than it keeps is rejected`() {
        val before = selectors(buttons = listOf("a", "b", "c", "d"))
        // Se cargan 3 de 4 reglas y añaden 1: destrucción, no parche.
        val after = selectors(buttons = listOf("a", "z"))
        assertFalse(SourceRecipeMath.isSanePatch(before, after))
    }

    @Test
    fun `a first generation from nothing just needs at least one rule`() {
        assertFalse(SourceRecipeMath.isSanePatch(selectors(), selectors()))
        assertTrue(SourceRecipeMath.isSanePatch(selectors(), selectors(buttons = listOf("button"))))
    }

    @Test
    fun `swapping one selector for another is sane`() {
        val before = selectors(iframes = listOf("#player iframe[data-src]"))
        val after = selectors(iframes = listOf("#player iframe[data-litespeed-src]"))
        assertTrue(SourceRecipeMath.isSanePatch(before, after))
    }
}