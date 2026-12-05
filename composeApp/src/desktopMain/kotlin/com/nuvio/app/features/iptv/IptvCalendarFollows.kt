package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/** A show or film whose bell is rung: it appears on the Calendar's Following tab. */
@Serializable
internal data class CalendarFollowedTitle(
    val contentId: String,
    val contentType: String,
    val name: String,
    val poster: String? = null,
    val background: String? = null,
    val addonBaseUrl: String? = null,
    val followedAtMs: Long = 0L,
) {
    /** Series and films are followed under the same id space, but never collide. */
    val key: String get() = "${contentType.trim().lowercase()}:$contentId"
}

/**
 * The titles the viewer follows.
 *
 * Kept beside the other Live TV data so it travels with the same setup. A follow is deliberately
 * light: the Calendar re-reads the show's release dates each time it loads, so only the identity
 * and the art are stored.
 */
internal object IptvCalendarFollows {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    var follows by mutableStateOf(load())
        private set

    private fun path(): Path = IptvSourceStore.dataDir().resolve("calendar-follows.json")

    fun reload() {
        follows = load()
    }

    fun isFollowed(contentId: String, contentType: String): Boolean =
        follows.any { it.contentId == contentId && it.contentType.equals(contentType, ignoreCase = true) }

    /** Adds the title, or removes it when it is already followed. Returns the new state. */
    fun toggle(title: CalendarFollowedTitle): Boolean {
        val existing = follows.firstOrNull {
            it.contentId == title.contentId && it.contentType.equals(title.contentType, ignoreCase = true)
        }
        follows = if (existing != null) {
            follows - existing
        } else {
            follows + title.copy(followedAtMs = if (title.followedAtMs > 0L) title.followedAtMs else System.currentTimeMillis())
        }
        save()
        return existing == null
    }

    fun remove(contentId: String, contentType: String) {
        follows = follows.filterNot {
            it.contentId == contentId && it.contentType.equals(contentType, ignoreCase = true)
        }
        save()
    }

    private fun load(): List<CalendarFollowedTitle> = runCatching {
        val file = path()
        if (!Files.isRegularFile(file)) return emptyList()
        json.decodeFromString<List<CalendarFollowedTitle>>(Files.readString(file))
    }.getOrDefault(emptyList())

    private fun save() {
        runCatching {
            val file = path()
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "follows-", ".json")
            try {
                setOwnerOnly(temporary)
                Files.writeString(temporary, json.encodeToString(follows))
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

/** A followed title with the episode that matters for it now. */
internal data class CalendarFollowingRow(
    val follow: CalendarFollowedTitle,
    /** The episode that is on now, else the next one, else the last one that aired. */
    val item: CalendarItem?,
    val state: CalendarFollowingState,
)

internal enum class CalendarFollowingState {
    ON_NOW,
    NEXT,
    LAST_AIRED,
    NOTHING_YET,
}

/**
 * Picks the row to show for each followed title.
 *
 * The order mirrors the TV app: something airing right now wins, then the next episode, then the
 * most recent one; a show with no dates at all still appears, so a follow never silently vanishes.
 */
internal fun buildFollowingRows(
    follows: List<CalendarFollowedTitle>,
    items: List<CalendarItem>,
    nowMs: Long,
): List<CalendarFollowingRow> = follows.distinctBy { it.key }.map { follow ->
    val mine = items.filter {
        it.contentId == follow.contentId && it.contentType.equals(follow.contentType, ignoreCase = true)
    }
    val onNow = mine.firstOrNull { item ->
        val start = item.airMs
        val end = start + (item.runtimeMin ?: DefaultRuntimeMinutes) * 60_000L
        nowMs >= start && nowMs < end
    }
    val next = mine.filter { it.airMs > nowMs }.minByOrNull { it.airMs }
    val lastAired = mine.filter { it.airMs <= nowMs }.maxByOrNull { it.airMs }
    when {
        onNow != null -> CalendarFollowingRow(follow, onNow, CalendarFollowingState.ON_NOW)
        next != null -> CalendarFollowingRow(follow, next, CalendarFollowingState.NEXT)
        lastAired != null -> CalendarFollowingRow(follow, lastAired, CalendarFollowingState.LAST_AIRED)
        else -> CalendarFollowingRow(follow, null, CalendarFollowingState.NOTHING_YET)
    }
}

/** How long an episode is assumed to run when the metadata does not say. */
internal const val DefaultRuntimeMinutes = 45

/** The line under a followed title's name. */
internal fun followingStateLabel(row: CalendarFollowingRow): String = when (row.state) {
    CalendarFollowingState.ON_NOW -> "On now"
    CalendarFollowingState.NEXT -> row.item?.let { "Next: ${calendarDayLabel(it.day)}" } ?: "Next episode announced"
    CalendarFollowingState.LAST_AIRED -> row.item?.let { "Last aired ${calendarDayLabel(it.day)}" } ?: "Last aired"
    CalendarFollowingState.NOTHING_YET -> "Nothing announced yet"
}
