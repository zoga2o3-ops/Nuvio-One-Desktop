package com.nuvio.app.features.iptv

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IptvRecorderTest {
    @Test
    fun reconnectsWhenLiveStreamClosesAResponse() {
        val directory = Files.createTempDirectory("nuvio-iptv-recorder-test-")
        val previousFolder = IptvRecordingStore.folder()
        val requests = AtomicInteger()
        val secondResponseStarted = CountDownLatch(1)
        val finishSecondResponse = CountDownLatch(1)
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/live") { exchange ->
            val request = requests.incrementAndGet()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { output ->
                output.write("chunk-$request".toByteArray())
                output.flush()
                if (request == 2) {
                    secondResponseStarted.countDown()
                    finishSecondResponse.await(5, TimeUnit.SECONDS)
                }
            }
        }
        server.start()
        try {
            IptvRecordingStore.setFolder(directory)
            IptvRecorder.start("Live channel", "http://127.0.0.1:${server.address.port}/live", emptyMap())

            assertTrue(secondResponseStarted.await(8, TimeUnit.SECONDS), "recorder should reconnect after the first response ends")
            awaitCondition { IptvRecorder.recordings().firstOrNull()?.let(Files::size)?.let { it >= 14L } == true }

            assertTrue(IptvRecorder.recording, "a short HTTP response must not end the recording")
            assertEquals("chunk-1chunk-2", Files.readString(IptvRecorder.recordings().first()))
        } finally {
            IptvRecorder.stop()
            finishSecondResponse.countDown()
            server.stop(0)
            executor.shutdownNow()
            IptvRecordingStore.setFolder(previousFolder)
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun recordsAnHlsChannelReturnedFromAnEndpointWithoutAnM3u8Suffix() {
        val directory = Files.createTempDirectory("nuvio-iptv-hls-recorder-test-")
        val previousFolder = IptvRecordingStore.folder()
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        val base = { "http://127.0.0.1:${server.address.port}" }
        server.createContext("/channel") { exchange ->
            // A media playlist naming two segments, then ending: the recorder should write both.
            val manifest = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:4
                #EXT-X-MEDIA-SEQUENCE:1
                #EXTINF:4.0,
                seg1.ts
                #EXTINF:4.0,
                seg2.ts
                #EXT-X-ENDLIST
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            exchange.sendResponseHeaders(200, manifest.size.toLong())
            exchange.responseBody.use { it.write(manifest) }
        }
        server.createContext("/seg1.ts") { exchange ->
            val bytes = "SEGMENT-ONE".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/seg2.ts") { exchange ->
            val bytes = "SEGMENT-TWO".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            IptvRecordingStore.setFolder(directory)
            IptvRecorder.start("HLS channel", "${base()}/channel?id=123", emptyMap())
            awaitCondition {
                IptvRecorder.recordings().firstOrNull()?.let(Files::size)?.let { it >= 22L } == true
            }

            assertEquals(
                "SEGMENT-ONESEGMENT-TWO",
                Files.readString(IptvRecorder.recordings().first()),
            )
        } finally {
            IptvRecorder.stop()
            server.stop(0)
            executor.shutdownNow()
            IptvRecordingStore.setFolder(previousFolder)
            directory.toFile().deleteRecursively()
        }
    }

    private fun awaitCondition(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(condition(), "condition did not become true within ${timeoutMs}ms")
    }
}
