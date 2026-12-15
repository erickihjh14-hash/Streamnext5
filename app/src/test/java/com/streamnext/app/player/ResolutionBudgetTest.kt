package com.streamnext.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del presupuesto global de resolución (A1 del plan).
 *
 * Cubren el fallo real: sin techo compartido, la suma de fases dejaba la
 * búsqueda colgada 15-30 s. Con él, cada fase consume solo lo que le queda.
 */
class ResolutionBudgetTest {

    @Test
    fun `remaining equals total at start`() {
        val budget = ResolutionBudget(startedAtMs = 1_000L, totalMs = 20_000L)
        assertEquals(20_000L, budget.remainingMs(nowMs = 1_000L))
        assertEquals(0L, budget.elapsedMs(nowMs = 1_000L))
    }

    @Test
    fun `remaining decreases as time passes`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)
        assertEquals(19_000L, budget.remainingMs(nowMs = 1_000L))
        assertEquals(5_000L, budget.remainingMs(nowMs = 15_000L))
    }

    @Test
    fun `remaining never goes negative`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)
        assertEquals(0L, budget.remainingMs(nowMs = 99_999L))
    }

    @Test
    fun `exhausted exactly when total elapses`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)
        assertFalse(budget.isExhausted(nowMs = 19_999L))
        assertTrue(budget.isExhausted(nowMs = 20_000L))
        assertTrue(budget.isExhausted(nowMs = 45_000L))
    }

    @Test
    fun `tooLateForNewRequest reserves the minimum`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)
        // Quedan 601 ms: todavía se puede lanzar una petición rápida.
        assertFalse(budget.isTooLateForNewRequest(nowMs = 19_399L))
        // Quedan 599 ms: quemaría el margen sin dar tiempo a usar la respuesta.
        assertTrue(budget.isTooLateForNewRequest(nowMs = 19_401L))
    }

    @Test
    fun `phase walks searching retrying fallingBack`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)
        assertEquals(ResolutionPhase.SEARCHING, budget.phase(nowMs = 1_000L))      // 5%
        assertEquals(ResolutionPhase.SEARCHING, budget.phase(nowMs = 8_999L))      // 45%
        assertEquals(ResolutionPhase.RETRYING, budget.phase(nowMs = 9_000L))       // 45%
        assertEquals(ResolutionPhase.RETRYING, budget.phase(nowMs = 15_999L))     // 80%
        assertEquals(ResolutionPhase.FALLING_BACK, budget.phase(nowMs = 16_000L)) // 80%
    }

    @Test
    fun `forDevice gives low-end a tighter ceiling`() {
        val normal = ResolutionBudget.forDevice(isLowEnd = false, nowMs = 0L)
        val lowEnd = ResolutionBudget.forDevice(isLowEnd = true, nowMs = 0L)
        assertTrue("low-end debe ser más estricto", lowEnd.totalMs < normal.totalMs)
        assertEquals(ResolutionBudget.DEFAULT_TOTAL_MS, normal.totalMs)
        assertEquals(ResolutionBudget.LOW_END_TOTAL_MS, lowEnd.totalMs)
    }

    @Test
    fun `shareFor divides remaining with a floor`() {
        // 10 s entre 4 tareas -> 2,5 s cada una.
        assertEquals(2_500L, ResolutionBudget.shareFor(10_000L, 4, minPerTaskMs = 500L))
        // Poco tiempo entre muchas tareas: manda el suelo, no la división.
        assertEquals(500L, ResolutionBudget.shareFor(1_200L, 8, minPerTaskMs = 500L))
        // Sin tareas no reparte nada.
        assertEquals(0L, ResolutionBudget.shareFor(5_000L, 0, minPerTaskMs = 500L))
    }

    @Test
    fun `zero total budget is immediately exhausted`() {
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 0L)
        assertTrue(budget.isExhausted(nowMs = 0L))
        assertEquals(ResolutionPhase.FALLING_BACK, budget.phase(nowMs = 0L))
    }
}