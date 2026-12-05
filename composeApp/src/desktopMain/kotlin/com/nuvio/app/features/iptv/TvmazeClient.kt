package com.nuvio.app.features.iptv

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * A TVmaze episode, reduced to what the Calendar needs.
 *
 * [japanOnly] marks an anime that aired in Japan first, so its entry can be shown as such instead
 * of being treated like a Western broadcast.
 */
internal data class TvmazeEpisode(
    val season: Int,
    val number: Int,
    val name: String?,
    val airDate: LocalDate?,
    val airdateTime: String?,
    val runtime: Int?,
    val summary: String?,
    /** The episode's own still, which the calendar shows instead of the show's backdrop. */
    val imageUrl: String? = null,
    val japanOnly: Boolean = false,
)

/** A TVmaze show and the episodes fetched for it. */
internal data class TvmazeShow(
    val id: Int,
    val name: String,
    val premiered: LocalDate?,
    val imageUrl: String?,
    /** The network or web channel, which the calendar shows beside the air time. */
    val network: String? = null,
    val episodes: List<TvmazeEpisode>,
)

/**
 * A small TVmaze client for the Calendar.
 *
 * The TV app resolves most of its episode dates through TVmaze, which is why its calendar is far
 * better populated than add-on metadata alone: an add-on usually knows only the shows it carries,
 * while TVmaze knows every episode of a show once its id is known.
 *
 * Lookups are cached to disk, because TVmaze rate-limits (20 requests per 10 seconds) and a
 * calendar load can ask about dozens of shows at once.
 */
internal object TvmazeClient {
    private const val BaseUrl = "https://api.tvmaze.com"
    private const val UserAgent = "NuvioOneDesktop"

    /** TVmaze allows 20 calls per 10 s; one every 520 ms keeps well inside that. */
    private const val MinIntervalMs = 520L
    private const val RateLimitBackoffMs = 10_000L

    /** A miss is retried after a week: TVmaze adds new shows. */
    private const val MissRetryMs = 7L * 24L * 60L * 60L * 1_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var lastCallMs = 0L

    private val showCache = mutableMapOf<Int, TvmazeShow>()
    private val MemoryIds = mutableMapOf<String, Long>()

    private fun dir(): Path = IptvSourceStore.dataDir().resolve("tvmaze")

    private fun idFile(): Path = dir().resolve("ids.json")
    private fun showFile(id: Int): Path = dir().resolve("show_$id.json")

    /** TVmaze's id for a show, looked up from its IMDb id. Null when TVmaze does not know it. */
    suspend fun tvmazeId(imdb: String?): Int? {
        val key = imdb?.trim()?.takeIf { it.isNotBlank() } ?: return null
        loadIdsOnce()
        val now = System.currentTimeMillis()
        MemoryIds[key]?.let { stamp ->
            if (stamp > 0L) return stamp.toInt()
            if (now - (-stamp) < MissRetryMs) return null
        }
        val found = lookup("imdb=$key")
        MemoryIds[key] = if (found != null) found.toLong() else -now.coerceAtLeast(1L)
        saveIds()
        return found
    }

    /** The id if it has been looked up before, without touching the network. */
    fun knownTvmazeId(imdb: String?): Int? {
        val key = imdb?.trim()?.takeIf { it.isNotBlank() } ?: return null
        loadIdsOnce()
        return MemoryIds[key]?.takeIf { it > 0L }?.toInt()
    }

    /** The show and its recent/upcoming episodes, from cache when possible. */
    suspend fun show(id: Int, force: Boolean = false): TvmazeShow? {
        if (!force) {
            showCache[id]?.let { return it }
            readShowFromDisk(id)?.let { cached ->
                showCache[id] = cached
                return cached
            }
        }
        val fetched = fetchShow(id) ?: return null
        showCache[id] = fetched
        runCatching {
            Files.createDirectories(dir())
            Files.writeString(showFile(id), encodeShow(fetched))
        }
        return fetched
    }

