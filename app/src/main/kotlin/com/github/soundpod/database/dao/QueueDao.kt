package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.soundpod.models.QueuedMediaItem

interface QueueDao {
    @Query("SELECT * FROM QueuedMediaItem ORDER BY id ASC")
    suspend fun queue(): List<QueuedMediaItem>

    @Query("DELETE FROM QueuedMediaItem")
    suspend fun clearQueue()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(queuedMediaItems: List<QueuedMediaItem>): List<Long>

    @Query("UPDATE QueuedMediaItem SET position = :position WHERE id = :id")
    suspend fun updatePosition(id: Long, position: Long?)

    @Transaction
    suspend fun updateActivePosition(previousId: Long?, currentId: Long, position: Long) {
        if (previousId != null && previousId != currentId) {
            updatePosition(previousId, null)
        }
        updatePosition(currentId, position)
    }

    @Transaction
    suspend fun replaceQueue(queuedMediaItems: List<QueuedMediaItem>): List<Long> {
        clearQueue()
        return if (queuedMediaItems.isNotEmpty()) {
            insert(queuedMediaItems)
        } else {
            emptyList()
        }
    }

    @Transaction
    suspend fun consumeQueue(): List<QueuedMediaItem> {
        return queue().also { clearQueue() }
    }
}
