package com.github.soundpod

import android.content.ContentValues
import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
import androidx.core.database.getFloatOrNull
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.DeleteColumn
import androidx.room.DeleteTable
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RenameColumn
import androidx.room.RenameTable
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.RoomWarnings
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import com.github.soundpod.enums.AlbumSortBy
import com.github.soundpod.enums.ArtistSortBy
import com.github.soundpod.enums.BuiltInPlaylist
import com.github.soundpod.enums.PlaylistSortBy
import com.github.soundpod.enums.SongSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.DownloadedSong
import com.github.soundpod.models.Event
import com.github.soundpod.models.Format
import com.github.soundpod.models.Info
import com.github.soundpod.models.Lyrics
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.PlaylistPreview
import com.github.soundpod.models.PlaylistWithSongs
import com.github.soundpod.models.PrecachedSong
import com.github.soundpod.models.QueuedMediaItem
import com.github.soundpod.models.SearchQuery
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.models.SongArtistMap
import com.github.soundpod.models.SongCredits
import com.github.soundpod.models.SongLikeData
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.models.SongWithContentLength
import com.github.soundpod.models.SortedSongPlaylistMap
import kotlinx.coroutines.flow.Flow

@Dao
interface Database {
    // Note: Companion object removed to prevent circular dependency crash
    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY ROWID ASC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByRowIdAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY ROWID DESC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByRowIdDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY title ASC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByTitleAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY title DESC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByTitleDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY totalPlayTimeMs ASC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByPlayTimeAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY totalPlayTimeMs DESC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByPlayTimeDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY artistsText ASC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByArtistsAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id NOT LIKE 'content://%' AND totalPlayTimeMs > 0 ORDER BY artistsText DESC")
    @RewriteQueriesToDropUnusedColumns
    fun songsByArtistsDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY ROWID ASC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByRowIdAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY ROWID DESC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByRowIdDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY title ASC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByTitleAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY title DESC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByTitleDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY totalPlayTimeMs ASC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByPlayTimeAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY totalPlayTimeMs DESC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByPlayTimeDesc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY artistsText ASC")
    @RewriteQueriesToDropUnusedColumns
    fun localSongsByArtistsAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE id LIKE 'content://%' AND blacklistedAt IS NULL ORDER BY artistsText DESC")
    @RewriteQueriesToDropUnusedColumns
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

