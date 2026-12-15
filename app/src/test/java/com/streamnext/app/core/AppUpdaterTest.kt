package com.streamnext.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del control remoto: round-trip del JSON, tolerancia a basura y
 * regla de oferta (solo versionCode estrictamente superior cuenta como
 * actualización, igual al comportamiento de la Google Play).
 */
class AppUpdaterTest {

    @Test
    fun fromJson_parsesEveryDocumentedField() {
        val status = UpdateJson.fromJson(
            """
            {
              "versionCode": 6,
              "versionName": "1.1.4",
              "apkUrl": "https://github.com/erickihjh14-hash/Streamnext5/releases/latest/download/StreamNext.apk",
              "changeLog": "- arreglos de fuentes",
              "forceUpdate": true,
              "isAppEnabled": true,
              "maintenanceMessage": ""
            }
            """.trimIndent()
        )

        assertNotNull(status)
        requireNotNull(status)
        assertEquals(6L, status.versionCode)
        assertEquals("1.1.4", status.versionName)
        assertTrue(status.forceUpdate)
        assertTrue(status.isAppEnabled)
        assertEquals("- arreglos de fuentes", status.changeLog)
    }

    @Test
    fun fromJson_defaultsOptionalFields() {
        val status = UpdateJson.fromJson(
            """{"versionCode":3,"versionName":"0.0.3","apkUrl":"https://example.com/a.apk"}"""
        )
        requireNotNull(status)
        assertFalse(status.forceUpdate)
        assertTrue(status.isAppEnabled)
        assertEquals("", status.maintenanceMessage)
    }

    @Test
    fun fromJson_rejectsGarbageMissingFieldsAndBlankBodies() {
        assertNull(UpdateJson.fromJson(""))
        assertNull(UpdateJson.fromJson("no es json"))
        assertNull(UpdateJson.fromJson("{}"))
        assertNull(UpdateJson.fromJson("""{"versionCode":6,"versionName":"1","apkUrl":""}"""))
    }

    @Test
    fun roundTrip_preservesFields() {
        val original = UpdateStatus(
            versionCode = 9,
            versionName = "2.0.0",
            apkUrl = "https://example.com/app.apk",
            changeLog = "- kill-switch\n- caché",
            forceUpdate = true,
            isAppEnabled = false,
            maintenanceMessage = "fuentes en revisión"
        )
        val restored = UpdateJson.fromJson(UpdateJson.toJson(original))
        assertEquals(original, restored)
    }

    @Test
    fun hasUpdateFor_onlyStrictlyNewerCounts() {
        val status = UpdateJson.fromJson(
            """{"versionCode":6,"versionName":"1.1.4","apkUrl":"https://example.com/a.apk"}"""
        )
        requireNotNull(status)
        assertTrue(status.hasUpdateFor(5))
        assertFalse(status.hasUpdateFor(6))
        assertFalse(status.hasUpdateFor(7))
    }

    @Test
    fun missingVersionCodeIsTreatedAsNoUpdateRatherThanCrash() {
        val broken = UpdateJson.fromJson("""{"versionName":"x","apkUrl":"https://example.com/a.apk"}""")
        assertNull(broken)
    }
}