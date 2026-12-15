package com.streamnext.app.player

import com.streamnext.app.data.extractor.StreamProbeResult
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.ExtractedStream
import com.streamnext.app.data.model.ExtractedSubtitle
import com.streamnext.app.data.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeMediaIntegrityGuardTest {

    @Test
    fun detectProbeDamageReason_discardsOnlyCorruptStubsHtmlErrorPagesAndBrokenShortHls() {
        // Tiny 24 KB stub MP4 must be discarded as corrupt/incomplete (< 64 KB)
        val corruptStubMp4 = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/movie.mp4",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "video/mp4",
            contentLengthBytes = 24_000L,
            payloadPreview = ""
        )
        assertNotNull(corruptStubMp4)

        // Valid 250 KB video or healthy 850 MB MP4 is preserved
        val validSmallMp4 = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/short-ep.mp4",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "video/mp4",
            contentLengthBytes = 250_000L,
            payloadPreview = ""
        )
        assertNull(validSmallMp4)

        val healthyMp4 = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/movie-full.mp4",
            expectDirectMedia = true,
            statusCode = 206,
            contentType = "video/mp4",
            contentLengthBytes = 850_000_000L,
            payloadPreview = ""
        )
        assertNull(healthyMp4)

        // HTML 200 response masquerading as .m3u8 must be discarded
        val htmlMasquerade = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/master.m3u8",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "text/html; charset=utf-8",
            contentLengthBytes = 12_000L,
            payloadPreview = "<!DOCTYPE html><html><body>File deleted</body></html>"
        )
        assertNotNull(htmlMasquerade)

        // Empty VOD HLS playlist without segments must be discarded
        val emptyVodHls = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/index.m3u8",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "application/vnd.apple.mpegurl",
            contentLengthBytes = 64L,
            payloadPreview = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-ENDLIST\n"
        )
        assertNotNull(emptyVodHls)

        // Short 20s VOD HLS error clip (< 90s) must be discarded
        val shortVodHls = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/trailer.m3u8",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "application/vnd.apple.mpegurl",
            contentLengthBytes = 512L,
            payloadPreview = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.0,\ns1.ts\n#EXTINF:10.0,\ns2.ts\n#EXT-X-ENDLIST\n"
        )
        assertNotNull(shortVodHls)

        // Valid Master Playlist passes
        val validMaster = NativeMediaIntegrityGuard.detectProbeDamageReason(
            url = "https://cdn.example.test/master.m3u8",
            expectDirectMedia = true,
            statusCode = 200,
            contentType = "application/vnd.apple.mpegurl",
            contentLengthBytes = 300L,
            payloadPreview = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=4200000,RESOLUTION=1920x1080\n1080.m3u8\n"
        )
        assertNull(validMaster)
    }

    @Test
    fun filterAndPrioritizeNativeStreams_preservesAllValidOptionsRanksSpanishFirstAndDiscardsOnlyCorruptAndTrailers() {
        val damagedStream = ExtractedStream(
            label = "Servidor Latino HD",
            url = "https://cdn.test/damaged-lat.m3u8",
            isDirectMedia = true
        )
        val foreignRaw = ExtractedStream(
            label = "Server English RAW",
            url = "https://cdn.test/english-raw.m3u8",
            isDirectMedia = true,
            isVerified = true
        )
        val voseWithSubs = ExtractedStream(
            label = "Servidor Original",
            url = "https://cdn.test/original-sub.m3u8",
            isDirectMedia = true,
            isVerified = true,
            subtitleTracks = listOf(
                ExtractedSubtitle(url = "https://cdn.test/subs/es.vtt", language = "es", label = "Español")
            )
        )
        val spanishLatino = ExtractedStream(
            label = "[Cuevana] Audio Latino 1080p",
            url = "https://cdn.test/latino-1080.m3u8",
            isDirectMedia = true,
            isVerified = true
        )
        val backupEmbed = ExtractedStream(
            label = "Servidor Respaldo Embed",
            url = "https://vidhide.test/e/movie123",
            isDirectMedia = false
        )
        val trailerStream = ExtractedStream(
            label = "Trailer Oficial Español",
            url = "https://cdn.test/trailer.mp4",
            isDirectMedia = true
        )

        val probes = mapOf(
            damagedStream.url to StreamProbeResult(
                reachable = false,
                statusCode = 200,
                isHardDead = true,
                isDamagedOrIncomplete = true,
                damageReason = "Manifiesto HLS corrupto"
            )
        )

        val outcome = NativeMediaIntegrityGuard.filterAndPrioritizeNativeStreams(
            streams = listOf(damagedStream, foreignRaw, trailerStream, backupEmbed, voseWithSubs, spanishLatino),
            mediaType = MediaType.MOVIE,
            probesByUrl = probes
        )

        // Only genuinely corrupt & trailer streams are discarded; foreign & backup embed options are PRESERVED!
        assertEquals(4, outcome.acceptedStreams.size)
        assertEquals(spanishLatino.url, outcome.acceptedStreams[0].url)
        assertEquals(voseWithSubs.url, outcome.acceptedStreams[1].url)
        assertEquals(foreignRaw.url, outcome.acceptedStreams[2].url)
        assertEquals(backupEmbed.url, outcome.acceptedStreams[3].url)
        assertTrue(outcome.discardedReasonsByUrl.containsKey(damagedStream.url))
        assertTrue(outcome.discardedReasonsByUrl.containsKey(trailerStream.url))
        assertFalse(outcome.discardedReasonsByUrl.containsKey(foreignRaw.url))
        assertFalse(outcome.discardedReasonsByUrl.containsKey(backupEmbed.url))

        // rankAndDeduplicateStreams in VideoStreamExtractor preserves all valid streams with Spanish > VOSE > Foreign order
        val ranked = VideoStreamExtractor.rankAndDeduplicateStreams(listOf(foreignRaw, voseWithSubs, spanishLatino))
        assertEquals(3, ranked.size)
        assertEquals(spanishLatino.url, ranked[0].url)
        assertEquals(voseWithSubs.url, ranked[1].url)
        assertEquals(foreignRaw.url, ranked[2].url)
    }

    @Test
    fun runtimeIntegrityChecks_rejectOnlyCorruptShortClipsMissingVideoAndPrematureCutoffsWhilePreservingMediumVideos() {
        // Error clip < 90s discarded when alternatives exist
        val clip = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.SERIES,
            durationMs = 45_000L,
            videoWidth = 1920,
            videoHeight = 1080,
            hasVideoTrack = true,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse(clip.isValid)

        // Medium 15 min movie/short film is PRESERVED (never discarded solely for duration!)
        val mediumMovie = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 15L * 60_000L,
            videoWidth = 1920,
            videoHeight = 1080,
            hasVideoTrack = true,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertTrue(mediumMovie.isValid)

        // Full 110 min movie passes
        val fullMovie = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 110L * 60_000L,
            videoWidth = 1920,
            videoHeight = 1080,
            hasVideoTrack = true,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertTrue(fullMovie.isValid)

        // Damaged stream with audio only (no video track) discarded
        val brokenNoVideo = NativeMediaIntegrityGuard.checkReadyIntegrity(
            mediaType = MediaType.MOVIE,
            durationMs = 95L * 60_000L,
            videoWidth = 0,
            videoHeight = 0,
            hasVideoTrack = false,
            hasAudioTrack = true,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse(brokenNoVideo.isValid)

        // Premature STATE_ENDED at 18 min of a 90 min movie (without manual seek) -> triggers recovery/failover!
        val premature = NativeMediaIntegrityGuard.checkPrematureEnding(
            mediaType = MediaType.MOVIE,
            currentPositionMs = 18L * 60_000L,
            durationMs = 90L * 60_000L,
            userSeekedNearEnd = false,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse(premature.isValid)

        // Normal ending after 88 min of a 90 min movie -> valid
        val normalEnd = NativeMediaIntegrityGuard.checkPrematureEnding(
            mediaType = MediaType.MOVIE,
            currentPositionMs = 88L * 60_000L,
            durationMs = 90L * 60_000L,
            userSeekedNearEnd = false,
            hasAlternativeStreamsOrSearch = true
        )
        assertTrue(normalEnd.isValid)
    }

    @Test
    fun resolvePreferredTrackAction_prefersSpanishAudioThenOriginalWithSpanishSubs() {
        // Case 1: Multi-audio with Spanish -> selects Spanish audio
        val multiWithSpanish = NativeMediaIntegrityGuard.resolvePreferredTrackAction(
            audioTracks = listOf(
                TrackDescriptor(language = "en", label = "English"),
                TrackDescriptor(language = "es-419", label = "Español Latino")
            ),
            textTracks = listOf(
                TrackDescriptor(language = "es", label = "Español")
            )
        )
        assertEquals(TrackLanguageDecision.SPANISH_AUDIO_SELECTED, multiWithSpanish)

        // Case 2: Original Japanese audio + Spanish subtitles -> activates Original + Spanish Subs
        val originalWithSpanishSubs = NativeMediaIntegrityGuard.resolvePreferredTrackAction(
            audioTracks = listOf(
                TrackDescriptor(language = "ja", label = "Japanese")
            ),
            textTracks = listOf(
                TrackDescriptor(language = "en", label = "English"),
                TrackDescriptor(language = "spa", label = "Español Latino")
            )
        )
        assertEquals(TrackLanguageDecision.ORIGINAL_AUDIO_WITH_SPANISH_SUBS, originalWithSpanishSubs)

        // Case 3: English audio with NO Spanish subs -> flags FOREIGN_NO_SPANISH_SUBS
        val foreignNoSubs = NativeMediaIntegrityGuard.resolvePreferredTrackAction(
            audioTracks = listOf(TrackDescriptor(language = "en", label = "English")),
            textTracks = listOf(TrackDescriptor(language = "fr", label = "Français"))
        )
        assertEquals(TrackLanguageDecision.FOREIGN_NO_SPANISH_SUBS, foreignNoSubs)
    }

    @Test
    fun extractSubtitlesFromHtml_extractsVttAndSrtAndPrioritizesSpanishFirst() {
        val html = """
            <html><body>
            <video>
              <track kind="subtitles" srclang="en" label="English" src="/subs/en.vtt" />
              <track kind="subtitles" srclang="es" label="Español Latino" src="/subs/latino.vtt" />
            </video>
            <script>
              jwplayer().setup({
                tracks: [{ file: "https://cdn.example.test/sub_castellano.srt", label: "Castellano" }]
              });
            </script>
            </body></html>
        """.trimIndent()

        val subs = NativeMediaIntegrityGuard.extractSubtitlesFromHtml(html, "https://player.example.test/e/123")
        assertEquals(3, subs.size)
        assertTrue(NativeMediaIntegrityGuard.isSpanishSubtitle(subs[0]))
        assertTrue(NativeMediaIntegrityGuard.isSpanishSubtitle(subs[1]))
        assertEquals("https://player.example.test/subs/latino.vtt", subs[0].url)
        assertEquals("https://cdn.example.test/sub_castellano.srt", subs[1].url)
        assertEquals("application/x-subrip", subs[1].mimeType)
    }

    @Test
    fun stayStrictlyNative_preventsAutoEscalationBeyondFastCascade() {
        assertFalse(
            PlaybackCascadeEngine.shouldAutoEscalateToDeepNative(
                mode = PlaybackEngineMode.AUTO_CASCADE,
                isOffline = false,
                hasAutoEscalatedDeepNative = false,
                bestDeepNativeTargetUrl = "https://embed.example.test/e/123",
                stayStrictlyNative = true
            )
        )
    }

    @Test
    fun detectProbeDamageReason_preservesDisguisedPlayableStreamsAndDiscardsDeadXmlTextJsonPayloads() {
        // Image-cloaked HLS CDN (Content-Type: image/png, valid #EXTM3U master playlist) MUST be preserved
        assertNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/stream/index.png",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "image/png",
                contentLengthBytes = 512L,
                payloadPreview = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1920x1080\nchunk.png\n"
            )
        )

        // Image-cloaked MP4 CDN (Content-Type: image/jpeg, ftyp box present) MUST be preserved
        assertNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/video/segment_proxy.jpg",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "image/jpeg",
                contentLengthBytes = 12_000_000L,
                payloadPreview = "\u0000\u0000\u0000\u0018ftypmp42\u0000\u0000\u0000\u0000mp42isom"
            )
        )

        // .m3u8 URL redirecting to direct MP4 must NOT be discarded as corrupt HLS
        assertNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/master.m3u8",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "video/mp4",
                contentLengthBytes = 420_000_000L,
                payloadPreview = "\u0000\u0000\u0000\u0020ftypisom\u0000\u0000\u0002\u0000isomiso2"
            )
        )

        // Low-latency HLS playlist with #EXT-X-PART segments MUST be preserved
        assertNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/live/llhls.m3u8",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "application/vnd.apple.mpegurl",
                contentLengthBytes = 1024L,
                payloadPreview = "#EXTM3U\n#EXT-X-VERSION:9\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXT-X-PART:DURATION=0.5,URI=\"p1.m4s\"\n#EXT-X-ENDLIST\n"
            )
        )

        // S3 / R2 XML <Error> AccessDenied payload MUST be discarded
        assertNotNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/movie.mp4",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "application/xml",
                contentLengthBytes = 243L,
                payloadPreview = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>AccessDenied</Code><Message>Access Denied</Message></Error>"
            )
        )

        // text/plain dead video message MUST be discarded
        assertNotNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/movie.mp4",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "text/plain; charset=utf-8",
                contentLengthBytes = 28L,
                payloadPreview = "File was deleted or expired"
            )
        )

        // JSON error response masquerading as media MUST be discarded
        assertNotNull(
            NativeMediaIntegrityGuard.detectProbeDamageReason(
                url = "https://cdn.example.test/stream.m3u8",
                expectDirectMedia = true,
                statusCode = 200,
                contentType = "application/json",
                contentLengthBytes = 42L,
                payloadPreview = "{\"error\":\"Stream signature expired\"}"
            )
        )
    }

    @Test
    fun checkPrematureEnding_catchesImmediateZeroTo800msCutoffsWhilePreservingNormalEndings() {
        // Immediate 0ms-500ms truncated cutoff with unknown duration MUST trigger failover
        val immediateCutoff = NativeMediaIntegrityGuard.checkPrematureEnding(
            mediaType = MediaType.MOVIE,
            currentPositionMs = 450L,
            durationMs = -1L,
            userSeekedNearEnd = false,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse(immediateCutoff.isValid)

        // 0ms cutoff on known short stream MUST also trigger failover
        val zeroMsCutoff = NativeMediaIntegrityGuard.checkPrematureEnding(
            mediaType = MediaType.SERIES,
            currentPositionMs = 0L,
            durationMs = 40_000L,
            userSeekedNearEnd = false,
            hasAlternativeStreamsOrSearch = true
        )
        assertFalse(zeroMsCutoff.isValid)

        // Live stream ending normally is never flagged premature
        val liveEnd = NativeMediaIntegrityGuard.checkPrematureEnding(
            mediaType = MediaType.LIVE,
            currentPositionMs = 450L,
            durationMs = -1L,
            userSeekedNearEnd = false,
            hasAlternativeStreamsOrSearch = true
        )
        assertTrue(liveEnd.isValid)
    }

    @Test
    fun isLikelyNonVideoAssetOrSegmentOrTrailer_preservesDisguisedTxtManifestsAndMovieSlugsWhileRejectingTrailersAndSegments() {
        // Disguised HLS .txt manifests MUST be preserved
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/hls/playlist.txt"))
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/vod/chunklist.txt?token=abc"))
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/m3u8/stream.txt"))
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/master.txt"))

        // Movie titles containing trailer/preview words MUST NOT be falsely rejected
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/movies/trailer-park-boys-1080p.mp4"))
        assertFalse(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/movies/the-preview-2024.mp4"))

        // Plain non-video .txt, actual trailers, ad bumpers, and single .ts segments MUST still be rejected
        assertTrue(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/robots.txt"))
        assertTrue(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/trailer.mp4"))
        assertTrue(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/sample.m3u8"))
        assertTrue(VideoStreamExtractor.isLikelyNonVideoAssetOrSegmentOrTrailer("https://cdn.test/seg-001.ts"))
    }
}