    @Transaction
    @Query("SELECT * FROM Song WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    @RewriteQueriesToDropUnusedColumns
    fun favorites(): Flow<List<Song>>

    @Query("SELECT * FROM QueuedMediaItem")
    fun queue(): List<QueuedMediaItem>

    @Query("DELETE FROM QueuedMediaItem")
    fun clearQueue()

    @Query("SELECT * FROM SearchQuery WHERE `query` LIKE :query ORDER BY id DESC")
    fun queries(query: String): Flow<List<SearchQuery>>

    @Query("SELECT COUNT (*) FROM SearchQuery")
    fun queriesCount(): Flow<Int>

    @Query("DELETE FROM SearchQuery")
    fun clearQueries()

    @Query("SELECT * FROM Song WHERE id = :id")
    fun song(id: String): Flow<Song?>

    @Query("SELECT * FROM Song WHERE id = :id")
    fun getSong(id: String): Song?

    @Query("SELECT likedAt FROM Song WHERE id = :songId")
    fun likedAt(songId: String): Flow<Long?>

    @Query("SELECT blacklistedAt FROM Song WHERE id = :songId")
    fun blacklistedAt(songId: String): Flow<Long?>

    @Query("UPDATE Song SET likedAt = :likedAt, blacklistedAt = CASE WHEN :likedAt IS NOT NULL THEN NULL ELSE blacklistedAt END WHERE id = :songId")
    fun like(songId: String, likedAt: Long?): Int

    @Query("UPDATE Song SET blacklistedAt = :blacklistedAt, likedAt = CASE WHEN :blacklistedAt IS NOT NULL THEN NULL ELSE likedAt END WHERE id = :songId")
    fun blacklist(songId: String, blacklistedAt: Long?): Int

    @Transaction
    @Query("SELECT * FROM Song WHERE blacklistedAt IS NOT NULL ORDER BY blacklistedAt DESC")
    fun blacklistedSongs(): Flow<List<Song>>

    @Query("SELECT COUNT(*) FROM Song WHERE blacklistedAt IS NOT NULL")
    fun blacklistedSongsCount(): Flow<Int>

    @Query("SELECT id FROM Song WHERE blacklistedAt IS NOT NULL")
    fun blacklistedSongIds(): Flow<List<String>>

    @Query("SELECT id FROM Song WHERE blacklistedAt IS NOT NULL")
    fun getBlacklistedSongIds(): List<String>

    @Query("UPDATE Song SET blacklistedAt = NULL WHERE id IN (:songIds)")
    fun removeBlacklist(songIds: List<String>)

    @Query("UPDATE Song SET blacklistedAt = NULL")
    fun clearBlacklist()

    @Query("UPDATE Song SET durationText = :durationText WHERE id = :songId")
    fun updateDurationText(songId: String, durationText: String): Int

    @Query("UPDATE Song SET thumbnailUrl = :thumbnailUrl WHERE id = :songId")
    fun updateThumbnailUrl(songId: String, thumbnailUrl: String?): Int

    @Query("SELECT * FROM Lyrics WHERE songId = :songId")
    fun lyrics(songId: String): Flow<Lyrics?>

    @Query("SELECT * FROM SongLikeData WHERE songId = :songId")
    fun likeData(songId: String): Flow<SongLikeData?>

    @Query("SELECT * FROM SongLikeData WHERE songId = :songId")
    fun getLikeData(songId: String): SongLikeData?

    @Query("SELECT * FROM Artist WHERE followedAt IS NOT NULL ORDER BY followedAt DESC")
    fun followedArtists(): Flow<List<Artist>>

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

    @Query("SELECT * FROM Album WHERE id = :id")
    fun album(id: String): Flow<Album?>

    @Query("SELECT * FROM Album WHERE id = :id")
    fun getAlbum(id: String): Album?

    @Query("SELECT timestamp FROM Album WHERE id = :id")
    fun albumTimestamp(id: String): Long?

    @Transaction
    @Query("SELECT * FROM Song JOIN SongAlbumMap ON Song.id = SongAlbumMap.songId WHERE SongAlbumMap.albumId = :albumId AND Song.blacklistedAt IS NULL ORDER BY position")
    @RewriteQueriesToDropUnusedColumns
    fun albumSongs(albumId: String): Flow<List<Song>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY title ASC")
    fun albumsByTitleAsc(): Flow<List<Album>>

    @Query("SELECT * FROM Album WHERE bookmarkedAt IS NOT NULL ORDER BY year ASC")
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

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.title ASC")
    fun localAlbumsByTitleAsc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.title DESC")
    fun localAlbumsByTitleDesc(): Flow<List<Album>>

    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN Song ON SongAlbumMap.songId = Song.id WHERE Song.id LIKE 'content://%' GROUP BY Album.id ORDER BY Album.year ASC")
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

    @Query("UPDATE Song SET totalPlayTimeMs = totalPlayTimeMs + :addition WHERE id = :id")
    fun incrementTotalPlayTimeMs(id: String, addition: Long)

    @Query("SELECT * FROM Playlist WHERE browseId = :browseId")
    fun playlist(browseId: String): Flow<Playlist?>

    @Query("SELECT * FROM Playlist WHERE id = :id")
    fun playlist(id: Long): Flow<Playlist?>

    @Transaction
    @Query("SELECT Song.* FROM SongPlaylistMap JOIN Song on Song.id = SongPlaylistMap.songId WHERE playlistId = :id AND Song.blacklistedAt IS NULL ORDER BY position")
    fun playlistSongs(id: Long): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Playlist WHERE id = :id")
    fun playlistWithSongs(id: Long): Flow<PlaylistWithSongs?>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist WHERE id = :id")
    fun playlistPreview(id: Long): Flow<PlaylistPreview?>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY name ASC")
    fun playlistPreviewsByNameAsc(): Flow<List<PlaylistPreview>>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY ROWID ASC")
    fun playlistPreviewsByDateAddedAsc(): Flow<List<PlaylistPreview>>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY songCount ASC")
    fun playlistPreviewsByDateSongCountAsc(): Flow<List<PlaylistPreview>>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY name DESC")
    fun playlistPreviewsByNameDesc(): Flow<List<PlaylistPreview>>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY ROWID DESC")
    fun playlistPreviewsByDateAddedDesc(): Flow<List<PlaylistPreview>>

    @Transaction
    @Query("SELECT id, name, (SELECT COUNT(*) FROM SongPlaylistMap WHERE playlistId = id) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY songCount DESC")
    fun playlistPreviewsByDateSongCountDesc(): Flow<List<PlaylistPreview>>

    fun playlistPreviews(
        sortBy: PlaylistSortBy,
        sortOrder: SortOrder
    ): Flow<List<PlaylistPreview>> {
        return when (sortBy) {
            PlaylistSortBy.Name -> when (sortOrder) {
                SortOrder.Ascending -> playlistPreviewsByNameAsc()
                SortOrder.Descending -> playlistPreviewsByNameDesc()
            }
            PlaylistSortBy.SongCount -> when (sortOrder) {
                SortOrder.Ascending -> playlistPreviewsByDateSongCountAsc()
                SortOrder.Descending -> playlistPreviewsByDateSongCountDesc()
            }
            PlaylistSortBy.DateAdded -> when (sortOrder) {
                SortOrder.Ascending -> playlistPreviewsByDateAddedAsc()
                SortOrder.Descending -> playlistPreviewsByDateAddedDesc()
            }
        }
    }

    @Query("SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON id = songId WHERE playlistId = :id AND blacklistedAt IS NULL ORDER BY position LIMIT 4")
    fun playlistThumbnailUrls(id: Long): Flow<List<String>>

    @Transaction
    @Query("SELECT * FROM Song JOIN SongArtistMap ON Song.id = SongArtistMap.songId WHERE SongArtistMap.artistId = :artistId AND Song.blacklistedAt IS NULL ORDER BY Song.ROWID DESC")
    @RewriteQueriesToDropUnusedColumns
    fun artistSongs(artistId: String): Flow<List<Song>>

    @Transaction
    @Query("SELECT Album.* FROM Album JOIN SongAlbumMap ON Album.id = SongAlbumMap.albumId JOIN SongArtistMap ON SongAlbumMap.songId = SongArtistMap.songId JOIN Song ON Song.id = SongArtistMap.songId WHERE SongArtistMap.artistId = :artistId AND Song.blacklistedAt IS NULL GROUP BY Album.id")
    fun artistAlbums(artistId: String): Flow<List<Album>>

    @Query("SELECT * FROM Format WHERE songId = :songId")
    fun format(songId: String): Flow<Format?>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT Song.*, contentLength FROM Song LEFT JOIN Format ON id = songId WHERE Song.blacklistedAt IS NULL ORDER BY Song.ROWID DESC")
    fun songsWithContentLength(): Flow<List<SongWithContentLength>>

    @Query("""
        UPDATE SongPlaylistMap SET position = 
          CASE 
            WHEN position < :fromPosition THEN position + 1
            WHEN position > :fromPosition THEN position - 1
            ELSE :toPosition
          END 
        WHERE playlistId = :playlistId AND position BETWEEN MIN(:fromPosition,:toPosition) and MAX(:fromPosition,:toPosition)
    """)
    fun move(playlistId: Long, fromPosition: Int, toPosition: Int)

    @Query("DELETE FROM SongPlaylistMap WHERE playlistId = :id")
    fun clearPlaylist(id: Long)

    @Query("DELETE FROM SongAlbumMap WHERE albumId = :id")
    fun clearAlbum(id: String)

    @Query("SELECT loudnessDb FROM Format WHERE songId = :songId")
    fun loudnessDb(songId: String): Flow<Float?>

    @Query("SELECT * FROM Song WHERE (title LIKE :query OR artistsText LIKE :query) AND blacklistedAt IS NULL")
    fun search(query: String): Flow<List<Song>>

    @Query("SELECT albumId AS id, title AS name FROM Album JOIN SongAlbumMap ON id = albumId WHERE songId = :songId")
    fun songAlbumInfo(songId: String): Info?

    @Query("SELECT id, name FROM Artist LEFT JOIN SongArtistMap ON id = artistId WHERE songId = :songId")
    fun songArtistInfo(songId: String): List<Info>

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

    @Transaction
    @Query("SELECT * FROM Song WHERE blacklistedAt IS NULL ORDER BY RANDOM() LIMIT :limit")
    fun randomSongs(limit: Int): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Song WHERE blacklistedAt IS NULL ORDER BY RANDOM() LIMIT 1")
    fun randomSong(): Flow<Song?>

    @Query("SELECT COUNT (*) FROM Event")
    fun eventsCount(): Flow<Int>

    @Query("DELETE FROM Event")
    fun clearEvents()

    @Query("DELETE FROM Event WHERE songId = :songId")
    fun clearEventsFor(songId: String)

    @Query("SELECT id FROM PrecachedSong")
    fun precachedSongIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(precachedSong: PrecachedSong)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(downloadedSong: DownloadedSong)

    @Query("UPDATE PrecachedSong SET timestamp = :timestamp WHERE id = :id")
    fun updatePrecachedTimestamp(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM PrecachedSong WHERE id = :id")
    fun deletePrecachedSong(id: String)

    @Query("DELETE FROM DownloadedSong WHERE id = :id")
    fun deleteDownloadedSong(id: String)

    @Query("SELECT * FROM PrecachedSong WHERE timestamp < :threshold")
    fun oldPrecachedSongs(threshold: Long): List<PrecachedSong>

    @Query("SELECT id FROM DownloadedSong")
    fun downloadedSongIds(): Flow<List<String>>

    @Transaction
    @Query("SELECT Song.*, contentLength, downloadedAt FROM Song JOIN DownloadedSong ON Song.id = DownloadedSong.id LEFT JOIN Format ON Song.id = Format.songId WHERE Song.blacklistedAt IS NULL ORDER BY downloadedAt DESC")
    fun downloadedSongs(): Flow<List<SongWithContentLength>>

    @Query("SELECT EXISTS(SELECT 1 FROM DownloadedSong WHERE id = :id)")
    fun isDownloaded(id: String): Flow<Boolean>

    @Query("SELECT id FROM Song WHERE thumbnailUrl = :url LIMIT 1")
    fun findSongIdByThumbnailUrl(url: String): String?

    @Query("SELECT id FROM Song WHERE thumbnailUrl LIKE :prefix || '%' LIMIT 1")
    fun findSongIdByThumbnailPrefix(prefix: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    @Throws(SQLException::class)
    fun insert(event: Event)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(format: Format)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(searchQuery: SearchQuery)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(playlist: Playlist): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(songPlaylistMap: SongPlaylistMap): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(songArtistMap: SongArtistMap): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(song: Song): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(queuedMediaItems: List<QueuedMediaItem>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSongPlaylistMaps(songPlaylistMaps: List<SongPlaylistMap>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAlbums(albums: List<Album>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertArtists(artists: List<Artist>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSongAlbumMaps(songAlbumMaps: List<SongAlbumMap>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSongArtistMaps(songArtistMaps: List<SongArtistMap>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(album: Album, songAlbumMap: SongAlbumMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(artists: List<Artist>, songArtistMaps: List<SongArtistMap>)

    @Transaction
    fun insert(mediaItem: MediaItem, block: (Song) -> Song = { it }) {
        val song = Song(
            id = mediaItem.mediaId,
            title = mediaItem.mediaMetadata.title?.toString() ?: mediaItem.mediaId,
            artistsText = com.github.innertube.Innertube.Info.cleanName(mediaItem.mediaMetadata.artist?.toString()),
            durationText = mediaItem.mediaMetadata.extras?.getString("durationText"),
            thumbnailUrl = mediaItem.mediaMetadata.artworkUri?.toString()
        ).let(block).also { songInstance ->
            if (insert(songInstance) == -1L) return
        }

        mediaItem.mediaMetadata.extras?.getString("albumId")?.let { albumId ->
            insert(
                Album(id = albumId, title = mediaItem.mediaMetadata.albumTitle?.toString()),
                SongAlbumMap(songId = song.id, albumId = albumId, position = null)
            )
        }

        mediaItem.mediaMetadata.extras?.getStringArrayList("artistNames")?.let { artistNames ->
            mediaItem.mediaMetadata.extras?.getStringArrayList("artistIds")?.let { artistIds ->
                if (artistNames.size == artistIds.size) {
                    insert(
                        artistNames.mapIndexed { index, artistName ->
                            Artist(id = artistIds[index], name = artistName)
                        },
                        artistIds.map { artistId ->
                            SongArtistMap(songId = song.id, artistId = artistId)
                        }
                    )
                }
            }
        }
    }

    @Transaction
    fun removeSongsFromPlaylist(playlist: BuiltInPlaylist, songIds: List<String>) {
        when (playlist) {
            BuiltInPlaylist.Favorites -> removeFavorites(songIds)
            BuiltInPlaylist.Offline -> removeOffline(songIds)
        }
    }

    @Transaction
    fun clearPlaylist(playlist: BuiltInPlaylist) {
        when (playlist) {
            BuiltInPlaylist.Favorites -> clearFavorites()
            BuiltInPlaylist.Offline -> clearOfflineAll()
        }
    }

    //Favorites Database Logic
    @Query("UPDATE Song SET likedAt = NULL WHERE id IN (:songIds)")
    fun removeFavorites(songIds: List<String>)

    @Query("UPDATE Song SET likedAt = NULL")
    fun clearFavorites()

    //Offline Database Logic
    @Transaction
    fun removeOffline(songIds: List<String>) {
        removeOfflineFormats(songIds)
        removePrecachedSongs(songIds)
        removeDownloadedSongs(songIds)
    }

    @Transaction
    fun clearOfflineAll() {
        clearOfflineAllFormats()
        clearPrecachedSongs()
        clearDownloadedSongs()
    }

    @Query("DELETE FROM Format WHERE songId IN (:songIds)")
    fun removeOfflineFormats(songIds: List<String>)

    @Query("DELETE FROM Format")
    fun clearOfflineAllFormats()

    @Query("DELETE FROM PrecachedSong WHERE id IN (:songIds)")
    fun removePrecachedSongs(songIds: List<String>)

    @Query("DELETE FROM PrecachedSong")
    fun clearPrecachedSongs()

    @Query("DELETE FROM DownloadedSong WHERE id IN (:songIds)")
    fun removeDownloadedSongs(songIds: List<String>)

    @Query("DELETE FROM DownloadedSong")
    fun clearDownloadedSongs()


    @Update
    fun update(artist: Artist)

    @Update
    fun update(album: Album)

    @Update
    fun update(playlist: Playlist)

    @Upsert
    fun upsert(lyrics: Lyrics)

    @Upsert
    fun upsert(likeData: SongLikeData)

    @Upsert
    fun upsert(album: Album, songAlbumMaps: List<SongAlbumMap>)

    @Upsert
    fun upsert(songAlbumMap: SongAlbumMap)

    @Upsert
    fun upsert(artist: Artist)

    @Delete
    fun delete(searchQuery: SearchQuery)

    @Delete
    fun delete(playlist: Playlist)

    @Delete
    fun delete(songPlaylistMap: SongPlaylistMap)

    @RawQuery
    fun raw(supportSQLiteQuery: SupportSQLiteQuery): Int

    fun checkpoint() {
        raw(SimpleSQLiteQuery("PRAGMA wal_checkpoint(FULL)"))
    }

    // ── SongCredits (MusicBrainz cache) ──────────────────────────────────────

    @Query("SELECT * FROM SongCredits WHERE songId = :songId")
    fun getSongCredits(songId: String): SongCredits?

    @Upsert
    fun upsert(songCredits: SongCredits)
}

@androidx.room.Database(
    entities = [
        Song::class, SongPlaylistMap::class, Playlist::class, Artist::class,
        SongArtistMap::class, Album::class, SongAlbumMap::class, SearchQuery::class,
        QueuedMediaItem::class, Format::class, Event::class, Lyrics::class,
        PrecachedSong::class, DownloadedSong::class, SongLikeData::class,
        SongCredits::class
    ],
    views = [SortedSongPlaylistMap::class],
    version = 33,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = DatabaseInitializer.From3To4Migration::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8, spec = DatabaseInitializer.From7To8Migration::class),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 11, to = 12, spec = DatabaseInitializer.From11To12Migration::class),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 16, to = 17),
        AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19),
        AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21, spec = DatabaseInitializer.From20To21Migration::class),
        AutoMigration(from = 21, to = 22, spec = DatabaseInitializer.From21To22Migration::class),
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        AutoMigration(from = 27, to = 28),
        AutoMigration(from = 28, to = 29),
        AutoMigration(from = 29, to = 30),
        AutoMigration(from = 30, to = 31),
        AutoMigration(from = 31, to = 32),
        AutoMigration(from = 32, to = 33),
    ],
)
@TypeConverters(Converters::class)
abstract class DatabaseInitializer : RoomDatabase() {

    abstract fun database(): Database

    companion object {
        @Volatile
        private var INSTANCE: DatabaseInitializer? = null

        fun get(context: Context): DatabaseInitializer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DatabaseInitializer::class.java,
                    "data.db"
                )
                    .addMigrations(
                        From8To9Migration(),
                        From10To11Migration(),
                        From14To15Migration(),
                        From22To23Migration(),
                        From23To24Migration()
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }

    @DeleteTable.Entries(DeleteTable(tableName = "QueuedMediaItem"))
    class From3To4Migration : AutoMigrationSpec

    @RenameColumn.Entries(RenameColumn("Song", "albumInfoId", "albumId"))
    class From7To8Migration : AutoMigrationSpec

    class From8To9Migration : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.query(SimpleSQLiteQuery("SELECT DISTINCT browseId, text, Info.id FROM Info JOIN Song ON Info.id = Song.albumId;"))
                .use { cursor ->
                    val albumValues = ContentValues(2)
                    while (cursor.moveToNext()) {
                        albumValues.put("id", cursor.getString(0))
                        albumValues.put("title", cursor.getString(1))
                        db.insert("Album", CONFLICT_IGNORE, albumValues)

                        db.execSQL("UPDATE Song SET albumId = '${cursor.getString(0)}' WHERE albumId = ${cursor.getLong(2)}")
                    }
                }

            db.query(SimpleSQLiteQuery("SELECT GROUP_CONCAT(text, ''), SongWithAuthors.songId FROM Info JOIN SongWithAuthors ON Info.id = SongWithAuthors.authorInfoId GROUP BY songId;"))
                .use { cursor ->
                    val songValues = ContentValues(1)
                    while (cursor.moveToNext()) {
                        songValues.put("artistsText", cursor.getString(0))
                        db.update("Song", CONFLICT_IGNORE, songValues, "id = ?", arrayOf(cursor.getString(1)))
                    }
                }

            db.query(SimpleSQLiteQuery("SELECT browseId, text, Info.id FROM Info JOIN SongWithAuthors ON Info.id = SongWithAuthors.authorInfoId WHERE browseId NOT NULL;"))
                .use { cursor ->
                    val artistValues = ContentValues(2)
                    while (cursor.moveToNext()) {
                        artistValues.put("id", cursor.getString(0))
                        artistValues.put("name", cursor.getString(1))
                        db.insert("Artist", CONFLICT_IGNORE, artistValues)

                        db.execSQL("UPDATE SongWithAuthors SET authorInfoId = '${cursor.getString(0)}' WHERE authorInfoId = ${cursor.getLong(2)}")
                    }
                }

            db.execSQL("INSERT INTO SongArtistMap(songId, artistId) SELECT songId, authorInfoId FROM SongWithAuthors")
            db.execSQL("DROP TABLE Info;")
            db.execSQL("DROP TABLE SongWithAuthors;")
        }
    }

    class From10To11Migration : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.query(SimpleSQLiteQuery("SELECT id, albumId FROM Song;")).use { cursor ->
                val songAlbumMapValues = ContentValues(2)
                while (cursor.moveToNext()) {
                    songAlbumMapValues.put("songId", cursor.getString(0))
                    songAlbumMapValues.put("albumId", cursor.getString(1))
                    db.insert("SongAlbumMap", CONFLICT_IGNORE, songAlbumMapValues)
                }
            }

            db.execSQL("CREATE TABLE IF NOT EXISTS `Song_new` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT NOT NULL, `thumbnailUrl` TEXT, `lyrics` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, `loudnessDb` REAL, `contentLength` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs, loudnessDb, contentLength) SELECT id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs, loudnessDb, contentLength FROM Song;")
            db.execSQL("DROP TABLE Song;")
            db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
        }
    }

