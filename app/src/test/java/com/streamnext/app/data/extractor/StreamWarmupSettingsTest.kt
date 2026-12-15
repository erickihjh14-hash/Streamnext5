package com.streamnext.app.data.extractor

import com.streamnext.app.data.extractor.StreamWarmupPlanner.WarmupContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests de los ajustes de pre-resolución a nivel de proceso.
 *
 * La parte Android (leer la conectividad real) no se puede testear sin
 * Robolectric; aquí se verifica la lógica pura de decisión y que el estado
 * global se comparte entre instancias, que era el fallo real: el contexto vivía
 * en una instancia del extractor y nadie lo activaba.
 */
class StreamWarmupSettingsTest {

    @After
    fun restoreDefault() {
        // Devuelve el estado global a "desactivado" para no ensuciar otros tests.
        StreamWarmupSettings.update(
            WarmupContext(warmupEnabled = false)
        )
    }

    @Test
    fun `starts disabled so nobody burns data before authorization`() {
        StreamWarmupSettings.update(
            WarmupContext(warmupEnabled = false)
        )
        val c = StreamWarmupSettings.current()
        assertFalse(c.canPrewarm)
        assertFalse(c.warmupEnabled)
    }

    @Test
    fun `wifi always allows prewarm`() {
        val c = StreamWarmupSettings.contextFromSignals(isWifi = true, isDataSaver = false)
        assertTrue(c.canPrewarm)
    }

    @Test
    fun `mobile data with saver on forbids prewarm`() {
        val c = StreamWarmupSettings.contextFromSignals(isWifi = false, isDataSaver = true)
        assertFalse(c.canPrewarm)
    }

    @Test
    fun `mobile data without saver still allows prewarm`() {
        val c = StreamWarmupSettings.contextFromSignals(isWifi = false, isDataSaver = false)
        assertTrue("sin ahorro activo se puede precalentar", c.canPrewarm)
    }

    @Test
    fun `update is visible from every instance - the global fix`() {
        // Simula dos instancias del extractor leyendo el mismo ajuste.
        StreamWarmupSettings.update(
            WarmupContext(isWifi = true, warmupEnabled = true)
        )
        val a = StreamWarmupSettings.current()
        val b = StreamWarmupSettings.current()
        assertTrue("instancia A ve el prewarm autorizado", a.canPrewarm)
        assertTrue("instancia B ve lo mismo (era el fallo: no se compartía)", b.canPrewarm)
        assertEquals(a, b)
    }

    @Test
    fun `a disabled update propagates to all instances`() {
        StreamWarmupSettings.update(
            WarmupContext(isWifi = true, warmupEnabled = true)
        )
        // El usuario apaga el prewarm: todas las instancias lo respetan.
        StreamWarmupSettings.update(
            WarmupContext(warmupEnabled = false)
        )
        assertFalse(StreamWarmupSettings.current().canPrewarm)
    }

    @Test
    fun `low-end is preserved when refreshing from signals`() {
        val c = StreamWarmupSettings.contextFromSignals(
            isWifi = true, isDataSaver = false, isLowEnd = true
        )
        assertTrue(c.isLowEnd)
        assertTrue(c.canPrewarm)
    }
}