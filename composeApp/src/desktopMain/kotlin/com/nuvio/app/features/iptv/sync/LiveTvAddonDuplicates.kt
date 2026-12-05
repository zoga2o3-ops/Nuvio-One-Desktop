package com.nuvio.app.features.iptv.sync

import com.nuvio.app.features.iptv.IptvAddonChannels
import com.nuvio.app.features.iptv.sync.LiveTvMerge.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** What one merge found: the duplicate add-on lists it took out. */
internal class AddonMergeReport {
    val removed = HashSet<String>()
}

/**
 * Add-on lists' on/off across devices: the most recent change wins, whichever device made it. Each
 * add-on list carries "enabledAt" (when its on/off last changed, epoch ms; 0 = unknown). Saves carry
 * [KEY] (per profile: "addon_enabled_by_tv_p2"), a normal string entry whose value is a JSON object of
 * list id to { "enabled": on/off, "at": epoch ms }, for add-on lists only. The older format (list id
 * to true/false) is still read, as at = 0, and never wins. Every device (TV, phone, desktop) stamps the
 * current time when the user turns a list on or off; no device stamps a list on its own. When setups
 * are combined ([reconcile]) each add-on list takes the map's value when the map's time is newer, keeps
 * its own when its own time is newer, and on a tie is off if either side is off. Every device writes
 * the map back from the result after its merge. A list removed on any device stays removed: only
 * lists still in the combined setup are touched, nothing is added back. Same rule as the TV and phone.
 */
internal object TvAddonEnabled {
    const val KEY = "addon_enabled_by_tv"
    private val PROFILE_SUFFIX = Regex("""_p\d+$""")
    private val json = Json { ignoreUnknownKeys = true }

    /** One list's on/off and when it was set (epoch ms; 0 = unknown). */
    data class Mark(val enabled: Boolean, val at: Long)

    /** Whether [name] is the add-on on/off map (any profile). */
    fun isKey(name: String): Boolean = name.replace(PROFILE_SUFFIX, "") == KEY

    /** The map's key for a playlists key ("playlists_p2" is "addon_enabled_by_tv_p2"). */
    fun keyFor(playlistsKey: String): String = KEY + (PROFILE_SUFFIX.find(playlistsKey)?.value ?: "")

    /** A playlist object's own on/off and time. */
    fun markOf(o: JsonObject): Mark = Mark(AddonListDuplicates.enabled(o), enabledAt(o))

