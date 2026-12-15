package com.streamnext.app.data.extractor

/**
 * Receta de extracción de una fuente web (A2 del plan).
 *
 * Problema que resuelve: cada sitio cambia su HTML cuando quiere (nuevo
 * `data-*`, otro nombre de botón, jugadores movidos de endpoint) y el
 * resolvedor se queda sin servidores → el usuario no reproduce nada. Hoy la
 * "reparación" es editar código y publicar.
 *
 * Una receta externaliza esas reglas: es un JSON versionado que se puede
 * **generar, validar y actualizar sin tocar el APK**. Va acompañada de su
 * historial para poder volver atrás si un parche automático la lía.
 */
data class SourceRecipe(
    /** Identificador estable: el host normalizado (`cuevana3.eu`). */
    val recipeId: String,
    /** Versión incremental: sube con cada parche aplicado. */
    val version: Int,
    /** Cuándo se aplicó el último cambio (ms epoch). */
    val updatedAtMs: Long,
    /** Origen canónico del sitio. */
    val origin: String,
    /** Selectores y endpoints concretos de esta fuente. */
    val selectors: RecipeSelectors,
    /** Cabeceras propias que el sitio exige. */
    val headers: Map<String, String> = emptyMap(),
    /** El sitio responde distinto a móvil que a escritorio. */
    val desktopMode: Boolean = false,
    /** El sitio usa prueba de trabajo / attestation (SubLatino, Filemoon...). */
    val requiresProofOfWork: Boolean = false,
    /** Notas del parche: qué se cambió y por qué. */
    val notes: String = ""
) {
    /** Copia con la versión subida: es lo que hace un parche. */
    fun bump(newSelectors: RecipeSelectors, reason: String, nowMs: Long): SourceRecipe =
        copy(
            version = version + 1,
            updatedAtMs = nowMs,
            selectors = newSelectors,
            notes = reason
        )
}

/** Reglas concretas de una fuente. */
data class RecipeSelectors(
    /** Botones/opciones de servidor. */
    val serverButtons: List<String> = emptyList(),
    /** Iframes que hay que bajarse para descubrir el stream. */
    val iframeSelectors: List<String> = emptyList(),
    /** Claves dentro de `__NEXT_DATA__` (Cuevana, PoseidonHD2...). */
    val nextDataKeys: List<String> = emptyList(),
    /** Atributos donde se esconde la URL (`data-url`, `data-src`...). */
    val linkAttributes: List<String> = emptyList(),
    /** Autorespondedores: selectores que devuelven la URL directamente. */
    val directLinks: List<String> = emptyList()
) {
    val isEmpty: Boolean
        get() = serverButtons.isEmpty() && iframeSelectors.isEmpty() &&
            nextDataKeys.isEmpty() && linkAttributes.isEmpty() && directLinks.isEmpty()

    /** Número de reglas: una receta vacía no sirve de nada. */
    val ruleCount: Int
        get() = serverButtons.size + iframeSelectors.size + nextDataKeys.size +
            linkAttributes.size + directLinks.size
}

/** Resultado de comparar dos recetas: qué cambió. */
data class RecipeDiff(
    val addedSelectors: List<String> = emptyList(),
    val removedSelectors: List<String> = emptyList()
) {
    val isEmpty: Boolean get() = addedSelectors.isEmpty() && removedSelectors.isEmpty()
}

/** Utilidades puras de receta (testeables sin Android). */
object SourceRecipeMath {

    /** Todas las reglas de una receta en una lista plana. */
    fun allSelectors(selectors: RecipeSelectors): List<String> =
        selectors.serverButtons + selectors.iframeSelectors +
            selectors.nextDataKeys + selectors.linkAttributes + selectors.directLinks

    /**
     * Diff entre dos recetas: qué selectores entran y cuáles salen. Un parche
     * que no cambia nada no debería aplicarse (y el validador lo rechaza).
     */
    fun diff(before: RecipeSelectors, after: RecipeSelectors): RecipeDiff {
        val beforeSet = allSelectors(before).toSet()
        val afterSet = allSelectors(after).toSet()
        return RecipeDiff(
            addedSelectors = (afterSet - beforeSet).sorted(),
            removedSelectors = (beforeSet - afterSet).sorted()
        )
    }

    /**
     * ¿El parche es razonable? No puede estar vacío (no arregla nada), no puede
     * quedarse sin ninguna regla (rompería la fuente) y no puede borrar más de
     * la mitad de las reglas sin añadir alguna (eso es un cambio de site, no un
     * parche).
     */
    fun isSanePatch(before: RecipeSelectors, after: RecipeSelectors): Boolean {
        if (after.isEmpty) return false
        if (before.isEmpty) return after.ruleCount > 0
        val d = diff(before, after)
        if (d.isEmpty) return false
        val kept = after.ruleCount
        val destroyed = d.removedSelectors.size
        // Si borra más de lo que deja, es destrucción, no parche.
        return destroyed <= kept
    }

    /** Host canónico de una URL (`https://www.Cuevana3.eu/x` -> `cuevana3.eu`). */
    fun canonicalHost(url: String): String {
        val noScheme = url.substringAfter("://", url).trim()
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore(':')
        return host.removePrefix("www.").lowercase()
    }
}