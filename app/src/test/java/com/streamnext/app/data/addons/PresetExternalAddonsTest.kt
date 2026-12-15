package com.streamnext.app.data.addons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetExternalAddonsTest {

    @Test
    fun presets_sonUnicosHttpsYConStreams() {
        val presets = PresetExternalAddons.addons
        assertTrue("al menos 5 presets", presets.size >= 5)
        assertEquals(presets.size, presets.map { it.id }.distinct().size)
        assertEquals(presets.size, presets.map { it.manifestUrl }.distinct().size)
        presets.forEach { p ->
            assertTrue(p.manifestUrl.startsWith("https://"))
            assertTrue("${p.id} debe aportar streams", p.supportsStreams)
        }
        // Los 4 de streams tipo Stremio que agilizan la primera reproducción:
        val streamPresets = presets.filter { it.type == ExternalAddonType.STREMIO_JSON }
        assertTrue(streamPresets.size >= 4)
        assertTrue(presets.any { it.type == ExternalAddonType.M3U_PLAYLIST })
    }

    @Test
    fun mergeMissing_instalaFaltantesSinDuplicarNiPisar() {
        val torrentioUser = PresetExternalAddons.addons.first { it.id == "torrentio" }
            .copy(name = "Mi Torrentio", enabled = false)
        val custom = ExternalAddonConfig(
            id = "custom",
            name = "Custom",
            baseUrl = "https://example.com",
            manifestUrl = "https://example.com/manifest.json",
            type = ExternalAddonType.STREMIO_JSON
        )
        val merged = PresetExternalAddons.mergeMissing(listOf(torrentioUser, custom))
        // No duplica Torrentio ni pisa la copia del usuario; añade el resto.
        assertEquals(1, merged.count { it.id == "torrentio" })
        assertEquals("Mi Torrentio", merged.first { it.id == "torrentio" }.name)
        assertEquals(false, merged.first { it.id == "torrentio" }.enabled)
        assertEquals(PresetExternalAddons.addons.size + 1, merged.size)
        // Segunda pasada: idempotente.
        assertEquals(merged, PresetExternalAddons.mergeMissing(merged))
    }

    @Test
    fun mergeMissing_vacioInstalaTodos() {
        assertEquals(PresetExternalAddons.addons, PresetExternalAddons.mergeMissing(emptyList()))
    }
}
