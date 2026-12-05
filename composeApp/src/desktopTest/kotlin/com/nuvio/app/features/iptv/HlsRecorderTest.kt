package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HlsRecorderTest {
    @Test
    fun `a live media playlist is parsed with absolute segment urls`() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:120
            #EXTINF:6.0,
            seg120.ts
            #EXTINF:6.0,
            /abs/seg121.ts
            #EXTINF:6.0,
            https://cdn.example/seg122.ts
            """.trimIndent(),
            "https://live.example/hls/channel/index.m3u8",
        )!!

        assertTrue(playlist.isLive)
        assertEquals(6, playlist.targetDurationSeconds)
        assertEquals(3, playlist.segments.size)
        assertEquals("https://live.example/hls/channel/seg120.ts", playlist.segments[0].url)
        assertEquals("https://live.example/abs/seg121.ts", playlist.segments[1].url)
        assertEquals("https://cdn.example/seg122.ts", playlist.segments[2].url)
        // Sequence numbers start at the media sequence so a re-read can be recognised.
        assertEquals(120L, playlist.segments[0].sequence)
        assertEquals(122L, playlist.segments[2].sequence)
    }

    @Test
    fun `a playlist with endlist is not live`() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            a.ts
            #EXT-X-ENDLIST
            """.trimIndent(),
            "https://example/index.m3u8",
        )!!

        assertFalse(playlist.isLive)
    }

    @Test
    fun `segment durations are read`() {
        val playlist = parseHlsPlaylist(
            """
            #EXTM3U
            #EXTINF:9.009,Some title
            a.ts
            #EXTINF:3,
            b.ts
            """.trimIndent(),
            "https://example/index.m3u8",
        )!!

        assertEquals(9.009, playlist.segments[0].durationSeconds)
        assertEquals(3.0, playlist.segments[1].durationSeconds)
    }

    @Test
    fun `a master playlist has no segments`() {
        assertNull(
            parseHlsPlaylist(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
                low/index.m3u8
                """.trimIndent(),
                "https://example/master.m3u8",
            ),
        )
    }

    @Test
    fun `something that is not a playlist is rejected`() {
        assertNull(parseHlsPlaylist("<html>error</html>", "https://example/x.m3u8"))
        assertNull(parseHlsPlaylist("", "https://example/x.m3u8"))
    }

    @Test
    fun `the highest variant up to 1080p is chosen`() {
        val variant = pickHlsVariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480
            480/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            1080/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160
            2160/index.m3u8
            """.trimIndent(),
            "https://example/master.m3u8",
        )

        // 4K is skipped: recording it would cost disk and gain nothing.
        assertEquals("https://example/1080/index.m3u8", variant)
    }

    @Test
    fun `a master playlist with only 4k still yields a variant`() {
        val variant = pickHlsVariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160
            2160/index.m3u8
            """.trimIndent(),
            "https://example/master.m3u8",
        )

        assertEquals("https://example/2160/index.m3u8", variant)
    }

    @Test
    fun `a media playlist is not treated as a master`() {
        assertNull(
            pickHlsVariant(
                """
                #EXTM3U
                #EXTINF:4.0,
                a.ts
                """.trimIndent(),
                "https://example/index.m3u8",
            ),
        )
    }

    @Test
    fun `relative urls resolve against the playlist`() {
        assertEquals(
            "https://example/hls/seg.ts",
            resolveHlsUrl("https://example/hls/index.m3u8", "seg.ts"),
        )
        assertEquals(
            "https://example/other/seg.ts",
            resolveHlsUrl("https://example/hls/index.m3u8", "../other/seg.ts"),
        )
        assertEquals(
            "https://cdn.example/seg.ts",
            resolveHlsUrl("https://example/hls/index.m3u8", "https://cdn.example/seg.ts"),
        )
    }

    @Test
    fun `a playlist is recognised by content type or by its first line`() {
        assertTrue(looksLikeHlsPlaylist("application/vnd.apple.mpegurl", ""))
        assertTrue(looksLikeHlsPlaylist("application/x-mpegURL", ""))
        assertTrue(looksLikeHlsPlaylist(null, "#EXTM3U\n#EXTINF:4,"))
        assertTrue(looksLikeHlsPlaylist(null, "\uFEFF  #EXTM3U"))
        assertFalse(looksLikeHlsPlaylist("video/mp2t", "\u0000\u0000binary"))
        assertFalse(looksLikeHlsPlaylist(null, ""))
    }
}
