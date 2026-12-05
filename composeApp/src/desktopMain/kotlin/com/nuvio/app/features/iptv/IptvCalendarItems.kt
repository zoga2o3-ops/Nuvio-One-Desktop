package com.nuvio.app.features.iptv

import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.library.LibraryItem
import java.time.LocalDate
import java.time.ZoneId

/** What a calendar row is about. */
internal enum class CalendarItemKind {
    EPISODE,
    MOVIE,
    AIRING,
    /** A game for a team you follow in Sports. */
    GAME,
}

/** A show or movie worth checking for release dates, collected from the Library. */
internal data class CalendarSourceShow(
    val contentId: String,
    val contentType: String,
    val name: String,
    val poster: String? = null,
    val background: String? = null,
    val addonBaseUrl: String? = null,
    val releaseInfo: String? = null,
)

/** One row on the Calendar: an episode, a film, or a programme from the Live TV guide. */
internal data class CalendarItem(
    val key: String,
    val kind: CalendarItemKind,
    val contentId: String,
    val contentType: String,
    val title: String,
    val subtitle: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val addonBaseUrl: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    /** The episode's own still, which the TV app prefers over the show's backdrop. */
    val episodeImage: String? = null,
    val day: LocalDate,
    /** Local midnight of [day], so rows sort by date. */
    val dayStartMs: Long,
    /** Precise air time when known (a Live TV airing); otherwise the day's start. */
    val airMs: Long,
    val runtimeMin: Int? = null,
    /** The network or streaming service, as the TV app shows it. */
    val network: String? = null,
    /** On a streaming service, so there is no air time to show. */
    val streaming: Boolean = false,
    /** What it is about: the episode summary or the film's overview. */
    val description: String? = null,
    /** The release date has passed. */
    val hasAired: Boolean,
    /** Airing today. */
    val isToday: Boolean,
) {
    val isLiveTv: Boolean get() = kind == CalendarItemKind.AIRING
}

