package com.streamnext.app.core

import android.os.Build
import com.streamnext.app.data.extractor.AdBlockerRules
import com.streamnext.app.data.extractor.JsUnpacker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernKotlinOptimizationTest {

    @Test
    fun jsUnpacker_decodesRadix36AndRadix62WithIntegerHornerFastPath() {
        val packed36 = "eval(function(p,a,c,k,e,d){e=function(c){return c};if(!''.replace(/^/,String)){while(c--){d[c]=k[c]||c}};return p}('0 1=\"2://3.4/a.5\";',6,6,'var|url|https|cdn|stream|m3u8'.split('|'),0,{}))"
        val unpacker36 = JsUnpacker(packed36)
        assertTrue(unpacker36.detect())
        assertEquals("var url=\"https://cdn.stream/a.m3u8\";", unpacker36.unpack())

        val packedWithSpaces = "eval( function( p, a, c, k, e, d ) {}('0 1',2,2,'hello|world'.split('|'),0,{}))"
        assertTrue(JsUnpacker(packedWithSpaces).detect())
        assertEquals("hello world", JsUnpacker(packedWithSpaces).unpack())

        // Radix 62 test: index 61 is 'Z', index 62 is '10'
        val symtab62 = (0..62).joinToString("|") { "s$it" }
        val packed62 = "eval(function(p,a,c,k,e,d){}('Z 10 0',62,63,'$symtab62'.split('|'),0,{}))"
        assertEquals("s61 s62 s0", JsUnpacker(packed62).unpack())
    }

    @Test
    fun adBlockerRules_detectsAdHostsCaseInsensitivelyWithoutFalsePositives() {
        assertTrue(AdBlockerRules.isBlockedUrl("HTTPS://PageAd2.GoogleSyndication.COM/pagead/js/adsbygoogle.js"))
        assertTrue(AdBlockerRules.isBlockedUrl("https://cdn.popads.net/pop.js"))
        assertFalse(AdBlockerRules.isBlockedUrl("https://cuevana.biz/pelicula/matrix"))
        assertFalse(AdBlockerRules.isBlockedUrl("http://a.co"))
        assertNotNull(AdBlockerRules.emptyBlockedResponse())
    }

    @Test
    fun devicePerformanceProfile_assignsCrossDeviceCompatTiersAndConcurrency() {
        val legacyTv = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 2048L,
            cpuCores = 4,
            sdkInt = Build.VERSION_CODES.P
        )
        assertEquals(CompatTier.LEGACY_TV_OR_LOW_END, legacyTv.compatTier)
        assertTrue(legacyTv.catalogConcurrency <= 5)
        assertTrue(legacyTv.httpMaxRequests <= 40)

        val flagship = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 8192L,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM
        )
        assertEquals(CompatTier.FLAGSHIP, flagship.compatTier)
        assertTrue(flagship.catalogConcurrency > legacyTv.catalogConcurrency)
        assertTrue(flagship.searchConcurrency > legacyTv.searchConcurrency)

        val ultraLight = flagship.withModeOverride(AppPerformanceMode.ULTRA_LIGHT)
        assertEquals(CompatTier.LEGACY_TV_OR_LOW_END, ultraLight.compatTier)
        assertEquals(2, ultraLight.catalogConcurrency)
    }
}
