package com.github.soundpod.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.innertube.Innertube
import com.github.innertube.requests.albumPage
import com.github.soundpod.db
import com.github.soundpod.models.Album
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.utils.asMediaItem
import com.github.soundpod.utils.completed
import com.github.soundpod.utils.isScreenCacheEnabledKey
import com.github.soundpod.utils.preferences
import com.github.soundpod.piper.PiperManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlbumUiState(
    val album: Album? = null,
    val albumPage: Innertube.PlaylistOrAlbumPage? = null,
    val isLoved: Boolean = false,
    val isNotInterested: Boolean = false,
    val isLoading: Boolean = true
)

class AlbumViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumUiState())
    val uiState: StateFlow<AlbumUiState> = _uiState.asStateFlow()

    private var currentBrowseId: String? = null

    fun initAlbum(browseId: String) {
        if (currentBrowseId == browseId) return
        currentBrowseId = browseId

        val isScreenCacheEnabled = com.github.soundpod.appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        if (isScreenCacheEnabled) {
            val cacheKey = "album_$browseId"
            ScreenCache.load<Innertube.PlaylistOrAlbumPage>(cacheKey)?.let { cachedPage ->
                _uiState.update { it.copy(albumPage = cachedPage) }
            }
        }

        viewModelScope.launch {
            db.album(browseId).collect { localAlbum ->
                _uiState.update { 
                    it.copy(
                        album = localAlbum,
                        isLoved = localAlbum?.bookmarkedAt != null,
                        isNotInterested = localAlbum?.blacklistedAt != null,
                        isLoading = localAlbum?.timestamp == null && !browseId.startsWith("local_album:")
                    ) 
                }

                if (localAlbum?.year != null) {
                    PiperManager.cacheAlbumMetadata(
                        albumId = browseId,
                        year = localAlbum.year,
                        albumTitle = localAlbum.title
                    )
                }

                if (localAlbum?.timestamp == null && !browseId.startsWith("local_album:")) {
                    fetchAlbumData(browseId)
                }
            }
        }
    }

    fun onTabSelected(tabIndex: Int) {
        val browseId = currentBrowseId ?: return
        val currentState = _uiState.value

        if (currentState.albumPage == null && tabIndex >= 1 && !browseId.startsWith("local_album:")) {
            fetchAlbumData(browseId)
        }
    }

    private fun fetchAlbumData(browseId: String) {
        val isScreenCacheEnabled = com.github.soundpod.appContext.preferences.getBoolean(isScreenCacheEnabledKey, true)
        viewModelScope.launch(Dispatchers.IO) {
            Innertube.albumPage(browseId = browseId)
                ?.completed()
                ?.onSuccess { currentAlbumPage ->

                    _uiState.update { it.copy(albumPage = currentAlbumPage, isLoading = false) }
                    if (isScreenCacheEnabled) {
                        ScreenCache.save("album_$browseId", currentAlbumPage)
                    }

                    db.clearAlbum(browseId)

                    val currentAlbum = _uiState.value.album
                    val songAlbumMaps = currentAlbumPage.songsPage?.items
                        ?.map(Innertube.SongItem::asMediaItem)
                        ?.onEach { db.insert(it) }
                        ?.mapIndexed { position, mediaItem ->
                            SongAlbumMap(
                                songId = mediaItem.mediaId,
                                albumId = browseId,
                                position = position
                            )
                        } ?: emptyList()

                    db.upsert(
                        Album(
                            id = browseId,
                            title = currentAlbumPage.title,
                            thumbnailUrl = currentAlbumPage.thumbnail?.url,
                            year = currentAlbumPage.year,
                            authorsText = currentAlbumPage.authors?.joinToString("") { it.name ?: "" },
                            artistId = currentAlbumPage.authors?.firstOrNull()?.endpoint?.browseId,
                            shareUrl = currentAlbumPage.url,
                            timestamp = System.currentTimeMillis(),
                            bookmarkedAt = currentAlbum?.bookmarkedAt,
                            blacklistedAt = currentAlbum?.blacklistedAt
                        ),
                        songAlbumMaps
                    )

                    PiperManager.cacheAlbumMetadata(
                        albumId = browseId,
                        year = currentAlbumPage.year,
                        songIds = songAlbumMaps.map { it.songId },
                        albumTitle = currentAlbumPage.title
                    )
                }
        }
    }

    fun toggleLove() {
        val currentAlbum = _uiState.value.album ?: return

        val isCurrentlyLoved = currentAlbum.bookmarkedAt != null
        val newLoved = !isCurrentlyLoved
        val newBookmarkedAt = if (isCurrentlyLoved) null else System.currentTimeMillis()

        _uiState.update { state ->
            state.copy(
                isLoved = newLoved,
                album = currentAlbum.copy(bookmarkedAt = newBookmarkedAt)
            )
        }
        PiperManager.onAlbumLiked(
            albumId = currentAlbum.id,
            albumTitle = currentAlbum.title,
            liked = newLoved
        )
        viewModelScope.launch(Dispatchers.IO) {
            db.update(currentAlbum.copy(bookmarkedAt = newBookmarkedAt))
        }
    }

    fun toggleNotInterested() {
        val browseId = currentBrowseId ?: return
        val state = _uiState.value
        val currentAlbum = state.album
        val isCurrentlyNotInterested = state.isNotInterested
        val updatedIsNotInterested = !isCurrentlyNotInterested
        val newBlacklistedAt = if (isCurrentlyNotInterested) null else System.currentTimeMillis()

        _uiState.update {
            it.copy(
                isNotInterested = updatedIsNotInterested,
                album = it.album?.copy(blacklistedAt = newBlacklistedAt)
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val albumToSave = currentAlbum?.copy(blacklistedAt = newBlacklistedAt) ?: Album(
                id = browseId,
                title = state.albumPage?.title,
                thumbnailUrl = state.albumPage?.thumbnail?.url,
                year = state.albumPage?.year,
                authorsText = state.albumPage?.authors?.joinToString("") { author -> author.name ?: "" },
                artistId = state.albumPage?.authors?.firstOrNull()?.endpoint?.browseId,
                shareUrl = state.albumPage?.url,
                timestamp = System.currentTimeMillis(),
                blacklistedAt = newBlacklistedAt
            )
            db.upsert(albumToSave)

            PiperManager.onAlbumDisliked(
                albumId = browseId,
                albumTitle = albumToSave.title,
                disliked = updatedIsNotInterested
            )
        }
    }
}
