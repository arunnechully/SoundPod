package com.github.soundpod.ui.screens.home

import androidx.annotation.OptIn
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.enums.PlaylistSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Playlist
import com.github.soundpod.ui.components.FavoritesCard
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.playlistSortByKey
import com.github.soundpod.utils.playlistSortOrderKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.viewmodels.home.HomePlaylistsViewModel
import kotlinx.coroutines.flow.flowOf

@OptIn(UnstableApi::class)
@ExperimentalAnimationApi
@ExperimentalFoundationApi
@Composable
fun HomePlaylists(
    onBuiltInPlaylist: (Int) -> Unit,
    onPlaylistClick: (Playlist) -> Unit
) {
    @OptIn(UnstableApi::class)
    val playerPadding = LocalPlayerPadding.current
    val binder = LocalPlayerServiceBinder.current
    var sortBy by rememberPreference(playlistSortByKey, PlaylistSortBy.Name)
    var sortOrder by rememberPreference(playlistSortOrderKey, SortOrder.Ascending)

    val viewModel: HomePlaylistsViewModel = viewModel()

    LaunchedEffect(sortBy, sortOrder) {
        viewModel.loadPlaylists(
            sortBy = sortBy,
            sortOrder = sortOrder
        )
    }

    LaunchedEffect(binder) {
        viewModel.observeOfflineSongs(binder?.downloadManager, binder?.downloadChanges ?: flowOf(Unit))
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        contentPadding = PaddingValues(
            top = 8.dp,
            start = 8.dp,
            end = 8.dp,
            bottom = playerPadding + 16.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "offline") {
            FavoritesCard(
                title = stringResource(id = R.string.offline),
                subtitle = pluralStringResource(
                    id = R.plurals.number_of_songs,
                    count = viewModel.offlineCount,
                    viewModel.offlineCount
                ),
                thumbnailUrls = listOfNotNull(viewModel.offlineThumbnail),
                thumbnailCacheKeys = listOfNotNull(
                    viewModel.offlineThumbnailSongId?.takeIf { it.isNotBlank() }
                        ?.let(ThumbnailCache::songKey)
                ),
                onClick = { onBuiltInPlaylist(BuiltInPlaylist.Offline.ordinal) }
            )
        }
        items(
            items = viewModel.items,
            key = { it.playlist.id }
        ) { playlistPreview ->
            if (playlistPreview.isOnlineMix) {
                val mixBrowseId = playlistPreview.browseId
                val cachedThumb = remember(mixBrowseId) {
                    mixBrowseId?.let(ScreenCache::loadPlaylistThumbnail)
                }
                val thumbnailUrls = remember(playlistPreview.thumbnails, cachedThumb) {
                    playlistPreview.thumbnails.filterNotNull()
                        .ifEmpty { listOfNotNull(cachedThumb) }
                }
                val thumbnailCacheKeys =
                    remember(playlistPreview.thumbnails, cachedThumb, mixBrowseId) {
                        if (playlistPreview.thumbnails.all { it == null } && cachedThumb != null && mixBrowseId != null) {
                            listOf(ThumbnailCache.playlistKey(mixBrowseId))
                        } else {
                            emptyList()
                        }
                    }
                FavoritesCard(
                    modifier = Modifier.animateItem(),
                    title = playlistPreview.playlist.name,
                    icon = if (thumbnailUrls.isEmpty()) {
                        IconSource.Vector(Icons.AutoMirrored.Outlined.QueueMusic)
                    } else {
                        null
                    },
                    thumbnailUrls = thumbnailUrls,
                    thumbnailCacheKeys = thumbnailCacheKeys,
                    subtitle = stringResource(id = R.string.online_mix),
                    onClick = { onPlaylistClick(playlistPreview.playlist) }
                )
            } else {
                FavoritesCard(
                    modifier = Modifier.animateItem(),
                    title = playlistPreview.playlist.name,
                    thumbnailUrls = playlistPreview.thumbnails.filterNotNull(),
                    subtitle = pluralStringResource(
                        id = R.plurals.number_of_songs,
                        count = playlistPreview.songCount,
                        playlistPreview.songCount
                    ),
                    onClick = { onPlaylistClick(playlistPreview.playlist) }
                )
            }
        }
    }
}