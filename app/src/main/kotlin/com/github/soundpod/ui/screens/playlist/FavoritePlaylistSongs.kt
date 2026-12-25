package com.github.soundpod.ui.screens.playlist

import androidx.annotation.OptIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.Song
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.screens.favorites.NewScreenHeader
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning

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
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val dividerColor = remember(colorPalette.text) { colorPalette.text.copy(alpha = 0.22f) }
    var revealedSongId by remember { mutableStateOf<String?>(null) }

    val songIds = remember(songs) { songs.map { it.id } }
    val allSongsDownloaded = rememberAllSongsDownloaded(songIds)
    val (currentMediaId, isPlayerPlaying) = rememberCurrentPlayingState()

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
                headerSubtitle = null,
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
            key = { _, song -> song.id },
            contentType = { _, _ -> "song" },
        ) { index, song ->
            val mediaItem = mediaItems[index]
            Column(modifier = Modifier.animateItem()) {
                PlaylistTrackRow(
                    songId = song.id,
                    title = song.title,
                    subtitle = song.artistsText.orEmpty(),
                    thumbnailUrl = song.thumbnailUrl,
                    thumbSizePx = thumbSizePx,
                    isRevealed = revealedSongId == song.id,
                    isPlaying = isPlayerPlaying && currentMediaId == song.id,
                    onRevealChange = { revealed ->
                        revealedSongId = when {
                            revealed -> song.id
                            revealedSongId == song.id -> null
                            else -> revealedSongId
                        }
                    },
                    onClick = {
                        revealedSongId = null
                        binder?.stopRadio()
                        binder?.player?.forcePlayAtIndex(mediaItems, index)
                    },
                    onLongClick = {
                        revealedSongId = null
                        openSongMenu(mediaItem)
                    },
                    onMoreClick = {
                        revealedSongId = null
                        openSongMenu(mediaItem)
                    },
                    onRemove = {
                        if (revealedSongId == song.id) {
                            revealedSongId = null
                        }
                        onRemoveSong(song.id)
                    },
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
    }
}
