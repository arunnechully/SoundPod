@file:OptIn(ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)

package com.github.soundpod.ui.screens.home.style

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.github.core.ui.LocalAppearance
import com.github.soundpod.LocalPlayerServiceBinder
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.enums.PlaylistSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Playlist
import com.github.soundpod.query
import com.github.soundpod.ui.components.CustomDropdownMenu
import com.github.soundpod.ui.components.HorizontalTabs
import com.github.soundpod.ui.components.TextFieldDialog
import com.github.soundpod.ui.components.common.SettingsCard
import com.github.soundpod.ui.components.common.StaticScreenLayout
import com.github.soundpod.ui.navigation.Routes
import com.github.soundpod.ui.screens.home.FollowingScreen
import com.github.soundpod.ui.screens.home.HomeAlbums
import com.github.soundpod.ui.screens.home.HomeArtistList
import com.github.soundpod.ui.screens.home.HomeFavorites
import com.github.soundpod.ui.screens.home.HomePlaylists
import com.github.soundpod.ui.screens.home.HomeSongs
import com.github.soundpod.ui.screens.home.QuickPicks
import com.github.soundpod.utils.HomeTab
import com.github.soundpod.utils.isMixBrowseId
import com.github.soundpod.utils.playlistSortByKey
import com.github.soundpod.utils.playlistSortOrderKey
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.toast
import com.github.soundpod.viewmodels.home.HomePlaylistsViewModel

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun SamsungHome(
    navController: NavController,
    onSettingsClick: () -> Unit,
    onFavoritesTracksClick: () -> Unit,
    onFavoritesClick: () -> Unit = { navController.navigate(route = Routes.Favorites) },
    onSearchClick: () -> Unit,
    onHistoryClick: () -> Unit = { navController.navigate(route = Routes.History) },
) {
    val binder = LocalPlayerServiceBinder.current
    val activityResultLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val context = LocalContext.current
    val resources = LocalResources.current

    val activeTabs = HomeTab.entries.filter { tab ->
        rememberPreference(tab.key, tab.defaultEnabled).value
    }.ifEmpty { listOf(HomeTab.Home) }

    val pagerState = rememberPagerState(initialPage = 0) { activeTabs.size }
    val navigateToAlbum = { browseId: String ->
        navController.navigate(route = Routes.Album(id = browseId))
    }
    val navigateToArtist = { browseId: String ->
        navController.navigate(route = Routes.Artist(id = browseId))
    }

    val (colorPalette) = LocalAppearance.current

    var showDropDown by remember { mutableStateOf(false) }

    var sortBy by rememberPreference(playlistSortByKey, PlaylistSortBy.Name)
    var sortOrder by rememberPreference(playlistSortOrderKey, SortOrder.Ascending)

    val viewModel: HomePlaylistsViewModel = viewModel()

    LaunchedEffect(sortBy, sortOrder) {
        viewModel.loadPlaylists(
            sortBy = sortBy,
            sortOrder = sortOrder
        )
    }

    var isCreatingANewPlaylist by rememberSaveable { mutableStateOf(false) }

    val playlistName = stringResource(R.string.playlist)

    if (isCreatingANewPlaylist) {
        TextFieldDialog(
            title = stringResource(id = R.string.new_playlist),
            hintText = stringResource(id = R.string.playlist_name_hint),
            initialTextInput = "$playlistName %03d".format(viewModel.items.size + 1),
            onDismiss = {
                isCreatingANewPlaylist = false
            },
            onDone = { text ->
                query {
                    db.insert(Playlist(name = text))
                }
                isCreatingANewPlaylist = false
            }
        )
    }

    val currentTab = activeTabs.getOrNull(pagerState.currentPage)

    StaticScreenLayout(
        title = {
            Text(
                text = "SoundPod",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorPalette.accent
            )
        },
        scrollable = false,
        horizontalPadding = 0.dp,
        actions = {
            AnimatedVisibility(
                visible = currentTab == HomeTab.Playlists,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                IconButton(
                    onClick = { isCreatingANewPlaylist = true },
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.add),
                        contentDescription = stringResource(R.string.add_to_playlist),
                        tint = colorPalette.text
                    )
                }
            }
            IconButton(
                onClick = onSearchClick,
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.search),
                    tint = colorPalette.text
                )
            }
            IconButton(
                onClick = { showDropDown = true }
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(id = R.string.more_settings),
                    tint = colorPalette.text
                )
            }
            CustomDropdownMenu(
                expanded = showDropDown,
                onDismissRequest = { showDropDown = false },
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(id = R.string.sound_quality_and_effects),
                            color = colorPalette.text,
                            style = typography.bodyLarge
                        )
                    },
                    onClick = {
                        binder?.player?.audioSessionId?.let { sessionId ->
                            val intent =
                                Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                                    putExtra(
                                        AudioEffect.EXTRA_CONTENT_TYPE,
                                        AudioEffect.CONTENT_TYPE_MUSIC
                                    )
                                }

                            try {
                                activityResultLauncher.launch(intent)
                            } catch (_: ActivityNotFoundException) {
                                context.toast(resources.getString(R.string.equalizer_not_found))
                            }
                        }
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
                        onSettingsClick()
                    }
                )
            }
        }
    ) {
        val tabTitles = activeTabs.map { it.title }
        HorizontalTabs(
            pagerState = pagerState,
            tabs = tabTitles,
            accentColor = colorPalette.accent
        )

        SettingsCard(
            modifier = Modifier.weight(1f)
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 4,
                modifier = Modifier
                    .fillMaxSize()
            ) { page ->
                when (activeTabs[page]) {
                    HomeTab.Home -> QuickPicks(
                        onAlbumClick = navigateToAlbum,
                        onArtistClick = navigateToArtist,
                        onPlaylistClick = { browseId ->
                            navController.navigate(route = Routes.Playlist(id = browseId))
                        },
                        onHistoryViewAllClick = onHistoryClick,
                        onOfflinePlaylistClick = {
                            navController.navigate(route = Routes.BuiltInPlaylist(index = 1))
                        }
                    )

                    HomeTab.Favorites -> HomeFavorites(
                        onFavoriteTracksClick = onFavoritesTracksClick,
                        onFavoriteAlbumClick = navigateToAlbum,
                        onFavoriteArtistClick = navigateToArtist,
                        isEmbedded = true
                    )

                    HomeTab.Following -> FollowingScreen(
                        onArtistClick = navigateToArtist,
                        onAlbumClick = navigateToAlbum
                    )

                    HomeTab.Songs -> HomeSongs(
                        onGoToAlbum = navigateToAlbum,
                        onGoToArtist = navigateToArtist
                    )

                    HomeTab.Artists -> HomeArtistList(
                        onArtistClick = { artist -> navigateToArtist(artist.id) }
                    )

                    HomeTab.Albums -> HomeAlbums(
                        onAlbumClick = { album -> navigateToAlbum(album.id) }
                    )

                    HomeTab.Playlists -> HomePlaylists(
                        onBuiltInPlaylist = { playlistIndex ->
                            if (playlistIndex == BuiltInPlaylist.Favorites.ordinal) {
                                onFavoritesClick()
                            } else {
                                navController.navigate(route = Routes.BuiltInPlaylist(index = playlistIndex))
                            }
                        },
                        onPlaylistClick = { playlist ->
                            val mixBrowseId = playlist.browseId?.takeIf { it.isMixBrowseId() }
                            if (mixBrowseId != null) {
                                navController.navigate(route = Routes.Playlist(id = mixBrowseId))
                            } else {
                                navController.navigate(route = Routes.LocalPlaylist(id = playlist.id))
                            }
                        }
                    )
                }
            }
        }
    }

}