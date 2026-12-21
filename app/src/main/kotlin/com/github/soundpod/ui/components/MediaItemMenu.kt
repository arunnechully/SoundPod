package com.github.soundpod.ui.components

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.github.innertube.models.NavigationEndpoint
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.PlaylistSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Info
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.query
import com.github.soundpod.transaction
import com.github.soundpod.ui.items.MediaSongItem
import com.github.soundpod.utils.addNext
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.enqueue
import com.github.soundpod.utils.forcePlay
import com.github.soundpod.utils.playlistSortByKey
import com.github.soundpod.utils.playlistSortOrderKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@ExperimentalAnimationApi
@Composable
fun InHistoryMediaItemMenu(
    onDismiss: () -> Unit,
    song: Song,
    modifier: Modifier = Modifier,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    onHideLocalSong: (() -> Unit)? = null,
    onDeleteLocalSong: (() -> Unit)? = null
) {
    val binder = LocalPlayerServiceBinder.current
    var isHiding by remember { mutableStateOf(false) }

    if (isHiding) {
        ConfirmationDialog(
            title = stringResource(id = R.string.hide_song_dialog),
            text = stringResource(id = if (onHideLocalSong != null) R.string.hide_local_song_dialog_description else R.string.hide_song_dialog_description),
            onDismiss = { isHiding = false },
            onConfirm = {
                onDismiss()
                if (onHideLocalSong != null) {
                    onHideLocalSong()
                } else {
                    query {
                        binder?.cache?.removeResource(song.id)
                        db.incrementTotalPlayTimeMs(song.id, -song.totalPlayTimeMs)
                    }
                }
            }
        )
    }

    NonQueuedMediaItemMenu(
        mediaItem = song.asMediaItem,
        onDismiss = onDismiss,
        onHideFromDatabase = { isHiding = true },
        onDeleteFromDevice = onDeleteLocalSong,
        modifier = modifier,
        onGoToAlbum = onGoToAlbum,
        onGoToArtist = onGoToArtist
    )
}

@ExperimentalAnimationApi
@Composable
fun InPlaylistMediaItemMenu(
    onDismiss: () -> Unit,
    playlistId: Long,
    positionInPlaylist: Int,
    song: Song,
    modifier: Modifier = Modifier,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit
) {
    NonQueuedMediaItemMenu(
        mediaItem = song.asMediaItem,
        onDismiss = onDismiss,
        onRemoveFromPlaylist = {
            transaction {
                db.move(playlistId, positionInPlaylist, Int.MAX_VALUE)
                db.delete(SongPlaylistMap(song.id, playlistId, Int.MAX_VALUE))
            }
        },
        modifier = modifier,
        onGoToAlbum = onGoToAlbum,
        onGoToArtist = onGoToArtist
    )
}

@ExperimentalAnimationApi
@Composable
fun NonQueuedMediaItemMenu(
    onDismiss: () -> Unit,
    mediaItem: MediaItem,
    modifier: Modifier = Modifier,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onHideFromDatabase: (() -> Unit)? = null,
    onDeleteFromDevice: (() -> Unit)? = null,
    onRemoveFromQuickPicks: (() -> Unit)? = null,
    onGoToAlbum: ((String) -> Unit)? = null,
    onGoToArtist: ((String) -> Unit)? = null
) {
    val binder = LocalPlayerServiceBinder.current

    BaseMediaItemMenu(
        onDismiss = onDismiss,
        mediaItem = mediaItem,
        modifier = modifier,
        onStartRadio = {
            binder?.stopRadio()
            binder?.player?.forcePlay(mediaItem)
            binder?.setupRadio(
                NavigationEndpoint.Endpoint.Watch(
                    videoId = mediaItem.mediaId,
                    playlistId = mediaItem.mediaMetadata.extras?.getString("playlistId")
                )
            )
        },
        onPlayNext = { binder?.player?.addNext(mediaItem) },
        onEnqueue = { binder?.player?.enqueue(mediaItem) },
        onRemoveFromPlaylist = onRemoveFromPlaylist,
        onHideFromDatabase = onHideFromDatabase,
        onDeleteFromDevice = onDeleteFromDevice,
        onRemoveFromQuickPicks = onRemoveFromQuickPicks,
        onGoToAlbum = onGoToAlbum,
        onGoToArtist = onGoToArtist
    )
}

