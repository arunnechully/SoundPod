package com.github.soundpod.database.dao

import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.github.soundpod.enums.PlaylistSortBy
import com.github.soundpod.enums.SortOrder
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.PlaylistPreview
import com.github.soundpod.models.PlaylistWithSongs
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.utils.normalizePlaylistBrowseId
import kotlinx.coroutines.flow.Flow

interface PlaylistDao {
    @Query("SELECT * FROM Playlist WHERE browseId = :browseId")
    fun playlist(browseId: String): Flow<Playlist?>

    @Query("SELECT * FROM Playlist WHERE browseId = :browseId OR browseId = :altBrowseId LIMIT 1")
    fun playlist(browseId: String, altBrowseId: String): Flow<Playlist?>

    fun playlistMatchingBrowseId(browseId: String): Flow<Playlist?> {
        val normalized = browseId.normalizePlaylistBrowseId()
        return if (normalized != null) {
            playlist(browseId = "VL$normalized", altBrowseId = normalized)
        } else {
            playlist(browseId = browseId)
        }
    }

    @Query("SELECT * FROM Playlist WHERE id = :id")
    fun playlist(id: Long): Flow<Playlist?>

    @Query("SELECT Song.* FROM SongPlaylistMap JOIN Song on Song.id = SongPlaylistMap.songId WHERE playlistId = :id AND Song.blacklistedAt IS NULL ORDER BY position")
    fun playlistSongs(id: Long): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM Playlist WHERE id = :id")
    fun playlistWithSongs(id: Long): Flow<PlaylistWithSongs?>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist WHERE id = :id")
    fun playlistPreview(id: Long): Flow<PlaylistPreview?>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY name ASC")
    fun playlistPreviewsByNameAsc(): Flow<List<PlaylistPreview>>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY ROWID ASC")
    fun playlistPreviewsByDateAddedAsc(): Flow<List<PlaylistPreview>>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY songCount ASC")
    fun playlistPreviewsByDateSongCountAsc(): Flow<List<PlaylistPreview>>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY name DESC")
    fun playlistPreviewsByNameDesc(): Flow<List<PlaylistPreview>>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY ROWID DESC")
    fun playlistPreviewsByDateAddedDesc(): Flow<List<PlaylistPreview>>

    @Query("SELECT id, name, browseId, (SELECT COUNT(*) FROM SongPlaylistMap JOIN Song ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL) as songCount, IFNULL((SELECT GROUP_CONCAT(thumbnailUrl, CHAR(31)) FROM (SELECT thumbnailUrl FROM Song JOIN SongPlaylistMap ON Song.id = SongPlaylistMap.songId WHERE playlistId = Playlist.id AND Song.blacklistedAt IS NULL ORDER BY position LIMIT 4)), '') as thumbnails FROM Playlist ORDER BY songCount DESC")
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

    @Query("""
        UPDATE SongPlaylistMap SET position = 
          CASE 
            WHEN position < :fromPosition THEN position + 1
            WHEN position > :fromPosition THEN position - 1
            ELSE :toPosition
          END 
        WHERE playlistId = :playlistId AND position BETWEEN MIN(:fromPosition,:toPosition) and MAX(:fromPosition,:toPosition)
    """)
    suspend fun move(playlistId: Long, fromPosition: Int, toPosition: Int)

    @Query("DELETE FROM SongPlaylistMap WHERE playlistId = :id")
    suspend fun clearPlaylist(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(playlist: Playlist): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(songPlaylistMap: SongPlaylistMap): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSongPlaylistMaps(songPlaylistMaps: List<SongPlaylistMap>)

    @Update
    suspend fun update(playlist: Playlist)

    @Delete
    suspend fun delete(playlist: Playlist)

    @Delete
    suspend fun delete(songPlaylistMap: SongPlaylistMap)
}
