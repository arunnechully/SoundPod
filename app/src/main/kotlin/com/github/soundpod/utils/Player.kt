package com.github.soundpod.utils

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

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

fun MediaItem.isRadioQueued(): Boolean =
    mediaMetadata.extras?.getBoolean(EXTRA_RADIO_QUEUED, false) == true

fun MediaItem.isUserQueued(): Boolean =
    mediaMetadata.extras?.getBoolean(EXTRA_USER_QUEUED, false) == true

fun MediaItem.markRadioQueued(): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putBoolean(EXTRA_RADIO_QUEUED, true)
        remove(EXTRA_USER_QUEUED)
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

fun Player.addNext(mediaItem: MediaItem) {
    val queuedItem = mediaItem.markUserQueued()
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        forcePlay(queuedItem)
    } else {
        addMediaItem(currentMediaItemIndex + 1, queuedItem)
    }
}

fun Player.enqueue(mediaItem: MediaItem) {
    val queuedItem = mediaItem.markUserQueued()
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
        forcePlay(queuedItem)
    } else {
        addMediaItem(mediaItemCount, queuedItem)
    }
}

fun Player.enqueue(mediaItems: List<MediaItem>) {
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
