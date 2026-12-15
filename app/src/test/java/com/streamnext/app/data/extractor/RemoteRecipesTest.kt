package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Recetas remotas (recipes.json del repo): parseo defensivo y selección por
 * versión. Una receta mala nunca debe romper la extracción.
 */
class RemoteRecipesTest {

    private fun recipeJson(id: String, version: Int, origin: String = "https://$id", buttons: String = ".srv"): String =
        """{"recipeId":"$id","version":$version,"origin":"$origin","serverButtons":"$buttons"}"""

    @Test
    fun `parseRemoteRecipes accepts object with recipes array`() {
        val text = """{"recipes":[${recipeJson("cuevana3.eu", 2)}]}"""
        val parsed = parseRemoteRecipes(text)
        assertEquals(1, parsed.size)
        assertEquals("cuevana3.eu", parsed[0].recipeId)
        assertEquals(2, parsed[0].version)
        assertEquals(listOf(".srv"), parsed[0].selectors.serverButtons)
    }

    @Test
    fun `parseRemoteRecipes accepts bare array and discards invalid entries`() {
        val text = """[
            ${recipeJson("ok.eu", 1)},
            {"recipeId":"sin-selectores.eu","version":1,"origin":"https://sin-selectores.eu"},
            ${recipeJson("inseguro.eu", 1, origin = "http://inseguro.eu")},
            {"basura":true}
        ]"""
        val parsed = parseRemoteRecipes(text)
        assertEquals(listOf("ok.eu"), parsed.map { it.recipeId })
    }

    @Test
    fun `parseRemoteRecipes returns empty on garbage`() {
        assertTrue(parseRemoteRecipes("no json").isEmpty())
        assertTrue(parseRemoteRecipes("").isEmpty())
        assertTrue(parseRemoteRecipes("{}").isEmpty())
    }

    @Test
    fun `applyRemote keeps highest version per host`() {
        // Sin init(): el almacén en memoria funciona y no persiste a disco.
        val v1 = SourceRecipeJson.fromJson(recipeJson("hosttest.eu", 1, buttons = ".a"))!!
        val v2 = SourceRecipeJson.fromJson(recipeJson("hosttest.eu", 2, buttons = ".b"))!!
        assertEquals(1, RemoteRecipeStore.applyRemote(listOf(v1)))
        assertEquals(0, RemoteRecipeStore.applyRemote(listOf(v1)))
        assertEquals(1, RemoteRecipeStore.applyRemote(listOf(v2)))
        assertEquals(".b", RemoteRecipeStore.recipeForHost("https://www.hosttest.eu/ver/x")!!.selectors.serverButtons.first())
        assertNull(RemoteRecipeStore.recipeForHost("https://otro.eu/"))
    }
}
