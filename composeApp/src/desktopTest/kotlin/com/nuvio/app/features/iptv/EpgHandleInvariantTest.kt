package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Both resize handles move as they are dragged, so a pointer's local coordinate shrinks by
 * exactly as much as the handle slides. Adding the handle's *live* window origin cancels that,
 * leaving the pointer's true position - which is the invariant the drag relies on.
 *
 * This models that arithmetic directly. It cannot catch a UI mistake (a stale capture, a wrong
 * modifier order), but it does pin down the maths the fix is built on.
 */
class EpgHandleInvariantTest {

    /** `local + origin` must stay constant while the pointer is still, whatever the handle does. */
    private fun truePointerPosition(local: Float, origin: Float) = local + origin

    @Test
    fun `a stationary pointer keeps the same true position as the handle slides`() {
        // The pointer is parked at window y = 300. As the handle slides down 60px, its local
        // reading falls by 60 and its origin rises by 60 - so the sum must not budge.
        val pointerWindowY = 300f
        for (origin in listOf(100f, 130f, 160f, 190f)) {
            val local = pointerWindowY - origin
            assertEquals(pointerWindowY, truePointerPosition(local, origin), 0.001f)
        }
    }

    @Test
    fun `the naive local reading alone would collapse`() {
        // Why the first three attempts failed: reading only the local coordinate gives a delta
        // that falls to nothing, because the origin moved by the same amount.
        val pointerWindowY = 300f
        val beforeOrigin = 100f
        val afterOrigin = 160f
        val beforeLocal = pointerWindowY - beforeOrigin
        val afterLocal = pointerWindowY - afterOrigin
        // The pointer did not move, but the local delta is non-zero and misleading on its own.
        assertEquals(-60f, afterLocal - beforeLocal, 0.001f)
        // Adding the live origin restores the truth.
        assertEquals(
            0f,
            truePointerPosition(afterLocal, afterOrigin) - truePointerPosition(beforeLocal, beforeOrigin),
            0.001f,
        )
    }

    @Test
    fun `a pointer that really moves is still measured correctly`() {
        val origin = 100f
        val first = truePointerPosition(200f - origin, origin)
        val second = truePointerPosition(260f - origin, origin)
        assertEquals(60f, second - first, 0.001f)
    }

    @Test
    fun `moving the strip translates to a player height`() {
        // The overlay's y is the player height, so the fraction follows directly.
        val body = 1000.dp
        val fraction = EpgSplit.fractionForPlayerHeight(heightDp = 500f, bodyHeight = body)
        assertEquals(0.5f, fraction, 0.0001f)
        assertEquals(500.dp, body * fraction)
    }

    @Test
    fun `a player height outside the bounds is clamped`() {
        val body = 1000.dp
        val tooSmall = EpgSplit.fractionForPlayerHeight(heightDp = 10f, bodyHeight = body)
        assertTrue(tooSmall >= EpgSplit.MinPlayerHeight.value / body.value - 0.001f)
        val tooLarge = EpgSplit.fractionForPlayerHeight(heightDp = 5_000f, bodyHeight = body)
        assertTrue(tooLarge <= 1f)
        assertTrue(body * tooLarge >= EpgSplit.MinGridHeight)
    }
}
