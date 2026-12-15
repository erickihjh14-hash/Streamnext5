package com.streamnext.app.data.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests del filtro de peticiones de medio (Opción A: observador de red).
 *
 * Los casos salen de los hosts reales que tu extractor ya soporta: VidHide,
 * Filemoon, VOE, StreamWish, MixDrop, y de las trampas habituales (páginas
 * disfrazadas, segmentos sueltos, anuncios).
 */
class MediaRequestFilterTest {

    private fun typeOf(url: String): MediaStreamType = MediaRequestFilter.classify(url).first
    private fun reasonOf(url: String): MediaRejection = MediaRequestFilter.classify(url).second

    // ---------- lo que SÍ quiero capturar ----------

    @Test
    fun `hls manifest is the best capture`() {
        val (t, r) = MediaRequestFilter.classify("https://cdn.vidhide.pro/hls4/movie_1080p.m3u8?token=abc")
        assertEquals(MediaStreamType.HLS_MANIFEST, t)
        assertEquals(MediaRejection.NONE, r)
        assertTrue(MediaRequestFilter.isCapturable("https://cdn.vidhide.pro/hls4/x.m3u8"))
    }

    @Test
    fun `dash manifest is captured`() {
        assertEquals(
            MediaStreamType.DASH_MANIFEST,
            typeOf("https://cdn.filemoon.sx/dash/stream.mpd")
        )
    }

    @Test
    fun `progressive video is captured`() {
        for (ext in listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v")) {
            assertEquals(
                "debería capturar $ext",
                MediaStreamType.PROGRESSIVE,
                typeOf("https://cdn.example.com/video/file$ext")
            )
        }
    }

    @Test
    fun `api stream without extension is captured`() {
        // StreamWish/VidHide sirven el m3u8 por una ruta sin extensión.
        assertEquals(
            MediaStreamType.RAW_HLS_STREAM,
            typeOf("https://player.example.com/api/get_file?hash=xyz&quality=1080")
        )
    }

    @Test
    fun `manifest-like paths without extension are captured`() {
        assertEquals(
            MediaStreamType.HLS_MANIFEST,
            typeOf("https://cdn.example.com/index/v1-a1/master.txt")
        )
        assertEquals(
            MediaStreamType.HLS_MANIFEST,
            typeOf("https://cdn.example.com/hls/1080/index-v1-a1")
        )
    }

    @Test
    fun `blob urls are captured as raw streams`() {
        assertEquals(MediaStreamType.RAW_HLS_STREAM, typeOf("blob:https://player.example.com/abc-123"))
    }

    // ---------- las trampas que hay que rechazar ----------

    @Test
    fun `html pages disguised as players are rejected`() {
        val (t, r) = MediaRequestFilter.classify("https://sitio.com/embed/player.html?id=9")
        assertEquals(MediaStreamType.NOT_MEDIA, t)
        assertEquals(MediaRejection.PAGE_OR_HTML, r)
    }

    @Test
    fun `lone segments are not playable`() {
        // Un .ts suelto es una pieza del vídeo, no el vídeo.
        val (t, r) = MediaRequestFilter.classify("https://cdn.example.com/hls/1080/seg-00042.ts")
        assertEquals(MediaStreamType.NOT_MEDIA, t)
        assertEquals(MediaRejection.SEGMENT_SUELTO, r)
        assertFalse(MediaRequestFilter.isCapturable("https://cdn.example.com/hls/1080/seg-00042.ts"))
    }

    @Test
    fun `subtitles and audio fragments are not video`() {
        assertFalse(MediaRequestFilter.isCapturable("https://cdn/x/sub_es.vtt"))
        assertFalse(MediaRequestFilter.isCapturable("https://cdn/x/audio.aac"))
    }

    @Test
    fun `images and static assets are not video`() {
        assertFalse(MediaRequestFilter.isCapturable("https://sitio.com/img/logo.png"))
        assertFalse(MediaRequestFilter.isCapturable("https://sitio.com/assets/app.js"))
        assertFalse(MediaRequestFilter.isCapturable("https://sitio.com/poster/123.jpg"))
    }

    @Test
    fun `ad and tracker requests are not video`() {
        assertFalse(MediaRequestFilter.isCapturable("doubleclick.net/pagead/manifest.m3u8"))
        assertFalse(MediaRequestFilter.isCapturable("google-analytics.com/collect?vid=1.mp4"))
    }

    @Test
    fun `ad hosts with scheme are rejected as trackers, not captured`() {
        // Con esquema https un manifiesto de ad pasaba el filtro como HLS real:
        // el observador capturaba el anuncio en vez del stream.
        val (t, r) = MediaRequestFilter.classify("https://doubleclick.net/pagead/manifest.m3u8")
        assertEquals(MediaStreamType.NOT_MEDIA, t)
        assertEquals(MediaRejection.AD_OR_TRACKER, r)
        assertFalse(MediaRequestFilter.isCapturable("https://doubleclick.net/pagead/manifest.m3u8"))
        assertEquals(
            MediaRejection.AD_OR_TRACKER,
            reasonOf("https://www.googlesyndication.com/pagead/ads?client=ca-pub-1")
        )
        assertEquals(
            MediaRejection.AD_OR_TRACKER,
            reasonOf("https://www.google-analytics.com/collect?vid=1")
        )
        assertEquals(
            MediaRejection.AD_OR_TRACKER,
            reasonOf("https://pubads.g.doubleclick.net/gampad/ads?iu=/1234/vast")
        )
    }

    @Test
    fun `legit stream hosts are not mistaken for ads`() {
        assertEquals(
            MediaStreamType.HLS_MANIFEST,
            typeOf("https://cdn.streamhide.com/hls4/movie.m3u8")
        )
        assertEquals(
            MediaStreamType.HLS_MANIFEST,
            typeOf("https://v1.streamwish.com/hls/master.m3u8")
        )
    }

    // ---------- robustez (nunca lanza) ----------

    @Test
    fun `empty and non-http are rejected without exception`() {
        assertEquals(MediaRejection.EMPTY, reasonOf(""))
        assertEquals(MediaRejection.EMPTY, reasonOf("   "))
        assertEquals(MediaRejection.NOT_HTTP, reasonOf("ftp://cdn/video.mp4"))
        assertEquals(MediaRejection.NOT_HTTP, reasonOf("javascript:void(0)"))
    }

    @Test
    fun `anything unknown is rejected prudently`() {
        assertEquals(MediaRejection.UNKNOWN, reasonOf("https://sitio.com/pagina/desconocida"))
        assertEquals(MediaRejection.UNKNOWN, reasonOf("https://sitio.com/"))
    }

    @Test
    fun `query strings and fragments do not break classification`() {
        assertEquals(
            MediaStreamType.HLS_MANIFEST,
            typeOf("https://cdn.example.com/stream.m3u8?token=a=b&c=d#frag")
        )
        // Una página con query que parece m3u8 pero termina en .html: rechazada.
        assertEquals(MediaRejection.PAGE_OR_HTML, reasonOf("https://x.com/p.html?f=.m3u8"))
    }

    @Test
    fun `uppercase and mixed case are handled`() {
        assertEquals(
            MediaStreamType.PROGRESSIVE,
            typeOf("https://CDN.Example.COM/Video/MOVIE.MP4")
        )
    }
}