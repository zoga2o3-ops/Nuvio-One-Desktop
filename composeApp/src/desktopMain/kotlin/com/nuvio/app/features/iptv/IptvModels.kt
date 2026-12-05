package com.nuvio.app.features.iptv

import kotlinx.serialization.Serializable

/** Progress for a playlist refresh, surfaced while sources and guides load. */
internal data class IptvLoadProgress(
    val title: String,
    val detail: String,
    val sourceIndex: Int,
    val sourceCount: Int,
    val channels: Int,
    val movies: Int,
    val fraction: Float,
)

/** Mac adaptation of the Nuvio + IPTV Live TV data model (GPL-3.0). */
@Serializable
data class CatchupInfo(
    val type: String,
    val source: String?,
    val days: Int,
    val correctionHours: Double = 0.0,
)

@Serializable
data class DrmInfo(
    val scheme: String,
    val license: String,
    val licenseHeaders: Map<String, String> = emptyMap(),
    val manifestType: String? = null,
)

/** Pseudo header that carries a ClearKey key to the Windows player. Never sent as an HTTP header. */
internal const val CencKeyHeader = "X-Nuvio-Cenc-Key"

/**
 * The headers to give the player for a channel or movie. Only on Windows, and only for ClearKey,
 * the first key is added as [CencKeyHeader]; the Windows player turns it into an ffmpeg option.
 * Every other platform and DRM type gets the headers unchanged.
 */
internal fun playbackHeaders(headers: Map<String, String>, drm: DrmInfo?): Map<String, String> {
    if (drm?.scheme != "clearkey") return headers
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return headers
    val key = drm.license.substringBefore(',').substringAfter(':', "").trim()
    if (key.isBlank()) return headers
    return headers + (CencKeyHeader to key)
}

@Serializable
data class IptvSource(
    val id: String,
    val name: String,
    val url: String,
    val epgUrl: String = "",
    val kind: String = "m3u",
    val username: String = "",
    val password: String = "",
    /** For kind "addon": the addon catalog this source reads (url is the addon's manifest URL). */
    val catalogId: String = "",
    val catalogType: String = "",
    /**
     * Off = kept but not loaded, as the TV app keeps a switched-off add-on list (its playlist stays with
     * the enabled flag off). Only add-on lists are switched off this way; every other source is on.
     */
    val enabled: Boolean = true,
    /**
     * When [enabled] last changed (epoch ms; 0 = never, or saved before this existed). Synced as the
     * playlist's "enabledAt"; the most recent on/off change wins across devices.
     */
    val enabledAt: Long = 0L,
)

@Serializable
data class LiveChannel(
    val key: String,
    val sourceId: String,
    val sourceName: String,
    val name: String,
    val tvgId: String?,
    val tvgName: String?,
    val logo: String?,
    val group: String,
    val number: Int,
    val url: String,
    val headers: Map<String, String>,
    val catchup: CatchupInfo?,
    val drm: DrmInfo?,
    /**
     * 4K, FHD, HD or SD read from the raw name before "Words to take off" strips it. Kept here so a
     * cleaned name can't hide the badge. Null on older cached guides, which fall back to the name.
     */
    val quality: String? = null,
    /** Set for channels from an installed addon catalog: their stream is looked up when opened. */
    val addonManifestUrl: String? = null,
    val addonType: String? = null,
    val addonItemId: String? = null,
)

/** A movie or series episode listed in an M3U playlist, or a title from the Xtream VOD API. */
@Serializable
data class VodItem(
    val key: String,
    val sourceId: String,
    val sourceName: String,
    val name: String,
    val logo: String?,
    val group: String,
    val number: Int,
    val url: String,
    val headers: Map<String, String>,
    val drm: DrmInfo?,
    val durationSeconds: Int? = null,
    /**
     * Movies and series are separate catalogues on both the M3U and Xtream paths. Playlists
     * written before this field existed carry movies only, which is what [VodKind.MOVIE] means.
     */
    val kind: VodKind = VodKind.MOVIE,
    /** Xtream's `series_id`; blank for M3U entries and movies. */
    val seriesId: String = "",
    /** Episodes already fetched for a series, or empty when they still have to be asked for. */
    val episodes: List<VodEpisode> = emptyList(),
)

/** Which on-demand catalogue a [VodItem] belongs to. */
@Serializable
enum class VodKind { MOVIE, SERIES }

/** One episode of a series, as returned by Xtream's `get_series_info`. */
@Serializable
data class VodEpisode(
    val season: Int,
    val number: Int,
    val title: String,
    val url: String,
    val durationSeconds: Int? = null,
)

@Serializable
data class EpgProgram(
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val description: String? = null,
) {
    fun isLive(nowMs: Long): Boolean = nowMs in startMs until stopMs
}

@Serializable
data class IptvGuide(
    val channels: List<LiveChannel> = emptyList(),
    val programs: Map<String, List<EpgProgram>> = emptyMap(),
    val errors: List<String> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    /**
     * Guide channel id -> its display names, kept so a channel can be pointed at one of them by
     * hand. Only ids that carry programmes are listed.
     */
    val guideChannelNames: Map<String, List<String>> = emptyMap(),
)
