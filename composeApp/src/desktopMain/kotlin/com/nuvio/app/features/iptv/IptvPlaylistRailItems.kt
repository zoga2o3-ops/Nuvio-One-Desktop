package com.nuvio.app.features.iptv

import java.util.Locale

/**
 * One row in the playlist rail. The rail is organised playlist-first, with each playlist's
 * categories nested under it — see [playlistRailItems].
 */
internal sealed interface PlaylistRailItem {
    val key: String

    /** "All channels", "Favourites", "Recently viewed". */
    data class BuiltIn(val group: String, val count: Int) : PlaylistRailItem {
        override val key: String get() = "builtin:$group"
    }

    /**
     * A playlist header. [count] is the playlist's total channel count, so a collapsed playlist
     * still tells you how much it holds.
     */
    data class Playlist(
        val sourceId: String,
        val name: String,
        val count: Int,
        val collapsed: Boolean,
    ) : PlaylistRailItem {
        override val key: String get() = "playlist:$sourceId"
    }

    /** A category belonging to [sourceId], shown only when its playlist is expanded. */
    data class Category(
        val sourceId: String,
        val group: String,
        val count: Int,
    ) : PlaylistRailItem {
        override val key: String get() = "category:$sourceId:$group"
    }
}

private val BuiltInOrder = listOf("Favorites", "Recent", "All")

/**
 * Flattens the playlist → category hierarchy into rail rows.
 *
 * Ordering: built-ins first in their fixed order, then playlists alphabetically by name, each
 * followed by its own categories when expanded. A category is listed under the playlist it came
 * from even when two playlists use the same category name.
 *
 * [groups] is the set of selectable groups the caller already filters by (it accounts for the
 * user's group-sort and show/hide settings), so a category that is hidden there is not offered
 * here either.
 */
internal fun playlistRailItems(
    groups: List<String>,
    sourceGroups: List<Pair<String, Pair<String, List<String>>>>,
    groupCounts: Map<String, Int>,
    groupCountsBySource: Map<String, Map<String, Int>>,
    collapsedSources: Collection<String>,
): List<PlaylistRailItem> {
    val items = mutableListOf<PlaylistRailItem>()

    BuiltInOrder
        .filter { it in groups }
        .forEach { group -> items += PlaylistRailItem.BuiltIn(group, groupCounts[group] ?: 0) }

    sourceGroups
        .sortedBy { (_, info) -> info.first.lowercase(Locale.getDefault()) }
        .forEach { (sourceId, info) ->
            val (sourceName, categories) = info
            val collapsed = sourceId in collapsedSources
            val visible = categories.filter { it in groups }
            val perSource = groupCountsBySource[sourceId].orEmpty()
            // A playlist's total is its own channel count, not the sum of the categories the
            // caller happens to be showing.
            val total = perSource.values.sum().takeIf { it > 0 }
                ?: visible.sumOf { groupCounts[it] ?: 0 }
            items += PlaylistRailItem.Playlist(sourceId, sourceName, total, collapsed)
            if (!collapsed) {
                visible.forEach { group ->
                    items += PlaylistRailItem.Category(
                        sourceId = sourceId,
                        group = group,
                        count = perSource[group] ?: groupCounts[group] ?: 0,
                    )
                }
            }
        }

    return items
}
