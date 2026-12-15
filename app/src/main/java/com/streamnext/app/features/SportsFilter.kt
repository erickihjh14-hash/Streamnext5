package com.streamnext.app.features

/**
 * Detección de contenido deportivo (función 10).
 *
 * Puro y testeable: decide si un título/categoría es deporte para poder
 * ofrecer una sección "Deportes en vivo" sin depender de que la fuente etiquete
 * bien sus canales.
 */
object SportsFilter {

    private val KEYWORDS = listOf(
        "deporte", "deportes", "deportivo", "deportiva",
        "sport", "sports",
        "futbol", "fútbol", "soccer", "futbolero",
        "nfl", "nba", "mlb", "nhl",
        "champions", "liga mx", "liga mx",
        "boxeo", "box", "ufc", "mma", "pelea",
        "tenis", "wimbledon",
        "formula 1", "formula1", "f1", "motogp", "automovilismo", "rally",
        "beisbol", "béisbol", "softbol",
        "volley", "voley", "voleibol", "baloncesto", "basquet",
        "ciclismo", "atletismo", "rugby", "golf", "natacion", "natación",
        "olimpiada", "juegos olimpicos", "juegos olímpicos",
        "mundial", "copa america", "eurocopa", "liga de campeones"
    )

    /** Texto normalizado (minúsculas, sin acentos, espacios recortados). */
    fun normalize(raw: String?): String {
        val text = raw?.trim()?.lowercase() ?: return ""
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                'á' -> sb.append('a')
                'é' -> sb.append('e')
                'í' -> sb.append('i')
                'ó' -> sb.append('o')
                'ú' -> sb.append('u')
                'ü' -> sb.append('u')
                'ñ' -> sb.append('n')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * ¿ Es deporte ? Acepta el texto de categoría o del título.
     * "mundial" es ambiguo (p. ej. "Mundial de la Nada"), así que solo cuenta
     * si viene acompañado de otra palabra deportiva o de canal/en vivo.
     */
    fun isSports(raw: String?): Boolean {
        val text = normalize(raw)
        if (text.isBlank()) return false
        if (text.any { it.isDigit() }) {
            // Evita falsos positivos con años sueltos: "Deportes 2026" sí pasa
            // por las palabras clave igual.
        }
        val matched = KEYWORDS.filter { text.contains(it) }
        if (matched.isEmpty()) return false
        if (matched.none { it == "mundial" }) return true
        // Caso "mundial": exigir otra señal deportiva.
        return matched.any { it != "mundial" } ||
            text.contains("canal") ||
            text.contains("vivo") ||
            text.contains("tv")
    }

    /** Filtro para listas: deportes primero si la categoría no sirve. */
    fun <T> filterSports(items: List<T>, textOf: (T) -> String?): List<T> =
        items.filter { isSports(textOf(it)) }
}