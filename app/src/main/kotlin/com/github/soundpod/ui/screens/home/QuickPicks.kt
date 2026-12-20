package com.github.soundpod.ui.screens.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.ShimmerHost
import com.github.soundpod.ui.components.TextPlaceholder
import com.github.soundpod.ui.items.AlbumItem
import com.github.soundpod.ui.items.ArtistItem
import com.github.soundpod.ui.items.ItemContainer
import com.github.soundpod.ui.items.ItemPlaceholder
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.ui.items.PlaylistItem
import com.github.soundpod.ui.items.SongItem
import com.github.soundpod.ui.screens.player.bounceClick
import com.github.soundpod.ui.styling.Dimensions
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlay
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.quickPicksCustomGenreKey
import com.github.soundpod.utils.quickPicksSourceKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.rememberThumbnailRequest
import com.github.soundpod.viewmodels.home.QuickPicksViewModel
import java.io.IOException

@ExperimentalFoundationApi
@ExperimentalAnimationApi
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun QuickPicks(
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (String) -> Unit,
    onHistoryViewAllClick: () -> Unit,
    onOfflinePlaylistClick: () -> Unit
) {
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val playerPadding = LocalPlayerPadding.current
    val (colorPalette) = LocalAppearance.current

    val viewModel: QuickPicksViewModel = viewModel()
    val quickPicksSource by rememberPreference(quickPicksSourceKey, QuickPicksSource.Default)
    val quickPicksCustomGenre by rememberPreference(quickPicksCustomGenreKey, "ROCK")

    val songThumbnailSizeDp = Dimensions.thumbnails.song
    val itemSize = 108.dp + 2 * 8.dp
    val quickPicksLazyGridState = rememberLazyGridState()
    val quickPicksSnapFlingBehavior = rememberSnapFlingBehavior(
        lazyGridState = quickPicksLazyGridState,
        snapPosition = SnapPosition.Start,
    )
    val sectionTextModifier = Modifier
        .padding(horizontal = 16.dp)
        .padding(bottom = 8.dp)

    val authState by com.github.soundpod.service.YouTubeSessionManager.authState.collectAsState()
    val useFullYouTubeHome = authState.isLoggedIn && quickPicksSource == QuickPicksSource.Default
    val lastObservedAuthRevision =
        remember { androidx.compose.runtime.mutableIntStateOf(authState.authRevision) }
    val latestPlayback = if (quickPicksSource == QuickPicksSource.Default) {
        viewModel.latestQualifiedPlaybackTimestamp
    } else null
    LaunchedEffect(
        quickPicksSource,
        quickPicksCustomGenre,
        latestPlayback,
        authState.authRevision,
        useFullYouTubeHome,
    ) {
        val authChanged = authState.authRevision != lastObservedAuthRevision.intValue
        lastObservedAuthRevision.intValue = authState.authRevision
        if (useFullYouTubeHome) {
            viewModel.loadYouTubeHome(forceRefresh = authChanged)
        } else {
            if (authChanged) viewModel.resetYouTubeHomeState()
            viewModel.loadQuickPicks(
                quickPicksSource = quickPicksSource,
                forceRefresh = quickPicksSource == QuickPicksSource.Custom || authChanged
            )
        }
    }

    if (useFullYouTubeHome) {
        YouTubeHomeFeed(
            viewModel = viewModel,
            onAlbumClick = onAlbumClick,
            onArtistClick = onArtistClick,
            onPlaylistClick = onPlaylistClick,
            onOfflinePlaylistClick = onOfflinePlaylistClick,
        )
        return
    }

    LaunchedEffect(viewModel.relatedPageResult) {
        viewModel.relatedPageResult?.getOrNull()?.songs?.let { songs ->
            binder?.preCacheManager?.preCache(songs.take(12).map(Innertube.SongItem::asMediaItem))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 16.dp + playerPadding)
    ) {
        val result = viewModel.relatedPageResult
        val related = result?.getOrNull()
        val error = result?.exceptionOrNull() ?: if (result != null && related == null) Exception("Empty response") else null

        val blacklistedSongIds by remember { db.blacklistedSongIds() }.collectAsState(initial = emptyList())
        val blacklistedSet = remember(blacklistedSongIds) { blacklistedSongIds.toSet() }

        if (related != null) {
            val quickPickSongs = remember(related.songs, blacklistedSet) {
                (related.songs ?: emptyList())
                    .asSequence()
                    .filter { it.key.isNotEmpty() && it.key !in blacklistedSet }
                    .distinctBy { it.key + it.info?.endpoint?.playlistId.orEmpty() }
                    .take(12)
                    .toList()
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, end = 16.dp, bottom = 8.dp)
            ) {
                Text(
                    text = stringResource(id = R.string.quick_picks),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .weight(1f)
                )

                if (quickPickSongs.isNotEmpty()) {
                    QuickPicksHeaderActionButton(
                        text = stringResource(id = R.string.play_all),
                        accentColor = colorPalette.accent,
                        onClick = {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(
                                quickPickSongs.map(Innertube.SongItem::asMediaItem)
                            )
                        }
                    )
                }
            }

            val lastColumnIndex = (quickPickSongs.size - 1) / 4

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val containerWidth = maxWidth
                val useTwoColumns = isLandscape && containerWidth * 0.475f >= 320.dp
                val regularColumnWidth = containerWidth * if (useTwoColumns) 0.475f else 0.9f
                val lastColumnWidth = containerWidth * if (useTwoColumns) 0.525f else 1f

                LazyHorizontalGrid(
                    state = quickPicksLazyGridState,
                    flingBehavior = quickPicksSnapFlingBehavior,
                    rows = GridCells.Fixed(count = 4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((songThumbnailSizeDp + Dimensions.itemsVerticalPadding * 2) * 4)
                ) {
                    itemsIndexed(
                        items = quickPickSongs,
                        key = { _, song -> song.key + song.info?.endpoint?.playlistId.orEmpty() }
                    ) { index, song ->
                        val isLastColumn = index / 4 == lastColumnIndex
                        SongItem(
                            modifier = Modifier
                                .animateItem()
                                .width(if (isLastColumn) lastColumnWidth else regularColumnWidth),
                            song = song,
                            onClick = {
                                val mediaItem = song.asMediaItem
                                binder?.stopRadio()
                                binder?.player?.forcePlay(mediaItem)
                                binder?.setupRadio(
                                    NavigationEndpoint.Endpoint.Watch(videoId = mediaItem.mediaId),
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
            }

            val visibleHistorySongs = remember(viewModel.historySongs, blacklistedSet) {
                viewModel.historySongs.filter { it.id !in blacklistedSet }
            }

            if (visibleHistorySongs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 16.dp, bottom = 8.dp)
                ) {
                    Text(
                        text = stringResource(id = R.string.history),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .weight(1f)
                    )

                    QuickPicksHeaderActionButton(
                        text = stringResource(id = R.string.view_all),
                        accentColor = colorPalette.accent,
                        onClick = onHistoryViewAllClick
                    )
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = visibleHistorySongs, key = { it.id }) { song ->
                        ItemContainer(
                            modifier = Modifier.widthIn(max = itemSize),
                            title = song.title,
                            subtitle = song.artistsText,
                            onClick = {
                                val mediaItem = song.asMediaItem
                                binder?.stopRadio()
                                binder?.player?.forcePlay(mediaItem)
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
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.app_icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(this@BoxWithConstraints.maxWidth / 2),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                                AsyncImage(
                                    model = rememberThumbnailRequest(
                                        url = song.thumbnailUrl,
                                        cacheKey = song.id.takeIf { it.isNotBlank() }
                                            ?.let(ThumbnailCache::songKey),
                                    ),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.clip(MaterialTheme.shapes.large)
                                )
                            }
                        }
                    }
                }
            }

            related.albums?.let { albums ->
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Text(text = stringResource(id = R.string.related_albums), style = MaterialTheme.typography.titleMedium, modifier = sectionTextModifier)
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(items = com.github.soundpod.utils.ArtistAlbumFilter.filterUniqueInnertubeAlbums(albums), key = Innertube.AlbumItem::key) { album ->
                        AlbumItem(modifier = Modifier.widthIn(max = itemSize), album = album, onClick = { onAlbumClick(album.key) })
                    }
                }
            }

            related.artists?.let { artists ->
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Text(text = stringResource(id = R.string.similar_artists), style = MaterialTheme.typography.titleMedium, modifier = sectionTextModifier)
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(items = com.github.soundpod.utils.ArtistAlbumFilter.filterUniqueInnertubeArtists(artists), key = Innertube.ArtistItem::key) { artist ->
                        ArtistItem(modifier = Modifier.widthIn(max = itemSize), artist = artist, onClick = { onArtistClick(artist.key) })
                    }
                }
            }

            related.playlists?.let { playlists ->
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Text(text = stringResource(id = R.string.recommended_playlists), style = MaterialTheme.typography.titleMedium, modifier = sectionTextModifier)
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(items = playlists.filter { it.key.isNotEmpty() }.distinctBy { it.key }, key = Innertube.PlaylistItem::key) { playlist ->
                        PlaylistItem(modifier = Modifier.widthIn(max = itemSize), playlist = playlist, onClick = { onPlaylistClick(playlist.key) })
                    }
                }
            }

        } else {
            Crossfade(targetState = error, label = "RetryAnimation") { currentError ->
                if (currentError != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 64.dp, bottom = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        AsyncImage(
                            model = "file:///android_asset/img/A4.webp",
                            contentDescription = null,
                            modifier = Modifier.size(240.dp)
                        )

                        val errorMessage = if (currentError is IOException) {
                            stringResource(id = R.string.network_error)
                        } else {
                            stringResource(id = R.string.home_error)
                        }

                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    viewModel.relatedPageResult = null
                                    viewModel.loadQuickPicks(quickPicksSource)
                                }
                            ) {
                                Icon(imageVector = Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                Text(text = stringResource(id = R.string.retry))
                            }

                            FilledTonalButton(onClick = onOfflinePlaylistClick) {
                                Icon(imageVector = Icons.Outlined.DownloadForOffline, contentDescription = null)
                                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                Text(text = stringResource(id = R.string.offline))
                            }
                        }
                    }
                } else {
                    ShimmerHost {
                        TextPlaceholder(modifier = sectionTextModifier)
                        repeat(4) { ListItemPlaceholder() }
                        Spacer(modifier = Modifier.height(Dimensions.spacer))
                        TextPlaceholder(modifier = sectionTextModifier)
                        Row(modifier = Modifier.padding(start = 8.dp)) {
                            repeat(4) { ItemPlaceholder(modifier = Modifier.widthIn(max = itemSize)) }
                        }
                        Spacer(modifier = Modifier.height(Dimensions.spacer))
                        TextPlaceholder(modifier = sectionTextModifier)
                        Row(modifier = Modifier.padding(start = 8.dp)) {
                            repeat(4) { ItemPlaceholder(modifier = Modifier.widthIn(max = itemSize), shape = CircleShape) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPicksHeaderActionButton(
    text: String,
    accentColor: Color,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .bounceClick(
                pressedScale = 0.94f,
                rippleColor = accentColor,
                onClick = onClick
            )
            .height(28.dp)
            .border(
                width = 1.dp,
                color = accentColor.copy(alpha = 0.5f),
                shape = CircleShape
            )
            .padding(horizontal = 12.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = accentColor,
            fontWeight = FontWeight.Bold
        )
    }
}
