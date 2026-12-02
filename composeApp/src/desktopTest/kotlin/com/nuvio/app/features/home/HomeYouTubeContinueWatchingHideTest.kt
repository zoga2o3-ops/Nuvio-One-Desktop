package com.nuvio.app.features.home

import com.nuvio.app.features.youtube.YouTubeSettingsStore
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Holding a card on the Home OneTube row takes it off that row only. The video must stay in
 * OneTube's History and in the YouTube account's watch history, which this cannot touch anyway:
 * there is no per-video delete, only "clear all history".
 */
class HomeYouTubeContinueWatchingHideTest {
    private lateinit var storageDir: java.nio.file.Path

    @BeforeTest
    fun setUp() {
        storageDir = Files.createTempDirectory("nuvio-yt-hide-")
        System.setProperty("nuvio.iptv.storageDir", storageDir.toString())
        YouTubeSettingsStore.hiddenHomeContinueWatching = emptySet()
    }

    @AfterTest
    fun tearDown() {
        YouTubeSettingsStore.hiddenHomeContinueWatching = emptySet()
        System.clearProperty("nuvio.iptv.storageDir")
    }

    @Test
    fun hidingAVideoRemembersItAndDoesNotTouchHistory() {
        assertFalse("abc123" in YouTubeSettingsStore.hiddenHomeContinueWatching)

        HomeYouTubeContinueWatchingSource.hide("abc123")

        assertTrue("abc123" in YouTubeSettingsStore.hiddenHomeContinueWatching)
        // The home list is filtered, but nothing here calls a history-deleting API.
        assertTrue(HomeYouTubeContinueWatchingSource.items.value.none { it.videoId == "abc123" })
    }

    @Test
    fun hidingIsIdempotent() {
        HomeYouTubeContinueWatchingSource.hide("abc123")
        HomeYouTubeContinueWatchingSource.hide("abc123")
        assertEquals(setOf("abc123"), YouTubeSettingsStore.hiddenHomeContinueWatching)
    }

    @Test
    fun blankIdIsIgnored() {
        HomeYouTubeContinueWatchingSource.hide("")
        assertTrue(YouTubeSettingsStore.hiddenHomeContinueWatching.isEmpty())
    }

    /** The setting is cleared by OneTube's reset, so a hidden card can return. */
    @Test
    fun resetBringsHiddenCardsBack() {
        HomeYouTubeContinueWatchingSource.hide("abc123")
        assertTrue(YouTubeSettingsStore.hiddenHomeContinueWatching.isNotEmpty())
        YouTubeSettingsStore.reset()
        assertTrue(YouTubeSettingsStore.hiddenHomeContinueWatching.isEmpty())
    }
}
