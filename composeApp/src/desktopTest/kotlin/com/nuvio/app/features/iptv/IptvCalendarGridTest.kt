package com.nuvio.app.features.iptv

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IptvCalendarGridTest {
    private fun item(day: LocalDate, title: String = "Show") = CalendarItem(
        key = "ep|$title|$day",
        kind = CalendarItemKind.EPISODE,
        contentId = "tt1",
        contentType = "series",
        title = title,
        day = day,
        dayStartMs = 0L,
        airMs = 0L,
        hasAired = false,
        isToday = false,
    )

    @Test
    fun `a month grid starts on Monday and holds whole weeks`() {
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), emptyList())

        assertEquals(0, grid.cells.size % 7)
        // 1 March 2026 is a Sunday, so the first cell is Monday 23 February.
        assertEquals(LocalDate.of(2026, 2, 23), grid.cells.first().date)
        assertEquals(java.time.DayOfWeek.MONDAY, grid.cells.first().date.dayOfWeek)
    }

    @Test
    fun `the grid covers the whole month`() {
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), emptyList())

        val inMonth = grid.cells.filter { it.inMonth }
        assertEquals(31, inMonth.size)
        assertEquals(LocalDate.of(2026, 3, 1), inMonth.first().date)
        assertEquals(LocalDate.of(2026, 3, 31), inMonth.last().date)
    }

    @Test
    fun `padding days are marked as outside the month`() {
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), emptyList())

        assertFalse(grid.cells.first().inMonth)
        assertFalse(grid.cells.last().inMonth)
    }

    @Test
    fun `a month starting on Monday needs no leading padding`() {
        // 1 June 2026 is a Monday.
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 6), emptyList())

        assertTrue(grid.cells.first().inMonth)
        assertEquals(LocalDate.of(2026, 6, 1), grid.cells.first().date)
    }

    @Test
    fun `items land in their own day cell`() {
        val day = LocalDate.of(2026, 3, 10)
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), listOf(item(day, "Only show")))

        val cell = grid.cells.first { it.date == day }
        assertEquals(listOf("Only show"), cell.items.map { it.title })
        assertTrue(grid.cells.filterNot { it.date == day }.all { it.isEmpty })
    }

    @Test
    fun `today is marked in the grid`() {
        val today = LocalDate.of(2026, 3, 10)
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), emptyList(), today)

        assertTrue(grid.cells.first { it.date == today }.isToday)
        assertEquals(1, grid.cells.count { it.isToday })
    }

    @Test
    fun `weeks splits the grid into rows of seven`() {
        val grid = buildCalendarMonthGrid(YearMonth.of(2026, 3), emptyList())

        val weeks = grid.weeks()
        assertTrue(weeks.isNotEmpty())
        assertTrue(weeks.all { it.size == 7 })
    }

    @Test
    fun `a week view runs Monday to Sunday`() {
        val wednesday = LocalDate.of(2026, 3, 11)
        val week = buildCalendarWeek(wednesday, emptyList())

        assertEquals(7, week.size)
        assertEquals(LocalDate.of(2026, 3, 9), week.first().date)
        assertEquals(LocalDate.of(2026, 3, 15), week.last().date)
        assertEquals(java.time.DayOfWeek.SUNDAY, week.last().date.dayOfWeek)
    }

    @Test
    fun `a week view on a Sunday still starts that Monday`() {
        val sunday = LocalDate.of(2026, 3, 15)
        val week = buildCalendarWeek(sunday, emptyList())

        assertEquals(LocalDate.of(2026, 3, 9), week.first().date)
    }

    @Test
    fun `a week view puts items on the right days`() {
        val wednesday = LocalDate.of(2026, 3, 11)
        val week = buildCalendarWeek(wednesday, listOf(item(wednesday, "Midweek")))

        assertEquals(listOf("Midweek"), week.first { it.date == wednesday }.items.map { it.title })
        assertEquals(6, week.count { it.items.isEmpty() })
    }

    @Test
    fun `a week view marks today`() {
        val today = LocalDate.of(2026, 3, 11)
        val week = buildCalendarWeek(today, emptyList(), today)

        assertTrue(week.first { it.date == today }.isToday)
        assertEquals(1, week.count { it.isToday })
    }

    @Test
    fun `the week range label reads as a span`() {
        assertEquals("9 Mar \u2013 15 Mar", weekRangeLabel(LocalDate.of(2026, 3, 11)))
    }
}
