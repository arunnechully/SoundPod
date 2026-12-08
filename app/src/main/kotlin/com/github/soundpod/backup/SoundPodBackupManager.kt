package com.github.soundpod.backup

import androidx.core.content.edit
import com.github.piper.PiperJournalEntry
import com.github.piper.PiperProfile
import com.github.piper.PiperTuning
import com.github.piper.PiperProfileSerializer
import com.github.soundpod.BuildConfig
import com.github.soundpod.db
import com.github.soundpod.internal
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
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.utils.ScreenCache
import com.github.soundpod.withDbTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

@Serializable
data class SoundPodBackup(
    val format: String = SoundPodBackupManager.FORMAT_ID,
    val backupVersion: Int = SoundPodBackupManager.CURRENT_VERSION,
    val exportedAtMs: Long = 0L,
    val appVersion: String? = null,
    val piperProfile: PiperProfile? = null,
    /** Piper's append-only event history; lets a restored profile keep looking back and improving. */
    val piperHistory: List<PiperJournalEntry> = emptyList(),
    val piperTuning: PiperTuning? = null,
    val library: LibraryBackup = LibraryBackup()
)

@Serializable
data class LibraryBackup(
    val songs: List<SongBackup> = emptyList(),
    val artists: List<ArtistBackup> = emptyList(),
    val albums: List<AlbumBackup> = emptyList(),
    val playlists: List<PlaylistBackup> = emptyList(),
    val songArtistMaps: List<SongArtistMapBackup> = emptyList(),
    val songAlbumMaps: List<SongAlbumMapBackup> = emptyList(),
    val songPlaylistMaps: List<SongPlaylistMapBackup> = emptyList(),
    val events: List<EventBackup> = emptyList(),
    val searchQueries: List<SearchQueryBackup> = emptyList(),
    val lyrics: List<LyricsBackup> = emptyList()
)

@Serializable
data class SongBackup(
    val id: String,
    val title: String,
    val artistsText: String? = null,
    val durationText: String? = null,
    val thumbnailUrl: String? = null,
    val likedAt: Long? = null,
    val totalPlayTimeMs: Long = 0L,
    val blacklistedAt: Long? = null
)

@Serializable
data class ArtistBackup(
    val id: String,
    val name: String? = null,
    val thumbnailUrl: String? = null,
    val timestamp: Long? = null,
    val bookmarkedAt: Long? = null,
    val followedAt: Long? = null
)

@Serializable
data class AlbumBackup(
    val id: String,
    val title: String? = null,
    val thumbnailUrl: String? = null,
    val year: String? = null,
    val authorsText: String? = null,
    val artistId: String? = null,
    val shareUrl: String? = null,
    val timestamp: Long? = null,
    val bookmarkedAt: Long? = null
)

@Serializable
data class PlaylistBackup(
    val id: Long = 0L,
    val name: String,
    val browseId: String? = null
)

@Serializable
data class SongArtistMapBackup(
    val songId: String,
    val artistId: String
)

@Serializable
data class SongAlbumMapBackup(
    val songId: String,
    val albumId: String,
    val position: Int? = null
)

@Serializable
data class SongPlaylistMapBackup(
    val songId: String,
    val playlistId: Long,
    val position: Int
)

@Serializable
data class EventBackup(
    val id: Long = 0L,
    val songId: String,
    val timestamp: Long,
    val playTime: Long
)

@Serializable
data class SearchQueryBackup(
    val id: Long = 0L,
    val query: String
)

@Serializable
data class LyricsBackup(
    val songId: String,
    val fixed: String? = null,
    val synced: String? = null
)

enum class RestoreOutcome {
    FULL_JSON_RESTORED,
    PIPER_PROFILE_RESTORED,
    LEGACY_DB_RESTORED
}

sealed interface ParsedJsonBackup {
    data class Full(val backup: SoundPodBackup) : ParsedJsonBackup
    data class PiperOnly(val profile: PiperProfile) : ParsedJsonBackup
}

object SoundPodBackupManager {
    const val FORMAT_ID = "soundpod_backup"
    const val CURRENT_VERSION = 1

    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun encodeBackup(backup: SoundPodBackup): String =
        json.encodeToString(SoundPodBackup.serializer(), backup)

    fun parseJsonBackup(rawText: String): ParsedJsonBackup {
        val cleaned = rawText.trimStart('\uFEFF').trim()
        require(cleaned.isNotEmpty()) { "Backup file is empty" }

        val element = json.parseToJsonElement(cleaned)
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("Backup JSON root must be an object")

        return if ("library" in obj || obj["format"]?.toString()?.contains(FORMAT_ID) == true) {
            ParsedJsonBackup.Full(json.decodeFromString(SoundPodBackup.serializer(), cleaned))
        } else if ("tracks" in obj || "artists" in obj || "totalInteractions" in obj || "artistLanguages" in obj) {
            ParsedJsonBackup.PiperOnly(PiperProfileSerializer.decodeFromJson(cleaned))
        } else {
            throw IllegalArgumentException("Unrecognized SoundPod JSON backup structure")
        }
    }

