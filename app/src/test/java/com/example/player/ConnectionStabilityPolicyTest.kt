package com.example.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionStabilityPolicyTest {

    @Test
    fun directStartupWait_isWithin8To12SecondsWithExtensions() {
        val standard = ConnectionStabilityPolicy.computeDirectStartupWait(
            isLowEnd = false,
            usingLocalProxy = false,
            usingHttp1 = false
        )
        assertEquals(8_000L, standard.baseWaitMs)
        assertEquals(16_000L, standard.maxTotalWaitMs)

        val lowEnd = ConnectionStabilityPolicy.computeDirectStartupWait(
            isLowEnd = true,
            usingLocalProxy = false,
            usingHttp1 = false
        )
        assertEquals(10_000L, lowEnd.baseWaitMs)
        assertEquals(18_000L, lowEnd.maxTotalWaitMs)

        val lowEndProxy = ConnectionStabilityPolicy.computeDirectStartupWait(
            isLowEnd = true,
            usingLocalProxy = true,
            usingHttp1 = false
        )
        assertEquals(12_000L, lowEndProxy.baseWaitMs)
        assertEquals(20_000L, lowEndProxy.maxTotalWaitMs)
    }

    @Test
    fun playbackBufferPolicy_wideBufferFastStart_turboBigger_saverAndPressureSmaller() {
        val normal = PlaybackBufferPolicy.compute(
            isLowEnd = false, underMemoryPressure = false, isDataSaving = false, isTurbo = false
        )
        // Arranque rápido pero techo amplio: absorbe baches de red sin pausar.
        assertEquals(2_000, normal.bufferForPlaybackMs)
        assertTrue("max buffer >= 120s", normal.maxBufferMs >= 120_000)
        // El búfer vive en heap Java: 48 MB con heap de 64 MB (sin largeHeap)
        // causaba OutOfMemoryError reproduciendo. Normal = 24 MB, lejos del límite.
        assertEquals("target normal 24MB", 24 * 1024 * 1024, normal.targetBufferBytes)
        assertTrue(normal.maxBufferMs > normal.minBufferMs)

        val turbo = PlaybackBufferPolicy.compute(
            isLowEnd = false, underMemoryPressure = false, isDataSaving = false, isTurbo = true
        )
        assertTrue(turbo.maxBufferMs > normal.maxBufferMs)
        assertTrue(turbo.targetBufferBytes > normal.targetBufferBytes)

        val saver = PlaybackBufferPolicy.compute(
            isLowEnd = false, underMemoryPressure = false, isDataSaving = true, isTurbo = false
        )
        assertTrue(saver.maxBufferMs < normal.maxBufferMs)
        assertTrue(saver.targetBufferBytes < normal.targetBufferBytes)

        val pressure = PlaybackBufferPolicy.compute(
            isLowEnd = false, underMemoryPressure = true, isDataSaving = false, isTurbo = true
        )
        assertTrue(pressure.maxBufferMs <= 60_000)
        assertTrue(pressure.targetBufferBytes <= 16 * 1024 * 1024)

        val lowEnd = PlaybackBufferPolicy.compute(
            isLowEnd = true, underMemoryPressure = false, isDataSaving = false, isTurbo = true
        )
        assertTrue(lowEnd.maxBufferMs in 60_000..120_000)
        assertTrue(lowEnd.bufferForPlaybackMs >= normal.bufferForPlaybackMs)
    }

    @Test
    fun embedSnifferWait_gives9To12SecondsBasePlusProgressExtensions() {
        val standard = ConnectionStabilityPolicy.computeEmbedSnifferWait(isLowEnd = false)
        val lowEnd = ConnectionStabilityPolicy.computeEmbedSnifferWait(isLowEnd = true)

        assertEquals(13_000L, standard.baseWaitMs)
        assertTrue(standard.maxTotalWaitMs >= 15_000L)
        assertEquals(16_000L, lowEnd.baseWaitMs)
        assertTrue(lowEnd.maxTotalWaitMs >= 18_000L)
    }

    @Test
    fun shouldAutoAdvanceServer_strictlyBlocksSkipsWhenPinnedOrReceivingOrReady() {
        // Pinned server must NEVER auto-advance even on terminal error
        assertFalse(
            ConnectionStabilityPolicy.shouldAutoAdvanceServer(
                isServerPinned = true,
                isReceivingData = false,
                isCurrentUrlReady = false,
                isTerminalError = true
            )
        )
        // Receiving data without terminal error must NEVER auto-advance
        assertFalse(
            ConnectionStabilityPolicy.shouldAutoAdvanceServer(
                isServerPinned = false,
                isReceivingData = true,
                isCurrentUrlReady = false,
                isTerminalError = false
            )
        )
        // Ready playback without terminal error must NEVER auto-advance
        assertFalse(
            ConnectionStabilityPolicy.shouldAutoAdvanceServer(
                isServerPinned = false,
                isReceivingData = false,
                isCurrentUrlReady = true,
                isTerminalError = false
            )
        )
        // Unpinned, stalled, not ready -> allowed to advance
        assertTrue(
            ConnectionStabilityPolicy.shouldAutoAdvanceServer(
                isServerPinned = false,
                isReceivingData = false,
                isCurrentUrlReady = false,
                isTerminalError = false
            )
        )
    }

    @Test
    fun formatConnectionStatusLabel_showsClearRealPhaseAndPinState() {
        val connecting = ConnectionStabilityPolicy.formatConnectionStatusLabel(
            phase = ServerConnectionPhase.CONNECTING,
            serverLabel = "StreamWish",
            isServerPinned = false,
            elapsedSec = 4
        )
        assertTrue(connecting.contains("Conectando"))
        assertTrue(connecting.contains("StreamWish"))
        assertTrue(connecting.contains("4s"))

        val receiving = ConnectionStabilityPolicy.formatConnectionStatusLabel(
            phase = ServerConnectionPhase.RECEIVING_VIDEO,
            serverLabel = "Filemoon",
            isServerPinned = false,
            elapsedSec = 6
        )
        assertTrue(receiving.contains("Recibiendo video"))
        assertTrue(receiving.contains("Filemoon"))

        val pinned = ConnectionStabilityPolicy.formatConnectionStatusLabel(
            phase = ServerConnectionPhase.PLAYING,
            serverLabel = "VidHide",
            isServerPinned = true,
            elapsedSec = 0
        )
        assertTrue(pinned.contains("Fijado"))
        assertTrue(pinned.contains("VidHide"))
    }

    @Test
    fun integrityGuard_doesNotFalselyDiscard206RangeProbesOrTransient5xx() {
        // 206 partial response with 1 KB preview must NOT be treated as corrupt < 64KB video
        val rangeReason = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.com/movie.mp4",
            expectDirectMedia = true,
            statusCode = 206,
            contentType = "video/mp4",
            contentLengthBytes = 1024L,
            payloadPreview = "",
            isPartialRangeResponse = true
        )
        assertNull(rangeReason)

        // Transient 403/502/503/504 (even with HTML challenge/error page) must NOT discard stream
        listOf(403, 429, 502, 503, 504).forEach { code ->
            assertNull(
                "HTTP $code should not falsely discard a valid stream",
                NativeMediaIntegrityGuard.detectProbeDamageReason(
                    url = "https://cdn.example.com/movie.m3u8",
                    expectDirectMedia = true,
                    statusCode = code,
                    contentType = "text/html",
                    contentLengthBytes = 0L,
                    payloadPreview = "<html><body>Temporary error</body></html>"
                )
            )
        }

        // Genuine 404 still caught
        val dead404 = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.com/missing.mp4",
            expectDirectMedia = true,
            statusCode = 404,
            contentType = "text/html",
            contentLengthBytes = 0L,
            payloadPreview = ""
        )
        assertTrue(dead404 != null && dead404.contains("404"))
    }

    @Test
    fun glEffectHealthState_disableAllForDirectPlaybackClearsAllEffects() {
        val config = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 120f,
            isLowEnd = false,
            compatTier = com.example.core.CompatTier.FLAGSHIP
        )
        val initial = GlEffectHealthState()
        assertTrue(initial.hasRemainingActiveGlEffects(config))

        val disabled = initial.disableAllForDirectPlayback()
        assertFalse(disabled.hasRemainingActiveGlEffects(config))

        val flagshipProfile = com.example.core.DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 8192L,
            cpuCores = 8,
            sdkInt = 34
        )
        val built = VideoEnhancementMath.buildFusedVideoEffects(
            config = config,
            performanceProfile = flagshipProfile,
            healthState = disabled,
            alwaysMountVisualPostProcess = true
        )
        assertTrue("Expected zero GL effects when direct playback fallback is active", built.isEmpty())
    }

    @Test
    fun extractionWait_neverShorterThanLegitSnifferWait() {
        // El watchdog de extracción jamás debe cortar una espera legítima del
        // sniffer (intersticiales de 10-25 s): su presupuesto es el máximo del
        // sniffer + margen, y el profundo da aún más.
        val snifferMax = ConnectionStabilityPolicy.computeEmbedSnifferWait(false).maxTotalWaitMs
        val normal = ConnectionStabilityPolicy.computeExtractionWaitMs(isLowEnd = false, isDeepNative = false)
        val deep = ConnectionStabilityPolicy.computeExtractionWaitMs(isLowEnd = false, isDeepNative = true)
        assertTrue(normal > snifferMax)
        assertTrue(deep > normal)
        val lowEnd = ConnectionStabilityPolicy.computeExtractionWaitMs(isLowEnd = true, isDeepNative = false)
        assertTrue(lowEnd >= ConnectionStabilityPolicy.computeEmbedSnifferWait(true).maxTotalWaitMs)
    }

    @Test
    fun retrySameStream_boundedAndRespectsPinnedOffline() {
        assertTrue(ConnectionStabilityPolicy.shouldRetrySameStream(isServerPinned = false, isOffline = false, retriesUsed = 0))
        assertTrue(ConnectionStabilityPolicy.shouldRetrySameStream(isServerPinned = false, isOffline = false, retriesUsed = 1))
        assertFalse(ConnectionStabilityPolicy.shouldRetrySameStream(isServerPinned = false, isOffline = false, retriesUsed = 2))
        assertFalse(ConnectionStabilityPolicy.shouldRetrySameStream(isServerPinned = true, isOffline = false, retriesUsed = 0))
        assertFalse(ConnectionStabilityPolicy.shouldRetrySameStream(isServerPinned = false, isOffline = true, retriesUsed = 0))
    }
}
