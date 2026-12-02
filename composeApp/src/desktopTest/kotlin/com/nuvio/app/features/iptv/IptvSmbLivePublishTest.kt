package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Publishes to a real SMB share with the app's own code, then reads it back the way the TV does.
 *
 * This is the check that was missing: the unit tests only ever exercised the folder-name and
 * `info.json` helpers, so a publish that silently returned early — because a guard matched the
 * share name — still "passed". It runs only when a share is configured for this machine.
 */
class IptvSmbLivePublishTest {
    private val dir: java.nio.file.Path = Files.createTempDirectory("nuvio-live-")

    @AfterTest
    fun cleanUp() {
        runCatching {
            Files.walk(dir).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    @Test
    fun publishingToTheConfiguredShareProducesAFolderTheTvCanRead() {
        // The share's password is stored with DPAPI and cannot be read from a test JVM, so this
        // takes the connection details from the environment:
        //   NUVIO_TEST_SMB_HOST / SHARE / USER / PASS
        val host = System.getenv("NUVIO_TEST_SMB_HOST")
        val share = System.getenv("NUVIO_TEST_SMB_SHARE")
        val user = System.getenv("NUVIO_TEST_SMB_USER").orEmpty()
        val pass = System.getenv("NUVIO_TEST_SMB_PASS").orEmpty()
        if (host.isNullOrBlank() || share.isNullOrBlank()) {
            println("IptvSmbLivePublishTest: set NUVIO_TEST_SMB_HOST/_SHARE/_USER/_PASS to run this")
            return
        }
        val config = IptvSmbConfig(host = host, share = share, username = user, password = pass)
        println("IptvSmbLivePublishTest: publishing to ${config.label}")
        val started = System.currentTimeMillis()
        val title = "Publish Check"
        val folder = IptvRecordingPublisher.folderFor(title, started)

        try {
            val media = dir.resolve("media.ts").also { Files.write(it, ByteArray(4096) { 0x47 }) }
            val uploaded = IptvRecordingPublisher.uploadMedia(config, folder, media)
            assertTrue(uploaded != null, "the media must upload; a null means the share refused it")

            val published = IptvRecordingPublisher.publish(
                config = config,
                folder = folder,
                info = IptvRecordingPublisher.RecordingInfo(
                    title = title,
                    channelName = "Publish Check HD",
                    startedAtMs = started,
                    endedAtMs = started + 60_000,
                    status = "DONE",
                    durationSec = 60.0,
                    sizeBytes = 4096,
                ),
                mediaName = uploaded,
            )
            assertTrue(published, "info.json and index.m3u8 must be written to the share")

            // Read it back exactly as a share scan does.
            val info = IptvSmbClient.readText(config, "$folder/info.json")
            assertTrue(info != null, "info.json must be readable back from the share")
            val rec = SharedRecording.parse(info!!, folder, folder)
            assertEquals(title, rec?.title)
            assertEquals("DONE", rec?.status)
            assertTrue(rec?.isRecording == false)
            assertTrue(IptvSmbClient.exists(config, "$folder/index.m3u8"), "the playlist must be there")

            // And it must appear in the scan the recordings list uses.
            val scanned = IptvSharedRecordings.scan(config)
            assertTrue(
                scanned.any { it.shareDir.trim('/') == folder },
                "the published folder must show up in the share scan; saw ${scanned.map { it.shareDir }}",
            )
        } finally {
            // Best effort: this test is about publishing, and a failure to tidy up must not be
            // reported as a publishing failure. Any debris is visible on the share by name.
            IptvRecordingPublisher.remove(config, folder)
        }
    }
}