    fun clearCache() {
        MemoryIds.clear()
        showCache.clear()
        runCatching {
            val folder = dir()
            if (!Files.isDirectory(folder)) return@runCatching
            Files.list(folder).use { stream -> stream.forEach { Files.deleteIfExists(it) } }
        }
    }

    private suspend fun fetchShow(id: Int): TvmazeShow? {
        val today = LocalDate.now()
        val seasonsRaw = get("/shows/$id/seasons") ?: return null
        val seasons = runCatching { json.parseToJsonElement(seasonsRaw).jsonArray }.getOrNull()
            ?: return null
        val showRaw = get("/shows/$id")
        val showJson = showRaw?.let { raw ->
            runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        }
        val name = showJson?.string("name")
        val networkName = (showJson?.get("network") as? JsonObject)?.string("name")
            ?: (showJson?.get("webChannel") as? JsonObject)?.string("name")

        // Only the seasons that overlap the calendar's window: a season long finished cannot
        // contribute an upcoming episode, and fetching it would waste the rate limit.
        val wanted = seasons.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val seasonId = o.int("id") ?: return@mapNotNull null
            val premiere = o.string("premiereDate")?.let(::parseDate)
            val end = o.string("endDate")?.let(::parseDate)
            val endOk = end == null || !end.isBefore(today.minusDays(40))
            val startOk = premiere == null || !premiere.isAfter(today.plusDays(130))
            if (endOk && startOk) seasonId else null
        }.takeLast(2)

