package com.nuvio.app.features.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Country guides built by tools/epg (build_epg.py). They are the fallback for a channel whose own
 * guide has no programmes. Files live in the data folder as country-guides/<code>.json.gz. Nothing
 * downloads them yet: where they are hosted is not decided.
 *
 * A channel is only matched inside its own country. The country comes from a provider prefix in the
 * name ("BR : ESPN") or from the tvg-id suffix (".us"). A channel with no country, or whose country
 * has no file, gets no fallback guide.
 */
internal object IptvCountryGuide {
    private const val FolderName = "country-guides"
    private const val MinuteMs = 60_000L
    private val json = Json { ignoreUnknownKeys = true }
    private val brackets = Regex("[(\\[].*?[)\\]]")
    private val qualityWords = Regex("\\b(hd|sd|fhd|uhd|4k|hevc|h265|1080p|720p|480p|backup|live)\\b")
    private val nonAlnum = Regex("[^a-z0-9]")
    // Provider prefixes such as "GB : ", "US : " in front of a channel name. Letters only, so "4K : " is not one.
    private val namePrefix = Regex("^\\s*([A-Za-z]{2,3})\\s*:")
    // ".us" or ".uk@HD" at the end of a tvg-id.
    private val idSuffix = Regex("\\.([a-z]{2})(?:@.*)?$")
    // Prefixes that are not countries.
    private val notCountry = setOf("hd", "sd", "fhd", "uhd", "vip", "tv", "radio", "live")
    // Country codes used by some providers that differ from the guide codes.
    private val aliases = mapOf("gb" to "uk", "uae" to "ae", "ksa" to "sa")

    /** One country's guide, keyed by guide id and by name. */
    internal class CountryIndex(
        private val byId: Map<String, List<EpgProgram>>,
        private val byName: Map<String, List<EpgProgram>>,
    ) {
        fun lookup(tvgId: String?, tvgName: String?, name: String): List<EpgProgram> {
            if (!tvgId.isNullOrBlank()) byId[idBase(tvgId)]?.let { return it }
            if (!tvgName.isNullOrBlank()) byName[normalize(tvgName)]?.let { return it }
            return byName[normalize(name)].orEmpty()
        }
    }

    /** Every country file that still covers the current time, one per country code. */
    class Index internal constructor(private val countries: Map<String, CountryIndex>) {
        /** Programmes for a playlist channel, from its own country only. Empty when the country is unknown or has no file. */
        fun lookup(tvgId: String?, tvgName: String?, name: String): List<EpgProgram> {
            val code = countryOf(tvgId, name) ?: return emptyList()
            return countries[code]?.lookup(tvgId, tvgName, name).orEmpty()
        }
    }

    /** The guide country of a channel, or null when nothing in its name or id says which country it is. */
    internal fun countryOf(tvgId: String?, name: String): String? {
        namePrefix.find(name)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            ?.takeIf { it !in notCountry }
            ?.let { return aliases[it] ?: it }
        return tvgId?.lowercase(Locale.ROOT)?.let { idSuffix.find(it)?.groupValues?.get(1) }
    }

    /**
     * Lowercase, drop brackets, a leading country prefix ("GB : ") and quality words, keep letters and digits.
     * build_epg.py does not strip prefixes, so this is slightly stricter there than here.
     */
    internal fun normalize(value: String): String {
        val lower = brackets.replace(value.lowercase(Locale.ROOT), " ")
        val withoutPrefix = namePrefix.replace(lower, "")
        return nonAlnum.replace(qualityWords.replace(withoutPrefix, " "), "")
    }

    /** The guide id without its "@HD" style suffix, letters and digits only. */
    internal fun idBase(value: String): String =
        nonAlnum.replace(value.substringBefore('@').lowercase(Locale.ROOT), "")

    /** The folder the country files are downloaded into. */
    internal fun folder(): Path = IptvSourceStore.dataDir().resolve(FolderName)

    /** Reads the country files in the data folder. Never throws; a bad file is skipped. */
    suspend fun load(nowMs: Long = System.currentTimeMillis()): Index = withContext(Dispatchers.IO) {
        val countries = LinkedHashMap<String, CountryIndex>()
        val dir = folder()
        if (Files.isDirectory(dir)) {
            val files = Files.list(dir).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".json.gz") }.sorted().toList()
            }
            files.forEach { file ->
                runCatching {
                    readCountry(file, nowMs)?.let { (code, index) -> countries.putIfAbsent(code, index) }
                }
            }
        }
        Index(countries)
    }

    private fun readCountry(file: Path, nowMs: Long): Pair<String, CountryIndex>? {
        val root = GZIPInputStream(Files.newInputStream(file)).use { input ->
            json.parseToJsonElement(input.bufferedReader(Charsets.UTF_8).readText()).jsonObject
        }
        // The file's window end is unix seconds. A file that has run out is not used.
        val windowEndMs = root.getValue("windowEnd").jsonPrimitive.content.toLong() * 1000L
        if (windowEndMs <= nowMs) return null
        val code = (root["country"]?.jsonPrimitive?.content ?: file.fileName.toString().removeSuffix(".json.gz"))
            .lowercase(Locale.ROOT)

        val channels = root.getValue("channels").jsonArray.map { it.jsonObject }
        val programs = List(channels.size) { ArrayList<EpgProgram>() }
        root.getValue("programmes").jsonArray.forEach { row ->
            val fields = row.jsonArray
            val index = fields[0].jsonPrimitive.content.toInt()
            if (index !in programs.indices) return@forEach
            programs[index].add(
                EpgProgram(
                    startMs = fields[1].jsonPrimitive.content.toLong() * MinuteMs,
                    stopMs = fields[2].jsonPrimitive.content.toLong() * MinuteMs,
                    title = fields[3].jsonPrimitive.content,
                ),
            )
        }
        val byId = LinkedHashMap<String, List<EpgProgram>>()
        val byName = LinkedHashMap<String, List<EpgProgram>>()
        channels.forEachIndexed { index, channel ->
            val list = programs[index].filter { it.stopMs > nowMs }.sortedBy { it.startMs }
            if (list.isEmpty()) return@forEachIndexed
            val id = channel.getValue("id").jsonPrimitive.content
            val name = channel.getValue("name").jsonPrimitive.content
            byId.putIfAbsent(idBase(id), list)
            byName.putIfAbsent(normalize(name), list)
        }
        return code to CountryIndex(byId, byName)
    }
}
