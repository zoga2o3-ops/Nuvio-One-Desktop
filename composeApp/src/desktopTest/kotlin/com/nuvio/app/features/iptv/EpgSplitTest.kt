package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EpgSplitTest {
    @Test
    fun `default fraction puts the player just under half`() {
        assertEquals(0.46f, EpgSplit.DefaultFraction)
        val height = EpgSplit.playerHeight(EpgSplit.DefaultFraction, 1000.dp)
        assertEquals(460.dp, height)
    }

    @Test
    fun `dragging down grows the player`() {
        val body = 1000.dp
        // 100 px at density 1 is 100 dp on a 1000 dp body: +0.1 of a fraction.
        val after = EpgSplit.fractionAfterDrag(0.4f, dragPx = 100f, bodyHeight = body, density = 1f)
        assertEquals(0.5f, after)
    }

    @Test
    fun `dragging up shrinks the player`() {
        val body = 1000.dp
        val after = EpgSplit.fractionAfterDrag(0.5f, dragPx = -150f, bodyHeight = body, density = 1f)
        assertEquals(0.35f, after)
    }

    @Test
    fun `density is accounted for`() {
        val body = 1000.dp
        // At density 2, 100 px is only 50 dp of movement.
        val after = EpgSplit.fractionAfterDrag(0.4f, dragPx = 100f, bodyHeight = body, density = 2f)
        assertEquals(0.45f, after, 0.0001f)
    }

    @Test
    fun `the player can never be dragged away entirely`() {
        val body = 1000.dp
        val after = EpgSplit.fractionAfterDrag(0.5f, dragPx = 5_000f, bodyHeight = body, density = 1f)
        val player = EpgSplit.playerHeight(after, body)
        // The grid keeps whichever is larger: its drag minimum or its ruler-plus-rows floor.
        val reserved = maxOf(EpgSplit.MinGridHeight, EpgSplit.minimumGridHeight(56.dp))
        assertEquals(reserved.value, (body - player).value, 0.5f)
    }

    @Test
    fun `the grid can never be dragged away entirely`() {
        val body = 1000.dp
        val after = EpgSplit.fractionAfterDrag(0.5f, dragPx = -5_000f, bodyHeight = body, density = 1f)
        val player = EpgSplit.playerHeight(after, body)
        assertEquals(EpgSplit.MinPlayerHeight.value, player.value, 0.5f)
    }

    @Test
    fun `the player and grid minima never overlap`() {
        // A body shorter than both minima cannot honour both; the player minimum is the one that
        // gives, so the grid still gets its share rather than going negative.
        for (height in 100..1400 step 25) {
            val clamped = EpgSplit.clamp(0.5f, height.dp)
            val player = height * clamped
            assertTrue(player >= 0f && player <= height, "at ${height}dp player was $player")
            assertTrue(clamped in 0f..1f, "at ${height}dp fraction was $clamped")
        }
    }

    @Test
    fun `the grid keeps room for its ruler and three rows`() {
        // This is the bug that made the guide look cut off: the player row was allowed to take
        // so much of the height that only the ruler survived.
        for (height in listOf(600, 720, 800, 900, 1080, 1440)) {
            for (rowHeight in listOf(48.dp, 56.dp)) {
                val fraction = EpgSplit.clamp(0.95f, height.dp, rowHeight)
                val player = height.dp * fraction
                val grid = height.dp - player
                assertTrue(
                    grid >= EpgSplit.MinGridHeight,
                    "at ${height}dp row ${rowHeight} the grid got only $grid",
                )
            }
        }
    }

    @Test
    fun `grid rows are tall enough for a title and its time`() {
        // The reported bug: rows were too short for a title plus the time underneath, so the
        // times were clipped. A block needs about 6dp padding, a 14dp title line and a 12dp
        // time line; anything under 44dp cannot show both.
        for (bodyHeight in listOf(600.dp, 720.dp, 900.dp, 1080.dp)) {
            val layout = EpgLiveLayout.forSize(bodyWidth = 1600.dp, bodyHeight = bodyHeight)
            assertTrue(
                layout.rowHeight >= 52.dp,
                "row height ${layout.rowHeight} at ${bodyHeight} is too short for a title and time",
            )
        }
    }

    @Test
    fun `a degenerate body height falls back to the default`() {
        assertEquals(EpgSplit.DefaultFraction, EpgSplit.fractionAfterDrag(0.9f, 10f, 0.dp, 1f))
        assertEquals(EpgSplit.DefaultFraction, EpgSplit.fractionAfterDrag(0.9f, 10f, 100.dp, 0f))
    }
}
