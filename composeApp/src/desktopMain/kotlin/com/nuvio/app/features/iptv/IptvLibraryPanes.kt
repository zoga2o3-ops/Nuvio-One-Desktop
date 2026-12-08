package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage
import java.nio.file.Path
import java.util.Locale

/** The episode list of one series, grouped by season. */
@Composable
internal fun IptvSeriesEpisodesPane(
    series: VodItem,
    loading: Boolean,
    onBack: () -> Unit,
    onPlayEpisode: (VodEpisode) -> Unit,
) {
    val seasons = remember(series.key, series.episodes) {
        series.episodes.groupBy { it.season }.toSortedMap()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back", fontSize = 12.sp, color = IptvDim) }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(series.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(
                    when {
                        loading -> "Loading episodes…"
                        series.episodes.isEmpty() -> "No episodes listed for this series"
                        else -> series.group
                    },
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
            }
            Text("${series.episodes.size}", fontSize = 12.sp, color = IptvDim)
        }
        Spacer(Modifier.height(14.dp))

        if (series.episodes.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(IptvPanel)
                    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = IptvDim, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text(
                    if (loading) "Fetching the episode list from your provider…"
                    else "This series has no episode list. Movies in your playlist open directly.",
                    fontSize = 12.5.sp,
                    color = IptvMuted,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                seasons.forEach { (season, episodes) ->
                    item(key = "season-$season") {
                        Text(
                            "Season $season",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = IptvMuted,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                    }
                    items(episodes, key = { "${it.season}-${it.number}-${it.url}" }) { episode ->
                        EpisodeRow(episode = episode, onClick = { onPlayEpisode(episode) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: VodEpisode, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(IptvPanel)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).background(IptvRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = IptvMuted, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            "${episode.number}. ${episode.title}",
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        episode.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
            Text(formatVodDuration(seconds.toLong()), fontSize = 10.5.sp, color = IptvDim)
        }
    }
}

/**
 * How a movie or series page is ordered and whether duplicates are merged (the TV's On Demand settings,
 * vod_default_sort and vod_merge_duplicates). Desktop keeps no release years, ratings or added dates, so
 * the TV's Newest, Oldest, Recently Added and Highest Rated orders are not offered here.
 */
internal object IptvVodOrder {
    /** The sort orders the desktop can show, as (saved value, label). */
    val sortChoices: List<Pair<String, String>> = listOf(
        "DEFAULT" to "Provider's order",
        "NAME_AZ" to "A–Z",
        "NAME_ZA" to "Z–A",
        "SHUFFLE" to "Shuffle",
    )

    fun label(sort: String): String = sortChoices.firstOrNull { it.first == sort }?.second ?: sortChoices.first().second

    /** The items in the order the page shows them. Merging keeps the first copy of each title. */
    fun arrange(items: List<VodItem>, sort: String, merge: Boolean): List<VodItem> {
        val merged = if (merge) items.distinctBy { titleKey(it.name) } else items
        return when (sort) {
            "NAME_AZ" -> merged.sortedBy { it.name.lowercase(Locale.ROOT) }
            "NAME_ZA" -> merged.sortedByDescending { it.name.lowercase(Locale.ROOT) }
            "SHUFFLE" -> merged.shuffled()
            else -> merged
        }
    }

    /** A title as duplicates are matched: letters and digits only, in lower case. */
    internal fun titleKey(name: String): String = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}

/** Movies and Series pages: a poster grid over the playlist's on-demand entries. */
@Composable
internal fun IptvVodGridPane(
    title: String,
    subtitle: String,
    movies: List<VodItem>,
    emptyMessage: String,
    onPlay: (VodItem) -> Unit,
    sort: String = "DEFAULT",
    merge: Boolean = false,
) {
    val shown = remember(movies, sort, merge) { IptvVodOrder.arrange(movies, sort, merge) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(subtitle, fontSize = 11.5.sp, color = IptvDim)
            }
            Text("${shown.size}", fontSize = 12.sp, color = IptvDim)
        }
        Spacer(Modifier.height(14.dp))

        if (shown.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(IptvPanel)
                    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Filled.VideoLibrary,
                    contentDescription = null,
                    tint = IptvDim,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(emptyMessage, fontSize = 12.5.sp, color = IptvMuted)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(168.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown, key = { it.key }) { movie ->
                    VodCard(movie = movie, onClick = { onPlay(movie) })
                }
            }
        }
    }
}

@Composable
private fun VodCard(movie: VodItem, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .background(vodTileColor(movie.name)),
        ) {
            Text(
                vodInitials(movie.name),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                modifier = Modifier.align(Alignment.Center),
            )
            movie.logo?.takeIf { it.isNotBlank() }?.let { url ->
                NuvioAsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier.fillMaxWidth().height(48.dp).align(Alignment.BottomCenter)
                    .background(Color(0xCC0B0B0F)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    movie.group,
                    fontSize = 9.5.sp,
                    color = IptvMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            movie.durationSeconds?.takeIf { it > 0 }?.let { duration ->
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        formatVodDuration(duration.toLong()),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            movie.name,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = IptvMuted,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
    )
}

internal fun formatVodDuration(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun vodInitials(name: String): String {
    val words = name.split(' ', '-', ':', '|', '/').filter { it.isNotBlank() }
    return if (words.size >= 2) {
        "${words[0].first()}${words[1].first()}".uppercase(Locale.US)
    } else {
        name.trim().take(2).uppercase(Locale.US)
    }
}

private fun vodTileColor(name: String): Color {
    val palette = listOf(
        Color(0xFF4A1F2A), Color(0xFF1F2A4A), Color(0xFF1F4A3D), Color(0xFF3D1F4A),
        Color(0xFF4A3A1F), Color(0xFF1F3D4A), Color(0xFF2F4A1F), Color(0xFF4A281F),
    )
    return palette[(name.hashCode() and 0x7fffffff) % palette.size]
}
