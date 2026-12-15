package com.streamnext.app.data.extractor

import com.streamnext.app.player.ResolutionBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests de la política de pre-resolución (Fase 2 del plan).
 *
 * El objetivo: que cuando el usuario toque un servidor, ya esté resuelto.
 * Estos tests fijan los límites para que el prewarm nunca robe tiempo ni datos
 * a la resolución que el usuario sí está esperando.
 */
class StreamWarmupPlannerTest {

    private fun ctx(
        lowEnd: Boolean = false,
        wifi: Boolean = true,
        dataSaver: Boolean = false,
        enabled: Boolean = true
    ) = StreamWarmupPlanner.WarmupContext(lowEnd, wifi, dataSaver, enabled)

    private fun cand(url: String, priority: Int) =
        StreamWarmupPlanner.WarmupCandidate(url, priority)

    private val candidates = listOf(
        cand("https://a.test/embed/1", 90),
        cand("https://b.test/embed/2", 70),
        cand("https://c.test/embed/3", 50),
        cand("https://d.test/embed/4", 30)
    )

    // ---------- límite de datos ----------

    @Test
    fun `no prewarm on mobile data with saver on`() {
        val c = ctx(wifi = false, dataSaver = true)
        assertFalse(c.canPrewarm)
        assertTrue(StreamWarmupPlanner.selectForWarmup(candidates, c).isEmpty())
    }

    @Test
    fun `prewarm allowed on mobile data without saver`() {
        val c = ctx(wifi = false, dataSaver = false)
        assertTrue(c.canPrewarm)
        assertEquals(3, StreamWarmupPlanner.selectForWarmup(candidates, c).size)
    }

    @Test
    fun `user can disable warmup entirely`() {
        assertFalse(ctx(enabled = false).canPrewarm)
        assertTrue(StreamWarmupPlanner.selectForWarmup(candidates, ctx(enabled = false)).isEmpty())
    }

    // ---------- cuántos ----------

    @Test
    fun `low-end warms only one server`() {
        assertEquals(1, StreamWarmupPlanner.selectForWarmup(candidates, ctx(lowEnd = true)).size)
    }

    @Test
    fun `normal device warms up to three`() {
        assertEquals(3, StreamWarmupPlanner.selectForWarmup(candidates, ctx()).size)
    }

    @Test
    fun `warmup picks the highest priority first`() {
        val chosen = StreamWarmupPlanner.selectForWarmup(candidates, ctx())
        assertEquals(90, chosen.first().priority)
        assertEquals(70, chosen[1].priority)
        assertEquals(50, chosen[2].priority)
    }

    @Test
    fun `one candidate per host`() {
        val dupes = listOf(
            cand("https://mismo.test/e1", 99),
            cand("https://mismo.test/e2", 98),
            cand("https://otro.test/e3", 97)
        )
        val chosen = StreamWarmupPlanner.selectForWarmup(dupes, ctx(lowEnd = false))
        // Bajo el límite de 3 cabrían los tres, pero dos son del mismo host.
        assertEquals(2, chosen.size)
        assertTrue(chosen.any { it.url.contains("mismo.test") })
        assertTrue(chosen.any { it.url.contains("otro.test") })
    }

    @Test
    fun `empty candidate list warms nothing`() {
        assertTrue(StreamWarmupPlanner.selectForWarmup(emptyList(), ctx()).isEmpty())
    }

    // ---------- presupuesto ----------

    @Test
    fun `warmup never takes more than a share of the budget`() {
        val total = 20_000L
        // Gama baja: 25% = 5 s; normal: 40% = 8 s. Nunca más de la mitad.
        assertEquals(5_000L, StreamWarmupPlanner.warmupBudgetShare(total, isLowEnd = true))
        assertEquals(8_000L, StreamWarmupPlanner.warmupBudgetShare(total, isLowEnd = false))
        assertTrue(StreamWarmupPlanner.warmupBudgetShare(total, false) * 2 <= total)
    }

    @Test
    fun `warmup budget has a floor and a ceiling for zero`() {
        assertTrue(StreamWarmupPlanner.warmupBudgetShare(1_000L, false) >= 600L)
        assertEquals(0L, StreamWarmupPlanner.warmupBudgetShare(0L, false))
    }

    @Test
    fun `warmup only starts when at least half the budget is left`() {
        val now = 10_000L
        // Recién empezado (t=0): sobra todo el presupuesto → toca.
        val fresh = ResolutionBudget(startedAtMs = now, totalMs = 20_000L)
        assertTrue(StreamWarmupPlanner.shouldStartWarmup(fresh, ctx(), nowMs = now))
        // Casi agotado (quedan 2 s de 20) → no compensa.
        val late = ResolutionBudget(startedAtMs = now - 18_000L, totalMs = 20_000L)
        assertFalse(StreamWarmupPlanner.shouldStartWarmup(late, ctx(), nowMs = now))
        // Y si el usuario lo desactivó, nunca.
        assertFalse(StreamWarmupPlanner.shouldStartWarmup(fresh, ctx(enabled = false), nowMs = now))
    }
}