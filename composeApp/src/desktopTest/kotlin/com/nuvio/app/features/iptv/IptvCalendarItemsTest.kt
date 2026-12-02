package com.nuvio.app.features.iptv

import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.library.LibraryItem
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IptvCalendarItemsTest {
    private val zone: ZoneId = ZoneId.of("America/New_York")
    private val today = LocalDate.of(2026, 3, 5)

    private fun show(
        id: String = "tt0903747",
        type: String = "series",
        name: String = "Breaking Bad",
    ) = CalendarSourceShow(contentId = id, contentType = type, name = name)

    private fun episode(
        released: String?,
        season: Int? = 1,
        number: Int? = 1,
        title: String = "Pilot",
    ) = MetaVideo(id = "tt0903747:1:1", title = title, released = released, season = season, episode = number)

    @Test
    fun `episodes become rows filed under their release date`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(
                episode("2026-03-05", 1, 1, "Pilot"),
                episode("2026-03-12", 1, 2, "Cat's in the Bag"),
            ),
            now = today,
            zone = zone,
        )

        assertEquals(listOf(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 12)), items.map { it.day })
        assertEquals("S1E1 \u00B7 Pilot", items.first().subtitle)
        assertTrue(items.first().isToday)
        assertFalse(items.first().hasAired.and(items.first().day.isAfter(today)))
    }

    @Test
    fun `episodes with no release date are skipped`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(episode(null), episode("")),
            now = today,
            zone = zone,
        )

        assertTrue(items.isEmpty())
    }

    @Test
    fun `a release date never slips a day across time zones`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(episode("2026-03-05")),
            now = today,
            zone = ZoneId.of("Pacific/Kiritimati"),
        )

        assertEquals(LocalDate.of(2026, 3, 5), items.single().day)
    }

    @Test
    fun `a past release is marked as aired`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(episode("2026-02-20")),
            now = today,
            zone = zone,
        )

        assertTrue(items.single().hasAired)
        assertFalse(items.single().isToday)
    }

    @Test
    fun `a movie becomes one row on its full release date`() {
        val item = calendarItemForMovie(
            movie = show(id = "tt0133093", type = "movie", name = "The Matrix"),
            releaseDate = "2026-03-05",
            now = today,
            zone = zone,
        )

        assertEquals(CalendarItemKind.MOVIE, item?.kind)
        assertEquals("mv|tt0133093", item?.key)
        assertEquals(today, item?.day)
    }

    @Test
    fun `a movie with only a year is not placed on the calendar`() {
        assertNull(calendarItemForMovie(show(type = "movie"), releaseDate = "2026", now = today, zone = zone))
        assertNull(calendarItemForMovie(show(type = "movie"), releaseDate = null, now = today, zone = zone))
    }

    @Test
    fun `a malformed date is ignored rather than guessed`() {
        assertNull(parseCalendarDate("not-a-date"))
        assertNull(parseCalendarDate("2026-13-40"))
        assertNull(parseCalendarDate("2026-03"))
        assertNull(parseCalendarDate(null))
        assertEquals(LocalDate.of(2026, 3, 5), parseCalendarDate("2026-03-05"))
    }

    @Test
    fun `a date with a trailing time keeps its day`() {
        assertEquals(LocalDate.of(2026, 3, 5), parseCalendarDate("2026-03-05T20:00:00Z"))
    }

    @Test
    fun `grouping separates the days ahead from the days just gone`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(
                episode("2026-02-20", 1, 1),
                episode("2026-03-05", 1, 2),
                episode("2026-03-09", 1, 3),
            ),
            now = today,
            zone = zone,
        )

        val (upcoming, recent) = groupCalendarItems(items, today)

        assertEquals(listOf(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 9)), upcoming.map { it.date })
        assertEquals(listOf(LocalDate.of(2026, 2, 20)), recent.map { it.date })
    }

    @Test
    fun `recent days are listed newest first`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(episode("2026-02-20", 1, 1), episode("2026-02-26", 1, 2)),
            now = today,
            zone = zone,
        )

        val (_, recent) = groupCalendarItems(items, today)

        assertEquals(listOf(LocalDate.of(2026, 2, 26), LocalDate.of(2026, 2, 20)), recent.map { it.date })
    }

    @Test
    fun `anything older than the recent window is dropped`() {
        val items = calendarItemsForShow(
            show = show(),
            episodes = listOf(episode("2025-01-01", 1, 1)),
            now = today,
            zone = zone,
        )

        val (upcoming, recent) = groupCalendarItems(items, today)

        assertTrue(upcoming.isEmpty())
        assertTrue(recent.isEmpty())
    }

    @Test
    fun `the same day is grouped into one section ordered by air time`() {
        val items = calendarItemsForShow(
            show = show(id = "a", name = "Alpha"),
            episodes = listOf(episode("2026-03-05", 1, 1, "One")),
            now = today,
            zone = zone,
        ) + calendarItemsForShow(
            show = show(id = "b", name = "Bravo"),
            episodes = listOf(episode("2026-03-05", 1, 1, "Two")),
            now = today,
            zone = zone,
        )

        val (upcoming, _) = groupCalendarItems(items, today)

        assertEquals(1, upcoming.size)
        assertEquals(listOf("Alpha", "Bravo"), upcoming.single().items.map { it.title })
    }

    @Test
    fun `filtering matches the show, the episode title and the code`() {
        val items = calendarItemsForShow(
            show = show(name = "Breaking Bad"),
            episodes = listOf(episode("2026-03-05", 1, 1, "Pilot")),
            now = today,
            zone = zone,
        )

        assertEquals(1, filterCalendarItems(items, "breaking").size)
        assertEquals(1, filterCalendarItems(items, "pilot").size)
        assertEquals(1, filterCalendarItems(items, "s1e1").size)
        assertTrue(filterCalendarItems(items, "nothing here").isEmpty())
        assertEquals(items, filterCalendarItems(items, "   "))
    }

    @Test
    fun `filtering can be limited to one kind`() {
        val episodes = calendarItemsForShow(show(), listOf(episode("2026-03-05")), today, zone)
        val movie = listOfNotNull(
            calendarItemForMovie(show(id = "m", type = "movie", name = "Film"), "2026-03-06", today, zone),
        )

        assertEquals(
            listOf(CalendarItemKind.MOVIE),
            filterCalendarItems(episodes + movie, "", setOf(CalendarItemKind.MOVIE)).map { it.kind },
        )
    }

    @Test
    fun `library items become calendar sources keyed by IMDb id`() {
        val sources = calendarSourcesFromLibrary(
            listOf(
                LibraryItem(id = "local-1", type = "series", name = "Show", imdbId = "tt123", savedAtEpochMs = 0L),
                LibraryItem(id = "tmdb:9", type = "movie", name = "Film", savedAtEpochMs = 0L),
            ),
        )

        assertEquals(listOf("tt123", "tmdb:9"), sources.map { it.contentId })
    }
}
