package com.nuvio.app.features.iptv

import java.io.BufferedReader
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IptvClearKeyTest {
    private val kid = "e4cce7421f2843fe94915343372ba185"
    private val key = "a55effc1eb5ccf1af1c4f09abbb1cd39"
    private val url = "https://example.test/index.mpd"

    private fun parse(text: String) =
        M3uParser.parse(BufferedReader(StringReader(text))).entries.single()

    @Test
    fun newKodiJsonFormatGivesClearKeyPair() {
        val entry = parse(
            """
            #EXTINF:-1 tvg-id="SIC.pt",SIC (DRM)
            #KODIPROP:inputstream.adaptive.drm={"org.w3.clearkey":{"license":{"keyids":{"$kid":"$key"}}}}
            $url
            """.trimIndent()
        )
        val drm = entry.drm
        assertEquals("clearkey", drm?.scheme)
        assertEquals("$kid:$key", drm?.license)
    }

    @Test
    fun legacyDrmLineGivesClearKeyPair() {
        val entry = parse(
            """
            #EXTINF:-1 tvg-id="SIC.pt",SIC (DRM legacy)
            #KODIPROP:inputstream.adaptive.drm_legacy=org.w3.clearkey|$kid:$key
            $url
            """.trimIndent()
        )
        assertEquals("clearkey", entry.drm?.scheme)
        assertEquals("$kid:$key", entry.drm?.license)
    }

    @Test
    fun widevineJsonIsNotTreatedAsClearKey() {
        val entry = parse(
            """
            #EXTINF:-1,Widevine channel
            #KODIPROP:inputstream.adaptive.drm={"com.widevine.alpha":{"license":{"server":"https://lic.example.test"}}}
            $url
            """.trimIndent()
        )
        assertNull(entry.drm)
    }

    @Test
    fun keyIsPassedAsPseudoHeaderOnlyOnWindows() {
        val drm = DrmInfo(scheme = "clearkey", license = "$kid:$key")
        val original = System.getProperty("os.name")
        try {
            System.setProperty("os.name", "Windows 11")
            assertEquals(mapOf(CencKeyHeader to key), playbackHeaders(emptyMap(), drm))

            System.setProperty("os.name", "Linux")
            assertEquals(emptyMap(), playbackHeaders(emptyMap(), drm))
        } finally {
            System.setProperty("os.name", original)
        }
    }

    @Test
    fun otherDrmTypesGetTheHeadersUnchanged() {
        val headers = mapOf("User-Agent" to "x")
        val original = System.getProperty("os.name")
        try {
            System.setProperty("os.name", "Windows 11")
            assertEquals(headers, playbackHeaders(headers, DrmInfo(scheme = "widevine", license = "https://lic")))
            assertEquals(headers, playbackHeaders(headers, null))
        } finally {
            System.setProperty("os.name", original)
        }
    }
}
