package com.streamnext.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruebas de la monetización por suscripción (planes Lite/Pro/Ultra) y de la
 * sección de deportes. Lógica pura: mismo estándar que el resto del proyecto.
 */
class SubscriptionAndSportsTest {

    // ---------------- Planes ----------------

    @Test
    fun planPrices_areTheOnesTheUserAskedFor() {
        assertEquals(0, SubscriptionPlan.FREE.priceMxn)
        assertEquals(5, SubscriptionPlan.LITE.priceMxn)
        assertEquals(20, SubscriptionPlan.PRO.priceMxn)
        assertEquals(50, SubscriptionPlan.ULTRA.priceMxn)
    }

    @Test
    fun priceLabels_showMxnAndMonth() {
        assertEquals("Gratis", SubscriptionPlan.FREE.priceLabel)
        assertEquals("$5 MXN/mes", SubscriptionPlan.LITE.priceLabel)
        assertEquals("$20 MXN/mes", SubscriptionPlan.PRO.priceLabel)
        assertEquals("$50 MXN/mes", SubscriptionPlan.ULTRA.priceLabel)
    }

    @Test
    fun fromId_isCaseInsensitiveAndFallsBackToFree() {
        assertEquals(SubscriptionPlan.LITE, SubscriptionPlan.fromId("lite"))
        assertEquals(SubscriptionPlan.PRO, SubscriptionPlan.fromId(" PRO "))
        assertEquals(SubscriptionPlan.ULTRA, SubscriptionPlan.fromId("ultra"))
        assertEquals(SubscriptionPlan.FREE, SubscriptionPlan.fromId(null))
        assertEquals(SubscriptionPlan.FREE, SubscriptionPlan.fromId("inexistente"))
    }

    @Test
    fun paidPlans_areExactlyThree() {
        val paid = SubscriptionPlan.PAID
        assertEquals(3, paid.size)
        assertTrue(paid.containsAll(listOf(SubscriptionPlan.LITE, SubscriptionPlan.PRO, SubscriptionPlan.ULTRA)))
        assertFalse(SubscriptionPlan.FREE.isPaid)
    }

    @Test
    fun upgradePrice_chargesOnlyTheDifference() {
        assertEquals(5, SubscriptionPlan.upgradePrice(SubscriptionPlan.FREE, SubscriptionPlan.LITE))
        assertEquals(15, SubscriptionPlan.upgradePrice(SubscriptionPlan.LITE, SubscriptionPlan.PRO))
        assertEquals(30, SubscriptionPlan.upgradePrice(SubscriptionPlan.PRO, SubscriptionPlan.ULTRA))
        assertEquals(50, SubscriptionPlan.upgradePrice(SubscriptionPlan.FREE, SubscriptionPlan.ULTRA))
        // Bajando de plan nunca se cobra de más.
        assertEquals(0, SubscriptionPlan.upgradePrice(SubscriptionPlan.ULTRA, SubscriptionPlan.LITE))
    }

    @Test
    fun isUpgrade_onlyTrueWhenGoingUp() {
        assertTrue(SubscriptionPlan.isUpgrade(SubscriptionPlan.FREE, SubscriptionPlan.PRO))
        assertTrue(SubscriptionPlan.isUpgrade(SubscriptionPlan.LITE, SubscriptionPlan.ULTRA))
        assertFalse(SubscriptionPlan.isUpgrade(SubscriptionPlan.ULTRA, SubscriptionPlan.FREE))
        assertFalse(SubscriptionPlan.isUpgrade(SubscriptionPlan.PRO, SubscriptionPlan.PRO))
    }

    @Test
    fun subscriptionState_paidOnlyWhenActiveAndPaid() {
        assertFalse(SubscriptionState.NONE.isPaid)
        val active = SubscriptionState(
            plan = SubscriptionPlan.PRO,
            isActive = true,
            sinceMs = 1L,
            receiptId = "TEST-PRO-1"
        )
        assertTrue(active.isPaid)
        // Plan de pago pero compra no activada: no debe contar como pagada.
        assertFalse(active.copy(isActive = false).isPaid)
        // Gratis "activo" tampoco.
        assertFalse(active.copy(plan = SubscriptionPlan.FREE).isPaid)
    }

    // ---------------- Gateway de prueba ----------------

    @Test
    fun simulatedGateway_emitsUsableReceipt() = runBlockingTest {
        val gateway = SimulatedBillingGateway(purchaseDelayMs = 0L)
        assertTrue(gateway.isAvailable)
        val receipt = gateway.purchase(SubscriptionPlan.LITE, 5)
        assertTrue(receipt.ok)
        assertTrue(receipt.isTest)
        assertTrue(receipt.receiptId.startsWith("TEST-LITE-"))
    }

