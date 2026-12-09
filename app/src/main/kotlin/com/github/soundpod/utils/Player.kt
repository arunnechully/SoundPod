package com.github.soundpod.utils

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.github.piper.PiperPlaylist
import com.github.piper.SuggestionSource
import com.github.soundpod.piper.PiperManager

val Player.currentWindow: Timeline.Window?
    get() = if (mediaItemCount == 0) null else currentTimeline.getWindow(currentMediaItemIndex, Timeline.Window())

val Timeline.mediaItems: List<MediaItem>
    get() = List(windowCount) {
        getWindow(it, Timeline.Window()).mediaItem
    }

inline val Timeline.windows: List<Timeline.Window>
    get() = List(windowCount) {
        getWindow(it, Timeline.Window())
    }

val Player.shouldBePlaying: Boolean
    get() = !(playbackState == Player.STATE_ENDED || !playWhenReady)

fun Player.seamlessPlay(mediaItem: MediaItem) {
    if (mediaItem.mediaId == currentMediaItem?.mediaId) {
        if (currentMediaItemIndex > 0) removeMediaItems(0, currentMediaItemIndex)
        if (currentMediaItemIndex < mediaItemCount - 1) removeMediaItems(currentMediaItemIndex + 1, mediaItemCount)
    } else {
        forcePlay(mediaItem)
    }
}

fun Player.shuffleQueue() {
    val mediaItems = currentTimeline.mediaItems.toMutableList().apply { removeAt(currentMediaItemIndex) }
    if (currentMediaItemIndex > 0) removeMediaItems(0, currentMediaItemIndex)
    if (currentMediaItemIndex < mediaItemCount - 1) removeMediaItems(currentMediaItemIndex + 1, mediaItemCount)
    addMediaItems(mediaItems.shuffled())
}

fun Player.forcePlay(mediaItem: MediaItem) {
    // If the item already exists in the playlist, just seek to it.
    val existingIndex = (0 until mediaItemCount)
        .firstOrNull { getMediaItemAt(it).mediaId == mediaItem.mediaId }

    if (existingIndex != null) {
        if (playbackState == Player.STATE_IDLE) {
            prepare()
        }
        seekTo(existingIndex, C.TIME_UNSET)
        playWhenReady = true
        return
    }

    // If playlist is empty or playback not active, start normally
    if (mediaItemCount == 0 || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        if (mediaItemCount == 0) {
            setMediaItem(mediaItem)
        } else {
            addMediaItem(mediaItem)
            seekTo(mediaItemCount - 1, C.TIME_UNSET)
        }
        playWhenReady = true
        prepare()
        return
    }

    // Insert right after current song so the upcoming queue is preserved
    val insertIndex = (currentMediaItemIndex + 1).coerceIn(0, mediaItemCount)
    addMediaItem(insertIndex, mediaItem)
    seekTo(insertIndex, C.TIME_UNSET)
    playWhenReady = true
}


fun Player.forcePlayAtIndex(mediaItems: List<MediaItem>, mediaItemIndex: Int) {
    if (mediaItems.isEmpty()) return

    setMediaItems(mediaItems, mediaItemIndex, C.TIME_UNSET)
    playWhenReady = true
    prepare()
}

fun Player.forcePlayFromBeginning(mediaItems: List<MediaItem>) =
    forcePlayAtIndex(mediaItems, 0)

fun Player.forceSeekToPrevious() {
    if (hasPreviousMediaItem() || currentPosition > maxSeekToPreviousPosition) {
        seekToPrevious()
    } else if (mediaItemCount > 0) {
        seekTo(mediaItemCount - 1, C.TIME_UNSET)
    }
}

fun Player.forceSeekToNext() =
    if (hasNextMediaItem()) seekToNext() else seekTo(0, C.TIME_UNSET)

private const val EXTRA_RADIO_QUEUED = "isRadioQueued"
private const val EXTRA_USER_QUEUED = "isUserQueued"
private const val EXTRA_PIPER_SUGGESTED = "isPiperSuggested"
private const val EXTRA_SUGGESTION_SOURCE = "suggestionSource"
private const val EXTRA_SOURCE_PLAYLIST_ID = "sourcePlaylistId"
private const val EXTRA_SOURCE_PLAYLIST_TITLE = "sourcePlaylistTitle"

fun MediaItem.isRadioQueued(): Boolean =
    mediaMetadata.extras?.getBoolean(EXTRA_RADIO_QUEUED, false) == true

