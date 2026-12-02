package com.nuvio.app.features.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** One country in the guide database's index.json. */
internal data class CountryGuideEntry(
    val code: String,
    val name: String,
    val file: String,
    val sha256: String,
    val bytes: Long,
    val channels: Int,
    val programmes: Int,
)

/**
 * Downloads the country guides the user picked in Live TV settings, from the published guide database
 * (index.json plus one <code>.json.gz per country). Files are checked against the sha256 in index.json,
 * so an unchanged country is not downloaded again and a rebuilt one is.
 *
 * Desktop only. The choice of countries is per device and is never synced to the TV or mobile apps.
 */
internal object IptvCountryGuideSync {
    /** Where the guide database is published. Override with -Dnuvio.epgDb.url=... for testing. */
    private const val DefaultBaseUrl = "https://raw.githubusercontent.com/zoga2o3-ops/nuvio-epg-db/main"
    private const val IndexName = "index.json"
    private const val TimeoutMs = 20_000
    private val json = Json { ignoreUnknownKeys = true }

    fun baseUrl(): String = (System.getProperty("nuvio.epgDb.url") ?: DefaultBaseUrl).trim().trimEnd('/')

    /** The country list from the last index download. Empty until the list has been downloaded once. */
    fun cachedIndex(): List<CountryGuideEntry> = runCatching {
        val file = IptvCountryGuide.folder().resolve(IndexName)
        if (Files.isRegularFile(file)) parseIndex(Files.readString(file)) else emptyList()
    }.getOrDefault(emptyList())

    /**
     * Makes the local country files match [selected]. Files for countries that are no longer selected are
     * removed. With [refreshList] the index is downloaded even when nothing is selected. Never throws.
     * Returns a message when something went wrong, or null when everything is up to date.
     */
    suspend fun sync(selected: Set<String>, refreshList: Boolean = false): String? = withContext(Dispatchers.IO) {
        runCatching { syncBlocking(selected, refreshList) }
            .getOrElse { "Country guides: ${it.message ?: it::class.simpleName}" }
    }

    private fun syncBlocking(selected: Set<String>, refreshList: Boolean): String? {
        val folder = IptvCountryGuide.folder()
        Files.createDirectories(folder)
        Files.list(folder).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json.gz") && codeOf(it) !in selected }
                .forEach { Files.deleteIfExists(it) }
        }
        if (selected.isEmpty() && !refreshList) return null

        val base = baseUrl()
        if (base.isEmpty()) return "the guide database is not published yet, so country guides cannot be downloaded."
        val index = fetchIndex(base, folder)
        val byCode = index.associateBy { it.code }

        val problems = mutableListOf<String>()
        selected.sorted().forEach { code ->
            val entry = byCode[code]
            if (entry == null) {
                problems += "$code is not in the guide database"
                return@forEach
            }
            val local = folder.resolve(entry.file)
            if (Files.isRegularFile(local) && sha256(Files.readAllBytes(local)) == entry.sha256) return@forEach
            runCatching { download(base, entry, folder) }
                .onFailure { problems += "$code: ${it.message ?: "download failed"}" }
        }
        return problems.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun fetchIndex(base: String, folder: Path): List<CountryGuideEntry> {
        val bytes = get("$base/$IndexName")
        val entries = parseIndex(bytes.toString(Charsets.UTF_8))
        writeAtomically(folder.resolve(IndexName), bytes)
        return entries
    }

    private fun download(base: String, entry: CountryGuideEntry, folder: Path) {
        val bytes = get("$base/${entry.file}")
        val actual = sha256(bytes)
        if (actual != entry.sha256) throw IOException("checksum does not match the database")
        writeAtomically(folder.resolve(entry.file), bytes)
    }

    private fun parseIndex(text: String): List<CountryGuideEntry> {
        val countries = json.parseToJsonElement(text).jsonObject["countries"]?.jsonArray ?: return emptyList()
        return countries.mapNotNull { element ->
            runCatching {
                val o = element.jsonObject
                CountryGuideEntry(
                    code = o.getValue("code").jsonPrimitive.content.lowercase(),
                    name = o["name"]?.jsonPrimitive?.content ?: o.getValue("code").jsonPrimitive.content,
                    file = o.getValue("file").jsonPrimitive.content,
                    sha256 = o.getValue("sha256").jsonPrimitive.content.lowercase(),
                    bytes = o["bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                    channels = o["channels"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    programmes = o["programmes"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                )
            }.getOrNull()
        }
    }

    private fun get(url: String): ByteArray {
        val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TimeoutMs
            connection.readTimeout = TimeoutMs
            connection.instanceFollowRedirects = true
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun writeAtomically(target: Path, bytes: ByteArray) {
        val temporary = Files.createTempFile(target.parent, "country-", ".tmp")
        try {
            Files.write(temporary, bytes)
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun codeOf(file: Path): String =
        file.fileName.toString().removeSuffix(".json.gz").lowercase()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