    // ---------------- Deportes ----------------

    @Test
    fun sportsFilter_detectsCommonSportsText() {
        assertTrue(SportsFilter.isSports("Deportes"))
        assertTrue(SportsFilter.isSports("Futbol en vivo 2"))
        assertTrue(SportsFilter.isSports("Champions League"))
        assertTrue(SportsFilter.isSports("UFC Fight Night"))
        assertTrue(SportsFilter.isSports("Formula 1 carrera"))
    }

    @Test
    fun sportsFilter_ignoresNonSports() {
        assertFalse(SportsFilter.isSports(null))
        assertFalse(SportsFilter.isSports(""))
        assertFalse(SportsFilter.isSports("Películas de estrenos"))
        assertFalse(SportsFilter.isSports("Serie de drama 2024"))
        assertFalse(SportsFilter.isSports("Noticias internacionales"))
    }

    @Test
    fun sportsFilter_normalizesAccents() {
        assertTrue(SportsFilter.isSports("Fútbol americano"))
        assertTrue(SportsFilter.isSports("Béisbol de la liga"))
        assertEquals("deportes en vivo", SportsFilter.normalize("  Deportes EN Vivo  "))
    }

    @Test
    fun sportsFilter_filtersLists() {
        val items = listOf(
            "Deportes HD",
            "Cine de terror",
            "Futbol en vivo",
            "Noticias 24h"
        )
        val only = SportsFilter.filterSports(items) { it }
        assertEquals(listOf("Deportes HD", "Futbol en vivo"), only)
    }

    @Test
    fun sportsFilter_wordMundialNeedsExtraSignal() {
        // "Mundial" solo es ambiguo cuando no hay más contexto.
        assertFalse(SportsFilter.isSports("Mundial de fantasia"))
        assertTrue(SportsFilter.isSports("Mundial de futbol"))
    }

    // ---------------- EPG ----------------

    @Test
    fun xmltvParser_readsProgramsAndTimes() {
        val xml = """
            <tv>
              <programme channel="espn" start="20261214200000 +0000" stop="20261214220000 +0000">
                <title>Partido de futbol</title>
                <desc>El clasico</desc>
              </programme>
              <programme channel="fox" start="20261214200000 -0600" stop="20261214230000 -0600">
                <title>Pelicula</title>
              </programme>
            </tv>
        """.trimIndent()
        val programs = XmltvParser.parse(xml)
        assertEquals(2, programs.size)
        val sports = programs.first { it.channelId == "espn" }
        assertEquals("Partido de futbol", sports.title)
        assertEquals("El clasico", sports.description)
        // 20:00 +0000 = 20:00 UTC.
        assertNotNull(XmltvParser.parseXmltvTime("20261214200000 +0000"))
        // El offset negativo (-0600) debe adelantar el epoch ms.
        val fox = programs.first { it.channelId == "fox" }
        val espnStart = XmltvParser.parseXmltvTime("20261214200000 +0000")!!
        val foxStart = XmltvParser.parseXmltvTime("20261214200000 -0600")!!
        assertTrue(foxStart > espnStart)
        assertTrue(fox.endMs > fox.startMs)
    }

    @Test
    fun xmltvParser_nowAndNext() {
        val now = 1_000_000L
        val programs = listOf(
            XmltvParser.GuideProgram("c1", "Anterior", startMs = now - 60_000L, endMs = now - 10_000L),
            XmltvParser.GuideProgram("c1", "Ahora", startMs = now - 10_000L, endMs = now + 10_000L),
            XmltvParser.GuideProgram("c1", "Despues", startMs = now + 10_000L, endMs = now + 60_000L)
        )
        val (live, next) = XmltvParser.nowAndNext(programs, "c1", now)
        assertNotNull(live)
        assertEquals("Ahora", live?.title)
        assertNotNull(next)
        assertEquals("Despues", next?.title)
    }

    @Test
    fun xmltvParser_badInputReturnsEmpty() {
        assertTrue(XmltvParser.parse("").isEmpty())
        assertTrue(XmltvParser.parse("<tv></tv>").isEmpty())
        assertTrue(XmltvParser.parse("no es xml").isEmpty())
    }

    // ---------------- Avisos de episodios nuevos ----------------

