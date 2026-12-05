package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A playlist added from a file on this computer, rather than from a link.
 */
class IptvLocalPlaylistFileTest {
    private val isolatedStorage: java.nio.file.Path = Files.createTempDirectory("nuvio-iptv-file-")
        .also { System.setProperty("nuvio.iptv.storageDir", it.toString()) }

    init {
        require(Files.isDirectory(isolatedStorage))
        IptvGuideAssignmentStore.clear()
    }

    @Test
    fun loadsAFileSelectedFromDisk() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-m3u-")
        try {
            val playlist = dir.resolve("my list.m3u")
            Files.writeString(
                playlist,
                """
                #EXTM3U
                #EXTINF:-1 tvg-name="One" group-title="News",Channel One
                http://example.test/live/1.ts
                #EXTINF:-1 group-title="News",Channel Two
                http://example.test/live/2.ts
                #EXTINF:-1 group-title="Movies",A Film
                http://example.test/movie/3.mp4
                """.trimIndent(),
            )
            // The file picker hands back a URI, which is what the URL field then holds.
            val source = IptvSource("from-file", "My playlist", playlist.toUri().toString())
            assertTrue(source.url.startsWith("file:"), "the picker should produce a file: URL")

            val guide = IptvLoader.load(listOf(source))
            assertEquals(emptyList(), guide.errors)
            assertEquals(listOf("Channel One", "Channel Two"), guide.channels.map { it.name })
            assertEquals(listOf("A Film"), guide.movies.map { it.name })
        } finally {
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    /** A path with spaces and non-ASCII characters has to survive the URI round-trip. */
    @Test
    fun handlesPathsWithSpacesAndAccents() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-m3u-")
        try {
            val playlist = dir.resolve("chaîne télé playlist.m3u")
            Files.writeString(
                playlist,
                "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Une Chaîne\nhttp://example.test/live/1.ts\n",
            )
            val guide = IptvLoader.load(listOf(IptvSource("spaced", "Spaced", playlist.toUri().toString())))
            assertEquals(emptyList(), guide.errors)
            assertEquals(listOf("Une Chaîne"), guide.channels.map { it.name })
        } finally {
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    /** A gzipped playlist is common; the loader already unwraps `.gz`. */
    @Test
    fun loadsAGzippedPlaylistFile() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-m3u-")
        try {
            val playlist = dir.resolve("list.m3u.gz")
            val text = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Gz Channel\nhttp://example.test/live/1.ts\n"
            java.util.zip.GZIPOutputStream(Files.newOutputStream(playlist)).bufferedWriter(Charsets.UTF_8).use {
                it.write(text)
            }
            val guide = IptvLoader.load(listOf(IptvSource("gz", "Gz", playlist.toUri().toString())))
            assertEquals(emptyList(), guide.errors)
            assertEquals(listOf("Gz Channel"), guide.channels.map { it.name })
        } finally {
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    /** A file that is not a playlist reports a clear error instead of failing silently. */
    @Test
    fun reportsAnUnreadableFile() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-m3u-")
        try {
            val missing = dir.resolve("gone.m3u").toUri().toString()
            val guide = IptvLoader.load(listOf(IptvSource("missing", "Missing", missing)))
            assertTrue(guide.channels.isEmpty())
            assertTrue(guide.errors.isNotEmpty(), "a missing file should be reported")
        } finally {
            Files.deleteIfExists(dir)
        }
    }
}
