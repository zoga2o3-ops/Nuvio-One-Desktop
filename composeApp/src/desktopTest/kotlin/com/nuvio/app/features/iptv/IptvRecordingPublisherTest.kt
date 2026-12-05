package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A desktop recording published to the share must be readable by the TV and phone, which find a
 * recording by its folder's `info.json` and play `<folder>/index.m3u8`.
 *
 * The reader used here is the desktop's own [IptvSharedRecordings], which walks the share exactly
 * the way the TV app's `readRemoteRecordings` does (`<root>/<id>/info.json`, roots `""` and
 * `recordings`), so a pass here means the other apps will list it.
 */
class IptvRecordingPublisherTest {
    private val isolatedStorage: java.nio.file.Path = Files.createTempDirectory("nuvio-publish-")
        .also { System.setProperty("nuvio.iptv.storageDir", it.toString()) }

    init {
        require(Files.isDirectory(isolatedStorage))
        IptvGuideAssignmentStore.clear()
    }

    /**
     * The generated files, written the way [IptvRecordingPublisher] writes them, parsed back by
     * the share reader. This covers the format contract without needing an SMB server.
     */
    @Test
    fun aPublishedRecordingIsFoundByTheShareReader() {
        val info = IptvRecordingPublisher.RecordingInfo(
            title = "Evening News",
            channelName = "News HD",
            startedAtMs = 1_700_000_000_000L,
            endedAtMs = 1_700_003_600_000L,
            status = "DONE",
            durationSec = 3600.0,
            sizeBytes = 1_234_567L,
        )
        val folder = "recordings/Evening News-20261129-180000"
        val json = IptvRecordingPublisher.infoJsonForTest(info, folder)
        val parsed = SharedRecording.parse(json, "Evening News-20261129-180000", folder)
        assertTrue(parsed != null, "info.json must parse with the same reader the share scan uses")
        assertEquals("Evening News", parsed?.title)
        assertEquals("News HD", parsed?.channelName)
        assertEquals("DONE", parsed?.status)
        assertEquals(3600.0, parsed?.durationSec)
        assertEquals(1_234_567L, parsed?.sizeBytes)
        assertEquals(1_700_000_000_000L, parsed?.startedAtMs)
    }

    /** The playlist must name the media file and be marked finished, not look like a live stream. */
    @Test
    fun thePlaylistNamesTheMediaAndIsFinished() {
        val info = IptvRecordingPublisher.RecordingInfo(title = "A Show", durationSec = 1800.0)
        val playlist = IptvRecordingPublisher.playlistForTest("A Show-20261129-180000.ts", info)
        assertTrue(playlist.startsWith("#EXTM3U"), "a playlist must start with #EXTM3U")
        assertTrue(playlist.contains("A Show-20261129-180000.ts"), "it must name the media file")
        assertTrue(playlist.contains("#EXT-X-ENDLIST"), "a finished recording must carry #EXT-X-ENDLIST")
        assertTrue(playlist.contains("#EXTINF:1800.0"), playlist)
        // The TV refuses a playlist that looks live, so it must not be EVENT type.
        assertTrue(!playlist.contains("#EXT-X-PLAYLIST-TYPE:EVENT"))
    }

    /** The status the other apps read while it is still recording. */
    @Test
    fun aRecordingInProgressIsAnnouncedAsRecording() {
        val info = IptvRecordingPublisher.RecordingInfo(
            title = "Live Match",
            startedAtMs = 1_700_000_000_000L,
            status = "RECORDING",
        )
        val parsed = SharedRecording.parse(
            IptvRecordingPublisher.infoJsonForTest(info, "recordings/Live Match-20261129-200000"),
            "Live Match-20261129-200000",
            "recordings/Live Match-20261129-200000",
        )
        assertEquals("RECORDING", parsed?.status)
        assertTrue(parsed?.isRecording == true)
    }

    /** A recording is filed the way the TV files it: title + start time, at the share root. */
    @Test
    fun theFolderMatchesTheTvsNaming() {
        // 2026-11-30 13:54 local time, the same shape as "Family Matters 2026-11-30 13-54".
        val started = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
            .parse("2026-11-30 13:54")!!.time
        assertEquals(
            "Family Matters 2026-11-30 13-54",
            IptvRecordingPublisher.folderFor("Family Matters", started),
        )
        // No "recordings/" prefix: the TV writes at the share root.
        assertTrue(!IptvRecordingPublisher.folderFor("Family Matters", started).contains("/"))
        // Characters Windows rejects are replaced, as the TV does.
        assertEquals(
            "A_B 2026-11-30 13-54",
            IptvRecordingPublisher.folderFor("A:B", started),
        )
        // A blank title still gets a usable folder.
        assertEquals("Recording 2026-11-30 13-54", IptvRecordingPublisher.folderFor("   ", started))
    }

    @Test
    fun theRecordingIdMatchesTheTvsForm() {
        assertEquals("rec1796064841721", IptvRecordingPublisher.idFor(1796064841721L))
    }
}
