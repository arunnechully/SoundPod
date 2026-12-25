package com.github.soundpod.ui.screens.playlist

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.db
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.ShimmerHost
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.ui.screens.favorites.NewScreenHeader
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning

@ExperimentalAnimationApi
@UnstableApi
@Composable
fun OnlinePlaylistSongs(
    headerHeightDp: Dp,
    headerTitle: String,
    headerSubtitle: String?,
    thumbnailUrl: String?,
    thumbnailCacheKey: String?,
    playlistPage: Innertube.PlaylistOrAlbumPage?,
    isLoading: Boolean = false,
    isLoadingMore: Boolean = false,
    thumbSizePx: Int,
    listState: LazyListState,
    onLoadMore: () -> Unit = {},
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val dividerColor = remember(colorPalette.text) { colorPalette.text.copy(alpha = 0.22f) }

    val blacklistedSongIds by remember { db.blacklistedSongIds() }.collectAsState(initial = emptyList())
    val blacklistedSet = remember(blacklistedSongIds) { blacklistedSongIds.toSet() }

    val songs = remember(playlistPage, blacklistedSet) {
        (playlistPage?.songsPage?.items ?: emptyList()).filterNot { it.key in blacklistedSet }
    }
    val mediaItems = remember(songs) { songs.map(Innertube.SongItem::asMediaItem) }
    val songIds = remember(songs) { songs.map { it.key } }
    val totalDurationSeconds = remember(songs) {
        songs.sumOf { parseDurationSeconds(it.durationText) }
    }
    val continuation = playlistPage?.songsPage?.continuation

    val allSongsDownloaded = rememberAllSongsDownloaded(songIds)
    val (currentMediaId, isPlayerPlaying) = rememberCurrentPlayingState()

    LaunchedEffect(playlistPage) {
        mediaItems.take(5).let { items ->
            binder?.preCacheManager?.preCache(items)
        }
    }

    val openSongMenu: (MediaItem) -> Unit = { mediaItem ->
        menuState.display {
            NonQueuedMediaItemMenu(
                onDismiss = menuState::hide,
                mediaItem = mediaItem,
                onGoToAlbum = onGoToAlbum,
                onGoToArtist = onGoToArtist,
            )
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 28.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(
            key = "header",
            contentType = "header",
        ) {
            NewScreenHeader(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                headerSubtitle = headerSubtitle,
                headerSummary = playlistSummaryText(
                    songCount = songs.size,
                    totalDurationSeconds = totalDurationSeconds,
                ),
                thumbnailUrl = thumbnailUrl,
                thumbnailCacheKey = thumbnailCacheKey,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (songs.isNotEmpty()) {
            item(
                key = "actions_row",
                contentType = "actions",
            ) {
                PlaylistActionsRow(
                    allSongsDownloaded = allSongsDownloaded,
                    dividerColor = dividerColor,
                    onShuffle = {
                        if (mediaItems.isNotEmpty()) {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(mediaItems.shuffled())
                        }
                    },
                    onPlay = {
                        if (mediaItems.isNotEmpty()) {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(mediaItems)
                        }
                    },
                    onDownload = {
                        val downloadManager = binder?.downloadManager
                        if (downloadManager != null) {
                            mediaItems.forEach { item ->
                                if (!downloadManager.isDownloaded(item.mediaId)) {
                                    downloadManager.download(item)
                                }
                            }
                        }
                    },
                )
            }
        }

        itemsIndexed(
            items = songs,
            key = { index, song -> "${song.key}_$index" },
            contentType = { _, _ -> "song" },
        ) { index, song ->
            if (index >= songs.size - 5 && continuation != null && !isLoadingMore) {
                LaunchedEffect(index, continuation) {
                    onLoadMore()
                }
            }

            val mediaItem = mediaItems[index]
            val subtitle = remember(song.authors) {
                song.authors
                    ?.mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
                    ?.joinToString(", ")
                    .orEmpty()
            }

            Column(modifier = Modifier.animateItem()) {
                PlaylistTrackRow(
                    songId = song.key,
                    title = song.info?.name.orEmpty(),
                    subtitle = subtitle,
                    thumbnailUrl = song.thumbnail?.url,
                    thumbSizePx = thumbSizePx,
                    isPlaying = isPlayerPlaying && currentMediaId == song.key,
                    onClick = {
                        binder?.stopRadio()
                        binder?.player?.forcePlayAtIndex(mediaItems, index)
                    },
                    onLongClick = { openSongMenu(mediaItem) },
                    onMoreClick = { openSongMenu(mediaItem) },
                )
                if (index < songs.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                        thickness = 0.8.dp,
                        color = dividerColor,
                    )
                }
            }
        }

        if (isLoading || playlistPage == null) {
            item(key = "loading") {
                ShimmerHost {
                    repeat(8) {
                        ListItemPlaceholder()
                    }
                }
            }
        } else if (isLoadingMore) {
            item(key = "loading_more") {
                ShimmerHost {
                    repeat(3) {
                        ListItemPlaceholder()
                    }
                }
            }
        }
    }
}
