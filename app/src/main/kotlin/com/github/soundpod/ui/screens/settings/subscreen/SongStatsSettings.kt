package com.github.soundpod.ui.screens.settings.subscreen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.database.dao.SongStatsDisplayItem
import com.github.soundpod.db
import com.github.soundpod.models.TimeOfDay
import com.github.soundpod.ui.components.common.SettingsCard
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

private const val TAB_SONGS = 0
private const val TAB_ARTISTS = 1
private const val TAB_ALBUMS = 2

private data class StatsGroup(
    val key: String,
    val title: String,
    val subtitleIdLabel: Int,
    val subtitleId: String?,
    val songs: List<SongStatsDisplayItem>,
    val totalPlayTimeMs: Long,
    val totalRepeats: Int,
)

@Composable
fun SongStatsSettingsContent() {
    val (colorPalette) = LocalAppearance.current
    val unknownArtist = stringResource(R.string.song_stats_unknown_artist)
    val unknownAlbum = stringResource(R.string.song_stats_unknown_album)
    val none = stringResource(R.string.song_stats_none)
    val items by remember {
        db.allSongStatsWithSong().distinctUntilChanged()
    }.collectAsState(initial = emptyList())

    var selectedTabIndex by rememberSaveable { mutableIntStateOf(TAB_SONGS) }
    var expandedKey by rememberSaveable { mutableStateOf<String?>(null) }

    val tabTitles = remember {
        listOf(
            R.string.songs,
            R.string.artists,
            R.string.albums,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(colorPalette.accent.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BarChart,
                            contentDescription = null,
                            tint = colorPalette.accent,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.no_song_stats_yet),
                        style = typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colorPalette.text
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.no_song_stats_description),
                        style = typography.bodyMedium,
                        color = colorPalette.text.copy(alpha = 0.6f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val totalTimeMs = remember(items) { items.sumOf { it.stats.totalPlayTimeMs } }
            val totalRepeats = remember(items) { items.sumOf { it.stats.repeatCount } }
            val artistGroups = remember(items, unknownArtist) {
                buildArtistGroups(items, unknownArtist)
            }
            val albumGroups = remember(items, unknownAlbum) {
                buildAlbumGroups(items, unknownAlbum)
            }

            // Hero Summary
            SettingsCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = formatPlayDuration(totalTimeMs),
                            style = typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = colorPalette.accent
                        )
                        Text(
                            text = stringResource(R.string.song_stats_total_time),
                            style = typography.labelMedium,
                            color = colorPalette.text.copy(alpha = 0.6f)
                        )
                    }

                    HorizontalDivider(color = colorPalette.text.copy(alpha = 0.08f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        SummaryPill(
                            value = items.size.toString(),
                            label = stringResource(R.string.song_stats_total_songs)
                        )
                        SummaryPill(
                            value = artistGroups.size.toString(),
                            label = stringResource(R.string.artists)
                        )
                        SummaryPill(
                            value = totalRepeats.toString(),
                            label = stringResource(R.string.song_stats_repeats_label)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabTitles.forEachIndexed { index, titleRes ->
                    val isSelected = selectedTabIndex == index
                    val contentColor =
                        if (isSelected) colorPalette.accent else colorPalette.text.copy(alpha = 0.65f)
                    val backgroundColor =
                        if (isSelected) colorPalette.accent.copy(alpha = 0.18f) else colorPalette.text.copy(
                            alpha = 0f
                        )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(50.dp))
                            .background(backgroundColor)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                selectedTabIndex = index
                                expandedKey = null
                            }
                            .height(34.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(id = titleRes),
                            style = typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = contentColor
                        )
                    }
                }
            }

            when (selectedTabIndex) {
                TAB_SONGS -> {
                    SettingsCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            items.forEachIndexed { index, item ->
                                val key = "song:${item.stats.songId}"
                                val isExpanded = expandedKey == key
                                SongRankRow(
                                    rank = index + 1,
                                    item = item,
                                    isExpanded = isExpanded,
                                    none = none,
                                    onToggle = {
                                        expandedKey = if (isExpanded) null else key
                                    }
                                )
                                if (index < items.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = colorPalette.text.copy(alpha = 0.07f)
                                    )
                                }
                            }
                        }
                    }
                }

                TAB_ARTISTS -> {
                    SettingsCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            artistGroups.forEachIndexed { index, group ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RankBadge(rank = index + 1)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = group.title,
                                        style = typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorPalette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.song_stats_songs_count,
                                            group.songs.size
                                        ),
                                        style = typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colorPalette.accent
                                    )
                                }
                                if (index < artistGroups.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = colorPalette.text.copy(alpha = 0.07f)
                                    )
                                }
                            }
                        }
                    }
                }

                TAB_ALBUMS -> {
                    SettingsCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            albumGroups.forEachIndexed { index, group ->
                                val key = "album:${group.key}"
                                val isExpanded = expandedKey == key
                                GroupRankRow(
                                    rank = index + 1,
                                    group = group,
                                    isExpanded = isExpanded,
                                    onToggle = {
                                        expandedKey = if (isExpanded) null else key
                                    }
                                )
                                if (index < albumGroups.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = colorPalette.text.copy(alpha = 0.07f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryPill(
    value: String,
    label: String,
) {
    val (colorPalette) = LocalAppearance.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colorPalette.text
        )
        Text(
            text = label,
            style = typography.labelSmall,
            color = colorPalette.text.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun RankBadge(rank: Int) {
    val (colorPalette) = LocalAppearance.current
    val isTopThree = rank <= 3
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                if (isTopThree) colorPalette.accent.copy(alpha = 0.16f)
                else colorPalette.text.copy(alpha = 0.07f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = rank.toString(),
            style = typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (isTopThree) colorPalette.accent else colorPalette.text.copy(alpha = 0.7f)
        )
    }
}

@Composable
private fun SongRankRow(
    rank: Int,
    item: SongStatsDisplayItem,
    isExpanded: Boolean,
    none: String,
    onToggle: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val stats = item.stats
    val title = item.title?.takeIf { it.isNotBlank() } ?: stats.songId
    val artist = (stats.artistName ?: item.artistsText)?.takeIf { it.isNotBlank() }
    val subtitle = buildList {
        if (artist != null) add(artist)
        stats.albumTitle?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" • ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RankBadge(rank = rank)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colorPalette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = typography.bodySmall,
                        color = colorPalette.text.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatPlayDuration(stats.totalPlayTimeMs),
                    style = typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = colorPalette.accent
                )
                if (stats.repeatCount > 0) {
                    Text(
                        text = "${stats.repeatCount}×",
                        style = typography.labelSmall,
                        color = colorPalette.text.copy(alpha = 0.55f)
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colorPalette.text.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            SongDetailsPanel(item = item, none = none, showArtistAndAlbum = true)
        }
    }
}

@Composable
private fun GroupRankRow(
    rank: Int,
    group: StatsGroup,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val songsCountText = stringResource(R.string.song_stats_songs_count, group.songs.size)
    val repeatsSummary = stringResource(R.string.song_stats_repeats, group.totalRepeats)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RankBadge(rank = rank)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.title,
                    style = typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colorPalette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$songsCountText • $repeatsSummary",
                    style = typography.bodySmall,
                    color = colorPalette.text.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = formatPlayDuration(group.totalPlayTimeMs),
                style = typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = colorPalette.accent
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colorPalette.text.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colorPalette.text.copy(alpha = 0.045f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val songsByRepeat = remember(group.songs) {
                    group.songs.sortedWith(
                        compareByDescending<SongStatsDisplayItem> { it.stats.repeatCount }
                            .thenByDescending { it.stats.totalPlayTimeMs }
                    )
                }
                songsByRepeat.forEachIndexed { songIndex, item ->
                    if (songIndex > 0) {
                        HorizontalDivider(color = colorPalette.text.copy(alpha = 0.08f))
                    }
                    val title = item.title?.takeIf { it.isNotBlank() } ?: item.stats.songId
                    val repeatCount = item.stats.repeatCount
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = title,
                            style = typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = colorPalette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        Text(
                            text = "${repeatCount}×",
                            style = typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (repeatCount > 0) colorPalette.accent
                            else colorPalette.text.copy(alpha = 0.45f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SongDetailsPanel(
    item: SongStatsDisplayItem,
    none: String,
    showArtistAndAlbum: Boolean,
) {
    val (colorPalette) = LocalAppearance.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colorPalette.text.copy(alpha = 0.045f))
            .padding(12.dp)
    ) {
        SongDetailsContent(
            item = item,
            none = none,
            showArtistAndAlbum = showArtistAndAlbum
        )
    }
}

@Composable
private fun SongDetailsContent(
    item: SongStatsDisplayItem,
    none: String,
    showArtistAndAlbum: Boolean,
) {
    val (colorPalette) = LocalAppearance.current
    val stats = item.stats
    val mostFrequentLabel = stats.mostFrequentTimeOfDay?.let { timeOfDayLabel(it) } ?: none

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            StatsDetailRow(
                label = stringResource(R.string.song_stats_song_id),
                value = stats.songId,
                monospace = true
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_play_time_label),
                value = "${formatPlayDuration(stats.totalPlayTimeMs)} (${stats.totalPlayTimeMs} ms)"
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_repeats_label),
                value = stats.repeatCount.toString()
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_skips_label),
                value = stats.skipCount.toString()
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_quick_skips_label),
                value = stats.quickSkipCount.toString()
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_most_frequent_label),
                value = mostFrequentLabel
            )
            if (showArtistAndAlbum) {
                StatsDetailRow(
                    label = stringResource(R.string.song_stats_artist_label),
                    value = (stats.artistName ?: item.artistsText)?.takeIf { it.isNotBlank() }
                        ?: none
                )
                StatsDetailRow(
                    label = stringResource(R.string.song_stats_artist_id_label),
                    value = stats.artistId?.takeIf { it.isNotBlank() } ?: none,
                    monospace = true
                )
                StatsDetailRow(
                    label = stringResource(R.string.song_stats_album_label),
                    value = stats.albumTitle?.takeIf { it.isNotBlank() } ?: none
                )
                StatsDetailRow(
                    label = stringResource(R.string.song_stats_album_id_label),
                    value = stats.albumId?.takeIf { it.isNotBlank() } ?: none,
                    monospace = true
                )
            } else {
                stats.albumTitle?.takeIf { it.isNotBlank() }?.let { albumTitle ->
                    StatsDetailRow(
                        label = stringResource(R.string.song_stats_album_label),
                        value = albumTitle
                    )
                }
            }
            StatsDetailRow(
                label = stringResource(R.string.song_stats_last_played_label),
                value = stats.lastPlayedAt?.let(::formatTimestamp) ?: none
            )
            StatsDetailRow(
                label = stringResource(R.string.song_stats_updated_at_label),
                value = formatTimestamp(stats.updatedAt)
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.song_stats_time_breakdown),
                style = typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colorPalette.text.copy(alpha = 0.55f)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TimeBucketChip(
                    label = stringResource(R.string.time_of_day_morning),
                    count = stats.morningPlays,
                    isHighlighted = stats.mostFrequentTimeOfDay == TimeOfDay.MORNING
                )
                TimeBucketChip(
                    label = stringResource(R.string.time_of_day_afternoon),
                    count = stats.afternoonPlays,
                    isHighlighted = stats.mostFrequentTimeOfDay == TimeOfDay.AFTERNOON
                )
                TimeBucketChip(
                    label = stringResource(R.string.time_of_day_evening),
                    count = stats.eveningPlays,
                    isHighlighted = stats.mostFrequentTimeOfDay == TimeOfDay.EVENING
                )
                TimeBucketChip(
                    label = stringResource(R.string.time_of_day_night),
                    count = stats.nightPlays,
                    isHighlighted = stats.mostFrequentTimeOfDay == TimeOfDay.NIGHT
                )
            }
        }
    }
}