        val episodes = mutableListOf<TvmazeEpisode>()
        for (seasonId in wanted) {
            val raw = get("/seasons/$seasonId/episodes") ?: continue
            val array = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: continue
            array.forEach { element ->
                val o = element as? JsonObject ?: return@forEach
                parseEpisode(o)?.let(episodes::add)
            }
        }
        if (episodes.isEmpty()) return null
        return TvmazeShow(
            id = id,
            name = name ?: "TVmaze $id",
            premiered = null,
            imageUrl = null,
            network = networkName,
            episodes = episodes.sortedWith(compareBy({ it.season }, { it.number })),
        )
    }

    private fun parseEpisode(o: JsonObject): TvmazeEpisode? {
        val season = o.int("season") ?: return null
        val number = o.int("number") ?: return null // specials carry no number
        return TvmazeEpisode(
            season = season,
            number = number,
            name = o.string("name"),
            airDate = o.string("airdate")?.let(::parseDate),
            airdateTime = o.string("airtime"),
            runtime = o.int("runtime"),
            summary = o.string("summary")?.replace(Regex("<[^>]+>"), "")?.trim()?.takeIf { it.isNotEmpty() },
            imageUrl = (o["image"] as? JsonObject)?.string("original")
                ?: (o["image"] as? JsonObject)?.string("medium"),
        )
    }

    /**
     * TVmaze's `/lookup/shows` answers with a redirect to the show, so the id can be read from the
     * `Location` header without downloading the show itself.
     */
    private suspend fun lookup(query: String): Int? = throttled {
        val response = runCatching {
            httpRequestRaw(
                method = "GET",
                url = "$BaseUrl/lookup/shows?$query",
                headers = mapOf("User-Agent" to UserAgent, "Accept" to "application/json"),
                body = "",
                followRedirects = false,
            )
        }.getOrNull() ?: return@throttled null

        val fromLocation = response.headers.entries
            .firstOrNull { it.key.equals("location", ignoreCase = true) }
            ?.value
            ?.let { Regex("/shows/(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (fromLocation != null) return@throttled fromLocation
        if (response.status !in 200..299) return@throttled null
        runCatching {
            json.parseToJsonElement(response.body).jsonObject.int("id")
        }.getOrNull()
    }

    private suspend fun get(path: String): String? = throttled {
        val response = runCatching {
            httpRequestRaw(
                method = "GET",
                url = "$BaseUrl$path",
                headers = mapOf("User-Agent" to UserAgent, "Accept" to "application/json"),
                body = "",
            )
        }.getOrNull() ?: return@throttled null
        if (response.status in 200..299) response.body else null
    }

    /** Runs one request, keeping the interval and backing off once when rate-limited. */
    private suspend fun <T> throttled(block: suspend () -> T?): T? = lock.withLock {
        repeat(2) { attempt ->
            val wait = MinIntervalMs - (System.currentTimeMillis() - lastCallMs)
            if (wait > 0L) delay(wait)
            lastCallMs = System.currentTimeMillis()
            val result = runCatching { block() }
            if (result.isSuccess) return@withLock result.getOrNull()
            if (attempt == 0) delay(RateLimitBackoffMs)
        }
        null
    }

    private var idsLoaded = false

    private fun loadIdsOnce() {
        if (idsLoaded) return
        idsLoaded = true
        runCatching {
            val file = idFile()
            if (!Files.isRegularFile(file)) return@runCatching
            json.parseToJsonElement(Files.readString(file)).jsonObject.forEach { (key, value) ->
                value.jsonPrimitive.intOrNull?.let { MemoryIds[key] = it.toLong() }
            }
        }
    }

    private fun saveIds() = runCatching {
        Files.createDirectories(dir())
        val payload = kotlinx.serialization.json.buildJsonObject {
            MemoryIds.forEach { (key, value) -> put(key, kotlinx.serialization.json.JsonPrimitive(value)) }
        }
        Files.writeString(idFile(), payload.toString())
    }

    private fun readShowFromDisk(id: Int): TvmazeShow? = runCatching {
        val file = showFile(id)
        if (!Files.isRegularFile(file)) return null
        decodeShow(Files.readString(file))
    }.getOrNull()

    private fun encodeShow(show: TvmazeShow): String = kotlinx.serialization.json.buildJsonObject {
        put("id", kotlinx.serialization.json.JsonPrimitive(show.id))
        put("name", kotlinx.serialization.json.JsonPrimitive(show.name))
        put(
            "episodes",
            JsonArray(
                show.episodes.map { episode ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("season", kotlinx.serialization.json.JsonPrimitive(episode.season))
                        put("number", kotlinx.serialization.json.JsonPrimitive(episode.number))
                        episode.name?.let { put("name", kotlinx.serialization.json.JsonPrimitive(it)) }
                        episode.airDate?.let { put("airdate", kotlinx.serialization.json.JsonPrimitive(it.toString())) }
                        episode.runtime?.let { put("runtime", kotlinx.serialization.json.JsonPrimitive(it)) }
                        episode.summary?.let { put("summary", kotlinx.serialization.json.JsonPrimitive(it)) }
                    }
                },
            ),
        )
    }.toString()

    private fun decodeShow(raw: String): TvmazeShow? = runCatching {
        val o = json.parseToJsonElement(raw).jsonObject
        val id = o.int("id") ?: return null
        val episodes = (o["episodes"] as? JsonArray).orEmpty().mapNotNull { element ->
            val e = element as? JsonObject ?: return@mapNotNull null
            val season = e.int("season") ?: return@mapNotNull null
            val number = e.int("number") ?: return@mapNotNull null
            TvmazeEpisode(
                season = season,
                number = number,
                name = e.string("name"),
                airDate = e.string("airdate")?.let(::parseDate),
                airdateTime = null,
                runtime = e.int("runtime"),
                summary = e.string("summary"),
            )
        }
        TvmazeShow(id = id, name = o.string("name") ?: "TVmaze $id", premiered = null, imageUrl = null, episodes = episodes)
    }.getOrNull()

    private fun parseDate(raw: String?): LocalDate? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length < 10) return null
        return runCatching { LocalDate.parse(trimmed.take(10), DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.int(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull
}
