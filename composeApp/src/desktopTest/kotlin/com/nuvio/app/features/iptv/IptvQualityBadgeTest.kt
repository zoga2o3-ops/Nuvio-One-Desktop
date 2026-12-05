package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IptvQualityBadgeTest {
    @Test
    fun `quality is read from the raw name`() {
        assertEquals("FHD", qualityOf("US : ACCNHD FHD"))
        assertEquals("4K", qualityOf("UK 4K SPORT"))
        assertNull(qualityOf("US : ACCNHD"))
    }

    @Test
    fun `cleaning that removes the quality word hides it from the cleaned name`() {
        // This is why the badge must use the quality stored from the raw name.
        val cleaned = cleanIptvChannelName("US : ACCNHD FHD", listOf("FHD"))
        assertNull(qualityOf(cleaned))
    }
}
