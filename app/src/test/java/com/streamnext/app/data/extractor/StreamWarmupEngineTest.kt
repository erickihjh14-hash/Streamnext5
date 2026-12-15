package com.streamnext.app.data.extractor

import com.streamnext.app.player.ResolutionPhase
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.player.ResolutionBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del motor de pre-resolución (objetivo (a): conectar la política al flujo).
 *
 * Usa un resolver y una caché FALSOS: nada de red, nada de Android, nada de
 * SharedPreferences. Lo que se verifica es el contrato: qué se resuelve, qué se
 * guarda, y que NUNCA bloquea al usuario.
 */
class StreamWarmupEngineTest {

    private class FakeCache {
        val store = mutableMapOf<String, List<ExtractedStream>>()
        fun get(url: String): List<ExtractedStream> = store[url].orEmpty()
        fun put(url: String, streams: List<ExtractedStream>) { store[url] = streams }
    }

    private fun stream(url: String, direct: Boolean = true) =
        ExtractedStream(label = "s", url = url, isDirectMedia = direct, refererUrl = "https://origen.test")

    private val ctx = StreamWarmupPlanner.WarmupContext(isLowEnd = false, isWifi = true, isDataSaver = false)
    private val lowEnd = StreamWarmupPlanner.WarmupContext(isLowEnd = true, isWifi = true)

    private fun candidates(vararg urls: String) =
        urls.mapIndexed { i, u -> StreamWarmupPlanner.WarmupCandidate(u, 100 - i * 10) }

    // ---------- el buen camino ----------

    @Test
    fun `warms the selection and stores every result in cache`() = runBlocking {
        val cache = FakeCache()
        val resolved = mutableListOf<String>()
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> resolved.add(url); listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        val budget = ResolutionBudget(startedAtMs = 0L, totalMs = 20_000L)

        val warmed = engine.warmupBlocking(candidates(
            "https://a.test/e1", "https://b.test/e2", "https://c.test/e3", "https://d.test/e4"
        ), refererUrl = "https://origen.test", budget = budget, context = ctx, nowMs = 100L)

        // Política: 3 como máximo, el de mayor prioridad primero.
        assertEquals(3, warmed)
        assertEquals(listOf("https://a.test/e1", "https://b.test/e2", "https://c.test/e3"), resolved)
        assertEquals(3, cache.store.size)
        assertTrue(cache.store.containsKey("https://a.test/e1"))
        // Los 3 quedaron disponibles para un toque instantáneo.
        assertTrue(cache.get("https://a.test/e1").isNotEmpty())
    }

    // ---------- no gasta en lo ya resuelto ----------

    @Test
    fun `skips candidates already in cache`() = runBlocking {
        val cache = FakeCache().apply { put("https://a.test/e1", listOf(stream("https://a.test/e1"))) }
        val resolved = mutableListOf<String>()
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> resolved.add(url); listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )

        val warmed = engine.warmupBlocking(
            candidates("https://a.test/e1", "https://b.test/e2", "https://c.test/e3"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = ctx,
            nowMs = 100L
        )
        // El primero ya estaba: se resuelven los otros dos.
        assertEquals(2, warmed)
        assertTrue("https://a.test/e1" !in resolved)
    }

    // ---------- un fallo no ensucia la caché ni rompe el resto ----------

