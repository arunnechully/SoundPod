package com.github.soundpod.ui.screens.home

  import android.annotation.SuppressLint
  import androidx.compose.animation.Crossfade
  import androidx.compose.animation.ExperimentalAnimationApi
  import androidx.compose.foundation.ExperimentalFoundationApi
  import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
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
import com.github.piper.InteractionContext
import com.github.piper.ProfileMaturity
import com.github.piper.RecommendationReason
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.Song
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.ui.components.FavoritesCard
import com.github.soundpod.ui.components.HeavyRotationCardArtwork
import com.github.soundpod.ui.components.HistoryCardArtwork
import com.github.soundpod.ui.components.NonQueuedMediaItemMenu
import com.github.soundpod.ui.components.ShimmerHost
import com.github.soundpod.ui.components.TextPlaceholder
import com.github.soundpod.ui.items.AlbumItem
import com.github.soundpod.ui.items.ArtistItem
import com.github.soundpod.ui.items.ItemContainer
import com.github.soundpod.ui.items.ItemPlaceholder
import com.github.soundpod.ui.items.ListItemPlaceholder
import com.github.soundpod.ui.items.LocalSongItem
import com.github.soundpod.ui.items.PlaylistItem
import com.github.soundpod.ui.items.SongItem
import com.github.soundpod.ui.styling.Dimensions
import com.github.soundpod.ui.styling.px
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlay
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.isLandscape
import com.github.soundpod.utils.quickPicksCustomGenreKey
import com.github.soundpod.utils.quickPicksSourceKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.thumbnail
import com.github.soundpod.viewmodels.home.QuickPicksViewModel
import com.github.soundpod.viewmodels.home.TasteInsightsUiState
import java.io.IOException

