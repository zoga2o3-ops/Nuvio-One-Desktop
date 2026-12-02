package com.nuvio.app.features.iptv

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IptvCalendarFollowsTest {
    private val zone: ZoneId = ZoneId.of("America/New_York")
    private val today = LocalDate.of(2026, 3, 5)

    private fun ms(day: Int, hour: Int) =
        LocalDate.of(2026, 3, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun follow(id: String = "tt0903747", type: String = "series", name: String = "Breaking Bad") =
        CalendarFollowedTitle(contentId = id, contentType = type, name = name)

    private fun item(
        day: LocalDate,
        airMs: Long,
        id: String = "tt0903747",
        type: String = "series",
        runtime: Int? = 60,
    ) = CalendarItem(
        key = "ep|$id|${day}",
        kind = CalendarItemKind.EPISODE,
        contentId = id,
        contentType = type,
        title = "Breaking Bad",
        day = day,
        dayStartMs = airMs,
        airMs = airMs,
        runtimeMin = runtime,
        hasAired = day.isBefore(today),
        isToday = day == today,
    )

    @Test
    fun `a title airing right now is reported as on now`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = listOf(item(today, ms(5, 20))),
            nowMs = ms(5, 20) + 10 * 60_000L,
        )

        assertEquals(CalendarFollowingState.ON_NOW, rows.single().state)
    }

    @Test
    fun `a title whose episode has not started reports the next one`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = listOf(item(today, ms(5, 22))),
            nowMs = ms(5, 12),
        )

        assertEquals(CalendarFollowingState.NEXT, rows.single().state)
    }

    @Test
    fun `a title whose episode is over reports the last one that aired`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = listOf(item(LocalDate.of(2026, 3, 1), ms(1, 20))),
            nowMs = ms(5, 12),
        )

        assertEquals(CalendarFollowingState.LAST_AIRED, rows.single().state)
    }

    @Test
    fun `a followed title with no dates still appears`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = emptyList(),
            nowMs = ms(5, 12),
        )

        assertEquals(CalendarFollowingState.NOTHING_YET, rows.single().state)
        assertNull(rows.single().item)
    }

    @Test
    fun `an episode still on now wins over a later one`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = listOf(item(today, ms(5, 20)), item(today, ms(5, 23))),
            nowMs = ms(5, 20) + 5 * 60_000L,
        )

        assertEquals(CalendarFollowingState.ON_NOW, rows.single().state)
        assertEquals(ms(5, 20), rows.single().item?.airMs)
    }

    @Test
    fun `another show's episodes are not used`() {
        val rows = buildFollowingRows(
            follows = listOf(follow(id = "tt111")),
            items = listOf(item(today, ms(5, 20), id = "tt222")),
            nowMs = ms(5, 12),
        )

        assertEquals(CalendarFollowingState.NOTHING_YET, rows.single().state)
    }

    @Test
    fun `a film and a series with the same id do not share a follow`() {
        val rows = buildFollowingRows(
            follows = listOf(follow(id = "tt1", type = "movie")),
            items = listOf(item(today, ms(5, 20), id = "tt1", type = "series")),
            nowMs = ms(5, 12),
        )

        assertEquals(CalendarFollowingState.NOTHING_YET, rows.single().state)
    }

    @Test
    fun `duplicate follows are collapsed`() {
        val rows = buildFollowingRows(
            follows = listOf(follow(), follow()),
            items = emptyList(),
            nowMs = ms(5, 12),
        )

        assertEquals(1, rows.size)
    }

    @Test
    fun `a missing runtime falls back to a default length`() {
        val rows = buildFollowingRows(
            follows = listOf(follow()),
            items = listOf(item(today, ms(5, 20), runtime = null)),
            nowMs = ms(5, 20) + (DefaultRuntimeMinutes - 1) * 60_000L,
        )

        assertEquals(CalendarFollowingState.ON_NOW, rows.single().state)
    }

    @Test
    fun `state labels read correctly`() {
        // calendarDayLabel() is relative to the real date, so build the items from it too.
        val realToday = LocalDate.now()
        fun at(day: LocalDate, hour: Int): Long =
            day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        fun label(nowMs: Long, airMs: Long, day: LocalDate): String = followingStateLabel(
            buildFollowingRows(listOf(follow()), listOf(item(day, airMs)), nowMs).single(),
        )

        assertEquals(
            "On now",
            label(at(realToday, 20) + 60_000L, at(realToday, 20), realToday),
        )
        assertEquals(
            "Next: Today",
            label(at(realToday, 12), at(realToday, 22), realToday),
        )
        val yesterday = realToday.minusDays(1)
        assertEquals(
            "Last aired Yesterday",
            label(at(realToday, 12), at(yesterday, 22), yesterday),
        )
    }
}
