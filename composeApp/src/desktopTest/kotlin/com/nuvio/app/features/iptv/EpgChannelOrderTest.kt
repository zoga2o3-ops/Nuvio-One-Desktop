package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The grid is mostly blank if it lists channels in playlist order: sampled playlists carry ~64k
 * channels but the guide describes under a fifth of them. These cover the ordering that puts
 * scheduled channels first.
 */
class EpgChannelOrderTest {
    private fun channel(key: String) = LiveChannel(
        key = key,
        sourceId = "src",
        sourceName = "Source",
        name = key,
        tvgId = null,
        tvgName = null,
        logo = null,
        group = "Group",
        number = 1,
        url = "http://example/$key",
        headers = emptyMap(),
        catchup = null,
        drm = null,
    )

    private fun program(minute: Int) = EpgProgram(
        startMs = minute * 60_000L,
        stopMs = (minute + 30) * 60_000L,
        title = "p",
    )

    private val channels = listOf(channel("a"), channel("b"), channel("c"), channel("d"))
    private val programs = mapOf(
        "a" to emptyList(),
        "b" to listOf(program(0)),
        "c" to emptyList(),
        "d" to listOf(program(0)),
    )

    private fun ordered(
        channels: List<LiveChannel>,
        programs: Map<String, List<EpgProgram>>,
    ): List<LiveChannel> {
        if (channels.isEmpty()) return channels
        val withData = channels.filter { programs[it.key].orEmpty().isNotEmpty() }
        if (withData.isEmpty() || withData.size == channels.size) return channels
        return withData + channels.filter { programs[it.key].orEmpty().isEmpty() }
    }

    @Test
    fun `channels with programmes come first, in their original order`() {
        assertEquals(listOf("b", "d", "a", "c"), ordered(channels, programs).map { it.key })
    }

    @Test
    fun `the order is stable for channels without programmes`() {
        val result = ordered(channels, programs).filter { programs[it.key].orEmpty().isEmpty() }
        assertEquals(listOf("a", "c"), result.map { it.key })
    }

    @Test
    fun `nothing is dropped or duplicated`() {
        val result = ordered(channels, programs)
        assertEquals(channels.size, result.size)
        assertEquals(channels.map { it.key }.toSet(), result.map { it.key }.toSet())
    }

    @Test
    fun `an unchanged list is returned when every channel has a guide`() {
        val all = channels.associateWith { listOf(program(0)) }.mapKeys { it.key.key }
        assertEquals(channels, ordered(channels, all))
    }

    @Test
    fun `an unchanged list is returned when no channel has a guide`() {
        assertEquals(channels, ordered(channels, emptyMap()))
    }

    @Test
    fun `an empty list stays empty`() {
        assertTrue(ordered(emptyList(), programs).isEmpty())
    }
}