private fun buildArtistGroups(
    items: List<SongStatsDisplayItem>,
    unknownArtist: String,
): List<StatsGroup> {
    val artistKeyByName = mutableMapOf<String, String>()
    val artistKeyByAlbumId = mutableMapOf<String, String>()
    val artistKeyByAlbumTitle = mutableMapOf<String, String>()

    // First pass: map known artist IDs (highest priority)
    items.forEach { item ->
        val artistId = item.stats.artistId?.takeIf { it.isNotBlank() } ?: return@forEach
        val idKey = "id:$artistId"
        val artistName = (item.stats.artistName ?: item.artistsText)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()
        val albumId = item.stats.albumId?.takeIf { it.isNotBlank() }
        val albumTitle = item.stats.albumTitle
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()

        if (artistName != null) artistKeyByName.putIfAbsent(artistName, idKey)
        if (albumId != null) artistKeyByAlbumId.putIfAbsent(albumId, idKey)
        if (albumTitle != null) artistKeyByAlbumTitle.putIfAbsent(albumTitle, idKey)
    }

    // Second pass: also map albums from songs that only have an artist name
    items.forEach { item ->
        val artistName = (item.stats.artistName ?: item.artistsText)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.lowercase() ?: return@forEach
        val resolvedKey = artistKeyByName[artistName] ?: "name:$artistName"
        val albumId = item.stats.albumId?.takeIf { it.isNotBlank() }
        val albumTitle = item.stats.albumTitle
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()

        if (albumId != null) artistKeyByAlbumId.putIfAbsent(albumId, resolvedKey)
        if (albumTitle != null) artistKeyByAlbumTitle.putIfAbsent(albumTitle, resolvedKey)
    }

    return items
        .groupBy { item ->
            val artistId = item.stats.artistId?.takeIf { it.isNotBlank() }
            val artistName = (item.stats.artistName ?: item.artistsText)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.lowercase()
            val albumId = item.stats.albumId?.takeIf { it.isNotBlank() }
            val albumTitle = item.stats.albumTitle
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.lowercase()

            when {
                artistId != null -> "id:$artistId"
                artistName != null && artistName in artistKeyByName ->
                    artistKeyByName.getValue(artistName)

                albumId != null && albumId in artistKeyByAlbumId ->
                    artistKeyByAlbumId.getValue(albumId)

                albumTitle != null && albumTitle in artistKeyByAlbumTitle ->
                    artistKeyByAlbumTitle.getValue(albumTitle)

                artistName != null -> "name:$artistName"
                albumId != null -> "albumId:$albumId"
                albumTitle != null -> "albumTitle:$albumTitle"
                else -> "unknown"
            }
        }
        .map { (key, groupItems) ->
            val sortedSongs = groupItems.sortedByDescending { it.stats.totalPlayTimeMs }
            val displayName = sortedSongs
                .firstNotNullOfOrNull {
                    (it.stats.artistName ?: it.artistsText)?.takeIf(String::isNotBlank)
                }
                ?: sortedSongs.firstNotNullOfOrNull {
                    it.stats.albumTitle?.takeIf(String::isNotBlank)
                }
                ?: unknownArtist
            val artistId = sortedSongs
                .firstNotNullOfOrNull { it.stats.artistId?.takeIf(String::isNotBlank) }
            StatsGroup(
                key = key,
                title = displayName,
                subtitleIdLabel = R.string.song_stats_artist_id_label,
                subtitleId = artistId,
                songs = sortedSongs,
                totalPlayTimeMs = sortedSongs.sumOf { it.stats.totalPlayTimeMs },
                totalRepeats = sortedSongs.sumOf { it.stats.repeatCount },
            )
        }
        .sortedByDescending { it.totalPlayTimeMs }
}

