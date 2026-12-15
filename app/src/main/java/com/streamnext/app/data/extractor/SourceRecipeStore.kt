package com.streamnext.app.data.extractor

import android.content.Context
import org.json.JSONArray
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

/**
 * Parsea el JSON remoto de recetas (`recipes.json` en la raíz del repo):
 * acepta una lista `[ {...}, {...} ]` o un objeto `{"recipes": [...]}`.
 * Valida cada receta (selectores no vacíos, origen https) y descarta lo
 * demás en silencio. Puro y testeable sin Android.
 */
fun parseRemoteRecipes(text: String): List<SourceRecipe> {
    val arr: JSONArray = runCatching {
        val trimmed = text.trim()
        when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("recipes") ?: return emptyList()
            else -> return emptyList()
        }
    }.getOrNull() ?: return emptyList()

    val out = ArrayList<SourceRecipe>()
    for (i in 0 until arr.length()) {
        val recipe = SourceRecipeJson.fromJson(arr.optJSONObject(i)?.toString() ?: continue) ?: continue
        if (recipe.selectors.ruleCount == 0) continue
        if (!recipe.origin.startsWith("https://", ignoreCase = true)) continue
        out += recipe
    }
    return out
}

/**
 * Recetas remotas ya aplicadas, persistidas en SharedPreferences para que
 * sobrevivan reinicios. Las consume el extractor como selectores extra
 * (nunca sustituyen a los genéricos: se suman). Sin `init`, no hay recetas
 * y el comportamiento es idéntico al de siempre (tests en JVM pura).
 */
object RemoteRecipeStore {

    private const val PREFS_NAME = "remote_recipes_v1"
    private const val KEY_RECIPES = "recipes_json"

    private val lock = Any()
    private var prefs: android.content.SharedPreferences? = null
    private val byId = LinkedHashMap<String, SourceRecipe>()

    fun init(context: Context) {
        val appContext = context.applicationContext
        val loaded = synchronized(lock) {
            prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs?.getString(KEY_RECIPES, null)
            val parsed = if (raw.isNullOrBlank()) emptyList() else parseRemoteRecipes(raw)
            byId.clear()
            parsed.forEach { byId[it.recipeId.lowercase()] = it }
            parsed.size
        }
        if (loaded > 0) {
            android.util.Log.i("RemoteRecipeStore", "Recetas remotas cargadas: $loaded")
        }
    }

    /** Receta para un host (o URL) concretos; null si no hay una aplicada. */
    fun recipeForHost(hostOrUrl: String): SourceRecipe? {
        val host = SourceRecipeMath.canonicalHost(hostOrUrl)
        if (host.isBlank()) return null
        return synchronized(lock) { byId[host] }
    }

    fun all(): List<SourceRecipe> = synchronized(lock) { byId.values.toList() }

    /**
     * Aplica recetas recién bajadas: gana la de mayor versión por id (una
     * versión menor o igual ya aplicada no se reaplica). Persiste el
     * resultado. Devuelve cuántas recetas cambiaron de verdad.
     */
    fun applyRemote(recipes: List<SourceRecipe>): Int {
        var changed = 0
        synchronized(lock) {
            recipes.forEach { recipe ->
                val key = recipe.recipeId.lowercase()
                val existing = byId[key]
                if (existing == null || recipe.version > existing.version) {
                    byId[key] = recipe
                    changed++
                }
            }
            if (changed > 0) persistLocked()
        }
        return changed
    }

    private fun persistLocked() {
        val arr = JSONArray()
        byId.values.forEach { recipe ->
            runCatching { arr.put(JSONObject(SourceRecipeJson.toJson(recipe))) }
        }
        prefs?.edit()?.putString(KEY_RECIPES, arr.toString())?.apply()
    }
}