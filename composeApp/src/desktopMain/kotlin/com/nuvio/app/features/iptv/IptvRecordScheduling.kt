package com.nuvio.app.features.iptv

/**
 * Turning a programme into a recording plan.
 *
 * "Record once" schedules the single airing. "Record series" also schedules every later airing of
 * the same programme title on the same channel that the guide currently knows about, which is what
 * the menu wording promises. Both go through [IptvCalendarStore] so [IptvCalendarScheduler] fires
 * them when they start, rather than this being a menu that records nothing.
 *
 * Kept separate from the UI so the selection rules can be tested without Compose.
 */
internal object IptvRecordScheduling {

    /** A plan is identified by the airing, so scheduling twice is harmless. */
    internal fun planId(channelKey: String, startMs: Long): String = "record:$channelKey|$startMs"

    /**
     * The plans "Record series" should create for [episode] on [channel].
     *
     * Everything with the same title and channel that has not started yet, including the episode
     * itself. Episodes already in the past are skipped: they cannot be recorded.
     */
    internal fun seriesPlans(
        channel: LiveChannel,
        episode: EpgProgram,
        upcoming: List<EpgProgram>,
        now: Long,
        addedAtMs: Long = System.currentTimeMillis(),
    ): List<IptvCalendarPlan> {
        val title = episode.title.trim()
        val candidates = buildList {
            add(episode)
            // Only later airings, and only once, in case the guide repeats an entry.
            addAll(upcoming.filter { it.startMs > episode.startMs })
        }
        return candidates
            .filter { it.stopMs > now }
            .filter { it.title.trim().equals(title, ignoreCase = true) }
            .distinctBy { it.startMs }
            .map { program ->
                IptvCalendarPlan(
                    id = planId(channel.key, program.startMs),
                    kind = IptvCalendarPlan.RECORD,
                    channelKey = channel.key,
                    channelName = channel.name,
                    title = program.title,
                    startMs = program.startMs,
                    stopMs = program.stopMs,
                    sourceUrl = channel.url,
                    headers = channel.headers,
                    addedAtMs = addedAtMs,
                )
            }
    }

    /** The single plan for one airing. */
    internal fun oncePlan(
        channel: LiveChannel,
        episode: EpgProgram,
        addedAtMs: Long = System.currentTimeMillis(),
    ): IptvCalendarPlan = IptvCalendarPlan(
        id = planId(channel.key, episode.startMs),
        kind = IptvCalendarPlan.RECORD,
        channelKey = channel.key,
        channelName = channel.name,
        title = episode.title,
        startMs = episode.startMs,
        stopMs = episode.stopMs,
        sourceUrl = channel.url,
        headers = channel.headers,
        addedAtMs = addedAtMs,
    )

    /**
     * Adds [plans] to the scheduled set, keeping one entry per airing.
     *
     * The app-level observable list is refreshed afterwards so anything watching it - the Coming Up
     * dots - updates immediately rather than on the next screen read.
     */
    internal fun save(
        plans: List<IptvCalendarPlan>,
        store: IptvCalendarStoreLike = DefaultCalendarStore,
    ) {
        val before = store.load()
        val merged = (before + plans).distinctBy { it.id }
        store.save(merged)
        if (store === DefaultCalendarStore) {
            IptvCalendarPlans.reload()
            conflictNotice(plans, before)?.let { IptvCalendarScheduler.showNotice(it) }
        }
    }

    /**
     * The scheduled recordings that share airtime with [plan]. Only one recording can run at a time,
     * so a booking that overlaps an existing one is worth warning about when it is made.
     */
    internal fun overlapsWith(plan: IptvCalendarPlan, existing: List<IptvCalendarPlan>): List<IptvCalendarPlan> =
        existing.filter {
            it.kind == IptvCalendarPlan.RECORD &&
                it.id != plan.id &&
                it.startMs < plan.stopMs &&
                plan.startMs < it.stopMs
        }

    /** A one-line warning for new bookings that overlap [existing], or null when they are clear. */
    internal fun conflictNotice(
        plans: List<IptvCalendarPlan>,
        existing: List<IptvCalendarPlan>,
    ): String? {
        val titles = plans
            .flatMap { overlapsWith(it, existing) }
            .map { it.title }
            .distinct()
        if (titles.isEmpty()) return null
        val shown = titles.take(2).joinToString(" and ") { "\"$it\"" }
        val more = if (titles.size > 2) " and ${titles.size - 2} more" else ""
        return "Overlaps with $shown$more. Only one recording can run at a time."
    }

    /**
     * Schedules one airing, or removes its plan if it already has one.
     *
     * Used by the schedule list, where the control both adds and cancels. Returns whether a plan
     * now exists, so the caller can say what happened.
     */
    internal fun toggleOnce(
        channel: LiveChannel,
        episode: EpgProgram,
        store: IptvCalendarStoreLike = DefaultCalendarStore,
    ): Boolean {
        val id = planId(channel.key, episode.startMs)
        val existing = store.load()
        val already = existing.any { it.id == id }
        val plan = oncePlan(channel, episode)
        val next = if (already) {
            existing.filterNot { it.id == id }
        } else {
            (existing + plan).distinctBy { it.id }
        }
        store.save(next)
        if (store === DefaultCalendarStore) {
            IptvCalendarPlans.reload()
            if (!already) conflictNotice(listOf(plan), existing)?.let { IptvCalendarScheduler.showNotice(it) }
        }
        return !already
    }

    /**
     * Schedules every future airing of [episode]'s title, replacing any single-airing plan for it
     * so the list does not end up with two rows for the same showing.
     */
    internal fun scheduleSeries(
        channel: LiveChannel,
        episode: EpgProgram,
        upcoming: List<EpgProgram>,
        now: Long,
        store: IptvCalendarStoreLike = DefaultCalendarStore,
    ): Int {
        val plans = seriesPlans(channel, episode, upcoming, now)
        val ids = plans.map { it.id }.toSet()
        val before = store.load()
        val merged = (before.filterNot { it.id in ids } + plans).distinctBy { it.id }
        store.save(merged)
        if (store === DefaultCalendarStore) {
            IptvCalendarPlans.reload()
            conflictNotice(plans, before.filterNot { it.id in ids })?.let { IptvCalendarScheduler.showNotice(it) }
        }
        return plans.size
    }

    /** Whether this airing already has a plan, so the UI can say so. */
    internal fun isScheduled(
        channelKey: String,
        startMs: Long,
        store: IptvCalendarStoreLike = DefaultCalendarStore,
    ): Boolean = store.load().any { it.id == planId(channelKey, startMs) }
}

/** Seam so the scheduling rules can be exercised without touching the real file. */
internal interface IptvCalendarStoreLike {
    fun load(): List<IptvCalendarPlan>
    fun save(plans: List<IptvCalendarPlan>)
}

private object DefaultCalendarStore : IptvCalendarStoreLike {
    override fun load(): List<IptvCalendarPlan> = IptvCalendarStore.loadPlans()
    override fun save(plans: List<IptvCalendarPlan>) = IptvCalendarStore.savePlans(plans)
}
