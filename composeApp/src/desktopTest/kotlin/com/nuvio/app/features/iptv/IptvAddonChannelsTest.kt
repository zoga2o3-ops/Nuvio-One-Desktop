package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IptvAddonChannelsTest {
    @Test
    fun `catalog response becomes channel entries and ignores unknown fields`() {
        val body = """{"metas":[
            {"id":"ch1","type":"tv","name":"News One FHD","poster":"http://x/p.png","extra":1},
            {"id":"","name":"No id"},
            {"id":"ch2","name":"","logo":"http://x/l.png"}
        ]}"""
        val metas = IptvAddonChannels.parseCatalogMetas(body)
        assertEquals(listOf("ch1", "", "ch2"), metas.map { it.id })
        assertEquals("News One FHD", metas[0].name)
        assertEquals("http://x/p.png", metas[0].poster)
        assertEquals("http://x/l.png", metas[2].logo)
    }

    @Test
    fun `a broken catalog response gives no channels rather than failing`() {
        assertEquals(emptyList(), IptvAddonChannels.parseCatalogMetas("<html>rate limited</html>"))
    }

    @Test
    fun `first stream with a link is used`() {
        val body = """{"streams":[{"name":"empty"},{"url":"  "},{"url":"https://cdn.example/live.m3u8"}]}"""
        assertEquals("https://cdn.example/live.m3u8", IptvAddonChannels.parseStreamUrl(body))
    }

    @Test
    fun `no stream gives no link`() {
        assertNull(IptvAddonChannels.parseStreamUrl("""{"streams":[]}"""))
        assertNull(IptvAddonChannels.parseStreamUrl("not json"))
    }

    @Test
    fun `source id is stable and ignores a trailing slash on the addon url`() {
        assertEquals(
            IptvAddonChannels.sourceId("https://addon.example/manifest.json", "tv_main"),
            IptvAddonChannels.sourceId("https://addon.example/manifest.json/", "tv_main"),
        )
    }
}
