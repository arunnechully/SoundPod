package com.github.soundpod.ui.screens.search

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.github.innertube.Innertube
import com.github.piper.SearchTargetType
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.ui.animations.LoadingAnimation
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.items.AlbumItem
import com.github.soundpod.ui.items.ArtistItem
import com.github.soundpod.ui.items.PlaylistItem
import com.github.soundpod.ui.items.SongItem
import com.github.soundpod.ui.items.VideoItem
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlay

@OptIn(ExperimentalAnimationApi::class)
@UnstableApi
@Composable
fun OnlineSearch(
    query: String = "",
    fromSuggestion: Boolean = false,
    songResults: List<Innertube.SongItem>?,
    albumResults: List<Innertube.AlbumItem>?,
    artistResults: List<Innertube.ArtistItem>?,
    videoResults: List<Innertube.VideoItem>?,
    playlistResults: List<Innertube.PlaylistItem>?,
    isLoading: Boolean,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onViewAllClick: (String) -> Unit
) {
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val playerPadding = LocalPlayerPadding.current

    androidx.compose.runtime.LaunchedEffect(songResults) {
        songResults?.take(5)?.map(Innertube.SongItem::asMediaItem)?.let { mediaItems ->
            binder?.preCacheManager?.preCache(mediaItems)
        }
    }

    if (isLoading) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize()
        ) {
            LoadingAnimation(
                modifier = Modifier.size(50.dp)
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = stringResource(R.string.loading_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {

        LazyColumn {
            // Songs Section

            if (songResults?.isNotEmpty() == true) {
                item {


                    SettingsGroup(
                        title = stringResource(R.string.songs),
                    ) {
                        Column {
                            songResults.take(4).forEach { song ->
                                SongItem(
                                    song = song,
                                    onClick = {
                                        val mediaItem = song.asMediaItem
                                        PiperManager.recordSearchSelection(
                                            query = query,
                                            targetType = SearchTargetType.TRACK,
                                            mediaItem = mediaItem,
                                            albumId = song.album?.endpoint?.browseId,
                                            albumTitle = song.album?.name,
                                            artistId = song.authors?.firstOrNull()?.endpoint?.browseId,
                                            artistName = song.authors?.firstOrNull()?.name,
                                            fromSuggestion = fromSuggestion
                                        )
                                        binder?.stopRadio()
                                        binder?.player?.forcePlay(mediaItem)
                                        binder?.setupRadio(
                                            song.info?.endpoint,
                                            song.info?.name,
                                            song.authors?.firstOrNull()?.name
                                        )
                                    },
                                    onLongClick = {
                                        menuState.display {
                                            NonQueuedMediaItemMenu(
                                                onDismiss = menuState::hide,
                                                mediaItem = song.asMediaItem,
                                                onGoToAlbum = onAlbumClick,
                                                onGoToArtist = onArtistClick
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.fillMaxWidth(0.88f),
                            )
                        }

                        val songsLabel = stringResource(id = R.string.songs)

                        SettingsColumn(
                            title = stringResource(id = R.string.view_all),
                            titleAlignment = TextAlign.Center,
                            onClick = { onViewAllClick(songsLabel) },
                        )
                    }
                }
            }

            // Videos Section
            if (videoResults?.isNotEmpty() == true) {
                item {
                    SettingsGroup(
                        title = stringResource(R.string.videos),
                    ) {
                        videoResults.take(4).forEach { video ->
                            VideoItem(
                                video = video,
                                onClick = {
                                    val mediaItem = video.asMediaItem
                                    PiperManager.recordSearchSelection(
                                        query = query,
                                        targetType = SearchTargetType.TRACK,
                                        mediaItem = mediaItem,
                                        artistId = video.authors?.firstOrNull()?.endpoint?.browseId,
                                        artistName = video.authors?.firstOrNull()?.name,
                                        fromSuggestion = fromSuggestion
                                    )
                                    binder?.stopRadio()
                                    binder?.player?.forcePlay(mediaItem)
                                    binder?.setupRadio(video.info?.endpoint)
                                },
                                onLongClick = {
                                    menuState.display {
                                        NonQueuedMediaItemMenu(
                                            onDismiss = menuState::hide,
                                            mediaItem = video.asMediaItem,
                                            onGoToAlbum = onAlbumClick,
                                            onGoToArtist = onArtistClick
                                        )
                                    }
                                }
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.fillMaxWidth(0.88f),
                            )
                        }

                        val videoLabel = stringResource(id = R.string.videos)

                        SettingsColumn(
                            title = stringResource(id = R.string.view_all),
                            titleAlignment = TextAlign.Center,
                            onClick = { onViewAllClick(videoLabel) },
                        )
                    }
                }
            }

            // Albums Section
            if (albumResults?.isNotEmpty() == true) {
                item {
                    SettingsGroup(
                        title = stringResource(R.string.albums),
                    ) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(albumResults.take(8)) { album ->
                                AlbumItem(
                                    modifier = Modifier.width(120.dp),
                                    album = album,
                                    onClick = {
                                        PiperManager.recordSearchSelection(
                                            query = query,
                                            targetType = SearchTargetType.ALBUM,
                                            albumId = album.key,
                                            albumTitle = album.info?.name,
                                            artistId = album.authors?.firstOrNull()?.endpoint?.browseId,
                                            artistName = album.authors?.firstOrNull()?.name,
                                            fromSuggestion = fromSuggestion
                                        )
                                        onAlbumClick(album.key)
                                    }
                                )
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.fillMaxWidth(0.88f),
                            )
                        }

                        val albumLabel = stringResource(id = R.string.albums)

                        SettingsColumn(
                            title = stringResource(id = R.string.view_all),
                            titleAlignment = TextAlign.Center,
                            onClick = { onViewAllClick(albumLabel) },
                        )
                    }
                }
            }
            if (artistResults?.isNotEmpty() == true) {
                item {
                    SettingsGroup(
                        title = stringResource(R.string.artist),
                    ) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(artistResults.take(8)) { artist ->
                                ArtistItem(
                                    modifier = Modifier.width(120.dp),
                                    artist = artist,
                                    onClick = {
                                        PiperManager.recordSearchSelection(
                                            query = query,
                                            targetType = SearchTargetType.ARTIST,
                                            artistId = artist.key,
                                            artistName = artist.info?.name,
                                            fromSuggestion = fromSuggestion
                                        )
                                        onArtistClick(artist.key)
                                    }
                                )
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.fillMaxWidth(0.88f),
                            )
                        }

                        val artistLabel = stringResource(id = R.string.artists)

                        SettingsColumn(
                            title = stringResource(id = R.string.view_all),
                            titleAlignment = TextAlign.Center,
                            onClick = { onViewAllClick(artistLabel) },
                        )
                    }
                }
            }

            // Playlists Section
            if (playlistResults?.isNotEmpty() == true) {
                item {
                    SettingsGroup(
                        title = stringResource(R.string.playlists),
                    ) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(playlistResults.take(8)) { playlist ->
                                PlaylistItem(
                                    modifier = Modifier.width(120.dp),
                                    playlist = playlist,
                                    onClick = {
                                        PiperManager.recordSearchSelection(
                                            query = query,
                                            targetType = SearchTargetType.PLAYLIST,
                                            playlistId = playlist.key,
                                            playlistTitle = playlist.info?.name,
                                            fromSuggestion = fromSuggestion
                                        )
                                        onPlaylistClick(playlist.key)
                                    }
                                )
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.fillMaxWidth(0.88f),
                            )
                        }

                        val playlistLabel = stringResource(id = R.string.playlists)

                        SettingsColumn(
                            title = stringResource(id = R.string.view_all),
                            titleAlignment = TextAlign.Center,
                            onClick = { onViewAllClick(playlistLabel) },
                        )
                    }
                }
            }
            item {
                Spacer(modifier = Modifier.height(playerPadding))
            }
        }
    }
}
