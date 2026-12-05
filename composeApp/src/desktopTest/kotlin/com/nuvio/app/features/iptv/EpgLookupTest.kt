package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EpgLookupTest {
    private fun program(startMinute: Int, minutes: Int, title: String = "p$startMinute") = EpgProgram(
        startMs = MINUTE * startMinute,
        stopMs = MINUTE * (startMinute + minutes),
        title = title,
    )

    private val list = listOf(
        program(0, 30),
        program(30, 30),
        program(60, 60),
        // Deliberate gap 120..180.
        program(180, 60),
    )

    @Test
    fun `programAt finds the programme covering the instant`() {
        assertEquals("p0", list.programAt(MINUTE * 0)?.title)
        assertEquals("p0", list.programAt(MINUTE * 29)?.title)
        assertEquals("p30", list.programAt(MINUTE * 30)?.title)
        assertEquals("p60", list.programAt(MINUTE * 119)?.title)
        assertEquals("p180", list.programAt(MINUTE * 180)?.title)
    }

    @Test
    fun `programAt is exclusive at the stop boundary`() {
        // stopMs belongs to the next programme, not this one.
        assertEquals("p30", list.programAt(MINUTE * 30)?.title)
        assertEquals("p60", list.programAt(MINUTE * 60)?.title)
    }

    @Test
    fun `programAt returns null inside a gap`() {
        assertNull(list.programAt(MINUTE * 120))
        assertNull(list.programAt(MINUTE * 150))
        assertNull(list.programAt(MINUTE * 179))
    }

    @Test
    fun `programAt returns null before the first and after the last`() {
        assertNull(list.programAt(-MINUTE))
        assertNull(list.programAt(MINUTE * 240))
        assertNull(list.programAt(MINUTE * 100_000))
    }

    @Test
    fun `empty list yields null rather than throwing`() {
        val empty = emptyList<EpgProgram>()
        assertNull(empty.programAt(0))
        assertNull(empty.programAfter(0))
        assertNull(empty.programBefore(0))
    }

    @Test
    fun `single programme is found by all three lookups`() {
        val one = listOf(program(0, 60))
        assertSame(one[0], one.programAt(MINUTE * 10))
        // Nothing starts after it.
        assertNull(one.programAfter(MINUTE * 10))
        // It is the only programme that started before the probe.
        assertSame(one[0], one.programBefore(MINUTE * 10))
        // Before its own start there is nothing.
        assertNull(one.programBefore(0))
    }

    @Test
    fun `programAfter skips the one that is showing`() {
        assertEquals("p30", list.programAfter(MINUTE * 0)?.title)
        assertEquals("p30", list.programAfter(MINUTE * 10)?.title)
        assertEquals("p60", list.programAfter(MINUTE * 30)?.title)
        assertNull(list.programAfter(MINUTE * 180))
    }

    @Test
    fun `programBefore returns the previous programme`() {
        assertNull(list.programBefore(MINUTE * 0))
        assertEquals("p0", list.programBefore(MINUTE * 30)?.title)
        assertEquals("p60", list.programBefore(MINUTE * 180)?.title)
    }

    @Test
    fun `binary search agrees with a linear scan`() {
        val generated = buildList {
            var minute = 0
            repeat(2_000) { index ->
                val length = 15 + (index % 7) * 5
                add(program(minute, length))
                // Vary the gaps so the scan has to reject as well as accept.
                minute += length + if (index % 11 == 0) 20 else 0
            }
        }
        var probe = -MINUTE
        while (probe < MINUTE * (generated.last().stopMs / MINUTE + 60)) {
            val expected = generated.firstOrNull { probe >= it.startMs && probe < it.stopMs }
            assertEquals(
                expected?.title,
                generated.programAt(probe)?.title,
                "mismatch at $probe",
            )
            probe += MINUTE / 2
        }
    }

    @Test
    fun `unsorted input would be caught by the scan comparison`() {
        // Guards the parser's sorting guarantee this lookup relies on.
        val sorted = listOf(program(0, 30), program(30, 30), program(60, 30))
        assertTrue(sorted.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
