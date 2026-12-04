package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.soundpod.models.QueuedMediaItem

interface QueueDao {
    @Query("SELECT * FROM QueuedMediaItem")
    suspend fun queue(): List<QueuedMediaItem>

    @Query("DELETE FROM QueuedMediaItem")
    suspend fun clearQueue()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(queuedMediaItems: List<QueuedMediaItem>)

    @Transaction
    suspend fun replaceQueue(queuedMediaItems: List<QueuedMediaItem>) {
        clearQueue()
        if (queuedMediaItems.isNotEmpty()) {
            insert(queuedMediaItems)
        }
    }

    @Transaction
    suspend fun consumeQueue(): List<QueuedMediaItem> {
        return queue().also { clearQueue() }
    }
}
