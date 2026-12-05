package com.nuvio.app.features.iptv

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IptvCalendarTest {
    private val zone: ZoneId = ZoneId.of("America/New_York")

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun channel(key: String, name: String = key, group: String = "US") = LiveChannel(
        key = key,
        sourceId = "s",
        sourceName = "Source",
        name = name,
        tvgId = null,
        tvgName = null,
        logo = null,
        group = group,
        number = 1,
        url = "http://localhost/$key",
        headers = emptyMap(),
        catchup = null,
        drm = null,
    )

    private fun guide(vararg pairs: Pair<LiveChannel, List<EpgProgram>>) = IptvGuide(
        channels = pairs.map { it.first },
        programs = pairs.associate { it.first.key to it.second },
    )

    @Test
    fun `entries are filed under the local day they start`() {
        val guide = guide(
            channel("a") to listOf(
                EpgProgram(startMs = at(5, 20), stopMs = at(5, 21), title = "Evening show"),
                EpgProgram(startMs = at(6, 9), stopMs = at(6, 10), title = "Morning show"),
            ),
        )

        val days = buildIptvCalendarDays(guide, zone, nowMs = at(5, 12))

        assertEquals(
            listOf(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 6)),
            days.map { it.date },
        )
        assertEquals(listOf("Evening show"), days[0].entries.map { it.title })
        assertEquals(listOf("Morning show"), days[1].entries.map { it.title })
    }

    @Test
    fun `a programme running past midnight stays on its start day and is flagged`() {
        val guide = guide(
            channel("a") to listOf(
                EpgProgram(startMs = at(5, 23), stopMs = at(6, 1), title = "Late film"),
            ),
        )

        val entry = buildIptvCalendarDays(guide, zone, nowMs = at(5, 12)).single().entries.single()

        assertEquals(LocalDate.of(2026, 3, 5), entry.day)
        assertTrue(entry.runsIntoNextDay)
        assertEquals(120L * 60L * 1_000L, entry.durationMs)
    }

    @Test
    fun `a programme ending exactly at midnight is not flagged as running over`() {
        val guide = guide(
            channel("a") to listOf(
                EpgProgram(startMs = at(5, 23), stopMs = at(6, 0), title = "Ten o'clock news"),
            ),
        )

        val entry = buildIptvCalendarDays(guide, zone, nowMs = at(5, 12)).single().entries.single()

        assertFalse(entry.runsIntoNextDay)
    }

    @Test
    fun `only visible channels are listed`() {
        val guide = guide(
            channel("keep") to listOf(EpgProgram(at(5, 10), at(5, 11), "Kept")),
            channel("hidden") to listOf(EpgProgram(at(5, 10), at(5, 11), "Hidden")),
        )

        val entries = buildIptvCalendarDays(
            guide = guide,
            zone = zone,
            nowMs = at(5, 9),
            visibleChannelKeys = setOf("keep"),
        ).single().entries

        assertEquals(listOf("Kept"), entries.map { it.title })
    }

    @Test
    fun `entries are ordered by start time then channel name`() {
        val guide = guide(
            channel("b", name = "Bravo") to listOf(EpgProgram(at(5, 10), at(5, 11), "Ten")),
            channel("a", name = "Alpha") to listOf(EpgProgram(at(5, 10), at(5, 11), "Ten")),
            channel("c", name = "Charlie") to listOf(EpgProgram(at(5, 9), at(5, 10), "Nine")),
        )

        val entries = buildIptvCalendarDays(guide, zone, nowMs = at(5, 8)).single().entries

        assertEquals(listOf("Nine", "Ten", "Ten"), entries.map { it.title })
        assertEquals(listOf("Charlie", "Alpha", "Bravo"), entries.map { it.channelName })
    }

    @Test
    fun `programmes that have already finished are dropped`() {
        val guide = guide(
            channel("a") to listOf(
                EpgProgram(at(5, 8), at(5, 9), "Finished"),
                EpgProgram(at(5, 10), at(5, 11), "On now"),
                EpgProgram(at(5, 12), at(5, 13), "Later"),
            ),
        )

        val days = buildIptvCalendarDays(guide, zone, nowMs = at(5, 10, 30)).fromNow(at(5, 10, 30), zone)

        assertEquals(listOf("On now", "Later"), days.single().entries.map { it.title })
    }

    @Test
    fun `a live programme is marked live`() {
        val guide = guide(
            channel("a") to listOf(EpgProgram(at(5, 10), at(5, 11), "On now")),
        )

        val entry = buildIptvCalendarDays(guide, zone, nowMs = at(5, 10, 30)).single().entries.single()

        assertTrue(entry.isLive)
    }

    @Test
    fun `zero length programmes are skipped`() {
        val guide = guide(
            channel("a") to listOf(EpgProgram(at(5, 10), at(5, 10), "Broken")),
        )

        assertTrue(buildIptvCalendarDays(guide, zone, nowMs = at(5, 9)).isEmpty())
    }

    @Test
    fun `an empty guide produces no days`() {
        assertTrue(buildIptvCalendarDays(IptvGuide(), zone, nowMs = 0L).isEmpty())
    }

    @Test
    fun `search matches title, channel and group`() {
        val guide = guide(
            channel("a", name = "ESPN", group = "US | Sports") to listOf(
                EpgProgram(at(5, 10), at(5, 11), "Premier League"),
                EpgProgram(at(5, 12), at(5, 13), "Talk Show"),
            ),
        )
        val entries = buildIptvCalendarDays(guide, zone, nowMs = at(5, 9)).single().entries

        assertEquals(listOf("Premier League"), filterIptvCalendarEntries(entries, "premier").map { it.title })
        assertEquals(listOf("Premier League", "Talk Show"), filterIptvCalendarEntries(entries, "espn").map { it.title })
        assertEquals(listOf("Premier League", "Talk Show"), filterIptvCalendarEntries(entries, "sports").map { it.title })
        assertEquals(entries, filterIptvCalendarEntries(entries, "   "))
    }

    @Test
    fun `a plan that came due while the app was closed is caught up`() {
        val plan = IptvCalendarPlan(
            id = "p1",
            kind = IptvCalendarPlan.RECORD,
            channelKey = "a",
            channelName = "Alpha",
            title = "Show",
            startMs = at(5, 10),
            stopMs = at(5, 11),
            sourceUrl = "http://localhost/a",
        )

        val startedAt = at(5, 10, 5)

        assertEquals(listOf("p1"), duePlans(listOf(plan), lastCheckMs = at(5, 8), nowMs = startedAt).map { it.id })
    }

    @Test
    fun `a plan already handled is not fired twice`() {
        val plan = IptvCalendarPlan(
            id = "p1",
            kind = IptvCalendarPlan.RECORD,
            channelKey = "a",
            channelName = "Alpha",
            title = "Show",
            startMs = at(5, 10),
            stopMs = at(5, 11),
            sourceUrl = "http://localhost/a",
        )

        assertTrue(duePlans(listOf(plan), lastCheckMs = at(5, 10, 30), nowMs = at(5, 11)).isEmpty())
    }

    @Test
    fun `plans further in the future are not fired yet`() {
        val plan = IptvCalendarPlan(
            id = "p1",
            kind = IptvCalendarPlan.REMIND,
            channelKey = "a",
            channelName = "Alpha",
            title = "Show",
            startMs = at(6, 10),
            stopMs = at(6, 11),
            sourceUrl = "http://localhost/a",
        )

        assertTrue(duePlans(listOf(plan), lastCheckMs = at(5, 8), nowMs = at(5, 12)).isEmpty())
    }
}
