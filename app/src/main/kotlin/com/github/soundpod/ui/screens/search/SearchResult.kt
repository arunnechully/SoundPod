package com.github.soundpod.ui.screens.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.github.innertube.Innertube
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.piper.SearchTargetType
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.models.ActionInfo
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.common.SettingsCard
import com.github.soundpod.ui.components.common.StaticScreenLayout
import com.github.soundpod.ui.components.SwipeToActionBox
import com.github.soundpod.ui.items.AlbumItem
import com.github.soundpod.ui.items.ArtistItem
import com.github.soundpod.ui.items.ItemPlaceholder
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.ui.items.PlaylistItem
import com.github.soundpod.ui.items.SongItem
import com.github.soundpod.ui.items.VideoItem
import com.github.soundpod.ui.navigation.Routes
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.enqueue
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import com.github.soundpod.utils.forcePlay

@OptIn(ExperimentalAnimationApi::class)
@UnstableApi
@Composable
fun SearchResult(
    navController: NavController,
    query: String,
    resultType: String?
) {
    BackHandler { navController.popBackStack() }

    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val emptyItemsText = stringResource(id = R.string.no_results_found)

    val onAlbumClick: (String) -> Unit = { albumId -> navController.navigate(Routes.Album(id = albumId)) }
    val onArtistClick: (String) -> Unit = { artistId -> navController.navigate(Routes.Artist(id = artistId)) }
    val onPlaylistClick: (String) -> Unit = { playlistId -> navController.navigate(Routes.Playlist(id = playlistId)) }

    StaticScreenLayout(
        title = resultType ?: stringResource(R.string.results),
        onBackClick = { navController.popBackStack() },
        scrollable = false,
        horizontalPadding = 0.dp
    ) {
        SettingsCard(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp)
        ){
            when (resultType) {

                stringResource(R.string.songs) -> {
                    ItemsPage(
                        tag = "searchResults/$query/songs",
                        itemsPageProvider = { continuation ->
                            val blacklistedIds = runCatching { db.getBlacklistedSongIds().toSet() }.getOrDefault(emptySet())
                            if (continuation == null) {
                                val innertubePage = Innertube.searchPage(
                                    query = query,
                                    params = Innertube.SearchFilter.Song.value,
                                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                                )?.getOrNull()
                                val filtered = innertubePage?.items?.filterNot { it.key in blacklistedIds }
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = innertubePage?.continuation))
                            } else {
                                val page = Innertube.searchPage(
                                    continuation = continuation,
                                    fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                                )?.getOrNull()
                                val filtered = page?.items?.filterNot { it.key in blacklistedIds }
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = page?.continuation))
                            }
                        },
                        emptyItemsText = emptyItemsText,
                        enablePreCache = true,
                        itemContent = { song, _, _ ->
                            SwipeToActionBox(
                                modifier = Modifier.animateItem(),
                                primaryAction = ActionInfo(
                                    onClick = { binder?.player?.enqueue(song.asMediaItem) },
                                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                                    description = R.string.enqueue
                                )
                            ) {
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
                                            artistName = song.authors?.firstOrNull()?.name
                                        )
                                        binder?.stopRadio()
                                        binder?.player?.forcePlay(mediaItem)
                                        binder?.setupRadio(song.info?.endpoint, song.info?.name, song.authors?.firstOrNull()?.name)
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
                        },
                        itemPlaceholderContent = { ListItemPlaceholder() }
                    )
                }

                stringResource(R.string.videos) -> {
                    ItemsPage(
                        tag = "searchResults/$query/videos",
                        itemsPageProvider = { continuation ->
                            val blacklistedIds = runCatching { db.getBlacklistedSongIds().toSet() }.getOrDefault(emptySet())
                            if (continuation == null) {
                                val page = Innertube.searchPage(
                                    query = query,
                                    params = Innertube.SearchFilter.Video.value,
                                    fromMusicShelfRendererContent = Innertube.VideoItem::from
                                )?.getOrNull()
                                val filtered = page?.items?.filterNot { it.key in blacklistedIds }
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = page?.continuation))
                            } else {
                                val page = Innertube.searchPage(
                                    continuation = continuation,
                                    fromMusicShelfRendererContent = Innertube.VideoItem::from
                                )?.getOrNull()
                                val filtered = page?.items?.filterNot { it.key in blacklistedIds }
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = page?.continuation))
                            }
                        },
                        emptyItemsText = emptyItemsText,
                        itemContent = { video, _, _ ->
                            SwipeToActionBox(
                                modifier = Modifier.animateItem(),
                                primaryAction = ActionInfo(
                                    onClick = { binder?.player?.enqueue(video.asMediaItem) },
                                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                                    description = R.string.enqueue
                                )
                            ) {
                                VideoItem(
                                    video = video,
                                    onClick = {
                                        val mediaItem = video.asMediaItem
                                        PiperManager.recordSearchSelection(
                                            query = query,
                                            targetType = SearchTargetType.TRACK,
                                            mediaItem = mediaItem,
                                            artistId = video.authors?.firstOrNull()?.endpoint?.browseId,
                                            artistName = video.authors?.firstOrNull()?.name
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
                        },
                        itemPlaceholderContent = { ListItemPlaceholder() }
                    )
                }

                stringResource(R.string.albums) -> {
                    ItemsPage(
                        tag = "searchResults/$query/albums",
                        itemsPageProvider = { continuation ->
                            if (continuation == null) {
                                val innertubePage = Innertube.searchPage(
                                    query = query,
                                    params = Innertube.SearchFilter.Album.value,
                                    fromMusicShelfRendererContent = Innertube.AlbumItem::from
                                )?.getOrNull()
                                val filtered = innertubePage?.items?.filterUniqueAlbums()
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = innertubePage?.continuation))
                            } else {
                                Innertube.searchPage(
                                    continuation = continuation,
                                    fromMusicShelfRendererContent = Innertube.AlbumItem::from
                                )
                            }
                        },
                        emptyItemsText = emptyItemsText,
                        itemContent = { album, _, _ ->
                            AlbumItem(
                                album = album,
                                onClick = {
                                    PiperManager.recordSearchSelection(
                                        query = query,
                                        targetType = SearchTargetType.ALBUM,
                                        albumId = album.key,
                                        albumTitle = album.info?.name,
                                        artistId = album.authors?.firstOrNull()?.endpoint?.browseId,
                                        artistName = album.authors?.firstOrNull()?.name
                                    )
                                    onAlbumClick(album.key)
                                }
                            )
                        },
                        itemPlaceholderContent = { ItemPlaceholder() }
                    )
                }

                stringResource(R.string.artists) -> {
                    ItemsPage(
                        tag = "searchResults/$query/artists",
                        itemsPageProvider = { continuation ->
                            if (continuation == null) {
                                val innertubePage = Innertube.searchPage(
                                    query = query,
                                    params = Innertube.SearchFilter.Artist.value,
                                    fromMusicShelfRendererContent = Innertube.ArtistItem::from
                                )?.getOrNull()
                                val filtered = innertubePage?.items?.filterUniqueArtists()
                                Result.success(Innertube.ItemsPage(items = filtered.orEmpty(), continuation = innertubePage?.continuation))
                            } else {
                                Innertube.searchPage(
                                    continuation = continuation,
                                    fromMusicShelfRendererContent = Innertube.ArtistItem::from
                                )
                            }
                        },
                        emptyItemsText = emptyItemsText,
                        itemContent = { artist, _, _ ->
                            ArtistItem(
                                artist = artist,
                                onClick = {
                                    PiperManager.recordSearchSelection(
                                        query = query,
                                        targetType = SearchTargetType.ARTIST,
                                        artistId = artist.key,
                                        artistName = artist.info?.name
                                    )
                                    onArtistClick(artist.key)
                                }
                            )
                        },
                        itemPlaceholderContent = { ItemPlaceholder(shape = CircleShape) }
                    )
                }

                stringResource(R.string.playlists) -> {
                    ItemsPage(
                        tag = "searchResults/$query/playlists",
                        itemsPageProvider = { continuation ->
                            if (continuation == null) {
                                Innertube.searchPage(
                                    query = query,
                                    params = Innertube.SearchFilter.CommunityPlaylist.value,
                                    fromMusicShelfRendererContent = Innertube.PlaylistItem::from
                                )
                            } else {
                                Innertube.searchPage(
                                    continuation = continuation,
                                    fromMusicShelfRendererContent = Innertube.PlaylistItem::from
                                )
                            }
                        },
                        emptyItemsText = emptyItemsText,
                        itemContent = { playlist, _, _ ->
                            PlaylistItem(
                                playlist = playlist,
                                onClick = {
                                    PiperManager.recordSearchSelection(
                                        query = query,
                                        targetType = SearchTargetType.PLAYLIST,
                                        playlistId = playlist.key,
                                        playlistTitle = playlist.info?.name
                                    )
                                    onPlaylistClick(playlist.key)
                                }
                            )
                        },
                        itemPlaceholderContent = { ItemPlaceholder() }
                    )
                }

                else -> {
                    Text(
                        text = stringResource(R.string.unknown_category, resultType ?: "?"),
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}