    @RenameTable("SongInPlaylist", "SongPlaylistMap")
    @RenameTable("SortedSongInPlaylist", "SortedSongPlaylistMap")
    class From11To12Migration : AutoMigrationSpec

    class From14To15Migration : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.query(SimpleSQLiteQuery("SELECT id, loudnessDb, contentLength FROM Song;"))
                .use { cursor ->
                    val formatValues = ContentValues(3)
                    while (cursor.moveToNext()) {
                        formatValues.put("songId", cursor.getString(0))
                        formatValues.put("loudnessDb", cursor.getFloatOrNull(1))
                        formatValues.put("contentLength", cursor.getFloatOrNull(2))
                        db.insert("Format", CONFLICT_IGNORE, formatValues)
                    }
                }

            db.execSQL("CREATE TABLE IF NOT EXISTS `Song_new` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT NOT NULL, `thumbnailUrl` TEXT, `lyrics` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs) SELECT id, title, artistsText, durationText, thumbnailUrl, lyrics, likedAt, totalPlayTimeMs FROM Song;")
            db.execSQL("DROP TABLE Song;")
            db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
        }
    }

    @DeleteColumn.Entries(
        DeleteColumn("Artist", "shuffleVideoId"),
        DeleteColumn("Artist", "shufflePlaylistId"),
        DeleteColumn("Artist", "radioVideoId"),
        DeleteColumn("Artist", "radioPlaylistId"),
    )
    class From20To21Migration : AutoMigrationSpec

    @DeleteColumn.Entries(DeleteColumn("Artist", "info"))
    class From21To22Migration : AutoMigrationSpec

    class From22To23Migration : Migration(22, 23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS Lyrics (`songId` TEXT NOT NULL, `fixed` TEXT, `synced` TEXT, PRIMARY KEY(`songId`), FOREIGN KEY(`songId`) REFERENCES `Song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.query(SimpleSQLiteQuery("SELECT id, lyrics, synchronizedLyrics FROM Song;"))
                .use { cursor ->
                    val lyricsValues = ContentValues(3)
                    while (cursor.moveToNext()) {
                        lyricsValues.put("songId", cursor.getString(0))
                        lyricsValues.put("fixed", cursor.getString(1))
                        lyricsValues.put("synced", cursor.getString(2))
                        db.insert("Lyrics", CONFLICT_IGNORE, lyricsValues)
                    }
                }

            db.execSQL("CREATE TABLE IF NOT EXISTS Song_new (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT, `thumbnailUrl` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO Song_new(id, title, artistsText, durationText, thumbnailUrl, likedAt, totalPlayTimeMs) SELECT id, title, artistsText, durationText, thumbnailUrl, likedAt, totalPlayTimeMs FROM Song;")
            db.execSQL("DROP TABLE Song;")
            db.execSQL("ALTER TABLE Song_new RENAME TO Song;")
        }
    }

    class From23To24Migration : Migration(23, 24) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.query(SimpleSQLiteQuery("PRAGMA table_info(Album)")).use { cursor ->
                var hasArtistId = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == "artistId") {
                        hasArtistId = true
                        break
                    }
                }
                if (!hasArtistId) {
                    db.execSQL("ALTER TABLE Album ADD COLUMN artistId TEXT DEFAULT NULL")
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@TypeConverters
object Converters {

    @TypeConverter
    fun stringListFromText(value: String?): List<String> {
        return value?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()
    }

    @TypeConverter
    fun stringListToText(list: List<String>?): String? {
        return list?.joinToString(",")
    }

    @TypeConverter
    fun mediaItemFromByteArray(value: ByteArray?): MediaItem? {
        if (value == null) return null

        return try {

            val jsonString = String(value, Charsets.UTF_8)
            val json = org.json.JSONObject(jsonString)


            val metadataBuilder = androidx.media3.common.MediaMetadata.Builder()
            if (json.has("title")) metadataBuilder.setTitle(json.getString("title"))
            if (json.has("artist")) metadataBuilder.setArtist(json.getString("artist"))
            if (json.has("albumTitle")) metadataBuilder.setAlbumTitle(json.getString("albumTitle"))
            if (json.has("artworkUri")) metadataBuilder.setArtworkUri(json.getString("artworkUri").toUri())

            if (json.has("extras")) {
                val extrasJson = json.getJSONObject("extras")
                val bundle = android.os.Bundle()
                extrasJson.keys().forEach { key ->
                    when (val extraVal = extrasJson.get(key)) {
                        is String -> bundle.putString(key, extraVal)
                        is Boolean -> bundle.putBoolean(key, extraVal)
                        is org.json.JSONArray -> {
                            val list = ArrayList<String>()
                            for (i in 0 until extraVal.length()) {
                                list.add(extraVal.getString(i))
                            }
                            bundle.putStringArrayList(key, list)
                        }
                    }
                }
                metadataBuilder.setExtras(bundle)
            }
            MediaItem.Builder()
                .setMediaId(json.getString("mediaId"))
                .setMediaMetadata(metadataBuilder.build())
                .build()

        } catch (_: Exception) {
            null
        }
    }

    @TypeConverter
    fun mediaItemToByteArray(mediaItem: MediaItem?): ByteArray? {
        if (mediaItem == null) return null

        return try {
            val json = org.json.JSONObject().apply {
                put("mediaId", mediaItem.mediaId)
                put("title", mediaItem.mediaMetadata.title)
                put("artist", mediaItem.mediaMetadata.artist)
                put("albumTitle", mediaItem.mediaMetadata.albumTitle)
                mediaItem.mediaMetadata.artworkUri?.let { put("artworkUri", it.toString()) }

                mediaItem.mediaMetadata.extras?.let { extras ->
                    val extrasJson = org.json.JSONObject()
                    extras.keySet().forEach { key ->

                        @Suppress("DEPRECATION")
                        when (val extraVal = extras.get(key)) {
                            is String, is Boolean -> extrasJson.put(key, extraVal)
                            is ArrayList<*> -> extrasJson.put(key, org.json.JSONArray(extraVal))
                        }
                    }
                    put("extras", extrasJson)
                }
            }
            json.toString().toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

val appContext: Context
    get() = MainApplication.appContext

// Renamed from 'Database' to 'db' to stop the conflict
val db: Database
    get() = DatabaseInitializer.get(appContext).database()

val internal: DatabaseInitializer
    get() = DatabaseInitializer.get(appContext)

fun query(block: () -> Unit) =
    internal.queryExecutor.execute(block)

fun transaction(block: () -> Unit) =
    internal.transactionExecutor.execute {
        internal.runInTransaction(block)
    }
