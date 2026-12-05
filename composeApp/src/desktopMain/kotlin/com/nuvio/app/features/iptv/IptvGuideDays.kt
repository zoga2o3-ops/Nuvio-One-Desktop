package com.nuvio.app.features.iptv

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Hours of past guide the app loads and the day picker offers. At least the Past hours setting, and
 * with catch-up on at least 3 days, so replays of earlier shows are there to pick. Capped at 7 days.
 */
internal fun loadedPastHours(settings: IptvSettings): Int {
    val fromSetting = settings.epgPastHours.coerceIn(1, 168)
    val catchupNeeds = when {
        !settings.catchupEnabled -> 0
        settings.catchupHistoryHours > 0 -> settings.catchupHistoryHours
        else -> 72
    }
    return maxOf(fromSetting, catchupNeeds).coerceAtMost(168)
}

/** The day picker's days: the local midnight of each day the guide has loaded, newest first. */
internal fun guideDayStarts(nowMs: Long, pastHours: Int, futureDays: Int): List<Long> {
    val zone = ZoneId.systemDefault()
    val earliest = Instant.ofEpochMilli(nowMs - pastHours.coerceIn(1, 168) * 3_600_000L).atZone(zone).toLocalDate()
    val latest = Instant.ofEpochMilli(nowMs + futureDays.coerceAtLeast(0) * 86_400_000L).atZone(zone).toLocalDate()
    return generateSequence(earliest) { it.plusDays(1) }
        .takeWhile { !it.isAfter(latest) }
        .map { dayStartOf(it.atStartOfDay(zone).toInstant().toEpochMilli()) }
        .toList()
        .reversed()
}

/** Local midnight of the day [ms] falls on. */
internal fun dayStartOf(ms: Long): Long {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
}

/** "Today", "Yesterday", "Tomorrow", or the weekday and date, for a day start from [guideDayStarts]. */
internal fun guideDayLabel(dayStartMs: Long, nowMs: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        today.plusDays(1) -> "Tomorrow"
        else -> day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
}

/** Whether [dayStartMs] is the day [nowMs] is on. */
internal fun isSameGuideDay(dayStartMs: Long, nowMs: Long): Boolean = dayStartOf(nowMs) == dayStartMs
