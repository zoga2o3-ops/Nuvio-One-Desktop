package com.nuvio.app.features.iptv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * One entry in an HLS media playlist.
 *
 * [sequence] is the media sequence number of the first segment in the playlist, so a segment can
 * be recognised again after the playlist has moved on.
 */
internal data class HlsSegment(
    val url: String,
    val durationSeconds: Double?,
    /** The segment's position in the stream, so a re-read playlist does not re-download one. */
    val sequence: Long,
)

/** A parsed HLS media playlist. */
internal data class HlsPlaylist(
    val segments: List<HlsSegment>,
    /** True when the stream is live (no ENDLIST), so the playlist must be re-read. */
    val isLive: Boolean,
    /** Seconds to wait before re-reading a live playlist. */
    val targetDurationSeconds: Int,
)

/**
 * Parses an HLS media playlist.
 *
 * Only media playlists are handled: a master playlist lists variant streams rather than segments,
 * and the caller picks the variant before calling this. Lines are resolved against the playlist's
 * own URL so relative segment URIs work.
 */
internal fun parseHlsPlaylist(
    content: String,
    playlistUrl: String,
): HlsPlaylist? {
    val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.isEmpty() || !lines.first().startsWith("#EXTM3U", ignoreCase = true)) return null

    // A master playlist names variant streams, not media: its URIs are not segments. The caller
    // picks a variant first, then parses that media playlist instead.
    if (lines.any { it.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) }) return null

    var mediaSequence = 0L
    var targetDuration = 2
    var duration: Double? = null
    val segments = mutableListOf<HlsSegment>()

    lines.forEach { line ->
        when {
            line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
            }
            line.startsWith("#EXT-X-TARGETDURATION:", ignoreCase = true) -> {
                targetDuration = line.substringAfter(':').trim().toIntOrNull()
                    ?.takeIf { it > 0 }
                    ?: targetDuration
            }
            line.startsWith("#EXTINF:", ignoreCase = true) -> {
                // "#EXTINF:9.009," or "#EXTINF:9.009,title"
                duration = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()
            }
            line.startsWith("#") -> Unit
            else -> {
                segments += HlsSegment(
                    url = resolveHlsUrl(playlistUrl, line),
                    durationSeconds = duration,
                    sequence = mediaSequence + segments.size,
                )
                duration = null
            }
        }
    }
    if (segments.isEmpty()) return null
    return HlsPlaylist(
        segments = segments,
        isLive = lines.none { it.startsWith("#EXT-X-ENDLIST", ignoreCase = true) },
        targetDurationSeconds = targetDuration,
    )
}

/**
 * Picks the best variant from a master playlist.
 *
 * The highest `BANDWIDTH` whose resolution is at most 1080p is taken: recording something larger
 * would only cost disk and gain nothing, since the source is usually capped there anyway.
 */
internal fun pickHlsVariant(content: String, playlistUrl: String): String? {
    val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.none { it.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) }) return null

    var best: Pair<Long, String>? = null
    var bestAny: Pair<Long, String>? = null
    var pendingBandwidth: Long? = null
    var pendingHeight: Int? = null
    lines.forEach { line ->
        when {
            line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) -> {
                val attributes = line.substringAfter(':')
                pendingBandwidth = Regex("BANDWIDTH=(\\d+)").find(attributes)?.groupValues?.get(1)?.toLongOrNull()
                pendingHeight = Regex("RESOLUTION=\\d+x(\\d+)").find(attributes)?.groupValues?.get(1)?.toIntOrNull()
            }
            line.startsWith("#") -> Unit
            else -> {
                val bandwidth = pendingBandwidth ?: 0L
                val height = pendingHeight
                val resolved = resolveHlsUrl(playlistUrl, line)
                if (height == null || height <= 1080) {
                    val current = best
                    if (current == null || bandwidth > current.first) best = bandwidth to resolved
                }
                val any = bestAny
                if (any == null || bandwidth > any.first) bestAny = bandwidth to resolved
                pendingBandwidth = null
                pendingHeight = null
            }
        }
    }
    // A stream that only offers 4K still has to be recordable, so fall back to it.
    return (best ?: bestAny)?.second
}

/** Resolves a possibly relative playlist URI against the playlist's own address. */
internal fun resolveHlsUrl(base: String, reference: String): String {
    val trimmed = reference.trim()
    if (trimmed.isEmpty()) return base
    return runCatching { URI.create(base).resolve(trimmed).toString() }.getOrDefault(trimmed)
}

/** True when a fetched body looks like an HLS playlist rather than media. */
internal fun looksLikeHlsPlaylist(contentType: String?, bodyPrefix: String): Boolean {
    val type = contentType.orEmpty().lowercase()
    if ("mpegurl" in type || "m3u" in type) return true
    return bodyPrefix.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        .startsWith("#EXTM3U", ignoreCase = true)
}

/**
 * Records an HLS channel by downloading its segments in order and appending them to [file].
 *
 * This is what makes HLS channels recordable at all: they have no single stream to copy, only a
 * playlist that keeps being rewritten. Segments are appended as raw transport-stream bytes, and
 * the playlist is re-read while it is live, so the recording follows the stream instead of ending
 * when the first playlist is exhausted.
 *
 * Returns normally when the stream ends (ENDLIST) and throws when it fails, so the caller can
 * decide between "finished" and "failed".
 */
