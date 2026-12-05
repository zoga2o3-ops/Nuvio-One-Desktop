package com.nuvio.app.features.iptv

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Stopping a recording by hand still has to finish it.
 *
 * `stop()` used to bump the run generation before cancelling the capture job, so the job's
 * `finally` block saw `generation != run` and skipped publishing. The share was then left with a
 * folder whose `info.json` still said RECORDING, which the TV and phone showed as "recording now"
 * forever.
 */
class IptvRecorderStopTest {
    private val isolatedStorage: java.nio.file.Path = Files.createTempDirectory("nuvio-rec-stop-")
        .also { System.setProperty("nuvio.iptv.storageDir", it.toString()) }

    init {
        require(Files.isDirectory(isolatedStorage))
        IptvGuideAssignmentStore.clear()
        // This test starts a real recording. Publishing happens automatically whenever an SMB
        // share is configured, and `DesktopStorage` reads the *real* %APPDATA% folder regardless of
        // `nuvio.iptv.storageDir`, so a developer machine with a share set up would otherwise have
        // this test's recording uploaded to it. Clearing the share here keeps the test local.
        IptvSmbStore.clear()
    }

    @AfterTest
    fun tearDown() {
        IptvSmbStore.clear()
        IptvRecorder.stop()
        IptvRecordingStore.reset()
    }

    @Test
    fun stoppingByHandLeavesAFinishedFile() = runBlocking {
        // Record into a temp folder: the default is the real %APPDATA% one, which holds the
        // user's own recordings and must not be touched or counted here.
        val recordingsDir = Files.createTempDirectory("nuvio-rec-files-")
        IptvRecordingStore.setFolder(recordingsDir)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        // A stream that keeps sending until the client disconnects.
        server.createContext("/live") { exchange ->
            exchange.responseHeaders.add("Content-Type", "video/mp2t")
            exchange.sendResponseHeaders(200, 0)
            runCatching {
                exchange.responseBody.use { body ->
                    val chunk = ByteArray(188 * 100)
                    while (true) {
                        body.write(chunk)
                        body.flush()
                        Thread.sleep(20)
                    }
                }
            }.onFailure { }
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/live"
            IptvRecorder.start("Stop Test", url, emptyMap())
            // Let it write some bytes, then stop it the way the UI button does.
            Thread.sleep(700)
            IptvRecorder.stop()

            // The job cancels asynchronously; wait for the file to be closed and settled.
            var size = 0L
            repeat(60) {
                val file = IptvRecorder.activeFile
                size = file?.let { runCatching { Files.size(it) }.getOrDefault(0L) } ?: 0L
                if (!IptvRecorder.isRecording && size > 0L) return@repeat
                Thread.sleep(100)
            }

            assertTrue(!IptvRecorder.isRecording, "stopping must clear the recording flag")
            val recordings = IptvRecorder.recordings()
            assertEquals(1, recordings.size, "the stopped recording should still be listed")
            assertTrue(Files.size(recordings.single()) > 0L, "it should hold the bytes written before the stop")
        } finally {
            server.stop(0)
            IptvRecorder.stop()
        }
    }
}
