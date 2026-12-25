package com.github.soundpod.ui.screens.favorites

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.core.ui.adaptiveGlassColor
import com.github.core.ui.adaptiveIconColor
import com.github.core.ui.glassDarkFraction
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.utils.DisposableListener
import com.github.soundpod.utils.ThumbnailCache
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.utils.shouldBePlaying
import com.github.soundpod.viewmodels.favorites.FavoriteSongUiItem
import com.github.soundpod.viewmodels.favorites.FavoritesViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlin.time.Duration.Companion.minutes

@Suppress("UNUSED_PARAMETER")
@Composable
fun FavoriteTracksScreen(
    onBackClick: () -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    viewModel: FavoritesViewModel = viewModel(
        viewModelStoreOwner = (LocalActivity.current as? ViewModelStoreOwner)
            ?: checkNotNull(LocalViewModelStoreOwner.current)
    )
) {
    val (colorPalette) = LocalAppearance.current
    val favoriteSongs = viewModel.favoriteSongs
    val firstSongWithThumbnail = favoriteSongs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }
    val firstThumbnailUrl = firstSongWithThumbnail?.thumbnailUrl
    val firstThumbnailCacheKey = firstSongWithThumbnail?.id
        ?.takeIf { it.isNotBlank() }
        ?.let(ThumbnailCache::songKey)
    val listState = rememberLazyListState()
    val lastUpdatedAt = viewModel.lastUpdatedAt
    val hasFavorites = favoriteSongs.isNotEmpty()
    var nowMillis by remember(lastUpdatedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lastUpdatedAt, hasFavorites) {
        if (lastUpdatedAt == null || !hasFavorites) return@LaunchedEffect
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1.minutes)
        }
    }
    val updatedSubtitle = if (hasFavorites && lastUpdatedAt != null) {
        val diffMs = (nowMillis - lastUpdatedAt).coerceAtLeast(0L)
        val totalMinutes = diffMs / 60_000L
        val totalHours = diffMs / 3_600_000L
        val totalDays = diffMs / 86_400_000L
        when {
            totalMinutes < 1L -> stringResource(R.string.updated_just_now)
            totalMinutes < 60L -> stringResource(R.string.updated_ago, "${totalMinutes}m")
            totalHours < 24L -> stringResource(R.string.updated_ago, "${totalHours}h")
            else -> stringResource(R.string.updated_ago, "${totalDays}d")
        }
    } else {
        null
    }

    val headerTitle = stringResource(R.string.favorite_tracks)

    NewScreenLayout(
        title = {
            Text(
                text = headerTitle,
                color = colorPalette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        thumbnailUrl = firstThumbnailUrl,
        listState = listState,
        onBackClick = onBackClick,
        actions = { topBarScrimAlpha ->
            val shareInteractionSource = remember { MutableInteractionSource() }
            val moreInteractionSource = remember { MutableInteractionSource() }
            var showDropDown by remember { mutableStateOf(false) }
            var hideMoreButtonForMorph by remember { mutableStateOf(false) }
            val hasThumbnail = !firstThumbnailUrl.isNullOrBlank()
            val darkGlassFraction = colorPalette.glassDarkFraction(
                hasThumbnail = hasThumbnail,
                scrimAlpha = topBarScrimAlpha,
            )
            val actionContainerColor = colorPalette.adaptiveGlassColor(darkGlassFraction)
            val actionContentColor = colorPalette.adaptiveIconColor(
                hasThumbnail = hasThumbnail,
                scrimAlpha = topBarScrimAlpha,
            )
            val actionButtonColors = IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Transparent,
                contentColor = actionContentColor,
            )
            ButtonGroup(
                overflowIndicator = {},
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp),
            ) {
                customItem(
                    buttonGroupContent = {
                        val leadingShape = ButtonGroupDefaults.connectedLeadingButtonShape
                        val leadingPressedShape =
                            ButtonGroupDefaults.connectedLeadingButtonPressShape
                        HeaderGlassButton(
                            shape = leadingShape,
                            pressedShape = leadingPressedShape,
                            interactionSource = shareInteractionSource,
                            darkGlassFraction = darkGlassFraction,
                            modifier = Modifier
                                .size(40.dp)
                                .animateWidth(shareInteractionSource),
                        ) {
                            FilledIconButton(
                                onClick = { /* share the whole favorite songs */ },
                                shapes = IconButtonShapes(
                                    shape = leadingShape,
                                    pressedShape = leadingPressedShape,
                                ),
                                colors = actionButtonColors,
                                interactionSource = shareInteractionSource,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.share_ios),
                                    contentDescription = stringResource(id = R.string.share),
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    },
                    menuContent = {},
                )

                customItem(
                    buttonGroupContent = {
                        val trailingShape = ButtonGroupDefaults.connectedTrailingButtonShape
                        val trailingPressedShape =
                            ButtonGroupDefaults.connectedTrailingButtonPressShape
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier
                                .size(40.dp)
                                .animateWidth(moreInteractionSource),
                        ) {
                            HeaderGlassButton(
                                shape = trailingShape,
                                pressedShape = trailingPressedShape,
                                interactionSource = moreInteractionSource,
                                darkGlassFraction = darkGlassFraction,
                                modifier = Modifier
                                    .matchParentSize()
                                    .graphicsLayer {
                                        alpha = if (hideMoreButtonForMorph) 0f else 1f
                                    },
                            ) {
                                FilledIconButton(
                                    onClick = { showDropDown = true },
                                    shapes = IconButtonShapes(
                                        shape = trailingShape,
                                        pressedShape = trailingPressedShape,
                                    ),
                                    colors = actionButtonColors,
                                    interactionSource = moreInteractionSource,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreHoriz,
                                        contentDescription = stringResource(id = R.string.more_settings),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            CustomDropdownMenu(
                                expanded = showDropDown,
                                onDismissRequest = { showDropDown = false },
                                expandFromAnchor = true,
                                anchorSize = DpSize(40.dp, 40.dp),
                                anchorShape = trailingShape,
                                anchorColor = actionContainerColor,
                                onAnchorCoveredChange = { hideMoreButtonForMorph = it },
                                darkGlassFraction = darkGlassFraction,
                                anchorIcon = {
                                    Icon(
                                        imageVector = Icons.Default.MoreHoriz,
                                        contentDescription = null,
                                        tint = actionContentColor,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Add to Playlist",
                                            color = actionContentColor,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = { showDropDown = false },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Sort By",
                                            color = actionContentColor,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = { showDropDown = false },
                                )
                            }
                        }
                    },
                    menuContent = {},
                )
            }
        },
        content = { headerHeightDp ->
            FavoriteSongsList(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                headerSubtitle = updatedSubtitle,
                thumbnailUrl = firstThumbnailUrl,
                thumbnailCacheKey = firstThumbnailCacheKey,
                items = if (viewModel.isFavoritesLoaded) viewModel.favoriteSongItems else emptyList(),
                mediaItems = if (viewModel.isFavoritesLoaded) viewModel.favoriteMediaItems else emptyList(),
                totalDurationSeconds = viewModel.totalFavoriteDurationSeconds,
                thumbSizePx = viewModel.listThumbSizePx,
                listState = listState,
                onRemoveFavorite = viewModel::removeFavorite,
            )
        }
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun FavoriteSongsList(
    headerHeightDp: Dp,
    headerTitle: String,
    headerSubtitle: String?,
    thumbnailUrl: String?,
    thumbnailCacheKey: String?,
    items: List<FavoriteSongUiItem>,
    mediaItems: List<MediaItem>,
    totalDurationSeconds: Long,
    thumbSizePx: Int,
    listState: LazyListState,
    onRemoveFavorite: (String) -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val dividerColor = remember(colorPalette.text) { colorPalette.text.copy(alpha = 0.22f) }
    var revealedSongId by remember { mutableStateOf<String?>(null) }
    var allSongsDownloaded by remember { mutableStateOf(false) }

    val player = binder?.player
    var currentMediaId by remember(player) { mutableStateOf(player?.currentMediaItem?.mediaId) }
    var isPlayerPlaying by remember(player) { mutableStateOf(player?.shouldBePlaying == true) }

    player?.DisposableListener {
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentMediaId = mediaItem?.mediaId
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                isPlayerPlaying = player.shouldBePlaying
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isPlayerPlaying = player.shouldBePlaying
            }
        }
    }

    LaunchedEffect(items, binder) {
        val songIds = items.map { it.song.id }
        if (songIds.isEmpty()) {
            allSongsDownloaded = false
            return@LaunchedEffect
        }
        val downloadManager = binder?.downloadManager
        combine(
            db.downloadedSongIds(),
            binder?.downloadChanges?.onStart { emit(Unit) } ?: flowOf(Unit),
        ) { downloadedIds, _ ->
            val downloadedSet = downloadedIds.toHashSet()
            songIds.all { id ->
                id in downloadedSet && downloadManager?.isDownloaded(id) == true
            }
        }.distinctUntilChanged().collect { allSongsDownloaded = it }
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
            val summaryText = if (items.isNotEmpty()) {
                val songCountText = pluralStringResource(
                    id = R.plurals.number_of_songs,
                    count = items.size,
                    items.size,
                )
                val totalMinutes = if (totalDurationSeconds >= 60L) {
                    (totalDurationSeconds + 30L) / 60L
                } else {
                    0L
                }
                val hours = (totalMinutes / 60L).toInt()
                val minutes = (totalMinutes % 60L).toInt()
                val durationText = when {
                    hours > 0 && minutes > 0 -> {
                        val hoursPart =
                            pluralStringResource(R.plurals.number_of_hours, hours, hours)
                        val minutesPart =
                            pluralStringResource(R.plurals.number_of_minutes, minutes, minutes)
                        "$hoursPart $minutesPart"
                    }

                    hours > 0 -> pluralStringResource(R.plurals.number_of_hours, hours, hours)
                    minutes > 0 -> pluralStringResource(
                        R.plurals.number_of_minutes,
                        minutes,
                        minutes
                    )

                    totalDurationSeconds > 0L -> pluralStringResource(
                        R.plurals.number_of_seconds,
                        totalDurationSeconds.toInt(),
                        totalDurationSeconds.toInt(),
                    )

                    else -> null
                }
                if (durationText != null) "$songCountText, $durationText" else songCountText
            } else {
                null
            }
            NewScreenHeader(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                headerSubtitle = headerSubtitle,
                headerSummary = summaryText,
                thumbnailUrl = thumbnailUrl,
                thumbnailCacheKey = thumbnailCacheKey,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (items.isNotEmpty()) {
            item(
                key = "actions_row",
                contentType = "actions",
            ) {
                val iconButtonColors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = colorPalette.iconColor,
                )
                val playButtonColors = ButtonDefaults.buttonColors(
                    containerColor = colorPalette.accent.copy(alpha = 0.8f),
                    contentColor = colorPalette.iconColor,
                )
                val onShuffle = remember(mediaItems, binder) {
                    {
                        if (mediaItems.isNotEmpty()) {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(mediaItems.shuffled())
                        }
                    }
                }
                val onPlay = remember(mediaItems, binder) {
                    {
                        if (mediaItems.isNotEmpty()) {
                            binder?.stopRadio()
                            binder?.player?.forcePlayFromBeginning(mediaItems)
                        }
                    }
                }
                val onDownload = remember(mediaItems, binder) {
                    {
                        val downloadManager = binder?.downloadManager
                        if (downloadManager != null) {
                            mediaItems.forEach { item ->
                                if (!downloadManager.isDownloaded(item.mediaId)) {
                                    downloadManager.download(item)
                                }
                            }
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledIconButton(
                            onClick = onShuffle,
                            shape = CircleShape,
                            colors = iconButtonColors,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.shuffle),
                                contentDescription = stringResource(id = R.string.shuffle),
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Button(
                            onClick = onPlay,
                            shape = CircleShape,
                            colors = playButtonColors,
                            elevation = null,
                            contentPadding = PaddingValues(horizontal = 32.dp),
                            modifier = Modifier.height(44.dp),
                        ) {
                            Text(
                                text = stringResource(id = R.string.play_all),
                                style = typography.labelLarge,
                            )
                        }

                        FilledIconButton(
                            onClick = onDownload,
                            shape = CircleShape,
                            colors = iconButtonColors,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(
                                    id = if (allSongsDownloaded) {
                                        R.drawable.check
                                    } else {
                                        R.drawable.download
                                    }
                                ),
                                contentDescription = stringResource(
                                    id = if (allSongsDownloaded) {
                                        R.string.downloaded
                                    } else {
                                        R.string.download
                                    }
                                ),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    thickness = 0.8.dp,
                    color = dividerColor,
                )
            }
        }
        itemsIndexed(
            items = items,
            key = { _, item -> item.song.id },
            contentType = { _, _ -> "song" },
        ) { index, item ->
            Column(modifier = Modifier.animateItem()) {
                FavoriteTracksItem(
                    item = item,
                    thumbSizePx = thumbSizePx,
                    isRevealed = revealedSongId == item.song.id,
                    isPlaying = isPlayerPlaying && currentMediaId == item.song.id,
                    onRevealChange = { revealed ->
                        revealedSongId = when {
                            revealed -> item.song.id
                            revealedSongId == item.song.id -> null
                            else -> revealedSongId
                        }
                    },
                    onClick = {
                        revealedSongId = null
                        binder?.stopRadio()
                        binder?.player?.forcePlayAtIndex(mediaItems, index)
                    },
                    onRemove = {
                        if (revealedSongId == item.song.id) {
                            revealedSongId = null
                        }
                        onRemoveFavorite(item.song.id)
                    },
                )
                if (index < items.lastIndex) {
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
