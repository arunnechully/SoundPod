package com.github.soundpod.service

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.soundpod.db
import com.github.soundpod.models.QueuedMediaItem
import com.github.soundpod.query
import com.github.soundpod.utils.mediaItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

class QueuePersistenceManager(
    private val player: Player,
    private val coroutineScope: CoroutineScope
) {
    private data class QueueSnapshot(
        val mediaItems: List<MediaItem>,
        val currentIndex: Int,
        val currentPosition: Long
    )

    private val dbMutex = Mutex()
    private val stateLock = Any()

    private var pendingSnapshot: QueueSnapshot? = null
    private var debounceJob: Job? = null

    private var persistedItems: List<MediaItem> = emptyList()
    private var persistedRowIds: List<Long> = emptyList()
    private var persistedIndex: Int = -1
    private var persistedPosition: Long = 0L

    @Volatile
    var isRestoring: Boolean = false
        private set

    @Volatile
    private var isRestoreComplete: Boolean = false

    val isRestoreFinished: Boolean
        get() = isRestoreComplete

    fun saveQueue(isEnabled: Boolean, immediate: Boolean = false) {
        if (!isEnabled || isRestoring) return

        val mediaItems = player.currentTimeline.mediaItems
        if (mediaItems.isEmpty() && !isRestoreComplete) return
        if (mediaItems.isNotEmpty()) {
            isRestoreComplete = true
        }

        val currentIndex = if (mediaItems.isEmpty()) -1 else player.currentMediaItemIndex
        val currentPosition = if (currentIndex in mediaItems.indices) {
            player.currentPosition.coerceAtLeast(0L)
        } else {
            0L
        }

        enqueueSave(
            snapshot = QueueSnapshot(
                mediaItems = mediaItems,
                currentIndex = currentIndex,
                currentPosition = currentPosition
            ),
            immediate = immediate
        )
    }

    fun savePositionOnly(isEnabled: Boolean) {
        if (!isEnabled || isRestoring || player.mediaItemCount == 0) return

        val currentIndex = player.currentMediaItemIndex
        val currentPosition = player.currentPosition.coerceAtLeast(0L)

        if (currentIndex == persistedIndex && abs(currentPosition - persistedPosition) < POSITION_SAVE_THRESHOLD_MS) {
            return
        }

        val mediaItems = player.currentTimeline.mediaItems
        isRestoreComplete = true
        enqueueSave(
            snapshot = QueueSnapshot(
                mediaItems = mediaItems,
                currentIndex = currentIndex,
                currentPosition = currentPosition
            ),
            immediate = false
        )
    }

    private fun enqueueSave(snapshot: QueueSnapshot, immediate: Boolean) {
        synchronized(stateLock) {
            pendingSnapshot = snapshot
        }

        debounceJob?.cancel()
        if (immediate) {
            debounceJob = null
            query { flushPendingSave() }
        } else {
            debounceJob = coroutineScope.launch {
                delay(SAVE_DEBOUNCE_MS.milliseconds)
                query { flushPendingSave() }
            }
        }
    }

    private suspend fun flushPendingSave() {
        dbMutex.withLock {
            val snapshot = synchronized(stateLock) {
                pendingSnapshot.also { pendingSnapshot = null }
            } ?: return

            if (snapshot.mediaItems.isEmpty()) {
                if (persistedItems.isNotEmpty() || persistedRowIds.isNotEmpty()) {
                    db.clearQueue()
                    persistedItems = emptyList()
                    persistedRowIds = emptyList()
                    persistedIndex = -1
                    persistedPosition = 0L
                }
                return
            }

            if (persistedRowIds.size == snapshot.mediaItems.size &&
                isSameQueue(snapshot.mediaItems, persistedItems)
            ) {
                if (snapshot.currentIndex == persistedIndex &&
                    snapshot.currentPosition == persistedPosition
                ) {
                    return
                }

                if (snapshot.currentIndex in persistedRowIds.indices) {
                    val previousRowId = persistedRowIds.getOrNull(persistedIndex)
                    val currentRowId = persistedRowIds[snapshot.currentIndex]
                    db.updateActivePosition(
                        previousId = previousRowId,
                        currentId = currentRowId,
                        position = snapshot.currentPosition
                    )
                    persistedIndex = snapshot.currentIndex
                    persistedPosition = snapshot.currentPosition
                }
                return
            }

            val queuedMediaItems = snapshot.mediaItems.mapIndexed { index, mediaItem ->
                QueuedMediaItem(
                    mediaItem = mediaItem,
                    position = if (index == snapshot.currentIndex) snapshot.currentPosition else null
                )
            }

            val newRowIds = db.replaceQueue(queuedMediaItems)
            persistedItems = snapshot.mediaItems
            persistedRowIds = newRowIds
            persistedIndex = snapshot.currentIndex
            persistedPosition = snapshot.currentPosition
        }
    }

    fun clearQueue(clearPlayer: Boolean = false) {
        debounceJob?.cancel()
        debounceJob = null
        synchronized(stateLock) {
            pendingSnapshot = null
        }
        isRestoreComplete = true

        if (clearPlayer) {
            coroutineScope.launch(Dispatchers.Main) {
                player.clearMediaItems()
            }
        }

        query {
            dbMutex.withLock {
                db.clearQueue()
                persistedItems = emptyList()
                persistedRowIds = emptyList()
                persistedIndex = -1
                persistedPosition = 0L
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun restoreQueue(isEnabled: Boolean, onRestored: () -> Unit = {}) {
        if (!isEnabled) {
            isRestoreComplete = true
            onRestored()
            return
        }

        query {
            dbMutex.withLock {
                val queuedItems = db.queue()
                if (queuedItems.isEmpty()) {
                    persistedItems = emptyList()
                    persistedRowIds = emptyList()
                    persistedIndex = -1
                    persistedPosition = 0L
                    isRestoreComplete = true
                    withContext(Dispatchers.Main) {
                        onRestored()
                    }
                    return@withLock
                }

                val index = queuedItems.indexOfFirst { it.position != null }.coerceAtLeast(0)
                val position = queuedItems[index].position ?: C.TIME_UNSET

                val restoredMediaItems = queuedItems.map { queuedItem ->
                    val item = queuedItem.mediaItem
                    val extras = Bundle(item.mediaMetadata.extras ?: Bundle.EMPTY).apply {
                        putBoolean(EXTRA_FROM_PERSISTENT_QUEUE, true)
                    }
                    item.buildUpon()
                        .setUri(item.mediaId)
                        .setCustomCacheKey(item.mediaId)
                        .setMediaMetadata(
                            item.mediaMetadata.buildUpon()
                                .setExtras(extras)
                                .build()
                        )
                        .build()
                }

                persistedItems = restoredMediaItems
                persistedRowIds = queuedItems.map { it.id }
                persistedIndex = index
                persistedPosition = position.coerceAtLeast(0L)

                withContext(Dispatchers.Main) {
                    if (player.mediaItemCount > 0) {
                        isRestoreComplete = true
                        return@withContext
                    }

                    isRestoring = true
                    try {
                        player.setMediaItems(restoredMediaItems, index, position)
                        player.prepare()
                    } finally {
                        isRestoring = false
                        isRestoreComplete = true
                    }
                    onRestored()
                }
            }
        }
    }

    private fun isSameQueue(current: List<MediaItem>, persisted: List<MediaItem>): Boolean {
        if (current.size != persisted.size) return false
        for (i in current.indices) {
            val a = current[i]
            val b = persisted[i]
            if (a.mediaId != b.mediaId ||
                a.mediaMetadata.title?.toString() != b.mediaMetadata.title?.toString()
            ) {
                return false
            }
        }
        return true
    }

    companion object {
        private const val EXTRA_FROM_PERSISTENT_QUEUE = "isFromPersistentQueue"
        private const val SAVE_DEBOUNCE_MS = 350L
        private const val POSITION_SAVE_THRESHOLD_MS = 2_000L
    }
}