fun MediaItem.isUserQueued(): Boolean =
    mediaMetadata.extras?.getBoolean(EXTRA_USER_QUEUED, false) == true

fun MediaItem.isPiperSuggested(): Boolean =
    mediaMetadata.extras?.getBoolean(EXTRA_PIPER_SUGGESTED, false) == true

fun MediaItem.suggestionSource(): SuggestionSource {
    val raw = mediaMetadata.extras?.getString(EXTRA_SUGGESTION_SOURCE)
    if (!raw.isNullOrBlank()) {
        runCatching { return SuggestionSource.valueOf(raw) }
    }
    return if (isPiperSuggested()) SuggestionSource.PIPER else SuggestionSource.UNKNOWN
}

fun MediaItem.withSuggestionSource(source: SuggestionSource): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        if (source == SuggestionSource.UNKNOWN) {
            remove(EXTRA_SUGGESTION_SOURCE)
        } else {
            putString(EXTRA_SUGGESTION_SOURCE, source.name)
        }
        if (source == SuggestionSource.PIPER) {
            putBoolean(EXTRA_PIPER_SUGGESTED, true)
        } else {
            remove(EXTRA_PIPER_SUGGESTED)
        }
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
        .build()
}

fun MediaItem.markPiperSuggested(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putBoolean(EXTRA_PIPER_SUGGESTED, true)
        putString(EXTRA_SUGGESTION_SOURCE, SuggestionSource.PIPER.name)
        remove(EXTRA_USER_QUEUED)
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
        .build()
}

fun MediaItem.markRadioQueued(source: SuggestionSource = SuggestionSource.UNKNOWN): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putBoolean(EXTRA_RADIO_QUEUED, true)
        remove(EXTRA_USER_QUEUED)
        if (source != SuggestionSource.UNKNOWN) {
            putString(EXTRA_SUGGESTION_SOURCE, source.name)
        }
        if (source == SuggestionSource.PIPER) {
            putBoolean(EXTRA_PIPER_SUGGESTED, true)
        } else if (source == SuggestionSource.INNERTUBE) {
            remove(EXTRA_PIPER_SUGGESTED)
        }
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
        .build()
}

fun MediaItem.markUserQueued(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putBoolean(EXTRA_USER_QUEUED, true)
        remove(EXTRA_RADIO_QUEUED)
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
        .build()
}

fun MediaItem.withPlaylistContext(playlistId: String?, playlistTitle: String?): MediaItem {
    val cleanId = playlistId?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTitle = playlistTitle?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanId == null && cleanTitle == null) return this
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        if (cleanId != null) putString(EXTRA_SOURCE_PLAYLIST_ID, cleanId)
        if (cleanTitle != null) putString(EXTRA_SOURCE_PLAYLIST_TITLE, cleanTitle)
    }
    return buildUpon()
        .setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build())
        .build()
}

fun MediaItem.sourcePlaylist(): PiperPlaylist? {
    val extras = mediaMetadata.extras ?: return null
    val id = extras.getString(EXTRA_SOURCE_PLAYLIST_ID)?.trim()?.takeIf { it.isNotEmpty() }
    val title = extras.getString(EXTRA_SOURCE_PLAYLIST_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        title != null -> PiperPlaylist(id = id, title = title)
        id != null -> PiperPlaylist(id = id, title = id)
        else -> null
    }
}

fun Player.addNext(mediaItem: MediaItem) {
    val queuedItem = mediaItem.markUserQueued()
    PiperManager.onTrackEnqueued(mediaItem, playNext = true)
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        forcePlay(queuedItem)
    } else {
        addMediaItem(currentMediaItemIndex + 1, queuedItem)
    }
}

fun Player.enqueue(mediaItem: MediaItem) {
    val queuedItem = mediaItem.markUserQueued()
    PiperManager.onTrackEnqueued(mediaItem, playNext = false)
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        forcePlay(queuedItem)
    } else {
        addMediaItem(mediaItemCount, queuedItem)
    }
}

fun Player.enqueue(mediaItems: List<MediaItem>) {
    mediaItems.forEach { PiperManager.onTrackEnqueued(it, playNext = false) }
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        forcePlayFromBeginning(mediaItems)
    } else {
        addMediaItems(mediaItemCount, mediaItems.map { it.markUserQueued() })
    }
}

fun Player.findNextMediaItemById(mediaId: String): MediaItem? {
    for (i in currentMediaItemIndex until mediaItemCount) {
        if (getMediaItemAt(i).mediaId == mediaId) {
            return getMediaItemAt(i)
        }
    }
    return null
}
