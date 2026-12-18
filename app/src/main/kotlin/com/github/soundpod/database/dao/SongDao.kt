package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Song
import kotlinx.coroutines.flow.Flow

data class FavoriteSongEntry(
    val id: String,
    val likedAt: Long?,
)

interface SongDao {
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY ROWID ASC")
    fun songsByRowIdAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY ROWID DESC")
    fun songsByRowIdDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY title ASC")
    fun songsByTitleAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY title DESC")
    fun songsByTitleDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY totalPlayTimeMs ASC")
    fun songsByPlayTimeAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY totalPlayTimeMs DESC")
    fun songsByPlayTimeDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY artistsText IS NULL, artistsText ASC")
    fun songsByArtistsAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY artistsText DESC")
    fun songsByArtistsDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY ROWID ASC")
    fun localSongsByRowIdAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY ROWID DESC")
    fun localSongsByRowIdDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY title ASC")
    fun localSongsByTitleAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY title DESC")
    fun localSongsByTitleDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY totalPlayTimeMs ASC")
    fun localSongsByPlayTimeAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY totalPlayTimeMs DESC")
    fun localSongsByPlayTimeDesc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY artistsText IS NULL, artistsText ASC")
    fun localSongsByArtistsAsc(): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY artistsText DESC")
    fun localSongsByArtistsDesc(): Flow<List<Song>>

    fun localSongs(sortBy: SongSortBy, sortOrder: SortOrder): Flow<List<Song>> {
        return when (sortBy) {
            SongSortBy.PlayTime -> when (sortOrder) {
                SortOrder.Ascending -> localSongsByPlayTimeAsc()
                SortOrder.Descending -> localSongsByPlayTimeDesc()
            }
            SongSortBy.Title -> when (sortOrder) {
                SortOrder.Ascending -> localSongsByTitleAsc()
                SortOrder.Descending -> localSongsByTitleDesc()
            }
            SongSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> localSongsByRowIdAsc()
                SortOrder.Descending -> localSongsByRowIdDesc()
            }
            SongSortBy.Artist -> when (sortOrder) {
                SortOrder.Ascending -> localSongsByArtistsAsc()
                SortOrder.Descending -> localSongsByArtistsDesc()
            }
        }
    }

    fun songs(sortBy: SongSortBy, sortOrder: SortOrder): Flow<List<Song>> {
        return when (sortBy) {
            SongSortBy.PlayTime -> when (sortOrder) {
                SortOrder.Ascending -> songsByPlayTimeAsc()
                SortOrder.Descending -> songsByPlayTimeDesc()
            }
            SongSortBy.Title -> when (sortOrder) {
                SortOrder.Ascending -> songsByTitleAsc()
                SortOrder.Descending -> songsByTitleDesc()
            }
            SongSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> songsByRowIdAsc()
                SortOrder.Descending -> songsByRowIdDesc()
            }
            SongSortBy.Artist -> when (sortOrder) {
                SortOrder.Ascending -> songsByArtistsAsc()
                SortOrder.Descending -> songsByArtistsDesc()
            }
        }
    }

    @Query("SELECT * FROM Song WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    fun favorites(): Flow<List<Song>>

    @Query("SELECT id, likedAt FROM Song WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    fun favoriteSongEntries(): Flow<List<FavoriteSongEntry>>

    @Query("SELECT * FROM Song WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    suspend fun favoritesOnce(): List<Song>

    suspend fun getSongsByIds(ids: List<String>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        return ids.chunked(500).flatMap { getSongsByIdsChunk(it) }
    }

    @Query("SELECT * FROM Song WHERE id IN (:ids)")
    suspend fun getSongsByIdsChunk(ids: List<String>): List<Song>

    @Query("SELECT * FROM Song WHERE id = :id")
    fun song(id: String): Flow<Song?>

    @Query("SELECT * FROM Song WHERE id = :id")
    suspend fun getSong(id: String): Song?

    @Query("SELECT likedAt FROM Song WHERE id = :songId")
    fun likedAt(songId: String): Flow<Long?>

    @Query("SELECT blacklistedAt FROM Song WHERE id = :songId")
    fun blacklistedAt(songId: String): Flow<Long?>

    @Query("UPDATE Song SET likedAt = :likedAt, blacklistedAt = CASE WHEN :likedAt IS NOT NULL THEN NULL ELSE blacklistedAt END WHERE id = :songId")
    suspend fun like(songId: String, likedAt: Long?): Int

    @Query("UPDATE Song SET blacklistedAt = :blacklistedAt, likedAt = CASE WHEN :blacklistedAt IS NOT NULL THEN NULL ELSE likedAt END WHERE id = :songId")
    suspend fun blacklist(songId: String, blacklistedAt: Long?): Int

    @Query("SELECT * FROM Song WHERE blacklistedAt IS NOT NULL ORDER BY blacklistedAt DESC")
    fun blacklistedSongs(): Flow<List<Song>>

    @Query("SELECT COUNT(*) FROM Song WHERE blacklistedAt IS NOT NULL")
    fun blacklistedSongsCount(): Flow<Int>

    @Query("SELECT id FROM Song WHERE blacklistedAt IS NOT NULL")
    fun blacklistedSongIds(): Flow<List<String>>

    @Query("SELECT id FROM Song WHERE blacklistedAt IS NOT NULL")
    suspend fun getBlacklistedSongIds(): List<String>

    @Transaction
    suspend fun removeBlacklist(songIds: List<String>) {
        songIds.chunked(500).forEach { removeBlacklistChunk(it) }
    }

    @Query("UPDATE Song SET blacklistedAt = NULL WHERE id IN (:songIds)")
    suspend fun removeBlacklistChunk(songIds: List<String>)

    @Query("UPDATE Song SET blacklistedAt = NULL")
    suspend fun clearBlacklist()

    @Query("UPDATE Song SET durationText = :durationText WHERE id = :songId")
    suspend fun updateDurationText(songId: String, durationText: String): Int

    @Query("UPDATE Song SET thumbnailUrl = :thumbnailUrl WHERE id = :songId")
    suspend fun updateThumbnailUrl(songId: String, thumbnailUrl: String?): Int

    @Query("UPDATE Song SET totalPlayTimeMs = totalPlayTimeMs + :addition WHERE id = :id")
    suspend fun incrementTotalPlayTimeMs(id: String, addition: Long)

    @Query("SELECT * FROM Song WHERE (title LIKE :query OR artistsText LIKE :query) AND blacklistedAt IS NULL")
    fun search(query: String): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE blacklistedAt IS NULL ORDER BY RANDOM() LIMIT :limit")
    fun randomSongs(limit: Int): Flow<List<Song>>

    @Query("SELECT * FROM Song WHERE blacklistedAt IS NULL ORDER BY RANDOM() LIMIT 1")
    fun randomSong(): Flow<Song?>

    @Query("SELECT id FROM Song WHERE thumbnailUrl = :url LIMIT 1")
    suspend fun findSongIdByThumbnailUrl(url: String): String?

    @Query("SELECT id FROM Song WHERE thumbnailUrl LIKE :prefix || '%' LIMIT 1")
    suspend fun findSongIdByThumbnailPrefix(prefix: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(song: Song): Long

    @Transaction
    suspend fun removeFavorites(songIds: List<String>) {
        songIds.chunked(500).forEach { removeFavoritesChunk(it) }
    }

    @Query("UPDATE Song SET likedAt = NULL WHERE id IN (:songIds)")
    suspend fun removeFavoritesChunk(songIds: List<String>)

    @Query("UPDATE Song SET likedAt = NULL")
    suspend fun clearFavorites()
}
