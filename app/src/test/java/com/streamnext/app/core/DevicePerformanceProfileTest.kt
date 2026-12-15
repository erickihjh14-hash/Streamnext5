package com.streamnext.app.core

import android.os.Build
import com.streamnext.app.player.FrameInterpolationMode
import com.streamnext.app.player.VideoEnhancementConfig
import com.streamnext.app.player.VideoEnhancementMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePerformanceProfileTest {

    @Test
    fun computeProfile_detectsLowEndDevicesAndCapsMemoryAndGpuFootprint() {
        val lowRamProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 1536L,
            cpuCores = 4,
            sdkInt = Build.VERSION_CODES.R
        )

        assertEquals(PerformanceTier.LOW_END, lowRamProfile.tier)
        assertTrue(lowRamProfile.isLowEnd)
        assertTrue(lowRamProfile.allowRgb565Bitmaps)
        assertEquals(5 * 1024 * 1024, lowRamProfile.exoTargetBufferBytes)
        assertEquals(1280, lowRamProfile.exoMaxVideoWidth)
        assertEquals(2, lowRamProfile.glTexturePoolSize)

        // Mid/budget 2GB phone even without Android Go low-ram flag
        val twoGbPhone = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 2048L,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )
        assertTrue(twoGbPhone.isLowEnd)
        assertTrue(twoGbPhone.coilMemoryCachePercent <= 0.12)
    }

    @Test
    fun computeProfile_keepsStandardHeadroomOnModernDevices() {
        val standardProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )

        assertEquals(PerformanceTier.STANDARD, standardProfile.tier)
        assertFalse(standardProfile.isLowEnd)
        assertFalse(standardProfile.allowRgb565Bitmaps)
        assertEquals(5, standardProfile.glTexturePoolSize)
    }

    @Test
    fun buildVideoEffects_honorsLowEndProfileWithFrameInterpolationEnabled() {
        val lowEnd = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 1536L,
            cpuCores = 4,
            sdkInt = Build.VERSION_CODES.R
        )
        val effects = VideoEnhancementMath.buildVideoEffects(
            config = VideoEnhancementConfig(frameInterpolation = FrameInterpolationMode.HZ_120),
            performanceProfile = lowEnd
        )
        assertEquals(1, effects.size)
    }

    @Test
    fun fastUiMode_defaultsEnabledAndProfilesKeepRapidPlaybackStartBuffers() {
        assertTrue(AppPerformanceManager.fastUiModeFlow.value)

        val lowEnd = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 1536L,
            cpuCores = 4,
            sdkInt = Build.VERSION_CODES.R
        )
        val standard = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        val ultraLight = standard.withModeOverride(AppPerformanceMode.ULTRA_LIGHT)

        assertTrue(ultraLight.exoBufferForPlaybackMs <= 250)
        assertTrue(lowEnd.exoBufferForPlaybackMs <= 300)
        assertTrue(standard.exoBufferForPlaybackMs <= 350)
    }
}
