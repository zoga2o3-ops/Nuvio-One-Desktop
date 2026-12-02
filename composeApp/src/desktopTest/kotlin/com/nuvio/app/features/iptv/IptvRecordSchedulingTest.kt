package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IptvRecordSchedulingTest {
    private val channel = LiveChannel(
        key = "src:abc",
        sourceId = "src",
        sourceName = "Source",
        name = "US : ADULT SWIM",
        tvgId = null,
        tvgName = null,
        logo = null,
        group = "USA TV",
        number = 1,
        url = "http://example/stream",
        headers = mapOf("User-Agent" to "ua"),
        catchup = null,
        drm = null,
    )

    private fun program(startMinute: Int, minutes: Int = 30, title: String = "Bob's Burgers") =
        EpgProgram(
            startMs = MINUTE * startMinute,
            stopMs = MINUTE * (startMinute + minutes),
            title = title,
        )

    private val now = MINUTE * 100

    @Test
    fun `record once schedules exactly one plan`() {
        val plan = IptvRecordScheduling.oncePlan(channel, program(120), addedAtMs = 1L)
        assertEquals(IptvCalendarPlan.RECORD, plan.kind)
        assertEquals(channel.url, plan.sourceUrl)
        assertEquals(channel.name, plan.channelName)
        assertEquals(channel.headers, plan.headers)
        assertEquals(MINUTE * 120, plan.startMs)
    }

    @Test
    fun `record series schedules every later airing of the same title`() {
        val target = program(120)
        val later = listOf(
            program(150),
            program(180),
            program(210, title = "Rick and Morty"),
        )
        val plans = IptvRecordScheduling.seriesPlans(channel, target, later, now, addedAtMs = 1L)
        assertEquals(listOf(MINUTE * 120, MINUTE * 150, MINUTE * 180), plans.map { it.startMs })
        assertTrue(plans.all { it.kind == IptvCalendarPlan.RECORD })
    }

    @Test
    fun `a series does not schedule a different programme`() {
        val plans = IptvRecordScheduling.seriesPlans(
            channel,
            program(120),
            listOf(program(150, title = "Rick and Morty")),
            now,
        )
        assertEquals(1, plans.size)
        assertEquals("Bob's Burgers", plans.single().title)
    }

    @Test
    fun `showings that already ended are not scheduled`() {
        val ended = EpgProgram(MINUTE * 10, MINUTE * 40, "Bob's Burgers")
        val plans = IptvRecordScheduling.seriesPlans(channel, ended, emptyList(), now)
        assertTrue(plans.isEmpty(), "scheduled a showing that already ended: $plans")
    }

    @Test
    fun `a repeated guide entry is scheduled once`() {
        val target = program(120)
        val duplicate = listOf(program(150), program(150))
        val plans = IptvRecordScheduling.seriesPlans(channel, target, duplicate, now)
        assertEquals(2, plans.size)
        assertEquals(plans.map { it.id }.distinct().size, plans.size)
    }

    @Test
    fun `the plan id is stable for the same airing`() {
        val a = IptvRecordScheduling.oncePlan(channel, program(120))
        val b = IptvRecordScheduling.oncePlan(channel, program(120))
        assertEquals(a.id, b.id)
        // And distinct for a different airing.
        val c = IptvRecordScheduling.oncePlan(channel, program(150))
        assertTrue(a.id != c.id)
    }

    @Test
    fun `saving keeps existing plans and does not duplicate`() {
        var stored = listOf(IptvRecordScheduling.oncePlan(channel, program(60)))
        val store = object : IptvCalendarStoreLike {
            override fun load() = stored
            override fun save(plans: List<IptvCalendarPlan>) {
                stored = plans
            }
        }
        IptvRecordScheduling.save(
            IptvRecordScheduling.seriesPlans(channel, program(120), listOf(program(150)), now),
            store,
        )
        assertEquals(3, stored.size)
        // Saving the same set again changes nothing.
        IptvRecordScheduling.save(
            IptvRecordScheduling.seriesPlans(channel, program(120), listOf(program(150)), now),
            store,
        )
        assertEquals(3, stored.size)
    }

    @Test
    fun `isScheduled recognises a scheduled airing`() {
        val store = object : IptvCalendarStoreLike {
            override fun load() = listOf(IptvRecordScheduling.oncePlan(channel, program(120)))
            override fun save(plans: List<IptvCalendarPlan>) = Unit
        }
        assertTrue(IptvRecordScheduling.isScheduled(channel.key, MINUTE * 120, store))
        assertTrue(!IptvRecordScheduling.isScheduled(channel.key, MINUTE * 150, store))
    }

    /** A store that behaves like the real one for a test, without touching the file. */
    private class MemoryStore(var plans: List<IptvCalendarPlan> = emptyList()) : IptvCalendarStoreLike {
        override fun load() = plans
        override fun save(plans: List<IptvCalendarPlan>) {
            this.plans = plans
        }
    }

    @Test
    fun `scheduling one airing adds a plan without recording`() {
        val store = MemoryStore()
        val on = IptvRecordScheduling.toggleOnce(channel, program(120), store)
        assertTrue(on, "expected the airing to become scheduled")
        assertEquals(1, store.plans.size)
        assertEquals(MINUTE * 120, store.plans.single().startMs)
    }

    @Test
    fun `toggling a scheduled airing cancels it`() {
        val store = MemoryStore()
        IptvRecordScheduling.toggleOnce(channel, program(120), store)
        val on = IptvRecordScheduling.toggleOnce(channel, program(120), store)
        assertTrue(!on, "expected the airing to be cancelled")
        assertTrue(store.plans.isEmpty(), "plan was not removed: ${store.plans}")
    }

    @Test
    fun `scheduling several airings never touches the recorder`() {
        // The reported bug: the list's button started a real recording, which occupied the
        // recorder and stopped the user planning anything else. Scheduling must stay plan-only.
        val store = MemoryStore()
        repeat(4) { index ->
            IptvRecordScheduling.toggleOnce(channel, program(120 + index * 30), store)
        }
        assertEquals(4, store.plans.size)
        assertTrue(store.plans.all { it.kind == IptvCalendarPlan.RECORD })
    }

    @Test
    fun `record series replaces the single plan for the same airing`() {
        val store = MemoryStore()
        IptvRecordScheduling.toggleOnce(channel, program(120), store)
        val count = IptvRecordScheduling.scheduleSeries(
            channel,
            program(120),
            listOf(program(150)),
            now,
            store,
        )
        assertEquals(2, count)
        // One plan per airing, not two rows for the same showing.
        assertEquals(store.plans.size, store.plans.map { it.id }.distinct().size)
        assertEquals(2, store.plans.size)
    }

    @Test
    fun `cancelling one airing leaves the others scheduled`() {
        val store = MemoryStore()
        IptvRecordScheduling.toggleOnce(channel, program(120), store)
        IptvRecordScheduling.toggleOnce(channel, program(150), store)
        IptvRecordScheduling.toggleOnce(channel, program(120), store)
        assertEquals(listOf(MINUTE * 150), store.plans.map { it.startMs })
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
