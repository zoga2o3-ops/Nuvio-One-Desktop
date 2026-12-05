package com.nuvio.app.features.iptv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The record/remind plans behind the Calendar.
 *
 * The Calendar is a section of its own, away from the Live TV screen, so the plan list lives
 * here rather than inside either screen: both read the same state and both write through
 * [toggle], and the change is persisted at once so the other screen sees it on its next read.
 */
internal object IptvCalendarPlans {
    var plans by mutableStateOf(IptvCalendarStore.loadPlans())
        private set

    val reminderIds: Set<String>
        get() = plans.filter { it.kind == IptvCalendarPlan.REMIND }.mapTo(mutableSetOf()) { it.id }

    val recordingIds: Set<String>
        get() = plans.filter { it.kind == IptvCalendarPlan.RECORD }.mapTo(mutableSetOf()) { it.id }

    fun reload() {
        plans = IptvCalendarStore.loadPlans()
    }

    fun isReminder(id: String): Boolean = plans.any { it.id == id && it.kind == IptvCalendarPlan.REMIND }

    fun isRecording(id: String): Boolean = plans.any { it.id == id && it.kind == IptvCalendarPlan.RECORD }

    /**
     * Adds, removes or replaces the plan for an airing, then saves.
     *
     * Clicking the button that is already set clears it; clicking the other one turns the plan
     * into that kind rather than leaving two plans for the same airing.
     */
    fun toggle(entry: IptvCalendarEntry, kind: String, channel: LiveChannel?) {
        val existing = plans.firstOrNull { it.id == entry.id }
        val previous = plans
        val next = when {
            existing == null -> {
                if (channel == null) return
                plans + IptvCalendarPlan(
                    id = entry.id,
                    kind = kind,
                    channelKey = entry.channelKey,
                    channelName = entry.channelName,
                    title = entry.title,
                    startMs = entry.startMs,
                    stopMs = entry.stopMs,
                    sourceUrl = channel.url,
                    headers = channel.headers,
                    addedAtMs = System.currentTimeMillis(),
                )
            }
            existing.kind == kind -> plans - existing
            else -> plans.map { plan -> if (plan.id == existing.id) plan.copy(kind = kind) else plan }
        }
        plans = next
        IptvCalendarStore.savePlans(next)
        // Warn when a recording is newly booked and overlaps one already scheduled.
        val added = next.firstOrNull { it.id == entry.id }
        if (added != null && added.kind == IptvCalendarPlan.RECORD && existing?.kind != IptvCalendarPlan.RECORD) {
            IptvRecordScheduling.conflictNotice(listOf(added), previous)?.let {
                IptvCalendarScheduler.showNotice(it)
            }
        }
    }

    fun remove(id: String) {
        val next = plans.filterNot { it.id == id }
        plans = next
        IptvCalendarStore.savePlans(next)
    }
}
