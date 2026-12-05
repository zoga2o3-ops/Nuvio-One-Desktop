package com.nuvio.app.features.iptv

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EpgGeometryTest {
    private val minute = 60_000f
    private val now = 1_700_000_000_000L

    @Test
    fun `a programme starting at the range start sits at x zero`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 24 * 60L * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertEquals(0f, geometry.xOf(0L))
    }

    @Test
    fun `a thirty minute programme at four dp per minute is one hundred and twenty px`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 24 * 60L * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertEquals(120f, geometry.widthOf(0L, 30 * 60_000L))
        assertEquals(4f, geometry.xOf(60_000L))
    }

    @Test
    fun `xOf advances linearly with time`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 24 * 60L * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertEquals(geometry.xOf(0L) + 240f, geometry.xOf(60 * 60_000L))
        assertEquals(geometry.xOf(0L) + 480f, geometry.xOf(2 * 60 * 60_000L))
    }

    @Test
    fun `total width covers the whole range`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 6 * 60L * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertEquals(6 * 60 * 4f, geometry.totalMinutes * geometry.pxPerMinute)
        assertEquals(geometry.totalWidthPx, geometry.xOf(6 * 60L * 60_000L))
    }

    @Test
    fun `widthOf never goes negative for a reversed span`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 24 * 60L * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertEquals(0f, geometry.widthOf(60 * 60_000L, 0L))
    }

    @Test
    fun `around anchors to the half hour`() {
        val geometry = EpgGeometry.around(now, 4f)
        // The range is anchored to the half hour, not to `now`, so the ruler ticks line up.
        val anchor = floorToHalfHour(now)
        assertEquals(0L, anchor % EpgHalfHourMs)
        assertEquals(anchor - EpgHoursBack * 60 * 60_000L, geometry.rangeStart)
        assertEquals(anchor + EpgHoursForward * 60 * 60_000L, geometry.rangeEnd)
        assertTrue(geometry.rangeStart <= now && now < geometry.rangeEnd)
    }

    @Test
    fun `a wider viewport never shrinks the timeline`() {
        // The reported bug: widening the window made the guide look smaller. The scale must be
        // monotonically non-decreasing as the viewport grows.
        var previous = 0f
        for (width in 200..4000 step 50) {
            val scale = epgPxPerMinute(width.toFloat(), basePxPerMinute = 4f)
            assertTrue(scale >= previous, "scale fell from $previous to $scale at ${width}dp")
            assertTrue(scale >= 4f, "scale went below the base at ${width}dp")
            previous = scale
        }
    }

    @Test
    fun `a narrow viewport keeps the base scale`() {
        assertEquals(4f, epgPxPerMinute(600f, 4f))
        assertEquals(4f, epgPxPerMinute(1200f, 4f))
    }

    @Test
    fun `a very wide viewport zooms in rather than stretching empty space`() {
        // 1200 dp of timeline at 4 px/min is about 5 hours; 2400 dp is about 10 hours at base,
        // still under the threshold. Past it, the scale steps up.
        val wide = 6000f
        assertTrue(epgPxPerMinute(wide, 4f) > 4f)
    }

    @Test
    fun `a degenerate viewport falls back to the base scale`() {
        assertEquals(4f, epgPxPerMinute(0f, 4f))
        assertEquals(4f, epgPxPerMinute(-10f, 4f))
        assertEquals(0f, epgPxPerMinute(100f, 0f))
    }

    @Test
    fun `overlaps excludes programmes outside the window`() {
        val geometry = EpgGeometry(rangeStart = 0L, rangeEnd = 60 * 60_000L, pxPerMinute = 4f, nowMs = 0L)
        assertTrue(geometry.overlaps(EpgProgram(0L, 60_000L, "inside")))
        assertTrue(geometry.overlaps(EpgProgram(-60_000L, 60_000L, "straddles start")))
        assertTrue(geometry.overlaps(EpgProgram(59 * 60_000L, 90 * 60_000L, "straddles end")))
        assertFalse(geometry.overlaps(EpgProgram(-60 * 60_000L, -1L, "before")))
        assertFalse(geometry.overlaps(EpgProgram(60 * 60_000L, 120 * 60_000L, "after")))
    }

    @Test
    fun `invalid geometry is rejected`() {
        val bad = runCatching { EpgGeometry(rangeStart = 10L, rangeEnd = 10L, pxPerMinute = 4f, nowMs = 0L) }
        assertTrue(bad.isFailure)
        val zeroScale = runCatching { EpgGeometry(rangeStart = 0L, rangeEnd = 10L, pxPerMinute = 0f, nowMs = 0L) }
        assertTrue(zeroScale.isFailure)
    }

    @Test
    fun `a chosen span fills the viewport exactly at any width`() {
        // The Hours control sets how much schedule is visible, so the same span must fit
        // whatever the window width is. This is what makes the guide look the same on any
        // monitor instead of scaling with the window.
        for (width in listOf(600f, 900f, 1400f, 2200f)) {
            for (hours in EpgHourSpans) {
                val scale = epgPxPerMinuteForSpan(width, hours, basePxPerMinute = 4f, density = 1f)
                val spanPx = hours * 60f * scale
                assertEquals(width, spanPx, 0.01f, "at ${width}dp for ${hours}h")
            }
        }
    }

    @Test
    fun `a longer span uses a smaller scale`() {
        val twoHours = epgPxPerMinuteForSpan(1200f, 2, 4f, density = 1f)
        val twelveHours = epgPxPerMinuteForSpan(1200f, 12, 4f, density = 1f)
        assertTrue(twelveHours < twoHours, "$twelveHours was not below $twoHours")
    }

    @Test
    fun `an unmeasurable viewport falls back to the base scale`() {
        assertEquals(4f, epgPxPerMinuteForSpan(0f, 6, 4f, density = 1f))
        assertEquals(4f, epgPxPerMinuteForSpan(-5f, 6, 4f, density = 1f))
        assertEquals(4f, epgPxPerMinuteForSpan(1200f, 0, 4f, density = 1f))
    }

    @Test
    fun `the now position is inside the range when the span starts six hours back`() {
        // The bug this covers: the view used to open showing a window that began long before
        // "now", leaving the now-line off-screen. With a six-hour back-range and a forward span
        // of at least two hours, now must fall inside the drawn range.
        for (now in listOf(1_700_000_000_000L, 1_760_000_000_000L, 1_500_000_000_000L)) {
            for (hours in EpgHourSpans) {
                val geometry = EpgGeometry.around(
                    now,
                    pxPerMinute = 4f,
                    hoursBack = 6,
                    hoursForward = hours,
                )
                assertTrue(geometry.rangeStart <= now, "start after now for ${hours}h")
                assertTrue(now < geometry.rangeEnd, "now past the end for ${hours}h")
                assertTrue(
                    geometry.xOf(now) > 0f,
                    "now-line at x=0 for ${hours}h, so it would not draw",
                )
            }
        }
    }

    @Test
    fun `the span scale fills the viewport in pixels at every density`() {
        // The regression: the helper returned dp per minute but was used as pixels per minute, so
        // the timeline came up short by the density factor. At 125% that is a 25% blank strip on
        // the right of the grid - invisible at 100%, which is why it slipped through.
        for (density in listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)) {
            for (hours in EpgHourSpans) {
                val viewportDp = 1200f
                val viewportPx = viewportDp * density
                val pxPerMinute = epgPxPerMinuteForSpan(
                    viewportWidthDp = viewportDp,
                    hoursToShow = hours,
                    basePxPerMinute = 4f,
                    density = density,
                )
                // The full span must equal the viewport width in pixels.
                val spanPx = hours * 60f * pxPerMinute
                assertEquals(
                    viewportPx,
                    spanPx,
                    1f,
                    "at density $density for ${hours}h the span was $spanPx of $viewportPx",
                )
            }
        }
    }

    @Test
    fun `a dp-per-minute figure would leave the grid short`() {
        // Records the old behaviour: without the density factor the span only covers 1/density
        // of the viewport, which is exactly the blank strip that was reported.
        val viewportDp = 1200f
        val density = 1.25f
        val hours = 6
        val dpPerMinute = viewportDp / (hours * 60f)
        val shortfall = viewportDp * density - hours * 60f * dpPerMinute
        assertTrue(shortfall > 1f, "expected a shortfall, got $shortfall")
        assertEquals(viewportDp * (density - 1f), shortfall, 1f)
    }

    @Test
    fun `centring now puts it in the middle of the viewport`() {
        // The reported bug: the guide opened off-centre in a window that was not maximised,
        // because the opening offset was computed before the viewport was measured. This is the
        // arithmetic the pane uses, so it can be checked without a UI.
        for (viewportDp in listOf(400f, 900f, 1600f)) {
            for (hours in EpgHourSpans) {
                val scale = epgPxPerMinuteForSpan(viewportDp, hours, basePxPerMinute = 4f, density = 1f)
                val geometry = EpgGeometry.around(
                    now = now,
                    pxPerMinute = scale,
                    hoursBack = 6,
                    hoursForward = hours,
                )
                val viewportPx = viewportDp / 0.25f
                // Mirrors pinToNow(): centre "now", then clamp into the scrollable range.
                val maxOffset = (geometry.totalWidthPx - viewportPx).coerceAtLeast(0f)
                val offset = (geometry.xOf(now) - viewportPx * 0.5f).coerceIn(0f, maxOffset)
                val nowInView = geometry.xOf(now) - offset
                assertTrue(
                    nowInView >= 0f && nowInView <= viewportPx,
                    "now at $nowInView of $viewportPx for ${hours}h at ${viewportDp}dp",
                )
                // When the whole range fits in the viewport there is nothing to scroll, so the
                // offset clamps to zero and "now" simply sits where it falls. Centring only
                // applies once the range is longer than the viewport.
                if (geometry.totalWidthPx > viewportPx) {
                    val fraction = nowInView / viewportPx
                    assertTrue(
                        fraction > 0.2f && fraction < 0.8f,
                        "now sat at ${fraction * 100}% for ${hours}h at ${viewportDp}dp",
                    )
                }
            }
        }
    }

    @Test
    fun `layout at a wide window keeps the player generous`() {
        val layout = EpgLiveLayout.forSize(bodyWidth = 1920.dp, bodyHeight = 1000.dp)
        assertEquals(250.dp, layout.railWidth)
        assertEquals(260.dp, layout.channelColumnWidth)
        assertFalse(layout.iconOnlyRail)
        assertFalse(layout.infoAsStrip)
        assertTrue(layout.showDescription)
    }

    @Test
    fun `the info panel is wider but never swallows the player`() {
        // 30% of the body, clamped: room for the schedule on the right, picture still dominant.
        for (width in 1100..2600 step 50) {
            val layout = EpgLiveLayout.forSize(bodyWidth = width.dp, bodyHeight = 900.dp)
            val panel = layout.infoPanelWidth
            assertTrue(panel >= 320.dp, "at ${width}dp panel was $panel")
            assertTrue(panel <= 430.dp, "at ${width}dp panel was $panel")
            val picture = width.dp - layout.railWidth - panel
            assertTrue(
                picture >= width.dp * 0.45f,
                "at ${width}dp the player got only $picture",
            )
        }
    }

    @Test
    fun `layout at a mid window shrinks the panels`() {
        val layout = EpgLiveLayout.forSize(bodyWidth = 1400.dp, bodyHeight = 900.dp)
        assertEquals(236.dp, layout.railWidth)
        assertEquals(244.dp, layout.channelColumnWidth)
        assertTrue(layout.showDescription)
    }

    @Test
    fun `layout below the first breakpoint hides the description`() {
        val layout = EpgLiveLayout.forSize(bodyWidth = 1100.dp, bodyHeight = 900.dp)
        assertEquals(216.dp, layout.railWidth)
        assertFalse(layout.showDescription)
        assertFalse(layout.iconOnlyRail)
    }

    @Test
    fun `layout at a narrow window collapses the rail and moves the info to a strip`() {
        val layout = EpgLiveLayout.forSize(bodyWidth = 980.dp, bodyHeight = 800.dp)
        assertEquals(72.dp, layout.railWidth)
        assertTrue(layout.iconOnlyRail)
        assertTrue(layout.infoAsStrip)
        assertEquals(0.dp, layout.infoPanelWidth)
    }

    @Test
    fun `a short window lowers the player and row heights`() {
        val tall = EpgLiveLayout.forSize(bodyWidth = 1500.dp, bodyHeight = 900.dp)
        val short = EpgLiveLayout.forSize(bodyWidth = 1500.dp, bodyHeight = 640.dp)
        assertTrue(short.rowHeight < tall.rowHeight)
        assertTrue(short.playerRowHeight < tall.playerRowHeight)
    }

    @Test
    fun `the grid always keeps its floor`() {
        // Every height from tiny to tall must leave room for the grid below the player row.
        for (height in 500..1400 step 20) {
            val layout = EpgLiveLayout.forSize(bodyWidth = 1600.dp, bodyHeight = height.dp)
            val remaining = height.dp - layout.playerRowHeight
            assertTrue(
                remaining >= 180.dp,
                "at ${height}dp the grid was left only $remaining",
            )
        }
    }
}
