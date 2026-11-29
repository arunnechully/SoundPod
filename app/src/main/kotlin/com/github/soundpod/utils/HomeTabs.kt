package com.github.soundpod.utils

import androidx.annotation.StringRes
import com.github.soundpod.R

enum class HomeTab(
    @StringRes val title: Int,
    val key: String,
    val defaultEnabled: Boolean
) {
    Home(R.string.home, showHomeTabKey, defaultEnabled = true),
    Favorites(R.string.favorites, showFavoritesTabKey, defaultEnabled = true),
    Following(R.string.following, showFollowingTabKey, defaultEnabled = true),
    Songs(R.string.songs, showSongsTabKey, defaultEnabled = false),
    Artists(R.string.artists, showArtistsTabKey, defaultEnabled = false),
    Albums(R.string.albums, showAlbumsTabKey, defaultEnabled = false),
    Playlists(R.string.playlists, showPlaylistsTabKey, defaultEnabled = true)
}