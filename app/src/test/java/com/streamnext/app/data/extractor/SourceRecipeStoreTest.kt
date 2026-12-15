package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del almacén de recetas (A2): round-trip JSON y ciclo
 * fallo → ocultar / acierto → devolver al catálogo.
 */
class SourceRecipeStoreTest {

    private val sample = SourceRecipe(
        recipeId = "cuevana3.eu",
        version = 7,
        updatedAtMs = 1_700_000_000_000L,
        origin = "https://cuevana3.eu",
        selectors = RecipeSelectors(
            serverButtons = listOf("button.server-btn", "ul.servers-list li[data-url]"),
            iframeSelectors = listOf("#player iframe[data-litespeed-src]"),
            nextDataKeys = listOf("videos", "players"),
            linkAttributes = listOf("data-url", "data-src"),
            directLinks = listOf(".pframe iframe[src]")
        ),
        headers = mapOf("Referer" to "https://cuevana3.eu", "X-Lang" to "es"),
        desktopMode = true,
        requiresProofOfWork = false,
        notes = "Auto-sanación: +2 reglas nuevas"
    )

    // ---------- round-trip ----------

    @Test
    fun `json round-trip preserves every field`() {
        val restored = SourceRecipeJson.fromJson(SourceRecipeJson.toJson(sample))
        assertNotNull(restored)
        assertEquals(sample, restored)
    }

    @Test
    fun `json round-trip works with empty selectors and headers`() {
        val minimal = SourceRecipe(
            recipeId = "x.test",
            version = 1,
            updatedAtMs = 0L,
            origin = "https://x.test",
            selectors = RecipeSelectors()
        )
        assertEquals(minimal, SourceRecipeJson.fromJson(SourceRecipeJson.toJson(minimal)))
    }

    @Test
    fun `fromJson returns null on garbage`() {
        assertNull(SourceRecipeJson.fromJson(""))
        assertNull(SourceRecipeJson.fromJson("no es json"))
        assertNull(SourceRecipeJson.fromJson("{}"))
    }

    @Test
    fun `fromJson tolerates unknown extra keys`() {
        val json = """
            {"recipeId":"a.test","version":3,"updatedAtMs":5,
             "origin":"https://a.test","future_key":"lo que sea"}
        """.trimIndent()
        val r = SourceRecipeJson.fromJson(json)
        assertNotNull(r)
        assertEquals(3, r!!.version)
        assertEquals(5L, r.updatedAtMs)
    }

    // ---------- salud de la fuente ----------

    @Test
    fun `source is hidden after three failures`() {
        var health = SourceRecipeHealth(recipeId = "a.test")
        assertFalse(health.isBroken)
        assertFalse(health.hiddenAsBroken)

        health = health.onFailure(nowMs = 100L)
        assertFalse(health.isBroken)
        health = health.onFailure(nowMs = 200L)
        assertFalse(health.isBroken)
        // Tercer fallo: se oculta y queda marcada como rota.
        health = health.onFailure(nowMs = 300L)
        assertTrue(health.isBroken)
        assertTrue(health.hiddenAsBroken)
        assertEquals(3, health.recentFailures)
        assertEquals(300L, health.lastFailureAtMs)
    }

    @Test
    fun `success returns the source to the catalog`() {
        val health = SourceRecipeHealth(recipeId = "a.test")
            .onFailure(nowMs = 1L)
            .onFailure(nowMs = 2L)
            .onSuccess()
        assertFalse(health.isBroken)
        assertFalse(health.hiddenAsBroken)
        assertEquals(0, health.recentFailures)
    }

    @Test
    fun `a source already hidden stays hidden on further failures`() {
        val health = SourceRecipeHealth(recipeId = "a.test", recentFailures = 99, hiddenAsBroken = true)
            .onFailure(nowMs = 1L)
        assertTrue(health.hiddenAsBroken)
    }

    @Test
    fun `healed recipe survives a serialization cycle`() {
        // Simula el ciclo real: receta -> parche -> guardar -> cargar -> usar.
        val old = SourceRecipe(
            recipeId = "sitio.test",
            version = 1,
            updatedAtMs = 1_000L,
            origin = "https://sitio.test",
            selectors = RecipeSelectors(iframeSelectors = listOf("iframe[data-src]"))
        )
        val html = """<html><body><iframe data-litespeed-src="https://c.test/e"></iframe></body></html>"""
        val proposal = SourceRecipeHealer.proposePatch(old, html)
        assertNotNull("el healer debe proponer parche sobre este HTML", proposal)
        val healed = SourceRecipeHealer.applyPatch(old, proposal!!, nowMs = 2_000L)!!
        assertEquals(2, healed.version)

        // Se guarda y se vuelve a cargar: debe ser idéntica.
        val reloaded = SourceRecipeJson.fromJson(SourceRecipeJson.toJson(healed))
        assertEquals(healed, reloaded)
        assertTrue(reloaded!!.selectors.iframeSelectors.any { it.contains("data-litespeed-src") })
    }
}