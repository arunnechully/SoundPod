package com.github.soundpod.database.dao

import android.database.SQLException
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import com.github.soundpod.models.Event
import com.github.soundpod.models.Song
import kotlinx.coroutines.flow.Flow

interface EventDao {
    @Transaction
    @Query("SELECT Song.* FROM Event JOIN Song ON Song.id = songId WHERE playTime >= :minPlayTimeMs AND blacklistedAt IS NULL GROUP BY songId ORDER BY MAX(timestamp) DESC LIMIT :limit")
    @RewriteQueriesToDropUnusedColumns
    fun history(limit: Int, minPlayTimeMs: Long): Flow<List<Song>>

    @Query("SELECT MAX(timestamp) FROM Event WHERE playTime >= :minPlayTimeMs")
    fun latestQualifiedPlaybackTimestamp(minPlayTimeMs: Long): Flow<Long?>

    @Transaction
    @Query("SELECT Song.* FROM Event JOIN Song ON Song.id = songId WHERE blacklistedAt IS NULL GROUP BY songId ORDER BY SUM(CAST(playTime AS REAL) / (((:now - timestamp) / 86400000) + 1)) DESC LIMIT :limit")
    @RewriteQueriesToDropUnusedColumns
    fun trending(limit: Int, now: Long = System.currentTimeMillis()): Flow<List<Song>>

    @Transaction
    @Query("SELECT Song.* FROM Event JOIN Song ON Song.id = songId WHERE blacklistedAt IS NULL GROUP BY songId ORDER BY SUM(CAST(playTime AS REAL) / (((:now - timestamp) / 86400000) + 1)) DESC LIMIT 1")
    @RewriteQueriesToDropUnusedColumns
    fun trending(now: Long = System.currentTimeMillis()): Flow<Song?>

    @Transaction
    @Query("SELECT Song.* FROM Event JOIN Song ON Song.id = songId WHERE blacklistedAt IS NULL GROUP BY songId ORDER BY timestamp DESC LIMIT :limit")
    fun lastPlayed(limit: Int): Flow<List<Song>>

    @Transaction
    @Query("SELECT Song.* FROM Event JOIN Song ON Song.id = songId WHERE blacklistedAt IS NULL GROUP BY songId ORDER BY timestamp DESC LIMIT 1")
    fun lastPlayed(): Flow<Song?>

    @Query("SELECT COUNT (*) FROM Event")
    fun eventsCount(): Flow<Int>

    @Query("DELETE FROM Event")
    fun clearEvents()

    @Query("DELETE FROM Event WHERE songId = :songId")
    fun clearEventsFor(songId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    @Throws(SQLException::class)
    fun insert(event: Event)
}
