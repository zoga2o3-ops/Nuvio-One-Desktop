package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class EpgSlotStateTest {
    private val program = EpgProgram(startMs = 1_000_000L, stopMs = 1_600_000L, title = "Show")

    @Test
    fun `a programme that has not started is future`() {
        assertEquals(EpgSlotState.FUTURE, epgSlotState(program, 500_000L))
        assertEquals(EpgSlotState.FUTURE, epgSlotState(program, 999_999L))
    }

    @Test
    fun `a programme in progress is live`() {
        assertEquals(EpgSlotState.LIVE, epgSlotState(program, 1_000_000L))
        assertEquals(EpgSlotState.LIVE, epgSlotState(program, 1_300_000L))
    }

    @Test
    fun `a programme that has ended is past`() {
        // The stop time belongs to the next programme, matching EpgProgram.isLive.
        assertEquals(EpgSlotState.PAST, epgSlotState(program, 1_600_000L))
        assertEquals(EpgSlotState.PAST, epgSlotState(program, 2_000_000L))
    }

    @Test
    fun `the three states agree with isLive`() {
        for (now in listOf(500_000L, 1_000_000L, 1_300_000L, 1_599_999L, 1_600_000L, 2_000_000L)) {
            val state = epgSlotState(program, now)
            assertEquals(program.isLive(now), state == EpgSlotState.LIVE, "at $now")
        }
    }
}
