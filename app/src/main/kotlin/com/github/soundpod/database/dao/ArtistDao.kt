package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Update
import androidx.room.Upsert
import com.github.soundpod.enums.ArtistSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.Info
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongArtistMap
import kotlinx.coroutines.flow.Flow

interface ArtistDao {
    @Query("SELECT * FROM Artist WHERE followedAt IS NOT NULL ORDER BY followedAt DESC")
    fun followedArtists(): Flow<List<Artist>>

    @Query("SELECT * FROM Artist WHERE followedAt IS NOT NULL AND id NOT LIKE 'local_artist:%'")
    suspend fun followedRemoteArtists(): List<Artist>

    @Query("SELECT * FROM Artist WHERE id = :id")
    fun artist(id: String): Flow<Artist?>

    @Query("SELECT * FROM Artist WHERE bookmarkedAt IS NOT NULL ORDER BY name DESC")
    fun artistsByNameDesc(): Flow<List<Artist>>

    @Query("SELECT * FROM Artist WHERE bookmarkedAt IS NOT NULL ORDER BY name ASC")
    fun artistsByNameAsc(): Flow<List<Artist>>

    @Query("SELECT * FROM Artist WHERE bookmarkedAt IS NOT NULL ORDER BY bookmarkedAt DESC")
    fun artistsByRowIdDesc(): Flow<List<Artist>>

    @Query("SELECT * FROM Artist WHERE bookmarkedAt IS NOT NULL ORDER BY bookmarkedAt ASC")
    fun artistsByRowIdAsc(): Flow<List<Artist>>

    fun artists(sortBy: ArtistSortBy, sortOrder: SortOrder): Flow<List<Artist>> {
        return when (sortBy) {
            ArtistSortBy.Name -> when (sortOrder) {
                SortOrder.Ascending -> artistsByNameAsc()
                SortOrder.Descending -> artistsByNameDesc()
            }
            ArtistSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> artistsByRowIdAsc()
                SortOrder.Descending -> artistsByRowIdDesc()
            }
        }
    }

    @Query("SELECT Artist.* FROM Artist JOIN SongArtistMap ON Artist.id = SongArtistMap.artistId JOIN Song ON SongArtistMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Artist.id ORDER BY Artist.name ASC")
    fun localArtistsByNameAsc(): Flow<List<Artist>>

    @Query("SELECT Artist.* FROM Artist JOIN SongArtistMap ON Artist.id = SongArtistMap.artistId JOIN Song ON SongArtistMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Artist.id ORDER BY Artist.name DESC")
    fun localArtistsByNameDesc(): Flow<List<Artist>>

    @Query("SELECT Artist.* FROM Artist JOIN SongArtistMap ON Artist.id = SongArtistMap.artistId JOIN Song ON SongArtistMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Artist.id ORDER BY Artist.bookmarkedAt ASC")
    fun localArtistsByRowIdAsc(): Flow<List<Artist>>

    @Query("SELECT Artist.* FROM Artist JOIN SongArtistMap ON Artist.id = SongArtistMap.artistId JOIN Song ON SongArtistMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Artist.id ORDER BY Artist.bookmarkedAt DESC")
    fun localArtistsByRowIdDesc(): Flow<List<Artist>>

    fun localArtists(sortBy: ArtistSortBy, sortOrder: SortOrder): Flow<List<Artist>> {
        return when (sortBy) {
            ArtistSortBy.Name -> when (sortOrder) {
                SortOrder.Ascending -> localArtistsByNameAsc()
                SortOrder.Descending -> localArtistsByNameDesc()
            }
            ArtistSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> localArtistsByRowIdAsc()
                SortOrder.Descending -> localArtistsByRowIdDesc()
            }
        }
    }

    @Query("SELECT * FROM Song JOIN SongArtistMap ON Song.id = SongArtistMap.songId WHERE SongArtistMap.artistId = :artistId AND Song.blacklistedAt IS NULL ORDER BY Song.ROWID DESC")
    @RewriteQueriesToDropUnusedColumns
    fun artistSongs(artistId: String): Flow<List<Song>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN SongArtistMap ON SongAlbumMap.songId = SongArtistMap.songId JOIN Song ON Song.id = SongArtistMap.songId WHERE SongArtistMap.artistId = :artistId AND Song.blacklistedAt IS NULL GROUP BY Album.id")
    fun artistAlbums(artistId: String): Flow<List<Album>>

    @Query("SELECT id, name FROM Artist LEFT JOIN SongArtistMap ON id = artistId WHERE songId = :songId")
    suspend fun songArtistInfo(songId: String): List<Info>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(songArtistMap: SongArtistMap): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtists(artists: List<Artist>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongArtistMaps(songArtistMaps: List<SongArtistMap>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(artists: List<Artist>, songArtistMaps: List<SongArtistMap>)

    @Update
    suspend fun update(artist: Artist)

    @Upsert
    suspend fun upsert(artist: Artist)
}
