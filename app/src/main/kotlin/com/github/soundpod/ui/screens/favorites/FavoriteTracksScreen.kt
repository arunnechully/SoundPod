package com.github.soundpod.ui.screens.favorites

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.core.ui.LocalAppearance
import com.github.core.ui.adaptiveGlassColor
import com.github.core.ui.adaptiveIconColor
import com.github.core.ui.glassDarkFraction
import com.github.soundpod.R
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.common.CommonSongItem
import com.github.soundpod.ui.components.common.CommonSongList
import com.github.soundpod.ui.components.common.HeaderGlassButton
import com.github.soundpod.ui.components.common.NewScreenLayout
import com.github.soundpod.utils.ThumbnailCache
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
    val isFavoritesLoaded = viewModel.isFavoritesLoaded
    val songItems = viewModel.favoriteSongItems
    val mediaItems = viewModel.favoriteMediaItems
    val items = remember(isFavoritesLoaded, songItems, mediaItems) {
        if (isFavoritesLoaded) {
            songItems.mapIndexed { index, item ->
                CommonSongItem(
                    id = item.song.id,
                    title = item.song.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    mediaItem = mediaItems[index],
                )
            }
        } else {
            emptyList()
        }
    }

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
            CommonSongList(
                headerHeightDp = headerHeightDp,
                headerTitle = headerTitle,
                headerSubtitle = updatedSubtitle,
                thumbnailUrl = firstThumbnailUrl,
                thumbnailCacheKey = firstThumbnailCacheKey,
                items = items,
                totalDurationSeconds = viewModel.totalFavoriteDurationSeconds,
                thumbSizePx = viewModel.listThumbSizePx,
                listState = listState,
                onItemRemove = { item -> viewModel.removeFavorite(item.id) },
            )
        }
    )
}
