package com.streamnext.app.features

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.DownloadQualityOption
import com.streamnext.app.data.model.ExtractedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamNextFeaturesTest {

    private fun option(height: Int): DownloadQualityOption = DownloadQualityOption(
        id = "opt_$height",
        label = "${height}p",
        formatBadge = "HLS ${height}p",
        stream = ExtractedStream(label = "s", url = "https://example.com/x.m3u8", isDirectMedia = false),
        maxHeightPx = height
    )

    private fun item(title: String, year: String = "", qualityHint: String = "", synopsis: String = "") =
        CatalogMediaItem(
            id = title.hashCode().toString(),
            title = title,
            posterUrl = "",
            detailUrl = "https://example.com/$title",
            sourceId = "src1",
            sourceName = "Fuente",
            category = "Películas",
            year = year,
            synopsis = synopsis,
            qualityHint = qualityHint
        )

    @Test
    fun smartQuality_recommendsLowerWhenSpaceTight() {
        val options = listOf(option(1080), option(720), option(480))
        // 2.5 GB libres: cabe 720p (~1.1GB/45min) pero no 1080p tras reserva de 1.5GB.
        val scored = SmartQualityPolicy.score(options, freeBytes = 2_500L * 1024 * 1024)
        val recommended = scored.first { it.isRecommended }
        assertEquals(720, recommended.option.maxHeightPx)
        assertTrue(scored.first { it.option.maxHeightPx == 1080 }.fitsWithReserve.not())
    }

    @Test
    fun smartQuality_recommends1080WhenPlentySpace() {
        val options = listOf(option(1080), option(720))
        val recommended = SmartQualityPolicy.recommendedOption(
            options, freeBytes = 64L * 1024 * 1024 * 1024
        )
        assertEquals(1080, recommended?.maxHeightPx)
    }

    @Test
    fun languageInference_latinoAndPriority() {
        val latino = item("Pelicula X", synopsis = "Audio Español Latino HD")
        val english = item("Movie Y", synopsis = "English audio")
        assertEquals(CatalogLanguageHint.LATINO, SearchFilterLogic.inferLanguage(latino))
        assertTrue(SearchFilterLogic.languagePriority(latino) < SearchFilterLogic.languagePriority(english))
        assertTrue(SearchFilterLogic.matchesLanguage(latino, "LATINO"))
        assertTrue(SearchFilterLogic.matchesLanguage(english, "ALL"))
    }

    @Test
    fun minQuality_unknownHeightPasses() {
        val unknown = item("Sin calidad")
        val hd = item("Con HD", qualityHint = "HD 720p")
        assertTrue(SearchFilterLogic.matchesMinQuality(unknown, "1080"))
        assertTrue(SearchFilterLogic.matchesMinQuality(hd, "720"))
    }

    @Test
    fun premieres_currentAndPreviousYearOnly() {
        val now = PremiereLogic.currentYear()
        val items = listOf(
            item("Nueva", year = now.toString()),
            item("Casi nueva", year = (now - 1).toString()),
            item("Vieja", year = "1998")
        )
        val result = PremiereLogic.selectPremieres(items, thisYear = now)
        assertEquals(listOf("Nueva", "Casi nueva"), result.map { it.title })
    }

    @Test
    fun skipSegments_outroOnlyForLongContent() {
        assertEquals(null, SkipSegmentEngine.outroSegment(5 * 60_000L))
        val outro = SkipSegmentEngine.outroSegment(50 * 60_000L)
        assertEquals(48 * 60_000L, outro?.startMs)
        assertTrue(outro!!.contains(49 * 60_000L))
    }

    @Test
    fun skipSegments_learnedIntroTakesPriority() {
        val learned = SkipSegment(SkipSegmentKind.INTRO, 0L, 85_000L)
        val active = SkipSegmentEngine.activeSegment(
            positionMs = 80_000L,
            durationMs = 50 * 60_000L,
            learned = learned,
            heuristicIntroEnabled = false,
            outroEnabled = true
        )
        assertEquals(85_000L, active?.endMs)
    }
}