    @Test
    fun episodeDetector_flagsOnlyGrowth() {
        val known = mapOf("serie-a" to 8)
        val current = mapOf(
            "serie-a" to ("Serie A" to 10),
            "serie-b" to ("Serie B" to 3)
        )
        val updates = EpisodeUpdateDetector.detect(known, current)
        // Solo la serie conocida que creció notifica; la nueva no (aún no se sigue).
        assertEquals(1, updates.size)
        val update = updates.first()
        assertEquals("serie-a", update.seriesKey)
        assertEquals(2, update.newEpisodes)
        assertEquals(10, update.currentCount)
    }

    @Test
    fun episodeDetector_ignoresShrinkingOrEqual() {
        val known = mapOf("serie-a" to 10)
        val current = mapOf("serie-a" to ("Serie A" to 9))
        assertTrue(EpisodeUpdateDetector.detect(known, current).isEmpty())
        assertEquals(10, known["serie-a"])
    }

    @Test
    fun episodeDetector_keyIsStableAndQueryAgnostic() {
        val a = EpisodeUpdateDetector.seriesKey("https://sitio.com/serie/x?temp=1", "Serie X")
        val b = EpisodeUpdateDetector.seriesKey("https://sitio.com/serie/x", "Serie X")
        assertEquals(a, b)
        assertTrue(a.startsWith("https://sitio.com/serie/x"))
    }

    // ---------------- Auto-actualización ----------------

    @Test
    fun updateChecker_comparesVersions() {
        assertTrue(GitHubUpdateChecker.isNewerVersion("v1.1.3", "1.1.2"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("1.2.0", "1.1.9"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("2.0.0-rc1", "1.9.9"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("1.1.2", "1.1.2"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("1.1.1", "1.1.2"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v1.0.0", "1.1.2"))
    }

    @Test
    fun updateChecker_parsesReleaseJson() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Version 1.2.0",
              "html_url": "https://github.com/user/repo/releases/tag/v1.2.0",
              "assets": [
                {"name": "app-debug.apk", "browser_download_url": "https://example.com/app-debug.apk"},
                {"name": "notas.txt", "browser_download_url": "https://example.com/notas.txt"}
              ]
            }
        """.trimIndent()
        val info = GitHubUpdateChecker.parseLatestReleaseJson(json)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals("v1.2.0", info.latestVersion)
        assertEquals("https://example.com/app-debug.apk", info.apkDownloadUrl)
        assertEquals("Version 1.2.0", info.releaseName)
    }

    @Test
    fun updateChecker_badJsonReturnsNull() {
        assertNull(GitHubUpdateChecker.parseLatestReleaseJson("no json"))
        assertNull(GitHubUpdateChecker.parseLatestReleaseJson("{}"))
    }

    // ---------------- Telemetría anónima ----------------

    @Test
    fun telemetry_onlyKeepsHostNotFullUrl() {
        assertEquals("cdn.vidhide.pro", PlaybackTelemetry.hostOf("https://cdn.vidhide.pro/v/x.mp4?token=abc"))
        assertEquals("servidor.ejemplo", PlaybackTelemetry.hostOf("http://servidor.ejemplo:8080/embed"))
        assertEquals("desconocido", PlaybackTelemetry.hostOf("no-es-url"))
    }

    @Test
    fun telemetry_categoriesAreClosed() {
        assertEquals("http_403", PlaybackTelemetry.sanitizeCategory("Error 403 Forbidden"))
        assertEquals("timeout", PlaybackTelemetry.sanitizeCategory("Read timeout agotado"))
        assertEquals("embed_only", PlaybackTelemetry.sanitizeCategory("sin verificar"))
        assertEquals("dead", PlaybackTelemetry.sanitizeCategory("host caido"))
        assertEquals("other", PlaybackTelemetry.sanitizeCategory("algo raro"))
    }

    @Test
    fun telemetry_eventCarriesNoPersonalData() {
        val event = PlaybackTelemetry.Event(
            kind = "playback_failure",
            host = "cdn.ejemplo",
            category = "timeout"
        ).toMap("1.1.3")
        // Solo 5 campos controlados: nunca URL, título ni cuenta.
        assertEquals(5, event.size)
        assertTrue(event.containsKey("kind"))
        assertTrue(event.containsKey("host"))
        assertTrue(event.containsKey("category"))
        assertTrue(event.containsKey("atMs"))
        assertTrue(event.containsKey("appVersion"))
    }
}

/** Helper mínimo para no arrastrar dependencias de test extra. */
private fun runBlockingTest(body: suspend () -> Unit) {
    kotlinx.coroutines.runBlocking { body() }
}

private fun assertNull(value: Any?) {
    org.junit.Assert.assertNull(value)
}

private fun assertNotNull(value: Any?) {
    org.junit.Assert.assertNotNull(value)
}