@ExperimentalAnimationApi
@Composable
fun QueuedMediaItemMenu(
    onDismiss: () -> Unit,
    mediaItem: MediaItem,
    indexInQueue: Int?,
    modifier: Modifier = Modifier,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit
) {
    val binder = LocalPlayerServiceBinder.current

    BaseMediaItemMenu(
        onDismiss = onDismiss,
        mediaItem = mediaItem,
        modifier = modifier,
        onRemoveFromQueue = if (indexInQueue != null) ({
            binder?.player?.removeMediaItem(indexInQueue)
        }) else null,
        onGoToAlbum = onGoToAlbum,
        onGoToArtist = onGoToArtist
    )
}

@ExperimentalAnimationApi
@Composable
fun BaseMediaItemMenu(
    onDismiss: () -> Unit,
    mediaItem: MediaItem,
    modifier: Modifier = Modifier,
    onStartRadio: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onEnqueue: (() -> Unit)? = null,
    onRemoveFromQueue: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onHideFromDatabase: (() -> Unit)? = null,
    onDeleteFromDevice: (() -> Unit)? = null,
    onRemoveFromQuickPicks: (() -> Unit)? = null,
    onGoToAlbum: ((String) -> Unit)? = null,
    onGoToArtist: ((String) -> Unit)? = null
) {
    val context = LocalContext.current

    MediaItemMenu(
        onDismiss = onDismiss,
        mediaItem = mediaItem,
        modifier = modifier,
        onStartRadio = onStartRadio,
        onPlayNext = onPlayNext,
        onEnqueue = onEnqueue,
        onHideFromDatabase = onHideFromDatabase,
        onDeleteFromDevice = onDeleteFromDevice,
        onRemoveFromQueue = onRemoveFromQueue,
        onRemoveFromPlaylist = onRemoveFromPlaylist,
        onAddToPlaylist = { playlist, position ->
            transaction {
                db.insert(mediaItem)
                db.insert(
                    SongPlaylistMap(
                        songId = mediaItem.mediaId,
                        playlistId = db.insert(playlist).takeIf { it != -1L } ?: playlist.id,
                        position = position
                    )
                )
            }
        },
        onGoToAlbum = onGoToAlbum,
        onGoToArtist = onGoToArtist,
        onRemoveFromQuickPicks = onRemoveFromQuickPicks
    ) {
        val sendIntent = Intent().apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TEXT,
                "https://music.youtube.com/watch?v=${mediaItem.mediaId}"
            )
        }

        context.startActivity(Intent.createChooser(sendIntent, null))
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Suppress("AssignedValueIsNeverRead")
@ExperimentalAnimationApi
@Composable
fun MediaItemMenu(
    onDismiss: () -> Unit,
    mediaItem: MediaItem,
    modifier: Modifier = Modifier,
    onStartRadio: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onEnqueue: (() -> Unit)? = null,
    onHideFromDatabase: (() -> Unit)? = null,
    onDeleteFromDevice: (() -> Unit)? = null,
    onRemoveFromQueue: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onAddToPlaylist: ((Playlist, Int) -> Unit)? = null,
    onGoToAlbum: ((String) -> Unit)? = null,
    onGoToArtist: ((String) -> Unit)? = null,
    onRemoveFromQuickPicks: (() -> Unit)? = null,
    onShare: () -> Unit
) {
    val binder = LocalPlayerServiceBinder.current
    val context = LocalContext.current
    binder?.player ?: return

    val density = LocalDensity.current

    var isViewingPlaylists by remember {
        mutableStateOf(false)
    }

    var height by remember {
        mutableStateOf(0.dp)
    }

    var albumInfo by remember {
        mutableStateOf(mediaItem.mediaMetadata.extras?.getString("albumId")?.let { albumId ->
            Info(albumId, null)
        })
    }

    var artistsInfo by remember {
        mutableStateOf(
            mediaItem.mediaMetadata.extras?.getStringArrayList("artistNames")?.let { artistNames ->
                mediaItem.mediaMetadata.extras?.getStringArrayList("artistIds")?.let { artistIds ->
                    artistNames.zip(artistIds).map { (authorName, authorId) ->
                        Info(authorId, authorName)
                    }
                }
            }
        )
    }

    var likedAt by remember {
        mutableStateOf<Long?>(null)
    }

    var isFullyCached by remember { mutableStateOf(false) }
    val activeDownloads by binder.activeDownloads.collectAsState()

    LaunchedEffect(mediaItem.mediaId, binder) {
        val videoId = mediaItem.mediaId

        combine(
            db.isDownloaded(videoId),
            binder.downloadChanges.onStart { emit(Unit) }
        ) { downloaded, _ ->
            downloaded && binder.downloadManager.isDownloaded(videoId)
        }.distinctUntilChanged().collect {
            isFullyCached = it
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (albumInfo == null) albumInfo = db.songAlbumInfo(mediaItem.mediaId)
            if (artistsInfo == null) artistsInfo = db.songArtistInfo(mediaItem.mediaId)

            db.likedAt(mediaItem.mediaId).collect { likedAt = it }
        }
    }

    AnimatedContent(
        targetState = isViewingPlaylists,
        transitionSpec = {
            val animationSpec = tween<IntOffset>(400)
            val slideDirection =
                if (targetState) AnimatedContentTransitionScope.SlideDirection.Left else AnimatedContentTransitionScope.SlideDirection.Right

            slideIntoContainer(slideDirection, animationSpec) togetherWith
                    slideOutOfContainer(slideDirection, animationSpec)
        },
        label = ""
    ) { currentIsViewingPlaylists ->
        if (currentIsViewingPlaylists) {
            val sortBy by rememberPreference(playlistSortByKey, PlaylistSortBy.DateAdded)
            val sortOrder by rememberPreference(playlistSortOrderKey, SortOrder.Descending)

            val playlistPreviews by remember {
                db.playlistPreviews(sortBy, sortOrder)
            }.collectAsState(initial = emptyList(), context = Dispatchers.IO)

            var isCreatingNewPlaylist by rememberSaveable {
                mutableStateOf(false)
            }

            if (isCreatingNewPlaylist && onAddToPlaylist != null) {
                TextFieldDialog(
                    title = stringResource(id = R.string.new_playlist),
                    hintText = stringResource(id = R.string.playlist_name_hint),
                    onDismiss = { isCreatingNewPlaylist = false },
                    onDone = { text ->
                        onDismiss()
                        onAddToPlaylist(Playlist(name = text), 0)
                    }
                )
            }

            BackHandler {
                isViewingPlaylists = false
            }

            Menu(
                modifier = modifier
                    .requiredHeight(height)
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth()
                ) {
                    IconButton(
                        onClick = { isViewingPlaylists = false }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = null,
                        )
                    }

                    if (onAddToPlaylist != null) {
                        FilledTonalButton(
                            onClick = { isCreatingNewPlaylist = true },
                            enabled = true
                        ) {
                            Text(
                                text = stringResource(id = R.string.new_playlist)
                            )
                        }
                    }
                }

                onAddToPlaylist?.let { onAddToPlaylist ->
                    playlistPreviews
                        .filterNot { it.isOnlineMix }
                        .forEach { playlistPreview ->
                            MenuEntry(
                                icon = Icons.AutoMirrored.Outlined.QueueMusic,
                                text = playlistPreview.playlist.name,
                                secondaryText = pluralStringResource(
                                    id = R.plurals.number_of_songs,
                                    count = playlistPreview.songCount,
                                    playlistPreview.songCount
                                ),
                                onClick = {
                                    onDismiss()
                                    onAddToPlaylist(
                                        playlistPreview.playlist,
                                        playlistPreview.songCount
                                    )
                                }
                            )
                        }
                }
            }
        } else {
            Menu(
                modifier = modifier
                    .onPlaced { height = with(density) { it.size.height.toDp() } }
            ) {
                MediaSongItem(
                    song = mediaItem,
                    trailingContent = {
                        Row {
                            IconButton(
                                onClick = {
                                    val newLiked = likedAt == null
                                    query {
                                        if (db.like(
                                                mediaItem.mediaId,
                                                if (newLiked) System.currentTimeMillis() else null
                                            ) == 0
                                        ) {
                                            db.insert(mediaItem, Song::toggleLike)
                                        }
                                    }
                                    com.github.soundpod.service.YouTubeLibrarySyncManager
                                        .syncLikeStatusAsync(mediaItem.mediaId, newLiked)
                                }
                            ) {
                                Icon(
                                    imageVector = if (likedAt == null) Icons.Outlined.FavoriteBorder else Icons.Filled.Favorite,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }

                            IconButton(
                                onClick = onShare
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = null,
                                )
                            }
                        }
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                onStartRadio?.let { onStartRadio ->
                    MenuEntry(
                        icon = Icons.Outlined.Podcasts,
                        text = stringResource(id = R.string.start_radio),
                        onClick = {
                            onDismiss()
                            onStartRadio()
                        }
                    )
                }

                onPlayNext?.let { onPlayNext ->
                    MenuEntry(
                        icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                        text = stringResource(id = R.string.play_next),
                        onClick = {
                            onDismiss()
                            onPlayNext()
                        }
                    )
                }

                onEnqueue?.let { onEnqueue ->
                    MenuEntry(
                        icon = Icons.AutoMirrored.Outlined.QueueMusic,
                        text = stringResource(id = R.string.enqueue),
                        onClick = {
                            onDismiss()
                            onEnqueue()
                        }
                    )
                }

                if (onAddToPlaylist != null) {
                    MenuEntry(
                        icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                        text = stringResource(id = R.string.add_to_playlist),
                        onClick = { isViewingPlaylists = true },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = null
                            )
                        }
                    )
                }

                val downloadingOfflineMessage = stringResource(id = R.string.downloading_offline)
                val currentDownload = activeDownloads[mediaItem.mediaId]
                when {
                    isFullyCached -> {
                        MenuEntry(
                            icon = Icons.Outlined.Delete,
                            text = stringResource(id = R.string.remove_download),
                            onClick = {
                                onDismiss()
                                binder.downloadManager.removeDownloads(listOf(mediaItem.mediaId))
                                query {
                                    db.removeOffline(listOf(mediaItem.mediaId))
                                }
                            }
                        )
                    }
                    currentDownload != null -> {
                        val downloadingLabel = if (currentDownload.progress >= 0f) {
                            "${stringResource(id = R.string.downloading)} ${(currentDownload.progress * 100).toInt()}%"
                        } else {
                            stringResource(id = R.string.downloading)
                        }
                        MenuEntry(
                            icon = Icons.Outlined.DownloadForOffline,
                            text = downloadingLabel,
                            onClick = {
                                onDismiss()
                                context.toast(downloadingOfflineMessage)
                            }
                        )
                    }
                    else -> {
                        MenuEntry(
                            icon = Icons.Outlined.DownloadForOffline,
                            text = stringResource(id = R.string.make_offline),
                            onClick = {
                                onDismiss()
                                binder.downloadManager.download(mediaItem)
                                context.toast(downloadingOfflineMessage)
                            }
                        )
                    }
                }

                onGoToAlbum?.let { onGoToAlbum ->
                    albumInfo?.let { (albumId) ->
                        MenuEntry(
                            icon = Icons.Outlined.Album,
                            text = stringResource(id = R.string.go_to_album),
                            onClick = {
                                onDismiss()
                                onGoToAlbum(albumId)
                            }
                        )
                    }
                }

                onGoToArtist?.let { onGoToArtist ->
                    artistsInfo?.forEach { (authorId, authorName) ->
                        MenuEntry(
                            icon = Icons.Outlined.Person,
                            text = stringResource(id = R.string.more_from) + " $authorName",
                            onClick = {
                                onDismiss()
                                onGoToArtist(authorId)
                            }
                        )
                    }
                }

                onRemoveFromQueue?.let { onRemoveFromQueue ->
                    MenuEntry(
                        icon = Icons.Outlined.PlaylistRemove,
                        text = stringResource(id = R.string.remove_from_queue),
                        onClick = {
                            onDismiss()
                            onRemoveFromQueue()
                        }
                    )
                }

                onRemoveFromPlaylist?.let { onRemoveFromPlaylist ->
                    MenuEntry(
                        icon = Icons.Outlined.PlaylistRemove,
                        text = stringResource(id = R.string.remove_from_playlist),
                        onClick = {
                            onDismiss()
                            onRemoveFromPlaylist()
                        }
                    )
                }

                onHideFromDatabase?.let { onHideFromDatabase ->
                    MenuEntry(
                        icon = Icons.Outlined.Delete,
                        text = stringResource(id = R.string.hide),
                        onClick = onHideFromDatabase
                    )
                }

                onDeleteFromDevice?.let { onDeleteFromDevice ->
                    MenuEntry(
                        icon = Icons.Outlined.Delete,
                        text = stringResource(id = R.string.delete_from_device),
                        onClick = {
                            onDismiss()
                            onDeleteFromDevice()
                        }
                    )
                }

                onRemoveFromQuickPicks?.let {
                    MenuEntry(
                        icon = Icons.Outlined.Delete,
                        text = stringResource(id = R.string.hide_from_quick_picks),
                        onClick = {
                            onDismiss()
                            onRemoveFromQuickPicks()
                        }
                    )
                }
            }
        }
    }
}
