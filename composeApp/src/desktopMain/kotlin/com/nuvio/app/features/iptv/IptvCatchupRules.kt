package com.nuvio.app.features.iptv

/** Catch-up rules shared by the Live TV grid, the guide and the info panel. */
internal object IptvCatchup {
    private const val HourMs = 60L * 60 * 1000

    /** Whether the programme that starts at [startMs] can be replayed now, under the settings. */
    fun canReplay(catchup: CatchupInfo?, startMs: Long, nowMs: Long, settings: IptvSettings): Boolean {
        if (!settings.catchupEnabled) return false
        val limit = settings.catchupHistoryHours
        if (limit > 0 && nowMs - startMs > limit * HourMs) return false
        return CatchupUrlBuilder.isAvailable(catchup, startMs, nowMs)
    }

    /** The history choices in the settings: hours back (0 = the whole archive) and their labels. */
    val historyChoices: List<Pair<Int, String>> = listOf(
        0 to "Whole archive",
        24 to "1 day",
        72 to "3 days",
        168 to "7 days",
    )
}
