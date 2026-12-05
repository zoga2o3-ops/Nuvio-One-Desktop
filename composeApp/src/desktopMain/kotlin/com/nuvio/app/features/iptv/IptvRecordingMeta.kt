package com.nuvio.app.features.iptv

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

/**
 * What the Recordings page shows for a file on this computer. Stored beside the recording as
 * `<file>.json`, so a row can show its channel, times and outcome without guessing from the name.
 * Recordings made before this existed have no sidecar and fall back to the file name.
 *
 * Desktop only. The sidecar is never published to the SMB share, never read by the TV or mobile apps,
 * and never synced. The share receives only the media and the `info.json` written by
 * [IptvRecordingPublisher], so nothing here changes what the other devices see.
 */
@Serializable
internal data class IptvRecordingMeta(
    val title: String = "",
    val channelName: String = "",
    val startedAtMs: Long = 0L,
    val endedAtMs: Long = 0L,
    val status: String = RECORDING,
) {
    companion object {
        const val RECORDING = "RECORDING"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
    }
}

internal object IptvRecordingMetaStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun sidecar(file: Path): Path = file.resolveSibling(file.fileName.toString() + ".json")

    fun read(file: Path): IptvRecordingMeta? = runCatching {
        val side = sidecar(file)
        if (!Files.isRegularFile(side)) null
        else json.decodeFromString<IptvRecordingMeta>(Files.readString(side))
    }.getOrNull()

    fun write(file: Path, meta: IptvRecordingMeta) {
        runCatching { Files.writeString(sidecar(file), json.encodeToString(meta)) }
    }

    /** Marks a recording as ended, keeping the title and channel written when it started. */
    fun finish(file: Path, status: String) {
        val current = read(file) ?: IptvRecordingMeta()
        write(file, current.copy(endedAtMs = System.currentTimeMillis(), status = status))
    }

    fun delete(file: Path) {
        runCatching { Files.deleteIfExists(sidecar(file)) }
    }
}
