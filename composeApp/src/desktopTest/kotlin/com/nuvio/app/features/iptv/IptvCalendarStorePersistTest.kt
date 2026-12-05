package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IptvCalendarStorePersistTest {
    @Test
    fun `a scheduled recording is written to calendar json and reads back`() {
        val dir = Files.createTempDirectory("nuvio-calendar-persist-")
        val previous = System.getProperty("nuvio.iptv.storageDir")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
        try {
            val now = System.currentTimeMillis()
            val plan = IptvCalendarPlan(
                id = "record:src:ch|${now + 3_600_000}",
                kind = IptvCalendarPlan.RECORD,
                channelKey = "src:ch",
                channelName = "Channel",
                title = "AccuWeather All Night",
                startMs = now + 3_600_000,
                stopMs = now + 7_200_000,
                sourceUrl = "http://example.test/stream",
            )
            IptvCalendarStore.savePlans(listOf(plan))

            assertTrue(Files.isRegularFile(dir.resolve("calendar.json")), "calendar.json was not written")
            assertEquals(listOf(plan.id), IptvCalendarStore.loadPlans().map { it.id })
        } finally {
            if (previous == null) System.clearProperty("nuvio.iptv.storageDir")
            else System.setProperty("nuvio.iptv.storageDir", previous)
        }
    }
}
