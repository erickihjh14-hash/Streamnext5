package com.streamnext.app.data.extractor

import com.streamnext.app.player.ResolutionBudget

/**
 * Política de pre-resolución (Fase 2 del plan).
 *
 * Problema que resuelve: cuando el usuario toca un servidor, la app resuelve el
 * stream EN ESE MOMENTO (10-20 s la primera vez). La caché persistente (90 min)
 * hace que la segunda vez sea instantánea, pero la primera siempre es lenta.
 *
 * La solución es resolver **por adelantado**, mientras el usuario todavía está
 * mirando el catálogo o la pantalla de detalle: para cuando toque, ya está en
 * caché y la reproducción es inmediata.
 *
 * Esta clase decide **qué merece la pena resolver por adelantado y con qué
 * presupuesto**, sin tocar la red: es pura y testeable. Quien la use (la
 * pantalla de detalle / el catálogo) lanza las resoluciones reales.
 */
object StreamWarmupPlanner {

    /** Contexto del dispositivo para decidir si se puede gastar red. */
    data class WarmupContext(
        val isLowEnd: Boolean = false,
        val isWifi: Boolean = true,
        val isDataSaver: Boolean = false,
        /** El usuario puede desactivar el prewarm por completo. */
        val warmupEnabled: Boolean = true
    ) {
        /**
         * Solo se precalienta en WiFi salvo que el usuario lo fuerce. En datos
         * móviles el prewarm quedaría batería y datos sin permiso explícito.
         */
        val canPrewarm: Boolean
            get() = warmupEnabled && (isWifi || !isDataSaver)
    }

    /** Un servidor candidato a resolver por adelantado. */
    data class WarmupCandidate(
        val url: String,
        /** Puntuación de prioridad ya calculada por el ranking (mayor = mejor). */
        val priority: Int
    )

    /**
     * Elige los candidatos a precalentar.
     *
     * Reglas:
     * - Sin permiso (datos + ahorro, o desactivado) → ninguno.
     * - Gama baja → 1 solo (no se puede permitir más sin quitar fluidez).
     * - Resto → 3: el primero ya está prácticamente garantizado, y los otros dos
     *   cubren si el primero falla.
     * - Uno por host distinto como máximo: no gastar ancho de banda en el mismo
     *   sitio dos veces.
     */
    fun selectForWarmup(
        candidates: List<WarmupCandidate>,
        context: WarmupContext,
        maxCandidates: Int = if (context.isLowEnd) 1 else 3
    ): List<WarmupCandidate> {
        if (!context.canPrewarm) return emptyList()
        if (candidates.isEmpty()) return emptyList()
        val limit = maxCandidates.coerceAtLeast(0)
        if (limit == 0) return emptyList()
        val chosen = LinkedHashSet<String>()
        val out = mutableListOf<WarmupCandidate>()
        candidates
            .sortedByDescending { it.priority }
            .forEach { c ->
                if (out.size >= limit) return@forEach
                val host = SourceRecipeMath.canonicalHost(c.url)
                // Un host por candidato: precalentar dos servidores del mismo
                // sitio no aporta nada y gasta el doble.
                if (chosen.add(host)) out.add(c)
            }
        return out
    }

    /**
     * Presupuesto que se le puede dedicar al precalentado sin robarle tiempo a
     * la resolución que el usuario sí está esperando. Nunca más de la mitad del
     * presupuesto global: el usuario manda.
     */
    fun warmupBudgetShare(totalMs: Long, isLowEnd: Boolean): Long {
        if (totalMs <= 0L) return 0L
        val share = if (isLowEnd) 0.25 else 0.40
        return (totalMs * share).toLong().coerceAtLeast(600L)
    }

    /**
     * ¿Toca ya lanzar el precalentado? Se lanza cuando la resolución normal ha
     * terminado y sobra presupuesto, para no competir con lo que el usuario
     * está esperando.
     *
     * @param nowMs reloj inyectable (por defecto el real) para poder testearlo.
     */
    fun shouldStartWarmup(
        budget: ResolutionBudget,
        context: WarmupContext,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!context.canPrewarm) return false
        // Con menos de la mitad del presupuesto ya no compensa: se acabaría antes
        // de servir para nada.
        return budget.remainingMs(nowMs) >= budget.totalMs / 2
    }
}