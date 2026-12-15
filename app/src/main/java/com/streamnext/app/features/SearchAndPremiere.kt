package com.streamnext.app.features

import com.streamnext.app.data.model.CatalogMediaItem
import java.util.Calendar
import java.util.Locale

/**
 * 6A — Inferencia de idioma/calidad de un ítem del catálogo desde los
 * campos disponibles (título, sinopsis, qualityHint, categoría, fuente).
 *
 * El catálogo no trae campo de idioma, así que la inferencia es heurística
 * por palabras clave típicas de las fuentes en español (LATAM, castellano,
 * dual, subtitulado…).
 */
enum class CatalogLanguageHint(val label: String, val blood: String) {
    LATINO("Español latino", "latino"),
    CASTELLANO("Castellano", "castellano"),
    DUAL("Audio dual", "dual"),
    SUBTITULADO("Subtitulado", "sub"),
    INGLES("Inglés", "en"),
    UNKNOWN("Sin clasificar", "und")
}

object SearchFilterLogic {

    private val latinoKeys = listOf("latino", "latina", "espanol latino", "español latino", "audio latino")
    private val castellanoKeys = listOf("castellano", "castellana", "español de españa", "voces de españa")
    private val dualKeys = listOf("dual", "doble audio", "audio dual", "latino/ingles", "latino-ingles")
    private val subKeys = listOf("subtitulado", "subtítulos", "subtitulos", "subtitulada", " con subs")
    private val englishKeys = listOf("english", "inglés", "ingles", "vo ", "versión original", "version original")

    fun haystack(item: CatalogMediaItem): String =
        listOf(item.title, item.synopsis, item.qualityHint, item.category, item.sourceName, item.year)
            .joinToString(" ")
            .lowercase(Locale.ROOT)

    fun inferLanguage(item: CatalogMediaItem): CatalogLanguageHint {
        val h = haystack(item)
        return when {
            dualKeys.any { it in h } -> CatalogLanguageHint.DUAL
            latinoKeys.any { it in h } -> CatalogLanguageHint.LATINO
            castellanoKeys.any { it in h } -> CatalogLanguageHint.CASTELLANO
            subKeys.any { it in h } -> CatalogLanguageHint.SUBTITULADO
            englishKeys.any { it in h } -> CatalogLanguageHint.INGLES
            else -> CatalogLanguageHint.UNKNOWN
        }
    }

    /** Altura mínima inferida de qualityHint/título: 1080, 720, 480 o 0 (desconocida). */
    fun inferHeight(item: CatalogMediaItem): Int {
        val h = haystack(item)
        return when {
            "2160" in h || "4k" in h -> 2160
            "1080" in h || "full hd" in h || "fhd" in h -> 1080
            "720" in h || "hd " in h || h.trimEnd().endsWith("hd") -> 720
            "480" in h || "sd " in h -> 480
            else -> 0
        }
    }

    fun inferYear(item: CatalogMediaItem): Int =
        Regex("""(19|20)\d{2}""").find(item.year)?.value?.toIntOrNull() ?: 0

    /**
     * @param languageFilter ALL / LATINO / CASTELLANO / SUBTITULADO / INGLES
     * Nota: "LATINO" incluye DUAL (suele traer audio latino).
     */
    fun matchesLanguage(item: CatalogMediaItem, languageFilter: String): Boolean {
        if (languageFilter.equals("ALL", ignoreCase = true)) return true
        val hint = inferLanguage(item)
        return when (languageFilter.uppercase(Locale.ROOT)) {
            "LATINO" -> hint == CatalogLanguageHint.LATINO || hint == CatalogLanguageHint.DUAL
            "CASTELLANO" -> hint == CatalogLanguageHint.CASTELLANO
            "SUBTITULADO" -> hint == CatalogLanguageHint.SUBTITULADO
            "INGLES" -> hint == CatalogLanguageHint.INGLES
            else -> true
        }
    }

    /**
     * Si el idioma es desconocido, no se descarta en LATINO/Ca/CASTELLANO:
     * prioriza mostrar (el orden lo da el caller), porque la mayoría de
     * fuentes ya son en español y la heurística es imperfecta.
     */
    fun matchesMinQuality(item: CatalogMediaItem, minQuality: String): Boolean {
        val min = minQuality.toIntOrNull() ?: return true
        if (min <= 0) return true
        val h = inferHeight(item)
        return h == 0 || h >= min
    }

    /** Puntaje para ordenar "español latino primero" dentro de los resultados. */
    fun languagePriority(item: CatalogMediaItem): Int = when (inferLanguage(item)) {
        CatalogLanguageHint.LATINO -> 0
        CatalogLanguageHint.DUAL -> 1
        CatalogLanguageHint.CASTELLANO -> 2
        CatalogLanguageHint.SUBTITULADO -> 3
        CatalogLanguageHint.UNKNOWN -> 4
        CatalogLanguageHint.INGLES -> 5
    }

    fun applySearchFilters(
        items: List<CatalogMediaItem>,
        languageFilter: String,
        minQuality: String,
        latinoFirst: Boolean = true
    ): List<CatalogMediaItem> {
        val filtered = items.filter { item ->
            matchesLanguage(item, languageFilter) && matchesMinQuality(item, minQuality)
        }
        return if (latinoFirst) {
            filtered.sortedWith(
                compareBy<CatalogMediaItem> { languagePriority(it) }
                    .thenByDescending { inferHeight(it) }
            )
        } else filtered
    }
}

/**
 * Cartelera de estrenos: ítems del año en curso y del anterior, ordenados
 * por año (desc) y con títulos repetidos eliminados. Basado en `year`
 * porque el catálogo no expone fecha de publicación.
 */
object PremiereLogic {

    fun currentYear(): Int = Calendar.getInstance().get(Calendar.YEAR)

    fun isPremiere(item: CatalogMediaItem, thisYear: Int = currentYear()): Boolean {
        val y = SearchFilterLogic.inferYear(item)
        return y >= thisYear - 1
    }

    fun selectPremieres(
        items: List<CatalogMediaItem>,
        limit: Int = 24,
        thisYear: Int = currentYear()
    ): List<CatalogMediaItem> =
        items
            .filter { isPremiere(it, thisYear) }
            .distinctBy { it.detailUrl.ifBlank { it.title.lowercase(Locale.ROOT) } }
            .sortedWith(
                compareByDescending<CatalogMediaItem> { SearchFilterLogic.inferYear(it) }
                    .thenByDescending { SearchFilterLogic.inferHeight(it) }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
            .take(limit)
}
