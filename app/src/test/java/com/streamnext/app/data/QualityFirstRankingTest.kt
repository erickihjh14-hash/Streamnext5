package com.streamnext.app.data

import com.streamnext.app.data.PresetSources
import com.streamnext.app.data.addons.PresetExternalAddons
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.ExtractedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityFirstRankingTest {

    private fun stream(url: String, label: String = "Servidor") =
        ExtractedStream(label = label, url = url, isDirectMedia = true)

    @Test
    fun qualityFirst_1080pWith51AudioBeats720pPlain() {
        val sd720 = stream("https://cdn.example.org/movie-720p.mp4")
        val hd1080audio = stream("https://cdn.example.org/movie-1080p-ddp5.1-atmos~eac3.mp4")
        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(sd720, hd1080audio))
        assertEquals(hd1080audio.url, ranked.first().url)
    }

    @Test
    fun qualityFirst_camRecordingLosesAgainstEverything() {
        val cam = stream("https://cdn.example.org/movie-1080p-hdcam.mp4")
        val plain720 = stream("https://cdn.example.org/movie-720p.mp4")
        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(cam, plain720))
        assertEquals(plain720.url, ranked.first().url)
    }

    @Test
    fun qualityFirst_4kOutranks1080p() {
        val p1080 = stream("https://cdn.example.org/movie-1080p.mp4")
        val uhd = stream("https://cdn.example.org/movie-2160p-uhd.mp4")
        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(p1080, uhd))
        assertEquals(uhd.url, ranked.first().url)
    }

    @Test
    fun streamQualityLabel_describesResolutionAudioAndHdr() {
        val label = VideoStreamExtractor.streamQualityLabel(
            url = "https://cdn.example.org/movie-1080p-atmos-hdr10.mkv",
            label = "Dune"
        )
        assertEquals("1080p · Atmos/EAC3 · HDR", label)
        assertEquals("4K", VideoStreamExtractor.streamQualityLabel("https://x.org/2160p/master.m3u8"))
    }

    @Test
    fun presetAddons_includeIptvOrgEsAndUs() {
        val ids = PresetExternalAddons.addons.map { it.id }
        assertTrue("iptv_org_es" in ids)
        assertTrue("iptv_org_us" in ids)
        // v1.4: más países LATAM con el mismo patrón verificado de iptv-org.
        assertTrue("iptv_org_co" in ids)
        assertTrue("iptv_org_ar" in ids)
        assertTrue("iptv_org_cl" in ids)
        assertTrue("iptv_org_pe" in ids)
        // Sin duplicados por id o URL normalizada.
        assertEquals(ids.size, ids.distinct().size)
        val manifests = PresetExternalAddons.addons.map { it.manifestUrl.lowercase().trimEnd('/') }
        assertEquals(manifests.size, manifests.distinct().size)
    }

    @Test
    fun catalogV15_optionalAddonsAreNotAutoInstalledAndNewVerifiedSitesExist() {
        // v1.5: el catálogo elegible NO viene en los presets automáticos.
        val autoIds = PresetExternalAddons.addons.map { it.id }.toSet()
        val catalogIds = PresetExternalAddons.catalogAddons.map { it.id }
        assertTrue(catalogIds.contains("aiostreams_elfhosted"))
        assertTrue(catalogIds.contains("jackettio_elfhosted"))
        assertTrue(catalogIds.contains("iptv_org_uy"))
        assertTrue(catalogIds.contains("iptv_org_cat_series"))
        assertTrue("aiostreams_elfhosted" !in autoIds)
        assertTrue("free_tv_global" in autoIds)
        // Sin duplicados dentro del catálogo ni contra los automáticos.
        assertEquals(catalogIds.size, catalogIds.distinct().size)
        assertTrue(catalogIds.none { it in autoIds })
        // Sitios/listas M3U nuevos verificados en vivo (HTTP 200).
        val siteIds = PresetSources.presetProviders.map { it.id }.toSet()
        assertTrue("preset_pluto_mx" in siteIds)
        assertTrue("preset_pluto_us" in siteIds)
        assertTrue("preset_tubi_m3u" in siteIds)
        assertTrue("preset_roku_m3u" in siteIds)
        assertTrue("preset_plex_mx" in siteIds)
        val urls = PresetSources.presetProviders.map { it.url }
        assertEquals(urls.size, urls.distinct().size)
    }
}
