package com.streamnext.app.data.extractor

/**
 * Decide si una fuente puede usar el "fast path" de WordPress/wp-api (A1.1 del plan).
 *
 * Contexto del problema real: PoseidonHD2 tarda mucho más de lo esperado. La
 * causa NO es la red, es de código: el resolvedor rápido
 * (`resolveCuevanaFastApiServers`, 2 peticiones API que devuelven todos los
 * embeds de golpe) estaba condicionado a `host.contains("cuevana")`. Poseidor
 * corre el **mismo stack de tema cinematográfico WordPress**, pero su dominio
 * no contiene "cuevana", así que caía al camino lento: descender por HTML nivel
 * por nivel hasta 4 profundidades, cada una con su fetch y a veces prueba de
 * trabajo.
 *
 * En vez de adivinar por nombre, la decisión es explícita y doble:
 *  1. el host pertenece a una familia conocida que comparte el stack, o
 *  2. el propio HTML de la página hace referencia a `/wp-api/v1`.
 *
 * Es pura (sin red, sin Android) para poder testearla.
 */
object FastApiHostFamily {

    /** Familias de host que comparten el stack WordPress de tema de cine. */
    val WP_API_HOST_TOKENS: List<String> = listOf(
        "cuevana",
        "poseidon",
        "poseidonhd2",
        "pelispedia",
        "seriesflix",
        "cinecalidad",
        "verpeliculas",
        "gnula"
    )

    /** Firma en el HTML/=peticiones de que el sitio expone `/wp-api/v1`. */
    const val WP_API_SIGNATURE = "/wp-api/v1"

    /**
     * ¿Puede esta fuente intentar el fast path?
     *
     * @param host host normalizado en minúsculas, sin esquema ni `www.`
     * @param rawHtml HTML de la página (puede estar vacío si no se pudo bajar)
     */
    fun canUseFastApi(host: String, rawHtml: String): Boolean {
        val h = host.lowercase().substringAfter("://").substringBefore('/').removePrefix("www.")
        if (h.isBlank()) return false
        if (WP_API_HOST_TOKENS.any { h.contains(it) }) return true
        // El HTML delata el API aunque el host no esté en la lista.
        return rawHtml.contains(WP_API_SIGNATURE)
    }

    /**
     * Motivo legible para la telemetría/señal en vivo (por qué se eligió camino).
     */
    fun reasonFor(host: String, rawHtml: String): String {
        val h = host.lowercase().substringAfter("://").substringBefore('/').removePrefix("www.")
        return when {
            h.isBlank() -> "host desconocido"
            WP_API_HOST_TOKENS.any { h.contains(it) } -> "familia WordPress conocida ($h)"
            rawHtml.contains(WP_API_SIGNATURE) -> "el HTML expone $WP_API_SIGNATURE"
            else -> "sin fast path disponible"
        }
    }
}