package com.github.soundpod.ui.screens.favorites

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.InHistoryMediaItemMenu
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.utils.forcePlayFromBeginning
import com.github.soundpod.viewmodels.favorites.FavoriteSongUiItem
import com.github.soundpod.viewmodels.favorites.FavoritesViewModel

@androidx.annotation.OptIn(UnstableApi::class)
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
    val binder = LocalPlayerServiceBinder.current
    val firstThumbnailUrl = viewModel.favoriteSongs
        .firstOrNull { !it.thumbnailUrl.isNullOrBlank() }
        ?.thumbnailUrl

    NewScreenLayout(
        headerTitle = stringResource(R.string.favorite_tracks),
        thumbnailUrl = firstThumbnailUrl,
        onBackClick = onBackClick,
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
        footerHeaderContent = {
            val shuffleInteractionSource = remember { MutableInteractionSource() }
            val playInteractionSource = remember { MutableInteractionSource() }
            val downloadInteractionSource = remember { MutableInteractionSource() }
            val groupIconButtonColors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = colorPalette.iconColor,
            )
            val playButtonColors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = colorPalette.text,
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colorPalette.mainBackground)
                    .padding(top = 4.dp, bottom = 8.dp),
            ) {
                ButtonGroup(
                    overflowIndicator = {},
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    customItem(
                        buttonGroupContent = {
                            FilledIconButton(
                                onClick = {
                                    val mediaItems = viewModel.favoriteMediaItems
                                    if (mediaItems.isNotEmpty()) {
                                        binder?.stopRadio()
                                        binder?.player?.forcePlayFromBeginning(mediaItems.shuffled())
                                    }
                                },
                                shapes = IconButtonShapes(
                                    shape = ButtonGroupDefaults.connectedLeadingButtonShape,
                                    pressedShape = ButtonGroupDefaults.connectedLeadingButtonPressShape,
                                ),
                                colors = groupIconButtonColors,
                                interactionSource = shuffleInteractionSource,
                                modifier = Modifier
                                    .size(44.dp)
                                    .animateWidth(shuffleInteractionSource),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.shuffle),
                                    contentDescription = stringResource(id = R.string.shuffle),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                        menuContent = {},
                    )

                    customItem(
                        buttonGroupContent = {
                            Button(
                                onClick = {
                                    val mediaItems = viewModel.favoriteMediaItems
                                    if (mediaItems.isNotEmpty()) {
                                        binder?.stopRadio()
                                        binder?.player?.forcePlayFromBeginning(mediaItems)
                                    }
                                },
                                shapes = ButtonShapes(
                                    shape = CircleShape,
                                    pressedShape = ButtonGroupDefaults.connectedMiddleButtonPressShape,
                                ),
                                colors = playButtonColors,
                                elevation = null,
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                interactionSource = playInteractionSource,
                                modifier = Modifier
                                    .height(44.dp)
                                    .animateWidth(playInteractionSource),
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
                        },
                        menuContent = {},
                    )

                    customItem(
                        buttonGroupContent = {
                            FilledIconButton(
                                onClick = {
                                    val downloadManager = binder?.downloadManager ?: return@FilledIconButton
                                    viewModel.favoriteMediaItems.forEach { item ->
                                        if (!downloadManager.isDownloaded(item.mediaId)) {
                                            downloadManager.download(item)
                                        }
                                    }
                                },
                                shapes = IconButtonShapes(
                                    shape = ButtonGroupDefaults.connectedTrailingButtonShape,
                                    pressedShape = ButtonGroupDefaults.connectedTrailingButtonPressShape,
                                ),
                                colors = groupIconButtonColors,
                                interactionSource = downloadInteractionSource,
                                modifier = Modifier
                                    .size(44.dp)
                                    .animateWidth(downloadInteractionSource),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.download),
                                    contentDescription = stringResource(id = R.string.download),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                        menuContent = {},
                    )
                }
            }
        },
        content = {
            if (viewModel.isFavoritesLoaded) {
                FavoriteSongsList(
                    viewModel = viewModel,
                    onGoToAlbum = onGoToAlbum,
                    onGoToArtist = onGoToArtist,
                )
            }
        }
    )
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun FavoriteSongsList(
    viewModel: FavoritesViewModel,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
) {
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val playerPadding = LocalPlayerPadding.current
    val items = viewModel.favoriteSongItems
    val mediaItems = viewModel.favoriteMediaItems
    val thumbSizePx = viewModel.listThumbSizePx

    LazyColumn(
        contentPadding = PaddingValues(top = 12.dp, bottom = playerPadding + 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(
            items = items,
            key = { _, item -> item.song.id },
            contentType = { _, _ -> "song" },
        ) { index, item ->
            val onOpenMenu = remember(item.song, onGoToAlbum, onGoToArtist) {
                {
                    menuState.display {
                        InHistoryMediaItemMenu(
                            song = item.song,
                            onDismiss = menuState::hide,
                            onGoToAlbum = onGoToAlbum,
                            onGoToArtist = onGoToArtist,
                        )
                    }
                }
            }
            FavoriteSongRow(
                item = item,
                thumbSizePx = thumbSizePx,
                onClick = {
                    binder?.stopRadio()
                    binder?.player?.forcePlayAtIndex(mediaItems, index)
                },
                onLongClick = onOpenMenu,
            )
        }
    }
}

@Composable
private fun FavoriteSongRow(
    item: FavoriteSongUiItem,
    thumbSizePx: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    var showFallbackIcon by remember(item.thumbnailUrl) {
        mutableStateOf(item.thumbnailUrl == null)
    }
    val imageRequest = remember(item.thumbnailUrl, thumbSizePx) {
        item.thumbnailUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(thumbSizePx)
                .crossfade(false)
                .build()
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(56.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (showFallbackIcon) {
                Icon(
                    painter = painterResource(R.drawable.app_icon),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { showFallbackIcon = false },
                    onError = { showFallbackIcon = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.song.title,
                style = typography.bodyLarge,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotEmpty()) {
                Text(
                    text = item.subtitle,
                    style = typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(onClick = onLongClick) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "More options",
            )
        }
    }
}
