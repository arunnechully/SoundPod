package com.github.soundpod.ui.screens.playlist

import androidx.annotation.OptIn
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.Song
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.common.CommonSongItem
import com.github.soundpod.ui.components.common.CommonSongList

@OptIn(UnstableApi::class)
@ExperimentalAnimationApi
@Composable
fun FavoritePlaylistSongs(
    headerHeightDp: Dp,
    headerTitle: String,
    thumbnailUrl: String?,
    thumbnailCacheKey: String?,
    songs: List<Song>,
    mediaItems: List<MediaItem>,
    totalDurationSeconds: Long,
    thumbSizePx: Int,
    listState: LazyListState,
    onRemoveSong: (String) -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
) {
    val menuState = LocalMenuState.current
    val items = remember(songs, mediaItems) {
        songs.mapIndexed { index, song ->
            CommonSongItem(
                id = song.id,
                title = song.title,
                subtitle = song.artistsText.orEmpty(),
                thumbnailUrl = song.thumbnailUrl,
                mediaItem = mediaItems[index],
            )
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
        thumbnailUrl = thumbnailUrl,
        thumbnailCacheKey = thumbnailCacheKey,
        items = items,
        totalDurationSeconds = totalDurationSeconds,
        thumbSizePx = thumbSizePx,
        listState = listState,
        onItemLongClick = openSongMenu,
        onItemMoreClick = openSongMenu,
        onItemRemove = { item -> onRemoveSong(item.id) },
    )
}
