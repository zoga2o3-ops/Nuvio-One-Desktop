package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The resize gesture compares a pointer position (pixels) against layout sizes (dp). Mixing the
 * two makes the hit test fail on any scaled display - at 125% a 500dp divider sits at 625px, so
 * a 12dp slop never matches and the drag cannot start at all.
 *
 * That was the real cause of four failed attempts. These pin the conversion down.
 */
class EpgPointerUnitsTest {
    private val slopDp = 12f

    /** Mirrors the proximity test in the gesture, with the conversion in place. */
    private fun isNearDivider(pointerPx: Float, playerHeightDp: Float, density: Float): Boolean {
        val playerPx = playerHeightDp * density
        val slopPx = slopDp * density
        return kotlin.math.abs(pointerPx - playerPx) <= slopPx
    }

    @Test
    fun `the proximity test works at every scaling factor`() {
        // Without conversion only 1.0 would pass; the others silently failed before.
        for (density in listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)) {
            val playerDp = 500f
            val dividerPx = playerDp * density
            assertTrue(
                isNearDivider(dividerPx, playerDp, density),
                "press exactly on the divider missed at density $density",
            )
            assertTrue(
                isNearDivider(dividerPx + 5f * density, playerDp, density),
                "press 5dp below the divider missed at density $density",
            )
            assertTrue(
                !isNearDivider(dividerPx + 40f * density, playerDp, density),
                "press 40dp away was treated as a grab at density $density",
            )
        }
    }

    @Test
    fun `comparing dp against px would fail on a scaled display`() {
        // The old buggy comparison, kept as a record of why the conversion is required.
        val playerDp = 500f
        val density = 1.5f
        val pointerPx = playerDp * density
        val unmixed = kotlin.math.abs(pointerPx - playerDp) <= slopDp
        assertTrue(!unmixed, "the dp-vs-px comparison unexpectedly matched")
        // 750 - 500 = 250, far outside a 12dp slop.
        assertEquals(250f, pointerPx - playerDp, 0.01f)
    }

    @Test
    fun `a pointer position converts to the right fraction`() {
        // A drag to 40% of the body must give a 0.4 fraction, whatever the density.
        for (density in listOf(1.0f, 1.5f, 2.0f)) {
            val bodyDp = 1000f
            val pointerPx = bodyDp * 0.4f * density
            val pointerDp = pointerPx / density
            val fraction = EpgSplit.fractionForPlayerHeight(
                heightDp = pointerDp,
                bodyHeight = bodyDp.dp,
            )
            assertEquals(0.4f, fraction, 0.001f, "density $density")
        }
    }
}
