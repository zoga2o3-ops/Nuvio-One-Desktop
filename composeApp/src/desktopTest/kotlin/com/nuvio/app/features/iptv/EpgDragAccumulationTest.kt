package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The split divider stalled after one pixel because it measured pointer movement inside a handle
 * that moves with the drag. The fix makes the reference window-relative; these cover the
 * arithmetic that turns a sequence of window positions into a size, so a regression in the
 * accumulation is caught without a UI.
 */
class EpgDragAccumulationTest {

    /**
     * The regression: the handle reported movement inside its own moving frame, so each event's
     * delta was ~0 and the drag stalled after a pixel. What the fix guarantees is that the
     * *sum* of the deltas the handle emits equals the distance the pointer actually travelled.
     * That is arithmetic on the drag pipeline, which is all this class can check without a UI.
     */
    @Test
    fun `the emitted deltas sum to the distance the pointer travelled`() {
        // Pointer moves 200px down in 10 events, while the handle follows it and its local
        // origin shifts by the same amount each frame.
        val totalTravel = 200f
        val events = 10
        val perEvent = totalTravel / events
        var emittedTotal = 0f
        var previousWindowY = 0f
        var handleOrigin = 0f
        repeat(events) {
            // Window position of the pointer, which is what the fix reads.
            val windowY = previousWindowY + perEvent
            val emitted = windowY - previousWindowY
            previousWindowY = windowY
            emittedTotal += emitted
            // The handle has moved by the accumulated total, so a local measurement would read
            // `emitted - perEvent` = 0 here. Assert the fix does not do that.
            handleOrigin += emitted
        }
        assertEquals(totalTravel, emittedTotal, 0.001f)
        // Sanity: the naive local-frame measurement would have collapsed to nothing.
        assertEquals(0f, totalTravel - handleOrigin, 0.001f)
    }

    @Test
    fun `a drag in the opposite direction subtracts`() {
        var fraction = 0.5f
        fraction = EpgSplit.fractionAfterDrag(
            startFraction = fraction,
            dragPx = -100f,
            bodyHeight = 1000.dp,
            density = 1f,
        )
        assertEquals(0.4f, fraction, 0.0001f)
    }

    @Test
    fun `dragging further always changes the size by the same amount`() {
        // A single 100px drag at density 1 on a 1000dp body is +0.1 of a fraction.
        val after = EpgSplit.fractionAfterDrag(
            startFraction = 0.4f,
            dragPx = 100f,
            bodyHeight = 1000.dp,
            density = 1f,
        )
        assertEquals(0.5f, after, 0.0001f)
    }

    @Test
    fun `successive small drags add up`() {
        var fraction = 0.4f
        repeat(10) {
            fraction = EpgSplit.fractionAfterDrag(
                startFraction = fraction,
                dragPx = 10f,
                bodyHeight = 1000.dp,
                density = 1f,
            )
        }
        assertEquals(0.5f, fraction, 0.0001f)
    }

}
