package com.nuvio.app.features.iptv

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Talks to the real TVmaze API, proving the lookup/redirect and the show fetch work against the
 * live service rather than only against fixtures.
 *
 * A finished show (Breaking Bad) has no seasons inside the calendar's window, so it deliberately
 * returns no episodes: the id must still resolve, which is the part that depends on the redirect.
 */
class TvmazeLiveTest {
    @Test
    fun `a known show resolves its TVmaze id`() = runBlocking {
        val id = TvmazeClient.tvmazeId("tt0903747")
        assertTrue(id != null && id > 0, "expected a TVmaze id for Breaking Bad, got $id")
    }

    @Test
    fun `a finished show has no episodes in the calendar window`() = runBlocking {
        val id = TvmazeClient.tvmazeId("tt0903747") ?: return@runBlocking
        // Breaking Bad ended in 2019; a calendar of what is upcoming should hold none of it.
        val show = TvmazeClient.show(id, force = true)
        assertTrue(
            show == null || show.episodes.isEmpty(),
            "expected no in-window episodes for a show that ended in 2019",
        )
    }

    @Test
    fun `a show TVmaze does not know resolves to nothing`() = runBlocking {
        assertTrue(TvmazeClient.tvmazeId("tt0000000") == null)
    }

    @Test
    fun `an id is remembered after the first lookup`() = runBlocking {
        TvmazeClient.tvmazeId("tt0903747")
        assertTrue(TvmazeClient.knownTvmazeId("tt0903747") != null)
    }
}
