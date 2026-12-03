@file:Suppress("SpellCheckingInspection")

package com.github.soundpod.viewmodels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.requests.searchPage
import com.github.innertube.utils.from
import com.github.soundpod.db
import com.github.soundpod.utils.filterUniqueAlbums
import com.github.soundpod.utils.filterUniqueArtists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class SearchViewModel : ViewModel() {
    var songResults by mutableStateOf<List<Innertube.SongItem>?>(null)
        private set
    var albumResults by mutableStateOf<List<Innertube.AlbumItem>?>(null)
        private set
    var artistResults by mutableStateOf<List<Innertube.ArtistItem>?>(null)
        private set
    var videoResults by mutableStateOf<List<Innertube.VideoItem>?>(null)
        private set
    var playlistResults by mutableStateOf<List<Innertube.PlaylistItem>?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    private var lastSearchedQuery = ""

    fun performSearch(query: String) {
        if (query == lastSearchedQuery && songResults != null) return

        lastSearchedQuery = query

        if (query.isBlank()) {
            songResults = null
            albumResults = null
            artistResults = null
            videoResults = null
            playlistResults = null
            isLoading = false
            return
        }

        isLoading = true

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val songsDeferred = async {
                    runCatching {
                        Innertube.searchPage(
                            query = query,
                            params = Innertube.SearchFilter.Song.value,
                            fromMusicShelfRendererContent = Innertube.SongItem.Companion::from
                        )
                    }.getOrNull()
                }
                val albumsDeferred = async {
                    runCatching {
                        Innertube.searchPage(
                            query = query,
                            params = Innertube.SearchFilter.Album.value,
                            fromMusicShelfRendererContent = Innertube.AlbumItem::from
                        )
                    }.getOrNull()
                }
                val artistsDeferred = async {
                    runCatching {
                        Innertube.searchPage(
                            query = query,
                            params = Innertube.SearchFilter.Artist.value,
                            fromMusicShelfRendererContent = Innertube.ArtistItem::from
                        )
                    }.getOrNull()
                }
                val videosDeferred = async {
                    runCatching {
                        Innertube.searchPage(
                            query = query,
                            params = Innertube.SearchFilter.Video.value,
                            fromMusicShelfRendererContent = Innertube.VideoItem::from
                        )
                    }.getOrNull()
                }
                val playlistsDeferred = async {
                    runCatching {
                        Innertube.searchPage(
                            query = query,
                            params = Innertube.SearchFilter.CommunityPlaylist.value,
                            fromMusicShelfRendererContent = Innertube.PlaylistItem::from
                        )
                    }.getOrNull()
                }
                val innertubeSongs = songsDeferred.await()?.getOrNull()?.items
                val innertubeAlbums = albumsDeferred.await()?.getOrNull()?.items
                val innertubeArtists = artistsDeferred.await()?.getOrNull()?.items
                val innertubeVideos = videosDeferred.await()?.getOrNull()?.items
                val innertubePlaylists = playlistsDeferred.await()?.getOrNull()?.items

                val blacklistedIds = runCatching { db.getBlacklistedSongIds().toSet() }.getOrDefault(emptySet())

                songResults = innertubeSongs
                    ?.filterNot { it.key in blacklistedIds }
                    ?.take(10)
                albumResults = innertubeAlbums
                    ?.filterUniqueAlbums()
                    ?.take(10)
                artistResults = innertubeArtists
                    ?.filterUniqueArtists()
                    ?.take(10)
                playlistResults = innertubePlaylists?.take(10)
                videoResults = innertubeVideos
                    ?.filterNot { it.key in blacklistedIds }
                    ?.take(6)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                isLoading = false
            }
        }
    }
}
