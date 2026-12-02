package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IptvPlaylistRailItemsTest {
    private val groups = listOf("Favorites", "Recent", "All", "Sports", "Movies", "News")

    private val sourceGroups = listOf(
        "src-a" to ("Alpha TV" to listOf("Sports", "Movies")),
        "src-b" to ("Beta IPTV" to listOf("News", "Sports")),
    )

    private val groupCounts = mapOf(
        "All" to 100,
        "Favorites" to 4,
        "Recent" to 2,
        "Sports" to 30,
        "Movies" to 40,
        "News" to 30,
    )

    private val bySource = mapOf(
        "src-a" to mapOf("Sports" to 10, "Movies" to 40),
        "src-b" to mapOf("News" to 25, "Sports" to 5),
    )

    @Test
    fun `built-in groups come first in their fixed order`() {
        val items = playlistRailItems(groups, sourceGroups, groupCounts, bySource, emptyList())
        assertEquals(
            listOf("builtin:Favorites", "builtin:Recent", "builtin:All"),
            items.take(3).map { it.key },
        )
    }

    @Test
    fun `playlists follow alphabetically with their categories nested`() {
        val items = playlistRailItems(groups, sourceGroups, groupCounts, bySource, emptyList())
        val after = items.drop(3)
        assertEquals("playlist:src-a", after[0].key)
        assertEquals("Alpha TV", (after[0] as PlaylistRailItem.Playlist).name)
        assertEquals("category:src-a:Sports", after[1].key)
        assertEquals("category:src-a:Movies", after[2].key)
        assertEquals("playlist:src-b", after[3].key)
        assertEquals("category:src-b:News", after[4].key)
        assertEquals("category:src-b:Sports", after[5].key)
    }

    @Test
    fun `a collapsed playlist contributes a header but no categories`() {
        val items = playlistRailItems(
            groups, sourceGroups, groupCounts, bySource, listOf("src-a"),
        )
        assertTrue(items.none { it is PlaylistRailItem.Category && it.sourceId == "src-a" })
        val header = items.filterIsInstance<PlaylistRailItem.Playlist>().first { it.sourceId == "src-a" }
        assertTrue(header.collapsed)
        // The other playlist is unaffected.
        assertTrue(items.any { it is PlaylistRailItem.Category && it.sourceId == "src-b" })
    }

    @Test
    fun `a playlist total is its own channel count, not the shared group count`() {
        val items = playlistRailItems(groups, sourceGroups, groupCounts, bySource, emptyList())
        val alpha = items.first { it is PlaylistRailItem.Playlist && it.sourceId == "src-a" }
        val beta = items.first { it is PlaylistRailItem.Playlist && it.sourceId == "src-b" }
        // Alpha holds 10 + 40, even though the global Sports count is 30.
        assertEquals(50, (alpha as PlaylistRailItem.Playlist).count)
        assertEquals(30, (beta as PlaylistRailItem.Playlist).count)
    }

    @Test
    fun `a category count comes from its own source`() {
        val items = playlistRailItems(groups, sourceGroups, groupCounts, bySource, emptyList())
        val alphaSports = items.first {
            it is PlaylistRailItem.Category && it.sourceId == "src-a" && it.group == "Sports"
        }
        val betaSports = items.first {
            it is PlaylistRailItem.Category && it.sourceId == "src-b" && it.group == "Sports"
        }
        assertEquals(10, (alphaSports as PlaylistRailItem.Category).count)
        assertEquals(5, (betaSports as PlaylistRailItem.Category).count)
    }

    @Test
    fun `categories the caller has hidden are not offered`() {
        val withoutMovies = groups - "Movies"
        val items = playlistRailItems(withoutMovies, sourceGroups, groupCounts, bySource, emptyList())
        assertTrue(items.none { it is PlaylistRailItem.Category && it.group == "Movies" })
    }

    @Test
    fun `built-in groups missing from the caller's list are skipped`() {
        val items = playlistRailItems(
            listOf("All", "Sports"), sourceGroups, groupCounts, bySource, emptyList(),
        )
        assertEquals(listOf("builtin:All"), items.filterIsInstance<PlaylistRailItem.BuiltIn>().map { it.key })
    }

    @Test
    fun `no playlists leaves only built-ins`() {
        val items = playlistRailItems(groups, emptyList(), groupCounts, emptyMap(), emptyList())
        assertTrue(items.all { it is PlaylistRailItem.BuiltIn })
    }

    @Test
    fun `empty input produces no rows`() {
        assertTrue(playlistRailItems(emptyList(), emptyList(), emptyMap(), emptyMap(), emptyList()).isEmpty())
    }

    @Test
    fun `falls back to global counts when per-source counts are unavailable`() {
        val items = playlistRailItems(groups, sourceGroups, groupCounts, emptyMap(), emptyList())
        val alpha = items.first { it is PlaylistRailItem.Playlist && it.sourceId == "src-a" }
        assertEquals(70, (alpha as PlaylistRailItem.Playlist).count) // 30 Sports + 40 Movies
    }
}
