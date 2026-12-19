package com.github.soundpod.database.dao

import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.github.soundpod.models.SongStats
import com.github.soundpod.models.TimeOfDay
import kotlinx.coroutines.flow.Flow

data class SongStatsDisplayItem(
    @Embedded val stats: SongStats,
    val title: String?,
    val artistsText: String?,
)

interface SongStatsDao {
    @Query("SELECT * FROM SongStats WHERE songId = :songId")
    fun songStats(songId: String): Flow<SongStats?>

    @Query("SELECT * FROM SongStats WHERE songId = :songId")
    suspend fun getSongStats(songId: String): SongStats?

    @Query("SELECT * FROM SongStats WHERE repeatCount > 0 ORDER BY repeatCount DESC LIMIT :limit")
    fun mostRepeatedSongs(limit: Int): Flow<List<SongStats>>

    @Query("SELECT * FROM SongStats WHERE totalPlayTimeMs > 0 ORDER BY totalPlayTimeMs DESC LIMIT :limit")
    fun mostPlayedByTime(limit: Int): Flow<List<SongStats>>

    @Query(
        """
        SELECT SongStats.*, Song.title AS title, Song.artistsText AS artistsText
        FROM SongStats
        LEFT JOIN Song ON Song.id = SongStats.songId
        ORDER BY SongStats.totalPlayTimeMs DESC, SongStats.lastPlayedAt DESC
        """
    )
    fun allSongStatsWithSong(): Flow<List<SongStatsDisplayItem>>

    @Query("SELECT * FROM SongStats WHERE artistId = :artistId ORDER BY totalPlayTimeMs DESC")
    fun songStatsByArtist(artistId: String): Flow<List<SongStats>>

    @Query("SELECT * FROM SongStats WHERE albumId = :albumId ORDER BY totalPlayTimeMs DESC")
    fun songStatsByAlbum(albumId: String): Flow<List<SongStats>>

    @Query(
        """
        SELECT * FROM SongStats
        WHERE artistId = :artistId
          AND songId != :excludeSongId
          AND (totalPlayTimeMs > 0 OR repeatCount > 0 OR lastPlayedAt IS NOT NULL)
        ORDER BY totalPlayTimeMs DESC, lastPlayedAt DESC
        LIMIT :limit
        """
    )
    fun otherPlayedSongsByArtist(
        artistId: String,
        excludeSongId: String,
        limit: Int = 20,
    ): Flow<List<SongStats>>

    @Query(
        """
        SELECT * FROM SongStats
        WHERE albumId = :albumId
          AND songId != :excludeSongId
          AND (totalPlayTimeMs > 0 OR repeatCount > 0 OR lastPlayedAt IS NOT NULL)
        ORDER BY totalPlayTimeMs DESC, lastPlayedAt DESC
        LIMIT :limit
        """
    )
    fun otherPlayedSongsByAlbum(
        albumId: String,
        excludeSongId: String,
        limit: Int = 20,
    ): Flow<List<SongStats>>

    @Query(
        """
        SELECT s.* FROM SongStats s
        INNER JOIN SongStats target ON target.songId = :songId
        WHERE s.songId != :songId
          AND (s.totalPlayTimeMs > 0 OR s.repeatCount > 0 OR s.lastPlayedAt IS NOT NULL)
          AND (
              (target.artistId IS NOT NULL AND s.artistId = target.artistId)
              OR (target.albumId IS NOT NULL AND s.albumId = target.albumId)
          )
        ORDER BY s.totalPlayTimeMs DESC, s.lastPlayedAt DESC
        LIMIT :limit
        """
    )
    fun otherPlayedSongsBySameArtistOrAlbum(
        songId: String,
        limit: Int = 20,
    ): Flow<List<SongStats>>

    @Upsert
    suspend fun upsert(songStats: SongStats)

    @Query("UPDATE SongStats SET repeatCount = repeatCount + 1, updatedAt = :updatedAt WHERE songId = :songId")
    suspend fun addRepeatCount(songId: String, updatedAt: Long): Int

    @Transaction
    suspend fun incrementRepeatCount(songId: String, updatedAt: Long = System.currentTimeMillis()) {
        if (addRepeatCount(songId, updatedAt) == 0) {
            upsert(SongStats(songId = songId, repeatCount = 1, updatedAt = updatedAt))
        }
    }

    @Query(
        """
        UPDATE SongStats
        SET skipCount = skipCount + 1,
            quickSkipCount = quickSkipCount + :quickSkipIncrement,
            updatedAt = :updatedAt
        WHERE songId = :songId
        """
    )
    suspend fun addSkipCount(songId: String, quickSkipIncrement: Int, updatedAt: Long): Int

    @Transaction
    suspend fun incrementSkipCount(
        songId: String,
        isQuickSkip: Boolean,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        val quickSkipIncrement = if (isQuickSkip) 1 else 0
        if (addSkipCount(songId, quickSkipIncrement, updatedAt) == 0) {
            upsert(
                SongStats(
                    songId = songId,
                    skipCount = 1,
                    quickSkipCount = quickSkipIncrement,
                    updatedAt = updatedAt,
                )
            )
        }
    }

    @Query("UPDATE SongStats SET totalPlayTimeMs = totalPlayTimeMs + :playTimeMs, updatedAt = :updatedAt WHERE songId = :songId")
    suspend fun addPlayTime(songId: String, playTimeMs: Long, updatedAt: Long): Int

    @Transaction
    suspend fun incrementPlayTime(
        songId: String,
        playTimeMs: Long,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        if (playTimeMs <= 0L) return
        if (addPlayTime(songId, playTimeMs, updatedAt) == 0) {
            upsert(SongStats(songId = songId, totalPlayTimeMs = playTimeMs, updatedAt = updatedAt))
        }
    }

    @Transaction
    suspend fun recordSongPlay(
        songId: String,
        playedAt: Long = System.currentTimeMillis(),
    ) {
        val current = getSongStats(songId) ?: SongStats(songId = songId)
        val bucket = TimeOfDay.fromTimestamp(playedAt)
        val updated = when (bucket) {
            TimeOfDay.MORNING -> current.copy(morningPlays = current.morningPlays + 1)
            TimeOfDay.AFTERNOON -> current.copy(afternoonPlays = current.afternoonPlays + 1)
            TimeOfDay.EVENING -> current.copy(eveningPlays = current.eveningPlays + 1)
            TimeOfDay.NIGHT -> current.copy(nightPlays = current.nightPlays + 1)
        }.copy(
            lastPlayedAt = playedAt,
            updatedAt = playedAt,
        )
        upsert(updated)
    }

    @Transaction
    suspend fun updateSongRelation(
        songId: String,
        albumId: String? = null,
        albumTitle: String? = null,
        artistId: String? = null,
        artistName: String? = null,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        val current = getSongStats(songId) ?: SongStats(songId = songId)
        upsert(
            current.copy(
                albumId = albumId ?: current.albumId,
                albumTitle = albumTitle ?: current.albumTitle,
                artistId = artistId ?: current.artistId,
                artistName = artistName ?: current.artistName,
                updatedAt = updatedAt,
            )
        )
    }
}
