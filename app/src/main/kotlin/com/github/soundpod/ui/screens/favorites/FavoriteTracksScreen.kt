package com.github.soundpod.ui.screens.favorites

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.Song
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.InHistoryMediaItemMenu
import com.github.soundpod.ui.components.common.SortingHeader
import com.github.soundpod.ui.items.LocalSongItem
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.forcePlayAtIndex
import com.github.soundpod.viewmodels.favorites.FavoritesViewModel

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun FavoriteTracksScreen(
    onBackClick: () -> Unit,
    onGoToAlbum: (String) -> Unit,
    onGoToArtist: (String) -> Unit,
    viewModel: FavoritesViewModel = viewModel()
) {
    val binder = LocalPlayerServiceBinder.current
    val menuState = LocalMenuState.current
    val playerPadding = LocalPlayerPadding.current
    val songs = viewModel.favoriteSongs
    val (colorPalette) = LocalAppearance.current

    NewScreenLayout(
        headerTitle = stringResource(R.string.favorite_tracks),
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
        content = {
            LazyColumn(
                contentPadding = PaddingValues(top = 12.dp, bottom = playerPadding + 16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
//                item(key = "header") {
//                    SortingHeader(
//                        sortBy = viewModel.sortBy,
//                        changeSortBy = { viewModel.sortBy = it },
//                        sortByEntries = SongSortBy.entries.toList(),
//                        onPlayClick = {
//                            binder?.stopRadio()
//                            binder?.player?.forcePlayAtIndex(songs.map(Song::asMediaItem), 0)
//                        },
//                        onShuffleClick = {
//                            binder?.stopRadio()
//                            binder?.player?.forcePlayAtIndex(
//                                songs.shuffled().map(Song::asMediaItem), 0
//                            )
//                        }
//                    )
//                }

                itemsIndexed(
                    items = songs,
                    key = { _, song -> song.id }
                ) { index, song ->
                    LocalSongItem(
                        song = song,
                        onClick = {
                            binder?.stopRadio()
                            binder?.player?.forcePlayAtIndex(
                                songs.map(Song::asMediaItem),
                                index
                            )
                        },
                        onLongClick = {
                            menuState.display {
                                InHistoryMediaItemMenu(
                                    song = song,
                                    onDismiss = menuState::hide,
                                    onGoToAlbum = onGoToAlbum,
                                    onGoToArtist = onGoToArtist
                                )
                            }
                        }
                    )
                }
            }
        }
    )
}
