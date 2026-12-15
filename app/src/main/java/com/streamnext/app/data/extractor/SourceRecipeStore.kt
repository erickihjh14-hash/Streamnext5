package com.streamnext.app.data.extractor

import org.json.JSONObject

/**
 * Almacén de recetas de extracción (A2 del plan).
 *
 * Persiste las recetas en disco para que un parche sobreviva al reinicio y se
 * pueda auditar qué se cambió y cuándo. El formato es JSON plano por archivo;
 * la serialización es pura ([SourceRecipeJson]) para poder testearla sin Android.
 */
object SourceRecipeJson {

    private const val KEY_ID = "recipeId"
    private const val KEY_VERSION = "version"
    private const val KEY_UPDATED = "updatedAtMs"
    private const val KEY_ORIGIN = "origin"
    private const val KEY_NOTES = "notes"
    private const val KEY_HEADERS = "headers"
    private const val KEY_DESKTOP = "desktopMode"
    private const val KEY_POW = "requiresProofOfWork"
    private const val KEY_BUTTONS = "serverButtons"
    private const val KEY_IFRAMES = "iframeSelectors"
    private const val KEY_NEXT = "nextDataKeys"
    private const val KEY_ATTRS = "linkAttributes"
    private const val KEY_DIRECT = "directLinks"

    fun toJson(recipe: SourceRecipe): String {
        val root = JSONObject()
        root.put(KEY_ID, recipe.recipeId)
        root.put(KEY_VERSION, recipe.version)
        root.put(KEY_UPDATED, recipe.updatedAtMs)
        root.put(KEY_ORIGIN, recipe.origin)
        root.put(KEY_NOTES, recipe.notes)
        root.put(KEY_DESKTOP, recipe.desktopMode)
        root.put(KEY_POW, recipe.requiresProofOfWork)
        recipe.headers.forEach { (k, v) -> root.put("hdr:$k", v) }
        recipe.selectors.let { s ->
            root.put(KEY_BUTTONS, s.serverButtons.joinToString("|"))
            root.put(KEY_IFRAMES, s.iframeSelectors.joinToString("|"))
            root.put(KEY_NEXT, s.nextDataKeys.joinToString("|"))
            root.put(KEY_ATTRS, s.linkAttributes.joinToString("|"))
            root.put(KEY_DIRECT, s.directLinks.joinToString("|"))
        }
        return root.toString()
    }

    /** Devuelve null si el JSON no es una receta válida (nunca lanza). */
    fun fromJson(text: String): SourceRecipe? = runCatching {
        val root = JSONObject(text)
        val id = root.optString(KEY_ID).trim().ifBlank { return null }
        val origin = root.optString(KEY_ORIGIN).trim().ifBlank { "https://$id" }
        val notes = root.optString(KEY_NOTES, "")
        val headers = buildMap {
            root.keys().forEach { k ->
                if (k.startsWith("hdr:")) root.optString(k)?.let { put(k.removePrefix("hdr:"), it) }
            }
        }
        val selectors = RecipeSelectors(
            serverButtons = root.split(KEY_BUTTONS),
            iframeSelectors = root.split(KEY_IFRAMES),
            nextDataKeys = root.split(KEY_NEXT),
            linkAttributes = root.split(KEY_ATTRS),
            directLinks = root.split(KEY_DIRECT)
        )
        SourceRecipe(
            recipeId = id,
            version = root.optInt(KEY_VERSION, 1).coerceAtLeast(1),
            updatedAtMs = root.optLong(KEY_UPDATED, 0L),
            origin = origin,
            selectors = selectors,
            headers = headers,
            desktopMode = root.optBoolean(KEY_DESKTOP, false),
            requiresProofOfWork = root.optBoolean(KEY_POW, false),
            notes = notes
        )
    }.getOrNull()

    private fun JSONObject.split(key: String): List<String> =
        optString(key, "").split('|').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Estado de una fuente según su receta: si falló y ya no se pudo sanar, se
 * oculta del catálogo en vez de dejar al usuario pinchar algo que no reproduce.
 */
data class SourceRecipeHealth(
    val recipeId: String,
    val recentFailures: Int = 0,
    val lastFailureAtMs: Long = 0L,
    val hiddenAsBroken: Boolean = false
) {
    /** Una fuente se considera rota tras 3 fallos seguidos sin sanación posible. */
    val isBroken: Boolean get() = recentFailures >= BROKEN_AFTER_FAILURES

    /** Fracaso registrado: sube el contador y oculta si toca. */
    fun onFailure(nowMs: Long): SourceRecipeHealth {
        val failures = recentFailures + 1
        return copy(
            recentFailures = failures,
            lastFailureAtMs = nowMs,
            hiddenAsBroken = hiddenAsBroken || failures >= BROKEN_AFTER_FAILURES
        )
    }

    /** Tres aciertos seguidos devuelven la fuente al catálogo. */
    fun onSuccess(): SourceRecipeHealth = copy(recentFailures = 0, hiddenAsBroken = false)

    companion object {
        const val BROKEN_AFTER_FAILURES = 3
    }
}