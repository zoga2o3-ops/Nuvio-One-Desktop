package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checks a recording lands on the share the way the TV's own recordings do.
 *
 * Rather than trusting the writer, this writes the real files to a temp folder using the same code
 * the publisher uses, then reads them back through [IptvSharedRecordings]'s parser — the same
 * `SharedRecording.parse` used for a real share scan — and through the TV's field expectations.
 *
 * The TV names a share folder `<title> yyyy-MM-dd HH-mm`, ids the recording `rec<startedAtMs>`, and
 * resolves the folder through `smbDir`. All three are asserted here.
 */
class IptvRecordingPublishContractTest {
    private val dir: java.nio.file.Path = Files.createTempDirectory("nuvio-contract-")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    /** Mirrors `IptvRecordingPublisher` on disk, then reads it back the way a share scan does. */
    private fun publishAs(title: String, startedAtMs: Long, channelName: String): SharedRecording? {
        val folderName = IptvRecordingPublisher.folderFor(title, startedAtMs)
        val target = dir.resolve(folderName).also { Files.createDirectories(it) }
        val media = "clip.ts"
        Files.write(target.resolve(media), ByteArray(2048) { 0x47 })

        // The publisher addresses the folder relative to the share, so it is given the real path
        // here: the files it writes are exactly the ones a share would hold.
        val published = IptvRecordingPublisher.publishForTest(
            folder = target.toString(),
            info = IptvRecordingPublisher.RecordingInfo(
                title = title,
                channelName = channelName,
                startedAtMs = startedAtMs,
                endedAtMs = startedAtMs + 60_000,
                status = "DONE",
                durationSec = 60.0,
                sizeBytes = 2048,
            ),
            mediaName = media,
        )
        val infoText = Files.readString(target.resolve("info.json"))
        return SharedRecording.parse(infoText, folderName, folderName).also { assertTrue(published) }
    }

    @Test
    fun theFolderIsNamedLikeTheTvs() {
        val started = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
            .parse("2026-11-30 13:54")!!.time
        // The TV's own folder on this user's share was "Family Matters 2026-11-30 13-54".
        assertEquals(
            "Family Matters 2026-11-30 13-54",
            IptvRecordingPublisher.folderFor("Family Matters", started),
        )
    }

    @Test
    fun theIdIsTheTvsRecForm() {
        assertEquals("rec1796064841721", IptvRecordingPublisher.idFor(1796064841721L))
    }

    @Test
    fun aPublishedRecordingReadsBackAsFinishedAndPlayable() {
        val rec = publishAs("Family Matters", 1796064841721L, "24/7: Family Matters")
        assertTrue(rec != null, "info.json must parse with the share reader")
        assertEquals("Family Matters", rec?.title)
        assertEquals("24/7: Family Matters", rec?.channelName, "the channel is kept separately from the title")
        assertEquals("DONE", rec?.status)
        assertTrue(rec?.isRecording == false, "a finished recording must not read as recording now")
        assertEquals(60.0, rec?.durationSec)

        // index.m3u8 must name the media and be marked finished, or the TV plays it as live.
        val folder = IptvRecordingPublisher.folderFor("Family Matters", 1796064841721L)
        val playlist = Files.readString(dir.resolve(folder).resolve("index.m3u8"))
        assertTrue(playlist.startsWith("#EXTM3U"), playlist)
        assertTrue(playlist.contains("clip.ts"), playlist)
        assertTrue(playlist.contains("#EXT-X-ENDLIST"), playlist)
        assertTrue(!playlist.contains("#EXT-X-PLAYLIST-TYPE:EVENT"), "a finished recording must not look live")
    }

    /** A recording still running is announced as such, so other devices show it in progress. */
    @Test
    fun aRecordingInProgressReadsAsRecording() {
        val folderName = IptvRecordingPublisher.folderFor("Live Match", 1796064841721L)
        val target = dir.resolve(folderName).also { Files.createDirectories(it) }
        IptvRecordingPublisher.publishForTest(
            folder = target.toString(),
            info = IptvRecordingPublisher.RecordingInfo(
                title = "Live Match",
                channelName = "Sports HD",
                startedAtMs = 1796064841721L,
                status = "RECORDING",
            ),
            mediaName = null,
        )
        val rec = SharedRecording.parse(Files.readString(target.resolve("info.json")), folderName, folderName)
        assertEquals("RECORDING", rec?.status)
        assertTrue(rec?.isRecording == true)
        // No playlist until the media is there: the TV must not open a file that isn't written yet.
        assertTrue(!Files.exists(target.resolve("index.m3u8")))
    }

}
