package com.github.soundpod.ui.screens.favorites

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerPadding
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.models.LocalMenuState
import com.github.soundpod.models.Song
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
        dropDownMenuContent = { dismissMenu ->
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(id = R.string.view_artist),
                        color = colorPalette.text,
                        style = typography.bodyLarge
                    )
                },
                onClick = {
                }
            )

            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(id = R.string.settings),
                        color = colorPalette.text,
                        style = typography.bodyLarge
                    )
                },
                onClick = {
                    dismissMenu()
                }
            )
        },
        content = {
            LazyColumn(
                contentPadding = PaddingValues(top = 12.dp, bottom = playerPadding + 16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "header") {
                    SortingHeader(
                        sortBy = viewModel.sortBy,
                        changeSortBy = { viewModel.sortBy = it },
                        sortByEntries = SongSortBy.entries.toList(),
                        onPlayClick = {
                            binder?.stopRadio()
                            binder?.player?.forcePlayAtIndex(songs.map(Song::asMediaItem), 0)
                        },
                        onShuffleClick = {
                            binder?.stopRadio()
                            binder?.player?.forcePlayAtIndex(
                                songs.shuffled().map(Song::asMediaItem), 0
                            )
                        }
                    )
                }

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
