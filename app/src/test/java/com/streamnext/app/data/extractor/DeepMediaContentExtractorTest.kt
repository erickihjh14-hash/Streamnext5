package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// JUnit puro (sin Robolectric): los parsers son funciones puras sobre HTML/JSON.
// Así corre también en Linux aarch64, donde el native runtime de Robolectric no existe.
class DeepMediaContentExtractorTest {

    @Test
    fun vimeo_playerConfig_hlsFirst_progressivesWithQuality() {
        val html = """
            <script>window.playerConfig={"request":{"files":{
              "progressive":[{"profile":"136","width":1280,"height":720,"quality":"720p","url":"https:\/\/files.vimeo.com\/720.mp4?token=a"}],
              "hls":{"url":"https:\/\/skyfire.vimeo.com\/master.m3u8?token=b","cdns":{"akamai":"x"}}
            }}}</script>
        """.trimIndent()
        val streams = DeepMediaContentExtractor.extractVimeoStreams(html, "https://vimeo.com/123456789")
        assertEquals(2, streams.size)
        assertTrue(streams.first().url.contains("master.m3u8"))
        assertTrue(streams.first().isDirectMedia)
        assertTrue(streams.first().label.contains("HLS"))
        assertTrue(streams.any { it.url.contains("720.mp4") && it.label.contains("720p") })
    }

    @Test
    fun drive_previewSignedUrlAndUcFallback() {
        val fileId = "1aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789"
        val preview = """<a href="https://drive.usercontent.google.com/download?id=$fileId&amp;export=download&amp;confirm=t">dl</a>"""
        val streams = DeepMediaContentExtractor.extractDriveStreams(preview, "https://drive.google.com/file/d/$fileId/view")
        assertTrue(streams.any { it.url.contains("usercontent.google.com") })
        assertTrue(streams.any { it.url == "https://drive.google.com/uc?export=download&id=$fileId" })
        assertTrue(streams.all { it.isDirectMedia })
        assertEquals(fileId, DeepMediaContentExtractor.extractDriveFileId("https://drive.google.com/open?id=$fileId"))
    }

    @Test
    fun telegram_ogVideoDirecto() {
        val html = """
            <html><head>
              <meta property="og:video" content="https://t.me/channel/42/files/video.mp4?stream=1">
            </head></html>
        """.trimIndent()
        val streams = DeepMediaContentExtractor.extractTelegramStreams(html, "https://t.me/channel/42")
        assertTrue(streams.any { it.url.contains("video.mp4") && it.isDirectMedia })
    }

    @Test
    fun youtube_normalizaACualquieraDeLasFormas() {
        val a = DeepMediaContentExtractor.extractYouTubeStream("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        val b = DeepMediaContentExtractor.extractYouTubeStream("https://youtu.be/dQw4w9WgXcQ?t=9")
        val c = DeepMediaContentExtractor.extractYouTubeStream("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        listOf(a, b, c).forEach {
            assertEquals("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?rel=0", it?.url)
            assertFalse(it!!.isDirectMedia)
        }
        assertNull(DeepMediaContentExtractor.extractYouTubeStream("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun metasGenericas_twitterPlayerStreamDirecto() {
        val html = """<meta name="twitter:player:stream" content="https://cdn.example.com/movie/index.m3u8?tok=1">"""
        val streams = DeepMediaContentExtractor.extractSocialMetaStreams(html, "https://example.com/post/1")
        assertTrue(streams.any { it.url.contains("index.m3u8") && it.isDirectMedia })
    }

    @Test
    fun extensionlessHls_esDirectoYTieneMimeHls() {
        val signed = "https://cdn.example.com/v/playlist?token=abc&expires=999"
        assertTrue(VideoStreamExtractor.isDirectVideoUrl(signed))
        assertEquals("application/x-mpegURL", VideoStreamExtractor.inferMimeType(signed))
        assertEquals(
            "application/x-mpegURL",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/get?format=m3u8&id=7")
        )
        assertEquals(
            "application/dash+xml",
            VideoStreamExtractor.inferMimeType("https://cdn.example.com/get?format=mpd&id=7")
        )
        // Una página normal sin firma NO debe colarse como directa.
        assertFalse(VideoStreamExtractor.isDirectVideoUrl("https://example.com/playlist"))
    }

    @Test
    fun uqloadVc_incluyeEspejosYSabeQueEsHostConocido() {
        val url = "https://uqload.vc/e/abc123XYZ9"
        assertTrue(VideoHostMirrorResolver.isKnownVideoEmbedHost(url))
        val mirrors = VideoHostMirrorResolver.buildMirrorUrls(url, maxMirrors = 6)
        assertTrue(mirrors.any { it.contains("uqload.net") })
        assertTrue(mirrors.none { it.contains("uqload.vc/") })
    }

    @Test
    fun presupuestoSniffer_alcanzaIntersticialesLentos() {
        val standard = com.streamnext.app.player.ConnectionStabilityPolicy.computeEmbedSnifferWait(isLowEnd = false)
        val lowEnd = com.streamnext.app.player.ConnectionStabilityPolicy.computeEmbedSnifferWait(isLowEnd = true)
        assertTrue(standard.baseWaitMs >= 12_000L)
        assertTrue(standard.maxTotalWaitMs >= 25_000L)
        assertTrue(lowEnd.baseWaitMs >= 15_000L)
        assertTrue(lowEnd.maxTotalWaitMs >= 28_000L)
    }

    @Test
    fun dispatch_porHost_youtubeNoDirecto_demaisDirectos() {
        val yt = DeepMediaContentExtractor.extractDeepStreams("", "https://www.youtube.com/embed/dQw4w9WgXcQ")
        assertEquals(1, yt.size)
        assertFalse(yt.first().isDirectMedia)
    }
}