private fun buildAlbumGroups(
    items: List<SongStatsDisplayItem>,
    unknownAlbum: String,
): List<StatsGroup> {
    val albumKeyByTitle = mutableMapOf<String, String>()
    items.forEach { item ->
        val albumId = item.stats.albumId?.takeIf { it.isNotBlank() } ?: return@forEach
        val albumTitle = item.stats.albumTitle
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()
        if (albumTitle != null) albumKeyByTitle.putIfAbsent(albumTitle, "id:$albumId")
    }

    return items
        .groupBy { item ->
            val albumId = item.stats.albumId?.takeIf { it.isNotBlank() }
            val albumTitle = item.stats.albumTitle
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.lowercase()

            when {
                albumId != null -> "id:$albumId"
                albumTitle != null -> albumKeyByTitle[albumTitle] ?: "title:$albumTitle"
                else -> "unknown"
            }
        }
        .map { (key, groupItems) ->
            val sortedSongs = groupItems.sortedByDescending { it.stats.totalPlayTimeMs }
            val displayName = sortedSongs
                .firstNotNullOfOrNull { it.stats.albumTitle?.takeIf(String::isNotBlank) }
                ?: unknownAlbum
            val albumId = sortedSongs
                .firstNotNullOfOrNull { it.stats.albumId?.takeIf(String::isNotBlank) }
            StatsGroup(
                key = key,
                title = displayName,
                subtitleIdLabel = R.string.song_stats_album_id_label,
                subtitleId = albumId,
                songs = sortedSongs,
                totalPlayTimeMs = sortedSongs.sumOf { it.stats.totalPlayTimeMs },
                totalRepeats = sortedSongs.sumOf { it.stats.repeatCount },
            )
        }
        .sortedByDescending { it.totalPlayTimeMs }
}

