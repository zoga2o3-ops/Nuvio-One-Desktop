package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Vertical split between the player row and the EPG grid on the Live tab.
 *
 * The player row is what the user drags. Its height is stored as a fraction of the body so a
 * window resize keeps the same proportions, and it is clamped so neither side can be dragged
 * away entirely: the player keeps room to show a picture, the grid keeps room for its ruler and
 * a few rows.
 */
internal object EpgSplit {
    /** Fraction used the first time the tab is shown. */
    const val DefaultFraction = 0.46f

    /** Smallest the player row may be dragged, so a channel is still watchable. */
    val MinPlayerHeight: Dp = 160.dp

    /** Smallest the grid may be dragged, covering its ruler and about two rows. */
    val MinGridHeight: Dp = 150.dp

    /**
     * Height the grid needs before the guide is worth showing: the sticky ruler plus three rows.
     * The player row yields to this, so the schedule is never clipped away.
     */
    fun minimumGridHeight(rowHeight: Dp): Dp = 46.dp + rowHeight * 3

    /**
     * Converts a drag in pixels into a new fraction.
     *
     * @param startFraction the fraction before the drag began.
     * @param dragPx how far the divider moved down (positive) or up (negative).
     */
    fun fractionAfterDrag(
        startFraction: Float,
        dragPx: Float,
        bodyHeight: Dp,
        density: Float,
        rowHeight: Dp = 56.dp,
    ): Float {
        // On a degenerate body there is nothing meaningful to drag against.
        if (bodyHeight.value <= 0f || density <= 0f) return DefaultFraction
        // dragPx is in pixels; the body height is in dp, so convert the drag to dp first.
        val dragDp = dragPx / density
        val dragFraction = dragDp / bodyHeight.value
        return clamp(startFraction + dragFraction, bodyHeight, rowHeight)
    }

    /**
     * A fraction that puts the player's bottom edge exactly [heightDp] from the top of the
     * content. This is what the drag overlay uses: the overlay's coordinate space starts at a
     * fixed top edge, so a pointer position maps directly onto a height with no accumulation
     * and nothing that can drift while the divider moves.
     */
    fun fractionForPlayerHeight(
        heightDp: Float,
        bodyHeight: Dp,
        rowHeight: Dp = 56.dp,
    ): Float {
        if (bodyHeight.value <= 0f) return DefaultFraction
        return clamp(heightDp / bodyHeight.value, bodyHeight, rowHeight)
    }

    /**
     * Keeps the player row within its bounds for the current body height.
     *
     * @param rowHeight the grid's row height, so the reserved grid space scales with it.
     */
    fun clamp(fraction: Float, bodyHeight: Dp, rowHeight: Dp = 56.dp): Float {
        val height = bodyHeight.value
        if (height <= 0f) return DefaultFraction
        val minFraction = (MinPlayerHeight.value / height).coerceAtMost(0.9f)
        val reserved = maxOf(MinGridHeight.value, minimumGridHeight(rowHeight).value)
        val maxFraction = (1f - reserved / height).coerceAtLeast(minFraction)
        return fraction.coerceIn(minFraction, maxFraction)
    }

    /** Height of the player row in dp for a given body height. */
    fun playerHeight(fraction: Float, bodyHeight: Dp, rowHeight: Dp = 56.dp): Dp =
        (bodyHeight.value * clamp(fraction, bodyHeight, rowHeight)).dp
}
