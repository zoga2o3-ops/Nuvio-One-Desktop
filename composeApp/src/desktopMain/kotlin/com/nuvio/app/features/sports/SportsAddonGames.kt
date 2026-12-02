package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.iptv.IptvAddonChannels
import com.nuvio.app.features.iptv.IptvSource
import com.nuvio.app.features.iptv.LiveChannel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Games from the installed sports addons, found the way the TV app finds them: every live game
 * catalog of every installed addon counts, whether or not it was added as a Live TV source. Movie
 * and TV-channel catalogs are left out. The channels go through [matchSportsChannels] like the
 * playlist channels do, and play through the addon's own stream lookup.
 *
 * Cached for a few minutes, since the games change through the day.
 */
internal object SportsAddonGames {
    /** How long a scan stays fresh before the next one runs. */
    const val REFRESH_MS = 5 * 60_000L

    private val gameCatalogTypes = setOf("sport", "sports", "events")
    private val mutex = Mutex()
    private var cached: List<LiveChannel> = emptyList()
    private var cachedAt = 0L

    /** The games the installed sports addons list now. Empty (and not cached) while no addon is ready. */
    suspend fun channels(): List<LiveChannel> = mutex.withLock {
        val now = System.currentTimeMillis()
        if (cachedAt > 0L && now - cachedAt < REFRESH_MS) return@withLock cached

        val catalogs = gameCatalogs()
        if (catalogs.isEmpty()) return@withLock emptyList()

        val loaded = coroutineScope {
            catalogs.map { catalog ->
                async {
                    // One addon that fails must not stop the others.
                    runCatching { IptvAddonChannels.load(sourceOf(catalog)) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        cached = loaded.distinctBy { it.key }
        cachedAt = System.currentTimeMillis()
        cached
    }

    /** Waits (up to 20 seconds) for the installed addons to finish loading, then lists their game catalogs. */
    private suspend fun gameCatalogs(): List<IptvAddonChannels.LiveCatalog> {
        AddonRepository.initialize()
        withTimeoutOrNull(20_000) {
            AddonRepository.uiState.first { state ->
                state.addons.isNotEmpty() && state.addons.none { it.isRefreshing }
            }
        }
        return IptvAddonChannels.availableCatalogs()
            .filter { it.catalogType.trim().lowercase() in gameCatalogTypes }
    }

    /** The same source shape a Live TV addon source has, so its channel keys match the Live TV ones. */
    private fun sourceOf(catalog: IptvAddonChannels.LiveCatalog): IptvSource = IptvSource(
        id = IptvAddonChannels.sourceId(catalog.manifestUrl, catalog.catalogId),
        name = "${catalog.addonName} · ${catalog.catalogName}",
        url = catalog.manifestUrl,
        kind = "addon",
        catalogId = catalog.catalogId,
        catalogType = catalog.catalogType,
    )
}