/** One day of Calendar rows, ordered by air time. */
internal data class CalendarDayGroup(
    val date: LocalDate,
    val items: List<CalendarItem>,
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

/**
 * Turns a show's episodes into Calendar rows.
 *
 * Episodes without a released date are skipped: without a date there is nothing to show. The day
 * comes from the release date itself (an ISO local date from the metadata provider), not from a
 * time zone conversion, so a date never slips a day.
 */
internal fun calendarItemsForShow(
    show: CalendarSourceShow,
    episodes: List<MetaVideo>,
    now: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): List<CalendarItem> = episodes.mapNotNull { episode ->
    val released = parseCalendarDate(episode.released) ?: return@mapNotNull null
    val season = episode.season
    val number = episode.episode
    CalendarItem(
        key = "ep|${show.contentId}|${season ?: 0}|${number ?: episode.id}",
        kind = CalendarItemKind.EPISODE,
        contentId = show.contentId,
        contentType = show.contentType,
        title = show.name,
        subtitle = buildList {
            if (season != null && number != null) add("S${season}E$number")
            episode.title.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(" \u00B7 ").takeIf { it.isNotBlank() },
        poster = episode.thumbnail ?: show.poster,
        background = show.background,
        addonBaseUrl = show.addonBaseUrl,
        season = season,
        episode = number,
        episodeTitle = episode.title,
        day = released,
        dayStartMs = startOfDayMs(released, zone),
        airMs = startOfDayMs(released, zone),
        runtimeMin = episode.runtime,
        hasAired = released.isBefore(now),
        isToday = released == now,
    )
}

/**
 * Turns a film into a single Calendar row on its release date.
 *
 * Only films with a full release date qualify: a Library entry usually carries just the year, and
 * a year is not enough to file something under a day.
 */
internal fun calendarItemForMovie(
    movie: CalendarSourceShow,
    releaseDate: String?,
    now: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): CalendarItem? {
    val day = parseCalendarDate(releaseDate) ?: return null
    return CalendarItem(
        key = "mv|${movie.contentId}",
        kind = CalendarItemKind.MOVIE,
        contentId = movie.contentId,
        contentType = movie.contentType,
        title = movie.name,
        subtitle = releaseDate,
        poster = movie.poster,
        background = movie.background,
        addonBaseUrl = movie.addonBaseUrl,
        day = day,
        dayStartMs = startOfDayMs(day, zone),
        airMs = startOfDayMs(day, zone),
        hasAired = day.isBefore(now),
        isToday = day == now,
    )
}

/**
 * Turns TVmaze episodes into Calendar rows.
 *
 * An episode with no air date cannot be placed on a day, so it is skipped. The day comes from the
 * air date itself rather than a time-zone conversion, so it never slips a day.
 */
internal fun tvmazeEpisodesToCalendarItems(
    source: CalendarSourceShow,
    episodes: List<TvmazeEpisode>,
    today: LocalDate,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    network: String? = null,
): List<CalendarItem> = episodes.mapNotNull { episode ->
    val airDate = episode.airDate ?: return@mapNotNull null
    CalendarItem(
        key = "ep|${source.contentId}|${episode.season}|${episode.number}",
        kind = CalendarItemKind.EPISODE,
        contentId = source.contentId,
        contentType = source.contentType,
        title = source.name,
        subtitle = buildList {
            calendarEpisodeCode(episode.season, episode.number)?.let(::add)
            episode.name?.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(" \u00B7 "),
        poster = source.poster,
        background = source.background,
        addonBaseUrl = source.addonBaseUrl,
        season = episode.season,
        episode = episode.number,
        episodeTitle = episode.name,
        episodeImage = episode.imageUrl ?: source.background,
        day = airDate,
        dayStartMs = startOfDayMs(airDate, zone),
        airMs = startOfDayMs(airDate, zone),
        runtimeMin = episode.runtime,
        network = network,
        streaming = false,
        description = episode.summary,
        hasAired = airDate.isBefore(today),
        isToday = airDate == today,
    )
}

/**
 * Turns a Sports fixture into a Calendar row.
 *
 * Only games with a known start time can be filed on a day. The row points at the event so the
 * Calendar can open the same game page Sports shows.
 */
internal fun sportsEventToCalendarItem(
    event: com.nuvio.app.features.sports.SportsEvent,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): CalendarItem? {
    val startMs = event.startEpochMs ?: return null
    val day = localDay(startMs, zone)
    val matchUp = listOfNotNull(event.awayTeam, event.homeTeam)
        .takeIf { it.size == 2 }
        ?.joinToString(" v ")
    return CalendarItem(
        key = "game|${event.id}",
        kind = CalendarItemKind.GAME,
        contentId = event.id,
        contentType = "sports",
        title = event.title,
        subtitle = listOfNotNull(event.leagueName, matchUp).joinToString(" \u00B7 ").takeIf { it.isNotBlank() },
        poster = event.thumbUrl,
        background = event.thumbUrl,
        day = day,
        dayStartMs = startOfDayMs(day, zone),
        airMs = startMs,
        hasAired = startMs < System.currentTimeMillis(),
        isToday = day == today,
    )
}

/** Collects the shows and films to look up, from the Library. */
internal fun calendarSourcesFromLibrary(items: List<LibraryItem>): List<CalendarSourceShow> =
    items.map { item ->
        CalendarSourceShow(
            contentId = item.imdbId ?: item.id,
            contentType = item.type,
            name = item.name,
            poster = item.poster,
            background = item.banner,
            addonBaseUrl = item.addonBaseUrl,
            releaseInfo = item.releaseInfo,
        )
    }

/** Splits rows into the days ahead and the days just gone, both newest-and-nearest first. */
internal fun groupCalendarItems(
    items: List<CalendarItem>,
    today: LocalDate,
    recentDays: Long = 14L,
): Pair<List<CalendarDayGroup>, List<CalendarDayGroup>> {
    val earliest = today.minusDays(recentDays)
    val withinRange = items.filter { item -> !item.day.isBefore(earliest) }
    val (past, ahead) = withinRange.partition { it.day.isBefore(today) }
    return groupUpcoming(ahead) to groupUpcoming(past, descending = true)
}

private fun groupUpcoming(
    items: List<CalendarItem>,
    descending: Boolean = false,
): List<CalendarDayGroup> = items
    .groupBy { it.day }
    .toSortedMap(if (descending) compareByDescending { it } else compareBy { it })
    .map { (date, dayItems) ->
        CalendarDayGroup(
            date = date,
            items = dayItems.sortedWith(compareBy<CalendarItem> { it.airMs }.thenBy { it.title.lowercase() }),
        )
    }

/** Filters rows by kind and by a free-text query over the show, episode and subtitle. */
internal fun filterCalendarItems(
    items: List<CalendarItem>,
    query: String,
    kinds: Set<CalendarItemKind> = emptySet(),
): List<CalendarItem> {
    val needle = query.trim().lowercase()
    return items.filter { item ->
        (kinds.isEmpty() || item.kind in kinds) &&
            (
                needle.isEmpty() ||
                    item.title.lowercase().contains(needle) ||
                    item.episodeTitle.orEmpty().lowercase().contains(needle) ||
                    item.subtitle.orEmpty().lowercase().contains(needle)
                )
    }
}

/**
 * Reads a release date from the metadata providers.
 *
 * They send a plain `yyyy-MM-dd`, but some add-ons append a time; anything that is not a valid
 * local date is treated as unknown rather than guessed.
 */
internal fun parseCalendarDate(raw: String?): LocalDate? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.length < 10) return null
    return runCatching { LocalDate.parse(trimmed.take(10)) }.getOrNull()
}

internal fun startOfDayMs(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
    date.atStartOfDay(zone).toInstant().toEpochMilli()

/** One cell of the month grid: a date and whatever falls on it. */
internal data class CalendarMonthCell(
    val date: LocalDate,
    val items: List<CalendarItem>,
    /** Belongs to the month being shown (the grid also pads with the days either side). */
    val inMonth: Boolean,
    val isToday: Boolean,
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

/** A month laid out as weeks of seven cells, Monday first. */
internal data class CalendarMonthGrid(
    val month: java.time.YearMonth,
    val cells: List<CalendarMonthCell>,
) {
    /** The grid split into rows of seven. */
    fun weeks(): List<List<CalendarMonthCell>> = cells.chunked(7)
}

/**
 * Lays a month out as a Monday-first grid.
 *
 * The grid is padded with the tail of the previous month and the start of the next so every row
 * holds seven days; those padding cells are marked [CalendarMonthCell.inMonth] false so the UI can
 * dim them.
 */
internal fun buildCalendarMonthGrid(
    month: java.time.YearMonth,
    items: List<CalendarItem>,
    today: LocalDate = LocalDate.now(),
): CalendarMonthGrid {
    val first = month.atDay(1)
    // Monday = 1 in DayOfWeek; shift so Monday is 0.
    val leading = (first.dayOfWeek.value + 6) % 7
    val start = first.minusDays(leading.toLong())
    val last = month.atEndOfMonth()
    val trailing = 6 - ((last.dayOfWeek.value + 6) % 7)
    val end = last.plusDays(trailing.toLong())

    val byDay = items.groupBy { it.day }
    val cells = buildList {
        var day = start
        while (!day.isAfter(end)) {
            add(
                CalendarMonthCell(
                    date = day,
                    items = byDay[day].orEmpty(),
                    inMonth = day.month == month.month && day.year == month.year,
                    isToday = day == today,
                ),
            )
            day = day.plusDays(1)
        }
    }
    return CalendarMonthGrid(month = month, cells = cells)
}

/** A day column in the week view. */
internal data class CalendarWeekDay(
    val date: LocalDate,
    val items: List<CalendarItem>,
    val isToday: Boolean,
)

/**
 * The seven days of the week containing [day], Monday first.
 *
 * Unlike the month grid there is no padding: every column is a real day.
 */
internal fun buildCalendarWeek(
    day: LocalDate,
    items: List<CalendarItem>,
    today: LocalDate = LocalDate.now(),
): List<CalendarWeekDay> {
    val monday = day.minusDays(((day.dayOfWeek.value + 6) % 7).toLong())
    val byDay = items.groupBy { it.day }
    return (0L until 7L).map { offset ->
        val date = monday.plusDays(offset)
        CalendarWeekDay(date = date, items = byDay[date].orEmpty(), isToday = date == today)
    }
}
