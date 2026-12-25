package com.github.soundpod.ui.screens.playlist

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.media3.common.util.UnstableApi
import com.github.innertube.Innertube
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.db
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.ShimmerHost
import com.github.soundpod.ui.components.common.CommonSongItem
import com.github.soundpod.ui.components.common.CommonSongList
import com.github.soundpod.ui.components.common.parseDurationSeconds
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.utils.asMediaItem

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
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current

    val blacklistedSongIds by remember { db.blacklistedSongIds() }.collectAsState(initial = emptyList())
    val blacklistedSet = remember(blacklistedSongIds) { blacklistedSongIds.toSet() }

    val items = remember(playlistPage, blacklistedSet) {
        (playlistPage?.songsPage?.items ?: emptyList())
            .filterNot { it.key in blacklistedSet }
            .mapIndexed { index, song ->
                CommonSongItem(
                    id = song.key,
                    key = "${song.key}_$index",
                    title = song.info?.name.orEmpty(),
                    subtitle = song.authors
                        ?.asSequence()
                        ?.mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
                        ?.joinToString(", ")
                        .orEmpty(),
                    thumbnailUrl = song.thumbnail?.url,
                    mediaItem = song.asMediaItem,
                    durationSeconds = parseDurationSeconds(song.durationText),
                )
            }
    }
    val continuation = playlistPage?.songsPage?.continuation

    LaunchedEffect(playlistPage) {
        items.take(5).map(CommonSongItem::mediaItem).let { mediaItems ->
            binder?.preCacheManager?.preCache(mediaItems)
        }
    }

    val openSongMenu: (Int, CommonSongItem) -> Unit = { _, item ->
        menuState.display {
            NonQueuedMediaItemMenu(
                onDismiss = menuState::hide,
                mediaItem = item.mediaItem,
                onGoToAlbum = onGoToAlbum,
                onGoToArtist = onGoToArtist,
            )
        }
    }

    CommonSongList(
        headerHeightDp = headerHeightDp,
        headerTitle = headerTitle,
        headerSubtitle = headerSubtitle,
        thumbnailUrl = thumbnailUrl,
        thumbnailCacheKey = thumbnailCacheKey,
        items = items,
        thumbSizePx = thumbSizePx,
        listState = listState,
        onItemLongClick = openSongMenu,
        onItemMoreClick = openSongMenu,
        onLoadMore = if ((continuation != null) && !isLoadingMore) onLoadMore else null,
        footerContent = {
            if (isLoading || (playlistPage == null)) {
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
        },
    )
}
