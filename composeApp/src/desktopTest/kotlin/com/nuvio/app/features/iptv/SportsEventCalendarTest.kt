package com.nuvio.app.features.iptv

import com.nuvio.app.features.sports.SportsEvent
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SportsEventCalendarTest {
    private val zone: ZoneId = ZoneId.of("America/New_York")
    private val today = LocalDate.of(2026, 3, 5)
    private val startMs = LocalDate.of(2026, 3, 5).atTime(19, 30).atZone(zone).toInstant().toEpochMilli()

    private fun event(
        id: String = "401",
        home: String? = "Lakers",
        away: String? = "Celtics",
    ) = SportsEvent(
        id = id,
        leagueName = "NBA",
        title = "Lakers v Celtics",
        homeTeam = home,
        awayTeam = away,
        // SportsEvent parses `timestamp` as an ISO instant, not epoch seconds.
        timestamp = java.time.Instant.ofEpochMilli(startMs).toString(),
    )

    /** A fixture with no date, time or timestamp at all: nothing to place on a day. */
    private fun timelessEvent() = SportsEvent(id = "402", title = "TBD")

    @Test
    fun `a game with a start time becomes a calendar row`() {
        val item = sportsEventToCalendarItem(event(), today, zone)!!

        assertEquals(CalendarItemKind.GAME, item.kind)
        assertEquals("game|401", item.key)
        assertEquals(localDay(startMs, zone), item.day)
        assertEquals(startMs, item.airMs)
    }

    @Test
    fun `a game with no start time is skipped`() {
        assertNull(sportsEventToCalendarItem(timelessEvent(), today, zone))
    }

    @Test
    fun `the row names the teams and the league`() {
        assertEquals("NBA \u00B7 Celtics v Lakers", sportsEventToCalendarItem(event(), today, zone)?.subtitle)
    }

    @Test
    fun `a one-sided fixture still renders`() {
        assertEquals("NBA", sportsEventToCalendarItem(event(away = null), today, zone)?.subtitle)
    }

    @Test
    fun `two games keep separate keys`() {
        val first = sportsEventToCalendarItem(event(id = "1"), today, zone)!!
        val second = sportsEventToCalendarItem(event(id = "2"), today, zone)!!

        assertEquals(false, first.key == second.key)
    }
}
