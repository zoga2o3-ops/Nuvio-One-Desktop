package com.nuvio.app.features.iptv

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.youtube.OneTubeDebugLog
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Live TV channels from installed Stremio-style addons: the `tv`, `sport` and `events` catalogs.
 *
 * The same rules as the TV app (AddonChannelRepository): a catalog entry gives the channel, and its
 * stream is asked for only when the channel is opened, because live links expire.
 */
internal object IptvAddonChannels {
    private val liveTypes = setOf("tv", "sport", "sports", "events")
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_GUIDE_PAGES = 15
    private const val GUIDE_PAGE_PAUSE_MS = 4_500L

    private const val MANIFEST_SUFFIX = "/manifest.json"

    /**
     * The stable id of one addon catalog as a Live TV source: "addon_" and the first 32 hex characters of
     * the SHA-256 of "<base>|<catalogId>|<type>" (base: [addonBaseUrl]; type: [liveType], "tv" when not
     * given). The same on the TV and phone, so two devices that add the same list merge into one. Sources
     * saved earlier under "addon|<url>|<catalog>" keep that id; they still match by address ([isSourceFor]).
     */
    fun sourceId(manifestUrl: String, catalogId: String, catalogType: String? = null): String {
        val key = "${addonBaseUrl(manifestUrl)}|$catalogId|${liveType(catalogType)}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "addon_" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(32)
    }

