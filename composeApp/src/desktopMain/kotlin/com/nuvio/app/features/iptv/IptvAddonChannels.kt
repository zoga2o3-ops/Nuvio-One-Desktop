package com.nuvio.app.features.iptv

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Live TV channels from installed Stremio-style addons: the `tv`, `sport` and `events` catalogs.
 *
 * The same rules as the TV app (AddonChannelRepository): a catalog entry gives the channel, and its
 * stream is asked for only when the channel is opened, because live links expire.
 */
internal object IptvAddonChannels {
    private val liveTypes = setOf("tv", "sport", "sports", "events")
    private val json = Json { ignoreUnknownKeys = true }

    /** The stable id of one addon catalog as a Live TV source. */
    fun sourceId(manifestUrl: String, catalogId: String): String =
        "addon|${manifestUrl.trimEnd('/')}|$catalogId"

    /** A catalog of an installed addon that can be added as Live TV source. */
    data class LiveCatalog(
        val manifestUrl: String,
        val addonName: String,
        val catalogId: String,
        val catalogType: String,
        val catalogName: String,
    )

    /** Every live catalog of every installed, enabled addon. */
    fun availableCatalogs(): List<LiveCatalog> =
        AddonRepository.uiState.value.addons
            .filter { it.isActive }
            .flatMap { addon ->
                val manifest = addon.manifest ?: return@flatMap emptyList()
                manifest.catalogs
                    .filter { isLiveCatalog(it) }
                    .map { catalog ->
                        LiveCatalog(
                            manifestUrl = addon.manifestUrl,
                            addonName = manifest.name,
                            catalogId = catalog.id,
                            catalogType = catalog.type,
                            catalogName = catalog.name,
                        )
                    }
            }

    /** Reads the catalog of an addon source as channels. Throws when the addon is not installed. */
    suspend fun load(source: IptvSource): List<LiveChannel> {
        // The installed addons load in the background, and nothing else loads them on the Live TV page
        // at start-up. Start them here and wait until this addon has settled: its manifest is in, it
        // failed, or it is turned off. An addon that is not in the list yet (its account is still
        // pulling the addon list) is not settled, so the wait does not give up early. Give up after 45 seconds.
        AddonRepository.initialize()
        withTimeoutOrNull(45_000) {
            AddonRepository.uiState.first { state ->
                val addon = state.addons.firstOrNull { it.manifestUrl == source.url }
                addon != null && (
                    addon.manifest != null ||
                        !addon.enabled ||
                        (!addon.isRefreshing && addon.errorMessage != null)
                    )
            }
        }
        val addon = AddonRepository.uiState.value.addons
            .firstOrNull { it.manifestUrl == source.url && it.isActive }
            ?: error("This addon is no longer installed or is turned off.")
        val manifest = addon.manifest ?: error("The addon has not loaded yet.")
        val catalog = manifest.catalogs.firstOrNull { it.id == source.catalogId && isLiveCatalog(it) }
            ?: error("This Live TV catalog is no longer in the addon.")
        val type = catalog.type.ifBlank { "tv" }
        val url = buildAddonResourceUrl(addon.manifestUrl, "catalog", type, catalog.id)
        val metas = parseCatalogMetas(fetchAddonResponseText(url))
        val seen = HashSet<String>()
        var number = 0
        return metas.mapNotNull { meta ->
            val itemId = meta.id.trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = meta.name.trim().takeIf { it.isNotBlank() } ?: itemId
            val key = "${source.id}|$itemId"
            if (!seen.add(key)) return@mapNotNull null
            number++
            LiveChannel(
                key = key,
                sourceId = source.id,
                sourceName = source.name,
                name = name,
                tvgId = itemId,
                tvgName = name,
                logo = meta.logo ?: meta.poster,
                // The group is the catalog ("Today"), not "Addon · Catalog": the addon name is already the source's heading.
                group = source.name.substringAfter(" · ", source.name),
                number = number,
                url = "",
                headers = emptyMap(),
                catchup = null,
                drm = null,
                quality = qualityOf(name),
                addonManifestUrl = source.url,
                addonType = type,
                addonItemId = itemId,
            )
        }
    }

    /** The playable link for an addon channel, or null when the addon offers none right now. */
    suspend fun resolveStreamUrl(channel: LiveChannel): String? {
        val manifestUrl = channel.addonManifestUrl ?: return null
        val type = channel.addonType ?: "tv"
        val itemId = channel.addonItemId ?: return null
        val url = buildAddonResourceUrl(manifestUrl, "stream", type, itemId)
        return parseStreamUrl(fetchAddonResponseText(url))
    }

    /** Only the live catalogs count, and only when the addon lists them under a live type. */
    internal fun isLiveCatalog(catalog: AddonCatalog): Boolean =
        catalog.type.trim().lowercase() in liveTypes

    /** The channels of one catalog response: `{"metas":[...]}`. */
    internal fun parseCatalogMetas(body: String): List<CatalogMeta> =
        runCatching { json.decodeFromString<CatalogResponse>(body).metas }.getOrDefault(emptyList())

    /** The first playable link of a stream response: `{"streams":[{"url":...}]}`. */
    internal fun parseStreamUrl(body: String): String? =
        runCatching {
            json.decodeFromString<StreamResponse>(body).streams
                .firstNotNullOfOrNull { it.url?.trim()?.takeIf(String::isNotEmpty) }
        }.getOrNull()

    @Serializable
    internal data class CatalogResponse(val metas: List<CatalogMeta> = emptyList())

    @Serializable
    internal data class CatalogMeta(
        val id: String = "",
        val name: String = "",
        val logo: String? = null,
        val poster: String? = null,
    )

    @Serializable
    internal data class StreamResponse(val streams: List<StreamEntry> = emptyList())

    @Serializable
    internal data class StreamEntry(val url: String? = null)
}
