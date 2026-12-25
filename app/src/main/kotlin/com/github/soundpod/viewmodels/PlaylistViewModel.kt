package com.github.soundpod.viewmodels

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.github.soundpod.utils.shouldBePlaying
import com.github.soundpod.utils.windows
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class QueueItem(
    val key: Long,
    val songId: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
)

class PlaylistViewModel(private val player: Player) : ViewModel() {

    @Immutable
    data class PlaylistUiState(
        val windows: List<Timeline.Window> = emptyList(),
        val items: List<QueueItem> = emptyList(),
        val currentIndex: Int = -1,
        val isPlaying: Boolean = false
    )

    private val windowKeys = HashMap<Any, Long>()
    private var nextQueueKey = 1L

    private val _uiState = MutableStateFlow(PlaylistUiState())
    val uiState: StateFlow<PlaylistUiState> = _uiState.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val timelineChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
            if (timelineChanged || events.containsAny(
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED
                )
            ) {
                updateState(timelineChanged = timelineChanged)
            }
        }
    }

    init {
        player.addListener(listener)
        updateState(timelineChanged = true)
    }

    private fun updateState(timelineChanged: Boolean) {
        val currentIndex = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex
        val isPlaying = player.shouldBePlaying

        if (!timelineChanged) {
            _uiState.update { current ->
                if ((current.currentIndex == currentIndex) && (current.isPlaying == isPlaying)) {
                    current
                } else {
                    current.copy(
                        currentIndex = currentIndex,
                        isPlaying = isPlaying,
                    )
                }
            }
            return
        }

        val windows = player.currentTimeline.windows
        val activeUids = HashSet<Any>(windows.size)
        val items = ArrayList<QueueItem>(windows.size)
        for (window in windows) {
            val uid = window.uid
            activeUids.add(uid)
            val key = windowKeys.getOrPut(uid) { nextQueueKey++ }
            val mediaItem = window.mediaItem
            val metadata = mediaItem.mediaMetadata
            items.add(
                QueueItem(
                    key = key,
                    songId = mediaItem.mediaId,
                    title = metadata.title?.toString().orEmpty(),
                    subtitle = metadata.artist?.toString().orEmpty(),
                    artworkUrl = metadata.artworkUri?.toString(),
                )
            )
        }
        windowKeys.keys.retainAll(activeUids)

        _uiState.value = PlaylistUiState(
            windows = windows,
            items = items,
            currentIndex = currentIndex,
            isPlaying = isPlaying,
        )
    }

    fun handleItemClick(index: Int) {
        if (player.currentMediaItemIndex == index) {
            if (player.shouldBePlaying) player.pause() else player.play()
        } else {
            if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            player.seekToDefaultPosition(index)
            player.playWhenReady = true
        }
    }

    fun handleItemClickByKey(queueKey: Long) {
        val index = _uiState.value.items.indexOfFirst { it.key == queueKey }
        if (index in 0 until player.mediaItemCount) {
            handleItemClick(index)
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        player.moveMediaItem(fromIndex, toIndex)
    }

    fun removeItem(index: Int) {
        if (index in 0 until player.mediaItemCount) {
            player.removeMediaItem(index)
        }
    }

    fun removeItemByKey(queueKey: Long): Boolean {
        val index = _uiState.value.items.indexOfFirst { it.key == queueKey }
        if (index in 0 until player.mediaItemCount) {
            val wasLastItem = player.mediaItemCount <= 1
            player.removeMediaItem(index)
            return wasLastItem
        }
        return false
    }

    fun clearQueue() {
        player.clearMediaItems()
    }

    fun dispose() {
        player.removeListener(listener)
    }

    override fun onCleared() {
        dispose()
        super.onCleared()
    }
}