@Composable
private fun StatsDetailRow(
    label: String,
    value: String,
    highlightValue: Boolean = false,
    monospace: Boolean = false,
) {
    val (colorPalette) = LocalAppearance.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = typography.labelSmall,
            color = colorPalette.text.copy(alpha = 0.6f),
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = typography.labelSmall,
            fontWeight = if (highlightValue) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            color = if (highlightValue) colorPalette.accent else colorPalette.text,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun TimeBucketChip(
    label: String,
    count: Int,
    isHighlighted: Boolean,
) {
    val (colorPalette) = LocalAppearance.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isHighlighted) colorPalette.accent.copy(alpha = 0.14f)
                else colorPalette.text.copy(alpha = 0.04f)
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = count.toString(),
            style = typography.labelLarge,
            fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Medium,
            color = if (isHighlighted) colorPalette.accent else colorPalette.text
        )
        Text(
            text = label,
            style = typography.labelSmall,
            color = colorPalette.text.copy(alpha = 0.6f)
        )
    }
}

@Composable
private fun timeOfDayLabel(timeOfDay: TimeOfDay): String = when (timeOfDay) {
    TimeOfDay.MORNING -> stringResource(R.string.time_of_day_morning)
    TimeOfDay.AFTERNOON -> stringResource(R.string.time_of_day_afternoon)
    TimeOfDay.EVENING -> stringResource(R.string.time_of_day_evening)
    TimeOfDay.NIGHT -> stringResource(R.string.time_of_day_night)
}

private fun formatPlayDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0s"
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(durationMs)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

private fun formatTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return "—"
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(timestampMs))
}
