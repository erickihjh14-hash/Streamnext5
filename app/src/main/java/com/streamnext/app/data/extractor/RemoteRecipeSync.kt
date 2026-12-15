package com.streamnext.app.data.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sincronización de recetas de extracción desde el repo (sin nuevo APK).
 *
 * Baja `recipes.json` de la rama principal del propio repositorio — el
 * mismo sitio del que la app lee `update.json` —, lo valida con
 * [parseRemoteRecipes] y lo aplica en [RemoteRecipeStore] para que el
 * extractor use los selectores nuevos en cuanto el sitio cambie su HTML.
 *
 * Si la red falla o el archivo no existe todavía, no pasa nada: la app
 * sigue con las recetas ya aplicadas (o con los selectores genéricos).
 */
object RemoteRecipeSync {

    const val RECIPES_URL =
        "https://raw.githubusercontent.com/erickihjh14-hash/Streamnext5/main/recipes.json"

    private const val MAX_BYTES = 256 * 1024

    /** Descarga y aplica las recetas remotas. Devuelve cuántas cambiaron. */
    suspend fun syncNow(context: Context): Int = withContext(Dispatchers.IO) {
        RemoteRecipeStore.init(context)
        val text = fetchText(RECIPES_URL) ?: return@withContext 0
        val recipes = parseRemoteRecipes(text)
        if (recipes.isEmpty()) return@withContext 0
        RemoteRecipeStore.applyRemote(recipes)
    }

    internal fun fetchText(url: String): String? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "StreamNext-RecipeSync")
        }
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArray(MAX_BYTES + 1)
                var total = 0
                while (total <= MAX_BYTES) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                if (total > MAX_BYTES) null else buffer.copyOf(total)
            } ?: return@runCatching null
            bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