    suspend fun createBackupSnapshot(): SoundPodBackup {
        val piperSnapshot = PiperManager.exportBackupSnapshot()
        val library = withDbTransaction {
            LibraryBackup(
                songs = db.getAllSongs().map {
                    SongBackup(
                        id = it.id,
                        title = it.title,
                        artistsText = it.artistsText,
                        durationText = it.durationText,
                        thumbnailUrl = it.thumbnailUrl,
                        likedAt = it.likedAt,
                        totalPlayTimeMs = it.totalPlayTimeMs,
                        blacklistedAt = it.blacklistedAt
                    )
                },
                artists = db.getAllArtists().map {
                    ArtistBackup(
                        id = it.id,
                        name = it.name,
                        thumbnailUrl = it.thumbnailUrl,
                        timestamp = it.timestamp,
                        bookmarkedAt = it.bookmarkedAt,
                        followedAt = it.followedAt
                    )
                },
                albums = db.getAllAlbums().map {
                    AlbumBackup(
                        id = it.id,
                        title = it.title,
                        thumbnailUrl = it.thumbnailUrl,
                        year = it.year,
                        authorsText = it.authorsText,
                        artistId = it.artistId,
                        shareUrl = it.shareUrl,
                        timestamp = it.timestamp,
                        bookmarkedAt = it.bookmarkedAt
                    )
                },
                playlists = db.getAllPlaylists().map {
                    PlaylistBackup(
                        id = it.id,
                        name = it.name,
                        browseId = it.browseId
                    )
                },
                songArtistMaps = db.getAllSongArtistMaps().map {
                    SongArtistMapBackup(songId = it.songId, artistId = it.artistId)
                },
                songAlbumMaps = db.getAllSongAlbumMaps().map {
                    SongAlbumMapBackup(songId = it.songId, albumId = it.albumId, position = it.position)
                },
                songPlaylistMaps = db.getAllSongPlaylistMaps().map {
                    SongPlaylistMapBackup(songId = it.songId, playlistId = it.playlistId, position = it.position)
                },
                events = db.getAllEvents().map {
                    EventBackup(id = it.id, songId = it.songId, timestamp = it.timestamp, playTime = it.playTime)
                },
                searchQueries = db.getAllSearchQueries().map {
                    SearchQueryBackup(id = it.id, query = it.query)
                },
                lyrics = db.getAllLyrics().map {
                    LyricsBackup(songId = it.songId, fixed = it.fixed, synced = it.synced)
                }
            )
        }

        return SoundPodBackup(
            format = FORMAT_ID,
            backupVersion = CURRENT_VERSION,
            exportedAtMs = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            piperProfile = piperSnapshot.profile,
            piperHistory = piperSnapshot.history,
            piperTuning = piperSnapshot.tuning,
            library = library
        )
    }

    suspend fun writeJsonBackup(outputStream: OutputStream) {
        val snapshot = createBackupSnapshot()
        val encoded = encodeBackup(snapshot)
        withContext(Dispatchers.IO) {
            outputStream.write(encoded.toByteArray(Charsets.UTF_8))
            outputStream.flush()
        }
    }

    suspend fun restoreFromStream(inputStream: InputStream): RestoreOutcome {
        val buffered = BufferedInputStream(inputStream)
        val isSqlite = withContext(Dispatchers.IO) {
            buffered.mark(SQLITE_HEADER.size)
            val header = ByteArray(SQLITE_HEADER.size)
            val readCount = readFully(buffered, header)
            buffered.reset()
            readCount == SQLITE_HEADER.size && header.contentEquals(SQLITE_HEADER)
        }

        if (isSqlite) {
            restoreLegacyDatabase(buffered)
            return RestoreOutcome.LEGACY_DB_RESTORED
        }

        val rawText = withContext(Dispatchers.IO) {
            buffered.readBytes().toString(Charsets.UTF_8)
        }
        return when (val parsed = parseJsonBackup(rawText)) {
            is ParsedJsonBackup.Full -> {
                restoreLibrary(parsed.backup.library)
                val profile = parsed.backup.piperProfile
                if (profile != null) {
                    PiperManager.importProfileSnapshot(
                        profile = profile,
                        history = parsed.backup.piperHistory,
                        tuning = parsed.backup.piperTuning
                    )
                } else {
                    PiperManager.resetAndWarmStartFromDatabase()
                }
                ScreenCache.preferences.edit { clear() }
                RestoreOutcome.FULL_JSON_RESTORED
            }

            is ParsedJsonBackup.PiperOnly -> {
                PiperManager.importProfileSnapshot(parsed.profile)
                ScreenCache.preferences.edit { clear() }
                RestoreOutcome.PIPER_PROFILE_RESTORED
            }
        }
    }

