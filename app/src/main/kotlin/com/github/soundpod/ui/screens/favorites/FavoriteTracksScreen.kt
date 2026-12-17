package com.github.soundpod.ui.screens.favorites

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.OverscrollEffect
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.withoutVisualEffect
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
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
    val firstThumbnailUrl = favoriteSongs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
    val listState = rememberLazyListState()
    var availableListHeightPx by remember { mutableFloatStateOf(0f) }
    val canScroll by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleItems = layoutInfo.visibleItemsInfo
            if (totalItems == 0 || visibleItems.isEmpty() || availableListHeightPx <= 0f) {
                false
            } else if (listState.canScrollBackward || listState.canScrollForward || visibleItems.size < totalItems) {
                true
            } else {
                val last = visibleItems.last()
                (last.offset + last.size + layoutInfo.afterContentPadding) > (availableListHeightPx + 2f)
            }
        }
    }

    val screenOverscrollEffect = rememberOverscrollEffect()
    val listOverscrollEffect = remember(screenOverscrollEffect) {
        screenOverscrollEffect?.withoutVisualEffect()
    }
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

    val onAvailableListHeightPx = remember { { value: Float -> availableListHeightPx = value } }
    val isContentScrollable = remember { { listState.canScrollForward || listState.canScrollBackward } }

    NewScreenLayout(
        headerTitle = stringResource(R.string.favorite_tracks),
        headerSubtitle = updatedSubtitle,
        thumbnailUrl = firstThumbnailUrl,
        onBackClick = onBackClick,
        scrollEnabled = canScroll,
        onAvailableListHeightPx = onAvailableListHeightPx,
        overscrollEffect = screenOverscrollEffect,
        isContentScrollable = isContentScrollable,
        actions = {
            val shareInteractionSource = remember { MutableInteractionSource() }
            val moreInteractionSource = remember { MutableInteractionSource() }
            var showDropDown by remember { mutableStateOf(false) }
            val actionButtonColors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = colorPalette.iconColor,
            )

            ButtonGroup(
                overflowIndicator = {},
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp),
            ) {
                customItem(
                    buttonGroupContent = {
                        FilledIconButton(
                            onClick = { /* share the whole favorite songs */ },
                            shapes = IconButtonShapes(
                                shape = ButtonGroupDefaults.connectedLeadingButtonShape,
                                pressedShape = ButtonGroupDefaults.connectedLeadingButtonPressShape,
                            ),
                            colors = actionButtonColors,
                            interactionSource = shareInteractionSource,
                            modifier = Modifier
                                .size(40.dp)
                                .animateWidth(shareInteractionSource),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.share_ios),
                                contentDescription = stringResource(id = R.string.share),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                    menuContent = {},
                )

                customItem(
                    buttonGroupContent = {
                        val trailingShape = ButtonGroupDefaults.connectedTrailingButtonShape
                        val trailingContainerColor = MaterialTheme.colorScheme.surfaceVariant
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier.animateWidth(moreInteractionSource),
                        ) {
                            FilledIconButton(
                                onClick = { showDropDown = true },
                                shapes = IconButtonShapes(
                                    shape = trailingShape,
                                    pressedShape = ButtonGroupDefaults.connectedTrailingButtonPressShape,
                                ),
                                colors = actionButtonColors,
                                interactionSource = moreInteractionSource,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreHoriz,
                                    contentDescription = stringResource(id = R.string.more_settings),
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            CustomDropdownMenu(
                                expanded = showDropDown,
                                onDismissRequest = { showDropDown = false },
                                expandFromAnchor = true,
                                anchorSize = DpSize(40.dp, 40.dp),
                                anchorShape = trailingShape,
                                anchorColor = trailingContainerColor,
                                anchorIcon = {
                                    Icon(
                                        imageVector = Icons.Default.MoreHoriz,
                                        contentDescription = null,
                                        tint = colorPalette.iconColor,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Add to Playlist",
                                            color = colorPalette.text,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = { showDropDown = false },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Sort By",
                                            color = colorPalette.text,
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
        content = {
            if (viewModel.isFavoritesLoaded) {
                FavoriteSongsList(
                    items = viewModel.favoriteSongItems,
                    mediaItems = viewModel.favoriteMediaItems,
                    totalDurationSeconds = viewModel.totalFavoriteDurationSeconds,
                    thumbSizePx = viewModel.listThumbSizePx,
                    listState = listState,
                    scrollEnabled = canScroll,
                    overscrollEffect = listOverscrollEffect,
                    onRemoveFavorite = viewModel::removeFavorite,
                )
            }
        }
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun FavoriteSongsList(
    items: List<FavoriteSongUiItem>,
    mediaItems: List<MediaItem>,
    totalDurationSeconds: Long,
    thumbSizePx: Int,
    listState: LazyListState,
    scrollEnabled: Boolean,
    overscrollEffect: OverscrollEffect?,
    onRemoveFavorite: (String) -> Unit,
) {
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val dividerColor = remember(colorPalette.text) { colorPalette.text.copy(alpha = 0.22f) }
    var revealedSongId by remember { mutableStateOf<String?>(null) }
    var allSongsDownloaded by remember { mutableStateOf(false) }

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
        userScrollEnabled = scrollEnabled,
        overscrollEffect = overscrollEffect,
        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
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
                    containerColor = colorPalette.iconColor,
                    contentColor = colorPalette.background4,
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
                            Icon(
                                painter = painterResource(id = R.drawable.play),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.play),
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
        if (items.isNotEmpty()) {
            item(
                key = "summary_footer",
                contentType = "summary",
            ) {
                val songCountText = pluralStringResource(
                    id = R.plurals.number_of_songs,
                    count = items.size,
                    items.size,
                )
                val totalMinutes = totalDurationSeconds / 60L
                val hours = (totalMinutes / 60L).toInt()
                val minutes = (totalMinutes % 60L).toInt()
                val durationText = when {
                    hours > 0 && minutes > 0 -> {
                        val hoursPart = pluralStringResource(R.plurals.number_of_hours, hours, hours)
                        val minutesPart = pluralStringResource(R.plurals.number_of_minutes, minutes, minutes)
                        "$hoursPart $minutesPart"
                    }
                    hours > 0 -> pluralStringResource(R.plurals.number_of_hours, hours, hours)
                    minutes > 0 -> pluralStringResource(R.plurals.number_of_minutes, minutes, minutes)
                    totalDurationSeconds > 0L -> pluralStringResource(
                        R.plurals.number_of_seconds,
                        totalDurationSeconds.toInt(),
                        totalDurationSeconds.toInt(),
                    )
                    else -> null
                }
                val summaryText = if (durationText != null) {
                    "$songCountText, $durationText"
                } else {
                    songCountText
                }
                Text(
                    text = summaryText,
                    style = typography.bodySmall,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                )
            }
        }
    }
}
