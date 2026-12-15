package com.streamnext.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del bus de señal en vivo (A3 del plan).
 *
 * El objetivo: que la UI pueda decir por qué espera en vez de mostrar un spinner
 * mudo durante 15-30 s.
 */
class StreamResolutionBusTest {

    @Test
    fun `begin resets to a fresh searching state`() {
        StreamResolutionBus.reset()
        StreamResolutionBus.progress(serversDiscovered = 9, serversResolved = 4, note = "vieja")
        StreamResolutionBus.begin(budgetRemainingMs = 8_000L)

        val s = StreamResolutionBus.state.value
        assertEquals(ResolutionPhase.SEARCHING, s.phase)
        assertEquals(0, s.serversDiscovered)
        assertEquals(0, s.serversResolved)
        assertEquals("", s.note)
        assertEquals(8_000L, s.budgetRemainingMs)
    }

    @Test
    fun `advance changes phase and note but keeps counters`() {
        StreamResolutionBus.reset()
        StreamResolutionBus.begin()
        StreamResolutionBus.progress(serversDiscovered = 5, serversResolved = 1)

        StreamResolutionBus.advance(
            phase = ResolutionPhase.FALLING_BACK,
            budgetRemainingMs = 1_200L,
            note = "Sitio con protección anti-bot"
        )

        val s = StreamResolutionBus.state.value
        assertEquals(ResolutionPhase.FALLING_BACK, s.phase)
        assertEquals("Sitio con protección anti-bot", s.note)
        assertEquals(1_200L, s.budgetRemainingMs)
        assertEquals(5, s.serversDiscovered)
        assertEquals(1, s.serversResolved)
    }

    @Test
    fun `progress ignores negative sentinels`() {
        StreamResolutionBus.reset()
        StreamResolutionBus.begin()
        StreamResolutionBus.progress(serversDiscovered = 7, serversResolved = 3)
        // -1 = "no toques este campo"
        StreamResolutionBus.progress(serversDiscovered = -1, serversResolved = 6)

        val s = StreamResolutionBus.state.value
        assertEquals(7, s.serversDiscovered)
        assertEquals(6, s.serversResolved)
    }

    @Test
    fun `statusLabelOrNull appends the note`() {
        StreamResolutionBus.reset()
        // Recién reseteado: no hay resolución en curso, no se muestra nada.
        assertNull(StreamResolutionBus.state.value.statusLabelOrNull())

        StreamResolutionBus.begin()
        // Sin nota: solo la fase.
        assertEquals("Buscando servidores", StreamResolutionBus.state.value.statusLabelOrNull())

        StreamResolutionBus.advance(ResolutionPhase.RETRYING, 4_000L, note = "espejo 2/3")
        assertEquals(
            "Reintentando alternativas · espejo 2/3",
            StreamResolutionBus.state.value.statusLabelOrNull()
        )
    }

    @Test
    fun `reset returns to the idle default`() {
        StreamResolutionBus.reset()
        StreamResolutionBus.begin()
        StreamResolutionBus.advance(ResolutionPhase.FALLING_BACK, 500L, "x")
        StreamResolutionBus.reset()

        val s = StreamResolutionBus.state.value
        assertEquals(ResolutionPhase.SEARCHING, s.phase)
        assertEquals(0, s.serversDiscovered)
        assertEquals(0, s.serversResolved)
        assertEquals("", s.note)
        assertFalse(s.isWaiting)
        assertNull(s.statusLabelOrNull())
    }

    @Test
    fun `isWaiting is false once a stream is resolved`() {
        StreamResolutionBus.reset()
        StreamResolutionBus.begin()
        assertTrue(StreamResolutionBus.state.value.isWaiting)
        StreamResolutionBus.progress(serversDiscovered = 4, serversResolved = 1)
        assertFalse(StreamResolutionBus.state.value.isWaiting)
    }
}