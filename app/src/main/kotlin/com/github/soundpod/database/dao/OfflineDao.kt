package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomWarnings
import androidx.room.Transaction
import com.github.soundpod.models.DownloadedSong
import com.github.soundpod.models.Format
import com.github.soundpod.models.PrecachedSong
import com.github.soundpod.models.SongWithContentLength
import kotlinx.coroutines.flow.Flow

interface OfflineDao {
    @Query("SELECT * FROM Format WHERE songId = :songId")
    fun format(songId: String): Flow<Format?>

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT Song.*, contentLength FROM Song LEFT JOIN Format ON id = songId WHERE Song.blacklistedAt IS NULL ORDER BY Song.ROWID DESC")
    fun songsWithContentLength(): Flow<List<SongWithContentLength>>

    @Query("SELECT loudnessDb FROM Format WHERE songId = :songId")
    fun loudnessDb(songId: String): Flow<Float?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(format: Format)

    @Query("SELECT id FROM PrecachedSong")
    fun precachedSongIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(precachedSong: PrecachedSong)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(downloadedSong: DownloadedSong)

    @Query("UPDATE PrecachedSong SET timestamp = :timestamp WHERE id = :id")
    suspend fun updatePrecachedTimestamp(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM PrecachedSong WHERE id = :id")
    suspend fun deletePrecachedSong(id: String)

    @Query("DELETE FROM DownloadedSong WHERE id = :id")
    suspend fun deleteDownloadedSong(id: String)

    @Query("SELECT * FROM PrecachedSong WHERE timestamp < :threshold")
    suspend fun oldPrecachedSongs(threshold: Long): List<PrecachedSong>

    @Query("SELECT id FROM DownloadedSong")
    fun downloadedSongIds(): Flow<List<String>>

    @Query("SELECT Song.*, contentLength, downloadedAt FROM Song JOIN DownloadedSong ON Song.id = DownloadedSong.id LEFT JOIN Format ON Song.id = Format.songId WHERE Song.blacklistedAt IS NULL ORDER BY downloadedAt DESC")
    fun downloadedSongs(): Flow<List<SongWithContentLength>>

    @Query("SELECT EXISTS(SELECT 1 FROM DownloadedSong WHERE id = :id)")
    fun isDownloaded(id: String): Flow<Boolean>

    @Transaction
    suspend fun removeOffline(songIds: List<String>) {
        if (songIds.isEmpty()) return
        songIds.chunked(500).forEach { chunk ->
            removeOfflineFormatsChunk(chunk)
            removePrecachedSongsChunk(chunk)
            removeDownloadedSongsChunk(chunk)
        }
    }

    @Transaction
    suspend fun clearOfflineAll() {
        clearOfflineAllFormats()
        clearPrecachedSongs()
        clearDownloadedSongs()
    }

    @Transaction
    suspend fun removeOfflineFormats(songIds: List<String>) {
        songIds.chunked(500).forEach { removeOfflineFormatsChunk(it) }
    }

    @Query("DELETE FROM Format WHERE songId IN (:songIds)")
    suspend fun removeOfflineFormatsChunk(songIds: List<String>)

    @Query("DELETE FROM Format")
    suspend fun clearOfflineAllFormats()

    @Transaction
    suspend fun removePrecachedSongs(songIds: List<String>) {
        songIds.chunked(500).forEach { removePrecachedSongsChunk(it) }
    }

    @Query("DELETE FROM PrecachedSong WHERE id IN (:songIds)")
    suspend fun removePrecachedSongsChunk(songIds: List<String>)

    @Query("DELETE FROM PrecachedSong")
    suspend fun clearPrecachedSongs()

    @Transaction
    suspend fun removeDownloadedSongs(songIds: List<String>) {
        songIds.chunked(500).forEach { removeDownloadedSongsChunk(it) }
    }

    @Query("DELETE FROM DownloadedSong WHERE id IN (:songIds)")
    suspend fun removeDownloadedSongsChunk(songIds: List<String>)

    @Query("DELETE FROM DownloadedSong")
    suspend fun clearDownloadedSongs()
}
