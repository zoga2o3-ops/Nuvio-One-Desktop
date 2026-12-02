package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Live TV DVR.
 *
 * Two kinds of channel are handled:
 *  - a direct MPEG-TS/MP4 stream is copied byte for byte, with reconnects when the provider ends
 *    the response;
 *  - an HLS channel (a playlist, or an endpoint that answers with one) is recorded by following
 *    its segments, which is the only way an adaptive channel can be recorded at all.
 *
 * Every decision is logged to [IptvRecorderLog]: a debug report previously contained nothing about
 * a failed recording, which made "it starts then stops" impossible to diagnose.
 */
internal object IptvRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var job: Job? = null
    private var connection: HttpURLConnection? = null
    private var generation = 0L

    var activeFile by mutableStateOf<Path?>(null)
        private set
    var activeName by mutableStateOf("")
        private set
    /** The channel a recording is of; [activeName] is the programme's title. */
    var activeChannelName by mutableStateOf("")
        private set
    var startedAtMs by mutableStateOf(0L)
        private set
    var recording by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** True when the current recording is following an HLS playlist. */
    var recordingHls by mutableStateOf(false)
        private set

    val isRecording: Boolean get() = recording

    val directory: Path
        get() = IptvRecordingStore.folder().also { Files.createDirectories(it) }

    fun recordings(): List<Path> = runCatching {
        Files.list(directory).use { stream ->
            stream
                .filter { Files.isRegularFile(it) && !it.fileName.toString().endsWith(".json") }
                .sorted(Comparator.comparing<Path, Long> { Files.getLastModifiedTime(it).toMillis() }.reversed())
                .toList()
        }
    }.getOrDefault(emptyList())

    fun delete(path: Path) {
        runCatching { Files.deleteIfExists(path) }
        IptvRecordingMetaStore.delete(path)
    }

    /**
     * Starts recording [url]. [name] is what the recording is called — the programme on now, as
     * the TV names it; [channelName] is the channel it is on, kept separately because the folder is
     * named from [name] while `info.json` records both.
     */
    fun start(
        name: String,
        url: String,
        headers: Map<String, String>,
        channelName: String = "",
    ) {
        synchronized(lock) {
            if (recording) {
                IptvRecorderLog.line("start ignored: already recording $activeName")
                return
            }
            error = null
            val looksHls = url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
            val safeName = name
                .replace(Regex("""[^A-Za-z0-9._ -]"""), "_")
                .trim()
                .take(60)
                .ifBlank { "recording" }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            // An HLS recording becomes one transport stream, so the extension never follows the
            // playlist's own suffix.
            val extension = if (!looksHls && url.substringBefore('?').endsWith(".mp4", ignoreCase = true)) "mp4" else "ts"
            val file = directory.resolve("$safeName-$stamp.$extension")
            val run = ++generation
            activeFile = file
            activeName = name
            activeChannelName = channelName.ifBlank { name }
            startedAtMs = System.currentTimeMillis()
            recording = true
            recordingHls = looksHls
            IptvRecordingMetaStore.write(
                file,
                IptvRecordingMeta(
                    title = name,
                    channelName = activeChannelName,
                    startedAtMs = startedAtMs,
                    status = IptvRecordingMeta.RECORDING,
                ),
            )
            IptvRecorderLog.line(
                "start name=\"$name\" channel=\"$activeChannelName\" hls=$looksHls file=${file.fileName} " +
                    "headers=${headers.keys.joinToString(",")}",
            )
            job = scope.launch { capture(run, file, url, headers) }
            // Announce it on the share straight away so the TV and phone show it as recording;
            // the media follows when it finishes, because they read a file's whole length before
            // playing it and a partly-copied file would play cut short.
            publishToShare(
                name = name,
                file = file,
                startedAtMs = startedAtMs,
                status = "RECORDING",
                media = null,
                channelName = activeChannelName,
            )
        }
    }

    /**
     * The folder this recording occupies on the share, or null when no share is set up.
     *
     * Named and placed the way the TV does it: the title plus start time, at the share root.
     */
    private fun shareFolder(title: String, startedAtMs: Long): Pair<IptvSmbConfig, String>? {
        val config = IptvSmbStore.load() ?: return null
        return config to IptvRecordingPublisher.folderFor(title, startedAtMs)
    }

    /**
     * Called after a recording has been written to the share, so the recordings list can re-read
     * it instead of waiting for the user to press Refresh.
     */
    var onPublished: (() -> Unit)? = null

    /**
     * Writes (or updates) this recording's entry on the share. The media is only uploaded once the
     * recording ends, so other devices never open a half-written file.
     */
    private fun publishToShare(
        name: String,
        file: Path,
        startedAtMs: Long,
        status: String,
        media: Path?,
        channelName: String = "",
    ) {
        val (config, folder) = shareFolder(name, startedAtMs) ?: return
        scope.launch(Dispatchers.IO) {
            var published = false
            runCatching {
                val size = media?.let { runCatching { Files.size(it) }.getOrDefault(0L) } ?: 0L
                val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
                val uploaded = media?.let { IptvRecordingPublisher.uploadMedia(config, folder, it) }
                published = IptvRecordingPublisher.publish(
                    config = config,
                    folder = folder,
                    info = IptvRecordingPublisher.RecordingInfo(
                        // The programme's title names the recording; the channel it was on goes
                        // in its own field, the way the TV splits them.
                        title = name,
                        channelName = channelName.ifBlank { name },
                        startedAtMs = startedAtMs,
                        endedAtMs = if (media != null) System.currentTimeMillis() else null,
                        status = status,
                        durationSec = durationMs / 1000.0,
                        sizeBytes = size,
                    ),
                    mediaName = uploaded,
                )
            }
            if (published) onPublished?.invoke()
        }
    }

    private suspend fun capture(run: Long, file: Path, url: String, headers: Map<String, String>) {
        var failure: Exception? = null
        var emptyResponses = 0
        var reconnects = 0
        var hlsSwitched = false
        try {
            while (currentCoroutineContext().isActive) {
                var conn: HttpURLConnection? = null
                var bytesThisResponse = 0L
                try {
                    conn = URI.create(url).toURL().openConnection() as HttpURLConnection
                    synchronized(lock) {
                        if (generation != run) return
                        connection = conn
                    }
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 60_000
                    headers.forEach { (key, value) -> if (key.isNotBlank()) conn.setRequestProperty(key, value) }
                    if (headers.keys.none { it.equals("User-Agent", true) }) {
                        conn.setRequestProperty("User-Agent", "NuvioOneDesktop/0.1")
                    }

                    val status = conn.responseCode
                    val contentType = conn.contentType
                    IptvRecorderLog.line("connect status=$status type=$contentType attempt=${reconnects + 1}")
                    if (status in 400..499 && status != 408 && status != 429) {
                        throw PermanentRecordingException("The channel returned HTTP $status.")
                    }
                    if (status !in 200..299) throw IOException("The channel returned HTTP $status.")

                    BufferedInputStream(conn.inputStream).use { input ->
                        // An endpoint that answers with a playlist rather than media is recorded
                        // by following its segments instead of failing.
                        if (isHlsResponse(contentType, input)) {
                            hlsSwitched = true
                            IptvRecorderLog.line("hls detected from response, following segments")
                            conn.disconnect()
                            synchronized(lock) { if (connection === conn) connection = null }
                            recordHls(run, file, url, headers)
                            return
                        }
                        Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            while (currentCoroutineContext().isActive) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                output.write(buffer, 0, read)
                                bytesThisResponse += read
                            }
                        }
                    }
                    if (bytesThisResponse == 0L) {
                        emptyResponses++
                        IptvRecorderLog.line("response ended with no data (empty=$emptyResponses)")
                        if (emptyResponses >= MAX_EMPTY_RESPONSES) {
                            throw IOException("The channel closed without sending any video data.")
                        }
                    } else {
                        IptvRecorderLog.line("response ended after $bytesThisResponse bytes, reconnecting")
                        emptyResponses = 0
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PermanentRecordingException) {
                    throw e
                } catch (e: Exception) {
                    IptvRecorderLog.line("attempt failed: ${e.javaClass.simpleName}: ${e.message}")
                    if (bytesThisResponse == 0L) emptyResponses++ else emptyResponses = 0
                    if (emptyResponses >= MAX_EMPTY_RESPONSES) throw e
                } finally {
                    conn?.disconnect()
                    synchronized(lock) {
                        if (connection === conn) connection = null
                    }
                }

                reconnects++
                val backoff = (500L shl reconnects.coerceAtMost(5)).coerceAtMost(MAX_RECONNECT_DELAY_MS)
                delay(backoff)
            }
        } catch (e: CancellationException) {
            IptvRecorderLog.line("stopped by the user")
        } catch (e: Exception) {
            failure = e
        } finally {
            synchronized(lock) {
                // This run is still the current one (`start` sets run = ++generation). A newer
                // recording would have bumped `generation`, which is the only case to skip:
                // stopping by hand no longer bumps it, so a manual stop still publishes.
                if (generation == run) {
                    error = failure?.message ?: failure?.javaClass?.simpleName
                    recording = false
                    recordingHls = false
                    job = null
                    val size = runCatching { Files.size(file) }.getOrDefault(0L)
                    IptvRecorderLog.line(
                        "stopped failure=${error ?: "none"} hls=$hlsSwitched bytes=$size",
                    )
                    if (failure != null && size == 0L) {
                        runCatching { Files.deleteIfExists(file) }
                        IptvRecordingMetaStore.delete(file)
                        if (activeFile == file) activeFile = null
                    } else {
                        IptvRecordingMetaStore.finish(
                            file,
                            if (failure == null) IptvRecordingMeta.DONE else IptvRecordingMeta.FAILED,
                        )
                    }
                    // The recording is complete: copy the media up and mark it finished so the TV
                    // and phone can play it.
                    if (size > 0L) {
                        publishToShare(
                            name = activeName.ifBlank { file.fileName.toString() },
                            file = file,
                            startedAtMs = startedAtMs,
                            status = if (failure == null) "DONE" else "FAILED",
                            media = file,
                            channelName = activeChannelName,
                        )
                    }
                }
            }
        }
    }

    /** Follows an HLS playlist into the same file, using the shared segment recorder. */
    private suspend fun recordHls(
        run: Long,
        file: Path,
        url: String,
        headers: Map<String, String>,
    ) {
        try {
            recordHlsStream(
                playlistUrl = url,
                file = file,
                headers = headers,
                requestBody = ::httpGetTextForRecording,
                segmentBody = ::httpOpenForRecording,
            )
            synchronized(lock) {
                if (generation == run) {
                    error = null
                    recording = false
                    recordingHls = false
                    job = null
                    IptvRecorderLog.line("hls recording finished, ${runCatching { Files.size(file) }.getOrDefault(0L)} bytes")
                    IptvRecordingMetaStore.finish(file, IptvRecordingMeta.DONE)
                    // HLS ends through this path rather than the capture loop's finally block.
                    if (runCatching { Files.size(file) }.getOrDefault(0L) > 0L) {
                        publishToShare(
                            name = activeName.ifBlank { file.fileName.toString() },
                            file = file,
                            startedAtMs = startedAtMs,
                            status = "DONE",
                            media = file,
                            channelName = activeChannelName,
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            IptvRecorderLog.line("hls stopped by the user")
            IptvRecordingMetaStore.finish(file, IptvRecordingMeta.DONE)
            // A user stop still leaves a complete file: publish it so the share is not left
            // showing this recording as still running.
            synchronized(lock) {
                if (generation == run) {
                    error = null
                    recording = false
                    recordingHls = false
                    job = null
                }
            }
            if (runCatching { Files.size(file) }.getOrDefault(0L) > 0L) {
                publishToShare(
                    name = activeName.ifBlank { file.fileName.toString() },
                    file = file,
                    startedAtMs = startedAtMs,
                    status = "DONE",
                    media = file,
                    channelName = activeChannelName,
                )
            }
        } catch (e: Exception) {
            synchronized(lock) {
                if (generation == run) {
                    error = e.message ?: e.javaClass.simpleName
                    recording = false
                    recordingHls = false
                    job = null
                    IptvRecorderLog.line("hls failed: ${e.message}")
                    IptvRecordingMetaStore.finish(file, IptvRecordingMeta.FAILED)
                }
            }
        }
    }

    private fun isHlsResponse(contentType: String?, input: BufferedInputStream): Boolean {
        val type = contentType.orEmpty().lowercase(Locale.ROOT)
        if ("mpegurl" in type || "m3u" in type) return true
        input.mark(HLS_PREFIX_BYTES)
        val prefix = ByteArray(HLS_PREFIX_BYTES)
        val count = input.read(prefix)
        input.reset()
        if (count <= 0) return false
        return String(prefix, 0, count, Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            .startsWith("#EXTM3U", ignoreCase = true)
    }

    fun stop() {
        val activeConnection: HttpURLConnection?
        val activeJob: Job?
        synchronized(lock) {
            activeConnection = connection
            connection = null
            activeJob = job
            recording = false
            recordingHls = false
        }
        IptvRecorderLog.line("stop requested")
        activeConnection?.disconnect()
        // Cancelling runs the capture loop's finally block, which is where the finished file is
        // published. `generation` is deliberately not bumped here: doing so made that guard fail,
        // so a manually stopped recording never reached the share and stayed "recording now".
        activeJob?.cancel()
    }

    private class PermanentRecordingException(message: String) : IOException(message)

    private const val HLS_PREFIX_BYTES = 64
    private const val MAX_EMPTY_RESPONSES = 5
    private const val MAX_RECONNECT_DELAY_MS = 10_000L
}