    /**
     * An add-on's address as its list is saved (the TV's and phone's form): without "/manifest.json" (in
     * any letter case) and without a trailing slash, keeping any "?…" part.
     */
    fun addonBaseUrl(url: String): String {
        val clean = url.trim().trimEnd('/')
        val q = clean.indexOf('?')
        var path = (if (q >= 0) clean.substring(0, q) else clean).trimEnd('/')
        if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) path = path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
        return if (q >= 0) path + clean.substring(q) else path
    }

    /** Whether two add-on addresses point at the same add-on, with or without "/manifest.json". */
    fun sameAddon(a: String, b: String): Boolean = addonBaseUrl(a) == addonBaseUrl(b)

    /** A catalog's type as the TV writes it: lower case, "tv" when the add-on gives none. */
    fun liveType(raw: String?): String = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "tv"

    /**
     * Whether a Live TV source is this add-on catalog: the same add-on, catalog id and type the TV matches
     * its add-on playlist by. A list the TV made has its own id, so the match is by these, not by [sourceId].
     */
    fun isSourceFor(source: IptvSource, catalog: LiveCatalog): Boolean =
        source.kind == "addon" && source.catalogId == catalog.catalogId &&
            sameAddon(source.url, catalog.manifestUrl) && liveType(source.catalogType) == liveType(catalog.catalogType)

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
                val addon = state.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
                addon != null && (
                    addon.manifest != null ||
                        !addon.enabled ||
                        (!addon.isRefreshing && addon.errorMessage != null)
                    )
            }
        }
        // The add-on's manifest can fail to load once (the log showed "HTTP 502"). Try it again once, and
        // wait for that try, so a list that loaded a moment late still reads.
        val matchedNow = AddonRepository.uiState.value.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
        if (matchedNow != null && matchedNow.manifest == null && matchedNow.enabled) {
            AddonRepository.refreshAddon(matchedNow.manifestUrl, forceRefresh = true)
            withTimeoutOrNull(45_000) {
                AddonRepository.uiState.first { state ->
                    val addon = state.addons.firstOrNull { sameAddon(it.manifestUrl, source.url) }
                    addon == null || addon.manifest != null || (!addon.isRefreshing && addon.errorMessage != null)
                }
            }
        }
        val installed = AddonRepository.uiState.value.addons
        val found = installed.firstOrNull { sameAddon(it.manifestUrl, source.url) && it.isActive }
        OneTubeDebugLog.line(
            "iptv-addon [${source.name}] installed=${installed.size} " +
                "sameAddon=${installed.count { sameAddon(it.manifestUrl, source.url) }} " +
                "active=${found != null} hasManifest=${found?.manifest != null} catalogId='${source.catalogId}' " +
                "host=${source.url.substringBefore('%').substringBefore('{')}",
        )
        installed.forEach { OneTubeDebugLog.line("iptv-addon installed: ${it.manifest?.name ?: "?"} enabled=${it.enabled} active=${it.isActive} error=${it.errorMessage ?: "-"}") }
        val addon = found ?: run {
            val failed = installed.firstOrNull { sameAddon(it.manifestUrl, source.url) }
            error(
                failed?.errorMessage?.takeIf { it.isNotBlank() }?.let { "The add-on did not load: $it" }
                    ?: "This addon is no longer installed or is turned off.",
            )
        }
        val manifest = addon.manifest ?: error("The addon has not loaded yet.")
        val catalog = catalogFor(manifest.catalogs, source)
            ?: error("This Live TV catalog is no longer in the addon.")
        OneTubeDebugLog.line("iptv-addon [${source.name}] catalog=${catalog.id} (${catalog.name}) type=${catalog.type}")
        val type = liveType(catalog.type)
        val url = buildAddonResourceUrl(addon.manifestUrl, "catalog", type, catalog.id)
        val metas = parseCatalogMetas(fetchAddonResponseText(url))
        OneTubeDebugLog.line("iptv-addon [${source.name}] metas=${metas.size}")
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
                // The type the add-on lists this item under, else the catalog's as the add-on writes it; the
                // stream is asked for under it (as the TV does). "tv" only when neither says.
                addonType = meta.type.trim().ifBlank { catalog.type }.ifBlank { type },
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

    /**
     * The catalog a saved add-on source reads. A source with its catalog id reads that catalog. One
     * synced from the TV without a catalog id (a playlist from the TV's own list) takes the live catalog
     * whose name is the source's catalog part ("Addon · Catalog"), else the add-on's only live catalog.
     */
    internal fun catalogFor(catalogs: List<AddonCatalog>, source: IptvSource): AddonCatalog? {
        catalogs.firstOrNull { it.id == source.catalogId && isLiveCatalog(it) }?.let { return it }
        if (source.catalogId.isNotBlank()) return null
        val live = catalogs.filter(::isLiveCatalog)
        val wanted = source.name.substringAfter(" · ", "").trim()
        return live.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: live.singleOrNull()
    }

    /**
     * The day's programmes for an add-on's channels, from the add-on's guide list: a live catalog with a
     * "date" extra (PenguPlay's "Channels - TV"), whose channels carry their programmes as "videos".
     * Keyed by channel key; empty when the add-on has no such list or the day can't be read.
     * Paced: PenguPlay answers at most 15 requests a minute, so pages wait between requests.
     */
    suspend fun loadGuide(source: IptvSource, channels: List<LiveChannel>): Map<String, List<EpgProgram>> {
        if (channels.isEmpty()) return emptyMap()
        val addon = AddonRepository.uiState.value.addons
            .firstOrNull { sameAddon(it.manifestUrl, source.url) && it.isActive } ?: return emptyMap()
        val manifest = addon.manifest ?: return emptyMap()
        val guideCatalog = manifest.catalogs.firstOrNull { c ->
            isLiveCatalog(c) && c.extra.any { it.name == "date" }
        } ?: return emptyMap()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        val byId = HashMap<String, MutableList<EpgProgram>>()
        val byName = HashMap<String, MutableList<EpgProgram>>()
        var skip = 0
        var pages = 0
        for (page in 0 until MAX_GUIDE_PAGES) {
            if (page > 0) delay(GUIDE_PAGE_PAUSE_MS)
            val text = try {
                fetchAddonResponseText(
                    buildAddonResourceUrl(addon.manifestUrl, "catalog", liveType(guideCatalog.type), guideCatalog.id, "date=$day&skip=$skip"),
                )
            } catch (e: Exception) {
                OneTubeDebugLog.line("iptv-addon guide [${source.name}] page ${page + 1} failed: ${e.javaClass.simpleName}")
                break
            }
            val guideChannels = parseGuideChannels(text)
            if (guideChannels.isEmpty()) break
            pages++
            for (gc in guideChannels) {
                byId.getOrPut(gc.id) { ArrayList() } += gc.programs
                byName.getOrPut(nameKey(gc.name)) { ArrayList() } += gc.programs
            }
            skip += guideChannels.size
        }
        val result = channels.mapNotNull { channel ->
            val found = channel.addonItemId?.let(byId::get) ?: byName[nameKey(channel.name)] ?: return@mapNotNull null
            channel.key to found.sortedBy { it.startMs }
        }.toMap()
        OneTubeDebugLog.line("iptv-addon guide [${source.name}] day=$day pages=$pages programmes for ${result.size} of ${channels.size} channels")
        return result
    }

    /** One channel of a guide list page, with its programmes. */
    internal data class GuideChannel(val id: String, val name: String, val programs: List<EpgProgram>)

    /** A guide list page: `{"metasDetailed":[{"id","name","videos":[{"startTime","endTime","title",…}]}]}`. */
    internal fun parseGuideChannels(body: String): List<GuideChannel> = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val metas = (root["metasDetailed"] ?: root["metas"]) as? JsonArray ?: return@runCatching emptyList()
        metas.mapNotNull { element ->
            val meta = element as? JsonObject ?: return@mapNotNull null
            val id = meta.text("id") ?: return@mapNotNull null
            val programs = (meta["videos"] as? JsonArray).orEmpty().mapNotNull { v ->
                val video = v as? JsonObject ?: return@mapNotNull null
                val start = isoMillis(video.text("startTime")) ?: return@mapNotNull null
                val stop = isoMillis(video.text("endTime")) ?: return@mapNotNull null
                if (stop <= start) return@mapNotNull null
                val title = (video.text("title") ?: video.text("name")) ?: return@mapNotNull null
                EpgProgram(start, stop, title, video.text("overview") ?: video.text("description"))
            }
            GuideChannel(id, meta.text("name").orEmpty(), programs)
        }
    }.getOrDefault(emptyList())

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun isoMillis(value: String?): Long? =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    /** A channel name as the guide list matches it: letters and digits only ("📺 24/7: DAVE" is "247dave"). */
    private fun nameKey(name: String): String = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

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
        /** The type the add-on lists this item under (a sport item can be typed "tv"). */
        val type: String = "",
    )

    @Serializable
    internal data class StreamResponse(val streams: List<StreamEntry> = emptyList())

    @Serializable
    internal data class StreamEntry(val url: String? = null)
}
