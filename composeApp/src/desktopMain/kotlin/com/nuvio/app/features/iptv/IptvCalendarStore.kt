package com.nuvio.app.features.iptv

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/**
 * A Live TV plan made from the Calendar.
 *
 * [REMIND] marks a programme to be flagged when it starts. [RECORD] additionally starts the
 * recorder at that moment, using the stored channel snapshot so the plan survives a guide
 * refresh or a restart.
 */
@Serializable
internal data class IptvCalendarPlan(
    val id: String,
    val kind: String,
    val channelKey: String,
    val channelName: String,
    val title: String,
    val startMs: Long,
    val stopMs: Long,
    val sourceUrl: String,
    val headers: Map<String, String> = emptyMap(),
    @SerialName("added_at") val addedAtMs: Long = 0L,
) {
    companion object {
        const val REMIND = "remind"
        const val RECORD = "record"
    }
}

/** A programme the viewer asked the Calendar to keep an eye on. */
@Serializable
internal data class IptvCalendarFollow(
    /** "channelKey|startMs" identifies the airing. */
    val id: String,
    val title: String,
    val channelKey: String,
    val channelName: String,
    val startMs: Long,
    val stopMs: Long,
) {
    companion object {
        fun idFor(channelKey: String, startMs: Long): String = "$channelKey|$startMs"
    }
}

/**
 * Calendar state for the desktop app: followed programmes and the record/remind plans.
 *
 * Stored beside the playlist sources so it travels with the same Live TV setup.
 */
internal object IptvCalendarStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** Plans older than this are dropped on load; nothing that far back can still fire. */
    private const val StalePlanWindowMs = 7L * 24L * 60L * 60L * 1_000L

    private fun path(): Path = IptvSourceStore.dataDir().resolve("calendar.json")

    @Serializable
    private data class Payload(
        val follows: List<IptvCalendarFollow> = emptyList(),
        val plans: List<IptvCalendarPlan> = emptyList(),
    )

    fun loadFollows(): List<IptvCalendarFollow> = read().follows

    fun saveFollows(follows: List<IptvCalendarFollow>) {
        write(read().copy(follows = follows.distinctBy { it.id }))
    }

    fun loadPlans(): List<IptvCalendarPlan> = read().plans.filter { plan ->
        plan.stopMs > System.currentTimeMillis() - StalePlanWindowMs
    }

    fun savePlans(plans: List<IptvCalendarPlan>) {
        write(read().copy(plans = plans.distinctBy { it.id }))
    }

    private fun read(): Payload = runCatching {
        val file = path()
        if (!Files.isRegularFile(file)) return Payload()
        json.decodeFromString<Payload>(Files.readString(file))
    }.getOrDefault(Payload())

    private fun write(payload: Payload) {
        runCatching {
            val file = path()
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "calendar-", ".json")
            try {
                setOwnerOnly(temporary)
                Files.writeString(temporary, json.encodeToString(payload))
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                setOwnerOnly(file)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    private fun setOwnerOnly(file: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                file,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }
}
