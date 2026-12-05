package com.nuvio.app.features.iptv

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TvmazeMappingTest {
    private fun show(id: String = "tt0903747") = CalendarSourceShow(
        contentId = id,
        contentType = "series",
        name = "Breaking Bad",
        poster = "poster.jpg",
    )

    private fun episode(
        season: Int,
        number: Int,
        airDate: LocalDate?,
        name: String? = "Episode $number",
        runtime: Int? = 47,
    ) = TvmazeEpisode(
        season = season,
        number = number,
        name = name,
        airDate = airDate,
        airdateTime = "21:00",
        runtime = runtime,
        summary = null,
    )

    @Test
    fun `tvmaze ids are only looked up from an IMDb id`() {
        assertNull(TvmazeClient.knownTvmazeId(null))
        assertNull(TvmazeClient.knownTvmazeId(""))
        // A TMDB-keyed Library entry has no IMDb id to look TVmaze up with.
        assertNull(TvmazeClient.knownTvmazeId("tmdb:1396"))
    }

    @Test
    fun `an episode without an air date cannot be placed on the calendar`() {
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(episode(1, 1, null)),
            today = LocalDate.of(2026, 3, 5),
        )

        assertEquals(0, items.size)
    }

    @Test
    fun `air dates become calendar rows`() {
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(
                episode(1, 1, LocalDate.of(2026, 3, 5), "Pilot"),
                episode(1, 2, LocalDate.of(2026, 3, 12), "Cat's in the Bag"),
            ),
            today = LocalDate.of(2026, 3, 5),
        )

        assertEquals(listOf(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 12)), items.map { it.day })
        assertEquals("S1 \u00B7 E1 \u00B7 Pilot", items.first().subtitle)
        assertEquals(47, items.first().runtimeMin)
    }

    @Test
    fun `rows carry the show's identity and art`() {
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(episode(1, 1, LocalDate.of(2026, 3, 5))),
            today = LocalDate.of(2026, 3, 5),
        )

        val item = items.single()
        assertEquals("tt0903747", item.contentId)
        assertEquals("series", item.contentType)
        assertEquals("Breaking Bad", item.title)
        assertEquals("poster.jpg", item.poster)
        assertEquals(1, item.season)
        assertEquals(1, item.episode)
    }

    @Test
    fun `an episode airing today is marked as today and not yet aired`() {
        val today = LocalDate.of(2026, 3, 5)
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(episode(2, 3, today)),
            today = today,
        )

        assertEquals(true, items.single().isToday)
        assertEquals(false, items.single().hasAired)
    }

    @Test
    fun `a past episode is marked as aired`() {
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(episode(1, 1, LocalDate.of(2026, 2, 1))),
            today = LocalDate.of(2026, 3, 5),
        )

        assertEquals(true, items.single().hasAired)
    }

    @Test
    fun `an episode without a name still has a usable subtitle`() {
        val items = tvmazeEpisodesToCalendarItems(
            source = show(),
            episodes = listOf(episode(3, 7, LocalDate.of(2026, 3, 5), name = null)),
            today = LocalDate.of(2026, 3, 5),
        )

        assertEquals("S3 \u00B7 E7", items.single().subtitle)
    }

    @Test
    fun `two shows with the same episode numbers keep separate keys`() {
        val first = tvmazeEpisodesToCalendarItems(
            show("tt111"),
            listOf(episode(1, 1, LocalDate.of(2026, 3, 5))),
            LocalDate.of(2026, 3, 5),
        ).single()
        val second = tvmazeEpisodesToCalendarItems(
            show("tt222"),
            listOf(episode(1, 1, LocalDate.of(2026, 3, 5))),
            LocalDate.of(2026, 3, 5),
        ).single()

        assertEquals(false, first.key == second.key)
    }
}
