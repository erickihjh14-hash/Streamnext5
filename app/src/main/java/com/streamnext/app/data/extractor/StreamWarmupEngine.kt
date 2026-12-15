package com.streamnext.app.data.extractor

import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.player.ResolutionBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Motor de pre-resolución: **conecta la política al flujo real** (objetivo (a)).
 *
 * Problema que resuelve: cuando el usuario toca un servidor, la app resuelve el
 * stream en ese momento (10-20 s la primera vez). [StreamWarmupPlanner] decide
 * *qué* merece resolverse por adelantado; este motor es quien **lo lanza** y
 * guarda el resultado en la caché persistente, para que cuando el usuario toque
 * ya esté resuelto y la reproducción sea inmediata.
 *
 * Está desacoplado a propósito (resolver y caché entran por lambdas) para poder
 * testearlo sin red, sin Android y sin SharedPreferences.
 */
class StreamWarmupEngine(
    /** Resuelve un embed a streams reales. En producción, el extractor. */
    private val resolver: suspend (embedUrl: String, refererUrl: String) -> List<ExtractedStream>,
    /** Lectura de la caché persistente (para no recalantar lo ya caliente). */
    private val cacheGet: (String) -> List<ExtractedStream>,
    /** Escritura en la caché persistente. */
    private val cachePut: (String, List<ExtractedStream>) -> Unit
) {

    /**
     * Precalienta de forma secuencial y **bloqueante** (para tests y para llamadas
     * controladas). Devuelve cuántos candidatos se resolvieron y guardaron.
     */
    suspend fun warmupBlocking(
        candidates: List<StreamWarmupPlanner.WarmupCandidate>,
        refererUrl: String,
        budget: ResolutionBudget,
        context: StreamWarmupPlanner.WarmupContext,
        nowMs: Long = System.currentTimeMillis()
    ): Int = warmupInternal(candidates, refererUrl, budget, context, nowMs)

    /**
     * Precalienta **en segundo plano**: lanza las resoluciones en [scope] y vuelve
     * inmediatamente. El usuario nunca espera por esto.
     *
     * @return cuántos se lanzaron (0 si la política dijo que no toca).
     */
    fun warmupInBackground(
        scope: CoroutineScope,
        candidates: List<StreamWarmupPlanner.WarmupCandidate>,
        refererUrl: String,
        budget: ResolutionBudget,
        context: StreamWarmupPlanner.WarmupContext,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val selection = selectWarmup(candidates, budget, context, nowMs) ?: return 0
        if (selection.needsBackgroundLaunch) {
            // COMPUERTA GLOBAL: un solo prewarm en todo el proceso. Sin esto,
            // cada título abierto lanzaba el suyo (scope por instancia, jamás
            // cancelado) y se acumulaban resoluciones en segundo plano
            // compitiendo por red/hilos justo cuando el usuario tocaba play.
            if (!warmupGate.tryLock()) return 0
            scope.launch {
                try {
                    warmupInternal(candidates, refererUrl, budget, context, nowMs)
                } finally {
                    warmupGate.unlock()
                }
            }
        }
        return selection.launchedCount
    }

    private companion object {
        /** Semáforo de proceso: máximo UN prewarm en segundo plano a la vez. */
        val warmupGate = Mutex()
    }

    private data class Selection(val launchedCount: Int, val needsBackgroundLaunch: Boolean)

    private fun selectWarmup(
        candidates: List<StreamWarmupPlanner.WarmupCandidate>,
        budget: ResolutionBudget,
        context: StreamWarmupPlanner.WarmupContext,
        nowMs: Long
    ): Selection? {
        if (!StreamWarmupPlanner.shouldStartWarmup(budget, context, nowMs)) return null
        val chosen = StreamWarmupPlanner.selectForWarmup(candidates, context)
        if (chosen.isEmpty()) return Selection(0, false)
        return Selection(chosen.size, true)
    }

    private suspend fun warmupInternal(
        candidates: List<StreamWarmupPlanner.WarmupCandidate>,
        refererUrl: String,
        budget: ResolutionBudget,
        context: StreamWarmupPlanner.WarmupContext,
        nowMs: Long
    ): Int {
        if (!StreamWarmupPlanner.shouldStartWarmup(budget, context, nowMs)) return 0
        val chosen = StreamWarmupPlanner.selectForWarmup(candidates, context)
        if (chosen.isEmpty()) return 0

        var warmed = 0
        // Techo propio del precalentado: nunca más de la cuarta/tercera parte del
        // presupuesto global, con suelo. Lo que el usuario espera manda.
        val warmupCeilingMs = StreamWarmupPlanner.warmupBudgetShare(budget.totalMs, context.isLowEnd)

        for (candidate in chosen) {
            // Ya resuelto antes: no se gasta nada.
            if (cacheGet(candidate.url).isNotEmpty()) continue
            val streams = runCatching {
                withTimeoutOrNull(warmupCeilingMs) { resolver(candidate.url, refererUrl) }
            }.getOrNull()
            if (!streams.isNullOrEmpty()) {
                cachePut(candidate.url, streams)
                warmed++
            }
        }
        return warmed
    }

    /** Cancela los trabajos en curso de forma explícita (al salir de la pantalla). */
    fun cancelAll(jobs: List<Job>) {
        jobs.forEach { it.cancel() }
    }
}