    /** A playlist object's "enabledAt" (0 when missing; a negative value is read as 0). */
    fun enabledAt(o: JsonObject): Long = ((o["enabledAt"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)

    /**
     * Whether the map entry [m] beats a list's own mark [own]: the map wins when its time is strictly
     * newer. On equal times off wins on every device, whichever side is local: the map wins when its
     * value is off, or when both are on (same result); the list keeps its own when it is off and the
     * map is on. An entry with no time (at = 0: the older format, or a list never toggled) never
     * beats a list, so a list with no timed entry keeps its own.
     */
    fun mapWins(m: Mark?, own: Mark): Boolean =
        m != null && m.at > 0L && (m.at > own.at || (m.at == own.at && (!m.enabled || own.enabled)))

    /** List id to on/off and its time for the add-on lists in [playlistsRaw]. */
    fun fromPlaylists(playlistsRaw: String?): Map<String, Mark> {
        val out = LinkedHashMap<String, Mark>()
        LiveTvMerge.readSources(playlistsRaw).forEach { (id, o) -> if (AddonListDuplicates.key(o) != null) out[id] = markOf(o) }
        return out
    }

    /**
     * The map in a sync entry's value [raw]: { id: { "enabled", "at" } }, or the older { id: true|false }
     * (read as at = 0). Anything unreadable is skipped.
     */
    fun decode(raw: String?): Map<String, Mark> {
        if (raw.isNullOrBlank()) return emptyMap()
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Mark>()
        o.forEach { (id, v) ->
            if (id.isBlank()) return@forEach
            when (v) {
                is JsonPrimitive -> v.booleanOrNull?.let { out[id] = Mark(it, 0L) }
                is JsonObject -> (v["enabled"] as? JsonPrimitive)?.booleanOrNull?.let {
                    out[id] = Mark(it, (v["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
                }
                else -> Unit
            }
        }
        return out
    }

    /** The map stored under [mapKey] in [data] (empty when there is none). */
    fun read(data: Map<String, JsonElement>, mapKey: String): Map<String, Mark> = decode((data[mapKey] as? JsonObject)?.str("v"))

    fun encode(map: Map<String, Mark>): String = JsonObject(
        map.mapValues { (_, m) -> JsonObject(mapOf("enabled" to JsonPrimitive(m.enabled), "at" to JsonPrimitive(m.at))) }
    ).toString()

    /** The sync entry holding [map]. */
    fun entry(map: Map<String, Mark>): JsonObject = JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(encode(map))))

    /**
     * The newer of two marks. On equal times off wins (the mark with enabled = false), so every device
     * picks the same value; when both have the same value too, [a] is kept.
     */
    fun newer(a: Mark?, b: Mark?): Mark? = when {
        a == null -> b
        b == null -> a
        b.at > a.at -> b
        b.at == a.at && !b.enabled && a.enabled -> b
        else -> a
    }

    /** Per list id, the newest mark among [maps]. */
    fun newest(vararg maps: Map<String, Mark>): Map<String, Mark> {
        val out = LinkedHashMap<String, Mark>()
        maps.forEach { m -> m.forEach { (id, mark) -> newer(out[id], mark)?.let { out[id] = it } } }
        return out
    }

    /**
     * The most recent change wins: every add-on list in [playlistsRaw] with an entry in [map] takes the
     * entry's on/off and time unless its own "enabledAt" is strictly newer (see [mapWins]). Returns
     * the playlists (null when nothing changed) and the map to write back: every add-on list in the
     * result that has a time or an entry in [map], with its final on/off and time. No list is added
     * or removed.
     */
    fun reconcile(playlistsRaw: String?, map: Map<String, Mark>): Pair<String?, Map<String, Mark>> {
        val items = LiveTvMerge.readSources(playlistsRaw).values.toList()
        var changed = false
        val written = LinkedHashMap<String, Mark>()
        val out = items.map { o ->
            val id = o.str("id").orEmpty()
            if (AddonListDuplicates.key(o) == null) return@map o
            val own = markOf(o)
            val m = map[id]
            val pick = if (mapWins(m, own)) m!! else own
            if (pick.at > 0L || m != null) written[id] = pick
            if (pick != own) {
                changed = true
                JsonObject(o + mapOf("enabled" to JsonPrimitive(pick.enabled), "enabledAt" to JsonPrimitive(pick.at)))
            } else o
        }
        return (if (changed) JsonArray(out).toString() else null) to written
    }
}

/**
 * Add-on lists saved twice for the same catalog in a merged setup. Lists saved before the shared id
 * existed have a random id; newer ones have "addon_<hash>" (the same on every device). Two add-on lists
 * are the same when they have the same add-on address ([IptvAddonChannels.addonBaseUrl]), type (blank
 * is "tv") and catalog id. One is kept: the one with the shared id, else the one already on this
 * device. Same rule as the TV and phone.
 */
internal object AddonListDuplicates {

    fun key(o: JsonObject): String? {
        if (!o.str("sourceType").equals("addon", true) || o.containsKey("stalkerConfig")) return null
        val url = o.str("url").orEmpty().ifBlank { return null }
        return "${IptvAddonChannels.addonBaseUrl(url)}|${IptvAddonChannels.liveType(o.str("addonType"))}|${o.str("addonCatalog").orEmpty()}"
    }

    private fun hasSharedId(o: JsonObject) =
        o.str("id") == IptvAddonChannels.sourceId(o.str("url").orEmpty(), o.str("addonCatalog").orEmpty(), o.str("addonType"))

    fun enabled(o: JsonObject) = (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true

    /**
     * The merged playlists [mergedRaw] with duplicate add-on lists taken out, or null when there were
     * none. The kept list takes the on/off and time of the copy changed most recently (the largest
     * "enabledAt"), or of the newest entry for any copy in [marks] unless the copy is strictly newer (see
     * [TvAddonEnabled]). When no copy has a time, it is off if any copy was off. Nothing is asked.
     */
    fun collapseMerged(
        mergedRaw: String?,
        localRaw: String?,
        marks: Map<String, TvAddonEnabled.Mark>,
        report: AddonMergeReport?,
    ): String? {
        val items = LiveTvMerge.readSources(mergedRaw).values.toList()
        val groups = LinkedHashMap<String, MutableList<JsonObject>>()
        items.forEach { o -> key(o)?.let { groups.getOrPut(it) { ArrayList() } += o } }
        if (groups.values.none { it.size > 1 }) return null
        val localIds = LiveTvMerge.readSources(localRaw).keys
        val drop = HashSet<String>()
        val replace = HashMap<String, JsonObject>()
        for (members in groups.values) {
            if (members.size < 2) continue
            val keep = members.firstOrNull { hasSharedId(it) }
                ?: members.firstOrNull { it.str("id").orEmpty() in localIds }
                ?: members.first()
            val keepId = keep.str("id").orEmpty()
            members.forEach { val id = it.str("id").orEmpty(); if (id != keepId) drop += id }
            // The copy changed most recently (a tie keeps the kept list's own), then the rule: the
            // newest map entry for any copy wins unless the copy is strictly newer (on a tie off wins).
            val ordered = listOf(keep) + members.filter { it.str("id").orEmpty() != keepId }
            val latest = ordered.maxByOrNull { TvAddonEnabled.enabledAt(it) } ?: keep
            val own = if (TvAddonEnabled.enabledAt(latest) > 0L) TvAddonEnabled.markOf(latest)
            else TvAddonEnabled.Mark(members.all { enabled(it) }, 0L)
            val entry = members.fold(null as TvAddonEnabled.Mark?) { acc, m -> TvAddonEnabled.newer(acc, marks[m.str("id").orEmpty()]) }
            val pick = if (TvAddonEnabled.mapWins(entry, own)) entry!! else own
            if (TvAddonEnabled.markOf(keep) != pick) {
                replace[keepId] = JsonObject(keep + mapOf("enabled" to JsonPrimitive(pick.enabled), "enabledAt" to JsonPrimitive(pick.at)))
            }
        }
        if (drop.isEmpty()) return null
        report?.removed?.addAll(drop)
        val out = ArrayList<JsonElement>()
        items.forEach { o ->
            val id = o.str("id").orEmpty()
            if (id !in drop) out += replace[id] ?: o
        }
        return JsonArray(out).toString()
    }
}
