package com.nuvio.app.features.iptv

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Where a programme appears on the Calendar.
 *
 * [startMs]/[stopMs] are the airing's own times. [day] is the local day the Calendar files it
 * under, which is not always the start day for programmes that begin before midnight and run on.
 */
internal data class IptvCalendarEntry(
    val channelKey: String,
    val channelName: String,
    val channelLogo: String?,
    val group: String,
    val title: String,
    val description: String?,
    val startMs: Long,
    val stopMs: Long,
    val day: LocalDate,
    /** The programme is on now. */
    val isLive: Boolean,
    /** Peak of the programme's airing after midnight: shown as a "+1" badge. */
    val runsIntoNextDay: Boolean,
) {
    val id: String get() = IptvCalendarFollow.idFor(channelKey, startMs)
    val durationMs: Long get() = (stopMs - startMs).coerceAtLeast(0L)
}

/** One local day's programmes. */
internal data class IptvCalendarDay(
    val date: LocalDate,
    val entries: List<IptvCalendarEntry>,
) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

/**
 * Flattens the guide into per-day calendar entries.
 *
 * Only the channels in [visibleChannelKeys] are used, so the Calendar follows whatever the
 * guide is currently showing (hidden adult groups, a filtered source) instead of listing
 * channels the viewer cannot see.
 *
 * Programmes are filed under the day they start on. A programme that runs past midnight stays
 * on its start day and is marked [IptvCalendarEntry.runsIntoNextDay], matching how a TV guide
 * lists a late film under the evening it began.
 */
internal fun buildIptvCalendarDays(
    guide: IptvGuide,
    zone: ZoneId = ZoneId.systemDefault(),
    nowMs: Long = System.currentTimeMillis(),
    visibleChannelKeys: Set<String>? = null,
): List<IptvCalendarDay> {
    if (guide.channels.isEmpty() || guide.programs.isEmpty()) return emptyList()
    val channels = guide.channels.filter { channel ->
        visibleChannelKeys == null || channel.key in visibleChannelKeys
    }
    val entries = mutableListOf<IptvCalendarEntry>()
    channels.forEach { channel ->
        val programs = guide.programs[channel.key] ?: return@forEach
        programs.forEach { program ->
            if (program.stopMs <= program.startMs) return@forEach
            val startDay = localDay(program.startMs, zone)
            val stopDay = localDay(program.stopMs - 1L, zone)
            entries += IptvCalendarEntry(
                channelKey = channel.key,
                channelName = channel.name,
                channelLogo = channel.logo,
                group = channel.group,
                title = program.title,
                description = program.description,
                startMs = program.startMs,
                stopMs = program.stopMs,
                day = startDay,
                isLive = program.isLive(nowMs),
                runsIntoNextDay = stopDay != startDay,
            )
        }
    }
    if (entries.isEmpty()) return emptyList()
    return entries
        .groupBy { it.day }
        .toSortedMap()
        .map { (date, dayEntries) ->
            IptvCalendarDay(
                date = date,
                entries = dayEntries.sortedWith(
                    compareBy<IptvCalendarEntry> { it.startMs }.thenBy { it.channelName.lowercase() },
                ),
            )
        }
}

/** The local date a moment falls on. */
internal fun localDay(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

/** "20:00" for an airing's start time. */
internal fun entryTimeLabel(entry: IptvCalendarEntry): String =
    Instant.ofEpochMilli(entry.startMs)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.getDefault()))

/**
 * Only the programmes that are worth listing: a guide lists everything, but a Calendar is for
 * what is still to come plus whatever is on right now.
 */
internal fun List<IptvCalendarDay>.fromNow(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<IptvCalendarDay> {
    val today = localDay(nowMs, zone)
    return mapNotNull { day ->
        val kept = day.entries.filter { entry -> entry.stopMs > nowMs }
        if (kept.isEmpty()) null else day.copy(entries = kept)
    }.filter { day -> day.date >= today }
}

/** The channels whose names, programme titles or groups match [query]. */
internal fun filterIptvCalendarEntries(
    entries: List<IptvCalendarEntry>,
    query: String,
): List<IptvCalendarEntry> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return entries
    return entries.filter { entry ->
        entry.title.lowercase().contains(needle) ||
            entry.channelName.lowercase().contains(needle) ||
            entry.group.lowercase().contains(needle)
    }
}

/**
 * Which plans are due to start between [lastCheckMs] and [nowMs].
 *
 * The window matters: a desktop app is not always running, so a plan is caught up on the first
 * tick after launch instead of being skipped because its exact start time passed.
 */
internal fun duePlans(
    plans: List<IptvCalendarPlan>,
    lastCheckMs: Long,
    nowMs: Long,
): List<IptvCalendarPlan> = plans.filter { plan ->
    plan.startMs in (lastCheckMs + 1L)..nowMs
}