internal suspend fun recordHlsStream(
    playlistUrl: String,
    file: Path,
    headers: Map<String, String>,
    requestBody: (url: String, headers: Map<String, String>) -> Pair<Int, String>,
    segmentBody: (url: String, headers: Map<String, String>) -> InputStream?,
): Long {
    var written = 0L
    val seen = linkedSetOf<String>()
    var polls = 0

    var currentUrl = playlistUrl
    val rawPlaylist = fetchHlsText(currentUrl, headers, requestBody)
    val firstPlaylist = rawPlaylist?.let { parseHlsPlaylist(it, currentUrl) }
    // A master playlist only names variants, so no media playlist parses out of it: follow the
    // chosen variant to reach the segments.
    val initial: HlsPlaylist = firstPlaylist ?: run {
        val variant = rawPlaylist?.let { pickHlsVariant(it, currentUrl) } ?: return 0L
        IptvRecorderLog.line("hls variant chosen: $variant")
        currentUrl = variant
        val variantBody = fetchHlsText(currentUrl, headers, requestBody) ?: return 0L
        parseHlsPlaylist(variantBody, currentUrl) ?: return 0L
    }
    var playlist: HlsPlaylist = initial

    while (currentCoroutineContext().isActive) {
        for (segment in playlist.segments) {
            if (!currentCoroutineContext().isActive) break
            // Segments are appended once: a live playlist repeats its tail on every re-read.
            val key = "${segment.sequence}|${segment.url}"
            if (key in seen) continue
            seen += key
            val bytes = downloadSegment(segment.url, headers, segmentBody)
            if (bytes != null && bytes.isNotEmpty()) {
                Files.newOutputStream(
                    file,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                ).use { output -> output.write(bytes) }
                written += bytes.size
                IptvRecorderLog.line("hls segment seq=${segment.sequence} bytes=${bytes.size} total=$written")
            }
        }
        if (!playlist.isLive) break
        // A live playlist is rewritten; wait about half its target duration and read it again.
        delay((playlist.targetDurationSeconds * 500L).coerceIn(1_000L, 10_000L))
        polls++
        val refreshed = fetchHlsPlaylist(currentUrl, headers, requestBody)
        if (refreshed == null) {
            IptvRecorderLog.line("hls playlist ended after $polls re-reads, $written bytes")
            if (written > 0L) break else return 0L
        } else {
            playlist = refreshed
            // A finished stream says so; stop rather than polling for ever.
            if (!playlist.isLive) {
                // One last pass over the final playlist, then out.
                val remaining = playlist.segments.filterNot { "${it.sequence}|${it.url}" in seen }
                remaining.forEach { segment ->
                    val bytes = downloadSegment(segment.url, headers, segmentBody)
                    if (bytes != null && bytes.isNotEmpty()) {
                        Files.newOutputStream(
                            file,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND,
                        ).use { output -> output.write(bytes) }
                        written += bytes.size
                    }
                }
                IptvRecorderLog.line("hls stream ended at ENDLIST, $written bytes")
                break
            }
        }
    }
    return written
}

private suspend fun fetchHlsText(
    url: String,
    headers: Map<String, String>,
    requestBody: (String, Map<String, String>) -> Pair<Int, String>,
): String? = runCatching { requestBody(url, headers).second }.getOrNull()

private suspend fun fetchHlsPlaylist(
    url: String,
    headers: Map<String, String>,
    requestBody: (String, Map<String, String>) -> Pair<Int, String>,
): HlsPlaylist? {
    val (status, body) = runCatching { requestBody(url, headers) }.getOrNull() ?: return null
    if (status !in 200..299) {
        IptvRecorderLog.line("hls playlist HTTP $status")
        return null
    }
    return parseHlsPlaylist(body, url)
}

private suspend fun downloadSegment(
    url: String,
    headers: Map<String, String>,
    segmentBody: (String, Map<String, String>) -> InputStream?,
): ByteArray? {
    val stream = runCatching { segmentBody(url, headers) }.getOrNull() ?: return null
    return runCatching {
        stream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                if (read == 0) continue
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray()
        }
    }.getOrNull()
}

/** A plain HTTP GET returning the body as text, used for playlists. */
internal fun httpGetTextForRecording(url: String, headers: Map<String, String>): Pair<Int, String> {
    var connection: HttpURLConnection? = null
    try {
        connection = URI.create(url).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        headers.forEach { (key, value) -> if (key.isNotBlank()) connection.setRequestProperty(key, value) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.use { input ->
            val bytes = input.readBytes()
            String(bytes, Charsets.UTF_8)
        }.orEmpty()
        return status to body
    } catch (error: IOException) {
        throw error
    } finally {
        connection?.disconnect()
    }
}

/** Opens a segment for streaming; the caller reads and closes it. */
internal fun httpOpenForRecording(url: String, headers: Map<String, String>): InputStream? {
    val connection = URI.create(url).toURL().openConnection() as HttpURLConnection
    connection.instanceFollowRedirects = true
    connection.connectTimeout = 20_000
    connection.readTimeout = 60_000
    headers.forEach { (key, value) -> if (key.isNotBlank()) connection.setRequestProperty(key, value) }
    if (connection.responseCode !in 200..299) {
        connection.disconnect()
        return null
    }
    return connection.inputStream
}

/** Cancellation inside the HLS loop must reach the caller, not be swallowed as a failure. */
internal fun rethrowCancellation(error: Throwable) {
    if (error is CancellationException) throw error
}