    private suspend fun restoreLibrary(library: LibraryBackup) {
        val songs = library.songs
            .distinctBy { it.id }
            .map {
                Song(
                    id = it.id,
                    title = it.title,
                    artistsText = it.artistsText,
                    durationText = it.durationText,
                    thumbnailUrl = it.thumbnailUrl,
                    likedAt = it.likedAt,
                    totalPlayTimeMs = it.totalPlayTimeMs,
                    blacklistedAt = it.blacklistedAt
                )
            }
        val artists = library.artists
            .distinctBy { it.id }
            .map {
                Artist(
                    id = it.id,
                    name = it.name,
                    thumbnailUrl = it.thumbnailUrl,
                    timestamp = it.timestamp,
                    bookmarkedAt = it.bookmarkedAt,
                    followedAt = it.followedAt
                )
            }
        val albums = library.albums
            .distinctBy { it.id }
            .map {
                Album(
                    id = it.id,
                    title = it.title,
                    thumbnailUrl = it.thumbnailUrl,
                    year = it.year,
                    authorsText = it.authorsText,
                    artistId = it.artistId,
                    shareUrl = it.shareUrl,
                    timestamp = it.timestamp,
                    bookmarkedAt = it.bookmarkedAt
                )
            }
        val playlists = library.playlists
            .distinctBy { it.id }
            .map {
                Playlist(
                    id = it.id,
                    name = it.name,
                    browseId = it.browseId
                )
            }

        val songIds = songs.mapTo(HashSet()) { it.id }
        val artistIds = artists.mapTo(HashSet()) { it.id }
        val albumIds = albums.mapTo(HashSet()) { it.id }
        val playlistIds = playlists.mapTo(HashSet()) { it.id }

        val songArtistMaps = library.songArtistMaps
            .filter { it.songId in songIds && it.artistId in artistIds }
            .distinctBy { it.songId to it.artistId }
            .map { SongArtistMap(songId = it.songId, artistId = it.artistId) }

        val songAlbumMaps = library.songAlbumMaps
            .filter { it.songId in songIds && it.albumId in albumIds }
            .distinctBy { it.songId to it.albumId }
            .map { SongAlbumMap(songId = it.songId, albumId = it.albumId, position = it.position) }

        val songPlaylistMaps = library.songPlaylistMaps
            .filter { it.songId in songIds && it.playlistId in playlistIds }
            .distinctBy { it.songId to it.playlistId }
            .map { SongPlaylistMap(songId = it.songId, playlistId = it.playlistId, position = it.position) }

        val events = library.events
            .filter { it.songId in songIds }
            .map { Event(id = it.id, songId = it.songId, timestamp = it.timestamp, playTime = it.playTime) }

        val searchQueries = library.searchQueries
            .distinctBy { it.query }
            .map { SearchQuery(id = it.id, query = it.query) }

        val lyrics = library.lyrics
            .filter { it.songId in songIds }
            .distinctBy { it.songId }
            .map { Lyrics(songId = it.songId, fixed = it.fixed, synced = it.synced) }

        withDbTransaction {
            db.clearAllSongPlaylistMaps()
            db.clearAllSongArtistMaps()
            db.clearAllSongAlbumMaps()
            db.clearAllEvents()
            db.clearAllLyrics()
            db.clearAllPlaylists()
            db.clearAllAlbums()
            db.clearAllArtists()
            db.clearAllSongs()
            db.clearAllSearchQueries()

            if (songs.isNotEmpty()) db.insertBackupSongs(songs)
            if (artists.isNotEmpty()) db.insertBackupArtists(artists)
            if (albums.isNotEmpty()) db.insertBackupAlbums(albums)
            if (playlists.isNotEmpty()) db.insertBackupPlaylists(playlists)
            if (searchQueries.isNotEmpty()) db.insertBackupSearchQueries(searchQueries)
            if (songArtistMaps.isNotEmpty()) db.insertBackupSongArtistMaps(songArtistMaps)
            if (songAlbumMaps.isNotEmpty()) db.insertBackupSongAlbumMaps(songAlbumMaps)
            if (songPlaylistMaps.isNotEmpty()) db.insertBackupSongPlaylistMaps(songPlaylistMaps)
            if (events.isNotEmpty()) db.insertBackupEvents(events)
            if (lyrics.isNotEmpty()) db.insertBackupLyrics(lyrics)
        }
    }

    private suspend fun restoreLegacyDatabase(inputStream: InputStream) {
        db.checkpoint()
        internal.close()

        val dbPath = internal.path
        withContext(Dispatchers.IO) {
            File("$dbPath-wal").delete()
            File("$dbPath-shm").delete()

            FileOutputStream(dbPath).use { outputStream ->
                inputStream.copyTo(outputStream)
            }
        }
    }

    private fun readFully(stream: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val count = stream.read(buffer, offset, buffer.size - offset)
            if (count <= 0) break
            offset += count
        }
        return offset
    }
}
