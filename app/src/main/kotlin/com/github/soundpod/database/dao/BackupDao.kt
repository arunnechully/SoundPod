package com.github.soundpod.database.dao

import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.soundpod.models.Album
import com.github.soundpod.models.Artist
import com.github.soundpod.models.Event
import com.github.soundpod.models.Lyrics
import com.github.soundpod.models.Playlist
import com.github.soundpod.models.SearchQuery
import com.github.soundpod.models.Song
import com.github.soundpod.models.SongAlbumMap
import com.github.soundpod.models.SongArtistMap
import com.github.soundpod.models.SongPlaylistMap
import com.github.soundpod.models.SongStats

interface BackupDao {
    @Query("SELECT * FROM Song")
    suspend fun getAllSongs(): List<Song>

    @Query("SELECT * FROM Artist")
    suspend fun getAllArtists(): List<Artist>

    @Query("SELECT * FROM Album")
    suspend fun getAllAlbums(): List<Album>

    @Query("SELECT * FROM Playlist ORDER BY id ASC")
    suspend fun getAllPlaylists(): List<Playlist>

    @Query("SELECT * FROM SongArtistMap")
    suspend fun getAllSongArtistMaps(): List<SongArtistMap>

    @Query("SELECT * FROM SongAlbumMap")
    suspend fun getAllSongAlbumMaps(): List<SongAlbumMap>

    @Query("SELECT * FROM SongPlaylistMap ORDER BY playlistId ASC, position ASC")
    suspend fun getAllSongPlaylistMaps(): List<SongPlaylistMap>

    @Query("SELECT * FROM Event ORDER BY id ASC")
    suspend fun getAllEvents(): List<Event>

    @Query("SELECT * FROM SearchQuery ORDER BY id ASC")
    suspend fun getAllSearchQueries(): List<SearchQuery>

    @Query("SELECT * FROM Lyrics")
    suspend fun getAllLyrics(): List<Lyrics>

    @Query("SELECT * FROM SongStats")
    suspend fun getAllSongStats(): List<SongStats>

    @Query("DELETE FROM SongPlaylistMap")
    suspend fun clearAllSongPlaylistMaps()

    @Query("DELETE FROM SongArtistMap")
    suspend fun clearAllSongArtistMaps()

    @Query("DELETE FROM SongAlbumMap")
    suspend fun clearAllSongAlbumMaps()

    @Query("DELETE FROM Event")
    suspend fun clearAllEvents()

    @Query("DELETE FROM Lyrics")
    suspend fun clearAllLyrics()

    @Query("DELETE FROM Playlist")
    suspend fun clearAllPlaylists()

    @Query("DELETE FROM Album")
    suspend fun clearAllAlbums()

    @Query("DELETE FROM Artist")
    suspend fun clearAllArtists()

    @Query("DELETE FROM Song")
    suspend fun clearAllSongs()

    @Query("DELETE FROM SearchQuery")
    suspend fun clearAllSearchQueries()

    @Query("DELETE FROM SongStats")
    suspend fun clearAllSongStats()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSongs(songs: List<Song>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupArtists(artists: List<Artist>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupAlbums(albums: List<Album>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupPlaylists(playlists: List<Playlist>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSongArtistMaps(maps: List<SongArtistMap>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSongAlbumMaps(maps: List<SongAlbumMap>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSongPlaylistMaps(maps: List<SongPlaylistMap>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupEvents(events: List<Event>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSearchQueries(queries: List<SearchQuery>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupLyrics(lyrics: List<Lyrics>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupSongStats(stats: List<SongStats>)

    @Transaction
    suspend fun clearAllForRestore() {
        clearAllSongPlaylistMaps()
        clearAllSongArtistMaps()
        clearAllSongAlbumMaps()
        clearAllEvents()
        clearAllLyrics()
        clearAllPlaylists()
        clearAllAlbums()
        clearAllArtists()
        clearAllSongs()
        clearAllSearchQueries()
        clearAllSongStats()
    }

    @Transaction
    suspend fun restoreBackup(
        songs: List<Song>,
        artists: List<Artist>,
        albums: List<Album>,
        playlists: List<Playlist>,
        searchQueries: List<SearchQuery>,
        songArtistMaps: List<SongArtistMap>,
        songAlbumMaps: List<SongAlbumMap>,
        songPlaylistMaps: List<SongPlaylistMap>,
        events: List<Event>,
        lyrics: List<Lyrics>,
        songStats: List<SongStats> = emptyList(),
    ) {
        clearAllForRestore()
        if (songs.isNotEmpty()) insertBackupSongs(songs)
        if (artists.isNotEmpty()) insertBackupArtists(artists)
        if (albums.isNotEmpty()) insertBackupAlbums(albums)
        if (playlists.isNotEmpty()) insertBackupPlaylists(playlists)
        if (searchQueries.isNotEmpty()) insertBackupSearchQueries(searchQueries)
        if (songArtistMaps.isNotEmpty()) insertBackupSongArtistMaps(songArtistMaps)
        if (songAlbumMaps.isNotEmpty()) insertBackupSongAlbumMaps(songAlbumMaps)
        if (songPlaylistMaps.isNotEmpty()) insertBackupSongPlaylistMaps(songPlaylistMaps)
        if (events.isNotEmpty()) insertBackupEvents(events)
        if (lyrics.isNotEmpty()) insertBackupLyrics(lyrics)
        if (songStats.isNotEmpty()) insertBackupSongStats(songStats)
    }
}
