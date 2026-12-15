package com.streamnext.app.core

import com.streamnext.app.player.VideoResolutionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNetworkOptimizerTest {

    @Test
    fun computePolicy_turboModeForcesUncappedSpeedAndMaxPrefetch() {
        val policy = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.TURBO,
            snapshot = NetworkEnvironmentSnapshot(isConnected = true, isMetered = true),
            isLowEndDevice = false
        )

        assertEquals(NetworkDataMode.TURBO, policy.mode)
        assertTrue(policy.allowBackgroundPrefetch)
        assertTrue(policy.allowPosterPrefetch)
        assertEquals(18, policy.maxPosterPrefetchCount)
        assertEquals(Int.MAX_VALUE, policy.maxStreamBitrateBps)
        assertEquals(VideoResolutionPreference.NATIVE, policy.recommendedVideoResolution)
    }

    @Test
    fun computePolicy_dataSaverModeLimitsBandwidthAndPrefetch() {
        val policy = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.DATA_SAVER,
            snapshot = NetworkEnvironmentSnapshot(isConnected = true, isMetered = false),
            isLowEndDevice = false
        )

        assertEquals(NetworkDataMode.DATA_SAVER, policy.mode)
        assertTrue(policy.isDataSavingActive)
        assertEquals(false, policy.allowBackgroundPrefetch)
        assertEquals(false, policy.allowPosterPrefetch)
        // Cap fijado en 3_500_000 desde 6d4effb (fluidez/arranque rápido);
        // el valor anterior (1_400_000) quedó obsoleto en este test.
        assertEquals(3_500_000, policy.maxStreamBitrateBps)
        assertEquals(VideoResolutionPreference.HD_720P, policy.recommendedVideoResolution)
    }

    @Test
    fun computePolicy_autoModeEnablesDataSavingOnMeteredNetworks() {
        val policy = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.AUTO,
            snapshot = NetworkEnvironmentSnapshot(isConnected = true, isMetered = true),
            isLowEndDevice = true
        )

        assertEquals(NetworkDataMode.AUTO, policy.mode)
        assertTrue(policy.isDataSavingActive)
        assertEquals(VideoResolutionPreference.HD_720P, policy.recommendedVideoResolution)
    }
}
