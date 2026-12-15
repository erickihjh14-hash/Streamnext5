package com.streamnext.app.player

/**
 * Presupuesto GLOBAL de resolución de streams (valores puros, testeables).
 *
 * Diagnóstico del problema real: "la reproducción se queda en spinner infinito".
 * No era el reproductor — cada fase de la extracción tenía su propio timeout
 * razonable, pero la SUMA no tenía techo:
 *
 *   - `collectProviderSpecificServers` encadena resolutores específicos por
 *     sitio (Cuevana FastAPI, SoloLatino con CSRF+PoW, DooPlay, FlixLatam...)
 *     y en el caso peor llega a descargar 6 iframes en paralelo, cada uno con
 *     `callTimeout` de 12 s. Sin techo global, eso solo ya se come el margen.
 *   - La carrera de embeds (`unwrapEmbedRecursive`) corta su espera a ~4,8 s
 *     pero las corrutinas hijas siguen vivas hasta su propio timeout.
 *   - `verifyAndFilterPlayableStreams` añade ~1,75 s de sondeo.
 *
 * Resultado medido: 15-30 s reales por título, y en sitios con anti-bot que
 * responden lento, el usuario ve un spinner que nunca termina.
 *
 * Este presupuesto es el techo duro compartido por TODAS las fases: cada una
 * consume solo lo que le queda, y cuando se agota la resolución devuelve lo
 * que tenga (o "sin servidores") en vez de seguir colgada.
 */
data class ResolutionBudget(
    val startedAtMs: Long,
    val totalMs: Long
) {
    /** Tiempo consumido. */
    fun elapsedMs(nowMs: Long = System.currentTimeMillis()): Long = nowMs - startedAtMs

    /** Tiempo que le queda a la resolución completa (nunca negativo). */
    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        (totalMs - elapsedMs(nowMs)).coerceAtLeast(0L)

    /** true cuando ya no queda margen: toda fase nueva debe cortar. */
    fun isExhausted(nowMs: Long = System.currentTimeMillis()): Boolean = remainingMs(nowMs) <= 0L

    /**
     * true cuando queda tan poco que ni siquiera merece lanzar una petición de
     * red nueva (se quemaría el presupuesto sin dar tiempo a usarla).
     */
    fun isTooLateForNewRequest(nowMs: Long = System.currentTimeMillis()): Boolean =
        remainingMs(nowMs) < MIN_RESERVED_MS

    /** Fase visible para la UI: qué le decimos al usuario mientras espera. */
    fun phase(nowMs: Long = System.currentTimeMillis()): ResolutionPhase {
        val ratio = if (totalMs <= 0L) 1.0 else elapsedMs(nowMs).toDouble() / totalMs.toDouble()
        return when {
            ratio < 0.45 -> ResolutionPhase.SEARCHING
            ratio < 0.80 -> ResolutionPhase.RETRYING
            else -> ResolutionPhase.FALLING_BACK
        }
    }

    companion object {
        /** Margen mínimo que se reserva para poder usar una respuesta recibida. */
        const val MIN_RESERVED_MS = 600L

        /** Techo normal de resolución: por encima ya es "no responde". */
        const val DEFAULT_TOTAL_MS = 40_000L

        /** Techo en gama baja: el hardware lento no puede permitirse más. */
        const val LOW_END_TOTAL_MS = 25_000L

        /** Arranca un presupuesto nuevo para el dispositivo indicado. */
        fun forDevice(isLowEnd: Boolean, nowMs: Long = System.currentTimeMillis()): ResolutionBudget =
            ResolutionBudget(nowMs, if (isLowEnd) LOW_END_TOTAL_MS else DEFAULT_TOTAL_MS)

        /** Trocea el tiempo restante entre N tareas paralelas, con un suelo. */
        fun shareFor(remainingMs: Long, tasks: Int, minPerTaskMs: Long): Long {
            if (tasks <= 0) return 0L
            val perTask = remainingMs / tasks
            return minPerTaskMs.coerceAtLeast(perTask)
        }
    }
}

/** Fases del presupuesto, con la etiqueta que se muestra en la UI. */
enum class ResolutionPhase(val label: String, val isUrgent: Boolean) {
    /** Recién empezado: se ven servidores normales. */
    SEARCHING("Buscando servidores", false),

    /** Queda poco: se está reintentando alternativas. */
    RETRYING("Reintentando alternativas", true),

    /** A punto de agotarse: cayendo a las opciones de respaldo. */
    FALLING_BACK("Últimas opciones", true)
}