    @Test
    fun `a failing resolver stores nothing and does not stop the rest`() = runBlocking {
        val cache = FakeCache()
        val engine = StreamWarmupEngine(
            resolver = { url, _ ->
                if (url.contains("b.test")) throw IllegalStateException("host caído")
                listOf(stream(url))
            },
            cacheGet = cache::get,
            cachePut = cache::put
        )

        val warmed = engine.warmupBlocking(
            candidates("https://a.test/e1", "https://b.test/e2", "https://c.test/e3"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = ctx,
            nowMs = 100L
        )
        assertEquals(2, warmed)
        assertTrue("el host caído no debe quedar en caché", cache.store.containsKey("https://b.test/e2").not())
        assertTrue(cache.store.containsKey("https://a.test/e1"))
        assertTrue(cache.store.containsKey("https://c.test/e3"))
    }

    // ---------- respeta el permiso de datos del usuario ----------

    @Test
    fun `does nothing when the user forbids warmup`() = runBlocking {
        val cache = FakeCache()
        val resolved = mutableListOf<String>()
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> resolved.add(url); listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        val forbidden = StreamWarmupPlanner.WarmupContext(isWifi = false, isDataSaver = true)

        val warmed = engine.warmupBlocking(
            candidates("https://a.test/e1", "https://b.test/e2"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = forbidden,
            nowMs = 100L
        )
        assertEquals(0, warmed)
        assertTrue(resolved.isEmpty())
        assertTrue(cache.store.isEmpty())
    }

    // ---------- no compite con lo que el usuario espera ----------

    @Test
    fun `does not warm when the budget is nearly spent`() = runBlocking {
        val cache = FakeCache()
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        // Arrancó hace 18 s de 20: queda menos de la mitad → no toca.
        val budget = ResolutionBudget(startedAtMs = 82_000L, totalMs = 20_000L)

        val warmed = engine.warmupBlocking(
            candidates("https://a.test/e1", "https://b.test/e2"),
            refererUrl = "https://origen.test",
            budget = budget,
            context = ctx,
            nowMs = 100_000L
        )
        assertEquals(0, warmed)
        assertTrue(cache.store.isEmpty())
    }

    // ---------- techo de tiempo por candidato ----------

    @Test
    fun `a slow resolver is cut by the warmup ceiling, not forever`() = runBlocking {
        val cache = FakeCache()
        val engine = StreamWarmupEngine(
            // Tarda 9 s, muy por encima del techo de precalentado en low-end
            // (25% de 20 s = 5 s).
            resolver = { url, _ -> delay(9_000); listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )

        val started = System.currentTimeMillis()
        val warmed = engine.warmupBlocking(
            candidates("https://lento.test/e1"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = lowEnd,
            nowMs = 100L
        )
        val elapsed = System.currentTimeMillis() - started

        assertEquals("el candidato lento se corta y no se guarda", 0, warmed)
        assertTrue("debe cortar a los ~5 s, no esperar los 9 s (tardó $elapsed ms)", elapsed < 7_500)
        assertTrue(cache.store.isEmpty())
    }

    // ---------- versión en segundo plano ----------

    @Test
    fun `background warmup decides synchronously and executes in the scope`() = runBlocking {
        val cache = FakeCache()
        var launched = 0
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> launched++; listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        // Dispatchers.Unconfined ejecuta la tarea al momento: permite comprobar
        // que el trabajo REAL se lanzó (no solo la decisión).
        val count = engine.warmupInBackground(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            candidates = candidates("https://a.test/e1", "https://b.test/e2"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = ctx,
            nowMs = 100L
        )
        assertEquals(2, count)      // la decisión se devuelve ya
        assertEquals(2, launched)   // y el trabajo se ejecutó en el scope
        assertEquals(2, cache.store.size)
    }

    @Test
    fun `only one background warmup runs at a time across the process`() = runBlocking {
        // Regresión: cada título lanzaba su prewarm sin límite y se acumulaban
        // compitiendo con la reproducción real. Ahora hay UNA compuerta global.
        val cache = FakeCache()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> release.await(); listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        val first = engine.warmupInBackground(
            scope = scope,
            candidates = candidates("https://a.test/e1"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = ctx,
            nowMs = 100L
        )
        assertEquals(1, first)

        // El primero sigue en curso (suspendido en el resolver): el segundo no entra.
        val second = engine.warmupInBackground(
            scope = scope,
            candidates = candidates("https://b.test/e2"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = ctx,
            nowMs = 100L
        )
        assertEquals(0, second)

        release.complete(Unit)
        assertTrue(cache.store.containsKey("https://a.test/e1"))
    }

    @Test
    fun `background warmup launches nothing when policy says no`() = runBlocking {
        val cache = FakeCache()
        var launched = 0
        val engine = StreamWarmupEngine(
            resolver = { url, _ -> launched++; listOf(stream(url)) },
            cacheGet = cache::get,
            cachePut = cache::put
        )
        val forbidden = StreamWarmupPlanner.WarmupContext(isWifi = false, isDataSaver = true)

        val count = engine.warmupInBackground(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            candidates = candidates("https://a.test/e1"),
            refererUrl = "https://origen.test",
            budget = ResolutionBudget(0L, 20_000L),
            context = forbidden,
            nowMs = 100L
        )
        assertEquals(0, count)
        assertEquals(0, launched)
    }
}