@file:OptIn(ExperimentalFoundationApi::class, ExperimentalAnimationApi::class)

package com.github.soundpod.ui.screens.home.style

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.ui.components.ClassicHorizontalTabs
import com.github.soundpod.ui.components.TabItem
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
import com.github.soundpod.utils.appearanceUpdatedKey
import com.github.soundpod.utils.isMixBrowseId
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.updateAvailableKey

@Composable
fun SoundPodHome(
    navController: NavController,
    onSettingsClick: () -> Unit,
    onFavoritesTracksClick: () -> Unit,
    onFavoritesPlaylistClick : () -> Unit,
    onSearchClick: () -> Unit,
    onHistoryClick: () -> Unit,
) {
    val updateAvailable by rememberPreference(updateAvailableKey, false)
    val appearanceUpdated by rememberPreference(appearanceUpdatedKey, false)

    val showSettingsBadge = updateAvailable || appearanceUpdated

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
            OutlinedButton(
                onClick = onSearchClick,
                shape = RoundedCornerShape(60),
                border = BorderStroke(1.dp, Color.Gray),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .height(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.search),
                    tint = colorPalette.text
                )

                Text(
                    text = stringResource(R.string.search),
                    color = colorPalette.text,
                    style = typography.bodyMedium
                )
            }
            OutlinedIconButton(
                onClick = onSettingsClick,
                border = BorderStroke(1.dp, Color.Gray)
            ) {
                BadgedBox(
                    badge = {
                        if (showSettingsBadge) {
                            Badge(
                                modifier = Modifier.size(8.dp),
                                containerColor = Color.Red
                            )
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = stringResource(id = R.string.settings),
                        tint = colorPalette.text
                    )
                }
            }
        }
    ) {
        val tabTitles = activeTabs.map { TabItem(title = it.title) }

            ClassicHorizontalTabs(
                pagerState = pagerState,
                tabs = tabTitles,
                selectedBackgroundColor = colorPalette.accent.copy(alpha = 0.2f),
                selectedContentColor = colorPalette.accent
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
                        onBuiltInPlaylist = {
                            playlistIndex ->
                            if (playlistIndex == BuiltInPlaylist.Favorites.ordinal) {
                                onFavoritesPlaylistClick()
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