@SuppressLint("ConfigurationScreenWidthHeight")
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
    val sectionTextModifier = Modifier
        .padding(horizontal = 16.dp)
        .padding(bottom = 8.dp)

    val latestPlayback = if (quickPicksSource == QuickPicksSource.Default) {
        viewModel.latestQualifiedPlaybackTimestamp
    } else null
    LaunchedEffect(quickPicksSource, quickPicksCustomGenre, latestPlayback) {
        viewModel.loadQuickPicks(
            quickPicksSource = quickPicksSource,
            forceRefresh = quickPicksSource == QuickPicksSource.Custom
        )
    }

    LaunchedEffect(viewModel.relatedPageResult) {
        viewModel.relatedPageResult?.getOrNull()?.songs?.let { songs ->
            binder?.preCacheManager?.preCache(songs.map(Innertube.SongItem::asMediaItem))
        }
    }

    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp

    val quickPicksLazyGridItemWidthFactor =
        if (isLandscape && screenWidth * 0.475f >= 320.dp) 0.475f else 0.9f

    val itemInHorizontalGridWidth = screenWidth * quickPicksLazyGridItemWidthFactor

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
        var showTasteDialog by remember { mutableStateOf(false) }
        var showHeavyRotationSheet by remember { mutableStateOf(false) }

        if (showTasteDialog) {
            viewModel.tasteInsights?.let { insights ->
                TasteInsightsDialog(
                    insights = insights,
                    onDismiss = { showTasteDialog = false }
                )
            }
        }

        val visibleHeavyRotationSongs = remember(viewModel.heavyRotationSongs, blacklistedSet) {
            viewModel.heavyRotationSongs.filter { it.id !in blacklistedSet }
        }

        if (showHeavyRotationSheet && visibleHeavyRotationSongs.isNotEmpty()) {
            HeavyRotationBottomSheet(
                songs = visibleHeavyRotationSongs,
                onDismiss = { showHeavyRotationSheet = false },
                onPlayAll = {
                    showHeavyRotationSheet = false
                    PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                    binder?.stopRadio()
                    binder?.player?.forcePlayFromBeginning(visibleHeavyRotationSongs.map { it.asMediaItem })
                },
                onSongClick = { index ->
                    PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                    binder?.stopRadio()
                    binder?.player?.forcePlayAtIndex(
                        visibleHeavyRotationSongs.map { it.asMediaItem },
                        index
                    )
                },
                onSongLongClick = { song ->
                    showHeavyRotationSheet = false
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

        if (related != null) {
            Text(
                text = stringResource(id = R.string.quick_picks),
                style = MaterialTheme.typography.titleMedium,
                modifier = sectionTextModifier.padding(top = 8.dp)
            )

            val gridSongs = (related.songs ?: emptyList())
                .filter { it.key.isNotEmpty() && it.key !in blacklistedSet }
                .distinctBy { it.key + it.info?.endpoint?.playlistId.orEmpty() }

            LazyHorizontalGrid(
                state = quickPicksLazyGridState,
                rows = GridCells.Fixed(count = 4),
                modifier = Modifier
                    .fillMaxWidth()
                    .height((songThumbnailSizeDp + Dimensions.itemsVerticalPadding * 2) * 4)
            ) {
                items(
                    items = gridSongs,
                    key = { it.key + it.info?.endpoint?.playlistId.orEmpty() }
                ) { song ->
                    val reasonLabel = formatQuickPickReason(viewModel.quickPickReasons[song.key])
                    SongItem(
                        modifier = Modifier
                            .animateItem()
                            .width(itemInHorizontalGridWidth),
                        song = song,
                        subtitleSuffix = reasonLabel,
                        onClick = {
                            val mediaItem = song.asMediaItem
                            PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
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

            if (quickPicksSource == QuickPicksSource.Default &&
                (viewModel.vibeChips.isNotEmpty() || viewModel.tasteInsights != null)
            ) {
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = stringResource(id = R.string.your_taste),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = sectionTextModifier.weight(1f)
                    )

                    val visibleVibeSongs = remember(viewModel.activeVibeSongs, blacklistedSet) {
                        viewModel.activeVibeSongs
                            ?.filter { it.key.isNotEmpty() && it.key !in blacklistedSet }
                            ?.distinctBy { it.key + it.info?.endpoint?.playlistId.orEmpty() }
                            .orEmpty()
                    }

                    if (viewModel.selectedVibeId != null && visibleVibeSongs.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                                binder?.stopRadio()
                                binder?.player?.forcePlayFromBeginning(visibleVibeSongs.map { it.asMediaItem })
                            }
                        ) {
                            Text(
                                text = stringResource(id = R.string.play_all),
                                style = MaterialTheme.typography.labelLarge,
                                color = colorPalette.accent,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (viewModel.tasteInsights != null) {
                        IconButton(onClick = { showTasteDialog = true }) {
                            Icon(
                                painter = painterResource(R.drawable.idea),
                                contentDescription = stringResource(id = R.string.your_taste),
                                modifier = Modifier.size(20.dp),
                                tint = colorPalette.accent
                            )
                        }
                    }
                }

                if (viewModel.vibeChips.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        items(items = viewModel.vibeChips, key = { it.id }) { chip ->
                            FilterChip(
                                selected = viewModel.selectedVibeId == chip.id,
                                onClick = { viewModel.selectVibeChip(chip.id) },
                                label = { Text(text = chip.label) }
                            )
                        }
                    }
                }

                if (viewModel.selectedVibeId != null) {
                    val visibleVibeSongs = remember(viewModel.activeVibeSongs, blacklistedSet) {
                        viewModel.activeVibeSongs
                            ?.filter { it.key.isNotEmpty() && it.key !in blacklistedSet }
                            ?.distinctBy { it.key + it.info?.endpoint?.playlistId.orEmpty() }
                            .orEmpty()
                    }
                    if (viewModel.isLoadingVibe && viewModel.activeVibeSongs == null) {
                        ShimmerHost {
                            Row(modifier = Modifier.padding(start = 8.dp)) {
                                repeat(4) { ItemPlaceholder(modifier = Modifier.widthIn(max = itemSize)) }
                            }
                        }
                    } else if (visibleVibeSongs.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = visibleVibeSongs,
                                key = { "vibe_${it.key}_${it.info?.endpoint?.playlistId.orEmpty()}" }
                            ) { song ->
                                ItemContainer(
                                    modifier = Modifier.widthIn(max = itemSize),
                                    title = song.info?.name.orEmpty(),
                                    subtitle = song.authors?.mapNotNull { it.name }?.joinToString(" • "),
                                    onClick = {
                                        val mediaItem = song.asMediaItem
                                        PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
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
                                            model = song.thumbnail?.size(maxWidth.px),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.clip(MaterialTheme.shapes.large)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val visibleHistorySongs = remember(viewModel.historySongs, blacklistedSet) {
                viewModel.historySongs.filter { it.id !in blacklistedSet }
            }
            val showHistoryCard = visibleHistorySongs.isNotEmpty()
            val showHeavyRotationCard =
                quickPicksSource == QuickPicksSource.Default && visibleHeavyRotationSongs.isNotEmpty()

            if (showHistoryCard || showHeavyRotationCard) {
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    if (showHistoryCard) {
                        FavoritesCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(id = R.string.history),
                            subtitle = stringResource(id = R.string.view_all),
                            artwork = { HistoryCardArtwork() },
                            onClick = onHistoryViewAllClick,
                            onPlayClick = {
                                binder?.stopRadio()
                                binder?.player?.forcePlayFromBeginning(visibleHistorySongs.map { it.asMediaItem })
                            }
                        )
                    }

                    if (showHeavyRotationCard) {
                        FavoritesCard(
                            modifier = Modifier.weight(1f),
                            title = stringResource(id = R.string.heavy_rotation),
                            subtitle = pluralStringResource(
                                id = R.plurals.number_of_songs,
                                count = visibleHeavyRotationSongs.size,
                                visibleHeavyRotationSongs.size
                            ),
                            artwork = { HeavyRotationCardArtwork() },
                            onClick = { showHeavyRotationSheet = true },
                            onPlayClick = {
                                PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                                binder?.stopRadio()
                                binder?.player?.forcePlayFromBeginning(visibleHeavyRotationSongs.map { it.asMediaItem })
                            }
                        )
                    }

                    if (!showHistoryCard || !showHeavyRotationCard) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            val visibleRediscoverSongs = remember(viewModel.rediscoverSongs, blacklistedSet) {
                viewModel.rediscoverSongs.filter { it.id !in blacklistedSet }
            }
            if (quickPicksSource == QuickPicksSource.Default && visibleRediscoverSongs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = stringResource(id = R.string.rediscover),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = sectionTextModifier.weight(1f)
                    )

                    TextButton(
                        onClick = {
                            PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(visibleRediscoverSongs.map { it.asMediaItem })
                        }
                    ) {
                        Text(
                            text = stringResource(id = R.string.play_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = colorPalette.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = visibleRediscoverSongs, key = { "rediscover_${it.id}" }) { song ->
                        ItemContainer(
                            modifier = Modifier.widthIn(max = itemSize),
                            title = song.title,
                            subtitle = song.artistsText,
                            onClick = {
                                val mediaItem = song.asMediaItem
                                PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                                binder?.stopRadio()
                                binder?.player?.forcePlay(mediaItem)
                                binder?.setupRadio(
                                    NavigationEndpoint.Endpoint.Watch(videoId = mediaItem.mediaId),
                                    song.title,
                                    song.artistsText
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
                                    model = song.thumbnailUrl?.thumbnail(maxWidth.px),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.clip(MaterialTheme.shapes.large)
                                )
                            }
                        }
                    }
                }
            }

            val visibleOfflineMixSongs = remember(viewModel.offlineMixSongs, blacklistedSet) {
                viewModel.offlineMixSongs.filter { it.id !in blacklistedSet }
            }
            if (quickPicksSource == QuickPicksSource.Default && visibleOfflineMixSongs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(Dimensions.spacer))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = stringResource(id = R.string.offline_mix),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = sectionTextModifier.weight(1f)
                    )

                    TextButton(
                        onClick = {
                            PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(visibleOfflineMixSongs.map { it.asMediaItem })
                        }
                    ) {
                        Text(
                            text = stringResource(id = R.string.play_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = colorPalette.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = visibleOfflineMixSongs, key = { "offline_mix_${it.id}" }) { song ->
                        ItemContainer(
                            modifier = Modifier.widthIn(max = itemSize),
                            title = song.title,
                            subtitle = song.artistsText,
                            onClick = {
                                val mediaItem = song.asMediaItem
                                PiperManager.setPendingInteractionContext(InteractionContext.RECOMMENDATION)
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
                                    model = song.thumbnailUrl?.thumbnail(maxWidth.px),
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
private fun formatQuickPickReason(songReason: PiperManager.QuickPicksSongReason?): String? {
    if (songReason == null) return null
    return when (songReason.reason) {
        RecommendationReason.FOLLOWED_ARTIST -> stringResource(id = R.string.reason_followed_artist)
        RecommendationReason.MATCHING_TAG -> {
            val tag = songReason.matchedTag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            stringResource(
                id = R.string.reason_matching_tag,
                tag.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
            )
        }
        RecommendationReason.DECADE_MATCH -> {
            val year = songReason.releaseYear ?: return null
            val decade = (year / 10) * 10
            stringResource(id = R.string.reason_decade_vibe, "${decade}s")
        }
        RecommendationReason.FAVORITE_ARTIST -> stringResource(id = R.string.reason_favorite_artist)
        RecommendationReason.FAVORITE_ALBUM -> stringResource(id = R.string.reason_favorite_album)
        RecommendationReason.CONTEXT_MATCH -> stringResource(id = R.string.reason_context_match)
        RecommendationReason.SESSION_FLOW -> stringResource(id = R.string.reason_session_flow)
        RecommendationReason.SEARCHED_INTENT -> stringResource(id = R.string.reason_search_intent)
        RecommendationReason.SIMILAR_TO_SEED,
        RecommendationReason.TASTE_MATCH -> stringResource(id = R.string.reason_similar_vibe)
        RecommendationReason.REPEATED_TRACK,
        RecommendationReason.COMPLETED_OFTEN,
        RecommendationReason.LIKED_TRACK -> stringResource(id = R.string.reason_on_repeat)
        RecommendationReason.FRESH_DISCOVERY,
        RecommendationReason.EXPLORATION_PICK -> stringResource(id = R.string.reason_new_discovery)
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TasteInsightsDialog(
    insights: TasteInsightsUiState,
    onDismiss: () -> Unit
) {
    val statusText = when (insights.maturity) {
        ProfileMaturity.COLD_START -> stringResource(id = R.string.taste_status_learning)
        ProfileMaturity.WARMING_UP -> stringResource(id = R.string.taste_status_warming)
        ProfileMaturity.PERSONALIZED -> stringResource(id = R.string.taste_status_personalized)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(id = R.string.your_taste))
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )

                val hasAnyDetails = insights.topGenresAndMoods.isNotEmpty() ||
                    insights.topEras.isNotEmpty() ||
                    insights.topArtistsForBucket.isNotEmpty()

                if (!hasAnyDetails) {
                    Text(
                        text = stringResource(id = R.string.taste_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (insights.topGenresAndMoods.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(id = R.string.taste_genres_and_moods),
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                insights.topGenresAndMoods.forEach { tag ->
                                    AssistChip(
                                        onClick = {},
                                        label = { Text(text = tag) }
                                    )
                                }
                            }
                        }
                    }

                    if (insights.topEras.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(id = R.string.taste_favorite_eras),
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                insights.topEras.forEach { era ->
                                    AssistChip(
                                        onClick = {},
                                        label = { Text(text = "${era}s") }
                                    )
                                }
                            }
                        }
                    }

                    if (insights.topArtistsForBucket.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(id = R.string.taste_right_now),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = insights.topArtistsForBucket.joinToString(" • "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.close))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeavyRotationBottomSheet(
    songs: List<Song>,
    onDismiss: () -> Unit,
    onPlayAll: () -> Unit,
    onSongClick: (Int) -> Unit,
    onSongLongClick: (Song) -> Unit
) {
    val (colorPalette) = LocalAppearance.current

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
            ) {
                Text(
                    text = stringResource(id = R.string.heavy_rotation),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onPlayAll) {
                    Text(
                        text = stringResource(id = R.string.play_all),
                        style = MaterialTheme.typography.labelLarge,
                        color = colorPalette.accent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(
                    items = songs,
                    key = { _, song -> "heavy_rotation_${song.id}" }
                ) { index, song ->
                    LocalSongItem(
                        song = song,
                        onClick = { onSongClick(index) },
                        onLongClick = { onSongLongClick(song) }
                    )
                }
            }
        }
    }
}
