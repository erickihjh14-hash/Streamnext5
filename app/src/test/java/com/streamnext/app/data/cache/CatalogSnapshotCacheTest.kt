package com.streamnext.app.data.cache

import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCatalogSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CatalogSnapshotCacheTest {

    @Test
    fun `serialize and deserialize preserves sections and catalog items within TTL`() {
        val now = 1_700_000_000_000L
        val sections = listOf(
            SourceCatalogSection(
                sourceId = "preset_cuevana",
                sourceName = "Cuevana",
                sourceUrl = "https://cuevana.test",
                category = "Películas",
                accentHex = "#E50914",
                isCustom = false,
                items = listOf(
                    CatalogMediaItem(
                        id = "m1",
                        title = "Interestelar",
                        posterUrl = "https://img.test/interstellar.jpg",
                        detailUrl = "https://cuevana.test/ver/interestelar",
                        sourceId = "preset_cuevana",
                        sourceName = "Cuevana",
                        category = "Películas",
                        mediaType = MediaType.MOVIE,
                        year = "2014",
                        synopsis = "Viaje espacial"
                    ),
                    CatalogMediaItem(
                        id = "s1",
                        title = "Dark",
                        posterUrl = "https://img.test/dark.jpg",
                        detailUrl = "https://cuevana.test/serie/dark",
                        sourceId = "preset_cuevana",
                        sourceName = "Cuevana",
                        category = "Series",
                        mediaType = MediaType.SERIES,
                        year = "2017",
                        synopsis = "Viajes en el tiempo"
                    )
                )
            )
        )

        val serialized = CatalogSnapshotCache.serialize(sections, timestampMs = now)
        val restored = CatalogSnapshotCache.deserialize(serialized, nowMs = now + 60_000L)

        assertEquals(1, restored.size)
        assertEquals("Cuevana", restored[0].sourceName)
        assertEquals(2, restored[0].items.size)
        assertEquals(MediaType.MOVIE, restored[0].items[0].mediaType)
        assertEquals(MediaType.SERIES, restored[0].items[1].mediaType)
        assertEquals("Dark", restored[0].items[1].title)
    }

    @Test
    fun `deserialize rejects expired snapshots past maxAge`() {
        val savedAt = 1_000_000L
        val sections = listOf(
            SourceCatalogSection(
                sourceId = "src1",
                sourceName = "Fuente",
                sourceUrl = "https://src.test",
                category = "Películas",
                accentHex = "#E50914",
                isCustom = true,
                items = listOf(
                    CatalogMediaItem(
                        id = "1",
                        title = "Matrix",
                        posterUrl = "",
                        detailUrl = "https://src.test/matrix",
                        sourceId = "src1",
                        sourceName = "Fuente",
                        category = "Películas"
                    )
                )
            )
        )

        val json = CatalogSnapshotCache.serialize(sections, timestampMs = savedAt)
        val expired = CatalogSnapshotCache.deserialize(
            rawJson = json,
            nowMs = savedAt + 3_600_001L,
            maxAgeMs = 3_600_000L
        )
        assertTrue(expired.isEmpty())
    }

    @Test
    fun `guide serialize and deserialize round-trips within TTL and expires after`() {
        val savedAt = 1_700_000_000_000L
        val programs = listOf(
            com.streamnext.app.features.XmltvParser.GuideProgram(
                channelId = "deportes.tele",
                title = "Partido en vivo",
                description = "Liga MX",
                startMs = savedAt,
                endMs = savedAt + 3_600_000L
            ),
            com.streamnext.app.features.XmltvParser.GuideProgram(
                channelId = "cine.tele",
                title = "Película",
                startMs = savedAt + 3_600_000L,
                endMs = savedAt + 7_200_000L
            )
        )

        val json = CatalogSnapshotCache.serializeGuide(programs, timestampMs = savedAt)
        val restored = CatalogSnapshotCache.deserializeGuide(json, nowMs = savedAt + 60_000L)
        assertEquals(2, restored.size)
        assertEquals("deportes.tele", restored[0].channelId)
        assertEquals("Partido en vivo", restored[0].title)
        assertEquals(savedAt + 3_600_000L, restored[0].endMs)

        val expired = CatalogSnapshotCache.deserializeGuide(
            rawJson = json,
            nowMs = savedAt + 12L * 60 * 60 * 1000L + 1L
        )
        assertTrue(expired.isEmpty())
    }
}
