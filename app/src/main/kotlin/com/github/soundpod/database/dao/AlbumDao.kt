package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Update
import androidx.room.Upsert
import com.github.soundpod.enums.AlbumSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Album
import com.github.soundpod.models.Info
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongAlbumMap
import kotlinx.coroutines.flow.Flow

interface AlbumDao {
    @Query("SELECT * FROM Album WHERE id = :id")
    fun album(id: String): Flow<Album?>

    @Query("SELECT * FROM Album WHERE id = :id")
    suspend fun getAlbum(id: String): Album?

    @Query("SELECT timestamp FROM Album WHERE id = :id")
    suspend fun albumTimestamp(id: String): Long?

    @Query("SELECT * FROM Song JOIN SongAlbumMap ON Song.id = SongAlbumMap.songId WHERE SongAlbumMap.albumId = :albumId AND Song.blacklistedAt IS NULL ORDER BY position")
    @RewriteQueriesToDropUnusedColumns
    fun albumSongs(albumId: String): Flow<List<Song>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY title ASC")
    fun albumsByTitleAsc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY year IS NULL, year ASC")
    fun albumsByYearAsc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY bookmarkedAt ASC")
    fun albumsByRowIdAsc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY title DESC")
    fun albumsByTitleDesc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY year DESC")
    fun albumsByYearDesc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY bookmarkedAt DESC")
    fun albumsByRowIdDesc(): Flow<List<Album>>

    fun albums(sortBy: AlbumSortBy, sortOrder: SortOrder): Flow<List<Album>> {
        return when (sortBy) {
            AlbumSortBy.Title -> when (sortOrder) {
                SortOrder.Ascending -> albumsByTitleAsc()
                SortOrder.Descending -> albumsByTitleDesc()
            }
            AlbumSortBy.Year -> when (sortOrder) {
                SortOrder.Ascending -> albumsByYearAsc()
                SortOrder.Descending -> albumsByYearDesc()
            }
            AlbumSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> albumsByRowIdAsc()
                SortOrder.Descending -> albumsByRowIdDesc()
            }
        }
    }

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.title ASC")
    fun localAlbumsByTitleAsc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.title DESC")
    fun localAlbumsByTitleDesc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.year IS NULL, Album.year ASC")
    fun localAlbumsByYearAsc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.year DESC")
    fun localAlbumsByYearDesc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.bookmarkedAt ASC")
    fun localAlbumsByRowIdAsc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.bookmarkedAt DESC")
    fun localAlbumsByRowIdDesc(): Flow<List<Album>>

    fun localAlbums(sortBy: AlbumSortBy, sortOrder: SortOrder): Flow<List<Album>> {
        return when (sortBy) {
            AlbumSortBy.Title -> when (sortOrder) {
                SortOrder.Ascending -> localAlbumsByTitleAsc()
                SortOrder.Descending -> localAlbumsByTitleDesc()
            }
            AlbumSortBy.Year -> when (sortOrder) {
                SortOrder.Ascending -> localAlbumsByYearAsc()
                SortOrder.Descending -> localAlbumsByYearDesc()
            }
            AlbumSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> localAlbumsByRowIdAsc()
                SortOrder.Descending -> localAlbumsByRowIdDesc()
            }
        }
    }

    @Query("DELETE FROM SongAlbumMap WHERE albumId = :id")
    suspend fun clearAlbum(id: String)

    @Query("SELECT albumId AS id, title AS name FROM Album JOIN SongAlbumMap ON id = albumId WHERE songId = :songId")
    suspend fun songAlbumInfo(songId: String): Info?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAlbums(albums: List<Album>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongAlbumMaps(songAlbumMaps: List<SongAlbumMap>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(album: Album, songAlbumMap: SongAlbumMap)

    @Update
    suspend fun update(album: Album)

    @Upsert
    suspend fun upsert(album: Album)

    @Query("SELECT blacklistedAt FROM Album WHERE id = :id")
    fun blacklistedAlbumAt(id: String): Flow<Long?>

    @Query("UPDATE Album SET blacklistedAt = :blacklistedAt WHERE id = :id")
    suspend fun blacklistAlbum(id: String, blacklistedAt: Long?): Int

    @Query("SELECT * FROM Album WHERE blacklistedAt IS NOT NULL")
    fun blacklistedAlbums(): Flow<List<Album>>

    @Query("SELECT id FROM Album WHERE blacklistedAt IS NOT NULL")
    suspend fun getBlacklistedAlbumIds(): List<String>

    @Upsert
    suspend fun upsert(album: Album, songAlbumMaps: List<SongAlbumMap>)

    @Upsert
    suspend fun upsert(songAlbumMap: SongAlbumMap)
}
