package com.github.soundpod.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.github.soundpod.data.SongDetailRepository
import com.github.soundpod.models.SongDetail
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel that tracks the currently playing media item and loads its
 * rich [SongDetail] (including music director, singer, composer, lyricist)
 * from [SongDetailRepository].
 */
class SongDetailViewModel : ViewModel() {

    private val _detail = MutableStateFlow<SongDetail?>(null)
    val detail: StateFlow<SongDetail?> = _detail.asStateFlow()

    private var currentPlayer: Player? = null
    private var fetchJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            loadDetail(mediaItem)
        }
    }

    /** Attach this ViewModel to [player] and immediately load the current song's detail. */
    fun attachPlayer(player: Player?) {
        currentPlayer?.removeListener(playerListener)
        currentPlayer = player
        player?.addListener(playerListener)
        loadDetail(player?.currentMediaItem)
    }

    /** Detach from the current player (safe to call multiple times). */
    fun detachPlayer() {
        currentPlayer?.removeListener(playerListener)
        currentPlayer = null
        fetchJob?.cancel()
    }

    private fun loadDetail(mediaItem: MediaItem?) {
        fetchJob?.cancel()
        val songId = mediaItem?.mediaId
        if (songId.isNullOrBlank()) {
            _detail.value = null
            return
        }
        if (_detail.value?.songId != songId) {
            _detail.value = null
        }
        val fallbackTitle = mediaItem.mediaMetadata.title?.toString()
        val fallbackArtist = mediaItem.mediaMetadata.artist?.toString()
        val fallbackAlbum = mediaItem.mediaMetadata.albumTitle?.toString()

        fetchJob = viewModelScope.launch {
            _detail.value = SongDetailRepository.getSongDetail(
                songId = songId,
                fallbackTitle = fallbackTitle,
                fallbackArtist = fallbackArtist,
                fallbackAlbum = fallbackAlbum,
            )
        }
    }

    override fun onCleared() {
        detachPlayer()
        fetchJob?.cancel()
    }
}
