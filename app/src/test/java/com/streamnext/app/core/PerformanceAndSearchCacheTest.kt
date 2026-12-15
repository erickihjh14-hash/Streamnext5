package com.streamnext.app.core

import com.streamnext.app.data.extractor.ProgressiveSearchCache
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.ProviderSearchItemState
import com.streamnext.app.data.model.ProviderSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceAndSearchCacheTest {

    @Test
    fun devicePerformanceProfile_autoEnablesLightModeFor4GbBudgetPhonesAndShrinksAdaptiveExoBuffer() {
        val budget4Gb = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 3800L,
            cpuCores = 8,
            sdkInt = 31
        )
        assertTrue(budget4Gb.isLowEnd)
        assertTrue(budget4Gb.preferDirectLightweightPlayback)
        assertTrue(budget4Gb.searchConcurrency <= 3)
        assertTrue(budget4Gb.posterDecodeWidth <= 210)

        val midFlagship8Gb = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 8192L,
            cpuCores = 8,
            sdkInt = 34
        )
        assertFalse(midFlagship8Gb.isLowEnd)
        assertFalse(midFlagship8Gb.preferDirectLightweightPlayback)
        assertTrue(midFlagship8Gb.searchConcurrency >= 6)

        // Under memory pressure (< 520 MB available RAM), ExoPlayer buffer compacts tightly & fast-starts
        val tightBuffer = budget4Gb.computeAdaptiveExoBuffer(
            availableRamMb = 320L,
            isSystemLowMemory = true,
            scaleFactor = 1.0f
        )
        assertTrue(tightBuffer.underMemoryPressure)
        assertTrue(tightBuffer.targetBufferBytes <= 6 * 1024 * 1024)
        // Desde 6d4effb el arranque usa buffer explícito ~600ms (clamp 500-800),
        // sin multiplicadores: antes era <=400 con el esquema anterior.
        assertTrue(tightBuffer.bufferForPlaybackMs in 500..800)
        assertTrue(tightBuffer.minBufferMs <= tightBuffer.maxBufferMs)

        // Healthy available RAM on flagship gets full spacious buffer
        val normalBuffer = midFlagship8Gb.computeAdaptiveExoBuffer(
            availableRamMb = 3200L,
            isSystemLowMemory = false,
            scaleFactor = 1.0f
        )
        assertFalse(normalBuffer.underMemoryPressure)
        assertTrue(normalBuffer.targetBufferBytes > tightBuffer.targetBufferBytes)
    }

    @Test
    fun progressiveSearchCache_cachesNormalizesQueriesRespectsTtlAndClear() {
        ProgressiveSearchCache.clear()
        val mediaItem = CatalogMediaItem(
            id = "cuevana_interstellar",
            title = "Interstellar",
            posterUrl = "",
            detailUrl = "https://cuevana.test/pelicula/interstellar",
            sourceId = "cuevana",
            sourceName = "Cuevana",
            category = "Películas",
            mediaType = MediaType.MOVIE
        )
        val providerResult = ProviderSearchResult(
            sourceId = "cuevana",
            sourceName = "Cuevana",
            sourceUrl = "https://cuevana.test",
            accentHex = "#3B82F6",
            isCustom = false,
            state = ProviderSearchItemState.Success(listOf(mediaItem))
        )

        val baseTime = 1_000_000L
        ProgressiveSearchCache.putGlobal(
            query = "  Interstellar  ",
            scopeSignature = "cuevana|pelisplus",
            results = listOf(providerResult),
            nowMs = baseTime
        )

        val cached = ProgressiveSearchCache.getGlobal(
            query = "interstellar",
            scopeSignature = "cuevana|pelisplus",
            nowMs = baseTime + 10_000L
        )
        assertNotNull(cached)
        assertEquals(1, cached!!.size)
        val state = cached.first().state as ProviderSearchItemState.Success
        assertEquals("Interstellar", state.results.first().title)

        // Expired after 5-minute TTL
        val expired = ProgressiveSearchCache.getGlobal(
            query = "interstellar",
            scopeSignature = "cuevana|pelisplus",
            nowMs = baseTime + (6L * 60L * 1000L)
        )
        assertNull(expired)

        // Single-provider cache + clear
        ProgressiveSearchCache.putSingle("cuevana", "Interstellar", listOf(mediaItem), hasMore = true, nowMs = baseTime)
        val singleHit = ProgressiveSearchCache.getSingle("cuevana", "  interstellar ", nowMs = baseTime + 5_000L)
        assertNotNull(singleHit)
        assertTrue(singleHit!!.second)
        assertEquals(1, singleHit.first.size)

        ProgressiveSearchCache.clear()
        assertNull(ProgressiveSearchCache.getSingle("cuevana", "interstellar", nowMs = baseTime + 5_000L))
    }
}
