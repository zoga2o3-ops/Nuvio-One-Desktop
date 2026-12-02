package com.nuvio.app.features.iptv

/**
 * Lookup helpers over a channel's programme list.
 *
 * `IptvGuide.programs` holds one list per channel, sorted by `startMs` — `XmltvGuideParser`
 * guarantees that ordering — so these can binary search instead of scanning. That matters
 * because the EPG grid resolves the live programme for every visible row on every one-second
 * tick, where a linear scan over a full day of programming is no longer free.
 *
 * Programmes are contiguous in practice but not guaranteed to be, so a lookup that lands in a
 * gap must return null rather than the nearest neighbour.
 */
internal fun List<EpgProgram>.programAt(ms: Long): EpgProgram? {
    if (isEmpty()) return null
    // Last programme starting at or before `ms`.
    var low = 0
    var high = size - 1
    var found = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (this[mid].startMs <= ms) {
            found = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    val candidate = getOrNull(found) ?: return null
    return candidate.takeIf { ms < it.stopMs }
}

/** The next programme starting after [ms], skipping any that is already showing. */
internal fun List<EpgProgram>.programAfter(ms: Long): EpgProgram? {
    if (isEmpty()) return null
    // First programme starting strictly after `ms`.
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid].startMs <= ms) low = mid + 1 else high = mid
    }
    return getOrNull(low)
}

/**
 * A programme only becomes suitable for tap-to-start when it has already begun: the source is
 * an archive entry the provider may or may not still hold.
 */
internal fun List<EpgProgram>.programBefore(ms: Long): EpgProgram? {
    if (isEmpty()) return null
    var low = 0
    var high = size - 1
    var found = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (this[mid].startMs < ms) {
            found = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return getOrNull(found)
}
