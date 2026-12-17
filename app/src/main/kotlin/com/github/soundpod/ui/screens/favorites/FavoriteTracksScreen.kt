package com.github.soundpod.ui.screens.favorites

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.withoutVisualEffect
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
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.viewmodels.favorites.FavoritesViewModel
import kotlinx.coroutines.delay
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
    val firstThumbnailUrl = viewModel.favoriteSongs
        .firstOrNull { !it.thumbnailUrl.isNullOrBlank() }
        ?.thumbnailUrl
    val listState = rememberLazyListState()
    var availableListHeightPx by remember { mutableFloatStateOf(0f) }
    val canScroll by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleItems = layoutInfo.visibleItemsInfo
            if (totalItems == 0 || visibleItems.isEmpty() || availableListHeightPx <= 0f) {
                false
            } else if (listState.canScrollBackward || listState.canScrollForward || (visibleItems.size < totalItems)) {
                true
            } else {
                val contentBottomPx = visibleItems.last().let { it.offset + it.size } +
                    layoutInfo.afterContentPadding
                contentBottomPx > (availableListHeightPx + 2f)
            }
        }
    }

    val screenOverscrollEffect = rememberOverscrollEffect()
    val listOverscrollEffect = remember(screenOverscrollEffect) {
        screenOverscrollEffect?.withoutVisualEffect()
    }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lastUpdatedAt = viewModel.lastUpdatedAt
    LaunchedEffect(lastUpdatedAt) {
        if (lastUpdatedAt == null) return@LaunchedEffect
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1.minutes)
        }
    }
    val updatedSubtitle = if (viewModel.favoriteSongs.isNotEmpty() && lastUpdatedAt != null) {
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

    NewScreenLayout(
        headerTitle = stringResource(R.string.favorite_tracks),
        headerSubtitle = updatedSubtitle,
        thumbnailUrl = firstThumbnailUrl,
        onBackClick = onBackClick,
        scrollEnabled = canScroll,
        onAvailableListHeightPx = { availableListHeightPx = it },
        overscrollEffect = screenOverscrollEffect,
        isContentScrollable = { listState.canScrollForward || listState.canScrollBackward },
        actions = {
            val shareInteractionSource = remember { MutableInteractionSource() }
            val moreInteractionSource = remember { MutableInteractionSource() }
            var showDropDown by remember { mutableStateOf(value = false) }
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
                                onClick = {
                                    showDropDown = false
                                },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Sort By",
                                            color = colorPalette.text,
                                            style = typography.bodyLarge,
                                        )
                                    },
                                    onClick = {
                                        showDropDown = false
                                    },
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
                    viewModel = viewModel,
                    listState = listState,
                    scrollEnabled = canScroll,
                    overscrollEffect = listOverscrollEffect,
                )
            }
        }
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun FavoriteSongsList(
    viewModel: FavoritesViewModel,
    listState: LazyListState,
    scrollEnabled: Boolean,
    overscrollEffect: OverscrollEffect?,
) {
    val (colorPalette) = LocalAppearance.current
    val binder = LocalPlayerServiceBinder.current
    val items = viewModel.favoriteSongItems
    val mediaItems = viewModel.favoriteMediaItems
    val thumbSizePx = viewModel.listThumbSizePx
    val dividerColor = colorPalette.text.copy(alpha = 0.22f)
    var revealedSongId by remember { mutableStateOf<String?>(null) }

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
                            onClick = {
                                if (mediaItems.isNotEmpty()) {
                                    binder?.stopRadio()
                                    binder?.player?.forcePlayFromBeginning(mediaItems.shuffled())
                                }
                            },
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
                            onClick = {
                                if (mediaItems.isNotEmpty()) {
                                    binder?.stopRadio()
                                    binder?.player?.forcePlayFromBeginning(mediaItems)
                                }
                            },
                            shape = CircleShape,
                            colors = playButtonColors,
                            elevation = null,
                            contentPadding = PaddingValues(horizontal = 32.dp),
                            modifier = Modifier
                                .height(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.play),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.play),
                                style = typography.labelLarge
                            )
                        }

                        FilledIconButton(
                            onClick = {
                                val downloadManager = binder?.downloadManager ?: return@FilledIconButton
                                mediaItems.forEach { item ->
                                    if (!downloadManager.isDownloaded(item.mediaId)) {
                                        downloadManager.download(item)
                                    }
                                }
                            },
                            shape = CircleShape,
                            colors = iconButtonColors,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.download),
                                contentDescription = stringResource(id = R.string.download),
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
                        revealedSongId = if (revealed) {
                            item.song.id
                        } else if (revealedSongId == item.song.id) {
                            null
                        } else {
                            revealedSongId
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
                        viewModel.removeFavorite(item.song.id)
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
                val totalSeconds = viewModel.totalFavoriteDurationSeconds
                val totalMinutes = totalSeconds / 60L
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
                    totalSeconds > 0L -> pluralStringResource(
                        R.plurals.number_of_seconds,
                        totalSeconds.toInt(),
                        totalSeconds.toInt(),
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
