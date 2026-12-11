package com.example.data

import com.example.data.addons.PresetExternalAddons
import com.example.data.extractor.VideoStreamExtractor
import com.example.data.model.ExtractedStream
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
        // Sin duplicados por id o URL normalizada.
        assertEquals(ids.size, ids.distinct().size)
        val manifests = PresetExternalAddons.addons.map { it.manifestUrl.lowercase().trimEnd('/') }
        assertEquals(manifests.size, manifests.distinct().size)
    }
}
