package com.streamnext.app.features

/**
 * Detección de episodios nuevos en series seguidas (función 2, lógica pura).
 *
 * Compara el conteo de episodios conocido de una serie con el actual al abrir
 * su detalle: si creció, hay novedad que notificar. Sin Android ni red:
 * testeable tal cual, en el estándar del proyecto.
 */
object EpisodeUpdateDetector {

    data class Update(
        val seriesKey: String,
        val title: String,
        val previousCount: Int,
        val currentCount: Int
    ) {
        val newEpisodes: Int get() = (currentCount - previousCount).coerceAtLeast(0)
    }

    /**
     * @param known conteos guardados por serie (epochs anteriores)
     * @return actualizaciones reales (creció el conteo), una por serie.
     */
    fun detect(known: Map<String, Int>, current: Map<String, Pair<String, Int>>): List<Update> =
        current.entries.mapNotNull { (key, titleAndCount) ->
            val (title, count) = titleAndCount
            val prev = known[key] ?: return@mapNotNull null
            if (count > prev) Update(key, title, prev, count) else null
        }.sortedByDescending { it.newEpisodes }

    /** Clave estable por serie: URL de detalle normalizada (sin query). */
    fun seriesKey(detailUrl: String, title: String): String {
        val clean = detailUrl.substringBefore('?').trim().lowercase()
        return clean.ifBlank { title.trim().lowercase() }
    }
}
