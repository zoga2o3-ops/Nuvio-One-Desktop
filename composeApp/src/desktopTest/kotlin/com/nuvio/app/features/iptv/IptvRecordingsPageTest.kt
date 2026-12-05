package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class IptvRecordingsPageTest {
    private fun plan(id: String, startMs: Long, stopMs: Long) = IptvCalendarPlan(
        id = id,
        kind = IptvCalendarPlan.RECORD,
        channelKey = "src:ch",
        channelName = "Channel",
        title = id,
        startMs = startMs,
        stopMs = stopMs,
        sourceUrl = "http://example.test/stream",
    )

    @Test
    fun `back to back plans do not count as overlapping`() {
        val plans = listOf(plan("a", 0, 100), plan("b", 100, 200))
        assertEquals(emptyList(), overlappingPlans(plans))
    }

    @Test
    fun `plans that share airtime are reported as a pair`() {
        val plans = listOf(plan("a", 0, 150), plan("b", 100, 200), plan("c", 300, 400))
        val pairs = overlappingPlans(plans).map { it.first.id to it.second.id }
        assertEquals(listOf("a" to "b"), pairs)
    }

    @Test
    fun `a new booking that overlaps an existing one gets a warning naming it`() {
        val existing = listOf(plan("News", 0, 100))
        val booking = plan("Movie", 50, 150)
        assertEquals(
            "Overlaps with \"News\". Only one recording can run at a time.",
            IptvRecordScheduling.conflictNotice(listOf(booking), existing),
        )
    }

    @Test
    fun `a booking with clear airtime gets no warning`() {
        val existing = listOf(plan("News", 0, 100))
        assertEquals(null, IptvRecordScheduling.conflictNotice(listOf(plan("Movie", 100, 200)), existing))
    }

    @Test
    fun `one plan inside another overlaps with it`() {
        val plans = listOf(plan("a", 0, 500), plan("b", 100, 200), plan("c", 150, 180))
        val pairs = overlappingPlans(plans).map { it.first.id to it.second.id }
        assertEquals(listOf("a" to "b", "a" to "c", "b" to "c"), pairs)
    }
}
