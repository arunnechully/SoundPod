package com.github.soundpod.ui.screens.home

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.ui.components.FavoritesCard
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.components.common.StaticScreenLayout
import com.github.soundpod.ui.navigation.FavoriteExpandTarget
import com.github.soundpod.ui.navigation.LocalCardExpandController
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.viewmodels.favorites.FavoritesViewModel

private class CardCoordinatesHolder {
    var coordinates: LayoutCoordinates? = null
}

@Composable
fun HomeFavorites(
    onBackClick: () -> Unit = {},
    onFavoriteTracksClick: () -> Unit,
    onFavoriteAlbumClick: (String) -> Unit,
    onFavoriteArtistClick: (String) -> Unit,
    isEmbedded: Boolean = false
) {
    val binder = LocalPlayerServiceBinder.current
    val viewModel: FavoritesViewModel = viewModel(
        viewModelStoreOwner = (LocalActivity.current as? ViewModelStoreOwner)
            ?: checkNotNull(LocalViewModelStoreOwner.current)
    )

    val content = @Composable {
        FavoritesMainContent(
            viewModel = viewModel,
            onFavoriteTracksClick = onFavoriteTracksClick,
            onFavoriteAlbumClick = onFavoriteAlbumClick,
            onFavoriteArtistClick = onFavoriteArtistClick,
            onPlayTracks = {
                binder?.stopRadio()
                binder?.player?.forcePlayFromBeginning(viewModel.favoriteMediaItems)
            }
        )
    }

    if (isEmbedded) {
        content()
    } else {
        StaticScreenLayout(
            title = stringResource(R.string.favorites),
            onBackClick = onBackClick,
            scrollable = false,
            horizontalPadding = 0.dp
        ) {
            content()
        }
    }
}

@Composable
fun FavoritesMainContent(
    viewModel: FavoritesViewModel,
    onFavoriteTracksClick: () -> Unit,
    onFavoriteAlbumClick: (String) -> Unit,
    onFavoriteArtistClick: (String) -> Unit,
    onPlayTracks: () -> Unit
) {
    val (colorPalette) = LocalAppearance.current
    val noFavorites = viewModel.favoriteSongs.isEmpty() &&
            viewModel.favoriteAlbums.isEmpty() &&
            viewModel.favoriteArtists.isEmpty()

    if (noFavorites) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.no_favorites),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    color = colorPalette.accent
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.no_favorites_description),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else {
        val playerPadding = LocalPlayerPadding.current
        val expandController = LocalCardExpandController.current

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
            if (viewModel.favoriteSongs.isNotEmpty()) {
                item(key = "favorite_tracks") {
                    val songCount = viewModel.favoriteSongs.size
                    val title = stringResource(R.string.favorite_tracks)
                    val subtitle = pluralStringResource(
                        id = R.plurals.number_of_songs,
                        count = songCount,
                        songCount
                    )
                    val firstSongWithThumbnail = viewModel.favoriteSongs
                        .firstOrNull { !it.thumbnailUrl.isNullOrBlank() }
                    val thumbnailUrls = listOfNotNull(firstSongWithThumbnail?.thumbnailUrl)
                    val thumbnailCacheKeys = listOfNotNull(
                        firstSongWithThumbnail?.id?.takeIf { it.isNotBlank() }
                            ?.let(ThumbnailCache::songKey)
                    )
                    val coordsHolder = remember { CardCoordinatesHolder() }

                    FavoritesCard(
                        modifier = Modifier.onGloballyPositioned { coordsHolder.coordinates = it },
                        title = title,
                        subtitle = subtitle,
                        icon = IconSource.Vector(imageVector = Icons.Default.MusicNote),
                        thumbnailUrls = thumbnailUrls,
                        thumbnailCacheKeys = thumbnailCacheKeys,
                        onClick = {
                            val opened = expandController?.open(
                                target = FavoriteExpandTarget.FavoriteTracks,
                                cardCoordinates = coordsHolder.coordinates,
                                cardColor = colorPalette.cardColor,
                                title = title,
                                subtitle = subtitle,
                                thumbnailUrl = thumbnailUrls.firstOrNull(),
                                thumbnailCacheKey = thumbnailCacheKeys.firstOrNull(),
                            ) == true
                            if (!opened) {
                                onFavoriteTracksClick()
                            }
                        },
                        onPlayClick = onPlayTracks
                    )
                }
            }

            items(
                items = viewModel.favoriteAlbums,
                key = { "album_${it.id}" }
            ) { album ->
                val title = album.title ?: ""
                val label = stringResource(R.string.album)
                val thumbnailUrls = listOfNotNull(album.thumbnailUrl)
                val cacheKey = album.id.takeIf { it.isNotBlank() }?.let(ThumbnailCache::albumKey)
                val coordsHolder = remember { CardCoordinatesHolder() }

                FavoritesCard(
                    modifier = Modifier.onGloballyPositioned { coordsHolder.coordinates = it },
                    title = title,
                    label = label,
                    icon = IconSource.Vector(imageVector = Icons.Default.MusicNote),
                    thumbnailUrls = thumbnailUrls,
                    thumbnailCacheKeys = listOf(cacheKey),
                    onClick = {
                        val opened = expandController?.open(
                            target = FavoriteExpandTarget.Album(album.id),
                            cardCoordinates = coordsHolder.coordinates,
                            cardColor = colorPalette.cardColor,
                            title = title,
                            label = label,
                            thumbnailUrl = thumbnailUrls.firstOrNull(),
                            thumbnailCacheKey = cacheKey,
                        ) == true
                        if (!opened) {
                            onFavoriteAlbumClick(album.id)
                        }
                    }
                )
            }

            items(
                items = viewModel.favoriteArtists,
                key = { "artist_${it.id}" }
            ) { artist ->
                val title = artist.name ?: ""
                val label = stringResource(R.string.artist)
                val thumbnailUrls = listOfNotNull(artist.thumbnailUrl)
                val cacheKey = artist.id.takeIf { it.isNotBlank() }?.let(ThumbnailCache::artistKey)
                val coordsHolder = remember { CardCoordinatesHolder() }

                FavoritesCard(
                    modifier = Modifier.onGloballyPositioned { coordsHolder.coordinates = it },
                    title = title,
                    label = label,
                    icon = IconSource.Vector(imageVector = Icons.Default.MusicNote),
                    thumbnailUrls = thumbnailUrls,
                    thumbnailCacheKeys = listOf(cacheKey),
                    onClick = {
                        val opened = expandController?.open(
                            target = FavoriteExpandTarget.Artist(artist.id),
                            cardCoordinates = coordsHolder.coordinates,
                            cardColor = colorPalette.cardColor,
                            title = title,
                            label = label,
                            thumbnailUrl = thumbnailUrls.firstOrNull(),
                            thumbnailCacheKey = cacheKey,
                        ) == true
                        if (!opened) {
                            onFavoriteArtistClick(artist.id)
                        }
                    }
                )
            }
        }
    }
}

