package com.nuvio.app.features.iptv

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Publishes this computer's recordings to the SMB share in the layout the TV and phone apps read.
 *
 * Desktop recordings are single `.ts`/`.mp4` files and were never written to the share, so other
 * devices could not see them even though they share the same folder. The TV and phone discover a
 * recording by finding a folder holding `info.json`, then play `<folder>/index.m3u8`; this writes
 * exactly that, with one playlist entry naming the file.
 *
 * Only the metadata folder is written while recording. The media is copied when it finishes,
 * because both other apps read the whole file's length before playing it and an unfinished copy
 * would play truncated.
 */
internal object IptvRecordingPublisher {
    private val json = Json { prettyPrint = true }

    /** Characters the TV replaces in a folder name. */
    private val invalidName = Regex("""[\\/:*?"<>|]""")

    /**
     * A recording's folder on the share, named the way the TV names it: the title and the start
     * time, e.g. `Family Matters 2026-11-30 13-54`.
     *
     * It sits at the share root, not under a `recordings/` folder: that is where the TV puts its
     * own recordings, and both apps scan the root. A `recordings/` subfolder is the *phone's*
     * layout, so writing there made desktop recordings land somewhere the TV's own naming never
     * does.
     */
    fun folderFor(title: String, startedAtMs: Long): String {
        val clean = title.trim()
            .replace(invalidName, "_")
            .trim('_', ' ', '.')
            .take(80)
            .ifBlank { "Recording" }
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", java.util.Locale.US)
            .format(java.util.Date(startedAtMs))
        return "$clean $stamp"
    }

    /** The TV's recording id: `rec` followed by the start time in milliseconds. */
    fun idFor(startedAtMs: Long): String = "rec$startedAtMs"

    /**
     * Writes `info.json` and `index.m3u8` for a recording that has just started or just finished.
     *
     * [mediaName] is the file name inside the folder once the media is there; pass null while it
     * has not been copied yet, so the playlist is not written pointing at nothing.
     */
    fun publish(
        config: IptvSmbConfig,
        folder: String,
        info: RecordingInfo,
        mediaName: String?,
    ): Boolean = runCatching {
        IptvSmbClient.writeText(config, "$folder/info.json", infoJson(info, folder))
        if (mediaName != null) {
            IptvSmbClient.writeText(config, "$folder/index.m3u8", playlistFor(mediaName, info))
        }
        true
    }.getOrElse {
        IptvRecorderLog.line("share publish failed for $folder: ${it.javaClass.simpleName}: ${it.message}")
        false
    }

    /**
     * The same files, written to a local folder. Used by tests to check the published format with
     * the very code that produces it, without needing an SMB server.
     */
    internal fun publishForTest(folder: String, info: RecordingInfo, mediaName: String?): Boolean =
        runCatching {
            val target = Path.of(folder).also { Files.createDirectories(it) }
            Files.writeString(target.resolve("info.json"), infoJson(info, folder))
            if (mediaName != null) Files.writeString(target.resolve("index.m3u8"), playlistFor(mediaName, info))
            true
        }.getOrDefault(false)

    /** Copies the finished media onto the share, replacing any earlier copy, then publishes it. */
    fun uploadMedia(config: IptvSmbConfig, folder: String, file: Path): String? = runCatching {
        val target = "$folder/${file.fileName}"
        IptvSmbClient.copyUp(config, target, file)
        file.fileName.toString()
    }.getOrElse {
        IptvRecorderLog.line("share upload failed for $folder: ${it.javaClass.simpleName}: ${it.message}")
        null
    }

    /** Removes a recording's folder from the share; false when it could not be deleted. */
    fun remove(config: IptvSmbConfig, folder: String): Boolean =
        IptvSmbClient.deleteRecursively(config, folder)

    /**
     * `info.json`, using the field names the TV and phone read.
     *
     * `id` is the TV's own form (`rec<startedAtMs>`), not the folder name: the TV keys a recording
     * on the id and resolves the folder through `smbDir`, so matching both keeps a desktop
     * recording indistinguishable from one the TV made.
     */
    private fun infoJson(info: RecordingInfo, folder: String): String = buildJsonObject {
        put("id", idFor(info.startedAtMs))
        put("channelKey", info.channelKey)
        put("channelName", info.channelName)
        put("channelLogo", info.channelLogo.orEmpty())
        put("title", info.title)
        put("episode", info.episode.orEmpty())
        put("description", info.description.orEmpty())
        put("programStartMs", info.programStartMs)
        put("programStopMs", info.programStopMs)
        put("startedAtMs", info.startedAtMs)
        put("stopAtMs", info.stopAtMs)
        put("endedAtMs", info.endedAtMs ?: 0L)
        put("status", info.status)
        put("durationSec", info.durationSec)
        put("sizeBytes", info.sizeBytes)
        put("problem", info.problem.orEmpty())
        put("seriesId", info.seriesId.orEmpty())
        put("fromCatchup", false)
        put("expectedSec", info.expectedSec)
        put("smb", true)
        put("smbDir", folder)
        put("joinedFile", "")
    }.toString()

    /**
     * A one-entry media playlist naming the recording's single file.
     *
     * `#EXT-X-TARGETDURATION` is the longest segment's length, which here is the whole recording;
     * `#EXT-X-ENDLIST` marks it finished so no player treats it as a live stream still growing.
     */
    private fun playlistFor(mediaName: String, info: RecordingInfo): String {
        val seconds = info.durationSec.coerceAtLeast(0.0)
        // HLS counts target duration in whole seconds, rounded up.
        val target = kotlin.math.ceil(seconds).toInt().coerceAtLeast(1)
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:6")
            appendLine("#EXT-X-TARGETDURATION:$target")
            appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
            appendLine("#EXTINF:${"%.3f".format(java.util.Locale.US, seconds)},")
            appendLine(mediaName)
            appendLine("#EXT-X-ENDLIST")
        }
    }

    /** The fields a recording needs, mirroring the TV's `info.json`. */
    internal data class RecordingInfo(
        val title: String,
        val channelKey: String = "",
        val channelName: String = "",
        val channelLogo: String? = null,
        val episode: String? = null,
        val description: String? = null,
        val programStartMs: Long = 0L,
        val programStopMs: Long = 0L,
        val startedAtMs: Long = 0L,
        val stopAtMs: Long = 0L,
        val endedAtMs: Long? = null,
        val status: String = "DONE",
        val durationSec: Double = 0.0,
        val sizeBytes: Long = 0L,
        val problem: String? = null,
        val seriesId: String? = null,
        val expectedSec: Double = 0.0,
    )

    // Exposed so the published format can be checked against the share reader in tests.
    internal fun infoJsonForTest(info: RecordingInfo, folder: String): String = infoJson(info, folder)
    internal fun playlistForTest(mediaName: String, info: RecordingInfo): String = playlistFor(mediaName, info)
}
